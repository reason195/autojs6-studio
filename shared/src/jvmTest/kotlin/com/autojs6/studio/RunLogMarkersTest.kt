package com.autojs6.studio

import com.autojs6.studio.catalog.CodeGen
import com.autojs6.studio.diagnose.Diagnose
import com.autojs6.studio.model.Project
import com.autojs6.studio.model.newBlock
import com.autojs6.studio.runtime.KIT_SRC_CORE
import com.autojs6.studio.runtime.LogEntry
import com.autojs6.studio.runtime.RunLogMarkers
import com.autojs6.studio.runtime.RunResult
import com.autojs6.studio.runtime.after
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * 第七轮审查（2026-12-10）：运行后诊断改用运行时固定标记，并且只看本次运行的日志。
 */
class RunLogMarkersTest {
    private fun run(vararg logs: Pair<String, String>) = RunResult(
        "finished", null, logs.mapIndexed { i, (lv, m) -> LogEntry(lv, m, 0, i + 1L) }, ""
    )

    private fun titles(r: RunResult) = Diagnose.fromRun(r).map { it.title }

    @Test
    fun generatedCodeEmitsTheMarkersDiagnosisLooksFor() {
        val main = listOf(newBlock("waitText"), newBlock("whileGuard"))
        val code = CodeGen.code(Project(root = Project.rootBlock().copy(children = mapOf("body" to main))))
        assertTrue(RunLogMarkers.WAIT_TIMEOUT in code, "waitText 生成的代码要输出等待超时标记")
        assertTrue(RunLogMarkers.LOOP_GUARD in code, "whileGuard 生成的代码要输出循环保护标记")
        for (m in listOf(RunLogMarkers.RISK_HIT, RunLogMarkers.RISKY_BACK, RunLogMarkers.RISKY_STUCK)) {
            assertTrue(m in KIT_SRC_CORE, "Kit 运行时不再输出「$m」，运行后诊断会失效")
        }
    }

    @Test
    fun kitGuardLogsAreCounted() {
        // 旧正则要求「安全验证 / 触发风控」「危险落地页」，这三行一条都认不出来
        val t = titles(run(
            "info" to "  ⚠ 命中风控关键词「京东验证」，等待人工完成（上限 90s）",
            "info" to "  · 安全阀：危险页面 com.jd.PayActivity，back 退出",
            "info" to "  ! 安全阀：连续 4 次 back 仍停留在危险页面 com.jd.PayActivity，安全停止"
        ))
        assertTrue("触发安全验证或风控停手（1 次）" in t, t.toString())
        assertTrue("拦截危险落地页并回退（2 次）" in t, t.toString())
    }

    @Test
    fun ordinaryUserLogsAreNotMistakenForFailures() {
        val t = titles(run(
            "info" to "设置 timeout = 3000",
            "info" to "waitFor 完成，没有超时",
            "info" to "去结算页看看价格",
            "info" to "无障碍服务已开启",
            "info" to "循环保护说明：最多 20 轮"
        ))
        assertEquals(emptyList<String>(), t)
    }

    @Test
    fun blockMarkersAreStillDetected() {
        val t = titles(run("info" to "等待控件超时: 更多任务", "info" to "循环保护触发: !done"))
        assertTrue("有 1 次控件等待超时" in t, t.toString())
        assertTrue("循环保护触发 1 次" in t, t.toString())
    }

    @Test
    fun accessibilityProblemsComeFromErrorLogsOnly() {
        val bad = titles(run("error" to "java.lang.IllegalStateException: AccessibilityService not enabled"))
        assertTrue(bad.any { it.startsWith("无障碍服务异常") }, bad.toString())
        assertFalse(titles(run("info" to "等待无障碍服务就绪")).any { it.startsWith("无障碍服务异常") })
    }

    @Test
    fun runLogsExcludeEarlierRuns() {
        val before = listOf(LogEntry("error", "上一次的报错", 0, 1), LogEntry("info", "x", 0, 2))
        val mark = before.last()
        val now = before + LogEntry("info", "本次", 0, 3)
        assertEquals(listOf("本次"), now.after(mark).map { it.msg })
        // 运行途中日志被清空（序号重新从 1 起）：剩下的全属于本次
        val cleared = listOf(LogEntry("info", "x", 0, 2), LogEntry("info", "清空后", 0, 3))
        assertEquals(2, cleared.after(mark).size, "内容相同的新条目不能被当成开跑前的那一条")
        assertEquals(now, now.after(null))
    }

    @Test
    fun exitScriptEmitsMarkerAndClassifiesIntentionalInterruptedExit() {
        val code = CodeGen.code(Project(root = Project.rootBlock().copy(children = mapOf("body" to listOf(newBlock("exitScript"))))))
        assertTrue(RunLogMarkers.SCRIPT_EXIT in code, "exitScript 应输出主动结束标记")
        assertTrue("exit();" in code)
        JsSyntaxTestHelper.assertParses(code, "exitScript")

        val logsWithExit = listOf(LogEntry("info", RunLogMarkers.SCRIPT_EXIT, 0, 1))
        val plainLogs = listOf(LogEntry("info", "普通日志", 0, 1))
        assertTrue(
            com.autojs6.studio.ui.isIntentionalScriptExit(
                "org.autojs.autojs.runtime.exception.ScriptInterruptedException",
                stopPending = false,
                runLogs = logsWithExit
            )
        )
        assertFalse(
            com.autojs6.studio.ui.isIntentionalScriptExit(
                "ScriptInterruptedException",
                stopPending = true,
                runLogs = logsWithExit
            ),
            "用户主动点停止时不应算作脚本主动结束"
        )
        assertFalse(
            com.autojs6.studio.ui.isIntentionalScriptExit(
                "ScriptInterruptedException",
                stopPending = false,
                runLogs = plainLogs
            ),
            "缺少主动结束标记的中断仍应按失败处理"
        )
    }
}
