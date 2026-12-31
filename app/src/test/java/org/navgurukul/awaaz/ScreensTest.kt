package org.navgurukul.awaaz

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.work.Configuration
import androidx.work.WorkManager
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.navgurukul.awaaz.data.Library
import org.navgurukul.awaaz.data.Recording
import org.navgurukul.awaaz.data.Segment
import org.navgurukul.awaaz.data.TranscriptState
import org.navgurukul.awaaz.record.RecState
import org.navgurukul.awaaz.ui.AwaazTheme
import org.navgurukul.awaaz.ui.DetailScreen
import org.navgurukul.awaaz.ui.DictateScreen
import org.navgurukul.awaaz.ui.HomeScreen
import org.navgurukul.awaaz.ui.LanguagesScreen
import org.navgurukul.awaaz.ui.RecordScreen
import org.navgurukul.awaaz.ui.WelcomeScreen
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.util.Calendar
import kotlin.math.sin

/**
 * Draws the main screens without an emulator, in English and Hindi, on a 1080 x 2340 phone (the size of
 * the store captures), and checks the words on them. Pictures go to app/build/shots/ for a person to look at (CI keeps them with the run).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h780dp-xxhdpi")
open class ScreensTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    open val lang = "en"

    /** 10 AM today, so the greeting and the "Today" heading are the same on every run. */
    private val now = Calendar.getInstance().apply { set(Calendar.HOUR_OF_DAY, 10); set(Calendar.MINUTE, 0) }.timeInMillis

    @Before fun freshLibrary() {
        // The library is one per app process; point it at this test's fresh app.
        Library::class.java.getDeclaredField("instance").apply { isAccessible = true }.set(null, null)
        if (!WorkManager.isInitialized()) WorkManager.initialize(rule.activity.applicationContext, Configuration.Builder().build())
    }

    private fun shot(name: String) {
        val f = File("build/shots/$name-$lang.png")
        f.parentFile!!.mkdirs()
        rule.waitForIdle()
        rule.runOnIdle {
            val view = rule.activity.window.decorView
            val bmp = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            view.draw(android.graphics.Canvas(bmp))
            f.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
    }

    private fun text(id: Int) = rule.activity.getString(id)

    private fun seed() {
        val lib = Library.get(rule.activity)
        val h = 3_600_000L
        fun segs(vararg t: String) = t.mapIndexed { i, s -> Segment(i * 4000L, i * 4000L + 3500, s) }
        val hindi = lang == "hi"
        lib.save(Recording("r1", if (hindi) "जीव विज्ञान की क्लास" else "Biology lecture", now - h, 43 * 60_000L, audioFile = "r1.m4a",
            transcript = TranscriptState.DONE, marks = listOf(9_000, 31_000), cleanFile = "r1.clean.m4a",
            segments = segs(if (hindi) "आज हम पढ़ेंगे कि पौधे अपना खाना कैसे बनाते हैं।" else "Today we will learn how plants make their own food.")))
        lib.save(Recording("r2", if (hindi) "टीम मीटिंग" else "Team meeting", now - 26 * h, 19 * 60_000L, audioFile = "r2.m4a",
            transcript = TranscriptState.DONE,
            segments = segs(if (hindi) "अगले हफ़्ते की योजना पर बात करते हैं।" else "Let's go over the plan for next week.")))
        lib.save(Recording("r3", if (hindi) "प्रोजेक्ट का आइडिया" else "Idea for the project", now - 50 * h, 6 * 60_000L,
            audioFile = "r3.m4a", transcript = TranscriptState.RUNNING))
        lib.save(Recording("r4", if (hindi) "वॉइस नोट" else "Voice note", now - 10 * 24 * h, 2 * 60_000L, audioFile = "r4.ogg",
            imported = true, transcript = TranscriptState.DONE,
            segments = segs(if (hindi) "शाम को सात बजे मिलते हैं।" else "See you at seven in the evening.")))
    }

    private fun home() = rule.setContent {
        AwaazTheme {
            HomeScreen(RecState(), importing = false, onRecord = {}, onOpenRecorder = {}, onDictate = {}, onOpen = {},
                onSettings = {}, now = now, animate = false)
        }
    }

    @Test fun welcomePages() {
        rule.setContent { AwaazTheme { WelcomeScreen(onStart = {}, onLook = {}, animate = false) } }
        rule.onNodeWithText(text(R.string.w1_t)).assertExists()
        shot("welcome-1")
        rule.onNodeWithText(text(R.string.welcome_next)).performClick()
        rule.onNodeWithText(text(R.string.welcome_next)).performClick()
        rule.waitUntil(5_000) { rule.onAllNodes(hasText(text(R.string.welcome_start))).fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText(text(R.string.w3_t)).assertExists()
        shot("welcome-3")
    }

    @Test fun emptyHome() {
        home()
        rule.onNodeWithText(text(R.string.empty_title)).assertExists()
        rule.onNodeWithText(text(R.string.hero_tagline)).assertExists()
        shot("home-empty")
    }

    @Test fun homeWithRecordings() {
        seed()
        home()
        rule.onNodeWithText(text(R.string.day_today)).assertExists()
        rule.onNodeWithText(text(R.string.day_yesterday)).assertExists()
        rule.onNodeWithText(text(R.string.stat_recordings)).assertExists()
        rule.onNodeWithText("1:10:00").assertExists() // total time of the four recordings
        shot("home")
    }

    @Test fun textOffersTheHeardLanguage() {
        Library.get(rule.activity).save(Recording("t1", "Class", now, 60_000L, audioFile = "t1.m4a", lang = "ta"))
        rule.setContent { AwaazTheme { DetailScreen("t1", {}, {}, {}, {}) } }
        rule.onNodeWithText("தமிழ்").assertExists()
        rule.onNodeWithText(rule.activity.getString(R.string.get_text_mb, 39)).assertExists()
        shot("get-text")
    }

    @Test fun languagePacks() {
        rule.setContent { AwaazTheme { LanguagesScreen {} } }
        rule.onNodeWithText("हिन्दी, मराठी, اردو").assertExists()
        shot("languages")
    }

    @Test fun voiceTypingNeedsAPack() {
        rule.setContent { AwaazTheme { DictateScreen({}, {}, {}) } }
        rule.onNodeWithText(text(R.string.lang_auto)).assertExists()
        shot("dictate")
    }

    @Test fun recording() {
        val levels = List(64) { i -> (0.35f + 0.3f * sin(i / 3.0).toFloat() + if (i % 7 == 0) 0.25f else 0f).coerceIn(0.05f, 1f) }
        rule.setContent {
            AwaazTheme {
                RecordScreen(RecState(RecState.Phase.RECORDING, "r9", elapsedMs = 754_000, levels = levels, marks = listOf(65_000, 410_000)),
                    onBack = {}, animate = false)
            }
        }
        rule.onNodeWithText("12:34").assertExists()
        rule.onNodeWithText(text(R.string.stop_save)).assertExists()
        shot("record")
    }
}

/** The same screens with the phone in Hindi. */
@Config(sdk = [34], qualifiers = "hi-w360dp-h780dp-xxhdpi")
class ScreensHindiTest : ScreensTest() {
    override val lang = "hi"
}
