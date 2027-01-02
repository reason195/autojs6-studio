package com.autojs6.studio

import com.autojs6.studio.bridge.RunningScriptEntry
import com.autojs6.studio.catalog.BlockSearch
import com.autojs6.studio.catalog.Catalog
import com.autojs6.studio.catalog.CodeGen
import com.autojs6.studio.model.LenientProject
import com.autojs6.studio.model.MemoryProjectStorage
import com.autojs6.studio.model.Project
import com.autojs6.studio.model.ProjectStorage
import com.autojs6.studio.model.Samples
import com.autojs6.studio.model.Scope
import com.autojs6.studio.model.StudioModule
import com.autojs6.studio.model.newBlock
import com.autojs6.studio.platform.HeadlessPlatform
import com.autojs6.studio.platform.Platform
import com.autojs6.studio.store.ProjectLibrary
import com.autojs6.studio.store.ProjectRepo
import com.autojs6.studio.ui.AfterConnect
import com.autojs6.studio.ui.connectThen
import com.autojs6.studio.ui.resumeAfterConnect
import com.autojs6.studio.ui.MobileSheet
import com.autojs6.studio.ui.StudioState
import com.autojs6.studio.ui.canvas.CanvasNavigation
import com.autojs6.studio.ui.blockIdAtGeneratedLine
import com.autojs6.studio.ui.lineNumberOfBlockInGeneratedCode
import com.autojs6.studio.ui.mappedCodeLines
import com.autojs6.studio.ui.findRunId
import com.autojs6.studio.ui.exitStepFullscreen
import com.autojs6.studio.ui.openRecentProject
import com.autojs6.studio.ui.palette.PalettePreferences
import com.autojs6.studio.ui.startPractice
import com.autojs6.studio.ui.stepCatalogBlocksForPicker
import io.ktor.client.engine.cio.CIO
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class StudioUsabilityTest {
    private class Files : Platform by HeadlessPlatform {
        val files = mutableMapOf<String, String>()
        override fun readTextFile(path: String) = files[path]
        override fun writeTextFile(path: String, content: String): Boolean {
            files[path] = content
            return true
        }
    }

    private class Store : ProjectStorage by MemoryProjectStorage() {
        val slots = linkedMapOf<String, String>()
        override fun librarySlots() = slots.keys.toList()
        override fun libraryModifiedAt(slot: String) = slots.keys.indexOf(slot).toLong()
        override fun libraryRead(slot: String) = slots[slot]
        override fun libraryWrite(slot: String, json: String) { slots[slot] = json }
        override fun libraryDelete(slot: String) { slots.remove(slot) }
    }

    @Test fun searchesChineseAliasesAndOriginalNames() {
        for ((phrase, type) in listOf(
            "等一下" to "sleep", " 找按钮 " to "waitText", "如果有就点" to "clickIfExists",
            "往上滑" to "swipeUpList", "出错了再试" to "retry", "一直执行" to "whileGuard",
            "等加载完成" to "waitForStable", "SmaRtClick" to "smartClick", "输出日志" to "log"
        )) {
            assertTrue(BlockSearch.matches(Catalog.byType(type)!!, phrase), phrase)
        }
        assertTrue(stepCatalogBlocksForPicker("出错了再试").flatMap { it.second }.any { it.type == "retry" })
        assertFalse(BlockSearch.matches(Catalog.byType("sleep")!!, "找按钮"))
    }

    @Test fun paletteRestoresUniqueRecentAndFavoritesAndToleratesCorruption() {
        val platform = Files()
        val p = PalettePreferences(platform)
        p.toggle("sleep")
        p.toggle("log")
        p.toggle("sleep")
        Catalog.all().take(18).forEach { p.used(it.type) }
        p.used("sleep")
        p.used("log")
        p.used("sleep")
        p.used("unknown-type")
        val reloaded = PalettePreferences(platform)
        assertEquals(listOf("log"), reloaded.favorites)
        assertEquals(12, reloaded.recent.distinct().size)
        assertEquals(listOf("sleep", "log"), reloaded.recent.take(2))
        platform.files[platform.files.keys.single()] = "{broken"
        assertTrue(PalettePreferences(platform).recent.isEmpty())
    }

    @Test fun locateExpandsNestedModuleWithoutChangingScriptOrUnrelatedFolds() {
        val leaf = newBlock("toast")
        val inner = newBlock("if").copy(children = mapOf("else" to listOf(leaf)))
        val outer = newBlock("forRange").copy(children = mapOf("body" to listOf(inner)))
        val other = newBlock("if").copy(children = mapOf("body" to listOf(newBlock("sleep"))))
        val module = StudioModule("module", "测试", children = mapOf("body" to listOf(other, outer)))
        val repo = ProjectRepo(MemoryProjectStorage())
        repo.setProjectDirect(Project(modules = listOf(module)))
        val script = CodeGen.code(repo.current)
        val nav = CanvasNavigation()
        listOf(inner, outer, other).forEach { nav.toggle(repo, it) }
        assertTrue(nav.locate(repo, leaf.id))
        assertEquals(Scope.Module("module"), repo.currentScope)
        assertEquals(leaf.id, repo.selectedId)
        assertEquals(outer.id, nav.pending?.rootId)
        assertFalse(nav.isFolded(inner.id))
        assertFalse(nav.isFolded(outer.id))
        assertTrue(nav.isFolded(other.id))
        assertFalse(nav.locate(repo, "gone"))
        assertEquals(leaf.id, repo.selectedId)
        nav.toggle(repo, outer)
        assertEquals(outer.id, repo.selectedId)
        assertEquals(script, CodeGen.code(repo.current))
    }

    @Test fun nestedModuleErrorsMapToTheSameLineAsTheCodePreview() {
        val child = newBlock("toast").copy(id = "inner-tap")
        val outer = newBlock("if").copy(children = mapOf("body" to listOf(child)))
        val project = Project(modules = listOf(StudioModule("m", "嵌套", children = mapOf("body" to listOf(outer)))))
        val marked = CodeGen.code(project, markers = true)
        val clean = CodeGen.code(project).lines()
        val line = clean.indexOfFirst { it.trimStart().startsWith("toast(") } + 1
        assertTrue(line > 1)
        val preview = mappedCodeLines(project, marked).filterNot { it.isEmptyMarker }.toList()
        assertEquals(clean, preview.map { it.text })
        assertEquals(child.id, preview[line - 1].blockId)
        assertEquals(child.id, blockIdAtGeneratedLine(project, marked, line))
        assertEquals(outer.id, blockIdAtGeneratedLine(project, marked, line + 1))
        assertEquals(line, lineNumberOfBlockInGeneratedCode(project, child.id))
    }

    @Test fun recentProjectsPreferRecentWritesAndSkipDamagedFiles() {
        val store = Store()
        val repo = ProjectRepo(store)
        for (n in 1..5) store.slots["p_$n"] = LenientProject.encode(Project("item$n", createdAt = n.toLong()))
        store.slots["broken"] = "{"
        repo.setProjectDirect(Project("current", createdAt = 4))
        assertEquals(listOf("item5", "item3", "item2"), ProjectLibrary(store, repo).recent().map { it.name })
    }

    @Test fun practiceIsEditableOfflineAndOriginalCanBeReopened() = runBlocking(Dispatchers.Main) {
        val store = Store()
        val state = StudioState(Files(), store, CIO)
        try {
            state.repo.setProjectDirect(Project(name = "原工程", createdAt = 123))
            state.repo.addBlock("log")
            state.startPractice()
            assertEquals(listOf("toast", "sleep", "log"), state.repo.scopeList().map { it.type })
            assertEquals(state.repo.scopeList().first().id, state.repo.selectedId)
            assertFalse(state.running)
            assertTrue(CodeGen.code(Samples.practiceProject()).contains("sleep(1000)"))
            state.repo.addModule("练习模块")
            state.openRecentProject(store.slots.keys.single())
            assertEquals("原工程", state.repo.current.name)
            assertEquals(Scope.Root, state.repo.currentScope)
            assertEquals("log", state.repo.scopeList().single().type)
        } finally {
            state.dispose()
        }
    }

    @Test fun connectionReturnsOnceAndNeverExecutesAutomatically() = runBlocking(Dispatchers.Main) {
        val state = StudioState(Files(), Store(), CIO)
        try {
            state.connectThen(AfterConnect.STEPS)
            state.resumeAfterConnect()
            assertTrue(state.stepFullscreen)
            state.exitStepFullscreen()
            state.connectThen(AfterConnect.CANVAS)
            state.resumeAfterConnect()
            assertEquals(MobileSheet.CANVAS, state.mobileSheet)
            assertFalse(state.running)
            state.connectThen(AfterConnect.SAMPLES)
            state.mobileSheet = MobileSheet.CANVAS
            state.resumeAfterConnect()
            assertFalse(state.showTemplatePicker)
            assertNull(state.afterConnect)
            state.connectThen(AfterConnect.SAMPLES)
            state.resumeAfterConnect()
            assertTrue(state.showTemplatePicker)
        } finally {
            state.dispose()
        }
    }

    @Test fun stopOnlyUsesUniqueRunIdentityIncludingLargeScripts() {
        val current = RunningScriptEntry(20, name = "studio_123")
        val other = RunningScriptEntry(21, name = "studio_1234")
        val file = RunningScriptEntry(22, path = "/scripts/.studio_tmp/studio_123.js")
        assertEquals(20L, findRunId("studio_123", listOf(current, other)))
        assertEquals(22L, findRunId("studio_123", listOf(other, file)))
        assertNull(findRunId("studio_123", listOf(current, other, file)))
        assertNull(findRunId("studio_123", listOf(other)))
        assertNull(findRunId("", listOf(file)))
    }
}
