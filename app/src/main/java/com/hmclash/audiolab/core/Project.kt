package com.hmclash.audiolab.core

import kotlin.math.pow

/** One audio track. Tracks always start at time 0 and share the project's sample rate. */
data class Track(
    val id: Int,
    val name: String,
    val pcm: Pcm,
    val gainDb: Float = 0f,
    val pan: Float = 0f,          // -1 = full left .. +1 = full right (balance law, no centre attenuation)
    val mute: Boolean = false,
    val solo: Boolean = false,
)

/** Immutable multitrack project. Every edit produces a new Project that shares unchanged Pcm buffers. */
data class Project(
    val sampleRate: Int = 44100,
    val tracks: List<Track> = emptyList(),
    val selected: Int = 0,
    val nextId: Int = 1,
) {
    val isEmpty: Boolean get() = tracks.isEmpty()
    val totalFrames: Int get() = tracks.maxOfOrNull { it.pcm.frames } ?: 0
    val selectedTrack: Track? get() = tracks.getOrNull(selected)

    /** Adds a track and selects it. The first track fixes the project sample rate; later ones are resampled to it. */
    fun addTrack(name: String, pcm: Pcm): Project {
        val rate = if (tracks.isEmpty()) pcm.sampleRate else sampleRate
        val t = Track(nextId, name, pcm.withSampleRate(rate))
        return copy(sampleRate = rate, tracks = tracks + t, selected = tracks.size, nextId = nextId + 1)
    }

    fun removeTrack(i: Int): Project {
        if (i !in tracks.indices) return this
        val nt = tracks.filterIndexed { idx, _ -> idx != i }
        val sel = when {
            nt.isEmpty() -> 0
            i < selected -> selected - 1
            else -> minOf(selected, nt.size - 1)
        }
        return copy(tracks = nt, selected = sel)
    }

    fun duplicateTrack(i: Int): Project {
        val t = tracks.getOrNull(i) ?: return this
        val nt = tracks.toMutableList()
        nt.add(i + 1, t.copy(id = nextId, name = t.name + " 副本", solo = false))
        return copy(tracks = nt, selected = i + 1, nextId = nextId + 1)
    }

    fun mapTrack(i: Int, f: (Track) -> Track): Project {
        if (i !in tracks.indices) return this
        return copy(tracks = tracks.mapIndexed { idx, t -> if (idx == i) f(t) else t })
    }

    fun select(i: Int): Project = if (i in tracks.indices) copy(selected = i) else this
}

object Mixer {
    class MixResult(val pcm: Pcm, val clipped: Int)

    /** Solo wins over mute: if any track is soloed only soloed tracks play, otherwise every non-muted track. */
    fun audible(tracks: List<Track>): List<Track> =
        if (tracks.any { it.solo }) tracks.filter { it.solo } else tracks.filter { !it.mute }

    /**
     * Mixes [n] frames starting at project frame [start] into interleaved stereo [out], beginning at output frame
     * [outFrame]. Returns the number of clipped samples.
     */
    fun mixChunk(tracks: List<Track>, start: Int, n: Int, out: ShortArray, outFrame: Int = 0): Int {
        val acc = FloatArray(n * 2)
        for (t in audible(tracks)) {
            val p = t.pcm
            if (start >= p.frames || start < 0) continue
            val cnt = minOf(n, p.frames - start)
            val g = 10.0.pow(t.gainDb / 20.0).toFloat()
            val gl = g * (if (t.pan > 0f) 1f - t.pan else 1f)
            val gr = g * (if (t.pan < 0f) 1f + t.pan else 1f)
            val d = p.data
            if (p.channels == 1) {
                for (i in 0 until cnt) {
                    val v = d[start + i].toFloat()
                    acc[2 * i] += v * gl
                    acc[2 * i + 1] += v * gr
                }
            } else {
                for (i in 0 until cnt) {
                    val b = (start + i) * 2
                    acc[2 * i] += d[b] * gl
                    acc[2 * i + 1] += d[b + 1] * gr
                }
            }
        }
        var clipped = 0
        val o = outFrame * 2
        for (i in 0 until n * 2) {
            val v = Math.round(acc[i])
            when {
                v > 32767 -> { out[o + i] = 32767; clipped++ }
                v < -32768 -> { out[o + i] = -32768; clipped++ }
                else -> out[o + i] = v.toShort()
            }
        }
        return clipped
    }

    /** Renders frames [from, to) of the whole project to a stereo Pcm. */
    fun mixdown(project: Project, from: Int, to: Int): MixResult {
        val a = from.coerceAtLeast(0)
        val b = to.coerceAtLeast(a)
        val n = b - a
        val out = ShortArray(n * 2)
        var clipped = 0
        var done = 0
        val chunk = 16384
        while (done < n) {
            val m = minOf(chunk, n - done)
            clipped += mixChunk(project.tracks, a + done, m, out, done)
            done += m
        }
        return MixResult(Pcm(out, project.sampleRate, 2), clipped)
    }
}
