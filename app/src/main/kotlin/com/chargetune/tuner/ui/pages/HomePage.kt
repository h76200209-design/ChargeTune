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
import top.yukonga.miuix.kmp.icon.symbol.BatteryNew100Charging
import top.yukonga.miuix.kmp.icon.symbol.CoolingFan
import top.yukonga.miuix.kmp.icon.symbol.Download
import top.yukonga.miuix.kmp.symbol.toImageVector

@Composable
internal fun HomePage(app: AppState, bottom: Dp, backdrop: Backdrop?, onTab: (Int) -> Unit) {
    var manage by rememberSaveable { mutableStateOf(false) }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) {
        it?.let(app::exportSession)
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) {
        it?.let(app::readBaa)
    }
    LazyColumn(
        modifier = Modifier.fillMaxSize().statusBarsPadding().displayCutoutPadding(),
        contentPadding = PaddingValues(top = 14.dp, bottom = maxOf(bottom, 84.dp) + 18.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item("brand") {
            Row(Modifier.fillMaxWidth().padding(horizontal = 19.dp).heightIn(min = 44.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Bolt()
                Spacer(Modifier.width(9.dp))
                Text("ChargeTune", color = Ocean.ink, fontWeight = FontWeight.Bold, fontSize = 24.sp,
                    letterSpacing = (-.8).sp, modifier = Modifier.weight(1f))
                Row(Modifier.liquidSurface(22.dp).clickable(enabled = !app.busy) {
                    if (app.rooted) app.init() else app.requestRoot()
                }.padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(7.dp).background(if (app.rooted) Color(0xFF0CC297) else Ocean.accent, CircleShape))
                    Spacer(Modifier.width(6.dp))
                    Text(if (app.rooted) "已授权" else "本机模式", color = Ocean.ink, fontSize = 13.sp)
                }
            }
        }
        item("switch") {
            Segments("实时监测", "循环与容量", manage,
                Modifier.padding(horizontal = 16.dp).fillMaxWidth().liquidSurface(24.dp), large = true) { manage = it }
        }
        if (manage) {
            batteryCards(app, backdrop) { picker.launch(arrayOf("*/*")) }
        } else {
            item("power") { PowerCard(app.samples.lastOrNull(), app.scene.warning, app.details.protocol) }
            item("links") {
                Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    val power = app.live?.takeIf { it.canSet || it.hasQueue }
                    Shortcut(false, if (power != null) "实时调功率" else "充电调校", when {
                        power?.queueState == "pending" -> "已预约 ${power.queuedText.orEmpty()}"
                        power?.deferPower == true -> "下次充电应用"
                        power != null -> "设置上限与恢复"
                        app.profile != null -> "查看当前镜像"
                        else -> "导入 DTBO"
                    }, Modifier.weight(1f)) { onTab(1) }
                    Shortcut(true, "温控场景", app.scene.title, Modifier.weight(1f)) { onTab(2) }
                }
            }
            item("trend") {
                TrendCard(app) { export.launch("ChargeTune_${System.currentTimeMillis()}.csv") }
            }
        }
    }
}

@Composable
private fun Bolt() {
    Canvas(Modifier.size(36.dp).clip(RoundedCornerShape(12.dp))
        .background(Brush.linearGradient(listOf(Ocean.mint, Ocean.blue, Ocean.violet)))) {
        val u = size.width / 36
        drawPath(Path().apply {
            moveTo(21*u, 4.5f*u)
            lineTo(8.6f*u, 20*u)
            lineTo(16.9f*u, 20*u)
            lineTo(14.5f*u, 31.5f*u)
            lineTo(27.5f*u, 15*u)
            lineTo(19.2f*u, 15*u)
            close()
        }, Color.White)
    }
}

