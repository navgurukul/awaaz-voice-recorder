package org.navgurukul.awaaz

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.mutableStateOf
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.navgurukul.awaaz.audio.Audio
import org.navgurukul.awaaz.data.Library
import org.navgurukul.awaaz.data.Recording
import org.navgurukul.awaaz.record.RecorderService
import org.navgurukul.awaaz.transcribe.Transcription
import org.navgurukul.awaaz.ui.AwaazApp
import org.navgurukul.awaaz.ui.AwaazTheme
import java.io.File

class MainActivity : ComponentActivity() {
    /** Where to go once the UI is up: a recording id, or "recorder". Consumed by the UI. */
    val pending = mutableStateOf<String?>(null)
    val importing = mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        // The app is dark on every phone, so the status and navigation bars always have white icons.
        val clear = androidx.activity.SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        enableEdgeToEdge(clear, clear)
        super.onCreate(savedInstanceState)
        Analytics.applyChoice(this)
        RecorderService.ensureChannel(this)
        lifecycleScope.launch(Dispatchers.IO) {
            RecorderService.recoverUnfinished(this@MainActivity)
            Transcription.resumeAll(this@MainActivity)
        }
        if (savedInstanceState == null) { Settings.updateRateAsk(this) { it.opened() }; handle(intent) }
        setContent { AwaazTheme { AwaazApp(this) } }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handle(intent)
    }

    private fun handle(intent: Intent?) {
        when (intent?.action) {
            ACTION_SHOW_RECORDER -> pending.value = "recorder"
            ACTION_RECORD -> pending.value = "record"
            Intent.ACTION_SEND -> @Suppress("DEPRECATION") (intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM))?.let { import(it, intent.type) }
            Intent.ACTION_VIEW -> intent.data?.let { import(it, intent.type) }
        }
    }

    /** "Share to Awaaz" or "Open with Awaaz" on a WhatsApp voice note or any audio file: copy it in, then make text. */
    private fun import(uri: Uri, type: String?) {
        importing.value = true
        lifecycleScope.launch {
            val rec = withContext(Dispatchers.IO) { runCatching { copyIn(uri, type) }.getOrNull() }
            importing.value = false
            if (rec == null) {
                android.widget.Toast.makeText(this@MainActivity, R.string.err_import, android.widget.Toast.LENGTH_LONG).show()
                return@launch
            }
            Transcription.autoStart(this@MainActivity, rec)
            pending.value = rec.id
        }
    }

    private fun copyIn(uri: Uri, type: String?): Recording? {
        val lib = Library.get(this)
        val now = System.currentTimeMillis()
        val id = Library.newId(now)
        var name: String? = null
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) name = c.getString(0)
        }
        val mime = type ?: contentResolver.getType(uri)
        val ext = name?.substringAfterLast('.', "")?.lowercase()?.takeIf { it.length in 2..4 }
            ?: MimeTypeMap.getSingleton().getExtensionFromMimeType(mime) ?: "audio"
        val dst = File(lib.dir, "$id.$ext")
        contentResolver.openInputStream(uri)?.use { inp -> dst.outputStream().use { inp.copyTo(it) } } ?: return null
        val dur = Audio.durationMs(dst)
        if (dst.length() == 0L) { dst.delete(); return null }
        val title = name?.substringBeforeLast('.')?.takeIf { it.isNotBlank() && !it.startsWith("PTT-") && !it.startsWith("AUD-") }
            ?: Library.defaultTitle(getString(R.string.voice_note), now)
        val rec = Recording(id = id, title = title, createdAt = now, durationMs = dur, audioFile = dst.name,
            lang = Settings.speechLang(this), imported = true)
        if (!lib.save(rec)) { dst.delete(); return null } // phone full: the original stays where it was shared from
        return rec
    }

    companion object {
        const val ACTION_SHOW_RECORDER = "org.navgurukul.awaaz.SHOW_RECORDER"
        /** From the Quick Settings tile and the app-icon shortcut: start recording now. */
        const val ACTION_RECORD = "org.navgurukul.awaaz.RECORD"
    }
}
