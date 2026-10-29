package com.hmclash.audiolab.ui

import android.app.Application
import android.net.Uri
import android.provider.OpenableColumns
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.hmclash.audiolab.audio.Decoder
import com.hmclash.audiolab.audio.Exporter
import com.hmclash.audiolab.audio.Player
import com.hmclash.audiolab.audio.Recorder
import com.hmclash.audiolab.core.Edit
import com.hmclash.audiolab.core.EffectContext
import com.hmclash.audiolab.core.EffectSpec
import com.hmclash.audiolab.core.Effects
import com.hmclash.audiolab.core.History
import com.hmclash.audiolab.core.Mixer
import com.hmclash.audiolab.core.Pcm
import com.hmclash.audiolab.core.Project
import com.hmclash.audiolab.core.ShortBuilder
import com.hmclash.audiolab.core.Track
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.max
import kotlin.math.min

/** Result of a background edit: the new project and the selection to show afterwards. */
class EditOut(val project: Project, val selStart: Int, val selEnd: Int)

class EditorViewModel(application: Application) : AndroidViewModel(application) {
    private val ctx: Application get() = getApplication()

    // ---- observable state -------------------------------------------------
    var project by mutableStateOf(Project()); private set
    var selStart by mutableIntStateOf(0); private set      // frames; selStart == selEnd means "caret only"
    var selEnd by mutableIntStateOf(0); private set
    var viewStart by mutableDoubleStateOf(0.0); private set // first visible frame
    var framesPerPx by mutableDoubleStateOf(64.0); private set
    var viewWidthPx by mutableIntStateOf(0); private set
    var allTracks by mutableStateOf(false)                  // edits/effects apply to every track instead of the selected one
    var overdub by mutableStateOf(false)                    // play the other tracks while recording
    var playing by mutableStateOf(false); private set
    var playPos by mutableIntStateOf(0); private set
    var recording by mutableStateOf(false); private set
    var recLevel by mutableFloatStateOf(0f); private set
    var recSeconds by mutableDoubleStateOf(0.0); private set
    var busy by mutableStateOf<String?>(null); private set
    var message by mutableStateOf<String?>(null)
    var canUndo by mutableStateOf(false); private set
    var canRedo by mutableStateOf(false); private set
    var hasClipboard by mutableStateOf(false); private set
    var hasNoise by mutableStateOf(false); private set

    // ---- internals ---------------------------------------------------------
    private val history = History()
    private var clipboard: Pcm? = null
    private val noiseCtx = EffectContext()
    private val player = Player()
    private val recorder = Recorder()
    private var playJob: Job? = null
    private var playGen = 0
    private var recJob: Job? = null
    private var recRate = 44100
    private var recLead = 0
    private val recSink = ShortBuilder()

    val totalFrames: Int get() = project.totalFrames
    val selMin: Int get() = min(selStart, selEnd)
    val selMax: Int get() = max(selStart, selEnd)
    val maxViewStart: Double get() = (totalFrames - viewWidthPx * framesPerPx).coerceAtLeast(0.0)
    private val idle: Boolean get() = busy == null && !recording

    // ---- view / selection --------------------------------------------------
    fun frameAt(px: Float): Int = (viewStart + px * framesPerPx).toInt().coerceIn(0, totalFrames)

    fun setViewWidth(w: Int) {
        if (w <= 0 || w == viewWidthPx) return
        val first = viewWidthPx == 0
        viewWidthPx = w
        if (first && !project.isEmpty) zoomFit() else clampView()
    }

    private fun clampView() { viewStart = viewStart.coerceIn(0.0, maxViewStart) }
    private fun maxFpp(): Double = max(totalFrames.toDouble() / max(viewWidthPx, 1), MIN_FPP)

    fun zoomFit() {
        if (project.isEmpty || viewWidthPx == 0) return
        framesPerPx = maxFpp()
        viewStart = 0.0
    }

