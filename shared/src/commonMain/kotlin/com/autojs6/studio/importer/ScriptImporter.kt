package com.autojs6.studio.importer

import com.autojs6.studio.model.Block
import com.autojs6.studio.model.ParamValue
import com.autojs6.studio.model.Project
import com.autojs6.studio.model.Samples
import com.autojs6.studio.model.newBlock

/** 平台/引擎提供的 JS AST 解析导入钩子（JVM/Android 由 Rhino Parser 实现）。 */
internal expect fun parseScriptWithAstOrNull(source: String, name: String): ImportResult?

/** Outcome of turning an AutoJs6 script into a project. */
data class ImportResult(
    val project: Project,
    val mappedCount: Int,
    val rawCount: Int,
    val notes: List<String>,
    val moduleCount: Int = 0
) {
    val total: Int get() = mappedCount + rawCount + moduleCount
}

/**
 * Imports a plain AutoJs6 (`.js`) script.
 *
 * The block catalogue cannot express arbitrary JavaScript, and silently dropping code would make
 * the imported project *behave differently* from the file the user actually runs. So this is a
 * best-effort mapper: statements it recognises become real blocks, everything else is preserved
 * verbatim inside a `rawJs` block. The generated script therefore stays equivalent to the input.
 */
object ScriptImporter {

    private const val BS = "\\"
    private const val SEL_FN =
        "(text|desc|content|id|textContains|textMatch|textMatches|descContains|descMatch|descMatches|contentContains|contentMatch|contentMatches|idContains|idMatch|idMatches|className|classNameContains|classNameMatch|classNameMatches)"

    private data class Rule(val regex: Regex, val build: (MatchResult) -> List<Block>?)

    private fun buildUiClickBlock(
        by: String,
        value: String,
        timeout: Double,
        compass: String,
        action: String
    ): List<Block>? = when (action) {
        "click" -> listOf(
            newBlock(
                "clickNode",
                buildMap {
                    put("by", ParamValue.Text(by))
                    put("value", ParamValue.Text(value))
                    put("timeout", ParamValue.Num(timeout))
                    if (compass.isNotBlank()) put("compass", ParamValue.Text(compass))
                }
            )
        )
        "longClick" -> if (compass.isNotBlank()) null else listOf(
            newBlock(
                "longClickNode",
                mapOf(
                    "by" to ParamValue.Text(by),
                    "value" to ParamValue.Text(value),
                    "timeout" to ParamValue.Num(timeout)
                )
            )
        )
        else -> null
    }

