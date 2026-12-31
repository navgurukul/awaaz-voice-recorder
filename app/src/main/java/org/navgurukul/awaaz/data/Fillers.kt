package org.navgurukul.awaaz.data

/**
 * Removes filler sounds ("um", "uh", "hmm", "अं", "हम्म") from transcript text, tidying the commas and capitals
 * around them. Only whole words that are nothing but a filler sound go; real words that look alike ("hum", "हम",
 * "हूँ", "अम्मा") stay. The audio is not touched. Pure, so it is tested.
 */
object Fillers {
    private val english = Regex("u+m+|u+h+|u+h+m+|e+r+m+|h+m+|m{2,}|a+h{2,}")
    private val hindi = setOf("अं", "अंअं", "उं", "उम्म", "उम्मम", "हम्म", "हम्मम", "हम्ममम", "हुम्म", "अम्म")
    private const val EDGE = ",.!?;:…\"'“”‘’()-–—।"
    private val sentenceEnd = Regex("[.!?…।]+$")

    fun isFiller(word: String): Boolean {
        val core = word.trim { it in EDGE }
        if (core.isEmpty()) return false
        return english.matches(core.lowercase()) || core in hindi
    }

    /** [text] without fillers, and how many were taken out. Line breaks stay. */
    fun remove(text: String): Pair<String, Int> {
        var count = 0
        val out = text.split('\n').joinToString("\n") { line ->
            val (l, n) = removeInLine(line); count += n; l
        }
        return out to count
    }

    /** Fillers out of every line; lines left empty are dropped. Times, speakers and the rest stay. */
    fun removeInSegments(segs: List<Segment>): Pair<List<Segment>, Int> {
        var count = 0
        val out = segs.mapNotNull { s ->
            val (t, n) = removeInLine(s.text); count += n
            if (n > 0 && t.isBlank()) null else s.copy(text = t)
        }
        return out to count
    }

    private fun removeInLine(line: String): Pair<String, Int> {
        val words = line.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (words.none { isFiller(it) }) return line to 0
        val kept = ArrayList<String>()
        var n = 0
        var capitalNext = false
        for (w in words) {
            if (isFiller(w)) {
                n++
                val startsSentence = kept.isEmpty() || sentenceEnd.containsMatchIn(kept.last())
                val end = sentenceEnd.find(w.trimEnd { it in "\"'”’)" })?.value
                if (end != null && kept.isNotEmpty() && !sentenceEnd.containsMatchIn(kept.last())) {
                    // "so, um." -> "so."
                    kept[kept.size - 1] = kept.last().trimEnd(',', ';', ':') + end
                }
                // "Um, so we" -> "So we", but only where a sentence started and the next word would have been lower case.
                if (startsSentence && w.firstOrNull()?.isUpperCase() == true) capitalNext = true
                continue
            }
            kept += if (capitalNext && w.first().isLowerCase()) w.replaceFirstChar { it.uppercaseChar() } else w
            capitalNext = false
        }
        // A comma left hanging at the end of the line ("I think, um") goes too.
        if (kept.isNotEmpty() && n > 0) kept[kept.size - 1] = kept.last().trimEnd(',', ';')
        return kept.joinToString(" ") to n
    }
}
