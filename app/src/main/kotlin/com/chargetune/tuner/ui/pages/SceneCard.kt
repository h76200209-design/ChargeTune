package com.chargetune.tuner.ui.pages

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.ui.semantics.selected
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.chargetune.tuner.state.AppState
import com.chargetune.tuner.core.ChargeDriver
import com.chargetune.tuner.core.ModuleAction
import com.chargetune.tuner.ui.components.*
import top.yukonga.miuix.kmp.basic.Text

private fun hour(h: Int) = h.toString().padStart(2, '0') + ":00"

@Composable
internal fun SceneCard(app: AppState) {
    val scene = app.scene
    val current = app.samples.lastOrNull()?.temperature ?: app.live?.temperature
    val slow = app.slowCharge
    val qti = app.qtiLimit
    val ma = minOf(scene.limitMa, qti?.takeIf { it.enabled }?.let { it.microamps / 1000 } ?: scene.limitMa)
    val watts = minOf(scene.limitW, slow?.takeIf { it.enabled }?.watts ?: scene.limitW)
    val pct = slow?.takeIf { it.enabled }?.percent ?: 100
    SectionCard {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("${current ?: "—"} °C", fontWeight = FontWeight.Bold, fontSize = 32.sp, color = Ocean.ink,
                modifier = Modifier.weight(1f))
            StatusBadgeChip(scene.title, if (scene.warning) Color(0xFFEB496C) else Ocean.accent)
        }
        Spacer(Modifier.height(12.dp))
        Box(Modifier.fillMaxWidth().height(9.dp).clip(CircleShape).background(Ocean.line)) {
            if (current != null) Box(Modifier.fillMaxHeight().fillMaxWidth((current/60f).coerceIn(0f,1f)).clip(CircleShape)
                .background(Brush.horizontalGradient(listOf(Ocean.mint, if (scene.warning) Color(0xFFF55375) else Ocean.blue))))
            Row(Modifier.fillMaxSize()) {
                Spacer(Modifier.fillMaxWidth(app.warnAt/60f))
                Box(Modifier.fillMaxHeight().width(2.dp).background(Ocean.ink))
            }
        }
        Spacer(Modifier.height(10.dp))
        Caption(if (current == null) "系统暂未提供电池温度。" else
            "前台监测时达到 ${app.warnAt} °C 提醒，降到 ${app.warnAt-2} °C 解除。")
        Spacer(Modifier.height(18.dp))
        CardTitle("提醒与夜间时段")
        Spacer(Modifier.height(10.dp))
        Stepper("温度提醒", "${app.warnAt} °C", app.warnAt > 35, app.warnAt < 52) { app.updateScene(temp = app.warnAt+it) }
        Stepper("夜间开始", hour(app.nightStart)) { app.updateScene(start = app.nightStart+it) }
        Stepper("夜间结束", hour(app.nightEnd)) { app.updateScene(end = app.nightEnd+it) }
        Spacer(Modifier.height(8.dp))
        Caption(if (app.nightStart == app.nightEnd) "开始与结束相同，夜间时段已关闭。" else
            "每天 ${hour(app.nightStart)} 至 ${hour(app.nightEnd)} 显示夜间建议，温度提醒优先。")
        Spacer(Modifier.height(15.dp))
        Box(Modifier.fillMaxWidth().height(1.dp).background(Ocean.line))
        Spacer(Modifier.height(15.dp))
        val live = app.live
        if (app.rooted && live != null) {
            if (live.canSet) {
                val useMa = live.currentControl
                val upper = if (useMa) minOf(scene.limitMa, live.maxMa) else minOf(scene.limitW, live.maxW)
                val currentLimit = if (useMa) live.ma else live.watts
                val target = if (live.enabled) minOf(upper, currentLimit ?: 0) else upper
                val ratio = if (live.enabled) live.percent ?: 0 else 100
                val usable = if (useMa) target in live.minMa..live.maxMa else target in live.minW..live.maxW && ratio in 1..100
                val verb = if (live.deferPower) "下次充电" else "应用建议"
                val label = when {
                    !usable -> "暂未获取可用范围"
                    useMa -> "$verb  ·  $target mA"
                    else -> "$verb  ·  $target W · $ratio%"
                }
                Caption(live.queueNote ?: if (live.deferPower) "预约一次，下次充电时自动应用。可在功率页取消。"
                    else "通过 ChargeTune 模块手动应用建议。场景切换不会自动改写目标。")
                Spacer(Modifier.height(12.dp))
                PillAction(label, !app.busy && usable,
                    Modifier.fillMaxWidth(), primary = true) {
                    app.applyModule(if (useMa) ModuleAction.Current(target) else ModuleAction.Watts(target, ratio))
                }
            } else Caption(if (live.conflict) "系统已接管驱动，请在功率页检查快照。" else "当前仅提醒，未检测到可用的模块限充接口。")
        } else if (app.rooted && (qti != null || slow != null)) {
            val label = if (qti != null) "限流 $ma mA" else "慢充 $watts W · $pct%"
            Caption("设置由你手动应用，场景切换时保持原设置。可在功率页恢复。")
            Spacer(Modifier.height(12.dp))
            PillAction("应用建议  ·  $label", !app.busy && ma > 0, Modifier.fillMaxWidth(), primary = true) {
                if (qti != null) app.applyQtiLimit(ma.toString()) else app.applySlowCharge(pct.toString(), watts.toString())
            }
        } else {
            Caption("当前仅提醒。${if (app.rooted) "未检测到可写接口。" else "授权 root 后可检测系统限流和慢充接口。"}")
        }
    }
}

