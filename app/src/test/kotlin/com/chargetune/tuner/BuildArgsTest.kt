package com.chargetune.tuner

import com.chargetune.tuner.state.buildPatchArgs
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 验证 [buildPatchArgs] 命令行构造逻辑与原生二进制 `libchargetune.so` 协议完全一致。
 */
class BuildArgsTest {

    @Test
    fun `buildPatchArgs includes all flags in exact order when enabled`() {
        val args = buildPatchArgs(
            imgPath = "/data/local/tmp/stock.img",
            outPath = "/data/local/tmp/patched.img",
            powerW = " 70 ",
            hotPowerW = "55",
            derateC = "46",
            voltageMv = "4550",
            thermalOff = true,
            thirdPps = true,
            ovpMode = 1,
            dry = true,
        )

        assertEquals(
            listOf(
                "patch",
                "/data/local/tmp/stock.img",
                "/data/local/tmp/patched.img",
                "--power", "70",
                "--hot", "55",
                "--derate", "46",
                "--voltage", "4550",
                "--thermal-off",
                "--third-pps",
                "--ovp", "on",
                "--dry",
            ),
            args,
        )
    }

    @Test
    fun `buildPatchArgs handles ovp off and skips blank or invalid numbers`() {
        val args = buildPatchArgs(
            imgPath = "/in.img",
            outPath = "/out.img",
            powerW = "",
            hotPowerW = "abc",
            derateC = "45",
            voltageMv = "   ",
            thermalOff = false,
            thirdPps = false,
            ovpMode = 2,
            dry = false,
        )

        assertEquals(
            listOf(
                "patch",
                "/in.img",
                "/out.img",
                "--derate", "45",
                "--ovp", "off",
            ),
            args,
        )
    }

    @Test
    fun `buildPatchArgs omits ovp flag when ovpMode is keep`() {
        val args = buildPatchArgs(
            imgPath = "/in.img",
            outPath = "/out.img",
            powerW = "60",
            hotPowerW = "",
            derateC = "",
            voltageMv = "",
            thermalOff = false,
            thirdPps = false,
            ovpMode = 0,
            dry = false,
        )

        assertEquals(
            listOf(
                "patch",
                "/in.img",
                "/out.img",
                "--power", "60",
            ),
            args,
        )
    }
}
