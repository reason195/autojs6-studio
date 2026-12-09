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
fun DeviceScriptsDialog(state: StudioState) {
    var searchQuery by remember { mutableStateOf("") }
    var scopeFilter by remember { mutableStateOf(DeviceScriptScopeFilter.ALL) }
    // 这两个动作一个会整体替换当前工程、一个会在手机上真的执行脚本，都要先确认。
    var pendingAction by remember { mutableStateOf<Pair<String, String>?>(null) }
    val counts = remember(state.deviceScripts) { countDeviceScriptScopes(state.deviceScripts) }
    val filteredScripts = remember(state.deviceScripts, searchQuery, scopeFilter) {
        filterDeviceScriptsForDialog(state.deviceScripts, searchQuery, scopeFilter)
    }
    androidx.compose.material3.AlertDialog(
        onDismissRequest = { state.closeDeviceScriptsDialog() },
        containerColor = P.card,
        title = {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("手机脚本工作区", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = P.text, modifier = Modifier.weight(1f))
                if (counts.total > 0) {
                    Badge("${filteredScripts.size}/${counts.total}", BadgeKind.IDLE)
                }
            }
        },
        text = {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    SmallButton(if (state.deviceScriptsLoading) "读取中…" else "刷新列表", enabled = !state.deviceScriptsLoading) {
                        state.refreshDeviceScripts()
                    }
                    Text(
                        state.deviceScriptsStatus.ifBlank { "将手机 .js 拉取转为积木，或把当前脚本推送到手机" },
                        fontSize = 10.5.sp,
                        color = when {
                            state.deviceScriptsStatus.startsWith("✓") -> P.ok
                            state.deviceScriptsStatus.contains("失败") || state.deviceScriptsStatus.contains("拦截") || state.deviceScriptsStatus.contains("无效") -> P.warn
                            else -> P.textDim
                        },
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                }

                // 推送当前画布到手机
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    InlineField(
                        value = state.devicePushPath,
                        onValueChange = { state.devicePushPath = it },
                        placeholder = "保存到手机路径，如 my_task.js",
                        mono = true,
                        modifier = Modifier.weight(1f)
                    )
                    SmallButton("推送保存", primary = true, enabled = !state.deviceScriptsLoading) {
                        state.pushCurrentProjectToDevice(state.devicePushPath)
                    }
                }

                if (state.deviceScripts.isNotEmpty()) {
                    SearchField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        placeholder = "按脚本名或路径筛选…",
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        DeviceScriptScopePill("全部 (${counts.total})", scopeFilter == DeviceScriptScopeFilter.ALL) {
                            scopeFilter = DeviceScriptScopeFilter.ALL
                        }
                        DeviceScriptScopePill("根目录 (${counts.root})", scopeFilter == DeviceScriptScopeFilter.ROOT) {
                            scopeFilter = DeviceScriptScopeFilter.ROOT
                        }
                        DeviceScriptScopePill("子目录 (${counts.subdir})", scopeFilter == DeviceScriptScopeFilter.SUBDIR) {
                            scopeFilter = DeviceScriptScopeFilter.SUBDIR
                        }
                    }
                }

                Divider()
                if (state.deviceScripts.isEmpty()) {
                    EmptyHint(if (state.deviceScriptsLoading) "正在扫描手机工作区…" else "未读到 .js 脚本文件；先点上方「刷新列表」或直接推送当前脚本。")
                } else if (filteredScripts.isEmpty()) {
                    EmptyHint("没有匹配当前筛选条件的 .js 脚本")
                } else {
                    LazyColumn(Modifier.fillMaxWidth().heightIn(max = 290.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(filteredScripts, key = { it.path }) { item ->
                            val isRoot = !item.path.contains('/')
                            val dirLabel = scriptDirectoryLabel(item.path)
                            val sizeLabel = formatScriptSize(item.size)
                            Column(
                                Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(P.panelAlt)
                                    .padding(horizontal = 9.dp, vertical = 7.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Row(
                                    Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Text(
                                        item.name,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = P.text,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                    if (sizeLabel.isNotEmpty()) {
                                        Text(
                                            sizeLabel,
                                            fontSize = 10.5.sp,
                                            fontFamily = FontFamily.Monospace,
                                            color = P.textDim
                                        )
                                    }
                                    Chip(
                                        text = if (isRoot) "根目录" else "$dirLabel",
                                        color = if (isRoot) P.accent else P.textDim
                                    )
                                }
                                Row(
                                    Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Text(
                                        item.path,
                                        fontSize = 10.5.sp,
                                        fontFamily = FontFamily.Monospace,
                                        color = P.textDim,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                    // 转积木=整体替换当前工程；运行=在手机上真的执行脚本。两者都要先确认。
                                    SmallButton("转积木", primary = true, enabled = !state.deviceScriptsLoading) {
                                        pendingAction = "import" to item.path
                                    }
                                    SmallButton("分步编辑", enabled = !state.deviceScriptsLoading) {
                                        state.importDeviceScriptToStepper(item.path)
                                    }
                                    SmallButton("运行", enabled = !state.deviceScriptsLoading) {
                                        pendingAction = "run" to item.path
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Text(
                "关闭",
                fontSize = 12.5.sp,
                color = P.textDim,
                modifier = Modifier.clickable { state.closeDeviceScriptsDialog() }.padding(8.dp)
            )
        }
    )

    pendingAction?.let { (kind, path) ->
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { pendingAction = null },
            containerColor = P.card,
            title = {
                Text(
                    if (kind == "run") "在手机上运行这个脚本？" else "用这个脚本替换当前工程？",
                    fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = P.text
                )
            },
            text = {
                Text(
                    if (kind == "run") {
                        "将在 AutoJs6 真机上执行：\n$path\n脚本内容未知时请先查看再运行。"
                    } else {
                        "将把手机上的脚本转成积木并替换当前画布：\n$path\n原工程会保留一次撤销点；重要工程请先保存到项目库。"
                    },
                    fontSize = 12.5.sp, color = P.text, lineHeight = 19.sp
                )
            },
            confirmButton = {
                SmallButton(if (kind == "run") "运行" else "替换", ButtonVariant.Danger) {
                    pendingAction = null
                    if (kind == "run") state.runDeviceScript(path) else state.importDeviceScript(path)
                }
            },
            dismissButton = { SmallButton("取消") { pendingAction = null } }
        )
    }
}

@Composable
internal fun DeviceScriptScopePill(label: String, selected: Boolean, onClick: () -> Unit) {
    Text(
        text = label,
        fontSize = 10.5.sp,
        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
        color = if (selected) P.onAccent else P.textDim,
        maxLines = 1,
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(if (selected) P.accent else P.panelAlt)
            .border(1.dp, if (selected) P.accent else P.borderSoft, RoundedCornerShape(999.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 9.dp, vertical = 4.dp)
    )
}

internal enum class DeviceScriptScopeFilter { ALL, ROOT, SUBDIR }

internal data class DeviceScriptScopeCounts(
    val total: Int,
    val root: Int,
    val subdir: Int
)

internal fun countDeviceScriptScopes(
    scripts: List<com.autojs6.studio.bridge.DeviceScriptEntry>
): DeviceScriptScopeCounts {
    val root = scripts.count { !it.path.contains('/') }
    return DeviceScriptScopeCounts(total = scripts.size, root = root, subdir = scripts.size - root)
}

internal fun filterDeviceScriptsForDialog(
    scripts: List<com.autojs6.studio.bridge.DeviceScriptEntry>,
    query: String,
    scope: DeviceScriptScopeFilter
): List<com.autojs6.studio.bridge.DeviceScriptEntry> {
    val q = query.trim()
    return scripts.filter { item ->
        val isRoot = !item.path.contains('/')
        val matchScope = when (scope) {
            DeviceScriptScopeFilter.ALL -> true
            DeviceScriptScopeFilter.ROOT -> isRoot
            DeviceScriptScopeFilter.SUBDIR -> !isRoot
        }
        val matchQuery = q.isEmpty() ||
            item.name.contains(q, ignoreCase = true) ||
            item.path.contains(q, ignoreCase = true)
        matchScope && matchQuery
    }
}

internal fun scriptDirectoryLabel(path: String): String {
    val idx = path.lastIndexOf('/')
    return if (idx <= 0) "根目录" else path.substring(0, idx)
}

internal fun formatScriptSize(bytes: Long): String {
    if (bytes <= 0L) return ""
    if (bytes < 1024L) return "$bytes B"
    if (bytes < 1024L * 1024L) {
        val tenths = (bytes * 10L / 1024L)
        return "${tenths / 10}.${tenths % 10} KB"
    }
    val tenths = (bytes * 10L / (1024L * 1024L))
    return "${tenths / 10}.${tenths % 10} MB"
}
