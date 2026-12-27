package app.fuckchanger.audio

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import java.io.IOException
import java.nio.ByteOrder

/**
 * Decodes any audio (or the sound of a video) that Android can play to mono PCM
 * at [Engine.RATE]. Stops after [maxSeconds].
 */
fun readAudio(context: Context, uri: Uri, maxSeconds: Int): ShortArray {
    val ex = MediaExtractor()
    var codec: MediaCodec? = null
    try {
        val file = context.contentResolver.openAssetFileDescriptor(uri, "r")
            ?: throw IOException("file tidak bisa dibuka")
        file.use { ex.setDataSource(it) }
        val track = (0 until ex.trackCount).firstOrNull {
            ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
        } ?: throw IOException("tidak ada suara di file ini")
        ex.selectTrack(track)
        val input = ex.getTrackFormat(track)
        codec = MediaCodec.createDecoderByType(input.getString(MediaFormat.KEY_MIME)!!)
        codec.configure(input, null, null, 0)
        codec.start()

        var format = input
        var out = ShortArray(Engine.RATE * 10)
        var size = 0
        var fed = false
        val info = MediaCodec.BufferInfo()
        while (true) {
            // Hand over everything the decoder has room for, then wait for its output.
            while (!fed) {
                val i = codec.dequeueInputBuffer(0)
                if (i < 0) break
                val n = ex.readSampleData(codec.getInputBuffer(i)!!, 0)
                fed = n < 0
                if (fed) codec.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                else codec.queueInputBuffer(i, 0, n, ex.sampleTime, 0)
                ex.advance()
            }
            val o = codec.dequeueOutputBuffer(info, 5_000)
            if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) format = codec.outputFormat
            if (o < 0) continue
            val channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            val limit = maxSeconds * format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            val bytes = codec.getOutputBuffer(o)!!.order(ByteOrder.nativeOrder())
            bytes.position(info.offset).limit(info.offset + info.size)
            val float = format.getInteger(MediaFormat.KEY_PCM_ENCODING, AudioFormat.ENCODING_PCM_16BIT) ==
                AudioFormat.ENCODING_PCM_FLOAT
            val frames = info.size / (if (float) 4 else 2) / channels
            if (size + frames > out.size) out = out.copyOf(maxOf(out.size * 2, size + frames))
            repeat(frames) {
                var sum = 0f
                repeat(channels) { sum += if (float) bytes.getFloat() * 32767f else bytes.getShort().toFloat() }
                out[size++] = (sum / channels).toInt().coerceIn(-32768, 32767).toShort()
            }
            codec.releaseOutputBuffer(o, false)
            if (size >= limit || info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
        }
        if (size == 0) throw IOException("file ini kosong")
        val rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
        return Engine.resample(out.copyOf(size), rate, Engine.RATE) ?: throw IOException("gagal mengubah format")
    } finally {
        codec?.release()
        ex.release()
    }
}
