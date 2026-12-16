package com.autojs6.studio

import com.autojs6.studio.model.MemoryProjectStorage
import com.autojs6.studio.model.ParamValue
import com.autojs6.studio.model.Project
import com.autojs6.studio.model.Samples
import com.autojs6.studio.model.StudioModule
import com.autojs6.studio.model.Templates
import com.autojs6.studio.model.newBlock
import com.autojs6.studio.picker.NodeSelectorEngine
import com.autojs6.studio.platform.HeadlessPlatform
import com.autojs6.studio.step.NodeTapStep
import com.autojs6.studio.step.StepTemplates
import com.autojs6.studio.step.detectRepeatedBlockPatterns
import com.autojs6.studio.step.detectRepeatedStepPatterns
import com.autojs6.studio.step.projectToStepEntries
import com.autojs6.studio.ui.LayoutNode
import com.autojs6.studio.ui.StudioState
import com.autojs6.studio.ui.extractCanvasRepeatedToModule
import com.autojs6.studio.ui.openStepBlockPickerAfter
import com.autojs6.studio.ui.proposalsToSavedAnchorOptions
import com.autojs6.studio.ui.stepperExtractRepeatedToModule
import com.autojs6.studio.ui.stepperGenerateAndClose
import com.autojs6.studio.ui.stepperImportFromCurrentCanvas
import com.autojs6.studio.ui.stepperImportFromJsText
import com.autojs6.studio.ui.stepperImportFromTemplate
import com.autojs6.studio.ui.stepperInsertBlock
import com.autojs6.studio.ui.stepperInsertModule
import com.autojs6.studio.ui.stepperInsertQuickAction
import com.autojs6.studio.ui.stepperInsertWaitSeconds
import com.autojs6.studio.ui.stepperSelectStepAnchor
import com.autojs6.studio.ui.stepperShiftById
import com.autojs6.studio.ui.stepperUpdateNodeTapStep
import io.ktor.client.engine.cio.CIO
import org.mozilla.javascript.Context
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * 验证分步搭建核心增强能力：
 *  1. 记忆功能：选节点时记住全部候选锚点，选错后可在「⑤ 审查生成」页原地重选或手动微调；
 *  2. 四源导入：支持从画布、脚本（JS）、模板、示例一键导入到「分步搭建」编辑并无损再生成；
 *  3. 定点插入、稳定 ID 拖动换位、以及画布/审查页重复动作监测与一键生成模块。
 */
class StepAnchorMemoryAndImportTest {

    private fun newState(): StudioState {
        val s = StudioState(HeadlessPlatform, MemoryProjectStorage(), CIO)
        s.init()
        return s
    }

    private fun assertValidJsSyntax(code: String) {
        val cx = Context.enter()
        try {
            cx.languageVersion = Context.VERSION_ES6
            cx.compileString(code, "step_memory_import_test.js", 1, null)
        } finally {
            Context.exit()
        }
    }

    private fun node(
        depth: Int,
        className: String,
        text: String = "",
        desc: String = "",
        clickable: Boolean = false,
        left: Int,
        top: Int,
        right: Int,
        bottom: Int,
        parentIndex: Int = -1
    ) = LayoutNode(
        depth = depth,
        className = className,
        text = text,
        desc = desc,
        id = "",
        clickable = clickable,
        left = left,
        top = top,
        right = right,
        bottom = bottom,
        clickableAncestorSteps = if (clickable) 0 else -1,
        parentIndex = parentIndex
    )

