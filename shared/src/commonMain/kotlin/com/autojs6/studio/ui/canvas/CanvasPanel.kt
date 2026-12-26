package com.autojs6.studio.ui.canvas

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddCircle
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Clear
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.zIndex
import com.autojs6.studio.step.RepeatedBlockPattern
import com.autojs6.studio.step.detectRepeatedBlockPatterns
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.autojs6.studio.catalog.BlockDef
import com.autojs6.studio.catalog.Catalog
import com.autojs6.studio.catalog.ParamDef
import com.autojs6.studio.catalog.ParamKind
import com.autojs6.studio.catalog.SelectOption
import com.autojs6.studio.model.Block
import com.autojs6.studio.model.ParamValue
import com.autojs6.studio.model.Project
import com.autojs6.studio.model.Scope
import com.autojs6.studio.picker.PickKind
import com.autojs6.studio.store.ProjectRepo
import com.autojs6.studio.ui.Palette as P
import com.autojs6.studio.ui.components.EmptyHint
import com.autojs6.studio.ui.components.EmptyStateCard
import com.autojs6.studio.ui.components.StudioCard
import com.autojs6.studio.ui.currentStudioStyle
import com.autojs6.studio.ui.fields.InlineField
import com.autojs6.studio.ui.panes.SmallButton

/** Blocks that can have a param picked from the device, and which kind of pick it is. */
private fun pickKindFor(block: Block, param: ParamDef): PickKind? {
    if (param.key == "value" && block.type in setOf("clickNode", "longClickNode", "setTextNode", "nodeTextVar", "existsVar", "scrollNode")) {
        return PickKind.SELECTOR
    }
    if (block.type == "coordClick" && (param.key == "x" || param.key == "y")) return PickKind.COORD
    if (block.type == "swipe" && param.key in setOf("x1", "y1", "x2", "y2")) return PickKind.SWIPE
    return null
}

