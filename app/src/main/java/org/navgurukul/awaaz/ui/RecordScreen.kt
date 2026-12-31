package org.navgurukul.awaaz.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Flag
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.navgurukul.awaaz.R
import org.navgurukul.awaaz.Settings
import org.navgurukul.awaaz.record.RecState
import org.navgurukul.awaaz.record.RecorderService

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RecordScreen(st: RecState, onBack: () -> Unit, animate: Boolean = true) {
    val ctx = LocalContext.current
    // Leaving this screen never stops the recording: it keeps going in the background.
    BackHandler(onBack = onBack)
    LaunchedEffect(st.phase, st.error) {
        if (st.phase == RecState.Phase.IDLE && st.error != null) onBack()
    }
    val paused = st.phase == RecState.Phase.PAUSED
    val live = st.phase == RecState.Phase.RECORDING
    Aurora(Modifier.fillMaxSize()) {
        Scaffold(containerColor = Color.Transparent, contentColor = Color.White, topBar = {
            TopAppBar(
                title = {},
                navigationIcon = { IconButton(onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, stringResource(R.string.back)) } },
                actions = { QualityPill() },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent, navigationIconContentColor = Color.White),
            )
        }) { pad ->
            Column(
                Modifier.padding(pad).fillMaxSize().padding(horizontal = 24.dp, vertical = 16.dp),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    StatusBadge(live, paused, animate)
                    Spacer(Modifier.height(20.dp))
                    Text(
                        RecorderService.formatElapsed(st.elapsedMs),
                        style = MaterialTheme.typography.displayLarge.copy(fontSize = 76.sp, fontWeight = FontWeight.Light,
                            fontFeatureSettings = "tnum"),
                        color = Color.White,
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(stringResource(R.string.keeps_recording), style = MaterialTheme.typography.bodyMedium,
                        color = Color.White.copy(alpha = 0.75f), textAlign = TextAlign.Center)
                    if (st.silenced) Warning(stringResource(R.string.warn_silenced))
                    if (st.lowStorage) Warning(stringResource(R.string.warn_storage))
                }

                Column(Modifier.fillMaxWidth()) {
                    SoundRibbons(if (live) st.levels.lastOrNull() ?: 0f else 0f, Modifier.fillMaxWidth().height(170.dp), animate && live)
                    Levels(st.levels, live, Modifier.fillMaxWidth().height(64.dp))
                    if (st.marks.isNotEmpty()) Text(
                        stringResource(R.string.flags_n, st.marks.size) + " · " + st.marks.takeLast(3).joinToString("  ") { RecorderService.formatElapsed(it) },
                        Modifier.fillMaxWidth().padding(top = 12.dp), textAlign = TextAlign.Center,
                        style = MaterialTheme.typography.labelLarge, color = Studio.Glow,
                    )
                }

                when (st.phase) {
                    RecState.Phase.SAVING, RecState.Phase.IDLE -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        CircularProgressIndicator(color = Color.White); Spacer(Modifier.height(8.dp))
                        Text(stringResource(if (st.phase == RecState.Phase.SAVING) R.string.saving else R.string.starting), color = Color.White)
                    }
                    else -> Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.Top) {
                        RoundAction(Icons.Outlined.Flag, stringResource(R.string.flag), stringResource(R.string.flag_desc)) {
                            RecorderService.send(ctx, RecorderService.ACTION_MARK)
                        }
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            StopButton(level = if (live) st.levels.lastOrNull() ?: 0f else 0f) {
                                RecorderService.send(ctx, RecorderService.ACTION_STOP)
                            }
                            Text(stringResource(R.string.stop_save), style = MaterialTheme.typography.labelLarge, color = Color.White)
                        }
                        RoundAction(
                            if (paused) Icons.Outlined.PlayArrow else Icons.Outlined.Pause,
                            stringResource(if (paused) R.string.resume else R.string.pause), null,
                        ) { RecorderService.send(ctx, if (paused) RecorderService.ACTION_RESUME else RecorderService.ACTION_PAUSE) }
                    }
                }
            }
        }
    }
}

