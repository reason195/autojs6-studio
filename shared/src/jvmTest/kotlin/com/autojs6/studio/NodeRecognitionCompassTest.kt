package com.autojs6.studio

import com.autojs6.studio.catalog.CodeGen
import com.autojs6.studio.model.ParamValue
import com.autojs6.studio.model.Project
import com.autojs6.studio.model.newBlock
import com.autojs6.studio.picker.PickerLogic
import com.autojs6.studio.step.NodeTapStep
import com.autojs6.studio.ui.StudioState
import com.autojs6.studio.ui.extractAutoCandidates
import com.autojs6.studio.ui.parseLayoutNodes
import com.autojs6.studio.ui.stepCandidateNodes
import io.ktor.client.engine.cio.CIO
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 覆盖用户实测反馈的典型难识别节点：
 *  1. desc 带尾随空格（如 "国家补贴×超级补贴, "）不得被 trim 破坏；
 *  2. 节点本身 clickable=false，但向上第 2 层祖先可点击（AutoJs6 compass("p2")）；
 *  3. 卡片容器本身 clickable=false，但内部存在 clickable=true 子容器；
 *  4. ui_dump 400 节点上限之外的节点经 supplementNodes（ui_find）合并补齐；
 *  5. 拾取器 linkParentsByDepth + clickableAncestorPath 准确算出 p2；
 *  6. clickNode / kitClick 带 compass 参数时生成标准 compass("p2") 代码，为空时保持原样。
 */
class NodeRecognitionCompassTest {

    private val jdSampleDump = Json.parseToJsonElement(
        """
        {
          "nodes": [
            {"depth": 16, "className": "android.widget.RelativeLayout", "text": "", "desc": "", "id": "", "clickable": false, "bounds": {"left": 13, "top": 660, "right": 540, "bottom": 1014}},
            {"depth": 17, "className": "android.widget.FrameLayout", "text": "", "desc": "", "id": "", "clickable": false, "bounds": {"left": 23, "top": 660, "right": 530, "bottom": 994}},
            {"depth": 18, "className": "android.view.ViewGroup", "text": "", "desc": "国家补贴×超级补贴, ", "id": "", "clickable": false, "bounds": {"left": 23, "top": 660, "right": 530, "bottom": 994}},
            {"depth": 19, "className": "android.view.ViewGroup", "text": "", "desc": "", "id": "", "clickable": false, "bounds": {"left": 23, "top": 660, "right": 530, "bottom": 994}},
            {"depth": 20, "className": "android.view.ViewGroup", "text": "", "desc": "", "id": "", "clickable": true, "bounds": {"left": 23, "top": 660, "right": 276, "bottom": 994}},
            {"depth": 21, "className": "android.view.ViewGroup", "text": "", "desc": "", "id": "", "clickable": false, "bounds": {"left": 44, "top": 925, "right": 256, "bottom": 977}},
            {"depth": 22, "className": "android.widget.TextView", "text": "补贴价", "desc": "", "id": "", "clickable": false, "bounds": {"left": 160, "top": 935, "right": 256, "bottom": 974}},
            {"depth": 18, "className": "android.widget.Button", "text": "", "desc": "国家补贴", "id": "", "clickable": true, "bounds": {"left": 272, "top": 352, "right": 484, "bottom": 461}},
            {"depth": 19, "className": "android.view.ViewGroup", "text": "", "desc": "", "id": "", "clickable": false, "bounds": {"left": 292, "top": 382, "right": 464, "bottom": 432}},
            {"depth": 20, "className": "android.widget.TextView", "text": "国家补贴", "desc": "", "id": "", "clickable": false, "bounds": {"left": 292, "top": 382, "right": 464, "bottom": 432}}
          ],
          "supplementNodes": [
            {"className": "android.widget.View", "text": "", "desc": "深层被截断入口, ", "id": "", "clickable": true, "bounds": {"left": 50, "top": 1500, "right": 450, "bottom": 1620}},
            {"className": "android.widget.TextView", "text": "屏外预加载", "desc": "", "id": "", "clickable": false, "bounds": {"left": 1800, "top": 100, "right": 1080, "bottom": 200}}
          ]
        }
        """.trimIndent()
    ).jsonObject

