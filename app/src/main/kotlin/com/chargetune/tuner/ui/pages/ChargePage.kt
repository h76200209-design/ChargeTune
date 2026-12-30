package com.chargetune.tuner.ui.pages

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.chargetune.tuner.core.Change
import com.chargetune.tuner.core.ParaRow
import com.chargetune.tuner.state.AppState
import com.chargetune.tuner.ui.components.*
import com.chargetune.tuner.ui.theme.ChargeTuneColors
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.HorizontalDivider
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.TabRowWithContour
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.glass.GlassSegmentedTabRow
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme

private val OvpOptions = listOf("保留", "开启", "去除")

/**
 * 充电调校页面：负责 Root 检测、DTBO 备份/解析、调校参数编辑、改动预览、镜像生成与刷入回滚。
 */
@Composable
fun ChargePage(
    scroll: androidx.compose.foundation.lazy.LazyListState,
    app: AppState,
    bottomInsetPadding: Dp,
    onRequestFlashConfirm: () -> Unit,
    onRequestRollbackConfirm: () -> Unit,
    modifier: Modifier = Modifier,
) {
    LiquidPage("充电调校", bottomInsetPadding, modifier, scroll = scroll, actions = {
        PillAction("刷新", !app.busy) { app.init() }
    }) {
        val live = app.live
        if (live != null && app.rooted) {
            item(key = "module_charge") { ModuleChargeCard(app, live) }
        } else if (app.qtiLimit != null && app.rooted) {
            item(key = "qti_limit") {
                SmallTitle(text = "系统限流")
                QtiChargeCard(app)
            }
        }
        if (live == null && app.oplusDevice && app.rooted) {
            item(key = "slow_charge") {
                SmallTitle(text = "系统慢充")
                SlowChargeCard(app)
            }
        }
        // 设备与 Root 状态卡片
        item(key = "root_or_device") {
            if (!app.rooted) {
                RootMissingCard(app = app)
            } else {
                DeviceInfoCard(app = app)
            }
        }

        item(key = "section_backup") {
            SmallTitle(text = if (app.imgPath.isBlank()) "选择镜像" else "1. 选择镜像")
            BackupCard(app = app)
        }
        if (app.imgPath.isBlank()) {
            item(key = "compatibility") {
                SectionCard {
                    CardTitle("镜像支持范围")
                    Spacer(Modifier.height(14.dp))
                    DeviceRow("红米 K90", "annibale · P11", "ATL / LWN")
                    DeviceRow("红米 K90 Ultra · 至尊版", "warsaw · P12X", "ATL / COSLIGHT")
                    DeviceRow("小米 13 Pro", "nuwa", "四档热限流")
                    DeviceRow("小米 MIX 4", "odin", "四档热限流")
                    DeviceRow("一加 Ace 6 至尊版", "25815", "11 个温区")
                    DeviceRow("真我 GT7 Pro", "24600 / 24671 / 24670", "9 个温区")
                    Caption("根据镜像内的主板、电芯和策略表自动识别。保留原版 MCA 入口，带厂商签名的载荷修改后需重新签名。")
                }
            }
        }

        val image = app.chargeImage
        val selected = app.profile
        if (image != null && selected != null) {
            item(key = "profile") {
                SmallTitle(text = "2. 机型与策略")
                if (selected.mca != null) McaOverview(app, image, selected.mca)
                else ProfileCard(app, image, selected)
            }
            if (selected.mca != null && app.imageInfo == null) {
                item(key = "mca_${image.sha}") {
                    SmallTitle(text = "3. 功率与电流上限")
                    McaEditor(app, selected.mca)
                }
            } else if (selected.mca == null) item(key = "edit_${image.sha}_${selected.id}") {
                SmallTitle(text = "3. 调校目标")
                ProfileEditor(app, selected)
            }
        }

        // 2. 当前镜像参数
        app.imageInfo?.let { info ->
            item(key = "section_image_info") {
                SmallTitle(text = if (selected?.mca == null) "2. 当前镜像参数" else "原版 MCA 参数")
                ImageInfoCard(
                    thermalDisabled = info.thermalDisabled,
                    maxVbatMv = info.maxVbatMv,
                    chargeFvMv = info.chargeFvMv,
                    nodeCount = info.nodeCount,
                    hasAvb = info.hasAvb,
                    paraRows = info.paraRows,
                )
            }
        }

        if (app.imageInfo?.hasQuickCharge == true) {
            item(key = "section_tuning") {
                SmallTitle(text = "3. 调校目标")
                TuningTargetCard(app = app)
            }
        } else if (app.imageInfo != null) {
            item { SectionCard { Text("没有识别到支持的充电节点，此镜像仅供查看。") } }
        }

        // Keep the export / recovery actions above long per-table change lists.
        if (app.patchedPath != null || (!app.imported && app.hasSlot && app.backup?.canRestore == true)) {
            item(key = "section_flash") {
                SmallTitle(text = if (app.patchedPath != null) "4. 处理结果" else "备份恢复")
                FlashCard(
                    app = app,
                    onRequestFlashConfirm = onRequestFlashConfirm,
                    onRequestRollbackConfirm = onRequestRollbackConfirm,
                )
            }
        }

        // 改动明细
        if (app.changes.isNotEmpty()) {
            item(key = "section_changes_header") {
                SmallTitle(text = "改动明细  ·  ${app.changes.size} 项")
            }
            itemsIndexed(app.changes, key = { i, _ -> "change_$i" }) { _, change ->
                SectionCard(insideMargin = PaddingValues(14.dp)) { ChangeRow(change = change) }
            }
        }
    }
}

