package com.autojs6.studio.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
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
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.autojs6.studio.ai.AiGenMode
import com.autojs6.studio.ai.AiStepSpec
import com.autojs6.studio.ai.LlmProviderId
import com.autojs6.studio.ui.components.Badge
import com.autojs6.studio.ui.components.BadgeKind
import com.autojs6.studio.ui.components.CollapsibleCard
import com.autojs6.studio.ui.components.SectionTabs
import com.autojs6.studio.ui.components.StudioCard
import com.autojs6.studio.ui.fields.InlineField
import com.autojs6.studio.ui.panes.SmallButton
import com.autojs6.studio.ui.panes.TinyToggle

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ProxyPinTrafficSubPane(state: StudioState) {
    var apiCardOpen by remember { mutableStateOf(true) }
    var onlyCustomScheme by remember { mutableStateOf(false) }

    val allLinks = state.stepDeepLinks
    val shownLinks = remember(allLinks, onlyCustomScheme) {
        if (onlyCustomScheme) allLinks.filter { isCustomDeepLinkScheme(it) } else allLinks
    }
    val customCount = remember(allLinks) { allLinks.count { isCustomDeepLinkScheme(it) } }

    // 主卡：深链抓取 + HTTPS SSL 诊断
    StudioCard {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Column(Modifier.weight(1f)) {
                Text("深链抓取（ProxyPin）", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = Palette.text)
                Text("自动识别 App Scheme（如 openapp://、tbopen://）与活动页 URL，支持 HTTPS 解密自检", fontSize = 11.sp, color = Palette.textDim)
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
                if (state.stepDeepLinkBusy) "抓取中…" else "一键抓取深链",
                primary = true,
                enabled = !state.stepDeepLinkBusy
            ) {
                state.stepperFetchDeepLinksFromProxyPin()
            }
            SmallButton("诊断 HTTPS 解密", enabled = !state.proxyPinActionBusy) {
                state.diagnoseProxyPinSsl()
            }
            if (allLinks.isNotEmpty()) {
                SmallButton(
                    if (onlyCustomScheme) "仅 App Scheme（$customCount）✓" else "仅看 App Scheme（$customCount）",
                    primary = onlyCustomScheme
                ) { onlyCustomScheme = !onlyCustomScheme }
            }
        }

        if (state.proxyPinSslDiagnosis.isNotBlank()) {
            Text(
                state.proxyPinSslDiagnosis,
                fontSize = 11.sp,
                color = if (state.proxyPinSslDiagnosis.startsWith("✓")) Palette.ok else Palette.warn
            )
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
                                fontSize = 10.5.sp,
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
                            SmallButton("插入画布") { state.insertDeepLinkBlockToCanvas(link) }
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

    // 次级卡：ProxyPin 1.4 全链路接口检索、历史会话、重放与 cURL 导出
    CollapsibleCard(
        title = "接口分析、全文搜索与重放",
        subtitle = if (state.trafficFlows.isNotEmpty()) "已加载 ${state.trafficFlows.size} 条请求（支持正文搜索/重放/cURL）" else "支持历史会话切换、请求/响应体搜索、接口重放与生成积木",
        expanded = apiCardOpen,
        onToggle = { apiCardOpen = !apiCardOpen }
    ) {
        // 全文搜索请求/响应正文（ProxyPin search_flows）
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            InlineField(
                value = state.proxyPinBodySearchQuery,
                onValueChange = { state.proxyPinState.bodySearchQuery = it },
                placeholder = "按请求/响应体全文搜（如 sign / taskList / openapp）",
                mono = true,
                modifier = Modifier.weight(1f)
            )
            SmallButton("搜正文", primary = true, enabled = !state.proxyPinActionBusy && !state.aiBusy) {
                state.searchProxyPinBodyFlows()
            }
        }

        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            SmallButton("拉取并解析接口", primary = true, enabled = !state.aiBusy) {
                state.autoAnalyzeProxyPin()
            }
            SmallButton("历史会话", enabled = !state.proxyPinActionBusy) {
                state.loadProxyPinHistories()
            }
        }

        // 历史会话切换条（单行横向滚动，避免会话较多时顶出下方接口列表）
        if (state.proxyPinHistories.isNotEmpty()) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                SmallButton("实时缓冲", primary = state.selectedProxyPinHistoryId == null) {
                    state.selectProxyPinHistory(null)
                }
                state.proxyPinHistories.take(15).forEach { h ->
                    SmallButton("${h.name}(${h.requestCount})", primary = state.selectedProxyPinHistoryId == h.id) {
                        state.selectProxyPinHistory(h.id)
                    }
                }
            }
        }

        state.lastTrafficReport?.let { rep ->
            Text(
                "ProxyPin 流量已就绪（脱敏 ${rep.stats.redactedKeyCount} 键 / 掩码 ${rep.stats.maskedPatternCount} 处）",
                fontSize = 11.sp,
                color = Palette.ok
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

        // 可点选的抓包条目列表（支持合并同名接口、方法/关键词即时筛选与静态噪音过滤）
        if (state.trafficFlows.isEmpty()) {
            Text(
                "点击「拉取并解析接口」，即可自动去重埋点、筛选关键业务接口并生成请求积木。",
                fontSize = 11.sp,
                color = Palette.textDim
            )
        } else {
            var dedupeSimilar by remember { mutableStateOf(true) }
            var hideStaticNoise by remember { mutableStateOf(true) }
            var methodFilter by remember { mutableStateOf(TrafficMethodFilter.ALL) }
            var localKeyword by remember { mutableStateOf("") }

            val groupedFlows = remember(state.trafficFlows, methodFilter, localKeyword, hideStaticNoise, dedupeSimilar) {
                filterAndGroupTrafficFlows(
                    flows = state.trafficFlows,
                    methodFilter = methodFilter,
                    keyword = localKeyword,
                    hideStaticNoise = hideStaticNoise,
                    dedupeSimilar = dedupeSimilar
                )
            }

            Spacer(Modifier.height(4.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                TrafficMethodFilter.entries.forEach { mf ->
                    SmallButton(mf.label, primary = methodFilter == mf) {
                        methodFilter = mf
                    }
                }
                Box(Modifier.align(Alignment.CenterVertically)) {
                    TinyToggle("合并同名接口", dedupeSimilar) { dedupeSimilar = it }
                }
                Box(Modifier.align(Alignment.CenterVertically)) {
                    TinyToggle("过滤图片/字体", hideStaticNoise) { hideStaticNoise = it }
                }
            }

            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                InlineField(
                    value = localKeyword,
                    onValueChange = { localKeyword = it },
                    placeholder = "即时筛选当前列表（路径 / 域名 / 状态码）",
                    mono = true,
                    modifier = Modifier.weight(1f)
                )
                if (localKeyword.isNotBlank()) {
                    SmallButton("清空") { localKeyword = "" }
                }
            }

            Text(
                if (groupedFlows.size == state.trafficFlows.size && !dedupeSimilar) {
                    "抓包接口列表（共 ${state.trafficFlows.size} 条，点击查看详情/重放/生成积木）"
                } else {
                    "抓包接口列表（原始 ${state.trafficFlows.size} 条 → 显示 ${groupedFlows.size} 组，点击查看详情）"
                },
                fontSize = 11.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = Palette.text
            )

            if (groupedFlows.isEmpty()) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(7.dp))
                        .background(Palette.panelAlt)
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        "当前筛选条件下无匹配接口（可尝试清空关键词或关闭静态过滤）。",
                        fontSize = 10.5.sp,
                        color = Palette.textDim,
                        modifier = Modifier.weight(1f)
                    )
                    SmallButton("重置筛选") {
                        methodFilter = TrafficMethodFilter.ALL
                        localKeyword = ""
                        hideStaticNoise = false
                        dedupeSimilar = true
                    }
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    groupedFlows.take(40).forEach { group ->
                        val f = group.representative
                        val active = f.flowId.isNotBlank() && f.flowId == state.selectedTrafficFlowId
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(7.dp))
                                .background(if (active) Palette.accent.copy(alpha = 0.14f) else Palette.panelAlt)
                                .border(1.dp, if (active) Palette.accent else Palette.borderSoft, RoundedCornerShape(7.dp))
                                .clickable(enabled = !state.proxyPinActionBusy) { state.inspectTrafficFlow(f) }
                                .padding(horizontal = 8.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(f.method, fontSize = 10.5.sp, fontWeight = FontWeight.Bold, color = Palette.accent, fontFamily = FontFamily.Monospace)
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                                Text(
                                    f.path.ifBlank { f.url },
                                    fontSize = 10.5.sp,
                                    fontFamily = FontFamily.Monospace,
                                    color = Palette.text,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                if (f.domain.isNotBlank()) {
                                    Text(
                                        f.domain,
                                        fontSize = 10.5.sp,
                                        fontFamily = FontFamily.Monospace,
                                        color = Palette.textDim,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                            if (group.count > 1) {
                                Badge("×${group.count}", BadgeKind.RUN)
                            }
                            if (f.status > 0) {
                                Text("${f.status}", fontSize = 10.5.sp, color = if (f.status in 200..299) Palette.ok else Palette.warn, fontFamily = FontFamily.Monospace)
                            }
                            if (f.isWebSocket) {
                                Text("WS", fontSize = 10.5.sp, color = Palette.info)
                            }
                        }
                    }
                }
            }

            if (state.selectedTrafficDetailText.isNotBlank()) {
                Text(
                    state.selectedTrafficDetailText,
                    fontSize = 10.5.sp,
                    fontFamily = FontFamily.Monospace,
                    color = Palette.text,
                    maxLines = 16,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(6.dp))
                        .background(Palette.codeBg)
                        .padding(8.dp)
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

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                SmallButton("用选中接口生成请求积木", primary = true, enabled = !state.aiBusy) {
                    state.autoGenerateRequestFromTraffic()
                }
                SmallButton("▶ 重放验证", enabled = !state.proxyPinActionBusy) {
                    state.replaySelectedTrafficFlow()
                }
                SmallButton("复制脱敏 cURL", enabled = !state.proxyPinActionBusy) {
                    state.exportSelectedFlowCurl()
                }
            }
        }
    }
}
