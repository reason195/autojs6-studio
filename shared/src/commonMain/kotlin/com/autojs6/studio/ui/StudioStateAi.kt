package com.autojs6.studio.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import com.autojs6.studio.ai.LlmProviderId
import com.autojs6.studio.security.Redaction
import com.autojs6.studio.catalog.CodeGen
import com.autojs6.studio.model.ParamValue
import com.autojs6.studio.model.Project
import com.autojs6.studio.model.Samples
import com.autojs6.studio.picker.PickKind
import com.autojs6.studio.picker.PickTarget
import com.autojs6.studio.picker.PickerState
import com.autojs6.studio.recorder.RecorderController
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

    // ---- LLM 模型拉取与选择 --------------------------------------------------------------

    /** 拉取当前通道的可用模型清单；成功写入 [llmModelOptions] 并 toast，失败写入 [llmModelsError]。 */
    fun StudioState.fetchLlmModels(pid: LlmProviderId) {
        if (llmModelsLoading != null) return
        scope.launch {
            llmModelsLoading = pid
            try {
                val models = withContext(Dispatchers.Default) { llmClient.listModels(pid, llmConfig) }
                llmModelOptions = llmModelOptions + (pid to models)
                llmModelsError = llmModelsError - pid
                if (models.isEmpty()) {
                    toast("${pid.label} 返回了空模型列表（当前模型不会被改动）")
                } else {
                    toast("已拉取 ${models.size} 个模型")
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                val msg = e.message ?: e::class.simpleName ?: "拉取失败"
                llmModelsError = llmModelsError + (pid to msg)
                toast("模型拉取失败（${pid.label}）：$msg")
            } finally {
                llmModelsLoading = null
            }
        }
    }

    /** 把选中的模型 id 写进 llmConfig 对应通道并持久化到本机 AI 配置。 */
    fun StudioState.selectLlmModel(pid: LlmProviderId, modelId: String) {
        if (modelId.isBlank()) return
        llmConfig = when (pid) {
            LlmProviderId.GEMINI -> llmConfig.copy(geminiModel = modelId)
            LlmProviderId.OPENAI_COMPATIBLE -> llmConfig.copy(openAiModel = modelId)
            LlmProviderId.OLLAMA -> llmConfig.copy(ollamaModel = modelId)
            LlmProviderId.LMSTUDIO -> llmConfig.copy(lmStudioModel = modelId)
            else -> return
        }
        persistAiConfig()
        toast("已选择模型：$modelId")
    }

    /** 实测当前选定通道的真实对话接口连通性与耗时，让用户提前确认配置可用。 */
    fun StudioState.testLlmConnection(pid: LlmProviderId = llmProvider) {
        if (llmTestBusy) return
        llmTestBusy = true
        scope.launch {
            llmTestStatus = "正在测试 ${pid.label.substringBefore("（")} 对话接口连通性…"
            try {
                val (model, elapsedMs) = withContext(Dispatchers.Default) {
                    llmClient.testConnection(pid, llmConfig)
                }
                llmTestStatus = "✓ 连通成功：$model（耗时 ${elapsedMs}ms）"
                toast("模型连通正常（${elapsedMs}ms）")
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                val msg = e.message?.take(200) ?: e::class.simpleName ?: "连接失败"
                llmTestStatus = "⚠ 连通失败：$msg"
                toast("模型连通失败")
            } finally {
                llmTestBusy = false
            }
        }
    }

    fun StudioState.exportProject() {
        scope.launch {
            val json = prettyJson.encodeToString(
                com.autojs6.studio.model.Project.serializer(), repo.current
            )
            val leaked = com.autojs6.studio.security.Redaction.assertNoPlaintextSecrets(json)
            if (leaked.isNotEmpty()) {
                toast("导出已拦截：工程内容包含疑似明文凭据（${leaked.joinToString("、")}）")
                return@launch
            }
            val name = (repo.current.name.ifBlank { "autojs6" }) + ".a6proj.json"
            when (val saved = platform.saveTextAsResult(name, json, "application/json")) {
                is com.autojs6.studio.platform.SaveFileResult.Saved -> toast("已导出项目")
                is com.autojs6.studio.platform.SaveFileResult.Failed -> toast("导出失败：${saved.message}")
                com.autojs6.studio.platform.SaveFileResult.Cancelled -> toast("已取消导出")
            }
        }
    }

    /**
     * Imports a plain AutoJs6 `.js` script. The previous「导入」only understood Studio's own project
     * JSON, so any real script failed with "导入失败" — which is what the user hit.
     */
    fun StudioState.importScript() {
        scope.launch {
            val opened = platform.openTextFileResult(listOf("js", "json", "txt"))
            if (opened is com.autojs6.studio.platform.OpenFileResult.Failed) { toast("打开文件失败：${opened.message}"); return@launch }
            val (fileName, content) = (opened as? com.autojs6.studio.platform.OpenFileResult.Opened)
                ?.let { it.name to it.content } ?: return@launch
            importScriptText(fileName, content)
        }
    }

    /**
     * 导入一份已经读进内存的脚本。文件对话框、拖进窗口、「用其他应用打开」、分享都走这一条路；
     * 必须在 [scope] 上调用（里面有 Rhino 解析和对界面状态的写回）。
     */
    fun StudioState.importScriptText(fileName: String, content: String) {
        val name = fileName.substringBeforeLast('.')
        // N-M9：与 importProject 一致，导入失败给出明确提示，而不是落到全局 handler 只显示「内部错误」
        val result = try {
            com.autojs6.studio.importer.ScriptImporter.import(content, name)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            toast("导入失败：${e.message ?: e::class.simpleName}"); return
        }
        if (result.total == 0) {
            toast("这个文件是空的，没有可导入的内容")
            return
        }
        clearAiProjectDrafts()
        repo.snapshot("导入脚本")
        repo.setProjectDirect(result.project)
        refreshAll()
        showPane(Pane.RUN)
        val detail = result.notes.joinToString("；")
        toast("已导入「$name」：$detail")
    }

    fun StudioState.importProject() {
        scope.launch {
            val opened = platform.openTextFileResult(listOf("json", "js"))
            if (opened is com.autojs6.studio.platform.OpenFileResult.Failed) { toast("打开文件失败：${opened.message}"); return@launch }
            val (fileName, content) = (opened as? com.autojs6.studio.platform.OpenFileResult.Opened)
                ?.let { it.name to it.content } ?: return@launch
            importProjectText(fileName, content)
        }
    }

    /** 导入一份已经读进内存的工程文件（与 [importProject] 的文件对话框共用后半段）。 */
    fun StudioState.importProjectText(fileName: String, content: String) {
        val fallbackName = fileName.substringBeforeLast('.')
        try {
            val irImported = com.autojs6.studio.importer.FlowIrImporter.tryImport(content, fallbackName)
            // 结构不规范的工程文件按宽松规则修补后导入；两种读法都失败才提示。
            val p = irImported?.project
                ?: com.autojs6.studio.model.LenientProject.strictOrLenientProject(content)
                ?: throw IllegalStateException("不是可识别的工程文件")
            // Every other destructive path snapshots first; without this, importing the wrong
            // .a6proj.json overwrote the project with no way back (save() also persisted it).
            clearAiProjectDrafts()
            repo.snapshot("导入项目")
            repo.setProjectDirect(p)
            refreshAll()
            toast("已导入：${p.name}")
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e // M1: cancellation must propagate, or Stop/close never takes effect
        } catch (e: Exception) {
            toast("导入失败：${e.message}")
        }
    }

    /**
     * 从外面递进来的文件或分享文本：拖进窗口、「用其他应用打开」、分享到 Studio、命令行参数都走这里。
     * 先按内容判断是工程、MCP 连接配置还是脚本。导入工程或脚本会替换当前画布，所以先把当前项目
     * 存进项目库——拖错文件、点错「打开方式」都不会丢东西。必须在 [scope] 上调用。
     */
    fun StudioState.openIncoming(fileName: String, content: String, source: String) {
        when (com.autojs6.studio.importer.classifyIncoming(fileName, content)) {
            com.autojs6.studio.importer.IncomingKind.PROJECT -> importFromOutside(fileName, content, asScript = false)
            com.autojs6.studio.importer.IncomingKind.MCP_CONFIG -> importMcpConfig(content, source)
            com.autojs6.studio.importer.IncomingKind.SCRIPT -> importFromOutside(fileName, content, asScript = true)
            com.autojs6.studio.importer.IncomingKind.UNKNOWN ->
                toast("不认识「$fileName」：只支持 .js 脚本、.a6proj.json 工程文件和导出的 MCP 连接配置")
        }
    }

    private fun StudioState.importFromOutside(fileName: String, content: String, asScript: Boolean) {
        // 画布不是空的才入库；空画布入库只会多出一个空白项目。
        val hasWork = repo.current.root.children["body"].orEmpty().isNotEmpty() || repo.current.modules.isNotEmpty()
        if (hasWork && !stashCurrentToLibrary()) {
            toast("当前项目存入项目库失败，已取消导入，避免覆盖当前工程")
            return
        }
        if (asScript) importScriptText(fileName, content) else importProjectText(fileName, content)
    }

    fun StudioState.newProject() {
        if (startNewProject(Samples.emptyProject())) toast("已新建空项目（原项目已存入项目库）")
    }

    internal fun StudioState.startPractice() {
        val practice = Samples.practiceProject()
        if (!startNewProject(practice)) return
        practiceKey = com.autojs6.studio.runtime.projectKey(repo.current)
        mobileSheet = MobileSheet.CANVAS
        canvasNavigation.locate(repo, practice.root.children.getValue("body").first().id)
        toast("先改第一块的提示文字，连接手机后点「运行」")
    }

    internal fun StudioState.startNewProject(project: com.autojs6.studio.model.Project): Boolean {
        flushSave()
        // 撤销栈只在内存里：不先入库的话，新空项目会把 project.json 覆盖掉，
        // 关掉应用就再也找不回原项目。
        //
        // 入库失败必须中止，不能"提示新建成功、实际把原工程覆盖成空白"：库目录不可写
        // （外置存储卸载、mkdir 失败、权限变化）时 project.json 往往还能写，旧工程就只剩
        // 内存里的撤销栈，重启即永久丢失。ProjectLibrary.createNew 在同样情况下是中止的，
        // 两个入口的语义必须一致。
        if (!stashCurrentToLibrary()) {
            toast(
                if (repo.saveBlockedReason != null) "当前项目处于只读保护，请先恢复或导出再新建"
                else "原项目存入项目库失败，已取消新建，避免覆盖当前工程"
            )
            return false
        }
        cancelProjectScopedWork()
        repo.snapshot("新建项目")
        repo.setProjectDirect(project)
        refreshAll()
        return true
    }

    fun StudioState.refreshAll() {
        refreshCode()
        recomputeDiag()
        // 导入脚本/切换模板时保留本机已保存的真机地址与设备列表，不被默认占位地址冲掉
        val defaultUrl = com.autojs6.studio.config.AppConfig.defaultUrl
        val projUrl = repo.current.bridge.url
        if (bridgeUrl.isNotBlank() && (projUrl.isBlank() || projUrl == defaultUrl)) {
            repo.updateBridgeUrl(bridgeUrl)
        } else if (projUrl.isNotBlank() && projUrl != bridgeUrl && guardRunTargetChange(projUrl, "切换项目设备")) {
            bridgeUrl = projUrl
            bridge.setUrl(bridgeUrl)
            bridgeToken = bridge.authMap()[normUrl(bridgeUrl)]?.removePrefix("Bearer ").orEmpty()
            persistBridgeConfig()
        }
        readSavedBridgeConfig()?.second?.forEach { (u, n) ->
            if (u.isNotBlank() && repo.current.bridge.devices.none { normUrl(it.url) == normUrl(u) }) {
                repo.saveDevice(u, n)
            }
        }
    }

    fun StudioState.saveNow() {
        repo.save()
        if (repo.lastSaveError == null) toast("已保存到本机")
        else {
            codeDiag.lastSaveFailShown = repo.lastSaveError
            toast("保存失败：${repo.lastSaveError}")
        }
    }

    fun StudioState.copyCode() {
        val code = CodeGen.code(repo.current)
        val leaked = Redaction.assertNoPlaintextSecrets(code)
        if (leaked.isNotEmpty()) {
            toast("复制已拦截：脚本包含疑似明文凭据（${leaked.joinToString("、")}）")
            return
        }
        platform.copyToClipboard(code)
        toast("代码已复制")
    }

    fun StudioState.renameProject(name: String) {
        repo.setName(name)
        platform.setWindowTitle("AutoJs6 Studio · $name")
    }

    // ---- picker --------------------------------------------------------------
    // The picker/audit talk to the phone, and a single `ui_find` can sit for 15 s. Without a
    // handle the work outlived the panel: closing it and reopening another block queued a second
    // dump behind the first, so the UI felt frozen and stale results could arrive late.

    internal fun StudioState.launchPicker(block: suspend () -> Unit) {
        pickerJob?.cancel()
        pickerJob = scope.launch { block() }
    }

    /**
     * 桌面截图/布局核对用：给拾取器塞一份固定样本，省得为了看一个面板去连真机。
     * 只被 desktop 的 A6STUDIO_SCREENSHOT_ACTION=picker 调用。
     */
    fun StudioState.previewPicker(preview: com.autojs6.studio.picker.PickerState) {
        pickerState = preview
        overlay = Overlay.PICKER
    }

    fun StudioState.openPicker(blockId: String, paramKey: String, kind: PickKind) {
        explainJob?.cancel()
        pickerExplainResult = ""
        pickerExplainBusy = false
        overlay = Overlay.PICKER
        applyBridgeConfig()
        launchPicker { picker.open(PickTarget(blockId, paramKey, kind)) }
    }

    fun StudioState.closeOverlay() {
        if (overlay == Overlay.REVIEW) preflightJob?.cancel()
        insertPoint = null
        overlay = Overlay.NONE
        // Closing must actually stop the phone calls, not just hide the panel.
        pickerJob?.cancel()
        auditJob?.cancel()
        explainJob?.cancel()
        pickerExplainBusy = false
        pickerExplainResult = ""
        cancelStepper()
        picker.close()
    }

    fun StudioState.pickerSetView(v: com.autojs6.studio.picker.PickerView) { launchPicker { picker.setView(v) } }
    fun StudioState.pickerSetQuery(q: String) { picker.setQuery(q) }
    fun StudioState.pickerSetOnlyClickable(v: Boolean) { picker.setOnlyClickable(v) }
    fun StudioState.pickerSetAllWindows(v: Boolean) {
        picker.setAllWindows(v)
        pickerRefresh()
    }
    fun StudioState.pickerRefresh() {
        explainJob?.cancel()
        pickerExplainResult = ""
        pickerExplainBusy = false
        launchPicker { picker.refresh() }
    }
    fun StudioState.pickerSelect(node: com.autojs6.studio.picker.UiNode) {
        explainJob?.cancel()
        pickerExplainResult = ""
        pickerExplainBusy = false
        launchPicker { picker.selectNode(node) }
    }
    fun StudioState.pickerCapture() { launchPicker { picker.capture() } }
    fun StudioState.pickerDrill(l: Int, t: Int, r: Int, b: Int) { launchPicker { picker.drill(l, t, r, b) } }
    fun StudioState.pickerClearRegion() { picker.clearRegion() }
    fun StudioState.pickerCoord(x: Int, y: Int) { picker.setCoord(x, y) }
    fun StudioState.pickerSwipePoint(x: Int, y: Int) { picker.takeSwipePoint(x, y) }
    fun StudioState.pickerClearSwipePoints() { picker.clearSwipePoints() }

    fun StudioState.applyPick(result: com.autojs6.studio.picker.PickResult) {
        val loc = repo.locate(result.blockId)
        if (loc == null) { toast("目标积木已被删除"); closeOverlay(); return }
        val patch = mutableMapOf<String, ParamValue>()
        when (result.kind) {
            PickKind.SELECTOR -> {
                if (result.expr != null) patch["expr"] = ParamValue.Text(result.expr)
                else {
                    patch["expr"] = ParamValue.Text("")
                    result.by?.let { patch["by"] = ParamValue.Text(it) }
                    result.value?.let { patch["value"] = ParamValue.Text(it) }
                }
                val def = com.autojs6.studio.catalog.Catalog.byType(loc.block.type)
                if (def != null && def.params.any { it.key == "compass" }) {
                    patch["compass"] = ParamValue.Text(result.compass.orEmpty())
                }
            }
            PickKind.COORD -> {
                result.x?.let { patch["x"] = ParamValue.Num(it.toDouble()) }
                result.y?.let { patch["y"] = ParamValue.Num(it.toDouble()) }
            }
            PickKind.SWIPE -> {
                result.x1?.let { patch["x1"] = ParamValue.Num(it.toDouble()) }
                result.y1?.let { patch["y1"] = ParamValue.Num(it.toDouble()) }
                result.x2?.let { patch["x2"] = ParamValue.Num(it.toDouble()) }
                result.y2?.let { patch["y2"] = ParamValue.Num(it.toDouble()) }
            }
        }
        repo.patchParams(result.blockId, patch, if (result.kind == PickKind.SELECTOR) "拾取控件" else "拾取坐标")
        repo.select(result.blockId)
        commit()
        showPane(Pane.CODE)
        toast(
            when (result.kind) {
                PickKind.SELECTOR -> if (result.expr != null) "已写入表达式：${result.expr.take(44)}" else "已填入：${result.by} = ${result.value}"
                PickKind.COORD -> "已写入坐标：${result.x}, ${result.y}"
                PickKind.SWIPE -> "已写入滑动：(${result.x1},${result.y1}) → (${result.x2},${result.y2})"
            }
        )
        closeOverlay()
    }

    // ---- audit ---------------------------------------------------------------
    fun StudioState.openAudit() {
        overlay = Overlay.AUDIT
        applyBridgeConfig()
        startAudit()
    }

    fun StudioState.rerunAudit() {
        applyBridgeConfig()
        startAudit()
    }

    /** Restarting stops the previous pass first: two passes interleaved their row updates. */
    internal fun StudioState.startAudit() {
        auditJob?.cancel()
        auditJob = scope.launch { audit.run(repo.current) }
    }

    fun StudioState.applyAuditFixes() {
        val fixable = auditRows.filter { it.fix != null }
        if (fixable.isEmpty()) { toast("没有可自动修好的选择器"); return }
        val patches = fixable.mapNotNull { row ->
            val fix = row.fix ?: return@mapNotNull null
            val targetBlock = com.autojs6.studio.model.TreeOps.find(repo.current.root.children["body"].orEmpty(), row.blockId)
                ?: repo.current.modules.firstNotNullOfOrNull { m ->
                    com.autojs6.studio.model.TreeOps.find(m.children["body"].orEmpty(), row.blockId)
                }
            val paramMap = if (targetBlock?.type in setOf("kitWaitFor", "kitClick")) {
                val (baseBy, matchMode) = when {
                    fix.first.endsWith("Contains") -> fix.first.removeSuffix("Contains") to "contains"
                    fix.first.endsWith("Matches") -> fix.first.removeSuffix("Matches") to "regex"
                    else -> fix.first to "eq"
                }
                if (baseBy !in setOf("text", "desc")) return@mapNotNull null
                mapOf(
                    "by" to ParamValue.Text(baseBy),
                    "match" to ParamValue.Text(matchMode),
                    "value" to ParamValue.Text(fix.second)
                )
            } else {
                mapOf(
                    "by" to ParamValue.Text(fix.first),
                    "value" to ParamValue.Text(fix.second)
                )
            }
            row.blockId to paramMap
        }
        if (patches.isEmpty()) {
            toast("没有可自动写入的修复项（护栏积木不支持 id 定位，请用拾取器重拾）")
            return
        }
        val appliedIds = patches.map { it.first }.toSet()
        repo.patchParamsBatch(patches, "体检修好选择器")
        val n = patches.size
        val skipped = fixable.size - n
        commit()
        auditRows = auditRows.map { r ->
            val fix = r.fix
            if (fix != null && r.blockId in appliedIds) r.copy(
                by = fix.first,
                value = fix.second,
                status = com.autojs6.studio.audit.AuditStatus.UNIQUE,
                note = "已改为 ${audit.selText(fix.first, fix.second)}",
                fix = null
            ) else r
        }
        toast(
            if (skipped > 0) "已修好 $n 处选择器（另有 $skipped 处护栏积木不支持该定位方式，请用拾取器重拾）"
            else "已修好 $n 处选择器"
        )
    }

    fun StudioState.copyAuditReport() {
        if (auditRows.isEmpty()) { toast("先体检一次"); return }
        platform.copyToClipboard(audit.report())
        toast("报告已复制")
    }

    // ---- recorder ------------------------------------------------------------
    fun StudioState.openRecorder() { overlay = Overlay.RECORDER }

    fun StudioState.recorderSetMode(mode: com.autojs6.studio.recorder.RecorderMode) {
        recorder.setMode(mode)
    }

    fun StudioState.recorderStart() {
        applyBridgeConfig()
        scope.launch { recorder.start() }
        // 录制期间刻意不轮询：脚本一旦常驻触摸监听，同进程的 MCP Server 就不再应答，
        // 之前的 900ms tick 会把状态从 RECORDING 改成 FETCHING/DONE/ERROR，
        // 界面显示「读取失败」，而手机其实还在录。
    }

    fun StudioState.recorderStop() {
        scope.launch { recorder.stop() }
    }

    fun StudioState.recorderFetchAndGenerate() {
        scope.launch {
            val n = recorder.fetchEvents()
            // 读取失败（超时/连不上）时 events 还是上一轮旧值；此时若继续生成，
            // freshCount>0 会把旧操作重复生成一遍。只有真正读成功才进入生成。
            if (n <= 0 || recorder.state.status != com.autojs6.studio.recorder.RecorderStatus.DONE) {
                toast("读取失败或没有新事件，未生成积木：${recorder.state.note}")
                return@launch
            }
            generateFromRecording()
        }
    }

    fun StudioState.recorderExportScript() {
        scope.launch {
            val content = RecorderController.EXPORT_BANNER + recorder.activeDeviceScript()
            when (val saved = platform.saveTextAsResult("a6studio-record.js", content, "text/javascript")) {
                is com.autojs6.studio.platform.SaveFileResult.Saved -> toast("已导出 a6studio-record.js，放到手机上用 AutoJs6 运行")
                is com.autojs6.studio.platform.SaveFileResult.Failed -> toast("导出失败：${saved.message}")
                com.autojs6.studio.platform.SaveFileResult.Cancelled -> toast("已取消导出")
            }
        }
    }

    fun StudioState.recorderImport() {
        scope.launch {
            val opened = platform.openTextFileResult(listOf("jsonl", "txt", "log", "json"))
            if (opened is com.autojs6.studio.platform.OpenFileResult.Failed) { toast("打开文件失败：${opened.message}"); return@launch }
            val picked = (opened as? com.autojs6.studio.platform.OpenFileResult.Opened) ?: return@launch
            val n = recorder.importText(picked.content)
            toast(if (n > 0) "已导入 $n 条事件" else "文件里没有可识别的事件")
        }
    }

    fun StudioState.recorderClear() { recorder.reset() }

    fun StudioState.generateFromRecording() {
        val state = recorderState
        if (state.freshCount == 0) { toast("没有新操作可以生成"); return }
        val blocks = recorder.blocksFor(state.events, state.inserted)
        if (blocks.isEmpty()) { toast("没有可转换的操作"); return }
        repo.snapshot("录制生成积木")
        repo.addBlocksAtScopeEnd(blocks)
        recorder.markInserted()
        commit()
        toast("已生成 ${blocks.size} 个积木")
    }