@Composable
private fun DeviceRow(model: String, id: String, capability: String) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(model, color = Ocean.ink, fontWeight = FontWeight.Medium)
            Caption(id)
        }
        StatusBadgeChip(capability, Ocean.accent)
    }
    Spacer(Modifier.height(14.dp))
}

@Composable
private fun RootMissingCard(app: AppState) {
    SectionCard {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                CardTitle("离线编辑")
                Caption("支持导入、预览和导出镜像")
            }
            PillAction("授权 root", !app.busy) { app.requestRoot() }
        }
    }
}

@Composable
private fun DeviceInfoCard(app: AppState) {
    SectionCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "设备信息",
                style = MiuixTheme.textStyles.headline1,
                fontWeight = FontWeight.SemiBold,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                StatusBadgeChip(
                    text = "root 已授权",
                    accentColor = ChargeTuneColors.SuccessGreen,
                )
                StatusBadgeChip(
                    text = if (app.hasSlot) "dtbo_${app.activeSlot}" else "未确认槽位",
                    accentColor = ChargeTuneColors.OceanBlue,
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        Text(
            text = app.deviceInfo.ifBlank { "读取中…" },
            style = MiuixTheme.textStyles.body2,
            color = MiuixTheme.colorScheme.onSurface,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = (if (app.hasSlot) "当前槽位 dtbo_${app.activeSlot}" else "无法确认当前分区，仅支持离线编辑") + if (app.slots.isNotEmpty()) {
                "  ·  " + app.slots.joinToString(" / ") { "${it.name} (${formatBytes(it.size)})" }
            } else {
                ""
            },
            style = MiuixTheme.textStyles.footnote1,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        )
    }
}

@Composable
private fun BackupCard(app: AppState) {
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let(app::importImage)
    }
    SectionCard {
        Text(
            text = when {
                app.imported -> "当前为离线镜像，可导出修改结果。不会写入本机分区。"
                app.hasSlot -> "本机备份存放在 /data/adb/chargetune。导入的外部文件只能离线编辑。"
                else -> "选择 DTBO 分区的 .img 文件，自动识别机型和可修改的充电策略。"
            },
            style = MiuixTheme.textStyles.body2,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        )
        app.backup?.takeUnless { app.imported }?.let { b ->
            Spacer(Modifier.height(10.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(MiuixTheme.colorScheme.surface)
                    .padding(12.dp),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = "同版本首次备份  ${b.path}",
                        style = MiuixTheme.textStyles.footnote1,
                        fontFamily = FontFamily.Monospace,
                        color = MiuixTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = "大小：${b.size} 字节",
                        style = MiuixTheme.textStyles.footnote2,
                        color = ChargeTuneColors.SuccessGreen,
                    )
                }
            }
        }
        Spacer(Modifier.height(14.dp))
        PillAction(
            label = if (app.imported) "更换本地镜像" else "导入本地 DTBO",
            onClick = { picker.launch(arrayOf("*/*")) },
            enabled = !app.busy,
            primary = true,
            modifier = Modifier.fillMaxWidth(),
        )
        if (app.hasSlot) {
            Spacer(Modifier.height(8.dp))
            TextButton(
                text = "备份并读取本机 dtbo_${app.activeSlot}",
                onClick = app::backupAndLoad,
                enabled = !app.busy,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun ImageInfoCard(
    thermalDisabled: Boolean,
    maxVbatMv: Int?,
    chargeFvMv: Int?,
    nodeCount: Int,
    hasAvb: Boolean,
    paraRows: List<ParaRow>,
) {
    SectionCard {
        InfoLine(
            label = "充电温控",
            value = if (thermalDisabled) "已关闭" else "开启中",
            accent = if (thermalDisabled) ChargeTuneColors.OceanBlue else ChargeTuneColors.SuccessGreen,
        )
        HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))
        InfoLine(
            label = "最大电池电压",
            value = maxVbatMv?.let { "$it mV" } ?: "未读取",
        )
        HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))
        InfoLine(
            label = "满充截止电压",
            value = chargeFvMv?.let { "$it mV" } ?: "未读取",
        )
        HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))
        InfoLine(
            label = "设备树节点",
            value = "$nodeCount 个",
        )
        HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))
        InfoLine(
            label = "AVB 校验块",
            value = if (hasAvb) "存在" else "无",
            accent = if (hasAvb) ChargeTuneColors.SuccessGreen else ChargeTuneColors.WarningAmber,
        )

        if (paraRows.isNotEmpty()) {
            HorizontalDivider(modifier = Modifier.padding(vertical = 10.dp))
            Text(
                text = "温度段电流上限",
                style = MiuixTheme.textStyles.subtitle,
                color = MiuixTheme.colorScheme.onSurface,
                modifier = Modifier.padding(bottom = 8.dp),
            )
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                paraRows.forEach { row ->
                    ParaRowItem(row = row)
                }
            }
        }
    }
}

