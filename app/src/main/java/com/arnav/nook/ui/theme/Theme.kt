package com.arnav.nook.ui.theme

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.sin

// Warm, low-glare palette: amber light in a dark room.
private val Dark = darkColorScheme(
    primary = Color(0xFFE0A458),
    onPrimary = Color(0xFF2A1A05),
    primaryContainer = Color(0xFF4A3418),
    onPrimaryContainer = Color(0xFFFFDDB3),
    secondary = Color(0xFFC9B79C),
    onSecondary = Color(0xFF2E2416),
    secondaryContainer = Color(0xFF2B2620),
    onSecondaryContainer = Color(0xFFEDE1CF),
    background = Color(0xFF000000),
    onBackground = Color(0xFFEDE1CF),
    surface = Color(0xFF000000),
    onSurface = Color(0xFFEDE1CF),
    surfaceVariant = Color(0xFF2B2620),
    onSurfaceVariant = Color(0xFFB8AC9A),
    surfaceContainer = Color(0xFF1E1A16),
    surfaceContainerHigh = Color(0xFF26211C),
    outline = Color(0xFF5E554A),
    error = Color(0xFFFFB4AB),
    onError = Color(0xFF690005),
)

private val Light = lightColorScheme(
    primary = Color(0xFF8A5310),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFFFDDB3),
    onPrimaryContainer = Color(0xFF2C1700),
    secondary = Color(0xFF6E5B40),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFF1E6D6),
    onSecondaryContainer = Color(0xFF261A06),
    background = Color(0xFFFBF7F1),
    onBackground = Color(0xFF1F1B16),
    surface = Color(0xFFFBF7F1),
    onSurface = Color(0xFF1F1B16),
    surfaceVariant = Color(0xFFF1E6D6),
    onSurfaceVariant = Color(0xFF51453A),
    surfaceContainer = Color(0xFFF4EEE6),
    surfaceContainerHigh = Color(0xFFEDE6DC),
    outline = Color(0xFF847568),
    error = Color(0xFFBA1A1A),
    onError = Color(0xFFFFFFFF),
)

/** The four accent roles, one set for the dark theme and one for the light theme. */
internal class AccentTones(val primary: Long, val onPrimary: Long, val container: Long, val onContainer: Long)

/**
 * Accent colour presets. The warm neutrals (backgrounds, surfaces, text) stay the same; only the
 * accent changes. Every pair here meets WCAG AA contrast for text in both themes.
 * The place in this list is what gets saved and sent to the other phone, so only add at the end.
 */
class Accent internal constructor(val name: String, internal val dark: AccentTones, internal val light: AccentTones)

