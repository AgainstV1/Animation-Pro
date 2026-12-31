package com.animationpro.feature.timeline

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.animationpro.core.designsystem.AnDimens
import com.animationpro.core.designsystem.AnTheme
import com.animationpro.core.designsystem.AnTypography
import com.animationpro.core.designsystem.StudioIcon
import com.animationpro.core.designsystem.StudioIconView
import com.animationpro.core.designsystem.StudioSectionDivider
import com.animationpro.core.model.PlaybackStateHolder
import kotlin.math.roundToInt

/**
 * Collapsible Timeline, Dopesheet, and Transport bar.
 *
 * PERFORMANCE INVARIANT:
 * This composable is the ONLY consumer of [PlaybackStateHolder]'s high-frequency `StateFlow`s
 * (`playheadFrame`, `playheadSec`, `isPlaying`, `frameRange`, `fps`). Playback ticks and ruler
 * scrubbing will never recompose the top bar, tool rail, viewport HUD, outliner, or inspector.
 */
@Composable
fun TimelinePanel(
    playbackState: PlaybackStateHolder,
    expanded: Boolean,
    autoKeyEnabled: Boolean,
    keyframeFrames: Set<Int>,
    selectedObjectName: String?,
    onToggleExpanded: () -> Unit,
    onToggleAutoKey: () -> Unit,
    onInsertKeyframe: (frame: Int) -> Unit,
    onJumpPrevKeyframe: (currentFrame: Int) -> Unit,
    onJumpNextKeyframe: (currentFrame: Int) -> Unit,
    onScrubFrame: (frame: Int) -> Unit,
    onPlayPauseChanged: (playing: Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = AnTheme.colors
    // Isolated high-frequency collection strictly scoped to TimelinePanel
    val playheadFrame by playbackState.playheadFrame.collectAsState()
    val isPlaying by playbackState.isPlaying.collectAsState()
    val frameRange by playbackState.frameRange.collectAsState()
    val fps by playbackState.fps.collectAsState()

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(colors.bgPanel),
    ) {
        // Transport & timecode bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = AnDimens.TouchTargetMin)
                .background(colors.bgPanelHeader)
                .padding(horizontal = AnDimens.SpaceSm),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            TransportIconButton(
                icon = if (expanded) StudioIcon.Expand else StudioIcon.Collapse,
                contentDescription = if (expanded) "Collapse Timeline" else "Expand Timeline",
                onClick = onToggleExpanded,
            )

            TransportIconButton(
                icon = StudioIcon.JumpStart,
                contentDescription = "Jump to Start",
                onClick = {
                    playbackState.jumpStart()
                    onScrubFrame(playbackState.playheadFrame.value)
                },
            )
            TransportIconButton(
                icon = StudioIcon.StepPrev,
                contentDescription = "Previous Keyframe",
                onClick = { onJumpPrevKeyframe(playheadFrame) },
            )
            TransportIconButton(
                icon = if (isPlaying) StudioIcon.Pause else StudioIcon.Play,
                tint = if (isPlaying) colors.selectionActive else colors.textPrimary,
                backgroundColor = if (isPlaying) colors.selectionActive.copy(alpha = 0.2f) else colors.bgControl,
                contentDescription = if (isPlaying) "Pause" else "Play",
                onClick = {
                    val nowPlaying = playbackState.togglePlayback()
                    onPlayPauseChanged(nowPlaying)
                },
            )
            TransportIconButton(
                icon = StudioIcon.StepNext,
                contentDescription = "Next Keyframe",
                onClick = { onJumpNextKeyframe(playheadFrame) },
            )
            TransportIconButton(
                icon = StudioIcon.JumpEnd,
                contentDescription = "Jump to End",
                onClick = {
                    playbackState.jumpEnd()
                    onScrubFrame(playbackState.playheadFrame.value)
                },
            )
            TransportIconButton(
                icon = StudioIcon.Stop,
                contentDescription = "Stop Playback",
                onClick = {
                    playbackState.stop()
                    onPlayPauseChanged(false)
                    onScrubFrame(playbackState.playheadFrame.value)
                },
            )

            Spacer(modifier = Modifier.width(AnDimens.SpaceSm))

            TransportIconButton(
                icon = StudioIcon.AutoKey,
                tint = if (autoKeyEnabled) colors.danger else colors.textSecondary,
                backgroundColor = if (autoKeyEnabled) colors.danger.copy(alpha = 0.18f) else Color.Transparent,
                contentDescription = "Toggle Auto-Key",
                onClick = onToggleAutoKey,
            )
            TransportIconButton(
                icon = StudioIcon.Keyframe,
                tint = colors.selectionActive,
                contentDescription = "Insert Keyframe",
                onClick = { onInsertKeyframe(playheadFrame) },
            )

            Spacer(modifier = Modifier.weight(1f))

            // Monospace tabular timecode & frame readout
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(AnDimens.RadiusMd))
                    .background(colors.bgPanelDeep)
                    .border(AnDimens.Hairline, colors.border, RoundedCornerShape(AnDimens.RadiusMd))
                    .padding(horizontal = AnDimens.SpaceMd, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(AnDimens.SpaceMd),
            ) {
                Text(
                    text = AnTypography.formatSmpteTimecode(playheadFrame, fps),
                    color = colors.textPrimary,
                    style = AnTypography.Timecode,
                    maxLines = 1,
                )
                Text(
                    text = AnTypography.formatFrameReadout(playheadFrame, frameRange.last),
                    color = colors.selectionActive,
                    style = AnTypography.TimecodeCompact,
                    maxLines = 1,
                )
                Text(
                    text = "$fps fps",
                    color = colors.textTertiary,
                    style = AnTypography.TimecodeCompact,
                    maxLines = 1,
                )
            }
        }

        if (expanded) {
            StudioSectionDivider()
            Row(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
            ) {
                // Track label column
                Column(
                    modifier = Modifier
                        .width(140.dp)
                        .fillMaxSize()
                        .background(colors.bgPanelDeep)
                        .padding(AnDimens.SpaceSm),
                    verticalArrangement = Arrangement.spacedBy(AnDimens.SpaceSm),
                ) {
                    Text(
                        text = "DOPESHEET",
                        color = colors.textTertiary,
                        style = AnTypography.Badge,
                    )
                    Text(
                        text = selectedObjectName ?: "Scene Summary",
                        color = colors.textPrimary,
                        style = AnTypography.Caption,
                        maxLines = 1,
                    )
                    Text(
                        text = "Location / Rot / Scale",
                        color = colors.textSecondary,
                        style = AnTypography.Caption,
                        maxLines = 1,
                    )
                }

                StudioSectionDivider(vertical = true)

                // Interactive scrubbable frame ruler & keyframe diamond lane
                TimelineScrubTrack(
                    currentFrame = playheadFrame,
                    frameRange = frameRange,
                    keyframeFrames = keyframeFrames,
                    onSeek = { frame ->
                        playbackState.seekTo(frame)
                        onScrubFrame(frame)
                    },
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxSize(),
                )
            }
        }
    }
}

