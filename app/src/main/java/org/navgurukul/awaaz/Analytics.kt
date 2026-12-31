package org.navgurukul.awaaz

import android.content.Context
import android.os.Bundle
import com.google.firebase.FirebaseApp
import com.google.firebase.analytics.FirebaseAnalytics

/**
 * Anonymous usage counts, sent with Google Analytics for Firebase.
 *
 *  - Only the event names in [EVENTS], whole numbers and the fixed words in [WORDS] are ever sent. Never
 *    sound, transcripts, titles, search words or file names.
 *  - Advertising ID, Android ID, ad storage and ad personalisation are off in AndroidManifest.xml, and the
 *    advertising ID library is left out of the build.
 *  - On until the person turns off "Share anonymous usage" (Settings).
 *  - A new event must first be added to store/data-safety.md and the privacy policy (awaaz-site).
 *
 * Without app/google-services.json (a local build) Firebase isn't set up and nothing is sent.
 */
object Analytics {
    val EVENTS = setOf(
        "recording_saved", // minutes (rounded up)
        "text_made",       // minutes, language "hi" or "en"
        "text_failed",     // language
        "sound_cleaned",   // minutes
        "note_saved",      // a dictated note
        "shared",          // kind "audio", "text", "pdf", "file", "wav" or "phone" (saved to the phone)
    )
    val WORDS: Set<Any> = setOf("hi", "en", "audio", "text", "pdf", "file", "wav", "phone")

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("usage", Context.MODE_PRIVATE)

    fun isOn(ctx: Context) = prefs(ctx).getBoolean("share", true)

    fun setOn(ctx: Context, on: Boolean) {
        prefs(ctx).edit().putBoolean("share", on).apply()
        applyChoice(ctx)
    }

    /** Passes the person's choice on to Firebase, so its own automatic counts stop too. Called when the app opens. */
    fun applyChoice(ctx: Context) {
        runCatching { firebase(ctx)?.setAnalyticsCollectionEnabled(isOn(ctx)) }
    }

    fun event(ctx: Context, name: String, vararg values: Pair<String, Any>) {
        if (name !in EVENTS) return
        runCatching {
            if (!isOn(ctx)) return
            val b = Bundle()
            allowed(values.toMap()).forEach { (k, v) -> if (v is Int) b.putLong(k, v.toLong()) else b.putString(k, v.toString()) }
            firebase(ctx)?.logEvent(name, b)
        }
    }

    /** Whole numbers and our own fixed words; anything else is dropped. */
    fun allowed(values: Map<String, Any>): Map<String, Any> = values.filterValues { it is Int || it in WORDS }

    /** Length in whole minutes, rounded up. */
    fun minutes(ms: Long): Int = ((ms + 59_999) / 60_000).toInt()

    private fun firebase(ctx: Context): FirebaseAnalytics? =
        if (FirebaseApp.getApps(ctx).isEmpty()) null else FirebaseAnalytics.getInstance(ctx)
}
