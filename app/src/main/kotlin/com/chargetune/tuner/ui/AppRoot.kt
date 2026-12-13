package com.chargetune.tuner.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.chargetune.tuner.core.Thermal
import com.chargetune.tuner.state.AppState
import com.chargetune.tuner.ui.components.GlassConfirmDialog
import com.chargetune.tuner.ui.components.GlassStatusPill
import com.chargetune.tuner.ui.components.ThermalEditorSheet
import com.chargetune.tuner.ui.components.rememberAppBackdrop
import com.chargetune.tuner.ui.pages.ChargePage
import com.chargetune.tuner.ui.pages.SettingsPage
import com.chargetune.tuner.ui.pages.ThermalPage
import com.chargetune.tuner.ui.theme.isAppDarkTheme
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.FloatingNavigationBar
import top.yukonga.miuix.kmp.basic.FloatingNavigationBarItem
import top.yukonga.miuix.kmp.basic.FloatingToolbarDefaults
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.blur.BlendColorEntry
import top.yukonga.miuix.kmp.blur.BlurDefaults
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.blur.textureBlur
import top.yukonga.miuix.kmp.glass.GlassNavigationBar
import top.yukonga.miuix.kmp.glass.GlassNavigationItem
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.BatteryNew100Charging
import top.yukonga.miuix.kmp.icon.symbol.CoolingFan
import top.yukonga.miuix.kmp.icon.symbol.Settings
import top.yukonga.miuix.kmp.material.EdgeStroke
import top.yukonga.miuix.kmp.material.EdgeStrokes
import top.yukonga.miuix.kmp.material.edgeStroke
import top.yukonga.miuix.kmp.symbol.toImageVector
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.springAnimateToPage

/**
 * 二次确认弹窗类型定义。
 */
private sealed interface ConfirmAction {
    data object FlashDtbo : ConfirmAction
    data object RollbackDtbo : ConfirmAction
    data class ApplyDangerThermal(val mode: Thermal.Mode) : ConfirmAction
}

/**
 * ChargeTune 应用主界面容器。
 *
 * 采用双层 [LayerBackdrop] 架构：
 * - `navBackdrop` 录制 3 个主页面滚动内容，供悬浮底栏（[GlassNavigationBar] / [FloatingNavigationBar]）采样；
 * - `overlayBackdrop` 录制主界面（含底栏），供顶层 [GlassConfirmDialog]、[ThermalEditorSheet]、[GlassStatusPill]
 *   以及设置下拉弹层采样，严格隔离避免循环录制。
 */
