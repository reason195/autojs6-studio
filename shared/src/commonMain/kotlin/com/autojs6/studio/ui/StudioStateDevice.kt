package com.autojs6.studio.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.autojs6.studio.ai.BlockPatch
import com.autojs6.studio.ai.BlockPatchOp
import com.autojs6.studio.ai.LlmClient
import com.autojs6.studio.ai.LlmConfig
import com.autojs6.studio.ai.LlmModelInfo
import com.autojs6.studio.ai.LlmProviderId
import com.autojs6.studio.audit.AuditController
import com.autojs6.studio.audit.AuditRow
import com.autojs6.studio.bridge.BridgeException
import com.autojs6.studio.bridge.CallMcpGatewayOptions
import com.autojs6.studio.bridge.DeviceInfo
import com.autojs6.studio.bridge.DualMcpGateway
import com.autojs6.studio.bridge.McpClient
import com.autojs6.studio.bridge.McpServerId
import com.autojs6.studio.bridge.ProxyPinBridge
import com.autojs6.studio.bridge.ProxyPinFlow
import com.autojs6.studio.security.Redaction
import com.autojs6.studio.security.RedactionReport
import com.autojs6.studio.security.UrlSecurity
import com.autojs6.studio.catalog.CodeGen
import com.autojs6.studio.diagnose.Diagnose
import com.autojs6.studio.diagnose.Issue
import com.autojs6.studio.model.ParamValue
import com.autojs6.studio.model.Block
import com.autojs6.studio.model.Project
import com.autojs6.studio.model.newBlock
import com.autojs6.studio.store.ProjectRepo
import com.autojs6.studio.model.Samples
import com.autojs6.studio.picker.PickKind
import com.autojs6.studio.picker.PickTarget
import com.autojs6.studio.picker.PickerController
import com.autojs6.studio.picker.PickerState
import com.autojs6.studio.platform.Platform
import com.autojs6.studio.platform.nowMillis
import com.autojs6.studio.recorder.RecorderController
import com.autojs6.studio.recorder.RecorderState
import com.autojs6.studio.runtime.LogEntry
import com.autojs6.studio.runtime.RunResult
import com.autojs6.studio.step.StepEntry
import com.autojs6.studio.step.StepTemplates
import com.autojs6.studio.step.TemplateActionDef
import com.autojs6.studio.step.NodeTapStep
import io.ktor.client.HttpClient
import io.ktor.client.engine.HttpClientEngineFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

    // ---- device --------------------------------------------------------------
    internal fun StudioState.normUrl(url: String): String = url.trim().trimEnd('/')

    /** scheme://host:port，用于判断地址变更是否跨主机；缺省端口按原文比较，宁可多清一次令牌。 */
    internal fun StudioState.urlAuthority(raw: String): String {
        val s = raw.trim()
        if (s.isEmpty()) return ""
        val schemeEnd = s.indexOf("://")
        val start = if (schemeEnd >= 0) schemeEnd + 3 else 0
        if (start >= s.length) return ""
        val rest = s.substring(start)
        val end = rest.indexOfFirst { it == '/' || it == '?' || it == '#' }
        return (if (end >= 0) rest.substring(0, end) else rest).lowercase()
    }

    /** 已按 URL 保存的 ProxyPin 令牌；预置设备、导入配置和手动输入都会写进同一张表。 */
    internal fun StudioState.proxyPinTokenFor(url: String): String =
        bridge.authMap()[normUrl(url)]?.removePrefix("Bearer ").orEmpty()

    private val URL_BASIC_AUTH_RE = Regex("""://([^/@\s]+)@""")
    private val URL_QUERY_SECRET_RE = Regex(
        """([?&])(token|key|api_key|apikey|access_token|secret|password|passwd|pwd|auth|session|sid|wskey)=([^&#\s]+)""",
        RegexOption.IGNORE_CASE
    )
    private val URL_FRAGMENT_SECRET_RE = Regex(
        """(#[^\s]*?(?:token|key|secret|password|auth)=)([^&\s]+)""",
        RegexOption.IGNORE_CASE
    )

    internal fun StudioState.redactUrlForLog(raw: String): String = raw
        .replace(URL_BASIC_AUTH_RE, "://***@")
        .replace(URL_QUERY_SECRET_RE, "$1$2=***")
        .replace(URL_FRAGMENT_SECRET_RE, "$1***")

    internal fun StudioState.safeErrorMessage(e: Throwable): String {
        val raw = e.message?.takeIf { it.isNotBlank() } ?: e::class.simpleName.orEmpty()
        return com.autojs6.studio.security.Redaction.redactTextPatterns(redactUrlForLog(raw)).text
    }

    /** 令牌只在 [updateBridgeToken]/[switchDevice] 等明确绑定地址时写入 authMap，这里不再按当前输入框重绑。 */
    fun StudioState.applyBridgeConfig() {
        bridge.setUrl(bridgeUrl)
    }

    fun StudioState.connectDevice() {
        connectJob?.cancel()
        val mySeq = ++connectSeq
        val targetUrl = bridgeUrl
        val targetNorm = normUrl(targetUrl)
        deviceLog = emptyList()
        deviceInfo = null
        deviceStatusText = "真机：连接中…"
        deviceStatusLevel = "run"
        applyBridgeConfig()
        connectJob = scope.launch {
            try {
                val ms = withContext(Dispatchers.Default) { bridge.ping() }
                if (connectSeq != mySeq || normUrl(bridgeUrl) != targetNorm) return@launch
                appendDevice("ok", "MCP 握手成功（${ms}ms）")
                val info = withContext(Dispatchers.Default) { bridge.deviceInfo() }
                if (connectSeq != mySeq || normUrl(bridgeUrl) != targetNorm) return@launch
                deviceInfo = info
                deviceStatusText = "真机：${info.label}"
                deviceStatusLevel = "ok"
                repo.saveDevice(targetUrl, info.label)
                recomputeDiag()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e // M1: cancellation must propagate, or Stop/close never takes effect
            } catch (e: Exception) {
                if (connectSeq != mySeq || normUrl(bridgeUrl) != targetNorm) return@launch
                appendDevice("error", describeBridgeFailure(e))
                deviceStatusText = "真机：连接失败"
                deviceStatusLevel = "err"
            }
        }
    }

    fun StudioState.pingDevice() {
        val targetNorm = normUrl(bridgeUrl)
        applyBridgeConfig()
        scope.launch {
            try {
                val ms = withContext(Dispatchers.Default) { bridge.ping() }
                if (normUrl(bridgeUrl) != targetNorm) return@launch
                appendDevice("ok", "Ping 正常（${ms}ms）")
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e // M1: cancellation must propagate, or Stop/close never takes effect
            } catch (e: Exception) {
                if (normUrl(bridgeUrl) != targetNorm) return@launch
                appendDevice("error", "Ping 失败：${safeErrorMessage(e)}")
            }
        }
    }

    /**
     * 从 ui_dump（含 ui_find 补充节点）里挑出可操作控件：
     *  - 保留原始 text/desc（不做 trim，避免吃掉如 `"国家补贴×超级补贴, "` 的尾随空格导致精确匹配失败）；
     *  - 补齐 desc（兼容 desc / contentDescription / description）；
     *  - 通过祖先/子孙可点击关系，把「文字在子节点、可点在父/祖父容器 (`compass("p2")`) 或子容器」的节点全部纳入；
     *  - 放宽长度与数量上限，避免复杂电商页遗漏大量入口。
     */
    internal fun StudioState.extractAutoCandidates(dump: JsonObject?): List<AutoCand> {
        if (dump == null) return emptyList()
        val parsed = parseLayoutNodes(dump)
        val out = LinkedHashMap<String, AutoCand>()
        val clickableFlags = HashMap<String, Boolean>()
        val action = Regex("^(去|立即|马上|点击|继续|领取|签到|逛|看|完成|打开|搜索|查|抢|报名|参与|做任务|浏览|查看|领|抽|兑|换|下载|安装|开启|授权|同意)")
        val taskWords = Regex("(签到|领取|去完成|做任务|浏览|逛|看视频|赚|开宝箱|抽奖|参与|报名|抢|领券|领豆|金币|奖励|打卡|任务|福利|红包|优惠|补贴)")
        // 只对纯底部固定导航词在「完全不可点（含父/子容器也不可点）」时降权；不再误杀「国家补贴」「秒杀」等活动入口
        val navOnlyWhenNotClickable = setOf("首页", "推荐", "关注", "我的", "购物车", "消息", "分类")
        val dismissWords = setOf("返回", "关闭", "取消", "暂不", "以后再说", "跳过")
        fun score(v: String, effClickable: Boolean, selfClickable: Boolean): Int {
            val clean = v.trim()
            if (clean in navOnlyWhenNotClickable && !selfClickable) return -1
            if (clean in dismissWords && !selfClickable) return -1
            var s = when {
                selfClickable -> 2
                effClickable -> 1
                else -> 0
            }
            if (taskWords.containsMatchIn(clean)) s += 3
            if (action.containsMatchIn(clean)) s += 2
            return s
        }

        for (n in parsed) {
            if (out.size >= 200) break
            val rawText = n.text.takeIf { it.isNotBlank() }.orEmpty()
            val rawDesc = n.desc.takeIf { it.isNotBlank() }.orEmpty()
            val label = rawText.ifEmpty { rawDesc }
            if (label.isEmpty() || label.length > 60) continue
            val clean = label.trim()
            if (!n.clickable && (clean in navOnlyWhenNotClickable || clean in dismissWords)) continue
            val effClick = n.effectiveClickable
            val worth = effClick || taskWords.containsMatchIn(clean) || action.containsMatchIn(clean) || clean.length <= 24
            if (worth && !out.containsKey(label)) {
                out[label] = AutoCand(if (rawText.isNotEmpty()) "text" else "desc", label)
                clickableFlags[label] = effClick
            }
        }

        val ranked = out.values
            .map { cand ->
                val eff = clickableFlags[cand.value] == true
                val self = parsed.any { (it.text == cand.value || it.desc == cand.value) && it.clickable }
                cand to score(cand.value, eff, self)
            }
            .filter { it.second >= 0 }
            .sortedWith(compareByDescending<Pair<AutoCand, Int>> { it.second }.thenBy { it.first.value.length })
            .map { it.first }
        return (if (ranked.isNotEmpty()) ranked else out.values.toList()).take(200)
    }

    /** 读取非空字符串并做 trim（仅用于数值/类名/id 等结构字段）。 */
    private fun jsonStr(el: JsonObject, vararg keys: String): String {
        for (k in keys) {
            val s = (el[k] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
            if (s.isNotEmpty()) return s
        }
        return ""
    }

    /** 读取原始文本/描述（不 trim 尾随空格，如 `"国家补贴×超级补贴, "`，避免精确选择器失效）。 */
    private fun jsonRawStr(el: JsonObject, vararg keys: String): String {
        for (k in keys) {
            val s = (el[k] as? JsonPrimitive)?.contentOrNull.orEmpty()
            if (s.isNotBlank()) return s
        }
        return ""
    }

    private fun jsonBool(el: JsonObject, key: String): Boolean {
        val p = el[key] as? JsonPrimitive ?: return false
        return p.booleanOrNull == true || p.contentOrNull == "true"
    }

    private fun parseBounds(el: JsonObject): IntArray {
        val b = el["bounds"] ?: el["boundsInScreen"] ?: return intArrayOf(0, 0, 0, 0)
        when (b) {
            is JsonArray -> {
                val n = b.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.toIntOrNull() }
                if (n.size >= 4) return intArrayOf(n[0], n[1], n[2], n[3])
            }
            is JsonObject -> {
                fun g(vararg ks: String) = jsonStr(b, *ks).toIntOrNull() ?: 0
                val l = g("left", "l"); val t = g("top", "t")
                val r = g("right", "r"); val bo = g("bottom", "b")
                if (r != 0 || bo != 0) return intArrayOf(l, t, r, bo)
            }
            is JsonPrimitive -> {
                val m = Regex("\\[\\s*(-?\\d+)\\s*,\\s*(-?\\d+)\\s*\\]\\s*\\[\\s*(-?\\d+)\\s*,\\s*(-?\\d+)\\s*\\]")
                    .find(b.contentOrNull.orEmpty())
                if (m != null) {
                    return intArrayOf(
                        m.groupValues[1].toIntOrNull() ?: 0, m.groupValues[2].toIntOrNull() ?: 0,
                        m.groupValues[3].toIntOrNull() ?: 0, m.groupValues[4].toIntOrNull() ?: 0
                    )
                }
            }
            else -> Unit
        }
        return intArrayOf(0, 0, 0, 0)
    }

    /**
     * 阶段 3 展示的候选：可定位节点，按「自身可点 > 父可点(pN) > 子可点 > 仅文本」再按屏幕位置排序。
     * 同一文案 + 同一位置只保留一条；同名但位置不同的按钮全部保留，由 UI 用 #序号 区分。
     */
    internal fun stepCandidateNodes(nodes: List<LayoutNode>): List<LayoutNode> =
        nodes.filter { it.locatable }
            .sortedWith(
                compareByDescending<LayoutNode> {
                    when {
                        it.clickable -> 3
                        it.clickableAncestorSteps > 0 -> 2
                        it.clickableDescendant -> 1
                        else -> 0
                    }
                }.thenBy { it.top }.thenBy { it.left }
            )
            .distinctBy { listOf(it.text, it.desc, it.left, it.top, it.right, it.bottom) }

    /**
     * 解析 ui_dump(json)（兼容扁平 nodes 数组与递归 children 树），并合并 `supplementNodes`
     *（来自 `ui_find` 补充扫描的漏网节点）：
     *  - 保留所有中间空容器的 depth 栈，精确算出每个节点的 `clickableAncestorSteps`（即 `compass("pN")`）
     *    与 `clickableDescendant`（子树是否含可点击容器）；
     *  - 保留原始 `text`/`desc` 不 trim，防止丢失尾随空格。
     */
    internal fun parseLayoutNodes(dump: JsonObject?): List<LayoutNode> =
        parseLayoutNodesInternal(dump, keepEmptyContainers = false)

    /**
     * 解析全量布局范围节点（保留所有带有效 bounds 的容器与叶子节点，不丢弃无文案容器），
     * 供 AutoJs6 风格的「布局范围分析」一格一格叠加绘制与多层穿透点选。
     */
    internal fun parseAllBoundsNodes(dump: JsonObject?): List<LayoutNode> =
        parseLayoutNodesInternal(dump, keepEmptyContainers = true)

    /** 从节点 bounds 推算设备像素尺寸（兜底 1080×2376），用于布局范围框与截屏精确对齐。 */
    internal fun inferScreenSize(nodes: List<LayoutNode>, fallbackW: Int = 1080, fallbackH: Int = 2376): Pair<Int, Int> {
        var maxR = 0
        var maxB = 0
        // 优先取根容器（depth <= 2）的尺寸，避免横滑列表超出屏幕宽度的子项拉偏屏幕宽
        val roots = nodes.filter { it.depth <= 2 && it.left == 0 && it.top == 0 && it.right in 320..3000 && it.bottom in 480..4000 }
        if (roots.isNotEmpty()) {
            maxR = roots.maxOf { it.right }
            maxB = roots.maxOf { it.bottom }
        } else {
            nodes.forEach { n ->
                if (n.right in 320..2200) maxR = maxOf(maxR, n.right)
                if (n.bottom in 480..3600) maxB = maxOf(maxB, n.bottom)
            }
        }
        return (if (maxR >= 320) maxR else fallbackW) to (if (maxB >= 480) maxB else fallbackH)
    }

    private fun parseLayoutNodesInternal(dump: JsonObject?, keepEmptyContainers: Boolean): List<LayoutNode> {
        if (dump == null) return emptyList()
        val out = ArrayList<LayoutNode>()
        data class ClickableBox(val depth: Int, val left: Int, val top: Int, val right: Int, val bottom: Int) {
            val area: Long get() = (right - left).toLong() * (bottom - top).toLong()
        }
        val clickableBoxes = ArrayList<ClickableBox>()

        val flatNodes = dump["nodes"] as? JsonArray
        val isFlatDump = flatNodes != null && flatNodes.isNotEmpty() &&
            flatNodes.all { it is JsonObject && it["children"] == null }
        if (isFlatDump) {
            data class RawEntry(
                val depth: Int,
                val indexInParent: Int,
                val cls: String,
                val text: String,
                val desc: String,
                val id: String,
                val clickable: Boolean,
                val bounds: IntArray,
                var parentRawIndex: Int = -1,
                var clickableAncestorSteps: Int = -1,
                var clickableDescendant: Boolean = false
            )

            val entries = flatNodes.map { el ->
                val obj = el as JsonObject
                val depth = (obj["depth"] as? JsonPrimitive)?.contentOrNull?.toIntOrNull() ?: 0
                val idxInParent = (obj["index"] as? JsonPrimitive)?.contentOrNull?.toIntOrNull()
                    ?: (obj["indexInParent"] as? JsonPrimitive)?.contentOrNull?.toIntOrNull()
                    ?: -1
                val click = jsonBool(obj, "clickable")
                val b = parseBounds(obj)
                if (click && b[2] > b[0] && b[3] > b[1]) {
                    clickableBoxes += ClickableBox(depth, b[0], b[1], b[2], b[3])
                }
                RawEntry(
                    depth = depth,
                    indexInParent = idxInParent,
                    cls = jsonStr(obj, "className", "class"),
                    text = jsonRawStr(obj, "text"),
                    desc = jsonRawStr(obj, "desc", "contentDescription", "description"),
                    id = jsonStr(obj, "resourceId", "id", "viewId"),
                    clickable = click,
                    bounds = b,
                    clickableAncestorSteps = if (click) 0 else -1
                )
            }

            // 先序遍历利用 depth 栈回溯父链，计算 parentRawIndex、向上最近 clickable 祖先步数与向下 clickable 子孙标记
            val stack = ArrayList<Int>()
            for (i in entries.indices) {
                val cur = entries[i]
                while (stack.isNotEmpty() && entries[stack.last()].depth >= cur.depth) {
                    stack.removeAt(stack.lastIndex)
                }
                if (stack.isNotEmpty()) {
                    cur.parentRawIndex = stack.last()
                }
                if (!cur.clickable) {
                    var steps = 1
                    for (sIdx in stack.lastIndex downTo 0) {
                        if (entries[stack[sIdx]].clickable) {
                            cur.clickableAncestorSteps = steps
                            break
                        }
                        steps++
                    }
                } else {
                    for (ancIdx in stack) {
                        entries[ancIdx].clickableDescendant = true
                    }
                }
                stack.add(i)
            }

            // 把保留下来的节点按原始索引映射到输出索引，从而为 LayoutBoundsInspector 提供精确 parentIndex 链
            val rawToOut = IntArray(entries.size) { -1 }
            for (i in entries.indices) {
                val e = entries[i]
                if (out.size >= 800) break
                val hasValidBounds = e.bounds[2] > e.bounds[0] && e.bounds[3] > e.bounds[1]
                val hasMeta = e.text.isNotEmpty() || e.desc.isNotEmpty() || e.id.isNotEmpty()
                if (hasMeta || (keepEmptyContainers && hasValidBounds)) {
                    var pRaw = e.parentRawIndex
                    var pOut = -1
                    while (pRaw in entries.indices) {
                        val mapped = rawToOut[pRaw]
                        if (mapped >= 0) {
                            pOut = mapped
                            break
                        }
                        pRaw = entries[pRaw].parentRawIndex
                    }
                    rawToOut[i] = out.size
                    out += LayoutNode(
                        depth = e.depth,
                        className = e.cls,
                        text = e.text,
                        desc = e.desc,
                        id = e.id,
                        clickable = e.clickable,
                        left = e.bounds[0],
                        top = e.bounds[1],
                        right = e.bounds[2],
                        bottom = e.bounds[3],
                        clickableAncestorSteps = e.clickableAncestorSteps,
                        clickableDescendant = e.clickableDescendant,
                        indexInParent = e.indexInParent,
                        parentIndex = pOut
                    )
                }
            }
        } else {
            fun collect(el: JsonElement?, depth: Int, ancClickable: List<Boolean>): Boolean {
                if (out.size >= 800) return false
                when (el) {
                    is JsonObject -> {
                        val text = jsonRawStr(el, "text")
                        val desc = jsonRawStr(el, "desc", "contentDescription", "description")
                        val id = jsonStr(el, "resourceId", "id", "viewId")
                        val cls = jsonStr(el, "className", "class")
                        val clickable = jsonBool(el, "clickable")
                        val bounds = parseBounds(el)
                        val ancSteps = if (clickable) 0 else {
                            val idx = ancClickable.indexOfLast { it }
                            if (idx >= 0) ancClickable.size - idx else -1
                        }
                        val nextAnc = ancClickable + clickable
                        val insertPos = out.size
                        val hasValidBounds = bounds[2] > bounds[0] && bounds[3] > bounds[1]
                        val keep = (text.isNotEmpty() || desc.isNotEmpty() || id.isNotEmpty()) ||
                            (keepEmptyContainers && hasValidBounds)
                        if (keep) {
                            out += LayoutNode(
                                depth = depth, className = cls, text = text, desc = desc, id = id,
                                clickable = clickable,
                                left = bounds[0], top = bounds[1], right = bounds[2], bottom = bounds[3],
                                clickableAncestorSteps = ancSteps,
                                clickableDescendant = false
                            )
                        }
                        var childHasClickable = false
                        val kids = el["children"] ?: el["nodes"]
                        if (kids != null) {
                            childHasClickable = collect(kids, depth + 1, nextAnc)
                        } else {
                            el.forEach { (k, v) ->
                                if (k != "children" && k != "nodes" && k != "supplementNodes") {
                                    if (collect(v, depth, nextAnc)) childHasClickable = true
                                }
                            }
                        }
                        if (keep && childHasClickable && insertPos < out.size) {
                            out[insertPos] = out[insertPos].copy(clickableDescendant = true)
                        }
                        return clickable || childHasClickable
                    }
                    is JsonArray -> {
                        var anyClick = false
                        el.forEach { if (collect(it, depth, ancClickable)) anyClick = true }
                        return anyClick
                    }
                    else -> return false
                }
            }
            collect(dump, 0, emptyList())
        }

        // 合并 ui_find 补充扫描到的漏网节点
        val extra = dump["supplementNodes"] as? JsonArray
        if (extra != null && extra.isNotEmpty()) {
            val seen = HashSet<String>(out.size * 2)
            out.forEach { n ->
                seen += "${n.text}\u0000${n.desc}\u0000${n.left},${n.top},${n.right},${n.bottom}"
            }
            for (el in extra) {
                if (out.size >= 1000) break
                val obj = el as? JsonObject ?: continue
                val text = jsonRawStr(obj, "text")
                val desc = jsonRawStr(obj, "desc", "contentDescription", "description")
                val id = jsonStr(obj, "resourceId", "id", "viewId")
                if (text.isEmpty() && desc.isEmpty() && id.isEmpty()) continue
                val bounds = parseBounds(obj)
                val validBounds = bounds[2] > bounds[0] && bounds[3] > bounds[1] && bounds[2] > 0 && bounds[3] > 0
                if (!validBounds) continue
                val key = "$text\u0000$desc\u0000${bounds[0]},${bounds[1]},${bounds[2]},${bounds[3]}"
                if (!seen.add(key)) continue
                val click = jsonBool(obj, "clickable")
                val depth = (obj["depth"] as? JsonPrimitive)?.contentOrNull?.toIntOrNull() ?: 0
                val ancSteps = if (click) 0 else {
                    val enclosing = clickableBoxes
                        .filter { box ->
                            box.left <= bounds[0] + 4 && box.top <= bounds[1] + 4 &&
                                box.right >= bounds[2] - 4 && box.bottom >= bounds[3] - 4
                        }
                        .minByOrNull { it.area }
                    when {
                        enclosing != null && depth > enclosing.depth && enclosing.depth > 0 ->
                            (depth - enclosing.depth).coerceAtMost(12)
                        else -> -1
                    }
                }
                out += LayoutNode(
                    depth = depth,
                    className = jsonStr(obj, "className", "class"),
                    text = text,
                    desc = desc,
                    id = id,
                    clickable = click,
                    left = bounds[0],
                    top = bounds[1],
                    right = bounds[2],
                    bottom = bounds[3],
                    clickableAncestorSteps = ancSteps
                )
            }
        }

        return out
    }

    /** 把解析出的节点渲染成缩进文本树，供「界面树」原始视图展示。 */
    internal fun layoutNodesToText(nodes: List<LayoutNode>): String =
        nodes.joinToString("\n") { n ->
            buildString {
                repeat(n.depth.coerceAtMost(20)) { append("  ") }
                append(n.shortClass)
                when {
                    n.clickable -> append(" ●")
                    n.compassPath.isNotEmpty() -> append(" ↑").append(n.compassPath)
                    n.clickableDescendant -> append(" ↓子可点")
                }
                if (n.text.isNotEmpty()) append(" text=\"").append(n.text).append('"')
                if (n.desc.isNotEmpty()) append(" desc=\"").append(n.desc).append('"')
                if (n.id.isNotEmpty()) append(" id=").append(n.id.substringAfterLast('/'))
                if (n.right > n.left && n.bottom > n.top) append(" [").append(n.left).append(',').append(n.top)
                    .append('-').append(n.right).append(',').append(n.bottom).append(']')
            }
        }
