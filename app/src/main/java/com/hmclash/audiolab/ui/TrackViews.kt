package com.hmclash.audiolab.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hmclash.audiolab.core.Mixer
import com.hmclash.audiolab.core.TimeFmt
import com.hmclash.audiolab.core.Track
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max

private val TICK_STEPS = doubleArrayOf(
    0.001, 0.002, 0.005, 0.01, 0.02, 0.05, 0.1, 0.2, 0.5, 1.0, 2.0, 5.0, 10.0, 15.0, 30.0, 60.0,
    120.0, 300.0, 600.0, 1800.0, 3600.0
)

/** Shared time ruler above all tracks. */
@Composable
fun TimeRuler(vm: EditorViewModel, modifier: Modifier = Modifier) {
    val cs = MaterialTheme.colorScheme
    val paint = remember { android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG) }
    val bg = cs.surfaceVariant
    val grid = cs.onSurfaceVariant.copy(alpha = 0.4f)
    val head = cs.tertiary
    val textArgb = cs.onSurfaceVariant.toArgb()
    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(22.dp)
            .onSizeChanged { vm.setViewWidth(it.width) }
    ) {
        drawRect(bg)
        paint.color = textArgb
        paint.textSize = 11.sp.toPx()
        paint.textAlign = android.graphics.Paint.Align.LEFT
        drawRuler(vm, paint, grid, head)
    }
}

private fun DrawScope.drawRuler(vm: EditorViewModel, paint: android.graphics.Paint, grid: Color, head: Color) {
    val w = size.width
    val h = size.height
    val rate = vm.project.sampleRate
    val fpp = vm.framesPerPx
    val vs = vm.viewStart
    drawLine(grid, Offset(0f, h - 0.5f), Offset(w, h - 0.5f), 1f)
    if (vm.project.isEmpty) return
    val pxPerSec = rate / fpp
    val target = 80.dp.toPx()
    val step = TICK_STEPS.firstOrNull { it * pxPerSec >= target } ?: 3600.0
    val decimals = if (step < 0.01) 3 else if (step < 0.1) 2 else if (step < 1.0) 1 else 0
    val startSec = vs / rate
    val endSec = (vs + w * fpp) / rate
    var k = ceil(startSec / step).toLong()
    val nc = drawContext.canvas.nativeCanvas
    while (k * step <= endSec) {
        val t = k * step
        val x = ((t * rate - vs) / fpp).toFloat()
        drawLine(grid, Offset(x, h * 0.55f), Offset(x, h), 1f)
        nc.drawText(TimeFmt.format(t, decimals), x + 4f, h * 0.62f, paint)
        k++
    }
    if (vm.playing) {
        val xp = ((vm.playPos - vs) / fpp).toFloat()
        if (xp in 0f..w) drawLine(head, Offset(xp, 0f), Offset(xp, h), 2f)
    }
}

/** Waveform of one track; touching it selects the track and edits the shared time selection. */
@Composable
fun TrackLane(vm: EditorViewModel, index: Int, modifier: Modifier = Modifier) {
    val cs = MaterialTheme.colorScheme
    val bg = cs.surfaceVariant
    val bgSelected = cs.secondaryContainer
    val wave = cs.primary
    val selColor = cs.primary
    val head = cs.tertiary
    val grid = cs.onSurfaceVariant.copy(alpha = 0.35f)
    Canvas(
        modifier = modifier
            .onSizeChanged { vm.setViewWidth(it.width) }
            .pointerInput(index) { selectGestures(vm, index) }
    ) {
        val pr = vm.project
        val t = pr.tracks.getOrNull(index) ?: return@Canvas
        val isSel = pr.selected == index
        drawRect(if (isSel) bgSelected else bg)
        val audible = Mixer.audible(pr.tracks).any { it.id == t.id }
        drawTrack(vm, t, isSel || vm.allTracks, audible, wave, selColor, head, grid)
    }
}

