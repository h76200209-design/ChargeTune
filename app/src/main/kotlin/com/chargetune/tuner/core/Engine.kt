package com.chargetune.tuner.core

import android.content.Context
import org.json.JSONObject
import java.io.File

/**
 * 原生 Rust 引擎 `libchargetune.so` 调用封装。
 *
 * 支持 `inspect`、`patch`、`thermal-dec`、`thermal-enc`、`thermal-info` 等子命令，
 * 依赖 `useLegacyPackaging = true` 将 `.so` 解压至 `nativeLibraryDir`。
 */
object Engine {

    private const val LIB = "libchargetune.so"

    @Volatile
    private var cached: File? = null

    /**
     * 定位并校验原生引擎二进制文件是否可执行。
     */
    fun binary(ctx: Context): File {
        cached?.let {
            if (it.exists() && it.canExecute()) return it
        }
        val f = File(ctx.applicationInfo.nativeLibraryDir, LIB)
        if (!f.exists()) {
            throw IllegalStateException("引擎缺失：${f.absolutePath} 不存在（abiFilters 与设备架构不匹配？）")
        }
        f.setExecutable(true, false)
        if (!f.canExecute()) {
            throw IllegalStateException("引擎无法执行：${f.absolutePath}")
        }
        cached = f
        return f
    }

    /**
     * 启动原生引擎进程并收集其 JSON 输出。
     *
     * @param ctx Android 上下文，用于获取 `nativeLibraryDir` 与工作缓存目录
     * @param args 传递给 `chargetune-core` 的命令行参数
     */
    fun run(ctx: Context, vararg args: String): String {
        val bin = binary(ctx)
        return try {
            val cmd = listOf(bin.absolutePath) + args.toList()
            val result = ProcessIO.run(ProcessBuilder(cmd).directory(ctx.cacheDir), 90,
                maxBytes = 16 * 1024 * 1024).text()
            check(result.ok) {
                result.err.ifBlank { result.out.take(1024) }.ifBlank { "引擎异常退出（${result.code}）" }
            }
            return result.out.ifBlank {
                throw IllegalStateException(result.err.ifBlank { "引擎未返回结果" })
            }
        } catch (e: IllegalStateException) {
            throw e
        } catch (e: Throwable) {
            throw IllegalStateException("启动引擎失败: ${e.message}", e)
        }
    }
}

/**
 * 原生引擎 JSON 输出解析器。
 */
object EngineParse {

    /**
     * 解析 `inspect <img>` 返回的 JSON，构造 [ImageInfo]。
     */
    fun imageInfo(raw: String): ImageInfo {
        val root = JSONObject(raw.trim())
        check(root.optBoolean("ok", true)) { root.optString("message", "解析失败") }
        val data = root.getJSONObject("data")
        val entries = data.getJSONArray("entries")
        val entry = (0 until entries.length()).map { entries.getJSONObject(it) }
            .firstOrNull { (it.optJSONObject("quick_charge")?.length() ?: 0) > 0 }
            ?: entries.optJSONObject(0)
        val qc = entry?.optJSONObject("quick_charge")

        val rows = mutableListOf<ParaRow>()
        val paraArray = qc?.optJSONArray("batt_para_atl")
        if (paraArray != null) {
            for (i in 0 until paraArray.length()) {
                val obj = paraArray.getJSONObject(i)
                rows.add(
                    ParaRow(
                        tLow = obj.optString("t_low").toIntOrNull() ?: 0,
                        tHigh = obj.optString("t_high").toIntOrNull() ?: 0,
                        currentMa = obj.optString("max_current_ma").toIntOrNull() ?: 0,
                    ),
                )
            }
        }

        return ImageInfo(
            sha256 = data.optString("sha256"),
            isDtbo = data.optBoolean("is_dtbo"),
            payloadSize = data.optInt("payload_size"),
            entrySize = entry?.optInt("size") ?: 0,
            nodeCount = entry?.optInt("node_count") ?: 0,
            thermalDisabled = qc?.optBoolean("thermal_disabled") ?: false,
            maxVbatMv = if (qc != null && qc.has("max_vbat")) qc.optInt("max_vbat") else null,
            chargeFvMv = if (qc != null && qc.has("qc_normal_charge_fv")) qc.optInt("qc_normal_charge_fv") else null,
            paraRows = rows,
            hasAvb = !data.isNull("avb") && data.has("avb"),
            hasQuickCharge = qc != null && qc.length() > 0,
        )
    }

    /**
     * 解析 `patch` / `thermal-dec` / `thermal-enc` 等操作返回的 JSON，构造 [EngineResult]。
     */
    fun result(raw: String): EngineResult {
        val trimmed = raw.trim()
        val root = JSONObject(trimmed)
        val changesList = mutableListOf<Change>()
        val changesArray = root.optJSONArray("changes")
        if (changesArray != null) {
            for (i in 0 until changesArray.length()) {
                val item = changesArray.getJSONObject(i)
                changesList.add(
                    Change(
                        node = item.optString("node"),
                        property = item.optString("property"),
                        before = item.optString("before"),
                        after = item.optString("after"),
                    ),
                )
            }
        }
        return EngineResult(
            ok = root.optBoolean("ok", false),
            message = root.optString("message"),
            sha256 = if (root.has("sha256")) root.optString("sha256") else null,
            avbVerified = if (root.has("avb_verified")) root.optBoolean("avb_verified") else null,
            changes = changesList,
            raw = trimmed,
        )
    }
}
