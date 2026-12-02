package com.example.inclusiveuianalyzer.core.rules.animation

import com.intellij.psi.PsiElement
import com.intellij.psi.PsiMethod
import com.intellij.psi.PsiVariable
import com.intellij.psi.util.PsiTreeUtil
import org.jetbrains.kotlin.lexer.KtTokens
import org.jetbrains.kotlin.psi.KtBinaryExpression
import org.jetbrains.kotlin.psi.KtCallExpression
import org.jetbrains.kotlin.psi.KtDotQualifiedExpression
import org.jetbrains.kotlin.psi.KtExpression
import org.jetbrains.kotlin.psi.KtFile
import org.jetbrains.kotlin.psi.KtParameter
import org.jetbrains.kotlin.psi.KtProperty
import org.jetbrains.kotlin.psi.KtTreeVisitorVoid
import org.jetbrains.kotlin.psi.KtValueArgument

object AnimationAnalyzer {

    private const val COMPOSE_ANIMATION_PACKAGE = "androidx.compose.animation.core"
    private const val OBJECT_ANIMATOR = "android.animation.ObjectAnimator"
    private const val VALUE_ANIMATOR = "android.animation.ValueAnimator"
    private const val ANDROID_ANIMATION_WILDCARD = "android.animation.*"
    private const val ANDROID_VIEW = "android.view.View"
    private const val ANDROID_VIEW_WILDCARD = "android.view.*"

    private val composeAnimationApis = setOf(
        "tween",
        "spring",
        "snap",
        "infiniteRepeatable",
        "repeatable",
        "rememberInfiniteTransition"
    )

    fun analyze(file: KtFile): List<AnimationInvocation> {
        val invocations = mutableListOf<AnimationInvocation>()
        val imports = importedSymbols(file)

        file.accept(object : KtTreeVisitorVoid() {
            override fun visitCallExpression(expression: KtCallExpression) {
                super.visitCallExpression(expression)
                analyzeCall(expression, imports)?.let(invocations::add)
            }

            override fun visitBinaryExpression(expression: KtBinaryExpression) {
                super.visitBinaryExpression(expression)
                analyzeAssignment(expression, imports)?.let(invocations::add)
            }
        })

        return invocations
    }

    private fun analyzeCall(
        call: KtCallExpression,
        imports: Map<String, String>
    ): AnimationInvocation? {
        val name = call.calleeExpression?.text?.substringAfterLast('.') ?: return null
        val composeApi = resolveComposeApi(call, imports)

        return when {
            composeApi == "tween" -> analyzeTween(call)
            composeApi == "spring" -> analyzeSpring(call)
            composeApi == "snap" -> analyzeSnap(call)
            composeApi?.let { it.startsWith("animate") && it.endsWith("AsState") } == true ->
                analyzeAnimateAsState(call, name)
            composeApi == "infiniteRepeatable" -> analyzeInfiniteRepeatable(call)
            composeApi == "repeatable" -> analyzeRepeatable(call)
            composeApi == "rememberInfiniteTransition" -> AnimationInvocation(
                kind = AnimationKind.INFINITE_TRANSITION,
                apiName = name,
                element = call,
                isInfinite = true
            )
            androidAnimatorFactoryKind(call, imports) != null ->
                analyzeAndroidAnimatorFactory(call, imports)
            isViewPropertyAnimatorFactory(call, imports) -> AnimationInvocation(
                kind = AnimationKind.VIEW_PROPERTY_ANIMATOR,
                apiName = "View.animate",
                element = call
            )
            name == "setDuration" && animatorKindForContext(call, imports) != null ->
                analyzeAnimatorDuration(call, imports)
            name == "setRepeatCount" && animatorKindForContext(call, imports) != null ->
                analyzeAnimatorRepeatCount(call, imports)
            else -> null
        }
    }

