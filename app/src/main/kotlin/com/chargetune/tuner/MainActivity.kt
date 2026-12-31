package com.chargetune.tuner

import android.content.Intent
import android.content.res.Configuration
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.core.view.WindowInsetsControllerCompat
import com.chargetune.tuner.state.AppState
import com.chargetune.tuner.ui.AppRoot
import com.chargetune.tuner.ui.theme.ChargeTuneTheme

/**
 * ChargeTune 主入口 Activity。
 *
 * 配置全屏 Edge-to-Edge 沉浸式绘制，禁用小米 HyperOS 系统导航栏强制灰底对比遮罩，
 * 并根据用户的色彩模式实时同步状态栏与导航栏前景图标亮度。
 */
class MainActivity : ComponentActivity() {
    private val powerRequest = androidx.compose.runtime.mutableIntStateOf(0)
    private val visible = mutableStateOf(false)

    private var currentColorMode: Int = 6
    private var lastEdgeToEdgeKey: Int = -1

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null && intent.action == PowerTileService.ACTION_POWER) powerRequest.intValue++
        updateEdgeToEdge(currentColorMode)

        setContent {
            val scope = rememberCoroutineScope()
            val app = remember(applicationContext) {
                AppState(applicationContext, scope)
            }

            LaunchedEffect(Unit) {
                app.init()
            }
            LaunchedEffect(visible.value) {
                if (visible.value) app.monitor()
            }
            LaunchedEffect(visible.value, app.live != null) {
                if (visible.value && app.live != null) app.pollModule()
            }

            LaunchedEffect(app.colorMode) {
                if (currentColorMode != app.colorMode) {
                    currentColorMode = app.colorMode
                    updateEdgeToEdge(app.colorMode)
                }
            }

            ChargeTuneTheme(
                colorMode = app.colorMode,
                enableSquircle = app.enableSquircle,
            ) {
                AppRoot(app = app, powerRequest = powerRequest.intValue)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.action == PowerTileService.ACTION_POWER) powerRequest.intValue++
    }

    override fun onResume() {
        super.onResume()
        visible.value = true
        updateEdgeToEdge(currentColorMode)
    }

    override fun onPause() {
        visible.value = false
        super.onPause()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) updateEdgeToEdge(currentColorMode)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        updateEdgeToEdge(currentColorMode)
    }

    private fun updateEdgeToEdge(colorMode: Int) {
        val systemDark = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        val isDark = when (colorMode) {
            2, 5, 8 -> true
            1, 4, 7 -> false
            else -> systemDark
        }
        val key = (colorMode shl 1) or if (systemDark) 1 else 0
        if (lastEdgeToEdgeKey != key) {
            lastEdgeToEdgeKey = key
            enableEdgeToEdge(
                statusBarStyle = systemBarStyle(colorMode),
                navigationBarStyle = systemBarStyle(colorMode),
            )
            window.isNavigationBarContrastEnforced = false
        }
        enforceSystemBarsAppearance(isDark)
        window.decorView.post {
            enforceSystemBarsAppearance(isDark)
        }
    }

    private fun systemBarStyle(colorMode: Int): SystemBarStyle = when (colorMode) {
        1, 4, 7 -> SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
        2, 5, 8 -> SystemBarStyle.dark(Color.TRANSPARENT)
        else -> SystemBarStyle.auto(
            lightScrim = Color.TRANSPARENT,
            darkScrim = Color.TRANSPARENT,
            detectDarkMode = { res ->
                (res.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
                    Configuration.UI_MODE_NIGHT_YES
            },
        )
    }

    private fun enforceSystemBarsAppearance(isDark: Boolean) {
        WindowInsetsControllerCompat(window, window.decorView).apply {
            isAppearanceLightStatusBars = !isDark
            isAppearanceLightNavigationBars = !isDark
        }
    }
}
