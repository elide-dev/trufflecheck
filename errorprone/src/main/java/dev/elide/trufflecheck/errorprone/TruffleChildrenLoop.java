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
import com.sun.source.tree.BinaryTree;
import com.sun.source.tree.ClassTree;
import com.sun.source.tree.DoWhileLoopTree;
import com.sun.source.tree.EnhancedForLoopTree;
import com.sun.source.tree.ExpressionTree;
import com.sun.source.tree.ForLoopTree;
import com.sun.source.tree.IdentifierTree;
import com.sun.source.tree.LambdaExpressionTree;
import com.sun.source.tree.MemberSelectTree;
import com.sun.source.tree.MethodInvocationTree;
import com.sun.source.tree.MethodTree;
import com.sun.source.tree.ParenthesizedTree;
import com.sun.source.tree.Tree;
import com.sun.source.tree.WhileLoopTree;
import com.sun.source.util.TreeScanner;
import com.sun.tools.javac.code.Symbol;
import java.util.ArrayList;
import java.util.List;
import javax.inject.Inject;
import javax.lang.model.element.ElementKind;

/**
 * Loops over {@code @Children} and {@code @ExplodeLoop} hygiene (TR-LOOP-EXPLOSION):
 *
 * <ul>
 *   <li>a loop over a {@code @Children} array in compiled code without {@code @ExplodeLoop} leaves
 *       each {@code children[i].execute…} an unresolvable virtual call;
 *   <li>a loop of an {@code @ExplodeLoop} method ({@code for}, enhanced {@code for}, {@code while}
 *       or {@code do}; the annotation covers every loop originating in the method) bounded by a
 *       parameter or local (not provably a PE constant via {@code
 *       CompilerAsserts.partialEvaluationConstant}) may explode without bound and bail out;
 *   <li>{@code MERGE_EXPLODE} without {@code CompilerDirectives.mergeExplodeKey(…)} (Truffle 25.5);
 *   <li>a {@code MERGE_EXPLODE} method with more loops than its dispatch loop: the bytecode
 *       explosion strategy also applies to the helper loops.
 * </ul>
 */
@BugPattern(
    name = "TruffleChildrenLoop",
    summary = "Loops over @Children need @ExplodeLoop, and exploded loops need constant bounds",
    severity = BugPattern.SeverityLevel.WARNING)
