package com.autojs6.studio

import com.autojs6.studio.catalog.CodeGen
import com.autojs6.studio.catalog.Catalog
import com.autojs6.studio.diagnose.Diagnose
import com.autojs6.studio.diagnose.SmartWait
import com.autojs6.studio.model.Block
import com.autojs6.studio.model.MemoryProjectStorage
import com.autojs6.studio.model.ParamValue
import com.autojs6.studio.model.Project
import com.autojs6.studio.model.TreeOps
import com.autojs6.studio.model.newBlock
import com.autojs6.studio.platform.HeadlessPlatform
import com.autojs6.studio.platform.Platform
import com.autojs6.studio.runtime.PartialRun
import com.autojs6.studio.runtime.RunDebugPrefs
import com.autojs6.studio.runtime.RunDebugSettings
import com.autojs6.studio.runtime.RunHistoryStore
import com.autojs6.studio.runtime.RunLogLine
import com.autojs6.studio.runtime.RunRecord
import com.autojs6.studio.runtime.RunScopeKind
import com.autojs6.studio.runtime.RunStepTiming
import com.autojs6.studio.runtime.RunTrace
import com.autojs6.studio.runtime.projectKey
import com.autojs6.studio.runtime.withRunRecord
import com.autojs6.studio.store.ProjectRepo
import com.autojs6.studio.ui.blockIdAtGeneratedLine
import com.autojs6.studio.ui.mappedCodeLines
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** v1.1.0 真机调试：进度标记、分段运行、运行历史、智能等待。 */
class RunDebugTest {

    private class Files : Platform by HeadlessPlatform {
        val files = mutableMapOf<String, String>()
        override fun readTextFile(path: String) = files[path]
        override fun writeTextFile(path: String, content: String): Boolean {
            files[path] = content
            return true
        }
    }

    private fun log(text: String): Block = newBlock("log", mapOf("text" to ParamValue.Text(text)))

    /** a → if{ b1, b2 } → c */
    private fun nestedProject(): Triple<Project, Block, Block> {
        val a = log("a")
        val b1 = log("b1")
        val b2 = log("b2")
        val c = log("c")
        val cond = newBlock("if").copy(children = mapOf("body" to listOf(b1, b2)))
        val project = Project(
            name = "调试",
            root = Project.rootBlock().copy(children = mapOf("body" to listOf(a, cond, c))),
            createdAt = 99
        )
        return Triple(project, cond, b2)
    }

    // ---- 进度标记 ----
    @Test fun traceLinesAreParsedAndOnlyRealStepsCount() {
        val step = RunTrace.parse("[a6s:step]|b_1_2|1712345678901")
        assertEquals(RunTrace.Step("b_1_2", 1712345678901L), step)
        assertNull(RunTrace.parse("普通日志 [a6s:step]"))
        assertNull(RunTrace.parse("[a6s:step]|"))
        assertNull(RunTrace.parse("[a6s:step]|b_1"))
        assertEquals(0L, RunTrace.parse("[a6s:step]|b_1|not-a-number")?.at)
        assertTrue(RunTrace.isTrace("[a6s:step]|b_1|1"))
        assertFalse(RunTrace.isTrace("log: b_1"))
    }

    @Test fun generatedTraceKeepsLineMappingIdenticalToPreview() {
        val (project, _, _) = nestedProject()
        val runnable = CodeGen.code(project, trace = true)
        assertTrue(runnable.contains(RunTrace.HELPER))
        // 主程序 3 块 + 条件里的 2 块：每个执行到的积木都要有一行进度上报
        assertEquals(5, runnable.lines().count { it.trimStart().startsWith("__a6sStep(") })
        val preview = mappedCodeLines(project, CodeGen.code(project, markers = true, trace = true))
            .filterNot { it.isEmptyMarker }.map { it.text }.toList()
        assertEquals(runnable.lines(), preview)
        // 报错行号映射：带标记 + 带进度生成的脚本与真正下发的脚本行号一致
        val line = runnable.lines().indexOfFirst { it.contains("//@") }
        assertEquals(-1, line)
    }

    @Test fun errorLineMapsToTheSameBlockWhenTraceEnabled() {
        val (project, _, b2) = nestedProject()
        val marked = CodeGen.code(project, markers = true, trace = true)
        val runnable = CodeGen.code(project, trace = true)
        val target = runnable.lines().indexOfFirst { it.contains("\"b2\"") } + 1
        assertTrue(target > 0)
        val mapped = blockIdAtGeneratedLine(project, marked, target)
        assertEquals(b2.id, mapped)
    }

