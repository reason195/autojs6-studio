package com.autojs6.studio.diagnose

import org.mozilla.javascript.CompilerEnvirons
import org.mozilla.javascript.Context
import org.mozilla.javascript.EvaluatorException
import org.mozilla.javascript.Parser
import org.mozilla.javascript.Token
import org.mozilla.javascript.ast.Assignment
import org.mozilla.javascript.ast.AstNode
import org.mozilla.javascript.ast.Block as RhinoBlock
import org.mozilla.javascript.ast.BreakStatement
import org.mozilla.javascript.ast.ContinueStatement
import org.mozilla.javascript.ast.DoLoop
import org.mozilla.javascript.ast.EmptyExpression
import org.mozilla.javascript.ast.EmptyStatement
import org.mozilla.javascript.ast.ExpressionStatement
import org.mozilla.javascript.ast.ForLoop
import org.mozilla.javascript.ast.FunctionCall
import org.mozilla.javascript.ast.FunctionNode
import org.mozilla.javascript.ast.KeywordLiteral
import org.mozilla.javascript.ast.LabeledStatement
import org.mozilla.javascript.ast.Loop
import org.mozilla.javascript.ast.Name
import org.mozilla.javascript.ast.NumberLiteral
import org.mozilla.javascript.ast.ParenthesizedExpression
import org.mozilla.javascript.ast.PropertyGet
import org.mozilla.javascript.ast.ReturnStatement
import org.mozilla.javascript.ast.Scope
import org.mozilla.javascript.ast.StringLiteral
import org.mozilla.javascript.ast.ThrowStatement
import org.mozilla.javascript.ast.UpdateExpression
import org.mozilla.javascript.ast.VariableDeclaration
import org.mozilla.javascript.ast.WhileLoop

// 覆盖 AutoJs6 6.8.1 ImagesModule 中会分配新 ImageWrapper 的调用（不含复用缓冲区的 captureScreen()）
private val imageAllocRe = Regex(
    """\bimages\.(?:read|imread|load|copy|clip|fromBase64|fromBytes|invert|grayscale|threshold|inRange|interval|blur|gaussianBlur|medianBlur|bilateralFilter|resize|scale|rotate|cvtColor|concat)\s*\("""
)
private val REGEX_META_RE = Regex("""[\^$.*+?\[\](){}|\\]""")
private val UI_MODE_DIRECTIVE_RE = Regex("""^\s*["']ui["']\s*;?""", RegexOption.MULTILINE)
private val MATCHES_SELECTOR_FNS = setOf("textMatches", "descMatches", "contentMatches", "idMatches", "classNameMatches", "packageNameMatches")
private val UI_THREAD_BLOCKING_FNS = setOf(
    "sleep", "waitForPackage", "waitForActivity",
    "smartClick", "smartClickBounds", "clickIfExists", "clickAny", "findAny",
    "scrollUntil", "typeInto", "dismissPopups", "collectList",
    "launchAndWait", "backUntil", "backToApp", "toggle"
)
private val UI_THREAD_BLOCKING_METHODS = setOf("findOne", "waitFor", "untilFind", "untilFindOne")

