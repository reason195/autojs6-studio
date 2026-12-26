package com.autojs6.studio

import com.autojs6.studio.catalog.Catalog
import com.autojs6.studio.catalog.CodeGen
import com.autojs6.studio.catalog.Friendly
import com.autojs6.studio.importer.ScriptImporter
import com.autojs6.studio.model.Templates
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class ImportTemplateUxTest {

    @Test
    fun `importer maps findOnce compass click, toastLog, launchPackage and openUrl cleanly`() {
        val src = """
            auto.waitFor();
            toastLog("开始执行任务");
            app.launchPackage("com.jingdong.app.mall");
            app.openUrl("https://pro.m.jd.com/mall/active/demo/index.html");
            textContains("领福利").findOnce().compass("p3").click();
            desc("签到按钮").findOne(3000).compass("k").click();
            setClip("口令123");
        """.trimIndent()

        val result = ScriptImporter.import(src, "uxImport")
        assertEquals(0, result.rawCount, "常见实用写法不应降级为 rawJs: ${result.project.root.children["body"]}")

        val body = result.project.root.children["body"].orEmpty()
        assertEquals(
            listOf("autoWait", "toast", "log", "launchPackage", "openUrl", "clickNode", "clickNode", "clipSet"),
            body.map { it.type }
        )

        assertEquals("开始执行任务", body[1].params["text"]?.asText())
        assertEquals("开始执行任务", body[2].params["text"]?.asText())
        assertEquals("com.jingdong.app.mall", body[3].params["pkg"]?.asText())
        assertEquals("https://pro.m.jd.com/mall/active/demo/index.html", body[4].params["url"]?.asText())

        val firstClick = body[5]
        assertEquals("textContains", firstClick.params["by"]?.asText())
        assertEquals("领福利", firstClick.params["value"]?.asText())
        assertEquals("0", firstClick.params["timeout"]?.asText())
        assertEquals("p3", firstClick.params["compass"]?.asText())

        val secondClick = body[6]
        assertEquals("desc", secondClick.params["by"]?.asText())
        assertEquals("签到按钮", secondClick.params["value"]?.asText())
        assertEquals("3000", secondClick.params["timeout"]?.asText())
        assertEquals("k", secondClick.params["compass"]?.asText())

        val generated = CodeGen.code(result.project, markers = false)
        assertContains(generated, "toast(\"开始执行任务\");")
        assertContains(generated, "log(\"开始执行任务\");")
        assertContains(generated, ".compass(\"p3\")")
        assertContains(generated, ".compass(\"k\")")
    }

    @Test
    fun `importer also refines rawJs inside extracted modules without breaking control flow`() {
        val src = """
            function runStep() {
              toastLog("进入模块");
              textContains("去完成").findOnce().compass("p3").click();
            }
            while (true) {
              toastLog("循环内不应被提取");
              sleep(500);
            }
            runStep();
        """.trimIndent()

        val result = ScriptImporter.import(src, "modEnhance")
        assertEquals(1, result.moduleCount)
        val modBody = result.project.modules.single().children["body"].orEmpty()
        assertTrue(modBody.none { it.type == "rawJs" }, "模块内语句应全部转为可视化积木: $modBody")
        assertEquals(listOf("toast", "log", "clickNode"), modBody.map { it.type })

        val rootBody = result.project.root.children["body"].orEmpty()
        assertTrue(rootBody.any { it.type == "rawJs" }, "while(true) 控制流必须保持为 rawJs")
        val rawCode = rootBody.first { it.type == "rawJs" }.params["code"]?.asText().orEmpty()
        assertContains(rawCode, "while (true)")
        assertContains(rawCode, "toastLog(\"循环内不应被提取\")")
    }

    @Test
    fun `new practical templates generate syntactically valid guarded scripts`() {
        val project = com.autojs6.studio.model.Samples.emptyProject("GuardedNative").let {
            it.copy(root = it.root.copy(children = mapOf("body" to listOf(
                com.autojs6.studio.model.newBlock("launchAndWait", mapOf("pkg" to com.autojs6.studio.model.ParamValue.Text("com.example.app"))),
                com.autojs6.studio.model.newBlock("dismissPopups"),
                com.autojs6.studio.model.newBlock("smartClick", mapOf("by" to com.autojs6.studio.model.ParamValue.Text("text"), "value" to com.autojs6.studio.model.ParamValue.Text("签到")))
            ))))
        }
        val code = CodeGen.code(project, markers = false)
        assertTrue(code.isNotBlank(), "生成代码为空")
        assertContains(code, "launchAndWait(", message = "应包含原生 launchAndWait 启动")
        assertContains(code, "dismissPopups(", message = "应包含原生 dismissPopups 防弹窗")
        assertContains(code, "smartClick(", message = "应包含原生 smartClick")
        JsSyntaxTestHelper.assertParses(code, "guarded.js")
    }

    @Test
    fun `friendly copy covers new kit params and avoids raw jargon`() {
        Catalog.all().forEach { def ->
            val desc = Friendly.describe(def.type)
            assertTrue(desc.isNotBlank(), "${def.type} 缺少友好中文说明")
            assertTrue(!desc.contains("YOLO11 NCNN"), "${def.type} 描述不应包含生硬缩写: $desc")
        }

        val kitCatName = Friendly.categoryName("kit")
        assertTrue(!kitCatName.contains("aj6_kit"), "分类名不应暴露生硬缩写: $kitCatName")

        val requiredHints = mapOf(
            "clickNode" to listOf("by", "value", "expr", "timeout", "compass"),
            "kitBoot" to listOf("pkg", "name", "maxRuntimeMs"),
            "kitOpenDeepLink" to listOf("url"),
            "kitWaitFor" to listOf("by", "match", "value", "timeoutMs"),
            "kitClick" to listOf("by", "match", "value", "compass"),
            "kitWaitCountdown" to listOf("minDwellSec", "graceSec"),
            "kitFinish" to listOf("result")
        )
        requiredHints.forEach { (type, keys) ->
            keys.forEach { key ->
                assertTrue(
                    Friendly.paramHint(type, key).isNotBlank(),
                    "$type.$key 缺少参数友好提示"
                )
            }
        }
    }
}
