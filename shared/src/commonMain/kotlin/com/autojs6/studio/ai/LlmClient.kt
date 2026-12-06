package com.autojs6.studio.ai

import com.autojs6.studio.catalog.Js
import com.autojs6.studio.security.Redaction
import com.autojs6.studio.security.RedactionOptions
import com.autojs6.studio.security.RedactionStats
import com.autojs6.studio.security.UrlSecurity
import io.ktor.client.HttpClient
import io.ktor.client.plugins.timeout
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.ContentType
import io.ktor.utils.io.readAvailable
import io.ktor.http.contentType
import io.ktor.http.encodeURLPathPart
import io.ktor.http.encodeURLQueryComponent
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

enum class LlmProviderId(val id: String, val label: String) {
    AUTO("auto", "自动路由（云端 → 本地 → 规则引擎）"),
    GEMINI("gemini", "Google Gemini"),
    OPENAI_COMPATIBLE("openai_compatible", "OpenAI 兼容接口"),
    OLLAMA("ollama", "Ollama（本地）"),
    LMSTUDIO("lmstudio", "LM Studio（本地）"),
    DETERMINISTIC_RULES("deterministic_rules", "确定性规则引擎（离线）")
}

/** 运行时模型配置（仅存内存，绝不写入 .a6proj.json 工程文件）。 */
data class LlmConfig(
    val geminiApiKey: String = "",
    val geminiModel: String = "gemini-2.5-flash",
    val openAiBaseUrl: String = "",
    val openAiApiKey: String = "",
    val openAiModel: String = "gpt-4o-mini",
    val ollamaBaseUrl: String = "http://127.0.0.1:11434/v1",
    val ollamaModel: String = "qwen2.5:7b",
    val lmStudioBaseUrl: String = "http://127.0.0.1:1234/v1",
    val lmStudioModel: String = "local-model",
    val allowLocalInference: Boolean = true
)

/** 拉取回来的一个可用模型。displayName 取接口返回的展示名（缺省就是 id）。 */
data class LlmModelInfo(val id: String, val displayName: String = id, val note: String = "")

data class LlmRefineInput(
    val goal: String,
    val workflowName: String,
    val appPackage: String,
    val fallbackKeywords: List<String> = emptyList(),
    val autojsState: JsonElement = JsonNull,
    val proxypinTraffic: JsonElement = JsonNull,
    val provider: LlmProviderId = LlmProviderId.AUTO,
    val timeoutMs: Long = 20_000L
)

@Serializable
data class BranchConditionHint(
    val `when`: String,
    val action: String,
    val reason: String
)

@Serializable
data class ExtractedApiHint(
    val endpoint: String,
    val field: String,
    val meaning: String
)

data class LlmRefineOutput(
    val refinedKeywords: List<String>,
    val recommendedBrowseWaitMs: Int,
    val branchConditions: List<BranchConditionHint>,
    val extractedApiHints: List<ExtractedApiHint>,
    val scriptSnippet: String,
    val modelUsed: String,
    val providerUsed: LlmProviderId,
    val routingNote: String,
    val redactionStats: RedactionStats
)

/**
 * 多通道 LLM 提炼客户端 + 离线确定性规则兜底引擎。
 * 移植并融合自 OmniForge-Studio `src/server/llmProviders.ts` 与 `src/core/deterministicRefiner.ts`。
 */
class LlmClient(private val http: HttpClient) {

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    companion object {
        const val DETERMINISTIC_MODEL_ID = "deterministic-rule-engine-v1"
        private val TERMINAL_TEXTS = setOf("已完成", "已领取", "DONE", "COMPLETED", "已结束", "已失效")
        private val ACTION_PREFIX_RE = Regex("^(去|立即|马上|点击|继续|领取|签到|逛|看)")
        private const val SYSTEM_PROMPT =
            "你是资深移动端自动化与抓包协议分析工程师。严禁输出任何硬编码密钥、Token 或真实手机号。" +
                "必须严格按 JSON 格式返回结果，包含 refinedKeywords (string[])、recommendedBrowseWaitMs (integer)、" +
                "branchConditions (array of {when, action, reason})、extractedApiHints (array of {endpoint, field, meaning})、" +
                "scriptSnippet (string)。按钮候选词应按可执行优先级排序，排除“已完成”等终态词。"

        private const val WORKFLOW_SYSTEM_PROMPT =
            "你是 AutoJs6 Studio 零代码自动化脚本规划师，面向完全不懂编程的普通用户。" +
                "根据用户的中文目标、真机当前页面控件树（含 compass 路径）与已脱敏 ProxyPin 深链/接口，生成可直接运行的安全积木流程 JSON。" +
                "严禁输出任何密钥、Token、手机号、rawJs 或任意 JS 代码表达式！" +
                "必须严格返回 JSON 对象：{\"projectName\": string, \"summary\": string, \"tips\": string[], \"steps\": [{\"type\": string, \"title\": string, \"params\": object, \"children\"?: array}]}。" +
                "允许的积木 type 白名单：autoWait, kitBoot(name,pkg,maxRuntimeMs), kitLaunch(pkg), kitOpenDeepLink(url), openUrl(url), kitGuard, kitWaitFor(by,match,value,timeoutMs), kitClick(by,match,value,compass), kitWaitCountdown(minDwellSec,graceSec), kitSwipeUp, kitSwipe(x1,y1,x2,y2,dur), kitBack(dismissLeave), kitBackToBean(tries), kitTaskLoop(taskButtons,claimButtons,maxRounds,defaultDwellSec,graceSec), kitEnsureForeground(waitMs), clickNode(by,value,timeout,compass), longClickNode(by,value,timeout), setTextNode(by,value,text), waitText(by,value,timeout), coordClick(x,y), swipe(x1,y1,x2,y2,dur), swipeUpList, pressBack, pressHome, sleep(ms), toast(text), log(text), forRange(var,times)+children, flowWhenPresent(by,value,timeout)+children, flowRepeatUntil(by,value,max,gapMs)+children, ocrSelect(engine,var), httpGet(url,var), httpPostJson(url,payload,var), kitFinish(result)。" +
                "优先使用真机控件树中真实存在的 text/desc，当节点本身不可点但有 compass=pN 时，必须在 kitClick/clickNode 中填入 compass（如 \"p3\" 或 \"k5\"）；护栏脚本内滑动与返回优先用 kitSwipeUp/kitSwipe/kitBack/kitBackToBean，动态列表任务优先用 kitTaskLoop；从零生成完整脚本时必须以 autoWait + kitBoot 开头、kitFinish 结尾。"

        private const val AGENT_STEP_SYSTEM_PROMPT =
            "你是 AutoJs6 Studio 的受控手机自动化代理（Android Device Agent）。" +
                "每次只根据用户的中文目标、当前真机界面（脱敏控件列表 + 可选屏幕截图）和已完成的历史步骤，决策【下一步】单个安全动作。" +
                "必须严格返回单个 JSON 对象（禁止 Markdown 多余文字，禁止输出任何 JS 代码或密钥）：" +
                "{\"action\":\"launch_app|open_url|click_node|click_xy|input_text|swipe|press_key|sleep|done|fail\"," +
                "\"thought\":\"一句话中文理由\",\"label\":\"简短中文步骤名\"," +
                "\"pkg\"?:string,\"url\"?:string,\"nodeIndex\"?:int,\"x\"?:int,\"y\"?:int,\"text\"?:string,\"direction\"?:\"up|down|left|right\",\"key\"?:\"back|home\",\"ms\"?:int,\"riskReason\"?:string}。" +
                "规则：1) 优先用 click_node 并准确填写 nodes 列表中的 idx（nodeIndex），不要盲猜坐标；2) 遇到开屏广告或干扰弹窗先关闭；3) 避免重复点击已经点过且页面无变化的按钮；4) 目标达成时立即返回 action=\"done\"；5) 若涉及支付/下单/转账/删除/授权等高危操作，必须在 riskReason 写明风险。"

        /** Gemini 固定官方域名（安全策略豁免单独校验）；internal 仅供测试注入替换。 */
        internal var geminiBaseUrl = "https://generativelanguage.googleapis.com"
    }

