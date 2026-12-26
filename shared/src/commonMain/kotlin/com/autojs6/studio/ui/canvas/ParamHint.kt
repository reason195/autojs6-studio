package com.autojs6.studio.ui.canvas

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.autojs6.studio.catalog.Friendly
import com.autojs6.studio.catalog.ParamDef
import com.autojs6.studio.model.Block
import com.autojs6.studio.ui.Palette as P

/**
 * 选中积木后，每个参数下面跟一行人话说明。
 *
 * 文案在 [Friendly.paramHint]（与积木定义分开，改文案不碰逻辑）；没写说明的参数不渲染、不占高度。
 * 这段说明以前只在「简单模式」里显示，简单模式移除后文案一直留在仓库里却没有入口。
 */
@Composable
internal fun ParamHint(block: Block, param: ParamDef) {
    val hint = remember(block.type, param.key) { Friendly.paramHint(block.type, param.key) }
    if (hint.isBlank()) return
    Text(
        hint,
        fontSize = 10.5.sp,
        lineHeight = 13.sp,
        color = P.textDim,
        modifier = Modifier.padding(start = 2.dp, top = 1.dp)
    )
}
