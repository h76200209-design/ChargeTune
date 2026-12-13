package com.chargetune.tuner.core

import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/**
 * Root Shell 执行工具类。
 *
 * 封装 `su -c` 进程调用、流式输出收集、超时控制、文件读写及 SHA-256 摘要计算，
 * 与原版 ChargeTune 保持完全一致的命令格式、超时与错误文案。
 */
object Shell {

    private val SU = arrayOf("/system/bin/su", "su")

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

    private fun suCommand(): String? = SU.firstOrNull { File(it).exists() }

    /**
     * 以 root 权限执行单条 Shell 命令。
     *
     * @param cmd 要交给 `su -c` 执行的命令字符串
     * @param timeoutSec 超时秒数，默认 120 秒
     */
    fun exec(cmd: String, timeoutSec: Int = 120): Result {
        val su = suCommand() ?: return Result(127, "", "未检测到 root：找不到 su")
        return try {
            val process = ProcessBuilder(su, "-c", cmd)
                .redirectErrorStream(false)
                .start()
            val outBuf = StringBuilder()
            val errBuf = StringBuilder()

            val tOut = Thread {
                process.inputStream.bufferedReader(Charsets.UTF_8).use { reader ->
                    reader.forEachLine { line ->
                        outBuf.append(line).append('\n')
                    }
                }
            }.apply { start() }

            val tErr = Thread {
                process.errorStream.bufferedReader(Charsets.UTF_8).use { reader ->
                    reader.forEachLine { line ->
                        errBuf.append(line).append('\n')
                    }
                }
            }.apply { start() }

            val finished = process.waitFor(timeoutSec.toLong(), TimeUnit.SECONDS)
            if (!finished) {
                process.destroy()
                tOut.join(1000)
                tErr.join(1000)
                val out = outBuf.toString()
                val err = errBuf.toString().ifBlank { "命令超时（${timeoutSec}s）" }
                return Result(124, out, err)
            }
            tOut.join(2000)
            tErr.join(2000)
            Result(process.exitValue(), outBuf.toString(), errBuf.toString())
        } catch (e: Throwable) {
            Result(126, "", "启动 su 失败: ${e.message}")
        }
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
        return exec("id -u", 60).out.trim() == "0"
    }

    /**
     * 检查目标路径（文件或块设备节点）是否存在。
     */
    fun exists(path: String): Boolean =
        exec("[ -e '$path' ] && echo 1").out.trim() == "1"

    /**
     * 获取目标文件字节大小。
     */
    fun fileSize(path: String): Long? =
        exec("stat -c %s '$path' 2>/dev/null").out.trim().toLongOrNull()

    /**
     * 通过 root 权限读取指定路径的完整二进制内容。
     */
    fun readFileBytes(path: String): ByteArray {
        val su = suCommand() ?: throw IllegalStateException("未检测到 root：找不到 su")
        val process = ProcessBuilder(su, "-c", "cat '$path'").start()
        val bytes = process.inputStream.use { input ->
            val buf = ByteArrayOutputStream(maxOf(input.available(), 8192))
            input.copyTo(buf)
            buf.toByteArray()
        }
        val code = process.waitFor()
        if (code != 0 || bytes.isEmpty()) {
            throw IllegalStateException("读取 $path 失败（退出码 $code）")
        }
        return bytes
    }

    /**
     * 通过 root 权限将二进制字节流写入目标路径。
     */
    fun writeFileBytes(path: String, bytes: ByteArray) {
        val su = suCommand() ?: throw IllegalStateException("未检测到 root：找不到 su")
        val process = ProcessBuilder(su, "-c", "cat > '$path'").start()
        process.outputStream.use { out ->
            out.write(bytes)
        }
        val err = process.errorStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        val code = process.waitFor()
        if (code != 0) {
            val detail = err.ifBlank { "退出码 $code" }
            throw IllegalStateException("写入 $path 失败: $detail")
        }
    }

    /**
     * 计算字节数组的 lowercase SHA-256 十六进制摘要。
     */
    fun sha256(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        return digest.joinToString("") { "%02x".format(it) }
    }
}