    @Test
    fun `remembered anchor options allow switching anchor in review stage without losing history`() {
        val card = node(
            depth = 4,
            className = "android.widget.FrameLayout",
            clickable = true,
            left = 60, top = 400, right = 1020, bottom = 620,
            parentIndex = -1
        )
        val innerRow = node(
            depth = 5,
            className = "android.widget.LinearLayout",
            clickable = false,
            left = 80, top = 420, right = 1000, bottom = 600,
            parentIndex = 0
        )
        val wrongAnchor = node(
            depth = 6,
            className = "android.widget.TextView",
            text = "去完成",
            clickable = false,
            left = 780, top = 470, right = 960, bottom = 540,
            parentIndex = 1
        )
        val betterAnchor = node(
            depth = 6,
            className = "android.widget.TextView",
            text = "每日来京东特价(0/5)",
            clickable = false,
            left = 120, top = 450, right = 680, bottom = 520,
            parentIndex = 1
        )
        val otherCardBtn = node(
            depth = 6,
            className = "android.widget.TextView",
            text = "去完成",
            clickable = false,
            left = 780, top = 770, right = 960, bottom = 840,
            parentIndex = -1
        )
        val all = listOf(card, innerRow, wrongAnchor, betterAnchor, otherCardBtn)
        val proposals = NodeSelectorEngine.propose(card, all)
        val saved = proposalsToSavedAnchorOptions(proposals, card)
        assertTrue(saved.size >= 2, "应记住至少 2 个候选锚点，实际：${saved.map { it.value to it.compass }}")

        val state = newState()
        state.stepTargetPkg = "com.jingdong.app.mall"
        state.stepTargetApp = "京东"
        state.stepEntries = listOf(
            NodeTapStep(
                id = "step_1",
                by = "text",
                value = "去完成",
                pkg = "com.jingdong.app.mall",
                compass = "p2",
                anchorOptions = saved
            )
        )

        val preferred = saved.firstOrNull { it.value.contains("每日来京东特价") && it.compass.startsWith("k") }
            ?: saved.firstOrNull { it.value.contains("每日来京东特价") }
        assertNotNull(preferred, "记忆列表中应包含子锚点「每日来京东特价(0/5)」")

        state.stepperSelectStepAnchor(0, preferred)
        val updated = assertIs<NodeTapStep>(state.stepEntries.first())
        assertEquals(preferred.value, updated.value)
        assertEquals(preferred.compass, updated.compass)
        assertTrue(updated.anchorOptions.size >= saved.size, "切换锚点后不应丢失原记忆列表")

        state.stepperUpdateNodeTapStep(0, by = "desc", match = "eq", value = "每日来京东特价", compass = "k4")
        val manual = assertIs<NodeTapStep>(state.stepEntries.first())
        assertEquals("desc", manual.by)
        assertEquals("eq", manual.match)
        assertEquals("每日来京东特价", manual.value)
        assertEquals("k4", manual.compass)
        assertTrue(manual.label.contains("k4") && manual.label.contains("精确"))

        state.stepperGenerateAndClose()
        assertTrue(state.stepPreviewOpen)
        assertTrue(state.stepPreviewFlowCode.contains("""desc("每日来京东特价")"""), state.stepPreviewFlowCode)
        assertTrue(state.stepPreviewFlowCode.contains(""".compass("k4")"""), state.stepPreviewFlowCode)
        assertTrue(state.stepPreviewFlowCode.contains("smartClick("), state.stepPreviewFlowCode)
        assertValidJsSyntax(state.stepPreviewCode)
    }

    @Test
    fun `import from current canvas folds wait and click into reselectable tap steps`() {
        val state = newState()
        val canvasProject = Project(
            name = "画布签到流程",
            root = Project.rootBlock().copy(
                children = mapOf(
                    "body" to listOf(
                        newBlock("autoWait"),
                        newBlock(
                            "kitBoot",
                            mapOf(
                                "pkg" to ParamValue.Text("com.jingdong.app.mall"),
                                "name" to ParamValue.Text("京东签到")
                            )
                        ),
                        newBlock("kitLaunch"),
                        newBlock("kitGuard"),
                        newBlock(
                            "kitWaitFor",
                            mapOf(
                                "by" to ParamValue.Text("text"),
                                "match" to ParamValue.Text("contains"),
                                "value" to ParamValue.Text("天天签到")
                            )
                        ),
                        newBlock(
                            "kitClick",
                            mapOf(
                                "by" to ParamValue.Text("text"),
                                "match" to ParamValue.Text("contains"),
                                "value" to ParamValue.Text("天天签到"),
                                "compass" to ParamValue.Text("p2")
                            )
                        ),
                        newBlock("kitWaitCountdown", mapOf("minDwellSec" to ParamValue.Num(15.0), "graceSec" to ParamValue.Num(2.0))),
                        newBlock("kitFinish", mapOf("result" to ParamValue.Text("auto")))
                    )
                )
            )
        )
        state.repo.setProjectDirect(canvasProject)

        val count = state.stepperImportFromCurrentCanvas()
        assertEquals(2, count, "首尾脚手架应去重，kitWaitFor+kitClick 应折叠为 1 步，加上倒计时共 2 步")
        assertEquals(4, state.stepWizardStage, "导入后应自动进入阶段 5 审查生成页")
        assertEquals("com.jingdong.app.mall", state.stepTargetPkg)
        assertTrue(state.stepFullscreen, "导入后应直接打开分步搭建编辑")

        val tap = assertIs<NodeTapStep>(state.stepEntries[0])
        assertEquals("天天签到", tap.value)
        assertEquals("p2", tap.compass)
        assertTrue(tap.anchorOptions.any { it.compass.startsWith("k") }, "导入的点击步骤也应自动附带抗改版 k 备选方案")

        val kOpt = tap.anchorOptions.first { it.compass.startsWith("k") }
        state.stepperSelectStepAnchor(0, kOpt)
        state.stepperGenerateAndClose()
        assertTrue(state.stepPreviewOpen)
        assertTrue(state.stepPreviewFlowCode.contains(""".compass("${kOpt.compass}")"""), state.stepPreviewFlowCode)
        assertValidJsSyntax(state.stepPreviewCode)
    }

