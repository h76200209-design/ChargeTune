package com.chargetune.tuner

import com.chargetune.tuner.core.*
import org.junit.Assert.*
import org.junit.Test

class GaugeEditorTest {
    private class Fake(var state: GaugeReading) : GaugeIo {
        val writes = mutableListOf<Int>()
        var available = true
        var simulate: ((Int) -> Unit)? = null

        override fun inspect() = listOf(state).filter { available }
        override fun write(port: GaugePort, value: Int) {
            assertEquals(state.port, port)
            writes += value
            val stub = simulate
            if (stub != null) stub(value)
            else state = state.copy(displayed = if (value == -1) state.reference else value, raw = value)
        }
    }

    private val trueCount = GaugeReading(GaugePort.XM_CYCLE, 310, 310, 310)
    private val originalFull = GaugeReading(GaugePort.BAT_FULL, 4500500, 5000000, 4500500)

    @Test fun oplusUsesUiControlAndIndependentBatteryCounter() {
        val before = RootGaugeIo.parse("OPLUS_CYCLE|88|310|88").single()
        val driver = Fake(before)
        assertTrue(before.port.node.endsWith("/battery_ui_cc"))
        assertTrue(before.port.reference.endsWith("/battery_cc"))
        val result = GaugeEditor(driver).apply(before, "", null, true) { fail() }
        assertEquals(310, result.displayed)
        assertEquals(310, result.reference)
        val data = mapOf("oplus" to "310", "oplus_ui" to "88", "oplus_soh" to "92", "oplus_full" to "4066")
        val details = BatteryDetails.fromValues(data)
        assertEquals(310, details.gaugeCycles)
        assertEquals(88, details.cycleCount)
        assertEquals(4066, details.fullMah)
        assertEquals(92, details.soh)
        assertNull(BatteryDetails.fromValues(data + ("mirrored" to "1")).gaugeCycles)
    }

    @Test fun restoreReadsCurrentPhysicalCountInsteadOfSavedDisplay() {
        val driver = Fake(trueCount)
        val editor = GaugeEditor(driver)
        var saved: Int? = null
        val modified = editor.apply(driver.state, "12", saved, false) { saved = it }
        assertEquals(12, modified.value)
        assertEquals(310, saved)
        driver.state = modified.copy(reference = 314)
        val result = editor.apply(modified, "", saved, true) { fail() }
        assertEquals(314, result.displayed)
        assertEquals(listOf(12,314), driver.writes)
        driver.state = result.copy(displayed = 1, raw = 1)
        assertEquals(314, editor.apply(driver.state, "", null, true) { fail() }.value)
    }

    @Test fun disableOverrideOnlyOnPreviouslyObservedSentinel() {
        val driver = Fake(GaugeReading(GaugePort.QCOM_CYCLE, 120, 120, -1))
        val editor = GaugeEditor(driver)
        var saved: Int? = null
        editor.apply(driver.state, "5", null, false) { saved = it }
        assertEquals(-1, saved)
        driver.state = driver.state.copy(reference = 123)
        assertEquals(123, editor.apply(driver.state, "", saved, true) { fail() }.value)
        assertEquals(listOf(5,-1), driver.writes)
    }

    @Test fun writeEchoAloneIsInsufficientAndRestoreFailureIsReported() {
        val driver = Fake(GaugeReading(GaugePort.QCOM_CYCLE, 400, 400, 400))
        driver.simulate = { v -> driver.state = driver.state.copy(raw = v) }
        val error = assertThrows(IllegalStateException::class.java) {
            GaugeEditor(driver).apply(driver.state, "30", null, false) {}
        }
        assertTrue(error.message!!.contains("已恢复"))
        assertEquals(listOf(30,400), driver.writes)
        driver.simulate = { value -> driver.state = driver.state.copy(displayed = value, reference = 500) }
        val failed = assertThrows(IllegalStateException::class.java) {
            GaugeEditor(driver).apply(driver.state, "34", null, false) {}
        }
        assertTrue(failed.message!!.contains("无法确认恢复"))
    }

    @Test fun refusesStaleDeviceMissingReferenceAndFailedBackupBeforeWriting() {
        val driver = Fake(trueCount)
        val editor = GaugeEditor(driver)
        assertThrows(IllegalStateException::class.java) { editor.apply(trueCount.copy(displayed = 3), "15", null, false) {} }
        assertThrows(IllegalStateException::class.java) { editor.apply(trueCount, "15", null, false) { error("disk full") } }
        driver.available = false
        assertThrows(IllegalStateException::class.java) { editor.apply(trueCount, "", 15, true) {} }
        assertTrue(driver.writes.isEmpty())
        driver.available = true
        driver.simulate = { error("read-only") }
        assertThrows(IllegalStateException::class.java) { editor.apply(trueCount, "5", null, false) {} }
        assertEquals(listOf(5), driver.writes)
    }

