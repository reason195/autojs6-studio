package com.autojs6.studio.bridge

import com.autojs6.studio.security.RedactionOptions
import com.autojs6.studio.security.UrlSecurity
import io.ktor.client.HttpClient
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * ProxyPin 抓包 MCP 桥接客户端（G-1 / G-2 / G-5 修复版）。
 * 所有抓取到的流量在返回给 UI 或大模型之前，均强制经过网关脱敏，
 * 且连接地址在真正发出请求前经 [UrlSecurity.validateEndpointUrlResolved] 进行 DNS 解析后 SSRF 校验。
 *
 * 工具名与参数对齐 ProxyPin 1.4 官方 MCP 文档：list_flows / get_flow_detail 等；
 * `list_http_flows` 仅作为老版本兼容回退保留。
 */
class ProxyPinBridge(
    http: HttpClient,
    autojsClient: McpClient? = null
) {
    val mcp = McpClient(http, label = "ProxyPin")
    val gateway = DualMcpGateway(
        http = http,
        // 不能回落到 ProxyPin 的 mcp：AUTOJS6 调用会对它 setUrl，把 ProxyPin 的地址和会话换掉
        autojsClient = autojsClient ?: McpClient(http),
        proxypinClient = mcp
    )

    companion object {
        /** `get_flow_detail` 的正文预览字节数；与服务端上限（64KB）留出余量。 */
        const val DETAIL_PREVIEW_BYTES = 20_000

        /**
         * ProxyPin 专用脱敏选项：正文要够长才能提取请求参数，
         * 数组/深度沿用网关放宽后的值，避免抓包列表被腰斩。
         */
        val PAYLOAD_REDACTION = RedactionOptions(
            maxStringLength = 32_000,
            maxArrayLength = 500,
            maxDepth = 16
        )
    }

    private var configuredUrl: String = ""
    private var configuredToken: String = ""
    private var configuredAllowLocal: Boolean = true

    fun configure(rawUrl: String, token: String = "", allowLocal: Boolean = true) {
        val check = UrlSecurity.validateEndpointUrl(rawUrl, allowLocal = allowLocal, requireHttpsForPublic = token.isNotBlank())
        if (!check.valid || check.normalizedUrl == null) {
            throw BridgeException(check.reason ?: "ProxyPin MCP 地址无效", "INVALID_URL")
        }
        // 先校验令牌再落状态，避免非法控制字符抛异常后残留半提交的 URL/Token
        val desiredHeader = McpClient.buildAuthorizationHeader(token)
        configuredUrl = check.normalizedUrl
        configuredToken = token
        configuredAllowLocal = allowLocal
        if (check.normalizedUrl != mcp.currentUrl) {
            mcp.setUrl(check.normalizedUrl)
        }
        if (desiredHeader != mcp.currentAuthHeader()) {
            mcp.setAuth(token)
        }
    }

    /** G-1：在发出任何 HTTP 请求前执行 DNS 解析后 SSRF 校验。 */
    private suspend fun ensureResolvedSafe() {
        val target = configuredUrl.ifBlank { mcp.currentUrl }
        val check = UrlSecurity.validateEndpointUrlResolved(
            target,
            allowLocal = configuredAllowLocal,
            requireHttpsForPublic = configuredToken.isNotBlank()
        )
        if (!check.valid || check.normalizedUrl == null) {
            throw BridgeException(check.reason ?: "ProxyPin MCP 地址被安全策略拦截", "INVALID_URL")
        }
    }

    suspend fun listTools(timeoutMs: Long = 15_000): JsonElement {
        ensureResolvedSafe()
        return mcp.listTools(timeoutMs)
    }

    /**
     * 读取 ProxyPin 运行状态。状态用于解释抓包为空的原因，不携带抓包正文，
     * 但仍通过统一网关以复用 URL/DNS 校验、鉴权与响应错误映射。
     */
    suspend fun getProxyStatus(): McpGatewayResponse = gateway.call(
        CallMcpGatewayOptions(
            serverId = McpServerId.PROXYPIN,
            endpointUrl = configuredUrl,
            method = "tools/call",
            toolName = "get_proxy_status",
            args = buildJsonObject { },
            allowLocal = configuredAllowLocal,
            authToken = configuredToken
        )
    )

    /**
     * 读取抓包列表。参数与官方 `list_flows` 对齐：
     * [host]、[method]、[statusCode]、[keyword]（URL 关键字）、[sinceMs]、[offset] 分页、
     * [historyId]（读取已保存的历史会话）。
     */
    suspend fun listHttpFlows(
        domain: String = "",
        method: String = "",
        statusCode: Int? = null,
        keyword: String = "",
        limit: Int = 20,
        offset: Int = 0,
        sinceMs: Long? = null,
        historyId: Long? = null
    ): McpGatewayResponse {
        val safeLimit = limit.coerceIn(1, 100)
        val modernArgs = buildJsonObject {
            put("limit", safeLimit)
            if (offset > 0) put("offset", offset)
            if (domain.isNotBlank()) put("host", domain.trim())
            if (method.isNotBlank()) put("method", method.trim())
            if (statusCode != null) { put("status_from", statusCode); put("status_to", statusCode) }
            if (keyword.isNotBlank()) put("keyword", keyword.trim())
            if (sinceMs != null && sinceMs > 0) put("since_ms", sinceMs)
            if (historyId != null) put("history_id", historyId)
        }
        val modern = gateway.call(
            CallMcpGatewayOptions(
                serverId = McpServerId.PROXYPIN,
                endpointUrl = configuredUrl,
                method = "tools/call",
                toolName = "list_flows",
                args = modernArgs,
                allowLocal = configuredAllowLocal,
                authToken = configuredToken,
                redactionOptions = PAYLOAD_REDACTION
            )
        )
        if (modern.ok || !DualMcpGateway.isToolNotFoundMessage(modern.errorKind, modern.errorMessage)) return modern
        // 老版本 ProxyPin 只有 list_http_flows；参数名也不同（domain/statusCode）。
        val legacyArgs = buildJsonObject {
            if (domain.isNotBlank()) put("domain", domain.trim())
            if (method.isNotBlank()) put("method", method.trim())
            if (statusCode != null) put("statusCode", statusCode)
            put("limit", safeLimit)
        }
        return gateway.call(
            CallMcpGatewayOptions(
                serverId = McpServerId.PROXYPIN,
                endpointUrl = configuredUrl,
                method = "tools/call",
                toolName = "list_http_flows",
                args = legacyArgs,
                allowLocal = configuredAllowLocal,
                authToken = configuredToken,
                redactionOptions = PAYLOAD_REDACTION
            )
        )
    }

    /** 读取单条抓包详情；[historyId] 非空时从历史会话读取。 */
    suspend fun getFlowDetail(
        flowId: String,
        historyId: Long? = null
    ): McpGatewayResponse {
        fun opts(idKey: String) = CallMcpGatewayOptions(
            serverId = McpServerId.PROXYPIN,
            endpointUrl = configuredUrl,
            method = "tools/call",
            toolName = "get_flow_detail",
            // ProxyPin 1.4 用 id；preview_bytes 要够大才能拿到请求体做参数提取
            args = buildJsonObject {
                put(idKey, flowId)
                put("preview_bytes", DETAIL_PREVIEW_BYTES)
                if (historyId != null) put("history_id", historyId)
            },
            allowLocal = configuredAllowLocal,
            authToken = configuredToken,
            redactionOptions = PAYLOAD_REDACTION
        )
        val first = gateway.call(opts("id"))
        // 只有旧版服务端「不认 id、要 flowId」时才回退一次；401/超时/SSRF 重试只会让失败更慢。
        if (!shouldRetryWithFlowId(first)) return first
        val second = gateway.call(opts("flowId"))
        return if (second.ok) second else first
    }

    /** 读取已保存的 ProxyPin 抓包历史会话列表（`list_histories`）。 */
    suspend fun listHistories(): McpGatewayResponse = gateway.call(
        CallMcpGatewayOptions(
            serverId = McpServerId.PROXYPIN,
            endpointUrl = configuredUrl,
            method = "tools/call",
            toolName = "list_histories",
            args = buildJsonObject { },
            allowLocal = configuredAllowLocal,
            authToken = configuredToken,
            redactionOptions = PAYLOAD_REDACTION
        )
    )

    /**
     * 按请求/响应体全文搜索抓包（ProxyPin 1.4 `search_flows`）：
     * [side] 可选 `"both"` / `"request"` / `"response"`。
     */
    suspend fun searchFlows(
        keyword: String,
        side: String = "both",
        limit: Int = 20,
        historyId: Long? = null
    ): McpGatewayResponse {
        val safeSide = side.lowercase().takeIf { it in setOf("both", "request", "response") } ?: "both"
        val args = buildJsonObject {
            put("keyword", keyword.trim())
            put("side", safeSide)
            put("limit", limit.coerceIn(1, 100))
            if (historyId != null) put("history_id", historyId)
        }
        return gateway.call(
            CallMcpGatewayOptions(
                serverId = McpServerId.PROXYPIN,
                endpointUrl = configuredUrl,
                method = "tools/call",
                toolName = "search_flows",
                args = args,
                allowLocal = configuredAllowLocal,
                authToken = configuredToken,
                redactionOptions = PAYLOAD_REDACTION
            )
        )
    }

    /** 导出单条抓包为可执行 cURL（ProxyPin `export_flow_curl`，强制开启脱敏）。 */
    suspend fun exportFlowCurl(
        flowId: String,
        historyId: Long? = null
    ): McpGatewayResponse = gateway.call(
        CallMcpGatewayOptions(
            serverId = McpServerId.PROXYPIN,
            endpointUrl = configuredUrl,
            method = "tools/call",
            toolName = "export_flow_curl",
            args = buildJsonObject {
                put("id", flowId)
                put("redact", true)
                if (historyId != null) put("history_id", historyId)
            },
            allowLocal = configuredAllowLocal,
            authToken = configuredToken,
            redactionOptions = PAYLOAD_REDACTION
        )
    )

    /** 在 ProxyPin 侧重放单条已抓请求以验证接口可用性（`replay_flow`）。 */
    suspend fun replayFlow(
        flowId: String,
        historyId: Long? = null
    ): McpGatewayResponse = gateway.call(
        CallMcpGatewayOptions(
            serverId = McpServerId.PROXYPIN,
            endpointUrl = configuredUrl,
            method = "tools/call",
            toolName = "replay_flow",
            args = buildJsonObject {
                put("id", flowId)
                if (historyId != null) put("history_id", historyId)
            },
            allowLocal = configuredAllowLocal,
            authToken = configuredToken,
            redactionOptions = PAYLOAD_REDACTION
        )
    )

    /** 读取 HTTPS 解密开关与黑白名单（`get_ssl_proxying_list`），用于诊断为何抓不到 HTTPS 正文。 */
    suspend fun getSslProxyingList(): McpGatewayResponse = gateway.call(
        CallMcpGatewayOptions(
            serverId = McpServerId.PROXYPIN,
            endpointUrl = configuredUrl,
            method = "tools/call",
            toolName = "get_ssl_proxying_list",
            args = buildJsonObject { },
            allowLocal = configuredAllowLocal,
            authToken = configuredToken
        )
    )

    internal fun shouldRetryWithFlowId(resp: McpGatewayResponse): Boolean {
        if (resp.ok) return false
        if (resp.errorKind == McpErrorKind.TIMEOUT_ERROR ||
            resp.errorKind == McpErrorKind.SSRF_BLOCKED ||
            resp.errorKind == McpErrorKind.TRANSPORT_ERROR
        ) return false
        val message = resp.errorMessage.orEmpty().lowercase()
        if (message.contains("缺少参数")) return true
        // 只认「参数名不被接受」这类错误；业务 404（Flow not found）不应再发第二次请求。
        val argumentError = message.contains("missing required") ||
            message.contains("unknown argument") ||
            message.contains("unexpected argument") ||
            message.contains("invalid argument")
        return argumentError ||
            (message.contains("flowid") &&
                (message.contains("missing") || message.contains("required") || message.contains("unknown") || message.contains("invalid")))
    }
}
