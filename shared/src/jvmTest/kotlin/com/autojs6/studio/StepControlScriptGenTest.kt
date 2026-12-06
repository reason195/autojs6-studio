package com.autojs6.studio

import com.autojs6.studio.catalog.Catalog
import com.autojs6.studio.catalog.CodeGen
import com.autojs6.studio.model.MemoryProjectStorage
import com.autojs6.studio.platform.HeadlessPlatform
import com.autojs6.studio.runtime.RhinoRunEngine
import com.autojs6.studio.ui.STEP_ACTION_DEDUP_BLOCK_TYPES
import com.autojs6.studio.ui.STEP_ACTION_SCAFFOLD_BLOCK_TYPES
import com.autojs6.studio.ui.StudioState
import com.autojs6.studio.ui.buildControlKeyStep
import com.autojs6.studio.ui.buildControlScrollStep
import com.autojs6.studio.ui.buildControlSwitchAppStep
import com.autojs6.studio.ui.stepCatalogBlocksForPicker
import com.autojs6.studio.ui.stepperGenerateAndClose
import com.autojs6.studio.ui.stepperInsertWaitSeconds
import io.ktor.client.engine.cio.CIO
import org.mozilla.javascript.Context
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * 验证分步搭建「真机控制」浮窗中的动作（返回、主页、通知栏、最近任务、下滑、上滑、切换后台应用）
 * 都能准确记录为步骤、展开为目录合法积木，并生成无语法错误的 AutoJs6 脚本代码。
 */
class StepControlScriptGenTest {

    private fun newState(): StudioState {
        val s = StudioState(HeadlessPlatform, MemoryProjectStorage(), CIO, RhinoRunEngine)
        s.init()
        return s
    }

    private fun callSetter(s: StudioState, methodName: String, value: Any) {
        val m = StudioState::class.java.declaredMethods.firstOrNull { m ->
            (m.name == methodName || m.name.startsWith("$methodName$")) &&
                m.parameterCount == 1 && m.parameterTypes[0].isAssignableFrom(value.javaClass)
        } ?: throw NoSuchMethodException("$methodName(${value.javaClass}) 不存在")
        m.isAccessible = true
        m.invoke(s, value)
    }

    @Test
    fun deviceControlStepsGenerateExecutableAutoJsCode() {
        val steps = listOf(
            buildControlScrollStep(scrollDown = true, screenWidth = 1080, screenHeight = 2400),
            buildControlScrollStep(scrollDown = false, screenWidth = 1080, screenHeight = 2400),
            buildControlKeyStep("back"),
            buildControlKeyStep("home"),
            buildControlKeyStep("notifications"),
            buildControlKeyStep("recents"),
            buildControlSwitchAppStep("京东", "com.jingdong.app.mall"),
            buildControlSwitchAppStep("微信", "")
        )

        steps.forEach { entry ->
            val blocks = entry.toBlocks()
            assertTrue(blocks.isNotEmpty(), "${entry.label} 必须生成至少一个积木")
            blocks.forEach { b ->
                assertTrue(Catalog.byType(b.type) != null, "积木 ${b.type} 必须在 Catalog 目录中存在")
            }
        }

        val state = newState()
        try {
            callSetter(state, "setStepTargetPkg", "com.jingdong.app.mall")
            callSetter(state, "setStepTargetApp", "京东")
            callSetter(state, "setStepEntries", steps)
            state.stepperGenerateAndClose()

            val flowCode = state.stepPreviewFlowCode
            val fullCode = state.stepPreviewCode

            assertTrue(state.stepPreviewOpen, "生成预览应成功打开")
            assertTrue(flowCode.contains("\$kit.swipe([0.5, 0.78, 0.5, 0.28], 420);"), "应包含护栏页面下滑代码:\n$flowCode")
            assertTrue(flowCode.contains("\$kit.swipePx(540, 768, 540, 1728, 320);"), "应包含护栏页面上滑代码:\n$flowCode")
            assertTrue(flowCode.contains("\$kit.back({ dismissLeave: true });"), "应包含护栏按返回键代码:\n$flowCode")
            assertTrue(flowCode.contains("home();"), "应包含回到桌面代码:\n$flowCode")
            assertTrue(flowCode.contains("notifications();"), "应包含打开通知栏代码:\n$flowCode")
            assertTrue(flowCode.contains("recents();"), "应包含最近任务代码:\n$flowCode")
            assertTrue(flowCode.contains("""app.launchPackage("com.jingdong.app.mall");"""), "切换已识别包名应用应生成 launchPackage:\n$flowCode")

            // 用 Rhino 编译器校验生成的完整脚本（含运行时库）语法 100% 合法
            val cx = Context.enter()
            try {
                cx.languageVersion = Context.VERSION_ES6
                cx.compileString(fullCode, "step_control_gen.js", 1, null)
            } finally {
                Context.exit()
            }
            assertTrue(CodeGen.code(state.stepPreviewProject!!).isNotBlank())
        } finally {
            state.dispose()
        }
    }

