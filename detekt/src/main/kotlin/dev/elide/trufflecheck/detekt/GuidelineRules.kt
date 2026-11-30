/*
 * Copyright (c) 2024-2026 Elide Technologies, Inc.
 * SPDX-License-Identifier: Apache-2.0 OR MIT
 */

package dev.elide.trufflecheck.detekt

import dev.detekt.api.Config
import dev.detekt.api.RequiresAnalysisApi
import org.jetbrains.kotlin.analysis.api.analyze
import org.jetbrains.kotlin.psi.KtBlockExpression
import org.jetbrains.kotlin.psi.KtCallExpression
import org.jetbrains.kotlin.psi.KtDotQualifiedExpression
import org.jetbrains.kotlin.psi.KtExpression
import org.jetbrains.kotlin.psi.KtFunctionLiteral

// Rules for the upstream Truffle guidelines (truffle/docs/TruffleGuidelines.md).

/** The expression a call is evaluated as: `A.f()` for the `f()` of a qualified call. */
internal fun KtCallExpression.outermost(): KtExpression {
  val qualified = parent as? KtDotQualifiedExpression
  return if (qualified != null && qualified.selectorExpression == this) qualified else this
}

/** Whether [expression] is a statement whose value is discarded (not the result of a lambda). */
internal fun discarded(expression: KtExpression): Boolean {
  val block = expression.parent as? KtBlockExpression ?: return false
  return !(block.parent is KtFunctionLiteral && block.statements.lastOrNull() == expression)
}

// ---------------------------------------------------------------------------------------------------------------------
// TrufflePeConstantQueryIgnored

/** `CompilerDirectives.isPartialEvaluationConstant(…)` as a statement, its result discarded (TR-PE-ASSERTIONS). */
class TrufflePeConstantQueryIgnored(config: Config) : TruffleRule(config, "peconstant"), RequiresAnalysisApi {
  override fun visitCallExpression(expression: KtCallExpression) {
    super.visitCallExpression(expression)
    if (expression.calleeExpression?.text != "isPartialEvaluationConstant") return
    if (!discarded(expression.outermost())) return
    analyze(expression) {
      if (callableName(expression) == "${Truffle.DIRECTIVES}.isPartialEvaluationConstant") {
        report(expression, "The result of isPartialEvaluationConstant is discarded.")
      }
    }
  }
}
