@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.autojs6.studio.ui.panes

import com.autojs6.studio.ui.verifyStepAnchor

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.foundation.layout.size
import androidx.compose.ui.graphics.Color
import com.autojs6.studio.ui.components.Divider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.autojs6.studio.platform.BackHandler
import com.autojs6.studio.step.NodeTapStep
import com.autojs6.studio.step.RepeatedStepPattern
import com.autojs6.studio.step.SavedAnchorOption
import com.autojs6.studio.step.buildFallbackAnchorOptions
import com.autojs6.studio.step.detectRepeatedStepPatterns
import com.autojs6.studio.ui.*
import com.autojs6.studio.ui.components.LayoutBoundsInspector
import com.autojs6.studio.ui.components.SectionTabs
import com.autojs6.studio.ui.fields.InlineField
import com.autojs6.studio.ui.fields.SearchField
import com.autojs6.studio.ui.Palette as P
import androidx.compose.foundation.layout.ColumnScope

// 分步搭建阶段 1–2：目标 App 与页面识别（从 StepGuidePane.kt 拆出）。

/** 阶段 1：目标 App。 */
@Composable
internal fun StageTargetApp(state: StudioState) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = P.panel),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp, pressedElevation = 0.dp),
        border = BorderStroke(1.dp, P.accent.copy(alpha = 0.35f))
    ) {
        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            var advancedTargetOpen by remember { mutableStateOf(false) }
            Text("① 选择目标 App", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = P.text)
            // 当前目标
            if (state.stepTargetApp.isNotBlank() || state.stepTargetPkg.isNotBlank()) {
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(6.dp)).background(P.codeBg).padding(horizontal = 8.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text("当前：", fontSize = 10.5.sp, color = P.textDim)
                    Text(
                        state.stepTargetApp.ifBlank { state.stepTargetPkg },
                        fontSize = 10.5.sp, fontWeight = FontWeight.Medium, color = P.text,
                        maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f)
                    )
                    Text(state.stepTargetPkg, fontSize = 10.5.sp, color = P.textDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            // 从已装应用选
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                SmallButton("从已装应用选", primary = true) { state.loadInstalledApps() }
                SmallButton("识别当前页", enabled = !state.stepBusy) { state.stepperRecognizeForeground() }
                if (state.appsLoading) Text("读取中…", fontSize = 10.5.sp, color = P.textDim)
            }
            if (state.installedApps.isEmpty() && state.stepTargetPkg.isBlank() && !state.appsLoading) {
                Text(
                    "点「从已装应用选」加载列表，或把手机切到目标 App 后点「识别当前页」自动识别并进入下一步。",
                    fontSize = 10.5.sp,
                    color = P.textDim
                )
            }
            if (state.installedApps.isNotEmpty()) {
                InlineField(
                    state.appQuery,
                    { state.appQuery = it },
                    placeholder = "搜索应用名（不用输包名）",
                    modifier = Modifier.fillMaxWidth()
                )
                val q = state.appQuery.trim().lowercase()
                val filteredApps = remember(state.installedApps, q) {
                    state.installedApps.filter { q.isBlank() || it.second.lowercase().contains(q) || it.first.lowercase().contains(q) }
                }
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    filteredApps
                        .take(12)
                        .forEach { (pkg, label) ->
                            SmallButton(label.ifBlank { pkg }) { state.stepperLaunchApp(pkg, label) }
                        }
                }
                if (filteredApps.size > 12) {
                    Text("（还有 ${filteredApps.size - 12} 个，搜关键词过滤）", fontSize = 10.5.sp, color = P.textDim)
                }
            }
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(6.dp)).background(P.codeBg)
                    .clickable { advancedTargetOpen = !advancedTargetOpen }.padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("高级：ProxyPin 深链", fontSize = 10.5.sp, color = P.textDim, modifier = Modifier.weight(1f))
                Text(if (advancedTargetOpen) "▴ 收起" else "▾ 展开", fontSize = 10.5.sp, color = P.accent)
            }
            if (advancedTargetOpen) {
                // 深链来自 ProxyPin 抓到的当前页面；点候选即插入打开深链积木。
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    SmallButton(if (state.stepDeepLinkBusy) "抓取中…" else "从 ProxyPin 抓当前页深链", primary = true) {
                        state.stepperFetchDeepLinksFromProxyPin()
                    }
                }
                if (state.stepDeepLinkStatus.isNotBlank()) {
                    Text(
                        state.stepDeepLinkStatus, fontSize = 10.5.sp,
                        color = if (state.stepDeepLinkStatus.startsWith("✓")) P.ok else P.info
                    )
                }
                if (state.stepDeepLinks.isNotEmpty()) {
                    Text("点选深链即可插入「打开深链」步骤：", fontSize = 10.5.sp, color = P.textDim)
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        state.stepDeepLinks.take(6).forEach { link ->
                            val short = if (link.length > 34) link.take(32) + "…" else link
                            SmallButton("插入：$short") { state.stepperInsertDeepLink(link) }
                        }
                    }
                } else if (state.stepDeepLinkStatus.isBlank()) {
                    Text(
                        "先在真机打开目标页并让 ProxyPin 抓到请求，再点击上方抓取深链。",
                        fontSize = 10.5.sp, color = P.textDim
                    )
                }
            }
            Divider()
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text("已有脚本？", fontSize = 10.5.sp, color = P.textDim)
                StepImportMenuButton(state, label = "导入已有脚本 ▾")
            }
        }
    }
}

