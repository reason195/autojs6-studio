package com.autojs6.studio.ui.canvas

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.autojs6.studio.ui.Palette as P

/** 未选中积木时的参数摘要（第一个参数为主色，其余淡化）。从 CanvasPanel 拆出以控制文件行数。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun BlockSummaryRow(chips: List<String>, accent: Color) {
    FlowRow(
        Modifier.fillMaxWidth().padding(start = 13.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        chips.forEachIndexed { idx, label ->
            val primary = idx == 0
            Text(
                label,
                fontSize = 11.sp,
                fontWeight = if (primary) FontWeight.Medium else FontWeight.Normal,
                color = if (primary) P.text else P.textDim,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .clip(RoundedCornerShape(7.dp))
                    .background(if (primary) accent.copy(alpha = 0.09f) else P.panelAlt)
                    .border(
                        1.dp,
                        if (primary) accent.copy(alpha = 0.24f) else P.borderSoft,
                        RoundedCornerShape(7.dp)
                    )
                    .padding(horizontal = 8.dp, vertical = 3.dp)
            )
        }
    }
}

internal fun shortSummaryText(s: String, max: Int = 18): String {
    val clean = s.replace('\n', ' ').replace('\r', ' ').trim()
    return if (clean.length > max) clean.take(max - 1) + "…" else clean
}
