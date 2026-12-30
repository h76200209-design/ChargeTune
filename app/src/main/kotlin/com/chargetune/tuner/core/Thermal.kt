package com.chargetune.tuner.core

import android.content.Context
import android.os.Build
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
        Mode(id = "cool", label = "夏日限定", desc = "优先降低温度"),
        Mode(id = "pro", label = "深度定制", desc = "兼顾性能与温度"),
        Mode(id = "extreme", label = "极致性能", desc = "大幅放宽限频，发热增加"),
        Mode(id = "danger", label = "丧心病狂", desc = "仅保留传感器，过热风险高", warn = true),
        Mode(id = "official", label = "恢复官方", desc = "使用系统原始策略"),
    )

    /** 根据模式 ID 查找对应定义 */
    fun modeOf(id: String): Mode? = MODES.find { it.id == id }

    internal fun isXiaomi(brand: String, manufacturer: String, oplus: Boolean = false): Boolean {
        val brands = listOf(brand, manufacturer).map { it.trim().lowercase(Locale.ROOT) }
        return !oplus && brands.none { it in setOf("oppo", "oneplus", "realme", "oplus") } &&
            brands.any { it in setOf("xiaomi", "redmi", "poco") }
    }

    private val supportedDevice get() = isXiaomi(Build.BRAND, Build.MANUFACTURER)
    private val allowedPaths = listOf("$MODULE_DIR/Eclipse", "$MODULE_DIR/eclipse")

    /** No directory glob or path from a module's self-reported metadata. */
    internal val probeCommand =
        "for d in ${allowedPaths.joinToString(" ")}; do " +
        "[ -d \"\$d\" ] && [ -f \"\$d/module.prop\" ] && [ -f \"\$d/thermal.sh\" ] && " +
        "[ ! -e \"\$d/disable\" ] && [ ! -e \"\$d/remove\" ] || continue; " +
        "id=\$(grep '^id=' \"\$d/module.prop\" | tr -d '\\r' | tr 'A-Z' 'a-z'); " +
        "[ \"\$id\" = id=eclipse ] || continue; printf '%s\\n' \"\$d\"; break; done; exit 0"

    internal fun verifiedPath(result: Shell.Result): String? =
        result.out.trimEnd('\r', '\n').takeIf { result.ok && it in allowedPaths }

    /** Only used by legacy ChargeTune versions lacking worker-side Eclipse coordination. */
    internal fun legacyEclipseActive(): Boolean {
        if (!supportedDevice) return false
        val result = Shell.exec(probeCommand, 8)
        check(result.ok) { "无法确认小米专属 · 定制温控状态，请重试" }
        return verifiedPath(result) != null && readMode() != "official"
    }

    private fun readMode(): String {
        val result = Shell.exec(
            "if [ -s $CONFIG/files.ini ]; then cat $CONFIG/files.ini; " +
                "else for f in $CONFIG/*.conf; do [ ! -f \"\$f\" ] || { echo unknown; exit 0; }; done; " +
                "echo official; fi", 8
        )
        val id = result.out.trim().lowercase(Locale.ROOT)
        return if (result.ok && modeOf(id) != null) id else "unknown"
    }

    internal const val MAX_CONFIG = 2 * 1024 * 1024
    internal data class Opened(val text: String, val digest: String, val slot: String)

    internal fun validName(name: String): Boolean =
        ".." !in name && name.matches(Regex("thermal[A-Za-z0-9_.-]*[.]conf"))

    internal fun validConfPath(path: String) =
        path.startsWith("$CONFIG/") && validName(path.removePrefix("$CONFIG/"))

    private fun directory(s: ModuleStatus): String {
        check(supportedDevice && s.builtin && s.xiaomiSlot in listOf("A", "B")) { "请先启用内置定制模式" }
        return "/data/adb/chargetune/live/xiaomi/${s.xiaomiSlot}/conf"
    }

    internal fun listConfFiles(s: ModuleStatus): List<ConfFile> {
        if (s.xiaomiSlot == null) return emptyList()
        val dir = directory(s)
        val out = Shell.exec("for f in $dir/*.conf; do [ -f \"\$f\" ] && [ ! -L \"\$f\" ] && " +
            "echo \"\${f##*/}|\$(stat -c %s \"\$f\")\"; done", 10).require()
        return out.lineSequence().mapNotNull { line ->
            val name = line.substringBefore('|')
            val size = line.substringAfter('|').toLongOrNull() ?: return@mapNotNull null
            if (!validName(name) || size !in 1L..MAX_CONFIG.toLong()) return@mapNotNull null
            ConfFile(name, encrypted = true, size)
        }.sortedBy { it.name }.toList()
    }

    private fun read(s: ModuleStatus, name: String): ByteArray {
        require(validName(name))
        val path = "${directory(s)}/$name"
        Shell.exec("[ -f '$path' ] && [ ! -L '$path' ]", 5).require()
        return Shell.readFileBytes(path, MAX_CONFIG)
    }

    private inline fun <T> scratch(ctx: Context, block: (File) -> T): T {
        val dir = File(ctx.cacheDir, "ct-edit-${java.util.UUID.randomUUID()}")
        check(dir.mkdir()) { "无法创建编辑缓存" }
        try { return block(dir) }
        finally {
            dir.listFiles()?.forEach { it.delete() }
            dir.delete()
        }
    }

    internal fun open(ctx: Context, s: ModuleStatus, name: String): Opened = scratch(ctx) { dir ->
        val original = read(s, name)
        val src = File(dir, "source.bin").apply { writeBytes(original) }
        val txt = File(dir, "source.txt")
        val result = EngineParse.result(Engine.run(ctx, "thermal-dec", src.absolutePath, txt.absolutePath))
        check(result.ok) { result.message }
        check(txt.length() in 1L..MAX_CONFIG.toLong()) { "配置长度异常" }
        Opened(txt.readText(Charsets.UTF_8), Shell.sha256(original), requireNotNull(s.xiaomiSlot))
    }

    internal fun save(ctx: Context, s: ModuleStatus, name: String, opened: Opened, text: String): Pair<ModuleStatus, Opened> =
        scratch(ctx) { dir ->
            check(s.xiaomiSlot == opened.slot) { "定制方案已变化，请重新打开" }
            val current = read(s, name)
            check(Shell.sha256(current) == opened.digest) { "文件已变化，请重新打开" }
            val plain = text.toByteArray(Charsets.UTF_8)
            require(text.isNotBlank() && plain.size <= MAX_CONFIG && '\u0000' !in text) { "配置内容为空或超出限制" }
            val ref = File(dir, "ref.bin").apply { writeBytes(current) }
            val src = File(dir, "edit.txt").apply { writeBytes(plain) }
            val dst = File(dir, "edit.bin")
            val verify = File(dir, "verify.txt")
            val enc = EngineParse.result(Engine.run(ctx, "thermal-enc", src.absolutePath,
                dst.absolutePath, "--ref", ref.absolutePath))
            check(enc.ok) { enc.message }
            check(dst.length() in 1L..MAX_CONFIG.toLong()) { "生成的配置长度异常" }
            val bytes = dst.readBytes()
            val dec = EngineParse.result(Engine.run(ctx, "thermal-dec", dst.absolutePath, verify.absolutePath))
            check(dec.ok && verify.length() == plain.size.toLong() && verify.readBytes().contentEquals(plain)) {
                "配置回读自检失败，已取消保存"
            }
            val next = ChargeModule.xiaomi(XiaomiAction.Edit(name, opened.digest, bytes), s)
            check(next.eclipse == s.eclipse && next.xiaomiSlot != s.xiaomiSlot &&
                read(next, name).contentEquals(bytes)) { "写入后回读失败，请刷新状态" }
            next to Opened(text, Shell.sha256(bytes), requireNotNull(next.xiaomiSlot))
        }
}
