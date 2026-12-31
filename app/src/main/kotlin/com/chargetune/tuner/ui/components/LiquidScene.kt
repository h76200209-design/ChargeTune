package com.chargetune.tuner.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.semantics.Role
import top.yukonga.miuix.kmp.blur.Backdrop
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.glass.glassPanel
import top.yukonga.miuix.kmp.glass.GlassNavigationBarDefaults
import top.yukonga.miuix.kmp.material.GlassDefaults
import top.yukonga.miuix.kmp.material.GlassShadows
import top.yukonga.miuix.kmp.material.GlassColorLayer
import top.yukonga.miuix.kmp.material.GlassColorBlendMode
import top.yukonga.miuix.kmp.material.GlassMaterial
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.font.FontWeight
import com.chargetune.tuner.state.AppState
import com.chargetune.tuner.ui.theme.isAppDarkTheme
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.material.GlassShape

internal val LocalGlass = staticCompositionLocalOf { true }
internal val LocalOceanDark = staticCompositionLocalOf { false }
internal val LocalMotion = staticCompositionLocalOf { true }
internal val LocalGlacier = staticCompositionLocalOf { true }
private val LocalWater = staticCompositionLocalOf<Backdrop?> { null }

internal object Ocean {
    val ink: Color @Composable get() = if (LocalOceanDark.current) Color(0xFFF0FAFA) else Color(0xFF10282F)
    val muted: Color @Composable get() = if (LocalOceanDark.current) Color(0xFFA6BEC6) else Color(0xFF516771)
    val accent: Color @Composable get() = if (LocalGlacier.current) {
        if (LocalOceanDark.current) Color(0xFF69EDDA) else Color(0xFF006C68)
    } else if (LocalOceanDark.current) Color(0xFF98C9FF) else Color(0xFF1254BB)
    val deep: Color @Composable get() = if (LocalGlacier.current) Color(0xFF006F72) else Color(0xFF154BCC)
    val foam: Color @Composable get() = if (LocalGlacier.current) Color(0xFF42D9B4) else Color(0xFF4EBFF9)
    val indigo: Color @Composable get() = if (LocalGlacier.current) Color(0xFF14678A) else Color(0xFF625ADB)
    val line: Color @Composable get() = ink.copy(alpha = if (LocalOceanDark.current) .14f else .092f)
    val blue = Color(0xFF147AC4)
    val violet = Color(0xFF735BEB)
    val mint = Color(0xFF23CBA8)
}

@Composable
internal fun LiquidScene(app: AppState, ready: Boolean, shift: () -> Float, content: @Composable () -> Unit) {
    val dark = isAppDarkTheme(app.colorMode)
    val glacier = app.colorMode >= 6
    val motion = ready && !app.reduceMotion && android.animation.ValueAnimator.areAnimatorsEnabled()
    // The background is sampled independently of the interactive layers. Never sample
    // a panel's own content (or blur the labels layered above it).
    val water = rememberAppBackdrop(ready && app.enableGlass)
    CompositionLocalProvider(LocalGlass provides app.enableGlass, LocalOceanDark provides dark,
        LocalGlacier provides glacier, LocalMotion provides motion, LocalWater provides water) {
        Box(Modifier.fillMaxSize()) {
            val shade = if (glacier) Color(0xFF8DEBD8) else Color(0xFF90C1FD)
            val horizon = if (glacier) Color(0xFF7BAEC7) else Color(0xFF8F98E7)
            Canvas(Modifier.fillMaxSize().then(if (water == null) Modifier else Modifier.layerBackdrop(water))
                .graphicsLayer {
                    scaleX = 1.12f
                    translationX = if (motion) (1.5f - shift()) * size.width * .034f else 0f
                }) {
                val w = size.width
                val h = size.height
                drawRect(Brush.verticalGradient(if (dark)
                    listOf(Color(0xFF0A1A23), Color(0xFF09161E), Color(0xFF050F18))
                    else listOf(Color(0xFFF4F8F9), Color(0xFFE2EDF1), Color(0xFFF2F6FB))))
                fun aura(x: Float, y: Float, r: Float, tone: Color, alpha: Float) {
                    drawRect(Brush.radialGradient(listOf(tone.copy(alpha), tone.copy(0f)), Offset(w*x, h*y), r*w))
                }
                aura(.94f, .20f, .82f, shade, if (dark) .29f else .85f)
                aura(.07f, .50f, .67f, horizon, if (dark) .23f else .38f)
                aura(.96f, .84f, .90f, horizon, if (dark) .20f else .36f)
                aura(.10f, .95f, .64f, shade, if (dark) .14f else .47f)
                // Each sheet has its own caustic, soft body and a narrow polished lip.
                fun fold(start: Float, end: Float, bend: Float, tone: Color) {
                    val path = Path().apply {
                        moveTo(-.1f*w, start*h)
                        cubicTo(.60f*w, (start+bend)*h, .65f*w, (end+.02f)*h, 1.1f*w, end*h)
                    }
                    drawPath(path, Color.White.copy(if (dark) .15f else .70f), style = Stroke(1.25.dp.toPx()))
                    path.cubicTo(.55f*w,(end+.14f)*h,.76f*w,(start+bend+.12f)*h,-.1f*w,(start+.08f)*h)
                    path.close()
                    drawPath(path, Brush.linearGradient(listOf(Color.White.copy(if(dark) .05f else .52f),
                        tone.copy(if(dark) .10f else .32f), Color.White.copy(.015f)),Offset(0f,start*h),Offset(w,end*h)))
                }
                fold(.43f,.08f,-.025f,shade)
                fold(.47f,.135f,.02f,horizon)
                fold(.92f,.66f,-.21f,shade)
            }
            content()
        }
    }
}

