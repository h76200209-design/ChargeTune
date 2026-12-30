package com.chargetune.tuner.core

private const val FG = "/sys/class/xm_power/fg_master"
private const val QTI = "/sys/class/qcom-battery"
private const val BAT = "/sys/class/power_supply/battery"
private const val BMS = "/sys/class/power_supply/bms"
internal const val OPLUS_BAT = "/sys/class/oplus_chg/battery"

/** Only allow known driver controls. Never write qmax, fg1_cycle or design capacity. */
internal enum class GaugePort(val node: String, val display: String, val reference: String) {
    OPLUS_CYCLE("$OPLUS_BAT/battery_ui_cc", "$OPLUS_BAT/battery_ui_cc", "$OPLUS_BAT/battery_cc"),
    QCOM_CYCLE("$QTI/fake_cycle", "$BAT/cycle_count", "$QTI/fg1_cycle"),
    XM_CYCLE("$FG/cyclecount", "$FG/cyclecount", "$FG/qmax_cyclecount"),
    BAT_CYCLE("$BAT/cycle_count", "$BAT/cycle_count", "$FG/qmax_cyclecount"),
    XM_FULL("$FG/charge_full", "$FG/charge_full", "$BAT/charge_full_design"),
    BAT_FULL("$BAT/charge_full", "$BAT/charge_full", "$BAT/charge_full_design"),
    BMS_FULL("$BMS/charge_full", "$BMS/charge_full", "$BAT/charge_full_design");

    val cycle get() = reference != "$BAT/charge_full_design"
}

internal data class GaugeReading(
    val port: GaugePort,
    val displayed: Int,
    val reference: Int,
    val raw: Int,
) {
    val scale get() = if (!port.cycle && displayed >= 100000) 1000 else 1
    val value get() = displayed / scale
    val design get() = if (reference >= 100000) reference / 1000 else reference

    fun capacityRange(baseline: Int?): IntRange {
        val original = (baseline ?: displayed) / scale
        if (original !in 100..40000) return IntRange.EMPTY
        return (original * 98 + 99) / 100..minOf(original * 102 / 100, design)
    }

    fun target(text: String, baseline: Int?, restore: Boolean): Int {
        if (restore) {
            // An old snapshot cannot account for cycles accumulated since the first write.
            if (port.cycle) return reference
            return baseline?.takeIf {
                it > 0 && it / scale in 100..40000 && it / scale in (design / 2)..(design * 11 / 10)
            }
                ?: error("缺少本机该节点的容量备份")
        }
        val input = text.trim().toIntOrNull() ?: error("请输入整数")
        if (port.cycle) {
            require(input in 0..65535) { "循环次数应为 0–65535" }
            return input
        }
        val range = capacityRange(baseline)
        require(input in range) { "本次允许范围 ${range.first}–${range.last} mAh，请核对计量单位" }
        return input * scale
    }
}

internal interface GaugeIo {
    fun inspect(): List<GaugeReading>
    fun write(port: GaugePort, value: Int)
}

internal data class GaugeReport(
    val readings: List<GaugeReading> = emptyList(),
    val reasons: Map<GaugePort, String> = emptyMap(),
)

internal object RootGaugeIo : GaugeIo {
    // All parameters are from GaugePort. This probe never opens a device file for writing.
    internal val probeCommand: String = buildString {
        append("clean_node() { p=\$(readlink -f \"\$1\") && [ -n \"\$p\" ] && ")
        append("[ -r /proc/self/mountinfo ] && ! grep -Fq \" \$p \" /proc/self/mountinfo; }; ")
        append("state=/data/adb/modules/battery_tune/state; ")
        append("[ ! -s \$state/cycle_mirror_val ] && [ ! -e \$state/.cycle_mirror ] || echo mirrored; ")
        append("probe() { if [ ! -e \"\$2\" ]; then echo \"\$1:absent\"; ")
        append("elif [ ! -w \"\$2\" ] || [ ! -r \"\$2\" ] || [ ! -r \"\$3\" ]; then echo \"\$1:access\"; ")
        append("elif [ ! -r \"\$4\" ]; then echo \"\$1:reference\"; ")
        append("elif clean_node \"\$2\" && clean_node \"\$3\" && clean_node \"\$4\"; then ")
        // With uid 0, test -w alone does not prove the driver implements a store method.
        append("case \$(stat -c %a \"\$2\") in *[2367]??) ")
        append("echo \"\$1|\$(cat \"\$3\")|\$(cat \"\$4\")|\$(cat \"\$2\")\";; ")
        append("*) echo \"\$1:access\";; esac; else echo \"\$1:mount\"; fi; }; ")
        for (port in GaugePort.entries) append("probe ${port.name} ${port.node} ${port.display} ${port.reference}; ")
    }

    override fun inspect(): List<GaugeReading> = probe().readings

    fun probe() = report(Shell.exec(probeCommand, 8).require())

