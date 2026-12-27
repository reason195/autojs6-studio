package com.autojs6.studio.step

import com.autojs6.studio.catalog.Catalog
import com.autojs6.studio.model.Block
import com.autojs6.studio.model.Ids
import com.autojs6.studio.model.ParamValue
import com.autojs6.studio.model.Project
import com.autojs6.studio.model.newBlock

/**
 * 交互式单步识别-生成：用户在被自动化 App 上一步步点，每次点击都
 *  ① 真实下发到手机（bridge.uiClick），让目标 App 翻到下一屏；
 *  ② 在 App 里记下「这一步点了什么 / 插了什么模板动作」，攒成脚本。
 *
 * 每一步都既能回放（真机点击）又能落成积木（生成脚本），两种用途共用一份数据。
 */
@kotlinx.serialization.Serializable
sealed interface StepEntry {
    val id: String
    val label: String

    /** 转成脚本积木：节点点击 → 等它可见再点它；模板动作 → 对应该动作的积木序列。 */
    fun toBlocks(): List<Block>
}

/**
 * 选节点时记住的一条候选锚点方案：
 * 选错锚点后可在「⑤ 审查生成」页直接原地切换，无需返回重录整套流程。
 */
@kotlinx.serialization.Serializable
data class SavedAnchorOption(
    val title: String,
    val strategy: String,
    val by: String,              // "text" | "desc"
    val match: String = "contains", // "contains" | "eq" | "regex"
    val value: String,
    val compass: String = "",
    val uniqueOnScreen: Boolean = true,
    val description: String = ""
) {
    fun matchesStep(step: NodeTapStep): Boolean =
        by == step.by &&
            match == step.match &&
            value == step.value &&
            compass == step.compass
}

/** 用户点了识别列表里的某个可点按钮：真实点击它，并记下「点这个按钮」。 */
@kotlinx.serialization.Serializable
data class NodeTapStep(
    override val id: String,
    val by: String,   // "text" | "desc"
    val value: String,
    val pkg: String = "",
    /** 自身不可点时的 AutoJs6 compass 寻父路径（如 "p2" / "k"），空串表示直接点击。 */
    val compass: String = "",
    /** 匹配模式："contains"（默认，抗尾缀变化）| "eq"（精确等于）| "regex"（正则）。 */
    val match: String = "contains",
    /** 选节点时记住的备选锚点方案列表；供「审查生成」页直接原地重选。 */
    val anchorOptions: List<SavedAnchorOption> = emptyList()
) : StepEntry {
    override val label: String get() {
        val clean = value.trim().ifEmpty { value }
        val base = "点「$clean」"
        val tags = buildList {
            if (compass.isNotBlank()) add(compass)
            if (match == "eq") add("精确")
            else if (match == "regex") add("正则")
        }
        return if (tags.isEmpty()) base else "$base（${tags.joinToString(" · ")}）"
    }

    override fun toBlocks(): List<Block> {
        val isDesc = by == "desc"
        val effectiveBy = when (match) {
            "eq" -> if (isDesc) "desc" else "text"
            "regex" -> if (isDesc) "descMatch" else "textMatch"
            else -> if (isDesc) "descContains" else "textContains"
        }
        return listOf(
            newBlock(
                "smartClick",
                buildMap {
                    put("by", ParamValue.Text(effectiveBy))
                    put("value", ParamValue.Text(value))
                    put("timeout", ParamValue.Num(12000.0))
                    put("climb", ParamValue.Bool(true))
                    put("gestureFallback", ParamValue.Bool(true))
                    if (compass.isNotBlank()) put("compass", ParamValue.Text(compass))
                }
            )
        )
    }
}

