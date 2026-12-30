package com.chargetune.tuner.core

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.roundToInt

internal data class BatteryPoint(
    val time: Long,
    val level: Int?,
    val temperature: Float?,
    val voltageMv: Int?,
    val currentUa: Int?,
    val source: String,
    val status: String,
    val cycles: Int?,
) {
    val watts: Double? get() = if (currentUa != null && voltageMv != null)
        abs(currentUa.toDouble()) * voltageMv / 1_000_000_000.0 else null

    fun csv() = listOf(time, level, temperature, voltageMv, currentUa, watts, source, status, cycles)
        .joinToString(",") { it?.toString().orEmpty() }

    companion object {
        const val CSV_HEADER = "时间戳(ms),电量(%),电池温度(°C),电压(mV),有符号电流(µA),电池侧功率(W),电源,状态,循环次数"

        fun sample(ctx: Context): BatteryPoint {
            val intent = ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            fun field(name: String) = intent?.getIntExtra(name, Int.MIN_VALUE)?.takeUnless { it == Int.MIN_VALUE }
            val level = field(BatteryManager.EXTRA_LEVEL)
            val scale = field(BatteryManager.EXTRA_SCALE) ?: 100
            val percent = if (scale > 0 && level != null && level in 0..scale) (100.0 * level / scale).roundToInt() else null
            val current = ctx.getSystemService(BatteryManager::class.java)
                ?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW)
                ?.takeIf { it in -60_000_000..60_000_000 }
            val source = when (field(BatteryManager.EXTRA_PLUGGED)) {
                BatteryManager.BATTERY_PLUGGED_AC -> "交流电源"
                BatteryManager.BATTERY_PLUGGED_USB -> "USB"
                BatteryManager.BATTERY_PLUGGED_WIRELESS -> "无线充电"
                BatteryManager.BATTERY_PLUGGED_DOCK -> "底座"
                0 -> "电池供电"
                else -> "未知电源"
            }
            val status = when (field(BatteryManager.EXTRA_STATUS)) {
                BatteryManager.BATTERY_STATUS_CHARGING -> "充电中"
                BatteryManager.BATTERY_STATUS_DISCHARGING -> "放电中"
                BatteryManager.BATTERY_STATUS_FULL -> "已充满"
                BatteryManager.BATTERY_STATUS_NOT_CHARGING -> "未充电"
                else -> "待检测"
            }
            return BatteryPoint(
                System.currentTimeMillis(), percent,
                field(BatteryManager.EXTRA_TEMPERATURE)?.takeIf { it in -500..1000 }?.div(10f),
                field(BatteryManager.EXTRA_VOLTAGE)?.takeIf { it in 1000..20000 },
                current, source, status,
                if (Build.VERSION.SDK_INT >= 34) field(BatteryManager.EXTRA_CYCLE_COUNT)?.takeIf { it >= 0 } else null,
            )
        }
    }
}

internal data class ChargeScene(val warning: Boolean, val night: Boolean) {
    val title get() = when {
        warning -> "温度偏高"
        night -> "夜间充电"
        else -> "日常充电"
    }
    val limitMa get() = if (warning) 500 else if (night) 1000 else 2000
    val limitW get() = if (warning) 10 else if (night) 15 else 30

    companion object {
        fun evaluate(temp: Float?, previous: Boolean, threshold: Int, hour: Int, start: Int, end: Int): ChargeScene {
            val warning = when {
                temp == null -> previous
                previous -> temp > threshold - 2
                else -> temp >= threshold
            }
            val night = if (start <= end) hour in start until end else hour >= start || hour < end
            return ChargeScene(warning, night)
        }
    }
}

/** Report only declared policy flags. Never follow file paths or commands embedded in a policy. */
internal data class BaaInfo(
    val encrypted: Boolean,
    val version: String? = null,
    val strategies: List<Int> = emptyList(),
    val cloud: Boolean? = null,
    val decreaseMv: Int? = null,
) {
    companion object {
        fun parse(raw: String): BaaInfo {
            val text = raw.trim().removePrefix("\uFEFF")
            if (text.startsWith("BAA_ENC:")) return BaaInfo(encrypted = true)
            val strategy = JSONObject(text).optJSONObject("strategy") ?: error("不是小米 BAA 策略")
            val ids = strategy.optJSONArray("supported_strategy_index")
            return BaaInfo(
                encrypted = false,
                version = strategy.optJSONObject("version_info")?.optString("version")?.take(24),
                strategies = List(minOf(ids?.length() ?: 0, 32)) { ids!!.optInt(it, -1) }.filter { it >= 0 },
                cloud = strategy.opt("support_cloud_push") as? Boolean,
                decreaseMv = strategy.optJSONObject("smart_fv")?.optInt("decrease_mv_max", -1)?.takeIf { it >= 0 },
            )
        }
    }
}

