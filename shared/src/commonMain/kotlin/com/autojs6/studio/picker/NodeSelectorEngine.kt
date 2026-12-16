package com.autojs6.studio.picker

import com.autojs6.studio.catalog.Js
import com.autojs6.studio.model.LayoutNode
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull

/**
 * 基于 AutoJs6 源码（`UiObject.compass`、`NodeSelectorSnippets`）的高级节点定位方案：
 *  - 支持精确祖先路径 `compass("pN")` 与抗改版自动寻可点祖先 `compass("k")`；
 *  - 支持无文案可点卡片的子锚点反推（如 `desc("sign icon").compass("p3")` / `compass("k")`）；
 *  - 支持重名按钮/无文案控件的兄弟锚点定位（`compass("s>N")` / `compass("s<N")` / `compass("p1>cN")`）；
 *  - 支持 AutoJs6 6.8+ `pickup({ ... })` 对象选择器与简写 `className` 链式组合；
 *  - 支持将 `ocr_recognize` 返回的结构化 `items` 解析为带屏幕坐标的 OCR 布局节点。
 */
data class SelectorProposal(
    val title: String,
    val strategy: String,
    val by: String,
    val value: String,
    val compass: String = "",
    val code: String,
    val pickupCode: String = "",
    val uniqueOnScreen: Boolean = true,
    val score: Int = 80,
    val description: String = ""
)

object NodeSelectorEngine {

    private val WIDGET_PREFIX_RE = Regex("""^android\.widget\.""")
    private val WHITESPACE_RUN_RE = Regex("""\s+""")
    private val VOLATILE_COUNTER_RE = Regex("""^\d+(?:\s*[s秒%]|:\d+|/\d+)?$""", RegexOption.IGNORE_CASE)
    private val CJK_CHAR_RE = Regex("""[\u4E00-\u9FFF]""")
    private val OPAQUE_HASH_RE = Regex("""^(?:[0-9a-fA-F]{8,}|[0-9]{6,}|[A-Za-z0-9_-]{14,}|https?://\S+|data:\S+)$""")
    private val TECHNICAL_ID_RE = Regex("""^[A-Za-z]+[_-][A-Za-z0-9_-]+$""")
    private const val LONG_TEXT_THRESHOLD = 36

    // 与 AutoJs6 6.8+ CompassParser.kt 严格对齐的四类段规则（段之间直接拼接，不能加多余 ">"）
    private val COMPASS_UP_SEG = Regex("""^p[p\d]*""")
    private val COMPASS_CHILDREN_SEG = Regex("""^c-?\d+(?:[>c]?-?\d+)*""")
    private val COMPASS_SIBLING_SEG = Regex("""^s[<>]?-?\d+""")
    private val COMPASS_CLICKABLE_SEG = Regex("""^k[k\d]*""")

    /**
     * 计算抗改版可点击祖先路径 `kN`：
     * AutoJs6 `CompassParser` 中裸 `"k"` 等价于 `k1`（仅查自身或 1 级父节点），
     * 当真实可点击容器在 2~6 层之上（如 `p3`）时，裸 `"k"` 会返回 null；
     * 因此需要留出 +2 层缓冲（如 `p3` → `k5`，未知层数默认 `k4`）。
     */
    internal fun clickableCompassForSteps(steps: Int): String =
        if (steps > 0) "k${(steps + 2).coerceIn(2, 8)}" else "k4"

    /** 严格按 AutoJs6 CompassParser 词法校验罗盘表达式（空串与 "%" 为合法直通）。 */
    fun isValidCompass(raw: String): Boolean {
        val trimmed = raw.trim()
        if (trimmed.isEmpty() || trimmed == "%") return true
        var rest = trimmed
        while (rest.isNotEmpty()) {
            val seg = COMPASS_UP_SEG.find(rest)?.value
                ?: COMPASS_CHILDREN_SEG.find(rest)?.value
                ?: COMPASS_SIBLING_SEG.find(rest)?.value
                ?: COMPASS_CLICKABLE_SEG.find(rest)?.value
                ?: return false
            rest = rest.substring(seg.length)
        }
        return true
    }

