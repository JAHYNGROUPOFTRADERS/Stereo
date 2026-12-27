package com.gungun.music.domain.playback

import com.gungun.music.domain.model.RepeatMode
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** Describes whether and when to fade out the current track before transitioning. */
data class CrossfadePlan(
    val enabled: Boolean,
    val fadeDurationMs: Long,
    val triggerAtMs: Long,
    val reason: String
)

/** Action chosen when the current track reaches end-of-stream or crossfade trigger. */
sealed class TransitionDecision {
    data object StayOnCurrentRepeatOne : TransitionDecision()
    data class AdvanceToIndex(val nextIndex: Int, val gapless: Boolean) : TransitionDecision()
    data object StopAtEndOfQueue : TransitionDecision()
}

/**
 * Pure-JVM gapless & crossfade transition logic so playback rules are exhaustively
 * unit-tested without an Android runtime or ExoPlayer instance.
 */
object PlaybackTransitionLogic {
    const val MIN_CROSSFADE_SECONDS = 0
    const val MAX_CROSSFADE_SECONDS = 12
    const val MIN_TRACK_PADDING_MS = 2_000L
    const val NON_GAPLESS_BOUNDARY_PAUSE_MS = 350L

    fun clampCrossfadeSeconds(seconds: Int): Int =
        seconds.coerceIn(MIN_CROSSFADE_SECONDS, MAX_CROSSFADE_SECONDS)

    /**
     * Computes a safe crossfade trigger point for [durationMs].
     * Automatically disables crossfade for very short tracks (`duration < 2 * fade + 2s`),
     * repeat-one loops, or when there is no next track.
     */
    fun computeCrossfadePlan(
        crossfadeSeconds: Int,
        durationMs: Long,
        hasNextTrack: Boolean,
        repeatMode: RepeatMode
    ): CrossfadePlan {
        val clamped = clampCrossfadeSeconds(crossfadeSeconds)
        if (clamped == 0) {
            return CrossfadePlan(false, 0L, Long.MAX_VALUE, "disabled")
        }
        if (repeatMode == RepeatMode.ONE) {
            return CrossfadePlan(false, 0L, Long.MAX_VALUE, "repeat_one")
        }
        if (!hasNextTrack) {
            return CrossfadePlan(false, 0L, Long.MAX_VALUE, "end_of_queue")
        }
        val fadeMs = clamped * 1_000L
        val minRequiredDuration = fadeMs * 2L + MIN_TRACK_PADDING_MS
        if (durationMs < minRequiredDuration) {
            return CrossfadePlan(false, 0L, Long.MAX_VALUE, "track_too_short")
        }
        return CrossfadePlan(
            enabled = true,
            fadeDurationMs = fadeMs,
            triggerAtMs = (durationMs - fadeMs).coerceAtLeast(0L),
            reason = "active"
        )
    }

    /** Equal-power cosine/sine curve for smooth, click-free fade-out and fade-in ramps. */
    fun computeVolume(progress: Float, fadeOut: Boolean): Float {
        val p = progress.coerceIn(0f, 1f).toDouble()
        val value = if (fadeOut) cos(p * PI / 2.0) else sin(p * PI / 2.0)
        return value.toFloat().coerceIn(0f, 1f)
    }

    /** Computes the next queue transition respecting repeat mode and gapless setting. */
    fun resolveTransition(
        currentIndex: Int,
        queueSize: Int,
        repeatMode: RepeatMode,
        gaplessEnabled: Boolean
    ): TransitionDecision {
        if (queueSize <= 0 || currentIndex !in 0 until queueSize) {
            return TransitionDecision.StopAtEndOfQueue
        }
        return when (repeatMode) {
            RepeatMode.ONE -> TransitionDecision.StayOnCurrentRepeatOne
            RepeatMode.ALL -> {
                val next = if (currentIndex + 1 < queueSize) currentIndex + 1 else 0
                TransitionDecision.AdvanceToIndex(next, gapless = gaplessEnabled)
            }
            RepeatMode.OFF -> {
                val next = currentIndex + 1
                if (next < queueSize) {
                    TransitionDecision.AdvanceToIndex(next, gapless = gaplessEnabled)
                } else {
                    TransitionDecision.StopAtEndOfQueue
                }
            }
        }
    }

    /** Returns true when ExoPlayer can hold the full queue natively for true gapless playback. */
    fun canUseNativeQueue(queueHasOnlineTracks: Boolean): Boolean = !queueHasOnlineTracks
}
