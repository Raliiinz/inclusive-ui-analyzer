package com.example.inclusiveuianalyzer.inspection.fixes

import com.example.inclusiveuianalyzer.core.model.IssueCode
import com.example.inclusiveuianalyzer.core.rules.compose.TextAlternativeAnalyzer
import com.example.inclusiveuianalyzer.core.rules.xml.ContentDescriptionAnalyzer
import com.example.inclusiveuianalyzer.core.rules.xml.ImportantForAccessibilityAnalyzer
import com.example.inclusiveuianalyzer.core.rules.xml.TouchTargetSizeAnalyzer
import com.example.inclusiveuianalyzer.report.ReportedIssue
import com.intellij.openapi.command.WriteCommandAction
import com.intellij.openapi.project.Project
import org.jetbrains.kotlin.psi.KtCallExpression
import com.intellij.psi.xml.XmlTag

object AccessibilityIssueFixApplier {

    fun canApply(issue: ReportedIssue): Boolean {
        val element = issue.pointer.element
        return when {
            element is XmlTag -> when (issue.code) {
                IssueCode.MISSING_CONTENT_DESCRIPTION -> ContentDescriptionAnalyzer.shouldReport(element)
                IssueCode.HIDDEN_FROM_ACCESSIBILITY -> ImportantForAccessibilityAnalyzer.analyze(
                    element.getAttributeValue("android:importantForAccessibility")
                ) != null
                IssueCode.SMALL_TOUCH_TARGET -> TouchTargetSizeAnalyzer.shouldReport(element)
                else -> false
            }
            element is KtCallExpression -> when (issue.code) {
                IssueCode.MISSING_TEXT_ALTERNATIVE -> TextAlternativeAnalyzer.analyze(element) != null &&
                        AddComposeContentDescriptionQuickFix.canApplyToCall(element)
                IssueCode.SMALL_TOUCH_TARGET -> AddComposeTouchTargetQuickFix.canApplyToCall(element)
                else -> false
            }
            else -> false
        }
    }

    fun apply(project: Project, issue: ReportedIssue): Boolean {
        return applyAll(project, listOf(issue), "Apply Accessibility Fix") > 0
    }

    fun applyAll(project: Project, issues: List<ReportedIssue>, commandName: String): Int {
        val applicableIssues = issues
            .asSequence()
            .filter(::canApply)
            .distinctBy(::issueKey)
            .toList()

        if (applicableIssues.isEmpty()) {
            return 0
        }

        var appliedCount = 0
        WriteCommandAction.runWriteCommandAction(project, commandName, null, Runnable {
            applicableIssues.forEach { issue ->
                when (val element = issue.pointer.element) {
                    is XmlTag -> {
                        if (applyToTag(project, issue.code, element)) {
                            appliedCount++
                        }
                    }
                    is KtCallExpression -> {
                        if (applyToComposeCall(project, issue.code, element)) {
                            appliedCount++
                        }
                    }
                }
            }
        })

        return appliedCount
    }

    private fun applyToTag(project: Project, code: IssueCode, tag: XmlTag): Boolean {
        return when (code) {
            IssueCode.MISSING_CONTENT_DESCRIPTION -> {
                tag.setAttribute(
                    "android:contentDescription",
                    XmlQuickFixSupport.generateContentDescription(tag)
                )
                XmlQuickFixSupport.formatTagAttributes(project, tag)
                true
            }
            IssueCode.HIDDEN_FROM_ACCESSIBILITY -> {
                tag.setAttribute("android:importantForAccessibility", "auto")
                XmlQuickFixSupport.formatTagAttributes(project, tag)
                true
            }
            IssueCode.SMALL_TOUCH_TARGET -> {
                if (TouchTargetSizeFixSupport.apply(tag)) {
                    XmlQuickFixSupport.formatTagAttributes(project, tag)
                    true
                } else {
                    false
                }
            }
            else -> false
        }
    }

    private fun applyToComposeCall(project: Project, code: IssueCode, call: KtCallExpression): Boolean {
        return when (code) {
            IssueCode.MISSING_TEXT_ALTERNATIVE -> AddComposeContentDescriptionQuickFix.applyToCall(project, call)
            IssueCode.SMALL_TOUCH_TARGET -> AddComposeTouchTargetQuickFix.applyToCall(project, call)
            else -> false
        }
    }

    private fun issueKey(issue: ReportedIssue): String {
        val element = issue.pointer.element
        val filePath = element?.containingFile?.virtualFile?.path ?: issue.fileName
        val offset = element?.textOffset ?: -1
        return "${issue.code}|$filePath|$offset"
    }
}
