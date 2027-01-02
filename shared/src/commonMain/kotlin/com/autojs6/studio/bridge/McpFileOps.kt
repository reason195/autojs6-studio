package com.autojs6.studio.bridge

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/** 工作区文件读写（含大文件分片传输）与 MCP 资源读取实现。 */
internal suspend fun McpClient.filesReadImpl(path: String): String? {
    val r = callTool("files_read", buildJsonObject {
        put("path", path)
        put("encoding", "utf-8")
    }, timeoutMs = 12_000)
    val o = runCatching { json.parseToJsonElement(r.text).jsonObject }.getOrNull()
    return o?.get("content")?.jsonPrimitive?.contentOrNull ?: r.text
}

internal suspend fun McpClient.filesListPageImpl(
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
    val truncated = (root["truncated"] as? JsonPrimitive)?.contentOrNull?.toBoolean() ?: false
    val arr = (root["entries"] as? JsonArray) ?: (root["files"] as? JsonArray)
        ?: return DeviceFilesListPage(emptyList(), truncated = truncated)
    val entries = arr.mapNotNull { el ->
        val o = el as? JsonObject ?: return@mapNotNull null
        val p = (o["path"] as? JsonPrimitive)?.contentOrNull
            ?: (o["name"] as? JsonPrimitive)?.contentOrNull.orEmpty()
        if (p.isBlank()) return@mapNotNull null
        val name = (o["name"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
            ?: p.substringAfterLast('/')
        val isDir = (o["isDirectory"] as? JsonPrimitive)?.contentOrNull == "true" ||
            (o["isDir"] as? JsonPrimitive)?.contentOrNull == "true" ||
            (o["type"] as? JsonPrimitive)?.contentOrNull == "directory"
        val size = (o["size"] as? JsonPrimitive)?.contentOrNull?.toLongOrNull() ?: 0L
        DeviceScriptEntry(name = name, path = p, isDir = isDir, size = size)
    }
    return DeviceFilesListPage(entries = entries, truncated = truncated)
}

internal suspend fun McpClient.filesWriteImpl(
    path: String,
    content: String,
    overwrite: Boolean = true,
    timeoutMs: Long = 15_000
): String {
    val clean = validateWorkspaceRelPath(path)
    if (estimateJsonStringBytes(content) > BRIDGE_SAFE_CHUNK_BYTES) {
        return filesWriteChunkedImpl(clean, content, overwrite = overwrite, timeoutMs = timeoutMs)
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
        filesWriteChunkedImpl(clean, content, overwrite = overwrite, timeoutMs = timeoutMs, chunkLimitBytes = BRIDGE_FALLBACK_CHUNK_BYTES)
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
internal suspend fun McpClient.filesWriteChunkedImpl(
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
    val token = "c_${kotlin.math.abs(cleanPath.hashCode())}_${content.length}_${chunks.size}_" +
        kotlin.random.Random.nextLong().toString(16).removePrefix("-")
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

internal suspend fun McpClient.listResourcesImpl(timeoutMs: Long = 12_000, cursor: String? = null): List<McpResourceItem> {
    ensureReady()
    val res = rpc("resources/list", buildJsonObject {
        if (!cursor.isNullOrBlank()) put("cursor", cursor)
    }, timeoutMs).requireObject("resources/list")
    val arr = res["resources"] as? JsonArray ?: return emptyList()
    return arr.mapNotNull { el ->
        val o = el as? JsonObject ?: return@mapNotNull null
        val uri = (o["uri"] as? JsonPrimitive)?.contentOrNull.orEmpty()
        if (uri.isBlank()) return@mapNotNull null
        McpResourceItem(
            uri = uri,
            name = (o["name"] as? JsonPrimitive)?.contentOrNull.orEmpty().ifBlank { uri },
            description = (o["description"] as? JsonPrimitive)?.contentOrNull.orEmpty(),
            mimeType = (o["mimeType"] as? JsonPrimitive)?.contentOrNull.orEmpty()
        )
    }
}

internal suspend fun McpClient.listResourceTemplatesImpl(timeoutMs: Long = 12_000, cursor: String? = null): List<McpResourceItem> {
    ensureReady()
    val res = rpc("resources/templates/list", buildJsonObject {
        if (!cursor.isNullOrBlank()) put("cursor", cursor)
    }, timeoutMs).requireObject("resources/templates/list")
    val arr = res["resourceTemplates"] as? JsonArray ?: return emptyList()
    return arr.mapNotNull { el ->
        val o = el as? JsonObject ?: return@mapNotNull null
        val uri = (o["uriTemplate"] as? JsonPrimitive)?.contentOrNull.orEmpty()
        if (uri.isBlank()) return@mapNotNull null
        McpResourceItem(
            uri = uri,
            name = (o["name"] as? JsonPrimitive)?.contentOrNull.orEmpty().ifBlank { uri },
            description = (o["description"] as? JsonPrimitive)?.contentOrNull.orEmpty(),
            mimeType = (o["mimeType"] as? JsonPrimitive)?.contentOrNull.orEmpty()
        )
    }
}

internal suspend fun McpClient.readResourceImpl(uri: String, timeoutMs: Long = 15_000): String {
    val cleanUri = uri.trim()
    if (cleanUri.isEmpty()) throw BridgeException("资源 URI 不能为空", "INVALID_ARGUMENTS")
    ensureReady()
    val res = rpc("resources/read", buildJsonObject { put("uri", cleanUri) }, timeoutMs).requireObject("resources/read")
    val contents = res["contents"] as? JsonArray ?: return ""
    return contents.mapNotNull { el ->
        (el as? JsonObject)?.get("text")?.let { (it as? JsonPrimitive)?.contentOrNull }
    }.joinToString("\n\n")
}
