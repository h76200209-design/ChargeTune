package com.chargetune.tuner.core

/**
 * Keep a single unambiguous baseline per firmware and slot. Before each dd, record
 * both the old hash and the intended hash. On interruption only those endpoints
 * are trusted; a partial image or an unrelated OTA can never qualify.
 */
internal data class RestoreRecord(
    val buildKey: String, val slot: String, val size: Long, val first: String,
    val current: String = first, val pending: String? = null,
) {
    init {
        require(slot == "a" || slot == "b")
        require(size in 1024L..DeviceTree.MAX_BYTES.toLong())
        require(listOfNotNull(buildKey, first, current, pending).all { HASH.matches(it) })
    }

    fun recognizes(sha: String) = sha == current || sha == pending || sha == first
    fun sameDevice(key: String, active: String, bytes: Long) =
        key == buildKey && active == slot && size == bytes

    fun begin(from: String, to: String): RestoreRecord {
        require(recognizes(from) && to != from)
        return copy(current = from, pending = to)
    }

    fun finish(actual: String): RestoreRecord {
        require(actual == current || actual == pending)
        return copy(current = actual, pending = null)
    }

    fun encode() = "ct2 $buildKey $slot $size $first $current ${pending ?: "-"}\n"

    companion object {
        val HASH = Regex("[a-f0-9]{64}")
        fun parse(text: String): RestoreRecord? = runCatching {
            val parts = text.removeSuffix("\n").split(' ')
            require(parts.size == 7 && parts[0] == "ct2")
            RestoreRecord(parts[1], parts[2], parts[3].toLong(), parts[4], parts[5], parts[6].takeUnless { it == "-" })
        }.getOrNull()

        fun slotFrom(text: String): String {
            val ids = text.lines().map { it.trim() }.filter { it.isNotEmpty() }
            if (ids.any { it !in listOf("a","b","_a","_b") }) return ""
            return ids.map { it.removePrefix("_") }.distinct().singleOrNull().orEmpty()
        }

        fun identity(device: String, model: String, fingerprint: String, incremental: String): String? {
            val parts = listOf(device, model, fingerprint, incremental)
            if (parts.any { it.isBlank() || it.equals("unknown", true) || '\n' in it || '\u0000' in it }) return null
            return Shell.sha256(parts.joinToString("\u0000").toByteArray(Charsets.UTF_8))
        }
    }
}