    @Test
    fun `import from templates into stepper works cleanly`() {
        val signTpl = Templates.all.first { it.id == "generalSignWithGuard" }
        val state1 = newState()
        val c1 = state1.stepperImportFromTemplate(signTpl)
        assertTrue(c1 > 0)
        assertTrue(state1.stepEntries.any { it is NodeTapStep })
        state1.stepperGenerateAndClose()
        assertTrue(state1.stepPreviewOpen)
        assertValidJsSyntax(state1.stepPreviewCode)

        val swipeTpl = Templates.all.first { it.id == "repeatSwipe" }
        val state2 = newState()
        val c2 = state2.stepperImportFromTemplate(swipeTpl)
        assertTrue(c2 > 0)
        state2.stepperGenerateAndClose()
        assertTrue(state2.stepPreviewOpen, "纯手势模板导入后无需强行绑定包名也能预览生成")
        assertValidJsSyntax(state2.stepPreviewCode)

        val jdTpl = Templates.all.first { it.id == "jdServiceKit" }
        val state3 = newState()
        val c3 = state3.stepperImportFromTemplate(jdTpl)
        assertTrue(c3 >= 3)
        assertEquals("com.jingdong.app.mall", state3.stepTargetPkg)
        state3.stepperGenerateAndClose()
        assertTrue(state3.stepPreviewOpen)
        assertValidJsSyntax(state3.stepPreviewCode)
        assertFalse(state3.stepPreviewCode.isBlank())
    }

    @Test
    fun `import from plain AutoJs6 JS script into stepper converts taps and regenerates valid JS`() {
        val js = """
            auto.waitFor();
            launchApp("淘宝");
            textContains("去完成").findOne(3000).click();
            sleep(2000);
            back();
        """.trimIndent()
        val state = newState()
        val count = state.stepperImportFromJsText(js, sourceName = "taobao_task", enterGuide = false)
        assertTrue(count >= 2, "JS 导入应拆出至少 2 个可编辑步骤，实际 $count")
        assertEquals("com.taobao.taobao", state.stepTargetPkg, "应从 launchApp(\"淘宝\") 自动推断包名")
        assertEquals("淘宝", state.stepTargetApp)

        val tapIndex = state.stepEntries.indexOfFirst { it is NodeTapStep }
        assertTrue(tapIndex >= 0, "JS 中的 textContains(\"去完成\").click() 应识别为可换锚点点击步骤")
        val tap = state.stepEntries[tapIndex] as NodeTapStep
        assertEquals("去完成", tap.value)

        val kOpt = tap.anchorOptions.first { it.compass.startsWith("k") }
        state.stepperSelectStepAnchor(tapIndex, kOpt)
        state.stepperGenerateAndClose()
        assertTrue(state.stepPreviewOpen)
        assertTrue(state.stepPreviewFlowCode.contains("去完成"))
        assertTrue(state.stepPreviewFlowCode.contains(""".compass("${kOpt.compass}")"""), state.stepPreviewFlowCode)
        assertValidJsSyntax(state.stepPreviewCode)
    }

    @Test
    fun `projectToStepEntries returns empty list for empty project`() {
        val bundle = projectToStepEntries(Samples.emptyProject("空工程"))
        assertTrue(bundle.entries.isEmpty())
        assertEquals("空工程", bundle.sourceName)
    }

    @Test
    fun `selected review step supports inserting action block and module right after it`() {
        val state = newState()
        val mod = StudioModule(
            id = "m_sign_helper",
            name = "签到子流程",
            children = mapOf("body" to listOf(newBlock("log", mapOf("text" to ParamValue.Text("执行子流程")))))
        )
        state.repo.setProjectDirect(Samples.emptyProject("模块插入测试").copy(modules = listOf(mod)))
        state.stepTargetPkg = "com.jingdong.app.mall"
        state.stepTargetApp = "京东"
        state.stepEntries = listOf(
            NodeTapStep(id = "s1", by = "text", value = "领券中心", pkg = "com.jingdong.app.mall"),
            NodeTapStep(id = "s2", by = "text", value = "天天签到", pkg = "com.jingdong.app.mall")
        )

        state.stepperInsertWaitSeconds(2, afterIndex = 0)
        assertEquals(3, state.stepEntries.size)
        assertEquals("等 2 秒", state.stepEntries[1].label)

        state.openStepBlockPickerAfter(0)
        state.stepperInsertBlock("pressBack")
        assertEquals(4, state.stepEntries.size)
        assertTrue(state.stepEntries[1].label.contains("积木"))
        assertEquals(null, state.stepInsertAfterIndex, "插入完毕应清空定点索引")

        state.stepperInsertQuickAction("closeDialogs", afterIndex = 1)
        assertEquals("检测弹窗并关闭", state.stepEntries[2].label)

        state.stepperInsertModule(mod.id, afterIndex = 0)
        assertEquals("模块：${mod.name}", state.stepEntries[1].label)

        state.stepperGenerateAndClose()
        assertTrue(state.stepPreviewOpen)
        assertFalse(state.stepPreviewFlowCode.contains("// 未选择模块"), "模块调用必须正确绑定模块 id")
        assertTrue(state.stepPreviewCode.contains("function "), "生成代码应包含被调用模块的函数定义")
        assertValidJsSyntax(state.stepPreviewCode)
    }

