package org.navgurukul.awaaz.transcribe

import android.content.Context
import android.util.Log
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.k2fsa.sherpa.onnx.FastClusteringConfig
import com.k2fsa.sherpa.onnx.OfflineSpeakerDiarization
import com.k2fsa.sherpa.onnx.OfflineSpeakerDiarizationConfig
import com.k2fsa.sherpa.onnx.OfflineSpeakerSegmentationModelConfig
import com.k2fsa.sherpa.onnx.OfflineSpeakerSegmentationPyannoteModelConfig
import com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractor
import com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractorConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.navgurukul.awaaz.audio.Audio
import org.navgurukul.awaaz.data.Library
import org.navgurukul.awaaz.data.Turn
import org.navgurukul.awaaz.data.Turns
import org.navgurukul.awaaz.data.VoiceBook
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Speaker labels: which person says each transcript line. Runs on the phone with sherpa-onnx speaker diarization
 * (pyannote segmentation finds who-speaks-when, CAM++ voice prints group the turns by person).
 */
object Speakers {
    /**
     * Audio is labelled in parts of [PART_MS] (held as 16 kHz floats, about 4 MB a minute, so ~40 MB at a time).
     * Each part is labelled on its own and its voices are matched to the people already heard ([VoiceBook]), so a
     * lecture or meeting of any length gets labels. Progress is saved after each part, so a job stopped by Android
     * (background work gets about 10 minutes at a time) carries on where it stopped.
     */
    const val PART_MS = 10 * 60_000L

    /** Longer than this is still labelled, but only this much: about 3 hours keeps the job under an hour on most phones. */
    const val MAX_MS = 3 * 60 * 60_000L

    fun workName(id: String) = "spk-$id"

    /** [count]: how many people speak, or 0 to let it work that out. */
    fun start(ctx: Context, id: String, count: Int) {
        saved(ctx, id).delete()
        val needPack = !Models.installed(ctx, SpeechModel.SPEAKERS)
        val req = OneTimeWorkRequestBuilder<SpeakersWorker>()
            .setInputData(workDataOf("id" to id, "count" to count))
            .setConstraints(Constraints.Builder()
                .setRequiredNetworkType(if (needPack) NetworkType.CONNECTED else NetworkType.NOT_REQUIRED).build())
            .addTag("speakers").build()
        WorkManager.getInstance(ctx).enqueueUniqueWork(workName(id), ExistingWorkPolicy.REPLACE, req)
    }

    fun cancel(ctx: Context, id: String) {
        WorkManager.getInstance(ctx).cancelUniqueWork(workName(id))
        saved(ctx, id).delete()
    }

    internal fun saved(ctx: Context, id: String) = File(ctx.noBackupFilesDir, "speakers-$id.json")

    /** What is done so far: parts finished, their turns (people numbered across the whole recording), voice prints. */
    private class Progress(val count: Int, var parts: Int = 0, val turns: MutableList<Turn> = mutableListOf(),
                           var book: List<FloatArray> = emptyList()) {
        fun write(f: File) {
            val o = JSONObject().put("count", count).put("parts", parts)
                .put("turns", JSONArray().apply { turns.forEach { put(JSONArray().put(it.startMs).put(it.endMs).put(it.speaker)) } })
                .put("book", JSONArray().apply { book.forEach { v -> put(JSONArray().apply { v.forEach { put(it.toDouble()) } }) } })
            val tmp = File(f.path + ".tmp"); tmp.writeText(o.toString()); tmp.renameTo(f)
        }

        companion object {
            fun read(f: File, count: Int): Progress? = runCatching {
                val o = JSONObject(f.readText())
                if (o.getInt("count") != count) return null
                val t = o.getJSONArray("turns"); val b = o.getJSONArray("book")
                Progress(count, o.getInt("parts"),
                    MutableList(t.length()) { i -> t.getJSONArray(i).let { Turn(it.getLong(0), it.getLong(1), it.getInt(2)) } },
                    List(b.length()) { i -> b.getJSONArray(i).let { v -> FloatArray(v.length()) { v.getDouble(it).toFloat() } } })
            }.getOrNull()
        }
    }

