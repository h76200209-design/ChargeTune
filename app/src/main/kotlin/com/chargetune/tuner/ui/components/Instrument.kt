package com.chargetune.tuner.ui.components

import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import top.yukonga.miuix.kmp.basic.Text

internal val quickOut = CubicBezierEasing(.23f,1f,.32f,1f)

// Keep the decimal point and unit anchored. Accessibility sees one value, never
// both the incoming and outgoing digits used by the short rolling transition.
@Composable
internal fun FlowNumber(value: String, size: Int, color: Color, animate: Boolean = true,
                        weight: FontWeight = FontWeight.SemiBold) {
    val motion = LocalMotion.current && animate && value.all { it.isDigit() || it == '.' }
    Row(Modifier.clearAndSetSemantics { contentDescription = value },
        verticalAlignment = Alignment.CenterVertically) {
        val dot = value.indexOf('.').let { if (it < 0) value.length else it }
        value.forEachIndexed { index, ch ->
            key(index-dot) {
                if (!motion || ch == '.') {
                    Text(ch.toString(), color = color, fontSize = size.sp, fontWeight = weight, maxLines = 1)
                } else {
                    AnimatedContent(ch, Modifier.clipToBounds(), transitionSpec = {
                        val dir = if (targetState > initialState) 1 else -1
                        val enter = slideInVertically(tween(210, easing = quickOut)) { dir * it * 2/3 } + fadeIn(tween(150))
                        val exit = slideOutVertically(tween(180, easing = quickOut)) { -dir * it * 2/3 } + fadeOut(tween(130))
                        (enter togetherWith exit).using(null)
                    }, label = "digit") {
                        Text(it.toString(), color = color, fontSize = size.sp, fontWeight = weight, maxLines = 1)
                    }
                }
            }
        }
    }
}

internal enum class Mark { Bolt, Adjust, Chart, Grid, Drop, Heat, Current, Undo, Grip, Check, Close, Cell }

@Composable
internal fun Glyph(mark: Mark, tint: Color, size: Dp = 18.dp, label: String? = null) {
    Canvas(Modifier.size(size).then(if (label != null) Modifier.semantics { contentDescription = label } else Modifier)) {
        val s = this.size.width / 24f
        fun p(x: Int, y: Int) = Offset(s*x,s*y)
        val pen = Stroke(1.85f*s,cap = StrokeCap.Round,join=StrokeJoin.Round)
        fun line(x: Int, y: Int, a: Int, b: Int) =
            drawLine(tint,p(x,y),p(a,b),pen.width,StrokeCap.Round)
        fun ring(x: Int,y: Int,r: Float) = drawCircle(tint,r*s,p(x,y),style=pen)
        when (mark) {
            Mark.Grid -> for (x in listOf(3,14)) for (y in listOf(3,14))
                drawRoundRect(tint,p(x,y),Size(7*s,7*s),CornerRadius(2*s),style=pen)
            Mark.Cell -> {
                drawRoundRect(tint,p(2,6),Size(18*s,12*s),CornerRadius(3*s),style=pen)
                line(23,11,23,13)
                drawRoundRect(tint,p(5,9),Size(9*s,6*s),CornerRadius(s))
            }
            Mark.Bolt -> drawPath(Path().apply {
                moveTo(13*s,1.3f*s);lineTo(3*s,13*s);lineTo(10*s,13*s);lineTo(9*s,22.7f*s)
                lineTo(21*s,10*s);lineTo(13.4f*s,10*s);lineTo(15*s,1.8f*s);close()
            },tint)
            Mark.Adjust -> {
                line(3,7,7,7);ring(10,7,2.8f);line(13,7,21,7)
                line(3,17,11,17);ring(14,17,2.8f);line(17,17,21,17)
            }
            Mark.Heat -> {
                drawPath(Path().apply {
                    moveTo(9*s,12*s); lineTo(9*s,5*s)
                    cubicTo(9*s,s,15*s,s,15*s,5*s);lineTo(15*s,12*s)
                    cubicTo(21*s,16*s,16*s,22*s,12*s,22*s)
                    cubicTo(7*s,22*s,4*s,16*s,9*s,12*s)
                },tint,style=pen)
                drawCircle(tint,2*s,p(12,17));line(12,10,12,17)
            }
            Mark.Current -> {
                drawPath(Path().apply {
                    moveTo(2*s,12*s); cubicTo(7*s,-3*s,14*s,27*s,22*s,12*s)
                },tint,style=pen)
            }
            Mark.Chart -> {line(3,17,9,10);line(9,10,14,14);line(14,14,21,5)}
            Mark.Undo -> {
                drawArc(tint,218f,292f,false,p(4,4),Size(16*s,16*s),style=pen)
                line(5,3,5,9);line(5,9,11,9)
            }
            Mark.Grip -> for (x in listOf(9,15)) for(y in listOf(6,12,18)) drawCircle(tint,1.55f*s,p(x,y))
            Mark.Check -> { line(4,13,10,18);line(10,18,21,6) }
            Mark.Close -> { line(6,6,18,18);line(6,18,18,6) }
            Mark.Drop -> { line(7,10,12,15);line(12,15,17,10) }
        }
    }
}

