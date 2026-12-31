package com.chargetune.tuner.core

internal object Dashboard {
    val initial = listOf("power", "live", "trend")

    fun order(raw: String?): List<String> = raw?.split(',')?.takeIf {
        it.size == initial.size && it.toSet() == initial.toSet()
    } ?: initial

    fun move(order: List<String>, id: String, to: Int): List<String> {
        if (id !in order || to !in order.indices) return order
        return order.toMutableList().apply { remove(id); add(to, id) }
    }
}