    suspend fun refine(input: LlmRefineInput, config: LlmConfig = LlmConfig()): LlmRefineOutput {
        // 1. 强制在离开本机前执行流量与状态脱敏；正文上限与网关一致，避免把 20KB 预览重新截回 512 字符
        val safeOptions = RedactionOptions(maxStringLength = 32_000, maxArrayLength = 500, maxDepth = 16)
        val trafficReport = Redaction.redactTrafficPayload(input.proxypinTraffic, safeOptions)
        val stateReport = Redaction.redactTrafficPayload(input.autojsState, safeOptions)
        val totalStats = RedactionStats(
            redactedKeyCount = trafficReport.stats.redactedKeyCount + stateReport.stats.redactedKeyCount,
            maskedPatternCount = trafficReport.stats.maskedPatternCount + stateReport.stats.maskedPatternCount,
            truncatedCount = trafficReport.stats.truncatedCount + stateReport.stats.truncatedCount
        )

        val candidates = when (input.provider) {
            LlmProviderId.AUTO -> listOf(
                LlmProviderId.GEMINI,
                LlmProviderId.OPENAI_COMPATIBLE,
                LlmProviderId.OLLAMA,
                LlmProviderId.LMSTUDIO,
                LlmProviderId.DETERMINISTIC_RULES
            )
            else -> listOf(input.provider, LlmProviderId.DETERMINISTIC_RULES).distinct()
        }

        val errors = mutableListOf<String>()
        for (pid in candidates) {
            if (pid == LlmProviderId.DETERMINISTIC_RULES) {
                val det = runDeterministicRefiner(
                    fallbackKeywords = input.fallbackKeywords,
                    autojsDeviceState = stateReport.redactedPayload,
                    redactedProxyPinTraffic = trafficReport.redactedPayload
                )
                val note = if (errors.isEmpty()) {
                    "使用离线确定性规则引擎完成提炼"
                } else {
                    "外部模型未就绪或失败（${errors.joinToString("; ")}），已自动降级到离线确定性规则引擎"
                }
                return det.copy(routingNote = note, redactionStats = totalStats)
            }

            val attempt = try {
                Result.success(
                    when (pid) {
                        LlmProviderId.GEMINI -> callGemini(input, config, stateReport.redactedPayload, trafficReport.redactedPayload, totalStats)
                        LlmProviderId.OPENAI_COMPATIBLE -> callOpenAiCompat(
                            pid, config.openAiBaseUrl, config.openAiApiKey, config.openAiModel,
                            allowLocal = config.allowLocalInference, input, stateReport.redactedPayload, trafficReport.redactedPayload, totalStats
                        )
                        LlmProviderId.OLLAMA -> callOpenAiCompat(
                            pid, config.ollamaBaseUrl, "", config.ollamaModel,
                            allowLocal = config.allowLocalInference, input, stateReport.redactedPayload, trafficReport.redactedPayload, totalStats
                        )
                        LlmProviderId.LMSTUDIO -> callOpenAiCompat(
                            pid, config.lmStudioBaseUrl, "", config.lmStudioModel,
                            allowLocal = config.allowLocalInference, input, stateReport.redactedPayload, trafficReport.redactedPayload, totalStats
                        )
                        LlmProviderId.AUTO, LlmProviderId.DETERMINISTIC_RULES -> error("unreachable")
                    }
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Result.failure(e)
            }
            if (attempt.isSuccess) {
                return attempt.getOrThrow()
            } else {
                errors += "${pid.id}: ${attempt.exceptionOrNull()?.message ?: "unknown"}"
            }
        }

        // 保底返回
        return runDeterministicRefiner(
            fallbackKeywords = input.fallbackKeywords,
            autojsDeviceState = stateReport.redactedPayload,
            redactedProxyPinTraffic = trafficReport.redactedPayload
        ).copy(redactionStats = totalStats)
    }

    /**
     * 零代码大模型整套积木脚本生成（自动路由：Gemini → OpenAI 兼容 → Ollama → LM Studio → 离线确定性规划器）。
     * 发送给外部模型前对提示词、控件文本、深链和报错日志做全量脱敏；输出经明文密钥扫描与白名单校验。
     */
    suspend fun generateWorkflow(
        req: AiWorkflowRequest,
        config: LlmConfig = LlmConfig()
    ): AiWorkflowPlan {
        val safePrompt = buildWorkflowUserPrompt(req)
        val candidates = when (req.provider) {
            LlmProviderId.AUTO -> listOf(
                LlmProviderId.GEMINI,
                LlmProviderId.OPENAI_COMPATIBLE,
                LlmProviderId.OLLAMA,
                LlmProviderId.LMSTUDIO,
                LlmProviderId.DETERMINISTIC_RULES
            )
            else -> listOf(req.provider, LlmProviderId.DETERMINISTIC_RULES).distinct()
        }

        val errors = mutableListOf<String>()
        for (pid in candidates) {
            if (pid == LlmProviderId.DETERMINISTIC_RULES) {
                val det = AiWorkflowBuilder.buildDeterministicPlan(req)
                val note = if (errors.isEmpty()) {
                    det.routingNote
                } else {
                    "外部模型未配置或调用失败（${errors.joinToString("; ")}），已自动使用离线规则规划器生成完整积木流程"
                }
                return det.copy(routingNote = note)
            }

            val attempt = try {
                Result.success(
                    when (pid) {
                        LlmProviderId.GEMINI -> callGeminiRawJson(
                            systemPrompt = WORKFLOW_SYSTEM_PROMPT,
                            userPrompt = safePrompt,
                            config = config,
                            timeoutMs = req.timeoutMs
                        ).let { (text, model) ->
                            AiWorkflowBuilder.parsePlanJson(
                                text, LlmProviderId.GEMINI, model,
                                "由 ${LlmProviderId.GEMINI.label} ($model) 生成完整积木流程"
                            )
                        }
                        LlmProviderId.OPENAI_COMPATIBLE -> callOpenAiRawJson(
                            pid = pid,
                            rawBaseUrl = config.openAiBaseUrl,
                            apiKey = config.openAiApiKey,
                            model = config.openAiModel,
                            allowLocal = config.allowLocalInference,
                            systemPrompt = WORKFLOW_SYSTEM_PROMPT,
                            userPrompt = safePrompt,
                            timeoutMs = req.timeoutMs
                        ).let { (text, model) ->
                            AiWorkflowBuilder.parsePlanJson(
                                text, pid, model,
                                "由 ${pid.label} ($model) 生成完整积木流程"
                            )
                        }
                        LlmProviderId.OLLAMA -> callOpenAiRawJson(
                            pid = pid,
                            rawBaseUrl = config.ollamaBaseUrl,
                            apiKey = "",
                            model = config.ollamaModel,
                            allowLocal = config.allowLocalInference,
                            systemPrompt = WORKFLOW_SYSTEM_PROMPT,
                            userPrompt = safePrompt,
                            timeoutMs = req.timeoutMs
                        ).let { (text, model) ->
                            AiWorkflowBuilder.parsePlanJson(
                                text, pid, model,
                                "由 ${pid.label} ($model) 生成完整积木流程"
                            )
                        }
                        LlmProviderId.LMSTUDIO -> callOpenAiRawJson(
                            pid = pid,
                            rawBaseUrl = config.lmStudioBaseUrl,
                            apiKey = "",
                            model = config.lmStudioModel,
                            allowLocal = config.allowLocalInference,
                            systemPrompt = WORKFLOW_SYSTEM_PROMPT,
                            userPrompt = safePrompt,
                            timeoutMs = req.timeoutMs
                        ).let { (text, model) ->
                            AiWorkflowBuilder.parsePlanJson(
                                text, pid, model,
                                "由 ${pid.label} ($model) 生成完整积木流程"
                            )
                        }
                        LlmProviderId.AUTO, LlmProviderId.DETERMINISTIC_RULES -> error("unreachable")
                    }
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Result.failure(e)
            }
            if (attempt.isSuccess) return attempt.getOrThrow()
            errors += "${pid.id}: ${attempt.exceptionOrNull()?.message ?: "unknown"}"
        }
        return AiWorkflowBuilder.buildDeterministicPlan(req)
    }

    /** 构造已脱敏的零代码工作流生成 Prompt（供云端外发预览与真实调用共用）。 */
    fun buildWorkflowUserPrompt(req: AiWorkflowRequest): String {
        val raw = buildJsonObject {
            put("mode", req.mode.id)
            put("userGoal", req.prompt.trim())
            put("appPackage", req.appPackage)
            put("appName", req.appName)
            put("screenNodes", AiWorkflowBuilder.summarizeScreenNodes(req.screenNodes))
            if (req.deepLinks.isNotEmpty()) {
                put("deepLinks", buildJsonArray { req.deepLinks.take(8).forEach { add(JsonPrimitive(it)) } })
            }
            if (req.trafficEndpoints.isNotEmpty()) {
                put("trafficEndpoints", buildJsonArray { req.trafficEndpoints.take(12).forEach { add(JsonPrimitive(it)) } })
            }
            if (req.currentBlocksSummary.isNotBlank()) {
                put("currentBlocks", req.currentBlocksSummary.take(2500))
            }
            if (req.lastErrorLog.isNotBlank()) {
                put("lastErrorLog", req.lastErrorLog.take(1500))
            }
        }
        return Redaction.redactTrafficPayload(
            raw,
            RedactionOptions(maxStringLength = 12_000, maxArrayLength = 100, maxDepth = 8)
        ).redactedPayload.toString()
    }

    /**
     * AI Agent 真机单步控机决策（支持多模态截屏输入与多通道自动路由）。
     */
    suspend fun decideAgentStep(
        req: AgentStepRequest,
        config: LlmConfig = LlmConfig()
    ): AgentDecision {
        val safePrompt = buildAgentStepPrompt(req)
        val shotB64 = if (req.useVision) req.observation.screenshotBase64?.takeIf { it.isNotBlank() } else null
        val candidates = when (req.provider) {
            LlmProviderId.AUTO -> listOf(
                LlmProviderId.GEMINI,
                LlmProviderId.OPENAI_COMPATIBLE,
                LlmProviderId.OLLAMA,
                LlmProviderId.LMSTUDIO,
                LlmProviderId.DETERMINISTIC_RULES
            )
            else -> listOf(req.provider, LlmProviderId.DETERMINISTIC_RULES).distinct()
        }

        val errors = mutableListOf<String>()
        for (pid in candidates) {
            if (pid == LlmProviderId.DETERMINISTIC_RULES) {
                return AiDeviceAgentEngine.buildDeterministicDecision(req)
            }
            val attempt = try {
                val (raw, model) = when (pid) {
                    LlmProviderId.GEMINI -> callGeminiRawJson(
                        systemPrompt = AGENT_STEP_SYSTEM_PROMPT,
                        userPrompt = safePrompt,
                        config = config,
                        timeoutMs = req.timeoutMs,
                        screenshotBase64 = shotB64
                    )
                    LlmProviderId.OPENAI_COMPATIBLE -> callOpenAiRawJson(
                        pid = pid,
                        rawBaseUrl = config.openAiBaseUrl,
                        apiKey = config.openAiApiKey,
                        model = config.openAiModel,
                        allowLocal = config.allowLocalInference,
                        systemPrompt = AGENT_STEP_SYSTEM_PROMPT,
                        userPrompt = safePrompt,
                        timeoutMs = req.timeoutMs,
                        screenshotBase64 = shotB64
                    )
                    LlmProviderId.OLLAMA -> callOpenAiRawJson(
                        pid = pid,
                        rawBaseUrl = config.ollamaBaseUrl,
                        apiKey = "",
                        model = config.ollamaModel,
                        allowLocal = config.allowLocalInference,
                        systemPrompt = AGENT_STEP_SYSTEM_PROMPT,
                        userPrompt = safePrompt,
                        timeoutMs = req.timeoutMs,
                        screenshotBase64 = shotB64
                    )
                    LlmProviderId.LMSTUDIO -> callOpenAiRawJson(
                        pid = pid,
                        rawBaseUrl = config.lmStudioBaseUrl,
                        apiKey = "",
                        model = config.lmStudioModel,
                        allowLocal = config.allowLocalInference,
                        systemPrompt = AGENT_STEP_SYSTEM_PROMPT,
                        userPrompt = safePrompt,
                        timeoutMs = req.timeoutMs,
                        screenshotBase64 = shotB64
                    )
                    LlmProviderId.AUTO, LlmProviderId.DETERMINISTIC_RULES -> error("unreachable")
                }
                Result.success(AiDeviceAgentEngine.parseDecisionJson(raw, pid, model))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Result.failure(e)
            }
            if (attempt.isSuccess) return attempt.getOrThrow()
            errors += "${pid.id}: ${attempt.exceptionOrNull()?.message ?: "unknown"}"
        }
        return AiDeviceAgentEngine.buildDeterministicDecision(req)
    }

    /** 构造脱敏后的 AI Agent 单步决策 Prompt。 */
    fun buildAgentStepPrompt(req: AgentStepRequest): String {
        val obs = req.observation
        val raw = buildJsonObject {
            put("goal", req.goal.trim())
            put("step", "${req.stepNumber}/${req.maxSteps}")
            put("currentApp", buildJsonObject {
                put("pkg", obs.packageName)
                put("name", obs.appName)
                put("activity", obs.activityName.substringAfterLast('.'))
                put("screen", "${obs.screenWidth}x${obs.screenHeight}")
            })
            put("nodes", AiDeviceAgentEngine.buildIndexedNodesJson(req.indexedNodes))
            if (obs.deepLinks.isNotEmpty()) {
                put("deepLinks", buildJsonArray { obs.deepLinks.take(6).forEach { add(JsonPrimitive(it)) } })
            }
            if (req.history.isNotEmpty()) {
                put("history", buildJsonArray {
                    req.history.takeLast(8).forEach { h ->
                        add(buildJsonObject {
                            put("step", h.stepIndex)
                            put("action", h.action.id)
                            put("title", h.title.take(36))
                            put("ok", h.ok)
                            put("result", h.resultSummary.take(80))
                        })
                    }
                })
            }
        }
        return Redaction.redactTrafficPayload(
            raw,
            RedactionOptions(maxStringLength = 10_000, maxArrayLength = 60, maxDepth = 6)
        ).redactedPayload.toString()
    }

    private fun stripDataUrlPrefix(b64: String): String {
        val trimmed = b64.trim()
        val idx = trimmed.indexOf("base64,")
        return if (idx >= 0) trimmed.substring(idx + 7).trim() else trimmed
    }

    private suspend fun callGeminiRawJson(
        systemPrompt: String,
        userPrompt: String,
        config: LlmConfig,
        timeoutMs: Long,
        screenshotBase64: String? = null
    ): Pair<String, String> {
        val key = config.geminiApiKey.trim()
        require(key.isNotEmpty()) { "未配置 Gemini API Key" }
        val model = config.geminiModel.ifBlank { "gemini-2.5-flash" }
        val endpoint = "${geminiBaseUrl.trimEnd('/')}/v1beta/models/${model.encodeURLPathPart()}:generateContent"
        val cleanShot = screenshotBase64?.takeIf { it.isNotBlank() }?.let(::stripDataUrlPrefix)
        val payload = buildJsonObject {
            put("systemInstruction", buildJsonObject {
                put("parts", buildJsonArray { add(buildJsonObject { put("text", systemPrompt) }) })
            })
            put("contents", buildJsonArray {
                add(buildJsonObject {
                    put("role", "user")
                    put("parts", buildJsonArray {
                        add(buildJsonObject { put("text", userPrompt) })
                        if (!cleanShot.isNullOrBlank()) {
                            add(buildJsonObject {
                                put("inlineData", buildJsonObject {
                                    put("mimeType", "image/jpeg")
                                    put("data", cleanShot)
                                })
                            })
                        }
                    })
                })
            })
            put("generationConfig", buildJsonObject {
                put("responseMimeType", "application/json")
                put("temperature", 0.15)
            })
        }
        val resp = http.post(endpoint) {
            timeout { requestTimeoutMillis = timeoutMs }
            header("x-goog-api-key", key)
            contentType(ContentType.Application.Json)
            setBody(payload.toString())
        }
        val rawText = readLlmBodyCapped(resp)
        if (resp.status.value !in 200..299) {
            error("HTTP ${resp.status.value}: ${Redaction.redactTextPatterns(rawText, maxStringLength = Int.MAX_VALUE).text.take(180)}")
        }
        val root = json.parseToJsonElement(rawText).jsonObject
        val text = root["candidates"]?.jsonArray?.firstOrNull()?.jsonObject
            ?.get("content")?.jsonObject
            ?.get("parts")?.jsonArray?.firstOrNull()?.jsonObject
            ?.get("text")?.jsonPrimitive?.contentOrNull
            ?: error("Gemini 返回缺少文本内容")
        return text to model
    }

    private suspend fun callOpenAiRawJson(
        pid: LlmProviderId,
        rawBaseUrl: String,
        apiKey: String,
        model: String,
        allowLocal: Boolean,
        systemPrompt: String,
        userPrompt: String,
        timeoutMs: Long,
        screenshotBase64: String? = null
    ): Pair<String, String> {
        require(rawBaseUrl.isNotBlank()) { "未配置 ${pid.label} Base URL" }
        if (pid == LlmProviderId.OPENAI_COMPATIBLE) {
            require(apiKey.isNotBlank()) { "未配置 OpenAI 兼容 API Key" }
        }
        val check = UrlSecurity.validateEndpointUrlResolved(
            rawBaseUrl,
            allowLocal = allowLocal,
            requireHttpsForPublic = apiKey.isNotBlank()
        )
        if (!check.valid || check.normalizedUrl == null) {
            error(check.reason ?: "URL 校验失败")
        }
        val resolvedModel = model.ifBlank { "gpt-4o-mini" }
        val endpoint = chatCompletionsUrl(check.normalizedUrl)
        val cleanShot = screenshotBase64?.takeIf { it.isNotBlank() }?.let(::stripDataUrlPrefix)
        val payload = buildJsonObject {
            put("model", resolvedModel)
            put("temperature", 0.15)
            put("messages", buildJsonArray {
                add(buildJsonObject { put("role", "system"); put("content", systemPrompt) })
                add(buildJsonObject {
                    put("role", "user")
                    if (!cleanShot.isNullOrBlank()) {
                        put("content", buildJsonArray {
                            add(buildJsonObject { put("type", "text"); put("text", userPrompt) })
                            add(buildJsonObject {
                                put("type", "image_url")
                                put("image_url", buildJsonObject {
                                    put("url", "data:image/jpeg;base64,$cleanShot")
                                })
                            })
                        })
                    } else {
                        put("content", userPrompt)
                    }
                })
            })
        }
        val resp = http.post(endpoint) {
            timeout { requestTimeoutMillis = timeoutMs }
            if (apiKey.isNotBlank()) header("Authorization", "Bearer ${apiKey.trim()}")
            contentType(ContentType.Application.Json)
            setBody(payload.toString())
        }
        val rawText = readLlmBodyCapped(resp)
        if (resp.status.value !in 200..299) {
            error("HTTP ${resp.status.value}: ${Redaction.redactTextPatterns(rawText, maxStringLength = Int.MAX_VALUE).text.take(180)}")
        }
        val root = json.parseToJsonElement(rawText).jsonObject
        val text = root["choices"]?.jsonArray?.firstOrNull()?.jsonObject
            ?.get("message")?.jsonObject
            ?.get("content")?.jsonPrimitive?.contentOrNull
            ?: error("${pid.label} 返回缺少 choices[0].message.content")
        return text to resolvedModel
    }

    /**
     * 拉取指定通道的可用模型列表（用于「拉取并选择模型」）。
     *
     * 安全规则与 [callOpenAiCompat] 一致：所有非 Gemini 地址先过
     * [UrlSecurity.validateEndpointUrlResolved]（DNS 解析后逐地址校验），本地通道在
     * allowLocalInference=false 时直接拒绝；Gemini 走固定官方域名，无需校验，Key 只放
     * `x-goog-api-key` 请求头，绝不拼进 URL 查询参数。
     */
    suspend fun listModels(pid: LlmProviderId, config: LlmConfig, timeoutMs: Long = 10_000): List<LlmModelInfo> {
        when (pid) {
            LlmProviderId.AUTO, LlmProviderId.DETERMINISTIC_RULES ->
                throw IllegalArgumentException("该通道无需选择模型")
            LlmProviderId.GEMINI -> return listGeminiModels(config, timeoutMs)
            LlmProviderId.OPENAI_COMPATIBLE -> {
                require(config.openAiBaseUrl.isNotBlank()) { "未配置 OpenAI 兼容 Base URL" }
                require(config.openAiApiKey.isNotBlank()) { "未配置 OpenAI 兼容 API Key" }
                return listOpenAiStyleModels(
                    pid = pid,
                    rawBaseUrl = config.openAiBaseUrl,
                    apiKey = config.openAiApiKey,
                    allowLocal = config.allowLocalInference,
                    timeoutMs = timeoutMs
                )
            }
            LlmProviderId.OLLAMA, LlmProviderId.LMSTUDIO -> {
                if (!config.allowLocalInference) {
                    throw IllegalStateException("未启用本地推理")
                }
                val rawBaseUrl = if (pid == LlmProviderId.OLLAMA) config.ollamaBaseUrl else config.lmStudioBaseUrl
                require(rawBaseUrl.isNotBlank()) { "未配置 ${pid.label} Base URL" }
                return listOpenAiStyleModels(
                    pid = pid,
                    rawBaseUrl = rawBaseUrl,
                    apiKey = "",
                    allowLocal = config.allowLocalInference,
                    timeoutMs = timeoutMs
                )
            }
        }
    }

    /** Gemini：`GET /v1beta/models`，Key 只进请求头；翻页最多 5 页，仅保留支持 generateContent 的模型。 */
    private suspend fun listGeminiModels(config: LlmConfig, timeoutMs: Long): List<LlmModelInfo> {
        val key = config.geminiApiKey.trim()
        require(key.isNotEmpty()) { "未配置 Gemini API Key" }
        val raw = mutableListOf<LlmModelInfo>()
        var pageToken: String? = null
        var fetchedPages = 0
        // while + break：拿不到 nextPageToken 就停，绝不把同一页重复拉 5 次。
        while (fetchedPages < 5) {
            fetchedPages++
            val endpoint = buildString {
                append(geminiBaseUrl.trimEnd('/'))
                append("/v1beta/models?pageSize=200")
                pageToken?.let { append("&pageToken=").append(it.encodeURLQueryComponent()) }
            }
            val resp = http.get(endpoint) {
                timeout { requestTimeoutMillis = timeoutMs }
                header("x-goog-api-key", key)
            }
            val rawText = readLlmBodyCapped(resp)
            if (resp.status.value !in 200..299) {
                throw IllegalStateException(httpFailureText(resp.status.value, rawText))
            }
            // 畸形响应体按空结果处理（SerializationException 是 IllegalArgumentException 子类，不能外抛）。
            val root = runCatching { json.parseToJsonElement(rawText) as? JsonObject }.getOrNull() ?: break
            (root["models"] as? JsonArray)?.forEach { el ->
                val m = el as? JsonObject ?: return@forEach
                val id = (m["name"] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
                    ?.removePrefix("models/") ?: return@forEach
                if (id.isEmpty()) return@forEach
                val methods = (m["supportedGenerationMethods"] as? JsonArray)
                    ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
                    .orEmpty()
                if ("generateContent" !in methods) return@forEach
                val display = (m["displayName"] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull.orEmpty()
                raw += LlmModelInfo(id = id, displayName = display.ifEmpty { id })
            }
            pageToken = (root["nextPageToken"] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull ?: break
        }
        return finishModelList(raw)
    }

    /**
     * OpenAI 兼容 / Ollama / LM Studio：`GET {base}/models` 解析 `data[].id`。
     * Ollama 失败时回退到原生 `GET {base去尾 /v1}/api/tags` 解析 `models[].name`。
     */
    private suspend fun listOpenAiStyleModels(
        pid: LlmProviderId,
        rawBaseUrl: String,
        apiKey: String,
        allowLocal: Boolean,
        timeoutMs: Long
    ): List<LlmModelInfo> {
        val check = UrlSecurity.validateEndpointUrlResolved(
            rawBaseUrl,
            allowLocal = allowLocal,
            requireHttpsForPublic = apiKey.isNotBlank()
        )
        if (!check.valid || check.normalizedUrl == null) {
            throw IllegalStateException(check.reason ?: "URL 校验失败")
        }
        val base = check.normalizedUrl ?: error("unreachable")
        val resp = http.get("$base/models") {
            timeout { requestTimeoutMillis = timeoutMs }
            if (apiKey.isNotBlank()) header("Authorization", "Bearer ${apiKey.trim()}")
        }
        var rawText = readLlmBodyCapped(resp)
        if (resp.status.value !in 200..299) {
            // Ollama 的 OpenAI 兼容层不一定实现 /v1/models：404/501 时改走原生 /api/tags。
            if (pid == LlmProviderId.OLLAMA && resp.status.value in setOf(404, 405, 501)) {
                val nativeBase = base.removeSuffix("/v1")
                val native = http.get("$nativeBase/api/tags") {
                    timeout { requestTimeoutMillis = timeoutMs }
                }
                rawText = readLlmBodyCapped(native)
                if (native.status.value in 200..299) {
                    // 畸形响应体按空结果处理，绝不外抛 IllegalArgumentException 子类。
                    val root = runCatching { json.parseToJsonElement(rawText) as? JsonObject }.getOrNull()
                    val names = (root?.get("models") as? JsonArray)
                        ?.mapNotNull { el ->
                            val m = el as? JsonObject ?: return@mapNotNull null
                            (m["name"] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
                        }
                        .orEmpty()
                    return finishModelList(names.map { LlmModelInfo(id = it) })
                }
                throw IllegalStateException(httpFailureText(native.status.value, rawText))
            }
            throw IllegalStateException(httpFailureText(resp.status.value, rawText))
        }
        // 畸形响应体按空结果处理（SerializationException 是 IllegalArgumentException 子类，不能外抛）。
        val root = runCatching { json.parseToJsonElement(rawText) as? JsonObject }.getOrNull()
        val ids = (root?.get("data") as? JsonArray)
            ?.mapNotNull { el ->
                val m = el as? JsonObject ?: return@mapNotNull null
                (m["id"] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
            }
            .orEmpty()
        return finishModelList(ids.map { LlmModelInfo(id = it) })
    }

    /** 统一错误文案：非 2xx 响应体脱敏后拼进异常消息，401/403 给出 Key 提示。 */
    private fun httpFailureText(statusCode: Int, body: String): String {
        // 先脱敏再截断：若 sk-/JWT 恰好跨越 180 字符边界，先截断会让正则匹配不到而泄露前缀。
        val sanitized = Redaction.redactTextPatterns(body, maxStringLength = Int.MAX_VALUE).text.take(180)
        val hint = if (statusCode == 401 || statusCode == 403) "（API Key 无效或无权限）" else ""
        return "HTTP $statusCode$hint: $sanitized"
    }

    /** 去重、按 id 排序、最多 500 条。 */
    private fun finishModelList(raw: List<LlmModelInfo>): List<LlmModelInfo> =
        raw.distinctBy { it.id }.sortedBy { it.id }.take(500)

    /** 模型响应同样要有上限：`bodyAsText()` 会把恶意/异常端点发来的内容全部读进内存。 */
    private suspend fun readLlmBodyCapped(resp: HttpResponse, limit: Int = 4 * 1024 * 1024): String {
        resp.headers["content-length"]?.toLongOrNull()?.let {
            if (it > limit) error("模型响应超过 ${limit / 1024 / 1024}MB 上限，已中止")
        }
        val channel = resp.bodyAsChannel()
        var data = ByteArray(8 * 1024)
        var size = 0
        val buffer = ByteArray(4096)
        try {
            while (true) {
                val n = channel.readAvailable(buffer, 0, buffer.size)
                if (n <= 0) break
                if (size + n > limit) error("模型响应超过 ${limit / 1024 / 1024}MB 上限，已中止")
                if (size + n > data.size) data = data.copyOf(maxOf(data.size * 2, size + n))
                buffer.copyInto(data, size, 0, n)
                size += n
            }
        } finally {
            runCatching { channel.cancel(null) }
        }
        return data.decodeToString(0, size)
    }

    private fun chatCompletionsUrl(normalizedBase: String): String {
        val base = normalizedBase.trimEnd('/')
        return if (base.endsWith("/chat/completions")) base else "$base/chat/completions"
    }

    private suspend fun callGemini(
        input: LlmRefineInput,
        config: LlmConfig,
        sanitizedState: JsonElement,
        sanitizedTraffic: JsonElement,
        stats: RedactionStats
    ): LlmRefineOutput {
        val key = config.geminiApiKey.trim()
        require(key.isNotEmpty()) { "未配置 Gemini API Key" }
        val model = config.geminiModel.ifBlank { "gemini-2.5-flash" }
        val endpoint = "${geminiBaseUrl.trimEnd('/')}/v1beta/models/${model.encodeURLPathPart()}:generateContent"
        val userPrompt = buildUserPrompt(input, sanitizedState, sanitizedTraffic)

        val payload = buildJsonObject {
            put("systemInstruction", buildJsonObject {
                put("parts", buildJsonArray { add(buildJsonObject { put("text", SYSTEM_PROMPT) }) })
            })
            put("contents", buildJsonArray {
                add(buildJsonObject {
                    put("role", "user")
                    put("parts", buildJsonArray { add(buildJsonObject { put("text", userPrompt) }) })
                })
            })
            put("generationConfig", buildJsonObject {
                put("responseMimeType", "application/json")
            })
        }

        val resp = http.post(endpoint) {
            timeout { requestTimeoutMillis = input.timeoutMs }
            header("x-goog-api-key", key)
            contentType(ContentType.Application.Json)
            setBody(payload.toString())
        }
        val rawText = readLlmBodyCapped(resp)
        if (resp.status.value !in 200..299) {
            error("HTTP ${resp.status.value}: ${Redaction.redactTextPatterns(rawText, maxStringLength = Int.MAX_VALUE).text.take(180)}")
        }
        val root = json.parseToJsonElement(rawText).jsonObject
        val text = root["candidates"]?.jsonArray?.firstOrNull()?.jsonObject
            ?.get("content")?.jsonObject
            ?.get("parts")?.jsonArray?.firstOrNull()?.jsonObject
            ?.get("text")?.jsonPrimitive?.contentOrNull
            ?: error("Gemini 返回缺少文本内容")

        return parseRefineJson(text, LlmProviderId.GEMINI, model, "由 ${LlmProviderId.GEMINI.label} ($model) 完成提炼", stats)
    }

    private suspend fun callOpenAiCompat(
        pid: LlmProviderId,
        rawBaseUrl: String,
        apiKey: String,
        model: String,
        allowLocal: Boolean,
        input: LlmRefineInput,
        sanitizedState: JsonElement,
        sanitizedTraffic: JsonElement,
        stats: RedactionStats
    ): LlmRefineOutput {
        require(rawBaseUrl.isNotBlank()) { "未配置 ${pid.label} Base URL" }
        if (pid == LlmProviderId.OPENAI_COMPATIBLE) {
            require(apiKey.isNotBlank()) { "未配置 OpenAI 兼容 API Key" }
        }
        // N-M1：解析 DNS 后逐个地址校验，挡住指向元数据/内网的域名
        val check = UrlSecurity.validateEndpointUrlResolved(
            rawBaseUrl,
            allowLocal = allowLocal,
            requireHttpsForPublic = apiKey.isNotBlank()
        )
        if (!check.valid || check.normalizedUrl == null) {
            error(check.reason ?: "URL 校验失败")
        }
        val endpoint = chatCompletionsUrl(check.normalizedUrl)
        val userPrompt = buildUserPrompt(input, sanitizedState, sanitizedTraffic)

        val payload = buildJsonObject {
            put("model", model.ifBlank { "gpt-4o-mini" })
            put("temperature", 0.1)
            put("messages", buildJsonArray {
                add(buildJsonObject { put("role", "system"); put("content", SYSTEM_PROMPT) })
                add(buildJsonObject { put("role", "user"); put("content", userPrompt) })
            })
        }

        val resp = http.post(endpoint) {
            timeout { requestTimeoutMillis = input.timeoutMs }
            if (apiKey.isNotBlank()) header("Authorization", "Bearer ${apiKey.trim()}")
            contentType(ContentType.Application.Json)
            setBody(payload.toString())
        }
        val rawText = readLlmBodyCapped(resp)
        if (resp.status.value !in 200..299) {
            error("HTTP ${resp.status.value}: ${Redaction.redactTextPatterns(rawText, maxStringLength = Int.MAX_VALUE).text.take(180)}")
        }
        val root = json.parseToJsonElement(rawText).jsonObject
        val text = root["choices"]?.jsonArray?.firstOrNull()?.jsonObject
            ?.get("message")?.jsonObject
            ?.get("content")?.jsonPrimitive?.contentOrNull
            ?: error("${pid.label} 返回缺少 choices[0].message.content")

        return parseRefineJson(text, pid, model, "由 ${pid.label} ($model) 完成提炼", stats)
    }

    private fun buildUserPrompt(
        input: LlmRefineInput,
        sanitizedState: JsonElement,
        sanitizedTraffic: JsonElement
    ): String = buildJsonObject {
        put("goal", input.goal)
        put("workflowName", input.workflowName)
        put("appPackage", input.appPackage)
        put("fallbackKeywords", buildJsonArray { input.fallbackKeywords.forEach { add(JsonPrimitive(it)) } })
        put("autojsDeviceState", sanitizedState)
        put("redactedProxyPinTraffic", sanitizedTraffic)
    }.toString()

    private fun parseRefineJson(
        rawJsonText: String,
        provider: LlmProviderId,
        model: String,
        routingNote: String,
        stats: RedactionStats
    ): LlmRefineOutput {
        val cleaned = rawJsonText.trim()
            .removePrefix("```json")
            .removePrefix("```")
            .removeSuffix("```")
            .trim()
        val obj = json.parseToJsonElement(cleaned).jsonObject
        val keywords = obj["refinedKeywords"]?.jsonArray
            ?.mapNotNull { it.jsonPrimitive.contentOrNull?.trim() }
            ?.filter { it.isNotEmpty() && it !in TERMINAL_TEXTS }
            .orEmpty()
        val waitMs = (obj["recommendedBrowseWaitMs"]?.jsonPrimitive?.intOrNull ?: 15000).coerceIn(1000, 120_000)
        val branches = obj["branchConditions"]?.jsonArray?.mapNotNull { el ->
            val b = el as? JsonObject ?: return@mapNotNull null
            BranchConditionHint(
                `when` = b["when"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                action = b["action"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                reason = b["reason"]?.jsonPrimitive?.contentOrNull.orEmpty()
            )
        }.orEmpty()
        val apiHints = obj["extractedApiHints"]?.jsonArray?.mapNotNull { el ->
            val h = el as? JsonObject ?: return@mapNotNull null
            ExtractedApiHint(
                endpoint = h["endpoint"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                field = h["field"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                meaning = h["meaning"]?.jsonPrimitive?.contentOrNull.orEmpty()
            )
        }.orEmpty()
        val snippet = obj["scriptSnippet"]?.jsonPrimitive?.contentOrNull.orEmpty()
        // 扫描整份模型输出（keywords/branches/apiHints/snippet），避免只在 scriptSnippet 里查漏
        val leaked = Redaction.assertNoPlaintextSecrets(cleaned)
        require(leaked.isEmpty()) { "模型输出包含疑似明文密钥：${leaked.joinToString(", ")}" }

        return LlmRefineOutput(
            refinedKeywords = keywords,
            recommendedBrowseWaitMs = waitMs,
            branchConditions = branches,
            extractedApiHints = apiHints,
            scriptSnippet = snippet,
            modelUsed = model,
            providerUsed = provider,
            routingNote = routingNote,
            redactionStats = stats
        )
    }

    /** 零外部模型的确定性规则提炼引擎，离线可用。 */
    fun runDeterministicRefiner(
        fallbackKeywords: List<String>,
        autojsDeviceState: JsonElement = JsonNull,
        redactedProxyPinTraffic: JsonElement = JsonNull
    ): LlmRefineOutput {
        val scores = linkedMapOf<String, Int>()
        fun addCandidate(text: String, weight: Int) {
            val clean = text.trim()
            if (clean.isEmpty() || clean in TERMINAL_TEXTS) return
            scores[clean] = (scores[clean] ?: 0) + weight
        }

        var maxBrowseSec = 15
        val hints = mutableListOf<ExtractedApiHint>()

        // 1. 提取 AutoJs6 设备可见动作文本
        val devObj = autojsDeviceState as? JsonObject
        val visibleTexts = devObj?.get("visibleActionTexts") as? JsonArray
        visibleTexts?.forEach { el ->
            val txt = (el as? JsonPrimitive)?.contentOrNull.orEmpty()
            if (ACTION_PREFIX_RE.containsMatchIn(txt.trim())) {
                addCandidate(txt, 3)
            }
        }

        // 2. 提取已脱敏的 ProxyPin 抓包任务列表
        val trafficObj = redactedProxyPinTraffic as? JsonObject
        val flows = trafficObj?.get("flows") as? JsonArray
        flows?.forEach { rawFlow ->
            val flow = rawFlow as? JsonObject ?: return@forEach
            val pathStr = flow["path"]?.jsonPrimitive?.contentOrNull
                ?: flow["url"]?.jsonPrimitive?.contentOrNull
                ?: "/unknown"
            val body = flow["responseBody"] as? JsonObject ?: JsonObject(emptyMap())
            val dataObj = (body["data"] as? JsonObject) ?: body
            val tasks = dataObj["tasks"] as? JsonArray
            if (tasks != null && tasks.isNotEmpty()) {
                hints += ExtractedApiHint(
                    endpoint = pathStr,
                    field = "data.tasks[].buttonText / browseSeconds",
                    meaning = "可执行任务按钮文案与最短浏览秒数"
                )
            }
            tasks?.forEach { rawTask ->
                val t = rawTask as? JsonObject ?: return@forEach
                val status = t["status"]?.jsonPrimitive?.contentOrNull.orEmpty().uppercase()
                val btn = t["buttonText"]?.jsonPrimitive?.contentOrNull.orEmpty()
                if (status != "DONE" && status != "COMPLETED" && btn.isNotEmpty()) {
                    addCandidate(btn, if (status == "CLAIMABLE") 5 else 4)
                }
                val sec = t["browseSeconds"]?.jsonPrimitive?.intOrNull ?: 0
                if (sec > 0) maxBrowseSec = maxOf(maxBrowseSec, sec)
            }
            val nextHint = body["nextActionHint"]?.jsonPrimitive?.contentOrNull.orEmpty()
            if (nextHint.isNotEmpty()) {
                hints += ExtractedApiHint(
                    endpoint = pathStr,
                    field = "nextActionHint",
                    meaning = nextHint
                )
            }
        }

        // 3. 合并兜底关键词
        fallbackKeywords.forEach { addCandidate(it, 1) }

        val sortedKeywords = scores.entries
            .sortedByDescending { it.value }
            .map { it.key }
        val waitMs = ((maxBrowseSec + 2) * 1000).coerceIn(1_000, 120_000)
        val branches = listOf(
            BranchConditionHint("屏幕出现「安全验证 / 拖动滑块」", "停手等待人工验证", "触发风控保护机制"),
            BranchConditionHint("落地页存在倒计时", "轮询归零后再等 2s 返回", "防止浏览时长不足"),
            BranchConditionHint("页面出现「已完成 / 已领取」", "跳过该任务行", "避免重复点击终态按钮")
        )
        val snippet = buildString {
            appendLine("// 由确定性规则引擎生成（已脱敏）")
            appendLine("var targetKeywords = [${sortedKeywords.joinToString(", ") { Js.quote(it) }}];")
            append("var recommendedWaitMs = $waitMs;")
        }

        return LlmRefineOutput(
            refinedKeywords = sortedKeywords,
            recommendedBrowseWaitMs = waitMs,
            branchConditions = branches,
            extractedApiHints = hints,
            scriptSnippet = snippet,
            modelUsed = DETERMINISTIC_MODEL_ID,
            providerUsed = LlmProviderId.DETERMINISTIC_RULES,
            routingNote = "使用离线确定性规则引擎完成提炼",
            redactionStats = RedactionStats(0, 0, 0)
        )
    }
}
