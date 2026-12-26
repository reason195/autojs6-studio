package com.autojs6.studio.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.autojs6.studio.runtime.ProjectVersion
import com.autojs6.studio.ui.components.Divider
import com.autojs6.studio.ui.components.EmptyHint
import com.autojs6.studio.ui.panes.SmallButton
import com.autojs6.studio.ui.panes.formatLogTime
import com.autojs6.studio.ui.Palette as P

/**
 * 历史版本：每次真机运行成功后自动存一版完整工程，可以一键回退。
 *
 * 为什么不用撤销栈代替：撤销栈只在内存里、最多 60 步、关掉应用就没了；
 * "上次成功运行的那份代码"是跨天跨重启都还在问的问题，所以必须落盘。
 */
@Composable
fun VersionOverlay(state: StudioState) {
    val versions = state.projectVersions
    OverlayFrame(
        title = "历史版本",
        subtitle = "运行成功后自动存一版，只存本机 · 共 ${versions.size} 版",
        onClose = { state.closeVersions() },
        headerActions = {
            SmallButton("立即存档") { state.saveVersionNow() }
            SmallButton("清空", enabled = versions.isNotEmpty()) { state.clearVersions() }
        }
    ) { modifier ->
        if (versions.isEmpty()) {
            Column(modifier.fillMaxSize()) {
                EmptyHint(
                    "还没有版本快照：连上真机成功运行一次，这一版工程就会自动存下来；" +
                        "之后改坏了可以回到这里回退。也可以点右上角「立即存档」手动存一版。",
                    Modifier.padding(horizontal = 14.dp)
                )
            }
        } else {
            LazyColumn(modifier.fillMaxSize(), contentPadding = PaddingValues(vertical = 4.dp)) {
                items(versions, key = { it.at }) { version ->
                    VersionRow(
                        version = version,
                        onRestore = { state.restoreVersion(version) },
                        onDelete = { state.deleteVersion(version) }
                    )
                    Divider(Modifier.padding(horizontal = 14.dp))
                }
            }
        }
    }
}

@Composable
private fun VersionRow(version: ProjectVersion, onRestore: () -> Unit, onDelete: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    formatLogTime(version.at),
                    fontSize = 11.5.sp,
                    fontFamily = FontFamily.Monospace,
                    color = P.textDim
                )
                Text(
                    version.label,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    color = P.text
                )
                if (version.steps > 0) {
                    Text(
                        "${version.steps} 块",
                        fontSize = 10.5.sp,
                        color = P.textDim,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(P.panelAlt)
                            .padding(horizontal = 6.dp, vertical = 1.dp)
                    )
                }
            }
            Text(
                "整份替换当前画布，可撤销",
                fontSize = 10.5.sp,
                color = P.textDim
            )
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                "删除",
                fontSize = 11.sp,
                color = P.textDim,
                modifier = Modifier.clickable { onDelete() }.padding(horizontal = 4.dp, vertical = 4.dp)
            )
            Spacer(Modifier.width(2.dp))
            SmallButton("回退到这一版", primary = true) { onRestore() }
        }
    }
}
