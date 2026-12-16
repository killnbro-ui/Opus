package com.opus.music.player

import android.media.audiofx.BassBoost
import android.media.audiofx.Equalizer
import android.media.audiofx.LoudnessEnhancer
import androidx.media3.common.C
import com.opus.music.model.AppSettings

/**
 * Hardware audio-effects controller bound to ExoPlayer's audioSessionId.
 *
 * Follows SimpMusic's defensive Android 15/ColorOS/MIUI pattern: every AudioEffect
 * constructor and setter is wrapped in try/catch(Throwable) so OEM audio HAL errors
 * (e.g. Error -3 on Xiaomi/Oppo) never crash playback.
 */
class AudioEffectsManager {
    companion object {
        val BAND_LABELS = listOf("60Hz", "230Hz", "910Hz", "3.6kHz", "14kHz")

        /** Built-in 5-band presets in millibels (-1200..+1200 = -12dB..+12dB). */
        val PRESETS: LinkedHashMap<String, List<Int>> = linkedMapOf(
            "Flat" to listOf(0, 0, 0, 0, 0),
            "Bass Boost" to listOf(600, 350, 0, 100, 200),
            "Pop" to listOf(-100, 250, 450, 250, -100),
            "Rock" to listOf(450, 200, -150, 300, 500),
            "Vocal" to listOf(-200, 100, 450, 350, 100),
            "Electronic" to listOf(500, 250, 0, 250, 550),
            "Jazz" to listOf(300, 150, -100, 200, 350),
            "Classical" to listOf(350, 150, 0, 250, 400)
        )
    }

    private var sessionId: Int = C.AUDIO_SESSION_ID_UNSET
    private var equalizer: Equalizer? = null
    private var bassBoost: BassBoost? = null
    private var loudnessEnhancer: LoudnessEnhancer? = null
    private var lastSettings: AppSettings? = null

    fun attachSession(newSessionId: Int, settings: AppSettings) {
        lastSettings = settings
        if (newSessionId == C.AUDIO_SESSION_ID_UNSET || newSessionId == 0) return
        if (newSessionId == sessionId && (equalizer != null || loudnessEnhancer != null)) {
            apply(settings)
            return
        }
        release()
        sessionId = newSessionId
        apply(settings)
    }

    fun apply(settings: AppSettings) {
        lastSettings = settings
        val sid = sessionId
        if (sid == C.AUDIO_SESSION_ID_UNSET || sid == 0) return

        // 1. 5-band Equalizer
        try {
            if (settings.eqEnabled) {
                if (equalizer == null) {
                    equalizer = Equalizer(0, sid)
                }
                val eq = equalizer
                if (eq != null) {
                    eq.enabled = true
                    val hwBands = eq.numberOfBands.toInt().coerceAtLeast(1)
                    val range = eq.bandLevelRange
                    val minMb = range[0].toInt()
                    val maxMb = range[1].toInt()
                    val userBands = settings.eqBands
                    for (b in 0 until hwBands) {
                        val mappedIdx = if (hwBands == 1) 0 else ((b * (userBands.size - 1)) / (hwBands - 1)).coerceIn(0, userBands.lastIndex)
                        val level = userBands[mappedIdx].coerceIn(minMb, maxMb).toShort()
                        try {
                            eq.setBandLevel(b.toShort(), level)
                        } catch (_: Throwable) {}
                    }
                }
            } else {
                equalizer?.enabled = false
            }
        } catch (_: Throwable) {
            try { equalizer?.release() } catch (_: Throwable) {}
            equalizer = null
        }

        // 2. Bass Boost
        try {
            val strength = settings.bassBoostStrength.coerceIn(0, 1000)
            if (settings.eqEnabled && strength > 0) {
                if (bassBoost == null) {
                    bassBoost = BassBoost(0, sid)
                }
                bassBoost?.let { bb ->
                    bb.enabled = true
                    if (bb.strengthSupported) {
                        bb.setStrength(strength.toShort())
                    }
                }
            } else {
                bassBoost?.enabled = false
            }
        } catch (_: Throwable) {
            try { bassBoost?.release() } catch (_: Throwable) {}
            bassBoost = null
        }

        // 3. Volume Normalization / Loudness leveling
        try {
            if (settings.volumeNormalization) {
                if (loudnessEnhancer == null) {
                    loudnessEnhancer = LoudnessEnhancer(sid)
                }
                loudnessEnhancer?.let { le ->
                    le.setTargetGain(320) // +3.2 dB gentle consistent loudness floor
                    le.enabled = true
                }
            } else {
                loudnessEnhancer?.enabled = false
            }
        } catch (_: Throwable) {
            try { loudnessEnhancer?.release() } catch (_: Throwable) {}
            loudnessEnhancer = null
        }
    }

    fun release() {
        try { equalizer?.release() } catch (_: Throwable) {}
        try { bassBoost?.release() } catch (_: Throwable) {}
        try { loudnessEnhancer?.release() } catch (_: Throwable) {}
        equalizer = null
        bassBoost = null
        loudnessEnhancer = null
        sessionId = C.AUDIO_SESSION_ID_UNSET
    }
}
