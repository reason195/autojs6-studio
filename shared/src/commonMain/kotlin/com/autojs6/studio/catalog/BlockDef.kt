package com.autojs6.studio.catalog

import com.autojs6.studio.diagnose.Diagnose
import com.autojs6.studio.model.Block
import com.autojs6.studio.model.ParamValue
import com.autojs6.studio.model.Project
import com.autojs6.studio.model.StudioModule

/** Parameter editor kind, mirroring the web `kind` field. */
enum class ParamKind { TEXT, EXPR, NUMBER, SELECT, CODE, CHECKBOX }

data class SelectOption(val value: String, val label: String)

data class ParamDef(
    val key: String,
    val label: String,
    val kind: ParamKind,
    val default: ParamValue = ParamValue.Text(""),
    val options: List<SelectOption> = emptyList()
)

data class SlotDef(val key: String, val label: String)

data class Category(val id: String, val name: String, val color: Long)

data class BlockDef(
    val type: String,
    val cat: String,
    val name: String,
    val params: List<ParamDef> = emptyList(),
    val slots: List<SlotDef> = emptyList(),
    val gen: (Block, GenContext) -> String
)

/**
 * Code-generation context. Kept intentionally close to the original JS `c` helper so the
 * emitted scripts stay byte-for-byte compatible with what the web build produced.
 */
