package com.chargetune.tuner

import com.chargetune.tuner.core.ImageExport
import com.chargetune.tuner.core.Shell
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream

class ImageExportTest {
    @get:Rule val folder = TemporaryFolder()
    private val payload = ByteArray(150123) { (it % 251).toByte() }
    private val sha = Shell.sha256(payload)

    @Test fun verifiesFileAcrossMultipleBuffers() {
        val f = folder.newFile().apply { writeBytes(payload) }
        val out = ByteArrayOutputStream()
        assertEquals(payload.size.toLong(), ImageExport.save(f, sha, 0L, { out }, { out.toByteArray().inputStream() }))
        assertArrayEquals(payload, out.toByteArray())
    }

    @Test fun noOverwriteOrWriteAfterSourceChange() {
        val f = folder.newFile().apply { writeBytes(payload) }
        var writes = 0
        val attempt = { n: Long -> ImageExport.save(f, sha, n, { writes++; ByteArrayOutputStream() }, { null }) }
        assertThrows(IllegalStateException::class.java) { attempt(100L) }
        f.writeBytes(payload.copyOf().also { it[5] = 127 })
        assertThrows(IllegalStateException::class.java) { attempt(0L) }
        assertEquals(0, writes)
    }

    @Test fun rejectsTruncationExtraDataAndMismatchedOrUnavailableReads() {
        val f = folder.newFile().apply { writeBytes(payload) }
        listOf(payload.copyOf(100), payload + 0.toByte(), payload.copyOf().also { it[131080] = -1 }, null)
            .forEach { read ->
                assertThrows(IllegalStateException::class.java) {
                    ImageExport.save(f, sha, null, { ByteArrayOutputStream() }, { read?.inputStream() })
                }
            }
    }
}
