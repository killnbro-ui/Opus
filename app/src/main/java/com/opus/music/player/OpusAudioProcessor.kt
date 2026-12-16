package com.opus.music.player

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import com.opus.music.model.AppSettings
import java.nio.ByteBuffer
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tanh

/**
 * Software DSP AudioProcessor running directly inside ExoPlayer's PCM pipeline:
 *  - Supports BOTH 16-bit PCM (C.ENCODING_PCM_16BIT) and 32-bit Float PCM (C.ENCODING_PCM_FLOAT)
 *  - Fixed 5-band Peaking Biquad Equalizer (60Hz, 230Hz, 910Hz, 3.6kHz, 14kHz, musical Q=0.72)
 *  - Fixed 100Hz Low-Shelf Bass Boost (0..+14 dB)
 *  - Soft-knee Volume Normalization (+3.5 dB makeup gain with smooth tanh limiter)
 */
@OptIn(UnstableApi::class)
class OpusAudioProcessor(
    private val onStatusChanged: (String) -> Unit = {}
) : BaseAudioProcessor() {

    private class BiquadCoeffs(
        val b0: Double,
        val b1: Double,
        val b2: Double,
        val a1: Double,
        val a2: Double
    )

    private class DspSnapshot(
        val enabled: Boolean,
        val slots: Array<BiquadCoeffs?>, // fixed length 6: 0..4 = EQ bands, 5 = Bass Boost
        val makeupGain: Double
    )

    @Volatile private var currentSettings: AppSettings = AppSettings()
    @Volatile private var snapshot: DspSnapshot = DspSnapshot(false, arrayOfNulls(6), 1.0)
    @Volatile private var sampleRate: Int = 48000
    @Volatile private var activeEncoding: Int = C.ENCODING_PCM_16BIT

    // Direct Form II Transposed filter states: [slot 0..5][channel 0..7]
    private val z1 = Array(6) { DoubleArray(8) }
    private val z2 = Array(6) { DoubleArray(8) }

    fun updateSettings(settings: AppSettings) {
        currentSettings = settings
        rebuildSnapshot(sampleRate)
    }

    private fun rebuildSnapshot(sr: Int) {
        val safeSr = sr.coerceAtLeast(8000)
        val s = currentSettings
        val slots = arrayOfNulls<BiquadCoeffs>(6)
        var anyFilter = false

        if (s.eqEnabled) {
            val freqs = doubleArrayOf(60.0, 230.0, 910.0, 3600.0, 14000.0)
            for (i in 0 until 5) {
                val gainDb = (s.eqBands.getOrElse(i) { 0 }.coerceIn(-1200, 1200)) / 100.0
                if (abs(gainDb) >= 0.05 && freqs[i] < safeSr * 0.45) {
                    // Q = 0.72 gives a wide, musical, immediately audible EQ curve
                    slots[i] = peakingBiquad(safeSr.toDouble(), freqs[i], 0.72, gainDb)
                    anyFilter = true
                }
            }
            val bassStrength = s.bassBoostStrength.coerceIn(0, 1000)
            if (bassStrength > 0) {
                val bassDb = (bassStrength / 1000.0) * 14.0
                slots[5] = lowShelfBiquad(safeSr.toDouble(), 100.0, 0.85, bassDb)
                anyFilter = true
            }
        }

        val normGain = if (s.volumeNormalization) 1.496 else 1.0 // +3.5 dB gentle loudness floor
        val active = anyFilter || s.volumeNormalization
        snapshot = DspSnapshot(
            enabled = active,
            slots = slots,
            makeupGain = normGain
        )
    }

    private fun peakingBiquad(sr: Double, freq: Double, q: Double, gainDb: Double): BiquadCoeffs {
        val a = 10.0.pow(gainDb / 40.0)
        val w0 = 2.0 * PI * freq / sr
        val cosW0 = cos(w0)
        val alpha = sin(w0) / (2.0 * q)

        val b0 = 1.0 + alpha * a
        val b1 = -2.0 * cosW0
        val b2 = 1.0 - alpha * a
        val a0 = 1.0 + alpha / a
        val a1 = -2.0 * cosW0
        val a2 = 1.0 - alpha / a

        return BiquadCoeffs(b0 / a0, b1 / a0, b2 / a0, a1 / a0, a2 / a0)
    }

    private fun lowShelfBiquad(sr: Double, freq: Double, slope: Double, gainDb: Double): BiquadCoeffs {
        val a = 10.0.pow(gainDb / 40.0)
        val w0 = 2.0 * PI * freq / sr
        val cosW0 = cos(w0)
        val sinW0 = sin(w0)
        val alpha = (sinW0 / 2.0) * sqrt((a + 1.0 / a) * (1.0 / slope - 1.0) + 2.0)
        val twoSqrtAAlpha = 2.0 * sqrt(a) * alpha

        val b0 = a * ((a + 1.0) - (a - 1.0) * cosW0 + twoSqrtAAlpha)
        val b1 = 2.0 * a * ((a - 1.0) - (a + 1.0) * cosW0)
        val b2 = a * ((a + 1.0) - (a - 1.0) * cosW0 - twoSqrtAAlpha)
        val a0 = (a + 1.0) + (a - 1.0) * cosW0 + twoSqrtAAlpha
        val a1 = -2.0 * ((a - 1.0) + (a + 1.0) * cosW0)
        val a2 = (a + 1.0) + (a - 1.0) * cosW0 - twoSqrtAAlpha

        return BiquadCoeffs(b0 / a0, b1 / a0, b2 / a0, a1 / a0, a2 / a0)
    }

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        val enc = inputAudioFormat.encoding
        if (enc != C.ENCODING_PCM_16BIT && enc != C.ENCODING_PCM_FLOAT) {
            onStatusChanged("Unsupported PCM format ($enc)")
            return AudioProcessor.AudioFormat.NOT_SET
        }
        activeEncoding = enc
        sampleRate = inputAudioFormat.sampleRate
        rebuildSnapshot(sampleRate)
        val encLabel = if (enc == C.ENCODING_PCM_FLOAT) "Float32" else "PCM16"
        onStatusChanged("DSP Active · ${sampleRate / 1000}kHz $encLabel")
        return inputAudioFormat
    }

    private fun processSample(input: Double, ch: Int, slots: Array<BiquadCoeffs?>, gain: Double): Double {
        var x = input
        for (f in 0 until 6) {
            val c = slots[f] ?: continue
            val s1 = z1[f][ch]
            val s2 = z2[f][ch]
            var y = c.b0 * x + s1
            val nextS1 = c.b1 * x - c.a1 * y + s2
            val nextS2 = c.b2 * x - c.a2 * y
            if (!y.isFinite() || !nextS1.isFinite() || !nextS2.isFinite()) {
                z1[f][ch] = 0.0
                z2[f][ch] = 0.0
                y = x
            } else {
                z1[f][ch] = nextS1
                z2[f][ch] = nextS2
            }
            x = y
        }
        x *= gain
        if (abs(x) > 0.90) {
            x = 0.90 * tanh(x / 0.90)
        }
        return x
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val remaining = inputBuffer.remaining()
        if (remaining <= 0) return

        val snap = snapshot
        val out = replaceOutputBuffer(remaining)

        if (!snap.enabled) {
            out.put(inputBuffer)
            out.flip()
            return
        }

        try {
            val channels = inputAudioFormat.channelCount.coerceIn(1, 8)
            val slots = snap.slots
            val gain = snap.makeupGain
            var ch = 0

            if (activeEncoding == C.ENCODING_PCM_FLOAT) {
                while (inputBuffer.remaining() >= 4) {
                    val sample = processSample(inputBuffer.float.toDouble(), ch, slots, gain)
                    out.putFloat(sample.toFloat().coerceIn(-1f, 1f))
                    ch++
                    if (ch >= channels) ch = 0
                }
            } else {
                while (inputBuffer.remaining() >= 2) {
                    val sample = processSample(inputBuffer.short.toDouble() / 32768.0, ch, slots, gain)
                    val pcm = (sample * 32767.0).toInt().coerceIn(-32768, 32767).toShort()
                    out.putShort(pcm)
                    ch++
                    if (ch >= channels) ch = 0
                }
            }

            while (inputBuffer.hasRemaining()) {
                out.put(inputBuffer.get())
            }
        } catch (_: Throwable) {
            while (inputBuffer.hasRemaining() && out.hasRemaining()) {
                out.put(inputBuffer.get())
            }
        }
        out.flip()
    }

    override fun onFlush() {
        for (i in z1.indices) {
            z1[i].fill(0.0)
            z2[i].fill(0.0)
        }
    }

    override fun onReset() {
        onFlush()
    }
}
