/*
 * Copyright (c) 2024-2026 Elide Technologies, Inc.
 * SPDX-License-Identifier: Apache-2.0 OR MIT
 */

package dev.elide.trufflecheck.detekt

import com.intellij.psi.PsiElement
import com.intellij.psi.util.PsiTreeUtil
import dev.detekt.api.Config
import dev.detekt.api.RequiresAnalysisApi
import dev.elide.trufflecheck.Policy
import org.jetbrains.kotlin.analysis.api.KaSession
import org.jetbrains.kotlin.analysis.api.analyze
import org.jetbrains.kotlin.analysis.api.resolution.symbol
import org.jetbrains.kotlin.analysis.api.symbols.KaCallableSymbol
import org.jetbrains.kotlin.analysis.api.symbols.KaConstructorSymbol
import org.jetbrains.kotlin.analysis.api.symbols.KaLocalVariableSymbol
import org.jetbrains.kotlin.analysis.api.symbols.KaPropertySymbol
import org.jetbrains.kotlin.analysis.api.symbols.KaValueParameterSymbol
import org.jetbrains.kotlin.analysis.api.symbols.KaVariableSymbol
import org.jetbrains.kotlin.analysis.api.types.KaClassType
import org.jetbrains.kotlin.analysis.api.types.KaFunctionType
import org.jetbrains.kotlin.analysis.api.types.KaType
import org.jetbrains.kotlin.idea.references.mainReference
import org.jetbrains.kotlin.lexer.KtTokens
import org.jetbrains.kotlin.name.ClassId
import org.jetbrains.kotlin.name.FqName
import org.jetbrains.kotlin.psi.KtArrayAccessExpression
import org.jetbrains.kotlin.psi.KtBinaryExpression
import org.jetbrains.kotlin.psi.KtBinaryExpressionWithTypeRHS
import org.jetbrains.kotlin.psi.KtBlockExpression
import org.jetbrains.kotlin.psi.KtCallExpression
import org.jetbrains.kotlin.psi.KtCallableReferenceExpression
import org.jetbrains.kotlin.psi.KtClassOrObject
import org.jetbrains.kotlin.psi.KtDeclaration
import org.jetbrains.kotlin.psi.KtDeclarationWithBody
import org.jetbrains.kotlin.psi.KtDotQualifiedExpression
import org.jetbrains.kotlin.psi.KtElement
import org.jetbrains.kotlin.psi.KtExpression
import org.jetbrains.kotlin.psi.KtFunctionLiteral
import org.jetbrains.kotlin.psi.KtIfExpression
import org.jetbrains.kotlin.psi.KtLambdaExpression
import org.jetbrains.kotlin.psi.KtNameReferenceExpression
import org.jetbrains.kotlin.psi.KtNamedFunction
import org.jetbrains.kotlin.psi.KtObjectLiteralExpression
import org.jetbrains.kotlin.psi.KtParameter
import org.jetbrains.kotlin.psi.KtParenthesizedExpression
import org.jetbrains.kotlin.psi.KtPostfixExpression
import org.jetbrains.kotlin.psi.KtProperty
import org.jetbrains.kotlin.psi.KtQualifiedExpression
import org.jetbrains.kotlin.psi.KtReturnExpression
import org.jetbrains.kotlin.psi.KtThisExpression
import org.jetbrains.kotlin.psi.KtThrowExpression
import org.jetbrains.kotlin.psi.KtTreeVisitorVoid
import org.jetbrains.kotlin.psi.KtWhenEntry
import org.jetbrains.kotlin.psi.KtWhenExpression
import org.jetbrains.kotlin.psi.psiUtil.getStrictParentOfType

private fun KaType.asClassType(): KaClassType? =
  this as? KaClassType ?: (this as? org.jetbrains.kotlin.analysis.api.types.KaFlexibleType)?.lowerBound as? KaClassType

// ---------------------------------------------------------------------------------------------------------------------
// TruffleDataSessionScope