/** 从已有点击步骤构造一组实用的默认锚点备选方案（适用于画布/脚本/模板导入的步骤）。 */
fun buildFallbackAnchorOptions(
    by: String,
    match: String,
    value: String,
    compass: String
): List<SavedAnchorOption> {
    if (value.isBlank()) return emptyList()
    val normBy = if (by == "desc") "desc" else "text"
    val normMatch = when (match) {
        "eq", "regex", "contains" -> match
        else -> "contains"
    }
    val otherBy = if (normBy == "desc") "text" else "desc"
    val otherMatch = if (normMatch == "eq") "contains" else "eq"
    val clean = value.trim().ifEmpty { value }
    val raw = buildList {
        add(
            SavedAnchorOption(
                title = "当前方案 · ${if (normBy == "desc") "描述" else "文本"}${if (normMatch == "eq") "精确" else if (normMatch == "regex") "正则" else "包含"}「$clean」",
                strategy = "current",
                by = normBy,
                match = normMatch,
                value = value,
                compass = compass,
                description = if (compass.isBlank()) "直接点击当前定位节点" else "定位后沿 $compass 寻父点击"
            )
        )
        if (!compass.startsWith("k")) {
            add(
                SavedAnchorOption(
                    title = "抗改版自动寻父 (k4) · 「$clean」",
                    strategy = "anti_redesign_k",
                    by = normBy,
                    match = normMatch,
                    value = value,
                    compass = "k4",
                    description = "向上最多 4 层找最近可点击容器，布局层级微调不失效"
                )
            )
        }
        if (compass.isNotBlank()) {
            add(
                SavedAnchorOption(
                    title = "直接点击自身 · 「$clean」",
                    strategy = "direct_self",
                    by = normBy,
                    match = normMatch,
                    value = value,
                    compass = "",
                    description = "去掉寻父路径，直接点击文字/描述所在节点"
                )
            )
        }
        add(
            SavedAnchorOption(
                title = "${if (otherMatch == "eq") "精确匹配" else "包含匹配"} · 「$clean」",
                strategy = "toggle_match",
                by = normBy,
                match = otherMatch,
                value = value,
                compass = compass,
                description = if (otherMatch == "eq") "仅完整一致时命中，避免误点包含相同字词的按钮" else "包含即命中，兼容按钮后带计数或倒计时尾缀"
            )
        )
        add(
            SavedAnchorOption(
                title = "改按${if (otherBy == "desc") "无障碍描述 (desc)" else "可见文本 (text)"} · 「$clean」",
                strategy = "toggle_by",
                by = otherBy,
                match = normMatch,
                value = value,
                compass = compass,
                description = "部分图片/自定义按钮把文案写在 ${if (otherBy == "desc") "contentDescription" else "text"} 上"
            )
        )
    }
    val seen = LinkedHashSet<String>()
    return raw.filter { seen.add("${it.by}|${it.match}|${it.value}|${it.compass}") }
}

/** 从 Project（画布 / 模板 / 示例 / JS 脚本导入结果）还原出的分步搭建包。 */
data class ImportedStepBundle(
    val targetPkg: String,
    val targetApp: String,
    val entries: List<StepEntry>,
    val sourceName: String
)

/** rawJs 里的 `launch("京东")` / `app.launchApp(...)` / `launchPackage(...)`：取出要启动的 App。 */
private val LAUNCH_CALL_RE = Regex("""(?:app\.)?launch(?:App|Package)?\s*\(\s*['"]([^'"]+)['"]\s*\)""")

private val KNOWN_APP_NAME_TO_PKG: Map<String, String> = mapOf(
    "微信" to "com.tencent.mm",
    "淘宝" to "com.taobao.taobao",
    "京东" to "com.jingdong.app.mall",
    "抖音" to "com.ss.android.ugc.aweme",
    "支付宝" to "com.eg.android.AlipayGphone",
    "快手" to "com.smile.gifmaker",
    "美团" to "com.sankuai.meituan",
    "拼多多" to "com.xunmeng.pinduoduo",
    "小红书" to "com.xingin.xhs",
    "哔哩哔哩" to "tv.danmaku.bili",
    "b站" to "tv.danmaku.bili",
    "浏览器" to "com.android.browser"
)

private val KNOWN_PKG_TO_APP_NAME: Map<String, String> = mapOf(
    "com.tencent.mm" to "微信",
    "com.taobao.taobao" to "淘宝",
    "com.jingdong.app.mall" to "京东",
    "com.ss.android.ugc.aweme" to "抖音",
    "com.eg.android.AlipayGphone" to "支付宝",
    "com.smile.gifmaker" to "快手",
    "com.sankuai.meituan" to "美团",
    "com.xunmeng.pinduoduo" to "拼多多",
    "com.xingin.xhs" to "小红书",
    "tv.danmaku.bili" to "哔哩哔哩",
    "com.android.browser" to "浏览器"
)

private fun Block.textParam(key: String): String =
    (params[key] as? ParamValue.Text)?.value.orEmpty()

private fun Block.numParam(key: String): Double? =
    (params[key] as? ParamValue.Num)?.value

private fun mapUiSelectorBy(rawBy: String): Pair<String, String>? = when (rawBy) {
    "text" -> "text" to "eq"
    "textContains" -> "text" to "contains"
    "textMatch", "textMatches" -> "text" to "regex"
    "desc" -> "desc" to "eq"
    "descContains" -> "desc" to "contains"
    "descMatch", "descMatches" -> "desc" to "regex"
    else -> null
}

