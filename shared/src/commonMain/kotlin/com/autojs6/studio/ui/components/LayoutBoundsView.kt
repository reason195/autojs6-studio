package com.autojs6.studio.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.autojs6.studio.picker.NodeSelectorEngine
import com.autojs6.studio.picker.SelectorProposal
import com.autojs6.studio.ui.LayoutNode
import com.autojs6.studio.ui.Palette as P
import com.autojs6.studio.ui.image.decodeBase64ToImage
import com.autojs6.studio.ui.panes.SmallButton

/**
 * AutoJs6 经典的「布局范围分析」荧光绿描边色 + YOLO 橙 / OCR 青 / 搜索高亮金。
 *
 * 颜色本体在 [com.autojs6.studio.ui.OverlayColors]：Overlays 的取点视图也用同一套，
 * 各写一份的结果是改一处漏一处。这里保留别名只是为了不动几十个调用点。
 */
private val AUTOJS_BOUNDS_GREEN = com.autojs6.studio.ui.OverlayColors.autoJsGreen
private val AUTOJS_BOUNDS_GREEN_SOFT = com.autojs6.studio.ui.OverlayColors.autoJsGreenSoft
private val YOLO_DETECT_ORANGE = com.autojs6.studio.ui.OverlayColors.yoloOrange
private val OCR_DETECT_CYAN = com.autojs6.studio.ui.OverlayColors.ocrCyan
private val SEARCH_MATCH_GOLD = com.autojs6.studio.ui.OverlayColors.searchGold
private val SELECTED_STROKE = com.autojs6.studio.ui.OverlayColors.selectedStroke
private val SELECTED_FILL = com.autojs6.studio.ui.OverlayColors.selectedFill

/**
 * 计算点击坐标 `(devX, devY)` 命中的所有候选布局节点，按面积从小到大排序（最小的最具体）。
 *
 * 针对真实电商/H5 卡片场景做两项识别增强：
 *  1) 超小可定位图标（如 39×39 px 的 `desc("sign icon")`）增加 24px 触控命中容差，避免手指点偏直接落空；
 *  2) 当点击落在无文案可点击卡片容器（如「点击领京豆 >」背景区 `View [552,1137][1065,1329]`）内、
 *     且点击点未直接落中任何带 `text/desc` 子节点时，自动提取该容器内部的可定位锚点子节点
 *     （如 `desc("sign icon") ↑p3`、`text("抽3000京豆明天再来") ↑p2`）排在候选前列，同时保留原容器可切换。
 */
internal fun hitTestLayoutNodes(
    nodes: List<LayoutNode>,
    devX: Int,
    devY: Int,
    screenW: Int,
    screenH: Int
): List<LayoutNode> {
    val screenArea = (screenW.toLong() * screenH.toLong()).coerceAtLeast(1L)
    val validNodes = nodes.filter { n ->
        if (!n.hasValidBounds) return@filter false
        val area = (n.right - n.left).toLong() * (n.bottom - n.top).toLong()
        !(!n.locatable && !n.clickable && area * 100 >= screenArea * 95)
    }

    val directHits = validNodes
        .filter { n -> devX in n.left..n.right && devY in n.top..n.bottom }
        .sortedWith(
            compareByDescending<LayoutNode> { if (it.locatable || it.clickable) 1 else 0 }
                .thenBy { (it.right - it.left).toLong() * (it.bottom - it.top).toLong() }
                .thenByDescending { it.depth }
                .thenByDescending { if (it.locatable) 1 else 0 }
        )

    val out = ArrayList<LayoutNode>(12)
    val hasDirectLocatable = directHits.any { it.locatable }

    if (!hasDirectLocatable) {
        // 1) 超小可定位图标（宽高 < 90px）触控容差兜底：手指点偏 24px 内仍可直接命中
        val touchSlop = 24
        val nearbySmall = validNodes
            .filter { n ->
                if (!n.locatable) return@filter false
                val w = n.right - n.left
                val h = n.bottom - n.top
                (w < 90 || h < 90) &&
                    devX in (n.left - touchSlop)..(n.right + touchSlop) &&
                    devY in (n.top - touchSlop)..(n.bottom + touchSlop)
            }
            .sortedBy { n ->
                val dx = (devX - n.centerX).toLong()
                val dy = (devY - n.centerY).toLong()
                dx * dx + dy * dy
            }
            .take(3)
        out.addAll(nearbySmall)

        // 2) 若命中无文案可点击卡片容器（面积 < 60% 屏），提取容器内部的可定位子锚点供直接选中
        val clickableCard = directHits.firstOrNull { c ->
            c.clickable && !c.locatable &&
                (c.right - c.left).toLong() * (c.bottom - c.top).toLong() * 100 < screenArea * 60
        }
        if (clickableCard != null) {
            val innerAnchors = validNodes
                .filter { n ->
                    n.locatable &&
                        n.left >= clickableCard.left - 4 &&
                        n.top >= clickableCard.top - 4 &&
                        n.right <= clickableCard.right + 4 &&
                        n.bottom <= clickableCard.bottom + 4
                }
                .sortedWith(
                    compareByDescending<LayoutNode> { if (it.compassPath.isNotEmpty()) 1 else 0 }
                        .thenBy { if (it.clickableAncestorSteps > 0) it.clickableAncestorSteps else Int.MAX_VALUE }
                        .thenBy {
                            val dx = (devX - it.centerX).toLong()
                            val dy = (devY - it.centerY).toLong()
                            dx * dx + dy * dy
                        }
                )
                .take(4)
            out.addAll(innerAnchors)
        }
    }

    out.addAll(directHits)
    return out
        .distinctBy { listOf(it.left, it.top, it.right, it.bottom, it.text, it.desc, it.clickable) }
        .take(8)
}

