package com.autojs6.studio.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.autojs6.studio.ai.BlockPatch
import com.autojs6.studio.ai.BlockPatchOp
import com.autojs6.studio.ai.LlmClient
import com.autojs6.studio.ai.LlmConfig
import com.autojs6.studio.ai.LlmModelInfo
import com.autojs6.studio.ai.LlmProviderId
import com.autojs6.studio.ai.LlmRefineInput
import com.autojs6.studio.ai.LlmRefineOutput
import com.autojs6.studio.audit.AuditController
import com.autojs6.studio.audit.AuditRow
import com.autojs6.studio.bridge.BridgeException
import com.autojs6.studio.bridge.CallMcpGatewayOptions
import com.autojs6.studio.bridge.DeviceInfo
import com.autojs6.studio.bridge.DualMcpGateway
import com.autojs6.studio.bridge.McpClient
import com.autojs6.studio.bridge.McpServerId
import com.autojs6.studio.bridge.McpTransport
import com.autojs6.studio.bridge.ProxyPinBridge
import com.autojs6.studio.bridge.ProxyPinFlow
import com.autojs6.studio.security.Redaction
import com.autojs6.studio.security.RedactionReport
import com.autojs6.studio.security.UrlSecurity
import com.autojs6.studio.catalog.CodeGen
import com.autojs6.studio.diagnose.Diagnose
import com.autojs6.studio.diagnose.Issue
import com.autojs6.studio.model.ParamValue
import com.autojs6.studio.model.Block
import com.autojs6.studio.model.Project
import com.autojs6.studio.model.newBlock
import com.autojs6.studio.store.ProjectRepo
import com.autojs6.studio.model.Samples
import com.autojs6.studio.picker.PickKind
import com.autojs6.studio.picker.PickTarget
import com.autojs6.studio.picker.PickerController
import com.autojs6.studio.picker.PickerState
import com.autojs6.studio.platform.Platform
import com.autojs6.studio.platform.nowMillis
import com.autojs6.studio.recorder.RecorderController
import com.autojs6.studio.recorder.RecorderState
import com.autojs6.studio.runtime.LogEntry
import com.autojs6.studio.runtime.RunResult
import com.autojs6.studio.step.StepEntry
import com.autojs6.studio.step.StepTemplates
import com.autojs6.studio.step.TemplateActionDef
import com.autojs6.studio.step.NodeTapStep
import com.autojs6.studio.runtime.RunControl
import com.autojs6.studio.runtime.RunEngine
import com.autojs6.studio.runtime.SimNode
import com.autojs6.studio.runtime.SimSink
import com.autojs6.studio.runtime.SimStateView
import com.autojs6.studio.runtime.TestResult
import io.ktor.client.HttpClient
import io.ktor.client.engine.HttpClientEngineFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

    // ---- ProxyPin 设备记忆 / 删除 -------------------------------------------

    /** 把当前 ProxyPin 地址存入已保存设备列表，并记住它与令牌的绑定。 */
    fun StudioState.saveCurrentProxyPinDevice() {
        if (proxyPinUrl.isBlank()) return
        repo.saveProxyPinDevice(proxyPinUrl, "")
        if (proxyPinToken.isNotBlank()) {
            runCatching {
                bridge.setAuthFor(proxyPinUrl, proxyPinToken)
                persistTokens()
            }
        }
        persistBridgeConfig()
        toast("已保存 ProxyPin 设备")
    }

    /** 切到另一台已保存的 ProxyPin 设备：按 URL 换令牌，绝不把上一台的 Bearer 带过去。 */
    fun StudioState.switchProxyPinDevice(url: String) {
        if (url.isBlank()) return
        proxyPinUrl = url
        proxyPinToken = proxyPinTokenFor(url)
        runCatching { proxyPin.configure(url, proxyPinToken, allowLocal = true) }
        persistAiConfig()
        persistAiTokens()
        val host = url.removePrefix("http://").removePrefix("https://")
        toast(if (proxyPinToken.isBlank()) "已切换到 $host，但还没有保存令牌" else "已切换到 $host")
    }

    /**
     * 删除一台已保存的 ProxyPin 设备；删的是当前地址则切回第一台/默认地址。
     * 令牌按 URL 保存，删除设备时同步删除它的令牌；切到剩余设备时重新取令牌。
     */
    fun StudioState.deleteSavedProxyPinDevice(url: String) {
        if (url.isBlank()) return
        val wasCurrent = url == proxyPinUrl
        repo.removeProxyPinDevice(url)
        runCatching { bridge.setAuthFor(url, "") }
        persistTokens()
        persistBridgeConfig()
        if (wasCurrent) {
            val remaining = repo.current.bridge.proxyPinDevices
            proxyPinUrl = remaining.firstOrNull()?.url ?: "http://127.0.0.1:9127/mcp"
            proxyPinToken = proxyPinTokenFor(proxyPinUrl)
            runCatching { proxyPin.configure(proxyPinUrl, proxyPinToken, allowLocal = true) }
            persistAiConfig()
            persistAiTokens()
        }
        toast("已删除 ProxyPin 设备（不可撤销，可重新导入配置）")
    }

    fun StudioState.switchDevice(url: String) {
        if (url.isBlank()) return
        bridgeUrl = url
        repo.updateBridgeUrl(url)
        bridge.setUrl(url)
        bridgeToken = bridge.authMap()[normUrl(url)]?.removePrefix("Bearer ").orEmpty()
        persistBridgeConfig()
        applyBridgeConfig()
        toast("已切换到 ${url.removePrefix("http://").removePrefix("https://")}")
    }

    /** 测试 ProxyPin MCP 连通性：tools/list 探活（任何 MCP 服务都响应，不依赖具体工具名）。 */
    fun StudioState.testProxyPinConnection() {
        if (proxyPinUrl.isBlank()) { toast("先填 ProxyPin MCP 地址"); return }
        scope.launch {
            proxyPinTestStatus = "测试中…"
            proxyPinTestLevel = "run"
            try {
                proxyPin.configure(proxyPinUrl, proxyPinToken, allowLocal = true)
                val tools = proxyPin.listTools(
                    timeoutMs = 15_000,
                    transport = effectiveMcpTransport,
                    devMode = devMode
                )
                val names = ((tools as? JsonObject)?.get("tools") as? JsonArray)
                    ?.mapNotNull { (it as? JsonObject)?.get("name")?.let { n -> (n as? JsonPrimitive)?.contentOrNull } }
                    .orEmpty()
                val flowTool = when {
                    "list_flows" in names -> "list_flows"
                    "list_http_flows" in names -> "list_http_flows（旧版兼容）"
                    else -> null
                }
                proxyPinTestStatus = when {
                    names.isEmpty() -> "已连接，但工具列表为空；确认地址指向 ProxyPin MCP"
                    flowTool == null -> "已连接，但未找到 list_flows/list_http_flows：可能是 AutoJs6 设备 MCP，或 ProxyPin 版本过旧"
                    else -> "连接正常（${names.size} 个工具，$flowTool 可用）"
                }
                proxyPinTestLevel = if (flowTool != null) "ok" else "err"
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                proxyPinTestStatus = "连接失败：${e.message}"
                proxyPinTestLevel = "err"
            }
        }
    }

    // ---- MCP config import ---------------------------------------------------------------
    /** Text in the "粘贴配置" box on the device pane. */

    /**
     * Saves every device found in [text], keeps their tokens (in memory, or on disk when
     * 「记住令牌」 is on) and switches to the first one. Returns how many were imported.
     */
    fun StudioState.importMcpConfig(text: String, source: String): Int {
        val parsed = com.autojs6.studio.bridge.McpConfigParser.parse(text)
        if (parsed.isEmpty()) {
            toast("$source 里没有找到 MCP 地址（支持 mcpServers JSON、URL、IP，每行一台）")
            return 0
        }
        // Same gate as ProxyPin import: an imported file must not be able to point the client at
        // a metadata endpoint or smuggle CR/LF into the Authorization header.
        val rejected = mutableListOf<String>()
        val found = parsed.filter { c ->
            val reason = com.autojs6.studio.bridge.McpImportCheck.reject(c.url, c.token)
            if (reason != null) rejected += "${redactUrlForLog(c.url)}：$reason"
            reason == null
        }
        rejected.forEach { appendDevice("error", "已跳过 $it") }
        if (found.isEmpty()) {
            toast("$source 里的 MCP 地址都被安全策略拒绝了，详情见设备日志")
            return 0
        }
        // 分流：ProxyPin 特征（名字含 proxypin，或端口 9127/9000）进 ProxyPin 配置，
        // 其余进 AutoJs6 设备列表。这样把「一加 MCP + 魅族 MCP + ProxyPin MCP」合成一份文本
        // 粘贴/选文件，一次导入全部到位，不用分两个入口各导一次。
        val (proxies, auto) = found.partition { isProxyPinEntry(it) }
        // ---- AutoJs6 设备 ----
        auto.forEach { c ->
            repo.saveDevice(c.url, com.autojs6.studio.bridge.McpConfigParser.label(c))
            if (c.token.isNotEmpty()) bridge.setAuthFor(c.url, c.token)
        }
        persistTokens()
        if (auto.isNotEmpty()) {
            val first = auto.first()
            bridgeUrl = first.url
            repo.updateBridgeUrl(first.url)
            bridge.setUrl(first.url)
            bridgeToken = first.token.ifBlank { bridge.authMap()[normUrl(first.url)]?.removePrefix("Bearer ").orEmpty() }
            persistBridgeConfig()
            applyBridgeConfig()
        }
        // ---- ProxyPin 设备（全部存入设备列表，激活第一台） ----
        var proxyApplied = 0
        val proxyOk = mutableListOf<com.autojs6.studio.bridge.McpServerConfig>()
        proxies.forEach { c ->
            val reason = com.autojs6.studio.bridge.ProxyPinImport.checkBeforeWrite(c.url, c.token)
            if (reason != null) { appendDevice("error", "ProxyPin ${redactUrlForLog(c.url)}：$reason"); return@forEach }
            runCatching { proxyPin.configure(c.url, c.token, allowLocal = true) }
                .onFailure { e -> appendDevice("error", "ProxyPin 配置失败：${e.message}") }
                .onSuccess {
                    proxyOk += c
                    repo.saveProxyPinDevice(c.url, com.autojs6.studio.bridge.McpConfigParser.label(c))
                    // 每台都按 URL 保存，切设备时才能取回自己的令牌
                    if (c.token.isNotEmpty()) runCatching { bridge.setAuthFor(c.url, c.token) }
                }
        }
        persistTokens()
        proxyOk.firstOrNull()?.let { first ->
            proxyPinUrl = first.url
            // 导入条目可能没带令牌：不要用它清掉同 URL 已有的令牌
            proxyPinToken = first.token.ifBlank { proxyPinTokenFor(first.url) }
            persistAiConfig()
            persistAiTokens()
            proxyApplied = 1
        }
        val autoWithToken = auto.count { it.token.isNotEmpty() }
        val autoNames = auto.joinToString("、") { com.autojs6.studio.bridge.McpConfigParser.label(it) }
        val proxyNames = proxies.joinToString("、") { com.autojs6.studio.bridge.McpConfigParser.label(it) }
        appendDevice(
            "sys",
            "从$source 导入 AutoJs6 ${auto.size} 台（$autoWithToken 台带令牌）：${autoNames.ifEmpty { "-" }}" +
                (if (proxies.isNotEmpty()) "；ProxyPin ${proxyApplied}/$proxies:${proxyNames}" else "")
        )
        if (autoWithToken > 0 && !rememberToken) {
            appendDevice("info", "令牌目前只在内存里，重启后需要重新导入；要保留请勾「记住令牌」")
        }
        val total = auto.size + proxyApplied
        toast(
            "已导入 $total 台" +
                (if (auto.isNotEmpty()) "，当前 AutoJs6：${com.autojs6.studio.bridge.McpConfigParser.label(auto.first())}" else "") +
                (if (proxies.size > 1) "；ProxyPin 检测到 ${proxies.size} 台，已使用第一台" else "")
        )
        return total
    }

    /** ProxyPin 特征判断：名字含 proxypin，或端口 9127/9000（区别于 AutoJs6 的 9637）。 */
    internal fun StudioState.isProxyPinEntry(c: com.autojs6.studio.bridge.McpServerConfig): Boolean {
        if (c.name.contains("proxypin", ignoreCase = true)) return true
        val port = Regex("""(?:https?://[^/:]+):(\d{2,5})""").find(c.url)?.groupValues?.get(1)
        return port == "9127" || port == "9000"
    }

    fun StudioState.importMcpFromClipboard() {
        val text = platform.readClipboard()
        if (text.isNullOrBlank()) { toast("剪贴板是空的：先在 AutoJs6 插件页复制配置"); return }
        importMcpConfig(text, "剪贴板")
    }

    fun StudioState.importMcpFromFile() {
        scope.launch {
            val picked = platform.openTextFile(listOf("json", "txt")) ?: return@launch
            importMcpConfig(picked.second, "文件「${picked.first}」")
        }
    }

    fun StudioState.importMcpFromText() {
        if (importMcpConfig(mcpImportText, "粘贴内容") > 0) mcpImportText = ""
    }

    // ---- ProxyPin MCP config import -------------------------------------------------------
    /** AI 面板「粘贴 ProxyPin 配置」框里的文本。 */

    /**
     * 从 [text] 里挑出一台 ProxyPin MCP（多台时优先名字或 URL 含 proxypin 的），
     * 校验通过后写进 [proxyPinUrl] / [proxyPinToken]，并按 URL 记录令牌。
     * 返回 1 表示已应用，0 表示没找到或被拒。
     */
    fun StudioState.importProxyPinConfig(text: String, source: String): Int {
        val picked = com.autojs6.studio.bridge.ProxyPinImport.pick(text)
        if (picked == null) {
            toast("$source 里没有找到 ProxyPin MCP 地址（支持 mcpServers JSON、URL、IP）")
            return 0
        }
        // 导入条目没带令牌时，沿用同一 URL 已保存的令牌，而不是把已有令牌清掉。
        val effectiveToken = picked.token.ifBlank { proxyPinTokenFor(picked.url) }
        // 写状态之前先过地址 + 令牌两道门槛。坏令牌（如含 CR/LF）在 configure 之前就被拒，
        // 绝不会先写进上面的输入框再失败。
        com.autojs6.studio.bridge.ProxyPinImport.checkBeforeWrite(picked.url, effectiveToken)
            ?.let { toast(it); return 0 }
        try {
            proxyPin.configure(picked.url, effectiveToken, allowLocal = true)
        } catch (e: BridgeException) {
            toast("ProxyPin 配置失败：${e.message}")
            return 0
        }
        // configure 成功后才写状态，界面上与桥接里是同一份干净配置，并持久化到本机私有存储。
        proxyPinUrl = picked.url
        proxyPinToken = effectiveToken
        if (effectiveToken.isNotEmpty()) {
            runCatching {
                bridge.setAuthFor(picked.url, effectiveToken)
                persistTokens()
            }
        }
        persistAiConfig()
        persistAiTokens()
        // 多台时提示挑了哪台；只有一台就不用说。
        val foundCount = com.autojs6.studio.bridge.McpConfigParser
            .parseWithDefaultPort(text, com.autojs6.studio.bridge.ProxyPinImport.DEFAULT_PORT)
            .size
        val multiPrefix = if (foundCount > 1) {
            val label = picked.name.ifBlank {
                picked.url.removePrefix("http://").removePrefix("https://").removeSuffix("/mcp")
            }
            "检测到 $foundCount 个，已使用 $label · "
        } else ""
        if (effectiveToken.isEmpty()) {
            toast("${multiPrefix}已应用 ProxyPin 地址（未带令牌）：${redactUrlForLog(picked.url)}")
        } else {
            val suffix = if (rememberToken) "已保存在本机" else "仅内存持有"
            toast("${multiPrefix}已应用 ProxyPin 地址与令牌（$suffix）")
        }
        return 1
    }

    fun StudioState.importProxyPinFromClipboard() {
        val text = platform.readClipboard()
        if (text.isNullOrBlank()) { toast("剪贴板是空的：先复制 ProxyPin 的 MCP 配置"); return }
        importProxyPinConfig(text, "剪贴板")
    }

    fun StudioState.importProxyPinFromFile() {
        scope.launch {
            val picked = platform.openTextFile(listOf("json", "txt")) ?: return@launch
            importProxyPinConfig(picked.second, "文件「${picked.first}」")
        }
    }

    fun StudioState.importProxyPinFromText() {
        if (importProxyPinConfig(proxyPinImportText, "粘贴内容") > 0) proxyPinImportText = ""
    }

    /** Copies the saved devices back out as an mcpServers JSON (tokens included only if known). */
    fun StudioState.exportMcpConfig() {
        val servers = buildJsonObject {
            repo.current.bridge.devices.forEach { d ->
                put(d.name.ifBlank { d.url }, buildJsonObject {
                    put("url", d.url)
                    bridge.authMap()[normUrl(d.url)]?.let { auth -> put("headers", buildJsonObject { put("Authorization", auth) }) }
                })
            }
        }
        platform.copyToClipboard(buildJsonObject { put("mcpServers", servers) }.toString())
        toast("已复制 ${repo.current.bridge.devices.size} 台设备的 MCP 配置（含令牌，注意别发给别人）")
    }

    /** 复制 ProxyPin 已保存设备的 mcpServers 配置；令牌按 URL 从统一令牌表取，非当前设备也能导出。 */
    fun StudioState.exportProxyPinConfig() {
        val devices = repo.current.bridge.proxyPinDevices
        val authByUrl = devices.associate { d ->
            val raw = if (d.url == proxyPinUrl && proxyPinToken.isNotBlank()) {
                proxyPinToken
            } else {
                proxyPinTokenFor(d.url)
            }
            d.url to raw.removePrefix("Bearer ").trim()
        }
        val servers = buildJsonObject {
            devices.forEach { d ->
                put(d.name.ifBlank { d.url }, buildJsonObject {
                    put("url", d.url)
                    val auth = authByUrl[d.url].orEmpty()
                    if (auth.isNotBlank()) {
                        put("headers", buildJsonObject { put("Authorization", "Bearer $auth") })
                    }
                })
            }
        }
        platform.copyToClipboard(buildJsonObject { put("mcpServers", servers) }.toString())
        val withToken = authByUrl.values.count { it.isNotBlank() }
        toast("已复制 ${devices.size} 台 ProxyPin 设备的配置（$withToken 台含令牌，注意别发给别人）")
    }
