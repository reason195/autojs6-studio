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
                "「模板库」里已经准备好了几个常用脚本，比如「打开 App 并点一个按钮」。",
                "挑一个最接近你想法的，不用从空白开始。"
            ),
            tryLabel = "打开模板库",
            tryAction = {
                state.dismissGuide()
                state.openTemplates()
            }
        ),
        GuideStep(
            title = "点顶栏「运行」先看效果",
            body = listOf(
                "顶栏的「▶ 运行」会在内置模拟手机里试跑一遍，不会影响你真实的手机。",
                "跑完就能看到每一步做了什么，确认没问题后再连真机执行。"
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
    SIM_READY("免手机试跑"),
    BASICS("基础入门"),
    JD_TASKS("京东任务")
}

internal object TemplateFilter {
    fun matchesCategory(template: Template, category: TemplateCategory): Boolean = when (category) {
        TemplateCategory.ALL -> true
        TemplateCategory.SIM_READY -> !template.needsDevice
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

/** Pick a ready-made script; each card states exactly what it does and whether it needs a phone. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TemplateOverlay(state: StudioState) {
    BackHandler(enabled = true) { state.closeTemplates() }
    var query by remember { mutableStateOf("") }
    var category by remember { mutableStateOf(TemplateCategory.ALL) }
    val filtered = remember(query, category) {
        TemplateFilter.filter(Templates.all, query, category)
    }
    val cardInteraction = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }

    Box(
        Modifier.fillMaxSize().background(Palette.scrim).clickable { state.closeTemplates() },
        contentAlignment = Alignment.Center
    ) {
        Surface(
            modifier = Modifier
                .widthIn(max = 720.dp)
                .fillMaxWidth(0.94f)
                .fillMaxHeight(0.88f)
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
                        Text("选一个现成的脚本", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Palette.text)
                        Text("选好后直接试跑；想改成自己的，改积木上的文字就行", fontSize = 11.5.sp, color = Palette.textDim)
                    }
                    Box(
                        Modifier
                            .size(32.dp)
                            .clip(CircleShape)
                            .background(Palette.panelAlt)
                            .clickable { state.closeTemplates() },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Close,
                            contentDescription = "关闭",
                            tint = Palette.textDim,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
                Divider()

                Column(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    SearchField(query, { query = it }, "搜索模板名称或用途，如：微信、签到、滑动")
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        TemplateCategory.entries.forEach { cat ->
                            val selected = cat == category
                            Text(
                                cat.label,
                                fontSize = 11.sp,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                color = if (selected) Palette.onAccent else Palette.textDim,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(if (selected) Palette.accent else Palette.panelAlt)
                                    .clickable { category = cat }
                                    .padding(horizontal = 10.dp, vertical = 5.dp)
                            )
                        }
                    }
                }

                LazyColumn(
                    Modifier.weight(1f).padding(horizontal = 16.dp),
                    contentPadding = PaddingValues(bottom = 10.dp)
                ) {
                    if (filtered.isEmpty()) {
                        item {
                            Column(
                                Modifier.fillMaxWidth().padding(vertical = 24.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                EmptyHint("没有找到匹配的模板，试试换个关键词或切换分类。")
                                SmallButton("查看全部模板") {
                                    query = ""
                                    category = TemplateCategory.ALL
                                }
                            }
                        }
                    } else {
                        items(count = filtered.size) { i ->
                            val t = filtered[i]
                            TemplateCard(
                                template = t,
                                onPick = { state.applyTemplate(t) },
                                onEditInStepper = { state.stepperImportFromTemplate(t) }
                            )
                            Spacer(Modifier.height(8.dp))
                        }
                    }
                }

                Divider()
                Text(
                    "标「可直接运行」的模板在模拟手机里就能试跑；标「需要手机」的需先连接真机。",
                    fontSize = 10.5.sp, color = Palette.textDim,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)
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
                if (template.needsDevice) {
                    Badge("需要手机", BadgeKind.WARN)
                } else {
                    Badge("可直接运行", BadgeKind.OK)
                }
                Spacer(Modifier.weight(1f))
                SmallButton("进分步编辑") { onEditInStepper() }
                SmallButton("载入画布", primary = true) { onPick() }
            }
        }
    }
}

/**
 * Shown in place of an empty canvas: three concrete next actions, no jargon. Takes callbacks
 * rather than the whole state so it stays usable from any screen.
 */
@Composable
fun EmptyCanvasGuide(
    onTemplates: () -> Unit,
    onShowPalette: () -> Unit,
    onShowGuide: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier.padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Spacer(Modifier.height(20.dp))
        Text("还没有任何积木", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Palette.text)
        Spacer(Modifier.height(6.dp))
        Text("从这里开始，任选一种：", fontSize = 12.sp, color = Palette.textDim)
        Spacer(Modifier.height(18.dp))

        NextStepCard("① 用现成模板（最快）", "已经写好的脚本，点开就能跑，再按需改文字") {
            onTemplates()
        }
        Spacer(Modifier.height(10.dp))
        NextStepCard("② 点积木加动作", "一个积木 = 一个动作，比如「点按钮」「等一会儿」「上下滑」（手机在下方、宽屏在左侧）") {
            onShowPalette()
        }
        Spacer(Modifier.height(10.dp))
        NextStepCard("③ 重看上手指南", "用图文讲清楚每一步点哪里") {
            onShowGuide()
        }
    }
}

@Composable
private fun NextStepCard(title: String, hint: String, onClick: () -> Unit) {
    Surface(
        modifier = Modifier.widthIn(max = 460.dp).fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = Palette.card,
        border = BorderStroke(1.dp, Palette.borderSoft),
        shadowElevation = 1.dp
    ) {
        Row(
            Modifier.fillMaxWidth().clickable(onClick = onClick).padding(14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text(title, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Palette.text)
                Spacer(Modifier.height(3.dp))
                Text(hint, fontSize = 11.5.sp, color = Palette.textDim, lineHeight = 17.sp)
            }
            Icon(
                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = Palette.accent,
                modifier = Modifier.size(20.dp)
            )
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
                        "尚未连接真机？可以先选模板在内置模拟器里体验",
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
                        tag = "最快 · 免手机",
                        hint = "内置多个现成脚本，打开即可在模拟手机试跑，按需微调文字即可使用。",
                        actionLabel = "打开模板库",
                        primary = true,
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
                        primary = !connected,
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
