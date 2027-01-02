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

// PickerShot 与候选选择器详情已拆至 PickerShotOverlay.kt。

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