@Composable
fun AppRoot(app: AppState) {
    val pagerState = rememberPagerState(pageCount = { 3 })
    val scope = rememberCoroutineScope()
    val isDark = isAppDarkTheme(app.colorMode)

    val navBackdrop = rememberAppBackdrop(app.enableGlass)
    val overlayBackdrop = rememberAppBackdrop(app.enableGlass)

    var pendingConfirm by remember { mutableStateOf<ConfirmAction?>(null) }

    // 切到「温控模块」页且已获得 root 授权时自动读取最新温控状态
    LaunchedEffect(pagerState.currentPage, app.rooted) {
        if (pagerState.currentPage == 1 && app.rooted) {
            app.loadThermal()
        }
    }

    val navItems = remember {
        listOf(
            GlassNavigationItem(
                icon = MiuixIcons.Symbol.BatteryNew100Charging.toImageVector(),
                label = "充电调校",
            ),
            GlassNavigationItem(
                icon = MiuixIcons.Symbol.CoolingFan.toImageVector(),
                label = "温控模块",
            ),
            GlassNavigationItem(
                icon = MiuixIcons.Symbol.Settings.toImageVector(),
                label = "外观与设置",
            ),
        )
    }

    // 根级 Scaffold 专责承载弹出层（GlassDialog / GlassBottomSheet / GlassDropdownPopup）
    Scaffold(
        containerColor = MiuixTheme.colorScheme.surface,
        contentWindowInsets = WindowInsets(0),
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            Scaffold(
                modifier = Modifier
                    .fillMaxSize()
                    .then(if (overlayBackdrop != null) Modifier.layerBackdrop(overlayBackdrop) else Modifier),
                containerColor = Color.Transparent,
                contentWindowInsets = WindowInsets.systemBars.union(WindowInsets.displayCutout),
                bottomBar = {
                    val onSelectPage: (Int) -> Unit = { target ->
                        scope.launch { pagerState.springAnimateToPage(target) }
                    }
                    if (app.floatingBarStyle == 0) {
                        GlassNavigationBar(
                            items = navItems,
                            selectedIndex = pagerState.currentPage,
                            onSelect = onSelectPage,
                            backdrop = navBackdrop,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 24.dp),
                        )
                    } else {
                        val barColor = if (navBackdrop != null) {
                            Color.Transparent
                        } else {
                            MiuixTheme.colorScheme.surfaceContainer
                        }
                        val barShape = RoundedCornerShape(FloatingToolbarDefaults.CornerRadius)
                        val stroke: EdgeStroke = remember(isDark) {
                            if (isDark) EdgeStrokes.MiddleDark else EdgeStrokes.MiddleLight
                        }
                        FloatingNavigationBar(
                            modifier = if (navBackdrop != null) {
                                Modifier
                                    .textureBlur(
                                        backdrop = navBackdrop,
                                        shape = barShape,
                                        blurRadius = 25f,
                                        colors = BlurDefaults.blurColors(
                                            blendColors = listOf(
                                                BlendColorEntry(
                                                    color = MiuixTheme.colorScheme.surfaceContainer.copy(alpha = 0.65f),
                                                ),
                                            ),
                                        ),
                                    )
                                    .edgeStroke(
                                        shape = barShape,
                                        stroke = stroke,
                                    )
                            } else {
                                Modifier
                            },
                            color = barColor,
                        ) {
                            navItems.forEachIndexed { index, item ->
                                FloatingNavigationBarItem(
                                    selected = pagerState.currentPage == index,
                                    onClick = { onSelectPage(index) },
                                    icon = item.icon,
                                    label = item.label.orEmpty(),
                                )
                            }
                        }
                    }
                },
            ) { innerPadding ->
                val bottomInsetPadding = innerPadding.calculateBottomPadding()
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .then(if (navBackdrop != null) Modifier.layerBackdrop(navBackdrop) else Modifier),
                ) {
                    HorizontalPager(
                        state = pagerState,
                        modifier = Modifier
                            .fillMaxSize()
                            .imePadding(),
                    ) { page ->
                        when (page) {
                            0 -> ChargePage(
                                app = app,
                                bottomInsetPadding = bottomInsetPadding,
                                onRequestFlashConfirm = { pendingConfirm = ConfirmAction.FlashDtbo },
                                onRequestRollbackConfirm = { pendingConfirm = ConfirmAction.RollbackDtbo },
                            )
                            1 -> ThermalPage(
                                app = app,
                                bottomInsetPadding = bottomInsetPadding,
                                onRequestDangerModeConfirm = { mode ->
                                    pendingConfirm = ConfirmAction.ApplyDangerThermal(mode)
                                },
                            )
                            else -> SettingsPage(
                                app = app,
                                bottomInsetPadding = bottomInsetPadding,
                                overlayBackdrop = overlayBackdrop,
                            )
                        }
                    }
                }
            }

            // 悬浮液态玻璃状态与 Toast 胶囊，始终悬停于悬浮底栏上方安全位置
            GlassStatusPill(
                busy = app.busy,
                busyText = app.busyText,
                toast = app.toast,
                toastError = app.toastError,
                isDark = isDark,
                backdrop = overlayBackdrop,
                onDismissToast = { app.clearToast() },
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(bottom = 86.dp),
            )

            // 温控配置解密编辑器（GlassBottomSheet）
            ThermalEditorSheet(
                fileName = app.editingConf,
                initialText = app.editingText,
                busy = app.busy,
                backdrop = overlayBackdrop,
                onDismiss = { app.closeEditor() },
                onSave = { updatedText -> app.saveConf(updatedText) },
            )

            // 高危操作液态玻璃确认弹窗（GlassDialog）
            when (val action = pendingConfirm) {
                ConfirmAction.FlashDtbo -> {
                    val avbTip = if (app.patchedAvb == true) {
                        "AVB 摘要校验已通过。"
                    } else {
                        "警告：AVB 摘要未通过校验，刷入可能触发校验失败或无法启动！"
                    }
                    GlassConfirmDialog(
                        show = true,
                        title = "确认刷入 dtbo_${app.activeSlot}？",
                        summary = "$avbTip\n镜像摘要：${app.patchedSha?.take(16).orEmpty()}…\n写入后会自动读回校验；不一致会尝试回滚，刷入需重启生效。",
                        confirmText = "确认写入",
                        destructive = app.patchedAvb != true,
                        backdrop = overlayBackdrop,
                        onDismiss = { pendingConfirm = null },
                        onConfirm = { app.flash() },
                    )
                }

                ConfirmAction.RollbackDtbo -> {
                    GlassConfirmDialog(
                        show = true,
                        title = "确认还原原厂分区？",
                        summary = "将从 /data/adb/chargetune 中的原厂基准备份恢复 dtbo_${app.activeSlot}，还原后建议重启设备生效。",
                        confirmText = "确认还原",
                        destructive = true,
                        backdrop = overlayBackdrop,
                        onDismiss = { pendingConfirm = null },
                        onConfirm = { app.rollback() },
                    )
                }

                is ConfirmAction.ApplyDangerThermal -> {
                    GlassConfirmDialog(
                        show = true,
                        title = "应用「${action.mode.label}」？",
                        summary = "该模式会删除大部分系统温控限频策略，仅保留传感器内容，高负载下机身发热显著上升，请谨慎确认。",
                        confirmText = "继续应用",
                        destructive = true,
                        backdrop = overlayBackdrop,
                        onDismiss = { pendingConfirm = null },
                        onConfirm = { app.applyThermal(action.mode.id) },
                    )
                }

                null -> Unit
            }
        }
    }
}
