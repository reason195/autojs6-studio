package com.autojs6.studio.ai

import com.autojs6.studio.catalog.Catalog
import com.autojs6.studio.catalog.CodeGen
import com.autojs6.studio.catalog.ParamKind
import com.autojs6.studio.diagnose.Diagnose
import com.autojs6.studio.model.Block
import com.autojs6.studio.model.Ids
import com.autojs6.studio.model.ParamValue
import com.autojs6.studio.model.Project
import com.autojs6.studio.model.Samples
import com.autojs6.studio.model.newBlock
import com.autojs6.studio.security.Redaction
import com.autojs6.studio.ui.LayoutNode
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull

enum class AiGenMode(val id: String, val label: String) {
    CREATE_FULL("create_full", "从零生成完整脚本"),
    APPEND_STEPS("append_steps", "在当前流程末尾追加"),
    FIX_CURRENT("fix_current", "自动诊断并修复当前脚本")
}

/** 传给大模型/离线规划器的脱敏上下文请求。 */
data class AiWorkflowRequest(
    val prompt: String,
    val mode: AiGenMode = AiGenMode.CREATE_FULL,
    val appPackage: String = "",
    val appName: String = "",
    val screenNodes: List<LayoutNode> = emptyList(),
    val deepLinks: List<String> = emptyList(),
    val trafficEndpoints: List<String> = emptyList(),
    val currentBlocksSummary: String = "",
    val lastErrorLog: String = "",
    val provider: LlmProviderId = LlmProviderId.AUTO,
    val timeoutMs: Long = 35_000L
)

/** 单个可视化积木步骤蓝图（支持嵌套 children，完全白名单化，不产出裸 JS）。 */
data class AiStepSpec(
    val type: String,
    val title: String = "",
    val params: Map<String, JsonPrimitive> = emptyMap(),
    val children: List<AiStepSpec> = emptyList()
)

/** 大模型或离线规则引擎产出的零代码流程蓝图。 */
data class AiWorkflowPlan(
    val projectName: String,
    val summary: String,
    val steps: List<AiStepSpec>,
    val tips: List<String> = emptyList(),
    val modelUsed: String = LlmClient.DETERMINISTIC_MODEL_ID,
    val providerUsed: LlmProviderId = LlmProviderId.DETERMINISTIC_RULES,
    val routingNote: String = ""
)

data class AiWorkflowBuildResult(
    val accepted: Boolean,
    val project: Project,
    val addedCount: Int,
    val warnings: List<String> = emptyList(),
    val errors: List<String> = emptyList()
)

/**
 * 零代码 AI 积木脚本规划与护栏编译器：
 *  - 将真机控件树（含 compass 路径）、ProxyPin 深链/接口和报错日志压缩为高密度脱敏 Prompt；
 *  - 将大模型输出的结构化 JSON 蓝图严格按 Catalog 白名单编译为安全积木树，并过 BlockPatch 护栏校验；
 *  - 未配置外部模型或调用失败时，自动由离线确定性规划器生成多步骤可运行积木工程（不再只插单一积木）。
 */
object AiWorkflowBuilder {

    /** AI 允许生成的安全积木白名单（严禁 rawJs、funcDef 等任意代码执行积木）。 */
    val ALLOWED_BLOCK_TYPES: Set<String> = setOf(
        "autoWait",
        "kitBoot",
        "kitLaunch",
        "kitEnsureForeground",
        "kitOpenDeepLink",
        "kitGuard",
        "kitWaitFor",
        "kitClick",
        "kitWaitCountdown",
        "kitSwipeUp",
        "kitSwipe",
        "kitBack",
        "kitBackToBean",
        "kitTaskLoop",
        "kitFinish",
        "launchPackage",
        "openUrl",
        "clickNode",
        "longClickNode",
        "setTextNode",
        "waitText",
        "coordClick",
        "swipe",
        "swipeUpList",
        "pressBack",
        "pressHome",
        "pressKey",
        "sleep",
        "toast",
        "log",
        "forRange",
        "flowWhenPresent",
        "flowRepeatUntil",
        "ocrSelect",
        "httpGet",
        "httpPostJson"
    )

