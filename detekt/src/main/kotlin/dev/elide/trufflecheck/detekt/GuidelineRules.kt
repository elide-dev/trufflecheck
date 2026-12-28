/*
 * Copyright (c) 2024-2026 Elide Technologies, Inc.
 * SPDX-License-Identifier: Apache-2.0 OR MIT
 */

package dev.elide.trufflecheck.detekt

import dev.detekt.api.Config
import dev.detekt.api.RequiresAnalysisApi
import dev.elide.trufflecheck.Policy
import org.jetbrains.kotlin.analysis.api.KaSession
import org.jetbrains.kotlin.analysis.api.analyze
import org.jetbrains.kotlin.analysis.api.annotations.KaAnnotationValue
import org.jetbrains.kotlin.analysis.api.resolution.KaFunctionCall
import org.jetbrains.kotlin.analysis.api.resolution.symbol
import org.jetbrains.kotlin.analysis.api.symbols.KaValueParameterSymbol
import org.jetbrains.kotlin.analysis.api.types.KaClassType
import org.jetbrains.kotlin.idea.references.mainReference
import org.jetbrains.kotlin.name.ClassId
import org.jetbrains.kotlin.name.FqName
import org.jetbrains.kotlin.psi.KtBlockExpression
import org.jetbrains.kotlin.lexer.KtTokens
import org.jetbrains.kotlin.psi.KtCallExpression
import org.jetbrains.kotlin.psi.KtClassOrObject
import org.jetbrains.kotlin.psi.KtDotQualifiedExpression
import org.jetbrains.kotlin.psi.KtElement
import org.jetbrains.kotlin.psi.KtExpression
import org.jetbrains.kotlin.psi.KtFunctionLiteral
import org.jetbrains.kotlin.psi.KtNameReferenceExpression
import org.jetbrains.kotlin.psi.KtNamedFunction
import org.jetbrains.kotlin.psi.KtParameter
import org.jetbrains.kotlin.psi.KtThisExpression
import org.jetbrains.kotlin.psi.psiUtil.getStrictParentOfType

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

// ---------------------------------------------------------------------------------------------------------------------
// TruffleInlinedNodeTarget

/**
 * `this` passed as the node of an inlined profile or inlined node in a DSL specialization or exported message
 * (TR-INLINING-TARGET). Inlined means: an `InlinedProfile` receiver, a `@Cached(inline = true)` parameter, or a
 * `@Cached` parameter whose type is `@GenerateInline(inlineByDefault = true)`; other cached nodes are left alone.
 */
class TruffleInlinedNodeTarget(config: Config) : TruffleRule(config, "inlinetarget"), RequiresAnalysisApi {
  private val inlinedProfile = ClassId.topLevel(FqName("com.oracle.truffle.api.profiles.InlinedProfile"))
  private val cached = ClassId.topLevel(FqName("com.oracle.truffle.api.dsl.Cached"))
  private val generateInline = ClassId.topLevel(FqName("com.oracle.truffle.api.dsl.GenerateInline"))

  override fun visitCallExpression(expression: KtCallExpression) {
    super.visitCallExpression(expression)
    val self = expression.valueArguments.mapNotNull { it.getArgumentExpression() as? KtThisExpression }.firstOrNull()
      ?: return
    if (self.labelQualifier != null) return
    val function = expression.getStrictParentOfType<KtNamedFunction>() ?: return
    analyze(expression) {
      val annotations = function.symbol.annotations
      if (!(Truffle.SPECIALIZATION in annotations || Truffle.FALLBACK in annotations ||
          Truffle.EXPORT_MESSAGE in annotations)) {
        return
      }
      val resolved = call(expression) as? KaFunctionCall<*> ?: return
      val parameter = resolved.valueArgumentMapping[self] ?: return
      if (!isNode(parameter.returnType)) return
      val receiver = (expression.parent as? KtDotQualifiedExpression)?.takeIf { it.selectorExpression == expression }
        ?.receiverExpression ?: return
      val kind = inlined(receiver, function) ?: return
      report(self, "'this' is passed as the node of $kind.")
    }
  }

