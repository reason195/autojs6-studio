package com.autojs6.studio.bridge

import com.autojs6.studio.platform.nowMillis
import com.autojs6.studio.security.Redaction
import com.autojs6.studio.security.RedactionOptions
import com.autojs6.studio.security.RedactionReport
import com.autojs6.studio.security.RedactionStats
import com.autojs6.studio.security.UrlSecurity
import io.ktor.client.HttpClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put

enum class McpServerId(val id: String, val label: String) {
    AUTOJS6("autojs6", "AutoJs6 设备 MCP"),
    PROXYPIN("proxypin", "ProxyPin 抓包 MCP")
}

enum class McpTransport(val id: String, val label: String) {
    HTTP_JSONRPC("http-jsonrpc", "HTTP JSON-RPC（真机/实时服务）")
}

enum class McpErrorKind(val id: String) {
    TRANSPORT_ERROR("transport_error"),
    PROTOCOL_ERROR("protocol_error"),
    TOOL_EXECUTION_ERROR("tool_execution_error"),
    TIMEOUT_ERROR("timeout_error"),
    SSRF_BLOCKED("ssrf_blocked")
}

data class McpGatewayResponse(
    val ok: Boolean,
    val degraded: Boolean,
    val serverId: McpServerId,
    val method: String,
    val latencyMs: Long,
    val errorKind: McpErrorKind? = null,
    val errorMessage: String? = null,
    val data: JsonElement = JsonNull,
    val redactionReport: RedactionReport? = null
) {
    val redactionStats: RedactionStats? get() = redactionReport?.stats
}

data class CallMcpGatewayOptions(
    val serverId: McpServerId,
    val transport: McpTransport = McpTransport.HTTP_JSONRPC,
    val endpointUrl: String = "",
    val method: String = "tools/call",
    val toolName: String = "",
    val args: JsonObject = buildJsonObject { },
    val timeoutMs: Long = 10_000L,
    val optional: Boolean = false,
    val allowLocal: Boolean = true,
    val authToken: String = "",
    /** 覆盖本次调用的脱敏选项；ProxyPin 正文预览需要比默认 4KB 更长的字符串上限。 */
    val redactionOptions: RedactionOptions? = null
)

/**
 * 双 MCP JSON-RPC 2.0 统一网关（G-1~G-7 修复版）。
 *
 * - G-1：HTTP 路径强制调用 [UrlSecurity.validateEndpointUrlResolved] 进行 DNS 解析后 SSRF 校验；
 * - G-2：不重置已就绪且地址/令牌未变化的 [McpClient] 会话；
 * - G-3：[mapBridgeErrorCode] 完整对齐 [McpClient] 实际抛出的错误码；
 * - G-4/G-5：仅在「工具不存在」（[isToolNotFoundError]）时执行真机协议降级或工具名回退，且全程传递 `timeoutMs`；
 * - G-7：移除未脱敏的 `rawPreviewForAudit` 字段。
 */