    /** 判断文本是否为易变的纯数字/倒计时（如 "15s"、"00:12"），选子锚点时应让位给稳定中文文案。 */
    internal fun isVolatileCounterText(raw: String): Boolean {
        val trimmed = raw.trim()
        return trimmed.isNotEmpty() && VOLATILE_COUNTER_RE.matches(trimmed)
    }

    /** 判断文本是否包含中文可读字符。 */
    internal fun hasReadableCjk(raw: String): Boolean = CJK_CHAR_RE.containsMatchIn(raw)

    /**
     * 判断文本是否为无语义的哈希串/随机编号/URL/技术标识（如 "400890251b7c9e..."、"skuId_1002"），
     * 选子锚点时必须大幅降权，避免霸占「每日来京东特价」「去看看」等人话中文锚点的前排位置。
     */
    internal fun isOpaqueHashOrToken(raw: String): Boolean {
        val trimmed = raw.trim()
        if (trimmed.isEmpty() || hasReadableCjk(trimmed)) return false
        if (OPAQUE_HASH_RE.matches(trimmed)) return true
        if (TECHNICAL_ID_RE.matches(trimmed) && trimmed.any { it.isDigit() }) return true
        // 不含空格且同时混杂数字与字母且长度 >= 8 的无语义串（如 "400890251b..."）
        if (!trimmed.contains(' ') && trimmed.length >= 8 && trimmed.any { it.isDigit() } && trimmed.any { it.isLetter() }) {
            return true
        }
        return false
    }

    /** 对齐 AutoJs6 `NodeSelectorSnippets.simplifyClassName`：去掉 `android.widget.` 前缀。 */
    fun simplifyClassName(className: String): String =
        WIDGET_PREFIX_RE.replace(className.trim(), "")

    /** 单行标题预览：折叠换行/制表符，避免卡片标题折行错乱。 */
    internal fun previewValue(raw: String, maxLen: Int = 12): String {
        val collapsed = WHITESPACE_RUN_RE.replace(raw, " ").trim()
        return if (collapsed.length > maxLen) collapsed.take(maxLen) + "…" else collapsed
    }

    /** 从超长或多行文案中提取稳定的连续片段，供 `textContains` / `descContains` 使用。 */
    internal fun extractStableSnippet(raw: String, maxLen: Int = 24): String {
        val lines = raw.split('\r', '\n').map { it.trim() }.filter { it.isNotEmpty() }
        val chosen = lines.firstOrNull { it.length >= 2 } ?: lines.firstOrNull() ?: raw.trim()
        return chosen.take(maxLen).trimEnd()
    }

    /** 生成标准 AutoJs6 定位与点击代码（含 `compass` 路径）。 */
    fun buildLocateCode(by: String, value: String, compass: String = ""): String {
        val fn = when (by) {
            "text", "desc", "content", "id", "className",
            "textContains", "descContains", "contentContains", "idContains", "classNameContains",
            "textMatch", "descMatch", "contentMatch", "idMatch", "classNameMatch",
            "textMatches", "descMatches", "contentMatches", "idMatches", "classNameMatches" -> by
            else -> "text"
        }
        val q = Js.quote(value)
        // 生成的代码是给用户直接复制运行的：控件不存在时不能 NPE（`.click()` on null），
        // compass 分支也不能用 Infinity 永久等待——两种情况都应该在有限时间内报一句日志。
        return if (compass.isNotBlank()) {
            "function locate() {\n" +
                "    let a = $fn($q).findOnce();\n" +
                "    return a && a.compass(${Js.quote(compass)});\n" +
                "}\n\n" +
                "let n = wait(locate, 8000, 200);\n" +
                "if (n) { n.click(); } else { log(\"未找到要点击的控件\"); }"
        } else {
            "let n = $fn($q).findOne(3000);\n" +
                "if (n) { n.click(); } else { log(\"未找到要点击的控件\"); }"
        }
    }

