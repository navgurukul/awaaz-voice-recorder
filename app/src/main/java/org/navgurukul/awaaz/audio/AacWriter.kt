package org.navgurukul.awaaz.audio

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import java.io.File
import java.nio.ByteOrder

/** Encodes 16-bit mono PCM to AAC in an .m4a file. Feed with [write], then call [finish]; [close] on failure. */
class AacWriter(file: File, private val rate: Int = CLEAN_RATE, bitRate: Int = 96_000) : AutoCloseable {
    private val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
    private val muxer = MediaMuxer(file.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
    private val info = MediaCodec.BufferInfo()
    private var track = -1
    private var samples = 0L

    init {
        val fmt = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, rate, 1).apply {
            setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            setInteger(MediaFormat.KEY_BIT_RATE, bitRate)
            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16_384)
        }
        codec.configure(fmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        codec.start()
    }

    fun write(pcm: ShortArray, len: Int = pcm.size) {
        var off = 0
        while (off < len) {
            val i = codec.dequeueInputBuffer(10_000)
            if (i >= 0) {
                val buf = codec.getInputBuffer(i)!!.order(ByteOrder.LITTLE_ENDIAN)
                buf.clear()
                val n = minOf(len - off, buf.remaining() / 2)
                buf.asShortBuffer().put(pcm, off, n)
                codec.queueInputBuffer(i, 0, n * 2, samples * 1_000_000 / rate, 0)
                samples += n; off += n
            }
            drain(false)
        }
    }

    fun finish() {
        while (true) {
            val i = codec.dequeueInputBuffer(10_000)
            if (i >= 0) { codec.queueInputBuffer(i, 0, 0, samples * 1_000_000 / rate, MediaCodec.BUFFER_FLAG_END_OF_STREAM); break }
            drain(false)
        }
        drain(true)
        close()
    }

    private fun drain(untilEnd: Boolean) {
        while (true) {
            val o = codec.dequeueOutputBuffer(info, if (untilEnd) 10_000 else 0)
            when {
                o == MediaCodec.INFO_TRY_AGAIN_LATER -> if (!untilEnd) return
                o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> { track = muxer.addTrack(codec.outputFormat); muxer.start() }
                o >= 0 -> {
                    val buf = codec.getOutputBuffer(o)!!
                    if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) info.size = 0
                    if (info.size > 0 && track >= 0) {
                        buf.position(info.offset); buf.limit(info.offset + info.size)
                        muxer.writeSampleData(track, buf, info)
                    }
                    codec.releaseOutputBuffer(o, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
                }
            }
        }
    }

    private var closed = false

    override fun close() {
        if (closed) return
        closed = true
        runCatching { codec.stop() }; runCatching { codec.release() }
        if (track >= 0) runCatching { muxer.stop() }
        runCatching { muxer.release() }
    }
}
