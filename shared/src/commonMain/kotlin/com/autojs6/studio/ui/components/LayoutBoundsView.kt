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
import com.autojs6.studio.ui.LayoutNode
import com.autojs6.studio.ui.Palette as P
import com.autojs6.studio.ui.image.decodeBase64ToImage
import com.autojs6.studio.ui.panes.SmallButton

/** AutoJs6 经典的「布局范围分析」荧光绿描边色。 */
private val AUTOJS_BOUNDS_GREEN = Color(0xFF00E676)
private val AUTOJS_BOUNDS_GREEN_SOFT = Color(0xB300E676)
private val YOLO_DETECT_ORANGE = Color(0xFFFF9800)
private val SELECTED_STROKE = Color(0xFF2563EB)
private val SELECTED_FILL = Color(0x332563EB)

/**
 * 计算点击坐标 `(devX, devY)` 命中的所有候选布局节点，按面积从小到大排序（最小的最具体）。
 */
internal fun hitTestLayoutNodes(
    nodes: List<LayoutNode>,
    devX: Int,
    devY: Int,
    screenW: Int,
    screenH: Int
): List<LayoutNode> {
    val screenArea = (screenW.toLong() * screenH.toLong()).coerceAtLeast(1L)
    return nodes
        .filter { n ->
            if (!n.hasValidBounds) return@filter false
            val area = (n.right - n.left).toLong() * (n.bottom - n.top).toLong()
            if (!n.locatable && !n.clickable && area * 100 >= screenArea * 95) return@filter false
            devX in n.left..n.right && devY in n.top..n.bottom
        }
        .sortedWith(
            compareBy<LayoutNode> { (it.right - it.left).toLong() * (it.bottom - it.top).toLong() }
                .thenByDescending { it.depth }
                .thenByDescending { if (it.locatable) 1 else 0 }
        )
        .distinctBy { listOf(it.left, it.top, it.right, it.bottom, it.text, it.desc, it.clickable) }
        .take(8)
}

