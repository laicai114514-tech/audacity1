package com.hmclash.audiolab.core

/** Per-channel min/max pyramid (one level, 256-frame blocks) so drawing a zoomed-out view stays fast. */
class PeakCache(p: Pcm) {
    private val data = p.data
    private val channels = p.channels
    private val frames = p.frames
    private val blockCount = (frames + BLOCK - 1) / BLOCK
    private val mins = Array(channels) { ShortArray(blockCount) }
    private val maxs = Array(channels) { ShortArray(blockCount) }

    init {
        for (b in 0 until blockCount) {
            val f0 = b * BLOCK
            val f1 = minOf(frames, f0 + BLOCK)
            for (ch in 0 until channels) {
                var lo = Short.MAX_VALUE
                var hi = Short.MIN_VALUE
                var i = f0 * channels + ch
                for (f in f0 until f1) {
                    val v = data[i]
                    if (v < lo) lo = v
                    if (v > hi) hi = v
                    i += channels
                }
                mins[ch][b] = lo
                maxs[ch][b] = hi
            }
        }
    }

    /** Writes min/max of frames [f0, f1) for [ch] into out[0], out[1]. Returns false when the range holds no data. */
    fun minMax(ch: Int, f0: Int, f1: Int, out: IntArray): Boolean {
        val a = f0.coerceAtLeast(0)
        val b = maxOf(f1, a + 1).coerceAtMost(frames)
        if (a >= b) return false
        var lo = Int.MAX_VALUE
        var hi = Int.MIN_VALUE
        if (b - a < BLOCK * 2) {
            var i = a * channels + ch
            for (f in a until b) {
                val v = data[i].toInt()
                if (v < lo) lo = v
                if (v > hi) hi = v
                i += channels
            }
        } else {
            val bs = a / BLOCK
            val be = (b - 1) / BLOCK
            val mn = mins[ch]
            val mx = maxs[ch]
            for (k in bs..be) {
                if (mn[k] < lo) lo = mn[k].toInt()
                if (mx[k] > hi) hi = mx[k].toInt()
            }
        }
        out[0] = lo
        out[1] = hi
        return true
    }

    companion object { const val BLOCK = 256 }
}
