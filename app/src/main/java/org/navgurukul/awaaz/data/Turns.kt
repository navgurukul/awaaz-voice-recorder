package org.navgurukul.awaaz.data

/** One stretch of one person talking, from speaker diarization. */
data class Turn(val startMs: Long, val endMs: Long, val speaker: Int)

/** Pure helpers to put speaker turns onto transcript lines. Tested. */
object Turns {
    /**
     * Gives each line the speaker who talks most during it (or the nearest one, for a line in a gap).
     * Speakers are renumbered in order of first appearance, so "Speaker 1" is whoever talks first.
     * Lines after [uptoMs] (beyond what was analysed) are left unlabelled.
     */
    fun assign(segs: List<Segment>, turns: List<Turn>, uptoMs: Long = Long.MAX_VALUE): List<Segment> {
        if (turns.isEmpty()) return segs.map { it.copy(speaker = -1) }
        val raw = segs.map { s ->
            if (s.startMs >= uptoMs) return@map -1
            val end = maxOf(s.endMs, s.startMs + 1)
            val overlap = HashMap<Int, Long>()
            for (t in turns) {
                val o = minOf(end, t.endMs) - maxOf(s.startMs, t.startMs)
                if (o > 0) overlap[t.speaker] = (overlap[t.speaker] ?: 0) + o
            }
            overlap.maxByOrNull { it.value }?.key ?: run {
                val mid = (s.startMs + end) / 2
                turns.minBy { t -> if (mid < t.startMs) t.startMs - mid else if (mid > t.endMs) mid - t.endMs else 0 }.speaker
            }
        }
        val order = LinkedHashMap<Int, Int>()
        raw.forEach { k -> if (k >= 0 && k !in order) order[k] = order.size }
        return segs.mapIndexed { i, s -> s.copy(speaker = raw[i].let { if (it >= 0) order.getValue(it) else -1 }) }
    }
}
