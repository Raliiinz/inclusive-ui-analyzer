package com.example.inclusiveuianalyzer.core.rules.audio

import com.intellij.psi.PsiMethod
import com.intellij.psi.PsiVariable
import com.intellij.psi.util.PsiTreeUtil
import org.jetbrains.kotlin.psi.KtCallExpression
import org.jetbrains.kotlin.psi.KtDotQualifiedExpression
import org.jetbrains.kotlin.psi.KtParameter
import org.jetbrains.kotlin.psi.KtProperty
import org.jetbrains.kotlin.psi.KtNamedFunction

object AudioUsageAnalyzer {

    fun analyze(
        function: KtNamedFunction,
        functionMap: Map<String, KtNamedFunction>,
        visited: MutableSet<KtNamedFunction> = mutableSetOf()
    ): AudioAnalysisState {

        val state = AudioAnalysisState()
        if (!visited.add(function)) return state

        // 1. CALL expressions
        val calls = PsiTreeUtil.findChildrenOfType(function, KtCallExpression::class.java)

        for (call in calls) {

            val qualifiedText = (call.parent as? KtDotQualifiedExpression)
                ?.takeIf { it.selectorExpression == call }
                ?.text
            val audioApi = AudioApiDetector.detect(call.text)
                ?: qualifiedText?.let(AudioApiDetector::detect)
                ?: detectReceiverAudioApi(call)
            audioApi?.let {
                state.audioCalls.add(it)
            }
            if (AudioApiDetector.isOutputOperation(call)) {
                state.hasOutputOperation = true
            }

            if (FeedbackAnalyzer.isHaptic(call)) state.hasHaptic = true
            if (FeedbackAnalyzer.isVisual(call)) state.hasVisual = true

            val calledFunction = call.calleeExpression?.text
                ?.substringAfterLast('.')
                ?.let(functionMap::get)
            if (calledFunction != null) {
                state.merge(analyze(calledFunction, functionMap, visited))
            }
        }

        return state
    }

    private fun detectReceiverAudioApi(call: KtCallExpression): String? {
        val receiver = (call.parent as? KtDotQualifiedExpression)
            ?.takeIf { it.selectorExpression == call }
            ?.receiverExpression
            ?: return null

        val resolved = receiver.references.firstOrNull()?.resolve()
            ?: receiver.lastChild?.references?.firstOrNull()?.resolve()
        val typeText = when (resolved) {
            is KtParameter -> resolved.typeReference?.text
            is KtProperty -> resolved.typeReference?.text
            is PsiVariable -> resolved.type.canonicalText
            is PsiMethod -> resolved.returnType?.canonicalText
            else -> null
        }

        return AudioApiDetector.detect(typeText)
    }
}
