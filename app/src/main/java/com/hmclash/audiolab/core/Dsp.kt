package com.hmclash.audiolab.core

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tanh

/** Pure signal-processing building blocks. Audio is handled as one FloatArray per channel, nominal range [-1, 1). */
object Dsp {
    /** Resolves the range an effect works on: the selection, or the whole buffer when nothing is selected. */
    fun effectRange(p: Pcm, s: Int, e: Int): Pair<Int, Int> {
        val a = min(s, e).coerceIn(0, p.frames)
        val b = max(s, e).coerceIn(0, p.frames)
        return if (b > a) Pair(a, b) else Pair(0, p.frames)
    }

    fun split(p: Pcm, a: Int, b: Int): Array<FloatArray> {
        val c = p.channels
        return Array(c) { ch -> FloatArray(b - a) { i -> p.data[(a + i) * c + ch] / 32768f } }
    }

    private fun toShort(v: Float): Short = Math.round(v * 32768f).coerceIn(-32768, 32767).toShort()

    /** Replaces frames [a, b) of p with [ch] (which may have a different length). */
    fun join(p: Pcm, a: Int, b: Int, ch: Array<FloatArray>): Pcm {
        val c = p.channels
        val newLen = ch[0].size
        val out = ShortArray((a + newLen + (p.frames - b)) * c)
        System.arraycopy(p.data, 0, out, 0, a * c)
        for (i in 0 until newLen) for (k in 0 until c) out[(a + i) * c + k] = toShort(ch[k][i])
        System.arraycopy(p.data, b * c, out, (a + newLen) * c, (p.frames - b) * c)
        return Pcm(out, p.sampleRate, c)
    }

    inline fun process(p: Pcm, s: Int, e: Int, f: (Array<FloatArray>) -> Array<FloatArray>): Pcm {
        val (a, b) = effectRange(p, s, e)
        if (b <= a) return p
        return join(p, a, b, f(split(p, a, b)))
    }

    // ---------------------------------------------------------------- filters

    class Biquad private constructor(
        private val b0: Double, private val b1: Double, private val b2: Double,
        private val a1: Double, private val a2: Double
    ) {
        private var x1 = 0.0; private var x2 = 0.0; private var y1 = 0.0; private var y2 = 0.0

        fun process(x: Double): Double {
            val y = b0 * x + b1 * x1 + b2 * x2 - a1 * y1 - a2 * y2
            x2 = x1; x1 = x; y2 = y1; y1 = y
            return y
        }

        companion object {
            private fun make(b0: Double, b1: Double, b2: Double, a0: Double, a1: Double, a2: Double) =
                Biquad(b0 / a0, b1 / a0, b2 / a0, a1 / a0, a2 / a0)

            fun lowpass(sr: Double, f: Double, q: Double = 0.7071): Biquad {
                val w = 2 * PI * f / sr; val c = cos(w); val al = sin(w) / (2 * q)
                return make((1 - c) / 2, 1 - c, (1 - c) / 2, 1 + al, -2 * c, 1 - al)
            }

            fun highpass(sr: Double, f: Double, q: Double = 0.7071): Biquad {
                val w = 2 * PI * f / sr; val c = cos(w); val al = sin(w) / (2 * q)
                return make((1 + c) / 2, -(1 + c), (1 + c) / 2, 1 + al, -2 * c, 1 - al)
            }

            fun peaking(sr: Double, f: Double, q: Double, gainDb: Double): Biquad {
                val w = 2 * PI * f / sr; val c = cos(w); val a = 10.0.pow(gainDb / 40); val al = sin(w) / (2 * q)
                return make(1 + al * a, -2 * c, 1 - al * a, 1 + al / a, -2 * c, 1 - al / a)
            }

            fun lowShelf(sr: Double, f: Double, gainDb: Double): Biquad {
                val w = 2 * PI * f / sr; val c = cos(w); val a = 10.0.pow(gainDb / 40)
                val al = sin(w) / 2 * sqrt(2.0); val sa = 2 * sqrt(a) * al
                return make(
                    a * ((a + 1) - (a - 1) * c + sa), 2 * a * ((a - 1) - (a + 1) * c), a * ((a + 1) - (a - 1) * c - sa),
                    (a + 1) + (a - 1) * c + sa, -2 * ((a - 1) + (a + 1) * c), (a + 1) + (a - 1) * c - sa
                )
            }

            fun highShelf(sr: Double, f: Double, gainDb: Double): Biquad {
                val w = 2 * PI * f / sr; val c = cos(w); val a = 10.0.pow(gainDb / 40)
                val al = sin(w) / 2 * sqrt(2.0); val sa = 2 * sqrt(a) * al
                return make(
                    a * ((a + 1) + (a - 1) * c + sa), -2 * a * ((a - 1) + (a + 1) * c), a * ((a + 1) + (a - 1) * c - sa),
                    (a + 1) - (a - 1) * c + sa, 2 * ((a - 1) - (a + 1) * c), (a + 1) - (a - 1) * c - sa
                )
            }
        }
    }

