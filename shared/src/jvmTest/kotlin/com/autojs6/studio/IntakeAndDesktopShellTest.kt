package com.autojs6.studio

import com.autojs6.studio.importer.IncomingKind
import com.autojs6.studio.importer.classifyIncoming
import com.autojs6.studio.model.MemoryProjectStorage
import com.autojs6.studio.model.Samples
import com.autojs6.studio.platform.Platform
import com.autojs6.studio.platform.SingleInstance
import com.autojs6.studio.platform.WindowPlacement
import com.autojs6.studio.ui.StudioState
import com.autojs6.studio.ui.openIncoming
import io.ktor.client.engine.cio.CIO
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 从外面把文件递进来：内容判断、导入前保护当前项目；以及桌面壳的窗口记忆与单实例。 */
class IntakeAndDesktopShellTest {

    @Test
    fun `incoming content is classified by what it contains, not by its name alone`() {
        val project = com.autojs6.studio.model.LenientProject.encode(Samples.practiceProject())
        assertEquals(IncomingKind.PROJECT, classifyIncoming("我的脚本.a6proj.json", project))
        assertEquals(IncomingKind.PROJECT, classifyIncoming("随便叫什么.txt", project), "内容是工程就按工程，扩展名不作数")

        val mcpJson = """{"mcpServers":{"一加":{"url":"http://192.0.2.10:9637/mcp","headers":{"Authorization":"Bearer abc"}}}}"""
        assertEquals(IncomingKind.MCP_CONFIG, classifyIncoming("config.json", mcpJson))
        assertEquals(IncomingKind.MCP_CONFIG, classifyIncoming("分享的文本", "http://192.0.2.10:9637/mcp  5L0Fm0"))

        assertEquals(IncomingKind.SCRIPT, classifyIncoming("a.js", "auto.waitFor();"))
        assertEquals(IncomingKind.SCRIPT, classifyIncoming("a.json", "[1, 2, 3]"), "不是工程也不是配置的 json 仍按脚本试一下")

        assertEquals(IncomingKind.UNKNOWN, classifyIncoming("photo.png", ""))
        assertEquals(IncomingKind.UNKNOWN, classifyIncoming("notes.md", "just some text"))
    }

    @Test
    fun `opening a file from outside keeps the current project in the library`() {
        // MemoryProjectStorage 默认不记录项目库；这里补上记录，才能验证「先入库」真的发生了。
        val library = linkedMapOf<String, String>()
        val storage = object : com.autojs6.studio.model.ProjectStorage by MemoryProjectStorage() {
            override fun librarySlots() = library.keys.toList()
            override fun libraryRead(slot: String) = library[slot]
            override fun libraryWrite(slot: String, json: String) { library[slot] = json }
            override fun libraryDelete(slot: String) { library.remove(slot) }
        }
        val state = StudioState(ShellPlatform(), storage, CIO)
        try {
            state.init()
            val previous = Samples.practiceProject()
            state.repo.setProjectDirect(previous)

            state.openIncoming("新脚本.js", "auto.waitFor();\ntoast('hi');", "拖进来的文件")

            assertEquals("新脚本", state.repo.current.name, "应当换成导入的脚本")
            assertTrue(state.repo.current.root.children["body"].orEmpty().isNotEmpty())
            val stashed = storage.librarySlots().mapNotNull { storage.libraryRead(it) }
            assertTrue(stashed.any { it.contains(previous.name) }, "原来的项目要先存进项目库，拖错文件也不能丢")
        } finally {
            state.dispose()
        }
    }

    @Test
    fun `window placement is restored only while it is still on a screen`() {
        assertEquals(WindowPlacement.Rect(10, 20, 1280, 860), WindowPlacement.parse("10,20,1280,860"))
        assertEquals(WindowPlacement.Rect(10, 20, 1280, 860), WindowPlacement.parse(" 10 , 20 , 1280 , 860 \n"))
        assertNull(WindowPlacement.parse("10,20"))
        assertNull(WindowPlacement.parse("0,0,10,10"), "小到没法用的窗口不记")
        assertNull(WindowPlacement.parse(null))
        assertEquals("10,20,1280,860", WindowPlacement.encode(WindowPlacement.Rect(10, 20, 1280, 860)))

        val screens = listOf(WindowPlacement.Area(0, 0, 1920, 1080), WindowPlacement.Area(1920, 0, 1920, 1080))
        assertTrue(WindowPlacement.isVisibleOn(WindowPlacement.Rect(1600, 700, 400, 300), screens), "还剩一块够大的可见区域")
        assertTrue(WindowPlacement.isVisibleOn(WindowPlacement.Rect(2400, 100, 800, 600), screens), "落在第二块屏幕上")
        assertTrue(!WindowPlacement.isVisibleOn(WindowPlacement.Rect(1800, 1000, 400, 300), screens), "只剩一个角在屏幕里")
        assertTrue(!WindowPlacement.isVisibleOn(WindowPlacement.Rect(5000, 100, 400, 300), screens), "拔掉了那块显示器")
    }

    @Test
    fun `a second instance hands its files to the running one`() {
        val received = LinkedBlockingQueue<List<String>>()
        // 端口被别的程序（比如正开着的 Studio）占着时，这项验证没法做，直接跳过。
        val listener = SingleInstance.start { received.add(it) } ?: return
        try {
            val files = listOf("C:/tmp/a.js", "C:/tmp/b.a6proj.json")
            assertEquals(false, SingleInstance.handOverToRunningInstance(files), "已有实例在听：调用方应当退出")
            assertEquals(files, received.poll(5, TimeUnit.SECONDS))

            assertEquals(false, SingleInstance.handOverToRunningInstance(emptyList()), "没有文件也要把前一个窗口拉到前台")
            assertNotNull(received.poll(5, TimeUnit.SECONDS))
        } finally {
            listener.close()
        }
        // 已经没有实例在听：这一次应当由自己来启动
        assertTrue(SingleInstance.handOverToRunningInstance(listOf("x.js")))
    }

    private class ShellPlatform : Platform {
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
