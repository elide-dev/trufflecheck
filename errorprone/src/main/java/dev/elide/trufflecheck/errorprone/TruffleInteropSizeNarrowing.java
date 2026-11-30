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
import com.sun.source.tree.ExpressionTree;
import com.sun.source.tree.MethodInvocationTree;
import com.sun.source.tree.ParenthesizedTree;
import com.sun.source.tree.TypeCastTree;
import com.sun.tools.javac.code.TypeTag;
import java.util.Set;
import javax.inject.Inject;

/**
 * A narrowing cast applied directly to {@code InteropLibrary.getArraySize}, {@code getBufferSize}
 * or {@code getHashSize} (TR-INTEROP-ARRAY-SIZE). Foreign sizes are {@code long}; narrowing before
 * the bounds check changes which ranges are accepted.
 */
@BugPattern(
    name = "TruffleInteropSizeNarrowing",
    summary = "Keep foreign interop sizes in long until a checked conversion",
    severity = BugPattern.SeverityLevel.WARNING)
public final class TruffleInteropSizeNarrowing extends TruffleChecker implements BugChecker.TypeCastTreeMatcher {
  private static final String INTEROP = "com.oracle.truffle.api.interop.InteropLibrary";
  private static final Set<String> SIZES = Set.of("getArraySize", "getBufferSize", "getHashSize");
  private static final Set<TypeTag> NARROW = Set.of(TypeTag.INT, TypeTag.SHORT, TypeTag.CHAR, TypeTag.BYTE);

  /** For {@link java.util.ServiceLoader}; Error Prone itself injects the flags constructor. */
  public TruffleInteropSizeNarrowing() {
    this(ErrorProneFlags.empty());
  }

  @Inject
  public TruffleInteropSizeNarrowing(ErrorProneFlags flags) {
    super(flags, "interopsize");
  }

  @Override
  public Description matchTypeCast(TypeCastTree tree, VisitorState state) {
    var target = ASTHelpers.getType(tree.getType());
    if (target == null || !NARROW.contains(target.getTag())) return Description.NO_MATCH;
    ExpressionTree value = tree.getExpression();
    while (value instanceof ParenthesizedTree parens) value = parens.getExpression();
    if (!(value instanceof MethodInvocationTree call)) return Description.NO_MATCH;
    var symbol = ASTHelpers.getSymbol(call);
    if (symbol == null
        || !SIZES.contains(symbol.getSimpleName().toString())
        || !Truffle.isSubtype(symbol.owner.type, INTEROP, state)
        || skip(state)) {
      return Description.NO_MATCH;
    }
    return report(tree, "'" + symbol.getSimpleName() + "' is narrowed to " + target + ".");
  }
}
