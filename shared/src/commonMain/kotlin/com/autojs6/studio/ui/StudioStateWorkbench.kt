package com.autojs6.studio.ui

import com.autojs6.studio.bridge.McpClient
import com.autojs6.studio.config.StudioAppIds
import com.autojs6.studio.model.ParamValue
import com.autojs6.studio.model.newBlock
import com.autojs6.studio.model.Ids
import com.autojs6.studio.step.StepEntry
import com.autojs6.studio.step.TemplateStep
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

    // ---- 工作台增强：选 App 启动 / AI 深链 / OCR / layouts ----

    /** 从已安装应用里挑一个启动；只要已有步骤就先确认（重复选同一个 App 也会清空步骤）。 */
    fun StudioState.stepperLaunchApp(pkg: String, label: String) {
        if (pkg.isBlank() || stepBusy) return
        if (stepEntries.isNotEmpty()) {
            stepPendingAppPkg = pkg
            stepPendingAppLabel = label
            stepDiscardConfirmForApp = true
            stepDiscardConfirmOpen = true
            return
        }
        stepperLaunchAppAfterDiscard(pkg, label)
    }

    internal fun StudioState.stepperLaunchAppAfterDiscard(pkg: String, label: String) {
        if (pkg.isBlank() || stepBusy) return
        launchStepper {
            stepStatus = "正在启动 $label…"
            try {
                applyBridgeConfig()
                // launchApp 失败会抛异常，直接走 catch；此时不会改写目标或清空步骤。
                withContext(Dispatchers.Default) { bridge.launchApp(pkg) }
                stepTargetPkg = pkg
                stepTargetApp = label.ifBlank { pkg }
                stepTargetMismatchPkg = ""
                stepTargetMismatchLabel = ""
                stepEntries = emptyList()
                stepCandidates = emptyList()
                stepLayoutNodes = emptyList()
                stepStatus = "已启动 $label（$pkg），正在识别页面…"
                kotlinx.coroutines.delay(1500)
                // 识别成功且用户还停在阶段 1 时，直接进入「识别页面」，少点一次「下一步」。
                stepperAdvanceAfterRecognition(stepperRecognizeNow())
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                stepStatus = "启动失败：${e.message}"
            } finally {
            }
        }
    }

    /** 快捷控制：刷新当前前台窗口，仅读取包名与活动名，不抓取页面内容。 */
    fun StudioState.refreshQuickControlForeground() {
        if (quickControlBusy) return
        quickControlBusy = true
        scope.launch {
            quickControlStatus = "正在读取当前前台应用…"
            try {
                applyBridgeConfig()
                val win = withContext(Dispatchers.Default) { bridge.currentWindow() }
                quickControlForeground = listOf(win.packageName, win.activityName)
                    .filter { it.isNotBlank() }.joinToString("\n")
                quickControlStatus = if (quickControlForeground.isBlank()) "未读取到前台应用，请确认无障碍服务已启用" else "已读取当前前台应用"
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                quickControlStatus = "读取前台应用失败：${e.message}"
            } finally {
                quickControlBusy = false
            }
        }
    }

    /** 快捷控制条统一执行入口：系统键和滚动调用都完成后再刷新前台应用标识。 */
    private fun StudioState.runQuickControl(label: String, action: suspend () -> Unit) {
        if (quickControlBusy) return
        quickControlBusy = true
        scope.launch {
            quickControlStatus = "正在执行：$label…"
            try {
                applyBridgeConfig()
                withContext(Dispatchers.Default) { action() }
                val win = withContext(Dispatchers.Default) { bridge.currentWindow() }
                quickControlForeground = listOf(win.packageName, win.activityName)
                    .filter { it.isNotBlank() }.joinToString("\n")
                quickControlStatus = "已执行：$label"
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                quickControlStatus = "$label 失败：${e.message}"
            } finally {
                quickControlBusy = false
            }
        }
    }

    fun StudioState.quickPressKey(key: String, label: String) =
        runQuickControl(label) { bridge.uiPressKey(key) }

    /**
     * 上滑/下滑 = 纵向滚动当前页面。必须先挑纵向容器再滚：
     * ui_scroll 不指定目标会选到顶部横向标签栏，把纵向指令变成左右切标签。
     */
    fun StudioState.quickScroll(scrollDown: Boolean, label: String) =
        runQuickControl(label) { bridge.scrollPageVertically(scrollDown) }

    /**
     * 开/关悬浮控制条。悬浮条由 Android 宿主实现（需要 SYSTEM_ALERT_WINDOW），
     * shared 只负责开关状态与人话提示；桌面端没有这个能力就明确说一句。
     *
     * 开启不做乐观更新：系统接受启动请求不等于悬浮条真的加上去了（缺权限、
     * WindowManager 拒绝 addView、前台服务限制都可能让服务立刻退出）。真实状态由
     * 宿主在服务创建成功/失败后调用 [markFloatingBarRunning] 回写。
     */
    fun StudioState.setFloatingBar(on: Boolean) {
        val cb = onFloatingBarToggle
        if (cb == null) {
            floatingBarStatus = "当前平台不支持悬浮控制条"
            floatingBarOn = false
            return
        }
        if (on) floatingBarStatus = "正在开启悬浮条…"
        runCatching { cb(on) }
            .onSuccess {
                if (!on) {
                    floatingBarOn = false
                    floatingBarStatus = "悬浮条已关闭"
                }
                // on=true 时保持「正在开启…」，等服务回调再置为开启。
            }
            .onFailure {
                if (on) {
                    floatingBarOn = false
                    floatingBarStatus = "悬浮条开启失败：${it.message}"
                } else {
                    // 关闭失败时服务可能还在运行，不要把开关误标成关闭。
                    floatingBarStatus = "悬浮条关闭失败：${it.message}"
                }
            }
    }

    /**
     * 读最近任务标题并容忍启动器重排。打开面板或横向滚动后，ColorOS 启动器会把卡片
     * 重新布局几百毫秒，期间 ui_find 可能返回空——不是真的没有任务，所以要重试。
     */
    private suspend fun com.autojs6.studio.bridge.McpClient.readRecentTitlesWithRetry(
        attempts: Int = 6,
        gapMs: Long = 300
    ): List<String> {
        repeat(attempts) {
            val titles = recentTaskTitles()
            if (titles.isNotEmpty()) return titles
            delay(gapMs)
        }
        return emptyList()
    }

    /**
     * 打开系统最近任务面板并读取其中的任务标题。
     * 面板由启动器承载，过渡动画期间 ui_dump 会丢卡片，所以先等面板稳定再用 ui_find 读。
     */
    fun StudioState.openQuickRecents() {
        if (quickControlBusy) return
        quickControlBusy = true
        scope.launch {
            quickControlStatus = "正在打开最近任务…"
            try {
                applyBridgeConfig()
                if (!quickRecentsOpen) {
                    withContext(Dispatchers.Default) { bridge.uiPressKey("recents") }
                    quickRecentsOpen = true
                }
                val titles = withContext(Dispatchers.Default) { bridge.readRecentTitlesWithRetry() }
                quickRecentTasks = titles
                quickControlStatus = if (titles.isEmpty()) {
                    "最近任务面板已打开，但没读到任务卡片；可用「◀」「▶」滑动选择后点屏幕"
                } else {
                    "已读取 ${titles.size} 个后台任务，点名称切换"
                }
                val win = withContext(Dispatchers.Default) { bridge.currentWindow() }
                quickControlForeground = listOf(win.packageName, win.activityName)
                    .filter { it.isNotBlank() }.joinToString("\n")
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                quickControlStatus = "打开最近任务失败：${e.message}"
            } finally {
                quickControlBusy = false
            }
        }
    }

    /** 在最近任务面板里左右滚动一屏；面板未打开时先打开，保证滑动作用在正确的控件上。 */
    fun StudioState.scrollQuickRecents(direction: String) {
        if (quickControlBusy) return
        if (!quickRecentsOpen) { openQuickRecents(); return }
        quickControlBusy = true
        scope.launch {
            quickControlStatus = "正在滑动最近任务…"
            try {
                applyBridgeConfig()
                withContext(Dispatchers.Default) { bridge.uiScroll(direction) }
                val titles = withContext(Dispatchers.Default) { bridge.readRecentTitlesWithRetry() }
                // 读不到就保留上一次的列表，别把用户刚看到的候选清空。
                if (titles.isNotEmpty()) quickRecentTasks = titles
                quickControlStatus = if (titles.isEmpty()) {
                    "已滑动；任务列表沿用上一次读取结果"
                } else {
                    "已滑动，共 ${titles.size} 个后台任务"
                }
                val win = withContext(Dispatchers.Default) { bridge.currentWindow() }
                quickControlForeground = listOf(win.packageName, win.activityName)
                    .filter { it.isNotBlank() }.joinToString("\n")
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                quickControlStatus = "滑动最近任务失败：${e.message}"
            } finally {
                quickControlBusy = false
            }
        }
    }

    /** 点选最近任务卡片切回该应用；面板关闭后清空任务列表，避免继续点到过期卡片。 */
    fun StudioState.pickQuickRecentTask(title: String) {
        if (quickControlBusy) return
        quickControlBusy = true
        scope.launch {
            quickControlStatus = "正在切换到 $title…"
            try {
                applyBridgeConfig()
                withContext(Dispatchers.Default) { bridge.clickRecentTask(title) }
                quickRecentsOpen = false
                quickRecentTasks = emptyList()
                delay(600)
                val win = withContext(Dispatchers.Default) { bridge.currentWindow() }
                quickControlForeground = listOf(win.packageName, win.activityName)
                    .filter { it.isNotBlank() }.joinToString("\n")
                quickControlStatus = "已切换到 $title"
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                quickControlStatus = "切换到 $title 失败：${e.message}"
            } finally {
                quickControlBusy = false
            }
        }
    }

    /** 宿主在真正拉起悬浮条之后回写状态（例如刚拿到悬浮窗权限）。 */
    fun StudioState.markFloatingBarRunning(on: Boolean, note: String) {
        floatingBarOn = on
        floatingBarStatus = note
    }

    /** 无障碍不可用时用 OCR 兜底识别：截屏 → AutoJs6 OCR 工具 → 文字按钮候选。 */
    fun StudioState.stepperOcrRecognize() {
        if (stepBusy) return
        launchStepper {
            stepStatus = "正在用 OCR 识别屏幕文字…"
            try {
                applyBridgeConfig()
                // 1. 先拿当前窗口确定目标 App；与已选目标不一致时只提示，不覆盖。
                val win = withContext(Dispatchers.Default) { bridge.currentWindow() }
                val pkg = win.packageName
                if (pkg.isNotBlank() && !StudioAppIds.isStudio(pkg)) {
                    val apps = try {
                        bridge.listApps()
                    } catch (e2: kotlinx.coroutines.CancellationException) {
                        throw e2
                    } catch (e2: Exception) {
                        emptyList()
                    }
                    if (!applyRecognizedTarget(pkg, apps)) return@launchStepper
                }
                // 2. 直接让 AutoJs6 识别当前屏幕，同时利用 structuredContent.items 提取带屏幕坐标的 OCR 框叠加进布局范围。
                val ocrRes = runSuspendCatching {
                    withContext(Dispatchers.Default) {
                        bridge.callTool("ocr_recognize", buildJsonObject {
                            put("image", "screen")
                            put("engine", "auto")
                        }, timeoutMs = 30_000)
                    }
                }.getOrElse { e ->
                    stepStatus = "OCR 失败（设备需开启 OCR 工具组）：${e.message}"
                    return@launchStepper
                }
                val ocrNodes = com.autojs6.studio.picker.NodeSelectorEngine.parseOcrItemsAsLayoutNodes(ocrRes.structuredContent)
                val lines = parseOcrLines(ocrRes.text)
                if (ocrNodes.isNotEmpty()) {
                    val withoutOldOcr = stepAllBoundsNodes.filterNot { it.isOcrOnly }
                    stepAllBoundsNodes = withoutOldOcr + ocrNodes
                    val shot = runSuspendCatching {
                        withContext(Dispatchers.Default) { bridge.screenCapture(maxWidth = 720, quality = 65) }
                    }.getOrNull()
                    if (shot != null && shot.base64.isNotBlank()) stepScreenshotBase64 = shot.base64
                    stepStatus = "✓ OCR 识别到 ${ocrNodes.size} 处带坐标文字（青色框），已叠加到布局范围画布可直接点选"
                    toast("OCR 识别到 ${ocrNodes.size} 处文字框")
                    if (stepWizardStage == 1 || stepWizardStage == 2) stepperGoToStage(2)
                } else if (lines.isEmpty()) {
                    stepStatus = "没识别到文字：确认屏幕有文字内容、OCR 工具组已开，再试一次。"
                    return@launchStepper
                } else {
                    stepStatus = "OCR 识别到 ${lines.size} 段文字（旧版未返回坐标）：${lines.take(5).joinToString(" / ")}"
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                stepStatus = "OCR 识别失败：${e.message}"
            } finally {
            }
        }
    }

    /**
     * 抓取目标页面 layouts：一次 ui_dump 取可见节点（visibleOnly=true、maxNodes 400 = 设备端硬上限）。
     * 解析成带层级的可点击节点列表 [stepLayoutNodes] + 文本树 [stepLayoutsText]。
     *
     * 参数选择说明：
     *  - visibleOnly=true：只返回用户可见的节点，实测复杂页面约 200~300 个（远低于 400 上限），
     *    弹层/PopupWindow 节点（depth 26-27）通常在 DFS 第 40~60 位，不会被截断。
     *  - visibleOnly=false 时全量节点可达 500+，超出 400 后 DFS 末尾节点被丢弃，
     *    而「弹层关闭按钮」等深度较深的节点恰好容易落在末尾——这正是之前的截断风险所在。
     * 旧版用 uiDumpText(maxNodes=160) 会把节点截断，且 text 格式不带 desc——这正是「显示不全」的原因。
     */
    fun StudioState.stepperFetchLayouts() {
        if (stepBusy) return
        launchStepper {
            stepStatus = "正在抓取页面 layouts…"
            try {
                applyBridgeConfig()
                ensureStepTargetAppFromForeground()
                val dump = withContext(Dispatchers.Default) {
                    bridge.uiDumpSupplemented(maxNodes = 400, maxDepth = 32, visibleOnly = true)
                }
                syncStepLayoutSnapshot(dump)
                stepStatus = if (stepAllBoundsNodes.isEmpty())
                    "已抓取，但没解析到布局节点：确认目标页在前台、无障碍已开启。"
                else
                    "已抓取 ${stepAllBoundsNodes.size} 个布局框（${stepLayoutNodes.count { it.locatable }} 个带文案）：去「选择节点」直接点框。"
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                stepStatus = "抓取 layouts 失败：${e.message}"
            } finally {
            }
        }
    }

    /**
     * 判断一个 URL 是否像「可直达的页面深链」而非静态资源/接口。
     *
     * 抓包列表里每个请求都会问一次（一次抓包几千条），所以判定用的正则/常量全部提到
     * 文件顶层的 private val，不能写在函数体里——那样每条请求都要重新编译 4 个正则。
     */
    internal fun isPageLikeUrl(url: String): Boolean {
        val u = url.trim()
        if (u.isEmpty()) return false
        val lower = u.lowercase()
        // 自定义 scheme（jdmobile://、openapp.jdmobile://…）直接算深链
        if (SCHEME_PREFIX_RE.find(lower) != null) {
            val scheme = lower.substringBefore("://")
            if (scheme != "http" && scheme != "https") return true
        }
        if (!lower.startsWith("http")) return false
        val host = lower.substringAfter("://").substringBefore('/').substringBefore('?')
        val path = lower.substringAfter("://").substringAfter('/', "").substringBefore('?')
        // 接口/静态域名整段排除（api. / gw. / static. / img. / cdn. / log. …），以及根路径即接口的
        if (API_HOST_RE.containsMatchIn(host)) return false
        if (path.substringBefore('/') in API_FIRST_SEGMENTS) return false
        // 排除静态资源
        if (STATIC_RESOURCE_EXTS.any { path.endsWith(it) }) return false
        // 明显是接口：路径里含 /gw/ /api/ 等分段
        if (API_PATH_SEGMENT_RE.containsMatchIn(lower)) return false
        // 像页面：带 .html / /mall/ / /active/ / h5 / detail / pages / 或 host 是 m./pro.m./item.m. 等
        if (PAGE_PATH_HINTS.any { lower.contains(it) }) return true
        if (MOBILE_HOST_RE.containsMatchIn(host)) return true
        // 顶层的短路径页面（一个路径段、无 query）也算
        return path.isNotBlank() && !path.contains('.') && u.length < 200
    }

    /** 判断一个 URL 是否为自定义 App Scheme 深链（如 openapp.jdmobile://、tbopen://、weixin://）。 */
    internal fun isCustomDeepLinkScheme(url: String): Boolean {
        val u = url.trim()
        val m = DEEP_LINK_SCHEME_RE.find(u) ?: return false
        val scheme = m.groupValues[1].lowercase()
        return scheme !in NON_APP_SCHEMES
    }

    /** 轻量 URL 解码：只为把 query/JSON 里编码后的 `scheme%3A%2F%2F...` 还原出来识别深链。 */
    private fun decodePercentLightweight(raw: String): String {
        if (!raw.contains('%')) return raw
        val sb = StringBuilder(raw.length)
        var i = 0
        while (i < raw.length) {
            val ch = raw[i]
            if (ch == '%' && i + 2 < raw.length) {
                val hex = raw.substring(i + 1, i + 3).toIntOrNull(16)
                if (hex != null && hex in 0x20..0x7E) {
                    sb.append(hex.toChar())
                    i += 3
                    continue
                }
            }
            sb.append(ch)
            i++
        }
        return sb.toString()
    }

    private val SCHEME_START_REGEX = Regex(
        """(?<![a-zA-Z0-9+.\-])([a-zA-Z][a-zA-Z0-9+.\-]{1,30})://"""
    )

    private val QUERY_OR_DELIM_REGEX = Regex("""[\s"'<>\\`\]})&,;]+""")

    /**
     * 从 ProxyPin flows 数组提取深链候选：
     * 1. 自定义 App Scheme（如 openapp.jdmobile://、tbopen://、snssdk1128:// 等）优先排在最前；
     *    会同时扫描 url/requestUrl/location/redirectUrl/deepLink 及 query/JSON 里的编码深链；
     * 2. 其次收录页面型 HTTP(S) 活动页/详情页（过滤静态资源与纯接口）。
     */
    internal fun extractDeepLinksFromFlows(flows: JsonArray, maxCount: Int = 20): List<String> {
        fun str(o: JsonObject, k: String) = (o[k] as? JsonPrimitive)?.contentOrNull.orEmpty().trim()
        val customSchemes = LinkedHashSet<String>()
        val pageUrls = LinkedHashSet<String>()

        fun considerCandidate(raw: String) {
            val u = raw.trim().trimEnd(',', ';', '"', '\'', ')')
            if (u.isEmpty() || u.length > 600) return
            when {
                isCustomDeepLinkScheme(u) -> customSchemes += u
                isPageLikeUrl(u) -> pageUrls += u
            }
        }

        fun scanCustomSchemes(text: String) {
            // 先按常见分隔符拆段再逐段解码：既避免前面的 https:// 吞并 query 里的自定义 scheme，
            // 也避免把外层 &other=1 混进内层编码深链。
            val pieces = buildList {
                add(text)
                QUERY_OR_DELIM_REGEX.split(text).forEach { part ->
                    if (part.isNotBlank()) {
                        add(part)
                        val eq = part.indexOf('=')
                        if (eq in 1 until part.length - 1) {
                            add(part.substring(eq + 1))
                        }
                    }
                }
            }
            pieces.forEach { piece ->
                val decoded = decodePercentLightweight(piece)
                SCHEME_START_REGEX.findAll(decoded).forEach { m ->
                    val scheme = m.groupValues[1]
                    if (isCustomDeepLinkScheme("$scheme://x")) {
                        val rest = decoded.substring(m.range.first)
                        val end = rest.indexOfFirst { it.isWhitespace() || it in "\"'<>\\`]}" }
                        val candidate = if (end > 0) rest.substring(0, end) else rest
                        considerCandidate(candidate)
                    }
                }
            }
        }

        flows.forEach { el ->
            val o = el as? JsonObject ?: return@forEach
            val directFields = listOf("deepLink", "scheme", "location", "redirectUrl", "url", "requestUrl")
            directFields.forEach { k ->
                val v = str(o, k)
                if (v.isNotBlank()) {
                    considerCandidate(v)
                    scanCustomSchemes(v)
                }
            }
            scanCustomSchemes(o.toString())
        }
        val merged = LinkedHashSet<String>()
        merged += customSchemes
        merged += pageUrls
        return merged.toList().take(maxCount)
    }

    /**
     * 从 ProxyPin 抓包筛出「当前页面的深链」候选：直接读 ProxyPin 的 list_flows，
     * 优先提取自定义 App Scheme（含重定向与编码参数中的深链），其次收录活动页/详情页 URL。
     */
    fun StudioState.stepperFetchDeepLinksFromProxyPin() {
        if (stepDeepLinkBusy) return
        stepDeepLinkBusy = true
        scope.launch {
            stepDeepLinkStatus = "正在从 ProxyPin 提取深链与活动页…"
            try {
                proxyPin.configure(proxyPinUrl, proxyPinToken, allowLocal = true)
                val resp = withContext(Dispatchers.Default) {
                    proxyPin.listHttpFlows(domain = proxyPinDomainFilter, limit = 120)
                }
                if (!resp.ok) {
                    stepDeepLinks = emptyList()
                    stepDeepLinkStatus = "读取 ProxyPin 抓包失败：${resp.errorMessage}"
                    return@launch
                }
                val flows = ((resp.data as? JsonObject)?.get("flows") as? JsonArray) ?: JsonArray(emptyList())
                val extracted = extractDeepLinksFromFlows(flows, maxCount = 20)
                val schemeCount = extracted.count { isCustomDeepLinkScheme(it) }
                stepDeepLinks = extracted
                stepDeepLinkStatus = when {
                    flows.isEmpty() -> "ProxyPin 里暂无抓包：先在手机开启 ProxyPin 抓包并打开目标页面，再点「一键抓取深链」。"
                    stepDeepLinks.isEmpty() -> "读到 ${flows.size} 条流量，未发现深链或活动页：可清空域名过滤，或在目标 App 内触发分享/活动入口后再抓。"
                    schemeCount > 0 -> "抓到 ${stepDeepLinks.size} 条深链（含 $schemeCount 条 App Scheme）：可直接真机试跳或插入画布。"
                    else -> "抓到 ${stepDeepLinks.size} 条活动页深链：可直接真机试跳、插入画布或加入分步搭建。"
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                stepDeepLinks = emptyList()
                stepDeepLinkStatus = "从 ProxyPin 抓深链失败：${e.message}"
            } finally {
                stepDeepLinkBusy = false
            }
        }
    }

    /** 在真机上直接试跳深链（优先走 AutoJs6 app.openUrl，无需 root/shell 权限；失败回退 am start）。 */
    fun StudioState.testDeepLinkOnDevice(url: String) {
        val link = url.trim()
        if (link.isEmpty()) return
        if (stepDeepLinkBusy) return
        stepDeepLinkBusy = true
        scope.launch {
            val short = if (link.length > 48) link.take(46) + "…" else link
            stepDeepLinkStatus = "正在真机试跳：$short"
            try {
                applyBridgeConfig()
                val jsCode = "app.openUrl(${com.autojs6.studio.catalog.Js.quote(link)});"
                val runRes = runSuspendCatching {
                    withContext(Dispatchers.Default) {
                        bridge.runScript(source = jsCode, name = "deeplink_test.js")
                    }
                }.getOrNull()
                if (runRes == null) {
                    // 深链来自抓包/界面输入，属于不可信文本：拒绝控制字符与非法 scheme，
                    // shell 回退必须用单引号转义，不能直接拼进双引号命令。
                    val scheme = link.substringBefore("://").lowercase()
                    require(DEEP_LINK_SCHEME_FORMAT_RE.matches(scheme) && link.contains("://")) { "非法深链格式" }
                    require(link.none { it.code < 0x20 || it.code == 0x7f }) { "深链包含控制字符" }
                    val quoted = "'" + link.replace("'", "'\\''") + "'"
                    withContext(Dispatchers.Default) {
                        bridge.shellExec("am start -a android.intent.action.VIEW -d $quoted")
                    }
                }
                stepDeepLinkStatus = "✓ 已在真机触发跳转：$short"
                toast("已触发深链跳转")
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                stepDeepLinkStatus = "真机试跳失败：${e.message}"
                toast("深链试跳失败：${e.message}")
            } finally {
                stepDeepLinkBusy = false
            }
        }
    }

    /** 把抓到的深链直接作为「打开深链（openUrl）」积木插入当前画布。 */
    fun StudioState.insertDeepLinkBlockToCanvas(url: String) {
        val link = url.trim()
        if (link.isEmpty()) return
        val blk = repo.addBlock("openUrl")
        repo.updateParam(blk.id, "url", ParamValue.Text(link), snapshot = false)
        commit()
        val short = if (link.length > 40) link.take(38) + "…" else link
        stepDeepLinkStatus = "✓ 已插入画布「打开链接」积木：$short"
        toast("已插入画布：$short")
    }

    /**
     * 把抓到的深链作为一条「打开深链」步骤插入脚本（放在最前，让脚本先直达该页再执行后续点击）。
     * 生成的脚本用 app.openUrl(url) 打开（系统 ACTION_VIEW，http(s) 与自定义 scheme 都支持）。
     */
    fun StudioState.stepperInsertDeepLink(url: String) {
        val link = url.trim()
        if (link.isEmpty()) return
        val block = newBlock("openUrl", mapOf("url" to ParamValue.Text(link)))
        val short = if (link.length > 40) link.take(38) + "…" else link
        val step = TemplateStep(
            id = Ids.nextWith("step"),
            templateId = "deepLink",
            label = "打开深链：$short",
            blocks = listOf(block)
        )
        // 插到「启动 App 之后」：若已录步骤开头有显式启动/打开步骤，就接在它们后面；否则放最前
        //（生成的脚本本身是 autoWait → kitBoot → kitLaunch → 步骤，所以「最前」= 紧跟 App 启动之后）。
        val launchTypes = setOf("launchAndWait", "launchPackage", "openUrl", "kitLaunch", "kitBoot")
        fun isLaunch(e: StepEntry): Boolean = e is TemplateStep && e.blocks.any { it.type in launchTypes }
        var idx = 0
        while (idx < stepEntries.size && isLaunch(stepEntries[idx])) idx++
        stepEntries = stepEntries.take(idx) + step + stepEntries.drop(idx)
        stepDeepLinkStatus = "✓ 已插入深链积木（在启动 App 之后打开该页面）：$short"
    }

    /** 解析 OCR 文本 → 候选行：兼容纯文本行与结构化 JSON(items[].text)，滤掉空行/短行与时间、序号之类的垃圾。 */
    internal fun parseOcrLines(raw: String): List<String> {
        if (raw.isBlank()) return emptyList()
        val out = LinkedHashSet<String>()
        val trimmed = raw.trim()
        // ocr_recognize 可能返回结构化 JSON（items[].text）：先按 JSON 抽取 text 字段
        if (trimmed.startsWith("{") || trimmed.startsWith("[")) {
            runCatching {
                fun collect(el: JsonElement) {
                    when (el) {
                        is JsonObject -> el.forEach { (k, v) ->
                            if (k == "text" && v is JsonPrimitive && v.isString) {
                                val t = v.contentOrNull?.trim().orEmpty()
                                if (t.length in 1..60) out += t
                            } else collect(v)
                        }
                        is JsonArray -> el.forEach { collect(it) }
                        else -> Unit
                    }
                }
                collect(Json.parseToJsonElement(trimmed))
            }
        }
        if (out.isEmpty()) {
            raw.lines().forEach { ln ->
                val t = ln.trim().trim('"', '\'', '，', '。', ',', '.')
                if (t.length in 2..30 && !OCR_NOISE_LINE_RE.matches(t)) out += t
            }
        }
        return out.toList().take(24)
    }

    internal suspend fun StudioState.stepperRecognizeNow(): Boolean = stepperRecognizeInternal()

// MCP 工具调用与 ProxyPin 抓包分析已拆至 StudioStateWorkbenchTools.kt。

private val DEEP_LINK_SCHEME_FORMAT_RE = Regex("^[a-z][a-z0-9+.-]*$")
private val SCHEME_PREFIX_RE = Regex("^[a-z][a-z0-9+.\\-]*://", RegexOption.IGNORE_CASE)
private val DEEP_LINK_SCHEME_RE = Regex("^([a-z][a-z0-9+.\\-]{1,30})://", RegexOption.IGNORE_CASE)
private val API_HOST_RE = Regex("^(api|gw|ajax|rest|graphql|static|img|cdn|log|monitor|collect|upload)\\.")
private val API_PATH_SEGMENT_RE = Regex("/(gw|api|ajax|rest|graphql)/")
private val MOBILE_HOST_RE = Regex("^(m|pro\\.m|item\\.m|h5|msec|so\\.m|u\\.j|pc)\\.")
/** parseOcrLines：纯数字 / 时间行（「12:30」「· 3」）不当候选。 */
private val OCR_NOISE_LINE_RE = Regex("^[\\d:：．.·\\s-]{0,6}\\d{1,4}$|^\\d{1,2}:\\d{2}$")

private val API_FIRST_SEGMENTS = setOf("api", "gw", "ajax", "rest", "graphql", "upload", "log", "monitor", "collect", "wq")

private val STATIC_RESOURCE_EXTS = listOf(
    ".js", ".css", ".png", ".jpg", ".jpeg", ".gif", ".webp", ".svg",
    ".woff", ".woff2", ".ttf", ".ico", ".mp4", ".map", ".json"
)

private val PAGE_PATH_HINTS = listOf(
    ".html", "/mall/", "/active/", "/h5", "/detail", "/pages/", "/item/",
    "/activity/", "/promotion/", "/topic/", "/index"
)

private val NON_APP_SCHEMES = setOf(
    "http", "https", "data", "javascript", "mailto", "tel", "about",
    "file", "blob", "ws", "wss", "chrome", "content", "ftp"
)