/**
 * Native TruffleData sessions, streams, messages and mappings (`truffledatasession` types) own off-heap arenas and
 * must be scoped with `.use { … }`, returned directly from a factory helper, or closed explicitly.
 */
class TruffleDataSessionScope(config: Config) : TruffleRule(config, "truffledatasession"), RequiresAnalysisApi {
  private val sessionTypes = policy.owners("truffledatasession")

  override fun visitCallExpression(expression: KtCallExpression) {
    super.visitCallExpression(expression)
    analyze(expression) {
      if (!isSession(expression.expressionType)) return
      if (expression.valueArguments.any { isSession(it.getArgumentExpression()?.expressionType) }) return

      val top = unwrapTop(expression)
      val parent = top.parent

      // 1. Scoped via `.use { … }` or `?.use { … }`.
      if (parent is KtQualifiedExpression && parent.receiverExpression == top) {
        val selector = parent.selectorExpression as? KtCallExpression
        if (selector?.calleeExpression?.text == "use") return
      }

      // 2. Direct return from a helper function or a factory lambda whose expected return type is a session.
      if (parent is KtReturnExpression) return
      if (parent is KtNamedFunction && parent.bodyExpression == top && !parent.symbol.returnType.isUnitType) return
      if (parent is KtBlockExpression && parent.parent is KtFunctionLiteral && parent.statements.lastOrNull() == top) {
        val lambda = parent.parent.parent as? KtLambdaExpression
        if (lambda != null && lambdaReturnsSession(lambda)) return
      }

      // 3. Assigned to a local `val`/`var` or class property that is `.use`d, returned, or `.close()`d.
      val assigned = assignedDeclaration(top, parent)
      if (assigned is KtProperty) {
        if (assigned.isLocal) {
          val owner = expression.getStrictParentOfType<KtDeclarationWithBody>()
          if (owner != null && managedIn(owner, assigned, allowReturn = true)) return
        } else {
          val cls = assigned.getStrictParentOfType<KtClassOrObject>()
          if (cls != null && managedIn(cls, assigned, allowReturn = false)) return
        }
      }

      val resolved = call(expression)?.partiallyAppliedSymbol?.symbol
      val display =
        when (resolved) {
          is KaConstructorSymbol -> "new ${resolved.containingClassId?.shortClassName ?: expression.calleeExpression?.text}"
          is KaCallableSymbol -> {
            val id = resolved.callableId
            if (id?.classId != null) "${id.classId!!.shortClassName}.${id.callableName}"
            else expression.calleeExpression?.text ?: expression.text
          }
          else -> expression.calleeExpression?.text ?: expression.text
        }
      report(expression, "'$display' opens a native session outside .use { … }.")
    }
  }

  private fun KaSession.isSession(type: KaType?): Boolean =
    type != null && sessionTypes.any { isSubtype(type, classId(it)) }

  private fun KaSession.lambdaReturnsSession(lambda: KtLambdaExpression): Boolean {
    val type = lambda.expressionType ?: return false
    if (type is KaFunctionType) return isSession(type.returnType)
    val id = type.asClassType()?.classId ?: return false
    val sam = findClass(id)?.declaredMemberScope?.callables?.firstOrNull {
      it.modality == org.jetbrains.kotlin.analysis.api.symbols.KaSymbolModality.ABSTRACT
    }
    return isSession(sam?.returnType)
  }

  private fun KaSession.unwrapTop(start: KtCallExpression): KtExpression {
    var current: KtExpression = start.outermost()
    while (true) {
      val parent = current.parent
      when {
        parent is KtParenthesizedExpression -> current = parent
        parent is KtBinaryExpressionWithTypeRHS && parent.left == current -> current = parent
        parent is KtPostfixExpression && parent.operationToken == KtTokens.EXCLEXCL -> current = parent
        parent is KtIfExpression && parent.condition != current -> current = parent
        parent is KtWhenEntry && parent.expression == current && parent.parent is KtWhenExpression ->
          current = parent.parent as KtWhenExpression
        else -> {
          val arg = parent as? org.jetbrains.kotlin.psi.KtValueArgument
          val call = arg?.parent?.parent as? KtCallExpression
          if (call != null && isSession(call.expressionType)) {
            current = call.outermost()
          } else {
            return current
          }
        }
      }
    }
  }