class GenContext(
    val project: Project,
    val markers: Boolean = false,
    val usesKit: Boolean = false,
    /** 在每个积木前插入进度上报（见 [com.autojs6.studio.runtime.RunTrace]），只用于真机调试运行。 */
    val trace: Boolean = false,
    val watch: Boolean = false
) {
    private var counter = 0

    fun value(block: Block, key: String): ParamValue {
        val def = Catalog.byType(block.type)?.params?.firstOrNull { it.key == key }
        val raw = block.params[key]
        return if (raw == null || raw.isBlank()) (def?.default ?: ParamValue.Text("")) else raw
    }

    fun str(block: Block, key: String): String = value(block, key).asText()

    fun num(block: Block, key: String): Double = value(block, key).asNumber()

    /** JSON.stringify equivalent — used everywhere the original wrote `c.q(...)`. */
    fun quote(text: String?): String = Js.quote(text ?: "")

    /** 读取并去除首尾空白的标识符参数，与 CodeGen 的 `.trim()` 校验保持一致。 */
    fun ident(block: Block, key: String, fallback: String): String =
        str(block, key).trim().ifEmpty { fallback }

    /**
     * 模块 id → 生成后的函数名（工程内唯一）。
     *
     * 惰性计算：一个工程里模块数量是个位数，但 `moduleCall` 可能有很多个，每次重算就是白花。
     */
    val moduleNames: Map<String, String> by lazy { Js.uniqueModuleNames(project.modules) }

    /**
     * 用户在标识符参数里声明的名字。临时变量跳过它们：用户把变量取名为 `_r1` 时，
     * 与 kitClick 生成的 `var _r1` 同作用域重复声明，Rhino 编译期报错，整段脚本不执行。
     * 前缀本身不改：已有工程的条件表达式、导入脚本和文档都直接引用 `_r` / `_cd` 这类名字。
     */
    private val userNames: Set<String> by lazy {
        val out = mutableSetOf<String>()
        fun walk(list: List<Block>) {
            for (b in list) {
                Diagnose.identifierParams[b.type].orEmpty().forEach { k -> b.params[k]?.asText()?.trim()?.let(out::add) }
                Diagnose.identifierListParams[b.type].orEmpty().forEach { k ->
                    b.params[k]?.asText().orEmpty().split(',').forEach { out += it.trim() }
                }
                b.children.values.forEach { walk(it) }
            }
        }
        walk(listOf(project.root))
        project.modules.forEach { m ->
            m.args.split(',').forEach { out += it.trim() }
            m.children.values.forEach { walk(it) }
        }
        out
    }

    fun newVar(prefix: String = "v"): String {
        while (true) {
            counter += 1
            val name = "_" + prefix + counter
            if (name !in userNames) return name
        }
    }

    fun has(block: Block, slot: String): Boolean = !block.children[slot].isNullOrEmpty()

    fun body(block: Block, slot: String, level: Int): String {
        val body = CodeGen.generateList(block.children[slot].orEmpty(), project, this)
        // 循环变量与捕获的异常只在对应的子作用域内可见。
        val local = if (watch && (block.type == "forRange" || block.type == "forOf" ||
                block.type == "tryCatch" && slot == "catch")) watchLine(block) else ""
        return Js.indentLines(if (local.isEmpty()) body else "$local\n$body", level)
    }

    internal fun watchLine(block: Block): String {
        if (block.type in setOf("funcCall", "funcDef", "timerLap")) return ""
        val key = Diagnose.identifierParams[block.type]?.singleOrNull() ?: return ""
        val name = str(block, key).trim()
        if (!Diagnose.isJsIdentifier(name) || name == "Kit" || name == "\$kit") return ""
        val prefix = quote(com.autojs6.studio.runtime.RunTrace.VALUE_PREFIX + Js.idSafe(block.id) + "|")
        return """try { if (typeof $name === "number" || typeof $name === "boolean") console.log($prefix + $name); } catch (_) {}"""
    }

    /** Selector expression for a UI block: an explicit `expr` wins, then by/value. */
    fun selector(block: Block): String {
        // 照着语句写的 `text("a");` 末尾带分号，原样包括号会生成 `(text("a");).findOne()` 语法错误。
        val expr = block.params["expr"]?.asText()?.trim()?.trimEnd(';')?.trim()
        if (!expr.isNullOrEmpty()) return "($expr)"
        val by = block.params["by"]?.asText() ?: "text"
        val value = block.params["value"]?.asText() ?: ""
        val fn = when (by) {
            "id" -> "id"
            "idContains" -> "idContains"
            "idMatch" -> "idMatch"
            "idMatches" -> "idMatches"
            "className" -> "className"
            "classNameContains" -> "classNameContains"
            "classNameMatch" -> "classNameMatch"
            "classNameMatches" -> "classNameMatches"
            "textContains" -> "textContains"
            "textMatch" -> "textMatch"
            "textMatches" -> "textMatches"
            "descContains" -> "descContains"
            "descMatch" -> "descMatch"
            "descMatches" -> "descMatches"
            "desc" -> "desc"
            "content" -> "content"
            "contentContains" -> "contentContains"
            "contentMatch" -> "contentMatch"
            "contentMatches" -> "contentMatches"
            else -> "text"
        }
        return "$fn(${quote(value)})"
    }

    fun callModule(block: Block): String {
        val key = block.params["module"]?.asText() ?: ""
        // L10: match by id only. The old name fallback let a renamed module, or a new module
        // that happened to reuse an old name, silently receive calls meant for another one.
        // Old projects that stored names are migrated to ids once, in ProjectRepo.load().
        val m = project.modules.firstOrNull { it.id == key }
            ?: return "// 未选择模块"
        val args = block.params["args"]?.asText().orEmpty()
        // 与 function 声明处用同一份去重表，否则「A B」和「A-B」都会叫 mod_A_B，调用会打到错的函数体。
        return (moduleNames[m.id] ?: Js.moduleName(m.name)) + "(" + args + ");"
    }
}

object Js {
    /** Equivalent of JSON.stringify on a string: escapes quotes, backslashes and control chars. */
    fun quote(text: String): String {
        val sb = StringBuilder("\"")
        for (ch in text) {
            when (ch) {
                '"' -> sb.append("\\\"")
                '\\' -> sb.append("\\\\")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                '\b' -> sb.append("\\b")
                '\u000C' -> sb.append("\\f")
                // U+2028 / U+2029 are JS line terminators. Modern engines (ES2019) accept
                // them inside literals, but older Rhino builds choke — escaping is free.
                '\u2028' -> sb.append("\\u2028")
                '\u2029' -> sb.append("\\u2029")
                else ->
                    if (ch < ' ') sb.append("\\u" + ch.code.toString(16).padStart(4, '0'))
                    else sb.append(ch)
            }
        }
        sb.append("\"")
        return sb.toString()
    }

