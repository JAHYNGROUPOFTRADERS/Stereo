package com.gungun.music.domain.playback

import com.gungun.music.domain.model.RepeatMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackTransitionLogicTest {

    @Test
    fun crossfadeDisabled_whenZeroSeconds() {
        val plan = PlaybackTransitionLogic.computeCrossfadePlan(
            crossfadeSeconds = 0,
            durationMs = 180_000L,
            hasNextTrack = true,
            repeatMode = RepeatMode.OFF
        )
        assertFalse(plan.enabled)
        assertEquals("disabled", plan.reason)
    }

    @Test
    fun crossfadeDisabled_onShortTrack() {
        // 6s fade requires >= 14s (2 * 6s + 2s padding)
        val plan = PlaybackTransitionLogic.computeCrossfadePlan(
            crossfadeSeconds = 6,
            durationMs = 10_000L,
            hasNextTrack = true,
            repeatMode = RepeatMode.OFF
        )
        assertFalse(plan.enabled)
        assertEquals("track_too_short", plan.reason)
    }

    @Test
    fun crossfadeActive_onLongTrackWithNext() {
        val plan = PlaybackTransitionLogic.computeCrossfadePlan(
            crossfadeSeconds = 5,
            durationMs = 180_000L,
            hasNextTrack = true,
            repeatMode = RepeatMode.OFF
        )
        assertTrue(plan.enabled)
        assertEquals(5_000L, plan.fadeDurationMs)
        assertEquals(175_000L, plan.triggerAtMs)
        assertEquals("active", plan.reason)
    }

    @Test
    fun crossfadeDisabled_forRepeatOneOrEndOfQueue() {
        val repeatOne = PlaybackTransitionLogic.computeCrossfadePlan(5, 180_000L, true, RepeatMode.ONE)
        assertFalse(repeatOne.enabled)
        assertEquals("repeat_one", repeatOne.reason)

        val endOfQueue = PlaybackTransitionLogic.computeCrossfadePlan(5, 180_000L, false, RepeatMode.OFF)
        assertFalse(endOfQueue.enabled)
        assertEquals("end_of_queue", endOfQueue.reason)
    }

    @Test
    fun crossfadeVolumeCurve_isSmoothAndBounded() {
        assertEquals(1f, PlaybackTransitionLogic.computeVolume(0f, fadeOut = true), 0.001f)
        assertEquals(0f, PlaybackTransitionLogic.computeVolume(1f, fadeOut = true), 0.001f)
        assertEquals(0f, PlaybackTransitionLogic.computeVolume(0f, fadeOut = false), 0.001f)
        assertEquals(1f, PlaybackTransitionLogic.computeVolume(1f, fadeOut = false), 0.001f)
        // Equal-power midpoint: cos(pi/4) == sin(pi/4) ~= 0.7071
        assertEquals(0.707f, PlaybackTransitionLogic.computeVolume(0.5f, fadeOut = true), 0.01f)
        assertEquals(0.707f, PlaybackTransitionLogic.computeVolume(0.5f, fadeOut = false), 0.01f)
    }

    @Test
    fun clampCrossfadeSeconds_keepsValidRange() {
        assertEquals(0, PlaybackTransitionLogic.clampCrossfadeSeconds(-5))
        assertEquals(6, PlaybackTransitionLogic.clampCrossfadeSeconds(6))
        assertEquals(12, PlaybackTransitionLogic.clampCrossfadeSeconds(99))
    }

    @Test
    fun resolveTransition_respectsRepeatAndGapless() {
        assertEquals(
            TransitionDecision.StayOnCurrentRepeatOne,
            PlaybackTransitionLogic.resolveTransition(0, 3, RepeatMode.ONE, true)
        )
        assertEquals(
            TransitionDecision.AdvanceToIndex(1, gapless = true),
            PlaybackTransitionLogic.resolveTransition(0, 3, RepeatMode.OFF, true)
        )
        assertEquals(
            TransitionDecision.AdvanceToIndex(1, gapless = false),
            PlaybackTransitionLogic.resolveTransition(0, 3, RepeatMode.OFF, false)
        )
        assertEquals(
            TransitionDecision.StopAtEndOfQueue,
            PlaybackTransitionLogic.resolveTransition(2, 3, RepeatMode.OFF, true)
        )
        assertEquals(
            TransitionDecision.AdvanceToIndex(0, gapless = true),
            PlaybackTransitionLogic.resolveTransition(2, 3, RepeatMode.ALL, true)
        )
    }

    @Test
    fun canUseNativeQueue_onlyForLocalQueues() {
        assertTrue(PlaybackTransitionLogic.canUseNativeQueue(queueHasOnlineTracks = false))
        assertFalse(PlaybackTransitionLogic.canUseNativeQueue(queueHasOnlineTracks = true))
    }
}
