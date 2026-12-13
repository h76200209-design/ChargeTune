package com.chargetune.tuner.ui.pages

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.chargetune.tuner.state.AppState
import com.chargetune.tuner.ui.components.SectionCard
import com.chargetune.tuner.ui.components.StatusBadgeChip
import com.chargetune.tuner.ui.components.rememberAppBackdrop
import com.chargetune.tuner.ui.theme.ChargeTuneColors
import top.yukonga.miuix.kmp.basic.HorizontalDivider
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.blur.Backdrop
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.glass.GlassDropdownPreference
import top.yukonga.miuix.kmp.glass.GlassTopAppBar
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.overScrollVertical
import top.yukonga.miuix.kmp.utils.scrollEndHaptic

private val FloatingBarStyleOptions = listOf(
    "液态玻璃",
    "磨砂胶囊",
)

private val ColorModeOptions = listOf(
    "系统默认",
    "经典浅色",
    "经典深色",
    "品牌橙莫奈 · 跟随系统",
    "品牌橙莫奈 · 浅色",
    "品牌橙莫奈 · 深色",
)

/**
 * 外观、液态玻璃配置及设备运行诊断页面。
 */
@Composable
fun SettingsPage(
    app: AppState,
    bottomInsetPadding: Dp,
    overlayBackdrop: Backdrop?,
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
                title = "外观与设置",
                largeTitle = "外观与设置",
                isContentScrolled = isScrolled,
                progressiveBlur = app.enableGlass,
                backdrop = pageBackdrop,
                scrollBehavior = scrollBehavior,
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
                item(key = "appearance_settings") {
                    SmallTitle(text = "外观")
                    SectionCard(insideMargin = PaddingValues(0.dp)) {
                        SwitchPreference(
                            checked = app.enableGlass,
                            onCheckedChange = { app.updateEnableGlass(it) },
                            title = "液态玻璃",
                        )
                        HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
                        GlassDropdownPreference(
                            items = FloatingBarStyleOptions,
                            selectedIndex = app.floatingBarStyle.coerceIn(0, FloatingBarStyleOptions.lastIndex),
                            onSelectedIndexChange = { app.updateFloatingBarStyle(it) },
                            title = "悬浮底栏",
                            backdrop = overlayBackdrop,
                        )
                        HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
                        SwitchPreference(
                            checked = app.enableSquircle,
                            onCheckedChange = { app.updateEnableSquircle(it) },
                            title = "超椭圆圆角",
                        )
                        HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
                        GlassDropdownPreference(
                            items = ColorModeOptions,
                            selectedIndex = app.colorMode.coerceIn(0, ColorModeOptions.lastIndex),
                            onSelectedIndexChange = { app.updateColorMode(it) },
                            title = "色彩方案",
                            backdrop = overlayBackdrop,
                        )
                    }
                }

                item(key = "env_diagnostics") {
                    SmallTitle(text = "运行环境与诊断")
                    SectionCard {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "Root 授权状态",
                                style = MiuixTheme.textStyles.body2,
                                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                            )
                            StatusBadgeChip(
                                text = if (app.rooted) "已授权" else "未授权",
                                accentColor = if (app.rooted) ChargeTuneColors.SuccessGreen else ChargeTuneColors.DangerRed,
                            )
                        }
                        HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))
                        DiagLine("激活槽位", "dtbo_${app.activeSlot}")
                        HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))
                        DiagLine(
                            "备份路径",
                            app.backup?.path ?: "未建立",
                        )
                        HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))
                        DiagLine(
                            "温控模块",
                            app.modulePath ?: "未发现",
                        )

                        if (app.thermalDebug.isNotBlank()) {
                            Spacer(Modifier.height(10.dp))
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(MiuixTheme.colorScheme.surface)
                                    .padding(10.dp),
                            ) {
                                Text(
                                    text = "模块扫描日志：\n${app.thermalDebug}",
                                    style = MiuixTheme.textStyles.footnote2,
                                    fontFamily = FontFamily.Monospace,
                                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                                )
                            }
                        }

                        Spacer(Modifier.height(12.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            TextButton(
                                text = "检测环境",
                                onClick = { app.init() },
                                enabled = !app.busy,
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(
                                text = "刷新温控",
                                onClick = { app.loadThermal() },
                                enabled = !app.busy,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }

                item(key = "about_section") {
                    SmallTitle(text = "关于")
                    SectionCard {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "ChargeTune",
                                style = MiuixTheme.textStyles.body1,
                                color = MiuixTheme.colorScheme.onSurface,
                            )
                            Text(
                                text = "v1.1.0",
                                style = MiuixTheme.textStyles.body2,
                                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DiagLine(label: String, value: String) {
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
        Text(
            text = value,
            style = MiuixTheme.textStyles.footnote1,
            fontFamily = FontFamily.Monospace,
            color = MiuixTheme.colorScheme.onSurface,
        )
    }
}
