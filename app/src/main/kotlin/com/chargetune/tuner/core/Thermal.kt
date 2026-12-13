package com.chargetune.tuner.core

import android.content.Context
import java.io.File
import java.util.Locale

/**
 * 小米温控模块（`/data/vendor/thermal/config` 与 `/data/adb/modules`）管理与加解密核心。
 */
object Thermal {

    private const val CONFIG = "/data/vendor/thermal/config"
    private const val MODULE_DIR = "/data/adb/modules"

    /**
     * 温控策略模式定义。
     *
     * @property id 模式标识符（写入 `files.ini` 与对应子目录）
     * @property label 展示名称
     * @property desc 策略说明
     * @property warn 是否属于高风险模式
     */
    data class Mode(
        val id: String,
        val label: String,
        val desc: String,
        val warn: Boolean = false,
    )

    /**
     * 温控配置文件描述。
     *
     * @property name 配置文件名
     * @property encrypted 是否为加密配置
     * @property size 文件大小（字节）
     */
    data class ConfFile(
        val name: String,
        val encrypted: Boolean,
        val size: Long,
    )

    /** 支持切换的 5 种温控策略模式 */
    val MODES: List<Mode> = listOf(
        Mode(id = "cool", label = "夏日限定", desc = "保守控温，温度优先"),
        Mode(id = "pro", label = "深度定制", desc = "均衡，性能与温度兼顾"),
        Mode(id = "extreme", label = "极致性能", desc = "激进，大幅放开限频"),
        Mode(id = "danger", label = "丧心病狂", desc = "仅保留传感器内容，谨慎使用", warn = true),
        Mode(id = "official", label = "恢复官方", desc = "清空定制配置，使用系统原始温控"),
    )

    /** 根据模式 ID 查找对应定义 */
    fun modeOf(id: String): Mode? = MODES.find { it.id == id }

    /**
     * 自动探测已安装的温控 Magisk/KernelSU 模块根目录。
     *
     * 优先匹配 ID 为 `Eclipse` 的模块，其次匹配 ID 包含 `thermal`（忽略大小写）的模块。
     */
    fun modulePath(): String? {
        val cmd = "for d in $MODULE_DIR/*/; do [ -f \"\${d}module.prop\" ] || continue; id=\$(grep -m1 '^id=' \"\${d}module.prop\" 2>/dev/null | cut -d= -f2); echo \"\$id|\$d\"; done"
        val out = Shell.exec(cmd).out
        val entries = out.lines().mapNotNull { raw ->
            val parts = raw.trim().split('|')
            if (parts.size < 2 || parts[0].isBlank()) return@mapNotNull null
            parts[0] to parts[1].trimEnd('/')
        }
        entries.firstOrNull { it.first.equals("Eclipse", ignoreCase = true) }?.let { return it.second }
        entries.firstOrNull { it.first.contains("thermal", ignoreCase = true) }?.let { return it.second }
        return null
    }

    /**
     * 输出模块扫描调试信息，用于排查模块未识别原因。
     */
    fun debugModules(): String {
        val cmd = "for d in $MODULE_DIR/*/; do [ -f \"\${d}module.prop\" ] || continue; id=\$(grep -m1 '^id=' \"\${d}module.prop\" 2>/dev/null | cut -d= -f2); echo \"\$id|\$d\"; done"
        val res = Shell.exec(cmd)
        return "code=${res.code} out=${res.out.take(200)} err=${res.err.take(200)}"
    }

    /**
     * 读取当前生效的温控模式 ID（无法判断时返回 `"none"`）。
     */
    fun currentMode(): String {
        val raw = Shell.exec("cat $CONFIG/files.ini 2>/dev/null").out.trim().lowercase(Locale.ROOT)
        if (raw in MODES.map { it.id }) return raw
        val confCount = Shell.exec("ls -1 $CONFIG/*.conf 2>/dev/null | wc -l").out.trim().toIntOrNull()
        return if (confCount == 0) "official" else "none"
    }

    /**
     * 读取模块配置锁定标志（`thermal_lock == 1`）。
     */
    fun isLocked(): Boolean {
        val mod = modulePath() ?: return false
        return Shell.exec("cat $mod/thermal_lock 2>/dev/null").out.trim() == "1"
    }

    /**
     * 设置或解除温控配置文件的 `chattr +i` 不可变锁定状态。
     */
    fun setLock(locked: Boolean, onProgress: (String) -> Unit = {}) {
        val mod = modulePath() ?: throw IllegalStateException("未找到已安装的温控模块")
        Shell.exec("chattr -i /data/vendor/thermal $CONFIG $CONFIG/* 2>/dev/null")
        if (locked) {
            Shell.exec("echo 1 > $mod/thermal_lock 2>/dev/null")
            Shell.exec("chattr +i $CONFIG/* 2>/dev/null")
            onProgress("已上锁")
        } else {
            Shell.exec("echo 0 > $mod/thermal_lock 2>/dev/null")
            onProgress("已解锁")
        }
    }

