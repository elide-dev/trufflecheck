/*
 * Copyright (c) 2024-2026 Elide Technologies, Inc.
 * SPDX-License-Identifier: Apache-2.0 OR MIT
 */

package dev.elide.trufflecheck.errorprone;

import com.google.errorprone.ErrorProneFlags;
import com.google.errorprone.VisitorState;
import com.google.errorprone.util.ASTHelpers;
import com.sun.source.tree.ArrayAccessTree;
import com.sun.source.tree.AssignmentTree;
import com.sun.source.tree.BlockTree;
import com.sun.source.tree.CatchTree;
import com.sun.source.tree.ClassTree;
import com.sun.source.tree.ExpressionStatementTree;
import com.sun.source.tree.ExpressionTree;
import com.sun.source.tree.IdentifierTree;
import com.sun.source.tree.IfTree;
import com.sun.source.tree.LambdaExpressionTree;
import com.sun.source.tree.MemberReferenceTree;
import com.sun.source.tree.MemberSelectTree;
import com.sun.source.tree.MethodInvocationTree;
import com.sun.source.tree.MethodTree;
import com.sun.source.tree.ParenthesizedTree;
import com.sun.source.tree.StatementTree;
import com.sun.source.tree.Tree;
import com.sun.source.tree.UnaryTree;
import com.sun.source.tree.VariableTree;
import com.sun.source.util.TreePath;
import com.sun.tools.javac.code.Symbol;
import com.sun.tools.javac.code.Type;
import java.util.Set;
import java.util.function.Predicate;
import javax.lang.model.element.Modifier;

/** Truffle API names and the shared notion of "code partial evaluation may reach". */
final class Truffle {
  static final String NODE = "com.oracle.truffle.api.nodes.Node";
  static final String NODE_INTERFACE = "com.oracle.truffle.api.nodes.NodeInterface";
  static final String ROOT_NODE = "com.oracle.truffle.api.nodes.RootNode";
  static final String CHILD = "com.oracle.truffle.api.nodes.Node.Child";
  static final String CHILDREN = "com.oracle.truffle.api.nodes.Node.Children";
  static final String DIRECTIVES = "com.oracle.truffle.api.CompilerDirectives";
  static final String ASSERTS = "com.oracle.truffle.api.CompilerAsserts";
  static final String HOST_DIRECTIVES = "com.oracle.truffle.api.HostCompilerDirectives";
  static final String SPECIALIZATION = "com.oracle.truffle.api.dsl.Specialization";
  static final String FALLBACK = "com.oracle.truffle.api.dsl.Fallback";
  static final String BOUNDARY = DIRECTIVES + ".TruffleBoundary";
  static final String COMPILATION_FINAL = DIRECTIVES + ".CompilationFinal";
  static final String EXPLODE_LOOP = "com.oracle.truffle.api.nodes.ExplodeLoop";
  static final String EXPORT_LIBRARY = "com.oracle.truffle.api.library.ExportLibrary";
  static final String EXPORT_MESSAGE = "com.oracle.truffle.api.library.ExportMessage";
  static final String GENERATED_BY = "com.oracle.truffle.api.dsl.GeneratedBy";
  static final String VIRTUAL_FRAME = "com.oracle.truffle.api.frame.VirtualFrame";
  static final String SLOW_PATH_EXCEPTION = "com.oracle.truffle.api.nodes.SlowPathException";

  private Truffle() {}

  static boolean isSubtype(Type type, String supertype, VisitorState state) {
    var target = state.getTypeFromString(supertype);
    return type != null && target != null && ASTHelpers.isSubtype(type, target, state);
  }

  /** Nodes and node interfaces: anything a {@code @Child} field may hold. */
  static boolean isNode(Type type, VisitorState state) {
    return isSubtype(type, NODE_INTERFACE, state) || isSubtype(type, NODE, state);
  }

  /** Inside a class carrying Truffle DSL's {@code @GeneratedBy}. */
  static boolean inGeneratedCode(VisitorState state) {
    for (var tree : state.getPath()) {
      if (tree instanceof ClassTree type
          && ASTHelpers.hasAnnotation(ASTHelpers.getSymbol(type), GENERATED_BY, state)) {
        return true;
      }
    }
    return false;
  }

