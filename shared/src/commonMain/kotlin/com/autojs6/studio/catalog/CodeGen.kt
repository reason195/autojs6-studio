package com.autojs6.studio.catalog

import com.autojs6.studio.platform.nowLocal

import com.autojs6.studio.diagnose.Diagnose
import com.autojs6.studio.model.Block
import com.autojs6.studio.model.Project
import com.autojs6.studio.model.StudioModule
import com.autojs6.studio.runtime.Aj6KitRuntime

/**
 * Emits AutoJs6 (Rhino) source from a project.
 *
 * Two modes, matching the original build:
 *  - `markers = false` → clean script for export / running on device.
 *  - `markers = true`  → a `//@<blockId>` line before each block so the editor can
 *    highlight the code lines a selected block produced.
 */
object CodeGen {

    fun code(project: Project, markers: Boolean = false, includeKit: Boolean = true, trace: Boolean = false, watch: Boolean = false): String {
        val kitEnabled = usesKit(project)
        val ctx = GenContext(project, markers, usesKit = kitEnabled, trace = trace, watch = watch)
        val parts = mutableListOf(header(project))
        // 进度上报函数必须只有一份：跟着积木逐个插入调用，但函数体放在脚本顶部。
        if (trace) parts += com.autojs6.studio.runtime.RunTrace.HELPER
        if (includeKit && kitEnabled) {
            parts += Aj6KitRuntime.SOURCE
        }
        val modules = modulesCode(project, ctx)
        val main = generateList(project.root.children["body"].orEmpty(), project, ctx)
        val mainPart = if (main.isNotEmpty()) main else "// 主程序为空：从积木栏加入积木开始"
        if (kitEnabled) {
            // 护栏工程先执行主流程（保证 var $kit = Kit.boot(...) 在顶部显式初始化），
            // 模块函数声明放在主流程之后（JS 函数声明天然提升，主流程可直接调用）。
            parts += mainPart
            if (modules.isNotEmpty()) parts += modules
        } else {
            if (modules.isNotEmpty()) parts += modules
            parts += mainPart
        }
        return parts.joinToString("\n\n").replace(Js.VERBATIM.toString(), "") + "\n"
    }

    /** 预览用：只返回本项目实际会内嵌的运行时库源码；不用 kit 时为空串。 */
    fun runtimeSource(project: Project): String = if (usesKit(project)) Aj6KitRuntime.SOURCE else ""

    fun blockCode(block: Block, project: Project): String =
        generateBlock(block, project, GenContext(project)).replace(Js.VERBATIM.toString(), "")

    fun moduleName(name: String): String = Js.moduleName(name)


    /**
     * 顶层语句级 `let <name>`（列 0，无前置空格）；子积木经 c.body() 缩进，
     * `for (let …)` 不以 let 开头，二者都不会被误判。用于检测同作用域重复声明。
     */
    private val TOP_LEVEL_LET = Regex("^let\\s+([A-Za-z_$][A-Za-z0-9_$]*)", RegexOption.MULTILINE)

    fun generateList(list: List<Block>, project: Project, ctx: GenContext): String {
        val seenVars = mutableSetOf<String>()
        return list.mapNotNull { b ->
            if (b.disabled) {
                val skip = "// [已跳过] ${Js.commentSafe(b.type)}"
                return@mapNotNull if (ctx.markers) "//@${Js.idSafe(b.id)}\n$skip" else skip
            }
            var text = generateBlock(b, project, ctx)
            if (text.isEmpty()) return@mapNotNull null
            text = if (b.type == "rawJs") verbatim(text, seenVars) else degradeDuplicateLets(text, seenVars)
            if (ctx.watch && b.type !in setOf("forRange", "forOf", "tryCatch") && !text.startsWith("//")) {
                val watch = ctx.watchLine(b)
                if (watch.isNotEmpty()) text += "\n$watch"
            }
            // 进度上报排在标记行之后、积木代码之前：标记行在预览里会被剔除，
            // 真机脚本（markers=false）里只剩上报语句 + 代码，与带标记版本的行号一一对应。
            if (ctx.trace) text = com.autojs6.studio.runtime.RunTrace.callLine(Js.idSafe(b.id)) + "\n" + text
            if (ctx.markers) "//@${Js.idSafe(b.id)}\n$text" else text
        }.joinToString("\n")
    }

    /**
     * rawJs 是用户 / 导入脚本的原文，一个字都不改：不降级其中的 `let`（可能在模板字面量里，
     * 也可能是用户自己的错，应由 Rhino 原样报出），只把它的顶层声明登记进 seen，后续积木的同名
     * `let` 照常降级成赋值。含反引号时逐行打 [Js.VERBATIM]，外层缩进不会往多行模板字面量里塞空格。
     */
    private fun verbatim(text: String, seen: MutableSet<String>): String {
        TOP_LEVEL_LET.findAll(text).forEach { seen += it.groupValues[1] }
        return if ('`' !in text) text else text.split('\n').joinToString("\n") { Js.VERBATIM + it }
    }

