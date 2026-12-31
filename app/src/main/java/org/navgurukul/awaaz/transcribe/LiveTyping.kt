package org.navgurukul.awaaz.transcribe

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONArray
import org.navgurukul.awaaz.Settings
import kotlin.concurrent.thread

/** Puts together what TinyASR says while somebody speaks: words that are final, and words that may still change. */
class LiveText {
    private val words = mutableListOf<String>()
    var open = ""; private set
    val text: String get() = Transcription.tidy(words.joinToString(" "))

    fun apply(events: String) {
        val a = JSONArray(events)
        for (i in 0 until a.length()) {
            val e = a.getJSONObject(i)
            when (e.optString("type")) {
                "commit" -> { words += list(e.optJSONArray("words")); open = "" }
                "replace" -> { words.clear(); words += list(e.optJSONArray("words")) }
                "partial" -> open = (list(e.optJSONArray("open")) + list(e.optJSONArray("tail"))).joinToString(" ")
            }
        }
    }

    private fun list(a: JSONArray?) = a?.let { wordsOf(it) }.orEmpty().map { it.text.trim() }.filter { it.isNotEmpty() }
}

/**
 * Voice typing: listens to the microphone and writes. Nothing is recorded to a file. With [auto] it also hears which
 * language is spoken, after 1, 2, 5, 10 and 20 seconds of speech, and if it is another one starts over in that language
 * from the first word, as TinyASR's demo does. A language whose pack isn't on the phone is only offered ([State.offer]).
 */
class LiveTyping(private val ctx: Context, private val lang: String, private val auto: Boolean) {
    data class State(
        val phase: Phase = Phase.LOADING, val lang: String, val text: String = "", val open: String = "",
        /** Loudness now, 0..1. */ val level: Float = 0f,
        /** The language sounds like this one, but its pack has to be downloaded first. */ val offer: String? = null,
    )
    enum class Phase { LOADING, LISTENING, DONE, FAILED }

    val state = MutableStateFlow(State(lang = lang))
    @Volatile private var running = true

    fun start() { thread(name = "live-typing") { runCatching { run() }.onFailure { Log.e("Live", "stopped", it); set { copy(phase = Phase.FAILED, level = 0f) } } } }

    /** Finishes the last words, then the phase is DONE. */
    fun stop() { running = false }

    private inline fun set(f: State.() -> State) { state.value = state.value.f() }

    @SuppressLint("MissingPermission") // the screen opens only with the microphone allowed
    private fun run() {
        val threads = TinyAsr.useFastCores()
        val min = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val mic = AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, RATE, AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT, maxOf(min, RATE * 2 * 10)) // 10 s of room, for when a pack is loading
        try {
            check(mic.state == AudioRecord.STATE_INITIALIZED) { "microphone busy" }
            mic.startRecording()
            check(mic.recordingState == AudioRecord.RECORDSTATE_RECORDING) { "microphone busy" }
            val heard = Heard()
            var now = lang
            while (true) now = Models.withPack(ctx, SpeechModel.of(now), threads) { listen(mic, it, now, heard) } ?: break
            set { copy(phase = Phase.DONE, open = "", level = 0f) }
        } finally { runCatching { mic.stop() }; mic.release() }
    }

    /** What was said so far, kept only while the language is still being worked out, and how far that has got. */
    private class Heard { var pcm = FloatArray(RATE * 40); var n = 0; var step = 0; var sure = false }

    /** Writes in one language until stopped (null) or until another language is heard (returned). */
    private fun listen(mic: AudioRecord, pack: TinyAsr.Pack, lang: String, h: Heard): String? =
        pack.live(Languages.writing(ctx, lang)).use { s ->
            val live = LiveText()
            if (h.n > 0) live.apply(s.push(h.pcm, h.n))
            set { copy(phase = Phase.LISTENING, lang = lang, text = live.text, open = live.open) }
            val raw = ShortArray(RATE / 10); val x = FloatArray(raw.size)
            while (running) {
                val n = mic.read(raw, 0, raw.size)
                if (n < 0) error("microphone read $n")
                var sum = 0.0
                for (i in 0 until n) { x[i] = raw[i] / 32768f; sum += x[i] * x[i] }
                live.apply(s.push(x, n))
                val loud = if (n > 0) kotlin.math.sqrt(sum / n) else 0.0
                set { copy(text = live.text, open = live.open, level = (kotlin.math.sqrt(loud) * 1.8).toFloat().coerceIn(0f, 1f)) }
                if (auto && h.step < Languages.CHECKS.size) {
                    if (h.n + n <= h.pcm.size) { x.copyInto(h.pcm, h.n, 0, n); h.n += n } else h.step = Languages.CHECKS.size
                    check(h, lang)?.let { return@use it }
                }
            }
            live.apply(s.finish())
            set { copy(text = listOf(live.text, live.open).filter { it.isNotBlank() }.joinToString(" "), open = "") }
            null
        }

    /** The language to change to, if one was heard and its pack is here. */
    private fun check(h: Heard, lang: String): String? {
        val (sec, need) = Languages.CHECKS.getOrNull(h.step) ?: return null
        if (h.n < sec * RATE || h.n % (RATE / 2) >= RATE / 10) return null // twice a second at most
        val ear = Languages.ear(ctx)
        val sp = ear.speech(h.pcm.copyOf(h.n))
        if (sp.size < sec * RATE) return null
        h.step++
        val top = ear.rank(sp, (sec * RATE).toInt(), Languages.codes).firstOrNull() ?: return null
        if (top.p < need || !Languages.known(top.lang)) return null
        if (top.lang == Languages.base(lang)) { h.sure = true; Settings.setLastLang(ctx, top.lang); set { copy(offer = null) }; return null }
        if (h.sure && top.p < Languages.SWITCH) return null
        if (!Models.installed(ctx, SpeechModel.of(top.lang))) { set { copy(offer = top.lang) }; return null }
        h.sure = true; Settings.setLastLang(ctx, top.lang); set { copy(offer = null) }
        return top.lang
    }

    private companion object { const val RATE = 16_000 }
}
