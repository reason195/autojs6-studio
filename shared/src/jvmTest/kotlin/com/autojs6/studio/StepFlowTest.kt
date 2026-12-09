package com.autojs6.studio

import com.autojs6.studio.ui.*

import com.autojs6.studio.catalog.Catalog
import com.autojs6.studio.model.ParamValue
import com.autojs6.studio.step.NodeTapStep
import com.autojs6.studio.step.StepTemplates
import com.autojs6.studio.step.StepTemplates.menu
import com.autojs6.studio.ui.StudioState
import io.ktor.client.engine.cio.CIO
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * 交互式单步识别-生成：生成脚本的积木结构回归测试。
 *
 * 覆盖：
 *  1) NodeTapStep.toBlocks —— 一个「点按钮」步骤展开为 kitWaitFor + kitClick（都带按文本匹配）；
 *  2) 四个模板动作都能生成非空且目录内已知的积木（等待 / 关弹窗 / 等倒计时 / 检测跳转拉回）；
 *  3) stepperGenerateAndClose —— 有目标 App 时攒齐的步骤拼成一条完整脚本骨架
 *     （autoWait → kitBoot → kitLaunch → kitGuard → 步骤 → kitFinish），并清空已录状态；
 *  4) 没有目标 App 就点「生成」必须被拦下，而不是用默认包名生成错误的脚本。
 */
class StepFlowTest {

    private val platform = TestPlatform()
    private val storage = com.autojs6.studio.model.MemoryProjectStorage()

    private fun state(): StudioState {
        val s = StudioState(platform, storage, CIO)
        s.init()
        s.changeBeginnerMode(false)
        return s
    }

    /** 运行时反射写 private set 的步进状态，避免只为测试把生成逻辑改成可注入。 */
    private fun setPkg(s: StudioState, value: String) {
        callSetter(s, "setStepTargetPkg", value)
    }

    private fun setEntries(s: StudioState, value: List<com.autojs6.studio.step.StepEntry>) {
        callSetter(s, "setStepEntries", value)
    }

    private fun callSetter(s: StudioState, methodName: String, value: Any) {
        // Kotlin 会给 internal setter 加 `$模块名` 后缀做名称修饰；这里同时接受未修饰与修饰后的名字，
        // 才能在 StudioState 拆分为多个文件（setter 变为 internal）后仍通过反射写入。
        val m = StudioState::class.java.declaredMethods.firstOrNull { m ->
            (m.name == methodName || m.name.startsWith("$methodName$")) &&
                m.parameterCount == 1 && m.parameterTypes[0].isAssignableFrom(value.javaClass)
        } ?: throw NoSuchMethodException("$methodName(${value.javaClass}) 不存在")
        m.isAccessible = true
        m.invoke(s, value)
    }

    // ---- 步骤 → 积木 ----------------------------------------------------------

    @Test
    fun nodeTapStepExpandsToWaitPlusClick() {
        val step = NodeTapStep(id = "s1", by = "text", value = "立即领取")
        val blocks = step.toBlocks()
        assertEquals(2, blocks.size)
        assertEquals("kitWaitFor", blocks[0].type)
        assertEquals(ParamValue.Text("立即领取"), blocks[0].params["value"], "等待必须按识别到的同一段文字匹配")
        assertEquals("kitClick", blocks[1].type)
        assertEquals(ParamValue.Text("立即领取"), blocks[1].params["value"])
    }

    @Test
    fun allTemplateActionsProduceBlocks() {
        val ids = listOf("wait", "closeDialogs", "waitCountdown", "ensureForeground")
        assertEquals(ids, menu.map { it.id }, "模板动作表应保持四个基础动作")
        menu.forEach { def ->
            val blocks = def.build()
            assertTrue(blocks.isNotEmpty(), "模板 ${def.id} 必须生成至少一个积木")
            assertTrue(blocks.all { b -> Catalog.byType(b.type) != null }, "模板 ${def.id} 的积木必须是目录里的已知类型")
        }
    }