    /**
     * Text that ends up inside a line comment or a block comment.
     *
     * Only line terminators matter here: one stray CR turns the rest of a line comment into
     * code (`// 说明` + CR + `下一行` runs 「下一行」). For block comments the closing marker is
     * neutralised too, otherwise an imported project name could end the comment early and the
     * rest of it would be compiled as code that the UI never shows.
     */
    fun commentSafe(text: String, block: Boolean = false): String {
        var out = text
            .replace("\r\n", " ")
            .replace('\r', ' ')
            .replace('\n', ' ')
            .replace("\u2028", " ")
            .replace("\u2029", " ")
        if (block) out = out.replace("*/", "* /")
        return out
    }

    /** Identifier-safe text: keeps letters/digits/underscore/dollar and the CJK range. */
    fun idSafe(text: String): String {
        val cleaned = text.map { ch ->
            if (ch.isLetterOrDigit() || ch == '_' || ch == '$' || (ch.code in 0x4E00..0x9FA5)) ch else '_'
        }.joinToString("")
        return if (cleaned.isEmpty() || cleaned[0].isDigit()) "_$cleaned" else cleaned
    }

    /** True when [text] can be used as a parameter name without quoting. */
    fun isIdentifier(text: String): Boolean =
        text.isNotEmpty() && (text[0].isLetter() || text[0] == '_' || text[0] == '$') &&
            text.all { it.isLetterOrDigit() || it == '_' || it == '$' }

    /**
     * Comma-separated parameter list for a function signature. The text is free-form, so keep
     * only plain, non-reserved identifiers: `a) {} evil(); function z(b` used to land verbatim
     * in `function name(...)` and run at the script's top level.
     */
    fun paramList(raw: String): String =
        raw.split(',')
            .map { it.trim() }
            .filter { Diagnose.isJsIdentifier(it) }
            .joinToString(", ")

    /** 行首标记：含模板字面量的 rawJs 逐行打上，[indentLines] 跳过这些行，CodeGen 出口统一去掉。 */
    const val VERBATIM = '\u0001'

    fun indentLines(text: String, level: Int): String {
        if (text.isEmpty() || level <= 0) return text
        val pad = "  ".repeat(level)
        return text.split('\n').joinToString("\n") { if (it.isEmpty() || it[0] == VERBATIM) it else pad + it }
    }

    /** `mod_<name>` with non-identifier characters replaced (keeps CJK, like the web regex). */
    fun moduleName(name: String): String {
        val cleaned = name.map { ch ->
            if (ch.isLetterOrDigit() || ch == '_' || (ch.code in 0x4E00..0x9FA5)) ch else '_'
        }.joinToString("")
        return "mod_$cleaned"
    }

    /**
     * 工程内每个模块的唯一函数名（按模块列表顺序分配）。
     *
     * 清洗会把空格、连字符、点都变成 `_`，所以「A B」「A-B」「A.B」都会得到 `mod_A_B`；
     * 两个同名 function 在 JS 里是后者覆盖前者，调用方按 id 找到模块、却执行了另一个函数体。
     * 这里在**生成阶段**消歧：先到先得，后来者追加 `_2`、`_3`。
     */
    fun uniqueModuleNames(modules: List<StudioModule>): Map<String, String> {
        val used = mutableSetOf<String>()
        val out = LinkedHashMap<String, String>()
        for (m in modules) {
            val base = moduleName(m.name)
            var candidate = base
            var n = 2
            while (!used.add(candidate)) {
                candidate = base + "_" + n
                n++
            }
            out[m.id] = candidate
        }
        return out
    }
}

internal fun indentLines(text: String, level: Int) = Js.indentLines(text, level)