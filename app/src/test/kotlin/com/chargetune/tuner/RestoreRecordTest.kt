package com.chargetune.tuner

import com.chargetune.tuner.core.RestoreRecord
import org.junit.Assert.*
import org.junit.Test

class RestoreRecordTest {
    private val key = requireNotNull(RestoreRecord.identity("annibale", "2510DRK44C", "buildA", "1"))
    private val a = "a".repeat(64)
    private val b = "b".repeat(64)
    private val c = "c".repeat(64)
    private val record = RestoreRecord(key, "a", 4096, a)
    @Test fun unknownOrConflictingSlotsNeverSelectADevice() {
        assertEquals("a", RestoreRecord.slotFrom("_a\na\n"))
        assertEquals("b", RestoreRecord.slotFrom("\n_b\n"))
        for (input in listOf("", "_a\nb", "_b\nc", "___a", "null", "a b", "_a; id"))
            assertEquals("", RestoreRecord.slotFrom(input))
    }
    @Test fun deviceKeyAndSizeAreBoundAndCorruptionIsRejected() {
        assertNotEquals(key, RestoreRecord.identity("annibale", "2510DRK44C", "buildB", "1"))
        assertNotEquals(key, RestoreRecord.identity("warsaw", "M332BF", "buildA", "1"))
        assertNull(RestoreRecord.identity("annibale", "", "buildA", "1"))
        assertFalse(record.sameDevice(key, "b", 4096))
        assertFalse(record.sameDevice(key, "a", 8192))
        assertEquals(record, RestoreRecord.parse(record.encode()))
        assertNull(RestoreRecord.parse(record.encode().replace("4096", "-1")))
        assertNull(RestoreRecord.parse(record.encode()+record.encode()))
        assertNull(RestoreRecord.parse(record.encode().replaceFirst(a,"../file")))
    }
    @Test fun failureOrInterruptionNeverAcceptsAnArbitraryPartition() {
        val pending = record.begin(a,b)
        assertEquals(pending, RestoreRecord.parse(pending.encode()))
        assertTrue(pending.recognizes(a))
        assertTrue(pending.recognizes(b))
        assertFalse(pending.recognizes(c))
        assertTrue(runCatching { pending.finish(c) }.isFailure)
        assertTrue(runCatching { record.begin(c,b) }.isFailure)
        assertEquals(record, pending.finish(a))
        val complete = pending.finish(b)
        assertEquals(record, complete.begin(b,a).finish(a))
        assertFalse(complete.begin(b,c).finish(c).recognizes(b))
    }
}
