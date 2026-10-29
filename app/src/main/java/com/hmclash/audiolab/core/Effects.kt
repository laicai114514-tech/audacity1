package com.hmclash.audiolab.core

import java.util.Random
import kotlin.math.PI
import kotlin.math.floor
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

class Param(
    val label: String,
    val min: Double,
    val max: Double,
    val def: Double,
    val unit: String = "",
    /** 0 = continuous slider, otherwise the slider snaps to multiples of [step]. */
    val step: Double = 0.0,
)

/** State shared between effect invocations (currently the captured noise profile). */
class EffectContext(var noise: NoiseProfile? = null)

class EffectSpec(
    val id: String,
    val name: String,
    val category: String,
    val params: List<Param> = emptyList(),
    /** True when the output length can differ from the input length. */
    val resizes: Boolean = false,
    /**
     * Runs the effect on one track. [s]/[e] are the raw selection in frames (may be empty). Effects treat an empty
     * selection as "whole track"; generators treat it as an insertion point. Returns the complete new buffer.
     */
    val run: (p: Pcm, s: Int, e: Int, v: DoubleArray, ctx: EffectContext) -> Pcm,
)

object Effects {
    const val CAT_BASIC = "音量与淡化"
    const val CAT_EQ = "滤波与均衡"
    const val CAT_DYN = "动态"
    const val CAT_SPACE = "回声与混响"
    const val CAT_TIME = "速度与音调"
    const val CAT_NOISE = "降噪与清理"
    const val CAT_GEN = "生成"

    private fun db(x: Double) = 10.0.pow(x / 20.0)

