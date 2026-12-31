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
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Complete zero-bloat studio icon set drawn via Compose [Canvas].
 * Eliminates any dependency on `material-icons-extended`.
 */
enum class StudioIcon {
    Select,
    Move,
    Rotate,
    Scale,
    Cursor,
    Add,
    Extrude,
    Bevel,
    Sculpt,
    Brush,
    Undo,
    Redo,
    Play,
    Pause,
    Stop,
    StepPrev,
    StepNext,
    JumpStart,
    JumpEnd,
    Keyframe,
    AutoKey,
    Outliner,
    Inspector,
    /** Sparkle / AI agent icon. */
    Sparkle,
    /** Server / MCP icon. */
    Server,
    Render,
    Camera,
    Light,
    Eye,
    EyeOff,
    Collapse,
    Expand,
    Copy,
    Refresh,
    Settings,
    Close,
    Check,
    Warning,
}

/**
 * Renders a crisp Adobe-style vector icon from [StudioIcon] on a normalized 24×24 coordinate grid.
 */
@Composable
fun StudioIconView(
    icon: StudioIcon,
    modifier: Modifier = Modifier,
    tint: Color = AnTheme.colors.textPrimary,
    size: Dp = 20.dp,
    strokeWidth: Dp = 1.65.dp,
    contentDescription: String? = null,
) {
    val semanticsModifier = if (contentDescription != null) {
        modifier.semantics { this.contentDescription = contentDescription }
    } else {
        modifier
    }

    Canvas(modifier = semanticsModifier.size(size)) {
        val u = minOf(this.size.width, this.size.height) / 24f
        val strokePx = (strokeWidth.toPx()).coerceAtLeast(1f)
        val stroke = Stroke(width = strokePx, cap = StrokeCap.Round, join = StrokeJoin.Round)
        drawStudioIcon(icon, u, tint, stroke, strokePx)
    }
}

