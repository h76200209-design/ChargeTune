package com.chargetune.tuner

import com.chargetune.tuner.core.*
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer

class McaPolicyTest {
    private val old = File(System.getenv("CHARGETUNE_LEGACY") ?: "../samples/k90")
    private val samples = File(System.getenv("CHARGETUNE_SAMPLES") ?: "../samples")
    private val quick = mapOf(McaPolicy.POWER to "90", McaPolicy.CURRENT to "15400",
        McaPolicy.BUS to "4500", McaPolicy.BATTERY to "17600")
    private val daily = mapOf(McaPolicy.NORMAL to "50", McaPolicy.HOT to "30", McaPolicy.START to "45")

    private fun sample(file: File): ByteArray {
        assumeTrue("Optional DTBO sample ${file.name}", file.isFile)
        return file.readBytes()
    }

    @Test fun annibaleTenWattSampleIsRecreatedByteForByte() {
        val original = sample(File(samples, "HyperOS3最终版2.0不带去温控.img"))
        val modified = sample(File(samples, "HyperOS3最终版2.0不带去温控_降10W.img"))
        val image = ChargeImage.inspect(original)!!
        val profile = image.profiles.single()
        assertEquals("annibale", profile.id)
        assertEquals(7100, profile.mca!!.capacity)
        assertTrue(image.bareMca)
        assertFalse(image.permitsFlash(profile, profile.id))
        assertEquals(listOf(40), profile.mca.actualStarts(45))
        val edits = profile.mca.plan(daily + (McaPolicy.PPS to "7500"))
        val single = edits.single { it.field.name == "temp_para" }
        assertEquals("13100", single.newText!!.split('\u0000')[15])
        assertArrayEquals(modified, ChargeEditor.generate(original.clone(), image, profile, quick))
        val other = ChargeImage.inspect(modified)!!
        val mca = other.profiles.single().mca!!
        assertEquals(90, mca.maxWatts)
        assertEquals(15400, mca.maxCurrent)
        assertThrows(IllegalArgumentException::class.java) { mca.plan(quick) }
        assertThrows(IllegalArgumentException::class.java) { ChargeEditor.generate(modified, image, profile, quick) }
    }

    private fun checkReference(file: File, hash: String, ultra: Boolean, shared: Boolean = false) {
        val data = sample(file)
        val image = ChargeImage.inspect(data)!!
        assertEquals(hash, image.sha)
        val profile = image.profiles.single()
        val policy = requireNotNull(profile.mca)
        assertEquals(if (ultra) "warsaw" else "annibale", profile.id)
        assertEquals(if (ultra) 8550 else 7100, policy.capacity)
        assertEquals(shared, policy.shared)
        assertEquals(47, policy.lastTemperature)
        assertEquals(Integrity.HASH, image.integrity.kind)
        assertFalse(image.permitsFlash(profile, if (ultra) "annibale" else "warsaw"))
        if (shared) assertFalse(image.permitsFlash(profile, profile.id))
        val edits = policy.plan(daily)
        assertTrue(edits.none { it.field.path.contains("override") })
        assertTrue(edits.any { it.field.name == if (ultra) "batt_para_cos" else "batt_para_lwn" })
        assertTrue(edits.any { it.field.path.endsWith(if (ultra) "mca_buckchg_jeita_second_para" else "mca_buckchg_jeita_gbl_para") })
        if (ultra) assertTrue(edits.none { it.field.path.contains("_gbl") })
        val output = ChargeEditor.generate(data.clone(), image, profile, daily)
        val final = ChargeImage.inspect(output)!!
        assertEquals(Integrity.HASH, final.integrity.kind)
        assertEquals(image.payloadSize, final.payloadSize)
        val rows = final.profiles.single().mca!!.displayRows
        assertEquals(policy.displayRows.filter { it.currentMa == 0 }, rows.filter { it.currentMa == 0 })
        assertEquals(listOf(40), policy.actualStarts(45))
        assertTrue(rows.any { it.tLow == 40 && it.tHigh == 48 && it.currentMa in 8000..9500 })
        for (edit in edits) {
            val width = when {
                edit.field.name.startsWith("batt_para") -> 11
                edit.field.name.startsWith("jeita_para") -> 8
                else -> 3
            }
            val before = edit.oldText!!.split('\u0000')
            val after = edit.newText!!.split('\u0000')
            assertEquals(before.size, after.size)
            before.indices.filter { before[it] != after[it] }.forEach { index ->
                assertTrue(if (width == 3) index % 3 != 0 else index % width == 4)
                assertTrue(after[index].toInt() in 1 until before[index].toInt())
                assertEquals(after[index].toInt().toString(), after[index])
            }
        }
        assertTrue(rows.any { it.tLow == 23 && it.currentMa in 12000..14000 })
        val bytes = ByteBuffer.wrap(output)
        val allowed = edits.flatMap {
            val at = it.field.offset
            val oldSpan = (it.oldText!!.length + 3) and -4
            val length = it.newText!!.length
            val newSpan = (length + 3) and -4
            assertEquals(length, bytes.getInt(at - 8))
            assertEquals(it.newText, String(output, at, length, Charsets.US_ASCII))
            for (p in length until newSpan) assertEquals(0, output[at + p].toInt())
            for (p in newSpan until oldSpan step 4) assertEquals(4, bytes.getInt(at + p))
            listOf(at - 8 until at - 4, at until at + oldSpan)
        }
        for (i in 0 until image.payloadSize) if (data[i] != output[i]) {
            assertTrue("Unexpected change at $i", allowed.any { i in it })
        }
        val ppsEdit = policy.plan(mapOf(McaPolicy.PPS to "12000")).single()
        assertEquals("non_mi_pps_max_curr", ppsEdit.field.name)
        assertThrows(IllegalArgumentException::class.java) { policy.plan(daily + (McaPolicy.HOT to "51")) }
        assertThrows(IllegalStateException::class.java) { policy.plan(daily + (McaPolicy.START to "48")) }
    }

