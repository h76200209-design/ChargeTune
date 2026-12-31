package com.chargetune.tuner.ui.pages

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.semantics.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.border
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.platform.LocalDensity
import kotlin.math.cos
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.chargetune.tuner.core.BatteryPoint
import com.chargetune.tuner.state.AppState
import com.chargetune.tuner.ui.components.*
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.PI
import kotlin.math.sin
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.blur.Backdrop
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Download
import top.yukonga.miuix.kmp.symbol.toImageVector

@Composable
internal fun HomePage(app: AppState, bottom: Dp, backdrop: Backdrop?, scroll: androidx.compose.foundation.lazy.LazyListState,
                      manage: Boolean, powerRequest: Int, select: (Boolean) -> Unit) {
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) {
        it?.let(app::exportSession)
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) {
        it?.let(app::readBaa)
    }
    var edit by remember(manage, powerRequest) { mutableStateOf(false) }
    LazyColumn(
        state = scroll,
        modifier = Modifier.fillMaxSize().statusBarsPadding().displayCutoutPadding(),
        contentPadding = PaddingValues(top = 8.dp, bottom = maxOf(bottom, 84.dp) + 18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item("brand") {
            Row(Modifier.fillMaxWidth().padding(horizontal = 19.dp).heightIn(min = 44.dp),
                verticalAlignment = Alignment.CenterVertically) {
                val deep = Ocean.deep
                val foam = Ocean.foam
                Box(Modifier.size(34.dp).clip(RoundedCornerShape(12.dp))
                    .background(Brush.linearGradient(listOf(foam, deep, Ocean.indigo)))
                    .border(.75.dp,Color.White.copy(.5f),RoundedCornerShape(12.dp)),contentAlignment=Alignment.Center) {
                    Glyph(Mark.Bolt,Color.White,23.dp)
                }
                Spacer(Modifier.width(9.dp))
                BoxWithConstraints(Modifier.weight(1f)) {
                    val size = (maxWidth.value / (5.3f * LocalDensity.current.fontScale)).coerceIn(13f, 23f)
                    Text("ChargeTune", color = Ocean.ink, fontWeight = FontWeight.SemiBold, fontSize = size.sp,
                        letterSpacing = (-.7).sp, maxLines = 1)
                }
                Row(Modifier.touchAction(!app.busy && !edit) {
                    if (app.rooted) app.init() else app.requestRoot()
                }.heightIn(min=44.dp).padding(horizontal=8.dp),verticalAlignment = Alignment.CenterVertically) {
                    val dot = if (app.rooted) Color(0xFF00AA82) else Ocean.muted
                    Box(Modifier.size(13.dp).background(dot.copy(.17f),CircleShape),contentAlignment=Alignment.Center) {
                        Box(Modifier.size(6.dp).background(dot,CircleShape))
                    }
                    Spacer(Modifier.width(5.dp))
                    Text(if (app.rooted) "已授权" else "授权 root", color = Ocean.muted, fontSize = 13.sp)
                }
                if (!manage) Box(Modifier.size(44.dp).touchAction(!app.busy) { edit = !edit }
                    .padding(3.dp).liquidSurface(19.dp),contentAlignment=Alignment.Center) {
                    Glyph(if(edit) Mark.Close else Mark.Grid,Ocean.ink,20.dp, if(edit) "取消排序" else "首页排序")
                }
            }
        }
        if (edit) {
            item("arrange") {
                ArrangeDashboard(app.homeOrder,{ edit = false }) {
                    app.saveHomeOrder(it)
                    edit = false
                    scroll.requestScrollToItem(0)
                }
            }
        } else {
            item("switch") {
                Segments("实时功率", "循环与容量", manage,
                    Modifier.padding(horizontal = 16.dp).fillMaxWidth().lens(26.dp), large = true, select = select)
            }
            if (manage) {
                batteryCards(app, backdrop) { picker.launch(arrayOf("*/*")) }
            } else for (id in app.homeOrder) item(id) {
                when(id) {
                    "power" -> PowerCard(app.samples.lastOrNull(), app.scene.warning, app.details.protocol)
                    "live" -> LivePower(app)
                    "trend" -> TrendCard(app) { export.launch("ChargeTune_${System.currentTimeMillis()}.csv") }
                }
            }
        }
    }
}

