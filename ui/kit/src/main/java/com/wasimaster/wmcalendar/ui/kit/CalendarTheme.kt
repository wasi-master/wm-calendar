package com.wasimaster.wmcalendar.ui.kit

import android.app.Activity
import android.content.ContextWrapper
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import com.wasimaster.wmsuite.theme.SuiteTheme
import com.wasimaster.wmsuite.theme.ThemeMode

/**
 * An accent for when the wallpaper's colours are off or the phone has none (before Android 12).
 * Cobalt by default: the date is the hero, and a clear blue keeps the chrome calm so event
 * colours are what stands out. Never the suite's stock indigo.
 */
enum class Accent(val id: String, val light: Long, val dark: Long) {
    COBALT("cobalt", 0xFF1E5BC6, 0xFFA9C7FF),
    TEAL("teal", 0xFF0B6E79, 0xFF6FD3DE),
    GREEN("green", 0xFF2E6B2F, 0xFF95D78F),
    AMBER("amber", 0xFF8A5100, 0xFFFFB866),
    TERRACOTTA("terracotta", 0xFFA4452C, 0xFFFFB4A1),
    ROSE("rose", 0xFF9C3F5E, 0xFFFFB1C6),
    SLATE("slate", 0xFF46566B, 0xFFB8C8DE),
    GRAPHITE("graphite", 0xFF3F4246, 0xFFC6C7CA),
    ;

    companion object {
        fun of(id: String) = entries.firstOrNull { it.id == id } ?: COBALT
    }
}

/** Colours the calendar needs beyond Material's roles. */
@Immutable
data class CalendarColors(
    /** The one warm colour, kept for today's ring and the now line. */
    val today: Color,
    val onToday: Color,
    val gridLine: Color,
    val gridLineStrong: Color,
    val weekendTint: Color,
    val offHoursTint: Color,
    val otherMonthText: Color,
    /** The heat ramp of the year view, quiet to busy. */
    val heat: List<Color>,
    /** Behind the calendar's cells: the cells are tiles laid on it, as Google Calendar draws them. */
    val page: Color = Color(0xFFEBEEF2),
    /** A day cell in the month, an hour cell in the day and week views. */
    val tile: Color = Color.White,
)

val LocalCalendarColors = staticCompositionLocalOf {
    CalendarColors(Color(0xFFE5533D), Color.White, Color(0x14000000), Color(0x29000000), Color(0x08000000), Color(0x06000000), Color(0x61000000), emptyList())
}

/** What the look settings say, read by [CalendarTheme]. */
data class LookSpec(
    val mode: ThemeMode = ThemeMode.SYSTEM,
    val dynamicColor: Boolean = true,
    val accent: Accent = Accent.COBALT,
    /** Percent over the phone's own text size. */
    val fontScale: Int = 100,
    /** Today's mark; [TODAY_IS_PRIMARY] for the theme's primary colour. */
    val todayColor: Long = TODAY_IS_PRIMARY,
    /** Corner size of cards and sheets, in dp. */
    val corner: Int = 16,
    val fontFamily: FontFamily? = null,
    /** Any colour as the accent, over [accent]; null for the preset. */
    val customAccent: Long? = null,
) {
    /** The primary colour for light and for dark themes. */
    val primaries: Pair<Long, Long>
        get() {
            val c = customAccent ?: return accent.light to accent.dark
            val base = Color(c)
            // Light themes need a colour dark enough to read on white; dark themes a light one.
            val light = if (base.luminance() > 0.35f) lerp(base, Color.Black, 0.35f) else base
            val dark = if (base.luminance() < 0.3f) lerp(base, Color.White, 0.5f) else base
            return light.toArgb().toLong() and 0xFFFFFFFFL to (dark.toArgb().toLong() and 0xFFFFFFFFL)
        }

    companion object {
        const val TODAY_IS_PRIMARY = 0L
    }
}

private fun lightFor(primary: Long): ColorScheme {
    val p = Color(primary)
    val neutral = lerp(Color(0xFFF7F8FA), p, 0.02f)
    return lightColorScheme(
        primary = p,
        onPrimary = Color.White,
        primaryContainer = p.copy(alpha = 0.14f).compositeOver(Color(0xFFF8FAFC)),
        onPrimaryContainer = lerp(p, Color.Black, 0.45f),
        secondary = Color(0xFF4D5B6B),
        secondaryContainer = Color(0xFFDCE4EE),
        onSecondaryContainer = Color(0xFF141D27),
        tertiary = Color(0xFFB4452F),
        onTertiary = Color.White,
        tertiaryContainer = Color(0xFFFFDAD2),
        onTertiaryContainer = Color(0xFF3D0700),
        background = neutral,
        surface = neutral,
        surfaceContainerLowest = Color.White,
        surfaceContainerLow = Color(0xFFF1F3F6),
        surfaceContainer = Color(0xFFEBEEF2),
        surfaceContainerHigh = Color(0xFFE5E8EC),
        surfaceContainerHighest = Color(0xFFDFE2E7),
        onSurface = Color(0xFF171C21),
        onSurfaceVariant = Color(0xFF424850),
        outline = Color(0xFF727881),
        outlineVariant = Color(0xFFC2C7CF),
    )
}

