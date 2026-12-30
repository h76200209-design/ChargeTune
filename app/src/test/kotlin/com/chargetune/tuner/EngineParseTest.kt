package com.chargetune.tuner

import com.chargetune.tuner.core.EngineParse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [EngineParse] 解析原生引擎 JSON 输出的单元测试。
 */
class EngineParseTest {
    @Test
    fun `legacy inspection finds a later MCA entry and reports errors`() {
        val info = EngineParse.imageInfo(
            """{"data":{"entries":[{"size":12},{"size":88,"quick_charge":{"max_vbat":4400}}]}}""",
        )
        assertEquals(88, info.entrySize)
        assertEquals(4400, info.maxVbatMv)
        assertTrue(info.hasQuickCharge)
        val failure = org.junit.Assert.assertThrows(IllegalStateException::class.java) {
            EngineParse.imageInfo("""{"ok":false,"message":"bad FDT"}""")
        }
        assertEquals("bad FDT", failure.message)
    }


    @Test
    fun `imageInfo parses full inspect payload accurately`() {
        val raw = """
            {
              "ok": true,
              "data": {
                "sha256": "abc123def456",
                "is_dtbo": true,
                "payload_size": 262144,
                "avb": { "hash": "deadbeef" },
                "entries": [
                  {
                    "size": 120000,
                    "node_count": 42,
                    "quick_charge": {
                      "thermal_disabled": true,
                      "max_vbat": 4550,
                      "qc_normal_charge_fv": 4480,
                      "batt_para_atl": [
                        { "t_low": "-1000", "t_high": "10", "max_current_ma": "3200" },
                        { "t_low": "10", "t_high": "45", "max_current_ma": "12000" },
                        { "t_low": "45", "t_high": "1000", "max_current_ma": "4500" }
                      ]
                    }
                  }
                ]
              }
            }
        """.trimIndent()

        val info = EngineParse.imageInfo(raw)
        assertEquals("abc123def456", info.sha256)
        assertTrue(info.isDtbo)
        assertEquals(262144, info.payloadSize)
        assertEquals(120000, info.entrySize)
        assertEquals(42, info.nodeCount)
        assertTrue(info.thermalDisabled)
        assertEquals(4550, info.maxVbatMv)
        assertEquals(4480, info.chargeFvMv)
        assertTrue(info.hasAvb)
        assertEquals(3, info.paraRows.size)
        assertEquals(-1000, info.paraRows[0].tLow)
        assertEquals(10, info.paraRows[0].tHigh)
        assertEquals(3200, info.paraRows[0].currentMa)
        assertEquals(12000, info.paraRows[1].currentMa)
    }

    @Test
    fun `imageInfo handles missing avb and optional fields`() {
        val raw = """
            {
              "data": {
                "sha256": "0000",
                "is_dtbo": false,
                "payload_size": 1024,
                "avb": null,
                "entries": []
              }
            }
        """.trimIndent()

        val info = EngineParse.imageInfo(raw)
        assertFalse(info.isDtbo)
        assertFalse(info.hasAvb)
        assertNull(info.maxVbatMv)
        assertNull(info.chargeFvMv)
        assertEquals(0, info.entrySize)
        assertEquals(0, info.nodeCount)
        assertTrue(info.paraRows.isEmpty())
    }

    @Test
    fun `result parses patch changes and avb status`() {
        val raw = """
            {
              "ok": true,
              "message": "patched ok",
              "sha256": "99887766",
              "avb_verified": true,
              "changes": [
                {
                  "node": "qcom,battery",
                  "property": "qti,fastchg-power",
                  "before": "67W",
                  "after": "80W"
                }
              ]
            }
        """.trimIndent()

        val res = EngineParse.result(raw)
        assertTrue(res.ok)
        assertEquals("patched ok", res.message)
        assertEquals("99887766", res.sha256)
        assertEquals(true, res.avbVerified)
        assertEquals(1, res.changes.size)
        assertEquals("qcom,battery", res.changes[0].node)
        assertEquals("qti,fastchg-power", res.changes[0].property)
        assertEquals("67W", res.changes[0].before)
        assertEquals("80W", res.changes[0].after)
    }
}
