package com.chargetune.tuner.ui.pages

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.chargetune.tuner.core.Change
import com.chargetune.tuner.core.ParaRow
import com.chargetune.tuner.state.AppState
import com.chargetune.tuner.ui.components.SectionCard
import com.chargetune.tuner.ui.components.StatusBadgeChip
import com.chargetune.tuner.ui.components.rememberAppBackdrop
import com.chargetune.tuner.ui.theme.ChargeTuneColors
import kotlinx.coroutines.flow.distinctUntilChanged
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.HorizontalDivider
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.TabRowWithContour
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.glass.GlassIconButton
import top.yukonga.miuix.kmp.glass.GlassSegmentedTabRow
import top.yukonga.miuix.kmp.glass.GlassTopAppBar
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Refresh
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.symbol.toImageVector
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.overScrollVertical
import top.yukonga.miuix.kmp.utils.scrollEndHaptic

private val OvpOptions = listOf("保留", "开启", "去除")

/**
 * 充电调校页面：负责 Root 检测、DTBO 备份/解析、调校参数编辑、改动预览、镜像生成与刷入回滚。
 */
@Composable
fun ChargePage(
    app: AppState,
    bottomInsetPadding: Dp,
    onRequestFlashConfirm: () -> Unit,
    onRequestRollbackConfirm: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val pageBackdrop = rememberAppBackdrop(app.enableGlass)
    val scrollBehavior = MiuixScrollBehavior()
    val listState = rememberLazyListState()
    val isScrolled by remember(listState) {
        derivedStateOf { listState.canScrollBackward }
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        topBar = {
            GlassTopAppBar(
                title = "充电调校",
                largeTitle = "充电调校",
                subtitle = if (app.rooted) {
                    app.deviceInfo.ifBlank { "读取中…" }
                } else {
                    "DTBO 分区与充电策略调校"
                },
                isContentScrolled = isScrolled,
                progressiveBlur = app.enableGlass,
                backdrop = pageBackdrop,
                scrollBehavior = scrollBehavior,
                actions = {
                    GlassIconButton(
                        onClick = { app.init() },
                        modifier = Modifier.padding(end = 6.dp),
                    ) {
                        Icon(
                            imageVector = MiuixIcons.Symbol.Refresh.toImageVector(),
                            contentDescription = "刷新环境",
                            tint = MiuixTheme.colorScheme.onSurface,
                        )
                    }
                },
            )
        },
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .then(if (pageBackdrop != null) Modifier.layerBackdrop(pageBackdrop) else Modifier),
        ) {
            LazyColumn(
                state = listState,
                overscrollEffect = null,
                modifier = Modifier
                    .fillMaxSize()
                    .scrollEndHaptic()
                    .overScrollVertical(onOffsetChanged = { scrollBehavior.state.overscrollOffset = it })
                    .nestedScroll(scrollBehavior.nestedScrollConnection),
                contentPadding = PaddingValues(
                    top = innerPadding.calculateTopPadding() + 6.dp,
                    bottom = maxOf(innerPadding.calculateBottomPadding(), bottomInsetPadding) + 20.dp,
                ),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                // 设备与 Root 状态卡片
                item(key = "root_or_device") {
                    if (!app.rooted) {
                        RootMissingCard(app = app)
                    } else {
                        DeviceInfoCard(app = app)
                    }
                }

                // 1. 备份原厂分区
                item(key = "section_backup") {
                    SmallTitle(text = "1. 备份原厂分区")
                    BackupCard(app = app)
                }

                // 2. 当前镜像参数
                app.imageInfo?.let { info ->
                    item(key = "section_image_info") {
                        SmallTitle(text = "2. 当前镜像参数")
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

                // 3. 调校目标
                item(key = "section_tuning") {
                    SmallTitle(text = "3. 调校目标")
                    TuningTargetCard(app = app)
                }

                // 改动明细
                if (app.changes.isNotEmpty()) {
                    item(key = "section_changes_header") {
                        SmallTitle(text = "改动明细")
                    }
                    item(key = "section_changes_card") {
                        SectionCard(insideMargin = PaddingValues(16.dp)) {
                            app.changes.forEachIndexed { idx, change ->
                                ChangeRow(change = change)
                                if (idx < app.changes.lastIndex) {
                                    HorizontalDivider(modifier = Modifier.padding(vertical = 10.dp))
                                }
                            }
                        }
                    }
                }

                // 4. 刷入
                item(key = "section_flash") {
                    SmallTitle(text = "4. 刷入")
                    FlashCard(
                        app = app,
                        onRequestFlashConfirm = onRequestFlashConfirm,
                        onRequestRollbackConfirm = onRequestRollbackConfirm,
                    )
                }
            }
        }
    }
}

@Composable
private fun RootMissingCard(app: AppState) {
    SectionCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "未获取 root 权限",
                style = MiuixTheme.textStyles.headline1,
                fontWeight = FontWeight.SemiBold,
                color = ChargeTuneColors.DangerRed,
            )
            StatusBadgeChip(
                text = "需要授权",
                accentColor = ChargeTuneColors.DangerRed,
            )
        }
        Spacer(Modifier.height(8.dp))
        Text(
            text = "本工具需要读写 dtbo 分区。点下方按钮会让 root 管理器弹出授权面板。",
            style = MiuixTheme.textStyles.body2,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        )
        app.rootError?.takeIf { it.isNotBlank() }?.let { err ->
            Spacer(Modifier.height(8.dp))
            Text(
                text = err,
                style = MiuixTheme.textStyles.footnote1,
                color = ChargeTuneColors.DangerRed,
            )
        }
        Spacer(Modifier.height(14.dp))
        TextButton(
            text = "请求 root 授权",
            onClick = { app.requestRoot() },
            enabled = !app.busy,
            colors = ButtonDefaults.textButtonColorsPrimary(),
            modifier = Modifier.fillMaxWidth(),
        )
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
                    text = "dtbo_${app.activeSlot}",
                    accentColor = ChargeTuneColors.BrandOrange,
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
            text = "当前槽位 dtbo_${app.activeSlot}" + if (app.slots.isNotEmpty()) {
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
    SectionCard {
        Text(
            text = "刷入前必须先备份。备份保存在 /data/adb/chargetune，回滚只依赖它。",
            style = MiuixTheme.textStyles.body2,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        )
        app.backup?.let { b ->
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
                        text = "已备份：${b.path}",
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
        TextButton(
            text = if (app.backup == null) "备份并读取当前分区" else "重新备份",
            onClick = { app.backupAndLoad() },
            enabled = !app.busy && app.rooted,
            colors = ButtonDefaults.textButtonColorsPrimary(),
            modifier = Modifier.fillMaxWidth(),
        )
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
            accent = if (thermalDisabled) ChargeTuneColors.BrandOrange else ChargeTuneColors.SuccessGreen,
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
private fun InfoLine(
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
private fun NumericField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    hint: String,
) {
    val focusManager = LocalFocusManager.current
    val state = rememberTextFieldState(initialText = value)

    LaunchedEffect(value) {
        if (state.text.toString() != value) {
            state.setTextAndPlaceCursorAtEnd(value)
        }
    }
    LaunchedEffect(state) {
        snapshotFlow { state.text.toString() }
            .distinctUntilChanged()
            .collect { current ->
                if (current != value) onValueChange(current)
            }
    }

    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        TextField(
            state = state,
            label = label,
            lineLimits = TextFieldLineLimits.SingleLine,
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Number,
                imeAction = ImeAction.Done,
            ),
            onKeyboardAction = { focusManager.clearFocus() },
            modifier = Modifier.fillMaxWidth(),
        )
        Text(
            text = hint,
            style = MiuixTheme.textStyles.footnote2,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            modifier = Modifier.padding(start = 4.dp),
        )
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
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = change.before,
                style = MiuixTheme.textStyles.body2,
                color = MiuixTheme.colorScheme.onSurface,
            )
            Text(
                text = "→",
                style = MiuixTheme.textStyles.body2,
                color = MiuixTheme.colorScheme.primary,
            )
            Text(
                text = change.after,
                style = MiuixTheme.textStyles.body2,
                fontWeight = FontWeight.SemiBold,
                color = ChargeTuneColors.BrandOrange,
            )
        }
    }
}

