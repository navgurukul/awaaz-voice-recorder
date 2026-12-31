package org.navgurukul.awaaz.transcribe

import android.content.Context
import org.navgurukul.awaaz.Settings

/** A language likely spoken, and how likely (0..1). */
data class Guess(val lang: String, val p: Float)

/** A language people can choose. [code] is TinyASR's own; [name] is how its speakers write it, the same in every app language. */
data class Language(val code: String, val name: String)

/**
 * The languages Awaaz writes, and how it chooses one. TinyASR needs exactly one language for a recording, and each
 * speech pack holds a few, so choosing the language also chooses the download. The rules are those of TinyASR's own
 * demo (web/index.html): a small detector (part of the app, no download) listens first, and its answer counts only
 * when it is sure enough for how much speech it heard.
 */
object Languages {
    /** "Find the language by itself". */
    const val AUTO = "auto"

    val all = listOf(
        Language("hi", "हिन्दी"), Language("en", "English"), Language("mr", "मराठी"), Language("bn", "বাংলা"),
        Language("te", "తెలుగు"), Language("ta", "தமிழ்"), Language("gu", "ગુજરાતી"), Language("ur", "اردو"),
        Language("kn", "ಕನ್ನಡ"), Language("or", "ଓଡ଼ିଆ"), Language("ml", "മലയാളം"), Language("pa", "ਪੰਜਾਬੀ"),
        Language("as", "অসমীয়া"),
    )
    val codes = all.map { it.code }
    private val byCode = all.associateBy { it.code }

    /** Plain language of a code: "hi-Deva" is Hindi too. */
    fun base(code: String) = code.substringBefore('-')
    fun known(code: String?) = code != null && base(code) in byCode
    fun name(code: String?): String = code?.let { byCode[base(it)]?.name }.orEmpty()

    /** Hindi and Marathi can also be written with English words in Devanagari. */
    fun hasHindiLetters(code: String) = base(code) == "hi" || base(code) == "mr"

    /** Seconds of speech heard, and how sure the detector must be by then. More speech, less needed. */
    val CHECKS = listOf(1.0 to 0.85f, 2.0 to 0.75f, 5.0 to 0.6f, 10.0 to 0.6f, 20.0 to 0.6f)
    /** An unsure answer replaces the language used last time only from here; below it is little more than a guess. */
    const val MOVE = 0.4f
    /** While typing by voice, a language already confirmed changes only on an answer this sure. */
    const val SWITCH = 0.8f

    data class Choice(val lang: String, /** The detector was sure. */ val sure: Boolean)

    /**
     * The language of a recording. [rank] gives the likeliest languages for the first so many seconds of speech;
     * [seconds] is how much speech there is; [last] is the language heard last time, if any; [phone] the phone's own.
     */
    fun choose(seconds: Double, last: String?, phone: String, rank: (Double) -> List<Guess>): Choice {
        var first: List<Guess>? = null
        val tries = listOf(minOf(30.0, seconds) to 0.6f) + CHECKS.reversed().filter { it.first < seconds }
        for ((sec, need) in tries) {
            if (sec < 0.5) continue
            val r = rank(sec)
            if (first == null) first = r
            val top = r.firstOrNull() ?: continue
            if (top.p >= need && top.lang in byCode) return Choice(top.lang, true)
            if (top.p >= need) return Choice(last ?: phone, false) // surely a language no pack writes
        }
        val likely = first?.firstOrNull { it.lang in byCode && it.p >= 0.1f }
        return if (likely != null && (likely.p >= MOVE || last == null)) Choice(likely.lang, false) else Choice(last ?: phone, false)
    }

    /** The first of the phone's languages that a pack writes; Hindi if none. */
    fun ofPhone(tags: List<String>): String = tags.map { base(it).lowercase() }.firstOrNull { it in byCode } ?: "hi"

    /** Where to start before anything was heard: the last language heard, else the phone's. */
    fun likely(ctx: Context): String = Settings.lastLang(ctx) ?: phone(ctx)
    fun phone(ctx: Context): String = ctx.resources.configuration.locales.let { l -> ofPhone((0 until l.size()).map { l[it].toLanguageTag() }) }

    /** The exact code to write in: the plain language, or its Hindi-letters variant if the person picked that. */
    fun writing(ctx: Context, lang: String): String =
        if (hasHindiLetters(lang) && Settings.hindiLetters(ctx)) base(lang) + "-Deva" else base(lang)

    private var ear: TinyAsr.Ear? = null
    @Synchronized fun ear(ctx: Context): TinyAsr.Ear = ear ?: run {
        fun asset(n: String) = ctx.assets.open("speech/$n").use { it.readBytes() }
        TinyAsr.Ear(asset("tinylid.bin"), asset("silero_vad.onnx")).also { ear = it }
    }

    /** Listens to up to the first minutes of a recording and chooses. Remembers a sure answer for next time. */
    fun hear(ctx: Context, pcm: FloatArray): Choice {
        val ear = ear(ctx)
        val sp = ear.speech(pcm)
        return choose(sp.size / 16000.0, Settings.lastLang(ctx), phone(ctx)) { sec -> ear.rank(sp, (sec * 16000).toInt().coerceAtMost(sp.size), codes) }
            .also { if (it.sure) Settings.setLastLang(ctx, it.lang) }
    }
}
