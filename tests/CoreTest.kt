import com.hmclash.audiolab.core.*
import java.io.ByteArrayOutputStream
import java.util.Random
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.cos

var fails = 0
fun check(c: Boolean, msg: String) { if (!c) { println("  FAIL: $msg"); fails++ } else println("  ok: $msg") }
fun ramp(n: Int, ch: Int = 1, rate: Int = 8000) = Pcm(ShortArray(n * ch) { (it / ch).toShort() }, rate, ch)
fun sine(n: Int, f: Double, rate: Int, amp: Double = 0.5, ch: Int = 1) =
    Pcm(ShortArray(n * ch) { i -> (amp * 32767 * sin(2 * PI * f * (i / ch) / rate)).toInt().toShort() }, rate, ch)

/** amplitude of the f-Hz component of channel 0 over frames [from, to) */
fun ampAt(p: Pcm, f: Double, from: Int = 0, to: Int = p.frames): Double {
    var s = 0.0; var c = 0.0
    for (i in from until to) { val x = p.data[i * p.channels] / 32768.0; s += x * sin(2 * PI * f * i / p.sampleRate); c += x * cos(2 * PI * f * i / p.sampleRate) }
    return 2 * sqrt(s * s + c * c) / (to - from)
}
fun peakOf(p: Pcm, from: Int = 0, to: Int = p.frames): Double { var m = 0; for (i in from * p.channels until to * p.channels) m = maxOf(m, abs(p.data[i].toInt())); return m / 32768.0 }
fun rms(p: Pcm, from: Int, to: Int): Double { var s = 0.0; for (i in from until to) { val x = p.data[i * p.channels] / 32768.0; s += x * x }; return sqrt(s / (to - from)) }
fun zeroCrossFreq(p: Pcm, from: Int, to: Int): Double { var z = 0; for (i in from + 1 until to) if ((p.data[(i - 1) * p.channels] >= 0) != (p.data[i * p.channels] >= 0)) z++; return z / 2.0 / ((to - from).toDouble() / p.sampleRate) }
fun run(id: String, p: Pcm, s: Int, e: Int, vararg v: Double, ctx: EffectContext = EffectContext()): Pcm {
    val spec = Effects.byId(id)!!
    val vals = if (v.isNotEmpty()) v.toList().toDoubleArray() else spec.params.map { it.def }.toDoubleArray()
    return spec.run(p, s, e, vals, ctx)
}

