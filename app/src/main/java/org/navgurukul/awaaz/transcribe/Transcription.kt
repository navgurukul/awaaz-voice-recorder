package org.navgurukul.awaaz.transcribe

import android.content.Context
import android.os.SystemClock
import android.util.Log
import androidx.work.BackoffPolicy
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.withContext
import org.navgurukul.awaaz.Analytics
import org.navgurukul.awaaz.Settings
import org.navgurukul.awaaz.audio.Audio
import org.navgurukul.awaaz.audio.LevelNormalizer
import org.navgurukul.awaaz.data.Kind
import org.navgurukul.awaaz.data.Library
import org.navgurukul.awaaz.data.Recording
import org.navgurukul.awaaz.data.Segment
import org.navgurukul.awaaz.data.TranscriptState
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

object Transcription {
    fun workName(id: String) = "tx-$id"

    /**
     * Queue text for a recording, because the person asked. [lang] is a language or [Languages.AUTO]: then the job first
     * hears which language it is. The pack is downloaded if it isn't here; with AUTO only after the person has seen
     * which one and how big, so the job stops once it knows the language and the screen offers the download.
     */
    fun start(ctx: Context, id: String, lang: String, fresh: Boolean = false) {
        val lib = Library.get(ctx)
        lib.update(id) {
            if (fresh) it.copy(lang = lang, transcript = TranscriptState.QUEUED, segments = emptyList(), editedText = null, doneUpToMs = 0)
            else it.copy(lang = lang, transcript = TranscriptState.QUEUED)
        } ?: return
        val m = SpeechModel.of(lang)
        if (lang == Languages.AUTO || Models.installed(ctx, m)) enqueue(ctx, id) else Models.download(ctx, m)
    }

    /**
     * After a recording is saved. With automatic text on, the text is made if the pack is here. With AUTO the language
     * is heard either way, so the recording's page can name it and the size of its pack before anything is downloaded.
     */
    fun autoStart(ctx: Context, r: Recording) {
        val lang = r.lang ?: Settings.speechLang(ctx)
        if (Settings.autoTranscribe(ctx) && (lang == Languages.AUTO || Models.installed(ctx, SpeechModel.of(lang)))) start(ctx, r.id, lang)
    }

    private fun waiting(r: Recording) =
        r.kind == Kind.AUDIO && (r.transcript == TranscriptState.QUEUED || r.transcript == TranscriptState.RUNNING)

    /** Called when a speech pack finishes downloading. */
    fun startQueued(ctx: Context, m: SpeechModel) {
        Library.get(ctx).items.value.filter { waiting(it) && it.lang != Languages.AUTO && SpeechModel.of(it.lang) == m }
            .forEach { enqueue(ctx, it.id) }
    }

    /** On app start: anything left QUEUED/RUNNING (phone restarted, app updated) is picked up again. */
    fun resumeAll(ctx: Context) {
        Models.removeOld(ctx)
        // Waiting for a pack that isn't on the phone and isn't downloading (queued before an update, or the download
        // gave up): back to "Get text", which shows the download size before starting.
        val wm = WorkManager.getInstance(ctx)
        val lib = Library.get(ctx)
        lib.items.value.filter(::waiting).forEach { r ->
            val m = SpeechModel.of(r.lang)
            if (r.lang == Languages.AUTO || Models.installed(ctx, m)) { enqueue(ctx, r.id); return@forEach }
            val downloading = runCatching { wm.getWorkInfosForUniqueWork(Models.workName(m)).get().any { !it.state.isFinished } }
                .getOrDefault(true)
            if (!downloading) lib.update(r.id) { it.copy(transcript = TranscriptState.NONE) }
        }
    }

    fun cancel(ctx: Context, id: String) {
        WorkManager.getInstance(ctx).cancelUniqueWork(workName(id))
        Library.get(ctx).update(id) { if (it.transcript == TranscriptState.DONE) it else it.copy(transcript = TranscriptState.NONE) }
    }

    private fun enqueue(ctx: Context, id: String) {
        val req = OneTimeWorkRequestBuilder<TranscribeWorker>()
            .setInputData(workDataOf("id" to id))
            .setBackoffCriteria(BackoffPolicy.LINEAR, 10, TimeUnit.SECONDS)
            .addTag("tx").build()
        WorkManager.getInstance(ctx).enqueueUniqueWork(workName(id), ExistingWorkPolicy.KEEP, req)
    }

    /** Spaces tidied, starting with a capital where the script has them. */
    fun tidy(text: String): String =
        text.trim().replace(Regex("\\s+"), " ").replaceFirstChar { if (it.isLowerCase()) it.titlecase() else it.toString() }
}

/**
 * Turns words with times into transcript lines short enough to read and tap: a line ends with its sentence, at a pause,
 * or, in a long sentence, after [maxWords] words. Times are shifted by [offsetMs].
 */
class LineMaker(private val offsetMs: Long, private val maxWords: Int = 28, private val gapMs: Long = 1200) {
    private val cur = mutableListOf<Word>()
    val lines = mutableListOf<Segment>()

    /** Words heard that are not in a line yet. */
    val open: Boolean get() = cur.isNotEmpty()

    fun add(words: List<Word>) = words.forEach { w ->
        if (w.text.isBlank()) return@forEach
        if (cur.isNotEmpty() && (w.start - cur.last().end) * 1000 > gapMs) end()
        cur += w
        // A full stop inside a very short start ("Dr.", "1.") does not end a line.
        if ((cur.size > 2 && w.text.trimEnd('"', '\'', '”', '’', ')').lastOrNull() in ENDS) || cur.size >= maxWords) end()
    }