    /** 对齐 AutoJs6 `NodeSelectorSnippets.objectSelector`：生成 `pickup({ ... })` 表达式。 */
    fun buildPickupCode(node: LayoutNode, compass: String = ""): String {
        val entries = mutableListOf<Pair<String, String>>()
        if (node.text.isNotBlank()) entries += "text" to Js.quote(node.text)
        if (node.desc.isNotBlank()) entries += "desc" to Js.quote(node.desc)
        if (node.id.isNotBlank()) entries += "id" to Js.quote(node.id)
        if (node.className.isNotBlank() && !node.isVisualOnly) {
            entries += "className" to Js.quote(simplifyClassName(node.className))
        }
        if (entries.isEmpty()) return ""
        val obj = entries.joinToString(", ", "{ ", " }") { (k, v) -> "$k: $v" }
        return if (compass.isNotBlank()) {
            "pickup($obj, ${Js.quote(compass)}, w => w.click());"
        } else {
            "pickup($obj, w => w.click());"
        }
    }

    /** 为任意布局节点生成按稳健度排序的定位方案列表。 */
    fun propose(target: LayoutNode, allNodes: List<LayoutNode>): List<SelectorProposal> {
        if (target.isVisualOnly) {
            val label = target.text.ifBlank { target.desc }.ifBlank { target.label }
            val code = if (target.isOcrOnly && target.text.isNotBlank()) {
                "let hit = ocr.detect().find(it => it.label.includes(${Js.quote(target.text)}));\n" +
                    "if (hit) click(hit.bounds.centerX(), hit.bounds.centerY());"
            } else {
                "click(${target.centerX}, ${target.centerY});"
            }
            return listOf(
                SelectorProposal(
                    title = if (target.isOcrOnly) "OCR 文字「${label.take(12)}」" else "视觉坐标 (${target.centerX},${target.centerY})",
                    strategy = if (target.isOcrOnly) "ocr" else "coord",
                    by = "",
                    value = label,
                    code = code,
                    uniqueOnScreen = true,
                    score = 65,
                    description = if (target.isOcrOnly) "识别屏幕文字「${label.take(12)}」并点击中心" else "直接点击屏幕固定坐标 (${target.centerX}, ${target.centerY})"
                )
            )
        }

        val realNodes = allNodes.filterNot { it.isVisualOnly }
        val textCounts = realNodes.filter { it.text.isNotBlank() }.groupingBy { it.text }.eachCount()
        val descCounts = realNodes.filter { it.desc.isNotBlank() }.groupingBy { it.desc }.eachCount()
        val idCounts = realNodes.filter { it.id.isNotBlank() }.groupingBy { it.id }.eachCount()

        val out = mutableListOf<SelectorProposal>()

        // 1. 自身直接属性定位（id / text / desc）+ compass("pN") & 抗改版 compass("k")
        if (target.id.isNotBlank()) {
            val uniq = (idCounts[target.id] ?: 0) <= 1
            val cp = target.compassPath
            out += SelectorProposal(
                title = if (cp.isNotEmpty()) "ID + $cp" else "精确 ID",
                strategy = if (cp.isNotEmpty()) "id+compass" else "id",
                by = "id",
                value = target.id,
                compass = cp,
                code = buildLocateCode("id", target.id, cp),
                pickupCode = buildPickupCode(target, cp),
                uniqueOnScreen = uniq,
                score = (if (uniq) 96 else 72) + (if (target.clickable) 4 else 0),
                description = if (cp.isNotEmpty()) "通过控件 ID 向上 $cp 级找可点容器" else "通过控件 ID 精准定位${if (uniq) "（屏幕唯一）" else "（屏幕有多处）"}"
            )
        }

        if (target.locatable) {
            val by = target.selectorBy
            val raw = target.rawSelectorValue
            val cnt = if (by == "text") (textCounts[raw] ?: 0) else (descCounts[raw] ?: 0)
            val uniq = cnt <= 1
            val cp = target.compassPath
            val isLongOrMultiline = raw.length > LONG_TEXT_THRESHOLD || raw.contains('\n') || raw.contains('\r')
            val shortLabel = previewValue(raw, 12)

            if (isLongOrMultiline) {
                val containsBy = if (by == "desc") "descContains" else "textContains"
                val snippet = extractStableSnippet(raw)
                if (snippet.isNotBlank()) {
                    val snippetCnt = realNodes.count { n ->
                        val v = if (by == "desc") n.desc else n.text
                        v.contains(snippet)
                    }
                    val snippetUniq = snippetCnt <= 1
                    val snippetPreview = previewValue(snippet, 12)
                    if (cp.isNotEmpty()) {
                        val kc = clickableCompassForSteps(target.clickableAncestorSteps)
                        out += SelectorProposal(
                            title = "${containsBy}(\"$snippetPreview\") ↑$cp",
                            strategy = "contains+compass_p",
                            by = containsBy,
                            value = snippet,
                            compass = cp,
                            code = buildLocateCode(containsBy, snippet, cp),
                            pickupCode = buildPickupCode(target, cp),
                            uniqueOnScreen = snippetUniq,
                            score = if (snippetUniq) 96 else 71,
                            description = "截取片段「$snippetPreview」模糊匹配，向上 $cp 级找可点容器"
                        )
                        out += SelectorProposal(
                            title = "${containsBy}(\"$snippetPreview\") ↑$kc（抗改版）",
                            strategy = "contains+compass_k",
                            by = containsBy,
                            value = snippet,
                            compass = kc,
                            code = buildLocateCode(containsBy, snippet, kc),
                            pickupCode = buildPickupCode(target, kc),
                            uniqueOnScreen = snippetUniq,
                            score = if (snippetUniq) 94 else 68,
                            description = "抗改版·自动找可点父层（$kc，截取稳定文案片段匹配）"
                        )
                    } else {
                        out += SelectorProposal(
                            title = "${containsBy}(\"$snippetPreview\")",
                            strategy = "contains",
                            by = containsBy,
                            value = snippet,
                            compass = "",
                            code = buildLocateCode(containsBy, snippet, ""),
                            pickupCode = buildPickupCode(target, ""),
                            uniqueOnScreen = snippetUniq,
                            score = (if (snippetUniq) 95 else 67) + (if (target.clickable) 2 else 0),
                            description = "截取稳定文案片段「$snippetPreview」模糊匹配并直接点击"
                        )
                    }
                }
            }

            if (cp.isNotEmpty()) {
                val kc = clickableCompassForSteps(target.clickableAncestorSteps)
                out += SelectorProposal(
                    title = "${by}(\"$shortLabel\") ↑$cp",
                    strategy = "self+compass_p",
                    by = by,
                    value = raw,
                    compass = cp,
                    code = buildLocateCode(by, raw, cp),
                    pickupCode = buildPickupCode(target, cp),
                    uniqueOnScreen = uniq,
                    score = if (uniq) (if (isLongOrMultiline) 84 else 95) else 68,
                    description = "精确匹配「$shortLabel」并向上 $cp 级找可点容器${if (uniq) "（屏幕唯一）" else "（屏幕有多处）"}"
                )
                // AutoJs6 6.8+ UiObject.compass("kN")：向上最多 N 级寻最近 clickable=true 祖先，抗 H5 层级微调
                out += SelectorProposal(
                    title = "${by}(\"$shortLabel\") ↑$kc（抗改版）",
                    strategy = "self+compass_k",
                    by = by,
                    value = raw,
                    compass = kc,
                    code = buildLocateCode(by, raw, kc),
                    pickupCode = buildPickupCode(target, kc),
                    uniqueOnScreen = uniq,
                    score = if (uniq) (if (isLongOrMultiline) 82 else 93) else 66,
                    description = "抗改版·自动找可点父层（$kc，页面微调层级也能点中）"
                )
            } else {
                out += SelectorProposal(
                    title = "${by}(\"$shortLabel\")",
                    strategy = "self",
                    by = by,
                    value = raw,
                    compass = "",
                    code = buildLocateCode(by, raw, ""),
                    pickupCode = buildPickupCode(target, ""),
                    uniqueOnScreen = uniq,
                    score = (if (uniq) (if (isLongOrMultiline) 84 else 94) else 64) +
                        (if (target.clickable && !isLongOrMultiline) 4 else 0),
                    description = "精确匹配自身文案「$shortLabel」并直接点击${if (uniq) "（屏幕唯一）" else "（屏幕有多处）"}"
                )
            }
        }

        // 2. 无文案可点击容器（如电商 H5 卡片 / 悬浮球 View）→ 提取容器内部多个有区分度的子锚点 + compass("pN") / compass("k")
        if (!target.locatable && (target.clickable || target.compassPath.isNotEmpty()) && target.hasValidBounds) {
            val innerLocatables = realNodes.filter { n ->
                n !== target && n.locatable && n.hasValidBounds &&
                    n.left >= target.left - 4 && n.top >= target.top - 4 &&
                    n.right <= target.right + 4 && n.bottom <= target.bottom + 4
            }
            innerLocatables
                .sortedWith(
                    compareBy<LayoutNode> { if (isOpaqueHashOrToken(it.rawSelectorValue)) 1 else 0 }
                        .thenByDescending { if (hasReadableCjk(it.rawSelectorValue)) 1 else 0 }
                        .thenBy { if (isVolatileCounterText(it.rawSelectorValue)) 1 else 0 }
                        .thenByDescending {
                            val c = if (it.selectorBy == "text") (textCounts[it.rawSelectorValue] ?: 0) else (descCounts[it.rawSelectorValue] ?: 0)
                            if (c <= 1) 1 else 0
                        }
                        .thenBy { if (it.clickableAncestorSteps > 0) it.clickableAncestorSteps else 99 }
                        .thenByDescending { if (it.id.isNotBlank()) 1 else 0 }
                        .thenBy { it.rawSelectorValue.length }
                )
                .distinctBy { it.selectorBy to it.rawSelectorValue }
                .take(4)
                .forEachIndexed { idx, anchor ->
                    val by = anchor.selectorBy
                    val raw = anchor.rawSelectorValue
                    val uniq = (if (by == "text") textCounts[raw] else descCounts[raw])?.let { it <= 1 } ?: true
                    val isHash = isOpaqueHashOrToken(raw)
                    val isCounter = isVolatileCounterText(raw)
                    val steps = when {
                        anchor.clickableAncestorSteps > 0 -> anchor.clickableAncestorSteps
                        anchor.depth > target.depth && target.depth > 0 -> (anchor.depth - target.depth).coerceIn(1, 12)
                        else -> 0
                    }
                    val kc = clickableCompassForSteps(steps)
                    val cp = if (steps > 0) "p$steps" else kc
                    val anchorPreview = previewValue(raw, 24)
                    val readableBonus = if (hasReadableCjk(raw)) 6 else 0
                    val noisePenalty = (if (isHash) 35 else 0) + (if (isCounter) 18 else 0)
                    val baseScore = (if (uniq) 94 else 78) + readableBonus - noisePenalty - idx * 3
                    out += SelectorProposal(
                        title = "子锚点 $by(\"$anchorPreview\") ↑$cp",
                        strategy = "child_anchor",
                        by = by,
                        value = raw,
                        compass = cp,
                        code = buildLocateCode(by, raw, cp),
                        pickupCode = buildPickupCode(anchor, cp),
                        uniqueOnScreen = uniq,
                        score = baseScore,
                        description = if (cp.startsWith("k")) {
                            "抗改版·自动找可点父层（$cp，借用内部「$anchorPreview」）"
                        } else {
                            "借用内部「$anchorPreview」向上 $cp 级定位当前容器${if (uniq) "（屏幕唯一）" else "（屏幕有多处）"}"
                        }
                    )
                    if (!cp.startsWith("k") && !isHash) {
                        out += SelectorProposal(
                            title = "子锚点 $by(\"$anchorPreview\") ↑$kc（抗改版）",
                            strategy = "child_anchor_k",
                            by = by,
                            value = raw,
                            compass = kc,
                            code = buildLocateCode(by, raw, kc),
                            pickupCode = buildPickupCode(anchor, kc),
                            uniqueOnScreen = uniq,
                            score = baseScore - 1,
                            description = "抗改版·自动找可点父层（$kc，借用内部「$anchorPreview」，不易随改版失效）"
                        )
                    }
                }
        }

        // 3. 重名或无文案节点 → 同父唯一兄弟锚点（AutoJs6 compass("s>N") / compass("s<N")）
        val needSiblingHelp = !target.locatable || out.none { it.uniqueOnScreen && it.score >= 90 }
        val targetIdx = allNodes.indexOf(target)
        if (needSiblingHelp && targetIdx >= 0 && target.parentIndex in allNodes.indices && target.indexInParent >= 0) {
            val siblings = allNodes.filter { n ->
                !n.isVisualOnly && n !== target &&
                    n.parentIndex == target.parentIndex &&
                    n.indexInParent >= 0 && n.locatable
            }
            val rankedSiblings = siblings
                .filter { sib ->
                    val cnt = if (sib.selectorBy == "text") (textCounts[sib.rawSelectorValue] ?: 0) else (descCounts[sib.rawSelectorValue] ?: 0)
                    cnt <= 1
                }
                .sortedWith(
                    compareBy<LayoutNode> { kotlin.math.abs(target.indexInParent - it.indexInParent) }
                        .thenByDescending { if (it.id.isNotBlank()) 1 else 0 }
                        .thenBy { it.rawSelectorValue.length }
                )
            val seenSiblingCompass = mutableSetOf<String>()
            var addedSiblings = 0
            for (uniqueSibling in rankedSiblings) {
                val delta = target.indexInParent - uniqueSibling.indexInParent
                if (delta == 0) continue
                val step = if (delta > 0) "s>$delta" else "s<${-delta}"
                // AutoJs6 CompassParser 段间直接拼接，禁止写成 "s>1>k"（否则抛 CompassSyntaxException）
                val fullCompass = if (target.clickable) step else "${step}${clickableCompassForSteps(target.clickableAncestorSteps)}"
                if (!seenSiblingCompass.add(fullCompass)) continue
                val by = uniqueSibling.selectorBy
                val raw = uniqueSibling.rawSelectorValue
                val anchorPreview = previewValue(raw, 10)
                out += SelectorProposal(
                    title = "兄弟锚点 $by(\"$anchorPreview\") → $fullCompass",
                    strategy = "sibling_compass",
                    by = by,
                    value = raw,
                    compass = fullCompass,
                    code = buildLocateCode(by, raw, fullCompass),
                    pickupCode = buildPickupCode(uniqueSibling, fullCompass),
                    uniqueOnScreen = true,
                    score = if (addedSiblings == 0) 89 else 85,
                    description = "借用旁边唯一控件「$anchorPreview」横向偏移 $fullCompass 定位"
                )
                addedSiblings++
                if (addedSiblings >= 2) break
            }
        }

        // 4. 多属性组合（重名时结合 className 消歧，对齐 NodeSelectorSnippets）
        if (target.locatable && target.className.isNotBlank()) {
            val by = target.selectorBy
            val raw = target.rawSelectorValue
            val cnt = if (by == "text") (textCounts[raw] ?: 0) else (descCounts[raw] ?: 0)
            if (cnt > 1) {
                val simpleCls = simplifyClassName(target.className)
                val comboCount = realNodes.count { n ->
                    val matchVal = if (by == "text") n.text == raw else n.desc == raw
                    matchVal && simplifyClassName(n.className) == simpleCls
                }
                val cp = target.compassPath
                val chained = "$by(${Js.quote(raw)}).className(${Js.quote(simpleCls)})"
                val code = if (cp.isNotEmpty()) {
                    "function locate() {\n" +
                        "    let a = $chained.findOnce();\n" +
                        "    return a && a.compass(${Js.quote(cp)});\n" +
                        "}\n\n" +
                        "let n = wait(locate, 8000, 200);\n" +
                        "if (n) { n.click(); } else { log(\"未找到要点击的控件\"); }"
                } else {
                    "let n = $chained.findOne(3000);\n" +
                        "if (n) { n.click(); } else { log(\"未找到要点击的控件\"); }"
                }
                out += SelectorProposal(
                    title = "组合 ${by}+${simpleCls}${if (cp.isNotEmpty()) " ↑$cp" else ""}",
                    strategy = "multi_attr",
                    by = by,
                    value = raw,
                    compass = cp,
                    code = code,
                    pickupCode = buildPickupCode(target, cp),
                    uniqueOnScreen = comboCount <= 1,
                    score = if (comboCount <= 1) 86 else 60,
                    description = "同时限定文案与控件类型 $simpleCls，减少重名误点"
                )
            }
        }

        // 5. 兜底坐标方案
        if (out.isEmpty() && target.hasValidBounds) {
            out += SelectorProposal(
                title = "坐标点击 (${target.centerX}, ${target.centerY})",
                strategy = "coord",
                by = "",
                value = "",
                code = "click(${target.centerX}, ${target.centerY});",
                uniqueOnScreen = true,
                score = 40,
                description = "无可用文案或锚点，退化为固定屏幕坐标点击"
            )
        }

        return out
            .distinctBy { listOf(it.by, it.value, it.compass, it.strategy) }
            .sortedByDescending { it.score }
            .take(8)
    }