val Accents: List<Accent> = listOf(
    Accent("Amber", AccentTones(0xFFE0A458, 0xFF2A1A05, 0xFF4A3418, 0xFFFFDDB3), AccentTones(0xFF8A5310, 0xFFFFFFFF, 0xFFFFDDB3, 0xFF2C1700)),
    Accent("Rose", AccentTones(0xFFF2A7C3, 0xFF4A1530, 0xFF63263F, 0xFFFFD9E6), AccentTones(0xFF9C3D63, 0xFFFFFFFF, 0xFFFFD9E3, 0xFF3E0021)),
    Accent("Coral", AccentTones(0xFFFFB59E, 0xFF5C1A05, 0xFF7A2E16, 0xFFFFDBD0), AccentTones(0xFFA13D1F, 0xFFFFFFFF, 0xFFFFDBD0, 0xFF3A0B00)),
    Accent("Teal", AccentTones(0xFF7FD4C8, 0xFF00332E, 0xFF1E4D47, 0xFFB9F0E6), AccentTones(0xFF006A61, 0xFFFFFFFF, 0xFFB5EDE3, 0xFF00201D)),
    Accent("Ocean", AccentTones(0xFFA8C8FF, 0xFF06305F, 0xFF21477A, 0xFFD5E3FF), AccentTones(0xFF2F5F95, 0xFFFFFFFF, 0xFFD5E3FF, 0xFF001C3A)),
    Accent("Violet", AccentTones(0xFFCDBDFF, 0xFF34245F, 0xFF4B3A78, 0xFFE8DDFF), AccentTones(0xFF63559A, 0xFFFFFFFF, 0xFFE8DDFF, 0xFF1F1050)),
    Accent("Sage", AccentTones(0xFFA8D38C, 0xFF173806, 0xFF2D4F1D, 0xFFC4F0A6), AccentTones(0xFF3E6A2B, 0xFFFFFFFF, 0xFFBFEFA4, 0xFF0B2000)),
    Accent("Graphite", AccentTones(0xFFC8C6C0, 0xFF30302C, 0xFF474641, 0xFFE5E2DB), AccentTones(0xFF5D5E59, 0xFFFFFFFF, 0xFFE3E2DC, 0xFF1B1C18)),
    Accent("Crimson", AccentTones(0xFFFF7D81, 0xFF460911, 0xFF6E282B, 0xFFFEDBDA), AccentTones(0xFFBA022F, 0xFFFFFFFF, 0xFFFFD6D5, 0xFF37040A)),
    Accent("Tangerine", AccentTones(0xFFFF9A5F, 0xFF3D1800, 0xFF6B2F01, 0xFFFEDDCB), AccentTones(0xFFA44C03, 0xFFFFFFFF, 0xFFFED8C4, 0xFF2F1100)),
    Accent("Gold", AccentTones(0xFFFACB39, 0xFF2E2201, 0xFF524003, 0xFFF1E4BF), AccentTones(0xFF7D6201, 0xFFFFFFFF, 0xFFF1E0B4, 0xFF221901)),
    Accent("Olive", AccentTones(0xFFBFC566, 0xFF252600, 0xFF444600, 0xFFE5E9C3), AccentTones(0xFF575A04, 0xFFFFFFFF, 0xFFE2E6B8, 0xFF1B1D00)),
    Accent("Lime", AccentTones(0xFFB3EE55, 0xFF1A2A00, 0xFF334B02, 0xFFDBECC8), AccentTones(0xFF4D7002, 0xFFFFFFFF, 0xFFD6EABF, 0xFF131F00)),
    Accent("Emerald", AccentTones(0xFF4ADD8C, 0xFF002D16, 0xFF00502B, 0xFFCBEFD6), AccentTones(0xFF037441, 0xFFFFFFFF, 0xFFC3EED0, 0xFF00220F)),
    Accent("Pine", AccentTones(0xFF99F4D1, 0xFF012C1F, 0xFF024F3A, 0xFFC5F0DE), AccentTones(0xFF02553F, 0xFFFFFFFF, 0xFFBBEFDA, 0xFF002117)),
    Accent("Lagoon", AccentTones(0xFF59DFF8, 0xFF022930, 0xFF014B57, 0xFFBFEEF8), AccentTones(0xFF057080, 0xFFFFFFFF, 0xFFB4EDF9, 0xFF001F25)),
    Accent("Sky", AccentTones(0xFF72C8FE, 0xFF00273D, 0xFF004869, 0xFFCCE9FE), AccentTones(0xFF006C9D, 0xFFFFFFFF, 0xFFC5E7FE, 0xFF001D2E)),
    Accent("Cobalt", AccentTones(0xFF72A3FE, 0xFF09214F, 0xFF234077, 0xFFD7E5FF), AccentTones(0xFF024DD6, 0xFFFFFFFF, 0xFFD2E2FE, 0xFF05173F)),
    Accent("Indigo", AccentTones(0xFF8D90FF, 0xFF1D1B4E, 0xFF393A76, 0xFFDFE2FE), AccentTones(0xFF3C2AA9, 0xFFFFFFFF, 0xFFDBDFFF, 0xFF15133E)),
    Accent("Grape", AccentTones(0xFFC598FF, 0xFF2D1547, 0xFF4D336D, 0xFFEADEFF), AccentTones(0xFF7F2EC7, 0xFFFFFFFF, 0xFFE8DAFF, 0xFF230D38)),
    Accent("Orchid", AccentTones(0xFFF793F5, 0xFF3A0F39, 0xFF5E2C5D, 0xFFF8D9F6), AccentTones(0xFFAA2EAA, 0xFFFFFFFF, 0xFFF8D4F6, 0xFF2D082D)),
    Accent("Plum", AccentTones(0xFFD688B4, 0xFF400B2E, 0xFF66294E, 0xFFFED8EC), AccentTones(0xFF661B4B, 0xFFFFFFFF, 0xFFFFD3EA, 0xFF320523)),
    Accent("Cocoa", AccentTones(0xFFC59A84, 0xFF3B1906, 0xFF5C3825, 0xFFFEDDCC), AccentTones(0xFF5A3928, 0xFFFFFFFF, 0xFFFFD8C5, 0xFF2E1102)),
    Accent("Slate", AccentTones(0xFF9EB4CA, 0xFF142537, 0xFF324457, 0xFFD1E7FF), AccentTones(0xFF3A4F65, 0xFFFFFFFF, 0xFFCBE4FF, 0xFF081C2F)),
)

