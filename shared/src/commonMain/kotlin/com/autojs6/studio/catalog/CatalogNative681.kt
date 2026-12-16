package com.autojs6.studio.catalog

import com.autojs6.studio.model.Block
import com.autojs6.studio.model.ParamValue

/**
 * AutoJs6 6.8.1 原生积木注册表（Toolkit / Flow / Selector / Agent）。
 *
 * 拆分到独立文件以保持 Catalog.kt 行数处于 audit 预算内，并使所有 6.8.1 原生积木集中维护。
 * 所有生成的 JS 均直接调用 AutoJs6 6.8.1 原生 API，不依赖任何自定义内嵌运行时库。
 */
internal object CatalogNative681 {

    val BY: List<SelectOption> = listOf(
        SelectOption("text", "文本"),
        SelectOption("desc", "描述"),
        SelectOption("content", "文本或描述"),
        SelectOption("id", "id"),
        SelectOption("textContains", "文本包含"),
        SelectOption("textMatch", "文本正则(部分)"),
        SelectOption("textMatches", "文本正则(整串)"),
        SelectOption("descContains", "描述包含"),
        SelectOption("descMatch", "描述正则(部分)"),
        SelectOption("descMatches", "描述正则(整串)"),
        SelectOption("contentContains", "文本或描述包含"),
        SelectOption("contentMatch", "文本或描述正则(部分)"),
        SelectOption("contentMatches", "文本或描述正则(整串)"),
        SelectOption("idContains", "id 包含"),
        SelectOption("idMatch", "id 正则(部分)"),
        SelectOption("idMatches", "id 正则(整串)"),
        SelectOption("className", "类名"),
        SelectOption("classNameContains", "类名包含"),
        SelectOption("classNameMatch", "类名正则(部分)"),
        SelectOption("classNameMatches", "类名正则(整串)")
    )

    private val TARGET_BY_OPTIONS = listOf(
        SelectOption("textContains", "文本包含"),
        SelectOption("text", "文本精确"),
        SelectOption("descContains", "描述包含"),
        SelectOption("desc", "描述精确"),
        SelectOption("content", "文本或描述（纯文本）")
    )

    private val SCROLL_DIR_OPTIONS = listOf(
        SelectOption("down", "向下滚动（看下方）"),
        SelectOption("up", "向上滚动（看上方）"),
        SelectOption("left", "向左滚动"),
        SelectOption("right", "向右滚动")
    )

    private val SCROLL_METHOD_OPTIONS = listOf(
        SelectOption("action", "无障碍动作（推荐）"),
        SelectOption("gesture", "模拟手势")
    )

    private fun text(key: String, label: String, default: String = "") =
        ParamDef(key, label, ParamKind.TEXT, ParamValue.Text(default))

    private fun expr(key: String, label: String, default: String = "") =
        ParamDef(key, label, ParamKind.EXPR, ParamValue.Text(default))

    private fun num(key: String, label: String, default: Double) =
        ParamDef(key, label, ParamKind.NUMBER, ParamValue.Num(default))

    private fun sel(key: String, label: String, default: String, options: List<SelectOption>) =
        ParamDef(key, label, ParamKind.SELECT, ParamValue.Text(default), options)

    private fun code(key: String, label: String, default: String = "") =
        ParamDef(key, label, ParamKind.CODE, ParamValue.Text(default))

    private fun chk(key: String, label: String, default: Boolean) =
        ParamDef(key, label, ParamKind.CHECKBOX, ParamValue.Bool(default))

    private fun byParam(default: String = "textContains") = sel("by", "定位方式", default, Catalog.BY)

