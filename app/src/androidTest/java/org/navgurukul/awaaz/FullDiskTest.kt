package org.navgurukul.awaaz

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.os.StatFs
import android.system.ErrnoException
import android.system.Os
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.navgurukul.awaaz.data.Library
import org.navgurukul.awaaz.record.RecorderService
import org.navgurukul.awaaz.record.RecorderService.Companion.Finish
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.sin

/**
 * Issue 9 on a real (virtual) phone with a genuinely full disk, no fakes: a real ADTS recording, the real
 * conversion, the real library. The phone's storage is filled until writes fail, the recording is saved,
 * and the audio must be kept; once space is back, the start-up recovery must bring it into the list.
 * Runs on Firebase Test Lab (Device tests -> full_disk), not with the unit tests.
 */
@RunWith(AndroidJUnit4::class)
class FullDiskTest {
    private val ctx = InstrumentationRegistry.getInstrumentation().targetContext
    private val fill = File(ctx.filesDir, "fill").apply { mkdirs() }

    @After fun freeSpace() { fill.deleteRecursively() }

    @Test fun fullPhoneKeepsTheRecordingAndRecoversItWhenThereIsSpace() {
        val lib = Library.get(ctx)
        val id = "r${System.currentTimeMillis()}"
        val aac = File(lib.dir, "$id.aac")
        writeAdts(aac, seconds = 3)
        val size = aac.length()
        assertTrue("test recording was made", size > 10_000)

        fillDisk()
        Log.i(TAG, "free after filling: ${StatFs(ctx.filesDir.path).availableBytes} bytes")
        assertTrue("the disk is really full", !canWrite(64 * 1024))

        val result = RecorderService.finish(ctx, id, aac, "Recording", recovered = false)
        assertEquals("saving on a full phone fails without crashing", Finish.Failed, result)
        assertTrue("the original audio is kept", aac.exists())
        assertEquals("untouched", size, aac.length())
        assertFalse(File(lib.dir, "$id.json").exists())
        assertTrue("no temp files left behind", lib.dir.listFiles().orEmpty().none { it.name.endsWith(".tmp") })

        fill.deleteRecursively()
        RecorderService.recoverUnfinished(ctx)
        val rec = Library.get(ctx).get(id)
        assertNotNull("the recording is in the list once there is space", rec)
        assertTrue(rec!!.recovered)
        assertEquals("$id.m4a", rec.audioFile)
        assertTrue("about 3 seconds long (${rec.durationMs} ms)", rec.durationMs in 2_000..4_000)
        assertFalse("the .aac goes only after the save is confirmed", aac.exists())
        Library.get(ctx).delete(id)
    }

    /** Fills app storage with real (allocated, not sparse) files until even small writes fail. */
    private fun fillDisk() {
        var n = 0
        var chunk = StatFs(ctx.filesDir.path).availableBytes.coerceAtLeast(4096)
        while (chunk >= 4096) {
            val f = File(fill, "f${n++}")
            val ok = try {
                FileOutputStream(f).use { out -> Os.posix_fallocate(out.fd, 0, chunk) }; true
            } catch (e: ErrnoException) { f.delete(); false }
            if (!ok) chunk /= 2
        }
        // Then plain writes, for whatever the allocator left (or all of it, if fallocate isn't supported).
        for (size in listOf(1 shl 20, 4096, 512)) {
            FileOutputStream(File(fill, "tail$size")).use { out ->
                val buf = ByteArray(size)
                try { while (true) out.write(buf) } catch (_: IOException) {}
                runCatching { out.fd.sync() }
            }
        }
    }

    private fun canWrite(bytes: Int): Boolean {
        val f = File(fill, "probe")
        return try { f.writeBytes(ByteArray(bytes)); FileOutputStream(f, true).use { it.fd.sync() }; true }
        catch (_: IOException) { false } finally { f.delete() }
    }

    /** A real recording: a 440 Hz tone encoded to AAC and written as ADTS frames, like the recorder does. */
    private fun writeAdts(file: File, seconds: Int) {
        val rate = 44_100
        val fmt = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, rate, 1).apply {
            setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            setInteger(MediaFormat.KEY_BIT_RATE, 64_000)
            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16_384)
        }
        val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
        codec.configure(fmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        codec.start()
        val total = rate * seconds
        var fed = 0
        var inputDone = false
        val info = MediaCodec.BufferInfo()
        try {
            file.outputStream().use { out ->
                while (true) {
                    if (!inputDone) {
                        val i = codec.dequeueInputBuffer(10_000)
                        if (i >= 0) {
                            val buf = codec.getInputBuffer(i)!!.order(ByteOrder.LITTLE_ENDIAN)
                            buf.clear()
                            val n = minOf(buf.remaining() / 2, 1024, total - fed)
                            if (n <= 0) {
                                codec.queueInputBuffer(i, 0, 0, fed * 1_000_000L / rate, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                inputDone = true
                            } else {
                                val sb = buf.asShortBuffer()
                                for (k in 0 until n) sb.put((sin(2 * PI * 440 * (fed + k) / rate) * 8000).toInt().toShort())
                                codec.queueInputBuffer(i, 0, n * 2, fed * 1_000_000L / rate, 0)
                                fed += n
                            }
                        }
                    }
                    val o = codec.dequeueOutputBuffer(info, 10_000)
                    if (o >= 0) {
                        if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0 && info.size > 0) {
                            val data = ByteArray(info.size)
                            codec.getOutputBuffer(o)!!.apply { position(info.offset); get(data) }
                            out.write(adtsHeader(info.size + 7))
                            out.write(data)
                        }
                        codec.releaseOutputBuffer(o, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                    }
                }
            }
        } finally {
            runCatching { codec.stop() }; codec.release()
        }
    }

    /** ADTS header for AAC-LC, 44.1 kHz, mono, frame of [len] bytes including this header. */
    private fun adtsHeader(len: Int): ByteArray {
        val profile = 2; val freq = 4; val chan = 1
        return byteArrayOf(
            0xFF.toByte(), 0xF1.toByte(),
            (((profile - 1) shl 6) or (freq shl 2) or (chan shr 2)).toByte(),
            (((chan and 3) shl 6) or (len shr 11)).toByte(),
            ((len and 0x7FF) shr 3).toByte(),
            (((len and 7) shl 5) or 0x1F).toByte(),
            0xFC.toByte(),
        )
    }

    private companion object { const val TAG = "FullDiskTest" }
}