  private fun KaSession.inlined(receiver: KtExpression, function: KtNamedFunction): String? {
    if (isSubtype(receiver.expressionType, inlinedProfile)) return "an inlined profile"
    val reference = receiver as? KtNameReferenceExpression ?: return null
    val parameter = reference.mainReference.resolveToSymbol() as? KaValueParameterSymbol ?: return null
    if ((parameter.psi as? KtParameter)?.ownerFunction != function) return null
    val annotation = parameter.annotations[cached].firstOrNull() ?: return null
    val inline = annotation.arguments.firstOrNull { it.name.asString() == "inline" }?.let { constant(it.expression) }
    if (inline != null) return if (inline == true) "an inlined node" else null
    val generate = (parameter.returnType as? KaClassType)?.symbol?.annotations?.get(generateInline)?.firstOrNull()
      ?: return null
    val value = generate.arguments.firstOrNull { it.name.asString() == "value" }?.let { constant(it.expression) }
    val byDefault = generate.arguments.firstOrNull { it.name.asString() == "inlineByDefault" }?.let { constant(it.expression) }
    return if (value != false && byDefault == true) "an inlined node" else null
  }

  private fun constant(value: KaAnnotationValue): Any? = (value as? KaAnnotationValue.ConstantValue)?.value?.value
}

// ---------------------------------------------------------------------------------------------------------------------
// TruffleExecuteNamedHelper

/**
 * In a DSL node (one declaring `@Specialization`/`@Fallback` functions), a `@Specialization` named `execute*`, or an
 * overridable (`open`, or non-final `override`) helper with a body named `execute*` (TR-DSL-EXECUTE-ENTRIES).
 */
class TruffleExecuteNamedHelper(config: Config) : TruffleRule(config, "executehelper"), RequiresAnalysisApi {
  override fun visitNamedFunction(function: KtNamedFunction) {
    super.visitNamedFunction(function)
    val name = function.name ?: return
    if (!name.startsWith("execute")) return
    val owner = (function.parent as? org.jetbrains.kotlin.psi.KtClassBody)?.parent as? KtClassOrObject ?: return
    analyze(function) {
      if (!extendsNode(owner)) return
      val dsl = owner.declarations.filterIsInstance<KtNamedFunction>().any { isSpecialization(it) }
      if (!dsl) return
      if (isSpecialization(function)) {
        report(function, "The specialization '$name' is named like an execute method.")
        return
      }
      if (!function.hasBody() || function.hasModifier(KtTokens.PRIVATE_KEYWORD)) return
      val overridable =
        function.hasModifier(KtTokens.OPEN_KEYWORD) ||
          (function.hasModifier(KtTokens.OVERRIDE_KEYWORD) && !function.hasModifier(KtTokens.FINAL_KEYWORD))
      if (overridable) report(function, "'$name' is an overridable helper named like an execute method.")
    }
  }

  private fun KaSession.isSpecialization(function: KtNamedFunction): Boolean =
    function.symbol.annotations.let { Truffle.SPECIALIZATION in it || Truffle.FALLBACK in it }
}

// ---------------------------------------------------------------------------------------------------------------------
// TruffleInteropSizeNarrowing

/** `lib.getArraySize(x).toInt()` (or `getBufferSize`/`getHashSize`, to Int, Short, Byte or Char): TR-INTEROP-ARRAY-SIZE. */
class TruffleInteropSizeNarrowing(config: Config) : TruffleRule(config, "interopsize"), RequiresAnalysisApi {
  private val interop = ClassId.topLevel(FqName("com.oracle.truffle.api.interop.InteropLibrary"))
  private val sizes = setOf("getArraySize", "getBufferSize", "getHashSize")
  private val narrowing = setOf("toInt", "toShort", "toByte", "toChar")

  override fun visitCallExpression(expression: KtCallExpression) {
    super.visitCallExpression(expression)
    val conversion = expression.calleeExpression?.text ?: return
    if (conversion !in narrowing || expression.valueArguments.isNotEmpty()) return
    val qualified = expression.parent as? org.jetbrains.kotlin.psi.KtQualifiedExpression ?: return
    if (qualified.selectorExpression != expression) return
    val size = (qualified.receiverExpression as? org.jetbrains.kotlin.psi.KtQualifiedExpression)?.selectorExpression
      as? KtCallExpression ?: qualified.receiverExpression as? KtCallExpression ?: return
    val name = size.calleeExpression?.text ?: return
    if (name !in sizes) return
    analyze(expression) {
      val resolved = call(size) ?: return
      val owner = resolved.partiallyAppliedSymbol.symbol.callableId?.classId ?: return
      val type = findClass(owner)?.defaultType ?: return
      if (isSubtype(type, interop)) report(qualified, "'$name' is narrowed with $conversion().")
    }
  }
}

