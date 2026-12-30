package com.chargetune.tuner

import com.chargetune.tuner.core.*
import org.junit.Assert.*
import org.junit.Test

class XiaomiActionTest {
    private val status = requireNotNull(ChargeModule.parse(Shell.Result(0, """
        ct=1
        ok=1
        error=none
        driver=none
        xiaomi=builtin
        xiaomi_slot=A
        xiaomi_lock=0
        eclipse=cool
        paused=1
    """.trimIndent(), "")))

    @Test fun exactProviderAndModeOnly() {
        assertTrue(status.builtin)
        val target = XiaomiAction.Mode("pro")
        assertEquals("mode pro", target.command(status))
        assertFalse(target.matches(status))
        assertTrue(target.matches(status.copy(eclipse = "pro")))
        assertEquals("lock 1", XiaomiAction.Lock(true).command(status))
        assertTrue(runCatching { XiaomiAction.Mode("cool; id").command(status) }.isFailure)
        assertTrue(runCatching { target.command(status.copy(xiaomi = "external")) }.isFailure)
        assertTrue(runCatching { target.command(status.copy(xiaomiSlot = null)) }.isFailure)
        assertTrue(runCatching { target.command(status.copy(xiaomiError = "external")) }.isFailure)
        assertEquals("mode official", XiaomiAction.Mode("official").command(status.copy(xiaomiError = "external")))
    }

    @Test fun configEditUsesTwoDigestsAndNoShellText() {
        val plain = "test-command".toByteArray()
        val old = "0".repeat(64)
        fun edit(name: String) = XiaomiAction.Edit(name, old, plain).command(status)
        assertEquals("edit thermal-normal.conf $old ${Shell.sha256(plain)}", edit("thermal-normal.conf"))
        for (bad in listOf("..", "thermal..conf", "thermal; ls.conf", "../thermal-normal.conf", "foreign.conf")) {
            assertTrue(runCatching { edit(bad) }.isFailure)
        }
    }
}
