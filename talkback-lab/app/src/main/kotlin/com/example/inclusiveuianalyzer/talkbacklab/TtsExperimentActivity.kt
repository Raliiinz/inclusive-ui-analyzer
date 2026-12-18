package com.example.inclusiveuianalyzer.talkbacklab

import android.app.Activity
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.view.View
import android.widget.TextView

class TtsExperimentActivity : Activity() {
    private val ui = Handler(Looper.getMainLooper())
    private var probe: TextToSpeech? = null
    private var generation = 0
    private lateinit var probeButton: View
    private lateinit var status: TextView
    private lateinit var requests: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_tts_experiment)
        findViewById<View>(R.id.tts_screen).padForSystemInsets()
        status = findViewById(R.id.tts_probe_status)
        requests = findViewById(R.id.tts_requests)
        probeButton = findViewById(R.id.tts_probe)
        probeButton.setOnClickListener { runProbe() }
        findViewById<View>(R.id.tts_capture).setOnClickListener {
            releaseProbe()
            TtsCapture.armTalkBack()
            finish()
        }
        findViewById<View>(R.id.tts_refresh).setOnClickListener { showRequests() }
        findViewById<View>(R.id.tts_clear).setOnClickListener {
            releaseProbe()
            TtsCapture.clear()
            status.setText(R.string.tts_probe_idle)
            showRequests()
        }
        showRequests()
    }

    override fun onDestroy() {
        releaseProbe()
        ui.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    private fun runProbe() {
        releaseProbe()
        val attempt = generation
        probeButton.isEnabled = false
        status.setText(R.string.tts_probe_running)
        probe = TextToSpeech(applicationContext, { initializationStatus ->
            ui.post {
                if (attempt != generation || isDestroyed) return@post
                val client = probe ?: return@post
                val voice = if (initializationStatus == TextToSpeech.SUCCESS) {
                    client.voices.orEmpty().firstOrNull { it.name == LAB_VOICE_NAME }
                } else {
                    null
                }
                if (voice == null || client.setVoice(voice) != TextToSpeech.SUCCESS) {
                    finishProbe(attempt, getString(R.string.tts_probe_unavailable))
                    return@post
                }
                client.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String) = Unit

                    override fun onDone(utteranceId: String) {
                        ui.post { finishProbe(attempt, getString(R.string.tts_probe_done)) }
                    }

                    @Deprecated("Required by UtteranceProgressListener")
                    override fun onError(utteranceId: String) {
                        onError(utteranceId, TextToSpeech.ERROR)
                    }

                    override fun onError(utteranceId: String, errorCode: Int) {
                        ui.post { finishProbe(attempt, probeError(errorCode)) }
                    }

                    override fun onStop(utteranceId: String, interrupted: Boolean) {
                        ui.post { finishProbe(attempt, getString(R.string.tts_probe_stopped)) }
                    }
                })
                val queued = client.speak(CONTROL_PHRASE, TextToSpeech.QUEUE_FLUSH, Bundle(), "lab-probe")
                if (queued != TextToSpeech.SUCCESS) {
                    finishProbe(attempt, probeError(queued))
                }
            }
        }, packageName)
        ui.postDelayed({ finishProbe(attempt, getString(R.string.tts_probe_timeout)) }, 25_000)
    }

    private fun probeError(code: Int): String = when (code) {
        TextToSpeech.ERROR_NOT_INSTALLED_YET -> getString(R.string.tts_probe_voice_missing, code)
        else -> getString(R.string.tts_probe_failed, code)
    }

    private fun finishProbe(attempt: Int, message: String) {
        if (attempt != generation || isDestroyed) return
        releaseProbe()
        status.setText(message)
        showRequests()
    }

    private fun releaseProbe() {
        generation++
        probe?.shutdown()
        probe = null
        ui.removeCallbacksAndMessages(null)
        probeButton.isEnabled = true
    }

    private fun showRequests() {
        val records = TtsCapture.snapshot()
        requests.text = if (records.isEmpty()) getString(R.string.tts_no_requests) else records.joinToString("\n\n") { entry ->
            val source = getString(
                if (entry.source == TtsCapture.Source.CONTROL) R.string.tts_source_control else R.string.tts_source_talkback
            )
            val outcome = when (entry.status) {
                TtsCapture.Status.RECEIVED -> getString(R.string.tts_request_received)
                TtsCapture.Status.SYNTHESIZED -> getString(R.string.tts_request_synthesized, entry.pcmBytes)
                TtsCapture.Status.STOPPED -> getString(R.string.tts_request_stopped)
                TtsCapture.Status.FAILED -> getString(R.string.tts_request_failed, entry.errorCode)
            }
            getString(R.string.tts_request_row, entry.id, source, entry.text, outcome)
        }
    }
}
