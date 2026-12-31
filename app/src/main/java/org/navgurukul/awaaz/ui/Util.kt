package org.navgurukul.awaaz.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.widget.Toast
import androidx.core.content.FileProvider
import org.navgurukul.awaaz.Analytics
import org.navgurukul.awaaz.R
import org.navgurukul.awaaz.data.Library
import org.navgurukul.awaaz.data.Recording
import java.io.File
import java.text.DateFormat
import java.util.Date

fun Context.toast(res: Int, vararg args: Any) = Toast.makeText(this, getString(res, *args), Toast.LENGTH_SHORT).show()

fun Context.copyText(text: String) {
    getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Awaaz", text))
    if (Build.VERSION.SDK_INT < 33) toast(R.string.copied) // Android 13+ shows its own confirmation
}

fun Context.openUrl(url: String) {
    try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    catch (e: android.content.ActivityNotFoundException) { toast(R.string.no_app_for_link) }
}

fun formatDuration(ms: Long): String {
    val s = ms / 1000 // like a clock: 0:59.9 is still 0:59
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
}

fun formatDate(ms: Long): String = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(ms))

/** A safe file name from a title, for shared files ("Class 7 science.m4a"). */
fun fileNameFor(title: String, ext: String): String {
    val base = title.replace(Regex("[\\\\/:*?\"<>|\\n\\r\\t]"), " ").replace(Regex("\\s+"), " ").trim().take(60).ifEmpty { "Awaaz" }
    return "$base.$ext"
}

private fun Context.shareCopy(src: File, name: String): Uri {
    val dir = File(cacheDir, "share").apply { mkdirs(); listFiles()?.forEach { it.delete() } }
    val out = File(dir, name)
    src.copyTo(out, overwrite = true)
    return FileProvider.getUriForFile(this, "$packageName.files", out)
}

fun Context.shareAudio(r: Recording) {
    val src = Library.get(this).listen(r) ?: return toast(R.string.err_no_audio)
    val uri = shareCopy(src, fileNameFor(r.title, src.extension))
    val mime = if (src.extension == "m4a") "audio/mp4" else "audio/*"
    val send = Intent(Intent.ACTION_SEND).setType(mime).putExtra(Intent.EXTRA_STREAM, uri)
        .putExtra(Intent.EXTRA_TEXT, shareLine()).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    startActivity(Intent.createChooser(send, getString(R.string.share_audio)))
    Analytics.event(this, "shared", "kind" to "audio")
}

/** Name of speaker [k] (0-based): what the person called them, else "Speaker 1", "Speaker 2"… */
fun Context.speakerName(r: Recording, k: Int): String =
    r.speakerNames.getOrNull(k)?.takeIf { it.isNotBlank() } ?: getString(R.string.speaker_n, k + 1)

/** The text to copy or share: with speaker names when lines are labelled and the text wasn't edited by hand. */
fun Context.textForSharing(r: Recording): String =
    if (r.editedText == null && r.hasSpeakers) org.navgurukul.awaaz.data.Export.dialogue(r.segments) { speakerName(r, it) } else r.text

fun Context.shareText(r: Recording) {
    val send = Intent(Intent.ACTION_SEND).setType("text/plain")
        .putExtra(Intent.EXTRA_SUBJECT, r.title).putExtra(Intent.EXTRA_TEXT, textForSharing(r).trimEnd() + "\n\n" + shareLine())
    startActivity(Intent.createChooser(send, getString(R.string.share_text)))
    Analytics.event(this, "shared", "kind" to "text")
}

fun Context.sharePdf(r: Recording) {
    val f = Pdf.write(this, r)
    val uri = FileProvider.getUriForFile(this, "$packageName.files", f)
    val send = Intent(Intent.ACTION_SEND).setType("application/pdf").putExtra(Intent.EXTRA_STREAM, uri)
        .putExtra(Intent.EXTRA_TEXT, shareLine()).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    startActivity(Intent.createChooser(send, getString(R.string.share_pdf)))
    Analytics.event(this, "shared", "kind" to "pdf")
}

