package com.autojs6.studio.ui.panes

import com.autojs6.studio.ui.*

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.autojs6.studio.diagnose.Level
import com.autojs6.studio.store.ProjectRepo
import com.autojs6.studio.catalog.Catalog
import com.autojs6.studio.ui.BeginnerCopy
import com.autojs6.studio.ui.Palette as P
import com.autojs6.studio.ui.StudioState
import com.autojs6.studio.ui.components.Badge
import com.autojs6.studio.ui.components.BadgeKind
import com.autojs6.studio.ui.components.Chip
import com.autojs6.studio.ui.components.EmptyHint
import com.autojs6.studio.ui.components.KV
import com.autojs6.studio.ui.components.SectionTabs
import com.autojs6.studio.ui.fields.DropdownField
import com.autojs6.studio.ui.fields.EditableDropdownField
import com.autojs6.studio.ui.fields.InlineField
import com.autojs6.studio.ui.fields.SearchField

@Composable
fun TestPane(state: StudioState, modifier: Modifier = Modifier) {
    val project = state.repo.current
    Column(modifier) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("测试用例", fontSize = 11.sp, color = P.textDim)
            Spacer(Modifier.weight(1f))
            SmallButton("+ 用例") { state.repo.addTest(); state.commit() }
            Spacer(Modifier.width(5.dp))
            if (state.testsRunning) SmallButton("■ 停止", primary = true) { state.stopRun() }
            else SmallButton("运行全部", primary = true) { state.runTests() }
        }

        LazyColumn(Modifier.weight(1f).padding(horizontal = 10.dp)) {
            if (project.tests.isEmpty()) {
                item { EmptyHint("还没有用例，点右上「+ 用例」") }
            }
            if (project.tests.isNotEmpty()) {
                item {
                    Text(
                        "可用：\$setScreen / \$state / \$run / \$log / assert",
                        fontSize = 9.5.sp, color = P.textDim,
                        modifier = Modifier.padding(top = 6.dp, bottom = 10.dp)
                    )
                }
            }
            items(count = project.tests.size, key = { i -> project.tests[i].id }) { i ->
                val t = project.tests[i]
                var name by remember(t.id, t.name) { mutableStateOf(t.name) }
                var code by remember(t.id, t.code) { mutableStateOf(t.code) }
                val result = state.testResults.firstOrNull { it.id == t.id }

                Column(
                    Modifier.fillMaxWidth().padding(vertical = 4.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(P.panelAlt)
                        .padding(8.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Chip("T${i + 1}", P.accent)
                        Spacer(Modifier.width(6.dp))
                        InlineField(
                            value = name,
                            onValueChange = { name = it; state.repo.updateTest(t.id, name = it) },
                            placeholder = "用例名",
                            modifier = Modifier.weight(1f),
                            onEditingFinished = { state.repo.endParamEdit() }
                        )
                        // 结果放在标题行：一列用例扫一眼就知道哪个挂了，不用逐张卡片找底部徽标。
                        result?.let {
                            Spacer(Modifier.width(6.dp))
                            Badge(if (it.ok) "通过" else "失败", if (it.ok) BadgeKind.OK else BadgeKind.ERR)
                        }
                        Spacer(Modifier.width(5.dp))
                        Text(
                            "✕", fontSize = 11.sp, color = P.err.copy(alpha = 0.8f),
                            // 删用例是没确认步骤的（跟积木卡片一致），但至少要立刻说清楚能撤销，
                            // 否则手机上误触一次就以为代码没了。
                            modifier = Modifier.clickable {
                                state.repo.removeTest(t.id)
                                state.commit()
                                state.toast("已删除用例，点顶栏「撤销」可恢复")
                            }.padding(3.dp)
                        )
                    }
                    Spacer(Modifier.height(5.dp))
                    InlineField(
                        value = code,
                        onValueChange = { code = it; state.repo.updateTest(t.id, code = it) },
                        placeholder = "断言代码",
                        mono = true,
                        singleLine = false,
                        minLines = 4,
                        modifier = Modifier.fillMaxWidth(),
                        onEditingFinished = { state.repo.endParamEdit() }
                    )
                    Spacer(Modifier.height(5.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        SmallButton("运行此用例") { state.runTests(listOf(t.id)) }
                    }
                    result?.takeIf { !it.ok && it.error.isNotEmpty() }?.let {
                        Text(
                            it.error, fontSize = 10.5.sp, color = P.err,
                            fontFamily = FontFamily.Monospace,
                            modifier = Modifier.padding(top = 4.dp)
                        )
                    }
                }
            }
        }

        if (state.testSummary.isNotEmpty()) {
            Text(
                state.testSummary,
                fontSize = 11.sp,
                color = when {
                    state.testSummary.startsWith("运行") -> P.textDim
                    state.testResults.all { it.ok } -> P.ok
                    else -> P.err
                },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)
            )
        }
    }
}

@Composable
fun DiagPane(state: StudioState, modifier: Modifier = Modifier, beginner: Boolean = false) {
    val issues = state.issues
    val errors = issues.count { it.level == Level.ERROR }
    val warns = issues.count { it.level == Level.WARN }

    Column(modifier) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                if (beginner) "这里会告诉你哪里可能跑不通" else "静态诊断 + 运行后诊断",
                fontSize = 11.sp, color = P.textDim
            )
            Spacer(Modifier.weight(1f))
            Badge(
                if (errors > 0) "$errors 错误 · $warns 警告" else if (warns > 0) "$warns 警告" else "无问题",
                if (errors > 0) BadgeKind.ERR else if (warns > 0) BadgeKind.WARN else BadgeKind.OK
            )
        }
        LazyColumn(Modifier.weight(1f).padding(horizontal = 10.dp)) {
            if (issues.isEmpty()) {
                item {
                    EmptyHint(
                        if (beginner) "目前没发现问题，可以直接点「▶ 运行」试试。改完积木再回来检查一次就行。"
                        else "没有发现问题。改完积木记得跑一遍「测试」和「运行」。"
                    )
                }
            }
            if (issues.isNotEmpty()) {
                item {
                    Text(
                        "点带积木位置的行跳到对应积木；改完再回来检查一次",
                        fontSize = 10.sp, color = P.textDim,
                        modifier = Modifier.padding(bottom = 6.dp)
                    )
                }
            }
            items(count = issues.size) { i ->
                val issue = issues[i]
                val color = when (issue.level) {
                    Level.ERROR -> P.err
                    Level.WARN -> P.warn
                    Level.INFO -> P.info
                }
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 4.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(color.copy(alpha = 0.07f))
                        .clickable {
                            issue.blockId?.let { id ->
                                state.repo.scopeOfBlock(id)?.let { targetScope ->
                                    if (state.repo.currentScope != targetScope) state.repo.setScope(targetScope)
                                }
                                state.repo.select(id)
                                state.mobileSheet = com.autojs6.studio.ui.MobileSheet.CANVAS
                                state.toast("已跳到对应积木，改完可切回「面板 → 诊断」复查")
                            }
                        }
                        .padding(9.dp)
                ) {
                    Text(
                        when (issue.level) {
                            Level.ERROR -> "错误"
                            Level.WARN -> "警告"
                            Level.INFO -> "提示"
                        },
                        fontSize = 9.5.sp,
                        color = color,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.width(30.dp)
                    )
                    Column(Modifier.weight(1f)) {
                        Text(
                            if (beginner) BeginnerCopy.issueTitle(issue.title) else issue.title,
                            fontSize = 11.5.sp, color = P.text
                        )
                        if (issue.hint.isNotEmpty()) {
                            Text(
                                if (beginner) BeginnerCopy.issueHint(issue.title, issue.hint) else issue.hint,
                                fontSize = 10.5.sp, color = P.textDim, lineHeight = 15.sp
                            )
                        }
                        if (issue.loc.isNotEmpty()) Text(issue.loc, fontSize = 9.5.sp, color = P.textDim.copy(alpha = 0.6f))
                    }
                    // 可跳转的行给「→」提示；点项目级问题（无 blockId）不跳，去掉误导。
                    if (issue.blockId != null) {
                        Spacer(Modifier.width(4.dp))
                        Text("→", fontSize = 13.sp, color = P.accent)
                    }
                }
            }
        }
    }
}