private fun describeBlockForStep(block: Block): String {
    val def = Catalog.byType(block.type)
    val base = if (def != null) Catalog.cleanName(def).ifBlank { block.type } else block.type
    return when (block.type) {
        "sleep" -> {
            val ms = block.numParam("ms")?.toLong() ?: 1000L
            if (ms >= 1000L && ms % 1000L == 0L) "等 ${ms / 1000L} 秒" else "等 ${ms}ms"
        }
        "pressBack" -> "控键 · 按返回键"
        "pressHome" -> "控键 · 回到桌面"
        "pressKey" -> "控键 · ${block.textParam("key").ifBlank { "按键" }}"
        "swipe" -> {
            val y1 = block.numParam("y1") ?: 0.0
            val y2 = block.numParam("y2") ?: 0.0
            if (y1 > y2) "手势 · 页面下滑" else if (y1 < y2) "手势 · 页面上滑" else "手势 · 滑动屏幕"
        }
        "swipeUpList" -> "手势 · 上滑列表"
        "kitOpenDeepLink", "openUrl" -> {
            val url = block.textParam("url").trim()
            if (url.isNotBlank()) "打开深链 · ${url.take(36)}" else "打开深链"
        }
        "setTextNode" -> {
            val v = block.textParam("value").trim()
            val t = block.textParam("text").trim()
            if (v.isNotBlank() || t.isNotBlank()) "输入「${t.take(18)}」到「${v.take(16)}」" else base
        }
        "toast" -> {
            val t = block.textParam("text").trim()
            if (t.isNotBlank()) "提示「${t.take(24)}」" else base
        }
        "log" -> {
            val t = block.textParam("text").trim()
            if (t.isNotBlank()) "日志「${t.take(24)}」" else base
        }
        "coordClick" -> {
            val x = block.numParam("x")?.toInt() ?: 0
            val y = block.numParam("y")?.toInt() ?: 0
            "点坐标 ($x, $y)"
        }
        "launchPackage" -> "打开应用 · ${block.textParam("pkg").ifBlank { base }}"
        "launchApp" -> "打开应用 · ${block.textParam("name").ifBlank { block.textParam("app").ifBlank { base } }}"
        "forRange" -> {
            val times = block.numParam("n")?.toInt()
            if (times != null) "循环执行（${times} 次）" else base
        }
        "rawJs" -> {
            val firstLine = block.textParam("code").lineSequence().firstOrNull { it.isNotBlank() }?.trim().orEmpty()
            if (firstLine.isNotBlank()) "JS：${firstLine.take(32)}" else "自定义 JS 片段"
        }
        else -> {
            val hint = listOf("value", "text", "name", "pkg", "msg", "url")
                .firstNotNullOfOrNull { k -> block.textParam(k).trim().takeIf { it.isNotBlank() } }
            if (hint != null && !base.contains(hint)) "$base · ${hint.take(24)}" else base
        }
    }
}

/**
 * 将任意 [Project]（画布当前工程、模板、示例、或 JS 脚本导入生成的工程）还原为分步搭建可编辑步骤。
 * - 自动提取目标包名/应用名；
 * - 跳过首尾分步骨架自动补齐的 `autoWait` / `kitBoot` / 开场 `kitLaunch` / 开场 `kitGuard` / `kitFinish`；
 * - 将 `kitWaitFor + kitClick` 或 `waitText + clickNode` 配对折叠为可换锚点的 [NodeTapStep]；
 * - 其余积木原样包装为 [TemplateStep]，确保逻辑零丢失且可再生成。
 */