    private val APP_HINTS: List<Triple<Regex, String, String>> = listOf(
        Triple(Regex("京东|京豆|特价|9\\.9|秒杀|jd", RegexOption.IGNORE_CASE), "com.jingdong.app.mall", "京东"),
        Triple(Regex("淘宝|淘金币|天猫|taobao", RegexOption.IGNORE_CASE), "com.taobao.taobao", "淘宝"),
        Triple(Regex("支付宝|蚂蚁|芭芭农场|alipay", RegexOption.IGNORE_CASE), "com.eg.android.AlipayGphone", "支付宝"),
        Triple(Regex("拼多多|多多|pdd", RegexOption.IGNORE_CASE), "com.xunmeng.pinduoduo", "拼多多"),
        Triple(Regex("微信|wechat", RegexOption.IGNORE_CASE), "com.tencent.mm", "微信"),
        Triple(Regex("抖音|douyin", RegexOption.IGNORE_CASE), "com.ss.android.ugc.aweme", "抖音"),
        Triple(Regex("美团|meituan", RegexOption.IGNORE_CASE), "com.sankuai.meituan", "美团"),
        Triple(Regex("小红书|xiaohongshu", RegexOption.IGNORE_CASE), "com.xingin.xhs", "小红书")
    )

    private val lenientJson = kotlinx.serialization.json.Json { ignoreUnknownKeys = true; isLenient = true }
    private val ACTION_HINT_RE = Regex("(签到|领取|领豆|去完成|逛|浏览|打卡|抽奖|立即|点击|打开|开始|福利|补贴|红包|sign)", RegexOption.IGNORE_CASE)
    private val QUOTED_PHRASE_RE = Regex("""[「『"']([^「」『』"']{1,24})[」』"']""")
    private val SECONDS_RE = Regex("""(\d{1,3})\s*(?:秒|s\b)""", RegexOption.IGNORE_CASE)
    private val LOOP_TIMES_RE = Regex("""(?:循环|重复|执行|做)\s*(\d{1,2})\s*(?:次|轮|遍)""")

    /** 把真机节点压缩成高信息密度、可直接给大模型参考的紧凑文本（已限制条数并保留 compass 路径）。 */
    fun summarizeScreenNodes(nodes: List<LayoutNode>, limit: Int = 45): String {
        val locatable = nodes.filter { it.locatable || it.isOcrOnly }
            .sortedWith(
                compareByDescending<LayoutNode> {
                    when {
                        it.clickable -> 3
                        it.compassPath.isNotEmpty() -> 2
                        it.clickableDescendant -> 1
                        else -> 0
                    }
                }.thenBy { it.top }.thenBy { it.left }
            )
            .distinctBy { listOf(it.selectorBy, it.rawSelectorValue, it.compassPath) }
            .take(limit)
        if (locatable.isEmpty()) return "（未采集到当前屏幕控件）"
        return locatable.joinToString("\n") { n ->
            val kind = if (n.isOcrOnly) "ocr" else n.selectorBy
            val value = if (n.isOcrOnly) n.text else n.rawSelectorValue
            val clickInfo = when {
                n.clickable -> "clickable"
                n.compassPath.isNotEmpty() -> "compass=${n.compassPath}"
                n.clickableDescendant -> "childClickable"
                else -> "static"
            }
            "- [$kind] \"$value\" ($clickInfo, y=${n.top})"
        }
    }

    /** 把当前工程的积木压缩为给大模型阅读的简短目录（免去发送冗长 JSON）。 */
    fun summarizeProjectBlocks(project: Project, maxLines: Int = 40): String {
        val lines = mutableListOf<String>()
        fun walk(list: List<Block>, indent: Int) {
            for (b in list) {
                if (lines.size >= maxLines) return
                val def = Catalog.byType(b.type)
                val name = def?.let { Catalog.cleanName(it) } ?: b.type
                val pSummary = b.params.entries
                    .filter { (_, v) -> v.asText().isNotBlank() }
                    .take(4)
                    .joinToString(", ") { (k, v) -> "$k=${v.asText().take(30)}" }
                lines += "${"  ".repeat(indent)}- ${b.type}($name): $pSummary"
                b.children.values.forEach { walk(it, indent + 1) }
            }
        }
        walk(project.root.children["body"].orEmpty(), 0)
        return if (lines.isEmpty()) "（当前画布为空）" else lines.joinToString("\n")
    }

