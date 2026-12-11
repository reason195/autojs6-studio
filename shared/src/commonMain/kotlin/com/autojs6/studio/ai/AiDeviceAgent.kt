package com.autojs6.studio.ai

import com.autojs6.studio.catalog.CodeGen
import com.autojs6.studio.config.StudioAppIds
import com.autojs6.studio.model.Project
import com.autojs6.studio.picker.NodeSelectorEngine
import com.autojs6.studio.security.Redaction
import com.autojs6.studio.model.LayoutNode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

/**
 * AI 真机控机动作类型（严格枚举白名单，绝不执行任意 JS 代码）。
 */
enum class AgentActionType(val id: String, val label: String) {
    LAUNCH_APP("launch_app", "启动应用"),
    OPEN_URL("open_url", "打开深链/网址"),
    CLICK_NODE("click_node", "点击控件"),
    CLICK_XY("click_xy", "点击坐标"),
    INPUT_TEXT("input_text", "输入文字"),
    SWIPE("swipe", "滑动屏幕"),
    PRESS_KEY("press_key", "系统按键"),
    SLEEP("sleep", "等待"),
    DONE("done", "任务完成"),
    FAIL("fail", "任务终止");

    companion object {
        fun fromId(raw: String?): AgentActionType =
            entries.firstOrNull { it.id.equals(raw?.trim(), ignoreCase = true) } ?: FAIL
    }
}

/**
 * 真机当前观测快照（供大模型每步决策与轨迹固化使用）。
 */
data class AgentObservation(
    val packageName: String = "",
    val activityName: String = "",
    val appName: String = "",
    val screenWidth: Int = 1080,
    val screenHeight: Int = 2400,
    val nodes: List<LayoutNode> = emptyList(),
    val screenshotBase64: String? = null,
    val deepLinks: List<String> = emptyList(),
    val note: String = ""
)

/**
 * 大模型单步决策结果。
 */
data class AgentDecision(
    val action: AgentActionType,
    val thought: String = "",
    val label: String = "",
    val pkg: String = "",
    val url: String = "",
    val nodeIndex: Int? = null,
    val by: String = "",
    val value: String = "",
    val compass: String = "",
    val x: Int? = null,
    val y: Int? = null,
    val text: String = "",
    val direction: String = "up",
    val key: String = "back",
    val ms: Long = 1500L,
    val riskReason: String = "",
    val providerUsed: LlmProviderId = LlmProviderId.AUTO,
    val modelUsed: String = ""
)

/**
 * 发送给大模型的单步请求上下文。
 */
data class AgentStepRequest(
    val goal: String,
    val stepNumber: Int,
    val maxSteps: Int,
    val observation: AgentObservation,
    val indexedNodes: List<LayoutNode>,
    val history: List<AgentTraceEntry>,
    val provider: LlmProviderId = LlmProviderId.AUTO,
    val useVision: Boolean = true,
    val timeoutMs: Long = 60_000L
)

/**
 * 历史执行记录条目（用于 UI 展示、传给下一步上下文、以及最终固化为离线脚本）。
 */
data class AgentTraceEntry(
    val stepIndex: Int,
    val action: AgentActionType,
    val title: String,
    val thought: String,
    val resultSummary: String,
    val ok: Boolean,
    val targetPkg: String = "",
    val targetUrl: String = "",
    val selectorBy: String = "",
    val selectorValue: String = "",
    val selectorCompass: String = "",
    val clickX: Int? = null,
    val clickY: Int? = null,
    val inputText: String = "",
    val swipeDirection: String = "",
    val pressKey: String = "",
    val waitMs: Long = 0L,
    val highRiskApproved: Boolean = false
)

/**
 * 高危动作人工审批请求。
 */
data class AgentApprovalRequest(
    val stepIndex: Int,
    val action: AgentActionType,
    val title: String,
    val reason: String,
    val targetPreview: String
)

/**
 * 真机脚本试跑结果（供自动试跑修复闭环判定成败）。
 */
data class AgentScriptRunResult(
    val ok: Boolean,
    val consoleLog: String,
    val errorSummary: String = "",
    val observationAfter: AgentObservation = AgentObservation()
)

/**
 * 探索结束后的完整结果。
 */
data class AgentRunOutcome(
    val completed: Boolean,
    val summary: String,
    val traces: List<AgentTraceEntry>,
    val compiledPlan: AiWorkflowPlan?,
    val targetPkg: String = "",
    val targetAppName: String = ""
)

/**
 * 自动试跑与自愈修复闭环结果。
 */
data class AgentRepairLoopOutcome(
    val succeeded: Boolean,
    val rounds: Int,
    val finalProject: Project,
    val lastPlan: AiWorkflowPlan?,
    val summary: String,
    val roundLogs: List<String>
)

/**
 * 抽象真机驱动：生产环境接入 McpClient + ProxyPinBridge，单元测试接入模拟多页设备。
 */
