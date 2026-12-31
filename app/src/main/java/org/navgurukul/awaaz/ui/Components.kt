package org.navgurukul.awaaz.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.navgurukul.awaaz.R

/**
 * The record button: red, with a soft halo that breathes a few times when it appears, so it reads as "tap me". While recording it shows a stop
 * square instead of the microphone. Set [animate] false in screen tests, so pictures are the same every run.
 */
@Composable
fun RecordButton(recording: Boolean, onClick: () -> Unit, size: Dp = 72.dp, animate: Boolean = true) {
    val label = stringResource(if (recording) R.string.recording_now else R.string.record)
    val b = loop(animate, 1600, 4)
    Box(Modifier.size(size * 1.5f), contentAlignment = Alignment.Center) {
        Canvas(Modifier.matchParentSize()) {
            val r0 = this.size.minDimension / 3f
            // Two rings spreading out and fading, half a beat apart.
            for (k in 0..1) {
                val p = (b + k * 0.5f) % 1f
                drawCircle(RecordRed.copy(alpha = 0.26f * (1 - p)), radius = r0 * (1f + 0.5f * p))
            }
        }
        SpectrumRing(Modifier.size(size * 1.22f), animate)
        Box(
            Modifier.size(size).clip(CircleShape)
                .background(Brush.verticalGradient(listOf(Color(0xFFFF7A6B), RecordRed, Color(0xFFC9133A))))
                .clickable(onClick = onClick).semantics { contentDescription = label },
            contentAlignment = Alignment.Center,
        ) {
            if (recording) Box(Modifier.size(size / 3).clip(MaterialTheme.shapes.extraSmall).background(Color.White))
            else Icon(Icons.Outlined.Mic, null, tint = Color.White, modifier = Modifier.size(size * 0.46f))
        }
    }
}

/** A big round picture for welcome and empty screens: an icon on the studio gradient, with rings around it. */
@Composable
fun StudioArt(icon: ImageVector, modifier: Modifier = Modifier, size: Dp = 168.dp) {
    val ring = MaterialTheme.colorScheme.primary
    Box(modifier.size(size), contentAlignment = Alignment.Center) {
        Canvas(Modifier.matchParentSize()) {
            val c = center
            listOf(0.5f to 0.10f, 0.42f to 0.18f).forEach { (f, a) ->
                drawCircle(ring.copy(alpha = a), radius = this.size.minDimension * f, center = c, style = Stroke(width = 2.dp.toPx()))
            }
            // Little level bars either side, like a voice.
            val bar = this.size.minDimension * 0.022f
            listOf(-0.44f to 0.10f, -0.38f to 0.18f, 0.38f to 0.18f, 0.44f to 0.10f).forEach { (x, h) ->
                val hh = this.size.minDimension * h
                drawRoundRect(ring.copy(alpha = 0.55f), Offset(c.x + this.size.minDimension * x - bar / 2, c.y - hh / 2),
                    Size(bar, hh), CornerRadius(bar / 2))
            }
        }
        Box(Modifier.size(size * 0.55f).clip(CircleShape).background(Studio.action), contentAlignment = Alignment.Center) {
            Icon(icon, null, tint = Color.White, modifier = Modifier.size(size * 0.24f))
        }
    }
}

/**
 * Seek bar drawn as the recording's own waveform: played part lit in the studio colours, the rest faint. Tap or drag to
 * move. [peaks] are 0..1 per bar; [progress] 0..1.
 */
@Composable
fun WaveSeekBar(peaks: FloatArray, progress: Float, onSeek: (Float) -> Unit, modifier: Modifier = Modifier) {
    val rest = Color.White.copy(alpha = 0.20f)
    val p by animateFloatAsState(progress.coerceIn(0f, 1f), tween(180), label = "p")
    Canvas(
        modifier
            .pointerInput(Unit) { detectTapGestures { o -> onSeek((o.x / size.width).coerceIn(0f, 1f)) } }
            .pointerInput(Unit) {
                detectHorizontalDragGestures { change, _ -> change.consume(); onSeek((change.position.x / size.width).coerceIn(0f, 1f)) }
            },
    ) {
        if (peaks.isEmpty()) return@Canvas
        val bw = size.width / peaks.size
        val played = Studio.sound
        peaks.forEachIndexed { i, v ->
            val h = (0.08f + v * 0.92f) * size.height
            val x = i * bw
            val at = Offset(x + bw * 0.18f, (size.height - h) / 2); val sz = Size(bw * 0.64f, h); val round = CornerRadius(bw * 0.32f)
            if ((i + 0.5f) / peaks.size <= p) {
                drawRoundRect(played, Offset(at.x - bw * 0.5f, at.y - 3.dp.toPx()), Size(sz.width + bw, h + 6.dp.toPx()), CornerRadius(bw), alpha = 0.16f)
                drawRoundRect(played, at, sz, round)
            } else drawRoundRect(rest, at, sz, round)
        }
        val head = Offset(p * size.width, size.height / 2)
        drawLine(Color.White, head.copy(y = 0f), head.copy(y = size.height), 2.dp.toPx())
        drawCircle(Color.White.copy(alpha = 0.18f), 11.dp.toPx(), head)
        drawCircle(Color.White, 5.dp.toPx(), head)
    }
}
