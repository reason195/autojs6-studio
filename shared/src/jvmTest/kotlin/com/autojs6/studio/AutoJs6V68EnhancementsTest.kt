package com.autojs6.studio

import com.autojs6.studio.bridge.DeviceFilesListPage
import com.autojs6.studio.bridge.DeviceInfo
import com.autojs6.studio.bridge.DevicePluginStatus
import com.autojs6.studio.bridge.DeviceScriptEntry
import com.autojs6.studio.catalog.CodeGen
import com.autojs6.studio.diagnose.Diagnose
import com.autojs6.studio.diagnose.Level
import com.autojs6.studio.importer.ScriptImporter
import com.autojs6.studio.model.ParamValue
import com.autojs6.studio.model.Project
import com.autojs6.studio.model.Samples
import com.autojs6.studio.model.newBlock
import com.autojs6.studio.ui.filterDeviceJsScripts
import com.autojs6.studio.ui.formatDeviceDocContent
import com.autojs6.studio.ui.formatExplainSelectorResult
import com.autojs6.studio.ui.parseYoloDetectionsAsLayoutNodes
import com.autojs6.studio.ui.resolveDeviceDocUri
import com.autojs6.studio.ui.scanDeviceJsScripts
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 覆盖 AutoJs6 v6.8.1 全量优化：
 *  1) Rhino AST 将顶层函数拆成 StudioModule（模块）+ moduleCall，循环/条件/compass 点击转嵌套积木；
 *  2) 保留未识别语句的局部 rawJs 而不整段退化、保持函数被取值引用时的原名等价性；
 *  3) 6.8+ 新增积木（flowWhenPresent / flowRepeatUntil / ocrSelect / findColor / findMultiColors / barcodeDetect / panguSpace）代码生成与模拟运行；
 *  4) Diagnose.scan 检测 6.8+ 插件缺失与 const 重赋值风险；
 *  5) YOLO 检测结果解析与 ui_explain_selector 响应格式化。
 */
class AutoJs6V68EnhancementsTest {

    @Test
    fun `ast importer converts top functions to StudioModule and nested blocks`() {
        val src = """
            // 自动任务入口
            function doClaim(title) {
              for (let i = 0; i < 2; i++) {
                toast("开始");
                desc("国家补贴×超级补贴, ").findOne(2000).compass("p2").click();
              }
            }
            auto.waitFor();
            doClaim("京豆");
        """.trimIndent()

        val r = ScriptImporter.import(src, "jdAst")
        assertEquals(1, r.moduleCount, "应将顶层无返回值函数 doClaim 拆为 1 个 StudioModule")
        assertEquals(0, r.rawCount, "全部语句可转积木，不应出现 rawJs")
        assertTrue(r.mappedCount >= 5, "mappedCount=${r.mappedCount}")

        val mod = r.project.modules.single()
        assertEquals("doClaim", mod.name)
        assertEquals("title", mod.args)
        val loop = mod.children["body"]!!.single { it.type == "forRange" }
        val click = loop.children["body"]!!.single { it.type == "clickNode" }
        assertEquals("desc", click.params["by"]?.asText())
        assertEquals("国家补贴×超级补贴, ", click.params["value"]?.asText())
        assertEquals("p2", click.params["compass"]?.asText())

        val mainCall = r.project.root.children["body"]!!.single { it.type == "moduleCall" }
        assertEquals(mod.id, mainCall.params["module"]?.asText())

        val generated = CodeGen.code(r.project, markers = false)
        assertTrue(generated.contains("function mod_doClaim(title)"), generated)
        assertTrue(generated.contains("mod_doClaim(\"京豆\");"), generated)
        assertTrue(generated.contains(".compass(\"p2\")"), generated)
    }

    @Test
    fun `ast importer isolates unmapped call as local rawJs without losing surrounding blocks`() {
        val src = """
            function locate() {
              let a = desc("国家补贴×超级补贴, ").findOnce();
              return a && a.compass("p2");
            }
            wait(locate, Infinity, 200, { then: w => w.click() });
            sleep(500);
        """.trimIndent()

        val r = ScriptImporter.import(src, "partial")
        // locate 带 return value，不得改成 mod_locate 破坏 wait(locate, ...) 引用
        assertEquals(0, r.moduleCount, "带返回值且被作回调传递的函数不得强拆成 mod_*")
        val types = r.project.root.children["body"]!!.map { it.type }
        assertTrue("rawJs" in types && "sleep" in types, "未识别的 wait(...) 局部保留为 rawJs，后面的 sleep(500) 仍应变成积木: $types")
        val code = CodeGen.code(r.project, markers = false)
        assertTrue(code.contains("wait(locate"), code)
        assertTrue(code.contains("sleep(500);"), code)
    }

