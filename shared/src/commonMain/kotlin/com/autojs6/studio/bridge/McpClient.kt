package com.autojs6.studio.bridge

import com.autojs6.studio.platform.nowMillis
import com.autojs6.studio.security.Redaction
import kotlin.concurrent.Volatile
import io.ktor.client.HttpClient
import io.ktor.client.plugins.timeout
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.preparePost
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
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
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

/**
 * MCP-over-HTTP client for the AutoJs6 MCP Server plugin.
 *
 * Protocol: `initialize` → `notifications/initialized` → `tools/call`, over either plain JSON
 * or `text/event-stream` responses. Tokens are held in memory per address only — never written
 * to the project file.
 */

/** 外部错误文本进入异常消息前一律脱敏并截断：设备错误体常回显请求头/请求体（含令牌）。 */
private fun redactErrorText(text: String, max: Int = 200): String =
    runCatching { Redaction.redactTextPatterns(text, maxStringLength = max).text.take(max) }
        .getOrDefault(text.take(max))

class McpClient(
    private val http: HttpClient,
    /** 在超时/连接失败的错误消息里区分不同的 MCP 服务端（如「ProxyPin」vs「手机 AutoJs6」）。 */
    val label: String = "手机 AutoJs6"
) {
    internal val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val mutex = Mutex()
    private val seqMutex = Mutex()

    /**
     * 一次请求所需的全部会话状态。
     *
     * 以前 url / authHeader / sessionId / epoch / protocolVersion 是 5 个独立 @Volatile 字段：
     * 请求先读 url，随后在 DNS 解析（挂起点）期间用户切换设备，恢复后继续读 authHeader 和
     * sessionId 就会把新设备的令牌发给旧地址。改成单个不可变对象并用 **一次 @Volatile 写**
     * 整体发布，任何挂起点前后都只需捕获同一份快照。
     */
    private data class SessionState(
        val url: String = "",
        val sessionId: String = "",
        val ready: Boolean = false,
        val epoch: Long = 0,
        val authHeader: String? = null,
        val protocolVersion: String = DEFAULT_PROTOCOL_VERSION
    )

    @Volatile private var state = SessionState()
    // 保护 state 与 authByUrl 的「读-改-写」原子性：UI 线程 setUrl/setAuth 与 Dispatchers.Default
    // 上的响应回调并发执行时，无锁 read-modify-write 会互相覆盖 epoch/sessionId。
    // 只在纯内存短操作里持有该监视器，绝不在 synchronized 块内挂起或做网络请求。
    private val stateLock = Any()
    private var seq = 0

    private suspend fun nextSeq(): Int = seqMutex.withLock { ++seq }

    private fun updateState(transform: (SessionState) -> SessionState): SessionState =
        synchronized(stateLock) {
            val prev = state
            val next = transform(prev)
            if (next != prev) state = next
            next
        }

    /**
     * 每个地址对应的 Authorization 头。UI 线程写（[setAuthFor]/[setAuthMap]），请求协程在
     * `Dispatchers.Default` 上读（[setUrl] 里取 `authByUrl[url]`），所以不能是裸的
     * `mutableMapOf`：一边 clear() 一边读会让请求读到 null，变成"没有鉴权"的 401；
     * HashMap 并发 put 本身也是未定义行为。改为不可变快照 + @Volatile，写操作整体替换。
     */
    @Volatile private var authByUrl: Map<String, String> = emptyMap()

    val protocolVersion: String get() = state.protocolVersion

    val currentUrl: String get() = state.url
    val isReady: Boolean get() = state.ready

    /**
     * Canonical address form used as the auth-map key. `setUrl` and `setAuthFor` must agree on
     * this: normalising in one place only meant "http://ip:9637/mcp/" stored a token the request
     * never picked up — the device answered 401 and the UI wrongly blamed the token.
     */
    private fun normalizeUrl(addr: String): String = addr.trim().trimEnd('/')

    /** Effective Authorization header for the current address (null when none). */
    fun currentAuthHeader(): String? = state.authHeader

    /** Same header as a map, for tests and diagnostics. */
    fun headersSnapshot(): Map<String, String> = state.authHeader?.let { mapOf("Authorization" to it) } ?: emptyMap()

    fun setUrl(newUrl: String) {
        val u = normalizeUrl(newUrl)
        // M10: applyBridgeConfig() calls this before every device action. Resetting an
        // unchanged address dropped the live session mid-run (a 70s device run + opening the
        // picker = a second handshake that invalidated the first).
        synchronized(stateLock) {
            val prev = state
            if (u == prev.url && prev.ready) return
            state = prev.copy(
                url = u,
                ready = false,
                sessionId = "",
                // M-RACE: 旧地址的在途响应不得把 session 写回新地址。epoch 必须在这里前移，
                // 否则 readResponse 里 `epochAtSend == epoch` 仍成立，保护形同虚设。
                epoch = prev.epoch + 1,
                // 换服务端要重新协商：上一台协商出的版本不能直接当成这一台的能力
                protocolVersion = DEFAULT_PROTOCOL_VERSION,
                authHeader = authByUrl[u]
            )
        }
    }

    companion object {
        const val DEFAULT_PROTOCOL_VERSION = "2025-11-25"
        /** OPLUS/ColorOS 启动器最近任务卡片标题的 resource id。 */
        const val RECENT_TASK_TITLE_VIEW_ID = "com.android.launcher:id/oplus_task_header_title_view"
        private val PROTOCOL_VERSION_RE = Regex("""^\d{4}-\d{2}-\d{2}$""")
        private val CONTROL_CHAR_RE = Regex("[\\u0000-\\u001f\\u007f]")
        private val URL_USERINFO_RE = Regex("""://([^/@\s]+)@""")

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

    /**
     * 给当前地址设令牌。
     *
     * 必须同时记进 [authByUrl]：网关每次调用都是 `setUrl(...)` + `setAuth(...)`，而
     * 每次设备动作前都会重新应用桥接配置（`setUrl(同一地址)`）。setAuth 把 ready
     * 置 false 后，那次 setUrl 不会早退，会执行 `authHeader = authByUrl[url]`；不记录就等于
     * 刚设好的令牌被自己抹掉，后续请求全部无鉴权，界面上还显示"手机拒绝了令牌"。
     */
    fun setAuth(token: String) {
        val newHeader = buildAuthorizationHeader(token)
        synchronized(stateLock) {
            val prev = state
            if (newHeader == prev.authHeader && prev.ready) return
            if (prev.url.isNotEmpty()) {
                authByUrl = if (newHeader == null) authByUrl - prev.url else authByUrl + (prev.url to newHeader)
            }
            state = prev.copy(
                authHeader = newHeader,
                ready = false,
                sessionId = "",
                epoch = prev.epoch + 1
            )
        }
    }

    fun setAuthFor(addr: String, token: String) {
        val key = normalizeUrl(addr)
        if (key.isEmpty()) return
        val headerVal = buildAuthorizationHeader(token)
        synchronized(stateLock) {
            authByUrl = if (headerVal == null) authByUrl - key else authByUrl + (key to headerVal)
            val prev = state
            if (prev.url == key) {
                // 令牌换了，旧会话可能绑定旧令牌：必须重新 initialize，不能继续用旧 mcp-session-id
                val changed = prev.authHeader != headerVal
                state = if (changed) {
                    prev.copy(authHeader = headerVal, ready = false, sessionId = "", epoch = prev.epoch + 1)
                } else {
                    prev.copy(authHeader = headerVal)
                }
            }
        }
    }

    fun authMap(): Map<String, String> = synchronized(stateLock) { authByUrl.toMap() }

    fun setAuthMap(map: Map<String, String>) {
        // Keys may come from storage written by an older build (with a trailing slash); fold
        // them onto the canonical form so lookups keep working.
        // 与 setAuth 一样走 buildAuthorizationHeader：磁盘/备份恢复的令牌若含 CR/LF，
        // 直接放进 header 会造成头注入；校验失败的条目丢弃，不再写入 authByUrl。
        // 先构造完整的新 map 再一次性发布，避免 clear() 与并发读之间出现"空鉴权"窗口。
        val rebuilt = LinkedHashMap<String, String>()
        map.forEach { (k, v) ->
            val key = normalizeUrl(k)
            if (key.isEmpty()) return@forEach
            val normalized = runCatching { buildAuthorizationHeader(v) }.getOrNull()
            if (normalized != null) rebuilt[key] = normalized
        }
        synchronized(stateLock) {
            authByUrl = rebuilt
            val prev = state
            val next = authByUrl[prev.url]
            state = if (next != prev.authHeader) {
                prev.copy(authHeader = next, ready = false, sessionId = "", epoch = prev.epoch + 1)
            } else {
                prev.copy(authHeader = next)
            }
        }
    }

    fun resetPendingState() {
        updateState { prev ->
            prev.copy(
                ready = false,
                sessionId = "",
                epoch = prev.epoch + 1,
                protocolVersion = DEFAULT_PROTOCOL_VERSION
            )
        }
    }

    private suspend fun post(
        payload: JsonObject,
        extraHeaders: Map<String, String> = emptyMap(),
        timeoutMs: Long = 15_000,
        includeProtocolHeader: Boolean = true
    ): JsonElement? {
        // 在任何挂起（DNS 解析）之前一次性捕获不可变会话快照：后续全程只用 snap，
        // 即使 DNS 期间用户切换设备/改令牌，也不会把新设备 Token 发给旧地址。
        val snap = state
        val target = snap.url.ifBlank { throw BridgeException("未填写桥接地址", "NO_URL") }
        // Devices live on the LAN, so local addresses stay allowed; cloud metadata endpoints and
        // hostnames that resolve to them do not. IP literals skip DNS, so this is cheap per call.
        // 带 Authorization 令牌访问公网地址时必须走 https，避免 Bearer 令牌在明文链路上泄露；
        // 局域网/本机地址仍允许 http（手机端 MCP Server 默认就是 http://192.168.x.x）。
        val check = com.autojs6.studio.security.UrlSecurity.validateEndpointUrlResolved(
            target,
            allowLocal = true,
            requireHttpsForPublic = snap.authHeader != null
        )
        if (!check.valid) throw BridgeException(check.reason ?: "桥接地址无效", "INVALID_URL")
        val headers = buildMap {
            put("Accept", "application/json, text/event-stream")
            put("Content-Type", "application/json")
            if (includeProtocolHeader) put("MCP-Protocol-Version", snap.protocolVersion)
            snap.authHeader?.let { put("Authorization", it) }
            if (snap.sessionId.isNotEmpty()) put("mcp-session-id", snap.sessionId)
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
            // M-RACE: 使用发送前捕获的 snap.epoch（而不是发送时再读全局值）判断响应是否
            // 仍属于同一会话，避免并发切设备时旧响应写回新会话。
            val epochAtSend = snap.epoch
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
                    "系统拦截了明文 HTTP 连接（${redactUrl(target)}）。这是 App 的网络安全配置问题，不是手机或网络的问题：" +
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
            "无法解析 MCP 响应（原文前 160 字符：${redactErrorText(text, 160)}）",
            "BAD_RESPONSE"
        )
    }

    /**
     * 发送 MCP 单向通知（如 `notifications/initialized`）。
     * 服务端常返回 202/204 空响应体，因此不走 `post()` 的非空 JSON 校验，且保留 `CancellationException`。
     */
    private suspend fun postNotification(payload: JsonObject, timeoutMs: Long = 5_000) {
        val snap = state
        val target = snap.url.ifBlank { return }
        val check = com.autojs6.studio.security.UrlSecurity.validateEndpointUrlResolved(
            target,
            allowLocal = true,
            requireHttpsForPublic = snap.authHeader != null
        )
        if (!check.valid) return
        val headers = buildMap {
            put("Accept", "application/json, text/event-stream")
            put("Content-Type", "application/json")
            put("MCP-Protocol-Version", snap.protocolVersion)
            snap.authHeader?.let { put("Authorization", it) }
            if (snap.sessionId.isNotEmpty()) put("mcp-session-id", snap.sessionId)
        }
        val epochAtSend = snap.epoch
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
                if (response.status.value in 200..299 && epochAtSend == state.epoch) {
                    response.headers["mcp-session-id"]?.let { newId ->
                        updateState { if (it.epoch == epochAtSend) it.copy(sessionId = newId) else it }
                    }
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
            if (epochAtSend < 0L || epochAtSend == state.epoch) {
                updateState { prev ->
                    if (epochAtSend < 0L || prev.epoch == epochAtSend) prev.copy(ready = false, sessionId = "") else prev
                }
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
            if (epochAtSend < 0L || epochAtSend == state.epoch) {
                updateState { prev ->
                    if (epochAtSend < 0L || prev.epoch == epochAtSend) prev.copy(sessionId = newSessionId) else prev
                }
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
            throw BridgeException(
                "$label 连接中断或读取失败（${redactUrl(target)}）：${redactErrorText(e.message ?: e::class.simpleName.orEmpty(), 200)}",
                "NETWORK"
            )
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
        throw BridgeException("返回内容不是 JSON：${redactErrorText(text, 120)}", "BAD_RESPONSE")
    }

    /**
     * 地址进界面/日志前的脱敏。
     *
     * 原来只认 `?token=`/`?key=` 这几个键名，`access_token`、`api_key`、`sign`、`sig`、`ticket`
     * 全部漏抹；而同一项目的 [Redaction] 早就覆盖了它们。两套规则各写一份的结果就是
     * "导出脱敏干净、报错文案漏令牌"。这里直接复用 Redaction，userinfo 单独先抹掉
     * （`http://user:口令@host` 这种 Ktor 会原样写进异常消息）。
     */
    private fun redactUrl(raw: String): String {
        val noUserInfo = raw.replace(URL_USERINFO_RE, "://***@")
        return redactErrorText(noUserInfo, 400)
    }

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

    // detail 来自 Ktor 的异常消息，形如 `Connect timeout has expired [url=http://host/mcp?token=…]`：
    // 只对 target 脱敏、把 detail 原样拼进来，等于把令牌写进 toast 和设备日志。
    private fun networkMessage(target: String, detail: String): String =
        "连不上 ${redactUrl(target)}：${redactErrorText(detail, 300)}。检查：①$label 的 MCP Server 是否在运行（屏幕别锁、加到后台白名单）；" +
            "②IP 是否变了；③网络是否可达（同一 Wi-Fi / 桥接代理）。"

    internal suspend fun rpc(method: String, params: JsonObject?, timeoutMs: Long = 15_000): JsonElement {
        // 在发送前记录会话代数：若请求拿到 404 时另一个并发请求已完成重握手，epoch 会前移，
        // 此时不要再握手一次（第二次 initialize 会使第一次的 session 失效）。
        val sentEpoch = state.epoch
        return try {
            rpcOnce(method, params, timeoutMs)
        } catch (e: BridgeException) {
            if (e.code != "SESSION_EXPIRED") throw e
            mutex.withLock {
                val invalidated = synchronized(stateLock) {
                    if (state.epoch == sentEpoch) {
                        val prev = state
                        state = prev.copy(ready = false, sessionId = "", epoch = prev.epoch + 1)
                        true
                    } else false
                }
                if (invalidated) {
                    // 先作废旧会话代数，再重新握手（在 stateLock 外执行，避免持锁跨挂起）；
                    // 否则同一会话的其它在途响应仍可能在 initialize 前后把过期 session 写回来。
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
        val marker = if (state.sessionId.isNotEmpty()) mapOf("x-a6-had-session" to "1") else emptyMap()
        val response = post(payload, extraHeaders = marker, timeoutMs = timeoutMs)
            ?: throw BridgeException("空响应", "EMPTY_RESPONSE")
        val obj = response as? JsonObject
            ?: throw BridgeException("MCP 响应不是 JSON 对象：${redactErrorText(response.toString(), 120)}", "BAD_RESPONSE")
        // M10: a progress notification or a server request read off the SSE stream is not
        // our answer. Say so instead of treating a missing `result` as success.
        val respId = (obj["id"] as? JsonPrimitive)?.contentOrNullSafe()
        if (respId != null && respId != id.toString()) {
            throw BridgeException("MCP 响应 id 不匹配（期望 $id，收到 $respId）", "BAD_RESPONSE")
        }
        if (respId == null && obj["result"] == null && obj["error"] == null) {
            throw BridgeException("收到的是服务端通知而不是结果：${redactErrorText((obj["method"] ?: obj.toString()).toString(), 80)}", "BAD_RESPONSE")
        }
        (obj["error"] as? JsonObject)?.let { err ->
            throw classifyRpcError(err, label)
        }
        return obj["result"] ?: JsonPrimitive("")
    }

    suspend fun initialize(): JsonElement = mutex.withLock { initializeLocked() }

    /** Body of [initialize]; the caller must hold [mutex]. */
    private suspend fun initializeLocked(): JsonElement {
        // 握手开始前捕获会话快照与 epoch：若握手期间地址/令牌被切换，旧握手结果绝不能再
        // 把新会话标成 ready 或写回旧协议版本。
        val initState = state
        val initEpoch = initState.epoch
        val payload = buildJsonObject {
            put("jsonrpc", "2.0")
            put("id", nextSeq())
            put("method", "initialize")
            put("params", buildJsonObject {
                put("protocolVersion", initState.protocolVersion)
                put("capabilities", buildJsonObject { })
                put("clientInfo", buildJsonObject {
                    put("name", "AutoJs6 Studio")
                    put("version", "1.0.0")
                })
            })
        }
        // initialize 本身用 body 里的 protocolVersion 协商，不带 MCP-Protocol-Version 头
        val startEpoch = state.epoch
        val startUrl = state.url
        val res = post(payload, includeProtocolHeader = false) ?: throw BridgeException(
            "initialize 无响应：$label 没有返回可解析的内容（url=${redactUrl(initState.url)}，session=${if (initState.sessionId.isEmpty()) "-" else "***"}）。" +
                "常见原因：MCP 服务的局域网访问未开启，或服务刚重启还没就绪。",
            "EMPTY_RESPONSE"
        )
        // 握手期间 setUrl 切了设备：本次响应属于旧地址，不能把 ready/协议版本写到新连接上
        if (state.epoch != startEpoch || state.url != startUrl) {
            throw BridgeException("连接地址在初始化期间已变更，请重试", "STALE_INIT")
        }
        val obj = res.requireObject("initialize")
        (obj["error"] as? JsonObject)?.let { err ->
            throw classifyRpcError(err, label)
        }
        val result = obj["result"]
        // 服务端可能降级/升级到它支持的版本；只有形如 YYYY-MM-DD 的值才可信
        val negotiated = ((result as? JsonObject)?.get("protocolVersion") as? JsonPrimitive)?.contentOrNull
        if (state.epoch != initEpoch) {
            throw BridgeException("连接在握手期间发生变化，请重试", "SESSION_CHANGED")
        }
        if (!negotiated.isNullOrBlank() && PROTOCOL_VERSION_RE.matches(negotiated)) {
            updateState { if (it.epoch == initEpoch) it.copy(protocolVersion = negotiated) else it }
        }
        postNotification(buildJsonObject {
            put("jsonrpc", "2.0")
            put("method", "notifications/initialized")
            put("params", buildJsonObject { })
        })
        if (state.epoch != initEpoch) {
            throw BridgeException("连接在握手期间发生变化，请重试", "SESSION_CHANGED")
        }
        // 标记一次成功握手，供 404 并发重试去重
        updateState { if (it.epoch == initEpoch) it.copy(ready = true, epoch = it.epoch + 1) else it }
        // `post` returns the whole JSON-RPC envelope ({"id":…,"result":…}), so unwrap `result`.
        return result ?: JsonPrimitive("")
    }

    /**
     * Two coroutines starting at once (audit + picker) both saw `!ready` and each sent
     * `initialize`; the second reply overwrote `sessionId` and the first session's next request
     * was rejected by the device. Re-check inside the lock so the handshake happens once.
     */
    internal suspend fun ensureReady() {
        if (state.ready) return
        mutex.withLock { if (!state.ready) initializeLocked() }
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
        // disabled group, missing accessibility, bad argument). Prefer structuredContent.
        if (isError) throw classifyStructuredToolError(name, text, structured)
        return McpToolResult(text = text, content = contents, isError = false, structuredContent = structured)
    }

    suspend fun listTools(timeoutMs: Long = 15_000, cursor: String? = null): JsonElement {
        ensureReady()
        return rpc("tools/list", buildJsonObject {
            if (!cursor.isNullOrBlank()) put("cursor", cursor)
        }, timeoutMs)
    }

    // ---- convenience wrappers used by the UI --------------------------------

    /**
     * 「测试连接」：握手（若还没握手）+ 一次 `device_ping`，返回往返毫秒数。
     *
     * 这里**不能**无条件 `resetPendingState()`：它会清掉 mcp-session-id 并前移 epoch，
     * 于是正在跑的真机脚本会话被作废（第二次 initialize 会让第一次的 session 失效，见 M10），
     * 下一次调用拿 404 再重试。与 setUrl 里修过的是同一类问题——只是测连通性，不该杀掉会话。
     */
    suspend fun ping(): Long {
        val t0 = nowMillis()
        ensureReady()
        callTool("device_ping")
        return nowMillis() - t0
    }

    /**
     * `device_info` returns a nested schema (measured on AutoJs6 6.8.0 + MCP plugin 1.3.1):
     * `build.{brand,model,sdkInt,release}`, `host.{packageName,versionName,versionCode}`,
     * `accessibility.operational`, `battery.percent`, `plugins.families[].plugins[]`.
     * Older plugin builds returned a flat map, so both shapes are accepted.
     */
    /** `device_info` 解析已拆至 [parseDeviceInfoResponse]，保持传输核心简洁。 */
    suspend fun deviceInfo(timeoutMs: Long = 15_000): DeviceInfo =
        parseDeviceInfoResponse(this, callTool("device_info", timeoutMs = timeoutMs).text)

    // ---- 脚本与设备应用（实现见 McpScriptOps.kt） ----------------------------
    suspend fun runScript(source: String, name: String): String = runScriptImpl(source, name)

    suspend fun scriptRun(source: String, name: String, args: JsonObject?, waitForCompletion: Boolean = false): String =
        scriptRunImpl(source, name, args, waitForCompletion)

    suspend fun scriptStop(executionId: Long): String =
        callTool("script_stop", buildJsonObject { put("executionId", executionId) }, 5_000).text

    suspend fun consoleTail(lines: Int): String =
        callTool("console_tail", buildJsonObject { put("lines", lines) }).text

    suspend fun stopAllScripts(): String = callTool("script_stop_all").text

    /** 直接启动已安装应用（包名来自 app_list，不需要用户输入）。 */
    suspend fun launchApp(pkg: String): String =
        callTool("app_launch", buildJsonObject { put("packageName", pkg) }, timeoutMs = 20_000).text

    /** 列出已安装应用（包名 + 应用名）。 */
    suspend fun listApps(): List<Pair<String, String>> = listAppsImpl()

    suspend fun shellExec(cmd: String): String = callTool("shell_exec", buildJsonObject { put("cmd", cmd) }).text

    /** 运行手机 AutoJs6 工作区已有脚本文件（script_run_file）。 */
    suspend fun scriptRunFile(path: String, timeoutMs: Long = 70_000): String = scriptRunFileImpl(path, timeoutMs)

    // ---- UI / 截屏 / 手势 / 视觉（实现见 McpUiOps.kt） -----------------------
    suspend fun uiDumpJson(
        maxNodes: Int = 400,
        maxDepth: Int = 32,
        timeoutMs: Long = 15_000,
        visibleOnly: Boolean = true,
        window: String = "active"
    ): JsonObject = uiDumpJsonImpl(maxNodes, maxDepth, timeoutMs, visibleOnly, window)

    suspend fun uiDumpSupplemented(
        maxNodes: Int = 400,
        maxDepth: Int = 32,
        timeoutMs: Long = 15_000,
        visibleOnly: Boolean = true,
        window: String = "active"
    ): JsonObject = uiDumpSupplementedImpl(maxNodes, maxDepth, timeoutMs, visibleOnly, window)

    suspend fun uiFind(selector: JsonObject, limit: Int = 20, timeoutMs: Long = 15_000): UiFindResult =
        uiFindImpl(selector, limit, timeoutMs)

    suspend fun explainSelector(selector: JsonObject): String =
        callTool("ui_explain_selector", buildJsonObject { put("selector", selector) }).text

    suspend fun currentWindow(timeoutMs: Long = 15_000): WindowInfo = currentWindowImpl(timeoutMs)

    suspend fun screenCapture(maxWidth: Int = 1080, quality: Int = 70, annotate: Boolean = false): ScreenCapture =
        screenCaptureImpl(maxWidth, quality, annotate)

    suspend fun uiClick(
        selector: JsonObject? = null,
        x: Int? = null,
        y: Int? = null,
        timeoutMs: Long = 15_000,
        nodeRef: String? = null,
        snapshotId: String? = null
    ): McpToolResult = uiClickImpl(selector, x, y, timeoutMs, nodeRef, snapshotId)

    suspend fun uiClickByText(value: String, timeoutMs: Long = 15_000): McpToolResult =
        uiClick(buildJsonObject { put("text", value) }, timeoutMs = timeoutMs)

    suspend fun uiClickByDesc(value: String, timeoutMs: Long = 15_000): McpToolResult =
        uiClick(buildJsonObject { put("desc", value) }, timeoutMs = timeoutMs)

    suspend fun uiPressKey(key: String, timeoutMs: Long = 10_000): McpToolResult =
        callTool("ui_press_key", buildJsonObject { put("key", key) }, timeoutMs)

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

    suspend fun uiSwipe(
        x1: Int, y1: Int, x2: Int, y2: Int,
        durationMs: Int = 300,
        timeoutMs: Long = 10_000
    ): McpToolResult = callTool("ui_swipe", buildJsonObject {
        put("x1", x1); put("y1", y1)
        put("x2", x2); put("y2", y2)
        put("durationMs", durationMs.coerceIn(1, 10_000))
    }, timeoutMs)

    suspend fun recentTaskTitles(limit: Int = 20): List<String> = recentTaskTitlesImpl(limit)

    suspend fun clickRecentTask(title: String): McpToolResult =
        uiClick(buildJsonObject { put("desc", title) }, timeoutMs = 8_000)

    suspend fun scrollPageVertically(scrollDown: Boolean, timeoutMs: Long = 15_000): McpToolResult =
        scrollPageVerticallyImpl(scrollDown, timeoutMs)

    suspend fun screenSize(): ScreenSize = screenSizeImpl()

    suspend fun ensureAccessibility(timeoutMs: Long = 15_000): McpToolResult =
        callTool("device_ensure_accessibility", buildJsonObject { }, timeoutMs)

    suspend fun yoloDetect(model: String = "models/yolo11n", confidence: Double = 0.25, timeoutMs: Long = 35_000): JsonObject =
        yoloDetectImpl(model, confidence, timeoutMs)

    // ---- 工作区文件与 MCP 资源（实现见 McpFileOps.kt） -----------------------
    suspend fun filesRead(path: String): String? = filesReadImpl(path)

    suspend fun filesListPage(
        path: String = "",
        recursive: Boolean = false,
        maxEntries: Int = 2000,
        timeoutMs: Long = 15_000
    ): DeviceFilesListPage = filesListPageImpl(path, recursive, maxEntries, timeoutMs)

    suspend fun filesWrite(path: String, content: String, overwrite: Boolean = true, timeoutMs: Long = 15_000): String =
        filesWriteImpl(path, content, overwrite, timeoutMs)

    suspend fun listResources(timeoutMs: Long = 12_000, cursor: String? = null): List<McpResourceItem> =
        listResourcesImpl(timeoutMs, cursor)

    suspend fun listResourceTemplates(timeoutMs: Long = 12_000, cursor: String? = null): List<McpResourceItem> =
        listResourceTemplatesImpl(timeoutMs, cursor)

    suspend fun readResource(uri: String, timeoutMs: Long = 15_000): String = readResourceImpl(uri, timeoutMs)
}

/** 错误分类见 [classifyStructuredToolError]（已迁入 McpProtocolSupport.kt）。 */

private fun JsonPrimitive.contentOrNullSafe(): String? = contentOrNull

internal fun JsonElement.requireObject(what: String): JsonObject =
    this as? JsonObject ?: throw BridgeException("MCP $what 返回类型异常（期望对象）", "BAD_RESPONSE")

// selectorJson / parseNodes / SseAccumulator 与大脚本分片切分逻辑已拆至 McpChunkingAndSse.kt。
