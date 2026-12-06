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
import com.autojs6.studio.model.Ids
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
import com.autojs6.studio.step.TemplateStep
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
            stepBusy = true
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
                stepBusy = false
            }
        }
    }

    /** 快捷控制：刷新当前前台窗口，仅读取包名与活动名，不抓取页面内容。 */
    fun StudioState.refreshQuickControlForeground() {
        if (quickControlBusy) return
        scope.launch {
            quickControlBusy = true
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
        scope.launch {
            quickControlBusy = true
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
        scope.launch {
            quickControlBusy = true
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
        scope.launch {
            quickControlBusy = true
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
        scope.launch {
            quickControlBusy = true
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

    /** AI 深链直达：用 am start 拉起深链/URL 到目标 App，一步到位。 */
    fun StudioState.stepperDeepLink(url: String) {
        val link = url.trim()
        if (link.isEmpty()) { stepStatus = "先填要直达的深链或网址（如 s.click.taobao.com/xxx）"; return }
        if (stepBusy) return
        launchStepper {
            stepBusy = true
            stepStatus = "正在通过深链直达页面…"
            try {
                applyBridgeConfig()
                // 用 shell 拉起：am start 带 ACTION_VIEW + data URI，兼容任何 App 注册的深链。
                val cmd = "am start -a android.intent.action.VIEW -d \"$link\""
                val out = withContext(Dispatchers.Default) { bridge.shellExec(cmd) }
                kotlinx.coroutines.delay(1800)
                val win = withContext(Dispatchers.Default) { bridge.currentWindow() }
                val pkg = win.packageName
                if (pkg.isNotBlank() && pkg != "com.autojs6.studio") {
                    stepTargetPkg = pkg
                    stepTargetApp = try { bridge.listApps() } catch (e2: kotlinx.coroutines.CancellationException) { throw e2 } catch (e2: Exception) { emptyList() }
                        .firstOrNull { it.first == pkg }?.second?.ifBlank { pkg }.orEmpty()
                }
                stepStatus = "深链已拉起（当前 ${stepTargetApp.ifBlank { pkg.ifBlank { "未知" } }}），识别页面中…"
                stepperRecognizeNow()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                stepStatus = "深链直达失败：${e.message}"
            } finally {
                stepBusy = false
            }
        }
    }

    /** 无障碍不可用时用 OCR 兜底识别：截屏 → AutoJs6 OCR 工具 → 文字按钮候选。 */
    fun StudioState.stepperOcrRecognize() {
        if (stepBusy) return
        launchStepper {
            stepBusy = true
            stepStatus = "正在用 OCR 识别屏幕文字…"
            try {
                applyBridgeConfig()
                // 1. 先拿当前窗口确定目标 App；与已选目标不一致时只提示，不覆盖。
                val win = withContext(Dispatchers.Default) { bridge.currentWindow() }
                val pkg = win.packageName
                if (pkg.isNotBlank() && pkg != "com.autojs6.studio") {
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
                stepBusy = false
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
            stepBusy = true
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
                stepBusy = false
            }
        }
    }

    /** 判断一个 URL 是否像「可直达的页面深链」而非静态资源/接口。 */
    internal fun isPageLikeUrl(url: String): Boolean {
        val u = url.trim()
        if (u.isEmpty()) return false
        val lower = u.lowercase()
        // 自定义 scheme（jdmobile://、openapp.jdmobile://…）直接算深链
        if (Regex("^[a-z][a-z0-9+.\\-]*://", RegexOption.IGNORE_CASE).find(lower) != null) {
            val scheme = lower.substringBefore("://")
            if (scheme != "http" && scheme != "https") return true
        }
        if (!lower.startsWith("http")) return false
        val host = lower.substringAfter("://").substringBefore('/').substringBefore('?')
        val path = lower.substringAfter("://").substringAfter('/', "").substringBefore('?')
        // 接口/静态域名整段排除（api. / gw. / static. / img. / cdn. / log. …），以及根路径即接口的
        if (Regex("^(api|gw|ajax|rest|graphql|static|img|cdn|log|monitor|collect|upload)\\.").containsMatchIn(host)) return false
        val firstSeg = path.substringBefore('/')
        if (firstSeg in setOf("api", "gw", "ajax", "rest", "graphql", "upload", "log", "monitor", "collect", "wq")) return false
        // 排除静态资源
        val badExt = listOf(".js", ".css", ".png", ".jpg", ".jpeg", ".gif", ".webp", ".svg",
            ".woff", ".woff2", ".ttf", ".ico", ".mp4", ".map", ".json")
        if (badExt.any { path.endsWith(it) }) return false
        // 明显是接口：路径里含 /gw/ /api/ 等分段
        if (Regex("/(gw|api|ajax|rest|graphql)/").containsMatchIn(lower)) return false
        // 像页面：带 .html / /mall/ / /active/ / h5 / detail / pages / 或 host 是 m./pro.m./item.m. 等
        val pageHints = listOf(".html", "/mall/", "/active/", "/h5", "/detail", "/pages/", "/item/",
            "/activity/", "/promotion/", "/topic/", "/index")
        if (pageHints.any { lower.contains(it) }) return true
        if (Regex("^(m|pro\\.m|item\\.m|h5|msec|so\\.m|u\\.j|pc)\\.").containsMatchIn(host)) return true
        // 顶层的短路径页面（一个路径段、无 query）也算
        return path.isNotBlank() && !path.contains('.') && u.length < 200
    }

    /** 判断一个 URL 是否为自定义 App Scheme 深链（如 openapp.jdmobile://、tbopen://、weixin://）。 */
    internal fun isCustomDeepLinkScheme(url: String): Boolean {
        val u = url.trim()
        val m = Regex("^([a-z][a-z0-9+.\\-]{1,30})://", RegexOption.IGNORE_CASE).find(u) ?: return false
        val scheme = m.groupValues[1].lowercase()
        return scheme !in setOf(
            "http", "https", "data", "javascript", "mailto", "tel", "about",
            "file", "blob", "ws", "wss", "chrome", "content", "ftp"
        )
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
        scope.launch {
            stepDeepLinkBusy = true
            stepDeepLinkStatus = "正在从 ProxyPin 提取深链与活动页…"
            try {
                val effectiveTransport = if (!devMode && mcpTransport == McpTransport.LOCAL_BRIDGE) {
                    McpTransport.HTTP_JSONRPC
                } else mcpTransport
                if (effectiveTransport == McpTransport.HTTP_JSONRPC) {
                    proxyPin.configure(proxyPinUrl, proxyPinToken, allowLocal = true)
                }
                val resp = withContext(Dispatchers.Default) {
                    proxyPin.listHttpFlows(domain = proxyPinDomainFilter, limit = 120, transport = effectiveTransport, devMode = devMode)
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
        scope.launch {
            stepDeepLinkBusy = true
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
                    withContext(Dispatchers.Default) {
                        bridge.shellExec("am start -a android.intent.action.VIEW -d \"$link\"")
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
        val launchTypes = setOf("launchPackage", "openUrl", "kitLaunch", "kitBoot")
        fun isLaunch(e: StepEntry): Boolean = e is TemplateStep && e.blocks.any { it.type in launchTypes }
        var idx = 0
        while (idx < stepEntries.size && isLaunch(stepEntries[idx])) idx++
        stepEntries = stepEntries.take(idx) + step + stepEntries.drop(idx)
        stepDeepLinkStatus = "✓ 已插入深链积木（在启动 App 之后打开该页面）：$short"
    }

    /** OCR 识别出的行 → 候选（过滤空行/短行，去掉明显的连续时间/导航垃圾）。 */
    /** 解析 OCR 文本：兼容纯文本行与结构化 JSON(items[].text)；顶层函数便于单测。 */
    internal fun parseOcrLines(raw: String): List<String> {
        if (raw.isBlank()) return emptyList()
        val out = LinkedHashSet<String>()
        val skip = Regex("^[\\d:：．.·\\s-]{0,6}\\d{1,4}$|^\\d{1,2}:\\d{2}$")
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
                if (t.length in 2..30 && !skip.matches(t)) out += t
            }
        }
        return out.toList().take(24)
    }

    internal suspend fun StudioState.stepperRecognizeNow(): Boolean = stepperRecognizeInternal()

    fun StudioState.listDeviceTools() {
        applyBridgeConfig()
        deviceToolsText = "正在读取工具清单…"
        scope.launch {
            try {
                val all = LinkedHashMap<String, String>()
                val schemas = LinkedHashMap<String, JsonObject>()
                var cursor: String? = null
                var pages = 0
                var lastError: String? = null
                // MCP 的 tools/list 可能分页：每页 20 个并带 nextCursor，必须循环取完。
                do {
                    pages++
                    val cur = cursor
                    val resp = withContext(Dispatchers.Default) {
                        mcpGateway.call(
                            CallMcpGatewayOptions(
                                serverId = McpServerId.AUTOJS6,
                                transport = effectiveMcpTransport,
                                method = "tools/list",
                                endpointUrl = bridgeUrl,
                                allowLocal = true,
                                authToken = bridgeToken,
                                devMode = devMode,
                                args = buildJsonObject { if (!cur.isNullOrBlank()) put("cursor", cur) }
                            )
                        )
                    }
                    if (!resp.ok) { lastError = resp.errorMessage; break }
                    val obj = resp.data as? JsonObject
                    val arr = obj?.get("tools") as? JsonArray
                    arr?.forEach { el ->
                        val jo = el as? JsonObject ?: return@forEach
                        val n = (jo["name"] as? JsonPrimitive)?.contentOrNull ?: return@forEach
                        val d = (jo["description"] as? JsonPrimitive)?.contentOrNull.orEmpty()
                        all[n] = d
                        (jo["inputSchema"] as? JsonObject)?.let { schemas[n] = it }
                    }
                    cursor = (obj?.get("nextCursor") as? JsonPrimitive)?.contentOrNull
                } while (!cursor.isNullOrBlank() && pages < 10)

                deviceToolNames = all.keys.toList()
                deviceToolDescriptions = all
                deviceToolSchemas = schemas
                deviceToolParamValues = emptyMap()
                if (deviceToolNameDraft.isBlank()) deviceToolNameDraft = deviceToolNames.firstOrNull().orEmpty()
                // ProxyPin 工具（43 个）：单独取一份，供「工具」页第二个分组。
                // 失败原因必须留下来：以前静默吞掉，界面上只显示「ProxyPin 工具（0）」，
                // 看不出是没配置、没联网还是被网关拦了。
                proxyPinToolsError = ""
                runCatching {
                    val pNames = mutableListOf<String>()
                    val pDescs = LinkedHashMap<String, String>()
                    val pSchemas = LinkedHashMap<String, JsonObject>()
                    var pCursor: String? = null
                    var pPages = 0
                    do {
                        pPages++
                        val pc = pCursor
                        val pr = mcpGateway.call(
                            CallMcpGatewayOptions(
                                serverId = McpServerId.PROXYPIN,
                                transport = effectiveMcpTransport,
                                method = "tools/list",
                                endpointUrl = proxyPinUrl,
                                allowLocal = true,
                                authToken = proxyPinToken,
                                devMode = devMode,
                                args = buildJsonObject { if (!pc.isNullOrBlank()) put("cursor", pc) }
                            )
                        )
                        if (!pr.ok) {
                            proxyPinToolsError = pr.errorMessage?.takeIf { it.isNotBlank() }
                                ?: "ProxyPin 工具清单读取失败（${pr.errorKind?.id ?: "unknown"}）"
                            break
                        }
                        val po = pr.data as? JsonObject
                        (po?.get("tools") as? JsonArray)?.forEach { el ->
                            val jo = el as? JsonObject ?: return@forEach
                            val n = (jo["name"] as? JsonPrimitive)?.contentOrNull ?: return@forEach
                            pNames += n
                            pDescs[n] = (jo["description"] as? JsonPrimitive)?.contentOrNull.orEmpty()
                            (jo["inputSchema"] as? JsonObject)?.let { pSchemas[n] = it }
                        }
                        pCursor = (po?.get("nextCursor") as? JsonPrimitive)?.contentOrNull
                    } while (!pCursor.isNullOrBlank() && pPages < 10)
                    if (pNames.isNotEmpty()) {
                        proxyPinToolNames = pNames
                        proxyPinToolDescriptions = pDescs
                        proxyPinToolSchemas = pSchemas
                    } else if (proxyPinToolsError.isBlank()) {
                        proxyPinToolsError = "ProxyPin 已连接，但没有返回工具清单"
                    }
                }.onFailure {
                    proxyPinToolsError = "ProxyPin 工具清单读取异常：${it.message}"
                }
                deviceToolsText = when {
                    lastError != null && all.isEmpty() -> "读取工具清单失败：$lastError"
                    all.isEmpty() -> "该版本没有返回工具清单（可能是旧版 MCP 插件）"
                    // 成功时不打印任何清单文案：工具都在「直接调用工具」的下拉里，页面不用再列一遍。
                    else -> ""
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                deviceToolsText = "读取工具清单失败：${e.message}"
            }
        }
    }

    /** 直接调用任意真机 MCP 工具：工具名 + JSON 参数，结果脱敏后显示。 */
    fun StudioState.runDeviceTool(name: String, argsJson: String) {
        if (deviceToolRunning) return
        val tool = name.trim()
        if (tool.isEmpty()) { deviceToolResult = "先填工具名，或点上面的「工具清单」挑一个"; return }
        scope.launch {
            deviceToolRunning = true
            deviceToolResult = "正在调用 $tool …"
            try {
                val argsObj = runCatching {
                    Json.parseToJsonElement(argsJson.ifBlank { "{}" }) as? JsonObject
                }.getOrNull() ?: throw IllegalArgumentException("参数必须是 JSON 对象，例如 {\"lines\": 20}")
                applyBridgeConfig()
                val resp = withContext(Dispatchers.Default) {
                    mcpGateway.call(
                        CallMcpGatewayOptions(
                            serverId = if (deviceToolServer == "proxypin") McpServerId.PROXYPIN else McpServerId.AUTOJS6,
                            transport = effectiveMcpTransport,
                            method = "tools/call",
                            toolName = tool,
                            args = argsObj,
                            endpointUrl = if (deviceToolServer == "proxypin") proxyPinUrl else bridgeUrl,
                            allowLocal = true,
                            authToken = if (deviceToolServer == "proxypin") proxyPinToken else bridgeToken,
                            devMode = devMode
                        )
                    )
                }
                deviceToolResult = if (resp.ok) {
                    val text = resp.data.toString()
                    "成功（${resp.latencyMs}ms）：\n" + text.take(6000)
                } else {
                    "失败：${resp.errorMessage}"
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                deviceToolResult = "调用失败：${e.message}"
            } finally {
                deviceToolRunning = false
            }
        }
    }


    /** 按工具的 inputSchema 生成表单字段：用户只点选/填值，不再手写 JSON。 */
    fun StudioState.toolParamsFor(name: String): List<ToolParamField> {
        val schemas = if (deviceToolServer == "proxypin") proxyPinToolSchemas else deviceToolSchemas
        val schema = schemas[name] ?: return emptyList()
        val props = schema["properties"] as? JsonObject ?: return emptyList()
        val required = (schema["required"] as? JsonArray)
            ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.orEmpty().toSet()
        return props.map { (k, v) ->
            val o = v as? JsonObject
            val type = (o?.get("type") as? JsonPrimitive)?.contentOrNull.orEmpty().ifBlank { "string" }
            val desc = (o?.get("description") as? JsonPrimitive)?.contentOrNull.orEmpty()
            val options = (o?.get("enum") as? JsonArray)
                ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.orEmpty()
            ToolParamField(k, type, desc, k in required, options)
        }
    }

    fun StudioState.setToolParam(name: String, value: String) {
        deviceToolParamValues = deviceToolParamValues + (name to value)
    }

    /**
     * 工具参数的可选预置项，供「可编辑下拉」使用：
     *  - enum 参数：schema 给出的全部枚举值；
     *  - boolean：true / false；
     *  - 其他：类型化示例 + 本工具表单已输入过的历史值，真正做到免手输。
     * 历史值按「工具名.参数名」隔离，避免不同工具的同类参数（如 script_catalog.limit 与
     * ui_dump.limit）互相串值。
     */
    fun StudioState.toolParamPresets(toolName: String, p: ToolParamField): List<String> {
        if (p.options.isNotEmpty()) return p.options
        val presets = LinkedHashSet<String>()
        // 历史值优先：同工具之前填过的参数放最前
        val history = deviceToolParamHistory[historyKey(toolName, p.name)].orEmpty()
        presets += history

        // 按高频参数名给出开箱即用的推荐默认值，减少手填成本
        val lowerName = p.name.lowercase()
        when (lowerName) {
            "lines" -> presets += listOf("30", "50", "100")
            "limit", "maxcount", "count" -> presets += listOf("20", "50", "100")
            "maxnodes" -> presets += listOf("200", "400")
            "maxdepth" -> presets += listOf("24", "32")
            "visibleonly" -> presets += listOf("true", "false")
            "image" -> presets += listOf("screen")
            "quality" -> presets += listOf("65", "80")
            "maxwidth" -> presets += listOf("720", "1080")
            "timeout", "timeoutms" -> presets += listOf("3000", "5000", "10000")
            "key" -> presets += listOf("back", "home", "recents")
            "direction" -> presets += listOf("forward", "backward")
            "path", "dir", "directory" -> presets += listOf("/sdcard/脚本", "/sdcard")
            "packagename", "pkg" -> if (stepTargetPkg.isNotBlank()) presets += stepTargetPkg
            "domain", "host" -> if (proxyPinDomainFilter.isNotBlank()) presets += proxyPinDomainFilter
        }

        when (p.type.lowercase()) {
            "boolean" -> { presets += "true"; presets += "false" }
            "number", "integer" -> presets += listOf("0", "1", "10", "100", "30000", "60000")
            "string", "object", "array" -> {
                presets += listOf("", "{}", "[]")
            }
        }
        return presets.toList()
    }

    /** 为参数选一个开箱即用的推荐默认值（仅在安全、确定有意义的场景自动填入）。 */
    internal fun StudioState.recommendedParamDefault(toolName: String, p: ToolParamField): String? {
        val historyFirst = deviceToolParamHistory[historyKey(toolName, p.name)]?.firstOrNull()?.trim()
        if (!historyFirst.isNullOrEmpty()) return historyFirst
        if (p.options.isNotEmpty()) return p.options.first()
        val lowerName = p.name.lowercase()
        return when (lowerName) {
            "lines" -> "30"
            "limit", "maxcount", "count" -> "20"
            "maxnodes" -> "200"
            "maxdepth" -> "24"
            "visibleonly" -> "true"
            "image" -> "screen"
            "quality" -> "65"
            "maxwidth" -> "720"
            "timeout", "timeoutms" -> "3000"
            "key" -> "back"
            "direction" -> "forward"
            "path", "dir", "directory" -> if (toolName.startsWith("files_")) "/sdcard/脚本" else null
            "packagename", "pkg" -> stepTargetPkg.takeIf { it.isNotBlank() }
            "domain", "host" -> proxyPinDomainFilter.takeIf { it.isNotBlank() }
            else -> null
        }
    }

    /** 记录工具参数填过的值（内存，重启即清，仅用于下拉预置）。 */

    internal fun StudioState.historyKey(toolName: String, paramName: String): String = "$toolName.$paramName"

    fun StudioState.rememberToolParamValue(toolName: String, p: ToolParamField, v: String) {
        val t = v.trim()
        if (t.isEmpty()) return
        val list = deviceToolParamHistory.getOrPut(historyKey(toolName, p.name)) { mutableListOf() }
        if (t in list) list.remove(t)
        list.add(0, t)
        if (list.size > 6) list.removeAt(list.size - 1)
    }

    /** 从下拉列表选中工具名：切好来源并自动预填推荐默认参数，做到点开即可直接运行。 */
    fun StudioState.selectDeviceTool(name: String, preferredServer: String? = null) {
        deviceToolNameDraft = name
        deviceToolServer = when {
            preferredServer != null -> preferredServer
            name in proxyPinToolNames && name !in deviceToolNames -> "proxypin"
            else -> "autojs"
        }
        val defaults = LinkedHashMap<String, String>()
        toolParamsFor(name).forEach { p ->
            recommendedParamDefault(name, p)?.let { defaults[p.name] = it }
        }
        deviceToolParamValues = defaults
        deviceToolArgsDraft = "{}"
    }

    /** 一键傻瓜式执行指定服务器的 MCP 工具（免手填参数，直接回显脱敏结果）。 */
    fun StudioState.runQuickMcpTool(
        server: String,
        tool: String,
        argsObj: JsonObject = buildJsonObject {}
    ) {
        if (deviceToolRunning) return
        deviceToolServer = server
        deviceToolNameDraft = tool
        deviceToolArgsDraft = argsObj.toString()
        runDeviceToolJson(tool, argsObj)
    }

    /** 当前选中工具的说明：按来源服务器取对应描述。 */
    fun StudioState.currentToolDescription(tool: String): String =
        if (deviceToolServer == "proxypin") proxyPinToolDescriptions[tool].orEmpty()
        else deviceToolDescriptions[tool].orEmpty()

    /** 用表单值拼出 JSON 参数并调用；数字/开关按 schema 类型转换。 */
    fun StudioState.runDeviceToolFromForm(name: String) {
        val tool = name.trim()
        if (tool.isEmpty()) { deviceToolResult = "先点「工具清单」并选一个工具"; return }
        val args = buildJsonObject {
            toolParamsFor(tool).forEach { p ->
                val raw = deviceToolParamValues[p.name]?.trim().orEmpty()
                if (raw.isNotEmpty()) {
                    when (p.type.lowercase()) {
                        "number", "integer" -> put(p.name, raw.toDoubleOrNull() ?: 0.0)
                        "boolean" -> put(p.name, raw.equals("true", true))
                        else -> put(p.name, raw)
                    }
                }
            }
        }
        runDeviceToolJson(tool, args)
    }

    internal fun StudioState.runDeviceToolJson(tool: String, argsObj: JsonObject) {
        if (deviceToolRunning) return
        scope.launch {
            deviceToolRunning = true
            deviceToolResult = "正在调用 $tool …"
            try {
                applyBridgeConfig()
                val resp = withContext(Dispatchers.Default) {
                    mcpGateway.call(
                        CallMcpGatewayOptions(
                            serverId = if (deviceToolServer == "proxypin") McpServerId.PROXYPIN else McpServerId.AUTOJS6,
                            transport = effectiveMcpTransport,
                            method = "tools/call",
                            toolName = tool,
                            args = argsObj,
                            endpointUrl = if (deviceToolServer == "proxypin") proxyPinUrl else bridgeUrl,
                            allowLocal = true,
                            authToken = if (deviceToolServer == "proxypin") proxyPinToken else bridgeToken,
                            devMode = devMode
                        )
                    )
                }
                deviceToolResult = if (resp.ok) "成功（${resp.latencyMs}ms）：\n" + resp.data.toString().take(6000)
                else "失败：${resp.errorMessage}"
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                deviceToolResult = "调用失败：${e.message}"
            } finally {
                deviceToolRunning = false
            }
        }
    }

    /** 读取已安装应用列表，供「选 App 自动打开并采集」使用（不需要打开 App 再切换）。 */
    fun StudioState.loadInstalledApps() {
        if (appsLoading) return
        scope.launch {
            appsLoading = true
            autoStatus = "正在读取已装应用…"
            try {
                applyBridgeConfig()
                installedApps = withContext(Dispatchers.Default) {
                    kotlinx.coroutines.withTimeout(20_000) { bridge.listApps() }
                }.sortedBy { it.second.lowercase() }
                autoStatus = if (installedApps.isEmpty()) {
                    "没读到应用列表：确认 AutoJs6 MCP 的 app_list 工具可用（工具组已开），或改用「① 识别」"
                } else {
                    "读到 ${installedApps.size} 个应用，点一个就自动打开并采集"
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                autoStatus = "读取应用列表失败：${e.message}（可改用「① 识别」）"
            } finally {
                appsLoading = false
            }
        }
    }

    /** 选中一个已安装应用：自动启动它、等页面出来、采集控件，仍不需要用户切 App 或输包名。 */
    fun StudioState.launchAppAndCapture(pkg: String, label: String) {
        if (autoBusy) return
        scope.launch {
            autoBusy = true
            autoStatus = "正在打开 ${label.ifBlank { pkg }} 并采集页面…"
            platformRef.startKeepAlive()
            try {
                applyBridgeConfig()
                withContext(Dispatchers.Default) { bridge.launchApp(pkg) }
                kotlinx.coroutines.delay(2500)
                val win = withContext(Dispatchers.Default) { bridge.currentWindow() }
                autoPkg = pkg
                autoPkgLabel = label.ifBlank { win.packageName }
                val dump = withContext(Dispatchers.Default) { bridge.uiDumpSupplemented(maxNodes = 400, maxDepth = 32) }
                autoCands = extractAutoCandidates(dump)
                autoCandidates = autoCands.map { it.value }
                autoStatus = if (autoCands.isEmpty()) {
                    "已打开 ${autoPkgLabel}，但没找到可点按钮；可等页面加载后点「① 识别」"
                } else {
                    "已打开并识别 ${autoPkgLabel}；可点：${autoCandidates.take(6).joinToString("、")}"
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                autoStatus = "打开并采集失败：${e.message}"
            } finally {
                autoBusy = false
                platformRef.stopKeepAlive()
            }
        }
    }

    /** 自动读 ProxyPin 抓包，列出域名与接口，供一键选用（不需要手输域名）。 */
    /** 一键自检：确认 AutoJs6 连接、设备信息，结果直接用人话显示在卡片上。 */
    fun StudioState.autoSelfCheck() {
        if (autoBusy) return
        scope.launch {
            autoBusy = true
            autoStatus = "正在检查 AutoJs6 连接…"
            try {
                applyBridgeConfig()
                val ms = bridge.ping()
                val info = bridge.deviceInfo()
                deviceInfo = info
                deviceStatusText = "真机：${info.label}"
                deviceStatusLevel = "ok"
                autoStatus = "✅ 已连接 ${info.label}（${ms}ms，Android ${info.androidRelease}）"
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                autoStatus = "❌ 未连接：" + describeBridgeFailure(e).replace("\n", " ")
                deviceStatusLevel = "err"
            } finally {
                autoBusy = false
            }
        }
    }

    /** 自动扫本机回环端口，找出 AutoJs6（9637/8765）与 ProxyPin（9127/9000）地址，省去手填。 */
    fun StudioState.autoDiscoverLocalServices() {
        if (autoBusy) return
        scope.launch {
            autoBusy = true
            autoStatus = "正在找本机的 AutoJs6 / ProxyPin 服务…"
            try {
                val autoCandidates = listOf(
                    "http://127.0.0.1:9637/mcp",
                    "http://127.0.0.1:8765/mcp",
                    "http://127.0.0.1:9127/mcp"
                )
                var autoUrl: String? = null
                for (u in autoCandidates) {
                    val tok = bridge.authMap()[normUrl(u)]?.removePrefix("Bearer ").orEmpty()
                    val r = mcpGateway.call(
                        CallMcpGatewayOptions(
                            serverId = McpServerId.AUTOJS6,
                            method = "tools/list",
                            endpointUrl = u,
                            allowLocal = true,
                            authToken = tok,
                            timeoutMs = 2500
                        )
                    )
                    val msg = r.errorMessage.orEmpty()
                    if (r.ok || msg.contains("UNAUTHORIZED") || msg.contains("PAIRING")) { autoUrl = u; break }
                }
                val proxyCandidates = listOf(
                    "http://127.0.0.1:9127/mcp",
                    "http://127.0.0.1:9000/mcp",
                    "http://127.0.0.1:8765/mcp"
                )
                var proxyUrl: String? = null
                for (u in proxyCandidates) {
                    val r = proxyPin.gateway.call(
                        CallMcpGatewayOptions(
                            serverId = McpServerId.PROXYPIN,
                            method = "tools/list",
                            endpointUrl = u,
                            allowLocal = true,
                            authToken = proxyPinToken,
                            timeoutMs = 2500
                        )
                    )
                    val msg = r.errorMessage.orEmpty()
                    if (r.ok || msg.contains("UNAUTHORIZED") || msg.contains("PAIRING")) { proxyUrl = u; break }
                }
                if (autoUrl != null) {
                    updateBridgeUrl(autoUrl)
                    bridgeToken = bridge.authMap()[normUrl(autoUrl)]?.removePrefix("Bearer ").orEmpty()
                }
                if (proxyUrl != null) updateProxyPinUrl(proxyUrl)
                autoStatus = buildString {
                    append(if (autoUrl != null) "AutoJs6：$autoUrl" else "没找到 AutoJs6 MCP（9637）")
                    append("；")
                    append(if (proxyUrl != null) "ProxyPin：$proxyUrl" else "没找到 ProxyPin（9127/9000）")
                    if ((autoUrl != null && bridgeToken.isBlank()) || (proxyUrl != null && proxyPinToken.isBlank())) {
                        append("。有服务但没有令牌：从对应 App 的 MCP 设置里复制一次令牌即可")
                    }
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                autoStatus = "扫描失败：${e.message}"
            } finally {
                autoBusy = false
            }
        }
    }

    /** 拉取/解析失败时清掉上一台设备的抓包结果，避免继续用旧数据生成请求。 */
    internal fun StudioState.clearTrafficCapture() {
        trafficDomains = emptyList()
        trafficEndpoints = emptyList()
        trafficFlows = emptyList()
        trafficParamValues = emptyMap()
        trafficParamOriginal = emptyMap()
        trafficPayloadRaw = "{}"
        lastTrafficReport = null
        lastTrafficIsSynthetic = false
    }

    fun StudioState.autoAnalyzeProxyPin() {
        if (aiBusy) return
        scope.launch {
            aiBusy = true
            trafficStatus = "正在读取 ProxyPin 抓包…"
            try {
                val effectiveTransport = if (!devMode && mcpTransport == McpTransport.LOCAL_BRIDGE) {
                    McpTransport.HTTP_JSONRPC
                } else mcpTransport
                if (effectiveTransport == McpTransport.HTTP_JSONRPC) {
                    proxyPin.configure(proxyPinUrl, proxyPinToken, allowLocal = true)
                }
                val resp = withContext(Dispatchers.Default) {
                    proxyPin.listHttpFlows(
                        domain = proxyPinDomainFilter,
                        limit = 50,
                        historyId = selectedProxyPinHistoryId,
                        transport = effectiveTransport,
                        devMode = devMode
                    )
                }
                if (!resp.ok) {
                    clearTrafficCapture()
                    trafficStatus = "读取抓包失败：${resp.errorMessage}"
                    return@launch
                }
                lastTrafficReport = resp.redactionReport
                lastTrafficIsSynthetic = resp.isSynthetic
                val flows = ((resp.data as? JsonObject)?.get("flows") as? JsonArray) ?: JsonArray(emptyList())
                val tf = parseTrafficFlowsArray(flows)
                val doms = LinkedHashSet<String>()
                val eps = LinkedHashSet<String>()
                tf.forEach { item ->
                    if (item.domain.isNotBlank()) doms += item.domain
                    if (item.path.isNotBlank()) eps += "${item.method} ${item.path}"
                }
                trafficDomains = doms.toList().take(12)
                trafficEndpoints = eps.toList().take(30)
                trafficFlows = tf
                if (selectedTrafficFlowId.isBlank() || tf.none { it.flowId == selectedTrafficFlowId }) {
                    selectedTrafficFlowId = tf.firstOrNull { it.method.uppercase() in setOf("POST", "PUT", "PATCH") }?.flowId
                        ?: tf.firstOrNull()?.flowId.orEmpty()
                }
                // 自动把第一条 POST 的请求体拆成参数，后面生成请求积木直接用它，无需用户写 JSON
                trafficParamValues = emptyMap()
                trafficParamOriginal = emptyMap()
                trafficPayloadRaw = "{}"
                var droppedRedactedFields = false
                tf.firstOrNull { it.method.uppercase() in setOf("POST", "PUT", "PATCH") }?.let { first ->
                    if (first.flowId.isNotBlank()) {
                        val detail = runCatching {
                            withContext(Dispatchers.Default) {
                                proxyPin.getFlowDetail(first.flowId, transport = effectiveTransport, devMode = devMode)
                            }
                        }.getOrNull()
                        val rawPayload = if (detail?.ok == true) ProxyPinFlow.requestBody(detail.data) else null
                        if (!rawPayload.isNullOrBlank()) {
                            val safePayload = ProxyPinFlow.sanitizeBody(rawPayload)
                            if (safePayload != null) {
                                trafficPayloadRaw = safePayload
                                val params = ProxyPinFlow.requestParams(detail?.data)
                                trafficParamValues = params
                                trafficParamOriginal = params
                            } else {
                                // 正文含脱敏/截断字段且不是合法 JSON：留空让用户手填，避免生成必然失败的积木
                                droppedRedactedFields = true
                            }
                        }
                    }
                }
                if (proxyPinDomainFilter.isBlank() && trafficDomains.isNotEmpty()) {
                    updateProxyPinDomainFilter(trafficDomains.first())
                }
                trafficStatus = when {
                    flows.isEmpty() -> "没读到抓包：先在 ProxyPin 里抓一次目标 App 的请求，再点一次"
                    droppedRedactedFields -> "解析到 ${flows.size} 条包、${trafficDomains.size} 个域名、${trafficEndpoints.size} 个接口；请求正文含脱敏/截断字段，生成请求时需手动补"
                    else -> "解析到 ${flows.size} 条包、${trafficDomains.size} 个域名、${trafficEndpoints.size} 个接口"
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                clearTrafficCapture()
                trafficStatus = "读取抓包失败：${e.message}"
            } finally {
                aiBusy = false
            }
        }
    }

    fun StudioState.setTrafficParam(name: String, value: String) {
        trafficParamValues = trafficParamValues + (name to value)
    }


    /** 用抓到的目标接口（优先当前选中条目，否则第一条 POST/首条），自动生成 GET/POST 请求积木。 */
    fun StudioState.autoGenerateRequestFromTraffic(flowOverride: TrafficFlow? = null) {
        val f = flowOverride
            ?: trafficFlows.firstOrNull { it.flowId == selectedTrafficFlowId && selectedTrafficFlowId.isNotBlank() }
            ?: trafficFlows.firstOrNull { it.method.uppercase() in setOf("POST", "PUT", "PATCH") }
            ?: trafficFlows.firstOrNull()
        if (f == null) { trafficStatus = "先点「自动解析接口」拿到抓包"; return }
        if (aiBusy) return
        scope.launch {
            aiBusy = true
            trafficStatus = "正在按抓包生成请求积木…"
            try {
                val effectiveTransport = if (!devMode && mcpTransport == McpTransport.LOCAL_BRIDGE) {
                    McpTransport.HTTP_JSONRPC
                } else mcpTransport
                if (effectiveTransport == McpTransport.HTTP_JSONRPC) {
                    proxyPin.configure(proxyPinUrl, proxyPinToken, allowLocal = true)
                }
                var payload = "{}"
                var bodyDropped = false
                val m = f.method.uppercase()
                if (m in setOf("POST", "PUT", "PATCH")) {
                    // 完整脱敏 JSON 是权威值；参数表只做“按 key 覆盖”的编辑层，
                    // 这样数字/布尔/嵌套字段不会被字符串化的参数表丢掉。
                    var base = trafficPayloadRaw
                    if (base == "{}" && f.flowId.isNotBlank()) {
                        val detail = runCatching {
                            withContext(Dispatchers.Default) {
                                proxyPin.getFlowDetail(f.flowId, transport = effectiveTransport, devMode = devMode)
                            }
                        }.getOrNull()
                        if (detail?.ok != true) {
                            trafficStatus = "生成失败：读取抓包详情失败（${detail?.errorMessage ?: "无响应"}）。请重新解析，或手动补请求体"
                            return@launch
                        }
                        val raw = ProxyPinFlow.requestBody(detail.data)
                        if (raw.isNullOrBlank()) {
                            trafficStatus = "生成失败：这条请求没有请求体，请手动补请求体后重试"
                            return@launch
                        }
                        val safe = ProxyPinFlow.sanitizeBody(raw)
                        if (safe == null) {
                            bodyDropped = true
                        } else {
                            base = safe
                        }
                    }
                    if (base != "{}" && !bodyDropped) {
                        val merged = ProxyPinFlow.mergeEdits(base, trafficParamValues, trafficParamOriginal)
                        if (merged != null) {
                            payload = merged
                        } else {
                            payload = base
                            // 非 JSON 正文（如表单）原样保留；只有参数表非空却合并不进去时才提示
                            if (trafficParamValues.isNotEmpty()) bodyDropped = true
                        }
                    }
                }
                val url = f.url.ifBlank { "https://${f.domain}${f.path}" }
                val blocks = mutableListOf<Block>()
                if (m == "GET") {
                    blocks += newBlock("httpGet", mapOf("url" to ParamValue.Text(url), "var" to ParamValue.Text("res")))
                } else {
                    blocks += newBlock(
                        "httpPostJson",
                        mapOf(
                            "url" to ParamValue.Text(url),
                            "payload" to ParamValue.Text(payload),
                            "var" to ParamValue.Text("res")
                        )
                    )
                }
                repo.addBlocksAtScopeEnd(blocks)
                commit()
                trafficStatus = if (bodyDropped) {
                    "已生成请求积木：$m $url（正文含脱敏/截断字段，请手动补请求体）"
                } else {
                    "已生成请求积木：$m $url（请求体来自抓包，已脱敏）"
                }
                toast("已按抓包生成 ${blocks.size} 个请求积木")
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                trafficStatus = "生成请求积木失败：${e.message}"
            } finally {
                aiBusy = false
            }
        }
    }

    /**
     * Device failures need different actions: a pairing prompt is waiting on the phone, a timeout
     * means the MCP server is starved, a network error means the address/port is wrong.
     */
    fun StudioState.describeBridgeFailure(e: Throwable): String {
        val code = (e as? BridgeException)?.code
        val msg = e.message ?: e.toString()
        val hint = when (code) {
            "PAIRING_REQUIRED" -> "现在去手机上点「允许」完成配对，然后重新点「连接并读取设备」。"
            "TIMEOUT" -> "手机端口在听但不应答：先确认 AutoJs6「插件 → MCP Server」开关已打开、「设置 → 允许局域网连接」也已打开；若都正常，多半是录制脚本或无障碍查询占住了 AutoJs6 主线程。在手机上停止脚本、重启 MCP Server 后重连。"
            "NETWORK" -> "连不上地址：确认手机与电脑同一 Wi-Fi、IP 未变、MCP Server 在前台且已加入后台白名单。"
            "RATE_LIMITED" -> "截屏限流：等一会儿再试。"
            "INVALID_ARGUMENTS" -> "参数被设备拒绝：见下面的原始信息（如 files_read 的 encoding 只接受 utf-8 / base64，注意是 utf-8 不是 utf8）。"
            "BAD_ENDPOINT" -> "地址不是 MCP 端点：检查是否少了 /mcp，或桥接未启动。"
            "HOST_ERROR" -> "AutoJs6 工作目录不存在：在手机内部存储根目录新建「脚本」文件夹。"
            "UNAUTHORIZED" -> "令牌不对。手机 → AutoJs6 → 插件 → MCP Server → 设置，复制当前令牌填进来（重新配对后令牌会变）。"
            "EMPTY_BODY", "EMPTY_RESPONSE" -> "手机没返回内容：确认 MCP 插件已启用（开关是打开的）、「允许局域网连接」已打开，然后重新点连接。"
            else -> null
        }
        return if (hint != null) "连接失败：$msg\n→ $hint" else "连接失败：$msg"
    }

    internal fun StudioState.appendDevice(level: String, msg: String) {
        deviceLog = deviceLog + LogEntry(level, msg, 0)
    }

    fun StudioState.updateBridgeUrl(url: String) {
        val prevAuthority = urlAuthority(bridgeUrl)
        val nextAuthority = urlAuthority(url)
        val prevToken = bridgeToken
        bridgeUrl = url
        repo.updateBridgeUrl(url)
        bridge.setUrl(url)
        val savedForNew = bridge.authMap()[normUrl(url)]?.removePrefix("Bearer ").orEmpty()
        when {
            savedForNew.isNotEmpty() -> bridgeToken = savedForNew
            prevToken.isBlank() -> bridgeToken = ""
            prevAuthority.isNotEmpty() && prevAuthority == nextAuthority -> {
                // 只改路径/查询参数：同一主机内保留令牌，避免每改一个字符就清空
                bridgeToken = prevToken
                runCatching {
                    bridge.setAuthFor(url, prevToken)
                    persistTokens()
                }
            }
            else -> {
                // 主机/端口变了：绝不把旧令牌带到新地址；切回原地址时仍可从 authMap 取回
                bridgeToken = ""
                runCatching { bridge.setAuthFor(url, "") }
                toast("地址已变更，已清除旧主机令牌；请确认新地址后重新填写")
            }
        }
        persistBridgeConfig()
    }

    fun StudioState.updateBridgeToken(token: String) {
        bridgeToken = token
        try {
            bridge.setAuthFor(bridgeUrl, token)
            persistTokens()
        } catch (e: BridgeException) {
            toast(e.message ?: "MCP 令牌无效")
        }
    }

    fun StudioState.changeRememberToken(v: Boolean) {
        rememberToken = v
        platform.writeTextFile(rememberMarkerPath(), if (v) "1" else "0")
        if (v) {
            // 合并磁盘已有令牌与当前内存令牌（当前内存优先），绝不清空用户刚输入的令牌
            val merged = readRememberedTokensMap().toMutableMap()
            merged.putAll(bridge.authMap())
            if (bridgeToken.isNotBlank() && bridgeUrl.isNotBlank()) {
                runCatching { McpClient.buildAuthorizationHeader(bridgeToken) }.getOrNull()?.let { hdr ->
                    merged[normUrl(bridgeUrl)] = hdr
                }
            }
            bridge.setAuthMap(merged)
            persistTokens()
            persistAiTokens()
        } else {
            // 关闭记住开关只清空磁盘凭据文件，保留当前会话内存中的输入
            platform.writeTextFile(tokenPath(), "{}")
            platform.writeTextFile(StudioState.AI_TOKENS_PATH, "{}")
        }
    }

    internal fun StudioState.rememberMarkerPath() = "a6studio.remember.v1"
    internal fun StudioState.tokenPath() = "a6studio.tokens.v1"

    internal fun StudioState.readRememberedTokensMap(): Map<String, String> {
        val raw = platform.readTextFile(tokenPath()) ?: return emptyMap()
        return runCatching {
            Json.parseToJsonElement(raw).let { el ->
                (el as? JsonObject)
                    ?.entries
                    ?.mapNotNull { (k, v) -> (v as? JsonPrimitive)?.contentOrNull?.let { normUrl(k) to it } }
                    ?.toMap()
                    .orEmpty()
            }
        }.getOrDefault(emptyMap())
    }

    internal fun StudioState.loadRememberedTokens() {
        bridge.setAuthMap(readRememberedTokensMap())
    }

    internal fun StudioState.persistTokens() {
        if (!rememberToken) {
            platform.writeTextFile(tokenPath(), "{}")
            return
        }
        val obj = buildJsonObject { bridge.authMap().forEach { (k, v) -> put(k, v) } }
        platform.writeTextFile(tokenPath(), obj.toString())
    }

    internal fun StudioState.readSavedBridgeConfig(): Pair<String, List<Pair<String, String>>>? {
        val raw = platform.readTextFile(StudioState.BRIDGE_CONFIG_PATH) ?: return null
        return runCatching {
            val obj = Json.parseToJsonElement(raw) as? JsonObject ?: return null
            val url = (obj["url"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
            val devices = (obj["devices"] as? JsonArray)?.mapNotNull { el ->
                val d = el as? JsonObject ?: return@mapNotNull null
                val u = (d["url"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
                val n = (d["name"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
                if (u.isEmpty()) null else u to n
            }.orEmpty()
            url to devices
        }.getOrNull()
    }

    internal fun StudioState.persistBridgeConfig() {
        val obj = buildJsonObject {
            put("version", 1)
            put("url", bridgeUrl)
            put("devices", buildJsonArray {
                repo.current.bridge.devices.forEach { d ->
                    add(buildJsonObject {
                        put("url", d.url)
                        put("name", d.name)
                    })
                }
            })
        }
        platform.writeTextFile(StudioState.BRIDGE_CONFIG_PATH, obj.toString())
    }

    internal fun StudioState.loadAiConfig() {
        var legacyProxyToken = ""
        var legacyGeminiKey = ""
        var legacyOpenAiKey = ""
        var migratedLegacySecrets = false

        platform.readTextFile(StudioState.AI_CONFIG_PATH)?.let { raw ->
            runCatching {
                val obj = Json.parseToJsonElement(raw) as? JsonObject ?: return@runCatching
                (obj["mcpTransport"] as? JsonPrimitive)?.contentOrNull?.let { trId ->
                    McpTransport.entries.firstOrNull { it.id == trId || it.name == trId }?.let { tr ->
                        if (tr == McpTransport.HTTP_JSONRPC || devMode) mcpTransport = tr
                    }
                }
                (obj["proxyPinUrl"] as? JsonPrimitive)?.contentOrNull?.let { if (it.isNotBlank()) proxyPinUrl = it }
                (obj["proxyPinDomainFilter"] as? JsonPrimitive)?.contentOrNull?.let { proxyPinDomainFilter = it }
                (obj["llmProvider"] as? JsonPrimitive)?.contentOrNull?.let { pid ->
                    LlmProviderId.entries.firstOrNull { it.id == pid || it.name == pid }?.let { llmProvider = it }
                }
                (obj["proxyPinToken"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotEmpty() }?.let {
                    legacyProxyToken = it
                    migratedLegacySecrets = true
                }
                val lc = obj["llmConfig"] as? JsonObject
                if (lc != null) {
                    fun s(k: String, fallback: String): String =
                        (lc[k] as? JsonPrimitive)?.contentOrNull ?: fallback
                    (lc["geminiApiKey"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotEmpty() }?.let {
                        legacyGeminiKey = it
                        migratedLegacySecrets = true
                    }
                    (lc["openAiApiKey"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotEmpty() }?.let {
                        legacyOpenAiKey = it
                        migratedLegacySecrets = true
                    }
                    llmConfig = llmConfig.copy(
                        geminiModel = s("geminiModel", llmConfig.geminiModel),
                        openAiBaseUrl = s("openAiBaseUrl", llmConfig.openAiBaseUrl),
                        openAiModel = s("openAiModel", llmConfig.openAiModel),
                        ollamaBaseUrl = s("ollamaBaseUrl", llmConfig.ollamaBaseUrl),
                        ollamaModel = s("ollamaModel", llmConfig.ollamaModel),
                        lmStudioBaseUrl = s("lmStudioBaseUrl", llmConfig.lmStudioBaseUrl),
                        lmStudioModel = s("lmStudioModel", llmConfig.lmStudioModel),
                        allowLocalInference = (lc["allowLocalInference"] as? JsonPrimitive)?.booleanOrNull
                            ?: llmConfig.allowLocalInference
                    )
                }
            }
        }

        if (rememberToken) {
            var tokenFromFile = ""
            var geminiFromFile = ""
            var openAiFromFile = ""
            platform.readTextFile(StudioState.AI_TOKENS_PATH)?.let { raw ->
                runCatching {
                    val obj = Json.parseToJsonElement(raw) as? JsonObject ?: return@runCatching
                    tokenFromFile = (obj["proxyPinToken"] as? JsonPrimitive)?.contentOrNull.orEmpty()
                    geminiFromFile = (obj["geminiApiKey"] as? JsonPrimitive)?.contentOrNull.orEmpty()
                    openAiFromFile = (obj["openAiApiKey"] as? JsonPrimitive)?.contentOrNull.orEmpty()
                }
            }
            proxyPinToken = tokenFromFile.ifEmpty { legacyProxyToken }
            llmConfig = llmConfig.copy(
                geminiApiKey = geminiFromFile.ifEmpty { legacyGeminiKey },
                openAiApiKey = openAiFromFile.ifEmpty { legacyOpenAiKey }
            )
            if (migratedLegacySecrets) {
                persistAiTokens()
                persistAiConfig()
            }
        } else if (migratedLegacySecrets) {
            // 关闭记住令牌时，也顺手清理旧版配置文件中的明文凭据
            persistAiConfig()
        }

        // 预置设备/导入配置的令牌按 URL 存在 authMap；AI 令牌文件为空时用同一 URL 的令牌兜底，
        // 避免第二次启动只剩地址、没有 Bearer 而 401。
        if (proxyPinToken.isBlank()) proxyPinToken = proxyPinTokenFor(proxyPinUrl)

        if (proxyPinUrl.isNotBlank()) {
            runCatching { proxyPin.configure(proxyPinUrl, proxyPinToken, allowLocal = true) }
        }
    }

    internal fun StudioState.persistAiConfig() {
        val obj = buildJsonObject {
            put("version", 1)
            put("mcpTransport", mcpTransport.id)
            put("proxyPinUrl", proxyPinUrl)
            put("proxyPinDomainFilter", proxyPinDomainFilter)
            put("llmProvider", llmProvider.id)
            put("llmConfig", buildJsonObject {
                put("geminiModel", llmConfig.geminiModel)
                put("openAiBaseUrl", llmConfig.openAiBaseUrl)
                put("openAiModel", llmConfig.openAiModel)
                put("ollamaBaseUrl", llmConfig.ollamaBaseUrl)
                put("ollamaModel", llmConfig.ollamaModel)
                put("lmStudioBaseUrl", llmConfig.lmStudioBaseUrl)
                put("lmStudioModel", llmConfig.lmStudioModel)
                put("allowLocalInference", llmConfig.allowLocalInference)
            })
        }
        platform.writeTextFile(StudioState.AI_CONFIG_PATH, obj.toString())
    }

    internal fun StudioState.persistAiTokens() {
        if (!rememberToken) {
            platform.writeTextFile(StudioState.AI_TOKENS_PATH, "{}")
            return
        }
        val obj = buildJsonObject {
            if (proxyPinToken.isNotEmpty()) put("proxyPinToken", proxyPinToken)
            if (llmConfig.geminiApiKey.isNotEmpty()) put("geminiApiKey", llmConfig.geminiApiKey)
            if (llmConfig.openAiApiKey.isNotEmpty()) put("openAiApiKey", llmConfig.openAiApiKey)
        }
        platform.writeTextFile(StudioState.AI_TOKENS_PATH, obj.toString())
    }

    fun StudioState.updateMcpTransport(tr: McpTransport) {
        mcpTransport = tr
        persistAiConfig()
    }

    fun StudioState.updateProxyPinUrl(url: String) {
        val prevAuthority = urlAuthority(proxyPinUrl)
        val nextAuthority = urlAuthority(url)
        val hadToken = proxyPinToken.isNotBlank()
        proxyPinUrl = url
        val saved = proxyPinTokenFor(url)
        when {
            saved.isNotEmpty() -> proxyPinToken = saved
            prevAuthority.isEmpty() || prevAuthority != nextAuthority -> {
                // 换主机/端口时不能把上一台设备的 Bearer 带过去
                proxyPinToken = ""
                if (hadToken) toast("ProxyPin 地址已变更，已清除旧设备令牌")
            }
            // 同一主机只改路径：保留当前令牌
        }
        persistAiConfig()
        persistAiTokens()
    }

    fun StudioState.updateProxyPinToken(token: String) {
        proxyPinToken = token
        if (proxyPinUrl.isNotBlank()) {
            runCatching {
                bridge.setAuthFor(proxyPinUrl, token)
                persistTokens()
            }
        }
        persistAiTokens()
    }

    fun StudioState.updateProxyPinDomainFilter(filter: String) {
        proxyPinDomainFilter = filter
        persistAiConfig()
    }

    fun StudioState.updateLlmProvider(pid: LlmProviderId) {
        llmProvider = pid
        persistAiConfig()
    }

    fun StudioState.updateLlmConfig(cfg: LlmConfig) {
        val secretChanged = cfg.geminiApiKey != llmConfig.geminiApiKey || cfg.openAiApiKey != llmConfig.openAiApiKey
        llmConfig = cfg
        persistAiConfig()
        if (secretChanged) persistAiTokens()
    }

    fun StudioState.saveCurrentDevice() {
        repo.saveDevice(bridgeUrl, "")
        persistBridgeConfig()
        toast("已保存设备")
    }

    /** 删除一条已保存的设备；若删的是当前地址，切回第一台/默认地址。 */
    fun StudioState.deleteSavedDevice(url: String) {
        if (url.isBlank()) return
        repo.removeDevice(url)
        persistBridgeConfig()
        if (url == bridgeUrl) {
            val next = repo.current.bridge.devices.firstOrNull()?.url
            if (!next.isNullOrBlank()) {
                bridgeUrl = next
                bridge.setUrl(next)
            } else {
                bridgeUrl = com.autojs6.studio.config.AppConfig.defaultUrl
                bridge.setUrl(bridgeUrl)
            }
            repo.updateBridgeUrl(bridgeUrl)
            bridgeToken = bridge.authMap()[normUrl(bridgeUrl)]?.removePrefix("Bearer ").orEmpty()
        }
        toast("已删除设备（不可撤销，可从 AutoJs6 插件页重新复制配置）")
    }