@Composable
internal fun InfoLine(
    label: String,
    value: String,
    accent: androidx.compose.ui.graphics.Color? = null,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = MiuixTheme.textStyles.body2,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        )
        if (accent != null) {
            StatusBadgeChip(text = value, accentColor = accent)
        } else {
            Text(
                text = value,
                style = MiuixTheme.textStyles.body2,
                fontWeight = FontWeight.Medium,
                color = MiuixTheme.colorScheme.onSurface,
            )
        }
    }
}

@Composable
private fun ParaRowItem(row: ParaRow) {
    val low = if (row.tLow <= -1000) "低于" else "${row.tLow}"
    val high = if (row.tHigh >= 1000) "以上" else "${row.tHigh}°C"
    val rangeText = when {
        row.tLow <= -1000 -> "低于 ${row.tHigh}°C"
        row.tHigh >= 1000 -> "${row.tLow}°C 以上"
        else -> "$low ~ $high"
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(MiuixTheme.colorScheme.surface)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = rangeText,
            style = MiuixTheme.textStyles.footnote1,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        )
        Text(
            text = "${row.currentMa} mA",
            style = MiuixTheme.textStyles.body2,
            fontWeight = FontWeight.SemiBold,
            fontFamily = FontFamily.Monospace,
            color = MiuixTheme.colorScheme.primary,
        )
    }
}

