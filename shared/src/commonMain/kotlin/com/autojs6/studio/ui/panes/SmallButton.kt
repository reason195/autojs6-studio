@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.autojs6.studio.ui.panes

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.autojs6.studio.ui.*
import com.autojs6.studio.ui.Palette as P

enum class ButtonVariant { Primary, Secondary, Ghost, Danger }

@Composable
fun SmallButton(label: String, primary: Boolean = false, enabled: Boolean = true, onClick: () -> Unit) =
    SmallButton(label, if (primary) ButtonVariant.Primary else ButtonVariant.Secondary, null, enabled, onClick = onClick)

@Composable
fun SmallButton(
    label: String,
    variant: ButtonVariant,
    icon: androidx.compose.ui.graphics.vector.ImageVector? = null,
    enabled: Boolean = true,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val primary = variant == ButtonVariant.Primary
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val hovered by interaction.collectIsHoveredAsState()
    val shape = RoundedCornerShape(currentStudioStyle.shapeSm)
    // 顺序即优先级：primary 的禁用/按下/悬停必须在裸 primary 之前，
    // 否则 hover 分支永远不可达；Danger 的按下/悬停也要先于通用 pressed。
    val bg = when {
        primary && !enabled -> P.accent.copy(alpha = 0.42f)
        primary && pressed -> P.accent.copy(alpha = 0.85f)
        primary && hovered -> P.accent.copy(alpha = 0.92f)
        primary -> P.accent
        !enabled -> P.panelAlt.copy(alpha = 0.6f)
        variant == ButtonVariant.Danger && (pressed || hovered) -> P.errSoft
        pressed -> P.panelAlt
        hovered -> P.hoverBg
        variant == ButtonVariant.Ghost -> androidx.compose.ui.graphics.Color.Transparent
        else -> P.card
    }
    val fg = when {
        !enabled -> P.textDim.copy(alpha = 0.65f)
        primary -> P.onAccent
        variant == ButtonVariant.Danger -> P.err
        else -> P.text
    }
    val borderColor = if (variant == ButtonVariant.Danger) P.err.copy(alpha = 0.5f) else P.border
    Box(
        modifier
            // 手机端可点击控件至少保留 44dp 触控高度，避免 32dp 小按钮在真机上频繁点偏。
            .heightIn(min = 44.dp)
            .clip(shape)
            .background(bg)
            .then(
                if (primary || variant == ButtonVariant.Ghost) Modifier else Modifier.border(1.dp, borderColor, shape)
            )
            .hoverable(interaction)
            .clickable(interactionSource = interaction, indication = null, enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            if (icon != null) Icon(icon, contentDescription = null, tint = fg, modifier = Modifier.size(14.dp))
            Text(
                label,
                fontSize = 12.sp,
                fontWeight = if (primary) FontWeight.SemiBold else FontWeight.Medium,
                color = fg,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
