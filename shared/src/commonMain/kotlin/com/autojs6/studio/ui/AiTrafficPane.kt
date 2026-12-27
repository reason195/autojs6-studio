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
@Composable
fun AiTrafficPane(state: StudioState, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier.verticalScroll(rememberScrollState()).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        SectionTabs(
            tabs = listOf(
                "ai" to "AI 生成与修错",
                "traffic" to "ProxyPin 抓包"
            ),
            selected = state.aiPaneSubTab,
            onSelect = { state.aiPaneSubTab = it }
        )

        if (state.aiPaneSubTab == "ai") {
            AiWorkflowSubPane(state)
        } else {
            ProxyPinTrafficSubPane(state)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AiWorkflowSubPane(state: StudioState) {
    var modelConfigOpen by remember { mutableStateOf(false) }
    var advancedOptionsOpen by remember { mutableStateOf(false) }

    // 1. 零代码一句话生成主卡
    StudioCard {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Column(Modifier.weight(1f)) {
                Text("AI 零代码脚本生成", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = Palette.text)
                Text("描述需求 → 生成/控机探索 → 审阅人话步骤 → 一键写入画布", fontSize = 11.sp, color = Palette.textDim)
            }
            val currentPlan = state.aiWorkflowPlan
            when {
                state.aiWorkflowBusy -> Badge("规划中", BadgeKind.RUN)
                state.aiAgentRunning -> Badge("控机中", BadgeKind.RUN)
                currentPlan != null -> Badge("${currentPlan.steps.size} 步", BadgeKind.OK)
            }
        }

        val needsModelKey = when (state.llmProvider) {
            LlmProviderId.GEMINI -> state.llmConfig.geminiApiKey.isBlank()
            LlmProviderId.OPENAI_COMPATIBLE -> state.llmConfig.openAiBaseUrl.isBlank() || state.llmConfig.openAiApiKey.isBlank()
            LlmProviderId.AUTO -> state.llmConfig.geminiApiKey.isBlank() &&
                (state.llmConfig.openAiBaseUrl.isBlank() || state.llmConfig.openAiApiKey.isBlank())
            LlmProviderId.OLLAMA, LlmProviderId.LMSTUDIO -> false
        }
        if (needsModelKey) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(Palette.panelAlt)
                    .border(1.dp, Palette.warn.copy(alpha = 0.45f), RoundedCornerShape(8.dp))
                    .padding(horizontal = 10.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    "请先配置外部模型（或改选本机 Ollama / LM Studio），未配置时请点「模型配置」填写。",
                    fontSize = 10.5.sp,
                    color = Palette.warn,
                    modifier = Modifier.weight(1f)
                )
                SmallButton("模型配置") { modelConfigOpen = true }
            }
        }

        // 未连真机 / 已感知页面上下文的友好引导条
        if (state.bridgeUrl.isBlank()) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(Palette.panelAlt)
                    .border(1.dp, Palette.borderSoft, RoundedCornerShape(8.dp))
                    .padding(horizontal = 10.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    "未连接真机：仍可直接生成离线脚本；如需自动读屏幕控件或 AI 控机，请先连真机。",
                    fontSize = 10.5.sp,
                    color = Palette.textDim,
                    modifier = Modifier.weight(1f)
                )
                SmallButton("去连接真机") {
                    state.showPane(Pane.DEVICE)
                    state.mobileSheet = MobileSheet.DEVICE
                }
            }
        } else if (state.stepAllBoundsNodes.isNotEmpty() || state.stepDeepLinks.isNotEmpty()) {
            val ctxParts = buildList {
                if (state.stepAllBoundsNodes.isNotEmpty()) add("当前页 ${state.stepAllBoundsNodes.size} 个控件")
                if (state.stepDeepLinks.isNotEmpty()) add("${state.stepDeepLinks.size} 条深链")
            }
            Text(
                "已连接真机（已感知${ctxParts.joinToString(" · ")}）",
                fontSize = 10.5.sp,
                color = Palette.ok
            )
        }

        // 生成模式切换
        SectionTabs(
            tabs = AiGenMode.entries.map { it.name to when (it) {
                AiGenMode.CREATE_FULL -> "全新生成"
                AiGenMode.APPEND_STEPS -> "追加步骤"
                AiGenMode.FIX_CURRENT -> "修当前脚本"
            } },
            selected = state.aiWorkflowMode.name,
            onSelect = { name ->
                AiGenMode.entries.firstOrNull { it.name == name }?.let { state.aiWorkflowMode = it }
            }
        )

        // 「修当前脚本」模式下，直观展示采集到的真实工程、报错日志与静态诊断上下文
        if (state.aiWorkflowMode == AiGenMode.FIX_CURRENT) {
            val curSteps = state.repo.current.root.children["body"].orEmpty().size
            val curModules = state.repo.current.modules.size
            val activeLogs = state.deviceLog
            // 重组不扫上千条日志：remember 按 activeLogs 重算。
            val errLogs = remember(activeLogs) { activeLogs.filter {
                it.level == "error" || it.level == "warn" ||
                    it.msg.contains("失败") || it.msg.contains("未找到") ||
                    it.msg.contains("超时") || it.msg.contains("找不到") ||
                    it.msg.contains("error", true) || it.msg.contains("exception", true)
            } }
            val diagCount = state.issues.size
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(Palette.panelAlt)
                    .border(1.dp, Palette.borderSoft, RoundedCornerShape(8.dp))
                    .padding(horizontal = 10.dp, vertical = 7.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Text(
                    "待修复工程：主流程 $curSteps 步 · 模块 $curModules 个 · 报错日志 ${errLogs.size} 条 · 静态诊断 $diagCount 条",
                    fontSize = 10.5.sp,
                    fontWeight = FontWeight.Medium,
                    color = Palette.text
                )
                val latestErr = errLogs.lastOrNull()?.msg?.trim().orEmpty()
                if (latestErr.isNotBlank()) {
                    Text(
                        "最近报错：${latestErr.take(120)}",
                        fontSize = 10.5.sp,
                        color = Palette.warn,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                } else if (diagCount > 0) {
                    val firstDiag = state.issues.first()
                    val diagDetail = firstDiag.hint.ifBlank { firstDiag.plainReason }
                    Text(
                        if (diagDetail.isNotBlank()) "静态诊断：${firstDiag.title} — $diagDetail" else "静态诊断：${firstDiag.title}",
                        fontSize = 10.5.sp,
                        color = Palette.warn,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                } else {
                    Text(
                        "尚未捕获到运行报错；可先到「运行 → 发送到真机」跑一遍再点「AI 修复」，或直接在下方写明要修的步骤。",
                        fontSize = 10.5.sp,
                        color = Palette.textDim
                    )
                }
            }
        }

        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            InlineField(
                value = state.aiWorkflowPrompt,
                onValueChange = { state.aiWorkflowPrompt = it },
                placeholder = when (state.aiWorkflowMode) {
                    AiGenMode.FIX_CURRENT -> "补充说明哪一步失败或想要怎么修（可留空，默认按报错日志与真机当前控件自动修复）"
                    AiGenMode.APPEND_STEPS -> "描述要追加到当前流程末尾的下一步操作"
                    AiGenMode.CREATE_FULL -> "描述具体要操作的 App 页面与步骤，例如：打开京东领京豆，点击去完成并等待倒计时返回"
                },
                modifier = Modifier.weight(1f)
            )
            if (state.aiWorkflowPrompt.isNotBlank() && !state.aiWorkflowBusy) {
                SmallButton("清空") { state.aiWorkflowPrompt = "" }
            }
        }

        // 核心主操作区：去掉假大空预设话术，只保留真实可执行的动作与一级模型配置入口
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            val primaryLabel = when {
                state.aiWorkflowBusy && state.aiWorkflowMode == AiGenMode.FIX_CURRENT -> "正在诊断修复…"
                state.aiWorkflowBusy -> "AI 规划中…"
                state.aiWorkflowMode == AiGenMode.FIX_CURRENT -> "诊断并修复当前脚本"
                state.aiWorkflowMode == AiGenMode.APPEND_STEPS -> "➕ 生成追加步骤"
                else -> "生成积木步骤"
            }
            SmallButton(
                primaryLabel,
                primary = true,
                enabled = !state.aiWorkflowBusy && !state.aiAgentRunning
            ) {
                state.requestAiWorkflowGenerate()
            }
            if (state.aiAgentRunning) {
                SmallButton("⏹ 紧急停止控机", primary = true) {
                    state.stopAiDeviceAgent()
                }
            } else {
                SmallButton(
                    "AI 控机探索",
                    enabled = !state.aiWorkflowBusy
                ) {
                    state.requestAiDeviceAgentExplore()
                }
            }
            SmallButton(if (modelConfigOpen) "收起模型" else "模型配置") {
                modelConfigOpen = !modelConfigOpen
            }
            SmallButton(if (advancedOptionsOpen) "⚙️ 收起选项" else "⚙️ 上下文选项") {
                advancedOptionsOpen = !advancedOptionsOpen
            }
        }

        val optionSummary = buildString {
            append(if (state.aiIncludeScreenContext) "读屏幕✓" else "读屏幕✗")
            append(" · ")
            append(if (state.aiIncludeTrafficContext) "抓包深链✓" else "抓包深链✗")
            append(" · ")
            append("控机${if (state.aiAgentUseVision) "截屏✓" else "纯文本"}(${state.aiAgentMaxSteps}步)")
            append(" · ")
            append(state.llmProvider.label.substringBefore("（"))
        }
        Text(
            "当前配置：$optionSummary",
            fontSize = 10.5.sp,
            color = Palette.textDim,
            modifier = Modifier
                .fillMaxWidth()
                .clickable { advancedOptionsOpen = !advancedOptionsOpen }
        )

        if (advancedOptionsOpen) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(Palette.panelAlt)
                    .border(1.dp, Palette.borderSoft, RoundedCornerShape(8.dp))
                    .padding(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    TinyToggle("自动读真机画面", state.aiIncludeScreenContext) { state.aiIncludeScreenContext = it }
                    TinyToggle("结合抓包深链", state.aiIncludeTrafficContext) { state.aiIncludeTrafficContext = it }
                    TinyToggle("控机附带截屏(多模态)", state.aiAgentUseVision) { state.aiAgentUseVision = it }
                }
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text("控机步数上限：", fontSize = 10.5.sp, color = Palette.textDim, modifier = Modifier.align(Alignment.CenterVertically))
                    listOf(8, 12, 20).forEach { limit ->
                        SmallButton(
                            "${limit}步",
                            primary = state.aiAgentMaxSteps == limit,
                            enabled = !state.aiAgentRunning
                        ) { state.aiAgentMaxSteps = limit }
                    }
                    if (!state.aiAgentRunning) {
                        SmallButton(
                            "真机试跑并修错",
                            enabled = !state.aiWorkflowBusy
                        ) {
                            state.requestAiAutoVerifyRepair()
                        }
                    }
                }
            }
        }

        if (state.aiWorkflowStatus.isNotBlank()) {
            Text(
                state.aiWorkflowStatus,
                fontSize = 11.sp,
                color = when {
                    state.aiWorkflowStatus.startsWith("⚠") || state.aiWorkflowStatus.contains("失败") || state.aiWorkflowStatus.contains("拦截") -> Palette.warn
                    state.aiWorkflowStatus.startsWith("✓") -> Palette.ok
                    else -> Palette.info
                }
            )
        }

        if (state.aiAgentStatus.isNotBlank()) {
            Text(
                state.aiAgentStatus,
                fontSize = 11.sp,
                color = when {
                    state.aiAgentStatus.startsWith("✓") -> Palette.ok
                    state.aiAgentStatus.startsWith("⚠") || state.aiAgentStatus.contains("失败") || state.aiAgentStatus.contains("中断") -> Palette.warn
                    else -> Palette.info
                }
            )
        }

        // 云端控机/自动修复启动前确认门禁
        state.pendingAiAgentCloudConfirm?.let { note ->
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(Palette.codeBg)
                    .border(1.dp, Palette.accent.copy(alpha = 0.55f), RoundedCornerShape(8.dp))
                    .padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text("AI 控机云端外发与授权确认", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = Palette.text)
                Text(note, fontSize = 10.5.sp, color = Palette.textDim)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SmallButton("确认授权并启动", primary = true, enabled = !state.aiAgentRunning) {
                        state.confirmAiAgentCloudStart()
                    }
                    SmallButton("取消") { state.cancelAiAgentCloudStart() }
                }
            }
        }

        // 高危动作人工审批卡（命中支付/下单/删除/授权等强制暂停）
        state.aiAgentPendingApproval?.let { req ->
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(Palette.warn.copy(alpha = 0.12f))
                    .border(1.dp, Palette.warn, RoundedCornerShape(8.dp))
                    .padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text("⚠ 第 ${req.stepIndex} 步高危操作拦截 · 需您确认", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = Palette.warn)
                Text("拟执行：${req.targetPreview}", fontSize = 11.sp, fontWeight = FontWeight.Medium, color = Palette.text)
                Text("拦截原因：${req.reason}", fontSize = 10.5.sp, color = Palette.textDim)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SmallButton("⛔ 拒绝并安全停止", primary = true) { state.approveAiAgentStep(false) }
                    SmallButton("✅ 允许仅执行这一步") { state.approveAiAgentStep(true) }
                }
            }
        }

        // AI 控机实时步骤时间线（支持中途随时固化已走通轨迹为离线脚本）
        if (state.aiAgentTraces.isNotEmpty()) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(Palette.panelAlt)
                    .border(1.dp, Palette.borderSoft, RoundedCornerShape(8.dp))
                    .padding(8.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "AI 控机轨迹（已执行 ${state.aiAgentTraces.size} 步）",
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = Palette.text,
                        modifier = Modifier.weight(1f)
                    )
                    if (!state.aiAgentRunning && state.aiAgentTraces.any { it.ok }) {
                        SmallButton("固化为离线脚本") { state.compileAiAgentTracesNow() }
                    }
                }
                state.aiAgentTraces.takeLast(12).forEach { t ->
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(6.dp))
                            .background(Palette.card)
                            .padding(horizontal = 8.dp, vertical = 5.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(
                                "${t.stepIndex}.",
                                fontSize = 10.5.sp,
                                fontWeight = FontWeight.Bold,
                                color = if (t.ok) Palette.ok else Palette.warn
                            )
                            Text(t.title, fontSize = 11.sp, fontWeight = FontWeight.Medium, color = Palette.text, modifier = Modifier.weight(1f))
                            Text(t.action.label, fontSize = 10.5.sp, color = Palette.textDim)
                        }
                        if (t.thought.isNotBlank()) {
                            Text("思考：${t.thought}", fontSize = 10.5.sp, color = Palette.textDim, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                        val locInfo = buildString {
                            if (t.selectorValue.isNotBlank()) {
                                append("${t.selectorBy}(\"${t.selectorValue.take(18)}\")")
                                if (t.selectorCompass.isNotBlank()) append(" ↑${t.selectorCompass}")
                            } else if (t.resultSummary.isNotBlank()) {
                                append(t.resultSummary.take(60))
                            }
                        }
                        if (locInfo.isNotBlank()) {
                            Text(locInfo, fontSize = 10.5.sp, fontFamily = FontFamily.Monospace, color = Palette.info, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }

        // 自动试跑修复轮次日志
        if (state.aiAgentRepairLogs.isNotEmpty()) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(Palette.codeBg)
                    .padding(8.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Text("真机自动试跑修复记录", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = Palette.text)
                state.aiAgentRepairLogs.forEach { line ->
                    Text("• $line", fontSize = 10.5.sp, color = Palette.textDim)
                }
            }
        }

        // 云端脱敏预览确认门禁
        state.pendingAiWorkflowPreview?.let { preview ->
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(Palette.codeBg)
                    .border(1.dp, Palette.accent.copy(alpha = 0.5f), RoundedCornerShape(8.dp))
                    .padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text("云端外发前脱敏确认", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = Palette.text)
                Text(
                    preview,
                    fontSize = 10.5.sp,
                    fontFamily = FontFamily.Monospace,
                    color = Palette.textDim,
                    maxLines = 12,
                    overflow = TextOverflow.Ellipsis
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SmallButton("确认发送云端并生成", primary = true, enabled = !state.aiWorkflowBusy) {
                        state.confirmAiWorkflowCloudSend()
                    }
                    SmallButton("取消") { state.cancelAiWorkflowCloudSend() }
                }
            }
        }
    }

    // P2/P3/P4：诊断多方案修复、AI 测试工程师、会话与来源追踪
    AiDiagnosisPlansCard(state)
    AiTestEngineerCard(state)
    AiSessionLogCard(state)

    // 2. AI 生成结果（纯人话步骤卡片，零代码即可审阅与一键应用）
    val plan = state.aiWorkflowPlan
    if (plan == null && !state.aiWorkflowBusy && !state.aiAgentRunning) {
        Text(
            "提示：输入具体需求或切换到「修当前脚本」后点击主按钮，生成的步骤清单会显示在这里，审阅无误后再写入画布。",
            fontSize = 11.sp,
            color = Palette.textDim,
            modifier = Modifier.padding(horizontal = 4.dp)
        )
    }
    plan?.let { p ->
        val isFallbackDraft = p.fallbackFromError.isNotBlank()
        val isFixPlan = state.aiWorkflowPlanMode == AiGenMode.FIX_CURRENT
        StudioCard(accentBorder = if (isFallbackDraft) Palette.warn.copy(alpha = 0.6f) else Palette.ok.copy(alpha = 0.45f)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    if (isFixPlan) "修复方案 · ${p.projectName}" else "${p.projectName}",
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = Palette.text,
                    modifier = Modifier.weight(1f)
                )
                Badge(
                    if (isFallbackDraft) "离线兜底" else p.providerUsed.label.substringBefore("（"),
                    if (isFallbackDraft) BadgeKind.WARN else BadgeKind.OK
                )
            }
            Text(p.summary, fontSize = 11.5.sp, color = Palette.textDim)
            if (isFixPlan) {
                val oldCount = state.repo.current.root.children["body"].orEmpty().size
                val modCount = state.repo.current.modules.size
                Text(
                    "改动预览：主流程 $oldCount 步 → 修复后 ${p.steps.size} 步（自动保留 $modCount 个模块与安全护栏）",
                    fontSize = 10.5.sp,
                    color = Palette.info
                )
                // C3：步骤级 Diff 审阅
                val diff = remember(p, state.repo.current) {
                    com.autojs6.studio.ai.AiPlanDiff.diff(state.repo.current.root.children["body"].orEmpty(), p.steps)
                }
                Text(diff.badge, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, color = Palette.text)
                diff.changes.take(12).forEach { c ->
                    val (sign, color) = when (c.kind) {
                        com.autojs6.studio.ai.StepChange.Kind.ADDED -> "+" to Palette.ok
                        com.autojs6.studio.ai.StepChange.Kind.MODIFIED -> "~" to Palette.warn
                        com.autojs6.studio.ai.StepChange.Kind.REMOVED -> "-" to Palette.err
                    }
                    val detail = when (c.kind) {
                        com.autojs6.studio.ai.StepChange.Kind.MODIFIED -> "${c.before} → ${c.after}"
                        com.autojs6.studio.ai.StepChange.Kind.ADDED -> c.after
                        com.autojs6.studio.ai.StepChange.Kind.REMOVED -> c.before
                    }
                    Text("$sign ${c.type}  $detail", fontSize = 10.5.sp, color = color, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                if (diff.changes.size > 12) Text("…另有 ${diff.changes.size - 12} 处改动", fontSize = 10.5.sp, color = Palette.textDim)
            }

            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                p.steps.forEachIndexed { idx, step ->
                    AiStepPreviewRow(index = idx + 1, step = step, indent = 0)
                }
            }

            if (p.tips.isNotEmpty()) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(6.dp))
                        .background(Palette.panelAlt)
                        .padding(8.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    p.tips.forEach { tip ->
                        Text("$tip", fontSize = 10.5.sp, color = Palette.textDim)
                    }
                }
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (isFixPlan) {
                    var confirming by remember(p) { mutableStateOf(false) }
                    SmallButton("审阅并应用修复", primary = true, enabled = !state.running && !state.anyAiBusy()) {
                        confirming = true
                    }
                    SmallButton("放弃方案") {
                        state.aiWorkflowPlan = null
                        state.aiWorkflowPlanBaseline = null
                        state.aiWorkflowStatus = "已放弃修复，画布未改变"
                    }
                    if (confirming) AlertDialog(
                        onDismissRequest = { confirming = false },
                        containerColor = Palette.card,
                        title = { Text("替换当前主流程？", color = Palette.text) },
                        text = {
                            Text("将用审阅过的 ${p.steps.size} 个步骤替换主流程，保留模块与安全护栏。可撤销。确认后进入运行页，需手动运行才能在手机上复测。", color = Palette.text)
                        },
                        confirmButton = {
                            SmallButton("确认应用", primary = true) {
                                confirming = false
                                state.applyAiWorkflowPlan(AiGenMode.FIX_CURRENT)
                            }
                        },
                        dismissButton = { SmallButton("返回审阅") { confirming = false } }
                    )
                } else {
                    SmallButton("✅ 替换画布并去试跑", primary = true) {
                        state.applyAiWorkflowPlan(AiGenMode.CREATE_FULL)
                    }
                    SmallButton("➕ 追加到当前流程") {
                        state.applyAiWorkflowPlan(AiGenMode.APPEND_STEPS)
                    }
                }
            }
        }
    }

    // 3. 大模型通道与密钥配置（折叠，支持 Gemini / OpenAI 兼容 / Ollama / LM Studio）
    CollapsibleCard(
        title = "大模型引擎配置",
        subtitle = "当前：${state.llmProvider.label}（请先配置外部模型，未配置时点此展开填写）",
        expanded = modelConfigOpen,
        onToggle = { modelConfigOpen = !modelConfigOpen }
    ) {
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            LlmProviderId.entries.forEach { pid ->
                SmallButton(
                    pid.label.substringBefore("（"),
                    primary = state.llmProvider == pid
                ) { state.updateLlmProvider(pid) }
            }
        }

        val cfg = state.llmConfig
        when (state.llmProvider) {
            LlmProviderId.GEMINI, LlmProviderId.AUTO -> {
                Text("Google Gemini（推荐，支持多模态看图控机）", fontSize = 11.sp, fontWeight = FontWeight.Medium, color = Palette.text)
                Text(
                    "额度说明：走独立 Gemini API（Google AI Studio 免费层可直接试用；Google AI Pro 会员可在 AI Studio 领取月度 Cloud Credits 抵扣，固化后的脚本完全离线运行不耗额度）。",
                    fontSize = 10.5.sp,
                    color = Palette.textDim
                )
                InlineField(
                    value = cfg.geminiApiKey,
                    onValueChange = { state.updateLlmConfig(cfg.copy(geminiApiKey = it)) },
                    placeholder = "Gemini API Key（仅存本机安全凭据）",
                    mono = true,
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth()
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    InlineField(
                        value = cfg.geminiModel,
                        onValueChange = { state.updateLlmConfig(cfg.copy(geminiModel = it)) },
                        placeholder = "如 gemini-2.5-flash",
                        mono = true,
                        modifier = Modifier.weight(1f)
                    )
                    SmallButton(if (state.llmModelsLoading == LlmProviderId.GEMINI) "拉取中…" else "拉取模型") {
                        state.fetchLlmModels(LlmProviderId.GEMINI)
                    }
                }
                ModelChipsRow(state, LlmProviderId.GEMINI)
            }
            LlmProviderId.OPENAI_COMPATIBLE -> {
                Text("OpenAI 兼容接口（DeepSeek / 硅基流动 / 智谱 / OpenAI）", fontSize = 11.sp, fontWeight = FontWeight.Medium, color = Palette.text)
                InlineField(
                    value = cfg.openAiBaseUrl,
                    onValueChange = { state.updateLlmConfig(cfg.copy(openAiBaseUrl = it)) },
                    placeholder = "Base URL，如 https://api.deepseek.com/v1",
                    mono = true,
                    modifier = Modifier.fillMaxWidth()
                )
                InlineField(
                    value = cfg.openAiApiKey,
                    onValueChange = { state.updateLlmConfig(cfg.copy(openAiApiKey = it)) },
                    placeholder = "API Key",
                    mono = true,
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth()
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    InlineField(
                        value = cfg.openAiModel,
                        onValueChange = { state.updateLlmConfig(cfg.copy(openAiModel = it)) },
                        placeholder = "模型名，如 deepseek-chat / gpt-4o-mini",
                        mono = true,
                        modifier = Modifier.weight(1f)
                    )
                    SmallButton(if (state.llmModelsLoading == LlmProviderId.OPENAI_COMPATIBLE) "拉取中…" else "拉取模型") {
                        state.fetchLlmModels(LlmProviderId.OPENAI_COMPATIBLE)
                    }
                }
                ModelChipsRow(state, LlmProviderId.OPENAI_COMPATIBLE)
            }
            LlmProviderId.OLLAMA -> {
                Text("Ollama（本机离线大模型）", fontSize = 11.sp, fontWeight = FontWeight.Medium, color = Palette.text)
                AiLocalEndpointHint()
                InlineField(
                    value = cfg.ollamaBaseUrl,
                    onValueChange = { state.updateLlmConfig(cfg.copy(ollamaBaseUrl = it)) },
                    placeholder = "http://127.0.0.1:11434/v1",
                    mono = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    InlineField(
                        value = cfg.ollamaModel,
                        onValueChange = { state.updateLlmConfig(cfg.copy(ollamaModel = it)) },
                        placeholder = "如 qwen2.5:7b",
                        mono = true,
                        modifier = Modifier.weight(1f)
                    )
                    SmallButton(if (state.llmModelsLoading == LlmProviderId.OLLAMA) "拉取中…" else "拉取模型") {
                        state.fetchLlmModels(LlmProviderId.OLLAMA)
                    }
                }
                ModelChipsRow(state, LlmProviderId.OLLAMA)
            }
            LlmProviderId.LMSTUDIO -> {
                Text("LM Studio（本机离线大模型）", fontSize = 11.sp, fontWeight = FontWeight.Medium, color = Palette.text)
                AiLocalEndpointHint()
                InlineField(
                    value = cfg.lmStudioBaseUrl,
                    onValueChange = { state.updateLlmConfig(cfg.copy(lmStudioBaseUrl = it)) },
                    placeholder = "http://127.0.0.1:1234/v1",
                    mono = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    InlineField(
                        value = cfg.lmStudioModel,
                        onValueChange = { state.updateLlmConfig(cfg.copy(lmStudioModel = it)) },
                        placeholder = "local-model",
                        mono = true,
                        modifier = Modifier.weight(1f)
                    )
                    SmallButton(if (state.llmModelsLoading == LlmProviderId.LMSTUDIO) "拉取中…" else "拉取模型") {
                        state.fetchLlmModels(LlmProviderId.LMSTUDIO)
                    }
                }
                ModelChipsRow(state, LlmProviderId.LMSTUDIO)
            }
        }

        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            SmallButton(
                if (state.llmTestBusy) "测试中…" else "测试模型连通",
                primary = true,
                enabled = !state.llmTestBusy
            ) {
                state.testLlmConnection(state.llmProvider)
            }
            if (state.llmTestStatus.isNotBlank()) {
                Text(
                    state.llmTestStatus,
                    fontSize = 10.5.sp,
                    color = when {
                        state.llmTestStatus.startsWith("✓") -> Palette.ok
                        state.llmTestStatus.startsWith("⚠") -> Palette.warn
                        else -> Palette.info
                    },
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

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
private fun AiStepPreviewRow(index: Int, step: AiStepSpec, indent: Int) {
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
private fun ModelChipsRow(state: StudioState, pid: LlmProviderId) {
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
