package com.chargetune.tuner.ui.pages

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.chargetune.tuner.state.AppState
import com.chargetune.tuner.ui.components.*
import com.chargetune.tuner.ui.theme.ChargeTuneColors
import top.yukonga.miuix.kmp.basic.HorizontalDivider
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.blur.Backdrop
import top.yukonga.miuix.kmp.glass.GlassDropdownPreference
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme

private val FloatingBarStyleOptions = listOf(
    "液态玻璃",
    "磨砂胶囊",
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
    val context = androidx.compose.ui.platform.LocalContext.current
    var details by rememberSaveable { mutableStateOf(false) }
    LiquidPage("外观与设置", bottomInsetPadding, modifier) {
        item(key = "palette") { PaletteCard(app) }
        item(key = "power_tile") {
            SectionCard {
                CardTitle("快捷调功率")
                Spacer(Modifier.height(5.dp))
                Caption("长按桌面图标也能直达功率页。")
                Spacer(Modifier.height(12.dp))
                PillAction("添加到控制中心", true, Modifier.fillMaxWidth()) {
                    com.chargetune.tuner.PowerTileService.request(context) { app.showToast(it) }
                }
            }
        }
        item(key = "appearance_settings") {
            SmallTitle(text = "外观")
            SectionCard(insideMargin = PaddingValues(0.dp)) {
                SwitchPreference(
                    checked = app.enableGlass,
                    onCheckedChange = { app.updateEnableGlass(it) },
                    title = "液态玻璃",
                )
                HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
                SwitchPreference(
                    checked = app.reduceMotion,
                    onCheckedChange = app::setMotionReduced,
                    title = "简化动效",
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
                        accentColor = if (app.rooted) ChargeTuneColors.SuccessGreen else Ocean.muted,
                    )
                }
                Spacer(Modifier.height(10.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    PillAction(if (details) "收起详情" else "查看详情", true, Modifier.weight(1f)) { details = !details }
                    PillAction("复制诊断", !app.busy, Modifier.weight(1f)) { app.copyDiagnostics() }
                }
                if (details) {
                    HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))
                    DiagLine("激活槽位", app.activeSlot.takeIf { it.isNotBlank() }?.let { "dtbo_$it" } ?: "未识别")
                    HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))
                    DiagLine(
                        "备份路径",
                        app.backup?.path ?: "未建立",
                    )
                    HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))
                    DiagLine("ChargeTune 模块", app.live?.let {
                        val plan = when {
                            it.paused -> "自定义已暂停"
                            it.thermal == null -> "仅调校"
                            it.thermal.legacy -> "自定义（旧版）"
                            else -> it.thermal.label
                        }
                        if (it.ok) "${it.driver} · $plan" else it.message
                    } ?: if (app.rooted) "未安装" else "未检测")
                    if (app.xiaomiDevice) {
                        HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))
                        DiagLine("小米专属 · 定制温控", app.modulePath ?: "未发现 Eclipse")
                    }
                    if (app.xiaomiDevice && app.thermalDebug.isNotBlank()) {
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
                }
                Spacer(Modifier.height(12.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    PillAction(
                        label = "检测环境",
                        onClick = { app.init() },
                        enabled = !app.busy,
                        modifier = Modifier.weight(1f),
                    )
                    if (app.xiaomiDevice) PillAction(
                        label = "刷新 Eclipse",
                        onClick = { app.loadThermal() },
                        enabled = !app.busy && app.rooted,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }

        if (details) item(key = "driver_report") {
            SmallTitle(text = "接口诊断")
            SectionCard {
                if (app.gaugeReport.reasons.isNotEmpty()) {
                    for ((port, reason) in app.gaugeReport.reasons) {
                        DiagLine(port.name, reason)
                        Spacer(Modifier.height(6.dp))
                    }
                } else {
                    Caption(if (app.rooted) "未能完成接口检测，请重新检测环境。" else "授权 root 后可检查各个改写接口。")
                }
                Spacer(Modifier.height(8.dp))
                Caption("不含序列号")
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
                        text = "v${com.chargetune.tuner.BuildConfig.VERSION_NAME}",
                        style = MiuixTheme.textStyles.body2,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    )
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