    /** Runs each channel through its own freshly built filter chain. */
    fun filter(ch: Array<FloatArray>, chain: () -> List<Biquad>): Array<FloatArray> {
        for (c in ch) {
            val fs = chain()
            for (i in c.indices) {
                var x = c[i].toDouble()
                for (f in fs) x = f.process(x)
                c[i] = x.toFloat()
            }
        }
        return ch
    }

    // ---------------------------------------------------------------- dynamics

    fun compress(ch: Array<FloatArray>, sr: Int, thresholdDb: Double, ratio: Double,
                 attackMs: Double, releaseMs: Double, makeupDb: Double): Array<FloatArray> {
        val n = ch[0].size
        val aA = exp(-1.0 / (attackMs * 0.001 * sr))
        val aR = exp(-1.0 / (releaseMs * 0.001 * sr))
        var gDb = 0.0
        for (i in 0 until n) {
            var peak = 0f
            for (c in ch) { val v = abs(c[i]); if (v > peak) peak = v }
            val lvDb = if (peak < 1e-6f) -120.0 else 20.0 * log10(peak.toDouble())
            val over = lvDb - thresholdDb
            val target = if (over > 0) -over * (1.0 - 1.0 / ratio) else 0.0
            val coef = if (target < gDb) aA else aR
            gDb = target + coef * (gDb - target)
            val g = 10.0.pow((gDb + makeupDb) / 20.0).toFloat()
            for (c in ch) c[i] *= g
        }
        return ch
    }

    fun limit(ch: Array<FloatArray>, sr: Int, thresholdDb: Double): Array<FloatArray> {
        compress(ch, sr, thresholdDb, 1000.0, 0.5, 80.0, 0.0)
        val lim = 10.0.pow(thresholdDb / 20.0).toFloat()
        for (c in ch) for (i in c.indices) c[i] = c[i].coerceIn(-lim, lim)
        return ch
    }

    fun distort(ch: Array<FloatArray>, drive: Double): Array<FloatArray> {
        val norm = tanh(drive)
        for (c in ch) for (i in c.indices) c[i] = (tanh(drive * c[i]) / norm).toFloat()
        return ch
    }

    // ---------------------------------------------------------------- time based

    /** y[n] = x[n] + decay * y[n - delay] */
    fun echo(ch: Array<FloatArray>, delay: Int, decay: Float): Array<FloatArray> {
        val d = max(1, delay)
        for (c in ch) {
            val buf = FloatArray(d)
            var pos = 0
            for (i in c.indices) {
                val y = c[i] + decay * buf[pos]
                buf[pos] = y
                pos = if (pos + 1 >= d) 0 else pos + 1
                c[i] = y
            }
        }
        return ch
    }