fun projectToStepEntries(project: Project, sourceName: String = ""): ImportedStepBundle {
    val body = project.root.children["body"].orEmpty()
    var targetPkg = ""
    var targetApp = ""

    fun inspectTarget(blocks: List<Block>) {
        for (b in blocks) {
            when (b.type) {
                "kitBoot" -> {
                    val pkg = b.textParam("pkg").trim()
                    if (pkg.isNotBlank() && targetPkg.isBlank()) targetPkg = pkg
                    val name = b.textParam("name").trim().removePrefix("交互 · ").trim()
                    if (name.isNotBlank() && targetApp.isBlank()) targetApp = name
                }
                "launchPackage", "launchAndWait" -> {
                    val raw = b.textParam("pkg").trim()
                    if (raw.isNotBlank()) {
                        val mappedPkg = KNOWN_APP_NAME_TO_PKG[raw.lowercase()] ?: KNOWN_APP_NAME_TO_PKG[raw]
                        if (mappedPkg != null) {
                            if (targetPkg.isBlank()) targetPkg = mappedPkg
                            if (targetApp.isBlank()) targetApp = raw
                        } else if (targetPkg.isBlank()) {
                            targetPkg = raw
                        }
                    }
                }
                "launchApp" -> {
                    val app = b.textParam("name").ifBlank { b.textParam("app") }.trim()
                    if (app.isNotBlank() && targetApp.isBlank()) targetApp = app
                    if (targetPkg.isBlank()) {
                        KNOWN_APP_NAME_TO_PKG[app.lowercase()]?.let { targetPkg = it }
                            ?: KNOWN_APP_NAME_TO_PKG[app]?.let { targetPkg = it }
                    }
                }
                "kitOpenDeepLink", "openUrl" -> {
                    val url = b.textParam("url").lowercase()
                    if (targetPkg.isBlank() && (url.contains("jdmobile") || url.contains(".jd.com"))) {
                        targetPkg = "com.jingdong.app.mall"
                        if (targetApp.isBlank()) targetApp = "京东"
                    }
                }
                "rawJs" -> {
                    val code = b.textParam("code")
                    if (targetPkg.isBlank() && code.isNotBlank()) {
                        val m = LAUNCH_CALL_RE.find(code)
                        val raw = m?.groupValues?.getOrNull(1)?.trim().orEmpty()
                        if (raw.isNotBlank()) {
                            val mappedPkg = KNOWN_APP_NAME_TO_PKG[raw.lowercase()] ?: KNOWN_APP_NAME_TO_PKG[raw]
                            if (mappedPkg != null) {
                                targetPkg = mappedPkg
                                if (targetApp.isBlank()) targetApp = raw
                            } else if (raw.contains('.')) {
                                targetPkg = raw
                            } else if (targetApp.isBlank()) {
                                targetApp = raw
                            }
                        }
                    }
                }
                else -> {
                    if (b.type.startsWith("jd") && targetPkg.isBlank()) {
                        targetPkg = "com.jingdong.app.mall"
                        if (targetApp.isBlank()) targetApp = "京东"
                    }
                }
            }
            b.children.values.forEach { childList -> inspectTarget(childList) }
        }
    }
    inspectTarget(body)
    if (targetApp.isBlank() && targetPkg.isNotBlank()) {
        targetApp = KNOWN_PKG_TO_APP_NAME[targetPkg].orEmpty()
    }

    val entries = mutableListOf<StepEntry>()
    var skippedOpeningLaunch = false
    var skippedOpeningGuard = false
    var i = 0
    while (i < body.size) {
        val b = body[i]
        val next = body.getOrNull(i + 1)
        when {
            b.type == "autoWait" || b.type == "kitBoot" || b.type == "kitFinish" -> {
                i++
            }
            b.type == "kitLaunch" && !skippedOpeningLaunch && entries.isEmpty() -> {
                skippedOpeningLaunch = true
                i++
            }
            b.type == "kitGuard" && skippedOpeningLaunch && !skippedOpeningGuard && entries.isEmpty() -> {
                skippedOpeningGuard = true
                i++
            }
            (b.type == "launchPackage" || b.type == "launchApp" || b.type == "launchAndWait") && !skippedOpeningLaunch && entries.isEmpty() && targetPkg.isNotBlank() -> {
                skippedOpeningLaunch = true
                i++
            }
            b.type == "dismissPopups" && skippedOpeningLaunch && !skippedOpeningGuard && entries.isEmpty() -> {
                skippedOpeningGuard = true
                i++
            }
            // AutoJs6 6.8.1 原生 smartClick -> NodeTapStep（可换锚点）
            b.type == "smartClick" &&
                b.textParam("expr").isBlank() &&
                b.textParam("value").isNotBlank() &&
                mapUiSelectorBy(b.textParam("by").ifBlank { "textContains" }) != null -> {
                val (by, match) = mapUiSelectorBy(b.textParam("by").ifBlank { "textContains" })!!
                val value = b.textParam("value")
                val compass = b.textParam("compass").trim()
                entries += NodeTapStep(
                    id = Ids.nextWith("step"),
                    by = by,
                    value = value,
                    pkg = targetPkg,
                    compass = compass,
                    match = match,
                    anchorOptions = buildFallbackAnchorOptions(by, match, value, compass)
                )
                i++
            }
            // 配对折叠：kitWaitFor + kitClick
            b.type == "kitWaitFor" && next?.type == "kitClick" &&
                b.textParam("value") == next.textParam("value") &&
                b.textParam("value").isNotBlank() -> {
                val by = next.textParam("by").ifBlank { b.textParam("by") }.ifBlank { "text" }
                val match = next.textParam("match").ifBlank { b.textParam("match") }.ifBlank { "contains" }
                val value = next.textParam("value")
                val compass = next.textParam("compass").trim()
                entries += NodeTapStep(
                    id = Ids.nextWith("step"),
                    by = if (by == "desc") "desc" else "text",
                    value = value,
                    pkg = targetPkg,
                    compass = compass,
                    match = match,
                    anchorOptions = buildFallbackAnchorOptions(by, match, value, compass)
                )
                i += 2
            }
            // 单独 kitClick
            b.type == "kitClick" && b.textParam("value").isNotBlank() -> {
                val by = b.textParam("by").ifBlank { "text" }
                val match = b.textParam("match").ifBlank { "contains" }
                val value = b.textParam("value")
                val compass = b.textParam("compass").trim()
                entries += NodeTapStep(
                    id = Ids.nextWith("step"),
                    by = if (by == "desc") "desc" else "text",
                    value = value,
                    pkg = targetPkg,
                    compass = compass,
                    match = match,
                    anchorOptions = buildFallbackAnchorOptions(by, match, value, compass)
                )
                i++
            }
            // 配对折叠：waitText + clickNode
            b.type == "waitText" && next?.type == "clickNode" &&
                b.textParam("value") == next.textParam("value") &&
                next.textParam("expr").isBlank() &&
                next.textParam("value").isNotBlank() &&
                mapUiSelectorBy(next.textParam("by").ifBlank { b.textParam("by") }) != null -> {
                val (by, match) = mapUiSelectorBy(next.textParam("by").ifBlank { b.textParam("by") })!!
                val value = next.textParam("value")
                val compass = next.textParam("compass").trim()
                entries += NodeTapStep(
                    id = Ids.nextWith("step"),
                    by = by,
                    value = value,
                    pkg = targetPkg,
                    compass = compass,
                    match = match,
                    anchorOptions = buildFallbackAnchorOptions(by, match, value, compass)
                )
                i += 2
            }
            // 单独 clickNode（可映射为 text/desc 时转为可换锚点 NodeTapStep）
            b.type == "clickNode" &&
                b.textParam("expr").isBlank() &&
                b.textParam("value").isNotBlank() &&
                mapUiSelectorBy(b.textParam("by")) != null -> {
                val (by, match) = mapUiSelectorBy(b.textParam("by"))!!
                val value = b.textParam("value")
                val compass = b.textParam("compass").trim()
                entries += NodeTapStep(
                    id = Ids.nextWith("step"),
                    by = by,
                    value = value,
                    pkg = targetPkg,
                    compass = compass,
                    match = match,
                    anchorOptions = buildFallbackAnchorOptions(by, match, value, compass)
                )
                i++
            }
            // 配对折叠：log("等待 N 秒") + sleep(N * 1000)
            b.type == "log" && next?.type == "sleep" && b.textParam("text").startsWith("等待 ") -> {
                val ms = next.numParam("ms")?.toLong() ?: 3000L
                val sec = ((ms + 500L) / 1000L).toInt().coerceAtLeast(1)
                entries += StepTemplates.waitSeconds(Ids.nextWith("step"), sec)
                i += 2
            }
            b.type == "kitGuard" || b.type == "dismissPopups" -> {
                entries += StepTemplates.closeDialogs(Ids.nextWith("step"))
                i++
            }
            b.type == "kitWaitCountdown" -> {
                val minSec = b.numParam("minDwellSec")?.toInt()?.coerceAtLeast(1) ?: 12
                val graceSec = b.numParam("graceSec")?.toInt()?.coerceAtLeast(0) ?: 2
                entries += StepTemplates.waitCountdown(Ids.nextWith("step"), minSec, graceSec)
                i++
            }
            b.type == "kitEnsureForeground" || b.type == "backToApp" -> {
                entries += StepTemplates.ensureForeground(Ids.nextWith("step"), b.textParam("pkg").ifBlank { targetPkg })
                i++
            }
            else -> {
                entries += TemplateStep(
                    id = Ids.nextWith("step"),
                    templateId = "imported",
                    label = describeBlockForStep(b),
                    blocks = listOf(b)
                )
                i++
            }
        }
    }

    return ImportedStepBundle(
        targetPkg = targetPkg,
        targetApp = targetApp,
        entries = entries,
        sourceName = sourceName.ifBlank { project.name.ifBlank { "未命名项目" } }
    )
}