    internal fun diarize(ctx: Context, id: String, file: File, count: Int, progress: (Float) -> Unit): Pair<List<Turn>, Long> {
        val d = Models.dir(ctx, SpeechModel.SPEAKERS)
        val dur = Audio.durationMs(file).coerceAtLeast(1)
        val upto = minOf(dur, MAX_MS)
        val parts = ((upto + PART_MS - 1) / PART_MS).toInt().coerceAtLeast(1)
        val embCfg = SpeakerEmbeddingExtractorConfig(model = File(d, "embedding.onnx").path, numThreads = Models.threads())
        // One part: the listener's count is used as is. Several: each part may hold fewer people, so parts find
        // their own and the book keeps to the count.
        val cfg = OfflineSpeakerDiarizationConfig(
            segmentation = OfflineSpeakerSegmentationModelConfig(
                pyannote = OfflineSpeakerSegmentationPyannoteModelConfig(model = File(d, "segmentation.int8.onnx").path),
                numThreads = Models.threads(),
            ),
            embedding = embCfg,
            clustering = FastClusteringConfig(numClusters = if (count > 0 && parts == 1) count else -1, threshold = THRESHOLD),
            minDurationOn = 0.3f,
            minDurationOff = 0.5f,
        )
        val state = saved(ctx, id)
        val p = Progress.read(state, count) ?: Progress(count)
        val book = VoiceBook(max = count).apply { restore(p.book) }
        if (p.parts >= parts) return p.turns to upto
        val sd = OfflineSpeakerDiarization(config = cfg)
        val voices = if (parts > 1) SpeakerEmbeddingExtractor(config = embCfg) else null
        try {
            val buf = FloatArray((PART_MS * 16).toInt())
            var part = p.parts
            var n = 0
            fun finishPart() {
                val audio = if (n == buf.size) buf else buf.copyOf(n)
                val base = part * PART_MS
                val out = sd.processWithCallback(audio, { done, total, _ ->
                    if (total > 0) progress((part + 0.2f + 0.8f * done / total) / parts); 0
                }, 0L)
                val local = out.map { Turn((it.start * 1000).toLong(), (it.end * 1000).toLong(), it.speaker) }
                // Match this part's people to the people already heard, the one who talks most first.
                val talk = local.groupBy { it.speaker }.mapValues { (_, ts) -> ts.sumOf { it.endMs - it.startMs } }
                val map = HashMap<Int, Int>()
                for (who in talk.keys.sortedByDescending { talk.getValue(it) }) {
                    map[who] = if (voices == null) who else book.place(print(voices, audio, local.filter { it.speaker == who }))
                }
                local.forEach { p.turns.add(Turn(base + it.startMs, base + it.endMs, map.getValue(it.speaker))) }
                part++; n = 0
                p.parts = part; p.book = book.save()
                if (parts > 1) p.write(state)
            }
            Audio.decode16k(file, fromMs = p.parts * PART_MS) { pcm, _ ->
                var i = 0
                while (i < pcm.size && part < parts) {
                    val take = minOf(pcm.size - i, buf.size - n)
                    for (k in 0 until take) buf[n + k] = pcm[i + k] / 32768f
                    n += take; i += take
                    progress((part + 0.2f * n / buf.size) / parts)
                    if (n == buf.size) finishPart()
                }
                part < parts
            }
            if (n > 16000 && part < parts) finishPart() // the last, shorter part
            return p.turns to upto
        } finally {
            sd.release(); voices?.release()
        }
    }

    /** A voice print from up to [PRINT_MS] of one person's longest turns in this part, or null if too little. */
    private fun print(x: SpeakerEmbeddingExtractor, audio: FloatArray, turns: List<Turn>): FloatArray? {
        val s = x.createStream()
        try {
            var left = PRINT_MS
            for (t in turns.sortedByDescending { it.endMs - it.startMs }) {
                if (left <= 0) break
                val a = (t.startMs * 16).toInt().coerceIn(0, audio.size)
                val b = (minOf(t.endMs, t.startMs + left) * 16).toInt().coerceIn(a, audio.size)
                if (b > a) s.acceptWaveform(audio.copyOfRange(a, b), 16000)
                left -= t.endMs - t.startMs
            }
            s.inputFinished()
            return if (x.isReady(s)) x.compute(s) else null
        } finally { s.release() }
    }

    private const val PRINT_MS = 30_000L

    /** Voice-print distance at which two turns count as different people (sherpa-onnx's default). */
    private const val THRESHOLD = 0.5f
}

class SpeakersWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result = withContext(Dispatchers.Default) {
        val ctx = applicationContext
        val id = inputData.getString("id") ?: return@withContext Result.failure()
        val lib = Library.get(ctx)
        val r = lib.get(id) ?: return@withContext Result.success()
        // The original recording: voices are clearer for this before noise removal.
        val file = r.audioFile?.let { File(lib.dir, it) }?.takeIf { it.exists() } ?: lib.listen(r)
            ?: return@withContext Result.failure()
        try {
            if (!Models.installed(ctx, SpeechModel.SPEAKERS)) {
                setProgress(workDataOf("p" to 0f, "dl" to true))
                Models.fetch(ctx, SpeechModel.SPEAKERS) { setProgress(workDataOf("p" to it, "dl" to true)) }
            }
            val (turns, upto) = Speakers.diarize(ctx, id, file, inputData.getInt("count", 0)) { setProgressAsync(workDataOf("p" to it)) }
            lib.update(id) { it.copy(segments = Turns.assign(it.segments, turns, upto), speakerNames = emptyList()) }
            Speakers.saved(ctx, id).delete()
            Result.success(workDataOf("cut" to (upto < r.durationMs - 1000)))
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e // cancelled by the person: not a failure, no retry
        } catch (e: Throwable) {
            Log.w("Speakers", "speaker labels failed", e)
            if (e is OutOfMemoryError || runAttemptCount >= 2) { Speakers.saved(ctx, id).delete(); Result.failure() } else Result.retry()
        }
    }
}