    private class Comb(size: Int) {
        private val buf = FloatArray(size); private var idx = 0; private var store = 0f
        fun process(inp: Float, feedback: Float, damp: Float): Float {
            val out = buf[idx]
            store = out * (1f - damp) + store * damp
            buf[idx] = inp + store * feedback
            idx = if (idx + 1 >= buf.size) 0 else idx + 1
            return out
        }
    }

    private class AllPass(size: Int) {
        private val buf = FloatArray(size); private var idx = 0
        fun process(inp: Float): Float {
            val bo = buf[idx]
            val out = -inp + bo
            buf[idx] = inp + bo * 0.5f
            idx = if (idx + 1 >= buf.size) 0 else idx + 1
            return out
        }
    }

    /** Freeverb-style reverb (8 parallel damped combs + 4 series all-passes per channel). */
    fun reverb(ch: Array<FloatArray>, sr: Int, room: Double, damp: Double, wetPercent: Double): Array<FloatArray> {
        val combT = intArrayOf(1116, 1188, 1277, 1356, 1422, 1491, 1557, 1617)
        val apT = intArrayOf(556, 441, 341, 225)
        val scale = sr / 44100.0
        val feedback = (room * 0.28 + 0.7).toFloat()
        val d = (damp * 0.4).toFloat()
        val wet = (wetPercent / 100.0).toFloat()
        val dry = 1f - wet
        val nc = ch.size
        val n = ch[0].size
        val combs = Array(nc) { c -> Array(8) { i -> Comb(max(1, ((combT[i] + if (c == 1) 23 else 0) * scale).roundToInt())) } }
        val aps = Array(nc) { c -> Array(4) { i -> AllPass(max(1, ((apT[i] + if (c == 1) 23 else 0) * scale).roundToInt())) } }
        val src = Array(nc) { ch[it].copyOf() }
        for (i in 0 until n) {
            var sum = 0f
            for (c in 0 until nc) sum += src[c][i]
            val inp = sum / nc * 0.03f
            for (c in 0 until nc) {
                var acc = 0f
                for (cb in combs[c]) acc += cb.process(inp, feedback, d)
                for (ap in aps[c]) acc = ap.process(acc)
                ch[c][i] = src[c][i] * dry + acc * 3f * wet
            }
        }
        return ch
    }

    /** Varispeed: plays the audio [factor] times faster (shorter and higher). Linear interpolation. */
    fun speed(ch: Array<FloatArray>, factor: Double): Array<FloatArray> {
        val n = ch[0].size
        val outN = max(1, (n / factor).toInt())
        return Array(ch.size) { c ->
            val x = ch[c]
            FloatArray(outN) { j ->
                val pos = j * factor
                val i0 = min(pos.toInt(), n - 1)
                val i1 = min(i0 + 1, n - 1)
                val fr = (pos - i0).toFloat()
                x[i0] + (x[i1] - x[i0]) * fr
            }
        }
    }

    /** WSOLA time stretch: [tempo] > 1 is faster/shorter, pitch unchanged. */
    fun tempo(ch: Array<FloatArray>, tempo: Double): Array<FloatArray> {
        val n = ch[0].size
        val nWin = 2048
        if (n < nWin * 2 || abs(tempo - 1.0) < 1e-6) return Array(ch.size) { ch[it].copyOf() }
        val hs = nWin / 2
        val tol = 512
        val ha = hs * tempo
        val outLen = max(1, (n / tempo).toInt())
        val out = Array(ch.size) { FloatArray(outLen + nWin) }
        val win = FloatArray(nWin) { (0.5 - 0.5 * cos(2 * PI * it / nWin)).toFloat() }
        val mono = FloatArray(n) { i -> var s = 0f; for (c in ch) s += c[i]; s / ch.size }

        var prev = 0
        for (i in 0 until nWin) {
            val w = if (i < hs) 1f else win[i]
            for (c in ch.indices) out[c][i] += ch[c][i] * w
        }
        var k = 1
        while (k * hs < outLen) {
            val outPos = k * hs
            val ideal = min((k * ha).toInt(), n - nWin)
            val nat = prev + hs
            val lo = max(0, ideal - tol)
            val hi = min(n - nWin, ideal + tol)
            var energyNat = 0.0
            var j = 0
            while (j < hs) { energyNat += mono[nat + j].toDouble() * mono[nat + j]; j += 4 }
            var best = ideal
            var bestScore = -Double.MAX_VALUE
            for (cand in lo..hi) {
                var sum = 0.0
                var ec = 0.0
                j = 0
                while (j < hs) {
                    val a = mono[cand + j].toDouble()
                    sum += a * mono[nat + j]
                    ec += a * a
                    j += 4
                }
                val score = sum / sqrt(ec * energyNat + 1e-9)
                if (score > bestScore) { bestScore = score; best = cand }
            }
            for (i in 0 until nWin) {
                val w = win[i]
                for (c in ch.indices) out[c][outPos + i] += ch[c][best + i] * w
            }
            prev = best
            k++
        }
        return Array(ch.size) { out[it].copyOf(outLen) }
    }

