package org.navgurukul.awaaz.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

class EnhanceTest {
    private fun sine(hz: Double, amp: Double, n: Int) = FloatArray(n) { (amp * sin(2 * PI * hz * it / CLEAN_RATE)).toFloat() }
    private fun rms(x: FloatArray, from: Int = 0) = sqrt(x.drop(from).sumOf { it.toDouble() * it } / (x.size - from))

    @Test fun highPassCutsRumbleKeepsVoice() {
        val hp = Biquad.highPass(80.0)
        assertTrue(hp.gainAt(20.0) < 0.1)
        assertEquals(1.0, hp.gainAt(1000.0), 0.01)
    }

    @Test fun humNotchesRemove50HzButNotSpeech() {
        val hum = HumRemover()
        val out = sine(50.0, 8000.0, CLEAN_RATE * 2).map { hum.process(it) }.toFloatArray()
        assertTrue("50 Hz left: ${rms(out, CLEAN_RATE)}", rms(out, CLEAN_RATE) < 8000 / sqrt(2.0) * 0.05)
        val hum2 = HumRemover()
        val voice = sine(440.0, 8000.0, CLEAN_RATE).map { hum2.process(it) }.toFloatArray()
        assertEquals(8000 / sqrt(2.0), rms(voice, CLEAN_RATE / 2), 8000 * 0.03)
    }

    @Test fun presenceLiftIsAboutThreeDb() {
        val eq = Biquad.peak(3000.0, 3.0, q = 0.9)
        assertEquals(3.0, 20 * log10(eq.gainAt(3000.0)), 0.1)
        assertEquals(0.0, 20 * log10(eq.gainAt(200.0)), 0.3)
    }

    @Test fun limiterNeverGoesAboveCeiling() {
        val lim = Limiter(ceiling = 29_000f)
        val r = Random(1)
        repeat(200_000) {
            val x = (r.nextDouble(-1.0, 1.0) * if (it % 1000 < 50) 90_000 else 10_000).toFloat()
            assertTrue(abs(lim.process(x)) <= 29_000.5f)
        }
    }

    @Test fun limiterLeavesQuietSoundAlone() {
        val lim = Limiter()
        sine(300.0, 5000.0, 10_000).forEach { assertEquals(it, lim.process(it), 0.01f) }
    }

    @Test fun loudnessBringsQuietSpeechToTarget() {
        val l = Loudness()
        val x = sine(300.0, 1000.0, CLEAN_RATE * 5)
        x.forEach { l.add(it) }
        val g = l.gainTo(-18.0)
        val after = 20 * log10(rms(x) * g / 32768)
        assertEquals(-18.0, after, 1.0)
    }

    @Test fun loudnessCapsGainOnNearSilence() {
        val l = Loudness()
        sine(300.0, 5.0, CLEAN_RATE * 3).forEach { l.add(it) } // about -76 dBFS: below the gate
        assertEquals(1f, l.gainTo(), 0f)
        val l2 = Loudness()
        sine(300.0, 60.0, CLEAN_RATE * 3).forEach { l2.add(it) } // about -58 dBFS: would need 40 dB
        assertEquals(10f, l2.gainTo(maxUpDb = 20.0), 0.01f)
    }

    @Test fun compressorTamesLoudPartsOnly() {
        val quiet = Compressor(); val loud = Compressor()
        val q = sine(300.0, 800.0, CLEAN_RATE).map { quiet.process(it) }.toFloatArray()
        val l = sine(300.0, 20_000.0, CLEAN_RATE).map { loud.process(it) }.toFloatArray()
        assertEquals(800 / sqrt(2.0), rms(q, CLEAN_RATE / 2), 10.0)
        assertTrue(rms(l, CLEAN_RATE / 2) < 20_000 / sqrt(2.0) * 0.6)
    }

    @Test fun resampleKeepsDurationAndTone() {
        val inRate = 44_100
        val pcm = ShortArray(inRate) { (8000 * sin(2 * PI * 440 * it / inRate)).toInt().toShort() }
        val r = To48k(inRate, 1)
        val out = (0 until 10).flatMap { b -> r.process(pcm.copyOfRange(b * 4410, (b + 1) * 4410)).toList() }
        assertEquals(CLEAN_RATE.toDouble(), out.size.toDouble(), 3.0)
        assertEquals(8000 / sqrt(2.0), rms(out.toFloatArray()), 80.0)
    }

    @Test fun resampleMixesStereoToMono() {
        val r = To48k(48_000, 2)
        val out = r.process(ShortArray(2000) { if (it % 2 == 0) 1000 else 3000 })
        assertTrue(out.isNotEmpty())
        out.forEach { assertEquals(2000f, it, 0.5f) }
    }

    @Test fun noiseStrengthMix() {
        assertEquals(0f, CleanOptions(noise = 0).noiseMix)
        assertEquals(1f, CleanOptions(noise = 3).noiseMix)
        assertTrue(CleanOptions(noise = 1).noiseMix < CleanOptions(noise = 2).noiseMix)
    }
}