internal actual fun lintScriptOrNull(source: String): List<LintFinding>? {
    val env = CompilerEnvirons().apply {
        languageVersion = Context.VERSION_ES6
        isRecordingComments = false
    }
    val root = try {
        Parser(env).parse(source, "studio.js", 1)
    } catch (e: EvaluatorException) {
        return listOf(
            LintFinding(
                e.lineNumber().coerceAtLeast(1), "lint_syntax", Level.ERROR,
                "生成的脚本有语法错误", e.details().orEmpty(),
                "脚本在手机上会直接无法启动，请检查对应积木里的原始 JS 或参数。"
            )
        )
    } catch (_: Throwable) {
        return null
    }

    val out = mutableListOf<LintFinding>()
    fun lineOf(n: AstNode): Int {
        var c: AstNode? = n
        while (c != null && c.lineno <= 0) c = c.parent
        return c?.lineno?.coerceAtLeast(1) ?: 1
    }
    fun ownerOf(n: AstNode): Any = n.enclosingFunction ?: root

    // 1) const 重赋值（同一函数作用域内近似判断）
    val consts = HashMap<Any, MutableSet<String>>()
    root.visit { n ->
        if (n is VariableDeclaration && n.isConst) {
            n.variables.forEach { v ->
                (v.target as? Name)?.let { consts.getOrPut(ownerOf(n)) { mutableSetOf() }.add(it.identifier) }
            }
        }
        true
    }
    if (consts.isNotEmpty()) root.visit { n ->
        val target = when (n) {
            is Assignment -> n.left
            is UpdateExpression -> n.operand
            else -> null
        }
        if (target is Name && consts[ownerOf(n)]?.contains(target.identifier) == true) {
            out += LintFinding(
                lineOf(n), "lint_const_reassign", Level.ERROR,
                "给 const 常量「${target.identifier}」重新赋值",
                "把声明改成 let，或换一个新变量名",
                "常量声明后不能再改，运行到这一行会直接报错停止。"
            )
        }
        true
    }

    // 2) return/throw/break/continue 之后的不可达语句
    root.visit { n ->
        if (n is RhinoBlock || n is Scope) {
            var terminated = false
            for (c in n) {
                val child = c as? AstNode ?: continue
                if (terminated && child !is FunctionNode && child !is EmptyStatement) {
                    out += LintFinding(
                        lineOf(child), "lint_unreachable", Level.WARN,
                        "这里的代码永远不会执行",
                        "它前面已经 return / throw / break / continue 了，检查是否放错了位置",
                        "前一句已经跳出，这一段写了也不会跑。"
                    )
                    break
                }
                if (child is ReturnStatement || child is ThrowStatement ||
                    child is BreakStatement || child is ContinueStatement
                ) terminated = true
            }
        }
        true
    }

    // 3) 恒真且无出口的循环
    fun alwaysTrue(e: AstNode?): Boolean = when (e) {
        null, is EmptyExpression -> true
        is KeywordLiteral -> e.type == Token.TRUE
        is NumberLiteral -> e.number != 0.0
        is ParenthesizedExpression -> alwaysTrue(e.expression)
        else -> false
    }
    // 标签名 -> 标签所标记语句的区间。注意 outer: inner: while(...) 的多个 Label 共享同一个 statement，
    // 取 statement 的区间比取 LabeledStatement 自身的区间更精确（不会把外层循环尾部算进内层标签）。
    val labelRanges = mutableMapOf<String, MutableList<Pair<Int, Int>>>()
    root.visit { x ->
        if (x is LabeledStatement) {
            val st = x.statement
            if (st != null) {
                val r = st.position to (st.position + st.length)
                x.labels.forEach { l -> labelRanges.getOrPut(l.name) { mutableListOf() }.add(r) }
            }
        }
        true
    }
    fun hasExit(body: AstNode?, loopStart: Int, loopEnd: Int): Boolean {
        if (body == null) return false
        // 嵌套循环里的无标签 break 只结束内层循环；continue 只跳过本次迭代，永远不算循环出口；
        // 带标签的 break outer 只要能跳到包住当前循环的标签语句，就能结束当前循环；
        // return / throw / exit() 无论嵌多深都能结束外层循环，仍然算出口。
        val nestedLoops = mutableListOf<Pair<Int, Int>>()
        fun collectLoops(n: AstNode) {
            n.visit { x ->
                if (x !== body && x is Loop) {
                    nestedLoops += x.position to (x.position + x.length)
                }
                true
            }
        }
        collectLoops(body)
        fun inNested(pos: Int) = nestedLoops.any { (b, e) -> pos in b until e }
        var found = false
        body.visit { n ->
            if (found) return@visit false
            when (n) {
                is FunctionNode -> false
                is ReturnStatement, is ThrowStatement -> { found = true; false }
                is BreakStatement -> {
                    val lbl = n.breakLabel?.identifier
                    val exits = if (lbl.isNullOrEmpty()) {
                        !inNested(n.position)
                    } else {
                        labelRanges[lbl].orEmpty().any { (s, e) -> s <= loopStart && e >= loopEnd }
                    }
                    if (exits) { found = true; false } else true
                }
                is FunctionCall -> {
                    val t = n.target
                    if ((t is Name && t.identifier == "exit") ||
                        (t is PropertyGet && t.property.identifier in setOf("exit", "stop", "interrupt"))
                    ) found = true
                    true
                }
                else -> true
            }
        }
        return found
    }
    root.visit { n ->
        val endless = when (n) {
            is WhileLoop -> alwaysTrue(n.condition) && !hasExit(n.body, n.position, n.position + n.length)
            is DoLoop -> alwaysTrue(n.condition) && !hasExit(n.body, n.position, n.position + n.length)
            is ForLoop -> alwaysTrue(n.condition) && !hasExit(n.body, n.position, n.position + n.length)
            else -> false
        }
        if (endless) out += LintFinding(
            lineOf(n), "lint_endless_loop", Level.WARN,
            "循环条件恒为真且没有出口",
            "循环体里没有 break / return / throw / exit()，脚本会一直跑下去",
            "这个循环永远停不下来，只能手动结束脚本。"
        )
        true
    }

    // 4) AutoJs6 6.8.1 运行时陷阱检测：
    //    a) 无超时 findOne() / findOne(0) 会永久阻塞脚本线程（UiSelector.kt:241）
    //    b) "ui"; 模式下顶层直接调阻塞 API 会直接抛 IllegalStateException（UiSelector.kt:247 / ToolkitApi.kt:121）
    //    c) *Matches 传入不含正则元字符的普通词（AutoJs6 6.8.1 已弃用 *Matches 推荐 *Match）
    val isUiMode = UI_MODE_DIRECTIVE_RE.containsMatchIn(source.take(400))
    var reportedUiBlock = false
    var reportedUnboundedFind = false
    root.visit { n ->
        if (n is FunctionCall) {
            val target = n.target
            val fnName = (target as? Name)?.identifier
            val methodName = (target as? PropertyGet)?.property?.identifier

            if (!reportedUnboundedFind && methodName == "findOne") {
                val noTimeout = n.arguments.isEmpty() ||
                    (n.arguments.size == 1 && (n.arguments[0] as? NumberLiteral)?.number?.let { it <= 0.0 } == true)
                if (noTimeout) {
                    reportedUnboundedFind = true
                    out += LintFinding(
                        lineOf(n), "lint_unbounded_find_one", Level.WARN,
                        "findOne() 未设超时，找不到控件时会永久卡死",
                        "改为 findOne(3000) 或改用 AutoJs6 6.8.1 的 smartClick / waitForVisible",
                        "没设超时上限时，一旦页面变化就会一直干等不退出。"
                    )
                }
            }

            if (isUiMode && !reportedUiBlock && n.enclosingFunction == null) {
                val blockedName = when {
                    fnName != null && fnName in UI_THREAD_BLOCKING_FNS -> fnName
                    methodName != null && methodName in UI_THREAD_BLOCKING_METHODS -> methodName
                    else -> null
                }
                if (blockedName != null) {
                    reportedUiBlock = true
                    out += LintFinding(
                        lineOf(n), "lint_ui_thread_blocking", Level.ERROR,
                        "UI 模式主线程直接调用了阻塞接口 $blockedName()",
                        "请把 $blockedName() 放进 threads.start(...) 子线程或改用异步 flow 链调用",
                        "带 \"ui\"; 头的脚本运行在主线程，直接阻塞会被 AutoJs6 立即报错拦截。"
                    )
                }
            }

            val matchCallName = fnName ?: methodName
            if (matchCallName != null && matchCallName in MATCHES_SELECTOR_FNS && n.arguments.size == 1) {
                val lit = (n.arguments[0] as? StringLiteral)?.value
                if (!lit.isNullOrBlank() && !REGEX_META_RE.containsMatchIn(lit)) {
                    val suggested = matchCallName.removeSuffix("s")
                    out += LintFinding(
                        lineOf(n), "lint_matches_whole_string", Level.INFO,
                        "$matchCallName(\"$lit\") 要求整串完全匹配",
                        "AutoJs6 6.8.1 推荐改用 $suggested(\"$lit\")（支持子串正则）或 ${matchCallName.removeSuffix("Matches")}Contains(\"$lit\")",
                        "带 s 的 Matches 必须从头到尾一字不差才会命中，多一个标点或空格就会落空。"
                    )
                }
            }
        }
        true
    }

    // 5) 图像对象未回收（真机长时间运行易 OOM）
    imageAllocRe.find(source)?.let { m ->
        if (!source.contains(".recycle(")) {
            out += LintFinding(
                source.substring(0, m.range.first).count { it == '\n' } + 1, "lint_image_recycle", Level.INFO,
                "读取/裁剪/处理后的图片没有 recycle()",
                "用完后调用 img.recycle()，循环里尤其重要",
                "图片占内存，不回收在真机上跑久了可能内存不足闪退。"
            )
        }
    }

    return out.sortedBy { it.line }
}
