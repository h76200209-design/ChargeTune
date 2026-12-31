package com.chargetune.tuner

import com.chargetune.tuner.core.Dashboard
import org.junit.Assert.assertEquals
import org.junit.Test

class DashboardTest {
    @Test fun invalidOrderDoesNotLosePowerControls() {
        for (text in listOf(null, "", "power,trend", "live,live,power", "live,power,test", "power,live,trend,")) {
            assertEquals(Dashboard.initial, Dashboard.order(text))
        }
    }

    @Test fun orderRoundTripSupportsMovesAcrossTwoSlots() {
        val first = Dashboard.move(Dashboard.initial, "trend", 0)
        assertEquals(listOf("trend", "power", "live"), first)
        assertEquals(first, Dashboard.order(first.joinToString(",")))
        assertEquals(Dashboard.initial, Dashboard.move(first, "trend", 2))
        assertEquals(first, Dashboard.move(first, "trend", -1))
        assertEquals(first, Dashboard.move(first, "unknown", 0))
    }
}