@Composable
internal fun CanvasPanel(
    navigation: CanvasNavigation,
    repo: ProjectRepo,
    project: Project,
    selectedId: String?,
    onAdd: (String) -> Unit,
    onPick: (String, String, PickKind) -> Unit,
    onCommit: () -> Unit,
    modifier: Modifier = Modifier,
    onTemplates: () -> Unit = {},
    onShowPalette: () -> Unit = {},
    onShowGuide: () -> Unit = {},
    drag: PaletteDragState? = null,
    onExtractRepeated: ((RepeatedBlockPattern) -> Unit)? = null,
    /** 正在执行的积木（真机进度标记驱动），只做高亮，不改选中。 */
    runBlockId: String? = null,
    breakpoints: Set<String> = emptySet(),
    onToggleBreakpoint: ((String) -> Unit)? = null,
    onRunBlock: ((String, RunBlockAction) -> Unit)? = null,
    /** v1.2.0 多选：非 null 表示处于多选模式，点积木是"勾选"。 */
    multiSelected: Set<String> = emptySet(),
    onToggleMulti: ((String) -> Unit)? = null,
    onAskAiAboutBlock: ((Block) -> Unit)? = null
) {
    val scope = repo.currentScope
    val module = repo.currentModule()
    val body = when (scope) {
        is Scope.Module -> module?.children?.get("body").orEmpty()
        Scope.Root -> project.root.children["body"].orEmpty()
    }

    val style = currentStudioStyle
    val dotModifier = if (style.canvasDots) {
        val dotColor = style.canvasDotsColor
        Modifier.drawBehind {
            val step = 18.dp.toPx()
            val radius = 1.dp.toPx()
            var x = step
            while (x < size.width) {
                var y = step
                while (y < size.height) {
                    drawCircle(color = dotColor, radius = radius, center = Offset(x, y))
                    y += step
                }
                x += step
            }
        }
    } else Modifier

    val rootId = repo.scopeRootId()
    val repeatedBlocks = remember(body) { detectRepeatedBlockPatterns(body) }
    var dismissedRepeatedSig by remember(rootId) { mutableStateOf<String?>(null) }
    val activeRepeated = repeatedBlocks.firstOrNull { it.signature != dismissedRepeatedSig }
    if (drag != null) {
        DisposableEffect(drag, rootId) { onDispose { drag.unregisterContainer(rootId, "body") } }
    }
    val target = drag?.target
    val list = androidx.compose.foundation.lazy.rememberLazyListState()
    val headers = (if (module != null) 1 else 0) + (if (activeRepeated != null && onExtractRepeated != null) 1 else 0)
    navigation.ScrollToRequest(list, body, headers)
    // 画布的实际宽度：够宽时操作条常驻在参数右侧（见 BlockBody），放不下就退回「选中后底部展开」。
    val canvasDensity = LocalDensity.current
    var canvasWidth by remember { mutableStateOf(0.dp) }
    LazyColumn(
        modifier
            .onSizeChanged { canvasWidth = with(canvasDensity) { it.width.toDp() } }
            .then(if (drag != null) Modifier.onGloballyPositioned {
                drag.registerContainer(DropContainer(rootId, "body", body.size, it.boundsInRoot()))
            } else Modifier)
            .then(
                if (drag?.active == true && target?.parentId == rootId)
                    Modifier.border(1.5.dp, P.accent.copy(alpha = 0.5f), RoundedCornerShape(10.dp))
                else Modifier
            )
            .then(dotModifier),
        state = list,
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 84.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        if (module != null) {
            item(key = "module-header") {
                StudioCard(contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp)) {
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text("模块名", fontSize = 11.5.sp, color = P.textDim)
                        InlineField(
                            value = module.name,
                            onValueChange = { repo.updateModule(module.id, name = it); onCommit() },
                            placeholder = "模块名",
                            modifier = Modifier.weight(1f)
                        )
                        Text("参数", fontSize = 11.5.sp, color = P.textDim)
                        InlineField(
                            value = module.args,
                            onValueChange = { repo.updateModule(module.id, args = it); onCommit() },
                            placeholder = "如 pkg",
                            modifier = Modifier.width(105.dp)
                        )
                    }
                }
            }
        }
        if (activeRepeated != null && onExtractRepeated != null) {
            item(key = "repeated-blocks-banner") {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    color = P.accent.copy(alpha = 0.09f),
                    border = BorderStroke(1.dp, P.accent.copy(alpha = 0.45f))
                ) {
                    Column(
                        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 9.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            "🔁 监测到重复动作（出现 ${activeRepeated.occurrences.size} 次，可精简 ${activeRepeated.savedBlocks} 块积木）",
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = P.text
                        )
                        Text(
                            activeRepeated.previewSummary,
                            fontSize = 10.5.sp,
                            color = P.textDim,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            SmallButton("✨ 生成模块并替换", primary = true) {
                                onExtractRepeated(activeRepeated)
                            }
                            SmallButton("忽略") {
                                dismissedRepeatedSig = activeRepeated.signature
                            }
                        }
                    }
                }
            }
        }
        if (body.isEmpty()) {
            item(key = "empty-guide") {
                EmptyStateCard(
                    title = "画布还是空的",
                    subtitle = "添加积木开始拼装，或在「快速开始」新建三步练习项目。",
                    modifier = Modifier.fillMaxWidth()
                ) {
                    SmallButton("+ 添加积木", primary = true) { onShowPalette() }
                    SmallButton("浏览官方示例") { onTemplates() }
                    SmallButton("快速开始") { onShowGuide() }
                }
            }
        }
        items(count = body.size, key = { i -> body[i].id }) { i ->
            Column {
                DropLine(drag, rootId, "body", i)
                BlockCard(
                    navigation = navigation,
                    block = body[i],
                    repo = repo,
                    project = project,
                    selectedId = selectedId,
                    onPick = onPick,
                    onCommit = onCommit,
                    drag = drag,
                    onAskAiAboutBlock = onAskAiAboutBlock,
                    parentId = rootId,
                    slot = "body",
                    index = i,
                    runBlockId = runBlockId,
                    breakpoints = breakpoints,
                    onToggleBreakpoint = onToggleBreakpoint,
                    onRunBlock = onRunBlock,
                    multiSelected = multiSelected,
                    onToggleMulti = onToggleMulti,
                    inlineActions = canvasWidth >= INLINE_ACTIONS_MIN_WIDTH + 32.dp
                )
            }
        }
        item(key = "drop-tail") { DropLine(drag, rootId, "body", body.size) }
    }
}

/** 拖拽积木时的落地高亮指示线。 */
@Composable
private fun DropLine(drag: PaletteDragState?, parentId: String, slot: String, index: Int) {
    val t = drag?.target ?: return
    if (!drag.active || t.parentId != parentId || t.slot != slot || t.index != index) return
    Box(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp)
            .height(3.dp)
            .clip(RoundedCornerShape(999.dp))
            .background(P.accent)
    )
}

