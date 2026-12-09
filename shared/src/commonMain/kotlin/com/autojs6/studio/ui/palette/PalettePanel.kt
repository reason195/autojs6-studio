package com.autojs6.studio.ui.palette

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.autojs6.studio.catalog.BlockDef
import com.autojs6.studio.catalog.Catalog
import com.autojs6.studio.catalog.Category
import com.autojs6.studio.catalog.Friendly
import com.autojs6.studio.ui.Palette as P
import com.autojs6.studio.ui.canvas.DropTarget
import com.autojs6.studio.ui.canvas.PaletteDragState
import com.autojs6.studio.ui.components.EmptyHint
import com.autojs6.studio.ui.fields.SearchField

/** 高频入门积木：一键点击即可加到画布。 */
private val POPULAR = listOf(
    "clickNode", "waitText", "setTextNode", "sleep", "toast", "launchPackage", "pressBack", "swipe"
)

private fun Modifier.paletteDraggable(
    type: String,
    drag: PaletteDragState?,
    longPress: Boolean,
    onDrop: (String, DropTarget) -> Unit
): Modifier = if (drag == null) this else composed {
    val origin = remember { arrayOf(Offset.Zero) }
    val finish = { drag.end()?.let { (t, target) -> onDrop(t, target) } }
    this
        .onGloballyPositioned { origin[0] = it.boundsInRoot().topLeft }
        .pointerInput(type, longPress) {
            if (longPress) {
                detectDragGesturesAfterLongPress(
                    onDragStart = { local -> drag.start(type, origin[0] + local) },
                    onDragEnd = { finish() },
                    onDragCancel = { drag.cancel() },
                    onDrag = { change, amount -> change.consume(); drag.move(amount) }
                )
            } else {
                detectDragGestures(
                    onDragStart = { local -> drag.start(type, origin[0] + local) },
                    onDragEnd = { finish() },
                    onDragCancel = { drag.cancel() },
                    onDrag = { change, amount -> change.consume(); drag.move(amount) }
                )
            }
        }
}

@Composable
fun PalettePanel(
    onAdd: (String) -> Unit,
    modifier: Modifier = Modifier,
    beginner: Boolean = false,
    onSwitchToAdvanced: () -> Unit = {},
    drag: PaletteDragState? = null,
    longPressDrag: Boolean = false,
    onDrop: (String, DropTarget) -> Unit = { _, _ -> },
    searchFocusTick: Int = 0
) {
    var query by remember { mutableStateOf("") }
    val searchFocus = remember { FocusRequester() }
    LaunchedEffect(searchFocusTick) {
        if (searchFocusTick > 0) runCatching { searchFocus.requestFocus() }
    }
    // 默认展开首个分类，避免初见时只看到折叠标题
    val collapsed = remember { mutableStateOf(Catalog.CATS.drop(1).map { it.id }.toSet()) }

    val grouped = remember(query, beginner) {
        val q = query.trim().lowercase()
        Catalog.CATS.map { cat ->
            val defs = Catalog.byCat(cat.id).filter { d ->
                val textMatch = q.isEmpty() || (d.name + " " + d.type).lowercase().contains(q)
                val beginnerOk = !beginner || (d.type in Friendly.starterBlocks && Friendly.isBeginnerCategory(d.cat))
                textMatch && beginnerOk
            }
            cat to defs
        }.filter { it.second.isNotEmpty() }
    }

    val popular = remember(beginner) {
        POPULAR.mapNotNull { Catalog.byType(it) }.filter { d ->
            !beginner || (d.type in Friendly.starterBlocks && Friendly.isBeginnerCategory(d.cat))
        }
    }

    Column(modifier) {
        Box(Modifier.padding(start = 12.dp, end = 12.dp, top = 12.dp, bottom = 8.dp)) {
            SearchField(
                value = query,
                onValueChange = { query = it },
                placeholder = if (longPressDrag) "搜索积木…" else "搜索积木（Ctrl+K）",
                modifier = Modifier.fillMaxWidth(),
                focusRequester = searchFocus
            )
        }
        if (query.isEmpty() && popular.isNotEmpty()) {
            PopularRow(popular, onAdd, drag, longPressDrag, onDrop)
        }
        if (grouped.isEmpty()) {
            Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                EmptyHint(
                    if (beginner) "简单模式只显示入门积木，点下方切换完整模式可查看全部。"
                    else "没有匹配的积木，换个关键词试试（如「点击」「等待」）。",
                    Modifier
                )
                if (query.isNotEmpty()) {
                    Text(
                        "清空搜索",
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Medium,
                        color = P.accent,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(P.accent.copy(alpha = 0.10f))
                            .clickable { query = "" }
                            .padding(horizontal = 10.dp, vertical = 5.dp)
                    )
                }
            }
        }
        LazyColumn(
            Modifier.weight(1f),
            contentPadding = PaddingValues(vertical = 4.dp)
        ) {
            grouped.forEach { (cat, defs) ->
                val isCollapsed = query.isEmpty() && cat.id in collapsed.value
                item(key = "h-${cat.id}") {
                    CategoryHeader(
                        category = cat,
                        beginner = beginner,
                        collapsed = isCollapsed,
                        count = defs.size,
                        onToggle = {
                            collapsed.value = if (isCollapsed) collapsed.value - cat.id else collapsed.value + cat.id
                        }
                    )
                }
                if (!isCollapsed) {
                    items(count = defs.size, key = { i -> "i-${cat.id}-${defs[i].type}" }) { idx ->
                        PaletteItem(defs[idx], cat.color, beginner, drag, longPressDrag, onDrop) { onAdd(defs[idx].type) }
                    }
                }
            }
            if (beginner) {
                item(key = "more") {
                    Text(
                        "查看全部 ${Catalog.all().size} 个积木（完整模式）",
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Medium,
                        color = P.accent,
                        modifier = Modifier
                            .padding(horizontal = 14.dp, vertical = 14.dp)
                            .clickable(onClick = onSwitchToAdvanced)
                    )
                }
            }
        }
    }
}

