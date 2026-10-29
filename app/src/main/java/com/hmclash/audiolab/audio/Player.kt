package com.hmclash.audiolab.audio

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

class Player {
    /**
     * Streams 16-bit stereo audio for project frames [start, end). [fill] must write `frames * 2` interleaved samples
     * into `out` for the given start frame; it is called from the audio thread for every chunk, so changes to the
     * mixer (mute, solo, gain, pan) are heard immediately. Cancel the coroutine to stop.
     */
    suspend fun play(
        sampleRate: Int, start: Int, end: Int,
        fill: (startFrame: Int, frames: Int, out: ShortArray) -> Unit,
        onPos: (Int) -> Unit
    ) = withContext(Dispatchers.Default) {
        val mask = AudioFormat.CHANNEL_OUT_STEREO
        val chunkFrames = 2048
        val minBuf = AudioTrack.getMinBufferSize(sampleRate, mask, AudioFormat.ENCODING_PCM_16BIT)
        val bufBytes = maxOf(minBuf, chunkFrames * 2 * 2 * 4)
        val track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(sampleRate)
                    .setChannelMask(mask)
                    .build()
            )
            .setBufferSizeInBytes(bufBytes)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
        try {
            val from = start.coerceAtLeast(0)
            val to = end.coerceAtLeast(from)
            val buf = ShortArray(chunkFrames * 2)
            track.play()
            var pos = from
            while (pos < to) {
                ensureActive()
                val n = minOf(chunkFrames, to - pos)
                fill(pos, n, buf)
                val written = track.write(buf, 0, n * 2)   // blocking write
                if (written < 0) throw IllegalStateException("AudioTrack 写入失败 ($written)")
                pos += written / 2
                onPos(minOf(from + track.playbackHeadPosition, to))
            }
            val total = to - from
            while (track.playbackHeadPosition < total) {   // let the buffered tail finish
                ensureActive()
                delay(15)
                onPos(minOf(from + track.playbackHeadPosition, to))
            }
            onPos(to)
        } finally {
            try { track.pause(); track.flush() } catch (_: Exception) {}
            track.release()
        }
    }
}
