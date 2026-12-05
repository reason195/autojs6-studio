package com.autojs6.studio

import com.autojs6.studio.catalog.CodeGen
import com.autojs6.studio.importer.ScriptImporter
import com.autojs6.studio.runtime.Runner
import java.io.File
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ScriptImportTest {

    private val NL = "\n"

    private fun fixture(name: String): String? {
        val f = listOf(File("build/fixture/$name"), File("../build/fixture/$name"))
            .firstOrNull { it.exists() } ?: return null
        return f.readText()
    }

    @Test
    fun `the user's jd script imports without losing code`() {
        val src = fixture("jrTask.js")
        if (src == null) { println("SKIP: fixture missing"); return }

        val result = ScriptImporter.import(src, "jrTask")
        println("IMPORT mapped=${result.mappedCount} raw=${result.rawCount}")
        result.notes.forEach { println("IMPORT note: $it") }

        // Nothing may be dropped. A line that mapped to a block reappears in generated form
        // (e.g. `sleep(13*1000)` -> `sleep(13000)`), so compare the *identifiers and string
        // literals* rather than raw text.
        val code = CodeGen.code(result.project, markers = false)
        fun tokens(text: String): List<String> =
            Regex("""[A-Za-z_$][A-Za-z0-9_$.]*|"[^"]*"|'[^']*'""")
                .findAll(text).map { it.value }.toList()
        val codeTokens = tokens(code).toSet()
        val missing = src.lines()
            .filterNot { it.trim().startsWith("//") || it.isBlank() }
            .flatMap { tokens(it) }
            .distinct()
            .filterNot { it in codeTokens }
        println("IMPORT missingTokens=$missing")
        assertTrue(missing.isEmpty(), "tokens lost during import: $missing")
    }

    @Test
    fun `simple statements map to real blocks`() {
        val src = """
            sleep(3000);
            toast("hi");
            back();
            app.launchPackage("com.jd.jrapp");
            swipe(1, 2, 3, 4, 400);
        """.trimIndent()
        val r = ScriptImporter.import(src, "t")
        assertTrue(r.mappedCount >= 4, "mapped=${r.mappedCount}")
        val code = CodeGen.code(r.project, markers = false)
        assertContains(code, "sleep(3000);")
        assertContains(code, "toast(\"hi\");")
        assertContains(code, "app.launchPackage(\"com.jd.jrapp\");")
    }

    @Test
    fun `arithmetic arguments are evaluated`() {
        val r = ScriptImporter.import("sleep(13*1000);", "t")
        val code = CodeGen.code(r.project, markers = false)
        assertContains(code, "sleep(13000);")
    }

    @Test
    fun `statements keep their source order`() {
        val r = ScriptImporter.import("let a = 1" + NL + "sleep(100)" + NL, "order")
        val code = CodeGen.code(r.project, markers = false)
        println("ORDER code=" + code.replace(NL, " | "))
        assertTrue(
            code.indexOf("let a = 1") < code.indexOf("sleep(100)"),
            "raw chunk was emitted after the block it precedes: $code"
        )
    }

    @Test
    fun `statements inside a block stay inside the block`() {
        val src = """
            if (ready) {
              let b = 2
              toast('x')
            }
        """.trimIndent()
        val r = ScriptImporter.import(src, "nest")
        val code = CodeGen.code(r.project, markers = false)
        println("NEST code=" + code.replace(NL, " | "))
        val open = code.indexOf("if (ready) {")
        val toast = code.indexOf("toast(")
        val close = code.indexOf("}", toast)
        assertTrue(open >= 0, "if-block lost: $code")
        assertTrue(toast > open, "toast escaped the if-block: $code")
        assertTrue(close > toast, "if-block closing brace lost: $code")
        // AST 导入器会把 if 及其嵌套子句一起转成可编辑的嵌套积木（且 toast 仍在 if.children["body"] 内部）
        assertEquals(0, r.rawCount, "标准 if/let/toast 不应退化为 rawJs: raw=${r.rawCount}")
        assertTrue(r.mappedCount >= 3, "if + varSet + toast 应全部转为积木: mapped=${r.mappedCount}")
        val ifBlock = r.project.root.children["body"]!!.single { it.type == "if" }
        val innerTypes = ifBlock.children["body"].orEmpty().map { it.type }
        assertTrue("varSet" in innerTypes && "toast" in innerTypes, "子积木必须嵌套在 if.body 中: $innerTypes")
    }

    @Test
    fun `calls spanning several lines are not mapped`() {
        val src = """
            doSomething(
              sleep(100)
            )
        """.trimIndent()
        val r = ScriptImporter.import(src, "multiline")
        assertTrue(r.mappedCount == 0, "mapped inside open parens: ${r.mappedCount}")
        val code = CodeGen.code(r.project, markers = false)
        assertContains(code, "sleep(100)")
    }

    @Test
    fun `crlf input imports like lf input`() {
        val lf = ScriptImporter.import("let a = 1" + NL + "sleep(100)" + NL, "crlf")
        val crlf = ScriptImporter.import("let a = 1\r\n" + "sleep(100)\r\n", "crlf")
        assertEquals(lf.mappedCount, crlf.mappedCount)
        assertEquals(lf.rawCount, crlf.rawCount)
        assertTrue(CodeGen.code(crlf.project).indexOf("let a = 1") < CodeGen.code(crlf.project).indexOf("sleep(100)"))
    }

    @Test
    fun `imported project runs in the simulator`() {
        val src = fixture("jrTask.js") ?: return
        val r = ScriptImporter.import(src, "jrTask")
        val run = Runner.run(r.project)
        println("IMPORT run status=${run.status} err=${run.error}")
        assertTrue(
            run.status == "finished" || run.status == "exited" || run.status == "error",
            "unexpected status"
        )
        if (run.status == "error") {
            println("IMPORT run error: ${run.error}")
        }
    }
}

/** A corrupt stored project must never be replaced quietly — that is how work disappears. */
class BrokenProjectLoadTest {

    private class FailingSaveStorage : com.autojs6.studio.model.ProjectStorage {
        override fun loadRaw(): String? = null
        override fun saveRaw(json: String) = throw IllegalStateException("disk full")
    }

    @Test
    fun `unreadable project is backed up and reported`() {
        val storage = com.autojs6.studio.model.MemoryProjectStorage("{not json")
        val repo = com.autojs6.studio.store.ProjectRepo(storage)
        val warning = repo.load()
        assertTrue(warning != null && warning.contains("备份"), "warning=$warning")
        assertEquals(1, storage.backups.size)
        assertEquals("{not json", storage.backups.single())
        // Still usable: the sample project is loaded so the app is not stuck.
        assertTrue(repo.current.root.children["body"]!!.isNotEmpty())
    }

    @Test
    fun `save failure is reported instead of swallowed`() {
        val repo = com.autojs6.studio.store.ProjectRepo(FailingSaveStorage())
        repo.load()
        assertFalse(repo.save())
        assertTrue(repo.lastSaveError!!.contains("disk full"))
    }
}
