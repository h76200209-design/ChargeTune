package com.chargetune.tuner.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.chargetune.tuner.ui.theme.ChargeTuneColors
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.InfiniteProgressIndicator
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.blur.Backdrop
import top.yukonga.miuix.kmp.blur.LayerBackdrop
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop
import top.yukonga.miuix.kmp.glass.GlassBottomSheet
import top.yukonga.miuix.kmp.glass.GlassBottomSheetDefaults
import top.yukonga.miuix.kmp.glass.GlassDialog
import top.yukonga.miuix.kmp.glass.GlassDialogButton
import top.yukonga.miuix.kmp.glass.GlassDialogButtonRole
import top.yukonga.miuix.kmp.glass.GlassDialogDefaults
import top.yukonga.miuix.kmp.glass.GlassIconButton
import top.yukonga.miuix.kmp.glass.GlassNavigationBarDefaults
import top.yukonga.miuix.kmp.glass.GlassTextField
import top.yukonga.miuix.kmp.glass.glassPanel
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Close1
import top.yukonga.miuix.kmp.icon.symbol.Error1
import top.yukonga.miuix.kmp.icon.symbol.Info
import top.yukonga.miuix.kmp.icon.symbol.Save
import top.yukonga.miuix.kmp.material.GlassColorBlendMode
import top.yukonga.miuix.kmp.material.GlassColorLayer
import top.yukonga.miuix.kmp.material.GlassDefaults
import top.yukonga.miuix.kmp.material.GlassMaterial
import top.yukonga.miuix.kmp.material.GlassShadows
import top.yukonga.miuix.kmp.material.GlassShape
import top.yukonga.miuix.kmp.material.isRuntimeShaderSupported
import top.yukonga.miuix.kmp.symbol.toImageVector
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * 若当前开启液态玻璃且设备支持 AGSL RuntimeShader，则创建供液态玻璃采样的 [LayerBackdrop]。
 */
@Composable
fun rememberAppBackdrop(enableGlass: Boolean): LayerBackdrop? {
    if (!enableGlass || !isRuntimeShaderSupported()) return null
    return rememberLayerBackdrop(backgroundColor = MiuixTheme.colorScheme.surface)
}

/**
 * 卡片透出背景色。浮栏与弹窗各自采样下一层，避免循环录制。
 */
@Composable
fun SectionCard(
    modifier: Modifier = Modifier,
    insideMargin: PaddingValues = PaddingValues(16.dp),
    refract: Boolean = false,
    expand: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .then(if (refract) Modifier.lens(27.dp) else Modifier.liquidSurface())
            .then(if (expand && LocalMotion.current) Modifier.animateContentSize(
                androidx.compose.animation.core.spring(dampingRatio = 1f, stiffness = 440f)) else Modifier)
            .padding(insideMargin),
        content = content,
    )
}

/**
 * 语义化小胶囊标签，用于展示「已授权」「AVB 通过」「已上锁」等状态。
 */
@Composable
fun StatusBadgeChip(
    text: String,
    accentColor: Color,
    modifier: Modifier = Modifier,
    filled: Boolean = false,
) {
    val bgColor = if (filled) accentColor else accentColor.copy(alpha = 0.14f)
    val luminance = accentColor.luminance()
    val textColor = when {
        filled -> if (luminance > .26f) Color(0xFF102851) else Color.White
        LocalOceanDark.current && luminance < .40f -> lerp(accentColor, Color.White, .49f)
        !LocalOceanDark.current && luminance > .18f -> lerp(accentColor, Color.Black, .28f)
        else -> accentColor
    }
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(50))
            .background(bgColor)
            .padding(horizontal = 10.dp, vertical = 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            style = MiuixTheme.textStyles.footnote1,
            fontWeight = FontWeight.SemiBold,
            color = textColor,
        )
    }
}

/**
 * 悬浮液态玻璃状态与提示胶囊。
 *
 * 用于展示实时进度（[busy] 为真时附带旋转指示器）及操作结果反馈（[toast] 非空时显示）。
 */
@Composable
fun GlassStatusPill(
    busy: Boolean,
    busyText: String,
    toast: String?,
    toastError: Boolean,
    isDark: Boolean,
    backdrop: Backdrop?,
    onDismissToast: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val visible = busy || !toast.isNullOrBlank()
    val displayText = if (busy) busyText.ifBlank { "处理中…" } else toast.orEmpty()
    val accent = when {
        busy -> MiuixTheme.colorScheme.primary
        toastError -> ChargeTuneColors.DangerRed
        else -> ChargeTuneColors.SuccessGreen
    }
    val tintAlpha = if (isDark) 0.56f else 0.78f
    val pillColor = if (toastError && !busy) {
        ChargeTuneColors.DangerRed.copy(alpha = if (isDark) 0.36f else 0.22f)
    } else {
        MiuixTheme.colorScheme.surfaceContainer.copy(alpha = tintAlpha)
    }
    val shape = remember { GlassShape(24.dp) }
    val material = remember(pillColor) {
        GlassMaterial(
            blurRadius = 24.dp,
            first = GlassColorLayer(pillColor, GlassColorBlendMode.SrcOver),
        )
    }

    AnimatedVisibility(
        visible = visible,
        enter = fadeIn() + slideInVertically { it / 2 },
        exit = fadeOut() + slideOutVertically { it / 2 },
        modifier = modifier,
    ) {
        Row(
            modifier = Modifier
                .padding(horizontal = 20.dp)
                .glassPanel(
                    backdrop = backdrop,
                    shape = shape,
                    style = GlassDefaults.style(isDark),
                    material = material,
                    stroke = GlassNavigationBarDefaults.stroke(),
                    shadow = GlassShadows.Float,
                    shading = false,
                    fallback = Modifier
                        .clip(shape)
                        .background(MiuixTheme.colorScheme.surfaceContainerHigh),
                )
                .clickable(enabled = !busy, onClick = onDismissToast)
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (busy) {
                InfiniteProgressIndicator(
                    color = accent,
                    size = 18.dp,
                )
            } else {
                Icon(
                    imageVector = if (toastError) {
                        MiuixIcons.Symbol.Error1.toImageVector()
                    } else {
                        MiuixIcons.Symbol.Info.toImageVector()
                    },
                    contentDescription = null,
                    tint = accent,
                    modifier = Modifier.size(18.dp),
                )
            }
            Text(
                text = displayText,
                style = MiuixTheme.textStyles.body2,
                color = MiuixTheme.colorScheme.onSurface,
            )
        }
    }
}

