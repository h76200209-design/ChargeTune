package com.chargetune.tuner

import com.chargetune.tuner.core.QtiLimit
import com.chargetune.tuner.core.SlowCharge
import org.junit.Assert.*
import org.junit.Test

class DriverSettingsTest {
    @Test fun slowChargeRoundTripsWithoutTelemetry() {
        val setting = SlowCharge.parse("70,33,1,3000\n")!!
        assertEquals("70,33,1", setting.command)
        assertEquals(setting, SlowCharge.target("70", "33"))
        val idle = SlowCharge.parse("0,0,0,0")!!
        assertEquals("70,33,0", idle.restoreAfter(setting).command)
        assertEquals(setting, setting.restoreAfter(SlowCharge.target("50", "15")))
    }

    @Test fun rejectsIncompatibleInterfacesAndUnsafeInputs() {
        listOf("", "1", "10,70", "0,0,1,0", "1,-1,0", "A,15,1", "101,30,1", "10,70,2,0", "80,33,1,x")
            .forEach { assertNull(SlowCharge.parse(it)) }
        listOf("0", "121", "test", "1;echo").forEach { input ->
            assertThrows(IllegalArgumentException::class.java) { SlowCharge.target("70", input) }
        }
        assertThrows(IllegalArgumentException::class.java) { SlowCharge.target("101", "35") }
    }

    @Test fun qtiConvertsUnitsAndHonorsExistingRestriction() {
        val dormant = QtiLimit.parse("1000000,0")!!
        val active = dormant.limitTo("1500")
        assertEquals("1500000,1", active.saved)
        assertEquals(active, QtiLimit.parse(active.saved))
        assertThrows(IllegalArgumentException::class.java) { active.limitTo("1501") }
        assertThrows(IllegalArgumentException::class.java) { dormant.limitTo("3001") }
        assertNull(QtiLimit.parse("0,0"))
        assertNull(QtiLimit.parse("1000000,2"))
    }
}
