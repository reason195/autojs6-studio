package com.autojs6.studio.ui.canvas

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.autojs6.studio.catalog.Catalog
import com.autojs6.studio.catalog.Friendly
import com.autojs6.studio.catalog.ParamDef
import com.autojs6.studio.catalog.ParamKind
import com.autojs6.studio.catalog.SelectOption
import com.autojs6.studio.model.Block
import com.autojs6.studio.model.ParamValue
import com.autojs6.studio.model.Project
import com.autojs6.studio.model.Scope
import com.autojs6.studio.picker.PickKind
import com.autojs6.studio.store.ProjectRepo
import com.autojs6.studio.ui.EmptyCanvasGuide
import com.autojs6.studio.ui.Palette as P
import com.autojs6.studio.ui.components.Divider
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
fun CanvasPanel(
    repo: ProjectRepo,
    project: Project,
    selectedId: String?,
    onAdd: (String) -> Unit,
    onPick: (String, String, PickKind) -> Unit,
    onCommit: () -> Unit,
    modifier: Modifier = Modifier,
    beginner: Boolean = false,
    onTemplates: () -> Unit = {},
    onShowPalette: () -> Unit = {},
    onShowGuide: () -> Unit = {},
    drag: PaletteDragState? = null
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
    if (drag != null) {
        DisposableEffect(drag, rootId) { onDispose { drag.unregisterContainer(rootId, "body") } }
    }
    val target = drag?.target
    LazyColumn(
        modifier
            .then(if (drag != null) Modifier.onGloballyPositioned {
                drag.registerContainer(DropContainer(rootId, "body", body.size, it.boundsInRoot()))
            } else Modifier)
            .then(
                if (drag?.active == true && target?.parentId == rootId)
                    Modifier.border(1.5.dp, P.accent.copy(alpha = 0.5f), RoundedCornerShape(10.dp))
                else Modifier
            )
            .then(dotModifier),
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
        if (body.isEmpty()) {
            item(key = "empty-guide") {
                if (beginner) {
                    EmptyCanvasGuide(
                        onTemplates = onTemplates,
                        onShowPalette = onShowPalette,
                        onShowGuide = onShowGuide,
                        modifier = Modifier.fillMaxWidth()
                    )
                } else {
                    EmptyStateCard(
                        title = "画布还是空的",
                        subtitle = "从左侧或下方添加积木自由拼装，也可以套用现成模板快速开始。",
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        SmallButton("+ 添加积木", primary = true) { onShowPalette() }
                        SmallButton("浏览模板库") { onTemplates() }
                        SmallButton("快速开始") { onShowGuide() }
                    }
                }
            }
        }
        items(count = body.size, key = { i -> body[i].id }) { i ->
            Column {
                DropLine(drag, rootId, "body", i)
                BlockCard(
                    block = body[i],
                    repo = repo,
                    project = project,
                    selectedId = selectedId,
                    onPick = onPick,
                    onCommit = onCommit,
                    beginner = beginner,
                    drag = drag,
                    parentId = rootId,
                    slot = "body",
                    index = i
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
    block: Block,
    repo: ProjectRepo,
    project: Project,
    selectedId: String?,
    onPick: (String, String, PickKind) -> Unit,
    onCommit: () -> Unit,
    beginner: Boolean = false,
    drag: PaletteDragState? = null,
    parentId: String = "root",
    slot: String = "body",
    index: Int = 0
) {
    if (drag != null) {
        DisposableEffect(drag, block.id) { onDispose { drag.unregisterCard(block.id) } }
    }
    val def = Catalog.byType(block.type) ?: run {
        Text("未知积木：${block.type}", color = P.err, fontSize = 12.sp, modifier = Modifier.padding(8.dp))
        return
    }
    val accent = Color(Catalog.colorOf(def.cat))
    val selected = selectedId == block.id

    val cardShape = RoundedCornerShape(currentStudioStyle.shapeLg)
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (drag != null) Modifier.onGloballyPositioned {
                drag.registerCard(DropCard(block.id, parentId, slot, index, it.boundsInRoot()))
            } else Modifier),
        shape = cardShape,
        color = P.card,
        shadowElevation = if (selected) 4.dp else 1.dp,
        border = BorderStroke(
            width = if (selected) 2.dp else 1.dp,
            color = if (selected) accent else P.borderSoft
        )
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .then(if (selected) Modifier.background(accent.copy(alpha = 0.035f)) else Modifier)
                .clickable { repo.select(block.id) }
                .padding(horizontal = 13.dp, vertical = 11.dp)
        ) {
            // 标题行：干净清爽，长标题不再被右侧按钮挤断
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(9.dp)
            ) {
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
                    Catalog.filledName(def, block.params),
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = P.text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                if (block.params["expr"]?.asText()?.isNotBlank() == true) {
                    Text(
                        "fx",
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = P.accent,
                        modifier = Modifier
                            .clip(RoundedCornerShape(5.dp))
                            .background(P.accent.copy(alpha = 0.12f))
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }
                // 长按拖拽排序手柄（低调克制，不喧宾夺主）
                val dragDensity = LocalDensity.current
                val stepPx = with(dragDensity) { 40.dp.toPx() }
                Box(
                    Modifier
                        .size(28.dp)
                        .clip(RoundedCornerShape(7.dp))
                        .background(if (selected) P.panelAlt else Color.Transparent)
                        .pointerInput(block.id, stepPx) {
                            var accY = 0f
                            var shifted = false
                            detectDragGesturesAfterLongPress(
                                onDragStart = { accY = 0f; shifted = false },
                                onDragEnd = { if (shifted) onCommit(); accY = 0f; shifted = false },
                                onDragCancel = { if (shifted) onCommit(); accY = 0f; shifted = false },
                                onDrag = { change, dragAmount ->
                                    change.consume()
                                    accY += dragAmount.y
                                    if (accY >= stepPx) {
                                        if (!shifted) repo.snapshot("调整顺序")
                                        if (repo.shiftBlock(block.id, 1, snapshot = false, saveNow = false)) {
                                            shifted = true
                                        }
                                        accY -= stepPx
                                    } else if (accY <= -stepPx) {
                                        if (!shifted) repo.snapshot("调整顺序")
                                        if (repo.shiftBlock(block.id, -1, snapshot = false, saveNow = false)) {
                                            shifted = true
                                        }
                                        accY += stepPx
                                    }
                                }
                            )
                        },
                    contentAlignment = Alignment.Center
                ) {
                    DragDotsGlyph(color = P.textDim.copy(alpha = if (selected) 0.85f else 0.45f))
                }
            }

            if (beginner) {
                val hint = Friendly.describe(block.type)
                if (hint.isNotEmpty()) {
                    Text(
                        hint,
                        fontSize = 11.sp,
                        color = P.textDim,
                        lineHeight = 16.sp,
                        modifier = Modifier.padding(start = 13.dp, top = 4.dp)
                    )
                }
            }

            if (def.params.isNotEmpty()) {
                Spacer(Modifier.height(9.dp))
                ParamRow(block, def.params, repo, onPick, onCommit, beginner = beginner)
            }

            def.slots.forEach { slotDef ->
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
                        .background(P.bg.copy(alpha = 0.65f))
                        .border(
                            width = if (hot) 1.5.dp else 1.dp,
                            color = if (hot) P.accent else P.borderSoft,
                            shape = RoundedCornerShape(10.dp)
                        )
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
                        BlockCard(kid, repo, project, selectedId, onPick, onCommit, beginner, drag, block.id, slotDef.key, k)
                    }
                    DropLine(drag, block.id, slotDef.key, kids.size)
                }
            }

            // 选中时在底部展开清晰易点的操作条：不挤标题、手指点着也不误触
            if (selected) {
                Spacer(Modifier.height(10.dp))
                Divider()
                Spacer(Modifier.height(6.dp))
                BlockActionBar(block, repo, onCommit)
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
                Box(Modifier.size(2.5.dp).clip(CircleShape).background(color))
                Box(Modifier.size(2.5.dp).clip(CircleShape).background(color))
            }
        }
    }
}