    private fun analyzeTween(call: KtCallExpression): AnimationInvocation {
        val duration = argument(call, "durationMillis", 0)
        val delay = argument(call, "delayMillis", 1)
        val easing = argument(call, "easing", 2)

        return AnimationInvocation(
            kind = AnimationKind.TWEEN,
            apiName = "tween",
            element = call,
            durationMillis = parseLong(duration),
            durationExpression = duration?.getArgumentExpression()?.text,
            delayMillis = parseLong(delay),
            easing = easing?.getArgumentExpression()?.text
        )
    }

    private fun analyzeSpring(call: KtCallExpression): AnimationInvocation {
        val damping = argument(call, "dampingRatio", 0)
        val stiffness = argument(call, "stiffness", 1)

        return AnimationInvocation(
            kind = AnimationKind.SPRING,
            apiName = "spring",
            element = call,
            dampingRatio = parseDampingRatio(damping),
            stiffness = parseStiffness(stiffness)
        )
    }

    private fun analyzeSnap(call: KtCallExpression): AnimationInvocation {
        val delay = argument(call, "delayMillis", 0)
        return AnimationInvocation(
            kind = AnimationKind.SNAP,
            apiName = "snap",
            element = call,
            delayMillis = parseLong(delay)
        )
    }

    private fun analyzeAnimateAsState(
        call: KtCallExpression,
        name: String
    ): AnimationInvocation {
        val animationSpec = argument(call, "animationSpec", 1)
        val specText = animationSpec?.getArgumentExpression()?.text

        return AnimationInvocation(
            kind = AnimationKind.ANIMATE_AS_STATE,
            apiName = name,
            element = call,
            animationSpec = specText
        )
    }

    private fun analyzeInfiniteRepeatable(call: KtCallExpression): AnimationInvocation {
        val animation = argument(call, "animation", 0)
        return AnimationInvocation(
            kind = AnimationKind.INFINITE_REPEATABLE,
            apiName = "infiniteRepeatable",
            element = call,
            animationSpec = animation?.getArgumentExpression()?.text,
            isInfinite = true
        )
    }

    private fun analyzeRepeatable(call: KtCallExpression): AnimationInvocation {
        val iterations = argument(call, "iterations", 0)
        val animation = argument(call, "animation", 1)
        return AnimationInvocation(
            kind = AnimationKind.REPEATABLE,
            apiName = "repeatable",
            element = call,
            repeatCount = parseLong(iterations),
            animationSpec = animation?.getArgumentExpression()?.text
        )
    }

    private fun analyzeAndroidAnimatorFactory(
        call: KtCallExpression,
        imports: Map<String, String>
    ): AnimationInvocation {
        val kind = androidAnimatorFactoryKind(call, imports) ?: AnimationKind.OBJECT_ANIMATOR
        val property = if (kind == AnimationKind.OBJECT_ANIMATOR) {
            call.valueArguments.getOrNull(1)?.getArgumentExpression()?.text
        } else {
            null
        }

        return AnimationInvocation(
            kind = kind,
            apiName = qualifiedName(call),
            element = call,
            easing = property?.let { "property=$it" }
        )
    }

    private fun analyzeAnimatorDuration(
        call: KtCallExpression,
        imports: Map<String, String>
    ): AnimationInvocation {
        val kind = animatorKindForContext(call, imports)
            ?: AnimationKind.OBJECT_ANIMATOR
        val duration = argument(call, "duration", 0)
        return AnimationInvocation(
            kind = kind,
            apiName = "${kind.label}.setDuration",
            element = call,
            durationMillis = parseLong(duration),
            durationExpression = duration?.getArgumentExpression()?.text
        )
    }

    private fun analyzeAnimatorRepeatCount(
        call: KtCallExpression,
        imports: Map<String, String>
    ): AnimationInvocation {
        val kind = animatorKindForContext(call, imports)
            ?: AnimationKind.OBJECT_ANIMATOR
        val repeatCount = argument(call, "count", 0)
        val expression = repeatCount?.getArgumentExpression()?.text.orEmpty()
        val isInfinite = expression.substringAfterLast('.') == "INFINITE" || expression == "-1"

        return AnimationInvocation(
            kind = kind,
            apiName = "${kind.label}.setRepeatCount",
            element = call,
            repeatCount = parseLong(repeatCount),
            isInfinite = isInfinite
        )
    }

