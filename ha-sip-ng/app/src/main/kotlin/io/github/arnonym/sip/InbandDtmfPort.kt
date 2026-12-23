package io.github.arnonym.sip

import io.github.arnonym.audio.INBAND_DTMF_FRAME_TIME_USEC
import io.github.arnonym.audio.INBAND_DTMF_SAMPLE_RATE
import io.github.arnonym.audio.InbandDtmfDetector
import io.github.arnonym.log.log
import org.pjsip.pjsua2.AudioMediaPort
import org.pjsip.pjsua2.MediaFormatAudio
import org.pjsip.pjsua2.MediaFrame
import org.pjsip.pjsua2.pjmedia_frame_type
import org.pjsip.pjsua2.pjmedia_type
import java.util.concurrent.ConcurrentLinkedQueue

private const val MAX_QUEUED_FRAMES = 250
private const val RETIRE_MILLIS = 5_000L

/**
 * Conference bridge port that receives the remote audio of a call.
 *
 * [onFrameReceived] runs on the pjmedia clock thread, so it only copies and queues
 * the raw PCM frame. Frames are analysed on the main tick thread via [poll].
 */
class InbandDtmfPort : AudioMediaPort() {
    private val frames = ConcurrentLinkedQueue<ByteArray>()
    private val detector = InbandDtmfDetector(INBAND_DTMF_SAMPLE_RATE)

    fun create(name: String) {
        val fmt = MediaFormatAudio()
        fmt.type = pjmedia_type.PJMEDIA_TYPE_AUDIO
        fmt.clockRate = INBAND_DTMF_SAMPLE_RATE.toLong()
        fmt.channelCount = 1L
        fmt.bitsPerSample = 16L
        fmt.frameTimeUsec = INBAND_DTMF_FRAME_TIME_USEC.toLong()
        createPort(name, fmt)
    }

    override fun onFrameReceived(frame: MediaFrame) {
        if (frame.type != pjmedia_frame_type.PJMEDIA_FRAME_TYPE_AUDIO || frame.size == 0L) {
            enqueueFrame(ByteArray(0))
            return
        }
        val buf = frame.buf
        val len = buf.size
        val bytes = ByteArray(len) { i -> buf[i].toByte() }
        enqueueFrame(bytes)
    }

    private fun enqueueFrame(pcm: ByteArray) {
        while (frames.size >= MAX_QUEUED_FRAMES) {
            frames.poll()
        }
        frames.add(pcm)
    }

    fun poll(): List<String> {
        val digits = mutableListOf<String>()
        while (true) {
            val pcm = frames.poll() ?: break
            val digit = detector.process(pcm)
            if (digit != null) digits.add(digit)
        }
        return digits
    }

    companion object {
        private val retired = ConcurrentLinkedQueue<Pair<Long, InbandDtmfPort>>()

        fun retire(port: InbandDtmfPort?) {
            val now = System.currentTimeMillis()
            while (true) {
                val head = retired.peek() ?: break
                if (now - head.first < RETIRE_MILLIS) break
                retired.poll()
                try {
                    head.second.delete()
                } catch (e: Exception) {
                    log(null, "Warning: could not release in-band DTMF port: ${e.message}")
                }
            }
            if (port != null) {
                retired.add(now to port)
            }
        }
    }
}
