package org.navgurukul.awaaz.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.work.WorkManager
import org.navgurukul.awaaz.R
import org.navgurukul.awaaz.Settings
import org.navgurukul.awaaz.data.Kind
import org.navgurukul.awaaz.data.Library
import org.navgurukul.awaaz.data.Recording
import org.navgurukul.awaaz.data.TranscriptState
import org.navgurukul.awaaz.transcribe.Languages
import org.navgurukul.awaaz.transcribe.LiveTyping
import org.navgurukul.awaaz.transcribe.Models
import org.navgurukul.awaaz.transcribe.SpeechModel

/** Speak and the words appear. Nothing is recorded: only the text is kept, as a note. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DictateScreen(onBack: () -> Unit, onSaved: (String) -> Unit, onLanguages: () -> Unit) {
    val ctx = LocalContext.current
    var choice by rememberSaveable { mutableStateOf(Settings.speechLang(ctx)) }
    val auto = choice == Languages.AUTO
    // With "detect", start in the language heard last; if its pack isn't here but another is, that one can listen first.
    val first = if (auto) Languages.likely(ctx) else choice
    val m = SpeechModel.of(first)
    val infos by remember(m) { WorkManager.getInstance(ctx).getWorkInfosForUniqueWorkFlow(Models.workName(m)) }.collectAsState(emptyList())
    val startIn = remember(first, infos) {
        if (Models.installed(ctx, m)) first
        else if (auto) SpeechModel.speech.firstOrNull { Models.installed(ctx, it) }?.langs?.first() else null
    }
    var text by rememberSaveable { mutableStateOf("") }
    var typing by remember { mutableStateOf<LiveTyping?>(null) }
    val st = typing?.state?.collectAsState()?.value
    var offer by rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(st?.offer) { st?.offer?.let { offer = it } }

    fun join(more: String) = listOf(text.trim(), more).filter { it.isNotBlank() }.joinToString(" ")
    /** Keeps what was said and forgets the listener. */
    fun take(s: LiveTyping.State) { text = join(listOf(s.text, s.open).filter { it.isNotBlank() }.joinToString(" ")); typing = null }
    LaunchedEffect(st?.phase) {
        when (st?.phase) {
            LiveTyping.Phase.DONE -> take(st)
            LiveTyping.Phase.FAILED -> { take(st); ctx.toast(R.string.err_mic_busy) }
            else -> {}
        }
    }
    DisposableEffect(Unit) { onDispose { typing?.stop() } }

    fun save() {
        typing?.let { it.stop(); take(it.state.value) }
        if (text.isBlank()) { onBack(); return }
        val now = System.currentTimeMillis()
        val r = Recording(id = Library.newId(now), title = Library.defaultTitle(ctx.getString(R.string.note_title), now),
            createdAt = now, kind = Kind.NOTE, lang = st?.lang ?: startIn, transcript = TranscriptState.DONE, editedText = text.trim())
        if (!Library.get(ctx).save(r)) { ctx.toast(R.string.err_save_failed); return } // keep the text on screen
        org.navgurukul.awaaz.Analytics.event(ctx, "note_saved")
        onSaved(r.id)
    }

    Scaffold(topBar = {
        TopAppBar(
            title = { Text(stringResource(R.string.dictate)) },
            navigationIcon = { IconButton({ typing?.stop(); onBack() }) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, stringResource(R.string.back)) } },
            actions = { TextButton(::save, enabled = text.isNotBlank() || !st?.text.isNullOrBlank()) { Text(stringResource(R.string.save)) } },
        )
    }) { pad ->
        Column(Modifier.padding(pad).fillMaxSize().padding(16.dp)) {
            LanguagePicker(choice, { choice = it; offer = null; Settings.setSpeechLang(ctx, it) }, enabled = typing == null)
            Spacer(Modifier.height(8.dp))
            if (startIn == null) { PackCard(first, onLanguages); return@Column }
            offer?.let { l -> if (!Models.installed(ctx, SpeechModel.of(l))) { PackCard(l, onLanguages, heard = true); Spacer(Modifier.height(8.dp)) } }
            OutlinedTextField(
                value = if (st == null) text else join(listOf(st.text, st.open).filter { it.isNotBlank() }.joinToString(" ")),
                onValueChange = { if (st == null) text = it }, readOnly = st != null,
                modifier = Modifier.fillMaxWidth().weight(1f),
                placeholder = { Text(stringResource(R.string.dictate_hint)) },
                shape = MaterialTheme.shapes.large,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
            )
            val listening = st?.phase == LiveTyping.Phase.LISTENING
            Box(Modifier.fillMaxWidth().height(150.dp), contentAlignment = Alignment.Center) {
                if (listening) SoundRibbons(st!!.level, Modifier.matchParentSize())
                if (st != null && !listening) CircularProgressIndicator()
                else LargeFloatingActionButton(
                    onClick = {
                        typing?.stop() ?: LiveTyping(ctx.applicationContext, startIn, auto).also { typing = it; it.start() }
                    },
                    shape = androidx.compose.foundation.shape.CircleShape,
                    containerColor = if (listening) MaterialTheme.colorScheme.surfaceVariant else RecordRed,
                    contentColor = androidx.compose.ui.graphics.Color.White,
                ) { Icon(if (listening) Icons.Outlined.Pause else Icons.Outlined.Mic, stringResource(if (listening) R.string.pause else R.string.start_speaking)) }
            }
            Text(if (listening) stringResource(R.string.listening_in, Languages.name(st!!.lang)) else stringResource(R.string.tap_to_speak),
                Modifier.fillMaxWidth(), textAlign = androidx.compose.ui.text.style.TextAlign.Center, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

/** Offers the pack that writes [lang], with its size: because it is needed to start, or because it was [heard]. */
@Composable
private fun PackCard(lang: String, onLanguages: () -> Unit, heard: Boolean = false) {
    val ctx = LocalContext.current
    val m = SpeechModel.of(lang)
    val infos by remember(m) { WorkManager.getInstance(ctx).getWorkInfosForUniqueWorkFlow(Models.workName(m)) }.collectAsState(emptyList())
    val w = infos.firstOrNull()
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            Text(stringResource(if (heard) R.string.sounds_like else R.string.model_needed, Languages.name(lang), m.sizeMb),
                style = MaterialTheme.typography.bodyLarge)
            if (m.langs.size > 1) Text(stringResource(R.string.pack_also, m.languageNames), Modifier.padding(top = 4.dp),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(12.dp))
            if (w?.state?.isFinished == false) LinearProgressIndicator(progress = { w.progress.getFloat("p", 0f) }, Modifier.fillMaxWidth())
            else Button({ Models.download(ctx, m) }) { Text(stringResource(R.string.download_mb, m.sizeMb)) }
            TextButton(onLanguages) { Text(stringResource(R.string.manage_languages)) }
        }
    }
}
