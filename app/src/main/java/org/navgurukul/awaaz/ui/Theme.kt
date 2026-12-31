package org.navgurukul.awaaz.ui

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Record red: used only for the record and stop buttons and the "recording" sign, so it always means "recording". */
val RecordRed = Color(0xFFFF3B4E)

/**
 * The Awaaz "studio" colours: near-black with light in cyan, violet and pink, like the display of a sound desk. The app
 * is dark on every phone; white text on [Night] is above 15:1, and above 4.5:1 on the lights as [aurora] draws them.
 */
object Studio {
    val Night = Color(0xFF07060F)
    val Violet = Color(0xFF7A4DFF)
    val Cyan = Color(0xFF22D3F5)
    val Pink = Color(0xFFFF4FA3)
    val Glow = Color(0xFFB9A8FF)
    /** Main buttons and icon tiles. White on it stays readable. */
    val action: Brush get() = Brush.linearGradient(listOf(Color(0xFF4F46E5), Color(0xFF8B3DF0)))
    /** Sound already played, and level bars. */
    val sound: Brush get() = Brush.horizontalGradient(listOf(Cyan, Violet, Pink))
    val ring: Brush get() = Brush.sweepGradient(listOf(Cyan, Violet, Pink, Violet, Cyan))
}

private val Dark = darkColorScheme(
    primary = Color(0xFFBDB2FF), onPrimary = Color(0xFF1D1069),
    primaryContainer = Color(0xFF35278F), onPrimaryContainer = Color(0xFFE8E3FF),
    secondary = Color(0xFFC7C4E3), onSecondary = Color(0xFF2F2E48),
    secondaryContainer = Color(0xFF342F5C), onSecondaryContainer = Color(0xFFE8E3FF),
    tertiary = Color(0xFFFFB878), onTertiary = Color(0xFF4A2800), tertiaryContainer = Color(0xFF5C3208), onTertiaryContainer = Color(0xFFFFDCC0),
    background = Studio.Night, onBackground = Color(0xFFF1EFFA),
    surface = Studio.Night, onSurface = Color(0xFFF1EFFA), onSurfaceVariant = Color(0xFFBBB7CE),
    surfaceContainerLowest = Color(0xFF040309), surfaceContainerLow = Color(0xFF100E1C),
    surfaceContainer = Color(0xFF151324), surfaceContainerHigh = Color(0xFF1C192E), surfaceContainerHighest = Color(0xFF262239),
    surfaceVariant = Color(0xFF262239), outline = Color(0xFF8A86A0), outlineVariant = Color(0xFF3A3650),
    errorContainer = Color(0xFF5A1420), onErrorContainer = Color(0xFFFFDADD),
)

private val Base = Typography()
private val Type = Base.copy(
    displayLarge = Base.displayLarge.copy(fontWeight = FontWeight.Light, letterSpacing = (-1).sp),
    headlineLarge = Base.headlineLarge.copy(fontWeight = FontWeight.Bold, letterSpacing = (-0.5).sp),
    headlineMedium = Base.headlineMedium.copy(fontWeight = FontWeight.Bold, letterSpacing = (-0.5).sp),
    headlineSmall = Base.headlineSmall.copy(fontWeight = FontWeight.SemiBold, letterSpacing = (-0.25).sp),
    titleLarge = Base.titleLarge.copy(fontWeight = FontWeight.SemiBold),
    titleMedium = Base.titleMedium.copy(fontWeight = FontWeight.SemiBold),
    labelLarge = Base.labelLarge.copy(fontWeight = FontWeight.SemiBold),
)

/** One look on every phone: the Awaaz studio colours, always dark, whatever the wallpaper or the phone's theme. */
@Composable
fun AwaazTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = Dark,
        typography = Type,
        shapes = Shapes(
            extraSmall = RoundedCornerShape(8.dp), small = RoundedCornerShape(12.dp), medium = RoundedCornerShape(18.dp),
            large = RoundedCornerShape(28.dp), extraLarge = RoundedCornerShape(36.dp),
        ),
        content = content,
    )
}
