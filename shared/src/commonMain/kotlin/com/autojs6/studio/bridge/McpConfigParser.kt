package com.autojs6.studio.bridge

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** One device found in pasted / imported MCP configuration. */
data class McpServerConfig(val name: String, val url: String, val token: String = "")

/**
 * Reads MCP connection settings from whatever the user has at hand, so nobody has to retype a
 * URL and a 40-character token on a phone keyboard.
 *
 * Accepted, in any mix:
 *  1. AutoJs6 plugin export / Claude / Cursor style: `{"mcpServers": {"名字": {"url": …,
 *     "headers": {"Authorization": "Bearer …"}}}}`. Several objects pasted back to back (what the
 *     plugin page produces when you export twice) are all read — same as tools/live-check.py.
 *  2. VS Code style `{"servers": {…}}`, a bare server object `{"url": …, "token": …}`, or an array.
 *  3. Plain text, one device per line:
 *       http://192.168.1.6:9637/mcp  5L0F…m0
 *       192.168.1.17                      (port 9637 and /mcp are filled in)
 *       url=http://…  token=…  name=一加
 *     A following `Authorization: Bearer …` or `token: …` line belongs to the URL above it.
 *
 * Anything unrecognised is skipped; [parse] never throws.
 */
object McpConfigParser {

    const val DEFAULT_PORT = 9637

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    fun parse(text: String): List<McpServerConfig> = parseWithDefaultPort(text, DEFAULT_PORT)

    /**
     * [parse] 的参数化版本：只写 IP/主机名时补的端口由 [defaultPort] 决定
     * （真机 AutoJs6 是 9637，ProxyPin 默认 9127）。其余行为与 [parse] 完全一致。
     */
    fun parseWithDefaultPort(text: String, defaultPort: Int): List<McpServerConfig> {
        val out = mutableListOf<McpServerConfig>()
        val (objects, rest) = splitJson(text)
        objects.forEach { raw ->
            runCatching { json.parseToJsonElement(raw) }.getOrNull()?.let { fromJson(it, out, defaultPort) }
        }
        fromText(rest, out, defaultPort)
        // Same address twice (exported twice, or pasted JSON + the URL again): keep the entry
        // that carries a token, else the first one.
        return out.groupBy { normalizeUrl(it.url) }
            .map { (_, same) -> same.firstOrNull { it.token.isNotEmpty() } ?: same.first() }
    }

    // ---- JSON -------------------------------------------------------------------------------

    private fun fromJson(el: JsonElement, out: MutableList<McpServerConfig>, defaultPort: Int) {
        when (el) {
            is JsonArray -> el.forEach { fromJson(it, out, defaultPort) }
            is JsonObject -> {
                val group = (el["mcpServers"] ?: el["servers"] ?: el["mcp_servers"]) as? JsonObject
                if (group != null) {
                    group.forEach { (name, cfg) -> (cfg as? JsonObject)?.let { server(name, it, defaultPort)?.let(out::add) } }
                } else {
                    server("", el, defaultPort)?.let(out::add)
                }
            }
            else -> Unit
        }
    }

    private fun str(o: JsonObject, vararg keys: String): String =
        keys.firstNotNullOfOrNull { k -> (o[k] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() } }.orEmpty()

    private fun server(name: String, o: JsonObject, defaultPort: Int): McpServerConfig? {
        val url = str(o, "url", "serverUrl", "endpoint", "baseUrl")
        if (url.isEmpty()) return null
        val headers = o["headers"] as? JsonObject
        val auth = headers?.let { h -> h.entries.firstOrNull { it.key.equals("Authorization", true) }?.value }
            ?.let { (it as? JsonPrimitive)?.contentOrNull }.orEmpty()
        val token = sanitizeToken(stripBearer(auth.ifEmpty { str(o, "token", "apiKey", "bearer", "authorization") }))
        return McpServerConfig(name.ifEmpty { str(o, "name", "title") }, normalizeUrl(url, defaultPort), token)
    }

