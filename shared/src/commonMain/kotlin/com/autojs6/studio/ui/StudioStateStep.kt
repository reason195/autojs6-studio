package com.autojs6.studio.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import com.autojs6.studio.catalog.CodeGen
import com.autojs6.studio.config.StudioAppIds
import com.autojs6.studio.model.ParamValue
import com.autojs6.studio.model.Block
import com.autojs6.studio.model.Project
import com.autojs6.studio.model.newBlock
import com.autojs6.studio.step.StepEntry
import com.autojs6.studio.step.StepTemplates
import com.autojs6.studio.step.TemplateActionDef
import com.autojs6.studio.step.NodeTapStep
import com.autojs6.studio.step.RepeatedBlockPattern
import com.autojs6.studio.step.detectRepeatedBlockPatterns
import com.autojs6.studio.step.RepeatedStepPattern
import com.autojs6.studio.step.SavedAnchorOption
import com.autojs6.studio.step.TemplateStep
import com.autojs6.studio.step.buildFallbackAnchorOptions
import com.autojs6.studio.model.Ids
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
    /** 大工程的提示是后台算的，[shown] 里的位置可能已经过期；这里按当前画布重新定位，找不到就不动。 */
    fun StudioState.extractCanvasRepeatedToModule(shown: RepeatedBlockPattern): Boolean {
        val pattern = detectRepeatedBlockPatterns(repo.scopeList()).firstOrNull { it.signature == shown.signature }
        val mod = pattern?.let {
            repo.extractRangesToModule(
                suggestedName = it.suggestedModuleName,
                ranges = it.occurrences,
                desc = "自动从 ${it.occurrences.size} 处重复积木提炼：${it.previewSummary}"
            )
        }
        if (mod == null) {
            toast("画布已经变化，没有提取。请等提示更新后再试")
            return false
        }
        commit()
        toast("✓ 已提取模块「${mod.name}」并合并 ${pattern.occurrences.size} 处重复积木")
        return true
    }

// 其余分步搭建逻辑已拆至 StudioStateStepNodes.kt 与 StudioStateStepControls.kt。
