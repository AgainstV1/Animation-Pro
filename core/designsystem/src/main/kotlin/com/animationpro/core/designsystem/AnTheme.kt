package com.animationpro.core.designsystem

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Locale
import kotlin.math.abs

/**
 * Runtime-switchable theme variants for Animation Pro.
 * Matches the MCP `ui_set_theme` contract (`dark_pro` / `dark_high_contrast`).
 */
enum class AnThemeVariant(val id: String) {
    DARK_PRO("dark_pro"),
    DARK_HIGH_CONTRAST("dark_high_contrast");

    companion object {
        fun fromId(id: String?): AnThemeVariant =
            entries.firstOrNull { it.id.equals(id, ignoreCase = true) } ?: DARK_PRO
    }
}

/**
 * Adobe Spectrum Dark-inspired color palette for Animation Pro's 11" tablet studio.
 */
@Immutable
data class AnColorPalette(
    val bgWindow: Color,
    val bgWindowChrome: Color,
    val bgMonitorSurround: Color,
    val bgPanel: Color,
    val bgPanelDeep: Color,
    val bgPanelHeader: Color,
    val bgControl: Color,
    val bgControlHover: Color,
    val border: Color,
    val borderFocus: Color,
    val accentBlue: Color,
    val selectionActive: Color,
    val aiViolet: Color,
    val success: Color,
    val warning: Color,
    val danger: Color,
    val axisX: Color,
    val axisY: Color,
    val axisZ: Color,
    val hudSurface: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val textTertiary: Color,
    val textOnAccent: Color,
    val brandBg: Color,
    val brandBorder: Color,
    val brandText: Color,
)

/**
 * Default Adobe Spectrum Dark Pro palette (`dark_pro`).
 */
val AnDarkProColors = AnColorPalette(
    bgWindow = Color(0xFF141418),
    bgWindowChrome = Color(0xFF1B1B20),
    bgMonitorSurround = Color(0xFF0F0F13),
    bgPanel = Color(0xFF1E1E24),
    bgPanelDeep = Color(0xFF18181D),
    bgPanelHeader = Color(0xFF23232A),
    bgControl = Color(0xFF2F2F39),
    bgControlHover = Color(0xFF3A3A46),
    border = Color(0xFF32323C),
    borderFocus = Color(0xFF2D8CEB),
    accentBlue = Color(0xFF1473E6),
    selectionActive = Color(0xFFF59E0B),
    aiViolet = Color(0xFF9F8DF7),
    success = Color(0xFF34A86B),
    warning = Color(0xFFE5A93B),
    danger = Color(0xFFE05252),
    axisX = Color(0xFFE05252),
    axisY = Color(0xFF34C77B),
    axisZ = Color(0xFF4B8CF5),
    hudSurface = Color(0xF0202028),
    textPrimary = Color(0xFFEAEAF0),
    textSecondary = Color(0xFFA8A8B6),
    textTertiary = Color(0xFF747484),
    textOnAccent = Color(0xFFFFFFFF),
    brandBg = Color(0xFF0A0B3B),
    brandBorder = Color(0xFF9FA6FF),
    brandText = Color(0xFFE5E7FF),
)

/**
 * High-contrast dark palette (`dark_high_contrast`) for bright environments and accessibility.
 */
val AnDarkHighContrastColors = AnColorPalette(
    bgWindow = Color(0xFF08080A),
    bgWindowChrome = Color(0xFF0E0E12),
    bgMonitorSurround = Color(0xFF040406),
    bgPanel = Color(0xFF121216),
    bgPanelDeep = Color(0xFF0A0A0E),
    bgPanelHeader = Color(0xFF18181F),
    bgControl = Color(0xFF262630),
    bgControlHover = Color(0xFF343442),
    border = Color(0xFF666678),
    borderFocus = Color(0xFF5EB0FF),
    accentBlue = Color(0xFF2B8AFF),
    selectionActive = Color(0xFFFFB020),
    aiViolet = Color(0xFFB8AAFF),
    success = Color(0xFF49D188),
    warning = Color(0xFFFFC14D),
    danger = Color(0xFFFF6B6B),
    axisX = Color(0xFFFF6666),
    axisY = Color(0xFF4CE093),
    axisZ = Color(0xFF6BA6FF),
    hudSurface = Color(0xFA14141A),
    textPrimary = Color(0xFFFFFFFF),
    textSecondary = Color(0xFFD2D2DE),
    textTertiary = Color(0xFF9C9CAE),
    textOnAccent = Color(0xFFFFFFFF),
    brandBg = Color(0xFF0A0B3B),
    brandBorder = Color(0xFFC7CBFF),
    brandText = Color(0xFFFFFFFF),
)

/**
 * Layout and spacing constants tuned for 11" landscape tablets (`>= 960.dp`).
 */
object AnDimens {
    val Hairline: Dp = 0.75.dp
    val TouchTargetMin: Dp = 48.dp

    val TopBarHeight: Dp = 48.dp
    val LeftRailWidth: Dp = 56.dp
    val RightDockDefaultWidth: Dp = 320.dp
    val RightDockMinWidth: Dp = 240.dp
    val RightDockMaxWidth: Dp = 440.dp
    val TimelineDefaultHeight: Dp = 200.dp
    val TimelineMinHeight: Dp = 120.dp
    val TimelineMaxHeight: Dp = 360.dp
    val TimelineCollapsedHeight: Dp = 44.dp

    val RadiusSm: Dp = 4.dp
    val RadiusMd: Dp = 6.dp
    val RadiusLg: Dp = 8.dp
    val RadiusPill: Dp = 999.dp

