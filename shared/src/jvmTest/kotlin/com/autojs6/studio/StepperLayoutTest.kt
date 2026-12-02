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

    /** 真机 ProxyPin 缓冲（京东首页，465 条）里把深链候选挤空的那些 URL——必须全部拒掉。 */
    @Test
    fun realDeviceNoiseUrlsRejected() {
        val noise = listOf(
            "https://mars.jd.com/log/sdk/v2",
            "https://perf.m.jd.com/app_monitor/v3/report",
            "https://cactus.jd.com/behavior_report",
            "https://ex.m.jd.com/exception_monitor/report",
            "https://h5speed.m.jd.com/event/getRule?version=1.3.3&aid=2d47bb6d4119d950a8a44ad20dea478a",
            "https://dns.jd.com/v6/d?ef=1&t=1796142011699&dn=api.m.jd.com",
            "https://sso.jd.com/sso/rac?t=1796141935442&r=VdSVnZvlwP&s=xx",
            "https://storage11.360buyimg.com/ifloors/00040033/static/js/MainIconView.763a5bf4.chunk.js",
            "https://storage11.360buyimg.com/tower/babelnode/js/snapshot.9e5f3b54.js",
            "https://img10.360buyimg.com/imagetools/jfs/t1/398090/6/7636/9914/69a284edF9c3a23f3/03e60720720477c4.png.webp",
            "https://m7.360buyimg.com/mobilecms/s438x438_jfs/t1/458739/36/7257/16610/6a33e0ccFc2736f9d/08ee320320ad8dcc.jpg!q70.dpg.webp",
            "https://api.m.jd.com/clientAction?functionId=queryTaskList&sign=abc",
            "https://pro.m.jd.com/mall/active/x.html?sign=deadbeef&ep=%7B%22hdid%22%3A%22x%22%7D"
        )
        noise.forEach { assertFalse(isPageLikeUrl(it), "噪声 URL 应被拒：$it") }
    }

    /** 真机实测能用的页面深链：没有签名参数的 html / 活动页 / 自定义 scheme。 */
    @Test
    fun realPageDeeplinksAccepted() {
        val pages = listOf(
            "https://pro.m.jd.com/mall/active/VAjs3vpayA513UwxL5XC4eGBXqY/index.html",
            "https://item.m.jd.com/product/100012043978.html",
            "https://h5.m.jd.com/pages/foo/index",
            "https://pro.m.jd.com/mall/active/abc123",
            "openapp.jdmobile://virtual?params=%7B%22category%22%3A%22jump%22%7D",
            "jdmobile://virtual?params=xx"
        )
        pages.forEach { assertTrue(isPageLikeUrl(it), "页面深链应收下：$it") }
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
    fun ocrStructuredJsonItems() {
        val json = """{"items":[{"text":"浏览15秒","confidence":0.9},{"text":"领取奖励"}]}"""
        val out = parseOcrLines(json)
        assertTrue(out.contains("浏览15秒"))
        assertTrue(out.contains("领取奖励"))
    }
}