    fun zoomBy(factor: Double, anchorPx: Float) {
        if (project.isEmpty || viewWidthPx == 0 || factor <= 0.0) return
        val anchorFrame = viewStart + anchorPx * framesPerPx
        framesPerPx = (framesPerPx / factor).coerceIn(MIN_FPP, maxFpp())
        viewStart = anchorFrame - anchorPx * framesPerPx
        clampView()
    }

    fun zoomIn() = zoomBy(2.0, viewWidthPx / 2f)
    fun zoomOut() = zoomBy(0.5, viewWidthPx / 2f)

    fun zoomToSelection() {
        if (selMax <= selMin || viewWidthPx == 0) { message = "请先选择一段音频"; return }
        val len = selMax - selMin
        framesPerPx = (len * 1.1 / viewWidthPx).coerceIn(MIN_FPP, maxFpp())
        viewStart = selMin - len * 0.05
        clampView()
    }

    fun scrollTo(v: Double) { viewStart = v; clampView() }
    fun setCaret(frame: Int) { val f = frame.coerceIn(0, totalFrames); selStart = f; selEnd = f }
    fun setSelection(a: Int, b: Int) {
        selStart = min(a, b).coerceIn(0, totalFrames)
        selEnd = max(a, b).coerceIn(0, totalFrames)
    }
    fun selectAll() { if (!project.isEmpty) { selStart = 0; selEnd = totalFrames } }
    fun goToStart() { setCaret(0); viewStart = 0.0 }

    // ---- tracks ------------------------------------------------------------
    fun selectTrack(i: Int) { project = project.select(i) }

    private fun updateTrack(i: Int, f: (Track) -> Track) {
        if (busy != null) return
        project = project.mapTrack(i, f)
    }

    fun toggleMute(i: Int) = updateTrack(i) { it.copy(mute = !it.mute) }
    fun toggleSolo(i: Int) = updateTrack(i) { it.copy(solo = !it.solo) }
    fun setTrackGain(i: Int, db: Float) = updateTrack(i) { it.copy(gainDb = db) }
    fun setTrackPan(i: Int, pan: Float) = updateTrack(i) { it.copy(pan = pan.coerceIn(-1f, 1f)) }
    fun renameTrack(i: Int, name: String) = updateTrack(i) { it.copy(name = name.ifBlank { it.name }) }

    private fun commit(np: Project) {
        history.push(History.Entry(project, selStart, selEnd))
        project = np
        clampView()
        syncHistory()
    }

    fun removeTrack(i: Int) {
        if (!idle) return
        stopPlayback()
        commit(project.removeTrack(i))
        if (project.isEmpty) { selStart = 0; selEnd = 0; viewStart = 0.0 }
    }

    fun duplicateTrack(i: Int) {
        if (!idle) return
        stopPlayback()
        commit(project.duplicateTrack(i))
    }

    /** Renders every audible track into one new stereo track (originals are kept). */
    fun mixToNewTrack() {
        if (project.tracks.size < 2) { message = "至少需要两条轨道才能混缩"; return }
        edit("正在混缩…") { pr, s, e ->
            val r = Mixer.mixdown(pr, 0, pr.totalFrames)
            if (r.clipped > 0) message = "混缩有 ${r.clipped} 处削波，建议先降低轨道音量"
            EditOut(pr.addTrack("混缩", r.pcm), s, e)
        }
    }

    // ---- file --------------------------------------------------------------
    fun open(uri: Uri) {
        if (recording) { message = "请先停止录音"; return }
        if (busy != null) return
        stopPlayback()
        val snapshot = project
        val before = History.Entry(snapshot, selStart, selEnd)
        viewModelScope.launch {
            busy = "正在载入…"
            try {
                val name = displayName(uri).let { it.substringBeforeLast('.', it) }
                val np = withContext(Dispatchers.IO) {
                    snapshot.addTrack(name, Decoder.decode(ctx, uri)).also { r -> r.tracks.forEach { it.pcm.peaks } }
                }
                history.push(before)
                project = np
                if (snapshot.isEmpty) { selStart = 0; selEnd = 0; zoomFit() } else clampView()
                syncHistory()
            } catch (e: CancellationException) {
                throw e
            } catch (e: OutOfMemoryError) {
                message = "文件太大，内存不足"
            } catch (e: Exception) {
                message = "无法打开：${e.message ?: e.javaClass.simpleName}"
            } finally {
                busy = null
            }
        }
    }

