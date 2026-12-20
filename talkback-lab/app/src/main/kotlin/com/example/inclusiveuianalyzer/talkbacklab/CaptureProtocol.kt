package com.example.inclusiveuianalyzer.talkbacklab

import android.os.SystemClock

internal data class CaptureTime(val utcMillis: Long, val uptimeMillis: Long) {
    companion object {
        fun now(): CaptureTime = fromUptime(SystemClock.uptimeMillis())

        fun fromUptime(uptimeMillis: Long): CaptureTime {
            val ageMillis = SystemClock.uptimeMillis() - uptimeMillis
            return CaptureTime(System.currentTimeMillis() - ageMillis, uptimeMillis)
        }
    }
}

internal data class NodeBounds(val left: Int, val top: Int, val right: Int, val bottom: Int)

internal data class ScreenNode(
    val path: String,
    val viewId: String?,
    val className: String?,
    val inferredRole: String,
    val text: String?,
    val contentDescription: String?,
    val stateDescription: String?,
    val textRedacted: Boolean,
    val bounds: NodeBounds,
    val accessibilityFocused: Boolean,
    val inputFocused: Boolean,
    val focusable: Boolean,
    val clickable: Boolean,
    val enabled: Boolean,
    val visibleToUser: Boolean,
    val heading: Boolean,
    val checked: Boolean?
)

internal data class ScreenSnapshot(
    val capturedAt: CaptureTime,
    val windowId: Int,
    val nodes: List<ScreenNode>,
    val truncated: Boolean
)

internal enum class FocusEventKind { FOCUSED, CLEARED, CLICKED_WHILE_FOCUSED }

internal data class FocusEvent(
    val id: Long,
    val occurredAt: CaptureTime,
    val windowId: Int,
    val screenSegment: Long,
    val kind: FocusEventKind,
    val node: ScreenNode?
)

internal enum class MatchEvidence { LABEL, ROLE, STATE }

internal data class FocusCandidate(
    val event: FocusEvent,
    val node: ScreenNode,
    val delayMs: Long,
    val evidence: MatchEvidence
)

internal data class CaptureProtocol(
    val startedAt: CaptureTime?,
    val requests: List<TtsCapture.Request>,
    val screen: ScreenSnapshot?,
    val focusEvents: List<FocusEvent>
) {
    val hasData: Boolean
        get() = requests.isNotEmpty() || screen != null || focusEvents.isNotEmpty()

    fun candidateFor(request: TtsCapture.Request): FocusCandidate? {
        if (request.source != TtsCapture.Source.TALKBACK) return null
        val screenSegment = request.screenSegment ?: return null
        val time = request.receivedAt.uptimeMillis
        // Event delivery can lag behind TTS. Compare event timestamps after the run.
        val event = focusEvents.asSequence()
            .filter { it.screenSegment == screenSegment && it.occurredAt.uptimeMillis <= time }
            .maxWithOrNull(compareBy({ it.occurredAt.uptimeMillis }, { it.id }))
            ?: return null
        val delay = time - event.occurredAt.uptimeMillis
        if (event.kind == FocusEventKind.CLEARED || delay > MAX_FOCUS_DELAY_MS) return null
        val node = event.node ?: return null
        val evidence = node.matchEvidence(request.text) ?: return null
        return FocusCandidate(event, node, delay, evidence)
    }

    private fun ScreenNode.matchEvidence(utterance: String): MatchEvidence? {
        val phrase = utterance.normalizedSpeech()
        if (phrase.isEmpty() || textRedacted) return null
        if (phrase == text?.normalizedSpeech() || phrase == contentDescription?.normalizedSpeech()) {
            return MatchEvidence.LABEL
        }
        val checkedState = checked?.let { if (it) "checked" else "not checked" }
        if (phrase == checkedState || phrase == stateDescription?.normalizedSpeech()) return MatchEvidence.STATE

        // The lab uses an English voice; only recognize roles exercised by this fixture.
        val roleMatches = when (phrase) {
            "button" -> inferredRole == "button"
            "check box", "checkbox" -> inferredRole == "checkbox"
            "heading" -> heading
            else -> false
        }
        return MatchEvidence.ROLE.takeIf { roleMatches }
    }

    private fun String.normalizedSpeech(): String = trim { it.isWhitespace() || it in ".,:;!?" }.lowercase()

    companion object {
        const val MAX_FOCUS_DELAY_MS = 3_000L
    }
}