/** 分步搭建的全局状态条：不管当前在哪个阶段，都显示最近一次操作的结果。 */
@Composable
internal fun StepStatusBar(state: StudioState) {
    val text = state.stepStatus
    if (text.isBlank() && !state.stepBusy) return
    val shown = text.ifBlank { "正在处理…" }
    val color = when {
        shown.startsWith("✓") || shown.startsWith("已") -> P.ok
        shown.contains("失败") || shown.contains("没") || shown.contains("超时") || shown.contains("注意") -> P.warn
        else -> P.info
    }
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(P.panelAlt).padding(8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Box(Modifier.width(6.dp).height(6.dp).clip(RoundedCornerShape(3.dp)).background(color))
        Text(shown, fontSize = 10.sp, color = color, modifier = Modifier.weight(1f))
    }
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun DevicePane(state: StudioState, modifier: Modifier = Modifier) {
    val project = state.repo.current
    // 标签页放在 State 里：外面（「快速开始」首页）可以直接切到指定标签。
    val tab = state.deviceTab
    val connected = state.deviceStatusLevel == "ok" || state.deviceInfo != null

    // 进入任一子页先自动探活：连上了就直接展示内容，不再让用户先看一条「未连接」横幅。
    // 顶栏左上角已经常驻连接状态，这里只负责「进来就能用」。
    LaunchedEffect(tab) {
        if (tab != "connect" && !connected) state.connectDevice()
    }

    // 分步搭建在嵌入模式下也用 LazyColumn 承载长列表，因此不能再套一层 verticalScroll
    // （嵌套滚动会让 LazyColumn 拿到无限高度）。其余子页保持原有滚动容器。
    val scrollState = rememberScrollState()
    Column(
        modifier
            .then(if (tab == "guide") Modifier else Modifier.verticalScroll(scrollState))
            .padding(10.dp)
    ) {
        // 按使用逻辑排序：连接 → 快捷控制 → 分步搭建 → 工具。
        SectionTabs(
            tabs = listOf(
                "connect" to "连接",
                "control" to "快捷控制",
                "guide" to "分步搭建",
                "tools" to "工具"
            ),
            selected = tab,
            onSelect = { id ->
                // 「分步搭建」进入独立全屏页；其余子页保持原布局。
                if (id == "guide") state.enterStepFullscreen() else state.deviceTab = id
            }
        )
        Spacer(Modifier.height(10.dp))

        // 自动探活失败才提示，且只占一行；连接状态本身由顶栏负责，这里不重复占地方。
        if (tab != "connect" && !connected && state.deviceStatusLevel == "err") {
            Row(
                Modifier.fillMaxWidth().padding(bottom = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    "真机未连上，内容不可用",
                    fontSize = 10.sp, color = P.warn, modifier = Modifier.weight(1f)
                )
                SmallButton("去连接", primary = true) { state.deviceTab = "connect" }
            }
        }

        when (tab) {
            "control" -> DeviceQuickControlPane(state)
            "guide" -> {
                StepStageContent(state, connected, Modifier.weight(1f))
                StepGuideFooter(state)
            }
            "connect" -> {
            Spacer(Modifier.height(2.dp))
            // ---------- AutoJs6 MCP ----------
            Surface(
                color = P.panelAlt,
                shape = RoundedCornerShape(8.dp),
                border = androidx.compose.foundation.BorderStroke(1.dp, P.border)
            ) {
                Column(Modifier.fillMaxWidth().padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("AutoJs6 MCP（真机自动化）", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = P.text)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        var expanded by remember { mutableStateOf(false) }
                        androidx.compose.foundation.layout.Box(Modifier.weight(1f)) {
                            Row(
                                Modifier.fillMaxWidth().clip(RoundedCornerShape(5.dp))
                                    .background(P.codeBg)
                                    .clickable { expanded = true }
                                    .padding(horizontal = 8.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                // 手机上这块只有 300 多 dp：去掉 http:// 和 /mcp，型号 + IP:端口 才放得下。
                                Text(
                                    project.bridge.devices.firstOrNull { it.url == project.bridge.url }?.let {
                                        val host = it.url.removePrefix("http://").removePrefix("https://").removeSuffix("/mcp")
                                        "${it.name} · $host"
                                    } ?: "已保存设备（${project.bridge.devices.size}）",
                                    fontSize = 11.sp, color = P.text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f)
                                )
                                Text("▾", fontSize = 9.sp, color = P.textDim)
                            }
                            androidx.compose.material3.DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                                project.bridge.devices.forEach { d ->
                                    androidx.compose.material3.DropdownMenuItem(
                                        text = {
                                            Row(verticalAlignment = Alignment.CenterVertically) {
                                                Text("${d.name} · ${d.url}", fontSize = 11.sp, modifier = Modifier.weight(1f))
                                                // ✕ 删除：切走（若为当前设备）再移除，避免下拉里残留无效项。
                                                Text(
                                                    "✕",
                                                    fontSize = 11.sp,
                                                    color = P.err.copy(alpha = 0.8f),
                                                    modifier = Modifier
                                                        .clip(RoundedCornerShape(3.dp))
                                                        .clickable {
                                                            expanded = false
                                                            state.deleteSavedDevice(d.url)
                                                        }
                                                        .padding(horizontal = 6.dp, vertical = 2.dp)
                                                )
                                            }
                                        },
                                        onClick = { expanded = false; state.switchDevice(d.url) }
                                    )
                                }
                            }
                        }
                        Spacer(Modifier.width(6.dp))
                        SmallButton("保存当前") { state.saveCurrentDevice() }
                    }

                    // 导入：插件页「复制配置」→ 这里一键读剪贴板；也能选文件（mcp.txt / .json）或手动粘贴。
                    Text("导入 AutoJs6 MCP 配置", fontSize = 11.sp, color = P.textDim)
                    androidx.compose.foundation.layout.FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        SmallButton("从剪贴板导入", primary = true) { state.importMcpFromClipboard() }
                        if (state.platformRef.supportsFileDialogs) SmallButton("从文件导入") { state.importMcpFromFile() }
                        SmallButton("复制全部配置") { state.exportMcpConfig() }
                    }
                    InlineField(
                        state.mcpImportText, { state.mcpImportText = it },
                        placeholder = "或粘贴到这里：mcpServers JSON / http://IP:9637/mcp 令牌 / 只写 IP，每行一台",
                        mono = true, singleLine = false, minLines = 2, maxLines = 6,
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (state.mcpImportText.isNotBlank()) {
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            SmallButton("导入粘贴内容", primary = true) { state.importMcpFromText() }
                            SmallButton("清空") { state.mcpImportText = "" }
                        }
                    }

                    Text("MCP 桥接地址", fontSize = 11.sp, color = P.textDim)
                    InlineField(state.bridgeUrl, { state.updateBridgeUrl(it) }, placeholder = "http://127.0.0.1:8765/mcp", mono = true, modifier = Modifier.fillMaxWidth())
                    Text("从 AutoJs6「插件中心 → MCP Server」复制，或直连 http://手机IP:9637/mcp", fontSize = 9.5.sp, color = P.textDim)

                    Text("令牌（已预置内网设备令牌；默认记住在本机私有存储，可关闭下方开关改为只留内存）", fontSize = 11.sp, color = P.textDim)
                    var showToken by remember { mutableStateOf(false) }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        InlineField(
                            state.bridgeToken,
                            { state.updateBridgeToken(it) },
                            placeholder = "Bearer token（没有就留空）",
                            mono = true,
                            visualTransformation = if (showToken) VisualTransformation.None else PasswordVisualTransformation(),
                            modifier = Modifier.weight(1f)
                        )
                        SmallButton(if (showToken) "隐藏" else "显示") { showToken = !showToken }
                    }
                    TinyToggle("记住本机令牌与密钥（写进本机私有存储，不进项目文件）", state.rememberToken) { state.changeRememberToken(it) }

                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        SmallButton("连接并读取设备", primary = true) { state.connectDevice() }
                        SmallButton("Ping") { state.pingDevice() }
                    }

                    // 连接成功 → 设备信息直接显示在连接页（不再单独放一个标签）
                    state.deviceInfo?.let { info ->
                        Spacer(Modifier.height(4.dp))
                        Text("设备信息", fontSize = 11.sp, color = P.textDim)
                        KV("厂商 / 型号", "${info.manufacturer.ifBlank { "-" }} / ${info.model.ifBlank { "-" }}")
                        KV("Android", "${info.androidRelease.ifBlank { "-" }} (API ${info.androidApi.ifBlank { "-" }})")
                        KV("无障碍服务", if (info.accessibilityReady) "已开启（可以找控件）" else "未开启（找不到控件）")
                        if (info.batteryPercent.isNotBlank()) KV("电量", "${info.batteryPercent}%")
                        KV("AutoJs6", "${info.versionName.ifBlank { "-" }} (${info.versionCode.ifBlank { "-" }})")
                        KV("MCP 插件", "${info.plugin.ifBlank { "-" }} / ${info.pluginId.ifBlank { "-" }}")
                        KV("进程", info.process.ifBlank { "-" })
                    }
                }
            }

            Spacer(Modifier.height(10.dp))
            // ---------- ProxyPin MCP ----------
            Surface(
                color = P.panelAlt,
                shape = RoundedCornerShape(8.dp),
                border = androidx.compose.foundation.BorderStroke(1.dp, P.border)
            ) {
                Column(Modifier.fillMaxWidth().padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("ProxyPin MCP（抓包流量）", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = P.text)
                    // 已保存的 ProxyPin 设备：切换 / 删除（与 AutoJs6 设备同一套交互）
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        var ppExpanded by remember { mutableStateOf(false) }
                        androidx.compose.foundation.layout.Box(Modifier.weight(1f)) {
                            Row(
                                Modifier.fillMaxWidth().clip(RoundedCornerShape(5.dp))
                                    .background(P.codeBg)
                                    .clickable { ppExpanded = true }
                                    .padding(horizontal = 8.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    project.bridge.proxyPinDevices.firstOrNull { it.url == state.proxyPinUrl }?.let {
                                        val host = it.url.removePrefix("http://").removePrefix("https://").removeSuffix("/mcp")
                                        "${it.name} · $host"
                                    } ?: "已保存 ProxyPin 设备（${project.bridge.proxyPinDevices.size}）",
                                    fontSize = 11.sp, color = P.text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f)
                                )
                                Text("▾", fontSize = 9.sp, color = P.textDim)
                            }
                            androidx.compose.material3.DropdownMenu(expanded = ppExpanded, onDismissRequest = { ppExpanded = false }) {
                                project.bridge.proxyPinDevices.forEach { d ->
                                    androidx.compose.material3.DropdownMenuItem(
                                        text = {
                                            Row(verticalAlignment = Alignment.CenterVertically) {
                                                Text("${d.name} · ${d.url}", fontSize = 11.sp, modifier = Modifier.weight(1f))
                                                Text(
                                                    "✕",
                                                    fontSize = 11.sp,
                                                    color = P.err.copy(alpha = 0.8f),
                                                    modifier = Modifier
                                                        .clip(RoundedCornerShape(3.dp))
                                                        .clickable {
                                                            ppExpanded = false
                                                            state.deleteSavedProxyPinDevice(d.url)
                                                        }
                                                        .padding(horizontal = 6.dp, vertical = 2.dp)
                                                )
                                            }
                                        },
                                        onClick = { ppExpanded = false; state.switchProxyPinDevice(d.url) }
                                    )
                                }
                            }
                        }
                        Spacer(Modifier.width(6.dp))
                        SmallButton("保存当前") { state.saveCurrentProxyPinDevice() }
                    }
                    InlineField(
                        state.proxyPinUrl, { state.updateProxyPinUrl(it) },
                        placeholder = "ProxyPin MCP 地址，例如 http://127.0.0.1:9127/mcp（手机端以面板显示为准）",
                        mono = true, modifier = Modifier.fillMaxWidth()
                    )
                    var showProxyToken by remember { mutableStateOf(false) }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        InlineField(
                            state.proxyPinToken,
                            { state.updateProxyPinToken(it) },
                            placeholder = "ProxyPin 鉴权 Token（不写入项目文件）",
                            mono = true,
                            visualTransformation = if (showProxyToken) VisualTransformation.None else PasswordVisualTransformation(),
                            modifier = Modifier.weight(1f)
                        )
                        SmallButton(if (showProxyToken) "隐藏" else "显示") { showProxyToken = !showProxyToken }
                    }
                    Text("导入 ProxyPin 配置（mcpServers JSON / URL / IP）", fontSize = 11.sp, color = P.textDim)
                    androidx.compose.foundation.layout.FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        SmallButton("从剪贴板导入", primary = true) { state.importProxyPinFromClipboard() }
                        if (state.platformRef.supportsFileDialogs) SmallButton("从文件导入") { state.importProxyPinFromFile() }
                        SmallButton("复制全部配置") { state.exportProxyPinConfig() }
                    }
                    InlineField(
                        state.proxyPinImportText, { state.proxyPinImportText = it },
                        placeholder = "或粘贴到这里：mcpServers JSON / http://IP:9127/mcp 令牌 / 只写 IP",
                        mono = true, singleLine = false, minLines = 2, maxLines = 6,
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (state.proxyPinImportText.isNotBlank()) {
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            SmallButton("导入粘贴内容", primary = true) { state.importProxyPinFromText() }
                            SmallButton("清空") { state.proxyPinImportText = "" }
                        }
                    }
                    Text("抓包域名过滤（可选，如 ms.jr.jd.com）", fontSize = 11.sp, color = P.textDim)
                    InlineField(
                        state.proxyPinDomainFilter, { state.updateProxyPinDomainFilter(it) },
                        placeholder = "留空抓全部域名",
                        mono = true, modifier = Modifier.fillMaxWidth()
                    )
                    // 与 AutoJs6 卡对齐：连接测试按钮 + 状态
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        SmallButton("测试连接", primary = true) { state.testProxyPinConnection() }
                        if (state.proxyPinTestStatus.isNotBlank()) {
                            Text(
                                state.proxyPinTestStatus,
                                fontSize = 9.5.sp,
                                color = when (state.proxyPinTestLevel) {
                                    "ok" -> P.ok
                                    "err" -> P.err
                                    "run" -> P.info
                                    else -> P.textDim
                                },
                                maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f)
                            )
                        }
                    }
                    if (state.trafficDomains.isNotEmpty()) {
                        Text("抓到的域名（点一个自动填入过滤）：", fontSize = 9.5.sp, color = P.textDim)
                        androidx.compose.foundation.layout.FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            state.trafficDomains.forEach { d ->
                                SmallButton(d) { state.updateProxyPinDomainFilter(d) }
                            }
                        }
                    }
                }
            }
            }
                "tools" -> {
                    androidx.compose.runtime.LaunchedEffect(Unit) { state.loadToolModules() }
                    // 已连接就自动拉工具清单：不用再点一次「工具清单」才看到列表。
                    androidx.compose.runtime.LaunchedEffect(connected) {
                        if (connected && state.deviceToolNames.isEmpty() && !state.deviceToolRunning) {
                            state.listDeviceTools()
                        }
                    }
                    Spacer(Modifier.height(2.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        SmallButton(if (state.deviceToolRunning) "加载中…" else "工具清单", primary = state.deviceToolNames.isEmpty()) { state.listDeviceTools() }
                        if (state.deviceToolNames.isNotEmpty()) Text(
                            "已加载 ${state.deviceToolNames.size} 个 AutoJs6 工具" +
                                (if (state.proxyPinToolNames.isNotEmpty()) "、" + state.proxyPinToolNames.size + " 个 ProxyPin 工具" else ""),
                            fontSize = 9.5.sp, color = P.ok
                        )
                    }
                    // ProxyPin 的连接状态与失败原因直接摆在这里：抓包工具和真机工具是并列来源，
                    // 只显示「ProxyPin 工具（0）」等于没说清到底哪一步没成。
                    if (state.proxyPinTestStatus.isNotBlank()) {
                        Text(
                            "ProxyPin：${state.proxyPinTestStatus}",
                            fontSize = 9.sp,
                            color = when (state.proxyPinTestLevel) {
                                "ok" -> P.ok
                                "err" -> P.warn
                                else -> P.textDim
                            }
                        )
                    }
                    if (state.proxyPinToolsError.isNotBlank()) {
                        Text("ProxyPin 工具：${state.proxyPinToolsError}", fontSize = 9.sp, color = P.warn)
                    }
                    if (state.deviceToolsText.isNotBlank()) {
                        Spacer(Modifier.height(4.dp))
                        Text(state.deviceToolsText, fontSize = 9.5.sp, color = P.textDim)
                    }
                    if (state.deviceToolNames.isEmpty()) {
                        Text("还没有工具列表：先点上面的「工具清单」。", fontSize = 10.sp, color = P.textDim)
                    }
                    if (state.deviceToolNames.isNotEmpty()) {
                        Spacer(Modifier.height(8.dp))
                        Text("直接调用工具", fontSize = 11.sp, color = P.textDim)
                        Text("从下面的分类里点一个工具，参数填好点执行；结果会脱敏后显示在下面。可把常用工具+参数保存成「工具模块」复用。", fontSize = 9.5.sp, color = P.textDim)
                        Spacer(Modifier.height(4.dp))
            ToolPickerCards(state)
            run {
                val tool = state.deviceToolNameDraft
                val td = com.autojs6.studio.bridge.McpToolLabels.desc(tool, state.currentToolDescription(tool))
                if (td.isNotBlank()) Text("说明：$td", fontSize = 9.5.sp, color = P.info)
            }
            Spacer(Modifier.height(4.dp))
            val params = state.toolParamsFor(state.deviceToolNameDraft)
            if (params.isNotEmpty()) {
                Text("参数（点 ▾ 选预置值，也可手输）：", fontSize = 9.5.sp, color = P.textDim)
                params.forEach { p ->
                    val cur = state.deviceToolParamValues[p.name].orEmpty()
                    Text(
                        com.autojs6.studio.bridge.McpToolLabels.paramLabel(p.name) +
                            (if (p.required) " *" else "") +
                            (if (p.type != "string") " · ${p.type}" else ""),
                        fontSize = 10.sp, color = P.text
                    )
                    EditableDropdownField(
                        value = cur,
                        onValueChange = { v ->
                            state.setToolParam(p.name, v)
                            state.rememberToolParamValue(state.deviceToolNameDraft, p, v)
                        },
                        items = state.toolParamPresets(state.deviceToolNameDraft, p),
                        placeholder = "输入或点「预置」选择",
                        mono = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    run {
                        val pdesc = com.autojs6.studio.bridge.McpToolLabels.paramDesc(p.name, p.desc)
                        if (pdesc.isNotBlank()) Text(pdesc, fontSize = 9.sp, color = P.textDim)
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    SmallButton(if (state.deviceToolRunning) "执行中…" else "执行工具", primary = true) {
                        if (!state.deviceToolRunning) state.runDeviceToolFromForm(state.deviceToolNameDraft)
                    }
                    SmallButton("清空参数") { params.forEach { state.setToolParam(it.name, "") } }
                }
            } else {
                InlineField(
                    state.deviceToolArgsDraft,
                    { state.deviceToolArgsDraft = it },
                    placeholder = "参数 JSON，例如 {\"lines\": 20}",
                    mono = true,
                    singleLine = false,
                    minLines = 2,
                    maxLines = 4,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(4.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    SmallButton(if (state.deviceToolRunning) "执行中…" else "执行工具", primary = true) {
                        if (!state.deviceToolRunning) state.runDeviceTool(state.deviceToolNameDraft, state.deviceToolArgsDraft)
                    }
                    SmallButton("参数清空 {}") { state.deviceToolArgsDraft = "{}" }
                }
            }
            ToolModulesSection(state)
            if (state.deviceToolResult.isNotBlank()) {
                Spacer(Modifier.height(6.dp))
                Text(
                    state.deviceToolResult,
                    fontSize = 10.sp,
                    fontFamily = FontFamily.Monospace,
                    color = P.text,
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(5.dp)).background(P.codeBg).padding(6.dp)
                )
            }
        }
            }


        }
    }
}

