package com.chargetune.tuner.ui.pages

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.chargetune.tuner.core.ChargeDriver
import com.chargetune.tuner.core.HeatMode
import com.chargetune.tuner.core.ModuleAction
import com.chargetune.tuner.core.ModuleStatus
import com.chargetune.tuner.core.Thresholds
import com.chargetune.tuner.state.AppState
import com.chargetune.tuner.ui.components.*
import top.yukonga.miuix.kmp.basic.Slider
import top.yukonga.miuix.kmp.basic.SliderDefaults
import top.yukonga.miuix.kmp.basic.Text
import kotlin.math.roundToInt

@Composable
private fun ModuleHeading(title: String, badge: String) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        CardTitle(title, Modifier.weight(1f))
        StatusBadgeChip(badge, Ocean.accent)
    }
}

@Composable
private fun ModuleProblem(app: AppState, message: String) {
    Caption(message)
    PillAction("重新检测", !app.busy, Modifier.fillMaxWidth()) { app.init() }
}

@Composable
internal fun LivePower(app: AppState) {
    val live = app.live
    when {
        !app.rooted -> SectionCard {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    CardTitle("实时调功率")
                    Caption(if (app.busy) "检测中…" else "需 root 权限")
                }
                PillAction("授权 root", !app.busy, primary = true) { app.requestRoot() }
            }
        }
        live != null -> ModuleChargeCard(app, live)
        app.qtiLimit != null -> QtiChargeCard(app)
        app.slowCharge != null -> SlowChargeCard(app)
        else -> SectionCard {
            ModuleHeading("实时调功率", "未连接")
            Spacer(Modifier.height(8.dp))
            ModuleProblem(app, "请安装并启用 ChargeTune 模块，重启后重试。")
        }
    }
}

