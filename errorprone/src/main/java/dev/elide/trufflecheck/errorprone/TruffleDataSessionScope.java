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
import com.sun.source.tree.AssignmentTree;
import com.sun.source.tree.BlockTree;
import com.sun.source.tree.ClassTree;
import com.sun.source.tree.ConditionalExpressionTree;
import com.sun.source.tree.ExpressionTree;
import com.sun.source.tree.LambdaExpressionTree;
import com.sun.source.tree.MemberReferenceTree;
import com.sun.source.tree.MethodInvocationTree;
import com.sun.source.tree.MethodTree;
import com.sun.source.tree.NewClassTree;
import com.sun.source.tree.ParenthesizedTree;
import com.sun.source.tree.ReturnTree;
import com.sun.source.tree.SwitchExpressionTree;
import com.sun.source.tree.Tree;
import com.sun.source.tree.TryTree;
import com.sun.source.tree.TypeCastTree;
import com.sun.source.tree.VariableTree;
import com.sun.source.tree.YieldTree;
import com.sun.source.util.TreePath;
import com.sun.source.util.TreeScanner;
import com.sun.tools.javac.code.Symbol;
import com.sun.tools.javac.code.Type;
import java.util.Set;
import javax.inject.Inject;
import javax.lang.model.element.ElementKind;
import javax.lang.model.type.TypeKind;

/**
 * Native TruffleData sessions, streams, messages and mappings ({@code truffledatasession} types)
 * hold off-heap arenas that must be released deterministically: opened in a {@code try}-with-resources
 * statement, returned directly from a factory helper, or closed explicitly.
 */
@BugPattern(
    name = "TruffleDataSessionScope",
    summary = "Open native TruffleData sessions and messages in try-with-resources",
    severity = BugPattern.SeverityLevel.ERROR)
