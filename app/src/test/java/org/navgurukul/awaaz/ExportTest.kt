package org.navgurukul.awaaz

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.navgurukul.awaaz.data.Export
import org.navgurukul.awaaz.data.Segment

class ExportTest {
    private val segs = listOf(Segment(1500, 4200, "Hello there."), Segment(5000, 5300, "Yes."), Segment(3_725_000, 3_727_000, "Late"))

    @Test fun srtHasNumbersCommasAndMinimumLength() {
        val srt = Export.srt(segs)
        assertTrue(srt.startsWith("1\n00:00:01,500 --> 00:00:04,200\nHello there.\n"))
        assertTrue(srt.contains("2\n00:00:05,000 --> 00:00:06,000\nYes.")) // shown for at least a second
        assertTrue(srt.contains("01:02:05,000 --> 01:02:07,000"))
    }

    @Test fun vttUsesDots() {
        val vtt = Export.vtt(segs)
        assertTrue(vtt.startsWith("WEBVTT\n\n00:00:01.500 --> 00:00:04.200\nHello there.\n"))
    }

    @Test fun timedTextStarsHighlights() {
        assertEquals("[0:01] Hello there.\n★ [0:05] Yes.\n[1:02:05] Late", Export.timedText(segs, setOf(5000L)))
    }

    @Test fun replaceCountsAndIgnoresCase() {
        assertEquals("Meet Rahul and rahul" to 0, Export.replaceAll("Meet Rahul and rahul", "", "x"))
        assertEquals("Meet Raahul and Raahul" to 2, Export.replaceAll("Meet Rahul and rahul", "rahul", "Raahul"))
        assertEquals("a+b" to 1, Export.replaceAll("a.b", ".", "+")) // not a pattern
    }

    @Test fun replaceInLinesKeepsTimes() {
        val (out, n) = Export.replaceInSegments(segs, "yes", "Haan")
        assertEquals(1, n); assertEquals(Segment(5000, 5300, "Haan."), out[1])
    }
}

class SpeakerTest {
    private val segs = listOf(
        org.navgurukul.awaaz.data.Segment(0, 2000, "Hello."), org.navgurukul.awaaz.data.Segment(2100, 4000, "Hi, how are you?"),
        org.navgurukul.awaaz.data.Segment(4200, 6000, "Fine."), org.navgurukul.awaaz.data.Segment(9000, 9500, "Late line"),
    )

    @Test fun linesGetTheSpeakerWhoTalksMostRenumberedByFirstAppearance() {
        val turns = listOf(
            org.navgurukul.awaaz.data.Turn(0, 2050, 3), org.navgurukul.awaaz.data.Turn(2050, 4100, 1),
            org.navgurukul.awaaz.data.Turn(4100, 6000, 3),
        )
        val out = org.navgurukul.awaaz.data.Turns.assign(segs, turns)
        assertEquals(listOf(0, 1, 0, 0), out.map { it.speaker }) // last line is in a gap: nearest turn
        assertEquals(listOf(0, 1, 0, -1), org.navgurukul.awaaz.data.Turns.assign(segs, turns, uptoMs = 8000).map { it.speaker })
    }

    @Test fun exportsCarryNames() {
        val l = org.navgurukul.awaaz.data.Turns.assign(segs.take(3), listOf(
            org.navgurukul.awaaz.data.Turn(0, 2050, 0), org.navgurukul.awaaz.data.Turn(2050, 4100, 1), org.navgurukul.awaaz.data.Turn(4100, 6000, 0)))
        val name = { k: Int -> if (k == 0) "Asha" else "Ravi" }
        assertEquals("Asha: Hello.\n\nRavi: Hi, how are you?\n\nAsha: Fine.", Export.dialogue(l, name))
        assertTrue(Export.srt(l, name).contains("Ravi: Hi, how are you?"))
        assertTrue(Export.vtt(l, name).contains("<v Asha>Hello."))
        assertEquals("[0:00] Asha: Hello.", Export.timedText(l.take(1), name = name))
    }

    @Test fun speakerSurvivesJson() {
        val r = org.navgurukul.awaaz.data.Recording("r1", "t", 0, segments = listOf(segs[0].copy(speaker = 2)), speakerNames = listOf("", "", "Asha"))
        val back = org.navgurukul.awaaz.data.Recording.fromJson(r.toJson())
        assertEquals(2, back.segments[0].speaker); assertEquals("Asha", back.speakerNames[2])
        assertEquals(-1, org.navgurukul.awaaz.data.Recording.fromJson(r.copy(segments = listOf(segs[0])).toJson()).segments[0].speaker)
    }
}
