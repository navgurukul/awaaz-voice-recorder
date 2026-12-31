package org.navgurukul.awaaz.data

import kotlin.math.ln
import kotlin.math.sqrt

/**
 * Key lines: a short list of the transcript lines that carry most of what was said, picked on the phone with no
 * internet. Nothing is written or reworded; the lines are the speaker's own words, in time order, so each can be
 * played. Works the same for Hindi and English.
 *
 * How: each line becomes a weighted bag of its content words (common words dropped, rarer words count more). A line
 * scores by how much it shares with all the other lines, so lines about the recording's main topics rise. The top
 * lines are taken one by one, skipping any that repeat a line already taken.
 */
object KeyLines {
    /** Lines need at least this many content words to be picked: "Yes, okay." is never a key line. */
    private const val MIN_WORDS = 4
    /** A line this similar to one already picked is a repeat. */
    private const val SAME = 0.5
    private val word = Regex("[\\p{L}\\p{M}\\p{N}]+")

    /** How many to show: about one in ten lines, between 3 and 7. */
    fun howMany(lines: Int): Int = (lines / 10).coerceIn(3, 7)

    /** Indexes of the key lines in [segs], in time order; empty when there is too little text to choose from. */
    fun pick(segs: List<Segment>, max: Int = howMany(segs.size)): List<Int> {
        val words = segs.map { contentWords(it.text) }
        val eligible = words.indices.filter { words[it].size >= MIN_WORDS }
        if (eligible.size <= max) return emptyList()
        val df = HashMap<String, Int>()
        words.forEach { ws -> ws.toSet().forEach { df[it] = (df[it] ?: 0) + 1 } }
        val n = segs.size.toDouble()
        val vec = words.map { ws ->
            val tf = HashMap<String, Double>()
            ws.forEach { tf[it] = (tf[it] ?: 0.0) + 1 }
            for (k in tf.keys) tf[k] = tf.getValue(k) * ln(1 + n / df.getValue(k))
            val norm = sqrt(tf.values.sumOf { it * it })
            if (norm > 0) for (k in tf.keys) tf[k] = tf.getValue(k) / norm
            tf
        }
        val score = DoubleArray(segs.size)
        for (i in eligible) for (j in words.indices) if (i != j) score[i] += cos(vec[i], vec[j])
        val chosen = ArrayList<Int>()
        for (i in eligible.sortedByDescending { score[it] }) {
            if (score[i] <= 0) break
            if (chosen.any { cos(vec[i], vec[it]) >= SAME }) continue
            chosen += i
            if (chosen.size == max) break
        }
        return chosen.sorted()
    }

    fun contentWords(text: String): List<String> =
        word.findAll(text.lowercase()).map { it.value }.filter { it.length > 1 && it !in STOP && !Fillers.isFiller(it) }.toList()

    private fun cos(a: Map<String, Double>, b: Map<String, Double>): Double {
        val (small, big) = if (a.size <= b.size) a to b else b to a
        var s = 0.0
        for ((k, v) in small) big[k]?.let { s += v * it }
        return s
    }

    private val STOP = ("a an the and or but if then so of to in on at by for with from as is are was were be been being am i " +
        "you he she it we they me him her us them my your his its our their this that these those there here what which who " +
        "whom when where why how not no yes do does did done have has had will would can could should shall may might must " +
        "just also very really about into over out up down than too only same some such more most other any all each both " +
        "again once off now ok okay like well yeah oh get got go going gonna know think say said one let lets thing things " +
        "don isn doesn didn wasn aren won ll ve re " +
        "है हैं था थी थे हूँ हूं हो और या का की के को में से पर तक यह वह ये वो इस उस इन उन इसे उसे तो भी ही नहीं ना न कि जो जब " +
        "तब अब एक कुछ सब बहुत हम आप मैं तुम मुझे हमें उन्हें अपना अपने अपनी कर करना करते करती किया गया गई गए रहा रही रहे " +
        "लिए साथ फिर क्या क्यों कैसे कौन यहाँ वहाँ ऐसा वैसा होता होती होते सकते सकता जा जाता जाती हाँ हां जी अच्छा ठीक बस")
        .split(' ').filter { it.isNotEmpty() }.toSet()
}
