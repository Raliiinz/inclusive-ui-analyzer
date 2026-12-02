package com.example.inclusiveuianalyzer.inspection.fixes

import com.intellij.openapi.project.Project
import com.intellij.psi.PsiDocumentManager
import org.jetbrains.kotlin.psi.KtCallExpression

object ComposeQuickFixSupport {

    fun generateContentDescription(call: KtCallExpression): String {
        val candidate = call.valueArguments
            .asSequence()
            .mapNotNull { argument ->
                argument.getArgumentExpression()?.text?.let(::extractSemanticToken)
            }
            .firstOrNull { token -> token.isNotBlank() }

        val fallback = call.calleeExpression?.text ?: "Item"
        return normalizeWords(candidate ?: fallback)
    }

    fun formatArgumentList(project: Project, call: KtCallExpression) {
        val argumentList = call.valueArgumentList ?: return
        val arguments = call.valueArguments
        if (arguments.isEmpty()) return

        val documentManager = PsiDocumentManager.getInstance(project)
        val document = documentManager.getDocument(call.containingFile) ?: return
        val callLine = document.getLineNumber(call.textRange.startOffset)
        val firstArgument = arguments.first()
        val firstArgumentLine = document.getLineNumber(firstArgument.textRange.startOffset)
        val baseIndent = lineIndent(document.charsSequence, call.textRange.startOffset)
        val argumentIndent = if (firstArgumentLine > callLine) {
            lineIndent(document.charsSequence, firstArgument.textRange.startOffset)
        } else {
            "$baseIndent    "
        }
        val formattedArguments = arguments.joinToString(",\n$argumentIndent") {
            it.text.trim()
        }
        val replacement = "(\n$argumentIndent$formattedArguments\n$baseIndent)"

        document.replaceString(
            argumentList.textRange.startOffset,
            argumentList.textRange.endOffset,
            replacement
        )
        documentManager.commitDocument(document)
    }

    private fun extractSemanticToken(expressionText: String): String? {
        val expression = expressionText.trim()
        if ((expression.startsWith("\"") && expression.endsWith("\"")) ||
            (expression.startsWith("'") && expression.endsWith("'"))
        ) {
            return null
        }

        val resourceExpression = expression
            .substringAfterLast('(')
            .substringBeforeLast(')')
            .trim()
        if (resourceExpression.startsWith("\"") || resourceExpression.startsWith("'")) {
            return null
        }

        val token = resourceExpression
            .substringAfterLast('.')
            .substringAfterLast('/')
            .trim()
            .trim('"', '\'', ')', '}', ']', ',', ';')
            .removePrefix("ic_")
            .removePrefix("img_")
            .removePrefix("baseline_")
            .removePrefix("outline_")
            .removePrefix("outlined_")
            .removePrefix("round_")
            .removePrefix("rounded_")
            .removePrefix("filled_")
            .removePrefix("twotone_")
            .replace(Regex("\\d+$"), "")

        return token.takeIf { it.isNotBlank() }
    }

    private fun normalizeWords(value: String): String {
        return value
            .replace(Regex("([a-z0-9])([A-Z])"), "$1 $2")
            .replace('_', ' ')
            .replace('-', ' ')
            .replace(Regex("\\s+"), " ")
            .trim()
            .split(' ')
            .filter { it.isNotBlank() }
            .joinToString(" ") { part ->
                part.lowercase().replaceFirstChar { char -> char.uppercase() }
            }
            .ifBlank { "Item" }
    }

    private fun lineIndent(text: CharSequence, offset: Int): String {
        var lineStart = offset
        while (lineStart > 0 && text[lineStart - 1] != '\n') {
            lineStart--
        }

        val indent = StringBuilder()
        var cursor = lineStart
        while (cursor < text.length && (text[cursor] == ' ' || text[cursor] == '\t')) {
            indent.append(text[cursor])
            cursor++
        }
        return indent.toString()
    }
}
