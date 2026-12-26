package com.autojs6.studio

import com.autojs6.studio.bridge.McpResourceItem
import com.autojs6.studio.catalog.CodeGen
import com.autojs6.studio.importer.OfficialSampleCacheCodec
import com.autojs6.studio.importer.OfficialSampleCategory
import com.autojs6.studio.importer.OfficialSamplesSupport
import com.autojs6.studio.importer.ScriptImporter
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class OfficialSamplesTest {

    private fun item(name: String, desc: String = "", uri: String = "autojs6://samples/" + name) =
        McpResourceItem(uri = uri, name = name, description = desc)

    @Test
    fun classifySeparatesOfficialSampleCategories() {
        assertEquals(OfficialSampleCategory.UI, OfficialSamplesSupport.classify(item("click.js"), "text('确定').findOne().click()"))
        assertEquals(OfficialSampleCategory.ADVANCED, OfficialSamplesSupport.classify(item("worker.js"), "threads.start(function(){ toast('hi') })"))
        assertEquals(OfficialSampleCategory.DEVICE, OfficialSamplesSupport.classify(item("save.js"), "files.write('/sdcard/a.txt', 'x')"))
        assertEquals(OfficialSampleCategory.APP, OfficialSamplesSupport.classify(item("net.js"), "http.get('https://example.com')"))
        assertEquals(OfficialSampleCategory.BASIC, OfficialSamplesSupport.classify(item("hello.js"), "toast('你好')"))
    }

    @Test
    fun filterMatchesNameUriDescriptionAndCachedSource() {
        val a = item("app-launch.js", "启动应用")
        val b = item("click-button.js", "点击按钮")
        val samples = listOf(a, b)
        val sources = mapOf(b.uri to "text('登录').findOne().click()")

        assertEquals(listOf(a), OfficialSamplesSupport.filter(samples, sources, "launch"))
        assertEquals(listOf(b), OfficialSamplesSupport.filter(samples, sources, "登录"))
        assertEquals(listOf(b), OfficialSamplesSupport.filter(samples, sources, "", OfficialSampleCategory.UI))
        assertEquals(samples, OfficialSamplesSupport.filter(samples, sources, "js"))
        assertTrue(OfficialSamplesSupport.filter(samples, sources, "不存在的关键词").isEmpty())
    }

    @Test
    fun cacheCodecRoundTripsAndRejectsBrokenPayload() {
        val s1 = item("hello.js", "打招呼")
        val s2 = item("big.js", "超大源码")
        val big = "x".repeat(120_000)
        val encoded = OfficialSampleCacheCodec.encode(
            samples = listOf(s1, s2),
            sources = mapOf(s1.uri to "toast('hi')", s2.uri to big),
            savedAt = 123456789L,
            deviceLabel = "Meizu 17 Pro"
        )
        val decoded = assertNotNull(OfficialSampleCacheCodec.decode(encoded))
        assertEquals(2, decoded.samples.size)
        assertEquals("Meizu 17 Pro", decoded.deviceLabel)
        assertEquals(123456789L, decoded.savedAt)
        assertEquals("toast('hi')", decoded.sources[s1.uri])
        assertEquals(96 * 1024, decoded.sources[s2.uri]?.length)
        assertNull(OfficialSampleCacheCodec.decode("{broken"))
        assertNull(OfficialSampleCacheCodec.decode(null))
    }

    @Test
    fun aiReferencesPickRelevantCachedSamplesAndIgnoreUncached() {
        val ui = item("click-button.js", "点击页面按钮")
        val net = item("http-request.js", "发送网络请求")
        val uncached = item("thread.js", "多线程", "autojs6://samples/thread.js")
        val sources = mapOf(
            ui.uri to "text('确定').findOne().click();",
            net.uri to "http.get('https://example.com');"
        )
        val refs = OfficialSamplesSupport.buildAiReferences(
            goal = "自动点击登录按钮",
            samples = listOf(ui, net, uncached),
            sources = sources
        )
        assertTrue(refs.contains("仅供学习 API 写法与结构"))
        assertTrue(refs.contains("click-button.js"))
        assertTrue(refs.contains("text('确定').findOne().click();"))
        assertTrue(!refs.contains("http-request.js"), "只应引用最相关的示例")
        assertTrue(OfficialSamplesSupport.buildAiReferences("goal", listOf(uncached), emptyMap()).isEmpty())
    }

    @Test
    fun typicalOfficialSampleImportsAndGeneratesValidJs() {
        val sample = """
            auto.waitFor();
            console.show();
            toast("开始");
            console.log("启动应用");
            console.info("计算结果：" + (1 + 2));
            console.warn("请注意");
            app.launchPackage("com.example.app");
            sleep(1000);
            text("登录").findOne().click();
            threads.start(function() {
                toast("后台线程");
            });
            files.write("/sdcard/demo.txt", "hello");
        """.trimIndent()
        val res = ScriptImporter.import(sample, "official_sample")
        val blocks = res.project.root.children["body"].orEmpty()
        val types = blocks.map { it.type }
        assertTrue(types.contains("autoWait"))
        assertTrue(types.contains("consoleShow"), "console.show 应映射为积木：$types")
        assertTrue(types.contains("toast"))
        assertTrue(types.count { it == "log" } >= 2, "console.log/warn 应映射为日志积木：$types")
        assertTrue(types.any { it == "logExpr" }, "console.info 表达式应映射为 logExpr：$types")
        assertTrue(types.contains("launchPackage"))
        assertTrue(types.contains("sleep"))
        assertTrue(types.contains("threadStart"))
        assertTrue(types.contains("filesWrite"), "files.write 应映射为积木：$types")
        JsSyntaxTestHelper.assertParses(CodeGen.code(res.project), "official_sample.js")
    }

    @Test
    fun consoleExpressionFallbackImportsWithoutLosingArguments() {
        val res = ScriptImporter.import("console.log('count=' + n, n);", "console_expr")
        val body = res.project.root.children["body"].orEmpty()
        val logExpr = body.firstOrNull { it.type == "logExpr" }
        assertNotNull(logExpr, "多参数 console.log 应保留为 logExpr：${body.map { it.type }}")
        assertTrue(
            logExpr.params["expr"]?.toString()?.contains("count=") == true,
            "logExpr 应包含原始参数表达式"
        )
        JsSyntaxTestHelper.assertParses(CodeGen.code(res.project), "console_expr.js")
    }
}
