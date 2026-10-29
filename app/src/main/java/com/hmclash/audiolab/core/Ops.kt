package com.hmclash.audiolab.core

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/** Structural edits. All functions return a new Pcm; inputs are never modified. */
object Edit {
    private fun range(p: Pcm, s: Int, e: Int): Pair<Int, Int> =
        Pair(min(s, e).coerceIn(0, p.frames), max(s, e).coerceIn(0, p.frames))

    fun delete(p: Pcm, s: Int, e: Int): Pcm {
        val (a, b) = range(p, s, e)
        if (a == b) return p
        val c = p.channels
        val out = ShortArray(p.data.size - (b - a) * c)
        System.arraycopy(p.data, 0, out, 0, a * c)
        System.arraycopy(p.data, b * c, out, a * c, p.data.size - b * c)
        return Pcm(out, p.sampleRate, c)
    }

    fun keep(p: Pcm, s: Int, e: Int): Pcm {
        val (a, b) = range(p, s, e)
        return p.slice(a, b)
    }

    /**
     * Insert [clip] at frame [at] (converted to p's channel count / sample rate). If [at] is past the end of p the gap
     * is filled with silence.
     */
    fun insert(p: Pcm, at: Int, clip: Pcm): Pcm {
        val c = clip.withChannels(p.channels).withSampleRate(p.sampleRate)
        if (c.frames == 0) return p
        val ch = p.channels
        val a = at.coerceAtLeast(0)
        val cut = minOf(a, p.frames)
        val out = ShortArray(maxOf(a, p.frames) * ch + c.data.size)
        System.arraycopy(p.data, 0, out, 0, cut * ch)
        System.arraycopy(c.data, 0, out, a * ch, c.data.size)
        System.arraycopy(p.data, cut * ch, out, a * ch + c.data.size, p.data.size - cut * ch)
        return Pcm(out, p.sampleRate, ch)
    }

    fun silence(p: Pcm, s: Int, e: Int): Pcm {
        val (a, b) = range(p, s, e)
        if (a == b) return p
        val out = p.data.copyOf()
        java.util.Arrays.fill(out, a * p.channels, b * p.channels, 0.toShort())
        return Pcm(out, p.sampleRate, p.channels)
    }
}

/** Effects applied to frames [s, e). */
object Fx {
    private fun range(p: Pcm, s: Int, e: Int): Pair<Int, Int> =
        Pair(min(s, e).coerceIn(0, p.frames), max(s, e).coerceIn(0, p.frames))

    private fun clip(v: Float): Short = Math.round(v).coerceIn(-32768, 32767).toShort()

    fun gain(p: Pcm, s: Int, e: Int, db: Double): Pcm {
        val (a, b) = range(p, s, e)
        if (a == b) return p
        return scale(p, a, b, 10.0.pow(db / 20.0).toFloat())
    }

    private fun scale(p: Pcm, a: Int, b: Int, g: Float): Pcm {
        val c = p.channels
        val out = p.data.copyOf()
        for (i in a * c until b * c) out[i] = clip(out[i] * g)
        return Pcm(out, p.sampleRate, c)
    }

    /** Scale so the loudest sample in the range reaches [targetDb] dBFS. */
    fun normalize(p: Pcm, s: Int, e: Int, targetDb: Double = -1.0): Pcm {
        val (a, b) = range(p, s, e)
        if (a == b) return p
        val c = p.channels
        var peak = 0
        for (i in a * c until b * c) { val v = abs(p.data[i].toInt()); if (v > peak) peak = v }
        if (peak == 0) return p
        val g = (32767.0 * 10.0.pow(targetDb / 20.0) / peak).toFloat()
        return scale(p, a, b, g)
    }

    fun fadeIn(p: Pcm, s: Int, e: Int): Pcm = fade(p, s, e, true)
    fun fadeOut(p: Pcm, s: Int, e: Int): Pcm = fade(p, s, e, false)

    private fun fade(p: Pcm, s: Int, e: Int, fadeIn: Boolean): Pcm {
        val (a, b) = range(p, s, e)
        val n = b - a
        if (n <= 0) return p
        val c = p.channels
        val out = p.data.copyOf()
        val denom = (n - 1).coerceAtLeast(1).toFloat()
        for (k in 0 until n) {
            val g0 = k / denom
            val g = if (fadeIn) g0 else 1f - g0
            for (ch in 0 until c) {
                val i = (a + k) * c + ch
                out[i] = clip(out[i] * g)
            }
        }
        return Pcm(out, p.sampleRate, c)
    }

    fun reverse(p: Pcm, s: Int, e: Int): Pcm {
        val (a, b) = range(p, s, e)
        if (b - a < 2) return p
        val c = p.channels
        val out = p.data.copyOf()
        for (k in 0 until (b - a)) for (ch in 0 until c) out[(a + k) * c + ch] = p.data[(b - 1 - k) * c + ch]
        return Pcm(out, p.sampleRate, c)
    }

    fun invert(p: Pcm, s: Int, e: Int): Pcm {
        val (a, b) = range(p, s, e)
        if (a == b) return p
        val c = p.channels
        val out = p.data.copyOf()
        for (i in a * c until b * c) out[i] = (-out[i].toInt()).coerceAtMost(32767).toShort()
        return Pcm(out, p.sampleRate, c)
    }
}
