package com.autojs6.studio

import com.autojs6.studio.model.ParamValue
import com.autojs6.studio.step.NodeTapStep
import com.autojs6.studio.step.locatorMatch
import com.autojs6.studio.ui.LayoutNode
import com.autojs6.studio.ui.parseLayoutNodes
import com.autojs6.studio.ui.extractCandidatesFromNodes
import com.autojs6.studio.step.toDtos
import com.autojs6.studio.step.toSteps
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * 「分步搭建」识别链路对**真机 ui_dump(json) 真实格式**的回归。
 *
 * 样本取自 OnePlus 12 上京东首页（MCP 插件 1.3.1 / AutoJs6 1.3.1）：
 *  - 返回是扁平 `nodes` 数组，每个节点自带 depth / bounds 对象 / center；
 *  - 顶部 tab 的结构是 `Button(desc="推荐", clickable)` → ViewGroup → `TextView(text="推荐")`：
 *    同一个按钮同时有 desc 和 text 两条路径，只有一个节点自身可点。
 *
 * 以前的问题：把扁平数组当嵌套树递归，所有 depth 都是 1；同一按钮出两条候选；
 * 生成的脚本一律 contains，页面上「特价推荐」会把「推荐」的点击抢走。
 */
class RealDeviceDumpTest {

    /** 真机样本裁剪版：保留窗口头 + 顶部 tab 的两层结构 + 一个屏幕外节点 + 一个脏尾巴 desc。 */
    private val realDump = """
    {"format":"json","window":{"packageName":"com.jingdong.app.mall","activityName":"com.jingdong.app.mall.MainFrameActivity"},
     "roots":1,"nodeCount":8,"truncated":false,"nodes":[
      {"depth":0,"index":-1,"childCount":2,"visible":true,"className":"android.widget.FrameLayout","text":"","desc":"","id":"",
       "bounds":{"left":0,"top":0,"right":1080,"bottom":2376},"center":[540,1188],"clickable":false},
      {"depth":15,"index":0,"childCount":3,"visible":true,"className":"android.view.ViewGroup","text":"","desc":"","id":"",
       "bounds":{"left":0,"top":356,"right":1080,"bottom":465},"center":[540,410],"clickable":false},
      {"depth":16,"index":1,"childCount":1,"visible":true,"className":"android.widget.FrameLayout","text":"","desc":"","id":"",
       "bounds":{"left":146,"top":356,"right":272,"bottom":465},"center":[209,410],"clickable":false},
      {"depth":17,"index":0,"childCount":1,"visible":true,"className":"android.widget.Button","text":"","desc":"推荐","id":"",
       "bounds":{"left":146,"top":356,"right":272,"bottom":465},"center":[209,410],"clickable":true,"selected":false},
      {"depth":18,"index":0,"childCount":1,"visible":true,"className":"android.view.ViewGroup","text":"","desc":"","id":"",
       "bounds":{"left":166,"top":386,"right":252,"bottom":436},"center":[209,411],"clickable":false},
      {"depth":19,"index":0,"childCount":0,"visible":true,"className":"android.widget.TextView","text":"推荐","desc":"","id":"",
       "bounds":{"left":166,"top":386,"right":252,"bottom":436},"center":[209,411],"clickable":false},
      {"depth":11,"index":0,"childCount":0,"visible":true,"className":"android.widget.TextView","text":"特价推荐","desc":"",
       "id":"com.jingdong.app.mall:id/tabName",
       "bounds":{"left":0,"top":488,"right":-876,"bottom":542},"center":[-438,515],"clickable":false},
      {"depth":17,"index":0,"childCount":2,"visible":true,"className":"android.view.ViewGroup","text":"",
       "desc":"国家补贴×超级补贴, ","id":"","bounds":{"left":23,"top":664,"right":530,"bottom":998},"center":[276,831],
       "clickable":false}
    ]}
    """.trimIndent()

