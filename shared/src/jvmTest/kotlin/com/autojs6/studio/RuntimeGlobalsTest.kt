package com.autojs6.studio

import com.autojs6.studio.catalog.CodeGen
import com.autojs6.studio.diagnose.AutoJs6Globals
import com.autojs6.studio.diagnose.Diagnose
import com.autojs6.studio.model.MemoryProjectStorage
import com.autojs6.studio.model.ParamValue
import com.autojs6.studio.model.Samples
import com.autojs6.studio.model.StudioModule
import com.autojs6.studio.model.newBlock
import com.autojs6.studio.store.ProjectRepo
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 第六轮审查：用户变量 / 函数 / 模块参数遮蔽 AutoJs6 内置 API。
 * `let text = "标题"` 之后 `text("确定").findOne()` 调到的是字符串，只有推到真机才报错。
 */
class RuntimeGlobalsTest {

    private fun projectWith(vararg blocks: com.autojs6.studio.model.Block): com.autojs6.studio.model.Project {
        val base = Samples.emptyProject()
        return base.copy(root = base.root.copy(children = mapOf("body" to blocks.toList())))
    }

    @Test
    fun variableNamedLikeGlobalApiIsFlaggedAndSkipped() {
        val js = CodeGen.code(projectWith(newBlock("varSet", mapOf("name" to ParamValue.Text("text"), "expr" to ParamValue.Text("1")))))
        assertTrue(js.contains("与内置 API 同名，已跳过"), js)
        val issues = Diagnose.scan(projectWith(newBlock("varSet", mapOf("name" to ParamValue.Text("text"), "expr" to ParamValue.Text("1")))))
        val hit = issues.single { it.ruleId == "shadow_builtin" }
        assertEquals(com.autojs6.studio.diagnose.Level.WARN, hit.level, "普通名字冲突只是提醒，不是错误")
        assertTrue(hit.hint.contains("myText"), hit.hint)
    }

    @Test
    fun ordinaryNamesStillGenerateAndPassDiagnosis() {
        val p = projectWith(newBlock("varSet", mapOf("name" to ParamValue.Text("title"), "expr" to ParamValue.Text("1"))))
        assertTrue(CodeGen.code(p).contains("let title = 1;"))
        assertTrue(Diagnose.scan(p).none { it.ruleId == "shadow_builtin" })
        // 只是链式方法名、不是全局函数的名字，不拦。
        listOf("enabled", "checked", "row", "count").forEach { assertNull(AutoJs6Globals.reservedKind(it), it) }
    }

    @Test
    fun kitRuntimeNamesStayErrors() {
        val p = projectWith(newBlock("funcDef", mapOf("name" to ParamValue.Text("Kit"))))
        val hit = Diagnose.scan(p).single { it.title.contains("护栏运行时保留名") }
        assertEquals(com.autojs6.studio.diagnose.Level.ERROR, hit.level)
    }

    @Test
    fun moduleParameterShadowingGlobalIsFlagged() {
        val mod = StudioModule(id = "m1", name = "点击", args = "images, ok")
        val p = Samples.emptyProject().copy(modules = listOf(mod))
        val hits = Diagnose.scan(p).filter { it.ruleId == "shadow_builtin" }.toList()
        assertEquals(listOf("images"), hits.map { it.title.substringAfter("参数 ").substringBefore(' ') })
        assertTrue(hits.none { it.title.contains(" ok") }, "普通参数名不应被报")
    }

    @Test
    fun everyListedNameIsAValidIdentifier() {
        // 名单里混进非法标识符（含空格、关键字）会让这条规则永远命中不到。
        assertTrue(AutoJs6Globals.dangerousShadows.all { Diagnose.isJsIdentifier(it) })
        assertTrue(AutoJs6Globals.dangerousShadows.contains("text"))
    }
}
