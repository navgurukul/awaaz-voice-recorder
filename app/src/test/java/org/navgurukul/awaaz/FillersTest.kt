package org.navgurukul.awaaz

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.navgurukul.awaaz.data.Fillers
import org.navgurukul.awaaz.data.Segment

class FillersTest {
    @Test fun spotsFillerSoundsInBothLanguages() {
        listOf("um", "Umm,", "uh", "uhh.", "uhm", "erm", "hmm", "Hmmm?", "mm", "ahh", "अं", "हम्म", "उम्म,").forEach {
            assertTrue(it, Fillers.isFiller(it))
        }
    }

    @Test fun keepsRealWordsThatLookAlike() {
        listOf("hum", "humm…no", "umbrella", "ah", "er", "हम", "हूँ", "अम्मा", "उम्र", "मैं", "I", "a", ",", "").forEach {
            assertFalse(it, Fillers.isFiller(it))
        }
    }

    @Test fun removesFillersAndTidiesPunctuation() {
        assertEquals("I think we should go." to 2, Fillers.remove("I think um we should uh go."))
        assertEquals("So we start at ten." to 1, Fillers.remove("Um, so we start at ten."))
        assertEquals("Well, I don't know." to 1, Fillers.remove("Well, um, I don't know."))
        assertEquals("It was fine." to 1, Fillers.remove("It was fine, uh."))
        assertEquals("Done. Next one" to 1, Fillers.remove("Done. Hmm, next one"))
        assertEquals("I think" to 1, Fillers.remove("I think, um"))
    }

    @Test fun hindiLinesKeepTheirWords() {
        assertEquals("हम कल चलेंगे।" to 2, Fillers.remove("अं हम कल हम्म चलेंगे।"))
        assertEquals("मैं घर पर हूँ" to 0, Fillers.remove("मैं घर पर हूँ"))
    }

    @Test fun lineBreaksStayAndUntouchedTextIsIdentical() {
        assertEquals("One.\nTwo  spaces stay" to 0, Fillers.remove("One.\nTwo  spaces stay"))
        assertEquals("One.\nTwo." to 1, Fillers.remove("One.\num Two."))
    }

    @Test fun segmentsKeepTimesAndDropLinesThatWereOnlyFillers() {
        val segs = listOf(Segment(0, 1000, "Hello, um, everyone", 0), Segment(1000, 1500, "Hmm.", 1), Segment(2000, 3000, "Okay", 0))
        val (out, n) = Fillers.removeInSegments(segs)
        assertEquals(2, n)
        assertEquals(listOf(Segment(0, 1000, "Hello, everyone", 0), Segment(2000, 3000, "Okay", 0)), out)
    }
}
