package org.navgurukul.awaaz.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.navgurukul.awaaz.data.Segment

class EditTest {
    @Test fun trimKeepsOnlySelection() {
        assertEquals(listOf(2_000L until 5_000L), Edit.keepRanges(10_000, 2_000, 5_000, removeSelection = false))
    }

    @Test fun cutKeepsBothSides() {
        assertEquals(listOf(0L until 2_000L, 5_000L until 10_000L), Edit.keepRanges(10_000, 2_000, 5_000, removeSelection = true))
    }

    @Test fun cutAtTheStartLeavesOneRange() {
        assertEquals(listOf(3_000L until 10_000L), Edit.keepRanges(10_000, 0, 3_000, removeSelection = true))
    }

    @Test fun selectionIsClampedToTheAudio() {
        assertEquals(listOf(9_000L until 10_000L), Edit.keepRanges(10_000, 9_000, 99_000, removeSelection = false))
    }

    @Test fun timesMoveLeftAfterACut() {
        val keep = Edit.keepRanges(10_000, 2_000, 5_000, true)
        assertEquals(1_000L, Edit.mapTime(1_000, keep))
        assertNull(Edit.mapTime(3_000, keep))
        assertEquals(3_000L, Edit.mapTime(6_000, keep))
        assertEquals(7_000L, Edit.lengthOf(keep))
    }

    @Test fun linesInTheCutPartAreDropped() {
        val keep = Edit.keepRanges(10_000, 2_000, 5_000, true)
        val out = Edit.shiftSegments(listOf(Segment(500, 1_500, "a"), Segment(3_000, 4_000, "b"), Segment(6_000, 7_000, "c")), keep)
        assertEquals(listOf(Segment(500, 1_500, "a"), Segment(3_000, 4_000, "c")), out)
    }

    @Test fun lineRunningIntoTheCutIsKeptAndClipped() {
        val keep = Edit.keepRanges(10_000, 2_000, 5_000, true)
        val out = Edit.shiftSegments(listOf(Segment(1_500, 2_500, "x")), keep)
        assertEquals(1_500L, out.single().startMs)
        assertEquals(2_500L, out.single().endMs)
    }

    @Test fun flagsFollowTheEdit() {
        val keep = Edit.keepRanges(10_000, 2_000, 5_000, false)
        assertEquals(listOf(1_000L), Edit.shiftMarks(listOf(1_000, 3_000, 8_000), keep))
    }

    @Test fun louderGainReachesMinusOneDbAndStaysInRange() {
        assertEquals(29_000f / 32768f / 0.25f, Edit.louderGain(0.25f), 1e-4f)
        assertEquals(1f, Edit.louderGain(0.99f), 0f) // already loud: never quieter
        assertEquals(8f, Edit.louderGain(0.001f), 0f) // near silence: at most 8x
    }

    @Test fun louderNeverClipsWhenThePeakWasMeasuredLow() {
        // Speech peaking at 20 000, but measured as 7 000 (as the averaged 16 kHz copy can): a 4x gain would clip.
        val gain = Edit.louderGain(7_000f / 32768f)
        val lim = Limiter(ceiling = Edit.LOUDER_CEILING)
        var top = 0f
        for (n in 0 until 48_000) {
            val x = (20_000 * kotlin.math.sin(2 * Math.PI * 220 * n / 48_000)).toFloat()
            top = maxOf(top, kotlin.math.abs(Edit.louder(x * gain, lim)))
        }
        assertEquals(true, top <= Edit.LOUDER_CEILING + 0.5f)
        assertEquals(true, top > 25_000f) // still louder, not squashed to nothing
    }

    @Test fun plainEditsPassSamplesThrough() {
        assertEquals(12_345f, Edit.louder(12_345f, null), 0f)
    }
}
