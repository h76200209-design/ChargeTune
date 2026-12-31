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
import com.chargetune.tuner.core.HeatMode
import com.chargetune.tuner.state.AppState
import com.chargetune.tuner.ui.components.GlassConfirmDialog
import com.chargetune.tuner.ui.components.GlassStatusPill
import com.chargetune.tuner.ui.components.LiquidScene
import com.chargetune.tuner.ui.components.ThermalEditorSheet
import com.chargetune.tuner.ui.components.rememberAppBackdrop
import com.chargetune.tuner.ui.pages.ChargePage
import com.chargetune.tuner.ui.pages.HomePage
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
import top.yukonga.miuix.kmp.icon.symbol.DigitalStatistics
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
    data class ApplyEclipseMode(val mode: Thermal.Mode) : ConfirmAction
}

/**
 * ChargeTune 应用主界面容器。
 *
 * 采用双层 [LayerBackdrop] 架构：
 * - `navBackdrop` 录制主页面滚动内容，供悬浮底栏（[GlassNavigationBar] / [FloatingNavigationBar]）采样；
 * - `overlayBackdrop` 录制主界面（含底栏），供顶层 [GlassConfirmDialog]、[ThermalEditorSheet]、[GlassStatusPill]
 *   以及设置下拉弹层采样，严格隔离避免循环录制。
 */
@Composable
fun AppRoot(app: AppState, powerRequest: Int = 0) {
    val pagerState = rememberPagerState(initialPage = 0, pageCount = { 4 })
    val chargeScroll = androidx.compose.foundation.lazy.rememberLazyListState()
    val powerScroll = androidx.compose.foundation.lazy.rememberLazyListState()
    var batteryTools by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(powerRequest) {
        if (powerRequest > 0) {
            batteryTools = false
            // A shortcut should still reveal the control when the chart was moved above it.
            powerScroll.requestScrollToItem(if (app.homeOrder.lastOrNull() == "live") 2 + app.homeOrder.lastIndex else 0)
            pagerState.scrollToPage(0)
        }
    }
    val scope = rememberCoroutineScope()
    val isDark = isAppDarkTheme(app.colorMode)

    // Present a complete, interactive first frame before compiling optional GPU effects.
    var ready by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        androidx.compose.runtime.withFrameNanos { }
        androidx.compose.runtime.withFrameNanos { }
        ready = true
    }
    val glass = ready && app.enableGlass
    val navBackdrop = rememberAppBackdrop(glass)
    val overlayBackdrop = rememberAppBackdrop(glass)

    var pendingConfirm by remember { mutableStateOf<ConfirmAction?>(null) }

    // Environment initialization and foreground polling already synchronize
    // the Xiaomi files. Passing this page during a swipe must not lock controls.
    val navItems = remember {
        listOf(
            GlassNavigationItem(
                icon = MiuixIcons.Symbol.DigitalStatistics.toImageVector(),
                label = "功率",
            ),
            GlassNavigationItem(
                icon = MiuixIcons.Symbol.BatteryNew100Charging.toImageVector(),
                label = "镜像",
            ),
            GlassNavigationItem(
                icon = MiuixIcons.Symbol.CoolingFan.toImageVector(),
                label = "温控",
            ),
            GlassNavigationItem(
                icon = MiuixIcons.Symbol.Settings.toImageVector(),
                label = "设置",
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
                        if (target == 0) {
                            batteryTools = false
                            powerScroll.requestScrollToItem(0)
                        }
                        scope.launch { if (app.reduceMotion) pagerState.scrollToPage(target) else pagerState.springAnimateToPage(target) }
                    }
                    if (app.floatingBarStyle == 0) {
                        GlassNavigationBar(
                            items = navItems,
                            selectedIndex = pagerState.currentPage,
                            onSelect = onSelectPage,
                            backdrop = navBackdrop,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp),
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
                    LiquidScene(app, ready, { pagerState.currentPage + pagerState.currentPageOffsetFraction }) {
                        HorizontalPager(
                            state = pagerState,
                            modifier = Modifier
                                .fillMaxSize()
                                .imePadding(),
                        ) { page ->
                            when (page) {
                                0 -> HomePage(app, bottomInsetPadding, overlayBackdrop, powerScroll, batteryTools, powerRequest) {
                                    batteryTools = it
                                    powerScroll.requestScrollToItem(0)
                                }
                                1 -> ChargePage(
                                    app = app,
                                    scroll = chargeScroll,
                                    bottomInsetPadding = bottomInsetPadding,
                                    onRequestFlashConfirm = { pendingConfirm = ConfirmAction.FlashDtbo },
                                    onRequestRollbackConfirm = { pendingConfirm = ConfirmAction.RollbackDtbo },
                                )
                                2 -> ThermalPage(
                                    app = app,
                                    bottomInsetPadding = bottomInsetPadding,
                                    onRequestModeConfirm = { mode ->
                                        pendingConfirm = ConfirmAction.ApplyEclipseMode(mode)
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
                        "已核对本地 AVB 摘要，无法保证引导程序接受修改。写入错误可能导致无法启动。"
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
                        title = "确认还原首次备份？",
                        summary = "将先备份当前分区，再还原本机同版本 dtbo_${app.activeSlot} 的首次备份。刷写中请勿断电或重启。",
                        confirmText = "确认还原",
                        destructive = true,
                        backdrop = overlayBackdrop,
                        onDismiss = { pendingConfirm = null },
                        onConfirm = { app.rollback() },
                    )
                }

                is ConfirmAction.ApplyEclipseMode -> {
                    GlassConfirmDialog(
                        show = true,
                        title = if (action.mode.id == "official") "恢复官方温控？" else "应用「${action.mode.label}」？",
                        summary = buildList {
                            val restoring = action.mode.id == "official"
                            val custom = app.live?.thermal?.let { it != HeatMode.OFF } == true
                            if (restoring) {
                                add("将撤销临时挂载，恢复系统温控。")
                                if (custom) add("自定义档会按当前温度重新生效。")
                            } else {
                                add("将按本机模板生成配置并重载小米温控服务。${action.mode.desc}。")
                                if (action.mode.warn) add("会移除大部分限频策略，有过热风险，仅本次开机有效。")
                                else add("系统版本不变时，重启后自动恢复此档。")
                                if (custom) add("自定义档暂停，恢复官方后自动继续。手动功率目标保留。")
                            }
                            if (app.live?.xiaomiSlot != null) add("切换后当前方案中的手动编辑不会保留。")
                        }.joinToString("\n"),
                        confirmText = if (action.mode.id == "official") "恢复官方" else "继续应用",
                        destructive = action.mode.warn,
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