private fun chipLabel(def: BlockDef): String =
    Catalog.cleanName(def)
        .substringBefore("（")
        .substringBefore(" (")
        .trim()

@Composable
private fun PopularRow(
    defs: List<BlockDef>,
    onAdd: (String) -> Unit,
    drag: PaletteDragState?,
    longPress: Boolean,
    onDrop: (String, DropTarget) -> Unit
) {
    Column(Modifier.padding(bottom = 8.dp)) {
        Text(
            "常用积木",
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
            color = P.textDim,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp)
        )
        LazyRow(
            contentPadding = PaddingValues(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            items(defs.size) { idx ->
                val def = defs[idx]
                val c = Color(Catalog.colorOf(def.cat))
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = P.card,
                    border = BorderStroke(1.dp, P.borderSoft),
                    shadowElevation = 0.5.dp
                ) {
                    Row(
                        Modifier
                            .paletteDraggable(def.type, drag, longPress, onDrop)
                            .clickable { onAdd(def.type) }
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Box(Modifier.size(6.dp).clip(CircleShape).background(c))
                        Text(chipLabel(def), fontSize = 11.5.sp, fontWeight = FontWeight.Medium, color = P.text, maxLines = 1)
                    }
                }
            }
        }
    }
}

@Composable
private fun CategoryHeader(category: Category, beginner: Boolean, collapsed: Boolean, count: Int, onToggle: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 6.dp, vertical = 1.dp)
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onToggle)
            .padding(horizontal = 10.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(Modifier.size(8.dp).clip(CircleShape).background(Color(category.color)))
        Spacer(Modifier.width(9.dp))
        Text(
            if (beginner) Friendly.categoryName(category.id) else category.name,
            fontSize = 12.5.sp,
            fontWeight = FontWeight.SemiBold,
            color = P.text,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        Text(
            "$count",
            fontSize = 10.5.sp,
            color = P.textDim,
            modifier = Modifier
                .clip(RoundedCornerShape(999.dp))
                .background(P.panelAlt)
                .padding(horizontal = 6.dp, vertical = 1.dp)
        )
        Spacer(Modifier.width(6.dp))
        Icon(
            imageVector = if (collapsed) Icons.AutoMirrored.Filled.KeyboardArrowRight else Icons.Filled.KeyboardArrowDown,
            contentDescription = null,
            tint = P.textDim,
            modifier = Modifier.size(16.dp)
        )
    }
}

@Composable
private fun PaletteItem(
    def: BlockDef,
    color: Long,
    beginner: Boolean,
    drag: PaletteDragState?,
    longPress: Boolean,
    onDrop: (String, DropTarget) -> Unit,
    onClick: () -> Unit
) {
    val c = Color(color)
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 1.dp)
            .clip(RoundedCornerShape(8.dp))
            .paletteDraggable(def.type, drag, longPress, onDrop)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier
                .size(width = 3.dp, height = 16.dp)
                .clip(RoundedCornerShape(999.dp))
                .background(c.copy(alpha = 0.85f))
        )
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(
                Catalog.cleanName(def),
                fontSize = 12.5.sp,
                color = P.text,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (def.slots.isNotEmpty()) {
                Text("容器积木", fontSize = 10.5.sp, color = c.copy(alpha = 0.9f))
            } else if (beginner) {
                val hint = Friendly.describe(def.type)
                if (hint.isNotEmpty()) {
                    Text(hint, fontSize = 10.5.sp, color = P.textDim, maxLines = 2, lineHeight = 14.sp)
                }
            }
        }
    }
}