    private fun analyzeAssignment(
        expression: KtBinaryExpression,
        imports: Map<String, String>
    ): AnimationInvocation? {
        if (expression.operationToken != KtTokens.EQ) return null

        val leftText = expression.left?.text ?: return null
        val property = leftText.substringAfterLast('.')
        if (property != "duration" && property != "repeatCount") return null
        val receiver = (expression.left as? KtDotQualifiedExpression)?.receiverExpression
        val kind = animatorKindForContext(expression, imports, receiver = receiver)
            ?: return null

        val rightText = expression.right?.text ?: return null
        val value = parseNumber(rightText)
        val isInfinite = property == "repeatCount" &&
                (rightText.substringAfterLast('.') == "INFINITE" || rightText == "-1")

        return AnimationInvocation(
            kind = kind,
            apiName = "${kind.label}.$property",
            element = expression,
            durationMillis = if (property == "duration") value?.toLong() else null,
            durationExpression = if (property == "duration") rightText else null,
            repeatCount = if (property == "repeatCount") value?.toLong() else null,
            isInfinite = isInfinite
        )
    }

    private fun animatorKindForContext(
        element: PsiElement,
        imports: Map<String, String>,
        receiver: KtExpression? = receiverExpression(element)
    ): AnimationKind? {
        animatorKindForExpression(receiver, imports)?.let { return it }

        var current: PsiElement? = element.parent
        while (current != null && current !is KtFile) {
            val qualifiedExpression = current as? KtDotQualifiedExpression
            val selector = qualifiedExpression?.selectorExpression as? KtCallExpression
            if (selector?.calleeExpression?.text == "apply") {
                animatorKindForExpression(
                    qualifiedExpression.receiverExpression,
                    imports
                )?.let { return it }
            }
            current = current.parent
        }

        return null
    }

    private fun animatorKindForExpression(
        expression: KtExpression?,
        imports: Map<String, String>,
        visitedProperties: Set<KtProperty> = emptySet()
    ): AnimationKind? {
        expression ?: return null

        val resolvedProperty = resolveReference(expression) as? KtProperty
        if (resolvedProperty != null && resolvedProperty !in visitedProperties) {
            animatorKindForExpression(
                resolvedProperty.initializer,
                imports,
                visitedProperties + resolvedProperty
            )?.let { return it }
        }

        val directCall = expression as? KtCallExpression
        if (directCall != null) {
            androidAnimatorFactoryKind(directCall, imports)?.let { return it }
            if (isViewPropertyAnimatorFactory(directCall, imports)) {
                return AnimationKind.VIEW_PROPERTY_ANIMATOR
            }
        }

        return PsiTreeUtil.findChildrenOfType(expression, KtCallExpression::class.java)
            .asSequence()
            .mapNotNull { nestedCall ->
                androidAnimatorFactoryKind(nestedCall, imports)
                    ?: AnimationKind.VIEW_PROPERTY_ANIMATOR.takeIf {
                        isViewPropertyAnimatorFactory(nestedCall, imports)
                    }
            }
            .firstOrNull()
    }

    private fun receiverExpression(element: PsiElement): KtExpression? {
        val call = element as? KtCallExpression
        if (call != null) {
            return (call.parent as? KtDotQualifiedExpression)
                ?.takeIf { it.selectorExpression == call }
                ?.receiverExpression
        }

        val binaryExpression = element as? KtBinaryExpression
        return (binaryExpression?.left as? KtDotQualifiedExpression)?.receiverExpression
    }

    private fun importedSymbols(file: KtFile): Map<String, String> {
        return file.importDirectives.mapNotNull { directive ->
            val path = directive.importPath?.pathStr ?: return@mapNotNull null
            val symbol = directive.aliasName ?: path.substringAfterLast('.')
            symbol to path
        }.toMap()
    }

