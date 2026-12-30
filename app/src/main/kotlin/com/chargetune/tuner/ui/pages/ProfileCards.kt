package com.chargetune.tuner.ui.pages

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.chargetune.tuner.core.ChargeImage
import com.chargetune.tuner.core.ChargeProfile
import com.chargetune.tuner.core.Integrity
import com.chargetune.tuner.state.AppState
import com.chargetune.tuner.ui.components.SectionCard
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.HorizontalDivider
import top.yukonga.miuix.kmp.basic.TabRowWithContour
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
private fun Note(text: String, warn: Boolean = false) {
    Text(
        text = text,
        style = MiuixTheme.textStyles.footnote1,
        color = if (warn) MiuixTheme.colorScheme.primary else MiuixTheme.colorScheme.onSurfaceVariantSummary,
    )
}

@Composable
internal fun QtiChargeCard(app: AppState) {
    val current = app.qtiLimit ?: return
    var value by rememberSaveable(current.saved) { mutableStateOf("") }
    SectionCard {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            InfoLine("高通充电限流", current.label)
            Note("直接请求驱动限制电流，不写入 DTBO。实际电流还受系统温控和充电协议限制。")
            NumericField(value, { value = it }, "电流上限 (mA)", "1–3000 mA，保留已有的系统限制")
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(
                    text = "恢复原设置",
                    onClick = { app.applyQtiLimit("", restore = true) },
                    enabled = !app.busy && app.qtiRestore != null,
                    modifier = Modifier.weight(1f),
                )
                TextButton(
                    text = "应用限流",
                    onClick = { app.applyQtiLimit(value) },
                    enabled = !app.busy && value.isNotBlank(),
                    colors = ButtonDefaults.textButtonColorsPrimary(),
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
internal fun SlowChargeCard(app: AppState) {
    val current = app.slowCharge
    SectionCard {
        if (current == null) {
            Note("未检测到可读写的 slow_chg_en 接口。当前系统仍可离线编辑 DTBO。")
            return@SectionCard
        }
        var watts by rememberSaveable(current.command) { mutableStateOf(if (current.enabled) current.watts.toString() else "") }
        var pct by rememberSaveable(current.command) { mutableStateOf(if (current.enabled) current.percent.toString() else "100") }
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            InfoLine("系统慢充", current.label)
            Note("通过系统接口申请限功率，无需刷机。协议和系统策略会影响实际功率，设置可能被系统覆盖。")
            NumericField(watts, { watts = it }, "慢充目标 (W)", "1–120 W，实际功率由驱动决定")
            NumericField(pct, { pct = it }, "充电曲线比例 (%)", "1–100，数值越低限制越强")
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(
                    text = "恢复原设置",
                    onClick = { app.applySlowCharge("", "", restore = true) },
                    enabled = !app.busy && app.slowRestore != null,
                    modifier = Modifier.weight(1f),
                )
                TextButton(
                    text = "应用慢充",
                    onClick = { app.applySlowCharge(pct, watts) },
                    enabled = !app.busy && watts.isNotBlank() && pct.isNotBlank(),
                    colors = ButtonDefaults.textButtonColorsPrimary(),
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
internal fun ProfileCard(app: AppState, image: ChargeImage, profile: ChargeProfile) {
    SectionCard {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(profile.name, style = MiuixTheme.textStyles.headline1)
            Note("SHA-256 ${image.sha.take(16)}…   ·   共 ${image.entryCount} 个设备树条目")
            if (image.profiles.size > 1) {
                Note("按项目号选择，仅调整所选项目。离线导入时请核对目标设备。")
                TabRowWithContour(
                    tabs = image.profiles.map { it.id },
                    selectedTabIndex = image.profiles.indexOf(profile),
                    onTabSelected = { app.selectProfile(image.profiles[it].id) },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            InfoLine(if (profile.xiaomi) "设备代号" else "项目号", profile.id)
            InfoLine("目标条目", profile.indices.joinToString("、") { "#$it" })
            HorizontalDivider()
            val status = image.integrity.kind
            Note(status.label, warn = status != Integrity.HASH)
            when {
                image.payloadOnly -> Note("只导出未签名的 DTBO 载荷，请勿直接刷入。", warn = true)
                status == Integrity.MISMATCH || !image.integrity.exactPayload ->
                    Note("原始数据与校验信息不匹配，仅可离线分析和导出。", warn = true)
                !app.imported && !app.canWriteSource -> Note("机型或来源不一致，只允许导出。", warn = true)
            }
            if (profile.xiaomi) {
                InfoLine("限流档位 (mA)", profile.currentsMa.joinToString(" / "))
                Note("这些档位由系统选择。镜像没有提供每档对应的温度，无法据此推算充电瓦数。")
            } else {
                val variants = profile.variants
                var index by rememberSaveable(image.sha, profile.id) { mutableStateOf(0) }
                val table = variants[index.coerceIn(variants.indices)]
                if (variants.size > 1) {
                    Note("切换查看电芯配置。限流会分别作用于本项目内的各套配置。")
                    TabRowWithContour(
                        tabs = variants.map { it.variant },
                        selectedTabIndex = index,
                        onTabSelected = { index = it },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                InfoLine("PD / QC", "${table.protocols.getValue("PD").values.single()} / ${table.protocols.getValue("QC").values.single()} mA")
                InfoLine("UFCS / PPS", "${table.protocols.getValue("UFCS").values.single()} / ${table.protocols.getValue("PPS").values.single()} mA")
                HorizontalDivider()
                InfoLine("电池温区", "亮屏上限   /   浮充电压")
                val temps = table.temperatures.map { it / 10 }
                table.screenCurrents.forEachIndexed { i, value ->
                    val range = when (i) {
                        0 -> "低于 ${temps.first()}°C"
                        temps.size -> "${temps.last()}°C 以上"
                        else -> "${temps[i - 1]} ~ ${temps[i]}°C"
                    }
                    InfoLine(range, "$value mA   /   ${table.fv[i]} mV")
                }
            }
        }
    }
}

@Composable
internal fun ProfileEditor(app: AppState, profile: ChargeProfile) {
    @Composable
    fun target(key: String, hint: String, unit: String = "mA") {
        NumericField(
            value = app.targets[key].orEmpty(),
            onValueChange = { app.setTarget(key, it) },
            label = "$key ($unit)",
            hint = hint,
        )
    }
    SectionCard {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (profile.xiaomi) {
                Note("留空保留原值。各档需逐档递减，最高不超过原第一档。提高后几档会削弱热限流，可能导致电池过热。", warn = true)
                profile.currentsMa.forEachIndexed { i, ma -> target("档位 ${i + 1}", "原值 $ma mA") }
            } else {
                Note("只下调上限，留空保留原值。按温区限制亮屏和高低电压档，原有停充区间和电压保护保持不变。")
                target("有线电流", "限制有线 FCC，单位 mA")
                target("高温电流", "高温时进一步限流")
                target("高温起点", "默认 45°C，可选 ${profile.thresholds.joinToString("、")}°C", "°C")
                HorizontalDivider()
                Note("各协议独立限流。PD、QC 为输入限流，PPS、UFCS 为对应协议的电流上限。")
                profile.batteries.first().protocols.keys.forEach { key ->
                    val values = profile.batteries.map { it.protocols.getValue(key).values.single() }.distinct()
                    target(key, "原值 ${values.joinToString(" / ")} mA")
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(
                    text = "预览改动",
                    onClick = app::preview,
                    enabled = !app.busy,
                    modifier = Modifier.weight(1f),
                )
                TextButton(
                    text = if (app.chargeImage?.payloadOnly == true) "生成载荷" else "生成镜像",
                    onClick = app::generate,
                    enabled = !app.busy,
                    colors = ButtonDefaults.textButtonColorsPrimary(),
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}