    @Test
    fun waitTemplateUsesRequestedSeconds() {
        val entry = StepTemplates.waitSeconds("w1", 5)
        val sleep = entry.blocks.first { it.type == "sleep" }
        assertEquals(ParamValue.Num(5000.0), sleep.params["ms"], "等待 N 秒应生成 sleep(N*1000)")
        assertTrue(entry.blocks.any { it.type == "log" }, "等待模板应先写一条日志")
    }

    // ---- 生成脚本 --------------------------------------------------------------

    @Test
    fun generateWithTargetAppBuildsFullKitSkeletonAndClears() {
        val s = state()
        try {
            setPkg(s, "com.jingdong.app.mall")
            setEntries(
                s,
                listOf(
                    NodeTapStep(id = "n1", by = "text", value = "签到"),
                    StepTemplates.closeDialogs("t1"),
                    StepTemplates.waitCountdown("t2")
                )
            )
            val originalProject = s.repo.current
            s.stepperGenerateAndClose()

            assertEquals("com.jingdong.app.mall", s.stepTargetPkg)
            assertEquals(originalProject, s.repo.current, "打开预览时当前工程不能变化")
            assertEquals(3, s.stepEntries.size, "预览阶段应保留已录步骤")
            assertTrue(s.stepPreviewOpen)
            assertTrue(s.stepPreviewCode.isNotBlank(), "预览应包含生成代码")
            assertTrue(s.stepPreviewSummary.contains("3 条"), "摘要应包含步骤数")

            s.stepperRequestReplaceCurrent()
            assertTrue(s.stepReplaceConfirmOpen, "替换当前工程必须二次确认")
            assertEquals(originalProject, s.repo.current, "确认前不能替换工程")
            s.stepperConfirmReplaceCurrent()
            assertEquals("com.jingdong.app.mall", s.stepTargetPkg)
            assertTrue(s.stepEntries.isNotEmpty(), "C1：确认替换后应保留步骤草稿与锚点记忆")
            assertTrue(s.stepCandidates.isEmpty(), "确认替换后应清空候选按钮")
            assertTrue("已替换当前工程" in s.stepStatus, "应给出生成成功提示：${s.stepStatus}")

            val body = s.repo.current.root.children["body"].orEmpty()
            val types = body.map { it.type }
            assertEquals("autoWait", types[0])
            assertEquals("kitBoot", types[1])
            assertEquals("kitLaunch", types[2])
            assertEquals("kitGuard", types[3])
            // 步骤顺序：签到 → 关弹窗 → 等倒计时 → finish
            assertEquals("kitWaitFor", types[4])
            assertEquals("kitClick", types[5])
            assertEquals("kitGuard", types[6])
            assertEquals("kitWaitCountdown", types[7])
            assertEquals("kitFinish", types.last())

            val boot = body.first { it.type == "kitBoot" }
            assertEquals(ParamValue.Text("com.jingdong.app.mall"), boot.params["pkg"])
            assertEquals(
                ParamValue.Text("交互 · com.jingdong.app.mall"),
                boot.params["name"],
                "kitBoot 名称应带交互前缀并落到识别到的 App"
            )
        } finally {
            s.dispose()
        }
    }

    @Test
    fun generateWithoutTargetAppIsBlocked() {
        val s = state()
        try {
            // 只插模板，从不点「识别当前页」→ stepTargetPkg 为空
            setEntries(s, listOf(StepTemplates.closeDialogs("t1")))
            s.stepperGenerateAndClose()

            assertTrue(s.stepEntries.size == 1, "应保留已录步骤")
            assertTrue("先识别一次目标 App" in s.stepStatus, "应引导先识别目标 App：${s.stepStatus}")
            val hasKit = s.repo.current.root.children["body"].orEmpty().any { it.type == "kitBoot" }
            assertTrue(!hasKit, "没识别目标 App 时不得写出 kitBoot")
        } finally {
            s.dispose()
        }
    }