    @Test fun neverRollsBackAnotherWriterOrAnUnreadableGauge() {
        val driver = Fake(trueCount)
        driver.simulate = { driver.state = trueCount.copy(displayed = 211, raw = 211) }
        assertThrows(IllegalStateException::class.java) { GaugeEditor(driver).apply(trueCount, "32", null, false) {} }
        assertEquals(listOf(32), driver.writes)
        assertEquals(211, driver.state.displayed)
        driver.simulate = { driver.available = false }
        assertThrows(IllegalStateException::class.java) { GaugeEditor(driver).apply(driver.state, "34", null, false) {} }
        assertEquals(listOf(32,34), driver.writes)
    }

    @Test fun restoringTrueCounterHandlesARealIncrementAndCatchesStaleControl() {
        val shown = GaugeReading(GaugePort.QCOM_CYCLE, 15, 240, 15)
        val driver = Fake(shown.copy(raw = 16))
        assertThrows(IllegalStateException::class.java) { GaugeEditor(driver).apply(shown, "", -1, true) {} }
        assertTrue(driver.writes.isEmpty())
        driver.state = shown
        driver.simulate = { driver.state = shown.copy(displayed = 241, reference = 241, raw = -1) }
        val now = GaugeEditor(driver).apply(shown, "", -1, true) {}
        assertEquals(241, now.displayed)
        assertEquals(listOf(-1), driver.writes)
    }

    @Test fun fullChargeBoundsDoNotDriftAndExactBackupSurvivesUnitConversion() {
        val driver = Fake(originalFull)
        val editor = GaugeEditor(driver)
        var backup: Int? = null
        val result = editor.apply(driver.state, "4590", null, false) { backup = it }
        assertEquals(4500500, backup)
        assertEquals(4590000, result.displayed)
        assertThrows(IllegalArgumentException::class.java) { editor.apply(result, "4600", backup, false) {} }
        assertThrows(IllegalStateException::class.java) { editor.apply(result, "", null, true) {} }
        assertEquals(originalFull, editor.apply(result, "", backup, true) { fail() })
        val mah = GaugeReading(GaugePort.XM_FULL, 4990, 5000000, 4990)
        assertEquals(5000, mah.target("5000", null, false))
        assertThrows(IllegalArgumentException::class.java) { mah.target("5001", null, false) }
    }

    @Test fun rejectsMalformedNonIndependentAndMirroredValues() {
        val valid = "XM_CYCLE|310|310|310\nBAT_FULL|4500500|5000000|4500500"
        assertEquals(listOf(trueCount,originalFull), RootGaugeIo.parse(valid))
        assertEquals(listOf(originalFull), RootGaugeIo.parse("mirrored\n$valid"))
        for (bad in listOf("UNKNOWN|1|1|1", "XM_CYCLE|1|2|3", "QCOM_CYCLE|5||5",
            "QCOM_CYCLE|0|65536|-1", "BAT_FULL|9300|4600|9300", "XM_CYCLE|0|-1|0")) {
            assertTrue(RootGaugeIo.parse(bad).isEmpty())
        }
        listOf("0.1", "65536", "-1", "X", "1|1").forEach {
            assertTrue(runCatching { trueCount.target(it, null, false) }.isFailure)
        }
    }

    @Test fun diagnosticResultsAreFixedLabelsAndNeverCopyRawDriverText() {
        val report = RootGaugeIo.report("mirrored\nOPLUS_CYCLE:absent\nQCOM_CYCLE:reference\n" +
            "XM_CYCLE|40|123|40\nBAT_CYCLE:access\nXM_FULL:mount\nBMS_FULL:unexpected data\nBAT_FULL|4500500|5000000|4500500")
        assertEquals(listOf(originalFull), report.readings)
        assertEquals("无独立计数", report.reasons[GaugePort.QCOM_CYCLE])
        assertEquals("循环镜像生效中", report.reasons[GaugePort.XM_CYCLE])
        assertEquals("只读或访问受限", report.reasons[GaugePort.BAT_CYCLE])
        assertTrue(report.reasons.values.none { "unexpected" in it || "123" in it })
        assertFalse('>' in RootGaugeIo.probeCommand)
    }
}
