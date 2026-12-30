package com.chargetune.tuner.ui.pages

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.chargetune.tuner.core.BaaInfo
import com.chargetune.tuner.core.GaugeReading
import com.chargetune.tuner.state.AppState
import com.chargetune.tuner.ui.components.*
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.blur.Backdrop

internal fun LazyListScope.batteryCards(app: AppState, backdrop: Backdrop?, openBaa: () -> Unit) {
    item("gauge_summary") {
        val d = app.details
        SectionCard {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                CardTitle("电池信息", Modifier.weight(1f))
                PillAction(if (app.rooted) "重新检测" else "授权 root", !app.busy) {
                    if (app.rooted) app.init() else app.requestRoot()
                }
            }
            Spacer(Modifier.height(16.dp))
            Row(Modifier.fillMaxWidth()) {
                Metric("系统循环", (d.cycleCount ?: app.samples.lastOrNull()?.cycles)?.toString() ?: "—", "次", Modifier.weight(1f))
                Metric("满充容量", d.fullMah?.toString() ?: "—", "mAh", Modifier.weight(1f))
                Metric("设计容量", d.designMah?.toString() ?: "—", "mAh", Modifier.weight(1f))
            }
            val stats = listOfNotNull(d.vendor, d.soh?.let { "电量计健康度 $it%" }, d.capacityPercent?.let { "容量比 $it%" })
            if (stats.isNotEmpty()) {
                Spacer(Modifier.height(10.dp))
                Caption(stats.joinToString("  ·  "))
            }
            if (d.modules.isNotEmpty()) {
                Spacer(Modifier.height(10.dp))
                Caption("检测到 ${d.modules.joinToString("、")}。其他模块可能覆盖读数或反复写入，请避免同时调节。")
            }
        }
    }
    for (cycle in listOf(true, false)) {
        item(if (cycle) "cycle" else "capacity") {
            val ports = app.gauges.filter { it.port.cycle == cycle }
            val saved = ports.firstOrNull { app.gaugeBaseline(it) != null }
            var index by remember(ports, saved) { mutableIntStateOf(0) }
            val selected = saved ?: ports.getOrNull(index)
            SectionCard {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    CardTitle(if (cycle) "循环改写" else "满充容量改写", Modifier.weight(1f))
                    if (saved != null) StatusBadgeChip("已备份", Ocean.accent)
                    else if (ports.size > 1) PillAction("接口 ${index+1}/${ports.size}", !app.busy) {
                        index = (index+1) % ports.size
                    }
                }
                Spacer(Modifier.height(10.dp))
                if (selected == null) {
                    if (cycle) {
                        Caption("独立计数  ${app.details.gaugeCycles?.let { "$it 次" } ?: "—"}")
                        Spacer(Modifier.height(6.dp))
                    }
                    Caption(when {
                        !app.rooted -> if (cycle) "授权后检测可写接口和独立计数，支持改写与恢复真实循环。" else "授权后检测满充容量接口，写入前会保留原值。"
                        cycle -> "缺少可写的循环接口或可信独立计数。请在设置页查看接口诊断。"
                        else -> "未发现可写的满充容量接口，或无法核对设计容量。请在设置页查看接口诊断。"
                    })
                } else {
                    key(selected) { GaugeControls(app, selected, backdrop) }
                }
            }
        }
    }
    item("baa") {
        SectionCard {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                CardTitle("小米 BAA 策略", Modifier.weight(1f))
                PillAction("导入分析", !app.busy, onClick = openBaa)
            }
            Spacer(Modifier.height(8.dp))
            app.details.baa?.let { Policy("本机", it) }
            app.externalBaa?.let { Policy("导入", it) }
            if (app.details.baa == null && app.externalBaa == null) Caption("选择 JSON 文件，查看策略版本、云下发和降压幅度。")
        }
    }
}

@Composable
private fun Policy(source: String, info: BaaInfo) {
    if (info.encrypted) {
        Caption("$source · BAA_ENC 加密配置，无法读取策略内容")
        return
    }
    Caption(listOfNotNull(source, info.version?.let { "版本 $it" },
        info.strategies.takeIf { it.isNotEmpty() }?.let { "策略 ${it.joinToString("/")}" },
        info.cloud?.let { if (it) "允许云下发" else "关闭云下发" },
        info.decreaseMv?.let { "最大降压 $it mV" }).joinToString("  ·  "))
}

@Composable
private fun GaugeControls(app: AppState, reading: GaugeReading, backdrop: Backdrop?) {
    var text by remember { mutableStateOf("") }
    var confirmRestore by remember { mutableStateOf<Boolean?>(null) }
    val baseline = app.gaugeBaseline(reading)
    val cycle = reading.port.cycle
    val unit = if (cycle) "次" else "mAh"
    val lowHigh = if (cycle) 0..65535 else reading.capacityRange(baseline)
    val canWrite = !app.busy && text.toIntOrNull()?.let { it in lowHigh && it != reading.value } == true
    val target = if (cycle) reading.reference else baseline?.div(reading.scale)
    val restoreLabel = if (cycle) "恢复真实循环" else "恢复原容量"
    val label = if (cycle) "改写循环" else "改写容量"
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        Text("当前  ${reading.value} $unit", color = Ocean.ink, fontSize = 15.sp, fontWeight = FontWeight.Medium)
        Text(if (cycle) "独立计数  $target 次" else "原值  ${target ?: reading.value} mAh",
            color = Ocean.accent, fontSize = 15.sp)
    }
    Spacer(Modifier.height(7.dp))
    Caption(reading.port.node)
    if (cycle) Caption("复原来源  ${reading.port.reference.substringAfterLast('/')}")
    Spacer(Modifier.height(12.dp))
    NumericField(text, { text = it }, if (cycle) "目标循环次数" else "目标满充容量 (mAh)",
        if (lowHigh.isEmpty()) "容量偏差过大，仅允许恢复已有备份。"
        else "可填 ${lowHigh.first}–${lowHigh.last} $unit")
    Spacer(Modifier.height(12.dp))
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        PillAction(label, canWrite, primary = true, modifier = Modifier.weight(1f)) { confirmRestore = false }
        PillAction(restoreLabel, target != null && !app.busy, modifier = Modifier.weight(1.25f)) { confirmRestore = true }
    }
    Spacer(Modifier.height(8.dp))
    Caption(if (cycle) "恢复时重新读取独立计数。部分驱动只支持同步当前数值，之后可能还需再次恢复。"
        else "调整电量计上报值会影响电量估算，实际电池容量不会增加。")
    confirmRestore?.let { restore ->
        val action = if (restore) restoreLabel else label
        val change = if (restore && cycle) "最新独立计数（当前 $target 次）"
            else if (restore) "$target $unit" else "$text $unit"
        GlassConfirmDialog(
            show = true, title = "确认$action？",
            summary = "${reading.value} $unit  →  $change\n${reading.port.node}\n" +
                if (cycle) "写入可能影响系统对电池老化程度的判断。将核对显示值与独立计数。" else "写入可能影响电量估算和充电策略。将保留首次备份并读回核对。",
            confirmText = action, destructive = !restore, backdrop = backdrop,
            onDismiss = { confirmRestore = null },
            onConfirm = { app.editGauge(reading, text, restore) },
        )
    }
}
