package org.navgurukul.awaaz.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.ContentCut
import androidx.compose.material.icons.outlined.Crop
import androidx.compose.material.icons.outlined.FastForward
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.navgurukul.awaaz.R
import org.navgurukul.awaaz.audio.Audio
import org.navgurukul.awaaz.audio.Edit
import org.navgurukul.awaaz.data.Library
import org.navgurukul.awaaz.data.Recording
import org.navgurukul.awaaz.data.TranscriptState
import java.io.File
import kotlin.math.abs

/**
 * Trim or cut a recording on its waveform. Drag the two handles to select; play the selection; then keep it (trim)
 * or remove it (cut). The result is saved as a new recording, so the original is never lost.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EditScreen(id: String, onBack: () -> Unit, onSaved: (String) -> Unit) {
    val ctx = LocalContext.current
    val lib = Library.get(ctx)
    val r = remember(id) { lib.get(id) }
    val file = remember(id) { r?.let { lib.listen(it) } }
    if (r == null || file == null) { LaunchedEffect(Unit) { onBack() }; return }
    val dur = remember(file) { Audio.durationMs(file).takeIf { it > 0 } ?: r.durationMs }.coerceAtLeast(1)

    val sound by produceState<Sound?>(null, file) { value = withContext(Dispatchers.Default) { analyse(file, dur, 240) } }
    val peaks = sound?.peaks
    var fades by remember { mutableStateOf(false) }
    var louder by remember { mutableStateOf(false) }
    val pauseKeep = remember(sound) { sound?.let { Edit.pauseKeepRanges(it.rms, FRAME_MS, dur) } }
    val pauseSaves = pauseKeep?.let { dur - Edit.lengthOf(it) } ?: 0L
    var a by remember { mutableFloatStateOf(0f) }
    var b by remember { mutableFloatStateOf(1f) }
    var saving by remember { mutableStateOf<Float?>(null) }
    var failed by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    val player = remember(file) {
        ExoPlayer.Builder(ctx).build().apply { setMediaItem(MediaItem.fromUri(android.net.Uri.fromFile(file))); prepare() }
    }
    DisposableEffect(player) { onDispose { player.release() } }
    var pos by remember { mutableLongStateOf(0L) }
    var playing by remember { mutableStateOf(false) }
    LaunchedEffect(player) {
        while (isActive) {
            pos = player.currentPosition; playing = player.isPlaying
            if (playing && pos >= (b * dur).toLong()) { player.pause(); player.seekTo((a * dur).toLong()) }
            delay(50)
        }
    }

    fun saveKeep(keep: List<LongRange>) {
        if (Edit.lengthOf(keep) < 500 || saving != null) return
        player.pause()
        saving = 0f
        val gain = if (louder) sound?.let { Edit.louderGain(it.peak) } ?: 1f else 1f
        scope.launch {
            val newId = saveEdit(ctx, r, file, dur, keep, fadeMs = if (fades) 600 else 0, gain = gain) { p -> saving = p }
            saving = null
            if (newId == null) { if (isActive) failed = true } else onSaved(newId)
        }
    }
    fun save(remove: Boolean) = saveKeep(Edit.keepRanges(dur, (a * dur).toLong(), (b * dur).toLong(), remove))

    Scaffold(topBar = {
        TopAppBar(
            title = { Text(stringResource(R.string.edit_audio)) },
            navigationIcon = { IconButton(onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, stringResource(R.string.back)) } },
        )
    }) { pad ->
        Column(Modifier.padding(pad).fillMaxSize().padding(16.dp)) {
            Text(r.title, style = MaterialTheme.typography.titleMedium)
            Text(stringResource(R.string.edit_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(16.dp))
            Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainer) {
                Waveform(peaks, a, b, pos.toFloat() / dur, r.marks.map { it.toFloat() / dur },
                    onSeek = { f -> player.seekTo((f * dur).toLong()) },
                    onMove = { which, f ->
                        if (which == 0) a = f.coerceIn(0f, b - 0.002f) else b = f.coerceIn(a + 0.002f, 1f)
                    },
                    modifier = Modifier.fillMaxWidth().height(180.dp).padding(vertical = 16.dp, horizontal = 8.dp))
            }
            Spacer(Modifier.height(12.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                TimeLabel(R.string.sel_start, (a * dur).toLong())
                TimeLabel(R.string.sel_length, ((b - a) * dur).toLong())
                TimeLabel(R.string.sel_end, (b * dur).toLong())
            }
            Spacer(Modifier.height(16.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
                FilledIconButton({
                    if (player.isPlaying) player.pause()
                    else { if (pos < (a * dur).toLong() || pos >= (b * dur).toLong()) player.seekTo((a * dur).toLong()); player.play() }
                }, Modifier.size(64.dp), shape = CircleShape) {
                    Icon(if (playing) Icons.Outlined.Pause else Icons.Outlined.PlayArrow,
                        stringResource(if (playing) R.string.pause else R.string.play_selection), Modifier.size(32.dp))
                }
            }
            Spacer(Modifier.height(16.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(fades, { fades = !fades }, label = { Text(stringResource(R.string.fade_in_out)) })
                FilterChip(louder, { louder = !louder }, label = { Text(stringResource(R.string.make_louder)) })
            }
            Spacer(Modifier.weight(1f))
            if (pauseSaves >= 1000) OutlinedButton({ pauseKeep?.let { saveKeep(it) } }, Modifier.fillMaxWidth().heightIn(min = 52.dp),
                enabled = saving == null) {
                Icon(Icons.Outlined.FastForward, null); Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.shorten_pauses, (pauseSaves / 1000).toInt()))
            }
            Spacer(Modifier.height(8.dp))
            Button({ save(remove = false) }, Modifier.fillMaxWidth().heightIn(min = 52.dp), enabled = saving == null) {
                Icon(Icons.Outlined.Crop, null); Spacer(Modifier.width(8.dp)); Text(stringResource(R.string.keep_selection))
            }
            Spacer(Modifier.height(8.dp))
            OutlinedButton({ save(remove = true) }, Modifier.fillMaxWidth().heightIn(min = 52.dp), enabled = saving == null && (a > 0f || b < 1f)) {
                Icon(Icons.Outlined.ContentCut, null); Spacer(Modifier.width(8.dp)); Text(stringResource(R.string.remove_selection))
            }
            Spacer(Modifier.height(8.dp))
            Text(stringResource(R.string.edit_saves_copy), Modifier.fillMaxWidth(), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        }
    }

    saving?.let { p ->
        AlertDialog(onDismissRequest = {}, confirmButton = {},
            title = { Text(stringResource(R.string.saving)) },
            text = { LinearProgressIndicator(progress = { p }, Modifier.fillMaxWidth()) })
    }
    if (failed) AlertDialog(onDismissRequest = { failed = false },
        text = { Text(stringResource(R.string.edit_failed)) },
        confirmButton = { TextButton({ failed = false }) { Text(stringResource(R.string.ok)) } })
}

@Composable
private fun TimeLabel(label: Int, ms: Long) = Column {
    Text(stringResource(label), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Text("%d:%02d.%d".format(ms / 60_000, ms / 1000 % 60, ms % 1000 / 100), style = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = "tnum"))
}

/** Waveform with a selection between two draggable handles, the play position and flags. */
@Composable
private fun Waveform(
    peaks: FloatArray?, a: Float, b: Float, play: Float, marks: List<Float>,
    onSeek: (Float) -> Unit, onMove: (Int, Float) -> Unit, modifier: Modifier,
) {
    val sel = MaterialTheme.colorScheme.primary
    val dim = MaterialTheme.colorScheme.outlineVariant
    val selBg = MaterialTheme.colorScheme.primary.copy(alpha = 0.10f)
    val head = MaterialTheme.colorScheme.onSurface
    val flag = MaterialTheme.colorScheme.tertiary
    var dragging by remember { mutableIntStateOf(-1) }
    val ca by rememberUpdatedState(a); val cb by rememberUpdatedState(b)
    // The handles sit near the screen edges: keep the system back swipe from stealing the drag.
    Canvas(modifier
        .systemGestureExclusion()
        .pointerInput(Unit) { detectTapGestures { o -> onSeek((o.x / size.width).coerceIn(0f, 1f)) } }
        .pointerInput(Unit) {
            detectDragGestures(
                onDragStart = { o -> val f = o.x / size.width; dragging = if (abs(f - ca) <= abs(f - cb)) 0 else 1 },
                onDragEnd = { dragging = -1 }, onDragCancel = { dragging = -1 },
            ) { change, _ -> change.consume(); onMove(dragging, (change.position.x / size.width).coerceIn(0f, 1f)) }
        }) {
        val w = size.width; val h = size.height
        drawRect(selBg, Offset(a * w, 0f), Size((b - a) * w, h))
        val p = peaks
        if (p == null) drawLine(dim, Offset(0f, h / 2), Offset(w, h / 2), 2f)
        else {
            val bw = w / p.size
            p.forEachIndexed { i, v ->
                val f = (i + 0.5f) / p.size
                val bh = (0.02f + v * 0.98f) * h
                drawRoundRect(if (f in a..b) sel else dim, Offset(i * bw + bw * 0.15f, (h - bh) / 2), Size(bw * 0.7f, bh), CornerRadius(bw * 0.35f))
            }
        }
        marks.forEach { m -> drawLine(flag, Offset(m * w, 0f), Offset(m * w, h * 0.15f), 4f) }
        for (x in listOf(a, b)) {
            drawLine(sel, Offset(x * w, 0f), Offset(x * w, h), 5f)
            drawCircle(sel, 14f, Offset(x * w, h))
            drawCircle(sel, 14f, Offset(x * w, 0f))
        }
        drawLine(head, Offset(play * w, 0f), Offset(play * w, h), 3f)
    }
}

