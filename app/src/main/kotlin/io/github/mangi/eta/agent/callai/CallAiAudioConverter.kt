package io.github.mangi.eta.agent.callai

import android.media.MediaCodec
import android.media.MediaDataSource
import android.media.MediaExtractor
import android.media.MediaFormat
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * 通话音频格式转换与语音能量检测工具。
 *
 * `com.xiaomi.aiasst.service` 固定以 16kHz / 16-bit LE / 单声道 PCM 与录音线程、AudioTrack 交互，
 * 本工具负责：
 * 1. 将 16kHz 单声道 PCM 封装为标准 44 字节 WAV，供 Whisper `/audio/transcriptions` 与本地 STT 使用；
 * 2. 过滤极短或纯静音切片，避免 Whisper 模型在静音段产生幻觉文本；
 * 3. 将服务返回的 WAV / PCM / MP3 / AAC / OGG / OPUS 解码并重采样为 16kHz 单声道 16-bit PCM。
 */
internal object CallAiAudioConverter {
    const val TARGET_SAMPLE_RATE = 16_000
    const val TARGET_CHANNELS = 1
    private const val MIN_SPEECH_PCM_BYTES = 3_200 // 100ms @ 16kHz 16-bit mono
    private const val MIN_RMS = 16.0
    private const val MIN_PEAK = 70

