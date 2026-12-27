package app.fuckchanger.ui

import androidx.compose.material3.darkColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp
import app.fuckchanger.CUSTOM

val Ink = Color(0xFF140F1C)
val Panel = Color(0xFF221A2E)
val Raised = Color(0xFF2E243C)
val Line = Color(0xFF43364F)
val Paper = Color(0xFFF6EFF9)
val Muted = Color(0xFFB9ABC6)
val Good = Color(0xFF7FE3C4)
val Bad = Color(0xFFFF8A7A)

/** Every group of voices has its own colour; the whole screen follows the chosen voice. */
fun accentOf(group: String?) = when (group) {
    "Cewek" -> Color(0xFFFF7BA5)
    "Cowok" -> Color(0xFF78ACFF)
    "Karakter" -> Color(0xFFFFC15E)
    "Suasana" -> Color(0xFF6FE0C2)
    CUSTOM -> Color(0xFFC79BFF)
    else -> Paper
}

fun colors(accent: Color) = darkColorScheme(
    primary = accent, onPrimary = Ink,
    secondary = Good, onSecondary = Ink,
    background = Ink, onBackground = Paper,
    surface = Ink, onSurface = Paper,
    surfaceContainerLow = Panel, surfaceContainerHigh = Panel,
    surfaceVariant = Raised, onSurfaceVariant = Muted,
    outline = Line, outlineVariant = Line,
    error = Bad,
)

private fun icon(name: String, path: String): ImageVector =
    ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f)
        .addPath(addPathNodes(path), fill = SolidColor(Color.Black))
        .build()

/** 24 dp glyphs, kept here to avoid pulling in the whole icon library. */
object Icons {
    val Mic = icon("mic", "M12,14c1.66,0 3,-1.34 3,-3V5c0,-1.66 -1.34,-3 -3,-3S9,3.34 9,5v6c0,1.66 1.34,3 3,3zM17.3,11c0,3 -2.54,5.1 -5.3,5.1S6.7,14 6.7,11H5c0,3.41 2.72,6.23 6,6.72V21h2v-3.28c3.28,-0.48 6,-3.3 6,-6.72h-1.7z")
    val Headset = icon("headset", "M12,3c-4.97,0 -9,4.03 -9,9v6c0,1.66 1.34,3 3,3h3v-8H5v-1c0,-3.87 3.13,-7 7,-7s7,3.13 7,7v1h-4v8h3c1.66,0 3,-1.34 3,-3v-6c0,-4.97 -4.03,-9 -9,-9z")
    val Cast = icon("cast", "M12,11c-1.1,0 -2,0.9 -2,2s0.9,2 2,2s2,-0.9 2,-2s-0.9,-2 -2,-2zM18,13c0,-3.31 -2.69,-6 -6,-6s-6,2.69 -6,6c0,2.22 1.21,4.15 3,5.19l1,-1.74c-1.19,-0.7 -2,-1.97 -2,-3.45c0,-2.21 1.79,-4 4,-4s4,1.79 4,4c0,1.48 -0.81,2.75 -2,3.45l1,1.74c1.79,-1.04 3,-2.97 3,-5.19zM12,3C6.48,3 2,7.48 2,13c0,3.7 2.01,6.92 4.99,8.65l1,-1.73C5.61,18.53 4,15.96 4,13c0,-4.42 3.58,-8 8,-8s8,3.58 8,8c0,2.96 -1.61,5.53 -4,6.92l1,1.73c2.99,-1.73 5,-4.95 5,-8.65c0,-5.52 -4.48,-10 -10,-10z")
    val Play = icon("play", "M8,5v14l11,-7z")
    val Stop = icon("stop", "M6,6h12v12H6z")
    val Share = icon("share", "M18,16.08c-0.76,0 -1.44,0.3 -1.96,0.77L8.91,12.7c0.05,-0.23 0.09,-0.46 0.09,-0.7s-0.04,-0.47 -0.09,-0.7l7.05,-4.11c0.54,0.5 1.25,0.81 2.04,0.81c1.66,0 3,-1.34 3,-3s-1.34,-3 -3,-3s-3,1.34 -3,3c0,0.24 0.04,0.47 0.09,0.7L8.04,9.81C7.5,9.31 6.79,9 6,9c-1.66,0 -3,1.34 -3,3s1.34,3 3,3c0.79,0 1.5,-0.31 2.04,-0.81l7.12,4.16c-0.05,0.21 -0.08,0.43 -0.08,0.65c0,1.61 1.31,2.92 2.92,2.92s2.92,-1.31 2.92,-2.92s-1.31,-2.92 -2.92,-2.92z")
    val Save = icon("save", "M19,9h-4V3H9v6H5l7,7l7,-7zM5,18v2h14v-2H5z")
    val Import = icon("import", "M9,16h6v-6h4l-7,-7l-7,7h4zM5,18h14v2H5z")
    val Tune = icon("tune", "M3,17v2h6v-2H3zM3,5v2h10V5H3zM13,21v-2h8v-2h-8v-2h-2v6h2zM7,9v2H3v2h4v2h2V9H7zM21,13v-2H11v2h10zM15,9h2V7h4V5h-4V3h-2v6z")
    val Trash = icon("trash", "M6,19c0,1.1 0.9,2 2,2h8c1.1,0 2,-0.9 2,-2V7H6v12zM19,4h-3.5l-1,-1h-5l-1,1H5v2h14V4z")
}
