package local.phonent

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.MediaStore
import com.google.ai.edge.litertlm.Content
import java.io.ByteArrayOutputStream
import java.net.URLConnection
import java.nio.ByteOrder

/** Turns photos, videos and sound into what the model can read. */
object Media {
    private const val SIDE = 768
    private const val RATE = 16000
    private const val SECONDS = 30

    fun kind(c: Context, uri: Uri) = (c.contentResolver.getType(uri) ?: URLConnection.guessContentTypeFromName(uri.path))?.substringBefore('/') ?: "file"

    fun read(c: Context, uri: Uri): List<Content> = when (kind(c, uri)) {
        "image" -> listOf(picture(ImageDecoder.decodeBitmap(ImageDecoder.createSource(c.contentResolver, uri)) { d, info, _ ->
            d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val scale = minOf(1f, SIDE / maxOf(info.size.width, info.size.height).toFloat())
            d.setTargetSize((info.size.width * scale).toInt().coerceAtLeast(1), (info.size.height * scale).toInt().coerceAtLeast(1))
        }))
        "video" -> frames(c, uri) + listOfNotNull(runCatching { sound(c, uri) }.getOrNull())
        "audio" -> listOf(sound(c, uri) ?: error("That file has no sound I can read"))
        else -> error("I can read pictures, videos and sound, not this file")
    }

    /** The newest picture, video or recording on the phone. */
    fun latest(c: Context, kind: String): Uri? {
        val table = when (kind) {
            "video" -> MediaStore.Video.Media.EXTERNAL_CONTENT_URI
            "audio" -> MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
            else -> MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        }
        return c.contentResolver.query(table, arrayOf("_id"), null, null, "date_added DESC")?.use {
            if (it.moveToFirst()) Uri.withAppendedPath(table, it.getLong(0).toString()) else null
        }
    }

    private fun picture(b: Bitmap) = Content.ImageBytes(ByteArrayOutputStream().also { b.compress(Bitmap.CompressFormat.JPEG, 88, it) }.toByteArray())

    private fun frames(c: Context, uri: Uri): List<Content> = MediaMetadataRetriever().run {
        try {
            setDataSource(c, uri)
            val length = (extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLong() ?: 0) * 1000
            (0 until 4).mapNotNull { getScaledFrameAtTime(length * (2 * it + 1) / 8, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 512, 512) }.map(::picture)
        } finally { release() }
    }

    private fun sound(c: Context, uri: Uri): Content? = decode(c, uri, SECONDS)?.let { Content.AudioBytes(Voice.wav(it, 0, it.size)) }

    /** A long recording, cut into pieces the model can hear. */
    fun speech(c: Context, uri: Uri): List<ByteArray> = decode(c, uri, Voice.MAX_SECONDS)?.let(Voice::split).orEmpty()

    /** Decodes to 16 kHz mono samples. Returns null when there is no sound track. */
    private fun decode(c: Context, uri: Uri, seconds: Int): ByteArray? {
        val source = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            source.setDataSource(c, uri, null)
            val track = (0 until source.trackCount).firstOrNull { source.getTrackFormat(it).getString(MediaFormat.KEY_MIME)!!.startsWith("audio/") } ?: return null
            source.selectTrack(track)
            var format = source.getTrackFormat(track)
            codec = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!)
            codec.configure(format, null, null, 0)
            codec.start()
            val out = ByteArrayOutputStream()
            val info = MediaCodec.BufferInfo()
            var ended = false
            var next = 0.0 // position of the next output sample, in input frames
            var seen = 0L
            while (out.size() < RATE * seconds * 2) {
                if (!ended) codec.dequeueInputBuffer(10_000).takeIf { it >= 0 }?.let { i ->
                    val n = source.readSampleData(codec.getInputBuffer(i)!!, 0)
                    ended = n < 0
                    codec.queueInputBuffer(i, 0, maxOf(n, 0), if (ended) 0 else source.sampleTime, if (ended) MediaCodec.BUFFER_FLAG_END_OF_STREAM else 0)
                    if (!ended) source.advance()
                }
                val o = codec.dequeueOutputBuffer(info, 10_000)
                if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) format = codec.outputFormat
                if (o < 0) continue
                val channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                val step = format.getInteger(MediaFormat.KEY_SAMPLE_RATE).toDouble() / RATE
                val float = format.containsKey(MediaFormat.KEY_PCM_ENCODING) && format.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_FLOAT
                val data = codec.getOutputBuffer(o)!!.order(ByteOrder.nativeOrder())
                val count = info.size / channels / if (float) 4 else 2
                fun at(frame: Int): Int = (0 until channels).sumOf { ch ->
                    val i = frame * channels + ch
                    if (float) (data.getFloat(info.offset + i * 4) * 32767).toInt().coerceIn(-32768, 32767) else data.getShort(info.offset + i * 2).toInt()
                } / channels
                while (next < seen + count) {
                    val v = at((next - seen).toInt())
                    out.write(v and 255); out.write(v shr 8 and 255)
                    next += step
                }
                seen += count
                codec.releaseOutputBuffer(o, false)
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
            }
            if (out.size() == 0) return null
            return out.toByteArray()
        } finally { runCatching { codec?.stop() }; codec?.release(); source.release() }
    }
}
