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
import com.sun.source.tree.NewClassTree;
import com.sun.source.tree.ParenthesizedTree;
import com.sun.source.tree.VariableTree;
import com.sun.tools.javac.code.Symbol;
import com.sun.tools.javac.code.Type;
import java.util.HashSet;
import java.util.Set;
import javax.inject.Inject;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.Modifier;

/**
 * Mutable static state in a class Native Image initializes at build time (#17): a non-final static
 * field, or a static final field holding a mutable collection (a concrete collection type, or a
 * {@code new} collection), or a {@code mutablestatic} type ({@code Atomic*}).
 * What the field holds at build time is frozen into the image heap, then shared by every context and
 * every run. A {@code mutablestatic.marker} annotation exempts a field kept mutable on purpose.
 */
@BugPattern(
    name = "TruffleBuildTimeMutableStatic",
    summary = "Build-time-initialized classes must not hold mutable static state",
    severity = BugPattern.SeverityLevel.WARNING)
public final class TruffleBuildTimeMutableStatic extends TruffleChecker implements BugChecker.VariableTreeMatcher {
  private static final String COLLECTION = "java.util.Collection";
  private static final String MAP = "java.util.Map";

  private final Set<String> types = new HashSet<>();
  private final Set<String> packages = new HashSet<>();
  private final Set<String> markers;

  /** For {@link java.util.ServiceLoader}; Error Prone itself injects the flags constructor. */
  public TruffleBuildTimeMutableStatic() {
    this(ErrorProneFlags.empty());
  }

  @Inject
  public TruffleBuildTimeMutableStatic(ErrorProneFlags flags) {
    super(flags, "mutablestatic");
    for (var entry : policy.owners("mutablestatic")) {
      if (entry.endsWith(".*")) packages.add(entry.substring(0, entry.length() - 2));
      else types.add(entry);
    }
    this.markers = policy.list("mutablestatic.marker");
  }

  @Override
  public Description matchVariable(VariableTree tree, VisitorState state) {
    var symbol = ASTHelpers.getSymbol(tree);
    if (symbol == null
        || symbol.getKind() != ElementKind.FIELD
        || !symbol.getModifiers().contains(Modifier.STATIC)
        || !(symbol.owner instanceof Symbol.ClassSymbol owner)
        || !policy.initializedAtBuildTime(Truffle.binaryName(owner))) {
      return Description.NO_MATCH;
    }
    for (var marker : markers) {
      if (ASTHelpers.hasAnnotation(symbol, marker, state)) return Description.NO_MATCH;
    }
    var detail = mutable(tree, symbol, state);
    if (detail == null || skip(state)) return Description.NO_MATCH;
    return report(tree, "'" + symbol.getSimpleName() + "' " + detail + ".");
  }

  private String mutable(VariableTree tree, Symbol.VarSymbol symbol, VisitorState state) {
    if (!symbol.getModifiers().contains(Modifier.FINAL)) return "is a non-final static";
    var type = symbol.type;
    if (type.tsym instanceof Symbol.ClassSymbol declared && listed(declared, state)) {
      return "holds an instance of " + declared.getSimpleName();
    }
    if (collection(type, state) && !type.tsym.isInterface() && !type.tsym.getModifiers().contains(Modifier.ABSTRACT)) {
      return "holds a mutable " + type.tsym.getSimpleName();
    }
    var initializer = tree.getInitializer();
    while (initializer instanceof ParenthesizedTree parens) initializer = parens.getExpression();
    if (initializer instanceof NewClassTree creation && creation.getClassBody() == null) {
      var created = ASTHelpers.getType(creation.getIdentifier());
      if (created != null && collection(created, state)) return "holds a new " + created.tsym.getSimpleName();
    }
    return null;
  }

  private static boolean collection(Type type, VisitorState state) {
    return Truffle.isSubtype(type, COLLECTION, state) || Truffle.isSubtype(type, MAP, state);
  }

  private boolean listed(Symbol.ClassSymbol type, VisitorState state) {
    if (packages.contains(type.packge().getQualifiedName().toString())) return true;
    for (var listed : types) {
      if (Truffle.isSubtype(type.type, listed, state)) return true;
    }
    return false;
  }
}