    @Test
    fun wizardNavigationSupportsPreviousNextSkipAndBounds() {
        val s = state()
        try {
            s.stepperGoToStage(2)
            s.stepperPreviousStage()
            assertEquals(1, s.stepWizardStage)
            s.stepperSkipOptionalStage()
            assertEquals(2, s.stepWizardStage)
            s.stepperGoToStage(99)
            assertEquals(4, s.stepWizardStage)
            s.stepperSkipOptionalStage()
            assertEquals(4, s.stepWizardStage, "审查生成阶段不能跳过")
            s.stepperGoToStage(-1)
            assertEquals(0, s.stepWizardStage)
        } finally {
            s.dispose()
        }
    }

    @Test
    fun desktopGuideEntryEntersFullscreenAndExitFallsBackToConnect() {
        val s = state()
        try {
            // 未连接时首页入口先落到连接页，不进入全屏。
            s.openDeviceGuide()
            assertEquals("connect", s.deviceTab)
            assertFalse(s.stepFullscreen)

            // 桌面端（非 android）进入分步搭建仍是沉浸式全屏页。
            s.enterStepFullscreen()
            assertTrue(s.stepFullscreen)
            assertEquals("guide", s.deviceTab)
            assertEquals(Pane.DEVICE, s.pane)

            // 真机子页签已不再包含「分步搭建」：退出全屏要回落到连接页，而不是停在一个不存在的子标签。
            s.exitStepFullscreen()
            assertFalse(s.stepFullscreen)
            assertEquals("connect", s.deviceTab)
        } finally {
            s.dispose()
        }
    }

    @Test
    fun androidGuideEntryOpensIndependentStepTabNotFullscreen() {
        val s = StudioState(TestPlatform("android"), com.autojs6.studio.model.MemoryProjectStorage(), CIO)
        s.init()
        try {
            s.openStepBuilder()
            // 手机端分步搭建是底部导航的一级分栏：底栏保留，不再全屏盖住导航。
            assertEquals(MobileSheet.STEP, s.mobileSheet)
            assertFalse(s.stepFullscreen)
            assertEquals("guide", s.deviceTab)
            assertEquals(Pane.DEVICE, s.pane)
        } finally {
            s.dispose()
        }
    }

    @Test
    fun stepEntriesCanBeUndoneRemovedAndReordered() {
        val s = state()
        try {
            val first = StepTemplates.closeDialogs("first")
            val second = StepTemplates.waitCountdown("second")
            val third = StepTemplates.ensureForeground("third")
            setEntries(s, listOf(first, second, third))

            s.stepperMove(2, -1)
            assertEquals(listOf(first.id, third.id, second.id), s.stepEntries.map { it.id })
            s.stepperRemoveAt(1)
            assertEquals(listOf(first.id, second.id), s.stepEntries.map { it.id })
            s.stepperUndoLast()
            assertEquals(listOf(first.id), s.stepEntries.map { it.id })
            s.stepperUndoLast()
            assertTrue(s.stepEntries.isEmpty())
        } finally {
            s.dispose()
        }
    }

    @Test
    fun clearingStepsRequiresConfirmationAndCancelPreservesThem() {
        val s = state()
        try {
            val entry = StepTemplates.closeDialogs("first")
            setEntries(s, listOf(entry))

            s.stepperClear()
            assertTrue(s.stepDiscardConfirmOpen)
            assertEquals(listOf(entry), s.stepEntries)

            s.stepperCancelDiscard()
            assertFalse(s.stepDiscardConfirmOpen)
            assertEquals(listOf(entry), s.stepEntries)

            s.stepperClear()
            s.stepperConfirmDiscard()
            assertTrue(s.stepEntries.isEmpty())
        } finally {
            s.dispose()
        }
    }