/**
 * 计算窄屏悬浮节点详情弹窗的智能停靠侧，避免遮挡选中节点且不缩小布局画布：
 * 当选中节点处于屏幕下半部分，或节点上方可用留白大于下方留白时，弹窗自动停靠到顶部（TopCenter），
 * 让下半部分的布局框与蓝框高亮完全暴露可见；反之停靠到底部（BottomCenter）。
 */
internal fun shouldDockNodeCardAtTop(sel: LayoutNode, screenHeight: Int): Boolean {
    if (screenHeight <= 0) return false
    val topSpace = sel.top.coerceAtLeast(0)
    val bottomSpace = (screenHeight - sel.bottom).coerceAtLeast(0)
    return sel.centerY * 2 > screenHeight || topSpace > bottomSpace
}

/**
 * 结合节点边界与停靠方向计算弹窗最大高度占比，确保弹窗边缘与选中节点保持留白，不遮住目标布局框/高亮框。
 */
internal fun computeNodeCardMaxHeightFraction(sel: LayoutNode, screenHeight: Int, dockTop: Boolean): Float {
    val h = screenHeight.coerceAtLeast(1).toFloat()
    val raw = if (dockTop) {
        sel.top.toFloat() / h - 0.03f
    } else {
        1f - sel.bottom.toFloat() / h - 0.03f
    }
    return raw.coerceIn(0.24f, 0.46f)
}

/**
 * AutoJs6 风格「布局范围分析」可视化组件（最大化视口版）：
 *  - 桌面宽屏（>= 680dp）：左主区 100% 撑满屏幕高度显示一格一格布局图，右侧 330dp 固定属性操作栏；
 *  - 手机/窄屏（< 680dp）：布局范围画布 100% 占满可用空间且不缩小，选中节点时根据节点位置智能避让浮出在顶部或底部（可一键上下切换或收起）。
 */
