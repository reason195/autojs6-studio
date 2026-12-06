package com.autojs6.studio.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.autojs6.studio.ui.Palette
import com.autojs6.studio.ui.currentStudioStyle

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
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(999.dp))
            .background(color.copy(alpha = 0.11f))
            .padding(horizontal = 9.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        Box(Modifier.size(6.dp).clip(CircleShape).background(color))
        Text(
            text = text,
            color = color,
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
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
        fontSize = 10.5.sp,
        fontWeight = FontWeight.Medium,
        modifier = modifier
            .clip(RoundedCornerShape(6.dp))
            .background(color.copy(alpha = 0.12f))
            .padding(horizontal = 7.dp, vertical = 2.dp)
    )
}

@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier, trailing: @Composable (() -> Unit)? = null) {
    Row(
        modifier = modifier.fillMaxWidth().padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(text, fontSize = 12.sp, color = Palette.textDim, fontWeight = FontWeight.SemiBold)
        trailing?.invoke()
    }
}

@Composable
fun EmptyHint(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        color = Palette.textDim,
        fontSize = 12.sp,
        lineHeight = 18.sp,
        modifier = modifier.padding(vertical = 14.dp, horizontal = 8.dp)
    )
}

/**
 * 引导型空状态卡片：一句话说明当前状态，并可选附带直达动作按钮。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun EmptyStateCard(
    title: String,
    subtitle: String,
    modifier: Modifier = Modifier,
    actions: (@Composable () -> Unit)? = null
) {
    StudioCard(
        modifier = modifier,
        contentPadding = PaddingValues(16.dp)
    ) {
        Text(
            title,
            fontSize = 13.5.sp,
            fontWeight = FontWeight.SemiBold,
            color = Palette.text
        )
        Text(
            subtitle,
            fontSize = 12.sp,
            color = Palette.textDim,
            lineHeight = 18.sp
        )
        if (actions != null) {
            FlowRow(
                modifier = Modifier.padding(top = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                actions()
            }
        }
    }
}

@Composable
fun Divider(modifier: Modifier = Modifier, color: Color = Palette.borderSoft) {
    Box(modifier.fillMaxWidth().height(1.dp).background(color))
}

@Composable
fun KV(key: String, value: String, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.Top) {
        Text(key, color = Palette.textDim, fontSize = 11.5.sp, modifier = Modifier.widthIn(min = 88.dp))
        Text(value, color = Palette.text, fontSize = 11.5.sp, modifier = Modifier.weight(1f))
    }
}

@Composable
fun ClickableRow(onClick: () -> Unit, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Column(modifier.fillMaxWidth().clickable(onClick = onClick)) { content() }
}

/**
 * 统一浮起卡片容器：纯白底 + 柔和细描边 + 轻投影，避免到处画重灰框。
 */
@Composable
fun StudioCard(
    modifier: Modifier = Modifier,
    accentBorder: Color? = null,
    contentPadding: androidx.compose.foundation.layout.PaddingValues =
        androidx.compose.foundation.layout.PaddingValues(14.dp),
    content: @Composable ColumnScope.() -> Unit
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(currentStudioStyle.shapeLg),
        color = Palette.card,
        border = BorderStroke(1.dp, accentBorder ?: Palette.borderSoft),
        shadowElevation = 1.dp
    ) {
        Column(
            Modifier.fillMaxWidth().padding(contentPadding),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            content = content
        )
    }
}

/**
 * 可折叠卡片：用于收纳低频/高级配置，保持界面清爽。
 */
@Composable
fun CollapsibleCard(
    title: String,
    expanded: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String = "",
    badge: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(currentStudioStyle.shapeLg),
        color = Palette.card,
        border = BorderStroke(1.dp, Palette.borderSoft),
        shadowElevation = 1.dp
    ) {
        Column(Modifier.fillMaxWidth()) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onToggle)
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Column(Modifier.weight(1f)) {
                    Text(title, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Palette.text)
                    if (subtitle.isNotBlank()) {
                        Text(
                            subtitle,
                            fontSize = 11.sp,
                            color = Palette.textDim,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                badge?.invoke()
                Icon(
                    imageVector = if (expanded) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
                    contentDescription = if (expanded) "收起" else "展开",
                    tint = Palette.textDim,
                    modifier = Modifier.size(18.dp)
                )
            }
            if (expanded) {
                Divider()
                Column(
                    Modifier.fillMaxWidth().padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    content = content
                )
            }
        }
    }
}

/**
 * 现代分段标签条：柔和浅灰底槽 + 纯白浮起选中卡，清爽耐看，双层嵌套也不吵。
 *
 * @param fill true = 等宽铺满；false = 按内容宽度紧凑排列。
 * @param scrollable true = 外层可横向滚动（适合页签较多时避免挤成小字）。
 * @param onDelete 非空时，选中项右侧显示删除图标（模块页签用）。
 * @param badges 可选徽标计数（如诊断错误数），大于 0 时在标签右侧展示小圆点数字。
 */
@Composable
fun SectionTabs(
    tabs: List<Pair<String, String>>,
    selected: String,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier,
    fill: Boolean = true,
    scrollable: Boolean = false,
    onDelete: ((String) -> Unit)? = null,
    badges: Map<String, Int> = emptyMap()
) {
    val rowMod = modifier
        .then(if (fill || scrollable) Modifier.fillMaxWidth() else Modifier)
        .clip(RoundedCornerShape(10.dp))
        .background(Palette.panelAlt)
        .padding(3.dp)
        .then(if (scrollable) Modifier.horizontalScroll(rememberScrollState()) else Modifier)

    Row(
        rowMod,
        horizontalArrangement = Arrangement.spacedBy(3.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        tabs.forEach { (id, label) ->
            val active = selected == id
            val count = badges[id] ?: 0
            Surface(
                modifier = (if (fill && !scrollable) Modifier.weight(1f) else Modifier)
                    .height(30.dp),
                shape = RoundedCornerShape(7.dp),
                color = if (active) Palette.card else Color.Transparent,
                shadowElevation = if (active) 1.5.dp else 0.dp,
                border = if (active) BorderStroke(0.5.dp, Palette.borderSoft) else null
            ) {
                Row(
                    Modifier
                        .clickable { onSelect(id) }
                        .padding(
                            start = if (fill && !scrollable) 8.dp else 12.dp,
                            end = if (active && onDelete != null) 4.dp else if (fill && !scrollable) 8.dp else 12.dp
                        ),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center
                ) {
                    Text(
                        label,
                        fontSize = 11.5.sp,
                        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                        color = if (active) Palette.text else Palette.textDim,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (count > 0) {
                        Spacer(Modifier.width(4.dp))
                        Box(
                            Modifier
                                .defaultMinSize(minWidth = 16.dp, minHeight = 16.dp)
                                .clip(CircleShape)
                                .background(Palette.err)
                                .padding(horizontal = 4.5.dp, vertical = 0.5.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                if (count > 99) "99+" else count.toString(),
                                fontSize = 9.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color.White
                            )
                        }
                    }
                    if (active && onDelete != null && id != "root") {
                        Spacer(Modifier.width(3.dp))
                        Icon(
                            imageVector = Icons.Filled.Close,
                            contentDescription = "删除",
                            tint = Palette.textDim,
                            modifier = Modifier
                                .size(14.dp)
                                .clip(CircleShape)
                                .clickable { onDelete(id) }
                                .padding(1.dp)
                        )
                    }
                }
            }
        }
    }
}