    /**
     * 同一作用域里第二次出现的顶层 `let <name>` 降级成赋值（`let v = 2` → `v = 2`）。
     *
     * 这里踩过两次坑，现在的做法是第三个版本：
     *  1. 原样输出 → Rhino 报重复声明，**整段脚本一行都不执行**；
     *  2. 把第二次出现的整块包进 `{ }` → 语法过了，但语义错了：`{ let v = 2; }` 里的 v 出了
     *     块就没了，后面 `log(v)` 读到的还是第一次的值，第二个积木静默失效；
     *  3. 降级成赋值：就是"再赋一次值"，作用域不变、后面读到的是新值，也仍然能编译。
     *
     * `dumpUi` 这类固定变量名（`let _nodes`）走同一条路：重复输出时第二次起变成 `_nodes = …`。
     */
    private fun degradeDuplicateLets(text: String, seen: MutableSet<String>): String {
        val dupes = TOP_LEVEL_LET.findAll(text)
            .map { it.groupValues[1] }
            .filter { !seen.add(it) }
            .toSet()
        if (dupes.isEmpty()) return text
        return TOP_LEVEL_LET.replace(text) { m ->
            if (m.groupValues[1] in dupes) m.groupValues[1] else m.value
        }
    }

    private fun generateBlock(block: Block, project: Project, ctx: GenContext): String {
        val def = Catalog.byType(block.type) ?: return ""
        val identKeys = Diagnose.identifierParams[block.type].orEmpty()
        for (key in identKeys) {
            val raw = ctx.str(block, key).trim()
            // 非法标识符直接跳过（语法错误会让整段脚本不执行）。
            // 护栏名 `Kit` / `$kit` 也必须拒绝：重复声明或 TDZ 让整段脚本不执行。
            // 普通内置 API 同名（如 `let text = ...`）只由体检给出 WARN 提示，不再静默丢弃积木——
            // 用户写的就是这段逻辑，是否改名由用户决定；静默跳过会和体检说的「这类积木生成时会被跳过」互相矛盾。
            if (raw.isNotEmpty() && (!Diagnose.isJsIdentifier(raw) || raw == "Kit" || raw == "\$kit")) {
                return "// 非法或冲突的护栏名，已跳过: ${Js.commentSafe("${block.type}.$key = $raw")}"
            }
        }
        return try {
            def.gen(block, ctx)
        } catch (e: Exception) {
            "// 生成失败: ${Js.commentSafe("${block.type} (${e.message})")}"
        }
    }

    private fun modulesCode(project: Project, ctx: GenContext): String =
        project.modules.joinToString("\n\n") { m ->
            val body = generateList(m.children["body"].orEmpty(), project, ctx)
            "/** 模块：${Js.commentSafe(m.desc.ifBlank { m.name }, block = true)} */\n" +
                "function ${Js.uniqueModuleNames(project.modules)[m.id] ?: Js.moduleName(m.name)}(${moduleArgs(m.args)}) {\n" +
                Js.indentLines(body.ifEmpty { "// 空模块" }, 1) + "\n}"
        }

    /**
     * Module parameter list. `m.args` is free text, so `a b`, `x-y` or a multi-line value used
     * to land straight in the function signature — a SyntaxError, or worse a second statement.
     * Keep the valid identifiers, drop the rest (the module call still passes arguments by
     * position, which is what the block editor shows). Reserved words (`class`, `if`) are
     * dropped too: Rhino rejects the whole script on them.
     */
    private fun moduleArgs(raw: String): String = Js.paramList(raw)

    private fun header(project: Project): String {
        val agentHeader = AgentManifestEmitter.emitHeaderOrNull(project)
        val now = nowLocal()
        val stamp = "${now.year}-${pad(now.month)}-${pad(now.day)} ${pad(now.hour)}:${pad(now.minute)}"
        val metaLines = if (agentHeader != null) {
            listOf(
                agentHeader,
                "// 由 AutoJs6 Studio 可视化积木生成 · $stamp · 目标运行时：AutoJs6 6.8.1（Rhino）",
                "\"auto\";"
            )
        } else {
            listOf(
                "/**",
                " * ${Js.commentSafe(project.name.ifBlank { "AutoJs6 脚本" }, block = true)}",
                " * 由 AutoJs6 Studio 可视化积木生成 · $stamp",
                " * 目标运行时：AutoJs6 6.8.1（Rhino）· 语法遵循 AutoJs6 全局 API",
                " */",
                "\"auto\";"
            )
        }
        return metaLines.joinToString("\n")
    }

    private fun pad(n: Int) = n.toString().padStart(2, '0')

    fun moduleCallName(module: StudioModule): String = Js.moduleName(module.name)

    private fun usesKit(project: Project): Boolean =
        hasKitBlock(project.root.children["body"].orEmpty()) ||
            project.modules.any { hasKitBlock(it.children["body"].orEmpty()) }

    private fun hasKitBlock(blocks: List<Block>): Boolean =
        blocks.any { b ->
            b.type.startsWith("kit") || b.children.values.any { hasKitBlock(it) }
        }
}