private fun darkFor(primary: Long, amoled: Boolean): ColorScheme {
    val p = Color(primary)
    return darkColorScheme(
        primary = p,
        onPrimary = lerp(p, Color.Black, 0.75f),
        primaryContainer = p.copy(alpha = 0.22f).compositeOver(Color(0xFF101418)),
        onPrimaryContainer = lerp(p, Color.White, 0.5f),
        secondary = Color(0xFFB7C7D9),
        secondaryContainer = Color(0xFF36475A),
        onSecondaryContainer = Color(0xFFD4E3F5),
        tertiary = Color(0xFFFFB4A1),
        onTertiary = Color(0xFF5F1504),
        tertiaryContainer = Color(0xFF842B17),
        onTertiaryContainer = Color(0xFFFFDAD2),
        background = if (amoled) Color.Black else Color(0xFF101418),
        surface = if (amoled) Color.Black else Color(0xFF101418),
        surfaceContainerLowest = Color(0xFF0B0F12),
        surfaceContainerLow = Color(0xFF181C20),
        surfaceContainer = Color(0xFF1C2024),
        surfaceContainerHigh = Color(0xFF262A2F),
        surfaceContainerHighest = Color(0xFF31353A),
        onSurface = Color(0xFFE0E3E8),
        onSurfaceVariant = Color(0xFFC2C7CF),
        outline = Color(0xFF8C9199),
        outlineVariant = Color(0xFF424850),
    )
}

/** Text drawn on [background] in the colour that reads: near-black or near-white. */
fun contentOn(background: Color): Color = if (background.luminance() > 0.42f) Color(0xFF15181C) else Color(0xFFFAFBFC)

/**
 * The calendar's theme over the suite's: wallpaper colours by default, the accent otherwise,
 * the person's text size and corners on top, and the calendar's own colours beside Material's.
 */
@Composable
fun CalendarTheme(look: LookSpec, applyToWindow: Boolean = true, content: @Composable () -> Unit) {
    val view = LocalView.current
    val primaries = look.primaries
    val light = remember(primaries) { lightFor(primaries.first) }
    val dark = remember(primaries, look.mode) { darkFor(primaries.second, look.mode == ThemeMode.AMOLED) }
    val isDark = when (look.mode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK, ThemeMode.AMOLED -> true
    }
    if (applyToWindow && !view.isInEditMode) {
        SideEffect {
            val window = generateSequence(view.context) { (it as? ContextWrapper)?.baseContext }.filterIsInstance<Activity>().firstOrNull()?.window
                ?: return@SideEffect
            WindowCompat.getInsetsController(window, view).apply {
                isAppearanceLightStatusBars = !isDark
                isAppearanceLightNavigationBars = !isDark
            }
        }
    }
    val density = LocalDensity.current
    val fontScale = (density.fontScale * look.fontScale / 100f).coerceIn(0.5f, 3f)
    SuiteTheme(themeMode = look.mode, dynamicColor = look.dynamicColor, lightColors = light, darkColors = dark) {
        val scheme = MaterialTheme.colorScheme
        val base = MaterialTheme.typography
        val typography = remember(base, look.fontFamily) { look.fontFamily?.let { base.withBody(it) } ?: base }
        val shapes = remember(look.corner) { shapesFor(look.corner) }
        val amoled = look.mode == ThemeMode.AMOLED
        val colors = remember(scheme, isDark, look.todayColor, amoled) {
            val ink = scheme.onSurface
            val primaryToday = look.todayColor == LookSpec.TODAY_IS_PRIMARY
            val today = if (primaryToday) scheme.primary else Color(look.todayColor).let { if (isDark) lerp(it, Color.White, 0.18f) else it }
            CalendarColors(
                today = today,
                onToday = if (primaryToday) scheme.onPrimary else contentOn(today),
                gridLine = ink.copy(alpha = if (isDark) 0.10f else 0.08f),
                gridLineStrong = ink.copy(alpha = if (isDark) 0.20f else 0.16f),
                weekendTint = ink.copy(alpha = if (isDark) 0.035f else 0.025f),
                offHoursTint = ink.copy(alpha = if (isDark) 0.05f else 0.035f),
                otherMonthText = ink.copy(alpha = 0.38f),
                heat = (0..4).map { lerp(scheme.surfaceContainerHigh, scheme.primary, it / 4f) },
                page = if (amoled) Color.Black else scheme.surfaceContainer,
                tile = if (amoled) scheme.surfaceContainerLow else scheme.surfaceContainerLowest,
            )
        }
        MaterialTheme(colorScheme = scheme, typography = typography, shapes = shapes) {
            CompositionLocalProvider(
                LocalDensity provides Density(density.density, fontScale),
                LocalCalendarColors provides colors,
                content = content,
            )
        }
    }
}

private fun shapesFor(corner: Int) = Shapes(
    extraSmall = androidx.compose.foundation.shape.RoundedCornerShape((corner / 4).dp),
    small = androidx.compose.foundation.shape.RoundedCornerShape((corner / 2).dp),
    medium = androidx.compose.foundation.shape.RoundedCornerShape(corner.dp),
    large = androidx.compose.foundation.shape.RoundedCornerShape((corner * 5 / 4).dp),
    extraLarge = androidx.compose.foundation.shape.RoundedCornerShape((corner * 7 / 4).dp),
)

private fun Typography.withBody(family: FontFamily) = copy(
    bodyLarge = bodyLarge.copy(fontFamily = family),
    bodyMedium = bodyMedium.copy(fontFamily = family),
    bodySmall = bodySmall.copy(fontFamily = family),
    labelLarge = labelLarge.copy(fontFamily = family),
    labelMedium = labelMedium.copy(fontFamily = family),
    labelSmall = labelSmall.copy(fontFamily = family),
    titleMedium = titleMedium.copy(fontFamily = family),
)
