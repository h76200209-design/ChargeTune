package com.chargetune.tuner.ui.pages

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.chargetune.tuner.core.Thermal
import com.chargetune.tuner.state.AppState
import com.chargetune.tuner.ui.components.*
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.preference.ArrowPreference

@Composable
fun ThermalPage(
    app: AppState,
    bottomInsetPadding: Dp,
    onRequestModeConfirm: (Thermal.Mode) -> Unit,
    modifier: Modifier = Modifier,
) {
    var expanded by rememberSaveable { mutableStateOf("") }
    var showFiles by rememberSaveable { mutableStateOf(false) }
    val xiaomi = app.xiaomiDevice && app.rooted
    val live = app.live
    val currentMode = live?.eclipse?.takeIf { live.hasEclipseGuard && it != "none" } ?: app.thermalMode
    val currentModeLabel = when (currentMode) {
        "official" -> "官方配置"
        else -> Thermal.modeOf(currentMode)?.label ?: "模式未识别"
    }
    LiquidPage("温控与场景", bottomInsetPadding, modifier, actions = {
        if (xiaomi) PillAction("刷新", !app.busy) { app.loadThermal() }
    }) {
        item(key = "custom") {
            CustomModeCard(app, live, expanded == "custom") {
                expanded = if (expanded == "custom") "" else "custom"
            }
        }
        if (xiaomi && app.modulePath != null) {
            item(key = "xiaomi") {
                ThermalOverviewCard(app, currentModeLabel, expanded == "xiaomi") {
                    expanded = if (expanded == "xiaomi") "" else "xiaomi"
                }
            }
        } else if (xiaomi) {
            item(key = "xiaomi_missing") {
                SectionCard {
                    CardTitle("定制温控  ·  小米专属")
                    Spacer(Modifier.height(8.dp))
                    Caption(live?.xiaomiNote ?: if (live?.ok == false) live.message
                        else "需启用 ChargeTune 1.5 或更高版本。仅在系统提供兼容模板时开放。")
                }
            }
        }
        if (!xiaomi || app.modulePath == null || expanded != "xiaomi") {
            item(key = "scenes") { SceneCard(app) }
            return@LiquidPage
        }
        item(key = "modes_list") {
            SectionCard(insideMargin = PaddingValues(horizontal = 16.dp, vertical = 4.dp)) {
                Thermal.MODES.sortedByDescending { it.id == "official" && currentMode != "official" }.forEachIndexed { i, mode ->
                    if (i > 0) Spacer(Modifier.fillMaxWidth().padding(start = 48.dp).height(1.dp).background(Ocean.line))
                    ThermalModeCard(
                        mode = mode,
                        isCurrent = currentMode == mode.id,
                        busy = app.busy || live?.allowsEclipse(mode.id) == false,
                        onApply = { onRequestModeConfirm(mode) },
                    )
                }
            }
        }

        if (live?.xiaomiSlot != null && app.confFiles.isNotEmpty()) {
            item(key = "conf_title") {
                SectionCard {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        CardTitle("配置文件  ·  ${app.confFiles.size}", Modifier.weight(1f))
                        PillAction(if (showFiles) "收起" else "查看", true) { showFiles = !showFiles }
                    }
                    if (showFiles) {
                        Spacer(Modifier.height(6.dp))
                        Caption("编辑仅对当前方案生效。切换或恢复官方时会清除修改。")
                    }
                }
            }
            if (showFiles) {
                items(app.confFiles, key = { "file_${it.name}" }) { file ->
                    SectionCard(insideMargin = PaddingValues(0.dp)) {
                        ArrowPreference(
                            title = file.name,
                            summary = "${file.size} 字节 · 加密",
                            enabled = !app.busy,
                            onClick = { app.openConf(file.name) },
                        )
                    }
                }
            }
        }
        item(key = "scenes") { SceneCard(app) }
    }
}

