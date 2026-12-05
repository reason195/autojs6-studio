package com.autojs6.studio

import com.autojs6.studio.ui.StudioState
import com.autojs6.studio.ui.extractAutoCandidates
import io.ktor.client.engine.cio.CIO
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * 浮层/深层节点识别优化回归测试。
 *
 * 覆盖三个修复点：
 *  1. navWords 拆分：「关闭」「返回」等词在 clickable=true 时不再被评为 -1，
 *     弹窗上的操作按钮能进入候选列表。
 *  2. score() 正确使用 clickable 参数区分「底部导航文字（不可点）」和「弹层按钮（可点）」。
 *  3. truncated=true 时的 clickable 补偿：设备端截断的 dump 里，
 *     截断点之后的 clickable 节点通过二次扫描补入候选。
 */
class OverlayNodeTest {

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    private class LocalTestPlatform : com.autojs6.studio.platform.Platform {
        override val name = "overlay-test"
        override val supportsFileDialogs = false
        val files = mutableMapOf<String, String>()
        override fun readTextFile(path: String): String? = files[path]
        override fun writeTextFile(path: String, content: String): Boolean { files[path] = content; return true }
        override suspend fun saveTextAs(suggestedName: String, content: String, mimeType: String): String? = suggestedName
        override suspend fun openTextFile(extensions: List<String>): Pair<String, String>? = null
        override fun copyToClipboard(text: String) {}
        override fun setWindowTitle(title: String) {}
    }

    private fun state(): StudioState {
        val platform = LocalTestPlatform()
        val storage = com.autojs6.studio.model.MemoryProjectStorage()
        return StudioState(platform, storage, CIO, com.autojs6.studio.runtime.RhinoRunEngine).also { it.init() }
    }

    private fun dump(jsonStr: String): JsonObject = json.parseToJsonElement(jsonStr).jsonObject

    // ── 修复 1 & 2：弹层「关闭」按钮（clickable=true）必须进入候选 ───────────────

    @Test
    fun `关闭按钮 clickable=true 应该进入候选`() {
        val s = state()
        // 模拟弹层：「关闭」是 desc，clickable=true
        val d = dump("""
        {"nodes":[
          {"className":"android.widget.FrameLayout","clickable":"true","desc":"关闭","visibleToUser":true},
          {"className":"android.widget.TextView","clickable":false,"text":"关闭","visibleToUser":true}
        ]}
        """.trimIndent())
        val cands = s.extractAutoCandidates(d)
        // clickable=true 的"关闭"（desc 来源）应该在候选里
        assertTrue(cands.any { it.value == "关闭" && it.by == "desc" },
            "clickable=true 的「关闭」desc 节点应进入候选，实际候选：${cands.map { it.value }}")
    }

    @Test
    fun `返回按钮 clickable=true 应该进入候选`() {
        val s = state()
        val d = dump("""
        {"nodes":[
          {"className":"android.widget.ImageButton","clickable":true,"desc":"返回","visibleToUser":true}
        ]}
        """.trimIndent())
        val cands = s.extractAutoCandidates(d)
        assertTrue(cands.any { it.value == "返回" },
            "clickable=true 的「返回」应进入候选")
    }

    @Test
    fun `取消和跳过按钮 clickable=true 应该进入候选`() {
        val s = state()
        val d = dump("""
        {"nodes":[
          {"className":"android.widget.Button","clickable":true,"text":"取消","visibleToUser":true},
          {"className":"android.widget.Button","clickable":true,"text":"跳过","visibleToUser":true},
          {"className":"android.widget.Button","clickable":true,"text":"暂不","visibleToUser":true}
        ]}
        """.trimIndent())
        val cands = s.extractAutoCandidates(d)
        assertTrue(cands.any { it.value == "取消" }, "「取消」clickable=true 应进入候选")
        assertTrue(cands.any { it.value == "跳过" }, "「跳过」clickable=true 应进入候选")
        assertTrue(cands.any { it.value == "暂不" }, "「暂不」clickable=true 应进入候选")
    }

    // ── 修复 1 & 2：底部导航栏文字（clickable=false）应该继续被过滤 ───────────────

    @Test
    fun `底部导航文字 clickable=false 应该被过滤掉`() {
        val s = state()
        // 底部导航栏：外层 FrameLayout clickable=true 但没有文案，
        // 子节点 TextView 有文字但 clickable=false
        val d = dump("""
        {"nodes":[
          {"className":"android.widget.FrameLayout","clickable":true,"text":"","visibleToUser":true,
           "children":[
             {"className":"android.widget.TextView","clickable":false,"text":"首页","visibleToUser":true},
             {"className":"android.widget.TextView","clickable":false,"text":"我的","visibleToUser":true},
             {"className":"android.widget.TextView","clickable":false,"text":"关闭","visibleToUser":true},
             {"className":"android.widget.TextView","clickable":false,"text":"返回","visibleToUser":true}
           ]}
        ]}
        """.trimIndent())
        val cands = s.extractAutoCandidates(d)
        assertFalse(cands.any { it.value == "首页" }, "不可点的「首页」导航词应被过滤")
        assertFalse(cands.any { it.value == "我的" }, "不可点的「我的」导航词应被过滤")
        assertFalse(cands.any { it.value == "关闭" }, "不可点的「关闭」文字应被过滤（底部导航装饰文字）")
        assertFalse(cands.any { it.value == "返回" }, "不可点的「返回」文字应被过滤")
    }