    @Test
    fun parseLayoutNodesPreservesTrailingSpaceComputesCompassAndMergesSupplement() {
        val s = StudioState(
            com.autojs6.studio.platform.HeadlessPlatform,
            com.autojs6.studio.model.MemoryProjectStorage(),
            CIO
        )
        try {
            val parsed = parseLayoutNodes(jdSampleDump)

            // 1. 保留原始尾随空格，并识别出其子树中含可点子容器
            val superSubsidy = parsed.firstOrNull { it.desc == "国家补贴×超级补贴, " }
            assertTrue(superSubsidy != null, "应保留带尾随空格的原始 desc，实际：${parsed.map { it.desc }}")
            assertEquals("国家补贴×超级补贴,", superSubsidy.label)
            assertEquals("国家补贴×超级补贴, ", superSubsidy.rawSelectorValue)
            assertTrue(superSubsidy.clickableDescendant, "卡片容器子树内存在可点 ViewGroup，应标记 clickableDescendant=true")
            assertTrue(superSubsidy.effectiveClickable)

            // 2. 文本子节点「补贴价」向上 2 层（p2）即 clickable=true 的 ViewGroup
            val priceLabel = parsed.firstOrNull { it.text == "补贴价" }
            assertTrue(priceLabel != null)
            assertEquals(2, priceLabel.clickableAncestorSteps)
            assertEquals("p2", priceLabel.compassPath)
            assertTrue(priceLabel.effectiveClickable)

            // 3. 「国家补贴」TextView 向上 2 层（p2）即 clickable=true 的 Button
            val subsidyText = parsed.firstOrNull { it.text == "国家补贴" }
            assertTrue(subsidyText != null)
            assertEquals("p2", subsidyText.compassPath)

            // 4. supplementNodes 中的屏内截断节点应被补全，而无效屏外（left > right）节点被过滤
            assertTrue(parsed.any { it.desc == "深层被截断入口, " }, "ui_find 补充节点应被合并")
            assertTrue(parsed.none { it.text == "屏外预加载" }, "无效屏外 bounds 节点不应混入")

            // 5. extractAutoCandidates 不再误杀「国家补贴×超级补贴, 」
            val cands = s.extractAutoCandidates(jdSampleDump)
            assertTrue(cands.any { it.by == "desc" && it.value == "国家补贴×超级补贴, " }, "自动候选应包含原始 desc：$cands")

            // 6. stepCandidateNodes 排序应将可点/父可点/子可点全部排在前列
            val ordered = stepCandidateNodes(parsed)
            assertTrue(ordered.any { it.rawSelectorValue == "国家补贴×超级补贴, " })
        } finally {
            s.dispose()
        }
    }

    @Test
    fun pickerComputesCompassP2ForNonClickableChild() {
        val rawNodes = com.autojs6.studio.bridge.parseNodes(jdSampleDump["nodes"]!!.toString())
        val linked = PickerLogic.linkParentsByDepth(rawNodes.map { PickerLogic.normalize(it) })
        val priceNode = linked.first { it.text == "补贴价" }
        assertEquals("p2", PickerLogic.clickableAncestorPath(priceNode, linked))

        val superNode = linked.first { it.desc == "国家补贴×超级补贴, " }
        assertEquals("国家补贴×超级补贴, ", superNode.desc)
    }

    @Test
    fun clickNodeAndKitClickEmitCompassWhenSpecified() {
        val bWithCompass = newBlock(
            "clickNode",
            mapOf(
                "by" to ParamValue.Text("desc"),
                "value" to ParamValue.Text("国家补贴×超级补贴, "),
                "timeout" to ParamValue.Num(3000.0),
                "compass" to ParamValue.Text("p2")
            )
        )
        val proj = Project(
            name = "test",
            root = Project.rootBlock().copy(children = mapOf("body" to listOf(bWithCompass)))
        )
        val code = CodeGen.code(proj, markers = false)
        assertTrue(code.contains("""desc("国家补贴×超级补贴, ").findOne(3000)"""), code)
        assertTrue(code.contains(""".compass("p2")"""), code)

        // NodeTapStep 带 compass 展开为原生 smartClick(compass = "p2")
        val step = NodeTapStep(id = "s1", by = "desc", value = "国家补贴×超级补贴, ", compass = "p2")
        val stepBlocks = step.toBlocks()
        assertEquals(ParamValue.Text("p2"), stepBlocks[0].params["compass"])
        val nativeProj = Project(
            name = "native",
            root = Project.rootBlock().copy(children = mapOf("body" to stepBlocks))
        )
        val nativeCode = CodeGen.code(nativeProj, markers = false)
        assertTrue(nativeCode.contains(""".compass("p2")"""), nativeCode)
        assertTrue(nativeCode.contains("""descContains("国家补贴×超级补贴, ")"""), nativeCode)
        assertTrue(nativeCode.contains("smartClick("), nativeCode)
    }