    // ---- 分段运行 / 断点 ----
    @Test fun partialRunsTrimInExecutionOrder() {
        val (project, cond, b2) = nestedProject()
        val a = project.root.children["body"]!![0]

        fun code(plan: com.autojs6.studio.runtime.RunPlan) = CodeGen.code(plan.project)

        // 运行到 b2 之前：a、b1 执行，b2 与 c 不执行
        val until = PartialRun.until(project, b2.id)!!
        assertEquals(RunScopeKind.UNTIL, until.kind)
        assertTrue(until.warning.isNotEmpty())
        val untilCode = code(until)
        assertTrue(untilCode.contains("\"b1\""))
        assertFalse(untilCode.contains("\"b2\""))
        assertFalse(untilCode.contains("\"c\""))

        // 单独运行 b2：外层 if 保留，只跑 b2
        val only = PartialRun.only(project, b2.id)!!
        val onlyCode = code(only)
        assertTrue(onlyCode.contains("\"b2\""))
        assertFalse(onlyCode.contains("\"a\""))
        assertFalse(onlyCode.contains("\"b1\""))
        assertFalse(onlyCode.contains("\"c\""))

        // 从 b2 开始：b2 与 c 执行，a 与 b1 跳过
        val from = PartialRun.from(project, b2.id)!!
        val fromCode = code(from)
        assertTrue(fromCode.contains("\"b2\""))
        assertTrue(fromCode.contains("\"c\""))
        assertFalse(fromCode.contains("\"a\""))

        // 顶层积木：运行到它之前等于砍掉它和后面的一切
        val untilTop = PartialRun.until(project, cond.id)!!
        assertEquals(listOf(a), untilTop.project.root.children["body"])
        assertNull(PartialRun.only(project, "missing"))
    }

    @Test fun retryCannotExecuteAnUnselectedAlternativeBranch() {
        val target = log("target")
        val other = log("unrelated")
        val branch = newBlock("if").copy(children = mapOf("body" to listOf(target), "else" to listOf(other)))
        val project = Project("branch", root = Project.rootBlock().copy(children = mapOf("body" to listOf(branch))))
        for (plan in listOf(PartialRun.only(project, target.id), PartialRun.from(project, target.id),
                PartialRun.until(project, target.id))) {
            assertFalse(CodeGen.code(plan!!.project).contains("unrelated"))
        }
        assertNull(PartialRun.firstBreakpoint(listOf(branch.copy(disabled = true)), setOf(target.id)))
    }

    @Test fun breakpointStopsBeforeTheFirstMarkedBlock() {
        val (project, cond, b2) = nestedProject()
        assertEquals(b2.id, PartialRun.firstBreakpoint(project.root.children["body"]!!, setOf(b2.id))?.id)
        val plan = PartialRun.untilFirstBreakpoint(project, setOf(b2.id))!!
        assertEquals(b2.id, plan.blockId)
        assertTrue(plan.label.contains("运行到断点"))
        val code = CodeGen.code(plan.project)
        assertFalse(code.contains("\"b2\""))
        assertTrue(code.contains("\"b1\""))
        // 断点在外层容器上：停在容器之前
        val outer = PartialRun.untilFirstBreakpoint(project, setOf(cond.id))!!
        assertFalse(CodeGen.code(outer.project).contains("\"b1\""))
        assertNull(PartialRun.untilFirstBreakpoint(project, emptySet()))
        assertNull(PartialRun.untilFirstBreakpoint(project, setOf("gone")))
    }

    // ---- 运行历史 ----
    @Test fun projectKeyIsStableAndPrefersCreatedAt() {
        assertEquals(projectKey(Project("同名", createdAt = 99)), projectKey(Project("改名了", createdAt = 99)))
        assertEquals("n_未命名项目", projectKey(Project("  ")))
        assertTrue(projectKey(Project("Abc")).startsWith("n_"))
    }

    @Test fun runHistoryKeepsEightPerProjectAndToleratesCorruptFiles() {
        val platform = Files()
        val store = RunHistoryStore(platform)
        var map = emptyMap<String, List<RunRecord>>()
        repeat(12) { i ->
            map = map.withRunRecord("p_1", RunRecord(at = i.toLong(), status = "error", logs = List(60) { RunLogLine("info", "line$it") }))
        }
        assertEquals(8, map["p_1"]!!.size)
        assertEquals(40, map["p_1"]!![0].logs.size)
        assertTrue(store.save(map))
        assertEquals(8, store.load()["p_1"]!!.size)
        platform.files[RunHistoryStore.PATH] = "{broken"
        assertTrue(store.load().isEmpty())
    }

