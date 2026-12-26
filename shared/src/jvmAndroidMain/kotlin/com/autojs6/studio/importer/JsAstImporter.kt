package com.autojs6.studio.importer

import com.autojs6.studio.catalog.Js
import com.autojs6.studio.diagnose.Diagnose
import com.autojs6.studio.model.Block
import com.autojs6.studio.model.Ids
import com.autojs6.studio.model.ParamValue
import com.autojs6.studio.model.Project
import com.autojs6.studio.model.Samples
import com.autojs6.studio.model.StudioModule
import com.autojs6.studio.model.newBlock
import org.mozilla.javascript.CompilerEnvirons
import org.mozilla.javascript.Context
import org.mozilla.javascript.Parser
import org.mozilla.javascript.Token
import org.mozilla.javascript.ast.AstNode
import org.mozilla.javascript.ast.AstRoot
import org.mozilla.javascript.ast.Assignment
import org.mozilla.javascript.ast.Block as RhinoBlock
import org.mozilla.javascript.ast.Comment
import org.mozilla.javascript.ast.ExpressionStatement
import org.mozilla.javascript.ast.ForInLoop
import org.mozilla.javascript.ast.ForLoop
import org.mozilla.javascript.ast.FunctionCall
import org.mozilla.javascript.ast.FunctionNode
import org.mozilla.javascript.ast.IfStatement
import org.mozilla.javascript.ast.InfixExpression
import org.mozilla.javascript.ast.KeywordLiteral
import org.mozilla.javascript.ast.Name
import org.mozilla.javascript.ast.NumberLiteral
import org.mozilla.javascript.ast.ParenthesizedExpression
import org.mozilla.javascript.ast.PropertyGet
import org.mozilla.javascript.ast.ReturnStatement
import org.mozilla.javascript.ast.Scope
import org.mozilla.javascript.ast.StringLiteral
import org.mozilla.javascript.ast.TryStatement
import org.mozilla.javascript.ast.UnaryExpression
import org.mozilla.javascript.ast.UpdateExpression
import org.mozilla.javascript.ast.VariableDeclaration
import org.mozilla.javascript.ast.WhileLoop

/**
 * 基于 Rhino 1.9.2 AST (`org.mozilla.javascript.Parser`) 的智能脚本导入器：
 *  1) 顶层可安全模块化的具名 `function` 自动拆入 `Project.modules`（「我的模块」），
 *     对应无返回值独立调用自动生成 `moduleCall`；
 *  2) `if / else`、`for (let i=0; i<n; i++)`、`for (let x of list)`、`try / catch`、
 *     变量声明与赋值、线程 `threads.start(...)` 等结构化语句递归映射为嵌套积木块；
 *  3) AutoJs6 常见 API（含 `.compass("pN")` 点击、长按、输文本、滑动、坐标、等待、日志、Toast、
 *     启动/跳转/结束应用、剪贴板、写文件）转为标准积木；
 *  4) 无法无损表达的复杂语句仅在其所在块内部退化为局部 `rawJs`（合并相邻碎片），
 *     既不丢失任何脚本逻辑，又不再整段退化。
 */
internal actual fun parseScriptWithAstOrNull(source: String, name: String): ImportResult? {
    if (source.isBlank()) {
        return ImportResult(Samples.emptyProject(name.ifBlank { "导入的脚本" }), 0, 0, emptyList(), 0)
    }
    return runCatching { JsAstImporter(source, name).parse() }.getOrNull()
}

