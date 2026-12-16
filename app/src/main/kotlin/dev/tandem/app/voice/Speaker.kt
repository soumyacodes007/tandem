package dev.tandem.app.voice

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.util.UUID

/** Reads messages aloud with the phone's text-to-speech; [onSpeaking] lets the mic pause meanwhile. */
class Speaker(context: Context, private val onSpeaking: (Boolean) -> Unit) {
    private val main = Handler(Looper.getMainLooper())
    private var ready = false
    private val tts: TextToSpeech = TextToSpeech(context.applicationContext) { status -> ready = status == TextToSpeech.SUCCESS }

    init {
        tts.setOnUtteranceProgressListener(
            object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) = main.post { onSpeaking(true) }.let { }
                override fun onDone(utteranceId: String?) = main.post { onSpeaking(false) }.let { }

                @Deprecated("Deprecated in Java")
                override fun onError(utteranceId: String?) = main.post { onSpeaking(false) }.let { }
            },
        )
    }

    fun say(text: String) {
        if (!ready || text.isBlank()) return
        tts.speak(text.take(400), TextToSpeech.QUEUE_FLUSH, null, UUID.randomUUID().toString())
    }

    fun silence() {
        if (ready) tts.stop()
        onSpeaking(false)
    }
}