    fun end() {
        if (cur.isEmpty()) return
        val text = Transcription.tidy(cur.joinToString(" ") { it.text.trim() })
        lines += Segment(offsetMs + (cur.first().start * 1000).toLong(), offsetMs + (cur.last().end * 1000).toLong(), text)
        cur.clear()
    }

    private companion object { val ENDS = setOf('.', '?', '!', '।', '॥', '۔', '؟', '…') }
}

/**
 * Makes the text of one recording on the phone with TinyASR, after hearing which language it is if nobody said. No
 * foreground service: Android gives a worker about 10 minutes, so we save a checkpoint (lines so far + how far we got)
 * every few seconds and, if stopped, carry on from there.
 */
class TranscribeWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    /** The engine runs on a thread of its own, on the phone's fast cores; its helper threads follow it there. */
    override suspend fun doWork(): Result = Executors.newSingleThreadExecutor().asCoroutineDispatcher().use { own ->
        withContext(own) { work(TinyAsr.useFastCores()) }
    }

    private fun work(threads: Int): Result {
        val ctx = applicationContext
        val lib = Library.get(ctx)
        val id = inputData.getString("id") ?: return Result.failure()
        val rec = lib.get(id) ?: return Result.success() // deleted meanwhile
        val file = lib.audio(rec) ?: run { lib.update(id) { it.copy(transcript = TranscriptState.FAILED) }; return Result.failure() }
        var lang = rec.lang ?: Languages.AUTO
        try {
            if (lang == Languages.AUTO) {
                val heard = Languages.hear(ctx, start(file))
                if (isStopped) return Result.retry()
                lang = heard.lang
                // Not sure: text in a wrong language is useless, so its page names the guess and the person confirms.
                lib.update(id) { it.copy(lang = lang, transcript = if (heard.sure) it.transcript else TranscriptState.NONE) }
                if (!heard.sure) return Result.success()
            }
            val m = SpeechModel.of(lang)
            if (!Models.installed(ctx, m)) {
                lib.update(id) { it.copy(transcript = TranscriptState.NONE) } // its page now offers this pack, with its size
                return Result.success()
            }
            val from = rec.doneUpToMs
            val before = if (from == 0L) emptyList() else rec.segments.filter { it.endMs <= from }
            lib.update(id) { it.copy(transcript = TranscriptState.RUNNING, segments = before) }
            val done = Models.withPack(ctx, m, threads) { pack ->
                pack.file(Languages.writing(ctx, lang)).use { write(it, id, file, from, before, rec.durationMs) }
            }
            if (!done) return Result.retry()
            Settings.updateRateAsk(ctx) { it.didSomething() }
            Analytics.event(ctx, "text_made", "minutes" to Analytics.minutes(rec.durationMs), "language" to lang)
            return Result.success()
        } catch (e: Throwable) { // OutOfMemoryError too: a small phone
            Log.e("Transcribe", "failed for $id", e)
            if (runAttemptCount < 3 && e !is OutOfMemoryError) return Result.retry()
            lib.update(id) { it.copy(transcript = TranscriptState.FAILED) }
            Analytics.event(ctx, "text_failed", "language" to lang)
            return Result.failure()
        }
    }

    /** The first [HEAR_MS] of the recording, to hear its language. */
    private fun start(file: java.io.File): FloatArray {
        val out = FloatArray(HEAR_MS / 1000 * RATE); var n = 0
        val level = LevelNormalizer()
        Audio.decode16k(file) { raw, _ ->
            for (x in level.process(raw)) if (n < out.size) out[n++] = x / 32768f
            n < out.size && !isStopped
        }
        return out.copyOf(n)
    }

    /** Feeds the audio to the engine and saves the lines as they come. False if Android stopped the job half-way. */
    private fun write(job: TinyAsr.FileJob, id: String, file: java.io.File, from: Long, before: List<Segment>, durationMs: Long): Boolean {
        val lib = Library.get(applicationContext)
        val total = durationMs.coerceAtLeast(1)
        var maker: LineMaker? = null
        var base = from // audio time (ms) of the first sample given to the engine
        var lastSave = SystemClock.elapsedRealtime()
        val level = LevelNormalizer()
        val buf = FloatArray(BLOCK); var fill = 0

        fun drain() { while (true) maker!!.add(job.next() ?: break) }
        fun push() { if (fill > 0) { job.push(buf, fill); fill = 0; drain() } }
        fun save() {
            val mk = maker ?: return
            val lines = before + mk.lines
            // Everything up to the last finished line is done; in a long silence, everything heard so far.
            val upTo = if (mk.open) lines.lastOrNull()?.endMs ?: from else base + (job.position * 1000).toLong()
            lib.update(id) { it.copy(segments = lines, doneUpToMs = maxOf(from, upTo)) }
        }

        Audio.decode16k(file, from) { raw, t ->
            if (isStopped) return@decode16k false
            if (maker == null) { base = t; maker = LineMaker(t) }
            for (x in level.process(raw)) { buf[fill++] = x / 32768f; if (fill == BLOCK) push() }
            val now = SystemClock.elapsedRealtime()
            if (now - lastSave > 5_000) {
                lastSave = now
                save()
                setProgressAsync(workDataOf("p" to (t.toFloat() / total).coerceIn(0f, 1f)))
            }
            true
        }
        if (isStopped) { save(); return false }
        if (maker != null) { push(); job.finish(); drain(); maker!!.end() }
        lib.update(id) { it.copy(transcript = TranscriptState.DONE, segments = before + maker?.lines.orEmpty(), doneUpToMs = it.durationMs) }
        return true
    }

    private companion object { const val RATE = 16_000; const val BLOCK = RATE; const val HEAR_MS = 120_000 }
}
