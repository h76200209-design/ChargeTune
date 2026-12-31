package com.chargetune.tuner.core

internal enum class ChargeDriver { OPLUS, QTI, MCA, SIC, VOTE, NONE }

internal data class Thresholds(val warm: Int, val hot: Int, val warmCpu: Int, val hotCpu: Int) {
    val valid get() = warm in 33..50 && hot in warm + 2..52 && warmCpu in 50..95 && hotCpu in 35..warmCpu
}

internal enum class HeatMode(val label: String, val defaults: Thresholds? = null) {
    OFF("关闭"),
    COOL("清凉", Thresholds(37, 41, 70, 45)),
    PRO("均衡", Thresholds(39, 43, 80, 55)),
    EXTREME("性能优先", Thresholds(41, 44, 90, 70)),
    CUSTOM("自定义");

    val legacy get() = this != CUSTOM && this != OFF
}

internal data class ModuleStatus(
    val error: String,
    val driver: ChargeDriver = ChargeDriver.NONE,
    val enabled: Boolean = false,
    val watts: Int? = null,
    val ma: Int? = null,
    val percent: Int? = null,
    val maxW: Int = 0,
    val maxMa: Int = 0,
    val saved: Boolean = false,
    val conflict: Boolean = false,
    val manual: Boolean = false,
    val baseW: Int? = null,
    val baseMa: Int? = null,
    val basePct: Int? = null,
    val temperature: Float? = null,
    val thermal: HeatMode? = null,
    val thresholds: Thresholds? = null,
    val stage: String = "",
    val cpus: Int = 0,
    val worker: Boolean = false,
    val thermError: String = "",
    val family: String? = null,
    val mcaMa: Int? = null,
    val mcaLevel: Int? = null,
    val eclipse: String = "none",
    val paused: Boolean = false,
    val hasEclipseGuard: Boolean = false,
    val minMa: Int = 1,
    val minW: Int = 1,
    val voltageUv: Int? = null,
    val mcaSteps: List<Int> = emptyList(),
    val mcaReason: String? = null,
    val mcaSource: String? = null,
    val mcaCount: Int? = null,
    val sicReason: String? = null,
    val voteReason: String? = null,
    val voteSingle: Int? = null,
    val voteMulti: Int? = null,
    val voteState: String? = null,
    val instant: Boolean = false,
    val chargeStatus: String = "Unknown",
    val queueState: String = "",
    val queueAmount: Int? = null,
    val queuePercent: Int? = null,
    val queueCurrent: Boolean = false,
    val queueError: String = "none",
    val xiaomi: String = "none",
    val xiaomiSlot: String? = null,
    val xiaomiLock: Boolean = false,
    val xiaomiError: String = "none",
) {
    val ok get() = error == "none"
    val eclipseActive get() = eclipse != "none" && eclipse != "official"
    val builtin get() = ok && xiaomi == "builtin" && hasEclipseGuard &&
        (eclipse == "official" && xiaomiSlot == null || eclipseActive && xiaomiSlot != null)
    val xiaomiNote: String? get() = when {
        xiaomi == "external" -> "已检测到独立 Eclipse。请在原模块管理。恢复官方并停用独立模块后，可改用内置版本。"
        xiaomiError == "external" -> "检测到独立 Eclipse，请先恢复官方，避免两个模块同时接管。"
        xiaomiError == "occupied" -> "已有其他温控配置，内置功能未接管。"
        xiaomiError == "changed" -> "系统或温控源文件已变化，上次方案已停用。"
        xiaomiError == "stock_restart" -> "已撤销定制挂载，未确认服务重载。请重启手机以载入官方温控。"
        xiaomiError == "manual" -> "高风险档仅在上次开机期间生效，已回到官方。"
        xiaomiError == "modified" -> "定制文件已变化，请恢复官方并重新生成。"
        xiaomiError == "kernel" -> "此功能要求内核版本至少为 5.10。"
        xiaomiError == "source" -> "未找到本机原厂温控模板。"
        xiaomiError == "storage" -> "系统温控目录不可用。"
        xiaomiError == "engine" -> "缺少生成组件，请重新刷入完整模块。"
        xiaomiError in listOf("restart", "mount", "interrupted") -> "上次定制未能恢复，已保留官方配置。"
        else -> null
    }
    val currentControl get() = driver == ChargeDriver.QTI || driver == ChargeDriver.MCA || driver == ChargeDriver.SIC || driver == ChargeDriver.VOTE
    val canInstant get() = instant && chargeStatus == "Charging" && canSet
    val deferPower get() = queueState.isNotEmpty() && chargeStatus != "Charging"
    val queuedText: String? get() = queueAmount?.let {
        if (queueCurrent) "$it mA" else "$it W" + (queuePercent?.let { p -> " · $p%" } ?: "")
    }
    val hasQueue get() = queueState == "pending" || queueState == "failed"
    val queueNote: String? get() = when {
        queueState == "pending" && !worker -> "预约仍在，但后台未运行。请重新设置或取消预约。"
        queueState == "pending" -> "下次充电自动应用  ·  ${queuedText ?: "待确认"}"
        queueState == "failed" -> "预约未完成  ·  " + when (queueError) {
            "interrupted" -> "上次执行被中断，请核对当前设置"
            "invalid" -> "预约数据已失效，请重新设置"
            else -> ModuleStatus(queueError).message
        }
        else -> null
    }
    val canSet get() = ok && !conflict && driver != ChargeDriver.NONE &&
        (driver != ChargeDriver.VOTE || (voteReason == "ready" && voteSingle != null && voteMulti != null &&
            voteState in setOf("idle", "active", "masked", "changed") && minMa >= 500 && maxMa in minMa..20000 && maxW <= 70)) &&
        (driver != ChargeDriver.MCA || (mcaSteps.size in 2..32 && minMa == mcaSteps.last() &&
            maxMa in mcaSteps && mcaLevel != null && mcaLevel in 0..mcaSteps.size))
    fun mcaPreview(input: Int, current: Boolean): Pair<Int, Int>? {
        if (driver != ChargeDriver.MCA || !canSet) return null
        val target = if (current) {
            if (input !in minMa..maxMa) return null
            input
        } else {
            if (input !in minW..maxW) return null
            (input * 1_000_000_000L / (voltageUv ?: return null)).toInt()
        }
        val step = mcaSteps.indexOfFirst { it <= target && it <= maxMa }
        return if (step < 0) null else step + 1 to mcaSteps[step]
    }
    // The selected watt cap and the driver's mA ceiling are independent.
    fun previewWattsMa(w: Int): Int? {
        val uv = voltageUv ?: return null
        if (!canSet || w !in minW..maxW || maxMa < minMa) return null
        return when (driver) {
            ChargeDriver.MCA -> mcaPreview(w, false)?.second
            ChargeDriver.SIC, ChargeDriver.VOTE -> minOf(maxMa, (w * 1_000_000_000L / uv).toInt()).takeIf { it >= minMa }
            else -> null
        }
    }

    fun exceedsCeiling(w: Int): Boolean = previewWattsMa(w) != null &&
        w * 1_000_000_000L > maxMa.toLong() * (voltageUv ?: 0)

    fun estimateLimit(ma: Int?): String? {
        val uv = voltageUv ?: return null
        val tenths = (ma ?: return null).toLong() * uv / 100_000_000L
        val value = if (tenths % 10 == 0L) (tenths / 10).toString() else "${tenths / 10}.${tenths % 10}"
        return "≈ $value W"
    }

    val canHeat get() = ok && !eclipseActive && !paused && thermal != null && temperature != null && (cpus > 0 || canSet)
    val workerStopped get() = ok && !paused && thermal != null && thermal != HeatMode.OFF && !worker
    val restorePending get() = ok && thermal == HeatMode.OFF &&
        (thermError == "cpu" || thermError == "charge" || thermError == "conflict")
    // Legacy workers cannot yield to Eclipse. Returning to the stock mode must always stay possible.
    fun allowsEclipse(mode: String) = mode == "official" || error == "disabled" ||
        (ok && (hasEclipseGuard || thermal == null || (thermal == HeatMode.OFF && !restorePending)))

    val thermalIssue: String? get() = when {
        thermError == "conflict" -> "系统已接管限充，请在功率页检查快照。"
        restorePending && thermError == "cpu" -> "自定义档已关闭，部分 CPU 簇的频率上限尚未恢复。"
        restorePending -> "自定义档已关闭，充电驱动设置尚未恢复。"
        thermError == "cpu" -> "部分 CPU 频率限制未生效。"
        thermError == "charge" -> "驱动未应用自定义限充，请查看功率页。"
        thermError == "eclipse" && thermal != HeatMode.OFF -> "小米专属 · 定制温控正在接管，自定义档已暂停。"
        thermError == "sensor" -> "缺少温度读数，请检查电池传感器。"
        else -> null
    }
    val message get() = when (error) {
        "xi_unsupported" -> "未满足小米定制条件，请检查独立模块、系统模板及挂载权限"
        "xi_engine" -> "温控生成失败或配置不完整，当前方案未改动"
        "xi_mount" -> "温控挂载或锁定未生效，已停止切换，请核对状态"
        "xi_stock_restart" -> "已撤销定制挂载，未确认官方温控已载入，请重启手机"
        "xi_restart" -> "未确认小米温控服务已载入新配置，请核对状态"
        "xi_modified" -> "配置已变化，已取消写入。请刷新后重新打开"
        "changed" -> "充电状态或接口已变化，请重试"
        "unsupported" -> "本机没有可用的控制接口"
        "eclipse" -> ECLIPSE_CONFLICT
        "conflict" -> "系统已接管驱动，请先清除失效快照"
        "range", "invalid" -> "参数超出当前可用范围，请刷新后重试"
        "busy" -> "模块正在处理其他请求，请稍后重试"
        "denied" -> "驱动拒绝写入，请检查授权"
        "readback" -> "驱动回读与目标不符，请检查实时状态"
        "backup" -> "模块无法读取或保存配置，请到温控页检查"
        "voltage" -> "未获取有效电压，请改用电流上限"
        "sensor" -> "未获取电池温度，请检查传感器"
        "restore" -> "原值恢复失败，请刷新后核对"
        "disabled" -> "请在 root 管理器启用 ChargeTune 模块并重启"
        else -> "无法读取模块，请检查 root 和模块版本后刷新"
    }
}