    /** Pitch shift by [ratio] (2.0 = one octave up) keeping the duration. */
    fun pitch(ch: Array<FloatArray>, ratio: Double): Array<FloatArray> {
        if (abs(ratio - 1.0) < 1e-9) return ch
        val stretched = tempo(ch, 1.0 / ratio)
        val shifted = speed(stretched, ratio)
        val n = ch[0].size
        return Array(ch.size) { shifted[it].copyOf(n) }
    }

    /** Shortens every run of near-silence longer than [minMs] down to [keepMs]. */
    fun truncateSilence(ch: Array<FloatArray>, sr: Int, thresholdDb: Double, minMs: Double, keepMs: Double): Array<FloatArray> {
        val n = ch[0].size
        val thr = 10.0.pow(thresholdDb / 20.0).toFloat()
        val minLen = max(1, (minMs * sr / 1000).toInt())
        val keep = min((keepMs * sr / 1000).toInt(), minLen)
        val keepIdx = BooleanArray(n) { true }
        var i = 0
        while (i < n) {
            var quiet = true
            for (c in ch) if (abs(c[i]) >= thr) { quiet = false; break }
            if (!quiet) { i++; continue }
            var j = i
            while (j < n) {
                var q = true
                for (c in ch) if (abs(c[j]) >= thr) { q = false; break }
                if (!q) break
                j++
            }
            if (j - i >= minLen) for (k in (i + keep) until j) keepIdx[k] = false
            i = j
        }
        var count = 0
        for (b in keepIdx) if (b) count++
        return Array(ch.size) { c ->
            val out = FloatArray(count)
            var o = 0
            for (k in 0 until n) if (keepIdx[k]) out[o++] = ch[c][k]
            out
        }
    }
}

/** Radix-2 complex FFT of fixed size. */
class Fft(val n: Int) {
    private val cosT = DoubleArray(n / 2) { cos(2 * PI * it / n) }
    private val sinT = DoubleArray(n / 2) { sin(2 * PI * it / n) }
    private val rev = IntArray(n)

    init {
        require(n >= 2 && (n and (n - 1)) == 0) { "FFT size must be a power of two" }
        val bits = Integer.numberOfTrailingZeros(n)
        for (i in 0 until n) rev[i] = Integer.reverse(i) ushr (32 - bits)
    }

    fun forward(re: DoubleArray, im: DoubleArray) = transform(re, im, false)

    fun inverse(re: DoubleArray, im: DoubleArray) {
        transform(re, im, true)
        for (i in 0 until n) { re[i] /= n; im[i] /= n }
    }

