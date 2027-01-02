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

// 分步搭建浮层控制条与动作面板（从 DevicePane.kt 拆出）。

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
            .background(P.scrim)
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
                SmallButton(if (state.floatingBarOn) "关闭悬浮条" else "悬浮条") {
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
            .background(P.scrim)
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
                Text("秒", fontSize = 11.sp, color = P.textDim)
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
                    "closeDialogs" -> "dismissPopups"
                    "waitCountdown" -> "sleep + clickIfExists"
                    "ensureForeground" -> "backToApp"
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