    // ── 修复 3：truncated=true 时 clickable 节点补偿 ─────────────────────────────

    @Test
    fun `truncated=true 时截断后的 clickable 节点被补偿进来`() {
        val s = state()
        // 模拟 visibleOnly=false 时 400 节点被截断的场景：
        // dump 顶层标记 truncated=true，同时有被"seen>=800"跳过的 clickable 节点
        // 构造：前 800 个非 clickable 节点 + 之后的 clickable 弹层节点
        val normalNodes = (1..10).joinToString(",\n") { i ->
            """{"className":"android.view.View","clickable":false,"text":"静态内容$i","visibleToUser":true}"""
        }
        val popupNode = """{"className":"android.widget.Button","clickable":true,"desc":"立即领取","visibleToUser":true}"""
        val d = dump("""
        {"truncated":true,"nodes":[$normalNodes,$popupNode]}
        """.trimIndent())
        val cands = s.extractAutoCandidates(d)
        // 补偿扫描应该把 clickable=true 的「立即领取」补进来
        assertTrue(cands.any { it.value == "立即领取" },
            "truncated=true 时，clickable 节点应通过补偿扫描进入候选")
    }

    @Test
    fun `truncated=false 时补偿扫描不产生重复`() {
        val s = state()
        // truncated=false：正常路径，clickable 节点通过常规 walk 收录，不应重复
        val d = dump("""
        {"truncated":false,"nodes":[
          {"className":"android.widget.Button","clickable":true,"text":"去签到","visibleToUser":true}
        ]}
        """.trimIndent())
        val cands = s.extractAutoCandidates(d)
        val count = cands.count { it.value == "去签到" }
        assertTrue(count == 1, "truncated=false 时不应有重复候选，实际出现 $count 次")
    }

    // ── 综合场景：模拟京东弹层（恭喜/关闭 + 底部导航混合） ──────────────────────

    @Test
    fun `京东弹层场景 恭喜和关闭都应进入候选`() {
        val s = state()
        // 模拟实测的京东弹层结构：弹层节点在深度 26-27，与底部导航文字共存
        val d = dump("""
        {"truncated":false,"nodes":[
          {"className":"android.widget.FrameLayout","clickable":false,"text":"","visibleToUser":true,"children":[
            {"className":"android.widget.TextView","clickable":false,"text":"首页","visibleToUser":true},
            {"className":"android.widget.TextView","clickable":false,"text":"我的","visibleToUser":true}
          ]},
          {"className":"android.widget.FrameLayout","clickable":false,"text":"","visibleToUser":true,"children":[
            {"className":"android.widget.TextView","clickable":false,"text":"恭喜获得惊喜福利","visibleToUser":true},
            {"className":"android.widget.ImageView","clickable":true,"desc":"关闭","visibleToUser":true},
            {"className":"android.widget.TextView","clickable":true,"text":"历史奖励","visibleToUser":true}
          ]}
        ]}
        """.trimIndent())
        val cands = s.extractAutoCandidates(d)
        val labels = cands.map { it.value }
        // 弹层节点应进入候选
        assertTrue("关闭" in labels, "弹层「关闭」(clickable=true) 应进入候选，实际：$labels")
        assertTrue("历史奖励" in labels, "弹层「历史奖励」应进入候选")
        // 底部导航文字不可点，应被过滤
        assertFalse("首页" in labels, "不可点的「首页」应被过滤")
        assertFalse("我的" in labels, "不可点的「我的」应被过滤")
        // 「恭喜获得惊喜福利」包含任务词「奖励」，应进入候选
        assertTrue("恭喜获得惊喜福利" in labels, "含任务词的「恭喜获得惊喜福利」应进入候选")
    }

    @Test
    fun `关闭按钮 by 字段根据文案来源正确设置`() {
        val s = state()
        // text 来源的「关闭」→ by="text"；desc 来源的「关闭」→ by="desc"
        val dText = dump("""
        {"nodes":[{"className":"android.widget.Button","clickable":true,"text":"关闭","visibleToUser":true}]}
        """.trimIndent())
        val dDesc = dump("""
        {"nodes":[{"className":"android.widget.ImageView","clickable":true,"desc":"关闭","visibleToUser":true}]}
        """.trimIndent())
        val candText = s.extractAutoCandidates(dText).firstOrNull { it.value == "关闭" }
        val candDesc = s.extractAutoCandidates(dDesc).firstOrNull { it.value == "关闭" }
        assertNotNull(candText, "text 来源的「关闭」应进入候选")
        assertNotNull(candDesc, "desc 来源的「关闭」应进入候选")
        assertTrue(candText!!.by == "text", "text 来源应设 by=text，实际 by=${candText.by}")
        assertTrue(candDesc!!.by == "desc", "desc 来源应设 by=desc，实际 by=${candDesc.by}")
    }
}
