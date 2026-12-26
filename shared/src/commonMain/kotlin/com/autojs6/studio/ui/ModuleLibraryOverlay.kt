package com.autojs6.studio.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.autojs6.studio.store.SavedModule
import com.autojs6.studio.ui.components.Divider
import com.autojs6.studio.ui.components.EmptyHint
import com.autojs6.studio.ui.panes.SmallButton
import com.autojs6.studio.ui.panes.formatLogTime
import com.autojs6.studio.ui.Palette as P

/**
 * 模块库：本项目模块（可插调用）+ 跨项目收藏的模块（可导入）。
 *
 * 两个分区放在同一张卡片里，是因为用户的心智模型只有一句"我想复用这段操作"，
 * 分成两个入口反而要先判断"我要复用的是本项目的还是别的项目的"。
 */
@Composable
fun ModuleLibraryOverlay(state: StudioState) {
    val modules = state.repo.current.modules
    val saved = state.moduleLibrary
    OverlayFrame(
        title = "模块库",
        subtitle = "本项目 ${modules.size} 个模块 · 跨项目收藏 ${saved.size} 个",
        onClose = { state.closeModuleLibrary() },
        headerActions = {
            SmallButton("把当前模块存入模块库") { state.saveCurrentModuleToLibrary() }
        }
    ) { modifier ->
        LazyColumn(modifier.fillMaxSize(), contentPadding = PaddingValues(vertical = 6.dp)) {
            item { SectionTitle("本项目模块", "插入一条「调用模块」积木，就能在主程序里执行它") }
            if (modules.isEmpty()) {
                item { EmptyHint("还没有模块。画布顶部点「+ 模块」可以新建一个，把一组动作收进去。", Modifier.padding(horizontal = 14.dp)) }
            } else {
                items(modules, key = { "m_" + it.id }) { module ->
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(module.name, fontSize = 12.5.sp, fontWeight = FontWeight.Medium, color = P.text)
                                CountChip("${com.autojs6.studio.model.TreeOps.count(module.children["body"].orEmpty())} 块")
                            }
                            if (module.desc.isNotBlank()) {
                                Text(module.desc, fontSize = 11.sp, color = P.textDim, maxLines = 2)
                            }
                        }
                        Text(
                            "存入库",
                            fontSize = 11.sp,
                            color = P.accent,
                            modifier = Modifier
                                .clickable { state.saveModuleToLibrary(module.id) }
                                .padding(horizontal = 4.dp, vertical = 4.dp)
                        )
                        SmallButton("插入调用") { state.insertModuleCall(module.id) }
                    }
                    Divider(Modifier.padding(horizontal = 14.dp))
                }
            }
            item { SectionTitle("跨项目收藏", "从任意项目存进模块库的片段，导入后照旧能改参数") }
            if (saved.isEmpty()) {
                item {
                    EmptyHint(
                        "还没有收藏的模块。打开某个项目、切到它的模块，点右上角「把当前模块存入模块库」即可。",
                        Modifier.padding(horizontal = 14.dp)
                    )
                }
            } else {
                items(saved, key = { "s_${it.id}_${it.savedAt}" }) { entry ->
                    SavedModuleRow(
                        entry = entry,
                        onImport = { state.importSavedModule(entry) },
                        onDelete = { state.deleteSavedModule(entry) }
                    )
                    Divider(Modifier.padding(horizontal = 14.dp))
                }
            }
        }
    }
}

@Composable
private fun SectionTitle(title: String, hint: String) {
    Column(
        Modifier
            .fillMaxWidth()
            .background(P.panelAlt.copy(alpha = 0.5f))
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Text(title, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = P.text)
        Text(hint, fontSize = 10.5.sp, color = P.textDim)
    }
}

@Composable
private fun SavedModuleRow(entry: SavedModule, onImport: () -> Unit, onDelete: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(entry.name, fontSize = 12.5.sp, fontWeight = FontWeight.Medium, color = P.text)
                CountChip("${entry.blockCount} 块")
                if (entry.savedAt > 0) {
                    Text(formatLogTime(entry.savedAt), fontSize = 10.5.sp, color = P.textDim.copy(alpha = 0.8f))
                }
            }
            val sub = buildString {
                if (entry.source.isNotBlank()) append("来自「${entry.source}」")
                if (entry.desc.isNotBlank()) {
                    if (isNotEmpty()) append(" · ")
                    append(entry.desc)
                }
            }
            if (sub.isNotEmpty()) {
                Text(sub, fontSize = 10.5.sp, color = P.textDim, maxLines = 2)
            }
        }
        Text(
            "删除",
            fontSize = 11.sp,
            color = P.textDim,
            modifier = Modifier.clickable { onDelete() }.padding(horizontal = 4.dp, vertical = 4.dp)
        )
        SmallButton("导入到本项目", primary = true) { onImport() }
    }
}

@Composable
private fun CountChip(text: String) {
    Text(
        text,
        fontSize = 10.5.sp,
        color = P.textDim,
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(P.panelAlt)
            .padding(horizontal = 6.dp, vertical = 1.dp)
    )
}