    @Test
    fun `drag shift by stable id reorders steps safely across boundaries`() {
        val state = newState()
        state.stepEntries = listOf(
            NodeTapStep(id = "a", by = "text", value = "第一步"),
            NodeTapStep(id = "b", by = "text", value = "第二步"),
            NodeTapStep(id = "c", by = "text", value = "第三步")
        )
        assertFalse(state.stepperShiftById("a", -1), "已在顶部不能继续上移")
        assertTrue(state.stepperShiftById("a", 1))
        assertTrue(state.stepperShiftById("a", 1))
        assertEquals(listOf("b", "c", "a"), state.stepEntries.map { it.id })
        assertFalse(state.stepperShiftById("a", 1), "已在底部不能继续下移")
    }

    @Test
    fun `repeated steps and repeated canvas blocks are detected and extracted into reusable module`() {
        val state = newState()
        state.stepTargetPkg = "com.jingdong.app.mall"
        state.stepTargetApp = "京东"
        state.stepEntries = listOf(
            NodeTapStep(id = "s0", by = "text", value = "领券中心", pkg = "com.jingdong.app.mall"),
            NodeTapStep(id = "s1", by = "text", value = "去完成", pkg = "com.jingdong.app.mall", compass = "k4"),
            StepTemplates.waitCountdown("s2"),
            NodeTapStep(id = "s3", by = "text", value = "去完成", pkg = "com.jingdong.app.mall", compass = "k4"),
            StepTemplates.waitCountdown("s4"),
            NodeTapStep(id = "s5", by = "text", value = "去完成", pkg = "com.jingdong.app.mall", compass = "k4"),
            StepTemplates.waitCountdown("s6")
        )
        val stepPatterns = detectRepeatedStepPatterns(state.stepEntries)
        assertTrue(stepPatterns.isNotEmpty(), "应监测到重复 3 次的「去完成 → 等倒计时归零」")
        val top = stepPatterns.first()
        assertEquals(2, top.length)
        assertEquals(3, top.occurrences.size)
        assertEquals(4, top.savedSteps)

        val beforeMods = state.repo.current.modules.size
        assertTrue(state.stepperExtractRepeatedToModule(top))
        assertEquals(4, state.stepEntries.size, "7 步精简为 1 条进入 + 3 条模块调用")
        assertEquals(beforeMods + 1, state.repo.current.modules.size)
        state.stepperGenerateAndClose()
        assertTrue(state.stepPreviewOpen)
        assertTrue(state.stepPreviewCode.contains("function "))
        assertValidJsSyntax(state.stepPreviewCode)

        val state2 = newState()
        val repeatedBody = listOf(
            newBlock("kitClick", mapOf("by" to ParamValue.Text("text"), "match" to ParamValue.Text("contains"), "value" to ParamValue.Text("去浏览"))),
            newBlock("sleep", mapOf("ms" to ParamValue.Num(2000.0))),
            newBlock("kitClick", mapOf("by" to ParamValue.Text("text"), "match" to ParamValue.Text("contains"), "value" to ParamValue.Text("去浏览"))),
            newBlock("sleep", mapOf("ms" to ParamValue.Num(2000.0))),
            newBlock("pressBack")
        )
        state2.repo.setProjectDirect(
            Project(
                name = "画布重复测试",
                root = Project.rootBlock().copy(children = mapOf("body" to repeatedBody))
            )
        )
        val blockPatterns = detectRepeatedBlockPatterns(state2.repo.scopeList())
        assertTrue(blockPatterns.isNotEmpty(), "画布应监测到重复积木段")
        val bp = blockPatterns.first()
        assertEquals(2, bp.occurrences.size)
        assertTrue(state2.extractCanvasRepeatedToModule(bp))
        assertEquals(3, state2.repo.scopeList().size, "5 块积木应合并为 2 次 moduleCall + 1 次 pressBack")
        assertEquals(1, state2.repo.current.modules.size)

        assertNotNull(state2.repo.undo())
        assertEquals(5, state2.repo.scopeList().size)
        assertEquals(0, state2.repo.current.modules.size)
    }
}
