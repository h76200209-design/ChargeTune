package com.chargetune.tuner.ui.components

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
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.font.FontWeight
import com.chargetune.tuner.state.AppState
import com.chargetune.tuner.ui.theme.isAppDarkTheme
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.material.GlassShape

private val LocalGlass = staticCompositionLocalOf { true }
internal val LocalOceanDark = staticCompositionLocalOf { false }
internal object Ocean {
    val ink: Color @Composable get() = if (LocalOceanDark.current) Color(0xFFF3F8FF) else Color(0xFF102851)
    val muted: Color @Composable get() = if (LocalOceanDark.current) Color(0xFFADC6E6) else Color(0xFF466184)
    val accent: Color @Composable get() = if (LocalOceanDark.current) Color(0xFF72DBFF) else Color(0xFF105CDA)
    val line: Color @Composable get() = ink.copy(alpha = .105f)
    val blue = Color(0xFF1C68ED)
    val violet = Color(0xFF735BEB)
    val mint = Color(0xFF1AD8D8)
}

@Composable
internal fun LiquidScene(app: AppState, content: @Composable () -> Unit) {
    val dark = isAppDarkTheme(app.colorMode)
    CompositionLocalProvider(LocalGlass provides app.enableGlass, LocalOceanDark provides dark) {
        Box(Modifier.fillMaxSize()) {
            Canvas(Modifier.fillMaxSize()) {
                val w = size.width
                val h = size.height
                drawRect(Brush.verticalGradient(if (dark)
                    listOf(Color(0xFF081632), Color(0xFF0B2044), Color(0xFF090F2B))
                    else listOf(Color(0xFFEBF5FF), Color(0xFFD8EBFF), Color(0xFFE8EEFF))))
                fun light(x: Float, y: Float, r: Float, tint: Color) {
                    drawRect(Brush.radialGradient(listOf(tint, tint.copy(alpha = 0f)), Offset(x*w, y*h), r*w))
                }
                light(.06f, .28f, .75f, Ocean.mint.copy(if (dark) .33f else .46f))
                light(1.1f, .24f, .91f, Ocean.blue.copy(if (dark) .73f else .53f))
                light(1f, .65f, .75f, Ocean.violet.copy(if (dark) .42f else .36f))
                light(.04f, .93f, .68f, Color(0xFF22B9FF).copy(if (dark) .36f else .5f))

                fun ribbon(y: Float, span: Float, bend: Float, tint: Color) {
                    val p = Path().apply {
                        moveTo(-.1f*w, y*h)
                        cubicTo(.42f*w, (y+bend)*h, .39f*w, (y-span)*h, 1.1f*w, (y-span)*h)
                    }
                    drawPath(p, Color.White.copy(if (dark) .18f else .55f), style = Stroke(1.1.dp.toPx()))
                    p.cubicTo(.49f*w, (y-span+.025f)*h, .53f*w, (y+bend+.18f)*h, -.1f*w, (y+.09f)*h)
                    p.close()
                    drawPath(p, Brush.linearGradient(listOf(tint.copy(alpha = .12f),
                        Color.White.copy(if (dark) .14f else .43f), tint.copy(alpha = .33f))))
                }
                ribbon(.34f, .21f, .08f, Ocean.mint)
                ribbon(.39f, .17f, .1f, Ocean.blue)
                ribbon(.84f, .33f, -.29f, Ocean.violet)
                ribbon(.97f, .22f, -.32f, Ocean.mint)
            }
            content()
        }
    }
}

@Composable
internal fun Modifier.liquidSurface(radius: Dp = 26.dp): Modifier {
    val dark = LocalOceanDark.current
    val shape = remember(radius) { GlassShape(radius) }
    val glass = LocalGlass.current
    val base = if (dark) Color(0xFF0E2142) else Color(0xFFF9FDFF)
    // The wallpaper is already diffuse. Reuse it through translucent lenses instead of
    // compiling another backdrop blur for every visible card during the first frame.
    val opacity = if (!glass) 1f else if (dark) .66f else .62f
    val sheen = remember(dark) {
        Brush.linearGradient(listOf(Color.White.copy(if (dark) .12f else .46f),
            Color.White.copy(.015f), Color.White.copy(if (dark) .04f else .21f)))
    }
    val edge = remember(dark) {
        Brush.linearGradient(listOf(Color.White.copy(if (dark) .40f else .98f),
            Color.White.copy(.07f), Color.White.copy(if (dark) .22f else .86f)))
    }
    return shadow(7.dp, shape, ambientColor = Ocean.blue.copy(.20f), spotColor = Color(0x40254285))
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
    val background = if (primary && enabled) Brush.horizontalGradient(listOf(Color(0xFF1178ED), Color(0xFF4455EB)))
        else Brush.horizontalGradient(listOf(tone.copy(.115f), tone.copy(.08f)))
    Box(modifier.clip(shape).background(background).clickable(enabled = enabled, onClick = onClick)
        .heightIn(min = 42.dp).padding(horizontal = 14.dp, vertical = 8.dp), contentAlignment = Alignment.Center) {
        Text(label, fontSize = 14.sp, color = tint, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
internal fun Caption(message: String, modifier: Modifier = Modifier) {
    Text(message, color = Ocean.muted, fontSize = 13.sp, lineHeight = 19.sp, modifier = modifier)
}

@Composable
internal fun CardTitle(message: String, modifier: Modifier = Modifier) {
    Text(message, fontSize = 18.sp, color = Ocean.ink, fontWeight = FontWeight.SemiBold, modifier = modifier)
}
