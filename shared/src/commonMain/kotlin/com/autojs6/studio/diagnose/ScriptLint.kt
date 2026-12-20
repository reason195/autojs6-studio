package com.autojs6.studio.diagnose

import com.autojs6.studio.catalog.CodeGen
import com.autojs6.studio.catalog.Js
import com.autojs6.studio.model.Block
import com.autojs6.studio.model.Project

/** 一条脚本级静态线索。line 为被解析源码中的 1 起行号。 */
data class LintFinding(
    val line: Int,
    val ruleId: String,
    val level: Level,
    val title: String,
    val hint: String,
    val plainReason: String
)

/** 平台提供的 JS AST 静态检查（JVM/Android 由 Rhino Parser 实现）；无法检查时返回 null。 */
internal expect fun lintScriptOrNull(source: String): List<LintFinding>?

/**
 * C2：对整段生成脚本（含导入残留的 rawJs、AI 产出）做 AST 级静态体检。
 * 不内嵌运行时库，只看用户自己的脚本；行号换算成「代码」页里看到的干净行号，
 * 并借 `//@<blockId>` 标记回指到产生该行的积木。结论只是静态线索，不阻断运行。
 */
object ScriptLint {
    private val markerRe = Regex("""^\s*//@(\S+)\s*$""")

    /**
     * 只做语法检查：返回 null 表示当前平台无法执行 AST 检查（解析器异常/不可用），
     * 空列表表示语法通过。调用方不应把 null 当成“通过”（fail-closed）。
     */
    fun syntaxErrorsOrNull(project: Project): List<String>? {
        val code = runCatching { CodeGen.code(project, markers = true, includeKit = false) }.getOrNull() ?: return null
        val findings = lintScriptOrNull(code) ?: return null
        return findings.filter { it.ruleId == "lint_syntax" }.map { f ->
            "${f.title}：${f.hint.take(120)}".trimEnd('：')
        }
    }

    fun scan(project: Project): List<Issue> {
        val code = runCatching { CodeGen.code(project, markers = true, includeKit = false) }.getOrNull()
            ?: return emptyList()
        val findings = lintScriptOrNull(code) ?: return emptyList()
        if (findings.isEmpty()) return emptyList()

        val safeToId = HashMap<String, String>()
        fun walk(list: List<Block>) {
            list.forEach { b -> safeToId[Js.idSafe(b.id)] = b.id; b.children.values.forEach(::walk) }
        }
        walk(project.root.children["body"].orEmpty())
        project.modules.forEach { m -> walk(m.children["body"].orEmpty()) }

        val lines = code.split('\n')
        val blockAt = arrayOfNulls<String>(lines.size + 1)
        val cleanLine = IntArray(lines.size + 1)
        var cur: String? = null
        var markers = 0
        lines.forEachIndexed { i, l ->
            val m = markerRe.find(l)
            if (m != null) {
                cur = safeToId[m.groupValues[1]] ?: m.groupValues[1]
                markers++
            }
            blockAt[i + 1] = cur
            cleanLine[i + 1] = (i + 1 - markers).coerceAtLeast(1)
        }

        return findings.distinctBy { it.ruleId to it.line }.map { f ->
            val ln = f.line.coerceIn(1, lines.size)
            Issue(
                level = f.level,
                title = f.title,
                hint = f.hint,
                loc = "生成代码 · 第 ${cleanLine[ln]} 行",
                blockId = blockAt[ln],
                ruleId = f.ruleId,
                plainReason = f.plainReason
            )
        }
    }
}