    @Test
    fun choosingFirstTargetWithTemplateStepsRequiresDiscardConfirmation() {
        val s = state()
        try {
            val entry = StepTemplates.closeDialogs("template")
            setEntries(s, listOf(entry))

            s.stepperLaunchApp("com.new.app", "New app")

            assertTrue(s.stepDiscardConfirmOpen)
            assertEquals(listOf(entry), s.stepEntries)
            assertEquals("com.new.app", s.stepPendingAppPkg)
        } finally {
            s.dispose()
        }
    }

    @Test
    fun reselectingSameAppWithStepsAlsoRequiresDiscardConfirmation() {
        val s = state()
        try {
            setPkg(s, "com.same.app")
            val entry = StepTemplates.closeDialogs("first")
            setEntries(s, listOf(entry))

            // 同一个 App 再点一次也会清空步骤，必须先确认，不能静默丢弃。
            s.stepperLaunchApp("com.same.app", "Same app")

            assertTrue(s.stepDiscardConfirmOpen)
            assertTrue(s.stepDiscardConfirmForApp)
            assertEquals("com.same.app", s.stepPendingAppPkg)
            assertEquals(listOf(entry), s.stepEntries)

            s.stepperCancelDiscard()
            assertEquals(listOf(entry), s.stepEntries)
        } finally {
            s.dispose()
        }
    }

    @Test
    fun recognizedTargetMismatchDoesNotOverwriteSelectedApp() {
        val s = state()
        try {
            setPkg(s, "com.target.app")
            val apps = listOf(
                "com.target.app" to "目标 App",
                "com.android.systemui" to "系统界面"
            )

            assertFalse(s.applyRecognizedTarget("com.android.systemui", apps))
            assertEquals("com.target.app", s.stepTargetPkg, "前台不一致时不能覆盖用户已选目标")
            assertEquals("com.android.systemui", s.stepTargetMismatchPkg)
            assertTrue("检测到前台" in s.stepStatus, "应提示前台与目标不一致：${s.stepStatus}")

            assertTrue(s.applyRecognizedTarget("com.target.app", apps))
            assertEquals("com.target.app", s.stepTargetPkg)
            assertEquals("", s.stepTargetMismatchPkg, "确认一致后应清掉待确认提示")
        } finally {
            s.dispose()
        }
    }

    @Test
    fun successfulRecognitionAdvancesFromTargetStageOnly() {
        val s = state()
        try {
            assertEquals(0, s.stepWizardStage)
            s.stepperAdvanceAfterRecognition(false)
            assertEquals(0, s.stepWizardStage, "识别失败时不能前进")
            s.stepperAdvanceAfterRecognition(true)
            assertEquals(1, s.stepWizardStage, "识别成功后应自动进入「识别页面」")

            s.stepperGoToStage(3)
            s.stepperAdvanceAfterRecognition(true)
            assertEquals(3, s.stepWizardStage, "用户已手动跳到其他阶段时不应强行拉回")
        } finally {
            s.dispose()
        }
    }

    @Test
    fun generateFailureSetsVisibleErrorDialog() {
        val s = state()
        try {
            setEntries(s, listOf(StepTemplates.closeDialogs("t1")))
            s.stepperGenerateAndClose()

            assertTrue(s.stepErrorDialog.isNotBlank(), "生成失败必须给用户可见提示")
            assertTrue("先识别一次目标 App" in s.stepErrorDialog)
            s.stepperDismissError()
            assertEquals("", s.stepErrorDialog)
        } finally {
            s.dispose()
        }
    }

