package com.chargetune.tuner.core

/**
 * 温度段充电电流限制表项。
 *
 * @property tLow 温度区间下限（°C）
 * @property tHigh 温度区间上限（°C）
 * @property currentMa 该温度区间允许的最大充电电流（mA）
 */
data class ParaRow(
    val tLow: Int,
    val tHigh: Int,
    val currentMa: Int,
)

/**
 * DTBO 镜像解析后的核心充电与设备树参数快照。
 *
 * @property sha256 镜像 SHA-256 摘要
 * @property isDtbo 是否为有效的 DTBO 格式
 * @property payloadSize DTBO 载荷字节数
 * @property entrySize 选中的设备树条目字节数
 * @property nodeCount 解析到的设备树节点数
 * @property thermalDisabled 系统充电温控节点是否已禁用
 * @property maxVbatMv 最大电池电压（mV），若节点未包含则为 `null`
 * @property chargeFvMv 满充截止电压（mV），若节点未包含则为 `null`
 * @property paraRows 温度段电流上限列表
 * @property hasAvb 镜像是否包含 AVB 校验块
 */
data class ImageInfo(
    val sha256: String,
    val isDtbo: Boolean,
    val payloadSize: Int,
    val entrySize: Int,
    val nodeCount: Int,
    val thermalDisabled: Boolean,
    val maxVbatMv: Int?,
    val chargeFvMv: Int?,
    val paraRows: List<ParaRow>,
    val hasAvb: Boolean,
    val hasQuickCharge: Boolean = false,
)

/**
 * 单项设备树属性修改记录。
 *
 * @property node 目标设备树节点名
 * @property property 修改的属性名
 * @property before 修改前的值
 * @property after 修改后的值
 */
data class Change(
    val node: String,
    val property: String,
    val before: String,
    val after: String,
)

/**
 * 原生引擎 `libchargetune.so` 执行返回的统一结果。
 *
 * @property ok 操作是否成功
 * @property message 引擎返回的消息或错误说明
 * @property sha256 生成镜像的 SHA-256 摘要（仅写盘操作返回）
 * @property avbVerified AVB 摘要是否校验通过
 * @property changes 产生的设备树变更列表
 * @property raw 引擎原始输出文本
 */
data class EngineResult(
    val ok: Boolean,
    val message: String,
    val sha256: String? = null,
    val avbVerified: Boolean? = null,
    val changes: List<Change> = emptyList(),
    val raw: String = "",
)