private fun DrawScope.drawStudioIcon(
    icon: StudioIcon,
    u: Float,
    color: Color,
    stroke: Stroke,
    sw: Float,
) {
    fun pt(x: Float, y: Float) = Offset(x * u, y * u)

    when (icon) {
        StudioIcon.Select -> {
            val path = Path().apply {
                moveTo(6f * u, 4f * u)
                lineTo(18f * u, 13f * u)
                lineTo(12.2f * u, 13.8f * u)
                lineTo(14.5f * u, 19.6f * u)
                lineTo(12.1f * u, 20.6f * u)
                lineTo(9.8f * u, 14.8f * u)
                lineTo(6f * u, 18.2f * u)
                close()
            }
            drawPath(path, color = color, style = stroke)
        }

        StudioIcon.Move -> {
            drawLine(color, pt(12f, 3.5f), pt(12f, 20.5f), sw, StrokeCap.Round)
            drawLine(color, pt(3.5f, 12f), pt(20.5f, 12f), sw, StrokeCap.Round)
            // Arrowheads
            drawPath(Path().apply { moveTo(9.5f * u, 6f * u); lineTo(12f * u, 3.5f * u); lineTo(14.5f * u, 6f * u) }, color, style = stroke)
            drawPath(Path().apply { moveTo(9.5f * u, 18f * u); lineTo(12f * u, 20.5f * u); lineTo(14.5f * u, 18f * u) }, color, style = stroke)
            drawPath(Path().apply { moveTo(6f * u, 9.5f * u); lineTo(3.5f * u, 12f * u); lineTo(6f * u, 14.5f * u) }, color, style = stroke)
            drawPath(Path().apply { moveTo(18f * u, 9.5f * u); lineTo(20.5f * u, 12f * u); lineTo(18f * u, 14.5f * u) }, color, style = stroke)
        }

        StudioIcon.Rotate -> {
            drawArc(
                color = color,
                startAngle = -35f,
                sweepAngle = 290f,
                useCenter = false,
                topLeft = pt(4.5f, 4.5f),
                size = Size(15f * u, 15f * u),
                style = stroke,
            )
            drawPath(
                Path().apply {
                    moveTo(15.6f * u, 4.8f * u)
                    lineTo(18.6f * u, 7.6f * u)
                    lineTo(14.8f * u, 8.6f * u)
                },
                color = color,
                style = stroke,
            )
        }

        StudioIcon.Scale -> {
            drawRoundRect(
                color = color,
                topLeft = pt(4.5f, 11.5f),
                size = Size(8f * u, 8f * u),
                cornerRadius = CornerRadius(1.2f * u),
                style = stroke,
            )
            drawLine(color, pt(12.5f, 11.5f), pt(19f, 5f), sw, StrokeCap.Round)
            drawPath(
                Path().apply {
                    moveTo(14f * u, 5f * u)
                    lineTo(19f * u, 5f * u)
                    lineTo(19f * u, 10f * u)
                },
                color = color,
                style = stroke,
            )
        }

        StudioIcon.Cursor -> {
            drawCircle(color = color, radius = 5.5f * u, center = pt(12f, 12f), style = stroke)
            drawLine(color, pt(12f, 3f), pt(12f, 8.5f), sw, StrokeCap.Round)
            drawLine(color, pt(12f, 15.5f), pt(12f, 21f), sw, StrokeCap.Round)
            drawLine(color, pt(3f, 12f), pt(8.5f, 12f), sw, StrokeCap.Round)
            drawLine(color, pt(15.5f, 12f), pt(21f, 12f), sw, StrokeCap.Round)
            drawCircle(color = color, radius = 1.3f * u, center = pt(12f, 12f), style = Fill)
        }

        StudioIcon.Add -> {
            drawLine(color, pt(12f, 5f), pt(12f, 19f), sw, StrokeCap.Round)
            drawLine(color, pt(5f, 12f), pt(19f, 12f), sw, StrokeCap.Round)
        }

        StudioIcon.Extrude -> {
            // Base face
            drawRoundRect(
                color = color,
                topLeft = pt(5f, 12f),
                size = Size(14f * u, 7f * u),
                cornerRadius = CornerRadius(1f * u),
                style = stroke,
            )
            // Extruded top arrow
            drawLine(color, pt(12f, 12f), pt(12f, 4.5f), sw, StrokeCap.Round)
            drawPath(
                Path().apply {
                    moveTo(8.5f * u, 7.8f * u)
                    lineTo(12f * u, 4.5f * u)
                    lineTo(15.5f * u, 7.8f * u)
                },
                color = color,
                style = stroke,
            )
        }

        StudioIcon.Bevel -> {
            val path = Path().apply {
                moveTo(5f * u, 19f * u)
                lineTo(5f * u, 11f * u)
                lineTo(11f * u, 5f * u)
                lineTo(19f * u, 5f * u)
                lineTo(19f * u, 19f * u)
                close()
            }
            drawPath(path, color, style = stroke)
            drawLine(color, pt(5f, 11f), pt(19f, 11f), sw * 0.85f, StrokeCap.Round)
        }

        StudioIcon.Sculpt -> {
            drawCircle(color = color, radius = 7.5f * u, center = pt(12f, 12f), style = stroke)
            drawArc(
                color = color,
                startAngle = 200f,
                sweepAngle = 140f,
                useCenter = false,
                topLeft = pt(7.5f, 8.5f),
                size = Size(9f * u, 7f * u),
                style = stroke,
            )
            drawLine(color, pt(9f, 14f), pt(15f, 14f), sw * 0.85f, StrokeCap.Round)
        }

        StudioIcon.Brush -> {
            val handle = Path().apply {
                moveTo(19.5f * u, 4.5f * u)
                lineTo(11.5f * u, 12.5f * u)
            }
            drawPath(handle, color, style = stroke)
            val tip = Path().apply {
                moveTo(11.5f * u, 12.5f * u)
                cubicTo(8.5f * u, 12f * u, 6.2f * u, 14.5f * u, 4.8f * u, 19.2f * u)
                cubicTo(9.5f * u, 17.8f * u, 12f * u, 15.5f * u, 11.5f * u, 12.5f * u)
                close()
            }
            drawPath(tip, color, style = stroke)
        }

        StudioIcon.Undo -> {
            drawPath(
                Path().apply {
                    moveTo(8f * u, 6f * u)
                    lineTo(4.5f * u, 9.5f * u)
                    lineTo(8f * u, 13f * u)
                },
                color,
                style = stroke,
            )
            drawPath(
                Path().apply {
                    moveTo(4.8f * u, 9.5f * u)
                    lineTo(13.5f * u, 9.5f * u)
                    cubicTo(17.5f * u, 9.5f * u, 19.5f * u, 11.8f * u, 19.5f * u, 14.5f * u)
                    cubicTo(19.5f * u, 17.2f * u, 17.5f * u, 19f * u, 13.5f * u, 19f * u)
                    lineTo(9.5f * u, 19f * u)
                },
                color,
                style = stroke,
            )
        }

        StudioIcon.Redo -> {
            drawPath(
                Path().apply {
                    moveTo(16f * u, 6f * u)
                    lineTo(19.5f * u, 9.5f * u)
                    lineTo(16f * u, 13f * u)
                },
                color,
                style = stroke,
            )
            drawPath(
                Path().apply {
                    moveTo(19.2f * u, 9.5f * u)
                    lineTo(10.5f * u, 9.5f * u)
                    cubicTo(6.5f * u, 9.5f * u, 4.5f * u, 11.8f * u, 4.5f * u, 14.5f * u)
                    cubicTo(4.5f * u, 17.2f * u, 6.5f * u, 19f * u, 10.5f * u, 19f * u)
                    lineTo(14.5f * u, 19f * u)
                },
                color,
                style = stroke,
            )
        }

        StudioIcon.Play -> {
            val path = Path().apply {
                moveTo(8f * u, 5.5f * u)
                lineTo(19f * u, 12f * u)
                lineTo(8f * u, 18.5f * u)
                close()
            }
            drawPath(path, color = color, style = Fill)
        }

        StudioIcon.Pause -> {
            drawRoundRect(color, pt(7f, 5.5f), Size(3.6f * u, 13f * u), CornerRadius(1f * u), style = Fill)
            drawRoundRect(color, pt(13.4f, 5.5f), Size(3.6f * u, 13f * u), CornerRadius(1f * u), style = Fill)
        }

        StudioIcon.Stop -> {
            drawRoundRect(color, pt(6.5f, 6.5f), Size(11f * u, 11f * u), CornerRadius(1.5f * u), style = Fill)
        }

        StudioIcon.StepPrev -> {
            drawLine(color, pt(6.5f, 6f), pt(6.5f, 18f), sw * 1.15f, StrokeCap.Round)
            drawPath(
                Path().apply {
                    moveTo(17.5f * u, 6f * u)
                    lineTo(9.5f * u, 12f * u)
                    lineTo(17.5f * u, 18f * u)
                    close()
                },
                color = color,
                style = Fill,
            )
        }

        StudioIcon.StepNext -> {
            drawLine(color, pt(17.5f, 6f), pt(17.5f, 18f), sw * 1.15f, StrokeCap.Round)
            drawPath(
                Path().apply {
                    moveTo(6.5f * u, 6f * u)
                    lineTo(14.5f * u, 12f * u)
                    lineTo(6.5f * u, 18f * u)
                    close()
                },
                color = color,
                style = Fill,
            )
        }

        StudioIcon.JumpStart -> {
            drawLine(color, pt(5f, 6f), pt(5f, 18f), sw * 1.15f, StrokeCap.Round)
            drawPath(
                Path().apply {
                    moveTo(13f * u, 6.5f * u)
                    lineTo(7.5f * u, 12f * u)
                    lineTo(13f * u, 17.5f * u)
                    close()
                },
                color = color,
                style = Fill,
            )
            drawPath(
                Path().apply {
                    moveTo(19f * u, 6.5f * u)
                    lineTo(13.5f * u, 12f * u)
                    lineTo(19f * u, 17.5f * u)
                    close()
                },
                color = color,
                style = Fill,
            )
        }

        StudioIcon.JumpEnd -> {
            drawLine(color, pt(19f, 6f), pt(19f, 18f), sw * 1.15f, StrokeCap.Round)
            drawPath(
                Path().apply {
                    moveTo(5f * u, 6.5f * u)
                    lineTo(10.5f * u, 12f * u)
                    lineTo(5f * u, 17.5f * u)
                    close()
                },
                color = color,
                style = Fill,
            )
            drawPath(
                Path().apply {
                    moveTo(11f * u, 6.5f * u)
                    lineTo(16.5f * u, 12f * u)
                    lineTo(11f * u, 17.5f * u)
                    close()
                },
                color = color,
                style = Fill,
            )
        }

        StudioIcon.Keyframe -> {
            val diamond = Path().apply {
                moveTo(12f * u, 4.5f * u)
                lineTo(19.5f * u, 12f * u)
                lineTo(12f * u, 19.5f * u)
                lineTo(4.5f * u, 12f * u)
                close()
            }
            drawPath(diamond, color = color, style = stroke)
            drawCircle(color = color, radius = 2f * u, center = pt(12f, 12f), style = Fill)
        }

        StudioIcon.AutoKey -> {
            drawCircle(color = color, radius = 7.2f * u, center = pt(12f, 12f), style = stroke)
            drawCircle(color = color, radius = 3.6f * u, center = pt(12f, 12f), style = Fill)
        }

        StudioIcon.Outliner -> {
            drawLine(color, pt(5f, 6.5f), pt(19f, 6.5f), sw, StrokeCap.Round)
            drawLine(color, pt(9f, 12f), pt(19f, 12f), sw, StrokeCap.Round)
            drawLine(color, pt(9f, 17.5f), pt(19f, 17.5f), sw, StrokeCap.Round)
            drawLine(color, pt(6f, 6.5f), pt(6f, 17.5f), sw * 0.9f, StrokeCap.Round)
            drawLine(color, pt(6f, 12f), pt(8f, 12f), sw * 0.9f, StrokeCap.Round)
            drawLine(color, pt(6f, 17.5f), pt(8f, 17.5f), sw * 0.9f, StrokeCap.Round)
        }

        StudioIcon.Inspector -> {
            // Sliders icon
            drawLine(color, pt(4.5f, 7f), pt(19.5f, 7f), sw, StrokeCap.Round)
            drawLine(color, pt(4.5f, 12f), pt(19.5f, 12f), sw, StrokeCap.Round)
            drawLine(color, pt(4.5f, 17f), pt(19.5f, 17f), sw, StrokeCap.Round)
            drawCircle(color, 2f * u, pt(9f, 7f), style = Fill)
            drawCircle(color, 2f * u, pt(15.5f, 12f), style = Fill)
            drawCircle(color, 2f * u, pt(11f, 17f), style = Fill)
        }

        StudioIcon.Sparkle -> {
            val star = Path().apply {
                moveTo(12f * u, 3.5f * u)
                quadraticTo(12.6f * u, 11.4f * u, 20.5f * u, 12f * u)
                quadraticTo(12.6f * u, 12.6f * u, 12f * u, 20.5f * u)
                quadraticTo(11.4f * u, 12.6f * u, 3.5f * u, 12f * u)
                quadraticTo(11.4f * u, 11.4f * u, 12f * u, 3.5f * u)
                close()
            }
            drawPath(star, color = color, style = stroke)
            drawCircle(color = color, radius = 1.1f * u, center = pt(18.5f, 6f), style = Fill)
        }

        StudioIcon.Server -> {
            drawRoundRect(color, pt(4f, 4.5f), Size(16f * u, 6f * u), CornerRadius(1.5f * u), style = stroke)
            drawRoundRect(color, pt(4f, 13.5f), Size(16f * u, 6f * u), CornerRadius(1.5f * u), style = stroke)
            drawCircle(color, 1.1f * u, pt(7.5f, 7.5f), style = Fill)
            drawCircle(color, 1.1f * u, pt(7.5f, 16.5f), style = Fill)
            drawLine(color, pt(11f, 7.5f), pt(17f, 7.5f), sw * 0.9f, StrokeCap.Round)
            drawLine(color, pt(11f, 16.5f), pt(17f, 16.5f), sw * 0.9f, StrokeCap.Round)
        }

        StudioIcon.Render -> {
            // Clapperboard / film frame
            drawRoundRect(color, pt(3.5f, 6f), Size(17f * u, 12.5f * u), CornerRadius(1.8f * u), style = stroke)
            drawLine(color, pt(3.5f, 10f), pt(20.5f, 10f), sw * 0.9f, StrokeCap.Round)
            drawLine(color, pt(8f, 6f), pt(6.2f, 10f), sw * 0.9f, StrokeCap.Round)
            drawLine(color, pt(13f, 6f), pt(11.2f, 10f), sw * 0.9f, StrokeCap.Round)
            drawLine(color, pt(18f, 6f), pt(16.2f, 10f), sw * 0.9f, StrokeCap.Round)
            drawPath(
                Path().apply {
                    moveTo(10.5f * u, 12f * u)
                    lineTo(15f * u, 14.3f * u)
                    lineTo(10.5f * u, 16.6f * u)
                    close()
                },
                color = color,
                style = Fill,
            )
        }

        StudioIcon.Camera -> {
            drawRoundRect(color, pt(3.5f, 7f), Size(12.5f * u, 10f * u), CornerRadius(1.8f * u), style = stroke)
            drawPath(
                Path().apply {
                    moveTo(16f * u, 10.2f * u)
                    lineTo(20.5f * u, 7.6f * u)
                    lineTo(20.5f * u, 16.4f * u)
                    lineTo(16f * u, 13.8f * u)
                },
                color = color,
                style = stroke,
            )
        }

        StudioIcon.Light -> {
            drawCircle(color, radius = 3.8f * u, center = pt(12f, 12f), style = stroke)
            drawLine(color, pt(12f, 3.5f), pt(12f, 6f), sw, StrokeCap.Round)
            drawLine(color, pt(12f, 18f), pt(12f, 20.5f), sw, StrokeCap.Round)
            drawLine(color, pt(3.5f, 12f), pt(6f, 12f), sw, StrokeCap.Round)
            drawLine(color, pt(18f, 12f), pt(20.5f, 12f), sw, StrokeCap.Round)
            drawLine(color, pt(6f, 6f), pt(7.8f, 7.8f), sw, StrokeCap.Round)
            drawLine(color, pt(16.2f, 16.2f), pt(18f, 18f), sw, StrokeCap.Round)
            drawLine(color, pt(18f, 6f), pt(16.2f, 7.8f), sw, StrokeCap.Round)
            drawLine(color, pt(7.8f, 16.2f), pt(6f, 18f), sw, StrokeCap.Round)
        }

        StudioIcon.Eye -> {
            val eye = Path().apply {
                moveTo(3f * u, 12f * u)
                quadraticTo(12f * u, 4.2f * u, 21f * u, 12f * u)
                quadraticTo(12f * u, 19.8f * u, 3f * u, 12f * u)
                close()
            }
            drawPath(eye, color, style = stroke)
            drawCircle(color, 2.5f * u, pt(12f, 12f), style = stroke)
        }

        StudioIcon.EyeOff -> {
            val eye = Path().apply {
                moveTo(3f * u, 12f * u)
                quadraticTo(12f * u, 4.2f * u, 21f * u, 12f * u)
                quadraticTo(12f * u, 19.8f * u, 3f * u, 12f * u)
                close()
            }
            drawPath(eye, color, style = stroke)
            drawLine(color, pt(4.5f, 19.5f), pt(19.5f, 4.5f), sw, StrokeCap.Round)
        }

        StudioIcon.Collapse -> {
            drawPath(
                Path().apply {
                    moveTo(6.5f * u, 14.5f * u)
                    lineTo(12f * u, 9f * u)
                    lineTo(17.5f * u, 14.5f * u)
                },
                color = color,
                style = stroke,
            )
        }

        StudioIcon.Expand -> {
            drawPath(
                Path().apply {
                    moveTo(6.5f * u, 9.5f * u)
                    lineTo(12f * u, 15f * u)
                    lineTo(17.5f * u, 9.5f * u)
                },
                color = color,
                style = stroke,
            )
        }

        StudioIcon.Copy -> {
            drawRoundRect(color, pt(8.5f, 8.5f), Size(11f * u, 11.5f * u), CornerRadius(1.5f * u), style = stroke)
            drawPath(
                Path().apply {
                    moveTo(15.5f * u, 8.5f * u)
                    lineTo(15.5f * u, 5.5f * u)
                    lineTo(4.5f * u, 5.5f * u)
                    lineTo(4.5f * u, 16.5f * u)
                    lineTo(8.5f * u, 16.5f * u)
                },
                color = color,
                style = stroke,
            )
        }

        StudioIcon.Refresh -> {
            drawArc(
                color = color,
                startAngle = -60f,
                sweepAngle = 290f,
                useCenter = false,
                topLeft = pt(5f, 5f),
                size = Size(14f * u, 14f * u),
                style = stroke,
            )
            drawPath(
                Path().apply {
                    moveTo(14.5f * u, 3.8f * u)
                    lineTo(16.6f * u, 6.8f * u)
                    lineTo(13.2f * u, 7.8f * u)
                },
                color = color,
                style = stroke,
            )
        }

        StudioIcon.Settings -> {
            drawCircle(color, 3f * u, pt(12f, 12f), style = stroke)
            drawCircle(color, 6.6f * u, pt(12f, 12f), style = stroke)
            for (i in 0 until 8) {
                val angleRad = i * Math.PI / 4.0
                val x1 = 12f + (6.6f * kotlin.math.cos(angleRad)).toFloat()
                val y1 = 12f + (6.6f * kotlin.math.sin(angleRad)).toFloat()
                val x2 = 12f + (9.2f * kotlin.math.cos(angleRad)).toFloat()
                val y2 = 12f + (9.2f * kotlin.math.sin(angleRad)).toFloat()
                drawLine(color, pt(x1, y1), pt(x2, y2), sw * 1.15f, StrokeCap.Round)
            }
        }

        StudioIcon.Close -> {
            drawLine(color, pt(6.5f, 6.5f), pt(17.5f, 17.5f), sw, StrokeCap.Round)
            drawLine(color, pt(17.5f, 6.5f), pt(6.5f, 17.5f), sw, StrokeCap.Round)
        }

        StudioIcon.Check -> {
            drawPath(
                Path().apply {
                    moveTo(5.5f * u, 12.5f * u)
                    lineTo(10f * u, 17f * u)
                    lineTo(18.8f * u, 7.2f * u)
                },
                color = color,
                style = stroke,
            )
        }

        StudioIcon.Warning -> {
            val tri = Path().apply {
                moveTo(12f * u, 4f * u)
                lineTo(20.5f * u, 19f * u)
                lineTo(3.5f * u, 19f * u)
                close()
            }
            drawPath(tri, color = color, style = stroke)
            drawLine(color, pt(12f, 9.5f), pt(12f, 14f), sw, StrokeCap.Round)
            drawCircle(color, 1.0f * u, pt(12f, 16.6f), style = Fill)
        }
    }
}
