package com.autojs6.studio.catalog

import com.autojs6.studio.model.Block
import com.autojs6.studio.model.ParamValue

/**
 * The block catalogue: every draggable statement/container plus the AutoJs6 code it emits.
 * Only APIs confirmed in AutoJs6 docs / MCP tools are included; anything needing a plugin
 * is deliberately absent so generated scripts never reference a missing API.
 */
private val KIT_ID_UNSAFE_RE = Regex("[^A-Za-z0-9_-]")

// ===================== 护栏运行时（aj6_kit） =====================
internal fun Catalog.defKit() {
    val matchOpts = listOf(
        SelectOption("contains", "包含"),
        SelectOption("eq", "精确等于"),
        SelectOption("regex", "正则")
    )
    val byOpts = listOf(
        SelectOption("text", "文本 (text)"),
        SelectOption("desc", "描述 (desc)")
    )
    val resultOpts = listOf(
        SelectOption("auto", "自动判定（有未完成报 WARN）"),
        SelectOption("success", "强制成功 (SUCCESS)"),
        SelectOption("warn", "警告 (WARN)"),
        SelectOption("failed", "失败 (FAILED)")
    )

    def(
        "kitBoot", "kit", "初始化护栏运行时 {name}",
        listOf(
            text("pkg", "目标包名", "com.jingdong.app.mall"),
            text("name", "脚本名称", "京东任务"),
            num("maxRuntimeMs", "总超时毫秒", 900000.0),
            // N-M9：导入 IR 时原样保存的 policy JSON。只能在默认护栏基础上加严（见 KitPolicy）
            text("policyJson", "附加护栏策略 (JSON，可空)", "")
        )
    ) { b, c ->
        val pkg = c.quote(c.str(b, "pkg").ifEmpty { "com.jingdong.app.mall" })
        val rawName = c.str(b, "name").ifEmpty { "京东任务" }
        val name = c.quote(rawName)
        // N-L6：id 用于日志文件名（'jdstudio_'+id+'.log'）：只留 [A-Za-z0-9_-] 防路径穿越 / 控制字符，滤空时用 "kit" 兜底。
        val safeId = rawName.replace(KIT_ID_UNSAFE_RE, "").ifEmpty { "kit" }
        val idLit = c.quote(safeId)
        val maxMs = c.num(b, "maxRuntimeMs").toLong().let { if (it <= 0) 900000L else it }
        (
            listOf(
                "var \$kit = Kit.boot({",
                "  id: $idLit, name: $name, pkg: $pkg,",
                "  policy: {"
            ) +
                KitPolicy.renderJs(c.str(b, "policyJson"), maxMs) +
                listOf("  }", "});")
        ).joinToString("\n")
    }

    def("kitLaunch", "kit", "护栏拉起目标 App 并等前台") { _, _ ->
        listOf(
            "if (!\$kit.launch()) {",
            "  \$kit.log(\"FAILED 未能将目标 App 拉到前台\");",
            "  \$kit.finish(\"failed\");",
            "  exit();",
            "}"
        ).joinToString("\n")
    }

    def(
        "kitEnsureForeground", "kit", "检测是否跳转到其他 App 并拉回",
        listOf(num("waitMs", "等待前台毫秒", 8000.0))
    ) { b, c ->
        val waitMs = c.num(b, "waitMs").toLong().let { if (it <= 0) 8000L else it }
        listOf(
            "if (!\$kit.isFg()) {",
            "  \$kit.log(\"已跳转到其他 App（当前 \" + \$kit.curPkg() + \"），拉回目标 App\");",
            "  \$kit.recoverForeground({ waitMs: $waitMs });",
            "}",
            "\$kit.guard();"
        ).joinToString("\n")
    }

    def(
        "kitOpenDeepLink", "kit", "深链直达并等前台就绪",
        listOf(text("url", "深链地址", "openapp.jdmobile://virtual"))
    ) { b, c ->
        val url = c.quote(c.str(b, "url"))
        listOf(
            "if (!\$kit.openDeepLink($url)) {",
            "  \$kit.log(\"FAILED 深链打开失败或超时\");",
            "  \$kit.finish(\"failed\");",
            "  exit();",
            "}"
        ).joinToString("\n")
    }

    def("kitGuard", "kit", "执行风控与危险页拦截检查") { _, _ ->
        listOf(
            "if (!\$kit.guard()) {",
            "  \$kit.log(\"风控或超时触发，安全停止\");",
            "  \$kit.finish(\"failed\");",
            "  exit();",
            "}"
        ).joinToString("\n")
    }

    def(
        "kitWaitFor", "kit", "护栏等待可见控件 {value}",
        listOf(
            sel("by", "定位方式", "text", byOpts),
            sel("match", "匹配模式", "contains", matchOpts),
            text("value", "目标文案", "天天签到"),
            num("timeoutMs", "超时毫秒", 15000.0)
        )
    ) { b, c ->
        val by = c.quote(c.str(b, "by").ifEmpty { "text" })
        val match = c.quote(c.str(b, "match").ifEmpty { "contains" })
        val value = c.quote(c.str(b, "value"))
        val ms = c.num(b, "timeoutMs").toLong().let { if (it <= 0) 15000L else it }
        listOf(
            "if (!\$kit.waitFor({ by: $by, match: $match, value: $value, filters: { inScreen: true } }, $ms)) {",
            "  \$kit.log(\"未等到控件: \" + $value);",
            "  \$kit.reportLeftover($value);",
            "  \$kit.stat(\"failed\");",
            "  if (\$kit.overBudget() || \$kit.atRisk()) { \$kit.finish(\"failed\"); exit(); }",
            "}"
        ).joinToString("\n")
    }

    def(
        "kitClick", "kit", "护栏安全点击 {value}（bounds 中心）",
        listOf(
            sel("by", "定位方式", "text", byOpts),
            sel("match", "匹配模式", "contains", matchOpts),
            text("value", "目标文案", "去完成"),
            text("compass", "相对路径(如 p2)", "")
        )
    ) { b, c ->
        val by = c.quote(c.str(b, "by").ifEmpty { "text" })
        val match = c.quote(c.str(b, "match").ifEmpty { "contains" })
        val value = c.quote(c.str(b, "value"))
        val compass = c.str(b, "compass").trim()
        val compassPart = if (compass.isEmpty()) "" else ", compass: ${c.quote(compass)}"
        val rVar = c.newVar("r")
        listOf(
            "var $rVar = \$kit.click({ by: $by, match: $match, value: $value$compassPart, filters: { inScreen: true } });",
            "if (!$rVar || !$rVar.ok) {",
            "  if ($rVar && ($rVar.reason === \"guard\" || $rVar.reason === \"abort\")) { \$kit.finish(\"failed\"); exit(); }",
            "  if ($rVar && $rVar.reason === \"skip\") { \$kit.log(\"⤼ 跳过需人工任务: \" + $value); }",
            "  else { \$kit.reportLeftover($value); \$kit.stat(\"failed\"); }",
            "}"
        ).joinToString("\n")
    }

    def(
        "kitWaitCountdown", "kit", "等倒计时归零 + {graceSec}s 余量后返回",
        listOf(
            num("minDwellSec", "无倒计时保底秒数", 12.0),
            num("graceSec", "归零后余量秒数", 2.0)
        )
    ) { b, c ->
        val minSec = c.num(b, "minDwellSec").toLong().let { if (it <= 0) 12L else it }
        val graceSec = c.num(b, "graceSec").toLong().let { if (it < 0) 2L else it }
        val cdVar = c.newVar("cd")
        listOf(
            "var $cdVar = \$kit.waitCountdown({ fallbackDwellMs: ${minSec * 1000L}, graceMs: ${graceSec * 1000L} });",
            // R-4：返回 null 既可能是「没看到返回按钮」也可能是「护栏拦截」；后者必须停，不能继续导航
            "if (!$cdVar) { if (\$kit.overBudget() || \$kit.atRisk()) { \$kit.finish(\"failed\"); exit(); } \$kit.backToBean(); }"
        ).joinToString("\n")
    }

    def("kitSwipeUp", "kit", "护栏列表上滑一屏（清缓存）") { _, _ ->
        "\$kit.swipe([0.5, 0.78, 0.5, 0.28], 420);"
    }

    def(
        "kitSwipe", "kit", "护栏滑动 ({x1},{y1}) → ({x2},{y2})",
        listOf(
            num("x1", "x1", 540.0), num("y1", "y1", 1600.0),
            num("x2", "x2", 540.0), num("y2", "y2", 600.0), num("dur", "时长", 420.0)
        )
    ) { b, c ->
        val coords = listOf("x1", "y1", "x2", "y2").joinToString(", ") { c.num(b, it).toLong().toString() }
        val dur = c.num(b, "dur").toLong().let { if (it <= 0) 420 else it }
        "\$kit.swipePx($coords, $dur);"
    }

    def(
        "kitBack", "kit", "护栏返回并清缓存",
        listOf(chk("dismissLeave", "自动关闭挽留弹窗", true))
    ) { b, _ ->
        if (b.params["dismissLeave"]?.asBool() != false) {
            "\$kit.back({ dismissLeave: true });"
        } else {
            "\$kit.back();"
        }
    }

    def(
        "kitBackToBean", "kit", "护栏返回任务页（最多 {tries} 次）",
        listOf(num("tries", "最多重试次数", 4.0))
    ) { b, c ->
        val tries = c.num(b, "tries").toLong().coerceIn(1L, 10L)
        "\$kit.backToBean({ tries: $tries });"
    }

    def(
        "kitTaskLoop", "kit", "护栏动态任务循环（最多 {maxRounds} 轮）",
        listOf(
            text("taskButtons", "任务按钮词（逗号分隔）", "去完成,去浏览,逛一逛,去逛逛"),
            text("claimButtons", "领奖按钮词（逗号分隔）", "领取奖励,开心收下,立即领取"),
            num("maxRounds", "最多循环轮数", 12.0),
            num("defaultDwellSec", "默认停留秒数", 12.0),
            num("graceSec", "倒计时余量秒数", 2.0)
        )
    ) { b, c ->
        val tasks = c.str(b, "taskButtons")
            .split(',', '，')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .ifEmpty { listOf("去完成", "去浏览", "逛一逛") }
        val claims = c.str(b, "claimButtons")
            .split(',', '，')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .ifEmpty { listOf("领取奖励", "开心收下", "立即领取") }
        val maxRounds = c.num(b, "maxRounds").toLong().coerceIn(1L, 50L)
        val dwellMs = c.num(b, "defaultDwellSec").toLong().let { if (it <= 0) 12L else it } * 1000L
        val graceMs = c.num(b, "graceSec").toLong().let { if (it < 0) 2L else it } * 1000L
        val taskArr = tasks.joinToString(", ", "[", "]") { c.quote(it) }
        val claimArr = claims.joinToString(", ", "[", "]") { c.quote(it) }
        val seenVar = c.newVar("seen")
        val emptyVar = c.newVar("empty")
        val roundVar = c.newVar("round")
        val claimVar = c.newVar("claim")
        val listVar = c.newVar("tasks")
        val pickVar = c.newVar("task")
        val idxVar = c.newVar("ti")
        val cdVar = c.newVar("cd")
        listOf(
            "var $seenVar = {};",
            "var $emptyVar = 0;",
            "for (var $roundVar = 0; $roundVar < $maxRounds; $roundVar++) {",
            "  if (!\$kit.guard()) { \$kit.finish(\"failed\"); exit(); }",
            "  \$kit.invalidate();",
            "  var $claimVar = \$kit.findOne({ by: \"desc-or-text\", match: \"contains\", candidates: $claimArr, filters: { inScreen: true } });",
            "  if ($claimVar) {",
            "    \$kit.tapNode($claimVar, $claimVar.t || $claimVar.d || \"领奖\");",
            "    \$kit.stat(\"acted\");",
            "    $emptyVar = 0;",
            "    continue;",
            "  }",
            "  var $listVar = \$kit.probe({ by: \"desc-or-text\", match: \"contains\", candidates: $taskArr, filters: { inScreen: true }, dwellScan: {} });",
            "  var $pickVar = null;",
            "  for (var $idxVar = 0; $idxVar < $listVar.length; $idxVar++) {",
            "    if (!$seenVar[$listVar[$idxVar].key]) { $pickVar = $listVar[$idxVar]; break; }",
            "  }",
            "  if (!$pickVar) {",
            "    $emptyVar++;",
            "    if ($emptyVar >= 3) { \$kit.log(\"  · 连续滑屏未发现新任务，结束任务循环\"); break; }",
            "    \$kit.swipe([0.5, 0.78, 0.5, 0.28], 420);",
            "    continue;",
            "  }",
            "  $emptyVar = 0;",
            "  $seenVar[$pickVar.key] = true;",
            "  \$kit.log(\"  ▶ 动态执行任务：\" + $pickVar.label);",
            "  if (\$kit.tapNode($pickVar.raw, $pickVar.label)) {",
            "    var $cdVar = \$kit.waitCountdown({ dwellSec: $pickVar.dwellSec, fallbackDwellMs: $dwellMs, graceMs: $graceMs });",
            "    if (!$cdVar) { if (\$kit.overBudget() || \$kit.atRisk()) { \$kit.finish(\"failed\"); exit(); } \$kit.backToBean(); }",
            "    \$kit.stat(\"acted\");",
            "  }",
            "}"
        ).joinToString("\n")
    }

    def(
        "kitFinish", "kit", "护栏收尾汇总（{result}）",
        listOf(sel("result", "结束状态", "auto", resultOpts))
    ) { b, c ->
        val res = c.str(b, "result").ifEmpty { "auto" }
        if (res == "auto") "\$kit.finish();" else "\$kit.finish(${c.quote(res)});"
    }
}

// ===================== 导入的原生代码 =====================
/**
 * Verbatim AutoJs6 script. Used when a script imported from `.js` contains constructs the
 * block catalogue cannot express (helper functions, `ocr.detect()`, `app.startActivity`…):
 * keeping the source as one block guarantees the imported project behaves exactly like the
 * original instead of silently dropping code we failed to map.
 */
