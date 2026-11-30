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
import com.sun.source.tree.ExpressionStatementTree;
import com.sun.source.tree.MethodInvocationTree;
import com.sun.source.tree.MethodTree;
import com.sun.source.tree.NewClassTree;
import com.sun.tools.javac.api.JavacTrees;
import com.sun.tools.javac.code.Symbol;
import com.sun.tools.javac.code.Type;
import dev.elide.trufflecheck.Policy;
import java.util.Set;
import javax.inject.Inject;

/**
 * Stack-capturing exceptions.
 *
 * <p>Under {@code stackful.scope=compiled} (the default), creations in compiled code are reported:
 * a library exception ({@code stackful.library} packages, the JDK by default), or a project
 * exception type whose constructor reaches a stack-capturing library constructor. Host-side code
 * (validation in constructors, builders, option parsing) keeps its stack traces, which is what a
 * caller of a host API needs.
 *
 * <p>Under {@code stackful.scope=all} (the 0.1 behavior), library exceptions are reported wherever
 * they're created, and a project's own exception types once, at their declaration, when they extend
 * a stackful library exception without opting out.
 *
 * <p>Stackless means: a {@code fillInStackTrace()} override on the type or a supertype, a subtype of
 * a {@code stackful.exempt} type (Truffle's own exception bases by default), or a constructor that
 * delegates to the {@code (message, cause, suppression, false)} form.
 */
@BugPattern(
    name = "TruffleStackfulException",
    altNames = "ElideStackfulException",
    summary = "Avoid stack-capturing exceptions",
    severity = BugPattern.SeverityLevel.ERROR)
