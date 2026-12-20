package com.example.inclusiveuianalyzer.talkbacklab

import android.accessibilityservice.AccessibilityService
import android.graphics.Rect
import android.os.Build
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

class LabAccessibilityService : AccessibilityService() {
    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        if (event.packageName?.toString() != packageName || !TtsCapture.acceptsScreenEvent(event.eventTime)) return

        val type = event.eventType
        if (type == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED && TtsCapture.hasScreen()) return

        val source = when (type) {
            AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUSED,
            AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUS_CLEARED,
            AccessibilityEvent.TYPE_VIEW_CLICKED -> event.source
            else -> null
        }
        val observed = try {
            readSampleScreen(event.windowId, source)
        } finally {
            source?.release()
        } ?: return

        val kind = when (type) {
            AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUSED -> FocusEventKind.FOCUSED
            AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUS_CLEARED -> FocusEventKind.CLEARED
            AccessibilityEvent.TYPE_VIEW_CLICKED ->
                FocusEventKind.CLICKED_WHILE_FOCUSED.takeIf { observed.eventNode?.accessibilityFocused == true }
            else -> null
        }
        TtsCapture.recordScreen(observed.screen, CaptureTime.fromUptime(event.eventTime), kind, observed.eventNode)
    }

    override fun onInterrupt() = Unit

    private fun readSampleScreen(windowId: Int, source: AccessibilityNodeInfo?): Observation? {
        val root = rootInActiveWindow ?: return null
        try {
            if (root.windowId != windowId || root.packageName?.toString() != packageName) return null
            val samples = root.findAccessibilityNodeInfosByViewId("$packageName:id/lab_screen")
            return try {
                val sample = samples.singleOrNull() ?: return null
                readTree(sample, source)
            } finally {
                samples.forEach { it.release() }
            }
        } finally {
            root.release()
        }
    }

    private fun readTree(root: AccessibilityNodeInfo, source: AccessibilityNodeInfo?): Observation {
        val nodes = mutableListOf<ScreenNode>()
        var eventNode: ScreenNode? = null
        var truncated = false

        fun visit(node: AccessibilityNodeInfo, path: String, depth: Int) {
            if (node.packageName?.toString() != packageName) return
            val fields = node.snapshot(path)
            nodes.add(fields)
            if (node == source) eventNode = fields

            for (index in 0 until node.childCount) {
                if (nodes.size >= MAX_NODES || depth >= MAX_DEPTH) {
                    truncated = true
                    break
                }
                val child = node.getChild(index) ?: continue
                try {
                    visit(child, "$path/$index", depth + 1)
                } finally {
                    child.release()
                }
            }
        }

        visit(root, "0", 0)
        return Observation(ScreenSnapshot(CaptureTime.now(), root.windowId, nodes, truncated), eventNode)
    }

    private fun AccessibilityNodeInfo.snapshot(path: String): ScreenNode {
        val bounds = Rect().also { getBoundsInScreen(it) }
        val redact = isEditable || isPassword ||
            (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE && isAccessibilityDataSensitive)
        return ScreenNode(
            path = path,
            viewId = viewIdResourceName,
            className = className?.toString(),
            inferredRole = inferRole(),
            text = if (redact) null else text?.toString(),
            contentDescription = if (redact) null else contentDescription?.toString(),
            stateDescription = if (redact) null else stateDescription?.toString(),
            textRedacted = redact,
            bounds = NodeBounds(bounds.left, bounds.top, bounds.right, bounds.bottom),
            accessibilityFocused = isAccessibilityFocused,
            inputFocused = isFocused,
            focusable = isFocusable,
            clickable = isClickable,
            enabled = isEnabled,
            visibleToUser = isVisibleToUser,
            heading = isHeading,
            checked = isChecked.takeIf { isCheckable }
        )
    }

    private fun AccessibilityNodeInfo.inferRole(): String = when (className?.toString()?.substringAfterLast('.')) {
        "Button", "ImageButton" -> "button"
        "CheckBox" -> "checkbox"
        "RadioButton" -> "radio_button"
        "Switch", "ToggleButton" -> "switch"
        "EditText" -> "text_field"
        "TextView" -> "text"
        "ImageView" -> "image"
        "ScrollView", "HorizontalScrollView" -> "scrollable"
        "LinearLayout", "FrameLayout" -> "container"
        else -> "unknown"
    }

    @Suppress("DEPRECATION")
    private fun AccessibilityNodeInfo.release() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) recycle()
    }

    private data class Observation(val screen: ScreenSnapshot, val eventNode: ScreenNode?)

    private companion object {
        const val MAX_NODES = 80
        const val MAX_DEPTH = 16
    }
}