@Composable
fun LayoutBoundsInspector(
    nodes: List<LayoutNode>,
    screenshotBase64: String?,
    screenWidth: Int,
    screenHeight: Int,
    busy: Boolean,
    onlyLocatable: Boolean,
    onClickNode: (LayoutNode) -> Unit,
    onCopySelector: (LayoutNode) -> Unit,
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier,
    explainText: String = "",
    onExplainNode: ((LayoutNode) -> Unit)? = null,
    onCopyCode: ((String, String) -> Unit)? = null,
    onClickProposal: ((LayoutNode, SelectorProposal) -> Unit)? = null
) {
    val dw = screenWidth.coerceAtLeast(320)
    val dh = screenHeight.coerceAtLeast(480)
    val screenArea = (dw.toLong() * dh.toLong()).coerceAtLeast(1L)

    // 对齐 AutoJs6 LayoutBoundsFloatyWindow：支持搜索高亮、隐藏同框遮挡、选父节点 ↑
    var searchOpen by remember { mutableStateOf(false) }
    var searchQuery by remember(nodes) { mutableStateOf("") }
    var hiddenBoundsKeys by remember(nodes) { mutableStateOf<Set<String>>(emptySet()) }
    fun boundsKeyOf(n: LayoutNode) = "${n.left},${n.top},${n.right},${n.bottom}"

    val drawnNodes = remember(nodes, onlyLocatable, dw, dh, hiddenBoundsKeys) {
        nodes.filter { n ->
            if (!n.hasValidBounds) return@filter false
            if (n.right <= 0 || n.bottom <= 0 || n.left >= dw || n.top >= dh) return@filter false
            if (boundsKeyOf(n) in hiddenBoundsKeys) return@filter false
            val area = (n.right - n.left).toLong() * (n.bottom - n.top).toLong()
            if (!n.locatable && !n.clickable && area * 100 >= screenArea * 95) return@filter false
            if (onlyLocatable) n.locatable || n.clickable || n.isVisualOnly else true
        }
    }

    val searchMatches = remember(drawnNodes, searchQuery) {
        val kw = searchQuery.trim().lowercase()
        if (kw.isEmpty()) emptyList()
        else drawnNodes.filter { n ->
            n.text.lowercase().contains(kw) ||
                n.desc.lowercase().contains(kw) ||
                n.id.lowercase().contains(kw) ||
                n.shortClass.lowercase().contains(kw)
        }
    }
    var searchCursor by remember(searchMatches) { mutableStateOf(-1) }

    var hitStack by remember(nodes, screenshotBase64, onlyLocatable) { mutableStateOf<List<LayoutNode>>(emptyList()) }
    var selected by remember(nodes, screenshotBase64, onlyLocatable) { mutableStateOf<LayoutNode?>(null) }
    // 手动覆盖弹窗上下停靠位置（切换选中节点后自动还原为智能避让）
    var manualDockTop by remember(selected) { mutableStateOf<Boolean?>(null) }

    fun jumpSearchMatch(delta: Int) {
        if (searchMatches.isEmpty()) return
        val next = if (searchCursor !in searchMatches.indices) {
            if (delta >= 0) 0 else searchMatches.lastIndex
        } else {
            ((searchCursor + delta) % searchMatches.size + searchMatches.size) % searchMatches.size
        }
        searchCursor = next
        val target = searchMatches[next]
        selected = target
        hitStack = listOf(target)
    }

    fun selectParentOf(cur: LayoutNode) {
        val pIdx = cur.parentIndex
        val parent = if (pIdx in nodes.indices) nodes[pIdx] else null
        if (parent != null) {
            selected = parent
            if (parent !in hitStack) hitStack = listOf(parent) + hitStack.take(7)
        }
    }

    fun hideSameBoundsOf(cur: LayoutNode) {
        val key = boundsKeyOf(cur)
        hiddenBoundsKeys = hiddenBoundsKeys + key
        hitStack = hitStack.filterNot { boundsKeyOf(it) == key }
        selected = hitStack.firstOrNull()
    }

    val bitmap = rememberDecodedImage(screenshotBase64)

    Column(modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        // AutoJs6 同款轻量搜索条（恢复遮挡按钮已移至画布底部胶囊区与工具条，保持顶栏紧凑单行）
        if (searchOpen) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                com.autojs6.studio.ui.fields.InlineField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    placeholder = "搜 text / desc / id…",
                    modifier = Modifier.weight(1f)
                )
                if (searchQuery.isNotEmpty()) {
                    CompactChipButton("清空") { searchQuery = "" }
                }
                if (searchMatches.isNotEmpty()) {
                    val shown = if (searchCursor in searchMatches.indices) searchCursor + 1 else 0
                    CompactChipButton("‹") { jumpSearchMatch(-1) }
                    Text(
                        "$shown/${searchMatches.size}",
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.Medium,
                        color = P.textDim
                    )
                    CompactChipButton("›", primary = true) { jumpSearchMatch(1) }
                } else if (searchQuery.isNotBlank()) {
                    Text("0 命中", fontSize = 10.5.sp, color = P.warn)
                }
                CompactChipButton("收起") { searchOpen = false; searchQuery = "" }
            }
        }

        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            val wide = maxWidth >= 680.dp

            if (wide) {
                Row(
                    Modifier.fillMaxSize(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    BoundsCanvasFrame(
                        drawnNodes = drawnNodes,
                        selected = selected,
                        highlightedNodes = searchMatches.toSet(),
                        bitmap = bitmap,
                        dw = dw,
                        dh = dh,
                        onTapDev = { dx, dy ->
                            val hits = hitTestLayoutNodes(drawnNodes, dx, dy, dw, dh)
                            hitStack = hits
                            selected = hits.firstOrNull { it.locatable || it.clickable } ?: hits.firstOrNull()
                        },
                        modifier = Modifier.weight(1f).fillMaxHeight()
                    )

                    Column(
                        Modifier
                            .width(330.dp)
                            .fillMaxHeight()
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        val sel = selected
                        if (sel == null) {
                            StudioCard {
                                Text("点击左侧任意布局框选中控件", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = P.text)
                                Text(
                                    "当前共 ${drawnNodes.size} 个布局框（绿=可定位/可点击，橙/青=视觉识别，金=搜索命中）。\n点击后可点选多种推荐锚点（如子锚点 ↑pN / 抗改版自动找可点父层 / 兄弟锚点），支持「父节点 ↑」逐级上爬与「隐藏遮挡层」穿透遮挡。",
                                    fontSize = 11.5.sp,
                                    color = P.textDim,
                                    lineHeight = 18.sp
                                )
                                @OptIn(ExperimentalLayoutApi::class)
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    SmallButton(if (busy) "刷新中…" else "刷新截屏与布局", primary = true, enabled = !busy) { onRefresh() }
                                    SmallButton("搜框") { searchOpen = !searchOpen }
                                    if (hiddenBoundsKeys.isNotEmpty()) {
                                        SmallButton("恢复(${hiddenBoundsKeys.size})") { hiddenBoundsKeys = emptySet() }
                                    }
                                }
                            }
                        } else {
                            SelectedNodeCard(
                                sel = sel,
                                allNodes = nodes,
                                hitStack = hitStack,
                                busy = busy,
                                explainText = explainText,
                                canSelectParent = sel.parentIndex in nodes.indices,
                                hiddenBoundsCount = hiddenBoundsKeys.size,
                                onSelect = { selected = it },
                                onSelectParent = { selectParentOf(sel) },
                                onHideSameBounds = { hideSameBoundsOf(sel) },
                                onRestoreHiddenBounds = { hiddenBoundsKeys = emptySet() },
                                onDismiss = { selected = null },
                                onClickNode = { onClickNode(sel) },
                                onClickProposal = onClickProposal?.let { fn -> { proposal -> fn(sel, proposal) } },
                                onCopySelector = { onCopySelector(sel) },
                                onCopyCode = onCopyCode,
                                onExplainNode = onExplainNode?.let { fn -> { fn(sel) } },
                                onRefresh = onRefresh
                            )
                        }
                    }
                }
            } else {
                Box(Modifier.fillMaxSize()) {
                    BoundsCanvasFrame(
                        drawnNodes = drawnNodes,
                        selected = selected,
                        highlightedNodes = searchMatches.toSet(),
                        bitmap = bitmap,
                        dw = dw,
                        dh = dh,
                        onTapDev = { dx, dy ->
                            val hits = hitTestLayoutNodes(drawnNodes, dx, dy, dw, dh)
                            hitStack = hits
                            selected = hits.firstOrNull { it.locatable || it.clickable } ?: hits.firstOrNull()
                        },
                        modifier = Modifier.fillMaxSize()
                    )

                    val sel = selected
                    if (sel == null) {
                        Row(
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .padding(bottom = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Surface(
                                shape = RoundedCornerShape(999.dp),
                                color = com.autojs6.studio.ui.OverlayColors.chipBg
                            ) {
                                Text(
                                    "共 ${drawnNodes.size} 个布局框 · 点任意一格选中",
                                    fontSize = 11.sp,
                                    color = Color.White,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp)
                                )
                            }
                            Surface(
                                shape = RoundedCornerShape(999.dp),
                                color = com.autojs6.studio.ui.OverlayColors.chipBgAlt,
                                modifier = Modifier.clickable { searchOpen = !searchOpen }
                            ) {
                                Text(
                                    "搜框",
                                    fontSize = 11.sp,
                                    color = Color.White,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                                )
                            }
                            if (hiddenBoundsKeys.isNotEmpty()) {
                                Surface(
                                    shape = RoundedCornerShape(999.dp),
                                    color = com.autojs6.studio.ui.OverlayColors.chipBgTeal,
                                    modifier = Modifier.clickable { hiddenBoundsKeys = emptySet() }
                                ) {
                                    Text(
                                        "恢复(${hiddenBoundsKeys.size})",
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = Color.White,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                                    )
                                }
                            }
                        }
                    } else {
                        val dockTop = manualDockTop ?: shouldDockNodeCardAtTop(sel, dh)
                        val maxFrac = computeNodeCardMaxHeightFraction(sel, dh, dockTop)
                        val maxCardH = (this@BoxWithConstraints.maxHeight * maxFrac).coerceAtMost(this@BoxWithConstraints.maxHeight * 0.46f)
                        Box(
                            Modifier
                                .align(if (dockTop) Alignment.TopCenter else Alignment.BottomCenter)
                                .fillMaxWidth()
                                .padding(horizontal = 6.dp, vertical = 6.dp)
                        ) {
                            SelectedNodeCard(
                                sel = sel,
                                allNodes = nodes,
                                hitStack = hitStack,
                                busy = busy,
                                compact = true,
                                explainText = explainText,
                                canSelectParent = sel.parentIndex in nodes.indices,
                                hiddenBoundsCount = hiddenBoundsKeys.size,
                                dockedAtTop = dockTop,
                                onToggleDockPosition = { manualDockTop = !dockTop },
                                onSelect = { selected = it },
                                onSelectParent = { selectParentOf(sel) },
                                onHideSameBounds = { hideSameBoundsOf(sel) },
                                onRestoreHiddenBounds = { hiddenBoundsKeys = emptySet() },
                                onDismiss = { selected = null },
                                onClickNode = { onClickNode(sel) },
                                onClickProposal = onClickProposal?.let { fn -> { proposal -> fn(sel, proposal) } },
                                onCopySelector = { onCopySelector(sel) },
                                onCopyCode = onCopyCode,
                                onExplainNode = onExplainNode?.let { fn -> { fn(sel) } },
                                onRefresh = onRefresh,
                                modifier = Modifier.fillMaxWidth().heightIn(max = maxCardH)
                            )
                        }
                    }
                }
            }
        }
    }
}

