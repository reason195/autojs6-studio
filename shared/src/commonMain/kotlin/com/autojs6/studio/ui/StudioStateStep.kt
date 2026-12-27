package com.autojs6.studio.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import com.autojs6.studio.catalog.CodeGen
import com.autojs6.studio.config.StudioAppIds
import com.autojs6.studio.model.ParamValue
import com.autojs6.studio.model.Block
import com.autojs6.studio.model.Project
import com.autojs6.studio.model.newBlock
import com.autojs6.studio.picker.NodeSelectorEngine
import com.autojs6.studio.picker.SelectorProposal
import com.autojs6.studio.step.StepEntry
import com.autojs6.studio.step.StepTemplates
import com.autojs6.studio.step.TemplateActionDef
import com.autojs6.studio.step.NodeTapStep
import com.autojs6.studio.step.RepeatedBlockPattern
import com.autojs6.studio.step.RepeatedStepPattern
import com.autojs6.studio.step.SavedAnchorOption
import com.autojs6.studio.step.TemplateStep
import com.autojs6.studio.step.buildFallbackAnchorOptions
import com.autojs6.studio.step.projectToStepEntries
import com.autojs6.studio.catalog.Catalog
import com.autojs6.studio.model.Ids
import com.autojs6.studio.model.Template
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

    // ---------- 交互式单步识别-生成（StepFlow） ----------

    /**
     * 当用户跳过「① 目标 App」直接选择节点或刷新布局时，自动读取当前前台 App 补齐目标包名，
     * 确保最终生成脚本包含完整的「打开目标 App（kitBoot + kitLaunch）」前置积木。
     */
    internal suspend fun StudioState.ensureStepTargetAppFromForeground() {
        if (stepTargetPkg.isNotBlank()) return
        val win = runSuspendCatching {
            withContext(Dispatchers.Default) { bridge.currentWindow() }
        }.getOrNull() ?: return
        val pkg = win.packageName.trim()
        if (pkg.isBlank() || StudioAppIds.isStudio(pkg) || pkg.startsWith("com.android.systemui")) return
        val apps = runSuspendCatching {
            withContext(Dispatchers.Default) { bridge.listApps() }
        }.getOrDefault(emptyList())
        stepTargetPkg = pkg
        stepTargetApp = apps.firstOrNull { it.first == pkg }?.second?.ifBlank { pkg } ?: pkg
    }

    /** 识别当前页，把可点按钮列出来。步进模式下识别完自动回到列表待命。 */
    fun StudioState.stepperRecognize() {
        if (stepBusy) return
        launchStepper {
            stepperRecognizeInternal()
        }
    }

    /**
     * 阶段 ① 的「识别当前页」：不先选 App，直接读前台窗口并按需进入阶段 ②。
     * 旧文案让用户点一个并不存在的「下一步」，这里补上真实入口。
     */
    fun StudioState.stepperRecognizeForeground() {
        if (stepBusy) return
        launchStepper {
            val ok = stepperRecognizeInternal()
            // 只从阶段 ① 自动前进；用户主动停在识别/选节点页时不要被打断。
            if (ok && stepWizardStage == 0) stepWizardStage = 1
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
            if (pkg.isBlank() || StudioAppIds.isStudio(pkg)) {
                stepStatus = "没读到目标窗口：请把手机切到要自动化的 App，保持亮屏，再点识别。"
                return false
            }
            // 锁屏/下拉通知时前台是系统界面；若把它当成目标 App，会在错误的页面上搭步骤。
            if (pkg == "com.android.systemui") {
                stepStatus = "当前前台是系统界面（可能已锁屏、下拉通知或停在桌面）：请先打开目标 App 再点识别。"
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
            val dump = withContext(Dispatchers.Default) { bridge.uiDumpSupplemented(maxNodes = 400, maxDepth = 32) }
            val cands = extractAutoCandidates(dump)
            stepCandidates = cands.map { it.by to it.value }
            stepWaitNeedsRetry = false
            stepWaitInProgress = false
            // 同步刷新全量布局框（含无文案容器）与真机截屏，供「布局范围分析」一格一格展示
            syncStepLayoutSnapshot(dump)
            // 状态统一按 layouts 统计：候选列表只是 layouts 的一个子集，避免两处数字互相矛盾。
            val locatable = stepLayoutNodes.count { it.locatable }
            val clickable = stepLayoutNodes.count { it.locatable && it.effectiveClickable }
            stepStatus = if (locatable == 0)
                // 阶段 ② 的按钮叫「界面树识别」，阶段 ③/④ 才叫「重新识别」；这里不写死按钮名，两边都说得通。
                "页面没有可定位节点：先打开目标页并保持亮屏，再点识别按钮重试。"
            else
                "识别到 $locatable 个可定位节点（${stepAllBoundsNodes.size} 个布局框，$clickable 个可点）：去「选择节点」直接点框。"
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
     *  [pointX]/[pointY] 非空时优先按坐标点击（同名节点避免永远命中第一个）；
     *  [fallbackX]/[fallbackY] 在无障碍选择器点击失败（如节点与祖先均 clickable=false 仅子容器可点）时自动兜底；
     *  [compass] 透传最近可点击父祖先路径（如 "p2"），写入生成脚本。 */
    fun StudioState.stepperClickNode(
        by: String,
        value: String,
        pointX: Int? = null,
        pointY: Int? = null,
        fallbackX: Int? = null,
        fallbackY: Int? = null,
        compass: String = "",
        match: String = "contains",
        anchorOptions: List<SavedAnchorOption> = emptyList()
    ) {
        if (!isSupportedStepSelector(by)) {
            stepStatus = "OCR 文字没有可确认的坐标，不能作为点击目标；请改用「界面树识别」。"
            return
        }
        if (stepBusy) return
        launchStepper {
            val prevCandidates = stepCandidates
            stepWaitInProgress = false
            stepWaitAttempt = 0
            stepWaitNeedsRetry = false
            stepLastClickedSelector = null
            stepCandidates = emptyList() // 点击后候选暂不可用；失败/超时会恢复
            val displayVal = value.trim().ifEmpty { value }
            stepStatus = "正在点击「$displayVal」…"
            try {
                applyBridgeConfig()
                // 若用户直接选节点跳过「① 目标 App」，先在点击跳转前记录当前前台 App 补齐启动脚本。
                ensureStepTargetAppFromForeground()
                val sel = buildJsonObject { put(by, value) }
                // 真实下发：优先精确匹配 selector（保留尾随空格），失败自动降级 contains 匹配，
                // 再失败（例如卡片容器本身与祖先均 clickable=false、仅内部子容器可点）自动走 bounds 中心坐标点击。
                var usedFallbackPoint = false
                val r = withContext(Dispatchers.Default) {
                    if (pointX != null && pointY != null) {
                        bridge.uiClick(x = pointX, y = pointY)
                    } else {
                        var res = runSuspendCatching { bridge.uiClick(selector = sel) }.getOrNull()
                        if (res == null || res.isError) {
                            val trimmed = value.trim()
                            if (trimmed.isNotEmpty()) {
                                val containsKey = if (by == "desc") "descContains" else "textContains"
                                val res2 = runSuspendCatching {
                                    bridge.uiClick(selector = buildJsonObject { put(containsKey, trimmed) })
                                }.getOrNull()
                                if (res2 != null && !res2.isError) res = res2
                            }
                        }
                        if ((res == null || res.isError) && fallbackX != null && fallbackY != null) {
                            val res3 = bridge.uiClick(x = fallbackX, y = fallbackY)
                            if (!res3.isError) usedFallbackPoint = true
                            res3
                        } else {
                            res ?: bridge.uiClick(selector = sel)
                        }
                    }
                }
                if (r.isError) {
                    stepStatus = "真机点击失败：${r.text.take(200)}"
                    stepCandidates = prevCandidates
                    return@launchStepper
                }
                // 记录这一步（真实点过，所以直接作为脚本的一步，保留原始 value、compass 与候选锚点记忆）
                val rememberedOptions = anchorOptions.ifEmpty {
                    buildFallbackAnchorOptions(by, match, value, compass)
                }
                stepEntries = stepEntries + NodeTapStep(
                    id = com.autojs6.studio.model.Ids.nextWith("step"),
                    by = by,
                    value = value,
                    pkg = stepTargetPkg,
                    compass = compass,
                    match = match,
                    anchorOptions = rememberedOptions
                )
                stepLastClickedSelector = by to value
                stepWaitInProgress = true
                stepWaitMaxAttempts = 6
                stepStatus = "✓ 已点「$displayVal」${if (usedFallbackPoint) "（坐标兜底）" else ""}。等待页面变化…"
                // 轮询等待页面稳定：原按钮从屏上消失、新内容出来才算翻页完成。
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
                    val win = runSuspendCatching { withContext(Dispatchers.Default) { bridge.currentWindow() } }.getOrNull()
                    if (win != null && win.packageName.isNotBlank()) lastPkg = win.packageName
                    val dump = runSuspendCatching {
                        withContext(Dispatchers.Default) { bridge.uiDumpSupplemented(maxNodes = 400, maxDepth = 32) }
                    }.getOrNull()
                    if (dump == null) continue
                    lastDump = dump
                    val c = extractAutoCandidates(dump)
                    val stillSame = c.any { it.by == by && it.value == value }
                    if (!stillSame) {
                        cands = c.map { it.by to it.value }
                        break
                    }
                }
                val timedOut = cands == null
                if (timedOut) {
                    val dump = runSuspendCatching {
                        withContext(Dispatchers.Default) { bridge.uiDumpSupplemented(maxNodes = 400, maxDepth = 32) }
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
                // 翻页后同步刷新全量布局框与真机截屏，让一格一格布局范围视图实时跟随
                lastDump?.let { d -> syncStepLayoutSnapshot(d) }
                val freshCandidates = cands.orEmpty()
                stepCandidates = if (timedOut && freshCandidates.isEmpty()) prevCandidates else freshCandidates
                stepWaitNeedsRetry = timedOut
                val locatable = stepLayoutNodes.count { it.locatable }
                val stillThere = freshCandidates.any { (b, v) -> b == by && v == value }
                val pointNote = if (pointX != null) {
                    if (compass.isNotBlank()) "（父容器需寻父，真机按中心坐标触发；生成脚本仍按选择器和 $compass 匹配）"
                    else "（真机按中心坐标触发；生成脚本仍按选择器匹配）"
                } else ""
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
                        bridge.uiDumpSupplemented(maxNodes = 400, maxDepth = 32)
                    }
                    lastDump = dump
                    val current = extractAutoCandidates(dump).map { it.by to it.value }
                    if (current.none { it.first == by && it.second == value }) {
                        fresh = current
                        break
                    }
                }
                lastDump?.let { dump -> syncStepLayoutSnapshot(dump) }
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
        stepPendingWaitAction = null
        stepperInsertWaitSeconds(seconds)
    }

    /** 将一条步骤按 [afterIndex] 插入到指定位置之后（越界或 null 则追加到末尾），并清空定点状态。 */
    internal fun StudioState.insertStepEntry(entry: StepEntry, afterIndex: Int? = stepInsertAfterIndex) {
        val list = stepEntries.toMutableList()
        val insertedAt = if (afterIndex != null && afterIndex in 0 until list.size) {
            list.add(afterIndex + 1, entry)
            afterIndex + 1
        } else {
            list.add(entry)
            list.lastIndex
        }
        stepEntries = list
        stepInsertAfterIndex = null
        val posText = if (afterIndex != null && afterIndex in 0 until list.size - 1) {
            "已在第 ${afterIndex + 1} 步后插入"
        } else {
            "已插入"
        }
        val msg = "✓ $posText：${entry.label}（第 ${insertedAt + 1} 步 / 共 ${stepEntries.size} 步）"
        stepStatus = msg
        toast(msg)
    }

    /** 快捷插入「等 N 秒」：支持指定 [afterIndex] 插在选中步骤之后。 */
    fun StudioState.stepperInsertWaitSeconds(seconds: Int, afterIndex: Int? = stepInsertAfterIndex) {
        val sec = seconds.coerceIn(1, 600)
        val entry: StepEntry = StepTemplates.waitSeconds(com.autojs6.studio.model.Ids.nextWith("step"), sec)
        insertStepEntry(entry, afterIndex)
    }

    /** 打开「等待 N 秒」自定义秒数弹窗，并记住插入位置 [afterIndex]。 */
    fun StudioState.stepperOpenWaitDialogAfter(afterIndex: Int) {
        stepInsertAfterIndex = afterIndex
        stepPendingWaitAction = StepTemplates.byId("wait")
        stepperOpenWaitDialog()
    }

    internal fun StudioState.insertTemplateEntry(action: TemplateActionDef, afterIndex: Int? = stepInsertAfterIndex) {
        val entry: StepEntry = when (action.id) {
            "closeDialogs" -> StepTemplates.closeDialogs(com.autojs6.studio.model.Ids.nextWith("step"))
            "waitCountdown" -> StepTemplates.waitCountdown(com.autojs6.studio.model.Ids.nextWith("step"))
            "ensureForeground" -> StepTemplates.ensureForeground(com.autojs6.studio.model.Ids.nextWith("step"))
            else -> return
        }
        insertStepEntry(entry, afterIndex)
    }

    /** 在指定步骤后（或末尾）插入一条快捷动作（closeDialogs / waitCountdown / ensureForeground）。 */
    fun StudioState.stepperInsertQuickAction(actionId: String, afterIndex: Int? = stepInsertAfterIndex) {
        val action = StepTemplates.byId(actionId) ?: return
        if (action.id == "wait") {
            stepInsertAfterIndex = afterIndex
            stepPendingWaitAction = action
            stepperOpenWaitDialog()
        } else {
            insertTemplateEntry(action, afterIndex)
        }
    }

    /** 在指定步骤后（或末尾）插入画布中已定义的「我的模块」调用步骤。 */
    fun StudioState.stepperInsertModule(moduleId: String, afterIndex: Int? = stepInsertAfterIndex) {
        val mod = repo.current.modules.firstOrNull { it.id == moduleId }
        if (mod == null) {
            toast("未找到该模块，请先在画布顶栏点「+ 模块」创建")
            return
        }
        val entry = TemplateStep(
            id = Ids.nextWith("step"),
            templateId = "module",
            label = "模块：${mod.name}",
            blocks = listOf(
                newBlock(
                    "moduleCall",
                    mapOf("module" to ParamValue.Text(mod.id))
                )
            )
        )
        insertStepEntry(entry, afterIndex)
    }

    /** 构建预览项目；校验失败时保持步骤和当前工程不变。 */
    internal fun StudioState.stepperBuildPreviewProject(): Project? {
        if (stepEntries.isEmpty()) {
            val msg = "还没有任何步骤：先点候选按钮或插模板动作。"
            stepStatus = msg
            stepErrorDialog = msg
            return null
        }
        val needsAppTarget = stepEntries.any { entry ->
            entry is NodeTapStep || entry.toBlocks().any { it.type == "backToApp" || it.type.startsWith("kit") }
        }
        val pkg = stepTargetPkg.ifBlank {
            stepEntries.filterIsInstance<NodeTapStep>()
                .firstNotNullOfOrNull { it.pkg.takeIf { p -> p.isNotBlank() } }
                .orEmpty()
                .also { inferred -> if (inferred.isNotBlank()) stepTargetPkg = inferred }
        }
        if (pkg.isBlank() && needsAppTarget) {
            val msg = "先识别一次目标 App，确定脚本要操作的应用。"
            stepStatus = msg
            stepErrorDialog = msg
            return null
        }
        val label = stepTargetApp.ifBlank { pkg.ifBlank { "分步流程" } }
        val body = mutableListOf<Block>()
        body += newBlock("autoWait")
        if (pkg.isNotBlank()) {
            body += newBlock("launchAndWait", mapOf("pkg" to ParamValue.Text(pkg), "timeout" to ParamValue.Num(10000.0), "bringToFront" to ParamValue.Bool(true)))
            body += newBlock("dismissPopups", mapOf("targets" to ParamValue.Text("跳过, 关闭, 暂不, 以后再说, 取消, 我知道了"), "once" to ParamValue.Bool(false), "maxRounds" to ParamValue.Num(3.0), "timeout" to ParamValue.Num(800.0)))
            body += expandStepEntriesWithGuard(stepEntries, pkg)
            body += newBlock("backToApp", mapOf("pkg" to ParamValue.Text(pkg), "maxTimes" to ParamValue.Num(3.0), "delay" to ParamValue.Num(500.0)))
            body += newBlock("toast", mapOf("text" to ParamValue.Text("交互 · $label 执行完成")))
        } else {
            stepEntries.forEach { body += it.toBlocks() }
        }
        // 若步骤中含 kit* 积木（如 kitBack/kitSwipeUp），必须补齐 kitBoot 初始化，
        // 否则生成的脚本引用 $kit 会在真机运行时报 ReferenceError。
        if (body.any { it.type.startsWith("kit") && it.type != "kitBoot" } && body.none { it.type == "kitBoot" }) {
            val boot = newBlock(
                "kitBoot",
                mapOf(
                    "pkg" to ParamValue.Text(pkg),
                    "name" to ParamValue.Text(label),
                    "maxRuntimeMs" to ParamValue.Num(900_000.0)
                )
            )
            val insertAt = if (body.firstOrNull()?.type == "autoWait") 1 else 0
            body.add(insertAt.coerceIn(0, body.size), boot)
        }
        return Project(
            name = "交互 · $label",
            root = Project.rootBlock().copy(children = mapOf("body" to body)),
            modules = repo.current.modules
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
            val saveResult = platform.saveTextAsResult("${project.name}.js", code, "text/javascript")
            if (saveResult is com.autojs6.studio.platform.SaveFileResult.Failed) {
                stepStatus = "保存失败：${saveResult.message}；步骤和当前工程均保留。"
                toast("保存失败：${saveResult.message}")
                return@launch
            }
            val saved = (saveResult as? com.autojs6.studio.platform.SaveFileResult.Saved)?.name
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
            // C1：保留步骤与锚点记忆，方便继续微调后再次生成
            stepCandidates = emptyList()
            stepStatus = "已保存新脚本：$saved；当前工程未更改，步骤草稿已保留可继续微调。"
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
        clearAiProjectDrafts()
        repo.snapshot("交互式单步生成")
        // 替换主流程时沿用工程身份和草稿。旧工程用名字作键，改名时先给它稳定的创建时间。
        val current = repo.current
        val updated = current.copy(name = project.name, root = project.root,
            createdAt = current.createdAt.takeIf { it > 0 } ?: com.autojs6.studio.platform.nowMillis())
        if (activeDraftKey.isNotEmpty()) activeDraftKey = com.autojs6.studio.runtime.projectKey(updated)
        repo.setProjectDirect(updated)
        refreshAll()
        // C1：不清空 stepEntries，保留锚点记忆
        stepCandidates = emptyList()
        stepPreviewOpen = false
        stepPreviewProject = null
        stepPreviewCode = ""
        stepPreviewFlowCode = ""
        stepPreviewRuntimeCode = ""
        stepPreviewRuntimeLines = 0
        stepPreviewSummary = ""
        stepStatus = "已替换当前工程并生成交互脚本 → 「去运行」试跑；步骤草稿已保留。"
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

    /** 按步骤稳定 id 上下拖动换位，返回是否实际发生了移动（供拖动排序手势使用）。 */
    fun StudioState.stepperShiftById(entryId: String, offset: Int): Boolean {
        val idx = stepEntries.indexOfFirst { it.id == entryId }
        val target = idx + offset
        if (idx !in stepEntries.indices || target !in stepEntries.indices) return false
        val reordered = stepEntries.toMutableList()
        val item = reordered.removeAt(idx)
        reordered.add(target, item)
        stepEntries = reordered
        stepStatus = "已拖动到第 ${target + 1} 步。"
        return true
    }

    /**
     * 将审查生成页监测到的重复步骤序列提取为一个「我的模块」，
     * 并把步骤列表中每一处重复片段原地替换为「模块：XXX」调用步骤。
     */
    fun StudioState.stepperExtractRepeatedToModule(pattern: RepeatedStepPattern): Boolean {
        val sorted = pattern.occurrences
            .filter { it.first >= 0 && it.last < stepEntries.size && !it.isEmpty() }
            .sortedBy { it.first }
        if (sorted.size < 2) return false
        for (i in 1 until sorted.size) {
            if (sorted[i].first <= sorted[i - 1].last) return false
        }
        val firstRange = sorted.first()
        val sampleEntries = stepEntries.subList(firstRange.first, firstRange.last + 1)
        val modBlocks = sampleEntries.flatMap { it.toBlocks() }
        if (modBlocks.isEmpty()) return false

        val mod = repo.addModuleWithBlocks(
            name = pattern.suggestedModuleName,
            blocks = modBlocks,
            desc = "自动从 ${sorted.size} 处重复动作提炼：${pattern.previewSummary}"
        )
        val newEntries = mutableListOf<StepEntry>()
        var cursor = 0
        for (r in sorted) {
            while (cursor < r.first) {
                newEntries += stepEntries[cursor]
                cursor++
            }
            newEntries += TemplateStep(
                id = Ids.nextWith("step"),
                templateId = "module",
                label = "模块：${mod.name}",
                blocks = listOf(newBlock("moduleCall", mapOf("module" to ParamValue.Text(mod.id))))
            )
            cursor = r.last + 1
        }
        while (cursor < stepEntries.size) {
            newEntries += stepEntries[cursor]
            cursor++
        }
        stepEntries = newEntries
        refreshAll()
        val msg = "✓ 已生成模块「${mod.name}」并合并 ${sorted.size} 处重复动作（现共 ${stepEntries.size} 步）"
        stepStatus = msg
        toast(msg)
        return true
    }

    /** 将画布中监测到的重复积木段提取为模块，并把所有重复处替换为调用模块积木（可撤销）。 */
    fun StudioState.extractCanvasRepeatedToModule(pattern: RepeatedBlockPattern): Boolean {
        val mod = repo.extractRangesToModule(
            suggestedName = pattern.suggestedModuleName,
            ranges = pattern.occurrences,
            desc = "自动从 ${pattern.occurrences.size} 处重复积木提炼：${pattern.previewSummary}"
        ) ?: return false
        commit()
        toast("✓ 已提取模块「${mod.name}」并合并 ${pattern.occurrences.size} 处重复积木")
        return true
    }

    /** 清空前要求确认，避免误触丢失已搭建流程。 */
    fun StudioState.stepperClear() {
        if (stepEntries.isEmpty()) return
        stepDiscardConfirmForApp = false
        stepDiscardConfirmOpen = true
    }

    /** 确认清空或切换 App 后丢弃当前步骤。先取消在途步进任务并复位 stepBusy，防止旧任务写回或新 App 静默启动失败。 */
    fun StudioState.stepperConfirmDiscard() {
        if (!stepDiscardConfirmOpen) return
        cancelStepper()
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
    /** 同步刷新可定位列表、全量布局范围节点（含无文案容器）与真机截屏底图。 */
    internal suspend fun StudioState.syncStepLayoutSnapshot(dump: JsonObject) {
        val locatableNodes = parseLayoutNodes(dump)
        val allBounds = parseAllBoundsNodes(dump)
        stepLayoutNodes = locatableNodes
        stepAllBoundsNodes = allBounds
        stepLayoutsText = layoutNodesToText(locatableNodes)
        val (w, h) = inferScreenSize(allBounds, stepScreenWidth, stepScreenHeight)
        stepScreenWidth = w
        stepScreenHeight = h
        // 容错拉取一帧轻量化真机截屏（约 120ms），失败不阻断识别流程（透传 CancellationException）
        val shot = runSuspendCatching {
            withContext(Dispatchers.Default) { bridge.screenCapture(maxWidth = 720, quality = 65) }
        }.getOrNull()
        if (shot != null && shot.base64.isNotBlank()) {
            stepScreenshotBase64 = shot.base64
        }
    }

    /** 仅刷新当前屏幕截图与布局范围框（不改变目标 App）。 */
    fun StudioState.stepperRefreshBoundsShot() {
        if (stepBusy) return
        launchStepper {
            stepStatus = "正在刷新布局范围与截屏…"
            try {
                applyBridgeConfig()
                ensureStepTargetAppFromForeground()
                val dump = withContext(Dispatchers.Default) { bridge.uiDumpSupplemented(maxNodes = 400, maxDepth = 32) }
                syncStepLayoutSnapshot(dump)
                // 刷新拿到的是「当前屏幕」上的节点。若此刻前台已经不是目标 App（点了跳转链接、
                // 被别的应用抢了前台等），继续用这些节点搭步骤会生成「启动 A 却点 B」的脚本。
                // 复用点击路径的目标不一致提示，让用户先确认切换还是切回。
                val fg = runSuspendCatching {
                    withContext(Dispatchers.Default) { bridge.currentWindow() }.packageName.trim()
                }.getOrNull().orEmpty()
                if (fg.isNotBlank() && !StudioAppIds.isStudio(fg) && !fg.startsWith("com.android.systemui")) {
                    if (stepTargetPkg.isNotBlank() && fg != stepTargetPkg) {
                        if (stepTargetMismatchPkg != fg) {
                            val apps = runSuspendCatching { bridge.listApps() }.getOrDefault(emptyList())
                            stepTargetMismatchPkg = fg
                            stepTargetMismatchLabel = apps.firstOrNull { it.first == fg }?.second?.ifBlank { fg } ?: fg
                        }
                    } else {
                        stepTargetMismatchPkg = ""
                        stepTargetMismatchLabel = ""
                    }
                }
                stepStatus = "已刷新：${stepAllBoundsNodes.size} 个布局框（${stepLayoutNodes.count { it.locatable }} 个带文案）。" +
                    if (stepTargetMismatchPkg.isNotBlank()) {
                        " 注意：当前前台是 ${stepTargetMismatchLabel.ifBlank { stepTargetMismatchPkg }}，目标仍是 ${stepTargetApp.ifBlank { stepTargetPkg }}。"
                    } else ""
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                stepStatus = "刷新布局范围失败：${e.message}"
            } finally {
            }
        }
    }

    /** 复制单个节点（或用户当前选中的推荐锚点方案）的 AutoJs6 标准定位代码到剪贴板。 */
    fun StudioState.stepperCopyNodeSelector(node: LayoutNode, proposal: SelectorProposal? = null) {
        val picked = proposal ?: NodeSelectorEngine
            .propose(node, stepAllBoundsNodes.ifEmpty { stepLayoutNodes })
            .firstOrNull()
        val code = picked?.code?.takeIf { it.isNotBlank() } ?: when {
            node.text.isNotBlank() || node.desc.isNotBlank() -> {
                val fn = if (node.text.isNotBlank()) "text" else "desc"
                NodeSelectorEngine.buildLocateCode(fn, node.rawSelectorValue, node.compassPath)
            }
            node.id.isNotBlank() -> {
                val q = com.autojs6.studio.catalog.Js.quote(node.id)
                "let n = id($q).findOne(3000);\nif (n) { n.click(); } else { log(\"未找到要点击的控件\"); }"
            }
            else -> "click(${node.centerX}, ${node.centerY});"
        }
        platform.copyToClipboard(code)
        val label = picked?.title?.takeIf { it.isNotBlank() }
        toast(if (label != null) "已复制「$label」定位代码" else "已复制选择器代码到剪贴板")
    }

    /** 复制指定定位方案代码到剪贴板（供布局范围分析器切换 pN / k / 兄弟 / pickup 方案后一键复制）。 */
    fun StudioState.stepperCopyCode(code: String, label: String = "选择器代码") {
        if (code.isBlank()) return
        platform.copyToClipboard(code)
        toast("已复制$label")
    }

    /**
     * 点击布局范围图中的任意一格：
     *  - 若传入用户点选的推荐锚点 [proposal]（或自动推导出带锚点的方案），严格按该方案的 `by`/`value`/`compass` 记步，避免无文案容器退化为坐标；
     *  - 仅当没有任何可用文字/desc 锚点时，才降级为 `coordClick` 坐标点击。
     */
    fun StudioState.stepperClickLayoutNode(
        node: LayoutNode,
        usePoint: Boolean = false,
        proposal: SelectorProposal? = null
    ) {
        val allNodes = stepAllBoundsNodes.ifEmpty { stepLayoutNodes }
        val allProposals = NodeSelectorEngine.propose(node, allNodes)
        val savedAnchorOptions = proposalsToSavedAnchorOptions(allProposals, node)
        val effectiveProposal = proposal ?: if (!node.locatable) {
            allProposals.firstOrNull()
        } else null
        val resolved = effectiveProposal?.let { resolveStepSelectorFromProposal(it, node) }
        if (resolved != null) {
            val prop = effectiveProposal
            val (by, value, compass) = resolved
            val validBounds = node.hasValidBounds
            // 自身不可点（clickable=false）或带 compass 寻父路径、以及子锚点/兄弟锚点/重名方案：
            // bridge.uiClick(selector) 不会自动执行 compass 寻父，直接点不可点子 TextView 会被目标 App 忽略；
            // 真机点击时按选中节点中心坐标触控触发，记入脚本的步骤仍严格保留 by / value / compass，绝不退化成坐标。
            val useLivePoint = shouldUseCoordinateForLiveClick(
                node = node,
                usePoint = usePoint,
                compass = compass,
                proposal = prop
            )
            val cx = if (useLivePoint && validBounds) node.centerX else null
            val cy = if (useLivePoint && validBounds) node.centerY else null
            val fbX = if (validBounds) node.centerX else null
            val fbY = if (validBounds) node.centerY else null
            val mergedOptions = ensureCurrentInAnchorOptions(savedAnchorOptions, by, "contains", value, compass)
            stepperClickNode(
                by, value,
                pointX = cx, pointY = cy,
                fallbackX = fbX, fallbackY = fbY,
                compass = compass,
                anchorOptions = mergedOptions
            )
            return
        }
        if (node.locatable) {
            val by = node.selectorBy
            val value = node.rawSelectorValue
            val validBounds = node.hasValidBounds
            val useLivePoint = shouldUseCoordinateForLiveClick(
                node = node,
                usePoint = usePoint,
                compass = node.compassPath,
                proposal = null
            )
            val cx = if (useLivePoint && validBounds) node.centerX else null
            val cy = if (useLivePoint && validBounds) node.centerY else null
            val fbX = if (validBounds) node.centerX else null
            val fbY = if (validBounds) node.centerY else null
            val mergedOptions = ensureCurrentInAnchorOptions(savedAnchorOptions, by, "contains", value, node.compassPath)
            stepperClickNode(
                by, value,
                pointX = cx, pointY = cy,
                fallbackX = fbX, fallbackY = fbY,
                compass = node.compassPath,
                anchorOptions = mergedOptions
            )
            return
        }
        if (!node.hasValidBounds) {
            stepStatus = "「${node.shortClass}」没有有效范围，无法点击。"
            return
        }
        if (stepBusy) return
        val x = node.centerX
        val y = node.centerY
        launchStepper {
            stepStatus = "正在按坐标点击 (${x}, ${y})…"
            try {
                applyBridgeConfig()
                ensureStepTargetAppFromForeground()
                val r = withContext(Dispatchers.Default) { bridge.uiClick(x = x, y = y) }
                if (r.isError) {
                    stepStatus = "真机坐标点击失败：${r.text.take(180)}"
                    return@launchStepper
                }
                stepEntries = stepEntries + TemplateStep(
                    id = Ids.nextWith("step"),
                    templateId = "coord",
                    label = "点坐标 ($x, $y) · ${node.shortClass}",
                    blocks = listOf(
                        newBlock(
                            "coordClick",
                            mapOf("x" to ParamValue.Num(x.toDouble()), "y" to ParamValue.Num(y.toDouble()))
                        )
                    )
                )
                kotlinx.coroutines.delay(1500)
                val dump = runSuspendCatching {
                    withContext(Dispatchers.Default) { bridge.uiDumpSupplemented(maxNodes = 400, maxDepth = 32) }
                }.getOrNull()
                if (dump != null) syncStepLayoutSnapshot(dump)
                stepStatus = "✓ 已点坐标 ($x, $y) 并刷新布局范围。"
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                stepStatus = "点击失败：${e.message}"
            } finally {
            }
        }
    }

    /** 打开「插入积木」的积木库选择弹窗（默认追加到末尾）。 */
    fun StudioState.openStepBlockPicker() {
        stepInsertAfterIndex = null
        stepBlockPickerOpen = true
    }

    /** 打开「插入积木」的积木库选择弹窗，选完后插入到第 [afterIndex] 步之后。 */
    fun StudioState.openStepBlockPickerAfter(afterIndex: Int) {
        stepInsertAfterIndex = afterIndex
        stepBlockPickerOpen = true
    }

    fun StudioState.closeStepBlockPicker() {
        stepBlockPickerOpen = false
        stepInsertAfterIndex = null
    }

    /**
     * 从积木库选了一个积木：作为一条「自定义步骤」插入到「已录步骤」（若设置了定点位置则插在该步之后），然后关闭选择弹窗。
     * 生成脚本时这条步骤原样展开成该积木（参数用目录默认值，之后可在画布上再改）。
     */
    fun StudioState.stepperInsertBlock(type: String) {
        val def = Catalog.byType(type) ?: return
        val label = Catalog.cleanName(def).ifBlank { type }
        val entry = TemplateStep(
            id = Ids.nextWith("step"),
            templateId = "custom",
            label = "积木：$label",
            blocks = listOf(newBlock(type))
        )
        stepBlockPickerOpen = false
        insertStepEntry(entry)
        palettePreferences.used(type)
    }

internal fun isSupportedStepSelector(by: String): Boolean = by == "text" || by == "desc"

/**
 * 判断分步搭建下发「真机实时点击」时是否应按节点中心坐标触控触发（记入脚本的步骤仍按选择器+compass 保存）：
 * - 节点自身 `clickable == false` 或需要 `compass` 寻父（如「点击立即返回」父可点 p3）时，
 *   无障碍 `ui_click(selector)` 不会自动寻父，直接点不可点子 TextView 会被目标 App 忽略；
 * - 子锚点、兄弟锚点或同屏重名节点同样需按选中节点中心触发。
 */
internal fun shouldUseCoordinateForLiveClick(
    node: LayoutNode,
    usePoint: Boolean,
    compass: String,
    proposal: SelectorProposal?
): Boolean {
    if (usePoint || !node.clickable || compass.isNotBlank()) return true
    if (proposal == null) return false
    return proposal.strategy.startsWith("child_anchor") ||
        proposal.strategy == "sibling_compass" ||
        !proposal.uniqueOnScreen
}

/**
 * 将推荐锚点方案（[SelectorProposal]）映射为可用于步进记步的 `(by, value, compass)`。
 * 支持 `text`/`desc` 及 `textContains`/`descContains`（[NodeTapStep] 默认按 contains 匹配）。
 */
internal fun resolveStepSelectorFromProposal(
    proposal: SelectorProposal,
    fallbackNode: LayoutNode
): Triple<String, String, String>? {
    if (proposal.value.isBlank()) return null
    return when (proposal.by) {
        "text", "desc" -> Triple(proposal.by, proposal.value, proposal.compass)
        "textContains" -> Triple("text", proposal.value, proposal.compass)
        "descContains" -> Triple("desc", proposal.value, proposal.compass)
        "id" -> if (fallbackNode.locatable) {
            Triple(fallbackNode.selectorBy, fallbackNode.rawSelectorValue, proposal.compass.ifBlank { fallbackNode.compassPath })
        } else null
        else -> null
    }
}

/**
 * 将 `NodeSelectorEngine.propose(...)` 返回的全部推荐方案转为 [SavedAnchorOption] 记忆列表：
 * 保留顺序、过滤不可转成点击步骤的方案，并按 `(by, match, value, compass)` 去重。
 */
internal fun proposalsToSavedAnchorOptions(
    proposals: List<SelectorProposal>,
    fallbackNode: LayoutNode
): List<SavedAnchorOption> {
    val seen = LinkedHashSet<String>()
    val result = mutableListOf<SavedAnchorOption>()
    for (p in proposals) {
        val resolved = resolveStepSelectorFromProposal(p, fallbackNode) ?: continue
        val (by, value, compass) = resolved
        val match = "contains"
        val key = "$by|$match|$value|$compass"
        if (!seen.add(key)) continue
        result += SavedAnchorOption(
            title = p.title,
            strategy = p.strategy,
            by = by,
            match = match,
            value = value,
            compass = compass,
            uniqueOnScreen = p.uniqueOnScreen,
            description = p.description
        )
    }
    return result
}

/** 确保当前选中的方案也在备选记忆列表里（便于用户切换后再切回原方案）。 */
internal fun ensureCurrentInAnchorOptions(
    existing: List<SavedAnchorOption>,
    by: String,
    match: String,
    value: String,
    compass: String
): List<SavedAnchorOption> {
    val normBy = if (by == "desc") "desc" else "text"
    val normMatch = when (match) {
        "eq", "regex", "contains" -> match
        else -> "contains"
    }
    val exists = existing.any {
        it.by == normBy && it.match == normMatch && it.value == value && it.compass == compass
    }
    if (exists) return existing
    val clean = value.trim().ifEmpty { value }
    val curOption = SavedAnchorOption(
        title = "已选方案 · 「$clean」" + if (compass.isNotBlank()) "（$compass）" else "",
        strategy = "selected",
        by = normBy,
        match = normMatch,
        value = value,
        compass = compass,
        uniqueOnScreen = true,
        description = "当时点击记下的定位方案"
    )
    return listOf(curOption) + existing
}

/**
 * 与分步搭建「常用快捷动作」完全重复的积木类型：
 *  - sleep -> 快捷「原地等待 N 秒」
 *  - kitGuard -> 快捷「检测弹窗并关闭」
 *  - kitWaitCountdown -> 快捷「等倒计时归零」
 *  - kitEnsureForeground -> 快捷「防跳出拉回 App」
 */
internal val STEP_ACTION_DEDUP_BLOCK_TYPES = setOf(
    "sleep", "dismissPopups", "backToApp", "kitGuard", "kitWaitCountdown", "kitEnsureForeground"
)

/** 分步生成骨架已自动包在脚本首尾、或在单步列表里插入无意义的脚手架/空壳积木。 */
internal val STEP_ACTION_SCAFFOLD_BLOCK_TYPES = setOf(
    "autoWait", "launchAndWait", "kitBoot", "kitLaunch", "kitFinish", "rawJs", "moduleCall", "funcDef"
)

/** 过滤重复与脚手架积木后的分步补充积木目录（按分类分组，支持中英文模糊搜索）。 */
internal fun stepCatalogBlocksForPicker(
    query: String = ""
): List<Pair<com.autojs6.studio.catalog.Category, List<com.autojs6.studio.catalog.BlockDef>>> {
    val q = query.trim().lowercase()
    return Catalog.CATS.mapNotNull { cat ->
        val defs = Catalog.byCat(cat.id).filter { d ->
            if (d.type in STEP_ACTION_DEDUP_BLOCK_TYPES) return@filter false
            if (d.type in STEP_ACTION_SCAFFOLD_BLOCK_TYPES) return@filter false
            com.autojs6.studio.catalog.BlockSearch.matches(d, q) ||
                cat.name.lowercase().contains(q)
        }
        if (defs.isEmpty()) null else cat to defs
    }
}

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

/**
 * 在「⑤ 审查生成」页原地重选某条点击步骤的锚点方案（记忆功能）：
 * 替换该步的 by / match / value / compass，但完整保留原 anchorOptions 记忆列表方便反复切换。
 */
fun StudioState.stepperSelectStepAnchor(index: Int, option: SavedAnchorOption) {
    val current = stepEntries.getOrNull(index) as? NodeTapStep ?: return
    val normBy = if (option.by == "desc") "desc" else "text"
    val normMatch = when (option.match) {
        "eq", "regex", "contains" -> option.match
        else -> "contains"
    }
    val mergedOptions = ensureCurrentInAnchorOptions(
        current.anchorOptions.ifEmpty { buildFallbackAnchorOptions(current.by, current.match, current.value, current.compass) },
        normBy, normMatch, option.value, option.compass
    )
    val updated = current.copy(
        by = normBy,
        match = normMatch,
        value = option.value,
        compass = option.compass,
        anchorOptions = mergedOptions
    )
    stepEntries = stepEntries.toMutableList().also { it[index] = updated }
    val msg = "✓ 已将第 ${index + 1} 步换为：${updated.label}"
    stepStatus = msg
    toast(msg)
}

/** 在「⑤ 审查生成」页手动微调某条点击步骤的定位方式、匹配模式、文案或寻父路径。 */
fun StudioState.stepperUpdateNodeTapStep(
    index: Int,
    by: String,
    match: String,
    value: String,
    compass: String
) {
    val trimmedVal = value.trim()
    if (trimmedVal.isEmpty()) {
        toast("定位文案不能为空")
        return
    }
    val current = stepEntries.getOrNull(index) as? NodeTapStep ?: return
    val normBy = if (by == "desc") "desc" else "text"
    val normMatch = when (match) {
        "eq", "regex", "contains" -> match
        else -> "contains"
    }
    val normCompass = compass.trim()
    val mergedOptions = ensureCurrentInAnchorOptions(
        current.anchorOptions.ifEmpty { buildFallbackAnchorOptions(current.by, current.match, current.value, current.compass) },
        normBy, normMatch, trimmedVal, normCompass
    )
    val updated = current.copy(
        by = normBy,
        match = normMatch,
        value = trimmedVal,
        compass = normCompass,
        anchorOptions = mergedOptions
    )
    stepEntries = stepEntries.toMutableList().also { it[index] = updated }
    val msg = "✓ 已更新第 ${index + 1} 步：${updated.label}"
    stepStatus = msg
    toast(msg)
}

/**
 * 将任意 [Project]（画布 / 模板 / 示例 / JS 脚本导入结果）导入到「分步搭建」中进行可视化编辑：
 * - 还原目标 App 与全部步骤（点击步骤附带可切换锚点方案）；
 * - 自动定位到阶段 5「⑤ 审查生成」，可直接重选锚点、增删排序，也可切回「③ 选择节点」继续追加。
 */
fun StudioState.stepperImportProject(
    project: Project,
    sourceLabel: String,
    enterGuide: Boolean = true
): Int {
    val bundle = projectToStepEntries(project, sourceLabel)
    if (bundle.entries.isEmpty()) {
        val msg = "「${bundle.sourceName}」中没有可导入的步骤"
        stepStatus = msg
        toast(msg)
        return 0
    }
    stepEntries = bundle.entries
    if (bundle.targetPkg.isNotBlank()) stepTargetPkg = bundle.targetPkg
    if (bundle.targetApp.isNotBlank()) {
        stepTargetApp = bundle.targetApp
    } else if (bundle.targetPkg.isNotBlank() && stepTargetApp.isBlank()) {
        stepTargetApp = bundle.targetPkg
    }
    stepTargetMismatchPkg = ""
    stepTargetMismatchLabel = ""
    stepErrorDialog = ""
    stepWizardStage = 4
    val tapCount = bundle.entries.count { it is NodeTapStep }
    val msg = if (tapCount > 0) {
        "✓ 已从「${bundle.sourceName}」导入 ${bundle.entries.size} 步（含 $tapCount 条可换锚点点击），可直接在下方重选锚点或继续录新步。"
    } else {
        "✓ 已从「${bundle.sourceName}」导入 ${bundle.entries.size} 步，可调整顺序、增删动作或继续录新步。"
    }
    stepStatus = msg
    if (enterGuide) {
        showTemplatePicker = false
        if (overlay == Overlay.GUIDE) overlay = Overlay.NONE
        openStepBuilder()
    }
    toast("已导入「${bundle.sourceName}」到分步搭建（${bundle.entries.size} 步）")
    return bundle.entries.size
}

/** 从当前画布工程导入到分步搭建编辑。 */
fun StudioState.stepperImportFromCurrentCanvas(): Int {
    val name = repo.current.name.ifBlank { "当前画布" }
    return stepperImportProject(repo.current, "画布：$name")
}

/** 从模板库直接导入指定模板到分步搭建编辑。 */
fun StudioState.stepperImportFromTemplate(template: Template): Int {
    showTemplatePicker = false
    return stepperImportProject(template.build(), "模板：${template.title}")
}

/** 直接解析一段 AutoJs6 JS 文本并导入到分步搭建编辑。 */
fun StudioState.stepperImportFromJsText(
    jsCode: String,
    sourceName: String = "导入脚本",
    enterGuide: Boolean = true
): Int {
    if (jsCode.isBlank()) {
        toast("脚本内容为空，无法导入")
        return 0
    }
    val result = try {
        com.autojs6.studio.importer.ScriptImporter.import(jsCode, sourceName)
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (e: Exception) {
        val msg = "解析脚本失败：${e.message ?: e::class.simpleName}"
        stepStatus = msg
        toast(msg)
        return 0
    }
    if (result.total == 0) {
        toast("这个脚本里没有可导入的步骤")
        return 0
    }
    return stepperImportProject(result.project, "脚本：$sourceName", enterGuide = enterGuide)
}

/** 弹出文件选择器，从本地 `.js` / `.json` 脚本或工程文件直接导入到分步搭建编辑。 */
fun StudioState.stepperImportFromLocalScript() {
    scope.launch {
        val opened = platform.openTextFileResult(listOf("js", "json", "txt"))
        if (opened is com.autojs6.studio.platform.OpenFileResult.Failed) { toast("打开文件失败：${opened.message}"); return@launch }
        val (fileName, content) = (opened as? com.autojs6.studio.platform.OpenFileResult.Opened)
            ?.let { it.name to it.content } ?: return@launch
        val name = fileName.substringBeforeLast('.').ifBlank { "本地脚本" }
        if (fileName.endsWith(".json", ignoreCase = true)) {
            val parsed = try {
                com.autojs6.studio.importer.FlowIrImporter.tryImport(content, name)?.project
                    ?: com.autojs6.studio.model.LenientProject.strictOrLenientProject(content) ?: error("不是可识别的工程文件")
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                toast("解析工程 JSON 失败：${e.message ?: e::class.simpleName}")
                return@launch
            }
            stepperImportProject(parsed, "工程：$name")
        } else {
            stepperImportFromJsText(content, name)
        }
    }
}

/** 将分步搭建中的真机按键控制转换为可落盘的脚本步骤（护栏工程中返回键走 kitBack，自动清缓存并关挽留弹窗）。 */
internal fun buildControlKeyStep(key: String): TemplateStep {
    val id = Ids.nextWith("step")
    return when (key) {
        "back" -> TemplateStep(
            id = id,
            templateId = "deviceControl",
            label = "控键 · 护栏返回",
            blocks = listOf(newBlock("kitBack", mapOf("dismissLeave" to ParamValue.Bool(true))))
        )
        "home" -> TemplateStep(
            id = id,
            templateId = "deviceControl",
            label = "控键 · 回到桌面",
            blocks = listOf(newBlock("pressHome"))
        )
        "notifications" -> TemplateStep(
            id = id,
            templateId = "deviceControl",
            label = "控键 · 打开通知栏",
            blocks = listOf(newBlock("pressKey", mapOf("key" to ParamValue.Text("notifications"))))
        )
        "recents" -> TemplateStep(
            id = id,
            templateId = "deviceControl",
            label = "控键 · 最近任务",
            blocks = listOf(newBlock("pressKey", mapOf("key" to ParamValue.Text("recents"))))
        )
        else -> TemplateStep(
            id = id,
            templateId = "deviceControl",
            label = "控键 · $key",
            blocks = listOf(newBlock("pressKey", mapOf("key" to ParamValue.Text(key))))
        )
    }
}

/** 将分步搭建中的页面下滑/上滑控制转换为护栏脚本步骤（走 $kit.swipe / $kit.swipePx，自动清空控件树缓存）。 */
internal fun buildControlScrollStep(
    scrollDown: Boolean,
    screenWidth: Int = 1080,
    screenHeight: Int = 2400
): TemplateStep {
    val id = Ids.nextWith("step")
    return if (scrollDown) {
        TemplateStep(
            id = id,
            templateId = "deviceControl",
            label = "手势 · 护栏页面下滑",
            blocks = listOf(newBlock("kitSwipeUp"))
        )
    } else {
        val w = screenWidth.coerceAtLeast(320)
        val h = screenHeight.coerceAtLeast(480)
        val x = (w / 2).toDouble()
        val y1 = (h * 0.32).toInt().toDouble()
        val y2 = (h * 0.72).toInt().toDouble()
        TemplateStep(
            id = id,
            templateId = "deviceControl",
            label = "手势 · 护栏页面上滑",
            blocks = listOf(
                newBlock(
                    "kitSwipe",
                    mapOf(
                        "x1" to ParamValue.Num(x),
                        "y1" to ParamValue.Num(y1),
                        "x2" to ParamValue.Num(x),
                        "y2" to ParamValue.Num(y2),
                        "dur" to ParamValue.Num(320.0)
                    )
                )
            )
        )
    }
}

private val RETURN_BUTTON_RE = Regex("立即返回|点击立即返回|已完成.*返回|返回领奖")
private val DWELL_SEC_RE = Regex("(?:浏览|观看|停留|剩余)[^\\d]{0,6}(\\d{1,3})\\s*[秒sS]|(\\d{1,3})\\s*[秒sS]")

/**
 * 展开步进录制步骤为护栏积木：
 * 若前一步刚点进浏览任务、紧接着直接点击「立即返回 / 点击立即返回」且中间缺少倒计时等待，
 * 自动改用 `kitWaitCountdown`（轮询倒计时归零 + 2s 余量并自动点击「立即返回」，失败自动 `backToBean`），
 * 避免真机刚进落地页就死等「立即返回」12s 超时或被判浏览时长不足。
 */
internal fun expandStepEntriesWithGuard(entries: List<StepEntry>, targetPkg: String = ""): List<Block> {
    val out = mutableListOf<Block>()
    var hasDwellSinceLastTap = false
    var lastTapText = ""
    for (entry in entries) {
        val rawBlocks = entry.toBlocks()
        val blocks = if (targetPkg.isNotBlank()) {
            rawBlocks.map { b ->
                if (b.type == "backToApp" && b.params["pkg"]?.asText().isNullOrBlank()) {
                    b.copy(params = b.params + ("pkg" to ParamValue.Text(targetPkg)))
                } else b
            }
        } else rawBlocks
        if (entry is NodeTapStep && RETURN_BUTTON_RE.containsMatchIn(entry.value) && !hasDwellSinceLastTap && lastTapText.isNotBlank()) {
            val dwell = DWELL_SEC_RE.find(lastTapText)?.let { m ->
                (m.groupValues[1].ifBlank { m.groupValues[2] }).toIntOrNull()
            }?.coerceIn(3, 60) ?: 12
            out += newBlock("sleep", mapOf("ms" to ParamValue.Num(((dwell + 2) * 1000).toDouble())))
            out += blocks
            hasDwellSinceLastTap = true
            lastTapText = ""
            continue
        }
        out += blocks
        if (entry is NodeTapStep) {
            hasDwellSinceLastTap = false
            lastTapText = entry.value
        } else {
            val hasWait = blocks.any { b ->
                b.type == "kitWaitCountdown" ||
                    (b.type == "sleep" && (b.params["ms"]?.asNumber() ?: 0.0) >= 5000.0)
            }
            if (hasWait) hasDwellSinceLastTap = true
        }
    }
    return out
}

/** 将最近任务切换转换为脚本步骤：拿到真实包名优先生成 launchPackage，否则退回任务键+点击任务名。 */
internal fun buildControlSwitchAppStep(title: String, packageName: String = ""): TemplateStep {
    val id = Ids.nextWith("step")
    val pkg = packageName.trim()
    val blocks = if (pkg.isNotBlank() && !StudioAppIds.isStudio(pkg)) {
        listOf(
            newBlock(
                "launchPackage",
                mapOf(
                    "pkg" to ParamValue.Text(pkg),
                    "wait" to ParamValue.Num(1500.0)
                )
            )
        )
    } else {
        listOf(
            newBlock("pressKey", mapOf("key" to ParamValue.Text("recents"))),
            newBlock("sleep", mapOf("ms" to ParamValue.Num(500.0))),
            newBlock(
                "kitClick",
                mapOf(
                    "by" to ParamValue.Text("text"),
                    "match" to ParamValue.Text("contains"),
                    "value" to ParamValue.Text(title)
                )
            )
        )
    }
    return TemplateStep(
        id = id,
        templateId = "deviceControl",
        label = "切换 · $title",
        blocks = blocks
    )
}

/** 分步搭建浮窗中的按键控制：真机执行 → 按需记入脚本步骤 → 自动刷新前台与布局范围。 */
fun StudioState.stepperQuickPressKey(
    key: String,
    label: String,
    recordToScript: Boolean = true
) {
    launchQuickControl {
        quickControlStatus = "正在执行：$label…"
        stepStatus = "真机控制：$label…"
        try {
            applyBridgeConfig()
            val res = withContext(Dispatchers.Default) { bridge.uiPressKey(key) }
            if (res.isError) {
                quickControlStatus = "$label 失败：${res.text.take(120)}"
                stepStatus = quickControlStatus
                return@launchQuickControl
            }
            if (recordToScript) {
                val entry = buildControlKeyStep(key)
                stepEntries = stepEntries + entry
            }
            delay(650)
            val win = runSuspendCatching { withContext(Dispatchers.Default) { bridge.currentWindow() } }.getOrNull()
            if (win != null) {
                quickControlForeground = listOf(win.packageName, win.activityName)
                    .filter { it.isNotBlank() }.joinToString("\n")
                if (stepTargetPkg.isBlank() && win.packageName.isNotBlank() && !StudioAppIds.isStudio(win.packageName)) {
                    stepTargetPkg = win.packageName
                }
            }
            if (stepWizardStage == 2 || stepAllBoundsNodes.isNotEmpty()) {
                val dump = runSuspendCatching {
                    withContext(Dispatchers.Default) { bridge.uiDumpSupplemented(maxNodes = 400, maxDepth = 32) }
                }.getOrNull()
                if (dump != null) syncStepLayoutSnapshot(dump)
            }
            val msg = if (recordToScript) {
                "✓ 已执行并记入脚本：$label（共 ${stepEntries.size} 步）"
            } else {
                "✓ 已执行：$label（未记入脚本）"
            }
            quickControlStatus = msg
            stepStatus = msg
            toast(msg)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            quickControlStatus = "$label 失败：${e.message}"
            stepStatus = quickControlStatus
        }
    }
}

/** 分步搭建浮窗中的上下滑动控制：真机执行 → 按需记入脚本步骤 → 自动刷新布局范围。 */
fun StudioState.stepperQuickScroll(
    scrollDown: Boolean,
    label: String,
    recordToScript: Boolean = true
) {
    launchQuickControl {
        quickControlStatus = "正在执行：$label…"
        stepStatus = "真机控制：$label…"
        try {
            applyBridgeConfig()
            val res = withContext(Dispatchers.Default) { bridge.scrollPageVertically(scrollDown) }
            if (res.isError) {
                quickControlStatus = "$label 失败：${res.text.take(120)}"
                stepStatus = quickControlStatus
                return@launchQuickControl
            }
            if (recordToScript) {
                val entry = buildControlScrollStep(
                    scrollDown = scrollDown,
                    screenWidth = stepScreenWidth,
                    screenHeight = stepScreenHeight
                )
                stepEntries = stepEntries + entry
            }
            delay(650)
            val win = runSuspendCatching { withContext(Dispatchers.Default) { bridge.currentWindow() } }.getOrNull()
            if (win != null) {
                quickControlForeground = listOf(win.packageName, win.activityName)
                    .filter { it.isNotBlank() }.joinToString("\n")
                if (stepTargetPkg.isBlank() && win.packageName.isNotBlank() && !StudioAppIds.isStudio(win.packageName)) {
                    stepTargetPkg = win.packageName
                }
            }
            if (stepWizardStage == 2 || stepAllBoundsNodes.isNotEmpty()) {
                val dump = runSuspendCatching {
                    withContext(Dispatchers.Default) { bridge.uiDumpSupplemented(maxNodes = 400, maxDepth = 32) }
                }.getOrNull()
                if (dump != null) syncStepLayoutSnapshot(dump)
            }
            val msg = if (recordToScript) {
                "✓ 已执行并记入脚本：$label（共 ${stepEntries.size} 步）"
            } else {
                "✓ 已执行：$label（未记入脚本）"
            }
            quickControlStatus = msg
            stepStatus = msg
            toast(msg)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            quickControlStatus = "$label 失败：${e.message}"
            stepStatus = quickControlStatus
        }
    }
}

/** 分步搭建浮窗中的最近任务切换：点击任务卡片 → 按需记入脚本步骤 → 自动刷新布局范围。 */
fun StudioState.stepperPickQuickRecentTask(
    title: String,
    recordToScript: Boolean = true
) {
    launchQuickControl {
        quickControlStatus = "正在切换到 $title…"
        stepStatus = "真机控制：切换到 $title…"
        try {
            applyBridgeConfig()
            withContext(Dispatchers.Default) { bridge.clickRecentTask(title) }
            quickRecentsOpen = false
            quickRecentTasks = emptyList()
            delay(700)
            val win = runSuspendCatching { withContext(Dispatchers.Default) { bridge.currentWindow() } }.getOrNull()
            val pkg = win?.packageName.orEmpty()
            if (win != null) {
                quickControlForeground = listOf(win.packageName, win.activityName)
                    .filter { it.isNotBlank() }.joinToString("\n")
                if (stepTargetPkg.isBlank() && pkg.isNotBlank() && !StudioAppIds.isStudio(pkg)) {
                    stepTargetPkg = pkg
                }
            }
            if (recordToScript) {
                val entry = buildControlSwitchAppStep(title, pkg)
                stepEntries = stepEntries + entry
            }
            if (stepWizardStage == 2 || stepAllBoundsNodes.isNotEmpty()) {
                val dump = runSuspendCatching {
                    withContext(Dispatchers.Default) { bridge.uiDumpSupplemented(maxNodes = 400, maxDepth = 32) }
                }.getOrNull()
                if (dump != null) syncStepLayoutSnapshot(dump)
            }
            val msg = if (recordToScript) {
                "✓ 已切换到「$title」并记入脚本（共 ${stepEntries.size} 步）"
            } else {
                "✓ 已切换到「$title」（未记入脚本）"
            }
            quickControlStatus = msg
            stepStatus = msg
            toast(msg)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            quickControlStatus = "切换到 $title 失败：${e.message}"
            stepStatus = quickControlStatus
        }
    }
}
