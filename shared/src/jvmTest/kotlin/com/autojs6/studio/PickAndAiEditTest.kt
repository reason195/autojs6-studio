package com.autojs6.studio

import com.autojs6.studio.model.ParamValue
import com.autojs6.studio.model.newBlock
import com.autojs6.studio.picker.PickToBlock
import com.autojs6.studio.picker.UiNode
import com.autojs6.studio.ui.blockLine
import com.autojs6.studio.ui.parseAiModuleSuggestion
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** v1.2.0 画面生成积木（控件 → 参数）与 AI 起名解析。 */
class PickAndAiEditTest {

    private fun node(text: String = "", desc: String = "", id: String = "") = UiNode(
        className = "android.widget.TextView",
        text = text,
        desc = desc,
        id = id,
        left = 10,
        top = 20,
        right = 110,
        bottom = 70
    )

    @Test
    fun `click params prefer text then description then id`() {
        val byText = PickToBlock.clickParams(node(text = "领取", desc = "按钮", id = "btn_ok"))
        assertEquals("text", byText.getValue("by").asText())
        assertEquals("领取", byText.getValue("value").asText())

        val byDesc = PickToBlock.clickParams(node(desc = "领取按钮", id = "btn_ok"))
        assertEquals("desc", byDesc.getValue("by").asText())

        val byId = PickToBlock.clickParams(node(id = "btn_ok"))
        assertEquals("id", byId.getValue("by").asText())

        // 什么都没有：宁可返回空让 UI 提示改用坐标，也不生成会点偏的积木
        assertTrue(PickToBlock.clickParams(node()).isEmpty())
    }

    @Test
    fun `wait params carry a timeout and label is human readable`() {
        val params = PickToBlock.waitParams(node(text = "签到成功"))
        assertEquals("text", params.getValue("by").asText())
        assertEquals(8000.0, params.getValue("timeout").asNumber())

        assertEquals("文字「领取」", PickToBlock.label(node(text = "领取")))
        assertTrue(PickToBlock.label(node()).startsWith("坐标"))
    }

    @Test
    fun `AI suggestion parses json`() {
        val (name, desc) = parseAiModuleSuggestion("""{"name":"过弹窗","desc":"依次关掉开屏广告"}""")
        assertEquals("过弹窗", name)
        assertEquals("依次关掉开屏广告", desc)
    }

    @Test
    fun `AI suggestion falls back to the first line when not json`() {
        val (name, desc) = parseAiModuleSuggestion("## 过弹窗\n说明写在这里")
        assertEquals("过弹窗", name)
        assertEquals("", desc)
        assertEquals("" to "", parseAiModuleSuggestion("   "))
    }

    @Test
    fun `block line shows the catalog name and first text param`() {
        val log = newBlock("log", mapOf("text" to ParamValue.Text("开始执行")))
        assertTrue(blockLine(log).contains("开始执行"))
        // 没有可读参数时至少给出块名，不返回空串
        assertTrue(blockLine(newBlock("pressBack")).isNotBlank())
    }
}
