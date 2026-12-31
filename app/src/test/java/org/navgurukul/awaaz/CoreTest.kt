package org.navgurukul.awaaz

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.navgurukul.awaaz.audio.Resampler
import org.navgurukul.awaaz.data.Kind
import org.navgurukul.awaaz.data.Recording
import org.navgurukul.awaaz.data.Segment
import org.navgurukul.awaaz.data.TranscriptState
import org.navgurukul.awaaz.data.search
import org.navgurukul.awaaz.data.snippet
import org.navgurukul.awaaz.ui.fileNameFor
import kotlin.math.PI
import kotlin.math.sin

class CoreTest {
    private val rec = Recording(
        id = "r1", title = "Class 7 science", createdAt = 1L, durationMs = 65_000, audioFile = "r1.m4a", lang = "hi",
        transcript = TranscriptState.DONE,
        segments = listOf(Segment(0, 2_000, "आज हम पौधों के बारे में"), Segment(2_500, 5_000, "photosynthesis पढ़ेंगे")),
    )

    @Test fun jsonRoundTripKeepsEverything() {
        val back = Recording.fromJson(org.json.JSONObject(rec.toJson().toString()))
        assertEquals(rec, back)
        val note = Recording("r2", "Note", 2L, kind = Kind.NOTE, editedText = "hello\nworld")
        assertEquals(note, Recording.fromJson(org.json.JSONObject(note.toJson().toString())))
    }

    @Test fun oldOrPartialJsonStillLoads() {
        val r = Recording.fromJson(org.json.JSONObject("""{"id":"r9","createdAt":5}"""))
        assertEquals("r9", r.id); assertEquals(Kind.AUDIO, r.kind); assertEquals(TranscriptState.NONE, r.transcript)
        assertEquals(null, r.audioFile); assertEquals(null, r.editedText)
    }

    @Test fun editedTextWinsOverSegments() {
        assertEquals("आज हम पौधों के बारे में\nphotosynthesis पढ़ेंगे", rec.text)
        assertEquals("fixed", rec.copy(editedText = "fixed").text)
    }

    @Test fun searchMatchesTitleAndTextInAnyCase() {
        val other = rec.copy(id = "r2", title = "Meeting", segments = listOf(Segment(0, 1, "budget for March")))
        val all = listOf(rec, other)
        assertEquals(listOf(rec), all.search("science"))
        assertEquals(listOf(rec), all.search("पौधों"))
        assertEquals(listOf(other), all.search("BUDGET march"))
        assertEquals(all, all.search("  "))
        assertTrue(all.search("nothing here").isEmpty())
        assertTrue(other.snippet("march").contains("March"))
    }

    @Test fun resamplerMakes16kMonoWithRightLength() {
        val r = Resampler(48_000, 2)
        var total = 0
        repeat(10) { // 10 blocks of 4800 stereo frames = 1 s
            val pcm = ShortArray(9600) { i -> (10_000 * sin(2 * PI * 440 * (i / 2) / 48_000.0)).toInt().toShort() }
            total += r.process(pcm).size
        }
        assertTrue("got $total", total in 15_990..16_010)
    }

    @Test fun resamplerAveragesChannels() {
        val out = Resampler(16_000, 2).process(shortArrayOf(1000, 3000, 1000, 3000))
        assertEquals(listOf<Short>(2000, 2000), out.toList())
    }

    @Test fun safeFileNames() {
        assertEquals("a b c.m4a", fileNameFor("a/b:c", "m4a"))
        assertEquals("Awaaz.pdf", fileNameFor("   ", "pdf"))
        assertEquals("क्लास 7.m4a", fileNameFor("क्लास 7", "m4a"))
    }
}

class LevelTest {
    private fun tone(amp: Int, n: Int = 1600) = ShortArray(n) { (amp * kotlin.math.sin(it / 5.0)).toInt().toShort() }
    private fun rms(a: ShortArray) = kotlin.math.sqrt(a.sumOf { it.toDouble() * it } / a.size)

    @Test fun quietSpeechIsBroughtUp() {
        val n = org.navgurukul.awaaz.audio.LevelNormalizer()
        val out = n.process(tone(300))
        assertTrue("rms ${rms(out)}", rms(out) in 2500.0..3500.0)
    }

    @Test fun loudSpeechIsLeftAlone() {
        val loud = tone(10_000)
        assertTrue(org.navgurukul.awaaz.audio.LevelNormalizer().process(loud).contentEquals(loud))
    }

    @Test fun silenceIsNotBlownUp() {
        val n = org.navgurukul.awaaz.audio.LevelNormalizer()
        val hiss = tone(20)
        assertTrue(n.process(hiss).contentEquals(hiss))
    }
}