/** 5 合 1 导入悬浮菜单按钮：点击弹出悬浮菜单选择画布 / 模板 / 示例 / 本地 JS / 手机脚本。 */
@Composable
internal fun StepImportMenuButton(state: StudioState, label: String = "导入 ▾") {
    var menuOpen by remember { mutableStateOf(false) }
    val canvasBlockCount = state.repo.current.root.children["body"].orEmpty().size
    Box {
        SmallButton(label, enabled = !state.stepBusy) { menuOpen = true }
        DropdownMenu(
            expanded = menuOpen,
            onDismissRequest = { menuOpen = false }
        ) {
            DropdownMenuItem(
                text = {
                    Column {
                        Text(
                            if (canvasBlockCount > 0) "导入当前画布（$canvasBlockCount 块积木）" else "导入当前画布（画布为空）",
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.Medium,
                            color = if (canvasBlockCount > 0) P.text else P.textDim
                        )
                        Text("把当前画布流程拆成可换锚点的步骤", fontSize = 10.5.sp, color = P.textDim)
                    }
                },
                enabled = canvasBlockCount > 0,
                onClick = {
                    menuOpen = false
                    state.stepperImportFromCurrentCanvas()
                }
            )
            DropdownMenuItem(
                text = {
                    Column {
                        Text("从官方示例导入", fontSize = 12.5.sp, fontWeight = FontWeight.Medium, color = P.text)
                        Text("从已连接手机读取 AutoJs6 官方示例", fontSize = 10.5.sp, color = P.textDim)
                    }
                },
                onClick = {
                    menuOpen = false
                    state.openTemplates()
                }
            )
            DropdownMenuItem(
                text = {
                    Column {
                        Text("导入本地 JS / 工程文件", fontSize = 12.5.sp, fontWeight = FontWeight.Medium, color = P.text)
                        Text("选择手机/电脑里的 .js 或 .a6proj.json", fontSize = 10.5.sp, color = P.textDim)
                    }
                },
                onClick = {
                    menuOpen = false
                    state.stepperImportFromLocalScript()
                }
            )
            DropdownMenuItem(
                text = {
                    Column {
                        Text("从手机脚本导入", fontSize = 12.5.sp, fontWeight = FontWeight.Medium, color = P.text)
                        Text("打开手机工作区，点「分步编辑」拉取", fontSize = 10.5.sp, color = P.textDim)
                    }
                },
                onClick = {
                    menuOpen = false
                    state.openDeviceScriptsDialog()
                }
            )
        }
    }
}