    val all: List<EffectSpec> = listOf(
        EffectSpec("gain", "音量（放大/减小）", CAT_BASIC, listOf(Param("增益", -40.0, 40.0, 3.0, " dB"))) { p, s, e, v, _ ->
            val (a, b) = Dsp.effectRange(p, s, e); Fx.gain(p, a, b, v[0])
        },
        EffectSpec("normalize", "标准化", CAT_BASIC, listOf(Param("峰值目标", -20.0, 0.0, -1.0, " dB"))) { p, s, e, v, _ ->
            val (a, b) = Dsp.effectRange(p, s, e); Fx.normalize(p, a, b, v[0])
        },
        EffectSpec("fade_in", "淡入", CAT_BASIC) { p, s, e, _, _ -> val (a, b) = Dsp.effectRange(p, s, e); Fx.fadeIn(p, a, b) },
        EffectSpec("fade_out", "淡出", CAT_BASIC) { p, s, e, _, _ -> val (a, b) = Dsp.effectRange(p, s, e); Fx.fadeOut(p, a, b) },
        EffectSpec("reverse", "反转", CAT_BASIC) { p, s, e, _, _ -> val (a, b) = Dsp.effectRange(p, s, e); Fx.reverse(p, a, b) },
        EffectSpec("invert", "反相", CAT_BASIC) { p, s, e, _, _ -> val (a, b) = Dsp.effectRange(p, s, e); Fx.invert(p, a, b) },

        EffectSpec("lowpass", "低通滤波", CAT_EQ, listOf(Param("截止频率", 100.0, 20000.0, 4000.0, " Hz"))) { p, s, e, v, _ ->
            Dsp.process(p, s, e) { ch -> Dsp.filter(ch) { listOf(Dsp.Biquad.lowpass(p.sampleRate.toDouble(), v[0]), Dsp.Biquad.lowpass(p.sampleRate.toDouble(), v[0])) } }
        },
        EffectSpec("highpass", "高通滤波（去低频噪声）", CAT_EQ, listOf(Param("截止频率", 20.0, 5000.0, 80.0, " Hz"))) { p, s, e, v, _ ->
            Dsp.process(p, s, e) { ch -> Dsp.filter(ch) { listOf(Dsp.Biquad.highpass(p.sampleRate.toDouble(), v[0]), Dsp.Biquad.highpass(p.sampleRate.toDouble(), v[0])) } }
        },
        EffectSpec("bass_treble", "低音 / 高音", CAT_EQ,
            listOf(Param("低音（250 Hz 以下）", -15.0, 15.0, 0.0, " dB"), Param("高音（4 kHz 以上）", -15.0, 15.0, 0.0, " dB"))) { p, s, e, v, _ ->
            val sr = p.sampleRate.toDouble()
            Dsp.process(p, s, e) { ch -> Dsp.filter(ch) { listOf(Dsp.Biquad.lowShelf(sr, 250.0, v[0]), Dsp.Biquad.highShelf(sr, 4000.0, v[1])) } }
        },
        EffectSpec("eq5", "五段均衡器", CAT_EQ, listOf(
            Param("100 Hz", -15.0, 15.0, 0.0, " dB"), Param("400 Hz", -15.0, 15.0, 0.0, " dB"), Param("1 kHz", -15.0, 15.0, 0.0, " dB"),
            Param("4 kHz", -15.0, 15.0, 0.0, " dB"), Param("10 kHz", -15.0, 15.0, 0.0, " dB"))) { p, s, e, v, _ ->
            val sr = p.sampleRate.toDouble()
            Dsp.process(p, s, e) { ch ->
                Dsp.filter(ch) {
                    val list = ArrayList<Dsp.Biquad>()
                    if (v[0] != 0.0) list.add(Dsp.Biquad.lowShelf(sr, 100.0, v[0]))
                    if (v[1] != 0.0) list.add(Dsp.Biquad.peaking(sr, 400.0, 1.0, v[1]))
                    if (v[2] != 0.0) list.add(Dsp.Biquad.peaking(sr, 1000.0, 1.0, v[2]))
                    if (v[3] != 0.0) list.add(Dsp.Biquad.peaking(sr, 4000.0, 1.0, v[3]))
                    if (v[4] != 0.0 && 10000.0 < sr * 0.45) list.add(Dsp.Biquad.highShelf(sr, 10000.0, v[4]))
                    list
                }
            }
        },

        EffectSpec("compressor", "压缩器", CAT_DYN, listOf(
            Param("阈值", -60.0, 0.0, -18.0, " dB"), Param("压缩比", 1.0, 20.0, 3.0, " :1"),
            Param("启动时间", 1.0, 200.0, 10.0, " ms"), Param("释放时间", 10.0, 1000.0, 150.0, " ms"),
            Param("补偿增益", 0.0, 24.0, 0.0, " dB"))) { p, s, e, v, _ ->
            Dsp.process(p, s, e) { ch -> Dsp.compress(ch, p.sampleRate, v[0], v[1], v[2], v[3], v[4]) }
        },
        EffectSpec("limiter", "限幅器", CAT_DYN, listOf(Param("上限", -30.0, 0.0, -1.0, " dB"))) { p, s, e, v, _ ->
            Dsp.process(p, s, e) { ch -> Dsp.limit(ch, p.sampleRate, v[0]) }
        },
        EffectSpec("distortion", "失真", CAT_DYN, listOf(Param("强度", 1.0, 40.0, 8.0))) { p, s, e, v, _ ->
            Dsp.process(p, s, e) { ch -> Dsp.distort(ch, v[0]) }
        },

        EffectSpec("echo", "回声", CAT_SPACE, listOf(Param("延迟", 10.0, 2000.0, 300.0, " ms"), Param("衰减", 0.0, 0.95, 0.5))) { p, s, e, v, _ ->
            Dsp.process(p, s, e) { ch -> Dsp.echo(ch, (v[0] * p.sampleRate / 1000).roundToInt(), v[1].toFloat()) }
        },
        EffectSpec("reverb", "混响", CAT_SPACE, listOf(
            Param("房间大小", 0.0, 1.0, 0.6), Param("高频阻尼", 0.0, 1.0, 0.5), Param("混响比例", 0.0, 100.0, 30.0, " %"))) { p, s, e, v, _ ->
            Dsp.process(p, s, e) { ch -> Dsp.reverb(ch, p.sampleRate, v[0], v[1], v[2]) }
        },

        EffectSpec("speed", "变速（同时变调，像磁带）", CAT_TIME, listOf(Param("速度倍数", 0.25, 4.0, 1.25, " ×")), resizes = true) { p, s, e, v, _ ->
            val (a, b) = Dsp.effectRange(p, s, e)
            Dsp.join(p, a, b, Dsp.speed(Dsp.split(p, a, b), v[0]))
        },
        EffectSpec("tempo", "变速不变调", CAT_TIME, listOf(Param("速度倍数", 0.5, 2.0, 1.2, " ×")), resizes = true) { p, s, e, v, _ ->
            val (a, b) = Dsp.effectRange(p, s, e)
            Dsp.join(p, a, b, Dsp.tempo(Dsp.split(p, a, b), v[0]))
        },
        EffectSpec("pitch", "变调不变速", CAT_TIME, listOf(Param("半音", -12.0, 12.0, 2.0, " 半音", step = 1.0))) { p, s, e, v, _ ->
            Dsp.process(p, s, e) { ch -> Dsp.pitch(ch, 2.0.pow(v[0] / 12.0)) }
        },

        EffectSpec("noise_profile", "降噪第 1 步：获取噪声样本（先选一段纯噪声）", CAT_NOISE) { p, s, e, _, ctx ->
            val a = minOf(s, e).coerceIn(0, p.frames)
            val b = maxOf(s, e).coerceIn(0, p.frames)
            ctx.noise = NoiseProfile.from(p, a, b) ?: throw IllegalArgumentException("噪声样本太短，请选中至少约 0.1 秒的纯噪声")
            p
        },
        EffectSpec("noise_reduce", "降噪第 2 步：应用降噪", CAT_NOISE, listOf(
            Param("降噪量", 3.0, 40.0, 12.0, " dB"), Param("灵敏度", 0.5, 4.0, 1.5))) { p, s, e, v, ctx ->
            val prof = ctx.noise ?: throw IllegalStateException("请先获取噪声样本")
            Dsp.process(p, s, e) { ch -> Stft.reduceNoise(ch, prof, v[0], v[1]) }
        },
        EffectSpec("truncate_silence", "截断静音", CAT_NOISE, listOf(
            Param("静音阈值", -80.0, -10.0, -40.0, " dB"), Param("超过多久算静音", 50.0, 2000.0, 200.0, " ms"),
            Param("缩短后保留", 0.0, 1000.0, 50.0, " ms")), resizes = true) { p, s, e, v, _ ->
            val (a, b) = Dsp.effectRange(p, s, e)
            Dsp.join(p, a, b, Dsp.truncateSilence(Dsp.split(p, a, b), p.sampleRate, v[0], v[1], v[2]))
        },

        EffectSpec("gen_silence", "静音", CAT_GEN, listOf(Param("时长", 0.01, 60.0, 1.0, " 秒")), resizes = true) { p, s, e, v, _ ->
            generate(p, s, e, (v[0] * p.sampleRate).roundToInt()) { _, _ -> 0f }
        },
        EffectSpec("gen_tone", "音调 / 噪声", CAT_GEN, listOf(
            Param("波形（0 正弦 1 方波 2 锯齿 3 白噪声）", 0.0, 3.0, 0.0, "", step = 1.0), Param("频率", 20.0, 5000.0, 440.0, " Hz"),
            Param("幅度", -60.0, 0.0, -6.0, " dB"), Param("时长", 0.1, 60.0, 2.0, " 秒")), resizes = true) { p, s, e, v, _ ->
            val amp = db(v[2]).toFloat()
            val f = v[1]
            val sr = p.sampleRate.toDouble()
            val rnd = Random(12345)
            val kind = v[0].roundToInt()
            generate(p, s, e, (v[3] * p.sampleRate).roundToInt()) { _, i ->
                val ph = f * i / sr
                amp * when (kind) {
                    0 -> sin(2 * PI * ph).toFloat()
                    1 -> if (ph - floor(ph) < 0.5) 1f else -1f
                    2 -> (2.0 * (ph - floor(ph + 0.5))).toFloat()
                    else -> rnd.nextFloat() * 2f - 1f
                }
            }
        },
    )

    fun byId(id: String): EffectSpec? = all.firstOrNull { it.id == id }
    val categories: List<String> get() = all.map { it.category }.distinct()

    /** Replaces the selection [s, e) (or inserts at s) with [frames] generated frames. */
    private fun generate(p: Pcm, s: Int, e: Int, frames: Int, sample: (Int, Int) -> Float): Pcm {
        val n = maxOf(1, frames)
        val ch = p.channels
        val out = ShortArray(n * ch)
        for (i in 0 until n) for (c in 0 until ch) out[i * ch + c] = Math.round(sample(c, i) * 32767f).coerceIn(-32768, 32767).toShort()
        val from = minOf(s, e).coerceAtLeast(0)
        val to = maxOf(s, e).coerceAtLeast(0)
        return Edit.insert(Edit.delete(p, from, to), from, Pcm(out, p.sampleRate, ch))
    }
}