// ---------------------------------------------------------------------------------------------------------------------
// TruffleSystemPropertyOption

/**
 * In language packages (`sysprop.scope`, defaulting to `language.scope`), a system property or environment read stored
 * in a static: a top-level, `object` or companion property's initializer or an `object`'s `init` block, or an
 * assignment to such a property (TR-ENV-OPTIONS).
 */
class TruffleSystemPropertyOption(config: Config) : TruffleRule(config, "sysprop"), RequiresAnalysisApi {
  private val calls = Calls(policy, "sysprop")
  private val scope = policy.scope("sysprop")

  override fun visitCallExpression(expression: KtCallExpression) {
    super.visitCallExpression(expression)
    if (scope.isEmpty() || !Policy.inPackages(expression.containingKtFile.packageFqName.asString(), scope)) return
    analyze(expression) {
      if (!calls.matches(this, expression)) return
      if (!inStaticInitializer(expression) && !assignedToStatic(expression)) return
      report(expression, "'${expression.calleeExpression?.text}' is read into a static.")
    }
  }

  private fun KaSession.assignedToStatic(expression: KtCallExpression): Boolean {
    val assignment = expression.outermost().parent as? org.jetbrains.kotlin.psi.KtBinaryExpression ?: return false
    if (assignment.operationToken != KtTokens.EQ || assignment.right != expression.outermost()) return false
    val property = propertyOf(assignment.left)?.psi as? org.jetbrains.kotlin.psi.KtProperty ?: return false
    return isStaticProperty(property)
  }
}

// ---------------------------------------------------------------------------------------------------------------------
// TruffleHostClassLoaderBypass

/**
 * In guest-implementation packages (`hostclassloader.scope`, defaulting to `language.scope`), direct
 * `ClassLoader.getPlatformClassLoader()`, `ClassLoader.getSystemClassLoader()` and `Class.forName(…)` lookups bypass
 * `TruffleLanguage.Env`'s host-lookup permission and class filter (`allowHostClassLookup` / `HostAccess.NONE`).
 */
class TruffleHostClassLoaderBypass(config: Config) : TruffleRule(config, "hostclassloader"), RequiresAnalysisApi {
  private val calls = Calls(policy, "hostclassloader")
  private val entries = policy.calls("hostclassloader")
  private val scope = policy.scope("hostclassloader")
  private val allow = policy.list("hostclassloader.allow")
  private val markers = policy.list("hostclassloader.marker")

  override fun visitCallExpression(expression: KtCallExpression) {
    super.visitCallExpression(expression)
    if (scope.isEmpty() || !Policy.inPackages(expression.containingKtFile.packageFqName.asString(), scope)) return
    analyze(expression) {
      if (!calls.matches(this, expression) || exempted(expression)) return
      val id = call(expression)?.partiallyAppliedSymbol?.symbol?.callableId
      val display =
        if (id?.classId != null) "${id.classId!!.shortClassName}.${id.callableName}"
        else expression.calleeExpression?.text ?: expression.text
      report(expression, "'$display' bypasses the context's host lookup policy.")
    }
  }

  override fun visitCallableReferenceExpression(expression: org.jetbrains.kotlin.psi.KtCallableReferenceExpression) {
    super.visitCallableReferenceExpression(expression)
    if (scope.isEmpty() || !Policy.inPackages(expression.containingKtFile.packageFqName.asString(), scope)) return
    analyze(expression) {
      val symbol =
        expression.callableReference.mainReference.resolveToSymbol()
          as? org.jetbrains.kotlin.analysis.api.symbols.KaCallableSymbol ?: return
      val id = symbol.callableId ?: return
      val owner = id.classId?.asSingleFqName()?.asString() ?: return
      val name = id.callableName.asString()
      val matched =
        entries.any { entry ->
          !entry.constructor() &&
            entry.method() == name &&
            (owner == entry.owner() || isSubtype(findClass(id.classId!!)?.defaultType, classId(entry.owner())))
        }
      if (!matched || exempted(expression)) return
      report(expression, "'${id.classId!!.shortClassName}.$name' bypasses the context's host lookup policy.")
    }
  }