    internal fun report(out: String): GaugeReport {
        val readings = parse(out)
        val lines = out.lineSequence().map(String::trim).toList()
        val reasons = GaugePort.entries.associateWith { p ->
            val status = lines.firstOrNull { it.startsWith("${p.name}:") }?.substringAfter(':')
            when {
                readings.any { it.port == p } -> "可尝试写入"
                status == "absent" -> "未提供"
                status == "access" -> "只读或访问受限"
                status == "reference" -> if (p.cycle) "无独立计数" else "缺少设计容量"
                status == "mount" -> "无法确认原始节点"
                p.cycle && "mirrored" in lines -> "循环镜像生效中"
                else -> "读数无效或不一致"
            }
        }
        return GaugeReport(readings, reasons)
    }

    internal fun parse(out: String): List<GaugeReading> {
        val mirrored = out.lineSequence().any { it.trim() == "mirrored" }
        return out.lineSequence().mapNotNull { line ->
            val parts = line.trim().split('|')
            if (parts.size != 4) return@mapNotNull null
            val port = GaugePort.entries.find { it.name == parts[0] } ?: return@mapNotNull null
            val displayed = parts[1].trim().toIntOrNull() ?: return@mapNotNull null
            val reference = parts[2].trim().toIntOrNull() ?: return@mapNotNull null
            val raw = parts[3].trim().toIntOrNull() ?: return@mapNotNull null
            val reading = GaugeReading(port, displayed, reference, raw)
            if (port.node == port.display && raw != displayed) return@mapNotNull null
            if (port.cycle) {
                if (mirrored || displayed !in 0..65535 || reference !in 0..65535 || raw !in -1..65535) return@mapNotNull null
            } else {
                if (reading.value !in 100..40000 || reading.design !in 100..40000 ||
                    reading.value !in (reading.design / 2)..(reading.design * 11 / 10)) return@mapNotNull null
            }
            reading
        }.toList()
    }

    override fun write(port: GaugePort, value: Int) {
        require(value >= 0 || port == GaugePort.QCOM_CYCLE && value == -1)
        Shell.exec("echo $value > ${port.node}", 5).require()
    }
}

/** Only this failure permits discarding a backup first created by the failed attempt. */
internal class GaugeUnchanged(message: String) : IllegalStateException(message)

internal class GaugeEditor(private val io: GaugeIo = RootGaugeIo) {
    fun apply(
        selected: GaugeReading,
        input: String,
        baseline: Int?,
        restore: Boolean,
        backup: (Int) -> Unit,
    ): GaugeReading {
        val port = selected.port
        fun fresh() = io.inspect().firstOrNull { it.port == port } ?: error("电量计接口不可用，请刷新")
        val before = fresh()
        check(before.displayed == selected.displayed && before.scale == selected.scale &&
            (before.raw == selected.raw || (port == GaugePort.QCOM_CYCLE && before.raw == before.reference &&
                selected.raw == selected.reference))) { "读数已变化，请刷新后重试" }
        check(port.cycle || before.reference == selected.reference) { "设计容量发生变化，请重新检测" }
        val target = before.target(input, baseline, restore)
        val previous = if (port == GaugePort.QCOM_CYCLE && before.raw == -1 &&
            before.reference == before.displayed) -1 else before.displayed
        if (!restore && baseline == null) {
            backup(previous)
        }
        // Some Qualcomm drivers echo the physical count at fake_cycle. Verify the separate display.
        val command = if (restore && port == GaugePort.QCOM_CYCLE && baseline == -1) -1 else target
        try {
            io.write(port, command)
            repeat(3) { attempt ->
                val actual = fresh()
                if (actual.displayed == target && actual.reference == before.reference) return actual
                // A physical cycle may complete while a Qualcomm override is being disabled.
                if (restore && command == -1 && actual.displayed == actual.reference &&
                    actual.reference == before.reference + 1 && actual.raw in listOf(-1, actual.reference)) return actual
                if (attempt < 2) Thread.sleep(180)
            }
            error("写入后显示值或独立计数不符")
        } catch (e: Exception) {
            val observed = runCatching { fresh() }.getOrNull()
            if (observed == before) throw GaugeUnchanged("驱动未接受写入，已核对原值未变")
            // Never replace a concurrent controller's value or a new physical
            // counter with the pre-write snapshot. Keep the persisted recovery record.
            check(observed != null && observed.reference == before.reference &&
                observed.displayed in listOf(before.displayed, target) &&
                observed.raw in listOf(before.raw, command) &&
                (observed.raw == command || observed.displayed == target)) {
                "电量计已变化，无法确认恢复结果。已保留备份，请刷新核对"
            }
            val restored = runCatching {
                check(fresh() == observed)
                io.write(port, previous)
                val check = fresh()
                check.displayed == before.displayed && check.reference == before.reference &&
                    check.raw in listOf(before.raw, previous)
            }.getOrDefault(false)
            if (!restored) error("写入未通过验证，无法确认恢复结果，请检查电量计")
            throw GaugeUnchanged("写入未通过验证，已恢复本次操作前的值")
        }
    }
}
