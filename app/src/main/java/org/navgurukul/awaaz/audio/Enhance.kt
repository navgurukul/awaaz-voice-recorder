package org.navgurukul.awaaz.audio

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * "Clean sound": the filters that turn a phone recording into something pleasant to listen to.
 * Everything here works on 48 kHz mono float samples in 16-bit scale (-32768..32767) and has no Android code,
 * so it is unit-tested on the computer. The noise step itself (RNNoise) lives in [RnNoise].
 *
 *   decode → 48 kHz mono → noise (RNNoise) → hum notches → voice EQ → compressor ─┐ pass 1, measures loudness
 *                                                                              temp PCM
 *   temp PCM → make-up gain to target loudness → peak limiter → AAC .m4a  ────────┘ pass 2
 */
data class CleanOptions(
    /** 0 off, 1 low, 2 medium, 3 high. How much of the de-noised signal replaces the original. */
    val noise: Int = 2,
    val hum: Boolean = true,
    val voice: Boolean = true,
    val level: Boolean = true,
) {
    val noiseMix: Float get() = when (noise) { 0 -> 0f; 1 -> 0.6f; 2 -> 0.85f; else -> 1f }
}

const val CLEAN_RATE = 48_000

/** One second-order IIR filter (RBJ "Audio EQ cookbook"), direct form I. */
class Biquad private constructor(
    private val b0: Double, private val b1: Double, private val b2: Double,
    private val a1: Double, private val a2: Double,
) {
    private var x1 = 0.0; private var x2 = 0.0; private var y1 = 0.0; private var y2 = 0.0

    fun process(x: Float): Float {
        val y = b0 * x + b1 * x1 + b2 * x2 - a1 * y1 - a2 * y2
        x2 = x1; x1 = x.toDouble(); y2 = y1; y1 = y
        return y.toFloat()
    }

    /** Gain (linear) of this filter at [hz], from the transfer function; used by tests. */
    fun gainAt(hz: Double, rate: Int = CLEAN_RATE): Double {
        val w = 2 * PI * hz / rate
        val cr = cos(w); val ci = -sin(w); val c2r = cos(2 * w); val c2i = -sin(2 * w)
        val nr = b0 + b1 * cr + b2 * c2r; val ni = b1 * ci + b2 * c2i
        val dr = 1 + a1 * cr + a2 * c2r; val di = a1 * ci + a2 * c2i
        return sqrt((nr * nr + ni * ni) / (dr * dr + di * di))
    }

    companion object {
        private fun make(b0: Double, b1: Double, b2: Double, a0: Double, a1: Double, a2: Double) =
            Biquad(b0 / a0, b1 / a0, b2 / a0, a1 / a0, a2 / a0)

        fun highPass(hz: Double, q: Double = 0.707, rate: Int = CLEAN_RATE): Biquad {
            val w = 2 * PI * hz / rate; val c = cos(w); val al = sin(w) / (2 * q)
            return make((1 + c) / 2, -(1 + c), (1 + c) / 2, 1 + al, -2 * c, 1 - al)
        }

        fun notch(hz: Double, q: Double = 30.0, rate: Int = CLEAN_RATE): Biquad {
            val w = 2 * PI * hz / rate; val c = cos(w); val al = sin(w) / (2 * q)
            return make(1.0, -2 * c, 1.0, 1 + al, -2 * c, 1 - al)
        }

        fun peak(hz: Double, db: Double, q: Double = 1.0, rate: Int = CLEAN_RATE): Biquad {
            val a = 10.0.pow(db / 40); val w = 2 * PI * hz / rate; val c = cos(w); val al = sin(w) / (2 * q)
            return make(1 + al * a, -2 * c, 1 - al * a, 1 + al / a, -2 * c, 1 - al / a)
        }
    }
}

/** Removes 50 Hz mains hum (Indian wiring) and its first harmonics with narrow notches. */
class HumRemover(base: Double = 50.0, harmonics: Int = 4) {
    private val notches = (1..harmonics).map { Biquad.notch(base * it, q = 30.0) }
    fun process(x: Float): Float { var y = x; for (n in notches) y = n.process(y); return y }
}

/** Voice EQ: cut rumble below 80 Hz, a gentle lift at 3 kHz so consonants are clearer. */
class VoiceEq {
    private val hp = Biquad.highPass(80.0)
    private val presence = Biquad.peak(3000.0, 3.0, q = 0.9)
    fun process(x: Float): Float = presence.process(hp.process(x))
}

