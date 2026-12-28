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
import com.sun.source.tree.ArrayAccessTree;
import com.sun.source.tree.AssignmentTree;
import com.sun.source.tree.ClassTree;
import com.sun.source.tree.ConditionalExpressionTree;
import com.sun.source.tree.ExpressionTree;
import com.sun.source.tree.IdentifierTree;
import com.sun.source.tree.LambdaExpressionTree;
import com.sun.source.tree.MemberReferenceTree;
import com.sun.source.tree.MemberSelectTree;
import com.sun.source.tree.MethodInvocationTree;
import com.sun.source.tree.MethodTree;
import com.sun.source.tree.NewArrayTree;
import com.sun.source.tree.NewClassTree;
import com.sun.source.tree.ParenthesizedTree;
import com.sun.source.tree.ReturnTree;
import com.sun.source.tree.Tree;
import com.sun.source.tree.TryTree;
import com.sun.source.tree.TypeCastTree;
import com.sun.source.tree.VariableTree;
import com.sun.source.util.TreePath;
import com.sun.source.util.TreeScanner;
import com.sun.tools.javac.code.Symbol;
import com.sun.tools.javac.code.Type;
import dev.elide.trufflecheck.Policy;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import javax.inject.Inject;
import javax.lang.model.element.ElementKind;
import javax.lang.model.type.TypeKind;

/**
 * Borrowed {@code TapeValue} views ({@code truffledatatape} types) point directly into native
 * session or message memory that is freed when the enclosing {@code try}-with-resources block or
 * {@code TapeSession.with(…)} borrow callback closes. Allowing a borrowed {@code TapeValue} to
 * escape via {@code return}, field or outer-variable assignment, outer array/collection mutation,
 * or an escaping lambda/closure leaves a dangling native view.
 */
@BugPattern(
    name = "TruffleDataTapeEscape",
    summary = "Borrowed TapeValue views must not escape their TruffleData session scope",
    severity = BugPattern.SeverityLevel.ERROR)
