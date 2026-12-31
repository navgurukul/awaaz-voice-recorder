package org.navgurukul.awaaz.audio

import java.io.File
import java.io.RandomAccessFile

/** Uncompressed 16-bit WAV, for people whose editing software or office wants WAV. */
object Wav {
    /** Decodes [src] to WAV at its own sample rate and channels. Returns false if it could not. */
    fun write(src: File, dst: File): Boolean = runCatching {
        RandomAccessFile(dst, "rw").use { out ->
            out.setLength(0); out.write(ByteArray(44))
            var rate = 0; var ch = 0; var bytes = 0L
            val buf = ByteArray(16384)
            Audio.decodeRaw(src) { sh, r, c, _ ->
                if (rate == 0) { rate = r; ch = c }
                if (r != rate || c != ch) return@decodeRaw true // format changed mid-file: skip the odd part
                var i = 0
                while (i < sh.size) {
                    val n = minOf(buf.size / 2, sh.size - i)
                    for (k in 0 until n) { val v = sh[i + k].toInt(); buf[2 * k] = v.toByte(); buf[2 * k + 1] = (v shr 8).toByte() }
                    out.write(buf, 0, n * 2); bytes += n * 2; i += n
                }
                true
            }
            check(rate > 0)
            out.seek(0); out.write(header(rate, ch, bytes))
        }
        true
    }.getOrElse { dst.delete(); false }

    fun header(rate: Int, ch: Int, dataBytes: Long): ByteArray {
        val b = java.nio.ByteBuffer.allocate(44).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        b.put("RIFF".toByteArray()); b.putInt((36 + dataBytes).toInt()); b.put("WAVE".toByteArray())
        b.put("fmt ".toByteArray()); b.putInt(16); b.putShort(1); b.putShort(ch.toShort()); b.putInt(rate)
        b.putInt(rate * ch * 2); b.putShort((ch * 2).toShort()); b.putShort(16)
        b.put("data".toByteArray()); b.putInt(dataBytes.toInt())
        return b.array()
    }
}