@Composable
private fun BlockCard(
    navigation: CanvasNavigation,
    block: Block,
    repo: ProjectRepo,
    project: Project,
    selectedId: String?,
    onPick: (String, String, PickKind) -> Unit,
    onCommit: () -> Unit,
    drag: PaletteDragState? = null,
    onAskAiAboutBlock: ((Block) -> Unit)? = null,
    parentId: String = "root",
    slot: String = "body",
    index: Int = 0,
    runBlockId: String? = null,
    breakpoints: Set<String> = emptySet(),
    onToggleBreakpoint: ((String) -> Unit)? = null,
    onRunBlock: ((String, RunBlockAction) -> Unit)? = null,
    multiSelected: Set<String> = emptySet(),
    onToggleMulti: ((String) -> Unit)? = null,
    /** 宽画布：操作条常驻在参数右侧，不要求先选中。 */
    inlineActions: Boolean = false
) {
    if (drag != null) {
        DisposableEffect(drag, block.id) { onDispose { drag.unregisterCard(block.id) } }
    }
    val def = Catalog.byType(block.type) ?: run {
        Text("未知积木：${block.type}", color = P.err, fontSize = 12.sp, modifier = Modifier.padding(8.dp))
        return
    }
    val accent = Color(Catalog.colorOf(def.cat))
    // 「调用模块」的 module 参数存的是模块 id：显示 id 等于没说，这里换成模块名。
    val moduleName = project.modules.firstOrNull { it.id == block.params["module"]?.asText() }?.name ?: "未选择模块"
    val title = if (block.type == "moduleCall") "调用模块 $moduleName" else Catalog.filledName(def, block.params)
    // 多选模式下"选中"等于"勾选"：不展开参数编辑，避免勾一批积木时被参数面板顶开。
    val checked = onToggleMulti != null && block.id in multiSelected
    val selected = onToggleMulti == null && selectedId == block.id
    val executing = runBlockId == block.id
    val isBreakpoint = block.id in breakpoints
    var isDragging by remember(block.id) { mutableStateOf(false) }
    var dragOffsetY by remember(block.id) { mutableStateOf(0f) }

    val cardShape = RoundedCornerShape(currentStudioStyle.shapeLg)
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .zIndex(if (isDragging) 10f else 0f)
            .graphicsLayer {
                // C1：被跳过的积木半透明显示
                alpha = if (block.disabled) 0.5f else 1f
                translationY = dragOffsetY
                if (isDragging) {
                    scaleX = 1.015f
                    scaleY = 1.015f
                }
            }
            .then(if (drag != null) Modifier.onGloballyPositioned {
                drag.registerCard(DropCard(block.id, parentId, slot, index, it.boundsInRoot()))
            } else Modifier),
        shape = cardShape,
        color = P.card,
        shadowElevation = when {
            isDragging -> 10.dp
            executing -> 6.dp
            selected -> 4.dp
            else -> 1.dp
        },
        border = BorderStroke(
            width = if (isDragging || selected || checked || executing) 2.dp else 1.dp,
            color = when {
                isDragging -> P.accent
                // 运行进度：绿色描边让"正在执行的那一块"在长脚本里一眼可见
                executing -> P.ok
                checked -> P.accent
                selected -> accent
                else -> P.borderSoft
            }
        )
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .animateContentSize(androidx.compose.animation.core.spring(stiffness = 500f, dampingRatio = 0.85f))
                .then(
                    when {
                        executing -> Modifier.background(P.ok.copy(alpha = 0.05f))
                        checked -> Modifier.background(P.accent.copy(alpha = 0.05f))
                        selected -> Modifier.background(accent.copy(alpha = 0.035f))
                        else -> Modifier
                    }
                )
                .clickable {
                    if (onToggleMulti != null) onToggleMulti(block.id) else repo.select(block.id)
                }
                .padding(horizontal = 13.dp, vertical = 11.dp)
        ) {
            // 标题行：干净清爽，长标题不再被右侧按钮挤断
            Row(
                Modifier.fillMaxWidth().then(navigation.headerModifier(block.id)),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(9.dp)
            ) {
                // 多选勾选框（只在多选模式出现）
                if (onToggleMulti != null) {
                    Box(
                        Modifier.size(16.dp).clip(RoundedCornerShape(4.dp))
                            .background(if (checked) P.accent else P.panelAlt)
                            .border(1.dp, if (checked) P.accent else P.border, RoundedCornerShape(4.dp)),
                        contentAlignment = Alignment.Center
                    ) {
                        if (checked) Text("✓", fontSize = 9.sp, color = P.onAccent)
                    }
                }
                // 步骤序号徽章（同层顺序 01、02…）
                Text(
                    (index + 1).toString().padStart(2, '0'),
                    fontSize = 10.5.sp,
                    fontWeight = FontWeight.Medium,
                    fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                    color = P.textDim.copy(alpha = 0.7f)
                )
                // 断点：红色实心点；执行中：绿色呼吸点（只提示，不占点击）
                if (isBreakpoint) {
                    Box(Modifier.size(8.dp).clip(CircleShape).background(P.err))
                }
                if (executing) {
                    val pulse = androidx.compose.animation.core.rememberInfiniteTransition(label = "runStep")
                    val dotAlpha by pulse.animateFloat(
                        0.3f, 1f,
                        androidx.compose.animation.core.infiniteRepeatable(
                            androidx.compose.animation.core.tween(700),
                            androidx.compose.animation.core.RepeatMode.Reverse
                        ),
                        label = "runStepDot"
                    )
                    Box(Modifier.size(8.dp).clip(CircleShape).background(P.ok.copy(alpha = dotAlpha)))
                }
                Box(
                    Modifier
                        .size(
                            width = if (selected) 5.dp else 4.dp,
                            height = if (selected) 20.dp else 17.dp
                        )
                        .clip(RoundedCornerShape(999.dp))
                        .background(accent)
                )
                Text(
                    title,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = P.text,
                    textDecoration = if (block.disabled) TextDecoration.LineThrough else null,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                if (def.slots.isNotEmpty()) FoldButton(navigation, repo, block)
                if (block.params["expr"]?.asText()?.isNotBlank() == true) {
                    Text(
                        "fx",
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = P.accent,
                        modifier = Modifier
                            .clip(RoundedCornerShape(5.dp))
                            .background(P.accent.copy(alpha = 0.12f))
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }
                // 按住即可直接上下拖动排序（无需干等长按，手势即时跟手反馈）
                val dragDensity = LocalDensity.current
                val stepPx = with(dragDensity) { 46.dp.toPx() }
                Box(
                    Modifier
                        .size(width = 36.dp, height = 34.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(
                            when {
                                isDragging -> P.accent.copy(alpha = 0.22f)
                                selected -> P.panelAlt
                                else -> P.codeBg.copy(alpha = 0.55f)
                            }
                        )
                        .pointerInput(block.id, stepPx) {
                            var accY = 0f
                            var shifted = false
                            detectVerticalDragGestures(
                                onDragStart = {
                                    isDragging = true
                                    dragOffsetY = 0f
                                    accY = 0f
                                    shifted = false
                                },
                                onDragEnd = {
                                    isDragging = false
                                    dragOffsetY = 0f
                                    if (shifted) onCommit()
                                    accY = 0f
                                    shifted = false
                                },
                                onDragCancel = {
                                    isDragging = false
                                    dragOffsetY = 0f
                                    if (shifted) onCommit()
                                    accY = 0f
                                    shifted = false
                                },
                                onVerticalDrag = { change, dragAmount ->
                                    change.consume()
                                    accY += dragAmount
                                    dragOffsetY = accY.coerceIn(-stepPx * 0.7f, stepPx * 0.7f)
                                    while (accY >= stepPx) {
                                        if (!shifted) repo.snapshot("调整顺序")
                                        if (repo.shiftBlock(block.id, 1, snapshot = false, saveNow = false)) {
                                            shifted = true
                                            accY -= stepPx
                                            dragOffsetY = accY.coerceIn(-stepPx * 0.7f, stepPx * 0.7f)
                                        } else {
                                            accY = stepPx * 0.4f
                                            break
                                        }
                                    }
                                    while (accY <= -stepPx) {
                                        if (!shifted) repo.snapshot("调整顺序")
                                        if (repo.shiftBlock(block.id, -1, snapshot = false, saveNow = false)) {
                                            shifted = true
                                            accY += stepPx
                                            dragOffsetY = accY.coerceIn(-stepPx * 0.7f, stepPx * 0.7f)
                                        } else {
                                            accY = -stepPx * 0.4f
                                            break
                                        }
                                    }
                                }
                            )
                        },
                    contentAlignment = Alignment.Center
                ) {
                    DragDotsGlyph(color = if (isDragging) P.accent else P.textDim.copy(alpha = if (selected) 0.9f else 0.6f))
                }
            }

            val summaryChips = remember(block.params, def.type, project.modules) { blockSummaryChips(block, def, moduleName) }
            // 多选模式下不显示操作条：那时点积木是勾选，别让按钮抢点击。
            val bar: (@Composable () -> Unit)? =
                if (inlineActions && onToggleMulti == null) ({
                    BlockActionBar(block, repo, onCommit, block.id in breakpoints, onToggleBreakpoint, onRunBlock, onAskAiAboutBlock, quiet = !selected)
                }) else null
            if (def.params.isNotEmpty() || bar != null) {
                BlockBody(selected, actions = bar, params = { ParamRow(block, def.params, repo, onPick, onCommit) }) {
                    if (summaryChips.isNotEmpty()) BlockSummaryRow(summaryChips, accent = accent)
                }
            }

            if (!navigation.isFolded(block.id)) def.slots.forEach { slotDef ->
                val kids = block.children[slotDef.key].orEmpty()
                if (drag != null) {
                    DisposableEffect(drag, block.id, slotDef.key) {
                        onDispose { drag.unregisterContainer(block.id, slotDef.key) }
                    }
                }
                val hot = drag?.active == true && drag.target?.parentId == block.id && drag.target?.slot == slotDef.key
                Column(
                    Modifier
                        .fillMaxWidth()
                        .padding(start = 10.dp, top = 8.dp)
                        .then(if (drag != null) Modifier.onGloballyPositioned {
                            drag.registerContainer(DropContainer(block.id, slotDef.key, kids.size, it.boundsInRoot()))
                        } else Modifier)
                        .clip(RoundedCornerShape(10.dp))
                        // 缩进引导线：左侧 2dp 分类色 + 极淡底色，取代灰框套灰框
                        .background(accent.copy(alpha = 0.03f))
                        .drawBehind {
                            drawRect(accent.copy(alpha = 0.55f), size = androidx.compose.ui.geometry.Size(2.dp.toPx(), size.height))
                        }
                        .then(if (hot) Modifier.border(1.5.dp, P.accent, RoundedCornerShape(10.dp)) else Modifier)
                        .padding(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(slotDef.label, fontSize = 11.sp, fontWeight = FontWeight.Medium, color = P.textDim)
                    if (kids.isEmpty() && !hot) {
                        Text(
                            "暂无子积木（可拖入此处）",
                            fontSize = 11.sp,
                            color = P.textDim.copy(alpha = 0.65f),
                            modifier = Modifier.padding(vertical = 2.dp)
                        )
                    }
                    kids.forEachIndexed { k, kid ->
                        DropLine(drag, block.id, slotDef.key, k)
                        BlockCard(
                            navigation, kid, repo, project, selectedId, onPick, onCommit, drag,
                            onAskAiAboutBlock, block.id, slotDef.key, k,
                            runBlockId, breakpoints, onToggleBreakpoint, onRunBlock,
                            multiSelected, onToggleMulti, inlineActions
                        )
                    }
                    DropLine(drag, block.id, slotDef.key, kids.size)
                }
            }

            // 窄画布：选中时在底部展开操作条
            if (selected && !inlineActions) {
                BlockFooterBar(block, repo, onCommit, block.id in breakpoints, onToggleBreakpoint, onRunBlock, onAskAiAboutBlock)
            }
        }
    }
}

/** 6 点拖拽手柄图标（用纯几何点绘制，跨平台对齐完全一致）。 */
@Composable
private fun DragDotsGlyph(color: Color) {
    Column(verticalArrangement = Arrangement.spacedBy(2.5.dp)) {
        repeat(3) {
            Row(horizontalArrangement = Arrangement.spacedBy(2.5.dp)) {
                repeat(2) { Box(Modifier.size(2.5.dp).clip(CircleShape).background(color)) }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ParamRow(
    block: Block,
    params: List<ParamDef>,
    repo: ProjectRepo,
    onPick: (String, String, PickKind) -> Unit,
    onCommit: () -> Unit
) {
    FlowRow(
        Modifier.fillMaxWidth().padding(start = 13.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        params.forEach { param ->
            val value = block.params[param.key]?.takeUnless { it.isBlank() } ?: param.default
            if (block.type == "comment" && param.key == "text") {
                CommentParamField(block, param, value, repo, onCommit)
                return@forEach
            }
            if (param.kind == ParamKind.CODE) {
                CodeParamField(block, param, value, repo, onCommit)
                return@forEach
            }
            // 参数下面跟一行人话说明：内容在 ParamHint（独立文件），文案在 Friendly.paramHint。
            Column(Modifier.align(Alignment.CenterVertically)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (param.kind == ParamKind.CHECKBOX) {
                        CheckChip(param.label, value.asBool()) {
                            repo.updateParam(block.id, param.key, ParamValue.of(it))
                            onCommit()
                        }
                    } else {
                        Text(
                            param.label,
                            fontSize = 11.5.sp,
                            color = P.textDim,
                            maxLines = 1,
                            softWrap = false
                        )
                        when (param.kind) {
                            ParamKind.SELECT -> SelectField(block, param, value, repo, onCommit)
                            ParamKind.NUMBER -> NumberField(block, param, value, repo, onCommit)
                            ParamKind.EXPR -> InlineField(
                                value = value.asText(),
                                onValueChange = { repo.updateParam(block.id, param.key, ParamValue.Text(it)); onCommit() },
                                placeholder = param.label,
                                mono = true,
                                modifier = Modifier.widthIn(min = 96.dp, max = 260.dp),
                                onEditingFinished = { repo.endParamEdit() }
                            )
                            else -> InlineField(
                                value = value.asText(),
                                onValueChange = { repo.updateParam(block.id, param.key, ParamValue.Text(it)); onCommit() },
                                placeholder = param.label,
                                modifier = Modifier.widthIn(min = 80.dp, max = 210.dp),
                                onEditingFinished = { repo.endParamEdit() }
                            )
                        }
                        val pick = pickKindFor(block, param)
                        if (pick != null) {
                            Row(
                                Modifier
                                    .clip(RoundedCornerShape(7.dp))
                                    .background(P.accent.copy(alpha = 0.10f))
                                    .clickable { onPick(block.id, param.key, pick) }
                                    .padding(horizontal = 7.dp, vertical = 5.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(3.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Search,
                                    contentDescription = "从真机拾取",
                                    tint = P.accent,
                                    modifier = Modifier.size(13.dp)
                                )
                                Text("拾取", fontSize = 10.5.sp, fontWeight = FontWeight.Medium, color = P.accent)
                            }
                        }
                    }
                }
                ParamHint(block, param)
            }
        }
    }
}

@Composable
private fun NumberField(block: Block, param: ParamDef, value: ParamValue, repo: ProjectRepo, onCommit: () -> Unit) {
    var text by remember(block.id, param.key) { mutableStateOf(value.asText()) }
    val modelText = value.asText()
    // 外部改值（撤销 / 拾取器回写）时同步输入框；放在副作用里，避免组合期写状态。
    // 用户自己的输入（"12.50" 与模型 12.5 数值相等）不会被“规整”掉。
    LaunchedEffect(modelText) {
        val typed = text.toDoubleOrNull() ?: return@LaunchedEffect
        if (typed != value.asNumber(Double.NaN)) text = modelText
    }
    InlineField(
        value = text,
        onValueChange = { raw ->
            val cleaned = raw.filter { it.isDigit() || it == '.' || it == '-' }
            text = cleaned
            val n = cleaned.toDoubleOrNull()
            if (n != null && n.isFinite()) {
                repo.updateParam(block.id, param.key, ParamValue.Num(n))
                onCommit()
            }
        },
        placeholder = param.label,
        mono = true,
        modifier = Modifier.width(84.dp),
        onEditingFinished = { repo.endParamEdit() }
    )
}

/**
 * 多行代码参数：超过 8 行时默认折叠到紧凑预览高度（6 行），支持一键展开完整编辑，
 * 避免导入的长脚本积木直接霸占整屏画布。
 */
@Composable
private fun CodeParamField(
    block: Block,
    param: ParamDef,
    value: ParamValue,
    repo: ProjectRepo,
    onCommit: () -> Unit
) {
    val lines = value.asText().lines().size
    val canFold = lines > 8
    var expanded by remember(block.id, param.key) { mutableStateOf(false) }

    Column(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(param.label, fontSize = 11.sp, fontWeight = FontWeight.Medium, color = P.textDim)
            Text("$lines 行", fontSize = 10.5.sp, color = P.textDim.copy(alpha = 0.75f))
            Spacer(Modifier.weight(1f))
            if (canFold) {
                Text(
                    if (expanded) "收起预览" else "展开全部 ($lines 行)",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                    color = P.accent,
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .clickable { expanded = !expanded }
                        .padding(horizontal = 6.dp, vertical = 2.dp)
                )
            }
        }
        Spacer(Modifier.height(4.dp))
        InlineField(
            value = value.asText(),
            onValueChange = { repo.updateParam(block.id, param.key, ParamValue.Text(it)); onCommit() },
            placeholder = param.label,
            mono = true,
            singleLine = false,
            minLines = if (expanded) lines.coerceIn(6, 16) else lines.coerceIn(2, 6),
            maxLines = if (expanded) 40 else 6,
            modifier = Modifier.fillMaxWidth()
        )
    }
}

@Composable
private fun SelectField(block: Block, param: ParamDef, value: ParamValue, repo: ProjectRepo, onCommit: () -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    val options = if (block.type == "moduleCall" && param.key == "module") {
        listOf(SelectOption("", "选择模块")) +
            repo.current.modules.map { SelectOption(it.id, it.name) }
    } else param.options

    val currentLabel = options.firstOrNull { it.value == value.asText() }?.label ?: value.asText()

    Box {
        Row(
            Modifier
                .clip(RoundedCornerShape(8.dp))
                .background(P.codeBg)
                .border(1.dp, P.border, RoundedCornerShape(8.dp))
                .clickable { expanded = true }
                .padding(horizontal = 9.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(currentLabel, fontSize = 12.sp, color = P.text, maxLines = 1)
            Icon(
                imageVector = Icons.Filled.KeyboardArrowDown,
                contentDescription = null,
                tint = P.textDim,
                modifier = Modifier.size(15.dp)
            )
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            options.forEach { opt ->
                DropdownMenuItem(
                    text = { Text(opt.label, fontSize = 12.sp) },
                    onClick = {
                        expanded = false
                        repo.updateParam(block.id, param.key, ParamValue.Text(opt.value), snapshot = true)
                        repo.endParamEdit()
                        onCommit()
                    }
                )
            }
        }
    }
}

@Composable
private fun CheckChip(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(if (checked) P.accent.copy(alpha = 0.12f) else P.panelAlt)
            .border(1.dp, if (checked) P.accent.copy(alpha = 0.45f) else P.borderSoft, RoundedCornerShape(8.dp))
            .clickable { onChange(!checked) }
            .padding(horizontal = 9.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        Box(
            Modifier
                .size(12.dp)
                .clip(CircleShape)
                .background(if (checked) P.accent else P.border)
        )
        Text(
            label,
            fontSize = 11.5.sp,
            fontWeight = if (checked) FontWeight.SemiBold else FontWeight.Normal,
            color = if (checked) P.accent else P.textDim
        )
    }
}

@Composable
private fun CommentParamField(
    block: Block,
    param: ParamDef,
    value: ParamValue,
    repo: ProjectRepo,
    onCommit: () -> Unit
) {
    var expanded by remember(block.id) { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().padding(top = 2.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("注释内容", fontSize = 11.sp, color = P.textDim, modifier = Modifier.weight(1f))
            Text(
                if (expanded) "收起" else "展开",
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
                color = P.accent,
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .clickable { expanded = !expanded }
                    .padding(horizontal = 6.dp, vertical = 2.dp)
            )
        }
        Spacer(Modifier.height(4.dp))
        InlineField(
            value = value.asText(),
            onValueChange = { repo.updateParam(block.id, param.key, ParamValue.Text(it)); onCommit() },
            placeholder = "写点备注说明…",
            singleLine = false,
            minLines = if (expanded) 8 else 3,
            maxLines = if (expanded) 24 else 6,
            modifier = Modifier.fillMaxWidth(),
            onEditingFinished = { repo.endParamEdit() }
        )
    }
}

internal fun formatDurationMs(ms: Double): String {
    if (!ms.isFinite() || ms <= 0.0) return "0ms"
    if (ms < 1000.0) return "${ms.toLong()}ms"
    val tenths = kotlin.math.round(ms / 100.0).toLong()
    val whole = tenths / 10
    val frac = tenths % 10
    return if (frac == 0L) "${whole}s" else "${whole}.${frac}s"
}

private fun selectorByLabel(by: String): String = when (by) {
    "text" -> "按文字"
    "desc" -> "按描述"
    "content" -> "按文本或描述"
    "id" -> "按ID"
    "textContains" -> "文字包含"
    "textMatch" -> "文字正则"
    "textMatches" -> "文字匹配"
    "descContains" -> "描述包含"
    "descMatch" -> "描述正则"
    "descMatches" -> "描述匹配"
    "contentContains" -> "文本或描述包含"
    "contentMatch" -> "文本或描述正则"
    "contentMatches" -> "文本或描述匹配"
    "idContains" -> "ID包含"
    "idMatch" -> "ID正则"
    "idMatches" -> "ID匹配"
    "className" -> "按类名"
    "classNameContains" -> "类名包含"
    "classNameMatch" -> "类名正则"
    "classNameMatches" -> "类名匹配"
    else -> by
}

private fun paramVal(block: Block, def: BlockDef, key: String): ParamValue =
    block.params[key]?.takeUnless { it.isBlank() }
        ?: def.params.firstOrNull { it.key == key }?.default
        ?: ParamValue.Text("")

private fun selectOptionLabel(def: BlockDef, key: String, raw: String): String =
    def.params.firstOrNull { it.key == key }?.options?.firstOrNull { it.value == raw }?.label ?: raw

/** 将积木参数转为不懂代码的用户也能看懂的中文人话摘要标签。 */
internal fun formatBlockSummary(block: Block, def: BlockDef): List<String> {
    if (def.params.isEmpty()) return emptyList()
    fun str(key: String) = paramVal(block, def, key).asText().trim()
    fun num(key: String) = paramVal(block, def, key).asNumber(0.0)

    return when (block.type) {
        "clickNode" -> buildList {
            val v = str("value")
            val expr = str("expr")
            val by = str("by")
            val compass = str("compass")
            if (expr.isNotEmpty() && v.isEmpty()) {
                add("点自定义控件" + if (compass.isNotEmpty()) " ↑$compass" else "")
            } else {
                val target = shortSummaryText(v.ifEmpty { "未填写" })
                val compassSuffix = if (compass.isNotEmpty()) " ↑$compass" else ""
                add("点「$target」$compassSuffix")
                if (by.isNotEmpty() && by != "text") add(selectorByLabel(by))
            }
            val timeout = num("timeout")
            if (timeout > 0 && timeout != 3000.0) add("超时 ${formatDurationMs(timeout)}")
        }
        "longClickNode" -> buildList {
            val v = shortSummaryText(str("value").ifEmpty { "未填写" })
            add("长按「$v」")
            val by = str("by")
            if (by.isNotEmpty() && by != "text") add(selectorByLabel(by))
        }
        "setTextNode" -> listOf(
            "向「${shortSummaryText(str("value").ifEmpty { "输入框" })}」输入「${shortSummaryText(str("text"))}」"
        )
        "waitText" -> buildList {
            add("等「${shortSummaryText(str("value").ifEmpty { "控件" })}」出现")
            val t = num("timeout")
            if (t > 0) add("最多 ${formatDurationMs(t)}")
        }
        "nodeTextVar" -> listOf("读「${shortSummaryText(str("value"))}」文字 → ${str("var").ifEmpty { "t" }}")
        "existsVar" -> listOf("查「${shortSummaryText(str("value"))}」是否存在 → ${str("var").ifEmpty { "ok" }}")
        "scrollNode" -> buildList {
            add(if (str("dir") == "backward") "向上/后滚动" else "向下/前滚动")
            val times = num("times").toLong()
            if (times > 1) add("${times} 次")
        }
        "sleep" -> listOf("等 ${formatDurationMs(num("ms"))}")
        "keepScreenOn" -> listOf("常亮 ${formatDurationMs(num("ms"))}")
        "vibrate" -> listOf("震动 ${formatDurationMs(num("ms"))}")
        "coordClick" -> listOf("点坐标 (${num("x").toLong()}, ${num("y").toLong()})")
        "swipe" -> buildList {
            add("(${num("x1").toLong()},${num("y1").toLong()}) → (${num("x2").toLong()},${num("y2").toLong()})")
            val dur = num("dur")
            if (dur > 0) add("耗时 ${formatDurationMs(dur)}")
        }
        "launchPackage" -> buildList {
            add("打开 ${shortSummaryText(str("pkg"), 22)}")
            val wait = num("wait")
            if (wait > 0) add("等 ${formatDurationMs(wait)}")
        }
        "killApp" -> listOf("关闭 ${shortSummaryText(str("pkg"), 22)}")
        "waitForPackage" -> listOf(
            "等应用 ${shortSummaryText(str("pkg"), 20)}",
            "最多 ${formatDurationMs(num("timeout"))}"
        )
        "openUrl" -> listOf("打开 ${shortSummaryText(str("url"), 24)}")
        "toast" -> listOf("提示「${shortSummaryText(str("text"))}」")
        "log" -> listOf("记录「${shortSummaryText(str("text"))}」")
        "comment" -> listOf(shortSummaryText(str("text").ifEmpty { "备注" }, 30))
        "forRange" -> listOf("重复 ${num("n").toLong()} 次")
        "retry" -> listOf("失败重试 ${num("times").toLong()} 次", "间隔 ${formatDurationMs(num("delay"))}")
        "whileGuard" -> listOf("最多循环 ${num("max").toLong()} 轮")
        "flowWhenPresent" -> listOf("出现「${shortSummaryText(str("value"))}」时执行")
        "flowRepeatUntil" -> listOf(
            "重复直到出现「${shortSummaryText(str("value"))}」",
            "最多 ${num("max").toLong()} 轮"
        )
        "if" -> listOf("条件：${shortSummaryText(str("cond"), 24)}")
        "varSet", "varAssign" -> listOf("${str("name").ifEmpty { "v" }} = ${shortSummaryText(str("expr"), 20)}")
        "funcDef", "funcCall" -> listOf("${str("name").ifEmpty { "fn" }}(${shortSummaryText(str("args"), 16)})")
        "pressKey" -> listOf("按「${selectOptionLabel(def, "key", str("key"))}」键")
        "ocrSelect" -> listOf("${selectOptionLabel(def, "engine", str("engine"))} → ${str("var").ifEmpty { "ocrTxt" }}")
        else -> def.params.mapNotNull { param ->
            val v = paramVal(block, def, param.key)
            val txt = v.asText().trim()
            when (param.kind) {
                ParamKind.CHECKBOX -> if (v.asBool()) param.label else null
                ParamKind.CODE -> if (txt.isNotEmpty()) "${param.label} · ${txt.lines().size} 行" else null
                ParamKind.SELECT -> {
                    val opt = selectOptionLabel(def, param.key, txt)
                    if (opt.isNotEmpty()) "${param.label}：$opt" else null
                }
                ParamKind.NUMBER -> {
                    val isTime = param.key in setOf("ms", "timeout", "delay", "wait", "dur", "gapMs") ||
                        param.label.contains("毫秒") || param.label.contains("超时") ||
                        param.label.contains("时长") || param.label.contains("间隔")
                    if (isTime) "${param.label} ${formatDurationMs(v.asNumber(0.0))}"
                    else "${param.label} ${txt}"
                }
                else -> if (txt.isNotEmpty()) "${param.label}：${shortSummaryText(txt)}" else null
            }
        }.take(3)
    }
}