/** 分步搭建页内联手势条；操作不离开当前工作流。 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
internal fun InlineStepControlStrip(state: StudioState) {
    val active = state.quickControlBusy
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(10.dp),
        colors = CardDefaults.cardColors(containerColor = P.panelAlt),
        border = BorderStroke(1.dp, P.info.copy(alpha = 0.38f))
    ) {
        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("搭建过程中直接控制", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = P.text)
                    Text(
                        state.quickControlForeground.ifBlank { "手势完成后会显示当前前台 App" },
                        fontSize = 8.5.sp, color = P.textDim, maxLines = 1, overflow = TextOverflow.Ellipsis
                    )
                }
                SmallButton(if (active) "处理中…" else "刷新") {
                    if (!active) state.refreshQuickControlForeground()
                }
            }
            androidx.compose.foundation.layout.FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                SmallButton("← 返回", primary = true) { if (!active) { state.quickRecentsOpen = false; state.quickPressKey("back", "返回") } }
                SmallButton("⌂ 主页") { if (!active) { state.quickRecentsOpen = false; state.quickPressKey("home", "主页") } }
                SmallButton(if (state.quickRecentsOpen) "▣ 最近任务 ✓" else "▣ 最近任务") {
                    if (!active) state.openQuickRecents()
                }
                SmallButton("⌄ 下滑") { if (!active) state.quickScroll(true, "页面下滑") }
                SmallButton("⌃ 上滑") { if (!active) state.quickScroll(false, "页面上滑") }
                SmallButton("通知") { if (!active) state.quickPressKey("notifications", "打开通知栏") }
                SmallButton(if (state.floatingBarOn) "悬浮条 ✓" else "悬浮条") {
                    state.setFloatingBar(!state.floatingBarOn)
                }
            }
            // 最近任务面板打开后：左右滑动选卡片，点名称直接切回该应用。
            if (state.quickRecentsOpen) {
                androidx.compose.foundation.layout.FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    SmallButton("◀ 上一屏") { if (!active) state.scrollQuickRecents("left") }
                    SmallButton("▶ 下一屏") { if (!active) state.scrollQuickRecents("right") }
                    state.quickRecentTasks.forEach { title ->
                        SmallButton(title) { if (!active) state.pickQuickRecentTask(title) }
                    }
                }
                if (state.quickRecentTasks.isEmpty()) {
                    Text("没读到任务卡片：点「◀」「▶」滑动后再试，或直接在屏幕上选择。", fontSize = 8.5.sp, color = P.warn)
                }
            }
            if (state.quickControlStatus.isNotBlank()) {
                Text(state.quickControlStatus, fontSize = 8.5.sp, color = if (state.quickControlStatus.contains("失败")) P.warn else P.info)
            }
        }
    }
}

/** 已连接真机的日常操作面板：所有动作均走 AutoJs6 MCP，不依赖坐标脚本。 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun DeviceQuickControlPane(state: StudioState) {
    val active = state.quickControlBusy
    val foreground = state.quickControlForeground
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp),
            colors = CardDefaults.cardColors(containerColor = P.panel),
            border = BorderStroke(1.dp, P.accent.copy(alpha = 0.35f))
        ) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("① 当前设备", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = P.text)
                        Text(
                            foreground.ifBlank { "尚未读取；点右侧刷新确认前台 App" },
                            fontSize = 9.5.sp, color = P.textDim, maxLines = 2, overflow = TextOverflow.Ellipsis
                        )
                    }
                    SmallButton(if (active) "处理中…" else "刷新") {
                        if (!active) state.refreshQuickControlForeground()
                    }
                }
                Text(state.quickControlStatus, fontSize = 9.5.sp, color = if (state.quickControlStatus.contains("失败")) P.warn else P.info)
            }
        }

        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp),
            colors = CardDefaults.cardColors(containerColor = P.panel),
            border = BorderStroke(1.dp, P.info.copy(alpha = 0.35f))
        ) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("② 手势条", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = P.text)
                Text("常用系统键与页面滚动；执行后会自动刷新前台应用标识。", fontSize = 9.5.sp, color = P.textDim)
                androidx.compose.foundation.layout.FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    SmallButton("← 返回", primary = true) { if (!active) state.quickPressKey("back", "返回") }
                    SmallButton("⌂ 主页") { if (!active) state.quickPressKey("home", "主页") }
                    SmallButton("▣ 最近任务") { if (!active) state.quickPressKey("recents", "最近任务") }
                    SmallButton("⌄ 下滑") { if (!active) state.quickScroll(true, "页面下滑") }
                    SmallButton("⌃ 上滑") { if (!active) state.quickScroll(false, "页面上滑") }
                    SmallButton("通知栏") { if (!active) state.quickPressKey("notifications", "打开通知栏") }
                    SmallButton(if (state.floatingBarOn) "悬浮条 ✓" else "悬浮条") {
                        state.setFloatingBar(!state.floatingBarOn)
                    }
                }
                Text("上下滑是真实手势，落在页面内容区，不会误触顶部横向标签栏。", fontSize = 8.5.sp, color = P.textDim)
                if (state.floatingBarStatus.isNotBlank()) {
                    Text(
                        state.floatingBarStatus, fontSize = 8.5.sp,
                        color = if (state.floatingBarStatus.contains("失败") || state.floatingBarStatus.contains("需要")) P.warn else P.info
                    )
                }
            }
        }

        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp),
            colors = CardDefaults.cardColors(containerColor = P.panel),
            border = BorderStroke(1.dp, P.ok.copy(alpha = 0.35f))
        ) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("③ 切换 App（只在已打开的前台/后台任务之间）", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = P.text)
                        Text("打开系统最近任务面板，左右滑动选卡片，点名称切回对应应用。", fontSize = 9.5.sp, color = P.textDim)
                    }
                    SmallButton(if (active) "处理中…" else if (state.quickRecentsOpen) "重新读取" else "打开最近任务", primary = true) {
                        if (!active) state.openQuickRecents()
                    }
                }
                if (state.quickRecentsOpen) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        SmallButton("◀ 上一屏") { if (!active) state.scrollQuickRecents("left") }
                        SmallButton("▶ 下一屏") { if (!active) state.scrollQuickRecents("right") }
                    }
                    androidx.compose.foundation.layout.FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        state.quickRecentTasks.forEach { title ->
                            SmallButton(title) { if (!active) state.pickQuickRecentTask(title) }
                        }
                    }
                    if (state.quickRecentTasks.isEmpty()) {
                        Text("没读到任务卡片：点「◀」「▶」滑动后再试，或直接在屏幕上选择。", fontSize = 9.5.sp, color = P.warn)
                    }
                } else {
                    Text("尚未打开最近任务面板。", fontSize = 9.5.sp, color = P.textDim)
                }
            }
        }
    }
}

@Composable
fun HelpPane(modifier: Modifier = Modifier, beginner: Boolean = false, onGuide: () -> Unit = {}, onTemplates: () -> Unit = {}) {
    Column(modifier.verticalScroll(rememberScrollState()).padding(12.dp)) {
        if (beginner) {
            HelpSection("三步做出第一个脚本")
            HelpItem("1. 点顶栏「⋯」→「模板库」，选一个最接近你想法的现成脚本。")
            HelpItem("2. 点蓝色「▶ 运行」，在内置模拟手机里看效果——不会碰你真实的手机。")
            HelpItem("3. 想改成你自己的：点画布上的积木卡片，把里面的文字改成你屏幕上真实看到的字。")

            HelpSection("积木怎么用")
            HelpItem("积木 = 一个个动作。宽屏在左侧、手机在画布下方，点一下就会加到画布。")
            HelpItem("「点击控件 立即领取」= 找到屏幕上写着「立即领取」的按钮并点它。")
            HelpItem("「等待 1000 毫秒」= 停 1 秒，等页面加载完。")
            HelpItem("「重复 10 次」= 把里面的动作做 10 遍。")

            HelpSection("找不到要点的按钮？")
            HelpItem("先截图看一眼屏幕上真实写着什么，字要一模一样（连空格都算）。")
            HelpItem("连着手机时，点积木上的 ⌖ 可以直接从屏幕上点选，不用自己打。")
            HelpItem("实在找不到，把「点击控件」换成「点击坐标」，在截图上传坐标（换手机会失效）。")

            HelpSection("跑不通怎么办")
            HelpItem("点「⋯」→「检查问题」，它会用人话告诉你哪里可能不行。")
            HelpItem("看下面的日志：最后一行就是停下来的地方。")
            HelpItem("常见的三种：字写错了、页面还没加载完就点了、按钮在下一屏要往下滑。")

            HelpSection("想上真手机跑")
            HelpItem("先在模拟器里跑通，再考虑真机——真机上出错更难排查。")
            HelpItem("真机需要在手机装 AutoJs6 并打开「插件中心 → MCP Server」。")

            Spacer(Modifier.height(14.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SmallButton("5 步图文教程") { onGuide() }
                SmallButton("打开模板库") { onTemplates() }
            }
            Spacer(Modifier.height(10.dp))
            Text(
                "想看到代码、连接真机、录制操作？点顶栏「⋯」→「切换到完整模式」。",
                fontSize = 10.5.sp, color = P.textDim
            )
            return@Column
        }

        HelpSection("怎么用")
        HelpItem("1. 点积木（宽屏在左侧、手机在下方）追加到画布；点积木卡片选中，「面板 → 代码」里实时出代码并高亮对应行。")
        HelpItem("2. 点「运行」在内置模拟设备上执行生成的脚本；勾选「发送到真机」则调用 AutoJs6。")
        HelpItem("3. 「⋯」→「跑一遍测试」跑用例；「诊断」查静态风险与运行日志问题。")
        HelpItem("4. 「我的模块」把一组积木固化为可复用函数。")
        HelpItem("5. 积木参数旁的 ⌖ 从真机界面树点选控件，验唯一后写回选择器或坐标。")
        HelpItem("6. 「⋯」→「选择器体检」(F8) 逐个校验项目里所有选择器；「录制操作」(F9) 把手机操作转成积木。")

        HelpSection("快捷键")
        HelpItem("F5 运行 · Shift+F5 停止 · F6 测试 · F7 诊断 · F8 体检 · F9 录制")
        HelpItem("Ctrl+S 保存 · Ctrl+Z 撤销 · Ctrl+E 导出 JS · Ctrl+K 搜索积木")
        HelpItem("Delete 删除选中积木 · Esc 关闭面板/取消选中")

        HelpSection("边界")
        HelpItem("内置模拟器用 Rhino 执行生成的脚本（与 AutoJs6 同引擎），覆盖常用 API 的行为近似；真机差异（H5 渲染时机、无障碍树刷新、厂商弹窗）只能在真机上验证。")
        HelpItem("真机调用依赖 AutoJs6 MCP 插件与网络可达，失败时保留模拟运行能力。")
        HelpItem("生成的是标准 AutoJs6（Rhino）脚本，可直接导入 AutoJs6 运行。")

        HelpSection("真机录制的限制（实测）")
        HelpItem("一旦脚本常驻触摸监听，同进程的 MCP Server 就不再应答，所以录制期不通信：操作完在手机上停止脚本，再点「读取并生成」。")
        HelpItem("部分机型系统不把触摸事件分发给无障碍服务，录不到内容；此时改用 ⌖ 拾取器或「导入文件」。")
    }
}

@Composable
private fun HelpSection(title: String) {
    Text(title, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = P.text, modifier = Modifier.padding(top = 10.dp, bottom = 4.dp))
}

@Composable
private fun HelpItem(text: String) {
    Text("· $text", fontSize = 11.sp, color = P.textDim, modifier = Modifier.padding(vertical = 1.5.dp))
}

@Composable
fun SmallButton(label: String, primary: Boolean = false, enabled: Boolean = true, onClick: () -> Unit) {
    Text(
        label,
        fontSize = 10.5.sp,
        color = when {
            !enabled -> P.textDim.copy(alpha = 0.7f)
            primary -> P.onAccent
            else -> P.text
        },
        modifier = Modifier
            .clip(RoundedCornerShape(4.dp))
            .background(if (primary) P.accent.copy(alpha = if (enabled) 1f else 0.45f) else P.panelAlt)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 4.dp)
    )
}

/**
 * 一键上手的步骤指示器：自检 → 识别 → 生成并试跑，三段胶囊。
 * 依据 state.autoStep（check/detect/generate/done/fail）给每段配色：
 *   · 已完成段 → 绿底对勾
 *   · 正在进行的段 → 强调色描边 + 实心点（配合细进度条）
 *   · 未开始的段 → 灰底
 *   · fail → 整条转红，状态行换成错误色
 * 手动单步（"① 只识别"/"② 仅生成"）没走上三步链（autoStep 为空）时，只画
 * 进度条 + 状态文字，不出现三段胶囊，避免误导。
 * 不用 material3 LinearProgressIndicator，纯 Box 绘制在两端渲染一致。
 */