/**
 * 基于 Miuix [GlassDialog] 的高危操作液态玻璃确认弹窗。
 */
@Composable
fun GlassConfirmDialog(
    show: Boolean,
    title: String,
    summary: String,
    confirmText: String,
    destructive: Boolean,
    backdrop: Backdrop?,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    GlassDialog(
        show = show,
        backdrop = backdrop,
        title = title,
        summary = summary,
        onDismissRequest = onDismiss,
        material = GlassDialogDefaults.material(),
        stroke = GlassDialogDefaults.stroke(),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            GlassDialogButton(
                onClick = onDismiss,
                modifier = Modifier.weight(1f),
                role = GlassDialogButtonRole.Normal,
            ) {
                Text(
                    text = "取消",
                    style = MiuixTheme.textStyles.button,
                )
            }
            GlassDialogButton(
                onClick = {
                    onDismiss()
                    onConfirm()
                },
                modifier = Modifier.weight(1f),
                role = if (destructive) {
                    GlassDialogButtonRole.Destructive
                } else {
                    GlassDialogButtonRole.Primary
                },
            ) {
                Text(
                    text = confirmText,
                    style = MiuixTheme.textStyles.button,
                )
            }
        }
    }
}

/**
 * 基于 Miuix [GlassBottomSheet] 的加密温控配置液态玻璃编辑器。
 */
@Composable
fun ThermalEditorSheet(
    fileName: String?,
    initialText: String,
    busy: Boolean,
    backdrop: Backdrop?,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit,
) {
    val show = !fileName.isNullOrBlank()
    val textState = rememberTextFieldState(initialText = initialText)
    var lastLoadedKey by remember { mutableStateOf("") }

    LaunchedEffect(fileName, initialText) {
        val currentKey = "${fileName.orEmpty()}#${initialText.hashCode()}"
        if (show && currentKey != lastLoadedKey) {
            textState.setTextAndPlaceCursorAtEnd(initialText)
            lastLoadedKey = currentKey
        }
    }

    GlassBottomSheet(
        show = show,
        backdrop = backdrop,
        onDismissRequest = onDismiss,
        title = fileName?.let { "编辑 $it" } ?: "编辑配置",
        insideMargin = DpSize(16.dp, 8.dp),
        material = GlassBottomSheetDefaults.material(),
        stroke = GlassBottomSheetDefaults.stroke(),
        startAction = {
            GlassIconButton(
                onClick = onDismiss,
                modifier = Modifier.padding(start = 12.dp),
            ) {
                Icon(
                    imageVector = MiuixIcons.Symbol.Close1.toImageVector(),
                    contentDescription = "关闭",
                    tint = MiuixTheme.colorScheme.onSurface,
                )
            }
        },
        endAction = {
            GlassIconButton(
                onClick = {
                    if (!busy) onSave(textState.text.toString())
                },
                modifier = Modifier.padding(end = 12.dp),
            ) {
                Icon(
                    imageVector = MiuixIcons.Symbol.Save.toImageVector(),
                    contentDescription = "保存",
                    tint = MiuixTheme.colorScheme.primary,
                )
            }
        },
    ) { _ ->
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = "已解密内容，修改后保存会重新加密写回。",
                style = MiuixTheme.textStyles.footnote1,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            )

            val currentText = textState.text.toString()
            Text(
                text = "字符数：${currentText.length}  ·  行数：${currentText.lines().size}",
                style = MiuixTheme.textStyles.footnote2,
                color = MiuixTheme.colorScheme.primary,
            )

            GlassTextField(
                state = textState,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 240.dp, max = 420.dp),
                label = "温控配置明文内容",
                lineLimits = TextFieldLineLimits.MultiLine(minHeightInLines = 10, maxHeightInLines = 22),
                textStyle = MiuixTheme.textStyles.body2.copy(
                    fontFamily = FontFamily.Monospace,
                    fontSize = 12.sp,
                    lineHeight = 18.sp,
                ),
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                TextButton(
                    text = "关闭",
                    onClick = onDismiss,
                    modifier = Modifier.weight(1f),
                )
                TextButton(
                    text = if (busy) "保存中…" else "保存并加密写回",
                    onClick = { onSave(textState.text.toString()) },
                    enabled = !busy,
                    colors = ButtonDefaults.textButtonColorsPrimary(),
                    modifier = Modifier.weight(1.4f),
                )
            }
        }
    }
}
