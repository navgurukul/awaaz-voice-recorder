package org.navgurukul.awaaz.audio

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Turns 16-bit PCM at any rate and channel count into 16 kHz mono, the speech models' input.
 * Streaming: feed blocks of any size. Each output sample is the average of the input samples it covers
 * (a simple low-pass), which keeps 44.1/48 kHz phone audio from aliasing into the speech band.
 */
class Resampler(private val inRate: Int, private val channels: Int, private val outRate: Int = 16000) {
    private val step = inRate.toDouble() / outRate // input frames per output sample
    private var acc = 0.0
    private var accN = 0
    private var pos = 0.0 // input frames consumed towards the next output sample

    fun process(pcm: ShortArray, len: Int = pcm.size): ShortArray {
        val frames = len / channels
        val out = ShortArray((frames / step).toInt() + 2)
        var n = 0
        for (f in 0 until frames) {
            var s = 0
            for (c in 0 until channels) s += pcm[f * channels + c]
            acc += s.toDouble() / channels; accN++
            pos += 1.0
            if (pos >= step) {
                pos -= step
                out[n++] = (acc / accN).toInt().coerceIn(-32768, 32767).toShort()
                acc = 0.0; accN = 0
            }
        }
        return out.copyOf(n)
    }
}

/**
 * Brings quiet audio up to a normal speaking level before speech recognition. The speech models return no words at
 * all for very quiet input (a far-away speaker, a soft WhatsApp note), so this matters more than it looks.
 * The gain follows the louder parts (speech), not silence, so background hiss isn't blown up between sentences.
 */
class LevelNormalizer(private val target: Double = 3000.0, private val maxGain: Double = 30.0) {
    private var level = -1.0 // smoothed RMS of speech-like blocks

    fun process(pcm: ShortArray): ShortArray {
        if (pcm.isEmpty()) return pcm
        var sum = 0.0
        for (s in pcm) sum += s.toDouble() * s
        val rms = kotlin.math.sqrt(sum / pcm.size)
        if (rms > NOISE_FLOOR) level = if (level < 0) rms else if (rms > level) 0.5 * level + 0.5 * rms else 0.95 * level + 0.05 * rms
        val gain = if (level <= 0) 1.0 else (target / level).coerceIn(1.0, maxGain)
        if (gain <= 1.0001) return pcm
        return ShortArray(pcm.size) { (pcm[it] * gain).toInt().coerceIn(-32768, 32767).toShort() }
    }

    companion object { private const val NOISE_FLOOR = 40.0 }
}

object Audio {
    /**
     * Decodes [file] (m4a, aac, ogg/opus from WhatsApp, mp3, wav…) and calls [onPcm] with 16 kHz mono blocks,
     * starting at [fromMs]. [onPcm] gets the block and the audio time (ms) at its start; return false to stop early.
     * Returns the total duration in ms (or where decoding stopped).
     */
    fun decode16k(file: File, fromMs: Long = 0, onPcm: (ShortArray, Long) -> Boolean): Long {
        var rs: Resampler? = null
        var key = 0
        return decodeRaw(file, fromMs) { sh, rate, ch, ms ->
            if (rs == null || key != rate * 16 + ch) { rs = Resampler(rate, ch); key = rate * 16 + ch }
            val pcm = rs!!.process(sh)
            pcm.isEmpty() || onPcm(pcm, ms)
        }
    }

    /**
     * Decodes [file] to 16-bit PCM as the decoder gives it: [onRaw] gets interleaved samples, sample rate, channel
     * count and the block's time in ms. Return false to stop. Returns the duration decoded, in ms.
     */
    fun decodeRaw(file: File, fromMs: Long = 0, onRaw: (ShortArray, Int, Int, Long) -> Boolean): Long {
        val ex = MediaExtractor()
        ex.setDataSource(file.path)
        val track = (0 until ex.trackCount).firstOrNull {
            ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
        } ?: run { ex.release(); throw IllegalArgumentException("No audio in ${file.name}") }
        ex.selectTrack(track)
        val fmt = ex.getTrackFormat(track)
        if (fromMs > 0) ex.seekTo(fromMs * 1000, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
        val codec = MediaCodec.createDecoderByType(fmt.getString(MediaFormat.KEY_MIME)!!)
        codec.configure(fmt, null, null, 0)
        codec.start()
        var rate = fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
        var ch = fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
        val info = MediaCodec.BufferInfo()
        var inputDone = false
        var lastUs = fromMs * 1000
        var stopped = false
        try {
            while (!stopped) {
                if (!inputDone) {
                    val i = codec.dequeueInputBuffer(10_000)
                    if (i >= 0) {
                        val buf = codec.getInputBuffer(i)!!
                        val n = ex.readSampleData(buf, 0)
                        if (n < 0) {
                            codec.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); inputDone = true
                        } else {
                            codec.queueInputBuffer(i, 0, n, ex.sampleTime, 0); ex.advance()
                        }
                    }
                }
                val o = codec.dequeueOutputBuffer(info, 10_000)
                when {
                    o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val f = codec.outputFormat
                        rate = f.getInteger(MediaFormat.KEY_SAMPLE_RATE); ch = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                    }
                    o >= 0 -> {
                        if (info.size > 0 && info.presentationTimeUs >= fromMs * 1000 - 50_000) {
                            val bb = codec.getOutputBuffer(o)!!.order(ByteOrder.LITTLE_ENDIAN)
                            bb.position(info.offset); bb.limit(info.offset + info.size)
                            val sh = ShortArray(info.size / 2); bb.asShortBuffer().get(sh)
                            lastUs = info.presentationTimeUs
                            if (!onRaw(sh, rate, ch, info.presentationTimeUs / 1000)) stopped = true
                        }
                        codec.releaseOutputBuffer(o, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                    }
                }
            }
        } finally {
            runCatching { codec.stop() }; codec.release(); ex.release()
        }
        return lastUs / 1000
    }

    /**
     * Copies the AAC frames of an ADTS (.aac) recording into an .m4a container, without re-encoding.
     * ADTS survives a crash mid-recording (every frame stands alone); .m4a is what people expect to share.
     */
    fun adtsToM4a(src: File, dst: File) {
        val tmp = File(dst.path + ".tmp")
        try {
            val ex = MediaExtractor()
            try {
                ex.setDataSource(src.path)
                ex.selectTrack(0)
                val fmt = ex.getTrackFormat(0)
                val mux = MediaMuxer(tmp.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
                try {
                    val t = mux.addTrack(fmt)
                    mux.start()
                    val buf = ByteBuffer.allocate(256 * 1024)
                    val info = MediaCodec.BufferInfo()
                    while (true) {
                        val n = ex.readSampleData(buf, 0)
                        if (n < 0) break
                        info.set(0, n, ex.sampleTime, MediaCodec.BUFFER_FLAG_KEY_FRAME)
                        mux.writeSampleData(t, buf, info)
                        ex.advance()
                    }
                    mux.stop()
                } finally {
                    runCatching { mux.release() }
                }
            } finally {
                ex.release()
            }
            java.io.RandomAccessFile(tmp, "rw").use { it.fd.sync() } // on disk before the original can go
            org.navgurukul.awaaz.data.Disk.Real.move(tmp, dst)
        } catch (e: Throwable) {
            // Most likely the phone is full: never leave a half-made copy behind taking up space.
            tmp.delete()
            throw e
        }
    }

    fun durationMs(file: File): Long = runCatching {
        MediaMetadataRetriever().run {
            try { setDataSource(file.path); extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLong() ?: 0 }
            finally { release() }
        }
    }.getOrDefault(0)
}
