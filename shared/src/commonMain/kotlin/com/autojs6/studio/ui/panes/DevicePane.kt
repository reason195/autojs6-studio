@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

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
import androidx.compose.foundation.shape.CircleShape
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
import com.autojs6.studio.diagnose.DiagSummary
import com.autojs6.studio.diagnose.Diagnose
import com.autojs6.studio.diagnose.Issue
import com.autojs6.studio.diagnose.Level
import com.autojs6.studio.store.ProjectRepo
import com.autojs6.studio.catalog.Catalog
import com.autojs6.studio.ui.Palette as P
import com.autojs6.studio.ui.StudioState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.layout.PaddingValues
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.Icon
import com.autojs6.studio.ui.components.Badge
import com.autojs6.studio.ui.components.BadgeKind
import com.autojs6.studio.ui.components.Chip
import com.autojs6.studio.ui.components.CollapsibleCard
import com.autojs6.studio.ui.components.Divider
import com.autojs6.studio.ui.components.EmptyHint
import com.autojs6.studio.ui.components.EmptyStateCard
import com.autojs6.studio.ui.components.KV
import com.autojs6.studio.ui.components.SectionTabs
import com.autojs6.studio.ui.components.StudioCard
import com.autojs6.studio.ui.components.badgeKindOf
import com.autojs6.studio.ui.fields.EditableDropdownField
import com.autojs6.studio.ui.fields.InlineField
import com.autojs6.studio.ui.fields.SearchField

