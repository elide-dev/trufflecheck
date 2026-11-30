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
import com.sun.source.tree.ExpressionStatementTree;
import com.sun.source.tree.MethodInvocationTree;
import javax.inject.Inject;

/**
 * {@code CompilerDirectives.isPartialEvaluationConstant(…)} as a statement, its result discarded
 * (TR-PE-ASSERTIONS). The directive only asks whether the compiler sees a constant; ignoring the
 * answer establishes nothing. {@code CompilerAsserts.partialEvaluationConstant(…)} is the assertion.
 */
@BugPattern(
    name = "TrufflePeConstantQueryIgnored",
    summary = "isPartialEvaluationConstant's result must be used; assert with CompilerAsserts instead",
    severity = BugPattern.SeverityLevel.ERROR)
public final class TrufflePeConstantQueryIgnored extends TruffleChecker
    implements BugChecker.MethodInvocationTreeMatcher {
  /** For {@link java.util.ServiceLoader}; Error Prone itself injects the flags constructor. */
  public TrufflePeConstantQueryIgnored() {
    this(ErrorProneFlags.empty());
  }

  @Inject
  public TrufflePeConstantQueryIgnored(ErrorProneFlags flags) {
    super(flags, "peconstant");
  }

  @Override
  public Description matchMethodInvocation(MethodInvocationTree tree, VisitorState state) {
    if (!Truffle.isDirective(tree, Truffle.DIRECTIVES, state, "isPartialEvaluationConstant")
        || !(state.getPath().getParentPath().getLeaf() instanceof ExpressionStatementTree)
        || skip(state)) {
      return Description.NO_MATCH;
    }
    return report(tree, "The result of isPartialEvaluationConstant is discarded.");
  }
}