    private val rules: List<Rule> = listOf(
        Rule(Regex("""^\s*sleep\(\s*([0-9+\-*/\s.]+)\s*\)\s*;?\s*$""")) { m ->
            evalArithmetic(m.groupValues[1])?.let { listOf(newBlock("sleep", mapOf("ms" to ParamValue.Num(it)))) }
        },
        Rule(Regex("""^\s*back\(\s*\)\s*;?\s*$""")) { listOf(newBlock("pressBack")) },
        Rule(Regex("""^\s*home\(\s*\)\s*;?\s*$""")) { listOf(newBlock("pressHome")) },
        Rule(Regex("""^\s*recents\(\s*\)\s*;?\s*$""")) {
            listOf(newBlock("pressKey", mapOf("key" to ParamValue.Text("recents"))))
        },
        Rule(Regex("""^\s*notifications\(\s*\)\s*;?\s*$""")) {
            listOf(newBlock("pressKey", mapOf("key" to ParamValue.Text("notifications"))))
        },
        Rule(Regex("""^\s*auto\.waitFor\(\s*\)\s*;?\s*$""")) { listOf(newBlock("autoWait")) },
        Rule(Regex("""^\s*console\.show\(\s*\)\s*;?\s*$""")) { listOf(newBlock("consoleShow")) },
        Rule(Regex("""^\s*exit\(\s*\)\s*;?\s*$""")) { listOf(newBlock("exitScript")) },
        Rule(Regex("""^\s*toast\(\s*(['"`])(.*?)\1\s*\)\s*;?\s*$""")) { m ->
            listOf(newBlock("toast", mapOf("text" to ParamValue.Text(m.groupValues[2]))))
        },
        Rule(Regex("""^\s*(?:log|print|console\.(?:log|info|warn|error))\(\s*(['"`])(.*?)\1\s*\)\s*;?\s*$""")) { m ->
            listOf(newBlock("log", mapOf("text" to ParamValue.Text(m.groupValues[2]))))
        },
        Rule(Regex("""^\s*toastLog\(\s*(['"`])(.*?)\1\s*\)\s*;?\s*$""")) { m ->
            val msg = ParamValue.Text(m.groupValues[2])
            listOf(
                newBlock("toast", mapOf("text" to msg)),
                newBlock("log", mapOf("text" to msg))
            )
        },
        Rule(Regex("""^\s*(?:app\.)?launchPackage\(\s*(['"`])(.*?)\1\s*\)\s*;?\s*$""")) { m ->
            listOf(
                newBlock(
                    "launchPackage",
                    mapOf(
                        "pkg" to ParamValue.Text(m.groupValues[2]),
                        "wait" to ParamValue.Num(0.0)
                    )
                )
            )
        },
        Rule(Regex("""^\s*app\.openUrl\(\s*(['"`])(.*?)\1\s*\)\s*;?\s*$""")) { m ->
            listOf(newBlock("openUrl", mapOf("url" to ParamValue.Text(m.groupValues[2]))))
        },
        Rule(Regex("""^\s*app\.kill\(\s*(['"`])(.*?)\1\s*\)\s*;?\s*$""")) { m ->
            listOf(newBlock("killApp", mapOf("pkg" to ParamValue.Text(m.groupValues[2]))))
        },
        Rule(Regex("""^\s*setClip\(\s*(['"`])(.*?)\1\s*\)\s*;?\s*$""")) { m ->
            listOf(newBlock("clipSet", mapOf("text" to ParamValue.Text(m.groupValues[2]))))
        },
        Rule(Regex("""^\s*device\.keepScreenOn\(\s*([0-9+\-*/\s.]+)\s*\)\s*;?\s*$""")) { m ->
            evalArithmetic(m.groupValues[1])?.let { listOf(newBlock("keepScreenOn", mapOf("ms" to ParamValue.Num(it)))) }
        },
        Rule(Regex("""^\s*device\.vibrate\(\s*([0-9+\-*/\s.]+)\s*\)\s*;?\s*$""")) { m ->
            evalArithmetic(m.groupValues[1])?.let { listOf(newBlock("vibrate", mapOf("ms" to ParamValue.Num(it)))) }
        },
        // 链式查找一次 + 可选 compass + 点击/长按：如 textContains("领券").findOnce().compass("p3").click()
        Rule(Regex("""^\s*$SEL_FN\(\s*(['"`])(.*?)\2\s*\)\s*\.findOnce\(\s*\)\s*(?:\.compass\(\s*(['"`])(.*?)\4\s*\)\s*)?\.(click|longClick)\(\s*\)\s*;?\s*$""")) { m ->
            buildUiClickBlock(
                by = m.groupValues[1],
                value = m.groupValues[3],
                timeout = 0.0,
                compass = m.groupValues[5],
                action = m.groupValues[6]
            )
        },
        // 链式限时查找 + 可选 compass + 点击/长按：如 desc("...").findOne(3000).compass("k").click()
        Rule(Regex("""^\s*$SEL_FN\(\s*(['"`])(.*?)\2\s*\)\s*\.findOne\(\s*([0-9+\-*/\s().]+)\s*\)\s*(?:\.compass\(\s*(['"`])(.*?)\5\s*\)\s*)?\.(click|longClick)\(\s*\)\s*;?\s*$""")) { m ->
            evalArithmetic(m.groupValues[4])?.let { timeout ->
                buildUiClickBlock(
                    by = m.groupValues[1],
                    value = m.groupValues[3],
                    timeout = timeout,
                    compass = m.groupValues[6],
                    action = m.groupValues[7]
                )
            }
        },
        // 链式输入：仅当 timeout == 3000ms 时映射为 setTextNode，避免改变等待语义
        Rule(Regex("""^\s*$SEL_FN\(\s*(['"`])(.*?)\2\s*\)\s*\.findOne\(\s*([0-9+\-*/\s().]+)\s*\)\s*\.setText\(\s*(['"`])(.*?)\5\s*\)\s*;?\s*$""")) { m ->
            val timeout = evalArithmetic(m.groupValues[4])
            if (timeout != 3000.0) null else listOf(
                newBlock(
                    "setTextNode",
                    mapOf(
                        "by" to ParamValue.Text(m.groupValues[1]),
                        "value" to ParamValue.Text(m.groupValues[3]),
                        "text" to ParamValue.Text(m.groupValues[6])
                    )
                )
            )
        },
        // 独立等待控件出现
        Rule(Regex("""^\s*$SEL_FN\(\s*(['"`])(.*?)\2\s*\)\s*\.findOne\(\s*([0-9+\-*/\s().]+)\s*\)\s*;?\s*$""")) { m ->
            val timeout = evalArithmetic(m.groupValues[4])
            if (timeout == null || timeout <= 0.0) null else listOf(
                newBlock(
                    "waitText",
                    mapOf(
                        "by" to ParamValue.Text(m.groupValues[1]),
                        "value" to ParamValue.Text(m.groupValues[3]),
                        "timeout" to ParamValue.Num(timeout)
                    )
                )
            )
        },
        Rule(Regex("""^\s*swipe\(\s*([0-9.]+)\s*,\s*([0-9.]+)\s*,\s*([0-9.]+)\s*,\s*([0-9.]+)\s*(?:,\s*([0-9.]+)\s*)?\)\s*;?\s*$""")) { m ->
            listOf(
                newBlock(
                    "swipe",
                    mapOf(
                        "x1" to ParamValue.Num(m.groupValues[1].toDouble()),
                        "y1" to ParamValue.Num(m.groupValues[2].toDouble()),
                        "x2" to ParamValue.Num(m.groupValues[3].toDouble()),
                        "y2" to ParamValue.Num(m.groupValues[4].toDouble()),
                        "dur" to ParamValue.Num(m.groupValues[5].toDoubleOrNull() ?: 400.0)
                    )
                )
            )
        },
        Rule(Regex("""^\s*click\(\s*([0-9.]+)\s*,\s*([0-9.]+)\s*\)\s*;?\s*$""")) { m ->
            listOf(
                newBlock(
                    "coordClick",
                    mapOf(
                        "x" to ParamValue.Num(m.groupValues[1].toDouble()),
                        "y" to ParamValue.Num(m.groupValues[2].toDouble())
                    )
                )
            )
        }
    )