    private fun nodes(): List<LayoutNode> = parseLayoutNodes(Json.parseToJsonElement(realDump).jsonObject)

    @Test
    fun flatDumpKeepsRealDepthAndBounds() {
        val n = nodes()
        // 扁平数组里的 depth 要原样保留，不能全部算成 1
        assertTrue(n.any { it.depth == 19 && it.text == "推荐" }, "TextView「推荐」应保留 depth=19：${n.map { it.depth }}")
        val btn = n.first { it.desc == "推荐" }
        assertEquals(17, btn.depth)
        assertTrue(btn.clickable)
        // bounds 是对象格式 {left, top, right, bottom}
        assertEquals(146, btn.left)
        assertEquals(356, btn.top)
        assertEquals(272, btn.right)
        assertEquals(465, btn.bottom)
    }

    @Test
    fun sameButtonYieldsOneCandidateMarkedExact() {
        val cands = extractCandidatesFromNodes(nodes())
        val tuijian = cands.filter { it.value == "推荐" }
        assertEquals(1, tuijian.size, "Button(desc) 与 TextView(text) 是同一个按钮，只能出一条候选：$cands")
        assertTrue(tuijian[0].exact, "该按钮自身带 clickable，候选应标记 exact")
    }

    @Test
    fun offScreenAndDirtyLabelsAreDropped() {
        val values = extractCandidatesFromNodes(nodes()).map { it.value }
        // RecyclerView 预加载的屏幕外节点（right = -876）不收
        assertFalse("特价推荐" in values, "屏幕外节点不应成为候选：$values")
        // 带脏尾巴的容器 desc 不收
        assertFalse(values.any { it.contains("超级补贴") }, "容器 desc 不应成为候选：$values")
    }

    /** 真机全量 dump（400 节点）里的商品卡片噪声：价格/销量行、零宽空格标题、分隔符。 */
    @Test
    fun productCardNoiseIsNotACandidate() {
        val mk = { t: String, clk: Boolean ->
            LayoutNode(depth = 26, className = "android.widget.TextView", text = t, desc = "", id = "",
                clickable = clk, left = 33, top = 843, right = 864, bottom = 891)
        }
        val nodes = listOf(
            mk("关注数6.4万人", true),
            mk("|", false),
            mk("经典质感腕表店铺热卖榜TOP20", true),
            mk("人民币45.30 销量1000+", true),
            mk("Win\u200bd\u200bo\u200bw\u200bs", true)
        )
        val c = extractCandidatesFromNodes(nodes)
        val values = c.map { it.value }
        assertFalse(values.any { it.contains("销量") }, "价格/销量行不是按钮：$values")
        assertFalse(values.any { it.contains("6.4万人") }, "关注数是统计文案不是按钮：$values")
        assertFalse(values.any { it == "|" }, "分隔符不收：$values")
        assertFalse(values.any { it.contains("\u200b") }, "零宽空格标题不收：$values")
        assertTrue("经典质感腕表店铺热卖榜TOP20" in values, "真正的可点文案要保留：$values")
    }

    @Test
    fun exactStepUsesEqMatchAndSurvivesDraft() {
        val step = NodeTapStep(id = "n1", by = "desc", value = "推荐", exact = true)
        val blocks = step.toBlocks()
        assertEquals("eq", (blocks[0].params["match"] as ParamValue.Text).value, "自身可点的节点应精确匹配")
        assertEquals("eq", (blocks[1].params["match"] as ParamValue.Text).value)
        assertEquals("desc", (blocks[0].params["by"] as ParamValue.Text).value)

        // 文案在不可点子节点上 / OCR：仍然 contains（运行时另有 eq 优先兜底）
        assertEquals("contains", locatorMatch("text", exact = false))
        assertEquals("contains", locatorMatch("ocr", exact = true))

        // 草稿往返保留 exact
        val back = listOf<com.autojs6.studio.step.StepEntry>(step).toDtos().toSteps().single() as NodeTapStep
        assertTrue(back.exact)
    }
}