  private fun KaSession.exempted(element: KtElement): Boolean {
    var current: com.intellij.psi.PsiElement? = element
    while (current != null) {
      if (current is KtClassOrObject) {
        val fq = current.fqName?.asString()
        if (fq != null && Policy.inPackages(fq, allow)) return true
      }
      if (current is org.jetbrains.kotlin.psi.KtDeclaration &&
        current !is KtParameter &&
        markers.isNotEmpty()
      ) {
        val annotations =
          runCatching { current.symbol.annotations.mapNotNull { it.classId?.asSingleFqName()?.asString() } }
            .getOrDefault(emptyList())
        if (annotations.any { it in markers }) return true
      }
      current = current.parent
    }
    return false
  }
}

// ---------------------------------------------------------------------------------------------------------------------
// TruffleCallWithoutLocation

/**
 * `CallTarget.call(vararg args)` outside compiled code where a node is in scope (`this` in a node's member function, or
 * a `Node` parameter): the overload without a node gives the callee the wrong location (#20).
 */
class TruffleCallWithoutLocation(config: Config) : TruffleRule(config, "calllocation"), RequiresAnalysisApi {
  private val callTarget = ClassId.topLevel(FqName("com.oracle.truffle.api.CallTarget"))

  override fun visitCallExpression(expression: KtCallExpression) {
    super.visitCallExpression(expression)
    if (expression.calleeExpression?.text != "call") return
    analyze(expression) {
      val symbol = call(expression)?.partiallyAppliedSymbol?.symbol as? org.jetbrains.kotlin.analysis.api.symbols.KaNamedFunctionSymbol
        ?: return
      if (symbol.valueParameters.size != 1 || !symbol.valueParameters[0].isVararg) return
      val owner = symbol.callableId?.classId?.let { findClass(it) }?.defaultType ?: return
      if (!isSubtype(owner, callTarget)) return
      val location = location(expression) ?: return
      if (inPartialEvaluation(expression)) return
      report(expression, "Pass '$location' as the call's location: target.call($location, …).")
    }
  }

  private fun KaSession.location(expression: KtCallExpression): String? {
    val function = expression.getStrictParentOfType<KtNamedFunction>() ?: return null
    val owner = function.getStrictParentOfType<KtClassOrObject>()
    val companion = owner is org.jetbrains.kotlin.psi.KtObjectDeclaration
    if (!companion && (function.parent as? org.jetbrains.kotlin.psi.KtClassBody)?.parent == owner && extendsNode(owner)) {
      return "this"
    }
    return function.valueParameters.firstOrNull { isNode(it.symbol.returnType) }?.name
  }
}

// ---------------------------------------------------------------------------------------------------------------------
// TruffleRestrictedApi

/**
 * Policy-driven API restrictions in named groups (`restricted.<group>`; see the Error Prone twin and the default
 * policy for the keys): calls, constructions and field reads of restricted APIs, VarHandle accesses through handles
 * the group's `.handles` types create, and functions overriding a restricted method, outside the allowed classes and
 * marked declarations, in the group's packages or in compiled code.
 */
class TruffleRestrictedApi(config: Config) : TruffleRule(config, "restricted"), RequiresAnalysisApi {
  private val groups = policy.restrictionGroups()
  private val varHandle = ClassId.topLevel(FqName("java.lang.invoke.VarHandle"))
  private val jdk = setOf("java", "javax", "jdk", "sun", "kotlin")

  private fun KaSession.subtype(id: ClassId?, owner: String): Boolean {
    if (id == null) return false
    // Local and anonymous classes have no stable id to look up.
    val type = runCatching { findClass(id) }.getOrNull()?.defaultType ?: return false
    return isSubtype(type, classId(owner))
  }

  override fun visitCallExpression(expression: KtCallExpression) {
    super.visitCallExpression(expression)
    if (groups.isEmpty()) return
    analyze(expression) {
      val resolved = call(expression) ?: return
      val symbol = resolved.partiallyAppliedSymbol.symbol
      for (group in groups) {
        val display =
          if (symbol is org.jetbrains.kotlin.analysis.api.symbols.KaConstructorSymbol) {
            val created = symbol.containingClassId ?: continue
            val name = created.asSingleFqName().asString()
            group.entries().firstOrNull { entry ->
              entry.constructs() &&
                (name == entry.owner() ||
                  (subtype(created, entry.owner()) && !Policy.inPackages(created.packageFqName.asString(), jdk)))
            }?.let { "new ${created.shortClassName}" }
          } else {
            val id = symbol.callableId ?: continue
            val name = id.callableName.asString()
            group.entries().firstOrNull { entry ->
              (entry.type() || entry.names(name)) && subtype(id.classId, entry.owner())
            }?.let { "${id.classId?.shortClassName}.$name" } ?: handleAccess(expression, id, group)
          }
        if (display != null && check(expression, group, display)) return
      }
    }
  }