/**
 * AutoJs6 风格「布局范围分析」可视化组件（最大化视口版）：
 *  - 桌面宽屏（>= 680dp）：左主区 100% 撑满屏幕高度显示一格一格布局图，右侧 330dp 固定属性操作栏；
 *  - 手机/窄屏（< 680dp）：布局范围画布 100% 占满可用空间，选中节点时在底部浮出紧凑操作卡片（可一键收起）。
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
    onExplainNode: ((LayoutNode) -> Unit)? = null
) {
    val dw = screenWidth.coerceAtLeast(320)
    val dh = screenHeight.coerceAtLeast(480)
    val screenArea = (dw.toLong() * dh.toLong()).coerceAtLeast(1L)

    val drawnNodes = remember(nodes, onlyLocatable, dw, dh) {
        nodes.filter { n ->
            if (!n.hasValidBounds) return@filter false
            if (n.right <= 0 || n.bottom <= 0 || n.left >= dw || n.top >= dh) return@filter false
            val area = (n.right - n.left).toLong() * (n.bottom - n.top).toLong()
            if (!n.locatable && !n.clickable && area * 100 >= screenArea * 95) return@filter false
            if (onlyLocatable) n.locatable || n.clickable else true
        }
    }

    var hitStack by remember(nodes, screenshotBase64, onlyLocatable) { mutableStateOf<List<LayoutNode>>(emptyList()) }
    var selected by remember(nodes, screenshotBase64, onlyLocatable) { mutableStateOf<LayoutNode?>(null) }

    val bitmap = rememberDecodedImage(screenshotBase64)

    BoxWithConstraints(modifier.fillMaxSize()) {
        val wide = maxWidth >= 680.dp

        if (wide) {
            // 桌面宽屏：左侧画布 100% 高度吃满，右侧固定操作与属性面板
            Row(
                Modifier.fillMaxSize(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                BoundsCanvasFrame(
                    drawnNodes = drawnNodes,
                    selected = selected,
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
                            Text("点击左侧任意绿框选中控件", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = P.text)
                            Text(
                                "当前共 ${drawnNodes.size} 个布局框。\n点击后可查看完整 text / desc / bounds 与 compass(\"pN\") 寻父路径，重叠的父/子控件可一键切换层级。",
                                fontSize = 11.5.sp,
                                color = P.textDim,
                                lineHeight = 18.sp
                            )
                            SmallButton(if (busy) "刷新中…" else "刷新截屏与布局", primary = true, enabled = !busy) {
                                onRefresh()
                            }
                        }
                    } else {
                        SelectedNodeCard(
                            sel = sel,
                            hitStack = hitStack,
                            busy = busy,
                            explainText = explainText,
                            onSelect = { selected = it },
                            onDismiss = { selected = null },
                            onClickNode = { onClickNode(sel) },
                            onCopySelector = { onCopySelector(sel) },
                            onExplainNode = onExplainNode?.let { fn -> { fn(sel) } },
                            onRefresh = onRefresh
                        )
                    }
                }
            }
        } else {
            // 手机/窄屏：画布 100% 撑满全部可用空间，选中控件后底部浮出紧凑操作卡（可点 ✕ 立刻收起还原大视野）
            Box(Modifier.fillMaxSize()) {
                BoundsCanvasFrame(
                    drawnNodes = drawnNodes,
                    selected = selected,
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
                    // 未选中时仅在底部浮一枚轻胶囊，不占画布高度
                    Surface(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(bottom = 8.dp),
                        shape = RoundedCornerShape(999.dp),
                        color = Color(0xCC0F172A)
                    ) {
                        Text(
                            "共 ${drawnNodes.size} 个绿框 · 点任意一格选中",
                            fontSize = 11.sp,
                            color = Color.White,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp)
                        )
                    }
                } else {
                    Box(
                        Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .heightIn(max = (this@BoxWithConstraints.maxHeight * 0.48f).coerceAtLeast(160.dp))
                            .padding(horizontal = 6.dp, vertical = 6.dp)
                            .verticalScroll(rememberScrollState())
                    ) {
                        SelectedNodeCard(
                            sel = sel,
                            hitStack = hitStack,
                            busy = busy,
                            compact = true,
                            explainText = explainText,
                            onSelect = { selected = it },
                            onDismiss = { selected = null },
                            onClickNode = { onClickNode(sel) },
                            onCopySelector = { onCopySelector(sel) },
                            onExplainNode = onExplainNode?.let { fn -> { fn(sel) } },
                            onRefresh = onRefresh
                        )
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
    bitmap: androidx.compose.ui.graphics.ImageBitmap?,
    dw: Int,
    dh: Int,
    onTapDev: (Int, Int) -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(10.dp),
        color = Color(0xFF0F172A),
        border = BorderStroke(1.dp, P.border)
    ) {
        BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            val aspect = dw.toFloat() / dh.toFloat()
            val safeH = maxHeight.value.coerceAtLeast(1f)
            val containerAspect = (maxWidth.value / safeH).coerceAtLeast(0.01f)
            val density = LocalDensity.current
            val latestOnTap by rememberUpdatedState(onTapDev)
            val thinStroke = remember(density) { Stroke(width = with(density) { 1.dp.toPx() }) }
            val selStroke = remember(density) { Stroke(width = with(density) { 2.5.dp.toPx() }) }

            Box(
                Modifier
                    .aspectRatio(aspect, matchHeightConstraintsFirst = containerAspect > aspect)
                    .fillMaxSize()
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
                        drawRect(
                            color = when {
                                n.isVisualOnly -> YOLO_DETECT_ORANGE
                                n.clickable || n.locatable -> AUTOJS_BOUNDS_GREEN
                                else -> AUTOJS_BOUNDS_GREEN_SOFT
                            },
                            topLeft = Offset(l, t),
                            size = Size(rw, rh),
                            style = thinStroke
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
                        fontSize = 10.sp,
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

@Composable
private fun SelectedNodeCard(
    sel: LayoutNode,
    hitStack: List<LayoutNode>,
    busy: Boolean,
    compact: Boolean = false,
    explainText: String = "",
    onSelect: (LayoutNode) -> Unit,
    onDismiss: () -> Unit,
    onClickNode: () -> Unit,
    onCopySelector: () -> Unit,
    onExplainNode: (() -> Unit)? = null,
    onRefresh: () -> Unit
) {
    StudioCard(
        accentBorder = P.accent.copy(alpha = 0.5f),
        contentPadding = PaddingValues(if (compact) 10.dp else 14.dp)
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
                        val chipTitle = "$tag ${candidate.label.take(10).ifBlank { candidate.shortClass }}"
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
                                modifier = Modifier
                                    .clickable { onSelect(candidate) }
                                    .padding(horizontal = 8.dp, vertical = 4.dp)
                            )
                        }
                    }
                }
                Box(
                    Modifier
                        .size(26.dp)
                        .clip(CircleShape)
                        .background(P.panelAlt)
                        .clickable(onClick = onDismiss),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Filled.Close, contentDescription = "收起", tint = P.textDim, modifier = Modifier.size(14.dp))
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
                sel.isVisualOnly -> Badge("视觉坐标", BadgeKind.RUN)
                sel.clickable -> Badge("可点击", BadgeKind.OK)
                sel.compassPath.isNotEmpty() -> Badge("父可点 ${sel.compassPath}", BadgeKind.RUN)
                sel.clickableDescendant -> Badge("子可点", BadgeKind.RUN)
                else -> Badge("坐标", BadgeKind.IDLE)
            }
            if (hitStack.size <= 1) {
                Box(
                    Modifier
                        .size(24.dp)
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
                .padding(horizontal = 8.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            if (sel.text.isNotBlank()) {
                Text("text: \"${sel.text}\"", fontSize = 10.5.sp, color = P.text, fontFamily = FontFamily.Monospace, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            if (sel.desc.isNotBlank()) {
                Text("desc: \"${sel.desc}\"", fontSize = 10.5.sp, color = P.text, fontFamily = FontFamily.Monospace, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            if (sel.id.isNotBlank()) {
                Text("id: ${sel.id}", fontSize = 10.sp, color = P.textDim, fontFamily = FontFamily.Monospace, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Text(
                "${sel.shortClass} · [${sel.left},${sel.top}][${sel.right},${sel.bottom}] · (${sel.centerX},${sel.centerY})",
                fontSize = 10.sp,
                color = P.textDim,
                fontFamily = FontFamily.Monospace,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        if (explainText.isNotBlank()) {
            Text(
                explainText,
                fontSize = 10.sp,
                color = if (explainText.contains("失败") || explainText.contains("命中 0")) P.warn else P.info,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }

        @OptIn(ExperimentalLayoutApi::class)
        FlowRow(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            val clickLabel = when {
                busy -> "执行中…"
                sel.isVisualOnly -> "按坐标点击并记步"
                else -> "点击并记步"
            }
            SmallButton(clickLabel, primary = true, enabled = !busy) { onClickNode() }
            SmallButton(if (sel.isVisualOnly) "复制坐标" else "复制选择器") { onCopySelector() }
            if (onExplainNode != null && sel.locatable && !sel.isVisualOnly) {
                SmallButton("排查", enabled = !busy) { onExplainNode() }
            }
            SmallButton("刷新", enabled = !busy) { onRefresh() }
        }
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