    @Test
    fun parseAllBoundsNodesAndHitTestReturnsLayeredStackFromInnerToOuter() {
        val allBounds = com.autojs6.studio.ui.parseAllBoundsNodes(jdSampleDump)
        // 包含无文案的 clickable=true 容器与外层框架，远多于仅带文案的节点数
        val locatableOnly = parseLayoutNodes(jdSampleDump)
        assertTrue(allBounds.size > locatableOnly.size, "全量布局框应保留无文案容器：all=${allBounds.size} vs loc=${locatableOnly.size}")

        // 点击「补贴价」中心 (208, 955) 应同时命中：补贴价 TextView → 可点父容器 → 国家补贴×超级补贴卡片
        val hits = com.autojs6.studio.ui.components.hitTestLayoutNodes(allBounds, 208, 955, 1080, 2376)
        assertTrue(hits.size >= 3, "同位置应返回重叠多层供切换，实际：${hits.size}")
        assertEquals("补贴价", hits.first().text, "最小面积的精准节点应排首位")
        assertTrue(hits.any { it.desc == "国家补贴×超级补贴, " }, "外层带 desc 的卡片容器也应在重叠栈中")
    }

    @Test
    fun jdSignIconCompassP3RecognizedFromCardTapAndSmallIconTouchSlop() {
        // 复现真机京东特价页「点击领京豆 >」卡片：
        // depth=27 可点击卡片容器无文案，内部 depth=30 为 39×39 小图标 desc="sign icon" (p3)
        val signCardDump = Json.parseToJsonElement(
            """
            {
              "nodes": [
                {"depth": 26, "className": "android.view.View", "text": "", "desc": "", "id": "", "clickable": false, "bounds": {"left": 0, "top": 1137, "right": 1080, "bottom": 2094}},
                {"depth": 27, "className": "android.view.View", "text": "", "desc": "", "id": "", "clickable": true, "bounds": {"left": 552, "top": 1137, "right": 1065, "bottom": 1329}},
                {"depth": 28, "className": "android.view.View", "text": "", "desc": "", "id": "", "clickable": false, "bounds": {"left": 579, "top": 1164, "right": 825, "bottom": 1236}},
                {"depth": 29, "className": "android.view.View", "text": "", "desc": "", "id": "", "clickable": false, "bounds": {"left": 579, "top": 1164, "right": 636, "bottom": 1236}},
                {"depth": 30, "className": "android.widget.Image", "text": "", "desc": "sign icon", "id": "", "clickable": false, "bounds": {"left": 588, "top": 1164, "right": 627, "bottom": 1203}},
                {"depth": 30, "className": "android.widget.TextView", "text": "今天", "desc": "", "id": "", "clickable": false, "bounds": {"left": 579, "top": 1203, "right": 636, "bottom": 1236}},
                {"depth": 29, "className": "android.widget.TextView", "text": "抽3000京豆明天再来", "desc": "", "id": "", "clickable": false, "bounds": {"left": 663, "top": 1164, "right": 825, "bottom": 1236}}
              ],
              "supplementNodes": [
                {"depth": 33, "className": "android.widget.Image", "text": "", "desc": "deep sign icon", "id": "", "clickable": false, "bounds": {"left": 590, "top": 1166, "right": 625, "bottom": 1200}}
              ]
            }
            """.trimIndent()
        ).jsonObject

        val allBounds = com.autojs6.studio.ui.parseAllBoundsNodes(signCardDump)
        val signIcon = allBounds.firstOrNull { it.desc == "sign icon" }
        assertTrue(signIcon != null, "应解析出 desc=sign icon")
        assertEquals(3, signIcon.clickableAncestorSteps)
        assertEquals("p3", signIcon.compassPath)

        // 1) 点击卡片无文案红按钮区 (700, 1280)，应自动提取卡片内部带 compass 的可定位锚点（且保留原 View 卡片可切换）
        val cardHits = com.autojs6.studio.ui.components.hitTestLayoutNodes(allBounds, 700, 1280, 1080, 2376)
        assertTrue(cardHits.first().locatable, "点击无文案可点卡片应优先选中内部可定位锚点，实际：${cardHits.map { it.label to it.compassPath }}")
        assertTrue(cardHits.any { it.desc == "sign icon" && it.compassPath == "p3" }, "候选栈应包含 sign icon (p3)：$cardHits")
        assertTrue(cardHits.any { it.clickable && !it.locatable }, "原无文案可点 View 卡片应保留在候选栈中可切换")

        // 2) 手指瞄准 39×39 小图标 sign icon 稍偏 15px 到 (642, 1183)，触控容差应直接命中 sign icon
        val slopHits = com.autojs6.studio.ui.components.hitTestLayoutNodes(allBounds, 642, 1183, 1080, 2376)
        assertEquals("sign icon", slopHits.first().desc, "小图标触控容差应优先命中 sign icon，实际：${slopHits.map { it.label to it.desc }}")

        // 3) 深层 supplementNodes（depth=33）经最小可点击祖先（depth=27）推算出 compass=p6
        val deepIcon = allBounds.firstOrNull { it.desc == "deep sign icon" }
        assertTrue(deepIcon != null)
        assertEquals("p6", deepIcon.compassPath)
    }

