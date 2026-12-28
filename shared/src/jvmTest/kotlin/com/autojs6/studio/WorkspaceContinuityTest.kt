package com.autojs6.studio

import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.use
import com.autojs6.studio.ai.AiGenMode
import com.autojs6.studio.ai.AiStepSpec
import com.autojs6.studio.ai.AiWorkflowPlan
import com.autojs6.studio.catalog.Catalog
import com.autojs6.studio.catalog.CodeGen
import com.autojs6.studio.model.*
import com.autojs6.studio.picker.Candidate
import com.autojs6.studio.picker.UiNode
import com.autojs6.studio.platform.HeadlessPlatform
import com.autojs6.studio.platform.Platform
import com.autojs6.studio.runtime.*
import com.autojs6.studio.step.NodeTapStep
import com.autojs6.studio.step.TemplateStep
import com.autojs6.studio.ui.*
import io.ktor.client.engine.cio.CIO
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonPrimitive
import kotlin.test.*

class WorkspaceContinuityTest {
    private class Files : Platform by HeadlessPlatform {
        val contents = mutableMapOf<String, String>()
        override fun readTextFile(path: String) = contents[path]
        override fun writeTextFile(path: String, content: String): Boolean {
            contents[path] = content
            return true
        }
    }

    private suspend fun withState(files: Files, project: Project, check: suspend StudioState.() -> Unit) {
        val state = StudioState(files, MemoryProjectStorage(), CIO)
        try {
            state.repo.setProjectDirect(project)
            state.check()
        } finally {
            state.dispose()
        }
    }

    @Test fun draftsRecoverBothStepTypesAndStayWithTheirProject() = runBlocking(Dispatchers.Main) {
        val files = Files()
        val project = Samples.practiceProject().copy(createdAt = 11)
        val steps = listOf(NodeTapStep("one", "text", "打开"),
            TemplateStep("two", "wait", "等待", listOf(newBlock("sleep"))))
        withState(files, project) {
            observeStepDrafts()
            stepEntries = steps
            stepTargetApp = "测试"
            stepTargetPkg = "example.test"
            stepWizardStage = 4
        }
        withState(files, project.copy(createdAt = 12)) {
            observeStepDrafts()
            assertTrue(stepEntries.isEmpty())
        }
        withState(files, project.copy(name = "renamed")) {
            observeStepDrafts()
            assertEquals(steps, stepEntries)
            assertEquals(4, stepWizardStage)
            assertEquals("example.test", stepTargetPkg)
            assertNull(stepScreenshotBase64)
            stepEntries = emptyList()
        }
        withState(files, project) {
            observeStepDrafts()
            assertTrue(stepEntries.isEmpty())
        }
    }

    @Test fun switchingProjectsNeverErasesNewlyRecordedSteps() = runBlocking(Dispatchers.Main) {
        val state = StudioState(Files(), MemoryProjectStorage(), CIO)
        try {
            state.init()
            val first = Samples.emptyProject().copy(createdAt = 31)
            val second = first.copy(createdAt = 32)
            state.repo.setProjectDirect(first)
            val one = NodeTapStep("first", "text", "打开")
            state.stepEntries = listOf(one)
            state.repo.setProjectDirect(second)
            assertTrue(state.stepEntries.isEmpty())
            val two = NodeTapStep("second", "text", "关闭")
            state.stepEntries = listOf(two)
            kotlinx.coroutines.yield()
            assertEquals(listOf(two), state.stepEntries)
            state.repo.setProjectDirect(first)
            assertEquals(listOf(one), state.stepEntries)
        } finally {
            state.dispose()
        }
    }

    @Test fun densityAndHiddenPanelsRoundTrip() = runBlocking(Dispatchers.Main) {
        val files = Files()
        val project = Samples.practiceProject()
        for (spacing in Spacing.entries) {
            val prefs = WorkspacePrefs(0f, 0f, spacing = spacing, toolbar = false)
            withState(files, project) { workspace = prefs }
            withState(files, project) {
                restoreUiState()
                assertEquals(prefs, workspace)
            }
        }
        assertEquals(0f, WorkspacePrefs().leftFor(900f))
        assertEquals(248f, WorkspacePrefs().leftFor(1280f))
    }

    @Test fun inspectorOpensADismissibleSheetOrThePropertiesPane() = runBlocking(Dispatchers.Main) {
        withState(Files(), Samples.practiceProject()) {
            val state = this
            val id = repo.scopeList().first().id
            repo.select(id)
            ImageComposeScene(
                width = 760, height = 900, density = Density(1f), coroutineContext = Dispatchers.Unconfined
            ) {
                StudioTheme { StudioApp(state) }
            }.use { scene ->
                scene.render(0).close()
                openInspector(isWideWorkspace(760.dp))
                for (tick in 1L..40L) scene.render(tick * 16_000_000).close()
                assertEquals(id, inspectingId)
                // 点真实遮罩，等待 Material3 完成退出动画。仅设置 inspectingId 而未绘制弹层时会失败。
                val outside = Offset(20f, 200f)
                scene.sendPointerEvent(PointerEventType.Press, outside)
                scene.sendPointerEvent(PointerEventType.Release, outside)
                for (tick in 41L..80L) scene.render(tick * 16_000_000).close()
                assertNull(inspectingId)
                assertEquals(id, repo.selectedId)
            }
            openInspector(isWideWorkspace(900.dp))
            assertEquals(Pane.PROPERTIES, pane)
            assertNull(inspectingId)
        }
    }