@Composable
private fun AutoStepIndicator(step: String, status: String, busy: Boolean) {
    val segLabels = listOf("自检", "识别 5 秒", "生成并试跑")
    val fail = step == "fail"
    val done = step == "done"
    // 走上三步链时才画胶囊：check/detect/generate/done/fail 都属于链内
    val chain = step in listOf("check", "detect", "generate", "done", "fail")
    // 当前所处段序：check→0、detect→1、generate→2、done→3（全覆盖）
    val currentIdx = when (step) {
        "check" -> 0
        "detect" -> 1
        "generate" -> 2
        else -> 3
    }
    val accent = if (fail) P.err else P.accent

    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        if (chain) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                segLabels.forEachIndexed { i, label ->
                    if (i > 0) {
                        // 段间连接线：左侧段完成才点绿
                        val lineDone = !fail && i < currentIdx
                        Box(
                            Modifier
                                .width(12.dp)
                                .height(2.dp)
                                .background(if (lineDone) P.ok else P.borderSoft)
                        )
                    }
                    val segDone = !fail && (i < currentIdx)
                    val segActive = !fail && !done && busy && i == currentIdx
                    val segColor = when {
                        fail -> P.err
                        segDone -> P.ok
                        segActive -> P.accent
                        else -> P.textDim
                    }
                    val segBg = when {
                        fail -> P.err.copy(alpha = 0.12f)
                        segDone -> P.ok.copy(alpha = 0.14f)
                        segActive -> P.accent.copy(alpha = 0.10f)
                        else -> P.panel
                    }
                    Row(
                        Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .background(segBg)
                            .border(1.dp, segColor.copy(alpha = if (segActive || segDone || fail) 0.55f else 0.35f), RoundedCornerShape(10.dp))
                            .padding(horizontal = 8.dp, vertical = 3.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Box(
                            Modifier.size(if (segActive) 6.dp else 5.dp).clip(RoundedCornerShape(50)).background(
                                when {
                                    fail -> P.err
                                    segActive -> P.accent
                                    segDone -> P.ok
                                    else -> P.textDim
                                }
                            )
                        )
                        Text(label, fontSize = 9.sp, color = segColor, fontWeight = if (segActive) FontWeight.SemiBold else FontWeight.Medium)
                    }
                }
            }
        }
        // 底部状态区：失败红条 / 成功绿条 / 进行中进度条 / 普通文字
        when {
            fail -> Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(6.dp)).background(P.err.copy(alpha = 0.10f)).padding(horizontal = 8.dp, vertical = 5.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("✕", fontSize = 10.sp, color = P.err, fontWeight = FontWeight.Bold)
                Text(status, fontSize = 9.5.sp, color = P.err, modifier = Modifier.weight(1f))
            }

            done -> Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(6.dp)).background(P.ok.copy(alpha = 0.10f)).padding(horizontal = 8.dp, vertical = 5.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("✓", fontSize = 10.sp, color = P.ok, fontWeight = FontWeight.Bold)
                Text(status, fontSize = 9.5.sp, color = P.ok, modifier = Modifier.weight(1f))
            }

            busy -> {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(3.dp))
                        .background(P.panel)
                        .height(4.dp)
                ) {
                    val progress = remember { mutableStateOf(0.25f) }
                    // 轻量往返动画：协程驱动，避免依赖 compose-animation 的具体 API
                    androidx.compose.runtime.LaunchedEffect(busy) {
                        var f = 0.25f
                        var dir = 1
                        while (true) {
                            f += dir * 0.06f
                            if (f >= 1f || f <= 0.15f) dir = -dir
                            progress.value = f.coerceIn(0.15f, 1f)
                            kotlinx.coroutines.delay(120)
                        }
                    }
                    Box(
                        Modifier
                            .fillMaxHeight()
                            .fillMaxWidth(progress.value)
                            .clip(RoundedCornerShape(3.dp))
                            .background(accent)
                    )
                }
                Text(status, fontSize = 9.5.sp, color = P.textDim)
            }

            else -> Text(status, fontSize = 9.5.sp, color = P.info)
        }
    }
}