  /** A VarHandle access through a handle that one of the group's `.handles` types created. */
  private fun KaSession.handleAccess(
    expression: KtCallExpression,
    id: org.jetbrains.kotlin.name.CallableId,
    group: dev.elide.trufflecheck.Policy.RestrictionGroup,
  ): String? {
    if (group.handles().isEmpty() || id.classId != varHandle) return null
    var receiver = (expression.parent as? KtDotQualifiedExpression)?.takeIf { it.selectorExpression == expression }
      ?.receiverExpression ?: return null
    (propertyOf(receiver)?.psi as? org.jetbrains.kotlin.psi.KtProperty)?.initializer?.let { receiver = it }
    repeat(8) {
      val call = (receiver as? KtDotQualifiedExpression)?.selectorExpression as? KtCallExpression
        ?: receiver as? KtCallExpression ?: return null
      val owner = call(call)?.partiallyAppliedSymbol?.symbol?.callableId ?: return null
      if (group.handles().any { subtype(owner.classId, it) }) {
        return "VarHandle.${id.callableName} on a handle from ${owner.classId?.shortClassName}.${owner.callableName}"
      }
      if (owner.classId != varHandle) return null
      receiver = (call.parent as? KtDotQualifiedExpression)?.receiverExpression ?: return null
    }
    return null
  }

  /** `Type#FIELD` entries: reads of a restricted Java field (`System.out`). */
  override fun visitSimpleNameExpression(expression: org.jetbrains.kotlin.psi.KtSimpleNameExpression) {
    super.visitSimpleNameExpression(expression)
    if (groups.isEmpty() || expression !is KtNameReferenceExpression) return
    if (expression.parent is KtCallExpression) return
    analyze(expression) {
      val symbol = expression.mainReference.resolveToSymbol() as? org.jetbrains.kotlin.analysis.api.symbols.KaVariableSymbol
        ?: return
      val id = symbol.callableId ?: return
      val owner = id.classId?.asSingleFqName()?.asString() ?: return
      val name = id.callableName.asString()
      for (group in groups) {
        if (group.entries().any { it.names(name) && it.owner() == owner } &&
          check(expression, group, "${id.classId?.shortClassName}.$name")) {
          return
        }
      }
    }
  }

  /** Functions overriding a restricted method, and Kotlin's `finalize()` convention for `Object#finalize`. */
  override fun visitNamedFunction(function: KtNamedFunction) {
    super.visitNamedFunction(function)
    if (groups.isEmpty()) return
    val name = function.name ?: return
    analyze(function) {
      val overridden = function.symbol.allOverriddenSymbols.mapNotNull { it.callableId }.toList()
      for (group in groups) {
        if (group.compiled()) continue
        val entry = group.entries().firstOrNull { entry ->
          entry.names(name) &&
            (overridden.any { it.classId?.asSingleFqName()?.asString() == entry.owner() } ||
              (entry.owner() == "java.lang.Object" && name == "finalize" && function.valueParameters.isEmpty()))
        } ?: continue
        if (check(function, group, "an override of ${entry.owner().substringAfterLast('.')}.$name")) return
      }
    }
  }

  /** Applies the group's scope, allow list and markers, and reports; whether it reported. */
  private fun KaSession.check(
    element: KtElement,
    group: dev.elide.trufflecheck.Policy.RestrictionGroup,
    display: String,
  ): Boolean {
    if (group.compiled()) {
      if (!inPartialEvaluation(element)) return false
    } else if (!Policy.inPackages(element.containingKtFile.packageFqName.asString(), group.packages())) {
      return false
    }
    var current: com.intellij.psi.PsiElement? = element
    while (current != null) {
      if (current is KtClassOrObject) {
        val fq = current.fqName?.asString()
        if (fq != null && Policy.inPackages(fq, group.allow())) return false
      }
      if (current is org.jetbrains.kotlin.psi.KtDeclaration && current !is org.jetbrains.kotlin.psi.KtParameter &&
        group.markers().isNotEmpty()) {
        val annotations = runCatching { current.symbol.annotations.mapNotNull { it.classId?.asSingleFqName()?.asString() } }
          .getOrDefault(emptyList())
        if (annotations.any { it in group.markers() }) return false
      }
      current = current.parent
    }
    report(
      dev.detekt.api.Finding(
        dev.detekt.api.Entity.from(element),
        "'$display' is restricted (${group.name()}). ${group.message()}",
      ),
    )
    return true
  }
}

