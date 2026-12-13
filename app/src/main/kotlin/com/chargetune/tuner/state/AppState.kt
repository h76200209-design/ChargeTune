package com.chargetune.tuner.state

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.chargetune.tuner.core.Change
import com.chargetune.tuner.core.Dtbo
import com.chargetune.tuner.core.Engine
import com.chargetune.tuner.core.EngineParse
import com.chargetune.tuner.core.ImageInfo
import com.chargetune.tuner.core.Shell
import com.chargetune.tuner.core.Thermal
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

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
    var activeSlot by mutableStateOf("a")
        private set
    var slots by mutableStateOf<List<Dtbo.Slot>>(emptyList())
        private set
    var backup by mutableStateOf<Dtbo.BackupInfo?>(null)
        private set
    var imageInfo by mutableStateOf<ImageInfo?>(null)
        private set
    var imgPath by mutableStateOf("")
        private set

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
    var patchedPath by mutableStateOf<String?>(null)
        private set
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
    var editingConf by mutableStateOf<String?>(null)
        private set
    var editingText by mutableStateOf("")
    var thermalError by mutableStateOf<String?>(null)
        private set
    var thermalDebug by mutableStateOf("")
        private set

    // --- 外观与 Miuix 液态玻璃偏好 ---
    var colorMode by mutableIntStateOf(prefs.getInt(KEY_COLOR_MODE, 3))
        private set
    var enableGlass by mutableStateOf(prefs.getBoolean(KEY_ENABLE_GLASS, true))
        private set
    var floatingBarStyle by mutableIntStateOf(prefs.getInt(KEY_FLOATING_BAR_STYLE, 0))
        private set
    var enableSquircle by mutableStateOf(prefs.getBoolean(KEY_ENABLE_SQUIRCLE, true))
        private set

    fun updateColorMode(mode: Int) {
        colorMode = mode
        prefs.edit().putInt(KEY_COLOR_MODE, mode).apply()
    }

    fun updateEnableGlass(enabled: Boolean) {
        enableGlass = enabled
        prefs.edit().putBoolean(KEY_ENABLE_GLASS, enabled).apply()
    }

    fun updateFloatingBarStyle(style: Int) {
        floatingBarStyle = style
        prefs.edit().putInt(KEY_FLOATING_BAR_STYLE, style).apply()
    }

    fun updateEnableSquircle(enabled: Boolean) {
        enableSquircle = enabled
        prefs.edit().putBoolean(KEY_ENABLE_SQUIRCLE, enabled).apply()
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
        scope.launch {
            busy = true
            busyText = text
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

    /**
     * 应用启动初始化：检测 Root、读取设备与槽位、定位既有备份并同步镜像。
     */
    fun init() {
        run("检测环境") {
            checkRoot()
            if (!rooted) return@run
            deviceInfo = Dtbo.deviceInfo()
            activeSlot = Dtbo.activeSlot()
            slots = Dtbo.listSlots()
            val slotTag = "dtbo_$activeSlot"
            Dtbo.listBackups().firstOrNull { it.path.contains(slotTag) }?.let {
                backup = it
            }
        }
    }

    /**
     * 手动请求 root 授权并刷新设备基础状态。
     */
    fun requestRoot() {
        run("请求 root 授权") {
            checkRoot()
            if (rooted) {
                deviceInfo = Dtbo.deviceInfo()
                activeSlot = Dtbo.activeSlot()
                slots = Dtbo.listSlots()
                val slotTag = "dtbo_$activeSlot"
                Dtbo.listBackups().firstOrNull { it.path.contains(slotTag) }?.let {
                    backup = it
                }
                showToast("root 已授权")
            } else {
                showToast(rootError ?: "未获得 root 授权", error = true)
            }
        }
    }

    /**
     * 读取当前激活槽位 DTBO 分区，建立原厂基准备份并解析镜像参数。
     */
    fun backupAndLoad() {
        run("备份分区") {
            val info = Dtbo.readAndBackup(activeSlot) { step ->
                busyText = step
            }
            backup = info
            val localStock = File(ctx.filesDir, "dtbo_${activeSlot}_stock.img")
            localStock.writeBytes(Shell.readFileBytes("/dev/block/by-name/dtbo_$activeSlot"))
            imgPath = localStock.absolutePath
            val inspectRaw = Engine.run(ctx, "inspect", imgPath)
            val parsed = EngineParse.imageInfo(inspectRaw)
            imageInfo = parsed
            thermalOff = parsed.thermalDisabled
            parsed.maxVbatMv?.let { voltageMv = it.toString() }
            showToast("已备份到 ${info.path}（${info.size} 字节）")
        }
    }

    /**
     * 从指定本地路径载入 DTBO 镜像并解析设备树参数。
     */
    fun loadImage(path: String) {
        run("解析镜像") {
            val parsed = EngineParse.imageInfo(Engine.run(ctx, "inspect", path))
            imageInfo = parsed
            imgPath = path
            thermalOff = parsed.thermalDisabled
            parsed.maxVbatMv?.let { voltageMv = it.toString() }
            showToast("已载入镜像")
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

    /**
     * 以 `--dry` 试运行方式计算并预览全部设备树变更项。
     */
    fun preview() {
        run("生成变更计划") {
            if (imgPath.isBlank()) throw IllegalStateException("请先载入或备份镜像")
            val previewPath = File(ctx.cacheDir, "preview.img").absolutePath
            val args = buildArgs(dry = true, outPath = previewPath).toTypedArray()
            val res = EngineParse.result(Engine.run(ctx, *args))
            changes.clear()
            changes.addAll(res.changes)
            if (changes.isEmpty()) {
                showToast("没有产生变更", error = true)
            } else {
                showToast("共 ${changes.size} 项改动")
            }
        }
    }

    /**
     * 实际生成调校后的 DTBO 镜像，并检查 AVB 摘要状态。
     */
    fun generate() {
        run("生成镜像") {
            if (imgPath.isBlank()) throw IllegalStateException("请先载入或备份镜像")
            val outPath = File(ctx.filesDir, "dtbo_${activeSlot}_patched.img").absolutePath
            val args = buildArgs(dry = false, outPath = outPath).toTypedArray()
            val res = EngineParse.result(Engine.run(ctx, *args))
            if (!res.ok) throw IllegalStateException(res.message)
            changes.clear()
            changes.addAll(res.changes)
            patchedPath = outPath
            patchedSha = res.sha256
            patchedAvb = res.avbVerified
            val msg = if (res.avbVerified == true) {
                "已生成，AVB 摘要校验通过"
            } else {
                "已生成，但 AVB 摘要未通过校验"
            }
            showToast(msg)
        }
    }

    /**
     * 将已生成的镜像刷入当前激活的 DTBO 分区，并执行自动读回校验。
     */
    fun flash() {
        run("刷入分区") {
            val path = patchedPath ?: throw IllegalStateException("请先生成镜像")
            val sha = patchedSha ?: throw IllegalStateException("缺少镜像哈希")
            Dtbo.flash(activeSlot, path, sha) { step ->
                busyText = step
            }
            showToast("已刷入 dtbo_${activeSlot}，重启后生效")
        }
    }

    /**
     * 从原厂基准备份恢复当前激活槽位的 DTBO 分区。
     */
    fun rollback() {
        run("回滚分区") {
            Dtbo.rollback(activeSlot) { step ->
                busyText = step
            }
            showToast("已还原原厂 dtbo_$activeSlot")
        }
    }

    /**
     * 刷新温控模块路径、当前策略模式、锁定状态与加密 `.conf` 文件列表。
     */
    fun loadThermal() {
        dbg("loadThermal start rooted=$rooted")
        run("读取温控状态") {
            if (!rooted) {
                thermalError = "未获得 root"
                dbg("not rooted")
                throw IllegalStateException("需要 root")
            }
            thermalDebug = Thermal.debugModules()
            dbg("debug=$thermalDebug")
            modulePath = Thermal.modulePath()
            thermalMode = Thermal.currentMode()
            thermalLocked = Thermal.isLocked()
            confFiles = Thermal.listConfFiles()
            thermalError = null
        }
    }

    /**
     * 切换小米温控模块模式并刷新配置列表。
     */
    fun applyThermal(mode: String) {
        run("切换温控模式") {
            val actual = Thermal.applyMode(mode) { step ->
                busyText = step
            }
            thermalMode = actual
            confFiles = Thermal.listConfFiles()
            val label = Thermal.modeOf(actual)?.label ?: actual
            showToast("已切换到 $label")
        }
    }

    /**
     * 切换温控配置文件只读防覆盖锁（`chattr +i`）。
     */
    fun toggleLock() {
        run("切换上锁状态") {
            val next = !thermalLocked
            Thermal.setLock(next) { step ->
                busyText = step
            }
            thermalLocked = next
            showToast(if (next) "已上锁" else "已解锁")
        }
    }

    /**
     * 解密并打开指定的温控 `.conf` 配置文件进行编辑。
     */
    fun openConf(name: String) {
        run("解密 $name") {
            editingText = Thermal.decrypt(ctx, "/data/vendor/thermal/config/$name")
            editingConf = name
        }
    }

    /**
     * 重新加密当前编辑的配置文本、执行回解自检并写回设备。
     */
    fun saveConf(text: String) {
        val currentName = editingConf ?: return
        run("保存 $currentName") {
            val targetName = editingConf
            if (targetName.isNullOrBlank()) throw IllegalStateException("没有打开的文件")
            Thermal.encryptAndWrite(ctx, "/data/vendor/thermal/config/$targetName", text)
            editingText = text
            confFiles = Thermal.listConfFiles()
            showToast("已保存 $targetName")
        }
    }

    companion object {
        private const val PREFS_NAME = "chargetune_ui_prefs"
        private const val KEY_COLOR_MODE = "color_mode"
        private const val KEY_ENABLE_GLASS = "enable_glass"
        private const val KEY_FLOATING_BAR_STYLE = "floating_bar_style"
        private const val KEY_ENABLE_SQUIRCLE = "enable_squircle"
    }
}
