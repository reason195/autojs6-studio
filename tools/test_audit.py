"""tools/audit.py 的自测（不需要 JDK）。

    python3 -m unittest discover -s tools -p 'test_*.py' -v

函数体识别是手写的近似扫描器，每条用例都对应过一次误报或漏报：
expect fun 把后面的 object 当成函数体、表达式体 `fun x() = ...` 让下一行顶层
`val y = z.let { ... }` 被误报、字符字面量 `'{'` 打乱括号配对。
"""

from __future__ import annotations

import importlib.util
import re
import sys
import tempfile
import textwrap
import unittest
from pathlib import Path

HERE = Path(__file__).resolve().parent
_spec = importlib.util.spec_from_file_location("audit", HERE / "audit.py")
audit = importlib.util.module_from_spec(_spec)
sys.modules["audit"] = audit  # dataclass 解析注解时要能按模块名找到它
_spec.loader.exec_module(audit)


def flagged(src: str) -> list[str]:
    """src 里落在函数体内的 `Regex("...")` 的模式，按出现顺序。"""
    with tempfile.TemporaryDirectory() as d:
        p = Path(d) / "X.kt"
        p.write_text(textwrap.dedent(src).lstrip("\n"), encoding="utf-8")
        body = audit._function_body_lines(p)
        lines = p.read_text(encoding="utf-8").splitlines()
    return [m for i, l in enumerate(lines, 1) if i in body for m in re.findall(r'Regex\("([^"]*)"', l)]


class FunctionBodyTest(unittest.TestCase):
    def test_block_body_vs_constants(self):
        self.assertEqual(flagged('''
            private val TOP = Regex("out")
            object O {
                private val A = Regex("out")
                fun f(s: String): Boolean {
                    val r = Regex("in")
                    return r.matches(s)
                }
            }
        '''), ["in"])

    def test_bodyless_fun_does_not_swallow_next_brace(self):
        self.assertEqual(flagged('''
            expect fun platformName(): String
            object Holder {
                val R = Regex("out")
            }
            abstract class B {
                abstract fun g(): Int
                val S = Regex("out")
            }
            interface I {
                fun h(): Int
                companion object {
                    val T = Regex("out")
                }
            }
        '''), [])

    def test_expression_body(self):
        self.assertEqual(flagged('''
            fun one(s: String) = Regex("in").find(s)
            val TOP = listOf(1).let { Regex("out") }
            fun two(
                a: Int = 1,
                b: String = "x"
            ) = run {
                Regex("in2")
            }
            val AFTER = setOf(1).let { Regex("out2") }
            fun three(): Regex =
                Regex("in3")
            class C { fun k() = 1 }
            val LAST = Regex("out3")
        '''), ["in", "in2", "in3"])

    def test_default_param_is_not_expression_body(self):
        self.assertEqual(flagged('''
            fun h(
                a: Int = 1
            ): Int {
                return Regex("in").find("")?.range?.first ?: a
            }
            val X = Regex("out")
        '''), ["in"])

    def test_braces_in_strings_and_chars(self):
        self.assertEqual(flagged('''
            fun f(c: Char) = when (c) {
                '{', '[' -> 1
                else -> 0
            }
            val S = "}{"
            private val OUT = Regex("out")
            fun g() {
                val t = """ } """
                Regex("in")
            }
            // fun h() {
            val OUT2 = Regex("out2")
        '''), ["in"])


class DynamicRegexTest(unittest.TestCase):
    def test_runtime_patterns_are_skipped(self):
        self.assertTrue(audit._is_dynamic_regex('    val r = Regex(pattern)'))
        self.assertTrue(audit._is_dynamic_regex('    val r = Regex("^$name\\\\b")'))
        self.assertTrue(audit._is_dynamic_regex('    val r = Regex("""(${words.joinToString("|")})""")'))

    def test_static_patterns_are_reported(self):
        self.assertFalse(audit._is_dynamic_regex('    val r = Regex("a\\\\d+")'))
        self.assertFalse(audit._is_dynamic_regex('    val r = Regex("""\\d+$""")'), "行尾锚点 $ 不是插值")


class RepoTest(unittest.TestCase):
    def test_known_false_positives_stay_fixed(self):
        report = audit.Report()
        audit.check_inline_regex(report)
        locs = [f.location for f in report.findings]
        for name in ("UrlSecurity.kt", "ScriptLint.kt"):
            self.assertFalse([l for l in locs if name in l], f"{name} 的常量正则又被当成函数体内现编")

    def test_repo_has_no_studio_package_literals_outside_single_source(self):
        report = audit.Report()
        audit.check_studio_package_single_source(report)
        self.assertEqual([f.location for f in report.findings], [],
                         "shared 里又出现了 Studio 包名硬编码；改用 StudioAppIds.isStudio")

    def test_repo_version_is_derivable(self):
        report = audit.Report()
        audit.check_version_single_source(report)
        errors = [f.message for f in report.errors if f.rule == "version"]
        self.assertEqual(errors, [], "versionCode 推导/版本号格式检查不应在仓库上报错")


