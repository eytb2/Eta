package io.github.mangi.eta.agent.callai

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class CallAiAudioConverterTest {
    @Test fun `float samples become saturated little endian PCM and invalid values become silence`() {
        val pcm = CallAiAudioConverter.floatMonoToPcm16(floatArrayOf(-2f, -1f, -0.5f, 0f, 0.5f, 1f, 2f, Float.NaN, Float.POSITIVE_INFINITY))
        val buffer = ByteBuffer.wrap(pcm).order(ByteOrder.LITTLE_ENDIAN)
        val actual = List(pcm.size / 2) { buffer.short.toInt() }
        assertEquals(listOf(-32768, -32768, -16384, 0, 16384, 32767, 32767, 0, 0), actual)
    }

    @Test
    fun `pcm16MonoToWav wraps valid header and round-trips to 16kHz PCM`() {
        val sampleCount = 3200
        val pcm = ByteArray(sampleCount * 2)
        for (i in 0 until sampleCount) {
            val v = (i * 17) % 10000
            pcm[i * 2] = (v and 0xFF).toByte()
            pcm[i * 2 + 1] = ((v shr 8) and 0xFF).toByte()
        }
        val wav = CallAiAudioConverter.pcm16MonoToWav(pcm, 16_000)
        assertEquals(44 + pcm.size, wav.size)
        assertEquals("RIFF", String(wav, 0, 4, Charsets.US_ASCII))
        assertEquals("WAVE", String(wav, 8, 4, Charsets.US_ASCII))

        val decoded = CallAiAudioConverter.decodeAudioToPcm16Mono16k(wav, "audio/wav")
        assertNotNull(decoded)
        assertArrayEquals(pcm, decoded)
    }

    @Test
    fun `resamplePcm16Mono downsamples 24kHz to 16kHz preserving approximate duration`() {
        val pcm24k = ByteArray(24_000 * 2) // 1.0s @ 24kHz
        val pcm16k = CallAiAudioConverter.resamplePcm16Mono(pcm24k, 24_000, 16_000)
        assertEquals(16_000 * 2, pcm16k.size)
    }

    @Test
    fun `hasSpeechEnergy rejects digital silence and accepts normal voice amplitude`() {
        val silence = ByteArray(6400)
        assertFalse(CallAiAudioConverter.hasSpeechEnergy(silence))

        val shortClip = ByteArray(1000)
        assertFalse(CallAiAudioConverter.hasSpeechEnergy(shortClip))

        val speech = ByteArray(6400)
        val buf = ByteBuffer.wrap(speech).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until 3200) {
            buf.putShort(((i % 50) * 60).toShort())
        }
        assertTrue(CallAiAudioConverter.hasSpeechEnergy(speech))
    }
}
