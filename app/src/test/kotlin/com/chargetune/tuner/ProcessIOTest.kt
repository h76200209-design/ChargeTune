package com.chargetune.tuner

import com.chargetune.tuner.core.ProcessIO
import com.chargetune.tuner.core.Shell
import java.io.File
import org.junit.Assert.*
import org.junit.Test

object IOFixture {
    @JvmStatic fun main(args: Array<String>) {
        when (args.single()) {
            "binary" -> {
                System.err.write(ByteArray(160000) { 'x'.code.toByte() })
                System.err.flush()
                System.out.write(System.`in`.readBytes())
                System.out.flush()
            }
            "long" -> Thread.sleep(30000)
            "overflow" -> System.out.write(ByteArray(32768))
            "error" -> {
                print("partial result")
                System.err.print("failure")
                kotlin.system.exitProcess(7)
            }
        }
    }
}

class ProcessIOTest {
    private fun fixture(mode: String): ProcessBuilder {
        val cp = listOf(IOFixture::class.java, Unit::class.java).joinToString(File.pathSeparator) {
            File(requireNotNull(it.protectionDomain).codeSource.location.toURI()).absolutePath
        }
        return ProcessBuilder(File(System.getProperty("java.home"), "bin/java").path,
            "-cp", cp, IOFixture::class.java.name, mode)
    }

    @Test fun drainsLargeStderrWhileWritingAndReadingBinary() {
        val data = ByteArray(256 * 1024) { it.toByte() }
        val r = ProcessIO.run(fixture("binary"), 10, data)
        assertEquals(0, r.code)
        assertArrayEquals(data, r.bytes)
        assertEquals(160000, r.err.length)
    }
    @Test fun neverReturnsTruncatedBytesAsSuccess() {
        val r = ProcessIO.run(fixture("overflow"), 10, maxBytes = 10)
        assertEquals(125, r.code)
        assertTrue(r.bytes.isEmpty())
        val error = ProcessIO.run(fixture("error"), 10).text()
        assertEquals(7, error.code)
        assertEquals("failure", error.err)
        assertTrue(runCatching { error.require() }.isFailure)
    }
    @Test fun timeoutAndPathQuoting() {
        assertEquals(124, ProcessIO.run(fixture("long"), 1).code)
        assertEquals("'a'\\''b'", Shell.quote("a'b"))
        assertTrue(runCatching { Shell.quote("a\u0000b") }.isFailure)
    }
}
