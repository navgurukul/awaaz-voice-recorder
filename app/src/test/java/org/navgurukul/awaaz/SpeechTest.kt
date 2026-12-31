package org.navgurukul.awaaz

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.navgurukul.awaaz.transcribe.Guess
import org.navgurukul.awaaz.transcribe.Languages
import org.navgurukul.awaaz.transcribe.Languages.Choice
import org.navgurukul.awaaz.transcribe.LineMaker
import org.navgurukul.awaaz.transcribe.LiveText
import org.navgurukul.awaaz.transcribe.SpeechModel
import org.navgurukul.awaaz.transcribe.Word

/** Choosing the language and its pack, and turning TinyASR's words into lines. */
class SpeechTest {
    private fun pick(seconds: Double, last: String?, vararg g: Guess) = Languages.choose(seconds, last, "en") { g.toList() }

    @Test fun aSureAnswerWins() = assertEquals(Choice("ta", true), pick(12.0, "hi", Guess("ta", 0.7f), Guess("ml", 0.2f)))

    @Test fun littleSpeechNeedsAFirmerAnswer() {
        // The whole of it is asked first (0.6 is enough there), then the shorter windows.
        assertEquals(Choice("hi", false), Languages.choose(2.5, "hi", "en") { listOf(Guess("mr", 0.3f)) })
        assertEquals(Choice("mr", true), Languages.choose(2.5, "hi", "en") { s -> listOf(Guess("mr", if (s == 1.0) 0.9f else 0.3f)) })
    }

    @Test fun anUnsureAnswerReplacesTheLastLanguageOnlyWhenLikely() {
        assertEquals(Choice("te", false), pick(8.0, "hi", Guess("te", 0.45f)))
        assertEquals(Choice("hi", false), pick(8.0, "hi", Guess("te", 0.39f)))
        assertEquals(Choice("te", false), pick(8.0, null, Guess("te", 0.2f)))  // nothing better is known
        assertEquals(Choice("en", false), pick(8.0, null, Guess("te", 0.05f))) // the phone's language
    }

    @Test fun silenceAndUnknownLanguagesFallBack() {
        assertEquals(Choice("bn", false), pick(0.2, "bn", Guess("ta", 0.99f)))
        assertEquals(Choice("bn", false), pick(20.0, "bn", Guess("other", 0.95f)))
    }

    @Test fun phoneLanguages() {
        assertEquals("mr", Languages.ofPhone(listOf("fr-FR", "mr-IN", "en-IN")))
        assertEquals("hi", Languages.ofPhone(listOf("fr-FR")))
    }

    @Test fun everyLanguageHasExactlyOnePack() {
        for (l in Languages.codes) assertEquals(l, 1, SpeechModel.speech.count { l in it.langs })
        assertEquals(Languages.codes.toSet(), SpeechModel.speech.flatMap { it.langs }.toSet())
        assertEquals(SpeechModel.NORTH, SpeechModel.of("hi-Deva"))
        assertTrue(SpeechModel.entries.all { it.sha256.length == 64 })
    }

    @Test fun linesEndWithSentencesPausesAndLength() {
        val m = LineMaker(10_000)
        m.add(listOf(Word("आज", 0.0, 0.3), Word("हम", 0.4, 0.6), Word("पढ़ेंगे।", 0.7, 1.2), Word("Dr.", 1.3, 1.5), Word("rao", 1.6, 1.9)))
        m.add(listOf(Word("came", 4.0, 4.2)))
        assertTrue(m.open)
        m.end()
        assertEquals(listOf("आज हम पढ़ेंगे।", "Dr. rao", "Came"), m.lines.map { it.text })
        assertEquals(listOf(10_000L, 11_300L, 14_000L), m.lines.map { it.startMs })
        assertEquals(11_200L, m.lines[0].endMs)
        val long = LineMaker(0, maxWords = 5).apply { add((0 until 12).map { Word("w", it * 0.1, it * 0.1 + 0.05) }); end() }
        assertEquals(3, long.lines.size)
    }

    @Test fun liveWordsSettle() {
        val t = LiveText()
        t.apply("""[{"type":"partial","open":[{"text":"namaste"}],"tail":[{"text":"du"}]}]""")
        assertEquals("" to "namaste du", t.text to t.open)
        t.apply("""[{"type":"commit","words":[{"text":"Namaste","start":0,"end":1},{"text":"duniya."}]},{"type":"eou","at":1,"p":0.9}]""")
        assertEquals("Namaste duniya." to "", t.text to t.open)
    }
}
