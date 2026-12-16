package com.autojs6.studio.catalog

import com.autojs6.studio.model.AgentExportMeta
import com.autojs6.studio.model.AgentParamSpec
import com.autojs6.studio.model.Project

/**
 * 生成严格符合 AutoJs6 6.8.1 `AgentManifestParser.parseHeader` 规范的头部 `/** @agent ... */` JSDoc。
 *
 * 关键不变量（对齐 AutoJs6 `AgentManifestParser.kt`）：
 * 1. 必须是文件首个 JSDoc 注释块，且总 UTF-8 字节数不超过 8192 字节；
 * 2. `@agent` 独占一行且无后缀文本；
 * 3. `@description` 必填且非空；
 * 4. `@param {type} name desc` 或 `@param {type} [name=default] desc`，type 仅限 string/number/integer/boolean；
 * 5. `@risk` 仅限 readonly/normal/sensitive；sensitive 自动强制 `@confirm before-run`；
 * 6. `@timeout` 为 1..300000 毫秒整数。
 */
object AgentManifestEmitter {

    const val MAX_HEADER_BYTES = 8192
    private const val MAX_TIMEOUT_MS = 300_000L

    private val SCALAR_TYPES = setOf("string", "number", "integer", "boolean")
    private val RISK_LEVELS = setOf("readonly", "normal", "sensitive")
    private val CONFIRM_MODES = setOf("never", "before-run")
    private val PARAM_NAME_RE = Regex("^[A-Za-z_$][A-Za-z0-9_$]*$")

    fun emitHeaderOrNull(project: Project): String? {
        val meta = project.agentMeta?.takeIf { it.enabled } ?: return null
        return emitHeader(meta, fallbackName = project.name)
    }

    fun emitHeader(meta: AgentExportMeta, fallbackName: String = "AutoJs6 脚本"): String {
        val desc = Js.commentSafe(meta.description.trim().ifBlank { fallbackName.ifBlank { "AutoJs6 自动化脚本" } }, block = true)
        val risk = meta.risk.trim().lowercase().takeIf { it in RISK_LEVELS } ?: "normal"
        val confirm = if (risk == "sensitive") {
            "before-run"
        } else {
            meta.confirm.trim().lowercase().takeIf { it in CONFIRM_MODES } ?: "never"
        }
        val timeout = meta.timeoutMs.coerceIn(1L, MAX_TIMEOUT_MS)

        val lines = mutableListOf(
            "/**",
            " * @agent",
            " * @description $desc"
        )
        val seenParams = mutableSetOf<String>()
        for (p in meta.params) {
            val formatted = formatParam(p, seenParams) ?: continue
            lines += " * @param $formatted"
        }
        lines += " * @risk $risk"
        lines += " * @confirm $confirm"
        lines += " * @timeout $timeout"
        meta.tags.map { Js.commentSafe(it.trim(), block = true) }
            .filter { it.isNotEmpty() }
            .distinct()
            .take(16)
            .forEach { tag -> lines += " * @tag $tag" }
        lines += " */"

        var block = lines.joinToString("\n")
        if (block.encodeToByteArray().size > MAX_HEADER_BYTES) {
            // 超出 8 KiB 硬限时自动裁剪标签与过长描述，确保 AutoJs6 端能严格解析
            val compactDesc = desc.take(240)
            block = listOf(
                "/**",
                " * @agent",
                " * @description $compactDesc",
                " * @risk $risk",
                " * @confirm $confirm",
                " * @timeout $timeout",
                " */"
            ).joinToString("\n")
        }
        return block
    }

    private fun formatParam(p: AgentParamSpec, seen: MutableSet<String>): String? {
        val name = p.name.trim()
        if (!PARAM_NAME_RE.matches(name) || !seen.add(name)) return null
        val type = p.type.trim().lowercase().takeIf { it in SCALAR_TYPES } ?: "string"
        val desc = Js.commentSafe(p.description.trim(), block = true)
        val defVal = p.defaultValue.trim()
        val token = if (p.required) {
            name
        } else if (defVal.isNotEmpty()) {
            val normalizedDef = formatDefault(type, defVal)
            if (normalizedDef != null) "[$name=$normalizedDef]" else "[$name]"
        } else {
            "[$name]"
        }
        return if (desc.isNotEmpty()) "{$type} $token $desc" else "{$type} $token"
    }

    private fun formatDefault(type: String, raw: String): String? = when (type) {
        "boolean" -> raw.lowercase().takeIf { it == "true" || it == "false" }
        "integer" -> raw.toLongOrNull()?.toString()
        "number" -> raw.toDoubleOrNull()?.takeIf { it.isFinite() }?.let {
            if (it == it.toLong().toDouble()) it.toLong().toString() else it.toString()
        }
        else -> {
            val safe = Js.commentSafe(raw, block = true)
            if (safe.any { it.isWhitespace() || it == ']' || it == '"' }) Js.quote(safe) else safe
        }
    }
}
