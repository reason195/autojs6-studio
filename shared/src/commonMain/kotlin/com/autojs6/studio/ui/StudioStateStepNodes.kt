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

// 分步搭建：画布/布局刷新、积木选择与锚点计算（从 StudioStateStep.kt 拆出）。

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

