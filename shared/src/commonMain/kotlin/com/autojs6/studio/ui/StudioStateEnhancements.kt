package com.autojs6.studio.ui

import com.autojs6.studio.bridge.SelectorDialectTranslator
import com.autojs6.studio.catalog.CodeGen
import com.autojs6.studio.diagnose.Diagnose
import com.autojs6.studio.diagnose.Issue
import com.autojs6.studio.importer.ScriptImporter
import com.autojs6.studio.security.Redaction
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put

/**
 * AutoJs6 6.8.x 生态深度集成：
 *  1) 一键开启无障碍（device_ensure_accessibility）并刷新设备/插件状态；
 *  2) 选择器真机排查（ui_explain_selector），直观定位匹配/不匹配原因；
 *  3) 阶段 3 YOLO 目标检测辅助（yolo_detect），在无控件树页面直接画出识别框；
 *  4) 设备工作区脚本双向同步（files_list / files_read / files_write / script_run_file + AST 转积木）；
 *  5) 真机离线文档插件资源查询（MCP resources/list / resources/templates/list / resources/read）。
 */

fun StudioState.ensureDeviceAccessibility() {
    if (accessibilityFixBusy) return
    val targetNorm = normUrl(bridgeUrl)
    applyBridgeConfig()
    accessibilityFixBusy = true
    scope.launch {
        try {
            val res = withContext(Dispatchers.Default) { bridge.ensureAccessibility() }
            if (normUrl(bridgeUrl) != targetNorm) return@launch
            appendDevice("ok", "已请求开启无障碍：${res.text.ifBlank { "完成" }}")
            delay(800)
            val info = withContext(Dispatchers.Default) { bridge.deviceInfo() }
            if (normUrl(bridgeUrl) != targetNorm) return@launch
            deviceInfo = info
            deviceStatusText = "真机：${info.label}"
            deviceStatusLevel = "ok"
            recomputeDiag()
            toast(if (info.accessibilityReady) "✓ 无障碍服务已开启" else "已请求开启，请在手机上确认无障碍开关")
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            if (normUrl(bridgeUrl) != targetNorm) return@launch
            val msg = "开启无障碍失败：${safeErrorMessage(e)}"
            appendDevice("error", msg)
            toast(msg)
        } finally {
            accessibilityFixBusy = false
        }
    }
}

fun StudioState.explainLayoutNode(node: LayoutNode) {
    if (node.isVisualOnly) {
        stepExplainResult = "该框来自 YOLO 视觉检测，不属于无障碍节点，请直接按坐标 (${node.centerX}, ${node.centerY}) 点击"
        return
    }
    val sel = when {
        node.text.isNotBlank() -> buildJsonObject { put("text", node.text) }
        node.desc.isNotBlank() -> buildJsonObject { put("desc", node.desc) }
        node.id.isNotBlank() -> buildJsonObject { put("id", node.id) }
        else -> {
            stepExplainResult = "该节点没有 text / desc / id，仅支持坐标点击 (${node.centerX}, ${node.centerY})"
            return
        }
    }
    explainSelectorOnDevice(sel, forPicker = false)
}

fun StudioState.explainSelectorPair(by: String, value: String) {
    if (by.isBlank() || value.isBlank()) {
        pickerExplainResult = "选择器缺少定位方式或定位值"
        return
    }
    explainSelectorOnDevice(SelectorDialectTranslator.toBridgeSelector(by, value), forPicker = true)
}

