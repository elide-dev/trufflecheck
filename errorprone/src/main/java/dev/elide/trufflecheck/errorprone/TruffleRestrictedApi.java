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
import com.sun.source.tree.ExpressionTree;
import com.sun.source.tree.IdentifierTree;
import com.sun.source.tree.MemberSelectTree;
import com.sun.source.tree.MethodInvocationTree;
import com.sun.source.tree.MethodTree;
import com.sun.source.tree.NewClassTree;
import com.sun.source.tree.ParenthesizedTree;
import com.sun.source.tree.Tree;
import com.sun.source.tree.VariableTree;
import com.sun.tools.javac.api.JavacTrees;
import com.sun.tools.javac.code.Symbol;
import dev.elide.trufflecheck.Policy;
import java.util.List;
import java.util.Set;
import javax.inject.Inject;

/**
 * Policy-driven API restrictions, in named groups ({@code restricted.<group>}). Each group lists
 * restricted APIs ({@code pkg.Type} for its methods and constructors, {@code Type#method} (a
 * trailing {@code *} matches a name prefix), {@code Type#<init>}, {@code Type#FIELD}), where it
 * applies ({@code .scope}: {@code packages}, the {@code .packages} list defaulting to {@code
 * language.scope}; or {@code compiled}), classes or packages that may use them ({@code .allow}),
 * marker annotations that exempt a declaration ({@code .marker}), and its message. {@code .handles}
 * also restricts VarHandle accesses through handles those types create (memory layouts).
 *
 * <p>{@code Type#<init>} matches constructions of the type itself, of anonymous subclasses, and of
 * project subclasses; JDK subclasses (LinkedHashMap for HashMap) don't match. {@code Type#method}
 * also matches declarations that override it (a {@code finalize()} override).
 */
@BugPattern(
    name = "TruffleRestrictedApi",
    summary = "APIs a policy group restricts to allowlisted classes",
    severity = BugPattern.SeverityLevel.WARNING)
