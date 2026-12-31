package org.navgurukul.awaaz.transcribe

import org.json.JSONArray

/** One recognised word with its times in seconds from the start of the audio it was given. */
data class Word(val text: String, val start: Double, val end: Double)

/**
 * TinyASR (Apache 2.0, github.com/dkaraush/tinyasr) through a small C bridge, src/main/cpp/tinyasr_jni.c. Everything
 * runs on the phone. Audio is 16 kHz mono, -1..1. An object is for one thread at a time; a [Models] pack can serve
 * several at once.
 */
object TinyAsr {
    init { System.loadLibrary("tinyasr_jni") }

    /** Moves this thread to the phone's fast cores and says how many threads to use. Only for a thread of our own. */
    fun useFastCores(): Int = nativeFastCores().coerceIn(1, 4)

    /** A loaded speech pack. Freed once it is [retire]d and nobody uses it, so a running job never loses it. */
    class Pack(modelPath: String, vadPath: String, threads: Int) {
        private val h = nativeLoad(modelPath, vadPath, threads)
        private var users = 0
        private var retired = false
        private var freed = false

        @Synchronized fun hold(): Pack { check(!freed); users++; return this }
        @Synchronized fun letGo() { users--; freeIfDone() }
        @Synchronized fun retire() { retired = true; freeIfDone() }
        private fun freeIfDone() { if (retired && users <= 0 && !freed) { freed = true; nativeFree(h) } }

        fun file(lang: String) = FileJob(nativeFileNew(h, lang))
        fun live(lang: String) = Live(nativeLiveNew(h, lang))
    }

    /** A finished recording, fed in pieces; [next] gives the words that are ready. */
    class FileJob(private var f: Long) : AutoCloseable {
        fun push(pcm: FloatArray, n: Int = pcm.size) = nativeFilePush(f, pcm, n)
        fun finish() = nativeFileFinish(f)
        fun next(): List<Word>? = nativeFileNext(f)?.let { wordsOf(JSONArray(String(it))) }
        /** Seconds of audio already turned into words. */
        val position: Double get() = nativeFilePosition(f).toDouble()
        override fun close() { if (f != 0L) nativeFileFree(f); f = 0 }
    }

    /** Speech as it is spoken. Both calls return TinyASR's events as JSON; [LiveText] reads them. */
    class Live(private var s: Long) : AutoCloseable {
        fun push(pcm: FloatArray, n: Int = pcm.size): String = nativeLivePush(s, pcm, n)?.let { String(it) } ?: "[]"
        fun finish(): String = nativeLiveFinish(s)?.let { String(it) } ?: "[]"
        override fun close() { if (s != 0L) nativeLiveFree(s); s = 0 }
    }

    /** Hears which language is spoken (tinylid). */
    class Ear(model: ByteArray, vad: ByteArray) {
        private val h = nativeEarLoad(model, vad)
        private val names = String(nativeEarLanguages(h)).split(",")

        /** Only the spoken parts of [pcm]. */
        fun speech(pcm: FloatArray): FloatArray = nativeEarSpeech(h, pcm, pcm.size)

        /** Languages among [langs] (or "other"), likeliest first. */
        fun rank(speech: FloatArray, n: Int, langs: Collection<String>): List<Guess> =
            nativeEarPredict(h, speech, n, langs.joinToString(","))
                ?.mapIndexed { i, p -> Guess(names[i], p) }?.sortedByDescending { it.p }.orEmpty()
    }


    @JvmStatic private external fun nativeFastCores(): Int
    @JvmStatic private external fun nativeLoad(model: String, vad: String, threads: Int): Long
    @JvmStatic private external fun nativeFree(h: Long)
    @JvmStatic private external fun nativeFileNew(h: Long, lang: String): Long
    @JvmStatic private external fun nativeFilePush(f: Long, pcm: FloatArray, n: Int)
    @JvmStatic private external fun nativeFileFinish(f: Long)
    @JvmStatic private external fun nativeFileNext(f: Long): ByteArray?
    @JvmStatic private external fun nativeFilePosition(f: Long): Float
    @JvmStatic private external fun nativeFileFree(f: Long)
    @JvmStatic private external fun nativeLiveNew(h: Long, lang: String): Long
    @JvmStatic private external fun nativeLivePush(s: Long, pcm: FloatArray, n: Int): ByteArray?
    @JvmStatic private external fun nativeLiveFinish(s: Long): ByteArray?
    @JvmStatic private external fun nativeLiveFree(s: Long)
    @JvmStatic private external fun nativeEarLoad(model: ByteArray, vad: ByteArray): Long
    @JvmStatic private external fun nativeEarFree(m: Long)
    @JvmStatic private external fun nativeEarLanguages(m: Long): ByteArray
    @JvmStatic private external fun nativeEarSpeech(m: Long, pcm: FloatArray, n: Int): FloatArray
    @JvmStatic private external fun nativeEarPredict(m: Long, pcm: FloatArray, n: Int, langs: String): FloatArray?
}

fun wordsOf(a: JSONArray): List<Word> = (0 until a.length()).map { i ->
    a.getJSONObject(i).let { Word(it.optString("text"), it.optDouble("start", 0.0), it.optDouble("end", 0.0)) }
}