fun main() {
    println("[Edit]")
    val p = ramp(100)
    val d = Edit.delete(p, 20, 50)
    check(d.frames == 70 && d.data[19].toInt() == 19 && d.data[20].toInt() == 50, "delete removes [20,50) and joins")
    check(Edit.delete(p, 50, 20).frames == 70, "delete accepts reversed range")
    check(Edit.delete(p, 5, 5) === p, "empty delete is a no-op")
    check(Edit.keep(p, 10, 30).frames == 20 && Edit.keep(p, 10, 30).data[0].toInt() == 10, "keep/trim")
    val ins = Edit.insert(p, 10, Pcm(shortArrayOf(-1, -2, -3), 8000, 1))
    check(ins.frames == 103 && ins.data[10].toInt() == -1 && ins.data[13].toInt() == 10, "insert at 10")
    val pad = Edit.insert(ramp(10), 15, Pcm(shortArrayOf(-7, -8), 8000, 1))
    check(pad.frames == 17 && pad.data.slice(10..14).all { it.toInt() == 0 } && pad.data[15].toInt() == -7, "insert past the end pads with silence")
    val toEmpty = Edit.insert(Pcm.empty(8000, 2), 0, ramp(10, 1, 4000))
    check(toEmpty.channels == 2 && toEmpty.frames == 20, "insert converts clip to the track's format")
    val mixed = Edit.insert(ramp(100, 2, 8000), 0, ramp(40, 1, 4000))
    check(mixed.channels == 2 && mixed.frames == 180, "insert converts mono 4k -> stereo 8k")
    val sil = Edit.silence(p, 10, 20)
    check(sil.data[9].toInt() == 9 && sil.data[10].toInt() == 0 && sil.data[19].toInt() == 0 && sil.data[20].toInt() == 20, "silence")
    check(p.data[10].toInt() == 10, "original untouched (immutability)")

    println("[Fx basics]")
    val loud = Pcm(shortArrayOf(1000, -1000, 20000, -20000), 8000, 1)
    val g6 = Fx.gain(loud, 0, 4, 6.0)
    check(abs(g6.data[0] - 1995) <= 2, "gain +6 dB ≈ x1.995")
    check(g6.data[2].toInt() == 32767 && g6.data[3].toInt() == -32768, "gain clips instead of wrapping")
    check(Fx.normalize(loud, 0, 4, 0.0).data[2].toInt() == 32767, "normalize to 0 dB hits full scale")
    check(Fx.normalize(Pcm(ShortArray(10), 8000, 1), 0, 10).data.all { it.toInt() == 0 }, "normalize on silence is safe")
    val ones = Pcm(ShortArray(11) { 10000 }, 8000, 1)
    check(Fx.fadeIn(ones, 0, 11).let { it.data[0].toInt() == 0 && it.data[10].toInt() == 10000 }, "fade in 0 -> 1")
    check(Fx.fadeOut(ones, 0, 11).let { it.data[0].toInt() == 10000 && it.data[10].toInt() == 0 }, "fade out 1 -> 0")
    check(Fx.reverse(ramp(6, 2), 1, 5).data.toList() == listOf<Short>(0,0, 4,4, 3,3, 2,2, 1,1, 5,5), "reverse keeps stereo pairs together")
    check(Fx.invert(Pcm(shortArrayOf(5, -32768), 8000, 1), 0, 2).data.toList() == listOf<Short>(-5, 32767), "invert handles -32768")

    println("[Pcm conversions]")
    check(Pcm(shortArrayOf(100, 300), 8000, 2).withChannels(1).data[0].toInt() == 200, "stereo -> mono average")
    check(ramp(3).withChannels(2).data.toList() == listOf<Short>(0,0,1,1,2,2), "mono -> stereo duplicate")
    check(ramp(1000).withSampleRate(16000).let { it.frames == 2000 && abs(it.data[1000].toInt() - 500) <= 1 }, "resample 8k -> 16k")

    println("[Project]")
    val pr1 = Project().addTrack("A", ramp(100, 1, 8000))
    check(pr1.sampleRate == 8000 && pr1.selected == 0, "first track fixes the project rate")
    val pr2 = pr1.addTrack("B", ramp(50, 2, 4000))
    check(pr2.tracks[1].pcm.sampleRate == 8000 && pr2.tracks[1].pcm.frames == 100 && pr2.selected == 1, "later tracks are resampled to the project rate and selected")
    check(pr2.totalFrames == 100 && pr2.tracks[0].id != pr2.tracks[1].id, "total length and unique ids")
    val pr3 = pr2.addTrack("C", ramp(10, 1, 8000))
    check(pr3.removeTrack(0).selected == 1 && pr3.removeTrack(2).selected == 1 && pr3.removeTrack(1).selected == 1, "remove keeps selection pointing at a valid track")
    check(Project().addTrack("x", ramp(5)).removeTrack(0).let { it.isEmpty && it.selected == 0 }, "removing the last track gives an empty project")
    val dup = pr3.duplicateTrack(0)
    check(dup.tracks.size == 4 && dup.selected == 1 && dup.tracks[1].pcm === dup.tracks[0].pcm && dup.tracks[1].id != dup.tracks[0].id, "duplicate shares the buffer, new id, selected")
    check(pr3.mapTrack(1) { it.copy(mute = true) }.tracks[1].mute && !pr3.tracks[1].mute, "mapTrack is non-destructive")

    println("[Mixer]")
    fun mono(v: Int, n: Int = 4) = Pcm(ShortArray(n) { v.toShort() }, 8000, 1)
    val tA = Track(1, "a", mono(1000)); val tB = Track(2, "b", mono(2000))
    val out = ShortArray(8)
    Mixer.mixChunk(listOf(tA, tB), 0, 4, out)
    check(out.toList() == listOf<Short>(3000,3000,3000,3000,3000,3000,3000,3000), "two mono tracks sum, centred")
    Mixer.mixChunk(listOf(tA.copy(gainDb = -6.0206f)), 0, 1, out)
    check(abs(out[0] - 500) <= 2, "-6 dB halves the level")
    Mixer.mixChunk(listOf(tA.copy(pan = -1f)), 0, 1, out)
    check(out[0].toInt() == 1000 && out[1].toInt() == 0, "pan hard left silences right")
    Mixer.mixChunk(listOf(tA.copy(pan = 1f)), 0, 1, out)
    check(out[0].toInt() == 0 && out[1].toInt() == 1000, "pan hard right silences left")
    Mixer.mixChunk(listOf(tA, tB.copy(mute = true)), 0, 1, out)
    check(out[0].toInt() == 1000, "muted track is silent")
    Mixer.mixChunk(listOf(tA, tB.copy(solo = true)), 0, 1, out)
    check(out[0].toInt() == 2000, "solo plays only the soloed track")
    Mixer.mixChunk(listOf(tA, tB.copy(solo = true, mute = true)), 0, 1, out)
    check(out[0].toInt() == 2000, "solo overrides mute on the same track")
    val clipped = Mixer.mixChunk(listOf(Track(1, "x", mono(30000)), Track(2, "y", mono(30000))), 0, 1, out)
    check(out[0].toInt() == 32767 && clipped == 2, "hard clips and reports clipped samples")
    val st = Track(3, "st", Pcm(shortArrayOf(100, 200), 8000, 2))
    Mixer.mixChunk(listOf(st), 0, 1, out)
    check(out[0].toInt() == 100 && out[1].toInt() == 200, "stereo track passes through")
    val long1 = Track(1, "l1", Pcm(ShortArray(40000) { (it % 1000).toShort() }, 8000, 1))
    val long2 = Track(2, "l2", Pcm(ShortArray(20000) { 5 }, 8000, 1))
    val md = Mixer.mixdown(Project(8000, listOf(long1, long2)), 100, 40000)
    var okMd = md.pcm.frames == 39900 && md.pcm.channels == 2
    for (f in listOf(0, 16283, 16284, 16285, 19899, 19900, 39899)) { val g = f + 100; val exp = (g % 1000) + (if (g < 20000) 5 else 0); if (md.pcm.data[f * 2].toInt() != exp) okMd = false }
    check(okMd, "mixdown across chunk boundaries and shorter tracks matches a direct sum")

    println("[Filters]  (frequency response measured on sine waves, 44.1 kHz)")
    val sr = 44100
    val s200 = sine(sr, 200.0, sr); val s1k = sine(sr, 1000.0, sr); val s8k = sine(sr, 8000.0, sr)
    check(ampAt(run("lowpass", s8k, 0, 0, 1000.0), 8000.0, 4000, 40000) < 0.5 * 0.03, "low-pass 1 kHz removes 8 kHz (> 30 dB)")
    check(ampAt(run("lowpass", s200, 0, 0, 1000.0), 200.0, 4000, 40000) in 0.47..0.52, "low-pass 1 kHz keeps 200 Hz")
    check(ampAt(run("highpass", s200, 0, 0, 1000.0), 200.0, 4000, 40000) < 0.5 * 0.05, "high-pass 1 kHz removes 200 Hz")
    check(ampAt(run("highpass", s8k, 0, 0, 1000.0), 8000.0, 4000, 40000) in 0.47..0.52, "high-pass 1 kHz keeps 8 kHz")
    val s100 = sine(sr, 100.0, sr)
    // small input level: a +12 dB boost of a 0.5-amplitude tone would clip at full scale
    check(ampAt(run("bass_treble", sine(sr, 100.0, sr, 0.1), 0, 0, 12.0, 0.0), 100.0, 4000, 40000) / 0.1 in 2.9..4.1, "bass +12 dB: 100 Hz boosted ~3x-4x (low shelf is still rising there)")
    check(ampAt(run("bass_treble", sine(sr, 40.0, sr, 0.1), 0, 0, 12.0, 0.0), 40.0, 4000, 40000) / 0.1 in 3.6..4.1, "bass +12 dB: 40 Hz gets the full ~4x")
    check(ampAt(run("bass_treble", s8k, 0, 0, 12.0, 0.0), 8000.0, 4000, 40000) / 0.5 in 0.95..1.05, "bass boost leaves 8 kHz alone")
    check(run("eq5", s1k, 0, 0, 0.0, 0.0, 0.0, 0.0, 0.0).data.contentEquals(s1k.data), "EQ with all bands at 0 dB is a bit-exact no-op")
    check(ampAt(run("eq5", sine(sr, 1000.0, sr, 0.1), 0, 0, 0.0, 0.0, 12.0, 0.0, 0.0), 1000.0, 4000, 40000) / 0.1 in 3.8..4.1, "EQ +12 dB at 1 kHz: a 1 kHz tone is boosted exactly ~3.98x")
    check(peakOf(run("gain", sine(sr, 1000.0, sr, 0.5), 0, 0, 12.0)) >= 0.999, "boosting past full scale clips at 16-bit full scale (documented behaviour)")
    val half = run("lowpass", s8k, 20000, 30000, 1000.0)
    check(half.data.slice(0 until 20000).toShortArray().contentEquals(s8k.data.copyOfRange(0, 20000)) && half.frames == s8k.frames, "effects only touch the selected range")

    println("[Dynamics]")
    val comp = run("compressor", sine(sr * 2, 440.0, sr, 0.9), 0, 0, -18.0, 4.0, 5.0, 100.0, 0.0)
    check(peakOf(comp, sr, sr * 2) in 0.17..0.25, "compressor: 0.9 peak over -18 dB @4:1 lands near 0.2 (got ${"%.3f".format(peakOf(comp, sr, sr * 2))})")
    val quiet = sine(sr, 440.0, sr, 0.05)
    check(peakOf(run("compressor", quiet, 0, 0, -18.0, 4.0, 5.0, 100.0, 0.0), 4000, sr).let { it in 0.048..0.052 }, "compressor leaves signals below the threshold alone")
    check(peakOf(run("limiter", sine(sr, 440.0, sr, 1.0), 0, 0, -6.0)) <= 0.5012, "limiter never exceeds its ceiling")
    check(peakOf(run("distortion", sine(sr, 440.0, sr, 1.0), 0, 0, 20.0)) <= 1.0 && ampAt(run("distortion", sine(sr, 440.0, sr, 0.01), 0, 0, 1.0), 440.0, 0, sr) / 0.01 in 0.9..1.4, "distortion stays bounded and is ~linear for small signals at low drive")

    println("[Echo / Reverb]")
    val imp = Pcm(ShortArray(8000).also { it[0] = 20000 }, 8000, 1)
    val ech = run("echo", imp, 0, 0, 12.5, 0.5)
    check(abs(ech.data[100] - 10000) <= 2 && abs(ech.data[200] - 5000) <= 2 && ech.data[50].toInt() == 0 && ech.frames == imp.frames, "echo: repeats at 100 / 200 samples with decay 0.5")
    val sn = sine(sr, 300.0, sr, 0.5)
    check(run("reverb", sn, 0, 0, 0.6, 0.5, 0.0).data.contentEquals(sn.data), "reverb with 0 % wet is a no-op")
    val tone = Pcm(ShortArray(sr) { i -> if (i < 4410) (16000 * sin(2 * PI * 440 * i / sr)).toInt().toShort() else 0 }, sr, 1)
    val rv = run("reverb", tone, 0, 0, 0.8, 0.3, 50.0)
    check(rms(rv, 9000, 20000) > 0.003 && rms(rv, 9000, 20000) < 0.3 && rv.frames == tone.frames, "reverb produces a decaying tail after the tone stops")
    check(rms(rv, 40000, 44000) < rms(rv, 9000, 13000), "reverb tail decays over time")

    println("[Speed / Tempo / Pitch]")
    val r = 22050
    val t440 = sine(r * 2, 440.0, r, 0.5)
    val sp = run("speed", t440, 0, 0, 2.0)
    check(abs(sp.frames - r) <= 2 && abs(zeroCrossFreq(sp, 1000, sp.frames - 1000) - 880.0) < 15.0, "varispeed x2: half the length, one octave up")
    val tp = run("tempo", t440, 0, 0, 1.5)
    check(abs(tp.frames - (r * 2 / 1.5).toInt()) <= 2, "tempo x1.5: length / 1.5 (${tp.frames} frames)")
    check(abs(zeroCrossFreq(tp, 4000, tp.frames - 4000) - 440.0) < 9.0, "tempo x1.5: pitch unchanged (${"%.1f".format(zeroCrossFreq(tp, 4000, tp.frames - 4000))} Hz)")
    check(peakOf(tp, 4000, tp.frames - 4000) in 0.4..0.56, "tempo x1.5: amplitude steady (no dips at the seams)")
    val tp2 = run("tempo", t440, 0, 0, 0.8)
    check(abs(tp2.frames - (r * 2 / 0.8).toInt()) <= 2 && abs(zeroCrossFreq(tp2, 4000, tp2.frames - 4000) - 440.0) < 9.0, "tempo x0.8: longer, same pitch")
    val up = run("pitch", t440, 0, 0, 12.0)
    check(up.frames == t440.frames && abs(zeroCrossFreq(up, 4000, up.frames - 4000) - 880.0) < 25.0, "pitch +12 semitones: same length, 880 Hz (${"%.1f".format(zeroCrossFreq(up, 4000, up.frames - 4000))})")
    val dn = run("pitch", t440, 0, 0, -12.0)
    check(dn.frames == t440.frames && abs(zeroCrossFreq(dn, 4000, dn.frames - 4000) - 220.0) < 8.0, "pitch -12 semitones: same length, 220 Hz (${"%.1f".format(zeroCrossFreq(dn, 4000, dn.frames - 4000))})")
    val partial = run("tempo", t440, 11025, 33075, 2.0)
    check(partial.frames == t440.frames - 11025 && partial.data.copyOfRange(0, 11025).contentEquals(t440.data.copyOfRange(0, 11025)), "tempo on a selection resizes only that part")

    println("[Noise reduction]")
    var thrown = false
    try { run("noise_profile", sine(5000, 100.0, r), 0, 500) } catch (e: IllegalArgumentException) { thrown = true }
    check(thrown, "noise profile from a too-short selection is rejected with a message")
    val rnd = Random(7)
    val noiseAmp = 0.05
    val sig = Pcm(ShortArray(r * 2) { i ->
        val noise = (rnd.nextDouble() * 2 - 1) * noiseAmp
        val tone = if (i >= r) 0.5 * sin(2 * PI * 1000 * i / r) else 0.0
        ((noise + tone) * 32767).toInt().toShort()
    }, r, 1)
    val ctx = EffectContext()
    run("noise_profile", sig, 0, r / 2, ctx = ctx)
    check(ctx.noise != null, "noise profile captured")
    val before = rms(sig, 3000, r - 3000)
    val cleaned = run("noise_reduce", sig, 0, 0, 18.0, 1.5, ctx = ctx)
    val after = rms(cleaned, 3000, r - 3000)
    println("  info: noise-only region RMS ${"%.4f".format(before)} -> ${"%.4f".format(after)}  (${"%.1f".format(20 * Math.log10(after / before))} dB)")
    check(after < before * 0.4, "noise-only part reduced by more than 8 dB")
    val toneBefore = ampAt(sig, 1000.0, r + 3000, 2 * r - 3000)
    val toneAfter = ampAt(cleaned, 1000.0, r + 3000, 2 * r - 3000)
    check(toneAfter > toneBefore * 0.9, "the 1 kHz tone survives (${"%.3f".format(toneBefore)} -> ${"%.3f".format(toneAfter)})")
    var maxErr = 0.0
    val id1 = Stft.process(FloatArray(10000) { (sin(it * 0.01) * 0.5).toFloat() }) { _, _ -> }
    for (i in id1.indices) maxErr = maxOf(maxErr, abs(id1[i] - (sin(i * 0.01) * 0.5).toFloat()).toDouble())
    check(maxErr < 1e-4, "STFT overlap-add with no processing is lossless (max error ${"%.1e".format(maxErr)})")
    thrown = false
    try { run("noise_reduce", sig, 0, 0) } catch (e: IllegalStateException) { thrown = true }
    check(thrown, "noise reduction without a profile is rejected with a message")

    println("[Truncate silence]")
    val tr = Pcm(ShortArray(8000 * 2) { i -> if (i < 4000 || i >= 12000) 10000 else 0 }, 8000, 1)
    val tcut = run("truncate_silence", tr, 0, 0, -40.0, 200.0, 50.0)
    check(tcut.frames == 4000 + 400 + 4000, "1 s of silence shortened to 50 ms (${tcut.frames} frames)")
    val short = Pcm(ShortArray(8000) { i -> if (i in 3000 until 3400) 0 else 10000 }, 8000, 1)
    check(run("truncate_silence", short, 0, 0, -40.0, 200.0, 50.0).frames == 8000 - 0 || run("truncate_silence", short, 0, 0, -40.0, 500.0, 50.0).frames == 8000, "silence shorter than the minimum is kept")

    println("[Generators]")
    val gt = run("gen_tone", Pcm.empty(44100, 1), 0, 0, 0.0, 1000.0, -6.0, 0.5)
    check(gt.frames == 22050 && peakOf(gt) in 0.49..0.51 && abs(zeroCrossFreq(gt, 0, gt.frames) - 1000.0) < 10.0, "tone: length, level and frequency")
    val gsq = run("gen_tone", Pcm.empty(8000, 1), 0, 0, 1.0, 100.0, 0.0, 0.5)
    check(gsq.data.all { it.toInt() == 32767 || it.toInt() == -32767 }, "square wave only has two levels")
    val gn = run("gen_tone", Pcm.empty(8000, 2), 0, 0, 3.0, 440.0, -6.0, 0.5)
    check(gn.channels == 2 && gn.frames == 4000 && rms(gn, 0, 4000) > 0.1, "white noise on a stereo track")
    val gs = run("gen_silence", ramp(1000, 1, 8000), 100, 200, 0.01)
    check(gs.frames == 1000 - 100 + 80 && gs.data[100].toInt() == 0 && gs.data[180].toInt() == 200, "silence replaces the selection")
    val gpad = run("gen_silence", ramp(100, 1, 8000), 150, 150, 0.01)
    check(gpad.frames == 150 + 80, "generating past the end pads first")

    println("[Effect catalog sanity]")
    val base = Pcm(ShortArray(r * 3 * 2) { i -> (((sin(i * 0.05) + (Random(i.toLong()).nextDouble() - 0.5) * 0.2) * 12000)).toInt().toShort() }, r, 2)
    var catalogOk = true
    val cctx = EffectContext()
    run("noise_profile", base, 0, 5000, ctx = cctx)
    for (spec in Effects.all) {
        try {
            val vals = spec.params.map { it.def }.toDoubleArray()
            val (s, e) = if (spec.id == "noise_profile") Pair(0, 5000) else Pair(0, 0)
            val o = spec.run(base, s, e, vals, cctx)
            val fine = o.channels == 2 && o.sampleRate == r && o.frames > 0 && (spec.resizes || o.frames == base.frames)
            if (!fine) { println("  FAIL: ${spec.id} produced channels=${o.channels} frames=${o.frames}"); catalogOk = false }
            // also at the extremes of every parameter
            for (k in spec.params.indices) for (ext in listOf(spec.params[k].min, spec.params[k].max)) {
                val v2 = vals.copyOf(); v2[k] = ext
                val o2 = spec.run(base.slice(0, r), s.coerceAtMost(r), e, v2, cctx)
                if (o2.frames <= 0) { println("  FAIL: ${spec.id} param $k=$ext gave empty output"); catalogOk = false }
            }
        } catch (ex: Exception) { println("  FAIL: ${spec.id} threw $ex"); catalogOk = false }
    }
    check(catalogOk, "all ${Effects.all.size} effects run on stereo audio with default and extreme parameters")
    check(Effects.all.map { it.id }.toSet().size == Effects.all.size, "effect ids are unique")

    println("[Peaks vs brute force]")
    val rr = Random(42)
    val big = Pcm(ShortArray(200_001 * 2) { (rr.nextInt(65536) - 32768).toShort() }, 44100, 2)
    val o2 = IntArray(2); var bad = 0
    repeat(2000) {
        val f0 = rr.nextInt(big.frames - 10); val f1 = f0 + 1 + rr.nextInt(minOf(5000, big.frames - f0 - 1)); val ch = rr.nextInt(2)
        var lo = Int.MAX_VALUE; var hi = Int.MIN_VALUE
        for (f in f0 until f1) { val v = big.data[f * 2 + ch].toInt(); if (v < lo) lo = v; if (v > hi) hi = v }
        big.peaks.minMax(ch, f0, f1, o2)
        if (f1 - f0 < 512) { if (o2[0] != lo || o2[1] != hi) bad++ } else if (o2[0] > lo || o2[1] < hi) bad++
    }
    check(bad == 0, "2000 random peak queries")

    println("[WAV round trip]")
    val src = Pcm(ShortArray(2000) { (it * 37 - 30000).toShort() }, 44100, 2)
    val bo = ByteArrayOutputStream(); Wav.write(src, bo)
    check(bo.size() == 44 + 4000 && Wav.parse(bo.toByteArray()).data.contentEquals(src.data), "write -> parse is lossless")

    println("[History on projects]")
    fun entry(vararg frames: Int): History.Entry {
        var pr = Project()
        for (f in frames) pr = pr.addTrack("t", ramp(f))
        return History.Entry(pr, 0, 0)
    }
    val h = History(maxBytes = 10_000, maxCount = 3)
    h.push(entry(10)); h.push(entry(20)); h.push(entry(30))
    check(h.canUndo && !h.canRedo, "can undo, cannot redo")
    check(h.undo(entry(99))!!.project.tracks[0].pcm.frames == 30 && h.canRedo, "undo returns latest snapshot, enables redo")
    check(h.redo(entry(30))!!.project.tracks[0].pcm.frames == 99, "redo returns the state undo replaced")
    h.push(entry(40)); h.push(entry(50)); h.push(entry(60))
    h.undo(entry(0)); h.undo(entry(0)); h.undo(entry(0))
    check(!h.canUndo, "count cap (3) drops the oldest")
    val shared = ramp(2000)       // 4000 bytes
    val hb = History(maxBytes = 5000, maxCount = 50)
    val base1 = Project().addTrack("a", shared)
    repeat(10) { hb.push(History.Entry(base1.mapTrack(0) { it.copy(gainDb = it.gainDb + 1f) }, 0, 0)) }
    var undone = 0; while (hb.undo(History.Entry(base1, 0, 0)) != null) undone++
    check(undone == 10, "snapshots sharing one buffer are counted once ($undone of 10 kept)")
    val hc = History(maxBytes = 5000, maxCount = 50)
    repeat(5) { k -> hc.push(History.Entry(Project().addTrack("a", ramp(1500 + k)), 0, 0)) }   // 5 distinct 3000-byte buffers
    undone = 0; while (hc.undo(History.Entry(base1, 0, 0)) != null) undone++
    check(undone == 1, "distinct big buffers are trimmed down to the byte cap but one step is always kept ($undone)")
    val hd = History(); hd.push(entry(5)); hd.undo(entry(6)); hd.push(entry(7))
    check(!hd.canRedo, "new edit clears redo")

    println("[ShortBuilder / TimeFmt]")
    val sb = ShortBuilder(4); for (i in 0 until 100) sb.add(i.toShort()); sb.add(ShortArray(50) { 7 }, 10)
    check(sb.size == 110 && sb.toArray()[99].toInt() == 99 && sb.toArray()[109].toInt() == 7, "grows past initial capacity")
    check(TimeFmt.format(65.25) == "1:05.250" && TimeFmt.format(3723.5, 1) == "1:02:03.5" && TimeFmt.format(59.9996) == "1:00.000", "time format")

    println(if (fails == 0) "\nALL CORE TESTS PASSED" else "\n$fails FAILED")
    if (fails != 0) System.exit(1)
}