private class JsAstImporter(
    private val source: String,
    private val projectName: String
) {
    private var mappedCount = 0
    private var rawCount = 0

    private val moduleByOrigName = linkedMapOf<String, StudioModule>()
    private val eligibleTopFunctions = linkedSetOf<String>()
    private val reservedModuleCleanNames = mutableSetOf<String>()

    fun parse(): ImportResult? {
        val env = CompilerEnvirons().apply {
            languageVersion = Context.VERSION_ES6
            isRecordingComments = true
            setRecoverFromErrors(false)
        }
        val root: AstRoot = runCatching { Parser(env).parse(source, projectName.ifBlank { "import.js" }, 1) }
            .getOrNull() ?: return null

        val topNodes = collectTopNodes(root)
        analyzeEligibleFunctions(topNodes)

        // 先尝试转换；若某个被拆成模块的顶层函数在降级后的 rawJs / 表达式里仍有原名残留，
        // 剔除该函数并重新转换，彻底杜绝 ReferenceError（P0-1 防护）。
        while (true) {
            mappedCount = 0
            rawCount = 0
            moduleByOrigName.clear()
            val modules = mutableListOf<StudioModule>()
            topNodes.filterIsInstance<FunctionNode>().forEach { fn ->
                val fnName = fn.functionName?.identifier.orEmpty()
                if (fnName in eligibleTopFunctions) {
                    val modId = Ids.nextWith("mod")
                    val argsStr = fn.params.joinToString(", ") { (it as? Name)?.identifier.orEmpty() }
                    val placeholder = StudioModule(
                        id = modId,
                        name = fnName,
                        args = argsStr,
                        desc = "原函数 $fnName",
                        children = mapOf("body" to emptyList())
                    )
                    moduleByOrigName[fnName] = placeholder
                }
            }

            topNodes.filterIsInstance<FunctionNode>().forEach { fn ->
                val fnName = fn.functionName?.identifier.orEmpty()
                val placeholder = moduleByOrigName[fnName] ?: return@forEach
                val bodyStmts = statementsOf(fn.body)
                val bodyBlocks = convertStatements(bodyStmts, inNestedScope = true)
                modules += placeholder.copy(children = mapOf("body" to bodyBlocks))
            }

            val mainNodes = topNodes.filterNot { node ->
                node is FunctionNode && (node.functionName?.identifier.orEmpty() in moduleByOrigName)
            }
            val bodyBlocks = convertStatementsWithComments(mainNodes, collectTopComments(root), inNestedScope = false)

            val leaked = findLeakedFunctionRefs(bodyBlocks, modules, eligibleTopFunctions)
            if (leaked.isNotEmpty()) {
                eligibleTopFunctions.removeAll(leaked)
                continue
            }

            val notes = mutableListOf<String>()
            if (modules.isNotEmpty()) {
                notes += "已拆分 ${modules.size} 个函数为「我的模块」（可在左侧模块区编辑）"
            }
            if (mappedCount > 0) {
                notes += "$mappedCount 个积木已转为可视化模块，可直接拖拽修改参数"
            }
            if (rawCount > 0) {
                notes += "$rawCount 段复杂语句保留为局部「原生 JavaScript 代码」以保证语义等价"
            }

            val proj = Samples.emptyProject(projectName.ifBlank { "导入的脚本" }).copy(
                root = Project.rootBlock().copy(children = mapOf("body" to bodyBlocks)),
                modules = modules
            )
            return ImportResult(
                project = proj,
                mappedCount = mappedCount,
                rawCount = rawCount,
                notes = notes,
                moduleCount = modules.size
            )
        }
    }

    /** 检查退化为 rawJs 的片段中是否仍引用了已拆为 mod_* 的原函数名，如有则返回需回退的函数集合。 */
    private fun findLeakedFunctionRefs(
        bodyBlocks: List<Block>,
        modules: List<StudioModule>,
        candidates: Set<String>
    ): Set<String> {
        if (candidates.isEmpty()) return emptySet()
        val rawTexts = mutableListOf<String>()
        fun walk(list: List<Block>) {
            list.forEach { b ->
                if (b.type == "rawJs") {
                    b.params["code"]?.asText()?.takeIf { it.isNotBlank() }?.let { rawTexts += it }
                }
                b.children.values.forEach(::walk)
            }
        }
        walk(bodyBlocks)
        modules.forEach { m -> walk(m.children["body"].orEmpty()) }
        if (rawTexts.isEmpty()) return emptySet()
        val combined = rawTexts.joinToString("\n")
        return candidates.filter { fnName ->
            // 不用 \b：`$` 不是单词字符，`$helper` 这类名字前后的 \b 永远不成立，函数会被误判为未使用
            Regex("""(?<![\w$.])${Regex.escape(fnName)}(?![\w$])""").containsMatchIn(combined)
        }.toSet()
    }

    private fun collectTopNodes(root: AstRoot): List<AstNode> {
        val out = mutableListOf<AstNode>()
        var cur = root.firstChild
        while (cur != null) {
            out += cur as AstNode
            cur = cur.next
        }
        return out
    }

    private fun collectTopComments(root: AstRoot): List<Comment> =
        root.comments?.filter { c ->
            c.commentType == Token.CommentType.LINE &&
                !isInsideAnyBlock(c, root)
        }.orEmpty()

    private fun isInsideAnyBlock(comment: Comment, root: AstRoot): Boolean {
        val pos = comment.absolutePosition
        var cur = root.firstChild
        while (cur != null) {
            val n = cur as AstNode
            if (pos > n.absolutePosition && pos < n.absolutePosition + n.length) return true
            cur = cur.next
        }
        return false
    }

    /**
     * 筛选可无损转为「我的模块」的顶层具名函数：
     *  - 具名且名称/参数均为合法 JS 标识符；
     *  - 无 `return <value>`；
     *  - 同名只出现一次，且清洗后模块名（`mod_xxx`）唯一；
     *  - 该函数名未在非独立调用位置被引用（例如回调 `setTimeout(foo, 10)` 或赋值 `let r = foo()`），
     *    避免 `CodeGen` 加 `mod_` 前缀后导致引用断裂。
     */
    private fun analyzeEligibleFunctions(topNodes: List<AstNode>) {
        val fnDefs = linkedMapOf<String, FunctionNode>()
        val dupNames = mutableSetOf<String>()
        for (n in topNodes) {
            if (n is FunctionNode && n.functionName != null && n.functionType == FunctionNode.FUNCTION_STATEMENT) {
                val fnName = n.functionName.identifier
                if (fnName in fnDefs) dupNames += fnName else fnDefs[fnName] = n
            }
        }
        if (fnDefs.isEmpty()) return

        val disqualified = mutableSetOf<String>()
        disqualified += dupNames

        // 统计所有函数内是否有带值 return / arguments / this
        fnDefs.forEach { (fnName, fn) ->
            if (!Diagnose.isJsIdentifier(fnName)) {
                disqualified += fnName; return@forEach
            }
            if (fn.params.any { it !is Name || !Diagnose.isJsIdentifier(it.identifier) }) {
                disqualified += fnName; return@forEach
            }
            var badBody = false
            fn.visit { node ->
                when (node) {
                    is ReturnStatement -> if (node.returnValue != null) badBody = true
                    is KeywordLiteral -> if (node.type == Token.THIS) badBody = true
                    is Name -> if (node.identifier == "arguments") badBody = true
                }
                !badBody
            }
            if (badBody) disqualified += fnName
        }

        // 检查所有名称引用点：只允许作为「顶级独立表达式语句」的 FunctionCall target
        val standaloneCallTargets = mutableSetOf<AstNode>()
        fun collectStandaloneTargets(node: AstNode) {
            when (node) {
                is AstRoot -> {
                    var c = node.firstChild
                    while (c != null) { collectStandaloneTargets(c as AstNode); c = c.next }
                }
                is RhinoBlock, is Scope -> {
                    var c = node.firstChild
                    while (c != null) { collectStandaloneTargets(c as AstNode); c = c.next }
                }
                is FunctionNode -> node.body?.let(::collectStandaloneTargets)
                is IfStatement -> {
                    node.thenPart?.let(::collectStandaloneTargets)
                    node.elsePart?.let(::collectStandaloneTargets)
                }
                is ForLoop -> node.body?.let(::collectStandaloneTargets)
                is ForInLoop -> node.body?.let(::collectStandaloneTargets)
                is WhileLoop -> node.body?.let(::collectStandaloneTargets)
                is TryStatement -> {
                    node.tryBlock?.let(::collectStandaloneTargets)
                    node.catchClauses.forEach { it.body?.let(::collectStandaloneTargets) }
                }
                is ExpressionStatement -> {
                    val call = node.expression
                    if (call is FunctionCall && call.target is Name) {
                        standaloneCallTargets += call.target
                    }
                }
            }
        }
        topNodes.forEach(::collectStandaloneTargets)

        topNodes.forEach { top ->
            top.visit { node ->
                if (node is Name && node.identifier in fnDefs) {
                    val parent = node.parent
                    val isOwnDecl = parent is FunctionNode && parent.functionName === node
                    val isStandaloneCall = node in standaloneCallTargets
                    if (!isOwnDecl && !isStandaloneCall) {
                        disqualified += node.identifier
                    }
                }
                true
            }
        }

        // 收集原脚本已有标识符，防止拆分后生成的 `mod_<name>` 与源码冲突
        topNodes.forEach { top ->
            top.visit { node ->
                if (node is Name && node.identifier.startsWith("mod_")) {
                    reservedModuleCleanNames += node.identifier
                }
                true
            }
        }

        fnDefs.keys.forEach { fnName ->
            if (fnName in disqualified) return@forEach
            val cleaned = Js.moduleName(fnName)
            if (reservedModuleCleanNames.add(cleaned)) {
                eligibleTopFunctions += fnName
            }
        }
    }

    private fun convertStatementsWithComments(
        nodes: List<AstNode>,
        comments: List<Comment>,
        inNestedScope: Boolean
    ): List<Block> {
        if (comments.isEmpty()) return convertStatements(nodes, inNestedScope)
        val combined = mutableListOf<AstNode>()
        combined += nodes
        combined += comments
        combined.sortBy { it.absolutePosition }
        return convertStatements(combined, inNestedScope)
    }

    private fun convertStatements(nodes: List<AstNode>, inNestedScope: Boolean): List<Block> {
        val result = mutableListOf<Block>()
        val pendingRaw = StringBuilder()

        fun flushRaw() {
            val text = pendingRaw.toString().trimEnd()
            if (text.isNotBlank()) {
                result += newBlock("rawJs", mapOf("code" to ParamValue.Text(text)))
                rawCount++
            }
            pendingRaw.clear()
        }

        for (node in nodes) {
            if (node is Comment) {
                val txt = node.value.removePrefix("//").trim()
                if (pendingRaw.isNotEmpty()) {
                    pendingRaw.append(rawSlice(node)).append('\n')
                } else if (txt.isNotBlank()) {
                    result += newBlock("comment", mapOf("text" to ParamValue.Text(txt)))
                }
                continue
            }
            val block = convertOneStatement(node, inNestedScope)
            if (block != null) {
                flushRaw()
                result += block
                mappedCount++
            } else {
                val raw = rawSliceWithTrailingSemi(node).trimEnd()
                if (raw.isNotBlank()) pendingRaw.append(raw).append('\n')
            }
        }
        flushRaw()
        return result
    }

    private fun rawSliceWithTrailingSemi(node: AstNode): String {
        val start = node.absolutePosition
        val end = start + node.length
        if (start < 0 || end !in start..source.length) return node.toSource(0)
        val base = source.substring(start, end)
        if (base.trimEnd().endsWith(";")) return base
        var p = end
        while (p in 0 until source.length && (source[p] == ' ' || source[p] == '\t')) p++
        return if (p in 0 until source.length && source[p] == ';') "${base.trimEnd()};" else base
    }

    private fun convertOneStatement(node: AstNode, inNestedScope: Boolean): Block? = when (node) {
        is ExpressionStatement -> convertExpressionStatement(node.expression)
        is VariableDeclaration -> convertVariableDeclaration(node, inNestedScope)
        is IfStatement -> convertIf(node)
        is ForLoop -> convertForLoop(node)
        is ForInLoop -> convertForInLoop(node)
        is WhileLoop -> convertWhileLoop(node)
        is TryStatement -> convertTryStatement(node)
        else -> null
    }

    private fun convertExpressionStatement(expr: AstNode): Block? = when (expr) {
        is FunctionCall -> convertCall(expr)
        is Assignment -> convertAssignment(expr)
        else -> null
    }

    private fun convertAssignment(assign: Assignment): Block? {
        if (assign.type != Token.ASSIGN) return null
        val lhs = assign.left as? Name ?: return null
        val name = lhs.identifier
        if (!Diagnose.isJsIdentifier(name) || name in RESERVED_RUNTIME_NAMES) return null
        val rhs = rawExpr(assign.right).takeIf { it.isNotBlank() } ?: return null
        return newBlock("varAssign", mapOf("name" to ParamValue.Text(name), "expr" to ParamValue.Text(rhs)))
    }

    private fun convertVariableDeclaration(decl: VariableDeclaration, inNestedScope: Boolean): Block? {
        // 仅对 `let` 声明做积木转换；`var`（函数作用域提升）与 `const`（6.8+ 严格只读）保持原样 rawJs 防止语义漂移
        if (decl.type != Token.LET) return null
        if (decl.variables.size != 1) return null
        val v = decl.variables[0]
        val nameNode = v.target as? Name ?: return null
        val name = nameNode.identifier
        if (!Diagnose.isJsIdentifier(name) || name in RESERVED_RUNTIME_NAMES) return null
        val init = v.initializer ?: return if (inNestedScope) {
            newBlock("varSet", mapOf("name" to ParamValue.Text(name), "expr" to ParamValue.Text("undefined")))
        } else {
            null
        }
        // 识别常见绑定结果的读取语句
        val call = init as? FunctionCall
        if (call != null) {
            when (propChain(call.target)) {
                "currentPackage" -> if (call.arguments.isEmpty()) {
                    return newBlock("currentPkgVar", mapOf("name" to ParamValue.Text(name)))
                }
                "getClip" -> if (call.arguments.isEmpty()) {
                    return newBlock("clipGet", mapOf("name" to ParamValue.Text(name)))
                }
                "files.exists" -> strLiteral(call.arguments.singleOrNull())?.let { p ->
                    return newBlock("filesExistsVar", mapOf("var" to ParamValue.Text(name), "path" to ParamValue.Text(p)))
                }
                "ocr.recognizeText" -> {
                    val arg0 = call.arguments.singleOrNull() as? FunctionCall
                    if (arg0 != null && propChain(arg0.target) == "images.captureScreen" && arg0.arguments.isEmpty()) {
                        return newBlock("ocrText", mapOf("var" to ParamValue.Text(name)))
                    }
                }
            }
            // <selector>.exists() -> existsVar
            parseSelectorExists(call, name)?.let { return it }
            // AutoJs6 6.8.1 原生赋值语句（如 let _found = scrollUntil(...)）
            JsAstNative681.tryConvertVarInit(name, call, nativeHelpers)?.let { return it }
        }
        // 顶层裸 `let a = 1` 与反引号模板字符串保留为原样 rawJs，保持源码等价（如 `;` 拼接、多行模板串）
        if (!inNestedScope || rawSlice(decl).contains('`')) return null
        val rhs = rawExpr(init).takeIf { it.isNotBlank() } ?: return null
        return newBlock("varSet", mapOf("name" to ParamValue.Text(name), "expr" to ParamValue.Text(rhs)))
    }

    private fun parseSelectorExists(call: FunctionCall, varName: String): Block? {
        val pg = call.target as? PropertyGet ?: return null
        if (pg.property.identifier != "exists" || call.arguments.isNotEmpty()) return null
        val (by, value) = parseSelectorCall(pg.target) ?: return null
        return newBlock(
            "existsVar",
            mapOf("var" to ParamValue.Text(varName), "by" to ParamValue.Text(by), "value" to ParamValue.Text(value))
        )
    }

    private fun convertIf(stmt: IfStatement): Block {
        val cond = rawExpr(stmt.condition).ifBlank { "false" }
        val thenBlocks = convertStatements(statementsOf(stmt.thenPart), inNestedScope = true)
        val elseBlocks = stmt.elsePart?.let { convertStatements(statementsOf(it), inNestedScope = true) }.orEmpty()
        return newBlock("if", mapOf("cond" to ParamValue.Text(cond))).copy(
            children = buildMap {
                put("body", thenBlocks)
                if (elseBlocks.isNotEmpty()) put("else", elseBlocks)
            }
        )
    }

    private fun convertForLoop(loop: ForLoop): Block? {
        // 标准 `for (let i = 0; i < N; i++)`（仅转换 let 块级循环且上限为非负整数）
        val init = loop.initializer as? VariableDeclaration ?: return null
        if (init.type != Token.LET || init.variables.size != 1) return null
        val v = init.variables[0]
        val iterName = (v.target as? Name)?.identifier ?: return null
        if (!Diagnose.isJsIdentifier(iterName) || iterName in RESERVED_RUNTIME_NAMES) return null
        val startNum = (v.initializer as? NumberLiteral)?.number ?: return null
        if (startNum != 0.0) return null

        val cond = loop.condition as? InfixExpression ?: return null
        if (cond.type != Token.LT) return null
        val condVar = (cond.left as? Name)?.identifier ?: return null
        if (condVar != iterName) return null
        val countNum = (cond.right as? NumberLiteral)?.number ?: return null
        if (!countNum.isFinite() || countNum < 0.0 || countNum % 1.0 != 0.0) return null

        val incOk = when (val inc = loop.increment) {
            is UpdateExpression -> inc.operator == Token.INC && (inc.operand as? Name)?.identifier == iterName
            is UnaryExpression -> inc.type == Token.INC && (inc.operand as? Name)?.identifier == iterName
            else -> false
        }
        if (!incOk) return null

        val bodyBlocks = convertStatements(statementsOf(loop.body), inNestedScope = true)
        return newBlock(
            "forRange",
            mapOf("i" to ParamValue.Text(iterName), "n" to ParamValue.Num(countNum))
        ).copy(children = mapOf("body" to bodyBlocks))
    }

    private fun convertForInLoop(loop: ForInLoop): Block? {
        if (!loop.isForOf) return null
        // 只转换块级 `for (let x of list)`：积木生成的是 `for (let item of list)`，会新建
        // 循环变量。裸 `for (x of list)` 和 `for (var x of list)` 会把值写进外层/函数作用域
        // 变量（循环结束后仍可访问），`const` 则有不能重新赋值的保护；直接转成 forOf 会悄悄
        // 改变这些语义，因此一律保留原样 rawJs。
        val decl = loop.iterator as? VariableDeclaration ?: return null
        if (decl.type != Token.LET) return null
        val iterName = (decl.variables.singleOrNull()?.target as? Name)?.identifier ?: return null
        if (!Diagnose.isJsIdentifier(iterName)) return null
        val listExpr = rawExpr(loop.iteratedObject).takeIf { it.isNotBlank() } ?: return null
        val bodyBlocks = convertStatements(statementsOf(loop.body), inNestedScope = true)
        return newBlock(
            "forOf",
            mapOf("item" to ParamValue.Text(iterName), "list" to ParamValue.Text(listExpr))
        ).copy(children = mapOf("body" to bodyBlocks))
    }

    private fun convertWhileLoop(loop: WhileLoop): Block? {
        // 普通 `while (cond)` 没有显式上限，强转为 whileGuard(max=50) 会静默截断 >50 轮的合法循环，保持局部 rawJs
        return null
    }

    private fun convertTryStatement(stmt: TryStatement): Block? {
        if (stmt.finallyBlock != null || stmt.catchClauses.size != 1) return null
        val cc = stmt.catchClauses[0]
        if (cc.catchCondition != null) return null
        val errIdent = (cc.varName as? Name)?.identifier
        if (errIdent != null && errIdent in RESERVED_RUNTIME_NAMES) return null
        val errName = if (errIdent != null && Diagnose.isJsIdentifier(errIdent)) errIdent else "e"
        val tryBlocks = convertStatements(statementsOf(stmt.tryBlock), inNestedScope = true)
        val catchBlocks = convertStatements(statementsOf(cc.body), inNestedScope = true)
        return newBlock(
            "tryCatch",
            mapOf("err" to ParamValue.Text(errName))
        ).copy(children = mapOf("body" to tryBlocks, "catch" to catchBlocks))
    }

    private fun convertCall(call: FunctionCall): Block? {
        // 优先匹配已提取的顶层模块调用 `foo(...)`
        (call.target as? Name)?.identifier?.let { fnName ->
            moduleByOrigName[fnName]?.let { mod ->
                val argsRaw = call.arguments.joinToString(", ") { rawExpr(it) }
                return newBlock(
                    "moduleCall",
                    mapOf("module" to ParamValue.Text(mod.id), "args" to ParamValue.Text(argsRaw))
                )
            }
        }

        val chain = propChain(call.target)
        val args = call.arguments
        when (chain) {
            "sleep" -> numExprValue(args.singleOrNull())?.let { ms ->
                return newBlock("sleep", mapOf("ms" to ParamValue.Num(ms)))
            }
            "back" -> if (args.isEmpty()) return newBlock("pressBack")
            "home" -> if (args.isEmpty()) return newBlock("pressHome")
            "recents" -> if (args.isEmpty()) return newBlock("pressKey", mapOf("key" to ParamValue.Text("recents")))
            "notifications" -> if (args.isEmpty()) return newBlock("pressKey", mapOf("key" to ParamValue.Text("notifications")))
            "auto.waitFor" -> if (args.isEmpty()) return newBlock("autoWait")
            "console.show" -> if (args.isEmpty()) return newBlock("consoleShow")
            "exit" -> if (args.isEmpty()) return newBlock("exitScript")
            "toast" -> strLiteral(args.singleOrNull())?.let { t ->
                return newBlock("toast", mapOf("text" to ParamValue.Text(t)))
            }
            "log", "print", "console.log", "console.info", "console.warn", "console.error" -> {
                val arg = args.singleOrNull()
                if (arg != null) {
                    val lit = strLiteral(arg)
                    if (lit != null) {
                        return newBlock("log", mapOf("text" to ParamValue.Text(lit)))
                    } else if (arg is StringLiteral) {
                        // 含反斜杠转义的字符串字面量保持局部 rawJs，避免经由 logExpr 重新格式化引号
                        return null
                    } else {
                        val e = rawExpr(arg)
                        return if (e.isNotBlank()) newBlock("logExpr", mapOf("expr" to ParamValue.Text(e))) else null
                    }
                } else if (args.isNotEmpty()) {
                    // console.log("a", x) 这类多参数调用：表达式保留为 logExpr 输出全部参数
                    val e = args.joinToString(", ") { rawExpr(it) }
                    return if (e.isNotBlank()) newBlock("logExpr", mapOf("expr" to ParamValue.Text(e))) else null
                } else {
                    return null
                }
            }
            "app.launchPackage" -> strLiteral(args.singleOrNull())?.let { pkg ->
                return newBlock("launchPackage", mapOf("pkg" to ParamValue.Text(pkg), "wait" to ParamValue.Num(0.0)))
            }
            "app.openUrl" -> strLiteral(args.singleOrNull())?.let { u ->
                return newBlock("openUrl", mapOf("url" to ParamValue.Text(u)))
            }
            "app.kill" -> strLiteral(args.singleOrNull())?.let { pkg ->
                return newBlock("killApp", mapOf("pkg" to ParamValue.Text(pkg)))
            }
            "device.keepScreenOn" -> numExprValue(args.singleOrNull())?.let { ms ->
                return newBlock("keepScreenOn", mapOf("ms" to ParamValue.Num(ms)))
            }
            "device.vibrate" -> numExprValue(args.singleOrNull())?.let { ms ->
                return newBlock("vibrate", mapOf("ms" to ParamValue.Num(ms)))
            }
            "setClip" -> strLiteral(args.singleOrNull())?.let { t ->
                return newBlock("clipSet", mapOf("text" to ParamValue.Text(t)))
            }
            "swipe" -> if (args.size in 4..5) {
                val x1 = numExprValue(args[0])
                val y1 = numExprValue(args[1])
                val x2 = numExprValue(args[2])
                val y2 = numExprValue(args[3])
                val dur = if (args.size == 5) numExprValue(args[4]) else 400.0
                if (x1 != null && y1 != null && x2 != null && y2 != null && dur != null) {
                    return newBlock(
                        "swipe",
                        mapOf(
                            "x1" to ParamValue.Num(x1), "y1" to ParamValue.Num(y1),
                            "x2" to ParamValue.Num(x2), "y2" to ParamValue.Num(y2),
                            "dur" to ParamValue.Num(dur)
                        )
                    )
                }
            }
            "click" -> if (args.size == 2) {
                val x = numExprValue(args[0])
                val y = numExprValue(args[1])
                if (x != null && y != null) {
                    return newBlock("coordClick", mapOf("x" to ParamValue.Num(x), "y" to ParamValue.Num(y)))
                }
            }
            "files.write", "files.append" -> if (args.size == 2) {
                val p = strLiteral(args[0])
                val c = rawExpr(args[1])
                if (p != null && c.isNotBlank()) {
                    return newBlock(
                        "filesWrite",
                        mapOf(
                            "path" to ParamValue.Text(p),
                            "content" to ParamValue.Text(c),
                            "append" to ParamValue.Bool(chain == "files.append")
                        )
                    )
                }
            }
            "threads.start" -> {
                val fn = args.singleOrNull() as? FunctionNode
                if (fn != null && fn.params.isEmpty()) {
                    val bodyBlocks = convertStatements(statementsOf(fn.body), inNestedScope = true)
                    return newBlock("threadStart").copy(children = mapOf("body" to bodyBlocks))
                }
            }
        }

        // 优先匹配 AutoJs6 6.8.1 原生 Toolkit / Flow / Selector / Agent 调用
        JsAstNative681.tryConvertCall(chain, call, nativeHelpers)?.let { return it }

        // 链式控件调用：`text("x").findOne(3000).click()` / `.compass("p2").click()` / `.longClick()` / `.setText("y")`
        return parseUiActionCall(call)
    }

    private val nativeHelpers by lazy {
        JsAstNative681.Helpers(
            parseSelector = ::parseSelectorCall,
            strLiteral = ::strLiteral,
            numValue = ::numExprValue,
            rawExpr = ::rawExpr
        )
    }

    private fun parseUiActionCall(call: FunctionCall): Block? {
        val pg = call.target as? PropertyGet ?: return null
        val method = pg.property.identifier
        when (method) {
            "click", "longClick" -> {
                if (call.arguments.isNotEmpty()) return null
                var recv = pg.target
                var compass = ""
                if (recv is FunctionCall) {
                    val rPg = recv.target as? PropertyGet
                    if (rPg != null && rPg.property.identifier == "compass" && recv.arguments.size == 1) {
                        compass = strLiteral(recv.arguments[0]) ?: return null
                        recv = rPg.target
                    }
                }
                val (by, value, timeout) = parseFindSelector(recv) ?: return null
                return if (method == "click") {
                    newBlock(
                        "clickNode",
                        buildMap {
                            put("by", ParamValue.Text(by))
                            put("value", ParamValue.Text(value))
                            put("timeout", ParamValue.Num(timeout))
                            if (compass.isNotBlank()) put("compass", ParamValue.Text(compass))
                        }
                    )
                } else {
                    if (compass.isNotBlank()) return null
                    newBlock(
                        "longClickNode",
                        mapOf(
                            "by" to ParamValue.Text(by),
                            "value" to ParamValue.Text(value),
                            "timeout" to ParamValue.Num(timeout)
                        )
                    )
                }
            }
            "setText" -> {
                val inputText = strLiteral(call.arguments.singleOrNull()) ?: return null
                val (by, value, timeout) = parseFindSelector(pg.target) ?: return null
                if (timeout != 3000.0) return null
                return newBlock(
                    "setTextNode",
                    mapOf(
                        "by" to ParamValue.Text(by),
                        "value" to ParamValue.Text(value),
                        "text" to ParamValue.Text(inputText)
                    )
                )
            }
            "findOne" -> {
                val timeout = if (call.arguments.isEmpty()) 3000.0 else numExprValue(call.arguments.singleOrNull()) ?: return null
                val (by, value) = parseSelectorCall(pg.target) ?: return null
                return newBlock(
                    "waitText",
                    mapOf(
                        "by" to ParamValue.Text(by),
                        "value" to ParamValue.Text(value),
                        "timeout" to ParamValue.Num(timeout)
                    )
                )
            }
            else -> return null
        }
    }

    private fun parseFindSelector(node: AstNode): Triple<String, String, Double>? {
        val fc = node as? FunctionCall ?: return null
        val pg = fc.target as? PropertyGet ?: return null
        if (pg.property.identifier != "findOne") return null
        // 无参 `findOne()` 语义为无限阻塞等待，不能静默改为 `findOne(0)`；保留局部 rawJs
        if (fc.arguments.isEmpty()) return null
        val timeout = numExprValue(fc.arguments.singleOrNull()) ?: return null
        val (by, value) = parseSelectorCall(pg.target) ?: return null
        return Triple(by, value, timeout)
    }

    private fun parseSelectorCall(node: AstNode): Pair<String, String>? {
        val fc = node as? FunctionCall ?: return null
        val fnName = (fc.target as? Name)?.identifier ?: return null
        if (fnName !in SUPPORTED_SELECTOR_FNS) return null
        val value = strLiteral(fc.arguments.singleOrNull()) ?: return null
        return fnName to value
    }

    private fun statementsOf(node: AstNode?): List<AstNode> = when (node) {
        null -> emptyList()
        is RhinoBlock, is Scope -> {
            val out = mutableListOf<AstNode>()
            var c = node.firstChild
            while (c != null) {
                out += c as AstNode
                c = c.next
            }
            out
        }
        else -> listOf(node)
    }

    private fun propChain(node: AstNode?): String? = when (node) {
        is Name -> node.identifier
        is PropertyGet -> {
            val left = propChain(node.target) ?: return null
            "$left.${node.property.identifier}"
        }
        else -> null
    }

    private fun strLiteral(node: AstNode?): String? {
        val sl = node as? StringLiteral ?: return null
        if (rawSlice(sl).contains('\\')) return null
        return sl.value
    }

    private fun numExprValue(node: AstNode?): Double? = when (node) {
        null -> null
        is NumberLiteral -> node.number.takeIf { it.isFinite() }
        is UnaryExpression -> when (node.type) {
            Token.NEG -> numExprValue(node.operand)?.let { -it }
            Token.POS -> numExprValue(node.operand)
            else -> null
        }
        is ParenthesizedExpression -> numExprValue(node.expression)
        is InfixExpression -> {
            val l = numExprValue(node.left)
            val r = numExprValue(node.right)
            if (l == null || r == null) null
            else when (node.type) {
                Token.ADD -> (l + r).takeIf { it.isFinite() }
                Token.SUB -> (l - r).takeIf { it.isFinite() }
                Token.MUL -> (l * r).takeIf { it.isFinite() }
                Token.DIV -> if (r == 0.0) null else (l / r).takeIf { it.isFinite() }
                else -> null
            }
        }
        else -> null
    }

    private fun rawSlice(node: AstNode): String {
        val start = node.absolutePosition
        val end = start + node.length
        return if (start >= 0 && end in start..source.length) {
            source.substring(start, end)
        } else {
            node.toSource(0)
        }
    }

    private fun rawExpr(node: AstNode): String = rawSlice(node).trim()

    companion object {
        private val SUPPORTED_SELECTOR_FNS = setOf(
            "text", "desc", "content", "id", "textContains", "textMatch", "textMatches",
            "descContains", "descMatch", "descMatches", "contentContains", "contentMatch", "contentMatches",
            "idContains", "idMatch", "idMatches",
            "className", "classNameContains", "classNameMatch", "classNameMatches"
        )
        private val RESERVED_RUNTIME_NAMES = setOf("Kit", "\$kit")
    }
}
