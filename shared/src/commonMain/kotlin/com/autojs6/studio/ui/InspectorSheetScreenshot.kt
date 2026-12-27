package com.autojs6.studio.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.autojs6.studio.ui.panes.SmallButton

/**
 * ImageComposeScene 不能把桌面 ModalBottomSheet 的独立 Dialog 合成进主场景。
 * 截图模式用同一套 Inspector 内容画一个场景内抽屉，方便核对动画、遮罩和触控范围。
 */
@Composable
internal fun InspectorSheetForScreenshot(state: StudioState) {
    val id = state.inspectingId ?: return
    if (state.repo.selectedId != id) return
    val visible = remember { MutableTransitionState(false).apply { targetState = true } }
    Box(Modifier.fillMaxSize().zIndex(30f)) {
        Box(
            Modifier
                .fillMaxSize()
                .background(Palette.scrim)
                .clickable { state.inspectingId = null }
        )
        AnimatedVisibility(
            visibleState = visible,
            modifier = Modifier.align(Alignment.BottomCenter),
            enter = slideInVertically(tween(360)) { it } + fadeIn(tween(220))
        ) {
            Surface(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = 280.dp, max = 460.dp)
                    .shadow(8.dp, RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp)),
                shape = RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp),
                color = Palette.panel
            ) {
                Column(Modifier.fillMaxSize()) {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("编辑属性", color = Palette.text, modifier = Modifier.weight(1f))
                        SmallButton("完成", primary = true) { state.inspectingId = null }
                    }
                    Box(Modifier.fillMaxWidth().weight(1f).imePadding()) { Inspector(state) }
                }
            }
        }
    }
}