public final class TruffleDataSessionScope extends TruffleChecker
    implements BugChecker.MethodInvocationTreeMatcher, BugChecker.NewClassTreeMatcher {
  private final Set<String> sessionTypes;

  /** For {@link java.util.ServiceLoader}; Error Prone itself injects the flags constructor. */
  public TruffleDataSessionScope() {
    this(ErrorProneFlags.empty());
  }

  @Inject
  public TruffleDataSessionScope(ErrorProneFlags flags) {
    super(flags, "truffledatasession");
    this.sessionTypes = policy.owners("truffledatasession");
  }

  @Override
  public Description matchMethodInvocation(MethodInvocationTree tree, VisitorState state) {
    return check(tree, state);
  }

  @Override
  public Description matchNewClass(NewClassTree tree, VisitorState state) {
    return check(tree, state);
  }

  private boolean isSession(Type type, VisitorState state) {
    if (type == null || type.getKind() == TypeKind.NULL || type.getKind() == TypeKind.NONE) {
      return false;
    }
    for (var listed : sessionTypes) {
      if (Truffle.isSubtype(type, listed, state)) return true;
    }
    return false;
  }

  /** Whether {@code call} forwards a session argument (e.g. {@code Objects.requireNonNull(session)}). */
  private boolean forwardsSessionArgument(MethodInvocationTree call, VisitorState state) {
    for (var arg : call.getArguments()) {
      if (isSession(ASTHelpers.getType(arg), state)) return true;
    }
    return false;
  }

  private Description check(ExpressionTree tree, VisitorState state) {
    if (!isSession(ASTHelpers.getType(tree), state)) return Description.NO_MATCH;
    if (tree instanceof MethodInvocationTree call && forwardsSessionArgument(call, state)) {
      return Description.NO_MATCH;
    }
    var topPath = unwrapTop(state.getPath(), state);
    var top = topPath.getLeaf();
    var parentPath = topPath.getParentPath();
    if (parentPath == null) return Description.NO_MATCH;
    var parent = parentPath.getLeaf();

    // 1. Resource variable in try-with-resources: `try (var s = JsonSession.open())`.
    if (parent instanceof VariableTree variable
        && parentPath.getParentPath() != null
        && parentPath.getParentPath().getLeaf() instanceof TryTree tryTree
        && tryTree.getResources().contains(variable)) {
      return Description.NO_MATCH;
    }

    // 2. Direct return from a helper factory method or non-void lambda (`Supplier<JsonSession>`).
    if (parent instanceof ReturnTree) return Description.NO_MATCH;
    if (parent instanceof LambdaExpressionTree lambda
        && lambda.getBody() == top
        && nonVoidLambda(lambda, state)) {
      return Description.NO_MATCH;
    }

    // 3. Assigned to a local variable or field that is explicitly closed, put in `try (s)`, or returned.
    var target = assignedTarget(top, parent);
    if (target != null) {
      if (target.getKind() == ElementKind.LOCAL_VARIABLE && localManaged(target, topPath)) {
        return Description.NO_MATCH;
      }
      if (target.getKind() == ElementKind.FIELD && fieldClosed(target, topPath)) {
        return Description.NO_MATCH;
      }
    }

    if (skip(state)) return Description.NO_MATCH;
    return report(tree, "'" + display(tree) + "' opens a native session outside try-with-resources.");
  }

  /** Walks up through parens, casts, ternary branches, switch-expression yields, and session wrappers. */
  private TreePath unwrapTop(TreePath path, VisitorState state) {
    var current = path;
    while (current.getParentPath() != null) {
      var leaf = current.getLeaf();
      var parentPath = current.getParentPath();
      var parent = parentPath.getLeaf();
      if (parent instanceof ParenthesizedTree || parent instanceof TypeCastTree) {
        current = parentPath;
      } else if (parent instanceof ConditionalExpressionTree cond && cond.getCondition() != leaf) {
        current = parentPath;
      } else if (parent instanceof YieldTree
          && parentPath.getParentPath() != null
          && parentPath.getParentPath().getLeaf() instanceof SwitchExpressionTree) {
        current = parentPath.getParentPath();
      } else if (parent instanceof MethodInvocationTree call
          && call.getArguments().contains(leaf)
          && isSession(ASTHelpers.getType(call), state)) {
        current = parentPath;
      } else {
        break;
      }
    }
    return current;
  }

  private static boolean nonVoidLambda(LambdaExpressionTree lambda, VisitorState state) {
    var type = ASTHelpers.getType(lambda);
    if (type == null) return false;
    var descriptor = state.getTypes().findDescriptorType(type);
    return descriptor != null && descriptor.getReturnType().getKind() != TypeKind.VOID;
  }

  private static Symbol.VarSymbol assignedTarget(Tree value, Tree parent) {
    if (parent instanceof VariableTree variable && variable.getInitializer() == value) {
      return ASTHelpers.getSymbol(variable);
    }
    if (parent instanceof AssignmentTree assignment && assignment.getExpression() == value) {
      return ASTHelpers.getSymbol(assignment.getVariable()) instanceof Symbol.VarSymbol sym ? sym : null;
    }
    return null;
  }

  /** Whether {@code local} is used in Java 9 `try (local)`, returned, or explicitly closed. */
  private static boolean localManaged(Symbol.VarSymbol local, TreePath from) {
    Tree container = null;
    for (var p = from; p != null; p = p.getParentPath()) {
      var leaf = p.getLeaf();
      if (leaf instanceof MethodTree method) {
        container = method.getBody();
        break;
      }
      if (leaf instanceof LambdaExpressionTree lambda) {
        container = lambda.getBody();
        break;
      }
      if (leaf instanceof BlockTree block
          && p.getParentPath() != null
          && p.getParentPath().getLeaf() instanceof ClassTree) {
        container = block;
        break;
      }
    }
    if (container == null) return false;
    return closesOrReturns(container, local, true);
  }

  /** Whether the owning class closes {@code field} (e.g. in {@code close()}). */
  private static boolean fieldClosed(Symbol.VarSymbol field, TreePath from) {
    for (var p = from; p != null; p = p.getParentPath()) {
      if (p.getLeaf() instanceof ClassTree cls && ASTHelpers.getSymbol(cls) == field.owner) {
        return closesOrReturns(cls, field, false);
      }
    }
    return false;
  }

  private static boolean closesOrReturns(Tree root, Symbol.VarSymbol symbol, boolean allowReturn) {
    var managed = new boolean[1];
    root.accept(
        new TreeScanner<Void, Void>() {
          @Override
          public Void visitTry(TryTree node, Void unused) {
            for (var res : node.getResources()) {
              if (ASTHelpers.getSymbol(res) == symbol) managed[0] = true;
            }
            return super.visitTry(node, unused);
          }

          @Override
          public Void visitReturn(ReturnTree node, Void unused) {
            if (allowReturn && referencesSymbol(node.getExpression(), symbol)) managed[0] = true;
            return super.visitReturn(node, unused);
          }

          @Override
          public Void visitMethodInvocation(MethodInvocationTree node, Void unused) {
            var called = ASTHelpers.getSymbol(node);
            if (called != null
                && called.getSimpleName().contentEquals("close")
                && node.getArguments().isEmpty()
                && ASTHelpers.getSymbol(ASTHelpers.getReceiver(node)) == symbol) {
              managed[0] = true;
            }
            return super.visitMethodInvocation(node, unused);
          }

          @Override
          public Void visitMemberReference(MemberReferenceTree node, Void unused) {
            if (node.getName().contentEquals("close")
                && ASTHelpers.getSymbol(node.getQualifierExpression()) == symbol) {
              managed[0] = true;
            }
            return super.visitMemberReference(node, unused);
          }
        },
        null);
    return managed[0];
  }

  private static boolean referencesSymbol(ExpressionTree expr, Symbol.VarSymbol symbol) {
    while (expr instanceof ParenthesizedTree || expr instanceof TypeCastTree) {
      expr =
          expr instanceof ParenthesizedTree parens
              ? parens.getExpression()
              : ((TypeCastTree) expr).getExpression();
    }
    if (expr instanceof ConditionalExpressionTree cond) {
      return referencesSymbol(cond.getTrueExpression(), symbol)
          || referencesSymbol(cond.getFalseExpression(), symbol);
    }
    return expr != null && ASTHelpers.getSymbol(expr) == symbol;
  }

  private static String display(ExpressionTree tree) {
    if (tree instanceof NewClassTree creation) {
      var type = ASTHelpers.getType(creation.getIdentifier());
      return "new " + (type != null ? type.tsym.getSimpleName() : creation.getIdentifier());
    }
    var symbol = ASTHelpers.getSymbol(tree);
    if (symbol != null && symbol.owner != null) {
      return symbol.owner.getSimpleName() + "." + symbol.getSimpleName();
    }
    return tree.toString();
  }
}
