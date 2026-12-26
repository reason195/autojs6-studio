package com.autojs6.studio.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.autojs6.studio.bridge.McpPromptItem
import com.autojs6.studio.bridge.McpResourceItem
import com.autojs6.studio.bridge.RegisteredAgentScript
import com.autojs6.studio.bridge.editorOpen
import com.autojs6.studio.bridge.getPrompt
import com.autojs6.studio.bridge.listPrompts
import com.autojs6.studio.bridge.parseScriptRunOutcome
import com.autojs6.studio.bridge.scriptCatalog
import com.autojs6.studio.bridge.scriptRegisteredRun
import com.autojs6.studio.catalog.CodeGen
import com.autojs6.studio.importer.ImportResult
import com.autojs6.studio.importer.OfficialSampleCacheCodec
import com.autojs6.studio.importer.OfficialSampleCategory
import com.autojs6.studio.importer.OfficialSamplesSupport
import com.autojs6.studio.importer.ScriptImporter
import com.autojs6.studio.model.AgentExportMeta
import com.autojs6.studio.platform.nowMillis
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject

/** AutoJs6 6.8.1 `@agent` 已登记脚本、真机示例与 MCP Prompts 的响应式状态容器。 */
class AgentToolsState {
    var registeredScripts by mutableStateOf<List<RegisteredAgentScript>>(emptyList())
        internal set
    var registeredScriptsLoading by mutableStateOf(false)
        internal set
    var registeredScriptRunning by mutableStateOf(false)
        internal set
    var registeredScriptsStatus by mutableStateOf("")
        internal set
    var pendingConfirmScript by mutableStateOf<RegisteredAgentScript?>(null)
        internal set
    var pendingConfirmArgsJson by mutableStateOf("{}")
        internal set
    var registeredRunOutput by mutableStateOf("")
        internal set

    var deviceSamples by mutableStateOf<List<McpResourceItem>>(emptyList())
        internal set
    var deviceSamplesLoading by mutableStateOf(false)
        internal set
    var deviceSamplesStatus by mutableStateOf("")
        internal set
    /** 官方示例是否来自离线缓存（未连接手机时也能浏览/导入）。 */
    var deviceSamplesFromCache by mutableStateOf(false)
        internal set
    var deviceSamplesSavedAt by mutableStateOf(0L)
        internal set
    /** uri → 官方示例源码缓存，供详情预览、离线导入与 AI 参考使用。 */
    var sampleSources by mutableStateOf<Map<String, String>>(emptyMap())
        internal set
    var sampleCategory by mutableStateOf(OfficialSampleCategory.ALL)
        internal set
    var selectedSample by mutableStateOf<McpResourceItem?>(null)
        internal set
    var selectedSampleSource by mutableStateOf("")
        internal set
    var selectedSamplePreview by mutableStateOf<ImportResult?>(null)
        internal set
    var sampleImporting by mutableStateOf(false)
        internal set
    var sampleDetailLoading by mutableStateOf(false)
        internal set
    var sampleDetailStatus by mutableStateOf("")
        internal set
    var sampleRunningUri by mutableStateOf<String?>(null)
        internal set

    var mcpPrompts by mutableStateOf<List<McpPromptItem>>(emptyList())
        internal set
    var mcpPromptsLoading by mutableStateOf(false)
        internal set
    var mcpPromptPreview by mutableStateOf("")
        internal set
    var mcpPromptStatus by mutableStateOf("")
        internal set

    // 拉目录 / 运行脚本、刷新列表 / 导入示例拆成独立 Job，避免点击其中一个时把另一个在途任务 cancel 掉。
    internal var catalogLoadJob: Job? = null
    internal var registeredRunJob: Job? = null
    internal var samplesLoadJob: Job? = null
    internal var sampleImportJob: Job? = null
    internal var sampleDetailJob: Job? = null
    internal var promptsJob: Job? = null
}