    fun pcm16MonoToWav(pcm: ByteArray, sampleRate: Int = TARGET_SAMPLE_RATE): ByteArray {
        val dataSize = pcm.size
        val byteRate = sampleRate * TARGET_CHANNELS * 2
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray(Charsets.US_ASCII))
            putInt(36 + dataSize)
            put("WAVE".toByteArray(Charsets.US_ASCII))
            put("fmt ".toByteArray(Charsets.US_ASCII))
            putInt(16) // PCM fmt chunk size
            putShort(1.toShort()) // PCM format = 1
            putShort(TARGET_CHANNELS.toShort())
            putInt(sampleRate)
            putInt(byteRate)
            putShort((TARGET_CHANNELS * 2).toShort()) // block align
            putShort(16.toShort()) // bits per sample
            put("data".toByteArray(Charsets.US_ASCII))
            putInt(dataSize)
        }.array()
        return ByteArray(header.size + dataSize).also { out ->
            System.arraycopy(header, 0, out, 0, header.size)
            System.arraycopy(pcm, 0, out, header.size, dataSize)
        }
    }

    fun floatMonoToPcm16(samples: FloatArray): ByteArray {
        val output = ByteArray(samples.size * 2)
        for (i in samples.indices) {
            val value = samples[i].takeIf { it.isFinite() } ?: 0f
            val sample = (value.coerceIn(-1f, 1f) * 32768f).roundToInt().coerceIn(-32768, 32767)
            output[i * 2] = (sample and 0xff).toByte()
            output[i * 2 + 1] = (sample shr 8).toByte()
        }
        return output
    }

    fun hasSpeechEnergy(pcm: ByteArray): Boolean {
        if (pcm.size < MIN_SPEECH_PCM_BYTES) return false
        val sampleCount = pcm.size / 2
        if (sampleCount <= 0) return false
        var sumSq = 0.0
        var peak = 0
        var i = 0
        val limit = sampleCount * 2
        while (i < limit) {
            val lo = pcm[i].toInt() and 0xFF
            val hi = pcm[i + 1].toInt()
            val sample = (hi shl 8) or lo
            val abs = if (sample < 0) -sample else sample
            if (abs > peak) peak = abs
            sumSq += sample.toDouble() * sample.toDouble()
            i += 2
        }
        val rms = sqrt(sumSq / sampleCount)
        return rms >= MIN_RMS && peak >= MIN_PEAK
    }

    fun decodeAudioToPcm16Mono16k(data: ByteArray, contentType: String? = null): ByteArray? {
        if (data.isEmpty()) return null
        if (isWav(data)) {
            parseWavToPcm16Mono16k(data)?.let { return it }
        }
        val normalizedType = contentType?.lowercase().orEmpty()
        if (normalizedType.contains("audio/pcm") || normalizedType.contains("audio/l16")) {
            val rate = extractRateFromContentType(normalizedType) ?: 24_000
            return resamplePcm16Mono(data, rate, TARGET_SAMPLE_RATE)
        }
        return decodeCompressedWithMediaCodec(data)
    }

    fun resamplePcm16Mono(
        pcm: ByteArray,
        srcSampleRate: Int,
        dstSampleRate: Int = TARGET_SAMPLE_RATE,
    ): ByteArray {
        val srcSamples = pcm.size / 2
        if (srcSamples == 0 || srcSampleRate <= 0) return ByteArray(0)
        if (srcSampleRate == dstSampleRate) {
            return pcm.copyOf(srcSamples * 2)
        }
        val dstSamples = ((srcSamples.toLong() * dstSampleRate) / srcSampleRate).toInt().coerceAtLeast(1)
        val out = ByteArray(dstSamples * 2)
        val srcBuf = ByteBuffer.wrap(pcm, 0, srcSamples * 2).order(ByteOrder.LITTLE_ENDIAN)
        val srcShorts = ShortArray(srcSamples) { srcBuf.short }
        val ratio = srcSampleRate.toDouble() / dstSampleRate.toDouble()
        for (i in 0 until dstSamples) {
            val pos = i * ratio
            val idx0 = pos.toInt().coerceIn(0, srcSamples - 1)
            val idx1 = (idx0 + 1).coerceIn(0, srcSamples - 1)
            val frac = pos - idx0
            val s = srcShorts[idx0] * (1.0 - frac) + srcShorts[idx1] * frac
            val clamped = s.roundToInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
            val o = i * 2
            out[o] = (clamped and 0xFF).toByte()
            out[o + 1] = ((clamped shr 8) and 0xFF).toByte()
        }
        return out
    }

    private fun isWav(data: ByteArray): Boolean =
        data.size >= 44 &&
            data[0] == 'R'.code.toByte() &&
            data[1] == 'I'.code.toByte() &&
            data[2] == 'F'.code.toByte() &&
            data[3] == 'F'.code.toByte() &&
            data[8] == 'W'.code.toByte() &&
            data[9] == 'A'.code.toByte() &&
            data[10] == 'V'.code.toByte() &&
            data[11] == 'E'.code.toByte()

    private fun parseWavToPcm16Mono16k(wav: ByteArray): ByteArray? {
        val buf = ByteBuffer.wrap(wav).order(ByteOrder.LITTLE_ENDIAN)
        var offset = 12
        var audioFormat = 1
        var channels = 1
        var sampleRate = 16_000
        var bitsPerSample = 16
        var fmtFound = false

        while (offset + 8 <= wav.size) {
            val chunkId = String(wav, offset, 4, Charsets.US_ASCII)
            val chunkSize = buf.getInt(offset + 4).toLong() and 0xFFFF_FFFFL
            val chunkDataStart = offset + 8
            if (chunkId == "fmt " && chunkDataStart + 16 <= wav.size) {
                audioFormat = buf.getShort(chunkDataStart).toInt() and 0xFFFF
                channels = buf.getShort(chunkDataStart + 2).toInt() and 0xFFFF
                sampleRate = buf.getInt(chunkDataStart + 4)
                bitsPerSample = buf.getShort(chunkDataStart + 14).toInt() and 0xFFFF
                fmtFound = true
            } else if (chunkId == "data" && fmtFound) {
                val safeLen = chunkSize.coerceAtMost((wav.size - chunkDataStart).toLong()).toInt()
                if (safeLen <= 0 || channels <= 0 || sampleRate <= 0) return null
                val raw = wav.copyOfRange(chunkDataStart, chunkDataStart + safeLen)
                val monoPcm = convertWavSamplesToPcm16Mono(
                    raw = raw,
                    audioFormat = audioFormat,
                    channels = channels,
                    bitsPerSample = bitsPerSample,
                ) ?: return null
                return resamplePcm16Mono(monoPcm, sampleRate, TARGET_SAMPLE_RATE)
            }
            val padded = chunkSize + (chunkSize and 1L)
            val next = chunkDataStart + padded
            if (next <= offset || next > Int.MAX_VALUE) break
            offset = next.toInt()
        }
        return null
    }

    private fun convertWavSamplesToPcm16Mono(
        raw: ByteArray,
        audioFormat: Int,
        channels: Int,
        bitsPerSample: Int,
    ): ByteArray? {
        val bytesPerSample = bitsPerSample / 8
        if (bytesPerSample <= 0) return null
        val frameSize = bytesPerSample * channels
        if (frameSize <= 0) return null
        val frameCount = raw.size / frameSize
        if (frameCount <= 0) return ByteArray(0)
        if (audioFormat == 1 && bitsPerSample == 16 && channels == 1) {
            return raw.copyOf(frameCount * 2)
        }
        val buf = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN)
        val out = ByteArray(frameCount * 2)
        for (f in 0 until frameCount) {
            var sum = 0.0
            for (c in 0 until channels) {
                val pos = f * frameSize + c * bytesPerSample
                val sample = when {
                    audioFormat == 3 && bitsPerSample == 32 -> {
                        (buf.getFloat(pos) * 32767.0f).toDouble()
                    }
                    audioFormat == 1 && bitsPerSample == 16 -> buf.getShort(pos).toDouble()
                    audioFormat == 1 && bitsPerSample == 8 -> ((raw[pos].toInt() and 0xFF) - 128) * 256.0
                    audioFormat == 1 && bitsPerSample == 24 -> {
                        val b0 = raw[pos].toInt() and 0xFF
                        val b1 = raw[pos + 1].toInt() and 0xFF
                        val b2 = raw[pos + 2].toInt()
                        val v24 = (b2 shl 16) or (b1 shl 8) or b0
                        (v24 shr 8).toDouble()
                    }
                    audioFormat == 1 && bitsPerSample == 32 -> (buf.getInt(pos) shr 16).toDouble()
                    else -> return null
                }
                sum += sample
            }
            val mono = (sum / channels).roundToInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
            out[f * 2] = (mono and 0xFF).toByte()
            out[f * 2 + 1] = ((mono shr 8) and 0xFF).toByte()
        }
        return out
    }

    private fun decodeCompressedWithMediaCodec(data: ByteArray): ByteArray? {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            extractor.setDataSource(ByteArrayMediaDataSource(data))
            var trackIndex = -1
            var inputFormat: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val fmt = extractor.getTrackFormat(i)
                val mime = fmt.getString(MediaFormat.KEY_MIME).orEmpty()
                if (mime.startsWith("audio/")) {
                    trackIndex = i
                    inputFormat = fmt
                    break
                }
            }
            val format = inputFormat ?: return null
            val mime = format.getString(MediaFormat.KEY_MIME) ?: return null
            extractor.selectTrack(trackIndex)

            var sampleRate = if (format.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            } else {
                TARGET_SAMPLE_RATE
            }
            var channelCount = if (format.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            } else {
                1
            }

            codec = MediaCodec.createDecoderByType(mime)
            codec.configure(format, null, null, 0)
            codec.start()

            val pcmMonoRaw = ByteArrayOutputStream()
            val bufferInfo = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false
            var pcmEncoding = android.media.AudioFormat.ENCODING_PCM_16BIT

            while (!outputDone) {
                if (!inputDone) {
                    val inIdx = codec.dequeueInputBuffer(10_000)
                    if (inIdx >= 0) {
                        val inBuf = codec.getInputBuffer(inIdx)
                        val sampleSize = if (inBuf != null) extractor.readSampleData(inBuf, 0) else -1
                        if (sampleSize < 0) {
                            codec.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            codec.queueInputBuffer(inIdx, 0, sampleSize, extractor.sampleTime, 0)
                            extractor.advance()
                        }
                    }
                }
                val outIdx = codec.dequeueOutputBuffer(bufferInfo, 10_000)
                when {
                    outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val outFmt = codec.outputFormat
                        if (outFmt.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                            sampleRate = outFmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                        }
                        if (outFmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                            channelCount = outFmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                        }
                        if (outFmt.containsKey(MediaFormat.KEY_PCM_ENCODING)) {
                            pcmEncoding = outFmt.getInteger(MediaFormat.KEY_PCM_ENCODING)
                        }
                    }
                    outIdx >= 0 -> {
                        val outBuf = codec.getOutputBuffer(outIdx)
                        if (outBuf != null && bufferInfo.size > 0) {
                            val chunk = ByteArray(bufferInfo.size)
                            outBuf.position(bufferInfo.offset)
                            outBuf.limit(bufferInfo.offset + bufferInfo.size)
                            outBuf.get(chunk)
                            val monoChunk = downmixDecodedChunk(chunk, channelCount, pcmEncoding)
                            pcmMonoRaw.write(monoChunk)
                        }
                        codec.releaseOutputBuffer(outIdx, false)
                        if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                            outputDone = true
                        }
                    }
                }
            }
            val monoBytes = pcmMonoRaw.toByteArray()
            if (monoBytes.isEmpty()) return null
            return resamplePcm16Mono(monoBytes, sampleRate, TARGET_SAMPLE_RATE)
        } catch (_: Exception) {
            return null
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { extractor.release() }
        }
    }

    private fun downmixDecodedChunk(
        chunk: ByteArray,
        channels: Int,
        pcmEncoding: Int,
    ): ByteArray {
        val ch = channels.coerceAtLeast(1)
        return when (pcmEncoding) {
            android.media.AudioFormat.ENCODING_PCM_FLOAT -> {
                val samples = chunk.size / 4
                val frames = samples / ch
                val buf = ByteBuffer.wrap(chunk).order(ByteOrder.LITTLE_ENDIAN)
                val out = ByteArray(frames * 2)
                for (f in 0 until frames) {
                    var sum = 0.0f
                    for (c in 0 until ch) {
                        sum += buf.getFloat((f * ch + c) * 4)
                    }
                    val v = ((sum / ch) * 32767.0f).roundToInt()
                        .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                    out[f * 2] = (v and 0xFF).toByte()
                    out[f * 2 + 1] = ((v shr 8) and 0xFF).toByte()
                }
                out
            }
            else -> {
                if (ch == 1) return chunk
                val frames = (chunk.size / 2) / ch
                val buf = ByteBuffer.wrap(chunk).order(ByteOrder.LITTLE_ENDIAN)
                val out = ByteArray(frames * 2)
                for (f in 0 until frames) {
                    var sum = 0
                    for (c in 0 until ch) {
                        sum += buf.getShort((f * ch + c) * 2).toInt()
                    }
                    val v = (sum / ch).coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                    out[f * 2] = (v and 0xFF).toByte()
                    out[f * 2 + 1] = ((v shr 8) and 0xFF).toByte()
                }
                out
            }
        }
    }

    private fun extractRateFromContentType(contentType: String): Int? {
        val match = Regex("rate=(\\d+)").find(contentType) ?: return null
        return match.groupValues[1].toIntOrNull()?.takeIf { it in 8_000..192_000 }
    }

    private class ByteArrayMediaDataSource(private val bytes: ByteArray) : MediaDataSource() {
        override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
            if (position < 0 || position >= bytes.size) return -1
            val start = position.toInt()
            val available = bytes.size - start
            val toCopy = size.coerceAtMost(available)
            if (toCopy <= 0) return 0
            System.arraycopy(bytes, start, buffer, offset, toCopy)
            return toCopy
        }

        override fun getSize(): Long = bytes.size.toLong()
        override fun close() = Unit
    }
}