@Composable
fun DevicePane(state: StudioState, modifier: Modifier = Modifier) {
    val project = state.repo.current
    // 标签页放在 State 里：外面（「快速开始」首页）可以直接切到指定标签。
    // 分步搭建已升为底部导航的一级分栏，状态里残留的 "guide"、旧的 "control" 都回落到连接页。
    val tab = if (state.deviceTab == "control" || state.deviceTab == "guide") "connect" else state.deviceTab
    val connected = state.deviceStatusLevel == "ok" || state.deviceInfo != null

    // 进入任一子页先自动探活：连上了就直接展示内容，不再让用户先看一条「未连接」横幅。
    // 底栏已经常驻连接灯状态，这里只负责「进来就能用」。
    LaunchedEffect(tab) {
        if (tab != "connect" && !connected) state.connectDevice()
    }

    // 真机分栏只保留「连接 / 工具」；分步搭建已是底部导航的一级入口。
    val scrollState = rememberScrollState()
    Column(
        modifier
            .verticalScroll(scrollState)
            .padding(10.dp)
    ) {
        SectionTabs(
            tabs = listOf(
                "connect" to "连接",
                "tools" to "工具"
            ),
            selected = tab,
            onSelect = { id -> state.deviceTab = id }
        )
        Spacer(Modifier.height(10.dp))

        // 自动探活失败才提示，且只占一行；连接状态本身由底栏连接灯负责，这里不重复占地方。
        if (tab != "connect" && !connected && state.deviceStatusLevel == "err") {
            Row(
                Modifier.fillMaxWidth().padding(bottom = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    "真机未连上，内容不可用",
                    fontSize = 10.5.sp, color = P.warn, modifier = Modifier.weight(1f)
                )
                SmallButton("去连接", primary = true) { state.deviceTab = "connect" }
            }
        }

        when (tab) {
            "connect" -> {
            // 先显示已核实的设备摘要，手动配置和其他服务默认折叠。
            var ajConfigOpen by remember(project.bridge.url) {
                mutableStateOf(!connected && (state.bridgeUrl.isBlank() || project.bridge.devices.isEmpty()))
            }
            var deviceDetailOpen by remember(state.deviceInfo) { mutableStateOf(false) }
            var ppCardOpen by remember { mutableStateOf(false) }
            var ppConfigOpen by remember { mutableStateOf(false) }

            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                StudioCard(contentPadding = PaddingValues(12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("AutoJs6 真机", fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, color = P.text, modifier = Modifier.weight(1f))
                        Badge(if (connected) "已连接" else state.deviceStatusText.removePrefix("真机："),
                            badgeKindOf(state.deviceStatusLevel))
                    }

                    state.deviceInfo?.let { info ->
                        val summary = remember(info) { buildDeviceConnectSummary(info) }
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .background(P.codeBg)
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .clickable { deviceDetailOpen = !deviceDetailOpen },
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(
                                        summary.headline,
                                        fontSize = 11.5.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = P.text,
                                        maxLines = if (deviceDetailOpen) Int.MAX_VALUE else 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        summary.subline,
                                        fontSize = 10.5.sp,
                                        color = if (info.accessibilityReady) P.textDim else P.warn,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                Text(
                                    if (deviceDetailOpen) "收起详情" else "设备与插件详情",
                                    fontSize = 10.5.sp,
                                    color = P.accent
                                )
                                Icon(
                                    if (deviceDetailOpen) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
                                    contentDescription = if (deviceDetailOpen) "收起详情" else "展开详情",
                                    tint = P.textDim,
                                    modifier = Modifier.size(16.dp)
                                )
                            }

                            if (!info.accessibilityReady) {
                                Row(
                                    Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Text(
                                        "无障碍未开启，控件选择器将不可用（Android 13+ 请先在系统应用信息右上角「⋮」→「允许受限设置」）",
                                        fontSize = 10.5.sp,
                                        color = P.warn,
                                        modifier = Modifier.weight(1f)
                                    )
                                    SmallButton(
                                        if (state.accessibilityFixBusy) "开启中…" else "一键自动开启",
                                        primary = true,
                                        enabled = !state.accessibilityFixBusy
                                    ) { state.ensureDeviceAccessibility() }
                                }
                            }

                            if (deviceDetailOpen) {
                                Divider(Modifier.padding(vertical = 2.dp))
                                KV("型号", "${info.manufacturer.ifBlank { "-" }} ${info.model.ifBlank { "-" }}")
                                KV("系统", "Android ${info.androidRelease.ifBlank { "-" }} (API ${info.androidApi.ifBlank { "-" }})")
                                KV("无障碍", if (info.accessibilityReady) "已开启" else "未开启（找不到控件）")
                                if (info.batteryPercent.isNotBlank()) KV("电量", "${info.batteryPercent}%")
                                KV("AutoJs6", "${info.versionName.ifBlank { "-" }} (${info.versionCode.ifBlank { "-" }})")
                                if (info.plugins.isNotEmpty()) {
                                    Spacer(Modifier.height(2.dp))
                                    Text(
                                        "插件状态（${summary.installedPlugins}/${summary.totalPlugins} 已就绪）：",
                                        fontSize = 10.5.sp,
                                        color = P.textDim
                                    )
                                    androidx.compose.foundation.layout.FlowRow(
                                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                                        verticalArrangement = Arrangement.spacedBy(5.dp)
                                    ) {
                                        info.plugins.forEach { p ->
                                            val label = devicePluginLabel(p.id)
                                            Chip(
                                                text = if (p.available) "$label ✓" else "$label 未装",
                                                color = if (p.available) P.ok else P.textDim
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // 已保存设备下拉
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        var expanded by remember { mutableStateOf(false) }
                        androidx.compose.foundation.layout.Box(Modifier.weight(1f)) {
                            Row(
                                Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp))
                                    .background(P.codeBg)
                                    .border(1.dp, P.border, RoundedCornerShape(8.dp))
                                    .clickable { expanded = true }
                                    .padding(horizontal = 10.dp, vertical = 7.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    project.bridge.devices.firstOrNull { it.url == project.bridge.url }?.let {
                                        val host = it.url.removePrefix("http://").removePrefix("https://").removeSuffix("/mcp")
                                        "${it.name} · $host"
                                    } ?: if (state.bridgeUrl.isNotBlank()) state.bridgeUrl.removePrefix("http://").removeSuffix("/mcp")
                                    else "选择已保存设备（${project.bridge.devices.size}）",
                                    fontSize = 12.sp, color = P.text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f)
                                )
                                Icon(Icons.Filled.KeyboardArrowDown, contentDescription = null, tint = P.textDim, modifier = Modifier.size(16.dp))
                            }
                            androidx.compose.material3.DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                                if (project.bridge.devices.isEmpty()) {
                                    androidx.compose.material3.DropdownMenuItem(
                                        text = { Text("暂无已保存设备", fontSize = 12.sp, color = P.textDim) },
                                        onClick = { expanded = false }
                                    )
                                }
                                project.bridge.devices.forEach { d ->
                                    androidx.compose.material3.DropdownMenuItem(
                                        text = {
                                            Row(verticalAlignment = Alignment.CenterVertically) {
                                                Text("${d.name} · ${d.url}", fontSize = 12.sp, modifier = Modifier.weight(1f))
                                                Text(
                                                    "✕",
                                                    fontSize = 11.sp,
                                                    color = P.err.copy(alpha = 0.8f),
                                                    modifier = Modifier
                                                        .clip(RoundedCornerShape(4.dp))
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
                    }

                    androidx.compose.foundation.layout.FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        SmallButton("连接设备", primary = true) { state.connectDevice() }
                        SmallButton(if (!connected) "从剪贴板导入 MCP 配置" else "从剪贴板导入", primary = !connected && state.bridgeUrl.isBlank()) {
                            state.importMcpFromClipboard()
                        }
                        // 同机回环（Android）与 USB 直连（桌面）两种免手填的入口，按平台出现。
                        DeviceConnectExtras(state)
                        SmallButton("Ping") { state.pingDevice() }
                        SmallButton("手机脚本") { state.openDeviceScriptsDialog() }
                        if (state.onFloatingBarToggle != null) {
                            SmallButton(
                                if (state.floatingBarOn) "关闭悬浮条" else "悬浮条",
                                primary = state.floatingBarOn
                            ) { state.setFloatingBar(!state.floatingBarOn) }
                        }
                    }

                    // 折叠区：手动改地址/令牌、批量粘贴/文件导入、保存当前设备
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(P.panelAlt)
                            .clickable { ajConfigOpen = !ajConfigOpen }
                            .padding(horizontal = 10.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            "地址、令牌与导入设置",
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Medium,
                            color = P.textDim,
                            modifier = Modifier.weight(1f)
                        )
                        Icon(
                            if (ajConfigOpen) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
                            contentDescription = null,
                            tint = P.textDim,
                            modifier = Modifier.size(16.dp)
                        )
                    }

                    if (ajConfigOpen) {
                        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            InlineField(
                                state.bridgeUrl, { state.updateBridgeUrl(it) },
                                placeholder = "MCP 地址，如 http://手机IP:9637/mcp",
                                mono = true, modifier = Modifier.fillMaxWidth()
                            )

                            var showToken by remember { mutableStateOf(false) }
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                InlineField(
                                    state.bridgeToken,
                                    { state.updateBridgeToken(it) },
                                    placeholder = "Bearer Token（没有就留空）",
                                    mono = true,
                                    visualTransformation = if (showToken) VisualTransformation.None else PasswordVisualTransformation(),
                                    modifier = Modifier.weight(1f)
                                )
                                SmallButton(if (showToken) "隐藏" else "显示") { showToken = !showToken }
                            }

                            TinyToggle("在本机记住令牌与密钥（不写入项目文件）", state.rememberToken) {
                                state.changeRememberToken(it)
                            }

                            androidx.compose.foundation.layout.FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                SmallButton("保存为常用设备") { state.saveCurrentDevice() }
                                if (state.platformRef.supportsFileDialogs) SmallButton("从文件导入") { state.importMcpFromFile() }
                                SmallButton("复制全部配置") { state.exportMcpConfig() }
                            }

                            InlineField(
                                state.mcpImportText, { state.mcpImportText = it },
                                placeholder = "粘贴配置文本：mcpServers JSON / http://IP:9637/mcp 令牌 / IP",
                                mono = true, singleLine = false, minLines = 2, maxLines = 4,
                                modifier = Modifier.fillMaxWidth()
                            )
                            if (state.mcpImportText.isNotBlank()) {
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    SmallButton("解析并导入", primary = true) { state.importMcpFromText() }
                                    SmallButton("清空") { state.mcpImportText = "" }
                                }
                            }
                        }
                    }
                }

                DeviceRegisteredScriptsSection(state)
                // ---------- ProxyPin MCP（默认折叠，保持真机页清爽） ----------
                val currentPpLabel = project.bridge.proxyPinDevices.firstOrNull { it.url == state.proxyPinUrl }?.let {
                    val host = it.url.removePrefix("http://").removePrefix("https://").removeSuffix("/mcp")
                    "${it.name} · $host"
                } ?: state.proxyPinUrl.removePrefix("http://").removeSuffix("/mcp").ifBlank { "未配置" }

                CollapsibleCard(
                    title = "ProxyPin 抓包服务",
                    subtitle = currentPpLabel,
                    expanded = ppCardOpen,
                    onToggle = { ppCardOpen = !ppCardOpen },
                    badge = if (state.proxyPinTestStatus.isNotBlank()) {
                        {
                            Badge(
                                when (state.proxyPinTestLevel) {
                                    "ok" -> "已连接"
                                    "err" -> "未连通"
                                    "run" -> "连接中"
                                    else -> "未测试"
                                },
                                badgeKindOf(state.proxyPinTestLevel)
                            )
                        }
                    } else null
                ) {
                    // 已保存 ProxyPin 设备切换
                    var ppExpanded by remember { mutableStateOf(false) }
                    androidx.compose.foundation.layout.Box(Modifier.fillMaxWidth()) {
                        Row(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp))
                                .background(P.codeBg)
                                .border(1.dp, P.border, RoundedCornerShape(8.dp))
                                .clickable { ppExpanded = true }
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                currentPpLabel,
                                fontSize = 12.sp, color = P.text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f)
                            )
                            Icon(Icons.Filled.KeyboardArrowDown, contentDescription = null, tint = P.textDim, modifier = Modifier.size(16.dp))
                        }
                        androidx.compose.material3.DropdownMenu(expanded = ppExpanded, onDismissRequest = { ppExpanded = false }) {
                            project.bridge.proxyPinDevices.forEach { d ->
                                androidx.compose.material3.DropdownMenuItem(
                                    text = {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Text("${d.name} · ${d.url}", fontSize = 12.sp, modifier = Modifier.weight(1f))
                                            Text(
                                                "✕",
                                                fontSize = 11.sp,
                                                color = P.err.copy(alpha = 0.8f),
                                                modifier = Modifier
                                                    .clip(RoundedCornerShape(4.dp))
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

                    Text("抓包域名过滤（可选）", fontSize = 11.5.sp, color = P.textDim)
                    InlineField(
                        state.proxyPinDomainFilter, { state.updateProxyPinDomainFilter(it) },
                        placeholder = "例如 ms.jr.jd.com，留空抓全部",
                        mono = true, modifier = Modifier.fillMaxWidth()
                    )

                    androidx.compose.foundation.layout.FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        SmallButton("测试连接", primary = true) { state.testProxyPinConnection() }
                        SmallButton("从剪贴板导入") { state.importProxyPinFromClipboard() }
                        SmallButton(if (ppConfigOpen) "收起详细配置" else "编辑地址/令牌") { ppConfigOpen = !ppConfigOpen }
                    }

                    if (state.proxyPinTestStatus.isNotBlank()) {
                        Text(
                            state.proxyPinTestStatus,
                            fontSize = 11.sp,
                            color = when (state.proxyPinTestLevel) {
                                "ok" -> P.ok
                                "err" -> P.err
                                "run" -> P.info
                                else -> P.textDim
                            }
                        )
                    }

                    if (state.trafficDomains.isNotEmpty()) {
                        Text("抓到的域名（点选过滤）：", fontSize = 11.sp, color = P.textDim)
                        androidx.compose.foundation.layout.FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            state.trafficDomains.forEach { d ->
                                SmallButton(d) { state.updateProxyPinDomainFilter(d) }
                            }
                        }
                    }

                    if (ppConfigOpen) {
                        Divider(Modifier.padding(vertical = 2.dp))
                        InlineField(
                            state.proxyPinUrl, { state.updateProxyPinUrl(it) },
                            placeholder = "http://127.0.0.1:9127/mcp",
                            mono = true, modifier = Modifier.fillMaxWidth()
                        )
                        var showProxyToken by remember { mutableStateOf(false) }
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            InlineField(
                                state.proxyPinToken,
                                { state.updateProxyPinToken(it) },
                                placeholder = "ProxyPin 鉴权 Token",
                                mono = true,
                                visualTransformation = if (showProxyToken) VisualTransformation.None else PasswordVisualTransformation(),
                                modifier = Modifier.weight(1f)
                            )
                            SmallButton(if (showProxyToken) "隐藏" else "显示") { showProxyToken = !showProxyToken }
                        }
                        androidx.compose.foundation.layout.FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            SmallButton("保存当前") { state.saveCurrentProxyPinDevice() }
                            if (state.platformRef.supportsFileDialogs) SmallButton("从文件导入") { state.importProxyPinFromFile() }
                            SmallButton("复制全部配置") { state.exportProxyPinConfig() }
                        }
                        InlineField(
                            state.proxyPinImportText, { state.proxyPinImportText = it },
                            placeholder = "粘贴配置文本：mcpServers JSON / http://IP:9127/mcp 令牌",
                            mono = true, singleLine = false, minLines = 2, maxLines = 5,
                            modifier = Modifier.fillMaxWidth()
                        )
                        if (state.proxyPinImportText.isNotBlank()) {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                SmallButton("解析并导入", primary = true) { state.importProxyPinFromText() }
                                SmallButton("清空") { state.proxyPinImportText = "" }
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
                    var rawJsonOpen by remember(state.deviceToolNameDraft) { mutableStateOf(false) }
                    Spacer(Modifier.height(2.dp))
                    androidx.compose.foundation.layout.FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        SmallButton(if (state.deviceToolRunning) "加载中…" else "刷新工具", primary = state.deviceToolNames.isEmpty()) { state.listDeviceTools() }
                        SmallButton("手机脚本（拉取/写回）") { state.openDeviceScriptsDialog() }
                    }
                    // 合并为单行简明状态；仅在异常时才额外显示警告，去掉冗余重复的绿色提示。
                    if (state.deviceToolNames.isNotEmpty() || state.proxyPinToolNames.isNotEmpty()) {
                        val summary = buildList {
                            if (state.deviceToolNames.isNotEmpty()) add("AutoJs6 ${state.deviceToolNames.size} 项")
                            if (state.proxyPinToolNames.isNotEmpty()) add("ProxyPin ${state.proxyPinToolNames.size} 项")
                        }.joinToString(" · ")
                        Text("✓ 已就绪：$summary", fontSize = 10.5.sp, color = P.ok, modifier = Modifier.padding(top = 4.dp))
                    }
                    if (state.proxyPinTestLevel == "err" && state.proxyPinTestStatus.isNotBlank()) {
                        Text("ProxyPin：${state.proxyPinTestStatus}", fontSize = 10.5.sp, color = P.warn)
                    } else if (state.proxyPinToolsError.isNotBlank()) {
                        Text("ProxyPin：${state.proxyPinToolsError}", fontSize = 10.5.sp, color = P.warn)
                    }
                    if (state.deviceToolsText.isNotBlank()) {
                        Spacer(Modifier.height(4.dp))
                        Text(state.deviceToolsText, fontSize = 10.5.sp, color = P.textDim)
                    }
                    if (state.deviceToolNames.isEmpty() && state.proxyPinToolNames.isEmpty()) {
                        Spacer(Modifier.height(8.dp))
                        EmptyStateCard(
                            title = "还没有工具列表",
                            subtitle = if (connected) {
                                "点击「刷新工具」即可拉取真机 AutoJs6 与 ProxyPin 的可用工具。"
                            } else {
                                "需先在「连接」页连上 AutoJs6 真机或 ProxyPin 抓包服务，才能使用真机工具。"
                            }
                        ) {
                            SmallButton(
                                if (state.deviceToolRunning) "加载中…" else "刷新工具",
                                primary = connected,
                                enabled = !state.deviceToolRunning
                            ) { state.listDeviceTools() }
                            if (!connected) {
                                SmallButton("去连接真机", primary = true) { state.deviceTab = "connect" }
                            }
                        }
                    }
                    if (state.deviceToolNames.isNotEmpty() || state.proxyPinToolNames.isNotEmpty()) {
                        Spacer(Modifier.height(6.dp))
                        // 傻瓜式一键常用快捷区：窄屏下保持分组整齐、按钮紧凑直达。
                        StudioCard(contentPadding = PaddingValues(10.dp)) {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Text("一键常用", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = P.text, modifier = Modifier.weight(1f))
                                Text("点按直接执行", fontSize = 10.5.sp, color = P.textDim)
                            }
                            if (state.deviceToolNames.isNotEmpty()) {
                                Text("AutoJs6 真机", fontSize = 10.5.sp, fontWeight = FontWeight.Medium, color = P.textDim)
                                androidx.compose.foundation.layout.FlowRow(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    SmallButton("当前窗口", enabled = !state.deviceToolRunning) {
                                        state.runQuickMcpTool("autojs", "ui_current_window")
                                    }
                                    SmallButton("读界面树", enabled = !state.deviceToolRunning) {
                                        state.runQuickMcpTool("autojs", "ui_dump", buildJsonObject {
                                            put("maxNodes", 120)
                                            put("visibleOnly", true)
                                        })
                                    }
                                    SmallButton("读剪贴板", enabled = !state.deviceToolRunning) {
                                        state.runQuickMcpTool("autojs", "clipboard_get")
                                    }
                                    SmallButton("设备信息", enabled = !state.deviceToolRunning) {
                                        state.runQuickMcpTool("autojs", "device_info")
                                    }
                                    SmallButton("脚本列表", enabled = !state.deviceToolRunning) {
                                        state.runQuickMcpTool("autojs", "script_list")
                                    }
                                    SmallButton("看日志", enabled = !state.deviceToolRunning) {
                                        state.runQuickMcpTool("autojs", "console_tail", buildJsonObject { put("lines", 30) })
                                    }
                                    SmallButton("OCR 识屏", enabled = !state.deviceToolRunning) {
                                        state.runQuickMcpTool("autojs", "ocr_recognize", buildJsonObject { put("image", "screen") })
                                    }
                                    SmallButton("停全部脚本", enabled = !state.deviceToolRunning) {
                                        state.runQuickMcpTool("autojs", "script_stop_all")
                                    }
                                }
                            }
                            if (state.proxyPinToolNames.isNotEmpty() || state.proxyPinUrl.isNotBlank()) {
                                if (state.deviceToolNames.isNotEmpty()) Divider(Modifier.padding(vertical = 2.dp))
                                Text("ProxyPin 抓包", fontSize = 10.5.sp, fontWeight = FontWeight.Medium, color = P.textDim)
                                androidx.compose.foundation.layout.FlowRow(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    SmallButton("一键抓深链", primary = true, enabled = !state.stepDeepLinkBusy) {
                                        state.showPane(Pane.AI)
                                        state.mobileSheet = MobileSheet.PANE
                                        state.stepperFetchDeepLinksFromProxyPin()
                                    }
                                    SmallButton("最近20条流量", enabled = !state.deviceToolRunning) {
                                        state.runQuickMcpTool("proxypin", "list_flows", buildJsonObject { put("limit", 20) })
                                    }
                                    SmallButton("代理状态", enabled = !state.deviceToolRunning) {
                                        state.runQuickMcpTool("proxypin", "get_proxy_status")
                                    }
                                    SmallButton("历史会话", enabled = !state.deviceToolRunning) {
                                        state.runQuickMcpTool("proxypin", "list_histories")
                                    }
                                    SmallButton("证书状态", enabled = !state.deviceToolRunning) {
                                        state.runQuickMcpTool("proxypin", "get_certificate_status")
                                    }
                                }
                            }
                        }

                        if (state.deviceToolResult.isNotBlank()) {
                            Spacer(Modifier.height(8.dp))
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(
                                    "执行结果 · ${com.autojs6.studio.bridge.McpToolLabels.name(state.deviceToolResultName.ifBlank { state.deviceToolNameDraft })}",
                                    fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold, color = P.text, modifier = Modifier.weight(1f),
                                    maxLines = 1, overflow = TextOverflow.Ellipsis
                                )
                                SmallButton("复制") {
                                    state.platformRef.copyToClipboard(state.deviceToolResult)
                                    state.toast("已复制结果")
                                }
                                SmallButton("清空") { state.deviceToolResult = "" }
                            }
                            Spacer(Modifier.height(4.dp))
                            Text(
                                state.deviceToolResult,
                                fontSize = 10.5.sp,
                                fontFamily = FontFamily.Monospace,
                                color = P.text,
                                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(6.dp)).background(P.codeBg).padding(8.dp)
                            )
                        }

                        Spacer(Modifier.height(10.dp))
                        Text("全部工具（无必填参数可直接点右侧 ▶ 立即运行）", fontSize = 10.5.sp, fontWeight = FontWeight.Medium, color = P.textDim)
                        Spacer(Modifier.height(4.dp))
            ToolPickerCards(state)
            run {
                val tool = state.deviceToolNameDraft
                val td = com.autojs6.studio.bridge.McpToolLabels.desc(tool, state.currentToolDescription(tool))
                if (td.isNotBlank()) Text("说明：$td", fontSize = 10.5.sp, color = P.info, modifier = Modifier.padding(top = 4.dp))
            }
            Spacer(Modifier.height(4.dp))
            val params = state.toolParamsFor(state.deviceToolNameDraft)
            if (params.isNotEmpty()) {
                Text("已自动预填推荐参数，直接点执行即可（需要时可点 ▾ 切换）：", fontSize = 10.5.sp, color = P.textDim)
                params.forEach { p ->
                    val cur = state.deviceToolParamValues[p.name].orEmpty()
                    Text(
                        com.autojs6.studio.bridge.McpToolLabels.paramLabel(p.name) +
                            (if (p.required) " *" else "") +
                            (if (p.type != "string") " · ${p.type}" else ""),
                        fontSize = 10.5.sp, color = P.text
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
                        if (pdesc.isNotBlank()) Text(pdesc, fontSize = 10.5.sp, color = P.textDim)
                    }
                }
                Spacer(Modifier.height(4.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    SmallButton(if (state.deviceToolRunning) "执行中…" else "▶ 执行工具", primary = true) {
                        if (!state.deviceToolRunning) state.runDeviceToolFromForm(state.deviceToolNameDraft)
                    }
                    SmallButton("清空参数") { params.forEach { state.setToolParam(it.name, "") } }
                }
            } else if (state.deviceToolNameDraft.isNotBlank()) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    SmallButton(if (state.deviceToolRunning) "执行中…" else "▶ 立即运行（无需参数）", primary = true) {
                        if (!state.deviceToolRunning) state.runDeviceTool(state.deviceToolNameDraft, state.deviceToolArgsDraft)
                    }
                    SmallButton(if (rawJsonOpen) "收起 JSON" else "高级 JSON ▾") { rawJsonOpen = !rawJsonOpen }
                }
                if (rawJsonOpen) {
                    Spacer(Modifier.height(4.dp))
                    InlineField(
                        state.deviceToolArgsDraft,
                        { state.deviceToolArgsDraft = it },
                        placeholder = "可选 JSON 参数，例如 {\"lines\": 20}",
                        mono = true,
                        singleLine = false,
                        minLines = 2,
                        maxLines = 4,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
            ToolModulesSection(state)
        }
            }


        }
    }
}

// 分步搭建浮层控制条/动作面板已拆至 StepFloatingOverlays.kt；工具卡片/模块管理已拆至 DeviceToolsSection.kt。

internal fun devicePluginLabel(id: String): String = when (id.lowercase()) {
    "ocr" -> "OCR"
    "opencv" -> "OpenCV"
    "yolo" -> "YOLO"
    "mediainfo" -> "MediaInfo"
    "docs" -> "离线文档"
    "barcode" -> "条码"
    "pinyin" -> "Pinyin"
    "pinyin4j" -> "Pinyin4j"
    "opencc" -> "OpenCC"
    else -> id
}

/** 从 [DeviceInfo] 生成紧凑两行头部摘要，避免大块参数表挤占首屏。 */
internal fun buildDeviceConnectSummary(info: com.autojs6.studio.bridge.DeviceInfo): DeviceConnectSummary {
    val headParts = buildList {
        add(info.label)
        if (info.androidRelease.isNotBlank()) add("Android ${info.androidRelease}")
        if (info.batteryPercent.isNotBlank()) add("电量 ${info.batteryPercent}%")
    }
    val installed = info.plugins.count { it.available }
    val total = info.plugins.size
    val subParts = buildList {
        add(if (info.accessibilityReady) "无障碍 ✓" else "无障碍未开启")
        if (info.versionName.isNotBlank()) add("AutoJs6 ${info.versionName}")
        if (total > 0) add("插件 $installed/$total")
    }
    return DeviceConnectSummary(
        headline = headParts.joinToString(" · "),
        subline = subParts.joinToString(" · "),
        installedPlugins = installed,
        totalPlugins = total
    )
}