@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.autojs6.studio.ui.panes

import com.autojs6.studio.ui.verifyStepAnchor

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.foundation.layout.size
import androidx.compose.ui.graphics.Color
import com.autojs6.studio.ui.components.Divider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.autojs6.studio.platform.BackHandler
import com.autojs6.studio.step.NodeTapStep
import com.autojs6.studio.step.RepeatedStepPattern
import com.autojs6.studio.step.SavedAnchorOption
import com.autojs6.studio.step.buildFallbackAnchorOptions
import com.autojs6.studio.step.detectRepeatedStepPatterns
import com.autojs6.studio.ui.*
import com.autojs6.studio.ui.components.LayoutBoundsInspector
import com.autojs6.studio.ui.components.SectionTabs
import com.autojs6.studio.ui.fields.InlineField
import com.autojs6.studio.ui.fields.SearchField
import com.autojs6.studio.ui.Palette as P
import androidx.compose.foundation.layout.ColumnScope

// 分步搭建阶段 5：步骤审查、锚点选项与生成（从 StepGuidePane.kt 拆出）。

/** 阶段 5：审查已录步骤与生成。步骤行直接进入 LazyColumn，避免嵌套滚动。 */
internal fun LazyListScope.stageReview(
    state: StudioState,
    selectedStepId: String?,
    onSelectStep: (String) -> Unit,
    repeatedPattern: RepeatedStepPattern? = null,
    onDismissRepeated: (String) -> Unit = {}
) {
    item(key = "review-header") {
        StageSectionCard {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        "⑤ 已录步骤（共 ${state.stepEntries.size} 步）",
                        fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = P.text
                    )
                    val target = state.stepTargetApp.ifBlank { state.stepTargetPkg }
                    Text(
                        if (target.isNotBlank()) "目标：$target · 按住右侧 ⋮⋮ 可拖动排序，点卡片可后插动作/积木/模块"
                        else "按住右侧 ⋮⋮ 可拖动排序，点击卡片可换锚点或后插动作/积木/模块",
                        fontSize = 10.5.sp, color = P.textDim, maxLines = 1, overflow = TextOverflow.Ellipsis
                    )
                }
            }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                StepImportMenuButton(state, label = "导入 ▾")
                if (state.stepEntries.isNotEmpty()) {
                    SmallButton("撤销一步") { state.stepperUndoLast() }
                    SmallButton("清空步骤") { state.stepperClear() }
                }
            }
            if (repeatedPattern != null) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(10.dp),
                    color = P.accent.copy(alpha = 0.09f),
                    border = BorderStroke(1.dp, P.accent.copy(alpha = 0.45f))
                ) {
                    Column(
                        Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Text(
                            "监测到重复动作（出现 ${repeatedPattern.occurrences.size} 次，可精简 ${repeatedPattern.savedSteps} 步）",
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = P.text
                        )
                        Text(
                            repeatedPattern.previewSummary,
                            fontSize = 10.5.sp,
                            color = P.textDim,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            SmallButton("生成模块并替换", primary = true) {
                                state.stepperExtractRepeatedToModule(repeatedPattern)
                            }
                            SmallButton("忽略") {
                                onDismissRepeated(repeatedPattern.signature)
                            }
                        }
                    }
                }
            }
        }
    }
    if (state.stepEntries.isEmpty()) {
        item(key = "review-empty") {
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(P.panelAlt)
                    .padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text("还没有已录步骤：先去选节点点击，或点上方「导入 ▾」从画布/脚本/模板导入。", fontSize = 10.5.sp, color = P.textDim)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    SmallButton("去选节点", primary = true) { state.stepperGoToStage(2) }
                    SmallButton("+ 插入动作") { state.stepperGoToStage(3) }
                }
            }
        }
    } else {
        itemsIndexed(state.stepEntries, key = { _, entry -> entry.id }) { index, entry ->
            StepEntryRow(
                state = state,
                index = index,
                entry = entry,
                selected = selectedStepId == entry.id,
                onSelect = { onSelectStep(entry.id) }
            )
        }
    }
    item(key = "review-note") {
        Text(
            "选中任意步骤可在其后插入动作、积木或模块；点「换锚点」可重选记忆锚点。审查完毕后在下方生成脚本。",
            fontSize = 10.5.sp, color = P.textDim
        )
    }
    item(key = "review-bottom-actions") {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                SmallButton("生成脚本", primary = true, enabled = !state.stepBusy) {
                    state.stepperGenerateAndClose()
                }
                SmallButton("录制我的操作") { state.openRecorder() }
            }
            if (state.recorderState.note.isNotBlank()) Text(state.recorderState.note, fontSize = 10.5.sp, color = P.info)
        }
    }
}