  private fun KaSession.assignedDeclaration(value: KtExpression, parent: PsiElement?): KtDeclaration? {
    if (parent is KtProperty && parent.initializer == value) return parent
    if (parent is KtBinaryExpression && parent.operationToken == KtTokens.EQ && parent.right == value) {
      val left = (parent.left as? KtDotQualifiedExpression)?.takeIf { it.receiverExpression is KtThisExpression }
        ?.selectorExpression ?: parent.left
      return (left as? KtNameReferenceExpression)?.mainReference?.resolve() as? KtDeclaration
    }
    return null
  }

  private fun KaSession.managedIn(root: KtElement, target: KtProperty, allowReturn: Boolean): Boolean {
    var managed = false
    root.accept(
      object : KtTreeVisitorVoid() {
        override fun visitQualifiedExpression(expression: KtQualifiedExpression) {
          super.visitQualifiedExpression(expression)
          val selector = expression.selectorExpression as? KtCallExpression ?: return
          val name = selector.calleeExpression?.text ?: return
          if ((name == "use" || name == "close") && resolvesTo(expression.receiverExpression, target)) {
            managed = true
          }
        }

        override fun visitCallableReferenceExpression(expression: KtCallableReferenceExpression) {
          super.visitCallableReferenceExpression(expression)
          if (expression.callableReference.getReferencedName() == "close" &&
            resolvesTo(expression.receiverExpression, target)
          ) {
            managed = true
          }
        }

        override fun visitReturnExpression(expression: KtReturnExpression) {
          super.visitReturnExpression(expression)
          if (allowReturn && resolvesTo(expression.returnedExpression, target)) {
            managed = true
          }
        }
      },
    )
    return managed
  }

  private fun KaSession.resolvesTo(expr: KtExpression?, target: KtProperty): Boolean {
    var current = expr
    while (current is KtParenthesizedExpression) current = current.expression
    if (current is KtDotQualifiedExpression && current.receiverExpression is KtThisExpression) {
      current = current.selectorExpression
    }
    val ref = current as? KtNameReferenceExpression ?: return false
    return ref.mainReference.resolve() == target
  }
}

// ---------------------------------------------------------------------------------------------------------------------
// TruffleDataTapeEscape

/**
 * Borrowed `TapeValue` views (`truffledatatape` types) point directly into native session or message memory freed when
 * `.use { … }` or `TapeSession.with(…)` closes. Allowing a borrowed `TapeValue` to escape via implicit or explicit
 * return, property/outer-variable assignment, outer array/collection mutation, or an escaping closure leaves a
 * dangling native view.
 */
class TruffleDataTapeEscape(config: Config) : TruffleRule(config, "truffledatatape"), RequiresAnalysisApi {
  private val tapeTypes = policy.owners("truffledatatape")
  private val resourcePackages = policy.list("truffledatatape.resources")
  private val snapshotTypes = policy.list("truffledatatape.snapshots")

  private val collectionType = ClassId.topLevel(FqName("java.util.Collection"))
  private val ktMutableCollection = ClassId.topLevel(FqName("kotlin.collections.MutableCollection"))
  private val mapType = ClassId.topLevel(FqName("java.util.Map"))
  private val ktMutableMap = ClassId.topLevel(FqName("kotlin.collections.MutableMap"))
  private val atomicRef = ClassId.topLevel(FqName("java.util.concurrent.atomic.AtomicReference"))
  private val atomicRefArray = ClassId.topLevel(FqName("java.util.concurrent.atomic.AtomicReferenceArray"))
  private val threadType = ClassId.topLevel(FqName("java.lang.Thread"))
  private val executorType = ClassId.topLevel(FqName("java.util.concurrent.Executor"))
  private val completableFuture = ClassId.topLevel(FqName("java.util.concurrent.CompletableFuture"))

