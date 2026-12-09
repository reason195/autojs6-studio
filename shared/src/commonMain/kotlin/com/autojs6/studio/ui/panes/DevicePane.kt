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
import com.autojs6.studio.ui.BeginnerCopy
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
    // 快捷控制已整合到分步搭建浮窗与悬浮条中，旧的 "control" 入口自动回落到连接页。
    val tab = if (state.deviceTab == "control") "connect" else state.deviceTab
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
        // 按使用逻辑排序：连接 → 分步搭建 → 工具。
        SectionTabs(
            tabs = listOf(
                "connect" to "连接",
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
                    fontSize = 10.5.sp, color = P.warn, modifier = Modifier.weight(1f)
                )
                SmallButton("去连接", primary = true) { state.deviceTab = "connect" }
            }
        }

        when (tab) {
            "guide" -> {
                var guideControlOpen by remember { mutableStateOf(false) }
                var guideActionOpen by remember { mutableStateOf(false) }
                var guideRecordControl by remember { mutableStateOf(true) }
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    Column(Modifier.fillMaxHeight().fillMaxWidth()) {
                        StepStageContent(
                            state = state,
                            modifier = Modifier.weight(1f),
                            onEnterFullscreen = { state.enterStepFullscreen() },
                            onOpenControlOverlay = if (connected) {
                                { guideActionOpen = false; guideControlOpen = true }
                            } else null,
                            onOpenActionOverlay = {
                                guideControlOpen = false
                                guideActionOpen = true
                            }
                        )
                    }
                    if (guideControlOpen && connected) {
                        StepControlFloatingLayer(
                            state = state,
                            recordToScript = guideRecordControl,
                            onRecordToScriptChange = { guideRecordControl = it },
                            onDismiss = { guideControlOpen = false }
                        )
                    }
                    if (guideActionOpen) {
                        StepAddActionFloatingLayer(
                            state = state,
                            onDismiss = { guideActionOpen = false }
                        )
                    }
                }
            }
            "connect" -> {
            // AutoJs6 连接主卡：高频动作（选设备 → 连接 / 剪贴板导入）一眼直达，
            // 已连接后设备参数与插件清单默认折叠为一行紧凑摘要，让下方 ProxyPin 卡片一屏可见。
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
                        Badge(state.deviceStatusText.removePrefix("真机："), badgeKindOf(state.deviceStatusLevel))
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
                        if (!connected) {
                            SmallButton("从剪贴板导入 MCP 配置", primary = state.bridgeUrl.isBlank()) {
                                state.importMcpFromClipboard()
                            }
                        } else {
                            SmallButton("从剪贴板导入") { state.importMcpFromClipboard() }
                        }
                        SmallButton("Ping") { state.pingDevice() }
                        SmallButton("手机脚本") { state.openDeviceScriptsDialog() }
                        if (state.onFloatingBarToggle != null) {
                            SmallButton(
                                if (state.floatingBarOn) "悬浮条 ✓" else "悬浮条",
                                primary = state.floatingBarOn
                            ) { state.setFloatingBar(!state.floatingBarOn) }
                        }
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
                                        maxLines = 1,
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
                                        "无障碍未开启，控件选择器将不可用",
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
                                    SmallButton("运行脚本", enabled = !state.deviceToolRunning) {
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
                                    "执行结果 · ${com.autojs6.studio.bridge.McpToolLabels.name(state.deviceToolNameDraft)}",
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

/** 分步搭建浮窗层：半透明遮罩 + 居中悬浮控制卡片，不挤占底层布局范围窗口，操作完成后自动收回。 */
@Composable
internal fun StepControlFloatingLayer(
    state: StudioState,
    recordToScript: Boolean,
    onRecordToScriptChange: (Boolean) -> Unit,
    onDismiss: () -> Unit,
    topOffsetDp: Int = 56
) {
    val dismissInteraction = remember { MutableInteractionSource() }
    val cardInteraction = remember { MutableInteractionSource() }
    Box(
        Modifier
            .fillMaxWidth()
            .fillMaxHeight()
            .background(Color.Black.copy(alpha = 0.28f))
            .clickable(
                interactionSource = dismissInteraction,
                indication = null,
                onClick = onDismiss
            ),
        contentAlignment = Alignment.TopCenter
    ) {
        Box(
            Modifier
                .padding(top = topOffsetDp.dp, start = 12.dp, end = 12.dp, bottom = 12.dp)
                .widthIn(max = 460.dp)
                .fillMaxWidth()
                .clickable(
                    interactionSource = cardInteraction,
                    indication = null,
                    onClick = {}
                )
        ) {
            StepControlOverlayCard(
                state = state,
                recordToScript = recordToScript,
                onRecordToScriptChange = onRecordToScriptChange,
                onDismiss = onDismiss
            )
        }
    }
}

/** 分步搭建真机控制浮窗卡片：点击控制动作后执行、默认记入脚本、并立即收回浮窗。 */
@Composable
internal fun StepControlOverlayCard(
    state: StudioState,
    recordToScript: Boolean,
    onRecordToScriptChange: (Boolean) -> Unit,
    onDismiss: () -> Unit
) {
    val active = state.quickControlBusy
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = P.card),
        elevation = CardDefaults.cardElevation(defaultElevation = 10.dp),
        border = BorderStroke(1.dp, P.accent.copy(alpha = 0.35f))
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Column(Modifier.weight(1f)) {
                    Text("真机控制", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = P.text)
                    Text(
                        state.quickControlForeground.ifBlank { "执行动作后自动收回并刷新布局范围" },
                        fontSize = 10.5.sp,
                        color = P.textDim,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                SmallButton(if (active) "处理中…" else "刷新", enabled = !active) {
                    state.refreshQuickControlForeground()
                }
                Box(
                    Modifier
                        .size(26.dp)
                        .clip(CircleShape)
                        .background(P.panelAlt)
                        .clickable(onClick = onDismiss),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Filled.Close,
                        contentDescription = "关闭浮窗",
                        tint = P.textDim,
                        modifier = Modifier.size(15.dp)
                    )
                }
            }

            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(P.panelAlt)
                    .padding(horizontal = 8.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                TinyToggle("动作记入脚本", recordToScript, onRecordToScriptChange)
                Spacer(Modifier.weight(1f))
                Text(
                    "已录 ${state.stepEntries.size} 步 · 操作后自动收回",
                    fontSize = 10.5.sp,
                    color = P.textDim,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            androidx.compose.foundation.layout.FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                SmallButton("← 返回", primary = true, enabled = !active) {
                    state.quickRecentsOpen = false
                    state.stepperQuickPressKey("back", "按返回键", recordToScript)
                    onDismiss()
                }
                SmallButton("⌂ 主页", enabled = !active) {
                    state.quickRecentsOpen = false
                    state.stepperQuickPressKey("home", "回到桌面", recordToScript)
                    onDismiss()
                }
                SmallButton(if (state.quickRecentsOpen) "▣ 最近任务 ✓" else "▣ 最近任务", enabled = !active) {
                    state.openQuickRecents()
                }
                SmallButton("⌄ 下滑", enabled = !active) {
                    state.stepperQuickScroll(true, "页面下滑", recordToScript)
                    onDismiss()
                }
                SmallButton("⌃ 上滑", enabled = !active) {
                    state.stepperQuickScroll(false, "页面上滑", recordToScript)
                    onDismiss()
                }
                SmallButton("通知", enabled = !active) {
                    state.stepperQuickPressKey("notifications", "打开通知栏", recordToScript)
                    onDismiss()
                }
                SmallButton(if (state.floatingBarOn) "悬浮条 ✓" else "悬浮条") {
                    state.setFloatingBar(!state.floatingBarOn)
                    onDismiss()
                }
            }

            // 最近任务面板打开后：左右滑动选卡片，点名称直接切回该应用并自动收回浮窗。
            if (state.quickRecentsOpen) {
                androidx.compose.foundation.layout.FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    SmallButton("◀ 上一屏", enabled = !active) { state.scrollQuickRecents("left") }
                    SmallButton("▶ 下一屏", enabled = !active) { state.scrollQuickRecents("right") }
                    state.quickRecentTasks.forEach { title ->
                        SmallButton(title, enabled = !active) {
                            state.stepperPickQuickRecentTask(title, recordToScript)
                            onDismiss()
                        }
                    }
                }
                if (state.quickRecentTasks.isEmpty()) {
                    Text("没读到任务卡片：点「◀」「▶」滑动后再试，或直接在屏幕上选择。", fontSize = 10.5.sp, color = P.warn)
                }
            }

            if (state.quickControlStatus.isNotBlank()) {
                Text(
                    state.quickControlStatus,
                    fontSize = 10.5.sp,
                    color = if (state.quickControlStatus.contains("失败")) P.warn else P.info,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

/** 分步搭建「添加动作」浮窗层：在选择节点过程中随时呼出，插入动作后自动收回继续选节点。 */
@Composable
internal fun StepAddActionFloatingLayer(
    state: StudioState,
    onDismiss: () -> Unit,
    topOffsetDp: Int = 56
) {
    val dismissInteraction = remember { MutableInteractionSource() }
    val cardInteraction = remember { MutableInteractionSource() }
    Box(
        Modifier
            .fillMaxWidth()
            .fillMaxHeight()
            .background(Color.Black.copy(alpha = 0.28f))
            .clickable(
                interactionSource = dismissInteraction,
                indication = null,
                onClick = onDismiss
            ),
        contentAlignment = Alignment.TopCenter
    ) {
        Box(
            Modifier
                .padding(top = topOffsetDp.dp, start = 12.dp, end = 12.dp, bottom = 12.dp)
                .widthIn(max = 480.dp)
                .fillMaxWidth()
                .clickable(
                    interactionSource = cardInteraction,
                    indication = null,
                    onClick = {}
                )
        ) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor = P.card),
                elevation = CardDefaults.cardElevation(defaultElevation = 10.dp),
                border = BorderStroke(1.dp, P.accent.copy(alpha = 0.35f))
            ) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("添加动作到脚本", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = P.text)
                            Text(
                                "已录 ${state.stepEntries.size} 步 · 插入后自动收回，继续选节点",
                                fontSize = 10.5.sp,
                                color = P.textDim,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Box(
                            Modifier
                                .size(26.dp)
                                .clip(CircleShape)
                                .background(P.panelAlt)
                                .clickable(onClick = onDismiss),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Close,
                                contentDescription = "关闭浮窗",
                                tint = P.textDim,
                                modifier = Modifier.size(15.dp)
                            )
                        }
                    }
                    StepActionPanelContent(
                        state = state,
                        defaultCatalogExpanded = false,
                        catalogMaxHeightDp = 240,
                        onActionInserted = onDismiss
                    )
                }
            }
        }
    }
}