    /**
     * 解析 AutoJs6 6.8+ `ocr_recognize` 的 `structuredContent`（`items: [{text, confidence, bounds}]`），
     * 生成带屏幕坐标的 OCR 布局框供画布叠加展示与点选。
     */
    fun parseOcrItemsAsLayoutNodes(root: JsonObject?): List<LayoutNode> {
        if (root == null) return emptyList()
        val arr = (root["items"] as? JsonArray) ?: (root["results"] as? JsonArray) ?: (root["lines"] as? JsonArray)
            ?: return emptyList()
        return arr.mapNotNull { el ->
            val o = el as? JsonObject ?: return@mapNotNull null
            val text = (o["text"] ?: o["label"] ?: o["content"])?.let { (it as? JsonPrimitive)?.contentOrNull }?.trim().orEmpty()
            if (text.isBlank()) return@mapNotNull null
            val conf = (o["confidence"] ?: o["score"])?.let { (it as? JsonPrimitive)?.doubleOrNull } ?: 1.0
            val box = (o["bounds"] as? JsonObject) ?: (o["box"] as? JsonObject) ?: o
            val l = (box["left"] ?: box["x1"])?.let { (it as? JsonPrimitive)?.intOrNull } ?: return@mapNotNull null
            val t = (box["top"] ?: box["y1"])?.let { (it as? JsonPrimitive)?.intOrNull } ?: return@mapNotNull null
            val r = (box["right"] ?: box["x2"])?.let { (it as? JsonPrimitive)?.intOrNull } ?: return@mapNotNull null
            val b = (box["bottom"] ?: box["y2"])?.let { (it as? JsonPrimitive)?.intOrNull } ?: return@mapNotNull null
            if (r <= l || b <= t) return@mapNotNull null
            val pct = (conf * 100).toInt().coerceIn(0, 100)
            LayoutNode(
                depth = 98,
                className = "OCR:Text",
                text = text,
                desc = "OCR ($pct%)",
                id = "",
                clickable = false,
                left = l,
                top = t,
                right = r,
                bottom = b
            )
        }
    }
}
