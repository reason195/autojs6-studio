package com.autojs6.studio.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.autojs6.studio.outline.Outline
import com.autojs6.studio.outline.OutlineRow
import com.autojs6.studio.ui.canvas.locateOnCanvas
import com.autojs6.studio.ui.components.Chip
import com.autojs6.studio.ui.components.Divider
import com.autojs6.studio.ui.components.EmptyHint
import com.autojs6.studio.ui.panes.SmallButton
import com.autojs6.studio.ui.Palette as P

/**
 * 大纲的折叠状态：只在本机界面内有效。
 *
 * 不放进 ProjectRepo 是刻意的——折叠是"我怎么看这棵树"，不是工程内容；
 * 进去就会污染撤销栈、生成的脚本和导出的 .a6proj.json。
 */
object OutlineUi {
    var folded by mutableStateOf(emptySet<String>())

    fun toggle(id: String) {
        folded = if (id in folded) folded - id else folded + id
    }
}

/** 每次打开都从"全展开"开始：折叠只服务于当前这一次浏览，跨次保留只会让人找不到东西。 */
fun StudioState.openOutline() {
    OutlineUi.folded = emptySet()
    overlay = Overlay.OUTLINE
}

fun StudioState.closeOutline() {
    if (overlay == Overlay.OUTLINE) overlay = Overlay.NONE
}

/**
 * 流程大纲：把当前作用域按执行顺序列成可折叠的树。
 *
 * 解决的场景是"画布太长、只记得某一步大概叫什么"——大纲一行一步（名称 + 参数摘要），
 * 点一行就跳到画布上那一块；容器的层级用缩进表示，可折叠；顺序别扭时直接在行内上移/下移。
 */
@Composable
fun OutlineOverlay(state: StudioState) {
    val repo = state.repo
    val project = repo.current
    val scope = repo.currentScope
    val folded = OutlineUi.folded
    val rows = remember(project, scope, folded) { Outline.rows(project, scope, folded) }
    val containerIds = remember(project, scope) { Outline.containerIds(project, scope) }
    val scopeLabel = Outline.scopeLabel(project, scope)

    OverlayFrame(
        title = "流程大纲",
        subtitle = "$scopeLabel · ${rows.size} 行 / 共 ${Outline.stepCount(project, scope)} 块",
        onClose = { state.closeOutline() },
        headerActions = {
            SmallButton("全部展开", enabled = folded.isNotEmpty()) { OutlineUi.folded = emptySet() }
            SmallButton("全部折叠", enabled = containerIds.isNotEmpty()) { OutlineUi.folded = containerIds }
        }
    ) { modifier ->
        Column(modifier.fillMaxSize()) {
            if (project.modules.isNotEmpty()) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Outline.scopes(project).forEach { (target, label) ->
                        ScopePill(label, active = target == scope) {
                            if (target != scope) {
                                repo.setScope(target)
                                state.commit()
                            }
                        }
                    }
                }
                Divider()
            }
            if (rows.isEmpty()) {
                EmptyHint(
                    "${scopeLabel}还是空的：回到画布加几个积木，大纲会按执行顺序把它们列出来。",
                    Modifier.padding(horizontal = 14.dp)
                )
            } else {
                LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(vertical = 4.dp)) {
                    items(rows, key = { it.id }) { row ->
                        OutlineRowView(
                            row = row,
                            onToggleFold = { OutlineUi.toggle(row.id) },
                            onLocate = {
                                if (state.locateOnCanvas(row.id)) state.closeOutline() else state.toast("这一块已经不在画布里了")
                            },
                            onMove = { delta ->
                                if (state.repo.shiftBlock(row.id, delta)) state.commit()
                            }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ScopePill(label: String, active: Boolean, onClick: () -> Unit) {
    Text(
        label,
        fontSize = 11.5.sp,
        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
        color = if (active) P.onAccent else P.textDim,
        maxLines = 1,
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(if (active) P.accent else P.panelAlt)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 5.dp)
    )
}

@Composable
private fun OutlineRowView(
    row: OutlineRow,
    onToggleFold: () -> Unit,
    onLocate: () -> Unit,
    onMove: (Int) -> Unit
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onLocate)
            .padding(start = 10.dp + (row.depth * 16).dp, end = 8.dp, top = 5.dp, bottom = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        if (row.container) {
            Text(
                if (row.folded) "▸" else "▾",
                fontSize = 12.sp,
                color = P.accent,
                modifier = Modifier
                    .clickable(onClick = onToggleFold)
                    .padding(horizontal = 3.dp, vertical = 2.dp)
            )
        } else {
            Spacer(Modifier.width(18.dp))
        }
        Column(Modifier.weight(1f)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    row.title,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.Medium,
                    color = if (row.disabled) P.textDim else P.text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (row.disabled) Chip("已跳过", color = P.warn)
                if (row.container) Chip("${row.childCount} 步")
                if (row.slotLabel.isNotEmpty()) Chip(row.slotLabel, color = P.accent)
            }
            if (row.detail.isNotEmpty()) {
                Text(
                    row.detail,
                    fontSize = 11.sp,
                    color = P.textDim,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        MoveArrow("▲", row.canMoveUp) { onMove(-1) }
        MoveArrow("▼", row.canMoveDown) { onMove(1) }
    }
}

@Composable
private fun MoveArrow(glyph: String, enabled: Boolean, onClick: () -> Unit) {
    Text(
        glyph,
        fontSize = 11.sp,
        color = if (enabled) P.textDim else P.border,
        modifier = Modifier
            .then(if (enabled) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 4.dp, vertical = 6.dp)
    )
}
