package org.navgurukul.awaaz.data

import android.content.Context
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * All recordings and notes, kept in the app's private storage as `<id>.json` (+ audio) in `files/recordings/`.
 * No database: each item is a small self-contained JSON document that is read and written whole.
 * Writes go to a temp file and are renamed into place, so a crash never leaves a half-written file.
 * A write that fails (phone full, file system error) returns false from [save] instead of crashing, and leaves
 * the item as it was on disk.
 */
class Library private constructor(context: Context) {
    val dir: File = File(context.filesDir, "recordings").apply { mkdirs() }
    /** How files are written; tests swap in one that fails like a full phone. */
    internal var disk: Disk = Disk.Real
    private val _items = MutableStateFlow<List<Recording>>(emptyList())
    val items: StateFlow<List<Recording>> = _items.asStateFlow()

    init { reload() }

    @Synchronized
    fun reload() {
        _items.value = dir.listFiles { f -> f.name.endsWith(".json") }.orEmpty().mapNotNull { f ->
            runCatching { Recording.fromJson(JSONObject(f.readText())) }
                .onFailure { Log.w(TAG, "Unreadable ${f.name}", it) }.getOrNull()
        }.sortedByDescending { it.createdAt }
    }

    fun get(id: String): Recording? = _items.value.firstOrNull { it.id == id }

    /**
     * Writes [r] to `<id>.json.tmp`, then moves it over `<id>.json` in one step. Returns false if either step failed
     * (most often a full phone): the old `<id>.json`, if any, is untouched and the list does not change.
     */
    @Synchronized
    fun save(r: Recording): Boolean {
        val dst = File(dir, "${r.id}.json")
        val tmp = File(dir, "${r.id}.json.tmp")
        try {
            disk.write(tmp, r.toJson().toString())
            disk.move(tmp, dst)
        } catch (e: Exception) { // IOException for a full phone; SecurityException or others must not crash either
            Log.w(TAG, "Could not save ${r.id}", e)
            tmp.delete()
            return false
        }
        _items.value = (_items.value.filter { it.id != r.id } + r).sortedByDescending { it.createdAt }
        return true
    }

    /** Read-modify-write one item; returns the new value, or null if it no longer exists. */
    @Synchronized
    fun update(id: String, change: (Recording) -> Recording): Recording? {
        val cur = get(id) ?: return null
        return change(cur).also { save(it) }
    }

    @Synchronized
    fun delete(id: String) {
        val r = get(id)
        r?.audioFile?.let { File(dir, it).delete() }
        r?.cleanFile?.let { File(dir, it).delete() }
        File(dir, "$id.json").delete()
        _items.value = _items.value.filter { it.id != id }
    }

    /** The original audio (what speech recognition uses). */
    fun audio(r: Recording): File? = r.audioFile?.let { File(dir, it) }?.takeIf { it.exists() }

    /** What the person listens to, shares and saves: the clean copy if they chose it, else the original. */
    fun listen(r: Recording): File? =
        (if (r.useClean) r.cleanFile?.let { File(dir, it) }?.takeIf { it.exists() } else null) ?: audio(r)

    companion object {
        private const val TAG = "Library"
        @Volatile private var instance: Library? = null
        fun get(context: Context): Library =
            instance ?: synchronized(this) { instance ?: Library(context.applicationContext).also { instance = it } }

        /** Tests only: forget the shared instance, so the next [get] reads a fresh files folder. */
        internal fun resetForTests() { synchronized(this) { instance = null } }

        fun newId(now: Long = System.currentTimeMillis()): String = "r$now"

        /** "Recording 19 Dec, 4:05 PM" in the phone's language. */
        fun defaultTitle(prefix: String, now: Long = System.currentTimeMillis(), locale: Locale = Locale.getDefault()): String =
            "$prefix " + SimpleDateFormat("d MMM, h:mm a", locale).format(Date(now))
    }
}

/** The two file steps behind a safe save. [Real] is the phone's file system. */
interface Disk {
    fun write(file: File, text: String)
    /** Moves [from] over [to] in one step (replacing it), or throws. */
    fun move(from: File, to: File)

    object Real : Disk {
        override fun write(file: File, text: String) {
            java.io.FileOutputStream(file).use { out -> out.write(text.toByteArray()); out.fd.sync() } // on disk before the move
        }
        override fun move(from: File, to: File) {
            try {
                Files.move(from.toPath(), to.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            } catch (e: Exception) {
                throw if (e is IOException) e else IOException("Could not move ${from.name}", e)
            }
        }
    }
}
