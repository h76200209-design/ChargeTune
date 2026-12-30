package com.chargetune.tuner.core

import java.nio.ByteBuffer

/** Only retain the cells needed by the adapters, never all the camera/display blobs. */
internal data class Cells(val path: String, val name: String, val offset: Int, val values: List<Int>)

internal class Overlay(val index: Int, val size: Int) {
    var nodes = 0
    var model = ""
    var batteryTargets = emptySet<String>()
    val fields = mutableListOf<Cells>()
    val mca = McaSource()

    fun field(path: String, name: String) = fields.singleOrNull { it.path == path && it.name == name }
}

internal data class DeviceTree(val size: Int, val entries: List<Overlay>) {
    companion object {
        const val MAX_BYTES = 64 * 1024 * 1024
        private const val TABLE = 0xd7b7ab1e.toInt()
        private const val FDT = 0xd00dfeed.toInt()
        private val properties = setOf(
            "model", "xiaomi,miboard-id", "battery_charger", "qcom,thermal-mitigation", "oplus,project-id", "match-projects",
            "oplus,batt_capacity_mah", "oplus_spec,batt-them-thr", "oplus_spec,fv-mv",
            "oplus_spec,led_on-fccmax-ma", "oplus_spec,fccmax-ma-lv", "oplus_spec,fccmax-ma-hv",
            "oplus_spec,pd-iclmax-ma", "oplus_spec,qc-iclmax-ma", "oplus,curr_max_ma",
        )

        fun read(data: ByteArray): DeviceTree? {
            require(data.size in 40..MAX_BYTES) { "镜像大小超出范围（最大 64 MiB）" }
            val buf = ByteBuffer.wrap(data)
            if (buf.getInt(0) != TABLE) {
                require(buf.getInt(0) == FDT) { "不是 DTBO 或 FDT 镜像" }
                return null // Standalone FDT is handled by the native engine.
            }
            val size = buf.getInt(4)
            val header = buf.getInt(8)
            val stride = buf.getInt(12)
            val count = buf.getInt(16)
            val first = buf.getInt(20)
            require(size in 32..data.size && header in 32..size && first >= header &&
                stride >= 32 && count in 1..1024 && first + stride.toLong() * count <= size &&
                buf.getInt(28) in 0..1) { "DTBO 条目表损坏或格式不支持" }
            val end = first + stride * count
            val ranges = List(count) { index ->
                val pos = first + stride * index
                val len = buf.getInt(pos)
                val start = buf.getInt(pos + 4)
                require(len in 40..size && start in end..(size - len)) { "条目 #$index 越界" }
                start until start + len
            }
            val sorted = ranges.distinct().sortedBy { it.first }
            require(sorted.zipWithNext().all { (a, b) -> a.last < b.first }) { "设备树条目重叠" }
            // AOSP permits several table entries to refer to one physical DTB.
            return DeviceTree(size, ranges.withIndex().distinctBy { it.value }.map { (i, range) ->
                parse(buf, range.first, range.last + 1 - range.first, i)
            })
        }

        private fun parse(buf: ByteBuffer, base: Int, length: Int, index: Int): Overlay {
            val data = buf.array()
            val tree = Overlay(index, length)
            val total = buf.getInt(base + 4)
            val structure = buf.getInt(base + 8)
            val strings = buf.getInt(base + 12)
            val stringsSize = buf.getInt(base + 32)
            val structSize = buf.getInt(base + 36)
            require(buf.getInt(base) == FDT && total in 40..length && buf.getInt(base + 20) >= 17 &&
                structSize in 12..total && structure in 40..(total - structSize) && structure % 4 == 0 &&
                stringsSize in 1..total && strings in (structure + structSize)..(total - stringsSize)
            ) { "条目 #$index 的 FDT 结构无效或已压缩" }

            fun stringEnd(start: Int, limit: Int): Int {
                var p = start
                while (p < limit && p - start <= 1024 && data[p].toInt() != 0) p++
                require(p < limit && data[p].toInt() == 0) { "FDT 字符串无效" }
                return p
            }

            val stack = ArrayList<String>()
            val names = HashMap<Int, String>()
            val limit = base + structure + structSize
            var cursor = base + structure
            while (cursor <= limit - 4) {
                val token = buf.getInt(cursor)
                cursor += 4
                when (token) {
                    1 -> {
                        val end = stringEnd(cursor, limit)
                        require(stack.size < 64 && (if (stack.isEmpty()) tree.nodes == 0 && end == cursor else end > cursor))
                        stack.add(String(data, cursor, end - cursor, Charsets.US_ASCII))
                        tree.nodes++
                        // Padding is relative to the FDT, not to the partition.
                        cursor += (end - cursor + 4) and -4
                    }
                    2 -> {
                        require(stack.isNotEmpty())
                        stack.removeAt(stack.lastIndex)
                    }
                    3 -> {
                        require(stack.isNotEmpty() && cursor <= limit - 8)
                        val len = buf.getInt(cursor)
                        val key = buf.getInt(cursor + 4)
                        cursor += 8
                        require(key in 0 until stringsSize && len in 0..(limit - cursor)) { "FDT 属性越界" }
                        val name = names.getOrPut(key) {
                            require(names.size < 32768)
                            val p = base + strings + key
                            val end = stringEnd(p, base + strings + stringsSize)
                            String(data, p, end - p, Charsets.US_ASCII)
                        }
                        if (stack.size in 2..5) tree.mca.collect(stack, name, data, cursor, len)
                        if (name in properties && stack.getOrNull(1) != "__local_fixups__") {
                            val path = stack.joinToString("/")
                            when {
                                name == "model" && path.isEmpty() && len in 1..512 ->
                                    tree.model = String(data, cursor, len, Charsets.UTF_8).trimEnd('\u0000')
                                name == "battery_charger" && path == "/__fixups__" && len in 1..8192 ->
                                    tree.batteryTargets = String(data, cursor, len, Charsets.US_ASCII)
                                        .split('\u0000').filter { it.endsWith(":target:0") }
                                        .map { it.removeSuffix(":target:0") + "/__overlay__" }.toSet()
                                name != "model" && name != "battery_charger" && len in 4..1024 && len % 4 == 0 -> {
                                    require(tree.fields.size < 256)
                                    tree.fields.add(Cells(path, name, cursor, List(len / 4) { buf.getInt(cursor + it * 4) }))
                                }
                            }
                        }
                        cursor += (len + 3) and -4
                    }
                    4 -> Unit
                    9 -> {
                        require(tree.nodes > 0 && stack.isEmpty())
                        return tree
                    }
                    else -> error("条目 #$index 的 FDT 标记无效")
                }
            }
            error("条目 #$index 不完整")
        }
    }
}