public final class TruffleDataTapeEscape extends TruffleChecker
    implements BugChecker.ReturnTreeMatcher,
        BugChecker.LambdaExpressionTreeMatcher,
        BugChecker.AssignmentTreeMatcher,
        BugChecker.MethodInvocationTreeMatcher,
        BugChecker.NewClassTreeMatcher,
        BugChecker.VariableTreeMatcher {
  private static final String COLLECTION = "java.util.Collection";
  private static final String MAP = "java.util.Map";
  private static final String ATOMIC_REF = "java.util.concurrent.atomic.AtomicReference";
  private static final String ATOMIC_REF_ARRAY = "java.util.concurrent.atomic.AtomicReferenceArray";
  private static final String THREAD = "java.lang.Thread";
  private static final String EXECUTOR = "java.util.concurrent.Executor";
  private static final String COMPLETABLE_FUTURE = "java.util.concurrent.CompletableFuture";

  private static final Set<String> COLLECTION_MUTATORS =
      Set.of("add", "addFirst", "addLast", "set", "push", "offer", "offerFirst", "offerLast");
  private static final Set<String> MAP_MUTATORS = Set.of("put", "putIfAbsent", "replace");
  private static final Set<String> ATOMIC_MUTATORS =
      Set.of(
          "set",
          "lazySet",
          "getAndSet",
          "compareAndSet",
          "compareAndExchange",
          "compareAndExchangeAcquire",
          "compareAndExchangeRelease",
          "weakCompareAndSetPlain",
          "weakCompareAndSetVolatile",
          "weakCompareAndSetAcquire",
          "weakCompareAndSetRelease");
  private static final Set<String> EXECUTOR_METHODS =
      Set.of("execute", "submit", "invokeAll", "invokeAny");
  private static final Set<String> FUTURE_METHODS = Set.of("runAsync", "supplyAsync");

  private final Set<String> tapeTypes;
  private final Set<String> resourcePackages;
  private final Set<String> snapshotTypes;

  /** For {@link java.util.ServiceLoader}; Error Prone itself injects the flags constructor. */
  public TruffleDataTapeEscape() {
    this(ErrorProneFlags.empty());
  }

  @Inject
  public TruffleDataTapeEscape(ErrorProneFlags flags) {
    super(flags, "truffledatatape");
    this.tapeTypes = policy.owners("truffledatatape");
    this.resourcePackages = policy.list("truffledatatape.resources");
    this.snapshotTypes = policy.list("truffledatatape.snapshots");
  }

  @Override
  public Description matchVariable(VariableTree tree, VisitorState state) {
    var symbol = ASTHelpers.getSymbol(tree);
    if (symbol == null
        || symbol.getKind() != ElementKind.FIELD
        || !symbol.isStatic()
        || !carriesTape(symbol.type, state, 0)
        || skip(state)) {
      return Description.NO_MATCH;
    }
    return report(tree, "A static field cannot safely hold a borrowed TapeValue.");
  }

  @Override
  public Description matchReturn(ReturnTree tree, VisitorState state) {
    if (tree.getExpression() == null) return Description.NO_MATCH;
    var scope = returnedScope(state.getPath(), state);
    if (scope == null) return Description.NO_MATCH;
    var facts = analyzeScope(scope);
    var reason = escapeReason(tree.getExpression(), scope, facts, state, new HashSet<>());
    if (reason == null || skip(state)) return Description.NO_MATCH;
    return report(tree, "Returning " + reason + " escapes the TruffleData session scope.");
  }

  @Override
  public Description matchLambdaExpression(LambdaExpressionTree tree, VisitorState state) {
    if (!(tree.getBody() instanceof ExpressionTree body)
        || !isBorrowCallback(state.getPath(), state)) {
      return Description.NO_MATCH;
    }
    var facts = analyzeScope(tree);
    var reason = escapeReason(body, tree, facts, state, new HashSet<>());
    if (reason == null || skip(state)) return Description.NO_MATCH;
    return report(body, "Returning " + reason + " escapes the TruffleData borrow callback.");
  }

  @Override
  public Description matchAssignment(AssignmentTree tree, VisitorState state) {
    var lhs = strip(tree.getVariable());
    var field = Truffle.field(lhs);
    if (field != null
        && field.isStatic()
        && carriesTape(ASTHelpers.getType(tree.getExpression()), state, 0)) {
      return skip(state)
          ? Description.NO_MATCH
          : report(tree, "Storing a borrowed TapeValue in static field '" + field.getSimpleName() + "' escapes its session.");
    }
    for (var scope : enclosingScopes(state.getPath(), state)) {
      var facts = analyzeScope(scope);
      var target = escapingTarget(lhs, facts);
      if (target == null) continue;
      var reason = escapeReason(tree.getExpression(), scope, facts, state, new HashSet<>());
      if (reason != null) {
        return skip(state)
            ? Description.NO_MATCH
            : report(tree, "Storing " + reason + " in " + target + " escapes the TruffleData session scope.");
      }
    }
    return Description.NO_MATCH;
  }

  @Override
  public Description matchMethodInvocation(MethodInvocationTree tree, VisitorState state) {
    var symbol = ASTHelpers.getSymbol(tree);
    if (symbol == null || tree.getArguments().isEmpty()) return Description.NO_MATCH;
    var scopes = enclosingScopes(state.getPath(), state);
    if (scopes.isEmpty()) return Description.NO_MATCH;
    var name = symbol.getSimpleName().toString();
    var async =
        (EXECUTOR_METHODS.contains(name) && Truffle.isSubtype(symbol.owner.type, EXECUTOR, state))
            || (FUTURE_METHODS.contains(name)
                && Truffle.isSubtype(symbol.owner.type, COMPLETABLE_FUTURE, state));
    var mutates =
        (COLLECTION_MUTATORS.contains(name)
                && Truffle.isSubtype(symbol.owner.type, COLLECTION, state))
            || (MAP_MUTATORS.contains(name) && Truffle.isSubtype(symbol.owner.type, MAP, state))
            || (ATOMIC_MUTATORS.contains(name)
                && (Truffle.isSubtype(symbol.owner.type, ATOMIC_REF, state)
                    || Truffle.isSubtype(symbol.owner.type, ATOMIC_REF_ARRAY, state)));
    if (!async && !mutates) return Description.NO_MATCH;

    for (var scope : scopes) {
      var facts = analyzeScope(scope);
      if (mutates && !receiverOutlives(ASTHelpers.getReceiver(tree), facts)) continue;
      for (var arg : tree.getArguments()) {
        var reason = escapeReason(arg, scope, facts, state, new HashSet<>());
        if (reason != null) {
          if (skip(state)) return Description.NO_MATCH;
          var where = async ? "an asynchronous task" : "'" + symbol.owner.getSimpleName() + "." + name + "'";
          return report(
              tree, "Passing " + reason + " to " + where + " escapes the TruffleData session scope.");
        }
      }
    }
    return Description.NO_MATCH;
  }

  @Override
  public Description matchNewClass(NewClassTree tree, VisitorState state) {
    if (tree.getArguments().isEmpty()) return Description.NO_MATCH;
    var type = ASTHelpers.getType(tree.getIdentifier());
    if (!Truffle.isSubtype(type, THREAD, state)) return Description.NO_MATCH;
    for (var scope : enclosingScopes(state.getPath(), state)) {
      var facts = analyzeScope(scope);
      for (var arg : tree.getArguments()) {
        var reason = escapeReason(arg, scope, facts, state, new HashSet<>());
        if (reason != null) {
          return skip(state)
              ? Description.NO_MATCH
              : report(tree, "Passing " + reason + " to 'new Thread' escapes the TruffleData session scope.");
        }
      }
    }
    return Description.NO_MATCH;
  }

  /** Whether {@code type} is, or is parameterized/arrayed over, a borrowed {@code TapeValue}. */
  private boolean carriesTape(Type type, VisitorState state, int depth) {
    if (type == null
        || depth > 4
        || type.isPrimitive()
        || type.getKind() == TypeKind.VOID
        || type.getKind() == TypeKind.NULL
        || type.getKind() == TypeKind.NONE) {
      return false;
    }
    for (var tape : tapeTypes) {
      if (Truffle.isSubtype(type, tape, state)) return true;
    }
    if (type instanceof Type.ArrayType array) {
      return carriesTape(array.elemtype, state, depth + 1);
    }
    if (type instanceof Type.ClassType cls) {
      for (var arg : cls.getTypeArguments()) {
        var unwrapped =
            arg instanceof Type.WildcardType wildcard ? wildcard.type : arg;
        if (carriesTape(unwrapped, state, depth + 1)) return true;
      }
    }
    return false;
  }

  private boolean isSnapshot(Type type, VisitorState state) {
    if (type == null) return false;
    for (var snap : snapshotTypes) {
      if (Truffle.isSubtype(type, snap, state)) return true;
    }
    return false;
  }

  private boolean isResourceType(Type type) {
    return type != null
        && type.tsym instanceof Symbol.ClassSymbol cls
        && Policy.inPackages(cls.packge().getQualifiedName().toString(), resourcePackages);
  }

  private boolean isTruffleDataTry(TryTree tree) {
    for (var res : tree.getResources()) {
      if (isResourceType(ASTHelpers.getType(res))) return true;
    }
    return false;
  }

  private boolean isBorrowCallback(TreePath path, VisitorState state) {
    if (!(path.getLeaf() instanceof LambdaExpressionTree) && !(path.getLeaf() instanceof NewClassTree)) {
      return false;
    }
    var parent = path.getParentPath() != null ? path.getParentPath().getLeaf() : null;
    if (!(parent instanceof MethodInvocationTree call) || !call.getArguments().contains(path.getLeaf())) {
      return false;
    }
    var symbol = ASTHelpers.getSymbol(call);
    return symbol != null
        && symbol.getSimpleName().contentEquals("with")
        && isResourceType(symbol.owner.type);
  }

  private boolean isInlineBorrowCall(MethodInvocationTree call, VisitorState state) {
    var symbol = ASTHelpers.getSymbol(call);
    if (symbol == null
        || !symbol.getSimpleName().contentEquals("with")
        || !isResourceType(symbol.owner.type)) {
      return false;
    }
    for (var arg : call.getArguments()) {
      var stripped = strip(arg);
      if (stripped instanceof LambdaExpressionTree
          || (stripped instanceof NewClassTree nc && nc.getClassBody() != null)) {
        return true;
      }
    }
    return false;
  }

  /** The innermost borrow scope that {@code returnPath} exits, or null. */
  private Tree returnedScope(TreePath returnPath, VisitorState state) {
    Tree child = returnPath.getLeaf();
    for (var p = returnPath.getParentPath(); p != null; p = p.getParentPath()) {
      var leaf = p.getLeaf();
      if (leaf instanceof TryTree tryTree
          && tryTree.getBlock() == child
          && isTruffleDataTry(tryTree)) {
        return tryTree;
      }
      if (leaf instanceof LambdaExpressionTree) {
        return isBorrowCallback(p, state) ? leaf : null;
      }
      if (leaf instanceof MethodTree) {
        var gp = p.getParentPath();
        var ggp = gp != null ? gp.getParentPath() : null;
        if (gp != null
            && gp.getLeaf() instanceof ClassTree
            && ggp != null
            && ggp.getLeaf() instanceof NewClassTree
            && isBorrowCallback(ggp, state)) {
          return ggp.getLeaf();
        }
        return null;
      }
      child = leaf;
    }
    return null;
  }

  /** All borrow scopes enclosing {@code path}, from innermost to outermost. */
  private List<Tree> enclosingScopes(TreePath path, VisitorState state) {
    var scopes = new ArrayList<Tree>();
    Tree child = path.getLeaf();
    for (var p = path.getParentPath(); p != null; p = p.getParentPath()) {
      var leaf = p.getLeaf();
      if (leaf instanceof TryTree tryTree
          && tryTree.getBlock() == child
          && isTruffleDataTry(tryTree)) {
        scopes.add(tryTree);
      } else if ((leaf instanceof LambdaExpressionTree || leaf instanceof NewClassTree)
          && isBorrowCallback(p, state)) {
        scopes.add(leaf);
      }
      child = leaf;
    }
    return scopes;
  }

  private record ScopeFacts(
      Set<Symbol.VarSymbol> declaredVars,
      Set<Symbol.ClassSymbol> declaredClasses,
      Set<Symbol.VarSymbol> resources,
      Map<Symbol.VarSymbol, List<ExpressionTree>> localValues) {}

  private ScopeFacts analyzeScope(Tree scope) {
    var declaredVars = new HashSet<Symbol.VarSymbol>();
    var declaredClasses = new HashSet<Symbol.ClassSymbol>();
    var resources = new HashSet<Symbol.VarSymbol>();
    var localValues = new HashMap<Symbol.VarSymbol, List<ExpressionTree>>();

    if (scope instanceof TryTree tryTree) {
      for (var res : tryTree.getResources()) {
        if (ASTHelpers.getSymbol(res) instanceof Symbol.VarSymbol sym && isResourceType(sym.type)) {
          resources.add(sym);
        }
      }
    } else if (scope instanceof LambdaExpressionTree lambda) {
      for (var param : lambda.getParameters()) {
        var sym = ASTHelpers.getSymbol(param);
        if (sym != null) resources.add(sym);
      }
    }

    scope.accept(
        new TreeScanner<Void, Void>() {
          @Override
          public Void visitClass(ClassTree node, Void unused) {
            var sym = ASTHelpers.getSymbol(node);
            if (sym != null) declaredClasses.add(sym);
            return super.visitClass(node, unused);
          }

          @Override
          public Void visitVariable(VariableTree node, Void unused) {
            var sym = ASTHelpers.getSymbol(node);
            if (sym != null) {
              declaredVars.add(sym);
              if (node.getInitializer() != null) {
                localValues.computeIfAbsent(sym, k -> new ArrayList<>()).add(node.getInitializer());
              }
            }
            return super.visitVariable(node, unused);
          }

          @Override
          public Void visitAssignment(AssignmentTree node, Void unused) {
            if (ASTHelpers.getSymbol(strip(node.getVariable())) instanceof Symbol.VarSymbol sym) {
              localValues.computeIfAbsent(sym, k -> new ArrayList<>()).add(node.getExpression());
            }
            return super.visitAssignment(node, unused);
          }
        },
        null);
    return new ScopeFacts(declaredVars, declaredClasses, resources, localValues);
  }

  /** Human-readable target description when assigning to {@code lhs} outlives {@code facts}, else null. */
  private static String escapingTarget(ExpressionTree lhs, ScopeFacts facts) {
    if (lhs instanceof ArrayAccessTree) {
      var root = Truffle.arrayRoot(lhs).root();
      if (receiverOutlives(root, facts)) return "outer array '" + root + "'";
      return null;
    }
    var field = Truffle.field(lhs);
    if (field != null) {
      if (field.isStatic()) return "static field '" + field.getSimpleName() + "'";
      if (lhs instanceof MemberSelectTree select) {
        if (receiverOutlives(select.getExpression(), facts)) {
          return "field '" + field.getSimpleName() + "'";
        }
        return null;
      }
      if (!(field.owner instanceof Symbol.ClassSymbol owner)
          || !facts.declaredClasses().contains(owner)) {
        return "field '" + field.getSimpleName() + "'";
      }
      return null;
    }
    if (lhs instanceof IdentifierTree
        && ASTHelpers.getSymbol(lhs) instanceof Symbol.VarSymbol sym
        && !facts.declaredVars().contains(sym)) {
      return "outer variable '" + sym.getSimpleName() + "'";
    }
    return null;
  }

  private static boolean receiverOutlives(ExpressionTree receiver, ScopeFacts facts) {
    if (receiver == null) return true;
    receiver = strip(receiver);
    if (receiver instanceof IdentifierTree id && id.getName().contentEquals("this")) {
      return !(ASTHelpers.getSymbol(id) instanceof Symbol sym
          && sym.owner instanceof Symbol.ClassSymbol cls
          && facts.declaredClasses().contains(cls));
    }
    var sym = ASTHelpers.getSymbol(receiver);
    if (sym instanceof Symbol.VarSymbol variable) {
      if (variable.getKind() == ElementKind.FIELD) {
        return variable.isStatic()
            || !(variable.owner instanceof Symbol.ClassSymbol cls
                && facts.declaredClasses().contains(cls));
      }
      return !facts.declaredVars().contains(variable);
    }
    if (receiver instanceof MemberSelectTree select) {
      return receiverOutlives(select.getExpression(), facts);
    }
    return false;
  }

  /**
   * Why {@code expr} carries or captures a borrowed {@code TapeValue} bound to {@code scope}, or
   * null when {@code expr} is owned.
   */
  private String escapeReason(
      ExpressionTree expr,
      Tree scope,
      ScopeFacts facts,
      VisitorState state,
      Set<Symbol.VarSymbol> seen) {
    expr = strip(expr);
    if (expr == null) return null;

    if (expr instanceof TypeCastTree cast) {
      return escapeReason(cast.getExpression(), scope, facts, state, seen);
    }
    if (expr instanceof ConditionalExpressionTree cond) {
      var left = escapeReason(cond.getTrueExpression(), scope, facts, state, seen);
      return left != null
          ? left
          : escapeReason(cond.getFalseExpression(), scope, facts, state, seen);
    }

    // Heap snapshot roots (`snapshot.root()`) own their backing HeapTape.
    if (expr instanceof MethodInvocationTree call) {
      if (isInlineBorrowCall(call, state)) return null;
      var sym = ASTHelpers.getSymbol(call);
      if (sym != null
          && sym.getSimpleName().contentEquals("root")
          && call.getArguments().isEmpty()
          && isSnapshot(ASTHelpers.getType(ASTHelpers.getReceiver(call)), state)) {
        return null;
      }
    }

    // Local alias resolution (`var x = snapshot.root()`, `Object x = msg.root()`, `var fn = () -> root...`).
    if (expr instanceof IdentifierTree
        && ASTHelpers.getSymbol(expr) instanceof Symbol.VarSymbol variable
        && facts.declaredVars().contains(variable)) {
      var assigned = facts.localValues().get(variable);
      if (assigned != null && !assigned.isEmpty() && seen.add(variable)) {
        String aliasReason = null;
        var allSnapshots = true;
        for (var rhs : assigned) {
          var r = escapeReason(rhs, scope, facts, state, seen);
          if (r != null && aliasReason == null) aliasReason = r;
          if (!isDirectSnapshotRoot(rhs, state)) allSnapshots = false;
        }
        if (allSnapshots) return null;
        if (aliasReason != null) return aliasReason;
      }
    }

    if (carriesTape(ASTHelpers.getType(expr), state, 0)) {
      return "a borrowed TapeValue";
    }

    if (expr instanceof NewArrayTree array && array.getInitializers() != null) {
      for (var item : array.getInitializers()) {
        if (escapeReason(item, scope, facts, state, seen) != null) {
          return "an array holding a borrowed TapeValue";
        }
      }
    }

    if (expr instanceof MethodInvocationTree call && containerFactory(call)) {
      for (var arg : call.getArguments()) {
        if (escapeReason(arg, scope, facts, state, seen) != null) {
          return "a container holding a borrowed TapeValue";
        }
      }
    }

    if (expr instanceof LambdaExpressionTree
        || expr instanceof MemberReferenceTree
        || (expr instanceof NewClassTree nc && nc.getClassBody() != null)) {
      if (capturesBorrowed(expr, facts, state)) {
        return "a closure capturing a borrowed TapeValue";
      }
    }
    return null;
  }

  private boolean isDirectSnapshotRoot(ExpressionTree expr, VisitorState state) {
    expr = strip(expr);
    if (!(expr instanceof MethodInvocationTree call)) return false;
    var sym = ASTHelpers.getSymbol(call);
    return sym != null
        && sym.getSimpleName().contentEquals("root")
        && call.getArguments().isEmpty()
        && isSnapshot(ASTHelpers.getType(ASTHelpers.getReceiver(call)), state);
  }

  private static boolean containerFactory(MethodInvocationTree call) {
    var sym = ASTHelpers.getSymbol(call);
    if (sym == null || !sym.isStatic() || !(sym.owner instanceof Symbol.ClassSymbol owner)) {
      return false;
    }
    var type = owner.getQualifiedName().toString();
    var name = sym.getSimpleName().toString();
    return ((type.equals("java.util.List")
                || type.equals("java.util.Set")
                || type.equals("java.util.Map"))
            && (name.equals("of") || name.equals("copyOf") || name.equals("entry")))
        || (type.equals("java.util.Arrays") && name.equals("asList"))
        || (type.equals("java.util.Optional") && (name.equals("of") || name.equals("ofNullable")))
        || (type.equals("java.util.Collections") && name.startsWith("singleton"));
  }

  /** Whether a closure/anonymous class references a borrowed TapeValue or a resource of {@code facts}. */
  private boolean capturesBorrowed(ExpressionTree closure, ScopeFacts facts, VisitorState state) {
    var localDecls = new HashSet<Symbol.VarSymbol>();
    closure.accept(
        new TreeScanner<Void, Void>() {
          @Override
          public Void visitVariable(VariableTree node, Void unused) {
            var sym = ASTHelpers.getSymbol(node);
            if (sym != null) localDecls.add(sym);
            return super.visitVariable(node, unused);
          }
        },
        null);

    if (closure instanceof MemberReferenceTree ref) {
      var qual = ref.getQualifierExpression();
      if (qual != null && carriesTape(ASTHelpers.getType(qual), state, 0) && !isDirectSnapshotRoot(qual, state)) {
        return true;
      }
      if (ASTHelpers.getSymbol(qual) instanceof Symbol.VarSymbol sym && facts.resources().contains(sym)) {
        return true;
      }
    }

    var captured = new boolean[1];
    closure.accept(
        new TreeScanner<Void, Void>() {
          @Override
          public Void visitIdentifier(IdentifierTree node, Void unused) {
            if (ASTHelpers.getSymbol(node) instanceof Symbol.VarSymbol sym
                && !localDecls.contains(sym)) {
              if (facts.resources().contains(sym)) {
                captured[0] = true;
              } else if (carriesTape(sym.type, state, 0)) {
                var assigned = facts.localValues().get(sym);
                var snapshotOnly =
                    assigned != null
                        && !assigned.isEmpty()
                        && assigned.stream().allMatch(rhs -> isDirectSnapshotRoot(rhs, state));
                if (!snapshotOnly) captured[0] = true;
              } else if (facts.declaredVars().contains(sym)) {
                var assigned = facts.localValues().get(sym);
                if (assigned != null) {
                  for (var rhs : assigned) {
                    if (escapeReason(rhs, closure, facts, state, new HashSet<>(Set.of(sym))) != null) {
                      captured[0] = true;
                    }
                  }
                }
              }
            }
            return super.visitIdentifier(node, unused);
          }
        },
        null);
    return captured[0];
  }

  private static ExpressionTree strip(ExpressionTree tree) {
    while (tree instanceof ParenthesizedTree parens) tree = parens.getExpression();
    return tree;
  }
}