@Composable
internal fun Segments(left: String, right: String, second: Boolean, modifier: Modifier = Modifier,
                      large: Boolean = false, select: (Boolean) -> Unit) {
    val dark = LocalOceanDark.current
    Row(modifier.padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
        listOf(left, right).forEachIndexed { index, label ->
            val active = (index == 1) == second
            val fill = if (!active) Color.Transparent else if (dark) Color(0xFF255393) else Color.White
            Box((if (large) Modifier.weight(1f) else Modifier).clip(CircleShape).background(fill)
                .clickable { select(index == 1) }.padding(horizontal = 12.dp, vertical = if (large) 9.dp else 6.dp),
                contentAlignment = Alignment.Center) {
                Text(label, color = if (active) Ocean.accent else Ocean.muted, fontSize = if (large) 15.sp else 13.sp,
                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal)
            }
        }
    }
}

private fun Number?.formatted(digits: Int = 1) = this?.let { String.format(Locale.ROOT, "%.${digits}f", toDouble()) } ?: "—"

@Composable
private fun PowerCard(point: BatteryPoint?, warning: Boolean, protocol: String?) {
    SectionCard(insideMargin = PaddingValues(horizontal = 18.dp, vertical = 17.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            LiquidOrb(point?.level, point?.status == "充电中", Modifier.weight(1f))
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                Caption("电池侧功率")
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val power = point?.watts
                    Text(power.formatted(if (power != null && power >= 100) 1 else 2),
                        fontWeight = FontWeight.Bold, fontSize = 34.sp, letterSpacing = (-1.4f).sp, color = Ocean.ink)
                    Text(" W", fontSize = 17.sp, color = Ocean.muted, fontWeight = FontWeight.Medium)
                }
                Spacer(Modifier.height(5.dp))
                StatusBadgeChip(point?.status ?: "采样中", Ocean.accent)
                Spacer(Modifier.height(7.dp))
                Caption(if (point?.source == "电池供电") point.source else protocol ?: point?.source ?: "—")
            }
        }
        Spacer(Modifier.height(16.dp))
        Box(Modifier.fillMaxWidth().height(1.dp).background(Ocean.line))
        Spacer(Modifier.height(14.dp))
        Row(Modifier.fillMaxWidth()) {
            Metric("温度", point?.temperature.formatted(), "°C", Modifier.weight(1f), warning)
            Metric("电压", point?.voltageMv?.div(1000.0).formatted(2), "V", Modifier.weight(1f))
            Metric("电流", point?.currentUa?.div(1000000.0).formatted(2), "A", Modifier.weight(1f))
        }
    }
}

@Composable
internal fun Metric(label: String, value: String, unit: String, modifier: Modifier, warn: Boolean = false) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Caption(label)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(value, fontSize = 19.sp, fontWeight = FontWeight.SemiBold,
                color = if (warn) Color(0xFFEB526A) else Ocean.ink)
            Text(" $unit", fontSize = 12.sp, color = Ocean.muted)
        }
    }
}

