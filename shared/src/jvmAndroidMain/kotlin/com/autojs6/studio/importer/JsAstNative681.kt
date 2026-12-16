package com.autojs6.studio.importer

import com.autojs6.studio.model.Block
import com.autojs6.studio.model.ParamValue
import com.autojs6.studio.model.newBlock
import org.mozilla.javascript.Token
import org.mozilla.javascript.ast.ArrayLiteral
import org.mozilla.javascript.ast.AstNode
import org.mozilla.javascript.ast.FunctionCall
import org.mozilla.javascript.ast.KeywordLiteral
import org.mozilla.javascript.ast.Name
import org.mozilla.javascript.ast.ObjectLiteral
import org.mozilla.javascript.ast.ObjectProperty
import org.mozilla.javascript.ast.PropertyGet
import org.mozilla.javascript.ast.StringLiteral

/**
 * AutoJs6 6.8.1 原生 Toolkit / Flow / Selector / Agent 调用的 Rhino AST 导入器扩展。
 *
 * 独立于 JsAstImporter.kt 保持文件规模可控，支持将生成的 6.8.1 原生代码无损往返导回可视化积木。
 */
internal object JsAstNative681 {

    internal class Helpers(
        val parseSelector: (AstNode) -> Pair<String, String>?,
        val strLiteral: (AstNode?) -> String?,
        val numValue: (AstNode?) -> Double?,
        val rawExpr: (AstNode) -> String
    )

