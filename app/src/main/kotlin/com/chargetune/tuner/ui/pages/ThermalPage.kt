package com.chargetune.tuner.ui.pages

import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.chargetune.tuner.core.Thermal
import com.chargetune.tuner.state.AppState
import com.chargetune.tuner.ui.components.SectionCard
import com.chargetune.tuner.ui.components.StatusBadgeChip
import com.chargetune.tuner.ui.components.rememberAppBackdrop
import com.chargetune.tuner.ui.theme.ChargeTuneColors
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.HorizontalDivider
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.glass.GlassIconButton
import top.yukonga.miuix.kmp.glass.GlassTopAppBar
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Lock
import top.yukonga.miuix.kmp.icon.symbol.Refresh
import top.yukonga.miuix.kmp.icon.symbol.Unlock
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.symbol.toImageVector
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.overScrollVertical
import top.yukonga.miuix.kmp.utils.scrollEndHaptic

/**
 * 温控模块管理页面：查看当前温控模式、上锁防覆盖、切换模式以及解密编辑 `.conf` 文件。
 */
@Composable
fun ThermalPage(
    app: AppState,
    bottomInsetPadding: Dp,
    onRequestDangerModeConfirm: (Thermal.Mode) -> Unit,
    modifier: Modifier = Modifier,
) {
    val pageBackdrop = rememberAppBackdrop(app.enableGlass)
    val scrollBehavior = MiuixScrollBehavior()
    val listState = rememberLazyListState()
    val isScrolled by remember(listState) {
        derivedStateOf { listState.canScrollBackward }
    }

    val currentModeLabel = remember(app.thermalMode) {
        Thermal.modeOf(app.thermalMode)?.label ?: when {
            app.thermalMode.isBlank() || app.thermalMode == "none" -> "无法识别"
            else -> app.thermalMode
        }
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        topBar = {
            GlassTopAppBar(
                title = "温控模块",
                largeTitle = "温控模块",
                subtitle = "$currentModeLabel · ${if (app.thermalLocked) "已上锁" else "未上锁"}",
                isContentScrolled = isScrolled,
                progressiveBlur = app.enableGlass,
                backdrop = pageBackdrop,
                scrollBehavior = scrollBehavior,
                actions = {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.padding(end = 6.dp),
                    ) {
                        GlassIconButton(onClick = { app.toggleLock() }) {
                            Icon(
                                imageVector = if (app.thermalLocked) {
                                    MiuixIcons.Symbol.Lock.toImageVector()
                                } else {
                                    MiuixIcons.Symbol.Unlock.toImageVector()
                                },
                                contentDescription = if (app.thermalLocked) "解锁" else "上锁",
                                tint = if (app.thermalLocked) {
                                    ChargeTuneColors.BrandOrange
                                } else {
                                    MiuixTheme.colorScheme.onSurface
                                },
                            )
                        }
                        GlassIconButton(onClick = { app.loadThermal() }) {
                            Icon(
                                imageVector = MiuixIcons.Symbol.Refresh.toImageVector(),
                                contentDescription = "刷新状态",
                                tint = MiuixTheme.colorScheme.onSurface,
                            )
                        }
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
                // 当前模式与模块状态卡
                item(key = "thermal_overview") {
                    ThermalOverviewCard(
                        app = app,
                        currentModeLabel = currentModeLabel,
                    )
                }

                // 切换模式
                item(key = "modes_title") {
                    SmallTitle(text = "切换模式")
                }

                item(key = "modes_list") {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Thermal.MODES.forEach { mode ->
                            ThermalModeCard(
                                mode = mode,
                                isCurrent = app.thermalMode == mode.id,
                                busy = app.busy,
                                onApply = {
                                    if (mode.warn) {
                                        onRequestDangerModeConfirm(mode)
                                    } else {
                                        app.applyThermal(mode.id)
                                    }
                                },
                            )
                        }
                    }
                }

                // 配置文件列表
                item(key = "conf_title") {
                    SmallTitle(text = "配置文件（${app.confFiles.size} 个）")
                }

                item(key = "conf_list") {
                    if (app.confFiles.isEmpty()) {
                        SectionCard {
                            Text(
                                text = "没有可编辑的配置。切到某个定制模式后才会生成。",
                                style = MiuixTheme.textStyles.body2,
                                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                            )
                        }
                    } else {
                        SectionCard(insideMargin = PaddingValues(0.dp)) {
                            app.confFiles.forEachIndexed { idx, file ->
                                ArrowPreference(
                                    title = file.name,
                                    summary = "${file.size} 字节 · 加密",
                                    enabled = !app.busy,
                                    onClick = { app.openConf(file.name) },
                                )
                                if (idx < app.confFiles.lastIndex) {
                                    HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ThermalOverviewCard(
    app: AppState,
    currentModeLabel: String,
) {
    SectionCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = "当前模式",
                    style = MiuixTheme.textStyles.footnote1,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                )
                Text(
                    text = currentModeLabel,
                    style = MiuixTheme.textStyles.title3,
                    fontWeight = FontWeight.Bold,
                    color = MiuixTheme.colorScheme.onSurface,
                )
            }
            StatusBadgeChip(
                text = if (app.thermalLocked) "已上锁" else "未上锁",
                accentColor = if (app.thermalLocked) {
                    ChargeTuneColors.BrandOrange
                } else {
                    MiuixTheme.colorScheme.onSurfaceVariantSummary
                },
            )
        }

        Spacer(Modifier.height(10.dp))
        Text(
            text = app.modulePath?.let { "模块位置：$it" } ?: "未找到已安装的温控模块",
            style = MiuixTheme.textStyles.footnote1,
            fontFamily = FontFamily.Monospace,
            color = if (app.modulePath != null) {
                MiuixTheme.colorScheme.onSurfaceVariantSummary
            } else {
                ChargeTuneColors.DangerRed
            },
        )

        app.thermalError?.takeIf { it.isNotBlank() }?.let { err ->
            Spacer(Modifier.height(6.dp))
            Text(
                text = err,
                style = MiuixTheme.textStyles.footnote1,
                color = ChargeTuneColors.DangerRed,
            )
        }

        Spacer(Modifier.height(14.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            TextButton(
                text = "刷新状态",
                onClick = { app.loadThermal() },
                enabled = !app.busy,
                modifier = Modifier.weight(1f),
            )
            TextButton(
                text = if (app.thermalLocked) "解锁" else "上锁",
                onClick = { app.toggleLock() },
                enabled = !app.busy && app.modulePath != null,
                colors = if (app.thermalLocked) {
                    ButtonDefaults.textButtonColors()
                } else {
                    ButtonDefaults.textButtonColorsPrimary()
                },
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun ThermalModeCard(
    mode: Thermal.Mode,
    isCurrent: Boolean,
    busy: Boolean,
    onApply: () -> Unit,
) {
    val cardModifier = if (isCurrent) {
        Modifier.border(
            width = 1.5.dp,
            color = ChargeTuneColors.BrandOrange,
            shape = RoundedCornerShape(16.dp),
        )
    } else {
        Modifier
    }

    SectionCard(modifier = cardModifier) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = mode.label,
                style = MiuixTheme.textStyles.headline1,
                fontWeight = FontWeight.SemiBold,
                color = if (mode.warn) ChargeTuneColors.DangerRed else MiuixTheme.colorScheme.onSurface,
            )
            if (isCurrent) {
                StatusBadgeChip(
                    text = "当前",
                    accentColor = ChargeTuneColors.BrandOrange,
                    filled = true,
                )
            }
        }

        Spacer(Modifier.height(4.dp))
        Text(
            text = mode.desc,
            style = MiuixTheme.textStyles.body2,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        )

        if (mode.warn) {
            Spacer(Modifier.height(8.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(ChargeTuneColors.DangerRed.copy(alpha = 0.1f))
                    .padding(horizontal = 10.dp, vertical = 6.dp),
            ) {
                Text(
                    text = "会删除大部分限频策略，仅保留传感器内容",
                    style = MiuixTheme.textStyles.footnote1,
                    color = ChargeTuneColors.DangerRed,
                )
            }
        }

        if (!isCurrent) {
            Spacer(Modifier.height(12.dp))
            TextButton(
                text = "应用「${mode.label}」",
                onClick = onApply,
                enabled = !busy,
                colors = if (mode.warn) {
                    ButtonDefaults.textButtonColors(
                        color = ChargeTuneColors.DangerRed.copy(alpha = 0.15f),
                        textColor = ChargeTuneColors.DangerRed,
                    )
                } else {
                    ButtonDefaults.textButtonColorsPrimary()
                },
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}
