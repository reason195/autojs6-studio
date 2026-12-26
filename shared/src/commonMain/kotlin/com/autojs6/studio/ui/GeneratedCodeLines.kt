package com.autojs6.studio.ui

import com.autojs6.studio.catalog.Js
import com.autojs6.studio.model.Block
import com.autojs6.studio.model.Project
import com.autojs6.studio.model.TreeOps

/** 代码预览、真机报错和手机编辑器使用同一套行号映射。模块和分支里的标记也带缩进。 */
internal fun mappedCodeLines(project: Project, marked: String): Sequence<CodeLine> = sequence {
    val ids = mutableMapOf<String, String>()
    fun register(block: Block) {
        ids[Js.idSafe(block.id)] = block.id
    }
    TreeOps.walk(project.root.children["body"].orEmpty(), ::register)
    project.modules.forEach { TreeOps.walk(it.children["body"].orEmpty(), ::register) }
    val scopes = mutableListOf<Pair<Int, String>>()
    for (line in marked.lineSequence()) {
        val trimmed = line.trimStart()
        val indent = line.length - trimmed.length
        // 用户原始 JS 中也可能有 //@ 注释；只剔除属于项目的积木标记。
        val marker = if (trimmed.startsWith("//@")) ids[trimmed.substring(3)] else null
        if (marker != null) {
            while (scopes.isNotEmpty() && scopes.last().first >= indent) scopes.removeAt(scopes.lastIndex)
            scopes.add(indent to marker)
            yield(CodeLine("", marker, true))
        } else {
            if (line.startsWith("/** 模块：")) scopes.clear()
            if (trimmed.isNotEmpty()) {
                while (scopes.isNotEmpty() && scopes.last().first > indent) scopes.removeAt(scopes.lastIndex)
            }
            yield(CodeLine(line, if (trimmed.isEmpty()) null else scopes.lastOrNull()?.second, false))
        }
    }
}

internal fun blockIdAtGeneratedLine(project: Project, marked: String, line: Int): String? =
    if (line <= 0) null else mappedCodeLines(project, marked).filterNot { it.isEmptyMarker }.elementAtOrNull(line - 1)?.blockId