    private val commentLine = Regex("""^\s*//(.*)$""")

    /**
     * Tracks cross-line structure so a recognised statement is never lifted out of the block it
     * belongs to.
     *
     * Example of what went wrong before: `if (a) {` / `let b = 2` / `toast('x')` / `}` used to
     * emit `toast("x"); if (a) { let b = 2 }`, i.e. the toast fired unconditionally. Keeping
     * everything inside an open `{`/`(`/`[` as raw text preserves the original control flow, which
     * is the whole point of the raw block.
     */
    private class Scanner {
        var depth = 0
            private set
        var inBlockComment = false
            private set
        private var quote: Char? = null
        private var escaped = false

        /** True while we are inside an unfinished construct (block, call arguments, comment). */
        val insideConstruct: Boolean get() = depth > 0 || inBlockComment || quote != null

        fun scan(text: String) {
            var i = 0
            while (i < text.length) {
                val ch = text[i]
                if (inBlockComment) {
                    if (ch == '*' && i + 1 < text.length && text[i + 1] == '/') {
                        inBlockComment = false
                        i += 2
                        continue
                    }
                    i++
                    continue
                }
                val q = quote
                if (q != null) {
                    when {
                        escaped -> escaped = false
                        ch == BS[0] -> escaped = true
                        ch == q -> quote = null
                    }
                    i++
                    continue
                }
                when {
                    ch == '/' && i + 1 < text.length && text[i + 1] == '/' -> return // line comment
                    ch == '/' && i + 1 < text.length && text[i + 1] == '*' -> {
                        inBlockComment = true
                        i += 2
                        continue
                    }
                    ch == '"' || ch == SYM_SQUOTE || ch == SYM_BACKTICK -> quote = ch
                    ch == '(' || ch == '{' || ch == '[' -> depth++
                    ch == ')' || ch == '}' || ch == ']' -> if (depth > 0) depth--
                }
                i++
            }
            // 普通单/双引号在 JS 中不能直接跨行，行尾重置避免异常行吞掉后文；
            // 但反引号模板字符串合法支持跨行，必须保留状态直到遇到闭合反引号。
            if (quote != SYM_BACKTICK) quote = null
            escaped = false
        }
    }

