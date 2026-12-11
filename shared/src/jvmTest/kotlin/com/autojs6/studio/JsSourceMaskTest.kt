package com.autojs6.studio

import com.autojs6.studio.diagnose.Diagnose
import com.autojs6.studio.model.Block
import com.autojs6.studio.model.ParamValue
import com.autojs6.studio.model.Project
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * 第七轮审查（2026-12-10）：rawJs 的扫描器要认得正则字面量。
 * 旧实现把 `/"x"/` 里的引号当成字符串起点，之后的引号全部错位，带正则的脚本可能整段被吞掉。
 */
class JsSourceMaskTest {
    private fun stripped(code: String) = Diagnose.stripJsCommentsAndStrings(code)

    @Test
    fun regexLiteralWithQuotesDoesNotStartAString() {
        assertEquals(
            "const a =  ; const b = 1;",
            stripped("""const a = /"x"/; const b = 1;""")
        )
    }

    @Test
    fun regexKeepsCharacterClassAndEscapedSlash() {
        // 字符类里的 `/` 不结束正则；`\/` 是转义而不是结束。
        assertEquals("const a =  ; b;", stripped("""const a = /a[/]b/; b;"""))
        assertEquals("const a =  ; b;", stripped("""const a = /a\/b/; b;"""))
    }

    @Test
    fun divisionIsNotMistakenForRegex() {
        assertEquals("x = a / b / c; y =   / 2;", stripped("""x = a / b / c; y = "q" / 2;"""))
    }

    @Test
    fun regexAfterKeywordIsRecognized() {
        // `return` 后面只能是表达式，`/` 一定是正则起点
        assertEquals("f(); { return  .test(1) } g();", stripped("f(); { return /x/.test(1) } g();"))
        assertEquals("a = typeof  ; b;", stripped("a = typeof /x/; b;"))
    }

    @Test
    fun stringsAndCommentsAreStillStripped() {
        assertEquals("const s =  ; const c = 1;", stripped("""const s = 'it\'s'; const c = 1;"""))
        assertEquals("a; \n b;", stripped("a; /* 多行\n注释 */ b;"))
        assertEquals("const c = 1; \nc = 2;", stripped("const c = 1; // it's \"x\"\nc = 2;"))
    }

    @Test
    fun lineBreaksArePreserved() {
        // 块注释里的换行要保留；未闭合的跨行字符串停在本行，换行同样保留。
        val out = stripped("a; /* x\ny */ b; 's\nt'; c;")
        assertEquals(2, out.count { it == '\n' }, "剥离后的换行数要与原文本一致，后续按行匹配才不会错位")
    }

    @Test
    fun constReassignIsStillDetectedAroundRegex() {
        fun hits(code: String) = Diagnose.scan(
            Project(root = Project.rootBlock().copy(
                children = mapOf("body" to listOf(Block("r", "rawJs", params = mapOf("code" to ParamValue.Text(code)))))
            ))
        ).filter { it.ruleId == "rawjs_const_reassign" }.map { it.title }

        assertEquals(listOf("const 变量「c」疑似被重新赋值"), hits("""const r = /"x"/; const c = 1; c = 2;"""))
        assertEquals(emptyList<String>(), hits("""const r = /"x"/; const c = 1; const d = `${'$'}{c}`;"""))
        assertEquals(emptyList<String>(), hits("""const r = /c = 2/; const c = 1;"""))
    }
}
