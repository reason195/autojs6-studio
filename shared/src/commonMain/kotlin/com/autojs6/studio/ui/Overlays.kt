package com.autojs6.studio.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.autojs6.studio.audit.AuditStatus
import com.autojs6.studio.picker.Candidate
import com.autojs6.studio.picker.PickKind
import com.autojs6.studio.picker.PickResult
import com.autojs6.studio.picker.PickerLogic
import com.autojs6.studio.picker.PickerView
import com.autojs6.studio.picker.UiNode
import com.autojs6.studio.recorder.RecorderStatus
import com.autojs6.studio.ui.image.decodeBase64ToImage
import com.autojs6.studio.ui.components.Badge
import com.autojs6.studio.ui.components.BadgeKind
import com.autojs6.studio.ui.components.Chip
import com.autojs6.studio.ui.components.EmptyHint
import com.autojs6.studio.ui.components.KV
import com.autojs6.studio.ui.fields.InlineField
import com.autojs6.studio.ui.fields.SearchField
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.foundation.layout.heightIn
import com.autojs6.studio.platform.BackHandler
import com.autojs6.studio.ui.components.Divider
import com.autojs6.studio.ui.components.rememberDecodedImage
import com.autojs6.studio.ui.panes.SmallButton
import com.autojs6.studio.ui.panes.TinyToggle