// Only the floating selector and main control panel need live background refraction.
@Composable
internal fun Modifier.lens(radius: Dp): Modifier {
    val water = LocalWater.current ?: return liquidSurface(radius)
    val shape = remember(radius) { GlassShape(radius) }
    val dark = LocalOceanDark.current
    val tint = if (dark) Color(0xC9162C35) else Color(0xACFFFFFF)
    val material = remember(tint) {
        GlassMaterial(blurRadius = 12.dp, first = GlassColorLayer(tint, GlassColorBlendMode.SrcOver))
    }
    return glassPanel(backdrop = water, shape = shape, style = GlassDefaults.style(dark),
        material = material, stroke = GlassNavigationBarDefaults.stroke(), shadow = GlassShadows.Float,
        shading = false, fallback = Modifier.clip(shape).background(tint)).clip(shape)
}

@Composable
internal fun Modifier.touchAction(enabled: Boolean, onClick: () -> Unit): Modifier {
    val source = remember { MutableInteractionSource() }
    val hold by source.collectIsPressedAsState()
    val motion = LocalMotion.current
    val zoom = animateFloatAsState(if (hold && enabled && motion) .962f else 1f,
        spring(dampingRatio = .82f, stiffness = 640f), label = "press")
    return graphicsLayer {
        scaleX = zoom.value
        scaleY = zoom.value
        alpha = if (hold && enabled) .81f else 1f
    }.clickable(interactionSource = source, indication = null, enabled = enabled, role = Role.Button, onClick = onClick)
}

@Composable
internal fun Modifier.liquidSurface(radius: Dp = 26.dp): Modifier {
    val dark = LocalOceanDark.current
    val shape = remember(radius) { GlassShape(radius) }
    val glass = LocalGlass.current
    val base = if (dark) Color(0xFF152933) else Color(0xFFFCFEFF)
    // The wallpaper is already diffuse. Reuse it through translucent lenses instead of
    // compiling another backdrop blur for every visible card during the first frame.
    val opacity = if (!glass) 1f else if (dark) .76f else .72f
    val sheen = remember(dark) {
        Brush.linearGradient(listOf(Color.White.copy(if (dark) .065f else .42f),
            Color.White.copy(.015f), Color.White.copy(if (dark) .04f else .21f)))
    }
    val edge = remember(dark) {
        Brush.linearGradient(listOf(Color.White.copy(if (dark) .27f else .98f),
            Color.White.copy(.07f), Color.White.copy(if (dark) .22f else .86f)))
    }
    return shadow(5.dp, shape, ambientColor = Color(0x19335963), spotColor = Color(0x20325468))
        .clip(shape).background(base.copy(alpha = opacity)).background(sheen).border(1.dp, edge, shape)
}

@Composable
internal fun LiquidPage(
    title: String, bottom: Dp, modifier: Modifier = Modifier,
    actions: @Composable RowScope.() -> Unit = {},
    scroll: androidx.compose.foundation.lazy.LazyListState = androidx.compose.foundation.lazy.rememberLazyListState(),
    content: LazyListScope.() -> Unit,
) {
    LazyColumn(
        state = scroll,
        modifier = modifier.fillMaxSize().statusBarsPadding().displayCutoutPadding(),
        contentPadding = PaddingValues(top = 14.dp, bottom = maxOf(bottom, 84.dp) + 18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item(key = "heading") {
            Row(Modifier.fillMaxWidth().padding(horizontal = 21.dp).heightIn(min = 44.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Text(title, fontSize = 26.sp, fontWeight = FontWeight.Bold, color = Ocean.ink,
                    modifier = Modifier.weight(1f))
                actions()
            }
        }
        content()
    }
}

@Composable
internal fun PillAction(label: String, enabled: Boolean, modifier: Modifier = Modifier,
                        primary: Boolean = false, tone: Color = Ocean.accent, onClick: () -> Unit) {
    val shape = RoundedCornerShape(50)
    val tint = if (!enabled) Ocean.muted.copy(.55f) else if (primary) Color.White else tone
    val background = if (primary && enabled) Brush.linearGradient(listOf(Ocean.deep, Ocean.indigo))
        else Brush.horizontalGradient(listOf(tone.copy(.115f), tone.copy(.08f)))
    Box(modifier.touchAction(enabled, onClick).clip(shape).background(background)
        .heightIn(min = 44.dp).padding(horizontal = 11.dp, vertical = 8.dp), contentAlignment = Alignment.Center) {
        Text(label, fontSize = 14.sp, color = tint, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
internal fun Caption(message: String, modifier: Modifier = Modifier) {
    Text(message, color = Ocean.muted, fontSize = 13.sp, lineHeight = 19.sp, modifier = modifier)
}

@Composable
internal fun CardTitle(message: String, modifier: Modifier = Modifier) {
    Text(message, fontSize = 17.sp, color = Ocean.ink, fontWeight = FontWeight.SemiBold, modifier = modifier)
}
