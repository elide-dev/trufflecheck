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
import com.google.errorprone.util.ASTHelpers;
import com.sun.source.tree.ClassTree;
import com.sun.source.tree.MethodInvocationTree;
import com.sun.source.tree.MethodTree;
import javax.inject.Inject;

/**
 * {@code CallTarget.call(Object...)} outside compiled code (compiled calls are TruffleUncachedOnFastPath's) where a
 * node is in scope: {@code this} in a node's instance method, or a {@code Node} parameter. The overload
 * without a node doesn't tell the runtime which node calls, so stack traces, source locations and the
 * callee's current node are wrong. {@code call(Node, Object...)} takes the node.
 */
@BugPattern(
    name = "TruffleCallWithoutLocation",
    summary = "Pass the calling node to CallTarget.call",
    severity = BugPattern.SeverityLevel.SUGGESTION)
public final class TruffleCallWithoutLocation extends TruffleChecker
    implements BugChecker.MethodInvocationTreeMatcher {
  private static final String CALL_TARGET = "com.oracle.truffle.api.CallTarget";

  /** For {@link java.util.ServiceLoader}; Error Prone itself injects the flags constructor. */
  public TruffleCallWithoutLocation() {
    this(ErrorProneFlags.empty());
  }

  @Inject
  public TruffleCallWithoutLocation(ErrorProneFlags flags) {
    super(flags, "calllocation");
  }

  @Override
  public Description matchMethodInvocation(MethodInvocationTree tree, VisitorState state) {
    var symbol = ASTHelpers.getSymbol(tree);
    if (symbol == null
        || !symbol.getSimpleName().contentEquals("call")
        || !symbol.isVarArgs()
        || symbol.getParameters().size() != 1
        || !Truffle.isSubtype(symbol.owner.type, CALL_TARGET, state)) {
      return Description.NO_MATCH;
    }
    var location = location(state);
    if (location == null || Truffle.inPartialEvaluation(state) || skip(state)) return Description.NO_MATCH;
    return report(tree, "Pass '" + location + "' as the call's location: target.call(" + location + ", …).");
  }

  /** {@code this} in an instance method of a node, else the first {@code Node} parameter, or null. */
  private static String location(VisitorState state) {
    var method = ASTHelpers.findEnclosingNode(state.getPath(), MethodTree.class);
    var symbol = method == null ? null : ASTHelpers.getSymbol(method);
    if (symbol == null) return null;
    var owner = ASTHelpers.findEnclosingNode(state.getPath(), ClassTree.class);
    var type = owner == null ? null : ASTHelpers.getSymbol(owner);
    if (!symbol.isStatic() && type != null && Truffle.isSubtype(type.type, Truffle.NODE, state)) return "this";
    for (var parameter : symbol.getParameters()) {
      if (Truffle.isSubtype(parameter.type, Truffle.NODE, state)) return parameter.getSimpleName().toString();
    }
    return null;
  }
}