    /** 从大模型 JSON 文本解析出 [AiWorkflowPlan]。 */
    fun parsePlanJson(
        rawText: String,
        provider: LlmProviderId,
        model: String,
        routingNote: String
    ): AiWorkflowPlan {
        val cleaned = rawText.trim()
            .removePrefix("```json")
            .removePrefix("```")
            .removeSuffix("```")
            .trim()
        val leaked = Redaction.assertNoPlaintextSecrets(cleaned)
        require(leaked.isEmpty()) { "模型输出包含疑似明文密钥：${leaked.joinToString(", ")}" }

        val obj = lenientJson.parseToJsonElement(cleaned) as? JsonObject
            ?: error("模型返回不是合法 JSON 对象")

        val projectName = (obj["projectName"] as? JsonPrimitive)?.contentOrNull?.trim()
            ?.takeIf { it.isNotEmpty() } ?: "AI 生成脚本"
        val summary = (obj["summary"] as? JsonPrimitive)?.contentOrNull?.trim()
            ?.takeIf { it.isNotEmpty() } ?: "由大模型按自然语言自动生成的自动化流程"
        val tips = (obj["tips"] as? JsonArray)
            ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { s -> s.isNotEmpty() } }
            .orEmpty()
        val steps = parseStepsArray(obj["steps"] as? JsonArray, depth = 0)
        require(steps.isNotEmpty()) { "模型未返回任何可执行步骤" }

