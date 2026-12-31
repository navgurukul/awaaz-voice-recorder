package org.navgurukul.awaaz.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.pow
import kotlin.math.sin

/**
 * Goes 0..1 again and again, each round taking [ms]. Only something live (a recording, voice typing) moves for as long
 * as it is on screen: [turns] null. Everything else moves for a few turns when it appears and then rests, so a screen
 * left open doesn't use the battery. Stands still when [on] is false (screen tests, or a pause).
 */
@Composable
fun loop(on: Boolean, ms: Int, turns: Int? = null): Float {
    if (!on) return 0.3f
    if (turns == null) {
        val v by rememberInfiniteTransition(label = "loop").animateFloat(0f, 1f, infiniteRepeatable(tween(ms, easing = LinearEasing), RepeatMode.Restart), label = "t")
        return v
    }
    val a = remember { Animatable(0f) }
    LaunchedEffect(Unit) { a.animateTo(turns.toFloat(), tween(ms * turns, easing = LinearOutSlowInEasing)) }
    return a.value % 1f
}

/** Near-black with three soft coloured lights in it. The base of every big moment in the app. */
fun Modifier.aurora(strength: Float = 1f): Modifier = drawBehind {
    drawRect(Studio.Night)
    val w = size.width; val h = size.height; val r = maxOf(w, h * 0.7f)
    fun light(c: Color, a: Float, x: Float, y: Float, k: Float) = drawRect(
        Brush.radialGradient(listOf(c.copy(alpha = a * strength), Color.Transparent), Offset(w * x, h * y), r * k))
    light(Studio.Violet, 0.55f, 0.85f, 0.0f, 0.85f)
    light(Studio.Cyan, 0.26f, 0.0f, 0.25f, 0.70f)
    light(Studio.Pink, 0.24f, 0.65f, 1.0f, 0.65f)
}

@Composable
fun Aurora(modifier: Modifier = Modifier, strength: Float = 1f, content: @Composable BoxScope.() -> Unit) =
    Box(modifier.aurora(strength), content = content)

/** A card of dark glass with a bright upper edge: it stands up from the background, so it reads as something to press. */
fun Modifier.glass(shape: Shape): Modifier = clip(shape)
    .background(Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.105f), Color.White.copy(alpha = 0.045f))))
    .border(1.dp, Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.24f), Color.White.copy(alpha = 0.04f))), shape)

/**
 * Flowing ribbons of light, like sound on a studio display. [level] (0..1) is the loudness: near still in silence,
 * wide when somebody speaks. Colours add up where ribbons cross.
 */
@Composable
fun SoundRibbons(level: Float, modifier: Modifier = Modifier, animate: Boolean = true, turns: Int? = null) {
    val t = loop(animate, 6000, turns)
    val lv by animateFloatAsState(level.coerceIn(0f, 1f), tween(140), label = "level")
    val path = remember { Path() }
    Canvas(modifier) {
        val w = size.width; val h = size.height; val mid = h / 2
        val steps = 72
        RIBBONS.forEachIndexed { k, rb ->
            val amp = mid * 0.88f * (0.10f + 0.90f * lv) * rb.size
            path.rewind()
            for (i in 0..steps) {
                val u = i / steps.toFloat()
                // Pinched at both ends, so the light seems to come out of the middle.
                val env = sin(PI * u).pow(1.6)
                val y = mid + (amp * env * (0.72 * sin(2 * PI * (rb.waves * u + rb.turns * t + rb.shift)) +
                    0.28 * sin(2 * PI * (rb.waves * 2.1 * u - rb.turns * t + k * 0.31)))).toFloat()
                if (i == 0) path.moveTo(0f, y) else path.lineTo(u * w, y)
            }
            val brush = Brush.horizontalGradient(0f to Color.Transparent, 0.22f to rb.from, 0.78f to rb.to, 1f to Color.Transparent)
            // A wide faint stroke under a thin bright one: a glow that is cheap enough for small phones.
            drawPath(path, brush, 0.10f, Stroke(18.dp.toPx(), cap = StrokeCap.Round), blendMode = BlendMode.Plus)
            drawPath(path, brush, 0.22f, Stroke(7.dp.toPx(), cap = StrokeCap.Round), blendMode = BlendMode.Plus)
            drawPath(path, brush, 0.95f, Stroke(2.dp.toPx(), cap = StrokeCap.Round), blendMode = BlendMode.Plus)
        }
    }
}

/** [turns] must be whole, so the end of the loop meets its start. */
private class Ribbon(val from: Color, val to: Color, val size: Float, val waves: Double, val turns: Int, val shift: Double)
private val RIBBONS = listOf(
    Ribbon(Studio.Cyan, Studio.Violet, 1.0f, 1.5, 1, 0.0),
    Ribbon(Studio.Violet, Studio.Pink, 0.8f, 2.0, -1, 0.35),
    Ribbon(Studio.Pink, Studio.Cyan, 0.55f, 2.6, 2, 0.6),
)

/** A turning ring in the studio colours, drawn just inside the edge. */
@Composable
fun SpectrumRing(modifier: Modifier = Modifier, animate: Boolean = true) {
    val t = loop(animate, 7000, 1)
    Canvas(modifier) {
        val s = 3.dp.toPx()
        rotateBy(t * 360f) {
            drawCircle(Studio.ring, radius = size.minDimension / 2 - s * 2, alpha = 0.25f, style = Stroke(s * 3))
            drawCircle(Studio.ring, radius = size.minDimension / 2 - s * 2, style = Stroke(s))
        }
    }
}

private inline fun androidx.compose.ui.graphics.drawscope.DrawScope.rotateBy(deg: Float, block: androidx.compose.ui.graphics.drawscope.DrawScope.() -> Unit) {
    drawContext.canvas.save()
    drawContext.transform.rotate(deg, center)
    block()
    drawContext.canvas.restore()
}
