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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.zip.GZIPInputStream
import java.util.zip.ZipInputStream

/** One place a pack can be downloaded from, and its size there (the same file, packed a little differently). */
data class Source(val url: String, val bytes: Long)

/**
 * Offline speech packs. Not bundled in the app: each is downloaded once, when the person asks for it. Each TinyASR pack
 * (Apache 2.0, github.com/dkaraush/tinyasr) writes several languages, for recordings and for voice typing alike. Which
 * pack a language uses follows TinyASR's own demo. Why TinyASR: docs/speech-engine.md.
 * [sha256] is of the unpacked file for speech packs, of the zip for [SPEAKERS].
 */
enum class SpeechModel(val dir: String, val langs: List<String>, val sha256: String, val sources: List<Source>) {
    NORTH("tinyasr-hi-mr-ur-1", listOf("hi", "mr", "ur"), "8b936c34c4aa1857425c016e5e304db87419129d3509835fd539ade5ddd4a133",
        tinyasr("hi-mr-ur", 31_845_599, 31_845_582)),
    ENGLISH("tinyasr-en-ru-uk-1", listOf("en"), "78ab8bfdf294829dcc804ec9403283bb9ce4e69483ea59812c49ea5934b7ee69",
        tinyasr("en-ru-uk", 33_400_935, 33_400_935)),
    EAST("tinyasr-gu-bn-pa-si-or-as-1", listOf("bn", "gu", "or", "pa", "as"), "51e11a0bd0b8f4d5ca1f5fd30211fb9f5f06e9de6a19a7a14af079e7c96bbab1",
        tinyasr("gu-bn-pa-si-or-as", 38_290_793, 38_290_793)),
    SOUTH("tinyasr-ta-te-kn-ml-1", listOf("te", "ta", "kn", "ml"), "f00f25e36f8c93b2fa5dc013551082da6084efc23154eab9f60aaf35500659e4",
        tinyasr("ta-te-kn-ml", 38_749_394, 38_749_394)),
    /** Not a language: tells speakers apart (pyannote segmentation + 3D-Speaker CAM++), for any language. */
    SPEAKERS("awaaz-speakers-v1", emptyList(), "b2bd8bdac8e369f9c898844481e50e5d4338d3680577d553185510f29817ee6f",
        listOf(Source("https://github.com/navgurukul/awaaz-models/releases/download/v2/awaaz-speakers-v1.zip", 28_433_861)));

    /** A speech-to-text pack (every entry except [SPEAKERS]). */
    val isSpeech get() = this != SPEAKERS
    val sizeMb get() = ((sources[0].bytes + 500_000) / 1_000_000).toInt()
    /** Its languages as their speakers write them: "हिन्दी, मराठी, اردو". */
    val languageNames get() = langs.joinToString(", ") { Languages.name(it) }

    companion object {
        /** The pack that writes [lang] ("hi", "hi-Deva"…). */
        fun of(lang: String?) = entries.firstOrNull { lang != null && Languages.base(lang) in it.langs } ?: NORTH
        val speech get() = entries.filter { it.isSpeech }
    }
}

/** TinyASR's own repository first, then its page on Hugging Face; both fixed to one version. */
private fun tinyasr(name: String, github: Long, huggingFace: Long) = listOf(
    Source("https://raw.githubusercontent.com/dkaraush/tinyasr/c2e03f26442ab2e4b9e14c3919a85eede2f86d84/models/$name.tzf.gz", github),
    Source("https://huggingface.co/TelegramMessenger/TinyASR/resolve/0b8ad96c026b90e3d47e20fa2b3d7b0c87a68239/models/$name.tzf.gz", huggingFace),
)

object Models {
    private const val TAG = "Models"
    fun root(ctx: Context) = File(ctx.filesDir, "models").apply { mkdirs() }
    fun dir(ctx: Context, m: SpeechModel) = File(root(ctx), m.dir)
    fun installed(ctx: Context, m: SpeechModel) = File(dir(ctx, m), ".ok").exists()

    fun download(ctx: Context, m: SpeechModel) {
        val req = OneTimeWorkRequestBuilder<DownloadWorker>()
            .setInputData(workDataOf("model" to m.name))
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .addTag("model").build()
        WorkManager.getInstance(ctx).enqueueUniqueWork(workName(m), ExistingWorkPolicy.KEEP, req)
    }

    fun cancel(ctx: Context, m: SpeechModel) = WorkManager.getInstance(ctx).cancelUniqueWork(workName(m))

    fun workName(m: SpeechModel) = "model-${m.name}"

    /** Speech packs of older versions (Vosk, IndicConformer, Parakeet: up to 370 MB). Nothing can use them any more. */
    fun removeOld(ctx: Context) {
        val old = listOf("awaaz-hi-indicconformer-int8", "awaaz-en-parakeet-110m-int8", "vosk-model-small-hi-0.22", "vosk-model-small-en-in-0.4")
        old.forEach { File(root(ctx), it).deleteRecursively(); File(ctx.cacheDir, "$it.zip.part").delete() }
    }

    fun delete(ctx: Context, m: SpeechModel) {
        synchronized(this) { if (loadedName == m) drop() }
        dir(ctx, m).deleteRecursively()
    }

    // One speech pack in memory at a time (about 120 MB). A job still using the old one keeps it until it lets go.
    private var loaded: TinyAsr.Pack? = null
    private var loadedName: SpeechModel? = null
    private fun drop() { loaded?.retire(); loaded = null; loadedName = null }

