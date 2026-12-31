package org.navgurukul.awaaz.audio

import org.junit.Assert.assertEquals
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class WavTest {
    @Test fun headerDescribesThePcm() {
        val b = ByteBuffer.wrap(Wav.header(48000, 1, 96000)).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals("RIFF", String(ByteArray(4) { b.get(it) }))
        assertEquals(36 + 96000, b.getInt(4))
        assertEquals(1, b.getShort(22).toInt())
        assertEquals(48000, b.getInt(24))
        assertEquals(96000, b.getInt(28)) // bytes per second
        assertEquals(96000, b.getInt(40))
    }
}
