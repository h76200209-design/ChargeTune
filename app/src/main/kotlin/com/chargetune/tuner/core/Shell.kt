package com.chargetune.tuner.core

import java.io.File
import java.security.MessageDigest

/**
 * Root Shell 执行工具类。
 *
 * 封装 `su -c` 进程调用、流式输出收集、超时控制、文件读写及 SHA-256 摘要计算，
 * 与原版 ChargeTune 保持完全一致的命令格式、超时与错误文案。
 */
object Shell {

    private val SU = listOf("/system/bin/su", "/system/xbin/su") +
        System.getenv("PATH").orEmpty().split(':').filter { it.startsWith('/') }.map { "$it/su" }

    /** 最近一次请求 root 授权失败的错误信息 */
    @Volatile
    var lastError: String? = null
        private set

    /**
     * Shell 命令执行结果。
     *
     * @property code 进程退出码（`0` 表示成功，`124` 超时，`126` 启动异常，`127` 未找到 su）
     * @property out 标准输出文本
     * @property err 标准错误文本
     */
    data class Result(
        val code: Int,
        val out: String,
        val err: String,
    ) {
        /** 是否执行成功 */
        val ok: Boolean get() = code == 0

        /**
         * 校验执行结果，若退出码非 0 则抛出包含详细原因的 [IllegalStateException]。
         */
        fun require(): String {
            if (!ok) {
                val msg = err.ifBlank { out }.ifBlank { "命令失败（退出码 $code）" }
                throw IllegalStateException(msg)
            }
            return out
        }
    }

    private fun suCommand(): String? = SU.firstOrNull { File(it).canExecute() }

    /**
     * 以 root 权限执行单条 Shell 命令。
     *
     * @param cmd 要交给 `su -c` 执行的命令字符串
     * @param timeoutSec 超时秒数，默认 120 秒
     */
    fun exec(cmd: String, timeoutSec: Int = 120, stdin: ByteArray? = null, globalMount: Boolean = false): Result {
        val su = suCommand() ?: return Result(127, "", "未检测到 root，找不到 su")
        return try {
            val args = if (globalMount && supportsMaster(su)) listOf(su, "-M", "-c", cmd)
                else listOf(su, "-c", cmd)
            ProcessIO.run(ProcessBuilder(args), timeoutSec, stdin).text()
        } catch (e: Exception) {
            Result(126, "", "启动 su 失败，${e.message}")
        }
    }

    // Request the root manager's global mount mode only for a confirmed Xiaomi switch.
    // Never retry a mutation after an ambiguous response.
    private fun supportsMaster(su: String): Boolean = runCatching {
        val help = ProcessIO.run(ProcessBuilder(su, "--help"), 4).text()
        Regex("""(?:^|\s)-M[,\s]+--mount-master\b""").containsMatchIn(help.out + "\n" + help.err)
    }.getOrDefault(false)

    internal fun quote(path: String): String {
        require('\u0000' !in path)
        return "'" + path.replace("'", "'\\''") + "'"
    }

    /**
     * 主动请求 root 授权并更新 [lastError]。
     */
    fun requestRoot(): Result {
        val r = exec("id -u", 60)
        if (r.ok && r.out.trim() == "0") {
            lastError = null
        } else {
            lastError = r.err.ifBlank { r.out }.ifBlank { "未得到 root 授权（退出码 ${r.code}）" }
        }
        return r
    }

    /**
     * 检测当前是否已具备 root 权限。
     */
    fun isRooted(): Boolean {
        if (suCommand() == null) return false
        return exec("id -u", 60).let { it.ok && it.out.trim() == "0" }
    }

    /**
     * 检查目标路径（文件或块设备节点）是否存在。
     */
    fun exists(path: String): Boolean =
        exec("[ -e ${quote(path)} ] && echo 1").let { it.ok && it.out.trim() == "1" }

    fun fileSize(path: String): Long? =
        exec("stat -c %s ${quote(path)} 2>/dev/null").takeIf { it.ok }?.out?.trim()?.toLongOrNull()

    fun readFileBytes(path: String, maxBytes: Int = DeviceTree.MAX_BYTES): ByteArray {
        val su = suCommand() ?: error("未检测到 root，找不到 su")
        val result = ProcessIO.run(ProcessBuilder(su, "-c", "cat ${quote(path)}"), 90, maxBytes = maxBytes)
        check(result.code == 0 && result.bytes.isNotEmpty()) {
            "读取 $path 失败（退出码 ${result.code}）${result.err}"
        }
        return result.bytes
    }

    fun writeFileBytes(path: String, bytes: ByteArray) {
        require(bytes.isNotEmpty())
        exec("umask 077; cat > ${quote(path)}", 90, stdin = bytes).require()
    }

    /**
     * 计算字节数组的 lowercase SHA-256 十六进制摘要。
     */
    fun sha256(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        return digest.joinToString("") { "%02x".format(it) }
    }
}
