package com.autojs6.studio

import com.autojs6.studio.ui.StudioState
import com.autojs6.studio.ui.markFloatingBarRunning
import com.autojs6.studio.ui.setFloatingBar
import io.ktor.client.engine.cio.CIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * 悬浮控制条开关必须反映服务真实状态，而不是「启动请求发出去了」就显示开启。
 *
 * 回归点：Android 宿主只负责把启动请求交给系统；缺少悬浮窗权限、前台服务被系统
 * 拒绝、WindowManager 拒绝 addView 时服务会立即退出。旧实现收到回调就乐观置
 * `floatingBarOn = true`，导致 UI 显示「已开启」但实际没有悬浮条。
 */
class FloatingBarStateTest {

    private class LocalTestPlatform : com.autojs6.studio.platform.Platform {
        override val name = "floating-bar-test"
        override val supportsFileDialogs = false
        override fun readTextFile(path: String): String? = null
        override fun writeTextFile(path: String, content: String): Boolean = true
        override suspend fun saveTextAs(suggestedName: String, content: String, mimeType: String): String? = suggestedName
        override suspend fun openTextFile(extensions: List<String>): Pair<String, String>? = null
        override fun copyToClipboard(text: String) {}
        override fun setWindowTitle(title: String) {}
    }

    private fun state(): StudioState =
        StudioState(LocalTestPlatform(), com.autojs6.studio.model.MemoryProjectStorage(), CIO, com.autojs6.studio.runtime.RhinoRunEngine)
            .also { it.init() }

    @Test
    fun `没有宿主回调时明确提示平台不支持`() {
        val s = state()
        s.setFloatingBar(true)
        assertFalse(s.floatingBarOn)
        assertEquals("当前平台不支持悬浮控制条", s.floatingBarStatus)
    }

    @Test
    fun `开启请求成功不等于已开启 要等服务回报`() {
        val s = state()
        var requested: Boolean? = null
        s.onFloatingBarToggle = { requested = it }

        s.setFloatingBar(true)

        assertEquals(true, requested)
        // 关键断言：宿主接受请求后不能立刻显示开启。
        assertFalse(s.floatingBarOn)
        assertEquals("正在开启悬浮条…", s.floatingBarStatus)

        // 服务成功 addView 后回写真实状态。
        s.markFloatingBarRunning(true, "悬浮条已开启：切到别的 App 也能控制目标设备")
        assertTrue(s.floatingBarOn)
        assertTrue(s.floatingBarStatus.startsWith("悬浮条已开启"))
    }

    @Test
    fun `宿主同步抛错时保持关闭并给出原因`() {
        val s = state()
        s.onFloatingBarToggle = { throw IllegalStateException("需要「显示在其他应用上层」权限") }

        s.setFloatingBar(true)

        assertFalse(s.floatingBarOn)
        assertTrue(s.floatingBarStatus.contains("需要「显示在其他应用上层」权限"))
        assertTrue(s.floatingBarStatus.startsWith("悬浮条开启失败"))
    }

    @Test
    fun `服务异步失败时把开启状态回退为关闭`() {
        val s = state()
        s.onFloatingBarToggle = { }
        s.setFloatingBar(true)
        assertFalse(s.floatingBarOn)

        s.markFloatingBarRunning(false, "悬浮条开启失败：WindowManager 拒绝添加悬浮窗")

        assertFalse(s.floatingBarOn)
        assertTrue(s.floatingBarStatus.contains("WindowManager 拒绝"))
    }

    @Test
    fun `关闭成功后状态与提示一起更新`() {
        val s = state()
        s.onFloatingBarToggle = { }
        s.markFloatingBarRunning(true, "悬浮条已开启")

        s.setFloatingBar(false)

        assertFalse(s.floatingBarOn)
        assertEquals("悬浮条已关闭", s.floatingBarStatus)
    }

    @Test
    fun `关闭失败时不把仍在运行的悬浮条标成关闭`() {
        val s = state()
        s.markFloatingBarRunning(true, "悬浮条已开启")
        s.onFloatingBarToggle = { throw IllegalStateException("stopService 失败") }

        s.setFloatingBar(false)

        assertTrue(s.floatingBarOn)
        assertTrue(s.floatingBarStatus.startsWith("悬浮条关闭失败"))
    }
}