/**
 * 把真机 MCP 工具名按第一个下划线之前的前缀分组（app_launch → "app"、script_run → "script"）。
 * 不带下划线的工具（如 device_info、ui_dump、screen_capture 这类单段名）归到 null，
 * 在下拉里显示在「其他」组之后且不带头。
 */
internal fun toolGroupOf(tool: String): String? {
    val idx = tool.indexOf('_')
    return if (idx > 0) tool.substring(0, idx) else null
}

/** 分组标题的人话：script → 脚本、app → 应用、ui → UI、files → 文件、device → 设备、screen → 截屏。 */
internal fun toolGroupLabel(group: String): String = when (group) {
    "script" -> "脚本"
    "app" -> "应用"
    "ui" -> "UI / 无障碍"
    "files" -> "文件"
    "device" -> "设备"
    "screen" -> "截屏"
    "shell" -> "Shell"
    "console" -> "控制台"
    "clipboard" -> "剪贴板"
    "http" -> "网络"
    "image" -> "图像"
    // ProxyPin 工具按动词前缀分组
    "get" -> "查询/读取"
    "list" -> "列表"
    "create" -> "新建"
    "update" -> "修改"
    "remove" -> "删除"
    "add" -> "添加"
    "search" -> "搜索"
    "toggle" -> "开关"
    "enable" -> "启用"
    "set" -> "设置"
    "export" -> "导出"
    "replay" -> "重放"
    "send" -> "发送"
    "clear" -> "清空"
    "generate" -> "生成"
    else -> group
}
/**
 * 「插入积木」选择弹窗：像三点菜单展开的积木页面，按分类列出全部积木，可搜索。
 * 点一个积木即 `stepperInsertBlock` 插入到「已录步骤」并自动关闭。
 */
