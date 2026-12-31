package com.animationpro.core.model

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Isolated Single Source of Truth for high-frequency timeline playback state.
 *
 * Kept strictly separate from [StudioUiState] so only the timeline playhead needle,
 * timecode readout, and active transport buttons recompose during 24/30/60fps playback.
 */
class PlaybackStateHolder(
    initialFrame: Int = 1,
    initialFrameRange: IntRange = 1..120,
    initialFps: Int = 30,
) {
    init {
        require(!initialFrameRange.isEmpty()) { "initialFrameRange must not be empty" }
        require(initialFps in 1..240) { "initialFps must be in 1..240, got $initialFps" }
    }

    private val _frameRange = MutableStateFlow(initialFrameRange)
    val frameRange: StateFlow<IntRange> = _frameRange.asStateFlow()

    private val _fps = MutableStateFlow(initialFps)
    val fps: StateFlow<Int> = _fps.asStateFlow()

    private val clampedInitial = initialFrame.coerceIn(initialFrameRange.first, initialFrameRange.last)

    private val _playheadFrame = MutableStateFlow(clampedInitial)
    val playheadFrame: StateFlow<Int> = _playheadFrame.asStateFlow()

    private val _playheadSec = MutableStateFlow(computeSeconds(clampedInitial, initialFrameRange.first, initialFps))
    val playheadSec: StateFlow<Double> = _playheadSec.asStateFlow()

    private val _isPlaying = MutableStateFlow(false)
    val isPlaying: StateFlow<Boolean> = _isPlaying.asStateFlow()

    /** Seek playhead to [frame], clamped to the active [frameRange]. */
    fun seekTo(frame: Int) {
        val range = _frameRange.value
        val clamped = frame.coerceIn(range.first, range.last)
        _playheadFrame.value = clamped
        _playheadSec.value = computeSeconds(clamped, range.first, _fps.value)
    }

    /** Advance playhead by 1 frame. Wraps to start if [loop] is true, else clamps at end. */
    fun stepNext(loop: Boolean = false) {
        val range = _frameRange.value
        val next = _playheadFrame.value + 1
        when {
            next <= range.last -> seekTo(next)
            loop -> seekTo(range.first)
            else -> seekTo(range.last)
        }
    }

    /** Move playhead back by 1 frame. Wraps to end if [loop] is true, else clamps at start. */
    fun stepPrev(loop: Boolean = false) {
        val range = _frameRange.value
        val prev = _playheadFrame.value - 1
        when {
            prev >= range.first -> seekTo(prev)
            loop -> seekTo(range.last)
            else -> seekTo(range.first)
        }
    }

    fun jumpStart() {
        seekTo(_frameRange.value.first)
    }

    fun jumpEnd() {
        seekTo(_frameRange.value.last)
    }

    fun play() {
        _isPlaying.value = true
    }

    fun pause() {
        _isPlaying.value = false
    }

    /** Pause playback and reset playhead to the start of [frameRange]. */
    fun stop() {
        _isPlaying.value = false
        jumpStart()
    }

    fun togglePlayback(): Boolean {
        val next = !_isPlaying.value
        _isPlaying.value = next
        return next
    }

    /** Update the active frame range and re-clamp the current playhead into it. */
    fun setFrameRange(range: IntRange) {
        require(!range.isEmpty()) { "frameRange must not be empty" }
        _frameRange.value = range
        seekTo(_playheadFrame.value)
    }

    /** Update the frames-per-second rate and recalculate [playheadSec]. */
    fun setFps(newFps: Int) {
        require(newFps in 1..240) { "fps must be in 1..240, got $newFps" }
        _fps.value = newFps
        _playheadSec.value = computeSeconds(_playheadFrame.value, _frameRange.value.first, newFps)
    }

    /**
     * Advance one playback frame when [isPlaying] is true.
     * Automatically pauses at the end of [frameRange] when [loop] is false.
     */
    fun tick(loop: Boolean = true): Boolean {
        if (!_isPlaying.value) return false
        val range = _frameRange.value
        val current = _playheadFrame.value
        return if (current < range.last) {
            seekTo(current + 1)
            true
        } else if (loop) {
            seekTo(range.first)
            true
        } else {
            _isPlaying.value = false
            false
        }
    }

    private fun computeSeconds(frame: Int, startFrame: Int, fps: Int): Double =
        (frame - startFrame).toDouble() / fps.toDouble()
}