    private fun resolveComposeApi(
        call: KtCallExpression,
        imports: Map<String, String>
    ): String? {
        val name = call.calleeExpression?.text?.substringAfterLast('.') ?: return null
        val qualifiedName = qualifiedName(call)
        val qualifiedApi = qualifiedName
            .takeIf { it.startsWith("$COMPOSE_ANIMATION_PACKAGE.") }
            ?.substringAfterLast('.')

        if (qualifiedApi in composeAnimationApis ||
            qualifiedApi?.let { it.startsWith("animate") && it.endsWith("AsState") } == true) {
            return qualifiedApi
        }

        val importedPath = imports[name]
        if (imports.values.contains("$COMPOSE_ANIMATION_PACKAGE.*")) {
            return name.takeIf {
                it in composeAnimationApis || it.startsWith("animate") && it.endsWith("AsState")
            }
        }

        importedPath ?: return null
        if (importedPath == "$COMPOSE_ANIMATION_PACKAGE.*") {
            return name.takeIf {
                it in composeAnimationApis || it.startsWith("animate") && it.endsWith("AsState")
            }
        }

        if (importedPath.startsWith("$COMPOSE_ANIMATION_PACKAGE.")) {
            return importedPath.substringAfterLast('.')
                .takeIf {
                    it in composeAnimationApis || it.startsWith("animate") && it.endsWith("AsState")
                }
        }

        return null
    }

    private fun androidAnimatorFactoryKind(
        call: KtCallExpression,
        imports: Map<String, String>
    ): AnimationKind? {
        val name = call.calleeExpression?.text?.substringAfterLast('.') ?: return null
        if (!name.startsWith("of")) return null

        val receiver = qualifiedName(call).substringBeforeLast('.')
        return androidAnimatorClassKind(receiver, imports)
    }

    private fun androidAnimatorClassKind(
        receiver: String,
        imports: Map<String, String>
    ): AnimationKind? {
        return when {
            isImportedClass(receiver, "ObjectAnimator", OBJECT_ANIMATOR, imports) ->
                AnimationKind.OBJECT_ANIMATOR
            isImportedClass(receiver, "ValueAnimator", VALUE_ANIMATOR, imports) ->
                AnimationKind.VALUE_ANIMATOR
            else -> null
        }
    }

    private fun isImportedClass(
        receiver: String,
        simpleName: String,
        qualifiedName: String,
        imports: Map<String, String>,
    ): Boolean {
        if (receiver == qualifiedName) return true

        val receiverRoot = receiver.substringBefore('.')
        if (receiverRoot != simpleName) return imports[receiver] == qualifiedName

        if (imports[receiverRoot] == qualifiedName) return true
        if (imports.values.any { it == ANDROID_ANIMATION_WILDCARD }) return true
        return imports[receiver] == qualifiedName
    }

    private fun isViewPropertyAnimatorFactory(
        call: KtCallExpression,
        imports: Map<String, String>
    ): Boolean {
        if (call.calleeExpression?.text != "animate") return false

        val resolvedMethod = call.calleeExpression?.references
            ?.firstOrNull()
            ?.resolve() as? PsiMethod
        if (resolvedMethod?.containingClass?.qualifiedName == ANDROID_VIEW) {
            return true
        }

        val receiver = (call.parent as? KtDotQualifiedExpression)
            ?.takeIf { it.selectorExpression == call }
            ?.receiverExpression
            ?: return false
        return isLikelyViewExpression(receiver, imports, call.containingKtFile)
    }