internal data class BatteryDetails(
    val fullMah: Int? = null,
    val designMah: Int? = null,
    val cycleCount: Int? = null,
    val gaugeCycles: Int? = null,
    val soh: Int? = null,
    val vendor: String? = null,
    val protocol: String? = null,
    val modules: List<String> = emptyList(),
    val baa: BaaInfo? = null,
) {
    val capacityPercent: Int? get() = if (fullMah != null && designMah != null && designMah > 0)
        (100.0 * fullMah / designMah).roundToInt() else null

    companion object {
        private const val BAT = "/sys/class/power_supply/battery"
        private const val FG = "/sys/class/xm_power/fg_master"
        private val nodes = mapOf(
            "full" to "$BAT/charge_full",
            "design" to "$BAT/charge_full_design",
            "cycle" to "$BAT/cycle_count",
            "gauge" to "$FG/qmax_cyclecount",
            "qti" to "/sys/class/qcom-battery/fg1_cycle",
            "oplus" to "$OPLUS_BAT/battery_cc",
            "oplus_ui" to "$OPLUS_BAT/battery_ui_cc",
            "oplus_full" to "$OPLUS_BAT/battery_fcc",
            "oplus_soh" to "$OPLUS_BAT/battery_soh",
            "soh" to "$FG/soh",
            "vendor" to "$FG/cell_vendor",
            "protocol" to "/sys/class/power_supply/usb/real_type",
        )

        fun fromValues(data: Map<String, String>): BatteryDetails {
            fun number(key: String) = data[key]?.toIntOrNull()?.takeIf { it >= 0 }
            fun capacity(key: String) = number(key)?.let {
                when (it) {
                    in 100000..40000000 -> it / 1000
                    in 100..40000 -> it
                    else -> null
                }
            }
            return BatteryDetails(
                fullMah = capacity("full") ?: capacity("oplus_full"), designMah = capacity("design"),
                cycleCount = number("cycle") ?: number("oplus_ui"),
                gaugeCycles = if (data["mirrored"] == "1") null else
                    listOf("oplus", "qti", "gauge").firstNotNullOfOrNull { key -> number(key)?.takeIf { it <= 65535 } },
                soh = (number("soh") ?: number("oplus_soh"))?.takeIf { it in 1..100 },
                vendor = data["vendor"]?.take(24),
                protocol = data["protocol"]?.take(20)?.takeUnless { it.equals("unknown", true) },
                modules = listOf("micharge_ko", "battery_tune", "rezhale_toolbox").filter { data[it] == "1" },
            )
        }

        fun probe(): BatteryDetails {
            val cmd = buildString {
                for ((key, path) in nodes) {
                    append("[ -r $path ] && { read -r v < $path; echo \"$key=\$v\"; }; ")
                }
                append("state=/data/adb/modules/battery_tune/state; ")
                append("[ ! -s \$state/cycle_mirror_val ] && [ ! -e \$state/.cycle_mirror ] || echo mirrored=1; ")
                append("for m in micharge_ko battery_tune rezhale_toolbox; do ")
                append("d=/data/adb/modules/\$m; [ -f \$d/module.prop ] && [ ! -e \$d/disable ] && echo \"\$m=1\"; done; true")
            }
            val fields = Shell.exec(cmd, 8).out.lineSequence().filter { '=' in it }
                .associate { it.substringBefore('=') to it.substringAfter('=').trim() }
            val device = Build.DEVICE.takeIf { it.matches(Regex("[a-zA-Z0-9_-]{1,48}")) } ?: return fromValues(fields)
            val path = "/odm/etc/charger/BAA_config_$device.json"
            val baa = if (Shell.fileSize(path) in 1L..1024L * 1024) {
                runCatching { BaaInfo.parse(Shell.exec("cat '$path'", 8).require()) }.getOrNull()
            } else null
            return fromValues(fields).copy(baa = baa)
        }
    }
}
