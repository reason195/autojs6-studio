package com.autojs6.studio.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.autojs6.studio.ai.LlmClient
import com.autojs6.studio.ai.LlmConfig
import com.autojs6.studio.ai.LlmModelInfo
import com.autojs6.studio.ai.LlmProviderId
import com.autojs6.studio.audit.AuditController
import com.autojs6.studio.audit.AuditRow
import com.autojs6.studio.bridge.DeviceInfo
import com.autojs6.studio.bridge.DualMcpGateway
import com.autojs6.studio.bridge.McpClient
import com.autojs6.studio.bridge.ProxyPinBridge
import com.autojs6.studio.security.RedactionReport
import com.autojs6.studio.catalog.CodeGen
import com.autojs6.studio.diagnose.Diagnose
import com.autojs6.studio.diagnose.Issue
import com.autojs6.studio.model.Project
import com.autojs6.studio.store.ProjectRepo
import com.autojs6.studio.picker.PickerController
import com.autojs6.studio.picker.PickerState
import com.autojs6.studio.platform.Platform
import com.autojs6.studio.recorder.RecorderController
import com.autojs6.studio.recorder.RecorderState
import com.autojs6.studio.runtime.LogEntry
import com.autojs6.studio.runtime.RunResult
import com.autojs6.studio.step.StepEntry
import com.autojs6.studio.step.TemplateActionDef
import com.autojs6.studio.platform.nowMillis
import io.ktor.client.HttpClient
import io.ktor.client.engine.HttpClientEngineFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.cancel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

enum class Pane { CODE, RUN, DIAG, DEVICE, AI, HELP }

enum class Overlay { NONE, PICKER, AUDIT, RECORDER, GUIDE }

/** Narrow-screen navigation: which main area is visible. */
enum class MobileSheet { CANVAS, PALETTE, PANE, DEVICE, STEP }

/**
 * Central UI state holder. Owns the repository, the MCP bridge and the three tool controllers,
 * and exposes plain state the composables read. All long operations run on [scope].
 */
