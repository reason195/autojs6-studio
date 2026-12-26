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
import com.autojs6.studio.model.LayoutNode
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
    val projectModulesSummary: String = "",
    val diagnosticsSummary: String = "",
    val lastErrorLog: String = "",
    /** 来自手机端官方示例（autojs6://samples/）的参考写法片段（不可信数据，仅作风格参考）。 */
    val officialSampleRefs: String = "",
    val provider: LlmProviderId = LlmProviderId.AUTO,
    val timeoutMs: Long = 120_000L
)

/** 单个可视化积木步骤蓝图（支持嵌套 children，完全白名单化，不产出裸 JS）。 */
data class AiStepSpec(
    val type: String,
    val title: String = "",
    val params: Map<String, JsonPrimitive> = emptyMap(),
    val children: List<AiStepSpec> = emptyList()
)

/** 大模型产出的零代码流程蓝图。 */
data class AiWorkflowPlan(
    val projectName: String,
    val summary: String,
    val steps: List<AiStepSpec>,
    val tips: List<String> = emptyList(),
    val modelUsed: String = "",
    val providerUsed: LlmProviderId = LlmProviderId.AUTO,
    val routingNote: String = "",
    val fallbackFromError: String = ""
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
 *  - 将大模型输出的结构化 JSON 蓝图严格按 Catalog 白名单编译为安全积木树，并过 BlockPatch 护栏校验。
 */
object AiWorkflowBuilder {

    /** AI 允许生成的安全积木白名单（严禁 rawJs、funcDef 等任意代码执行积木）。 */
    val ALLOWED_BLOCK_TYPES: Set<String> = setOf(
        "autoWait",
        "comment",
        // AutoJs6 6.8.1 原生积木（默认首选）
        "launchAndWait",
        "backToApp",
        "backUntil",
        "smartClick",
        "clickIfExists",
        "clickAny",
        "scrollUntil",
        "typeInto",
        "dismissPopups",
        "waitForStable",
        "waitForGone",
        "toggleNode",
        "selectClick",
        // 旧版护栏积木（兼容修复已有旧工程）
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
        "httpPostJson",
        "moduleCall"
    )

    private val lenientJson = kotlinx.serialization.json.Json { ignoreUnknownKeys = true; isLenient = true }
    private val QUOTED_PHRASE_RE = Regex("""[「『"']([^「」『』"']{1,24})[」』"']""")
    // Used repeatedly while compiling plans; keep regex compilation out of this hot path.
    private val UNSAFE_PROJECT_NAME_RE = Regex("""[\\/:*?"<>|\u0000-\u001F]+""")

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

    /** 把当前工程的主流程积木压缩为给大模型阅读的编号目录（保留完整关键参数，避免修复时丢失选择器/URL/模块引用）。 */
    fun summarizeProjectBlocks(project: Project, maxLines: Int = 80): String {
        val lines = mutableListOf<String>()
        var topIndex = 0
        fun walk(list: List<Block>, indent: Int) {
            for (b in list) {
                if (lines.size >= maxLines) return
                val def = Catalog.byType(b.type)
                val name = def?.let { Catalog.cleanName(it) } ?: b.type
                val pSummary = b.params.entries
                    .filter { (_, v) -> v.asText().isNotBlank() }
                    .joinToString(", ") { (k, v) ->
                        "$k=${Redaction.redactAndTruncate(v.asText(), 120)}"
                    }
                val prefix = if (indent == 0) {
                    topIndex++
                    "$topIndex."
                } else {
                    "${"  ".repeat(indent)}-"
                }
                lines += "$prefix ${b.type}($name): $pSummary"
                b.children.values.forEach { walk(it, indent + 1) }
            }
        }
        walk(project.root.children["body"].orEmpty(), 0)
        return if (lines.isEmpty()) "（当前画布为空）" else lines.joinToString("\n")
    }

    /** 汇总当前工程已提炼的可复用模块（供大模型在修复模式中保留 moduleCall 引用）。 */
    fun summarizeProjectModules(project: Project, maxModules: Int = 16): String {
        if (project.modules.isEmpty()) return ""
        return project.modules.take(maxModules).joinToString("\n") { mod ->
            val body = mod.children["body"].orEmpty()
            val preview = body.take(8).joinToString(" -> ") { b ->
                val v = listOf("value", "url", "pkg").firstNotNullOfOrNull { key ->
                    b.params[key]?.asText()?.takeIf { it.isNotBlank() }?.let { Redaction.redactAndTruncate(it, 24) }
                }.orEmpty()
                if (v.isNotBlank()) "${b.type}($v)" else b.type
            }
            val more = if (body.size > 8) " …(共${body.size}步)" else ""
            "- module id=${mod.id}, name=${mod.name}: [$preview$more]"
        }
    }

    /** 汇总静态诊断发现的问题（缺失护栏、空选择器、无效参数等）。 */
    fun summarizeDiagnostics(project: Project, maxIssues: Int = 15): String {
        val issues = Diagnose.scan(project)
        if (issues.isEmpty()) return ""
        return issues.take(maxIssues).joinToString("\n") { issue ->
            val blockTag = issue.blockId?.let { " [block=$it]" }.orEmpty()
            val detail = Redaction.redactAndTruncate(issue.hint.ifBlank { issue.plainReason }, 300)
            "- [${issue.level.name}]$blockTag ${Redaction.redactAndTruncate(issue.title, 100)}: $detail"
        }
    }

    /** 从大模型 JSON 文本解析出 [AiWorkflowPlan]。 */
    fun parsePlanJson(
        rawText: String,
        provider: LlmProviderId,
        model: String,
        routingNote: String
    ): AiWorkflowPlan {
        val cleaned = LlmClient.extractJsonObjectText(rawText)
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
            parseStepObject(o, depth)
        }
    }

    /** 解析单个白名单积木蓝图对象（内联补丁 / 诊断方案复用同一套白名单入口）。 */
    fun parseStepObject(o: JsonObject, depth: Int = 0): AiStepSpec? {
        if (depth > 4) return null
        val type = (o["type"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
        if (type !in ALLOWED_BLOCK_TYPES) return null
        val title = (o["title"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
        val paramsObj = o["params"] as? JsonObject
        val params = LinkedHashMap<String, JsonPrimitive>()
        paramsObj?.forEach { (k, v) ->
            if (v is JsonPrimitive) params[k] = v
        }
        val kids = parseStepsArray(o["children"] as? JsonArray, depth + 1)
        return AiStepSpec(type = type, title = title, params = params, children = kids)
    }

    /**
     * 将单条蓝图编译为积木（白名单、参数契约与代码/表达式禁用规则与整套生成一致）。
     * 供内联补丁、诊断方案等需要把模型输出转成 [BlockPatchOp.AddBlock] 的入口复用。
     */
    fun compileStepSpecForPatch(
        spec: AiStepSpec,
        warnings: MutableList<String>,
        validModuleIds: Set<String> = emptySet()
    ): Block? = convertStepToBlock(spec, warnings, depth = 0, validModuleIds = validModuleIds)

    /** 将 [AiWorkflowPlan] 编译为通过安全护栏的 [Project]。 */
    fun compileToProject(
        plan: AiWorkflowPlan,
        baseProject: Project,
        mode: AiGenMode,
        failedLogHint: String = ""
    ): AiWorkflowBuildResult {
        val warnings = mutableListOf<String>()
        // CREATE_FULL 的目标工程是全新的空工程（没有任何模块）：拿当前工程的模块 id 去校验
        // 会让 moduleCall 通过校验、生成时代码却变成 `// 未选择模块`——一步动作静默消失。
        val validModuleIds = if (mode == AiGenMode.CREATE_FULL) emptySet() else baseProject.modules.map { it.id }.toSet()
        val compiledBlocks = plan.steps.mapNotNull { convertStepToBlock(it, warnings, depth = 0, validModuleIds = validModuleIds) }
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

        val rootBody = targetBase.root.children["body"].orEmpty()
        var finalAddedCount = compiledBlocks.size

        if (mode == AiGenMode.FIX_CURRENT && rootBody.isNotEmpty()) {
            val isFullReplacement = compiledBlocks.any { it.type in setOf("autoWait", "kitBoot", "kitFinish") }
            if (isFullReplacement) {
                // 完整修复流程：保留原有 modules / tests / bridge，替换主流程并保底保留原有护栏积木
                val oldAutoWait = rootBody.firstOrNull { it.type == "autoWait" }
                val oldBoot = rootBody.firstOrNull { it.type == "kitBoot" }
                val oldGuard = rootBody.firstOrNull { it.type == "kitGuard" }
                val oldFinish = rootBody.lastOrNull { it.type == "kitFinish" }
                // 全量替换时原样保留旧护栏积木（同 id / 同参数）：既保住 policyJson 与 maxRuntimeMs 的
                // 既有策略，也避免新 id 绕过 BlockPatch 的「既有 kitBoot 超时不可放大 2 倍」校验。
                val finalBlocks = compiledBlocks.filterNot { it.type == "kitBoot" && oldBoot != null }.toMutableList()
                if (oldBoot != null) {
                    val insertIdx = if (finalBlocks.firstOrNull()?.type == "autoWait") 1 else 0
                    finalBlocks.add(insertIdx, oldBoot)
                }
                if (oldAutoWait != null && finalBlocks.none { it.type == "autoWait" }) {
                    finalBlocks.add(0, oldAutoWait)
                }
                if (oldGuard != null && finalBlocks.none { it.type == "kitGuard" }) {
                    val bootIdx = finalBlocks.indexOfFirst { it.type == "kitBoot" }
                    val insertIdx = (bootIdx + 1).coerceAtLeast(0).coerceAtMost(finalBlocks.size)
                    finalBlocks.add(insertIdx, oldGuard)
                }
                if (oldFinish != null && finalBlocks.none { it.type == "kitFinish" }) {
                    finalBlocks.add(oldFinish)
                }
                rootBody.forEach { oldBlock ->
                    ops += BlockPatchOp.RemoveBlock(oldBlock.id)
                }
                finalBlocks.forEach { block ->
                    ops += BlockPatchOp.AddBlock(block = block, parentId = targetBase.root.id, slot = "body", index = -1)
                }
                finalAddedCount = finalBlocks.size
            } else {
                // 局部修复补丁：优先原地替换日志中报错指向的失败节点，再插入补丁（若未定位到则在 kitFinish 前插入）
                val badTerms = QUOTED_PHRASE_RE.findAll(failedLogHint)
                    .map { it.groupValues[1].trim() }
                    .filter { it.length >= 2 }
                    .toSet()
                val guardTypes = setOf("autoWait", "kitBoot", "kitGuard", "kitFinish")
                val badIndexes = if (badTerms.isNotEmpty()) {
                    rootBody.mapIndexedNotNull { idx, b ->
                        if (b.type in guardTypes) null
                        else {
                            val v = b.params["value"]?.asText().orEmpty()
                            if (v.isNotBlank() && badTerms.any { term -> v.contains(term) || term.contains(v) }) idx else null
                        }
                    }
                } else emptyList()

                if (badIndexes.isNotEmpty()) {
                    val insertBase = badIndexes.first()
                    badIndexes.reversed().forEach { idx ->
                        ops += BlockPatchOp.RemoveBlock(rootBody[idx].id)
                    }
                    compiledBlocks.forEachIndexed { offset, block ->
                        ops += BlockPatchOp.AddBlock(
                            block = block,
                            parentId = targetBase.root.id,
                            slot = "body",
                            index = insertBase + offset
                        )
                    }
                } else {
                    val finishIdx = rootBody.indexOfLast { it.type == "kitFinish" }
                    compiledBlocks.forEachIndexed { idx, block ->
                        val insertAt = if (finishIdx >= 0) finishIdx + idx else -1
                        ops += BlockPatchOp.AddBlock(block = block, parentId = targetBase.root.id, slot = "body", index = insertAt)
                    }
                }
            }
        } else {
            val finishIdx = if (mode != AiGenMode.CREATE_FULL) rootBody.indexOfLast { it.type == "kitFinish" } else -1
            compiledBlocks.forEachIndexed { idx, block ->
                val insertAt = if (finishIdx >= 0) finishIdx + idx else -1
                ops += BlockPatchOp.AddBlock(block = block, parentId = targetBase.root.id, slot = "body", index = insertAt)
            }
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
        // 增量比对：只拦截本次生成新增的明文凭据，避免工程里已有的 rawJs/参数误伤所有修复
        val beforeCode = if (mode == AiGenMode.CREATE_FULL) "" else CodeGen.code(baseProject)
        val secretsBefore = Redaction.countPlaintextSecrets(beforeCode)
        val secretsAfter = Redaction.countPlaintextSecrets(finalCode)
        val newSecrets = secretsAfter.filter { (label, cnt) -> cnt > (secretsBefore[label] ?: 0) }.keys
        if (newSecrets.isNotEmpty()) {
            return AiWorkflowBuildResult(
                accepted = false,
                project = baseProject,
                addedCount = 0,
                warnings = warnings,
                errors = listOf("安全护栏拦截：生成脚本新增疑似明文凭据（${newSecrets.joinToString("、")}）")
            )
        }

        return AiWorkflowBuildResult(
            accepted = true,
            project = guarded.project,
            addedCount = finalAddedCount,
            warnings = warnings
        )
    }

    private fun convertStepToBlock(
        spec: AiStepSpec,
        warnings: MutableList<String>,
        depth: Int,
        validModuleIds: Set<String> = emptySet()
    ): Block? {
        if (depth > 4) return null
        if (spec.type !in ALLOWED_BLOCK_TYPES) {
            warnings += "已跳过非白名单积木：${spec.type}"
            return null
        }

        // 参数契约归一化：
        // 1) kitWaitFor/kitClick 仅支持 by=text|desc；textContains/descContains 映射到 text/desc+contains，
        //    id/idMatches/className 等自动降级为支持全套选择器的 waitText/clickNode，避免静默退化成 text 点空。
        // 2) forRange 兼容旧/大模型常用别名 var->i、times->n。
        // 3) kitLaunch 无参数（pkg 在 kitBoot 配置），忽略无效的 pkg/waitMs。
        var effectiveType = spec.type
        val normalizedParams = LinkedHashMap<String, JsonPrimitive>(spec.params)
        if (effectiveType == "kitWaitFor" || effectiveType == "kitClick") {
            val rawBy = normalizedParams["by"]?.contentOrNull?.trim().orEmpty()
            when (rawBy) {
                "", "text", "desc" -> Unit
                "textContains" -> {
                    normalizedParams["by"] = JsonPrimitive("text")
                    normalizedParams["match"] = JsonPrimitive("contains")
                }
                "descContains" -> {
                    normalizedParams["by"] = JsonPrimitive("desc")
                    normalizedParams["match"] = JsonPrimitive("contains")
                }
                else -> {
                    if (effectiveType == "kitWaitFor") {
                        effectiveType = "waitText"
                        normalizedParams["timeoutMs"]?.let { normalizedParams.putIfAbsent("timeout", it) }
                    } else {
                        effectiveType = "clickNode"
                    }
                }
            }
        } else if (effectiveType == "forRange") {
            if (!normalizedParams.containsKey("i") && normalizedParams.containsKey("var")) {
                normalizedParams["i"] = normalizedParams.getValue("var")
            }
            if (!normalizedParams.containsKey("n") && normalizedParams.containsKey("times")) {
                normalizedParams["n"] = normalizedParams.getValue("times")
            }
        } else if (effectiveType == "kitLaunch") {
            normalizedParams.clear()
        }

        if (effectiveType == "moduleCall") {
            val modId = normalizedParams["module"]?.contentOrNull?.trim().orEmpty()
            if (modId.isEmpty() || modId !in validModuleIds) {
                warnings += "已跳过不存在的模块调用：$modId"
                return null
            }
        }
        val def = Catalog.byType(effectiveType) ?: return null
        val params = LinkedHashMap<String, ParamValue>()
        def.params.forEach { pd ->
            val raw = normalizedParams[pd.key]
            val converted = when (pd.kind) {
                ParamKind.CODE, ParamKind.EXPR -> null // 补丁护栏严格禁止写入表达式/代码参数
                ParamKind.NUMBER -> {
                    val num = raw?.doubleOrNull ?: raw?.contentOrNull?.toDoubleOrNull()
                    if (num != null && num.isFinite()) {
                        val clamped = if (effectiveType == "kitBoot" && pd.key == "maxRuntimeMs") {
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
                    if (effectiveType == "kitBoot" && pd.key == "policyJson") null
                    else raw?.contentOrNull?.let { txt ->
                        val identKeys = Diagnose.identifierParams[effectiveType].orEmpty()
                        if (pd.key in identKeys && !Diagnose.isJsIdentifier(txt.trim())) null
                        else ParamValue.Text(txt)
                    }
                }
                else -> raw?.contentOrNull?.let { ParamValue.Text(it) }
            }
            if (converted != null) params[pd.key] = converted
        }

        var block = newBlock(effectiveType, params)
        // newBlock 会用 Catalog 默认值补全所有参数：CODE/EXPR 默认值非空（如 httpPostJson.payload="{}"）
        // 会被 BlockPatch 护栏拒绝。AI 通道禁止写表达式/代码参数，这里统一清空为空白文本。
        val codeExprKeys = def.params.filter { it.kind == ParamKind.CODE || it.kind == ParamKind.EXPR }.map { it.key }
        if (codeExprKeys.isNotEmpty()) {
            val cleared = block.params.toMutableMap()
            codeExprKeys.forEach { k -> cleared[k] = ParamValue.Text("") }
            block = block.copy(params = cleared)
        }
        if (spec.children.isNotEmpty() && def.slots.any { it.key == "body" }) {
            val childBlocks = spec.children.mapNotNull { convertStepToBlock(it, warnings, depth + 1, validModuleIds) }
            if (childBlocks.isNotEmpty()) {
                return block.copy(children = block.children + ("body" to childBlocks))
            }
        }
        return block
    }

    private fun sanitizeProjectName(raw: String): String =
        raw.trim()
            .replace(UNSAFE_PROJECT_NAME_RE, "_")
            .take(48)
            .ifBlank { "AI自动脚本" }
}
