package com.autojs6.studio.ui

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.autojs6.studio.security.RedactionReport
import kotlinx.coroutines.Job

/**
 * ProxyPin 抓包配置、连通性探活与历史/详情浏览的独立状态容器。
 *
 * 从 [StudioState] 拆出后，抓包面板的所有可变状态与协程句柄收拢在一处，
 * 避免与画布/真机运行状态混在一起。
 */
@Stable
internal class ProxyPinUiState {
    var url by mutableStateOf("http://127.0.0.1:9127/mcp")
    var token by mutableStateOf("")
    var domainFilter by mutableStateOf("")
    var testStatus by mutableStateOf("")
    var testLevel by mutableStateOf("idle")
    var testJob: Job? = null
    var lastTrafficReport by mutableStateOf<RedactionReport?>(null)
    var histories by mutableStateOf<List<ProxyPinHistorySession>>(emptyList())
    var selectedHistoryId by mutableStateOf<Long?>(null)
    var bodySearchQuery by mutableStateOf("")
    var selectedFlowId by mutableStateOf("")
    var selectedDetailText by mutableStateOf("")
    var selectedResponseKeys by mutableStateOf<List<String>>(emptyList())
    var sslDiagnosis by mutableStateOf("")
    var actionBusy by mutableStateOf(false)
    var conn by mutableStateOf("idle")
    var lastOkAt by mutableStateOf(0L)
}
