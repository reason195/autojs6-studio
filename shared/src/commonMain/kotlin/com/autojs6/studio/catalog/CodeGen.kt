package com.autojs6.studio.catalog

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

    /**
     * [externalKitPath] 非空时不再把护栏运行时（约 127 KB）内联进来，改成从这个设备路径加载。
     *
     * 为什么需要：MCP 桥接单次请求体有硬上限（实测 payload 32 KB 通、48 KB 起 400），
     * 而带运行时的脚本 JSON 编码后约 129 KB —— 真机运行必然 LIMIT_EXCEEDED，
     * 也就是「生成的脚本根本发不到手机上」。外置后主脚本只剩几 KB。
     *
     * 用 `new Function` 而不是 `require`：不依赖 AutoJs6 的模块解析规则，
     * 读文件 → 执行 → 取回 `var Kit`，绝对路径也照常工作。
     */
    fun code(project: Project, markers: Boolean = false, externalKitPath: String? = null): String {
        val ctx = GenContext(project, markers)
        val parts = mutableListOf(header(project))
        if (usesKit(project)) {
            parts += if (externalKitPath.isNullOrBlank()) {
                Aj6KitRuntime.SOURCE
            } else {
                val p = Js.quote(externalKitPath)
                listOf(
                    "// 护栏运行时（aj6_kit.js）已外置到设备：MCP 桥接单次请求体放不下 127 KB 的内联版本。",
                    "// Studio 首次真机运行会自动写入该文件；手动拷脚本时也要一并拷 aj6_kit.js。",
                    "var Kit = (function () {",
                    "  var __p = $p;",
                    "  var __src = files.read(__p);",
                    "  if (!__src) throw new Error('缺少运行时文件：' + __p + '（用 Studio 运行会自动写入）');",
                    "  return (new Function(__src + '\n; return Kit;'))();",
                    "})();"
                ).joinToString("\n")
            }
        }
        val modules = modulesCode(project, ctx)
        if (modules.isNotEmpty()) parts += modules

        val main = generateList(project.root.children["body"].orEmpty(), project, ctx)
        parts += if (main.isNotEmpty()) main else "// 主程序为空：从积木栏加入积木开始"
        return parts.joinToString("\n\n") + "\n"
    }

    fun blockCode(block: Block, project: Project): String = generateBlock(block, project, GenContext(project))

    fun moduleName(name: String): String = Js.moduleName(name)

    /**
     * Blocks whose templates declare fixed top-level names (`let signNode`, `let _nodes`, …).
     * Two of them in one list redeclared the same `let`, which is a SyntaxError that stops the
     * WHOLE script from running (M4). From the second occurrence on, the block is wrapped in
     * its own `{ }` scope. The first stays unwrapped, so single-use output is unchanged and the
     * legacy parity fixtures still match.
     */
    private val fixedNameTypes = setOf("dumpUi", "jdSign", "jdOpenPanel", "jdTaskLoop", "jdFinishGuard")

    /**
     * 顶层语句级 `let <name>`（列 0，无前置空格）；子积木经 c.body() 缩进，
     * `for (let …)` 不以 let 开头，二者都不会被误判。用于检测同作用域重复声明。
     */
    private val TOP_LEVEL_LET = Regex("^let\\s+([A-Za-z_$][A-Za-z0-9_$]*)", RegexOption.MULTILINE)

    fun generateList(list: List<Block>, project: Project, ctx: GenContext): String {
        val seenFixed = mutableSetOf<String>()
        val seenVars = mutableSetOf<String>()
        return list.mapNotNull { b ->
            var text = generateBlock(b, project, ctx)
            if (text.isEmpty()) return@mapNotNull null
            var needWrap = b.type in fixedNameTypes && !seenFixed.add(b.type)
            // 用户命名的 let 变量（varSet/currentPkgVar/…）若在同一作用域声明两次，Rhino ES6
            // 是编译期重复声明错误，整段脚本都不执行。第二个起包进 { } 独立作用域。
            TOP_LEVEL_LET.findAll(text).forEach { m ->
                if (!seenVars.add(m.groupValues[1])) needWrap = true
            }
            if (needWrap) text = "{\n" + Js.indentLines(text, 1) + "\n}"
            if (ctx.markers) "//@${Js.idSafe(b.id)}\n$text" else text
        }.joinToString("\n")
    }

    private fun generateBlock(block: Block, project: Project, ctx: GenContext): String {
        val def = Catalog.byType(block.type) ?: return ""
        val identKeys = Diagnose.identifierParams[block.type].orEmpty()
        for (key in identKeys) {
            val raw = ctx.str(block, key).trim()
            if (raw.isNotEmpty() && !Diagnose.isJsIdentifier(raw)) {
                return "// 非法标识符已跳过: ${Js.commentSafe("${block.type}.$key = $raw")}"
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
                "function ${Js.moduleName(m.name)}(${moduleArgs(m.args)}) {\n" +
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
        val now = nowLocal()
        val stamp = "${now.year}-${pad(now.month)}-${pad(now.day)} ${pad(now.hour)}:${pad(now.minute)}"
        return listOf(
            "/**",
            " * ${Js.commentSafe(project.name.ifBlank { "AutoJs6 脚本" }, block = true)}",
            " * 由 AutoJs6 Studio 可视化积木生成 · $stamp",
            " * 目标运行时：AutoJs6 6.x（Rhino）· 语法遵循 AutoJs6 全局 API",
            " */",
            "\"auto\";"
        ).joinToString("\n")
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