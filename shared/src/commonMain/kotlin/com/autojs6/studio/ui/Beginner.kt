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
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import com.autojs6.studio.platform.BackHandler
import com.autojs6.studio.ui.code.JsSyntaxHighlighter
import com.autojs6.studio.ui.code.SyntaxColors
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
            title = "先试试三块积木",
            body = listOf(
                "练习项目会显示一句提示，等待 1 秒，然后输出一条日志。点第一块积木就能改提示文字。",
                "可以离线编辑。新建练习前，当前项目会先存入项目库。"
            ),
            tryLabel = "新建练习项目",
            tryAction = {
                state.dismissGuide()
                state.startPractice()
            }
        ),
        GuideStep(
            title = "连上手机，运行你的脚本",
            body = listOf(
                "在「真机 → 连接」连上 AutoJs6 后，点「运行」页右上角的「运行」。手机上也能直接点画布底部的「运行」。",
                "观察手机上弹出的提示，在运行日志里查看最后一块积木输出的文字。"
            ),
            tryLabel = "我知道了"
        ),
        GuideStep(
            title = "想改成自己的？改文字就行",
            body = listOf(
                "点画布上任意一张积木卡片，里面的文字都能直接改。",
                "在积木库里搜「等一下」或「找按钮」，点右侧星标可以收藏。",
                "不确定按钮叫什么？点旁边的 ⌖ 图标，连着手机时能直接从屏幕上点选。"
            ),
            tryLabel = "我知道了"
        ),
        GuideStep(
            title = "遇到问题怎么办？",
            body = listOf(
                "「诊断」会提前用大白话提示哪里可能出错（比如「这个按钮可能找不到」）。",
                "点运行日志中的「定位」回到相关积木，折叠的上层分支也会展开。",
                "选中积木点「跳过」可以暂时禁用它，再点「启用」即可恢复。"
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
                    com.autojs6.studio.ui.components.ModalCloseButton(
                        onClose = {
                            if (selected != null) state.closeOfficialSampleDetail() else state.closeTemplates()
                        }
                    )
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
                                        state.connectThen(AfterConnect.SAMPLES)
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
                                                Badge(cat.label, BadgeKind.RUN)
                                                if (src.isNotBlank()) {
                                                    Badge("已缓存", BadgeKind.OK)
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
                                        SmallButton("详情", enabled = !at.sampleDetailLoading) {
                                            state.openOfficialSampleDetail(sample)
                                        }
                                        SmallButton("导入画布", primary = true, enabled = !at.sampleImporting) {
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
    val syntaxColors = if (Palette.isDark) SyntaxColors.Dark else SyntaxColors.Light
    val highlightedSource = remember(source, syntaxColors) {
        if (source.isBlank()) buildAnnotatedString {} else buildAnnotatedString {
            var inBlockComment = false
            val lines = source.lines()
            lines.forEachIndexed { idx, line ->
                val num = (idx + 1).toString().padStart(4) + "  "
                withStyle(SpanStyle(color = Palette.textDim)) { append(num) }
                val (annotated, nextBlock) = JsSyntaxHighlighter.highlight(line, syntaxColors, inBlockComment)
                append(annotated)
                inBlockComment = nextBlock
                if (idx < lines.lastIndex) append('\n')
            }
        }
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
            SmallButton("导入画布", primary = true, enabled = source.isNotBlank() && !at.sampleImporting) {
                state.importDeviceSample(sample)
                state.closeTemplates()
            }
            SmallButton(
                if (running) "正在运行…" else "导入并运行",
                enabled = source.isNotBlank() && connected && !at.sampleImporting && at.sampleRunningUri == null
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
            androidx.compose.foundation.text.selection.SelectionContainer(Modifier.weight(1f).fillMaxWidth()) {
                Text(
                    highlightedSource,
                    fontSize = 10.5.sp,
                    fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                    color = Palette.text,
                    modifier = Modifier
                        .fillMaxSize()
                        .clip(RoundedCornerShape(8.dp))
                        .background(Palette.codeBg)
                        .verticalScroll(rememberScrollState())
                        .padding(10.dp)
                )
            }
        }
    }
}

/**
 * 快速开始按设备连接和缓存状态提供当前可用的入口。
 */
@Composable
fun QuickStart(state: StudioState) {
    // 首次启动时这一页直接铺满窗口，外面没有任何返回拦截：不处理的话，安卓上按一下返回就退出应用。
    BackHandler(enabled = true) { state.dismissGuide() }
    val connected = state.deviceStatusLevel == "ok" || state.deviceInfo != null
    val cached = state.agentTools.deviceSamples.isNotEmpty()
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
                    "像搭积木一样写自动化脚本",
                    fontSize = heroSize,
                    fontWeight = FontWeight.Bold,
                    color = Palette.text,
                    lineHeight = heroLine,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    if (connected && !compact) "选择手机上的控件，一步步生成可以重复运行的脚本。"
                    else if (connected) "选择手机上的控件，一步步生成脚本"
                    else "先连接手机录入操作，也可以离线练习编辑积木。",
                    fontSize = subSize,
                    color = Palette.textDim,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center
                )
                Spacer(Modifier.height(14.dp))

                if (connected) Badge("真机已连接 · $deviceLabel", BadgeKind.OK)
                Spacer(Modifier.height(10.dp))
                Column(
                    Modifier.widthIn(max = 620.dp).fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    RecentProjects(state)
                    QuickStartCard(
                        icon = Icons.Filled.Build,
                        title = if (connected) "真机分步搭建" else "连接手机",
                        tag = if (connected) "已就绪" else "真机运行",
                        hint = if (connected) "选一个目标应用，点选页面上的按钮，记录操作并生成积木。"
                            else "打开手机上的 AutoJs6 和 MCP 服务，导入连接配置。连接成功后自动进入分步搭建。",
                        actionLabel = if (connected) "开始分步搭建" else "去连接 AutoJs6",
                        primary = true, accent = Palette.accent, cardPad = cardPad,
                        onClick = { state.openFromQuickStart { state.openDeviceGuide() } }
                    )
                    if (connected || cached) {
                        QuickStartCard(
                            icon = Icons.AutoMirrored.Filled.List,
                            title = "浏览官方示例",
                            tag = if (connected) "可导入" else "离线缓存",
                            hint = if (connected) "浏览手机内置示例，预览源码并导入为可编辑的积木。"
                                else "可浏览已缓存的示例。已保存源码的示例还能离线导入。",
                            actionLabel = "选择示例", primary = false, accent = Palette.info, cardPad = cardPad,
                            onClick = { state.openFromQuickStart { state.openTemplates() } }
                        )
                    }
                    if (!connected && !cached) {
                        QuickStartCard(
                            icon = Icons.Filled.Edit, title = "我的第一个脚本", tag = "可离线编辑",
                            hint = "用提示、等待和日志三块积木练习。当前项目会先存入项目库，连接手机后可试跑。",
                            actionLabel = "新建练习项目", primary = false, accent = Palette.info, cardPad = cardPad,
                            onClick = { state.openFromQuickStart { state.startPractice() } }
                        )
                    }
                    Row(
                        Modifier.widthIn(max = 360.dp).fillMaxWidth().padding(horizontal = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                            SmallButton("打开画布") {
                                state.openFromQuickStart {
                                    state.stepFullscreen = false
                                    state.mobileSheet = MobileSheet.CANVAS
                                }
                            }
                        }
                        Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                            SmallButton("项目库") { state.openFromQuickStart { state.openProjectLibrary() } }
                        }
                        if (connected || cached) {
                            Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                                SmallButton("新建练习") { state.openFromQuickStart { state.startPractice() } }
                            }
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))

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
private fun RecentProjects(state: StudioState) {
    val current = state.repo.current
    var entries by remember { mutableStateOf(emptyList<com.autojs6.studio.store.LibraryEntry>()) }
    // 每次回到快速开始首页都重新读取：从画布/项目库返回时 createdAt 不会变，但库槽位可能已更新。
    androidx.compose.runtime.LaunchedEffect(Unit) {
        entries = state.recentProjects()
    }
    val hasCurrent = current.root.children["body"].orEmpty().isNotEmpty() || current.modules.isNotEmpty()
    if (!hasCurrent && entries.isEmpty()) return
    Surface(color = Palette.card, shape = RoundedCornerShape(12.dp), border = BorderStroke(1.dp, Palette.border)) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp)) {
            Text("最近项目", fontSize = 12.sp, color = Palette.textDim, modifier = Modifier.padding(vertical = 4.dp))
            if (hasCurrent) {
                ProjectShortcut(current.name, "继续编辑") {
                    state.openFromQuickStart { state.mobileSheet = MobileSheet.CANVAS }
                }
            }
            entries.forEach { entry ->
                ProjectShortcut(entry.name, "${entry.blockCount} 块 · 打开") {
                    state.openFromQuickStart { state.openRecentProject(entry.slot) }
                }
            }
        }
    }
}

@Composable
private fun ProjectShortcut(name: String, action: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).heightIn(min = 44.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(name, color = Palette.text, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f))
        Text(action, color = Palette.accent, fontSize = 12.sp)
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
