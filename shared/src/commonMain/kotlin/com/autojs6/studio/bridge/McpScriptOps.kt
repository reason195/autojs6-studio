package com.autojs6.studio.bridge

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put

/** 脚本执行、控制台与应用管理相关 MCP RPC 实现。 */
internal suspend fun McpClient.runScriptImpl(source: String, name: String): String {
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

internal suspend fun McpClient.scriptRunImpl(
    source: String,
    name: String,
    args: JsonObject?,
    waitForCompletion: Boolean = false
): String {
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

private suspend fun McpClient.runOversizedScriptViaFile(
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
    filesWriteChunkedImpl(relPath, source, overwrite = true, timeoutMs = 20_000, chunkLimitBytes = chunkLimitBytes)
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

internal suspend fun McpClient.listAppsImpl(): List<Pair<String, String>> {
    val r = callTool("app_list", buildJsonObject { }, timeoutMs = 20_000)
    val root = runCatching { json.parseToJsonElement(r.text).jsonObject }.getOrNull() ?: return emptyList()
    val arr = root["apps"] as? JsonArray ?: return emptyList()
    return arr.mapNotNull { el ->
        val o = el as? JsonObject ?: return@mapNotNull null
        val pkg = (o["packageName"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
        if (pkg.isEmpty()) null else pkg to (o["appName"] as? JsonPrimitive)?.contentOrNull.orEmpty()
    }
}

internal suspend fun McpClient.scriptRunFileImpl(path: String, timeoutMs: Long = 70_000): String {
    val toolTimeout = (timeoutMs - 5_000L).coerceIn(5_000L, 300_000L)
    return callTool("script_run_file", buildJsonObject {
        put("path", path)
        put("captureConsole", true)
        put("timeoutMs", toolTimeout)
    }, timeoutMs).text
}