  /** {@code CompilerDirectives.<name>()} with no receiver other than the class. */
  static boolean isDirective(ExpressionTree tree, String owner, VisitorState state, String... names) {
    if (!(tree instanceof MethodInvocationTree call)) return false;
    var symbol = ASTHelpers.getSymbol(call);
    if (symbol == null || !symbol.owner.getQualifiedName().contentEquals(owner)) return false;
    for (var name : names) {
      if (symbol.getSimpleName().contentEquals(name)) return true;
    }
    return false;
  }

  static boolean isTransfer(StatementTree statement, VisitorState state) {
    return statement instanceof ExpressionStatementTree expression
        && isDirective(
            expression.getExpression(),
            DIRECTIVES,
            state,
            "transferToInterpreter",
            "transferToInterpreterAndInvalidate");
  }

  private static ExpressionTree strip(ExpressionTree tree) {
    while (tree instanceof ParenthesizedTree parens) tree = parens.getExpression();
    return tree;
  }

  /**
   * {@code inInterpreter()}, {@code HostCompilerDirectives.inInterpreterFastPath()} or {@code
   * !inCompiledCode()}: the guarded branch never compiles.
   */
  private static boolean interpreterOnly(ExpressionTree condition, VisitorState state) {
    condition = strip(condition);
    if (isDirective(condition, DIRECTIVES, state, "inInterpreter")
        || isDirective(condition, HOST_DIRECTIVES, state, "inInterpreterFastPath")) {
      return true;
    }
    return condition instanceof UnaryTree not
        && not.getKind() == Tree.Kind.LOGICAL_COMPLEMENT
        && isDirective(strip(not.getExpression()), DIRECTIVES, state, "inCompiledCode");
  }

  /** {@code if (inCompiledCode()) … else <interpreter-only>}. */
  private static boolean compiledOnly(ExpressionTree condition, VisitorState state) {
    return isDirective(strip(condition), DIRECTIVES, state, "inCompiledCode");
  }

  /** The method or lambda whose body holds the current path, or null. */
  static MethodTree enclosingMethod(VisitorState state) {
    for (var tree : state.getPath()) {
      if (tree instanceof LambdaExpressionTree) return null;
      if (tree instanceof MethodTree method) return method;
      if (tree instanceof ClassTree) return null;
    }
    return null;
  }

  /**
   * Whether partial evaluation may reach the current path: a method of a {@code Node} (static or
   * not), or an {@code @ExportMessage} method, that is not a {@code @TruffleBoundary}, a constructor
   * or initializer, or a metadata override ({@code compiled.metadata}); outside a lambda, not after
   * {@code transferToInterpreter*()} in an enclosing block, not in a branch guarded by {@code
   * inInterpreter()}, and not in a {@code catch (SlowPathException …)} handler.
   */
  static boolean inPartialEvaluation(VisitorState state) {
    return inPartialEvaluation(state.getPath(), state);
  }

  static boolean inPartialEvaluation(TreePath path, VisitorState state) {
    var method = compiledLocally(path, state);
    return method != null && compiledMethod(method, state);
  }

  /**
   * The path of the method enclosing {@code path}, or null when the path is not compiled whatever
   * the method: in a lambda, after {@code transferToInterpreter*()} in an enclosing block, in an
   * interpreter-only branch, in {@code shouldNotReachHere(…)} arguments, or in a {@code catch
   * (SlowPathException …)} handler.
   */
  static TreePath compiledLocally(TreePath path, VisitorState state) {
    Tree child = path.getLeaf();
    for (var parent = path.getParentPath(); parent != null; parent = parent.getParentPath()) {
      var tree = parent.getLeaf();
      if (tree instanceof LambdaExpressionTree || tree instanceof ClassTree) return null;
      if (tree instanceof BlockTree block) {
        for (var statement : block.getStatements()) {
          if (statement == child) break;
          if (isTransfer(statement, state)) return null;
        }
      }
      // A SlowPathException (or UnexpectedResultException) handler: compiled code deoptimizes at the throw.
      if (slowPathHandler(tree, child, state)) return null;
      if (tree instanceof IfTree branch
          && ((branch.getThenStatement() == child && interpreterOnly(branch.getCondition(), state))
              || (branch.getElseStatement() == child && compiledOnly(branch.getCondition(), state)))) {
        return null;
      }
      // Arguments of `throw CompilerDirectives.shouldNotReachHere(…)` only run on a dead path.
      if (tree instanceof MethodInvocationTree call
          && call != path.getLeaf()
          && isDirective(call, DIRECTIVES, state, "shouldNotReachHere")) {
        return null;
      }
      if (tree instanceof MethodTree) return parent;
      child = tree;
    }
    return null;
  }

