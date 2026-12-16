package dev.tandem.app.voice

import android.annotation.SuppressLint
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.NoiseSuppressor
import java.util.concurrent.LinkedBlockingQueue
import kotlin.math.sqrt

/**
 * Microphone in and speaker out for a realtime voice session: 16-bit mono PCM, 24 kHz both ways.
 * The microphone uses the voice-call path with echo cancellation, so the model does not hear
 * itself through the speaker.
 */
class LiveAudio(
    private val onChunk: (ByteArray) -> Unit,
    private val onLevel: (Float) -> Unit,
) {
    private var recorder: AudioRecord? = null
    private var track: AudioTrack? = null
    private var echo: AcousticEchoCanceler? = null
    private var noise: NoiseSuppressor? = null
    private var reader: Thread? = null
    private var writer: Thread? = null
    private val playback = LinkedBlockingQueue<ByteArray>()

    @Volatile
    private var running = false

    /** Microphone rate actually in use (24 kHz, or 16 kHz on phones that refuse it). */
    var inputRate = RATE
        private set

    @SuppressLint("MissingPermission") // checked by the caller before starting
    fun start(): Boolean {
        if (running) return true
        val record = openRecorder(supportedInputRate()) ?: return false
        recorder = record
        inputRate = record.sampleRate
        if (AcousticEchoCanceler.isAvailable()) echo = AcousticEchoCanceler.create(record.audioSessionId)?.apply { enabled = true }
        if (NoiseSuppressor.isAvailable()) noise = NoiseSuppressor.create(record.audioSessionId)?.apply { enabled = true }

        val outMin = AudioTrack.getMinBufferSize(RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
        track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build(),
            )
            .setAudioFormat(
                AudioFormat.Builder().setSampleRate(RATE).setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT).build(),
            )
            .setTransferMode(AudioTrack.MODE_STREAM)
            .setBufferSizeInBytes(outMin * 4)
            .build()
            .also { it.play() }

        running = true
        record.startRecording()
        reader = Thread({ readLoop(record) }, "tandem-mic").also { it.start() }
        writer = Thread({ writeLoop() }, "tandem-speaker").also { it.start() }
        return true
    }

    /** Queues model audio (24 kHz PCM) for playback. */
    fun play(pcm: ByteArray) {
        if (running) playback.offer(pcm)
    }

    /** Drops whatever has not been played yet: the user interrupted. */
    fun interrupt() {
        playback.clear()
        track?.let {
            it.pause()
            it.flush()
            it.play()
        }
    }

    fun stop() {
        running = false
        playback.clear()
        playback.offer(ByteArray(0)) // wake the writer
        reader?.join(500)
        writer?.join(500)
        recorder?.let {
            runCatching { it.stop() }
            it.release()
        }
        track?.let {
            runCatching { it.stop() }
            it.release()
        }
        echo?.release()
        noise?.release()
        recorder = null
        track = null
        echo = null
        noise = null
        onLevel(0f)
    }

    @SuppressLint("MissingPermission")
    private fun openRecorder(rate: Int): AudioRecord? {
        val min = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        if (min <= 0) return null
        val record = runCatching {
            AudioRecord(MediaRecorder.AudioSource.VOICE_COMMUNICATION, rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(min, rate / 5 * 2))
        }.getOrNull() ?: return null
        if (record.state != AudioRecord.STATE_INITIALIZED) {
            record.release()
            return null
        }
        return record
    }

    private fun readLoop(record: AudioRecord) {
        // 40 ms chunks: small enough for low latency, large enough to keep messages few.
        val chunk = ByteArray(record.sampleRate / 25 * 2)
        while (running) {
            val n = record.read(chunk, 0, chunk.size)
            if (n <= 0) continue
            val data = chunk.copyOf(n)
            onLevel(level(data))
            onChunk(data)
        }
    }

    private fun writeLoop() {
        while (running) {
            val pcm = playback.take()
            if (!running || pcm.isEmpty()) continue
            track?.write(pcm, 0, pcm.size)
        }
    }

    private fun level(pcm: ByteArray): Float {
        var sum = 0.0
        var i = 0
        while (i + 1 < pcm.size) {
            val s = ((pcm[i + 1].toInt() shl 8) or (pcm[i].toInt() and 0xFF)).toShort().toDouble()
            sum += s * s
            i += 2
        }
        val rms = sqrt(sum / (pcm.size / 2).coerceAtLeast(1))
        return (rms / 6000.0).toFloat().coerceIn(0f, 1f)
    }

    companion object {
        private const val RATE = 24_000

        /** The microphone rate to announce to the model before the session starts. */
        fun supportedInputRate(): Int =
            if (AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT) > 0) RATE else 16_000
    }
}
