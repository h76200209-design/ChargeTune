package com.chargetune.tuner.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import top.yukonga.miuix.kmp.squircle.LocalSquircleEnabled
import top.yukonga.miuix.kmp.theme.ColorSchemeMode
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.ThemeController

/**
 * ChargeTune 品牌与状态色板常量。
 */
object ChargeTuneColors {
    val OceanBlue = Color(0xFF2262ED)
    val IceCyan = Color(0xFF37DCF1)
    val SuccessGreen = Color(0xFF119D84)
    val WarningAmber = Color(0xFFF59E0B)
    val DangerRed = Color(0xFFDF4864)
}

/**
 * 计算当前颜色模式下是否处于深色外观。
 */
@Composable
fun isAppDarkTheme(colorMode: Int): Boolean = when (colorMode) {
    1, 4, 7 -> false
    2, 5, 8 -> true
    else -> isSystemInDarkTheme()
}

/**
 * 基于 Miuix [ThemeController] 的 ChargeTune 全局主题容器。
 *
 * 支持 9 种主题模式：
 * - `0`：跟随系统（HyperOS 原生色板）
 * - `1`：经典浅色
 * - `2`：经典深色
 * - `3`：海洋蓝动态配色（跟随系统）
 * - `4`：海洋蓝浅色
 * - `5`：海洋蓝深色
 *
 * - 6 至 8 为冰川青，依次为自动（默认）、浅色、深色
 *
 * @param colorMode 当前主题模式编号
 * @param enableSquircle 是否启用超椭圆平滑圆角
 * @param content 主题包裹的子内容
 */
@Composable
fun ChargeTuneTheme(
    colorMode: Int = 6,
    enableSquircle: Boolean = true,
    content: @Composable () -> Unit,
) {
    val controller = remember(colorMode) {
        when (colorMode) {
            1 -> ThemeController(ColorSchemeMode.Light)
            2 -> ThemeController(ColorSchemeMode.Dark)
            3 -> ThemeController(ColorSchemeMode.MonetSystem, keyColor = ChargeTuneColors.OceanBlue)
            4 -> ThemeController(ColorSchemeMode.MonetLight, keyColor = ChargeTuneColors.OceanBlue)
            5 -> ThemeController(ColorSchemeMode.MonetDark, keyColor = ChargeTuneColors.OceanBlue)
            6 -> ThemeController(ColorSchemeMode.MonetSystem, keyColor = Color(0xFF007F7B))
            7 -> ThemeController(ColorSchemeMode.MonetLight, keyColor = Color(0xFF007F7B))
            8 -> ThemeController(ColorSchemeMode.MonetDark, keyColor = Color(0xFF007F7B))
            else -> ThemeController(ColorSchemeMode.System)
        }
    }
    CompositionLocalProvider(LocalSquircleEnabled provides enableSquircle) {
        MiuixTheme(
            controller = controller,
            content = content,
        )
    }
}