/** Shares a text file (subtitles, transcript with times) made from [body]. */
fun Context.shareTextFile(r: Recording, body: String, ext: String, mime: String, label: Int) {
    val dir = File(cacheDir, "share").apply { mkdirs(); listFiles()?.forEach { it.delete() } }
    val out = File(dir, fileNameFor(r.title, ext)).apply { writeText(body) }
    val uri = FileProvider.getUriForFile(this, "$packageName.files", out)
    val send = Intent(Intent.ACTION_SEND).setType(mime).putExtra(Intent.EXTRA_STREAM, uri)
        .putExtra(Intent.EXTRA_SUBJECT, r.title).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    startActivity(Intent.createChooser(send, getString(label)))
    Analytics.event(this, "shared", "kind" to "file")
}

/** Shares the audio as uncompressed WAV (made on the spot in the share folder; big, about 10 MB a minute). */
fun Context.shareWav(r: Recording, wav: File) {
    val uri = FileProvider.getUriForFile(this, "$packageName.files", wav)
    val send = Intent(Intent.ACTION_SEND).setType("audio/wav").putExtra(Intent.EXTRA_STREAM, uri)
        .putExtra(Intent.EXTRA_TEXT, shareLine()).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    startActivity(Intent.createChooser(send, getString(R.string.share_wav)))
    Analytics.event(this, "shared", "kind" to "wav")
}

fun Context.wavFileFor(r: Recording): File =
    File(File(cacheDir, "share").apply { mkdirs(); listFiles()?.forEach { it.delete() } }, fileNameFor(r.title, "wav"))

/** Copies the audio into the phone's shared Recordings (Android 12+) or Music folder, where file managers see it. */
fun Context.saveToPhone(r: Recording): Boolean {
    val src = Library.get(this).listen(r) ?: return false
    val folder = if (Build.VERSION.SDK_INT >= 31) Environment.DIRECTORY_RECORDINGS else Environment.DIRECTORY_MUSIC
    val name = fileNameFor(r.title, src.extension)
    return runCatching {
        if (Build.VERSION.SDK_INT >= 29) {
            val values = ContentValues().apply {
                put(MediaStore.Audio.Media.DISPLAY_NAME, name)
                put(MediaStore.Audio.Media.MIME_TYPE, if (src.extension == "m4a") "audio/mp4" else "audio/aac")
                put(MediaStore.Audio.Media.RELATIVE_PATH, "$folder/Awaaz")
                put(MediaStore.Audio.Media.IS_PENDING, 1)
            }
            val uri = contentResolver.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, values)!!
            contentResolver.openOutputStream(uri)!!.use { out -> src.inputStream().use { it.copyTo(out) } }
            values.clear(); values.put(MediaStore.Audio.Media.IS_PENDING, 0)
            contentResolver.update(uri, values, null, null)
        } else {
            // Android 8–9: app-specific music folder needs no permission and is visible over USB.
            val dir = File(getExternalFilesDir(Environment.DIRECTORY_MUSIC), "Awaaz").apply { mkdirs() }
            src.copyTo(File(dir, name), overwrite = true)
        }
        Analytics.event(this, "shared", "kind" to "phone")
        true
    }.getOrDefault(false)
}

/** One line with the app's Play link, added to everything we share (WhatsApp shows it as the caption, email as the
 *  body), so whoever gets it can find the app. */
fun Context.shareLine() = getString(R.string.share_app_line, Links.SHARE_URL)

/** Opens Awaaz on the Play Store app, or on the web if there is no Play Store. */
fun Context.openPlayPage() {
    try {
        startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse("market://details?id=$packageName"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (e: android.content.ActivityNotFoundException) { openUrl(Links.PLAY) }
}
