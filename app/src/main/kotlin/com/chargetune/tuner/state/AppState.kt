package com.chargetune.tuner.state

import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import com.chargetune.tuner.core.Change
import com.chargetune.tuner.core.BaaInfo
import com.chargetune.tuner.core.BatteryDetails
import com.chargetune.tuner.core.BatteryPoint
import com.chargetune.tuner.core.ChargeScene
import com.chargetune.tuner.core.ChargeModule
import com.chargetune.tuner.core.ChargeDriver
import com.chargetune.tuner.core.ECLIPSE_CONFLICT
import com.chargetune.tuner.core.HeatMode
import com.chargetune.tuner.core.ModuleStatus
import com.chargetune.tuner.core.ModuleAction
import com.chargetune.tuner.core.GaugeEditor
import com.chargetune.tuner.core.GaugeReading
import com.chargetune.tuner.core.GaugeReport
import com.chargetune.tuner.core.GaugeUnchanged
import com.chargetune.tuner.core.RootGaugeIo
import com.chargetune.tuner.core.ChargeEditor
import com.chargetune.tuner.core.ChargeImage
import com.chargetune.tuner.core.ChargeProfile
import com.chargetune.tuner.core.DeviceTree
import com.chargetune.tuner.core.Dtbo
import com.chargetune.tuner.core.Engine
import com.chargetune.tuner.core.EngineParse
import com.chargetune.tuner.core.ImageInfo
import com.chargetune.tuner.core.ImageExport
import com.chargetune.tuner.core.Integrity
import com.chargetune.tuner.core.OplusCharge
import com.chargetune.tuner.core.QtiCharge
import com.chargetune.tuner.core.QtiLimit
import com.chargetune.tuner.core.Shell
import com.chargetune.tuner.core.SlowCharge
import com.chargetune.tuner.core.Thermal
import com.chargetune.tuner.core.XiaomiAction
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.time.LocalTime

/**
 * 构造原生引擎 `patch` 子命令参数列表（纯逻辑，便于单元测试与共享）。
 *
 * 严格保持与原版 ChargeTune 一致的参数顺序和选项格式：
 * `patch <imgPath> <outPath> [--power N] [--hot N] [--derate C] [--voltage MV] [--thermal-off] [--third-pps] [--ovp on|off] [--dry]`
 */
fun buildPatchArgs(
    imgPath: String,
    outPath: String,
    powerW: String,
    hotPowerW: String,
    derateC: String,
    voltageMv: String,
    thermalOff: Boolean,
    thirdPps: Boolean,
    ovpMode: Int,
    dry: Boolean,
): List<String> {
    val args = mutableListOf("patch", imgPath, outPath)
    powerW.trim().toIntOrNull()?.let { args.addAll(listOf("--power", it.toString())) }
    hotPowerW.trim().toIntOrNull()?.let { args.addAll(listOf("--hot", it.toString())) }
    derateC.trim().toIntOrNull()?.let { args.addAll(listOf("--derate", it.toString())) }
    voltageMv.trim().toIntOrNull()?.let { args.addAll(listOf("--voltage", it.toString())) }
    if (thermalOff) args.add("--thermal-off")
    if (thirdPps) args.add("--third-pps")
    when (ovpMode) {
        1 -> args.addAll(listOf("--ovp", "on"))
        2 -> args.addAll(listOf("--ovp", "off"))
    }
    if (dry) args.add("--dry")
    return args
}

/**
 * ChargeTune 全局应用状态控制器。
 *
 * 管理 Root 权限状态、DTBO 分区读取/备份/预览/生成/刷入/回滚、
 * 小米温控模块模式切换/加锁/配置加解密编辑，以及 Miuix 液态玻璃与外观偏好配置。
 */