/** 阶段 2：识别页面。只给汇总和入口，节点列表统一放到阶段 3。 */
@Composable
internal fun StageRecognize(state: StudioState) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = P.panel),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp, pressedElevation = 0.dp),
        border = BorderStroke(1.dp, P.info.copy(alpha = 0.35f))
    ) {
        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            var advancedRecognitionOpen by remember { mutableStateOf(false) }
            Text("② 识别当前页节点", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = P.text)
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                SmallButton(if (state.stepBusy) "识别中…" else "界面树识别", primary = true) { state.stepperRecognize() }
                SmallButton("抓取 layouts") { state.stepperFetchLayouts() }
            }
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(6.dp)).background(P.codeBg)
                    .clickable { advancedRecognitionOpen = !advancedRecognitionOpen }.padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("高级识别（OCR 文字 / YOLO 视觉框）", fontSize = 10.5.sp, color = P.textDim, modifier = Modifier.weight(1f))
                Text(if (advancedRecognitionOpen) "▴ 收起" else "▾ 展开", fontSize = 10.5.sp, color = P.accent)
            }
            if (advancedRecognitionOpen) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        SmallButton("OCR 文字识别（不可点击）") { state.stepperOcrRecognize() }
                    }
                    val hasYolo = state.deviceInfo?.plugins?.any { it.id.equals("yolo", true) && it.available } == true
                    if (hasYolo || state.deviceToolNames.contains("yolo_detect")) {
                        Row(
                            Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            InlineField(
                                value = state.stepYoloModelDir,
                                onValueChange = { state.stepYoloModelDir = it },
                                placeholder = "YOLO 模型目录（如 models/yolo11n）",
                                mono = true,
                                modifier = Modifier.weight(1f)
                            )
                            SmallButton(if (state.stepYoloBusy) "YOLO 检测中…" else "YOLO 视觉框识别", enabled = !state.stepYoloBusy) {
                                state.stepperRunYoloDetect()
                            }
                        }
                    }
                }
            }
            val locatableCount = state.stepLayoutNodes.count { it.locatable }
            // 与顶部状态条同一个口径：effectiveClickable 把「父/子可点」也算进来，
            // 之前这里用自身 clickable，同一页会出现「87 个可点」和「29 个可点」两个数字。
            val clickableCount = state.stepLayoutNodes.count { it.locatable && it.effectiveClickable }
            if (locatableCount > 0) {
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(6.dp)).background(P.codeBg).padding(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            "已识别 $locatableCount 个可定位节点（$clickableCount 个可点）",
                            fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold, color = P.text
                        )
                        Text("去「③ 选择节点」点布局框即可真机点击并记步", fontSize = 10.5.sp, color = P.textDim)
                    }
                    SmallButton("去选节点 →", primary = true) { state.stepperGoToStage(2) }
                }
            } else if (!state.stepBusy) {
                Text("点「界面树识别」读取当前真机画面与控件树。", fontSize = 10.5.sp, color = P.textDim)
            }
            // 原始界面树属于高级调试信息。
            if (advancedRecognitionOpen && state.stepLayoutsText.isNotBlank()) {
                var layoutsOpen by remember { mutableStateOf(false) }
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(6.dp)).background(P.codeBg)
                        .clickable { layoutsOpen = !layoutsOpen }.padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("界面树（${state.stepLayoutsText.lines().size} 行）", fontSize = 10.5.sp, color = P.textDim, modifier = Modifier.weight(1f))
                    Text(if (layoutsOpen) "▴ 收起" else "▾ 展开", fontSize = 10.5.sp, color = P.accent)
                }
                if (layoutsOpen) {
                    Text(
                        state.stepLayoutsText.take(6000),
                        fontSize = 10.5.sp, color = P.textDim, fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                        maxLines = 300, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(6.dp)).background(P.codeBg).padding(8.dp)
                    )
                }
            }
        }
    }
}

