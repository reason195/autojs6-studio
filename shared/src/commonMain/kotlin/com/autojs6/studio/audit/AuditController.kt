package com.autojs6.studio.audit

import com.autojs6.studio.bridge.McpClient
import com.autojs6.studio.bridge.SelectorDialectTranslator
import com.autojs6.studio.bridge.parseNodes
import com.autojs6.studio.catalog.Catalog
import com.autojs6.studio.model.Block
import com.autojs6.studio.model.Project
import com.autojs6.studio.picker.Candidate
import com.autojs6.studio.picker.PickerLogic
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

enum class AuditStatus { IDLE, UNIQUE, MULTIPLE, MISSING, ERROR, EXPR }

data class AuditRow(
    val blockId: String,
    val scope: String,
    val name: String,
    val by: String,
    val value: String,
    /** 实际发给桥接查询的值；Kit 的 regex 需要按 Kit 运行时的「部分匹配、忽略大小写」语义包装。 */
    val queryValue: String = value,
    /** Kit 正则模式（textMatches/descMatches 由 match="regex" 映射而来）：不提供覆盖语义的精确候选自动修复。 */
    val isKitRegex: Boolean = false,
    val expr: String,
    var status: AuditStatus = AuditStatus.IDLE,
    var count: Int? = null,
    var note: String = "",
    var fix: Pair<String, String>? = null,
    var score: Int? = null
)

/**
 * Selector health check: every by/value selector in the project is verified against the live
 * screen. Multiple hits are narrowed by trying the hit nodes' own candidates, and a single
 * unique alternative becomes a one-click fix. Read-only until the user applies fixes.
 */