/** Shared modal frame: full-screen scrim + a wide elevated card with a clean header slot. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun OverlayFrame(
    title: String,
    subtitle: String,
    onClose: () -> Unit,
    headerActions: @Composable (() -> Unit)? = null,
    body: @Composable (Modifier) -> Unit
) {
    BackHandler(enabled = true) { onClose() }
    val cardInteraction = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    Box(
        Modifier.fillMaxSize().background(Palette.scrim).clickable(onClick = onClose),
        contentAlignment = Alignment.Center
    ) {
        Surface(
            modifier = Modifier
                .widthIn(max = 1100.dp)
                .fillMaxWidth(0.94f)
                .fillMaxHeight(0.90f)
                // 手机上系统手势条会盖住浮层最后一行字，底部多留一点。
                .padding(bottom = 16.dp)
                .clickable(interactionSource = cardInteraction, indication = null, onClick = { }),
            shape = RoundedCornerShape(14.dp),
            color = Palette.card,
            border = BorderStroke(1.dp, Palette.borderSoft),
            shadowElevation = 10.dp
        ) {
            BoxWithConstraints(Modifier.fillMaxSize()) {
                val compactHeader = maxWidth < 640.dp
                Column(Modifier.fillMaxSize()) {
                    Row(
                        Modifier.fillMaxWidth().padding(
                            start = 16.dp,
                            end = 14.dp,
                            top = 12.dp,
                            bottom = if (compactHeader && headerActions != null) 8.dp else 12.dp
                        ),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                title,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = Palette.text,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            if (subtitle.isNotBlank()) {
                                Text(
                                    subtitle,
                                    fontSize = 11.5.sp,
                                    color = Palette.textDim,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        if (!compactHeader && headerActions != null) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                headerActions()
                            }
                        }
                        com.autojs6.studio.ui.components.ModalCloseButton(onClose = onClose)
                    }
                    if (compactHeader && headerActions != null) {
                        FlowRow(
                            Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 10.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            headerActions()
                        }
                    }
                    Divider()
                    body(Modifier.weight(1f))
                }
            }
        }
    }
}

// ============================ picker ============================

@Composable
fun PickerOverlay(state: StudioState) {
    val s = state.pickerState
    val target = s.target
    val targetLabel = remember(target, state.repo.current) {
        if (target != null && target.blockId.isEmpty()) {
            "画面直接生成"
        } else {
            val block = target?.blockId?.let { state.repo.blockById(it) }
            val name = block?.let { b ->
                com.autojs6.studio.catalog.Catalog.byType(b.type)?.let { com.autojs6.studio.catalog.Catalog.cleanName(it) }
            } ?: target?.blockId ?: ""
            when (target?.kind) {
                PickKind.COORD -> "拾取坐标：$name"
                PickKind.SWIPE -> "拾取滑动起止点：$name"
                PickKind.SELECTOR -> "拾取控件：$name"
                null -> ""
            }
        }
    }

    OverlayFrame(
        title = "控件拾取",
        subtitle = targetLabel + if (s.meta.isNotEmpty()) " · ${s.meta}" else "",
        onClose = { state.closeOverlay() },
        headerActions = {
            SmallButton("刷新") { state.pickerRefresh() }
        }
    ) { bodyMod ->
        Column(bodyMod) {
            BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)) {
                val compactBar = maxWidth < 560.dp
                if (compactBar) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(
                            Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            ViewTab("列表", s.view == PickerView.LIST) { state.pickerSetView(PickerView.LIST) }
                            ViewTab("截图", s.view == PickerView.SHOT) { state.pickerSetView(PickerView.SHOT) }
                            Spacer(Modifier.weight(1f))
                            TinyToggle("只看可点击", s.onlyClickable) { state.pickerSetOnlyClickable(it) }
                            TinyToggle("含悬浮窗", s.allWindows) { state.pickerSetAllWindows(it) }
                        }
                        SearchField(s.query, { state.pickerSetQuery(it) }, "过滤：文字 / 描述 / ID")
                    }
                } else {
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        ViewTab("列表", s.view == PickerView.LIST) { state.pickerSetView(PickerView.LIST) }
                        ViewTab("截图", s.view == PickerView.SHOT) { state.pickerSetView(PickerView.SHOT) }
                        Box(Modifier.weight(1f)) {
                            SearchField(s.query, { state.pickerSetQuery(it) }, "过滤：文字 / 描述 / ID / 类名")
                        }
                        TinyToggle("只看可点击", s.onlyClickable) { state.pickerSetOnlyClickable(it) }
                    }
                }
            }

            s.region?.let { r ->
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("区域 ${r.joinToString(", ")} · ${s.nodes.size} 个节点", fontSize = 10.5.sp, color = Palette.textDim)
                    Spacer(Modifier.weight(1f))
                    SmallButton("清除区域") { state.pickerClearRegion() }
                }
            }

            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                val wide = maxWidth >= 680.dp
                if (wide) {
                    Row(Modifier.fillMaxSize()) {
                        Column(
                            Modifier.weight(1f).fillMaxHeight()
                                .border(1.dp, Palette.borderSoft)
                                .background(Palette.codeBg)
                        ) {
                            if (s.view == PickerView.LIST) PickerTree(state, Modifier.fillMaxSize())
                            else PickerShot(state, Modifier.fillMaxSize())
                        }
                        Column(
                            Modifier.widthIn(min = 320.dp, max = 400.dp).fillMaxHeight()
                                .border(1.dp, Palette.borderSoft)
                                .padding(10.dp)
                                .verticalScroll(rememberScrollState())
                        ) {
                            PickerDetail(state)
                        }
                    }
                } else {
                    // 窄屏/手机端上下分栏，避免固定 320dp 详情栏把左侧树与截图压至 0 宽
                    Column(Modifier.fillMaxSize()) {
                        Column(
                            Modifier.weight(1f).fillMaxWidth()
                                .border(1.dp, Palette.borderSoft)
                                .background(Palette.codeBg)
                        ) {
                            if (s.view == PickerView.LIST) PickerTree(state, Modifier.fillMaxSize())
                            else PickerShot(state, Modifier.fillMaxSize())
                        }
                        Column(
                            Modifier.fillMaxWidth().heightIn(max = 260.dp)
                                .border(1.dp, Palette.borderSoft)
                                .padding(10.dp)
                                .verticalScroll(rememberScrollState())
                        ) {
                            PickerDetail(state)
                        }
                    }
                }
            }

            if (s.hint.isNotEmpty()) {
                Text(
                    s.hint, fontSize = 10.5.sp, color = Palette.textDim,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)
                )
            }
        }
    }
}

@Composable
private fun ViewTab(label: String, active: Boolean, onClick: () -> Unit) {
    Text(
        label, fontSize = 10.5.sp,
        color = if (active) Palette.onAccent else Palette.textDim,
        modifier = Modifier.clip(RoundedCornerShape(4.dp))
            .background(if (active) Palette.accent else Palette.panelAlt)
            .clickable(onClick = onClick)
            .padding(horizontal = 9.dp, vertical = 4.dp)
    )
}

@Composable
internal fun PickerTree(state: StudioState, modifier: Modifier) {
    val s = state.pickerState
    if (s.error != null) {
        Column(modifier.padding(12.dp)) {
            Text("连接真机失败：${s.error}", fontSize = 11.sp, color = Palette.err)
            Spacer(Modifier.height(6.dp))
            Text("检查「真机」页的 MCP 地址与配对令牌，确认手机端已开启 AutoJs6「抽屉 / 插件中心 → MCP 服务器 → 允许局域网连接」。", fontSize = 10.5.sp, color = Palette.textDim)
            Spacer(Modifier.height(8.dp))
            SmallButton("去真机页") {
                state.closeOverlay()
                state.mobileSheet = MobileSheet.DEVICE
                state.showPane(Pane.DEVICE)
            }
        }
        return
    }
    if (s.busy && s.nodes.isEmpty()) {
        EmptyHint("正在抓取界面…", modifier.padding(12.dp))
        return
    }
    // visibleNodes 是 PickerState 的计算属性：每次读都会对全部节点跑一遍
    // PickerLogic.matches（多处 ignoreCase 的 contains）。真机 ui_dump 动辄几百上千个节点，
    // 而这里每次重组都会读一次（搜索框每敲一个字符、点选节点、busy 变化都算）。
    // 同文件的 PickerShot 早就 remember 了同一份数据，这里漏了。
    val rows = remember(s.nodes, s.query, s.onlyClickable) { s.visibleNodes }
    LazyColumn(modifier) {
        if (rows.isEmpty()) item { EmptyHint("没有匹配的节点", Modifier.padding(12.dp)) }
        // 拾取树没有稳定 id，用「位置+类名+文本」拼一个：同一次 dump 内唯一，换了 dump 本来就要重绘。
        items(
            count = rows.size,
            key = { i -> "${rows[i].left}:${rows[i].top}:${rows[i].className}:${rows[i].text.hashCode()}" }
        ) { i ->
            val n = rows[i]
            val isSel = s.selected === n
            Row(
                Modifier.fillMaxWidth()
                    .padding(start = (6 + n.depth.coerceAtMost(10) * 10).dp, top = 2.dp, bottom = 2.dp, end = 6.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .background(if (isSel) Palette.accent.copy(alpha = 0.18f) else Color.Transparent)
                    .clickable { state.pickerSelect(n) }
                    .padding(horizontal = 4.dp, vertical = 3.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(PickerLogic.shortClass(n.className), fontSize = 10.5.sp, color = Palette.textDim, modifier = Modifier.widthIn(min = 60.dp))
                Spacer(Modifier.width(5.dp))
                Text(
                    n.text.ifEmpty { n.desc.ifEmpty { "—" } },
                    fontSize = 11.sp,
                    color = Palette.text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                if (n.id.isNotEmpty()) {
                    Spacer(Modifier.width(5.dp))
                    Text("#" + PickerLogic.shortId(n.id), fontSize = 10.5.sp, color = Palette.info)
                }
                if (n.clickable) { Spacer(Modifier.width(4.dp)); Chip("可点", Palette.ok) }
                if (n.editable) { Spacer(Modifier.width(4.dp)); Chip("输入", Palette.warn) }
            }
        }
    }
}

@Composable
internal fun PickerShot(state: StudioState, modifier: Modifier) {
    val s = state.pickerState
    val dw = s.deviceWidth.coerceAtLeast(1)
    val dh = s.deviceHeight.coerceAtLeast(1)
    val visibleNodes = remember(s.nodes, s.query, s.onlyClickable) { s.visibleNodes }

    Column(modifier.verticalScroll(rememberScrollState()).padding(8.dp)) {
        val shotBase64 = s.shotBase64
        if (shotBase64 == null) {
            EmptyHint("切到「截图」会自动抓一张当前屏幕；拖拽可框选一块区域下钻", Modifier.padding(8.dp))
            SmallButton("重新截图") { state.pickerCapture() }
            return@Column
        }
        val bitmap = rememberDecodedImage(shotBase64)
        if (bitmap == null) {
            EmptyHint("正在解码截图…", Modifier.padding(8.dp))
            SmallButton("重新截图") { state.pickerCapture() }
            return@Column
        }
        BoxWithConstraints(
            Modifier.fillMaxWidth().height(520.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(Palette.panelAlt)
        ) {
            // 按真实截屏图片比例计算绘制区，确保绿框与触摸点位不因半屏弹窗或树截断发生偏移
            val density = LocalDensity.current
            val bmpW = bitmap.width.coerceAtLeast(1)
            val bmpH = bitmap.height.coerceAtLeast(1)
            val boxW = maxWidth
            val boxH = maxHeight
            val scale = minOf(boxW / bmpW.dp, boxH / bmpH.dp)
            val drawnW = bmpW.dp * scale
            val drawnH = bmpH.dp * scale
            val offsetX = (boxW - drawnW) / 2
            val offsetY = (boxH - drawnH) / 2
            val offsetXPx = with(density) { offsetX.toPx() }
            val offsetYPx = with(density) { offsetY.toPx() }
            val drawnWPx = with(density) { drawnW.toPx() }.coerceAtLeast(1f)
            val drawnHPx = with(density) { drawnH.toPx() }.coerceAtLeast(1f)
            val thinStroke = remember(density) { Stroke(width = with(density) { 1.dp.toPx() }) }
            val selStroke = remember(density) { Stroke(width = with(density) { 2.5.dp.toPx() }) }
            var dragStart by remember(shotBase64) { mutableStateOf<Offset?>(null) }
            var dragEnd by remember(shotBase64) { mutableStateOf<Offset?>(null) }

            fun toDevX(pxVal: Float) = ((pxVal - offsetXPx) / drawnWPx * dw).toInt().coerceIn(0, dw)
            fun toDevY(pyVal: Float) = ((pyVal - offsetYPx) / drawnHPx * dh).toInt().coerceIn(0, dh)
            fun px(x: Int) = offsetX + drawnW * (x.toFloat() / dw)
            fun py(y: Int) = offsetY + drawnH * (y.toFloat() / dh)

            androidx.compose.foundation.Image(
                bitmap = bitmap,
                contentDescription = "device screen",
                contentScale = androidx.compose.ui.layout.ContentScale.Fit,
                filterQuality = androidx.compose.ui.graphics.FilterQuality.High,
                modifier = Modifier.fillMaxSize()
            )

            // 使用 Canvas 高性能批量绘制 AutoJs6 经典荧光绿布局范围框 + 选中高亮
            Canvas(Modifier.fillMaxSize()) {
                val area = (dw.toFloat() * dh.toFloat()).coerceAtLeast(1f)
                val green = OverlayColors.autoJsGreen
                val greenSoft = OverlayColors.autoJsGreenSoft

                visibleNodes.forEach { n ->
                    val w = n.width.toFloat()
                    val h = n.height.toFloat()
                    if (w <= 0f || h <= 0f) return@forEach
                    if (n.text.isEmpty() && n.desc.isEmpty() && (w * h) / area > 0.90f) return@forEach
                    if (s.selected === n) return@forEach
                    val l = offsetXPx + drawnWPx * (n.left.toFloat() / dw)
                    val t = offsetYPx + drawnHPx * (n.top.toFloat() / dh)
                    val rw = drawnWPx * (w / dw)
                    val rh = drawnHPx * (h / dh)
                    drawRect(
                        color = if (n.clickable || n.text.isNotEmpty() || n.desc.isNotEmpty()) green else greenSoft,
                        topLeft = Offset(l, t),
                        size = Size(rw, rh),
                        style = thinStroke
                    )
                }

                s.selected?.let { sel ->
                    if (sel.width > 0 && sel.height > 0) {
                        val l = offsetXPx + drawnWPx * (sel.left.toFloat() / dw)
                        val t = offsetYPx + drawnHPx * (sel.top.toFloat() / dh)
                        val rw = drawnWPx * (sel.width.toFloat() / dw)
                        val rh = drawnHPx * (sel.height.toFloat() / dh)
                        drawRect(color = Palette.accent.copy(alpha = 0.22f), topLeft = Offset(l, t), size = Size(rw, rh))
                        drawRect(color = Palette.accent, topLeft = Offset(l, t), size = Size(rw, rh), style = selStroke)
                    }
                }
            }

            // Tap anywhere on the screenshot or drag to drill into a sub-region.
            Box(
                Modifier.fillMaxSize()
                    .pointerInput(shotBase64, s.target?.kind, visibleNodes, offsetXPx, offsetYPx, drawnWPx, drawnHPx, dw, dh) {
                        detectTapGestures { pos ->
                            if (pos.x !in offsetXPx..(offsetXPx + drawnWPx) || pos.y !in offsetYPx..(offsetYPx + drawnHPx)) {
                                return@detectTapGestures
                            }
                            val dx = toDevX(pos.x)
                            val dy = toDevY(pos.y)
                            when (s.target?.kind) {
                                PickKind.COORD -> state.pickerCoord(dx, dy)
                                PickKind.SWIPE -> {
                                    state.pickerSwipePoint(dx, dy)
                                    state.pickerCoord(dx, dy)
                                }
                                else -> {
                                    // 面积最小的节点优先命中（避免被外层大容器抢占点击）
                                    val hit = s.visibleNodes
                                        .filter { n -> dx in n.left..n.right && dy in n.top..n.bottom && n.width > 0 && n.height > 0 }
                                        .minByOrNull { it.width.toLong() * it.height.toLong() }
                                    if (hit != null) state.pickerSelect(hit) else state.pickerCoord(dx, dy)
                                }
                            }
                        }
                    }
                    .pointerInput(shotBase64, offsetXPx, offsetYPx, drawnWPx, drawnHPx, dw, dh) {
                        detectDragGestures(
                            onDragStart = { start ->
                                dragStart = start
                                dragEnd = start
                            },
                            onDrag = { change, _ ->
                                change.consume()
                                dragEnd = change.position
                            },
                            onDragCancel = {
                                dragStart = null
                                dragEnd = null
                            },
                            onDragEnd = {
                                val a = dragStart
                                val b = dragEnd
                                dragStart = null
                                dragEnd = null
                                if (a != null && b != null) {
                                    val l = minOf(toDevX(a.x), toDevX(b.x))
                                    val t = minOf(toDevY(a.y), toDevY(b.y))
                                    val r = maxOf(toDevX(a.x), toDevX(b.x))
                                    val bot = maxOf(toDevY(a.y), toDevY(b.y))
                                    state.finishScreenDrag(a.let { toDevX(it.x) to toDevY(it.y) }, toDevX(b.x) to toDevY(b.y), l, t, r, bot)
                                }
                            }
                        )
                    }
            )

            // Drag selection preview box
            val ds = dragStart
            val de = dragEnd
            if (ds != null && de != null) {
                val leftDp = with(density) { minOf(ds.x, de.x).toDp() }
                val topDp = with(density) { minOf(ds.y, de.y).toDp() }
                val wDp = with(density) { kotlin.math.abs(de.x - ds.x).toDp() }
                val hDp = with(density) { kotlin.math.abs(de.y - ds.y).toDp() }
                Box(
                    Modifier.offset(x = leftDp, y = topDp)
                        .size(width = wDp, height = hDp)
                        .background(Palette.accent.copy(alpha = 0.14f))
                        .border(1.5.dp, Palette.accent, RoundedCornerShape(2.dp))
                )
            }

            // Marks for the current selection / picked point / swipe points.
            s.coord?.let { c ->
                Box(
                    Modifier.offset(x = px(c.first) - 5.dp, y = py(c.second) - 5.dp)
                        .size(10.dp)
                        .clip(RoundedCornerShape(5.dp))
                        .background(Palette.accent)
                )
            }
            val (sa, sb) = s.swipePoints
            listOf(sa, sb).forEachIndexed { i, pt ->
                if (pt != null) {
                    Box(
                        Modifier.offset(x = px(pt.first) - 8.dp, y = py(pt.second) - 8.dp)
                            .size(16.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (i == 0) Palette.warn else Palette.ok),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(if (i == 0) "①" else "②", fontSize = 10.5.sp, color = Palette.onSemantic)
                    }
                }
            }

            if (s.region != null) {
                val r = s.region
                Box(
                    Modifier.offset(x = px(r[0]), y = py(r[1]))
                        .size(width = drawnW * ((r[2] - r[0]).toFloat() / dw), height = drawnH * ((r[3] - r[1]).toFloat() / dh))
                        .border(1.5.dp, Palette.warn, RoundedCornerShape(2.dp))
                )
            }
        }
        Spacer(Modifier.height(6.dp))
        // 大部分人是「在图上点一下」，手动输入坐标是少数场景：默认收起，点开才出现。
        var manual by remember { mutableStateOf(false) }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            SmallButton("重新截图") { state.pickerCapture() }
            SmallButton(if (manual) "收起手动输入" else "手动输入坐标") { manual = !manual }
        }
        if (manual) {
            Spacer(Modifier.height(6.dp))
            var x by remember { mutableStateOf("0") }
            var y by remember { mutableStateOf("0") }
            // 手填坐标必须是"非负整数"才放行：旧写法 `toIntOrNull() ?: 0` 把打错字
            // （"12 34"、"1200px"、留空）静默变成 (0,0) 写进积木，画布上看不出异常，
            // 真机跑起来点在左上角，比崩溃更难查。
            val px = x.trim().toIntOrNull()
            val py = y.trim().toIntOrNull()
            val coordValid = px != null && py != null && px >= 0 && py >= 0
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                InlineField(x, { x = it }, placeholder = "x", mono = true, modifier = Modifier.width(70.dp))
                InlineField(y, { y = it }, placeholder = "y", mono = true, modifier = Modifier.width(70.dp))
                SmallButton("取坐标", enabled = coordValid) {
                    if (px != null && py != null) state.pickerCoord(px, py)
                }
            }
            if (!coordValid) {
                Text(
                    "请输入非负整数坐标，例如 540 / 1200",
                    fontSize = 10.5.sp,
                    color = Palette.warn,
                    modifier = Modifier.padding(top = 4.dp)
                )
            }
        }
        if (s.coord != null) {
            Text("已取点 ${s.coord.first}, ${s.coord.second}", fontSize = 10.5.sp, color = Palette.accent)
        }
    }
}

@Composable
private fun PickerDetail(state: StudioState) {
    val s = state.pickerState
    val target = s.target

    // v1.2.0「画面直接生成」：没有目标积木，选中的控件直接变成一块新积木
    if (target != null && target.blockId.isEmpty()) { PickerNewBlockDetail(state); return }

    if (target?.kind == PickKind.SWIPE) {
        val (a, b) = s.swipePoints
        Text("滑动起止点", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = Palette.text)
        Spacer(Modifier.height(6.dp))
        KV("起点", if (a != null) "${a.first}, ${a.second}" else "未取")
        KV("终点", if (b != null) "${b.first}, ${b.second}" else "未取")
        if (a != null && b != null) {
            val dx = b.first - a.first
            val dy = b.second - a.second
            KV("位移", "$dx, $dy · 距离 ${kotlin.math.sqrt((dx * dx + dy * dy).toDouble()).toInt()}px")
        }
        Spacer(Modifier.height(8.dp))
        Text("在截图上依次点选起点和终点；点第三下可重新取起点。", fontSize = 10.5.sp, color = Palette.textDim)
        Spacer(Modifier.height(8.dp))
        SmallButton("填入起止坐标", primary = a != null && b != null) {
            if (a != null && b != null) {
                state.applyPick(
                    PickResult(target.blockId, PickKind.SWIPE, x1 = a.first, y1 = a.second, x2 = b.first, y2 = b.second)
                )
            }
        }
        Spacer(Modifier.height(4.dp))
        SmallButton("重取") { state.pickerClearSwipePoints() }
        return
    }

    if (target?.kind == PickKind.COORD) {
        val n = s.selected
        val coord = s.coord
        Text("坐标模式", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = Palette.text)
        Spacer(Modifier.height(6.dp))
        KV("取点", if (coord != null) "${coord.first}, ${coord.second}" else "未取")
        KV("节点中心", if (n != null) "${n.centerX}, ${n.centerY}" else "—")
        Spacer(Modifier.height(6.dp))
        Text("坐标会随屏幕分辨率变化；能选控件时优先选控件。", fontSize = 10.5.sp, color = Palette.textDim)
        Spacer(Modifier.height(8.dp))
        SmallButton("用这个坐标填入", primary = coord != null || n != null) {
            val pt = coord ?: n?.let { it.centerX to it.centerY }
            if (pt != null) state.applyPick(PickResult(target.blockId, PickKind.COORD, x = pt.first, y = pt.second))
        }
        return
    }

    // selector mode
    val sel = s.selected
    // Every branch below writes into the picked parameter; without a target there is nowhere to
    // write, and `target!!` would have crashed the whole overlay instead of just doing nothing.
    val t = target ?: return
    if (sel == null) {
        EmptyHint("点一个控件查看候选选择器；或切到「截图」取坐标")
        return
    }
    Text(PickerLogic.shortClass(sel.className), fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = Palette.text)
    Text(sel.text.ifEmpty { sel.desc }, fontSize = 10.5.sp, color = Palette.textDim)
    Spacer(Modifier.height(4.dp))
    // 原来 id / desc / bounds / center 各占一行（四行都是短值），压成两行：
    // 判重主要看哪个控件，位置只要够判断「是不是它」。
    Text("id ${sel.id.ifEmpty { "—" }}", fontSize = 10.5.sp, color = Palette.textDim, fontFamily = FontFamily.Monospace)
    Text(
        "desc ${sel.desc.ifEmpty { "—" }} · ${sel.left},${sel.top} → ${sel.right},${sel.bottom} · 中心 ${sel.centerX},${sel.centerY}",
        fontSize = 10.5.sp, color = Palette.textDim, fontFamily = FontFamily.Monospace
    )
    Spacer(Modifier.height(8.dp))

    if (s.candidates.isEmpty()) {
        Text("正在生成候选…", fontSize = 10.5.sp, color = Palette.textDim)
    }
    val compassHint = s.candidates.firstOrNull()?.compass.orEmpty()
    if (compassHint.isNotEmpty()) {
        Text(
            "该元素本身不可点，将自动向上查找可点区域（compass(\"$compassHint\")）。",
            fontSize = 10.5.sp,
            color = Palette.accent,
            modifier = Modifier.padding(bottom = 6.dp)
        )
    }
    s.candidates.forEach { c ->
        CandidateRow(c, chosen = c === s.chosen) {
            state.applyPick(
                PickResult(
                    t.blockId,
                    PickKind.SELECTOR,
                    by = c.by,
                    value = c.value,
                    compass = c.compass.ifEmpty { null }
                )
            )
        }
    }
    val chosen = s.chosen
    if (chosen == null && s.candidates.isNotEmpty()) {
        val best = s.candidates.maxByOrNull { it.score }
        if (best != null) {
            Text(
                "没有唯一选择器：最高分候选 ${best.score}（${best.count ?: "?"} 个命中）。强制写入可能点错，建议改用 id、缩小区域，或直接取坐标。",
                fontSize = 10.5.sp, color = Palette.warn
            )
        }
    } else if (chosen != null && chosen.score < 60) {
        Text("评分 ${chosen.score}：换版本或换分辨率可能失效，建议优先用 id。", fontSize = 10.5.sp, color = Palette.warn)
    }

    Spacer(Modifier.height(10.dp))
    // 四个同等权重的按钮（填入积木 / 填入为表达式 / 填入兜底表达式 / 强制写入最稳候选）
    // 让「我到底该点哪个」变成一道选择题。默认动作只留一个，其余是备选。
    var more by remember(sel) { mutableStateOf(false) }
    val explainTarget = chosen ?: PickerLogic.bestOf(s.candidates)
    @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
    androidx.compose.foundation.layout.FlowRow(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        SmallButton("填入积木", primary = chosen != null, enabled = chosen != null) {
            if (chosen != null) {
                state.applyPick(
                    PickResult(
                        t.blockId,
                        PickKind.SELECTOR,
                        by = chosen.by,
                        value = chosen.value,
                        compass = chosen.compass.ifEmpty { null }
                    )
                )
            }
        }
        SmallButton(if (more) "收起备选" else "其他填法…") { more = !more }
        if (explainTarget != null) {
            SmallButton(
                if (state.pickerExplainBusy) "排查中…" else "排查匹配",
                enabled = !state.pickerExplainBusy
            ) { state.explainSelectorPair(explainTarget.by, explainTarget.value) }
        }
    }
    if (state.pickerExplainResult.isNotBlank()) {
        Spacer(Modifier.height(6.dp))
        Text(
            state.pickerExplainResult,
            fontSize = 10.5.sp,
            color = if (state.pickerExplainResult.contains("失败") || state.pickerExplainResult.contains("命中 0")) Palette.warn else Palette.info
        )
    }
    if (more) {
        Spacer(Modifier.height(6.dp))
        Text("备选填法", fontSize = 10.5.sp, color = Palette.textDim)
        Spacer(Modifier.height(4.dp))
        SmallButton("填入为表达式") {
            val expr = chosen?.let { PickerLogic.toExpr(it) }
                ?: PickerLogic.bestOf(s.candidates)?.let { PickerLogic.toExpr(it) }
            if (expr != null) state.applyPick(PickResult(t.blockId, PickKind.SELECTOR, expr = expr))
        }
        Spacer(Modifier.height(4.dp))
        SmallButton("填入兜底表达式（多个条件依次试）") {
            val expr = PickerLogic.chainExpr(s.candidates)
            if (expr != null) state.applyPick(PickResult(t.blockId, PickKind.SELECTOR, expr = expr))
        }
        Spacer(Modifier.height(4.dp))
        SmallButton("强制写入分数最高的候选") {
            val best = PickerLogic.bestOf(s.candidates)
            if (best != null) {
                state.applyPick(
                    PickResult(
                        t.blockId,
                        PickKind.SELECTOR,
                        by = best.by,
                        value = best.value,
                        compass = best.compass.ifEmpty { null }
                    )
                )
            }
        }
    }
}

@Composable
private fun CandidateRow(c: Candidate, chosen: Boolean, onApply: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 2.dp)
            .clip(RoundedCornerShape(4.dp))
            .background(if (chosen) Palette.ok.copy(alpha = 0.12f) else Palette.panelAlt)
            .clickable(onClick = onApply)
            .padding(horizontal = 6.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            PickerLogic.toExpr(c),
            fontSize = 10.5.sp,
            fontFamily = FontFamily.Monospace,
            color = Palette.text,
            modifier = Modifier.weight(1f),
            maxLines = 1
        )
        Spacer(Modifier.width(6.dp))
        when (c.count) {
            1 -> Chip("唯一", Palette.ok)
            null -> Chip("…", Palette.textDim)
            -1 -> Chip("错误", Palette.err)
            else -> Chip("${c.count} 个", Palette.warn)
        }
        Spacer(Modifier.width(6.dp))
        Text("${c.score}", fontSize = 10.5.sp, color = Palette.textDim)
    }
}

// ============================ audit ============================

@Composable
fun AuditOverlay(state: StudioState) {
    val rows = state.auditRows
    val ok = rows.count { it.status == AuditStatus.UNIQUE }
    val bad = rows.count { it.status in setOf(AuditStatus.MULTIPLE, AuditStatus.MISSING, AuditStatus.ERROR) }
    val fixable = rows.count { it.fix != null }

    OverlayFrame(
        title = "选择器体检",
        subtitle = if (rows.isEmpty()) "" else "${rows.size} 个选择器 · 唯一 $ok · 问题 $bad · 可修 $fixable",
        onClose = { state.closeOverlay() },
        headerActions = if (rows.isEmpty()) null else ({
            SmallButton("体检全部") { state.rerunAudit() }
            SmallButton("修好 $fixable 处", primary = fixable > 0) { state.applyAuditFixes() }
            SmallButton("复制报告") { state.copyAuditReport() }
        })
    ) { bodyMod ->
        Column(bodyMod) {
            LazyColumn(Modifier.weight(1f).padding(horizontal = 12.dp, vertical = 6.dp)) {
                if (rows.isEmpty()) item { EmptyHint(state.auditNote.ifBlank { "当前工程没有可体检的选择器积木。" }) }
                // 逐条回填体检结果时列表内容在变，索引 key 会整表闪烁。
                items(count = rows.size, key = { "${rows[it].blockId}|${rows[it].by}|${rows[it].value}" }) { i ->
                    val r = rows[i]
                    Column(
                        Modifier.fillMaxWidth().padding(vertical = 3.dp)
                            .clip(RoundedCornerShape(5.dp))
                            .background(Palette.panelAlt)
                            .padding(7.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            when (r.status) {
                                AuditStatus.UNIQUE -> Chip("唯一", Palette.ok)
                                AuditStatus.MULTIPLE -> Chip("${r.count} 个", Palette.warn)
                                AuditStatus.MISSING -> Chip("未找到", Palette.err)
                                AuditStatus.ERROR -> Chip("出错", Palette.err)
                                AuditStatus.EXPR -> Chip("表达式", Palette.textDim)
                                AuditStatus.IDLE -> Chip("待检", Palette.textDim)
                            }
                            Spacer(Modifier.width(6.dp))
                            Text(r.name, fontSize = 11.5.sp, color = Palette.text)
                            Spacer(Modifier.width(6.dp))
                            Text(r.scope, fontSize = 10.5.sp, color = Palette.textDim)
                            r.score?.let {
                                Spacer(Modifier.width(6.dp))
                                Text("评分 $it", fontSize = 10.5.sp, color = Palette.textDim)
                            }
                            Spacer(Modifier.weight(1f))
                            SmallButton("拾取器") {
                                state.openPicker(r.blockId, "value", PickKind.SELECTOR)
                            }
                        }
                        Spacer(Modifier.height(3.dp))
                        Text(
                            state.auditController.selText(r.by, r.value) + if (r.expr.isNotEmpty()) "  [fx]" else "",
                            fontSize = 10.5.sp, fontFamily = FontFamily.Monospace, color = Palette.info
                        )
                        if (r.note.isNotEmpty()) Text(r.note, fontSize = 10.5.sp, color = Palette.textDim)
                        val fix = r.fix
                        if (fix != null) {
                            Text(
                                "可改为 " + state.auditController.selText(fix.first, fix.second),
                                fontSize = 10.5.sp, color = Palette.ok
                            )
                        }
                    }
                }
            }
            if (rows.isNotEmpty()) Text(
                state.auditNote.ifEmpty { "体检只检查当前页面，不会改动脚本；点击「修好」会自动备份，随时可撤销。" },
                fontSize = 10.5.sp, color = Palette.textDim,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)
            )
        }
    }
}

// ============================ recorder ============================

@Composable
fun RecorderOverlay(state: StudioState) {
    val s = state.recorderState
    val recording = s.status == RecorderStatus.RECORDING

    OverlayFrame(
        title = "真机录制",
        subtitle = if (recording) "录制中 · ${s.usableCount} 段操作" else if (s.usableCount > 0) "${s.usableCount} 段操作" else "—",
        onClose = { state.closeOverlay() },
        headerActions = {
            val fetching = s.status == RecorderStatus.FETCHING
            SmallButton(if (recording) "停止" else "开始录制", primary = !recording, enabled = !fetching) {
                if (recording) state.recorderStop() else state.recorderStart()
            }
            if (s.events.isNotEmpty()) {
                SmallButton("生成积木（新 ${s.freshCount}）", enabled = !fetching && s.freshCount > 0) { state.generateFromRecording() }
                SmallButton("导出脚本", enabled = !fetching) { state.recorderExportScript() }
                SmallButton("清空", enabled = !fetching) { state.confirmClearRecording = true }
            }
            // 即使本地无记录，也要允许取回只在手机上的录制文件。
            SmallButton(if (fetching) "读取中…" else "读取并生成", enabled = !fetching) { state.recorderFetchAndGenerate() }
            SmallButton("导入文件", enabled = !fetching) { state.recorderImport() }
        }
    ) { bodyMod ->
        Column(bodyMod) {
            RecorderModeBar(state)
            LazyColumn(Modifier.weight(1f).padding(horizontal = 12.dp, vertical = 6.dp)) {
                if (s.events.isEmpty()) {
                    item {
                        EmptyHint(
                            if (recording) "已开始录制，请在手机上操作…"
                            else "还没有本地记录。已有手机录制文件可直接读取。"
                        )
                    }
                }
                items(count = s.events.size) { i ->
                    val e = s.events[i]
                    Row(
                        Modifier.fillMaxWidth().padding(vertical = 2.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .background(Palette.panelAlt)
                            .padding(horizontal = 7.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RecorderEventKindChip(state, e)
                        Spacer(Modifier.width(6.dp))
                        Text("#${i + 1}", fontSize = 10.5.sp, color = Palette.textDim, modifier = Modifier.width(30.dp))
                        if (e.pkg.isNotEmpty()) {
                            Text(e.pkg, fontSize = 10.5.sp, color = Palette.textDim)
                            Spacer(Modifier.width(6.dp))
                        }
                        Text(
                            state.recorderController.describe(e),
                            fontSize = 10.5.sp, color = Palette.text,
                            fontFamily = FontFamily.Monospace, maxLines = 1
                        )
                    }
                }
            }
            Text(
                s.note.ifEmpty { "点「开始录制」后在手机上操作，点「停止」后再「读取并生成」。" },
                fontSize = 10.5.sp, color = Palette.textDim,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)
            )
        }
    }

    if (state.confirmClearRecording) RecorderClearConfirmDialog(state, s.events.size)
}