internal fun StudioState.explainSelectorOnDevice(selector: JsonObject, forPicker: Boolean = false) {
    val targetNorm = normUrl(bridgeUrl)
    applyBridgeConfig()
    explainJob?.cancel()
    if (forPicker) {
        pickerExplainBusy = true
        pickerExplainResult = "正在真机诊断选择器 $selector …"
    } else {
        stepExplainResult = "正在真机诊断选择器 $selector …"
    }
    explainJob = scope.launch {
        try {
            val raw = withContext(Dispatchers.Default) { bridge.explainSelector(selector) }
            if (normUrl(bridgeUrl) != targetNorm) return@launch
            val formatted = formatExplainSelectorResult(raw)
            if (forPicker) {
                pickerExplainResult = formatted
            } else {
                stepExplainResult = formatted
                if (stepWizardStage == 2) stepStatus = formatted
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            if (normUrl(bridgeUrl) != targetNorm) return@launch
            val errMsg = "选择器诊断失败：${safeErrorMessage(e)}"
            if (forPicker) pickerExplainResult = errMsg else stepExplainResult = errMsg
        } finally {
            if (forPicker && explainJob === coroutineContext[kotlinx.coroutines.Job]) pickerExplainBusy = false
        }
    }
}

internal fun formatExplainSelectorResult(raw: String): String {
    val trimmed = raw.trim()
    if (!trimmed.startsWith("{")) return trimmed.take(360)
    val obj = runCatching { kotlinx.serialization.json.Json.parseToJsonElement(trimmed) as? JsonObject }.getOrNull()
        ?: return trimmed.take(360)
    val count = (obj["matchCount"] ?: obj["count"])?.let { (it as? JsonPrimitive)?.intOrNull }
    val reason = (obj["summary"] ?: obj["explanation"] ?: obj["reason"] ?: obj["message"])
        ?.let { (it as? JsonPrimitive)?.contentOrNull }.orEmpty()
    val candidates = (obj["nearMisses"] ?: obj["nearMatches"] ?: obj["hints"] ?: obj["details"])?.toString().orEmpty()
    return buildString {
        if (count != null) append("真机当前命中 $count 个节点")
        if (reason.isNotBlank()) {
            if (isNotEmpty()) append(" · ")
            append(reason)
        }
        if (isEmpty()) append(trimmed.take(260))
        else if (candidates.isNotBlank() && length < 220) {
            append(" | 参考：").append(candidates.take(140))
        }
    }
}

/** 分步搭建阶段 2/3：调用 YOLO 插件检测屏幕视觉目标，叠加到布局范围画布（走 launchStepper 统一互斥与取消）。 */
fun StudioState.stepperRunYoloDetect() {
    if (stepYoloBusy || stepBusy) return
    val modelDir = stepYoloModelDir.trim().ifBlank { "models/yolo11n" }
    val targetNorm = normUrl(bridgeUrl)
    applyBridgeConfig()
    stepBusy = true
    stepYoloBusy = true
    stepStatus = "正在运行 YOLO 目标检测（模型：$modelDir）…"
    val myToken = stepperToken + 1
    launchStepper {
        try {
            val obj = withContext(Dispatchers.Default) { bridge.yoloDetect(model = modelDir) }
            if (normUrl(bridgeUrl) != targetNorm) return@launchStepper
            val dets = parseYoloDetectionsAsLayoutNodes(obj)
            if (dets.isEmpty()) {
                stepStatus = "YOLO 未检测到目标（模型：$modelDir；若为自定义图标请切换对应模型或调低置信度）"
                toast("YOLO 未检测到目标")
                return@launchStepper
            }
            // 合入步进展示（去重保留原有控件树，叠加 YOLO 识别框方便直接点选坐标）
            val withoutOldYolo = stepAllBoundsNodes.filterNot { it.isVisualOnly }
            stepAllBoundsNodes = withoutOldYolo + dets
            // 同时刷新底图截屏保证对齐（透传 CancellationException）
            val shot = runSuspendCatching {
                withContext(Dispatchers.Default) { bridge.screenCapture(maxWidth = 720, quality = 65) }
            }.getOrNull()
            if (shot != null && shot.base64.isNotBlank()) stepScreenshotBase64 = shot.base64
            stepStatus = "✓ YOLO（$modelDir）检测到 ${dets.size} 个视觉目标，已叠加入布局范围画布"
            toast("YOLO 检测到 ${dets.size} 个目标")
            if (stepWizardStage == 1 || stepWizardStage == 2) stepperGoToStage(2)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            if (normUrl(bridgeUrl) != targetNorm) return@launchStepper
            stepStatus = "YOLO 检测失败（$modelDir）：${safeErrorMessage(e)}"
            toast(stepStatus)
        } finally {
            if (stepperToken == myToken) {
                stepYoloBusy = false
                stepBusy = false
            }
        }
    }
}

private val YOLO_TEXT_LINE_RE = Regex("""^\s*(.+?)\s+([0-9]+(?:\.[0-9]+)?)\s+\[\s*(-?\d+(?:\.\d+)?)\s*,\s*(-?\d+(?:\.\d+)?)\s*,\s*(-?\d+(?:\.\d+)?)\s*,\s*(-?\d+(?:\.\d+)?)\s*]\s*$""")

internal fun parseYoloDetectionsAsLayoutNodes(root: JsonObject): List<LayoutNode> {
    val arr = (root["detections"] as? JsonArray) ?: (root["results"] as? JsonArray)
    if (arr != null) {
        return arr.mapNotNull { el ->
            val o = el as? JsonObject ?: return@mapNotNull null
            val label = (o["label"] ?: o["className"] ?: o["name"])?.let { (it as? JsonPrimitive)?.contentOrNull }.orEmpty()
            val conf = (o["confidence"] ?: o["score"])?.let { (it as? JsonPrimitive)?.doubleOrNull } ?: 0.0
            val box = (o["bounds"] as? JsonObject) ?: (o["box"] as? JsonObject) ?: o
            val l = (box["left"] ?: box["x1"])?.let { (it as? JsonPrimitive)?.intOrNull } ?: return@mapNotNull null
            val t = (box["top"] ?: box["y1"])?.let { (it as? JsonPrimitive)?.intOrNull } ?: return@mapNotNull null
            val r = (box["right"] ?: box["x2"])?.let { (it as? JsonPrimitive)?.intOrNull } ?: return@mapNotNull null
            val b = (box["bottom"] ?: box["y2"])?.let { (it as? JsonPrimitive)?.intOrNull } ?: return@mapNotNull null
            if (r <= l || b <= t) return@mapNotNull null
            val pct = (conf * 100).toInt().coerceIn(0, 100)
            LayoutNode(
                depth = 99,
                className = "YOLO:$label",
                text = "",
                desc = "YOLO:${label.ifBlank { "obj" }} ($pct%)",
                id = "",
                clickable = false,
                left = l,
                top = t,
                right = r,
                bottom = b
            )
        }
    }
    // 兼容 AutoJs6 6.8.x yolo_detect MCP 返回的多行纯文本格式：
    // "4 detections\nrefrigerator 0.76 [0, 0, 1077, 2363]\nperson 0.67 [864, 682, 1017, 993]"
    val rawText = (root["rawText"] as? JsonPrimitive)?.contentOrNull.orEmpty()
    if (rawText.isBlank()) return emptyList()
    return rawText.lineSequence().mapNotNull { line ->
        val m = YOLO_TEXT_LINE_RE.matchEntire(line) ?: return@mapNotNull null
        val label = m.groupValues[1].trim()
        val conf = m.groupValues[2].toDoubleOrNull() ?: 0.0
        val l = m.groupValues[3].toDoubleOrNull()?.toInt() ?: return@mapNotNull null
        val t = m.groupValues[4].toDoubleOrNull()?.toInt() ?: return@mapNotNull null
        val r = m.groupValues[5].toDoubleOrNull()?.toInt() ?: return@mapNotNull null
        val b = m.groupValues[6].toDoubleOrNull()?.toInt() ?: return@mapNotNull null
        if (r <= l || b <= t) return@mapNotNull null
        val pct = (conf * 100).toInt().coerceIn(0, 100)
        LayoutNode(
            depth = 99,
            className = "YOLO:$label",
            text = "",
            desc = "YOLO:${label.ifBlank { "obj" }} ($pct%)",
            id = "",
            clickable = false,
            left = l,
            top = t,
            right = r,
            bottom = b
        )
    }.toList()
}

private val UNSAFE_FILENAME_RE = Regex("""[\\/:*?"<>|\s]+""")
private val SKIPPED_SCAN_DIRS = setOf("node_modules", "build", ".git", ".gradle", ".logs")
private const val MAX_FALLBACK_SUBDIRS = 30

internal data class DeviceScriptsScanResult(
    val scripts: List<com.autojs6.studio.bridge.DeviceScriptEntry>,
    val rootCount: Int,
    val truncated: Boolean = false
)

internal fun normalizeDeviceScriptPath(raw: String): String {
    var p = raw.trim().replace('\\', '/')
    while (p.startsWith("./")) p = p.removePrefix("./")
    return p
}

internal fun filterDeviceJsScripts(
    entries: List<com.autojs6.studio.bridge.DeviceScriptEntry>
): List<com.autojs6.studio.bridge.DeviceScriptEntry> =
    entries
        .asSequence()
        .filter { !it.isDir }
        .map { entry ->
            val normPath = normalizeDeviceScriptPath(entry.path)
            val normName = entry.name.ifBlank { normPath.substringAfterLast('/') }
            entry.copy(name = normName, path = normPath)
        }
        .filter { it.path.isNotBlank() && it.path.endsWith(".js", ignoreCase = true) }
        .distinctBy { it.path }
        .sortedWith(
            compareBy<com.autojs6.studio.bridge.DeviceScriptEntry>(
                { it.path.contains('/') },
                { it.path.lowercase() }
            )
        )
        .toList()

/**
 * 扫描手机 AutoJs6 工作区 `.js` 脚本：
 *  1) 先非递归读取根目录（`recursive=false`），确保根目录脚本绝不会被大子目录的 DFS 截断挤掉；
 *  2) 若存在子目录，再尝试一次全量递归（`maxEntries=2000`）；若服务端返回 `truncated=true`，
 *     则按根目录的一级子目录逐个补偿扫描（跳过隐藏目录与构建依赖目录），避免单个大子目录截断其余目录。
 */
internal suspend fun scanDeviceJsScripts(
    listPage: suspend (path: String, recursive: Boolean, maxEntries: Int) -> com.autojs6.studio.bridge.DeviceFilesListPage
): DeviceScriptsScanResult {
    val rootPage = listPage("", false, 2000)
    val collected = ArrayList<com.autojs6.studio.bridge.DeviceScriptEntry>(rootPage.entries.size + 64)
    collected.addAll(rootPage.entries)
    var truncated = rootPage.truncated

    val rootDirs = rootPage.entries
        .filter { it.isDir }
        .map { normalizeDeviceScriptPath(it.path) }
        .filter { it.isNotBlank() }
        .distinct()

    if (rootDirs.isNotEmpty()) {
        val recPage = runSuspendCatching { listPage("", true, 2000) }.getOrNull()
        if (recPage != null) {
            collected.addAll(recPage.entries)
        }
        if (recPage == null || recPage.truncated) {
            val scanDirs = rootDirs
                .filter { dir ->
                    val seg = dir.substringAfterLast('/')
                    !seg.startsWith(".") && seg.lowercase() !in SKIPPED_SCAN_DIRS
                }
                .sortedBy { it.lowercase() }
            var subTruncated = recPage == null && scanDirs.isEmpty()
            if (scanDirs.size > MAX_FALLBACK_SUBDIRS) subTruncated = true
            for (dir in scanDirs.take(MAX_FALLBACK_SUBDIRS)) {
                val subPage = runSuspendCatching { listPage(dir, true, 500) }.getOrNull()
                if (subPage != null) {
                    collected.addAll(subPage.entries)
                    if (subPage.truncated) subTruncated = true
                } else {
                    subTruncated = true
                }
            }
            if (subTruncated) truncated = true
        }
    }

    val scripts = filterDeviceJsScripts(collected)
    val rootCount = scripts.count { !it.path.contains('/') }
    return DeviceScriptsScanResult(scripts = scripts, rootCount = rootCount, truncated = truncated)
}

private fun validateWorkspaceRelativePath(raw: String): String? {
    val clean = raw.trim().trimStart('/')
    if (clean.isEmpty() || clean.contains('\\')) return null
    val segments = clean.split('/')
    if (segments.any { it.isEmpty() || it == "." || it == ".." }) return null
    return clean
}

// ---- 设备脚本双向同步（files_list / files_read / files_write / script_run_file）----

fun StudioState.openDeviceScriptsDialog() {
    deviceScriptsDialogOpen = true
    if (devicePushPath.isBlank()) devicePushPath = repo.current.deviceScriptPath
    if (devicePushPath.isBlank()) {
        val base = repo.current.name.ifBlank { "autojs6_studio" }.replace(UNSAFE_FILENAME_RE, "_")
        devicePushPath = "$base.js"
    }
    refreshDeviceScripts()
}

fun StudioState.closeDeviceScriptsDialog() {
    syncConflict = null
    deviceScriptsDialogOpen = false
    deviceScriptsJob?.cancel()
    deviceScriptsJob = null
    deviceScriptsLoading = false
}

fun StudioState.refreshDeviceScripts() {
    deviceScriptsJob?.cancel()
    val targetNorm = normUrl(bridgeUrl)
    applyBridgeConfig()
    deviceScriptsLoading = true
    deviceScriptsStatus = "正在读取手机 AutoJs6 工作区脚本…"
    deviceScriptsJob = scope.launch {
        try {
            val scan = withContext(Dispatchers.Default) {
                scanDeviceJsScripts { path, recursive, maxEntries ->
                    bridge.filesListPage(path = path, recursive = recursive, maxEntries = maxEntries)
                }
            }
            if (normUrl(bridgeUrl) != targetNorm) return@launch
            deviceScripts = scan.scripts
            deviceScriptsStatus = if (scan.scripts.isEmpty()) {
                "手机 AutoJs6 工作区暂未发现 .js 脚本，可直接将当前积木推送保存到手机"
            } else {
                buildString {
                    append("已读取 ${scan.scripts.size} 个 .js 脚本（根目录 ${scan.rootCount} 个）")
                    if (scan.truncated) append(" · 部分子目录条目过多已截断")
                }
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            if (normUrl(bridgeUrl) != targetNorm) return@launch
            deviceScriptsStatus = "读取手机脚本失败：${safeErrorMessage(e)}"
        } finally {
            if (deviceScriptsJob === coroutineContext[kotlinx.coroutines.Job]) deviceScriptsLoading = false
        }
    }
}

fun StudioState.importDeviceScript(path: String) {
    if (deviceScriptsLoading) return
    val targetNorm = normUrl(bridgeUrl)
    applyBridgeConfig()
    deviceScriptsLoading = true
    deviceScriptsStatus = "正在拉取「$path」并用 Rhino AST 转积木…"
    deviceScriptsJob = scope.launch {
        try {
            val content = withContext(Dispatchers.Default) { bridge.filesRead(path) }
            if (content.isNullOrBlank()) {
                deviceScriptsStatus = "脚本「$path」为空或读取失败"
                return@launch
            }
            val name = path.substringAfterLast('/').substringAfterLast('\\')
                .substringBeforeLast('.').ifBlank { "device_script" }
            val result = withContext(Dispatchers.Default) { ScriptImporter.import(content, name) }
            if (!deviceScriptsDialogOpen || normUrl(bridgeUrl) != targetNorm) return@launch
            repo.snapshot("从手机导入脚本")
            repo.setProjectDirect(result.project.copy(deviceScriptPath = path))
            syncBaseline = ScriptBaseline(targetNorm, path, content)
            devicePushPath = path
            refreshAll()
            deviceScriptsDialogOpen = false
            showPane(Pane.CODE)
            toast("已从手机导入「$name」：${result.notes.joinToString("；")}")
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            if (normUrl(bridgeUrl) != targetNorm) return@launch
            deviceScriptsStatus = "拉取导入失败：${safeErrorMessage(e)}"
        } finally {
            if (deviceScriptsJob === coroutineContext[kotlinx.coroutines.Job]) deviceScriptsLoading = false
        }
    }
}

/** 从手机拉取 `.js` 脚本并直接导入到「分步搭建」进行可视化步骤编辑与锚点重选。 */
fun StudioState.importDeviceScriptToStepper(path: String) {
    if (deviceScriptsLoading) return
    val targetNorm = normUrl(bridgeUrl)
    applyBridgeConfig()
    deviceScriptsLoading = true
    deviceScriptsStatus = "正在拉取「$path」导入到分步搭建…"
    deviceScriptsJob = scope.launch {
        try {
            val content = withContext(Dispatchers.Default) { bridge.filesRead(path) }
            if (content.isNullOrBlank()) {
                deviceScriptsStatus = "脚本「$path」为空或读取失败"
                return@launch
            }
            val name = path.substringAfterLast('/').substringAfterLast('\\')
                .substringBeforeLast('.').ifBlank { "device_script" }
            val result = withContext(Dispatchers.Default) { ScriptImporter.import(content, name) }
            if (!deviceScriptsDialogOpen || normUrl(bridgeUrl) != targetNorm) return@launch
            devicePushPath = path
            deviceScriptsDialogOpen = false
            stepperImportProject(result.project.copy(deviceScriptPath = path), "手机脚本：$name")
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            if (normUrl(bridgeUrl) != targetNorm) return@launch
            deviceScriptsStatus = "导入到分步搭建失败：${safeErrorMessage(e)}"
        } finally {
            if (deviceScriptsJob === coroutineContext[kotlinx.coroutines.Job]) deviceScriptsLoading = false
        }
    }
}

fun StudioState.runDeviceScript(path: String) {
    if (deviceScriptsLoading) return
    val targetNorm = normUrl(bridgeUrl)
    applyBridgeConfig()
    deviceScriptsLoading = true
    deviceScriptsStatus = "正在手机端执行「$path」…"
    deviceScriptsJob = scope.launch {
        try {
            val out = withContext(Dispatchers.Default) { bridge.scriptRunFile(path) }
            if (normUrl(bridgeUrl) != targetNorm) return@launch
            val safeOut = Redaction.redactTextPatterns(redactUrlForLog(out)).text
            deviceScriptsStatus = "✓ 已下发运行：$safeOut".take(260)
            toast("已在手机执行：$path")
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            if (normUrl(bridgeUrl) != targetNorm) return@launch
            deviceScriptsStatus = "执行失败：${safeErrorMessage(e)}"
        } finally {
            if (deviceScriptsJob === coroutineContext[kotlinx.coroutines.Job]) deviceScriptsLoading = false
        }
    }
}

fun StudioState.pushCurrentProjectToDevice(targetPath: String) = pushScript(targetPath, null)

internal fun StudioState.pushScript(targetPath: String, confirmed: SyncConflict?) {
    val cleanPath = validateWorkspaceRelativePath(targetPath)
    if (cleanPath == null) {
        deviceScriptsStatus = "路径无效：请填写手机工作区内的相对路径（如 my_task.js，不允许 .. 或反斜杠）"
        return
    }
    if (deviceScriptsLoading) return
    val origin = repo.current
    if (confirmed != null && (confirmed.origin !== origin || confirmed.remote.path != cleanPath ||
            confirmed.remote.device != normUrl(bridgeUrl))) {
        deviceScriptsStatus = "画布或设备有变化，已取消同步"
        return
    }
    syncConflict = null
    val code = confirmed?.local ?: CodeGen.code(origin)
    val leaked = Redaction.assertNoPlaintextSecrets(code)
    if (leaked.isNotEmpty()) {
        deviceScriptsStatus = "推送已拦截：脚本包含疑似明文凭据（${leaked.joinToString("、")}）"
        return
    }
    val targetNorm = normUrl(bridgeUrl)
    applyBridgeConfig()
    deviceScriptsLoading = true
    deviceScriptsStatus = "正在检查手机脚本：$cleanPath …"
    val client = boundDevice()
    val known = confirmed?.remote ?: syncBaseline
    deviceScriptsJob = scope.launch {
        try {
            // 文件不存在或无法读出时，只尝试无覆盖创建，绝不因读取失败强制写入。
            val remote = runSuspendCatching { client.filesRead(cleanPath) }.getOrNull()
            if (normUrl(bridgeUrl) != targetNorm || repo.current !== origin) {
                deviceScriptsStatus = "画布或设备有变化，已取消同步"
                toast(deviceScriptsStatus)
                return@launch
            }
            val current = remote?.let { ScriptBaseline(targetNorm, cleanPath, it) }
            if (current != null && current.content != code && current != known) {
                syncConflict = SyncConflict(current, origin, code)
                deviceScriptsStatus = "请先确认手机端差异"
                return@launch
            }
            if (remote != code) client.filesWrite(cleanPath, code, overwrite = current != null)
            if (normUrl(bridgeUrl) != targetNorm || repo.current !== origin) {
                toast("已发送原版本，画布或设备已变化，请重新核对")
                return@launch
            }
            syncBaseline = ScriptBaseline(targetNorm, cleanPath, code)
            devicePushPath = cleanPath
            if (repo.current.deviceScriptPath != cleanPath) {
                repo.setProject(repo.current.copy(deviceScriptPath = cleanPath), "关联手机脚本", snapshot = false)
            }
            deviceScriptsStatus = "✓ 已保存到手机 AutoJs6 工作区：$cleanPath"
            toast("已推送保存到手机：$cleanPath")
            val scan = runSuspendCatching {
                withContext(Dispatchers.Default) {
                    scanDeviceJsScripts { path, recursive, maxEntries ->
                        client.filesListPage(path = path, recursive = recursive, maxEntries = maxEntries)
                    }
                }
            }.getOrNull()
            if (scan != null && normUrl(bridgeUrl) == targetNorm) deviceScripts = scan.scripts
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            if (normUrl(bridgeUrl) != targetNorm) return@launch
            deviceScriptsStatus = "保存失败：${safeErrorMessage(e)}"
            toast(deviceScriptsStatus)
        } finally {
            if (deviceScriptsJob === coroutineContext[kotlinx.coroutines.Job]) deviceScriptsLoading = false
        }
    }
}

// ---- AutoJs6 6.8+ 离线文档 MCP Resource (`autojs6://docs/{+path}`) ----

fun StudioState.loadDeviceDocsIndex() {
    deviceDocsIndexJob?.cancel()
    val targetNorm = normUrl(bridgeUrl)
    applyBridgeConfig()
    deviceDocsLoading = true
    deviceDocStatus = "正在从真机离线文档插件读取索引…"
    deviceDocsIndexJob = scope.launch {
        try {
            val templates = runSuspendCatching {
                withContext(Dispatchers.Default) { bridge.listResourceTemplates() }
            }.getOrDefault(emptyList())
            val resources = runSuspendCatching {
                withContext(Dispatchers.Default) { bridge.listResources() }
            }.getOrDefault(emptyList())
            if (normUrl(bridgeUrl) != targetNorm) return@launch
            deviceDocsList = (resources + templates).distinctBy { it.uri }
            deviceDocStatus = if (deviceDocsList.isEmpty()) {
                "真机未暴露离线文档资源（可在 AutoJs6 插件中心确认 Offline Docs 已启用）"
            } else {
                "✓ 已检测到 ${deviceDocsList.size} 个离线文档入口，可直接点选或输入模块名查询"
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            if (normUrl(bridgeUrl) != targetNorm) return@launch
            deviceDocStatus = "读取文档索引失败：${safeErrorMessage(e)}"
        } finally {
            if (deviceDocsIndexJob === coroutineContext[kotlinx.coroutines.Job]) deviceDocsLoading = false
        }
    }
}

internal fun resolveDeviceDocUri(rawPath: String): String {
    val q = rawPath.trim().removePrefix("/")
    if (q.startsWith("autojs6://")) return q
    val alias = when (q.lowercase()) {
        "widgets", "widget", "selector", "uiselector" -> "uiSelectorType.html"
        "images" -> "image.html"
        else -> null
    }
    if (alias != null) return "autojs6://docs/$alias"
    return when {
        q.endsWith(".html", ignoreCase = true) || q.endsWith(".md", ignoreCase = true) -> "autojs6://docs/$q"
        else -> "autojs6://docs/$q.html"
    }
}

private val DOC_HTML_COMMENT_RE = Regex("""(?s)<!--.*?-->""")
private val DOC_HTML_STYLE_RE = Regex("""(?is)<style.*?</style>""")
private val DOC_HTML_SCRIPT_RE = Regex("""(?is)<script.*?</script>""")
private val DOC_HTML_ANCHOR_MARK_RE = Regex("""(?is)<span>\s*<a[^>]*class="mark"[^>]*>#</a>\s*</span>""")
private val DOC_HTML_BR_RE = Regex("""(?i)<br\s*/?>""")
private val DOC_HTML_BLOCK_END_RE = Regex("""(?i)</(p|div|li|tr|h[1-6]|pre|blockquote|section)>""")
private val DOC_HTML_H13_RE = Regex("""(?i)<h[1-3][^>]*>""")
private val DOC_HTML_H46_RE = Regex("""(?i)<h[4-6][^>]*>""")
private val DOC_HTML_LI_RE = Regex("""(?i)<li[^>]*>""")
private val DOC_HTML_CELL_END_RE = Regex("""(?i)</(td|th)>""")
private val DOC_HTML_TAG_RE = Regex("""<[^>]+>""")
private val DOC_MULTI_NL_RE = Regex("""\n{3,}""")

internal fun formatDeviceDocContent(raw: String, maxChars: Int = 8000): String {
    val trimmed = raw.trim()
    if (!trimmed.contains("<html", ignoreCase = true) && !trimmed.contains("<div", ignoreCase = true)) {
        return trimmed.take(maxChars)
    }
    val apiMarker = "<div id=\"apicontent\">"
    val startIdx = trimmed.indexOf(apiMarker, ignoreCase = true)
    var slice = if (startIdx >= 0) trimmed.substring(startIdx + apiMarker.length) else trimmed
    val endIdx = slice.indexOf("<script", ignoreCase = true)
    if (endIdx > 0) slice = slice.substring(0, endIdx)
    val cleaned = slice
        .replace(DOC_HTML_COMMENT_RE, "")
        .replace(DOC_HTML_STYLE_RE, "")
        .replace(DOC_HTML_SCRIPT_RE, "")
        .replace(DOC_HTML_ANCHOR_MARK_RE, "")
        .replace(DOC_HTML_BR_RE, "\n")
        .replace(DOC_HTML_BLOCK_END_RE, "\n")
        .replace(DOC_HTML_H13_RE, "\n## ")
        .replace(DOC_HTML_H46_RE, "\n### ")
        .replace(DOC_HTML_LI_RE, "• ")
        .replace(DOC_HTML_CELL_END_RE, " | ")
        .replace(DOC_HTML_TAG_RE, "")
        .replace("&amp;", "&")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&quot;", "\"")
        .replace("&#39;", "'")
        .replace("&nbsp;", " ")
        .lines()
        .joinToString("\n") { it.trimEnd() }
        .replace(DOC_MULTI_NL_RE, "\n\n")
        .trim()
    return cleaned.take(maxChars)
}

fun StudioState.readDeviceDoc(rawPath: String) {
    val q = rawPath.trim()
    if (q.isBlank()) return
    deviceDocReadJob?.cancel()
    val targetNorm = normUrl(bridgeUrl)
    applyBridgeConfig()
    deviceDocsLoading = true
    val uri = resolveDeviceDocUri(q)
    deviceDocStatus = "正在读取离线文档：$uri …"
    deviceDocReadJob = scope.launch {
        try {
            val text = withContext(Dispatchers.Default) {
                runSuspendCatching { bridge.readResource(uri) }
                    .getOrElse { firstErr ->
                        // 若未写后缀且 `.html` 失败，兼容旧版/自定义插件再试 `.md`
                        if (!q.startsWith("autojs6://") && !q.contains('.') && uri.endsWith(".html")) {
                            runSuspendCatching { bridge.readResource("autojs6://docs/$q.md") }.getOrElse { throw firstErr }
                        } else {
                            throw firstErr
                        }
                    }
            }
            if (normUrl(bridgeUrl) != targetNorm) return@launch
            if (text.isBlank()) {
                deviceDocStatus = "文档 $uri 返回为空；可尝试 uiSelectorType、image、ocr、flow、pangu、yolo"
                deviceDocContent = ""
            } else {
                val formatted = withContext(Dispatchers.Default) { formatDeviceDocContent(text) }
                if (normUrl(bridgeUrl) != targetNorm) return@launch
                deviceDocContent = formatted
                deviceDocStatus = "✓ 已加载离线文档：$uri（正文 ${formatted.length} 字符）"
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            if (normUrl(bridgeUrl) != targetNorm) return@launch
            deviceDocStatus = "读取 $uri 失败：${safeErrorMessage(e)}（确认手机已启用 Offline Docs 插件）"
        } finally {
            if (deviceDocReadJob === coroutineContext[kotlinx.coroutines.Job]) deviceDocsLoading = false
        }
    }
}

// ---- 诊断一键自动修复（支持单条修复与批量一键修复全部，均带撤销快照）----

fun StudioState.applyDiagQuickFix(issue: Issue) {
    val fix = issue.quickFix
    if (fix == null) {
        toast("该问题需要手动修改，点击卡片可直达对应积木")
        return
    }
    val fixed = Diagnose.applyQuickFix(repo.current, issue)
    if (fixed == null || fixed == repo.current) {
        toast("当前积木已满足要求或暂无法自动修复")
        codeDiag.issues = Diagnose.scan(repo.current, deviceInfo) + Diagnose.fromRun(lastRun)
        return
    }
    clearAiProjectDrafts()
    repo.snapshot("诊断修复：${fix.label}")
    repo.setProjectDirect(fixed)
    refreshCode()
    codeDiag.issues = Diagnose.scan(repo.current, deviceInfo) + Diagnose.fromRun(lastRun)
    reportSaveFailure()
    toast("✓ 已修复：${fix.label}（可随时撤销）")
}

fun StudioState.applyAllDiagAutoFixes() {
    val (fixed, count) = Diagnose.applyAllAutoFixes(repo.current, deviceInfo)
    if (count <= 0 || fixed == repo.current) {
        toast("当前没有可自动修复的问题")
        return
    }
    clearAiProjectDrafts()
    repo.snapshot("诊断一键修复全部")
    repo.setProjectDirect(fixed)
    refreshCode()
    codeDiag.issues = Diagnose.scan(repo.current, deviceInfo) + Diagnose.fromRun(lastRun)
    reportSaveFailure()
    toast("✓ 已一键修复 $count 项问题（可随时撤销）")
}
