package com.autojs6.studio.bridge

import com.autojs6.studio.model.LayoutNode
import com.autojs6.studio.security.Redaction
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

private val MCP_SUPPORT_JSON = Json { ignoreUnknownKeys = true; isLenient = true }
private val RETRY_AFTER_MS_SUPPORT_RE = Regex("""retryAfterMs\s*[":=]+\s*(\d+)""")
private val CONSENT_COOLDOWN_RE = Regex("""(?:screen capture|media[_\s-]?projection|consent).*?(?:denied|unanswered|cooldown|60\s*s)""", RegexOption.IGNORE_CASE)
private val TOOL_GROUP_HINT_RE = Regex("""switched off by the (\w+) group|enable the (\w+) group""", RegexOption.IGNORE_CASE)
private val COMPACT_HEADER_WIN_RE = Regex("""window:\s*([^\s/]+)/([^\s]+)""")
private val COMPACT_HEADER_SNAP_RE = Regex("""\bsnapshot(?:Id)?=([^\s]+)""")
private val COMPACT_DUMP_LINE_RE = Regex("""^(\s*)(#n\d+)\s+(\S+)(.*)$""")
private val COMPACT_TEXT_RE = Regex("""(?<!=)"((?:\\.|[^"\\])*)"(?=\s|$)""")
private val COMPACT_DESC_RE = Regex("""\bdesc="((?:\\.|[^"\\])*)"""")
private val COMPACT_ID_RE = Regex("""\bid=(\S+)""")
private val COMPACT_BOUNDS_RE = Regex("""\[(-?\d+),(-?\d+)\]\[(-?\d+),(-?\d+)\]""")
private val COMPACT_CENTER_RE = Regex("""\bc=\((-?\d+),(-?\d+)\)""")

private fun redactSupportText(text: String, max: Int = 260): String =
    runCatching { Redaction.redactTextPatterns(text, maxStringLength = max).text.take(max) }
        .getOrDefault(text.take(max))

/**
 * 分类 JSON-RPC 顶层 `error` 对象。
 *
 * AutoJs6 MCP Server v1.4.0 的 `PairingInterceptor` 把 `PAIRING_REQUIRED` / `PAIRING_DENIED`
 * 直接作为 JSON-RPC 顶层 error 返回（带 `data.code`、`data.fingerprint`、`data.expiresAt` / `data.retryAt`），
 * 尤其是开启「局域网免令牌配对」后，除 `initialize` 外的首次请求都会走这里。
 */
internal fun classifyRpcError(err: JsonObject, label: String): BridgeException {
    val msg = (err["message"] as? JsonPrimitive)?.contentOrNull ?: err.toString()
    val data = err["data"] as? JsonObject
    val dataCode = (data?.get("code") as? JsonPrimitive)?.contentOrNull.orEmpty()
    val safeMsg = redactSupportText(msg)
    return when {
        dataCode == "PAIRING_REQUIRED" || msg.contains("PAIRING_REQUIRED") -> {
            val fp = (data?.get("fingerprint") as? JsonPrimitive)?.contentOrNull.orEmpty()
            val fpNote = if (fp.isNotBlank()) "（配对码：$fp）" else ""
            BridgeException(
                "$label 等待配对确认$fpNote：请在手机上点「允许」（约 60 秒内；若未弹窗，打开 AutoJs6 → 插件 → MCP Server 设置页即可看到待确认请求），然后重试。",
                "PAIRING_REQUIRED"
            )
        }
        dataCode == "PAIRING_DENIED" || msg.contains("PAIRING_DENIED") -> {
            val reason = (data?.get("reason") as? JsonPrimitive)?.contentOrNull.orEmpty()
            val reasonNote = if (reason.isNotBlank()) "（原因：$reason）" else ""
            BridgeException(
                "$label 配对请求被拒绝或已过期$reasonNote，请稍后重试并在手机上点「允许」。",
                "PAIRING_DENIED"
            )
        }
        else -> BridgeException(safeMsg, "RPC_ERROR")
    }
}

/**
 * 分类 `tools/call` 的 `isError = true` 失败结果。
 *
 * 优先消费 AutoJs6 MCP Server v1.4.0 `ToolFailure.toJson()` 返回的 `structuredContent`
 * (`code` / `message` / `hint` / `retryAfterMs` / `module` / `method`)，完整覆盖 13 类 `ToolErrorCodes`。
 */
internal fun classifyStructuredToolError(
    tool: String,
    text: String,
    structured: JsonObject? = null
): BridgeException {
    val parsedTextJson = if (structured == null) {
        runCatching { MCP_SUPPORT_JSON.parseToJsonElement(text) as? JsonObject }.getOrNull()
    } else null
    val meta = structured ?: parsedTextJson

    val rawCode = (meta?.get("code") as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
    val rawMsg = (meta?.get("message") as? JsonPrimitive)?.contentOrNull?.trim().orEmpty().ifBlank { text }
    val rawHint = (meta?.get("hint") as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
    val retry = (meta?.get("retryAfterMs") as? JsonPrimitive)?.longOrNull
        ?: RETRY_AFTER_MS_SUPPORT_RE.find(text)?.groupValues?.get(1)?.toLongOrNull()
        ?: 0L
    val safeMsg = redactSupportText(rawMsg)
    val safeHint = if (rawHint.isNotBlank()) redactSupportText(rawHint, 180) else ""
    fun withHint(base: String): String = if (safeHint.isNotBlank()) "$base（提示：$safeHint）" else base

    val resolvedCode = when {
        rawCode.isNotEmpty() -> rawCode
        text.contains("PAIRING_REQUIRED") -> "PAIRING_REQUIRED"
        text.contains("PAIRING_DENIED") -> "PAIRING_DENIED"
        text.contains("TOOL_DISABLED") -> "TOOL_DISABLED"
        text.contains("PLUGIN_UNAVAILABLE") -> "PLUGIN_UNAVAILABLE"
        text.contains("HOST_UNAVAILABLE") -> "HOST_UNAVAILABLE"
        text.contains("A11Y_SERVICE_NOT_RUNNING") -> "A11Y_SERVICE_NOT_RUNNING"
        text.contains("NODE_REF_STALE") -> "NODE_REF_STALE"
        text.contains("NODE_NOT_FOUND") -> "NODE_NOT_FOUND"
        text.contains("ACTION_FAILED") -> "ACTION_FAILED"
        text.contains("CAPABILITY_DENIED") -> "CAPABILITY_DENIED"
        text.contains("LIMIT_EXCEEDED") -> "LIMIT_EXCEEDED"
        text.contains("RATE_LIMITED") -> "RATE_LIMITED"
        text.contains("INVALID_ARGUMENTS") -> "INVALID_ARGUMENTS"
        text.contains("TIMEOUT") -> "TIMEOUT"
        text.contains("HOST_ERROR") -> "HOST_ERROR"
        else -> "TOOL_ERROR"
    }

    return when (resolvedCode) {
        "PAIRING_REQUIRED" -> BridgeException(
            "手机等待配对确认：请在手机上点「允许」（约 60 秒内；若未弹窗请打开 MCP Server 设置页），然后重试。$safeMsg",
            "PAIRING_REQUIRED"
        )
        "PAIRING_DENIED" -> BridgeException(
            "手机拒绝了配对请求或已超时，请稍后重试并在手机上点「允许」。$safeMsg",
            "PAIRING_DENIED"
        )
        "TOOL_DISABLED" -> {
            val groupMatch = TOOL_GROUP_HINT_RE.find(rawMsg)
            val group = groupMatch?.groupValues?.drop(1)?.firstOrNull { it.isNotBlank() }.orEmpty()
            val groupTip = when (group) {
                "ui_gesture" -> "请在手机 AutoJs6 → MCP Server 设置 → 工具权限中开启「手势 / 坐标（ui_gesture）」分组，或改用控件选择器操作"
                "shell" -> "请在手机 AutoJs6 → MCP Server 设置 → 工具权限中开启「Shell 命令（shell）」分组"
                "files_delete" -> "请在手机 AutoJs6 → MCP Server 设置 → 工具权限中开启「文件删除（files_delete）」分组"
                "" -> "请在手机 AutoJs6 → MCP Server 设置 → 工具权限中开启对应工具分组"
                else -> "请在手机 AutoJs6 → MCP Server 设置 → 工具权限中开启「$group」分组"
            }
            BridgeException("工具 $tool 未启用：$groupTip。", "TOOL_DISABLED")
        }
        "A11Y_SERVICE_NOT_RUNNING" -> BridgeException(
            "手机 AutoJs6 无障碍服务未运行：请点「开启无障碍」自动尝试拉起，或在系统「无障碍」设置中手动开启（Android 13+ 需先在应用信息页允许受限设置）。",
            "A11Y_SERVICE_NOT_RUNNING"
        )
        "PLUGIN_UNAVAILABLE" -> BridgeException(
            withHint("所需 AutoJs6 插件未安装、已停用或版本不兼容：$safeMsg"),
            "PLUGIN_UNAVAILABLE"
        )
        "HOST_UNAVAILABLE" -> BridgeException(
            "MCP 服务在线，但 AutoJs6 宿主未连接：请在手机打开 AutoJs6 并重新开启抽屉里的「MCP 服务器」开关。",
            "HOST_UNAVAILABLE"
        )
        "NODE_REF_STALE" -> BridgeException(
            "节点引用已失效（界面已刷新或窗口已切换）：请重新读取界面树后再操作。",
            "NODE_REF_STALE"
        )
        "NODE_NOT_FOUND" -> BridgeException(
            withHint("当前界面未找到匹配控件：$safeMsg"),
            "NODE_NOT_FOUND"
        )
        "ACTION_FAILED" -> BridgeException(
            withHint("目标节点或系统拒绝了该操作：$safeMsg"),
            "ACTION_FAILED"
        )
        "CAPABILITY_DENIED" -> BridgeException(
            withHint("AutoJs6 宿主权限或插件授权不足，已拒绝调用 $tool：$safeMsg"),
            "CAPABILITY_DENIED"
        )
        "LIMIT_EXCEEDED" -> BridgeException(
            withHint("请求或结果超出设备预算限制（LIMIT_EXCEEDED）：$safeMsg"),
            "LIMIT_EXCEEDED"
        )
        "RATE_LIMITED" -> {
            val isScreenQuota = tool == "screen_capture" ||
                rawMsg.contains("screenshot", ignoreCase = true) ||
                rawMsg.contains("30 per", ignoreCase = true)
            val waitText = if (retry > 0) "，约 ${(retry + 999) / 1000} 秒后可重试" else ""
            val prefix = if (isScreenQuota) {
                "截屏/屏幕识别触发限流（设备侧每分钟 30 次共享配额）"
            } else {
                "MCP 调用频率过快触发限流（设备侧每秒 20 次上限）"
            }
            BridgeException("$prefix$waitText", "RATE_LIMITED", retry)
        }
        "INVALID_ARGUMENTS" -> BridgeException(
            "$tool 参数被设备拒绝：$safeMsg",
            "INVALID_ARGUMENTS"
        )
        "TIMEOUT" -> BridgeException(
            withHint("$tool 执行超时：$safeMsg"),
            "TIMEOUT"
        )
        "HOST_ERROR" -> {
            if (CONSENT_COOLDOWN_RE.containsMatchIn(rawMsg)) {
                BridgeException(
                    "手机截屏授权被拒绝或未应答，当前会话 60 秒内处于冷却期：建议开启 AutoJs6 无障碍服务（Android 11+ 免授权截屏），或 60 秒后重试。",
                    "SCREEN_CONSENT_COOLDOWN",
                    60_000L
                )
            } else {
                BridgeException(withHint("$tool 宿主执行失败：$safeMsg"), "HOST_ERROR")
            }
        }
        else -> BridgeException(withHint(safeMsg.ifBlank { "$tool 返回错误" }), "TOOL_ERROR")
    }
}

/** `script_run` / `script_run_file` 的结构化执行结果（对齐 MCP Server `ScriptRunTool.shape`）。 */
data class ScriptRunOutcome(
    val executionId: Long? = null,
    val name: String = "",
    val status: String = "finished",
    val durationMs: Long = 0L,
    val exceptionMessage: String? = null,
    val exceptionLine: Int? = null,
    val consoleEntries: List<ConsoleTailEntry> = emptyList(),
    val hint: String = "",
    val rawText: String = ""
) {
    val isError: Boolean get() = status == "error"
    val isRunning: Boolean get() = status == "running"
    val isFinished: Boolean get() = status == "finished"

    /**
     * 供日志展示/AI 排错使用的运行摘要：优先合并控制台条目并附上异常消息；
     * 当服务端返回纯文本时 consoleEntries 为空，回退到 rawText，绝不把输出吞成空串。
     */
    val logSummary: String get() {
        val entriesLog = consoleEntries.joinToString("\n") { it.message }
        val exc = exceptionMessage?.takeIf { it.isNotBlank() }
        return buildString {
            if (entriesLog.isNotBlank()) append(entriesLog)
            if (exc != null) {
                if (isNotEmpty()) append('\n')
                append(exc)
            }
            if (isEmpty() && rawText.isNotBlank()) append(rawText)
        }
    }
}

/** 单条真机控制台日志（对齐 `console_tail` 与 `script_run.console`）。 */
data class ConsoleTailEntry(
    val id: Long? = null,
    val level: String = "info",
    val message: String = "",
    val timestamp: Long = 0L
)

/** `console_tail` 的游标分页结果（对齐 MCP Server `ScriptTools.shapeTail`）。 */
data class ConsoleTailPage(
    val entries: List<ConsoleTailEntry> = emptyList(),
    val nextSinceId: Long? = null,
    val latestId: Long? = null,
    val truncated: Boolean = false,
    val evicted: Boolean = false
)

/** `script_list` 返回的运行中脚本条目（对齐 MCP Server `ScriptTools.shapeList`）。 */
data class RunningScriptEntry(
    val executionId: Long,
    val name: String = "",
    val engine: String = "",
    val path: String = "",
    val state: String = "",
    val uptimeMs: Long = 0L
)

/** 紧凑文本格式 `ui_dump` 的解析结果（对齐 MCP Server `UiTools.dump(format="text")`）。 */
data class CompactDumpNode(
    val ref: String,
    val depth: Int,
    val shortClass: String,
    val text: String = "",
    val desc: String = "",
    val id: String = "",
    val clickable: Boolean = false,
    val longClickable: Boolean = false,
    val editable: Boolean = false,
    val scrollable: Boolean = false,
    val enabled: Boolean = true,
    val visible: Boolean = true,
    val left: Int = 0,
    val top: Int = 0,
    val right: Int = 0,
    val bottom: Int = 0,
    val centerX: Int = 0,
    val centerY: Int = 0
)

data class CompactDumpResult(
    val snapshotId: String,
    val text: String,
    val packageName: String = "",
    val activityName: String = "",
    val truncated: Boolean = false,
    val nodes: List<CompactDumpNode> = emptyList()
)

private fun parseConsoleEntriesArray(arr: JsonArray?): List<ConsoleTailEntry> {
    if (arr == null) return emptyList()
    return arr.mapNotNull { el ->
        val o = el as? JsonObject
        if (o == null) {
            val txt = (el as? JsonPrimitive)?.contentOrNull ?: el.toString()
            return@mapNotNull ConsoleTailEntry(level = "info", message = txt)
        }
        val level = (o["level"] as? JsonPrimitive)?.contentOrNull?.lowercase()?.ifBlank { "info" } ?: "info"
        val msg = (o["message"] as? JsonPrimitive)?.contentOrNull
            ?: (o["msg"] as? JsonPrimitive)?.contentOrNull
            ?: (o["text"] as? JsonPrimitive)?.contentOrNull
            ?: o.toString()
        val id = (o["id"] as? JsonPrimitive)?.longOrNull
        val ts = (o["timestamp"] as? JsonPrimitive)?.longOrNull
            ?: (o["time"] as? JsonPrimitive)?.longOrNull
            ?: 0L
        ConsoleTailEntry(id = id, level = level, message = msg, timestamp = ts)
    }
}

fun parseScriptRunOutcome(raw: String, structured: JsonObject? = null): ScriptRunOutcome {
    val root = structured
        ?: runCatching { MCP_SUPPORT_JSON.parseToJsonElement(raw).jsonObject }.getOrNull()
        ?: return ScriptRunOutcome(rawText = raw)
    val execId = (root["executionId"] as? JsonPrimitive)?.longOrNull
        ?: (root["id"] as? JsonPrimitive)?.longOrNull
    val status = (root["status"] as? JsonPrimitive)?.contentOrNull?.lowercase()?.ifBlank { "finished" } ?: "finished"
    val duration = (root["durationMs"] as? JsonPrimitive)?.longOrNull ?: 0L
    val name = (root["name"] as? JsonPrimitive)?.contentOrNull.orEmpty()
    val hint = (root["hint"] as? JsonPrimitive)?.contentOrNull.orEmpty()
    val excObj = root["exception"] as? JsonObject
    val excMsg = (excObj?.get("message") as? JsonPrimitive)?.contentOrNull
        ?: (root["error"] as? JsonPrimitive)?.contentOrNull
    val excLine = (excObj?.get("line") as? JsonPrimitive)?.intOrNull
    val consoleArr = (root["console"] as? JsonArray)
        ?: ((root["console"] as? JsonObject)?.get("entries") as? JsonArray)
    return ScriptRunOutcome(
        executionId = execId,
        name = name,
        status = status,
        durationMs = duration,
        exceptionMessage = excMsg,
        exceptionLine = excLine,
        consoleEntries = parseConsoleEntriesArray(consoleArr),
        hint = hint,
        rawText = raw
    )
}

fun parseConsoleTailPage(raw: String, structured: JsonObject? = null): ConsoleTailPage {
    val root = structured
        ?: runCatching { MCP_SUPPORT_JSON.parseToJsonElement(raw).jsonObject }.getOrNull()
        ?: return ConsoleTailPage()
    val arr = (root["entries"] as? JsonArray) ?: (root["lines"] as? JsonArray)
    val entries = parseConsoleEntriesArray(arr)
    val nextSince = (root["nextSinceId"] as? JsonPrimitive)?.longOrNull
        ?: entries.mapNotNull { it.id }.maxOrNull()
    val latest = (root["latestId"] as? JsonPrimitive)?.longOrNull ?: nextSince
    val truncated = (root["truncated"] as? JsonPrimitive)?.booleanOrNull ?: false
    val evicted = (root["evicted"] as? JsonPrimitive)?.booleanOrNull ?: false
    return ConsoleTailPage(
        entries = entries,
        nextSinceId = nextSince,
        latestId = latest,
        truncated = truncated,
        evicted = evicted
    )
}

fun parseScriptList(raw: String, structured: JsonObject? = null): List<RunningScriptEntry> {
    val root = structured
        ?: runCatching { MCP_SUPPORT_JSON.parseToJsonElement(raw).jsonObject }.getOrNull()
        ?: return emptyList()
    val arr = (root["executions"] as? JsonArray) ?: (root["scripts"] as? JsonArray) ?: return emptyList()
    return arr.mapNotNull { el ->
        val o = el as? JsonObject ?: return@mapNotNull null
        val id = (o["executionId"] as? JsonPrimitive)?.longOrNull
            ?: (o["id"] as? JsonPrimitive)?.longOrNull
            ?: return@mapNotNull null
        RunningScriptEntry(
            executionId = id,
            name = (o["name"] as? JsonPrimitive)?.contentOrNull.orEmpty(),
            engine = (o["engine"] as? JsonPrimitive)?.contentOrNull.orEmpty(),
            path = (o["path"] as? JsonPrimitive)?.contentOrNull.orEmpty(),
            state = (o["state"] as? JsonPrimitive)?.contentOrNull.orEmpty(),
            uptimeMs = (o["uptimeMs"] as? JsonPrimitive)?.longOrNull ?: 0L
        )
    }
}

/** 解析 `ui_dump(format="text")` 返回的紧凑节点树（含 `#n` 引用与坐标）。 */
fun parseCompactUiDump(text: String, structured: JsonObject? = null): CompactDumpResult {
    val firstLine = text.lineSequence().firstOrNull().orEmpty()
    val headerWin = COMPACT_HEADER_WIN_RE.find(firstLine)
    val snapshotId = (structured?.get("snapshotId") as? JsonPrimitive)?.contentOrNull.orEmpty()
        .ifBlank { COMPACT_HEADER_SNAP_RE.find(firstLine)?.groupValues?.get(1).orEmpty() }
    val win = structured?.get("window") as? JsonObject
    val pkg = (win?.get("packageName") as? JsonPrimitive)?.contentOrNull.orEmpty()
        .ifBlank { headerWin?.groupValues?.get(1).orEmpty() }
    val act = (win?.get("activityName") as? JsonPrimitive)?.contentOrNull.orEmpty()
        .ifBlank { headerWin?.groupValues?.get(2).orEmpty() }
    val truncated = (structured?.get("truncated") as? JsonPrimitive)?.booleanOrNull ?: false

    val nodes = text.lineSequence().mapNotNull { line ->
        val m = COMPACT_DUMP_LINE_RE.matchEntire(line) ?: return@mapNotNull null
        val indent = m.groupValues[1].length
        val ref = m.groupValues[2]
        val shortClass = m.groupValues[3]
        val rest = m.groupValues[4]
        val descVal = COMPACT_DESC_RE.find(rest)?.groupValues?.get(1)?.unescapeCompact().orEmpty()
        val withoutDesc = COMPACT_DESC_RE.replace(rest, "")
        val textVal = COMPACT_TEXT_RE.find(withoutDesc)?.groupValues?.get(1)?.unescapeCompact().orEmpty()
        val idVal = COMPACT_ID_RE.find(rest)?.groupValues?.get(1).orEmpty()
        val boundsM = COMPACT_BOUNDS_RE.find(rest)
        val centerM = COMPACT_CENTER_RE.find(rest)
        val left = boundsM?.groupValues?.get(1)?.toIntOrNull() ?: 0
        val top = boundsM?.groupValues?.get(2)?.toIntOrNull() ?: 0
        val right = boundsM?.groupValues?.get(3)?.toIntOrNull() ?: 0
        val bottom = boundsM?.groupValues?.get(4)?.toIntOrNull() ?: 0
        val cx = centerM?.groupValues?.get(1)?.toIntOrNull() ?: if (right > left) (left + right) / 2 else 0
        val cy = centerM?.groupValues?.get(2)?.toIntOrNull() ?: if (bottom > top) (top + bottom) / 2 else 0
        CompactDumpNode(
            ref = ref,
            depth = indent / 2,
            shortClass = shortClass,
            text = textVal,
            desc = descVal,
            id = idVal,
            clickable = rest.contains(" clickable"),
            longClickable = rest.contains(" long_clickable"),
            editable = rest.contains(" editable"),
            scrollable = rest.contains(" scrollable"),
            enabled = !rest.contains(" !enabled"),
            visible = !rest.contains(" hidden"),
            left = left,
            top = top,
            right = right,
            bottom = bottom,
            centerX = cx,
            centerY = cy
        )
    }.toList()

    return CompactDumpResult(
        snapshotId = snapshotId,
        text = text,
        packageName = pkg,
        activityName = act,
        truncated = truncated,
        nodes = nodes
    )
}

private fun String.unescapeCompact(): String =
    replace("\\\"", "\"").replace("\\n", "\n").replace("\\t", "\t").replace("\\\\", "\\")

/**
 * 选择器方言翻译器：将 Studio 积木或 AutoJs6 6.8.1 选择器翻译为 AutoJs6 MCP `BridgeSelector` 白名单接受的条件。
 *
 * `BridgeSelector.kt` / `UiSelectors.kt` 冻结的 16 个键：
 * `text`, `textContains`, `textMatches`, `desc`, `descContains`, `descMatches`,
 * `id`, `idMatches`, `className`, `classNameMatches`,
 * `clickable`, `enabled`, `scrollable`, `depth`, `boundsInside`, `boundsContains`。
 *
 * 注意：
 * - `idContains` / `classNameContains` / `*StartsWith` / `*EndsWith` 不在白名单中，直接发给 `ui_find` 会报 `INVALID_ARGUMENTS`；
 * - AutoJs6 6.8.x 的 `*Match` 是子串正则搜索（同 JS `RegExp.test`），而 MCP `BridgeRegexFilter` 是整串 `Regex.matches`，
 *   因此需包成 `.*(?:pattern).*` 等价语义。
 */
object SelectorDialectTranslator {

    private fun escapeRegexLiteral(s: String): String = Regex.escape(s)

    private fun toWholeStringContainsRegex(rawPattern: String): String {
        val trimmed = rawPattern.trim()
        if (trimmed.isEmpty()) return ".*"
        val hasStart = trimmed.startsWith("^")
        val hasEnd = trimmed.endsWith("$")
        return when {
            hasStart && hasEnd -> trimmed
            hasStart -> "(?:$trimmed).*"
            hasEnd -> ".*(?:$trimmed)"
            else -> ".*(?:$trimmed).*"
        }
    }

    fun toBridgeSelector(by: String, value: String): JsonObject = buildJsonObject {
        when (by) {
            "text", "textContains", "textMatches",
            "desc", "descContains", "descMatches",
            "id", "idMatches",
            "className", "classNameMatches" -> put(by, value)

            "idContains" -> put("idMatches", ".*${escapeRegexLiteral(value)}.*")
            "idStartsWith" -> put("idMatches", "(?:.*:id/)?${escapeRegexLiteral(value)}.*")
            "idEndsWith" -> put("idMatches", ".*${escapeRegexLiteral(value)}$")
            "idMatch" -> put("idMatches", toWholeStringContainsRegex(value))

            "classNameContains" -> put("classNameMatches", ".*${escapeRegexLiteral(value)}.*")
            "classNameStartsWith" -> put("classNameMatches", "(?:.*\\.)?${escapeRegexLiteral(value)}.*")
            "classNameEndsWith" -> put("classNameMatches", ".*${escapeRegexLiteral(value)}$")
            "classNameMatch" -> put("classNameMatches", toWholeStringContainsRegex(value))

            "textStartsWith" -> put("textMatches", "^${escapeRegexLiteral(value)}.*")
            "textEndsWith" -> put("textMatches", ".*${escapeRegexLiteral(value)}$")
            "textMatch" -> put("textMatches", toWholeStringContainsRegex(value))

            "descStartsWith" -> put("descMatches", "^${escapeRegexLiteral(value)}.*")
            "descEndsWith" -> put("descMatches", ".*${escapeRegexLiteral(value)}$")
            "descMatch" -> put("descMatches", toWholeStringContainsRegex(value))

            "content" -> put("text", value)
            "contentContains" -> put("textContains", value)
            "contentStartsWith" -> put("textMatches", "^${escapeRegexLiteral(value)}.*")
            "contentEndsWith" -> put("textMatches", ".*${escapeRegexLiteral(value)}$")
            "contentMatch" -> put("textMatches", toWholeStringContainsRegex(value))
            "contentMatches" -> put("textMatches", value)

            else -> put("text", value)
        }
    }

    /**
     * 将选择器展开为一组 `BridgeSelector`：对于 AutoJs6 6.8.1 的 `content*`（匹配 `text` 或 `desc`），
     * 拆成 `text*` 与 `desc*` 两条查询，避免 `BridgeSelector` 拒绝未知键或退化成精确 `text`。
     */
    fun toBridgeSelectors(by: String, value: String): List<JsonObject> = when (by) {
        "content" -> listOf(toBridgeSelector("text", value), toBridgeSelector("desc", value))
        "contentContains" -> listOf(toBridgeSelector("textContains", value), toBridgeSelector("descContains", value))
        "contentStartsWith" -> listOf(toBridgeSelector("textStartsWith", value), toBridgeSelector("descStartsWith", value))
        "contentEndsWith" -> listOf(toBridgeSelector("textEndsWith", value), toBridgeSelector("descEndsWith", value))
        "contentMatch" -> listOf(toBridgeSelector("textMatch", value), toBridgeSelector("descMatch", value))
        "contentMatches" -> listOf(toBridgeSelector("textMatches", value), toBridgeSelector("descMatches", value))
        else -> listOf(toBridgeSelector(by, value))
    }

    /**
     * 对齐 MCP Server `UiSelectors.exact(node)`：构造精确锁定单个节点的 `BridgeSelector`
     *（id / text / desc / className + 精确 boundsInside & boundsContains），无需 `ui_gesture` 权限即可精准操作节点。
     */
    fun exactNodeSelector(node: LayoutNode): JsonObject = buildJsonObject {
        if (node.className.isNotBlank() && !node.isVisualOnly) put("className", node.className)
        if (node.id.isNotBlank()) put("id", node.id)
        if (node.text.isNotBlank() && node.text.length <= 256) put("text", node.text)
        if (node.desc.isNotBlank() && node.desc.length <= 256) put("desc", node.desc)
        if (node.hasValidBounds) {
            val box = buildJsonObject {
                put("left", node.left)
                put("top", node.top)
                put("right", node.right)
                put("bottom", node.bottom)
            }
            put("boundsInside", box)
            put("boundsContains", box)
        }
    }
}
