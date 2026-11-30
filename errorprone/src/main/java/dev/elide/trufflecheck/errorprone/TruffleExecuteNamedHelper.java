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
import com.sun.source.tree.MethodTree;
import javax.inject.Inject;
import javax.lang.model.element.Modifier;

/**
 * In a Truffle DSL node (a node class declaring {@code @Specialization} or {@code @Fallback}
 * methods), a method named {@code execute*} that the DSL takes for an execute entry point
 * (TR-DSL-EXECUTE-ENTRIES): a {@code @Specialization} named {@code execute…}, or a concrete helper
 * that generated code can override (not private, static or final). A generated override can route
 * the helper through specialization dispatch instead of running its body.
 */
@BugPattern(
    name = "TruffleExecuteNamedHelper",
    summary = "In DSL nodes, only execute entry points may be named execute*",
    severity = BugPattern.SeverityLevel.WARNING)
public final class TruffleExecuteNamedHelper extends TruffleChecker implements BugChecker.MethodTreeMatcher {
  /** For {@link java.util.ServiceLoader}; Error Prone itself injects the flags constructor. */
  public TruffleExecuteNamedHelper() {
    this(ErrorProneFlags.empty());
  }

  @Inject
  public TruffleExecuteNamedHelper(ErrorProneFlags flags) {
    super(flags, "executehelper");
  }

  @Override
  public Description matchMethod(MethodTree tree, VisitorState state) {
    if (!tree.getName().toString().startsWith("execute")) return Description.NO_MATCH;
    var symbol = ASTHelpers.getSymbol(tree);
    if (symbol == null || symbol.isConstructor()) return Description.NO_MATCH;
    if (!(state.getPath().getParentPath().getLeaf() instanceof ClassTree owner) || !dslNode(owner, state)) {
      return Description.NO_MATCH;
    }
    String detail;
    if (ASTHelpers.hasAnnotation(symbol, Truffle.SPECIALIZATION, state)
        || ASTHelpers.hasAnnotation(symbol, Truffle.FALLBACK, state)) {
      detail = "The specialization '" + tree.getName() + "' is named like an execute method.";
    } else {
      var modifiers = tree.getModifiers().getFlags();
      if (tree.getBody() == null
          || modifiers.contains(Modifier.PRIVATE)
          || modifiers.contains(Modifier.STATIC)
          || modifiers.contains(Modifier.FINAL)) {
        return Description.NO_MATCH;
      }
      detail = "'" + tree.getName() + "' is an overridable helper named like an execute method.";
    }
    return skip(state) ? Description.NO_MATCH : report(tree, detail);
  }

  /** A node class declaring DSL specializations. */
  private static boolean dslNode(ClassTree owner, VisitorState state) {
    var type = ASTHelpers.getSymbol(owner);
    if (type == null || !Truffle.isSubtype(type.type, Truffle.NODE, state)) return false;
    for (var member : owner.getMembers()) {
      if (member instanceof MethodTree method) {
        var symbol = ASTHelpers.getSymbol(method);
        if (symbol != null
            && (ASTHelpers.hasAnnotation(symbol, Truffle.SPECIALIZATION, state)
                || ASTHelpers.hasAnnotation(symbol, Truffle.FALLBACK, state))) {
          return true;
        }
      }
    }
    return false;
  }
}