@Composable
internal fun StepEntryRow(
    state: StudioState,
    index: Int,
    entry: com.autojs6.studio.step.StepEntry,
    selected: Boolean,
    onSelect: () -> Unit
) {
    val tapEntry = entry as? NodeTapStep
    val anchorOptions = remember(tapEntry) {
        if (tapEntry == null) emptyList()
        else tapEntry.anchorOptions.ifEmpty {
            buildFallbackAnchorOptions(tapEntry.by, tapEntry.match, tapEntry.value, tapEntry.compass)
        }
    }
    var anchorEditorOpen by remember(entry.id) { mutableStateOf(false) }
    var manualOpen by remember(entry.id) { mutableStateOf(false) }
    var actionMenuOpen by remember(entry.id) { mutableStateOf(false) }
    var moduleMenuOpen by remember(entry.id) { mutableStateOf(false) }
    var draftBy by remember(entry.id, tapEntry?.by) { mutableStateOf(tapEntry?.by ?: "text") }
    var draftMatch by remember(entry.id, tapEntry?.match) { mutableStateOf(tapEntry?.match ?: "contains") }
    var draftValue by remember(entry.id, tapEntry?.value) { mutableStateOf(tapEntry?.value ?: "") }
    var draftCompass by remember(entry.id, tapEntry?.compass) { mutableStateOf(tapEntry?.compass ?: "") }
    var isDragging by remember(entry.id) { mutableStateOf(false) }
    var dragOffsetY by remember(entry.id) { mutableStateOf(0f) }

    val expandedBorder = selected || anchorEditorOpen || isDragging
    val dragDensity = LocalDensity.current
    val dragStepPx = with(dragDensity) { 46.dp.toPx() }

    Column(
        Modifier
            .fillMaxWidth()
            .zIndex(if (isDragging) 10f else 0f)
            .graphicsLayer {
                translationY = dragOffsetY
                if (isDragging) {
                    scaleX = 1.015f
                    scaleY = 1.015f
                }
            }
            .clip(RoundedCornerShape(8.dp))
            .background(
                when {
                    isDragging -> P.accent.copy(alpha = 0.14f)
                    selected -> P.accent.copy(alpha = 0.08f)
                    else -> P.panelAlt
                }
            )
            .border(
                width = if (expandedBorder) 1.5.dp else 1.dp,
                color = if (expandedBorder) P.accent.copy(alpha = if (isDragging) 0.95f else 0.7f) else P.borderSoft,
                shape = RoundedCornerShape(8.dp)
            )
            .clickable { onSelect() }
            .padding(horizontal = 8.dp, vertical = 7.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text("#${index + 1}", fontSize = 10.5.sp, color = if (selected || isDragging) P.accent else P.textDim, fontWeight = if (selected || isDragging) FontWeight.Bold else FontWeight.Normal)
            Text(
                if (tapEntry != null) "点击" else "动作",
                fontSize = 10.5.sp, fontWeight = FontWeight.Medium,
                color = if (tapEntry != null) P.ok else P.info
            )
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                Text(
                    entry.label,
                    fontSize = 10.5.sp,
                    color = P.text,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                // C1：审查页单步验活结果
                com.autojs6.studio.ui.stepVerifyResults[entry.id]?.let { r ->
                    val (txt, col) = when {
                        r == "run" -> "检查中…" to P.textDim
                        r.startsWith("ok:") -> "✓ " + r.removePrefix("ok:") to P.ok
                        r.startsWith("warn:") -> r.removePrefix("warn:") to P.warn
                        else -> r.removePrefix("err:") to P.err
                    }
                    Text(txt, fontSize = 10.5.sp, color = col, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                if (tapEntry != null) {
                    val byLabel = if (tapEntry.by == "desc") "desc" else "text"
                    val matchLabel = when (tapEntry.match) {
                        "eq" -> "精确"
                        "regex" -> "正则"
                        else -> "包含"
                    }
                    val compassLabel = if (tapEntry.compass.isBlank()) "直点" else "寻父:${tapEntry.compass}"
                    Text(
                        "$byLabel · $matchLabel · $compassLabel · 记忆 ${anchorOptions.size} 个锚点",
                        fontSize = 10.5.sp,
                        color = P.textDim,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            if (selected) {
                Text("已选中", fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold, color = P.accent)
            }
            if (tapEntry != null) {
                SmallButton("测一下") { state.verifyStepAnchor(tapEntry) }
            }
            // 按住直接上下拖动排序手柄（稳定绑定 entry.id，换位重组不断手势）
            Box(
                Modifier
                    .size(width = 34.dp, height = 32.dp)
                    .clip(RoundedCornerShape(7.dp))
                    .background(if (isDragging) P.accent.copy(alpha = 0.24f) else P.codeBg.copy(alpha = 0.7f))
                    .pointerInput(entry.id, dragStepPx) {
                        var accY = 0f
                        detectVerticalDragGestures(
                            onDragStart = {
                                isDragging = true
                                dragOffsetY = 0f
                                accY = 0f
                            },
                            onDragEnd = {
                                isDragging = false
                                dragOffsetY = 0f
                                accY = 0f
                            },
                            onDragCancel = {
                                isDragging = false
                                dragOffsetY = 0f
                                accY = 0f
                            },
                            onVerticalDrag = { change, dragAmount ->
                                change.consume()
                                accY += dragAmount
                                dragOffsetY = accY.coerceIn(-dragStepPx * 0.7f, dragStepPx * 0.7f)
                                while (accY >= dragStepPx) {
                                    if (state.stepperShiftById(entry.id, 1)) {
                                        accY -= dragStepPx
                                        dragOffsetY = accY.coerceIn(-dragStepPx * 0.7f, dragStepPx * 0.7f)
                                    } else {
                                        accY = dragStepPx * 0.4f
                                        break
                                    }
                                }
                                while (accY <= -dragStepPx) {
                                    if (state.stepperShiftById(entry.id, -1)) {
                                        accY += dragStepPx
                                        dragOffsetY = accY.coerceIn(-dragStepPx * 0.7f, dragStepPx * 0.7f)
                                    } else {
                                        accY = -dragStepPx * 0.4f
                                        break
                                    }
                                }
                            }
                        )
                    },
                contentAlignment = Alignment.Center
            ) {
                Text(
                    "⋮⋮",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    color = if (isDragging) P.accent else P.textDim
                )
            }
        }

        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            if (tapEntry != null) {
                SmallButton(
                    if (anchorEditorOpen) "收起锚点 ▴" else "换锚点(${anchorOptions.size})",
                    primary = anchorEditorOpen
                ) {
                    if (!selected) onSelect()
                    anchorEditorOpen = !anchorEditorOpen
                }
            }
            SmallButton("↑") { state.stepperMove(index, -1) }
            SmallButton("↓") { state.stepperMove(index, 1) }
            SmallButton("删除") { state.stepperRemoveAt(index) }
        }

        // 选中当前步骤（或展开锚点）时，允许直接在本步后面插入动作、积木或模块
        if (selected || anchorEditorOpen) {
            val modules = state.repo.current.modules
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(6.dp))
                    .background(P.codeBg)
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Text(
                    "在第 ${index + 1} 步后插入",
                    fontSize = 10.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = P.accent
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Box {
                        SmallButton("+ 动作 ▾") { actionMenuOpen = true }
                        DropdownMenu(
                            expanded = actionMenuOpen,
                            onDismissRequest = { actionMenuOpen = false }
                        ) {
                            listOf(2, 3, 5).forEach { sec ->
                                DropdownMenuItem(
                                    text = { Text("等待 $sec 秒", fontSize = 12.sp, color = P.text) },
                                    onClick = {
                                        actionMenuOpen = false
                                        state.stepperInsertWaitSeconds(sec, afterIndex = index)
                                    }
                                )
                            }
                            DropdownMenuItem(
                                text = { Text("等待自定义秒数…", fontSize = 12.sp, color = P.text) },
                                onClick = {
                                    actionMenuOpen = false
                                    state.stepperOpenWaitDialogAfter(index)
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("检测弹窗并关闭", fontSize = 12.sp, color = P.text) },
                                onClick = {
                                    actionMenuOpen = false
                                    state.stepperInsertQuickAction("closeDialogs", afterIndex = index)
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("等倒计时归零", fontSize = 12.sp, color = P.text) },
                                onClick = {
                                    actionMenuOpen = false
                                    state.stepperInsertQuickAction("waitCountdown", afterIndex = index)
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("检测跳转并拉回 App", fontSize = 12.sp, color = P.text) },
                                onClick = {
                                    actionMenuOpen = false
                                    state.stepperInsertQuickAction("ensureForeground", afterIndex = index)
                                }
                            )
                        }
                    }

                    SmallButton("+ 积木") {
                        state.openStepBlockPickerAfter(index)
                    }

                    Box {
                        SmallButton(if (modules.isNotEmpty()) "+ 模块(${modules.size}) ▾" else "+ 模块 ▾") {
                            moduleMenuOpen = true
                        }
                        DropdownMenu(
                            expanded = moduleMenuOpen,
                            onDismissRequest = { moduleMenuOpen = false }
                        ) {
                            if (modules.isEmpty()) {
                                DropdownMenuItem(
                                    text = {
                                        Column {
                                            Text("当前画布暂无自定义模块", fontSize = 12.sp, color = P.textDim)
                                            Text("在画布顶栏点「+ 模块」创建子流程后即可插入", fontSize = 10.5.sp, color = P.textDim)
                                        }
                                    },
                                    enabled = false,
                                    onClick = { moduleMenuOpen = false }
                                )
                            } else {
                                modules.forEach { mod ->
                                    DropdownMenuItem(
                                        text = {
                                            Column {
                                                Text(mod.name, fontSize = 12.sp, fontWeight = FontWeight.Medium, color = P.text)
                                                val sub = mod.desc.ifBlank {
                                                    "含 ${mod.children["body"].orEmpty().size} 块积木" +
                                                        if (mod.args.isNotBlank()) " · 参数 ${mod.args}" else ""
                                                }
                                                Text(sub, fontSize = 10.5.sp, color = P.textDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            }
                                        },
                                        onClick = {
                                            moduleMenuOpen = false
                                            state.stepperInsertModule(mod.id, afterIndex = index)
                                        }
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        if (tapEntry != null && anchorEditorOpen) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(6.dp))
                    .background(P.panel)
                    .padding(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        "重选记忆锚点（点击即替换本步）",
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = P.accent,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        if (manualOpen) "收起微调 ▴" else "✎ 手动微调",
                        fontSize = 10.5.sp,
                        color = P.info,
                        modifier = Modifier
                            .clip(RoundedCornerShape(4.dp))
                            .clickable { manualOpen = !manualOpen }
                            .padding(horizontal = 5.dp, vertical = 2.dp)
                    )
                }

                Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    anchorOptions.forEach { option ->
                        val active = option.matchesStep(tapEntry)
                        StepAnchorOptionRow(
                            option = option,
                            active = active,
                            onSelect = { state.stepperSelectStepAnchor(index, option) }
                        )
                    }
                }

                if (manualOpen) {
                    Divider()
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("手动微调定位参数", fontSize = 10.5.sp, fontWeight = FontWeight.Medium, color = P.text)
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                            verticalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            StepMiniToggle("文本 text", draftBy == "text") { draftBy = "text" }
                            StepMiniToggle("描述 desc", draftBy == "desc") { draftBy = "desc" }
                            StepMiniToggle("包含", draftMatch == "contains") { draftMatch = "contains" }
                            StepMiniToggle("精确", draftMatch == "eq") { draftMatch = "eq" }
                            StepMiniToggle("正则", draftMatch == "regex") { draftMatch = "regex" }
                        }
                        InlineField(
                            value = draftValue,
                            onValueChange = { draftValue = it },
                            placeholder = "目标文案（如 去完成）",
                            modifier = Modifier.fillMaxWidth()
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                            verticalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            listOf("" to "直点(无)", "k4" to "抗改版 k4", "k5" to "抗改版 k5", "p1" to "p1", "p2" to "p2", "p3" to "p3", "p4" to "p4")
                                .forEach { (cVal, cLabel) ->
                                    StepMiniToggle(cLabel, draftCompass == cVal) { draftCompass = cVal }
                                }
                        }
                        Row(
                            Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            InlineField(
                                value = draftCompass,
                                onValueChange = { draftCompass = it },
                                placeholder = "自定义寻父路径（如 p2 / k，留空直点）",
                                modifier = Modifier.weight(1f)
                            )
                            SmallButton("保存修改", primary = true) {
                                state.stepperUpdateNodeTapStep(index, draftBy, draftMatch, draftValue, draftCompass)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun StepAnchorOptionRow(
    option: SavedAnchorOption,
    active: Boolean,
    onSelect: () -> Unit
) {
    val bg = if (active) P.ok.copy(alpha = 0.14f) else P.codeBg
    val border = if (active) P.ok.copy(alpha = 0.65f) else P.borderSoft
    val badge = buildList {
        if (option.compass.startsWith("k")) add("抗改版 ↑${option.compass}")
        else if (option.compass.isNotBlank()) add("↑${option.compass}")
        if (option.by == "desc") add("desc")
        if (option.match == "eq") add("精确")
        else if (option.match == "regex") add("正则")
        if (!option.uniqueOnScreen) add("同名")
    }.joinToString(" · ").ifBlank { "直点" }

    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(6.dp))
            .background(bg)
            .border(1.dp, border, RoundedCornerShape(6.dp))
            .clickable(onClick = onSelect)
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Text(
            if (active) "✓" else "○",
            fontSize = 10.5.sp,
            fontWeight = FontWeight.Bold,
            color = if (active) P.ok else P.textDim
        )
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(
                option.title.ifBlank { "「${option.value.trim()}」" },
                fontSize = 10.5.sp,
                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                color = if (active) P.ok else P.text,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            val sub = buildString {
                append("「")
                append(option.value.trim().ifEmpty { option.value })
                append("」")
                if (option.description.isNotBlank()) {
                    append(" · ")
                    append(option.description)
                }
            }
            Text(
                sub,
                fontSize = 10.5.sp,
                color = P.textDim,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
        Text(
            badge,
            fontSize = 10.5.sp,
            fontWeight = FontWeight.Medium,
            color = if (active) P.ok else P.accent,
            modifier = Modifier
                .clip(RoundedCornerShape(4.dp))
                .background((if (active) P.ok else P.accent).copy(alpha = 0.14f))
                .padding(horizontal = 5.dp, vertical = 2.dp)
        )
    }
}

@Composable
internal fun StepMiniToggle(label: String, selected: Boolean, onClick: () -> Unit) {
    Text(
        label,
        fontSize = 10.5.sp,
        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
        color = if (selected) P.onAccent else P.text,
        modifier = Modifier
            .clip(RoundedCornerShape(5.dp))
            .background(if (selected) P.accent else P.codeBg)
            .border(1.dp, if (selected) P.accent else P.borderSoft, RoundedCornerShape(5.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 7.dp, vertical = 3.dp)
    )
}