/** 停止项目相关工具页的后台任务（切换/新建/导入项目时调用）。 */
internal fun StudioState.cancelAgentToolsJobs() {
    agentTools.catalogLoadJob?.cancel()
    agentTools.catalogLoadJob = null
    agentTools.registeredRunJob?.cancel()
    agentTools.registeredRunJob = null
    agentTools.samplesLoadJob?.cancel()
    agentTools.samplesLoadJob = null
    agentTools.sampleImportJob?.cancel()
    agentTools.sampleImportJob = null
    agentTools.sampleDetailJob?.cancel()
    agentTools.sampleDetailJob = null
    agentTools.promptsJob?.cancel()
    agentTools.promptsJob = null
    agentTools.registeredScriptsLoading = false
    agentTools.registeredScriptRunning = false
    agentTools.deviceSamplesLoading = false
    agentTools.sampleImporting = false
    agentTools.sampleDetailLoading = false
    agentTools.mcpPromptsLoading = false
}

private val AGENT_ARGS_JSON = Json { ignoreUnknownKeys = true; isLenient = true }
private val MARKER_PREFIX_RE = Regex("^//@(.+)$")

private fun StudioState.isBridgeConnected(): Boolean = deviceInfo != null || deviceStatusLevel == "ok"

/** 拉取手机工作区已登记的 `@agent` 脚本目录（`script_catalog`）。 */
fun StudioState.loadRegisteredScripts() {
    applyBridgeConfig()
    if (!isBridgeConnected()) {
        agentTools.registeredScriptsStatus = "请先连接 AutoJs6 手机"
        return
    }
    agentTools.catalogLoadJob?.cancel()
    val targetNorm = normUrl(bridgeUrl)
    agentTools.registeredScriptsLoading = true
    agentTools.registeredScriptsStatus = "正在拉取 @agent 脚本目录…"
    agentTools.catalogLoadJob = scope.launch {
        try {
            val items = withContext(Dispatchers.Default) { bridge.scriptCatalog() }
            if (normUrl(bridgeUrl) != targetNorm) return@launch
            agentTools.registeredScripts = items
            agentTools.registeredScriptsStatus = if (items.isEmpty()) {
                "手机工作区尚未登记 @agent 脚本（开启工程 @agent 头并推送到手机即可发现）"
            } else {
                "✓ 已发现 ${items.size} 个 @agent 已登记脚本"
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (normUrl(bridgeUrl) != targetNorm) return@launch
            agentTools.registeredScriptsStatus = "读取失败：${e.message ?: e::class.simpleName}"
        } finally {
            if (normUrl(bridgeUrl) == targetNorm && agentTools.catalogLoadJob === coroutineContext[kotlinx.coroutines.Job]) agentTools.registeredScriptsLoading = false
        }
    }
}

/** 触发运行已登记的 `@agent` 脚本；`confirm == "before-run"` 或 `sensitive` 风险强制人工确认。 */
fun StudioState.requestRunRegisteredScript(script: RegisteredAgentScript, argsJson: String = "{}") {
    if (script.requiresConfirm) {
        agentTools.pendingConfirmScript = script
        agentTools.pendingConfirmArgsJson = argsJson
        return
    }
    executeRegisteredScript(script, argsJson)
}

fun StudioState.confirmRunRegisteredScript() {
    val target = agentTools.pendingConfirmScript ?: return
    val args = agentTools.pendingConfirmArgsJson
    agentTools.pendingConfirmScript = null
    executeRegisteredScript(target, args)
}

fun StudioState.cancelRunRegisteredScript() {
    agentTools.pendingConfirmScript = null
}

internal fun StudioState.executeRegisteredScript(script: RegisteredAgentScript, argsJson: String) {
    applyBridgeConfig()
    if (!isBridgeConnected()) {
        toast("请先连接 AutoJs6 手机")
        return
    }
    val parsedArgs: JsonObject = try {
        val trimmed = argsJson.trim().ifEmpty { "{}" }
        AGENT_ARGS_JSON.parseToJsonElement(trimmed) as? JsonObject ?: buildJsonObject {}
    } catch (e: Exception) {
        agentTools.registeredScriptsStatus = "参数 JSON 格式无效：${e.message}"
        return
    }
    agentTools.registeredRunJob?.cancel()
    val targetNorm = normUrl(bridgeUrl)
    agentTools.registeredScriptRunning = true
    agentTools.registeredScriptsStatus = "正在运行已登记脚本 ${script.id}…"
    agentTools.registeredRunJob = scope.launch {
        try {
            val raw = withContext(Dispatchers.Default) {
                bridge.scriptRegisteredRun(
                    path = script.path.ifBlank { null },
                    id = script.id.ifBlank { null },
                    arguments = parsedArgs,
                    timeoutMs = script.timeoutMs
                )
            }
            if (normUrl(bridgeUrl) != targetNorm) return@launch
            val outcome = parseScriptRunOutcome(raw.text, raw.structuredContent)
            agentTools.registeredRunOutput = buildString {
                if (outcome.consoleEntries.isNotEmpty()) append(outcome.consoleEntries.joinToString("\n") { it.message })
                else if (raw.text.isNotBlank()) append(raw.text)
            }.trim()
            agentTools.registeredScriptsStatus = when {
                outcome.isError -> "运行失败：${outcome.exceptionMessage.orEmpty().ifBlank { "未知错误" }}"
                else -> "✓ 已执行 ${script.id}（状态：${outcome.status}）"
            }
            toast(agentTools.registeredScriptsStatus)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (normUrl(bridgeUrl) != targetNorm) return@launch
            agentTools.registeredScriptsStatus = "调用失败：${e.message ?: e::class.simpleName}"
        } finally {
            if (normUrl(bridgeUrl) == targetNorm && agentTools.registeredRunJob === coroutineContext[kotlinx.coroutines.Job]) agentTools.registeredScriptRunning = false
        }
    }
}

/** 计算指定积木在生成代码中的首行号（1-based，排除 `//@id` 标记行）。 */
internal fun lineNumberOfBlockInGeneratedCode(project: com.autojs6.studio.model.Project, blockId: String?): Int {
    if (blockId.isNullOrBlank()) return 1
    val marked = CodeGen.code(project, markers = true)
    var codeLine = 0
    var activeId: String? = null
    for (line in marked.lineSequence()) {
        val m = MARKER_PREFIX_RE.matchEntire(line)
        if (m != null) {
            activeId = m.groupValues[1]
            continue
        }
        codeLine++
        if (activeId == blockId) return codeLine.coerceAtLeast(1)
    }
    return 1
}

/** 在手机端 AutoJs6 编辑器中直接打开当前脚本并跳转到选中积木对应行（`editor_open`）。 */
fun StudioState.openSelectedBlockInDeviceEditor() {
    applyBridgeConfig()
    if (!isBridgeConnected()) {
        toast("请先连接 AutoJs6 手机")
        return
    }
    val path = repo.current.deviceScriptPath.trim()
    if (path.isBlank()) {
        toast("请先推送或同步一次脚本到手机工作区，再定位到手机编辑器")
        return
    }
    val line = lineNumberOfBlockInGeneratedCode(repo.current, repo.selectedId)
    scope.launch {
        try {
            withContext(Dispatchers.Default) { bridge.editorOpen(path, line = line, column = 1) }
            toast("已在手机编辑器定位到 $path 第 $line 行")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            toast("打开手机编辑器失败：${e.message ?: e::class.simpleName}")
        }
    }
}

/** 更新当前工程的 AutoJs6 6.8.1 `@agent` 元数据配置。仅开关/风险变更写撤销栈与弹提示，输入描述不刷屏。 */
fun StudioState.updateProjectAgentMeta(
    enabled: Boolean,
    description: String? = null,
    risk: String? = null,
    confirm: String? = null
) {
    val prev = repo.current.agentMeta
    val cur = prev ?: AgentExportMeta(description = repo.current.name)
    val nextRisk = (risk ?: cur.risk).ifBlank { "normal" }
    val nextConfirm = if (nextRisk == "sensitive") "before-run" else (confirm ?: cur.confirm).ifBlank { "never" }
    val nextDesc = description ?: cur.description.ifBlank { repo.current.name }
    val updated = cur.copy(
        enabled = enabled,
        description = nextDesc,
        risk = nextRisk,
        confirm = nextConfirm
    )
    val toggled = (prev?.enabled == true) != enabled
    val riskChanged = cur.risk != nextRisk || cur.confirm != nextConfirm
    repo.setProject(repo.current.copy(agentMeta = updated), "更新 @agent 配置", snapshot = toggled || riskChanged)
    if (toggled) {
        toast(if (enabled) "已开启 @agent 已登记脚本头输出" else "已关闭 @agent 脚本头")
    }
}

private const val OFFICIAL_SAMPLE_CACHE_FILE = "official_samples_cache.json"

/** 从本地应用私有目录恢复上次缓存的官方示例（列表 + 源码），实现离线浏览/导入。 */
internal fun StudioState.restoreOfficialSampleCache() {
    if (agentTools.deviceSamples.isNotEmpty()) return
    val cache = runCatching {
        OfficialSampleCacheCodec.decode(platform.readTextFile(OFFICIAL_SAMPLE_CACHE_FILE))
    }.getOrNull() ?: return
    if (cache.samples.isEmpty()) return
    agentTools.deviceSamples = cache.samples
    agentTools.sampleSources = cache.sources
    agentTools.deviceSamplesFromCache = true
    agentTools.deviceSamplesSavedAt = cache.savedAt
    agentTools.deviceSamplesStatus = buildString {
        append("已加载离线缓存的 ${cache.samples.size} 个官方示例")
        if (cache.sources.isNotEmpty()) append("（${cache.sources.size} 份源码可直接导入）")
        append("；连接手机后可刷新")
    }
}

private fun StudioState.persistOfficialSampleCache() {
    val at = agentTools
    if (at.deviceSamples.isEmpty()) return
    val samplesSnapshot = at.deviceSamples
    val sourcesSnapshot = at.sampleSources
    val savedAt = nowMillis()
    val deviceLabel = deviceInfo?.label.orEmpty()
    scope.launch(Dispatchers.Default) {
        val payload = runCatching {
            OfficialSampleCacheCodec.encode(
                samples = samplesSnapshot,
                sources = sourcesSnapshot,
                savedAt = savedAt,
                deviceLabel = deviceLabel
            )
        }.getOrNull() ?: return@launch
        runCatching { platform.writeTextFile(OFFICIAL_SAMPLE_CACHE_FILE, payload) }
    }
}

fun StudioState.selectOfficialSampleCategory(category: OfficialSampleCategory) {
    agentTools.sampleCategory = category
}

fun StudioState.closeOfficialSampleDetail() {
    agentTools.sampleDetailJob?.cancel()
    agentTools.sampleDetailJob = null
    agentTools.selectedSample = null
    agentTools.selectedSampleSource = ""
    agentTools.selectedSamplePreview = null
    agentTools.sampleDetailLoading = false
    agentTools.sampleDetailStatus = ""
}

private fun sampleTitle(item: McpResourceItem): String =
    item.name.ifBlank { item.uri.substringAfterLast('/') }.removeSuffix(".js")

/** 从手机端拉取官方示例目录（`autojs6://samples/`）；失败时保留已缓存的示例。 */
fun StudioState.loadDeviceSamples() {
    restoreOfficialSampleCache()
    applyBridgeConfig()
    if (!isBridgeConnected()) {
        agentTools.deviceSamplesStatus = if (agentTools.deviceSamples.isNotEmpty()) {
            "未连接 AutoJs6 手机，当前显示离线缓存的 ${agentTools.deviceSamples.size} 个官方示例"
        } else {
            "请先连接 AutoJs6 手机"
        }
        return
    }
    agentTools.samplesLoadJob?.cancel()
    val targetNorm = normUrl(bridgeUrl)
    agentTools.deviceSamplesLoading = true
    agentTools.deviceSamplesStatus = "正在读取真机官方示例列表…"
    agentTools.samplesLoadJob = scope.launch {
        try {
            val all = withContext(Dispatchers.Default) { bridge.listResources() }
            if (normUrl(bridgeUrl) != targetNorm) return@launch
            val samples = all.filter { it.uri.startsWith("autojs6://samples/") && !it.uri.contains("{") }
            if (samples.isEmpty()) {
                agentTools.deviceSamplesStatus = if (agentTools.deviceSamples.isNotEmpty()) {
                    "真机未暴露 autojs6://samples/ 示例资源，继续使用离线缓存的 ${agentTools.deviceSamples.size} 个示例"
                } else {
                    "真机未暴露 autojs6://samples/ 示例资源（请确认 MCP 服务器版本 ≥ 1.4）"
                }
                return@launch
            }
            val allowedUris = samples.map { it.uri }.toSet()
            agentTools.sampleSources = agentTools.sampleSources.filterKeys { it in allowedUris }
            agentTools.deviceSamples = samples
            agentTools.deviceSamplesFromCache = false
            agentTools.deviceSamplesSavedAt = nowMillis()
            persistOfficialSampleCache()
            agentTools.deviceSamplesStatus = "✓ 已加载 ${samples.size} 个真机官方示例（已缓存，离线可用）"
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (normUrl(bridgeUrl) != targetNorm) return@launch
            val msg = e.message ?: e::class.simpleName ?: "未知错误"
            agentTools.deviceSamplesStatus = if (agentTools.deviceSamples.isNotEmpty()) {
                "读取失败：$msg（已显示离线缓存的 ${agentTools.deviceSamples.size} 个示例）"
            } else {
                "读取失败：$msg"
            }
        } finally {
            if (normUrl(bridgeUrl) == targetNorm && agentTools.samplesLoadJob === coroutineContext[kotlinx.coroutines.Job]) agentTools.deviceSamplesLoading = false
        }
    }
}

/** 打开官方示例详情：优先用缓存源码做导入预览，未缓存时从真机读取并缓存。 */
fun StudioState.openOfficialSampleDetail(item: McpResourceItem) {
    agentTools.sampleDetailJob?.cancel()
    agentTools.selectedSample = item
    agentTools.selectedSampleSource = ""
    agentTools.selectedSamplePreview = null
    agentTools.sampleDetailStatus = ""
    val cached = agentTools.sampleSources[item.uri]
    if (!cached.isNullOrBlank()) {
        val title = sampleTitle(item)
        agentTools.selectedSampleSource = cached
        agentTools.sampleDetailLoading = true
        agentTools.sampleDetailStatus = "正在解析缓存源码并生成导入预览…"
        agentTools.sampleDetailJob = scope.launch {
            try {
                val res = withContext(Dispatchers.Default) { ScriptImporter.import(cached, title) }
                if (agentTools.selectedSample?.uri != item.uri) return@launch
                agentTools.selectedSamplePreview = res
                agentTools.sampleDetailStatus = "已使用缓存源码（${cached.length} 字符）"
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (agentTools.selectedSample?.uri == item.uri) {
                    agentTools.sampleDetailStatus = "预览解析失败：${e.message ?: e::class.simpleName}"
                }
            } finally {
                if (agentTools.selectedSample?.uri == item.uri && agentTools.sampleDetailJob === coroutineContext[kotlinx.coroutines.Job]) agentTools.sampleDetailLoading = false
            }
        }
        return
    }
    applyBridgeConfig()
    if (!isBridgeConnected()) {
        agentTools.sampleDetailStatus = "当前未连接手机，且该示例源码尚未缓存，无法预览"
        return
    }
    val targetNorm = normUrl(bridgeUrl)
    agentTools.sampleDetailLoading = true
    agentTools.sampleDetailStatus = "正在读取示例源码…"
    agentTools.sampleDetailJob = scope.launch {
        try {
            val text = withContext(Dispatchers.Default) { bridge.readResource(item.uri) }
            if (normUrl(bridgeUrl) != targetNorm) return@launch
            if (agentTools.selectedSample?.uri != item.uri) return@launch
            if (text.isBlank()) {
                agentTools.sampleDetailStatus = "示例内容为空：${item.uri}"
                return@launch
            }
            val title = sampleTitle(item)
            val res = withContext(Dispatchers.Default) { ScriptImporter.import(text, title) }
            if (normUrl(bridgeUrl) != targetNorm) return@launch
            if (agentTools.selectedSample?.uri != item.uri) return@launch
            agentTools.selectedSampleSource = text
            agentTools.selectedSamplePreview = res
            agentTools.sampleSources = agentTools.sampleSources + (item.uri to text)
            persistOfficialSampleCache()
            agentTools.sampleDetailStatus = "✓ 已读取 ${text.length} 字符（已缓存供离线使用）"
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (normUrl(bridgeUrl) != targetNorm) return@launch
            if (agentTools.selectedSample?.uri == item.uri) {
                agentTools.sampleDetailStatus = "读取失败：${e.message ?: e::class.simpleName}"
            }
        } finally {
            if (normUrl(bridgeUrl) == targetNorm && agentTools.sampleDetailJob === coroutineContext[kotlinx.coroutines.Job]) agentTools.sampleDetailLoading = false
        }
    }
}

/** 读取真机官方示例并通过 Rhino AST 导入到画布；runAfterImport=true 时导入后立即在真机运行。 */
fun StudioState.importDeviceSample(item: McpResourceItem, runAfterImport: Boolean = false) {
    applyBridgeConfig()
    val cached = agentTools.sampleSources[item.uri]
    if (cached.isNullOrBlank() && !isBridgeConnected()) {
        val msg = "请先连接 AutoJs6 手机，或先在线读取一次该示例以缓存源码"
        agentTools.deviceSamplesStatus = msg
        toast(msg)
        return
    }
    agentTools.sampleImportJob?.cancel()
    val targetNorm = normUrl(bridgeUrl)
    agentTools.sampleImporting = true
    agentTools.sampleRunningUri = if (runAfterImport) item.uri else null
    agentTools.deviceSamplesStatus = if (runAfterImport) {
        "正在导入并运行示例 ${item.name.ifBlank { item.uri }}…"
    } else {
        "正在导入示例 ${item.name.ifBlank { item.uri }}…"
    }
    agentTools.sampleImportJob = scope.launch {
        try {
            val text = cached?.takeIf { it.isNotBlank() } ?: withContext(Dispatchers.Default) {
                bridge.readResource(item.uri)
            }
            if (cached.isNullOrBlank() && normUrl(bridgeUrl) != targetNorm) return@launch
            if (text.isBlank()) {
                agentTools.deviceSamplesStatus = "示例内容为空：${item.uri}"
                return@launch
            }
            if (cached.isNullOrBlank()) {
                agentTools.sampleSources = agentTools.sampleSources + (item.uri to text)
                persistOfficialSampleCache()
            }
            val title = sampleTitle(item)
            val res = withContext(Dispatchers.Default) { ScriptImporter.import(text, title) }
            if (cached.isNullOrBlank() && normUrl(bridgeUrl) != targetNorm) return@launch
            repo.snapshot("从真机导入示例")
            repo.setProjectDirect(res.project)
            agentTools.deviceSamplesStatus = "✓ 已导入「$title」（${res.mappedCount} 个积木 / ${res.moduleCount} 个模块 / ${res.rawCount} 段保留 JS）"
            toast("已从真机导入示例「$title」")
            if (runAfterImport) {
                if (isBridgeConnected()) {
                    closeOfficialSampleDetail()
                    runOnDevice()
                } else {
                    agentTools.deviceSamplesStatus = "✓ 已导入「$title」，但当前未连接手机，无法运行"
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (cached.isNullOrBlank() && normUrl(bridgeUrl) != targetNorm) return@launch
            agentTools.deviceSamplesStatus = "导入失败：${e.message ?: e::class.simpleName}"
        } finally {
            if (normUrl(bridgeUrl) == targetNorm && agentTools.sampleImportJob === coroutineContext[kotlinx.coroutines.Job]) {
                agentTools.sampleImporting = false
                agentTools.sampleRunningUri = null
            }
        }
    }
}

/** 拉取 MCP 服务端内置 Prompt 模板列表（`prompts/list`）。 */
fun StudioState.loadMcpPrompts() {
    applyBridgeConfig()
    if (!isBridgeConnected()) {
        agentTools.mcpPromptStatus = "请先连接 AutoJs6 手机"
        return
    }
    agentTools.promptsJob?.cancel()
    val targetNorm = normUrl(bridgeUrl)
    agentTools.mcpPromptsLoading = true
    agentTools.mcpPromptStatus = "正在查询 MCP 内置 Prompt…"
    agentTools.promptsJob = scope.launch {
        try {
            val prompts = withContext(Dispatchers.Default) { bridge.listPrompts() }
            if (normUrl(bridgeUrl) != targetNorm) return@launch
            agentTools.mcpPrompts = prompts
            agentTools.mcpPromptStatus = if (prompts.isEmpty()) {
                "当前 MCP 服务端未提供 prompts/list 模板"
            } else {
                "✓ 已发现 ${prompts.size} 个内置提示词模板"
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (normUrl(bridgeUrl) != targetNorm) return@launch
            agentTools.mcpPromptStatus = "读取失败：${e.message ?: e::class.simpleName}"
        } finally {
            if (normUrl(bridgeUrl) == targetNorm && agentTools.promptsJob === coroutineContext[kotlinx.coroutines.Job]) agentTools.mcpPromptsLoading = false
        }
    }
}

/** 读取指定 MCP Prompt 模板全文（`prompts/get`）供排障/复制。 */
fun StudioState.fetchMcpPrompt(name: String, arguments: Map<String, String> = emptyMap()) {
    applyBridgeConfig()
    if (!isBridgeConnected()) {
        toast("请先连接 AutoJs6 手机")
        return
    }
    agentTools.promptsJob?.cancel()
    val targetNorm = normUrl(bridgeUrl)
    agentTools.mcpPromptsLoading = true
    agentTools.mcpPromptStatus = "正在拉取提示词 $name…"
    agentTools.promptsJob = scope.launch {
        try {
            val text = withContext(Dispatchers.Default) { bridge.getPrompt(name, arguments) }
            if (normUrl(bridgeUrl) != targetNorm) return@launch
            agentTools.mcpPromptPreview = text
            agentTools.mcpPromptStatus = if (text.isBlank()) "提示词内容为空" else "✓ 已加载 $name（${text.length} 字）"
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (normUrl(bridgeUrl) != targetNorm) return@launch
            agentTools.mcpPromptStatus = "拉取失败：${e.message ?: e::class.simpleName}"
        } finally {
            if (normUrl(bridgeUrl) == targetNorm && agentTools.promptsJob === coroutineContext[kotlinx.coroutines.Job]) agentTools.mcpPromptsLoading = false
        }
    }
}