/** 用户插的一条模板动作（等待 / 关弹窗 / 等倒计时 / 检测跳 App），可扩展。 */
@kotlinx.serialization.Serializable
data class TemplateStep(
    override val id: String,
    val templateId: String,
    override val label: String,
    val blocks: List<Block>
) : StepEntry {
    override fun toBlocks(): List<Block> = blocks
}

/**
 * 可扩展的模板动作表：加一个新动作 = 在这个列表末尾加一项。
 * 每个动作有 id / 展示名 / 一行描述 / 生成积木的回调。
 */
data class TemplateActionDef(
    val id: String,
    val title: String,
    val desc: String,
    val build: () -> List<Block>
)

object StepTemplates {
    /** 「等待 N 秒」：N 由用户在插入时选择，其余参数固定。 */
    fun waitSeconds(defId: String, seconds: Int): TemplateStep {
        val sec = seconds.coerceAtLeast(1)
        val label = "等 $sec 秒"
        return TemplateStep(
            id = defId,
            templateId = "wait",
            label = label,
            blocks = listOf(
                newBlock("log", mapOf("text" to ParamValue.Text("等待 $sec 秒"))),
                newBlock("sleep", mapOf("ms" to ParamValue.Num((sec * 1000).toDouble())))
            )
        )
    }

