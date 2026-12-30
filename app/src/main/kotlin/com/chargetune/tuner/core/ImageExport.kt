package com.chargetune.tuner.core

import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest

/** Bound both reads. A provider that accepted a write may have stored only a prefix. */
internal object ImageExport {
    private fun matches(stream: InputStream, size: Long, expected: String): Boolean {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(64 * 1024)
        var remaining = size
        while (remaining > 0) {
            val n = stream.read(buffer, 0, minOf(buffer.size.toLong(), remaining).toInt())
            if (n <= 0) return false
            digest.update(buffer, 0, n)
            remaining -= n
        }
        return stream.read() == -1 && digest.digest().joinToString("") { "%02x".format(it) } == expected
    }

    fun save(file: File, sha: String, existingSize: Long?, openWrite: () -> OutputStream?,
             openRead: () -> InputStream?): Long {
        check(existingSize == null || existingSize <= 0) { "目标已有内容，请选择新文件" }
        val size = file.length()
        check(size in 1L..DeviceTree.MAX_BYTES.toLong() && file.inputStream().use { matches(it, size, sha) }) {
            "输出文件已变化，请重新生成镜像"
        }
        val out = openWrite() ?: error("无法创建文件")
        out.use { sink ->
            file.inputStream().use { input ->
                check(input.copyTo(sink, 64 * 1024) == size) { "导出长度异常，请勿使用该文件" }
            }
        }
        val verified = runCatching { openRead()?.use { matches(it, size, sha) } }.getOrNull()
        check(verified != null) { "文件已写入，但无法回读。使用前请核对 SHA-256" }
        check(verified) { "导出文件长度或摘要不符，切勿使用，请另存为新文件" }
        return size
    }
}
