package com.autojs6.studio

import com.autojs6.studio.model.MemoryProjectStorage
import com.autojs6.studio.model.Samples
import com.autojs6.studio.model.newBlock
import com.autojs6.studio.runtime.DEVICE_LOG_CAP
import com.autojs6.studio.runtime.LogEntry
import com.autojs6.studio.runtime.appendCapped
import com.autojs6.studio.store.ProjectRepo
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/**
 * 第六轮审查（2026-12-10）：UI / 可访问性。
 * 日志上限与稳定 key、撤销/重做的禁用态可观察性、Lazy 列表 key、录制面板防重复点击。
 */
class SixthRoundFixesTest {

    // ---- 真机日志上限与稳定序号 ------------------------------------------------

    @Test
    fun appendCappedIncrementsSeqAndKeepsOrder() {
        var logs = emptyList<LogEntry>()
        logs = logs.appendCapped("info", "a")
        logs = logs.appendCapped("warn", "b")
        logs = logs.appendCapped("error", "c")
        assertEquals(listOf(1L, 2L, 3L), logs.map { it.seq })
        assertEquals(listOf("a", "b", "c"), logs.map { it.msg })
        assertEquals(listOf("info", "warn", "error"), logs.map { it.level })
    }

    @Test
    fun appendCappedDropsOldestWhenOverCap() {
        val cap = 50
        var logs = emptyList<LogEntry>()
        repeat(cap + 10) { i -> logs = logs.appendCapped("info", "m$i", cap = cap) }
        assertEquals(cap, logs.size, "超过 cap 后必须丢最旧的")
        // 序号必须继续递增，不能回绕：Lazy 列表用 seq 作 key，回绕会让两条日志拿到同一个 key。
        assertEquals((11L..60L).toList(), logs.map { it.seq })
        assertEquals("m10", logs.first().msg)
        assertEquals("m59", logs.last().msg)
    }

    @Test
    fun appendCappedSeqIsUniqueAcrossManyCalls() {
        // 默认 cap = DEVICE_LOG_CAP（2000），脚本每秒可能打几十行，长跑场景必须保证 seq 唯一。
        var logs = emptyList<LogEntry>()
        repeat(DEVICE_LOG_CAP + 500) { logs = logs.appendCapped("info", "x") }
        val seqs = logs.map { it.seq }
        assertEquals(seqs.size, seqs.toSet().size, "seq 不允许重复")
        assertEquals(logs.size, DEVICE_LOG_CAP)
        assertTrue(seqs.zipWithNext().all { (a, b) -> b == a + 1 }, "seq 必须单调递增")
    }

    @Test
    fun appendCappedOnEmptyListStartsAtOne() {
        val logs = emptyList<LogEntry>().appendCapped("info", "hello")
        assertEquals(1L, logs.single().seq)
        // seq = 0 留给外部构造的条目（运行记录、测试），追加产生的都从 1 开始。
        assertNotEquals(0L, logs.single().seq)
    }

    // ---- 撤销 / 重做：historyVersion 让 canUndo/canRedo 在快照里可观察 ------------

    @Test
    fun historyVersionBumpsOnSnapshotUndoRedoClear() {
        val repo = ProjectRepo(MemoryProjectStorage())
        val v0 = repo.historyVersion
        repo.snapshot("t1")
        val v1 = repo.historyVersion
        assertTrue(v1 > v0, "snapshot 后 historyVersion 必须递增")

        repo.undo()
        val v2 = repo.historyVersion
        assertTrue(v2 > v1, "undo 后必须递增")

        repo.redo()
        val v3 = repo.historyVersion
        assertTrue(v3 > v2, "redo 后必须递增")

        repo.clearHistory()
        assertTrue(repo.historyVersion > v3, "clearHistory 后必须递增")
    }

    @Test
    fun canUndoRedoReflectStackState() {
        val repo = ProjectRepo(MemoryProjectStorage())
        assertFalse(repo.canUndo())
        assertFalse(repo.canRedo())

        repo.snapshot("t1")
        assertTrue(repo.canUndo())
        assertFalse(repo.canRedo(), "新编辑会清空 redo 栈")

        repo.undo()
        assertFalse(repo.canUndo())
        assertTrue(repo.canRedo())

        repo.redo()
        assertTrue(repo.canUndo())
        assertFalse(repo.canRedo())

        repo.clearHistory()
        assertFalse(repo.canUndo())
        assertFalse(repo.canRedo())
    }

    @Test
    fun undoOnEmptyStackReturnsNullAndDoesNotBumpVersion() {
        val repo = ProjectRepo(MemoryProjectStorage())
        val v0 = repo.historyVersion
        // 空栈 undo/redo 直接返回 null，不应改 projectState 也不应递增版本。
        assertEquals(null, repo.undo())
        assertEquals(null, repo.redo())
        assertEquals(v0, repo.historyVersion)
    }

    @Test
    fun snapshotClearsRedoStack() {
        // 撤销一次后再做新编辑：redo 栈必须被清空，canRedo 回到 false。
        val repo = ProjectRepo(MemoryProjectStorage())
        repo.setProjectDirect(Samples.emptyProject())
        repo.snapshot("first")
        repo.undo()
        assertTrue(repo.canRedo())
        repo.snapshot("second")
        assertFalse(repo.canRedo(), "新编辑让重做历史失效")
    }

    @Test
    fun setProjectDirectThenClearHistoryResetsUndoStack() {
        // 切换工程 / 导入文件时，宿主会 setProjectDirect + clearHistory；
        // historyVersion 必须随 clearHistory 变化，撤销按钮才能立即从可用变回禁用。
        val repo = ProjectRepo(MemoryProjectStorage())
        repo.setProjectDirect(
            Samples.emptyProject().copy(
                root = Samples.emptyProject().root.copy(
                    children = mapOf("body" to listOf(newBlock("sleep")))
                )
            )
        )
        repo.snapshot("x")
        assertTrue(repo.canUndo())
        repo.clearHistory()
        assertFalse(repo.canUndo())
        assertFalse(repo.canRedo())
    }
}
