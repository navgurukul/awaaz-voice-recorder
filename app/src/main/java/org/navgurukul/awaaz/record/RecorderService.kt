package org.navgurukul.awaaz.record

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.MediaRecorder
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.StatFs
import android.os.SystemClock
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.navgurukul.awaaz.Analytics
import org.navgurukul.awaaz.MainActivity
import org.navgurukul.awaaz.R
import org.navgurukul.awaaz.Settings
import org.navgurukul.awaaz.data.Library
import org.navgurukul.awaaz.data.Recording
import org.navgurukul.awaaz.transcribe.Transcription
import java.io.File

/** What the recorder is doing, for the screen and the notification. */
data class RecState(
    val phase: Phase = Phase.IDLE,
    val id: String? = null,
    val elapsedMs: Long = 0,
    /** Recent sound levels, 0..1, newest last. */
    val levels: List<Float> = emptyList(),
    val silenced: Boolean = false,
    val lowStorage: Boolean = false,
    /** Flags set so far (ms from the start). */
    val marks: List<Long> = emptyList(),
    /** Set once when a recording is saved, so the screen can open it. */
    val savedId: String? = null,
    val error: Int? = null,
    /** A recording whose save failed: its audio is kept, and the screen offers "Try again". */
    val unsavedId: String? = null,
) {
    enum class Phase { IDLE, RECORDING, PAUSED, SAVING }
}

/**
 * Records in a foreground service so it keeps going with the screen off or another app open.
 * Writes AAC in ADTS frames (`<id>.aac`), which stays playable up to the last frame if the app is killed;
 * on stop it becomes `<id>.m4a` and a [Recording] is saved. [recoverUnfinished] handles the killed case.
 */
