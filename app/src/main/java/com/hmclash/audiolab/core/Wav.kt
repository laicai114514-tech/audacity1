package com.hmclash.audiolab.core

import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

object Wav {
    fun write(p: Pcm, out: OutputStream) {
        val dataLen = p.data.size.toLong() * 2
        require(dataLen + 36 <= 0xFFFFFFFFL) { "WAV 文件不能超过 4GB" }
        val ch = p.channels
        val h = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
        h.put("RIFF".toByteArray(Charsets.US_ASCII)); h.putInt((dataLen + 36).toInt())
        h.put("WAVE".toByteArray(Charsets.US_ASCII))
        h.put("fmt ".toByteArray(Charsets.US_ASCII)); h.putInt(16)
        h.putShort(1); h.putShort(ch.toShort()); h.putInt(p.sampleRate)
        h.putInt(p.sampleRate * ch * 2); h.putShort((ch * 2).toShort()); h.putShort(16)
        h.put("data".toByteArray(Charsets.US_ASCII)); h.putInt(dataLen.toInt())
        out.write(h.array(), 0, 44)

        val chunk = 32768
        val bb = ByteBuffer.allocate(chunk * 2).order(ByteOrder.LITTLE_ENDIAN)
        var pos = 0
        while (pos < p.data.size) {
            val n = minOf(chunk, p.data.size - pos)
            bb.clear()
            bb.asShortBuffer().put(p.data, pos, n)
            out.write(bb.array(), 0, n * 2)
            pos += n
        }
        out.flush()
    }

    /** Minimal 16-bit PCM WAV parser (used by tests). */
    fun parse(bytes: ByteArray): Pcm {
        val bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        require(String(bytes, 0, 4, Charsets.US_ASCII) == "RIFF" && String(bytes, 8, 4, Charsets.US_ASCII) == "WAVE") { "not a WAV" }
        var pos = 12
        var ch = 0
        var rate = 0
        while (pos + 8 <= bytes.size) {
            val id = String(bytes, pos, 4, Charsets.US_ASCII)
            val len = bb.getInt(pos + 4)
            if (id == "fmt ") {
                require(bb.getShort(pos + 8).toInt() == 1 && bb.getShort(pos + 22).toInt() == 16) { "only 16-bit PCM" }
                ch = bb.getShort(pos + 10).toInt()
                rate = bb.getInt(pos + 12)
            } else if (id == "data") {
                val n = len / 2
                val arr = ShortArray(n)
                bb.position(pos + 8)
                bb.asShortBuffer().get(arr)
                return Pcm(arr, rate, ch)
            }
            pos += 8 + len + (len and 1)
        }
        error("no data chunk")
    }
}