/** Gentle compressor (RMS detector): brings loud and soft voices closer together. */
class Compressor(
    private val thresholdDb: Double = -26.0,
    private val ratio: Double = 3.0,
    attackMs: Double = 10.0,
    releaseMs: Double = 200.0,
    rate: Int = CLEAN_RATE,
) {
    private val att = kotlin.math.exp(-1.0 / (attackMs * rate / 1000))
    private val rel = kotlin.math.exp(-1.0 / (releaseMs * rate / 1000))
    private var env = 0.0 // mean square, 0..1 scale

    fun process(x: Float): Float {
        val s = x / 32768.0
        val sq = s * s
        env = if (sq > env) att * env + (1 - att) * sq else rel * env + (1 - rel) * sq
        val db = 10 * log10(env + 1e-12)
        if (db <= thresholdDb) return x
        val reduceDb = (db - thresholdDb) * (1 - 1 / ratio)
        return (x * 10.0.pow(-reduceDb / 20)).toFloat()
    }
}

/**
 * Measures speech loudness the way loudness meters do (400 ms blocks, quiet blocks gated out), without the
 * K-weighting filter: close enough for speech. Returns the gain that brings it to [targetDb] dBFS RMS.
 */
class Loudness(private val rate: Int = CLEAN_RATE) {
    private val block = rate * 4 / 10
    private var acc = 0.0; private var n = 0
    private val blocks = ArrayList<Double>() // mean square per block, 0..1 scale

    fun add(x: Float) {
        val s = x / 32768.0; acc += s * s
        if (++n == block) { blocks += acc / n; acc = 0.0; n = 0 }
    }

    /** Loudness in dBFS RMS, or null if there is nothing but silence. */
    fun levelDb(): Double? {
        val all = blocks + if (n > rate / 10) listOf(acc / n) else emptyList()
        val loud = all.filter { 10 * log10(it + 1e-12) > ABS_GATE }
        if (loud.isEmpty()) return null
        val rel = 10 * log10(loud.average()) - 10
        val kept = loud.filter { 10 * log10(it) > rel }
        return 10 * log10(kept.average())
    }

    fun gainTo(targetDb: Double = -18.0, maxUpDb: Double = 20.0, maxDownDb: Double = 10.0): Float {
        val l = levelDb() ?: return 1f
        val db = (targetDb - l).coerceIn(-maxDownDb, maxUpDb)
        return 10.0.pow(db / 20).toFloat()
    }

    companion object { private const val ABS_GATE = -60.0 }
}

/**
 * Peak limiter with instant attack: no output sample is ever above [ceiling] (no clipping), and the gain comes
 * back up slowly so it isn't heard pumping.
 */
class Limiter(private val ceiling: Float = 29_000f, releaseMs: Double = 80.0, rate: Int = CLEAN_RATE) {
    private val rel = kotlin.math.exp(-1.0 / (releaseMs * rate / 1000)).toFloat()
    private var g = 1f
    fun process(x: Float): Float {
        val target = if (abs(x) > ceiling) ceiling / abs(x) else 1f
        // Drop at once when needed; otherwise ease back up towards the target (never past it, so never above ceiling).
        g = if (target < g) target else rel * g + (1 - rel) * target
        return x * g
    }
}

/**
 * Streaming resampler to 48 kHz mono by linear interpolation. Good enough for speech going up from 44.1 kHz
 * (phone recordings) or 16 kHz (some WhatsApp notes); phones rarely give us more than 48 kHz.
 */
class To48k(private val inRate: Int, private val channels: Int) {
    private val step = inRate.toDouble() / CLEAN_RATE // input frames per output sample
    private var pos = 0.0 // position of the next output sample, relative to [prev]
    private var prev = 0f
    private var started = false

    fun process(pcm: ShortArray, len: Int = pcm.size): FloatArray {
        val frames = len / channels
        val out = FloatArray(((frames + 1) / step).toInt() + 2)
        var n = 0
        for (f in 0 until frames) {
            var s = 0f
            for (c in 0 until channels) s += pcm[f * channels + c]
            val cur = s / channels
            if (!started) { prev = cur; started = true; continue }
            // Output samples falling between prev (at 0) and cur (at 1).
            while (pos < 1.0) {
                out[n++] = (prev + (cur - prev) * pos).toFloat()
                pos += step
            }
            pos -= 1.0
            prev = cur
        }
        return out.copyOf(n)
    }
}
