package dev.tandem.app.voice

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer

/**
 * Continuous listening with Android's speech recognizer, on-device when the phone supports it.
 * The recognizer stops after each phrase, so it is restarted until [stop]. Main thread only.
 */
class Voice(
    private val context: Context,
    private val onText: (text: String, final: Boolean) -> Unit,
    private val onLevel: (Float) -> Unit,
    private val onProblem: (String) -> Unit,
) {
    private val main = Handler(Looper.getMainLooper())
    private var recognizer: SpeechRecognizer? = null
    private var active = false
    private var paused = false
    private var errorsInARow = 0

    val available: Boolean get() = SpeechRecognizer.isRecognitionAvailable(context)

    fun start() {
        if (active) return
        active = true
        errorsInARow = 0
        listen()
    }

    fun stop() {
        active = false
        main.removeCallbacksAndMessages(null)
        recognizer?.let {
            it.cancel()
            it.destroy()
        }
        recognizer = null
        onLevel(0f)
    }

    /** Pauses while Tandem itself is speaking, so it does not hear itself. */
    fun pause(paused: Boolean) {
        if (this.paused == paused) return
        this.paused = paused
        if (paused) recognizer?.cancel() else listen()
    }

    private fun listen() {
        if (!active || paused) return
        val r = recognizer ?: create().also { recognizer = it }
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            .putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
            .putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.packageName)
            .putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 900L)
        runCatching { r.startListening(intent) }.onFailure { onProblem("Could not start listening: ${it.message}") }
    }

    private fun create(): SpeechRecognizer {
        // On-device recognition (Android 12+) is faster and keeps audio on the phone.
        val r = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && SpeechRecognizer.isOnDeviceRecognitionAvailable(context)) {
            SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
        } else {
            SpeechRecognizer.createSpeechRecognizer(context)
        }
        r.setRecognitionListener(listener)
        return r
    }

    private fun again(delayMs: Long) {
        main.removeCallbacksAndMessages(null)
        main.postDelayed({ listen() }, delayMs)
    }

    private val listener = object : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) = Unit
        override fun onBeginningOfSpeech() = Unit
        override fun onRmsChanged(rmsdB: Float) = onLevel(((rmsdB + 2f) / 12f).coerceIn(0f, 1f))
        override fun onBufferReceived(buffer: ByteArray?) = Unit
        override fun onEndOfSpeech() = onLevel(0f)
        override fun onEvent(eventType: Int, params: Bundle?) = Unit

        override fun onPartialResults(partialResults: Bundle?) {
            best(partialResults)?.let { onText(it, false) }
        }

        override fun onResults(results: Bundle?) {
            errorsInARow = 0
            best(results)?.let { onText(it, true) }
            again(50)
        }

        override fun onError(error: Int) {
            if (!active) return
            when (error) {
                SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> again(50)
                SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> {
                    onProblem("Tandem needs the microphone permission")
                    stop()
                }
                else -> {
                    if (++errorsInARow >= 6) {
                        onProblem("Speech recognition keeps failing (error $error)")
                        stop()
                        return
                    }
                    // A busy or broken recognizer is best rebuilt.
                    recognizer?.destroy()
                    recognizer = null
                    again(300L * errorsInARow)
                }
            }
        }
    }

    private fun best(bundle: Bundle?): String? =
        bundle?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.trim()?.takeIf { it.isNotEmpty() }
}
