package com.chargetune.tuner.ui.pages

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import androidx.compose.ui.zIndex
import com.chargetune.tuner.core.Dashboard
import com.chargetune.tuner.ui.components.*
import top.yukonga.miuix.kmp.basic.Text
import kotlin.math.roundToInt

// Reordering uses a separate edit surface. A drag cannot land on a live control.
@Composable
internal fun ArrangeDashboard(saved: List<String>, cancel: () -> Unit, save: (List<String>) -> Unit) {
    var draft by remember(saved) { mutableStateOf(saved) }
    var active by remember { mutableStateOf<String?>(null) }
    var offset by remember { mutableFloatStateOf(0f) }
    var original by remember { mutableStateOf(saved) }
    val rowHeight = 70.dp
    val pitch = with(LocalDensity.current) { rowHeight.toPx() }
    val motion = LocalMotion.current
    BackHandler(onBack = cancel)
    SectionCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            CardTitle("首页排序", Modifier.weight(1f))
            PillAction("重置", active == null && draft != Dashboard.initial) { draft = Dashboard.initial }
        }
        Caption("按住右侧手柄拖动")
        Spacer(Modifier.height(8.dp))
        Box(Modifier.fillMaxWidth().height(rowHeight*saved.size)) {
            for (id in Dashboard.initial) key(id) {
                val index = draft.indexOf(id)
                val dragging = active == id
                val destination = if (dragging) offset else index*pitch
                val top = animateFloatAsState(destination,
                    if (dragging || !motion) snap() else spring(dampingRatio = .86f, stiffness = 460f),label="placement")
                val lift = animateFloatAsState(if (dragging && motion) 1.025f else 1f,
                    spring(dampingRatio = .86f, stiffness = 560f),label="lift")
                val shape = RoundedCornerShape(19.dp)
                val card = if (LocalOceanDark.current) androidx.compose.ui.graphics.Color(0xFF1C3742)
                    else androidx.compose.ui.graphics.Color(0xFFFBFFFF)
                Row(Modifier.fillMaxWidth().height(61.dp).zIndex(if (dragging) 2f else 0f)
                    .graphicsLayer {
                        translationY = if (dragging) offset else top.value
                        scaleX = lift.value;scaleY = lift.value
                        this.shape = shape
                        shadowElevation = if (dragging) 9.dp.toPx() else 1.dp.toPx()
                    }.background(card,shape).semantics(mergeDescendants = true) {
                        customActions = buildList {
                            if (index>0) add(CustomAccessibilityAction("上移") { draft=Dashboard.move(draft,id,index-1);true })
                            if (index<draft.lastIndex) add(CustomAccessibilityAction("下移") { draft=Dashboard.move(draft,id,index+1);true })
                        }
                    }.padding(start=16.dp),verticalAlignment=Alignment.CenterVertically) {
                    val (icon,title) = when(id) {
                        "power" -> Mark.Cell to "电池概览"
                        "live" -> Mark.Adjust to "实时调功率"
                        else -> Mark.Chart to "实时曲线"
                    }
                    Glyph(icon,Ocean.accent,22.dp)
                    Text(title,Modifier.weight(1f).padding(start=12.dp),color=Ocean.ink,fontSize=16.sp,fontWeight=FontWeight.Medium)
                    Box(Modifier.width(62.dp).fillMaxHeight().pointerInput(id,pitch) {
                        detectDragGestures(
                            onDragStart = {
                                original = draft
                                offset = draft.indexOf(id)*pitch
                                active = id
                            },
                            onDragEnd = { active = null },
                            onDragCancel = { draft = original;active = null }
                        ) { change, delta ->
                            change.consume()
                            offset = (offset + delta.y).coerceIn(0f,draft.lastIndex*pitch)
                            val next = (offset/pitch).roundToInt()
                            if (next != draft.indexOf(id)) draft = Dashboard.move(draft,id,next)
                        }
                    },contentAlignment=Alignment.Center) { Glyph(Mark.Grip,Ocean.muted,24.dp) }
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement=Arrangement.spacedBy(10.dp)) {
            PillAction("取消",active==null,Modifier.weight(1f),onClick=cancel)
            PillAction("完成",active==null,Modifier.weight(1f),primary=true) { save(draft) }
        }
    }
}
