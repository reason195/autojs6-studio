package com.autojs6.studio.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.autojs6.studio.ai.AiGenMode
import com.autojs6.studio.ai.AiStepSpec
import com.autojs6.studio.ai.LlmProviderId
import com.autojs6.studio.ui.components.Badge
import com.autojs6.studio.ui.components.BadgeKind
import com.autojs6.studio.ui.components.CollapsibleCard
import com.autojs6.studio.ui.components.SectionTabs
import com.autojs6.studio.ui.components.StudioCard
import com.autojs6.studio.ui.fields.InlineField
import com.autojs6.studio.ui.panes.SmallButton
import com.autojs6.studio.ui.panes.TinyToggle

/**
 * 零代码 AI 脚本生成 + ProxyPin 全链路抓包工作台：
 *  - 子页 1「AI 生成脚本」：用自然语言 + 真机控件树（含 compass）+ ProxyPin 深链一键生成整套可运行护栏积木，
 *    支持从零生成、末尾追加与报错自动诊断修复，内置多通道大模型配置（Gemini / OpenAI 兼容 / Ollama / LM Studio）；
 *  - 子页 2「ProxyPin 抓包」：深链抓取、历史会话切换、请求/响应体全文搜索（search_flows）、
 *    HTTPS 解密与黑白名单诊断、任意接口点选详情/重放（replay_flow）/导出脱敏 cURL/生成请求积木。
 */
@OptIn(ExperimentalLayoutApi::class)
// AI 步骤预览与模型选择子组件（从 AiTrafficPane.kt 拆出）。

/** 将 AI 生成步骤的核心参数格式化为人话摘要，兼顾空值、毫秒转秒与超长截断边界。 */
internal fun formatAiStepSummary(step: AiStepSpec): String {
    val orderedKeys = listOf("value", "url", "pkg", "times", "ms", "compass")
    val parts = mutableListOf<String>()
    for (k in orderedKeys) {
        val raw = step.params[k]?.content?.trim().orEmpty()
        if (raw.isEmpty()) continue
        val formatted = when (k) {
            "value" -> "目标「${truncateWithEllipsis(raw, 20)}」"
            "url" -> "链接 ${truncateWithEllipsis(raw, 28)}"
            "pkg" -> "应用 ${truncateWithEllipsis(raw, 28)}"
            "times" -> "循环 $raw 次"
            "ms" -> formatDurationMsHuman(raw)
            "compass" -> "定位 ${truncateWithEllipsis(raw, 20)}"
            else -> "$k=$raw"
        }
        parts += formatted
        if (parts.size >= 3) break
    }
    return parts.joinToString(" · ")
}

