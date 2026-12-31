package com.chargetune.tuner.ui.pages

import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import com.chargetune.tuner.ui.components.*
import kotlin.math.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import top.yukonga.miuix.kmp.basic.Text

/** The tide and outer scale use the same reported percentage. */
@Composable
internal fun TideGauge(level: Int?, charging: Boolean, modifier: Modifier) {
    val motion = LocalMotion.current
    val ice = LocalGlacier.current
    val dark = LocalOceanDark.current
    val foam = Ocean.foam
    val deep = if (ice) Color(0xFF005F62) else Color(0xFF1845A7)
    val sea = if (ice) Color(0xFF11C7A0) else Color(0xFF249CF2)
    val midnight = if (ice) Color(0xFF062C3D) else Color(0xFF112E65)
    val phase = if (motion && charging && level != null && level in 1..99) {
        // A slow wave does not need a full 120 Hz redraw. Keep the phase tied to frame
        // time, pause with the window and sample it only from the gauge draw pass.
        produceState(0f) {
            val start = withFrameMillis { it }
            while (isActive) {
                delay(34)
                value = withFrameMillis { ((it - start) % 8400) * (2f * PI.toFloat() / 8400f) }
            }
        }
    } else null
    val progress = animateFloatAsState((level ?: 0).coerceIn(0,100)/100f,
        if(motion) tween(280,easing=quickOut) else snap(),label="charge")
    BoxWithConstraints(modifier,contentAlignment=Alignment.Center) {
        Canvas(Modifier.widthIn(max=133.dp).fillMaxWidth().aspectRatio(1f).graphicsLayer()) {
            val d=size.minDimension
            val c=center
            val r=d*.406f
            val t=phase?.value ?: 0f
            val pct=progress.value
            fun pt(x:Float,y:Float)=Offset(c.x+x*r,c.y+y*r)
            fun rect(a:Float)=Rect(c,r*a)
            fun ring(a:Float, brush:Brush, weight:Float) =
                drawCircle(brush,r*a,c,style=Stroke(weight*r))
            fun glint(a:Float,start:Float,sweep:Float,alpha:Float,weight:Float) {
                val box=rect(a)
                drawArc(Color.White.copy(alpha),start,sweep,false,box.topLeft,box.size,
                    style=Stroke(weight*r,cap=StrokeCap.Round))
            }
            // The exterior scale remains readable even when the tide is below the digits.
            drawCircle(Brush.radialGradient(listOf(sea.copy(.35f),sea.copy(0f)),pt(0f,.13f),r*1.15f),r*1.2f,c)
            for(i in 0 until 60) {
                val a = PI * (i/30.0-.5)
                val x=cos(a).toFloat();val y=sin(a).toFloat()
                val lit=i < pct*60
                val color = if(lit) (if(dark) foam else deep).copy(.8f) else
                    (if(dark) Color.White else midnight).copy(.19f)
                val len=if (i%5==0) 1.201f else 1.164f
                drawLine(color,pt(x*1.12f,y*1.12f),pt(x*len,y*len),r*.022f,StrokeCap.Round)
            }
            val spectrum=Brush.sweepGradient(listOf(Color.White,sea.copy(.54f),deep,Color.White,
                foam,Color.White,deep.copy(.5f),Color.White),c)
            ring(1.017f,spectrum,.088f)
            val shell=Path().apply{ addOval(rect(1f)) }
            clipPath(shell) {
                drawCircle(Brush.radialGradient(listOf(deep.copy(.76f),midnight),pt(-.3f,-.64f),r*1.52f),r,c)
                val baseline = c.y+r*(1f-2f*pct)
                fun pool(phase:Float, height:Float, front:Boolean) {
                    val y = baseline + (if (front) .021f else -.018f)*r
                    val amplitude = minOf(1f,pct*14f,(1f-pct)*14f) * height*r
                    val p=Path()
                    for(i in 0..48) {
                        val a=i/48f
                        val dy=amplitude*(sin(a*6.8f+phase)+.36f*cos(2f*phase-a*8.5f))
                        val x=c.x-r+2*r*a
                        if(i==0) p.moveTo(x,y+dy) else p.lineTo(x,y+dy)
                    }
                    if (front) drawPath(p,Color(0xC2DAFFF6),style=Stroke(r*.027f))
                    p.lineTo(c.x+r,c.y+r);p.lineTo(c.x-r,c.y+r);p.close()
                    drawPath(p, if(!front) Brush.horizontalGradient(listOf(sea,foam,Color(0xFFA7FFF5)))
                        else Brush.verticalGradient(listOf(sea,deep,midnight,sea),y,c.y+1.28f*r))
                }
                if(pct>0f) {
                    pool(2.7f-t,.067f,false);pool(t,.085f,true)
                }
                // Peripheral caustic and a soft central shade keep the white readout legible.
                drawCircle(Brush.radialGradient(listOf(Color(0x79001D2C),Color(0x43000E1E),
                    Color.Transparent,foam.copy(.36f),midnight.copy(.12f)),c,r),r,c)
                drawOval(Brush.verticalGradient(listOf(Color.White.copy(.39f),Color.Transparent),
                    pt(0f,-.97f).y,pt(0f,-.22f).y),pt(-.83f,-1f),Size(r*1.4f,r*.92f))
                drawCircle(Brush.radialGradient(listOf(Color.White.copy(.24f),Color.Transparent),pt(.64f,.52f),.52f*r),r,c)
                if(charging) for (i in 0..5) {
                    val x = if(i%2==0) -.72f+.032f*i else .79f-.037f*i
                    val q=(t/(2f*PI.toFloat()) + i*.337f)%1f
                    val y=.79f-q*1.44f
                    if(pt(x,y).y > baseline+.09f*r)
                        drawCircle(Color.White.copy(.49f*sin(PI.toFloat()*q)),r*(.011f+.004f*(i%3)),pt(x,y))
                }
            }
            glint(.958f,208f,49f,.82f,.025f)
            glint(.958f,264f,11f,.64f,.018f)
            glint(.949f,28f,58f,.57f,.019f)
            ring(.998f,spectrum,.014f)
        }
        val fs=((maxWidth.value.coerceAtMost(133f) / if(level==100) 5.15f else 4.25f) /
            LocalDensity.current.fontScale.coerceAtLeast(1f)).toInt().coerceAtLeast(16)
        Row(verticalAlignment=Alignment.CenterVertically) {
            FlowNumber(level?.toString() ?: "—",fs,Color.White,weight=FontWeight.Bold)
            Text("%",fontSize=(fs*.55f).sp,color=Color.White,fontWeight=FontWeight.Medium)
        }
    }
}
