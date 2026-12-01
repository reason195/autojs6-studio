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
import com.autojs6.studio.step.TemplateStep
import com.autojs6.studio.catalog.Catalog
import com.autojs6.studio.model.Ids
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

    // ---------- 交互式单步识别-生成（StepFlow） ----------

    /** 打开交互式单步识别覆盖层：从「一键上手」页点「✋ 交互式单步」进入。 */
    fun StudioState.openStepper() {
        overlay = Overlay.STEPPER
        stepModeActive = false
        stepStatus = "点「① 识别当前页」先拿到按钮，再一步步点。"
    }

    fun StudioState.closeStepper() {
        overlay = Overlay.NONE
        stepModeActive = false
        stepperJob?.cancel()
        stepperJob = null
        stepBusy = false
    }

    /** 识别当前页，把可点按钮列出来。步进模式下识别完自动回到列表待命。 */
    fun StudioState.stepperRecognize() {
        if (stepBusy) return
        launchStepper {
            stepBusy = true
            try { stepperRecognizeInternal() } finally { stepBusy = false }
        }
    }

    /** 识别核心（suspend）：调用方自己管理 stepBusy。供「启动 App / 深链直达」后内部复用。 */
    internal suspend fun StudioState.stepperRecognizeInternal() {
        stepStatus = "正在读取目标 App 当前页…"
        try {
            applyBridgeConfig()
            val win = withContext(Dispatchers.Default) { bridge.currentWindow() }
            val pkg = win.packageName
            if (pkg.isBlank() || pkg == "com.autojs6.studio") {
                stepStatus = "没读到目标窗口：请把手机切到要自动化的 App，保持亮屏，再点识别。"
                return
            }
            stepTargetPkg = pkg
            stepTargetApp = try { bridge.listApps() } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { emptyList() }
                .firstOrNull { it.first == pkg }?.second?.ifBlank { pkg }.orEmpty()
            val dump = withContext(Dispatchers.Default) { bridge.uiDumpJson(maxNodes = 400, maxDepth = 32) }
            val cands = extractAutoCandidates(dump)
            stepCandidates = cands.map { it.by to it.value }
            // 同步刷新「可点击的 layouts」：识别一次即得到完整节点树，不必再单独点「抓取 layouts」。
            stepLayoutNodes = parseLayoutNodes(dump)
            stepLayoutsText = layoutNodesToText(stepLayoutNodes)
            stepStatus = if (stepCandidates.isEmpty())
                "当前页面没有可点按钮：先把目标页打开再识别。"
            else
                "识别到 ${stepCandidates.size} 个可点按钮：点下一个就是「点击它 + 自动识别下一屏」。"
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            stepStatus = "识别失败：${e.message}"
        }
    }

    /** 用户点了一个识别到的候选：① 真实点击手机（目标 App 翻到下一屏）→ ② 记下这一步 → ③ 自动识别下一屏。 */
    fun StudioState.stepperClickNode(by: String, value: String) {
        if (stepBusy) return
        launchStepper {
            stepBusy = true
            val prevCandidates = stepCandidates
            stepCandidates = emptyList() // 先清列表：点出去后这些按钮已经不在屏上了
            stepStatus = "正在点击「$value」…"
            try {
                applyBridgeConfig()
                val sel = buildJsonObject { put(by, value) }
                // 真实下发：真机无障碍点在目标 App 上 → 翻到下一屏
                val r = withContext(Dispatchers.Default) { bridge.uiClick(selector = sel) }
                if (r.isError) {
                    stepStatus = "真机点击失败：${r.text.take(200)}"
                    stepCandidates = prevCandidates
                    return@launchStepper
                }
                // 记录这一步（真实点过，所以直接作为脚本的一步）
                stepEntries = stepEntries + NodeTapStep(
                    id = com.autojs6.studio.model.Ids.nextWith("step"),
                    by = by, value = value, pkg = stepTargetPkg
                )
                stepStatus = "✓ 已点「$value」。等目标 App 刷新后自动识别下一屏…"
                // 轮询等待页面稳定：原按钮从屏上消失、新内容出来才算翻页完成。
                // 单次最长约 12s（6 次 × 2s 间隔），覆盖慢加载；超时也按当前屏识别并提示。
                var cands: List<Pair<String, String>>? = null
                var lastPkg = stepTargetPkg
                var lastDump: JsonObject? = null
                var attempt = 0
                while (attempt < 6) {
                    kotlinx.coroutines.delay(2000)
                    attempt++
                    val win = runCatching { withContext(Dispatchers.Default) { bridge.currentWindow() } }.getOrNull()
                    if (win != null && win.packageName.isNotBlank()) lastPkg = win.packageName
                    val dump = runCatching {
                        withContext(Dispatchers.Default) { bridge.uiDumpJson(maxNodes = 400, maxDepth = 32) }
                    }.getOrNull()
                    if (dump == null) continue
                    lastDump = dump
                    val c = extractAutoCandidates(dump)
                    // 原按钮消失 = 翻页完成；否则继续等（可能是过渡页/半加载）
                    val stillSame = c.any { it.by == by && it.value == value }
                    if (!stillSame) {
                        cands = c.map { it.by to it.value }
                        break
                    }
                }
                if (cands == null) {
                    // 一直没等到原按钮消失：可能是 Toast/弹层，识别一次当前屏兜底
                    val dump = runCatching {
                        withContext(Dispatchers.Default) { bridge.uiDumpJson(maxNodes = 400, maxDepth = 32) }
                    }.getOrNull()
                    if (dump != null) lastDump = dump
                    cands = dump?.let { extractAutoCandidates(it).map { c -> c.by to c.value } }.orEmpty()
                }
                stepTargetPkg = lastPkg
                // 翻页后同步刷新「可点击的 layouts」，让节点树跟着当前屏更新
                lastDump?.let { d ->
                    stepLayoutNodes = parseLayoutNodes(d)
                    stepLayoutsText = layoutNodesToText(stepLayoutNodes)
                }
                stepCandidates = cands.orEmpty()
                val stillThere = cands.orEmpty().any { (b, v) -> b == by && v == value }
                stepStatus = when {
                    cands.orEmpty().isEmpty() ->
                        "已点「$value」，但新页面没有可点按钮：可以插个模板动作，或点“识别”重试。"
                    stillThere ->
                        "已点「$value」，页面似乎没翻（按钮还在）：再点一次，或确认点击是否生效。"
                    else ->
                        "已点「$value」→ 新页面有 ${cands!!.size} 个可点按钮，继续选下一个，或结束。"
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                stepStatus = "点击失败：${e.message}"
                stepCandidates = prevCandidates
            } finally {
                stepBusy = false
            }
        }
    }

    /** 打开「等待」模板的秒数输入弹窗。 */
    fun StudioState.stepperOpenWaitDialog() {
        stepWaitDialogOpen = true
        stepWaitSeconds = 3
    }

    fun StudioState.stepperCloseWaitDialog() {
        stepWaitDialogOpen = false
    }

    fun StudioState.stepperSetWaitSeconds(v: Int) {
        stepWaitSeconds = v.coerceIn(1, 600)
    }

    /** 插入一个模板动作（等待 / 关弹窗 / 等倒计时 / 检测跳 App）。模板定义可扩展：往 StepTemplates.menu 加一项即可。
     *  「等待 N 秒」先弹秒数输入（[stepperOpenWaitDialog] 走 UI），直接调用时用默认 3 秒。 */
    fun StudioState.stepperInsertTemplate(action: TemplateActionDef) {
        if (stepBusy) return
        if (action.id != "wait") {
            insertTemplateEntry(action)
        } else {
            // wait 需要用户先选秒数：打开输入弹窗，确认后再真正插入
            stepPendingWaitAction = action
            stepperOpenWaitDialog()
        }
    }

    fun StudioState.confirmInsertWait(seconds: Int) {
        stepperCloseWaitDialog()
        val action = stepPendingWaitAction ?: return
        val sec = seconds.coerceIn(1, 600)
        val entry: StepEntry = StepTemplates.waitSeconds(com.autojs6.studio.model.Ids.nextWith("step"), sec)
        stepEntries = stepEntries + entry
        stepPendingWaitAction = null
        stepStatus = "已插入：${entry.label}。"
    }


    internal fun StudioState.insertTemplateEntry(action: TemplateActionDef) {
        val entry: StepEntry = when (action.id) {
            "closeDialogs" -> StepTemplates.closeDialogs(com.autojs6.studio.model.Ids.nextWith("step"))
            "waitCountdown" -> StepTemplates.waitCountdown(com.autojs6.studio.model.Ids.nextWith("step"))
            "ensureForeground" -> StepTemplates.ensureForeground(com.autojs6.studio.model.Ids.nextWith("step"))
            else -> return
        }
        stepEntries = stepEntries + entry
        stepStatus = "已插入：${entry.label}。"
    }

    /** 生成脚本：把攒下来的步骤（节点点击 + 模板动作）写进工程，另存为一份新脚本。 */
    fun StudioState.stepperGenerateAndClose() {
        if (stepEntries.isEmpty()) {
            stepStatus = "还没有任何步骤：先点候选按钮或插模板动作。"
            return
        }
        // 生成必须有确定的目标 App：只在没识别过时插了模板（没有目标页），
        // 生成的 kitBoot 会错用默认包名；此时引导用户先识别一次目标页。
        val pkg = stepTargetPkg
        if (pkg.isBlank()) {
            stepStatus = "先点一次「① 识别当前页」确定目标 App（现在只有模板步骤，还不知道要自动化哪个 App）。"
            return
        }
        val label = stepTargetApp.ifBlank { pkg }
        val body = mutableListOf<Block>()
        body += newBlock("autoWait")
        body += newBlock(
            "kitBoot",
            mapOf(
                "pkg" to ParamValue.Text(pkg),
                "name" to ParamValue.Text("交互 · $label"),
                "maxRuntimeMs" to ParamValue.Num(600000.0)
            )
        )
        body += newBlock("kitLaunch")
        body += newBlock("kitGuard")
        stepEntries.forEach { body += it.toBlocks() }
        body += newBlock("kitFinish", mapOf("result" to ParamValue.Text("auto")))
        val project = Project(
            name = "交互 · $label",
            root = Project.rootBlock().copy(children = mapOf("body" to body))
        )
        repo.snapshot("交互式单步生成")
        repo.setProjectDirect(project)
        refreshAll()
        stepEntries = emptyList()
        stepCandidates = emptyList()
        overlay = Overlay.NONE
        stepModeActive = false
        autoStatus = "已生成交互脚本：${body.size} 个积木 → 「去运行」试跑。"
        autoStep = ""
    }

    fun StudioState.stepperClear() {
        stepEntries = emptyList()
        stepStatus = "已清空已录步骤。"
    }

    /**
     * 点「可点击的 layouts」里的某一行：有 text/desc 的节点 → 复用 [stepperClickNode]
     * （真机点击 → 记一步 → 自动识别下一屏）；只有 id / 无文案的节点无法生成 kitWaitFor/kitClick
     * 积木（这两个积木只认 text/desc），给出提示而不记录。
     */
    fun StudioState.stepperClickLayoutNode(node: LayoutNode) {
        if (!node.locatable) {
            stepStatus = "「${node.shortClass}」没有 text/desc，脚本积木定位不了它（可改用「界面树识别」或换一个带文案的节点）。"
            return
        }
        val by = if (node.text.isNotBlank()) "text" else "desc"
        val value = if (node.text.isNotBlank()) node.text else node.desc
        stepperClickNode(by, value)
    }

    /** 打开「插入积木」的积木库选择弹窗（类似三点菜单展开的积木页面）。 */
    fun StudioState.openStepBlockPicker() { stepBlockPickerOpen = true }

    fun StudioState.closeStepBlockPicker() { stepBlockPickerOpen = false }

    /**
     * 从积木库选了一个积木：作为一条「自定义步骤」插入到「已录步骤」，然后关闭选择弹窗。
     * 生成脚本时这条步骤原样展开成该积木（参数用目录默认值，之后可在画布上再改）。
     */
    fun StudioState.stepperInsertBlock(type: String) {
        val def = Catalog.byType(type) ?: return
        val label = Catalog.cleanName(def).ifBlank { type }
        stepEntries = stepEntries + TemplateStep(
            id = Ids.nextWith("step"),
            templateId = "custom",
            label = "积木：$label",
            blocks = listOf(newBlock(type))
        )
        stepBlockPickerOpen = false
        stepStatus = "✓ 已插入积木：$label（可继续选，或点「生成脚本」）"
    }
