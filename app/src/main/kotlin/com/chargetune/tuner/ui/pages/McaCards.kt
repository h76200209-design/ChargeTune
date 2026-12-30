package com.chargetune.tuner.ui.pages

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.chargetune.tuner.core.ChargeImage
import com.chargetune.tuner.core.McaPolicy
import com.chargetune.tuner.state.AppState
import com.chargetune.tuner.ui.components.*
import top.yukonga.miuix.kmp.basic.HorizontalDivider

@Composable
internal fun McaOverview(app: AppState, image: ChargeImage, mca: McaPolicy) {
    SectionCard {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                CardTitle(mca.label, Modifier.weight(1f))
                StatusBadgeChip(mca.id, Ocean.accent)
            }
            Caption(if (mca.ultra) "P12X · ATL 与 COSLIGHT · 双套 JEITA" else "P11 · ATL 与 LWN · 本地与全球配置")
            InfoLine("设计容量", "${mca.capacity} mAh")
            InfoLine("协议上限", "${mca.maxWatts} W · ${mca.maxCurrent} mA")
            InfoLine("第三方 PPS 标记", if (mca.thirdPps) "开启" else "未启用")
            Caption(if (image.bareMca) "原图无 AVB，只可离线导出同尺寸 IMG。" else image.integrity.kind.label)
            if (mca.shared) {
                Caption("此镜像包含多个项目。只下调 P12X 基础表，保留其他项目的覆盖配置，仅可离线导出。")
            } else if (image.payloadOnly) {
                Caption("只导出未签名的 DTBO 载荷，请勿直接刷入。")
            } else {
                val legacy = app.imageInfo != null
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PillAction("专用调校", !app.busy, Modifier.weight(1f), primary = !legacy) { app.selectMcaEditor(false) }
                    PillAction("原版 MCA", !app.busy, Modifier.weight(1f), primary = legacy) { app.selectMcaEditor(true) }
                }
                Caption(if (legacy) "原版引擎与专用调校分别生成，参数不会叠加。"
                    else "原版 MCA 保留 quick_charge 调校与第三方 PPS 选项。")
            }
        }
    }
}

@Composable
internal fun McaEditor(app: AppState, policy: McaPolicy) {
    val input = app.targets
    @Composable fun field(key: String, hint: String, unit: String = "mA") {
        NumericField(input[key].orEmpty(), { app.setTarget(key, it) }, "$key ($unit)", hint)
    }
    SectionCard {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            CardTitle("温区目标")
            Caption("沿用原版目标加 10 W 的换算规则，再按各段电压下调电流。留空保留原值，温控、停充点和电压不变。")
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PillAction("50 W / 高温 30 W", !app.busy, Modifier.weight(1f)) {
                    app.setMcaTargets(mapOf(McaPolicy.NORMAL to "50", McaPolicy.HOT to "30", McaPolicy.START to "45"))
                }
                PillAction("清空", !app.busy) { app.setMcaTargets(emptyMap()) }
            }
            field(McaPolicy.NORMAL, "1–70 W，换算上限 11–80 W", "W")
            field(McaPolicy.HOT, "1–70 W，不超过正常功率", "W")
            field(McaPolicy.START, "30–${policy.lastTemperature} °C，配合高温功率使用，默认 45 °C", "°C")
            val request = input[McaPolicy.START]?.takeIf { it.isNotBlank() }?.toIntOrNull() ?: 45
            if (request in 30..policy.lastTemperature) {
                val actual = policy.actualStarts(request).joinToString(" / ")
                Caption("保留原温区边界。选择 $request °C 时，各表从 $actual °C 所在温区开始限流。")
            }
            if (policy.singleBand) Caption("单段 temp_para 仅受正常功率和快充电流限制。高温目标只下调有温区分段的表。")
            HorizontalDivider()
            CardTitle("协议与电流")
            Caption("这些数值直接作为上限，不加 10 W。多项同时填写时取更低值。")
            if (!policy.ultra && policy.maxWatts == 100 && policy.maxCurrent == 17600 &&
                policy.ppsBus == 5000 && policy.ppsBattery == 20000) {
                PillAction("降 10 W 预设 · 90 W / 15400 mA", !app.busy, Modifier.fillMaxWidth()) {
                    app.setMcaTargets(mapOf(McaPolicy.POWER to "90", McaPolicy.CURRENT to "15400",
                        McaPolicy.BUS to "4500", McaPolicy.BATTERY to "17600"))
                }
            }
            field(McaPolicy.POWER, "PD、快充与电量计功率标记，原值 ${policy.maxWatts} W", "W")
            field(McaPolicy.CURRENT, "快充、温区与阶段曲线，原值 ${policy.maxCurrent} mA")
            field(McaPolicy.PPS, "单独限制非原厂 PPS 电流，原值 ${policy.ppsMax} mA")
            policy.ppsBus?.let { field(McaPolicy.BUS, "全球配置输入上限，原值 $it mA") }
            policy.ppsBattery?.let { field(McaPolicy.BATTERY, "全球配置电池侧上限，原值 $it mA") }
            val ready = !app.busy && input.values.any { it.isNotBlank() }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PillAction("预览改动", ready, Modifier.weight(1f)) { app.preview() }
                PillAction(if (app.chargeImage?.payloadOnly == true) "生成载荷" else "生成镜像",
                    ready, Modifier.weight(1f), primary = true) { app.generate() }
            }
        }
    }
}
