package local.phonent

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.sqrt

/** Records speech and cuts it into pieces the model can hear, at the quietest moment near each limit. */
class Voice {
    @Volatile private var recording = false
    private val sound = ByteArrayOutputStream()
    private var thread: Thread? = null

    @SuppressLint("MissingPermission") // Asked for by the screen before it starts.
    fun start(level: (Float, Int) -> Unit) {
        val size = maxOf(AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT), RATE / 5 * 2)
        val mic = AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, size)
        try {
            check(mic.state == AudioRecord.STATE_INITIALIZED) { "The microphone is busy" }
            mic.startRecording()
        } catch (e: Exception) { mic.release(); throw e }
        recording = true
        thread = Thread {
            val part = ByteArray(RATE / 10 * 2)
            while (recording && sound.size() < RATE * 2 * MAX_SECONDS) {
                val n = mic.read(part, 0, part.size)
                if (n <= 0) break
                sound.write(part, 0, n)
                level(loudness(part, 0, n), sound.size() / RATE / 2)
            }
            mic.stop()
            mic.release()
        }.also { it.start() }
    }

    fun cancel() { recording = false }
    fun stop(): List<ByteArray> {
        recording = false
        thread?.join(1500)
        return split(sound.toByteArray())
    }

    companion object {
        const val RATE = 16000
        const val MAX_SECONDS = 300
        private const val PIECE = RATE * 2 * 28

        private fun loudness(d: ByteArray, from: Int, count: Int): Float {
            val s = ByteBuffer.wrap(d, from, count).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
            var sum = 0.0
            val n = s.remaining()
            for (i in 0 until n) sum += s.get(i).toDouble().let { it * it }
            return (sqrt(sum / maxOf(1, n)) / 32768).toFloat()
        }

        fun split(d: ByteArray): List<ByteArray> {
            val out = mutableListOf<ByteArray>()
            var from = 0
            while (d.size - from > PIECE) {
                val step = RATE / 5 * 2
                val cut = (from + PIECE - RATE * 2 * 6 until from + PIECE step step).minBy { loudness(d, it, step) } + step / 2
                out += wav(d, from, cut - from)
                from = cut
            }
            if (d.size - from > RATE / 2) out += wav(d, from, d.size - from)
            return out
        }

        fun wav(d: ByteArray, from: Int, count: Int): ByteArray = ByteBuffer.allocate(44 + count).order(ByteOrder.LITTLE_ENDIAN)
            .put("RIFF".toByteArray()).putInt(36 + count).put("WAVEfmt ".toByteArray()).putInt(16).putShort(1).putShort(1)
            .putInt(RATE).putInt(RATE * 2).putShort(2).putShort(16).put("data".toByteArray()).putInt(count).put(d, from, count).array()
    }
}