@Composable
private fun LiquidOrb(level: Int?, charging: Boolean, modifier: Modifier) {
    val phase = if (charging && level != null && level in 1..99) {
        rememberInfiniteTransition(label = "charging").animateFloat(
            0f, (PI*2).toFloat(), infiniteRepeatable(tween(6000, easing = LinearEasing)), label = "tide")
    } else null
    Box(modifier, contentAlignment = Alignment.Center) {
        Canvas(Modifier.widthIn(max = 154.dp).fillMaxWidth().aspectRatio(1f).graphicsLayer()) {
            val d = size.minDimension
            val r = d * .465f
            val c = center
            val t = phase?.value ?: .7f
            val frost = Color(0xFFAEF7FF)
            val electric = Color(0xFF41ECFF)
            drawCircle(Brush.radialGradient(listOf(Ocean.blue.copy(.45f), Ocean.blue.copy(0f)), c, d*.5f))
            drawCircle(Brush.linearGradient(listOf(Color.White, Ocean.mint.copy(.4f), Ocean.blue, Color.White)), r*1.06f)
            drawCircle(Brush.radialGradient(listOf(Color(0xFF295AA3), Color(0xFF071D51)), c-Offset(r*.22f,r*.42f), r*1.4f), r)
            val clip = Path().apply { addOval(androidx.compose.ui.geometry.Rect(c, r)) }
            clipPath(clip) {
                if (level != null && level > 0) {
                    val line = c.y + r - 2*r*level/100f
                    for (layer in 0..1) {
                        val wave = Path()
                        val amplitude = minOf(r*.079f, r*minOf(level, 100-level)/100f)
                        for (i in 0..64) {
                            val y = line + amplitude*sin(i/64f*6.5f + if (layer == 1) t else 3f-t)
                            if (i == 0) wave.moveTo(0f,y) else wave.lineTo(i*d/64f,y)
                        }
                        wave.lineTo(d,d)
                        wave.lineTo(0f,d)
                        wave.close()
                        if (layer == 0) drawPath(wave, electric.copy(.55f)) else {
                            drawPath(wave, Brush.verticalGradient(listOf(Color(0xFF10D6F2),
                                Color(0xFF1973EF), Color(0xFF5547F6)), line-amplitude, d))
                            drawPath(wave, frost, style = Stroke(d*.009f))
                        }
                    }
                    for ((x, y, a) in listOf(Triple(.25f, .67f, .018f), Triple(.73f, .76f, .026f),
                        Triple(.79f, .70f, .011f), Triple(.39f, .845f, .012f))) {
                        if (y*d > line+d*.08f) drawCircle(Color.White.copy(.42f), a*d, Offset(x*d, y*d), style = Stroke(d*.006f))
                    }
                }
                drawCircle(Brush.radialGradient(listOf(Color(0x55132970), Color(0x32132970),
                    Color.Transparent, Color(0x8863EEFF)), c, r), r)
                drawOval(Brush.verticalGradient(listOf(Color.White.copy(.37f), Color.Transparent), 0f, r*.74f),
                    Offset(d*.19f, d*.054f), Size(d*.62f, d*.33f))
            }
            drawCircle(Color.White.copy(.68f), r, style = Stroke(d*.009f))
            drawArc(Color.White.copy(.9f), 210f, 48f, false, Offset(d*.064f, d*.064f), Size(d*.872f, d*.872f),
                style = Stroke(d*.021f, cap = StrokeCap.Round))
            drawArc(electric, 24f, 75f, false, Offset(d*.064f, d*.064f), Size(d*.872f, d*.872f),
                style = Stroke(d*.012f, cap = StrokeCap.Round))
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(level?.toString() ?: "—", color = Color.White, fontWeight = FontWeight.Bold,
                letterSpacing = (-1.5f).sp, fontSize = if (level == 100) 35.sp else 42.sp)
            Text("%", fontSize = 18.sp, color = Color.White, fontWeight = FontWeight.SemiBold)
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
            CardTitle("实时曲线", Modifier.weight(1f))
            Segments("功率", "温度", temperature, Modifier.background(Ocean.accent.copy(.085f), CircleShape)) { temperature = it }
            Spacer(Modifier.width(6.dp))
            Box(Modifier.size(40.dp).clip(CircleShape).clickable(enabled = !app.busy && samples.isNotEmpty(), onClick = export),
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
            Canvas(Modifier.fillMaxWidth().padding(vertical = 10.dp, horizontal = 4.dp).height(75.dp)) {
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
                    drawPath(path, Brush.horizontalGradient(listOf(Ocean.mint, tint)),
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
                    drawCircle(Color.White, 5.dp.toPx(), end)
                    drawCircle(tint, 3.5.dp.toPx(), end)
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Caption(samples.first().stamp())
                Caption("每 2 秒采样")
                Caption(samples.last().stamp())
            }
        }
    }
}

@Composable
private fun Shortcut(thermal: Boolean, title: String, detail: String, modifier: Modifier, action: () -> Unit) {
    Column(modifier.liquidSurface(23.dp).clickable(onClick = action).padding(15.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Icon(if (thermal) MiuixIcons.Symbol.CoolingFan.toImageVector() else MiuixIcons.Symbol.BatteryNew100Charging.toImageVector(),
                contentDescription = null, modifier = Modifier.size(25.dp), tint = if (thermal && !LocalOceanDark.current) Ocean.violet else Ocean.accent)
            Spacer(Modifier.weight(1f))
            Text("›", color = Ocean.muted, fontSize = 21.sp)
        }
        Spacer(Modifier.height(6.dp))
        Text(title, fontWeight = FontWeight.SemiBold, fontSize = 16.sp, color = Ocean.ink)
        Caption(detail)
    }
}
