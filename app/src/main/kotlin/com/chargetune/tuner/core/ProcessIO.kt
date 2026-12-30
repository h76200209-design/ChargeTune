package com.chargetune.tuner.core

import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread

/** Drain both pipes concurrently, including on non-zero exit. Never accept partial binary data. */
internal object ProcessIO {
    data class Output(val code: Int, val bytes: ByteArray, val err: String) {
        fun text() = Shell.Result(code, bytes.toString(Charsets.UTF_8), err)
    }

    fun run(builder: ProcessBuilder, timeoutSec: Int, input: ByteArray? = null,
            maxBytes: Int = 4 * 1024 * 1024): Output {
        require(timeoutSec > 0 && maxBytes > 0)
        val process = builder.redirectErrorStream(false).start()
        val out = ByteArrayOutputStream(minOf(8192, maxBytes))
        val err = ByteArrayOutputStream()
        val failure = AtomicReference<String?>()
        fun pump(name: String, source: InputStream, sink: ByteArrayOutputStream, limit: Int) =
            thread(name = "ct-$name", isDaemon = true) {
                try {
                    source.use {
                        val buffer = ByteArray(16384)
                        while (true) {
                            val n = it.read(buffer)
                            if (n < 0) break
                            if (n > limit - sink.size()) {
                                failure.compareAndSet(null, "命令输出超过读取上限")
                                process.destroyForcibly()
                                break
                            }
                            sink.write(buffer, 0, n)
                        }
                    }
                } catch (e: Exception) {
                    failure.compareAndSet(null, "命令输出中断，${e.message.orEmpty()}")
                }
            }
        val stdout = pump("out", process.inputStream, out, maxBytes)
        val stderr = pump("err", process.errorStream, err, 256 * 1024)
        val stdin = thread(name = "ct-in", isDaemon = true) {
            try {
                process.outputStream.use { if (input != null) it.write(input) }
            } catch (e: Exception) {
                failure.compareAndSet(null, "命令输入中断，${e.message.orEmpty()}")
            }
        }
        try {
            if (!process.waitFor(timeoutSec.toLong(), TimeUnit.SECONDS)) {
                process.destroyForcibly()
                return Output(124, byteArrayOf(), "命令超时（${timeoutSec}s），请重新读取状态")
            }
            // Inherited file descriptors in a detached child must not block the UI forever.
            val workers = listOf(stdout, stderr, stdin)
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2)
            for (worker in workers) worker.join(maxOf(1L, (deadline - System.nanoTime()) / 1_000_000L))
            if (workers.any { it.isAlive }) return Output(124, byteArrayOf(), "命令管道未关闭，请检查结果")
            failure.get()?.let { return Output(125, byteArrayOf(), it) }
            return Output(process.exitValue(), out.toByteArray(), err.toString("UTF-8"))
        } finally {
            if (process.isAlive) process.destroyForcibly()
        }
    }
}