    @Test
    fun `bottom-half node auto-docks detail card to top without covering node or shrinking canvas`() {
        val dh = 2400
        // 底部导航栏「购物车」位于屏幕最下端
        val bottomTab = com.autojs6.studio.ui.LayoutNode(
            depth = 10, className = "android.view.View", text = "购物车", desc = "", id = "",
            clickable = true, left = 648, top = 2160, right = 864, bottom = 2340
        )
        assertTrue(
            com.autojs6.studio.ui.components.shouldDockNodeCardAtTop(bottomTab, dh),
            "下半屏节点应自动将弹窗停靠到顶部，避免遮挡目标节点"
        )
        val topFrac = com.autojs6.studio.ui.components.computeNodeCardMaxHeightFraction(bottomTab, dh, dockTop = true)
        assertTrue(topFrac < bottomTab.top.toFloat() / dh, "顶部停靠弹窗高度占比($topFrac)必须小于节点顶边位置")

        // 中下部商品按钮（如 y=1560..1680）同样应自动停靠顶部且不遮挡
        val lowerCard = com.autojs6.studio.ui.LayoutNode(
            depth = 12, className = "android.widget.Button", text = "我的福利", desc = "", id = "",
            clickable = true, left = 800, top = 1560, right = 1020, bottom = 1680
        )
        assertTrue(com.autojs6.studio.ui.components.shouldDockNodeCardAtTop(lowerCard, dh))
        val lowerFrac = com.autojs6.studio.ui.components.computeNodeCardMaxHeightFraction(lowerCard, dh, dockTop = true)
        assertTrue(lowerFrac <= 0.46f && lowerFrac < lowerCard.top.toFloat() / dh)

        // 上半屏「搜索」按钮应停靠底部且不遮挡
        val topSearch = com.autojs6.studio.ui.LayoutNode(
            depth = 8, className = "android.widget.Button", text = "搜索", desc = "", id = "",
            clickable = true, left = 840, top = 280, right = 1020, bottom = 360
        )
        assertTrue(!com.autojs6.studio.ui.components.shouldDockNodeCardAtTop(topSearch, dh))
        val bottomFrac = com.autojs6.studio.ui.components.computeNodeCardMaxHeightFraction(topSearch, dh, dockTop = false)
        assertTrue(bottomFrac < 1f - topSearch.bottom.toFloat() / dh)
    }
}
