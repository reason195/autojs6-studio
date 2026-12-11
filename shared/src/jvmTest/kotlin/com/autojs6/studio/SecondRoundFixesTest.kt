package com.autojs6.studio

import com.autojs6.studio.catalog.CodeGen
import com.autojs6.studio.catalog.KitPolicy
import com.autojs6.studio.diagnose.Diagnose
import com.autojs6.studio.model.ParamValue
import com.autojs6.studio.model.ProjectStorage
import com.autojs6.studio.model.Samples
import com.autojs6.studio.model.newBlock
import com.autojs6.studio.runtime.Aj6KitRuntime
import com.autojs6.studio.store.ProjectRepo
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** 第二轮审查（2026-12-10）运行时 / 代码生成 / 诊断 / 存储修复的回归用例。 */
class SecondRoundFixesTest {

    private fun projectOf(vararg blocks: com.autojs6.studio.model.Block) = Samples.emptyProject().let {
        it.copy(root = it.root.copy(children = mapOf("body" to blocks.toList())))
    }

    @Test
    fun primCallDoesNotInvokeGlobalTwiceAfterNormalError() {
        // 修复前：全局 sleep 抛普通异常被吞后，又落到 eval('sleep') 再调一次——点击类调用会被执行两遍。
        val script = """
            var calls = 0;
            sleep = function () { calls++; throw new Error('boom'); };
            var k = Kit.boot({ id: 't', name: 't', pkg: 'p' });
            Kit._prim.sleepIn(10);
            if (calls !== 1) throw new Error('global sleep called ' + calls + ' times');
        """.trimIndent()
        val res = JsSyntaxTestHelper.runKitWithStubs(script, prependKitSource = true)
        assertEquals("finished", res.status, "普通异常应只吞一次、不重复调用: ${res.error}")
    }

    @Test
    fun invalidRiskyActivityReFallsBackInsteadOfBreakingBoot() {
        // `(?i)` 是 Java 方言，JS new RegExp 会抛 SyntaxError；修复前整个 Kit.boot 直接失败，所有护栏失效。
        val script = """
            var k = Kit.boot({ id: 't', name: 't', pkg: 'p', policy: { riskyActivityRe: '(?i)wallet' } });
            if (!k) throw new Error('boot returned nothing');
        """.trimIndent()
        val res = JsSyntaxTestHelper.runKitWithStubs(script, prependKitSource = true)
        assertEquals("finished", res.status, "非法危险页正则应回退默认值: ${res.error}")
    }

    @Test
    fun runtimeFallbackRiskyReMatchesKotlinDefault() {
        assertTrue(
            Aj6KitRuntime.SOURCE.contains("/${KitPolicy.DEFAULT_RISKY_RE}/i"),
            "运行时回退正则必须与 KitPolicy.DEFAULT_RISKY_RE 同步"
        )
    }

    @Test
    fun kitPolicyRejectsJavaOnlyRegexDialect() {
        for (bad in listOf("(?i)wallet", "(?<=x)Pay", "(?>Pay)", "Pay++", "\\\\QPay\\\\E", "\\\\APay")) {
            val p = KitPolicy.parse("""{"riskyActivityRe": "$bad"}""")
            assertEquals(KitPolicy.DEFAULT_RISKY_RE, p.riskyActivityRe, "应拒绝 JS 不兼容写法: $bad")
            assertTrue(p.dropped.isNotEmpty(), "拒绝时应记入 dropped: $bad")
        }
        for (ok in listOf("Wallet(?=Act)", "Pay\\\\++", "(?:Wallet|Bank)Activity")) {
            val p = KitPolicy.parse("""{"riskyActivityRe": "$ok"}""")
            assertTrue(p.riskyActivityRe.startsWith(KitPolicy.DEFAULT_RISKY_RE + "|"), "合法写法应被合并: $ok -> ${p.riskyActivityRe}")
        }
    }

    @Test
    fun nonPositiveNodeTimeoutFallsBackToDefault() {
        val proj = projectOf(
            newBlock("clickNode", mapOf("timeout" to ParamValue.Num(0.0))),
            newBlock("longClickNode", mapOf("timeout" to ParamValue.Num(-5.0)))
        )
        val code = CodeGen.code(proj, markers = false)
        assertFalse(code.contains("findOne(0)") || code.contains("findOne(-5)"), code)
        assertEquals(2, Regex("""findOne\(3000\)""").findAll(code).count(), code)
    }

    @Test
    fun missingKitBootIsReportedOnce() {
        val proj = projectOf(newBlock("kitGuard"), newBlock("kitGuard"), newBlock("kitGuard"))
        val hits = Diagnose.scan(proj).filter { it.ruleId == "missing_kit_boot" }
        assertEquals(1, hits.size, "缺 kitBoot 是工程级问题，只应报一条: $hits")
        assertEquals(0, Diagnose.scan(projectOf(newBlock("kitBoot"), newBlock("kitGuard"))).count { it.ruleId == "missing_kit_boot" })
    }

    @Test
    fun deeplyNestedProjectFileDoesNotCrashLoad() {
        // 深层嵌套会让解码器 StackOverflowError；它是 Error 而非 Exception，修复前直接逃出 load 导致启动即崩。
        val depth = 100_000
        val sb = StringBuilder(depth * 60)
        sb.append("{\"root\":")
        repeat(depth) { sb.append("{\"id\":\"b\",\"type\":\"log\",\"children\":{\"body\":[") }
        sb.append("{\"id\":\"x\",\"type\":\"log\"}")
        repeat(depth) { sb.append("]}}") }
        sb.append("}")
        val raw = sb.toString()

        var writes = 0
        var backup: String? = null
        val storage = object : ProjectStorage {
            override fun loadRaw(): String = raw
            override fun saveRaw(json: String) { writes++ }
            override fun backupBroken(raw: String): String { backup = raw; return "memory://broken" }
        }
        val repo = ProjectRepo(storage)
        val msg = repo.load()
        assertNotNull(msg, "应进入损坏保护并给出提示")
        assertFalse(repo.save(), "损坏保护下不得覆盖原文件")
        assertEquals(0, writes)
        assertEquals(raw, backup)
    }
}
