package org.navgurukul.awaaz.data

import kotlin.math.sqrt

/**
 * Keeps one voice print per person across a long recording, so speaker labels can run part by part.
 * Each part is labelled on its own (its people numbered 0, 1, ...); [place] then says which person from earlier
 * parts a voice belongs to, or adds a new person. Pure, tested.
 *
 * [max]: how many people the listener said there are, or 0 if not known. Once that many are known, every new voice
 * goes to the closest of them. [match]: cosine similarity at which two voice prints count as the same person.
 */
class VoiceBook(private val max: Int = 0, private val match: Float = MATCH) {
    private val sums = mutableListOf<FloatArray>()

    val size get() = sums.size

    /** Which person [print] belongs to (0-based, in order first heard). Null print: the person heard most so far. */
    fun place(print: FloatArray?): Int {
        if (print == null) return if (sums.isEmpty()) add(null) else 0
        val u = unit(print)
        var best = -1
        var bestSim = -2f
        sums.forEachIndexed { i, v -> val s = dot(unit(v), u); if (s > bestSim) { bestSim = s; best = i } }
        if (best < 0 || (bestSim < match && (max <= 0 || sums.size < max))) return add(u)
        val v = sums[best]
        if (v.size != u.size) sums[best] = u.copyOf() // a person first heard with no print
        else for (k in u.indices) v[k] += u[k]
        return best
    }

    private fun add(u: FloatArray?): Int {
        sums.add(u?.copyOf() ?: FloatArray(0))
        return sums.size - 1
    }

    /** For saving between runs: the running sums, and back. */
    fun save(): List<FloatArray> = sums.map { it.copyOf() }
    fun restore(saved: List<FloatArray>) { sums.clear(); saved.forEach { sums.add(it.copyOf()) } }

    companion object {
        /** CAM++ voice prints: the same person usually scores above 0.5, two people below 0.3. */
        const val MATCH = 0.45f

        fun dot(a: FloatArray, b: FloatArray): Float {
            if (a.size != b.size) return -1f
            var s = 0f
            for (i in a.indices) s += a[i] * b[i]
            return s
        }

        fun unit(a: FloatArray): FloatArray {
            val n = sqrt(dot(a, a)).takeIf { it > 0f } ?: return a.copyOf()
            return FloatArray(a.size) { a[it] / n }
        }
    }
}