  private val collectionMutators =
    setOf("add", "addFirst", "addLast", "set", "push", "offer", "offerFirst", "offerLast")
  private val mapMutators = setOf("put", "putIfAbsent", "replace", "set")
  private val atomicMutators =
    setOf("set", "lazySet", "getAndSet", "compareAndSet", "compareAndExchange")
  private val executorMethods = setOf("execute", "submit", "invokeAll", "invokeAny")
  private val futureMethods = setOf("runAsync", "supplyAsync")

  override fun visitProperty(property: KtProperty) {
    super.visitProperty(property)
    if (!isStaticProperty(property)) return
    analyze(property) {
      if (carriesTape(property.symbol.returnType, 0)) {
        report(property, "A static property cannot safely hold a borrowed TapeValue.")
      }
    }
  }

  override fun visitLambdaExpression(lambda: KtLambdaExpression) {
    super.visitLambdaExpression(lambda)
    analyze(lambda) {
      if (!isBorrowLambda(lambda)) return
      val last = lambda.bodyExpression?.statements?.lastOrNull() ?: return
      if (last is KtReturnExpression || last is KtThrowExpression || last is KtDeclaration) return
      val facts = analyzeScope(lambda)
      val reason = escapeReason(last, facts, HashSet()) ?: return
      report(last, "Returning $reason escapes the TruffleData session scope.")
    }
  }

  override fun visitReturnExpression(expression: KtReturnExpression) {
    super.visitReturnExpression(expression)
    val value = expression.returnedExpression ?: return
    analyze(expression) {
      val scope = returnedScope(expression) ?: return
      val facts = analyzeScope(scope)
      val reason = escapeReason(value, facts, HashSet()) ?: return
      report(expression, "Returning $reason escapes the TruffleData session scope.")
    }
  }

  override fun visitBinaryExpression(expression: KtBinaryExpression) {
    super.visitBinaryExpression(expression)
    val token = expression.operationToken
    if (token != KtTokens.EQ && token != KtTokens.PLUSEQ) return
    val left = expression.left ?: return
    val right = expression.right ?: return

    analyze(expression) {
      if (token == KtTokens.EQ) {
        val staticProp = (propertyOf(left)?.psi as? KtProperty)?.takeIf { isStaticProperty(it) }
        if (staticProp != null && carriesTape(right.expressionType, 0)) {
          report(
            expression,
            "Storing a borrowed TapeValue in static property '${staticProp.name}' escapes its session.",
          )
          return
        }
      }

      for (scope in enclosingScopes(expression)) {
        val facts = analyzeScope(scope)
        val target =
          if (token == KtTokens.PLUSEQ) {
            if (isMutableCollectionOrMap(left.expressionType) && receiverOutlives(left, facts)) {
              "outer collection '${left.text}'"
            } else null
          } else {
            escapingTarget(left, facts)
          } ?: continue
        val reason = escapeReason(right, facts, HashSet()) ?: continue
        report(expression, "Storing $reason in $target escapes the TruffleData session scope.")
        return
      }
    }
  }

