package com.hmclash.audiolab.audio

import android.content.Context
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import com.hmclash.audiolab.core.Pcm
import com.hmclash.audiolab.core.Wav
import java.io.BufferedOutputStream
import java.io.IOException
import java.nio.ByteOrder

object Exporter {
    fun wav(context: Context, uri: Uri, pcm: Pcm) {
        val os = context.contentResolver.openOutputStream(uri, "wt") ?: throw IOException("无法写入目标文件")
        BufferedOutputStream(os, 1 shl 16).use { Wav.write(pcm, it) }
    }

    /** AAC-LC in an .m4a container using the device's hardware/software AAC encoder. */
    fun m4a(context: Context, uri: Uri, source: Pcm, bitRate: Int = 192_000) {
        val p = if (source.sampleRate > 48_000) source.withSampleRate(48_000) else source
        if (p.frames == 0) throw IOException("没有可导出的音频")
        val mime = MediaFormat.MIMETYPE_AUDIO_AAC
        val format = MediaFormat.createAudioFormat(mime, p.sampleRate, p.channels).apply {
            setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            setInteger(MediaFormat.KEY_BIT_RATE, if (p.channels == 1) bitRate / 2 else bitRate)
            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 64 * 1024)
        }
        val pfd = context.contentResolver.openFileDescriptor(uri, "rw") ?: throw IOException("无法写入目标文件")
        pfd.use {
            val codec = MediaCodec.createEncoderByType(mime)
            var muxer: MediaMuxer? = null
            var muxStarted = false
            try {
                codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                codec.start()
                muxer = MediaMuxer(it.fileDescriptor, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)

                val info = MediaCodec.BufferInfo()
                val bytesPerFrame = p.channels * 2
                var trackIdx = -1
                var fed = 0
                var inputDone = false
                var outputDone = false

                while (!outputDone) {
                    if (!inputDone) {
                        val i = codec.dequeueInputBuffer(10_000)
                        if (i >= 0) {
                            val ib = codec.getInputBuffer(i)!!
                            ib.clear()
                            val n = minOf(ib.remaining() / bytesPerFrame, p.frames - fed)
                            val pts = fed * 1_000_000L / p.sampleRate
                            if (n <= 0) {
                                codec.queueInputBuffer(i, 0, 0, pts, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                inputDone = true
                            } else {
                                ib.order(ByteOrder.LITTLE_ENDIAN)
                                ib.asShortBuffer().put(p.data, fed * p.channels, n * p.channels)
                                codec.queueInputBuffer(i, 0, n * bytesPerFrame, pts, 0)
                                fed += n
                            }
                        }
                    }
                    var draining = true
                    while (draining) {
                        val o = codec.dequeueOutputBuffer(info, if (inputDone) 10_000 else 0)
                        if (o == MediaCodec.INFO_TRY_AGAIN_LATER) {
                            draining = false
                        } else if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                            trackIdx = muxer.addTrack(codec.outputFormat)
                            muxer.start()
                            muxStarted = true
                        } else if (o >= 0) {
                            val ob = codec.getOutputBuffer(o)!!
                            if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) info.size = 0
                            if (info.size > 0 && muxStarted) {
                                ob.position(info.offset)
                                ob.limit(info.offset + info.size)
                                muxer.writeSampleData(trackIdx, ob, info)
                            }
                            codec.releaseOutputBuffer(o, false)
                            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) {
                                outputDone = true
                                draining = false
                            }
                        }
                    }
                }
            } finally {
                try { codec.stop() } catch (_: Exception) {}
                codec.release()
                if (muxer != null) {
                    try { if (muxStarted) muxer.stop() } catch (_: Exception) {}
                    muxer.release()
                }
            }
        }
    }
}