    /** 「检测弹窗并关闭」：使用 AutoJs6 6.8.1 原生 dismissPopups 批量关闭取消/暂不/以后再说类干扰弹窗。 */
    fun closeDialogs(defId: String): TemplateStep = TemplateStep(
        id = defId,
        templateId = "closeDialogs",
        label = "检测弹窗并关闭",
        blocks = listOf(
            newBlock(
                "dismissPopups",
                mapOf(
                    "targets" to ParamValue.Text("跳过, 关闭, 暂不, 以后再说, 取消, 我知道了"),
                    "once" to ParamValue.Bool(false),
                    "maxRounds" to ParamValue.Num(3.0),
                    "timeout" to ParamValue.Num(800.0)
                )
            )
        )
    )

    /** 「检测倒计时器并等待」：等待倒计时 + 余量后尝试原生 clickIfExists 点击「立即返回」。 */
    fun waitCountdown(defId: String, minSec: Int = 12, graceSec: Int = 2): TemplateStep = TemplateStep(
        id = defId,
        templateId = "waitCountdown",
        label = "等倒计时归零",
        blocks = listOf(
            newBlock("sleep", mapOf("ms" to ParamValue.Num(((minSec + graceSec) * 1000).toDouble()))),
            newBlock(
                "clickIfExists",
                mapOf(
                    "by" to ParamValue.Text("textContains"),
                    "value" to ParamValue.Text("立即返回"),
                    "timeout" to ParamValue.Num(2000.0)
                )
            )
        )
    )

    /** 「检测是否跳转到其他 App」：使用 AutoJs6 6.8.1 原生 backToApp 自动连续返回到目标应用。 */
    fun ensureForeground(defId: String, pkg: String = ""): TemplateStep = TemplateStep(
        id = defId,
        templateId = "ensureForeground",
        label = "检测跳转并拉回",
        blocks = listOf(
            newBlock(
                "backToApp",
                mapOf(
                    "pkg" to ParamValue.Text(pkg),
                    "maxTimes" to ParamValue.Num(4.0),
                    "delay" to ParamValue.Num(500.0)
                )
            )
        )
    )

    val menu: List<TemplateActionDef> = listOf(
        TemplateActionDef("wait", "等待 N 秒", "原地停 N 秒，适合等动画/加载", { waitSeconds(Ids.next(), 3).blocks }),
        TemplateActionDef("closeDialogs", "检测弹窗并关闭", "只点「取消/暂不/以后再说」，不代授权", { closeDialogs(Ids.next()).blocks }),
        TemplateActionDef("waitCountdown", "检测倒计时器并等待", "等倒计时归零 + 2s 余量（浏览时长类任务）", { waitCountdown(Ids.next()).blocks }),
        TemplateActionDef("ensureForeground", "检测是否跳转到其他 App", "离开目标 App 时自动 launch 拉回（防跳飞）", { ensureForeground(Ids.next()).blocks })
    )

    fun byId(id: String): TemplateActionDef? = menu.firstOrNull { it.id == id }
}

// ===================== 重复动作监测与模块提取建议 =====================

