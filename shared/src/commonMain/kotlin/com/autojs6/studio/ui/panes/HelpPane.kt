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
fun HelpPane(
    modifier: Modifier = Modifier,
    beginner: Boolean = false,
    state: StudioState? = null,
    onGuide: () -> Unit = {},
    onTemplates: () -> Unit = {}
) {
    Column(
        modifier.verticalScroll(rememberScrollState()).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        if (beginner) {
            StudioCard {
                HelpSection("三步做出第一个脚本")
                HelpItem("1. 在「真机 → 连接」连上运行着 AutoJs6 的手机（或先从模板库载入基础流程）。")
                HelpItem("2. 用「分步搭建」或画布积木编排操作，拾取真实页面控件写入选择器。")
                HelpItem("3. 点顶栏「▶ 运行」直接下发到真机执行，并在「运行」页查看实时真机日志与诊断。")
                Spacer(Modifier.height(4.dp))
                androidx.compose.foundation.layout.FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    SmallButton("5 步图文教程", primary = true) { onGuide() }
                    SmallButton("打开模板库") { onTemplates() }
                }
            }

            StudioCard {
                HelpSection("积木与找控件小贴士")
                HelpItem("积木 = 一个个动作。宽屏在左侧、手机在右下角「+ 添加积木」，点一下加到画布。")
                HelpItem("「点击控件 立即领取」= 找到屏幕上写着「立即领取」的按钮并点它。")
                HelpItem("连着手机时，点积木上的「拾取」可直接从屏幕上点选控件，不用自己打字。")
                HelpItem("跑不通时点「检查问题」或看日志最后一行，常见原因是字写错或没等加载完。")
            }

            Text(
                "想查看代码、连接真机、录制操作？点顶栏「⋯」→「切换到完整模式」。",
                fontSize = 11.sp, color = P.textDim,
                modifier = Modifier.padding(horizontal = 4.dp)
            )
            return@Column
        }

        StudioCard {
            HelpSection("快速上手")
            HelpItem("1. 点积木（宽屏在左侧、手机在右下角）追加到画布；选中积木可在「代码」页高亮对应行。")
            HelpItem("2. 在「真机 → 连接」连上 AutoJs6 后，点顶栏「▶ 运行」直接发到真机执行并同步日志。")
            HelpItem("3. 积木参数旁的「拾取」可从真机界面树点选控件，验唯一后写回选择器或坐标。")
            HelpItem("4. 「⋯」→「选择器体检」(F8) 批量校验真机选择器；「真机操作录制」(F9) 把点击转成积木。")
            Spacer(Modifier.height(2.dp))
            androidx.compose.foundation.layout.FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                SmallButton("5 步图文教程") { onGuide() }
                SmallButton("打开模板库") { onTemplates() }
            }
        }

        StudioCard {
            HelpSection("快捷键")
            HelpItem("F5 真机运行 · Shift+F5 停止 · F7 诊断 · F8 体检 · F9 录制")
            HelpItem("Ctrl+S 保存 · Ctrl+Z 撤销 · Ctrl+E 导出 JS · Ctrl+K 搜索积木")
            HelpItem("Delete 删除选中积木 · Esc 关闭面板/取消选中")
        }

        var boundaryOpen by remember { mutableStateOf(false) }
        CollapsibleCard(
            title = "真机运行与录制说明",
            subtitle = "脚本导出与无障碍监听限制",
            expanded = boundaryOpen,
            onToggle = { boundaryOpen = !boundaryOpen }
        ) {
            HelpItem("生成的是标准 AutoJs6（Rhino）脚本，可直接导出并导入 AutoJs6 运行。")
            HelpItem("真机录制期间脚本常驻触摸监听时 MCP 暂不应答：操作完请在手机停止脚本再点「读取并生成」。")
            HelpItem("部分机型不向无障碍服务分发触摸事件，若录不到请改用「拾取」或「导入 JS 脚本」。")
        }

        if (state != null) {
            StudioCard {
                HelpSection("AutoJs6 6.8+ 离线文档速查（MCP Resource）")
                HelpItem("官方 6.8.1 已归档，文档主站：https://supermonster003.github.io/AutoJs6-Documentation/")
                HelpItem("若手机已启用「离线文档」插件，可直接通过 autojs6://docs/{+path} 查询真机本地文档：")
                Spacer(Modifier.height(4.dp))
                InlineField(
                    value = state.deviceDocsQuery,
                    onValueChange = { state.deviceDocsQuery = it },
                    placeholder = "模块路径，如 uiSelectorType / image / ocr / flow / pangu / yolo",
                    mono = true,
                    modifier = Modifier.fillMaxWidth()
                )
                androidx.compose.foundation.layout.FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    SmallButton(if (state.deviceDocsLoading) "读取中…" else "查询文档", primary = true, enabled = !state.deviceDocsLoading) {
                        state.readDeviceDoc(state.deviceDocsQuery)
                    }
                    SmallButton("刷新索引", enabled = !state.deviceDocsLoading) {
                        state.loadDeviceDocsIndex()
                    }
                    if (state.deviceDocContent.isNotBlank()) {
                        SmallButton("复制正文") {
                            state.platformRef.copyToClipboard(state.deviceDocContent)
                            state.toast("已复制离线文档正文")
                        }
                    }
                }
                androidx.compose.foundation.layout.FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    verticalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    listOf("uiSelectorType", "image", "ocr", "flow", "pangu", "yolo", "barcode", "upgradeTo68").forEach { topic ->
                        SmallButton(topic, enabled = !state.deviceDocsLoading) {
                            state.deviceDocsQuery = topic
                            state.readDeviceDoc(topic)
                        }
                    }
                }
                val indexedDocItems = remember(state.deviceDocsList) {
                    state.deviceDocsList
                        .filter { it.uri.startsWith("autojs6://docs/") && !it.uri.contains("{") }
                        .take(24)
                }
                if (indexedDocItems.isNotEmpty()) {
                    Text("真机离线文档索引（前 ${indexedDocItems.size} 项，点选即查）：", fontSize = 10.5.sp, color = P.textDim)
                    androidx.compose.foundation.layout.FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                        verticalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        indexedDocItems.forEach { item ->
                            val shortLabel = item.uri.removePrefix("autojs6://docs/").removeSuffix(".html").removeSuffix(".md")
                            SmallButton(shortLabel, enabled = !state.deviceDocsLoading) {
                                state.deviceDocsQuery = shortLabel
                                state.readDeviceDoc(item.uri)
                            }
                        }
                    }
                }
                if (state.deviceDocStatus.isNotBlank()) {
                    val isErr = state.deviceDocStatus.contains("失败") || state.deviceDocStatus.contains("未暴露") || state.deviceDocStatus.contains("为空")
                    Text(
                        state.deviceDocStatus,
                        fontSize = 10.5.sp,
                        color = when {
                            state.deviceDocStatus.startsWith("✓") -> P.ok
                            isErr -> P.warn
                            else -> P.info
                        }
                    )
                }
                if (state.deviceDocContent.isNotBlank()) {
                    androidx.compose.foundation.text.selection.SelectionContainer {
                        Text(
                            state.deviceDocContent,
                            fontSize = 10.5.sp,
                            fontFamily = FontFamily.Monospace,
                            color = P.text,
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = 360.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(P.codeBg)
                                .verticalScroll(rememberScrollState())
                                .padding(10.dp)
                        )
                    }
                }
            }
        }
    }
}

/**
 * 设备工作区脚本浏览器弹窗：
 *  - 读取真机 AutoJs6 工作区 `.js` 文件（files_list）；
 *  - 一键拉取并走 Rhino AST 转成可视化积木/模块（files_read + ScriptImporter）；
 *  - 一键在手机端运行（script_run_file），或把当前画布生成脚本写回手机（files_write）。
 */
@Composable
internal fun HelpSection(title: String) {
    Text(title, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = P.text, modifier = Modifier.padding(top = 10.dp, bottom = 4.dp))
}

@Composable
internal fun HelpItem(text: String) {
    Text("· $text", fontSize = 11.sp, color = P.textDim, modifier = Modifier.padding(vertical = 1.5.dp))
}

/** SmallButton 视觉变体：Primary 实心主色、Secondary 卡片描边、Ghost 透明、Danger 错误色描边。 */