    /**
     * Pulls every top-level `{…}` / `[…]` out of [text] (quotes and escapes respected) and
     * returns them together with the text that was left over between them.
     */
    private fun splitJson(text: String): Pair<List<String>, String> {
        val objects = mutableListOf<String>()
        val rest = StringBuilder()
        var i = 0
        while (i < text.length) {
            val c = text[i]
            if (c != '{' && c != '[') { rest.append(c); i++; continue }
            var depth = 0
            var inStr = false
            var esc = false
            var j = i
            var closed = -1
            while (j < text.length) {
                val ch = text[j]
                if (inStr) {
                    when {
                        esc -> esc = false
                        ch == '\\' -> esc = true
                        ch == '"' -> inStr = false
                    }
                } else when (ch) {
                    '"' -> inStr = true
                    '{', '[' -> depth++
                    '}', ']' -> { depth--; if (depth == 0) { closed = j; break } }
                }
                j++
            }
            if (closed < 0) { rest.append(text.substring(i)); break }
            val chunk = text.substring(i, closed + 1)
            if (runCatching { json.parseToJsonElement(chunk) }.isSuccess) {
                objects += chunk
                rest.append('\n')
            } else {
                // 非 JSON 片段（如 Codex TOML 的 `[mcp_servers.autojs6]` 或 `http_headers = { ... }`）保留给纯文本解析器
                rest.append(chunk)
            }
            i = closed + 1
        }
        return objects to rest.toString()
    }

    // ---- plain text -------------------------------------------------------------------------

    private val urlRe = Regex("""https?://[^\s"'<>]+""", RegexOption.IGNORE_CASE)
    private val hostRe = Regex("""^((?:\d{1,3}\.){3}\d{1,3}|localhost)(?::(\d{2,5}))?(/\S*)?$""", RegexOption.IGNORE_CASE)
    private val kvRe = Regex("""(\w+)\s*[=:]\s*("[^"]*"|\S+)""")
    private val kvWordRe = Regex("""^[A-Za-z_]\w*=[^=].*""")
    private val wsRe = Regex("\\s+")
    private val bearerInLineRe = Regex("""Bearer\s+([^\s"'`,;]+)""", RegexOption.IGNORE_CASE)
    private val tomlSectionRe = Regex("""^\[(?:mcp_servers|servers)\.([^\]]+)\]$""")
    private val claudeAddNameRe = Regex("""\bmcp\s+add\b(?:\s+--\S+(?:\s+\S+)?)*\s+([A-Za-z0-9_.-]+)\s+https?://""", RegexOption.IGNORE_CASE)
    private val placeholderTokenRe = Regex("""^\$\{.*\}$|^<[^>]+>$""")