/** 计算单块积木的语义签名（忽略随机 id，保留类型、参数与子积木结构），用于识别重复动作。 */
fun blockSemanticKey(block: Block): String {
    val paramSig = block.params.entries
        .sortedBy { it.key }
        .joinToString(",") { (k, v) -> "$k=${v.asText().trim()}" }
    val childSig = if (block.children.isEmpty()) "" else {
        block.children.entries
            .sortedBy { it.key }
            .joinToString("|") { (slot, list) ->
                "$slot:[${list.joinToString(";") { blockSemanticKey(it) }}]"
            }
    }
    return "${block.type}($paramSig)$childSig"
}

/** 计算单条分步步骤的语义签名。 */
fun stepEntrySemanticKey(entry: StepEntry): String = when (entry) {
    is NodeTapStep -> "tap|${entry.by}|${entry.match}|${entry.value.trim()}|${entry.compass.trim()}"
    is TemplateStep -> "tpl|${entry.templateId}|${entry.blocks.joinToString(";") { blockSemanticKey(it) }}"
}

/** 在分步搭建「⑤ 审查生成」中监测到的重复动作序列建议。 */
data class RepeatedStepPattern(
    val signature: String,
    val length: Int,
    val occurrences: List<IntRange>,
    val previewSummary: String,
    val suggestedModuleName: String,
    val savedSteps: Int
)

private val MODULE_EXTRACT_SKIP_BLOCK_TYPES = setOf(
    "autoWait",
    "launchAndWait",
    "kitBoot",
    "kitLaunch",
    "kitFinish",
    "moduleCall",
    "comment"
)

private val MODULE_EXTRACT_OUTER_TEMP_VAR_RE = Regex("\\b_r\\d*\\b|\\b_cd\\d*\\b")

/** 判断积木树是否引用了前序步骤生成的局部临时变量（如 `_r` / `_r1` / `_cd`），此类积木不能单独抽进无参模块以免 ReferenceError。 */
private fun blockRefsOuterTempVar(block: Block): Boolean {
    if (block.params.values.any { MODULE_EXTRACT_OUTER_TEMP_VAR_RE.containsMatchIn(it.asText()) }) return true
    return block.children.values.any { list -> list.any(::blockRefsOuterTempVar) }
}

/** 模块命名：标签里的「引号内容」/ 去掉动作前缀，截到第一个空格或括号。 */
private val MODULE_LABEL_QUOTED_RE = Regex("「([^」]{1,10})」")
private val MODULE_LABEL_PREFIX_RE = Regex("^(点|点击|积木：|模块：|控键 · |手势 · )")
private val MODULE_LABEL_TAIL_RE = Regex("[\\s（(].*$")

private fun suggestModuleNameFromLabels(labels: List<String>, fallback: String): String {
    val first = labels.firstOrNull().orEmpty()
    val quoted = MODULE_LABEL_QUOTED_RE.find(first)?.groupValues?.getOrNull(1)?.trim().orEmpty()
    val raw = when {
        quoted.isNotBlank() -> "${quoted}流程"
        first.isNotBlank() -> first
            .replace(MODULE_LABEL_PREFIX_RE, "")
            .replace(MODULE_LABEL_TAIL_RE, "")
            .take(8)
            .let { if (it.isNotBlank()) "${it}流程" else fallback }
        else -> fallback
    }
    return raw.ifBlank { fallback }
}

/**
 * 扫描分步搭建中的步骤列表，自动发现可抽取为可复用模块的重复动作序列：
 * - 优先识别长度 2~6 且不重叠重复出现 >= 2 次的组合动作（跳过已提取为 `module` 的步骤）；
 * - 若无多步组合重复，但同一动作重复出现 >= 3 次，同样给出单步重复提炼建议。
 */
fun detectRepeatedStepPatterns(entries: List<StepEntry>): List<RepeatedStepPattern> {
    if (entries.size < 3) return emptyList()
    val keys = entries.map { e ->
        when {
            e is TemplateStep && e.templateId == "module" -> ""
            e.toBlocks().any(::blockRefsOuterTempVar) -> ""
            else -> stepEntrySemanticKey(e)
        }
    }
    val maxLen = minOf(6, entries.size / 2)
    var hits = scanRepeatedSlices(keys, maxLen downTo 2, minCount = 2)
    if (hits.isEmpty()) hits = scanRepeatedSlices(keys, 1..1, minCount = 3)
    return hits.map { h ->
        val labels = entries.subList(h.start, h.start + h.length).map { it.label }
        RepeatedStepPattern(
            signature = h.signature,
            length = h.length,
            occurrences = h.occurrences,
            previewSummary = previewSummaryOf(labels),
            suggestedModuleName = suggestModuleNameFromLabels(labels, "重复动作"),
            savedSteps = (h.occurrences.size - 1) * h.length
        )
    }.sortedWith(compareByDescending<RepeatedStepPattern> { it.savedSteps }.thenByDescending { it.length })
        .take(3)
}