public final class TruffleChildrenLoop extends TruffleChecker
    implements BugChecker.EnhancedForLoopTreeMatcher,
        BugChecker.ForLoopTreeMatcher,
        BugChecker.WhileLoopTreeMatcher,
        BugChecker.DoWhileLoopTreeMatcher,
        BugChecker.MethodTreeMatcher {
  private static final String MERGE = "MERGE_EXPLODE";

  /** For {@link java.util.ServiceLoader}; Error Prone itself injects the flags constructor. */
  public TruffleChildrenLoop() {
    this(ErrorProneFlags.empty());
  }

  @Inject
  public TruffleChildrenLoop(ErrorProneFlags flags) {
    super(flags, "loop");
  }

  /** The explosion kind covering the current loop: its method's, with no lambda or class between. */
  private static String explosion(VisitorState state) {
    var method = Truffle.enclosingMethod(state);
    return method == null ? null : Truffle.explodeKind(ASTHelpers.getSymbol(method));
  }

  private static boolean isChildren(ExpressionTree tree, VisitorState state) {
    var field = Truffle.field(tree);
    return field != null && ASTHelpers.hasAnnotation(field, Truffle.CHILDREN, state);
  }

  private static ExpressionTree strip(ExpressionTree tree) {
    while (tree instanceof ParenthesizedTree parens) tree = parens.getExpression();
    return tree;
  }

  /** The array whose {@code .length} bounds {@code i < x.length}, or null. */
  private static ExpressionTree lengthOf(ExpressionTree condition) {
    if (strip(condition) instanceof BinaryTree binary
        && strip(binary.getRightOperand()) instanceof MemberSelectTree select
        && select.getIdentifier().contentEquals("length")) {
      return select.getExpression();
    }
    return null;
  }

  @Override
  public Description matchEnhancedForLoop(EnhancedForLoopTree tree, VisitorState state) {
    return check(tree, tree.getExpression(), state);
  }

  @Override
  public Description matchForLoop(ForLoopTree tree, VisitorState state) {
    return condition(tree, tree.getCondition(), state);
  }

  @Override
  public Description matchWhileLoop(WhileLoopTree tree, VisitorState state) {
    return condition(tree, tree.getCondition(), state);
  }

  @Override
  public Description matchDoWhileLoop(DoWhileLoopTree tree, VisitorState state) {
    return condition(tree, tree.getCondition(), state);
  }

  private Description condition(Tree loop, ExpressionTree condition, VisitorState state) {
    if (condition == null) return Description.NO_MATCH;
    var bound = lengthOf(condition);
    if (bound != null) return check(loop, bound, state);
    // i < n with n a parameter or local, inside @ExplodeLoop.
    if (strip(condition) instanceof BinaryTree binary
        && strip(binary.getRightOperand()) instanceof IdentifierTree name
        && ASTHelpers.getSymbol(name) instanceof Symbol.VarSymbol variable
        && variable.getKind() != ElementKind.FIELD
        && boundChecked(loop, state)
        && !constant(variable, state)
        && !skip(state)) {
      return report(loop, "'" + variable.getSimpleName() + "' bounds an exploded loop but isn't asserted constant.");
    }
    return Description.NO_MATCH;
  }

  /**
   * Whether the loop's bound must be a PE constant: any loop of an exploded method, except, under
   * {@code MERGE_EXPLODE}, the keyed dispatch loop (merging on the key bounds it) and the extra
   * loops, which {@link #matchMethod} reports on their own.
   */
  private static boolean boundChecked(Tree loop, VisitorState state) {
    var kind = explosion(state);
    if (kind == null) return false;
    if (!kind.equals(MERGE)) return true;
    var method = Truffle.enclosingMethod(state);
    var loops = loops(method);
    var dispatch = dispatchLoop(method, loops, state);
    return dispatch == null && !loops.isEmpty() && loops.get(0) == loop;
  }

  private Description check(Tree loop, ExpressionTree array, VisitorState state) {
    if (explosion(state) != null) {
      var symbol = ASTHelpers.getSymbol(array);
      if (symbol instanceof Symbol.VarSymbol variable
          && variable.getKind() != ElementKind.FIELD
          && boundChecked(loop, state)
          && !constant(variable, state)
          && !skip(state)) {
        return report(loop, "'" + variable.getSimpleName() + "' bounds an exploded loop but isn't asserted constant.");
      }
      return Description.NO_MATCH;
    }
    if (!isChildren(array, state) || skip(state) || !Truffle.inPartialEvaluation(state)) {
      return Description.NO_MATCH;
    }
    return report(loop, "Loops over @Children must be @ExplodeLoop.");
  }

  /** {@code CompilerAsserts.partialEvaluationConstant(x)} somewhere in the enclosing method. */
  private static boolean constant(Symbol.VarSymbol variable, VisitorState state) {
    var method = ASTHelpers.findEnclosingNode(state.getPath(), MethodTree.class);
    if (method == null || method.getBody() == null) return false;
    var found = new boolean[1];
    method.getBody().accept(
        new TreeScanner<Void, Void>() {
          @Override
          public Void visitMethodInvocation(MethodInvocationTree call, Void unused) {
            if (Truffle.isDirective(call, Truffle.ASSERTS, state, "partialEvaluationConstant")) {
              for (var argument : call.getArguments()) {
                var root = argument;
                while (root instanceof MemberSelectTree select) root = select.getExpression();
                if (ASTHelpers.getSymbol(root) == variable) found[0] = true;
              }
            }
            return super.visitMethodInvocation(call, unused);
          }
        },
        null);
    return found[0];
  }

  /** The loops originating in a method, in source order, not counting lambdas and nested classes. */
  private static List<Tree> loops(MethodTree method) {
    List<Tree> loops = new ArrayList<>();
    if (method == null || method.getBody() == null) return loops;
    method.getBody().accept(
        new TreeScanner<Void, Void>() {
          @Override
          public Void scan(Tree tree, Void unused) {
            if (tree instanceof LambdaExpressionTree || tree instanceof ClassTree) return null;
            if (tree instanceof ForLoopTree
                || tree instanceof EnhancedForLoopTree
                || tree instanceof WhileLoopTree
                || tree instanceof DoWhileLoopTree) {
              loops.add(tree);
            }
            return super.scan(tree, unused);
          }
        },
        null);
    return loops;
  }

  private static boolean mergeKeyed(Tree tree, VisitorState state) {
    var keyed = new boolean[1];
    tree.accept(
        new TreeScanner<Void, Void>() {
          @Override
          public Void visitMethodInvocation(MethodInvocationTree call, Void unused) {
            if (Truffle.isDirective(call, Truffle.DIRECTIVES, state, "mergeExplodeKey")) keyed[0] = true;
            return super.visitMethodInvocation(call, unused);
          }
        },
        null);
    return keyed[0];
  }

  /** The outermost loop that calls {@code mergeExplodeKey}, or null. */
  private static Tree dispatchLoop(MethodTree method, List<Tree> loops, VisitorState state) {
    for (var loop : loops) {
      if (mergeKeyed(loop, state)) return loop;
    }
    return null;
  }

  /**
   * {@code @ExplodeLoop(kind = MERGE_EXPLODE)}: without {@code mergeExplodeKey}, and with loops other
   * than the dispatch loop (the keyed loop, else the first).
   */
  @Override
  public Description matchMethod(MethodTree tree, VisitorState state) {
    var symbol = ASTHelpers.getSymbol(tree);
    if (symbol == null || tree.getBody() == null || !MERGE.equals(Truffle.explodeKind(symbol))) {
      return Description.NO_MATCH;
    }
    if (skip(state)) return Description.NO_MATCH;
    var loops = loops(tree);
    var dispatch = dispatchLoop(tree, loops, state);
    if (dispatch == null && !loops.isEmpty()) dispatch = loops.get(0);
    for (var loop : loops) {
      if (loop == dispatch) continue;
      state.reportMatch(
          report(
              loop,
              "MERGE_EXPLODE also explodes this loop, which isn't the dispatch loop. Move it to its own method with the"
                  + " explosion kind its control flow needs (FULL_UNROLL for a fixed-size loop); a small dispatch"
                  + " helper that must join the caller's explosion can be marked @CompilerDirectives.EarlyInline"
                  + " (25.1+)."));
    }
    return mergeKeyed(tree.getBody(), state)
        ? Description.NO_MATCH
        : report(tree, "MERGE_EXPLODE loops must mark their merge key with CompilerDirectives.mergeExplodeKey(…).");
  }
}
