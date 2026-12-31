package org.navgurukul.awaaz.audio

import android.content.Context
import android.os.StatFs
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.navgurukul.awaaz.Analytics
import org.navgurukul.awaaz.Settings
import org.navgurukul.awaaz.data.Library
import java.io.BufferedInputStream
import java.io.DataInputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

/** Starts and stops "Clean sound" jobs. The job makes `<id>.clean.m4a` and leaves the original alone. */
object Clean {
    fun workName(id: String) = "clean-$id"

    fun start(ctx: Context, id: String, o: CleanOptions = Settings.cleanOptions(ctx)) {
        Library.get(ctx).update(id) { it.copy(cleanFailed = false) } ?: return
        val req = OneTimeWorkRequestBuilder<CleanWorker>()
            .setInputData(workDataOf("id" to id, "noise" to o.noise, "hum" to o.hum, "voice" to o.voice, "level" to o.level))
            .addTag("clean").build()
        // A new choice of options replaces a job already running for this recording.
        WorkManager.getInstance(ctx).enqueueUniqueWork(workName(id), ExistingWorkPolicy.REPLACE, req)
    }

    fun cancel(ctx: Context, id: String) = WorkManager.getInstance(ctx).cancelUniqueWork(workName(id))

    /** Removes the clean copy (the person can make it again). */
    fun remove(ctx: Context, id: String) {
        cancel(ctx, id)
        val lib = Library.get(ctx)
        lib.get(id)?.cleanFile?.let { File(lib.dir, it).delete() }
        lib.update(id) { it.copy(cleanFile = null, useClean = false, cleanFailed = false) }
    }

    fun options(d: Data) = CleanOptions(d.getInt("noise", 2), d.getBoolean("hum", true), d.getBoolean("voice", true), d.getBoolean("level", true))
}

/**
 * Two passes, so the loudness can be set for the whole recording at once (no volume jumps):
 * 1. decode → 48 kHz mono → RNNoise → hum → voice EQ → compressor; measure loudness; keep as 16-bit PCM (half scale,
 *    for headroom) in a temporary file.
 * 2. temporary PCM → gain to the target loudness → peak limiter → AAC `.m4a`.
 */
class CleanWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result = withContext(Dispatchers.Default) {
        val ctx = applicationContext
        val lib = Library.get(ctx)
        val id = inputData.getString("id") ?: return@withContext Result.failure()
        val rec = lib.get(id) ?: return@withContext Result.success()
        val src = lib.audio(rec) ?: return@withContext fail(lib, id, null)
        val o = Clean.options(inputData)
        // Per-run names: a replaced job may still be finishing while the new one starts.
        val run = this@CleanWorker.id.toString().take(8)
        val pcm = File(ctx.cacheDir, "$id.clean.$run.pcm")
        val tmp = File(ctx.cacheDir, "$id.clean.$run.part.m4a") // cache: the system clears leftovers if we are killed
        val out = File(lib.dir, "$id.clean.m4a")
        try {
            val durMs = Audio.durationMs(src).takeIf { it > 0 } ?: rec.durationMs.coerceAtLeast(1)
            val need = durMs / 1000 * CLEAN_RATE * 2 + durMs / 1000 * 12_000 + 20_000_000
            if (free(ctx.cacheDir) < need) throw IOException("not enough space")

            // Pass 1
            val loud = Loudness()
            val noise = if (o.noise > 0 && RnNoise.available) RnNoise() else null
            val mix = o.noiseMix
            val hum = HumRemover(); val eq = VoiceEq(); val comp = Compressor()
            val frame = FloatArray(RnNoise.FRAME); val dryPrev = FloatArray(RnNoise.FRAME); val dry = FloatArray(RnNoise.FRAME)
            var fill = 0
            var resampler: To48k? = null; var key = 0
            var lastP = -1
            DataOutStream(pcm).use { w ->
                fun flushFrame(n: Int) {
                    if (noise != null) {
                        frame.copyInto(dry)
                        noise.process(frame)
                        // RNNoise output is one frame late: mix with the previous dry frame so they line up.
                        for (i in 0 until n) frame[i] = dryPrev[i] * (1 - mix) + frame[i] * mix
                        dry.copyInto(dryPrev)
                    }
                    for (i in 0 until n) {
                        var x = frame[i]
                        if (o.hum) x = hum.process(x)
                        if (o.voice) x = eq.process(x)
                        if (o.level) x = comp.process(x)
                        loud.add(x)
                        w.writeShort((x * 0.5f).toInt().coerceIn(-32768, 32767))
                    }
                }
                Audio.decodeRaw(src) { sh, rate, ch, ms ->
                    if (resampler == null || key != rate * 16 + ch) { resampler = To48k(rate, ch); key = rate * 16 + ch }
                    for (x in resampler!!.process(sh)) {
                        frame[fill++] = x
                        if (fill == RnNoise.FRAME) { flushFrame(fill); fill = 0 }
                    }
                    val p = (ms * 70 / durMs).toInt().coerceIn(0, 70)
                    if (p != lastP) { lastP = p; setProgressAsync(workDataOf("p" to p / 100f)) }
                    !isStopped
                }
                if (noise == null) { if (fill > 0) flushFrame(fill) }
                else {
                    // RNNoise needs whole frames: pad the last one, then push one silent frame to get the delayed tail out.
                    if (fill > 0) { frame.fill(0f, fill); flushFrame(RnNoise.FRAME) }
                    frame.fill(0f); flushFrame(RnNoise.FRAME)
                }
            }
            noise?.close()
            if (isStopped) return@withContext Result.failure()

            // Pass 2
            val gain = 2f * (if (o.level) loud.gainTo() else 1f)
            val limiter = Limiter()
            val total = pcm.length() / 2
            var done = 0L
            AacWriter(tmp).use { enc ->
                DataInputStream(BufferedInputStream(pcm.inputStream(), 1 shl 16)).use { inp ->
                    val bytes = ByteArray(8192); val buf = ShortArray(4096)
                    while (!isStopped) {
                        val want = minOf(bytes.size.toLong(), (total - done) * 2).toInt()
                        if (want <= 0) break
                        inp.readFully(bytes, 0, want)
                        val n = want / 2
                        for (i in 0 until n) {
                            val v = ((bytes[2 * i + 1].toInt() shl 8) or (bytes[2 * i].toInt() and 0xff)).toShort()
                            buf[i] = limiter.process(v * gain).toInt().coerceIn(-32768, 32767).toShort()
                        }
                        enc.write(buf, n); done += n
                        val p = 70 + (done * 30 / total.coerceAtLeast(1)).toInt()
                        if (p != lastP) { lastP = p; setProgressAsync(workDataOf("p" to p / 100f)) }
                    }
                }
                if (isStopped) return@withContext Result.failure()
                enc.finish()
            }
            pcm.delete()
            if (lib.get(id) == null) { tmp.delete(); return@withContext Result.success() } // deleted meanwhile
            if (!tmp.renameTo(out)) tmp.copyTo(out, overwrite = true)
            lib.update(id) { it.copy(cleanFile = out.name, useClean = true, cleanFailed = false) }
            Analytics.event(ctx, "sound_cleaned", "minutes" to Analytics.minutes(durMs))
            Log.i(TAG, "cleaned $id: ${durMs / 1000}s, noise=${noise != null}")
            Result.success()
        } catch (e: Exception) {
            fail(lib, id, e)
        } finally {
            pcm.delete(); tmp.delete()
        }
    }

    private fun fail(lib: Library, id: String, e: Exception?): Result {
        Log.e(TAG, "Clean sound failed for $id", e)
        lib.update(id) { it.copy(cleanFailed = true) }
        return Result.failure()
    }

    private fun free(dir: File) = runCatching { StatFs(dir.path).availableBytes }.getOrDefault(Long.MAX_VALUE)

    /** Little-endian 16-bit writer. */
    private class DataOutStream(f: File) : AutoCloseable {
        private val o = FileOutputStream(f)
        private val b = ByteArray(1 shl 16); private var n = 0
        fun writeShort(v: Int) {
            b[n++] = v.toByte(); b[n++] = (v shr 8).toByte()
            if (n == b.size) { o.write(b, 0, n); n = 0 }
        }
        override fun close() { o.write(b, 0, n); n = 0; o.close() }
    }

    companion object { private const val TAG = "Clean" }
}
