package com.autojs6.studio.platform

/**
 * 记住上次关闭时的窗口位置和大小（`~/.a6studio/a6studio.window.v1`，内容是 `x,y,width,height`）。
 *
 * 恢复前要校验：显示器拔掉、分辨率改小以后，上次的窗口可能整个落在屏幕外，照搬就会「程序在运行却找不到窗口」。
 */
object WindowPlacement {
    data class Rect(val x: Int, val y: Int, val width: Int, val height: Int)
    data class Area(val x: Int, val y: Int, val width: Int, val height: Int)

    const val MIN_WIDTH = 320
    const val MIN_HEIGHT = 240

    fun encode(r: Rect): String = "${r.x},${r.y},${r.width},${r.height}"

    fun parse(raw: String?): Rect? {
        val parts = raw?.trim()?.split(',')?.map { it.trim().toIntOrNull() } ?: return null
        if (parts.size != 4 || parts.any { it == null }) return null
        val r = Rect(parts[0]!!, parts[1]!!, parts[2]!!, parts[3]!!)
        return r.takeIf { it.width >= MIN_WIDTH && it.height >= MIN_HEIGHT }
    }

    /** 窗口至少要有一块 [MIN_WIDTH]×[MIN_HEIGHT] 的区域落在某块屏幕上，才算「看得见」。 */
    fun isVisibleOn(r: Rect, screens: List<Area>): Boolean = screens.any { s ->
        val left = maxOf(r.x, s.x)
        val top = maxOf(r.y, s.y)
        val right = minOf(r.x + r.width, s.x + s.width)
        val bottom = minOf(r.y + r.height, s.y + s.height)
        right - left >= MIN_WIDTH && bottom - top >= MIN_HEIGHT
    }
}
