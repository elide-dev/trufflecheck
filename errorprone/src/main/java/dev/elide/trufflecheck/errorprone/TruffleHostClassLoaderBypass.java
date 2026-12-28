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
import com.sun.source.tree.ClassTree;
import com.sun.source.tree.ExpressionTree;
import com.sun.source.tree.MemberReferenceTree;
import com.sun.source.tree.MethodInvocationTree;
import com.sun.source.tree.MethodTree;
import com.sun.source.tree.VariableTree;
import com.sun.tools.javac.code.Symbol;
import dev.elide.trufflecheck.Policy;
import java.util.Set;
import javax.inject.Inject;

/**
 * In guest-implementation packages ({@code hostclassloader.scope}, defaulting to {@code
 * language.scope}), direct {@code ClassLoader.getPlatformClassLoader()}, {@code
 * ClassLoader.getSystemClassLoader()} and {@code Class.forName(…)} lookups bypass {@code
 * TruffleLanguage.Env}'s host-lookup permission and class filter ({@code allowHostClassLookup} /
 * {@code HostAccess.NONE}). {@code hostclassloader.allow} lists gateway classes or packages, and
 * {@code hostclassloader.marker} lists annotations that exempt a reviewed binding.
 */
@BugPattern(
    name = "TruffleHostClassLoaderBypass",
    summary =
        "Guest language code must resolve host classes through TruffleLanguage.Env, not direct ClassLoader or Class.forName lookups",
    severity = BugPattern.SeverityLevel.ERROR)
public final class TruffleHostClassLoaderBypass extends TruffleChecker
    implements BugChecker.MethodInvocationTreeMatcher, BugChecker.MemberReferenceTreeMatcher {
  private final Matcher<ExpressionTree> calls;
  private final Set<String> scope;
  private final Set<String> allow;
  private final Set<String> markers;

  /** For {@link java.util.ServiceLoader}; Error Prone itself injects the flags constructor. */
  public TruffleHostClassLoaderBypass() {
    this(ErrorProneFlags.empty());
  }

  @Inject
  public TruffleHostClassLoaderBypass(ErrorProneFlags flags) {
    super(flags, "hostclassloader");
    this.calls = Calls.matcher(policy, "hostclassloader");
    this.scope = policy.scope("hostclassloader");
    this.allow = policy.list("hostclassloader.allow");
    this.markers = policy.list("hostclassloader.marker");
  }

  @Override
  public Description matchMethodInvocation(MethodInvocationTree tree, VisitorState state) {
    return check(tree, state);
  }

  @Override
  public Description matchMemberReference(MemberReferenceTree tree, VisitorState state) {
    return check(tree, state);
  }

  private Description check(ExpressionTree tree, VisitorState state) {
    if (scope.isEmpty() || !calls.matches(tree, state)) return Description.NO_MATCH;
    var pkg = state.getPath().getCompilationUnit().getPackageName();
    if (pkg == null || !Policy.inPackages(pkg.toString(), scope)) return Description.NO_MATCH;
    for (var enclosing : state.getPath()) {
      Symbol symbol =
          enclosing instanceof ClassTree type
              ? ASTHelpers.getSymbol(type)
              : enclosing instanceof MethodTree method
                  ? ASTHelpers.getSymbol(method)
                  : enclosing instanceof VariableTree variable
                      ? ASTHelpers.getSymbol(variable)
                      : null;
      if (symbol == null) continue;
      if (symbol instanceof Symbol.ClassSymbol type
          && !type.isAnonymous()
          && Policy.inPackages(type.getQualifiedName().toString(), allow)) {
        return Description.NO_MATCH;
      }
      for (var marker : markers) {
        if (ASTHelpers.hasAnnotation(symbol, marker, state)) return Description.NO_MATCH;
      }
    }
    if (skip(state)) return Description.NO_MATCH;
    var symbol = ASTHelpers.getSymbol(tree);
    var display =
        symbol != null && symbol.owner != null
            ? symbol.owner.getSimpleName() + "." + symbol.getSimpleName()
            : tree.toString();
    return report(tree, "'" + display + "' bypasses the context's host lookup policy.");
  }
}