    fun tryConvertCall(chain: String?, call: FunctionCall, h: Helpers): Block? {
        val args = call.arguments
        when (chain) {
            "smartClick", "automator.smartClick" -> {
                val target = args.getOrNull(0) ?: return null
                val opts = readObj(args.getOrNull(1), h)
                val selectQuery = parseSelectDslCall(target, h)
                if (selectQuery != null) {
                    return newBlock(
                        "selectClick",
                        buildMap {
                            put("query", ParamValue.Text(selectQuery))
                            opts.num("timeout")?.let { put("timeout", ParamValue.Num(it)) }
                        }
                    )
                }
                val (by, value) = h.parseSelector(target) ?: return null
                return newBlock(
                    "smartClick",
                    buildMap {
                        put("by", ParamValue.Text(by))
                        put("value", ParamValue.Text(value))
                        opts.num("timeout")?.let { put("timeout", ParamValue.Num(it)) }
                        opts.bool("climb")?.let { put("climb", ParamValue.Bool(it)) }
                        opts.num("maxClimb")?.let { put("maxClimb", ParamValue.Num(it)) }
                        opts.bool("gestureFallback")?.let { put("gestureFallback", ParamValue.Bool(it)) }
                    }
                )
            }

            "clickIfExists", "automator.clickIfExists" -> {
                val (by, value) = h.parseSelector(args.getOrNull(0) ?: return null) ?: return null
                val timeout = h.numValue(args.getOrNull(1)) ?: readObj(args.getOrNull(1), h).num("timeout")
                return newBlock(
                    "clickIfExists",
                    buildMap {
                        put("by", ParamValue.Text(by))
                        put("value", ParamValue.Text(value))
                        timeout?.let { put("timeout", ParamValue.Num(it)) }
                    }
                )
            }

            "clickAny", "automator.clickAny" -> {
                val arr = args.getOrNull(0) as? ArrayLiteral ?: return null
                val (by, targets) = parseTargetArray(arr, h) ?: return null
                val timeout = h.numValue(args.getOrNull(1)) ?: readObj(args.getOrNull(1), h).num("timeout")
                return newBlock(
                    "clickAny",
                    buildMap {
                        put("targets", ParamValue.Text(targets.joinToString(", ")))
                        put("by", ParamValue.Text(by))
                        timeout?.let { put("timeout", ParamValue.Num(it)) }
                    }
                )
            }

            "scrollUntil", "automator.scrollUntil" -> return buildScrollUntil(args, varName = "", h = h)

            "typeInto", "automator.typeInto" -> {
                if (args.size < 2) return null
                val (by, value) = h.parseSelector(args[0]) ?: return null
                val text = h.strLiteral(args[1]) ?: return null
                val opts = readObj(args.getOrNull(2), h)
                return newBlock(
                    "typeInto",
                    buildMap {
                        put("by", ParamValue.Text(by))
                        put("value", ParamValue.Text(value))
                        put("text", ParamValue.Text(text))
                        opts.bool("clear")?.let { put("clear", ParamValue.Bool(it)) }
                        opts.bool("submit")?.let { put("submit", ParamValue.Bool(it)) }
                        opts.bool("verify")?.let { put("verify", ParamValue.Bool(it)) }
                        opts.num("timeout")?.let { put("timeout", ParamValue.Num(it)) }
                    }
                )
            }

            "dismissPopups", "automator.dismissPopups" -> {
                val arr = args.getOrNull(0) as? ArrayLiteral ?: return null
                val (_, targets) = parseTargetArray(arr, h) ?: return null
                val opts = readObj(args.getOrNull(1), h)
                return newBlock(
                    "dismissPopups",
                    buildMap {
                        put("targets", ParamValue.Text(targets.joinToString(", ")))
                        opts.bool("once")?.let { put("once", ParamValue.Bool(it)) }
                        opts.num("maxRounds")?.let { put("maxRounds", ParamValue.Num(it)) }
                        opts.num("timeout")?.let { put("timeout", ParamValue.Num(it)) }
                    }
                )
            }

            "launchAndWait", "automator.launchAndWait" -> {
                val pkg = h.strLiteral(args.getOrNull(0)) ?: return null
                val opts = readObj(args.getOrNull(1), h)
                val timeout = h.numValue(args.getOrNull(1)) ?: opts.num("timeout")
                return newBlock(
                    "launchAndWait",
                    buildMap {
                        put("pkg", ParamValue.Text(pkg))
                        timeout?.let { put("timeout", ParamValue.Num(it)) }
                        opts.bool("bringToFront")?.let { put("bringToFront", ParamValue.Bool(it)) }
                    }
                )
            }

            "backUntil", "automator.backUntil" -> {
                val (by, value) = h.parseSelector(args.getOrNull(0) ?: return null) ?: return null
                val opts = readObj(args.getOrNull(1), h)
                val maxTimes = h.numValue(args.getOrNull(1)) ?: opts.num("maxTimes")
                return newBlock(
                    "backUntil",
                    buildMap {
                        put("by", ParamValue.Text(by))
                        put("value", ParamValue.Text(value))
                        maxTimes?.let { put("maxTimes", ParamValue.Num(it)) }
                        opts.num("delay")?.let { put("delay", ParamValue.Num(it)) }
                    }
                )
            }

            "backToApp", "automator.backToApp" -> {
                val pkg = h.strLiteral(args.getOrNull(0)) ?: return null
                val opts = readObj(args.getOrNull(1), h)
                val maxTimes = h.numValue(args.getOrNull(1)) ?: opts.num("maxTimes")
                return newBlock(
                    "backToApp",
                    buildMap {
                        put("pkg", ParamValue.Text(pkg))
                        maxTimes?.let { put("maxTimes", ParamValue.Num(it)) }
                        opts.num("delay")?.let { put("delay", ParamValue.Num(it)) }
                    }
                )
            }

            "toggle", "automator.toggle" -> {
                if (args.size < 2) return null
                val (by, value) = h.parseSelector(args[0]) ?: return null
                val checked = boolLiteral(args[1]) ?: return null
                val opts = readObj(args.getOrNull(2), h)
                return newBlock(
                    "toggleNode",
                    buildMap {
                        put("by", ParamValue.Text(by))
                        put("value", ParamValue.Text(value))
                        put("checked", ParamValue.Bool(checked))
                        opts.num("timeout")?.let { put("timeout", ParamValue.Num(it)) }
                    }
                )
            }

            "ai.agent.result" -> {
                val arg = args.singleOrNull() ?: return null
                val expr = h.rawExpr(arg)
                if (expr.isBlank()) return null
                return newBlock("agentResult", mapOf("expr" to ParamValue.Text(expr)))
            }
        }

        // `waitForStable(sel, timeout).sync()` / `waitForGone(sel, timeout).sync()`
        val pg = call.target as? PropertyGet
        if (pg != null && pg.property.identifier == "sync" && args.isEmpty()) {
            val inner = pg.target as? FunctionCall ?: return null
            val innerFn = (inner.target as? Name)?.identifier ?: return null
            val blockType = when (innerFn) {
                "waitForStable" -> "waitForStable"
                "waitForGone", "waitForHidden" -> "waitForGone"
                else -> return null
            }
            val (by, value) = h.parseSelector(inner.arguments.getOrNull(0) ?: return null) ?: return null
            val timeout = h.numValue(inner.arguments.getOrNull(1))
            return newBlock(
                blockType,
                buildMap {
                    put("by", ParamValue.Text(by))
                    put("value", ParamValue.Text(value))
                    timeout?.let { put("timeout", ParamValue.Num(it)) }
                }
            )
        }
        return null
    }