class AuditController(
    private val bridge: McpClient,
    private val onRows: (List<AuditRow>, String) -> Unit
) {
    private val bySet = setOf(
        "id", "idMatches", "idMatch", "idContains", "idStartsWith", "idEndsWith",
        "text", "textContains", "textMatches", "textMatch", "textStartsWith", "textEndsWith",
        "desc", "descContains", "descMatches", "descMatch", "descStartsWith", "descEndsWith",
        "content", "contentContains", "contentMatches", "contentMatch",
        "className", "classNameContains", "classNameMatches", "classNameMatch"
    )
    private val fn = bySet.associateWith { it }

    var rows: List<AuditRow> = emptyList()
        private set

    /**
     * Bumped by every [run]. A previous run that was merely cancelled (not yet resumed) used to
     * hold `busy` until its `finally` ran, so a quick second click saw `busy == true` and
     * returned immediately — the panel kept showing the cancelled run's results. Instead of the
     * flag, the older run notices it has been superseded and stops touching state.
     */
    private var generation = 0

    fun selText(by: String, value: String): String =
        (fn[by] ?: "text") + "(" + PickerLogic.quote(value) + ")"

    /**
     * Kit 运行时用 `new RegExp(value, 'i').test(text)`：子串匹配、忽略大小写。
     * 桥接的 *Matches 是整串匹配且区分大小写，所以体检时必须把 pattern 包成同样语义，
     * 否则会对同一个选择器给出和真机相反的结论。报告里仍展示用户填写的原始 value。
     */
    private fun kitRegexQuery(pattern: String): String {
        val t = pattern.trim()
        if (t.isEmpty()) return ".*"
        val hasStart = t.startsWith("^")
        val hasEnd = t.endsWith("$")
        val body = "(?:$t)"
        return "(?i)" + when {
            hasStart && hasEnd -> body
            hasStart -> "$body.*"
            hasEnd -> ".*$body"
            else -> ".*$body.*"
        }
    }

    fun collect(project: Project): List<AuditRow> {
        val out = mutableListOf<AuditRow>()
        fun add(b: Block, scope: String) {
            val p = b.params
            val rawBy = p["by"]?.asText() ?: ""
            val match = p["match"]?.asText() ?: ""
            val isKit = b.type in setOf("kitWaitFor", "kitClick")
            val by = if (isKit) {
                if (rawBy !in setOf("text", "desc")) return
                when (match) {
                    "contains" -> "${rawBy}Contains"
                    "regex" -> "${rawBy}Matches"
                    else -> rawBy
                }
            } else rawBy
            val value = p["value"]?.asText() ?: ""
            if (by !in bySet || value.isBlank()) return
            val expr = p["expr"]?.asText()?.takeIf { it.isNotBlank() } ?: ""
            val queryValue = if (isKit && match == "regex") kitRegexQuery(value) else value
            val def = Catalog.byType(b.type)
            out += AuditRow(
                blockId = b.id,
                scope = scope,
                name = def?.let { Catalog.cleanName(it) } ?: b.type,
                by = by,
                value = value,
                queryValue = queryValue,
                isKitRegex = isKit && match == "regex",
                expr = expr,
                status = if (expr.isNotEmpty()) AuditStatus.EXPR else AuditStatus.IDLE,
                note = if (expr.isNotEmpty()) "已填表达式，代码走 expr，by/value 不再使用" else ""
            )
        }
        fun walk(list: List<Block>, scope: String) {
            list.forEach { b ->
                add(b, scope)
                b.children.forEach { (_, kids) -> walk(kids, scope) }
            }
        }
        walk(project.root.children["body"].orEmpty(), "主程序")
        project.modules.forEach { m -> walk(m.children["body"].orEmpty(), "模块：${m.name}") }
        return out
    }

    suspend fun run(project: Project) {
        val gen = ++generation
        rows = collect(project)
        onRows(rows, if (rows.isEmpty()) "项目里没有 by/value 选择器积木" else "正在逐个校验…")
        if (rows.isEmpty()) return
        for (i in rows.indices) {
            // Each auditOne is a phone round-trip (up to 15 s); stop promptly when the user
            // closes the panel or starts a newer audit instead of finishing stale rows.
            currentCoroutineContext().ensureActive()
            if (gen != generation) return
            // auditOne 是一次可达 15 秒的网络往返。先拿局部结果，回来后再确认自己仍是
            // 最新一次体检；否则旧协程会用旧列表覆盖新一次体检的进度。
            val updated = auditOne(rows[i])
            if (gen != generation) return
            rows = rows.toMutableList().also { it[i] = updated }
            onRows(rows, "体检中 ${i + 1}/${rows.size}…")
        }
        if (gen != generation) return
        val bad = rows.count { it.status in setOf(AuditStatus.MULTIPLE, AuditStatus.MISSING, AuditStatus.ERROR) }
        onRows(
            rows,
            if (bad > 0) "$bad 个选择器有问题：能自动收窄的已给建议，其余用「拾取器」重拾；修好会先快照。"
            else "全部唯一，没有需要改的选择器。"
        )
    }

    private suspend fun auditOne(row: AuditRow): AuditRow {
        if (row.expr.isNotEmpty()) return row.copy(status = AuditStatus.EXPR)
        val selectors = SelectorDialectTranslator.toBridgeSelectors(row.by, row.queryValue)
        val selector = selectors.first()
        return try {
            val (hitCount, hitNodes) = if (selectors.size == 1) {
                val f = bridge.uiFind(selector, 20)
                f.count to parseNodes(f.nodesJson)
            } else {
                val merged = LinkedHashMap<String, JsonObject>()
                var fallbackSum = 0
                for (sel in selectors) {
                    val f = bridge.uiFind(sel, 20)
                    val parsed = parseNodes(f.nodesJson)
                    if (parsed.isEmpty()) fallbackSum += f.count
                    parsed.forEach { n -> merged.putIfAbsent(n.toString(), n) }
                }
                val count = if (merged.isNotEmpty()) merged.size else fallbackSum
                count to merged.values.toList()
            }
            when (hitCount) {
                0 -> {
                    var note = "这条选择器在当前页面找不到节点"
                    var nearFix: Pair<String, String>? = null
                    try {
                        val explain = bridge.explainSelector(selector)
                        val o = PickerLogic.json.parseToJsonElement(explain).let { it as? JsonObject }
                        val fail = (o?.get("firstFail") as? JsonPrimitive)?.contentOrNull
                            ?: (o?.get("firstFailingCondition") as? JsonPrimitive)?.contentOrNull
                        if (!fail.isNullOrBlank()) note += "；卡在「$fail」"
                        val near = (o?.get("nearMisses") as? JsonArray)
                            ?.mapNotNull { it as? JsonObject }
                            ?.firstOrNull()
                        if (near != null) {
                            val nNode = PickerLogic.normalize(near)
                            val hintLabel = nNode.text.ifBlank { nNode.desc }.ifBlank { nNode.id }
                            if (hintLabel.isNotBlank()) note += "；接近节点「${hintLabel.take(24)}」"
                            val nearCand = PickerLogic.buildCandidates(nNode).firstOrNull()
                            if (nearCand != null && (nearCand.by != row.by || nearCand.value != row.value)) {
                                val check = runCatching {
                                    bridge.uiFind(SelectorDialectTranslator.toBridgeSelector(nearCand.by, nearCand.value), 5)
                                }.getOrNull()
                                if (check?.count == 1) nearFix = nearCand.by to nearCand.value
                            }
                        }
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        // explainSelector 仅补充排查信息，失败时保留基础提示
                    }
                    row.copy(
                        status = AuditStatus.MISSING,
                        count = 0,
                        note = note + if (row.isKitRegex && nearFix != null) "（正则不自动替换为精确匹配，请调整正则或改用「包含」模式）" else "",
                        fix = if (row.isKitRegex) null else nearFix
                    )
                }
                1 -> {
                    val node = hitNodes.firstOrNull()?.let { PickerLogic.normalize(it) }
                    val score = node?.let { PickerLogic.scoreOf(Candidate(row.by, row.value, ""), it, 1) }
                    row.copy(status = AuditStatus.UNIQUE, count = 1, note = "", score = score)
                }
                else -> {
                    var note = "命中 $hitCount 个，点击会落到第一个"
                    val first = hitNodes.firstOrNull()?.let { PickerLogic.normalize(it) }
                    var fix: Pair<String, String>? = null
                    if (row.isKitRegex) {
                        note += "；正则不自动改成精确选择器，请在画布中调整正则或把匹配方式改为「包含」"
                    } else if (first != null) {
                        val alternatives = PickerLogic.buildCandidates(first)
                            .filterNot { it.by == row.by && it.value == row.value }
                        for (c in alternatives) {
                            val cf = try {
                                bridge.uiFind(SelectorDialectTranslator.toBridgeSelector(c.by, c.value), 20)
                            } catch (e: kotlinx.coroutines.CancellationException) {
                                throw e
                            } catch (_: Exception) {
                                null
                            }
                            if (cf?.count == 1) {
                                fix = c.by to c.value
                                note += "；可用 " + selText(c.by, c.value) + " 收窄到唯一"
                                break
                            }
                        }
                    }
                    row.copy(status = AuditStatus.MULTIPLE, count = hitCount, note = note, fix = fix)
                }
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e // M1: cancellation must propagate, or Stop/close never takes effect
        } catch (e: Exception) {
            row.copy(status = AuditStatus.ERROR, note = "体检失败：${e.message}")
        }
    }

    fun report(): String {
        if (rows.isEmpty()) return "选择器体检报告\n\n（还没有体检结果）\n"
        val head = "| 状态 | 积木 | 范围 | 选择器 | 说明 |\n| --- | --- | --- | --- | --- |"
        fun esc(s: String) = s.replace("|", "\\|").replace("\n", " ").replace("\r", "")
        val lines = rows.map { r ->
            val st = when (r.status) {
                AuditStatus.UNIQUE -> "唯一"
                AuditStatus.MULTIPLE -> "${r.count} 个"
                AuditStatus.MISSING -> "未找到"
                AuditStatus.ERROR -> "出错"
                AuditStatus.EXPR -> "表达式"
                AuditStatus.IDLE -> "待检"
            }
            "| $st | ${esc(r.name)} | ${esc(r.scope)} | `${esc(selText(r.by, r.value))}` | ${esc(r.note)} |"
        }
        return "选择器体检报告\n\n" + (listOf(head) + lines).joinToString("\n") + "\n"
    }
}