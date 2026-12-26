package com.autojs6.studio.ui.canvas

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.autojs6.studio.ui.StudioState
import com.autojs6.studio.ui.aiExtractSelection
import com.autojs6.studio.ui.batchClearSelection
import com.autojs6.studio.ui.batchDelete
import com.autojs6.studio.ui.batchDuplicate
import com.autojs6.studio.ui.batchExtractModule
import com.autojs6.studio.ui.batchSelectAll
import com.autojs6.studio.ui.batchShift
import com.autojs6.studio.ui.batchToggleDisabled
import com.autojs6.studio.ui.panes.SmallButton
import com.autojs6.studio.ui.toggleMultiEdit
import com.autojs6.studio.ui.Palette as P

/**
 * 多选模式下的批量操作条。
 *
 * 浮在画布底部而不是挤进顶部工具区：批量操作的入口是"我已经勾了几块"，
 * 条子跟着选中数量一起出现，比在顶栏藏一个开关更容易被发现。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun BatchBar(state: StudioState, modifier: Modifier = Modifier) {
    val count = state.repo.multiSelectedIds.size
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(14.dp),
        color = P.card,
        border = BorderStroke(1.dp, P.borderSoft),
        shadowElevation = 8.dp
    ) {
        Column(
            Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                Modifier.horizontalScroll(rememberScrollState()),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    if (count == 0) "多选：点积木勾选" else "已选 $count 块",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = if (count == 0) P.textDim else P.text
                )
                Text("全选", fontSize = 11.sp, color = P.accent, modifier = Modifier.clickable { state.batchSelectAll() })
                Text("清空", fontSize = 11.sp, color = P.textDim, modifier = Modifier.clickable { state.batchClearSelection() })
                Text("退出多选", fontSize = 11.sp, color = P.textDim, modifier = Modifier.clickable { state.toggleMultiEdit() })
            }
            // 用 FlowRow 换行而不是横向滚动：手机上滚动区右侧的「删除」只露半个，
            // 用户会以为没有删除；换行后所有批量动作一眼可见。
            FlowRow(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                SmallButton("复制") { state.batchDuplicate() }
                SmallButton("跳过/恢复") { state.batchToggleDisabled() }
                SmallButton("上移") { state.batchShift(-1) }
                SmallButton("下移") { state.batchShift(1) }
                SmallButton("合成模块", primary = count > 1) { state.batchExtractModule() }
                if (count > 1) {
                    SmallButton("AI 合成函数") { state.aiExtractSelection() }
                }
                Text(
                    "删除",
                    fontSize = 11.sp,
                    color = P.err,
                    modifier = Modifier
                        .clickable { state.batchDelete() }
                        .padding(horizontal = 8.dp, vertical = 8.dp)
                )
            }
            if (count == 0) {
                Text("勾选后可批量删除 / 复制 / 跳过 / 调序，或把连续的一段合成模块", fontSize = 10.5.sp, color = P.textDim)
            }
        }
    }
}
