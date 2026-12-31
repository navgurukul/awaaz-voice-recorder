package org.navgurukul.awaaz.audio

import org.navgurukul.awaaz.data.Segment
import java.io.File

/**
 * Audio editing: keep a part (trim) or remove a part (cut). Never changes the original; [render] writes a new file.
 * Times are in ms.
 */
object Edit {
    /** The parts to keep, as [start, end) ranges in the original. */
    fun keepRanges(durationMs: Long, selStart: Long, selEnd: Long, removeSelection: Boolean): List<LongRange> {
        val a = selStart.coerceIn(0, durationMs); val b = selEnd.coerceIn(a, durationMs)
        return if (!removeSelection) listOf(a until b).filter { !it.isEmpty() }
        else listOf(0L until a, b until durationMs).filter { !it.isEmpty() }
    }

    /** Where original time [t] lands in the edited audio, or null if it was cut away. */
    fun mapTime(t: Long, keep: List<LongRange>): Long? {
        var before = 0L
        for (r in keep) {
            if (t in r) return before + (t - r.first)
            before += r.last + 1 - r.first
        }
        return null
    }

    fun lengthOf(keep: List<LongRange>) = keep.sumOf { it.last + 1 - it.first }

    /** Transcript lines moved to their new times; lines that start in a removed part are dropped. */
    fun shiftSegments(segs: List<Segment>, keep: List<LongRange>): List<Segment> = segs.mapNotNull { s ->
        val start = mapTime(s.startMs, keep) ?: return@mapNotNull null
        val end = mapTime(s.endMs, keep) ?: (start + (s.endMs - s.startMs)).coerceAtMost(lengthOf(keep))
        s.copy(startMs = start, endMs = end.coerceAtLeast(start))
    }

    fun shiftMarks(marks: List<Long>, keep: List<LongRange>) = marks.mapNotNull { mapTime(it, keep) }

    /** Merges overlapping or touching ranges and clamps them to the audio. */
    fun merge(ranges: List<LongRange>, durationMs: Long): List<LongRange> {
        val out = mutableListOf<LongRange>()
        for (r in ranges.map { it.first.coerceIn(0, durationMs) until (it.last + 1).coerceIn(0, durationMs) }
            .filter { !it.isEmpty() }.sortedBy { it.first }) {
            val last = out.lastOrNull()
            if (last != null && r.first <= last.last + 1) out[out.size - 1] = last.first until maxOf(last.last, r.last) + 1
            else out += r
        }
        return out
    }

    /** What to keep when the person picked [sel] parts: the parts themselves, or everything else. */
    fun keepFromSelection(durationMs: Long, sel: List<LongRange>, removeSelection: Boolean): List<LongRange> {
        val m = merge(sel, durationMs)
        if (!removeSelection) return m
        val out = mutableListOf<LongRange>(); var at = 0L
        for (r in m) { if (r.first > at) out += at until r.first; at = r.last + 1 }
        if (at < durationMs) out += at until durationMs
        return out
    }

    /**
     * The audio behind the chosen transcript lines. A line runs until the next line starts, so cutting a line also
     * takes the pause after it and keeping a line keeps its natural ending.
     */
    fun lineRanges(segs: List<Segment>, chosen: Set<Int>, durationMs: Long): List<LongRange> =
        merge(chosen.filter { it in segs.indices }.map { i ->
            segs[i].startMs until (segs.getOrNull(i + 1)?.startMs ?: durationMs).coerceAtLeast(segs[i].endMs)
        }, durationMs)

