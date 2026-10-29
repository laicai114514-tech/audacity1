package com.hmclash.audiolab.ui

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.hmclash.audiolab.core.EffectSpec
import com.hmclash.audiolab.core.Effects
import com.hmclash.audiolab.core.TimeFmt

private class Act(val label: String, val enabled: Boolean, val onClick: () -> Unit)

private val HEADER_W = 112.dp
private val TRACK_H = 88.dp

/** Landscape layout: tracks + transport on the left, file / track / edit / effect panel on the right. */
@Composable
fun MainScreen(vm: EditorViewModel) {
    val context = LocalContext.current
    val snackbar = remember { SnackbarHostState() }

    LaunchedEffect(vm.message) {
        val m = vm.message
        if (m != null) {
            snackbar.showSnackbar(m)
            vm.message = null
        }
    }

    val openLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.open(uri)
    }
    val wavLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("audio/wav")) { uri ->
        if (uri != null) vm.exportWav(uri)
    }
    val m4aLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("audio/mp4")) { uri ->
        if (uri != null) vm.exportM4a(uri)
    }
    val micLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) vm.startRecording() else vm.message = "需要麦克风权限才能录音"
    }

    var settingsIndex by remember { mutableStateOf<Int?>(null) }
    var listGenerate by remember { mutableStateOf<Boolean?>(null) }
    var activeSpec by remember { mutableStateOf<EffectSpec?>(null) }

    val pr = vm.project
    val idle = vm.busy == null && !vm.recording
    val hasAudio = !pr.isEmpty

    val fileActs = listOf(
        Act("导入", idle) { openLauncher.launch(arrayOf("audio/*", "application/ogg")) },
        Act("新建", idle && hasAudio) { vm.newProject() },
        Act("存WAV", idle && hasAudio) { wavLauncher.launch(vm.suggestedName("wav")) },
        Act("存M4A", idle && hasAudio) { m4aLauncher.launch(vm.suggestedName("m4a")) },
    )
    val trackActs = listOf(
        Act("混缩", idle && pr.tracks.size > 1) { vm.mixToNewTrack() },
        Act("复制轨", idle && hasAudio) { vm.duplicateTrack(pr.selected) },
        Act("删除轨", idle && hasAudio) { vm.removeTrack(pr.selected) },
    )
    val editActs = listOf(
        Act("全选", idle && hasAudio) { vm.selectAll() },
        Act("剪切", idle && hasAudio) { vm.cut() },
        Act("复制", idle && hasAudio) { vm.copy() },
        Act("粘贴", vm.hasClipboard && idle) { vm.paste() },
        Act("删除", idle && hasAudio) { vm.deleteSelection() },
        Act("裁剪", idle && hasAudio) { vm.trimToSelection() },
        Act("静音", idle && hasAudio) { vm.silenceSelection() },
    )
    val fxActs = listOf(
        Act("淡入", idle && hasAudio) { vm.applyEffectById("fade_in") },
        Act("淡出", idle && hasAudio) { vm.applyEffectById("fade_out") },
        Act("标准化", idle && hasAudio) { vm.applyEffectById("normalize") },
        Act("效果…", idle && hasAudio) { listGenerate = false },
        Act("生成…", idle) { listGenerate = true },
    )

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        contentWindowInsets = WindowInsets.safeDrawing
    ) { inner ->
        Row(Modifier.padding(inner).fillMaxSize()) {

            // ---------------- left: status, ruler, tracks, scrollbar, transport ----------------
            Column(Modifier.weight(1f).fillMaxHeight()) {
                val header = if (pr.isEmpty) "项目为空 — 点右侧「导入」，或点下方「录音」" else buildString {
                    val rate = pr.sampleRate.toDouble()
                    fun t(f: Int) = TimeFmt.format(f / rate)
                    append("${pr.tracks.size} 条轨道  ·  ${pr.sampleRate} Hz  ·  总长 ${t(vm.totalFrames)}")
                    append("  ·  编辑目标：${if (vm.allTracks) "全部轨道" else "「${pr.selectedTrack?.name ?: ""}」"}\n")
                    if (vm.selMax > vm.selMin) append("选区 ${t(vm.selMin)} – ${t(vm.selMax)}（${t(vm.selMax - vm.selMin)}）")
                    else append("光标 ${t(vm.selMin)}")
                    if (vm.playing) append("  ·  播放 ${t(vm.playPos)}")
                }
                Text(
                    header, style = MaterialTheme.typography.labelSmall, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 2.dp)
                )

                if (vm.busy != null) {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                    Text(vm.busy ?: "", style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(horizontal = 8.dp))
                }
                if (vm.recording) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("● 录音中 ${TimeFmt.format(vm.recSeconds, 1)}（将新建一条轨道）", color = MaterialTheme.colorScheme.error, fontSize = 13.sp)
                        LinearProgressIndicator(progress = { vm.recLevel }, modifier = Modifier.weight(1f).padding(start = 12.dp))
                    }
                }

                Row(Modifier.fillMaxWidth()) {
                    Spacer(Modifier.width(HEADER_W))
                    TimeRuler(vm, Modifier.weight(1f))
                }

                Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())) {
                    if (pr.isEmpty) {
                        Box(Modifier.fillMaxWidth().height(120.dp), contentAlignment = Alignment.Center) {
                            Text("每次导入或录音都会新建一条轨道", style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                    pr.tracks.forEachIndexed { i, t ->
                        key(t.id) {
                            Row(Modifier.fillMaxWidth().height(TRACK_H)) {
                                TrackHeader(vm, i, { settingsIndex = i }, Modifier.width(HEADER_W).fillMaxHeight())
                                TrackLane(vm, i, Modifier.weight(1f).fillMaxHeight())
                            }
                            Spacer(Modifier.height(1.dp))
                        }
                    }
                }

                val maxStart = vm.maxViewStart
                val sliderMax = maxOf(1f, maxStart.toFloat())
                Slider(
                    value = vm.viewStart.toFloat().coerceIn(0f, sliderMax),
                    onValueChange = { vm.scrollTo(it.toDouble()) },
                    valueRange = 0f..sliderMax,
                    enabled = maxStart > 0.0,
                    modifier = Modifier.padding(start = HEADER_W + 4.dp, end = 12.dp)
                )

                ScrollRow {
                    Btn("⏮", hasAudio && !vm.recording, Modifier.widthIn(min = 44.dp)) { vm.goToStart() }
                    Button(
                        onClick = { vm.togglePlay() },
                        enabled = hasAudio && vm.busy == null && !vm.recording,
                        contentPadding = PaddingValues(horizontal = 16.dp),
                        modifier = Modifier.height(38.dp)
                    ) { Text(if (vm.playing) "■ 停止" else "▶ 播放", maxLines = 1, fontSize = 13.sp) }
                    Button(
                        onClick = {
                            if (vm.recording) vm.stopRecording()
                            else if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) vm.startRecording()
                            else micLauncher.launch(Manifest.permission.RECORD_AUDIO)
                        },
                        enabled = vm.busy == null,
                        contentPadding = PaddingValues(horizontal = 16.dp),
                        modifier = Modifier.height(38.dp)
                    ) { Text(if (vm.recording) "■ 停止录音" else "● 录音", maxLines = 1, fontSize = 13.sp) }
                    Btn("撤销", idle && vm.canUndo, Modifier.widthIn(min = 52.dp)) { vm.undo() }
                    Btn("重做", idle && vm.canRedo, Modifier.widthIn(min = 52.dp)) { vm.redo() }
                    Btn("缩小", hasAudio, Modifier.widthIn(min = 52.dp)) { vm.zoomOut() }
                    Btn("放大", hasAudio, Modifier.widthIn(min = 52.dp)) { vm.zoomIn() }
                    Btn("适应", hasAudio, Modifier.widthIn(min = 52.dp)) { vm.zoomFit() }
                    Btn("选区", hasAudio, Modifier.widthIn(min = 52.dp)) { vm.zoomToSelection() }
                    FilterChip(selected = vm.allTracks, onClick = { vm.allTracks = !vm.allTracks }, label = { Text("编辑全部轨道") })
                    FilterChip(selected = vm.overdub, onClick = { vm.overdub = !vm.overdub }, label = { Text("录音时播放其他轨") })
                }
            }

            // ---------------- right: tool panel ----------------
            Column(
                Modifier.width(264.dp).fillMaxHeight().verticalScroll(rememberScrollState()).padding(horizontal = 6.dp, vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                SectionLabel("文件")
                Grid(fileActs)
                SectionLabel("轨道（先在左侧点选一条轨道）")
                Grid(trackActs)
                SectionLabel("编辑")
                Grid(editActs)
                SectionLabel("效果（有选区只处理选区）")
                Grid(fxActs)
            }
        }
    }

    settingsIndex?.let { i -> TrackSettingsDialog(vm, i) { settingsIndex = null } }

    listGenerate?.let { gen ->
        EffectListDialog(
            generate = gen,
            onPick = { s ->
                listGenerate = null
                if (s.params.isEmpty()) vm.applyEffect(s, DoubleArray(0)) else activeSpec = s
            },
            onDismiss = { listGenerate = null }
        )
    }

    activeSpec?.let { spec ->
        EffectParamDialog(
            spec = spec,
            onApply = { v -> activeSpec = null; vm.applyEffect(spec, v) },
            onDismiss = { activeSpec = null }
        )
    }
}

@Composable
private fun SectionLabel(text: String) {
    Text(text, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 4.dp))
}

/** Buttons laid out four per row; the last row is padded so button widths stay equal. */
@Composable
private fun Grid(acts: List<Act>) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        for (row in acts.chunked(4)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                for (a in row) Btn(a.label, a.enabled, Modifier.weight(1f), a.onClick)
                for (i in row.size until 4) Spacer(Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun Btn(text: String, enabled: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    FilledTonalButton(
        onClick = onClick, enabled = enabled,
        modifier = modifier.height(38.dp),
        contentPadding = PaddingValues(horizontal = 2.dp)
    ) { Text(text, maxLines = 1, fontSize = 13.sp) }
}

@Composable
private fun ScrollRow(content: @Composable RowScope.() -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp, vertical = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
        content = content
    )
}
