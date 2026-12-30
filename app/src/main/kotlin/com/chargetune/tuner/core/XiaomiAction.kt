package com.chargetune.tuner.core

/** Supported operations for our own controller. No scripts or paths supplied by other modules. */
internal sealed interface XiaomiAction {
    data class Mode(val id: String) : XiaomiAction
    data class Lock(val locked: Boolean) : XiaomiAction
    class Edit(val name: String, val original: String, val bytes: ByteArray) : XiaomiAction

    fun command(s: ModuleStatus): String {
        check(s.builtin) { "未连接内置小米定制温控" }
        if (this is Mode && id == "official") return "mode official"
        check(s.xiaomiError != "external") { "独立 Eclipse 正在运行，请先恢复官方" }
        return when (this) {
            is Mode -> {
                require(Thermal.modeOf(id) != null)
                "mode $id"
            }
            is Lock -> {
                check(s.xiaomiSlot != null && s.xiaomiLock != locked)
                "lock ${if (locked) 1 else 0}"
            }
            is Edit -> {
                check(s.xiaomiSlot != null)
                require(Thermal.validName(name) && original.matches(Regex("[0-9a-f]{64}")))
                require(bytes.size in 1..Thermal.MAX_CONFIG)
                "edit $name $original ${Shell.sha256(bytes)}"
            }
        }
    }

    fun matches(s: ModuleStatus): Boolean = s.ok && when (this) {
        is Mode -> if (id == "official") s.xiaomiSlot == null && s.eclipse in listOf("none", "official")
            else s.builtin && s.eclipse == id
        is Lock -> s.builtin && s.xiaomiSlot != null && s.xiaomiLock == locked
        is Edit -> s.builtin && s.xiaomiSlot != null
    }
}