    /**
     * Shortens every pause longer than [minPauseMs] to [keepPauseMs], from per-frame loudness [rms] ([frameMs] each).
     * Quiet is anything 20 dB below the loud parts (the 95th percentile), so it adapts to each recording.
     * Returns what to keep; one range covering everything if nothing would change.
     */
    fun pauseKeepRanges(rms: FloatArray, frameMs: Int, durationMs: Long, minPauseMs: Long = 700, keepPauseMs: Long = 350): List<LongRange> {
        if (rms.isEmpty()) return listOf(0L until durationMs)
        val loud = rms.sorted()[(rms.size * 0.95).toInt().coerceAtMost(rms.size - 1)]
        val quiet = maxOf(loud * 0.1f, 1e-4f)
        val cuts = mutableListOf<LongRange>()
        var i = 0
        while (i < rms.size) {
            if (rms[i] >= quiet) { i++; continue }
            var j = i; while (j < rms.size && rms[j] < quiet) j++
            val a = i.toLong() * frameMs; val b = minOf(j.toLong() * frameMs, durationMs)
            if (b - a >= minPauseMs) cuts += (a + keepPauseMs / 2) until (b - keepPauseMs / 2)
            i = j
        }
        return keepFromSelection(durationMs, cuts, removeSelection = true)
    }

    /** Highest sample "Make louder" may reach: -1 dBFS, a little headroom for the AAC encoder. */
    const val LOUDER_CEILING = 29_000f

    /** "Make louder": the gain that brings the loudest sample ([peak], 0..1 of full scale) up to -1 dB, at most 8x. */
    fun louderGain(peak: Float): Float = (LOUDER_CEILING / 32768f / peak.coerceAtLeast(0.01f)).coerceIn(1f, 8f)

    /** One sample after gain: through [limiter] when there is one (louder), else unchanged. */
    fun louder(x: Float, limiter: Limiter?): Float = limiter?.process(x) ?: x

    /**
     * Decodes [src], keeps only [keep], and writes AAC 192 kbps 48 kHz mono to [dst]. Short fades (5 ms) at every
     * join so cuts don't click. [progress] gets 0..1; return false from it to stop.
     * With [gain] above 1 ("Make louder") a peak limiter holds every sample under -1 dB, so it never clips, even when
     * the loudest moment was measured a little low.
     */
    fun render(
        src: File, dst: File, keep: List<LongRange>, durationMs: Long,
        fadeMs: Int = 0, gain: Float = 1f, progress: (Float) -> Boolean,
    ) {
        val fade = CLEAN_RATE * 5 / 1000
        val total = lengthOf(keep) * CLEAN_RATE / 1000 // output samples
        val longFade = CLEAN_RATE.toLong() * fadeMs / 1000
        var written = 0L
        val limiter = if (gain > 1f) Limiter(ceiling = LOUDER_CEILING) else null
        var resampler: To48k? = null; var key = 0
        var n = 0L // output-rate samples seen in the original
        val buf = ShortArray(8192); var fill = 0
        AacWriter(dst, bitRate = 192_000).use { w ->
            Audio.decodeRaw(src) { sh, rate, ch, ms ->
                if (resampler == null || key != rate * 16 + ch) { resampler = To48k(rate, ch); key = rate * 16 + ch }
                for (x in resampler!!.process(sh)) {
                    val t = n * 1000 / CLEAN_RATE
                    val r = keep.firstOrNull { t in it }
                    if (r != null) {
                        val fromStart = n - r.first * CLEAN_RATE / 1000
                        val toEnd = (r.last + 1) * CLEAN_RATE / 1000 - n
                        var g = minOf(1f, fromStart.toFloat() / fade, toEnd.toFloat() / fade).coerceAtLeast(0f) * gain
                        if (longFade > 0) g *= minOf(1f, written.toFloat() / longFade, (total - written).toFloat() / longFade).coerceAtLeast(0f)
                        written++
                        buf[fill++] = louder(x * g, limiter).toInt().coerceIn(-32768, 32767).toShort()
                        if (fill == buf.size) { w.write(buf, fill); fill = 0 }
                    }
                    n++
                }
                progress((ms.toFloat() / durationMs.coerceAtLeast(1)).coerceIn(0f, 1f))
            }
            if (fill > 0) w.write(buf, fill)
            w.finish()
        }
    }
}
