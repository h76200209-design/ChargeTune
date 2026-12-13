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
    val BrandOrange = Color(0xFFF97316)
    val BrandAmber = Color(0xFFF59E0B)
    val SuccessGreen = Color(0xFF22C55E)
    val WarningAmber = Color(0xFFF59E0B)
    val DangerRed = Color(0xFFEF4444)
}

/**
 * 计算当前颜色模式下是否处于深色外观。
 */
@Composable
fun isAppDarkTheme(colorMode: Int): Boolean = when (colorMode) {
    1, 4 -> false
    2, 5 -> true
    else -> isSystemInDarkTheme()
}

/**
 * 基于 Miuix [ThemeController] 的 ChargeTune 全局主题容器。
 *
 * 支持 6 种主题模式：
 * - `0`：跟随系统（HyperOS 原生色板）
 * - `1`：经典浅色
 * - `2`：经典深色
 * - `3`：品牌橙莫奈动态配色（跟随系统，默认）
 * - `4`：品牌橙莫奈浅色
 * - `5`：品牌橙莫奈深色
 *
 * @param colorMode 当前主题模式编号
 * @param enableSquircle 是否启用超椭圆平滑圆角
 * @param content 主题包裹的子内容
 */
@Composable
fun ChargeTuneTheme(
    colorMode: Int = 3,
    enableSquircle: Boolean = true,
    content: @Composable () -> Unit,
) {
    val controller = remember(colorMode) {
        when (colorMode) {
            1 -> ThemeController(ColorSchemeMode.Light)
            2 -> ThemeController(ColorSchemeMode.Dark)
            3 -> ThemeController(ColorSchemeMode.MonetSystem, keyColor = ChargeTuneColors.BrandOrange)
            4 -> ThemeController(ColorSchemeMode.MonetLight, keyColor = ChargeTuneColors.BrandOrange)
            5 -> ThemeController(ColorSchemeMode.MonetDark, keyColor = ChargeTuneColors.BrandOrange)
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
