package com.chargetune.tuner.core

/**
 * DTBO 分区管理、备份、刷写与安全回滚核心模块。
 *
 * 所有原厂基准与历史镜像均保存于 `/data/adb/chargetune`，
 * 刷入分区前执行容量边界检查，刷入后自动执行 `sync` 与 `sha256sum` 读回校验，
 * 若校验失败将立即自动从本次写入前的备份尝试回滚。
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
        val buildKey: String? = null,
        val canRestore: Boolean = false,
    )

    private fun backupDir(): String = "/data/adb/chargetune"

    /**
     * 确保备份目录存在并返回其路径。
     */
    fun backupDirPath(): String {
        val dir = backupDir()
        Shell.exec("umask 077; [ ! -L '$dir' ] && mkdir -p '$dir'").require()
        return dir
    }

    /**
     * 只接受系统报告的 a/b 槽位。无法确认时保持只读。
     */
    fun activeSlot(): String {
        val result = Shell.exec("getprop ro.boot.slot_suffix; getprop ro.boot.slot", 8)
        return if (result.ok) RestoreRecord.slotFrom(result.out) else ""
    }

    private fun devicePath(slot: String): String {
        require(slot in listOf("a", "b") && activeSlot() == slot) { "当前槽位无法确认，请刷新环境" }
        return "$PART/dtbo_$slot"
    }

    fun projectId(): String? = Shell.exec(
        "getprop ro.boot.prjname; getprop ro.boot.project_name; cat /proc/oplusVersion/prjName 2>/dev/null"
    ).out.lines().map { it.trim() }.firstOrNull { it.matches(Regex("[0-9]{5}")) }

    private fun hash(path: String): String =
        Shell.exec("sha256sum ${Shell.quote(path)}").require().trim().substringBefore(' ').also {
            check(it.matches(Regex("[0-9a-f]{64}"))) { "无法确认文件哈希" }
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

    private fun buildKey(): String? {
        val props = Shell.exec("getprop ro.product.device; getprop ro.product.model; " +
            "getprop ro.build.fingerprint; getprop ro.build.version.incremental", 8)
        val lines = props.out.trimEnd().lines().map { it.trim() }
        if (!props.ok || lines.size != 4) return null
        return RestoreRecord.identity(lines[0], lines[1], lines[2], lines[3])
    }

    private fun recordPath(key: String, slot: String) = "${backupDir()}/restore_${slot}_$key.txt"
    private fun imagePath(slot: String, sha: String) = "${backupDir()}/stock_dtbo_${slot}_$sha.img"

    /** Commit only a complete, private, hash-verified file in the same directory. */
    private fun stage(path: String, bytes: ByteArray, overwrite: Boolean) {
        val tmp = "$path.${java.util.UUID.randomUUID()}.tmp"
        val sha = Shell.sha256(bytes)
        val condition = if (overwrite) "[ ! -L '$path' ]" else "[ ! -e '$path' ] && [ ! -L '$path' ]"
        val cmd = "umask 077; trap 'rm -f \"${tmp}\"' EXIT; " +
            "set -C; cat > '$tmp' && h=\$(sha256sum '$tmp') && [ \"\${h%% *}\" = '$sha' ] && " +
            "$condition && mv -f '$tmp' '$path'"
        Shell.exec(cmd, 100, stdin = bytes).require()
        check(hash(path) == sha) { "写入后校验失败，原有备份未作为恢复依据" }
    }

    private fun load(key: String, slot: String, size: Long): RestoreRecord? {
        val path = recordPath(key, slot)
        val read = Shell.exec("if [ -L '$path' ]; then exit 1; elif [ ! -e '$path' ]; then echo absent; " +
            "else [ -f '$path' ] && cat '$path'; fi", 10).require()
        if (read.trim() == "absent") return null
        return RestoreRecord.parse(read)?.takeIf { it.sameDevice(key, slot, size) }
            ?: error("恢复记录与本机不符，已停用写入")
    }

    private fun remember(record: RestoreRecord, overwrite: Boolean = true) {
        stage(recordPath(record.buildKey, record.slot), record.encode().toByteArray(), overwrite)
    }

    private fun verified(path: String, size: Long, sha: String): Boolean {
        if (!Shell.exec("[ -f '$path' ] && [ ! -L '$path' ]").ok) return false
        return Shell.fileSize(path) == size && hash(path) == sha
    }

    @Synchronized
    fun factoryBackup(slot: String): BackupInfo? {
        val dev = devicePath(slot)
        val key = buildKey() ?: return null
        val size = capacity(dev)
        val record = load(key, slot, size) ?: return null
        val path = imagePath(slot, record.first)
        if (!verified(path, size, record.first)) return null
        val actual = hash(dev)
        if (!record.recognizes(actual)) return null
        return BackupInfo(path, size, record.first, dev, key, actual != record.first)
    }

    @Synchronized
    fun readAndBackup(slot: String, onProgress: (String) -> Unit = {}): BackupInfo {
        val dev = devicePath(slot)
        val size = capacity(dev)
        val key = buildKey()
        onProgress("读取分区 dtbo_$slot")
        val bytes = Shell.readFileBytes(dev, size.toInt())
        check(bytes.size.toLong() == size) { "分区读取不完整" }
        val sha = Shell.sha256(bytes)
        backupDirPath()
        val path = imagePath(slot, sha)
        if (!Shell.exists(path)) {
            onProgress("保存本次分区备份")
            stage(path, bytes, overwrite = false)
        }
        check(verified(path, size, sha) && hash(dev) == sha) { "备份校验失败或读取期间分区已发生变化" }
        // Preserve old unversioned factory files. They do not identify their firmware.
        val bound = key?.takeIf {
            val record = load(it, slot, size)
            if (record == null) {
                check(buildKey() == it && activeSlot() == slot) { "系统版本或槽位已变化" }
                remember(RestoreRecord(it, slot, size, sha), overwrite = false)
                true
            } else record.recognizes(sha) && verified(imagePath(slot, record.first), size, record.first)
        }
        return BackupInfo(path, size, sha, dev, bound)
    }

    private fun capacity(device: String): Long {
        val size = Shell.exec("blockdev --getsize64 $device").require().trim().toLongOrNull()
        return size?.takeIf { it in 1024L..DeviceTree.MAX_BYTES.toLong() }
            ?: error("无法确认分区容量 $device")
    }

    private class WriteUncertain(message: String) : IllegalStateException(message)

    private fun writeAndCheck(device: String, image: String, sha: String, progress: (String) -> Unit) {
        val result = Shell.exec("dd if=${Shell.quote(image)} of='$device' bs=4M 2>&1 && sync", 300)
        if (result.code in 124..127 || result.code >= 128) {
            throw WriteUncertain("写入进程状态未确认，请勿重启或重复刷写。请先核对分区和备份。")
        }
        result.require()
        progress("读回校验")
        check(hash(device) == sha) { "分区读回校验失败" }
    }

    /** Forward writes and rollback share the same preflight, journal and failure recovery. */
    @Synchronized
    fun flash(slot: String, imgPath: String, expectedSha: String, source: BackupInfo,
              onProgress: (String) -> Unit = {}) {
        val device = devicePath(slot)
        val size = capacity(device)
        val key = checkNotNull(buildKey()) { "未取得系统版本，已阻止写入" }
        val record = load(key, slot, size) ?: error("缺少该系统版本的恢复记录")
        check(source.device == device && source.size == size && source.buildKey == key &&
            source.path == imagePath(slot, source.sha256) && record.recognizes(source.sha256)) {
            "来源与本机系统或槽位不符"
        }
        require(RestoreRecord.HASH.matches(expectedSha) && expectedSha != source.sha256) { "镜像未变化或摘要无效" }
        check(verified(imagePath(slot, record.first), size, record.first) &&
            verified(source.path, size, source.sha256)) { "本机备份已变化" }
        check(Shell.fileSize(imgPath) == size && hash(imgPath) == expectedSha) { "生成镜像已发生变化" }
        val journal = record.begin(source.sha256, expectedSha)
        remember(journal)
        check(activeSlot() == slot && buildKey() == key && hash(device) == source.sha256) {
            "分区或固件已变化，请重新读取"
        }
        onProgress("写入分区 dtbo_$slot")
        try {
            writeAndCheck(device, imgPath, expectedSha, onProgress)
        } catch (unknown: WriteUncertain) {
            throw unknown
        } catch (failure: Exception) {
            onProgress("写入失败，恢复操作前备份")
            try {
                check(activeSlot() == slot && buildKey() == key && verified(source.path, size, source.sha256))
                if (runCatching { hash(device) }.getOrNull() != source.sha256)
                    writeAndCheck(device, source.path, source.sha256, onProgress)
            } catch (restore: Exception) {
                error("恢复失败，请勿重启。备份 ${source.path}，${restore.message}")
            }
            remember(journal.finish(source.sha256))
            error("写入失败，已核对操作前的分区内容。${failure.message}")
        }
        remember(journal.finish(expectedSha))
    }

    @Synchronized
    fun rollback(slot: String, onProgress: (String) -> Unit = {}) {
        val target = factoryBackup(slot)?.takeIf { it.canRestore } ?: error("没有可验证的同版本恢复点")
        onProgress("保存回滚前的分区")
        val current = readAndBackup(slot, onProgress)
        check(current.buildKey == target.buildKey) { "系统版本已经变化" }
        flash(slot, target.path, target.sha256, current, onProgress)
        onProgress("回滚完成")
    }
}
