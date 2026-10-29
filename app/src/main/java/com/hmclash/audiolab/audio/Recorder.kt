package com.hmclash.audiolab.audio

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import com.hmclash.audiolab.core.ShortBuilder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.math.abs

class Recorder {
    /** Records mono 16-bit PCM into [sink] until the coroutine is cancelled. Caller must hold RECORD_AUDIO. */
    @SuppressLint("MissingPermission")
    suspend fun record(sampleRate: Int, sink: ShortBuilder, onLevel: (Float) -> Unit) = withContext(Dispatchers.IO) {
        val minBuf = AudioRecord.getMinBufferSize(sampleRate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        if (minBuf <= 0) throw IllegalStateException("此设备不支持 $sampleRate Hz 录音")
        val rec = AudioRecord(
            MediaRecorder.AudioSource.MIC, sampleRate,
            AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT,
            maxOf(minBuf * 2, 8192)
        )
        if (rec.state != AudioRecord.STATE_INITIALIZED) {
            rec.release()
            throw IllegalStateException("无法初始化麦克风（权限被拒绝或被其他应用占用）")
        }
        try {
            rec.startRecording()
            val buf = ShortArray(2048)
            while (true) {
                ensureActive()
                val n = rec.read(buf, 0, buf.size)
                if (n < 0) throw IllegalStateException("录音读取失败 ($n)")
                if (n == 0) continue
                sink.add(buf, n)
                var peak = 0
                for (i in 0 until n) { val v = abs(buf[i].toInt()); if (v > peak) peak = v }
                onLevel((peak / 32768f).coerceIn(0f, 1f))
            }
        } finally {
            try { rec.stop() } catch (_: Exception) {}
            rec.release()
        }
    }
}