@Composable
internal fun StepBlockPickerDialog(state: StudioState) {
    var q by remember { mutableStateOf("") }
    androidx.compose.material3.AlertDialog(
        onDismissRequest = { state.closeStepBlockPicker() },
        title = { Text("插入积木（从积木库选）", fontSize = 15.sp, fontWeight = FontWeight.SemiBold) },
        text = {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                SearchField(q, { q = it }, "搜索积木名…", Modifier.fillMaxWidth())
                val query = q.trim().lowercase()
                LazyColumn(Modifier.fillMaxWidth().heightIn(max = 420.dp)) {
                    Catalog.CATS.forEach { cat ->
                        val defs = Catalog.byCat(cat.id).filter { d ->
                            query.isEmpty() || Catalog.cleanName(d).lowercase().contains(query) || d.type.lowercase().contains(query)
                        }
                        if (defs.isNotEmpty()) {
                            item(key = "h_${cat.id}") {
                                Text(
                                    cat.name, fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold, color = P.accent,
                                    modifier = Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 2.dp)
                                )
                            }
                            items(defs, key = { it.type }) { d ->
                                Row(
                                    Modifier.fillMaxWidth().clip(RoundedCornerShape(5.dp))
                                        .clickable { state.stepperInsertBlock(d.type) }
                                        .padding(horizontal = 8.dp, vertical = 7.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        Catalog.cleanName(d), fontSize = 11.5.sp, color = P.text,
                                        maxLines = 1, overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Text(
                "关闭", fontSize = 12.sp, color = P.textDim,
                modifier = Modifier.clickable { state.closeStepBlockPicker() }.padding(8.dp)
            )
        }
    )
}

/** 工具「分类卡片」列表：按分类分组，点一行选中该工具（表单在下方）。 */
@Composable
private fun ToolPickerCards(state: StudioState) {
    // 两个来源分标签：AutoJs6 工具 / ProxyPin 工具
    var tab by remember { mutableStateOf(if (state.deviceToolServer == "proxypin") "proxypin" else "autojs") }
    fun switchTo(key: String) {
        tab = key
        val first = if (key == "proxypin") state.proxyPinToolNames.firstOrNull() else state.deviceToolNames.firstOrNull()
        if (first != null) state.selectDeviceTool(first)
    }
    // 与「引导生成」页顶部子标签同族：统一分段样式（选中卡浮起）。
    com.autojs6.studio.ui.components.SectionTabs(
        tabs = listOf(
            "autojs" to "AutoJs6 工具（${state.deviceToolNames.size}）",
            "proxypin" to "ProxyPin 工具（${state.proxyPinToolNames.size}）"
        ),
        selected = tab,
        onSelect = ::switchTo
    )
    Spacer(Modifier.height(6.dp))
    var q by remember { mutableStateOf("") }
    SearchField(q, { q = it }, "搜索工具（中文名或英文名）", Modifier.fillMaxWidth())
    val query = q.trim().lowercase()
    fun match(tool: String) = query.isEmpty() ||
        com.autojs6.studio.bridge.McpToolLabels.name(tool).lowercase().contains(query) ||
        tool.lowercase().contains(query)
    val names = (if (tab == "proxypin") state.proxyPinToolNames else state.deviceToolNames).filter(::match)
    if (names.isEmpty()) {
        Text(
            if (tab == "proxypin") {
                if (state.proxyPinToolsError.isNotBlank()) "ProxyPin 工具没取到：${state.proxyPinToolsError}"
                else "该来源暂无工具：确认 ProxyPin 已在「连接」页配置且可达，再点「工具清单」。"
            } else "没有匹配的工具",
            fontSize = 9.5.sp, color = if (tab == "proxypin" && state.proxyPinToolsError.isNotBlank()) P.warn else P.textDim
        )
        return
    }
    Column(
        Modifier.fillMaxWidth().heightIn(max = 300.dp)
            .clip(RoundedCornerShape(6.dp)).background(P.codeBg).padding(6.dp)
            .verticalScroll(rememberScrollState())
    ) {
        names.groupBy { toolGroupOf(it) ?: "其他" }.forEach { (g, tools) ->
            Text(
                toolGroupLabel(g), fontSize = 9.5.sp, fontWeight = FontWeight.SemiBold, color = P.textDim,
                modifier = Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 2.dp)
            )
            tools.forEach { tool ->
                ToolCardRow(state, tool, state.deviceToolNameDraft == tool && state.deviceToolServer == tab) {
                    state.selectDeviceTool(tool)
                }
            }
        }
    }
}

@Composable
private fun ToolCardRow(state: StudioState, tool: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(4.dp))
            .background(if (selected) P.panelAlt else Color.Transparent)
            .clickable { onClick() }
            .padding(horizontal = 6.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Text(
            com.autojs6.studio.bridge.McpToolLabels.name(tool), fontSize = 11.sp,
            color = if (selected) P.accent else P.text, modifier = Modifier.weight(1f),
            maxLines = 1, overflow = TextOverflow.Ellipsis
        )
        Text(tool, fontSize = 8.sp, color = P.textDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun ToolModulesSection(state: StudioState) {
    Spacer(Modifier.height(8.dp))
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("我的工具模块（可复用 / 流程）", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = P.textDim, modifier = Modifier.weight(1f))
        SmallButton("＋ 保存当前工具为模块") { state.openToolModuleSave() }
    }
    if (state.toolModules.isEmpty()) {
        Text("把常用「工具 + 参数」保存成模块：列表里一键运行；多个模块可「依次运行」当流程串起来。", fontSize = 9.sp, color = P.textDim)
    } else {
        state.toolModules.forEach { m ->
            Row(
                Modifier.fillMaxWidth().padding(top = 4.dp).clip(RoundedCornerShape(6.dp)).background(P.panelAlt).padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Column(Modifier.weight(1f)) {
                    Text(m.name, fontSize = 11.sp, color = P.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        "${com.autojs6.studio.bridge.McpToolLabels.name(m.tool)} · ${m.argsJson.take(60)}",
                        fontSize = 8.5.sp, color = P.textDim, maxLines = 1, overflow = TextOverflow.Ellipsis
                    )
                }
                SmallButton("运行") { state.runToolModule(m) }
                SmallButton("删除") { state.deleteToolModule(m.id) }
            }
        }
        Spacer(Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            SmallButton(if (state.toolFlowRunning) "运行中…" else "▶ 依次运行全部（流程）", primary = true) { state.runAllToolModules() }
        }
        if (state.toolFlowResult.isNotBlank()) {
            Text(
                state.toolFlowResult, fontSize = 9.sp, color = P.textDim, fontFamily = FontFamily.Monospace,
                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(5.dp)).background(P.codeBg).padding(6.dp)
            )
        }
    }
    if (state.toolModuleSaveOpen) ToolModuleSaveDialog(state)
}

@Composable
private fun ToolModuleSaveDialog(state: StudioState) {
    androidx.compose.material3.AlertDialog(
        onDismissRequest = { state.closeToolModuleSave() },
        title = { Text("保存为工具模块", fontSize = 15.sp) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("给这个「${com.autojs6.studio.bridge.McpToolLabels.name(state.deviceToolNameDraft)}」模块起个名字：", fontSize = 11.sp, color = P.textDim)
                InlineField(state.toolModuleNameDraft, { state.toolModuleNameDraft = it }, placeholder = "模块名", modifier = Modifier.fillMaxWidth())
            }
        },
        confirmButton = { SmallButton("保存", primary = true) { state.confirmSaveToolModule() } },
        dismissButton = {
            Text("取消", fontSize = 12.sp, color = P.textDim, modifier = Modifier.clickable { state.closeToolModuleSave() }.padding(8.dp))
        }
    )
}
