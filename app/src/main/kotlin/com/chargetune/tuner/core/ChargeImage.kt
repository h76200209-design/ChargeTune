package com.chargetune.tuner.core

import java.nio.ByteBuffer

internal const val MITIGATION = "qcom,thermal-mitigation"
internal const val SCREEN = "oplus_spec,led_on-fccmax-ma"
internal const val LOW = "oplus_spec,fccmax-ma-lv"
internal const val HIGH = "oplus_spec,fccmax-ma-hv"
internal const val PD = "oplus_spec,pd-iclmax-ma"
internal const val QC = "oplus_spec,qc-iclmax-ma"
internal const val PROTOCOL = "oplus,curr_max_ma"

internal data class BatteryTable(
    val entry: Int,
    val variant: String,
    val temperatures: List<Int>,
    val fv: List<Int>,
    val wired: List<Cells>,
    val protocols: Map<String, Cells>,
) {
    val screenCurrents get() = wired.first { it.name == SCREEN }.values
}

internal class ChargeProfile(
    val id: String,
    val name: String,
    val levels: Map<Int, Cells> = emptyMap(),
    val batteries: List<BatteryTable> = emptyList(),
    val mca: McaPolicy? = null,
) {
    val xiaomi get() = levels.isNotEmpty() || mca != null
    val indices = when {
        mca != null -> listOf(mca.entry)
        xiaomi -> levels.keys.toList()
        else -> batteries.map { it.entry }.distinct()
    }
    val currentsMa = levels.values.firstOrNull()?.values.orEmpty().map { it / 1000 }
    val variants = batteries.distinctBy { it.variant }
    val thresholds = batteries.flatMap { it.temperatures }.distinct().sorted()
        .filter { it in 300..500 && it % 10 == 0 && batteries.all { b -> it in b.temperatures } }.map { it / 10 }
}

