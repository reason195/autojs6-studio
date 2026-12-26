package com.autojs6.studio

import com.autojs6.studio.model.MemoryProjectStorage
import com.autojs6.studio.platform.Platform
import com.autojs6.studio.ui.LatestRelease
import com.autojs6.studio.ui.StudioState
import com.autojs6.studio.ui.appendDevice
import com.autojs6.studio.ui.applyUpdateResult
import com.autojs6.studio.ui.buildDiagnostics
import com.autojs6.studio.ui.compareVersions
import com.autojs6.studio.ui.menuHint
import com.autojs6.studio.ui.parseLatestRelease
import com.autojs6.studio.ui.updateBridgeToken
import io.ktor.client.engine.cio.CIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 让已有功能更容易被找到：菜单快捷键按平台显示、检查更新、复制诊断信息。 */
class DiscoverabilityTest {

    @Test
    fun `menu hints drop keyboard shortcuts only on platforms without a keyboard`() {
        assertEquals("快捷键 Ctrl+S", menuHint("快捷键 Ctrl+S", hasKeyboard = true))
        assertEquals("", menuHint("快捷键 Ctrl+S", hasKeyboard = false))

        assertEquals("生成 AutoJs6 脚本", menuHint("生成 AutoJs6 脚本（Ctrl+E）", hasKeyboard = false))
        assertEquals("逐条核验真机控件定位", menuHint("逐条核验真机控件定位（F8）", hasKeyboard = false))
        assertEquals(
            "按执行顺序看整棵树，点一行跳到那一块",
            menuHint("按执行顺序看整棵树，点一行跳到那一块（F6）", hasKeyboard = false)
        )

        // 与快捷键无关的括号说明和普通副标题必须原样保留
        val plain = "切到目标 App 时浮窗遥控与记步"
        assertEquals(plain, menuHint(plain, hasKeyboard = false))
        val theme = "点击切换为「浅色」（跟随系统 → 浅色 → 暗色）"
        assertEquals(theme, menuHint(theme, hasKeyboard = false))
    }

    @Test
    fun `latest release is parsed and versions compared conservatively`() {
        val release = parseLatestRelease(
            """{"tag_name":"v1.3.0","html_url":"https://github.com/reason195/autojs6-studio/releases/tag/v1.3.0","body":"…"}"""
        )
        assertEquals("1.3.0", release.tag)
        assertEquals("https://github.com/reason195/autojs6-studio/releases/tag/v1.3.0", release.url)

        // 被限流时 GitHub 回的是 {"message": ...}，没有 tag_name：必须当成失败，而不是「已是最新」
        assertFailsWith<IllegalArgumentException> { parseLatestRelease("""{"message":"API rate limit exceeded"}""") }

        assertEquals(-1, compareVersions("1.2.0", "1.3.0"))
        assertEquals(-1, compareVersions("1.2.0", "v1.2.1"))
        assertEquals(0, compareVersions("1.2.0", "v1.2.0"))
        assertEquals(1, compareVersions("1.2.0", "1.1.9"))
        assertNull(compareVersions("dev", "1.3.0"), "开发运行时没有版本号，不能乱比")
        assertNull(compareVersions("1.2", "1.3.0"))
    }

    @Test
    fun `update result announces a newer release once and remembers where to open it`() {
        val state = StudioState(VersionPlatform("1.2.0"), MemoryProjectStorage(), CIO)
        try {
            state.applyUpdateResult(LatestRelease("1.3.0", "https://example.invalid/v1.3.0"), manual = true)
            assertTrue(state.updateNote.contains("有新版本 1.3.0"), state.updateNote)
            assertEquals("https://example.invalid/v1.3.0", state.updateReleaseUrl)

            state.applyUpdateResult(LatestRelease("1.3.0", "https://example.invalid/v1.3.0"), manual = true)
            assertTrue(state.updateNote.contains("有新版本"), "同一个新版本再次检查时仍应提示")

            state.updateReleaseUrl = ""
            state.applyUpdateResult(LatestRelease("1.2.0", "u"), manual = true)
            assertTrue(state.updateNote.contains("已是最新"), state.updateNote)

            val dev = StudioState(VersionPlatform("dev"), MemoryProjectStorage(), CIO)
            try {
                dev.applyUpdateResult(LatestRelease("1.3.0", "u"), manual = true)
                assertTrue(dev.updateNote.contains("无法比较"), dev.updateNote)
            } finally {
                dev.dispose()
            }
        } finally {
            state.dispose()
        }
    }

    @Test
    fun `diagnostics bundle explains the setup and never leaks tokens`() {
        val platform = VersionPlatform("1.2.0")
        val state = StudioState(platform, MemoryProjectStorage(), CIO)
        try {
            state.init()
            val secret = "tok-secret-0123456789"
            state.updateBridgeToken(secret)
            // 日志里混进令牌（例如用户自己 log 了请求头）也不能原样进剪贴板
            state.appendDevice("info", "Authorization: Bearer $secret")

            val text = state.buildDiagnostics()
            assertTrue(text.contains("AutoJs6 Studio 诊断信息"))
            assertTrue(text.contains("版本：1.2.0"), text)
            assertTrue(text.contains("最近设备日志"))
            assertFalse(text.contains(secret), "诊断信息里出现了令牌")
            assertTrue(text.contains("<已隐去令牌>"))
        } finally {
            state.dispose()
        }
    }

    private class VersionPlatform(override val appVersion: String) : Platform {
        override val name = "desktop"
        override val supportsFileDialogs = false
        override fun readTextFile(path: String): String? = null
        override fun writeTextFile(path: String, content: String): Boolean = true
        override suspend fun saveTextAs(suggestedName: String, content: String, mimeType: String): String? = suggestedName
        override suspend fun openTextFile(extensions: List<String>): Pair<String, String>? = null
        override fun copyToClipboard(text: String) { }
        override fun setWindowTitle(title: String) { }
    }
}