public final class TruffleStackfulException extends TruffleChecker
    implements BugChecker.NewClassTreeMatcher, BugChecker.ClassTreeMatcher {
  private static final String THROWABLE = "java.lang.Throwable";

  private final Set<String> library;
  private final Set<String> exempt;
  private final boolean everywhere;

  /** For {@link java.util.ServiceLoader}; Error Prone itself injects the flags constructor. */
  public TruffleStackfulException() {
    this(ErrorProneFlags.empty());
  }

  @Inject
  public TruffleStackfulException(ErrorProneFlags flags) {
    super(flags, "stackful");
    this.library = policy.list("stackful.library");
    this.exempt = policy.list("stackful.exempt");
    var scope = policy.value("stackful.scope", "compiled");
    if (!scope.equals("compiled") && !scope.equals("all")) {
      throw new IllegalStateException(
          "trufflecheck policy: stackful.scope must be 'compiled' or 'all', not '" + scope + "'");
    }
    this.everywhere = scope.equals("all");
  }

  private boolean isLibrary(Symbol.ClassSymbol type) {
    return Policy.inPackages(type.packge().getQualifiedName().toString(), library);
  }

  /** A supertype chain that is Throwable, without a stackless opt-out along the way. */
  private boolean stackful(Type type, VisitorState state) {
    if (type == null || !Truffle.isSubtype(type, THROWABLE, state)) return false;
    for (var current = type; current != null && current.tsym != null; ) {
      var symbol = (Symbol.ClassSymbol) current.tsym;
      var name = symbol.getQualifiedName().toString();
      if (name.equals(THROWABLE)) return true;
      if (exempt.contains(name) || overridesFillIn(symbol)) return false;
      current = symbol.getSuperclass() instanceof Type.ClassType parent ? parent : null;
    }
    return true;
  }

  private static boolean overridesFillIn(Symbol.ClassSymbol type) {
    for (var member : type.getEnclosedElements()) {
      if (member instanceof Symbol.MethodSymbol method
          && method.getSimpleName().contentEquals("fillInStackTrace")
          && method.getParameters().isEmpty()) {
        return true;
      }
    }
    return false;
  }

  @Override
  public Description matchNewClass(NewClassTree tree, VisitorState state) {
    var type = ASTHelpers.getType(tree.getIdentifier());
    if (type == null || !(type.tsym instanceof Symbol.ClassSymbol symbol)) return Description.NO_MATCH;
    if (tree.getClassBody() != null
        && overridesFillIn(ASTHelpers.getSymbol(tree.getClassBody()))) {
      return Description.NO_MATCH;
    }
    if (!stackful(type, state)) return Description.NO_MATCH;
    if (isLibrary(symbol)) {
      if (!everywhere && !Truffle.inPartialEvaluation(state)) return Description.NO_MATCH;
      return skip(state) ? Description.NO_MATCH : report(tree);
    }
    // Project types: reported at their declaration under `all`, at compiled creation sites otherwise.
    if (everywhere
        || !Truffle.inPartialEvaluation(state)
        || !captures(ASTHelpers.getSymbol(tree), state, 0)
        || skip(state)) {
      return Description.NO_MATCH;
    }
    return report(tree, "'" + symbol.getSimpleName() + "' captures a stack.");
  }

  /**
   * Whether a project constructor reaches a stack-capturing library constructor: through {@code
   * this(…)} and {@code super(…)} chains, stopping at {@code super(message, cause, suppression,
   * false)}. Constructors whose source isn't in this compilation are assumed stackless.
   */
  private boolean captures(Symbol.MethodSymbol constructor, VisitorState state, int depth) {
    if (constructor == null || depth > 16) return false;
    if (constructor.owner instanceof Symbol.ClassSymbol owner && isLibrary(owner)) return true;
    var declaration = JavacTrees.instance(state.context).getTree(constructor);
    if (!(declaration instanceof MethodTree method) || method.getBody() == null) return false;
    var statements = method.getBody().getStatements();
    if (statements.isEmpty()
        || !(statements.get(0) instanceof ExpressionStatementTree first)
        || !(first.getExpression() instanceof MethodInvocationTree call)
        || !(ASTHelpers.getSymbol(call) instanceof Symbol.MethodSymbol next)
        || !next.isConstructor()) {
      return true; // Implicit super(): the superclass chain is stackful.
    }
    var args = call.getArguments();
    if (args.size() == 4
        && next.owner instanceof Symbol.ClassSymbol owner
        && isLibrary(owner)
        && Boolean.FALSE.equals(ASTHelpers.constValue(args.get(3)))) {
      return false;
    }
    return captures(next, state, depth + 1);
  }

  /** Project exception types extending a stackful library exception (only under {@code stackful.scope=all}). */
  @Override
  public Description matchClass(ClassTree tree, VisitorState state) {
    if (!everywhere) return Description.NO_MATCH;
    var symbol = ASTHelpers.getSymbol(tree);
    if (symbol == null || tree.getSimpleName().length() == 0 || tree.getExtendsClause() == null) {
      return Description.NO_MATCH;
    }
    var parent = ASTHelpers.getType(tree.getExtendsClause());
    if (parent == null
        || !(parent.tsym instanceof Symbol.ClassSymbol parentSymbol)
        || !isLibrary(parentSymbol)
        || overridesFillIn(symbol)
        || !stackful(parent, state)
        || allConstructorsStackless(tree)
        || skip(state)) {
      return Description.NO_MATCH;
    }
    return report(tree, "Exception type '" + symbol.getSimpleName() + "' captures a stack.");
  }

  /** Every explicit constructor calls {@code super(message, cause, suppression, false)}. */
  private static boolean allConstructorsStackless(ClassTree tree) {
    var any = false;
    for (var member : tree.getMembers()) {
      if (!(member instanceof MethodTree method)
          || !method.getName().contentEquals("<init>")
          || method.getBody() == null) {
        continue;
      }
      var symbol = ASTHelpers.getSymbol(method);
      if (symbol != null && (symbol.flags() & com.sun.tools.javac.code.Flags.GENERATEDCONSTR) != 0) {
        return false;
      }
      any = true;
      var statements = method.getBody().getStatements();
      if (statements.isEmpty()
          || !(statements.get(0) instanceof ExpressionStatementTree first)
          || !(first.getExpression() instanceof MethodInvocationTree call)) {
        return false;
      }
      var name = ASTHelpers.getSymbol(call);
      var args = call.getArguments();
      if (name == null || !name.isConstructor()) return false;
      // this(...) defers to a sibling constructor, which is checked on its own.
      if (name.owner == ASTHelpers.getSymbol(tree)) continue;
      if (args.size() != 4 || !Boolean.FALSE.equals(ASTHelpers.constValue(args.get(3)))) {
        return false;
      }
    }
    return any;
  }
}
