package org.navgurukul.awaaz

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.navgurukul.awaaz.data.Disk
import org.navgurukul.awaaz.data.Library
import org.navgurukul.awaaz.data.Recording
import org.navgurukul.awaaz.record.RecorderService
import org.navgurukul.awaaz.record.RecorderService.Companion.Finish
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.io.IOException

/**
 * A recording is never lost when saving fails (issue 9): a full phone, a failed move, or the app killed mid-save.
 * The file system is faked so writes or moves throw like they do when the phone is full.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SaveSafetyTest {
    private val ctx: Context = ApplicationProvider.getApplicationContext()
    private lateinit var lib: Library

    /** Fails like a full phone: on writing the temp file, or on moving it into place. */
    private class FullDisk(val failWrite: Boolean, val failMove: Boolean) : Disk {
        override fun write(file: File, text: String) {
            if (failWrite) { file.writeText(text.take(3)); throw IOException("ENOSPC (No space left on device)") }
            Disk.Real.write(file, text)
        }
        override fun move(from: File, to: File) {
            if (failMove) throw IOException("rename failed")
            Disk.Real.move(from, to)
        }
    }

    @Before fun setUp() {
        Library.resetForTests()
        lib = Library.get(ctx)
        lib.dir.listFiles()?.forEach { it.delete() }
        lib.reload()
        RecorderService.dismissUnsaved(); RecorderService.consumeSaved()
        // Robolectric has no audio decoder: "convert" by copying, and give every file 5 seconds.
        RecorderService.remux = { src, dst -> src.copyTo(File(dst.path + ".tmp"), true); File(dst.path + ".tmp").renameTo(dst) }
        RecorderService.duration = { 5_000L }
    }

    @After fun tearDown() {
        RecorderService.remux = { src, dst -> org.navgurukul.awaaz.audio.Audio.adtsToM4a(src, dst) }
        RecorderService.duration = { org.navgurukul.awaaz.audio.Audio.durationMs(it) }
        RecorderService.dismissUnsaved(); RecorderService.consumeSaved()
        Library.resetForTests()
    }

    private fun aac(id: String, bytes: Int = 4096) = File(lib.dir, "$id.aac").apply { writeBytes(ByteArray(bytes) { 7 }) }
    private fun tmpFiles() = lib.dir.listFiles().orEmpty().filter { it.name.endsWith(".tmp") }
    private fun finish(id: String) = RecorderService.finish(ctx, id, File(lib.dir, "$id.aac"), "Recording", recovered = false)

    /** The "next start": a fresh library over the same folder, a working disk, then the start-up recovery. */
    private fun nextStart(): Library {
        Library.resetForTests()
        RecorderService.recoverUnfinished(ctx)
        return Library.get(ctx)
    }

    private fun assertFailedSaveKeepsAudioAndRecovers(disk: Disk) {
        val audio = aac("r1000")
        lib.disk = disk
        val result = finish("r1000")
        assertEquals(Finish.Failed, result)
        assertTrue("the original audio is kept", audio.exists())
        assertEquals(4096L, audio.length())
        assertFalse("no list entry was half written", File(lib.dir, "r1000.json").exists())
        assertTrue("no temp file is left", tmpFiles().isEmpty())
        assertNull(lib.get("r1000"))

        RecorderService.report(ctx, result, listOf(1_000L), "r1000")
        val st = RecorderService.state.value
        assertEquals("the person is told", R.string.err_save_failed, st.error)
        assertEquals("and offered Try again", "r1000", st.unsavedId)
        RecorderService.dismissUnsaved()

        val again = nextStart()
        val rec = again.get("r1000")
        assertNotNull("the recording is back in the list", rec)
        assertTrue(rec!!.recovered)
        assertEquals("r1000.m4a", rec.audioFile)
        assertTrue(File(lib.dir, "r1000.json").exists())
        assertTrue(File(lib.dir, "r1000.m4a").exists())
        assertFalse("the original goes only once the saved copy is confirmed", audio.exists())
    }

    @Test fun phoneFullWhileWritingKeepsAudioAndRecoversNextStart() =
        assertFailedSaveKeepsAudioAndRecovers(FullDisk(failWrite = true, failMove = false))

    @Test fun failedMoveKeepsAudioAndRecoversNextStart() =
        assertFailedSaveKeepsAudioAndRecovers(FullDisk(failWrite = false, failMove = true))

    @Test fun failedConversionKeepsTheAacAndLeavesNoTempFile() {
        val audio = aac("r2000")
        RecorderService.remux = { _, dst -> File(dst.path + ".tmp").writeBytes(ByteArray(100)); throw IOException("ENOSPC") }
        val result = finish("r2000")
        assertTrue(result is Finish.Saved)
        assertEquals("r2000.aac", (result as Finish.Saved).rec.audioFile)
        assertTrue(audio.exists())
        assertFalse(File(lib.dir, "r2000.m4a").exists())
        assertTrue("the half copy is removed", tmpFiles().isEmpty())
    }

    @Test fun savedNormallyRemovesTheAacOnlyAfterTheEntry() {
        val audio = aac("r3000")
        val result = finish("r3000")
        assertTrue(result is Finish.Saved)
        assertTrue(File(lib.dir, "r3000.json").exists())
        assertFalse(audio.exists())
        assertTrue(File(lib.dir, "r3000.m4a").exists())
    }

    @Test fun killedAfterConversionBeforeTheEntryRecoversTheM4a() {
        // The app died after the .aac became .m4a (old builds deleted the .aac right then) but before the .json.
        File(lib.dir, "r4000.m4a").apply { writeBytes(ByteArray(4096) { 3 }); setLastModified(System.currentTimeMillis() - 120_000) }
        val rec = nextStart().get("r4000")
        assertNotNull(rec)
        assertEquals("r4000.m4a", rec!!.audioFile)
    }

    @Test fun aFreshM4aIsLeftForTheEditOrImportStillSavingIt() {
        val fresh = File(lib.dir, "r4100.m4a").apply { writeBytes(ByteArray(4096) { 3 }) }
        assertNull(nextStart().get("r4100"))
        assertTrue(fresh.exists())
    }

    @Test fun killedAfterTheEntryBeforeDeletingTheAacCleansUp() {
        File(lib.dir, "r5000.m4a").writeBytes(ByteArray(4096) { 3 })
        assertTrue(lib.save(Recording("r5000", "Saved", 5000L, durationMs = 5000, audioFile = "r5000.m4a")))
        val leftover = aac("r5000")
        val again = nextStart()
        assertEquals(1, again.items.value.size)
        assertFalse(leftover.exists())
        assertTrue(File(lib.dir, "r5000.m4a").exists())
    }

    @Test fun nextStartClearsHalfWrittenTempFiles() {
        File(lib.dir, "r6000.json.tmp").writeText("{")
        File(lib.dir, "r6000.m4a.tmp").writeBytes(ByteArray(10))
        nextStart()
        assertTrue(tmpFiles().isEmpty())
    }

    @Test fun phoneStillFullAtNextStartKeepsAudioAndSaysSo() {
        val audio = aac("r7000")
        Library.resetForTests()
        Library.get(ctx).disk = FullDisk(failWrite = true, failMove = false)
        RecorderService.recoverUnfinished(ctx)
        assertTrue(audio.exists())
        assertEquals("r7000", RecorderService.state.value.unsavedId)
        assertEquals(R.string.err_save_failed, RecorderService.state.value.error)
    }

    @Test fun tryAgainSavesOnceThereIsSpace() {
        val audio = aac("r8000")
        lib.disk = FullDisk(failWrite = true, failMove = false)
        RecorderService.report(ctx, finish("r8000"), emptyList(), "r8000")
        assertEquals("r8000", RecorderService.state.value.unsavedId)
        lib.disk = Disk.Real
        RecorderService.retrySave(ctx, "r8000")
        val until = System.currentTimeMillis() + 10_000
        while (RecorderService.state.value.savedId == null && System.currentTimeMillis() < until) Thread.sleep(20)
        assertEquals("r8000", RecorderService.state.value.savedId)
        assertNull(RecorderService.state.value.unsavedId)
        assertNotNull(lib.get("r8000"))
        assertFalse(audio.exists())
    }

    @Test fun tooShortIsDroppedOnlyOnProof() {
        RecorderService.duration = { 300L } // a length that was read, under half a second
        aac("r9000", bytes = 8000)
        assertEquals(Finish.TooShort, finish("r9000"))
        assertTrue(lib.dir.listFiles().orEmpty().none { it.name.startsWith("r9000") })

        RecorderService.duration = { 0L } // can't be read: not proof, unless the file is tiny
        aac("r9100", bytes = 1000)
        assertEquals(Finish.TooShort, finish("r9100"))
        aac("r9200", bytes = 8000)
        assertTrue("unreadable length is kept", finish("r9200") is Finish.Saved)
        assertTrue(File(lib.dir, "r9200.m4a").exists())
    }

    @Test fun aCutShortConversionNeverReplacesTheOriginal() {
        val audio = aac("r9300", bytes = 100_000)
        RecorderService.remux = { _, dst -> dst.writeBytes(ByteArray(5_000)) } // "succeeds" with 5% of the sound
        val result = finish("r9300")
        assertTrue(result is Finish.Saved)
        assertEquals("r9300.aac", (result as Finish.Saved).rec.audioFile)
        assertTrue(audio.exists())
        assertFalse(File(lib.dir, "r9300.m4a").exists())
    }

    @Test fun aWholeCopyFromAnInterruptedSaveIsKeptWhenConvertingAgainFails() {
        // Killed after the .m4a was made but before the entry; now the phone is too full to convert again.
        val audio = aac("r9400", bytes = 10_000)
        File(lib.dir, "r9400.m4a").writeBytes(ByteArray(10_100) { 1 })
        RecorderService.remux = { _, _ -> throw IOException("ENOSPC") }
        val result = finish("r9400")
        assertTrue(result is Finish.Saved)
        assertEquals("r9400.m4a", (result as Finish.Saved).rec.audioFile)
        assertTrue(File(lib.dir, "r9400.m4a").exists())
        assertFalse("the original goes once the entry for the whole copy is saved", audio.exists())
    }

    @Test fun failedSaveLeavesTheOldEntryAndListUntouched() {
        val r = Recording("r1", "Before", 1L)
        assertTrue(lib.save(r))
        lib.disk = FullDisk(failWrite = true, failMove = false)
        assertFalse(lib.save(r.copy(title = "After")))
        assertEquals("Before", lib.get("r1")!!.title)
        Library.resetForTests()
        assertEquals("Before", Library.get(ctx).get("r1")!!.title)
        assertTrue(tmpFiles().isEmpty())
    }
}
