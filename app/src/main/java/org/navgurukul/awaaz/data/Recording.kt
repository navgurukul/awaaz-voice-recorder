package org.navgurukul.awaaz.data

import org.json.JSONArray
import org.json.JSONObject

/** One line of a transcript, with where it is in the audio. */
data class Segment(val startMs: Long, val endMs: Long, val text: String, /** Who speaks, 0-based; -1 if not labelled. */ val speaker: Int = -1)

enum class Kind { AUDIO, NOTE }

enum class TranscriptState { NONE, QUEUED, RUNNING, DONE, FAILED }

/**
 * A recording, an imported audio file or a dictated note. Saved as `<id>.json` next to its audio file.
 *
 * [segments] is what the speech engine heard, with times. [editedText] is set once the person edits the text;
 * from then on it is what we show, copy and share (the segments still let them jump around the audio).
 */
data class Recording(
    val id: String,
    val title: String,
    val createdAt: Long,
    val durationMs: Long = 0,
    val kind: Kind = Kind.AUDIO,
    /** File name of the audio inside the recordings folder, e.g. "r123.m4a"; null for a note. */
    val audioFile: String? = null,
    /** Language of the text made or to make ("hi", "ta"…), or "auto" until it has been heard. */
    val lang: String? = null,
    val transcript: TranscriptState = TranscriptState.NONE,
    val segments: List<Segment> = emptyList(),
    val editedText: String? = null,
    /** Transcription progress checkpoint: audio before this time is done. */
    val doneUpToMs: Long = 0,
    val imported: Boolean = false,
    val recovered: Boolean = false,
    /** "Clean sound" copy of the audio (noise removed, levelled), e.g. "r123.clean.m4a"; the original is kept. */
    val cleanFile: String? = null,
    /** Play, share and save the clean copy instead of the original. */
    val useClean: Boolean = false,
    val cleanFailed: Boolean = false,
    /** Flags set while recording (ms from the start), to jump back to important moments. */
    val marks: List<Long> = emptyList(),
    /** Transcript lines the person highlighted, by the line's start time (ms). */
    val highlights: List<Long> = emptyList(),
    /** Names the person gave speakers ("" = not named yet), by speaker number. */
    val speakerNames: List<String> = emptyList(),
) {
    val hasSpeakers: Boolean get() = segments.any { it.speaker >= 0 }

    val text: String get() = editedText ?: segments.joinToString("\n") { it.text }
    val hasText: Boolean get() = text.isNotBlank()

    fun toJson(): JSONObject = JSONObject().apply {
        put("v", 1)
        put("id", id); put("title", title); put("createdAt", createdAt); put("durationMs", durationMs)
        put("kind", kind.name); put("audioFile", audioFile ?: JSONObject.NULL); put("lang", lang ?: JSONObject.NULL)
        put("transcript", transcript.name); put("doneUpToMs", doneUpToMs)
        put("editedText", editedText ?: JSONObject.NULL); put("imported", imported); put("recovered", recovered)
        put("cleanFile", cleanFile ?: JSONObject.NULL); put("useClean", useClean); put("cleanFailed", cleanFailed)
        put("marks", JSONArray().apply { marks.forEach { put(it) } })
        put("highlights", JSONArray().apply { highlights.forEach { put(it) } })
        put("speakerNames", JSONArray().apply { speakerNames.forEach { put(it) } })
        put("segments", JSONArray().apply {
            segments.forEach { s ->
                put(JSONObject().put("s", s.startMs).put("e", s.endMs).put("t", s.text).apply { if (s.speaker >= 0) put("k", s.speaker) })
            }
        })
    }

    companion object {
        fun fromJson(o: JSONObject): Recording {
            val segs = o.optJSONArray("segments") ?: JSONArray()
            return Recording(
                id = o.getString("id"),
                title = o.optString("title", ""),
                createdAt = o.optLong("createdAt"),
                durationMs = o.optLong("durationMs"),
                kind = runCatching { Kind.valueOf(o.optString("kind")) }.getOrDefault(Kind.AUDIO),
                audioFile = o.optStringOrNull("audioFile"),
                lang = o.optStringOrNull("lang"),
                transcript = runCatching { TranscriptState.valueOf(o.optString("transcript")) }.getOrDefault(TranscriptState.NONE),
                segments = (0 until segs.length()).map { i ->
                    val s = segs.getJSONObject(i); Segment(s.optLong("s"), s.optLong("e"), s.optString("t"), s.optInt("k", -1))
                },
                editedText = o.optStringOrNull("editedText"),
                doneUpToMs = o.optLong("doneUpToMs"),
                imported = o.optBoolean("imported"),
                recovered = o.optBoolean("recovered"),
                cleanFile = o.optStringOrNull("cleanFile"),
                useClean = o.optBoolean("useClean"),
                cleanFailed = o.optBoolean("cleanFailed"),
                marks = o.optJSONArray("marks")?.let { a -> (0 until a.length()).map { a.getLong(it) } }.orEmpty(),
                highlights = o.optJSONArray("highlights")?.let { a -> (0 until a.length()).map { a.getLong(it) } }.orEmpty(),
                speakerNames = o.optJSONArray("speakerNames")?.let { a -> (0 until a.length()).map { a.optString(it) } }.orEmpty(),
            )
        }

        private fun JSONObject.optStringOrNull(k: String): String? = if (isNull(k)) null else optString(k).ifEmpty { null }
    }
}

/** Case-insensitive search over titles and text. Blank query matches everything. */
fun List<Recording>.search(query: String): List<Recording> {
    val q = query.trim()
    if (q.isEmpty()) return this
    val words = q.lowercase().split(Regex("\\s+"))
    return filter { r ->
        val hay = (r.title + "\n" + r.text).lowercase()
        words.all { hay.contains(it) }
    }
}

/** Where in the text the query first appears, for a one-line preview in search results. */
fun Recording.snippet(query: String, width: Int = 80): String {
    val t = text.replace('\n', ' ')
    val q = query.trim().lowercase().split(Regex("\\s+")).firstOrNull().orEmpty()
    val i = if (q.isEmpty()) -1 else t.lowercase().indexOf(q)
    if (i < 0) return t.take(width)
    val start = (i - width / 3).coerceAtLeast(0)
    return (if (start > 0) "…" else "") + t.substring(start, (start + width).coerceAtMost(t.length))
}
