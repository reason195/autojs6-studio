package com.autojs6.studio.bridge

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/** UI 控件树、截屏、手势与视觉检测相关 MCP RPC 实现。 */
internal suspend fun McpClient.uiDumpJsonImpl(
    maxNodes: Int = 400,
    maxDepth: Int = 32,
    timeoutMs: Long = 15_000,
    visibleOnly: Boolean = true,
    window: String = "active"
): JsonObject {
    val safeNodes = maxNodes.coerceIn(1, 400)
    val safeDepth = maxDepth.coerceIn(1, 32)
    val safeWindow = if (window == "all") "all" else "active"
    val r = callTool("ui_dump", buildJsonObject {
        put("format", "json")
        put("maxNodes", safeNodes)
        put("maxDepth", safeDepth)
        put("visibleOnly", visibleOnly)
        if (safeWindow != "active") put("window", safeWindow)
    }, timeoutMs = timeoutMs)
    return r.structuredContent
        ?: runCatching { json.parseToJsonElement(r.text) }.getOrNull()?.requireObject("ui_dump")
        ?: throw BridgeException("ui_dump 返回内容不是合法 JSON", "BAD_RESPONSE")
}

internal suspend fun McpClient.uiDumpSupplementedImpl(
    maxNodes: Int = 400,
    maxDepth: Int = 32,
    timeoutMs: Long = 15_000,
    visibleOnly: Boolean = true,
    window: String = "active"
): JsonObject {
    val base = uiDumpJsonImpl(maxNodes = maxNodes, maxDepth = maxDepth, timeoutMs = timeoutMs, visibleOnly = visibleOnly, window = window)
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

internal suspend fun McpClient.uiFindImpl(
    selector: JsonObject,
    limit: Int = 20,
    timeoutMs: Long = 15_000
): UiFindResult {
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
        truncated = (o["truncated"] as? JsonPrimitive)?.contentOrNull?.toBoolean() ?: false,
        nodesJson = o["nodes"]?.toString() ?: "[]"
    )
}

internal suspend fun McpClient.currentWindowImpl(timeoutMs: Long = 15_000): WindowInfo {
    val r = callTool("ui_current_window", timeoutMs = timeoutMs)
    val o = r.structuredContent
        ?: runCatching { json.parseToJsonElement(r.text).jsonObject }.getOrNull()
        ?: return WindowInfo()
    return WindowInfo(
        packageName = (o["packageName"] as? JsonPrimitive)?.contentOrNull
            ?: (o["package"] as? JsonPrimitive)?.contentOrNull.orEmpty(),
        activityName = (o["activityName"] as? JsonPrimitive)?.contentOrNull
            ?: (o["activity"] as? JsonPrimitive)?.contentOrNull.orEmpty()
    )
}

internal suspend fun McpClient.screenCaptureImpl(
    maxWidth: Int = 1080,
    quality: Int = 70,
    annotate: Boolean = false
): ScreenCapture {
    ensureReady()
    val result = rpc("tools/call", buildJsonObject {
        put("name", "screen_capture")
        put("arguments", buildJsonObject {
            put("format", "jpeg")
            put("quality", quality)
            put("maxWidth", maxWidth)
            if (annotate) put("annotate", true)
        })
    }, timeoutMs = 20_000).requireObject("screen_capture")

    val contents = result["content"] as? JsonArray ?: JsonArray(emptyList())
    val structured = result["structuredContent"] as? JsonObject
    val textPart = contents.mapNotNull { (it as? JsonObject)?.get("text")?.jsonPrimitive?.contentOrNull }.joinToString("\n")
    val shotIsError = (result["isError"] as? JsonPrimitive)?.content?.toBoolean() ?: false
    if (shotIsError || textPart.contains("RATE_LIMITED") || textPart.contains("PAIRING_REQUIRED")) {
        throw classifyStructuredToolError("screen_capture", textPart, structured)
    }
    val image = contents.firstOrNull { (it as? JsonObject)?.get("type")?.jsonPrimitive?.content == "image" } as? JsonObject
    val data = image?.get("data")?.jsonPrimitive?.contentOrNull
        ?: (image?.get("resource") as? JsonObject)?.get("blob")?.jsonPrimitive?.contentOrNull
        ?: throw BridgeException("screen_capture 没有返回图像（手机上可能未授予截屏权限）", "NO_IMAGE")
    val mime = image?.get("mimeType")?.jsonPrimitive?.contentOrNull ?: "image/jpeg"
    return ScreenCapture(base64 = data, mimeType = mime, metaJson = textPart)
}

internal suspend fun McpClient.uiClickImpl(
    selector: JsonObject? = null,
    x: Int? = null,
    y: Int? = null,
    timeoutMs: Long = 15_000,
    nodeRef: String? = null,
    snapshotId: String? = null
): McpToolResult = callTool(
    "ui_click",
    buildJsonObject {
        if (!nodeRef.isNullOrBlank()) {
            put("nodeRef", nodeRef)
            if (!snapshotId.isNullOrBlank()) put("snapshotId", snapshotId)
        } else if (selector != null) {
            put("selector", selector)
        } else if (x != null && y != null) {
            put("x", x)
            put("y", y)
        }
    },
    timeoutMs
)

internal suspend fun McpClient.recentTaskTitlesImpl(limit: Int = 20): List<String> {
    val r = uiFind(buildJsonObject { put("id", McpClient.RECENT_TASK_TITLE_VIEW_ID) }, limit = limit)
    if (r.count == 0 || r.nodesJson == "[]") return emptyList()
    val nodes = runCatching { json.parseToJsonElement(r.nodesJson).jsonArray }.getOrNull() ?: return emptyList()
    return nodes.mapNotNull { n ->
        (n as? JsonObject)?.get("text")?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
    }
}

internal suspend fun McpClient.scrollPageVerticallyImpl(scrollDown: Boolean, timeoutMs: Long = 15_000): McpToolResult {
    val size = screenSize()
    val w = if (size.usable) size.width else 1080
    val h = if (size.usable) size.height else 2400
    val x = w / 2
    val top = (h * 0.42).toInt()
    val bottom = (h * 0.64).toInt()
    return if (scrollDown) {
        uiSwipe(x, bottom, x, top, durationMs = 620, timeoutMs = timeoutMs)
    } else {
        uiSwipe(x, top, x, bottom, durationMs = 620, timeoutMs = timeoutMs)
    }
}

internal suspend fun McpClient.screenSizeImpl(): ScreenSize {
    val r = callTool("screen_state", buildJsonObject { }, 6_000)
    val o = runCatching { json.parseToJsonElement(r.text).jsonObject }.getOrNull() ?: return ScreenSize()
    return ScreenSize(
        width = o["width"]?.jsonPrimitive?.intOrNull ?: 0,
        height = o["height"]?.jsonPrimitive?.intOrNull ?: 0
    )
}

internal suspend fun McpClient.yoloDetectImpl(
    model: String = "models/yolo11n",
    confidence: Double = 0.25,
    timeoutMs: Long = 35_000
): JsonObject {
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
