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

// 布局范围选中节点卡片与图片解码缓存（从 LayoutBoundsView.kt 拆出）。

@Composable
internal fun SelectedNodeCard(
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
internal fun CompactChipButton(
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