        return AiWorkflowPlan(
            projectName = sanitizeProjectName(projectName),
            summary = summary,
            steps = steps,
            tips = tips,
            modelUsed = model,
            providerUsed = provider,
            routingNote = routingNote
        )
    }

    private fun parseStepsArray(arr: JsonArray?, depth: Int): List<AiStepSpec> {
        if (arr == null || depth > 4) return emptyList()
        return arr.mapNotNull { el ->
            val o = el as? JsonObject ?: return@mapNotNull null
            val type = (o["type"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
            if (type !in ALLOWED_BLOCK_TYPES) return@mapNotNull null
            val title = (o["title"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
            val paramsObj = o["params"] as? JsonObject
            val params = LinkedHashMap<String, JsonPrimitive>()
            paramsObj?.forEach { (k, v) ->
                if (v is JsonPrimitive) params[k] = v
            }
            val kids = parseStepsArray(o["children"] as? JsonArray, depth + 1)
            AiStepSpec(type = type, title = title, params = params, children = kids)
        }
    }

    /** 离线确定性零代码规划器：无外网/无 API Key 时，结合中文意图 + 真机控件 + ProxyPin 深链生成整套可运行积木。 */
    fun buildDeterministicPlan(req: AiWorkflowRequest): AiWorkflowPlan {
        val goal = req.prompt.trim().ifBlank { "自动完成当前页面核心任务" }
        val inferredApp = inferApp(goal, req.appPackage, req.appName)
        val pkg = inferredApp.first
        val appName = inferredApp.second

        val steps = mutableListOf<AiStepSpec>()
        val tips = mutableListOf<String>()
        val isFull = req.mode == AiGenMode.CREATE_FULL

        if (isFull) {
            steps += AiStepSpec(
                type = "autoWait",
                title = "等待无障碍服务就绪"
            )
            steps += AiStepSpec(
                type = "kitBoot",
                title = "开启安全护栏（最长运行 10 分钟，防误点下单/支付）",
                params = mapOf(
                    "name" to JsonPrimitive(sanitizeProjectName("${appName}自动任务")),
                    "pkg" to JsonPrimitive(pkg),
                    "maxRuntimeMs" to JsonPrimitive(600_000)
                )
            )
            val firstDeepLink = req.deepLinks.firstOrNull { it.isNotBlank() }
            if (firstDeepLink != null && (goal.contains("深链") || goal.contains("直达") || goal.contains("活动") || req.deepLinks.isNotEmpty())) {
                steps += AiStepSpec(
                    type = "openUrl",
                    title = "通过抓包深链直达活动页",
                    params = mapOf("url" to JsonPrimitive(firstDeepLink))
                )
                steps += AiStepSpec(
                    type = "sleep",
                    title = "等待活动页加载 2.5 秒",
                    params = mapOf("ms" to JsonPrimitive(2500))
                )
            } else if (pkg.isNotBlank()) {
                steps += AiStepSpec(
                    type = "kitLaunch",
                    title = "启动并切回 $appName",
                    params = mapOf("pkg" to JsonPrimitive(pkg))
                )
            }
            steps += AiStepSpec(
                type = "kitGuard",
                title = "巡检并关闭弹窗/广告护栏"
            )
        }

        // 从用户描述的引号短语或真机真实控件里挑选目标动作按钮
        val matchedNodes = pickMatchingScreenNodes(goal, req.screenNodes)
        val quotedTerms = QUOTED_PHRASE_RE.findAll(goal).map { it.groupValues[1].trim() }.filter { it.isNotEmpty() }.distinct().toList()
        val loopCount = LOOP_TIMES_RE.find(goal)?.groupValues?.get(1)?.toIntOrNull()?.coerceIn(1, 20)
            ?: if (goal.contains("循环") || goal.contains("全部") || goal.contains("逐个") || goal.contains("做任务")) 3 else 1
        val waitSec = SECONDS_RE.find(goal)?.groupValues?.get(1)?.toIntOrNull()?.coerceIn(1, 120)
            ?: if (goal.contains("浏览") || goal.contains("逛") || goal.contains("倒计时")) 15 else 3

        val actionSteps = mutableListOf<AiStepSpec>()
        if (matchedNodes.isNotEmpty()) {
            matchedNodes.take(3).forEach { node ->
                val by = node.selectorBy.ifBlank { "text" }
                val raw = node.rawSelectorValue
                val cp = node.compassPath
                val cpNote = if (cp.isNotBlank()) "（向上寻父 $cp）" else ""
                actionSteps += AiStepSpec(
                    type = "kitWaitFor",
                    title = "等待「${node.label}」出现",
                    params = mapOf(
                        "by" to JsonPrimitive(by),
                        "match" to JsonPrimitive("contains"),
                        "value" to JsonPrimitive(raw),
                        "timeoutMs" to JsonPrimitive(10_000)
                    )
                )
                actionSteps += AiStepSpec(
                    type = "kitClick",
                    title = "安全点击「${node.label}」$cpNote",
                    params = buildMap {
                        put("by", JsonPrimitive(by))
                        put("match", JsonPrimitive("contains"))
                        put("value", JsonPrimitive(raw))
                        if (cp.isNotBlank()) put("compass", JsonPrimitive(cp))
                    }
                )
            }
            tips += "已结合真机当前画面真实控件生成定位（含 compass 寻父路径），无需手写选择器。"
        } else if (quotedTerms.isNotEmpty()) {
            quotedTerms.take(4).forEach { term ->
                actionSteps += AiStepSpec(
                    type = "kitWaitFor",
                    title = "等待「$term」出现",
                    params = mapOf(
                        "by" to JsonPrimitive("text"),
                        "match" to JsonPrimitive("contains"),
                        "value" to JsonPrimitive(term),
                        "timeoutMs" to JsonPrimitive(10_000)
                    )
                )
                actionSteps += AiStepSpec(
                    type = "kitClick",
                    title = "安全点击「$term」",
                    params = mapOf(
                        "by" to JsonPrimitive("text"),
                        "match" to JsonPrimitive("contains"),
                        "value" to JsonPrimitive(term)
                    )
                )
            }
        } else {
            val defaultBtn = when {
                goal.contains("签到") -> "签到"
                goal.contains("领豆") || goal.contains("京豆") -> "领京豆"
                goal.contains("领券") -> "领取"
                else -> "去完成"
            }
            actionSteps += AiStepSpec(
                type = "kitWaitFor",
                title = "等待「$defaultBtn」出现",
                params = mapOf(
                    "by" to JsonPrimitive("text"),
                    "match" to JsonPrimitive("contains"),
                    "value" to JsonPrimitive(defaultBtn),
                    "timeoutMs" to JsonPrimitive(10_000)
                )
            )
            actionSteps += AiStepSpec(
                type = "kitClick",
                title = "安全点击「$defaultBtn」",
                params = mapOf(
                    "by" to JsonPrimitive("text"),
                    "match" to JsonPrimitive("contains"),
                    "value" to JsonPrimitive(defaultBtn)
                )
            )
            tips += "未连接真机控件树时使用了通用按钮词「$defaultBtn」，建议连接真机勾选「读取当前画面」重新生成或用拾取器点选。"
        }

        if (goal.contains("滑动") || goal.contains("下滑") || goal.contains("逛") || goal.contains("浏览")) {
            actionSteps += AiStepSpec(
                type = "kitSwipeUp",
                title = "护栏下滑浏览列表并清缓存"
            )
        }
        if (goal.contains("倒计时") || goal.contains("浏览") || goal.contains("逛")) {
            actionSteps += AiStepSpec(
                type = "kitWaitCountdown",
                title = "等待倒计时归零（保底 ${waitSec}s）后自动返回",
                params = mapOf(
                    "minDwellSec" to JsonPrimitive(waitSec),
                    "graceSec" to JsonPrimitive(2)
                )
            )
        } else {
            actionSteps += AiStepSpec(
                type = "sleep",
                title = "等待 ${waitSec} 秒稳定页面",
                params = mapOf("ms" to JsonPrimitive(waitSec * 1000))
            )
            if (goal.contains("返回")) {
                actionSteps += AiStepSpec(type = "kitBack", title = "护栏返回上一页并清缓存")
            }
        }
        actionSteps += AiStepSpec(type = "kitGuard", title = "每轮后检查弹窗并防跳出")

        if (loopCount > 1) {
            steps += AiStepSpec(
                type = "forRange",
                title = "重复执行 $loopCount 轮任务",
                params = mapOf("var" to JsonPrimitive("round"), "times" to JsonPrimitive(loopCount)),
                children = actionSteps
            )
        } else {
            steps += actionSteps
        }

        if (isFull) {
            steps += AiStepSpec(
                type = "kitFinish",
                title = "汇总执行结果并安全结束",
                params = mapOf("result" to JsonPrimitive("auto"))
            )
        }

        if (req.mode == AiGenMode.FIX_CURRENT && req.lastErrorLog.isNotBlank()) {
            tips += "已针对最近报错补充弹窗护栏与等待步骤；配置云端/本地大模型后可获得更细粒度的自动修复建议。"
        }

        return AiWorkflowPlan(
            projectName = sanitizeProjectName("${appName}自动脚本"),
            summary = "已按「${goal.take(36)}」生成 ${steps.size} 步安全护栏流程（目标：$appName）。",
            steps = steps,
            tips = tips,
            modelUsed = LlmClient.DETERMINISTIC_MODEL_ID,
            providerUsed = LlmProviderId.DETERMINISTIC_RULES,
            routingNote = "使用离线确定性规则规划器生成完整积木流程"
        )
    }

    /** 将 [AiWorkflowPlan] 编译为通过安全护栏的 [Project]。 */
    fun compileToProject(
        plan: AiWorkflowPlan,
        baseProject: Project,
        mode: AiGenMode
    ): AiWorkflowBuildResult {
        val warnings = mutableListOf<String>()
        val compiledBlocks = plan.steps.mapNotNull { convertStepToBlock(it, warnings, depth = 0) }
        if (compiledBlocks.isEmpty()) {
            return AiWorkflowBuildResult(
                accepted = false,
                project = baseProject,
                addedCount = 0,
                warnings = warnings,
                errors = listOf("蓝图中没有通过安全校验的可执行积木")
            )
        }

        val targetBase = if (mode == AiGenMode.CREATE_FULL) {
            Samples.emptyProject(sanitizeProjectName(plan.projectName)).copy(bridge = baseProject.bridge)
        } else {
            baseProject
        }

        val ops = mutableListOf<BlockPatchOp>()
        if (mode == AiGenMode.CREATE_FULL && plan.projectName.isNotBlank()) {
            ops += BlockPatchOp.RenameProject(sanitizeProjectName(plan.projectName))
        }
        // 在追加/修复模式下，若当前工程末尾已有 kitFinish，插入到 kitFinish 之前
        val rootBody = targetBase.root.children["body"].orEmpty()
        val finishIdx = if (mode != AiGenMode.CREATE_FULL) rootBody.indexOfLast { it.type == "kitFinish" } else -1
        compiledBlocks.forEachIndexed { idx, block ->
            val insertAt = if (finishIdx >= 0) finishIdx + idx else -1
            ops += BlockPatchOp.AddBlock(block = block, parentId = targetBase.root.id, slot = "body", index = insertAt)
        }

        val guarded = BlockPatch.guardAndApply(targetBase, ops)
        if (!guarded.accepted) {
            return AiWorkflowBuildResult(
                accepted = false,
                project = baseProject,
                addedCount = 0,
                warnings = warnings,
                errors = guarded.errors
            )
        }

        val finalCode = CodeGen.code(guarded.project)
        val leaked = Redaction.assertNoPlaintextSecrets(finalCode)
        if (leaked.isNotEmpty()) {
            return AiWorkflowBuildResult(
                accepted = false,
                project = baseProject,
                addedCount = 0,
                warnings = warnings,
                errors = listOf("安全护栏拦截：生成脚本包含疑似明文凭据（${leaked.joinToString("、")}）")
            )
        }

        return AiWorkflowBuildResult(
            accepted = true,
            project = guarded.project,
            addedCount = compiledBlocks.size,
            warnings = warnings
        )
    }

    private fun convertStepToBlock(
        spec: AiStepSpec,
        warnings: MutableList<String>,
        depth: Int
    ): Block? {
        if (depth > 4) return null
        if (spec.type !in ALLOWED_BLOCK_TYPES) {
            warnings += "已跳过非白名单积木：${spec.type}"
            return null
        }
        val def = Catalog.byType(spec.type) ?: return null
        val params = LinkedHashMap<String, ParamValue>()
        def.params.forEach { pd ->
            val raw = spec.params[pd.key]
            val converted = when (pd.kind) {
                ParamKind.CODE, ParamKind.EXPR -> null // 补丁护栏严格禁止写入表达式/代码参数
                ParamKind.NUMBER -> {
                    val num = raw?.doubleOrNull ?: raw?.contentOrNull?.toDoubleOrNull()
                    if (num != null && num.isFinite()) {
                        val clamped = if (spec.type == "kitBoot" && pd.key == "maxRuntimeMs") {
                            num.coerceIn(30_000.0, 3_600_000.0)
                        } else num
                        ParamValue.Num(clamped)
                    } else null
                }
                ParamKind.CHECKBOX -> {
                    val b = raw?.booleanOrNull ?: raw?.contentOrNull?.toBooleanStrictOrNull()
                    b?.let { ParamValue.Bool(it) }
                }
                ParamKind.SELECT -> {
                    val s = raw?.contentOrNull?.trim().orEmpty()
                    if (s.isNotEmpty() && (pd.options.isEmpty() || pd.options.any { it.value == s })) {
                        ParamValue.Text(s)
                    } else null
                }
                ParamKind.TEXT -> {
                    if (spec.type == "kitBoot" && pd.key == "policyJson") null
                    else raw?.contentOrNull?.let { txt ->
                        val identKeys = Diagnose.identifierParams[spec.type].orEmpty()
                        if (pd.key in identKeys && !Diagnose.isJsIdentifier(txt.trim())) null
                        else ParamValue.Text(txt)
                    }
                }
                else -> raw?.contentOrNull?.let { ParamValue.Text(it) }
            }
            if (converted != null) params[pd.key] = converted
        }

        val block = newBlock(spec.type, params)
        if (spec.children.isNotEmpty() && def.slots.any { it.key == "body" }) {
            val childBlocks = spec.children.mapNotNull { convertStepToBlock(it, warnings, depth + 1) }
            if (childBlocks.isNotEmpty()) {
                return block.copy(children = block.children + ("body" to childBlocks))
            }
        }
        return block
    }

    private fun inferApp(goal: String, pkgHint: String, nameHint: String): Pair<String, String> {
        if (pkgHint.isNotBlank()) return pkgHint to nameHint.ifBlank { pkgHint }
        for ((re, pkg, label) in APP_HINTS) {
            if (re.containsMatchIn(goal)) return pkg to label
        }
        return "com.jingdong.app.mall" to nameHint.ifBlank { "目标应用" }
    }

    private fun pickMatchingScreenNodes(goal: String, nodes: List<LayoutNode>): List<LayoutNode> {
        val loc = nodes.filter { it.locatable && it.effectiveClickable }
        if (loc.isEmpty()) return emptyList()
        val g = goal.lowercase()
        val direct = loc.filter { n ->
            val lbl = n.label.lowercase()
            lbl.length >= 2 && (g.contains(lbl) || (lbl == "sign icon" && (g.contains("签到") || g.contains("京豆") || g.contains("sign"))))
        }
        if (direct.isNotEmpty()) return direct
        return loc.filter { ACTION_HINT_RE.containsMatchIn(it.label) }
            .sortedByDescending { if (it.clickable) 2 else if (it.compassPath.isNotEmpty()) 1 else 0 }
            .take(2)
    }

    private fun sanitizeProjectName(raw: String): String =
        raw.trim()
            .replace(Regex("""[\\/:*?"<>|\u0000-\u001F]+"""), "_")
            .take(48)
            .ifBlank { "AI自动脚本" }
}