/** All offsets refer to a specific immutable source SHA-256. */
internal class ChargeImage private constructor(
    val sha: String,
    val payloadSize: Int,
    val entryCount: Int,
    val integrity: DtboIntegrity,
    val profiles: List<ChargeProfile>,
    val bareMca: Boolean = false,
) {
    val payloadOnly get() = !bareMca && (!integrity.fullImage || !profiles.first().xiaomi)

    fun permitsFlash(profile: ChargeProfile, device: String): Boolean =
        profile in profiles && profile.xiaomi && profile.mca?.shared != true && profile.id.equals(device, ignoreCase = true) &&
            integrity.kind == Integrity.HASH && integrity.exactPayload && !payloadOnly &&
            integrity.fingerprint.substringBefore(':').substringAfterLast('/') == profile.id

    companion object {
        private val xiaomi = mapOf("nuwa" to "小米 13 Pro", "odin" to "小米 MIX 4")
        private val realme = listOf("24600", "24671", "24670")

        fun inspect(data: ByteArray): ChargeImage? {
            val tree = DeviceTree.read(data) ?: return null
            val miEntries = tree.entries.filter { entry ->
                xiaomi.keys.any { id -> entry.model.split(' ').any { it.equals(id, true) } }
            }
            val targets = tree.entries.mapNotNull { entry ->
                val project = entry.field("", "oplus,project-id")?.values?.singleOrNull()?.toString()
                val ace = entry.fields.any {
                    it.path.endsWith("/__overlay__/oplus_devinfo/main-sub") &&
                        it.name == "match-projects" && it.values == listOf(25815)
                }
                when {
                    project in realme -> project!! to entry
                    ace -> "25815" to entry
                    else -> null
                }
            }
            val redmi = tree.entries.filter { McaPolicy.model(it.model) != null }
            if (redmi.isNotEmpty()) {
                require(redmi.size == 1 && tree.entries.size == 1 && miEntries.isEmpty() && targets.isEmpty() &&
                    ByteBuffer.wrap(data).getInt(16) == 1) { "红米 MCA 镜像需要唯一的设备树条目" }
                val mca = McaPolicy(redmi.single())
                val profile = ChargeProfile(mca.id, mca.label, mca = mca)
                return ChargeImage(Shell.sha256(data), tree.size, 1, DtboIntegrity.read(data, tree.size),
                    listOf(profile), bareMca = data.size == tree.size)
            }
            if (miEntries.isEmpty() && targets.isEmpty()) return null
            val integrity = DtboIntegrity.read(data, tree.size)
            val profiles = if (miEntries.isNotEmpty()) {
                require(targets.isEmpty()) { "镜像含冲突的平台标记" }
                xiaomi.mapNotNull { (id, name) ->
                    val entries = miEntries.filter { e -> e.model.split(' ').any { it.equals(id, true) } }
                    if (entries.isEmpty()) return@mapNotNull null
                    val tables = entries.associate { e ->
                        val field = e.fields.singleOrNull { it.name == MITIGATION && it.path in e.batteryTargets }
                            ?: error("${name} 条目 #${e.index} 无法唯一确认充电限流表")
                        require(field.values.size in 2..32 && field.values.all { it in 1000..30000000 && it % 1000 == 0 } &&
                            field.values.zipWithNext().all { (a, b) -> a > b }) { "不支持的限流表格式" }
                        e.index to field
                    }
                    require(tables.values.map { it.values }.distinct().size == 1) { "同机型各条目的限流表不同，已停止合并" }
                    ChargeProfile(id, name, levels = tables)
                }
            } else {
                (listOf("25815") + realme).mapNotNull { id ->
                    val entries = targets.filter { it.first == id }.map { it.second }
                    if (entries.isEmpty()) return@mapNotNull null
                    val name = if (id == "25815") "一加 Ace 6 至尊版" else "真我 GT7 Pro"
                    ChargeProfile(id, name, batteries = entries.flatMap { oplus(it) })
                }
            }
            return ChargeImage(Shell.sha256(data), tree.size, tree.entries.size, integrity, profiles)
        }

        private fun oplus(entry: Overlay): List<BatteryTable> {
            fun node(name: String, property: String): String = entry.fields.singleOrNull {
                it.path.endsWith("/__overlay__/oplus,$name") && it.name == property
            }?.path ?: error("条目 #${entry.index} 缺少唯一的 $name 节点")
            val wired = node("wired", SCREEN)
            val comm = node("comm", "oplus_spec,batt-them-thr")
            val ufcs = node("ufcs_charge", PROTOCOL)
            val pps = node("pps_charge", PROTOCOL)
            val variants = entry.fields.filter { it.name == SCREEN && it.path.startsWith("$wired/silicon_p_") }
                .map { it.path.removePrefix(wired) }
            return (listOf("") + variants).map { suffix ->
                require(suffix.isEmpty() || suffix.matches(Regex("/silicon_p_[a-zA-Z0-9_]+")))
                fun field(path: String, name: String) = entry.field(path + suffix, name)
                    ?: error("条目 #${entry.index} $suffix 缺少 $name 或存在重复属性")
                val temps = field(comm, "oplus_spec,batt-them-thr").values
                val fv = field(comm, "oplus_spec,fv-mv").values
                val rows = listOf(SCREEN, LOW, HIGH).map { field(wired, it) }
                val protocols = mapOf(
                    "PD" to field(wired, PD), "QC" to field(wired, QC),
                    "UFCS" to field(ufcs, PROTOCOL), "PPS" to field(pps, PROTOCOL),
                )
                val width = temps.size + 1
                require(width in 3..16 && temps.zipWithNext().all { (a, b) -> a < b } &&
                    temps.all { it in -500..1000 && it % 10 == 0 } && fv.size == width &&
                    rows[0].values.size == width && rows.drop(1).all { it.values.size == width * 7 } &&
                    rows.all { r -> r.values.all { it in 0..30000 } } &&
                    protocols.values.all { it.values.singleOrNull() in 1..30000 }
                ) { "条目 #${entry.index} 的温区或电流矩阵不匹配" }
                BatteryTable(entry.index, suffix.removePrefix("/").ifEmpty { "标准" }, temps, fv, rows, protocols)
            }
        }
    }
}

internal data class Edit(val field: Cells, val newValues: List<Int>, val change: Change,
    val oldText: String? = null, val newText: String? = null)