@Composable
private fun ThermalOverviewCard(
    app: AppState,
    currentModeLabel: String,
    expanded: Boolean,
    onToggle: () -> Unit,
) {
    SectionCard {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            CardTitle("定制温控", Modifier.weight(1f))
            StatusBadgeChip("小米专属", Ocean.accent)
            PillAction(if (expanded) "收起" else "管理", true, onClick = onToggle)
        }
        Spacer(Modifier.height(10.dp))
        val active = app.live?.xiaomiSlot != null
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Caption("内置 Eclipse · $currentModeLabel" + if (app.thermalLocked) " · 已上锁" else "",
                Modifier.weight(1f))
            if (expanded && active) {
                PillAction(if (app.thermalLocked) "解锁" else "上锁", !app.busy) { app.toggleLock() }
            }
        }
        if (!expanded) return@SectionCard
        Spacer(Modifier.height(6.dp))
        Caption(when {
            app.live?.paused == true -> "恢复官方会撤销临时配置，自定义档自动继续。"
            app.live?.allowsEclipse("pro") == false -> "请刷新模块状态。旧版需先关闭并还原自定义档。"
            active -> "切换方案或恢复官方，会撤销当前配置和手动编辑。"
            else -> "按本机模板生成临时配置。生效期间，自定义档会暂停。"
        })
        app.thermalError?.takeIf { it.isNotBlank() }?.let { err ->
            Spacer(Modifier.height(6.dp))
            Text(text = err, fontSize = 13.sp, color = warningTone())
        }
    }
}

@Composable
private fun warningTone() = if (LocalOceanDark.current) Color(0xFFFF9DAD) else Color(0xFFBA2848)

@Composable
private fun ThermalModeCard(mode: Thermal.Mode, isCurrent: Boolean, busy: Boolean, onApply: () -> Unit) {
    val official = mode.id == "official"
    val tone = if (mode.warn) warningTone() else Ocean.accent
    Row(Modifier.fillMaxWidth().padding(vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        ModeSymbol(mode.id, tone)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(if (official) "官方温控" else mode.label, fontWeight = FontWeight.SemiBold,
                fontSize = 16.sp, color = if (mode.warn) tone else Ocean.ink)
            Caption(mode.desc)
        }
        if (isCurrent) {
            StatusBadgeChip("当前", if (mode.warn) Color(0xFFB22045) else Ocean.blue, filled = true)
        } else {
            PillAction(if (official) "恢复" else "应用", !busy,
                Modifier.semantics { contentDescription = if (official) "恢复官方温控" else "应用「${mode.label}」" },
                tone = tone, onClick = onApply)
        }
    }
}

@Composable
private fun ModeSymbol(id: String, accent: Color) {
    val dark = LocalOceanDark.current
    val tint = when (id) {
        "cool" -> if (dark) Color(0xFF62ECD8) else Color(0xFF007F89)
        "extreme" -> if (dark) Color(0xFFC8ACFF) else Color(0xFF6946C9)
        "official" -> Ocean.muted
        else -> accent
    }
    Canvas(Modifier.size(38.dp).background(tint.copy(.11f), RoundedCornerShape(13.dp)).padding(8.dp)) {
        val unit = size.minDimension / 24f
        val w = 1.85f * unit
        fun p(x: Int, y: Int) = Offset(x * unit, y * unit)
        fun line(x: Int, y: Int, x2: Int, y2: Int) = drawLine(tint, p(x, y), p(x2, y2), w, StrokeCap.Round)
        val stroke = Stroke(width = w, cap = StrokeCap.Round, join = StrokeJoin.Round)
        when (id) {
            "cool" -> {
                line(12, 2, 12, 22)
                line(3, 7, 21, 17)
                line(3, 17, 21, 7)
                line(9, 4, 12, 7)
                line(15, 4, 12, 7)
                line(9, 20, 12, 17)
                line(15, 20, 12, 17)
            }
            "pro" -> {
                line(3, 7, 7, 7)
                drawCircle(tint, unit * 2.6f, p(10, 7), style = stroke)
                line(13, 7, 21, 7)
                line(3, 17, 11, 17)
                drawCircle(tint, unit * 2.6f, p(14, 17), style = stroke)
                line(17, 17, 21, 17)
            }
            "extreme" -> drawPath(Path().apply {
                moveTo(14 * unit, 2 * unit)
                lineTo(5 * unit, 14 * unit)
                lineTo(11 * unit, 14 * unit)
                lineTo(10 * unit, 22 * unit)
                lineTo(19 * unit, 10 * unit)
                lineTo(13 * unit, 10 * unit)
                close()
            }, tint, style = stroke)
            "danger" -> {
                drawCircle(tint, 9 * unit, style = stroke)
                line(12, 7, 12, 12)
                drawCircle(tint, 1.2f * unit, p(12, 16))
            }
            else -> {
                drawArc(tint, 215f, 289f, false, p(3, 3), androidx.compose.ui.geometry.Size(unit * 18, unit * 18), style = stroke)
                line(4, 3, 4, 9)
                line(4, 9, 10, 9)
                line(12, 7, 12, 12)
                line(12, 12, 15, 14)
            }
        }
    }
}
