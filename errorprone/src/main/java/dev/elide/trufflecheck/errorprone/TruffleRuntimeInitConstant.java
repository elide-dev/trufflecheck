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
import com.sun.source.tree.VariableTree;
import com.sun.tools.javac.code.Symbol;
import java.util.Set;
import javax.inject.Inject;
import javax.lang.model.element.Modifier;

/**
 * A {@code static final} memory layout or VarHandle ({@code layoutinit} types) in a class that Native
 * Image initializes at run time (#12): accesses through it take the reflective method-handle path
 * instead of the constant-folded one. Active only when the class-initialization policy is configured
 * ({@code classinit.*}), since every class is run-time initialized otherwise.
 */
@BugPattern(
    name = "TruffleRuntimeInitConstant",
    summary = "Layout and VarHandle constants belong in build-time-initialized classes",
    severity = BugPattern.SeverityLevel.WARNING)
public final class TruffleRuntimeInitConstant extends TruffleChecker implements BugChecker.VariableTreeMatcher {
  private final Set<String> types;

  /** For {@link java.util.ServiceLoader}; Error Prone itself injects the flags constructor. */
  public TruffleRuntimeInitConstant() {
    this(ErrorProneFlags.empty());
  }

  @Inject
  public TruffleRuntimeInitConstant(ErrorProneFlags flags) {
    super(flags, "layoutinit");
    this.types = policy.owners("layoutinit");
  }

  @Override
  public Description matchVariable(VariableTree tree, VisitorState state) {
    if (!policy.classInitConfigured()) return Description.NO_MATCH;
    var symbol = ASTHelpers.getSymbol(tree);
    if (symbol == null
        || !symbol.getKind().isField()
        || !symbol.getModifiers().contains(Modifier.STATIC)
        || !symbol.getModifiers().contains(Modifier.FINAL)
        || !(symbol.owner instanceof Symbol.ClassSymbol owner)
        || policy.initializedAtBuildTime(Truffle.binaryName(owner))) {
      return Description.NO_MATCH;
    }
    for (var type : types) {
      if (Truffle.isSubtype(symbol.type, type, state)) {
        return skip(state)
            ? Description.NO_MATCH
            : report(
                tree,
                "'" + symbol.getSimpleName() + "' is a " + symbol.type.tsym.getSimpleName() + " constant in '"
                    + owner.getSimpleName() + "', which initializes at run time.");
      }
    }
    return Description.NO_MATCH;
  }
}
