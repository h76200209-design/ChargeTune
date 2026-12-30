package com.chargetune.tuner

import com.chargetune.tuner.core.*
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer

class ChargeImageTest {
    // Minimal redistributable DTBO. Includes another same-named property outside the charger overlay.
    private fun testImage(): ByteArray {
        val buf = ByteBuffer.allocate(2048)
        val names = "model\u0000battery_charger\u0000$MITIGATION\u0000"
        val base = 64
        buf.position(base + 56)
        fun string(value: String) {
            buf.put(value.toByteArray()).put(0)
            while (buf.position() % 4 != 0) buf.put(0)
        }
        fun node(name: String) {
            buf.putInt(1)
            string(name)
        }
        fun prop(key: String, value: String) {
            buf.putInt(3).putInt(value.length + 1).putInt(names.indexOf(key))
            string(value)
        }
        node("")
        prop("model", "Odin based on Qualcomm Technologies, Inc SM8350")
        for (n in 0..1) {
            node("fragment@$n")
            node("__overlay__")
            buf.putInt(3).putInt(8).putInt(names.indexOf(MITIGATION))
            buf.putInt(3000000).putInt(1500000)
            buf.putInt(2).putInt(2)
        }
        node("__fixups__")
        prop("battery_charger", "/fragment@1:target:0")
        buf.putInt(2).putInt(2).putInt(9)
        val str = buf.position() - base
        buf.put(names.toByteArray())
        val end = buf.position()
        buf.position(base)
        listOf(0xd00dfeed.toInt(), end - base, 56, str, 40, 17, 16, 0, names.length, str - 56)
            .forEach { buf.putInt(it) }
        buf.position(0)
        listOf(0xd7b7ab1e.toInt(), end, 32, 32, 1, 32, 4096, 0, end - base, base).forEach { buf.putInt(it) }
        return buf.array().copyOf(end)
    }

    @Test fun standalonePayloadPreservesUnrelatedIdenticallyNamedProperties() {
        val data = testImage()
        val image = ChargeImage.inspect(data)!!
        val profile = image.profiles.single()
        assertEquals(Integrity.UNKNOWN, image.integrity.kind)
        assertFalse(image.permitsFlash(profile, "odin"))
        val input = mapOf("档位 2" to "900")
        val output = ChargeEditor.generate(data, image, profile, input)
        val tables = DeviceTree.read(output)!!.entries.single().fields.filter { it.name == MITIGATION }
        assertEquals(listOf(1500000, 900000), tables.map { it.values.last() })
        assertEquals(image.sha, Shell.sha256(data))
        assertThrows(IllegalArgumentException::class.java) { ChargeEditor.generate(output, image, profile, input) }
    }

    @Test fun missingBatteryTargetDoesNotFallBackToFirstProperty() {
        val data = testImage()
        val pos = String(data, Charsets.ISO_8859_1).indexOf("/fragment@1:target:0")
        data[pos + 10] = '5'.code.toByte()
        assertThrows(IllegalStateException::class.java) { ChargeImage.inspect(data) }
    }

    private val samples = System.getenv("CHARGETUNE_SAMPLES")?.let(::File)
    private fun sample(name: String): ByteArray {
        assumeTrue("Set CHARGETUNE_SAMPLES to enable device fixtures", samples != null)
        return File(samples!!, name).readBytes()
    }

    private val experiment = mapOf("档位 2" to "2999", "档位 3" to "2998", "档位 4" to "2997")

    @Test fun nuwaRecreatesExperimentExactlyAndReversesIt() {
        val stock = sample("xiaomi13pro澎湃三dtbo_b.img")
        val expected = sample("mi13pro  dtbo(实验版）.img")
        val image = ChargeImage.inspect(stock)!!
        val profile = image.profiles.single()
        assertEquals("nuwa", profile.id)
        assertEquals(57, image.entryCount)
        assertEquals(listOf(44, 45, 46), profile.indices)
        assertEquals(Integrity.HASH, image.integrity.kind)
        assertTrue(image.permitsFlash(profile, "nuwa"))
        assertFalse(image.permitsFlash(profile, "odin"))
        assertEquals(listOf(3000, 1500, 1000, 500), profile.currentsMa)
        assertEquals(3, ChargeEditor.plan(profile, experiment).size)
        val output = ChargeEditor.generate(stock, image, profile, experiment)
        assertTrue(expected.contentEquals(output))
        val edited = ChargeImage.inspect(expected)!!
        val reverted = ChargeEditor.generate(expected, edited, edited.profiles.single(),
            mapOf("档位 2" to "1500", "档位 3" to "1000", "档位 4" to "500"))
        assertEquals(image.sha, Shell.sha256(reverted))
    }

    @Test fun odinDumpDoesNotInheritFlashPermissionAfterRehash() {
        val data = sample("小米MIX4-odin-dtbo_a.img")
        val image = ChargeImage.inspect(data)!!
        assertEquals(37, image.entryCount)
        assertEquals(listOf(6, 33), image.profiles.single().indices)
        assertEquals(Integrity.MISMATCH, image.integrity.kind)
        assertFalse(image.permitsFlash(image.profiles.single(), "odin"))
        checkOdin(image, data, false)
    }

