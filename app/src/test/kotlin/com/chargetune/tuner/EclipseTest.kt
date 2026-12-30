package com.chargetune.tuner

import com.chargetune.tuner.core.Shell
import com.chargetune.tuner.core.Thermal
import org.junit.Assert.*
import org.junit.Test

class EclipseTest {
    @Test fun xiaomiFamilyUsesBothBuildFieldsButRejectsOplus() {
        assertTrue(Thermal.isXiaomi("POCO", "other"))
        assertTrue(Thermal.isXiaomi("other", "XIAOMI"))
        assertTrue(Thermal.isXiaomi("Redmi", "Xiaomi"))
        assertFalse(Thermal.isXiaomi("Samsung", "Xiaomi-like"))
        assertFalse(Thermal.isXiaomi("OnePlus", "Xiaomi"))
        assertFalse(Thermal.isXiaomi("Redmi", "realme"))
        assertFalse(Thermal.isXiaomi("POCO", "Xiaomi", oplus = true))
    }

    @Test fun probeAcceptsOnlyTheTwoExactPathsAfterSuccessfulChecks() {
        val root = "/data/adb/modules/"
        fun found(name: String, exit: Int = 0) = Thermal.verifiedPath(Shell.Result(exit, "$root$name\n", ""))
        assertEquals(root + "Eclipse", found("Eclipse"))
        assertEquals(root + "eclipse", found("eclipse"))
        assertNull(found("Eclipse", 1))
        for (name in listOf("ECLIPSE", "eclipse-thermal", "thermal", "chargetune", "../Eclipse", "Eclipse\nbogus")) {
            assertNull(found(name))
        }
        val cmd = Thermal.probeCommand
        assertFalse(cmd.contains("$root*"))
        assertTrue(cmd.contains("/thermal.sh"))
        assertTrue(cmd.contains("/disable"))
        assertTrue(cmd.contains("/remove"))
        assertTrue(cmd.contains("id=eclipse"))
    }

    @Test fun onlyLocalConfFilesCanBeEdited() {
        val dir = "/data/vendor/thermal/config/"
        assertTrue(Thermal.validConfPath(dir + "thermal-normal_2.conf"))
        assertFalse(Thermal.validConfPath(dir + "../x.conf"))
        assertFalse(Thermal.validConfPath(dir + "files.ini"))
        assertFalse(Thermal.validConfPath("/data/adb/modules/Eclipse/a.conf"))
    }
}
