package com.hmclash.audiolab.audio

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import com.hmclash.audiolab.core.Pcm
import com.hmclash.audiolab.core.ShortBuilder
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Decodes any audio format Android's MediaCodec supports (mp3, aac/m4a, ogg, flac, wav, opus, amr...) to 16-bit PCM. */
object Decoder {
    class DecodeException(message: String) : Exception(message)

    fun decode(context: Context, uri: Uri): Pcm {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            extractor.setDataSource(context, uri, null)
            var track = -1
            var inFormat: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val f = extractor.getTrackFormat(i)
                if (f.getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true) { track = i; inFormat = f; break }
            }
            if (track < 0 || inFormat == null) throw DecodeException("文件里没有音频轨道")
            extractor.selectTrack(track)

            val mime = inFormat.getString(MediaFormat.KEY_MIME)!!
            codec = MediaCodec.createDecoderByType(mime)
            codec.configure(inFormat, null, null, 0)
            codec.start()

            var sampleRate = inFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var srcChannels = inFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            var encoding = AudioFormat.ENCODING_PCM_16BIT
            val sink = ShortBuilder(1 shl 20)
            val info = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false

            while (!outputDone) {
                if (!inputDone) {
                    val inIdx = codec.dequeueInputBuffer(10_000)
                    if (inIdx >= 0) {
                        val inBuf = codec.getInputBuffer(inIdx)!!
                        val n = extractor.readSampleData(inBuf, 0)
                        if (n < 0) {
                            codec.queueInputBuffer(inIdx, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            codec.queueInputBuffer(inIdx, 0, n, extractor.sampleTime, 0)
                            extractor.advance()
                        }
                    }
                }
                val outIdx = codec.dequeueOutputBuffer(info, 10_000)
                if (outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    val f = codec.outputFormat
                    sampleRate = f.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                    srcChannels = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                    encoding = if (f.containsKey(MediaFormat.KEY_PCM_ENCODING)) f.getInteger(MediaFormat.KEY_PCM_ENCODING)
                               else AudioFormat.ENCODING_PCM_16BIT
                } else if (outIdx >= 0) {
                    val buf = codec.getOutputBuffer(outIdx)!!
                    if (info.size > 0) {
                        buf.position(info.offset)
                        buf.limit(info.offset + info.size)
                        append(buf, encoding, srcChannels, sink)
                    }
                    codec.releaseOutputBuffer(outIdx, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outputDone = true
                }
            }

            val outCh = minOf(srcChannels, 2).coerceAtLeast(1)
            if (sink.size == 0) throw DecodeException("没有解码出任何音频数据")
            return Pcm(sink.toArray(), sampleRate, outCh)
        } finally {
            try { codec?.stop() } catch (_: Exception) {}
            try { codec?.release() } catch (_: Exception) {}
            extractor.release()
        }
    }

    /** Appends interleaved samples, keeping at most the first two channels. */
    private fun append(buf: ByteBuffer, encoding: Int, srcCh: Int, sink: ShortBuilder) {
        buf.order(ByteOrder.nativeOrder())
        val outCh = minOf(srcCh, 2).coerceAtLeast(1)
        when (encoding) {
            AudioFormat.ENCODING_PCM_FLOAT -> {
                val fb = buf.asFloatBuffer()
                val frames = fb.remaining() / srcCh
                for (f in 0 until frames) for (c in 0 until outCh) {
                    val v = fb.get(f * srcCh + c) * 32767f
                    sink.add(Math.round(v).coerceIn(-32768, 32767).toShort())
                }
            }
            AudioFormat.ENCODING_PCM_16BIT -> {
                val sb = buf.asShortBuffer()
                if (srcCh == outCh) {
                    val tmp = ShortArray(sb.remaining())
                    sb.get(tmp)
                    sink.add(tmp, tmp.size)
                } else {
                    val frames = sb.remaining() / srcCh
                    for (f in 0 until frames) for (c in 0 until outCh) sink.add(sb.get(f * srcCh + c))
                }
            }
            AudioFormat.ENCODING_PCM_8BIT -> {
                val frames = buf.remaining() / srcCh
                val base = buf.position()
                for (f in 0 until frames) for (c in 0 until outCh) {
                    val u = buf.get(base + f * srcCh + c).toInt() and 0xFF
                    sink.add(((u - 128) shl 8).toShort())
                }
            }
            else -> throw DecodeException("不支持的 PCM 编码 ($encoding)")
        }
    }
}