/** 吃满可用空间的真机截屏 + 荧光绿一格一格 Canvas 叠加画布。 */
@Composable
private fun BoundsCanvasFrame(
    drawnNodes: List<LayoutNode>,
    selected: LayoutNode?,
    highlightedNodes: Set<LayoutNode> = emptySet(),
    bitmap: androidx.compose.ui.graphics.ImageBitmap?,
    dw: Int,
    dh: Int,
    onTapDev: (Int, Int) -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(10.dp),
        color = com.autojs6.studio.ui.OverlayColors.surfaceDark,
        border = BorderStroke(1.dp, P.border)
    ) {
        BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            val aspect = dw.toFloat() / dh.toFloat()
            val density = LocalDensity.current
            val latestOnTap by rememberUpdatedState(onTapDev)
            val thinStroke = remember(density) { Stroke(width = with(density) { 1.dp.toPx() }) }
            val selStroke = remember(density) { Stroke(width = with(density) { 2.5.dp.toPx() }) }
            // 按**屏幕宽度**铺满：高度按截图比例自然变高，超出视口的部分上下拖动查看。
            // 旧逻辑按高度适配（手机截图很窄），左右留黑边，可视面积白白浪费。
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .aspectRatio(aspect)
                    .background(if (bitmap != null) Color.Black else P.card)
            ) {
                if (bitmap != null) {
                    Image(
                        bitmap = bitmap,
                        contentDescription = "真机屏幕布局分析",
                        contentScale = ContentScale.FillBounds,
                        filterQuality = FilterQuality.High,
                        modifier = Modifier.fillMaxSize()
                    )
                }

                Canvas(
                    Modifier
                        .fillMaxSize()
                        .pointerInput(drawnNodes, dw, dh) {
                            detectTapGestures { pos ->
                                val wPx = size.width.toFloat().coerceAtLeast(1f)
                                val hPx = size.height.toFloat().coerceAtLeast(1f)
                                val dx = ((pos.x / wPx) * dw).toInt().coerceIn(0, dw)
                                val dy = ((pos.y / hPx) * dh).toInt().coerceIn(0, dh)
                                latestOnTap(dx, dy)
                            }
                        }
                ) {
                    val sx = size.width / dw.toFloat()
                    val sy = size.height / dh.toFloat()

                    for (n in drawnNodes) {
                        if (n == selected) continue
                        val l = (n.left * sx).coerceIn(0f, size.width)
                        val t = (n.top * sy).coerceIn(0f, size.height)
                        val r = (n.right * sx).coerceIn(0f, size.width)
                        val b = (n.bottom * sy).coerceIn(0f, size.height)
                        val rw = r - l
                        val rh = b - t
                        if (rw < 1f || rh < 1f) continue
                        val isSearchHit = n in highlightedNodes
                        drawRect(
                            color = when {
                                isSearchHit -> SEARCH_MATCH_GOLD
                                n.isOcrOnly -> OCR_DETECT_CYAN
                                n.isVisualOnly -> YOLO_DETECT_ORANGE
                                n.clickable || n.locatable -> AUTOJS_BOUNDS_GREEN
                                else -> AUTOJS_BOUNDS_GREEN_SOFT
                            },
                            topLeft = Offset(l, t),
                            size = Size(rw, rh),
                            style = if (isSearchHit) selStroke else thinStroke
                        )
                    }

                    selected?.let { sel ->
                        val l = (sel.left * sx).coerceIn(0f, size.width)
                        val t = (sel.top * sy).coerceIn(0f, size.height)
                        val r = (sel.right * sx).coerceIn(0f, size.width)
                        val b = (sel.bottom * sy).coerceIn(0f, size.height)
                        val rw = (r - l).coerceAtLeast(2f)
                        val rh = (b - t).coerceAtLeast(2f)
                        drawRect(color = SELECTED_FILL, topLeft = Offset(l, t), size = Size(rw, rh))
                        drawRect(color = SELECTED_STROKE, topLeft = Offset(l, t), size = Size(rw, rh), style = selStroke)
                        val dotR = with(density) { 3.5.dp.toPx() }
                        drawCircle(SELECTED_STROKE, dotR, Offset(l, t))
                        drawCircle(SELECTED_STROKE, dotR, Offset(r, t))
                        drawCircle(SELECTED_STROKE, dotR, Offset(l, b))
                        drawCircle(SELECTED_STROKE, dotR, Offset(r, b))
                    }
                }

                if (bitmap == null && drawnNodes.isNotEmpty()) {
                    Text(
                        "布局线框模式（点刷新同步截屏）",
                        fontSize = 10.5.sp,
                        color = P.textDim,
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .padding(top = 6.dp)
                            .clip(RoundedCornerShape(999.dp))
                            .background(P.panel.copy(alpha = 0.88f))
                            .padding(horizontal = 10.dp, vertical = 3.dp)
                    )
                }
            }
            }
        }
    }
}