class AppState(
    private val ctx: Context,
    private val scope: CoroutineScope,
) {
    private val prefs = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    internal val samples = mutableStateListOf<BatteryPoint>()
    internal var details by mutableStateOf(BatteryDetails())
        private set
    internal var externalBaa by mutableStateOf<BaaInfo?>(null)
        private set
    internal var gaugeReport by mutableStateOf(GaugeReport())
        private set
    internal val gauges get() = gaugeReport.readings
    internal var scene by mutableStateOf(ChargeScene(false, false))
        private set
    var warnAt by mutableIntStateOf(prefs.getInt("warnAt", 42).coerceIn(35, 52))
        private set
    var nightStart by mutableIntStateOf(prefs.getInt("nightStart", 23))
        private set
    var nightEnd by mutableIntStateOf(prefs.getInt("nightEnd", 7))
        private set

    fun updateScene(temp: Int = warnAt, start: Int = nightStart, end: Int = nightEnd) {
        warnAt = temp.coerceIn(35, 52)
        nightStart = Math.floorMod(start, 24)
        nightEnd = Math.floorMod(end, 24)
        prefs.edit {
            putInt("warnAt", warnAt)
            putInt("nightStart", nightStart)
            putInt("nightEnd", nightEnd)
        }
        updateReading()
    }

    private fun updateReading() {
        val updated = ChargeScene.evaluate(samples.lastOrNull()?.temperature, scene.warning, warnAt,
            LocalTime.now().hour, nightStart, nightEnd)
        if (!scene.warning && updated.warning) showToast("电池温度已达到 $warnAt°C 提醒线", true)
        scene = updated
    }

    suspend fun monitor() {
        while (true) {
            val point = withContext(Dispatchers.IO) { runCatching { BatteryPoint.sample(ctx) }.getOrNull() }
            if (point != null) {
                if (samples.size >= 900) samples.removeAt(0)
                samples.add(point)
                updateReading()
            }
            delay(2000)
        }
    }

    fun exportSession(uri: Uri) {
        val snapshot = samples.toList()
        run("导出充电记录") {
            val out = ctx.contentResolver.openOutputStream(uri, "wt") ?: error("无法创建文件")
            out.bufferedWriter(Charsets.UTF_8).use { writer ->
                writer.append('\uFEFF').appendLine(BatteryPoint.CSV_HEADER)
                snapshot.forEach { writer.appendLine(it.csv()) }
            }
            showToast("已导出 ${snapshot.size} 条记录")
        }
    }

    fun readBaa(uri: Uri) {
        run("识别电池策略") {
            val bytes = ctx.contentResolver.openInputStream(uri)?.use { it.readNBytes(1048577) } ?: error("无法打开文件")
            require(bytes.size <= 1048576) { "策略文件不能超过 1 MiB" }
            externalBaa = BaaInfo.parse(String(bytes, Charsets.UTF_8))
        }
    }

    private fun gaugeKey(reading: GaugeReading) = "gauge_${Build.DEVICE}_${reading.port.name}"
    private var gaugeBackups by mutableStateOf<Map<String, Int>>(emptyMap())
    internal fun gaugeBaseline(reading: GaugeReading): Int? = gaugeBackups[gaugeKey(reading)]

    private fun readBatteryDetails() {
        val probe = if (rooted) runCatching { BatteryDetails.probe() }.getOrNull() else null
        details = probe ?: BatteryDetails()
        gaugeReport = if (rooted) runCatching { RootGaugeIo.probe() }.getOrDefault(GaugeReport()) else GaugeReport()
        gaugeBackups = gauges.mapNotNull { gauge ->
            val key = gaugeKey(gauge)
            prefs.getInt(key, Int.MIN_VALUE).takeUnless { it == Int.MIN_VALUE }?.let { key to it }
        }.toMap()
    }

    @Suppress("UseKtx") // commit() must succeed on the IO dispatcher before a device write.
    internal fun editGauge(reading: GaugeReading, text: String, restore: Boolean) {
        run("写入并核对电量计") {
            check(rooted && reading in gauges) { "请先刷新设备状态" }
            val key = gaugeKey(reading)
            val saved = gaugeBaseline(reading)
            try {
                val result = GaugeEditor().apply(reading, text, saved, restore) { original ->
                    check(prefs.edit().putInt(key, original).commit()) { "保存备份失败，已取消写入" }
                }
                if (restore) prefs.edit { remove(key) }
                showToast("已核对显示值 ${result.value}${if (result.port.cycle) " 次" else " mAh"}")
            } catch (e: GaugeUnchanged) {
                if (saved == null) prefs.edit { remove(key) }
                throw e
            } finally {
                readBatteryDetails()
            }
        }
    }

    // --- Root 与设备信息 ---
    var rooted by mutableStateOf(false)
        private set
    var rootError by mutableStateOf<String?>(null)
        private set

    // --- 全局执行进度与提示条 ---
    var busy by mutableStateOf(false)
        private set
    var busyText by mutableStateOf("")
        private set
    var toast by mutableStateOf<String?>(null)
        private set
    var toastError by mutableStateOf(false)
        private set
    private var toastJob: Job? = null

    // --- DTBO 分区与备份状态 ---
    var deviceInfo by mutableStateOf("")
        private set
    var activeSlot by mutableStateOf("")
        private set
    var slots by mutableStateOf<List<Dtbo.Slot>>(emptyList())
        private set
    var backup by mutableStateOf<Dtbo.BackupInfo?>(null)
        private set
    var imageInfo by mutableStateOf<ImageInfo?>(null)
        private set
    var imgPath by mutableStateOf("")
        private set
    internal var chargeImage by mutableStateOf<ChargeImage?>(null)
        private set
    internal var profile by mutableStateOf<ChargeProfile?>(null)
        private set
    internal var targets by mutableStateOf<Map<String, String>>(emptyMap())
        private set
    private var importedUri: Uri? = null
    private var sourceBackup by mutableStateOf<Dtbo.BackupInfo?>(null)
    private var projectId: String? = null
    val imported get() = imgPath.isNotEmpty() && sourceBackup == null
    val hasSlot get() = rooted && slots.any { it.name == "dtbo_$activeSlot" && it.size > 0 }
    val canWriteSource: Boolean get() {
        val source = sourceBackup ?: return false
        if (!hasSlot || source.device != "/dev/block/by-name/dtbo_$activeSlot") return false
        if (source.buildKey == null) return false
        val image = chargeImage ?: return false
        if (profile?.id == "warsaw" && !Build.MODEL.equals("M332BF", true)) return false
        return source.sha256 == image.sha && image.permitsFlash(profile ?: return false, Build.DEVICE)
    }

    internal var live by mutableStateOf<ModuleStatus?>(null)
        private set
    internal var slowCharge by mutableStateOf<SlowCharge?>(null)
        private set
    internal var slowRestore by mutableStateOf<SlowCharge?>(null)
        private set
    internal var qtiLimit by mutableStateOf<QtiLimit?>(null)
        private set
    internal var qtiRestore by mutableStateOf<QtiLimit?>(null)
        private set
    val oplusDevice get() = live?.driver == ChargeDriver.OPLUS || slowCharge != null ||
        listOf(Build.BRAND, Build.MANUFACTURER).any { it.lowercase() in setOf("oppo", "realme", "oneplus", "oplus") }
    val xiaomiDevice get() = Thermal.isXiaomi(Build.BRAND, Build.MANUFACTURER, oplusDevice)

    // --- 充电调校目标参数 ---
    var powerW by mutableStateOf("")
    var hotPowerW by mutableStateOf("")
    var derateC by mutableStateOf("45")
    var voltageMv by mutableStateOf("")
    var thermalOff by mutableStateOf(false)
    var thirdPps by mutableStateOf(false)
    var ovpMode by mutableIntStateOf(0) // 0=保留, 1=开启, 2=去除

    // --- 变更计划与输出镜像 ---
    val changes = mutableStateListOf<Change>()
    private var outputPath by mutableStateOf<String?>(null)
    private var outputArgs by mutableStateOf<List<String>?>(null)
    val patchedPath get() = outputPath?.takeIf { outputArgs == null || outputArgs == buildArgs(false, it) }
    var patchedSha by mutableStateOf<String?>(null)
        private set
    var patchedAvb by mutableStateOf<Boolean?>(null)
        private set

    // --- 温控模块状态 ---
    var thermalMode by mutableStateOf("")
        private set
    var thermalLocked by mutableStateOf(false)
        private set
    var modulePath by mutableStateOf<String?>(null)
        private set
    var confFiles by mutableStateOf<List<Thermal.ConfFile>>(emptyList())
        private set
    private var thermalSlot: String? = null
    private var thermalNotice: String? = null
    private var editingSource: Thermal.Opened? = null
    var editingConf by mutableStateOf<String?>(null)
        private set
    var editingText by mutableStateOf("")
    var thermalError by mutableStateOf<String?>(null)
        private set
    var thermalDebug by mutableStateOf("")
        private set

    // --- 外观与 Miuix 液态玻璃偏好 ---
    var colorMode by mutableIntStateOf(prefs.getInt(KEY_COLOR_MODE, 6).coerceIn(0, 8))
        private set
    var enableGlass by mutableStateOf(prefs.getBoolean(KEY_ENABLE_GLASS, true))
        private set
    var floatingBarStyle by mutableIntStateOf(prefs.getInt(KEY_FLOATING_BAR_STYLE, 0))
        private set
    var enableSquircle by mutableStateOf(prefs.getBoolean(KEY_ENABLE_SQUIRCLE, true))
        private set

    internal var homeOrder by mutableStateOf(com.chargetune.tuner.core.Dashboard.order(prefs.getString("homeOrder", null)))
        private set
    internal var reduceMotion by mutableStateOf(prefs.getBoolean("reduceMotion", false))
        private set

    internal fun saveHomeOrder(order: List<String>) {
        homeOrder = com.chargetune.tuner.core.Dashboard.order(order.joinToString(","))
        prefs.edit { putString("homeOrder", homeOrder.joinToString(",")) }
    }

    internal fun setMotionReduced(reduce: Boolean) {
        reduceMotion = reduce
        prefs.edit { putBoolean("reduceMotion", reduce) }
    }

    fun updateColorMode(mode: Int) {
        colorMode = mode
        prefs.edit { putInt(KEY_COLOR_MODE, mode) }
    }

    fun updateEnableGlass(enabled: Boolean) {
        enableGlass = enabled
        prefs.edit { putBoolean(KEY_ENABLE_GLASS, enabled) }
    }

    fun updateFloatingBarStyle(style: Int) {
        floatingBarStyle = style
        prefs.edit { putInt(KEY_FLOATING_BAR_STYLE, style) }
    }

    fun updateEnableSquircle(enabled: Boolean) {
        enableSquircle = enabled
        prefs.edit { putBoolean(KEY_ENABLE_SQUIRCLE, enabled) }
    }

    /**
     * 更新正在编辑的配置文本草稿（兼容底部编辑弹窗输入）。
     */
    fun updateEditingText(text: String) {
        editingText = text
    }

    /**
     * 关闭温控配置编辑器并清空草稿状态。
     */
    fun closeEditor() {
        editingSource = null
        editingConf = null
        editingText = ""
    }

    /**
     * 立即关闭当前悬浮提示条。
     */
    fun clearToast() {
        toastJob?.cancel()
        toastJob = null
        toast = null
    }

    /**
     * 显示自动消失的悬浮状态提示。
     */
    fun showToast(message: String, error: Boolean = false) {
        toast = message
        toastError = error
        toastJob?.cancel()
        toastJob = scope.launch {
            delay(3500)
            toast = null
        }
    }

    private fun checkRoot() {
        val r = Shell.requestRoot()
        rooted = r.ok && r.out.trim() == "0"
        rootError = Shell.lastError
    }

    private fun dbg(msg: String) {
        try {
            val baseDir = ctx.getExternalFilesDir(null) ?: ctx.filesDir
            val logFile = File(baseDir, "thermal_debug.log")
            logFile.appendText("${System.currentTimeMillis()} $msg\n", Charsets.UTF_8)
        } catch (_: Throwable) {
            // 忽略调试日志写入异常，避免影响主流程
        }
    }

    private fun run(text: String, block: suspend () -> Unit) {
        if (busy) return
        busy = true
        busyText = text
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    block()
                }
            } catch (e: Throwable) {
                showToast(e.message ?: "操作失败", error = true)
            } finally {
                busy = false
                busyText = ""
            }
        }
    }

    private fun refreshEnvironment() {
        checkRoot()
        live = if (rooted) ChargeModule.probe() else null
        readBatteryDetails()
        slowCharge = if (rooted && live == null) OplusCharge.read() else null
        updateEclipse(live)
        val qtiDevice = Build.DEVICE.lowercase() in setOf("nuwa", "odin", "annibale") ||
            (Build.DEVICE.equals("warsaw", true) && Build.MODEL.equals("M332BF", true))
        qtiLimit = if (rooted && live == null && qtiDevice) QtiCharge.read() else null
        val lastLimit = QtiLimit.parse(prefs.getString(KEY_QTI_LAST, "").orEmpty())
        qtiRestore = if (lastLimit != null && lastLimit == qtiLimit) {
            QtiLimit.parse(prefs.getString(KEY_QTI_ORIGINAL, "").orEmpty())
        } else null
        val last = SlowCharge.parse(prefs.getString(KEY_SLOW_LAST, "").orEmpty())
        slowRestore = if (last != null && last == slowCharge) {
            SlowCharge.parse(prefs.getString(KEY_SLOW_ORIGINAL, "").orEmpty())
        } else null
        if (!rooted) {
            activeSlot = ""
            slots = emptyList()
            return
        }
        deviceInfo = Dtbo.deviceInfo()
        projectId = if (oplusDevice) Dtbo.projectId() else null
        activeSlot = Dtbo.activeSlot()
        slots = Dtbo.listSlots()
        backup = if (hasSlot) runCatching { Dtbo.factoryBackup(activeSlot) }.getOrNull() else null
    }

    fun init() = run("检测环境") { refreshEnvironment() }

    /** Poll only while the Activity is visible. Never replace the result of a later manual action. */
    internal suspend fun pollModule() {
        while (true) {
            val previous = live
            if (previous != null && rooted && !busy) {
                val latest = withContext(Dispatchers.IO) { ChargeModule.probe() }
                if (!busy && previous === live && latest?.error != "busy") {
                    live = latest ?: ModuleStatus("io")
                    if (latest?.ok == true && editingConf == null && xiaomiDevice &&
                        (latest.builtin != (modulePath != null) || latest.builtin &&
                            (latest.xiaomiSlot != thermalSlot || latest.eclipse != thermalMode ||
                                latest.xiaomiLock != thermalLocked || latest.xiaomiNote != thermalNotice))) {
                        val listing = if (latest.builtin) withContext(Dispatchers.IO) {
                            runCatching { Thermal.listConfFiles(latest) }
                        } else null
                        if (!busy && latest === live && editingConf == null) updateEclipse(latest, listing)
                    }
                }
            }
            delay(4000)
        }
    }

    internal fun applyModule(action: ModuleAction, gesture: ModuleStatus? = null) {
        val previous = gesture ?: live
        run(if (gesture != null) "调节中…" else "正在应用…") {
            check(rooted) { "需要 root" }
            val latest = ChargeModule.probe() ?: error("模块已移除，请刷新环境")
            live = latest
            check(action.sameRequest(previous, latest) && (gesture == null || gesture.canInstant && latest.canInstant)) {
                "充电状态、预约或档位已变化，请核对后再试"
            }
            if (action is ModuleAction.Thermal) {
                if (action.mode != HeatMode.OFF && latest.ok && !latest.hasEclipseGuard && xiaomiDevice) {
                    check(!Thermal.legacyEclipseActive()) { ECLIPSE_CONFLICT }
                }
            }
            val reply = ChargeModule.apply(action, latest, gesture != null)
            if (!reply.ok) {
                live = ChargeModule.probe() ?: reply
                error(reply.message)
            }
            live = reply
            if (action is ModuleAction.Thermal) {
                check(reply.thermal == action.mode) { "模块回读模式与目标不同，请重新检测" }
                reply.thermalIssue?.let { error(it) }
                check(!reply.workerStopped) { "模式已保存，后台服务未运行，请重新应用或关闭自定义档" }
            }
            showToast(when (action) {
                ModuleAction.CancelQueued -> "已取消预约"
                ModuleAction.Forget -> "已清除失效快照，未改写驱动"
                ModuleAction.Restore -> "已恢复原设置"
                is ModuleAction.Thermal -> "自定义档已更新"
                else -> if (latest.deferPower) {
                    val confirmed = when (action) {
                        is ModuleAction.Current -> reply.queueCurrent && reply.queueAmount == action.ma
                        is ModuleAction.Watts -> !reply.queueCurrent && reply.queueAmount == action.value &&
                            reply.queuePercent == action.percent
                    }
                    check(reply.queueState == "pending" && reply.worker && confirmed) { "未确认后台预约，请核对当前状态" }
                    "已预约 ${reply.queuedText.orEmpty()}，下次充电生效"
                } else {
                    check(if (latest.instant) latest.driver == reply.driver && action.matchesPower(reply)
                        else reply.manual && !reply.conflict) { "未确认目标，请核对驱动读数" }
                    val goal = if (action is ModuleAction.Watts) "${action.value} W"
                        else "${(action as ModuleAction.Current).ma} mA"
                    if (reply.thermal != HeatMode.OFF && reply.stage in setOf("warm","hot","sensor"))
                        "目标 $goal · 温控中"
                    else if (reply.driver == ChargeDriver.VOTE && reply.voteState == "masked")
                        "目标 $goal · 另有限流，快充票未独立确认"
                    else if (action is ModuleAction.Watts && reply.exceedsCeiling(action.value))
                        "目标 $goal · 当前上限 ${reply.estimateLimit(reply.ma)}"
                    else "已设置 $goal"
                }
            })
        }
    }

    /** A module installed since the last refresh takes precedence over the direct driver tools. */
    private fun checkDirectControl() {
        check(rooted) { "需要 root" }
        val status = ChargeModule.probe() ?: return
        live = status
        slowCharge = null
        qtiLimit = null
        error(if (status.ok) "请通过 ChargeTune 模块调节" else status.message)
    }

    fun copyDiagnostics() {
        val report = buildString {
            appendLine("ChargeTune ${com.chargetune.tuner.BuildConfig.VERSION_NAME}")
            appendLine("${Build.MODEL} · ${Build.DEVICE} · Android ${Build.VERSION.RELEASE}")
            appendLine("root ${if (rooted) "已授权" else "未授权"}")
            if (rooted) {
                val module = live
                if (module != null) {
                    appendLine("ChargeTune ${module.driver} · ${module.error} · 冲突 ${module.conflict}")
                    val count = module.mcaCount ?: module.mcaSteps.size.takeIf { it > 0 }
                    val table = if (module.mcaReason == "flat") "快充列同值" else module.mcaReason ?: "—"
                    appendLine("MCA ${module.mcaSource ?: "—"} · $table · ${count ?: "未知"} 行 · 即调 ${module.canInstant}")
                    appendLine("直接电流 ${module.sicReason ?: "未知"} · 快充投票 ${module.voteReason ?: "未知"}")
                    if (module.voteReason == "ready") {
                        appendLine("单泵 ${module.voteSingle} mA · 多泵 ${module.voteMulti} mA · ${module.voteState}")
                    }
                    appendLine("功率预约  ${module.queueState.ifEmpty { "旧版" }}  ${module.queuedText.orEmpty()}  ${module.queueError}")
                    appendLine("自定义档 ${module.thermal?.label ?: "—"} · ${module.stage} · CPU ${module.cpus} 簇")
                    if (xiaomiDevice) appendLine("小米专属 · 定制温控 ${module.xiaomi} / ${module.eclipse} · ${module.xiaomiError} · 自定义档暂停 ${module.paused}")
                } else appendLine("高通限流 ${qtiLimit != null} · OPlus 慢充 ${slowCharge != null}")
                if (gaugeReport.reasons.isEmpty()) appendLine("电量计检测未完成")
                for ((port, reason) in gaugeReport.reasons) appendLine("${port.name}  $reason")
                if (details.modules.isNotEmpty()) appendLine("可能冲突  ${details.modules.joinToString()}")
            }
        }
        val clipboard = ctx.getSystemService(android.content.ClipboardManager::class.java)
        if (clipboard == null) showToast("剪贴板不可用", true)
        else clipboard.setPrimaryClip(android.content.ClipData.newPlainText("ChargeTune", report))
    }

    fun requestRoot() {
        run("请求 root 授权") {
            refreshEnvironment()
            if (rooted) showToast("root 已授权") else showToast(rootError ?: "未获得 root 授权", error = true)
        }
    }

    fun applyQtiLimit(text: String, restore: Boolean = false) {
        run("设置系统限流") {
            checkDirectControl()
            val current = qtiLimit ?: error("未检测到可读写的系统限流接口")
            val original = qtiRestore ?: current
            val target = if (restore) qtiRestore ?: error("未保存限流设置") else original.limitTo(text)
            try {
                qtiLimit = QtiCharge.write(current, target)
                qtiRestore = if (restore) null else original
                prefs.edit {
                    putString(KEY_QTI_ORIGINAL, qtiRestore?.saved)
                    putString(KEY_QTI_LAST, if (restore) null else target.saved)
                }
                showToast("已读回系统限流设置，${target.label}")
            } catch (e: Exception) {
                qtiLimit = QtiCharge.read()
                if (qtiLimit != current) qtiRestore = null
                throw e
            }
        }
    }

    fun applySlowCharge(percent: String, watts: String, restore: Boolean = false) {
        run("设置系统慢充") {
            checkDirectControl()
            val current = slowCharge ?: error("未检测到可读写的系统慢充接口")
            val next = if (restore) slowRestore ?: error("未保存慢充设置") else SlowCharge.target(percent, watts)
            if (current == next && !restore) error("当前已经是该设置")
            val original = slowRestore ?: current.restoreAfter(next)
            try {
                slowCharge = OplusCharge.write(current, next)
                slowRestore = if (restore) null else original
                showToast("已读回系统设置，${next.label}")
            } catch (e: Exception) {
                slowCharge = OplusCharge.read()
                if (slowCharge != current) slowRestore = if (slowCharge == next && !restore) original else null
                throw e
            } finally {
                if (slowCharge == next) prefs.edit {
                    putString(KEY_SLOW_ORIGINAL, slowRestore?.command)
                    putString(KEY_SLOW_LAST, if (restore) null else next.command)
                }
            }
        }
    }

    private fun clearOutput() {
        outputPath = null
        outputArgs = null
        patchedSha = null
        patchedAvb = null
        changes.clear()
    }

    private fun clearImage() {
        clearOutput()
        imgPath = ""
        imageInfo = null
        chargeImage = null
        sourceBackup = null
        importedUri = null
        profile = null
        targets = emptyMap()
        powerW = ""
        hotPowerW = ""
        derateC = "45"
        voltageMv = ""
        thermalOff = false
        thirdPps = false
        ovpMode = 0
    }

    private fun inspect(file: File, source: Dtbo.BackupInfo?) {
        val data = file.readBytes()
        val image = ChargeImage.inspect(data)
        if (source != null) check((image?.sha ?: Shell.sha256(data)) == source.sha256) { "源镜像与备份不一致" }
        if (image == null) {
            val info = EngineParse.imageInfo(Engine.run(ctx, "inspect", file.absolutePath))
            imageInfo = info
            thermalOff = info.thermalDisabled
            voltageMv = info.maxVbatMv?.toString().orEmpty()
        } else {
            chargeImage = image
            profile = image.profiles.firstOrNull { it.id == projectId } ?: image.profiles.first()
        }
        sourceBackup = source
        imgPath = file.absolutePath
    }

    fun selectProfile(id: String) {
        if (busy || profile?.id == id) return
        val selected = chargeImage?.profiles?.singleOrNull { it.id == id } ?: return
        clearOutput()
        targets = emptyMap()
        profile = selected
    }

    /** The original Rust engine remains an explicit, separate workflow for known MCA images. */
    internal fun selectMcaEditor(legacy: Boolean) {
        if (busy || profile?.mca == null || legacy == (imageInfo != null)) return
        if (!legacy) {
            clearOutput()
            imageInfo = null
            return
        }
        run("读取原版 MCA 参数") {
            val image = requireNotNull(chargeImage)
            check(!image.payloadOnly && profile?.mca?.shared == false) { "共用或带签名的镜像只能使用专用调校" }
            check(Shell.sha256(File(imgPath).readBytes()) == image.sha) { "源镜像已变化，请重新读取" }
            val info = EngineParse.imageInfo(Engine.run(ctx, "inspect", imgPath))
            check(info.hasQuickCharge) { "原版引擎未识别 quick_charge，请使用专用调校" }
            clearOutput()
            thermalOff = info.thermalDisabled
            voltageMv = info.maxVbatMv?.toString().orEmpty()
            imageInfo = info
        }
    }

    internal fun setMcaTargets(input: Map<String, String>) {
        if (busy || profile?.mca == null || imageInfo != null) return
        clearOutput()
        targets = input
    }

    fun setTarget(key: String, text: String) {
        if (busy || text == targets[key].orEmpty()) return
        clearOutput()
        targets = targets + (key to text)
    }

    fun backupAndLoad() {
        run("备份分区") {
            clearImage()
            check(hasSlot) { "未识别当前 DTBO 槽位" }
            val info = Dtbo.readAndBackup(activeSlot) { busyText = it }
            backup = Dtbo.factoryBackup(activeSlot)
            val stock = File(ctx.filesDir, "dtbo_${activeSlot}_stock.img")
            stock.writeBytes(Shell.readFileBytes(info.path))
            busyText = "核对备份并识别机型"
            inspect(stock, info)
            showToast(if (info.buildKey == null) "已备份。固件或历史读数无法核对，仅可导出"
                else "已备份并读取 dtbo_$activeSlot")
        }
    }

    fun importImage(uri: Uri) {
        run("解析本地镜像") {
            clearImage()
            val file = File(ctx.cacheDir, "imported_dtbo.img")
            val input = ctx.contentResolver.openInputStream(uri) ?: error("无法打开镜像")
            input.use {
                file.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var size = 0
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        size += n
                        require(size <= DeviceTree.MAX_BYTES) { "镜像超过 64 MiB" }
                        output.write(buffer, 0, n)
                    }
                }
            }
            inspect(file, null)
            importedUri = uri
            showToast("已导入，仅供离线编辑")
        }
    }

    val exportName: String get() {
        val id = profile?.id ?: "mca"
        return when {
            chargeImage?.payloadOnly == true -> "dtbo_${id}_需重签.bin"
            chargeImage?.integrity?.kind == Integrity.MISMATCH -> "dtbo_${id}_仅供分析.img"
            else -> "dtbo_${id}_patched.img"
        }
    }

    fun exportImage(uri: Uri) {
        run("导出修改结果") {
            val file = File(patchedPath ?: error("请重新生成镜像"))
            check(uri != importedUri) { "请另存为新文件，保留原始镜像" }
            val resolver = ctx.contentResolver
            val existing = resolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { c ->
                val column = c.getColumnIndex(OpenableColumns.SIZE)
                if (column >= 0 && c.moveToFirst() && !c.isNull(column)) c.getLong(column) else null
            }
            val size = ImageExport.save(file, checkNotNull(patchedSha), existing,
                openWrite = { resolver.openOutputStream(uri, "wt") },
                openRead = { resolver.openInputStream(uri) })
            showToast("已导出并回读校验 $size 字节")
        }
    }

    private fun buildArgs(dry: Boolean, outPath: String): List<String> = buildPatchArgs(
        imgPath = imgPath,
        outPath = outPath,
        powerW = powerW,
        hotPowerW = hotPowerW,
        derateC = derateC,
        voltageMv = voltageMv,
        thermalOff = thermalOff,
        thirdPps = thirdPps,
        ovpMode = ovpMode,
        dry = dry,
    )

    fun preview() = patch(dry = true)

    fun generate() = patch(dry = false)

    private fun patch(dry: Boolean) {
        run(if (dry) "预览改动" else "生成并校验") {
            clearOutput()
            check(imgPath.isNotBlank()) { "请先导入或备份镜像" }
            val out = File(ctx.cacheDir, "dtbo_patched.img")
            val image = chargeImage?.takeIf { imageInfo == null }
            if (image != null) {
                val selected = profile ?: error("未选择机型")
                val input = targets
                val plan = ChargeEditor.plan(selected, input)
                if (!dry) {
                    val data = ChargeEditor.generate(File(imgPath).readBytes(), image, selected, input)
                    out.writeBytes(data)
                    patchedSha = Shell.sha256(data)
                    patchedAvb = if (image.payloadOnly || image.bareMca) null else true
                }
                changes.addAll(plan.map { it.change })
            } else {
                check(imageInfo?.hasQuickCharge == true) { "未找到支持的充电策略" }
                if (!dry && out.exists()) check(out.delete()) { "无法更新输出文件" }
                val args = buildArgs(dry, out.absolutePath)
                val res = EngineParse.result(Engine.run(ctx, *args.toTypedArray()))
                check(res.ok) { res.message.ifBlank { "引擎处理失败" } }
                check(res.changes.isNotEmpty()) { "没有产生变更" }
                if (!dry) {
                    check(Shell.sha256(out.readBytes()) == res.sha256) { "引擎输出校验失败" }
                    patchedSha = res.sha256
                    patchedAvb = res.avbVerified
                    outputArgs = args
                }
                changes.addAll(res.changes)
            }
            if (!dry) outputPath = out.absolutePath
            showToast(when {
                dry -> "共 ${changes.size} 项改动"
                image?.bareMca == true -> "已生成无 AVB 的镜像，仅供导出"
                image?.payloadOnly == true -> "已生成未签名载荷，仅供导出"
                patchedAvb == true -> "已生成并核对 AVB 摘要"
                else -> "输出未通过 AVB 校验，仅供导出"
            })
        }
    }

    fun flash() {
        run("刷入分区") {
            check(canWriteSource && patchedAvb == true) { "仅可写入从本机当前槽位备份并校验通过的镜像" }
            val path = patchedPath ?: error("请重新生成镜像")
            val sha = patchedSha ?: error("缺少镜像哈希")
            Dtbo.flash(activeSlot, path, sha, checkNotNull(sourceBackup)) { busyText = it }
            clearImage()
            backup = Dtbo.factoryBackup(activeSlot)
            showToast("已刷入 dtbo_${activeSlot}，重启后生效")
        }
    }

    fun rollback() {
        run("回滚分区") {
            check(hasSlot && !imported && backup?.canRestore == true) { "请先确认本机同版本恢复点" }
            Dtbo.rollback(activeSlot) { busyText = it }
            clearImage()
            backup = Dtbo.factoryBackup(activeSlot)
            showToast("已还原 dtbo_$activeSlot 同版本首次备份")
        }
    }

    private fun clearEclipse() {
        modulePath = null
        thermalMode = ""
        thermalLocked = false
        thermalSlot = null
        thermalNotice = null
        thermalError = null
        thermalDebug = ""
        confFiles = emptyList()
        closeEditor()
    }

    private fun updateEclipse(s: ModuleStatus?, files: Result<List<Thermal.ConfFile>>? = null) {
        if (!xiaomiDevice || !rooted || s?.builtin != true) {
            clearEclipse()
            return
        }
        modulePath = ChargeModule.ROOT
        thermalDebug = "内置 Eclipse · ${s.xiaomiSlot ?: "官方"}"
        thermalMode = s.eclipse
        thermalLocked = s.xiaomiLock
        thermalSlot = s.xiaomiSlot
        thermalNotice = s.xiaomiNote
        confFiles = emptyList()
        thermalError = s.xiaomiNote
        (files ?: runCatching { Thermal.listConfFiles(s) })
            .onSuccess { confFiles = it }
            .onFailure { thermalError = it.message ?: "读取温控文件失败" }
    }

    private fun checkedXiaomi(): ModuleStatus {
        check(xiaomiDevice && rooted && modulePath == ChargeModule.ROOT) { "未连接内置小米定制温控" }
        val current = ChargeModule.probe()
        live = current
        check(current?.builtin == true && current.eclipse == thermalMode &&
            current.xiaomiSlot == thermalSlot && current.xiaomiLock == thermalLocked) {
            "温控状态已变化，请刷新后核对"
        }
        return current
    }

    fun loadThermal() {
        if (!xiaomiDevice || !rooted) {
            clearEclipse()
            return
        }
        run("读取小米专属 · 定制温控") {
            live = ChargeModule.probe()
            updateEclipse(live)
        }
    }

    private fun switchEclipse(action: XiaomiAction) {
        try {
            val status = checkedXiaomi()
            live = ChargeModule.xiaomi(action, status)
        } catch (e: Exception) {
            live = ChargeModule.probe()
            throw e
        } finally {
            updateEclipse(live)
        }
    }

    fun applyThermal(mode: String) {
        val preset = Thermal.modeOf(mode) ?: return
        run("切换小米专属 · 定制温控") {
            switchEclipse(XiaomiAction.Mode(mode))
            showToast(if (mode == "official") "已恢复官方温控" else "已切换到 ${preset.label}")
        }
    }

    fun toggleLock() {
        run("切换定制配置只读状态") {
            switchEclipse(XiaomiAction.Lock(!thermalLocked))
            showToast(if (thermalLocked) "定制配置已上锁" else "定制配置已解锁")
        }
    }

    fun openConf(name: String) {
        run("打开 $name") {
            check(confFiles.any { it.name == name }) { "请重新读取配置列表" }
            val opened = Thermal.open(ctx, checkedXiaomi(), name)
            editingSource = opened
            editingText = opened.text
            editingConf = name
        }
    }

    fun saveConf(text: String) {
        val currentName = editingConf ?: return
        val source = editingSource ?: return
        run("保存 $currentName") {
            check(editingConf == currentName && confFiles.any { it.name == currentName }) { "配置已变化，请重新打开" }
            val (status, updated) = Thermal.save(ctx, checkedXiaomi(), currentName, source, text)
            live = status
            editingSource = updated
            editingText = text
            updateEclipse(status)
            showToast("已保存 $currentName")
        }
    }

    companion object {
        private const val KEY_QTI_ORIGINAL = "qti_original"
        private const val KEY_QTI_LAST = "qti_last"
        private const val KEY_SLOW_ORIGINAL = "slow_original"
        private const val KEY_SLOW_LAST = "slow_last"
        private const val PREFS_NAME = "chargetune_ui_prefs"
        private const val KEY_COLOR_MODE = "color_mode"
        private const val KEY_ENABLE_GLASS = "enable_glass"
        private const val KEY_FLOATING_BAR_STYLE = "floating_bar_style"
        private const val KEY_ENABLE_SQUIRCLE = "enable_squircle"
    }
}
