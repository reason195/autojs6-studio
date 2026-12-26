package com.autojs6.studio.ui.palette

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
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
import com.autojs6.studio.catalog.BlockSearch
import com.autojs6.studio.catalog.Friendly
import com.autojs6.studio.ui.components.SectionTabs
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.autojs6.studio.ui.Palette as P
import com.autojs6.studio.ui.canvas.DropTarget
import com.autojs6.studio.ui.canvas.PaletteDragState
import com.autojs6.studio.ui.components.EmptyHint
import com.autojs6.studio.ui.fields.SearchField

/** 高频入门积木（AutoJs6 6.8.1 原生优先）：一键点击即可加到画布。 */
private val POPULAR = listOf(
    "smartClick", "clickIfExists", "dismissPopups", "typeInto", "launchAndWait", "scrollUntil", "waitForStable", "backToApp"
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
internal fun PalettePanel(
    preferences: PalettePreferences,
    onToggleFavorite: (String) -> Unit,
    onAdd: (String) -> Unit,
    modifier: Modifier = Modifier,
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

    var tab by remember { mutableStateOf("popular") }
    val shortcuts = when (tab) {
        "favorites" -> preferences.favorites
        "recent" -> preferences.recent
        else -> null
    }
    val browsing = query.isBlank()
    val list = androidx.compose.foundation.lazy.rememberLazyListState()
    LaunchedEffect(tab, query) { list.scrollToItem(0) }
    val grouped = remember(query) {
        val q = query.trim().lowercase()
        Catalog.CATS.map { cat ->
            val defs = Catalog.byCat(cat.id).filter { d ->
                q.isEmpty() || BlockSearch.matches(d, q)
            }
            cat to defs
        }.filter { it.second.isNotEmpty() }
    }

    val popular = remember { POPULAR.mapNotNull { Catalog.byType(it) } }

    Column(modifier) {
        Box(Modifier.padding(start = 12.dp, end = 12.dp, top = 12.dp, bottom = 8.dp)) {
            SearchField(
                value = query,
                onValueChange = { query = it },
                placeholder = if (longPressDrag) "搜积木，如「等一下」" else "搜索积木（Ctrl+K）",
                modifier = Modifier.fillMaxWidth(),
                focusRequester = searchFocus
            )
        }
        if (browsing) {
            SectionTabs(
                tabs = listOf("popular" to "常用", "favorites" to "收藏", "recent" to "最近"),
                selected = tab, onSelect = { tab = it },
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
            )
            if (shortcuts == null) PopularRow(popular, onAdd, drag, longPressDrag, onDrop)
        }
        if (grouped.isEmpty()) {
            Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                EmptyHint("没有匹配的积木，换个关键词试试（如「点击」「等待」）。", Modifier)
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
            Modifier.weight(1f), state = list,
            contentPadding = PaddingValues(vertical = 4.dp)
        ) {
            if (browsing && shortcuts != null) {
                if (shortcuts.isEmpty()) item {
                    EmptyHint(
                        if (tab == "recent") "添加过的积木会显示在这里，最多保留 12 种。"
                        else "点积木右侧的星标，就能在这里快速找到它。",
                        Modifier.padding(12.dp)
                    )
                }
                items(count = shortcuts.size, key = { "shortcut-${shortcuts[it]}" }) { idx ->
                    val def = Catalog.byType(shortcuts[idx]) ?: return@items
                    PaletteItem(def, Catalog.colorOf(def.cat), drag, longPressDrag, onDrop,
                        def.type in preferences.favorites, onToggleFavorite) { onAdd(def.type) }
                }
            } else grouped.forEach { (cat, defs) ->
                val isCollapsed = browsing && cat.id in collapsed.value
                item(key = "h-${cat.id}") {
                    CategoryHeader(
                        category = cat,
                        collapsed = isCollapsed,
                        count = defs.size,
                        onToggle = {
                            collapsed.value = if (isCollapsed) collapsed.value - cat.id else collapsed.value + cat.id
                        }
                    )
                }
                if (!isCollapsed) {
                    items(count = defs.size, key = { i -> "i-${cat.id}-${defs[i].type}" }) { idx ->
                        val def = defs[idx]
                        PaletteItem(def, cat.color, drag, longPressDrag, onDrop,
                            def.type in preferences.favorites, onToggleFavorite) { onAdd(def.type) }
                    }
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PopularRow(
    defs: List<BlockDef>,
    onAdd: (String) -> Unit,
    drag: PaletteDragState?,
    longPress: Boolean,
    onDrop: (String, DropTarget) -> Unit
) {
    // 自动换行，不做横向滚动：面板不宽时一行放不下这 8 个标签，滚动条又看不出来，
    // 截在边缘的那半个会让人以为「显示不全」。换行后多占两三行高度，但全都看得见。
    FlowRow(
        Modifier.padding(start = 12.dp, end = 12.dp, top = 2.dp, bottom = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        defs.forEach { def ->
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

@Composable
private fun CategoryHeader(category: Category, collapsed: Boolean, count: Int, onToggle: () -> Unit) {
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
            Friendly.categoryTitle(category.id, category.name),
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
    drag: PaletteDragState?,
    longPress: Boolean,
    onDrop: (String, DropTarget) -> Unit,
    favorite: Boolean,
    onToggleFavorite: (String) -> Unit,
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
            .padding(start = 10.dp),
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
            // 第二行：这块积木的人话说明（文案在 Friendly.describe）；有插槽的积木在前面标「容器」。
            val summary = remember(def.type) { Friendly.describe(def.type) }
            if (summary.isNotBlank() || def.slots.isNotEmpty()) {
                Text(
                    listOfNotNull(if (def.slots.isNotEmpty()) "容器" else null, summary.takeIf { it.isNotBlank() }).joinToString(" · "),
                    fontSize = 10.5.sp,
                    lineHeight = 13.sp,
                    color = P.textDim,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        Box(
            Modifier.size(44.dp).semantics {
                contentDescription = (if (favorite) "取消收藏" else "收藏") + Catalog.cleanName(def)
            }.clickable { onToggleFavorite(def.type) },
            contentAlignment = Alignment.Center
        ) {
            Text(if (favorite) "★" else "☆", color = if (favorite) P.accent else P.textDim, fontSize = 18.sp)
        }
    }
}