    @Test
    fun previewSeparatesFlowCodeFromRuntimeAndCopiesFullScript() {
        val s = state()
        try {
            setPkg(s, "com.example.target")
            setEntries(s, listOf(NodeTapStep(id = "n1", by = "text", value = "签到")))
            s.stepperGenerateAndClose()

            assertTrue(s.stepPreviewOpen)
            assertTrue(s.stepPreviewFlowCode.contains("签到"), "流程代码应包含用户步骤")
            assertTrue(s.stepPreviewRuntimeLines > 0, "使用 kit 的脚本应报告运行时库行数")
            assertTrue(s.stepPreviewRuntimeCode.isNotBlank())
            assertFalse(
                s.stepPreviewFlowCode.contains(s.stepPreviewRuntimeCode.take(120)),
                "流程代码里不应再内嵌运行时库"
            )
            assertTrue(
                s.stepPreviewCode.length > s.stepPreviewFlowCode.length,
                "完整脚本应比流程代码长（含运行时库）"
            )
            assertTrue(s.stepPreviewCode.contains(s.stepPreviewRuntimeCode))

            s.stepperCopyPreviewCode()
            assertEquals(s.stepPreviewCode, platform.clipboard, "复制按钮应复制完整脚本")
        } finally {
            s.dispose()
        }
    }

    @Test
    fun changingTargetAppRequiresDiscardConfirmation() {
        val s = state()
        try {
            setPkg(s, "com.old.app")
            val entry = StepTemplates.closeDialogs("first")
            setEntries(s, listOf(entry))

            s.stepperLaunchApp("com.new.app", "New app")

            assertTrue(s.stepDiscardConfirmOpen)
            assertTrue(s.stepDiscardConfirmForApp)
            assertEquals("com.new.app", s.stepPendingAppPkg)
            assertEquals(listOf(entry), s.stepEntries)

            s.stepperCancelDiscard()
            assertEquals("com.old.app", s.stepTargetPkg)
            assertEquals(listOf(entry), s.stepEntries)
        } finally {
            s.dispose()
        }
    }

    @Test
    fun defaultGenerationSavesNewJsWithoutReplacingCurrentProject() = runBlocking {
        val s = state()
        try {
            setPkg(s, "com.example.app")
            setEntries(s, listOf(StepTemplates.closeDialogs("one")))
            val originalProject = s.repo.current
            s.stepperGenerateAndClose()

            s.stepperSaveNewScript()
            delay(100)

            assertEquals(originalProject, s.repo.current, "保存新脚本不能替换当前工程")
            assertTrue(!platform.lastSavedText.isNullOrBlank(), "应导出生成的 JS 代码")
            assertTrue("已保存新脚本" in s.stepStatus)
            assertTrue(s.stepEntries.isNotEmpty(), "C1：成功保存后应保留步骤草稿与锚点记忆")
        } finally {
            s.dispose()
        }
    }

    @Test
    fun generateWithEmptyEntriesIsNoop() {
        val s = state()
        try {
            s.stepperGenerateAndClose()
            assertTrue("还没有任何步骤" in s.stepStatus)
            assertTrue(s.stepEntries.isEmpty())
        } finally {
            s.dispose()
        }
    }

    @Test
    fun enteringStepFullscreenResetsStaleReviewStageWhenEmpty() {
        val s = state()
        try {
            s.stepperGoToStage(4)
            s.stepperSkipOptionalStage()
            assertEquals(4, s.stepWizardStage)

            s.enterStepFullscreen()
            assertEquals(0, s.stepWizardStage, "无步骤时进入分步搭建必须归位到阶段 0，不能直跳第 5 步")
            assertFalse(s.stepStatus.startsWith("已跳过可选阶段"))
        } finally {
            s.dispose()
        }
    }

    @Test
    fun nodeTapStepInfersTargetAppAndBuildsLaunchBlocks() {
        val s = state()
        try {
            // 用户跳过「① 目标 App」直接录了带 pkg 的节点点击
            setEntries(
                s,
                listOf(
                    com.autojs6.studio.step.NodeTapStep(
                        id = "n1",
                        by = "text",
                        value = "立即签到",
                        pkg = "com.example.shop"
                    )
                )
            )
            val preview = s.stepperBuildPreviewProject()
            assertTrue(preview != null, "应根据节点包名自动补齐目标 App")
            assertEquals("com.example.shop", s.stepTargetPkg)
            val types = preview.root.children["body"].orEmpty().map { it.type }
            assertTrue("kitBoot" in types && "kitLaunch" in types, "生成的脚本必须补齐打开目标 App 积木：$types")
        } finally {
            s.dispose()
        }
    }