    val SpaceXs: Dp = 4.dp
    val SpaceSm: Dp = 8.dp
    val SpaceMd: Dp = 12.dp
    val SpaceLg: Dp = 16.dp
}

/**
 * Typography tokens including tabular-numeral (`tnum`) monospace styles
 * for SMPTE timecodes, frame readouts, and transform scrubbers.
 */
object AnTypography {
    val Title = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 14.sp,
        lineHeight = 18.sp,
        letterSpacing = 0.1.sp,
    )

    val PanelHeader = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 12.sp,
        lineHeight = 16.sp,
        letterSpacing = 0.5.sp,
    )

    val Body = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 13.sp,
        lineHeight = 18.sp,
    )

    val Label = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 12.sp,
        lineHeight = 16.sp,
        letterSpacing = 0.2.sp,
    )

    val Caption = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 11.sp,
        lineHeight = 14.sp,
    )

    val Badge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Bold,
        fontSize = 10.sp,
        lineHeight = 12.sp,
        letterSpacing = 0.6.sp,
    )

    /** Tabular monospace style for primary SMPTE timecode readouts. */
    val Timecode = TextStyle(
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.Medium,
        fontSize = 14.sp,
        lineHeight = 18.sp,
        fontFeatureSettings = "tnum",
    )

    /** Compact tabular monospace style for timeline rulers and secondary counters. */
    val TimecodeCompact = TextStyle(
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.Medium,
        fontSize = 11.sp,
        lineHeight = 14.sp,
        fontFeatureSettings = "tnum",
    )

    /** Tabular monospace style for numeric hot-text transform readouts. */
    val NumericValue = TextStyle(
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.Normal,
        fontSize = 12.sp,
        lineHeight = 16.sp,
        fontFeatureSettings = "tnum",
    )

    /** Emphasized tabular monospace style for frame counters and FPS pills. */
    val NumericLarge = TextStyle(
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.SemiBold,
        fontSize = 15.sp,
        lineHeight = 20.sp,
        fontFeatureSettings = "tnum",
    )

    /**
     * Format a frame number into `HH:MM:SS:FF` SMPTE timecode using `tnum`-ready zero padding.
     */
    fun formatSmpteTimecode(frame: Int, fps: Int): String {
        val safeFps = fps.coerceAtLeast(1)
        val sign = if (frame < 0) "-" else ""
        val totalFrames = abs(frame)
        val ff = totalFrames % safeFps
        val totalSeconds = totalFrames / safeFps
        val ss = totalSeconds % 60
        val totalMinutes = totalSeconds / 60
        val mm = totalMinutes % 60
        val hh = totalMinutes / 60
        return String.format(Locale.US, "%s%02d:%02d:%02d:%02d", sign, hh, mm, ss, ff)
    }

    /**
     * Format a numeric frame readout, e.g. `42 / 120` or `42`.
     */
    fun formatFrameReadout(frame: Int, endFrame: Int? = null): String =
        if (endFrame != null) "$frame / $endFrame" else frame.toString()

    /**
     * Format a floating-point transform/parameter value with fixed decimals and optional suffix.
     */
    fun formatTransformValue(value: Double, decimals: Int = 2, suffix: String = ""): String {
        val safeDecimals = decimals.coerceIn(0, 6)
        val normalized = if (value == 0.0) 0.0 else value
        return String.format(Locale.US, "%.${safeDecimals}f%s", normalized, suffix)
    }
}

val LocalAnColors = staticCompositionLocalOf { AnDarkProColors }
val LocalAnThemeVariant = staticCompositionLocalOf { AnThemeVariant.DARK_PRO }

/**
 * Convenience accessor for Animation Pro design system tokens inside Composables.
 */
object AnTheme {
    val colors: AnColorPalette
        @Composable
        @ReadOnlyComposable
        get() = LocalAnColors.current

    val variant: AnThemeVariant
        @Composable
        @ReadOnlyComposable
        get() = LocalAnThemeVariant.current

    val typography: AnTypography = AnTypography
    val dimens: AnDimens = AnDimens
}

/**
 * Root theme wrapper providing [AnColorPalette], [AnThemeVariant], and aligned Material3 colors.
 */
@Composable
fun AnTheme(
    variant: AnThemeVariant = AnThemeVariant.DARK_PRO,
    content: @Composable () -> Unit,
) {
    val palette = when (variant) {
        AnThemeVariant.DARK_PRO -> AnDarkProColors
        AnThemeVariant.DARK_HIGH_CONTRAST -> AnDarkHighContrastColors
    }

    val m3ColorScheme = darkColorScheme(
        primary = palette.accentBlue,
        onPrimary = palette.textOnAccent,
        secondary = palette.aiViolet,
        onSecondary = palette.textOnAccent,
        tertiary = palette.selectionActive,
        background = palette.bgWindow,
        onBackground = palette.textPrimary,
        surface = palette.bgPanel,
        onSurface = palette.textPrimary,
        surfaceVariant = palette.bgControl,
        onSurfaceVariant = palette.textSecondary,
        outline = palette.border,
        outlineVariant = palette.bgPanelHeader,
        error = palette.danger,
        onError = palette.textOnAccent,
    )

    val m3Typography = Typography(
        titleMedium = AnTypography.Title,
        titleSmall = AnTypography.PanelHeader,
        bodyMedium = AnTypography.Body,
        labelMedium = AnTypography.Label,
        labelSmall = AnTypography.Caption,
    )

    CompositionLocalProvider(
        LocalAnColors provides palette,
        LocalAnThemeVariant provides variant,
    ) {
        MaterialTheme(
            colorScheme = m3ColorScheme,
            typography = m3Typography,
            content = content,
        )
    }
}
