package com.autojs6.studio

import com.autojs6.studio.ai.AiWorkflowPlan
import com.autojs6.studio.model.ProjectStorage
import com.autojs6.studio.platform.HeadlessPlatform
import com.autojs6.studio.store.ProjectRepo
import com.autojs6.studio.ui.LibraryUi
import com.autojs6.studio.ui.StudioState
import com.autojs6.studio.ui.newLibraryProject
import com.autojs6.studio.ui.requestAiWorkflowGenerate
import com.autojs6.studio.ui.switchProject
import io.ktor.client.engine.cio.CIO
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Runnable
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlin.coroutines.CoroutineContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * 第三轮审查（2026-12-10）：切换/新建项目时，在途 AI 任务与绑定旧项目的待审内容必须一并作废。
 * 另含写盘移出主线程后的顺序保证（迟到的旧快照不覆盖新内容、dispose 同步落盘）。
 * 全部在 Dispatchers.Main 上执行：与 StudioState.scope 同一线程，请求、切换、断言之间协程体不会插队。
 */
class ThirdRoundFixesTest {

    /** 带内存项目库的存储；MemoryProjectStorage 的 library* 都是空实现，切换永远失败。 */
    private class LibStorage : ProjectStorage {
        var raw: String? = null
        val lib = linkedMapOf<String, String>()
        override fun loadRaw(): String? = raw
        var writes = 0
        var lastWriteOnEdt: Boolean? = null
        override fun saveRaw(json: String) {
            raw = json; writes++
            lastWriteOnEdt = javax.swing.SwingUtilities.isEventDispatchThread()
        }
        override fun librarySlots(): List<String> = lib.keys.toList()
        override fun libraryRead(slot: String): String? = lib[slot]
        override fun libraryWrite(slot: String, json: String) { lib[slot] = json }
        override fun libraryDelete(slot: String) { lib.remove(slot) }
    }

    private fun withState(storage: LibStorage = LibStorage(), block: suspend (StudioState) -> Unit) = runBlocking(Dispatchers.Main) {
        val state = StudioState(HeadlessPlatform, storage, CIO).also { it.init() }
        try { block(state) } finally { state.dispose() }
    }

    @Test
    fun aiWorkflowBusyIsSetBeforeLaunchAndDuplicateClickIsIgnored() = withState { s ->
        s.requestAiWorkflowGenerate("x")
        assertTrue(s.aiWorkflowBusy, "busy 必须在 launch 之前同步置位")
        val job = assertNotNull(s.aiWorkflowJob)
        s.requestAiWorkflowGenerate("y")
        assertSame(job, s.aiWorkflowJob, "连点第二下不得再起一个生成任务")
        job.cancel()
    }

    @Test
    fun newLibraryProjectCancelsInFlightAiWorkflowAndClearsPlan() = withState { s ->
        s.aiWorkflowPlan = AiWorkflowPlan("旧项目方案", "s", emptyList())
        s.requestAiWorkflowGenerate("x")
        val job = assertNotNull(s.aiWorkflowJob)

        s.newLibraryProject("新项目")

        assertTrue(job.isCancelled, "在途生成任务应被取消")
        assertNull(s.aiWorkflowJob)
        assertFalse(s.aiWorkflowBusy)
        assertNull(s.aiWorkflowPlan, "旧项目的方案不得留到新项目上")
        assertEquals(1, LibraryUi.entries.size, "原项目应已存入项目库")
    }

    @Test
    fun switchProjectClearsPendingCloudPreview() = withState { s ->
        s.newLibraryProject("B")
        val slot = LibraryUi.entries.single().slot
        s.pendingAiWorkflowPreview = "旧项目的脱敏载荷"
        s.aiLastFixErrorLog = "旧日志"
        s.requestAiWorkflowGenerate("x")
        val job = assertNotNull(s.aiWorkflowJob)

        s.switchProject(slot)

        assertTrue(job.isCancelled)
        assertFalse(s.aiWorkflowBusy)
        assertNull(s.pendingAiWorkflowPreview)
        assertNull(s.pendingAiWorkflowRequest)
        assertEquals("", s.aiLastFixErrorLog)
    }

    @Test
    fun failedSwitchLeavesInFlightWorkAlone() = withState { s ->
        s.requestAiWorkflowGenerate("x")
        val job = assertNotNull(s.aiWorkflowJob)

        s.switchProject("no_such_slot")

        assertFalse(job.isCancelled, "切换失败时项目没变，不该打断在途任务")
        assertTrue(s.aiWorkflowBusy)
        job.cancel()
    }

    @Test
    fun staleBackgroundSnapshotNeverOverwritesNewerSave() = runBlocking {
        // 手动调度器：后台写入排队不执行，直到我们放行——模拟「防抖写入还没轮到 IO 线程，用户已切项目/退出」。
        val queued = ArrayDeque<Runnable>()
        val manual = object : CoroutineDispatcher() {
            override fun dispatch(context: CoroutineContext, block: Runnable) { queued.addLast(block) }
        }
        val storage = LibStorage()
        val repo = ProjectRepo(storage).apply { deferSave = true }
        repo.setName("旧")
        val bg = async(start = CoroutineStart.UNDISPATCHED) { repo.saveInBackground(manual) }
        repo.setName("新")
        assertTrue(repo.save())

        while (queued.isNotEmpty()) queued.removeFirst().run()

        assertTrue(bg.await())
        assertEquals(1, storage.writes, "旧快照应被跳过")
        assertTrue(storage.raw!!.contains("\"name\":\"新\""), storage.raw)
    }

    @Test
    fun debouncedSaveWritesOffMainThread() {
        val storage = LibStorage()
        withState(storage) { s ->
            s.repo.setName("防抖")
            assertNotNull(s.saveJob).join()
            assertEquals(false, storage.lastWriteOnEdt, "防抖写盘不应占用 UI 线程")
            assertTrue(storage.raw!!.contains("防抖"))
        }
    }

    @Test
    fun disposeFlushesPendingDebouncedEdit() {
        val storage = LibStorage()
        withState(storage) { s ->
            s.repo.setName("未到期")
            assertNotNull(s.saveJob, "编辑后应只排了防抖保存")
        }
        assertTrue(storage.raw!!.contains("未到期"), "dispose 必须同步落盘未到期的防抖编辑")
    }
}
