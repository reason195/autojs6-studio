package com.autojs6.studio.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.autojs6.studio.importer.OfficialSampleCategory
import com.autojs6.studio.importer.OfficialSamplesSupport
import com.autojs6.studio.model.Template
import com.autojs6.studio.model.Templates
import androidx.compose.foundation.BorderStroke
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import com.autojs6.studio.platform.BackHandler
import com.autojs6.studio.ui.components.Badge
import com.autojs6.studio.ui.components.BadgeKind
import com.autojs6.studio.ui.components.Divider
import com.autojs6.studio.ui.components.EmptyHint
import com.autojs6.studio.ui.fields.SearchField
import com.autojs6.studio.ui.panes.SmallButton

/**
 * Five short steps for someone who has never scripted anything. Each page answers one question:
 * what is this, what do I click first, how do I see it work, what if it fails, how do I change it.
 */
private data class GuideStep(
    val title: String,
    val body: List<String>,
    val tryLabel: String? = null,
    val tryAction: (() -> Unit)? = null
)

@Composable
fun GuideOverlay(state: StudioState) {
    BackHandler(enabled = true) { state.dismissGuide() }
    var step by remember { mutableStateOf(0) }

    val steps = listOf(
        GuideStep(
            title = "这是干什么用的？",
            body = listOf(
                "把「打开某个 App、点一下按钮、填一段文字」这类重复操作，做成自动执行的脚本。",
                "不用写代码：点一下「积木」就能加到画布上，改改里面的文字就是你的脚本。",
                "接下来 5 步带你把第一个脚本跑起来，大约只需 2 分钟。"
            ),
            tryLabel = "开始（1/5）"
        ),
        GuideStep(
            title = "先挑一个现成模板",
            body = listOf(
                "可从已连接的 AutoJs6 手机直接读取官方示例脚本并导入为积木。",
                "挑一个最接近你想法的，不用从空白开始。"
            ),
            tryLabel = "浏览官方示例",
            tryAction = {
                state.dismissGuide()
                state.openTemplates()
            }
        ),
        GuideStep(
            title = "连上真机后点「运行」页的「▶ 运行」",
            body = listOf(
                "在「真机 → 连接」连上 AutoJs6 后，点「运行」页右上角的「▶ 运行」即可直接下发到真机执行。",
                "运行页会实时显示手机控制台日志，发现报错还能一键发给 AI 诊断修复。"
            ),
            tryLabel = "我知道了"
        ),
        GuideStep(
            title = "想改成自己的？改文字就行",
            body = listOf(
                "点画布上任意一张积木卡片，里面的文字都能直接改。",
                "比如把「立即领取」改成你屏幕上实际看到的按钮文字即可。",
                "不确定按钮叫什么？点旁边的 ⌖ 图标，连着手机时能直接从屏幕上点选。"
            ),
            tryLabel = "我知道了"
        ),
        GuideStep(
            title = "遇到问题怎么办？",
            body = listOf(
                "「诊断」会提前用大白话提示哪里可能出错（比如「这个按钮可能找不到」）。",
                "运行没通过时，看底部日志最后一行，那里写明了停在哪一步。",
                "也可以回到「帮助」页，或者换个模板、每次少改一点再试。"
            ),
            tryLabel = "开始使用"
        )
    )

    val current = steps[step.coerceIn(0, steps.size - 1)]

    Box(
        Modifier.fillMaxSize().background(Palette.scrim).clickable(enabled = false) { },
        contentAlignment = Alignment.Center
    ) {
        Surface(
            modifier = Modifier.widthIn(max = 560.dp).fillMaxWidth(0.92f),
            shape = RoundedCornerShape(14.dp),
            color = Palette.card,
            border = BorderStroke(1.dp, Palette.borderSoft),
            shadowElevation = 10.dp
        ) {
            Column(Modifier.padding(20.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "第 ${step + 1} 步 / 共 ${steps.size} 步",
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.Medium,
                        color = Palette.accent,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(Palette.accent.copy(alpha = 0.13f))
                            .padding(horizontal = 8.dp, vertical = 3.dp)
                    )
                    Spacer(Modifier.weight(1f))
                    Text(
                        "跳过", fontSize = 11.5.sp, color = Palette.textDim,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .clickable { state.dismissGuide() }
                            .padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
                Spacer(Modifier.height(12.dp))
                Text(current.title, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = Palette.text)
                Spacer(Modifier.height(10.dp))
                current.body.forEach { line ->
                    Row(Modifier.padding(vertical = 3.dp)) {
                        Text("·", fontSize = 13.sp, color = Palette.accent)
                        Spacer(Modifier.width(6.dp))
                        Text(line, fontSize = 12.5.sp, color = Palette.text, lineHeight = 19.sp)
                    }
                }
                Spacer(Modifier.height(16.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (step > 0) {
                        SmallButton("上一步") { step -= 1 }
                    }
                    Spacer(Modifier.weight(1f))
                    val advance = {
                        if (step >= steps.size - 1) state.dismissGuide() else step += 1
                    }
                    if (current.tryAction != null) {
                        SmallButton(current.tryLabel ?: "下一步", primary = true) {
                            current.tryAction.invoke()
                        }
                    } else {
                        SmallButton(current.tryLabel ?: "下一步", primary = true) { advance() }
                    }
                }
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    steps.indices.forEach { i ->
                        Box(
                            Modifier.size(width = 18.dp, height = 3.dp)
                                .clip(RoundedCornerShape(2.dp))
                                .background(if (i <= step) Palette.accent else Palette.border)
                        )
                    }
                }
            }
        }
    }
}

internal enum class TemplateCategory(val label: String) {
    ALL("全部"),
    BASICS("基础入门"),
    JD_TASKS("京东任务")
}

internal object TemplateFilter {
    fun matchesCategory(template: Template, category: TemplateCategory): Boolean = when (category) {
        TemplateCategory.ALL -> true
        TemplateCategory.BASICS -> !template.id.startsWith("jd")
        TemplateCategory.JD_TASKS -> template.id.startsWith("jd")
    }

    fun filter(
        templates: List<Template>,
        query: String,
        category: TemplateCategory = TemplateCategory.ALL
    ): List<Template> {
        val q = query.trim()
        return templates.filter { t ->
            matchesCategory(t, category) && (
                q.isEmpty() ||
                    t.title.contains(q, ignoreCase = true) ||
                    t.summary.contains(q, ignoreCase = true) ||
                    t.id.contains(q, ignoreCase = true)
                )
        }
    }
}

/** 浏览、预览并导入 AutoJs6 官方示例（autojs6://samples/），支持离线缓存与分类搜索。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TemplateOverlay(state: StudioState) {
    val at = state.agentTools
    BackHandler(enabled = true) {
        if (at.selectedSample != null) state.closeOfficialSampleDetail() else state.closeTemplates()
    }
    val connected = state.deviceInfo != null || state.deviceStatusLevel == "ok"
    var query by remember { mutableStateOf("") }
    val filteredSamples = remember(at.deviceSamples, at.sampleSources, query, at.sampleCategory) {
        OfficialSamplesSupport.filter(at.deviceSamples, at.sampleSources, query, at.sampleCategory)
    }
    androidx.compose.runtime.LaunchedEffect(connected) {
        if (connected && at.deviceSamples.isEmpty() && !at.deviceSamplesLoading) {
            state.loadDeviceSamples()
        }
    }
    val cardInteraction = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    val selected = at.selectedSample

    Box(
        Modifier.fillMaxSize().background(Palette.scrim).clickable {
            if (selected != null) state.closeOfficialSampleDetail() else state.closeTemplates()
        },
        contentAlignment = Alignment.Center
    ) {
        Surface(
            modifier = Modifier
                .widthIn(max = 760.dp)
                .fillMaxWidth(0.94f)
                .fillMaxHeight(0.90f)
                .clickable(interactionSource = cardInteraction, indication = null, onClick = { }),
            shape = RoundedCornerShape(14.dp),
            color = Palette.card,
            border = BorderStroke(1.dp, Palette.borderSoft),
            shadowElevation = 10.dp
        ) {
            Column(Modifier.fillMaxSize()) {
                Row(
                    Modifier.fillMaxWidth().padding(start = 16.dp, end = 14.dp, top = 12.dp, bottom = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            if (selected != null) "官方示例详情" else "AutoJs6 官方示例",
                            fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Palette.text
                        )
                        Text(
                            if (at.deviceSamplesFromCache && at.deviceSamples.isNotEmpty()) {
                                "当前显示离线缓存的 ${at.deviceSamples.size} 个官方示例，连接手机后可刷新"
                            } else {
                                "来自真机 AutoJs6 官方示例（autojs6://samples/），支持预览源码、统计映射并一键导入运行"
                            },
                            fontSize = 11.5.sp, color = Palette.textDim
                        )
                    }
                    com.autojs6.studio.ui.components.ModalCloseButton(onClose = { state.closeTemplates() })
                }
                Divider()

                if (selected != null) {
                    OfficialSampleDetailPane(state, connected)
                } else {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Box(Modifier.weight(1f)) {
                            SearchField(query, { query = it }, "搜索名称、路径、说明或已缓存源码")
                        }
                        SmallButton(
                            if (at.deviceSamplesLoading) "读取中…" else "刷新示例",
                            primary = true,
                            enabled = connected && !at.deviceSamplesLoading
                        ) { state.loadDeviceSamples() }
                    }
                    FlowRow(
                        Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        OfficialSampleCategory.entries.forEach { cat ->
                            SmallButton(
                                cat.label,
                                primary = at.sampleCategory == cat,
                                enabled = !at.deviceSamplesLoading
                            ) { state.selectOfficialSampleCategory(cat) }
                        }
                    }
                    LazyColumn(
                        Modifier.weight(1f).padding(horizontal = 16.dp),
                        contentPadding = PaddingValues(bottom = 10.dp)
                    ) {
                        if (at.deviceSamples.isEmpty() && !connected) {
                            item {
                                Column(
                                    Modifier.fillMaxWidth().padding(vertical = 28.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    EmptyHint("请先连接 AutoJs6 手机，再读取官方内置示例脚本（autojs6://samples/）；读取过一次后即可离线浏览。")
                                    SmallButton("去连接 AutoJs6", primary = true) {
                                        state.closeTemplates()
                                        state.openDeviceConnection()
                                    }
                                }
                            }
                        } else if (filteredSamples.isEmpty()) {
                            item {
                                Column(
                                    Modifier.fillMaxWidth().padding(vertical = 28.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    EmptyHint(
                                        at.deviceSamplesStatus.ifBlank {
                                            if (query.isNotBlank() || at.sampleCategory != OfficialSampleCategory.ALL) {
                                                "没有找到匹配的官方示例，试试换个关键词或分类。"
                                            } else {
                                                "点击右上角「刷新示例」从手机读取 AutoJs6 官方示例。"
                                            }
                                        }
                                    )
                                    if (query.isNotBlank() || at.sampleCategory != OfficialSampleCategory.ALL) {
                                        SmallButton("清空筛选") {
                                            query = ""
                                            state.selectOfficialSampleCategory(OfficialSampleCategory.ALL)
                                        }
                                    }
                                }
                            }
                        } else {
                            items(count = filteredSamples.size, key = { filteredSamples[it].uri }) { i ->
                                val sample = filteredSamples[i]
                                val label = sample.name.ifBlank { sample.uri.removePrefix("autojs6://samples/") }
                                val src = at.sampleSources[sample.uri].orEmpty()
                                val cat = OfficialSamplesSupport.classify(sample, src)
                                Card(
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(10.dp),
                                    colors = CardDefaults.cardColors(containerColor = Palette.panelAlt),
                                    border = BorderStroke(1.dp, Palette.borderSoft)
                                ) {
                                    Row(
                                        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                                Text(label, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = Palette.text)
                                                Text(cat.label, fontSize = 10.sp, color = Palette.accent)
                                                if (src.isNotBlank()) {
                                                    Text("已缓存", fontSize = 10.sp, color = Palette.ok)
                                                }
                                            }
                                            if (sample.description.isNotBlank()) {
                                                Text(
                                                    sample.description,
                                                    fontSize = 10.5.sp,
                                                    color = Palette.textDim,
                                                    maxLines = 2,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }
                                            Text(sample.uri.removePrefix("autojs6://samples/"), fontSize = 10.sp, color = Palette.textDim)
                                        }
                                        SmallButton("详情", enabled = !at.deviceSamplesLoading) {
                                            state.openOfficialSampleDetail(sample)
                                        }
                                        SmallButton("导入画布", primary = true, enabled = !at.deviceSamplesLoading) {
                                            state.importDeviceSample(sample)
                                            state.closeTemplates()
                                        }
                                    }
                                }
                                Spacer(Modifier.height(8.dp))
                            }
                        }
                    }
                }

                Divider()
                Text(
                    at.deviceSamplesStatus.ifBlank { "示例来自 AutoJs6 官方（6.8.1 为官方最终版），通过 Rhino AST 转为积木并缓存到本机。" },
                    fontSize = 10.5.sp,
                    color = if (at.deviceSamplesStatus.startsWith("✓")) Palette.ok else Palette.textDim,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun OfficialSampleDetailPane(state: StudioState, connected: Boolean) {
    val at = state.agentTools
    val sample = at.selectedSample ?: return
    val source = at.selectedSampleSource
    val preview = at.selectedSamplePreview
    val category = OfficialSamplesSupport.classify(sample, source)
    val numberedSource = remember(source) {
        if (source.isBlank()) "" else source.lines().mapIndexed { i, line ->
            (i + 1).toString().padStart(4) + "  " + line
        }.joinToString("\n")
    }
    val running = at.sampleRunningUri == sample.uri

    Column(
        Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    sample.name.ifBlank { sample.uri.removePrefix("autojs6://samples/") },
                    fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = Palette.text
                )
                Text("${sample.uri} · ${category.label}", fontSize = 10.5.sp, color = Palette.textDim)
            }
            SmallButton("返回列表") { state.closeOfficialSampleDetail() }
        }
        if (sample.description.isNotBlank()) {
            Text(sample.description, fontSize = 11.5.sp, color = Palette.textDim)
        }
        if (preview != null) {
            Text(
                "导入预览：${preview.mappedCount} 个积木 · ${preview.rawCount} 段保留 JS · ${preview.moduleCount} 个模块",
                fontSize = 11.5.sp,
                fontWeight = FontWeight.Medium,
                color = if (preview.mappedCount > 0) Palette.ok else Palette.warn
            )
            if (preview.notes.isNotEmpty()) {
                Text(
                    "说明：" + preview.notes.take(4).joinToString("；"),
                    fontSize = 10.5.sp,
                    color = Palette.textDim
                )
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            SmallButton("复制代码", enabled = source.isNotBlank()) {
                state.platformRef.copyToClipboard(source)
                state.toast("已复制官方示例源码")
            }
            SmallButton("导入画布", primary = true, enabled = source.isNotBlank() && !at.deviceSamplesLoading) {
                state.importDeviceSample(sample)
                state.closeTemplates()
            }
            SmallButton(
                if (running) "正在运行…" else "导入并运行",
                enabled = source.isNotBlank() && connected && !at.deviceSamplesLoading && at.sampleRunningUri == null
            ) {
                state.importDeviceSample(sample, runAfterImport = true)
            }
        }
        if (at.sampleDetailStatus.isNotBlank()) {
            Text(
                at.sampleDetailStatus,
                fontSize = 10.5.sp,
                color = if (at.sampleDetailStatus.startsWith("✓")) Palette.ok else Palette.textDim
            )
        }
        if (at.sampleDetailLoading) {
            EmptyHint("正在读取示例源码并做导入预览…")
        } else if (source.isBlank()) {
            EmptyHint(at.sampleDetailStatus.ifBlank { "暂无源码预览，请先连接手机读取该示例。" })
        } else {
            androidx.compose.foundation.text.selection.SelectionContainer(Modifier.weight(1f)) {
                Text(
                    numberedSource,
                    fontSize = 10.5.sp,
                    fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                    color = Palette.text,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 420.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(Palette.codeBg)
                        .verticalScroll(rememberScrollState())
                        .padding(10.dp)
                )
            }
        }
    }
}

@Composable
private fun TemplateCard(
    template: Template,
    onPick: () -> Unit,
    onEditInStepper: () -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = Palette.card,
        border = BorderStroke(1.dp, Palette.borderSoft),
        shadowElevation = 1.dp
    ) {
        Column(
            Modifier.fillMaxWidth().clickable(onClick = onPick).padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                template.title,
                fontSize = 13.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = Palette.text,
                maxLines = 2,
                lineHeight = 19.sp,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth()
            )
            Text(template.summary, fontSize = 12.sp, color = Palette.textDim, lineHeight = 18.sp)
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Spacer(Modifier.weight(1f))
                SmallButton("进分步编辑") { onEditInStepper() }
                SmallButton("载入画布", primary = true) { onPick() }
            }
        }
    }
}

/**
 * 快速开始首页：清爽直观的三条入口，去掉花哨厚重视觉。
 */
@Composable
fun QuickStart(state: StudioState) {
    val connected = state.deviceStatusLevel == "ok" || state.deviceInfo != null
    val deviceLabel = state.deviceInfo?.label?.substringBefore('(')?.trim()
        ?: state.deviceStatusText.removePrefix("真机：")

    BoxWithConstraints(Modifier.fillMaxSize().background(Palette.bg)) {
        val compact = maxWidth < 480.dp
        val heroSize = if (compact) 22.sp else 28.sp
        val heroLine = if (compact) 30.sp else 36.sp
        val subSize = if (compact) 12.5.sp else 14.sp
        val cardPad = if (compact) 14.dp else 18.dp
        val frameHeight = maxHeight

        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
            Column(
                Modifier.fillMaxWidth().heightIn(min = frameHeight).padding(horizontal = if (compact) 16.dp else 32.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                Spacer(Modifier.height(if (compact) 16.dp else 24.dp))

                Badge("AutoJs6 Studio · 可视化自动化", BadgeKind.RUN)
                Spacer(Modifier.height(14.dp))
                Text(
                    "像搭积木一样，做出你的自动化脚本",
                    fontSize = heroSize,
                    fontWeight = FontWeight.Bold,
                    color = Palette.text,
                    lineHeight = heroLine,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    "套用现成模板、真机分步引导、或自由拼接，选一种方式立即开始。",
                    fontSize = subSize,
                    color = Palette.textDim,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center
                )
                Spacer(Modifier.height(14.dp))

                if (connected) {
                    Badge("真机已连接 · $deviceLabel", BadgeKind.OK)
                } else {
                    Text(
                        "请先连接手机端 AutoJs6，即可拾取真实控件并一键下发运行",
                        fontSize = 12.sp,
                        color = Palette.textDim
                    )
                }

                Spacer(Modifier.height(if (compact) 20.dp else 28.dp))

                Column(
                    Modifier.fillMaxWidth().widthIn(max = 620.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    QuickStartCard(
                        icon = Icons.AutoMirrored.Filled.List,
                        title = "从现成模板开始",
                        tag = "最快上手",
                        hint = "内置多个现成护栏脚本骨架，载入后按真机页面微调文字即可运行。",
                        actionLabel = "浏览官方示例",
                        // 唯一主焦点：已连真机时推荐分步搭建，否则推荐模板
                        primary = !connected,
                        accent = Palette.accent,
                        cardPad = cardPad,
                        onClick = { state.openFromQuickStart { state.openTemplates() } }
                    )
                    QuickStartCard(
                        icon = Icons.Filled.Build,
                        title = "真机分步引导",
                        tag = if (connected) "已连接 · 可开始" else "需连 AutoJs6",
                        hint = if (connected)
                            "读取真机当前界面，点击要操作的按钮，逐步记录并生成脚本。"
                        else
                            "连接 AutoJs6 后自动采集屏幕控件，一步步带你搭出可运行脚本。",
                        actionLabel = if (connected) "开始分步搭建" else "去连接真机",
                        primary = connected,
                        accent = Palette.info,
                        cardPad = cardPad,
                        onClick = { state.openFromQuickStart { state.openDeviceGuide() } }
                    )
                    QuickStartCard(
                        icon = Icons.Filled.Edit,
                        title = "自由拼接画布",
                        tag = "灵活定制",
                        hint = "直接进入空画布，自由组合点击、等待、滑动和模块流程。",
                        actionLabel = "进入工作台",
                        primary = false,
                        accent = Palette.textDim,
                        cardPad = cardPad,
                        onClick = { state.openFromQuickStart { } }
                    )
                }

                Spacer(Modifier.height(22.dp))

                Row(
                    horizontalArrangement = Arrangement.spacedBy(18.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "5 步图文教程",
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Medium,
                        color = Palette.accent,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { state.openFromQuickStart { state.showGuide = true } }
                            .padding(horizontal = 10.dp, vertical = 6.dp)
                    )
                    Box(Modifier.width(1.dp).height(14.dp).background(Palette.border))
                    Text(
                        "跳过，直接进入",
                        fontSize = 12.5.sp,
                        color = Palette.textDim,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { state.dismissGuide() }
                            .padding(horizontal = 10.dp, vertical = 6.dp)
                    )
                }
                Spacer(Modifier.height(20.dp))
            }
        }
    }
}

@Composable
private fun QuickStartCard(
    icon: ImageVector,
    title: String,
    tag: String,
    hint: String,
    actionLabel: String,
    primary: Boolean,
    accent: Color,
    cardPad: Dp,
    onClick: () -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = Palette.card,
        shadowElevation = if (primary) 3.dp else 1.dp,
        border = BorderStroke(1.dp, if (primary) accent.copy(alpha = 0.45f) else Palette.borderSoft)
    ) {
        Column(
            Modifier.fillMaxWidth().clickable(onClick = onClick).padding(cardPad),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Box(
                    Modifier
                        .size(44.dp)
                        .clip(RoundedCornerShape(11.dp))
                        .background(if (primary) accent.copy(alpha = 0.12f) else Palette.panelAlt),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = if (primary) accent else Palette.textDim,
                        modifier = Modifier.size(22.dp)
                    )
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(title, fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold, color = Palette.text)
                        val tagColor = if (primary) accent else Palette.textDim
                        Text(
                            tag,
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.Medium,
                            color = tagColor,
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(tagColor.copy(alpha = 0.11f))
                                .padding(horizontal = 7.dp, vertical = 2.dp)
                        )
                    }
                    Text(hint, fontSize = 12.sp, color = Palette.textDim, lineHeight = 17.sp)
                }
            }
            Button(
                onClick = onClick,
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (primary) Palette.accent else Palette.panelAlt,
                    contentColor = if (primary) Palette.onAccent else Palette.text
                ),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp, vertical = 9.dp),
                elevation = ButtonDefaults.buttonElevation(defaultElevation = 0.dp),
                shape = RoundedCornerShape(9.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(actionLabel, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}