  /**
   * Whether a method is compiled code: a root ({@link #compiledRoot}) that isn't excluded ({@link
   * #excluded}), or, under {@code compiled.follow=file}, reached from one through same-file calls
   * ({@link CompiledCode#reached}).
   */
  static boolean compiledMethod(TreePath methodPath, VisitorState state) {
    var method = (MethodTree) methodPath.getLeaf();
    var symbol = ASTHelpers.getSymbol(method);
    if (symbol == null || excluded(method, symbol, state)) return false;
    if (compiledRoot(symbol, state)) return true;
    return CompiledCode.reached(methodPath.getCompilationUnit(), state).contains(symbol);
  }

  /**
   * Methods that never compile whoever calls them: {@code @TruffleBoundary}, constructors (nodes are
   * built in the interpreter, behind the transfer that specialization runs after), methods opening
   * with {@code neverPartOfCompilation()}, and metadata overrides ({@code compiled.metadata}).
   */
  static boolean excluded(MethodTree method, Symbol.MethodSymbol symbol, VisitorState state) {
    return ASTHelpers.hasAnnotation(symbol, BOUNDARY, state)
        || symbol.isConstructor()
        || neverCompiled(method, state)
        || metadata(symbol, state);
  }

  /**
   * Methods partial evaluation starts from: methods of a Node (static or not), DSL specializations
   * (also outside Node subclasses, e.g. Bytecode DSL operations), and exported messages.
   */
  static boolean compiledRoot(Symbol.MethodSymbol symbol, VisitorState state) {
    if (!(symbol.owner instanceof Symbol.ClassSymbol type)) return false;
    if (isNode(type.type, state)) return true;
    if (ASTHelpers.hasAnnotation(symbol, SPECIALIZATION, state)
        || ASTHelpers.hasAnnotation(symbol, FALLBACK, state)) {
      return true;
    }
    return ASTHelpers.hasAnnotation(symbol, EXPORT_MESSAGE, state)
        || (ASTHelpers.hasAnnotation(type, EXPORT_MESSAGE, state) && !symbol.isStatic())
        || (ASTHelpers.hasAnnotation(type, EXPORT_LIBRARY, state)
            && ASTHelpers.hasAnnotation(symbol, EXPORT_MESSAGE, state));
  }

  /**
   * Roots the helper walk ({@link CompiledCode}) starts from. A static method of a node class with no
   * DSL annotation is as likely a factory that builds the tree as code that runs compiled, so its
   * callees are followed only when a compiled instance method reaches it.
   */
  static boolean followRoot(Symbol.MethodSymbol symbol, VisitorState state) {
    return !symbol.isStatic()
        || ASTHelpers.hasAnnotation(symbol, SPECIALIZATION, state)
        || ASTHelpers.hasAnnotation(symbol, FALLBACK, state)
        || ASTHelpers.hasAnnotation(symbol, EXPORT_MESSAGE, state);
  }

  /**
   * Whether {@code child} is the block of a catch clause for {@code SlowPathException} (which
   * includes {@code UnexpectedResultException}): Graal never handles these in compiled code, so the
   * throw deoptimizes and invalidates, and the handler only runs in the interpreter.
   */
  private static boolean slowPathHandler(Tree tree, Tree child, VisitorState state) {
    if (!(tree instanceof CatchTree clause) || clause.getBlock() != child) return false;
    var type = ASTHelpers.getType(clause.getParameter().getType());
    if (type instanceof Type.UnionClassType union) {
      for (var alternative : union.getAlternativeTypes()) {
        if (!isSubtype(alternative, SLOW_PATH_EXCEPTION, state)) return false;
      }
      return true;
    }
    return isSubtype(type, SLOW_PATH_EXCEPTION, state);
  }

