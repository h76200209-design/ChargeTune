package com.chargetune.tuner.core

/**
 * DTBO 分区管理、备份、刷写与安全回滚核心模块。
 *
 * 所有原厂基准与历史镜像均保存于 `/data/adb/chargetune`，
 * 刷入分区前执行容量边界检查，刷入后自动执行 `sync` 与 `sha256sum` 读回校验，
 * 若校验失败将立即自动从原厂基准备份尝试回滚。
 */
object Dtbo {

    private const val PART = "/dev/block/by-name"

    /**
     * 设备分区槽位描述。
     *
     * @property name 槽位名（`a` 或 `b`）
     * @property device 真实块设备路径
     * @property size 分区字节容量
     */
    data class Slot(
        val name: String,
        val device: String,
        val size: Long,
    )

    /**
     * DTBO 镜像备份记录。
     *
     * @property path 备份文件绝对路径
     * @property size 备份文件大小（字节）
     * @property sha256 备份镜像 SHA-256 摘要
     * @property device 对应的块设备或逻辑分区名
     */
    data class BackupInfo(
        val path: String,
        val size: Long,
        val sha256: String,
        val device: String,
    )

    private fun backupDir(): String = "/data/adb/chargetune"

    /**
     * 确保备份目录存在并返回其路径。
     */
    fun backupDirPath(): String {
        val dir = backupDir()
        Shell.exec("mkdir -p $dir")
        return dir
    }

    /**
     * 查询当前系统激活槽位（去掉下划线前缀，默认为 `"a"`）。
     */
    fun activeSlot(): String {
        val suffix = Shell.exec("getprop ro.boot.slot_suffix").out.trim().trimStart('_')
        return suffix.ifBlank { "a" }
    }

    /**
     * 读取设备代号、市场机型名及系统构建增量版本号。
     */
    fun deviceInfo(): String {
        val device = Shell.exec("getprop ro.product.device").out.trim()
        val market = Shell.exec("getprop ro.product.odm.marketname").out.trim()
        val inc = Shell.exec("getprop ro.build.version.incremental").out.trim()
        return listOf(device, market, inc).filter { it.isNotBlank() }.joinToString(" · ")
    }

    /**
     * 枚举设备存在的 `dtbo_a` / `dtbo_b` 槽位及其真实设备路径与容量。
     */
    fun listSlots(): List<Slot> {
        val cmd = "for s in a b; do p=$PART/dtbo_\$s; if [ -e \$p ]; then echo \"\$s|\$(readlink -f \$p)|\$(blockdev --getsize64 \$p 2>/dev/null)\"; fi; done"
        val out = Shell.exec(cmd).out
        return out.lines().mapNotNull { raw ->
            val parts = raw.trim().split('|')
            if (parts.size < 2 || parts[0].isBlank()) return@mapNotNull null
            val name = parts[0]
            val dev = parts.getOrNull(1).orEmpty()
            val size = parts.getOrNull(2)?.toLongOrNull() ?: 0L
            Slot(name = "dtbo_$name", device = dev, size = size)
        }
    }

    /**
     * 列出已保存的原厂/历史备份镜像。
     */
    fun listBackups(): List<BackupInfo> {
        val dir = backupDir()
        val out = Shell.exec("for f in $dir/stock_dtbo_*.img; do [ -f \"\$f\" ] && echo \"\$f|\$(stat -c %s \"\$f\")\"; done").out
        return out.lines().mapNotNull { raw ->
            val parts = raw.trim().split('|')
            if (parts.size < 2 || parts[0].isBlank()) return@mapNotNull null
            BackupInfo(
                path = parts[0],
                size = parts[1].toLongOrNull() ?: 0L,
                sha256 = "",
                device = "",
            )
        }
    }

    /**
     * 查询指定槽位的原厂基准备份信息（`factory_dtbo_<slot>.img`）。
     */
    fun factoryBackup(slot: String): BackupInfo? {
        val dir = backupDirPath()
        val imgPath = "$dir/factory_dtbo_$slot.img"
        if (!Shell.exists(imgPath)) return null
        val size = Shell.fileSize(imgPath) ?: 0L
        val sha = Shell.exec("cat '$dir/factory_dtbo_$slot.sha' 2>/dev/null").out.trim()
        return BackupInfo(
            path = imgPath,
            size = size,
            sha256 = sha,
            device = "$PART/dtbo_$slot",
        )
    }