internal const val ECLIPSE_CONFLICT = "请先在「小米专属 · 定制温控」恢复官方模式，再启用自定义档"

/** The only commands accepted by ctl.sh. Values from editable fields never enter a shell as strings. */
internal sealed interface ModuleAction {
    data class Watts(val value: Int, val percent: Int? = null) : ModuleAction
    data class Current(val ma: Int) : ModuleAction
    data class Thermal(val mode: HeatMode, val values: Thresholds? = null) : ModuleAction
    data object Restore : ModuleAction
    data object Forget : ModuleAction
    data object CancelQueued : ModuleAction

    // A foreground probe may have been followed by a desktop or WebUI change.
    // Sensor samples and automatic warm/hot changes are not user edits.
    fun sameRequest(before: ModuleStatus?, now: ModuleStatus): Boolean {
        if (before == null || before.error != now.error) return false
        if (this is Thermal) {
            return before.thermal == now.thermal && before.thresholds == now.thresholds &&
                before.eclipse == now.eclipse && before.paused == now.paused
        }
        if (before.queueState != now.queueState || before.queuedText != now.queuedText ||
            before.queueError != now.queueError) return false
        if (this == CancelQueued) return true
        if (before.driver != now.driver || before.family != now.family || before.conflict != now.conflict ||
            before.mcaSteps != now.mcaSteps || before.instant != now.instant ||
            before.manual != now.manual || before.baseW != now.baseW ||
            before.baseMa != now.baseMa || before.basePct != now.basePct) return false
        if (this is Watts || this is Current) {
            if (before.deferPower != now.deferPower) return false
        }
        return before.thermal == now.thermal && before.thresholds == now.thresholds &&
            (before.stage != now.stage || (before.enabled == now.enabled && before.watts == now.watts &&
                before.percent == now.percent && before.ma == now.ma && before.mcaLevel == now.mcaLevel))
    }

