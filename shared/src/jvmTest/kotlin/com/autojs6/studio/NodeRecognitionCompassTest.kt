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
            CIO,
            com.autojs6.studio.runtime.RhinoRunEngine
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

        // NodeTapStep 带 compass 展开为 kitClick(compass = "p2")
        val step = NodeTapStep(id = "s1", by = "desc", value = "国家补贴×超级补贴, ", compass = "p2")
        val stepBlocks = step.toBlocks()
        assertEquals(ParamValue.Text("p2"), stepBlocks[1].params["compass"])
        val kitProj = Project(
            name = "kit",
            root = Project.rootBlock().copy(children = mapOf("body" to stepBlocks))
        )
        val kitCode = CodeGen.code(kitProj, markers = false, includeKit = false)
        assertTrue(kitCode.contains("""compass: "p2""""), kitCode)
        assertTrue(kitCode.contains("""value: "国家补贴×超级补贴, """"), kitCode)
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
}
