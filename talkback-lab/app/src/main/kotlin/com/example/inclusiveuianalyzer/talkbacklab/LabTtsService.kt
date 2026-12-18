package com.example.inclusiveuianalyzer.talkbacklab

import android.media.AudioFormat
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.os.Process
import android.speech.tts.SynthesisCallback
import android.speech.tts.SynthesisRequest
import android.speech.tts.TextToSpeech
import android.speech.tts.TextToSpeechService
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.Locale
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

class LabTtsService : TextToSpeechService() {
    private val backendReady = CompletableFuture<Boolean>()
    private val active = AtomicReference<Work?>()
    private lateinit var backend: TextToSpeech

    override fun onCreate() {
        super.onCreate()
        backend = TextToSpeech(applicationContext, { status ->
            backendReady.complete(status == TextToSpeech.SUCCESS)
        }, GOOGLE_TTS_PACKAGE)
        backend.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String) = Unit

            override fun onBeginSynthesis(utteranceId: String, sampleRate: Int, encoding: Int, channels: Int) {
                workFor(utteranceId)?.setFormat(PcmFormat(sampleRate, encoding, channels))
            }

            override fun onAudioAvailable(utteranceId: String, audio: ByteArray) {
                workFor(utteranceId)?.append(audio)
            }

            override fun onDone(utteranceId: String) {
                workFor(utteranceId)?.finished?.complete(TextToSpeech.SUCCESS)
            }

            @Deprecated("Required by UtteranceProgressListener")
            override fun onError(utteranceId: String) {
                workFor(utteranceId)?.finished?.complete(TextToSpeech.ERROR_SYNTHESIS)
            }

            override fun onError(utteranceId: String, errorCode: Int) {
                workFor(utteranceId)?.finished?.complete(errorCode)
            }

