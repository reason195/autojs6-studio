package com.autojs6.studio.bridge

import com.autojs6.studio.platform.nowMillis
import kotlin.concurrent.Volatile
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.timeout
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.preparePost
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import kotlinx.coroutines.withTimeout
import io.ktor.utils.io.readAvailable
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.ContentType
import io.ktor.http.contentType
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/**
 * MCP-over-HTTP client for the AutoJs6 MCP Server plugin.
 *
 * Protocol: `initialize` → `notifications/initialized` → `tools/call`, over either plain JSON
 * or `text/event-stream` responses. Tokens are held in memory per address only — never written
 * to the project file.
 */
class McpClient(
    private val http: HttpClient,
    /** 在超时/连接失败的错误消息里区分不同的 MCP 服务端（如「ProxyPin」vs「手机 AutoJs6」）。 */
    val label: String = "手机 AutoJs6"
) {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val mutex = Mutex()
    private val seqMutex = Mutex()

    @Volatile private var url: String = ""
    @Volatile private var sessionId: String = ""
    @Volatile private var ready: Boolean = false
    /** Incremented on every successful initialize / reset; used to detect a concurrent re-handshake. */
    @Volatile private var epoch: Long = 0
    private var seq = 0
    @Volatile private var authHeader: String? = null

    private suspend fun nextSeq(): Int = seqMutex.withLock { ++seq }

    private val authByUrl = mutableMapOf<String, String>()

    @Volatile var protocolVersion: String = DEFAULT_PROTOCOL_VERSION

    val currentUrl: String get() = url
    val isReady: Boolean get() = ready

    /**
     * Canonical address form used as the auth-map key. `setUrl` and `setAuthFor` must agree on
     * this: normalising in one place only meant "http://ip:9637/mcp/" stored a token the request
     * never picked up — the device answered 401 and the UI wrongly blamed the token.
     */
    private fun normalizeUrl(addr: String): String = addr.trim().trimEnd('/')

    /** Effective Authorization header for the current address (null when none). */
    fun currentAuthHeader(): String? = authHeader

    /** Same header as a map, for tests and diagnostics. */
    fun headersSnapshot(): Map<String, String> = authHeader?.let { mapOf("Authorization" to it) } ?: emptyMap()

    fun setUrl(newUrl: String) {
        val u = normalizeUrl(newUrl)
        // M10: applyBridgeConfig() calls this before every device action. Resetting an
        // unchanged address dropped the live session mid-run (a 70s device run + opening the
        // picker = a second handshake that invalidated the first).
        if (u == url && ready) return
        url = u
        ready = false
        sessionId = ""
        // M-RACE: 旧地址的在途响应不得把 session 写回新地址。epoch 必须在这里前移，
        // 否则 readResponse 里 `epochAtSend == epoch` 仍成立，保护形同虚设。
        epoch++
        // 换服务端要重新协商：上一台协商出的版本不能直接当成这一台的能力
        protocolVersion = DEFAULT_PROTOCOL_VERSION
        authHeader = authByUrl[url]
    }

    companion object {
        const val DEFAULT_PROTOCOL_VERSION = "2024-11-05"
        /** OPLUS/ColorOS 启动器最近任务卡片标题的 resource id。 */
        const val RECENT_TASK_TITLE_VIEW_ID = "com.android.launcher:id/oplus_task_header_title_view"
        private val PROTOCOL_VERSION_RE = Regex("""^\d{4}-\d{2}-\d{2}$""")
        private val CONTROL_CHAR_RE = Regex("[\\u0000-\\u001f\\u007f]")

        /**
         * 将 MCP 鉴权令牌规范化为 `Bearer <token>`，并拦截 CR/LF 等控制字符防止 HTTP 头注入。
         */
        fun buildAuthorizationHeader(rawToken: String): String? {
            val trimmed = rawToken.trim()
            if (trimmed.isEmpty()) return null
            if (CONTROL_CHAR_RE.containsMatchIn(trimmed)) {
                throw BridgeException("MCP 鉴权令牌包含非法控制字符", "INVALID_TOKEN")
            }
            val token = if (trimmed.startsWith("Bearer ", ignoreCase = true)) {
                trimmed.substring(7).trim()
            } else {
                trimmed
            }
            return if (token.isEmpty()) null else "Bearer $token"
        }
    }

    fun setAuth(token: String) {
        val newHeader = buildAuthorizationHeader(token)
        if (newHeader == authHeader && ready) return
        authHeader = newHeader
        ready = false
        sessionId = ""
        epoch++
    }

    fun setAuthFor(addr: String, token: String) {
        val key = normalizeUrl(addr)
        if (key.isEmpty()) return
        val headerVal = buildAuthorizationHeader(token)
        if (headerVal == null) authByUrl.remove(key) else authByUrl[key] = headerVal
        if (url == key) {
            // 令牌换了，旧会话可能绑定旧令牌：必须重新 initialize，不能继续用旧 mcp-session-id
            val changed = authHeader != headerVal
            authHeader = headerVal
            if (changed) {
                ready = false
                sessionId = ""
                epoch++
            }
        }
    }

    fun authMap(): Map<String, String> = authByUrl.toMap()

    fun setAuthMap(map: Map<String, String>) {
        authByUrl.clear()
        // Keys may come from storage written by an older build (with a trailing slash); fold
        // them onto the canonical form so lookups keep working.
        // 与 setAuth 一样走 buildAuthorizationHeader：磁盘/备份恢复的令牌若含 CR/LF，
        // 直接放进 header 会造成头注入；校验失败的条目丢弃，不再写入 authByUrl。
        map.forEach { (k, v) ->
            val key = normalizeUrl(k)
            if (key.isEmpty()) return@forEach
            val normalized = runCatching { buildAuthorizationHeader(v) }.getOrNull()
            if (normalized != null) authByUrl[key] = normalized
        }
        val next = authByUrl[url]
        if (next != authHeader) {
            ready = false
            sessionId = ""
            epoch++
        }
        authHeader = next
    }

    fun resetPendingState() {
        ready = false
        sessionId = ""
        epoch++
        protocolVersion = DEFAULT_PROTOCOL_VERSION
    }

    private suspend fun post(
        payload: JsonObject,
        extraHeaders: Map<String, String> = emptyMap(),
        timeoutMs: Long = 15_000,
        includeProtocolHeader: Boolean = true
    ): JsonElement? {
        val target = url.ifBlank { throw BridgeException("未填写桥接地址", "NO_URL") }
        // Devices live on the LAN, so local addresses stay allowed; cloud metadata endpoints and
        // hostnames that resolve to them do not. IP literals skip DNS, so this is cheap per call.
        val check = com.autojs6.studio.security.UrlSecurity.validateEndpointUrlResolved(target, allowLocal = true)
        if (!check.valid) throw BridgeException(check.reason ?: "桥接地址无效", "INVALID_URL")
        val headers = buildMap {
            put("Accept", "application/json, text/event-stream")
            put("Content-Type", "application/json")
            if (includeProtocolHeader) put("MCP-Protocol-Version", protocolVersion)
            authHeader?.let { put("Authorization", it) }
            if (sessionId.isNotEmpty()) put("mcp-session-id", sessionId)
            // x-a6-* keys are local hints for this method, not headers for the device.
            putAll(extraHeaders.filterKeys { !it.startsWith("x-a6-") })
        }

        // M11: `http.post {}` buffers the whole body (SaveBody) before returning, so against
        // a keep-alive SSE stream it only returned once the server closed the socket or the
        // timeout fired — readFirstSsePayload was reading an in-memory copy. preparePost +
        // execute { } hands over the live response; we read it inside the block and the
        // connection is released as soon as the block returns.
        // Per-request timeout on the *shared* client: no derived client, no leaked pool.
        // Session handling, status checks and body reading all happen inside execute { }:
        // the streamed body is only readable there.
        val raw: Pair<Int, String> = try {
            // M-RACE: snapshot the epoch *before* sending. If setUrl() fires while this request
            // is in flight, epoch increments and the response from the old address must not
            // overwrite the new device's session id.
            val epochAtSend = epoch
            http.preparePost(target) {
                contentType(ContentType.Application.Json)
                headers.forEach { (k, v) -> header(k, v) }
                setBody(payload.toString())
                timeout {
                    requestTimeoutMillis = timeoutMs
                    connectTimeoutMillis = minOf(timeoutMs, 8_000)
                    socketTimeoutMillis = timeoutMs
                }
            }.execute { response ->
                readResponse(response, target, timeoutMs, extraHeaders, epochAtSend)
            }
        } catch (e: BridgeException) {
            throw e
        } catch (e: io.ktor.client.plugins.HttpRequestTimeoutException) {
            throw BridgeException(timeoutMessage(target, timeoutMs), "TIMEOUT")
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            val detail = e.message ?: e.toString()
            if (detail.contains("CLEARTEXT", ignoreCase = true) || detail.contains("cleartext", ignoreCase = true)) {
                throw BridgeException(
                    "系统拦截了明文 HTTP 连接（$target）。这是 App 的网络安全配置问题，不是手机或网络的问题：" +
                        "请安装包含 network_security_config 的新版本。",
                    "CLEARTEXT_BLOCKED"
                )
            }
            throw BridgeException(networkMessage(target, detail), "NETWORK")
        }
        val (status, text) = raw
        if (text.isBlank()) {
            // Keep the raw SSE for diagnosis: "no response" hides whether the reply was malformed.
            val msg = if (label == "手机 AutoJs6") {
                "手机返回了空的响应体（HTTP $status）。若持续出现，请在手机上关闭再打开 MCP Server 插件。"
            } else {
                "$label 返回了空的响应体（HTTP $status）。若持续出现，请重启 $label 的 MCP Server。"
            }
            throw BridgeException(msg, "EMPTY_BODY")
        }
        return parseJsonOrThrow(text) ?: throw BridgeException(
            "无法解析 MCP 响应（原文前 160 字符：${text.take(160)}）",
            "BAD_RESPONSE"
        )
    }

    /**
     * 发送 MCP 单向通知（如 `notifications/initialized`）。
     * 服务端常返回 202/204 空响应体，因此不走 `post()` 的非空 JSON 校验，且保留 `CancellationException`。
     */
    private suspend fun postNotification(payload: JsonObject, timeoutMs: Long = 5_000) {
        val target = url.ifBlank { return }
        val check = com.autojs6.studio.security.UrlSecurity.validateEndpointUrlResolved(target, allowLocal = true)
        if (!check.valid) return
        val headers = buildMap {
            put("Accept", "application/json, text/event-stream")
            put("Content-Type", "application/json")
            put("MCP-Protocol-Version", protocolVersion)
            authHeader?.let { put("Authorization", it) }
            if (sessionId.isNotEmpty()) put("mcp-session-id", sessionId)
        }
        val epochAtSend = epoch
        try {
            http.preparePost(target) {
                contentType(ContentType.Application.Json)
                headers.forEach { (k, v) -> header(k, v) }
                setBody(payload.toString())
                timeout {
                    requestTimeoutMillis = timeoutMs
                    connectTimeoutMillis = minOf(timeoutMs, 3_000)
                    socketTimeoutMillis = timeoutMs
                }
            }.execute { response ->
                // 通知失败（如 401）不能覆盖当前会话；只有成功响应才采纳新的 session。
                // 同时校验 epoch：切换设备后旧通知的响应不能覆盖新设备的 session id。
                if (response.status.value in 200..299 && epochAtSend == epoch) {
                    response.headers["mcp-session-id"]?.let { sessionId = it }
                }
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
            // 部分服务端不响应或主动关闭 initialized 通知连接，容错忽略
        }
    }

    /** Runs inside execute { }: checks the status, records the session and reads the body. */
    private suspend fun readResponse(
        response: HttpResponse, target: String, timeoutMs: Long, extraHeaders: Map<String, String>,
        epochAtSend: Long = -1L
    ): Pair<Int, String> {
        if (response.status.value == 404 && extraHeaders["x-a6-had-session"] == "1") {
            // M10: per the MCP spec an expired session answers 404. That is not a wrong
            // address; rpc() re-initialises and retries once.
            throw BridgeException("MCP 会话已过期", "SESSION_EXPIRED")
        }
        if (response.status.value == 404 || response.status.value == 405) {
            throw BridgeException("HTTP ${response.status.value}：地址不是 MCP 端点，或桥接未启动", "BAD_ENDPOINT")
        }

        // 401 is a token problem, not a network one: say so instead of "no response".
        if (response.status.value == 401) {
            // 仅当 epoch 匹配时才清理会话，避免切设备后的在途 401 误清新设备会话
            if (epochAtSend < 0L || epochAtSend == epoch) {
                ready = false
                sessionId = ""
            }
            val msg = if (label == "手机 AutoJs6") {
                "手机拒绝了令牌（401）。请在手机的 AutoJs6 → 插件 → MCP Server → 设置里复制当前的" +
                    "「令牌 / Token」，粘贴到这里的令牌框；令牌在重新配对后会变，旧的一定会被拒。"
            } else {
                "$label 拒绝了令牌（401）。请在 $label 的 MCP Server 设置中确认并重新复制当前的「令牌 / Token」。"
            }
            throw BridgeException(msg, "UNAUTHORIZED")
        }

        // L4: any other non-2xx is an HTTP error. Parsing its body as JSON used to produce a
        // misleading "返回内容不是 JSON" instead of the real status code.
        val code = response.status.value
        if (code !in 200..299) {
            throw BridgeException("$label 返回 HTTP $code（${redactUrl(target)}）。若持续出现，请重启 $label 的 MCP Server。", "HTTP_ERROR")
        }

        // 只有成功响应才允许建立/替换会话，避免失败响应把有效 session 覆盖成脏值。
        // 同时校验 epoch：若请求在途期间 setUrl() 已经切换到新设备（epoch 递增），
        // 旧设备的响应头里的 session id 绝不能覆盖新设备的会话。
        response.headers["mcp-session-id"]?.let { newSessionId ->
            if (epochAtSend < 0L || epochAtSend == epoch) {
                sessionId = newSessionId
            }
            // epoch 不匹配时静默丢弃：旧设备的响应已经过时，不更新也不抛错（请求本身已完成）
        }

        val contentType = response.headers["content-type"] ?: ""
        val isSse = contentType.contains("text/event-stream", ignoreCase = true)
        val body = try {
            if (isSse) {
                // MCP answers over a *keep-alive* SSE stream, so reading until EOF blocks until the
                // socket timeout (measured: raw socket got 200 in <1s while this timed out at 15s).
                // Read event-by-event and stop as soon as one carries a JSON-RPC payload.
                readFirstSsePayload(response, target, timeoutMs)
            } else {
                withTimeout(timeoutMs) { readBodyCapped(response) }
            }
        } catch (e: BridgeException) {
            throw e
        } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
            throw BridgeException(timeoutMessage(target, timeoutMs), "TIMEOUT")
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            val isTimeout = e::class.simpleName.orEmpty().contains("Timeout", ignoreCase = true) ||
                e.message.orEmpty().contains("timeout", ignoreCase = true)
            if (isTimeout) {
                throw BridgeException(timeoutMessage(target, timeoutMs), "TIMEOUT")
            }
            throw BridgeException("$label 连接中断或读取失败（${redactUrl(target)}）：${e.message ?: e::class.simpleName}", "NETWORK")
        }
        // The payload may arrive with a leading `:` comment frame; SseFrames handles framing.
        val text = if (isSse && body.isNotBlank()) {
            SseFrames.extractPayload(body) ?: body
        } else body
        return response.status.value to text
    }

    /**
     * Reads the SSE stream until one complete `data:` JSON payload has arrived, then returns it.
     *
     * Two details matter here, both measured against AutoJs6 6.8.0:
     *  - the server keeps the connection open (keep-alive SSE), so waiting for EOF blocks until the
     *    socket timeout — stop as soon as a payload is complete;
     *  - chunks arrive split mid-line (the first chunk is just `":"`), so line-oriented reads stall.
     *    Accumulating raw bytes and scanning for a balanced JSON object is robust to both.
     */
    private suspend fun readFirstSsePayload(
        response: HttpResponse,
        target: String,
        timeoutMs: Long
    ): String {
        val channel = response.bodyAsChannel()
        val acc = SseAccumulator()
        val buffer = ByteArray(4096)
        try {
            withTimeout(timeoutMs) {
                while (true) {
                    val n = channel.readAvailable(buffer, 0, buffer.size)
                    if (n <= 0) break
                    // M-FIX: 跳过服务端先于结果推送的通知帧（notifications/progress
                    // 或服务端请求）。feedAnswer 只在出现带 result/error 的帧时返回。
                    acc.feedAnswer(buffer, n)?.let { return@withTimeout it }
                }
            }
        } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
            throw BridgeException(timeoutMessage(target, timeoutMs), "TIMEOUT")
        } finally {
            runCatching { channel.cancel(null) }
        }
        return SseFrames.extractAnswer(acc.text()) ?: ""
    }

    /**
     * Plain JSON body, read with the same cap as the SSE path. `bodyAsText()` buffered whatever
     * the server sent, so a hostile or broken endpoint could stream until the app ran out of memory.
     */
    private suspend fun readBodyCapped(response: HttpResponse): String {
        val limit = SseAccumulator.MAX_BYTES
        response.headers["content-length"]?.toLongOrNull()?.let {
            if (it > limit) throw tooLarge(limit)
        }
        val channel = response.bodyAsChannel()
        var data = ByteArray(8 * 1024)
        var size = 0
        val buffer = ByteArray(4096)
        try {
            while (true) {
                val n = channel.readAvailable(buffer, 0, buffer.size)
                if (n <= 0) break
                if (size + n > limit) throw tooLarge(limit)
                if (size + n > data.size) data = data.copyOf(maxOf(data.size * 2, size + n))
                buffer.copyInto(data, size, 0, n)
                size += n
            }
        } finally {
            runCatching { channel.cancel(null) }
        }
        return data.decodeToString(0, size)
    }

    private fun tooLarge(limit: Int) =
        BridgeException("MCP 响应超过 ${limit / 1024 / 1024}MB 上限，已中止", "RESPONSE_TOO_LARGE")

    private fun parseJsonOrThrow(text: String): JsonElement? = try {
        json.parseToJsonElement(text)
    } catch (e: Exception) {
        throw BridgeException("返回内容不是 JSON：${text.take(120)}", "BAD_RESPONSE")
    }

    private fun redactUrl(raw: String): String = raw
        .replace(Regex("""://([^/@\s]+)@"""), "://***@")
        .replace(Regex("""([?&])(token|key|secret|password)=([^&\s]+)""", RegexOption.IGNORE_CASE), "$1$2=***")

    private fun timeoutMessage(target: String, ms: Long): String {
        val secs = (ms / 1000).toInt()
        val base = "$label MCP 无响应：${secs}s 内没有回包（${redactUrl(target)}）。"
        return if (label == "手机 AutoJs6") {
            base + "先确认 AutoJs6「插件 → MCP Server」开关是打开的、「设置 → 允许局域网连接」也打开（关着时端口还在听但连不上）。" +
                "若开关都正常，则多半是 $label 主线程被占满（正在跑的录制脚本、无障碍查询卡住）。" +
                "处理：在手机上按音量下键停掉录制脚本，或从 AutoJs6 停止全部脚本，再重启 MCP Server 后重连。"
        } else {
            base + "请检查 $label 是否正在运行、MCP 服务端口是否一致，或在 $label 中重启 MCP 服务后重试。"
        }
    }

    private fun networkMessage(target: String, detail: String): String =
        "连不上 ${redactUrl(target)}：$detail。检查：①$label 的 MCP Server 是否在运行（屏幕别锁、加到后台白名单）；" +
            "②IP 是否变了；③网络是否可达（同一 Wi-Fi / 桥接代理）。"

    private suspend fun rpc(method: String, params: JsonObject?, timeoutMs: Long = 15_000): JsonElement {
        // 在发送前记录会话代数：若请求拿到 404 时另一个并发请求已完成重握手，epoch 会前移，
        // 此时不要再握手一次（第二次 initialize 会使第一次的 session 失效）。
        val sentEpoch = epoch
        return try {
            rpcOnce(method, params, timeoutMs)
        } catch (e: BridgeException) {
            if (e.code != "SESSION_EXPIRED") throw e
            mutex.withLock {
                if (epoch == sentEpoch) {
                    ready = false
                    sessionId = ""
                    // 先作废旧会话代数，再重新握手；否则同一会话的其它在途响应
                    // 仍可能在 initialize 前后把过期 session 写回来。
                    epoch++
                    initializeLocked()
                }
            }
            rpcOnce(method, params, timeoutMs)
        }
    }

    private suspend fun rpcOnce(method: String, params: JsonObject?, timeoutMs: Long): JsonElement {
        val id = nextSeq()
        val payload = buildJsonObject {
            put("jsonrpc", "2.0")
            put("id", id)
            put("method", method)
            put("params", params ?: buildJsonObject { })
        }
        val marker = if (sessionId.isNotEmpty()) mapOf("x-a6-had-session" to "1") else emptyMap()
        val response = post(payload, extraHeaders = marker, timeoutMs = timeoutMs)
            ?: throw BridgeException("空响应", "EMPTY_RESPONSE")
        val obj = response as? JsonObject
            ?: throw BridgeException("MCP 响应不是 JSON 对象：${response.toString().take(120)}", "BAD_RESPONSE")
        // M10: a progress notification or a server request read off the SSE stream is not
        // our answer. Say so instead of treating a missing `result` as success.
        val respId = (obj["id"] as? JsonPrimitive)?.contentOrNullSafe()
        if (respId != null && respId != id.toString()) {
            throw BridgeException("MCP 响应 id 不匹配（期望 $id，收到 $respId）", "BAD_RESPONSE")
        }
        if (respId == null && obj["result"] == null && obj["error"] == null) {
            throw BridgeException("收到的是服务端通知而不是结果：${obj["method"] ?: obj.toString().take(80)}", "BAD_RESPONSE")
        }
        (obj["error"] as? JsonObject)?.let { err ->
            val msg = (err["message"] as? JsonPrimitive)?.contentOrNullSafe() ?: err.toString()
            throw BridgeException(msg, "RPC_ERROR")
        }
        return obj["result"] ?: JsonPrimitive("")
    }

    suspend fun initialize(): JsonElement = mutex.withLock { initializeLocked() }

    /** Body of [initialize]; the caller must hold [mutex]. */
    private suspend fun initializeLocked(): JsonElement {
        val payload = buildJsonObject {
            put("jsonrpc", "2.0")
            put("id", nextSeq())
            put("method", "initialize")
            put("params", buildJsonObject {
                put("protocolVersion", protocolVersion)
                put("capabilities", buildJsonObject { })
                put("clientInfo", buildJsonObject {
                    put("name", "AutoJs6 Studio")
                    put("version", "1.0.0")
                })
            })
        }
        // initialize 本身用 body 里的 protocolVersion 协商，不带 MCP-Protocol-Version 头
        val res = post(payload, includeProtocolHeader = false) ?: throw BridgeException(
            "initialize 无响应：$label 没有返回可解析的内容（url=${redactUrl(url)}，session=${if (sessionId.isEmpty()) "-" else "***"}）。" +
                "常见原因：MCP 服务的局域网访问未开启，或服务刚重启还没就绪。",
            "EMPTY_RESPONSE"
        )
        val obj = res.requireObject("initialize")
        (obj["error"] as? JsonObject)?.let {
            throw BridgeException((it["message"] as? JsonPrimitive)?.contentOrNullSafe() ?: "initialize 失败", "RPC_ERROR")
        }
        val result = obj["result"]
        // 服务端可能降级/升级到它支持的版本；只有形如 YYYY-MM-DD 的值才可信
        val negotiated = ((result as? JsonObject)?.get("protocolVersion") as? JsonPrimitive)?.contentOrNull
        if (!negotiated.isNullOrBlank() && PROTOCOL_VERSION_RE.matches(negotiated)) {
            protocolVersion = negotiated
        }
        postNotification(buildJsonObject {
            put("jsonrpc", "2.0")
            put("method", "notifications/initialized")
            put("params", buildJsonObject { })
        })
        ready = true
        epoch++ // 标记一次成功握手，供 404 并发重试去重
        // `post` returns the whole JSON-RPC envelope ({"id":…,"result":…}), so unwrap `result`.
        return result ?: JsonPrimitive("")
    }

    /**
     * Two coroutines starting at once (audit + picker) both saw `!ready` and each sent
     * `initialize`; the second reply overwrote `sessionId` and the first session's next request
     * was rejected by the device. Re-check inside the lock so the handshake happens once.
     */
    private suspend fun ensureReady() {
        if (ready) return
        mutex.withLock { if (!ready) initializeLocked() }
    }

    suspend fun callTool(name: String, args: JsonObject = buildJsonObject { }, timeoutMs: Long = 15_000): McpToolResult {
        ensureReady()
        val result = rpc("tools/call", buildJsonObject {
            put("name", name)
            put("arguments", args)
        }, timeoutMs).requireObject("tools/call")

        val contents = (result["content"] as? JsonArray)?.mapNotNull { el ->
            val c = el as? JsonObject ?: return@mapNotNull null
            McpContent(
                type = (c["type"] as? JsonPrimitive)?.contentOrNullSafe() ?: "",
                text = (c["text"] as? JsonPrimitive)?.contentOrNullSafe(),
                data = (c["data"] as? JsonPrimitive)?.contentOrNullSafe(),
                mimeType = (c["mimeType"] as? JsonPrimitive)?.contentOrNullSafe()
            )
        }.orEmpty()

        val structured = result["structuredContent"] as? JsonObject
        val text = contents.mapNotNull { it.text }.joinToString("\n")
        val isError = (result["isError"] as? JsonPrimitive)?.contentOrNullSafe()?.toBoolean() ?: false
        // Protocol-level failures arrive as tool errors (pairing window, rate limit,
        // bad argument). Turning them into BridgeException gives the UI an actionable code.
        if (isError) throw classifyToolError(name, text)
        return McpToolResult(text = text, content = contents, isError = false, structuredContent = structured)
    }

    suspend fun listTools(timeoutMs: Long = 15_000, cursor: String? = null): JsonElement {
        ensureReady()
        return rpc("tools/list", buildJsonObject {
            if (!cursor.isNullOrBlank()) put("cursor", cursor)
        }, timeoutMs)
    }

    // ---- convenience wrappers used by the UI --------------------------------

    suspend fun ping(): Long {
        resetPendingState()
        val t0 = nowMillis()
        initialize()
        callTool("device_ping")
        return nowMillis() - t0
    }

    /**
     * `device_info` returns a nested schema (measured on AutoJs6 6.8.0 + MCP plugin 1.3.1):
     * `build.{brand,model,sdkInt,release}`, `host.{packageName,versionName,versionCode}`,
     * `accessibility.operational`, `battery.percent`, `plugins.families[].plugins[]`.
     * Older plugin builds returned a flat map, so both shapes are accepted.
     */
    suspend fun deviceInfo(timeoutMs: Long = 15_000): DeviceInfo {
        val r = callTool("device_info", timeoutMs = timeoutMs)
        val root = runCatching { json.parseToJsonElement(r.text).jsonObject }.getOrNull()
            ?: return DeviceInfo()

        fun JsonObject.text(key: String): String =
            this[key]?.jsonPrimitive?.contentOrNullSafe().orEmpty()

        val build = root["build"] as? JsonObject
        val host = root["host"] as? JsonObject
        val acc = root["accessibility"] as? JsonObject
        val pluginsObj = root["plugins"] as? JsonObject
        val families = pluginsObj?.get("families") as? JsonArray
        val parsedPlugins = mutableListOf<DevicePluginStatus>()

        val pluginNames = families?.mapNotNull { fam ->
            val f = fam as? JsonObject ?: return@mapNotNull null
            val famId = f.text("id")
            val famName = f.text("name").ifBlank { famId }
            val famStatus = f.text("status")
            val famHint = f.text("hint")
            val list = f["plugins"] as? JsonArray
            val enabled = list?.mapNotNull { p ->
                val po = p as? JsonObject ?: return@mapNotNull null
                if ((po["enabled"] as? JsonPrimitive)?.contentOrNullSafe() == "true") {
                    val pkgTail = po.text("packageName").substringAfterLast('.')
                    val ver = po.text("versionName")
                    val entry = if (ver.isNotBlank()) "$pkgTail $ver".trim() else pkgTail
                    entry.takeIf { it.isNotBlank() }
                } else null
            }.orEmpty()
            if (famId.isNotBlank()) {
                val isAvail = famStatus == "available" ||
                    (famStatus != "incompatible" && famStatus != "error" && famStatus != "not_installed" && famStatus != "disabled" && enabled.isNotEmpty())
                parsedPlugins += DevicePluginStatus(
                    id = famId,
                    name = famName,
                    available = isAvail,
                    activePlugins = enabled,
                    hint = famHint
                )
            }
            if (enabled.isEmpty()) null else famId + "(" + enabled.size + ")"
        }.orEmpty()

        val pluginTools = (root["pluginTools"] as? JsonObject)?.get("plugins") as? JsonArray
        pluginTools?.forEach { item ->
            val po = item as? JsonObject ?: return@forEach
            val pkgName = po.text("packageName")
            val rawShort = po.text("shortName").ifBlank { pkgName.substringAfterLast('.') }
            val normalizedId = if (pkgName.contains(".yolo.", ignoreCase = true) || rawShort.contains("yolo", ignoreCase = true)) {
                "yolo"
            } else {
                rawShort
            }
            val status = po.text("status")
            if (normalizedId.isNotBlank() && parsedPlugins.none { it.id.equals(normalizedId, ignoreCase = true) }) {
                parsedPlugins += DevicePluginStatus(
                    id = normalizedId,
                    name = rawShort.ifBlank { normalizedId }.uppercase(),
                    available = status == "available",
                    activePlugins = listOfNotNull(pkgName.takeIf { it.isNotBlank() }),
                    hint = po.text("trust")
                )
            }
        }

        return DeviceInfo(
            manufacturer = build?.text("manufacturer")?.ifEmpty { build.text("brand") }
                ?: root.text("manufacturer"),
            model = build?.text("model") ?: root.text("model"),
            androidRelease = build?.text("release") ?: root.text("androidRelease"),
            androidApi = build?.text("sdkInt") ?: root.text("androidApi"),
            versionName = host?.text("versionName") ?: root.text("versionName"),
            versionCode = host?.text("versionCode") ?: root.text("versionCode"),
            plugin = if (pluginNames.isEmpty()) root.text("plugin") else pluginNames.joinToString(", "),
            pluginId = host?.text("packageName") ?: root.text("pluginId"),
            process = host?.text("processName") ?: root.text("process"),
            time = root.text("time"),
            accessibilityReady = (acc?.get("operational") as? JsonPrimitive)?.contentOrNullSafe() == "true",
            batteryPercent = (root["battery"] as? JsonObject)?.text("percent").orEmpty(),
            plugins = parsedPlugins
        )
    }
    suspend fun runScript(source: String, name: String): String {
        val encodedBytes = estimateJsonStringBytes(source)
        if (encodedBytes > BRIDGE_SAFE_CHUNK_BYTES) {
            return runOversizedScriptViaFile(
                source = source,
                name = name,
                args = null,
                waitForCompletion = true,
                captureConsole = true,
                maxConsoleLines = 300,
                timeoutMs = 70_000
            )
        }
        return try {
            val r = callTool("script_run", buildJsonObject {
                put("source", source)
                put("name", name)
                put("timeoutMs", 60_000)
                put("captureConsole", true)
                put("maxConsoleLines", 300)
            }, timeoutMs = 70_000)
            r.text
        } catch (e: BridgeException) {
            if (!isBridgeSizeLimitError(e)) throw e
            runOversizedScriptViaFile(
                source = source,
                name = name,
                args = null,
                waitForCompletion = true,
                captureConsole = true,
                maxConsoleLines = 300,
                timeoutMs = 70_000,
                chunkLimitBytes = BRIDGE_FALLBACK_CHUNK_BYTES
            )
        }
    }

    suspend fun scriptRun(source: String, name: String, args: JsonObject?, waitForCompletion: Boolean = false): String {
        val encodedBytes = estimateJsonStringBytes(source)
        if (encodedBytes > BRIDGE_SAFE_CHUNK_BYTES) {
            return runOversizedScriptViaFile(
                source = source,
                name = name,
                args = args,
                waitForCompletion = waitForCompletion,
                captureConsole = false,
                maxConsoleLines = 200,
                timeoutMs = 65_000
            )
        }
        val a = buildJsonObject {
            put("source", source)
            put("name", name)
            put("waitForCompletion", waitForCompletion)
            put("captureConsole", false)
            if (args != null) put("arguments", args)
        }
        return try {
            callTool("script_run", a, timeoutMs = 65_000).text
        } catch (e: BridgeException) {
            if (!isBridgeSizeLimitError(e)) throw e
            runOversizedScriptViaFile(
                source = source,
                name = name,
                args = args,
                waitForCompletion = waitForCompletion,
                captureConsole = false,
                maxConsoleLines = 200,
                timeoutMs = 65_000,
                chunkLimitBytes = BRIDGE_FALLBACK_CHUNK_BYTES
            )
        }
    }

    private suspend fun runOversizedScriptViaFile(
        source: String,
        name: String,
        args: JsonObject?,
        waitForCompletion: Boolean,
        captureConsole: Boolean,
        maxConsoleLines: Int,
        timeoutMs: Long,
        chunkLimitBytes: Int = BRIDGE_SAFE_CHUNK_BYTES
    ): String {
        val safeBase = sanitizeTempScriptName(name)
        val relPath = ".studio_tmp/$safeBase.js"
        filesWriteChunked(relPath, source, overwrite = true, timeoutMs = 20_000, chunkLimitBytes = chunkLimitBytes)
        val toolTimeout = (timeoutMs - 5_000L).coerceIn(5_000L, 300_000L)
        return callTool("script_run_file", buildJsonObject {
            put("path", relPath)
            put("waitForCompletion", waitForCompletion)
            put("captureConsole", captureConsole)
            put("maxConsoleLines", maxConsoleLines)
            put("timeoutMs", toolTimeout)
            if (args != null) put("arguments", args)
        }, timeoutMs = timeoutMs).text
    }

    suspend fun scriptStop(executionId: Long): String =
        callTool("script_stop", buildJsonObject { put("executionId", executionId) }, 5_000).text

    suspend fun consoleTail(lines: Int): String =
        callTool("console_tail", buildJsonObject { put("lines", lines) }).text

    suspend fun uiDumpJson(
        maxNodes: Int = 400,
        maxDepth: Int = 32,
        timeoutMs: Long = 15_000,
        visibleOnly: Boolean = true
    ): JsonObject {
        // 设备端硬上限（实测 AutoJs6 MCP 1.3.1 / Android 16）：
        //   maxNodes > 400 → INVALID_ARGUMENTS "ui_dump: maxNodes must be at most 400"
        //   maxDepth > 32  → 同上
        // 传超立即报错，所以统一夹住，调用方多传也不会踩坑。
        //
        // visibleOnly 参数对截断行为影响显著：
        //   visibleOnly=true  → 只返回用户可见节点，复杂页面约 200~300 个（节点树 500+ 时仍安全），
        //                        弹层/PopupWindow 节点通常位于 DFS 第 40~60 位，不会被截断。
        //   visibleOnly=false → 返回全量节点，复杂页面可达 522+，超出 400 后 DFS 末尾节点丢失；
        //                        返回的 JSON 中 truncated=true 时 extractAutoCandidates 会启动
        //                        clickable 节点补偿扫描，但 parseLayoutNodes 不做此补偿。
        // 推荐：识别候选（extractAutoCandidates）和 layouts 视图均用 visibleOnly=true。
        val safeNodes = maxNodes.coerceIn(1, 400)
        val safeDepth = maxDepth.coerceIn(1, 32)
        val r = callTool("ui_dump", buildJsonObject {
            put("format", "json")
            put("maxNodes", safeNodes)
            put("maxDepth", safeDepth)
            put("visibleOnly", visibleOnly)
        }, timeoutMs = timeoutMs)
        return runCatching { json.parseToJsonElement(r.text) }.getOrNull()?.requireObject("ui_dump")
            ?: throw BridgeException("ui_dump 返回内容不是合法 JSON", "BAD_RESPONSE")
    }

    /**
     * 增强采集：先拉取 `ui_dump(visibleOnly=true, maxNodes=400, maxDepth=32)` 保留完整层级树
     *（用于计算 `compass("pN")` 父级可点击容器与子级可点击关系），再容错补充拉取
     * `ui_find(descMatches=".+")` 和 `ui_find(textMatches=".+")`，把因 400 节点上限截断
     * 或父容器 `visibleToUser=false` 被跳过子树而遗漏的节点补齐到 `supplementNodes`。
     */
    suspend fun uiDumpSupplemented(
        maxNodes: Int = 400,
        maxDepth: Int = 32,
        timeoutMs: Long = 15_000,
        visibleOnly: Boolean = true
    ): JsonObject {
        val base = uiDumpJson(maxNodes = maxNodes, maxDepth = maxDepth, timeoutMs = timeoutMs, visibleOnly = visibleOnly)
        val extra = mutableListOf<JsonElement>()
        val findTimeout = minOf(timeoutMs, 8_000L)
        // 容错补充：即使旧版 MCP 插件或临时超时也不影响主 dump 结果（透传 CancellationException）
        try {
            val descRes = uiFind(buildJsonObject { put("descMatches", ".+") }, limit = 100, timeoutMs = findTimeout)
            extra += parseNodes(descRes.nodesJson)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) { }
        try {
            val textRes = uiFind(buildJsonObject { put("textMatches", ".+") }, limit = 100, timeoutMs = findTimeout)
            extra += parseNodes(textRes.nodesJson)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) { }
        if (extra.isEmpty()) return base
        val merged = LinkedHashMap<String, JsonElement>(base.size + 1)
        merged.putAll(base)
        merged["supplementNodes"] = JsonArray(extra)
        return JsonObject(merged)
    }

    suspend fun uiDumpText(maxNodes: Int = 120, maxDepth: Int = 20): String =
        callTool("ui_dump", buildJsonObject {
            put("format", "text")
            put("maxNodes", maxNodes)
            put("maxDepth", maxDepth)
        }).text

    suspend fun uiFind(selector: JsonObject, limit: Int = 20, timeoutMs: Long = 15_000): UiFindResult {
        val r = callTool("ui_find", buildJsonObject {
            put("selector", selector)
            put("limit", limit)
        }, timeoutMs)
        val o = r.structuredContent
            ?: runCatching { json.parseToJsonElement(r.text).jsonObject }.getOrNull()
            ?: return UiFindResult(0, 0, false, r.text)
        return UiFindResult(
            count = (o["count"] as? JsonPrimitive)?.intOrNull ?: 0,
            returned = (o["returned"] as? JsonPrimitive)?.intOrNull ?: 0,
            truncated = (o["truncated"] as? JsonPrimitive)?.contentOrNullSafe()?.toBoolean() ?: false,
            nodesJson = o["nodes"]?.toString() ?: "[]"
        )
    }

    suspend fun explainSelector(selector: JsonObject): String =
        callTool("ui_explain_selector", buildJsonObject { put("selector", selector) }).text

    suspend fun currentWindow(timeoutMs: Long = 15_000): WindowInfo {
        val r = callTool("ui_current_window", timeoutMs = timeoutMs)
        val o = r.structuredContent
            ?: runCatching { json.parseToJsonElement(r.text).jsonObject }.getOrNull()
            ?: return WindowInfo()
        return WindowInfo(
            packageName = (o["packageName"] as? JsonPrimitive)?.contentOrNullSafe()
                ?: (o["package"] as? JsonPrimitive)?.contentOrNullSafe().orEmpty(),
            activityName = (o["activityName"] as? JsonPrimitive)?.contentOrNullSafe()
                ?: (o["activity"] as? JsonPrimitive)?.contentOrNullSafe().orEmpty()
        )
    }

    suspend fun screenCapture(maxWidth: Int = 1080, quality: Int = 70): ScreenCapture {
        ensureReady()
        val result = rpc("tools/call", buildJsonObject {
            put("name", "screen_capture")
            put("arguments", buildJsonObject {
                put("format", "jpeg")
                put("quality", quality)
                put("maxWidth", maxWidth)
            })
        }, timeoutMs = 20_000).requireObject("screen_capture")

        val contents = result["content"] as? JsonArray ?: JsonArray(emptyList())
        val textPart = contents.mapNotNull { (it as? JsonObject)?.get("text")?.jsonPrimitive?.contentOrNullSafe() }.joinToString("\n")
        // screen_capture can fail without an empty image: rate limiting (30/min on device) and a
        // pending pair request both arrive as a text part, so classify them here.
        val shotIsError = (result["isError"] as? JsonPrimitive)?.content?.toBoolean() ?: false
        if (shotIsError || textPart.contains("RATE_LIMITED") || textPart.contains("PAIRING_REQUIRED")) {
            throw classifyToolError("screen_capture", textPart)
        }
        val image = contents.firstOrNull { (it as? JsonObject)?.get("type")?.jsonPrimitive?.content == "image" } as? JsonObject
        val data = image?.get("data")?.jsonPrimitive?.contentOrNullSafe()
            ?: (image?.get("resource") as? JsonObject)?.get("blob")?.jsonPrimitive?.contentOrNullSafe()
            ?: throw BridgeException("screen_capture 没有返回图像（手机上可能未授予截屏权限）", "NO_IMAGE")
        val mime = image?.get("mimeType")?.jsonPrimitive?.contentOrNullSafe() ?: "image/jpeg"
        return ScreenCapture(base64 = data, mimeType = mime, metaJson = textPart)
    }

    /**
     * 点击一个节点（ui_click）。selector 里的键按 AutoJs6 的规则映射：
     *  `AutoCand.by` ∈ {"text","desc"} 对应 selector 中的 text/desc 字段（不能把 "by" 当键发出去）。
     *  x/y 坐标点击需要手机上开启 ui_gesture 组；候选按钮点击走 selector 优先。
     */
    suspend fun uiClick(selector: JsonObject? = null, x: Int? = null, y: Int? = null, timeoutMs: Long = 15_000): McpToolResult =
        callTool(
            "ui_click",
            buildJsonObject {
                if (selector != null) put("selector", selector)
                if (x != null && y != null) {
                    put("x", x)
                    put("y", y)
                }
            },
            timeoutMs
        )

    suspend fun uiClickByText(value: String, timeoutMs: Long = 15_000): McpToolResult =
        uiClick(buildJsonObject { put("text", value) }, timeoutMs = timeoutMs)

    suspend fun uiClickByDesc(value: String, timeoutMs: Long = 15_000): McpToolResult =
        uiClick(buildJsonObject { put("desc", value) }, timeoutMs = timeoutMs)

    /** 执行一个无障碍系统动作；参数必须是 AutoJs6 支持的 back/home/recents/notifications/quick_settings。 */
    suspend fun uiPressKey(key: String, timeoutMs: Long = 10_000): McpToolResult =
        callTool("ui_press_key", buildJsonObject { put("key", key) }, timeoutMs)

    /** 对当前首个可滚动控件滚动，不依赖屏幕坐标或过期节点引用。 */
    suspend fun uiScroll(
        direction: String,
        times: Int = 1,
        timeoutMs: Long = 10_000,
        selector: JsonObject? = null
    ): McpToolResult = callTool("ui_scroll", buildJsonObject {
        if (selector != null) put("selector", selector)
        put("direction", direction)
        put("times", times.coerceIn(1, 20))
    }, timeoutMs)

    /** 坐标滑动仅供需要手势级控制的页面使用，坐标应来自当前真机屏幕尺寸。 */
    suspend fun uiSwipe(
        x1: Int, y1: Int, x2: Int, y2: Int,
        durationMs: Int = 300,
        timeoutMs: Long = 10_000
    ): McpToolResult = callTool("ui_swipe", buildJsonObject {
        put("x1", x1); put("y1", y1)
        put("x2", x2); put("y2", y2)
        put("durationMs", durationMs.coerceIn(1, 10_000))
    }, timeoutMs)

    /**
     * 读取系统「最近任务」面板里的任务标题。OPLUS 启动器把每个任务卡片暴露成带
     * oplus_task_header_title_view 的 TextView；ui_dump 在过渡动画期间会丢掉卡片，
     * 而 ui_find 按 id 查更稳。非 OPLUS 设备返回空列表，由调用方提示。
     */
    suspend fun recentTaskTitles(limit: Int = 20): List<String> {
        val r = uiFind(buildJsonObject { put("id", RECENT_TASK_TITLE_VIEW_ID) }, limit = limit)
        if (r.count == 0 || r.nodesJson == "[]") return emptyList()
        val nodes = runCatching { json.parseToJsonElement(r.nodesJson).jsonArray }.getOrNull() ?: return emptyList()
        return nodes.mapNotNull { n ->
            (n as? JsonObject)?.get("text")?.jsonPrimitive?.contentOrNullSafe()?.trim()?.takeIf { it.isNotEmpty() }
        }
    }

    /** 点击最近任务面板里标题为 [title] 的卡片；卡片 FrameLayout 的 contentDescription 即应用名。 */
    suspend fun clickRecentTask(title: String): McpToolResult =
        uiClick(buildJsonObject { put("desc", title) }, timeoutMs = 8_000)

    /**
     * 纵向滚动目标设备的页面。
     *
     * 用真实手势（ui_swipe）而不是 ui_scroll：
     *  - ui_scroll 不指定节点时取「窗口里第一个可滚动节点」，很多页面第一个是顶部横向标签条
     *    或 ViewPager，纵向指令会变成左右切标签；
     *  - ui_scroll 指定 WebView 这类节点时经常回报成功但页面不动（WebView 未必实现
     *    ACTION_SCROLL_FORWARD）；
     *  - 手势就是手指滑动，落在内容区中央，碰不到顶部标签栏，任何 App 都适用。
     * 坐标按目标设备真实分辨率换算，不写死。
     */
    suspend fun scrollPageVertically(scrollDown: Boolean, timeoutMs: Long = 15_000): McpToolResult {
        val size = screenSize()
        val w = if (size.usable) size.width else 1080
        val h = if (size.usable) size.height else 2400
        val x = w / 2
        // 内容区 42%~64%（22% 屏高）配合 620ms 稳速滑动：避开顶栏底栏且抑制 Android Fling 惯性飞滚，
        // 每次点击下滑稳稳滚动约 1.5~2 张任务卡片，不会一下甩过头错过任务。
        val top = (h * 0.42).toInt()
        val bottom = (h * 0.64).toInt()
        return if (scrollDown) {
            uiSwipe(x, bottom, x, top, durationMs = 620, timeoutMs = timeoutMs)
        } else {
            uiSwipe(x, top, x, bottom, durationMs = 620, timeoutMs = timeoutMs)
        }
    }

    /** 目标设备屏幕像素尺寸；screen_state 不需要截屏权限，也不占截屏配额。 */
    suspend fun screenSize(): ScreenSize {
        val r = callTool("screen_state", buildJsonObject { }, 6_000)
        val o = runCatching { json.parseToJsonElement(r.text).jsonObject }.getOrNull() ?: return ScreenSize()
        return ScreenSize(
            width = o["width"]?.jsonPrimitive?.intOrNull ?: 0,
            height = o["height"]?.jsonPrimitive?.intOrNull ?: 0
        )
    }

    suspend fun filesRead(path: String): String? {
        val r = callTool("files_read", buildJsonObject {
            put("path", path)
            put("encoding", "utf-8")
        }, timeoutMs = 12_000)
        val o = runCatching { json.parseToJsonElement(r.text).jsonObject }.getOrNull()
        return o?.get("content")?.jsonPrimitive?.contentOrNullSafe() ?: r.text
    }

    suspend fun stopAllScripts(): String = callTool("script_stop_all").text

    /** 直接启动已安装应用（包名来自 app_list，不需要用户输入）。 */
    suspend fun launchApp(pkg: String): String =
        callTool("app_launch", buildJsonObject { put("packageName", pkg) }, timeoutMs = 20_000).text

    /** 列出已安装应用（包名 + 应用名），用于把包名自动填给一键生成，避免手输。 */
    suspend fun listApps(): List<Pair<String, String>> {
        val r = callTool("app_list", buildJsonObject { }, timeoutMs = 20_000)
        val root = runCatching { json.parseToJsonElement(r.text).jsonObject }.getOrNull() ?: return emptyList()
        val arr = root["apps"] as? JsonArray ?: return emptyList()
        return arr.mapNotNull { el ->
            val o = el as? JsonObject ?: return@mapNotNull null
            val pkg = (o["packageName"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
            if (pkg.isEmpty()) null else pkg to (o["appName"] as? JsonPrimitive)?.contentOrNull.orEmpty()
        }
    }

    suspend fun shellExec(cmd: String): String = callTool("shell_exec", buildJsonObject { put("cmd", cmd) }).text

    /** 调用 device_ensure_accessibility 一键请求手机开启无障碍服务。 */
    suspend fun ensureAccessibility(timeoutMs: Long = 15_000): McpToolResult =
        callTool("device_ensure_accessibility", buildJsonObject { }, timeoutMs)

    /** 调用 6.8.x OCR 插件识别当前屏幕文字。 */
    suspend fun ocrRecognize(engine: String = "auto", timeoutMs: Long = 65_000): String {
        val safeEngine = engine.trim().takeIf { it in setOf("auto", "mlkit", "paddle", "rapid") } ?: "auto"
        val toolTimeout = (timeoutMs - 5_000L).coerceIn(5_000L, 300_000L)
        return callTool("ocr_recognize", buildJsonObject {
            put("image", "screen")
            put("engine", safeEngine)
            put("timeoutMs", toolTimeout)
        }, timeoutMs).text
    }

    /** 调用 YOLO 插件检测当前屏幕目标，优先返回 structuredContent，兼容纯文本行格式封装为 rawText。 */
    suspend fun yoloDetect(model: String = "models/yolo11n", confidence: Double = 0.25, timeoutMs: Long = 35_000): JsonObject {
        val safeModel = model.trim()
        if (safeModel.isEmpty()) throw BridgeException("YOLO 模型目录不能为空（例如 models/yolo11n）", "INVALID_ARGUMENTS")
        val safeConf = (if (confidence.isFinite()) confidence else 0.25).coerceIn(0.0, 1.0)
        val r = callTool("yolo_detect", buildJsonObject {
            put("image", "screen")
            put("model", safeModel)
            put("confidence", safeConf)
            put("maxDetections", 20)
        }, timeoutMs)
        return r.structuredContent
            ?: runCatching { json.parseToJsonElement(r.text).jsonObject }.getOrNull()
            ?: buildJsonObject { put("rawText", r.text) }
    }

    /** 调用 OpenCV 插件在当前屏幕上查找指定颜色。 */
    suspend fun opencvFindColor(color: String, threshold: Int = 16, timeoutMs: Long = 15_000): JsonObject {
        val safeColor = color.trim().ifEmpty { throw BridgeException("颜色值不能为空", "INVALID_ARGUMENTS") }
        val r = callTool("opencv_find_color", buildJsonObject {
            put("image", "screen")
            put("color", safeColor)
            put("threshold", threshold.coerceIn(0, 255))
        }, timeoutMs)
        return r.structuredContent
            ?: runCatching { json.parseToJsonElement(r.text).jsonObject }.getOrNull()
            ?: buildJsonObject { put("rawText", r.text) }
    }

    /** 列出 AutoJs6 工作区文件/目录（files_list），保留服务端 `truncated` 截断标记。 */
    suspend fun filesListPage(
        path: String = "",
        recursive: Boolean = false,
        maxEntries: Int = 2000,
        timeoutMs: Long = 15_000
    ): DeviceFilesListPage {
        val safeMax = maxEntries.coerceIn(1, 2000)
        val r = callTool("files_list", buildJsonObject {
            if (path.isNotBlank()) put("path", path)
            put("recursive", recursive)
            put("maxEntries", safeMax)
        }, timeoutMs)
        val root = r.structuredContent
            ?: runCatching { json.parseToJsonElement(r.text).jsonObject }.getOrNull()
            ?: return DeviceFilesListPage(emptyList(), truncated = false)
        val truncated = (root["truncated"] as? JsonPrimitive)?.contentOrNullSafe()?.toBoolean() ?: false
        val arr = (root["entries"] as? JsonArray) ?: (root["files"] as? JsonArray)
            ?: return DeviceFilesListPage(emptyList(), truncated = truncated)
        val entries = arr.mapNotNull { el ->
            val o = el as? JsonObject ?: return@mapNotNull null
            val p = (o["path"] as? JsonPrimitive)?.contentOrNullSafe()
                ?: (o["name"] as? JsonPrimitive)?.contentOrNullSafe().orEmpty()
            if (p.isBlank()) return@mapNotNull null
            val name = (o["name"] as? JsonPrimitive)?.contentOrNullSafe()?.takeIf { it.isNotBlank() }
                ?: p.substringAfterLast('/')
            val isDir = (o["isDirectory"] as? JsonPrimitive)?.contentOrNullSafe() == "true" ||
                (o["isDir"] as? JsonPrimitive)?.contentOrNullSafe() == "true" ||
                (o["type"] as? JsonPrimitive)?.contentOrNullSafe() == "directory"
            val size = (o["size"] as? JsonPrimitive)?.contentOrNullSafe()?.toLongOrNull() ?: 0L
            DeviceScriptEntry(name = name, path = p, isDir = isDir, size = size)
        }
        return DeviceFilesListPage(entries = entries, truncated = truncated)
    }

    /** 列出 AutoJs6 工作区文件/目录（files_list）。 */
    suspend fun filesList(
        path: String = "",
        recursive: Boolean = false,
        maxEntries: Int = 2000,
        timeoutMs: Long = 15_000
    ): List<DeviceScriptEntry> = filesListPage(path, recursive, maxEntries, timeoutMs).entries

    /** 写入文本文件到手机 AutoJs6 工作区（files_write；超出单次 Binder 预算时自动分片写入并合并）。 */
    suspend fun filesWrite(path: String, content: String, overwrite: Boolean = true, timeoutMs: Long = 15_000): String {
        val clean = validateWorkspaceRelPath(path)
        if (estimateJsonStringBytes(content) > BRIDGE_SAFE_CHUNK_BYTES) {
            return filesWriteChunked(clean, content, overwrite = overwrite, timeoutMs = timeoutMs)
        }
        return try {
            callTool("files_write", buildJsonObject {
                put("path", clean)
                put("content", content)
                put("overwrite", overwrite)
                put("createDirs", true)
            }, timeoutMs).text
        } catch (e: BridgeException) {
            if (!isBridgeSizeLimitError(e)) throw e
            filesWriteChunked(clean, content, overwrite = overwrite, timeoutMs = timeoutMs, chunkLimitBytes = BRIDGE_FALLBACK_CHUNK_BYTES)
        }
    }

    private fun validateWorkspaceRelPath(path: String): String {
        val clean = path.trim()
        if (clean.isEmpty() || clean.startsWith("/") || clean.contains('\\') || clean.split('/').any { it == ".." || it.isEmpty() }) {
            throw BridgeException("无效的工作区相对路径：$path", "INVALID_ARGUMENTS")
        }
        return clean
    }

    /**
     * 绕开 AutoJs6 MCP 96 KiB Binder 请求上限的无损分片写入：
     * 1) 每片严格不超过 chunkLimitBytes，通过官方 files_write 落盘到 .studio_tmp/<token>_p<i>.txt；
     * 2) 用 <400B 的短 script_run 在设备端顺序拼接写入目标相对路径并清理临时分片。
     */
    private suspend fun filesWriteChunked(
        cleanPath: String,
        content: String,
        overwrite: Boolean,
        timeoutMs: Long,
        chunkLimitBytes: Int = BRIDGE_SAFE_CHUNK_BYTES
    ): String {
        val chunks = splitTextForBridgeBudget(content, chunkLimitBytes)
        if (chunks.size <= 1) {
            return callTool("files_write", buildJsonObject {
                put("path", cleanPath)
                put("content", content)
                put("overwrite", overwrite)
                put("createDirs", true)
            }, timeoutMs).text
        }
        val token = "c_${kotlin.math.abs(cleanPath.hashCode())}_${content.length}_${chunks.size}"
        val partPaths = chunks.indices.map { i -> ".studio_tmp/${token}_p$i.txt" }
        chunks.forEachIndexed { idx, chunk ->
            callTool("files_write", buildJsonObject {
                put("path", partPaths[idx])
                put("content", chunk)
                put("overwrite", true)
                put("createDirs", true)
            }, timeoutMs)
        }
        val quotedTarget = JsonPrimitive(cleanPath).toString()
        val quotedPrefix = JsonPrimitive(".studio_tmp/${token}_p").toString()
        val mergeSource = buildString {
            append("var d=files.cwd();")
            append("var o=files.join(d,").append(quotedTarget).append(");")
            append("files.ensureDir(o);")
            if (!overwrite) append("if(files.exists(o))throw new Error('FILE_EXISTS');")
            append("var b='';")
            append("for(var i=0;i<").append(chunks.size).append(";i++){")
            append("var p=files.join(d,").append(quotedPrefix).append("+i+'.txt');")
            append("b+=files.read(p);files.remove(p);")
            append("}")
            append("files.write(o,b);")
        }
        callTool("script_run", buildJsonObject {
            put("source", mergeSource)
            put("name", "studio_chunk_merge")
            put("waitForCompletion", true)
            put("captureConsole", false)
            put("timeoutMs", 20_000)
            put("workingDirectory", ".")
        }, timeoutMs = 25_000)
        return """{"path":$quotedTarget,"chunks":${chunks.size},"length":${content.length}}"""
    }

    /** 运行手机 AutoJs6 工作区已有脚本文件（script_run_file）。 */
    suspend fun scriptRunFile(path: String, timeoutMs: Long = 70_000): String {
        val toolTimeout = (timeoutMs - 5_000L).coerceIn(5_000L, 300_000L)
        return callTool("script_run_file", buildJsonObject {
            put("path", path)
            put("captureConsole", true)
            put("timeoutMs", toolTimeout)
        }, timeoutMs).text
    }

    /** 列出手机侧已注册脚本目录（script_catalog）。 */
    suspend fun scriptCatalog(query: String = "", timeoutMs: Long = 15_000): List<Pair<String, String>> {
        val r = callTool("script_catalog", buildJsonObject {
            val q = query.trim().take(256)
            if (q.isNotEmpty()) put("query", q)
            put("limit", 50)
        }, timeoutMs)
        val root = r.structuredContent
            ?: runCatching { json.parseToJsonElement(r.text).jsonObject }.getOrNull()
            ?: return emptyList()
        val arr = (root["scripts"] as? JsonArray) ?: (root["items"] as? JsonArray) ?: return emptyList()
        return arr.mapNotNull { el ->
            val o = el as? JsonObject ?: return@mapNotNull null
            val name = (o["name"] as? JsonPrimitive)?.contentOrNullSafe()
                ?: (o["id"] as? JsonPrimitive)?.contentOrNullSafe().orEmpty()
            val desc = (o["description"] as? JsonPrimitive)?.contentOrNullSafe()
                ?: (o["path"] as? JsonPrimitive)?.contentOrNullSafe().orEmpty()
            if (name.isBlank()) null else name to desc
        }
    }

    /** 读取 MCP 服务端暴露的静态资源列表（resources/list，如 AutoJs6 离线文档目录）。 */
    suspend fun listResources(timeoutMs: Long = 12_000, cursor: String? = null): List<McpResourceItem> {
        ensureReady()
        val res = rpc("resources/list", buildJsonObject {
            if (!cursor.isNullOrBlank()) put("cursor", cursor)
        }, timeoutMs).requireObject("resources/list")
        val arr = res["resources"] as? JsonArray ?: return emptyList()
        return arr.mapNotNull { el ->
            val o = el as? JsonObject ?: return@mapNotNull null
            val uri = (o["uri"] as? JsonPrimitive)?.contentOrNullSafe().orEmpty()
            if (uri.isBlank()) return@mapNotNull null
            McpResourceItem(
                uri = uri,
                name = (o["name"] as? JsonPrimitive)?.contentOrNullSafe().orEmpty().ifBlank { uri },
                description = (o["description"] as? JsonPrimitive)?.contentOrNullSafe().orEmpty(),
                mimeType = (o["mimeType"] as? JsonPrimitive)?.contentOrNullSafe().orEmpty()
            )
        }
    }

    /** 读取 MCP 资源模板列表（resources/templates/list，如 `autojs6://docs/{+path}`）。 */
    suspend fun listResourceTemplates(timeoutMs: Long = 12_000, cursor: String? = null): List<McpResourceItem> {
        ensureReady()
        val res = rpc("resources/templates/list", buildJsonObject {
            if (!cursor.isNullOrBlank()) put("cursor", cursor)
        }, timeoutMs).requireObject("resources/templates/list")
        val arr = res["resourceTemplates"] as? JsonArray ?: return emptyList()
        return arr.mapNotNull { el ->
            val o = el as? JsonObject ?: return@mapNotNull null
            val uri = (o["uriTemplate"] as? JsonPrimitive)?.contentOrNullSafe().orEmpty()
            if (uri.isBlank()) return@mapNotNull null
            McpResourceItem(
                uri = uri,
                name = (o["name"] as? JsonPrimitive)?.contentOrNullSafe().orEmpty().ifBlank { uri },
                description = (o["description"] as? JsonPrimitive)?.contentOrNullSafe().orEmpty(),
                mimeType = (o["mimeType"] as? JsonPrimitive)?.contentOrNullSafe().orEmpty()
            )
        }
    }

    /** 读取指定 URI 的 MCP 资源正文（resources/read，如 `autojs6://docs/yolo.html`）。 */
    suspend fun readResource(uri: String, timeoutMs: Long = 15_000): String {
        val cleanUri = uri.trim()
        if (cleanUri.isEmpty()) throw BridgeException("资源 URI 不能为空", "INVALID_ARGUMENTS")
        ensureReady()
        val res = rpc("resources/read", buildJsonObject { put("uri", cleanUri) }, timeoutMs).requireObject("resources/read")
        val contents = res["contents"] as? JsonArray ?: return ""
        return contents.mapNotNull { el ->
            (el as? JsonObject)?.get("text")?.let { (it as? JsonPrimitive)?.contentOrNullSafe() }
        }.joinToString("\n\n")
    }
}

/**
 * Maps device-side tool errors to actionable failures. Measured on AutoJs6 6.8.0:
 *  - `PAIRING_REQUIRED: confirm ... within 59 s` — the first tool call after connecting asks the
 *    user to accept a prompt on the phone; retrying after acceptance just works.
 *  - `RATE_LIMITED` — `screen_capture` is limited to 30 calls/minute.
 *  - `INVALID_ARGUMENTS` — e.g. `files_read` only accepts `encoding: "utf-8"` (not `utf8`).
 *  - `NODE_REF_STALE` — the UI changed since the dump; re-read the tree instead of replaying.
 *  - `HOST_ERROR` — usually a missing AutoJs6 working directory (create 「脚本」 on the phone).
 */
private fun classifyToolError(tool: String, text: String): BridgeException {
    val retry = Regex("""retryAfterMs\s*[":=]+\s*(\d+)""").find(text)?.groupValues?.get(1)?.toLongOrNull() ?: 0L
    return when {
        text.contains("PAIRING_REQUIRED") -> BridgeException(
            "手机等待配对确认：请在这台手机上点「允许」（约 59 秒内），然后重试。原始信息：${text.take(200)}",
            "PAIRING_REQUIRED"
        )
        text.contains("RATE_LIMITED") -> BridgeException(
            "截屏被限流（设备侧 30 次/分钟）" + if (retry > 0) "，约 ${(retry + 999) / 1000} 秒后可重试" else "",
            "RATE_LIMITED",
            retry
        )
        text.contains("INVALID_ARGUMENTS") -> BridgeException(
            "$tool 参数被拒：${text.take(200)}（例如 files_read 的 encoding 只接受 utf-8 / base64，注意是 utf-8 不是 utf8）",
            "INVALID_ARGUMENTS"
        )
        text.contains("NODE_REF_STALE") -> BridgeException(
            "节点引用已失效，界面已刷新：重新读取界面树后再操作。",
            "NODE_REF_STALE"
        )
        text.contains("HOST_ERROR") -> BridgeException(
            "$tool 执行失败：${text.take(200)}（常见于 AutoJs6 工作目录不存在，可在手机上新建「脚本」文件夹）",
            "HOST_ERROR"
        )
        else -> BridgeException(text.ifBlank { "$tool 返回错误" }, "TOOL_ERROR")
    }
}

private fun JsonPrimitive.contentOrNullSafe(): String? = contentOrNull

/**
 * 服务端字段类型不符时抛可分类的 BridgeException，而不是 IllegalArgumentException
 * 冒泡到全局异常处理器变成无法恢复的「内部错误」。
 */
private fun JsonElement.requireObject(what: String): JsonObject =
    this as? JsonObject ?: throw BridgeException("MCP $what 返回类型异常（期望对象）", "BAD_RESPONSE")

/** Builds a selector object from a by/value pair, mirroring the picker's output. */
fun selectorJson(by: String, value: String): JsonObject = buildJsonObject { put(by, value) }

/** Reads the node array out of a `ui_find` / `ui_dump` payload. */
fun parseNodes(nodesJson: String): List<JsonObject> {
    val parsed = runCatching { Json.parseToJsonElement(nodesJson) }.getOrNull() ?: return emptyList()
    return (parsed as? JsonArray)?.mapNotNull { it as? JsonObject }.orEmpty()
}

private val JsonElement.doubleValue: Double? get() = (this as? JsonPrimitive)?.doubleOrNull

/**
 * Incremental SSE byte buffer.
 *
 * Socket reads split wherever the kernel feels like it, and decoding each chunk on its own
 * corrupts any multi-byte character that straddles the boundary: a 3-byte Chinese character cut
 * in half became two U+FFFD, so `ui_dump` labels (and every selector synthesised from them) came
 * back as garbage. Bytes are therefore buffered and the *whole* buffer is decoded when checking
 * for a payload, so a character split across two reads is intact once its tail arrives.
 */
class SseAccumulator(initialCapacity: Int = 8 * 1024) {
    private var data = ByteArray(initialCapacity)
    private var size = 0

    /** Appends [length] bytes from [chunk]; true when a new frame boundary may have appeared. */
    private fun append(chunk: ByteArray, length: Int): Boolean {
        val need = size + length
        if (need > MAX_BYTES) throw BridgeException("SSE 响应超过 ${MAX_BYTES / 1024 / 1024}MB 上限，已中止", "RESPONSE_TOO_LARGE")
        if (need > data.size) data = data.copyOf(maxOf(data.size * 2, need))
        val oldSize = size
        chunk.copyInto(data, size, 0, length)
        size = need
        // L2: only re-scan when a frame boundary may have appeared in the new bytes (with 2-byte overlap for split `\n\r` + `\n` frames). Avoids O(n^2) on screenshot-sized base64 streams.
        val scanFrom = (oldSize - 2).coerceAtLeast(0)
        for (i in scanFrom until size - 1) {
            val b = data[i]
            if (b == LF && (data[i + 1] == LF || (data[i + 1] == CR && i + 2 < size && data[i + 2] == LF))) return true
        }
        return false
    }

    /** Appends [length] bytes from [chunk]; returns the first complete payload, if any. */
    fun feed(chunk: ByteArray, length: Int = chunk.size): String? =
        if (append(chunk, length)) SseFrames.extractPayload(text()) else null

    /**
     * Appends [length] bytes and returns the first complete answer frame (a JSON-RPC
     * response carrying result or error), skipping notification frames and server
     * requests that some implementations push before the actual reply.
     */
    fun feedAnswer(chunk: ByteArray, length: Int = chunk.size): String? =
        if (append(chunk, length)) SseFrames.extractAnswer(text()) else null

    fun text(): String = data.decodeToString(0, size)

    companion object {
        const val MAX_BYTES = 8 * 1024 * 1024
        private const val LF: Byte = 10
        private const val CR: Byte = 13
    }
}

/**
 * SSE framing helpers, kept separate so they can be unit-tested without a socket.
 *
 * Measured against AutoJs6 6.8.0: the whole reply arrives in one chunk that begins with a `:`
 * comment frame, e.g. `":\\n\\nid: 8\\nevent: message\\ndata: {…}`.
 * Any parser that stops at the first blank line finds nothing.
 */
object SseFrames {

    /** Line separator inside an SSE block. */
    private const val LF = '\n'

    /** Returns the first complete JSON payload carried by `data:` lines, or null. */
    fun extractPayload(text: String): String? {
        if (text.isBlank()) return null
        val data = StringBuilder()
        for (rawLine in text.split(LF)) {
            val line = rawLine.trimEnd('\r')
            when {
                line.startsWith("data:") -> {
                    if (data.isNotEmpty()) data.append(LF) // L5: multi-line data: joined by newline
                    data.append(line.removePrefix("data:").trim())
                }
                // A blank line closes a frame; comments (`:`) and other fields are skipped.
                line.isEmpty() && data.isNotEmpty() -> {
                    val candidate = data.toString()
                    if (isBalanced(candidate)) return candidate
                    data.clear()
                }
            }
        }
        // The stream may end mid-frame; still accept what was collected.
        val tail = data.toString()
        return if (tail.isNotEmpty() && isBalanced(tail)) tail else null
    }

    /**
     * Returns the first complete frame that is a JSON-RPC *answer* (has `result` or `error`),
     * skipping notification frames (no id / no result) and server requests. Notification frames
     * are a valid SSE signal and must not be mistaken for a tool result.
     */
    fun extractAnswer(text: String): String? {
        if (text.isBlank()) return null
        val data = StringBuilder()
        fun check(candidate: String): String? {
            if (!isBalanced(candidate)) return null
            val obj = runCatching { Json.parseToJsonElement(candidate) as? JsonObject }.getOrNull()
                ?: return null
            // A JSON-RPC answer always carries result or error; notifications / server requests don't.
            return if (obj.containsKey("result") || obj.containsKey("error")) candidate else null
        }
        for (rawLine in text.split(LF)) {
            val line = rawLine.trimEnd('\r')
            when {
                line.startsWith("data:") -> {
                    if (data.isNotEmpty()) data.append(LF)
                    data.append(line.removePrefix("data:").trim())
                }
                line.isEmpty() && data.isNotEmpty() -> {
                    check(data.toString())?.let { return it }
                    data.clear()
                }
            }
        }
        val tail = data.toString()
        if (tail.isNotEmpty()) check(tail)?.let { return it }
        // Nothing that looks like a result yet (only notifications so far) — keep reading.
        return null
    }

    /** True when [text] is one complete JSON object (brace depth returns to zero outside strings). */
    fun isBalanced(text: String): Boolean {
        val t = text.trim()
        if (!t.startsWith("{")) return false
        var depth = 0
        var inString = false
        var escaped = false
        for (ch in t) {
            when {
                escaped -> escaped = false
                ch == '\\' && inString -> escaped = true
                ch == '"' -> inString = !inString
                inString -> Unit
                ch == '{' -> depth++
                ch == '}' -> {
                    depth--
                    if (depth == 0) return true
                }
            }
        }
        return false
    }
}

/**
 * AutoJs6 MCP Server 的 Binder 单次请求编码上限通常为 96 KiB（98304 字节，含 JSON 转义与协议头）。
 * 留出充足余量：默认单片上限 40 KB；命中降级时保守退避到 20 KB。
 */
internal const val BRIDGE_SAFE_CHUNK_BYTES = 40_000
internal const val BRIDGE_FALLBACK_CHUNK_BYTES = 20_000

internal fun isBridgeSizeLimitError(e: BridgeException): Boolean {
    val msg = e.message.orEmpty()
    return msg.contains("LIMIT_EXCEEDED", ignoreCase = true) ||
        msg.contains("byte budget", ignoreCase = true) ||
        msg.contains("exceeds the negotiated", ignoreCase = true)
}

internal fun sanitizeTempScriptName(name: String): String {
    val cleaned = name.trim()
        .removeSuffix(".js")
        .replace(Regex("[^A-Za-z0-9_\\-\\u4E00-\\u9FFF]"), "_")
        .trim('_')
        .take(48)
    return cleaned.ifEmpty { "a6studio_run" }
}

/** 估算字符串经 JSON 字符串编码后的 UTF-8 字节数（不含外层双引号）。 */
internal fun estimateJsonStringBytes(text: String): Int {
    var total = 0
    var i = 0
    while (i < text.length) {
        val c = text[i]
        total += when {
            c == '"' || c == '\\' || c == '\n' || c == '\r' || c == '\t' || c == '\b' || c == '\u000C' -> 2
            c.code < 0x20 -> 6
            c.code <= 0x7F -> 1
            c.code <= 0x7FF -> 2
            c.isHighSurrogate() && i + 1 < text.length && text[i + 1].isLowSurrogate() -> {
                i++
                4
            }
            else -> 3
        }
        i++
    }
    return total
}

/** 按 JSON 编码后 UTF-8 字节上限安全切分文本，绝不拆断 Unicode 代理对。 */
internal fun splitTextForBridgeBudget(text: String, maxEncodedBytes: Int = BRIDGE_SAFE_CHUNK_BYTES): List<String> {
    if (text.isEmpty()) return listOf("")
    val limit = maxEncodedBytes.coerceAtLeast(1024)
    val result = mutableListOf<String>()
    var start = 0
    var acc = 0
    var i = 0
    while (i < text.length) {
        val c = text[i]
        val isSurrogatePair = c.isHighSurrogate() && i + 1 < text.length && text[i + 1].isLowSurrogate()
        val stepChars = if (isSurrogatePair) 2 else 1
        val stepBytes = when {
            isSurrogatePair -> 4
            c == '"' || c == '\\' || c == '\n' || c == '\r' || c == '\t' || c == '\b' || c == '\u000C' -> 2
            c.code < 0x20 -> 6
            c.code <= 0x7F -> 1
            c.code <= 0x7FF -> 2
            else -> 3
        }
        if (acc + stepBytes > limit && i > start) {
            result += text.substring(start, i)
            start = i
            acc = 0
        }
        acc += stepBytes
        i += stepChars
    }
    if (start < text.length) {
        result += text.substring(start)
    }
    return result
}