private fun accentOf(index: Int): Accent = Accents.getOrElse(index) { Accents[0] }

/** The accent's main colour as an ARGB int, for drawing outside Compose (e.g. notification avatars). */
fun accentArgb(index: Int, dark: Boolean): Int {
    val a = accentOf(index)
    return Color(if (dark) a.dark.primary else a.light.primary).toArgb()
}

/** Swatch colour for the accent picker. */
fun accentSwatch(index: Int, dark: Boolean): Color {
    val a = accentOf(index)
    return Color(if (dark) a.dark.primary else a.light.primary)
}

private fun ColorScheme.withAccent(t: AccentTones): ColorScheme = copy(
    primary = Color(t.primary),
    onPrimary = Color(t.onPrimary),
    primaryContainer = Color(t.container),
    onPrimaryContainer = Color(t.onContainer),
)

/**
 * Chat bubble colours: my messages in the accent's deep (light-theme) tone, theirs on plain grey.
 * The deep tone is used in both themes, so white text stays readable on it.
 * [mine] holds two equal stops so callers can keep drawing it as a brush.
 */
class BubbleColors(val mine: List<Color>, val onMine: Color, val theirs: Color, val onTheirs: Color)

val LocalBubbleColors = staticCompositionLocalOf {
    BubbleColors(listOf(Color(0xFF8A5310), Color(0xFF8A5310)), Color.White, Color(0xFFEFEFEF), Color(0xFF1F1B16))
}

private fun bubbleColors(a: Accent, dark: Boolean): BubbleColors {
    val tone = Color(a.light.primary)
    return BubbleColors(
        mine = listOf(tone, tone),
        onMine = Color(a.light.onPrimary),
        theirs = if (dark) Color(0xFF262626) else Color(0xFFEFEFEF),
        onTheirs = if (dark) Color(0xFFF2F2F2) else Color(0xFF1A1A1A),
    )
}

@Composable
fun NookTheme(darkTheme: Boolean, accent: Int = 0, content: @Composable () -> Unit) {
    val a = accentOf(accent)
    val scheme = if (darkTheme) Dark.withAccent(a.dark) else Light.withAccent(a.light)
    CompositionLocalProvider(LocalBubbleColors provides bubbleColors(a, darkTheme)) {
        MaterialTheme(colorScheme = scheme, content = content)
    }
}

// ---------------------------------------------------------------- chat wallpapers

/** Built-in chat backgrounds, drawn in code so they follow the theme and accent. Index 0 is plain. */
val WallpaperNames: List<String> = listOf("Plain", "Dusk", "Glow", "Dots", "Lines", "Waves", "Bokeh", "Grid", "Aurora")

/**
 * The chat background. [id] is 0 for plain, 1 until [WallpaperNames].size for a built-in one,
 * or the photo id from the settings, in which case [photo] is drawn under a soft scrim so
 * bubbles stay readable.
 */