  /** Inside the handler of a {@code catch (SlowPathException …)} in the enclosing method. */
  static boolean inSlowPathHandler(TreePath path, VisitorState state) {
    Tree child = path.getLeaf();
    for (var parent = path.getParentPath(); parent != null; parent = parent.getParentPath()) {
      var tree = parent.getLeaf();
      if (tree instanceof MethodTree || tree instanceof ClassTree || tree instanceof LambdaExpressionTree) {
        return false;
      }
      if (slowPathHandler(tree, child, state)) return true;
      child = tree;
    }
    return false;
  }

  /** The policy keys the compiled-code predicate reads. */
  record CompiledPolicy(Set<String> metadata, boolean follow, Set<String> never) {}

  private static ErrorProneFlags compiledFlags;
  private static CompiledPolicy compiledPolicy;

  /** The compiled-code policy of the current compilation, resolved once per set of flags. */
  static synchronized CompiledPolicy compiledPolicy(VisitorState state) {
    var flags = state.errorProneOptions().getFlags();
    if (flags != compiledFlags || compiledPolicy == null) {
      var policy = TruffleChecker.policyFor(flags);
      var follow = policy.value("compiled.follow", "file");
      if (!follow.equals("file") && !follow.equals("off")) {
        throw new IllegalStateException(
            "trufflecheck policy: compiled.follow must be 'file' or 'off', not '" + follow + "'");
      }
      compiledPolicy =
          new CompiledPolicy(policy.list("compiled.metadata"), follow.equals("file"), policy.list("compiled.never"));
      compiledFlags = flags;
    }
    return compiledPolicy;
  }

  /**
   * An override of a metadata method ({@code compiled.metadata}: {@code toString}, {@code getName},
   * {@code getQualifiedName}, {@code getDebugProperties}, …) that the runtime and tools call to
   * describe a node, never from compiled code.
   */
  private static boolean metadata(Symbol.MethodSymbol symbol, VisitorState state) {
    if (!symbol.getParameters().isEmpty() || symbol.isStatic()) return false;
    return compiledPolicy(state).metadata().contains(symbol.getSimpleName().toString())
        && !ASTHelpers.findSuperMethods(symbol, state.getTypes()).isEmpty();
  }

  /** A method that opens with {@code CompilerAsserts.neverPartOfCompilation()}. */
  static boolean neverCompiled(MethodTree method, VisitorState state) {
    var body = method.getBody();
    if (body == null || body.getStatements().isEmpty()) return false;
    return body.getStatements().get(0) instanceof ExpressionStatementTree first
        && isDirective(first.getExpression(), ASSERTS, state, "neverPartOfCompilation");
  }

  /**
   * Whether a statement before the current one, in any enclosing block up to the method, satisfies
   * {@code test} (e.g. a dominating {@code transferToInterpreterAndInvalidate()}).
   */
  static boolean precededBy(TreePath path, Predicate<StatementTree> test) {
    Tree child = path.getLeaf();
    for (var parent = path.getParentPath(); parent != null; parent = parent.getParentPath()) {
      var tree = parent.getLeaf();
      if (tree instanceof MethodTree || tree instanceof ClassTree || tree instanceof LambdaExpressionTree) {
        return false;
      }
      if (tree instanceof BlockTree block) {
        for (var statement : block.getStatements()) {
          if (statement == child) break;
          if (test.test(statement)) return true;
        }
      }
      child = tree;
    }
    return false;
  }

  /** Whether a statement is, or is an {@code if} whose then-branch holds, a statement matching {@code test}. */
  static boolean containsStatement(StatementTree statement, Predicate<StatementTree> test) {
    if (test.test(statement)) return true;
    if (statement instanceof IfTree branch) {
      var then = branch.getThenStatement();
      if (then instanceof BlockTree block) {
        for (var inner : block.getStatements()) {
          if (containsStatement(inner, test)) return true;
        }
        return false;
      }
      return containsStatement(then, test);
    }
    return false;
  }

  /** The field a (possibly qualified) reference names, or null. */
  static Symbol.VarSymbol field(ExpressionTree tree) {
    tree = strip(tree);
    if (!(tree instanceof IdentifierTree) && !(tree instanceof MemberSelectTree)) return null;
    return ASTHelpers.getSymbol(tree) instanceof Symbol.VarSymbol variable
            && variable.getKind().isField()
        ? variable
        : null;
  }

