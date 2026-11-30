/*
 * Copyright (c) 2024-2026 Elide Technologies, Inc.
 * SPDX-License-Identifier: Apache-2.0 OR MIT
 */

package dev.elide.trufflecheck.errorprone;

import com.google.errorprone.BugPattern;
import com.google.errorprone.ErrorProneFlags;
import com.google.errorprone.VisitorState;
import com.google.errorprone.bugpatterns.BugChecker;
import com.google.errorprone.matchers.Description;
import com.google.errorprone.matchers.Matcher;
import com.google.errorprone.util.ASTHelpers;
import com.sun.source.tree.AssignmentTree;
import com.sun.source.tree.ExpressionTree;
import com.sun.source.tree.MethodInvocationTree;
import com.sun.source.tree.ParenthesizedTree;
import dev.elide.trufflecheck.Policy;
import java.util.Set;
import javax.inject.Inject;

/**
 * In language packages ({@code sysprop.scope}, defaulting to {@code language.scope}), a system
 * property or environment read ({@code sysprop} calls) stored in a static field: evaluated in a
 * static initializer, or assigned to a static field (TR-ENV-OPTIONS). The setting is invisible to
 * the language's option descriptors and the same for every context.
 */
@BugPattern(
    name = "TruffleSystemPropertyOption",
    summary = "Read language settings through declared options, not system properties in statics",
    severity = BugPattern.SeverityLevel.WARNING)
public final class TruffleSystemPropertyOption extends TruffleChecker
    implements BugChecker.MethodInvocationTreeMatcher {
  private final Matcher<ExpressionTree> calls;
  private final Set<String> scope;

  /** For {@link java.util.ServiceLoader}; Error Prone itself injects the flags constructor. */
  public TruffleSystemPropertyOption() {
    this(ErrorProneFlags.empty());
  }

  @Inject
  public TruffleSystemPropertyOption(ErrorProneFlags flags) {
    super(flags, "sysprop");
    this.calls = Calls.matcher(policy, "sysprop");
    this.scope = policy.scope("sysprop");
  }

  @Override
  public Description matchMethodInvocation(MethodInvocationTree tree, VisitorState state) {
    if (scope.isEmpty() || !calls.matches(tree, state)) return Description.NO_MATCH;
    var pkg = state.getPath().getCompilationUnit().getPackageName();
    if (pkg == null || !Policy.inPackages(pkg.toString(), scope)) return Description.NO_MATCH;
    if (Truffle.staticInitOwner(state.getPath()) == null && !assignedToStatic(state)) return Description.NO_MATCH;
    if (skip(state)) return Description.NO_MATCH;
    var symbol = ASTHelpers.getSymbol(tree);
    return report(tree, "'" + symbol.owner.getSimpleName() + "." + symbol.getSimpleName() + "' is read into a static.");
  }

  /** {@code FIELD = System.getProperty(…)} with a static field on the left. */
  private static boolean assignedToStatic(VisitorState state) {
    var child = state.getPath().getLeaf();
    for (var parent = state.getPath().getParentPath(); parent != null; parent = parent.getParentPath()) {
      var tree = parent.getLeaf();
      if (tree instanceof ParenthesizedTree) {
        child = tree;
        continue;
      }
      if (tree instanceof AssignmentTree assignment && assignment.getExpression() == child) {
        var field = Truffle.field(assignment.getVariable());
        return field != null && field.isStatic();
      }
      return false;
    }
    return false;
  }
}
