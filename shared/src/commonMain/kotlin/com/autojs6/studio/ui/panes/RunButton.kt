package com.autojs6.studio.ui.panes

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.animation.core.animateFloat
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.autojs6.studio.ui.Palette
import com.autojs6.studio.ui.StudioState
import com.autojs6.studio.ui.run
import com.autojs6.studio.ui.stopRun

/**
 * 「运行 / 停止」主按钮。
 *
 * 从顶栏搬进**运行页**：顶栏已取消，运行时它生效的地方是运行页（日志就在下面），
 * 放在这里点完就能直接看到结果，不再需要"跑到顶栏点，再切回来看日志"。
 * F5 / Shift+F5 快捷键保留，画布上改完仍可一键跑。
 */
@Composable
fun RunStopButton(state: StudioState, compact: Boolean = false, modifier: Modifier = Modifier) {
    val running = state.running
    val bg = if (running) Palette.err else Palette.accent
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(999.dp),
        color = bg,
        shadowElevation = if (running) 0.dp else 2.dp
    ) {
        Row(
            Modifier
                .height(34.dp)
                .clickable { if (running) state.stopRun() else state.run() }
                .padding(horizontal = if (compact) 12.dp else 15.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            if (running) {
                // 运行中呼吸点：真机执行中的直观信号
                val pulse = androidx.compose.animation.core.rememberInfiniteTransition(label = "run")
                val a by pulse.animateFloat(
                    0.35f, 1f,
                    androidx.compose.animation.core.infiniteRepeatable(
                        androidx.compose.animation.core.tween(800),
                        androidx.compose.animation.core.RepeatMode.Reverse
                    ),
                    label = "runDot"
                )
                Box(Modifier.size(7.dp).clip(CircleShape).background(Palette.onAccent.copy(alpha = a)))
            }
            Icon(
                imageVector = if (running) Icons.Filled.Close else Icons.Filled.PlayArrow,
                contentDescription = null,
                tint = Palette.onAccent,
                modifier = Modifier.size(16.dp)
            )
            Text(
                if (running) "停止" else "运行",
                fontSize = 12.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = Palette.onAccent
            )
        }
    }
}
