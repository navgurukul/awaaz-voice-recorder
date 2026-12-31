package org.navgurukul.awaaz

import android.os.Debug
import android.os.SystemClock
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.navgurukul.awaaz.audio.Audio
import org.navgurukul.awaaz.audio.LevelNormalizer
import org.navgurukul.awaaz.data.Library
import org.navgurukul.awaaz.data.Recording
import org.navgurukul.awaaz.data.TranscriptState
import org.navgurukul.awaaz.transcribe.Languages
import org.navgurukul.awaaz.transcribe.LiveText
import org.navgurukul.awaaz.transcribe.Models
import org.navgurukul.awaaz.transcribe.SpeechModel
import org.navgurukul.awaaz.transcribe.TinyAsr
import org.navgurukul.awaaz.transcribe.Transcription
import java.io.File
import java.util.concurrent.Executors

/**
 * TinyASR on a real (or virtual) phone, with real speech. Needs clips in the app's files/eval folder, named
 * <language>-<n>.wav, 16 kHz mono; tools/speech_eval.sh puts them there, runs this and scores what was written.
 * Without clips the tests are skipped.
 */
@RunWith(AndroidJUnit4::class)
class SpeechEngineTest {
    private val ctx = InstrumentationRegistry.getInstrumentation().targetContext
    private val clips = File(ctx.filesDir, "eval").listFiles { f -> f.extension == "wav" }.orEmpty().sortedBy { it.name }

    private fun waitFor(what: String, seconds: Int, done: () -> Boolean) {
        val end = SystemClock.elapsedRealtime() + seconds * 1000L
        while (!done()) { assertTrue("$what took too long", SystemClock.elapsedRealtime() < end); Thread.sleep(200) }
    }

    /** What a person sees: Get text with "Detect language", the pack offered, then downloaded, then the text. */
    @Test fun aHearsTheLanguageThenAsksBeforeDownloading() {
        val clip = clips.firstOrNull { it.name.startsWith("hi-long") }
        assumeTrue(clip != null)
        val lib = Library.get(ctx)
        val file = clip!!.copyTo(File(lib.dir, "flow.wav"), overwrite = true)
        lib.save(Recording("flow", "Flow", System.currentTimeMillis(), file.length() / 32, audioFile = "flow.wav"))
        Models.delete(ctx, SpeechModel.NORTH)

        Transcription.start(ctx, "flow", Languages.AUTO, fresh = true)
        waitFor("hearing the language", 60) { lib.get("flow")!!.lang != Languages.AUTO }
        waitFor("stopping to ask", 10) { lib.get("flow")!!.transcript == TranscriptState.NONE }
        assertEquals("hi", lib.get("flow")!!.lang)
        assertFalse("nothing is downloaded before the person says so", Models.installed(ctx, SpeechModel.NORTH))

        Transcription.start(ctx, "flow", "hi", fresh = true)
        waitFor("download and text", 240) { lib.get("flow")!!.transcript == TranscriptState.DONE }
        val r = lib.get("flow")!!
        assertTrue(r.segments.size > 1)
        assertTrue("times go up", r.segments.zipWithNext().all { (a, b) -> a.endMs <= b.startMs + 500 && a.startMs < a.endMs })
        r.segments.forEach { Log.i(TAG, JSONObject().put("flow", it.text).put("at", it.startMs).toString()) }
    }

    /** Every clip: the language heard, the text as a recording, and the text as voice typing. */
    @Test fun bWritesEveryClip() {
        assumeTrue(clips.isNotEmpty())
        val own = Executors.newSingleThreadExecutor()
        own.submit {
            val threads = TinyAsr.useFastCores()
            for (f in clips.filterNot { "long" in it.name }) {
                val want = f.name.substringBefore('-')
                val m = SpeechModel.of(want)
                if (!Models.installed(ctx, m)) { Models.download(ctx, m); waitFor("download of $m", 240) { Models.installed(ctx, m) } }
                val level = LevelNormalizer()
                val parts = mutableListOf<FloatArray>()
                Audio.decode16k(f) { raw, _ -> parts += level.process(raw).let { a -> FloatArray(a.size) { a[it] / 32768f } }; true }
                val pcm = FloatArray(parts.sumOf { it.size }).also { o -> var n = 0; parts.forEach { it.copyInto(o, n); n += it.size } }
                Settings.setLastLang(ctx, if (want == "en") "hi" else "en") // so a wrong guess can't pass by luck
                val t0 = SystemClock.elapsedRealtime()
                val heard = Languages.hear(ctx, pcm)
                val t1 = SystemClock.elapsedRealtime()
                Models.withPack(ctx, m, threads) { p ->
                    val t2 = SystemClock.elapsedRealtime()
                    val text = p.file(Languages.writing(ctx, want)).use { j ->
                        j.push(pcm); j.finish()
                        generateSequence { j.next() }.flatten().joinToString(" ") { it.text.trim() }
                    }
                    val t3 = SystemClock.elapsedRealtime()
                    val live = LiveText()
                    p.live(Languages.writing(ctx, want)).use { s ->
                        for (i in pcm.indices step 1600) live.apply(s.push(pcm.copyOfRange(i, minOf(i + 1600, pcm.size))))
                        live.apply(s.finish())
                    }
                    Log.i(TAG, JSONObject().put("clip", f.name).put("sec", pcm.size / 16000.0).put("heard", heard.lang).put("sure", heard.sure)
                        .put("hearMs", t1 - t0).put("ms", t3 - t2).put("text", text).put("live", (live.text + " " + live.open).trim())
                        .put("mb", Debug.getNativeHeapAllocatedSize() shr 20).toString())
                }
            }
        }.get()
        own.shutdown()
    }

    /** Only the detector: what it thinks of the first 1, 2, 5, 10, 20 and 30 seconds of speech. For setting the thresholds. */
    @Test fun cRanksLanguages() {
        for (f in clips) {
            val level = LevelNormalizer(); val parts = mutableListOf<FloatArray>()
            Audio.decode16k(f) { raw, _ -> parts += level.process(raw).let { a -> FloatArray(a.size) { a[it] / 32768f } }; true }
            val pcm = FloatArray(parts.sumOf { it.size }).also { o -> var n = 0; parts.forEach { it.copyInto(o, n); n += it.size } }
            val ear = Languages.ear(ctx); val sp = ear.speech(pcm)
            val o = JSONObject().put("rank", f.name).put("speech", sp.size / 16000.0)
            for (s in listOf(1, 2, 5, 10, 20, 30)) {
                if (s > 1 && sp.size <= s * 8000) break
                o.put("$s", ear.rank(sp, minOf(s * 16000, sp.size), Languages.codes).take(4).joinToString(" ") { "%s=%.2f".format(it.lang, it.p) })
            }
            Log.i(TAG, o.toString())
        }
    }

    private companion object { const val TAG = "SpeechEval" }
}