interface AgentDeviceDriver {
    suspend fun observe(includeScreenshot: Boolean): AgentObservation
    suspend fun launchApp(pkg: String): String
    suspend fun openDeepLink(url: String): String
    suspend fun clickNode(node: LayoutNode?, by: String, value: String, compass: String): String
    suspend fun clickXy(x: Int, y: Int): String
    suspend fun inputText(node: LayoutNode?, text: String): String
    suspend fun swipe(direction: String, screenWidth: Int, screenHeight: Int): String
    suspend fun pressKey(key: String): String
    suspend fun waitMs(ms: Long)
    suspend fun runScriptAndInspect(jsSource: String, scriptName: String, observeAfterMs: Long): AgentScriptRunResult
    suspend fun stopAllScripts()
}

/**
 * 独立于大模型的高危动作硬拦截护栏：
 * 任何支付、下单、转账、删除、注销、授权、验证码等高风险操作必须经用户明确点击「允许」才放行。
 */
object HighRiskActionGuard {
    private val HIGH_RISK_KEYWORDS = listOf(
        "立即支付", "确认支付", "去付款", "确认付款", "付款", "支付",
        "立即下单", "提交订单", "确认购买", "立即购买", "去结算", "结算",
        "转账", "提现", "充值", "发红包", "打赏",
        "永久删除", "彻底删除", "删除账号", "注销账号", "清空全部", "解除绑定", "解绑",
        "确认授权", "同意授权", "获取验证码", "发送验证码", "验证码",
        "卸载", "恢复出厂", "格式化"
    )

    fun detectRiskReason(decision: AgentDecision, targetNode: LayoutNode?): String? {
        if (decision.riskReason.isNotBlank()) return decision.riskReason.trim()
        // 打开链接不看“文案关键词”：屏幕文本可被注入。非 http(s) scheme（intent/file/content…）
        // 一律人工确认，避免页面文字诱导 AI 无确认拉起任意组件。
        if (decision.action == AgentActionType.OPEN_URL) {
            val scheme = decision.url.trim().substringBefore(':', "").lowercase()
            if (scheme != "http" && scheme != "https") {
                return "要打开非 http(s) 链接（${scheme.ifBlank { "空 scheme" }}），可能触发系统组件或本地文件，需人工确认"
            }
        }
        if (decision.action !in setOf(
                AgentActionType.CLICK_NODE,
                AgentActionType.CLICK_XY,
                AgentActionType.INPUT_TEXT,
                AgentActionType.OPEN_URL
            )
        ) {
            return null
        }
        val combined = buildString {
            append(decision.label).append(' ')
            append(decision.value).append(' ')
            append(decision.text).append(' ')
            append(decision.url).append(' ')
            if (targetNode != null) {
                append(targetNode.text).append(' ')
                append(targetNode.desc).append(' ')
                append(targetNode.id)
            }
        }
        val hit = HIGH_RISK_KEYWORDS.firstOrNull { kw -> combined.contains(kw, ignoreCase = true) }
        return hit?.let { "动作涉及敏感操作「$it」，需人工确认后才允许执行" }
    }
}

/**
 * 轨迹解析与固化工具：负责挑选候选节点、解析大模型 JSON 决策与编译可重复运行的离线脚本。
 */
object AiDeviceAgentEngine {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val returnBtnRe = Regex("立即返回|点击立即返回|已完成.*返回")

    /** 从整屏节点中挑出最多 40 个最适合大模型阅读和点选的关键控件（与下标一一对应）。 */
    fun selectIndexedNodes(allNodes: List<LayoutNode>, limit: Int = 40): List<LayoutNode> {
        val ranked = allNodes
            .filter { it.hasValidBounds && (it.locatable || it.clickable || it.isOcrOnly) }
            .distinctBy { listOf(it.text, it.desc, it.id, it.left / 12, it.top / 12, it.compassPath) }
            .sortedWith(
                compareByDescending<LayoutNode> { it.clickable && it.locatable }
                    .thenByDescending { it.locatable && it.compassPath.isNotEmpty() }
                    .thenByDescending { it.locatable }
                    .thenByDescending { it.isOcrOnly }
                    .thenBy { it.top }
                    .thenBy { it.left }
            )
        return ranked.take(limit)
    }

    /** 构造脱敏后的控件摘要 JSON 数组，供大模型按 `idx` 精准选择。 */
    fun buildIndexedNodesJson(indexed: List<LayoutNode>): JsonArray = buildJsonArray {
        indexed.forEachIndexed { idx, n ->
            add(buildJsonObject {
                put("idx", idx)
                if (n.text.isNotBlank()) put("text", n.text.take(40))
                if (n.desc.isNotBlank()) put("desc", n.desc.take(40))
                if (n.id.isNotBlank()) put("id", n.id.substringAfterLast('/').take(32))
                put("cls", n.shortClass)
                put("clickable", n.clickable)
                if (n.compassPath.isNotEmpty()) put("compass", n.compassPath)
                if (n.isOcrOnly) put("ocr", true)
                put("center", "${n.centerX},${n.centerY}")
            })
        }
    }