    private data class ParsedChunk(
        val blocks: List<Block>,
        val mappedBlocks: Int,
        val rawBlocks: Int
    )

    /** Maps [source] into a project: recognised statements become blocks/modules, the rest is kept raw. */
    fun import(source: String, name: String): ImportResult {
        FlowIrImporter.tryImport(source, name)?.let { return it }
        parseScriptWithAstOrNull(source, name)?.let { return enhanceAstResult(it) }
        return importByRegexFallback(source, name)
    }

    /**
     * AST 导入器未覆盖的实用写法（如 `.findOnce().compass("p3").click()`、`toastLog(...)` 等）
     * 会被先放入 `rawJs`。这里复用统一的顶层语句扫描器做局部二次还原，绝不拆开未闭合控制流。
     */
    private fun enhanceAstResult(result: ImportResult): ImportResult {
        if (result.rawCount == 0) return result

        var addedMapped = 0
        var deltaRaw = 0

        fun transformList(list: List<Block>): List<Block> {
            val out = mutableListOf<Block>()
            for (b in list) {
                if (b.type == "rawJs") {
                    val code = b.params["code"]?.asText().orEmpty()
                    val parsed = parseStatements(code)
                    if (parsed.mappedBlocks > 0) {
                        out += parsed.blocks
                        addedMapped += parsed.mappedBlocks
                        deltaRaw += parsed.rawBlocks - 1
                    } else {
                        out += b
                    }
                } else if (b.children.isEmpty()) {
                    out += b
                } else {
                    val newChildren = b.children.mapValues { (_, kids) -> transformList(kids) }
                    out += b.copy(children = newChildren)
                }
            }
            return out
        }

        val newRoot = result.project.root.copy(
            children = result.project.root.children.mapValues { (_, kids) -> transformList(kids) }
        )
        val newModules = result.project.modules.map { mod ->
            mod.copy(children = mod.children.mapValues { (_, kids) -> transformList(kids) })
        }
        if (addedMapped == 0) return result

        val finalMapped = result.mappedCount + addedMapped
        val finalRaw = (result.rawCount + deltaRaw).coerceAtLeast(0)
        val notes = buildList {
            if (result.moduleCount > 0) {
                add("已拆分 ${result.moduleCount} 个函数为「我的模块」（可在左侧模块区编辑）")
            }
            if (finalMapped > 0) {
                add("$finalMapped 个积木已转为可视化模块，可直接拖拽修改参数")
            }
            if (finalRaw > 0) {
                add("$finalRaw 段复杂语句保留为局部「原生 JavaScript 代码」以保证语义等价")
            }
        }
        return result.copy(
            project = result.project.copy(root = newRoot, modules = newModules),
            mappedCount = finalMapped,
            rawCount = finalRaw,
            notes = notes
        )
    }

