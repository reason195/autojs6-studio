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

    /** 识别当前页，把可点按钮列出来。步进模式下识别完自动回到列表待命。 */
    fun StudioState.stepperRecognize() {
        if (stepBusy) return
        launchStepper {
            stepBusy = true
            try { stepperRecognizeInternal() } finally { stepBusy = false }
        }
    }

    /** 识别核心（suspend）：调用方自己管理 stepBusy。供「启动 App / 深链直达」后内部复用。
     *  返回 true 表示识别成功且目标 App 已确认；false 时 [stepStatus] 里一定有可读原因。 */
    internal suspend fun StudioState.stepperRecognizeInternal(): Boolean {
        stepStatus = "正在读取目标 App 当前页…"
        try {
            applyBridgeConfig()
            val win = withContext(Dispatchers.Default) { bridge.currentWindow() }
            val pkg = win.packageName
            if (pkg.isBlank() || pkg == "com.autojs6.studio") {
                stepStatus = "没读到目标窗口：请把手机切到要自动化的 App，保持亮屏，再点识别。"
                return false
            }
            val apps = try {
                bridge.listApps()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                emptyList()
            }
            // 前台包名和已选目标不一致时不要静默改写目标，否则会对着错误 App 生成脚本。
            if (!applyRecognizedTarget(pkg, apps)) return false
            val dump = withContext(Dispatchers.Default) { bridge.uiDumpJson(maxNodes = 400, maxDepth = 32) }
            val cands = extractAutoCandidates(dump)
            stepCandidates = cands.map { it.by to it.value }
            stepWaitNeedsRetry = false
            stepWaitInProgress = false
            // 同步刷新「可点击的 layouts」：识别一次即得到完整节点树，不必再单独点「抓取 layouts」。
            stepLayoutNodes = parseLayoutNodes(dump)
            stepLayoutsText = layoutNodesToText(stepLayoutNodes)
            // 状态统一按 layouts 统计：候选列表只是 layouts 的一个子集，避免两处数字互相矛盾。
            val locatable = stepLayoutNodes.count { it.locatable }
            val clickable = stepLayoutNodes.count { it.clickable }
            stepStatus = if (locatable == 0)
                "当前页面没有可定位节点：先把目标页打开、保持亮屏，再点「重新识别」。"
            else
                "识别到 $locatable 个可定位节点（其中 $clickable 个可点）：去「选择节点」点一个，或插模板动作。"
            return true
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            stepStatus = "识别失败：${e.message}"
            return false
        }
    }

    /**
     * 把识别到的前台 App 应用到当前目标：
     *  - 目标为空或与前台一致 → 接受，并刷新名称；
     *  - 不一致 → 保留原目标，只记录待确认的前台包名，由 UI 提供「切换 / 重新识别」。
     */
    internal fun StudioState.applyRecognizedTarget(pkg: String, apps: List<Pair<String, String>>): Boolean {
        if (pkg.isBlank()) return false
        val label = apps.firstOrNull { it.first == pkg }?.second?.ifBlank { pkg } ?: pkg
        if (stepTargetPkg.isBlank() || stepTargetPkg == pkg) {
            stepTargetPkg = pkg
            stepTargetApp = label
            stepTargetMismatchPkg = ""
            stepTargetMismatchLabel = ""
            return true
        }
        stepTargetMismatchPkg = pkg
        stepTargetMismatchLabel = label
        stepStatus = "检测到前台是「$label」（$pkg），当前目标仍是「${stepTargetApp.ifBlank { stepTargetPkg }}」。" +
            "请切回目标 App 后重新识别，或点「切换为 $label」。"
        return false
    }

    /** 确认把目标切换为刚才识别到的前台 App；已有步骤时仍走丢弃确认。 */
    fun StudioState.stepperSwitchToForegroundTarget() {
        val pkg = stepTargetMismatchPkg
        if (pkg.isBlank() || stepBusy) return
        if (stepEntries.isNotEmpty()) {
            stepPendingAppPkg = pkg
            stepPendingAppLabel = stepTargetMismatchLabel.ifBlank { pkg }
            stepDiscardConfirmForApp = true
            stepDiscardConfirmOpen = true
            return
        }
        stepTargetPkg = pkg
        stepTargetApp = stepTargetMismatchLabel.ifBlank { pkg }
        stepTargetMismatchPkg = ""
        stepTargetMismatchLabel = ""
        stepperRecognize()
    }

    /** 用户在目标 App 已切回前台后重新识别；先清掉旧的提示。 */
    fun StudioState.stepperRecheckTarget() {
        if (stepBusy) return
        stepTargetMismatchPkg = ""
        stepTargetMismatchLabel = ""
        stepperRecognize()
    }

    /** 用户点了一个识别到的候选：① 真实点击手机（目标 App 翻到下一屏）→ ② 记下这一步 → ③ 自动识别下一屏。
     *  [pointX]/[pointY] 非空时按坐标点击，用于同名节点（文本选择器只能命中第一个）。 */
    fun StudioState.stepperClickNode(by: String, value: String, pointX: Int? = null, pointY: Int? = null) {
        if (!isSupportedStepSelector(by)) {
            stepStatus = "OCR 文字没有可确认的坐标，不能作为点击目标；请改用「界面树识别」。"
            return
        }
        if (stepBusy) return
        launchStepper {
            stepBusy = true
            val prevCandidates = stepCandidates
            stepWaitInProgress = false
            stepWaitAttempt = 0
            stepWaitNeedsRetry = false
            stepLastClickedSelector = null
            stepCandidates = emptyList() // 点击后候选暂不可用；失败/超时会恢复
            stepStatus = "正在点击「$value」…"
            try {
                applyBridgeConfig()
                val sel = buildJsonObject { put(by, value) }
                // 真实下发：真机无障碍点在目标 App 上 → 翻到下一屏。
                // 同名节点用坐标点击，避免文本选择器永远命中第一个。
                val r = withContext(Dispatchers.Default) {
                    if (pointX != null && pointY != null) bridge.uiClick(x = pointX, y = pointY)
                    else bridge.uiClick(selector = sel)
                }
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
                stepLastClickedSelector = by to value
                stepWaitInProgress = true
                stepWaitMaxAttempts = 6
                stepStatus = "✓ 已点「$value」。等待页面变化…"
                // 轮询等待页面稳定：原按钮从屏上消失、新内容出来才算翻页完成。
                // 单次最长约 12s（6 次 × 2s 间隔），覆盖慢加载；超时后可继续重试等待。
                var cands: List<Pair<String, String>>? = null
                var lastPkg = stepTargetPkg
                var lastDump: JsonObject? = null
                var attempt = 0
                while (attempt < stepWaitMaxAttempts) {
                    stepWaitAttempt = attempt
                    stepStatus = "等待页面变化…（${attempt}/${stepWaitMaxAttempts}）"
                    kotlinx.coroutines.delay(2000)
                    attempt++
                    stepWaitAttempt = attempt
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
                val timedOut = cands == null
                if (timedOut) {
                    // 一直没等到原按钮消失：可能是 Toast/弹层，识别一次当前屏兜底
                    val dump = runCatching {
                        withContext(Dispatchers.Default) { bridge.uiDumpJson(maxNodes = 400, maxDepth = 32) }
                    }.getOrNull()
                    if (dump != null) lastDump = dump
                    cands = dump?.let { extractAutoCandidates(it).map { c -> c.by to c.value } }.orEmpty()
                }
                // 页面跳到别的 App（广告/浏览器/锁屏）时不要静默改写目标，只记录待确认。
                if (lastPkg.isNotBlank() && (stepTargetPkg.isBlank() || lastPkg == stepTargetPkg)) {
                    stepTargetPkg = lastPkg
                } else if (lastPkg.isNotBlank() && lastPkg != stepTargetPkg) {
                    stepTargetMismatchPkg = lastPkg
                    stepTargetMismatchLabel = lastPkg
                }
                // 翻页后同步刷新「可点击的 layouts」，让节点树跟着当前屏更新
                lastDump?.let { d ->
                    stepLayoutNodes = parseLayoutNodes(d)
                    stepLayoutsText = layoutNodesToText(stepLayoutNodes)
                }
                val freshCandidates = cands.orEmpty()
                stepCandidates = if (timedOut && freshCandidates.isEmpty()) prevCandidates else freshCandidates
                stepWaitNeedsRetry = timedOut
                val locatable = stepLayoutNodes.count { it.locatable }
                val stillThere = freshCandidates.any { (b, v) -> b == by && v == value }
                val pointNote = if (pointX != null) "（同名节点按坐标点击；生成脚本仍按文本匹配）" else ""
                stepStatus = when {
                    timedOut -> "等待超时：保留了现有步骤和候选，可重试等待或重新识别。"
                    locatable == 0 ->
                        "已点「$value」，但新页面没有可定位节点：可重新识别或插入模板动作。"
                    stillThere ->
                        "已点「$value」，页面似乎没翻（按钮还在）：可重试等待或重新识别。"
                    else ->
                        "已点「$value」→ 新页面有 $locatable 个可定位节点，继续选下一个，或结束。"
                } + pointNote
                if (stepTargetMismatchPkg.isNotBlank()) {
                    stepStatus += " 注意：页面已跳到 ${stepTargetMismatchLabel}，目标仍是 ${stepTargetApp.ifBlank { stepTargetPkg }}。"
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                stepWaitNeedsRetry = stepLastClickedSelector != null
                stepStatus = "点击或页面识别失败：${e.message}；步骤和候选已保留。"
                stepCandidates = prevCandidates
            } finally {
                stepWaitInProgress = false
                stepBusy = false
            }
        }
    }

    /** 不重复下发设备点击，只重试等待上一点击对应的页面变化。 */
    fun StudioState.stepperRetryWait() {
        if (stepBusy) return
        val (by, value) = stepLastClickedSelector ?: run {
            stepperRecognize()
            return
        }
        launchStepper {
            stepBusy = true
            stepWaitInProgress = true
            stepWaitAttempt = 0
            stepWaitNeedsRetry = false
            val previousCandidates = stepCandidates
            stepWaitMaxAttempts = 6
            try {
                applyBridgeConfig()
                var fresh: List<Pair<String, String>>? = null
                var lastDump: JsonObject? = null
                for (attempt in 1..stepWaitMaxAttempts) {
                    stepWaitAttempt = attempt
                    stepStatus = "重试等待页面变化…（$attempt/${stepWaitMaxAttempts}）"
                    kotlinx.coroutines.delay(2000)
                    val dump = withContext(Dispatchers.Default) {
                        bridge.uiDumpJson(maxNodes = 400, maxDepth = 32)
                    }
                    lastDump = dump
                    val current = extractAutoCandidates(dump).map { it.by to it.value }
                    if (current.none { it.first == by && it.second == value }) {
                        fresh = current
                        break
                    }
                }
                lastDump?.let { dump ->
                    stepLayoutNodes = parseLayoutNodes(dump)
                    stepLayoutsText = layoutNodesToText(stepLayoutNodes)
                }
                val candidates = fresh
                if (candidates == null || candidates.isEmpty()) {
                    stepCandidates = previousCandidates
                    stepWaitNeedsRetry = true
                    stepStatus = "仍未确认页面变化：步骤和原候选已保留，可再次重试或重新识别。"
                } else {
                    stepCandidates = candidates
                    stepWaitNeedsRetry = false
                    stepStatus = "页面已更新：识别到 ${candidates.size} 个可点候选。"
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                stepCandidates = previousCandidates
                stepWaitNeedsRetry = true
                stepStatus = "重试等待失败：${e.message}；步骤和候选已保留。"
            } finally {
                stepWaitInProgress = false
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

    /** 构建预览项目；校验失败时保持步骤和当前工程不变。 */
    internal fun StudioState.stepperBuildPreviewProject(): Project? {
        if (stepEntries.isEmpty()) {
            val msg = "还没有任何步骤：先点候选按钮或插模板动作。"
            stepStatus = msg
            stepErrorDialog = msg
            return null
        }
        val pkg = stepTargetPkg
        if (pkg.isBlank()) {
            val msg = "先识别一次目标 App，确定脚本要操作的应用。"
            stepStatus = msg
            stepErrorDialog = msg
            return null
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
        return Project(
            name = "交互 · $label",
            root = Project.rootBlock().copy(children = mapOf("body" to body))
        )
    }

    /** 先展示脚本摘要与代码预览，再由用户选择保存新 JS 或确认替换工程。 */
    fun StudioState.stepperGenerateAndClose() {
        stepErrorDialog = ""
        val project = stepperBuildPreviewProject() ?: return
        stepPreviewProject = project
        // 完整脚本用于保存/复制；预览默认只展示用户步骤，运行时库折叠。
        stepPreviewCode = com.autojs6.studio.catalog.CodeGen.code(project)
        stepPreviewFlowCode = com.autojs6.studio.catalog.CodeGen.code(project, includeKit = false)
        stepPreviewRuntimeCode = com.autojs6.studio.catalog.CodeGen.runtimeSource(project)
        stepPreviewRuntimeLines = if (stepPreviewRuntimeCode.isBlank()) 0 else stepPreviewRuntimeCode.lines().size
        stepPreviewSummary = "目标：${stepTargetApp.ifBlank { stepTargetPkg }}（${stepTargetPkg}）\n步骤：${stepEntries.size} 条\n积木：${project.root.children["body"].orEmpty().size} 个"
        stepPreviewOpen = true
        stepStatus = "预览已生成：先核对步骤清单与流程代码，再保存或替换当前工程。"
    }

    /** 默认操作将生成代码另存为独立 JS 文件，不改动当前工程。 */
    fun StudioState.stepperSaveNewScript() {
        val project = stepPreviewProject ?: return
        val code = stepPreviewCode
        scope.launch {
            val saved = platform.saveTextAs("${project.name}.js", code, "text/javascript")
            if (saved == null) {
                stepStatus = "已取消保存；步骤和当前工程均保留。"
                return@launch
            }
            stepPreviewOpen = false
            stepPreviewProject = null
            stepPreviewCode = ""
            stepPreviewFlowCode = ""
            stepPreviewRuntimeCode = ""
            stepPreviewRuntimeLines = 0
            stepPreviewSummary = ""
            stepEntries = emptyList()
            stepCandidates = emptyList()
            stepStatus = "已保存新脚本：$saved；当前工程未更改。"
        }
    }

    fun StudioState.stepperRequestReplaceCurrent() {
        if (stepPreviewProject == null) return
        stepReplaceConfirmOpen = true
    }

    fun StudioState.stepperCancelPreview() {
        stepPreviewOpen = false
        stepPreviewProject = null
        stepPreviewCode = ""
        stepPreviewFlowCode = ""
        stepPreviewRuntimeCode = ""
        stepPreviewRuntimeLines = 0
        stepPreviewSummary = ""
    }

    /** 复制完整脚本（含运行时库），与「保存为新 JS」写出的内容一致。 */
    fun StudioState.stepperCopyPreviewCode() {
        val code = stepPreviewCode
        if (code.isBlank()) return
        platform.copyToClipboard(code)
        stepStatus = "已复制完整脚本（含运行时库）到剪贴板。"
    }

    fun StudioState.stepperDismissError() {
        stepErrorDialog = ""
    }

    /** 仅在二次确认后将预览脚本载入当前工程。 */
    fun StudioState.stepperConfirmReplaceCurrent() {
        val project = stepPreviewProject ?: return
        stepReplaceConfirmOpen = false
        repo.snapshot("交互式单步生成")
        repo.setProjectDirect(project)
        refreshAll()
        stepEntries = emptyList()
        stepCandidates = emptyList()
        stepPreviewOpen = false
        stepPreviewProject = null
        stepPreviewCode = ""
        stepPreviewFlowCode = ""
        stepPreviewRuntimeCode = ""
        stepPreviewRuntimeLines = 0
        stepPreviewSummary = ""
        autoStatus = "已替换当前工程并生成交互脚本 → 「去运行」试跑。"
        autoStep = ""
    }

    /** 撤销最近添加的一步。 */
    fun StudioState.stepperUndoLast() {
        if (stepEntries.isEmpty()) return
        val removed = stepEntries.last()
        stepEntries = stepEntries.dropLast(1)
        stepStatus = "已撤销：${removed.label}。"
    }

    /** 删除指定步骤；位置以当前列表索引为准。 */
    fun StudioState.stepperRemoveAt(index: Int) {
        if (index !in stepEntries.indices) return
        val removed = stepEntries[index]
        stepEntries = stepEntries.filterIndexed { i, _ -> i != index }
        stepStatus = "已删除：${removed.label}。"
    }

    /** 将指定步骤向上或向下移动一位。 */
    fun StudioState.stepperMove(index: Int, offset: Int) {
        val target = index + offset
        if (index !in stepEntries.indices || target !in stepEntries.indices) return
        val reordered = stepEntries.toMutableList()
        val item = reordered.removeAt(index)
        reordered.add(target, item)
        stepEntries = reordered
        stepStatus = "已调整步骤顺序。"
    }

    /** 清空前要求确认，避免误触丢失已搭建流程。 */
    fun StudioState.stepperClear() {
        if (stepEntries.isEmpty()) return
        stepDiscardConfirmForApp = false
        stepDiscardConfirmOpen = true
    }

    /** 确认清空或切换 App 后丢弃当前步骤。 */
    fun StudioState.stepperConfirmDiscard() {
        if (!stepDiscardConfirmOpen) return
        stepDiscardConfirmOpen = false
        stepEntries = emptyList()
        stepCandidates = emptyList()
        stepLastClickedSelector = null
        stepWaitNeedsRetry = false
        stepWaitAttempt = 0
        if (stepDiscardConfirmForApp) {
            val pkg = stepPendingAppPkg
            val label = stepPendingAppLabel
            stepPendingAppPkg = ""
            stepPendingAppLabel = ""
            stepDiscardConfirmForApp = false
            stepperLaunchAppAfterDiscard(pkg, label)
        } else {
            stepDiscardConfirmForApp = false
            stepStatus = "已清空已录步骤。"
        }
    }

    fun StudioState.stepperCancelDiscard() {
        stepDiscardConfirmOpen = false
        stepDiscardConfirmForApp = false
        stepPendingAppPkg = ""
        stepPendingAppLabel = ""
    }

    /**
     * 点「可点击的 layouts」里的某一行：有 text/desc 的节点 → 复用 [stepperClickNode]
     * （真机点击 → 记一步 → 自动识别下一屏）；只有 id / 无文案的节点无法生成 kitWaitFor/kitClick
     * 积木（这两个积木只认 text/desc），给出提示而不记录。
     */
    fun StudioState.stepperClickLayoutNode(node: LayoutNode, usePoint: Boolean = false) {
        if (!node.locatable) {
            stepStatus = "「${node.shortClass}」没有 text/desc，脚本积木定位不了它（可改用「界面树识别」或换一个带文案的节点）。"
            return
        }
        val by = if (node.text.isNotBlank()) "text" else "desc"
        val value = if (node.text.isNotBlank()) node.text else node.desc
        val cx = if (usePoint && node.right > node.left) (node.left + node.right) / 2 else null
        val cy = if (usePoint && node.bottom > node.top) (node.top + node.bottom) / 2 else null
        stepperClickNode(by, value, cx, cy)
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

internal fun isSupportedStepSelector(by: String): Boolean = by == "text" || by == "desc"

fun StudioState.stepperGoToStage(stage: Int) {
    stepWizardStage = stage.coerceIn(0, 4)
}

fun StudioState.stepperNextStage() = stepperGoToStage(stepWizardStage + 1)

/** 选 App 后识别成功时自动进入「识别页面」；用户已手动跳到其他阶段则不打扰。 */
internal fun StudioState.stepperAdvanceAfterRecognition(recognized: Boolean) {
    if (recognized && stepWizardStage == 0) stepperGoToStage(1)
}

fun StudioState.stepperPreviousStage() = stepperGoToStage(stepWizardStage - 1)

fun StudioState.stepperSkipOptionalStage() {
    if (stepWizardStage < 4) {
        stepStatus = "已跳过可选阶段「${listOf("选择 App", "识别页面", "选择节点", "添加动作")[stepWizardStage]}」。"
        stepperNextStage()
    }
}
