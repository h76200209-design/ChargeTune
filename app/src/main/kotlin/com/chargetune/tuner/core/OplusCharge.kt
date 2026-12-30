package com.chargetune.tuner.core

/** The fourth value returned by the driver is telemetry, never a command argument. */
internal data class SlowCharge(val percent: Int, val watts: Int, val enabled: Boolean) {
    val command get() = "$percent,$watts,${if (enabled) 1 else 0}"
    val label get() = if (enabled) "$watts W · $percent%" else "未启用"

    fun restoreAfter(request: SlowCharge) =
        if (percent == 0 || watts == 0) request.copy(enabled = false) else this

    companion object {
        fun parse(text: String): SlowCharge? {
            val fields = text.trim().split(',')
            if (fields.size !in 3..4 || fields.any { it.toIntOrNull() == null }) return null
            val pct = fields[0].toInt()
            val watts = fields[1].toInt()
            val flag = fields[2].toInt()
            if (flag !in 0..1 || pct !in flag..100 || watts !in flag..65534) return null
            return SlowCharge(pct, watts, flag == 1)
        }

        fun target(percent: String, watts: String): SlowCharge {
            val pct = percent.trim().toIntOrNull()
            val power = watts.trim().toIntOrNull()
            require(pct != null && pct in 1..100) { "曲线比例应为 1–100%" }
            require(power != null && power in 1..120) { "慢充目标应为 1–120 W" }
            return SlowCharge(pct, power, true)
        }
    }
}

internal object OplusCharge {
    private const val NODE = "/sys/class/oplus_chg/battery/slow_chg_en"

    fun read(): SlowCharge? {
        val result = Shell.exec("[ -r $NODE ] && [ -w $NODE ] && cat $NODE", 5)
        return if (result.ok) SlowCharge.parse(result.out) else null
    }

    /** No polling service. Respect changes by Android's charging manager. */
    fun write(previous: SlowCharge, requested: SlowCharge): SlowCharge {
        check(read() == previous) { "系统慢充设置已变化，请刷新环境" }
        require(requested.percent in 1..100 && requested.watts in 1..65534)
        Shell.exec("echo '${requested.command}' > $NODE", 5).require()
        repeat(5) {
            Thread.sleep(150)
            val actual = read()
            if (actual == requested) return actual
            if (actual != null && actual != previous) error("系统接管了慢充设置，请刷新环境")
        }
        error("慢充参数未通过读回校验，请刷新环境确认")
    }
}
