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
import com.autojs6.studio.ai.LlmRefineInput
import com.autojs6.studio.ai.LlmRefineOutput
import com.autojs6.studio.audit.AuditController
import com.autojs6.studio.audit.AuditRow
import com.autojs6.studio.bridge.BridgeException
import com.autojs6.studio.bridge.CallMcpGatewayOptions
import com.autojs6.studio.bridge.DeviceInfo
import com.autojs6.studio.bridge.DualMcpGateway
import com.autojs6.studio.bridge.McpClient
import com.autojs6.studio.bridge.McpServerId
import com.autojs6.studio.bridge.McpTransport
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
import com.autojs6.studio.runtime.RunControl
import com.autojs6.studio.runtime.RunEngine
import com.autojs6.studio.runtime.SimNode
import com.autojs6.studio.runtime.SimSink
import com.autojs6.studio.runtime.SimStateView
import com.autojs6.studio.runtime.TestResult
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

    /** 非开发模式下 LOCAL_BRIDGE 只是演示开关，真实请求仍走 HTTP。 */

    internal fun StudioState.redactUrlForLog(raw: String): String = raw
        .replace(Regex("""://([^/@\s]+)@"""), "://***@")
        .replace(Regex("""([?&])(token|key|secret|password)=([^&\s]+)""", RegexOption.IGNORE_CASE), "$1$2=***")

    /** 令牌只在 [updateBridgeToken]/[switchDevice] 等明确绑定地址时写入 authMap，这里不再按当前输入框重绑。 */
    fun StudioState.applyBridgeConfig() {
        bridge.setUrl(bridgeUrl)
    }

    fun StudioState.connectDevice() {
        deviceLog = emptyList()
        deviceInfo = null
        deviceStatusText = "真机：连接中…"
        deviceStatusLevel = "run"
        applyBridgeConfig()
        scope.launch {
            try {
                val ms = bridge.ping()
                appendDevice("ok", "MCP 握手成功（${ms}ms）")
                val info = bridge.deviceInfo()
                deviceInfo = info
                deviceStatusText = "真机：${info.label}"
                deviceStatusLevel = "ok"
                repo.saveDevice(bridgeUrl, info.label)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e // M1: cancellation must propagate, or Stop/close never takes effect
            } catch (e: Exception) {
                appendDevice("error", describeBridgeFailure(e))
                deviceStatusText = "真机：连接失败"
                deviceStatusLevel = "err"
            }
        }
    }

    fun StudioState.pingDevice() {
        applyBridgeConfig()
        scope.launch {
            try {
                val ms = bridge.ping()
                appendDevice("ok", "Ping 正常（${ms}ms）")
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e // M1: cancellation must propagate, or Stop/close never takes effect
            } catch (e: Exception) {
                appendDevice("error", "Ping 失败：${e.message}")
            }
        }
    }

    fun StudioState.dumpDeviceUi() {
        applyBridgeConfig()
        scope.launch {
            try {
                val text = bridge.uiDumpText(120, 20)
                deviceLog = emptyList()
                text.split('\n').take(80).forEach { appendDevice("debug", it) }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e // M1: cancellation must propagate, or Stop/close never takes effect
            } catch (e: Exception) {
                appendDevice("error", "取界面树失败：${e.message}")
            }
        }
    }

    /** 读取真机 MCP 的 tools/list，把可用工具名显示在真机页；只读，不执行任何脚本。 */

    /**
     * 从 ui_dump 里挑出可操作控件。相比旧版：
     *  - 不再强制「clickable」——很多可点区域的可点标记在父节点上，子节点只有 text/desc；
     *  - 补齐 desc（兼容 desc / contentDescription / description 三种键）；
     *  - 放宽文本长度与数量上限（12 → 30，节点遍历 300 → 800），避免「识别到的节点非常少」。
     * 动作类文案排前面，底部导航排后面。
     */
    internal fun StudioState.extractAutoCandidates(dump: JsonObject?): List<AutoCand> {
        if (dump == null) return emptyList()
        val out = LinkedHashMap<String, AutoCand>()
        // 记录每个候选是否可点击，供 score() 区分「弹层关闭按钮」和「底部导航栏返回」
        val clickableFlags = HashMap<String, Boolean>()
        val action = Regex("^(去|立即|马上|点击|继续|领取|签到|逛|看|完成|打开|搜索|查|抢|报名|参与|做任务|浏览|查看|领|抽|兑|换|下载|安装|开启|授权|同意)")
        val taskWords = Regex("(签到|领取|去完成|做任务|浏览|逛|看视频|赚|开宝箱|抽奖|参与|报名|抢|领券|领豆|金币|奖励|打卡|任务|福利|红包|优惠)")
        // 底部固定导航词：只有在「不可点」时才降权（底部导航栏的文字往往是不可点的 TextView 子节点，
        // 真正可点的是外层 FrameLayout 没有文案；而弹层上的「关闭」「返回」是 clickable=true 的按钮，
        // 不应该被压到 -1 分而丢弃）。
        val navOnlyWhenNotClickable = setOf(
            "首页", "推荐", "关注", "我的", "购物车", "消息", "分类", "二手", "爱车",
            "看病买药", "国家补贴", "大牌奥莱", "秒杀", "医药健康", "家电家居", "京东宠物",
            "直播", "更多"
        )
        // 「返回」「关闭」在导航栏上是 not-clickable 文字节点，可以降权；
        // 但在弹层/对话框里是 clickable 按钮，必须保留（score >= 0）。
        val dismissWords = setOf("返回", "关闭", "取消", "暂不", "以后再说", "跳过")
        fun score(v: String, clickable: Boolean): Int {
            // 纯导航词且不可点：直接丢弃（底部导航 tab 文字）
            if (v in navOnlyWhenNotClickable && !clickable) return -1
            // 关闭/取消类词：可点时保留（弹层操作按钮）；不可点时丢弃（装饰文字）
            if (v in dismissWords && !clickable) return -1
            var s = if (clickable) 1 else 0
            if (taskWords.containsMatchIn(v)) s += 3
            if (action.containsMatchIn(v)) s += 2
            return s
        }
        // dump 有两个来源：
        //   visibleOnly=true  → 节点数通常远小于 400，DFS 顺序不会截断弹层节点
        //   visibleOnly=false → 节点数可能达到 400（设备端硬上限），此时 DFS 靠后的弹层节点
        //                       有被截断的风险。检测到截断标记时，优先从 clickable 节点里补全。
        val isTruncated = (dump["truncated"] as? JsonPrimitive)?.booleanOrNull == true
        var seen = 0
        fun walk(el: JsonElement?) {
            if (seen >= 800 || out.size >= 200) return
            when (el) {
                is JsonObject -> {
                    seen++
                    val clickable = (el["clickable"] as? JsonPrimitive)?.booleanOrNull == true ||
                        (el["clickable"] as? JsonPrimitive)?.contentOrNull == "true"
                    val visible = (el["visibleToUser"] as? JsonPrimitive)?.booleanOrNull != false &&
                        (el["visible"] as? JsonPrimitive)?.booleanOrNull != false
                    if (visible) {
                        val text = (el["text"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
                        val desc = (el["desc"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
                            .ifEmpty { (el["contentDescription"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty() }
                            .ifEmpty { (el["description"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty() }
                        val label = text.ifEmpty { desc }
                        // 有文案才收；可点或带任务/动作词的非可点节点也收（点父节点多半能触发）
                        val worth = clickable || taskWords.containsMatchIn(label) || action.containsMatchIn(label)
                        if (label.isNotEmpty() && label.length <= 40 && !out.containsKey(label) && worth) {
                            out[label] = AutoCand(if (text.isNotEmpty()) "text" else "desc", label)
                            clickableFlags[label] = clickable
                        }
                    }
                    el.values.forEach(::walk)
                }
                is JsonArray -> el.forEach(::walk)
                else -> Unit
            }
        }
        walk(dump)

        // 截断补偿：dump 被设备端截断时（visibleOnly=false 且节点数 = 400），
        // 节点树末尾（深层/靠后的子树）的 clickable 节点可能丢失。
        // 此时再从 dump 的顶层 nodes 数组里做一次「宽松 DFS」：
        // 跳过 seen 限制，只收 clickable=true 且有文案的节点，作为安全网补入 out。
        if (isTruncated) {
            fun walkClickable(el: JsonElement?) {
                if (out.size >= 200) return
                when (el) {
                    is JsonObject -> {
                        val clickable = (el["clickable"] as? JsonPrimitive)?.booleanOrNull == true ||
                            (el["clickable"] as? JsonPrimitive)?.contentOrNull == "true"
                        if (clickable) {
                            val visible = (el["visibleToUser"] as? JsonPrimitive)?.booleanOrNull != false
                            if (visible) {
                                val text = (el["text"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
                                val desc = (el["desc"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
                                    .ifEmpty { (el["contentDescription"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty() }
                                    .ifEmpty { (el["description"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty() }
                                val label = text.ifEmpty { desc }
                                if (label.isNotEmpty() && label.length <= 40 && !out.containsKey(label)) {
                                    out[label] = AutoCand(if (text.isNotEmpty()) "text" else "desc", label)
                                    clickableFlags[label] = true
                                }
                            }
                        }
                        el.values.forEach(::walkClickable)
                    }
                    is JsonArray -> el.forEach(::walkClickable)
                    else -> Unit
                }
            }
            walkClickable(dump)
        }

        val ranked = out.values
            .map { it to score(it.value, clickableFlags[it.value] == true) }
            .filter { it.second >= 0 }
            .sortedWith(compareByDescending<Pair<AutoCand, Int>> { it.second }.thenBy { it.first.value.length })
            .map { it.first }
        return (if (ranked.isNotEmpty()) ranked else out.values.toList()).take(200)
    }

    /**
     * 把 ui_dump(json) 递归解析成带层级的 [LayoutNode] 列表：每行类名 + text/desc/id + bounds。
     * 兼容多种字段名与 bounds 结构（字符串 `[l,t][r,b]` / 对象 / 数组），供「可点击的 layouts」使用。
     */
    private fun jsonStr(el: JsonObject, vararg keys: String): String {
        for (k in keys) {
            val s = (el[k] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
            if (s.isNotEmpty()) return s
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
     * 阶段 3 展示的候选：可定位节点、可点优先、按屏幕位置排序。
     * 同一文案 + 同一位置是父子节点重复，只保留一条；同名但位置不同的按钮全部保留，
     * 由 UI 用 #序号 区分（不能按 label 直接去重，否则会隐藏真正可点的那个）。
     */
    internal fun stepCandidateNodes(nodes: List<LayoutNode>): List<LayoutNode> =
        nodes.filter { it.locatable }
            .sortedWith(compareByDescending<LayoutNode> { it.clickable }.thenBy { it.top })
            .distinctBy { listOf(it.text, it.desc, it.left, it.top, it.right, it.bottom) }

    /** 递归解析 ui_dump(json)；children/nodes 视为下一层，其余对象同层兜底。 */
    internal fun parseLayoutNodes(dump: JsonObject?): List<LayoutNode> {
        if (dump == null) return emptyList()
        val out = ArrayList<LayoutNode>()
        fun collect(el: JsonElement?, depth: Int) {
            if (out.size >= 800) return
            when (el) {
                is JsonObject -> {
                    val text = jsonStr(el, "text")
                    val desc = jsonStr(el, "desc", "contentDescription", "description")
                    val id = jsonStr(el, "resourceId", "id", "viewId")
                    val cls = jsonStr(el, "className", "class")
                    val clickable = jsonBool(el, "clickable")
                    val bounds = parseBounds(el)
                    if (text.isNotEmpty() || desc.isNotEmpty() || id.isNotEmpty()) {
                        out += LayoutNode(
                            depth = depth, className = cls, text = text, desc = desc, id = id,
                            clickable = clickable,
                            left = bounds[0], top = bounds[1], right = bounds[2], bottom = bounds[3]
                        )
                    }
                    val kids = el["children"] ?: el["nodes"]
                    if (kids != null) {
                        collect(kids, depth + 1)
                    } else {
                        el.forEach { (k, v) -> if (k != "children" && k != "nodes") collect(v, depth) }
                    }
                }
                is JsonArray -> el.forEach { collect(it, depth) }
                else -> Unit
            }
        }
        collect(dump, 0)
        return out
    }

    /** 把解析出的节点渲染成缩进文本树，供「界面树」原始视图展示。 */
    internal fun layoutNodesToText(nodes: List<LayoutNode>): String =
        nodes.joinToString("\n") { n ->
            buildString {
                repeat(n.depth.coerceAtMost(20)) { append("  ") }
                append(n.shortClass)
                if (n.clickable) append(" ●")
                if (n.text.isNotEmpty()) append(" text=\"").append(n.text).append('"')
                if (n.desc.isNotEmpty()) append(" desc=\"").append(n.desc).append('"')
                if (n.id.isNotEmpty()) append(" id=").append(n.id.substringAfterLast('/'))
                if (n.right > n.left && n.bottom > n.top) append(" [").append(n.left).append(',').append(n.top)
                    .append('-').append(n.right).append(',').append(n.bottom).append(']')
            }
        }

    /**
     * 一键识别：给 5 秒倒计时让用户切到目标 App，然后由 AutoJs6 读它当前的前台窗口与控件树。
     * 整个过程中不要求用户输入包名、选择器或参数。
     */
    fun StudioState.autoDetectForeground(delaySec: Int = 5) {
        if (autoBusy) return
        scope.launch {
            autoBusy = true
            // 手动单步不走上三步链：清掉残留的链状态，避免旧 fail/done 胶囊误显示
            autoStep = ""
            platformRef.startKeepAlive()
            try {
                if (!detectForeground(delaySec)) autoStep = "fail"
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                autoStatus = "识别失败：${e.message}"
                autoStep = "fail"
            } finally {
                autoBusy = false
                platformRef.stopKeepAlive()
            }
        }
    }

    /**
     * 采集目标 App：倒计时 → 读当前前台窗口 → 识别可点按钮，并顺手写进 autoPkg /
     * autoCandidates。成功读到前台 App（即便没有可点按钮）返回 true。
     */
    internal suspend fun StudioState.detectForeground(delaySec: Int): Boolean {
        applyBridgeConfig()
        for (s in delaySec downTo 1) {
            autoStatus = "$s 秒后采集：现在请切到要自动化的 App（保持屏幕亮着）…"
            kotlinx.coroutines.delay(1000)
        }
        autoStatus = "正在读取目标 App 的页面…"
        val win = withContext(Dispatchers.Default) { bridge.currentWindow() }
        val pkg = win.packageName
        if (pkg.isBlank() || pkg == "com.autojs6.studio") {
            autoStatus = "没读到目标 App：请确认已切到目标 App 且无障碍正常，再点一次"
            return false
        }
        val label = try { bridge.listApps() } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { emptyList() }
            .firstOrNull { it.first == pkg }?.second.orEmpty()
        autoPkg = pkg
        autoPkgLabel = label.ifBlank { pkg }
        val dump = withContext(Dispatchers.Default) { bridge.uiDumpJson(maxNodes = 350, maxDepth = 30) }
        autoCands = extractAutoCandidates(dump)
        autoCandidates = autoCands.map { it.value }
        autoStatus = if (autoCands.isEmpty()) {
            "已识别 ${autoPkgLabel}（$pkg），但没找到可点按钮；先手动把目标页打开再识别"
        } else {
            "已识别 ${autoPkgLabel}（$pkg）；可点：${autoCandidates.take(6).joinToString("、")}"
        }
        return true
    }

    /** 一键生成：打开目标 App → 等候选按钮 → 点它 → 收工，全部参数来自真机采集。 */
    fun StudioState.selectAutoCandidate(value: String) {
        autoSelected = value
        autoStatus = "已选按钮：$value（可生成新脚本或追加为下一步）"
    }

    fun StudioState.autoGenerateFlow(pickedValue: String? = null, runAfter: Boolean = false) {
        if (autoBusy) return
        scope.launch {
            autoBusy = true
            // 手动单步不走上三步链：清掉残留的链状态
            autoStep = ""
            autoStatus = "正在采集当前页面并生成脚本…"
            try {
                if (!generateFlow(pickedValue, runAfter)) autoStep = "fail"
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                autoStatus = "生成失败：${e.message}"
                autoStep = "fail"
            } finally {
                autoBusy = false
            }
        }
    }

    /** 从已采集的候选生成脚本；返回是否成功。runAfter=true 时生成完直接试跑。 */
    internal suspend fun StudioState.generateFlow(pickedValue: String?, runAfter: Boolean): Boolean {
        applyBridgeConfig()
        val win = withContext(Dispatchers.Default) { bridge.currentWindow() }
        val pkg = autoPkg.ifBlank { win.packageName }
        if (pkg.isBlank() || pkg == "com.autojs6.studio") {
            autoStatus = "先打开要自动化的 App（或点「从已装应用选」），再点「生成」"
            return false
        }
        val cands = if (autoCands.isNotEmpty()) autoCands else {
            val dump = withContext(Dispatchers.Default) { bridge.uiDumpJson(maxNodes = 400, maxDepth = 32) }
            extractAutoCandidates(dump).also { autoCands = it }
        }
        if (cands.isEmpty()) {
            autoStatus = "还没有识别到按钮：先点「① 识别当前 App」"
            return false
        }
        val chosen = (pickedValue ?: autoSelected).takeIf { it.isNotBlank() }
            ?.let { v -> cands.firstOrNull { it.value == v } } ?: cands.first()
        val label = autoPkgLabel.substringAfterLast('.').ifBlank { pkg }
        val body = mutableListOf<Block>()
        body += newBlock("autoWait")
        body += newBlock(
            "kitBoot",
            mapOf(
                "pkg" to ParamValue.Text(pkg),
                "name" to ParamValue.Text("自动 · $label"),
                "maxRuntimeMs" to ParamValue.Num(600000.0)
            )
        )
        body += newBlock("kitLaunch")
        body += newBlock("kitGuard")
        body += newBlock(
            "kitWaitFor",
            mapOf(
                "by" to ParamValue.Text(chosen.by),
                "match" to ParamValue.Text("contains"),
                "value" to ParamValue.Text(chosen.value),
                "timeoutMs" to ParamValue.Num(12000.0)
            )
        )
        body += newBlock(
            "kitClick",
            mapOf(
                "by" to ParamValue.Text(chosen.by),
                "match" to ParamValue.Text("contains"),
                "value" to ParamValue.Text(chosen.value)
            )
        )
        body += newBlock("kitFinish", mapOf("result" to ParamValue.Text("auto")))
        val project = Project(
            name = "自动 · $label",
            root = Project.rootBlock().copy(children = mapOf("body" to body))
        )
        repo.snapshot("自动生成")
        repo.setProjectDirect(project)
        autoPkg = pkg
        autoStatus = "已生成：打开 $label → 等「${chosen.value}」→ 点它 → 结束。可去「运行」页试跑。"
        refreshAll()
        toast("已生成脚本，共 ${body.size} 个积木")
        autoSelected = chosen.value
        // 生成后清空旧候选：下一步必须在目标 App 的新页面上重新识别，避免把同一步重复追加
        autoCands = emptyList()
        autoCandidates = emptyList()
        if (runAfter) run()
        return true
    }

    /**
     * 一键到底：自检 → 识别（5 秒）→ 生成并试跑，一串点完不用管中间步骤。
     * 没连上时先把人带到「连接」页并给出人话提示，不硬来。
     */
    fun StudioState.autoOneClickStart() {
        if (autoBusy) return
        scope.launch {
            autoBusy = true
            autoStep = "check"
            autoStatus = "正在检查 AutoJs6 连接…"
            platformRef.startKeepAlive()
            try {
                applyBridgeConfig()
                // 先探活：失败就把人带到「连接」页，提示足够具体
                var alive = false
                try {
                    val ms = bridge.ping()
                    val info = bridge.deviceInfo()
                    deviceInfo = info
                    deviceStatusText = "真机：${info.label}"
                    deviceStatusLevel = "ok"
                    autoStatus = "✅ 已连接 ${info.label}（${ms}ms）；5 秒内切到要自动化的 App…"
                    alive = true
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // 留在「一键上手」页原地报错：页内顶部已有未连提示 + 去连接按钮，
                    // 不再把人拽去「连接」标签（那是旧逻辑，破环了点到即所在的直觉）。
                    autoStatus = "❌ 还没连上 AutoJs6：" + describeBridgeFailure(e).replace("\n", " ") + "。点上方「去连接」连一次再回来。"
                    deviceStatusLevel = "err"
                }
                // 已连上：识别 → 生成并试跑，一步到位
                if (alive) {
                    autoStep = "detect"
                    if (detectForeground(5)) {
                        autoStep = "generate"
                        if (generateFlow(pickedValue = null, runAfter = true)) autoStep = "done"
                        else autoStep = "fail"
                    } else autoStep = "fail"
                } else autoStep = "fail"
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                autoStatus = "自动生成流程失败：${e.message}"
                autoStep = "fail"
            } finally {
                autoBusy = false
                platformRef.stopKeepAlive()
            }
        }
    }

    /** 仅供桌面截图冒烟喂状态用：模拟一键流程的某个阶段，目检步骤指示器的 bus/fail 渲染。 */
    fun StudioState.smokeFeedAuto(step: String, status: String, busy: Boolean) {
        autoStep = step
        autoStatus = status
        autoBusy = busy
    }

    /**
     * 多步流程：在当前「一键生成」的脚本后面再追加一步（等一个按钮 → 点它）。
     * 用法：在真机上操作到下一页 → 回本页点「① 识别」→ 点「追加为下一步」。
     */
    fun StudioState.autoAppendStep(pickedValue: String? = null) {
        if (autoBusy) return
        val hasKitBoot = repo.current.root.children["body"].orEmpty().any { it.type == "kitBoot" }
        if (!hasKitBoot) {
            autoStatus = "当前脚本还不是可运行的自动生成流程：先点「② 生成脚本」"
            return
        }
        scope.launch {
            autoBusy = true
            autoStatus = "正在追加下一步…"
            try {
                val cands = if (autoCands.isNotEmpty()) autoCands else {
                    applyBridgeConfig()
                    val dump = withContext(Dispatchers.Default) { bridge.uiDumpJson(maxNodes = 400, maxDepth = 32) }
                    extractAutoCandidates(dump).also { autoCands = it }
                }
                if (cands.isEmpty()) {
                    autoStatus = "先点「① 识别」拿到当前页面的按钮，再追加"
                    return@launch
                }
                val chosen = (pickedValue ?: autoSelected).takeIf { it.isNotBlank() }
                    ?.let { v -> cands.firstOrNull { it.value == v } } ?: cands.first()
                val blocks = listOf(
                    newBlock(
                        "kitWaitFor",
                        mapOf(
                            "by" to ParamValue.Text(chosen.by),
                            "match" to ParamValue.Text("contains"),
                            "value" to ParamValue.Text(chosen.value),
                            "timeoutMs" to ParamValue.Num(12000.0)
                        )
                    ),
                    newBlock(
                        "kitClick",
                        mapOf(
                            "by" to ParamValue.Text(chosen.by),
                            "match" to ParamValue.Text("contains"),
                            "value" to ParamValue.Text(chosen.value)
                        )
                    )
                )
                repo.insertBlocksBeforeKitFinish(blocks)
                commit()
                autoStatus = "已追加下一步：等「${chosen.value}」→ 点它。到新页面后点「① 识别」可再追加。"
                toast("已追加 1 步")
                autoCands = emptyList()
                autoCandidates = emptyList()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                autoStatus = "追加失败：${e.message}"
            } finally {
                autoBusy = false
            }
        }
    }