    private fun isLikelyViewExpression(
        expression: KtExpression,
        imports: Map<String, String>,
        file: KtFile
    ): Boolean {
        val resolved = resolveReference(expression)
        val resolvedType = when (resolved) {
            is KtProperty -> resolved.typeReference?.text
            is KtParameter -> resolved.typeReference?.text
            is PsiVariable -> resolved.type.canonicalText
            is PsiMethod -> resolved.returnType?.canonicalText
            else -> null
        }
        if (isViewType(resolvedType, imports)) return true

        val name = expression.text.substringAfterLast('.')
        if (name.endsWith("View")) return true

        val text = expression.text
        if (text.contains("findViewById") || text.contains("requireView")) return true

        val declarationType = PsiTreeUtil.findChildrenOfType(file, KtProperty::class.java)
            .firstOrNull { it.name == name }
            ?.typeReference
            ?.text
            ?: PsiTreeUtil.findChildrenOfType(file, KtParameter::class.java)
                .firstOrNull { it.name == name }
                ?.typeReference
                ?.text

        return isViewType(declarationType, imports)
    }

    private fun resolveReference(expression: KtExpression): PsiElement? {
        return expression.references.firstOrNull()?.resolve()
            ?: expression.lastChild?.references?.firstOrNull()?.resolve()
    }

    private fun isViewType(typeText: String?, imports: Map<String, String>): Boolean {
        val normalized = typeText
            ?.replace("?", "")
            ?.substringBefore('<')
            ?.trim()
            ?: return false

        if (normalized == ANDROID_VIEW || normalized.startsWith("android.view.")) return true
        if (normalized.startsWith("android.widget.") ||
            normalized.startsWith("androidx.appcompat.widget.") ||
            normalized.startsWith("androidx.constraintlayout.widget.")
        ) {
            return true
        }

        val simpleName = normalized.substringAfterLast('.')
        val importedPath = imports[simpleName]
        if (importedPath == ANDROID_VIEW ||
            importedPath?.startsWith("android.view.") == true ||
            importedPath?.startsWith("android.widget.") == true ||
            importedPath?.startsWith("androidx.appcompat.widget.") == true ||
            importedPath?.startsWith("androidx.constraintlayout.widget.") == true
        ) {
            return true
        }

        return imports.values.any { it == ANDROID_VIEW_WILDCARD } &&
                simpleName in setOf("View", "ViewGroup", "SurfaceView", "TextureView")
    }

    private fun qualifiedName(call: KtCallExpression): String {
        val receiver = (call.parent as? KtDotQualifiedExpression)
            ?.takeIf { it.selectorExpression == call }
            ?.receiverExpression
            ?.text

        return if (receiver == null) {
            call.calleeExpression?.text.orEmpty()
        } else {
            "$receiver.${call.calleeExpression?.text.orEmpty()}"
        }
    }

    private fun argument(
        call: KtCallExpression,
        name: String,
        position: Int
    ): KtValueArgument? {
        return call.valueArguments.firstOrNull {
            it.getArgumentName()?.asName?.identifier == name
        } ?: call.valueArguments.getOrNull(position)
    }

    private fun parseLong(argument: KtValueArgument?): Long? {
        return argument?.getArgumentExpression()?.text?.let(::parseNumber)?.toLong()
    }

    private fun parseDampingRatio(argument: KtValueArgument?): Double? {
        val expression = argument?.getArgumentExpression()?.text ?: return null
        return parseNumber(expression) ?: when (expression.substringAfterLast('.')) {
            "DampingRatioNoBouncy" -> 1.0
            "DampingRatioHighBouncy" -> 0.75
            "DampingRatioMediumBouncy" -> 0.5
            "DampingRatioLowBouncy" -> 0.25
            else -> null
        }
    }

    private fun parseStiffness(argument: KtValueArgument?): Double? {
        val expression = argument?.getArgumentExpression()?.text ?: return null
        return parseNumber(expression) ?: when (expression.substringAfterLast('.')) {
            "StiffnessHigh" -> 10_000.0
            "StiffnessMedium" -> 1_500.0
            "StiffnessLow" -> 200.0
            else -> null
        }
    }

    private fun parseNumber(value: String): Double? {
        return value
            .replace("_", "")
            .removeSuffix("f")
            .removeSuffix("F")
            .removeSuffix("L")
            .removeSuffix("l")
            .toDoubleOrNull()
    }
}
