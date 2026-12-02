package com.autojs6.studio

import com.autojs6.studio.step.NodeTapStep
import com.autojs6.studio.step.StepEntry
import com.autojs6.studio.step.StepTemplates
import com.autojs6.studio.step.stepperHint
import com.autojs6.studio.step.StepDraftDto
import com.autojs6.studio.step.StepEntryDto
import com.autojs6.studio.step.stepDraftJson
import com.autojs6.studio.step.toDtos
import com.autojs6.studio.step.toSteps
import com.autojs6.studio.step.locatorBy
import com.autojs6.studio.step.TemplateStep
import com.autojs6.studio.model.ParamValue
import com.autojs6.studio.step.totalBlockCount
import com.autojs6.studio.step.withEntryMoved
import com.autojs6.studio.step.withEntryRemoved
import com.autojs6.studio.step.withoutLast
import com.autojs6.studio.ui.*
import io.ktor.client.engine.cio.CIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * 「分步搭建」的步骤编辑回归：
 *  - 纯函数：删除 / 上移 / 下移 / 撤销最后一步 / 积木数统计，含边界（第一条不能再上移）；
 *  - 状态方法：删除后步骤数与提示、移动越界不改变顺序、清空必须经过二次确认、
 *    生成前弹窗要求先有目标 App（避免用默认包名生成错误脚本）。
 */
class StepEditTest {

    private fun entries(): List<StepEntry> = listOf(
        NodeTapStep(id = "a", by = "text", value = "签到"),
        StepTemplates.closeDialogs("b"),
        NodeTapStep(id = "c", by = "text", value = "领取"),
        StepTemplates.waitSeconds("d", 3)
    )

    // ---- 纯函数 ---------------------------------------------------------------

    @Test
    fun removeKeepsOrderAndIgnoresUnknownId() {
        val list = entries()
        assertEquals(listOf("a", "c", "d"), list.withEntryRemoved("b").map { it.id })
        assertEquals(list, list.withEntryRemoved("nope"))
    }

    @Test
    fun moveSwapsNeighboursAndClampsAtEdges() {
        val list = entries()
        assertEquals(listOf("b", "a", "c", "d"), list.withEntryMoved("a", 1).map { it.id })
        assertEquals(listOf("a", "b", "d", "c"), list.withEntryMoved("c", 1).map { it.id })
        // 边界：第一条上移、最后一条下移都原样返回（按钮可以一直点，不抛异常）
        assertEquals(list, list.withEntryMoved("a", -1))
        assertEquals(list, list.withEntryMoved("d", 1))
        assertEquals(list, list.withEntryMoved("nope", 1))
    }

    @Test
    fun undoLastDropsOnlyTheLastStep() {
        val list = entries()
        assertEquals(listOf("a", "b", "c"), list.withoutLast().map { it.id })
        assertEquals(emptyList<StepEntry>(), emptyList<StepEntry>().withoutLast())
    }

    @Test
    fun blockCountMatchesGeneratedBlocks() {
        val list = entries()
        val expected = list.sumOf { it.toBlocks().size }
        assertEquals(expected, list.totalBlockCount())
        // 两个节点点击各 2 个积木，关弹窗 1 个，等待 2 个
        assertEquals(7, list.totalBlockCount())
    }

    @Test
    fun ocrStepIsNormalisedToTextLocator() {
        // 积木只认 text/desc：OCR 候选必须归一，否则生成的脚本写进 "ocr" 定位方式会静默失败
        assertEquals("text", locatorBy("ocr"))
        assertEquals("text", locatorBy("text"))
        assertEquals("desc", locatorBy("desc"))

        val step = NodeTapStep(id = "o1", by = "ocr", value = "立即领取")
        val blocks = step.toBlocks()
        assertEquals(ParamValue.Text("text"), blocks[0].params["by"])
        assertEquals(ParamValue.Text("contains"), blocks[0].params["match"])
        assertEquals(ParamValue.Text("text"), blocks[1].params["by"])
        assertTrue("OCR" in step.label)
    }

    @Test
    fun hintPointsAtTheSingleNextAction() {
        // 忙 → 先等
        assertTrue("正在处理" in stepperHint(true, true, true, 5, 2))
        // 没连真机 → 去连接
        assertTrue("连接" in stepperHint(false, false, false, 0, 0))
        // 连上但没目标 App → 先识别
        assertTrue("识别当前页节点" in stepperHint(false, true, false, 0, 0))
        // 有目标但识别不到节点 → 说明原因并给 OCR 兜底
        assertTrue("OCR" in stepperHint(false, true, true, 0, 0))
        // 有候选没步骤 → 点一个开始
        assertTrue("第二步" in stepperHint(false, true, true, 6, 0))
        // 有步骤 → 可以生成
        assertTrue("生成脚本" in stepperHint(false, true, true, 6, 3))
        // 秒数弹窗开着 → 先填完
        assertTrue("秒数" in stepperHint(false, true, true, 6, 3, hasWaitDialog = true))
    }

