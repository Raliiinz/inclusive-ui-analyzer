package com.example.inclusiveuianalyzer.core.rules.audio

import com.example.inclusiveuianalyzer.core.context.AnalysisContext
import com.example.inclusiveuianalyzer.core.model.Issue
import com.example.inclusiveuianalyzer.core.model.IssueCode
import com.example.inclusiveuianalyzer.core.model.Profile
import com.example.inclusiveuianalyzer.core.rules.AnalysisTarget
import com.example.inclusiveuianalyzer.core.rules.BaseRule
import com.intellij.psi.util.PsiTreeUtil
import org.jetbrains.kotlin.psi.KtFile
import org.jetbrains.kotlin.psi.KtCallExpression
import org.jetbrains.kotlin.psi.KtNamedFunction

class AudioUsageRule : BaseRule(
    profile = Profile.HEARING,
    target = AnalysisTarget.KOTLIN_CLASS
) {

    override fun check(context: AnalysisContext): List<Issue> {
        val file = context.file as? KtFile ?: return emptyList()
        val issues = mutableListOf<Issue>()
        val functions = PsiTreeUtil.findChildrenOfType(file, KtNamedFunction::class.java).toList()
        val functionMap = buildFunctionMap(functions)

        val problematicFunctions = functions.filter { function ->
            val state = AudioUsageAnalyzer.analyze(function, functionMap)
            state.hasAudio() && !state.hasAlternative()
        }
        val problematicNames = problematicFunctions.mapNotNull { it.name }.toSet()
        val nestedProblematicNames = problematicFunctions
            .asSequence()
            .flatMap { function ->
                PsiTreeUtil.findChildrenOfType(function, KtCallExpression::class.java)
                    .asSequence()
                    .mapNotNull { call ->
                        call.calleeExpression?.text?.substringAfterLast('.')
                    }
            }
            .filter { it in problematicNames }
            .toSet()

        for (function in problematicFunctions) {
            if (function.name in nestedProblematicNames) continue
            val state = AudioUsageAnalyzer.analyze(function, functionMap)
            issues.add(buildIssue(IssueCode.AUDIO_WITHOUT_ALTERNATIVE, buildMessage(function, state), function))
        }

        return issues
    }

    private fun buildFunctionMap(functions: List<KtNamedFunction>): Map<String, KtNamedFunction> {
        return functions
            .mapNotNull { function -> function.name?.let { it to function } }
            .toMap()
    }

    private fun buildMessage(function: KtNamedFunction, state: AudioAnalysisState): String {
        val usedApis = state.audioCalls.joinToString()
        return "Audio output used without alternative feedback.\n" +
                "APIs: $usedApis\n" +
                "Function: ${function.name}"
    }

}
