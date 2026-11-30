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
import com.sun.source.tree.ClassTree;
import com.sun.source.tree.CompoundAssignmentTree;
import com.sun.source.tree.ExpressionTree;
import com.sun.source.tree.MethodTree;
import com.sun.source.tree.Tree;
import com.sun.source.tree.UnaryTree;
import com.sun.source.tree.VariableTree;
import com.sun.source.util.TreeScanner;
import com.sun.tools.javac.code.Symbol;
import com.sun.tools.javac.code.Type;
import java.util.Set;
import javax.inject.Inject;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.Modifier;

/**
 * Opt-in. Node fields partial evaluation can't treat as constants (TR-EXECUTION-STATE, #14):
 *
 * <ul>
 *   <li>a non-static field that is none of {@code final}, {@code @CompilationFinal}, {@code @Child},
 *       {@code @Children}: a memory load on every execution, and shared by every activation;
 *   <li>a {@code final} array field without {@code @CompilationFinal}: its elements don't fold
 *       (suggestion), or, when a method writes them, invocation state kept in a shared node.
 * </ul>
 *
 * <p>Fields holding nodes are {@code TruffleNodeChildren}'s, and speculation types {@code
 * TruffleNonConstantNodeState}'s; both are left to those rules. A {@code mutablenode.marker}
 * annotation exempts a field that is mutable on purpose.
 */
@BugPattern(
    name = "TruffleMutableNodeField",
    summary = "Node fields partial evaluation can't treat as constants",
    severity = BugPattern.SeverityLevel.WARNING)
public final class TruffleMutableNodeField extends TruffleChecker implements BugChecker.VariableTreeMatcher {
  private final Set<String> markers;
  private final Set<String> speculation;

  /** For {@link java.util.ServiceLoader}; Error Prone itself injects the flags constructor. */
  public TruffleMutableNodeField() {
    this(ErrorProneFlags.empty());
  }

  @Inject
  public TruffleMutableNodeField(ErrorProneFlags flags) {
    super(flags, "mutablenode");
    this.markers = policy.list("mutablenode.marker");
    this.speculation = policy.owners("nodestate");
  }

  @Override
  public Description matchVariable(VariableTree tree, VisitorState state) {
    var symbol = ASTHelpers.getSymbol(tree);
    if (symbol == null
        || symbol.getKind() != ElementKind.FIELD
        || symbol.getModifiers().contains(Modifier.STATIC)
        || !Truffle.isSubtype(symbol.owner.type, Truffle.NODE, state)
        || Truffle.compilationFinalDimensions(symbol, state) != null
        || ASTHelpers.hasAnnotation(symbol, Truffle.CHILD, state)
        || ASTHelpers.hasAnnotation(symbol, Truffle.CHILDREN, state)) {
      return Description.NO_MATCH;
    }
    for (var marker : markers) {
      if (ASTHelpers.hasAnnotation(symbol, marker, state)) return Description.NO_MATCH;
    }
    var type = symbol.type;
    var element = type instanceof Type.ArrayType array ? array.elemtype : type;
    if (Truffle.isNode(element, state)) return Description.NO_MATCH;
    for (var name : speculation) {
      if (Truffle.isSubtype(type, name, state)) return Description.NO_MATCH;
    }
    var name = symbol.getSimpleName();
    if (!symbol.getModifiers().contains(Modifier.FINAL)) {
      return skip(state)
          ? Description.NO_MATCH
          : report(tree, "'" + name + "' is a mutable node field: compiled code loads it on every execution.");
    }
    if (!(type instanceof Type.ArrayType)) return Description.NO_MATCH;
    if (skip(state)) return Description.NO_MATCH;
    if (writtenOutsideConstruction(symbol, state)) {
      return report(
          tree,
          "'" + name + "' is written per execution: invocation state in a node is shared by every activation and"
              + " context; keep it in a local or the frame.");
    }
    return buildDescription(tree)
        .setMessage(
            "'" + name + "' is a final array without @CompilationFinal(dimensions = …): its elements are loads in"
                + " compiled code. If they are fixed after construction, annotate it so they fold; if they're guest"
                + " storage, mark it with the policy's marker.")
        .overrideSeverity(BugPattern.SeverityLevel.SUGGESTION)
        .build();
  }

  /** Whether a method of the field's class (not a constructor or initializer) writes the array's elements. */
  private static boolean writtenOutsideConstruction(Symbol.VarSymbol field, VisitorState state) {
    ClassTree owner = null;
    for (var tree : state.getPath()) {
      if (tree instanceof ClassTree type && ASTHelpers.getSymbol(type) == field.owner) {
        owner = type;
        break;
      }
    }
    if (owner == null) return false;
    var written = new boolean[1];
    for (var member : owner.getMembers()) {
      if (!(member instanceof MethodTree method) || method.getBody() == null) continue;
      var symbol = ASTHelpers.getSymbol(method);
      if (symbol == null || symbol.isConstructor()) continue;
      method.getBody().accept(
          new TreeScanner<Void, Void>() {
            @Override
            public Void scan(Tree tree, Void unused) {
              if (tree instanceof ClassTree) return null;
              return super.scan(tree, unused);
            }

            private void target(ExpressionTree target) {
              var root = Truffle.arrayRoot(target);
              if (root.depth() > 0 && Truffle.field(root.root()) == field) written[0] = true;
            }

            @Override
            public Void visitAssignment(AssignmentTree node, Void unused) {
              target(node.getVariable());
              return super.visitAssignment(node, unused);
            }

            @Override
            public Void visitCompoundAssignment(CompoundAssignmentTree node, Void unused) {
              target(node.getVariable());
              return super.visitCompoundAssignment(node, unused);
            }

            @Override
            public Void visitUnary(UnaryTree node, Void unused) {
              switch (node.getKind()) {
                case PREFIX_INCREMENT, PREFIX_DECREMENT, POSTFIX_INCREMENT, POSTFIX_DECREMENT ->
                    target(node.getExpression());
                default -> {}
              }
              return super.visitUnary(node, unused);
            }
          },
          null);
      if (written[0]) return true;
    }
    return false;
  }
}
