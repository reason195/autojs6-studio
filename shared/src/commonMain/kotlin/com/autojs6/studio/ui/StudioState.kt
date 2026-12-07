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

enum class Pane { CODE, RUN, TEST, DIAG, DEVICE, AI, HELP }

enum class Overlay { NONE, PICKER, AUDIT, RECORDER, TEMPLATES, GUIDE }

/** Narrow-screen navigation: which of the three columns is visible. */
enum class MobileSheet { CANVAS, PALETTE, PANE, DEVICE }

/**
 * Central UI state holder. Owns the repository, the MCP bridge and the three tool controllers,
 * and exposes plain state the composables read. All long operations run on [scope].
 */
class StudioState(
    internal val platform: Platform,
    storage: com.autojs6.studio.model.ProjectStorage,
    engineFactory: HttpClientEngineFactory<*>,
    internal val engine: RunEngine
) {
    // Reused across import/export: constructing a Json format per call is measurable when
    // exporting a large project, and the compiler flags it.
    internal val prettyJson = Json { prettyPrint = true }
    internal val lenientJson = Json { ignoreUnknownKeys = true }

    val repo = ProjectRepo(storage)
    // M2: without a handler, any exception that escapes a launch {} (a device reply in an
    // unexpected shape, an engine bug) crashes the Android app. Log it and keep the UI alive.
    // Run/test state is not touched here: every run path resets it in its own finally, and
    // clearing it from an unrelated failure (a toast bubble, the recorder) re-enabled 运行
    // while a simulation was still going, so a second run could start alongside it.
    val scope = CoroutineScope(
        SupervisorJob() + Dispatchers.Main + kotlinx.coroutines.CoroutineExceptionHandler { _, e ->
            toast("内部错误：${e.message ?: e::class.simpleName}")
        }
    )

    // Timeouts are installed once here; McpClient overrides them per request via
    // HttpTimeoutCapability. Previously McpClient called http.config{} on every request, which
    // creates a NEW client (with its own connection pool) that was never closed — a leak that
    // grew with every MCP call.
    internal val http = HttpClient(engineFactory) {
        expectSuccess = false
        followRedirects = false
        install(io.ktor.client.plugins.HttpTimeout) {
            requestTimeoutMillis = 15_000
            connectTimeoutMillis = 8_000
            socketTimeoutMillis = 15_000
        }
    }
    val bridge = McpClient(http)
    val proxyPin = ProxyPinBridge(http, autojsClient = bridge)
    val mcpGateway: DualMcpGateway get() = proxyPin.gateway
    val llmClient = LlmClient(http)

    var devMode by mutableStateOf(false)
    var llmProvider by mutableStateOf(LlmProviderId.AUTO)
    var llmConfig by mutableStateOf(LlmConfig())
    /** 「拉取并选择模型」：每个通道拉回的模型清单（内存，不入工程文件）。 */
    var llmModelOptions by mutableStateOf<Map<LlmProviderId, List<LlmModelInfo>>>(emptyMap())
        internal set
    /** 正在拉取模型的通道（null = 没有进行中的拉取）。 */
    var llmModelsLoading by mutableStateOf<LlmProviderId?>(null)
        internal set
    /** 每个通道最近一次拉取失败的错误文案，界面红字显示。 */
    var llmModelsError by mutableStateOf<Map<LlmProviderId, String>>(emptyMap())
        internal set
    var mcpTransport by mutableStateOf(McpTransport.HTTP_JSONRPC)
    var proxyPinUrl by mutableStateOf("http://127.0.0.1:9127/mcp")
    var proxyPinToken by mutableStateOf("")
    var proxyPinDomainFilter by mutableStateOf("")
    var proxyPinTestStatus by mutableStateOf("")
    var proxyPinTestLevel by mutableStateOf("idle")
    var lastAutoJsStateReport by mutableStateOf<RedactionReport?>(null)
        internal set
    var lastAutoJsIsSynthetic by mutableStateOf(false)
        internal set
    var lastTrafficReport by mutableStateOf<RedactionReport?>(null)
        internal set
    var lastTrafficIsSynthetic by mutableStateOf(false)
        internal set
    var lastRefineOutput by mutableStateOf<LlmRefineOutput?>(null)
        internal set
    var lastRefineIsSynthetic by mutableStateOf(false)
        internal set

    /** 把「采集到的原始设备/控件数据」翻成小白能看懂的一句话。 */
    val autoJsPlainSummary: String
        get() {
            val o = lastAutoJsStateReport?.redactedPayload as? JsonObject ?: return ""
            fun str(k: String) = (o[k] as? JsonPrimitive)?.contentOrNull.orEmpty()
            val model = str("deviceModel")
            val pkg = str("currentPackage")
            val texts = (o["visibleActionTexts"] as? JsonArray)
                ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.orEmpty()
            val sb = StringBuilder()
            if (model.isNotBlank()) sb.append("手机：").append(model).append("；")
            if (pkg.isNotBlank()) sb.append("前台应用：").append(pkg).append("；")
            if (texts.isNotEmpty()) sb.append("现在屏幕上能点的：").append(texts.joinToString("、")).append("。")
            else sb.append("没识别到明显的可点按钮，先手动把目标页面打开再采集一次。")
            return sb.toString()
        }

    /** 把 AI 提炼结果翻成「照着做就行」的步骤，不暴露任何字段名。 */
    val refinePlainSummary: String
        get() {
            val out = lastRefineOutput ?: return ""
            if (out.refinedKeywords.isEmpty() && out.branchConditions.isEmpty()) return ""
            val wait = (out.recommendedBrowseWaitMs / 1000).coerceAtLeast(1)
            val sb = StringBuilder()
            if (out.refinedKeywords.isNotEmpty()) {
                sb.append("按顺序点：").append(out.refinedKeywords.joinToString(" → "))
                    .append("。每点一个等约 ").append(wait).append(" 秒再返回。")
            }
            if (out.branchConditions.isNotEmpty()) {
                sb.append("遇到这些情况就停手：")
                    .append(out.branchConditions.joinToString("；") { "${it.`when`} → ${it.action}" })
                    .append("。")
            }
            return sb.toString()
        }
    var aiBusy by mutableStateOf(false)
        internal set
    var aiStatusMsg by mutableStateOf("")
        internal set
    var pendingCloudPreview by mutableStateOf<String?>(null)
        internal set
    internal var pendingCloudGoal: String = ""

    // ---- 零代码大模型脚本生成与修复状态 ----
    var aiWorkflowPrompt by mutableStateOf("")
    var aiWorkflowMode by mutableStateOf(com.autojs6.studio.ai.AiGenMode.CREATE_FULL)
    var aiIncludeScreenContext by mutableStateOf(true)
    var aiIncludeTrafficContext by mutableStateOf(true)
    var aiWorkflowBusy by mutableStateOf(false)
        internal set
    var aiWorkflowStatus by mutableStateOf("")
        internal set
    var aiWorkflowPlan by mutableStateOf<com.autojs6.studio.ai.AiWorkflowPlan?>(null)
        internal set
    var pendingAiWorkflowPreview by mutableStateOf<String?>(null)
        internal set
    internal var pendingAiWorkflowRequest: com.autojs6.studio.ai.AiWorkflowRequest? = null

    // ---- AI Agent 自主控机探索 & 自动试跑修复闭环状态 ----
    var aiAgentRunning by mutableStateOf(false)
        internal set
    var aiAgentStatus by mutableStateOf("")
        internal set
    var aiAgentTraces by mutableStateOf<List<com.autojs6.studio.ai.AgentTraceEntry>>(emptyList())
        internal set
    var aiAgentMaxSteps by mutableStateOf(12)
    var aiAgentUseVision by mutableStateOf(true)
    var aiAgentPendingApproval by mutableStateOf<com.autojs6.studio.ai.AgentApprovalRequest?>(null)
        internal set
    var aiAgentLastTargetPkg by mutableStateOf("")
        internal set
    var aiAgentLastTargetApp by mutableStateOf("")
        internal set
    var aiAgentRepairLogs by mutableStateOf<List<String>>(emptyList())
        internal set
    var pendingAiAgentCloudConfirm by mutableStateOf<String?>(null)
        internal set
    internal var pendingAiAgentAction: String? = null
    internal var aiAgentJob: kotlinx.coroutines.Job? = null
    internal var aiAgentApprovalDeferred: kotlinx.coroutines.CompletableDeferred<Boolean>? = null

    // ---- ProxyPin 深度抓包增强状态（历史会话 / 全文搜索 / 单条详情 / 重放 / SSL 诊断）----
    var proxyPinHistories by mutableStateOf<List<ProxyPinHistorySession>>(emptyList())
        internal set
    var selectedProxyPinHistoryId by mutableStateOf<Long?>(null)
        internal set
    var proxyPinBodySearchQuery by mutableStateOf("")
    var selectedTrafficFlowId by mutableStateOf("")
        internal set
    var selectedTrafficDetailText by mutableStateOf("")
        internal set
    var selectedTrafficResponseKeys by mutableStateOf<List<String>>(emptyList())
        internal set
    var proxyPinSslDiagnosis by mutableStateOf("")
        internal set
    var proxyPinActionBusy by mutableStateOf(false)
        internal set
    var localMcpEndpoint by mutableStateOf<String?>(null)
        internal set
    var localMcpToken by mutableStateOf<String?>(null)
        internal set
    var localMcpEnabled by mutableStateOf(false)
        internal set
    var onToggleLocalMcp: ((Boolean) -> Unit)? = null
    /** R-2：从工程本身派生（已持久化），不再是只存在内存里的标记。 */
    val hasExternalMcpChanges: Boolean
        get() = repo.current.externalPatchPending
    var pendingExternalDeviceConfirm by mutableStateOf(false)
        internal set

    fun attachLocalMcpEndpoint(url: String?, token: String? = null) {
        localMcpEndpoint = url
        localMcpToken = token
        localMcpEnabled = url != null
    }

    fun toggleLocalMcp(enable: Boolean) {
        val cb = onToggleLocalMcp
        if (cb == null) {
            toast("当前平台不支持本地 MCP 服务端")
            return
        }
        cb(enable)
    }

    fun copyLocalMcpEndpoint() {
        val url = localMcpEndpoint ?: return
        val tok = localMcpToken.orEmpty()
        val payload = "{\"url\":\"$url\",\"headers\":{\"Authorization\":\"Bearer $tok\"}}"
        platform.copyToClipboard(payload)
        toast("已复制本地 MCP 地址与 Bearer 令牌")
    }

    fun applyExternalMcpProject(p: com.autojs6.studio.model.Project) {
        repo.snapshot("外部 MCP 补丁")
        // setProjectDirect 内部会 save()，标记随工程一起写盘
        repo.setProjectDirect(p.copy(externalPatchPending = true))
        refreshAll()
    }

    fun confirmAndRunOnDevice() {
        // 不用 setProjectDirect：它会重置作用域和选中状态，这里只需清标记并落盘
        repo.markExternalPatchConfirmed()
        commit()
        pendingExternalDeviceConfirm = false
        runOnDevice()
    }

    fun dismissExternalDeviceConfirm() {
        pendingExternalDeviceConfirm = false
    }

    var pane by mutableStateOf(Pane.CODE)
        internal set
    var overlay by mutableStateOf(Overlay.NONE)
        internal set
    var mobileSheet by mutableStateOf(MobileSheet.CANVAS)
    /** 递增即请求积木搜索框获得焦点（Ctrl+K）；PalettePanel 监听这个计数来 requestFocus。 */
    var paletteSearchTick by mutableStateOf(0)
    /** 真机页当前标签（连接 / 分步搭建 / 工具）——提升到 State 之后，「快速开始」首页
     *  才能把用户直接带到指定标签，而不是只能落在「连接」。 */
    var deviceTab by mutableStateOf("connect")
    /**
     * Beginner mode: hides advanced blocks and jargon, shows plain-language help. Off by default
     * (a fresh install opens the full mode); once the user switches in ⋯ the choice is remembered.
     */
    var beginnerMode by mutableStateOf(true)
    var showGuide by mutableStateOf(false)
    var showTemplatePicker by mutableStateOf(false)
    /** 「新建项目」确认：清空当前画布不可见地替换，误触代价高，先确认。 */
    var showNewProjectConfirm by mutableStateOf(false)
    val textFocusTracker = com.autojs6.studio.ui.fields.TextFocusTracker()


    var pickerState by mutableStateOf(PickerState())
        internal set
    var auditRows by mutableStateOf<List<AuditRow>>(emptyList())
        internal set
    var auditNote by mutableStateOf("")
        internal set
    var recorderState by mutableStateOf(RecorderState())
        internal set

    // run pane
    var simNodes by mutableStateOf<List<SimNode>>(emptyList())
        internal set
    var simView by mutableStateOf<SimStateView?>(null)
        internal set
    var simBubble by mutableStateOf<String?>(null)
        internal set
    var runLogs by mutableStateOf<List<LogEntry>>(emptyList())
        internal set
    var runStatus by mutableStateOf("未运行")
        internal set
    var runStatusLevel by mutableStateOf("idle")
        internal set
    var running by mutableStateOf(false)
        internal set
    var lastRun: RunResult? = null
        internal set
    var sendToDevice by mutableStateOf(false)

    var testResults by mutableStateOf<List<TestResult>>(emptyList())
        internal set
    var testsRunning by mutableStateOf(false)
        internal set
    var testSummary by mutableStateOf("")

    var deviceLog by mutableStateOf<List<LogEntry>>(emptyList())
        internal set
    var deviceInfo by mutableStateOf<DeviceInfo?>(null)
        internal set
    var deviceStatusText by mutableStateOf("真机：未连接")
        internal set
    var deviceStatusLevel by mutableStateOf("idle")
        internal set
    /** 「工具清单」按钮的输出：真机 MCP 实际暴露的工具名，用来回答"能不能调全部工具"。 */
    var deviceToolsText by mutableStateOf("")
        internal set
    var deviceToolNames by mutableStateOf<List<String>>(emptyList())
        internal set
    var deviceToolDescriptions by mutableStateOf<Map<String, String>>(emptyMap())
        internal set
    var deviceToolSchemas by mutableStateOf<Map<String, JsonObject>>(emptyMap())
        internal set
    /** 当前选中的工具来自哪个服务器：autojs（AutoJs6）或 proxypin（抓包）。 */
    var deviceToolServer by mutableStateOf("autojs")
        internal set
    /** ProxyPin 工具清单（来自 ProxyPin MCP tools/list）。 */
    var proxyPinToolNames by mutableStateOf<List<String>>(emptyList())
        internal set
    var proxyPinToolDescriptions by mutableStateOf<Map<String, String>>(emptyMap())
        internal set
    var proxyPinToolSchemas by mutableStateOf<Map<String, JsonObject>>(emptyMap())
        internal set
    /** ProxyPin 工具清单拉取失败的原因；为空表示上次拉取成功或还没拉过。 */
    var proxyPinToolsError by mutableStateOf("")
        internal set
    var deviceToolParamValues by mutableStateOf<Map<String, String>>(emptyMap())
    var deviceToolNameDraft by mutableStateOf("")
    var deviceToolArgsDraft by mutableStateOf("{}")
    var deviceToolRunning by mutableStateOf(false)
        internal set
    var deviceToolResult by mutableStateOf("")
        internal set
    /** 「工具模块」：保存的工具+参数，可复用/串成流程。 */
    var toolModules by mutableStateOf<List<ToolModule>>(emptyList())
        internal set
    var toolModuleSaveOpen by mutableStateOf(false)
        internal set
    var toolModuleNameDraft by mutableStateOf("")
        internal set
    var toolFlowRunning by mutableStateOf(false)
        internal set
    var toolFlowResult by mutableStateOf("")
        internal set

    // ---- 一键上手：从当前真机页面自动生成脚本，不需要用户输入任何命令/参数 ----
    var autoPkg by mutableStateOf("")
        internal set
    var autoPkgLabel by mutableStateOf("")
        internal set
    var autoCandidates by mutableStateOf<List<String>>(emptyList())
        internal set
    var autoSelected by mutableStateOf("")
        internal set
    var installedApps by mutableStateOf<List<Pair<String, String>>>(emptyList())
        internal set
    var appQuery by mutableStateOf("")
    var appsLoading by mutableStateOf(false)
        internal set
    /** 快捷控制条的执行状态；与分步搭建分离，避免一次手势锁住脚本生成流程。 */
    var quickControlBusy by mutableStateOf(false)
        internal set
    var quickControlStatus by mutableStateOf("准备就绪：连接设备后可读取前台应用并执行手势")
        internal set
    var quickControlForeground by mutableStateOf("")
        internal set
    /** 系统最近任务面板里读到的后台任务标题（应用名），供「切换 App」直接点选。 */
    var quickRecentTasks by mutableStateOf<List<String>>(emptyList())
        internal set
    /** 最近任务面板是否已在目标设备上打开；关闭后清空任务列表避免点到过期卡片。 */
    var quickRecentsOpen by mutableStateOf(false)
        internal set
    /**
     * 悬浮控制条开关。宿主（Android）注入 [onFloatingBarToggle] 后才有意义：
     * 悬浮条浮在别的 App 上面，才能在看着目标设备时继续按返回/滑动。
     */
    var floatingBarOn by mutableStateOf(false)
        internal set
    var floatingBarStatus by mutableStateOf("")
        internal set
    /**
     * 宿主机注入的回调。同步失败直接抛异常（缺权限、系统拒绝启动）；
     * 异步结果由宿主在服务创建成功/失败后调用 `markFloatingBarRunning` 回写。
     */
    var onFloatingBarToggle: ((Boolean) -> Unit)? = null
    var autoBusy by mutableStateOf(false)
        internal set
    var autoStatus by mutableStateOf("")
        internal set
    /** 一键流程的当前阶段（自检 / 识别 / 生成 / 试跑 / 完成 / 失败），用于步骤指示器与进度反馈。
     *  只随 one-click 链路更新；手动单步调用（只识别/仅生成）不清它。 */
    var autoStep by mutableStateOf("")
        internal set

    // ---- 交互式单步识别-生成（StepFlow）----
    /** 当前交互流程的入口列表（顺序即脚本步骤）：点识别节点 / 插模板动作。 */
    var stepEntries by mutableStateOf<List<StepEntry>>(emptyList())
        internal set
    /** 当前识别到的可点按钮（复用自动候选的 by/value 对）。 */
    var stepCandidates by mutableStateOf<List<Pair<String, String>>>(emptyList())
        internal set
    var stepTargetApp by mutableStateOf("")
        internal set
    var stepTargetPkg by mutableStateOf("")
        internal set
    /** 识别时前台包名与已选目标不一致：不覆盖目标，先让用户确认「切换 / 重新识别」。 */
    var stepTargetMismatchPkg by mutableStateOf("")
        internal set
    var stepTargetMismatchLabel by mutableStateOf("")
        internal set
    /** 丢弃已录步骤的二次确认，以及确认后待启动的目标 App。 */
    var stepDiscardConfirmOpen by mutableStateOf(false)
        internal set
    internal var stepPendingAppPkg by mutableStateOf("")
    internal var stepPendingAppLabel by mutableStateOf("")
    internal var stepDiscardConfirmForApp by mutableStateOf(false)
    /** 生成预览和覆盖确认；预览生成期间项目保持不变。 */
    var stepPreviewOpen by mutableStateOf(false)
        internal set
    var stepReplaceConfirmOpen by mutableStateOf(false)
        internal set
    var stepPreviewSummary by mutableStateOf("")
        internal set
    /** 完整脚本（含运行时库），保存/复制都以它为准。 */
    var stepPreviewCode by mutableStateOf("")
        internal set
    /** 只含用户步骤的流程代码，预览默认展示这一段。 */
    var stepPreviewFlowCode by mutableStateOf("")
        internal set
    /** 运行时库源码；预览里折叠成一行，展开才显示。 */
    var stepPreviewRuntimeCode by mutableStateOf("")
        internal set
    var stepPreviewRuntimeLines by mutableStateOf(0)
        internal set
    /** 生成前校验失败等必须让用户看到的错误（弹窗展示，不依赖当前滚动位置）。 */
    var stepErrorDialog by mutableStateOf("")
        internal set
    internal var stepPreviewProject: Project? = null
    var stepBusy by mutableStateOf(false)
        internal set
    var stepWizardStage by mutableStateOf(0)
        internal set
    /** 分步搭建全屏页：隐藏 TopBar/标签栏/画布，只保留悬浮退出按钮和固定头尾。 */
    var stepFullscreen by mutableStateOf(false)
        internal set
    var stepWaitInProgress by mutableStateOf(false)
        internal set
    var stepWaitAttempt by mutableStateOf(0)
        internal set
    var stepWaitMaxAttempts by mutableStateOf(6)
        internal set
    var stepWaitNeedsRetry by mutableStateOf(false)
        internal set
    internal var stepLastClickedSelector: Pair<String, String>? = null
    var stepStatus by mutableStateOf("")
        internal set
    /** 「插入等待」模板的秒数输入：点「等待 N 秒」时先弹输入框填秒数，再插入。 */
    var stepWaitSeconds by mutableStateOf(3)
        internal set
    /** 是否正在等用户输入「等待」秒数（弹窗可见性）。 */
    var stepWaitDialogOpen by mutableStateOf(false)
        internal set
    /** 「插入积木」：积木库选择弹窗是否打开。 */
    var stepBlockPickerOpen by mutableStateOf(false)
        internal set
    /** 审查页定点插入位置：非空时把新插入的动作/积木/模块插在 stepEntries[idx] 之后，null 则追加到末尾。 */
    var stepInsertAfterIndex by mutableStateOf<Int?>(null)
        internal set
    /** 抓取到的界面树（layouts）文本，供排查/给 AI 用。 */
    var stepLayoutsText by mutableStateOf("")
        internal set
    /** 解析成可点击列表的界面节点（text/desc/id/bounds），点一行 = 真机点击 + 记一步。 */
    var stepLayoutNodes by mutableStateOf<List<LayoutNode>>(emptyList())
        internal set
    /** 全量布局范围节点（含无文案容器），用于「布局范围分析」一格一格叠加绘制。 */
    var stepAllBoundsNodes by mutableStateOf<List<LayoutNode>>(emptyList())
        internal set
    /** 识别页面时同步抓取的真机截屏（Base64 JPEG），作为布局范围分析底图。 */
    var stepScreenshotBase64 by mutableStateOf<String?>(null)
        internal set
    var stepScreenWidth by mutableStateOf(1080)
        internal set
    var stepScreenHeight by mutableStateOf(2376)
        internal set
    /** 6.8.1 新增：分步布局范围调用 ui_explain_selector 后的真机诊断说明。 */
    var stepExplainResult by mutableStateOf("")
        internal set
    /** 6.8.1 新增：控件拾取器独立的真机选择器诊断说明与状态（避免与分步搭建串味）。 */
    var pickerExplainResult by mutableStateOf("")
        internal set
    var pickerExplainBusy by mutableStateOf(false)
        internal set
    /** 6.8.1 新增：阶段 2/3 YOLO 视觉辅助检测状态。 */
    var stepYoloBusy by mutableStateOf(false)
        internal set
    var stepYoloModelDir by mutableStateOf("models/yolo11n")
        internal set
    /** 6.8.1 新增：连接页一键开启无障碍的进行中状态。 */
    var accessibilityFixBusy by mutableStateOf(false)
        internal set
    /** 设备端工作区脚本浏览器状态（files_list / script_catalog / files_read / files_write / script_run_file）。 */
    var deviceScriptsDialogOpen by mutableStateOf(false)
        internal set
    var deviceScriptsLoading by mutableStateOf(false)
        internal set
    var deviceScripts by mutableStateOf<List<com.autojs6.studio.bridge.DeviceScriptEntry>>(emptyList())
        internal set
    var deviceScriptsStatus by mutableStateOf("")
        internal set
    var devicePushPath by mutableStateOf("")
        internal set
    /** 离线文档 MCP Resource (`autojs6://docs/{+path}`) 检索与阅读状态。 */
    var deviceDocsQuery by mutableStateOf("uiSelectorType")
        internal set
    var deviceDocsLoading by mutableStateOf(false)
        internal set
    var deviceDocsList by mutableStateOf<List<com.autojs6.studio.bridge.McpResourceItem>>(emptyList())
        internal set
    var deviceDocContent by mutableStateOf("")
        internal set
    var deviceDocStatus by mutableStateOf("")
        internal set
    /** 从 ProxyPin 抓包筛出的「当前页面深链」候选；点一个会作为「打开深链」积木插入脚本。 */
    var stepDeepLinks by mutableStateOf<List<String>>(emptyList())
        internal set
    /** 深链抓取的状态提示（只在「① 目标 App」卡显示，不再混进「② 识别当前页节点」）。 */
    var stepDeepLinkStatus by mutableStateOf("")
        internal set
    var stepDeepLinkBusy by mutableStateOf(false)
        internal set
    /** ProxyPin 自动解析结果：不用用户手输域名/接口。 */
    var trafficDomains by mutableStateOf<List<String>>(emptyList())
        internal set
    var trafficEndpoints by mutableStateOf<List<String>>(emptyList())
        internal set
    var trafficFlows by mutableStateOf<List<TrafficFlow>>(emptyList())
        internal set
    /** 从抓包请求体里拆出来的参数（键 → 值），自动填好，用户只改需要的值。 */
    var trafficParamValues by mutableStateOf<Map<String, String>>(emptyMap())
        internal set
    /** 拆参数时的原始值，用来判断哪些字段被用户改过；未改字段保留原始 JSON 类型。 */
    internal var trafficParamOriginal: Map<String, String> = emptyMap()
    internal var trafficPayloadRaw: String = "{}"
    var trafficStatus by mutableStateOf("")
        internal set
    /** 上次识别到的候选（by/value），生成时直接复用，不需要再把 App 切到前台。 */
    internal var autoCands: List<AutoCand> = emptyList()
    var bridgeUrl by mutableStateOf("")
        internal set
    var bridgeToken by mutableStateOf("")
        internal set
    var rememberToken by mutableStateOf(false)

    var issues by mutableStateOf<List<Issue>>(emptyList())
        internal set

    var codeMarkers by mutableStateOf<List<CodeLine>>(emptyList())
        internal set
    var cleanCodeInfo by mutableStateOf("")
        internal set

    var statusHint by mutableStateOf("")
    val toastText = mutableStateOf<String?>(null)

    internal var diagJob: Job? = null
    internal var bubbleJob: Job? = null

    internal var disposed = false

    /**
     * Releases the coroutine scope and the HTTP client.
     *
     * Both outlive individual screens: the scope drives the run/test jobs and UI intents,
     * jobs, and the client owns the connection pool. Without this, closing a desktop window or
     * leaving the Android activity left the poller firing and sockets open until GC.
     * Safe to call more than once.
     */
    fun dispose() {
        if (disposed) return
        disposed = true
        diagJob?.cancel()
        bubbleJob?.cancel()
        runControl?.cancel()
        testControl?.cancel()
        scope.cancel()
        runCatching { http.close() }
    }

    /** Stop switches for the simulation / test run in flight (null when idle). */
    internal var runControl: RunControl? = null
    internal var testControl: RunControl? = null

    internal val picker = PickerController(bridge) { pickerState = it }
    internal val audit = AuditController(bridge) { rows, note -> auditRows = rows; auditNote = note }
    internal val recorder = RecorderController(bridge) {
        recorderState = it
        if (it.status == com.autojs6.studio.recorder.RecorderStatus.ERROR && it.note.isNotEmpty()) {
            deviceStatusLevel = "err"
        }
    }


    // ---- lifecycle ----------------------------------------------------------
    fun init() {
        // A stored project that cannot be parsed must not disappear silently: the sample project
        // would then be saved over the user's file on the next edit. `load()` returns a message
        // when that happened (and keeps a backup when the host supports it).
        val loadWarning = repo.load()
        val savedBridge = readSavedBridgeConfig()
        rememberToken = platform.readTextFile(rememberMarkerPath()) != "0"
        if (rememberToken) loadRememberedTokens()

        val defaultUrl = com.autojs6.studio.config.AppConfig.defaultUrl
        val projectUrl = repo.current.bridge.url
        val savedUrl = savedBridge?.first?.takeIf { it.isNotBlank() }
        bridgeUrl = when {
            savedUrl != null -> savedUrl
            projectUrl.isNotBlank() && projectUrl != defaultUrl -> projectUrl
            // 兼容旧版本：若尚未有独立桥接配置文件且仅记住了一台设备令牌，优先恢复该设备地址
            rememberToken && bridge.authMap().size == 1 -> bridge.authMap().keys.first()
            else -> projectUrl.ifBlank { defaultUrl }
        }
        if (bridgeUrl.isNotBlank() && repo.current.bridge.url != bridgeUrl) {
            repo.updateBridgeUrl(bridgeUrl)
        }
        savedBridge?.second?.forEach { (u, n) ->
            if (u.isNotBlank() && repo.current.bridge.devices.none { normUrl(it.url) == normUrl(u) }) {
                repo.saveDevice(u, n)
            }
        }
        // 预置设备（AutoJs6 + ProxyPin）：以 URL 去重合并进列表，缺哪台补哪台——
        // 首次安装开箱即用，老用户升级后也已补齐全套，不覆盖用户已保存的设备。
        com.autojs6.studio.config.AppConfig.devices.forEach { d ->
            if (repo.current.bridge.devices.none { normUrl(it.url) == normUrl(d.url) }) {
                repo.saveDevice(d.url, d.name)
            }
        }
        com.autojs6.studio.config.AppConfig.proxyPinDevices.forEach { d ->
            if (repo.current.bridge.proxyPinDevices.none { normUrl(it.url) == normUrl(d.url) }) {
                repo.saveProxyPinDevice(d.url, d.name)
            }
        }
        // 预置令牌：只补「还没有令牌的预置地址」，不覆盖用户自己设置的令牌。
        com.autojs6.studio.config.AppConfig.defaultTokens.forEach { (u, t) ->
            if (t.isNotEmpty() && bridge.authMap()[normUrl(u)].isNullOrEmpty()) {
                bridge.setAuthFor(u, t)
            }
        }
        persistTokens()
        bridge.setUrl(bridgeUrl)
        bridgeToken = bridge.authMap()[normUrl(bridgeUrl)]?.removePrefix("Bearer ").orEmpty()
        loadAiConfig()

        // 占位地址修正：旧版默认/示例地址（AutoJs6 的 192.168.1.100、ProxyPin 的未配置默认）
        // 只是安装占位，不是用户主动选的真机。检测到占位时切到第一台预置真实设备，开箱即用。
        val autoPlaceholderHost = "192.168.1.100"
        val currentHost = bridgeUrl.removePrefix("http://").removePrefix("https://").substringBefore(":")
        if (currentHost == autoPlaceholderHost) {
            com.autojs6.studio.config.AppConfig.devices.firstOrNull()?.let { first ->
                bridgeUrl = first.url
                repo.updateBridgeUrl(first.url)
                bridge.setUrl(first.url)
            }
        }
        val proxyDefault = "http://127.0.0.1:9127/mcp"
        val proxyIsDefault = proxyPinUrl.isBlank() || normUrl(proxyPinUrl) == normUrl(proxyDefault)
        val hasRealProxy = repo.current.bridge.proxyPinDevices.any {
            !it.url.contains("127.0.0.1") && !it.url.contains("192.168.1.100")
        }
        if (proxyIsDefault && hasRealProxy) {
            com.autojs6.studio.config.AppConfig.proxyPinDevices.firstOrNull()?.let { first ->
                proxyPinUrl = first.url
                proxyPinToken = proxyPinTokenFor(first.url)
                persistAiConfig()
                // 预置令牌原本只写进 tokens.v1，AI 令牌文件没有它；这里补写一次，重启后仍能直接拉包
                persistAiTokens()
            }
        }
        bridgeToken = bridge.authMap()[normUrl(bridgeUrl)]?.removePrefix("Bearer ").orEmpty()
        persistBridgeConfig()

        // A first run should not land on an empty canvas with no explanation.
        val seenGuide = platform.readTextFile(GUIDE_MARKER) == "1"
        // 直接显示完整模式：默认不再进入简单模式（老用户仍可在「更多」里手动切换）
        beginnerMode = platform.readTextFile(BEGINNER_MARKER) == "1"
        restoreUiState()
        if (!seenGuide) {
            if (repo.current.root.children["body"].isNullOrEmpty() && repo.current.modules.isEmpty()) {
                repo.setProjectDirect(com.autojs6.studio.model.Samples.emptyProject())
            }
            // 一键上手：首次打开直接停在「快速开始」整页入口（第一次跑 / 空项目时都先看到它），
            // 而不是旧的 5 步弹窗——一个屏幕讲清三条路，点一下就能开始。
            overlay = Overlay.GUIDE
        }

        // 界面状态（当前页签 / 面板）随变化自动落盘：退出到桌面再回来，仍停在退出前的位置。
        scope.launch {
            androidx.compose.runtime.snapshotFlow { pane to mobileSheet }.collect { persistUiState() }
        }

        refreshCode()
        recomputeDiag()
        loadWarning?.let {
            statusHint = it
            toast(it)
        }

        // 打开即探活：顶栏状态、工具清单都直接可用，不用先跑一趟「连接」页点按钮。
        // 只在有真实桥接地址时做，避免首次安装拿占位地址空转。
        if (bridgeUrl.isNotBlank()) connectDevice()
        // ProxyPin 同样自动探活：抓包工具和 AutoJs6 工具并列在「工具」页，不该一个自动一个手动。
        if (proxyPinUrl.isNotBlank()) testProxyPinConnection()
        platform.setWindowTitle("AutoJs6 Studio · ${repo.current.name}")
    }

    internal companion object {
        const val GUIDE_MARKER = "a6studio.guide.seen"
        const val BEGINNER_MARKER = "a6studio.beginner.mode"
        const val BRIDGE_CONFIG_PATH = "a6studio.bridge.v1"
        const val AI_CONFIG_PATH = "a6studio.ai.v1"
        const val AI_TOKENS_PATH = "a6studio.tokens.ai.v1"
        const val UI_STATE_PATH = "a6studio.ui.v1"
    }

    /**
     * 恢复退出前的界面位置：当前主面板页签 + 手机端是「画布」还是「面板」。
     * 文件格式 `{"pane":"run","sheet":"pane"}`；解析失败或字段无效时静默回到默认页。
     */
    internal fun restoreUiState() {
        val raw = platform.readTextFile(UI_STATE_PATH) ?: return
        runCatching {
            val obj = Json.parseToJsonElement(raw) as? JsonObject ?: return
            (obj["pane"] as? JsonPrimitive)?.contentOrNull?.let { p ->
                Pane.entries.firstOrNull { it.name == p }?.let { showPane(it) }
            }
            (obj["sheet"] as? JsonPrimitive)?.contentOrNull?.let { s ->
                MobileSheet.entries.firstOrNull { it.name == s }?.let { mobileSheet = it }
            }
        }
        // 新手模式只显示 运行 / 检查问题 / 帮助：恢复到的页签若被隐藏则回落。
        if (beginnerMode && pane !in listOf(Pane.RUN, Pane.DIAG, Pane.HELP)) pane = Pane.RUN
    }

    internal fun persistUiState() {
        val obj = buildJsonObject {
            put("pane", pane.name)
            put("sheet", mobileSheet.name)
        }
        platform.writeTextFile(UI_STATE_PATH, obj.toString())
    }

    fun dismissGuide() {
        showGuide = false
        if (overlay == Overlay.GUIDE) overlay = Overlay.NONE
        platform.writeTextFile(GUIDE_MARKER, "1")
    }

    /** Closes the [Overlay.GUIDE] QuickStart home and opens one of its three paths. */
    fun openFromQuickStart(openPath: () -> Unit) {
        dismissGuide()
        openPath()
    }

    /** 随时把「快速开始」整页入口重新打开出来（更多菜单 → 快速开始）。 */
    fun openQuickStart() {
        showGuide = false
        overlay = Overlay.GUIDE
    }

    fun changeBeginnerMode(on: Boolean) {
        beginnerMode = on
        platform.writeTextFile(BEGINNER_MARKER, if (on) "1" else "0")
        // Beginner mode hides the advanced panes; never leave the user stuck on a hidden one.
        // The beginner tab row is 运行 / 检查问题 / 帮助, so CODE is hidden too.
        if (on && pane !in listOf(Pane.RUN, Pane.DIAG, Pane.HELP)) showPane(Pane.RUN)
    }

    /** 顶栏真机状态点击入口：直达连接页，不改模式、不改工作区状态。 */
    fun openDeviceConnection() {
        pane = Pane.DEVICE
        deviceTab = "connect"
        mobileSheet = MobileSheet.DEVICE
    }

    /** 进入分步搭建前校验阶段：若无已录步骤且停留在空审查页或空会话，自动归位到阶段 0（目标 App），避免一打开就落在「⑤ 审查生成」。 */
    private fun normalizeStepStageOnEnter() {
        val noData = stepEntries.isEmpty() && stepAllBoundsNodes.isEmpty() && stepLayoutNodes.isEmpty()
        if (noData || (stepWizardStage == 4 && stepEntries.isEmpty())) {
            stepWizardStage = if (stepAllBoundsNodes.isNotEmpty() || stepLayoutNodes.isNotEmpty()) 2 else 0
            if (stepStatus.startsWith("已跳过可选阶段")) stepStatus = ""
        }
    }

    /** 快速开始 → 真机入口：已连接直接进「分步搭建」，未连接才落到连接页。
     *  手机端落在「引导生成」独立分栏（PANE 分栏已不含真机页签）；宽屏落在右侧真机面板。 */
    fun openDeviceGuide() {
        if (beginnerMode) changeBeginnerMode(false)
        pane = Pane.DEVICE
        // 首页按钮在已连接时写的是「开始引导生成」，落到连接页会让用户以为没生效。
        deviceTab = if (deviceInfo != null || deviceStatusLevel == "ok") "guide" else "connect"
        // 手机端：直接切「引导生成」分栏（DevicePane），不再走「面板」分栏——
        // 「面板」页签里没有真机项，pane 停在 DEVICE 会让内容与页签脱节（旧残留）。
        mobileSheet = MobileSheet.DEVICE
        if (deviceTab == "guide") normalizeStepStageOnEnter()
        // 已连接时直接进入全屏搭建；未连接仍先落到连接页，连上后再点「分步搭建」进入。
        stepFullscreen = deviceTab == "guide"
    }

    /** 进入分步搭建全屏页：隐藏应用导航，只保留搭建流程。 */
    fun enterStepFullscreen() {
        if (beginnerMode) changeBeginnerMode(false)
        pane = Pane.DEVICE
        mobileSheet = MobileSheet.DEVICE
        deviceTab = "guide"
        normalizeStepStageOnEnter()
        stepFullscreen = true
    }

    /** 退出全屏，回到真机子标签（仍保持当前子标签，方便嵌入浏览或切到连接/工具）。 */
    fun exitStepFullscreen() {
        stepFullscreen = false
    }

    fun openTemplates() { showTemplatePicker = true }

    fun closeTemplates() { showTemplatePicker = false }

    /** Loads a ready-made script and tells the user what to do next. */
    fun applyTemplate(template: com.autojs6.studio.model.Template) {
        repo.snapshot("选择模板")
        repo.setProjectDirect(template.build())
        showTemplatePicker = false
        refreshAll()
        showPane(Pane.RUN)
        toast("已载入「${template.title}」，点「▶ 运行」看看效果")
    }

    fun toast(msg: String) {
        toastText.value = msg
        // 警告/失败类消息（凭据拦截、保存失败、导入失败等）给更长的阅读时间；
        // 普通提示保持 1.8 秒不拖沓。
        val important = msg.contains("拦截") || msg.contains("失败") || msg.contains("错误") ||
            msg.contains("拒绝") || msg.contains("禁止") || msg.contains("没有找到") ||
            msg.contains("空的") || msg.contains("请先") || msg.contains("不能") ||
            msg.contains("不可撤销")
        val duration = if (important) 3500L else 1800L
        toastJob?.cancel()
        toastJob = scope.launch {
            delay(duration)
            if (toastText.value == msg) toastText.value = null
        }
    }

    fun showPane(pane: Pane) {
        // 离开真机页时一并退出分步搭建全屏，避免全屏页盖住用户主动切到的面板。
        if (pane != Pane.DEVICE) stepFullscreen = false
        this.pane = pane
        if (pane == Pane.DIAG) recomputeDiag()
    }

    fun setHint(text: String) { statusHint = text }

    fun clearRunLogs() { runLogs = emptyList() }

    fun clearDeviceLog() { deviceLog = emptyList() }

    fun clearActiveRunLogs() {
        if (sendToDevice) deviceLog = emptyList() else runLogs = emptyList()
    }

    // ---- code / diagnostics -------------------------------------------------
    fun refreshCode() {
        val marked = CodeGen.code(repo.current, markers = true)
        codeMarkers = marked.split('\n').map { line ->
            val m = Regex("""^[ \t]*//@([A-Za-z0-9_]+)$""").find(line)
            if (m != null) CodeLine("", m.groupValues[1], true) else CodeLine(line, null, false)
        }
        val clean = CodeGen.code(repo.current, markers = false)
        cleanCodeInfo = "${clean.split('\n').size} 行 · ${clean.toByteArray().size} B"
    }

    fun recomputeDiag() {
        diagJob?.cancel()
        diagJob = scope.launch {
            delay(200)
            issues = Diagnose.scan(repo.current, deviceInfo) + Diagnose.fromRun(lastRun)
        }
    }

    fun commit() {
        refreshCode()
        recomputeDiag()
        repo.save()
        reportSaveFailure()
    }

    /** Shown once per distinct failure: commits happen on every keystroke. */
    internal var lastSaveFailShown: String? = null

    internal fun reportSaveFailure() {
        val err = repo.lastSaveError
        if (err == null) {
            lastSaveFailShown = null
            return
        }
        if (err != lastSaveFailShown) {
            lastSaveFailShown = err
            toast("保存失败：$err（改动还在，修好后可再点保存）")
        }
    }

    // ---- editor intents ------------------------------------------------------
    fun addBlock(type: String) {
        val def = com.autojs6.studio.catalog.Catalog.byType(type) ?: return
        repo.addBlock(type)
        commit()
        toast("已添加：${com.autojs6.studio.catalog.Catalog.cleanName(def)}")
    }

    /** Drag from the palette onto the canvas. Shared by both panels so they see one gesture. */
    val paletteDrag = com.autojs6.studio.ui.canvas.PaletteDragState()

    /** Inserts a block where it was dropped (one undo step, selected afterwards). */
    fun dropBlock(type: String, target: com.autojs6.studio.ui.canvas.DropTarget) {
        val def = com.autojs6.studio.catalog.Catalog.byType(type) ?: return
        repo.addBlock(type, parentId = target.parentId, slot = target.slot, index = target.index)
        commit()
        toast("已放入：${com.autojs6.studio.catalog.Catalog.cleanName(def)}")
    }

    fun removeSelected() {
        val id = repo.selectedId ?: return
        repo.removeBlock(id)
        commit()
    }

    fun undo() {
        val label = repo.undo()
        if (label != null) {
            commit()
            toast("撤销：$label")
        } else toast("没有可撤销的操作")
    }

    // ---- 从原分组文件迁入的状态字段（含后备字段/委托，不能声明为扩展属性） ----
    internal var stepPendingWaitAction: TemplateActionDef? = null
    internal var deviceToolParamHistory = mutableMapOf<String, MutableList<String>>()
    var mcpImportText by mutableStateOf("")
    var proxyPinImportText by mutableStateOf("")
    internal var pickerJob: Job? = null
    internal var auditJob: Job? = null
    internal var connectJob: Job? = null
    internal var connectSeq: Long = 0L
    internal var toastJob: Job? = null
    internal var explainJob: Job? = null
    internal var deviceScriptsJob: Job? = null
    internal var deviceDocsIndexJob: Job? = null
    internal var deviceDocReadJob: Job? = null
    /** 单步助手（识别/点击/深链/OCR/布局/YOLO）的当前任务与代次；关闭面板时必须取消。 */
    internal var stepperJob: Job? = null
    internal var stepperToken: Long = 0L
    internal val effectiveMcpTransport: McpTransport
        get() = if (!devMode && mcpTransport == McpTransport.LOCAL_BRIDGE) {
            McpTransport.HTTP_JSONRPC
        } else mcpTransport
    val auditController: AuditController get() = audit
    val recorderController: RecorderController get() = recorder
    val platformRef: Platform get() = platform
}

/** 取消在途单步助手任务并安全复位状态锁（递增代次，阻止旧协程 finally 误解新任务锁）。 */
internal fun StudioState.cancelStepper() {
    stepperToken++
    stepperJob?.cancel()
    stepperJob = null
    stepBusy = false
    stepYoloBusy = false
    stepWaitInProgress = false
}

/** 单步助手的协程统一出入口：新任务先取消上一个，保证关闭面板能真正停手且旧任务 finally 不踩踏新任务锁。 */
internal fun StudioState.launchStepper(block: suspend kotlinx.coroutines.CoroutineScope.() -> Unit) {
    stepperToken++
    stepperJob?.cancel()
    stepperJob = scope.launch(block = block)
}

/** 协程安全的 runCatching：始终透传 CancellationException，避免取消失效或旧任务写回脏状态。 */
internal inline fun <T> runSuspendCatching(block: () -> T): Result<T> = try {
    Result.success(block())
} catch (e: kotlinx.coroutines.CancellationException) {
    throw e
} catch (e: Throwable) {
    Result.failure(e)
}