class StudioState(
    internal val platform: Platform,
    storage: com.autojs6.studio.model.ProjectStorage,
    engineFactory: HttpClientEngineFactory<*>
) {
    // Reused across import/export: constructing a Json format per call is measurable when
    // exporting a large project, and the compiler flags it.
    internal val prettyJson = Json { prettyPrint = true }
    internal val lenientJson = Json { ignoreUnknownKeys = true }

    val repo = ProjectRepo(storage).also { r ->
        r.onToast = { msg -> toast(msg) }
    }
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
    /** 「测试连通」进行中标记与最近一次实测结果文案。 */
    var llmTestBusy by mutableStateOf(false)
        internal set
    var llmTestStatus by mutableStateOf("")
        internal set
    /** AI·抓包面板当前激活子页（"ai" / "traffic"），供「AI 修复」精准切换。 */
    var aiPaneSubTab by mutableStateOf("ai")
    var proxyPinUrl by mutableStateOf("http://127.0.0.1:9127/mcp")
    var proxyPinToken by mutableStateOf("")
    var proxyPinDomainFilter by mutableStateOf("")
    var proxyPinTestStatus by mutableStateOf("")
    var proxyPinTestLevel by mutableStateOf("idle")
    var lastTrafficReport by mutableStateOf<RedactionReport?>(null)
        internal set
    var aiBusy by mutableStateOf(false)
        internal set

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
    var aiWorkflowPlanMode by mutableStateOf(com.autojs6.studio.ai.AiGenMode.CREATE_FULL)
        internal set
    internal var aiLastFixErrorLog: String = ""
    var pendingAiWorkflowPreview by mutableStateOf<String?>(null)
        internal set
    internal var pendingAiWorkflowRequest: com.autojs6.studio.ai.AiWorkflowRequest? = null
    internal var pendingAiWorkflowConfig: com.autojs6.studio.ai.LlmConfig? = null
    internal var pendingAiWorkflowProvider: LlmProviderId? = null
    internal var aiWorkflowJob: kotlinx.coroutines.Job? = null // 见 launchAiWorkflow：切换项目时取消
    internal var aiWorkflowSessionEntryId: String? = null
    /** P1 内联副驾：当前选中的意图 / 待确认的云端请求 / 已校验补丁预览 / 最近一次会话记录 ID。 */
    var aiInlineAction by mutableStateOf(com.autojs6.studio.ai.InlineCopilotAction.EXPLAIN)
    var aiInlineBusy by mutableStateOf(false)
        internal set
    var aiInlineStatus by mutableStateOf("")
        internal set
    /** 内联副驾最近一次外发摘要：模型目标 + 将发送的数据 + 脱敏状态（本地 Provider 也展示）。 */
    var aiInlineOutboundSummary by mutableStateOf("")
        internal set
    var aiInlinePreview by mutableStateOf<com.autojs6.studio.ai.InlinePatchPreview?>(null)
        internal set
    internal var pendingAiInlineRequest: com.autojs6.studio.ai.InlineCopilotRequest? = null
    /** 云端外发确认时的配置快照：确认后仍按预览时的通道/地址发送，避免中途改配置绕过预览。 */
    internal var pendingAiInlineConfig: com.autojs6.studio.ai.LlmConfig? = null
    internal var pendingAiInlineBaseProject: Project? = null
    var pendingAiInlineCloudPreview by mutableStateOf<String?>(null)
        internal set
    internal var aiInlineSessionEntryId: String? = null
    /** 当前内联预览/待确认请求对应的积木 ID（防止切换选中后张冠李戴）。 */
    var aiInlineTargetBlockId by mutableStateOf("")
        internal set
    internal var aiInlineJob: kotlinx.coroutines.Job? = null

    /** P2 诊断多方案审阅：关联积木、云端外发确认、候选方案与最近应用方案 ID。 */
    var aiDiagIssue by mutableStateOf<com.autojs6.studio.diagnose.Issue?>(null)
    var aiDiagTarget by mutableStateOf<com.autojs6.studio.ai.DiagnosisTarget?>(null)
    var aiDiagReview by mutableStateOf<com.autojs6.studio.ai.AiDiagnosisReview?>(null)
    var aiDiagBusy by mutableStateOf(false)
        internal set
    var aiDiagStatus by mutableStateOf("")
        internal set
    var aiDiagAppliedCandidateId by mutableStateOf("")
        internal set
    internal var pendingAiDiagIssue: com.autojs6.studio.diagnose.Issue? = null
    internal var pendingAiDiagTarget: com.autojs6.studio.ai.DiagnosisTarget? = null
    internal var pendingAiDiagConfig: com.autojs6.studio.ai.LlmConfig? = null
    internal var pendingAiDiagProvider: LlmProviderId? = null
    internal var pendingAiDiagBaseProject: Project? = null
    internal var pendingAiDiagLogs: List<String> = emptyList()
    internal var pendingAiDiagBundle: com.autojs6.studio.ai.DiagnosisPromptBundle? = null
    internal var pendingAiDiagOutbound: String = ""
    internal var aiDiagToken: Long = 0L
    internal var aiDiagAppliedProject: Project? = null
    var pendingAiDiagCloudPreview by mutableStateOf<String?>(null)
        internal set
    internal var aiDiagSessionEntryId: String? = null
    internal var aiDiagJob: kotlinx.coroutines.Job? = null

    /** P3 AI 测试工程师：草案、校验、本地执行报告与覆盖映射。 */
    var aiTestRequirement by mutableStateOf("")
    var aiTestBusy by mutableStateOf(false)
        internal set
    var aiTestStatus by mutableStateOf("")
        internal set
    var aiTestDraft by mutableStateOf<com.autojs6.studio.ai.AiTestDraftPreview?>(null)
        internal set
    var aiTestRunResult by mutableStateOf<com.autojs6.studio.ai.TestSuiteRunResult?>(null)
        internal set
    /** 执行报告对应的工程快照：工程被改过时提示结果已过期，避免误导。 */
    internal var aiTestExecutedProject: Project? = null
    var pendingAiTestCloudPreview by mutableStateOf<String?>(null)
        internal set
    internal var pendingAiTestRequirement: String? = null
    internal var pendingAiTestConfig: com.autojs6.studio.ai.LlmConfig? = null
    internal var pendingAiTestProvider: LlmProviderId? = null
    internal var pendingAiTestBaseProject: Project? = null
    internal var pendingAiTestBundle: com.autojs6.studio.ai.TestPromptBundle? = null
    internal var pendingAiTestOutbound: String = ""
    internal var aiTestSessionEntryId: String? = null
    internal var aiTestJob: kotlinx.coroutines.Job? = null

    /** P4 可选 AI 会话与来源记录（本机文件，默认不存原始密钥/完整敏感上下文）。 */
    var aiSessionLogEnabled by mutableStateOf(true)
    var aiSessionEntries by mutableStateOf<List<com.autojs6.studio.ai.AiSessionEntry>>(emptyList())
        internal set
    /** 测试注入：关闭真实大模型网络调用（连不上的 Provider 会立即失败，不消耗超时）。 */
    internal var aiDisableNetworkForTest: Boolean = false

    /** 是否有任意 AI 任务在跑：会发起模型调用或写回工程的入口统一互斥。 */
    internal fun anyAiBusy(): Boolean =
        aiInlineBusy || aiDiagBusy || aiTestBusy || aiWorkflowBusy || aiAgentRunning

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
    /** AI 控机任务代次：重启/停止时递增，旧任务的 catch/finally 只在代次未变时才复位共享状态。 */
    internal var aiAgentToken: Long = 0L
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
    var showGuide by mutableStateOf(false)
    /** 主题模式：默认跟随系统；更多菜单一键切换并持久化到 [THEME_PATH]。 */
    var themeMode by mutableStateOf(ThemeMode.SYSTEM)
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
    var confirmClearRecording by mutableStateOf(false)  // 录制面板「清空」二次确认
    // run pane (真机运行与实时日志)
    var runStatus by mutableStateOf("未运行")
        internal set
    var runStatusLevel by mutableStateOf("idle")
        internal set
    var running by mutableStateOf(false)
        internal set
    internal var activeExecutionId: Long? = null
    var lastRun: RunResult? = null
        internal set
    var deviceLog by mutableStateOf<List<LogEntry>>(emptyList())
        internal set
    var deviceInfo by mutableStateOf<DeviceInfo?>(null)
        internal set
    var deviceStatusText by mutableStateOf("真机：未连接")
        internal set
    var deviceStatusLevel by mutableStateOf("idle")

    // ---- 连接灯（两路独立）--------------------------------------------------------
    /**
     * AutoJs6(MCP) / ProxyPin 各自的连接状态：`idle` / `run`（连接中）/ `ok` / `err`。
     *
     * 不能复用 [deviceStatusLevel]：那个量同时被"运行中"和"业务报错"改写（录制失败、
     * 脚本执行失败都会把它置 err）。拿它点灯就会出现"跑脚本失败 → 连接灯变红"的误导。
     * 这里只由"连接/探活"路径改写。
     */
    var autojs6Conn by mutableStateOf("idle")
    var proxyPinConn by mutableStateOf("idle")
    /** 最近一次 ProxyPin 成功通信的时间（毫秒），供灯的"新鲜度"判断。 */
    internal var proxyPinLastOkAt by mutableStateOf(0L)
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
    /** 结果面板标题对应的「真正执行过的工具」；空时回退到当前草稿名。 */
    var deviceToolResultName by mutableStateOf("")
        internal set
    /**
     * 高危 MCP 工具（shell / 写文件 / 杀进程 / 停脚本…）的待确认调用。
     * 统一在 [runDeviceToolJson] 入口拦截，快捷按钮、工具卡片和手填表单都绕不过去。
     */
    var pendingRiskyTool by mutableStateOf<Pair<String, JsonObject>?>(null)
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
    /** 工具模块运行前的高危确认：单模块或全部依次运行。 */
    var pendingToolModule by mutableStateOf<ToolModule?>(null)
        internal set
    var pendingToolModuleAll by mutableStateOf(false)
        internal set

    // ---- 已安装应用与快捷控机 ----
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
    val agentTools = AgentToolsState()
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
    var bridgeUrl by mutableStateOf("")
        internal set
    var bridgeToken by mutableStateOf("")
        internal set
    var rememberToken by mutableStateOf(true)

    var issues by mutableStateOf<List<Issue>>(emptyList())
        internal set

    var codeMarkers by mutableStateOf<List<CodeLine>>(emptyList())
        internal set
    var cleanCodeInfo by mutableStateOf("")
        internal set

    var statusHint by mutableStateOf("")
    val toastText = mutableStateOf<String?>(null)

    internal var diagJob: Job? = null

    /** 日志行 → 积木的定位缓存；工程一变（[logLocateProject] 引用不同）就整体失效。 */
    internal var logLocateProject: Project? = null
    internal val logLocateCache = HashMap<String, String?>()

    internal var disposed = false

    /**
     * Releases the coroutine scope and the HTTP client.
     *
     * Both outlive individual screens: the scope drives the run jobs and UI intents,
     * and the client owns the connection pool. Without this, closing a desktop window or
     * leaving the Android activity left the poller firing and sockets open until GC.
     * Safe to call more than once.
     */
    fun dispose() {
        if (disposed) return
        flushSave()
        disposed = true
        diagJob?.cancel()
        codeJob?.cancel()
        connJob?.cancel()
        scope.cancel()
        runCatching { http.close() }
    }

    internal val picker = PickerController(bridge) { pickerState = it }
    internal val audit = AuditController(bridge) { rows, note -> auditRows = rows; auditNote = note }
    internal val recorder = RecorderController(bridge) {
        recorderState = it
        if (it.status == com.autojs6.studio.recorder.RecorderStatus.ERROR && it.note.isNotEmpty()) {
            deviceStatusLevel = "err"
        }
    }

    // ---- 连接探活 ------------------------------------------------------------
    private var connJob: Job? = null

    /**
     * 30s 一轮的双通道探活：只判断"连得上/连不上"，不碰会话、不改运行状态。
     *
     * - AutoJs6：`McpClient.ping()` 内部走 `ensureReady()`（已握手就复用，不会二次 initialize
     *   把正在用的 session 作废）；正在跑真机脚本（[running]）时直接跳过，避免抢通道。
     * - ProxyPin：`listTools` 是最轻的可用调用，成功即视为在线；失败置灰。
     */
    private fun startConnectionHeartbeat() {
        connJob?.cancel()
        connJob = scope.launch {
            while (isActive) {
                probeAutoJs6()
                probeProxyPin()
                delay(30_000)
            }
        }
    }

    private suspend fun probeAutoJs6() {
        if (bridgeUrl.isBlank()) {
            autojs6Conn = "idle"
            return
        }
        if (running) return
        runSuspendCatching { bridge.ping() }
            .onSuccess { autojs6Conn = "ok" }
            .onFailure { if (autojs6Conn != "run") autojs6Conn = "err" }
    }

    private suspend fun probeProxyPin() {
        val url = proxyPinUrl
        if (url.isBlank()) {
            proxyPinConn = "idle"
            return
        }
        // 心跳只做连通性轻量探测，不再每周期 configure（连接/测试路径已配置好客户端）。
        runSuspendCatching {
            proxyPin.listTools(timeoutMs = 8_000)
        }.onSuccess {
            proxyPinConn = "ok"
            proxyPinLastOkAt = nowMillis()
        }.onFailure {
            proxyPinConn = "err"
        }
    }

    // ---- lifecycle ----------------------------------------------------------
    fun init() {
        // A stored project that cannot be parsed must not disappear silently: the sample project
        // would then be saved over the user's file on the next edit. `load()` returns a message
        // when that happened (and keeps a backup when the host supports it).
        val loadWarning = repo.load()
        repo.deferSave = true
        repo.onDirty = { scheduleSave() }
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
        // 预置令牌只从本机私有文件读取，源码里不放任何令牌（公开仓库会永久泄露）。
        // 只补「还没有令牌的预置地址」，不覆盖用户自己设置的令牌。
        com.autojs6.studio.config.PresetTokens
            .parse(platform.readTextFile(com.autojs6.studio.config.PresetTokens.PATH))
            .forEach { (u, t) ->
                if (bridge.authMap()[normUrl(u)].isNullOrEmpty()) {
                    bridge.setAuthFor(u, t)
                }
            }
        persistTokens()
        bridge.setUrl(bridgeUrl)
        bridgeToken = bridge.authMap()[normUrl(bridgeUrl)]?.removePrefix("Bearer ").orEmpty()
        loadAiConfig()
        loadAiSessionLog()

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
        themeMode = ThemeMode.parse(platform.readTextFile(THEME_PATH))
        restoreUiState()
        if (!seenGuide) {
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

        // 双通道 30s 心跳（AutoJs6 / ProxyPin）：连接灯要反映"现在连不连得上"，
        // 而不是"上次点连接时成没成"。
        startConnectionHeartbeat()
        platform.setWindowTitle("AutoJs6 Studio · ${repo.current.name}")
    }

    internal companion object {
        const val GUIDE_MARKER = "a6studio.guide.seen"
        const val BRIDGE_CONFIG_PATH = "a6studio.bridge.v1"
        const val AI_CONFIG_PATH = "a6studio.ai.v1"
        const val AI_TOKENS_PATH = "a6studio.tokens.ai.v1"
        const val AI_SESSIONS_PATH = "a6studio.ai.sessions.v1"
        const val UI_STATE_PATH = "a6studio.ui.v1"
        const val THEME_PATH = "a6studio.theme.v1"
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
    }

    internal fun persistUiState() {
        val obj = buildJsonObject {
            put("pane", pane.name)
            put("sheet", mobileSheet.name)
        }
        platform.writeTextFile(UI_STATE_PATH, obj.toString())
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

    fun clearDeviceLog() { deviceLog = emptyList() }

    fun clearActiveRunLogs() {
        deviceLog = emptyList()
        lastRun = null
        recomputeDiag()
    }

    // ---- code / diagnostics -------------------------------------------------

    /** 代码面板的渲染代次：异步渲染完成时若已过期（用户又改了一笔），丢弃旧结果。 */
    private var codeToken = 0L
    private var codeJob: Job? = null

    /**
     * 重新生成「代码」页的着色行。
     *
     * `CodeGen` + 逐行扫描挂在每一次击键的 [commit] 上：几百个积木的工程是几十毫秒，而且
     * [scope] 是 `Dispatchers.Main`，所以原来每敲一个字都要占住 UI 线程。计算挪到 Default，
     * 回主线程写状态。`codeMarkers` / `cleanCodeInfo` 只被代码面板读取，晚一帧没有副作用；
     * [codeToken] 保证先发起、后完成的那次渲染不会盖掉更新的结果。
     */
    fun refreshCode() {
        val token = ++codeToken
        val projectSnapshot = repo.current
        codeJob?.cancel()
        codeJob = scope.launch {
            val rendered = withContext(Dispatchers.Default) { renderCodeLines(projectSnapshot) }
            if (token != codeToken) return@launch
            codeMarkers = rendered.first
            cleanCodeInfo = rendered.second
        }
    }

    /** 纯计算：只读 [project]，不碰 Compose 状态，因此可以离开主线程执行。 */
    private fun renderCodeLines(project: Project): Pair<List<CodeLine>, String> {
        // 只生成一次带标记的代码；干净代码 = 去掉 //@id 标记行，行数/字节由此派生。
        val marked = CodeGen.code(project, markers = true)
        var lines = 0
        var bytes = 0
        val rendered = marked.split('\n').map { line ->
            val m = MARKER_LINE_RE.find(line)
            if (m != null) CodeLine("", m.groupValues[1], true) else {
                if (lines > 0) bytes += 1
                lines++
                bytes += line.encodeToByteArray().size
                CodeLine(line, null, false)
            }
        }
        return rendered to "$lines 行 · $bytes B"
    }

    fun recomputeDiag() {
        diagJob?.cancel()
        diagJob = scope.launch {
            delay(200)
            // 体检会再生成一遍整段脚本，并交给 Rhino 解析（ScriptLint），几百个积木要几十毫秒。
            // scope 是 Dispatchers.Main：放在这里算就是「打字时界面卡住」，中端机上尤其明显。
            // 输入先快照，计算挪到 Default，结果回主线程写 Compose 状态；期间又被 commit() 取消时
            // withContext 会抛 CancellationException，旧结果不会覆盖新结果。
            val projectSnapshot = repo.current
            val deviceSnapshot = deviceInfo
            val runSnapshot = lastRun
            val computed = withContext(Dispatchers.Default) {
                Diagnose.scan(projectSnapshot, deviceSnapshot) + Diagnose.fromRun(runSnapshot)
            }
            issues = computed
        }
    }

    fun commit() {
        refreshCode()
        recomputeDiag()
        scheduleSave()
    }

    internal var saveJob: Job? = null

    /** 当前真机运行任务：停止时要能取消本地在途请求，避免与下一次运行并行。 */
    internal var runJob: Job? = null
    /** 真机运行代次（同 [stepperToken]）：旧运行或迟到的「停止」不能把新运行的 running/lastRun 改掉。 */
    internal var runToken: Long = 0L

    /** 击键热路径只标脏：300ms 内的连续编辑合并为一次落盘，编码与写盘在 IO 线程。 */
    fun scheduleSave() {
        if (disposed) return
        saveJob?.cancel()
        saveJob = scope.launch {
            delay(300)
            repo.saveInBackground()
            reportSaveFailure()
        }
    }

    /** 同步落盘（会等在途的后台写入结束）；退出、运行、导出、切项目前以及单测里调用。 */
    fun flushSave(): Boolean {
        saveJob?.cancel()
        saveJob = null
        val ok = repo.save()
        reportSaveFailure()
        return ok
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

    fun redo() {
        val label = repo.redo()
        if (label != null) {
            commit()
            toast("重做：$label")
        } else toast("没有可重做的操作")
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
    internal var quickControlJob: Job? = null
    internal var quickControlToken: Long = 0L
    val auditController: AuditController get() = audit
    val recorderController: RecorderController get() = recorder
    val platformRef: Platform get() = platform
}

private val MARKER_LINE_RE = Regex("""^[ \t]*//@([A-Za-z0-9_]+)$""")
