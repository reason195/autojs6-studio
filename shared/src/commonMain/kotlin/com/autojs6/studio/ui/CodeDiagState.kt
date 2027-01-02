package com.autojs6.studio.ui

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.autojs6.studio.bridge.DeviceInfo
import com.autojs6.studio.catalog.CodeGen
import com.autojs6.studio.diagnose.Diagnose
import com.autojs6.studio.diagnose.Issue
import com.autojs6.studio.model.Project
import com.autojs6.studio.runtime.RunResult
import com.autojs6.studio.store.ProjectRepo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 代码生成预览、静态/运行后诊断与防抖落盘的独立状态容器。
 *
 * 从 [StudioState] 拆出后，代码渲染代次、体检任务与保存防抖的生命周期收拢在一处，
 * 避免与真机运行、AI 会话或分步搭建的协程句柄互相耦合。
 */
@Stable
internal class CodeDiagState(
    private val scope: CoroutineScope,
    private val repo: ProjectRepo,
    private val onToast: (String) -> Unit
) {
    var issues by mutableStateOf<List<Issue>>(emptyList())
    var codeMarkers by mutableStateOf<List<CodeLine>>(emptyList())
    var cleanCodeInfo by mutableStateOf("")

    internal var diagJob: Job? = null
    internal var saveJob: Job? = null
    internal var lastSaveFailShown: String? = null

    private var codeToken = 0L
    private var codeJob: Job? = null

    /**
     * 重新生成「代码」页的着色行（计算在 Default 线程，写回 Compose 状态在 Main 线程）。
     * [codeToken] 保证先发起、后完成的渲染不会覆盖更新的结果。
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

    /** 纯计算：只读 [project]，不碰 Compose 状态，可安全离开主线程执行。 */
    private fun renderCodeLines(project: Project): Pair<List<CodeLine>, String> {
        val marked = CodeGen.code(project, markers = true)
        var lines = 0
        var bytes = 0
        val rendered = mappedCodeLines(project, marked).onEach { line ->
            if (!line.isEmptyMarker) {
                if (lines > 0) bytes += 1
                lines++
                bytes += line.text.encodeToByteArray().size
            }
        }.toList()
        return rendered to "$lines 行 · $bytes B"
    }

    fun recomputeDiag(deviceSnapshot: DeviceInfo?, runSnapshot: RunResult?) {
        diagJob?.cancel()
        diagJob = scope.launch {
            delay(200)
            val projectSnapshot = repo.current
            val computed = withContext(Dispatchers.Default) {
                Diagnose.scan(projectSnapshot, deviceSnapshot) + Diagnose.fromRun(runSnapshot)
            }
            issues = computed
        }
    }

    fun scheduleSave(disposed: Boolean) {
        if (disposed) return
        saveJob?.cancel()
        saveJob = scope.launch {
            delay(300)
            repo.saveInBackground()
            reportSaveFailure()
        }
    }

    fun flushSave(): Boolean {
        saveJob?.cancel()
        saveJob = null
        val ok = repo.save()
        reportSaveFailure()
        return ok
    }

    fun reportSaveFailure() {
        val err = repo.lastSaveError
        if (err == null) {
            lastSaveFailShown = null
            return
        }
        if (err != lastSaveFailShown) {
            lastSaveFailShown = err
            onToast("保存失败：$err（改动还在，修好后可再点保存）")
        }
    }

    fun cancelAll() {
        diagJob?.cancel()
        codeJob?.cancel()
        saveJob?.cancel()
    }
}