    @Test
    fun stepCatalogPickerDeduplicatesQuickActionsAndScaffolds() {
        val allTypes = stepCatalogBlocksForPicker("").flatMap { it.second }.map { it.type }.toSet()
        STEP_ACTION_DEDUP_BLOCK_TYPES.forEach { dup ->
            assertFalse(dup in allTypes, "与快捷动作重复的积木 $dup 不应再出现在补充积木列表中")
        }
        STEP_ACTION_SCAFFOLD_BLOCK_TYPES.forEach { sc ->
            assertFalse(sc in allTypes, "脚手架/空壳积木 $sc 不应出现在分步补充积木列表中")
        }
        assertTrue("log" in allTypes && "toast" in allTypes && "ocrText" in allTypes && "saveScreen" in allTypes)

        val ocrHits = stepCatalogBlocksForPicker("OCR").flatMap { it.second }.map { it.type }
        assertTrue("ocrText" in ocrHits, "按关键词 OCR 应能命中 ocrText")
    }

    @Test
    fun stepperInsertWaitSecondsGeneratesSleepDirectly() {
        val state = newState()
        try {
            callSetter(state, "setStepTargetPkg", "com.jingdong.app.mall")
            callSetter(state, "setStepTargetApp", "京东")
            state.stepperInsertWaitSeconds(5)
            assertEquals(1, state.stepEntries.size)
            assertEquals("等 5 秒", state.stepEntries[0].label)

            state.stepperGenerateAndClose()
            assertTrue(state.stepPreviewFlowCode.contains("sleep(5000);"), "快捷等待 5 秒应生成 sleep(5000);")
        } finally {
            state.dispose()
        }
    }

    @Test
    fun tapReturnButtonAfterBrowseTaskAutoUpgradesToKitWaitCountdown() {
        val state = newState()
        try {
            callSetter(state, "setStepTargetPkg", "com.jingdong.app.mall")
            callSetter(state, "setStepTargetApp", "京东")
            callSetter(
                state,
                "setStepEntries",
                listOf(
                    com.autojs6.studio.step.NodeTapStep(id = "s1", by = "text", value = "浏览页面10秒"),
                    com.autojs6.studio.step.NodeTapStep(id = "s2", by = "text", value = "点击立即返回")
                )
            )
            state.stepperGenerateAndClose()
            val flowCode = state.stepPreviewFlowCode
            assertTrue(flowCode.contains("\$kit.waitCountdown({ fallbackDwellMs: 10000, graceMs: 2000 })"), "点击立即返回应自动升级为 10s 倒计时等待:\n$flowCode")
            assertFalse(flowCode.contains("""value: "点击立即返回""""), "不应再生成无倒计时的死等点击立即返回:\n$flowCode")
        } finally {
            state.dispose()
        }
    }
}
