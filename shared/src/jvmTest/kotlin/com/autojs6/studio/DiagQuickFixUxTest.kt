package com.autojs6.studio

import com.autojs6.studio.diagnose.Diagnose
import com.autojs6.studio.diagnose.Issue
import com.autojs6.studio.diagnose.Level
import com.autojs6.studio.diagnose.QuickFixKind
import com.autojs6.studio.model.ParamValue
import com.autojs6.studio.model.Project
import com.autojs6.studio.model.ProjectStorage
import com.autojs6.studio.model.Samples
import com.autojs6.studio.model.StudioModule
import com.autojs6.studio.model.TestCase
import com.autojs6.studio.model.newBlock
import com.autojs6.studio.store.ProjectRepo
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DiagQuickFixUxTest {

    @Test
    fun `applyAllAutoFixes resolves all fixable issues and is idempotent`() {
        val loopBlock = newBlock(
            "forRange",
            mapOf("i" to ParamValue.Text("i"), "n" to ParamValue.Num(3.0))
        ).copy(
            children = mapOf(
                "body" to listOf(
                    newBlock("log", mapOf("msg" to ParamValue.Text("step")))
                )
            )
        )
        val project = Samples.emptyProject("diag_all_fix").copy(
            tests = listOf(TestCase("t1", "smoke", "assert(true);")),
            root = Project.rootBlock().copy(
                children = mapOf(
                    "body" to listOf(
                        newBlock("clickNode", mapOf("by" to ParamValue.Text("text"), "value" to ParamValue.Text("立即领取"))),
                        newBlock("sleep", mapOf("ms" to ParamValue.Num(0.0))),
                        newBlock("sleep", mapOf("ms" to ParamValue.Num(60000.0))),
                        newBlock("waitText", mapOf("by" to ParamValue.Text("text"), "value" to ParamValue.Text("弹窗"), "timeout" to ParamValue.Num(0.0))),
                        newBlock("whileGuard", mapOf("cond" to ParamValue.Text("flag"), "max" to ParamValue.Num(100.0))).copy(
                            children = mapOf("body" to listOf(newBlock("sleep", mapOf("ms" to ParamValue.Num(400.0)))))
                        ),
                        loopBlock,
                        newBlock("rawJs", mapOf("code" to ParamValue.Text("const cnt = 0;\ncnt += 1;"))),
                        newBlock("kitWaitFor", mapOf("by" to ParamValue.Text("text"), "value" to ParamValue.Text("完成"), "timeoutMs" to ParamValue.Num(0.0))),
                        newBlock("kitBoot", mapOf("pkg" to ParamValue.Text("com.jingdong.app.mall")))
                    )
                )
            )
        )

        val beforeIssues = Diagnose.scan(project)
        val beforeSummary = Diagnose.summarize(beforeIssues)
        assertTrue(beforeSummary.fixable >= 8, "应检出多项可自动修复告警，实际: $beforeIssues")
        assertTrue(beforeIssues.any { it.ruleId == "loop_missing_sleep" })
        assertTrue(beforeIssues.any { it.ruleId == "missing_auto_wait" })
        assertTrue(beforeIssues.any { it.ruleId == "missing_kit_finish" })
        assertTrue(beforeIssues.any { it.ruleId == "kit_boot_order" })

        val (fixed, fixCount) = Diagnose.applyAllAutoFixes(project)
        assertTrue(fixCount >= 8, "应完成全部可修复项，实际 fixCount=$fixCount")

        val afterIssues = Diagnose.scan(fixed)
        assertEquals(0, afterIssues.count { it.canAutoFix }, "一键修复全部后不应再有可自动修复告警: $afterIssues")
        assertEquals(0, afterIssues.count { it.level == Level.ERROR }, "修复后不应残留错误: $afterIssues")

        // 幂等性验证：再次执行不会做任何修改
        val (secondFixed, secondCount) = Diagnose.applyAllAutoFixes(fixed)
        assertEquals(0, secondCount, "二次一键修复全部应返回 0 项")
        assertEquals(fixed, secondFixed, "二次一键修复全部应保持项目完全不变")
    }

    @Test
    fun `single applyQuickFix fixes target issue precisely including inside modules`() {
        val sleepZero = newBlock("sleep", mapOf("ms" to ParamValue.Num(0.0)))
        val loopInModule = newBlock(
            "whileGuard",
            mapOf("cond" to ParamValue.Text("running"), "max" to ParamValue.Num(10.0))
        ).copy(
            children = mapOf("body" to listOf(newBlock("log", mapOf("msg" to ParamValue.Text("tick")))))
        )
        val mod = StudioModule(
            id = "m1",
            name = "worker",
            children = mapOf("body" to listOf(sleepZero, loopInModule))
        )
        val proj = Samples.emptyProject("single_fix").copy(
            tests = listOf(TestCase("t1", "ok", "assert(true);")),
            root = Project.rootBlock().copy(
                children = mapOf(
                    "body" to listOf(
                        newBlock("clickNode", mapOf("by" to ParamValue.Text("text"), "value" to ParamValue.Text("去完成")))
                    )
                )
            ),
            modules = listOf(mod)
        )

        val issues = Diagnose.scan(proj)
        val autoWaitIssue = issues.firstOrNull { it.quickFix?.kind == QuickFixKind.PREPEND_AUTO_WAIT }
        assertNotNull(autoWaitIssue)
        val afterAutoWait = Diagnose.applyQuickFix(proj, autoWaitIssue)
        assertNotNull(afterAutoWait)
        assertEquals("autoWait", afterAutoWait.root.children["body"]?.firstOrNull()?.type)
        // 模块内的 sleep(0) 不应被误改
        assertTrue(Diagnose.scan(afterAutoWait).any { it.quickFix?.kind == QuickFixKind.FIX_SLEEP_ZERO })

        // 单独修复模块内的循环缺 sleep
        val loopIssue = Diagnose.scan(afterAutoWait).firstOrNull { it.quickFix?.kind == QuickFixKind.ADD_LOOP_SLEEP }
        assertNotNull(loopIssue)
        val afterLoopFix = Diagnose.applyQuickFix(afterAutoWait, loopIssue)
        assertNotNull(afterLoopFix)
        assertTrue(Diagnose.scan(afterLoopFix).none { it.quickFix?.kind == QuickFixKind.ADD_LOOP_SLEEP })

        // 不可自动修复的 Issue 返回 null
        val unfixable = Issue(level = Level.ERROR, title = "控件定位值为空")
        assertNull(Diagnose.applyQuickFix(afterLoopFix, unfixable))
    }

    @Test
    fun `summarize computes accurate health counts and headlines`() {
        val emptySummary = Diagnose.summarize(emptyList())
        assertTrue(emptySummary.healthy)
        assertEquals(0, emptySummary.total)
        assertTrue(emptySummary.headline.contains("健康"))

        val proj = Samples.emptyProject("summary_test").copy(
            root = Project.rootBlock().copy(
                children = mapOf(
                    "body" to listOf(
                        newBlock("clickNode", mapOf("by" to ParamValue.Text("text"), "value" to ParamValue.Text(""))),
                        newBlock("sleep", mapOf("ms" to ParamValue.Num(0.0)))
                    )
                )
            )
        )
        val issues = Diagnose.scan(proj)
        val summary = Diagnose.summarize(issues)
        assertFalse(summary.healthy)
        assertEquals(issues.count { it.level == Level.ERROR }, summary.errors)
        assertEquals(issues.count { it.level == Level.WARN }, summary.warns)
        assertEquals(issues.count { it.level == Level.INFO }, summary.infos)
        assertEquals(issues.count { it.canAutoFix }, summary.fixable)
        assertTrue(summary.headline.contains("错误"))
        assertTrue(summary.headline.contains("建议"))
        assertTrue(summary.headline.contains("可一键修复"))
    }

    @Test
    fun `batch fix with ProjectRepo snapshot supports undo`() {
        var savedRaw: String? = null
        val storage = object : ProjectStorage {
            override fun loadRaw(): String? = savedRaw
            override fun saveRaw(raw: String) {
                savedRaw = raw
            }
        }
        val repo = ProjectRepo(storage)
        val initial = Samples.emptyProject("undo_diag").copy(
            root = Project.rootBlock().copy(
                children = mapOf(
                    "body" to listOf(
                        newBlock("clickNode", mapOf("by" to ParamValue.Text("text"), "value" to ParamValue.Text("确定"))),
                        newBlock("sleep", mapOf("ms" to ParamValue.Num(0.0)))
                    )
                )
            )
        )
        repo.setProjectDirect(initial)
        val beforeFixCount = repo.current.root.children["body"].orEmpty().size

        val (fixed, count) = Diagnose.applyAllAutoFixes(repo.current)
        assertTrue(count >= 2)
        repo.snapshot("诊断一键修复全部")
        repo.setProjectDirect(fixed)
        assertTrue(repo.current.root.children["body"].orEmpty().size > beforeFixCount)

        val undoneLabel = repo.undo()
        assertEquals("诊断一键修复全部", undoneLabel)
        assertEquals(beforeFixCount, repo.current.root.children["body"].orEmpty().size)
        assertEquals(0.0, repo.current.root.children["body"]?.get(1)?.params?.get("ms")?.asNumber())
    }

    @Test
    fun `diagnose detects and fixes kit raw gestures missing countdown invalid compass and missing entry`() {
        val project = Samples.emptyProject("kit_defects").copy(
            tests = listOf(TestCase("t1", "smoke", "assert(true);")),
            root = Project.rootBlock().copy(
                children = mapOf(
                    "body" to listOf(
                        newBlock("autoWait"),
                        newBlock("kitBoot", mapOf("pkg" to ParamValue.Text("com.jingdong.app.mall"))),
                        newBlock("kitLaunch"),
                        newBlock("kitClick", mapOf("value" to ParamValue.Text("+1京豆"), "compass" to ParamValue.Text("s>1>k"))),
                        newBlock("kitWaitFor", mapOf("value" to ParamValue.Text("点击立即返回"))),
                        newBlock("kitClick", mapOf("value" to ParamValue.Text("点击立即返回"))),
                        newBlock("swipe"),
                        newBlock("pressBack"),
                        newBlock("kitFinish")
                    )
                )
            )
        )
        val before = Diagnose.scan(project)
        assertTrue(before.any { it.ruleId == "invalid_compass" && it.level == Level.ERROR }, before.toString())
        assertTrue(before.any { it.ruleId == "missing_countdown_before_return" }, before.toString())
        assertTrue(before.any { it.ruleId == "raw_gesture_in_kit" }, before.toString())
        assertTrue(before.any { it.ruleId == "kit_launch_without_entry" }, before.toString())

        val (fixed, count) = Diagnose.applyAllAutoFixes(project)
        assertTrue(count >= 4, "应一键修复罗盘/倒计时/滑动/返回，实际 count=$count")
        val after = Diagnose.scan(fixed)
        assertEquals(0, after.count { it.canAutoFix }, "一键修复后不应残留可自动修复项: $after")
        assertEquals(0, after.count { it.level == Level.ERROR }, "修复后不应残留错误: $after")
        val bodyTypes = fixed.root.children["body"].orEmpty().map { it.type }
        assertTrue("kitWaitCountdown" in bodyTypes, "应自动插入 kitWaitCountdown: $bodyTypes")
        assertTrue("kitSwipe" in bodyTypes && "kitBack" in bodyTypes, "原生手势应升级为护栏版: $bodyTypes")
    }
}
