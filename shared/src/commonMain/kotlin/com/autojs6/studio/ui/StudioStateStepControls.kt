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

// 分步搭建：阶段切换、脚本导入与快捷控制动作（从 StudioStateStep.kt 拆出）。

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

internal val RETURN_BUTTON_RE = Regex("立即返回|点击立即返回|已完成.*返回|返回领奖")
internal val DWELL_SEC_RE = Regex("(?:浏览|观看|停留|剩余)[^\\d]{0,6}(\\d{1,3})\\s*[秒sS]|(\\d{1,3})\\s*[秒sS]")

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
