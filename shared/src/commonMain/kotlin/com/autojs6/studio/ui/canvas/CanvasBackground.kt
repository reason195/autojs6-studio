package com.autojs6.studio.ui.canvas

import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PointMode
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.unit.dp

/**
 * 画布点阵背景：在 `drawWithCache` 里按视口尺寸缓存所有点坐标，并用单次 `drawPoints` 批量提交，
 * 避免高分屏滚动时每帧循环执行近千次独立 `drawCircle`。
 */
internal fun Modifier.canvasDotGrid(enabled: Boolean, dotColor: Color): Modifier {
    if (!enabled) return this
    return drawWithCache {
        val step = 18.dp.toPx()
        val diameter = 2.dp.toPx()
        val cols = (size.width / step).toInt().coerceAtLeast(0)
        val rows = (size.height / step).toInt().coerceAtLeast(0)
        val points = ArrayList<Offset>(cols * rows)
        var x = step
        while (x < size.width) {
            var y = step
            while (y < size.height) {
                points += Offset(x, y)
                y += step
            }
            x += step
        }
        onDrawBehind {
            if (points.isNotEmpty()) {
                drawPoints(
                    points = points,
                    pointMode = PointMode.Points,
                    color = dotColor,
                    strokeWidth = diameter,
                    cap = StrokeCap.Round
                )
            }
        }
    }
}