/** 在画布主程序/模块中监测到的重复积木序列建议。 */
data class RepeatedBlockPattern(
    val signature: String,
    val length: Int,
    val occurrences: List<IntRange>,
    val previewSummary: String,
    val suggestedModuleName: String,
    val savedBlocks: Int
)

/**
 * 扫描画布积木列表，识别重复出现 >= 2 次且长度 >= 2 的积木片段（跳过脚手架与已调用的 `moduleCall`），
 * 方便用户一键提取为「我的模块」并替换全部重复处。
 */
fun detectRepeatedBlockPatterns(blocks: List<Block>): List<RepeatedBlockPattern> {
    if (blocks.size < 4) return emptyList()
    val keys = blocks.map { b ->
        if (b.type in MODULE_EXTRACT_SKIP_BLOCK_TYPES || blockRefsOuterTempVar(b)) "" else blockSemanticKey(b)
    }
    val hits = scanRepeatedSlices(keys, minOf(8, blocks.size / 2) downTo 2, minCount = 2)
    return hits.map { h ->
        val labels = blocks.subList(h.start, h.start + h.length).map { describeBlockForStep(it) }
        RepeatedBlockPattern(
            signature = h.signature,
            length = h.length,
            occurrences = h.occurrences,
            previewSummary = previewSummaryOf(labels),
            suggestedModuleName = suggestModuleNameFromLabels(labels, "重复积木"),
            savedBlocks = (h.occurrences.size - 1) * h.length
        )
    }.sortedWith(compareByDescending<RepeatedBlockPattern> { it.savedBlocks }.thenByDescending { it.length })
        .take(3)
}

/** 一段重复片段的扫描结果（两个检测函数的公共中间态）。 */
private class RepeatedSlice(
    val start: Int,
    val length: Int,
    val signature: String,
    val occurrences: List<IntRange>
)

/**
 * 重复片段扫描内核。
 *
 * 两个检测函数（步骤 / 积木）原本是两份逐行相同的复制粘贴，改一处漏一处；这里只留一份。
 *
 * 性能：原来对**每个起点**都把整条列表重扫一遍（O(n²·len)），上千积木时一次按键就是几千万次
 * 比较。现在先按"首段 key"建位置索引，只在这些位置比对完整片段，重复度低时是线性的。
 * 结果与旧实现逐项等价：仍然是从左到右的不重叠贪心匹配，签名相同的片段只保留一次。
 */
private fun scanRepeatedSlices(keys: List<String>, lens: IntProgression, minCount: Int): List<RepeatedSlice> {
    val n = keys.size
    val hits = mutableListOf<RepeatedSlice>()
    val seenSigs = HashSet<String>()
    val positionsByKey = HashMap<String, MutableList<Int>>()
    for (i in 0 until n) {
        val k = keys[i]
        if (k.isNotEmpty()) positionsByKey.getOrPut(k) { ArrayList() }.add(i)
    }
    for (len in lens) {
        if (len <= 0 || len > n) continue
        for (start in 0..(n - len)) {
            val slice = keys.subList(start, start + len)
            if (slice.any { it.isEmpty() }) continue
            val sig = slice.joinToString("->")
            if (!seenSigs.add(sig)) continue
            val candidates = positionsByKey[slice[0]]
            if (candidates == null || candidates.size < minCount) continue
            val occ = ArrayList<IntRange>()
            var lastEnd = 0
            for (p in candidates) {
                if (p < lastEnd || p > n - len) continue
                var matched = true
                for (k in 1 until len) {
                    if (keys[p + k] != slice[k]) {
                        matched = false
                        break
                    }
                }
                if (matched) {
                    occ.add(p until (p + len))
                    lastEnd = p + len
                }
            }
            if (occ.size >= minCount) hits.add(RepeatedSlice(start, len, sig, occ))
        }
    }
    return hits
}

/** 「A → B → C → …」的预览文案（两个检测函数共用）。 */
private fun previewSummaryOf(labels: List<String>): String =
    labels.take(3).joinToString(" → ") + if (labels.size > 3) " → …" else ""
