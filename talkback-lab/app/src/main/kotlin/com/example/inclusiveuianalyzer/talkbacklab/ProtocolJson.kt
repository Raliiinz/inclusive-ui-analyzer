package com.example.inclusiveuianalyzer.talkbacklab

import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant

internal object ProtocolJson {
    fun encode(protocol: CaptureProtocol, packageName: String): String = JSONObject()
        .put("schemaVersion", 1)
        .put("packageName", packageName)
        .put("exportedAt", CaptureTime.now().json())
        .put("captureStartedAt", nullable(protocol.startedAt?.json()))
        .put("focusMatchWindowMs", CaptureProtocol.MAX_FOCUS_DELAY_MS)
        .put("screen", nullable(protocol.screen?.json()))
        .put("focusEvents", JSONArray(protocol.focusEvents.map { it.json() }))
        .put("ttsRequests", JSONArray(protocol.requests.map { it.json(protocol.candidateFor(it)) }))
        .toString(2)

    private fun TtsCapture.Request.json(candidate: FocusCandidate?) = JSONObject()
        .put("id", id)
        .put("source", source.name.lowercase())
        .put("text", text)
        .put("receivedAt", receivedAt.json())
        .put("completedAt", nullable(completedAt?.json()))
        .put("screenSegment", nullable(screenSegment))
        .put("status", status.name.lowercase())
        .put("pcmBytes", pcmBytes)
        .put("errorCode", nullable(errorCode))
        .put("focusCandidate", nullable(candidate?.json()))

    private fun ScreenSnapshot.json() = JSONObject()
        .put("capturedAt", capturedAt.json())
        .put("windowId", windowId)
        .put("truncated", truncated)
        .put("nodes", JSONArray(nodes.map { it.json() }))

    private fun FocusEvent.json() = JSONObject()
        .put("id", id)
        .put("occurredAt", occurredAt.json())
        .put("screenSegment", screenSegment)
        .put("windowId", windowId)
        .put("kind", kind.name.lowercase())
        .put("node", nullable(node?.json()))

    private fun FocusCandidate.json() = JSONObject()
        .put("method", "recent_accessibility_focus")
        .put("evidence", evidence.name.lowercase())
        .put("focusEventId", event.id)
        .put("delayMs", delayMs)
        .put("viewId", nullable(node.viewId))
        .put("nodePath", node.path)
        .put("inferredRole", node.inferredRole)

    private fun ScreenNode.json() = JSONObject()
        .put("path", path)
        .put("viewId", nullable(viewId))
        .put("className", nullable(className))
        .put("inferredRole", inferredRole)
        .put("text", nullable(text))
        .put("contentDescription", nullable(contentDescription))
        .put("stateDescription", nullable(stateDescription))
        .put("textRedacted", textRedacted)
        .put("boundsInScreen", bounds.json())
        .put("accessibilityFocused", accessibilityFocused)
        .put("inputFocused", inputFocused)
        .put("focusable", focusable)
        .put("clickable", clickable)
        .put("enabled", enabled)
        .put("visibleToUser", visibleToUser)
        .put("heading", heading)
        .put("checked", nullable(checked))

    private fun NodeBounds.json() = JSONObject()
        .put("left", left)
        .put("top", top)
        .put("right", right)
        .put("bottom", bottom)

    private fun CaptureTime.json() = JSONObject()
        .put("utc", Instant.ofEpochMilli(utcMillis).toString())
        .put("uptimeMs", uptimeMillis)

    private fun nullable(value: Any?): Any = value ?: JSONObject.NULL
}