@Composable
private fun ModuleChargeCard(app: AppState, live: ModuleStatus) {
    SectionCard(insideMargin = PaddingValues(horizontal=18.dp,vertical=13.dp), refract = true, expand = true) {
        Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
            val mca = live.driver == ChargeDriver.MCA
            val currentDriver = live.currentControl
            val ready = !app.busy
            val instant = live.canInstant
            val blocked = when {
                live.conflict -> "设置已变更"
                !live.ok -> "未就绪"
                !live.canSet -> "接口不可用"
                else -> null
            }
            if (blocked != null) ModuleHeading("实时调功率", blocked)
            live.queueNote?.let { note ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Caption(if (live.queueState == "pending" && live.worker) "已预约  ${live.queuedText ?: "—"}" else note,
                        Modifier.weight(1f))
                    PillAction(if (live.queueState == "pending") "取消预约" else "清除记录", ready && live.ok) {
                        app.applyModule(ModuleAction.CancelQueued)
                    }
                }
            }
            if (live.conflict) {
                Caption("其他程序已接管。清除快照后将保留当前设置。")
                PillAction("清除失效快照", ready, Modifier.fillMaxWidth()) { app.applyModule(ModuleAction.Forget) }
                return@Column
            }
            if (!live.ok) {
                ModuleProblem(app, live.message)
                return@Column
            }
            if (!live.canSet) {
                Caption(when {
                    !live.instant -> "请更新单刷模块并重启"
                    live.mcaReason == "ambiguous" -> "检测到两份不同的限流表"
                    live.mcaReason == "format" -> "限流表数据异常"
                    live.mcaReason == "control" -> "系统未开放可写的限流节点"
                    live.mcaReason == "flat" -> when (live.voteReason) {
                        "format" -> "快充列同值，未识别到单泵和多泵读数"
                        "readonly" -> "快充列同值，快充投票节点只读"
                        "missing" -> "快充列同值，未找到快充投票接口"
                        else -> "快充列同值，请升级单刷模块并重启"
                    }
                    live.mcaReason in listOf("table", "unreadable") -> "未读到限流表，电流接口不可写"
                    else -> "未检测到可写的充电接口"
                })
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PillAction("复制诊断", ready, Modifier.weight(1f)) { app.copyDiagnostics() }
                    PillAction("重新检测", ready, Modifier.weight(1f)) { app.init() }
                }
                return@Column
            }

            val pending = live.queueAmount?.takeIf { live.queueState == "pending" }
            var preferMa by rememberSaveable(live.driver, live.queuedText, live.manual, live.baseW) {
                mutableStateOf(if (pending != null) live.queueCurrent else live.manual && live.baseW == null)
            }
            val useMa = currentDriver && (preferMa || live.maxW == 0)
            val minimum = if (useMa) live.minMa else live.minW
            val maximum = if (useMa) live.maxMa else live.maxW
            val unit = if (useMa) "mA" else "W"
            var watts by rememberSaveable(live.driver, live.manual, live.baseW, live.queuedText) {
                mutableStateOf((pending?.takeUnless { live.queueCurrent } ?: live.baseW?.takeIf { live.manual && it > 0 }
                    ?: live.watts?.takeIf { live.enabled && it > 0 }
                    ?: (when (live.driver) {
                        ChargeDriver.MCA, ChargeDriver.SIC, ChargeDriver.VOTE -> 30
                        ChargeDriver.QTI -> 8
                        else -> 15
                    }).coerceIn(live.minW, maxOf(live.minW, live.maxW))).toString())
            }
            var current by rememberSaveable(live.driver, live.manual, live.baseMa, live.queuedText) {
                mutableStateOf((pending?.takeIf { live.queueCurrent } ?: live.baseMa?.takeIf { live.manual && it > 0 }
                    ?: live.ma?.takeIf { live.enabled && it > 0 } ?: 1500.coerceIn(live.minMa, maxOf(live.minMa, live.maxMa))).toString())
            }
            var percent by rememberSaveable(live.driver, live.manual, live.basePct, live.queuedText) {
                mutableStateOf((live.queuePercent?.takeIf { pending != null } ?: live.basePct?.takeIf { live.manual && it > 0 }
                    ?: live.percent?.takeIf { live.enabled && it > 0 } ?: 100).toString())
            }
            val text = if (useMa) current else watts
            val value = text.toIntOrNull() ?: 0
            val pct = percent.toIntOrNull() ?: 0
            val validRatio = currentDriver || pct in 1..100
            val valid = value in minimum..maximum && validRatio
            var fine by rememberSaveable(live.driver) { mutableStateOf(false) }
            val change: (String) -> Unit = { if (useMa) current = it else watts = it }
            val send: (Int, ModuleStatus?) -> Unit = { selected, touch ->
                if (ready && selected in minimum..maximum && validRatio) {
                    app.applyModule(if (useMa) ModuleAction.Current(selected)
                        else ModuleAction.Watts(selected, if (currentDriver) null else pct), touch)
                }
            }

            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Glyph(Mark.Adjust, Ocean.accent, 20.dp)
                Spacer(Modifier.width(7.dp))
                CardTitle(if (live.deferPower) "下次充电" else "实时调功率", Modifier.weight(1f))
                if (currentDriver && live.maxW > 0) {
                    Segments("W", "mA", useMa, Modifier.clip(CircleShape).background(Ocean.accent.copy(.09f))) {
                        if (ready) preferMa = it
                    }
                }
            }
            if (maximum < minimum) {
                ModuleProblem(app, "当前无可用范围")
                return@Column
            }
            var drag by remember(useMa, live.driver) { mutableStateOf<Pair<ModuleStatus, Int>?>(null) }
            val previewMa = if (!useMa) live.previewWattsMa(value) else null
            val capped = !useMa && live.exceedsCeiling(value)
            val thermal = live.thermal != HeatMode.OFF && live.stage in listOf("warm", "hot", "sensor")
            val applied = when {
                live.driver == ChargeDriver.VOTE && live.voteState == "changed" -> "需重新应用"
                live.driver == ChargeDriver.VOTE && live.ma != null -> "${live.ma} mA"
                !live.enabled -> "跟随系统"
                mca -> "${live.mcaLevel} 档 · ${live.ma ?: "—"} mA"
                currentDriver -> "${live.ma ?: "—"} mA"
                else -> "${live.watts ?: "—"} W · ${live.percent ?: "—"}%"
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.clearAndSetSemantics { contentDescription = "${text.ifEmpty { "—" }} $unit" }) {
                        FlowNumber(text.ifEmpty { "—" }, if (text.length >= 5) 23 else 34, Ocean.accent,
                            animate = drag == null && !fine)
                        Text(" $unit",color=Ocean.accent,fontSize=16.sp,fontWeight=FontWeight.Medium)
                    }
                    Caption(when {
                        !validRatio -> "请检查慢充比例"
                        !valid -> "范围 $minimum–$maximum $unit"
                        capped && (live.baseW != value || live.deferPower) -> "预计 ${live.estimateLimit(previewMa)}"
                        capped -> "目标上限"
                        instant -> "松手即调"
                        live.deferPower -> "接电后生效一次"
                        else -> "点应用生效"
                    })
                }
                Column(horizontalAlignment = Alignment.End) {
                    Caption(when {
                        thermal -> "温控限充中"
                        live.driver == ChargeDriver.VOTE && live.voteState == "masked" -> "其他限流生效"
                        live.driver == ChargeDriver.VOTE -> "快充较低限值"
                        !useMa && live.enabled && previewMa != null && live.ma != null ->
                            "当前上限 ${live.estimateLimit(live.ma)}"
                        else -> "当前上限"
                    })
                    Text(applied, fontSize = 15.sp, color = Ocean.ink, fontWeight = FontWeight.SemiBold)
                }
            }
            if (maximum > minimum) {
                // Capture both the driver's initial state and the last integer. A release may
                // arrive before recomposition, or after a plug/driver change during the drag.
                Slider(value.coerceIn(minimum, maximum).toFloat(), { position ->
                    val n = position.roundToInt().coerceIn(minimum, maximum)
                    drag = (drag?.first ?: live) to n
                    change(n.toString())
                }, Modifier.fillMaxWidth()
                    .instrumentTrack((value-minimum).toFloat()/(maximum-minimum),drag!=null,ready && validRatio)
                    .semantics { contentDescription = if (useMa) "电流上限" else "功率上限" },
                    ready && validRatio, minimum.toFloat()..maximum.toFloat(),
                    onValueChangeFinished = {
                        val end = drag
                        drag = null
                        if (end != null && end.first.canInstant && instant) send(end.second, end.first)
                    },
                    colors = SliderDefaults.sliderColors(
                        foregroundColor = Ocean.accent, backgroundColor = Ocean.accent.copy(alpha = .13f),
                        thumbColor = androidx.compose.ui.graphics.Color.White))
            }
            val choices = when {
                useMa && live.driver != ChargeDriver.QTI -> listOf(1500, 5000, 9000)
                useMa -> listOf(750, 1500, 2500)
                live.driver == ChargeDriver.QTI -> listOf(3, 5, 8)
                maximum >= 70 -> listOf(15, 30, 45, 70)
                else -> listOf(15, 30, 45)
            }.map { it.coerceIn(minimum, maximum) }.distinct()
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for (choice in choices) {
                    PillAction("$choice $unit", ready && validRatio, Modifier.weight(1f), primary = value == choice) {
                        change(choice.toString())
                        if (instant) send(choice, live)
                    }
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PillAction(if (fine) "收起" else "精调", ready, Modifier.weight(1f)) { fine = !fine }
                if (live.manual && live.saved) {
                    PillAction("恢复原值", ready, Modifier.weight(1f)) { app.applyModule(ModuleAction.Restore) }
                }
                if (!instant || fine || maximum == minimum) {
                    PillAction(if (!live.deferPower) "应用" else if (pending != null) "更新预约" else "预约",
                        ready && valid, Modifier.weight(1f), primary = true) { send(value, if (instant) live else null) }
                }
            }
            if (fine) {
                NumericField(text, { change(it.filter(Char::isDigit).take(5)) },
                    if (useMa) "上限 (mA)" else "目标 (W)", "$minimum–$maximum $unit")
                if (!currentDriver) NumericField(percent, { percent = it.filter(Char::isDigit).take(3) },
                    "慢充比例 (%)", "1–100%")
                live.mcaPreview(value, useMa)?.let { (row, ma) -> Caption("预计第 $row 档 · $ma mA") }
                Caption(when (live.driver) {
                    ChargeDriver.MCA -> "MCA · 本机 ${live.mcaSteps.size} 档 · 向下选档"
                    ChargeDriver.VOTE -> "快充 · 单泵 ${live.voteSingle} / 多泵 ${live.voteMulti} mA"
                    ChargeDriver.SIC -> "MCA 电流上限 · 恢复到首次读数"
                    ChargeDriver.QTI -> "高通限流 · 按电压换算"
                    else -> "OPlus 慢充"
                })
                if (live.manual) live.baseW?.let { Caption("已设目标 $it W") }
            }
        }
    }
}