    private fun fromText(text: String, out: MutableList<McpServerConfig>, defaultPort: Int = DEFAULT_PORT) {
        var last: Int = -1 // index in out of the last device read from text, for a token on the next line
        var pendingSectionName = ""
        for (rawLine in text.lines()) {
            val line = rawLine.trim().trim(',', ';')
            if (line.isEmpty() || line.startsWith("#") || line.startsWith("//")) continue

            // Codex TOML: `[mcp_servers.autojs6]`
            val sec = tomlSectionRe.matchEntire(line)
            if (sec != null) {
                pendingSectionName = sec.groupValues[1].trim().trim('"', '\'')
                continue
            }

            // `Authorization: Bearer x` / `http_headers = { Authorization = "Bearer x" }` / `token: x` on its own line → belongs to the device above.
            val lower = line.lowercase()
            if (last >= 0 && (lower.startsWith("authorization") || lower.startsWith("token") || lower.startsWith("bearer ") || lower.startsWith("http_headers"))) {
                val bearerHit = bearerInLineRe.find(line)?.groupValues?.get(1)
                val tok = if (bearerHit != null) {
                    sanitizeToken(bearerHit)
                } else {
                    val sepIdx = listOf(line.indexOf(':'), line.indexOf('=')).filter { it >= 0 }.minOrNull()
                    val rawVal = if (sepIdx != null && !lower.startsWith("bearer ")) line.substring(sepIdx + 1) else line
                    sanitizeToken(stripBearer(rawVal.trim()))
                }
                if (tok.isNotEmpty() && out[last].token.isEmpty()) out[last] = out[last].copy(token = tok)
                continue
            }

            val kv = kvRe.findAll(line).associate { it.groupValues[1].lowercase() to it.groupValues[2].trim('"') }
            val url = urlRe.find(line)?.value
                ?: kv["url"]
                ?: line.split(wsRe).firstOrNull()?.takeIf { hostRe.matches(it) }
                ?: continue
            // Claude Code CLI: `claude mcp add --transport http autojs6 http://... --header "Authorization: Bearer <token>"`
            val bearerMatch = bearerInLineRe.find(line)?.groupValues?.get(1)
            val tokenFromKv = kv["token"] ?: kv["authorization"] ?: kv["bearer"]
            // Otherwise the token is the first word after the URL that is not a CLI flag or key=value.
            val after = line.substringAfter(url, "").trim()
            val bare = after.split(wsRe).firstOrNull {
                it.isNotEmpty() && !it.startsWith("-") && !kvWordRe.matches(it) && !it.contains(':') && it.length >= 8
            }
            val token = sanitizeToken(stripBearer(bearerMatch ?: tokenFromKv ?: bare.orEmpty()))
            val name = kv["name"]?.takeIf { it.isNotBlank() }
                ?: claudeAddNameRe.find(line)?.groupValues?.get(1)?.takeIf { !it.startsWith("-") }
                ?: pendingSectionName
            pendingSectionName = ""
            out += McpServerConfig(name, normalizeUrl(url, defaultPort), token)
            last = out.lastIndex
        }
    }

    // ---- helpers ----------------------------------------------------------------------------

    /** 过滤 VS Code `${input:autojs6-token}` 或文档 `<token>` 占位符，避免把它当成真实令牌发送导致 401。 */
    private fun sanitizeToken(raw: String): String {
        val t = raw.trim().trim('"', '\'')
        return if (t.isEmpty() || placeholderTokenRe.matches(t)) "" else t
    }

    fun stripBearer(s: String): String {
        val t = s.trim()
        return if (t.startsWith("Bearer ", ignoreCase = true)) t.substring(7).trim() else t
    }

    /** `192.168.1.6` → `http://192.168.1.6:9637/mcp`; full URLs only lose a trailing slash. */
    fun normalizeUrl(raw: String, defaultPort: Int = DEFAULT_PORT): String {
        val s = raw.trim().trimEnd('/', ',', ';', ')', '"', '\'')
        if (s.startsWith("http://", true) || s.startsWith("https://", true)) {
            // 只在「没有 path」时补 /mcp，并且必须插在 ?query / #fragment 之前：
            // 否则 `http://host:9637?token=abc` 会被拼成 `...?token=abc/mcp`（路径进了查询值）。
            val schemeEnd = s.indexOf("://") + 3
            val rest = s.substring(schemeEnd)
            val cut = rest.indexOfFirst { it == '?' || it == '#' }.let { if (it < 0) rest.length else it }
            val path = rest.substring(0, cut)
            val tail = rest.substring(cut)
            return if (path.contains('/')) s else s.substring(0, schemeEnd) + path + "/mcp" + tail
        }
        val m = hostRe.matchEntire(s) ?: return s
        val port = m.groupValues[2].ifEmpty { defaultPort.toString() }
        val path = m.groupValues[3].ifEmpty { "/mcp" }
        return "http://${m.groupValues[1]}:$port$path"
    }

    /** Short label for a device without a name: host:port. */
    fun label(c: McpServerConfig): String =
        c.name.ifEmpty { c.url.removePrefix("http://").removePrefix("https://").removeSuffix("/mcp") }
}