/**
 * 统一优化后的「添加动作」面板（浮窗与阶段 4 共用）：
 *  1) 原地等待：秒选胶囊（1/3/5/10/15s）+ 自定义秒数，一步插入，无需二级弹窗；
 *  2) 高频护栏动作：检测弹窗并关闭 / 等倒计时归零 / 防跳出拉回 App（与下方积木库彻底去重）；
 *  3) 更多积木：内置搜索 + 按需展开，自动剔除重复项与脚本脚手架积木，一步插入。
 */
@Composable
internal fun StepActionPanelContent(
    state: StudioState,
    defaultCatalogExpanded: Boolean = false,
    catalogMaxHeightDp: Int = 300,
    onActionInserted: (() -> Unit)? = null
) {
    var customSec by remember { mutableStateOf("3") }
    var catalogExpanded by remember { mutableStateOf(defaultCatalogExpanded) }
    var catalogQuery by remember { mutableStateOf("") }

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        // 1. 原地等待（常用秒选 + 自定义）
        Column(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(P.panelAlt)
                .padding(9.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text("原地等待", fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, color = P.text)
                Text("等动画/页面加载（替代 sleep 积木）", fontSize = 10.5.sp, color = P.textDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            androidx.compose.foundation.layout.FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                listOf(1, 3, 5, 10, 15).forEach { sec ->
                    SmallButton("${sec}秒", primary = sec == 3, enabled = !state.stepBusy) {
                        state.stepperInsertWaitSeconds(sec)
                        onActionInserted?.invoke()
                    }
                }
            }
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                InlineField(
                    value = customSec,
                    onValueChange = { v -> customSec = v.filter { it.isDigit() }.take(3) },
                    placeholder = "自定义秒数（1-600）",
                    mono = true,
                    modifier = Modifier.weight(1f)
                )
                SmallButton("插入等待", enabled = !state.stepBusy) {
                    state.stepperInsertWaitSeconds(customSec.toIntOrNull() ?: 3)
                    onActionInserted?.invoke()
                }
            }
        }

        // 2. 高频护栏动作（直接对应 kitGuard / kitWaitCountdown / kitEnsureForeground，下方积木库已去重）
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Text("常用护栏动作（点一下即插入）", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = P.textDim)
            val quickTemplates = com.autojs6.studio.step.StepTemplates.menu.filter { it.id != "wait" }
            quickTemplates.forEach { action ->
                val shortTitle = when (action.id) {
                    "closeDialogs" -> "检测弹窗并关闭"
                    "waitCountdown" -> "等倒计时归零（+2s）"
                    "ensureForeground" -> "防跳出并拉回 App"
                    else -> action.title
                }
                val blockHint = when (action.id) {
                    "closeDialogs" -> "kitGuard"
                    "waitCountdown" -> "kitWaitCountdown"
                    "ensureForeground" -> "kitEnsureForeground"
                    else -> action.id
                }
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(9.dp),
                    color = P.panelAlt,
                    border = BorderStroke(1.dp, P.borderSoft)
                ) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable(enabled = !state.stepBusy) {
                                state.stepperInsertTemplate(action)
                                onActionInserted?.invoke()
                            }
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(shortTitle, fontSize = 12.sp, fontWeight = FontWeight.Medium, color = P.text)
                            Text(action.desc, fontSize = 10.5.sp, color = P.textDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        Text(
                            blockHint,
                            fontSize = 10.5.sp,
                            fontFamily = FontFamily.Monospace,
                            color = P.accent,
                            modifier = Modifier
                                .clip(RoundedCornerShape(5.dp))
                                .background(P.accent.copy(alpha = 0.1f))
                                .padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                }
            }
        }

        // 3. 更多积木（内置搜索与展开，已去重且滤除脚手架积木，告别二级套娃弹窗）
        Column(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(P.panelAlt)
                .padding(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .clickable { catalogExpanded = !catalogExpanded }
                    .padding(vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    "更多积木（已去重、过滤脚手架）",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = P.text,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    if (catalogExpanded) "▴ 收起" else "▾ 展开选择",
                    fontSize = 10.5.sp,
                    color = P.accent
                )
            }
            if (catalogExpanded) {
                SearchField(catalogQuery, { catalogQuery = it }, "搜索积木（如：截图、OCR、滑动、日志…）", Modifier.fillMaxWidth())
                val groups = remember(catalogQuery) { stepCatalogBlocksForPicker(catalogQuery) }
                if (groups.isEmpty()) {
                    Text("没有匹配的积木", fontSize = 10.5.sp, color = P.textDim, modifier = Modifier.padding(vertical = 8.dp))
                } else {
                    LazyColumn(Modifier.fillMaxWidth().heightIn(max = catalogMaxHeightDp.dp)) {
                        groups.forEach { (cat, defs) ->
                            item(key = "act_cat_${cat.id}") {
                                Text(
                                    cat.name,
                                    fontSize = 10.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = P.accent,
                                    modifier = Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 2.dp)
                                )
                            }
                            items(defs, key = { "act_blk_${it.type}" }) { d ->
                                Row(
                                    Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(6.dp))
                                        .clickable(enabled = !state.stepBusy) {
                                            state.stepperInsertBlock(d.type)
                                            onActionInserted?.invoke()
                                        }
                                        .padding(horizontal = 8.dp, vertical = 7.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Text(
                                        Catalog.cleanName(d),
                                        fontSize = 11.5.sp,
                                        color = P.text,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Text(
                                        d.type,
                                        fontSize = 10.5.sp,
                                        fontFamily = FontFamily.Monospace,
                                        color = P.textDim
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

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
                LazyColumn(Modifier.fillMaxWidth().heightIn(max = 420.dp)) {
                    stepCatalogBlocksForPicker(q).forEach { (cat, defs) ->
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
internal fun ToolPickerCards(state: StudioState) {
    // 两个来源分标签：AutoJs6 工具 / ProxyPin 工具
    var tab by remember { mutableStateOf(if (state.deviceToolServer == "proxypin") "proxypin" else "autojs") }
    fun switchTo(key: String) {
        tab = key
        val first = if (key == "proxypin") state.proxyPinToolNames.firstOrNull() else state.deviceToolNames.firstOrNull()
        if (first != null) state.selectDeviceTool(first, preferredServer = key)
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
                else "该来源暂无工具：确认 ProxyPin 已在「连接」页配置且可达，再点「刷新工具」。"
            } else "没有匹配的工具",
            fontSize = 10.5.sp, color = if (tab == "proxypin" && state.proxyPinToolsError.isNotBlank()) P.warn else P.textDim
        )
        return
    }
    val schemas = if (tab == "proxypin") state.proxyPinToolSchemas else state.deviceToolSchemas
    Column(
        Modifier.fillMaxWidth().heightIn(max = 300.dp)
            .clip(RoundedCornerShape(6.dp)).background(P.codeBg).padding(6.dp)
            .verticalScroll(rememberScrollState())
    ) {
        names.groupBy { toolGroupOf(it) ?: "其他" }.forEach { (g, tools) ->
            Row(
                Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 3.dp, start = 4.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    toolGroupLabel(g),
                    fontSize = 10.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = P.textDim,
                    modifier = Modifier.weight(1f)
                )
                Text("${tools.size}", fontSize = 10.5.sp, color = P.textDim.copy(alpha = 0.7f))
            }
            // C4：高危写操作工具一键直发前的轻确认
            var pendingRisky by remember { mutableStateOf<String?>(null) }
            pendingRisky?.let { risky ->
                androidx.compose.material3.AlertDialog(
                    onDismissRequest = { pendingRisky = null },
                    title = { Text("确认执行高危工具？") },
                    text = { Text("「$risky」会修改手机上的文件、进程或执行命令，确定要直接运行吗？", fontSize = 12.5.sp) },
                    confirmButton = {
                        SmallButton("确认执行", primary = true) {
                            pendingRisky = null
                            state.selectDeviceTool(risky, preferredServer = tab)
                            state.runDeviceToolFromForm(risky)
                        }
                    },
                    dismissButton = { SmallButton("取消") { pendingRisky = null } }
                )
            }
            tools.forEach { tool ->
                val requiredCount = (schemas[tool]?.get("required") as? kotlinx.serialization.json.JsonArray)?.size ?: 0
                ToolCardRow(
                    state = state,
                    tool = tool,
                    selected = state.deviceToolNameDraft == tool && state.deviceToolServer == tab,
                    canOneTapRun = requiredCount == 0,
                    onClick = { state.selectDeviceTool(tool, preferredServer = tab) },
                    onQuickRun = {
                        if (com.autojs6.studio.ui.isRiskyDeviceTool(tool)) pendingRisky = tool
                        else {
                            state.selectDeviceTool(tool, preferredServer = tab)
                            state.runDeviceToolFromForm(tool)
                        }
                    }
                )
            }
        }
    }
}

@Composable
internal fun ToolCardRow(
    state: StudioState,
    tool: String,
    selected: Boolean,
    canOneTapRun: Boolean,
    onClick: () -> Unit,
    onQuickRun: () -> Unit
) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(4.dp))
            .background(if (selected) P.panelAlt else Color.Transparent)
            .clickable { onClick() }
            .padding(horizontal = 6.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                com.autojs6.studio.bridge.McpToolLabels.name(tool), fontSize = 11.sp,
                color = if (selected) P.accent else P.text,
                maxLines = 1, overflow = TextOverflow.Ellipsis
            )
            Text(tool, fontSize = 10.5.sp, color = P.textDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (canOneTapRun) {
            Text(
                "▶ 运行",
                fontSize = 10.5.sp,
                fontWeight = FontWeight.Medium,
                color = if (state.deviceToolRunning) P.textDim else P.accent,
                modifier = Modifier
                    .clip(RoundedCornerShape(4.dp))
                    .background(P.panelAlt)
                    .clickable(enabled = !state.deviceToolRunning) { onQuickRun() }
                    .padding(horizontal = 7.dp, vertical = 3.dp)
            )
        }
    }
}

@Composable
internal fun ToolModulesSection(state: StudioState) {
    Spacer(Modifier.height(8.dp))
    androidx.compose.foundation.layout.FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Text(
            "我的工具模块（可复用 / 流程）",
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            color = P.textDim,
            modifier = Modifier.align(Alignment.CenterVertically)
        )
        SmallButton("＋ 保存当前工具") { state.openToolModuleSave() }
    }
    if (state.toolModules.isEmpty()) {
        Text("把常用「工具 + 参数」保存成模块：列表里一键运行；多个模块可「依次运行」当流程串起来。", fontSize = 10.5.sp, color = P.textDim)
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
                        fontSize = 10.5.sp, color = P.textDim, maxLines = 1, overflow = TextOverflow.Ellipsis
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
                state.toolFlowResult, fontSize = 10.5.sp, color = P.textDim, fontFamily = FontFamily.Monospace,
                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(5.dp)).background(P.codeBg).padding(6.dp)
            )
        }
    }
    if (state.toolModuleSaveOpen) ToolModuleSaveDialog(state)
}

@Composable
internal fun ToolModuleSaveDialog(state: StudioState) {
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

// ---- 纯函数辅助（供真机连接摘要与手机脚本弹窗使用，同时覆盖单元测试） ----

internal data class DeviceConnectSummary(
    val headline: String,
    val subline: String,
    val installedPlugins: Int,
    val totalPlugins: Int
)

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