class DualMcpGateway(
    http: HttpClient,
    val autojsClient: McpClient = McpClient(http, label = "手机 AutoJs6"),
    val proxypinClient: McpClient = McpClient(http, label = "ProxyPin")
) {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val httpClient = http

    /**
     * 按「服务端 + 端点 + 令牌」缓存独立客户端，避免并发调用不同端点时对同一个
     * [McpClient] 来回 setUrl 造成地址/令牌/会话错配。注入的客户端在首次匹配时复用，
     * 以保留调用方已建立的握手会话。
     */
    private val clientPoolMutex = Mutex()
    private val clientPool = mutableMapOf<String, McpClient>()

    companion object {
        /**
         * G-3：将 [McpClient] 与 [ProxyPinBridge] 抛出的 [BridgeException.code] 映射为网关错误分类。
         */
        internal fun mapBridgeErrorCode(code: String): McpErrorKind = when (code) {
            "TIMEOUT" -> McpErrorKind.TIMEOUT_ERROR
            "INVALID_URL",
            "BLOCKED_URL" -> McpErrorKind.SSRF_BLOCKED
            "BAD_RESPONSE",
            "EMPTY_BODY",
            "EMPTY_RESPONSE",
            "RPC_ERROR",
            "INVALID_ARGUMENTS",
            "RESPONSE_TOO_LARGE",
            "INVALID_TOKEN" -> McpErrorKind.PROTOCOL_ERROR
            "TOOL_ERROR",
            "RATE_LIMITED",
            "PAIRING_REQUIRED",
            "NODE_REF_STALE",
            "HOST_ERROR",
            "NO_IMAGE",
            "UNAUTHORIZED" -> McpErrorKind.TOOL_EXECUTION_ERROR
            "TOOL_DISABLED",
            "A11Y_SERVICE_NOT_RUNNING",
            "ACTION_FAILED" -> McpErrorKind.TOOL_EXECUTION_ERROR
            "NETWORK",
            "CLEARTEXT_BLOCKED",
            "NO_URL",
            "SESSION_EXPIRED",
            "SESSION_CHANGED",
            "BAD_ENDPOINT",
            "HTTP_ERROR" -> McpErrorKind.TRANSPORT_ERROR
            else -> McpErrorKind.TRANSPORT_ERROR
        }

        /**
         * G-4 / G-5：仅当服务端明确返回「工具不存在 / Method not found」时才判定为可降级。
         */
        internal fun isToolNotFoundError(e: BridgeException): Boolean {
            if (e.code != "RPC_ERROR" && e.code != "TOOL_ERROR") return false
            return isToolNotFoundText(e.message)
        }

        internal fun isToolNotFoundMessage(kind: McpErrorKind?, message: String?): Boolean {
            if (kind != McpErrorKind.PROTOCOL_ERROR && kind != McpErrorKind.TOOL_EXECUTION_ERROR) return false
            return isToolNotFoundText(message)
        }

        // AutoJs6 MCP 插件对未知工具的真实回包是 `Tool xxx not found`，故单独匹配该词序
        private val TOOL_NOT_FOUND = Regex(
            "-32601|method not found|tool not found|unknown tool|unknown method|未知工具|工具不存在|no such tool|tool\\s+[a-z0-9_]+\\s+not\\s+found"
        )

        private fun isToolNotFoundText(raw: String?): Boolean {
            val msg = raw.orEmpty().lowercase()
            if (msg.isEmpty()) return false
            // 只认「方法/工具不存在」。不能用裸的 "not found"：TOOL_ERROR 里的
            // "node not found" / "flow not found" / "element not found" 是业务失败，不该触发降级重试。
            return TOOL_NOT_FOUND.containsMatchIn(msg)
        }

        fun finalizeMcpRpcResponse(
            serverId: McpServerId,
            method: String,
            latencyMs: Long,
            optional: Boolean,
            rawPayload: JsonElement,
            redactionOptions: RedactionOptions? = null
        ): McpGatewayResponse {
            // 之前用默认脱敏选项（maxArrayLength=20）会把 tools/list 的 45 个工具截成 20 个，
            // files_list / ui_dump 这类数组结果也会被腰斩。这里放宽数组/深度，只保留键名与正则脱敏。
            val report = Redaction.redactTrafficPayload(
                rawPayload,
                redactionOptions ?: RedactionOptions(
                    // 默认只放宽数组/深度；正文长度由调用方按需覆盖（ProxyPin 详情要 20KB 预览）。
                    maxStringLength = 4000,
                    maxArrayLength = 500,
                    maxDepth = 16
                )
            )
            return McpGatewayResponse(
                ok = true,
                degraded = false,
                serverId = serverId,
                method = method,
                latencyMs = latencyMs,
                data = report.redactedPayload,
                redactionReport = report
            )
        }
    }

    private suspend fun selectClient(
        opts: CallMcpGatewayOptions,
        targetUrl: String,
        desiredAuthHeader: String?
    ): McpClient {
        val injected = if (opts.serverId == McpServerId.AUTOJS6) autojsClient else proxypinClient
        // 用完整令牌 header 作为 key（而不是 hashCode），避免哈希碰撞时两台不同令牌的设备共用 client。
        val key = opts.serverId.id + "|" + targetUrl + "|" + (desiredAuthHeader ?: "")
        return clientPoolMutex.withLock {
            clientPool[key] ?: run {
                val reusable = (injected.currentUrl.isBlank() || injected.currentUrl == targetUrl) &&
                    clientPool.values.none { it === injected }
                val client = if (reusable) injected else McpClient(httpClient, label = injected.label)
                clientPool[key] = client
                client
            }
        }
    }

    suspend fun call(opts: CallMcpGatewayOptions): McpGatewayResponse {
        val startedAt = nowMillis()
        // 长耗时工具（如大脚本运行）允许传递最长 5 分钟超时，不再硬截断到 30 秒。
        val timeoutMs = opts.timeoutMs.coerceIn(300L, 300_000L)

        // 先校验 Token 控制字符
        val desiredAuthHeader = try {
            McpClient.buildAuthorizationHeader(opts.authToken)
        } catch (e: BridgeException) {
            return McpGatewayResponse(
                ok = false,
                degraded = opts.optional,
                serverId = opts.serverId,
                method = opts.method,
                latencyMs = nowMillis() - startedAt,
                errorKind = mapBridgeErrorCode(e.code),
                errorMessage = e.message
            )
        }

        val defaultClient = if (opts.serverId == McpServerId.AUTOJS6) autojsClient else proxypinClient
        val targetUrl = opts.endpointUrl.ifBlank { defaultClient.currentUrl }

        // G-1：HTTP JSON-RPC 模式强制调用 DNS 解析后 SSRF 校验
        val urlCheck = UrlSecurity.validateEndpointUrlResolved(targetUrl, allowLocal = opts.allowLocal)
        if (!urlCheck.valid || urlCheck.normalizedUrl == null) {
            return McpGatewayResponse(
                ok = false,
                degraded = opts.optional,
                serverId = opts.serverId,
                method = opts.method,
                latencyMs = nowMillis() - startedAt,
                errorKind = McpErrorKind.SSRF_BLOCKED,
                errorMessage = urlCheck.reason ?: "URL 安全策略拦截"
            )
        }

        // 每次调用使用按端点隔离的客户端，避免并发调用互相改地址/令牌。
        val client = selectClient(opts, urlCheck.normalizedUrl, desiredAuthHeader)
        // G-2：仅当地址或非空令牌真正发生变化时才更新 client，绝不重置正在运行中的已有会话
        if (urlCheck.normalizedUrl != client.currentUrl) {
            client.setUrl(urlCheck.normalizedUrl)
        }
        // 空令牌也要撤销上一次的 Authorization：只比较规范化后的 header，
        // 地址不变但用户清空令牌时，旧的 Bearer（可能是上一台设备的）必须被清掉。
        if (desiredAuthHeader != client.currentAuthHeader()) {
            client.setAuth(opts.authToken)
        }

        return try {
            val payload: JsonElement = when (opts.method) {
                "tools/list" -> client.listTools(timeoutMs, (opts.args["cursor"] as? JsonPrimitive)?.contentOrNull)
                "tools/call" -> callRemoteToolWithAdapter(client, opts, timeoutMs)
                else -> return McpGatewayResponse(
                    ok = false,
                    degraded = opts.optional,
                    serverId = opts.serverId,
                    method = opts.method,
                    latencyMs = nowMillis() - startedAt,
                    errorKind = McpErrorKind.PROTOCOL_ERROR,
                    errorMessage = "Unsupported JSON-RPC method: ${opts.method}"
                )
            }
            finalizeMcpRpcResponse(
                serverId = opts.serverId,
                method = opts.method,
                latencyMs = nowMillis() - startedAt,
                optional = opts.optional,
                rawPayload = payload,
                redactionOptions = opts.redactionOptions
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: BridgeException) {
            McpGatewayResponse(
                ok = false,
                degraded = opts.optional,
                serverId = opts.serverId,
                method = opts.method,
                latencyMs = nowMillis() - startedAt,
                errorKind = mapBridgeErrorCode(e.code),
                errorMessage = e.message
            )
        } catch (e: Exception) {
            McpGatewayResponse(
                ok = false,
                degraded = opts.optional,
                serverId = opts.serverId,
                method = opts.method,
                latencyMs = nowMillis() - startedAt,
                errorKind = McpErrorKind.TRANSPORT_ERROR,
                errorMessage = e.message ?: "MCP 网络传输异常"
            )
        }
    }

    /**
     * G-4：调用远端 MCP 工具。仅当远端明确返回「工具不存在」时才降级到 AutoJs6 插件的
     * `device_info` + `ui_current_window` + `ui_dump` 组合查询，且所有降级调用均传递 [timeoutMs]。
     */
    private suspend fun callRemoteToolWithAdapter(
        client: McpClient,
        opts: CallMcpGatewayOptions,
        timeoutMs: Long
    ): JsonElement {
        if (opts.serverId == McpServerId.AUTOJS6 && opts.toolName == "get_device_state") {
            val direct = try {
                client.callTool("get_device_state", opts.args, timeoutMs)
            } catch (e: CancellationException) {
                throw e
            } catch (e: BridgeException) {
                if (!isToolNotFoundError(e)) throw e
                null
            }
            if (direct != null) {
                return parseTextToJsonOrPrimitive(direct.text)
            }
            val info = client.deviceInfo(timeoutMs)
            val win = try {
                client.currentWindow(timeoutMs)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
            val dump = try {
                client.uiDumpJson(maxNodes = 250, maxDepth = 24, timeoutMs = timeoutMs)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
            val visibleTexts = extractVisibleActionTexts(dump)
            return buildJsonObject {
                put("deviceModel", "${info.label} (Android ${info.androidRelease})")
                put("accessibilityReady", info.accessibilityReady)
                put("currentPackage", win?.packageName.orEmpty())
                put("currentActivity", win?.activityName.orEmpty())
                put("visibleActionTexts", buildJsonArray { visibleTexts.forEach { add(JsonPrimitive(it)) } })
            }
        }

        if (opts.serverId == McpServerId.AUTOJS6 && opts.toolName == "capture_ui_tree") {
            val maxNodes = (opts.args["maxNodes"] as? JsonPrimitive)?.intOrNull ?: 250
            return try {
                val res = client.callTool("capture_ui_tree", opts.args, timeoutMs)
                parseTextToJsonOrPrimitive(res.text)
            } catch (e: CancellationException) {
                throw e
            } catch (e: BridgeException) {
                if (!isToolNotFoundError(e)) throw e
                client.uiDumpJson(maxNodes = maxNodes, timeoutMs = timeoutMs)
            }
        }

        val res = client.callTool(opts.toolName, opts.args, timeoutMs)
        return parseTextToJsonOrPrimitive(res.text)
    }

    /**
     * 仅提取 `clickable == true` 且可见（`visibleToUser != false`）的节点文案（长度 ≤ 24），最多 50 条，
     * 避免将页面中普通不可点展示文本（如用户名/静态说明）混入动作候选列表。
     */
    internal fun extractVisibleActionTexts(dump: JsonObject?): List<String> {
        if (dump == null) return emptyList()
        val found = linkedSetOf<String>()
        fun walk(el: JsonElement?) {
            if (found.size >= 50) return
            when (el) {
                is JsonObject -> {
                    val clickable = (el["clickable"] as? JsonPrimitive)?.booleanOrNull == true
                    val visible = (el["visibleToUser"] as? JsonPrimitive)?.booleanOrNull != false
                    if (clickable && visible) {
                        val t = (el["text"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
                        val d = (el["desc"] as? JsonPrimitive)?.contentOrNull?.trim()
                            ?: (el["contentDescription"] as? JsonPrimitive)?.contentOrNull?.trim()
                            .orEmpty()
                        if (t.isNotEmpty() && t.length <= 24 && found.size < 50) found += t
                        if (d.isNotEmpty() && d.length <= 24 && found.size < 50) found += d
                    }
                    el.values.forEach(::walk)
                }
                is JsonArray -> el.forEach(::walk)
                else -> Unit
            }
        }
        walk(dump)
        return found.toList()
    }

    private fun parseTextToJsonOrPrimitive(text: String): JsonElement =
        runCatching { json.parseToJsonElement(text) }.getOrElse {
            buildJsonObject { put("rawText", JsonPrimitive(text)) }
        }
}
