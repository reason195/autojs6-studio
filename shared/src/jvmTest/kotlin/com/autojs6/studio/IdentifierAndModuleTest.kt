package com.autojs6.studio

import com.autojs6.studio.catalog.CodeGen
import com.autojs6.studio.diagnose.Diagnose
import com.autojs6.studio.diagnose.Level
import com.autojs6.studio.model.MemoryProjectStorage
import com.autojs6.studio.model.ParamValue
import com.autojs6.studio.model.Project
import com.autojs6.studio.model.Samples
import com.autojs6.studio.model.StudioModule
import com.autojs6.studio.model.newBlock
import com.autojs6.studio.store.ProjectRepo
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** L10 (module matching) and L11 (identifier params). */
class IdentifierAndModuleTest {

    private val json = kotlinx.serialization.json.Json { encodeDefaults = true }


    private fun projectWith(vararg blocks: com.autojs6.studio.model.Block, modules: List<StudioModule> = emptyList()): Project {
        val base = Samples.emptyProject()
        return base.copy(root = base.root.copy(children = mapOf("body" to blocks.toList())), modules = modules)
    }

    @Test
    fun `identifier check accepts plain names and rejects the rest`() {
        listOf("a", "_x", "\$el", "task2", "camelCase").forEach { assertTrue(Diagnose.isJsIdentifier(it), it) }
        listOf("2x", "my var", "a-b", "let", "if", "x.y", "名字").forEach { assertFalse(Diagnose.isJsIdentifier(it), it) }
    }

    @Test
    fun `invalid variable name is reported as an error`() {
        val p = projectWith(newBlock("varSet", mapOf("name" to ParamValue.Text("my var"))))
        val issues = Diagnose.scan(p).filter { it.level == Level.ERROR }
        assertTrue(issues.any { it.title.contains("my var") }, issues.joinToString { it.title })
    }

    @Test
    fun `valid variable name is not reported`() {
        val p = projectWith(newBlock("varSet", mapOf("name" to ParamValue.Text("count"))))
        assertTrue(Diagnose.scan(p).none { it.title.startsWith("名称不是合法标识符") })
    }

    @Test
    fun `nodeTextVar quotes the label in its log line`() {
        val p = projectWith(newBlock("nodeTextVar", mapOf("var" to ParamValue.Text("t"))))
        assertContains(CodeGen.code(p), "log(\"t = \" + t);")
    }

    @Test
    fun `modules with colliding sanitized names get distinct functions`() {
        // 清洗把空格和连字符都变成 `_`：两个模块都会得到 mod_A_B。JS 里后者覆盖前者，
        // 调用方按 id 找到模块、却执行了另一个函数体。
        val a = StudioModule(id = "m1", name = "A B")
        val b = StudioModule(id = "m2", name = "A-B")
        val p = projectWith(
            newBlock("moduleCall", mapOf("module" to ParamValue.Text("m1"))),
            newBlock("moduleCall", mapOf("module" to ParamValue.Text("m2"))),
            modules = listOf(a, b)
        )
        val code = CodeGen.code(p)
        assertContains(code, "function mod_A_B(")
        assertContains(code, "function mod_A_B_2(")
        assertContains(code, "mod_A_B();")
        assertContains(code, "mod_A_B_2();")
    }

    @Test
    fun `moduleCall matches by id, not by name`() {
        val a = StudioModule(id = "m1", name = "签到")
        val b = StudioModule(id = "m2", name = "领券")
        // The block points at m2's id; m1's name must not capture it.
        val p = projectWith(newBlock("moduleCall", mapOf("module" to ParamValue.Text("m2"))), modules = listOf(a, b))
        val code = CodeGen.code(p)
        assertContains(code, "mod_领券();")
        assertFalse(code.lines().any { it.trim() == "mod_签到();" })
    }

    @Test
    fun `old projects storing a module name are migrated to its id on load`() {
        val m = StudioModule(id = "m1", name = "签到")
        val p = projectWith(newBlock("moduleCall", mapOf("module" to ParamValue.Text("签到"))), modules = listOf(m))
        val raw = json.encodeToString(Project.serializer(), p)
        val repo = ProjectRepo(MemoryProjectStorage(raw))
        repo.load()
        val call = repo.current.root.children["body"].orEmpty().single()
        assertEquals("m1", call.params["module"]?.asText())
        assertContains(CodeGen.code(repo.current), "mod_签到();")
    }

    @Test
    fun `module name collision by cleaned identifier is deduped by codegen and only info`() {
        val a = StudioModule(id = "m1", name = "foo bar")
        val b = StudioModule(id = "m2", name = "foo-bar")
        val call = newBlock("moduleCall", mapOf("module" to ParamValue.Text("m2")))
        val p = projectWith(call, modules = listOf(a, b))
        // CodeGen 用 uniqueModuleNames 自动改成 mod_foo_bar / mod_foo_bar_2，不会互相覆盖，
        // 因此不能再报阻断性 ERROR，只给 INFO 提示；生成的调用也指向 _2 函数。
        val issues = Diagnose.scan(p)
        assertFalse(issues.any { it.level == Level.ERROR && it.title.contains("模块名") }, issues.toString())
        assertTrue(issues.any { it.title.contains("模块名相近") }, issues.toString())
        val code = CodeGen.code(p)
        assertContains(code, "function mod_foo_bar(")
        assertContains(code, "function mod_foo_bar_2(")
        assertContains(code, "mod_foo_bar_2();")
    }
}
