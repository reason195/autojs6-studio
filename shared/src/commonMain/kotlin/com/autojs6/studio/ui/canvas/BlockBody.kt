package com.autojs6.studio.ui.canvas

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.autojs6.studio.catalog.BlockDef
import com.autojs6.studio.model.Block

/**
 * 把操作条放到参数右边所需的最小画布宽度：按钮本身约 490dp，加上间距和内边距，
 * 左边还得给参数留出 330dp 左右。列表两侧各留 16dp，所以实际比较时还要加上 32dp。
 */
internal val INLINE_ACTIONS_MIN_WIDTH = 880.dp

/** 未选中的积木标题下的摘要：调用模块显示模块名，其余按参数值概括；没有参数就没有摘要。 */
internal fun blockSummaryChips(block: Block, def: BlockDef, moduleName: String): List<String> =
    if (def.params.isEmpty()) emptyList()
    else if (block.type == "moduleCall") listOf("模块：$moduleName") else formatBlockSummary(block, def)

/**
 * 积木标题下面那一行：左边是参数（选中时）或摘要，右边是操作条。
 *
 * 桌面宽画布上参数右边本来就空着一大片，按钮没必要等选中才出现，所以常驻在这里；
 * 放不下整条操作栏的窄画布由调用方传 [actions] = null，继续走「选中后底部展开」。
 */
@Composable
internal fun BlockBody(
    selected: Boolean,
    modifier: Modifier = Modifier,
    actions: (@Composable () -> Unit)? = null,
    params: @Composable () -> Unit,
    summary: @Composable () -> Unit
) {
    Row(
        modifier.fillMaxWidth().padding(top = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) { if (selected) params() else summary() }
        if (actions != null) {
            Spacer(Modifier.width(14.dp))
            actions()
        }
    }
}
