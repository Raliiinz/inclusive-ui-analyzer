package com.example.inclusiveuianalyzer.inspection.fixes

import com.example.inclusiveuianalyzer.core.rules.xml.TouchTargetSizeAnalyzer
import com.example.inclusiveuianalyzer.core.utils.xml.DimensionParser
import com.intellij.psi.xml.XmlTag

object TouchTargetSizeFixSupport {

    data class AttributeChange(
        val name: String,
        val value: String
    )

    fun apply(tag: XmlTag): Boolean {
        val changes = plan(tag)
        changes.forEach { change ->
            tag.setAttribute(change.name, change.value)
        }
        return changes.isNotEmpty()
    }

    fun plan(tag: XmlTag): List<AttributeChange> {
        val width = effectiveSize(
            tag.getAttributeValue("android:layout_width"),
            tag.getAttributeValue("android:minWidth"),
            tag
        )
        val height = effectiveSize(
            tag.getAttributeValue("android:layout_height"),
            tag.getAttributeValue("android:minHeight"),
            tag
        )

        return buildList {
            if (isTooSmall(width)) {
                add(
                    AttributeChange(
                        "android:minWidth",
                        "${TouchTargetSizeAnalyzer.MinTouchTargetDp}dp"
                    )
                )
            }
            if (isTooSmall(height)) {
                add(
                    AttributeChange(
                        "android:minHeight",
                        "${TouchTargetSizeAnalyzer.MinTouchTargetDp}dp"
                    )
                )
            }
        }
    }

    private fun effectiveSize(value: String?, minimum: String?, tag: XmlTag): Float? {
        val parsedValue = DimensionParser.parseDp(value, tag.project)
        val parsedMinimum = DimensionParser.parseDp(minimum, tag.project)

        return when {
            parsedValue == null -> parsedMinimum
            parsedMinimum == null -> parsedValue
            else -> maxOf(parsedValue, parsedMinimum)
        }
    }

    private fun isTooSmall(value: Float?): Boolean {
        return value != null && value > 0f && value < TouchTargetSizeAnalyzer.MinTouchTargetDp
    }
}
