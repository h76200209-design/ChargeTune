package com.chargetune.tuner.core

/** Xiaomi's Qualcomm driver exposes a separate current restriction in microamps. */
internal data class QtiLimit(val microamps: Int, val enabled: Boolean) {
    val saved get() = "$microamps,${if (enabled) 1 else 0}"
    val label get() = if (enabled) "${microamps / 1000} mA" else "未启用"

    fun limitTo(text: String): QtiLimit {
        val ma = text.trim().toIntOrNull()
        require(ma != null && ma in 1..3000) { "电流应为 1–3000 mA" }
        require(!enabled || ma * 1000 <= microamps) { "目标不能高于已启用的系统限制" }
        return QtiLimit(ma * 1000, true)
    }

    companion object {
        fun parse(text: String): QtiLimit? {
            val fields = text.trim().split(',')
            if (fields.size != 2 || fields[1] !in listOf("0", "1")) return null
            val ua = fields[0].toIntOrNull()?.takeIf { it in 1..30000000 } ?: return null
            return QtiLimit(ua, fields[1] == "1")
        }
    }
}

internal object QtiCharge {
    private const val CUR = "/sys/class/qcom-battery/restrict_cur"
    private const val ENABLE = "/sys/class/qcom-battery/restrict_chg"

    fun read(): QtiLimit? {
        val r = Shell.exec("[ -w $CUR ] && [ -w $ENABLE ] && cat $CUR && cat $ENABLE", 5)
        return if (r.ok) QtiLimit.parse(r.out.trim().lines().joinToString(",")) else null
    }

    private fun set(previous: QtiLimit, target: QtiLimit) {
        // Disable our restriction before restoring a dormant setting. Enable only after programming the limit.
        if (!target.enabled && previous.enabled) Shell.exec("echo 0 > $ENABLE", 5).require()
        if (target.microamps != previous.microamps) Shell.exec("echo ${target.microamps} > $CUR", 5).require()
        if (target.enabled && !previous.enabled) Shell.exec("echo 1 > $ENABLE", 5).require()
    }

    fun write(previous: QtiLimit, target: QtiLimit): QtiLimit {
        check(read() == previous) { "限流设置已变化，请刷新环境" }
        try {
            set(previous, target)
            check(read() == target) { "限流未通过读回校验" }
            return target
        } catch (e: Exception) {
            val partial = read()
            if (partial != null && partial != previous &&
                partial.microamps in listOf(target.microamps, previous.microamps)) {
                try {
                    set(partial, previous)
                } catch (restore: Exception) {
                    e.addSuppressed(restore)
                }
            }
            if (read() != previous) error("未能恢复原设置，请刷新检查系统限流状态")
            throw e
        }
    }
}