    /** 支持 `let _found = scrollUntil(...)` 形式声明导入为 `scrollUntil` 积木。 */
    fun tryConvertVarInit(varName: String, init: AstNode?, h: Helpers): Block? {
        val call = init as? FunctionCall ?: return null
        val name = when (val t = call.target) {
            is Name -> t.identifier
            is PropertyGet -> if ((t.target as? Name)?.identifier == "automator") "automator.${t.property.identifier}" else null
            else -> null
        }
        if (name != "scrollUntil" && name != "automator.scrollUntil") return null
        return buildScrollUntil(call.arguments, varName = varName, h = h)
    }

    private fun buildScrollUntil(args: List<AstNode>, varName: String, h: Helpers): Block? {
        val (by, value) = h.parseSelector(args.getOrNull(0) ?: return null) ?: return null
        val opts = readObj(args.getOrNull(1), h)
        return newBlock(
            "scrollUntil",
            buildMap {
                put("by", ParamValue.Text(by))
                put("value", ParamValue.Text(value))
                opts.str("direction")?.let { put("direction", ParamValue.Text(it)) }
                opts.num("maxSteps")?.let { put("maxSteps", ParamValue.Num(it)) }
                opts.str("method")?.let { put("method", ParamValue.Text(it)) }
                opts.num("timeout")?.let { put("timeout", ParamValue.Num(it)) }
                put("var", ParamValue.Text(varName))
            }
        )
    }

    private fun parseSelectDslCall(node: AstNode, h: Helpers): String? {
        val fc = node as? FunctionCall ?: return null
        if ((fc.target as? Name)?.identifier != "select") return null
        return h.strLiteral(fc.arguments.singleOrNull())
    }

    private fun parseTargetArray(arr: ArrayLiteral, h: Helpers): Pair<String, List<String>>? {
        if (arr.elements.isEmpty()) return null
        var inferredBy: String? = null
        val values = mutableListOf<String>()
        for (el in arr.elements) {
            val lit = h.strLiteral(el)
            if (lit != null) {
                if (inferredBy == null) inferredBy = "content"
                else if (inferredBy != "content") return null
                values += lit
                continue
            }
            val sel = h.parseSelector(el) ?: return null
            if (inferredBy == null) inferredBy = sel.first
            else if (inferredBy != sel.first) return null
            values += sel.second
        }
        return (inferredBy ?: "content") to values
    }

    private fun boolLiteral(node: AstNode?): Boolean? = when (node) {
        is KeywordLiteral -> when (node.type) {
            Token.TRUE -> true
            Token.FALSE -> false
            else -> null
        }
        else -> null
    }

    private class ObjOpts(private val map: Map<String, AstNode>, private val h: Helpers) {
        fun str(key: String): String? = h.strLiteral(map[key])
        fun num(key: String): Double? = h.numValue(map[key])
        fun bool(key: String): Boolean? = boolLiteral(map[key])
    }

    private fun readObj(node: AstNode?, h: Helpers): ObjOpts {
        val ol = node as? ObjectLiteral ?: return ObjOpts(emptyMap(), h)
        val out = LinkedHashMap<String, AstNode>()
        for (prop in ol.elements) {
            if (prop !is ObjectProperty) continue
            val key = when (val left = prop.key) {
                is Name -> left.identifier
                is StringLiteral -> left.value
                else -> continue
            }
            out[key] = prop.value
        }
        return ObjOpts(out, h)
    }
}