@Composable
fun ChatWallpaper(id: Int, photo: ImageBitmap?, dark: Boolean, modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    Box(modifier.background(scheme.background)) {
        if (photo != null && id !in WallpaperNames.indices) {
            Image(photo, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            Box(Modifier.fillMaxSize().background(scheme.background.copy(alpha = if (dark) 0.45f else 0.3f)))
        } else if (id in 1 until WallpaperNames.size) {
            Box(Modifier.fillMaxSize().drawBehind { drawWallpaper(id, scheme, dark) })
        }
    }
}

private fun DrawScope.drawWallpaper(id: Int, s: ColorScheme, dark: Boolean) {
    val accent = s.primary
    val ink = s.onBackground
    val w = size.width
    val h = size.height
    when (id) {
        1 -> drawRect(Brush.verticalGradient(listOf(s.primaryContainer.copy(alpha = if (dark) 0.55f else 0.6f), s.background)))
        2 -> drawRect(
            Brush.radialGradient(
                listOf(accent.copy(alpha = if (dark) 0.22f else 0.18f), Color.Transparent),
                center = Offset(w * 0.85f, h * 0.1f),
                radius = maxOf(w, h) * 0.8f,
            )
        )
        3 -> {
            val step = 22.dp.toPx()
            val r = 1.4.dp.toPx()
            val c = ink.copy(alpha = 0.09f)
            var y = step / 2
            var row = 0
            while (y < h) {
                var x = if (row % 2 == 0) step / 2 else step
                while (x < w) {
                    drawCircle(c, r, Offset(x, y))
                    x += step
                }
                y += step
                row++
            }
        }
        4 -> {
            val step = 18.dp.toPx()
            val c = ink.copy(alpha = 0.06f)
            val stroke = 1.dp.toPx()
            var x = -h
            while (x < w) {
                drawLine(c, Offset(x, h), Offset(x + h, 0f), stroke)
                x += step
            }
        }
        5 -> {
            val gap = 34.dp.toPx()
            val amp = 6.dp.toPx()
            val stroke = Stroke(1.5.dp.toPx())
            var y = gap / 2
            var i = 0
            while (y < h + gap) {
                val p = Path()
                var x = 0f
                p.moveTo(0f, y)
                while (x <= w) {
                    p.lineTo(x, y + amp * sin((x / w * 4 * PI + i * 0.9).toFloat()))
                    x += 6f
                }
                drawPath(p, accent.copy(alpha = if (i % 2 == 0) 0.12f else 0.07f), style = stroke)
                y += gap
                i++
            }
        }
        6 -> {
            // Fixed positions so the pattern doesn't jump between visits.
            val spots = listOf(
                0.15f to 0.12f, 0.8f to 0.08f, 0.55f to 0.3f, 0.1f to 0.45f, 0.9f to 0.5f,
                0.35f to 0.62f, 0.7f to 0.78f, 0.2f to 0.88f, 0.95f to 0.95f, 0.5f to 0.98f,
            )
            for ((i, xy) in spots.withIndex()) {
                val r = (28 + (i * 37) % 60).dp.toPx()
                drawCircle(
                    Brush.radialGradient(
                        listOf(accent.copy(alpha = 0.16f), Color.Transparent),
                        center = Offset(xy.first * w, xy.second * h),
                        radius = r,
                    ),
                    r,
                    Offset(xy.first * w, xy.second * h),
                )
            }
        }
        7 -> {
            val step = 28.dp.toPx()
            val c = ink.copy(alpha = 0.05f)
            val stroke = 1.dp.toPx()
            var x = 0f
            while (x < w) { drawLine(c, Offset(x, 0f), Offset(x, h), stroke); x += step }
            var y = 0f
            while (y < h) { drawLine(c, Offset(0f, y), Offset(w, y), stroke); y += step }
        }
        8 -> {
            drawRect(
                Brush.radialGradient(
                    listOf(accent.copy(alpha = 0.2f), Color.Transparent),
                    center = Offset(w * 0.1f, h * 0.25f),
                    radius = w * 0.9f,
                )
            )
            drawRect(
                Brush.radialGradient(
                    listOf(s.secondary.copy(alpha = 0.16f), Color.Transparent),
                    center = Offset(w * 0.9f, h * 0.8f),
                    radius = w,
                )
            )
        }
    }
}