@Composable
private fun SelectedNodeCard(
    sel: LayoutNode,
    allNodes: List<LayoutNode>,
    hitStack: List<LayoutNode>,
    busy: Boolean,
    compact: Boolean = false,
    explainText: String = "",
    canSelectParent: Boolean = false,
    hiddenBoundsCount: Int = 0,
    dockedAtTop: Boolean = false,
    onToggleDockPosition: (() -> Unit)? = null,
    onSelect: (LayoutNode) -> Unit,
    onSelectParent: () -> Unit = {},
    onHideSameBounds: () -> Unit = {},
    onRestoreHiddenBounds: () -> Unit = {},
    onDismiss: () -> Unit,
    onClickNode: () -> Unit,
    onClickProposal: ((SelectorProposal) -> Unit)? = null,
    onCopySelector: () -> Unit,
    onCopyCode: ((String, String) -> Unit)? = null,
    onExplainNode: (() -> Unit)? = null,
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier
) {
    val proposals = remember(sel, allNodes) {
        NodeSelectorEngine.propose(sel, allNodes)
    }
    var selectedProposalIndex by remember(sel, proposals) { mutableStateOf(0) }
    val selectedProposal = proposals.getOrNull(selectedProposalIndex) ?: proposals.firstOrNull()
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(14.dp),
        color = P.card,
        border = BorderStroke(1.dp, P.accent.copy(alpha = 0.5f)),
        shadowElevation = 6.dp
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(if (compact) 10.dp else 14.dp),
            verticalArrangement = Arrangement.spacedBy(if (compact) 6.dp else 8.dp)
        ) {
        if (hitStack.size > 1) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Row(
                    Modifier
                        .weight(1f)
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    hitStack.forEach { candidate ->
                        val active = candidate == sel
                        val tag = when {
                            candidate.clickable -> "●"
                            candidate.compassPath.isNotEmpty() -> "↑${candidate.compassPath}"
                            else -> "□"
                        }
                        // 容器节点没有文案时 label 往往就是类名（RelativeLayout…），
                        // take(10) 会截成「RelativeLa」这种半截词；放宽到 18 并交给省略号。
                        val chipTitle = "$tag ${candidate.label.take(18).ifBlank { candidate.shortClass }}"
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = if (active) P.accent else P.panelAlt,
                            border = BorderStroke(1.dp, if (active) P.accent else P.borderSoft)
                        ) {
                            Text(
                                chipTitle,
                                fontSize = 10.5.sp,
                                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                                color = if (active) P.onAccent else P.text,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier
                                    .clickable { onSelect(candidate) }
                                    .padding(horizontal = 8.dp, vertical = 4.dp)
                            )
                        }
                    }
                }
                if (onToggleDockPosition != null) {
                    Box(
                        Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .background(P.panelAlt)
                            .clickable(onClick = onToggleDockPosition),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            if (dockedAtTop) "↓" else "↑",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            color = P.textDim
                        )
                    }
                }
                Box(
                    Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(P.panelAlt)
                        .clickable(onClick = onDismiss),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Filled.Close, contentDescription = "收起", tint = P.textDim, modifier = Modifier.size(16.dp))
                }
            }
        }

        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(
                sel.label.ifBlank { sel.shortClass },
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                color = P.text,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            when {
                sel.isOcrOnly -> Badge("OCR 文字", BadgeKind.RUN)
                sel.isVisualOnly -> Badge("视觉坐标", BadgeKind.RUN)
                sel.clickable -> Badge("可点击", BadgeKind.OK)
                sel.compassPath.isNotEmpty() -> Badge("父可点 ${sel.compassPath}", BadgeKind.RUN)
                sel.clickableDescendant -> Badge("子可点", BadgeKind.RUN)
                else -> Badge("坐标", BadgeKind.IDLE)
            }
            if (hitStack.size <= 1) {
                if (onToggleDockPosition != null) {
                    Box(
                        Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .background(P.panelAlt)
                            .clickable(onClick = onToggleDockPosition),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            if (dockedAtTop) "↓" else "↑",
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = P.textDim
                        )
                    }
                }
                Box(
                    Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(P.panelAlt)
                        .clickable(onClick = onDismiss),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Filled.Close, contentDescription = "收起", tint = P.textDim, modifier = Modifier.size(13.dp))
                }
            }
        }

        Column(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(7.dp))
                .background(P.codeBg)
                .padding(horizontal = 8.dp, vertical = if (compact) 5.dp else 6.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            val fieldMaxLines = if (compact) 1 else 2
            if (sel.text.isNotBlank()) {
                Text("text: \"${sel.text}\"", fontSize = 10.5.sp, color = P.text, fontFamily = FontFamily.Monospace, maxLines = fieldMaxLines, overflow = TextOverflow.Ellipsis)
            }
            if (sel.desc.isNotBlank()) {
                Text("desc: \"${sel.desc}\"", fontSize = 10.5.sp, color = P.text, fontFamily = FontFamily.Monospace, maxLines = fieldMaxLines, overflow = TextOverflow.Ellipsis)
            }
            if (sel.compassPath.isNotEmpty()) {
                Text("compass: \"${sel.compassPath}\"（向上寻父点击）", fontSize = 10.5.sp, color = P.accent, fontFamily = FontFamily.Monospace, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (sel.id.isNotBlank()) {
                Text("id: ${sel.id}", fontSize = 10.5.sp, color = P.textDim, fontFamily = FontFamily.Monospace, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Text(
                "${sel.shortClass} · [${sel.left},${sel.top}][${sel.right},${sel.bottom}] · (${sel.centerX},${sel.centerY})",
                fontSize = 10.5.sp,
                color = P.textDim,
                fontFamily = FontFamily.Monospace,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        if (proposals.isNotEmpty()) {
            Column(
                Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    if (proposals.size > 1) "点选推荐锚点（共 ${proposals.size} 个，左右滑动查看全部）：" else "当前定位方案：",
                    fontSize = 10.5.sp,
                    fontWeight = FontWeight.Medium,
                    color = P.textDim
                )
                Row(
                    Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    proposals.forEachIndexed { index, proposal ->
                        val active = index == selectedProposalIndex
                        val borderColor = when {
                            active -> P.accent
                            proposal.uniqueOnScreen -> P.ok.copy(alpha = 0.45f)
                            else -> P.borderSoft
                        }
                        val displayPrimary = proposal.value.trim().ifBlank { proposal.title }
                        val strategyBadge = buildString {
                            when (proposal.strategy) {
                                "child_anchor_k", "self+compass_k", "contains+compass_k" -> append("抗改版 ↑${proposal.compass.ifBlank { "k4" }}")
                                "child_anchor" -> append("子锚点 ↑${proposal.compass}")
                                "sibling_compass" -> append("兄弟 ${proposal.compass}")
                                "id" -> append(if (proposal.compass.isNotBlank()) "ID ↑${proposal.compass}" else "ID")
                                "contains", "contains+compass_p" -> append(if (proposal.compass.isNotBlank()) "模糊 ↑${proposal.compass}" else "模糊")
                                "multi_attr" -> append("组合")
                                "ocr" -> append("OCR")
                                "coord" -> append("坐标")
                                else -> append(if (proposal.compass.isNotBlank()) "↑${proposal.compass}" else proposal.by.ifBlank { "直点" })
                            }
                            if (proposal.uniqueOnScreen && proposal.strategy != "coord") append(" · 唯一")
                        }
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = if (active) P.accent.copy(alpha = 0.14f) else P.panelAlt,
                            border = BorderStroke(if (active) 1.25.dp else 1.dp, borderColor),
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .clickable { selectedProposalIndex = index }
                        ) {
                            Row(
                                Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                Text(
                                    if (active) "✓" else "○",
                                    fontSize = 10.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = if (active) P.accent else P.textDim
                                )
                                Text(
                                    text = displayPrimary,
                                    fontSize = 11.sp,
                                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                                    color = if (active) P.text else P.text.copy(alpha = 0.9f),
                                    softWrap = false,
                                    maxLines = 1
                                )
                                Surface(
                                    shape = RoundedCornerShape(4.dp),
                                    color = if (active) P.accent else P.codeBg
                                ) {
                                    Text(
                                        text = strategyBadge,
                                        fontSize = 10.5.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = if (active) P.onAccent else if (proposal.uniqueOnScreen) P.ok else P.textDim,
                                        softWrap = false,
                                        maxLines = 1,
                                        modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.5.dp)
                                    )
                                }
                            }
                        }
                    }
                }
                selectedProposal?.let { sp ->
                    val note = sp.description.ifBlank {
                        if (sp.uniqueOnScreen) "当前屏幕唯一，可直接用于记步和复制" else "当前屏幕有多处匹配，记步时将精准点击当前位置"
                    }
                    Text(
                        note,
                        fontSize = 10.5.sp,
                        color = if (sp.uniqueOnScreen) P.ok else P.warn,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }

        if (explainText.isNotBlank()) {
            Text(
                explainText,
                fontSize = 10.5.sp,
                color = if (explainText.contains("失败") || explainText.contains("命中 0")) P.warn else P.info,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }

        // 主操作行：最高频操作置顶突出
        @OptIn(ExperimentalLayoutApi::class)
        FlowRow(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            val clickLabel = when {
                busy -> "执行中…"
                sel.isVisualOnly -> "坐标点击记步"
                else -> "点击并记步"
            }
            SmallButton(clickLabel, primary = true, enabled = !busy) {
                val sp = selectedProposal
                if (sp != null && onClickProposal != null) {
                    onClickProposal(sp)
                } else {
                    onClickNode()
                }
            }
            SmallButton(if (sel.isVisualOnly) "复制定位" else "复制选择器") {
                val sp = selectedProposal
                if (sp != null && sp.code.isNotBlank() && onCopyCode != null) {
                    onCopyCode(sp.code, "「${sp.title}」定位代码")
                } else {
                    onCopySelector()
                }
            }
            if (canSelectParent) {
                SmallButton("父节点 ↑") { onSelectParent() }
            }
        }

        // 紧凑进阶工具行：横向单行收拢，采用大白话按钮名称
        val pickupCode = selectedProposal?.pickupCode?.takeIf { it.isNotBlank() }
            ?: proposals.firstOrNull { it.pickupCode.isNotBlank() }?.pickupCode
        Row(
            Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (!pickupCode.isNullOrBlank() && onCopyCode != null) {
                CompactChipButton("对象选择器(pickup)") {
                    onCopyCode(pickupCode, "对象选择器 pickup() 代码（适合写 JS 脚本）")
                }
            }
            CompactChipButton("隐藏遮挡层") { onHideSameBounds() }
            if (hiddenBoundsCount > 0) {
                CompactChipButton("恢复($hiddenBoundsCount)", primary = true) { onRestoreHiddenBounds() }
            }
            if (onExplainNode != null && sel.locatable && !sel.isVisualOnly) {
                CompactChipButton("排查命中", enabled = !busy) { onExplainNode() }
            }
            CompactChipButton("刷新", enabled = !busy) { onRefresh() }
        }
        }
    }
}

@Composable
private fun CompactChipButton(
    label: String,
    primary: Boolean = false,
    enabled: Boolean = true,
    onClick: () -> Unit
) {
    val bg = when {
        !enabled -> P.panelAlt.copy(alpha = 0.5f)
        primary -> P.accent
        else -> P.panelAlt
    }
    val fg = when {
        !enabled -> P.textDim.copy(alpha = 0.5f)
        primary -> P.onAccent
        else -> P.textDim
    }
    val border = if (primary && enabled) P.accent else P.borderSoft
    Surface(
        shape = RoundedCornerShape(6.dp),
        color = bg,
        border = BorderStroke(1.dp, border),
        modifier = Modifier.clip(RoundedCornerShape(6.dp)).clickable(enabled = enabled, onClick = onClick)
    ) {
        Text(
            text = label,
            fontSize = 10.5.sp,
            fontWeight = if (primary) FontWeight.SemiBold else FontWeight.Medium,
            color = fg,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 4.dp)
        )
    }
}

/** 异步在后台线程解码 Base64 截屏，避免阻塞 Compose 主线程造成掉帧。 */
@Composable
internal fun rememberDecodedImage(base64: String?): androidx.compose.ui.graphics.ImageBitmap? {
    val state = produceState<androidx.compose.ui.graphics.ImageBitmap?>(initialValue = null, key1 = base64) {
        value = if (base64.isNullOrBlank()) {
            null
        } else {
            withContext(Dispatchers.Default) {
                runCatching { decodeBase64ToImage(base64) }.getOrNull()
            }
        }
    }
    return state.value
}