/** The stop button, with a red glow that grows with the voice, so you can see it is hearing you. */
@Composable
private fun StopButton(level: Float, onClick: () -> Unit) {
    val glow by androidx.compose.animation.core.animateFloatAsState(level.coerceIn(0f, 1f), tween(120), label = "glow")
    Box(Modifier.size(132.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.matchParentSize()) {
            val r = size.minDimension / 2
            drawCircle(RecordRed.copy(alpha = 0.16f + 0.20f * glow), radius = r * (0.62f + 0.38f * glow))
            drawCircle(RecordRed.copy(alpha = 0.22f + 0.25f * glow), radius = r * (0.58f + 0.2f * glow))
        }
        LargeFloatingActionButton(
            onClick = onClick, shape = CircleShape, containerColor = RecordRed, contentColor = Color.White,
        ) { Icon(Icons.Rounded.Stop, stringResource(R.string.stop_save), Modifier.size(44.dp)) }
    }
}

/** "● REC" that pulses while recording; "Paused" otherwise. */
@Composable
private fun StatusBadge(live: Boolean, paused: Boolean, animate: Boolean = true) {
    val pulse by rememberInfiniteTransition(label = "rec").animateFloat(
        1f, 0.25f, infiniteRepeatable(tween(700), RepeatMode.Reverse), label = "dot",
    )
    Surface(shape = CircleShape, color = if (live) RecordRed.copy(alpha = 0.22f) else Color.White.copy(alpha = 0.12f)) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(10.dp).alpha(if (live && animate) pulse else 1f).background(if (live) RecordRed else Color.White.copy(alpha = 0.6f), CircleShape))
            Spacer(Modifier.width(8.dp))
            Text(
                stringResource(if (paused) R.string.notif_paused else R.string.notif_recording),
                style = MaterialTheme.typography.labelLarge, color = Color.White,
            )
        }
    }
}

/** Which quality this recording uses, so pros can see it at a glance. */
@Composable
private fun QualityPill() {
    val ctx = LocalContext.current
    val q = remember { Settings.quality(ctx) }
    val label = listOf("AAC 64k", "AAC 128k · 48 kHz", "AAC 256k · 48 kHz")[q.coerceIn(0, 2)] +
        if (remember { Settings.naturalMic(ctx) }) " · RAW" else ""
    Text(label, Modifier.padding(end = 20.dp), style = MaterialTheme.typography.labelMedium, color = Color.White.copy(alpha = 0.7f))
}

@Composable
private fun RoundAction(icon: ImageVector, label: String, desc: String?, onClick: () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(top = 30.dp)) {
        FilledTonalIconButton(onClick, Modifier.size(72.dp).border(1.dp, Color.White.copy(alpha = 0.28f), CircleShape), shape = CircleShape,
            colors = IconButtonDefaults.filledTonalIconButtonColors(containerColor = Color.White.copy(alpha = 0.14f), contentColor = Color.White),
        ) { Icon(icon, desc ?: label, Modifier.size(30.dp)) }
        Spacer(Modifier.height(8.dp))
        Text(label, style = MaterialTheme.typography.labelLarge, color = Color.White)
    }
}

@Composable
private fun Warning(text: String) {
    Spacer(Modifier.height(12.dp))
    Surface(color = MaterialTheme.colorScheme.tertiaryContainer, shape = MaterialTheme.shapes.medium) {
        Text(text, Modifier.padding(12.dp), color = MaterialTheme.colorScheme.onTertiaryContainer, style = MaterialTheme.typography.bodyMedium)
    }
}

/** Live sound level as bars mirrored around the middle line, newest on the right. */
@Composable
private fun Levels(levels: List<Float>, live: Boolean, modifier: Modifier) {
    val idle = Color.White.copy(alpha = 0.25f)
    Canvas(modifier) {
        val n = 64
        val bar = size.width / n
        val color = if (live) Studio.sound else SolidColor(Color.White.copy(alpha = 0.5f))
        val shown = levels.takeLast(n)
        // Faint dots where there is no sound yet, so the strip never looks empty.
        for (i in 0 until n - shown.size) drawCircle(idle, bar * 0.15f, Offset(i * bar + bar / 2, size.height / 2))
        shown.forEachIndexed { i, v ->
            val h = (0.03f + v * 0.97f) * size.height
            val x = size.width - (shown.size - i) * bar
            val fade = 0.35f + 0.65f * (i + 1f) / shown.size
            drawRoundRect(color, Offset(x + bar * 0.2f, (size.height - h) / 2), Size(bar * 0.6f, h), CornerRadius(bar * 0.3f), alpha = fade)
        }
    }
}
