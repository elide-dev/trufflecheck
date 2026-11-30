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
import com.sun.source.tree.IdentifierTree;
import com.sun.source.tree.MethodInvocationTree;
import com.sun.tools.javac.code.Symbol;
import javax.inject.Inject;
import javax.lang.model.element.ElementKind;

/**
 * Java {@code this} passed as the node argument of an inlined profile or inlined node, in a DSL
 * specialization or an exported message (TR-INLINING-TARGET). The node argument tells an inlined
 * helper where its state lives, and the DSL may place that state in generated specialization data
 * rather than the enclosing node.
 *
 * <p>Recognized as inlined, without guessing: a receiver whose type is an {@code InlinedProfile}; a
 * {@code @Cached} parameter of the specialization with {@code inline = true}; or a {@code @Cached}
 * parameter (without {@code inline = false}) whose type's class is {@code @GenerateInline(
 * inlineByDefault = true)}. Other {@code @Cached} nodes may or may not be inlined, and are left
 * alone.
 */
@BugPattern(
    name = "TruffleInlinedNodeTarget",
    summary = "Pass the bound node, not this, to inlined profiles and nodes",
    severity = BugPattern.SeverityLevel.ERROR)
public final class TruffleInlinedNodeTarget extends TruffleChecker
    implements BugChecker.MethodInvocationTreeMatcher {
  private static final String INLINED_PROFILE = "com.oracle.truffle.api.profiles.InlinedProfile";
  private static final String CACHED = "com.oracle.truffle.api.dsl.Cached";
  private static final String GENERATE_INLINE = "com.oracle.truffle.api.dsl.GenerateInline";

  /** For {@link java.util.ServiceLoader}; Error Prone itself injects the flags constructor. */
  public TruffleInlinedNodeTarget() {
    this(ErrorProneFlags.empty());
  }

  @Inject
  public TruffleInlinedNodeTarget(ErrorProneFlags flags) {
    super(flags, "inlinetarget");
  }

  @Override
  public Description matchMethodInvocation(MethodInvocationTree tree, VisitorState state) {
    var symbol = ASTHelpers.getSymbol(tree);
    if (symbol == null) return Description.NO_MATCH;
    ExpressionTree self = null;
    var arguments = tree.getArguments();
    var parameters = symbol.getParameters();
    for (int i = 0; i < arguments.size() && i < parameters.size(); i++) {
      if (arguments.get(i) instanceof IdentifierTree id
          && id.getName().contentEquals("this")
          && Truffle.isSubtype(parameters.get(i).type, Truffle.NODE, state)) {
        self = arguments.get(i);
        break;
      }
    }
    if (self == null) return Description.NO_MATCH;
    var method = Truffle.enclosingMethod(state);
    var owner = method == null ? null : ASTHelpers.getSymbol(method);
    if (owner == null
        || owner.isStatic()
        || !(ASTHelpers.hasAnnotation(owner, Truffle.SPECIALIZATION, state)
            || ASTHelpers.hasAnnotation(owner, Truffle.FALLBACK, state)
            || ASTHelpers.hasAnnotation(owner, Truffle.EXPORT_MESSAGE, state))) {
      return Description.NO_MATCH;
    }
    var receiver = ASTHelpers.getReceiver(tree);
    var kind = receiver == null ? null : inlined(receiver, owner, state);
    if (kind == null || skip(state)) return Description.NO_MATCH;
    return report(self, "'this' is passed as the node of " + kind + ".");
  }

  /** "an inlined profile", "an inlined node", or null when the receiver isn't known to be inlined. */
  private static String inlined(ExpressionTree receiver, Symbol.MethodSymbol method, VisitorState state) {
    if (Truffle.isSubtype(ASTHelpers.getType(receiver), INLINED_PROFILE, state)) return "an inlined profile";
    if (!(ASTHelpers.getSymbol(receiver) instanceof Symbol.VarSymbol parameter)
        || parameter.getKind() != ElementKind.PARAMETER
        || parameter.owner != method) {
      return null;
    }
    var cached = annotation(parameter, CACHED);
    if (cached == null) return null;
    var inline = value(cached, "inline");
    if (inline != null) return Boolean.TRUE.equals(inline) ? "an inlined node" : null;
    var generate = annotation(parameter.type.tsym, GENERATE_INLINE);
    if (generate != null
        && !Boolean.FALSE.equals(value(generate, "value"))
        && Boolean.TRUE.equals(value(generate, "inlineByDefault"))) {
      return "an inlined node";
    }
    return null;
  }

  private static com.sun.tools.javac.code.Attribute.Compound annotation(Symbol symbol, String type) {
    if (symbol == null) return null;
    for (var compound : symbol.getAnnotationMirrors()) {
      if (compound.getAnnotationType().toString().equals(type)) return compound;
    }
    return null;
  }

  private static Object value(com.sun.tools.javac.code.Attribute.Compound annotation, String name) {
    for (var entry : annotation.getElementValues().entrySet()) {
      if (entry.getKey().getSimpleName().contentEquals(name)) return entry.getValue().getValue();
    }
    return null;
  }
}