    @Test
    fun `new 6_8 blocks generate syntactically valid JS`() {
        val proj = Samples.emptyProject("v68").copy(
            root = Project.rootBlock().copy(
                children = mapOf(
                    "body" to listOf(
                        newBlock("autoWait"),
                        newBlock("panguSpace", mapOf("var" to ParamValue.Text("pg"), "text" to ParamValue.Text("\"AutoJs6真好用\""))),
                        newBlock("ocrSelect", mapOf("engine" to ParamValue.Text("paddle"), "var" to ParamValue.Text("ocrRes"))),
                        newBlock("findColor", mapOf("var" to ParamValue.Text("cPt"), "color" to ParamValue.Text("#FF3B30"), "th" to ParamValue.Num(16.0))),
                        newBlock("findMultiColors", mapOf("var" to ParamValue.Text("mPt"), "firstColor" to ParamValue.Text("#FF3B30"))),
                        newBlock("barcodeDetect", mapOf("var" to ParamValue.Text("bc"))),
                        newBlock("yoloDetect", mapOf("modelDir" to ParamValue.Text("./models/yolo11n"), "var" to ParamValue.Text("yd"), "conf" to ParamValue.Num(0.3))),
                        newBlock(
                            "flowWhenPresent",
                            mapOf("by" to ParamValue.Text("text"), "value" to ParamValue.Text("不存在"), "timeout" to ParamValue.Num(50.0))
                        ).copy(children = mapOf("body" to listOf(newBlock("log", mapOf("text" to ParamValue.Text("hit")))))),
                        newBlock(
                            "flowRepeatUntil",
                            mapOf("by" to ParamValue.Text("text"), "value" to ParamValue.Text("不可能"), "max" to ParamValue.Num(2.0), "gapMs" to ParamValue.Num(0.0))
                        ).copy(children = mapOf("body" to listOf(newBlock("log", mapOf("text" to ParamValue.Text("step"))))))
                    )
                )
            )
        )
        val code = CodeGen.code(proj, markers = false)
        assertTrue(code.contains("pangu.spacingText"), code)
        assertTrue(code.contains("ocr.tap(\"paddle\")"), code)
        assertTrue(code.contains("images.findColor"), code)
        assertTrue(code.contains("images.findMultiColors"), code)
        assertTrue(code.contains("barcode.detectAll"), code)
        assertTrue(code.contains("yolo.load("), code)
        assertTrue(code.contains(".detect("), code)
        JsSyntaxTestHelper.assertParses(code, "v68_blocks.js")
    }

    @Test
    fun `diagnose warns missing device plugins and const reassignment`() {
        val device = DeviceInfo(
            model = "CPH2581",
            plugins = listOf(
                DevicePluginStatus("ocr", "OCR", available = false),
                DevicePluginStatus("barcode", "Barcode", available = false),
                DevicePluginStatus("opencv", "OpenCV", available = true)
            )
        )
        val proj = Samples.emptyProject("diag").copy(
            root = Project.rootBlock().copy(
                children = mapOf(
                    "body" to listOf(
                        newBlock("autoWait"),
                        newBlock("ocrSelect"),
                        newBlock("barcodeDetect"),
                        newBlock("findColor"),
                        newBlock("rawJs", mapOf("code" to ParamValue.Text("const x = 1;\nx = 2;")))
                    )
                )
            )
        )
        val issues = Diagnose.scan(proj, device)
        assertTrue(issues.any { it.level == Level.WARN && it.title.contains("OCR") }, issues.toString())
        assertTrue(issues.any { it.level == Level.WARN && it.title.contains("Barcode") }, issues.toString())
        assertTrue(issues.none { it.title.contains("OpenCV") }, "已安装的 OpenCV 不应误报: $issues")
        assertTrue(issues.any { it.level == Level.WARN && it.title.contains("const") && it.title.contains("x") }, issues.toString())
    }

