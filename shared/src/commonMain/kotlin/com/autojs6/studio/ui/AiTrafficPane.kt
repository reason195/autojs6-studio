package com.autojs6.studio.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.autojs6.studio.bridge.McpTransport
import com.autojs6.studio.ui.components.Badge
import com.autojs6.studio.ui.components.BadgeKind
import com.autojs6.studio.ui.components.CollapsibleCard
import com.autojs6.studio.ui.components.SectionTabs
import com.autojs6.studio.ui.components.StudioCard
import com.autojs6.studio.ui.fields.InlineField
import com.autojs6.studio.ui.panes.SmallButton
import com.autojs6.studio.ui.panes.TinyToggle

/**
 * 抓包与深链面板：以「深链抓取（ProxyPin）」为核心主流程，一键提取 App Scheme 与活动页 URL，
 * 支持真机试跳、插入画布与加入分步搭建；原有的「接口分析与请求积木」收进折叠卡按需展开。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AiTrafficPane(state: StudioState, modifier: Modifier = Modifier) {
    var apiCardOpen by remember { mutableStateOf(false) }
    var advancedOpen by remember { mutableStateOf(false) }
    var onlyCustomScheme by remember { mutableStateOf(false) }

    val allLinks = state.stepDeepLinks
    val shownLinks = remember(allLinks, onlyCustomScheme) {
        if (onlyCustomScheme) allLinks.filter { isCustomDeepLinkScheme(it) } else allLinks
    }
    val customCount = remember(allLinks) { allLinks.count { isCustomDeepLinkScheme(it) } }

    Column(
        modifier = modifier.verticalScroll(rememberScrollState()).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // 主卡：深链抓取（核心场景）
        StudioCard {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Column(Modifier.weight(1f)) {
                    Text("🔍 深链抓取（ProxyPin）", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = Palette.text)
                    Text("自动识别 App Scheme（如 openapp://、tbopen://）与活动页 URL", fontSize = 11.sp, color = Palette.textDim)
                }
                if (state.stepDeepLinkBusy) {
                    Badge("抓取中", BadgeKind.RUN)
                } else if (allLinks.isNotEmpty()) {
                    Badge("${allLinks.size} 条", BadgeKind.OK)
                }
            }

            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                InlineField(
                    value = state.proxyPinDomainFilter,
                    onValueChange = { state.updateProxyPinDomainFilter(it) },
                    placeholder = "可选域名过滤（如 jd.com / taobao.com，留空抓全部）",
                    mono = true,
                    modifier = Modifier.weight(1f)
                )
                if (state.proxyPinDomainFilter.isNotBlank()) {
                    SmallButton("清空") { state.updateProxyPinDomainFilter("") }
                }
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                SmallButton(
                    if (state.stepDeepLinkBusy) "抓取中…" else "🔍 一键抓取深链",
                    primary = true,
                    enabled = !state.stepDeepLinkBusy
                ) {
                    state.stepperFetchDeepLinksFromProxyPin()
                }
                if (allLinks.isNotEmpty()) {
                    SmallButton(
                        if (onlyCustomScheme) "仅 App Scheme（$customCount）✓" else "仅看 App Scheme（$customCount）",
                        primary = onlyCustomScheme
                    ) { onlyCustomScheme = !onlyCustomScheme }
                }
            }

            if (state.stepDeepLinkStatus.isNotBlank()) {
                Text(
                    state.stepDeepLinkStatus,
                    fontSize = 11.5.sp,
                    color = if (state.stepDeepLinkStatus.startsWith("✓")) Palette.ok
                    else if (state.stepDeepLinkStatus.contains("失败")) Palette.warn
                    else Palette.info
                )
            }

            if (shownLinks.isEmpty()) {
                Text(
                    if (onlyCustomScheme && allLinks.isNotEmpty())
                        "当前抓到的都是 H5 活动页（未含自定义 scheme://），点上方按钮切回查看全部。"
                    else
                        "用法：手机开启 ProxyPin 抓包 → 在目标 App 进入活动页或点分享 → 点「一键抓取深链」。",
                    fontSize = 11.sp,
                    color = Palette.textDim
                )
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    shownLinks.forEach { link ->
                        val isScheme = isCustomDeepLinkScheme(link)
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .background(Palette.codeBg)
                                .border(1.dp, Palette.border, RoundedCornerShape(8.dp))
                                .padding(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Row(
                                Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Badge(
                                    if (isScheme) "Scheme" else "活动页",
                                    if (isScheme) BadgeKind.OK else BadgeKind.RUN
                                )
                                Text(
                                    link.substringBefore("://").ifBlank { "url" } + "://",
                                    fontSize = 10.sp,
                                    fontFamily = FontFamily.Monospace,
                                    color = Palette.textDim,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Text(
                                link,
                                fontSize = 10.5.sp,
                                fontFamily = FontFamily.Monospace,
                                color = Palette.text,
                                maxLines = 3,
                                overflow = TextOverflow.Ellipsis
                            )
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                SmallButton("真机试跳", primary = true, enabled = !state.stepDeepLinkBusy) {
                                    state.testDeepLinkOnDevice(link)
                                }
                                SmallButton("插入画布") {
                                    state.insertDeepLinkBlockToCanvas(link)
                                }
                                SmallButton("加分步") {
                                    state.stepperInsertDeepLink(link)
                                    state.toast("已加入分步搭建")
                                }
                                SmallButton("复制") {
                                    state.platformRef.copyToClipboard(link)
                                    state.toast("已复制深链")
                                }
                            }
                        }
                    }
                }
            }
        }

        // 次级卡：原接口分析与请求积木能力完整保留，默认折叠不干扰抓深链主流程
        CollapsibleCard(
            title = "接口分析与请求积木",
            subtitle = if (state.trafficEndpoints.isNotEmpty()) "已识别 ${state.trafficEndpoints.size} 条接口" else "拉取脱敏流量、提取接口并生成 HTTP 请求积木",
            expanded = apiCardOpen,
            onToggle = { apiCardOpen = !apiCardOpen }
        ) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                SmallButton("拉取并脱敏流量", primary = true, enabled = !state.aiBusy) {
                    state.fetchProxyPinTraffic()
                }
                SmallButton("自动解析接口", enabled = !state.aiBusy) {
                    state.autoAnalyzeProxyPin()
                }
                SmallButton("采集设备状态", enabled = !state.aiBusy) {
                    state.fetchAutoJsDeviceState()
                }
            }

            state.lastAutoJsStateReport?.let { devRep ->
                val synTag = if (state.lastAutoJsIsSynthetic) "【合成】" else ""
                Text(
                    "${synTag}AutoJs6 状态已就绪（脱敏 ${devRep.stats.redactedKeyCount} 键 / 掩码 ${devRep.stats.maskedPatternCount} 处）",
                    fontSize = 11.sp,
                    color = if (state.lastAutoJsIsSynthetic) Palette.warn else Palette.ok
                )
            }
            state.lastTrafficReport?.let { rep ->
                val synTag = if (state.lastTrafficIsSynthetic) "【合成】" else ""
                Text(
                    "${synTag}ProxyPin 流量已就绪（脱敏 ${rep.stats.redactedKeyCount} 键 / 掩码 ${rep.stats.maskedPatternCount} 处）",
                    fontSize = 11.sp,
                    color = if (state.lastTrafficIsSynthetic) Palette.warn else Palette.ok
                )
            }
            if (state.trafficStatus.isNotBlank()) {
                Text(state.trafficStatus, fontSize = 11.sp, color = Palette.info)
            }

            if (state.trafficDomains.isNotEmpty()) {
                Spacer(Modifier.height(4.dp))
                Text("抓到的域名（点击填入上方过滤）", fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, color = Palette.text)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    state.trafficDomains.forEach { d ->
                        SmallButton(d) { state.updateProxyPinDomainFilter(d) }
                    }
                }
            }

            if (state.trafficEndpoints.isNotEmpty()) {
                Spacer(Modifier.height(4.dp))
                Text("识别到的主要接口", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = Palette.text)
                state.trafficEndpoints.take(10).forEach { e ->
                    Text(
                        "· $e",
                        fontSize = 11.sp,
                        color = Palette.text,
                        fontFamily = FontFamily.Monospace
                    )
                }
                if (state.trafficParamValues.isNotEmpty()) {
                    Spacer(Modifier.height(4.dp))
                    Text("请求参数（可直接修改）", fontSize = 11.5.sp, fontWeight = FontWeight.Medium, color = Palette.textDim)
                    state.trafficParamValues.forEach { (k, v) ->
                        Row(
                            Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(k, fontSize = 11.sp, color = Palette.textDim, modifier = Modifier.weight(0.38f))
                            InlineField(
                                v,
                                { state.setTrafficParam(k, it) },
                                placeholder = k,
                                mono = true,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
                Spacer(Modifier.height(4.dp))
                SmallButton("用第一条接口生成请求积木", primary = true) {
                    state.autoGenerateRequestFromTraffic()
                }
            }
        }

        CollapsibleCard(
            title = "高级采集设置",
            subtitle = "传输协议与开发者调测",
            expanded = advancedOpen,
            onToggle = { advancedOpen = !advancedOpen }
        ) {
            val visibleTransports = if (state.devMode) {
                McpTransport.entries
            } else {
                listOf(McpTransport.HTTP_JSONRPC)
            }
            if (visibleTransports.size > 1) {
                SectionTabs(
                    tabs = visibleTransports.map { it.name to it.label },
                    selected = state.mcpTransport.name,
                    onSelect = { name ->
                        McpTransport.entries.firstOrNull { it.name == name }?.let { state.updateMcpTransport(it) }
                    }
                )
            }
            TinyToggle("开启开发者合成调测模式", state.devMode) {
                state.toggleDevMode(it)
            }
        }
    }
}