class VersionCodeTest(unittest.TestCase):
    def test_formula_matches_documented_value(self):
        self.assertEqual(audit.version_code("1.0.7"), 10007)

    def test_derivation_is_monotonic(self):
        codes = [audit.version_code(v) for v in ("1.0.0", "1.0.1", "1.1.0", "2.0.0")]
        self.assertEqual(codes, sorted(codes))
        self.assertEqual(len(codes), len(set(codes)))

    def test_malformed_versions_are_rejected(self):
        for bad in ("1.0", "1.0.x", "", "1.2.3.4", "100.0.0"):
            with self.assertRaises(ValueError):
                audit.version_code(bad)


class BuildGuardTest(unittest.TestCase):
    def test_version_code_literal_is_rejected(self):
        errors = audit.version_code_derivation_errors("defaultConfig { versionCode = 8 }")
        self.assertTrue(any("字面量" in e for e in errors), errors)

    def test_derived_version_code_is_accepted(self):
        src = '''
            val appVersion = providers.gradleProperty("x.version").get()
            fun versionCodeOf(version: String): Int {
                val parts = version.trim().split(".")
                return major * 10000 + minor * 100 + patch
            }
            android { defaultConfig { versionCode = versionCodeOf(appVersion) } }
        '''
        self.assertEqual(audit.version_code_derivation_errors(src), [])

    def test_studio_package_literals_found_but_comments_skipped(self):
        src = '''
            // "com.autojs6.studio" 在注释里不算
            if (pkg == "com.autojs6.studio") return
            if (pkg != "com.autojs6.studio.debug") return
            import com.autojs6.studio.config.StudioAppIds
        '''
        self.assertEqual(audit.studio_package_literal_lines(src), [3, 4])


class DocCodeRefsTest(unittest.TestCase):
    MAIN = """
        when (action) {
            "guide" -> state.openQuickStart()
            "run" -> state.showPane(Pane.RUN)
        }
        when (System.getenv("A6STUDIO_SCREENSHOT_PANE")?.trim()?.lowercase()) {
            "code" -> state.showPane(Pane.CODE)
            "diag" -> state.showPane(Pane.DIAG)
        }
    """
    SHORTCUTS = """
        ev.key == Key.F5 -> { state.run(); true }
        ev.key == Key.F7 -> { state.showPane(Pane.DIAG); true }
        ev.key == Key.F8 -> { state.openAudit(); true }
        ev.key == Key.F9 -> { state.openRecorder(); true }
    """

    def test_valid_refs_pass(self):
        readme = "A6STUDIO_SCREENSHOT_PANE=code|diag\nA6STUDIO_SCREENSHOT_ACTION=guide|run\nF5 F7 Ctrl+Z\n"
        self.assertEqual(audit.doc_code_ref_warnings(readme, self.MAIN, self.SHORTCUTS, "val x = 1"), [])

    def test_unknown_screenshot_values_and_fkey_flagged(self):
        readme = "A6STUDIO_SCREENSHOT_PANE=test|code\nA6STUDIO_SCREENSHOT_ACTION=tests\nF6\n"
        msgs = [m for m, _ in audit.doc_code_ref_warnings(readme, self.MAIN, self.SHORTCUTS, "val x = 1")]
        self.assertTrue(any("PANE" in m and "test" in m for m in msgs), msgs)
        self.assertTrue(any("ACTION" in m and "tests" in m for m in msgs), msgs)
        self.assertTrue(any("F6" in m for m in msgs), msgs)

    def test_unknown_dollar_ref_flagged(self):
        readme = "用 `$setScreen` 写用例\n"
        msgs = [m for m, _ in audit.doc_code_ref_warnings(readme, self.MAIN, self.SHORTCUTS, "val x = 1")]
        self.assertTrue(any("$setScreen" in m for m in msgs), msgs)
        stub = "见测试页\n"
        msgs = [m for m, _ in audit.doc_code_ref_warnings(stub, self.MAIN, self.SHORTCUTS, "val x = 1")]
        self.assertTrue(any("测试页" in m for m in msgs), msgs)

    def test_repo_readme_refs_match_code(self):
        report = audit.Report()
        audit.check_doc_code_refs(report)
        self.assertEqual([f.message for f in report.findings], [])


if __name__ == "__main__":
    unittest.main()
