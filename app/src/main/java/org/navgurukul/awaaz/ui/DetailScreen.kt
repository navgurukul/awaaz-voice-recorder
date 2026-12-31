package org.navgurukul.awaaz.ui

import android.app.Activity
import androidx.compose.foundation.background
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.material.icons.filled.Star
import androidx.compose.ui.res.pluralStringResource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.navgurukul.awaaz.audio.Edit
import org.navgurukul.awaaz.data.Export
import org.navgurukul.awaaz.data.Fillers
import org.navgurukul.awaaz.data.KeyLines
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.work.WorkInfo
import androidx.work.WorkManager
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import org.navgurukul.awaaz.R
import org.navgurukul.awaaz.Settings
import org.navgurukul.awaaz.audio.Clean
import org.navgurukul.awaaz.audio.CleanOptions
import org.navgurukul.awaaz.data.Kind
import org.navgurukul.awaaz.data.Library
import org.navgurukul.awaaz.data.Recording
import org.navgurukul.awaaz.data.TranscriptState
import org.navgurukul.awaaz.transcribe.Models
import org.navgurukul.awaaz.transcribe.Speakers
import androidx.compose.foundation.rememberScrollState
import org.navgurukul.awaaz.transcribe.Languages
import org.navgurukul.awaaz.transcribe.SpeechModel
import org.navgurukul.awaaz.transcribe.Transcription

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DetailScreen(id: String, onBack: () -> Unit, onLanguages: () -> Unit, onEdit: (String) -> Unit, onOpen: (String) -> Unit) {
    val ctx = LocalContext.current
    val lib = Library.get(ctx)
    val items by lib.items.collectAsState()
    val r = items.firstOrNull { it.id == id }
    if (r == null) { LaunchedEffect(Unit) { onBack() }; return }

    var editing by rememberSaveable { mutableStateOf(false) }
    var draft by rememberSaveable { mutableStateOf("") }
    var renaming by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var confirmRedo by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    var cleanDialog by remember { mutableStateOf(false) }
    var finding by remember { mutableStateOf(false) }
    var fillers by remember { mutableStateOf<Int?>(null) }
    var keyLines by remember { mutableStateOf(false) }
    var askSpeakers by remember { mutableStateOf(false) }
    var naming by remember { mutableStateOf<Int?>(null) }
    val nameOf: (Int) -> String = { ctx.speakerName(r, it) }
    var selected by remember(id) { mutableStateOf(setOf<Int>()) }
    var working by remember { mutableStateOf<Float?>(null) }
    var failed by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val player = rememberPlayer(r)
    BackHandler(enabled = selected.isNotEmpty()) { selected = emptySet() }

    /** Keep or cut the audio behind the selected lines, saved as a new recording. */
    fun editLines(remove: Boolean) {
        val file = lib.listen(r) ?: return
        val dur = (org.navgurukul.awaaz.audio.Audio.durationMs(file).takeIf { it > 0 } ?: r.durationMs).coerceAtLeast(1)
        val keep = Edit.keepFromSelection(dur, Edit.lineRanges(r.segments, selected, dur), remove)
        player?.pause(); working = 0f
        scope.launch {
            val newId = saveEdit(ctx, r, file, dur, keep) { working = it }
            working = null
            if (newId == null) failed = true else { selected = emptySet(); onOpen(newId) }
        }
    }

    Scaffold(topBar = {
        TopAppBar(
            title = { Text(r.title, maxLines = 1, modifier = Modifier.clickable { renaming = true }) },
            navigationIcon = { IconButton(onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, stringResource(R.string.back)) } },
            actions = {
                if (editing) TextButton({ lib.update(id) { it.copy(editedText = draft) }; editing = false }) { Text(stringResource(R.string.save)) }
                else {
                    if (r.hasText) IconButton({ draft = r.text; editing = true }) { Icon(Icons.Outlined.Edit, stringResource(R.string.edit_text)) }
                    if (r.kind == Kind.AUDIO) IconButton({ onEdit(r.id) }) { Icon(Icons.Outlined.ContentCut, stringResource(R.string.edit_audio)) }
                    IconButton({ menu = true }) { Icon(Icons.Outlined.Share, stringResource(R.string.share)) }
                    DropdownMenu(menu, { menu = false }) {
                        if (r.kind == Kind.AUDIO) {
                            MenuRow(R.string.share_audio, Icons.Outlined.AudioFile) { menu = false; ctx.shareAudio(r) }
                        }
                        if (r.hasText) {
                            MenuRow(R.string.share_text, Icons.Outlined.TextSnippet) { menu = false; ctx.shareText(r) }
                            MenuRow(R.string.share_pdf, Icons.Outlined.PictureAsPdf) { menu = false; ctx.sharePdf(r) }
                            MenuRow(R.string.copy_text, Icons.Outlined.ContentCopy) { menu = false; ctx.copyText(ctx.textForSharing(r)) }
                        }
                        if (r.editedText == null && r.segments.size >= 6) MenuRow(R.string.key_lines, Icons.Outlined.Summarize) { menu = false; keyLines = true }
                        if (r.editedText == null && r.segments.isNotEmpty()) {
                            MenuRow(R.string.share_timed, Icons.Outlined.Schedule) {
                                menu = false; ctx.shareTextFile(r, Export.timedText(r.segments, r.highlights.toSet(), nameOf), "txt", "text/plain", R.string.share_timed)
                            }
                            MenuRow(R.string.share_srt, Icons.Outlined.ClosedCaption) {
                                menu = false; ctx.shareTextFile(r, Export.srt(r.segments, nameOf), "srt", "application/x-subrip", R.string.share_srt)
                            }
                            MenuRow(R.string.share_vtt, Icons.Outlined.ClosedCaption) {
                                menu = false; ctx.shareTextFile(r, Export.vtt(r.segments, nameOf), "vtt", "text/vtt", R.string.share_vtt)
                            }
                            if (r.highlights.isNotEmpty()) MenuRow(R.string.share_highlights, Icons.Outlined.Star) {
                                menu = false
                                val hl = r.highlights.toSet()
                                ctx.shareTextFile(r, Export.timedText(r.segments.filter { it.startMs in hl }, name = nameOf), "txt", "text/plain", R.string.share_highlights)
                            }
                        }
                        if (r.kind == Kind.AUDIO) MenuRow(R.string.share_wav, Icons.Outlined.GraphicEq) {
                            menu = false
                            val src = lib.listen(r)
                            // WAV is about 10 MB a minute (48 kHz stereo at most): check there is room first.
                            val need = (r.durationMs / 1000 + 1) * 48_000L * 2 * 2 + 50_000_000L
                            if (src != null && ctx.cacheDir.usableSpace < need) ctx.toast(R.string.err_no_space_wav)
                            else if (src != null) { working = 0f; scope.launch {
                                val out = ctx.wavFileFor(r)
                                val ok = withContext(Dispatchers.IO) { org.navgurukul.awaaz.audio.Wav.write(src, out) }
                                working = null
                                if (ok) ctx.shareWav(r, out) else failed = true
                            } }
                        }
                        if (r.kind == Kind.AUDIO) MenuRow(R.string.save_to_phone, Icons.Outlined.Download) {
                            menu = false; ctx.toast(if (ctx.saveToPhone(r)) R.string.saved_to_phone else R.string.err_save_phone)
                        }
                        if (r.hasText) MenuRow(R.string.find_replace, Icons.Outlined.FindReplace) { menu = false; finding = true }
                        if (r.hasText) MenuRow(R.string.remove_fillers, Icons.Outlined.CleaningServices) {
                            menu = false
                            val n = Fillers.remove(r.text).second
                            if (n == 0) ctx.toast(R.string.no_fillers) else fillers = n
                        }
                        if (r.kind == Kind.AUDIO && r.transcript == TranscriptState.DONE && r.editedText == null && r.segments.isNotEmpty())
                            MenuRow(R.string.label_speakers, Icons.Outlined.RecordVoiceOver) { menu = false; askSpeakers = true }
                        MenuRow(R.string.rename, Icons.Outlined.DriveFileRenameOutline) { menu = false; renaming = true }
                        if (r.kind == Kind.AUDIO && r.transcript == TranscriptState.DONE)
                            MenuRow(R.string.transcribe_again, Icons.Outlined.Refresh) { menu = false; confirmRedo = true }
                        MenuRow(R.string.delete, Icons.Outlined.Delete) { menu = false; confirmDelete = true }
                    }
                }
            },
        )
    }, bottomBar = {
        if (selected.isNotEmpty()) SelectionBar(
            count = selected.size,
            allHighlighted = selected.all { r.segments.getOrNull(it)?.startMs in r.highlights },
            onHighlight = {
                val starts = selected.mapNotNull { r.segments.getOrNull(it)?.startMs }.toSet()
                val all = starts.all { it in r.highlights }
                lib.update(id) { it.copy(highlights = if (all) it.highlights - starts else (it.highlights + starts).distinct().sorted()) }
                selected = emptySet()
            },
            onKeep = { editLines(remove = false) },
            onCut = { editLines(remove = true) },
            onCopy = {
                ctx.copyText(selected.sorted().mapNotNull { r.segments.getOrNull(it)?.text }.joinToString("\n")); selected = emptySet()
            },
            onClose = { selected = emptySet() },
            canEdit = r.kind == Kind.AUDIO && working == null,
        )
    }) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            Text(
                listOfNotNull(formatDate(r.createdAt), if (r.recovered) stringResource(R.string.recovered) else null).joinToString(" · "),
                Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            player?.let {
                Aurora(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp).clip(MaterialTheme.shapes.large), 0.8f) {
                    Box(Modifier.padding(vertical = 8.dp)) { PlayerBar(it, r) { cleanDialog = true } }
                }
            }
            when {
                editing -> OutlinedTextField(
                    draft, { draft = it }, Modifier.fillMaxSize().padding(16.dp),
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                )
                r.kind == Kind.NOTE || r.transcript == TranscriptState.DONE || r.editedText != null -> Column {
                    SpeakersProgress(r)
                    TranscriptView(r, player, selected, onName = { naming = it }) { selected = it }
                }
                r.transcript == TranscriptState.QUEUED || r.transcript == TranscriptState.RUNNING -> Running(r, player)
                else -> GetText(r, onLanguages)
            }
        }
    }

    if (cleanDialog) CleanDialog(r) { cleanDialog = false }
    if (finding) FindReplaceDialog(r) { finding = false }
    if (keyLines) KeyLinesDialog(r, player, nameOf) { keyLines = false }
    fillers?.let { n ->
        AlertDialog(
            onDismissRequest = { fillers = null },
            icon = { Icon(Icons.Outlined.CleaningServices, null) },
            title = { Text(stringResource(R.string.remove_fillers)) },
            text = { Text(pluralStringResource(R.plurals.fillers_found, n, n)) },
            confirmButton = {
                TextButton({
                    lib.update(id) {
                        if (it.editedText != null) it.copy(editedText = Fillers.remove(it.editedText).first)
                        else it.copy(segments = Fillers.removeInSegments(it.segments).first)
                    }
                    fillers = null
                }) { Text(stringResource(R.string.remove)) }
            },
            dismissButton = { TextButton({ fillers = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
    if (askSpeakers) SpeakersDialog(r) { askSpeakers = false }
    naming?.let { k -> RenameSpeakerDialog(r, k) { naming = null } }
    working?.let { p ->
        AlertDialog(onDismissRequest = {}, confirmButton = {}, title = { Text(stringResource(R.string.saving)) },
            text = { if (p > 0f) LinearProgressIndicator(progress = { p }, Modifier.fillMaxWidth()) else LinearProgressIndicator(Modifier.fillMaxWidth()) })
    }
    if (failed) AlertDialog(onDismissRequest = { failed = false }, text = { Text(stringResource(R.string.edit_failed)) },
        confirmButton = { TextButton({ failed = false }) { Text(stringResource(R.string.ok)) } })
    if (renaming) {
        var t by remember { mutableStateOf(r.title) }
        AlertDialog(
            onDismissRequest = { renaming = false },
            title = { Text(stringResource(R.string.rename)) },
            text = { OutlinedTextField(t, { t = it }, singleLine = true) },
            confirmButton = { TextButton({ if (t.isNotBlank()) lib.update(id) { it.copy(title = t.trim()) }; renaming = false }) { Text(stringResource(R.string.save)) } },
            dismissButton = { TextButton({ renaming = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
    if (confirmDelete) AlertDialog(
        onDismissRequest = { confirmDelete = false },
        title = { Text(stringResource(R.string.delete_title)) },
        text = { Text(stringResource(R.string.delete_body)) },
        confirmButton = { TextButton({ confirmDelete = false; Transcription.cancel(ctx, id); Clean.cancel(ctx, id); lib.delete(id); onBack() }) { Text(stringResource(R.string.delete)) } },
        dismissButton = { TextButton({ confirmDelete = false }) { Text(stringResource(R.string.cancel)) } },
    )
    if (confirmRedo) AlertDialog(
        onDismissRequest = { confirmRedo = false },
        title = { Text(stringResource(R.string.transcribe_again)) },
        text = { Text(stringResource(R.string.transcribe_again_body)) },
        confirmButton = { TextButton({ confirmRedo = false; lib.update(id) { it.copy(transcript = TranscriptState.NONE, segments = emptyList(), editedText = null, doneUpToMs = 0, highlights = emptyList(), speakerNames = emptyList()) } }) { Text(stringResource(R.string.ok)) } },
        dismissButton = { TextButton({ confirmRedo = false }) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
private fun MenuRow(label: Int, icon: androidx.compose.ui.graphics.vector.ImageVector, onClick: () -> Unit) =
    DropdownMenuItem(text = { Text(stringResource(label)) }, leadingIcon = { Icon(icon, null) }, onClick = onClick)

@Composable
private fun rememberPlayer(r: Recording): ExoPlayer? {
    val ctx = LocalContext.current
    // Original or clean copy; switching between them keeps the place and whether it was playing.
    val file = remember(r.audioFile, r.cleanFile, r.useClean) { Library.get(ctx).listen(r) } ?: return null
    val last = remember { longArrayOf(0, 0) } // position, playing
    val player = remember(file) {
        ExoPlayer.Builder(ctx).build().apply {
            setMediaItem(MediaItem.fromUri(android.net.Uri.fromFile(file)))
            skipSilenceEnabled = Settings.skipSilence(ctx)
            playbackParameters = PlaybackParameters(Settings.speed(ctx))
            prepare()
            if (last[0] > 0) seekTo(last[0])
            if (last[1] == 1L) play()
        }
    }
    DisposableEffect(player) { onDispose { last[0] = player.currentPosition; last[1] = if (player.isPlaying) 1 else 0; player.release() } }
    return player
}

/** The recording's waveform for the seek bar, worked out in the background (null until it is ready). */
@Composable
private fun rememberPeaks(r: Recording): FloatArray? {
    val ctx = LocalContext.current
    val file = remember(r.audioFile, r.cleanFile, r.useClean) { Library.get(ctx).listen(r) } ?: return null
    val peaks by produceState<FloatArray?>(null, file) {
        value = withContext(Dispatchers.Default) {
            runCatching { org.navgurukul.awaaz.audio.Peaks.of(file, ctx.cacheDir) { isActive } }.getOrNull()
        }
    }
    return peaks
}

@Composable
private fun playerPosition(p: ExoPlayer): Pair<Long, Boolean> {
    var pos by remember { mutableLongStateOf(0L) }
    var playing by remember { mutableStateOf(false) }
    LaunchedEffect(p) { while (true) { pos = p.currentPosition; playing = p.isPlaying; delay(200) } }
    return pos to playing
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PlayerBar(p: ExoPlayer, r: Recording, onCleanOptions: () -> Unit) {
    val ctx = LocalContext.current
    val (pos, playing) = playerPosition(p)
    val dur = (p.duration.takeIf { it > 0 } ?: r.durationMs).coerceAtLeast(1)
    var speed by remember { mutableFloatStateOf(Settings.speed(ctx)) }
    var skip by remember { mutableStateOf(Settings.skipSilence(ctx)) }
    Column(Modifier.padding(horizontal = 16.dp)) {
        val peaks = rememberPeaks(r)
        if (peaks != null) WaveSeekBar(peaks, pos.toFloat() / dur, onSeek = { p.seekTo((it * dur).toLong()) },
            modifier = Modifier.fillMaxWidth().height(104.dp).padding(top = 12.dp, bottom = 6.dp)
                .semantics { contentDescription = ctx.getString(R.string.seek_bar) })
        else Slider(value = (pos.toFloat() / dur).coerceIn(0f, 1f), onValueChange = { p.seekTo((it * dur).toLong()) })
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(formatDuration(pos), style = MaterialTheme.typography.bodySmall)
            Text(formatDuration(dur), style = MaterialTheme.typography.bodySmall)
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
            IconButton({ p.seekTo((p.currentPosition - 10_000).coerceAtLeast(0)) }, Modifier.size(56.dp)) { Icon(Icons.Outlined.Replay10, stringResource(R.string.back10)) }
            FilledIconButton({
                if (p.playbackState == Player.STATE_ENDED) p.seekTo(0)
                if (p.isPlaying) p.pause() else p.play()
            }, Modifier.size(68.dp).clip(androidx.compose.foundation.shape.CircleShape).background(Studio.action),
                colors = IconButtonDefaults.filledIconButtonColors(containerColor = androidx.compose.ui.graphics.Color.Transparent,
                    contentColor = androidx.compose.ui.graphics.Color.White)) {
                Icon(if (playing) Icons.Outlined.Pause else Icons.Outlined.PlayArrow, stringResource(if (playing) R.string.pause else R.string.play), Modifier.size(32.dp))
            }
            IconButton({ p.seekTo(p.currentPosition + 10_000) }, Modifier.size(56.dp)) { Icon(Icons.Outlined.Forward10, stringResource(R.string.fwd10)) }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            AssistChip(onClick = {
                val next = SPEEDS[(SPEEDS.indexOf(speed).takeIf { it >= 0 } ?: 2).plus(1) % SPEEDS.size]
                speed = next; p.playbackParameters = PlaybackParameters(next); Settings.setSpeed(ctx, next)
            }, label = { Text(stringResource(R.string.speed_x, speed.toString().removeSuffix(".0"))) }, leadingIcon = { Icon(Icons.Outlined.Speed, null) })
            FilterChip(selected = skip, onClick = {
                skip = !skip; p.skipSilenceEnabled = skip; Settings.setSkipSilence(ctx, skip)
            }, label = { Text(stringResource(R.string.skip_silence)) })
            CleanChip(r, onCleanOptions)
        }
        if (r.marks.isNotEmpty()) Row(Modifier.fillMaxWidth().horizontalScroll(androidx.compose.foundation.rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Outlined.Flag, stringResource(R.string.flags), tint = MaterialTheme.colorScheme.tertiary, modifier = Modifier.size(18.dp))
            r.marks.forEach { m ->
                SuggestionChip(onClick = { p.seekTo(m); p.play() }, label = { Text(formatDuration(m)) })
            }
        }
    }
}

private val SPEEDS = listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f)

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun TranscriptView(r: Recording, player: ExoPlayer?, selected: Set<Int>, onName: (Int) -> Unit = {}, onSelect: (Set<Int>) -> Unit) {
    val ctx = LocalContext.current
    if (!r.hasText) {
        Text(stringResource(if (r.kind == Kind.NOTE) R.string.note_empty else R.string.no_speech), Modifier.padding(16.dp),
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        return
    }
    val draftNote = @Composable {
        Text(stringResource(R.string.draft_note) + " " + stringResource(R.string.select_hint), Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    if (r.editedText != null || r.segments.isEmpty() || player == null) {
        LazyColumn(contentPadding = PaddingValues(16.dp)) {
            item { Text(r.text, style = MaterialTheme.typography.bodyLarge) }
        }
        return
    }
    val (pos, isPlaying) = playerPosition(player)
    val current = r.segments.indexOfLast { it.startMs <= pos }
    val list = rememberLazyListState()
    // While playing, keep the line being heard on screen (item 0 is the note above the lines).
    LaunchedEffect(current, isPlaying) {
        if (isPlaying && current >= 0 && selected.isEmpty() && list.layoutInfo.visibleItemsInfo.none { it.index == current + 1 && it.offset >= 0 }) {
            list.animateScrollToItem(current + 1)
        }
    }
    LazyColumn(state = list, contentPadding = PaddingValues(vertical = 8.dp)) {
        item { draftNote() }
        itemsIndexed(r.segments) { i, s ->
            val on = i == current && player.isPlaying
            val picked = i in selected
            val starred = s.startMs in r.highlights
            Row(
                Modifier.fillMaxWidth()
                    .combinedClickable(
                        onClick = { if (selected.isNotEmpty()) onSelect(if (picked) selected - i else selected + i) else { player.seekTo(s.startMs); player.play() } },
                        onLongClick = { onSelect(if (picked) selected - i else selected + i) },
                    )
                    .background(androidx.compose.animation.animateColorAsState(when {
                        picked -> MaterialTheme.colorScheme.secondaryContainer
                        on -> MaterialTheme.colorScheme.primaryContainer
                        starred -> MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.45f)
                        else -> MaterialTheme.colorScheme.surface
                    }, label = "line").value)
                    .padding(horizontal = 16.dp, vertical = 10.dp),
            ) {
                Column(Modifier.width(56.dp)) {
                    Text(formatDuration(s.startMs), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                    if (starred) Icon(Icons.Filled.Star, stringResource(R.string.highlighted), Modifier.padding(top = 4.dp).size(16.dp),
                        tint = MaterialTheme.colorScheme.tertiary)
                }
                Column {
                    if (s.speaker >= 0 && r.segments.getOrNull(i - 1)?.speaker != s.speaker) Text(
                        ctx.speakerName(r, s.speaker),
                        Modifier.clickable { onName(s.speaker) }.padding(bottom = 2.dp),
                        style = MaterialTheme.typography.labelLarge, color = speakerColor(s.speaker),
                    )
                    Text(s.text, style = MaterialTheme.typography.bodyLarge)
                }
            }
        }
    }
}

@Composable
private fun workProgress(name: String): Pair<WorkInfo.State?, Float> {
    val ctx = LocalContext.current
    val infos by remember(name) { WorkManager.getInstance(ctx).getWorkInfosForUniqueWorkFlow(name) }.collectAsState(emptyList())
    val w = infos.firstOrNull()
    return w?.state to (w?.progress?.getFloat("p", 0f) ?: 0f)
}

@Composable
private fun Running(r: Recording, player: ExoPlayer?) {
    val ctx = LocalContext.current
    val hearing = r.lang == null || r.lang == Languages.AUTO
    val m = SpeechModel.of(r.lang)
    val (dlState, dlP) = workProgress(Models.workName(m))
    val (_, txP) = workProgress(Transcription.workName(r.id))
    val downloading = !hearing && !Models.installed(ctx, m)
    Column(Modifier.padding(16.dp)) {
        Text(
            when {
                hearing -> stringResource(R.string.hearing_language)
                downloading -> stringResource(R.string.downloading_model, Languages.name(r.lang))
                else -> stringResource(R.string.transcribing_in, Languages.name(r.lang))
            },
            style = MaterialTheme.typography.titleMedium,
        )
        Spacer(Modifier.height(8.dp))
        val p = if (downloading) dlP else txP
        if (p > 0f) LinearProgressIndicator(progress = { p }, Modifier.fillMaxWidth()) else LinearProgressIndicator(Modifier.fillMaxWidth())
        Spacer(Modifier.height(8.dp))
        Text(
            stringResource(if (downloading && dlState == WorkInfo.State.ENQUEUED) R.string.waiting_network else R.string.transcribing_hint),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        TextButton({ Transcription.cancel(ctx, r.id) }) { Text(stringResource(R.string.stop)) }
    }
    if (r.segments.isNotEmpty()) TranscriptView(r, player, emptySet()) {}
}

@Composable
private fun GetText(r: Recording, onLanguages: () -> Unit) {
    val ctx = LocalContext.current
    // Once the language has been heard, it is chosen here and its pack's size is shown before anything downloads.
    var choice by rememberSaveable(r.lang) { mutableStateOf(r.lang?.let { if (it == Languages.AUTO) it else Languages.base(it) } ?: Settings.speechLang(ctx)) }
    val m = SpeechModel.of(choice)
    val here = choice == Languages.AUTO || Models.installed(ctx, m)
    Column(Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState()).padding(16.dp).fillMaxWidth()) {
        if (r.transcript == TranscriptState.FAILED) {
            Text(stringResource(R.string.status_failed_long), color = MaterialTheme.colorScheme.error)
            Spacer(Modifier.height(12.dp))
        }
        Text(stringResource(R.string.get_text_title), style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(4.dp))
        Text(stringResource(R.string.get_text_body), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(12.dp))
        Text(stringResource(R.string.spoken_language), style = MaterialTheme.typography.labelLarge)
        if (Languages.known(r.lang)) Text(stringResource(R.string.heard_as, Languages.name(r.lang)), Modifier.padding(vertical = 4.dp),
            style = MaterialTheme.typography.bodyMedium, color = Studio.Glow)
        LanguagePicker(choice, { choice = it })
        HindiLettersSwitch(choice)
        Spacer(Modifier.height(12.dp))
        Button({ Transcription.start(ctx, r.id, choice, fresh = true) }, Modifier.fillMaxWidth().heightIn(min = 52.dp)) {
            Icon(Icons.Outlined.Subject, null); Spacer(Modifier.width(8.dp))
            Text(if (here) stringResource(R.string.get_text) else stringResource(R.string.get_text_mb, m.sizeMb))
        }
        Spacer(Modifier.height(8.dp))
        if (choice == Languages.AUTO) Text(stringResource(R.string.lang_auto_desc), style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (!here) {
            Text(stringResource(R.string.model_once, m.languageNames, m.sizeMb),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            TextButton(onLanguages) { Text(stringResource(R.string.manage_languages)) }
        }
    }
}

/** Off: "Clean sound". Working: progress. Done: an Original/Clean switch, with a settings icon to clean again. */
@Composable
private fun CleanChip(r: Recording, onOptions: () -> Unit) {
    val ctx = LocalContext.current
    val (state, p) = workProgress(Clean.workName(r.id))
    val running = state == WorkInfo.State.RUNNING || state == WorkInfo.State.ENQUEUED
    when {
        running -> AssistChip(onClick = {}, label = { Text(stringResource(R.string.cleaning, (p * 100).toInt())) },
            leadingIcon = { CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp) })
        r.cleanFile != null -> FilterChip(
            selected = r.useClean,
            onClick = { Library.get(ctx).update(r.id) { it.copy(useClean = !it.useClean) } },
            label = { Text(stringResource(R.string.clean_sound)) },
            leadingIcon = { Icon(if (r.useClean) Icons.Outlined.AutoFixHigh else Icons.Outlined.AutoFixOff, null, Modifier.size(18.dp)) },
            trailingIcon = {
                Icon(Icons.Outlined.Tune, stringResource(R.string.clean_options), Modifier.size(18.dp).clickable(onClick = onOptions))
            },
        )
        else -> AssistChip(onClick = onOptions,
            label = { Text(stringResource(if (r.cleanFailed) R.string.clean_retry else R.string.clean_sound)) },
            leadingIcon = { Icon(Icons.Outlined.AutoFixHigh, null, Modifier.size(18.dp)) })
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CleanDialog(r: Recording, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    var o by remember { mutableStateOf(Settings.cleanOptions(ctx)) }
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Outlined.AutoFixHigh, null) },
        title = { Text(stringResource(R.string.clean_sound)) },
        text = {
            Column(Modifier.verticalScrollIfNeeded()) {
                Text(stringResource(R.string.clean_body), style = MaterialTheme.typography.bodyMedium)
                Spacer(Modifier.height(12.dp))
                Text(stringResource(R.string.clean_noise), style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(R.string.noise_off, R.string.noise_low, R.string.noise_medium, R.string.noise_high).forEachIndexed { i, l ->
                        FilterChip(selected = o.noise == i, onClick = { o = o.copy(noise = i) }, label = { Text(stringResource(l)) })
                    }
                }
                CleanSwitch(R.string.clean_hum, o.hum) { o = o.copy(hum = it) }
                CleanSwitch(R.string.clean_voice, o.voice) { o = o.copy(voice = it) }
                CleanSwitch(R.string.clean_level, o.level) { o = o.copy(level = it) }
                if (r.cleanFile != null) TextButton({ Clean.remove(ctx, r.id); onDismiss() }) {
                    Text(stringResource(R.string.clean_remove), color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = {
            Button({ Settings.setCleanOptions(ctx, o); Clean.start(ctx, r.id, o); onDismiss() },
                enabled = o != CleanOptions(noise = 0, hum = false, voice = false, level = false)) {
                Text(stringResource(R.string.clean_now))
            }
        },
        dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
private fun CleanSwitch(label: Int, on: Boolean, set: (Boolean) -> Unit) = Row(
    Modifier.fillMaxWidth().clickable { set(!on) }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically,
) {
    Text(stringResource(label), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
    Switch(on, set)
}

@Composable
private fun Modifier.verticalScrollIfNeeded(): Modifier =
    this.then(Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState()))

/** Shown while transcript lines are selected: highlight them, keep or cut their audio, or copy their text. */
@Composable
private fun SelectionBar(
    count: Int, allHighlighted: Boolean, canEdit: Boolean,
    onHighlight: () -> Unit, onKeep: () -> Unit, onCut: () -> Unit, onCopy: () -> Unit, onClose: () -> Unit,
) {
    Surface(tonalElevation = 3.dp, shadowElevation = 8.dp) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 8.dp, vertical = 6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClose) { Icon(Icons.Outlined.Close, stringResource(R.string.clear)) }
                Text(stringResource(R.string.lines_selected, count), style = MaterialTheme.typography.titleSmall)
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                BarAction(if (allHighlighted) Icons.Filled.Star else Icons.Outlined.StarOutline,
                    if (allHighlighted) R.string.unhighlight else R.string.highlight, true, onHighlight)
                BarAction(Icons.Outlined.Crop, R.string.keep_lines, canEdit, onKeep)
                BarAction(Icons.Outlined.ContentCut, R.string.cut_lines, canEdit, onCut)
                BarAction(Icons.Outlined.ContentCopy, R.string.copy_text, true, onCopy)
            }
        }
    }
}

@Composable
private fun BarAction(icon: androidx.compose.ui.graphics.vector.ImageVector, label: Int, enabled: Boolean, onClick: () -> Unit) =
    Column(Modifier.clickable(enabled = enabled, onClick = onClick).padding(horizontal = 8.dp, vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(icon, null, tint = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.outline)
        Text(stringResource(label), style = MaterialTheme.typography.labelMedium,
            color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.outline)
    }

/** Key lines picked from the transcript: tap one to hear it, highlight them all, or share them with their times. */
@Composable
private fun KeyLinesDialog(r: Recording, player: ExoPlayer?, nameOf: (Int) -> String, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val picked by produceState<List<Int>?>(null, r.segments) { value = withContext(Dispatchers.Default) { KeyLines.pick(r.segments) } }
    val lines = picked?.mapNotNull { r.segments.getOrNull(it) }
    val found = lines?.takeIf { it.isNotEmpty() }
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Outlined.Summarize, null) },
        title = { Text(stringResource(R.string.key_lines)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                when {
                    lines == null -> LinearProgressIndicator(Modifier.fillMaxWidth())
                    lines.isEmpty() -> Text(stringResource(R.string.key_lines_none))
                    else -> {
                        Text(stringResource(R.string.key_lines_hint), style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(Modifier.height(8.dp))
                        lines.forEach { s ->
                            Row(Modifier.fillMaxWidth().clickable(enabled = player != null) { player?.seekTo(s.startMs); player?.play() }
                                .padding(vertical = 8.dp)) {
                                Text(formatDuration(s.startMs), Modifier.width(52.dp), style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.primary)
                                Text(s.text, style = MaterialTheme.typography.bodyMedium)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            if (found != null) TextButton({
                val starts = found.map { it.startMs }
                Library.get(ctx).update(r.id) { it.copy(highlights = (it.highlights + starts).distinct().sorted()) }
                onDismiss()
            }) { Text(stringResource(R.string.highlight_them)) }
            else TextButton(onDismiss) { Text(stringResource(R.string.ok)) }
        },
        dismissButton = {
            if (found != null) TextButton({
                ctx.shareTextFile(r, Export.timedText(found, name = nameOf), "txt", "text/plain", R.string.key_lines); onDismiss()
            }) { Text(stringResource(R.string.share)) }
        },
    )
}

/** Find and replace across the text, e.g. to fix a name everywhere at once. Line times stay as they are. */
@Composable
private fun FindReplaceDialog(r: Recording, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    var find by remember { mutableStateOf("") }
    var with by remember { mutableStateOf("") }
    val count = remember(find) { if (find.isBlank()) 0 else Export.replaceAll(r.text, find, with).second }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.find_replace)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(find, { find = it }, label = { Text(stringResource(R.string.find)) }, singleLine = true)
                OutlinedTextField(with, { with = it }, label = { Text(stringResource(R.string.replace_with)) }, singleLine = true)
                if (find.isNotBlank()) Text(pluralStringResource(R.plurals.found_n, count, count),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        confirmButton = {
            TextButton({
                Library.get(ctx).update(r.id) {
                    if (it.editedText != null) it.copy(editedText = Export.replaceAll(it.editedText, find, with).first)
                    else it.copy(segments = Export.replaceInSegments(it.segments, find, with).first)
                }
                ctx.toast(R.string.replaced); onDismiss()
            }, enabled = count > 0) { Text(stringResource(R.string.replace_all)) }
        },
        dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

private val SpeakerColors = listOf(0xFF1E88E5, 0xFF8E24AA, 0xFF00897B, 0xFFE65100, 0xFF3949AB, 0xFFC2185B, 0xFF558B2F, 0xFF6D4C41)
private fun speakerColor(k: Int) = androidx.compose.ui.graphics.Color(SpeakerColors[k % SpeakerColors.size])

/** Asks how many people speak, then starts speaker labels (downloading the pack the first time). */
@Composable
private fun SpeakersDialog(r: Recording, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    var count by remember { mutableIntStateOf(0) }
    val needPack = remember { !Models.installed(ctx, SpeechModel.SPEAKERS) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.label_speakers)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.speakers_body))
                if (needPack) Text(stringResource(R.string.speakers_download, SpeechModel.SPEAKERS.sizeMb),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (r.durationMs > Speakers.MAX_MS) Text(stringResource(R.string.speakers_first_30),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(stringResource(R.string.speakers_count), style = MaterialTheme.typography.titleSmall)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(0, 2, 3, 4, 5, 6).forEach { n ->
                        FilterChip(count == n, { count = n },
                            label = { Text(if (n == 0) stringResource(R.string.speakers_auto) else n.toString()) })
                    }
                }
            }
        },
        confirmButton = { TextButton({ Speakers.start(ctx, r.id, count); onDismiss() }) { Text(stringResource(R.string.start)) } },
        dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

/** While speaker labels run: progress and Cancel. Afterwards, a note if it failed or only did the first part. */
@Composable
private fun SpeakersProgress(r: Recording) {
    val ctx = LocalContext.current
    val infos by remember(r.id) { WorkManager.getInstance(ctx).getWorkInfosForUniqueWorkFlow(Speakers.workName(r.id)) }
        .collectAsState(emptyList())
    val w = infos.firstOrNull() ?: return
    var seen by rememberSaveable(w.id.toString()) { mutableStateOf(false) }
    val running = !w.state.isFinished
    val msg = when {
        running -> {
            val p = w.progress.getFloat("p", 0f)
            when {
                w.state == WorkInfo.State.ENQUEUED && !Models.installed(ctx, SpeechModel.SPEAKERS) -> stringResource(R.string.waiting_network)
                w.progress.getBoolean("dl", false) -> stringResource(R.string.downloading_pct, (p * 100).toInt())
                else -> stringResource(R.string.finding_speakers, (p * 100).toInt())
            }
        }
        seen -> return
        w.state == WorkInfo.State.FAILED -> stringResource(R.string.speakers_failed)
        w.outputData.getBoolean("cut", false) -> stringResource(R.string.speakers_first_30)
        else -> return
    }
    Surface(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp), shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.secondaryContainer) {
        Column(Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(msg, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                if (running) TextButton({ Speakers.cancel(ctx, r.id) }) { Text(stringResource(R.string.cancel)) }
                else TextButton({ seen = true }) { Text(stringResource(R.string.ok)) }
            }
            if (running) {
                val p = w.progress.getFloat("p", 0f)
                if (p > 0f) LinearProgressIndicator(progress = { p }, Modifier.fillMaxWidth()) else LinearProgressIndicator(Modifier.fillMaxWidth())
            }
        }
    }
}

/** Give a speaker a name ("Asha", "Interviewer"); it shows on every line of theirs and in shared text. */
@Composable
private fun RenameSpeakerDialog(r: Recording, k: Int, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    var name by remember { mutableStateOf(r.speakerNames.getOrNull(k).orEmpty()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.rename_speaker)) },
        text = {
            OutlinedTextField(name, { name = it.take(40) }, singleLine = true,
                placeholder = { Text(stringResource(R.string.speaker_n, k + 1)) },
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words))
        },
        confirmButton = {
            TextButton({
                Library.get(ctx).update(r.id) {
                    val names = it.speakerNames.toMutableList()
                    while (names.size <= k) names += ""
                    names[k] = name.trim(); it.copy(speakerNames = names)
                }
                onDismiss()
            }) { Text(stringResource(R.string.save)) }
        },
        dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}
