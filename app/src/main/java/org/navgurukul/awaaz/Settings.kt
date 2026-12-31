package org.navgurukul.awaaz

import android.content.Context
import org.navgurukul.awaaz.transcribe.Languages

/** Small preferences, stored on the phone only. */
object Settings {
    private fun p(ctx: Context) = ctx.getSharedPreferences("settings", Context.MODE_PRIVATE)

    /** Recording quality: 0 standard (AAC 64 kbps), 1 high (128 kbps, 48 kHz), 2 studio (256 kbps, 48 kHz). */
    fun quality(ctx: Context) = p(ctx).getInt("quality", if (p(ctx).getBoolean("hq", false)) 1 else 0)
    fun setQuality(ctx: Context, q: Int) = p(ctx).edit().putInt("quality", q).apply()

    /** Natural microphone: ask the phone not to filter or level the sound (better for music and interviews). */
    fun naturalMic(ctx: Context) = p(ctx).getBoolean("natural_mic", false)
    fun setNaturalMic(ctx: Context, on: Boolean) = p(ctx).edit().putBoolean("natural_mic", on).apply()

    /** The language new recordings and voice typing are in, or [Languages.AUTO] (the default): hear it each time. */
    fun speechLang(ctx: Context): String = p(ctx).getString("lang", null) ?: Languages.AUTO
    fun setSpeechLang(ctx: Context, lang: String) = p(ctx).edit().putString("lang", lang).apply()

    /** The last language the detector was sure of; where the next voice typing starts. */
    fun lastLang(ctx: Context): String? = p(ctx).getString("last_lang", null)
    fun setLastLang(ctx: Context, lang: String) = p(ctx).edit().putString("last_lang", lang).apply()

    /** In Hindi and Marathi, write English words in Devanagari too. */
    fun hindiLetters(ctx: Context) = p(ctx).getBoolean("hindi_letters", false)
    fun setHindiLetters(ctx: Context, on: Boolean) = p(ctx).edit().putBoolean("hindi_letters", on).apply()

    fun autoTranscribe(ctx: Context) = p(ctx).getBoolean("auto", true)
    fun setAutoTranscribe(ctx: Context, on: Boolean) = p(ctx).edit().putBoolean("auto", on).apply()

    fun skipSilence(ctx: Context) = p(ctx).getBoolean("skip_silence", false)
    fun setSkipSilence(ctx: Context, on: Boolean) = p(ctx).edit().putBoolean("skip_silence", on).apply()

    fun speed(ctx: Context) = p(ctx).getFloat("speed", 1f)
    fun setSpeed(ctx: Context, s: Float) = p(ctx).edit().putFloat("speed", s).apply()

    /** "Clean sound" choices, remembered for next time. */
    fun cleanOptions(ctx: Context) = p(ctx).run {
        org.navgurukul.awaaz.audio.CleanOptions(getInt("clean_noise", 2), getBoolean("clean_hum", true),
            getBoolean("clean_voice", true), getBoolean("clean_level", true))
    }
    fun setCleanOptions(ctx: Context, o: org.navgurukul.awaaz.audio.CleanOptions) = p(ctx).edit().putInt("clean_noise", o.noise)
        .putBoolean("clean_hum", o.hum).putBoolean("clean_voice", o.voice).putBoolean("clean_level", o.level).apply()
    fun autoClean(ctx: Context) = p(ctx).getBoolean("auto_clean", false)
    fun setAutoClean(ctx: Context, on: Boolean) = p(ctx).edit().putBoolean("auto_clean", on).apply()

    fun onboarded(ctx: Context) = p(ctx).getBoolean("onboarded", false)
    fun setOnboarded(ctx: Context) = p(ctx).edit().putBoolean("onboarded", true).apply()

    /** For the quiet "Rate on Play" card ([RateAsk]). */
    fun rateAsk(ctx: Context) = p(ctx).run {
        org.navgurukul.awaaz.data.RateAsk(getInt("rate_sessions", 0), getInt("rate_done", 0), getBoolean("rate_rated", false),
            getInt("rate_not_now", 0), getInt("rate_next_at", 0))
    }
    @Synchronized fun updateRateAsk(ctx: Context, f: (org.navgurukul.awaaz.data.RateAsk) -> org.navgurukul.awaaz.data.RateAsk) =
        f(rateAsk(ctx)).also {
            p(ctx).edit().putInt("rate_sessions", it.sessions).putInt("rate_done", it.done).putBoolean("rate_rated", it.rated)
                .putInt("rate_not_now", it.notNow).putInt("rate_next_at", it.nextAt).apply()
        }
}
