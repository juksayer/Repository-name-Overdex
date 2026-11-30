package com.example.overdex.ui.screens.observatory

import androidx.compose.animation.core.animateOffsetAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.focused
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

internal enum class EventRailMarker(val ink: Color) {
    Replay(Color(0xFFD1A5F3)),
    Clip(Color(0xFFE7BD77)),
    Article(Color(0xFFA7CDB5)),
}

internal data class EventRailEntry<K>(
    val key: K,
    val label: String,
    val marker: EventRailMarker,
    val child: Boolean = false,
    val expanded: Boolean? = null,
    val enabled: Boolean = true,
    val description: String? = null,
    val activate: () -> Unit,
)

@Composable
internal fun <K> EventRail(
    entries: List<EventRailEntry<K>>,
    selection: K?,
    revealSelection: Boolean = true,
) {
    val scroll = rememberScrollState()
    Column(Modifier.fillMaxSize().verticalScroll(scroll)) {
        EventRailRows(entries, selection, revealSelection)
    }
}

@Composable
internal fun <K> EventRailRows(
    entries: List<EventRailEntry<K>>,
    selection: K?,
    revealSelection: Boolean = true,
) {
    val centers = remember(entries.map { it.key }) { mutableStateMapOf<K, Offset>() }
    val density = LocalDensity.current
    val railX = with(density) { 12.dp.toPx() }
    val branchIndent = with(density) { 16.dp.toPx() }
    Box(Modifier.fillMaxWidth().padding(horizontal = 3.dp)) {
        Column {
            entries.forEach { entry ->
                key(entry.key) {
                    val selected = entry.key == selection
                    val requester = remember { BringIntoViewRequester() }
                    LaunchedEffect(selected, revealSelection) {
                        if (selected && revealSelection) requester.bringIntoView()
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth()
                            .heightIn(min = 21.dp)
                            .onPlaced { row ->
                                centers[entry.key] = Offset(
                                    railX + if (entry.child) branchIndent else 0f,
                                    row.positionInParent().y + row.size.height / 2f,
                                )
                            }
                            .bringIntoViewRequester(requester)
                            .semantics {
                                this.selected = selected
                                focused = selected
                                entry.description?.let { contentDescription = it }
                                entry.expanded?.let { stateDescription = if (it) "Expanded" else "Collapsed" }
                            }
                            .background(if (selected) Color(0xFF244235) else Color.Transparent)
                            .clickable(enabled = entry.enabled, role = Role.Button, onClick = entry.activate)
                            .padding(end = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Spacer(Modifier.width(if (entry.child) 40.dp else 24.dp))
                        Text(
                            text = entry.label,
                            modifier = Modifier.weight(1f),
                            color = if (entry.enabled) Color(0xFFE6F3E9) else Color(0xFF93A598),
                            fontSize = 13.sp,
                            lineHeight = 16.sp,
                            textDecoration = TextDecoration.Underline.takeIf { selected },
                        )
                        entry.expanded?.let {
                            Text(if (it) "▾" else "▸", color = entry.marker.ink, fontSize = 13.sp)
                        }
                    }
                }
            }
        }

        val focusedEntry = entries.firstOrNull { it.key == selection }
        val fillCenter = selection?.let { centers[it] }?.let { target ->
            animateOffsetAsState(target, tween(150), label = "Event Rail selection")
        }
        Canvas(Modifier.matchParentSize()) {
            val markers = entries.mapNotNull { entry -> centers[entry.key]?.let { entry to it } }
            val railInk = Color(0xFF587564)
            if (markers.isNotEmpty()) {
                drawLine(railInk, Offset(railX, markers.first().second.y), Offset(railX, markers.last().second.y))
            }
            markers.forEach { (entry, center) ->
                if (entry.child) drawLine(railInk, Offset(railX, center.y), center)
                drawRailMarker(entry.marker, center, 4.dp.toPx(), Color(0xFF121910), outline = false)
                drawRailMarker(entry.marker, center, 4.dp.toPx(), entry.marker.ink, outline = true)
            }
            if (focusedEntry != null && fillCenter != null) {
                drawRailMarker(focusedEntry.marker, fillCenter.value, 2.8.dp.toPx(), focusedEntry.marker.ink, outline = false)
            }
        }
    }
}

private fun DrawScope.drawRailMarker(
    marker: EventRailMarker, center: Offset, radius: Float, ink: Color, outline: Boolean,
) {
    val style = if (outline) Stroke(1.dp.toPx()) else androidx.compose.ui.graphics.drawscope.Fill
    when (marker) {
        EventRailMarker.Article -> drawCircle(ink, radius, center, style = style)
        EventRailMarker.Replay, EventRailMarker.Clip -> {
            val angle = if (marker == EventRailMarker.Clip) 45f else 0f
            rotate(angle, center) {
                drawRect(ink, center - Offset(radius, radius), Size(radius * 2, radius * 2), style = style)
            }
        }
    }
}