    /**
     * 切换温控配置模式，并校验切换结果是否符合预期。
     */
    fun applyMode(modeId: String, onProgress: (String) -> Unit = {}): String {
        val mod = modulePath() ?: throw IllegalStateException("未找到已安装的温控模块")
        if (Shell.exec("[ -d $CONFIG ] && echo 1").out.trim() != "1") {
            throw IllegalStateException("未找到 $CONFIG，该设备可能不支持")
        }
        val device = Shell.exec("getprop ro.product.device").out.trim()
        val label = modeOf(modeId)?.label ?: modeId
        onProgress("切换温控模式到 $label")

        Shell.exec("chattr -i /data/vendor/thermal $CONFIG $CONFIG/* 2>/dev/null")
        Shell.exec("echo '$modeId' > $CONFIG/files.ini")

        if (Shell.exec("[ -x $mod/thermal.sh ] && echo 1").out.trim() == "1") {
            Shell.exec("sh $mod/thermal.sh", 120)
        } else {
            val srcDir = "$mod/$device/$modeId"
            if (modeId == "official") {
                Shell.exec("rm -f $CONFIG/*.conf 2>/dev/null")
            } else {
                if (Shell.exec("[ -d '$srcDir' ] && echo 1").out.trim() != "1") {
                    throw IllegalStateException("模块内缺少模式目录 $srcDir")
                }
                Shell.exec("chattr -i $CONFIG $CONFIG/* 2>/dev/null; rm -f $CONFIG/*.conf 2>/dev/null")
                Shell.exec("cp -f '$srcDir'/*.conf $CONFIG/ 2>/dev/null")
            }
            Shell.exec("chmod -R 0771 /data/vendor/thermal 2>/dev/null")
            Shell.exec("chown -R root:system $CONFIG 2>/dev/null")
            Shell.exec("restorecon -DFR /data/vendor/thermal 2>/dev/null")
            Shell.exec("setprop ctl.restart mi_thermald")
        }

        if (isLocked()) {
            Shell.exec("chattr +i $CONFIG/* 2>/dev/null")
        }

        val actual = currentMode()
        if (actual != modeId) {
            throw IllegalStateException("切换后状态为 $actual，与目标 $modeId 不符")
        }
        return actual
    }

    /**
     * 枚举 `/data/vendor/thermal/config` 下的所有 `.conf` 配置文件并按名称排序。
     */
    fun listConfFiles(): List<ConfFile> {
        val out = Shell.exec("for f in $CONFIG/*.conf; do [ -f \"\$f\" ] && echo \"\$f|\$(stat -c %s \"\$f\")\"; done").out
        return out.lines().mapNotNull { raw ->
            val parts = raw.trim().split('|')
            if (parts.size < 2 || parts[0].isBlank()) return@mapNotNull null
            val fullPath = parts[0]
            val idx = fullPath.lastIndexOf('/')
            val name = if (idx >= 0) fullPath.substring(idx + 1) else fullPath
            val size = parts[1].toLongOrNull() ?: 0L
            ConfFile(name = name, encrypted = true, size = size)
        }.sortedBy { it.name }
    }

    /**
     * 读取并调用原生引擎解密指定温控配置文件。
     */
    fun decrypt(ctx: Context, path: String): String {
        val inFile = File(ctx.cacheDir, "conf_in.bin")
        val outFile = File(ctx.cacheDir, "conf_out.txt")
        inFile.delete()
        outFile.delete()
        inFile.writeBytes(Shell.readFileBytes(path))
        val raw = Engine.run(ctx, "thermal-dec", inFile.absolutePath, outFile.absolutePath)
        val res = EngineParse.result(raw)
        if (!res.ok) {
            throw IllegalStateException(res.message)
        }
        return outFile.readText(Charsets.UTF_8)
    }

    /**
     * 加密配置文本、回解校验与原文完全一致后写回设备，并恢复权限与锁定属性。
     */
    fun encryptAndWrite(ctx: Context, path: String, text: String) {
        val saveTxt = File(ctx.cacheDir, "conf_save.txt")
        val saveBin = File(ctx.cacheDir, "conf_save.bin")
        val refBin = File(ctx.cacheDir, "conf_ref.bin")
        saveTxt.delete()
        saveBin.delete()
        refBin.delete()

        saveTxt.writeText(text, Charsets.UTF_8)

        val extraArgs = runCatching {
            refBin.writeBytes(Shell.readFileBytes(path))
            arrayOf("--ref", refBin.absolutePath)
        }.getOrElse { emptyArray() }

        val encArgs = arrayOf("thermal-enc", saveTxt.absolutePath, saveBin.absolutePath) + extraArgs
        val encRes = EngineParse.result(Engine.run(ctx, *encArgs))
        if (!encRes.ok) {
            throw IllegalStateException(encRes.message)
        }

        val encryptedBytes = saveBin.readBytes()

        // 写回前强制反向解密自检，确保与用户保存原文逐字节一致
        val verifyRaw = Engine.run(ctx, "thermal-dec", saveBin.absolutePath, saveTxt.absolutePath)
        val verifyRes = EngineParse.result(verifyRaw)
        if (!verifyRes.ok) {
            throw IllegalStateException("加密结果自检失败，已中止写入")
        }
        if (saveTxt.readText(Charsets.UTF_8) != text) {
            throw IllegalStateException("加密结果与原文不符，已中止写入")
        }

        Shell.exec("chattr -i '$path' 2>/dev/null")
        Shell.writeFileBytes(path, encryptedBytes)
        Shell.exec("chmod 0771 '$path'")
        Shell.exec("chown root:system '$path'")
        Shell.exec("restorecon -DFR $CONFIG 2>/dev/null")
        if (isLocked()) {
            Shell.exec("chattr +i '$path'")
        }
    }
}
