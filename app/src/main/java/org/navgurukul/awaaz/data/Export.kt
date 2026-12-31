package org.navgurukul.awaaz.data

/** Text formats for sharing a transcript: subtitles (SRT, WebVTT) and plain text with times. Pure, so it is tested. */
object Export {
    private fun stamp(ms: Long, sep: Char): String {
        val t = ms.coerceAtLeast(0)
        return "%02d:%02d:%02d%c%03d".format(t / 3_600_000, t / 60_000 % 60, t / 1000 % 60, sep, t % 1000)
    }

    /** A line shows until the next one starts (at most 7 s), never for less than a second. */
    private fun ends(segs: List<Segment>): List<Long> = segs.mapIndexed { i, s ->
        val next = segs.getOrNull(i + 1)?.startMs ?: Long.MAX_VALUE
        maxOf(s.startMs + 1000, minOf(maxOf(s.endMs, s.startMs + 1000), next, s.startMs + 7000))
    }

    /** "Asha: " before a line whose speaker is known (when [name] gives a name for them). */
    private fun who(s: Segment, name: (Int) -> String?) = if (s.speaker >= 0) name(s.speaker)?.let { "$it: " }.orEmpty() else ""

    fun srt(segs: List<Segment>, name: (Int) -> String? = { null }): String {
        val e = ends(segs)
        return segs.mapIndexed { i, s -> "${i + 1}\n${stamp(s.startMs, ',')} --> ${stamp(e[i], ',')}\n${who(s, name)}${s.text.trim()}\n" }
            .joinToString("\n")
    }

    fun vtt(segs: List<Segment>, name: (Int) -> String? = { null }): String {
        val e = ends(segs)
        return "WEBVTT\n\n" + segs.mapIndexed { i, s ->
            val v = if (s.speaker >= 0) name(s.speaker)?.let { "<v $it>" }.orEmpty() else ""
            "${stamp(s.startMs, '.')} --> ${stamp(e[i], '.')}\n$v${s.text.trim()}\n"
        }
            .joinToString("\n")
    }

    /** "[0:05] text" lines; highlighted lines get a star, so they stand out in WhatsApp or email. */
    fun timedText(segs: List<Segment>, highlights: Set<Long> = emptySet(), name: (Int) -> String? = { null }): String = segs.joinToString("\n") { s ->
        val t = s.startMs / 1000
        val time = if (t >= 3600) "%d:%02d:%02d".format(t / 3600, t / 60 % 60, t % 60) else "%d:%02d".format(t / 60, t % 60)
        (if (s.startMs in highlights) "★ " else "") + "[$time] ${who(s, name)}${s.text.trim()}"
    }

    /** A conversation: each person's lines together under their name, a blank line when the speaker changes. */
    fun dialogue(segs: List<Segment>, name: (Int) -> String): String {
        val sb = StringBuilder(); var last = Int.MIN_VALUE
        for (s in segs) {
            val t = s.text.trim(); if (t.isEmpty()) continue
            if (s.speaker != last) {
                if (sb.isNotEmpty()) sb.append("\n\n")
                if (s.speaker >= 0) sb.append(name(s.speaker)).append(": ")
                last = s.speaker
            } else sb.append(' ')
            sb.append(t)
        }
        return sb.toString()
    }

    /** Replaces every [find] in [text]; returns the new text and how many were replaced. */
    fun replaceAll(text: String, find: String, with: String, ignoreCase: Boolean = true): Pair<String, Int> {
        if (find.isEmpty()) return text to 0
        var n = 0
        val out = Regex(Regex.escape(find), if (ignoreCase) setOf(RegexOption.IGNORE_CASE) else emptySet())
            .replace(text) { n++; with }
        return out to n
    }

    /** Find and replace across transcript lines (times stay); returns new lines and the count. */
    fun replaceInSegments(segs: List<Segment>, find: String, with: String, ignoreCase: Boolean = true): Pair<List<Segment>, Int> {
        var total = 0
        val out = segs.map { s -> val (t, n) = replaceAll(s.text, find, with, ignoreCase); total += n; s.copy(text = t) }
        return out to total
    }
}
