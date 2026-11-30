package com.autojs6.studio.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.autojs6.studio.ui.Palette

enum class BadgeKind { IDLE, RUN, OK, WARN, ERR }

@Composable
fun Badge(text: String, kind: BadgeKind = BadgeKind.IDLE, modifier: Modifier = Modifier) {
    val color = when (kind) {
        BadgeKind.IDLE -> Palette.textDim
        BadgeKind.RUN -> Palette.accent
        BadgeKind.OK -> Palette.ok
        BadgeKind.WARN -> Palette.warn
        BadgeKind.ERR -> Palette.err
    }
    Text(
        text = text,
        color = color,
        fontSize = 11.sp,
        fontWeight = FontWeight.Medium,
        modifier = modifier
            .clip(RoundedCornerShape(4.dp))
            .background(color.copy(alpha = 0.13f))
            .border(BorderStroke(1.dp, color.copy(alpha = 0.35f)), RoundedCornerShape(4.dp))
            .padding(horizontal = 7.dp, vertical = 2.dp)
    )
}

fun badgeKindOf(level: String): BadgeKind = when (level) {
    "ok" -> BadgeKind.OK
    "warn" -> BadgeKind.WARN
    "err" -> BadgeKind.ERR
    "run" -> BadgeKind.RUN
    else -> BadgeKind.IDLE
}

@Composable
fun Chip(text: String, color: Color = Palette.textDim, modifier: Modifier = Modifier) {
    Text(
        text = text,
        color = color,
        fontSize = 10.sp,
        modifier = modifier
            .clip(RoundedCornerShape(3.dp))
            .background(color.copy(alpha = 0.16f))
            .padding(horizontal = 5.dp, vertical = 1.dp)
    )
}

@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier, trailing: @Composable (() -> Unit)? = null) {
    Row(
        modifier = modifier.fillMaxWidth().padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(text, fontSize = 11.5.sp, color = Palette.textDim, fontWeight = FontWeight.Medium)
        trailing?.invoke()
    }
}

@Composable
fun EmptyHint(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        color = Palette.textDim,
        fontSize = 11.5.sp,
        modifier = modifier.padding(vertical = 14.dp, horizontal = 4.dp)
    )
}

@Composable
fun Divider(modifier: Modifier = Modifier, color: Color = Palette.borderSoft) {
    androidx.compose.foundation.layout.Box(modifier.fillMaxWidth().height(1.dp).background(color))
}

@Composable
fun KV(key: String, value: String, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.Top) {
        Text(key, color = Palette.textDim, fontSize = 11.5.sp, modifier = Modifier.widthIn(min = 84.dp))
        Text(value, color = Palette.text, fontSize = 11.5.sp, modifier = Modifier.weight(1f))
    }
}

@Composable
fun ClickableRow(onClick: () -> Unit, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Column(modifier.fillMaxWidth().clickable(onClick = onClick)) { content() }
}

/**
 * 分段标签条：把一页内容按逻辑拆成几个标签页（连接 / 工具 / 输出 之类）。
 *
 * 「编辑」「面板」「引导生成」三个分栏的子标签统一走这一套，观感一致。
 * 选中态要「一眼看得出」：浅底条上用强调色淡填充 + 细描边 + 强调色文字，
 * 只靠「白 vs 浅灰」的亮度差在户外/低亮度下几乎分不出来（实测反馈）。
 *
 * @param fill true = 等宽铺满（页签固定）；false = 按内容宽度紧凑排列（可放进横向滚动）。
 * @param onDelete 非空时，选中项右侧显示 ✕ 删除按钮（模块页签用）。
 */
@Composable
fun SectionTabs(
    tabs: List<Pair<String, String>>,
    selected: String,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier,
    fill: Boolean = true,
    onDelete: ((String) -> Unit)? = null
) {
    Row(
        modifier
            .then(if (fill) Modifier.fillMaxWidth() else Modifier)
            .clip(RoundedCornerShape(8.dp))
            .background(Palette.panelAlt)
            .padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(3.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        tabs.forEach { (id, label) ->
            val active = selected == id
            Row(
                (if (fill) Modifier.weight(1f) else Modifier)
                    .height(28.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(if (active) Palette.accent.copy(alpha = 0.16f) else Color.Transparent)
                    .border(
                        width = if (active) 1.dp else 0.dp,
                        color = if (active) Palette.accent.copy(alpha = 0.55f) else Color.Transparent,
                        shape = RoundedCornerShape(6.dp)
                    )
                    .clickable { onSelect(id) }
                    .padding(
                        start = if (fill) 8.dp else 10.dp,
                        end = if (active && onDelete != null) 2.dp else if (fill) 8.dp else 10.dp
                    ),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center
            ) {
                Text(
                    label,
                    fontSize = 11.sp,
                    fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                    color = if (active) Palette.accent else Palette.textDim,
                    maxLines = 1,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                )
                if (active && onDelete != null) {
                    Text(
                        "✕",
                        fontSize = 10.sp,
                        color = Palette.accent.copy(alpha = 0.75f),
                        modifier = Modifier
                            .clickable { onDelete(id) }
                            .padding(start = 4.dp, end = 2.dp)
                    )
                }
            }
        }
    }
}