// Keep the existing slider's gesture handling, accessibility and commit callback.
// The track is painted in its own local coordinates, without another input layer.
@Composable
internal fun Modifier.instrumentTrack(fraction: Float, held: Boolean, enabled: Boolean): Modifier {
    val deep = Ocean.deep
    val foam = Ocean.foam
    val dark = LocalOceanDark.current
    val motion = LocalMotion.current
    val pressure = animateFloatAsState(if (held && motion) 1f else 0f,
        spring(dampingRatio = .82f, stiffness = 610f), label = "pressure")
    return height(46.dp).graphicsLayer { alpha = if (enabled) 1f else .54f }.drawWithContent {
        val h = 26.dp.toPx()
        val r = h / 2
        val rail = RoundRect(Rect(0f,center.y-r,size.width,center.y+r),CornerRadius(r))
        val pad = 17.dp.toPx()
        val x = pad + (size.width-2*pad)*fraction.coerceIn(0f,1f)
        val y = center.y
        clipPath(Path().apply { addRoundRect(rail) }) {
            drawRect(if (dark) Color(0xFF0B1D27) else Color(0xFFDCE8EB))
            drawRect(Brush.horizontalGradient(listOf(deep,foam)),size=Size(x,size.height))
            for (i in 1..39) {
                val a = pad+(size.width-2*pad)*i/40f
                val dy = if (i%5 == 0) 5.dp.toPx() else 2.dp.toPx()
                val tint = if (a < x || dark) Color.White.copy(.52f) else Color(0x66375060)
                drawLine(tint, Offset(a, y-dy),Offset(a,y+dy),1.dp.toPx(),StrokeCap.Round)
            }
            drawRect(Brush.verticalGradient(listOf(Color.Black.copy(.115f),Color.Transparent,Color.White.copy(.12f)),
                startY = y-r, endY = y+r))
        }
        val thumb = pad + pressure.value*2.dp.toPx()
        val c = Offset(x,y)
        drawCircle(Brush.radialGradient(listOf(Color(0x44618788),Color.Transparent),c,thumb*1.28f),thumb*1.28f,c)
        drawCircle(Brush.linearGradient(listOf(Color.White,Color(0xFFD2E4E5),Color.White),
            Offset(x-thumb,y-thumb),Offset(x+thumb,y+thumb)),thumb,c)
        drawCircle(Color.White.copy(.93f),thumb*.88f,c)
        drawCircle(Color.White,thumb,c,style=Stroke(1.dp.toPx()))
        for (i in -1..1) {
            val a = x + i * 3.3.dp.toPx()
            drawLine(deep.copy(.66f), Offset(a,y-3.5.dp.toPx()), Offset(a,y+3.5.dp.toPx()),1.3.dp.toPx(),StrokeCap.Round)
        }
    }
}