    @Test fun k90Original() = checkReference(
        System.getenv("CHARGETUNE_K90_STOCK")?.let(::File) ?: File(old, "supplied-original.img"),
        "6c2aaadecab8b22a6da3aa4f9c3ee13c3c242f33636c82d9ca74aa6e32fc5335", false)

    @Test fun k90Os4070() = checkReference(
        System.getenv("CHARGETUNE_K90_4070")?.let(::File) ?: File(old, "dtbo.img"),
        "515e9eb906724f40adb74023b23bc92ece5ae29dd44ec5843c0381814b05bf0e", false)

    @Test fun ultraOriginal() = checkReference(File(old, "k90ultra dtbo_a.img"),
        "6ca7e363a2b5d93bf4f987917d1a1e1f3282e60272b7119585c8c7204ab8a4ec", true)

    @Test fun ultraOs3() = checkReference(
        File("../build/probe/k90ultra/warsaw_OS3.0.306.0.WHPCNXM_dtbo.img"),
        "806f8b1f4b4425139fd98a88c798312b890e46cc34a9714ddcd9d15fc95dc244", true)

    @Test fun ultraOs4() = checkReference(
        File("../build/probe/k90ultra/os4/warsaw_OS4.0.8.0.XHPCNXM_dtbo.img"),
        "a04644657ac31a39762b544f8ce0ec8a8d7c3d39121c4d0cc13b63837c91a89b", true, true)

    @Test fun mismatchedIdentityAndSelectorAreRejected() {
        val data = sample(File(old, "k90ultra dtbo_a.img"))
        val entry = DeviceTree.read(data)!!.entries.single()
        val board = entry.field("", "xiaomi,miboard-id")!!
        val design = entry.mca.fields.single { it.name == "charge-full-design" }
        val selector = entry.mca.fields.single { it.name == "batt_para" && it.node == "mca_strategy_quick_charge" }
        for (pos in listOf(board.offset + 3, design.offset + 3, selector.offset + 4)) {
            val invalid = data.clone()
            invalid[pos] = (data[pos].toInt() xor 1).toByte()
            assertThrows(IllegalArgumentException::class.java) { ChargeImage.inspect(invalid) }
        }
    }
}
