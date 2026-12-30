package com.chargetune.tuner

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.app.StatusBarManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService

/** Navigation only. No root work or stored targets are executed by the exported entry point. */
class PowerTileService : TileService() {
    override fun onStartListening() {
        super.onStartListening()
        qsTile?.apply {
            label = getString(R.string.power_shortcut)
            state = Tile.STATE_INACTIVE
            updateTile()
        }
    }

    override fun onClick() {
        super.onClick()
        if (isLocked) unlockAndRun { launchPower() } else launchPower()
    }

    private fun launchPower() {
        val intent = powerIntent(this)
        if (Build.VERSION.SDK_INT >= 34) {
            startActivityAndCollapse(PendingIntent.getActivity(this, 10, intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))
        } else launchOnAndroid13(intent)
    }

    // API 33 lacks the PendingIntent overload. Never enter this path on API 34+.
    @SuppressLint("StartActivityAndCollapseDeprecated")
    @Suppress("DEPRECATION")
    private fun launchOnAndroid13(intent: Intent) {
        if (Build.VERSION.SDK_INT == 33) startActivityAndCollapse(intent)
    }

    companion object {
        const val ACTION_POWER = "com.chargetune.tuner.POWER"

        fun request(context: Context, notify: (String) -> Unit) {
            val fallback = "请下拉控制中心，编辑快捷开关并添加「调节功率」"
            runCatching {
                val manager = checkNotNull(context.getSystemService(StatusBarManager::class.java))
                manager.requestAddTileService(ComponentName(context, PowerTileService::class.java),
                    context.getString(R.string.power_shortcut), Icon.createWithResource(context, R.drawable.ic_power_tile), context.mainExecutor) {
                    notify(when (it) {
                        StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED -> "已添加到控制中心"
                        StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED -> "控制中心已有「调节功率」"
                        StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_NOT_ADDED -> "未添加快捷开关"
                        else -> fallback
                    })
                }
            }.onFailure { notify(fallback) }
        }
    }
}

private fun powerIntent(context: Context) = Intent(context, MainActivity::class.java).apply {
    action = PowerTileService.ACTION_POWER
    flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
}

// Launchers can clear the first task of a static shortcut. The empty task affinity
// keeps that flag away from an existing editor or an in-flight read-back operation.
class PowerShortcutActivity : android.app.Activity() {
    override fun onCreate(savedInstanceState: android.os.Bundle?) {
        super.onCreate(savedInstanceState)
        if (intent.action == PowerTileService.ACTION_POWER) startActivity(powerIntent(this))
        finish()
    }
}
