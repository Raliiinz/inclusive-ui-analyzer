package com.example.inclusiveuianalyzer.talkbacklab

import android.os.SystemClock

internal const val CONTROL_PHRASE = "TalkBack Lab synthesis control."
internal const val LAB_VOICE_NAME = "talkback-lab-en-us"
internal const val TALKBACK_PACKAGE = "com.google.android.marvin.talkback"

internal object TtsCapture {
    enum class Source { CONTROL, TALKBACK }
    enum class Status { RECEIVED, SYNTHESIZED, STOPPED, FAILED }

    data class Request(
        val id: Long,
        val source: Source,
        val text: String,
        val receivedAt: CaptureTime,
        val screenSegment: Long?,
        val completedAt: CaptureTime? = null,
        val status: Status = Status.RECEIVED,
        val pcmBytes: Int = 0,
        val errorCode: Int? = null
    )

    private const val CAPTURE_MILLIS = 90_000L
    private const val MAX_REQUESTS = 40
    private const val MAX_FOCUS_EVENTS = 120
    private val requests = ArrayDeque<Request>()
    private val focusEvents = ArrayDeque<FocusEvent>()
    private var nextId = 0L
    private var nextFocusEventId = 0L
    private var startedAt: CaptureTime? = null
    private var captureUntil = 0L
    private var screenSegment = 0L
    private var sampleFocusedSince: Long? = null
    private var screen: ScreenSnapshot? = null

    @Synchronized
    fun armTalkBack() {
        requests.removeAll { it.source == Source.TALKBACK }
        focusEvents.clear()
        screen = null
        startedAt = CaptureTime.now()
        captureUntil = SystemClock.elapsedRealtime() + CAPTURE_MILLIS
    }

    @Synchronized
    fun setSampleFocus(hasFocus: Boolean) {
        if (hasFocus && sampleFocusedSince == null) {
            sampleFocusedSince = SystemClock.uptimeMillis()
            screenSegment++
        } else if (!hasFocus) {
            sampleFocusedSince = null
        }
    }

    @Synchronized
    fun stopTalkBack() {
        captureUntil = 0L
        sampleFocusedSince = null
    }

    @Synchronized
    fun isAcceptingTalkBack(): Boolean =
        sampleFocusedSince != null && SystemClock.elapsedRealtime() < captureUntil

    @Synchronized
    fun acceptsScreenEvent(eventUptimeMillis: Long): Boolean {
        val focusStart = sampleFocusedSince ?: return false
        val runStart = startedAt ?: return false
        return isAcceptingTalkBack() && eventUptimeMillis >= maxOf(focusStart, runStart.uptimeMillis)
    }

    @Synchronized
    fun hasScreen(): Boolean = screen != null

    @Synchronized
    fun recordScreen(
        snapshot: ScreenSnapshot,
        occurredAt: CaptureTime,
        kind: FocusEventKind?,
        node: ScreenNode?
    ) {
        if (!acceptsScreenEvent(occurredAt.uptimeMillis)) return
        screen = snapshot
        if (kind != null) {
            if (focusEvents.size == MAX_FOCUS_EVENTS) focusEvents.removeFirst()
            focusEvents.addLast(FocusEvent(++nextFocusEventId, occurredAt, snapshot.windowId, screenSegment, kind, node))
        }
    }

    @Synchronized
    fun accept(source: Source, text: CharSequence): Long? {
        if (source == Source.TALKBACK && !isAcceptingTalkBack()) return null
        if (requests.size == MAX_REQUESTS) requests.removeFirst()
        val id = ++nextId
        requests.addLast(
            Request(id, source, text.toString(), CaptureTime.now(), screenSegment.takeIf { source == Source.TALKBACK })
        )
        return id
    }

    @Synchronized
    fun finish(id: Long?, status: Status, pcmBytes: Int = 0, errorCode: Int? = null) {
        val index = requests.indexOfFirst { it.id == id }
        if (index >= 0) {
            requests[index] = requests[index].copy(
                completedAt = CaptureTime.now(),
                status = status,
                pcmBytes = pcmBytes,
                errorCode = errorCode
            )
        }
    }

    @Synchronized
    fun protocol(): CaptureProtocol = CaptureProtocol(startedAt, requests.toList(), screen, focusEvents.toList())

    @Synchronized
    fun clear() {
        stopTalkBack()
        requests.clear()
        focusEvents.clear()
        startedAt = null
        screen = null
    }
}
