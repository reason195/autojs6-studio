package com.autojs6.studio

import com.autojs6.studio.catalog.CodeGen
import com.autojs6.studio.model.Block
import com.autojs6.studio.model.ParamValue
import com.autojs6.studio.model.Project
import com.autojs6.studio.model.Samples
import com.autojs6.studio.model.newBlock
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * 第五轮审查（2026-12-10）：运行时 / 代码生成。
 * 这些问题都在生成阶段静默产出坏脚本：体检不报错，推到真机才发现语法错误、永久挂起或读不到数据。
 */
class FifthRoundFixesTest {

    private fun projectWith(vararg blocks: Block): Project {
        val base = Samples.emptyProject()
        return base.copy(root = base.root.copy(children = mapOf("body" to blocks.toList())))
    }

    private fun gen(vararg blocks: Block): String = CodeGen.code(projectWith(*blocks))

    private fun text(v: String) = ParamValue.Text(v)

    @Test
    fun identifierWithSurroundingSpacesIsTrimmedInGeneratedCode() {
        // Diagnose 与 CodeGen 校验时 trim，生成时却不 trim：「 count 」校验通过，产出 `let  count  = …`
        // 虽能运行，但 forOf / tryCatch 等拼进 `(… of …)` 的位置会带上空白，与校验口径不一致。
        val js = gen(
            newBlock("varSet", mapOf("name" to text(" count "), "expr" to text("1"))),
            newBlock("existsVar", mapOf("var" to text("\tok "), "value" to text("x")))
        )
        assertContains(js, "let count = 1")
        assertContains(js, "let ok = ")
        assertFalse(js.contains("非法标识符"), js)
        JsSyntaxTestHelper.assertParses(js)
    }

    @Test
    fun selectorExpressionWithTrailingSemicolonStillParses() {
        val js = gen(newBlock("nodeTextVar", mapOf("var" to text("t"), "expr" to text("text(\"a\"); "))))
        assertContains(js, "(text(\"a\")).findOne(")
        JsSyntaxTestHelper.assertParses(js)
    }

    @Test
    fun nonFiniteNumbersFallBackInsteadOfHangingForever() {
        assertEquals(0.0, text("NaN").asNumber())
        assertEquals(7.0, text("Infinity").asNumber(7.0))
        assertEquals(3.0, ParamValue.Num(Double.NEGATIVE_INFINITY).asNumber(3.0))
        assertTrue(text("NaN").asNumber(Double.NaN).isNaN(), "NaN 哨兵用法必须保持")

        // 旧行为：Infinity.toLong() = Long.MAX_VALUE → sleep(9223372036854775807)，脚本永久挂起。
        listOf(text("Infinity"), ParamValue.Num(Double.POSITIVE_INFINITY), ParamValue.Num(-500.0)).forEach { ms ->
            val js = gen(newBlock("sleep", mapOf("ms" to ms)))
            assertContains(js, "sleep(0);")
            assertFalse(js.contains(Long.MAX_VALUE.toString()), js)
        }
        val retry = gen(newBlock("retry", mapOf("times" to ParamValue.Num(2.0), "delay" to ParamValue.Num(-100.0))))
        assertContains(retry, "sleep(0);")
        JsSyntaxTestHelper.assertParses(retry)
    }

    @Test
    fun findImageClampsThresholdChecksTemplateAndRecyclesIt() {
        val nan = gen(newBlock("findImage", mapOf("var" to text("pt"), "th" to text("NaN"))))
        assertContains(nan, "threshold: 0.8")
        val big = gen(newBlock("findImage", mapOf("var" to text("pt"), "th" to ParamValue.Num(5.0))))
        assertContains(big, "threshold: 1.0")

        // 模板图先读进变量：读失败（路径错）时不把 null 传给 findImage，用完 recycle 释放 native 内存。
        val tpl = Regex("let (_tpl\\d+) = images\\.read\\(").find(big)?.groupValues?.get(1)
            ?: error("模板图必须先存进临时变量：\n$big")
        assertContains(big, "let pt = $tpl ? images.findImage(images.captureScreen(), $tpl,")
        assertContains(big, "$tpl.recycle();")
        assertTrue(big.indexOf("images.findImage(") < big.indexOf("$tpl.recycle()"), "必须先找图再回收模板")
        JsSyntaxTestHelper.assertParses(big)
    }

    @Test
    fun httpGetLeavesResponseBodyForTheUser() {
        // body.string() 只能读一次；旧代码在日志里先读掉，用户后面再读就是空串。
        val js = gen(newBlock("httpGet", mapOf("var" to text("res"), "url" to text("https://example.com"))))
        assertContains(js, "let res = http.get(\"https://example.com\");")
        assertFalse(js.contains("+ res.body.string()"), js)
        JsSyntaxTestHelper.assertParses(js)
    }

    @Test
    fun rawJsIsEmittedVerbatimButStillRegistersItsLets() {
        // rawJs 里的第二个 `let y` 是用户原文，不应被悄悄改成赋值。
        val dup = gen(newBlock("rawJs", mapOf("code" to text("let y = 1;\nlet y = 2;"))))
        assertContains(dup, "let y = 1;\nlet y = 2;")

        // rawJs 先声明 z，后面的 varSet z 应降级成赋值，整段仍可编译。
        val js = gen(
            newBlock("rawJs", mapOf("code" to text("let z = 1;"))),
            newBlock("varSet", mapOf("name" to text("z"), "expr" to text("2")))
        )
        assertContains(js, "let z = 1;")
        assertContains(js, "\nz = 2")
        JsSyntaxTestHelper.assertParses(js)
    }

    @Test
    fun nestedRawJsTemplateLiteralIsNotReindented() {
        val raw = newBlock("rawJs", mapOf("code" to text("let s = `第一行\n第二行`;\nlog(s);")))
        val js = gen(newBlock("if", mapOf("cond" to text("true"))).copy(children = mapOf("body" to listOf(raw))))
        assertContains(js, "`第一行\n第二行`", message = "多行模板字面量内部不得被插入缩进")
        assertFalse(js.contains('\u0001'), "内部行首标记必须在出口去掉")
        // 不含反引号的 rawJs 仍正常缩进。
        val plain = newBlock("rawJs", mapOf("code" to text("log(1);")))
        val js2 = gen(newBlock("if", mapOf("cond" to text("true"))).copy(children = mapOf("body" to listOf(plain))))
        assertContains(js2, "\n  log(1);")
    }

    @Test
    fun generatedTempVarsAvoidNamesTheUserDeclared() {
        // 用户变量恰好叫 _node1：旧代码再生成 `let _node1`，同作用域重复声明，整段脚本不执行。
        val js = gen(
            newBlock("varSet", mapOf("name" to text("_node1"), "expr" to text("0"))),
            newBlock("nodeTextVar", mapOf("var" to text("t"), "value" to text("x")))
        )
        assertContains(js, "let _node2 = ")
        assertEquals(1, Regex("let _node1\\b").findAll(js).count(), js)
        JsSyntaxTestHelper.assertParses(js)
    }
}
