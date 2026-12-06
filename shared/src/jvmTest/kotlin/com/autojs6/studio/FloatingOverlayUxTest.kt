package com.autojs6.studio

import com.autojs6.studio.model.Templates
import com.autojs6.studio.ui.BeginnerCopy
import com.autojs6.studio.ui.TemplateCategory
import com.autojs6.studio.ui.TemplateFilter
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class FloatingOverlayUxTest {

    @Test
    fun `template filter all returns entire catalog`() {
        val all = TemplateFilter.filter(Templates.all, "", TemplateCategory.ALL)
        assertEquals(Templates.all.size, all.size)
        assertTrue(all.isNotEmpty())
    }

    @Test
    fun `template filter categories partition and match device flag`() {
        val simReady = TemplateFilter.filter(Templates.all, "", TemplateCategory.SIM_READY)
        assertTrue(simReady.isNotEmpty())
        assertTrue(simReady.all { !it.needsDevice })

        val basics = TemplateFilter.filter(Templates.all, "", TemplateCategory.BASICS)
        val jdTasks = TemplateFilter.filter(Templates.all, "", TemplateCategory.JD_TASKS)
        assertTrue(basics.isNotEmpty())
        assertTrue(jdTasks.isNotEmpty())
        assertTrue(basics.none { it.id.startsWith("jd") })
        assertTrue(jdTasks.all { it.id.startsWith("jd") })
        assertEquals(Templates.all.size, basics.size + jdTasks.size)
    }

    @Test
    fun `template filter matches title summary id case insensitively with trimming`() {
        val byTitle = TemplateFilter.filter(Templates.all, "  微信  ", TemplateCategory.ALL)
        assertTrue(byTitle.any { it.id == "hello" })

        val byId = TemplateFilter.filter(Templates.all, "OPENANDTAP", TemplateCategory.ALL)
        assertEquals(listOf("openAndTap"), byId.map { it.id })

        val combined = TemplateFilter.filter(Templates.all, "领券", TemplateCategory.SIM_READY)
        assertTrue(combined.isNotEmpty())
        assertTrue(combined.all { !it.needsDevice })

        val empty = TemplateFilter.filter(Templates.all, "不存在的关键词_xyz", TemplateCategory.ALL)
        assertTrue(empty.isEmpty())
    }

    @Test
    fun `beginner copy rewrites technical diagnostic titles without jargon`() {
        val technicalTitles = listOf(
            "主程序还是空的",
            "UI 操作前没有 auto.waitFor()",
            "控件定位值为空",
            "等待控件未设置超时",
            "sleep(0) 无实际等待",
            "单次等待超过 30 秒",
            "循环内有 3 秒以上等待",
            "循环上限过大",
            "容器积木是空的",
            "函数名为空",
            "未选择模块",
            "变量名为空",
            "网络请求没有异常保护",
            "模块名为空",
            "还没有测试用例",
            "运行抛出异常",
            "运行超时被自动停止"
        )
        val forbidden = listOf("auto.waitFor", "控件定位", "容器积木", "调用函数", "调试")

        technicalTitles.forEach { raw ->
            val friendly = BeginnerCopy.issueTitle(raw)
            assertTrue(friendly.isNotBlank(), "title rewrite should not be blank for: $raw")
            forbidden.forEach { jargon ->
                assertFalse(friendly.contains(jargon), "jargon '$jargon' should not appear in '$friendly'")
            }

            val hint = BeginnerCopy.issueHint(raw, "fallback")
            assertTrue(hint.isNotBlank(), "hint should not be blank for: $raw")
        }
    }

    @Test
    fun `beginner copy covers run status and log lines`() {
        assertEquals("还没开始", BeginnerCopy.runStatus("未运行"))
        assertEquals("正在跑…", BeginnerCopy.runStatus("运行中"))
        assertEquals("跑到一半出错了", BeginnerCopy.runStatus("异常"))
        assertEquals("在真机上跑完了", BeginnerCopy.runStatus("真机 · 完成"))
        assertEquals("真机没连上，先检查连接", BeginnerCopy.runStatus("真机不可用"))
        assertTrue(BeginnerCopy.runStatus("完成 · 模拟 12s").contains("12s"))

        val timeoutLog = BeginnerCopy.logLine("等待控件超时：text(\"确定\")")
        assertTrue(timeoutLog.contains("检查字是不是写错了"))
        val plainLog = BeginnerCopy.logLine("普通提示信息")
        assertEquals("普通提示信息", plainLog)
    }
}
