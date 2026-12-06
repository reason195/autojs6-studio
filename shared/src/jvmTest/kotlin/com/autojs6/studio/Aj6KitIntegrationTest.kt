package com.autojs6.studio

import com.autojs6.studio.ui.*

import com.autojs6.studio.catalog.Catalog
import com.autojs6.studio.catalog.CodeGen
import com.autojs6.studio.model.Samples
import com.autojs6.studio.model.Templates
import com.autojs6.studio.model.newBlock
import com.autojs6.studio.runtime.Aj6KitRuntime
import com.autojs6.studio.runtime.Runner
import com.autojs6.studio.runtime.SimRuntime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class Aj6KitIntegrationTest {

    @Test
    fun aj6KitRuntimeParsesAndBootsInRhino() {
        val rt = SimRuntime()
        try {
            val checkScript = Aj6KitRuntime.SOURCE + "\n" +
                "if (typeof Kit !== 'object' || typeof Kit.boot !== 'function') { throw new Error('Kit.boot missing'); }"
            val (status, err) = rt.execute(checkScript)
            assertEquals("finished", status, "Aj6KitRuntime 应在 SimRuntime 沙箱中正常加载: $err")
        } finally {
            rt.close()
        }
    }

    @Test
    fun kitRethrowsStopSignalInsteadOfSwallowing() {
        // N-M11：模拟 AutoJs6 停止——sleep 抛出 ScriptInterruptedException。
        // 修复前 PRIM.call 的空 catch 会吞掉它，guardRisk 的 90s 循环继续空转；修复后必须原样抛出。
        // 注意：必须覆盖「全局函数」而不是用 Kit.configure 注入——注入实现不经过 try/catch，测不出问题。
        val script = Aj6KitRuntime.SOURCE + "\n" + """
            var calls = 0;
            var mode = 'stop';
            sleep = function () {
                calls++;
                if (mode === 'stop') throw new Error('com.stardust.autojs.runtime.exception.ScriptInterruptedException');
                throw new Error('boom');
            };
            textContains = function () { return { exists: function () { return true; } }; };
            toast = function () {};
            var k = Kit.boot({ id: 't', name: 't', pkg: 'p', policy: { riskWaitMs: 90000 } });
            var caught = null;
            try { k.guardRisk(); } catch (e) { caught = String(e); }
            if (caught === null || caught.indexOf('Interrupted') < 0) throw new Error('stop swallowed, sleep calls=' + calls);
            if (calls !== 1) throw new Error('loop kept running after stop, sleep calls=' + calls);

            // 普通异常仍应被容错吞掉
            mode = 'normal';
            Kit._prim.sleepIn(10);
        """.trimIndent()
        val rt = SimRuntime()
        try {
            val (status, err) = rt.execute(script)
            assertEquals("finished", status, "停止信号应被重抛、普通异常应被容错: $err")
        } finally {
            rt.close()
        }
    }

    @Test
    fun nonKitProjectDoesNotInjectAj6Kit() {
        val hello = Templates.byId("hello")!!.build()
        val code = CodeGen.code(hello)
        assertFalse(code.contains("var Kit = (function ()"), "普通模板不应注入 aj6_kit 运行时")
    }

    @Test
    fun kitTemplatesInjectRuntimeAndParseCleanly() {
        val kitIds = listOf("jdServiceKit", "jdJoyKit", "jdChannelKit")
        for (id in kitIds) {
            val tpl = Templates.byId(id)!!
            val proj = tpl.build()
            val code = CodeGen.code(proj)
            assertTrue(code.contains("var Kit = (function ()"), "$id 应注入 aj6_kit 运行时")
            assertTrue(code.contains("Kit.boot("), "$id 应包含 Kit.boot 护栏初始化")
            assertTrue(code.contains("policy: {"), "$id 应将护栏配置写入 policy 对象")
            assertTrue(code.contains("Settlement|Checkout|ConfirmOrder"), "$id 应包含危险页拦截正则")

            val rt = SimRuntime()
            try {
                val (status, err) = rt.execute(code)
                assertTrue(status == "finished" || status == "exited", "$id 应在 SimRuntime 沙箱中跑通: status=$status, err=$err")
            } finally {
                rt.close()
            }
        }
    }

    @Test
    fun kitBootPolicyReachesRuntime() {
        val proj = Samples.emptyProject().let {
            it.copy(
                root = it.root.copy(
                    children = mapOf(
                        "body" to listOf(
                            newBlock("kitBoot"),
                            newBlock("kitGuard")
                        )
                    )
                )
            )
        }
        val code = CodeGen.code(proj)
        val rt = SimRuntime()
        try {
            rt.state.activity = "ConfirmOrderActivity"
            val (status, err) = rt.execute(code)
            assertEquals("finished", status, "执行应完成: $err")
            val logs = rt.state.logs.joinToString("\n") { it.msg }
            assertTrue(logs.contains("安全阀：危险页面 ConfirmOrderActivity"), "应触发危险页面安全阀日志，实际日志:\n$logs")
            assertTrue(logs.contains("按返回键"), "应执行 back 退出危险页面，实际日志:\n$logs")
        } finally {
            rt.close()
        }
    }

    @Test
    fun waitCountdownUsesConfiguredDwell() {
        val proj = Samples.emptyProject().let {
            it.copy(
                root = it.root.copy(
                    children = mapOf(
                        "body" to listOf(
                            newBlock("kitBoot"),
                            newBlock(
                                "kitWaitCountdown",
                                mapOf(
                                    "minDwellSec" to com.autojs6.studio.model.ParamValue.Num(5.0),
                                    "graceSec" to com.autojs6.studio.model.ParamValue.Num(1.0)
                                )
                            ),
                            newBlock("kitFinish")
                        )
                    )
                )
            )
        }
        val code = CodeGen.code(proj)
        assertTrue(code.contains("fallbackDwellMs: 5000"), "应生成 fallbackDwellMs: 5000，实际:\n$code")
        assertTrue(code.contains("graceMs: 1000"), "应生成 graceMs: 1000，实际:\n$code")
        // R-4：_cd 为 null/falsy 时：先判超时/风控（若触发则 finish+exit），否则 backToBean
        assertTrue(code.contains("\$kit.backToBean();"), "未命中返回按钮时应调用 backToBean()")
        assertFalse(code.contains("\$kit.back();"), "不应在 waitCountdown 之后无条件追加 \$kit.back()")

        val rt = SimRuntime()
        try {
            val (status, err) = rt.execute(code)
            assertEquals("finished", status, "执行应完成: $err")
            assertTrue(rt.state.clock >= 5000L, "虚拟时钟应至少推进配置的 5000ms，实际 clock=${rt.state.clock}")
        } finally {
            rt.close()
        }
    }

    @Test
    fun allKitBlocksAreRegisteredInCatalog() {
        val expected = listOf(
            "kitBoot", "kitLaunch", "kitOpenDeepLink", "kitGuard",
            "kitWaitFor", "kitClick", "kitWaitCountdown",
            "kitSwipeUp", "kitSwipe", "kitBack", "kitBackToBean", "kitTaskLoop",
            "kitFinish"
        )
        for (type in expected) {
            assertTrue(Catalog.byType(type) != null, "Catalog 缺少护栏积木: $type")
        }
    }

    @Test
    fun kitTemplatesExecuteInSim() {
        for (id in listOf("jdServiceKit", "jdJoyKit", "jdChannelKit", "jd99BaoyouKit", "jdMiaoshaKit")) {
            val proj = Templates.byId(id)!!.build()
            val res = Runner.run(proj)
            val allMsgs = res.logs.joinToString(" | ") { "[${it.level}] ${it.msg}" }
            assertTrue(res.status == "finished" || res.status == "exited", "$id STATUS=${res.status}, ERR=${res.error}")
            assertTrue(
                allMsgs.contains("护栏点击动作") || allMsgs.contains("进入频道"),
                "$id 在模拟器中应命中虚拟节点并触发点击: $allMsgs"
            )
        }
    }

    @Test
    fun kitClickSkipsTasksMatchingSkipKeywords() {
        // M5：skipKeywords 不再只对 probe() 生效——kitClick 走 clickSel 时也会二次拦截。
        // 用真实模拟器：在「京东服务」页有一排「去完成」按钮，把它加进 skipKeywords 后点击应被跳过。
        val proj = Samples.emptyProject().let {
            it.copy(
                root = it.root.copy(
                    children = mapOf(
                        "body" to listOf(
                            newBlock("kitBoot", mapOf("policyJson" to com.autojs6.studio.model.ParamValue.Text("{\"skipKeywords\":[\"去完成\"]}"))),
                            newBlock("kitClick", mapOf("value" to com.autojs6.studio.model.ParamValue.Text("去完成"))),
                            newBlock("kitFinish")
                        )
                    )
                )
            )
        }
        val code = CodeGen.code(proj)
        val rt = SimRuntime()
        try {
            rt.state.screen = "jd.service"
            val (status, err) = rt.execute(code)
            assertEquals("finished", status, "skipKeywords 点击拦截应正常完成: $err")
            val logs = rt.state.logs.joinToString("\n") { it.msg }
            assertTrue(logs.contains("跳过") && logs.contains("去完成"), "命中 skipKeywords 的任务应被跳过而不是点击，实际日志:\n$logs")
            assertTrue(logs.contains("skipKeywords"), "日志应说明是命中 skipKeywords 才跳过，实际日志:\n$logs")
        } finally {
            rt.close()
        }
    }

    @Test
    fun kitCodeGenIsolatesTempVarsOrdersModulesAfterBootAndRoutesGesturesThroughKit() {
        val mod = com.autojs6.studio.model.StudioModule(
            id = "m_task",
            name = "护栏等待可见控件流程",
            children = mapOf(
                "body" to listOf(
                    newBlock("kitClick", mapOf("value" to com.autojs6.studio.model.ParamValue.Text("去完成"))),
                    newBlock("kitClick", mapOf("value" to com.autojs6.studio.model.ParamValue.Text("去浏览")))
                )
            )
        )
        val proj = Samples.emptyProject("kit_scope").copy(
            modules = listOf(mod),
            root = com.autojs6.studio.model.Project.rootBlock().copy(
                children = mapOf(
                    "body" to listOf(
                        newBlock("kitBoot", mapOf("pkg" to com.autojs6.studio.model.ParamValue.Text("com.jingdong.app.mall"))),
                        newBlock("moduleCall", mapOf("module" to com.autojs6.studio.model.ParamValue.Text("m_task"))),
                        newBlock("kitClick", mapOf("value" to com.autojs6.studio.model.ParamValue.Text("开心收下"))),
                        newBlock("swipe", mapOf("x1" to com.autojs6.studio.model.ParamValue.Num(540.0), "y1" to com.autojs6.studio.model.ParamValue.Num(1520.0), "x2" to com.autojs6.studio.model.ParamValue.Num(540.0), "y2" to com.autojs6.studio.model.ParamValue.Num(997.0), "dur" to com.autojs6.studio.model.ParamValue.Num(620.0))),
                        newBlock("pressBack"),
                        newBlock("kitFinish")
                    )
                )
            )
        )
        val code = CodeGen.code(proj, includeKit = false)
        // 1) kitBoot 必须在模块声明之前显式初始化
        val bootIdx = code.indexOf("var \$kit = Kit.boot(")
        val modIdx = code.indexOf("function mod_护栏等待可见控件流程()")
        assertTrue(bootIdx in 0 until modIdx, "护栏工程应先生成 Kit.boot 再输出模块函数:\n$code")
        // 2) 每次 kitClick 生成独立临时变量名，避免同名 var _r 重复声明
        assertFalse(code.contains("var _r ="), "不应重复生成固定 var _r:\n$code")
        val rDecls = Regex("var (_r\\d+)\\s*=\\s*\\\$kit\\.click").findAll(code).map { it.groupValues[1] }.toList()
        assertEquals(3, rDecls.size, "应生成 3 处独立点击结果变量:\n$code")
        assertEquals(rDecls.distinct().size, rDecls.size, "点击结果变量名不得重复: $rDecls")
        // 3) 护栏工程中的 swipe / pressBack 自动路由到 $kit.swipePx / $kit.back 以刷新缓存
        assertTrue(code.contains("\$kit.swipePx(540, 1520, 540, 997, 620);"), code)
        assertTrue(code.contains("\$kit.back();"), code)

        // 在 Rhino 沙箱中可完整运行
        val rt = SimRuntime()
        try {
            val (status, err) = rt.execute(CodeGen.code(proj))
            assertEquals("finished", status, "护栏模块调用与手势路由应在沙箱中跑通: $err")
        } finally {
            rt.close()
        }
    }
}