    fun instantCommand(s: ModuleStatus): String {
        check(s.canInstant && (this is Watts || this is Current)) { "充电状态已变化，未提交" }
        return "now ${s.driver.name.lowercase()} ${command(s)}"
    }

    fun matchesPower(s: ModuleStatus): Boolean {
        if (!s.ok || s.conflict || !s.manual || !s.saved || !s.enabled) return false
        if (s.driver == ChargeDriver.VOTE) {
            val requested = when (this) {
                is Watts -> if (s.baseW == value) s.previewWattsMa(value) else null
                is Current -> ma.takeIf { it in s.minMa..s.maxMa && s.canSet }
                else -> null
            } ?: return false
            return s.baseMa == requested && s.voteState in setOf("active", "masked") &&
                s.voteSingle != null && s.voteSingle in 0..requested &&
                s.voteMulti != null && s.voteMulti in 0..requested &&
                s.ma == minOf(s.voteSingle, s.voteMulti)
        }
        return when (this) {
            is Watts -> s.baseW == value && (if (s.driver == ChargeDriver.OPLUS)
                s.basePct == percent && (s.watts ?: 0) in 1..value
                else s.currentControl && (s.baseMa ?: 0) in 1..s.maxMa &&
                    (s.ma ?: 0) in 1..(s.baseMa ?: 0))
            is Current -> s.currentControl && (s.baseMa ?: 0) in 1..ma &&
                (s.ma ?: 0) in 1..(s.baseMa ?: 0) &&
                (if (s.driver == ChargeDriver.MCA) s.mcaPreview(ma, true)?.second == s.baseMa else s.baseMa == ma)
            else -> false
        }
    }