            override fun onStop(utteranceId: String, interrupted: Boolean) {
                workFor(utteranceId)?.finished?.complete(TextToSpeech.STOPPED)
            }
        })
    }

    override fun onGetLanguage(): Array<String> = arrayOf("eng", "USA", "")

    override fun onIsLanguageAvailable(lang: String, country: String?, variant: String?): Int = when {
        lang != "eng" && lang != "en" -> TextToSpeech.LANG_NOT_SUPPORTED
        country == "USA" || country == "US" -> TextToSpeech.LANG_COUNTRY_AVAILABLE
        else -> TextToSpeech.LANG_AVAILABLE
    }

    override fun onLoadLanguage(lang: String, country: String?, variant: String?): Int =
        onIsLanguageAvailable(lang, country, variant)

    override fun onGetVoices(): List<Voice> = listOf(
        Voice(LAB_VOICE_NAME, Locale.US, Voice.QUALITY_NORMAL, Voice.LATENCY_NORMAL, false, emptySet())
    )

    override fun onIsValidVoiceName(voiceName: String): Int =
        if (voiceName == LAB_VOICE_NAME) TextToSpeech.SUCCESS else TextToSpeech.ERROR

    override fun onLoadVoice(voiceName: String): Int = onIsValidVoiceName(voiceName)

    override fun onGetDefaultVoiceNameFor(lang: String, country: String?, variant: String?): String? =
        LAB_VOICE_NAME.takeIf { onIsLanguageAvailable(lang, country, variant) >= 0 }

    override fun onStop() {
        val work = active.get() ?: return
        work.cancel()
        backend.stop()
    }

    override fun onDestroy() {
        super.onDestroy()
        backend.shutdown()
    }

    override fun onSynthesizeText(request: SynthesisRequest, callback: SynthesisCallback) {
        val work = Work(UUID.randomUUID().toString())
        active.set(work)
        var recordId: Long? = null
        var result = Result(TextToSpeech.ERROR_SYNTHESIS)
        try {
            val text = request.charSequenceText
            recordId = recordRequest(request.callerUid, text)
            result = synthesize(request, text, callback, work)
        } catch (_: InterruptedException) {
            work.cancel()
            backend.stop()
            Thread.currentThread().interrupt()
        } catch (_: Exception) {
            backend.stop()
        } finally {
            val code = if (work.stopped) TextToSpeech.STOPPED else result.code
            active.compareAndSet(work, null)
            when (code) {
                TextToSpeech.STOPPED -> TtsCapture.finish(recordId, TtsCapture.Status.STOPPED)
                TextToSpeech.SUCCESS -> Unit
                else -> {
                    // Report the failure before the client can stop or disconnect in response.
                    TtsCapture.finish(recordId, TtsCapture.Status.FAILED, errorCode = code)
                    callback.error(code)
                }
            }
            val done = callback.done()
            if (code == TextToSpeech.SUCCESS) {
                when (done) {
                    TextToSpeech.SUCCESS -> TtsCapture.finish(recordId, TtsCapture.Status.SYNTHESIZED, result.pcmBytes)
                    TextToSpeech.STOPPED -> TtsCapture.finish(recordId, TtsCapture.Status.STOPPED)
                    else -> TtsCapture.finish(recordId, TtsCapture.Status.FAILED, errorCode = TextToSpeech.ERROR_OUTPUT)
                }
            }
        }
    }

    private fun recordRequest(callerUid: Int, text: CharSequence): Long? = when {
        callerUid == Process.myUid() && text.contentEquals(CONTROL_PHRASE) ->
            TtsCapture.accept(TtsCapture.Source.CONTROL, text)
        !text.isBlank() && TtsCapture.isAcceptingTalkBack() &&
            packageManager.getPackagesForUid(callerUid)?.contains(TALKBACK_PACKAGE) == true ->
            TtsCapture.accept(TtsCapture.Source.TALKBACK, text)
        else -> null
    }

    private fun synthesize(
        request: SynthesisRequest,
        text: CharSequence,
        callback: SynthesisCallback,
        work: Work
    ): Result {
        if (text.length > TextToSpeech.getMaxSpeechInputLength() ||
            onIsLanguageAvailable(request.language, request.country, request.variant) < 0
        ) return Result(TextToSpeech.ERROR_INVALID_REQUEST)

        if (work.stopped) return Result(TextToSpeech.STOPPED)
        if (text.isBlank()) return deliver(SILENCE, callback, work)

        val ready = CompletableFuture.anyOf(backendReady, work.finished).get(5, TimeUnit.SECONDS) == true
        if (work.stopped) return Result(TextToSpeech.STOPPED)
        if (!ready) return Result(TextToSpeech.ERROR_SERVICE)

        val voices = backend.voices.orEmpty()
        // The public client can fall back to the default engine on initialization failure.
        if (voices.any { it.name == LAB_VOICE_NAME }) return Result(TextToSpeech.ERROR_SERVICE)
        val offlineVoice = voices.firstOrNull {
            it.locale == Locale.US && !it.isNetworkConnectionRequired &&
                TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED !in it.features
        } ?: return Result(TextToSpeech.ERROR_NOT_INSTALLED_YET)
        if (backend.setVoice(offlineVoice) != TextToSpeech.SUCCESS ||
            backend.setSpeechRate(request.speechRate.coerceIn(1, 400) / 100f) != TextToSpeech.SUCCESS ||
            backend.setPitch(request.pitch.coerceIn(1, 400) / 100f) != TextToSpeech.SUCCESS
        ) return Result(TextToSpeech.ERROR_SYNTHESIS)

        if (work.stopped) return Result(TextToSpeech.STOPPED)
        openScratchFile().use { descriptor ->
            if (backend.synthesizeToFile(text, Bundle(), descriptor, work.id) != TextToSpeech.SUCCESS) {
                return Result(TextToSpeech.ERROR_SYNTHESIS)
            }
            val backendResult = work.finished.get(12, TimeUnit.SECONDS)
            if (backendResult != TextToSpeech.SUCCESS) {
                backend.stop()
                return Result(backendResult)
            }
        }

        if (work.stopped) return Result(TextToSpeech.STOPPED)
        val speech = work.speech() ?: return Result(TextToSpeech.ERROR_OUTPUT)
        return deliver(speech, callback, work)
    }

    private fun openScratchFile(): ParcelFileDescriptor {
        // The backend needs a seekable descriptor for its WAV header, but no named audio file.
        val file = File.createTempFile("tts-", ".wav", cacheDir)
        val descriptor = try {
            ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_WRITE)
        } catch (e: IOException) {
            file.delete()
            throw e
        }
        if (!file.delete()) {
            descriptor.close()
            throw IOException("Could not unlink the temporary TTS file")
        }
        return descriptor
    }

    private fun deliver(speech: PcmSpeech, callback: SynthesisCallback, work: Work): Result {
        val format = speech.format
        val frameSize = format.channels * when (format.encoding) {
            AudioFormat.ENCODING_PCM_8BIT -> 1
            AudioFormat.ENCODING_PCM_16BIT -> 2
            AudioFormat.ENCODING_PCM_FLOAT -> 4
            else -> return Result(TextToSpeech.ERROR_OUTPUT)
        }
        if (format.sampleRate <= 0 || format.channels !in 1..2) return Result(TextToSpeech.ERROR_OUTPUT)
        val chunkSize = callback.maxBufferSize / frameSize * frameSize
        if (chunkSize == 0 || speech.bytes.size % frameSize != 0) return Result(TextToSpeech.ERROR_OUTPUT)
        val start = callback.start(format.sampleRate, format.encoding, format.channels)
        if (start != TextToSpeech.SUCCESS) return deliveryFailure(start)

        for (offset in speech.bytes.indices step chunkSize) {
            if (work.stopped) return Result(TextToSpeech.STOPPED)
            val length = minOf(chunkSize, speech.bytes.size - offset)
            val status = callback.audioAvailable(speech.bytes, offset, length)
            if (status != TextToSpeech.SUCCESS) return deliveryFailure(status)
        }
        return Result(TextToSpeech.SUCCESS, speech.bytes.size)
    }

    private fun deliveryFailure(status: Int) =
        Result(if (status == TextToSpeech.STOPPED) TextToSpeech.STOPPED else TextToSpeech.ERROR_OUTPUT)

    private fun workFor(id: String): Work? = active.get()?.takeIf { it.id == id }

    private data class Result(val code: Int, val pcmBytes: Int = 0)
    private data class PcmFormat(val sampleRate: Int, val encoding: Int, val channels: Int)
    private data class PcmSpeech(val format: PcmFormat, val bytes: ByteArray)

    private class Work(val id: String) {
        val finished = CompletableFuture<Int>()
        @Volatile var stopped = false
            private set
        private var format: PcmFormat? = null
        private val bytes = ByteArrayOutputStream()

        fun cancel() {
            stopped = true
            finished.complete(TextToSpeech.STOPPED)
        }

        @Synchronized
        fun setFormat(value: PcmFormat) {
            if (!finished.isDone) format = value
        }

        @Synchronized
        fun append(chunk: ByteArray) {
            if (finished.isDone) return
            if (chunk.size > MAX_PCM_BYTES - bytes.size()) {
                finished.complete(TextToSpeech.ERROR_OUTPUT)
            } else {
                bytes.write(chunk)
            }
        }

        @Synchronized
        fun speech(): PcmSpeech? =
            format?.takeIf { bytes.size() > 0 }?.let { PcmSpeech(it, bytes.toByteArray()) }
    }

    private companion object {
        const val GOOGLE_TTS_PACKAGE = "com.google.android.tts"
        const val MAX_PCM_BYTES = 4 * 1024 * 1024
        // TalkBack also submits empty utterances. Use 10 ms of silence without recording a phrase.
        val SILENCE = PcmSpeech(PcmFormat(24_000, AudioFormat.ENCODING_PCM_16BIT, 1), ByteArray(480))
    }
}
