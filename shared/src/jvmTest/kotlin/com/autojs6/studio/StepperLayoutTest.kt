package com.autojs6.studio

import com.autojs6.studio.ui.*
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * 「可点击的 layouts」与「ProxyPin 深链筛选」的纯逻辑回归：
 *  - isPageLikeUrl：页面深链要收，静态资源/接口要滤；
 *  - parseLayoutNodes：递归解析 text/desc/id/bounds（含字符串 bounds），desc 不再丢失；
 *  - layoutNodesToText：输出带缩进与 desc 的文本树。
 */
class StepperLayoutTest {

    // ---- isPageLikeUrl ----------------------------------------------------

    @Test
    fun pageUrlsAccepted() {
        assertTrue(isPageLikeUrl("https://pro.m.jd.com/mall/active/VAjs3vpayA513UwxL5XC4eGBXqY/index.html"))
        assertTrue(isPageLikeUrl("https://item.m.jd.com/product/100012043978.html"))
        assertTrue(isPageLikeUrl("https://h5.m.jd.com/pages/foo"))
        assertTrue(isPageLikeUrl("jdmobile://virtual?params=xx"))
        assertTrue(isPageLikeUrl("openapp.jdmobile://virtual"))
    }

    @Test
    fun assetAndApiUrlsRejected() {
        assertFalse(isPageLikeUrl("https://static.m.jd.com/app.js"))
        assertFalse(isPageLikeUrl("https://img.m.jd.com/a/b.png"))
        assertFalse(isPageLikeUrl("https://api.m.jd.com/gw/generic/hy/h5/m/queryTaskList"))
        assertFalse(isPageLikeUrl("https://m.jd.com/api/tasks?x=1"))
        assertFalse(isPageLikeUrl("https://api.m.jd.com/api?functionId=queryTaskList"))
        assertFalse(isPageLikeUrl("https://static.m.jd.com/index.js"))
        assertFalse(isPageLikeUrl(""))
    }

    // ---- stepCandidateNodes -----------------------------------------------

    @Test
    fun candidateNodesKeepSameLabelAtDifferentPositions() {
        val nodes = listOf(
            LayoutNode(0, "android.widget.TextView", "确定", "", "", true, 0, 0, 100, 50),
            // 父子节点重复：文案与 bounds 完全相同，只留一条
            LayoutNode(0, "android.widget.TextView", "确定", "", "", false, 0, 0, 100, 50),
            // 真正同名但位置不同的第二个按钮，必须保留
            LayoutNode(0, "android.widget.TextView", "确定", "", "", true, 0, 200, 100, 250),
            // 无 text/desc 的纯结构节点不进入候选
            LayoutNode(0, "android.widget.FrameLayout", "", "", "id/x", true, 0, 0, 10, 10)
        )

        val out = stepCandidateNodes(nodes)
        assertEquals(2, out.size, "同名不同位置应保留两条，同位置父子节点应合并")
        assertEquals(listOf(0, 200), out.map { it.top })
        assertTrue(out.all { it.text == "确定" })
    }

    // ---- parseLayoutNodes -------------------------------------------------

    private fun dump(json: String): JsonObject = Json.parseToJsonElement(json).jsonObject

    @Test
    fun parsesNestedNodesWithDescAndBounds() {
        val json = """
        {"nodes":[
          {"className":"android.widget.FrameLayout","children":[
            {"className":"android.widget.Button","text":"立即领取","clickable":"true","bounds":"[10,20][110,60]"},
            {"className":"android.widget.ImageView","desc":"关闭弹窗","clickable":true,
             "bounds":{"left":0,"top":0,"right":40,"bottom":40}},
            {"className":"android.view.View","resourceId":"com.jd.app:id/coupon-left-entry",
             "bounds":[100,200,300,260]}
          ]}
        ]}
        """.trimIndent()

        val nodes = parseLayoutNodes(dump(json))
        // FrameLayout 没 text/desc/id 不收；其余三个收
        assertEquals(3, nodes.size)

        val btn = nodes.first { it.text == "立即领取" }
        assertEquals("Button", btn.shortClass)
        assertTrue(btn.locatable)
        assertEquals(10, btn.left); assertEquals(60, btn.bottom)
        assertEquals(60, btn.centerX) // (10+110)/2

        val img = nodes.first { it.desc == "关闭弹窗" }
        assertEquals("desc", if (img.text.isBlank()) "desc" else "text")
        assertTrue(img.locatable)
        assertEquals(40, img.right)

        val idOnly = nodes.first { it.id.endsWith("coupon-left-entry") }
        assertFalse(idOnly.locatable) // 只有 id，无 text/desc → 不能生成 kit 积木
        assertEquals("coupon-left-entry", idOnly.label)
    }

    @Test
    fun textTreeIncludesDescAndIndent() {
        val json = """{"nodes":[{"className":"android.widget.Button","text":"去签到","desc":"签到按钮"}]}"""
        val text = layoutNodesToText(parseLayoutNodes(dump(json)))
        assertTrue(text.contains("text=\"去签到\""))
        assertTrue(text.contains("desc=\"签到按钮\""))
    }

    // ---- parseOcrLines ---------------------------------------------------

    @Test
    fun ocrPlainTextLines() {
        val out = parseOcrLines("立即领取\n\n去签到\n12:30\n")
        assertTrue(out.contains("立即领取"))
        assertTrue(out.contains("去签到"))
        assertFalse(out.contains("12:30"))
    }

    @Test
    fun ocrTextIsNeverAcceptedAsClickSelector() {
        assertFalse(isSupportedStepSelector("ocr"))
        assertTrue(isSupportedStepSelector("text"))
        assertTrue(isSupportedStepSelector("desc"))
    }

    @Test
    fun ocrStructuredJsonItems() {
        val json = """{"items":[{"text":"浏览15秒","confidence":0.9},{"text":"领取奖励"}]}"""
        val out = parseOcrLines(json)
        assertTrue(out.contains("浏览15秒"))
        assertTrue(out.contains("领取奖励"))
    }
}