    @Test
    fun extractDeepLinksPrioritizesCustomSchemesAndDecodesQueryLinks() {
        val flows = kotlinx.serialization.json.buildJsonArray {
            add(kotlinx.serialization.json.buildJsonObject {
                put("url", kotlinx.serialization.json.JsonPrimitive("https://static.example.com/app.js"))
            })
            add(kotlinx.serialization.json.buildJsonObject {
                put("url", kotlinx.serialization.json.JsonPrimitive("https://m.example.com/active/signin.html"))
            })
            add(kotlinx.serialization.json.buildJsonObject {
                put(
                    "url",
                    kotlinx.serialization.json.JsonPrimitive(
                        "https://api.example.com/jump?target=openapp.jdmobile%3A%2F%2Fvirtual%3Fparams%3D123"
                    )
                )
            })
            add(kotlinx.serialization.json.buildJsonObject {
                put("location", kotlinx.serialization.json.JsonPrimitive("tbopen://m.taobao.com/tbopen/index.html"))
            })
        }
        val links = com.autojs6.studio.ui.extractDeepLinksFromFlows(flows)
        assertEquals(3, links.size, "应过滤静态资源并提取 2 条自定义 scheme + 1 条活动页：$links")
        assertTrue(com.autojs6.studio.ui.isCustomDeepLinkScheme(links[0]), "第一条应为自定义 scheme：${links[0]}")
        assertTrue(com.autojs6.studio.ui.isCustomDeepLinkScheme(links[1]), "第二条应为自定义 scheme：${links[1]}")
        assertEquals("https://m.example.com/active/signin.html", links[2])
    }

    @Test
    fun selectDeviceToolAutoFillsRecommendedDefaults() {
        val s = state()
        try {
            s.deviceToolNames = listOf("console_tail", "ocr_recognize")
            s.deviceToolSchemas = mapOf(
                "console_tail" to kotlinx.serialization.json.buildJsonObject {
                    put("properties", kotlinx.serialization.json.buildJsonObject {
                        put("lines", kotlinx.serialization.json.buildJsonObject {
                            put("type", kotlinx.serialization.json.JsonPrimitive("integer"))
                        })
                    })
                },
                "ocr_recognize" to kotlinx.serialization.json.buildJsonObject {
                    put("properties", kotlinx.serialization.json.buildJsonObject {
                        put("image", kotlinx.serialization.json.buildJsonObject {
                            put("type", kotlinx.serialization.json.JsonPrimitive("string"))
                        })
                    })
                }
            )

            s.selectDeviceTool("console_tail")
            assertEquals("30", s.deviceToolParamValues["lines"])

            s.selectDeviceTool("ocr_recognize")
            assertEquals("screen", s.deviceToolParamValues["image"])
        } finally {
            s.dispose()
        }
    }

    private class TestPlatform(override val name: String = "stepflow-test") : com.autojs6.studio.platform.Platform {
        override val supportsFileDialogs = false
        val files = mutableMapOf<String, String>()
        var lastSavedText: String? = null
        var clipboard: String? = null
        override fun readTextFile(path: String): String? = files[path]
        override fun writeTextFile(path: String, content: String): Boolean {
            files[path] = content
            return true
        }
        override suspend fun saveTextAs(suggestedName: String, content: String, mimeType: String): String? {
            lastSavedText = content
            return suggestedName
        }
        override suspend fun openTextFile(extensions: List<String>): Pair<String, String>? = null
        override fun copyToClipboard(text: String) { clipboard = text }
        override fun setWindowTitle(title: String) {}
    }
}