@Composable
internal fun AiStepPreviewRow(index: Int, step: AiStepSpec, indent: Int) {
    val label = step.title.ifBlank {
        com.autojs6.studio.catalog.Catalog.byType(step.type)?.let { com.autojs6.studio.catalog.Catalog.cleanName(it) } ?: step.type
    }
    val summaryParam = formatAiStepSummary(step)
    Column(Modifier.fillMaxWidth().padding(start = (indent * 12).dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(6.dp))
                .background(Palette.panelAlt)
                .padding(horizontal = 8.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(
                if (indent == 0) "$index." else "↳",
                fontSize = 10.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = Palette.accent
            )
            Column(Modifier.weight(1f)) {
                Text(label, fontSize = 11.5.sp, color = Palette.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (summaryParam.isNotBlank()) {
                    Text(summaryParam, fontSize = 10.5.sp, color = Palette.textDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            Text(step.type, fontSize = 10.5.sp, fontFamily = FontFamily.Monospace, color = Palette.textDim)
        }
        step.children.forEachIndexed { cIdx, child ->
            AiStepPreviewRow(index = cIdx + 1, step = child, indent = indent + 1)
        }
    }
}

@Composable
internal fun ModelChipsRow(state: StudioState, pid: LlmProviderId) {
    val err = state.llmModelsError[pid]
    if (!err.isNullOrBlank()) {
        Text("拉取失败：$err", fontSize = 10.5.sp, color = Palette.warn)
    }
    val models = state.llmModelOptions[pid].orEmpty()
    if (models.isEmpty()) return

    var query by remember(pid, models) { mutableStateOf("") }
    var dialogOpen by remember(pid) { mutableStateOf(false) }

    val cfg = state.llmConfig
    val currentId = when (pid) {
        LlmProviderId.GEMINI -> cfg.geminiModel
        LlmProviderId.OPENAI_COMPATIBLE -> cfg.openAiModel
        LlmProviderId.OLLAMA -> cfg.ollamaModel
        LlmProviderId.LMSTUDIO -> cfg.lmStudioModel
        else -> ""
    }.trim()

    val filtered = remember(models, query) {
        val kw = query.trim().lowercase()
        if (kw.isEmpty()) models
        else models.filter { m ->
            m.id.lowercase().contains(kw) || m.displayName.lowercase().contains(kw)
        }
    }

    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(Palette.panelAlt)
            .border(1.dp, Palette.borderSoft, RoundedCornerShape(8.dp))
            .padding(8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(
                if (query.isBlank()) "共拉取到 ${models.size} 个模型（可上下滑动或搜索选取）"
                else "筛选命中 ${filtered.size} / ${models.size} 个模型",
                fontSize = 10.5.sp,
                fontWeight = FontWeight.Medium,
                color = Palette.textDim,
                modifier = Modifier.weight(1f)
            )
            if (models.size > 6) {
                SmallButton("展开全选") { dialogOpen = true }
            }
        }

        if (models.size > 6) {
            InlineField(
                value = query,
                onValueChange = { query = it },
                placeholder = "搜索模型名（如 2.5 / flash / pro / deepseek）",
                mono = true,
                modifier = Modifier.fillMaxWidth()
            )
        }

        if (filtered.isEmpty()) {
            Text("没有匹配「$query」的模型，请清空关键词重试", fontSize = 10.5.sp, color = Palette.warn)
        } else {
            val listHeight = (filtered.size * 44).coerceIn(48, 240).dp
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(listHeight),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                items(filtered, key = { it.id }) { m ->
                    val active = currentId.equals(m.id, ignoreCase = true)
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(6.dp))
                            .background(if (active) Palette.accent.copy(alpha = 0.14f) else Palette.card)
                            .border(
                                1.dp,
                                if (active) Palette.accent else Palette.borderSoft,
                                RoundedCornerShape(6.dp)
                            )
                            .clickable { state.selectLlmModel(pid, m.id) }
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                m.id,
                                fontSize = 11.sp,
                                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                                fontFamily = FontFamily.Monospace,
                                color = if (active) Palette.accent else Palette.text,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            if (m.displayName.isNotBlank() && !m.displayName.equals(m.id, ignoreCase = true)) {
                                Text(
                                    m.displayName,
                                    fontSize = 10.5.sp,
                                    color = Palette.textDim,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        if (active) {
                            Text("✓ 当前", fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold, color = Palette.ok)
                        }
                    }
                }
            }
        }
    }

    if (dialogOpen) {
        AlertDialog(
            onDismissRequest = { dialogOpen = false },
            title = {
                Text("选择模型（共 ${models.size} 个）", fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            },
            text = {
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    InlineField(
                        value = query,
                        onValueChange = { query = it },
                        placeholder = "搜索模型名或关键词…",
                        mono = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (filtered.isEmpty()) {
                        Text("无匹配模型", fontSize = 11.sp, color = Palette.warn)
                    } else {
                        LazyColumn(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 120.dp, max = 380.dp),
                            verticalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            items(filtered, key = { it.id }) { m ->
                                val active = currentId.equals(m.id, ignoreCase = true)
                                Row(
                                    Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(7.dp))
                                        .background(if (active) Palette.accent.copy(alpha = 0.14f) else Palette.panelAlt)
                                        .border(
                                            1.dp,
                                            if (active) Palette.accent else Palette.borderSoft,
                                            RoundedCornerShape(7.dp)
                                        )
                                        .clickable {
                                            state.selectLlmModel(pid, m.id)
                                            dialogOpen = false
                                        }
                                        .padding(horizontal = 10.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Column(Modifier.weight(1f)) {
                                        Text(
                                            m.id,
                                            fontSize = 11.5.sp,
                                            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                                            fontFamily = FontFamily.Monospace,
                                            color = if (active) Palette.accent else Palette.text
                                        )
                                        if (m.displayName.isNotBlank() && !m.displayName.equals(m.id, ignoreCase = true)) {
                                            Text(m.displayName, fontSize = 10.5.sp, color = Palette.textDim)
                                        }
                                    }
                                    if (active) {
                                        Text("✓", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Palette.ok)
                                    }
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                SmallButton("关闭") { dialogOpen = false }
            }
        )
    }
}