    private fun transform(re: DoubleArray, im: DoubleArray, inv: Boolean) {
        for (i in 0 until n) {
            val j = rev[i]
            if (j > i) {
                val tr = re[i]; re[i] = re[j]; re[j] = tr
                val ti = im[i]; im[i] = im[j]; im[j] = ti
            }
        }
        var len = 2
        while (len <= n) {
            val half = len / 2
            val step = n / len
            var i = 0
            while (i < n) {
                for (j in 0 until half) {
                    val wr = cosT[j * step]
                    val wi = if (inv) sinT[j * step] else -sinT[j * step]
                    val a = i + j
                    val b = a + half
                    val xr = re[b] * wr - im[b] * wi
                    val xi = re[b] * wi + im[b] * wr
                    re[b] = re[a] - xr; im[b] = im[a] - xi
                    re[a] += xr; im[a] += xi
                }
                i += len
            }
            len *= 2
        }
    }
}

/** Average magnitude spectrum of a noise-only passage (FFT size [Stft.N]). */
class NoiseProfile(val mag: FloatArray) {
    companion object {
        fun from(p: Pcm, a: Int, b: Int): NoiseProfile? {
            if (b - a < Stft.N) return null
            val ch = Dsp.split(p, a, b)
            val n = b - a
            val mono = FloatArray(n) { i -> var s = 0f; for (c in ch) s += c[i]; s / ch.size }
            val fft = Fft(Stft.N)
            val re = DoubleArray(Stft.N)
            val im = DoubleArray(Stft.N)
            val acc = DoubleArray(Stft.N / 2 + 1)
            var frames = 0
            var pos = 0
            while (pos + Stft.N <= n) {
                for (i in 0 until Stft.N) { re[i] = mono[pos + i] * Stft.window[i]; im[i] = 0.0 }
                fft.forward(re, im)
                for (k in 0..Stft.N / 2) acc[k] += hypot(re[k], im[k])
                frames++
                pos += Stft.HOP
            }
            if (frames == 0) return null
            return NoiseProfile(FloatArray(acc.size) { (acc[it] / frames).toFloat() })
        }
    }
}

object Stft {
    const val N = 2048
    const val HOP = 512
    val window = DoubleArray(N) { 0.5 - 0.5 * cos(2 * PI * it / N) }

    /** Overlap-add STFT; [frame] edits the spectrum of each frame in place. With an identity [frame] this is lossless. */
    fun process(x: FloatArray, frame: (re: DoubleArray, im: DoubleArray) -> Unit): FloatArray {
        val n = x.size
        val padded = n + 2 * N
        val out = DoubleArray(padded)
        val re = DoubleArray(N)
        val im = DoubleArray(N)
        val fft = Fft(N)
        var pos = 0
        while (pos + N <= padded) {
            for (i in 0 until N) {
                val idx = pos + i - N
                re[i] = if (idx in 0 until n) x[idx] * window[i] else 0.0
                im[i] = 0.0
            }
            fft.forward(re, im)
            frame(re, im)
            fft.inverse(re, im)
            for (i in 0 until N) out[pos + i] += re[i] * window[i]
            pos += HOP
        }
        val norm = 1.5   // sum of squared Hann windows at 75% overlap
        return FloatArray(n) { (out[it + N] / norm).toFloat() }
    }

    /** Spectral subtraction against [profile]. [reductionDb] is the maximum attenuation, [alpha] the over-subtraction. */
    fun reduceNoise(ch: Array<FloatArray>, profile: NoiseProfile, reductionDb: Double, alpha: Double): Array<FloatArray> {
        val floor = 10.0.pow(-reductionDb / 20.0)
        val bins = N / 2 + 1
        val g = DoubleArray(bins)
        return Array(ch.size) { c ->
            process(ch[c]) { re, im ->
                for (k in 0 until bins) {
                    val m = hypot(re[k], im[k])
                    g[k] = max(floor, 1.0 - alpha * profile.mag[k] / (m + 1e-12))
                }
                for (k in 0 until bins) {
                    val lo = g[max(0, k - 1)]; val hi = g[min(bins - 1, k + 1)]
                    val gs = (lo + g[k] + hi) / 3.0
                    re[k] *= gs; im[k] *= gs
                    if (k in 1 until N / 2) { re[N - k] *= gs; im[N - k] *= gs }
                }
            }
        }
    }
}
