package com.chargetune.tuner.core

import java.nio.ByteBuffer

private const val QUICK = "mca_strategy_quick_charge"
private const val PD_CLASS = "mca_protocol_pd_class"
private const val JEITA = "mca_buckchg_jeita"
private const val GLOBAL = "mca_quick_charge_batt_para_gbl"
private const val GAUGE = "strategy-fg"
private const val SECOND = "mca_buckchg_jeita_second_para"
private const val JEITA_GLOBAL = "mca_buckchg_jeita_gbl_para"
private val curveName = Regex("(normal|ffc)_para_(atl|lwn|cos)_[0-9]+_[0-9]+")
private val mcaNodes = setOf(QUICK, PD_CLASS, JEITA, GLOBAL, GAUGE, SECOND, JEITA_GLOBAL)
private val mcaKeys = setOf(
    "compatible", "charge-full-design", "model-name", "adapt_power", "max_power", "div_max_curr",
    "div_single_curr", "non_mi_pps_max_curr", "gl_third_pps_ibus_max", "gl_third_pps_ibat_limit",
    "batt_para", "temp_para", "batt_para_atl", "batt_para_cos", "batt_para_lwn", "jeita_para",
    "jeita_para_ffc", "has-global-batt-para", "has-second-batt-para", "third_pps_switch_pmic",
    "support-third-pps-power",
)

/** Keep only direct MCA properties. Override subtrees on shared boards are outside the writable set. */
internal class McaSource {
    val fields = mutableListOf<McaProperty>()
    var shared = false
        private set

    fun collect(stack: List<String>, key: String, data: ByteArray, offset: Int, len: Int) {
        if (stack.size == 2 && stack[1] == "__symbols__" && key in mcaNodes) {
            // Validate the symbol links separately from the node's name and compatible string.
        } else {
            if (stack.size < 4 || stack[2] != "__overlay__" || stack[3] !in mcaNodes) return
            if (stack.size == 5) {
                if (stack.last().endsWith("_override")) shared = true
                return
            }
            if (key !in mcaKeys && !curveName.matches(key)) return
        }
        require(fields.size < 512 && len in 0..4096) { "MCA 表数量或属性大小异常" }
        fields += McaProperty(stack.joinToString("/"), key, offset, data.copyOfRange(offset, offset + len))
    }
}

internal class McaProperty(val path: String, val name: String, val offset: Int, val raw: ByteArray) {
    val node = path.substringAfterLast('/')
    fun numbers(count: Int): List<Int> {
        require(raw.size == count * 4) { "$node/$name 不是预期的数值表" }
        val buf = ByteBuffer.wrap(raw)
        return List(count) { buf.int }
    }
    fun strings(): List<String> {
        require(raw.lastOrNull()?.toInt() == 0 && raw.all { it.toInt() == 0 || it.toInt() in 32..126 }) {
            "$node/$name 不是预期的文本表"
        }
        return String(raw, Charsets.US_ASCII).dropLast(1).split('\u0000')
    }
}

private data class McaTable(val field: McaProperty, val width: Int) {
    val rows = field.strings().chunked(width)
    val active: List<Int>
    init {
        require(rows.size in 2..32 && rows.all { it.size == width }) { "${field.name} 表宽不匹配" }
        for ((index, row) in rows.withIndex()) {
            require(row.take(7).all { it.toIntOrNull() != null } && row[0].toInt() < row[1].toInt() &&
                row[4].toInt() in 0..18000 && voltage(row) in 3000..4700 &&
                (index == 0 || rows[index-1][1].toInt() == row[0].toInt())) { "${field.name} 第 ${index+1} 段无效" }
        }
        active = rows.indices.filter { rows[it][4].toInt() > 0 }
        require(active.isNotEmpty() && active.last() - active.first() + 1 == active.size) { "${field.name} 的充电段不连续" }
    }
    fun voltage(row: List<String>) = if (width == 11) maxOf(row[5].toInt(), row[6].toInt()) else row[5].toInt()
}

private fun List<String>.encode() = joinToString("\u0000", postfix = "\u0000")

private fun decimalLimit(original: String, value: Int): String {
    val old = original.toInt()
    require(value in 0..old) { "MCA 电流只能下调" }
    return if (old == value) original else value.toString()
}