    @Test fun insertingInBranchesKeepsOrderAndRejectsChangedCanvas() = runBlocking(Dispatchers.Main) {
        withState(Files(), Samples.emptyProject()) {
            val branch = repo.addBlock("if")
            openInsert(branch.id, "else", 0)
            assertTrue(insertHere("waitText"))
            assertTrue(insertHere("clickNode"))
            assertEquals(listOf("waitText", "clickNode"), repo.containerList(branch.id, "else")!!.map { it.type })
            undo()
            assertFalse(insertHere("log"))
            assertEquals(1, repo.containerList(branch.id, "else")!!.size)
        }
    }

    @Test fun everyStarterAndWatchScriptParsesWithoutExecution() {
        for (starter in Starter.entries) {
            val project = starter.build("example.test", "开始", "内容", 3)
            TreeOps.walk(project.root.children.getValue("body")) { block ->
                val def = assertNotNull(Catalog.byType(block.type))
                assertTrue(block.params.keys.all { key -> def.params.any { it.key == key } }, block.type)
            }
            JsSyntaxTestHelper.assertParses(CodeGen.code(project), starter.name)
            JsSyntaxTestHelper.assertParses(CodeGen.code(project, trace = true, watch = true), starter.name)
        }
        val loop = Starter.CHECK.build("", "开始", "", 1)
        val variables = variablesOf(loop.root.children.getValue("body"))
        assertEquals(1, variables.single { it.name == "ok" }.references.size)
        assertEquals(2, CodeGen.code(loop, watch = true).split(RunTrace.VALUE_PREFIX).size - 1)
        assertFalse(RunTrace.VALUE_PREFIX in CodeGen.code(loop))
    }

    @Test fun selectorRepairNeedsUniqueVisibleCandidateAndKeepsCompass() {
        val nodes = listOf(UiNode(text = "立即领取"), UiNode(text = "领取", enabled = false),
            UiNode(text = "领取", visible = false), UiNode(text = "领取"))
        assertEquals(listOf(nodes.last(), nodes.first()), similarControls("领取", nodes))
        val candidate = Candidate("text", "领取", "文字", count = 2, compass = "p2")
        assertTrue(selectorPatch("clickNode", candidate).isEmpty())
        val unique = candidate.copy(count = 1)
        assertEquals("p2", selectorPatch("clickNode", unique)["compass"]?.asText())
        assertTrue(selectorPatch("rawJs", unique).isEmpty())
    }

    @Test fun aiRepairPrefillsOnlyAndRequiresUnchangedProjectBeforeSendingOrApplying() = runBlocking(Dispatchers.Main) {
        val original = Samples.practiceProject()
        withState(Files(), original) {
            runFailureText = "未找到控件"
            openAiFixCurrentProject()
            assertEquals(Pane.AI, pane)
            assertContains(aiWorkflowPrompt, "未找到控件")
            assertNull(aiWorkflowJob)
            assertNull(pendingAiWorkflowRequest)
            llmProvider = com.autojs6.studio.ai.LlmProviderId.GEMINI
            llmConfig = llmConfig.copy(geminiApiKey = "fake-test-only")
            assertTrue(mayUseCloudProvider())
            requestAiWorkflowGenerate()
            aiWorkflowJob?.join()
            assertNotNull(pendingAiWorkflowPreview)
            repo.addBlock("log")
            confirmAiWorkflowCloudSend()
            assertNull(pendingAiWorkflowRequest)
            assertContains(aiWorkflowStatus, "工程已变化")
            val updated = repo.current
            aiWorkflowPlan = AiWorkflowPlan("test", "repair", listOf(AiStepSpec("autoWait"),
                AiStepSpec("toast", params = mapOf("text" to JsonPrimitive("corrected")))))
            applyAiWorkflowPlan(AiGenMode.FIX_CURRENT)
            assertSame(updated, repo.current)
            aiWorkflowPlanBaseline = LenientProject.encode(updated)
            applyAiWorkflowPlan(AiGenMode.FIX_CURRENT)
            assertNull(aiWorkflowPlan)
            assertEquals(Pane.RUN, pane)
            assertFalse(running)
            assertContains(CodeGen.code(repo.current), "corrected")
            undo()
            assertEquals(updated.root, repo.current.root)
        }
    }

    @Test fun oldSnapshotsStillRestoreButAreNotFullSuccess() {
        val files = Files()
        files.contents[ProjectVersionStore.PATH] =
            """{"projects":{"key":[{"at":11,"label":"运行成功","projectJson":"{}"}]}}"""
        val loaded = ProjectVersionStore(files).load()
        assertNull(loaded.latestSuccess("key"))
        assertEquals("legacy", loaded.getValue("key").single().status)
    }
}