@Composable
private fun FlashCard(
    app: AppState,
    onRequestFlashConfirm: () -> Unit,
    onRequestRollbackConfirm: () -> Unit,
) {
    SectionCard {
        if (app.patchedPath != null) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "镜像已生成",
                    style = MiuixTheme.textStyles.subtitle,
                    fontWeight = FontWeight.SemiBold,
                )
                val avbOk = app.patchedAvb == true
                StatusBadgeChip(
                    text = if (avbOk) "AVB 摘要校验通过" else "AVB 摘要未通过，不建议刷入",
                    accentColor = if (avbOk) ChargeTuneColors.SuccessGreen else ChargeTuneColors.DangerRed,
                )
            }
            app.patchedSha?.takeIf { it.isNotBlank() }?.let { sha ->
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "SHA-256 ${sha.take(20)}…",
                    style = MiuixTheme.textStyles.footnote1,
                    fontFamily = FontFamily.Monospace,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                )
            }
            Spacer(Modifier.height(14.dp))
        }

        val readyToFlash = !app.busy && app.patchedPath != null
        TextButton(
            text = if (app.patchedPath != null) {
                "写入 dtbo_${app.activeSlot}"
            } else {
                "生成镜像后才能刷入"
            },
            onClick = onRequestFlashConfirm,
            enabled = readyToFlash,
            colors = ButtonDefaults.textButtonColorsPrimary(),
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(10.dp))
        TextButton(
            text = "还原原厂分区",
            onClick = onRequestRollbackConfirm,
            enabled = !app.busy && app.rooted,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(10.dp))
        Text(
            text = "写入后会自动读回校验；不一致会尝试回滚。刷入需重启生效。",
            style = MiuixTheme.textStyles.footnote1,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        )
    }
}

private fun formatBytes(bytes: Long): String {
    if (bytes <= 0L) return "未知"
    val mb = bytes / (1024.0 * 1024.0)
    return if (mb >= 1.0) "%.1f MB".format(mb) else "$bytes B"
}
