package com.autojs6.studio.ui.panes

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.ui.text.style.TextOverflow
import com.autojs6.studio.ui.Pane
import com.autojs6.studio.ui.AfterConnect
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
import com.autojs6.studio.ui.connectThen
import com.autojs6.studio.ui.normUrl
import com.autojs6.studio.ui.run
import com.autojs6.studio.ui.stopPending
import com.autojs6.studio.ui.stopRun

internal fun StudioState.runTargetLabel(): String = when {
    bridgeUrl.isBlank() -> "尚未配置真机"
    deviceStatusLevel == "run" -> "正在连接真机…"
    else -> deviceInfo?.label
        ?: repo.current.bridge.devices.firstOrNull { normUrl(it.url) == normUrl(bridgeUrl) }
            ?.name?.trim()?.takeIf { it.isNotEmpty() }?.let { "$it（待确认）" }
        ?: "目标设备待确认"
}

/** 画布试跑保留编辑位置，点状态条查看日志。 */
@Composable
internal fun MobileRunBar(state: StudioState) {
    val needsSetup = !state.running && state.bridgeUrl.isBlank()
    val status = when {
        // 运行中直接报"第几块"，不用切到运行页也能看见进度
        state.running && state.runStepCount > 0 -> "正在执行第 ${state.runStepCount} 块"
        state.running -> "正在执行…"
        else -> state.runStatus
    }
    Row(
        Modifier.fillMaxWidth().background(Palette.panel).padding(horizontal = 12.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            Modifier.weight(1f).heightIn(min = 44.dp).clickable { state.showPane(Pane.RUN) },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Column(Modifier.weight(1f)) {
                Text(state.runTargetLabel(), color = Palette.text, fontWeight = FontWeight.SemiBold,
                    fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(status, color = when (state.runStatusLevel) {
                    "err" -> Palette.err
                    "ok" -> Palette.ok
                    "warn" -> Palette.warn
                    else -> Palette.textDim
                }, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Text("日志 ›", fontSize = 12.sp, color = Palette.accent)
        }
        if (needsSetup) {
            SmallButton("连接真机", primary = true) { state.connectThen(AfterConnect.CANVAS) }
        } else {
            RunStopButton(state, compact = true, onRun = { state.run(keepCanvas = true) })
        }
    }
}

@Composable
fun RunStopButton(
    state: StudioState,
    compact: Boolean = false,
    modifier: Modifier = Modifier,
    onRun: () -> Unit = { state.run() }
) {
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
                .height(44.dp)
                .clickable(enabled = !state.stopPending) { if (running) state.stopRun() else onRun() }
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
                if (state.stopPending) "停止中" else if (running) "停止" else "运行",
                fontSize = 12.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = Palette.onAccent
            )
        }
    }
}
