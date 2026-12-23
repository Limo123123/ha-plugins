package io.github.arnonym.audio

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import kotlin.math.PI
import kotlin.math.sin

class InbandDtmfDetectorTest {
    private val sampleRate = INBAND_DTMF_SAMPLE_RATE
    private val frameSamples = sampleRate * INBAND_DTMF_FRAME_TIME_USEC / 1_000_000

    private fun synthesizeTone(
        lowFreq: Int,
        highFreq: Int,
        amplitude: Double = 8000.0,
    ): ByteArray {
        val bytes = ByteArray(frameSamples * 2)
        for (i in 0 until frameSamples) {
            val t = i.toDouble() / sampleRate
            val value =
                (amplitude * sin(2.0 * PI * lowFreq * t) + amplitude * sin(2.0 * PI * highFreq * t))
                    .toInt()
                    .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
            bytes[i * 2] = (value and 0xFF).toByte()
            bytes[i * 2 + 1] = ((value shr 8) and 0xFF).toByte()
        }
        return bytes
    }

    private fun silence(): ByteArray = ByteArray(frameSamples * 2)

    @Test
    fun `detects all 16 DTMF digits`() {
        val detector = InbandDtmfDetector(sampleRate)
        val expected =
            listOf(
                Triple(697, 1209, "1"),
                Triple(697, 1336, "2"),
                Triple(697, 1477, "3"),
                Triple(697, 1633, "A"),
                Triple(770, 1209, "4"),
                Triple(770, 1336, "5"),
                Triple(770, 1477, "6"),
                Triple(770, 1633, "B"),
                Triple(852, 1209, "7"),
                Triple(852, 1336, "8"),
                Triple(852, 1477, "9"),
                Triple(852, 1633, "C"),
                Triple(941, 1209, "*"),
                Triple(941, 1336, "0"),
                Triple(941, 1477, "#"),
                Triple(941, 1633, "D"),
            )
        for ((low, high, digit) in expected) {
            detector.detectFrame(synthesizeTone(low, high)) shouldBe digit
        }
    }

    @Test
    fun `ignores silence and single frequency tones`() {
        val detector = InbandDtmfDetector(sampleRate)
        detector.detectFrame(silence()) shouldBe null
        detector.detectFrame(synthesizeTone(440, 440)) shouldBe null
        detector.detectFrame(synthesizeTone(697, 697)) shouldBe null
    }

    @Test
    fun `debounces held digit and detects repeated digit after silence`() {
        val detector = InbandDtmfDetector(sampleRate)
        val tone2 = synthesizeTone(697, 1336)

        // First frame is not yet stable
        detector.process(tone2) shouldBe null
        // Second consecutive frame reports digit
        detector.process(tone2) shouldBe "2"
        // Holding the key does not re-report
        detector.process(tone2) shouldBe null
        detector.process(tone2) shouldBe null
        // Two silence frames reset reported state
        detector.process(silence()) shouldBe null
        detector.process(silence()) shouldBe null
        // Pressing 2 again reports it once more
        detector.process(tone2) shouldBe null
        detector.process(tone2) shouldBe "2"
    }
}