/** Shape-checked P11/P12X current ceilings. Voltage, protection flags and stop bands remain intact. */
internal class McaPolicy(overlay: Overlay) {
    companion object {
        fun model(text: String): String? {
            val tokens = text.lowercase().split(' ')
            return if ("sm8750" in tokens) listOf("annibale", "warsaw").singleOrNull { it in tokens } else null
        }
        const val NORMAL = "正常功率"
        const val HOT = "高温功率"
        const val START = "降功率温度"
        const val POWER = "协议功率"
        const val CURRENT = "快充电流"
        const val PPS = "第三方 PPS"
        const val BUS = "PPS 输入"
        const val BATTERY = "PPS 电池"
    }
    val id = requireNotNull(model(overlay.model))
    val ultra = id == "warsaw"
    val label = if (ultra) "红米 K90 Ultra · 至尊版" else "红米 K90"
    val entry = overlay.index
    val shared = overlay.mca.shared
    val capacity = if (ultra) 8550 else 7100
    private val props = overlay.mca.fields.associateBy { it.node to it.name }
    private fun get(node: String, key: String) = props[node to key] ?: error("缺少 $node/$key")
    private fun value(node: String, key: String) = get(node, key).numbers(1).single()
    private fun text(node: String, key: String) = get(node, key).strings().single()
    private val tables: List<McaTable>
    val maxWatts = value(QUICK, "max_power") / 1000
    val maxCurrent = get(QUICK, "div_max_curr").numbers(3).last()
    val ppsMax = get(QUICK, "non_mi_pps_max_curr").numbers(3).last()
    val ppsBus = props[QUICK to "gl_third_pps_ibus_max"]?.numbers(1)?.single()
    val ppsBattery = props[QUICK to "gl_third_pps_ibat_limit"]?.numbers(1)?.single()
    val thirdPps = props[QUICK to "support-third-pps-power"]?.raw?.isEmpty() == true &&
        props[QUICK to "third_pps_switch_pmic"]?.numbers(1)?.single() == 1
    val lastTemperature: Int
    val displayRows: List<ParaRow>
    val singleBand get() = tables.any { it.field.name == "temp_para" }

    /** Snap down per table. Never move a voltage transition or a stop threshold. */
    fun actualStarts(request: Int): List<Int> = tables.mapNotNull { table ->
        if (table.field.name == "temp_para") return@mapNotNull null
        table.active.firstOrNull { table.rows[it][1].toInt() > request }?.let { table.rows[it][0].toInt() }
    }.distinct().sorted()

    init {
        require(props.size == overlay.mca.fields.size) { "重复的 MCA 节点或属性" }
        require(overlay.field("", "xiaomi,miboard-id")?.values == listOf(if (ultra) 12 else 11, 0) &&
            value(GAUGE, "charge-full-design") == capacity &&
            text(GAUGE, "model-name") == if (ultra) "P12X_8550mah_100w" else "P11_7100mah_100w") {
            "主板或电芯与 $label 不匹配，不能只凭设备代号选择配置"
        }
        val root = get(QUICK, "compatible").path.substringBeforeLast('/')
        val bindings = mapOf(QUICK to "mca,quick_charger", JEITA to "mca,buckchg_jeita",
            PD_CLASS to "mca,protocol_pd", GAUGE to "xiaomi,strategy_fg")
        for ((node, expected) in bindings) {
            require(text(node, "compatible") == expected) { "$node 驱动绑定不同" }
        }
        val jeita = if (ultra) SECOND else JEITA_GLOBAL
        val nodes = listOf(QUICK, JEITA, jeita) + if (ultra) emptyList() else listOf(GLOBAL)
        require(nodes.all { text("__symbols__", it) == "$root/$it" } &&
            props.values.all { it.node == "__symbols__" || it.path == "$root/${it.node}" }) { "MCA 符号与节点路径不一致" }
        val flag = if (ultra) "has-second-batt-para" else "has-global-batt-para"
        require(get(JEITA, flag).raw.isEmpty()) { "无法验证第二套 JEITA 选择" }
        val selector = get(QUICK, "batt_para").strings()
        val custom = !ultra && selector == listOf("0", "atl", "temp_para", "0", "lwn", "temp_para")
        val standard = listOf("0", "atl", "batt_para_atl", "0", if (ultra) "coslight" else "lwn",
            if (ultra) "batt_para_cos" else "batt_para_lwn")
        require(custom || selector == standard) { "不支持的电芯选择表" }
        tables = buildList {
            for (node in listOf(JEITA, jeita)) {
                add(McaTable(get(node, "jeita_para"), 8))
                add(McaTable(get(node, "jeita_para_ffc"), 8))
            }
            add(McaTable(get(QUICK, "batt_para_atl"), 11))
            add(McaTable(get(QUICK, if (ultra) "batt_para_cos" else "batt_para_lwn"), 11))
            if (!ultra) add(McaTable(get(GLOBAL, "batt_para_lwn"), 11))
            if (custom) add(McaTable(get(QUICK, "temp_para"), 11))
        }
        lastTemperature = minOf(52, tables.minOf { it.rows[it.active.last()][1].toInt() - 1 })
        require(lastTemperature >= 30 && maxWatts in 1..120 && maxCurrent in 1..30000) { "MCA 温度或协议参数超出范围" }
        displayRows = tables.first { it.field.name == "batt_para_atl" }.rows.map {
            ParaRow(it[0].toInt(), it[1].toInt(), it[4].toInt())
        }
    }

