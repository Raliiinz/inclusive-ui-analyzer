package com.example.inclusiveuianalyzer.talkbacklab

import android.accessibilityservice.AccessibilityServiceInfo
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.view.View
import android.view.accessibility.AccessibilityManager
import android.widget.TextView
import android.widget.Toast
import java.io.IOException
import kotlin.concurrent.thread

class TtsExperimentActivity : Activity() {
    private val ui = Handler(Looper.getMainLooper())
    private var probe: TextToSpeech? = null
    private var generation = 0
    private lateinit var probeButton: View
    private lateinit var status: TextView
    private lateinit var requests: TextView
    private lateinit var protocolSummary: TextView
    private lateinit var observerStatus: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_tts_experiment)
        findViewById<View>(R.id.tts_screen).padForSystemInsets()
        status = findViewById(R.id.tts_probe_status)
        requests = findViewById(R.id.tts_requests)
        protocolSummary = findViewById(R.id.protocol_summary)
        observerStatus = findViewById(R.id.protocol_observer_status)
        probeButton = findViewById(R.id.tts_probe)
        probeButton.setOnClickListener { runProbe() }
        findViewById<View>(R.id.tts_capture).setOnClickListener {
            releaseProbe()
            TtsCapture.armTalkBack()
            finish()
        }
        findViewById<View>(R.id.tts_refresh).setOnClickListener { showRequests() }
        findViewById<View>(R.id.protocol_accessibility_settings).setOnClickListener {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }
        findViewById<View>(R.id.protocol_save_json).setOnClickListener { chooseProtocolFile() }
        findViewById<View>(R.id.tts_clear).setOnClickListener {
            releaseProbe()
            TtsCapture.clear()
            status.setText(R.string.tts_probe_idle)
            showRequests()
        }
    }

    override fun onResume() {
        super.onResume()
        val observer = ComponentName(this, LabAccessibilityService::class.java)
        val enabled = getSystemService(AccessibilityManager::class.java)
            ?.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
            ?.any { ComponentName.unflattenFromString(it.id) == observer } == true
        observerStatus.setText(if (enabled) R.string.node_observer_on else R.string.node_observer_off)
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
        val protocol = TtsCapture.protocol()
        val records = protocol.requests
        val candidates = records.associate { it.id to protocol.candidateFor(it) }
        protocolSummary.text = getString(
            R.string.protocol_summary,
            protocol.screen?.nodes?.size ?: 0,
            protocol.focusEvents.size,
            candidates.count { it.value != null }
        )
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
            val row = getString(R.string.tts_request_row, entry.id, source, entry.text, outcome)
            val match = candidates[entry.id] ?: return@joinToString row
            val id = match.node.viewId?.substringAfterLast('/') ?: match.node.path
            "$row\n${getString(R.string.protocol_focus_candidate, id, match.delayMs)}"
        }
    }

    @Suppress("DEPRECATION")
    private fun chooseProtocolFile() {
        val protocol = TtsCapture.protocol()
        if (!protocol.hasData) {
            notice(R.string.protocol_no_data)
            return
        }
        val timestamp = (protocol.startedAt ?: CaptureTime.now()).utcMillis
        val picker = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "application/json"
            putExtra(Intent.EXTRA_TITLE, "talkback-protocol-$timestamp.json")
        }
        try {
            startActivityForResult(picker, CREATE_PROTOCOL_DOCUMENT)
        } catch (_: ActivityNotFoundException) {
            notice(R.string.protocol_save_failed)
        }
    }

    @Deprecated("Uses the platform document picker without an AndroidX dependency")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        if (requestCode != CREATE_PROTOCOL_DOCUMENT) {
            @Suppress("DEPRECATION")
            super.onActivityResult(requestCode, resultCode, data)
            return
        }
        if (resultCode != RESULT_OK) return
        val uri = data?.data ?: return
        val protocol = TtsCapture.protocol()
        if (!protocol.hasData) {
            notice(R.string.protocol_no_data)
            return
        }
        thread(name = "talkback-protocol-export") {
            val message = try {
                val stream = contentResolver.openOutputStream(uri) ?: throw IOException("No writable document")
                stream.bufferedWriter(Charsets.UTF_8).use { it.write(ProtocolJson.encode(protocol, packageName)) }
                R.string.protocol_saved
            } catch (_: IOException) {
                R.string.protocol_save_failed
            } catch (_: SecurityException) {
                R.string.protocol_save_failed
            }
            runOnUiThread { if (!isDestroyed) notice(message) }
        }
    }

    private fun notice(message: Int) = Toast.makeText(this, message, Toast.LENGTH_SHORT).show()

    private companion object {
        const val CREATE_PROTOCOL_DOCUMENT = 1
    }
}