@Composable
internal fun CustomModeCard(app: AppState, live: ModuleStatus?, expanded: Boolean, onToggle: () -> Unit) {
    val active = live?.thermal?.let { it != HeatMode.OFF } == true
    val blocked = live?.eclipseActive == true || live?.paused == true ||
        (live?.hasEclipseGuard != true && app.xiaomiDevice && app.modulePath != null && app.thermalMode != "official")
    val stage = when (live?.stage) {
        "normal" -> "正常"
        "warm" -> "温热"
        "hot" -> "高温"
        "sensor" -> "温度缺失"
        else -> "待检测"
    }
    val label = when {
        live?.restorePending == true -> "待还原"
        live?.error == "backup" -> "配置异常"
        live?.paused == true -> "已暂停"
        live?.workerStopped == true -> "未运行"
        active -> "当前 · $stage"
        else -> null
    }
    SectionCard(expand = true) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                CardTitle("自定义", Modifier.weight(1f))
                if (label != null) StatusBadgeChip(label, Ocean.accent, filled = active && !blocked)
                PillAction(if (expanded) "收起" else "设置", true, onClick = onToggle)
            }
            val capability = when {
                live?.ok != true || live.thermal == null -> null
                live.cpus > 0 && live.canSet -> "CPU 与充电联动"
                live.cpus > 0 -> "CPU 限频"
                live.canSet -> "充电限流"
                else -> null
            }
            Caption(when {
                live?.paused == true -> "已保留参数。小米定制温控恢复官方后，自定义档自动继续。"
                blocked && active -> "当前模块无法自动暂停。请先关闭自定义档，避免与小米定制温控同时运行。"
                blocked -> "小米定制温控已接管。请先恢复官方模式，再启用自定义档。"
                capability != null -> capability
                live?.ok == true && live.thermal != null -> "当前未检测到可调节的 CPU 或充电接口。"
                else -> "按电池温度自动调节，需启用 ChargeTune 模块。"
            })
            if (active && !live.paused) {
                live.thresholds?.let {
                    Caption("电池 ${live.temperature ?: "—"} °C    温热 ${it.warm} °C    高温 ${it.hot} °C")
                }
            }
            if (!expanded) return@Column
            if (live == null) {
                Caption("安装 ChargeTune 模块并重启后，授予应用 root 权限。")
                if (app.rooted) PillAction("重新检测", !app.busy, Modifier.fillMaxWidth()) { app.init() }
                else PillAction("授权 root", !app.busy, Modifier.fillMaxWidth()) { app.requestRoot() }
                return@Column
            }
            if (live.error == "backup") {
                Caption("无法读取配置。重置将清除自定义档参数，尝试还原 CPU 和充电设置。")
                PillAction("重置并关闭自定义档", !app.busy, Modifier.fillMaxWidth()) {
                    app.applyModule(ModuleAction.Thermal(HeatMode.OFF))
                }
                PillAction("重新检测", !app.busy, Modifier.fillMaxWidth()) { app.init() }
                return@Column
            }
            if ((!live.ok && live.error != "eclipse") || live.thermal == null) {
                ModuleProblem(app, if (!live.ok) live.message else "请更新 ChargeTune 模块以使用自定义档。")
                return@Column
            }
            if (live.workerStopped) Caption("参数已保存，服务未运行。请重新应用或关闭自定义档。")
            live.thermalIssue?.let { Caption(it) }
            when {
                blocked -> if (active) live.thresholds?.let {
                    Caption("已保存温热 ${it.warm} °C、高温 ${it.hot} °C，手动功率独立生效。")
                }
                live.temperature == null -> Caption("缺少电池温度读数，请检查传感器。")
                !live.canHeat -> Caption("未检测到可用的调节接口。")
                else -> {
                    if (live.thermal.legacy) Caption("已载入旧版「${live.thermal.label}」参数。应用后转为自定义档。")
                    if (live.conflict) Caption("系统已接管限充，请在功率页检查快照。")
                    if (live.canSet) when (live.driver) {
                        ChargeDriver.MCA -> Caption("温热按 1500 mA 选档，高温用最低档。")
                        ChargeDriver.SIC, ChargeDriver.VOTE -> Caption("温热 1500 mA，高温 750 mA。")
                        ChargeDriver.QTI -> Caption("温热限流 1500 mA，高温限流 750 mA。")
                        ChargeDriver.OPLUS -> Caption("温热限充 15 W，高温限充 8 W。")
                        ChargeDriver.NONE -> Unit
                    }
                    ThermalEditor(app, live)
                }
            }
            if (active || live.restorePending) {
                PillAction(if (live.restorePending) "重试还原" else "关闭并还原自定义档",
                    !app.busy, Modifier.fillMaxWidth()) {
                    app.applyModule(ModuleAction.Thermal(HeatMode.OFF))
                }
            }
        }
    }
}

