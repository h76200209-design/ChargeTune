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
import java.util.Locale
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
internal fun ModuleChargeCard(app: AppState, live: ModuleStatus) {
    SectionCard {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            val mca = live.driver == ChargeDriver.MCA
            val qti = live.currentControl
            ModuleHeading("实时调功率", when {
                live.conflict -> "系统已接管"
                !live.ok -> "模块未就绪"
                mca -> "小米 MCA 限档"
                qti -> "高通限流"
                live.driver == ChargeDriver.OPLUS -> "OPlus 慢充"
                else -> "仅监测"
            })
            live.queueNote?.let { note ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Caption(note, Modifier.weight(1f))
                    PillAction(if (live.queueState == "pending") "取消预约" else "清除记录",
                        !app.busy && live.ok) {
                        app.applyModule(ModuleAction.CancelQueued)
                    }
                }
            }
            if (live.conflict) {
                Caption("驱动值已被系统或其他工具改动。清除旧快照会保留当前驱动值，之后无法用此快照恢复。")
                PillAction("清除失效快照", !app.busy, Modifier.fillMaxWidth()) {
                    app.applyModule(ModuleAction.Forget)
                }
                return@Column
            }
            if (!live.ok) {
                ModuleProblem(app, live.message)
                return@Column
            }
            if (live.driver == ChargeDriver.NONE) {
                if (live.family != null) {
                    val model = if (live.family == "k90ultra") "K90 Ultra" else "K90"
                    CardTitle("红米 $model · Xiaomi MCA")
                    val limit = live.mcaMa?.let { "$it mA" }
                    val level = live.mcaLevel?.let { "档位 $it" }
                    if (limit != null || level != null) {
                        InfoLine("有线温控", listOfNotNull(limit, level).joinToString(" · "))
                        Caption("这里显示温控档位或电流上限，实际电流见概览。")
                    }
                    Caption(when (live.mcaReason) {
                        "table" -> "当前固件的有线限流表无法匹配，已保留只读。可在下方导入 DTBO。"
                        "control" -> "未确认原厂温控状态或限档接口不可写，已保留只读。"
                        else -> "未检测到兼容的实时写入接口。可在下方导入 DTBO。"
                    })
                } else {
                    Caption("ChargeTune 已连接。本机没有可调充电接口，可在温控页查看 CPU 支持情况。")
                }
                return@Column
            }
            val measured = app.samples.lastOrNull()?.watts?.let { String.format(Locale.ROOT, "%.1f", it) }
            val active = when {
                !live.enabled -> "跟随系统"
                mca -> "第 ${live.mcaLevel} 档 · ${live.ma ?: "—"} mA"
                qti -> "${live.ma ?: "—"} mA"
                else -> "${live.watts ?: "—"} W · ${live.percent ?: "—"}%"
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Caption(when (live.chargeStatus) {
                        "Discharging" -> "电池侧 · 放电"
                        "Charging" -> "电池侧 · 充电"
                        else -> "电池侧功率"
                    })
                    Text("${measured ?: "—"} W", color = Ocean.ink, fontSize = 27.sp, fontWeight = FontWeight.Bold)
                }
                Column(horizontalAlignment = Alignment.End) {
                    Caption("驱动当前设置")
                    Text(active, color = Ocean.accent, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                }
            }
            if (mca) {
                Caption("按本机有线快充表向下选档。档位电流为快充列标称值，实际功率看电池侧读数。")
                live.mcaMa?.let { InfoLine("当前有线温控读数", "$it mA") }
            }
            if (live.manual) {
                val base = if (qti) (live.baseW?.let { "$it W → " } ?: "") + "${live.baseMa ?: "—"} mA"
                    else "${live.baseW ?: "—"} W · ${live.basePct ?: "—"}%"
                Caption("手动目标  $base")
            }
            val pending = live.queueAmount?.takeIf { live.queueState == "pending" }
            var preferMa by rememberSaveable(live.driver, live.queuedText, live.manual, live.baseW) {
                mutableStateOf(live.maxW == 0 || if (pending != null) live.queueCurrent else live.manual && live.baseW == null)
            }
            val useMa = qti && (preferMa || live.maxW == 0)
            if (qti && live.maxW > 0) {
                Segments("按功率", "按电流", useMa, Modifier.fillMaxWidth().clip(CircleShape)
                    .background(Ocean.accent.copy(.09f)), large = true) { preferMa = it }
            }
            val minimum = if (useMa) live.minMa else live.minW
            val maximum = if (useMa) live.maxMa else live.maxW
            val unit = if (useMa) "mA" else "W"
            var watts by rememberSaveable(live.driver, live.manual, live.baseW, live.queuedText) {
                mutableStateOf((pending?.takeUnless { live.queueCurrent } ?: live.baseW?.takeIf { live.manual && it > 0 } ?: live.watts?.takeIf { live.enabled && it > 0 }
                    ?: minOf(when { mca -> 30; qti -> 8; else -> 15 }, live.maxW)).toString())
            }
            var current by rememberSaveable(live.driver, live.manual, live.baseMa, live.queuedText) {
                mutableStateOf((pending?.takeIf { live.queueCurrent } ?: live.baseMa?.takeIf { live.manual && it > 0 } ?: live.ma?.takeIf { live.enabled && it > 0 }
                    ?: minOf(1500, live.maxMa)).toString())
            }
            var percent by rememberSaveable(live.driver, live.manual, live.basePct, live.queuedText) {
                mutableStateOf((live.queuePercent?.takeIf { pending != null } ?: live.basePct?.takeIf { live.manual && it > 0 }
                    ?: live.percent?.takeIf { live.enabled && it > 0 } ?: 100).toString())
            }
            val text = if (useMa) current else watts
            val change: (String) -> Unit = { if (useMa) current = it else watts = it }
            val value = text.toIntOrNull() ?: 0
            val pct = percent.toIntOrNull() ?: 0
            if (maximum >= minimum) {
                val label = if (useMa) "电流上限 (mA)" else "目标功率 (W)"
                val note = when {
                    qti && live.maxW == 0 -> "，暂无有效电压，仅支持电流"
                    qti && !useMa -> "，按应用时的电池电压换算"
                    else -> ""
                }
                NumericField(text, change, label, "$minimum–$maximum $unit$note")
                live.mcaPreview(value, useMa)?.let { (row, ma) ->
                    Caption("预计选用第 $row 档 · 快充列 $ma mA")
                }
                if (maximum > minimum) {
                    Slider(value.coerceIn(minimum, maximum).toFloat(), { change(it.roundToInt().toString()) },
                        Modifier.fillMaxWidth().semantics { contentDescription = label }, !app.busy,
                        minimum.toFloat()..maximum.toFloat(),
                        colors = SliderDefaults.sliderColors(
                            foregroundColor = Ocean.accent,
                            backgroundColor = Ocean.accent.copy(alpha = .13f),
                            thumbColor = androidx.compose.ui.graphics.Color.White,
                        ))
                }
                val choices = when {
                    useMa && mca -> listOf(1500, 5000, 9000)
                    mca -> listOf(15, 30, 45)
                    useMa -> listOf(750, 1500, 2500)
                    qti -> listOf(3, 5, 8)
                    else -> listOf(8, 15, 30)
                }.map { it.coerceIn(minimum, maximum) }.distinct()
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (choice in choices) {
                        PillAction("$choice $unit", !app.busy, Modifier.weight(1f), primary = value == choice) {
                            change(choice.toString())
                        }
                    }
                }
                if (!qti) NumericField(percent, { percent = it }, "充电曲线比例 (%)", "1–100%，比例越低限制越强")
            } else Caption("当前没有可设范围，请刷新驱动状态。")
            Caption(if (live.deferPower)
                "当前未充电，可预约一次。接电后由模块自动应用，无需保持应用打开。"
                else "手动目标在本次启动内有效。恢复会同时取消预约，自定义档仍可限充。")
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PillAction("恢复原设置", !app.busy && live.manual && live.saved, Modifier.weight(1f)) {
                    app.applyModule(ModuleAction.Restore)
                }
                val applyLabel = when {
                    !live.deferPower -> "应用目标"
                    live.queueState == "pending" -> "更新预约"
                    else -> "下次充电应用"
                }
                PillAction(applyLabel, !app.busy && live.canSet && value in minimum..maximum && (qti || pct in 1..100),
                    Modifier.weight(1f), primary = true) {
                    app.applyModule(if (useMa) ModuleAction.Current(value) else ModuleAction.Watts(value, if (qti) null else pct))
                }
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
    SectionCard {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                CardTitle("自定义", Modifier.weight(1f))
                if (label != null) StatusBadgeChip(label, Ocean.accent, filled = active && !blocked)
                PillAction(if (expanded) "收起" else "设置", true, onClick = onToggle)
            }
            val capability = when {
                live?.ok != true || live.thermal == null -> null
                live.cpus > 0 && live.canSet -> "按电池温度调节 CPU 频率和充电上限"
                live.cpus > 0 -> "按电池温度调节 CPU 频率上限"
                live.canSet -> "按电池温度调节充电上限"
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
                    if (live.conflict) Caption("系统已接管限充，请在调校页检查快照。")
                    if (live.canSet) when (live.driver) {
                        ChargeDriver.MCA -> Caption("温热切至第 13 档，高温切至第 15 档，保留更低的既有上限。")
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
    if (!live.hasEclipseGuard) Caption("旧版模块可能拒绝新范围内的参数，请同步升级至 1.4.3。")
    PillAction("应用自定义档", !app.busy && target.valid, Modifier.fillMaxWidth(), primary = true) {
        app.applyModule(ModuleAction.Thermal(HeatMode.CUSTOM, target))
    }
}