    internal fun importByRegexFallback(source: String, name: String): ImportResult {
        val parsed = parseStatements(source)
        val notes = mutableListOf<String>()
        if (parsed.rawBlocks > 0) {
            notes += "${parsed.rawBlocks} 段代码无法对应到积木，已原样放进「原生 JavaScript 代码」积木（不影响运行）"
        }
        if (parsed.mappedBlocks > 0) {
            notes += "${parsed.mappedBlocks} 条语句已转成积木，可在画布上直接改参数"
        }

        val project = Samples.emptyProject(name.ifBlank { "导入的脚本" })
            .copy(root = Project.rootBlock().copy(children = mapOf("body" to parsed.blocks)))
        return ImportResult(project, parsed.mappedBlocks, parsed.rawBlocks, notes)
    }

    private fun parseStatements(source: String): ParsedChunk {
        val body = mutableListOf<Block>()
        var mapped = 0
        var raw = 0

        fun pushRaw(code: String) {
            val text = code.trimEnd()
            if (text.isBlank()) return
            body += newBlock("rawJs", mapOf("code" to ParamValue.Text(text)))
            raw++
        }

        var pendingRaw = StringBuilder()

        fun flushRaw() {
            if (pendingRaw.isNotBlank()) pushRaw(pendingRaw.toString())
            pendingRaw = StringBuilder()
        }

        /** Maps one already-trimmed statement, or returns null when it is not recognised. */
        fun mapStatement(stmt: String): List<Block>? =
            rules.firstNotNullOfOrNull { rule ->
                rule.regex.matchEntire(stmt)?.takeIf(::onlyPlainLiterals)?.let { rule.build(it) }
            }

        val scanner = Scanner()

        for (line in source.lines()) {
            if (line.isBlank()) {
                if (pendingRaw.isNotEmpty()) pendingRaw.append(line).append('\n')
                continue
            }

            // Whole-line comment -> note block, but never split an ongoing raw chunk and never
            // treat a comment inside a construct as a top-level note.
            val asComment = if (scanner.insideConstruct) null
            else commentLine.matchEntire(line)?.groupValues?.get(1)?.trim()
            if (asComment != null) {
                if (pendingRaw.isNotEmpty()) {
                    pendingRaw.append(line).append('\n')
                } else if (asComment.isNotEmpty()) {
                    body += newBlock("comment", mapOf("text" to ParamValue.Text(asComment)))
                }
                continue
            }

            // Several statements can share a line (`sleep(13*1000);back();`), but a line that is
            // part of an open construct must stay as one piece.
            val parts = if (scanner.insideConstruct) listOf(line) else splitTopLevelStatements(line)

            for (part in parts) {
                // Capture the state *before* this part: a statement that starts inside a block,
                // a comment or a multi-line call must never be turned into its own block.
                val startsAtTop = !scanner.insideConstruct
                scanner.scan(part)

                val blocks = if (startsAtTop) mapStatement(part.trim()) else null
                if (blocks != null) {
                    // Flush the pending raw chunk *first*: the source had it before this statement.
                    flushRaw()
                    body += blocks
                    mapped += blocks.size
                } else {
                    pendingRaw.append(part).append('\n')
                }
            }
        }
        flushRaw()
        return ParsedChunk(body, mapped, raw)
    }

    /**
     * S5: the rules capture string arguments with a lazy `(.*?)\1`, which also matched
     * `toast("a" + n + "b")` (captured `a" + n + "b`), escapes like `"he said \"hi\""` and
     * template strings with `${…}`. Turning those into a block with that text as a literal
     * silently changed what the script does. Only map when every captured string is plain
     * text; anything else stays verbatim in a rawJs block.
     */
    private fun onlyPlainLiterals(m: MatchResult): Boolean {
        val groups = m.groupValues.drop(1)
        val quoteMarks = setOf("\"", "'", "`")
        val usesTemplate = groups.any { it == "`" }
        return groups.all { g ->
            when {
                g in quoteMarks -> true
                g.contains(BS[0]) -> false
                g.any { it == '"' || it == SYM_SQUOTE || it == SYM_BACKTICK } -> false
                usesTemplate && g.contains("\${") -> false
                else -> true
            }
        }
    }