  override fun visitCallExpression(expression: KtCallExpression) {
    super.visitCallExpression(expression)
    val name = expression.calleeExpression?.text ?: return
    analyze(expression) {
      // `msg.use(JsonMessage::root)` or `session.with(bytes, ::id)` without an inline lambda.
      if ((name == "use" || name == "with") &&
        isBorrowCallReceiver(expression) &&
        !hasLambdaArgument(expression) &&
        carriesTape(expression.expressionType, 0)
      ) {
        report(expression, "Returning a borrowed TapeValue escapes the TruffleData session scope.")
        return
      }

      if (expression.valueArguments.isEmpty()) return
      val scopes = enclosingScopes(expression)
      if (scopes.isEmpty()) return
      val resolved = call(expression)?.partiallyAppliedSymbol?.symbol ?: return

      val isThreadCtor =
        resolved is KaConstructorSymbol &&
          resolved.containingClassId?.let { isSubtype(findClass(it)?.defaultType, threadType) } == true
      val ownerId = resolved.callableId?.classId
      val ownerType = ownerId?.let { findClass(it)?.defaultType }
      val async =
        isThreadCtor ||
          (name in executorMethods && isSubtype(ownerType, executorType)) ||
          (name in futureMethods && isSubtype(ownerType, completableFuture))
      val mutates =
        (name in collectionMutators &&
          (isSubtype(ownerType, collectionType) || isSubtype(ownerType, ktMutableCollection))) ||
          (name in mapMutators && (isSubtype(ownerType, mapType) || isSubtype(ownerType, ktMutableMap))) ||
          (name in atomicMutators && (isSubtype(ownerType, atomicRef) || isSubtype(ownerType, atomicRefArray)))
      if (!async && !mutates) return

      val receiver = (expression.parent as? KtQualifiedExpression)?.takeIf { it.selectorExpression == expression }
        ?.receiverExpression

      for (scope in scopes) {
        val facts = analyzeScope(scope)
        if (mutates && !receiverOutlives(receiver, facts)) continue
        for (arg in expression.valueArguments) {
          val argExpr = arg.getArgumentExpression() ?: continue
          val reason = escapeReason(argExpr, facts, HashSet()) ?: continue
          val where =
            when {
              isThreadCtor -> "'new Thread'"
              async -> "an asynchronous task"
              else -> "'${ownerId?.shortClassName ?: "collection"}.$name'"
            }
          report(expression, "Passing $reason to $where escapes the TruffleData session scope.")
          return
        }
      }
    }
  }

  private fun KaSession.isMutableCollectionOrMap(type: KaType?): Boolean =
    isSubtype(type, collectionType) ||
      isSubtype(type, ktMutableCollection) ||
      isSubtype(type, mapType) ||
      isSubtype(type, ktMutableMap)

  private fun KaSession.carriesTape(type: KaType?, depth: Int): Boolean {
    if (type == null || depth > 4) return false
    if (tapeTypes.any { isSubtype(type, classId(it)) }) return true
    type.arrayElementType?.let { if (carriesTape(it, depth + 1)) return true }
    val cls = type.asClassType()
    if (cls != null) {
      for (arg in cls.typeArguments) {
        if (carriesTape(arg.type, depth + 1)) return true
      }
    }
    return false
  }

  private fun KaSession.isSnapshot(type: KaType?): Boolean =
    type != null && snapshotTypes.any { isSubtype(type, classId(it)) }

  private fun KaSession.isResourceType(type: KaType?): Boolean {
    val pkg = type?.asClassType()?.classId?.packageFqName?.asString() ?: return false
    return Policy.inPackages(pkg, resourcePackages)
  }

  private fun KaSession.isBorrowCallReceiver(call: KtCallExpression): Boolean {
    val receiver = (call.parent as? KtQualifiedExpression)?.takeIf { it.selectorExpression == call }
      ?.receiverExpression
    if (receiver != null && isResourceType(receiver.expressionType)) return true
    val applied = call(call)?.partiallyAppliedSymbol ?: return false
    if (isResourceType(applied.extensionReceiver?.type) || isResourceType(applied.dispatchReceiver?.type)) {
      return true
    }
    val ownerPkg = applied.symbol.callableId?.packageName?.asString() ?: return false
    return Policy.inPackages(ownerPkg, resourcePackages)
  }

  private fun hasLambdaArgument(call: KtCallExpression): Boolean =
    call.lambdaArguments.isNotEmpty() ||
      call.valueArguments.any { it.getArgumentExpression() is KtLambdaExpression }

  private fun KaSession.isBorrowLambda(lambda: KtLambdaExpression): Boolean {
    val call =
      when (val p = lambda.parent) {
        is org.jetbrains.kotlin.psi.KtLambdaArgument -> p.parent as? KtCallExpression
        is org.jetbrains.kotlin.psi.KtValueArgument -> p.parent?.parent as? KtCallExpression
        else -> null
      } ?: return false
    val name = call.calleeExpression?.text ?: return false
    return (name == "use" || name == "with") && isBorrowCallReceiver(call)
  }

