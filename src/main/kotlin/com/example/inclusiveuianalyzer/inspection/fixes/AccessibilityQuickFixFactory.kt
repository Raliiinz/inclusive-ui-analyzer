package com.example.inclusiveuianalyzer.inspection.fixes

import com.example.inclusiveuianalyzer.core.model.Issue
import com.example.inclusiveuianalyzer.core.model.IssueCode
import com.intellij.codeInspection.LocalQuickFix
import com.intellij.psi.xml.XmlTag
import org.jetbrains.kotlin.psi.KtCallExpression

object AccessibilityQuickFixFactory {

    fun create(issue: Issue): Array<LocalQuickFix> {
        return when (issue.code) {
            IssueCode.MISSING_CONTENT_DESCRIPTION -> {
                if (issue.element is XmlTag) arrayOf(AddContentDescriptionQuickFix()) else emptyArray()
            }
            IssueCode.HIDDEN_FROM_ACCESSIBILITY -> {
                if (issue.element is XmlTag) arrayOf(RestoreImportantForAccessibilityQuickFix()) else emptyArray()
            }
            IssueCode.SMALL_TOUCH_TARGET -> {
                if (issue.element is XmlTag) {
                    arrayOf(AddMinimumTouchTargetQuickFix())
                } else if (issue.element is KtCallExpression) {
                    arrayOf(AddComposeTouchTargetQuickFix())
                } else {
                    emptyArray()
                }
            }
            IssueCode.MISSING_TEXT_ALTERNATIVE -> {
                if (issue.element is KtCallExpression) {
                    arrayOf(AddComposeContentDescriptionQuickFix())
                } else {
                    emptyArray()
                }
            }
            else -> emptyArray()
        }
    }
}