// ---------------------------------------------------------------------------------------------------------------------
// TruffleRuntimeInitConstant

/**
 * A static `val` (top-level, `object` or companion) holding a memory layout or VarHandle (`layoutinit` types) in a
 * class Native Image initializes at run time (#12). Active only when the class-initialization policy is configured.
 */
class TruffleRuntimeInitConstant(config: Config) : TruffleRule(config, "layoutinit"), RequiresAnalysisApi {
  private val types = policy.owners("layoutinit")

  override fun visitProperty(property: org.jetbrains.kotlin.psi.KtProperty) {
    super.visitProperty(property)
    if (!policy.classInitConfigured() || property.isVar || !isStaticProperty(property)) return
    val owner =
      if (property.isTopLevel) facade(property.containingKtFile)
      else property.getStrictParentOfType<KtClassOrObject>()?.let(::binaryName) ?: return
    if (policy.initializedAtBuildTime(owner)) return
    analyze(property) {
      val type = property.symbol.returnType
      val match = types.firstOrNull { isSubtype(type, classId(it)) } ?: return
      report(
        property,
        "'${property.name}' is a ${match.substringAfterLast('.')} constant in '${owner.substringAfterLast('.')}', " +
          "which initializes at run time.",
      )
    }
  }
}

// ---------------------------------------------------------------------------------------------------------------------
// TruffleBuildTimeMutableStatic

/**
 * Mutable static state in a class initialized at build time (#17): a static `var`, or a static `val` holding a
 * mutable collection (`MutableCollection`/`MutableMap`) or a `mutablestatic` type (`Atomic*`), unless
 * marked with a `mutablestatic.marker` annotation.
 */
class TruffleBuildTimeMutableStatic(config: Config) : TruffleRule(config, "mutablestatic"), RequiresAnalysisApi {
  private val types = policy.owners("mutablestatic").filterNot { it.endsWith(".*") }
  private val packages = policy.owners("mutablestatic").filter { it.endsWith(".*") }.map { it.removeSuffix(".*") }.toSet()
  private val markers = policy.list("mutablestatic.marker")
  private val mutableCollection = ClassId.topLevel(FqName("kotlin.collections.MutableCollection"))
  private val mutableMap = ClassId.topLevel(FqName("kotlin.collections.MutableMap"))

  override fun visitProperty(property: org.jetbrains.kotlin.psi.KtProperty) {
    super.visitProperty(property)
    if (!isStaticProperty(property) || property.hasModifier(KtTokens.CONST_KEYWORD)) return
    val owner =
      if (property.isTopLevel) facade(property.containingKtFile)
      else property.getStrictParentOfType<KtClassOrObject>()?.let(::binaryName) ?: return
    if (!policy.initializedAtBuildTime(owner)) return
    analyze(property) {
      val symbol = property.symbol as? org.jetbrains.kotlin.analysis.api.symbols.KaPropertySymbol ?: return
      if (annotationsOf(symbol).any { it.classId?.asSingleFqName()?.asString() in markers }) return
      val type = symbol.returnType
      val classId = (type as? KaClassType)?.classId
      val detail =
        when {
          property.isVar -> "is a mutable static"
          classId != null && (classId.packageFqName.asString() in packages || types.any { isSubtype(type, classId(it)) }) ->
            "holds an instance of ${classId.shortClassName}"
          isSubtype(type, mutableCollection) || isSubtype(type, mutableMap) -> "holds a mutable collection"
          else -> return
        }
      report(property, "'${property.name}' $detail.")
    }
  }
}

// ---------------------------------------------------------------------------------------------------------------------
// TruffleMutableNodeField

/**
 * Opt-in. In a node: a `var` property that is none of `@CompilationFinal`, `@Child`, `@Children`; and a `val` array
 * without `@CompilationFinal(dimensions = …)` (elements don't fold), or one whose elements a function writes
 * (invocation state). Node-typed and speculation-typed properties are left to their own rules; a
 * `mutablenode.marker` annotation exempts a property (TR-EXECUTION-STATE, #14).
 */