@Composable
private fun TuningTargetCard(app: AppState) {
    val segBackdrop = rememberAppBackdrop(app.enableGlass)

    SectionCard(insideMargin = PaddingValues(0.dp)) {
        SwitchPreference(
            checked = app.thermalOff,
            onCheckedChange = { app.thermalOff = it },
            title = "关闭系统充电温控",
            summary = "改功率或电压的前提条件",
        )
        HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))

        Column(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            NumericField(
                value = app.powerW,
                onValueChange = { app.powerW = it },
                label = "正常充电功率 (W)",
                hint = "1–70，写入时自动 +10W",
            )
            NumericField(
                value = app.hotPowerW,
                onValueChange = { app.hotPowerW = it },
                label = "高温功率 (W)",
                hint = "不得超过正常功率",
            )
            NumericField(
                value = app.derateC,
                onValueChange = { app.derateC = it },
                label = "降功率起始温度 (°C)",
                hint = "30–52",
            )
            NumericField(
                value = app.voltageMv,
                onValueChange = { app.voltageMv = it },
                label = "最大电池电压 (mV)",
                hint = "4200–4700",
            )
        }

        HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
        SwitchPreference(
            checked = app.thirdPps,
            onCheckedChange = { app.thirdPps = it },
            title = "第三方 PPS 增强",
            summary = "允许非原厂充电器走高压直充",
        )
        HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))

        Column(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = "防过压策略",
                style = MiuixTheme.textStyles.body1,
                fontWeight = FontWeight.Medium,
            )
            // 使用独立隔离的背景层供 GlassSegmentedTabRow 采样，避免循环录制
            if (segBackdrop != null) {
                Box(modifier = Modifier.fillMaxWidth()) {
                    Box(
                        modifier = Modifier
                            .matchParentSize()
                            .clip(RoundedCornerShape(50))
                            .layerBackdrop(segBackdrop)
                            .background(MiuixTheme.colorScheme.surfaceContainer),
                    )
                    GlassSegmentedTabRow(
                        tabs = OvpOptions,
                        selectedIndex = app.ovpMode,
                        onSelect = { app.ovpMode = it },
                        backdrop = segBackdrop,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            } else {
                TabRowWithContour(
                    tabs = OvpOptions,
                    selectedTabIndex = app.ovpMode,
                    onTabSelected = { app.ovpMode = it },
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            Spacer(Modifier.height(4.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                TextButton(
                    text = "预览改动",
                    onClick = { app.preview() },
                    enabled = !app.busy,
                    modifier = Modifier.weight(1f),
                )
                TextButton(
                    text = "生成镜像",
                    onClick = { app.generate() },
                    enabled = !app.busy,
                    colors = ButtonDefaults.textButtonColorsPrimary(),
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
internal fun NumericField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    hint: String,
) {
    val focusManager = LocalFocusManager.current
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(16.dp)
    val dark = LocalOceanDark.current
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        // The value shown, validated and submitted must always be the same string.
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            singleLine = true,
            textStyle = TextStyle(color = Ocean.ink, fontSize = 18.sp, fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.End),
            cursorBrush = SolidColor(Ocean.accent),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() }),
            modifier = Modifier.fillMaxWidth().onFocusChanged { focused = it.isFocused }
                .semantics { contentDescription = label },
            decorationBox = { editor ->
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 56.dp).clip(shape)
                        .background(if (dark) Ocean.ink.copy(.07f) else androidx.compose.ui.graphics.Color.White.copy(.6f))
                        .border(if (focused) 1.5.dp else 1.dp, if (focused) Ocean.accent else Ocean.line, shape)
                        .padding(horizontal = 15.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(label, color = if (focused) Ocean.accent else Ocean.ink, fontSize = 15.sp,
                        modifier = Modifier.weight(1.5f))
                    Box(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) {
                        if (value.isEmpty() && !focused) Caption("输入数值")
                        editor()
                    }
                }
            },
        )
        Caption(hint, Modifier.padding(start = 4.dp))
    }
}

@Composable
private fun ChangeRow(change: Change) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            text = "${change.node} · ${change.property}",
            style = MiuixTheme.textStyles.footnote1,
            fontFamily = FontFamily.Monospace,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        )
        val accent = MiuixTheme.colorScheme.primary
        Text(
            text = buildAnnotatedString {
                append(change.before)
                withStyle(SpanStyle(color = accent, fontWeight = FontWeight.SemiBold)) {
                    append("  →  ")
                    append(change.after)
                }
            },
            style = MiuixTheme.textStyles.body2,
            color = MiuixTheme.colorScheme.onSurface,
        )
    }
}

@Composable
private fun FlashCard(
    app: AppState,
    onRequestFlashConfirm: () -> Unit,
    onRequestRollbackConfirm: () -> Unit,
) {
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) {
        it?.let(app::exportImage)
    }
    SectionCard {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (app.patchedPath != null) {
                val payload = app.chargeImage?.payloadOnly == true
                val verified = app.patchedAvb == true
                Text(
                    text = when {
                        payload -> "已生成未签名载荷，不能直接刷入"
                        verified && app.canWriteSource -> "镜像已生成，AVB 摘要一致"
                        verified -> "镜像已生成，仅供离线导出"
                        else -> "未确认 AVB 摘要，仅供导出"
                    },
                    style = MiuixTheme.textStyles.subtitle,
                    color = if (verified) MiuixTheme.colorScheme.onSurface else MiuixTheme.colorScheme.primary,
                )
                Text(
                    text = "SHA-256 ${app.patchedSha.orEmpty()}",
                    style = MiuixTheme.textStyles.footnote1,
                    fontFamily = FontFamily.Monospace,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                )
                PillAction(if (payload) "导出待签名载荷" else "导出镜像",
                    !app.busy, Modifier.fillMaxWidth(), primary = true) { save.launch(app.exportName) }
                if (app.canWriteSource && verified) {
                    TextButton(
                        text = "写入 dtbo_${app.activeSlot}",
                        onClick = onRequestFlashConfirm,
                        enabled = !app.busy,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text(
                        text = "读回失败会尝试恢复刷入前的备份。通过摘要校验仍有无法启动的风险。",
                        style = MiuixTheme.textStyles.footnote1,
                        color = ChargeTuneColors.WarningAmber,
                    )
                }
            }
            if (!app.imported && app.hasSlot && app.backup?.canRestore == true) {
                TextButton(
                    text = "还原同版本首次备份",
                    onClick = onRequestRollbackConfirm,
                    enabled = !app.busy,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

private fun formatBytes(bytes: Long): String {
    if (bytes <= 0L) return "未知"
    val mb = bytes / (1024.0 * 1024.0)
    return if (mb >= 1.0) "%.1f MB".format(mb) else "$bytes B"
}
