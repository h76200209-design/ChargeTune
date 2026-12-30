package com.chargetune.tuner.core

import java.nio.ByteBuffer
import java.security.MessageDigest

enum class Integrity(val label: String) {
    HASH("AVB 摘要一致，无内嵌签名"),
    MISMATCH("原镜像 AVB 摘要不符"),
    SIGNED("AVB 含签名，修改后需重新签名"),
    MTK("联发科证书，修改后需重新签名"),
    UNKNOWN("无可验证的 DTBO 摘要"),
}

/** A valid salted hash alone does not attest to bootloader acceptance. */
internal class DtboIntegrity private constructor(
    val kind: Integrity,
    private val imageSize: Int = 0,
    private val salt: ByteArray = byteArrayOf(),
    private val digestAt: Int = 0,
    val fingerprint: String = "",
    val exactPayload: Boolean = false,
) {
    val fullImage get() = kind == Integrity.HASH || kind == Integrity.MISMATCH

    fun updateHash(bytes: ByteArray) {
        check(fullImage)
        digest(bytes, imageSize, salt).copyInto(bytes, digestAt)
    }

    companion object {
        private fun digest(bytes: ByteArray, size: Int, salt: ByteArray): ByteArray =
            MessageDigest.getInstance("SHA-256").run {
                update(salt)
                update(bytes, 0, size)
                digest()
            }

        fun read(bytes: ByteArray, payload: Int): DtboIntegrity {
            val buf = ByteBuffer.wrap(bytes)
            val unknown = DtboIntegrity(Integrity.UNKNOWN)
            // Xiaomi also ships 16 MiB AVB images in 24 MiB partition dumps.
            var end = bytes.size
            while (end > payload && bytes[end - 1].toInt() == 0) end--
            if (end == payload) return unknown
            val aligned = (end + 4095) and -4096
            val footer = listOf(bytes.size, aligned).map { it - 64 }
                .firstOrNull { it >= payload && it <= bytes.size - 64 && buf.getInt(it) == 0x41564266 }
            if (footer == null) {
                val pos = (payload + 3) and -4
                if (pos <= bytes.size - 14 && buf.getInt(pos) == 0x88168858.toInt() &&
                    String(bytes, pos + 8, 5, Charsets.US_ASCII) == "cert1"
                ) return DtboIntegrity(Integrity.MTK)
                return unknown
            }
            if (buf.getInt(footer + 4) != 1) return unknown
            // All 64-bit sizes and offsets are bounded by the partition before arithmetic.
            fun size(at: Int): Int {
                val v = buf.getLong(at)
                require(v in 0..bytes.size.toLong()) { "AVB 偏移超出镜像" }
                return v.toInt()
            }
            val original = size(footer + 12)
            val vb = size(footer + 20)
            val length = size(footer + 28)
            if (original < payload || vb < original || length < 256 || vb + length > footer ||
                buf.getInt(vb) != 0x41564230) return unknown
            val auth = size(vb + 12)
            val aux = size(vb + 20)
            if (auth + aux + 256 != length) return unknown
            val signed = buf.getInt(vb + 28) != 0 || auth != 0
            val base = vb + 256 + auth
            var cursor = base + size(vb + 96)
            val limit = cursor + size(vb + 104)
            if (limit > vb + length) return unknown
            var hashAt = 0
            var salt = byteArrayOf()
            var fingerprint = ""
            while (cursor < limit) {
                if (limit - cursor < 16) return unknown
                val tag = buf.getLong(cursor)
                val next = cursor + 16 + size(cursor + 8)
                if (next > limit || (next - cursor) % 8 != 0) return unknown
                when (tag) {
                    0L -> {
                        if (next - cursor < 32) return unknown
                        val key = size(cursor + 16)
                        val value = size(cursor + 24)
                        if (key + value + 34 > next - cursor) return unknown
                        if (key == 34 && value in 1..512 &&
                            String(bytes, cursor + 32, key, Charsets.US_ASCII) == "com.android.build.dtbo.fingerprint"
                        ) fingerprint = String(bytes, cursor + 33 + key, value, Charsets.UTF_8)
                    }
                    2L -> {
                        if (next - cursor < 136 || hashAt != 0 || size(cursor + 16) != original ||
                            String(bytes, cursor + 24, 7, Charsets.US_ASCII) != "sha256\u0000" ||
                            buf.getInt(cursor + 56) != 4 || buf.getInt(cursor + 64) != 32 ||
                            String(bytes, cursor + 132, 4, Charsets.US_ASCII) != "dtbo"
                        ) return unknown
                        val saltLen = buf.getInt(cursor + 60)
                        if (saltLen !in 0..128 || 136 + saltLen + 32 > next - cursor) return unknown
                        hashAt = cursor + 136 + saltLen
                        salt = bytes.copyOfRange(cursor + 136, hashAt)
                    }
                    else -> return unknown
                }
                cursor = next
            }
            if (hashAt == 0) return unknown
            val valid = digest(bytes, original, salt).contentEquals(bytes.copyOfRange(hashAt, hashAt + 32))
            val kind = when {
                signed -> Integrity.SIGNED
                valid -> Integrity.HASH
                else -> Integrity.MISMATCH
            }
            return DtboIntegrity(kind, original, salt, hashAt, fingerprint, payload == original)
        }
    }
}