    /**
     * The speech pack, ready to use, for as long as [use] runs. Call from a thread of our own: see [TinyAsr.useFastCores].
     */
    fun <T> withPack(ctx: Context, m: SpeechModel, threads: Int, use: (TinyAsr.Pack) -> T): T {
        val pack = synchronized(this) {
            val p = loaded?.takeIf { loadedName == m } ?: run {
                drop()
                TinyAsr.Pack(File(dir(ctx, m), PACK).path, vadFile(ctx).path, threads).also { loaded = it; loadedName = m }
            }
            p.hold()
        }
        try { return use(pack) } finally { pack.letGo() }
    }

    private const val PACK = "model.tzf"
    private const val VAD_BYTES = 2_204_103L

    /** The voice detector ships inside the app; the engine wants it as a file. */
    private fun vadFile(ctx: Context): File = File(root(ctx), "silero_vad.onnx").also { f ->
        if (f.length() != VAD_BYTES) {
            val tmp = File(f.path + ".tmp")
            ctx.assets.open("speech/silero_vad.onnx").use { i -> tmp.outputStream().use { i.copyTo(it) } }
            tmp.renameTo(f)
        }
    }

    /** Leave a core free on small phones so the app stays responsive. */
    fun threads() = (Runtime.getRuntime().availableProcessors() / 2).coerceIn(1, 4)

    /** Download with resume (Range), unpack into a temp folder, check SHA-256, then move into place. */
    internal suspend fun fetch(ctx: Context, m: SpeechModel, progress: suspend (Float) -> Unit) = withContext(Dispatchers.IO) {
        var lastError: Exception? = null
        for ((i, src) in m.sources.withIndex()) {
            val part = File(ctx.cacheDir, "${m.dir}.$i.part") // each source packs the file its own way: never mix them
            try {
                downloadTo(src.url, part, src.bytes, progress)
                if (part.length() != src.bytes) { if (part.length() > src.bytes) part.delete(); throw IllegalStateException("incomplete") }
                unpack(ctx, m, part)
                m.sources.indices.forEach { File(ctx.cacheDir, "${m.dir}.$it.part").delete() }
                return@withContext
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "download from ${src.url} failed", e); lastError = e
            }
        }
        throw lastError ?: IllegalStateException("no source")
    }

    private fun unpack(ctx: Context, m: SpeechModel, part: File) {
        val tmp = File(root(ctx), m.dir + ".tmp").apply { deleteRecursively(); mkdirs() }
        try {
            if (m.isSpeech) {
                val f = File(tmp, PACK)
                GZIPInputStream(part.inputStream().buffered()).use { z -> f.outputStream().use { z.copyTo(it) } }
                check(sha256(f) == m.sha256) { "checksum mismatch" }
            } else {
                check(sha256(part) == m.sha256) { "checksum mismatch" }
                unzip(part, tmp)
            }
        } catch (e: Exception) {
            tmp.deleteRecursively()
            if (e !is java.io.IOException || e is java.util.zip.ZipException) part.delete() // damaged, not a full phone: start over
            throw e
        }
        File(tmp, ".ok").writeText(m.dir)
        val dst = dir(ctx, m)
        dst.deleteRecursively()
        if (!tmp.renameTo(dst)) throw IllegalStateException("could not move model into place")
    }

    private fun unzip(zip: File, into: File) = ZipInputStream(zip.inputStream().buffered()).use { zin ->
        while (true) {
            val e = zin.nextEntry ?: break
            val rel = e.name.substringAfter('/', "") // drop the top folder
            if (rel.isEmpty()) continue
            val out = File(into, rel)
            if (!out.canonicalPath.startsWith(into.canonicalPath + File.separator)) throw SecurityException("bad zip entry")
            if (e.isDirectory) out.mkdirs() else { out.parentFile?.mkdirs(); FileOutputStream(out).use { zin.copyTo(it) } }
        }
    }

    private suspend fun downloadTo(url: String, part: File, total: Long, progress: suspend (Float) -> Unit) {
        var have = if (part.exists()) part.length() else 0L
        if (have >= total) return
        val c = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 20_000; readTimeout = 30_000; instanceFollowRedirects = true
            if (have > 0) setRequestProperty("Range", "bytes=$have-")
        }
        try {
            val code = c.responseCode
            if (code == 200 && have > 0) { part.delete(); have = 0 } // server ignored Range: start over
            else if (code != 200 && code != 206) throw IllegalStateException("HTTP $code")
            FileOutputStream(part, have > 0).use { out ->
                c.inputStream.use { inp ->
                    val buf = ByteArray(64 * 1024)
                    var lastReport = 0L
                    while (true) {
                        val n = inp.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n); have += n
                        if (have - lastReport > 512 * 1024) { lastReport = have; progress(have.toFloat() / total) }
                    }
                }
            }
        } finally { c.disconnect() }
    }

    private fun sha256(f: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        f.inputStream().buffered().use { s -> val b = ByteArray(64 * 1024); while (true) { val n = s.read(b); if (n < 0) break; md.update(b, 0, n) } }
        return md.digest().joinToString("") { "%02x".format(it) }
    }
}

class DownloadWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        val m = inputData.getString("model")?.let { n -> SpeechModel.entries.firstOrNull { it.name == n } }
            ?: return Result.failure() // queued by an older version, for a pack that is gone
        if (Models.installed(applicationContext, m)) return Result.success()
        return try {
            Models.fetch(applicationContext, m) { setProgress(workDataOf("p" to it)) }
            if (m.isSpeech) Transcription.startQueued(applicationContext, m)
            Result.success()
        } catch (e: Exception) {
            if (runAttemptCount < 5) Result.retry() else Result.failure()
        }
    }
}