@Composable
private fun ThermalEditor(app: AppState, live: ModuleStatus) {
    val initial = live.thresholds ?: requireNotNull(HeatMode.PRO.defaults)
    var warm by rememberSaveable(initial) { mutableStateOf(initial.warm.toString()) }
    var hot by rememberSaveable(initial) { mutableStateOf(initial.hot.toString()) }
    var warmCpu by rememberSaveable(initial) { mutableStateOf(initial.warmCpu.toString()) }
    var hotCpu by rememberSaveable(initial) { mutableStateOf(initial.hotCpu.toString()) }
    val target = Thresholds(warm.toIntOrNull() ?: 0, hot.toIntOrNull() ?: 0,
        warmCpu.toIntOrNull() ?: 0, hotCpu.toIntOrNull() ?: 0)
    NumericField(warm, { warm = it }, "温热阈值 (°C)", "33–50 °C")
    NumericField(hot, { hot = it }, "高温阈值 (°C)", "35–52 °C，至少比温热高 2 °C")
    if (live.cpus > 0) {
        NumericField(warmCpu, { warmCpu = it }, "温热 CPU 上限 (%)", "各簇最高频率的 50–95%")
        NumericField(hotCpu, { hotCpu = it }, "高温 CPU 上限 (%)", "至少 35%，不超过温热比例")
    }
    Caption("降温 2 °C 后退档。重启后仍生效，保留原厂停充温度。")
    if (!live.hasEclipseGuard) Caption("旧版模块可能拒绝新范围内的参数，请同步升级模块。")
    PillAction("应用自定义档", !app.busy && target.valid, Modifier.fillMaxWidth(), primary = true) {
        app.applyModule(ModuleAction.Thermal(HeatMode.CUSTOM, target))
    }
}
