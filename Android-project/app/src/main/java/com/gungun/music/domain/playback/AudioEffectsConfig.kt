package com.gungun.music.domain.playback

/** Bounded, safe configuration for Stereo's real Media3 / AudioEffect controls. */
data class AudioEffectsConfig(
    val equalizerEnabled: Boolean = false,
    val bandGainsMb: List<Short> = emptyList(),
    val loudnessGainMb: Int = 0,
    val speed: Float = 1.0f,
    val pitch: Float = 1.0f,
    val skipSilenceEnabled: Boolean = false
) {
    fun normalized(): AudioEffectsConfig = copy(
        bandGainsMb = bandGainsMb.map { it.coerceIn(MIN_BAND_GAIN_MB, MAX_BAND_GAIN_MB) },
        loudnessGainMb = loudnessGainMb.coerceIn(MIN_LOUDNESS_GAIN_MB, MAX_LOUDNESS_GAIN_MB),
        speed = speed.coerceIn(MIN_SPEED, MAX_SPEED),
        pitch = pitch.coerceIn(MIN_PITCH, MAX_PITCH)
    )

    companion object {
        const val MIN_BAND_GAIN_MB: Short = -1500
        const val MAX_BAND_GAIN_MB: Short = 1500
        const val MIN_LOUDNESS_GAIN_MB = 0
        const val MAX_LOUDNESS_GAIN_MB = 1000
        const val MIN_SPEED = 0.5f
        const val MAX_SPEED = 2.0f
        const val MIN_PITCH = 0.5f
        const val MAX_PITCH = 2.0f
    }
}
