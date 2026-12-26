package com.autojs6.studio

import com.autojs6.studio.model.Templates
import com.autojs6.studio.ui.TemplateCategory
import com.autojs6.studio.ui.TemplateFilter
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class FloatingOverlayUxTest {

    private val fixtureTemplates = listOf(
        com.autojs6.studio.model.Template("hello", "打个招呼", "打开微信并弹提示") { com.autojs6.studio.model.Samples.emptyProject("打招呼") },
        com.autojs6.studio.model.Template("openAndTap", "打开并点击", "打开应用点击按钮") { com.autojs6.studio.model.Samples.emptyProject("打开") },
        com.autojs6.studio.model.Template("jdChannelKit", "京东领券", "进入领券中心") { com.autojs6.studio.model.Samples.emptyProject("领券") },
    )

    @Test
    fun `template filter all returns entire catalog`() {
        val all = TemplateFilter.filter(fixtureTemplates, "", TemplateCategory.ALL)
        assertEquals(fixtureTemplates.size, all.size)
        assertTrue(all.isNotEmpty())
    }

    @Test
    fun `template filter categories partition basics and jd tasks cleanly`() {
        val basics = TemplateFilter.filter(fixtureTemplates, "", TemplateCategory.BASICS)
        val jdTasks = TemplateFilter.filter(fixtureTemplates, "", TemplateCategory.JD_TASKS)
        assertTrue(basics.isNotEmpty())
        assertTrue(jdTasks.isNotEmpty())
        assertTrue(basics.none { it.id.startsWith("jd") })
        assertTrue(jdTasks.all { it.id.startsWith("jd") })
        assertEquals(fixtureTemplates.size, basics.size + jdTasks.size)
    }

    @Test
    fun `template filter matches title summary id case insensitively with trimming`() {
        val byTitle = TemplateFilter.filter(fixtureTemplates, "  微信  ", TemplateCategory.ALL)
        assertTrue(byTitle.any { it.id == "hello" })

        val byId = TemplateFilter.filter(fixtureTemplates, "OPENANDTAP", TemplateCategory.ALL)
        assertEquals(listOf("openAndTap"), byId.map { it.id })

        val combined = TemplateFilter.filter(fixtureTemplates, "领券", TemplateCategory.JD_TASKS)
        assertTrue(combined.isNotEmpty())
        assertTrue(combined.all { it.id.startsWith("jd") })

        val empty = TemplateFilter.filter(fixtureTemplates, "不存在的关键词_xyz", TemplateCategory.ALL)
        assertTrue(empty.isEmpty())
    }
}