/** Xiaomi levels use µA. OPlus temperature breaks are in tenths of a degree and FCC in mA. */
internal object ChargeEditor {
    fun plan(profile: ChargeProfile, input: Map<String, String>): List<Edit> {
        profile.mca?.let { return it.plan(input) }
        val edits = mutableListOf<Edit>()
        fun number(key: String, range: IntRange): Int? {
            val text = input[key]?.trim().orEmpty()
            if (text.isEmpty()) return null
            return text.toIntOrNull()?.takeIf { it in range }
                ?: throw IllegalArgumentException("$key 应为 ${range.first}–${range.last} 的整数")
        }
        fun add(field: Cells, values: List<Int>, label: String) {
            if (values == field.values) return
            val unit = if (field.name == MITIGATION) 1000 else 1
            val indices = values.indices.filter { values[it] != field.values[it] }
            fun summary(list: List<Int>) = indices.map { list[it] / unit }.distinct().joinToString(" / ") + " mA"
            val change = Change(label, "${field.name}（${indices.size} 处）", summary(field.values), summary(values))
            edits += Edit(field, values, change)
        }

        if (profile.xiaomi) {
            val old = profile.currentsMa
            val new = old.mapIndexed { i, value -> number("档位 ${i + 1}", 1..old.first()) ?: value }
            require(new.zipWithNext().all { (a, b) -> a > b }) { "各档电流必须逐档递减" }
            profile.levels.forEach { (index, field) ->
                add(field, new.map { it * 1000 }, "#$index ${profile.id}")
            }
        } else {
            val normal = number("有线电流", 1..30000)
            val hot = number("高温电流", 1..30000)
            val start = number("高温起点", 30..50) ?: 45
            require(hot == null || start in profile.thresholds) { "高温起点可选 ${profile.thresholds.joinToString()} °C" }
            require(hot == null || normal == null || hot <= normal) { "高温电流不能高于常温" }
            for (battery in profile.batteries) {
                val label = "#${battery.entry} ${battery.variant}"
                for (field in battery.wired) {
                    val capped = field.values.mapIndexed { i, value ->
                        val col = i % (battery.temperatures.size + 1)
                        val low = battery.temperatures.getOrNull(col - 1) ?: Int.MIN_VALUE
                        val cap = if (low >= start * 10) hot ?: normal else normal
                        minOf(value, cap ?: value)
                    }
                    add(field, capped, label)
                }
                for ((protocol, field) in battery.protocols) {
                    val cap = number(protocol, 1..30000) ?: continue
                    add(field, listOf(minOf(cap, field.values.single())), "$label $protocol")
                }
            }
        }
        require(edits.isNotEmpty()) { "没有可应用的变化，请调整目标值" }
        return edits
    }

    /** Takes ownership of the local byte array. The original partition and imported file are never edited. */
    fun generate(source: ByteArray, image: ChargeImage, profile: ChargeProfile, input: Map<String, String>): ByteArray {
        require(profile in image.profiles && Shell.sha256(source) == image.sha) { "源镜像已更换，请重新读取" }
        val edits = plan(profile, input)
        val output = if (image.payloadOnly) source.copyOf(image.payloadSize) else source
        val buf = ByteBuffer.wrap(output)
        edits.forEach { edit ->
            if (edit.oldText != null) {
                val replacement = requireNotNull(edit.newText).toByteArray(Charsets.US_ASCII)
                val offset = edit.field.offset
                val old = edit.oldText.length
                check(replacement.size <= old && buf.getInt(offset - 8) == old &&
                    String(output, offset, old, Charsets.US_ASCII) == edit.oldText) { "原始 MCA 表校验失败" }
                // Keep later offsets fixed. Shrinking a property releases complete FDT_NOP words.
                val oldSpan = (old + 3) and -4
                val newSpan = (replacement.size + 3) and -4
                buf.putInt(offset - 8, replacement.size)
                output.fill(0, offset, offset + oldSpan)
                replacement.copyInto(output, offset)
                for (p in newSpan until oldSpan step 4) buf.putInt(offset + p, 4)
            }
            edit.newValues.forEachIndexed { i, value ->
                val offset = edit.field.offset + i * 4
                check(buf.getInt(offset) == edit.field.values[i]) { "原始属性校验失败" }
                buf.putInt(offset, value)
            }
        }
        if (!image.payloadOnly && !image.bareMca) {
            image.integrity.updateHash(output)
            check(DtboIntegrity.read(output, image.payloadSize).kind == Integrity.HASH) { "生成后 AVB 摘要不符" }
        }
        if (profile.mca != null) {
            check(ChargeImage.inspect(output)?.profiles?.singleOrNull()?.id == profile.id) { "输出 MCA 结构校验失败" }
        }
        return output
    }
}