@Composable
internal fun Segments(left: String, right: String, second: Boolean, modifier: Modifier = Modifier,
                      large: Boolean = false, select: (Boolean) -> Unit) {
    val dark = LocalOceanDark.current
    val fraction = animateFloatAsState(if (second) 1f else 0f,
        if (LocalMotion.current) spring(dampingRatio = .86f, stiffness = 480f) else snap(),label="selection")
    val width = if (left == "W") 102.dp else 112.dp
    val fill = if (dark) Color(0xFF2C4B54) else Color.White
    Box((if (large) modifier else modifier.width(width)).padding(4.dp)) {
        Box(Modifier.matchParentSize().padding(vertical=if (large) 0.dp else 1.dp)) {
            Box(Modifier.fillMaxHeight().fillMaxWidth(.5f)
                .graphicsLayer { translationX = size.width*fraction.value }
                .shadow(3.dp,CircleShape,spotColor=Color(0x6635424D))
                .background(fill,CircleShape).border(.8.dp,Color.White.copy(if (dark) .17f else .90f),CircleShape))
        }
        Row(Modifier.fillMaxWidth(),verticalAlignment = Alignment.CenterVertically) {
            listOf(left, right).forEachIndexed { index, label ->
                val active = (index == 1) == second
                Box(Modifier.weight(1f).heightIn(min=if(large) 41.dp else 35.dp).clip(CircleShape)
                    .selectable(active,role=Role.Tab) { select(index == 1) },
                    contentAlignment = Alignment.Center) {
                    Text(label, color = if (active) Ocean.accent else Ocean.muted, fontSize = if (large) 15.sp else 13.sp,
                        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium)
                }
            }
        }
    }
}

private fun Number?.formatted(digits: Int = 1) = this?.let { String.format(Locale.ROOT, "%.${digits}f", toDouble()) } ?: "—"

@Composable
private fun PowerCard(point: BatteryPoint?, warning: Boolean, protocol: String?) {
    SectionCard(insideMargin = PaddingValues(horizontal = 18.dp, vertical = 14.dp)) {
        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
            Column(Modifier.weight(1.23f)) {
                Row(verticalAlignment=Alignment.CenterVertically) {
                    Glyph(Mark.Bolt,Ocean.accent,16.dp)
                    Spacer(Modifier.width(5.dp))
                    Text("电池侧功率",color=Ocean.muted,fontWeight=FontWeight.Medium,fontSize=14.sp)
                }
                val power=point?.watts
                val reading=power.formatted(if (power != null && power>=100) 1 else 2)
                val scale=LocalDensity.current.fontScale.coerceAtLeast(1f)
                BoxWithConstraints(Modifier.fillMaxWidth().padding(vertical=4.dp)) {
                    val font=(maxWidth.value/(3.38f*scale)).toInt().coerceIn(26,48)
                    Row(verticalAlignment=Alignment.CenterVertically) {
                        FlowNumber(reading,font,Ocean.ink)
                        Text(" W",fontSize=19.sp,color=Ocean.muted,fontWeight=FontWeight.Medium,
                            modifier=Modifier.padding(top=(font/3).dp))
                    }
                }
                Row(verticalAlignment=Alignment.CenterVertically) {
                    val charging=point?.status=="充电中"
                    val tint=if(charging) Ocean.accent else Ocean.muted
                    Box(Modifier.background(tint.copy(.105f),CircleShape).padding(horizontal=9.dp,vertical=4.dp)) {
                        Text(point?.status?:"采样中",fontSize=13.sp,color=tint,fontWeight=FontWeight.SemiBold)
                    }
                    val source=if(point?.source=="电池供电") null else protocol ?: point?.source
                    if(!source.isNullOrBlank()) Text(source,Modifier.padding(start=8.dp),fontSize=13.sp,
                        color=Ocean.muted,maxLines=1,overflow=androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                }
            }
            TideGauge(point?.level, point?.status=="充电中", Modifier.weight(1f))
        }
        Spacer(Modifier.height(10.dp))
        Box(Modifier.fillMaxWidth().height(1.dp).background(Ocean.line))
        Spacer(Modifier.height(12.dp))
        Row(Modifier.fillMaxWidth(),verticalAlignment = Alignment.CenterVertically) {
            Metric("温度",point?.temperature.formatted(),"°C",Modifier.weight(1f),warning,Mark.Heat)
            Box(Modifier.width(1.dp).height(28.dp).background(Ocean.line))
            Metric("电压",point?.voltageMv?.div(1000.0).formatted(2),"V",Modifier.weight(1f),icon=Mark.Bolt)
            Box(Modifier.width(1.dp).height(28.dp).background(Ocean.line))
            Metric("电流",point?.currentUa?.div(1000000.0).formatted(2),"A",Modifier.weight(1f),icon=Mark.Current)
        }
    }
}