    @Test
    fun `yolo detections and explain selector format cleanly`() {
        val yoloJson = Json.parseToJsonElement(
            """{"detections":[{"label":"close_btn","confidence":0.88,"bounds":{"left":900,"top":120,"right":980,"bottom":200}}]}"""
        ).jsonObject
        val nodes = parseYoloDetectionsAsLayoutNodes(yoloJson)
        assertEquals(1, nodes.size)
        assertTrue(nodes[0].className == "YOLO:close_btn")
        assertTrue(nodes[0].isVisualOnly && !nodes[0].locatable, "YOLO 视觉框不得被当成无障碍 desc 定位节点")
        assertEquals(940, nodes[0].centerX)
        assertEquals(160, nodes[0].centerY)

        val textYoloJson = Json.parseToJsonElement(
            """{"rawText":"4 detections\nrefrigerator 0.76 [0, 0, 1077, 2363]\nperson 0.67 [864, 682, 1017, 993]"}"""
        ).jsonObject
        val textNodes = parseYoloDetectionsAsLayoutNodes(textYoloJson)
        assertEquals(2, textNodes.size)
        assertEquals("YOLO:person", textNodes[1].className)
        assertTrue(textNodes[1].isVisualOnly && !textNodes[1].locatable)
        assertEquals(940, textNodes[1].centerX)
        assertEquals(837, textNodes[1].centerY)

        val explained = formatExplainSelectorResult("""{"matchCount":0,"summary":"节点不在当前可见区域"}""")
        assertTrue(explained.contains("命中 0") && explained.contains("不在当前可见区域"), explained)

        assertEquals("autojs6://docs/uiSelectorType.html", resolveDeviceDocUri("widgets"))
        assertEquals("autojs6://docs/yolo.html", resolveDeviceDocUri("yolo"))
        val html = """<html><body><div id="column2">nav</div><div id="apicontent"><h1>目标检测 (YOLO)<span><a class="mark" href="#y">#</a></span></h1><p>使用 <code>yolo.detect</code>。</p></div><script>ignore()</script></body></html>"""
        val docText = formatDeviceDocContent(html)
        assertTrue(docText.contains("目标检测 (YOLO)") && !docText.contains("ignore()") && !docText.contains("<h1>"), docText)
    }

    @Test
    fun `code review P0 regressions stay fixed`() {
        // P0-1: 被退化为 rawJs 的 while(true) 引用的函数不得拆成 mod_* 导致 ReferenceError
        val whileSrc = """
            function step() {
              toast("ok");
            }
            while (true) {
              step();
              sleep(1000);
            }
        """.trimIndent()
        val rWhile = ScriptImporter.import(whileSrc, "whileRef")
        assertEquals(0, rWhile.moduleCount, "rawJs 中仍调用原名 step()，不得改名拆成 mod_step")
        val whileGen = CodeGen.code(rWhile.project, markers = false)
        assertTrue(whileGen.contains("function step()") && whileGen.contains("step();"), whileGen)

        // P0-2: if 块内的 var 不得静默改写成块级 let 破坏提升语义
        val varSrc = """
            if (ready) {
              var hoisted = 1;
            }
            log(hoisted);
        """.trimIndent()
        val rVar = ScriptImporter.import(varSrc, "varScope")
        val varGen = CodeGen.code(rVar.project, markers = false)
        assertTrue(varGen.contains("var hoisted = 1;") && !varGen.contains("let hoisted"), varGen)

        // P0-3 & P0-4: ocrSelect 抵御 engine 注入；yoloDetect 不回收 captureScreen 且不与 _yd 冲突、不输出 NaN
        val secProj = Samples.emptyProject("sec").copy(
            root = Project.rootBlock().copy(
                children = mapOf(
                    "body" to listOf(
                        newBlock("autoWait"),
                        newBlock("ocrSelect", mapOf("engine" to ParamValue.Text("mlkit\"); exit(); //"), "var" to ParamValue.Text("o"))),
                        newBlock("yoloDetect", mapOf("modelDir" to ParamValue.Text("./models/yolo11n"), "var" to ParamValue.Text("_yd"), "conf" to ParamValue.Num(Double.NaN))),
                        newBlock("clickNode", mapOf("by" to ParamValue.Text("text"), "value" to ParamValue.Text("去领券"), "timeout" to ParamValue.Num(200.0), "compass" to ParamValue.Text("p2")))
                    )
                )
            )
        )
        val secCode = CodeGen.code(secProj, markers = false)
        assertTrue(!secCode.contains("exit();"), "ocrSelect engine 参数不得注入任意 JS: $secCode")
        assertTrue(!secCode.contains("images.recycle"), "yoloDetect 不得回收 captureScreen 复用对象: $secCode")
        assertTrue(!secCode.contains("confidence: NaN"), "yoloDetect 置信度不得输出 NaN: $secCode")
        JsSyntaxTestHelper.assertParses(secCode, "sec_p0.js")

        // P0-7 & P0-8: const 检查不误报箭头函数、覆盖 for(const i) 与 +=；缺少 yolo 条目时告警
        val devNoYolo = DeviceInfo(
            model = "CPH2581",
            plugins = listOf(DevicePluginStatus("ocr", "OCR", available = true))
        )
        val diagProj = Samples.emptyProject("diag2").copy(
            root = Project.rootBlock().copy(
                children = mapOf(
                    "body" to listOf(
                        newBlock("autoWait"),
                        newBlock("yoloDetect"),
                        newBlock(
                            "rawJs",
                            mapOf(
                                "code" to ParamValue.Text(
                                    """
                                    const item = 1;
                                    [1].map(
                                      item => item + 1
                                    );
                                    for (const idx = 0; idx < 3; idx++) {}
                                    const acc = 0;
                                    acc += 2;
                                    """.trimIndent()
                                )
                            )
                        )
                    )
                )
            )
        )
        val diagIssues = Diagnose.scan(diagProj, devNoYolo)
        assertTrue(diagIssues.none { it.title.contains("item") }, "箭头函数 item => 不应误报 const 重赋值: $diagIssues")
        assertTrue(diagIssues.any { it.title.contains("idx") }, "for (const idx ...; idx++) 应检出: $diagIssues")
        assertTrue(diagIssues.any { it.title.contains("acc") }, "acc += 2 应检出: $diagIssues")
        assertTrue(diagIssues.any { it.title.contains("YOLO") }, "设备缺少 YOLO 插件条目时应告警: $diagIssues")
    }

