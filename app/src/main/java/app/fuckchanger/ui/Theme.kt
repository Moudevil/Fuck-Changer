package app.fuckchanger.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.fuckchanger.R

/**
 * Dark blue and grey, always, whatever the phone is set to. The one light tone
 * marks what is chosen and the main button; red only ever means "the mic is
 * open" or "something is wrong".
 */
class Tones(
    val ground: Color,
    /** The controls at the bottom, and sheets. */
    val panel: Color,
    /** Things to tap. */
    val tile: Color,
    val line: Color,
    val text: Color,
    val muted: Color,
    /** The chosen voice, the wave and the main button. */
    val mark: Color,
    val onMark: Color,
    val alert: Color,
    val onAlert: Color,
)

private val DarkBlue = Tones(
    ground = Color(0xFF111927), panel = Color(0xFF1A2436), tile = Color(0xFF243146), line = Color(0xFF5F7390),
    text = Color(0xFFE8EDF4), muted = Color(0xFFA9B6C8),
    mark = Color(0xFFC6D3E6), onMark = Color(0xFF111927),
    alert = Color(0xFFFF8375), onAlert = Color(0xFF111927),
)

val LocalTones = staticCompositionLocalOf { DarkBlue }

/** Bricolage Grotesque, in ordinary sizes: some character without shouting. */
private val Bricolage = FontFamily(
    Font(R.font.bricolage_regular, FontWeight.Normal),
    Font(R.font.bricolage_semibold, FontWeight.SemiBold),
)

private fun type(size: Int, line: Int, weight: FontWeight, spacing: Double = 0.0) = TextStyle(
    fontFamily = Bricolage, fontSize = size.sp, lineHeight = line.sp, fontWeight = weight, letterSpacing = spacing.sp,
)

private val Type = Typography(
    headlineMedium = type(26, 30, FontWeight.SemiBold, -0.4),
    headlineSmall = type(24, 28, FontWeight.SemiBold, -0.3),
    titleLarge = type(22, 28, FontWeight.SemiBold, -0.2),
    titleMedium = type(17, 22, FontWeight.SemiBold),
    bodyLarge = type(16, 23, FontWeight.Normal),
    bodyMedium = type(15, 21, FontWeight.Normal),
    bodySmall = type(14, 18, FontWeight.Normal),
    labelLarge = type(15, 20, FontWeight.SemiBold),
    labelMedium = type(13, 17, FontWeight.SemiBold),
    labelSmall = type(12, 16, FontWeight.SemiBold),
)

@Composable
fun AppTheme(content: @Composable () -> Unit) {
    val t = DarkBlue
    val scheme = darkColorScheme(
        primary = t.mark, onPrimary = t.onMark,
        primaryContainer = t.mark, onPrimaryContainer = t.onMark,
        secondaryContainer = t.line, onSecondaryContainer = t.text,
        background = t.ground, onBackground = t.text,
        surface = t.ground, onSurface = t.text,
        surfaceVariant = t.panel, onSurfaceVariant = t.muted,
        surfaceContainerLowest = t.panel, surfaceContainerLow = t.panel, surfaceContainer = t.panel,
        surfaceContainerHigh = t.panel, surfaceContainerHighest = t.tile,
        inverseSurface = t.text, inverseOnSurface = t.ground, inversePrimary = t.ground,
        outline = t.line, outlineVariant = t.line,
        error = t.alert, onError = t.onAlert,
    )
    MaterialTheme(colorScheme = scheme, typography = Type, content = content)
}

private fun icon(name: String, path: String): ImageVector =
    ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f)
        .addPath(addPathNodes(path), fill = SolidColor(Color.Black))
        .build()

/** Solid glyphs from Material Symbols, kept here to avoid pulling in the whole library. */
object Icons {
    val Mic = icon("mic", "M12,14c1.66,0 3,-1.34 3,-3V5c0,-1.66 -1.34,-3 -3,-3S9,3.34 9,5v6c0,1.66 1.34,3 3,3zM17.3,11c0,3 -2.54,5.1 -5.3,5.1S6.7,14 6.7,11H5c0,3.41 2.72,6.23 6,6.72V21h2v-3.28c3.28,-0.48 6,-3.3 6,-6.72h-1.7z")
    val Headset = icon("headset", "M12,3c-4.97,0 -9,4.03 -9,9v6c0,1.66 1.34,3 3,3h3v-8H5v-1c0,-3.87 3.13,-7 7,-7s7,3.13 7,7v1h-4v8h3c1.66,0 3,-1.34 3,-3v-6c0,-4.97 -4.03,-9 -9,-9z")
    val Cast = icon("cast", "M12,11c-1.1,0 -2,0.9 -2,2s0.9,2 2,2s2,-0.9 2,-2s-0.9,-2 -2,-2zM18,13c0,-3.31 -2.69,-6 -6,-6s-6,2.69 -6,6c0,2.22 1.21,4.15 3,5.19l1,-1.74c-1.19,-0.7 -2,-1.97 -2,-3.45c0,-2.21 1.79,-4 4,-4s4,1.79 4,4c0,1.48 -0.81,2.75 -2,3.45l1,1.74c1.79,-1.04 3,-2.97 3,-5.19zM12,3C6.48,3 2,7.48 2,13c0,3.7 2.01,6.92 4.99,8.65l1,-1.73C5.61,18.53 4,15.96 4,13c0,-4.42 3.58,-8 8,-8s8,3.58 8,8c0,2.96 -1.61,5.53 -4,6.92l1,1.73c2.99,-1.73 5,-4.95 5,-8.65c0,-5.52 -4.48,-10 -10,-10z")
    val Add = icon("add", "M10.5,4h3v6.5H20v3h-6.5V20h-3v-6.5H4v-3h6.5z")
    val Play = icon("play", "M8,5v14l11,-7z")
    val Stop = icon("stop", "M6,6h12v12H6z")
    val Share = icon("share", "M18,16.08c-0.76,0 -1.44,0.3 -1.96,0.77L8.91,12.7c0.05,-0.23 0.09,-0.46 0.09,-0.7s-0.04,-0.47 -0.09,-0.7l7.05,-4.11c0.54,0.5 1.25,0.81 2.04,0.81c1.66,0 3,-1.34 3,-3s-1.34,-3 -3,-3s-3,1.34 -3,3c0,0.24 0.04,0.47 0.09,0.7L8.04,9.81C7.5,9.31 6.79,9 6,9c-1.66,0 -3,1.34 -3,3s1.34,3 3,3c0.79,0 1.5,-0.31 2.04,-0.81l7.12,4.16c-0.05,0.21 -0.08,0.43 -0.08,0.65c0,1.61 1.31,2.92 2.92,2.92s2.92,-1.31 2.92,-2.92s-1.31,-2.92 -2.92,-2.92z")
    val Save = icon("save", "M19,9h-4V3H9v6H5l7,7l7,-7zM5,18v2h14v-2H5z")
    val Import = icon("import", "M9,16h6v-6h4l-7,-7l-7,7h4zM5,18h14v2H5z")
    val Tune = icon("tune", "M3,17v2h6v-2H3zM3,5v2h10V5H3zM13,21v-2h8v-2h-8v-2h-2v6h2zM7,9v2H3v2h4v2h2V9H7zM21,13v-2H11v2h10zM15,9h2V7h4V5h-4V3h-2v6z")
    val Trash = icon("trash", "M6,19c0,1.1 0.9,2 2,2h8c1.1,0 2,-0.9 2,-2V7H6v12zM19,4h-3.5l-1,-1h-5l-1,1H5v2h14V4z")
}