private const val FRAME_MS = 20

/** What the editor needs to know about the sound: waveform [peaks] (0..1), loudness per 20 ms [rms], loudest [peak]. */
private class Sound(val peaks: FloatArray, val rms: FloatArray, val peak: Float)

private fun analyse(file: File, durationMs: Long, bins: Int): Sound {
    val out = FloatArray(bins)
    val frames = FloatArray((durationMs / FRAME_MS + 1).toInt())
    var top = 0f
    var rs: org.navgurukul.awaaz.audio.Resampler? = null; var key = 0
    runCatching {
        // The loudest sample comes from the audio as decoded, not the 16 kHz copy used for the picture: averaging
        // down to 16 kHz shaves peaks, and "Make louder" would then push the real peaks past full scale.
        Audio.decodeRaw(file) { sh, rate, ch, ms ->
            for (x in sh) { val v = abs(x.toInt()) / 32768f; if (v > top) top = v }
            if (rs == null || key != rate * 16 + ch) { rs = org.navgurukul.awaaz.audio.Resampler(rate, ch); key = rate * 16 + ch }
            val pcm = rs!!.process(sh)
            for (i in pcm.indices) {
                val t = ms + i * 1000L / 16000
                val v = abs(pcm[i].toInt()) / 32768f
                val k = ((t * bins) / durationMs).toInt().coerceIn(0, bins - 1)
                if (v > out[k]) out[k] = v
                frames[(t / FRAME_MS).toInt().coerceIn(0, frames.size - 1)] += v * v
            }
            true
        }
    }
    val per = 16000f * FRAME_MS / 1000
    for (i in frames.indices) frames[i] = kotlin.math.sqrt(frames[i] / per)
    val max = out.maxOrNull()?.takeIf { it > 0f }
    if (max != null) for (i in out.indices) out[i] = kotlin.math.sqrt(out[i] / max)
    return Sound(out, frames, top)
}