    /**
     * 从指定槽位读取当前 DTBO 分区，校验并建立原厂基准备份与带哈希的历史备份。
     */
    fun readAndBackup(slot: String, onProgress: (String) -> Unit = {}): BackupInfo {
        onProgress("读取分区 dtbo_$slot")
        val devPath = "$PART/dtbo_$slot"
        val bytes = Shell.readFileBytes(devPath)
        if (bytes.size < 1024) {
            throw IllegalStateException("分区内容异常：只有 ${bytes.size} 字节")
        }
        val sha = Shell.sha256(bytes)
        val dir = backupDirPath()
        val shortSha = sha.take(8)
        val backupPath = "$dir/stock_dtbo_${slot}_$shortSha.img"

        if (!Shell.exists(backupPath)) {
            onProgress("写入备份 $backupPath")
            Shell.writeFileBytes(backupPath, bytes)
            Shell.exec("chmod 600 '$backupPath'")
            val actualSize = Shell.fileSize(backupPath) ?: 0L
            if (actualSize != bytes.size.toLong()) {
                throw IllegalStateException("备份大小不符：期望 ${bytes.size} 实际 $actualSize")
            }
            val diskSha = Shell.exec("sha256sum '$backupPath'").out.trim().substringBefore(' ')
            if (diskSha != sha) {
                throw IllegalStateException("备份校验失败：哈希不一致")
            }
        }

        val factoryImg = "$dir/factory_dtbo_$slot.img"
        val factorySha = "$dir/factory_dtbo_$slot.sha"
        if (!Shell.exists(factoryImg)) {
            onProgress("建立原厂基准备份")
            Shell.exec("cp -f '$backupPath' '$factoryImg' && chmod 600 '$factoryImg'")
            Shell.exec("echo '$sha' > '$factorySha'")
        }

        val size = Shell.fileSize(backupPath) ?: bytes.size.toLong()
        return BackupInfo(
            path = backupPath,
            size = size,
            sha256 = sha,
            device = devPath,
        )
    }

    /**
     * 将调校后的 DTBO 镜像刷入指定槽位，并在刷入后立即读回对比 SHA-256。
     *
     * @throws IllegalStateException 若容量超限、写入失败或读回校验不一致（将自动触发回滚）
     */
    fun flash(
        slot: String,
        imgPath: String,
        expectedSha: String,
        onProgress: (String) -> Unit = {},
    ): String {
        val devPath = "$PART/dtbo_$slot"
        val partSize = Shell.exec("blockdev --getsize64 $devPath").out.trim().toLongOrNull()
            ?: throw IllegalStateException("无法读取分区大小 $devPath")
        val imgSize = Shell.fileSize(imgPath)
            ?: throw IllegalStateException("无法读取镜像大小 $imgPath")
        if (imgSize > partSize) {
            throw IllegalStateException("镜像 $imgSize 字节超过分区容量 $partSize 字节")
        }

        onProgress("写入分区 dtbo_$slot")
        val ddRes = Shell.exec("dd if='$imgPath' of=$devPath bs=4M 2>&1", 300)
        if (!ddRes.ok) {
            val detail = ddRes.err.ifBlank { ddRes.out }
            throw IllegalStateException("写入失败: $detail")
        }

        Shell.exec("sync")
        onProgress("读回校验")
        val fileSha = Shell.exec("sha256sum '$imgPath'").out.trim().substringBefore(' ')
        val readbackSha = Shell.exec("head -c $imgSize $devPath | sha256sum").out.trim().substringBefore(' ')

        if (fileSha == readbackSha && fileSha.isNotEmpty()) {
            if (fileSha == expectedSha) {
                return readbackSha
            }
            throw IllegalStateException("镜像哈希与预期不符")
        }

        onProgress("校验失败，尝试回滚")
        rollback(slot, onProgress)
        throw IllegalStateException("写入后读回校验失败，已尝试回滚")
    }

    /**
     * 从原厂基准备份恢复指定槽位的 DTBO 分区。
     */
    fun rollback(slot: String, onProgress: (String) -> Unit = {}) {
        val backup = factoryBackup(slot)
        val backupPath = backup?.path
            ?: throw IllegalStateException("没有 dtbo_$slot 的原厂基准备份，无法回滚")
        onProgress("从备份还原 dtbo_$slot")
        val res = Shell.exec("dd if='$backupPath' of=$PART/dtbo_$slot bs=4M 2>&1", 300)
        if (!res.ok) {
            val detail = res.err.ifBlank { res.out }
            throw IllegalStateException("回滚失败: $detail")
        }
        Shell.exec("sync")
        onProgress("回滚完成")
    }
}
