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
        val status: Status = Status.RECEIVED,
        val pcmBytes: Int = 0,
        val errorCode: Int? = null
    )

    private const val CAPTURE_MILLIS = 90_000L
    private const val MAX_REQUESTS = 40
    private val requests = ArrayDeque<Request>()
    private var nextId = 0L
    private var captureUntil = 0L
    private var sampleHasFocus = false

    @Synchronized
    fun armTalkBack() {
        requests.removeAll { it.source == Source.TALKBACK }
        captureUntil = SystemClock.elapsedRealtime() + CAPTURE_MILLIS
    }

    @Synchronized
    fun setSampleFocus(hasFocus: Boolean) {
        sampleHasFocus = hasFocus
    }

    @Synchronized
    fun stopTalkBack() {
        captureUntil = 0L
        sampleHasFocus = false
    }

    @Synchronized
    fun isAcceptingTalkBack(): Boolean =
        sampleHasFocus && SystemClock.elapsedRealtime() < captureUntil

    @Synchronized
    fun accept(source: Source, text: CharSequence): Long? {
        if (source == Source.TALKBACK && !isAcceptingTalkBack()) return null
        if (requests.size == MAX_REQUESTS) requests.removeFirst()
        val id = ++nextId
        requests.addLast(Request(id, source, text.toString()))
        return id
    }

    @Synchronized
    fun finish(id: Long?, status: Status, pcmBytes: Int = 0, errorCode: Int? = null) {
        val index = requests.indexOfFirst { it.id == id }
        if (index >= 0) {
            requests[index] = requests[index].copy(
                status = status,
                pcmBytes = pcmBytes,
                errorCode = errorCode
            )
        }
    }

    @Synchronized
    fun snapshot(): List<Request> = requests.toList()

    @Synchronized
    fun clear() {
        stopTalkBack()
        requests.clear()
    }
}
