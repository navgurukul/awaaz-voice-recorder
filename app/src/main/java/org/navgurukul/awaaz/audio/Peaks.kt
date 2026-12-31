package org.navgurukul.awaaz.audio

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * The waveform picture for the player: the loudest sample in each of [bins] equal slices of the recording, 0..1
 * (square-rooted so quiet speech still shows). Kept in [cacheDir] so a long recording is only read once.
 */
object Peaks {
    fun of(file: File, cacheDir: File, bins: Int = 96, go: () -> Boolean = { true }): FloatArray? {
        val cache = File(cacheDir, "peaks/${file.name}.${file.length()}.$bins")
        runCatching { if (cache.exists()) return read(cache, bins) }
        val dur = Audio.durationMs(file).coerceAtLeast(1)
        val out = FloatArray(bins)
        var stopped = false
        Audio.decode16k(file) { pcm, ms ->
            for (i in pcm.indices) {
                val k = (((ms + i * 1000L / 16000) * bins) / dur).toInt().coerceIn(0, bins - 1)
                val v = abs(pcm[i].toInt()) / 32768f
                if (v > out[k]) out[k] = v
            }
            go().also { if (!it) stopped = true }
        }
        if (stopped) return null
        scale(out)
        runCatching {
            cache.parentFile?.mkdirs()
            DataOutputStream(cache.outputStream().buffered()).use { o -> out.forEach { o.writeFloat(it) } }
        }
        return out
    }

    /** Loudest slice to 1, square root for the rest. Pure, so it is tested. */
    fun scale(peaks: FloatArray) {
        val max = peaks.maxOrNull()?.takeIf { it > 0f } ?: return
        for (i in peaks.indices) peaks[i] = sqrt(peaks[i] / max)
    }

    private fun read(f: File, bins: Int) = DataInputStream(f.inputStream().buffered()).use { i -> FloatArray(bins) { i.readFloat() } }
}
