package org.navgurukul.awaaz

import org.junit.Assert.assertEquals
import org.junit.Test
import org.navgurukul.awaaz.data.VoiceBook

class VoiceBookTest {
    private val asha = floatArrayOf(1f, 0f, 0f)
    private val ravi = floatArrayOf(0f, 1f, 0f)
    private val meena = floatArrayOf(0f, 0f, 1f)
    private fun near(v: FloatArray, by: Float) = FloatArray(v.size) { v[it] + by * (if (it == 2) 1f else 0.5f) }

    @Test fun samePeopleAcrossPartsKeepTheirNumbers() {
        val b = VoiceBook()
        assertEquals(0, b.place(asha))
        assertEquals(1, b.place(ravi))
        // next part: heard in the other order, a little different
        assertEquals(1, b.place(near(ravi, 0.2f)))
        assertEquals(0, b.place(near(asha, 0.2f)))
        assertEquals(2, b.size)
    }

    @Test fun aNewVoiceIsANewPerson() {
        val b = VoiceBook()
        b.place(asha); b.place(ravi)
        assertEquals(2, b.place(meena))
    }

    @Test fun aKnownCountCapsThePeople() {
        val b = VoiceBook(max = 2)
        b.place(asha); b.place(ravi)
        assertEquals(1, b.place(floatArrayOf(0.1f, 0.6f, 0.8f))) // closest to Ravi
        assertEquals(2, b.size)
    }

    @Test fun noPrintGoesToTheFirstPerson() {
        val b = VoiceBook()
        assertEquals(0, b.place(null))
        assertEquals(0, b.place(null))
        assertEquals(1, b.place(ravi))
    }

    @Test fun aCappedBookFillsInAPersonWithNoPrint() {
        val b = VoiceBook(max = 1)
        assertEquals(0, b.place(null))
        assertEquals(0, b.place(asha))
        assertEquals(0, b.place(near(asha, 0.1f)))
    }

    @Test fun savedBookCarriesOn() {
        val b = VoiceBook(); b.place(asha); b.place(ravi)
        val c = VoiceBook(); c.restore(b.save())
        assertEquals(1, c.place(ravi))
    }
}
