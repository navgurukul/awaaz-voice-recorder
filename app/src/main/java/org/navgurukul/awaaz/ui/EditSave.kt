package org.navgurukul.awaaz.ui

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import org.navgurukul.awaaz.R
import org.navgurukul.awaaz.audio.Audio
import org.navgurukul.awaaz.audio.Edit
import org.navgurukul.awaaz.data.Library
import org.navgurukul.awaaz.data.Recording
import org.navgurukul.awaaz.data.TranscriptState
import java.io.File

/**
 * Saves the [keep] parts of [r] (from [file], which is what the person hears) as a new recording, with its text,
 * flags and highlights moved to match. Returns the new id, or null if it failed or was stopped.
 * Used by the waveform editor and by "keep / cut these lines" on the transcript.
 */
suspend fun saveEdit(
    ctx: Context, r: Recording, file: File, durationMs: Long, keep: List<LongRange>,
    fadeMs: Int = 0, gain: Float = 1f, progress: (Float) -> Unit,
): String? {
    if (Edit.lengthOf(keep) < 500) return null
    val lib = Library.get(ctx)
    val newId = Library.newId()
    val dst = File(lib.dir, "$newId.m4a")
    // Write to cache first: leaving the screen mid-save must not leave half a file among the recordings.
    val part = File(ctx.cacheDir, "$newId.edit.m4a")
    val ok = try {
        withContext(Dispatchers.Default) {
            runCatching {
                Edit.render(file, part, keep, durationMs, fadeMs, gain) { p -> progress(p); isActive }
            }.isSuccess && isActive &&
                (part.renameTo(dst) || runCatching { part.copyTo(dst, overwrite = true); true }.getOrDefault(false))
        }
    } finally { part.delete() }
    if (!ok || !currentCoroutineContext().isActive) { dst.delete(); return null }
    val done = r.transcript == TranscriptState.DONE
    val segs = if (done) Edit.shiftSegments(r.segments, keep) else emptyList()
    val saved = lib.save(Recording(
        id = newId, title = r.title + " · " + ctx.getString(R.string.edited), createdAt = System.currentTimeMillis(),
        durationMs = Audio.durationMs(dst).takeIf { it > 0 } ?: Edit.lengthOf(keep), audioFile = dst.name, lang = r.lang,
        transcript = if (done && segs.isNotEmpty()) TranscriptState.DONE else TranscriptState.NONE,
        segments = segs, doneUpToMs = 0, imported = r.imported,
        marks = Edit.shiftMarks(r.marks, keep), highlights = Edit.shiftMarks(r.highlights, keep), speakerNames = r.speakerNames,
    ))
    if (!saved) { dst.delete(); return null } // phone full: the original is untouched
    return newId
}