    @Test
    fun `device scripts scanner preserves root scripts even when recursive listing truncates`() = runBlocking {
        // 模拟真实手机场景：recursive=true 因大子目录 Unify-Sign 占满配额而 truncated=true，完全不含根目录脚本
        val calls = mutableListOf<Triple<String, Boolean, Int>>()
        val scan = scanDeviceJsScripts { path, recursive, maxEntries ->
            calls.add(Triple(path, recursive, maxEntries))
            when {
                path == "" && !recursive -> DeviceFilesListPage(
                    entries = listOf(
                        DeviceScriptEntry(".logs", ".logs", isDir = true),
                        DeviceScriptEntry("Unify-Sign", "Unify-Sign", isDir = true),
                        DeviceScriptEntry("archive", "archive", isDir = true),
                        DeviceScriptEntry("jd_root.js", "./jd_root.js", isDir = false),
                        DeviceScriptEntry("alpha_root.js", "alpha_root.js", isDir = false),
                        DeviceScriptEntry("note.log", "note.log", isDir = false)
                    ),
                    truncated = false
                )
                path == "" && recursive -> DeviceFilesListPage(
                    entries = listOf(
                        DeviceScriptEntry("Unify-Sign", "Unify-Sign", isDir = true),
                        DeviceScriptEntry("Main.js", "Unify-Sign/core/Main.js", isDir = false)
                    ),
                    truncated = true
                )
                path == "Unify-Sign" && recursive -> DeviceFilesListPage(
                    entries = listOf(DeviceScriptEntry("Main.js", "Unify-Sign/core/Main.js", isDir = false)),
                    truncated = false
                )
                path == "archive" && recursive -> DeviceFilesListPage(
                    entries = listOf(DeviceScriptEntry("old.js", "archive/old.js", isDir = false)),
                    truncated = false
                )
                else -> DeviceFilesListPage(emptyList(), truncated = false)
            }
        }

        assertEquals(2, scan.rootCount, "应完整保留根目录下的 2 个 .js 脚本")
        assertEquals(
            listOf("alpha_root.js", "jd_root.js", "archive/old.js", "Unify-Sign/core/Main.js"),
            scan.scripts.map { it.path },
            "根目录脚本应排在子目录脚本之前，且 ./ 前缀被规范化并去重"
        )
        assertTrue(!scan.truncated, "分目录补偿扫描均未截断时应标记 truncated=false")
        assertTrue(calls.none { it.first == ".logs" }, "补偿扫描应跳过隐藏目录 .logs: $calls")

        // 验证未截断时不发多余的分目录请求
        val fastCalls = mutableListOf<Triple<String, Boolean, Int>>()
        val fastScan = scanDeviceJsScripts { path, recursive, maxEntries ->
            fastCalls.add(Triple(path, recursive, maxEntries))
            if (!recursive) {
                DeviceFilesListPage(
                    listOf(
                        DeviceScriptEntry("sub", "sub", isDir = true),
                        DeviceScriptEntry("root.js", "root.js", isDir = false)
                    ),
                    truncated = false
                )
            } else {
                DeviceFilesListPage(
                    listOf(
                        DeviceScriptEntry("root.js", "root.js", isDir = false),
                        DeviceScriptEntry("a.js", "sub/a.js", isDir = false)
                    ),
                    truncated = false
                )
            }
        }
        assertEquals(2, fastCalls.size, "未截断时只应发根目录与全量递归 2 次请求: $fastCalls")
        assertEquals(listOf("root.js", "sub/a.js"), fastScan.scripts.map { it.path })

        // 验证去重与排序
        val dedup = filterDeviceJsScripts(
            listOf(
                DeviceScriptEntry("b.js", "sub/b.js", isDir = false),
                DeviceScriptEntry("z.js", "./z.js", isDir = false),
                DeviceScriptEntry("z.js", "z.js", isDir = false),
                DeviceScriptEntry("a.js", "a.js", isDir = false)
            )
        )
        assertEquals(listOf("a.js", "z.js", "sub/b.js"), dedup.map { it.path })
    }
}