class TruffleMutableNodeField(config: Config) : TruffleRule(config, "mutablenode"), RequiresAnalysisApi {
  private val markers = policy.list("mutablenode.marker")
  private val speculation = policy.owners("nodestate")

  override fun visitProperty(property: org.jetbrains.kotlin.psi.KtProperty) {
    super.visitProperty(property)
    if (property.isLocal || property.isTopLevel) return
    val owner = property.getStrictParentOfType<KtClassOrObject>() ?: return
    if (owner is org.jetbrains.kotlin.psi.KtObjectDeclaration) return
    check(property, property.isVar, owner)
  }

  override fun visitParameter(parameter: KtParameter) {
    super.visitParameter(parameter)
    if (!parameter.hasValOrVar()) return
    val owner = parameter.getStrictParentOfType<KtClassOrObject>() ?: return
    check(parameter, parameter.isMutable, owner)
  }

  private fun check(declaration: org.jetbrains.kotlin.psi.KtCallableDeclaration, mutable: Boolean, owner: KtClassOrObject) {
    if (declaration.hasModifier(KtTokens.CONST_KEYWORD)) return
    analyze(declaration) {
      if (!extendsNode(owner)) return
      val symbol =
        when (declaration) {
          is org.jetbrains.kotlin.psi.KtProperty -> declaration.symbol as? org.jetbrains.kotlin.analysis.api.symbols.KaPropertySymbol
          is KtParameter -> declaration.symbol.let { (it as? KaValueParameterSymbol)?.generatedPrimaryConstructorProperty }
          else -> null
        } ?: return
      val annotations = annotationsOf(symbol).mapNotNull { it.classId }
      if (Truffle.COMPILATION_FINAL in annotations || Truffle.CHILD in annotations || Truffle.CHILDREN in annotations) return
      if (annotations.any { it.asSingleFqName().asString() in markers }) return
      val type = symbol.returnType
      val array = type.isArrayOrPrimitiveArray
      if (isNode(if (array) type.arrayElementType else type)) return
      if (speculation.any { isSubtype(type, classId(it)) }) return
      // Delegated and lazy properties are TruffleKotlinNodeHazards'.
      if ((declaration as? org.jetbrains.kotlin.psi.KtProperty)?.delegate != null) return
      val name = declaration.name
      when {
        mutable -> report(declaration, "'$name' is a mutable node property: compiled code loads it on every execution.")
        !array -> return
        writtenOutsideConstruction(owner, symbol) ->
          report(
            declaration,
            "'$name' is written per execution: invocation state in a node is shared by every activation and context;" +
              " keep it in a local or the frame.",
          )
        else ->
          report(
            declaration,
            "'$name' is an array without @CompilationFinal(dimensions = …): its elements are loads in compiled code." +
              " If they are fixed after construction, annotate it so they fold; if they're guest storage, mark it with" +
              " the policy's marker.",
          )
      }
    }
  }

  /** Whether a function of [owner] (not an initializer) writes elements of [property]. */
  private fun KaSession.writtenOutsideConstruction(
    owner: KtClassOrObject,
    property: org.jetbrains.kotlin.analysis.api.symbols.KaPropertySymbol,
  ): Boolean {
    var written = false
    for (function in owner.declarations.filterIsInstance<KtNamedFunction>()) {
      function.bodyExpression?.accept(
        object : org.jetbrains.kotlin.psi.KtTreeVisitorVoid() {
          override fun visitClassOrObject(classOrObject: KtClassOrObject) {}

          override fun visitBinaryExpression(expression: org.jetbrains.kotlin.psi.KtBinaryExpression) {
            super.visitBinaryExpression(expression)
            if (expression.operationToken !in KtTokens.ALL_ASSIGNMENTS) return
            val access = expression.left as? org.jetbrains.kotlin.psi.KtArrayAccessExpression ?: return
            if (propertyOf(access.arrayExpression) == property) written = true
          }

          override fun visitUnaryExpression(expression: org.jetbrains.kotlin.psi.KtUnaryExpression) {
            super.visitUnaryExpression(expression)
            if (expression.operationToken != KtTokens.PLUSPLUS && expression.operationToken != KtTokens.MINUSMINUS) return
            val access = expression.baseExpression as? org.jetbrains.kotlin.psi.KtArrayAccessExpression ?: return
            if (propertyOf(access.arrayExpression) == property) written = true
          }
        },
      )
      if (written) return true
    }
    return false
  }
}