    /** 解析大模型返回的单步 JSON 决策；若包含明文密钥立即抛错拦截。 */
    fun parseDecisionJson(
        rawText: String,
        provider: LlmProviderId,
        model: String
    ): AgentDecision {
        val cleaned = LlmClient.extractJsonObjectText(rawText)
        val obj = json.parseToJsonElement(cleaned).jsonObject
        val leaked = Redaction.assertNoPlaintextSecrets(cleaned)
        if (leaked.isNotEmpty()) {
            throw IllegalArgumentException("模型单步决策包含疑似明文密钥(${leaked.joinToString()})，已拦截")
        }
        val action = AgentActionType.fromId(obj["action"]?.jsonPrimitive?.contentOrNull)
        return AgentDecision(
            action = action,
            thought = obj["thought"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty(),
            label = obj["label"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty(),
            pkg = obj["pkg"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty(),
            url = obj["url"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty(),
            nodeIndex = obj["nodeIndex"]?.jsonPrimitive?.intOrNull,
            by = obj["by"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty(),
            value = obj["value"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty(),
            compass = obj["compass"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty(),
            x = obj["x"]?.jsonPrimitive?.intOrNull,
            y = obj["y"]?.jsonPrimitive?.intOrNull,
            text = obj["text"]?.jsonPrimitive?.contentOrNull.orEmpty(),
            direction = obj["direction"]?.jsonPrimitive?.contentOrNull?.trim()?.lowercase()?.ifBlank { "up" } ?: "up",
            key = obj["key"]?.jsonPrimitive?.contentOrNull?.trim()?.lowercase()?.ifBlank { "back" } ?: "back",
            ms = (obj["ms"]?.jsonPrimitive?.longOrNull ?: 1500L).coerceIn(200L, 20_000L),
            riskReason = obj["riskReason"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty(),
            providerUsed = provider,
            modelUsed = model
        )
    }

    /**
     * 把真机已成功走通的控机轨迹固化为白名单安全积木蓝图（零 Token 离线可重复运行）。
     */
    fun compileTracesToPlan(
        goal: String,
        traces: List<AgentTraceEntry>,
        targetPkg: String,
        targetAppName: String,
        providerUsed: LlmProviderId,
        modelUsed: String
    ): AiWorkflowPlan {
        val okTraces = traces.filter { it.ok && it.action != AgentActionType.DONE && it.action != AgentActionType.FAIL }
        val steps = mutableListOf<AiStepSpec>()
        val resolvedPkg = targetPkg.ifBlank {
            okTraces.firstOrNull { it.targetPkg.isNotBlank() }?.targetPkg.orEmpty()
        }
        val appLabel = targetAppName.ifBlank {
            when (resolvedPkg) {
                "com.jingdong.app.mall" -> "京东"
                "com.taobao.taobao" -> "淘宝"
                else -> resolvedPkg.substringAfterLast('.').ifBlank { "目标应用" }
            }
        }

        steps += AiStepSpec(type = "autoWait", title = "等待无障碍服务就绪")
        steps += AiStepSpec(
            type = "kitBoot",
            title = "开启安全护栏（防误付/防跳出）",
            params = pMap(
                "name" to "${appLabel}AI控机脚本",
                "pkg" to resolvedPkg,
                "maxRuntimeMs" to 600000
            )
        )

        val firstAction = okTraces.firstOrNull()?.action
        if (resolvedPkg.isNotBlank() && firstAction != AgentActionType.LAUNCH_APP && firstAction != AgentActionType.OPEN_URL) {
            steps += AiStepSpec(
                type = "kitLaunch",
                title = "启动并切回 $appLabel"
            )
        }
        steps += AiStepSpec(type = "kitGuard", title = "关闭开屏或干扰弹窗")

        for (t in okTraces) {
            when (t.action) {
                AgentActionType.LAUNCH_APP -> {
                    val p = t.targetPkg.ifBlank { resolvedPkg }
                    if (p.isNotBlank()) {
                        if (p == resolvedPkg) {
                            steps += AiStepSpec(
                                type = "kitLaunch",
                                title = t.title.ifBlank { "启动应用" }
                            )
                        } else {
                            steps += AiStepSpec(
                                type = "launchPackage",
                                title = t.title.ifBlank { "启动应用 $p" },
                                params = pMap("pkg" to p, "wait" to 2500)
                            )
                        }
                    }
                }
                AgentActionType.OPEN_URL -> {
                    if (t.targetUrl.isNotBlank()) {
                        steps += AiStepSpec(
                            type = "openUrl",
                            title = t.title.ifBlank { "深链直达页面" },
                            params = pMap("url" to t.targetUrl)
                        )
                        steps += AiStepSpec(type = "sleep", title = "等待页面加载", params = pMap("ms" to 2500))
                    }
                }
                AgentActionType.CLICK_NODE -> {
                    if (t.selectorBy.isNotBlank() && t.selectorValue.isNotBlank()) {
                        val hasRecentDwell = steps.takeLast(3).any {
                            it.type == "kitWaitCountdown" ||
                                (it.type == "sleep" && (it.params["ms"]?.let { p -> p.content.toLongOrNull() ?: 0L } ?: 0L) >= 5000L)
                        }
                        if (returnBtnRe.containsMatchIn(t.selectorValue) && !hasRecentDwell) {
                            steps += AiStepSpec(
                                type = "kitWaitCountdown",
                                title = "等待倒计时归零并自动点击「立即返回」",
                                params = pMap("minDwellSec" to 12, "graceSec" to 2)
                            )
                        } else {
                            val kitBy = when (t.selectorBy) {
                                "text", "textContains" -> "text"
                                "desc", "descContains" -> "desc"
                                else -> null
                            }
                            val compassTag = if (t.selectorCompass.isNotBlank()) " (${t.selectorCompass})" else ""
                            if (kitBy != null) {
                                // 点击前自动补等待，提升实机抗网络抖动稳定性
                                steps += AiStepSpec(
                                    type = "kitWaitFor",
                                    title = "等待「${t.selectorValue.take(16)}」出现",
                                    params = pMap(
                                        "by" to kitBy,
                                        "match" to "contains",
                                        "value" to t.selectorValue,
                                        "timeoutMs" to 8000
                                    )
                                )
                                val clickParams = LinkedHashMap<String, JsonPrimitive>()
                                clickParams["by"] = JsonPrimitive(kitBy)
                                clickParams["match"] = JsonPrimitive("contains")
                                clickParams["value"] = JsonPrimitive(t.selectorValue)
                                if (t.selectorCompass.isNotBlank()) clickParams["compass"] = JsonPrimitive(t.selectorCompass)
                                steps += AiStepSpec(
                                    type = "kitClick",
                                    title = t.title.ifBlank { "安全点击「${t.selectorValue.take(14)}」$compassTag" },
                                    params = clickParams
                                )
                            } else {
                                // id / idMatches / className 等非 text/desc 定位自动使用 waitText + clickNode
                                steps += AiStepSpec(
                                    type = "waitText",
                                    title = "等待「${t.selectorValue.take(16)}」出现",
                                    params = pMap(
                                        "by" to t.selectorBy,
                                        "value" to t.selectorValue,
                                        "timeout" to 8000
                                    )
                                )
                                val clickParams = LinkedHashMap<String, JsonPrimitive>()
                                clickParams["by"] = JsonPrimitive(t.selectorBy)
                                clickParams["value"] = JsonPrimitive(t.selectorValue)
                                clickParams["timeout"] = JsonPrimitive(4000)
                                if (t.selectorCompass.isNotBlank()) clickParams["compass"] = JsonPrimitive(t.selectorCompass)
                                steps += AiStepSpec(
                                    type = "clickNode",
                                    title = t.title.ifBlank { "点击「${t.selectorValue.take(14)}」$compassTag" },
                                    params = clickParams
                                )
                            }
                            steps += AiStepSpec(type = "sleep", title = "等待界面响应", params = pMap("ms" to 1200))
                        }
                    } else if (t.clickX != null && t.clickY != null) {
                        steps += AiStepSpec(
                            type = "coordClick",
                            title = t.title.ifBlank { "点击位置 (${t.clickX},${t.clickY})" },
                            params = pMap("x" to t.clickX, "y" to t.clickY)
                        )
                        steps += AiStepSpec(type = "sleep", title = "等待界面响应", params = pMap("ms" to 1200))
                    }
                }
                AgentActionType.CLICK_XY -> {
                    if (t.clickX != null && t.clickY != null) {
                        steps += AiStepSpec(
                            type = "coordClick",
                            title = t.title.ifBlank { "点击坐标 (${t.clickX},${t.clickY})" },
                            params = pMap("x" to t.clickX, "y" to t.clickY)
                        )
                        steps += AiStepSpec(type = "sleep", title = "等待界面响应", params = pMap("ms" to 1000))
                    }
                }
                AgentActionType.INPUT_TEXT -> {
                    steps += AiStepSpec(
                        type = "setTextNode",
                        title = t.title.ifBlank { "输入文字" },
                        params = pMap(
                            "by" to t.selectorBy.ifBlank { "text" },
                            "value" to t.selectorValue,
                            "text" to t.inputText
                        )
                    )
                }
                AgentActionType.SWIPE -> {
                    val (x1, y1, x2, y2) = swipeCoords(t.swipeDirection)
                    steps += AiStepSpec(
                        type = "kitSwipe",
                        title = t.title.ifBlank { "护栏滑动屏幕(${t.swipeDirection})" },
                        params = pMap("x1" to x1, "y1" to y1, "x2" to x2, "y2" to y2, "dur" to 450)
                    )
                }
                AgentActionType.PRESS_KEY -> {
                    if (t.pressKey == "home") {
                        steps += AiStepSpec(type = "pressHome", title = "返回桌面")
                    } else {
                        steps += AiStepSpec(
                            type = "kitBack",
                            title = "护栏返回上一页（自动关挽留弹窗）",
                            params = pMap("dismissLeave" to true)
                        )
                    }
                    steps += AiStepSpec(type = "sleep", title = "等待返回稳定", params = pMap("ms" to 1000))
                }
                AgentActionType.SLEEP -> {
                    steps += AiStepSpec(
                        type = "sleep",
                        title = t.title.ifBlank { "等待 ${t.waitMs}ms" },
                        params = pMap("ms" to t.waitMs.coerceIn(300L, 30_000L))
                    )
                }
                AgentActionType.DONE, AgentActionType.FAIL -> Unit
            }
        }

        steps += AiStepSpec(type = "kitFinish", title = "汇总执行结果并安全结束", params = pMap("result" to "auto"))

        return AiWorkflowPlan(
            projectName = "${appLabel}AI控机脚本",
            summary = "已将 AI 真机实测走通的 ${okTraces.size} 步操作固化为离线安全积木（目标：${goal.take(40)}），后续直接离线运行无需消耗大模型额度。",
            steps = steps,
            tips = listOf(
                "每步控件点击均优先使用 NodeSelectorEngine 推导出的稳定选择器（含 compass 路径），不依赖易失效的裸坐标。",
                "已自动包裹 kitBoot 防误付/防跳出护栏，写入画布后可随时零代码调整参数。"
            ),
            providerUsed = providerUsed,
            modelUsed = modelUsed.ifBlank { "ai-device-agent" },
            routingNote = "由 AI 控机探索轨迹固化生成（${okTraces.size} 步真机实测动作）"
        )
    }

    /**
     * 执行「观察 → 大模型决策 → 高危护栏审批 → 真机控机 → 轨迹固化」完整闭环。
     */
    suspend fun runExploreLoop(
        goal: String,
        driver: AgentDeviceDriver,
        decideStep: suspend (AgentStepRequest) -> AgentDecision,
        maxSteps: Int = 12,
        provider: LlmProviderId = LlmProviderId.AUTO,
        useVision: Boolean = true,
        deepLinks: List<String> = emptyList(),
        onProgress: (String, List<AgentTraceEntry>) -> Unit = { _, _ -> },
        onRequestApproval: suspend (AgentApprovalRequest) -> Boolean = { false }
    ): AgentRunOutcome {
        val traces = mutableListOf<AgentTraceEntry>()
        val safeMax = maxSteps.coerceIn(1, 25)
        var lastPkg = ""
        var lastAppName = ""
        var lastProvider = provider
        var lastModel = ""
        var visionActive = useVision

        for (step in 1..safeMax) {
            currentCoroutineContext().ensureActive()
            onProgress("第 $step/$safeMax 步：正在观察真机画面与控件树…", traces.toList())
            val rawObs = driver.observe(includeScreenshot = visionActive)
            val obs = rawObs.copy(deepLinks = (rawObs.deepLinks + deepLinks).distinct().take(8))
            if (obs.packageName.isNotBlank() && !StudioAppIds.isStudio(obs.packageName)) {
                lastPkg = obs.packageName
                if (obs.appName.isNotBlank()) lastAppName = obs.appName
            }
            val indexed = selectIndexedNodes(obs.nodes)

            onProgress("第 $step/$safeMax 步：大模型正在分析界面并决策下一步…", traces.toList())
            val decision = try {
                decideStep(
                    AgentStepRequest(
                        goal = goal,
                        stepNumber = step,
                        maxSteps = safeMax,
                        observation = obs,
                        indexedNodes = indexed,
                        history = traces.toList(),
                        provider = provider,
                        useVision = visionActive
                    )
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // 若开启多模态看图后遇到纯文本模型报 400/不支持图片，自动降级为纯控件树重试一次
                if (visionActive) {
                    visionActive = false
                    onProgress("当前模型不支持图片输入，已自动切换为纯控件树模式重试…", traces.toList())
                    decideStep(
                        AgentStepRequest(
                            goal = goal,
                            stepNumber = step,
                            maxSteps = safeMax,
                            observation = obs.copy(screenshotBase64 = null),
                            indexedNodes = indexed,
                            history = traces.toList(),
                            provider = provider,
                            useVision = false
                        )
                    )
                } else {
                    throw e
                }
            }
            lastProvider = decision.providerUsed
            if (decision.modelUsed.isNotBlank()) lastModel = decision.modelUsed

            // 终止动作
            if (decision.action == AgentActionType.DONE) {
                traces += AgentTraceEntry(
                    stepIndex = step,
                    action = AgentActionType.DONE,
                    title = decision.label.ifBlank { "任务已完成" },
                    thought = decision.thought,
                    resultSummary = decision.thought.ifBlank { "目标已达成" },
                    ok = true
                )
                val plan = compileTracesToPlan(goal, traces, lastPkg, lastAppName, lastProvider, lastModel)
                onProgress("✓ AI 控机探索完成，已固化为 ${plan.steps.size} 步离线脚本", traces.toList())
                return AgentRunOutcome(
                    completed = true,
                    summary = decision.thought.ifBlank { "AI 已完成控机探索并固化离线脚本" },
                    traces = traces.toList(),
                    compiledPlan = plan,
                    targetPkg = lastPkg,
                    targetAppName = lastAppName
                )
            }
            if (decision.action == AgentActionType.FAIL) {
                traces += AgentTraceEntry(
                    stepIndex = step,
                    action = AgentActionType.FAIL,
                    title = decision.label.ifBlank { "停止探索" },
                    thought = decision.thought,
                    resultSummary = decision.thought.ifBlank { "遇到阻塞，停止控机" },
                    ok = false
                )
                val partialPlan = if (traces.any { it.ok }) {
                    compileTracesToPlan(goal, traces, lastPkg, lastAppName, lastProvider, lastModel)
                } else null
                onProgress("AI 停止探索：${decision.thought.ifBlank { "未找到可执行路径" }}", traces.toList())
                return AgentRunOutcome(
                    completed = false,
                    summary = decision.thought.ifBlank { "未找到可执行路径" },
                    traces = traces.toList(),
                    compiledPlan = partialPlan,
                    targetPkg = lastPkg,
                    targetAppName = lastAppName
                )
            }

            // 定位目标节点并解析高稳定性选择器（含 compass）
            val pickedNode = decision.nodeIndex?.let { idx -> indexed.getOrNull(idx) }
            val (resolvedBy, resolvedValue, resolvedCompass) = resolveBestSelector(pickedNode, obs.nodes, decision)

            // 高危动作硬护栏：命中支付/下单/删除/授权等必须暂停等待用户确认
            val riskReason = HighRiskActionGuard.detectRiskReason(decision, pickedNode)
            var approved = false
            if (riskReason != null) {
                val targetPreview = buildString {
                    append(decision.label.ifBlank { decision.action.label })
                    if (resolvedValue.isNotBlank()) append("「$resolvedValue」")
                    else if (decision.url.isNotBlank()) append(" ${decision.url.take(60)}")
                }
                onProgress("⚠ 拦截高危操作，等待人工确认：$riskReason", traces.toList())
                approved = onRequestApproval(
                    AgentApprovalRequest(
                        stepIndex = step,
                        action = decision.action,
                        title = decision.label.ifBlank { decision.action.label },
                        reason = riskReason,
                        targetPreview = targetPreview
                    )
                )
                if (!approved) {
                    traces += AgentTraceEntry(
                        stepIndex = step,
                        action = decision.action,
                        title = "已拒绝高危操作：${decision.label.ifBlank { decision.action.label }}",
                        thought = decision.thought,
                        resultSummary = "用户拒绝放行（$riskReason），已安全终止",
                        ok = false
                    )
                    val partialPlan = if (traces.any { it.ok }) {
                        compileTracesToPlan(goal, traces, lastPkg, lastAppName, lastProvider, lastModel)
                    } else null
                    onProgress("已按您的指令拦截高危动作并安全停止", traces.toList())
                    return AgentRunOutcome(
                        completed = false,
                        summary = "已拦截高危动作（$riskReason）并停止",
                        traces = traces.toList(),
                        compiledPlan = partialPlan,
                        targetPkg = lastPkg,
                        targetAppName = lastAppName
                    )
                }
            }

            // 执行真机动作
            val stepTitle = decision.label.ifBlank {
                when (decision.action) {
                    AgentActionType.CLICK_NODE -> "点击「${(resolvedValue.ifBlank { pickedNode?.label.orEmpty() }).take(14)}」"
                    AgentActionType.LAUNCH_APP -> "启动 ${decision.pkg}"
                    AgentActionType.OPEN_URL -> "打开深链"
                    AgentActionType.SWIPE -> "滑动(${decision.direction})"
                    AgentActionType.PRESS_KEY -> "按键(${decision.key})"
                    AgentActionType.SLEEP -> "等待 ${decision.ms}ms"
                    else -> decision.action.label
                }
            }
            onProgress("第 $step/$safeMax 步：正在执行「$stepTitle」…", traces.toList())

            val execResult = runCatching {
                when (decision.action) {
                    AgentActionType.LAUNCH_APP -> {
                        val p = decision.pkg.ifBlank { lastPkg }
                        require(p.isNotBlank()) { "缺少目标应用包名" }
                        lastPkg = p
                        driver.launchApp(p)
                    }
                    AgentActionType.OPEN_URL -> {
                        require(decision.url.isNotBlank()) { "缺少深链或网址" }
                        driver.openDeepLink(decision.url)
                    }
                    AgentActionType.CLICK_NODE -> {
                        driver.clickNode(pickedNode, resolvedBy, resolvedValue, resolvedCompass)
                    }
                    AgentActionType.CLICK_XY -> {
                        val cx = decision.x ?: pickedNode?.centerX ?: (obs.screenWidth / 2)
                        val cy = decision.y ?: pickedNode?.centerY ?: (obs.screenHeight / 2)
                        driver.clickXy(cx, cy)
                    }
                    AgentActionType.INPUT_TEXT -> {
                        driver.inputText(pickedNode, decision.text)
                    }
                    AgentActionType.SWIPE -> {
                        driver.swipe(decision.direction, obs.screenWidth, obs.screenHeight)
                    }
                    AgentActionType.PRESS_KEY -> {
                        driver.pressKey(decision.key)
                    }
                    AgentActionType.SLEEP -> {
                        driver.waitMs(decision.ms)
                        "已等待 ${decision.ms}ms"
                    }
                    AgentActionType.DONE, AgentActionType.FAIL -> ""
                }
            }.onFailure { if (it is CancellationException) throw it }

            val ok = execResult.isSuccess
            val resultSummary = execResult.getOrElse { "执行失败：${it.message ?: it::class.simpleName}" }
            traces += AgentTraceEntry(
                stepIndex = step,
                action = decision.action,
                title = stepTitle,
                thought = decision.thought,
                resultSummary = resultSummary.take(180),
                ok = ok,
                targetPkg = if (decision.action == AgentActionType.LAUNCH_APP) decision.pkg.ifBlank { lastPkg } else lastPkg,
                targetUrl = decision.url,
                selectorBy = resolvedBy,
                selectorValue = resolvedValue,
                selectorCompass = resolvedCompass,
                clickX = decision.x ?: pickedNode?.centerX,
                clickY = decision.y ?: pickedNode?.centerY,
                inputText = decision.text,
                swipeDirection = decision.direction,
                pressKey = decision.key,
                waitMs = decision.ms,
                highRiskApproved = approved
            )
            onProgress("第 $step/$safeMax 步${if (ok) "已执行" else "失败"}：$stepTitle", traces.toList())

            // 执行控机动作后短暂等待页面渲染稳定（非 sleep 动作）
            if (ok && decision.action != AgentActionType.SLEEP) {
                driver.waitMs(if (decision.action in setOf(AgentActionType.LAUNCH_APP, AgentActionType.OPEN_URL)) 1800L else 900L)
            }
        }

        val plan = if (traces.any { it.ok }) {
            compileTracesToPlan(goal, traces, lastPkg, lastAppName, lastProvider, lastModel)
        } else null
        onProgress("已达到最大步数上限（$safeMax 步），已整理现有轨迹为离线脚本", traces.toList())
        return AgentRunOutcome(
            completed = false,
            summary = "已执行 $safeMax 步（达到步数上限），可将已走通轨迹直接固化为脚本",
            traces = traces.toList(),
            compiledPlan = plan,
            targetPkg = lastPkg,
            targetAppName = lastAppName
        )
    }

    /**
     * 真机自动试跑与自愈修复闭环：
     * 下发真机运行 → 读取控制台日志与当前界面 → 若检测到报错/未找到控件则自动调用大模型修复并重跑（最多 maxRounds 轮）。
     */
    suspend fun runAutoVerifyAndRepairLoop(
        initialProject: Project,
        goal: String,
        driver: AgentDeviceDriver,
        generateRepairPlan: suspend (AiWorkflowRequest) -> AiWorkflowPlan,
        maxRounds: Int = 3,
        provider: LlmProviderId = LlmProviderId.AUTO,
        observeAfterMs: Long = 3500L,
        onProgress: (String) -> Unit = {}
    ): AgentRepairLoopOutcome {
        val safeRounds = maxRounds.coerceIn(1, 5)
        var current = initialProject
        var lastPlan: AiWorkflowPlan? = null
        val roundLogs = mutableListOf<String>()

        for (round in 1..safeRounds) {
            currentCoroutineContext().ensureActive()
            onProgress("第 $round/$safeRounds 轮：正在下发脚本到真机试跑并采集日志…")
            val js = CodeGen.code(current, markers = false)
            val runRes = driver.runScriptAndInspect(js, "${current.name}_verify_r$round.js", observeAfterMs)
            val errLine = runRes.errorSummary.ifBlank { extractFirstErrorFromLog(runRes.consoleLog) }

            if (runRes.ok && errLine.isBlank()) {
                val okMsg = "第 $round 轮真机试跑通过（控制台无报错/超时）"
                roundLogs += okMsg
                onProgress("✓ $okMsg")
                return AgentRepairLoopOutcome(
                    succeeded = true,
                    rounds = round,
                    finalProject = current,
                    lastPlan = lastPlan,
                    summary = okMsg,
                    roundLogs = roundLogs.toList()
                )
            }

            val failReason = errLine.ifBlank { "脚本未正常完成" }
            roundLogs += "第 $round 轮发现问题：$failReason"
            if (round >= safeRounds) {
                onProgress("已完成 $safeRounds 轮自动试跑修复，仍存在问题：$failReason")
                return AgentRepairLoopOutcome(
                    succeeded = false,
                    rounds = round,
                    finalProject = current,
                    lastPlan = lastPlan,
                    summary = "经过 $safeRounds 轮自动修复仍有报错：$failReason",
                    roundLogs = roundLogs.toList()
                )
            }

            onProgress("第 $round 轮检测到报错（${failReason.take(40)}），正在调用大模型结合最新真机控件自动修复…")
            val obs = runRes.observationAfter
            val repairReq = AiWorkflowRequest(
                prompt = goal.ifBlank { "修复当前脚本运行报错：$failReason" },
                mode = AiGenMode.FIX_CURRENT,
                appPackage = obs.packageName,
                appName = obs.appName,
                screenNodes = obs.nodes,
                deepLinks = obs.deepLinks,
                currentBlocksSummary = AiWorkflowBuilder.summarizeProjectBlocks(current),
                projectModulesSummary = AiWorkflowBuilder.summarizeProjectModules(current),
                diagnosticsSummary = AiWorkflowBuilder.summarizeDiagnostics(current),
                lastErrorLog = runRes.consoleLog.ifBlank { failReason }.take(3000),
                provider = provider
            )
            val plan = try {
                generateRepairPlan(repairReq)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val errMsg = "第 $round 轮外部模型调用失败，停止自动修复：${e.message ?: e::class.simpleName}"
                roundLogs += errMsg
                onProgress("⚠ $errMsg")
                return AgentRepairLoopOutcome(
                    succeeded = false,
                    rounds = round,
                    finalProject = current,
                    lastPlan = lastPlan,
                    summary = errMsg,
                    roundLogs = roundLogs.toList()
                )
            }
            lastPlan = plan
            if (plan.fallbackFromError.isNotBlank()) {
                val errMsg = "第 $round 轮外部模型调用失败，停止自动修复：${plan.fallbackFromError}"
                roundLogs += errMsg
                onProgress("⚠ $errMsg")
                return AgentRepairLoopOutcome(
                    succeeded = false,
                    rounds = round,
                    finalProject = current,
                    lastPlan = plan,
                    summary = errMsg,
                    roundLogs = roundLogs.toList()
                )
            }
            val compiled = AiWorkflowBuilder.compileToProject(
                plan = plan,
                baseProject = current,
                mode = AiGenMode.FIX_CURRENT,
                failedLogHint = runRes.consoleLog.ifBlank { failReason }
            )
            if (!compiled.accepted) {
                val guardErr = compiled.errors.joinToString("；")
                roundLogs += "第 $round 轮修复方案未通过安全护栏：$guardErr"
                return AgentRepairLoopOutcome(
                    succeeded = false,
                    rounds = round,
                    finalProject = current,
                    lastPlan = plan,
                    summary = "AI 修复方案未通过安全护栏：$guardErr",
                    roundLogs = roundLogs.toList()
                )
            }
            current = compiled.project
            roundLogs += "第 $round 轮已应用 AI 修复（${plan.steps.size} 步），准备下一轮真机复测"
        }

        return AgentRepairLoopOutcome(
            succeeded = false,
            rounds = safeRounds,
            finalProject = current,
            lastPlan = lastPlan,
            summary = "自动修复循环已结束",
            roundLogs = roundLogs.toList()
        )
    }

    internal fun extractFirstErrorFromLog(log: String): String {
        val keywords = listOf("error", "exception", "fail", "timeout", "未找到", "超时", "失败", "报错", "异常", "typeerror", "referenceerror")
        return log.lineSequence()
            .map { it.trim() }
            .firstOrNull { line ->
                line.isNotEmpty() && keywords.any { kw -> line.contains(kw, ignoreCase = true) }
            }
            .orEmpty()
    }

    private fun resolveBestSelector(
        pickedNode: LayoutNode?,
        allNodes: List<LayoutNode>,
        decision: AgentDecision
    ): Triple<String, String, String> {
        if (pickedNode != null) {
            val best = NodeSelectorEngine.propose(pickedNode, allNodes).firstOrNull()
            if (best != null && best.by.isNotBlank() && best.value.isNotBlank()) {
                return Triple(best.by, best.value, best.compass)
            }
            return when {
                pickedNode.id.isNotBlank() -> Triple("id", pickedNode.id, pickedNode.compassPath)
                pickedNode.text.isNotBlank() -> Triple("text", pickedNode.text, pickedNode.compassPath)
                pickedNode.desc.isNotBlank() -> Triple("desc", pickedNode.desc, pickedNode.compassPath)
                else -> Triple(decision.by, decision.value, decision.compass)
            }
        }
        return Triple(decision.by, decision.value, decision.compass)
    }

    private fun swipeCoords(direction: String): List<Int> = when (direction.lowercase()) {
        "down" -> listOf(540, 620, 540, 1720)
        "left" -> listOf(900, 1200, 180, 1200)
        "right" -> listOf(180, 1200, 900, 1200)
        else -> listOf(540, 1720, 540, 620)
    }

    private fun pMap(vararg pairs: Pair<String, Any>): Map<String, JsonPrimitive> {
        val out = LinkedHashMap<String, JsonPrimitive>(pairs.size)
        for ((k, v) in pairs) {
            out[k] = when (v) {
                is JsonPrimitive -> v
                is Number -> JsonPrimitive(v)
                is Boolean -> JsonPrimitive(v)
                else -> JsonPrimitive(v.toString())
            }
        }
        return out
    }
}