class RecorderService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var recorder: MediaRecorder? = null
    private var ticker: Job? = null
    private var wake: PowerManager.WakeLock? = null
    private var startedAt = 0L      // elapsedRealtime when the current running stretch began
    private var bankedMs = 0L       // time recorded before the last pause
    private var aac: File? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> start()
            ACTION_PAUSE -> pause()
            ACTION_RESUME -> resume()
            ACTION_STOP -> stop()
            ACTION_MARK -> mark()
            else -> if (recorder == null) stopSelf() // restarted by the system with no recording: nothing to do
        }
        return START_NOT_STICKY
    }

    private fun start() {
        if (recorder != null) return
        val lib = Library.get(this)
        var id = Library.newId()
        // Never reuse an id (the clock can go back): a new recording must not land on an old one's files.
        while (lib.get(id) != null || File(lib.dir, "$id.aac").exists() || File(lib.dir, "$id.m4a").exists())
            id = "r${id.removePrefix("r").toLong() + 1}"
        activeId = id // before the file exists, so recovery never takes the file being recorded
        val file = File(lib.dir, "$id.aac")
        val quality = Settings.quality(this)
        val natural = Settings.naturalMic(this)
        goForeground(id, RecState.Phase.RECORDING)
        val r = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(this) else @Suppress("DEPRECATION") MediaRecorder()
        try {
            r.setAudioSource(micSource(natural))
            r.setOutputFormat(MediaRecorder.OutputFormat.AAC_ADTS)
            r.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            r.setAudioChannels(1)
            r.setAudioSamplingRate(if (quality == 0) 44_100 else 48_000)
            r.setAudioEncodingBitRate(when (quality) { 0 -> 64_000; 1 -> 128_000; else -> 256_000 })
            r.setOutputFile(file.path)
            r.prepare()
            r.start()
        } catch (e: Exception) {
            Log.e(TAG, "Could not start recording", e)
            runCatching { r.release() }
            file.delete()
            activeId = null
            _state.value = RecState(error = R.string.err_mic_busy)
            stopSelfCleanly()
            return
        }
        recorder = r; aac = file
        wake = (getSystemService(POWER_SERVICE) as PowerManager)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "awaaz:recording").apply { acquire(12 * 60 * 60 * 1000L) }
        bankedMs = 0; startedAt = SystemClock.elapsedRealtime()
        _state.value = RecState(RecState.Phase.RECORDING, id)
        ticker = scope.launch { tick() }
    }

    private suspend fun tick() {
        var n = 0
        while (currentCoroutineContext().isActive) {
            val r = recorder ?: break
            val st = _state.value
            if (st.phase == RecState.Phase.RECORDING) {
                val amp = runCatching { r.maxAmplitude }.getOrDefault(0)
                val level = (kotlin.math.sqrt(amp / 32767f)).coerceIn(0f, 1f)
                val silenced = Build.VERSION.SDK_INT >= 29 && runCatching { r.activeRecordingConfiguration?.isClientSilenced }.getOrNull() == true
                val free = if (n % 50 == 0) freeBytes() else -1L
                if (free in 0L until STOP_BYTES) { stop(); break }
                _state.value = st.copy(
                    elapsedMs = bankedMs + SystemClock.elapsedRealtime() - startedAt,
                    levels = (st.levels + level).takeLast(120),
                    silenced = silenced,
                    lowStorage = if (free >= 0) free < WARN_BYTES else st.lowStorage,
                )
                if (n % 10 == 0) notifyState()
            }
            n++
            delay(100)
        }
    }

    /** "Unprocessed" where the phone supports it (no noise filter or automatic level), else the voice-recognition mic. */
    private fun micSource(natural: Boolean): Int {
        if (!natural) return MediaRecorder.AudioSource.MIC
        val am = getSystemService(AUDIO_SERVICE) as android.media.AudioManager
        val raw = am.getProperty(android.media.AudioManager.PROPERTY_SUPPORT_AUDIO_SOURCE_UNPROCESSED) == "true"
        return if (raw) MediaRecorder.AudioSource.UNPROCESSED else MediaRecorder.AudioSource.VOICE_RECOGNITION
    }

    private fun mark() {
        val st = _state.value
        if (st.phase != RecState.Phase.RECORDING && st.phase != RecState.Phase.PAUSED) return
        val now = if (st.phase == RecState.Phase.RECORDING) bankedMs + SystemClock.elapsedRealtime() - startedAt else bankedMs
        if (st.marks.lastOrNull()?.let { now - it < 1000 } == true) return // double tap
        _state.value = st.copy(marks = st.marks + now)
    }

    private fun pause() {
        val r = recorder ?: return
        if (_state.value.phase != RecState.Phase.RECORDING) return
        runCatching { r.pause() }
        bankedMs += SystemClock.elapsedRealtime() - startedAt
        _state.value = _state.value.copy(phase = RecState.Phase.PAUSED, elapsedMs = bankedMs)
        notifyState()
    }

    private fun resume() {
        val r = recorder ?: return
        if (_state.value.phase != RecState.Phase.PAUSED) return
        runCatching { r.resume() }
        startedAt = SystemClock.elapsedRealtime()
        _state.value = _state.value.copy(phase = RecState.Phase.RECORDING)
        notifyState()
    }

    private fun stop() {
        val r = recorder ?: return stopSelfCleanly()
        val id = _state.value.id ?: return stopSelfCleanly()
        val file = aac ?: return stopSelfCleanly()
        recorder = null
        ticker?.cancel()
        _state.value = _state.value.copy(phase = RecState.Phase.SAVING)
        runCatching { r.stop() }.onFailure { Log.w(TAG, "stop failed (very short recording?)", it) }
        r.release()
        val marks = _state.value.marks
        scope.launch(Dispatchers.IO) {
            val app = applicationContext
            try {
                report(app, finish(app, id, file, getString(R.string.default_title), recovered = false, marks = marks), marks, id)
            } finally {
                if (activeId == id) activeId = null
            }
            launch(Dispatchers.Main) { stopSelfCleanly() }
        }
    }

    private fun stopSelfCleanly() {
        wake?.let { if (it.isHeld) it.release() }; wake = null
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        // Killed while recording (rare for a foreground service): keep what we have.
        recorder?.let { r -> runCatching { r.stop() }; r.release(); activeId = null } // its .aac is now recoverable
        recorder = null
        wake?.let { if (it.isHeld) it.release() }
        if (_state.value.phase == RecState.Phase.RECORDING || _state.value.phase == RecState.Phase.PAUSED) _state.value = RecState()
        scope.cancel()
        super.onDestroy()
    }

    private fun freeBytes(): Long = runCatching { StatFs(filesDir.path).availableBytes }.getOrDefault(Long.MAX_VALUE)

    // ---- notification ----

    private fun goForeground(id: String, phase: RecState.Phase) {
        ensureChannel(this)
        val n = buildNotification(phase, 0)
        val type = if (Build.VERSION.SDK_INT >= 30) ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else 0
        ServiceCompat.startForeground(this, NOTIF_ID, n, type)
    }

    private fun notifyState() {
        val st = _state.value
        if (st.phase != RecState.Phase.RECORDING && st.phase != RecState.Phase.PAUSED) return
        runCatching {
            getSystemService(NotificationManager::class.java).notify(NOTIF_ID, buildNotification(st.phase, st.elapsedMs))
        }
    }

    private fun buildNotification(phase: RecState.Phase, elapsed: Long): Notification {
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java)
            .setAction(MainActivity.ACTION_SHOW_RECORDER).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE)
        fun act(a: String) = PendingIntent.getService(this, a.hashCode(), Intent(this, RecorderService::class.java).setAction(a),
            PendingIntent.FLAG_IMMUTABLE)
        val paused = phase == RecState.Phase.PAUSED
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_mic)
            .setContentTitle(getString(if (paused) R.string.notif_paused else R.string.notif_recording))
            .setContentText(formatElapsed(elapsed))
            .setOngoing(true).setOnlyAlertOnce(true).setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setContentIntent(open)
            .addAction(0, getString(if (paused) R.string.resume else R.string.pause), act(if (paused) ACTION_RESUME else ACTION_PAUSE))
            .addAction(0, getString(R.string.stop_save), act(ACTION_STOP))
            .build()
    }

    companion object {
        private const val TAG = "Recorder"
        const val ACTION_START = "start"; const val ACTION_PAUSE = "pause"; const val ACTION_RESUME = "resume"; const val ACTION_STOP = "stop"; const val ACTION_MARK = "mark"
        private const val CHANNEL = "recording"
        private const val NOTIF_ID = 1
        private const val WARN_BYTES = 200L * 1024 * 1024
        private const val STOP_BYTES = 50L * 1024 * 1024
        private const val MIN_MS = 500L

        private val _state = MutableStateFlow(RecState())
        val state: StateFlow<RecState> = _state.asStateFlow()

        fun send(ctx: Context, action: String) {
            val i = Intent(ctx, RecorderService::class.java).setAction(action)
            if (action == ACTION_START) androidx.core.content.ContextCompat.startForegroundService(ctx, i) else ctx.startService(i)
        }

        fun consumeSaved() { _state.value = _state.value.copy(savedId = null, error = null) }

        fun ensureChannel(ctx: Context) {
            if (Build.VERSION.SDK_INT >= 26) ctx.getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel(CHANNEL, ctx.getString(R.string.channel_recording), NotificationManager.IMPORTANCE_LOW))
        }

        fun formatElapsed(ms: Long): String {
            val s = ms / 1000
            return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%02d:%02d".format(s / 60, s % 60)
        }

        /** What [finish] did with a recording. */
        sealed interface Finish {
            data class Saved(val rec: Recording) : Finish
            /** Nothing usable was recorded; its files are gone. */
            data object TooShort : Finish
            /** The list entry could not be written (most often a full phone). The audio is kept for [retrySave]
             *  and for [recoverUnfinished] at the next start. */
            data object Failed : Finish
        }

        /** Seams for tests: Robolectric has no real audio decoder. */
        internal var remux: (File, File) -> Unit = { src, dst -> Audio.adtsToM4a(src, dst) }
        internal var duration: (File) -> Long = { Audio.durationMs(it) }

        /** Smaller than this, a file whose length can't be read holds no real sound (64 ms at the highest quality). */
        private const val TINY_BYTES = 2L * 1024
        /** The recording being made right now; recovery never touches its files. Set before its file is created. */
        @Volatile private var activeId: String? = null
        private val finishLock = Any()
        private val retryScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        /** Flags of recordings waiting for "Try again", so a retry keeps them. */
        private val unsavedMarks = java.util.concurrent.ConcurrentHashMap<String, List<Long>>()

        /**
         * `.aac` → `.m4a` + saved [Recording]. The `.aac` is deleted only after the recording's `.json` is safely
         * written; until then it is the copy that counts. If the `.aac` is gone but an `.m4a` was left by an
         * interrupted save, that `.m4a` is used.
         */
        fun finish(ctx: Context, id: String, aac: File, titlePrefix: String, recovered: Boolean, marks: List<Long> = emptyList()): Finish =
            synchronized(finishLock) {
                val lib = Library.get(ctx)
                lib.get(id)?.let { done -> if (lib.audio(done) != null) { if (done.audioFile != aac.name) aac.delete(); return Finish.Saved(done) } }
                val m4a = File(lib.dir, "$id.m4a")
                val hasAac = aac.length() > 0
                // An .m4a about the size of the .aac is a whole copy (ADTS and MP4 framing differ by a few percent);
                // a much smaller one is a cut-short conversion and must never replace the original.
                fun whole(f: File) = f.length() > 0 && (!hasAac || f.length() >= aac.length() * 9 / 10)
                // The copy is written to .m4a.tmp and moved into place only when complete, so a failed try leaves only
                // its own temp file (removed here) and never touches an .m4a from an earlier, interrupted save.
                val converted = hasAac && runCatching { remux(aac, m4a) }.onFailure { Log.e(TAG, "remux failed", it) }.isSuccess &&
                    whole(m4a)
                File(m4a.path + ".tmp").delete()
                val keep = when { converted || whole(m4a) -> m4a; hasAac -> aac; m4a.length() > 0 -> m4a; else -> null }
                if (keep == null) { aac.delete(); return Finish.TooShort }
                val dur = duration(keep)
                // Delete only on proof it is too short: a length that was read and is under half a second, or a file
                // too small to hold that much. A length that can't be read (0) is not proof.
                if ((dur in 1 until MIN_MS) || (dur <= 0 && keep.length() < TINY_BYTES)) {
                    aac.delete(); m4a.delete(); return Finish.TooShort
                }
                val created = id.removePrefix("r").toLongOrNull() ?: System.currentTimeMillis()
                val rec = Recording(id = id, title = Library.defaultTitle(titlePrefix, created), createdAt = created,
                    durationMs = dur.coerceAtLeast(0), audioFile = keep.name, lang = Settings.speechLang(ctx), recovered = recovered,
                    marks = marks.filter { it < dur })
                if (!lib.save(rec)) {
                    // Keep the original; drop the copy (it can be made again) to give the phone back some space.
                    if (keep == m4a && hasAac) m4a.delete()
                    return Finish.Failed
                }
                if (keep == m4a) aac.delete() else m4a.delete() // only now that the entry is safely written
                Finish.Saved(rec)
            }

        /** Tells the screen how a save went, and starts what follows a saved recording. */
        internal fun report(ctx: Context, result: Finish, marks: List<Long>, id: String? = null) {
            val unsaved = id ?: _state.value.id
            if (result is Finish.Failed && unsaved != null) unsavedMarks[unsaved] = marks
            // A "Try again" that ends while another recording runs or saves must not wipe that recording's state.
            _state.update { st ->
                if (st.phase != RecState.Phase.IDLE && st.id != unsaved) st else when (result) {
                    is Finish.Saved -> RecState(savedId = result.rec.id)
                    Finish.TooShort -> RecState(error = R.string.err_too_short)
                    Finish.Failed -> RecState(error = R.string.err_save_failed, unsavedId = unsaved)
                }
            }
            if (result !is Finish.Saved) return
            val rec = result.rec
            unsavedMarks.remove(rec.id)
            runCatching {
                Analytics.event(ctx, "recording_saved", "minutes" to Analytics.minutes(rec.durationMs))
                Settings.updateRateAsk(ctx) { a -> a.didSomething() }
                Transcription.autoStart(ctx, rec)
                if (Settings.autoClean(ctx)) org.navgurukul.awaaz.audio.Clean.start(ctx, rec.id)
            }.onFailure { Log.w(TAG, "after-save steps failed", it) }
        }

        /** "Try again" after a failed save. */
        fun retrySave(ctx: Context, id: String) {
            val app = ctx.applicationContext
            _state.update { st -> if (st.phase == RecState.Phase.IDLE) RecState() else st }
            retryScope.launch {
                val marks = unsavedMarks[id].orEmpty()
                val aac = File(Library.get(app).dir, "$id.aac")
                report(app, finish(app, id, aac, app.getString(R.string.default_title), recovered = false, marks = marks), marks, id)
            }
        }

        /** "Later" after a failed save: the audio stays, and the next start tries again. */
        fun dismissUnsaved() { _state.value = _state.value.copy(unsavedId = null, error = null) }

        private val RECORDING_ID = Regex("r\\d+")
        /** An .m4a newer than this may still be getting its .json from an edit or import in progress. */
        private const val ORPHAN_AGE_MS = 60_000L
        /** Recordings already offered "Try again" at start in this run, so turning the phone doesn't ask again. */
        private val promptedAtStart = java.util.Collections.synchronizedSet(mutableSetOf<String>())

        /**
         * At start, after a crash, a forced stop or a failed save: turn leftover `.aac` files (and `.m4a` files that
         * never got their `.json`) into recordings, and clear half-written temp files. Never touches the live one.
         */
        fun recoverUnfinished(ctx: Context) {
            val lib = Library.get(ctx)
            val files = lib.dir.listFiles().orEmpty()
            // Read after listing: the live id is set before its file exists, so a listed live file is always skipped.
            fun live(id: String) = id == activeId || id == _state.value.id
            // Not while a save is writing its temp file: Library.save holds the library's lock, finish holds finishLock.
            synchronized(finishLock) {
                synchronized(lib) {
                    files.filter { it.name.endsWith(".tmp") && it.exists() }.forEach { f -> if (!live(f.name.substringBefore('.'))) f.delete() }
                }
            }
            val aacs = files.filter { it.name.endsWith(".aac") }
            val orphans = files.filter {
                it.name.endsWith(".m4a") && it.nameWithoutExtension.matches(RECORDING_ID) &&
                    lib.get(it.nameWithoutExtension) == null && aacs.none { a -> a.nameWithoutExtension == it.nameWithoutExtension } &&
                    System.currentTimeMillis() - it.lastModified() > ORPHAN_AGE_MS
            }
            val failed = mutableListOf<String>()
            (aacs + orphans).forEach { f ->
                val id = f.nameWithoutExtension
                if (live(id)) return@forEach
                val r = finish(ctx, id, File(lib.dir, "$id.aac"), ctx.getString(R.string.default_title), recovered = true)
                if (r == Finish.Failed) failed += id
            }
            // Still can't save (phone still full): say so once, with "Try again". The audio stays either way.
            _state.update { st ->
                val id = failed.firstOrNull { it !in promptedAtStart }
                if (id == null || st.phase != RecState.Phase.IDLE || st.unsavedId != null) st
                else { promptedAtStart += id; RecState(error = R.string.err_save_failed, unsavedId = id) }
            }
        }
    }
}

private typealias Audio = org.navgurukul.awaaz.audio.Audio
