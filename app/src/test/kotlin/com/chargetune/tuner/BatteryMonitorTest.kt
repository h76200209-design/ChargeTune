package com.chargetune.tuner

import com.chargetune.tuner.core.*
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.util.zip.ZipFile

class BatteryMonitorTest {
    @Test fun chargeAndDischargeUseSignedMicroampsAndMagnitudeWatts() {
        val p = BatteryPoint(1234L, 50, 35f, 4000, -1250000, "电池供电", "放电中", null)
        assertEquals(5.0, p.watts!!, .00001)
        assertEquals(10.0, p.copy(currentUa = 2500000).watts!!, .00001)
        assertNull(p.copy(currentUa = null).watts)
        assertNull(p.copy(voltageMv = null).watts)
        assertEquals("1234,50,35.0,4000,-1250000,5.0,电池供电,放电中,", p.csv())
        assertEquals(p.csv().count { it == ',' }, BatteryPoint.CSV_HEADER.count { it == ',' })
    }

    @Test fun nightWindowCrossesMidnightAndTemperatureHasHysteresis() {
        fun at(temp: Float?, hour: Int, hot: Boolean = false) = ChargeScene.evaluate(temp, hot, 42, hour, 23, 7)
        assertFalse(at(41f, 22).night)
        assertTrue(at(41f, 23).night)
        assertTrue(at(41f, 0).night)
        assertFalse(at(41f, 7).night)
        assertEquals(500, at(42f, 23).limitMa)
        assertEquals(10, at(41f, 1, true).limitW)
        assertTrue(at(null, 2, true).warning)
        assertEquals(15, at(40f, 3, true).limitW)
        assertFalse(ChargeScene.evaluate(36f, false, 42, 4, 4, 4).night)
        assertTrue(ChargeScene.evaluate(36f, false, 42, 10, 8, 12).night)
    }

    @Test fun capacityConvertsOnlySupportedUnitsAndDoesNotInventHealth() {
        val details = BatteryDetails.fromValues(mapOf("full" to "4500000", "design" to "5000",
            "cycle" to "70", "qti" to "765", "soh" to "200", "battery_tune" to "1"))
        assertEquals(90, details.capacityPercent)
        assertEquals(70, details.cycleCount)
        assertEquals(765, details.gaugeCycles)
        assertEquals(listOf("battery_tune"), details.modules)
        assertNull(details.soh)
        assertNull(BatteryDetails.fromValues(mapOf("full" to "-1")).capacityPercent)
    }

    @Test fun invalidAndEncryptedPoliciesStayReadOnly() {
        assertThrows(IllegalStateException::class.java) { BaaInfo.parse("{}") }
        assertTrue(BaaInfo.parse("BAA_ENC:abc").encrypted)
        assertEquals(BaaInfo(false, "3", listOf(2), false, 23), BaaInfo.parse(
            """{"strategy":{"version_info":{"version":"3"},"supported_strategy_index":[2,-1],
                "support_cloud_push":false,"smart_fv":{"decrease_mv_max":23}}}"""))
    }

    @Test fun realNuwaPoliciesFromReadOnlyZipEntries() {
        val dir = System.getenv("CHARGETUNE_SAMPLES")?.let(::File)
        val file = File(dir, "电池解容纯净版v3.0.77.zip")
        assumeTrue(dir != null && file.isFile)
        ZipFile(file).use { zip ->
            fun parse(name: String): BaaInfo {
                val entry = zip.getEntry("baa/pool/nuwa/$name.json") ?: error("Missing $name")
                require(entry.size in 1..1048576L)
                return zip.getInputStream(entry).bufferedReader().use { BaaInfo.parse(it.readText()) }
            }
            assertEquals(BaaInfo(false, "1.1", listOf(1,2,3), true, 100), parse("stock_BAA_config_nuwa"))
            val modified = parse("normal_plain")
            assertEquals("1.7", modified.version)
            assertEquals(listOf(1,3), modified.strategies)
            assertEquals(0, modified.decreaseMv)
            assertTrue(parse("normal").encrypted)
        }
    }
}