  /** For {@code a[i][j]}: the array expression at the root and the element depth (2). */
  record ArrayRoot(ExpressionTree root, int depth) {}

  static ArrayRoot arrayRoot(ExpressionTree tree) {
    var depth = 0;
    tree = strip(tree);
    while (tree instanceof ArrayAccessTree access) {
      depth++;
      tree = strip(access.getExpression());
    }
    return new ArrayRoot(tree, depth);
  }

  /** {@code @CompilationFinal(dimensions = n)}: n, -1 when omitted (full depth), or null without it. */
  static Integer compilationFinalDimensions(Symbol symbol, VisitorState state) {
    for (var compound : symbol.getAnnotationMirrors()) {
      if (!compound.getAnnotationType().toString().equals(COMPILATION_FINAL)) continue;
      for (var entry : compound.getElementValues().entrySet()) {
        if (entry.getKey().getSimpleName().contentEquals("dimensions")
            && entry.getValue().getValue() instanceof Integer value) {
          return value;
        }
      }
      return -1;
    }
    return null;
  }

  /** The {@code @ExplodeLoop} kind of a method ({@code FULL_UNROLL} when omitted), or null without one. */
  static String explodeKind(Symbol symbol) {
    if (symbol == null) return null;
    for (var compound : symbol.getAnnotationMirrors()) {
      if (!compound.getAnnotationType().toString().equals(EXPLODE_LOOP)) continue;
      for (var entry : compound.getElementValues().entrySet()) {
        if (entry.getKey().getSimpleName().contentEquals("kind")) {
          var value = entry.getValue().getValue().toString();
          return value.substring(value.lastIndexOf('.') + 1);
        }
      }
      return "FULL_UNROLL";
    }
    return null;
  }

  /** Inside a constructor or initializer of {@code owner} (instance or static). */
  static boolean inInitializerOf(TreePath path, Symbol owner) {
    for (var parent = path.getParentPath(); parent != null; parent = parent.getParentPath()) {
      var tree = parent.getLeaf();
      if (tree instanceof LambdaExpressionTree) return false;
      if (tree instanceof MethodTree method) {
        var symbol = ASTHelpers.getSymbol(method);
        return symbol != null && symbol.isConstructor() && symbol.owner == owner;
      }
      if (tree instanceof ClassTree type) return ASTHelpers.getSymbol(type) == owner;
    }
    return false;
  }

  /**
   * The class whose static initializer evaluates {@code path}, or null. Anonymous classes created
   * during static initialization run their initializers then too; their methods don't.
   */
  static Symbol.ClassSymbol staticInitOwner(TreePath path) {
    for (var parent = path.getParentPath(); parent != null; parent = parent.getParentPath()) {
      var tree = parent.getLeaf();
      if (tree instanceof LambdaExpressionTree || tree instanceof MemberReferenceTree) return null;
      if (tree instanceof MethodTree) return null;
      if (tree instanceof VariableTree variable) {
        var symbol = ASTHelpers.getSymbol(variable);
        if (symbol != null
            && symbol.getKind().isField()
            && symbol.getModifiers().contains(Modifier.STATIC)) {
          return enclosingNamed(parent);
        }
      }
      if (tree instanceof BlockTree block
          && block.isStatic()
          && parent.getParentPath().getLeaf() instanceof ClassTree) {
        return enclosingNamed(parent);
      }
      if (tree instanceof ClassTree type) {
        var symbol = ASTHelpers.getSymbol(type);
        if (symbol == null || !symbol.isAnonymous()) return null;
      }
    }
    return null;
  }

  private static Symbol.ClassSymbol enclosingNamed(TreePath path) {
    for (var parent = path; parent != null; parent = parent.getParentPath()) {
      if (parent.getLeaf() instanceof ClassTree type) {
        var symbol = ASTHelpers.getSymbol(type);
        if (symbol != null && !symbol.isAnonymous()) return symbol;
      }
    }
    return null;
  }

  /** The binary name of a class symbol. */
  static String binaryName(Symbol.ClassSymbol symbol) {
    return symbol.flatName().toString();
  }
}
