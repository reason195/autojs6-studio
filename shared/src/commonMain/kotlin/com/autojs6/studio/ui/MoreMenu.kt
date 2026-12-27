package com.autojs6.studio.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AddCircle
import androidx.compose.material.icons.filled.Done
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.autojs6.studio.ui.components.Divider

/** 分组清晰的操作菜单抽屉（避免 DropdownMenu 在窄屏和滚动容器中崩溃）。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MoreMenu(state: StudioState, wide: Boolean = false) {
    var open by remember { mutableStateOf(false) }
    if (LibraryUi.open) ProjectLibraryDialog(state)

    Box(
        Modifier
            .size(if (wide) 36.dp else 46.dp)
            .clip(CircleShape)
            .clickable { open = true },
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = Icons.Filled.MoreVert,
            contentDescription = "更多操作",
            tint = Palette.textDim,
            modifier = Modifier.size(20.dp)
        )
    }

    if (open) {
        MenuContainer(wide = wide, hasKeyboard = state.platformRef.name != "android", onDismiss = { open = false }) {
            LazyColumn(
                Modifier.fillMaxWidth(),
                contentPadding = PaddingValues(bottom = 64.dp)
            ) {
                item {
                    MenuGroupTitle("常用脚本操作")
                    MenuActionRow("搜索全部功能", "查命令、项目、模块与积木", Icons.Filled.Search) {
                        open = false
                        state.overlay = Overlay.COMMANDS
                    }
                    MenuActionRow("AI 助手", "生成脚本、修复问题与设计测试", Icons.Filled.Edit) {
                        open = false
                        state.openAiAssistant()
                    }
                    MenuActionRow("运行前检查", "变量、设备兼容性与定时任务", Icons.Filled.Search) {
                        open = false
                        state.openReview()
                    }
                    MenuActionRow("真机画面编程", "从手机画面添加动作或修复定位", Icons.Filled.Edit) {
                        open = false
                        state.openScreenEditor()
                    }
                    MenuActionRow("场景模板与练习", "按需要填入目标应用和按钮文字", Icons.Filled.Add) {
                        open = false
                        state.overlay = Overlay.STARTERS
                    }
                    MenuActionRow("保存项目", "快捷键 Ctrl+S", Icons.Filled.Done) {
                        open = false; state.saveNow()
                    }
                    MenuActionRow("导出为 JS 脚本", "生成 AutoJs6 脚本（Ctrl+E）", Icons.Filled.Share) {
                        open = false; state.exportJs()
                    }
                    MenuActionRow("导入 JS 脚本", "自动转为可视化积木", Icons.Filled.Add) {
                        open = false; state.importScript()
                    }
                    MenuActionRow("导入脚本到分步编辑", "把本地 .js / .json 拆成可换锚点的步骤", Icons.Filled.Edit) {
                        open = false; state.stepperImportFromLocalScript()
                    }
                    MenuActionRow("手机端脚本同步", "从手机拉取或推送保存", Icons.Filled.Share) {
                        open = false; state.openDeviceScriptsDialog()
                    }
                    MenuActionRow("新建空项目", "清空画布重新开始", Icons.Filled.AddCircle) {
                        open = false; state.showNewProjectConfirm = true
                    }
                    MenuActionRow("把当前画布转为分步", "逐条拆成可换锚点的步骤", Icons.Filled.Edit) {
                        open = false
                        if (state.repo.current.root.children["body"].orEmpty().isNotEmpty()) {
                            state.stepperImportFromCurrentCanvas()
                        } else {
                            state.toast("画布还是空的，先加几个积木")
                        }
                    }
                    MenuActionRow("流程大纲", "按执行顺序看整棵树，点一行跳到那一块（F6）", Icons.AutoMirrored.Filled.List) {
                        open = false; state.openOutline()
                    }
                    MenuActionRow("模块库", "本项目模块插入调用 / 跨项目收藏与导入", Icons.Filled.AddCircle) {
                        open = false; state.openModuleLibrary()
                    }
                    MenuActionRow("新建模块", "把一组动作收成可复用的「我的模块」", Icons.Filled.Add) {
                        open = false
                        state.repo.addModule(state.repo.nextModuleName())
                        state.commit()
                    }
                }
                item {
                    Divider(Modifier.padding(vertical = 6.dp, horizontal = 16.dp))
                    MenuGroupTitle("真机与调试")
                    MenuActionRow("画面圈选生成点击", "对着手机截图圈一下控件，直接生成点击积木", Icons.Filled.Search) {
                        open = false; state.openPickerForNewBlock()
                    }
                    MenuActionRow("选择器体检", "逐条核验真机控件定位（F8）", Icons.Filled.Search) {
                        open = false; state.openAudit()
                    }
                    MenuActionRow("脚本诊断", "静态检查与运行排错（F7）", Icons.Filled.Warning) {
                        open = false; state.showPane(Pane.DIAG)
                    }
                    MenuActionRow("真机操作录制", "把手机点击转成积木（F9）", Icons.Filled.PlayArrow) {
                        open = false; state.openRecorder()
                    }
                    if (state.onFloatingBarToggle != null) {
                        MenuActionRow(
                            if (state.floatingBarOn) "关闭悬浮控制条" else "开启悬浮控制条",
                            "切到目标 App 时浮窗遥控与记步",
                            Icons.Filled.PlayArrow
                        ) {
                            open = false; state.setFloatingBar(!state.floatingBarOn)
                        }
                    }
                }
                item {
                    Divider(Modifier.padding(vertical = 6.dp, horizontal = 16.dp))
                    MenuGroupTitle("模板与工程文件")
                    MenuActionRow("官方示例", "从已连接手机读取 AutoJs6 示例", Icons.AutoMirrored.Filled.List) {
                        open = false; state.openTemplates()
                    }
                    MenuActionRow("项目库", "切换 / 新建 / 复制 / 删除本机项目", Icons.AutoMirrored.Filled.List) {
                        open = false; state.openProjectLibrary()
                    }
                    MenuActionRow("历史版本", "运行成功后自动存档，改坏了可回退", Icons.Filled.Refresh) {
                        open = false; state.openVersions()
                    }
                    MenuActionRow("快速开始主页", "最近项目、真机搭建与离线练习", Icons.Filled.Home) {
                        open = false; state.openQuickStart()
                    }
                    MenuActionRow("导出项目 JSON", "保存为可再编辑的工程文件", Icons.Filled.Share) {
                        open = false; state.exportProject()
                    }
                    MenuActionRow("导入项目 JSON", "从工程文件恢复项目", Icons.Filled.Add) {
                        open = false; state.importProject()
                    }
                }
                item {
                    Divider(Modifier.padding(vertical = 6.dp, horizontal = 16.dp))
                    MenuGroupTitle("偏好与帮助")
                    MenuActionRow(
                        "主题：${state.themeMode.label}",
                        "点击切换为「${state.themeMode.next().label}」（跟随系统 → 浅色 → 暗色）",
                        Icons.Filled.Settings
                    ) {
                        state.cycleThemeMode()
                    }
                    MenuActionRow("使用帮助与 5 步教程", "快速了解使用技巧与离线文档", Icons.Filled.Info) {
                        open = false; state.showGuide = true
                    }
                    MenuActionRow(
                        if (state.updateReleaseUrl.isNotBlank()) "打开发布页（有新版本）" else "检查更新",
                        state.updateNote.ifBlank { "只读 GitHub 上的最新发布号，不上传任何内容" },
                        Icons.Filled.Refresh
                    ) {
                        state.checkForUpdate(manual = true)
                    }
                    MenuActionRow(
                        "启动时检查更新：${if (state.checkUpdatesOnStart) "开" else "关"}",
                        "打开后每次启动几秒内联网读一次最新版本号；不想联网就关掉",
                        Icons.Filled.Settings
                    ) {
                        state.toggleCheckUpdatesOnStart()
                    }
                    MenuActionRow("复制诊断信息", "版本、连接状态与最近日志（已去掉令牌），报问题时直接粘贴", Icons.Filled.Info) {
                        open = false; state.copyDiagnostics()
                    }
                }
            }
        }
    }
}

/** 宽屏：锚定右上角的悬浮面板（鼠标动线）；窄屏/手机：底部抽屉。 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun MenuContainer(wide: Boolean, hasKeyboard: Boolean, onDismiss: () -> Unit, content: @Composable () -> Unit) {
    if (wide) {
        androidx.compose.ui.window.Popup(
            alignment = Alignment.TopEnd,
            offset = androidx.compose.ui.unit.IntOffset(0, 40),
            onDismissRequest = onDismiss,
            properties = androidx.compose.ui.window.PopupProperties(focusable = true)
        ) {
            Surface(
                modifier = Modifier.width(340.dp).heightIn(max = 560.dp),
                shape = RoundedCornerShape(currentStudioStyle.shapeLg),
                color = Palette.card,
                shadowElevation = 12.dp,
                border = androidx.compose.foundation.BorderStroke(1.dp, Palette.borderSoft)
            ) { ProvideMenuHints(hasKeyboard) { content() } }
        }
    } else {
        ModalBottomSheet(onDismissRequest = onDismiss, containerColor = Palette.panel) {
            ProvideMenuHints(hasKeyboard) { content() }
        }
    }
}

@Composable
private fun MenuGroupTitle(title: String) {
    Text(
        title,
        fontSize = 11.sp,
        fontWeight = FontWeight.SemiBold,
        color = Palette.textDim,
        modifier = Modifier.padding(start = 20.dp, top = 8.dp, bottom = 4.dp)
    )
}

@Composable
private fun MenuActionRow(title: String, subtitle: String, icon: ImageVector, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Box(
            Modifier
                .size(34.dp)
                .clip(RoundedCornerShape(9.dp))
                .background(Palette.panelAlt),
            contentAlignment = Alignment.Center
        ) {
            Icon(icon, contentDescription = null, tint = Palette.text, modifier = Modifier.size(18.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 13.5.sp, fontWeight = FontWeight.Medium, color = Palette.text)
            // 手机上没有快捷键：副标题里的「快捷键 Ctrl+S」「（F6）」按平台去掉。
            val hint = menuHint(subtitle, LocalMenuKeyboard.current)
            if (hint.isNotBlank()) {
                Text(hint, fontSize = 11.sp, color = Palette.textDim)
            }
        }
    }
}