    fun newProject() {
        if (!idle) return
        stopPlayback()
        history.clear()
        project = Project()
        selStart = 0; selEnd = 0; viewStart = 0.0
        syncHistory()
    }

    private fun displayName(uri: Uri): String {
        try {
            ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val i = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (i >= 0) return c.getString(i) ?: "音频"
                }
            }
        } catch (_: Exception) {}
        return uri.lastPathSegment ?: "音频"
    }

    fun suggestedName(ext: String): String {
        val base = if (project.tracks.size == 1) project.tracks[0].name else "混音"
        return "$base.$ext"
    }

    fun exportWav(uri: Uri) = export("WAV") { Exporter.wav(ctx, uri, it) }
    fun exportM4a(uri: Uri) = export("M4A") { Exporter.m4a(ctx, uri, it) }

    private fun export(kind: String, writer: (Pcm) -> Unit) {
        if (project.isEmpty) { message = "没有可导出的音频"; return }
        if (!idle) return
        stopPlayback()
        val pr = project
        val s = selMin
        val e = selMax
        viewModelScope.launch {
            busy = "正在导出 $kind…"
            try {
                val clipped = withContext(Dispatchers.IO) {
                    val from = if (e > s) s else 0
                    val to = if (e > s) e else pr.totalFrames
                    val r = Mixer.mixdown(pr, from, to)
                    writer(r.pcm)
                    r.clipped
                }
                message = "已导出 $kind（${if (e > s) "选区" else "全部"}，混音 ${Mixer.audible(pr.tracks).size} 轨）" +
                    if (clipped > 0) "；有 $clipped 处削波，建议降低轨道音量" else ""
            } catch (e2: CancellationException) {
                throw e2
            } catch (e2: Exception) {
                message = "导出失败：${e2.message ?: e2.javaClass.simpleName}"
            } finally {
                busy = null
            }
        }
    }

    // ---- editing -----------------------------------------------------------
    private fun targets(pr: Project): List<Int> =
        if (allTracks) pr.tracks.indices.toList() else if (pr.selected in pr.tracks.indices) listOf(pr.selected) else emptyList()

    /** Runs [op] off the main thread on a snapshot, then publishes the result and records one undo step. */
    private fun edit(text: String, op: (Project, Int, Int) -> EditOut?) {
        if (!idle) return
        stopPlayback()
        val snapshot = project
        val before = History.Entry(snapshot, selStart, selEnd)
        val s0 = selMin
        val e0 = selMax
        viewModelScope.launch {
            busy = text
            try {
                val res = withContext(Dispatchers.Default) {
                    op(snapshot, s0, e0)?.also { r -> r.project.tracks.forEach { it.pcm.peaks } }
                }
                if (res != null) {
                    history.push(before)
                    project = res.project
                    selStart = res.selStart; selEnd = res.selEnd
                    if (snapshot.isEmpty && !res.project.isEmpty) zoomFit() else clampView()
                    syncHistory()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: OutOfMemoryError) {
                message = "内存不足，操作已取消"
            } catch (e: Exception) {
                message = "操作失败：${e.message ?: e.javaClass.simpleName}"
            } finally {
                busy = null
            }
        }
    }

    private fun needSelection(): Boolean {
        if (project.isEmpty) { message = "请先导入或录制音频"; return false }
        if (selMax <= selMin) { message = "请先选择一段音频"; return false }
        return true
    }

    fun cut() {
        if (!needSelection()) return
        edit("正在剪切…") { pr, a, b ->
            val t = pr.selectedTrack ?: return@edit null
            clipboard = t.pcm.slice(a, b); hasClipboard = true
            var np = pr
            for (i in targets(pr)) np = np.mapTrack(i) { it.copy(pcm = Edit.delete(it.pcm, a, b)) }
            EditOut(np, a, a)
        }
    }

    fun copy() {
        if (!needSelection()) return
        val t = project.selectedTrack ?: return
        clipboard = t.pcm.slice(selMin, selMax); hasClipboard = true
        message = "已复制所选轨道的选区"
    }

    fun paste() {
        val clip = clipboard ?: run { message = "剪贴板是空的"; return }
        edit("正在粘贴…") { pr, s, e ->
            if (pr.isEmpty) {
                val np = pr.addTrack("粘贴", clip)
                EditOut(np, 0, np.tracks[0].pcm.frames)
            } else {
                val t = pr.selectedTrack ?: return@edit null
                val base = if (e > s) Edit.delete(t.pcm, s, e) else t.pcm
                val out = Edit.insert(base, s, clip)
                val added = out.frames - max(base.frames, s)
                EditOut(pr.mapTrack(pr.selected) { it.copy(pcm = out) }, s, s + added)
            }
        }
    }

    fun deleteSelection() {
        if (!needSelection()) return
        edit("正在删除…") { pr, a, b ->
            var np = pr
            for (i in targets(pr)) np = np.mapTrack(i) { it.copy(pcm = Edit.delete(it.pcm, a, b)) }
            EditOut(np, a, a)
        }
    }

    fun trimToSelection() {
        if (!needSelection()) return
        edit("正在裁剪…") { pr, a, b ->
            var np = pr
            for (i in targets(pr)) np = np.mapTrack(i) { it.copy(pcm = Edit.keep(it.pcm, a, b)) }
            EditOut(np, 0, 0)
        }
    }

    fun silenceSelection() {
        if (!needSelection()) return
        edit("正在静音…") { pr, a, b ->
            var np = pr
            for (i in targets(pr)) np = np.mapTrack(i) { it.copy(pcm = Edit.silence(it.pcm, a, b)) }
            EditOut(np, a, b)
        }
    }

    // ---- effects -----------------------------------------------------------
    fun applyEffectById(id: String) {
        val spec = Effects.byId(id) ?: return
        applyEffect(spec, DoubleArray(spec.params.size) { spec.params[it].def })
    }

    fun applyEffect(spec: EffectSpec, values: DoubleArray) {
        if (!idle) return
        val isGen = spec.category == Effects.CAT_GEN
        if (project.isEmpty && !isGen) { message = "请先导入或录制音频"; return }
        if (spec.id == "noise_profile") { captureNoise(spec); return }
        if (spec.id == "noise_reduce" && noiseCtx.noise == null) { message = "请先做「降噪第 1 步：获取噪声样本」"; return }
        edit("正在处理：${spec.name}…") { pr, s, e ->
            var cur = pr
            if (cur.isEmpty) cur = cur.addTrack("生成", Pcm.empty(cur.sampleRate, 1))
            var np = cur
            var newS = s
            var newE = e
            for (i in targets(cur)) {
                val t = np.tracks[i]
                val out = spec.run(t.pcm, s, e, values, noiseCtx)
                if (i == cur.selected) {
                    val tf = t.pcm.frames
                    val delta = out.frames - tf
                    if (isGen) {
                        val removed = max(0, min(e, tf) - min(s, tf))
                        val pad = max(0, s - tf)
                        newS = s
                        newE = s + (delta - pad + removed)
                    } else if (e > s) {
                        newE = e + delta
                    }
                }
                np = np.mapTrack(i) { it.copy(pcm = out) }
            }
            EditOut(np, newS, newE)
        }
    }

    private fun captureNoise(spec: EffectSpec) {
        val t = project.selectedTrack ?: return
        if (selMax <= selMin) { message = "请先选中一段只有噪声的音频，再点这一步"; return }
        val pcm = t.pcm
        val s = selMin
        val e = selMax
        viewModelScope.launch {
            busy = "正在分析噪声…"
            try {
                withContext(Dispatchers.Default) { spec.run(pcm, s, e, DoubleArray(0), noiseCtx) }
                hasNoise = noiseCtx.noise != null
                message = "已获取噪声样本。现在选中要降噪的部分（不选 = 整条轨道），再点「降噪第 2 步」"
            } catch (e2: CancellationException) {
                throw e2
            } catch (e2: Exception) {
                message = e2.message ?: "获取噪声样本失败"
            } finally {
                busy = null
            }
        }
    }

    // ---- undo / redo ---------------------------------------------------------
    fun undo() {
        if (!idle) return
        stopPlayback()
        val e = history.undo(History.Entry(project, selStart, selEnd)) ?: return
        applyEntry(e)
    }

    fun redo() {
        if (!idle) return
        stopPlayback()
        val e = history.redo(History.Entry(project, selStart, selEnd)) ?: return
        applyEntry(e)
    }

    private fun applyEntry(e: History.Entry) {
        project = e.project
        selStart = e.selStart; selEnd = e.selEnd
        clampView()
        syncHistory()
    }

    private fun syncHistory() { canUndo = history.canUndo; canRedo = history.canRedo }

    // ---- playback ----------------------------------------------------------
    fun togglePlay() { if (playing) stopPlayback() else startPlayback() }

    fun startPlayback() {
        if (project.isEmpty || !idle) return
        val total = project.totalFrames
        val s = selMin
        val e = selMax
        val from = if (s >= total) 0 else s
        val to = if (e > s) min(e, total) else total
        if (from >= to) return
        launchPlayback(from, to)
    }

    private fun launchPlayback(from: Int, to: Int) {
        val gen = ++playGen
        playJob?.cancel()
        val rate = project.sampleRate
        playJob = viewModelScope.launch {
            playing = true
            playPos = from
            try {
                player.play(rate, from, to, { st, n, buf -> Mixer.mixChunk(project.tracks, st, n, buf) }) { f -> onPlayPos(f) }
            } catch (e2: CancellationException) {
                throw e2
            } catch (e2: Exception) {
                message = "播放失败：${e2.message ?: e2.javaClass.simpleName}"
            } finally {
                if (gen == playGen) playing = false
            }
        }
    }

    fun stopPlayback() {
        playGen++
        playJob?.cancel()
        playJob = null
        playing = false
    }

    private fun onPlayPos(f: Int) {
        playPos = f
        val visible = viewWidthPx * framesPerPx
        if (f < viewStart || f > viewStart + visible) {   // follow the playhead page by page
            viewStart = f - 0.1 * visible
            clampView()
        }
    }

    // ---- recording ---------------------------------------------------------
    /** Records mono from the microphone into a NEW track that starts at the caret. */
    fun startRecording() {
        if (recording || busy != null) return
        stopPlayback()
        recRate = if (project.isEmpty) 44100 else project.sampleRate
        recLead = selMin
        recSink.clear()
        recording = true
        recLevel = 0f; recSeconds = 0.0
        val rate = recRate
        recJob = viewModelScope.launch {
            try {
                recorder.record(rate, recSink) { lvl ->
                    recLevel = lvl
                    recSeconds = recSink.size.toDouble() / rate
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                message = "录音失败：${e.message ?: e.javaClass.simpleName}"
                recording = false
            }
        }
        if (overdub && !project.isEmpty && recLead < project.totalFrames) launchPlayback(recLead, project.totalFrames)
    }

    fun stopRecording() {
        val job = recJob ?: return
        viewModelScope.launch {
            job.cancelAndJoin()
            stopPlayback()
            recJob = null
            recording = false
            recLevel = 0f
            val data = recSink.toArray()
            recSink.clear()
            if (data.isEmpty()) return@launch
            val lead = recLead
            val samples = ShortArray(lead + data.size)
            System.arraycopy(data, 0, samples, lead, data.size)
            val clip = Pcm(samples, recRate, 1)
            edit("正在处理录音…") { pr, s, _ ->
                EditOut(pr.addTrack("录音 ${pr.tracks.size + 1}", clip), s, s)
            }
        }
    }

    override fun onCleared() {
        playJob?.cancel()
        recJob?.cancel()
        super.onCleared()
    }

    companion object { private const val MIN_FPP = 1.0 / 64.0 }
}