  private fun KaSession.isInlineBorrowCall(expr: KtExpression): Boolean {
    val call = (expr as? KtQualifiedExpression)?.selectorExpression as? KtCallExpression
      ?: expr as? KtCallExpression ?: return false
    val name = call.calleeExpression?.text ?: return false
    return (name == "use" || name == "with") && hasLambdaArgument(call) && isBorrowCallReceiver(call)
  }

  private fun KaSession.enclosingScopes(element: KtElement): List<KtLambdaExpression> {
    val out = ArrayList<KtLambdaExpression>()
    var current: PsiElement? = element.parent
    while (current != null) {
      if (current is KtLambdaExpression && isBorrowLambda(current)) out.add(current)
      current = current.parent
    }
    return out
  }

  private fun KaSession.returnedScope(returnExpr: KtReturnExpression): KtLambdaExpression? {
    val label = returnExpr.getTargetLabel()
    val targetPsi =
      if (label != null) label.mainReference.resolve()
      else returnExpr.getStrictParentOfType<KtNamedFunction>()
    var current: PsiElement? = returnExpr.parent
    while (current != null) {
      if (current is KtLambdaExpression && isBorrowLambda(current)) {
        return current
      }
      if (current == targetPsi || (current is KtLambdaExpression && current.functionLiteral == targetPsi)) {
        return null
      }
      current = current.parent
    }
    return null
  }

  private class ScopeFacts(
    val scope: KtLambdaExpression,
    val declaredDecls: Set<PsiElement>,
    val declaredClasses: Set<KtClassOrObject>,
    val resources: Set<PsiElement>,
    val localValues: Map<PsiElement, MutableList<KtExpression>>,
  )

  private fun KaSession.analyzeScope(scope: KtLambdaExpression): ScopeFacts {
    val declaredDecls = HashSet<PsiElement>()
    val declaredClasses = HashSet<KtClassOrObject>()
    val resources = HashSet<PsiElement>()
    val localValues = HashMap<PsiElement, MutableList<KtExpression>>()

    // Explicit lambda parameters (`{ s -> ... }`), plus receiver variable of `s.use { ... }`!
    for (param in scope.valueParameters) {
      declaredDecls.add(param)
      resources.add(param)
    }
    scope.functionLiteral.symbol.valueParameters.forEach { sym ->
      sym.psi?.let {
        declaredDecls.add(it)
        resources.add(it)
      }
    }
    val call =
      when (val p = scope.parent) {
        is org.jetbrains.kotlin.psi.KtLambdaArgument -> p.parent as? KtCallExpression
        is org.jetbrains.kotlin.psi.KtValueArgument -> p.parent?.parent as? KtCallExpression
        else -> null
      }
    val callReceiver = (call?.parent as? KtQualifiedExpression)?.receiverExpression
    ((callReceiver as? KtNameReferenceExpression)?.mainReference?.resolve())?.let { resources.add(it) }

    scope.bodyExpression?.accept(
      object : KtTreeVisitorVoid() {
        override fun visitClassOrObject(classOrObject: KtClassOrObject) {
          declaredClasses.add(classOrObject)
          super.visitClassOrObject(classOrObject)
        }

        override fun visitProperty(property: KtProperty) {
          declaredDecls.add(property)
          property.initializer?.let {
            localValues.getOrPut(property) { ArrayList() }.add(it)
          }
          super.visitProperty(property)
        }

        override fun visitParameter(parameter: KtParameter) {
          declaredDecls.add(parameter)
          super.visitParameter(parameter)
        }

        override fun visitBinaryExpression(expression: KtBinaryExpression) {
          if (expression.operationToken == KtTokens.EQ) {
            val lhs = (expression.left as? KtNameReferenceExpression)?.mainReference?.resolve()
            val rhs = expression.right
            if (lhs != null && rhs != null) {
              localValues.getOrPut(lhs) { ArrayList() }.add(rhs)
            }
          }
          super.visitBinaryExpression(expression)
        }
      },
    )
    return ScopeFacts(scope, declaredDecls, declaredClasses, resources, localValues)
  }