    fun plan(input: Map<String, String>): List<Edit> {
        fun number(key: String, max: Int, min: Int = 1): Int? {
            val raw = input[key]?.trim().orEmpty()
            if (raw.isEmpty()) return null
            return raw.toIntOrNull()?.takeIf { it in min..max } ?: error("$key 应为 $min–$max 的整数")
        }
        val normal = number(NORMAL, 70)
        val hot = number(HOT, 70)
        val start = number(START, lastTemperature, 30) ?: 45.coerceAtMost(lastTemperature)
        require(hot == null || normal == null || hot <= normal) { "高温功率不能超过正常功率" }
        require(hot != null || input[START].isNullOrBlank()) { "请同时输入高温功率" }
        val watts = number(POWER, maxWatts)
        val current = number(CURRENT, maxCurrent)
        val edits = mutableListOf<Edit>()

        fun clamp(node: String, name: String, limit: Int?, count: Int = 1, scale: Int = 1) {
            if (limit == null) return
            val p = get(node, name)
            val old = p.numbers(count)
            require(old.all { it in 0..120000 }) { "无效的 $name" }
            val values = old.map { minOf(it, limit * scale) }
            if (old == values) return
            val unit = if (name == "max_power" || name == "adapt_power") "W" else "mA"
            fun label(v: List<Int>) = v.joinToString(" / ") { (it / scale).toString() } + " $unit"
            edits += Edit(Cells(p.path, p.name, p.offset, old), values, Change(node, name, label(old), label(values)))
        }
        clamp(PD_CLASS, "max_power", watts)
        clamp(QUICK, "max_power", watts, scale = 1000)
        clamp(GAUGE, "adapt_power", watts)
        for (name in listOf("div_single_curr", "div_max_curr")) clamp(QUICK, name, current, 3)
        val pps = listOfNotNull(current, number(PPS, ppsMax)).minOrNull()
        clamp(QUICK, "non_mi_pps_max_curr", pps, 3)
        clamp(QUICK, "gl_third_pps_ibus_max", number(BUS, ppsBus ?: 0))
        clamp(QUICK, "gl_third_pps_ibat_limit", number(BATTERY, ppsBattery ?: 0))

        fun editText(prop: McaProperty, values: List<String>, label: String) {
            val old = prop.strings()
            if (old == values) return
            val indices = old.indices.filter { old[it] != values[it] }
            fun describe(list: List<String>) = indices.map { list[it].toInt() }.distinct().joinToString(" / ")
            edits += Edit(Cells(prop.path, prop.name, prop.offset, emptyList()), emptyList(),
                Change(prop.node, "${prop.name} · $label", describe(old), describe(values)), old.encode(), values.encode())
        }

        // The original UI adds 10 W once. Apply it to table goals only, never to explicit protocol ceilings.
        val curves = mutableMapOf<McaProperty, Int>()
        if (normal != null || hot != null || current != null) for (table in tables) {
            val rows = table.rows.map { it.toMutableList() }
            val active = table.active
            for (i in active) {
                val row = rows[i]
                val target = if (hot != null && table.field.name != "temp_para" && row[1].toInt() > start) hot else normal
                val cap = if (target == null) Int.MAX_VALUE else minOf(17600, (target + 10) * 1_000_000 / table.voltage(row))
                val old = row[4].toInt()
                val next = minOf(old, cap, current ?: old)
                row[4] = decimalLimit(row[4], next)
                if (table.width == 11) for (ref in row.subList(7,9)) {
                    if (ref == "null" || !curveName.matches(ref)) continue
                    val curve = get(table.field.node, ref)
                    curves[curve] = maxOf(curves[curve] ?: 0, next)
                }
            }
            editText(table.field, rows.flatten(), "电流 mA")
        }
        for ((curve, cap) in curves) {
            val old = curve.strings()
            require(old.size in 3..192 && old.size % 3 == 0 && old.all { it.toIntOrNull() in 0..65535 }) {
                "不支持的阶段曲线 ${curve.name}"
            }
            val values = old.mapIndexed { index, value ->
                if (index % 3 == 0 || index == old.lastIndex) value else decimalLimit(value, minOf(value.toInt(), cap))
            }
            editText(curve, values, "电流 mA")
        }
        require(edits.isNotEmpty()) { "没有可下调的变化，请检查填写的上限" }
        return edits
    }
}