    fun register(
        def: (
            type: String,
            cat: String,
            name: String,
            params: List<ParamDef>,
            slots: List<SlotDef>,
            gen: (Block, GenContext) -> String
        ) -> Unit
    ) {
        def(
            "smartClick", "ui", "智能点击 {value}",
            listOf(
                byParam("textContains"),
                text("value", "值", "确定"),
                num("timeout", "等待超时(ms)", 5000.0),
                chk("climb", "向上寻可点父级", true),
                num("maxClimb", "最多寻父层数", 4.0),
                chk("gestureFallback", "不可点时手势兜底", true),
                text("compass", "相对路径(如 p2)", ""),
                code("expr", "或表达式", "")
            ),
            emptyList()
        ) { b, c ->
            val timeout = c.num(b, "timeout").toLong().coerceAtLeast(0L)
            val climb = c.value(b, "climb").asBool()
            val maxClimb = c.num(b, "maxClimb").toInt().coerceIn(0, 12)
            val gestureFallback = c.value(b, "gestureFallback").asBool()
            val compass = c.str(b, "compass").trim()
            val opts = buildList {
                if (timeout > 0L) add("timeout: $timeout")
                if (!climb) add("climb: false")
                if (climb && maxClimb != 4) add("maxClimb: $maxClimb")
                if (!gestureFallback) add("gestureFallback: false")
            }
            val optArg = if (opts.isEmpty()) "" else ", { ${opts.joinToString(", ")} }"
            if (compass.isEmpty()) {
                "smartClick(${c.selector(b)}$optArg);"
            } else {
                val anchor = c.newVar("anchor")
                val target = c.newVar("target")
                val waitMs = if (timeout > 0L) timeout else 3000L
                val clickOpts = buildList {
                    if (!climb) add("climb: false")
                    if (climb && maxClimb != 4) add("maxClimb: $maxClimb")
                    if (!gestureFallback) add("gestureFallback: false")
                }
                val clickOptArg = if (clickOpts.isEmpty()) "" else ", { ${clickOpts.joinToString(", ")} }"
                "let $anchor = ${c.selector(b)}.findOne($waitMs);\n" +
                    "let $target = $anchor ? ($anchor.compass(${c.quote(compass)}) || $anchor) : null;\n" +
                    "if ($target) { smartClick($target$clickOptArg); } else { log(\"未找到控件: \" + ${c.quote(c.str(b, "value"))}); }"
            }
        }

        def(
            "clickIfExists", "ui", "存在则点击 {value}",
            listOf(
                byParam("textContains"),
                text("value", "值", "关闭"),
                num("timeout", "等待超时(ms)", 1500.0),
                code("expr", "或表达式", "")
            ),
            emptyList()
        ) { b, c ->
            val timeout = c.num(b, "timeout").toLong().coerceAtLeast(0L)
            if (timeout > 0L) "clickIfExists(${c.selector(b)}, $timeout);"
            else "clickIfExists(${c.selector(b)});"
        }

        def(
            "clickAny", "ui", "任一命中即点 {targets}",
            listOf(
                text("targets", "候选文案（逗号分隔）", "跳过, 关闭, 以后再说"),
                sel("by", "匹配方式", "textContains", TARGET_BY_OPTIONS),
                num("timeout", "等待超时(ms)", 3000.0)
            ),
            emptyList()
        ) { b, c ->
            val arr = targetArrayJs(c.str(b, "targets"), c.str(b, "by"), c)
            val timeout = c.num(b, "timeout").toLong().coerceAtLeast(0L)
            if (timeout > 0L) "clickAny($arr, $timeout);" else "clickAny($arr);"
        }

        def(
            "scrollUntil", "ui", "滚动直到找到 {value}",
            listOf(
                byParam("textContains"),
                text("value", "值", "目标项"),
                sel("direction", "方向", "down", SCROLL_DIR_OPTIONS),
                num("maxSteps", "最大步数", 10.0),
                sel("method", "滚动方式", "action", SCROLL_METHOD_OPTIONS),
                num("timeout", "单步查找(ms)", 800.0),
                text("var", "结果变量", "_found"),
                code("expr", "或表达式", "")
            ),
            emptyList()
        ) { b, c ->
            val dir = c.str(b, "direction").ifBlank { "down" }
            val maxSteps = c.num(b, "maxSteps").toInt().coerceIn(1, 100)
            val method = c.str(b, "method").ifBlank { "action" }
            val timeout = c.num(b, "timeout").toLong().coerceAtLeast(0L)
            val varName = c.str(b, "var").trim()
            val opts = buildList {
                add("direction: ${c.quote(dir)}")
                add("maxSteps: $maxSteps")
                if (method != "action") add("method: ${c.quote(method)}")
                if (timeout > 0L) add("timeout: $timeout")
            }
            val call = "scrollUntil(${c.selector(b)}, { ${opts.joinToString(", ")} });"
            if (varName.isNotEmpty()) "let $varName = $call" else call
        }

        def(
            "typeInto", "ui", "智能输入 {value}",
            listOf(
                byParam("textContains"),
                text("value", "输入框定位", "搜索"),
                text("text", "输入内容", "AutoJs6"),
                chk("clear", "输入前清空", true),
                chk("submit", "输入后提交", false),
                chk("verify", "校验输入结果", true),
                num("timeout", "等待超时(ms)", 5000.0),
                code("expr", "或表达式", "")
            ),
            emptyList()
        ) { b, c ->
            val clear = c.value(b, "clear").asBool()
            val submit = c.value(b, "submit").asBool()
            val verify = c.value(b, "verify").asBool()
            val timeout = c.num(b, "timeout").toLong().coerceAtLeast(0L)
            val opts = buildList {
                if (!clear) add("clear: false")
                if (submit) add("submit: true")
                if (!verify) add("verify: false")
                if (timeout > 0L) add("timeout: $timeout")
            }
            val optArg = if (opts.isEmpty()) "" else ", { ${opts.joinToString(", ")} }"
            "typeInto(${c.selector(b)}, ${c.quote(c.str(b, "text"))}$optArg);"
        }

        def(
            "dismissPopups", "ui", "关闭干扰弹窗 {targets}",
            listOf(
                text("targets", "弹窗按钮（逗号分隔）", "跳过, 关闭, 暂不, 以后再说, 取消, 我知道了"),
                chk("once", "只关一次", false),
                num("maxRounds", "最多轮数", 3.0),
                num("timeout", "单轮超时(ms)", 800.0)
            ),
            emptyList()
        ) { b, c ->
            val arr = targetArrayJs(c.str(b, "targets"), "content", c)
            val once = c.value(b, "once").asBool()
            val maxRounds = c.num(b, "maxRounds").toInt().coerceIn(1, 20)
            val timeout = c.num(b, "timeout").toLong().coerceAtLeast(0L)
            val opts = buildList {
                add("once: $once")
                if (!once) add("maxRounds: $maxRounds")
                if (timeout > 0L) add("timeout: $timeout")
            }
            "dismissPopups($arr, { ${opts.joinToString(", ")} });"
        }

        def(
            "waitForStable", "ui", "等待界面稳定 {value}",
            listOf(
                byParam("textContains"),
                text("value", "值", "首页"),
                num("timeout", "超时(ms)", 8000.0),
                code("expr", "或表达式", "")
            ),
            emptyList()
        ) { b, c ->
            val timeout = c.num(b, "timeout").toLong().coerceAtLeast(500L)
            "waitForStable(${c.selector(b)}, $timeout).sync();"
        }

        def(
            "waitForGone", "ui", "等待控件消失 {value}",
            listOf(
                byParam("textContains"),
                text("value", "值", "加载中"),
                num("timeout", "超时(ms)", 10000.0),
                code("expr", "或表达式", "")
            ),
            emptyList()
        ) { b, c ->
            val timeout = c.num(b, "timeout").toLong().coerceAtLeast(500L)
            "waitForGone(${c.selector(b)}, $timeout).sync();"
        }

        def(
            "launchAndWait", "app", "启动并等待就绪 {pkg}",
            listOf(
                text("pkg", "应用包名或名称", "com.tencent.mm"),
                num("timeout", "超时(ms)", 10000.0),
                chk("bringToFront", "已在后台时拉回前台", true)
            ),
            emptyList()
        ) { b, c ->
            val pkg = c.str(b, "pkg").ifBlank { "com.tencent.mm" }
            val timeout = c.num(b, "timeout").toLong().coerceAtLeast(1000L)
            val bring = c.value(b, "bringToFront").asBool()
            val opts = buildList {
                add("timeout: $timeout")
                if (!bring) add("bringToFront: false")
            }
            "launchAndWait(${c.quote(pkg)}, { ${opts.joinToString(", ")} });"
        }

        def(
            "backUntil", "gesture", "连续返回直到 {value}",
            listOf(
                byParam("textContains"),
                text("value", "目标标志", "首页"),
                num("maxTimes", "最多返回次数", 5.0),
                num("delay", "每次间隔(ms)", 600.0),
                code("expr", "或表达式", "")
            ),
            emptyList()
        ) { b, c ->
            val maxTimes = c.num(b, "maxTimes").toInt().coerceIn(1, 30)
            val delay = c.num(b, "delay").toLong().coerceAtLeast(100L)
            "backUntil(${c.selector(b)}, { maxTimes: $maxTimes, delay: $delay });"
        }

        def(
            "backToApp", "app", "返回至应用 {pkg}",
            listOf(
                text("pkg", "应用包名或名称", "com.tencent.mm"),
                num("maxTimes", "最多返回次数", 5.0),
                num("delay", "每次间隔(ms)", 600.0)
            ),
            emptyList()
        ) { b, c ->
            val pkg = c.str(b, "pkg").ifBlank { "com.tencent.mm" }
            val maxTimes = c.num(b, "maxTimes").toInt().coerceIn(1, 30)
            val delay = c.num(b, "delay").toLong().coerceAtLeast(100L)
            "backToApp(${c.quote(pkg)}, { maxTimes: $maxTimes, delay: $delay });"
        }

        def(
            "toggleNode", "ui", "切换开关 {value}",
            listOf(
                byParam("textContains"),
                text("value", "开关名称", "通知"),
                chk("checked", "目标状态（开）", true),
                num("timeout", "等待超时(ms)", 5000.0),
                code("expr", "或表达式", "")
            ),
            emptyList()
        ) { b, c ->
            val checked = c.value(b, "checked").asBool()
            val timeout = c.num(b, "timeout").toLong().coerceAtLeast(0L)
            if (timeout > 0L) "toggle(${c.selector(b)}, $checked, { timeout: $timeout });"
            else "toggle(${c.selector(b)}, $checked);"
        }

        def(
            "selectClick", "ui", "选择器表达式点击 {query}",
            listOf(
                text("query", "select() 语法", "text=\"确定\" clickable"),
                num("timeout", "等待超时(ms)", 5000.0)
            ),
            emptyList()
        ) { b, c ->
            val query = c.str(b, "query").trim().ifBlank { "clickable" }
            val timeout = c.num(b, "timeout").toLong().coerceAtLeast(0L)
            if (timeout > 0L) "smartClick(select(${c.quote(query)}), { timeout: $timeout });"
            else "smartClick(select(${c.quote(query)}));"
        }

        def(
            "agentResult", "debug", "上报 Agent 结果",
            listOf(expr("expr", "JSON 结果表达式", "{ ok: true }")),
            emptyList()
        ) { b, c ->
            val e = c.str(b, "expr").trim().ifBlank { "{ ok: true }" }
            "ai.agent.result($e);"
        }
    }

    private val TARGET_SPLIT_RE = Regex("[,，;；|\\n]+")

    private fun targetArrayJs(raw: String, by: String, c: GenContext): String {
        val items = raw.split(TARGET_SPLIT_RE).map { it.trim() }.filter { it.isNotEmpty() }
            .ifEmpty { listOf("关闭") }
        return "[" + items.joinToString(", ") { item ->
            when (by) {
                "text" -> "text(${c.quote(item)})"
                "textContains" -> "textContains(${c.quote(item)})"
                "desc" -> "desc(${c.quote(item)})"
                "descContains" -> "descContains(${c.quote(item)})"
                else -> c.quote(item)
            }
        } + "]"
    }
}