  private fun KaSession.escapingTarget(lhs: KtExpression, facts: ScopeFacts): String? {
    var stripped: KtExpression = lhs
    while (stripped is KtParenthesizedExpression) stripped = stripped.expression ?: break
    if (stripped is KtArrayAccessExpression) {
      val arr = stripped.arrayExpression ?: return null
      return if (receiverOutlives(arr, facts)) "outer array '${arr.text}'" else null
    }
    val prop = propertyOf(stripped)
    if (prop != null) {
      val decl = prop.psi as? KtProperty
      if (decl != null && isStaticProperty(decl)) return "static property '${prop.name}'"
      if (stripped is KtQualifiedExpression) {
        return if (receiverOutlives(stripped.receiverExpression, facts)) "property '${prop.name}'" else null
      }
      val owner = decl?.getStrictParentOfType<KtClassOrObject>()
      if (owner == null || owner !in facts.declaredClasses) return "property '${prop.name}'"
      return null
    }
    if (stripped is KtNameReferenceExpression) {
      val target = stripped.mainReference.resolve() ?: return null
      if (target !in facts.declaredDecls && !PsiTreeUtil.isAncestor(facts.scope, target, true)) {
        return "outer variable '${stripped.getReferencedName()}'"
      }
    }
    return null
  }

  private fun KaSession.receiverOutlives(receiver: KtExpression?, facts: ScopeFacts): Boolean {
    if (receiver == null) return true
    var current: KtExpression = receiver
    while (current is KtParenthesizedExpression) current = current.expression ?: break
    if (current is KtThisExpression) {
      val target = current.instanceReference.mainReference.resolve() as? KtClassOrObject
      return target == null || target !in facts.declaredClasses
    }
    if (current is KtNameReferenceExpression) {
      val resolved = current.mainReference.resolve() ?: return false
      if (resolved is KtProperty && !resolved.isLocal) {
        if (isStaticProperty(resolved)) return true
        val owner = resolved.getStrictParentOfType<KtClassOrObject>()
        return owner == null || owner !in facts.declaredClasses
      }
      return resolved !in facts.declaredDecls && !PsiTreeUtil.isAncestor(facts.scope, resolved, true)
    }
    if (current is KtQualifiedExpression) {
      return receiverOutlives(current.receiverExpression, facts)
    }
    return false
  }

  private fun KaSession.isDirectSnapshotRoot(expr: KtExpression?): Boolean {
    var current = expr
    while (current is KtParenthesizedExpression) current = current.expression
    val qual = current as? KtQualifiedExpression ?: return false
    val call = qual.selectorExpression as? KtCallExpression ?: return false
    return call.calleeExpression?.text == "root" &&
      call.valueArguments.isEmpty() &&
      isSnapshot(qual.receiverExpression.expressionType)
  }

