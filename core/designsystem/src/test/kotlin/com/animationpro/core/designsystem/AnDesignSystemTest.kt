package com.animationpro.core.designsystem

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.google.common.truth.Truth.assertThat
import org.junit.Test

class AnDesignSystemTest {

    @Test
    fun darkProPaletteMatchesSpectrumSpecTokens() {
        assertThat(AnDarkProColors.bgWindow).isEqualTo(Color(0xFF141418))
        assertThat(AnDarkProColors.bgWindowChrome).isEqualTo(Color(0xFF1B1B20))
        assertThat(AnDarkProColors.bgMonitorSurround).isEqualTo(Color(0xFF0F0F13))
        assertThat(AnDarkProColors.bgPanel).isEqualTo(Color(0xFF1E1E24))
        assertThat(AnDarkProColors.bgPanelDeep).isEqualTo(Color(0xFF18181D))
        assertThat(AnDarkProColors.bgPanelHeader).isEqualTo(Color(0xFF23232A))
        assertThat(AnDarkProColors.bgControl).isEqualTo(Color(0xFF2F2F39))
        assertThat(AnDarkProColors.border).isEqualTo(Color(0xFF32323C))
        assertThat(AnDarkProColors.borderFocus).isEqualTo(Color(0xFF2D8CEB))
        assertThat(AnDarkProColors.accentBlue).isEqualTo(Color(0xFF1473E6))
        assertThat(AnDarkProColors.selectionActive).isEqualTo(Color(0xFFF59E0B))
        assertThat(AnDarkProColors.aiViolet).isEqualTo(Color(0xFF9F8DF7))
        assertThat(AnDarkProColors.success).isEqualTo(Color(0xFF34A86B))
        assertThat(AnDarkProColors.warning).isEqualTo(Color(0xFFE5A93B))
        assertThat(AnDarkProColors.danger).isEqualTo(Color(0xFFE05252))
        assertThat(AnDarkProColors.axisX).isEqualTo(Color(0xFFE05252))
        assertThat(AnDarkProColors.axisY).isEqualTo(Color(0xFF34C77B))
        assertThat(AnDarkProColors.axisZ).isEqualTo(Color(0xFF4B8CF5))
        assertThat(AnDarkProColors.brandBg).isEqualTo(Color(0xFF0A0B3B))
        assertThat(AnDarkProColors.brandBorder).isEqualTo(Color(0xFF9FA6FF))
        assertThat(AnDarkProColors.brandText).isEqualTo(Color(0xFFE5E7FF))
    }

    @Test
    fun themeVariantFromIdResolvesAndDefaultsSafely() {
        assertThat(AnThemeVariant.fromId("dark_pro")).isEqualTo(AnThemeVariant.DARK_PRO)
        assertThat(AnThemeVariant.fromId("dark_high_contrast")).isEqualTo(AnThemeVariant.DARK_HIGH_CONTRAST)
        assertThat(AnThemeVariant.fromId("DARK_HIGH_CONTRAST")).isEqualTo(AnThemeVariant.DARK_HIGH_CONTRAST)
        assertThat(AnThemeVariant.fromId("unknown")).isEqualTo(AnThemeVariant.DARK_PRO)
        assertThat(AnThemeVariant.fromId(null)).isEqualTo(AnThemeVariant.DARK_PRO)
    }

    @Test
    fun dimensPreserveHairlineAndTabletTouchTargetContracts() {
        assertThat(AnDimens.Hairline).isEqualTo(0.75.dp)
        assertThat(AnDimens.TouchTargetMin).isEqualTo(48.dp)
    }

    @Test
    fun numericTypographyUsesMonospaceTabularNumerals() {
        val numericStyles = listOf(
            AnTypography.Timecode,
            AnTypography.TimecodeCompact,
            AnTypography.NumericValue,
            AnTypography.NumericLarge,
        )
        numericStyles.forEach { style ->
            assertThat(style.fontFamily).isEqualTo(FontFamily.Monospace)
            assertThat(style.fontFeatureSettings).isEqualTo("tnum")
        }
    }

    @Test
    fun formatSmpteTimecodeHandlesZeroRolloverAndNegativeFrames() {
        assertThat(AnTypography.formatSmpteTimecode(0, 24)).isEqualTo("00:00:00:00")
        assertThat(AnTypography.formatSmpteTimecode(25, 24)).isEqualTo("00:00:01:01")
        assertThat(AnTypography.formatSmpteTimecode(24 * 60 + 5, 24)).isEqualTo("00:01:00:05")
        assertThat(AnTypography.formatSmpteTimecode(24 * 3600 + 2, 24)).isEqualTo("01:00:00:02")
        assertThat(AnTypography.formatSmpteTimecode(-12, 24)).isEqualTo("-00:00:00:12")
        assertThat(AnTypography.formatSmpteTimecode(10, 0)).isEqualTo("00:00:10:00")
    }

    @Test
    fun formatTransformValueNormalizesNegativeZeroAndDecimals() {
        assertThat(AnTypography.formatTransformValue(-0.0, 2)).isEqualTo("0.00")
        assertThat(AnTypography.formatTransformValue(3.14159, 2, "°")).isEqualTo("3.14°")
        assertThat(AnTypography.formatTransformValue(1.5, 3, "m")).isEqualTo("1.500m")
    }

    @Test
    fun formatFrameReadoutIncludesOptionalEndFrame() {
        assertThat(AnTypography.formatFrameReadout(42)).isEqualTo("42")
        assertThat(AnTypography.formatFrameReadout(42, 120)).isEqualTo("42 / 120")
    }

    @Test
    fun studioIconsContainsAll38RequiredIcons() {
        assertThat(StudioIcon.entries).hasSize(38)
        assertThat(StudioIcon.entries).containsAtLeast(
            StudioIcon.Select,
            StudioIcon.Move,
            StudioIcon.Rotate,
            StudioIcon.Scale,
            StudioIcon.Cursor,
            StudioIcon.Add,
            StudioIcon.Extrude,
            StudioIcon.Bevel,
            StudioIcon.Sculpt,
            StudioIcon.Brush,
            StudioIcon.Undo,
            StudioIcon.Redo,
            StudioIcon.Play,
            StudioIcon.Pause,
            StudioIcon.Stop,
            StudioIcon.StepPrev,
            StudioIcon.StepNext,
            StudioIcon.JumpStart,
            StudioIcon.JumpEnd,
            StudioIcon.Keyframe,
            StudioIcon.AutoKey,
            StudioIcon.Outliner,
            StudioIcon.Inspector,
            StudioIcon.Sparkle,
            StudioIcon.Server,
            StudioIcon.Render,
            StudioIcon.Camera,
            StudioIcon.Light,
            StudioIcon.Eye,
            StudioIcon.EyeOff,
            StudioIcon.Collapse,
            StudioIcon.Expand,
            StudioIcon.Copy,
            StudioIcon.Refresh,
            StudioIcon.Settings,
            StudioIcon.Close,
            StudioIcon.Check,
            StudioIcon.Warning,
        )
    }

    @Test
    fun clampScrubValueClampsToBounds() {
        assertThat(clampScrubValue(1.0, 10f, 0.1, 0.0, 5.0)).isWithin(1e-6).of(2.0)
        assertThat(clampScrubValue(1.0, -50f, 0.1, 0.0, 5.0)).isWithin(1e-6).of(0.0)
        assertThat(clampScrubValue(1.0, 100f, 0.1, 0.0, 5.0)).isWithin(1e-6).of(5.0)
        assertThat(clampScrubValue(1.0, -100f, 0.1, null, null)).isWithin(1e-6).of(-9.0)
    }
}