    @Test fun odinOfficialLayoutUsesDifferentIndices() {
        val file = File("../build/probe/odin-OS1.0.2.0.UKMCNXM.img")
        assumeTrue("Optional reference from the Xiaomi OTA", file.exists())
        val data = file.readBytes()
        val image = ChargeImage.inspect(data)!!
        assertEquals("a8bc0da64e8a956b3a7e89033fd8f82700d0e055c89e033744e612e085dddcda", image.sha)
        assertEquals(listOf(7, 21), image.profiles.single().indices)
        assertEquals(Integrity.HASH, image.integrity.kind)
        checkOdin(image, data, true)
    }

    private fun checkOdin(image: ChargeImage, data: ByteArray, flash: Boolean) {
        val profile = image.profiles.single()
        val output = ChargeEditor.generate(data, image, profile, mapOf("档位 3" to "900"))
        val checked = ChargeImage.inspect(output)!!
        val current = checked.profiles.single()
        assertEquals(listOf(3000, 1500, 900, 500), current.currentsMa)
        assertEquals(Integrity.HASH, checked.integrity.kind)
        assertEquals(flash, checked.permitsFlash(current, "odin"))
        val original = ChargeEditor.generate(output, checked, current, mapOf("档位 3" to "1000"))
        if (flash) assertEquals(image.sha, Shell.sha256(original))
    }

    @Test fun ace6SelectsOnlyProject25815() {
        val data = sample("一加ace6至尊 201系统dtbo.img")
        val image = ChargeImage.inspect(data)!!
        assertEquals(Integrity.MTK, image.integrity.kind)
        assertEquals(15, image.entryCount)
        assertEquals(listOf(14), image.profiles.single().indices)
        assertEquals("25815", image.profiles.single().id)
        assertEquals(11, image.profiles.single().variants.single().screenCurrents.size)
        checkOplus(image, data)
    }

    @Test fun gt7KeepsProjectsAndSiliconVariantsSeparate() {
        val data = sample("真我GT7 Pro 17.0.0.111 dtbo.img")
        val image = ChargeImage.inspect(data)!!
        assertEquals(Integrity.SIGNED, image.integrity.kind)
        assertEquals(6, image.entryCount)
        assertEquals(mapOf("24600" to listOf(0,4), "24671" to listOf(1,5), "24670" to listOf(2,3)),
            image.profiles.associate { it.id to it.indices })
        assertTrue(image.profiles.all { it.batteries.size == 4 && it.variants.size == 2 })
        assertEquals(listOf(3000, 5000), image.profiles.last().variants.map { it.protocols.getValue("PPS").values.single() })
        checkOplus(image, data)
    }

    private fun checkOplus(image: ChargeImage, data: ByteArray) {
        val input = mapOf("有线电流" to "1500", "高温电流" to "400", "高温起点" to "45",
            "PD" to "1200", "QC" to "1100", "UFCS" to "3500", "PPS" to "2500")
        image.profiles.forEach { profile ->
            assertFalse(image.permitsFlash(profile, profile.id))
            val edits = ChargeEditor.plan(profile, input)
            assertTrue(edits.all { e -> e.newValues.zip(e.field.values).all { (new, old) -> new in 0..old } })
            val output = ChargeEditor.generate(data, image, profile, input)
            assertEquals(image.payloadSize, output.size)
            val parsed = ChargeImage.inspect(output)!!
            val selected = parsed.profiles.single { it.id == profile.id }
            selected.batteries.forEach { battery ->
                assertEquals(2500, battery.protocols.getValue("PPS").values.single())
                assertEquals(3500, battery.protocols.getValue("UFCS").values.single())
                assertEquals(400, battery.screenCurrents.dropLast(1).last())
                assertEquals(0, battery.screenCurrents.last())
            }
            // Restore just the selected, allowed cells. Everything else must be identical.
            val buf = ByteBuffer.wrap(output)
            for (edit in edits) edit.field.values.forEachIndexed { i, old -> buf.putInt(edit.field.offset + i * 4, old) }
            assertTrue(output.contentEquals(data.copyOf(image.payloadSize)))
        }
    }

    @Test fun malformedAndOverlappingEntriesFailClosed() {
        val data = ByteArray(256)
        val buf = ByteBuffer.wrap(data)
        listOf(0xd7b7ab1e.toInt(), 256, 32, 32, 2, 32, 4096, 0, 100, 96).forEach { buf.putInt(it) }
        buf.putInt(64, 100).putInt(68, 132)
        assertThrows(IllegalArgumentException::class.java) { DeviceTree.read(data) }
        buf.putInt(68, Int.MAX_VALUE)
        assertThrows(IllegalArgumentException::class.java) { DeviceTree.read(data) }
        buf.putInt(16, 1)
        assertThrows(IllegalArgumentException::class.java) { DeviceTree.read(data) }
        assertThrows(IllegalArgumentException::class.java) { DeviceTree.read(data.copyOf(20)) }
    }

    @Test fun invalidNoopAndNonDescendingLevelsAreRejected() {
        val cells = Cells("test", MITIGATION, 40, listOf(3000000, 1500000, 1000000, 500000))
        val profile = ChargeProfile("odin", "MIX 4", levels = mapOf(7 to cells))
        listOf("0", "-1", "bad", "3000", "3001", "900", "", "1500").forEach {
            assertThrows(IllegalArgumentException::class.java) { ChargeEditor.plan(profile, mapOf("档位 2" to it)) }
        }
        assertEquals(1250000, ChargeEditor.plan(profile, mapOf("档位 2" to "1250")).single().newValues[1])
    }
}