    @Test fun runDebugSettingsRoundTripAndBreakpointsPerProject() {
        val platform = Files()
        val prefs = RunDebugPrefs(platform)
        assertTrue(prefs.load().follow)
        val settings = RunDebugSettings(follow = false, trace = false, breakpoints = mapOf("p_1" to listOf("b1")))
        assertTrue(prefs.save(settings))
        val loaded = prefs.load()
        assertFalse(loaded.follow)
        assertFalse(loaded.trace)
        assertEquals(setOf("b1"), loaded.breakpointsOf("p_1"))
        assertTrue(loaded.breakpointsOf("p_2").isEmpty())
    }

    // ---- 智能等待 ----
    @Test fun smartWaitSuggestsWaitingForTheNextTargetAndFixIsReversible() {
        val click = newBlock("clickNode", mapOf("by" to ParamValue.Text("text"), "value" to ParamValue.Text("搜索")))
        val sleep = newBlock("sleep", mapOf("ms" to ParamValue.Num(3000.0)))
        val next = newBlock("clickNode", mapOf("by" to ParamValue.Text("text"), "value" to ParamValue.Text("立即签到")))
        val project = Project(root = Project.rootBlock().copy(children = mapOf("body" to listOf(click, sleep, next))))

        val issues = Diagnose.scan(project)
        val suggestion = issues.single { it.ruleId == "fixed_sleep_after_action" }
        assertEquals(sleep.id, suggestion.blockId)
        assertTrue(suggestion.title.contains("立即签到"))
        assertNotNull(suggestion.quickFix)

        val fixed = Diagnose.applyQuickFix(project, suggestion)!!
        val fixedSleep = TreeOps.find(fixed.root.children["body"]!!, sleep.id)!!
        assertEquals("waitText", fixedSleep.type)
        assertEquals("立即签到", fixedSleep.params["value"]?.asText())
        assertEquals(3000.0, fixedSleep.params["timeout"]?.asNumber())
        assertTrue(CodeGen.code(fixed).contains("findOne(3000)"))
        assertTrue(SmartWait.issues(fixed).isEmpty())
    }

    @Test fun smartWaitStaysQuietOutsideTheSafeCases() {
        val sleep = newBlock("sleep", mapOf("ms" to ParamValue.Num(3000.0)))
        val click = newBlock("clickNode", mapOf("value" to ParamValue.Text("搜索")))
        // 第一块就是等待：前面没有动作
        assertTrue(SmartWait.issues(Project(root = Project.rootBlock().copy(children = mapOf("body" to listOf(sleep, click))))).isEmpty())
        // 后面没有可用的文字目标
        val byId = newBlock("clickNode", mapOf("by" to ParamValue.Text("id"), "value" to ParamValue.Text("btn")))
        assertTrue(SmartWait.issues(Project(root = Project.rootBlock().copy(children = mapOf("body" to listOf(click, sleep, byId))))).isEmpty())
        // 用表达式定位：无法安全翻译
        val expr = newBlock("clickNode", mapOf("expr" to ParamValue.Text("text(\"x\")")))
        assertTrue(SmartWait.issues(Project(root = Project.rootBlock().copy(children = mapOf("body" to listOf(click, sleep, expr))))).isEmpty())
        // 等待太短（<500ms）不提示
        val short = newBlock("sleep", mapOf("ms" to ParamValue.Num(200.0)))
        assertTrue(SmartWait.issues(Project(root = Project.rootBlock().copy(children = mapOf("body" to listOf(click, short, click))))).isEmpty())
    }

    // ---- 成功条件积木 ----
    @Test fun successConditionBlockGeneratesStopOrWarn() {
        val stop = newBlock("expectText", mapOf("value" to ParamValue.Text("签到成功")))
        val warn = newBlock("expectText", mapOf("value" to ParamValue.Text("签到成功"), "onFail" to ParamValue.Text("warn")))
        val stopCode = CodeGen.blockCode(stop, Project())
        assertTrue(stopCode.contains("throw new Error(\"成功条件未满足: \" + \"签到成功\")"))
        val warnCode = CodeGen.blockCode(warn, Project())
        assertTrue(warnCode.contains("成功条件未满足（继续执行）"))
        assertFalse(warnCode.contains("throw new Error"))
        assertNotNull(Catalog.byType("expectText"))
    }
}