    // ---- 草稿持久化 -----------------------------------------------------------

    @Test
    fun draftRoundTripKeepsStepsAndBlocks() {
        val dto = StepDraftDto(targetPkg = "com.demo", targetApp = "演示", entries = entries().toDtos())
        val raw = stepDraftJson.encodeToString(StepDraftDto.serializer(), dto)
        val back = stepDraftJson.decodeFromString(StepDraftDto.serializer(), raw)

        assertEquals("com.demo", back.targetPkg)
        val steps = back.entries.toSteps()
        assertEquals(listOf("a", "b", "c", "d"), steps.map { it.id })
        assertEquals(steps.map { it.label }, entries().map { it.label })
        // 等待步骤的积木参数（秒数）也要活着回来
        val wait = steps.last() as TemplateStep
        assertEquals(ParamValue.Num(3000.0), wait.blocks.first { it.type == "sleep" }.params["ms"])
    }

    @Test
    fun badDraftEntriesAreDropped() {
        val steps = listOf(
            StepEntryDto(kind = "node", id = "ok", by = "text", value = "签到"),
            StepEntryDto(kind = "node", id = "", by = "text", value = "没有 id"),
            StepEntryDto(kind = "node", id = "nov", by = "text", value = ""),
            StepEntryDto(kind = "tpl", id = "", label = "没有 id 的模板"),
            StepEntryDto(kind = "???", id = "x")
        ).toSteps()
        assertEquals(listOf("ok"), steps.map { it.id })
    }

    @Test
    fun draftSurvivesRestart() {
        val platform = TestPlatform()
        fun fresh(): StudioState {
            val st = StudioState(
                platform,
                com.autojs6.studio.model.MemoryProjectStorage(),
                CIO,
                com.autojs6.studio.runtime.RhinoRunEngine
            )
            st.init()
            st.changeBeginnerMode(false)
            return st
        }
        val first = fresh()
        try {
            set(first, "setStepTargetPkg", "com.demo")
            set(first, "setStepTargetApp", "演示")
            set(first, "setStepEntries", entries())
            first.persistStepDraft()
        } finally {
            first.dispose()
        }

        val second = fresh()
        try {
            assertEquals(4, second.stepEntries.size, "重启后应恢复草稿")
            assertEquals("com.demo", second.stepTargetPkg)
            assertTrue("已恢复" in second.stepStatus, second.stepStatus)
        } finally {
            second.dispose()
        }
    }

    @Test
    fun draftIsClearedAfterGenerate() {
        val platform = TestPlatform()
        fun fresh(): StudioState {
            val st = StudioState(
                platform,
                com.autojs6.studio.model.MemoryProjectStorage(),
                CIO,
                com.autojs6.studio.runtime.RhinoRunEngine
            )
            st.init()
            st.changeBeginnerMode(false)
            return st
        }
        val first = fresh()
        try {
            set(first, "setStepTargetPkg", "com.demo")
            set(first, "setStepEntries", entries())
            first.stepperGenerateAndClose()
        } finally {
            first.dispose()
        }
        val second = fresh()
        try {
            assertTrue(second.stepEntries.isEmpty(), "生成后草稿应清空，不能再恢复出旧步骤")
        } finally {
            second.dispose()
        }
    }

    // ---- 状态方法 -------------------------------------------------------------

    private class TestPlatform : com.autojs6.studio.platform.Platform {
        override val name = "step-edit-test"
        override val supportsFileDialogs = false
        val files = mutableMapOf<String, String>()
        override fun readTextFile(path: String): String? = files[path]
        override fun writeTextFile(path: String, content: String): Boolean {
            files[path] = content
            return true
        }
        override suspend fun saveTextAs(suggestedName: String, content: String, mimeType: String): String? = null
        override suspend fun openTextFile(extensions: List<String>): Pair<String, String>? = null
        override fun copyToClipboard(text: String) {}
        override fun setWindowTitle(title: String) {}
    }

    private fun state(): StudioState {
        val s = StudioState(
            TestPlatform(),
            com.autojs6.studio.model.MemoryProjectStorage(),
            CIO,
            com.autojs6.studio.runtime.RhinoRunEngine
        )
        s.init()
        s.changeBeginnerMode(false)
        return s
    }

    private fun set(s: StudioState, method: String, value: Any) {
        val m = StudioState::class.java.declaredMethods.firstOrNull {
            (it.name == method || it.name.startsWith("$method$")) &&
                it.parameterCount == 1 && it.parameterTypes[0].isAssignableFrom(value.javaClass)
        } ?: throw NoSuchMethodException("$method(${value.javaClass})")
        m.isAccessible = true
        m.invoke(s, value)
    }

