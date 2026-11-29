package com.autojs6.studio

import com.autojs6.studio.ui.*

import com.autojs6.studio.model.Samples
import com.autojs6.studio.model.TestCase
import com.autojs6.studio.runtime.RunControl
import com.autojs6.studio.runtime.Runner
import com.autojs6.studio.runtime.ScriptableHarness
import com.autojs6.studio.runtime.SimRuntime
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class RunControlTest {

    private fun timed(block: () -> Unit): Long {
        val t0 = System.nanoTime()
        block()
        return (System.nanoTime() - t0) / 1_000_000
    }

    @Test
    fun `pure JS infinite loop hits the wall-clock budget`() {
        val sim = SimRuntime(control = RunControl(wallTimeoutMs = 300))
        var result: Pair<String, String?>? = null
        val ms = timed { result = sim.execute("while (true) {}") }
        assertEquals("timeout", result!!.first)
        assertContains(result!!.second!!, "死循环")
        assertTrue(ms < 3_000, "took $ms ms")
    }

    @Test
    fun `script cannot swallow the abort with try-catch or finally`() {
        val src = """
            while (true) {
              try { while (true) {} } catch (e) { log('caught'); } finally { while (true) {} }
            }
        """.trimIndent()
        val sim = SimRuntime(control = RunControl(wallTimeoutMs = 300))
        val (status, _) = sim.execute(src)
        assertEquals("timeout", status)
        assertFalse(sim.state.logs.any { it.msg.contains("caught") })
    }

    @Test
    fun `virtual sleep loops are stopped too`() {
        val sim = SimRuntime(control = RunControl(wallTimeoutMs = 300))
        assertEquals("timeout", sim.execute("while (true) { sleep(1000); }").first)
    }

    @Test
    fun `cancel stops a running script from another thread`() {
        val control = RunControl(wallTimeoutMs = 0) // no budget: only cancel can end it
        val sim = SimRuntime(control = control)
        var status = ""
        val worker = thread { status = sim.execute("for (;;) {}").first }
        Thread.sleep(150)
        val ms = timed {
            control.cancel()
            worker.join(3_000)
        }
        assertFalse(worker.isAlive, "script still running after cancel")
        assertEquals("stopped", status)
        assertTrue(ms < 1_000, "stop took $ms ms")
    }

    @Test
    fun `timeout inside nested run fails the test case instead of continuing`() {
        val sim = SimRuntime(control = RunControl(wallTimeoutMs = 300))
        val harness = ScriptableHarness(sim, "while (true) {}")
        harness.install()
        val (status, error) = harness.executeTest("try { \$run(); } catch (e) {} log('after');")
        assertEquals("timeout", status)
        assertContains(error!!, "自动停止")
        assertFalse(sim.state.logs.any { it.msg == "after" })
    }

    @Test
    fun `spinning test case is reported as failed`() {
        val project = Samples.emptyProject("t").copy(tests = listOf(TestCase("x", "卡死", "while (true) {}")))
        val r = Runner.runTests(project, control = RunControl(wallTimeoutMs = 300)).single()
        assertFalse(r.ok)
        assertContains(r.error, "自动停止")
    }

    @Test
    fun `cancelled control skips remaining tests`() {
        val control = RunControl().also { it.cancel() }
        val results = Runner.runTests(Samples.exampleProject(), control = control)
        assertTrue(results.isNotEmpty())
        assertTrue(results.all { !it.ok && it.error.contains("停止") })
    }

    @Test
    fun `normal sample run is unaffected by the budget`() {
        assertEquals("finished", Runner.run(Samples.exampleProject()).status)
    }

    @Test
    fun `screen change updates package and activity without rendering`() {
        // sink == null 时 publishRender 不跑 buildNodes；旧实现把 packageName 的同步绑在
        // buildNodes 里，于是 launchPackage("com.jd.jrapp"); currentPackage() 返回旧包名。
        val sim = SimRuntime()
        sim.state.screen = "jd.finance"
        assertEquals("com.jd.jrapp", sim.state.packageName)
        assertEquals("JrappMainActivity", sim.state.activity)
        sim.state.screen = "jd.mall"
        assertEquals("com.jingdong.app.mall", sim.state.packageName)
    }

    @Test
    fun `selector regex runs within wall-clock budget`() {
        // M3：selector 的 textMatches/idMatches 用 Kotlin Regex；InterruptibleCharSequence
        // 在 charAt 热循环里 piggyback checkLimits()，保证即使 Java regex 回溯也能被超时打断。
        // 这里用普通模式验证包装不改变语义。
        val sim = SimRuntime(control = RunControl(wallTimeoutMs = 300))
        sim.state.tasks.clear()
        sim.state.tasks += com.autojs6.studio.runtime.SimState.Task("t", "浏览会场", "得10京豆", false)
        sim.state.screen = "jd.panel"
        val (status, _) = sim.execute("""textMatches("浏览.*").exists()""")
        assertEquals("finished", status)
    }

    @Test
    fun `js regexp catastrophic backtracking is abandoned within budget`() {
        val sim = SimRuntime(control = RunControl(wallTimeoutMs = 1000))
        var result: Pair<String, String?>? = null
        val ms = timed {
            result = sim.execute("""var r = /(a+)+$/; r.test("aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa!"); log("unreachable");""")
        }
        assertTrue(result!!.first == "timeout" || result!!.first == "stopped", "status=${result!!.first}")
        assertTrue(ms < 1000 + 2_000 + 1_500, "took ${ms}ms")
        assertFalse(sim.state.logs.any { it.msg.contains("unreachable") }, "script should have been abandoned before logging")
    }
}