  private fun KaSession.escapeReason(
    raw: KtExpression?,
    facts: ScopeFacts,
    seen: MutableSet<PsiElement>,
  ): String? {
    var expr = raw ?: return null
    while (expr is KtParenthesizedExpression) expr = expr.expression ?: return null
    if (expr is KtBinaryExpressionWithTypeRHS) return escapeReason(expr.left, facts, seen)
    if (expr is KtPostfixExpression && expr.operationToken == KtTokens.EXCLEXCL) {
      return escapeReason(expr.baseExpression, facts, seen)
    }
    if (expr is KtIfExpression) {
      return escapeReason(expr.then, facts, seen) ?: escapeReason(expr.`else`, facts, seen)
    }
    if (expr is KtWhenExpression) {
      for (entry in expr.entries) {
        escapeReason(entry.expression, facts, seen)?.let { return it }
      }
      return null
    }
    if (isInlineBorrowCall(expr)) return null
    if (isDirectSnapshotRoot(expr)) return null

    if (expr is KtNameReferenceExpression) {
      val resolved = expr.mainReference.resolve()
      if (resolved != null && resolved in facts.declaredDecls) {
        val assigned = facts.localValues[resolved]
        if (!assigned.isNullOrEmpty() && seen.add(resolved)) {
          var aliasReason: String? = null
          var allSnapshots = true
          for (rhs in assigned) {
            val r = escapeReason(rhs, facts, seen)
            if (r != null && aliasReason == null) aliasReason = r
            if (!isDirectSnapshotRoot(rhs)) allSnapshots = false
          }
          if (allSnapshots) return null
          if (aliasReason != null) return aliasReason
        }
      }
    }

    if (carriesTape(expr.expressionType, 0)) return "a borrowed TapeValue"

    val call = (expr as? KtQualifiedExpression)?.selectorExpression as? KtCallExpression ?: expr as? KtCallExpression
    if (call != null && isContainerFactory(call)) {
      for (arg in call.valueArguments) {
        if (escapeReason(arg.getArgumentExpression(), facts, seen) != null) {
          return "a container holding a borrowed TapeValue"
        }
      }
    }

    if (expr is KtLambdaExpression || expr is KtCallableReferenceExpression || expr is KtObjectLiteralExpression) {
      if (capturesBorrowed(expr, facts)) return "a closure capturing a borrowed TapeValue"
    }
    return null
  }

  private fun isContainerFactory(call: KtCallExpression): Boolean {
    val name = call.calleeExpression?.text ?: return false
    return name in setOf(
      "arrayOf",
      "listOf",
      "mutableListOf",
      "setOf",
      "mutableSetOf",
      "mapOf",
      "mutableMapOf",
      "of",
      "copyOf",
      "asList",
      "ofNullable",
      "Pair",
      "Triple",
      "to",
    )
  }

  private fun KaSession.capturesBorrowed(closure: KtElement, facts: ScopeFacts): Boolean {
    if (closure is KtCallableReferenceExpression) {
      val recv = closure.receiverExpression
      if (recv != null && carriesTape(recv.expressionType, 0) && !isDirectSnapshotRoot(recv)) return true
      val resolved = (recv as? KtNameReferenceExpression)?.mainReference?.resolve()
      if (resolved != null && resolved in facts.resources) return true
    }

    var captured = false
    closure.accept(
      object : KtTreeVisitorVoid() {
        override fun visitSimpleNameExpression(expression: org.jetbrains.kotlin.psi.KtSimpleNameExpression) {
          super.visitSimpleNameExpression(expression)
          if (expression !is KtNameReferenceExpression) return
          val symbol = expression.mainReference.resolveToSymbol() as? KaVariableSymbol ?: return
          val decl = symbol.psi
          // Variables declared inside the closure itself aren't captured from outside.
          if (decl != null && PsiTreeUtil.isAncestor(closure, decl, true)) return
          // Implicit `it` of a borrow lambda has `psi == null` or points at the borrow functionLiteral.
          if (symbol is KaValueParameterSymbol &&
            symbol.containingDeclaration == facts.scope.functionLiteral.symbol
          ) {
            captured = true
            return
          }
          if (decl != null && decl in facts.resources) {
            captured = true
            return
          }
          if (symbol is KaLocalVariableSymbol || symbol is KaValueParameterSymbol ||
            (symbol is KaPropertySymbol && (decl as? KtProperty)?.isLocal == true)
          ) {
            if (carriesTape(symbol.returnType, 0)) {
              val assigned = decl?.let { facts.localValues[it] }
              val snapshotOnly = !assigned.isNullOrEmpty() && assigned.all { isDirectSnapshotRoot(it) }
              if (!snapshotOnly) captured = true
            } else if (decl != null && decl in facts.declaredDecls) {
              val assigned = facts.localValues[decl]
              if (assigned != null && assigned.any { escapeReason(it, facts, mutableSetOf(decl)) != null }) {
                captured = true
              }
            }
          }
        }
      },
    )
    return captured
  }
}