    fun command(s: ModuleStatus): String {
        check(s.ok || (s.error == "conflict" && this == Forget) ||
            ((s.error == "backup" || s.error == "eclipse") && this is Thermal && mode == HeatMode.OFF)) { s.message }
        val unavailable = if (s.conflict) "系统已接管驱动，请先清除失效快照" else "当前驱动不支持此操作"
        val cmd = when (this) {
            CancelQueued -> {
                check(s.hasQueue) { "预约已变更，请查看当前目标" }
                "cancel"
            }
            is Watts -> {
                check(s.canSet) { unavailable }
                require(value in s.minW..s.maxW) { "功率已超出驱动当前范围，请刷新后重试" }
                if (s.driver == ChargeDriver.OPLUS) {
                    require(percent != null && percent in 1..100) { "慢充比例应为 1–100%" }
                    "watts $value $percent"
                } else {
                    require(percent == null) { unavailable }
                    "watts $value"
                }
            }
            is Current -> {
                check(s.canSet && s.currentControl) { unavailable }
                require(ma in s.minMa..s.maxMa) { "电流已超出驱动当前范围，请刷新后重试" }
                "current $ma"
            }
            Restore -> {
                check(!s.conflict && s.manual && s.saved) { unavailable }
                "restore"
            }
            Forget -> {
                check(s.conflict) { "快照仍然有效，无需清除" }
                "forget"
            }
            is Thermal -> {
                check(!mode.legacy) { "旧版预设仅供查看，请在自定义档应用参数" }
                if (mode != HeatMode.OFF) {
                    check(!s.eclipseActive && !s.paused) { ECLIPSE_CONFLICT }
                    check(s.canHeat) { "无法读取温度或缺少可用的自定义接口" }
                }
                if (mode == HeatMode.CUSTOM) {
                    require(values != null && values.valid) { "请检查温度和 CPU 比例范围" }
                    with(values) { "thermal custom $warm $hot $warmCpu $hotCpu" }
                } else "thermal ${mode.name.lowercase()}"
            }
        }
        return if ((this is Watts || this is Current) && s.deferPower) "queue $cmd" else cmd
    }
}

internal object ChargeModule {
    internal const val ROOT = "/data/adb/modules/chargetune"

    /** Only explicit, successful absence permits legacy direct driver writes. */
    @Synchronized
    fun probe(): ModuleStatus? = parse(Shell.exec(
        "if [ ! -x /data ]; then exit 1; " +
            "elif [ ! -e /data/adb ]; then echo ct_absent; " +
            "elif [ ! -x /data/adb ]; then exit 1; " +
            "elif [ ! -e /data/adb/modules ]; then echo ct_absent; " +
            "elif [ ! -x /data/adb/modules ]; then exit 1; " +
            "elif [ ! -e $ROOT ]; then echo ct_absent; " +
            "elif [ -e $ROOT/disable ] || [ -e $ROOT/remove ]; then echo ct_disabled; " +
            "else sh $ROOT/ctl.sh status; fi", 8
    ))

    @Synchronized
    fun apply(action: ModuleAction, status: ModuleStatus, immediate: Boolean = false): ModuleStatus {
        val args = if (immediate) action.instantCommand(status) else action.command(status)
        return parse(Shell.exec("sh $ROOT/ctl.sh $args", 20)) ?: ModuleStatus("io")
    }

    @Synchronized
    fun xiaomi(action: XiaomiAction, status: ModuleStatus): ModuleStatus {
        val command = action.command(status)
        val body = (action as? XiaomiAction.Edit)?.bytes
        val result = Shell.exec("sh $ROOT/ctl.sh xiaomi $command", 100, stdin = body, globalMount = true)
        val reply = parse(result) ?: error("无法确认温控状态，请重新读取")
        check(reply.ok) { reply.message }
        check(action.matches(reply)) { "温控回读与目标不符，请刷新检查" }
        return reply
    }

