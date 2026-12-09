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
import org.mozilla.javascript.ast.ForLoop
import org.mozilla.javascript.ast.FunctionCall
import org.mozilla.javascript.ast.FunctionNode
import org.mozilla.javascript.ast.KeywordLiteral
import org.mozilla.javascript.ast.Name
import org.mozilla.javascript.ast.NumberLiteral
import org.mozilla.javascript.ast.ParenthesizedExpression
import org.mozilla.javascript.ast.PropertyGet
import org.mozilla.javascript.ast.ReturnStatement
import org.mozilla.javascript.ast.Scope
import org.mozilla.javascript.ast.ThrowStatement
import org.mozilla.javascript.ast.UpdateExpression
import org.mozilla.javascript.ast.VariableDeclaration
import org.mozilla.javascript.ast.WhileLoop

private val imageAllocRe = Regex("""\bimages\.(?:read|load|clip|fromBase64)\s*\(""")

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
    fun hasExit(body: AstNode?): Boolean {
        if (body == null) return false
        var found = false
        body.visit { n ->
            if (found) return@visit false
            when (n) {
                is FunctionNode -> false
                is BreakStatement, is ReturnStatement, is ThrowStatement -> { found = true; false }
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
            is WhileLoop -> alwaysTrue(n.condition) && !hasExit(n.body)
            is DoLoop -> alwaysTrue(n.condition) && !hasExit(n.body)
            is ForLoop -> alwaysTrue(n.condition) && !hasExit(n.body)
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

    // 4) 图像对象未回收（真机长时间运行易 OOM）
    imageAllocRe.find(source)?.let { m ->
        if (!source.contains(".recycle(")) {
            out += LintFinding(
                source.substring(0, m.range.first).count { it == '\n' } + 1, "lint_image_recycle", Level.INFO,
                "读取/裁剪的图片没有 recycle()",
                "用完后调用 img.recycle()，循环里尤其重要",
                "图片占内存，不回收在真机上跑久了可能内存不足闪退。"
            )
        }
    }

    return out.sortedBy { it.line }
}
