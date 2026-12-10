package com.autojs6.studio

import com.autojs6.studio.model.Templates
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
    fun `template filter categories partition basics and jd tasks cleanly`() {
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

        val combined = TemplateFilter.filter(Templates.all, "领券", TemplateCategory.JD_TASKS)
        assertTrue(combined.isNotEmpty())
        assertTrue(combined.all { it.id.startsWith("jd") })

        val empty = TemplateFilter.filter(Templates.all, "不存在的关键词_xyz", TemplateCategory.ALL)
        assertTrue(empty.isEmpty())
    }
}
