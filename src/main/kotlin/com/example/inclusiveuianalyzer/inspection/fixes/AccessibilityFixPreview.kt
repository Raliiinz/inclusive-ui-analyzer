package com.example.inclusiveuianalyzer.inspection.fixes

import com.example.inclusiveuianalyzer.core.model.IssueCode
import com.example.inclusiveuianalyzer.report.ReportedIssue
import com.intellij.psi.xml.XmlTag
import org.jetbrains.kotlin.psi.KtCallExpression

object AccessibilityFixPreview {

    fun render(issues: List<ReportedIssue>): String {
        val previews = issues
            .asSequence()
            .filter(AccessibilityIssueFixApplier::canApply)
            .distinctBy(::issueKey)
            .mapNotNull { issue -> preview(issue)?.let { issue to it } }
            .toList()

        if (previews.isEmpty()) {
            return "No safe automatic fixes are available for the current selection."
        }

        return buildString {
            append("Safe fixes preview\n")
            append("Preview only: no changes have been applied.\n\n")

            previews.groupBy { it.first.fileName }
                .toSortedMap()
                .forEach { (fileName, filePreviews) ->
                    append("$fileName\n")
                    filePreviews.forEach { (issue, description) ->
                        val line = issue.lineNumber?.let { "line $it: " } ?: ""
                        append("  - $line$description\n")
                    }
                    append("\n")
                }
        }.trimEnd()
    }

    private fun preview(issue: ReportedIssue): String? {
        val element = issue.pointer.element ?: return null

        return when (element) {
            is XmlTag -> previewXml(issue.code, element)
            is KtCallExpression -> previewCompose(issue.code, element)
            else -> null
        }
    }

    private fun previewXml(code: IssueCode, tag: XmlTag): String? {
        return when (code) {
            IssueCode.MISSING_CONTENT_DESCRIPTION -> {
                "add android:contentDescription=\"${XmlQuickFixSupport.generateContentDescription(tag)}\""
            }
            IssueCode.HIDDEN_FROM_ACCESSIBILITY -> {
                "set android:importantForAccessibility=\"auto\""
            }
            IssueCode.SMALL_TOUCH_TARGET -> {
                val changes = TouchTargetSizeFixSupport.plan(tag)
                changes.takeIf { it.isNotEmpty() }
                    ?.joinToString(", ") { change -> "set ${change.name}=\"${change.value}\"" }
            }
            else -> null
        }
    }

    private fun previewCompose(code: IssueCode, call: KtCallExpression): String? {
        return when (code) {
            IssueCode.MISSING_TEXT_ALTERNATIVE -> {
                "add contentDescription=\"${ComposeQuickFixSupport.generateContentDescription(call)}\""
            }
            IssueCode.SMALL_TOUCH_TARGET -> AddComposeTouchTargetQuickFix.previewToCall(call)
            else -> null
        }
    }

    private fun issueKey(issue: ReportedIssue): String {
        val element = issue.pointer.element
        val filePath = element?.containingFile?.virtualFile?.path ?: issue.fileName
        val offset = element?.textOffset ?: -1
        return "${issue.code}|$filePath|$offset"
    }
}