    fun parse(result: Shell.Result): ModuleStatus? {
        val text = result.out.trim()
        if (result.ok && text == "ct_absent") return null
        if (result.ok && text == "ct_disabled") return ModuleStatus("disabled")
        if (text.lineSequence().firstOrNull() != "ct=1") return ModuleStatus("io")
        val fields = mutableMapOf<String, String>()
        for (line in text.lineSequence()) {
            val key = line.substringBefore('=')
            if ('=' !in line || fields.put(key, line.substringAfter('=')) != null) return ModuleStatus("io")
        }
        fun number(key: String) = fields[key]?.toIntOrNull()
        fun flag(key: String) = fields[key] == "1"
        val driver = ChargeDriver.entries.find { it.name.lowercase() == fields["driver"] }
        val error = when {
            fields["error"]?.let { it.isNotBlank() && it != "none" } == true -> fields.getValue("error")
            !result.ok || !flag("ok") || driver == null -> "io"
            else -> "none"
        }
        val thermal = HeatMode.entries.find { it.name.lowercase() == fields["thermal"] }
        val settings = Thresholds(number("warm") ?: 0, number("hot") ?: 0,
            number("warm_cpu") ?: 0, number("hot_cpu") ?: 0)
        val steps = fields["mca_steps"]?.split(',')?.map { it.toIntOrNull() ?: 0 }
            ?.takeIf { values -> values.size in 2..32 && values.all { it in 1..30000 } && values.first() > values.last() &&
                values.zipWithNext().all { (a, b) -> a >= b } } ?: emptyList()
        return ModuleStatus(
            error, driver ?: ChargeDriver.NONE, enabled = flag("enabled"),
            watts = number("watts"), ma = number("ma"), percent = number("percent"),
            maxW = (number("max_w") ?: if (driver == ChargeDriver.OPLUS) 120 else 0).coerceIn(0,120),
            maxMa = (number("max_ma") ?: 0).coerceIn(0, if (driver == ChargeDriver.QTI) 3000 else 30000),
            minMa = (number("min_ma") ?: 1).coerceIn(1,30000),
            minW = (number("min_w") ?: 1).coerceIn(1,120),
            voltageUv = number("uv")?.takeIf { it in 1_000_000..20_000_000 },
            mcaSteps = steps,
            mcaCount = number("mca_count")?.takeIf { it in 0..32 },
            sicReason = fields["sic_reason"], voteReason = fields["vote_reason"],
            voteSingle = number("vote_single")?.takeIf { it in 0..30000 },
            voteMulti = number("vote_multi")?.takeIf { it in 0..30000 },
            voteState = fields["vote_state"],
            mcaReason = fields["mca_reason"], mcaSource = fields["mca_source"], instant = flag("instant"),
            xiaomi = fields["xiaomi"]?.takeIf { it == "builtin" || it == "external" } ?: "none",
            xiaomiSlot = fields["xiaomi_slot"]?.takeIf { it == "A" || it == "B" },
            xiaomiLock = flag("xiaomi_lock"),
            xiaomiError = fields["xiaomi_error"] ?: "none",
            chargeStatus = fields["status"] ?: "Unknown",
            queueState = fields["queue"]?.takeIf { it in listOf("idle", "pending", "failed") }.orEmpty(),
            queueError = fields["queue_error"] ?: "invalid",
            queueAmount = number("queue_amount")?.takeIf {
                fields["queue"] == "pending" && when (fields["queue_kind"]) {
                    "watts" -> it in 1..120
                    "current" -> it in 1..30000
                    else -> false
                }
            },
            queuePercent = number("queue_pct")?.takeIf { it in 1..100 && fields["queue_kind"] == "watts" },
            queueCurrent = fields["queue_kind"] == "current",
            saved = flag("saved"), conflict = flag("conflict") || error == "conflict",
            manual = flag("manual"), baseW = number("base_w"), baseMa = number("base_ma"),
            basePct = number("base_pct"), temperature = number("temp")?.takeIf { it in -500..1000 }?.div(10f),
            thermal = thermal, thresholds = settings.takeIf { it.valid } ?: thermal?.defaults,
            stage = fields["stage"].orEmpty(), cpus = (number("cpus") ?: 0).coerceAtLeast(0),
            worker = flag("worker"), thermError = fields["therm_error"].orEmpty(),
            family = fields["family"]?.takeIf { it == "k90" || it == "k90ultra" },
            mcaMa = number("mca_ma")?.takeIf { it in 0..60000 },
            mcaLevel = number("mca_level")?.takeIf { it in 0..255 },
            eclipse = when (val mode = fields["eclipse"] ?: "none") {
                "none", "official", "cool", "pro", "extreme", "danger" -> mode
                else -> "unknown"
            },
            paused = flag("paused"),
            hasEclipseGuard = "eclipse" in fields && fields["paused"] in listOf("0", "1"),
        )
    }
}