    /**
     * Splits a line into statements on semicolons that are not inside quotes or brackets.
     * Returns the line unchanged when it holds at most one statement.
     */
    private fun splitTopLevelStatements(line: String): List<String> {
        val parts = mutableListOf<String>()
        val cur = StringBuilder()
        var depth = 0
        var quote: Char? = null
        var escaped = false

        for (ch in line) {
            if (escaped) {
                cur.append(ch)
                escaped = false
                continue
            }
            val q = quote
            if (q != null) {
                cur.append(ch)
                if (ch == BS[0]) escaped = true
                else if (ch == q) quote = null
                continue
            }
            when (ch) {
                '"', SYM_SQUOTE, SYM_BACKTICK -> {
                    quote = ch
                    cur.append(ch)
                }
                '(' , '{', '[' -> {
                    depth++
                    cur.append(ch)
                }
                ')', '}', ']' -> {
                    // 正则字面量里的 `)`/`}` 不参与配对；夹到 0 至少不会变负，
                    // 否则后面整段语句都会因为 depth != 0 而无法按 `;` 切分。
                    depth = maxOf(0, depth - 1)
                    cur.append(ch)
                }
                ';' -> {
                    if (depth == 0) {
                        // M14: keep the semicolon. Dropping it made raw chunks rely on automatic
                        // semicolon insertion, which joins lines like `a = b` / `(f)()` into
                        // `a = b(f)()`. The mapping rules accept an optional trailing `;`.
                        parts += cur.append(';').toString()
                        cur.clear()
                    } else {
                        cur.append(ch)
                    }
                }
                else -> cur.append(ch)
            }
        }
        if (cur.isNotBlank()) parts += cur.toString()

        val meaningful = parts.map { it.trim() }.filter { it.isNotEmpty() }
        return if (meaningful.size <= 1) listOf(line) else meaningful
    }

    private const val SYM_SQUOTE = '\''
    private const val SYM_BACKTICK = '`'
    private val arithWsRe = Regex("""\s+""")
    private val arithTokenRe = Regex("""\d+\.?\d*|[()*/+-]""")

    /** Evaluates a simple numeric expression like `13*1000`; null when not purely arithmetic. */
    private fun evalArithmetic(expr: String): Double? {
        val clean = expr.replace(arithWsRe, "").trimEnd(';')
        if (clean.isEmpty()) return null
        if (!clean.all { it.isDigit() || it in "+-*/.()" }) return null
        val tokens = arithTokenRe.findAll(clean).map { it.value }.toList()
        if (tokens.joinToString("") != clean) return null
        // `1/0` and `0/0` evaluate to Infinity / NaN. The project JSON cannot encode either, so
        // importing `sleep(1/0)` left a project that failed on every save; keep it as raw code.
        return runCatching { Parser(tokens).parse() }.getOrNull()?.takeIf { it.isFinite() }
    }

    /** Minimal recursive-descent parser: expr = term ((+|-) term)*, term = factor ((*|/) factor)*. */
    private class Parser(private val tokens: List<String>) {
        private var pos = 0

        fun parse(): Double {
            val v = expr()
            require(pos == tokens.size) { "trailing tokens" }
            return v
        }

        private fun expr(): Double {
            var v = term()
            while (pos < tokens.size && (tokens[pos] == "+" || tokens[pos] == "-")) {
                val op = tokens[pos++]
                val r = term()
                v = if (op == "+") v + r else v - r
            }
            return v
        }

        private fun term(): Double {
            var v = factor()
            while (pos < tokens.size && (tokens[pos] == "*" || tokens[pos] == "/")) {
                val op = tokens[pos++]
                val r = factor()
                v = if (op == "*") v * r else v / r
            }
            return v
        }

        private fun factor(): Double {
            require(pos < tokens.size) { "unexpected end" }
            val t = tokens[pos++]
            if (t == "(") {
                val v = expr()
                require(pos < tokens.size && tokens[pos] == ")") { "missing )" }
                pos++
                return v
            }
            return t.toDouble()
        }
    }
}