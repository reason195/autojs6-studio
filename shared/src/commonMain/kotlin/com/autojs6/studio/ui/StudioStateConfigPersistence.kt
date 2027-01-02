package com.autojs6.studio.ui

import com.autojs6.studio.ai.LlmConfig
import com.autojs6.studio.ai.LlmProviderId
import com.autojs6.studio.bridge.BridgeException
import com.autojs6.studio.bridge.McpClient
import com.autojs6.studio.runtime.appendCapped
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

    // ---- 工作台增强：选 App 启动 / AI 深链 / OCR / layouts ----

    /** 从已安装应用里挑一个启动；只要已有步骤就先确认（重复选同一个 App 也会清空步骤）。 */
    /**
     * Device failures need different actions: a pairing prompt is waiting on the phone, a timeout
     * means the MCP server is starved, a network error means the address/port is wrong.
     */
    fun StudioState.describeBridgeFailure(e: Throwable): String {
        val code = (e as? BridgeException)?.code
        val msg = e.message ?: e.toString()
        // 「允许局域网连接」「手机与电脑同一 Wi-Fi」只对跨设备连接成立；Studio 装在同一台手机上
        // （回环地址）或走 USB 通道时，这两条提示会把排查带偏，所以按实际情况换说法。
        val viaUsb = usbTunnelUrl.isNotBlank() && normUrl(bridgeUrl) == normUrl(usbTunnelUrl)
        val crossDevice = urlAuthority(bridgeUrl).substringBefore(':') !in setOf("127.0.0.1", "localhost", "[::1]")
        val lanStep = if (crossDevice) "；Studio 不在这台手机上时，还要打开它的「设置 → 允许局域网连接」" else ""
        val hint = when {
            viaUsb && code in setOf("TIMEOUT", "NETWORK", "EMPTY_BODY", "EMPTY_RESPONSE") ->
                "USB 通道已经接通，但手机上的 AutoJs6 MCP Server 没有应答：请在手机 AutoJs6 → 插件 → MCP Server 打开开关，再点「连接设备」。"
            code == "PAIRING_REQUIRED" -> "现在去手机上点「允许」完成配对，然后重新点「连接并读取设备」。"
            code == "TIMEOUT" -> "手机端口在听但不应答：先确认 AutoJs6「插件 → MCP Server」开关已打开$lanStep。若都正常，多半是录制脚本或无障碍查询占住了 AutoJs6 主线程。在手机上停止脚本、重启 MCP Server 后重连。"
            code == "NETWORK" -> "连不上地址：确认两端在同一网络（同一 Wi-Fi，桌面端也可以改用「通过 USB 连接」）、IP 未变、MCP Server 在前台且已加入后台白名单。"
            code == "RATE_LIMITED" -> "截屏限流：等一会儿再试。"
            code == "INVALID_ARGUMENTS" -> "参数被设备拒绝：见下面的原始信息（如 files_read 的 encoding 只接受 utf-8 / base64，注意是 utf-8 不是 utf8）。"
            code == "BAD_ENDPOINT" -> "地址不是 MCP 端点：检查是否少了 /mcp，或桥接未启动。"
            code == "HOST_ERROR" -> "AutoJs6 工作目录不存在：在手机内部存储根目录新建「脚本」文件夹。"
            code == "UNAUTHORIZED" -> "令牌不对。手机 → AutoJs6 → 插件 → MCP Server → 设置，复制当前令牌填进来（重新配对后令牌会变）。"
            code == "EMPTY_BODY" || code == "EMPTY_RESPONSE" -> "手机没返回内容：确认 MCP 插件已启用（开关是打开的）$lanStep，然后重新点连接。"
            else -> null
        }
        return if (hint != null) "连接失败：$msg\n→ $hint" else "连接失败：$msg"
    }

    internal fun StudioState.appendDevice(level: String, msg: String) {
        deviceLog = deviceLog.appendCapped(level, msg)
    }

    fun StudioState.updateBridgeUrl(url: String) {
        if (!guardRunTargetChange(url, "修改设备地址")) return
        val prevAuthority = urlAuthority(bridgeUrl)
        val nextAuthority = urlAuthority(url)
        val prevToken = bridgeToken
        bridgeUrl = url
        repo.updateBridgeUrl(url)
        bridge.setUrl(url)
        val savedForNew = bridge.authMap()[normUrl(url)]?.removePrefix("Bearer ").orEmpty()
        when {
            savedForNew.isNotEmpty() -> bridgeToken = savedForNew
            prevToken.isBlank() -> bridgeToken = ""
            prevAuthority.isNotEmpty() && prevAuthority == nextAuthority -> {
                // 只改路径/查询参数：同一主机内保留令牌，避免每改一个字符就清空
                bridgeToken = prevToken
                runCatching {
                    bridge.setAuthFor(url, prevToken)
                    tokensPersist.schedule()
                }
            }
            else -> {
                // 主机/端口变了：绝不把旧令牌带到新地址；切回原地址时仍可从 authMap 取回
                bridgeToken = ""
                runCatching { bridge.setAuthFor(url, "") }
                toast("地址已变更，已清除旧主机令牌；请确认新地址后重新填写")
            }
        }
        // 每敲一个字都会走到这里：落盘改成防抖，连接 / 退出前再 flush。
        bridgeConfigPersist.schedule()
    }

    fun StudioState.updateBridgeToken(token: String) {
        if (token != bridgeToken && schedule != null) cancelSchedule("设备凭据已变更，计划已取消")
        bridgeToken = token
        try {
            bridge.setAuthFor(bridgeUrl, token)
            tokensPersist.schedule()
        } catch (e: BridgeException) {
            toast(e.message ?: "MCP 令牌无效")
        }
    }

    fun StudioState.changeRememberToken(v: Boolean) {
        rememberToken = v
        platform.writeTextFile(rememberMarkerPath(), if (v) "1" else "0")
        if (v) {
            // 合并磁盘已有令牌与当前内存令牌（当前内存优先），绝不清空用户刚输入的令牌
            val merged = readRememberedTokensMap().toMutableMap()
            merged.putAll(bridge.authMap())
            if (bridgeToken.isNotBlank() && bridgeUrl.isNotBlank()) {
                runCatching { McpClient.buildAuthorizationHeader(bridgeToken) }.getOrNull()?.let { hdr ->
                    merged[normUrl(bridgeUrl)] = hdr
                }
            }
            bridge.setAuthMap(merged)
            persistTokens()
            persistAiTokens()
        } else {
            // 关闭记住开关只清空磁盘凭据文件，保留当前会话内存中的输入
            secrets.clear(tokenPath())
            secrets.clear(StudioState.AI_TOKENS_PATH)
        }
    }

    internal fun StudioState.rememberMarkerPath() = "a6studio.remember.v1"
    internal fun StudioState.tokenPath() = "a6studio.tokens.v1"

    internal fun StudioState.readRememberedTokensMap(): Map<String, String> {
        val raw = secrets.read(tokenPath()) ?: return emptyMap()
        return runCatching {
            Json.parseToJsonElement(raw).let { el ->
                (el as? JsonObject)
                    ?.entries
                    ?.mapNotNull { (k, v) -> (v as? JsonPrimitive)?.contentOrNull?.let { normUrl(k) to it } }
                    ?.toMap()
                    .orEmpty()
            }
        }.getOrDefault(emptyMap())
    }

    internal fun StudioState.loadRememberedTokens() {
        bridge.setAuthMap(readRememberedTokensMap())
    }

    internal fun StudioState.persistTokens() {
        if (!rememberToken) {
            secrets.clear(tokenPath())
            return
        }
        // 之前没读出来、现在读得出来了：把磁盘上的令牌补回内存再写，当前会话里新填的优先。
        if (secrets.isLocked(tokenPath())) {
            val saved = readRememberedTokensMap()
            if (secrets.isLocked(tokenPath())) return
            bridge.setAuthMap(saved + bridge.authMap())
        }
        val obj = buildJsonObject { bridge.authMap().forEach { (k, v) -> put(k, v) } }
        secrets.write(tokenPath(), obj.toString())
    }

    internal fun StudioState.readSavedBridgeConfig(): Pair<String, List<Pair<String, String>>>? {
        val raw = platform.readTextFile(StudioState.BRIDGE_CONFIG_PATH) ?: return null
        return runCatching {
            val obj = Json.parseToJsonElement(raw) as? JsonObject ?: return null
            val url = (obj["url"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
            val devices = (obj["devices"] as? JsonArray)?.mapNotNull { el ->
                val d = el as? JsonObject ?: return@mapNotNull null
                val u = (d["url"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
                val n = (d["name"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
                if (u.isEmpty()) null else u to n
            }.orEmpty()
            url to devices
        }.getOrNull()
    }

    internal fun StudioState.persistBridgeConfig() {
        val obj = buildJsonObject {
            put("version", 1)
            put("url", bridgeUrl)
            put("devices", buildJsonArray {
                repo.current.bridge.devices.forEach { d ->
                    add(buildJsonObject {
                        put("url", d.url)
                        put("name", d.name)
                    })
                }
            })
        }
        platform.writeTextFile(StudioState.BRIDGE_CONFIG_PATH, obj.toString())
    }

    internal fun StudioState.loadAiConfig() {
        var legacyProxyToken = ""
        var legacyGeminiKey = ""
        var legacyOpenAiKey = ""
        var migratedLegacySecrets = false

        platform.readTextFile(StudioState.AI_CONFIG_PATH)?.let { raw ->
            runCatching {
                val obj = Json.parseToJsonElement(raw) as? JsonObject ?: return@runCatching
                (obj["proxyPinUrl"] as? JsonPrimitive)?.contentOrNull?.let { if (it.isNotBlank()) proxyPinState.url = it }
                (obj["proxyPinDomainFilter"] as? JsonPrimitive)?.contentOrNull?.let { proxyPinState.domainFilter = it }
                (obj["llmProvider"] as? JsonPrimitive)?.contentOrNull?.let { pid ->
                    LlmProviderId.entries.firstOrNull { it.id == pid || it.name == pid }?.let { llmProvider = it }
                }
                (obj["sessionLogEnabled"] as? JsonPrimitive)?.booleanOrNull?.let { aiSessionLogEnabled = it }
                (obj["proxyPinToken"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotEmpty() }?.let {
                    legacyProxyToken = it
                    migratedLegacySecrets = true
                }
                val lc = obj["llmConfig"] as? JsonObject
                if (lc != null) {
                    fun s(k: String, fallback: String): String =
                        (lc[k] as? JsonPrimitive)?.contentOrNull ?: fallback
                    (lc["geminiApiKey"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotEmpty() }?.let {
                        legacyGeminiKey = it
                        migratedLegacySecrets = true
                    }
                    (lc["openAiApiKey"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotEmpty() }?.let {
                        legacyOpenAiKey = it
                        migratedLegacySecrets = true
                    }
                    llmConfig = llmConfig.copy(
                        geminiModel = s("geminiModel", llmConfig.geminiModel),
                        openAiBaseUrl = s("openAiBaseUrl", llmConfig.openAiBaseUrl),
                        openAiModel = s("openAiModel", llmConfig.openAiModel),
                        ollamaBaseUrl = s("ollamaBaseUrl", llmConfig.ollamaBaseUrl),
                        ollamaModel = s("ollamaModel", llmConfig.ollamaModel),
                        lmStudioBaseUrl = s("lmStudioBaseUrl", llmConfig.lmStudioBaseUrl),
                        lmStudioModel = s("lmStudioModel", llmConfig.lmStudioModel),
                        allowLocalInference = (lc["allowLocalInference"] as? JsonPrimitive)?.booleanOrNull
                            ?: llmConfig.allowLocalInference
                    )
                }
            }
        }

        if (rememberToken) {
            val saved = readSavedAiTokens()
            proxyPinState.token = saved.proxyPinToken.ifEmpty { legacyProxyToken }
            llmConfig = llmConfig.copy(
                geminiApiKey = saved.geminiApiKey.ifEmpty { legacyGeminiKey },
                openAiApiKey = saved.openAiApiKey.ifEmpty { legacyOpenAiKey }
            )
            // 凭据文件读不出来时先别动旧配置：persistAiConfig 会抹掉里面的明文凭据，而新文件此刻写不进去。
            if (migratedLegacySecrets && !secrets.isLocked(StudioState.AI_TOKENS_PATH)) {
                persistAiTokens()
                persistAiConfig()
            }
        } else if (migratedLegacySecrets) {
            // 关闭记住令牌时，也顺手清理旧版配置文件中的明文凭据
            persistAiConfig()
        }

        // 预置设备/导入配置的令牌按 URL 存在 authMap；AI 令牌文件为空时用同一 URL 的令牌兜底，
        // 避免第二次启动只剩地址、没有 Bearer 而 401。
        if (proxyPinToken.isBlank()) proxyPinState.token = proxyPinTokenFor(proxyPinUrl)

        if (proxyPinUrl.isNotBlank()) {
            runCatching { proxyPin.configure(proxyPinUrl, proxyPinToken, allowLocal = true) }
        }
    }

    internal fun StudioState.persistAiConfig() {
        val obj = buildJsonObject {
            put("version", 1)
            put("proxyPinUrl", proxyPinUrl)
            put("proxyPinDomainFilter", proxyPinDomainFilter)
            put("llmProvider", llmProvider.id)
            put("sessionLogEnabled", aiSessionLogEnabled)
            put("llmConfig", buildJsonObject {
                put("geminiModel", llmConfig.geminiModel)
                put("openAiBaseUrl", llmConfig.openAiBaseUrl)
                put("openAiModel", llmConfig.openAiModel)
                put("ollamaBaseUrl", llmConfig.ollamaBaseUrl)
                put("ollamaModel", llmConfig.ollamaModel)
                put("lmStudioBaseUrl", llmConfig.lmStudioBaseUrl)
                put("lmStudioModel", llmConfig.lmStudioModel)
                put("allowLocalInference", llmConfig.allowLocalInference)
            })
        }
        platform.writeTextFile(StudioState.AI_CONFIG_PATH, obj.toString())
    }

    internal fun StudioState.persistAiTokens() {
        if (!rememberToken) {
            secrets.clear(StudioState.AI_TOKENS_PATH)
            return
        }
        if (secrets.isLocked(StudioState.AI_TOKENS_PATH)) {
            val saved = readSavedAiTokens()
            if (secrets.isLocked(StudioState.AI_TOKENS_PATH)) return
            proxyPinState.token = proxyPinToken.ifEmpty { saved.proxyPinToken }
            llmConfig = llmConfig.copy(
                geminiApiKey = llmConfig.geminiApiKey.ifEmpty { saved.geminiApiKey },
                openAiApiKey = llmConfig.openAiApiKey.ifEmpty { saved.openAiApiKey }
            )
        }
        val obj = buildJsonObject {
            if (proxyPinToken.isNotEmpty()) put("proxyPinToken", proxyPinToken)
            if (llmConfig.geminiApiKey.isNotEmpty()) put("geminiApiKey", llmConfig.geminiApiKey)
            if (llmConfig.openAiApiKey.isNotEmpty()) put("openAiApiKey", llmConfig.openAiApiKey)
        }
        secrets.write(StudioState.AI_TOKENS_PATH, obj.toString())
    }

    private class SavedAiTokens(val proxyPinToken: String, val geminiApiKey: String, val openAiApiKey: String)

    private fun StudioState.readSavedAiTokens(): SavedAiTokens {
        val obj = secrets.read(StudioState.AI_TOKENS_PATH)
            ?.let { raw -> runCatching { Json.parseToJsonElement(raw) as? JsonObject }.getOrNull() }
        fun field(name: String) = (obj?.get(name) as? JsonPrimitive)?.contentOrNull.orEmpty()
        return SavedAiTokens(field("proxyPinToken"), field("geminiApiKey"), field("openAiApiKey"))
    }

    fun StudioState.updateProxyPinUrl(url: String) {
        val prevAuthority = urlAuthority(proxyPinUrl)
        val nextAuthority = urlAuthority(url)
        val hadToken = proxyPinToken.isNotBlank()
        proxyPinState.url = url
        val saved = proxyPinTokenFor(url)
        when {
            saved.isNotEmpty() -> proxyPinState.token = saved
            prevAuthority.isEmpty() || prevAuthority != nextAuthority -> {
                // 换主机/端口时不能把上一台设备的 Bearer 带过去
                proxyPinState.token = ""
                if (hadToken) toast("ProxyPin 地址已变更，已清除旧设备令牌")
            }
            // 同一主机只改路径：保留当前令牌
        }
        persistAiConfig()
        persistAiTokens()
    }

    fun StudioState.updateProxyPinToken(token: String) {
        proxyPinState.token = token
        if (proxyPinUrl.isNotBlank()) {
            runCatching {
                bridge.setAuthFor(proxyPinUrl, token)
                persistTokens()
            }
        }
        persistAiTokens()
    }

    fun StudioState.updateProxyPinDomainFilter(filter: String) {
        proxyPinState.domainFilter = filter
        persistAiConfig()
    }

    fun StudioState.updateLlmProvider(pid: LlmProviderId) {
        llmProvider = pid
        persistAiConfig()
    }

    fun StudioState.updateLlmConfig(cfg: LlmConfig) {
        val secretChanged = cfg.geminiApiKey != llmConfig.geminiApiKey || cfg.openAiApiKey != llmConfig.openAiApiKey
        llmConfig = cfg
        persistAiConfig()
        if (secretChanged) persistAiTokens()
    }

    fun StudioState.saveCurrentDevice() {
        repo.saveDevice(bridgeUrl, "")
        persistBridgeConfig()
        toast("已保存设备")
    }

    /** 删除一条已保存的设备；若删的是当前地址，切回第一台/默认地址。 */
    fun StudioState.deleteSavedDevice(url: String) {
        if (url.isBlank()) return
        if (running && runSession.runTargetUrl.isNotBlank() && normUrl(url) == normUrl(runSession.runTargetUrl)) {
            toast("该设备正在运行真机脚本，请先停止或等待完成后再删除")
            return
        }
        repo.removeDevice(url)
        // 被删设备的令牌也要一并抹掉；若 ProxyPin 仍引用同一 URL，则保留共用认证表中的令牌。
        val sharedWithProxyPin = repo.current.bridge.proxyPinDevices.any { normUrl(it.url) == normUrl(url) }
        if (!sharedWithProxyPin) {
            bridge.setAuthFor(url, "")
        }
        if (normUrl(url) == normUrl(bridgeUrl)) {
            val next = repo.current.bridge.devices.firstOrNull()?.url
            bridgeUrl = next?.takeIf { it.isNotBlank() } ?: com.autojs6.studio.config.AppConfig.defaultUrl
            bridge.setUrl(bridgeUrl)
            repo.updateBridgeUrl(bridgeUrl)
            bridgeToken = bridge.authMap()[normUrl(bridgeUrl)]?.removePrefix("Bearer ").orEmpty()
        }
        // 切换完地址后再持久化：先存会把已被删除的地址写回配置文件，重启后又“复活”。
        persistBridgeConfig()
        persistTokens()
        toast("已删除设备（不可撤销，可从 AutoJs6 插件页重新复制配置）")
    }

// ─────────────────────────────────────────────────────────────────
// 抓包 URL 判型常量（见 StudioState.isPageLikeUrl / isCustomDeepLinkScheme）。
// 放在文件顶层：这些函数每条抓包记录都会调用一次，正则必须在类初始化时编译一次就够。
// ─────────────────────────────────────────────────────────────────
