package com.hmclash.audiolab.core

import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToInt

/** Immutable interleaved 16-bit PCM audio (1 or 2 channels). Never mutate [data] after construction. */
class Pcm(val data: ShortArray, val sampleRate: Int, val channels: Int) {
    init {
        require(channels == 1 || channels == 2) { "channels must be 1 or 2" }
        require(sampleRate > 0) { "bad sample rate" }
        require(data.size % channels == 0) { "data size is not a multiple of channels" }
    }

    val frames: Int get() = data.size / channels
    val byteSize: Long get() = data.size * 2L

    /** Min/max overview used by the waveform view; built once per instance. */
    val peaks: PeakCache by lazy(LazyThreadSafetyMode.SYNCHRONIZED) { PeakCache(this) }

    fun slice(start: Int, end: Int): Pcm {
        val s = start.coerceIn(0, frames)
        val e = end.coerceIn(s, frames)
        return Pcm(data.copyOfRange(s * channels, e * channels), sampleRate, channels)
    }

    fun withChannels(n: Int): Pcm {
        if (n == channels) return this
        val out: ShortArray
        if (n == 2) {
            out = ShortArray(data.size * 2)
            for (i in data.indices) { out[2 * i] = data[i]; out[2 * i + 1] = data[i] }
        } else {
            out = ShortArray(frames)
            for (i in 0 until frames) out[i] = ((data[2 * i] + data[2 * i + 1]) / 2).toShort()
        }
        return Pcm(out, sampleRate, n)
    }

    /** Linear-interpolation resampler (no anti-alias filter; fine for small ratio changes / previews). */
    fun withSampleRate(rate: Int): Pcm {
        if (rate == sampleRate) return this
        val nf = (frames.toLong() * rate / sampleRate).toInt()
        if (frames == 0 || nf == 0) return Pcm(ShortArray(0), rate, channels)
        val out = ShortArray(nf * channels)
        val ratio = sampleRate.toDouble() / rate
        for (j in 0 until nf) {
            val pos = j * ratio
            val i0 = pos.toInt().coerceAtMost(frames - 1)
            val i1 = (i0 + 1).coerceAtMost(frames - 1)
            val fr = (pos - i0).toFloat()
            for (c in 0 until channels) {
                val a = data[i0 * channels + c].toInt()
                val b = data[i1 * channels + c].toInt()
                out[j * channels + c] = (a + (b - a) * fr).roundToInt().toShort()
            }
        }
        return Pcm(out, rate, channels)
    }

    companion object {
        fun empty(rate: Int, channels: Int) = Pcm(ShortArray(0), rate, channels)
    }
}

data class EditResult(val pcm: Pcm, val selStart: Int, val selEnd: Int)

/** Growable ShortArray. */
class ShortBuilder(initial: Int = 1 shl 16) {
    private var buf = ShortArray(initial)
    var size = 0
        private set

    fun add(v: Short) { ensure(size + 1); buf[size++] = v }
    fun add(src: ShortArray, n: Int = src.size) {
        ensure(size + n)
        System.arraycopy(src, 0, buf, size, n)
        size += n
    }
    fun clear() { size = 0 }
    fun toArray(): ShortArray = buf.copyOf(size)

    private fun ensure(min: Int) {
        if (min <= buf.size) return
        val want = maxOf(min.toLong(), buf.size * 3L / 2).coerceAtMost(Int.MAX_VALUE - 8L)
        check(min <= want) { "audio too large" }
        buf = buf.copyOf(want.toInt())
    }
}

object TimeFmt {
    /** 1:05.250  /  0:03.5  /  1:02:03 */
    fun format(sec: Double, decimals: Int = 3): String {
        val neg = sec < 0
        val scale = 10.0.pow(decimals).toLong()
        val total = Math.round(abs(sec) * scale)
        val whole = total / scale
        val frac = total % scale
        val h = whole / 3600
        val m = (whole / 60) % 60
        val s = whole % 60
        val sb = StringBuilder()
        if (neg) sb.append('-')
        if (h > 0) sb.append(h).append(':').append(m.toString().padStart(2, '0')) else sb.append(m)
        sb.append(':').append(s.toString().padStart(2, '0'))
        if (decimals > 0) sb.append('.').append(frac.toString().padStart(decimals, '0'))
        return sb.toString()
    }
}