@Composable
private fun TimelineScrubTrack(
    currentFrame: Int,
    frameRange: IntRange,
    keyframeFrames: Set<Int>,
    onSeek: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = AnTheme.colors
    val latestRange by rememberUpdatedState(frameRange)
    val latestOnSeek by rememberUpdatedState(onSeek)

    fun xToFrame(x: Float, width: Float): Int {
        if (width <= 1f) return latestRange.first
        val span = (latestRange.last - latestRange.first).coerceAtLeast(1)
        val fraction = (x / width).coerceIn(0f, 1f)
        return latestRange.first + (fraction * span).roundToInt()
    }

    Box(
        modifier = modifier
            .background(colors.bgMonitorSurround)
            .pointerInput(Unit) {
                detectTapGestures { offset ->
                    latestOnSeek(xToFrame(offset.x, size.width.toFloat()))
                }
            }
            .pointerInput(Unit) {
                detectHorizontalDragGestures { change, _ ->
                    change.consume()
                    latestOnSeek(xToFrame(change.position.x, size.width.toFloat()))
                }
            },
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            val span = (frameRange.last - frameRange.first).coerceAtLeast(1)
            val rulerHeight = 28.dp.toPx()

            // Ruler background strip
            drawRect(
                color = colors.bgPanelDeep,
                topLeft = Offset.Zero,
                size = androidx.compose.ui.geometry.Size(w, rulerHeight),
            )
            drawLine(
                color = colors.border,
                start = Offset(0f, rulerHeight),
                end = Offset(w, rulerHeight),
                strokeWidth = 1.dp.toPx(),
            )

            // Tick marks
            val majorStep = when {
                span <= 60 -> 5
                span <= 180 -> 10
                span <= 600 -> 25
                else -> 50
            }
            for (f in frameRange.first..frameRange.last) {
                val x = ((f - frameRange.first).toFloat() / span) * w
                val isMajor = (f - frameRange.first) % majorStep == 0
                val tickTop = if (isMajor) rulerHeight * 0.35f else rulerHeight * 0.65f
                drawLine(
                    color = if (isMajor) colors.textSecondary else colors.border,
                    start = Offset(x, tickTop),
                    end = Offset(x, rulerHeight),
                    strokeWidth = if (isMajor) 1.2.dp.toPx() else 0.8.dp.toPx(),
                )
            }

            // Track lane guide lines
            val laneY = rulerHeight + (h - rulerHeight) * 0.5f
            drawLine(
                color = colors.border.copy(alpha = 0.5f),
                start = Offset(0f, laneY),
                end = Offset(w, laneY),
                strokeWidth = 1.dp.toPx(),
            )

            // Keyframe diamonds
            val diamondR = 5.5.dp.toPx()
            for (kf in keyframeFrames) {
                if (kf in frameRange) {
                    val x = ((kf - frameRange.first).toFloat() / span) * w
                    val path = Path().apply {
                        moveTo(x, laneY - diamondR)
                        lineTo(x + diamondR, laneY)
                        lineTo(x, laneY + diamondR)
                        lineTo(x - diamondR, laneY)
                        close()
                    }
                    drawPath(
                        path = path,
                        color = if (kf == currentFrame) colors.textPrimary else colors.selectionActive,
                    )
                }
            }

            // Active playhead needle
            val needleX = (((currentFrame - frameRange.first).toFloat() / span).coerceIn(0f, 1f)) * w
            drawLine(
                color = colors.accentBlue,
                start = Offset(needleX, 0f),
                end = Offset(needleX, h),
                strokeWidth = 2.dp.toPx(),
            )
            // Playhead cap triangle
            val cap = Path().apply {
                moveTo(needleX - 6.dp.toPx(), 0f)
                lineTo(needleX + 6.dp.toPx(), 0f)
                lineTo(needleX + 6.dp.toPx(), 8.dp.toPx())
                lineTo(needleX, 14.dp.toPx())
                lineTo(needleX - 6.dp.toPx(), 8.dp.toPx())
                close()
            }
            drawPath(path = cap, color = colors.accentBlue)
        }
    }
}

@Composable
private fun TransportIconButton(
    icon: StudioIcon,
    contentDescription: String,
    onClick: () -> Unit,
    tint: Color = AnTheme.colors.textPrimary,
    backgroundColor: Color = Color.Transparent,
) {
    Box(
        modifier = Modifier
            .size(AnDimens.TouchTargetMin)
            .padding(2.dp)
            .clip(RoundedCornerShape(AnDimens.RadiusMd))
            .background(backgroundColor)
            .clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        StudioIconView(
            icon = icon,
            tint = tint,
            size = 18.dp,
            contentDescription = contentDescription,
        )
    }
}
