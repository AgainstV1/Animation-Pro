package com.animationpro.core.model

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class PlaybackStateHolderTest {

    @Test
    fun initialStateClampsFrameAndComputesSeconds() {
        val holder = PlaybackStateHolder(initialFrame = 250, initialFrameRange = 1..120, initialFps = 30)
        assertThat(holder.playheadFrame.value).isEqualTo(120)
        assertThat(holder.playheadSec.value).isWithin(1e-6).of(119.0 / 30.0)
        assertThat(holder.isPlaying.value).isFalse()
    }

    @Test
    fun stepNextAndPrevClampOrLoopCorrectly() {
        val holder = PlaybackStateHolder(initialFrame = 1, initialFrameRange = 1..3, initialFps = 24)
        holder.stepPrev(loop = false)
        assertThat(holder.playheadFrame.value).isEqualTo(1)

        holder.stepPrev(loop = true)
        assertThat(holder.playheadFrame.value).isEqualTo(3)

        holder.stepNext(loop = false)
        assertThat(holder.playheadFrame.value).isEqualTo(3)

        holder.stepNext(loop = true)
        assertThat(holder.playheadFrame.value).isEqualTo(1)
    }

    @Test
    fun playPauseStopAndTickWorkAsExpected() {
        val holder = PlaybackStateHolder(initialFrame = 1, initialFrameRange = 1..3, initialFps = 30)
        assertThat(holder.tick(loop = false)).isFalse()

        holder.play()
        assertThat(holder.isPlaying.value).isTrue()
        assertThat(holder.tick(loop = false)).isTrue()
        assertThat(holder.playheadFrame.value).isEqualTo(2)
        assertThat(holder.tick(loop = false)).isTrue()
        assertThat(holder.playheadFrame.value).isEqualTo(3)
        // Reaches end with loop=false -> stops playing
        assertThat(holder.tick(loop = false)).isFalse()
        assertThat(holder.isPlaying.value).isFalse()

        holder.play()
        assertThat(holder.tick(loop = true)).isTrue()
        assertThat(holder.playheadFrame.value).isEqualTo(1)

        holder.seekTo(2)
        holder.stop()
        assertThat(holder.isPlaying.value).isFalse()
        assertThat(holder.playheadFrame.value).isEqualTo(1)
    }

    @Test
    fun setFrameRangeAndFpsReclampAndRecalculateSeconds() {
        val holder = PlaybackStateHolder(initialFrame = 100, initialFrameRange = 1..120, initialFps = 25)
        holder.setFrameRange(10..50)
        assertThat(holder.playheadFrame.value).isEqualTo(50)
        assertThat(holder.playheadSec.value).isWithin(1e-6).of(40.0 / 25.0)

        holder.setFps(20)
        assertThat(holder.playheadSec.value).isWithin(1e-6).of(40.0 / 20.0)
    }
}
