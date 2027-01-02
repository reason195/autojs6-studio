package com.autojs6.studio.ui

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.autojs6.studio.bridge.McpClient
import com.autojs6.studio.runtime.RunResult
import com.autojs6.studio.runtime.RunScopeKind
import com.autojs6.studio.runtime.RunStepTiming
import kotlinx.coroutines.Job

/**
 * 真机脚本单次运行的会话状态与任务句柄容器。
 *
 * 将运行期状态、进度高亮、失败定位、停止代次以及绑定的目标客户端集中封装，
 * 避免与编辑器其他面板的状态耦合在 [StudioState] 顶层。
 */
@Stable
internal class RunSessionState {
    var runStatus by mutableStateOf("未运行")
    var runStatusLevel by mutableStateOf("idle")
    var running by mutableStateOf(false)
    var stopPending by mutableStateOf(false)
    var runSubmitted: Boolean = false
    var scheduledRunPending: Boolean = false
    var runName: String = ""
    var activeExecutionId: Long? = null
    var lastRun: RunResult? = null

    var runScopeKind by mutableStateOf(RunScopeKind.FULL)
    var runPlanLabel by mutableStateOf("")
    var runTraceBlockId by mutableStateOf<String?>(null)
    var runTimings by mutableStateOf<List<RunStepTiming>>(emptyList())
    var runStepCount by mutableStateOf(0)
    var runStoppedAtBreakpointId by mutableStateOf<String?>(null)
    var runFailedBlockId by mutableStateOf<String?>(null)
    var runFailedBlockLabel by mutableStateOf("")
    var runFailureText by mutableStateOf<String?>(null)

    var runStartedAt: Long = 0L
    var runLastTraceAt: Long = 0L
    val runTraceTimings = mutableListOf<RunStepTiming>()

    var runJob: Job? = null
    var runToken: Long = 0L
    var runTargetUrl: String = ""
    var runAuthHeader: String? = null
    var runClient: McpClient? = null
    var runTargetLockToastAt: Long = 0L
}
