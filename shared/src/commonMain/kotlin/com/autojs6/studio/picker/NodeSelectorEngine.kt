package com.autojs6.studio.picker

import com.autojs6.studio.catalog.Js
import com.autojs6.studio.ui.LayoutNode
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
    val score: Int = 80
)

object NodeSelectorEngine {

    private val WIDGET_PREFIX_RE = Regex("""^android\.widget\.""")

    /** 对齐 AutoJs6 `NodeSelectorSnippets.simplifyClassName`：去掉 `android.widget.` 前缀。 */
    fun simplifyClassName(className: String): String =
        WIDGET_PREFIX_RE.replace(className.trim(), "")

    /** 生成标准 AutoJs6 定位与点击代码（含 `compass` 路径）。 */
    fun buildLocateCode(by: String, value: String, compass: String = ""): String {
        val fn = when (by) {
            "text", "desc", "id", "textContains", "descContains" -> by
            else -> "text"
        }
        val q = Js.quote(value)
        return if (compass.isNotBlank()) {
            "function locate() {\n" +
                "    let a = $fn($q).findOnce();\n" +
                "    return a && a.compass(${Js.quote(compass)});\n" +
                "}\n\n" +
                "wait(locate, Infinity, 200, { then: w => w.click() });"
        } else {
            "$fn($q).findOne(3000).click();"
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
                    score = 65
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
                score = (if (uniq) 96 else 72) + (if (target.clickable) 4 else 0)
            )
        }

        if (target.locatable) {
            val by = target.selectorBy
            val raw = target.rawSelectorValue
            val cnt = if (by == "text") (textCounts[raw] ?: 0) else (descCounts[raw] ?: 0)
            val uniq = cnt <= 1
            val cp = target.compassPath
            if (cp.isNotEmpty()) {
                out += SelectorProposal(
                    title = "${by}(\"${raw.trim().take(12)}\") ↑$cp",
                    strategy = "self+compass_p",
                    by = by,
                    value = raw,
                    compass = cp,
                    code = buildLocateCode(by, raw, cp),
                    pickupCode = buildPickupCode(target, cp),
                    uniqueOnScreen = uniq,
                    score = if (uniq) 95 else 68
                )
                // AutoJs6 6.8+ UiObject.compass("k")：自动向上寻最近 clickable=true 祖先，抗 H5 层级微调
                out += SelectorProposal(
                    title = "${by}(\"${raw.trim().take(12)}\") ↑k（抗改版）",
                    strategy = "self+compass_k",
                    by = by,
                    value = raw,
                    compass = "k",
                    code = buildLocateCode(by, raw, "k"),
                    pickupCode = buildPickupCode(target, "k"),
                    uniqueOnScreen = uniq,
                    score = if (uniq) 93 else 66
                )
            } else {
                out += SelectorProposal(
                    title = "${by}(\"${raw.trim().take(12)}\")",
                    strategy = "self",
                    by = by,
                    value = raw,
                    compass = "",
                    code = buildLocateCode(by, raw, ""),
                    pickupCode = buildPickupCode(target, ""),
                    uniqueOnScreen = uniq,
                    score = (if (uniq) 94 else 64) + (if (target.clickable) 4 else 0)
                )
            }
        }

        // 2. 无文案可点击容器（如电商 H5 卡片 View）→ 提取容器内部唯一子锚点 + compass("pN") / compass("k")
        if (!target.locatable && target.clickable && target.hasValidBounds) {
            val innerLocatables = realNodes.filter { n ->
                n !== target && n.locatable && n.hasValidBounds &&
                    n.left >= target.left - 4 && n.top >= target.top - 4 &&
                    n.right <= target.right + 4 && n.bottom <= target.bottom + 4
            }
            innerLocatables
                .sortedWith(
                    compareByDescending<LayoutNode> {
                        val c = if (it.selectorBy == "text") (textCounts[it.rawSelectorValue] ?: 0) else (descCounts[it.rawSelectorValue] ?: 0)
                        if (c <= 1) 1 else 0
                    }.thenBy { if (it.clickableAncestorSteps > 0) it.clickableAncestorSteps else 99 }
                )
                .take(3)
                .forEach { anchor ->
                    val by = anchor.selectorBy
                    val raw = anchor.rawSelectorValue
                    val uniq = (if (by == "text") textCounts[raw] else descCounts[raw])?.let { it <= 1 } ?: true
                    val steps = when {
                        anchor.clickableAncestorSteps > 0 -> anchor.clickableAncestorSteps
                        anchor.depth > target.depth && target.depth > 0 -> (anchor.depth - target.depth).coerceIn(1, 12)
                        else -> 0
                    }
                    val cp = if (steps > 0) "p$steps" else "k"
                    out += SelectorProposal(
                        title = "子锚点 $by(\"${raw.trim().take(10)}\") ↑$cp",
                        strategy = "child_anchor",
                        by = by,
                        value = raw,
                        compass = cp,
                        code = buildLocateCode(by, raw, cp),
                        pickupCode = buildPickupCode(anchor, cp),
                        uniqueOnScreen = uniq,
                        score = if (uniq) 92 else 70
                    )
                    if (cp != "k") {
                        out += SelectorProposal(
                            title = "子锚点 $by(\"${raw.trim().take(10)}\") ↑k（抗改版）",
                            strategy = "child_anchor_k",
                            by = by,
                            value = raw,
                            compass = "k",
                            code = buildLocateCode(by, raw, "k"),
                            pickupCode = buildPickupCode(anchor, "k"),
                            uniqueOnScreen = uniq,
                            score = if (uniq) 90 else 68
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
            val uniqueSibling = siblings.firstOrNull { sib ->
                val cnt = if (sib.selectorBy == "text") (textCounts[sib.rawSelectorValue] ?: 0) else (descCounts[sib.rawSelectorValue] ?: 0)
                cnt <= 1
            }
            if (uniqueSibling != null) {
                val delta = target.indexInParent - uniqueSibling.indexInParent
                if (delta != 0) {
                    val step = if (delta > 0) "s>$delta" else "s<${-delta}"
                    val fullCompass = if (target.clickable) step else "$step>k"
                    val by = uniqueSibling.selectorBy
                    val raw = uniqueSibling.rawSelectorValue
                    out += SelectorProposal(
                        title = "兄弟锚点 $by(\"${raw.trim().take(10)}\") → $fullCompass",
                        strategy = "sibling_compass",
                        by = by,
                        value = raw,
                        compass = fullCompass,
                        code = buildLocateCode(by, raw, fullCompass),
                        pickupCode = buildPickupCode(uniqueSibling, fullCompass),
                        uniqueOnScreen = true,
                        score = 89
                    )
                }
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
                        "wait(locate, Infinity, 200, { then: w => w.click() });"
                } else {
                    "$chained.findOne(3000).click();"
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
                    score = if (comboCount <= 1) 86 else 60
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
                score = 40
            )
        }

        return out
            .distinctBy { listOf(it.by, it.value, it.compass, it.strategy) }
            .sortedByDescending { it.score }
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