@Composable
private fun Stepper(title: String, value: String, minus: Boolean = true, plus: Boolean = true, step: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 55.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, fontSize = 16.sp, color = Ocean.ink, modifier = Modifier.weight(1f))
        for (i in listOf(-1, 1)) {
            val enabled = if (i < 0) minus else plus
            val desc = if (i < 0) "减少$title" else "增加$title"
            Box(Modifier.size(42.dp).clip(CircleShape).background(Ocean.accent.copy(.09f))
                .semantics { contentDescription = desc }.clickable(enabled = enabled) { step(i) },
                contentAlignment = Alignment.Center) {
                Text(if (i < 0) "−" else "+", fontSize = 21.sp, color = if (enabled) Ocean.accent else Ocean.muted.copy(.35f))
            }
            if (i < 0) Box(Modifier.width(83.dp), contentAlignment = Alignment.Center) {
                Text(value, color = Ocean.ink, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

@Composable
internal fun PaletteCard(app: AppState) {
    SectionCard {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            val palettes = listOf("经典", "海洋蓝", "冰川青")
            val palette = app.colorMode / 3
            Column(Modifier.weight(1f)) {
                CardTitle(palettes[palette])
                Caption(if (LocalOceanDark.current) "深色外观" else "浅色外观")
            }
            val colors = listOf(
                listOf(Color(0xFFC3DEFF), Color(0xFF477EE7), Color(0xFF204B87)),
                listOf(Color(0xFF50DFED), Color(0xFF154BCC), Color(0xFF684FCE)),
                listOf(Color(0xFF65ECC3), Color(0xFF007976), Color(0xFF14678A)),
            )
            colors.forEachIndexed { i, shades ->
                val active = i == palette
                Box(Modifier.size(46.dp).semantics {
                    selected = active
                    contentDescription = palettes[i]
                }.touchAction(true) { app.updateColorMode(i * 3 + app.colorMode % 3) },
                    contentAlignment = Alignment.Center) {
                    Box(Modifier.size(39.dp)
                        .border(1.7.dp, if (active) Ocean.accent else Color.Transparent, CircleShape)
                        .padding(4.dp).clip(CircleShape).background(Brush.linearGradient(shades))) {
                        if (active) Box(Modifier.align(Alignment.Center)) { Glyph(Mark.Check, Color.White, 18.dp) }
                    }
                }
            }
        }
        Spacer(Modifier.height(14.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf("自动", "浅色", "深色").forEachIndexed { i, label ->
                PillAction(label, enabled = true, primary = app.colorMode % 3 == i, modifier = Modifier.weight(1f)) {
                    app.updateColorMode((app.colorMode / 3) * 3 + i)
                }
            }
        }
    }
}