@Composable
internal fun Metric(label: String, value: String, unit: String, modifier: Modifier, warn: Boolean = false, icon: Mark? = null) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if(icon!=null) {
                Glyph(icon,if(warn) Color(0xFFE05554) else Ocean.accent,14.dp)
                Spacer(Modifier.width(4.dp))
            }
            Caption(label)
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(value, fontSize = 19.sp, fontWeight = FontWeight.SemiBold,
                color = if (warn) Color(0xFFEB526A) else Ocean.ink)
            Text(" $unit", fontSize = 12.sp, color = Ocean.muted)
        }
    }
}

private val chartTime = DateTimeFormatter.ofPattern("HH:mm:ss")
private fun BatteryPoint.stamp(): String = Instant.ofEpochMilli(time).atZone(ZoneId.systemDefault()).format(chartTime)

@Composable
private fun TrendCard(app: AppState, export: () -> Unit) {
    var temperature by rememberSaveable { mutableStateOf(false) }
    val samples = app.samples.takeLast(60)
    val values = samples.map { if (temperature) it.temperature?.toDouble() else it.watts }
    val valid = values.filterNotNull()
    val unit = if (temperature) "°C" else "W"
    val digits = if (temperature) 1 else 2
    val tint = if (temperature && !LocalOceanDark.current) Ocean.violet else Ocean.accent
    SectionCard {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            BoxWithConstraints(Modifier.weight(1f)) {
                val available = maxWidth.value
                val label = 68f * LocalDensity.current.fontScale
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (available >= label + 36f) {
                        Glyph(Mark.Chart,Ocean.accent,21.dp)
                        Spacer(Modifier.width(7.dp))
                    }
                    CardTitle(if (available >= label + 6f) "实时曲线" else "曲线")
                }
            }
            Segments("功率", "温度", temperature, Modifier.background(Ocean.accent.copy(.085f), CircleShape)) { temperature = it }
            Spacer(Modifier.width(6.dp))
            Box(Modifier.size(44.dp).clip(CircleShape).touchAction(!app.busy && samples.isNotEmpty(), export),
                contentAlignment = Alignment.Center) {
                Icon(MiuixIcons.Symbol.Download.toImageVector(), contentDescription = "导出 CSV",
                    tint = Ocean.accent, modifier = Modifier.size(22.dp))
            }
        }
        Spacer(Modifier.height(9.dp))
        if (valid.isEmpty()) {
            Caption("系统暂未提供${if (temperature) "温度" else "计算功率所需的电流或电压"}读数。")
        } else {
            val high = valid.max()
            val low = valid.min()
            val range = maxOf(high-low, if (temperature) 1.0 else .5)
            val base = if (temperature) low else maxOf(0.0, low - range*.1)
            Caption("均值  ${valid.average().formatted(digits)} $unit     峰值  ${high.formatted(digits)} $unit")
            Canvas(Modifier.fillMaxWidth().padding(vertical = 9.dp, horizontal = 4.dp).height(66.dp)) {
                val w = size.width
                val h = size.height
                for (i in 0..3) drawLine(tint.copy(.16f), Offset(0f, h*i/3), Offset(w,h*i/3),
                    strokeWidth = .8.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(7f,7f)))
                val path = Path()
                val fill = Path()
                var first: Offset? = null
                var last: Offset? = null
                fun finish() {
                    if (last == null) return
                    if (first == last) drawCircle(tint, 2.dp.toPx(), last!!)
                    fill.lineTo(last!!.x, h)
                    fill.close()
                    drawPath(fill, Brush.verticalGradient(listOf(tint.copy(.38f), tint.copy(.015f))))
                    drawPath(path, Brush.horizontalGradient(listOf(tint.copy(.7f), tint)),
                        style = Stroke(2.6.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
                    first = null
                    last = null
                    fill.reset()
                    path.reset()
                }
                values.forEachIndexed { i, v ->
                    if (v == null) { finish(); return@forEachIndexed }
                    val p = Offset(if (values.size == 1) w else w*i/(values.size-1),
                        h*(.86f - ((v-base)/range).toFloat()*.68f))
                    if (last == null || samples[i].time - samples[i-1].time > 5500L) {
                        finish()
                        first = p
                        path.moveTo(p.x,p.y)
                        fill.moveTo(p.x,h)
                    }
                    path.lineTo(p.x,p.y)
                    fill.lineTo(p.x,p.y)
                    last = p
                }
                val end = last
                finish()
                if (end != null) {
                    drawCircle(tint.copy(.20f), 8.dp.toPx(), end)
                    drawCircle(Color.White, 4.dp.toPx(), end)
                    drawCircle(tint, 3.5.dp.toPx(), end)
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Caption(samples.first().stamp())
                Caption("每 2 秒")
                Caption(samples.last().stamp())
            }
        }
    }
}