    @Test
    fun removeEntryFromStateUpdatesListAndStatus() {
        val s = state()
        try {
            set(s, "setStepEntries", entries())
            s.stepperRemoveEntry("b")
            assertEquals(listOf("a", "c", "d"), s.stepEntries.map { it.id })
            assertTrue("已删除第 2 步" in s.stepStatus, s.stepStatus)
        } finally {
            s.dispose()
        }
    }

    @Test
    fun moveEntryAtEdgeKeepsListAndExplains() {
        val s = state()
        try {
            set(s, "setStepEntries", entries())
            s.stepperMoveEntry("a", -1)
            assertEquals(listOf("a", "b", "c", "d"), s.stepEntries.map { it.id })
            assertTrue("已经是第一步" in s.stepStatus, s.stepStatus)
            s.stepperMoveEntry("a", 1)
            assertEquals(listOf("b", "a", "c", "d"), s.stepEntries.map { it.id })
            assertTrue("移到第 2 步" in s.stepStatus, s.stepStatus)
        } finally {
            s.dispose()
        }
    }

    @Test
    fun undoLastFromState() {
        val s = state()
        try {
            set(s, "setStepEntries", entries())
            s.stepperUndoLast()
            assertEquals(listOf("a", "b", "c"), s.stepEntries.map { it.id })
            assertTrue("已撤销" in s.stepStatus, s.stepStatus)
        } finally {
            s.dispose()
        }
    }

    @Test
    fun clearNeedsExplicitConfirmation() {
        val s = state()
        try {
            set(s, "setStepEntries", entries())
            s.stepperRequestClear()
            assertTrue(s.stepClearConfirm, "点清空应先弹确认")
            assertEquals(4, s.stepEntries.size, "确认前不能删")

            s.stepperCancelClear()
            assertFalse(s.stepClearConfirm)
            assertEquals(4, s.stepEntries.size, "取消后步骤保留")

            s.stepperRequestClear()
            s.stepperConfirmClear()
            assertTrue(s.stepEntries.isEmpty(), "确认后才清空")
            assertFalse(s.stepClearConfirm)
        } finally {
            s.dispose()
        }
    }

    @Test
    fun generateDialogBlockedWithoutTargetApp() {
        val s = state()
        try {
            set(s, "setStepEntries", entries())
            s.stepperOpenGenerateDialog()
            assertFalse(s.stepGenerateDialogOpen, "没目标 App 时不该开确认弹窗")
            assertTrue("识别当前页节点" in s.stepStatus, s.stepStatus)
        } finally {
            s.dispose()
        }
    }

    @Test
    fun editWaitReplacesSecondsInPlace() {
        val s = state()
        try {
            set(s, "setStepEntries", entries())
            s.stepperEditWait("d")
            assertTrue(s.stepWaitDialogOpen, "点 ✎ 应打开秒数弹窗")
            assertEquals(3, s.stepWaitSeconds, "弹窗应带出这一步当前的秒数")

            s.confirmInsertWait(9)
            assertEquals(4, s.stepEntries.size, "编辑不能新增步骤")
            val d = s.stepEntries.first { it.id == "d" } as TemplateStep
            assertEquals(ParamValue.Num(9000.0), d.blocks.first { it.type == "sleep" }.params["ms"])
            assertEquals("等 9 秒", d.label)
            assertTrue("第 4 步" in s.stepStatus, s.stepStatus)
        } finally {
            s.dispose()
        }
    }

    @Test
    fun insertWaitWithoutEditAppends() {
        val s = state()
        try {
            set(s, "setStepEntries", entries())
            val before = s.stepEntries.size
            s.stepperInsertTemplate(StepTemplates.menu.first { it.id == "wait" })
            assertTrue(s.stepWaitDialogOpen)
            s.confirmInsertWait(5)
            assertEquals(before + 1, s.stepEntries.size, "普通插入应新增一步")
            assertEquals("等 5 秒", s.stepEntries.last().label)
        } finally {
            s.dispose()
        }
    }

    @Test
    fun generateDialogPrefillsScriptName() {
        val s = state()
        try {
            set(s, "setStepTargetPkg", "com.example.app")
            set(s, "setStepTargetApp", "示例 App")
            set(s, "setStepEntries", entries())
            s.stepperOpenGenerateDialog()
            assertTrue(s.stepGenerateDialogOpen)
            assertEquals("交互 · 示例 App", s.stepScriptName)
            s.stepperCloseGenerateDialog()
            assertFalse(s.stepGenerateDialogOpen)
        } finally {
            s.dispose()
        }
    }
}