public final class TruffleRestrictedApi extends TruffleChecker
    implements BugChecker.MethodInvocationTreeMatcher,
        BugChecker.NewClassTreeMatcher,
        BugChecker.MemberSelectTreeMatcher,
        BugChecker.IdentifierTreeMatcher,
        BugChecker.MethodTreeMatcher {
  private static final String VAR_HANDLE = "java.lang.invoke.VarHandle";
  private static final Set<String> JDK = Set.of("java", "javax", "jdk", "sun", "kotlin");

  private final List<Policy.RestrictionGroup> groups;

  /** For {@link java.util.ServiceLoader}; Error Prone itself injects the flags constructor. */
  public TruffleRestrictedApi() {
    this(ErrorProneFlags.empty());
  }

  @Inject
  public TruffleRestrictedApi(ErrorProneFlags flags) {
    super(flags, "restricted");
    this.groups = policy.restrictionGroups();
  }

  @Override
  public Description matchMethodInvocation(MethodInvocationTree tree, VisitorState state) {
    if (groups.isEmpty()) return Description.NO_MATCH;
    var symbol = ASTHelpers.getSymbol(tree);
    if (symbol == null || symbol.isConstructor()) return Description.NO_MATCH;
    for (var group : groups) {
      String display = null;
      for (var entry : group.entries()) {
        if ((entry.type() || entry.names(symbol.getSimpleName().toString()))
            && Truffle.isSubtype(symbol.owner.type, entry.owner(), state)) {
          display = symbol.owner.getSimpleName() + "." + symbol.getSimpleName();
          break;
        }
      }
      if (display == null && !group.handles().isEmpty() && Truffle.isSubtype(symbol.owner.type, VAR_HANDLE, state)) {
        var origin = handleOrigin(ASTHelpers.getReceiver(tree), group, state);
        if (origin != null) display = "VarHandle." + symbol.getSimpleName() + " on a handle from " + origin;
      }
      if (display != null) {
        var finding = check(tree, group, display, state);
        if (finding != null) return finding;
      }
    }
    return Description.NO_MATCH;
  }

  @Override
  public Description matchNewClass(NewClassTree tree, VisitorState state) {
    if (groups.isEmpty()) return Description.NO_MATCH;
    var type = ASTHelpers.getType(tree.getIdentifier());
    if (type == null || !(type.tsym instanceof Symbol.ClassSymbol created)) return Description.NO_MATCH;
    var anonymous = tree.getClassBody() != null;
    for (var group : groups) {
      for (var entry : group.entries()) {
        if (!entry.constructs()) continue;
        var exact = created.getQualifiedName().contentEquals(entry.owner());
        var subclass = Truffle.isSubtype(created.type, entry.owner(), state) && (anonymous || !jdk(created));
        if (exact || subclass) {
          var finding = check(tree, group, "new " + created.getSimpleName(), state);
          if (finding != null) return finding;
        }
      }
    }
    return Description.NO_MATCH;
  }

  private static boolean jdk(Symbol.ClassSymbol type) {
    var pkg = type.packge().getQualifiedName().toString();
    return Policy.inPackages(pkg, JDK);
  }

  @Override
  public Description matchMemberSelect(MemberSelectTree tree, VisitorState state) {
    return field(tree, state);
  }

  @Override
  public Description matchIdentifier(IdentifierTree tree, VisitorState state) {
    return field(tree, state);
  }

  /** {@code Type#FIELD} entries: reads of a restricted field ({@code System.out}). */
  private Description field(ExpressionTree tree, VisitorState state) {
    if (groups.isEmpty()) return Description.NO_MATCH;
    if (!(ASTHelpers.getSymbol(tree) instanceof Symbol.VarSymbol variable) || !variable.getKind().isField()) {
      return Description.NO_MATCH;
    }
    // The declaration of the field itself isn't a use.
    if (state.getPath().getParentPath().getLeaf() instanceof VariableTree) return Description.NO_MATCH;
    for (var group : groups) {
      for (var entry : group.entries()) {
        if (entry.names(variable.getSimpleName().toString())
            && variable.owner instanceof Symbol.ClassSymbol owner
            && owner.getQualifiedName().contentEquals(entry.owner())) {
          var finding = check(tree, group, owner.getSimpleName() + "." + variable.getSimpleName(), state);
          if (finding != null) return finding;
        }
      }
    }
    return Description.NO_MATCH;
  }

  /** Declarations overriding a restricted method ({@code finalize()}). */
  @Override
  public Description matchMethod(MethodTree tree, VisitorState state) {
    if (groups.isEmpty()) return Description.NO_MATCH;
    var symbol = ASTHelpers.getSymbol(tree);
    if (symbol == null || symbol.isConstructor() || symbol.isStatic()) return Description.NO_MATCH;
    var supers = ASTHelpers.findSuperMethods(symbol, state.getTypes());
    for (var group : groups) {
      if (group.compiled()) continue;
      for (var entry : group.entries()) {
        if (!entry.names(symbol.getSimpleName().toString())) continue;
        for (var overridden : supers) {
          if (overridden.owner instanceof Symbol.ClassSymbol owner
              && owner.getQualifiedName().contentEquals(entry.owner())) {
            var finding = check(tree, group, "an override of " + owner.getSimpleName() + "." + symbol.getSimpleName(), state);
            if (finding != null) return finding;
          }
        }
      }
    }
    return Description.NO_MATCH;
  }

  /**
   * For a VarHandle receiver: the layout type whose method created it, through a field's
   * initializer or directly ({@code LAYOUT.varHandle().get(…)}), or null.
   */
  private static String handleOrigin(ExpressionTree receiver, Policy.RestrictionGroup group, VisitorState state) {
    while (receiver instanceof ParenthesizedTree parens) receiver = parens.getExpression();
    if (receiver == null) return null;
    if (ASTHelpers.getSymbol(receiver) instanceof Symbol.VarSymbol variable && variable.getKind().isField()) {
      var declaration = JavacTrees.instance(state.context).getTree(variable);
      if (!(declaration instanceof VariableTree field) || field.getInitializer() == null) return null;
      receiver = field.getInitializer();
    }
    for (int depth = 0; depth < 8 && receiver instanceof MethodInvocationTree call; depth++) {
      var symbol = ASTHelpers.getSymbol(call);
      if (symbol == null) return null;
      for (var type : group.handles()) {
        if (Truffle.isSubtype(symbol.owner.type, type, state)) {
          return symbol.owner.getSimpleName() + "." + symbol.getSimpleName();
        }
      }
      // VarHandle adapters (withInvokeExactBehavior, …): look through to the handle they adapt.
      if (!Truffle.isSubtype(symbol.owner.type, VAR_HANDLE, state)) return null;
      receiver = ASTHelpers.getReceiver(call);
    }
    return null;
  }

  /** Applies the group's scope, allow list and markers; the finding, or null when exempt. */
  private Description check(Tree tree, Policy.RestrictionGroup group, String display, VisitorState state) {
    if (group.compiled()) {
      if (!Truffle.inPartialEvaluation(state)) return null;
    } else {
      var pkg = state.getPath().getCompilationUnit().getPackageName();
      if (pkg == null || !Policy.inPackages(pkg.toString(), group.packages())) return null;
    }
    for (var enclosing : state.getPath()) {
      Symbol symbol =
          enclosing instanceof ClassTree type
              ? ASTHelpers.getSymbol(type)
              : enclosing instanceof MethodTree method
                  ? ASTHelpers.getSymbol(method)
                  : enclosing instanceof VariableTree variable ? ASTHelpers.getSymbol(variable) : null;
      if (symbol == null) continue;
      if (symbol instanceof Symbol.ClassSymbol type
          && !type.isAnonymous()
          && Policy.inPackages(type.getQualifiedName().toString(), group.allow())) {
        return null;
      }
      for (var marker : group.markers()) {
        if (ASTHelpers.hasAnnotation(symbol, marker, state)) return null;
      }
    }
    if (skip(state)) return null;
    return buildDescription(tree)
        .setMessage("'" + display + "' is restricted (" + group.name() + "). " + group.message())
        .build();
  }
}
