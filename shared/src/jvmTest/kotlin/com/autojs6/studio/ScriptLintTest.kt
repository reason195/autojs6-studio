package com.autojs6.studio

import com.autojs6.studio.diagnose.lintScriptOrNull
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class ScriptLintTest {
    private fun rules(src: String): List<String> = assertNotNull(lintScriptOrNull(src)).map { it.ruleId }

    @Test fun constReassignFlagged() {
        assertTrue("lint_const_reassign" in rules("const a = 1;\na = 2;\n"))
    }

    @Test fun letReassignClean() {
        assertTrue(rules("let a = 1;\na = 2;\n").isEmpty())
    }

    @Test fun unreachableAfterReturn() {
        assertTrue("lint_unreachable" in rules("function f() {\n  return 1;\n  log(2);\n}\n"))
    }

    @Test fun endlessLoopFlaggedButBreakIsFine() {
        assertTrue("lint_endless_loop" in rules("while (true) {\n  sleep(100);\n}\n"))
        assertTrue("lint_endless_loop" !in rules("while (true) {\n  if (x) break;\n}\n"))
    }

    @Test fun imageWithoutRecycle() {
        assertTrue("lint_image_recycle" in rules("let img = images.read('/sdcard/a.png');\n"))
        assertTrue("lint_image_recycle" !in rules("let img = images.read('/sdcard/a.png');\nimg.recycle();\n"))
    }

    @Test fun syntaxErrorReported() {
        assertTrue("lint_syntax" in rules("let = ;\n"))
    }
}
