package com.hmclash.audiolab.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.hmclash.audiolab.core.EffectSpec
import com.hmclash.audiolab.core.Effects
import com.hmclash.audiolab.core.Param
import kotlin.math.roundToInt

@Composable
fun TrackSettingsDialog(vm: EditorViewModel, index: Int, onDismiss: () -> Unit) {
    val t = vm.project.tracks.getOrNull(index) ?: return
    var name by remember(t.id) { mutableStateOf(t.name) }
    AlertDialog(
        onDismissRequest = { vm.renameTrack(index, name); onDismiss() },
        title = { Text("轨道设置") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                OutlinedTextField(value = name, onValueChange = { name = it }, singleLine = true, label = { Text("名称") })
                Text("音量：${"%.1f".format(t.gainDb)} dB", style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(top = 8.dp))
                Slider(value = t.gainDb, onValueChange = { vm.setTrackGain(index, it) }, valueRange = -60f..24f)
                val panText = if (t.pan < -0.01f) "左 ${(-t.pan * 100).roundToInt()}%" else if (t.pan > 0.01f) "右 ${(t.pan * 100).roundToInt()}%" else "居中"
                Text("声像：$panText", style = MaterialTheme.typography.labelMedium)
                Slider(value = t.pan, onValueChange = { vm.setTrackPan(index, it) }, valueRange = -1f..1f)
                Row {
                    TextButton(onClick = { vm.duplicateTrack(index); onDismiss() }) { Text("复制这条轨道") }
                    TextButton(onClick = { vm.removeTrack(index); onDismiss() }) { Text("删除这条轨道") }
                }
            }
        },
        confirmButton = { TextButton(onClick = { vm.renameTrack(index, name); onDismiss() }) { Text("完成") } }
    )
}

/** Lists the effects (generate = false) or the generators (generate = true), grouped by category. */
@Composable
fun EffectListDialog(generate: Boolean, onPick: (EffectSpec) -> Unit, onDismiss: () -> Unit) {
    val specs = Effects.all.filter { (it.category == Effects.CAT_GEN) == generate }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (generate) "生成" else "效果") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                var last = ""
                for (s in specs) {
                    if (s.category != last) {
                        last = s.category
                        Text(s.category, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(top = 8.dp, bottom = 2.dp))
                    }
                    TextButton(onClick = { onPick(s) }, modifier = Modifier.fillMaxWidth()) {
                        Text(s.name, modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Start)
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("关闭") } }
    )
}

private fun stepsFor(p: Param): Int = if (p.step > 0.0) (((p.max - p.min) / p.step).roundToInt() - 1).coerceAtLeast(0) else 0

private fun formatValue(v: Float, p: Param): String =
    if (p.step > 0.0) v.roundToInt().toString() else if (p.max - p.min >= 100.0) "%.0f".format(v) else "%.2f".format(v)

/** Generic parameter dialog: one slider per parameter of the effect. */
@Composable
fun EffectParamDialog(spec: EffectSpec, onApply: (DoubleArray) -> Unit, onDismiss: () -> Unit) {
    val values = remember(spec.id) { mutableStateListOf<Float>().also { l -> spec.params.forEach { l.add(it.def.toFloat()) } } }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(spec.name) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text("有选区只处理选区；没有选区则处理整条轨道（或开启“全部轨道”后处理所有轨道）。", style = MaterialTheme.typography.bodySmall)
                spec.params.forEachIndexed { i, p ->
                    Text("${p.label}：${formatValue(values[i], p)}${p.unit}", style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(top = 8.dp))
                    Slider(
                        value = values[i], onValueChange = { values[i] = it },
                        valueRange = p.min.toFloat()..p.max.toFloat(), steps = stepsFor(p)
                    )
                }
            }
        },
        confirmButton = { TextButton(onClick = { onApply(DoubleArray(values.size) { values[it].toDouble() }) }) { Text("应用") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } }
    )
}
