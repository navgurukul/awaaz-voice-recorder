package org.navgurukul.awaaz.audio

import org.junit.Assert.assertEquals
import org.junit.Test
import org.navgurukul.awaaz.data.Segment

class EditLinesTest {
    private val segs = listOf(Segment(0, 1800, "a"), Segment(2000, 3500, "b"), Segment(4000, 5500, "c"), Segment(6000, 7000, "d"))

    @Test fun aLineRunsUntilTheNextStarts() {
        assertEquals(listOf(2000L until 4000L), Edit.lineRanges(segs, setOf(1), 8000))
    }

    @Test fun neighbouringLinesMerge() {
        assertEquals(listOf(2000L until 6000L), Edit.lineRanges(segs, setOf(1, 2), 8000))
    }

    @Test fun lastLineRunsToTheEnd() {
        assertEquals(listOf(6000L until 8000L), Edit.lineRanges(segs, setOf(3), 8000))
    }

    @Test fun cuttingLinesKeepsTheRest() {
        val keep = Edit.keepFromSelection(8000, Edit.lineRanges(segs, setOf(1, 3), 8000), removeSelection = true)
        assertEquals(listOf(0L until 2000L, 4000L until 6000L), keep)
        val after = Edit.shiftSegments(segs, keep)
        assertEquals(listOf("a", "c"), after.map { it.text })
        assertEquals(2000L, after[1].startMs)
    }

    @Test fun keepingLinesKeepsOnlyThem() {
        assertEquals(listOf(0L until 2000L, 4000L until 6000L),
            Edit.keepFromSelection(8000, Edit.lineRanges(segs, setOf(0, 2), 8000), removeSelection = false))
    }

    @Test fun longPausesAreShortened() {
        // 20 ms frames: 1 s of sound, 2 s of quiet, 1 s of sound.
        val rms = FloatArray(200) { if (it in 50 until 150) 0.001f else 0.3f }
        val keep = Edit.pauseKeepRanges(rms, 20, 4000)
        assertEquals(listOf(0L until 1175L, 2825L until 4000L), keep)
        assertEquals(2350L, Edit.lengthOf(keep))
    }

    @Test fun shortPausesStay() {
        val rms = FloatArray(200) { if (it in 50 until 70) 0.001f else 0.3f } // 400 ms pause
        assertEquals(listOf(0L until 4000L), Edit.pauseKeepRanges(rms, 20, 4000))
    }
}
