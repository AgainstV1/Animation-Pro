package com.animationpro.core.designsystem

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Crisp Adobe-style rounded-square **An** brand badge drawn purely with Compose [Canvas].
 * Uses `#0A0B3B` background, `#9FA6FF` border, and `#E5E7FF` geometric letterforms by default.
 */
@Composable
fun AnBrandBadge(
    modifier: Modifier = Modifier,
    size: Dp = 30.dp,
    backgroundColor: Color = AnTheme.colors.brandBg,
    borderColor: Color = AnTheme.colors.brandBorder,
    foregroundColor: Color = AnTheme.colors.brandText,
) {
    Canvas(
        modifier = modifier
            .size(size)
            .semantics { contentDescription = "Animation Pro" },
    ) {
        val w = this.size.width
        val h = this.size.height
        val scale = minOf(w, h) / 32f
        val strokePx = 1.6f * scale
        val cornerPx = 6.5f * scale

        // Background rounded square
        drawRoundRect(
            color = backgroundColor,
            topLeft = Offset.Zero,
            size = Size(w, h),
            cornerRadius = CornerRadius(cornerPx, cornerPx),
        )

        // Crisp inset border
        val halfStroke = strokePx / 2f
        drawRoundRect(
            color = borderColor,
            topLeft = Offset(halfStroke, halfStroke),
            size = Size(w - strokePx, h - strokePx),
            cornerRadius = CornerRadius((cornerPx - halfStroke).coerceAtLeast(0f)),
            style = Stroke(width = strokePx),
        )

        // Geometric "A" glyph (left half of 32x32 grid)
        val glyphStroke = Stroke(
            width = 2.35f * scale,
            cap = StrokeCap.Round,
            join = StrokeJoin.Round,
        )
        val aPath = Path().apply {
            moveTo(6.6f * scale, 22.0f * scale)
            lineTo(10.8f * scale, 10.2f * scale)
            lineTo(15.0f * scale, 22.0f * scale)
        }
        drawPath(aPath, color = foregroundColor, style = glyphStroke)
        drawLine(
            color = foregroundColor,
            start = Offset(8.1f * scale, 18.2f * scale),
            end = Offset(13.5f * scale, 18.2f * scale),
            strokeWidth = 2.0f * scale,
            cap = StrokeCap.Round,
        )

        // Geometric "n" glyph (right half of 32x32 grid)
        drawLine(
            color = foregroundColor,
            start = Offset(18.6f * scale, 13.8f * scale),
            end = Offset(18.6f * scale, 22.0f * scale),
            strokeWidth = 2.35f * scale,
            cap = StrokeCap.Round,
        )
        val nArch = Path().apply {
            moveTo(18.6f * scale, 16.4f * scale)
            cubicTo(
                18.8f * scale, 13.5f * scale,
                24.8f * scale, 13.4f * scale,
                24.8f * scale, 16.8f * scale,
            )
            lineTo(24.8f * scale, 22.0f * scale)
        }
        drawPath(nArch, color = foregroundColor, style = glyphStroke)
    }
}