/** 选中积木后底部展开的清晰操作栏。 */
@Composable
private fun BlockActionBar(block: Block, repo: ProjectRepo, onCommit: () -> Unit) {
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        ActionPill(Icons.Filled.KeyboardArrowUp, "上移") { repo.shiftBlock(block.id, -1); onCommit() }
        ActionPill(Icons.Filled.KeyboardArrowDown, "下移") { repo.shiftBlock(block.id, 1); onCommit() }
        ActionPill(Icons.Filled.AddCircle, "复制") { repo.duplicateBlock(block.id); onCommit() }
        Spacer(Modifier.weight(1f))
        ActionPill(Icons.Filled.Delete, "删除", danger = true) { repo.removeBlock(block.id); onCommit() }
    }
}

@Composable
private fun ActionPill(icon: ImageVector, label: String, danger: Boolean = false, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val tint = if (danger) P.err else P.textDim
    Row(
        Modifier
            .clip(RoundedCornerShape(7.dp))
            .background(
                when {
                    pressed -> tint.copy(alpha = 0.14f)
                    danger -> P.err.copy(alpha = 0.06f)
                    else -> P.panelAlt
                }
            )
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .padding(horizontal = 9.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Icon(icon, contentDescription = label, tint = tint, modifier = Modifier.size(14.dp))
        Text(label, fontSize = 11.sp, fontWeight = FontWeight.Medium, color = tint)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ParamRow(
    block: Block,
    params: List<ParamDef>,
    repo: ProjectRepo,
    onPick: (String, String, PickKind) -> Unit,
    onCommit: () -> Unit,
    beginner: Boolean = false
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
            Row(
                modifier = Modifier.align(Alignment.CenterVertically),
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
                        if (beginner) {
                            Friendly.paramHint(block.type, param.key).ifEmpty { param.label }
                        } else param.label,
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
        }
    }
}

@Composable
private fun NumberField(block: Block, param: ParamDef, value: ParamValue, repo: ProjectRepo, onCommit: () -> Unit) {
    var text by remember(block.id, param.key) { mutableStateOf(value.asText()) }
    val modelText = value.asText()
    if (text.toDoubleOrNull() != value.asNumber(Double.NaN) && text.toDoubleOrNull() != null) text = modelText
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