private fun DrawScope.drawTrack(
    vm: EditorViewModel, t: Track, selected: Boolean, audible: Boolean,
    wave: Color, selColor: Color, head: Color, grid: Color
) {
    val w = size.width
    val h = size.height
    val fpp = vm.framesPerPx
    val vs = vm.viewStart
    val p = t.pcm

    val sa = vm.selMin
    val sb = vm.selMax
    val xa = ((sa - vs) / fpp).toFloat()
    val xb = ((sb - vs) / fpp).toFloat()
    if (sb > sa) {
        val x0 = xa.coerceIn(0f, w)
        val x1 = xb.coerceIn(0f, w)
        if (x1 > x0) drawRect(selColor.copy(alpha = if (selected) 0.28f else 0.12f), Offset(x0, 0f), Size(x1 - x0, h))
    }

    val lanes = p.channels
    val laneH = h / lanes
    val color = if (audible) wave else wave.copy(alpha = 0.3f)
    val mm = IntArray(2)
    val wi = w.toInt()
    for (ch in 0 until lanes) {
        val top = laneH * ch
        val mid = top + laneH / 2f
        val amp = laneH / 2f * 0.92f
        drawLine(grid.copy(alpha = 0.25f), Offset(0f, mid), Offset(w, mid), 1f)
        var x = 0
        while (x < wi) {
            val f0 = (vs + x * fpp).toInt()
            if (f0 >= p.frames) break
            val f1 = max((vs + (x + 1) * fpp).toInt(), f0 + 1)
            if (p.peaks.minMax(ch, f0, f1, mm)) {
                val y0 = mid - mm[1] / 32768f * amp
                val y1 = max(mid - mm[0] / 32768f * amp, y0 + 1f)
                drawLine(color, Offset(x + 0.5f, y0), Offset(x + 0.5f, y1), 1f)
            }
            x++
        }
        if (ch > 0) drawLine(grid, Offset(0f, top), Offset(w, top), 1f)
    }
    drawLine(grid, Offset(0f, h - 0.5f), Offset(w, h - 0.5f), 1f)

    if (sb == sa && xa in 0f..w) drawLine(selColor, Offset(xa, 0f), Offset(xa, h), 1.5f)
    if (vm.playing) {
        val xp = ((vm.playPos - vs) / fpp).toFloat()
        if (xp in 0f..w) drawLine(head, Offset(xp, 0f), Offset(xp, h), 2f)
    }
}

private suspend fun PointerInputScope.selectGestures(vm: EditorViewModel, index: Int) {
    awaitEachGesture {
        val down = awaitFirstDown()
        vm.selectTrack(index)
        val anchor = vm.frameAt(down.position.x)
        val slop = viewConfiguration.touchSlop
        var dragging = false
        drag(down.id) { change ->
            if (!dragging && abs(change.position.x - down.position.x) > slop) dragging = true
            if (dragging) {
                change.consume()
                vm.setSelection(anchor, vm.frameAt(change.position.x))
            }
        }
        if (!dragging) vm.setCaret(anchor)
    }
}

/** Left-hand control strip of a track: name, mute, solo and settings. */
@Composable
fun TrackHeader(vm: EditorViewModel, index: Int, onSettings: () -> Unit, modifier: Modifier = Modifier) {
    val t = vm.project.tracks.getOrNull(index) ?: return
    val cs = MaterialTheme.colorScheme
    val selected = vm.project.selected == index
    Column(
        modifier = modifier
            .background(if (selected) cs.secondaryContainer else cs.surface)
            .clickable { vm.selectTrack(index) }
            .padding(horizontal = 6.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        Text(t.name, style = MaterialTheme.typography.labelMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Tag("静音", t.mute) { vm.toggleMute(index) }
            Tag("独奏", t.solo) { vm.toggleSolo(index) }
            Tag("⚙", false) { vm.selectTrack(index); onSettings() }
        }
    }
}

@Composable
private fun Tag(label: String, on: Boolean, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Box(
        modifier = Modifier
            .width(32.dp)
            .height(26.dp)
            .clip(RoundedCornerShape(6.dp))
            .background(if (on) cs.primary else cs.surfaceVariant)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Text(label, fontSize = 11.sp, color = if (on) cs.onPrimary else cs.onSurfaceVariant, maxLines = 1)
    }
}
