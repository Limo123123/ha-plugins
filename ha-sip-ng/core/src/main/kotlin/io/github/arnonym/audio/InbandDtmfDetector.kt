package io.github.arnonym.audio

import kotlin.math.PI
import kotlin.math.cos

const val INBAND_DTMF_SAMPLE_RATE = 16000
const val INBAND_DTMF_FRAME_TIME_USEC = 20000

private val LOW_FREQUENCIES = intArrayOf(697, 770, 852, 941)
private val HIGH_FREQUENCIES = intArrayOf(1209, 1336, 1477, 1633)
private val KEYS =
    arrayOf(
        arrayOf("1", "2", "3", "A"),
        arrayOf("4", "5", "6", "B"),
        arrayOf("7", "8", "9", "C"),
        arrayOf("*", "0", "#", "D"),
    )

// Minimum mean square amplitude of a frame (16-bit samples) to be considered at all (~ -45 dBFS)
private const val MIN_MEAN_SQUARE = 4000.0

// Share of the frame energy that must be contained in the two detected tones
private const val MIN_TONE_RATIO = 0.5

// Strongest tone of a group must be this much stronger than the second strongest of the same group
private const val MIN_GROUP_DOMINANCE = 4.0

// Allowed level difference between low and high tone (power ratio, ~13 dB)
private const val MAX_TWIST = 20.0

// Frames (20 ms each) a digit must be present before it is reported
private const val MIN_ON_FRAMES = 2

// Frames without (or with a different) digit needed before the same digit can be reported again
private const val MIN_OFF_FRAMES = 2

/**
 * Pure Kotlin Goertzel DTMF detector for 16-bit mono little-endian PCM frames.
 */
class InbandDtmfDetector(
    private val sampleRate: Int = INBAND_DTMF_SAMPLE_RATE,
) {
    private val frequencies = LOW_FREQUENCIES + HIGH_FREQUENCIES
    private val coefficients = DoubleArray(frequencies.size) { i -> 2.0 * cos(2.0 * PI * frequencies[i] / sampleRate) }

    private var candidate: String? = null
    private var candidateFrames = 0
    private var offFrames = MIN_OFF_FRAMES
    private var reported: String? = null

    fun detectFrame(pcm: ByteArray): String? {
        val sampleCount = pcm.size / 2
        if (sampleCount == 0) return null

        val samples = DoubleArray(sampleCount)
        var energy = 0.0
        for (i in 0 until sampleCount) {
            val lo = pcm[i * 2].toInt() and 0xFF
            val hi = pcm[i * 2 + 1].toInt()
            val sample = ((hi shl 8) or lo).toDouble()
            samples[i] = sample
            energy += sample * sample
        }
        if (energy / sampleCount < MIN_MEAN_SQUARE) return null

        val powers = DoubleArray(coefficients.size)
        for (c in coefficients.indices) {
            val k = coefficients[c]
            var s1 = 0.0
            var s2 = 0.0
            for (v in samples) {
                val s0 = v + k * s1 - s2
                s2 = s1
                s1 = s0
            }
            powers[c] = s1 * s1 + s2 * s2 - k * s1 * s2
        }

        var lowIndex = 0
        for (i in 1 until 4) {
            if (powers[i] > powers[lowIndex]) lowIndex = i
        }
        var highIndex = 0
        for (i in 1 until 4) {
            if (powers[4 + i] > powers[4 + highIndex]) highIndex = i
        }

        val lowPower = powers[lowIndex]
        val highPower = powers[4 + highIndex]
        if (lowPower <= 0.0 || highPower <= 0.0) return null

        var secondLow = 0.0
        for (i in 0 until 4) {
            if (i != lowIndex && powers[i] > secondLow) secondLow = powers[i]
        }
        var secondHigh = 0.0
        for (i in 0 until 4) {
            if (i != highIndex && powers[4 + i] > secondHigh) secondHigh = powers[4 + i]
        }

        if (lowPower < MIN_GROUP_DOMINANCE * secondLow || highPower < MIN_GROUP_DOMINANCE * secondHigh) {
            return null
        }

        val twist = highPower / lowPower
        if (twist > MAX_TWIST || twist < 1.0 / MAX_TWIST) return null

        val toneRatio = (lowPower + highPower) / (energy * sampleCount / 2.0)
        if (toneRatio < MIN_TONE_RATIO) return null

        return KEYS[lowIndex][highIndex]
    }

    fun process(pcm: ByteArray): String? {
        val digit = detectFrame(pcm)
        if (digit == null || digit != candidate) {
            if (digit == null) {
                offFrames++
                if (offFrames >= MIN_OFF_FRAMES) {
                    reported = null
                }
            } else {
                offFrames = 0
            }
            candidate = digit
            candidateFrames = if (digit != null) 1 else 0
            if (digit == null || digit == reported) return null
        } else {
            candidateFrames++
            offFrames = 0
        }
        if (candidate != null && candidateFrames >= MIN_ON_FRAMES && candidate != reported) {
            reported = candidate
            return candidate
        }
        return null
    }
}
