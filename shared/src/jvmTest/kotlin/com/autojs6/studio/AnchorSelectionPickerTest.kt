package com.autojs6.studio

import com.autojs6.studio.model.ParamValue
import com.autojs6.studio.picker.NodeSelectorEngine
import com.autojs6.studio.step.NodeTapStep
import com.autojs6.studio.ui.LayoutNode
import com.autojs6.studio.ui.components.shouldDockNodeCardAtTop
import com.autojs6.studio.ui.resolveStepSelectorFromProposal
import com.autojs6.studio.ui.shouldUseCoordinateForLiveClick
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class AnchorSelectionPickerTest {

    private fun testNode(
        depth: Int,
        className: String,
        text: String = "",
        desc: String = "",
        id: String = "",
        clickable: Boolean = false,
        left: Int,
        top: Int,
        right: Int,
        bottom: Int,
        clickableAncestorSteps: Int = if (clickable) 0 else -1,
        parentIndex: Int = -1,
        indexInParent: Int = -1
    ) = LayoutNode(
        depth = depth,
        className = className,
        text = text,
        desc = desc,
        id = id,
        clickable = clickable,
        left = left,
        top = top,
        right = right,
        bottom = bottom,
        clickableAncestorSteps = clickableAncestorSteps,
        parentIndex = parentIndex,
        indexInParent = indexInParent
    )

    @Test
    fun `unlabeled clickable RelativeLayout with multiple child anchors proposes distinct selectable options`() {
        val floatingBall = testNode(
            depth = 5,
            className = "android.widget.RelativeLayout",
            clickable = true,
            left = 825,
            top = 1438,
            right = 1020,
            bottom = 1663
        )
        val countdownText = testNode(
            depth = 8,
            className = "android.widget.TextView",
            text = "15s",
            clickable = false,
            left = 870,
            top = 1460,
            right = 975,
            bottom = 1500,
            clickableAncestorSteps = 3,
            parentIndex = 0,
            indexInParent = 0
        )
        val doneText = testNode(
            depth = 8,
            className = "android.widget.TextView",
            text = "已完成",
            clickable = false,
            left = 855,
            top = 1510,
            right = 990,
            bottom = 1555,
            clickableAncestorSteps = 3,
            parentIndex = 0,
            indexInParent = 1
        )
        val returnText = testNode(
            depth = 8,
            className = "android.widget.TextView",
            text = "点击立即返回",
            clickable = false,
            left = 835,
            top = 1565,
            right = 1010,
            bottom = 1625,
            clickableAncestorSteps = 3,
            parentIndex = 0,
            indexInParent = 2
        )
        // 容器内重复文案应去重，不占多个推荐名额
        val duplicateDone = testNode(
            depth = 9,
            className = "android.widget.TextView",
            text = "已完成",
            clickable = false,
            left = 855,
            top = 1510,
            right = 990,
            bottom = 1555,
            clickableAncestorSteps = 4,
            parentIndex = 0,
            indexInParent = 3
        )

        val allNodes = listOf(floatingBall, countdownText, doneText, returnText)
        val proposals = NodeSelectorEngine.propose(floatingBall, allNodes)

        // 最多保留 8 个优质去重方案，且包含多个不同子锚点及各自的 pN / k
        assertTrue(proposals.size in 4..8, "应生成多个可选方案: ${proposals.map { it.title }}")
        assertEquals(
            proposals.size,
            proposals.map { listOf(it.by, it.value, it.compass, it.strategy) }.distinct().size,
            "方案列表不应重复"
        )

        // 同一容器内若存在重复文案节点，去重后只保留 1 组，不重复占名额
        val dedupProposals = NodeSelectorEngine.propose(floatingBall, allNodes + duplicateDone)
        assertTrue(dedupProposals.count { it.value == "已完成" && it.compass == "p3" } <= 1)

        // 稳定中文文案「已完成」「点击立即返回」应排在易变倒计时「15s」之前
        val doneProposalP3 = proposals.firstOrNull { it.value == "已完成" && it.compass == "p3" }
        val doneProposalK = proposals.firstOrNull { it.value == "已完成" && it.compass == "k5" }
        val returnProposalP3 = proposals.firstOrNull { it.value == "点击立即返回" && it.compass == "p3" }
        val returnProposalK = proposals.firstOrNull { it.value == "点击立即返回" && it.compass == "k5" }

        assertNotNull(doneProposalP3, "应包含「已完成」p3 方案: ${proposals.map { it.title }}")
        assertNotNull(doneProposalK, "应包含「已完成」k5 抗改版方案: ${proposals.map { it.title }}")
        assertNotNull(returnProposalP3, "应包含「点击立即返回」p3 方案: ${proposals.map { it.title }}")
        assertNotNull(returnProposalK, "应包含「点击立即返回」k5 抗改版方案: ${proposals.map { it.title }}")
        proposals.forEach { p ->
            assertTrue(NodeSelectorEngine.isValidCompass(p.compass), "生成的 compass 必须符合 AutoJs6 CompassParser 语法: ${p.compass}")
        }

        // 易变倒计时 "15s" 即使存在，也不应排在稳定中文文案前面
        val firstCountdownIdx = proposals.indexOfFirst { it.value == "15s" }
        if (firstCountdownIdx >= 0) {
            assertTrue(
                firstCountdownIdx > proposals.indexOf(doneProposalP3) &&
                    firstCountdownIdx > proposals.indexOf(returnProposalP3),
                "易变倒计时文本应排在稳定中文锚点之后"
            )
        }

        // 每个方案都有清晰中文说明与可执行的 compass 定位代码
        proposals.forEach { p ->
            assertTrue(p.description.isNotBlank(), "方案应携带中文说明: ${p.title}")
            assertTrue(p.code.contains("compass("), "子锚点方案代码应包含 compass(): ${p.code}")
        }

        // 下半屏悬浮球应自动置顶避让弹窗
        assertTrue(shouldDockNodeCardAtTop(floatingBall, 2400))
    }

    @Test
    fun `selected proposal preserves exact by value and compass for step recording and codegen`() {
        val floatingBall = testNode(
            depth = 5,
            className = "android.widget.RelativeLayout",
            clickable = true,
            left = 825,
            top = 1438,
            right = 1020,
            bottom = 1663
        )
        val returnText = testNode(
            depth = 8,
            className = "android.widget.TextView",
            text = "点击立即返回",
            left = 835,
            top = 1565,
            right = 1010,
            bottom = 1625,
            clickableAncestorSteps = 3
        )
        val doneText = testNode(
            depth = 8,
            className = "android.widget.TextView",
            text = "已完成",
            left = 855,
            top = 1510,
            right = 990,
            bottom = 1555,
            clickableAncestorSteps = 3
        )

        val proposals = NodeSelectorEngine.propose(floatingBall, listOf(floatingBall, returnText, doneText))
        val selectedK = proposals.firstOrNull { it.value == "点击立即返回" && it.compass == "k5" }
        assertNotNull(selectedK)

        val resolved = resolveStepSelectorFromProposal(selectedK, floatingBall)
        assertNotNull(resolved)
        assertEquals(Triple("text", "点击立即返回", "k5"), resolved)

        val step = NodeTapStep(
            id = "step-1",
            by = resolved.first,
            value = resolved.second,
            pkg = "com.jingdong.app.mall",
            compass = resolved.third
        )
        val blocks = step.toBlocks()
        assertEquals(listOf("kitWaitFor", "kitClick"), blocks.map { it.type })
        val clickParams = blocks[1].params
        assertEquals(ParamValue.Text("text"), clickParams["by"])
        assertEquals(ParamValue.Text("点击立即返回"), clickParams["value"])
        assertEquals(ParamValue.Text("k5"), clickParams["compass"])
        assertTrue(NodeSelectorEngine.isOpaqueHashOrToken("400890251b7c9e8a1234"))
        assertTrue(!NodeSelectorEngine.isOpaqueHashOrToken("每日来京东特价(0/5)"))

        // 复现京东任务行：含无语义哈希串 400890251b... 与可读中文文案时，中文人话锚点必须排在最前面
        val taskCard = testNode(
            depth = 10, className = "android.view.View", clickable = true,
            left = 21, top = 1077, right = 1059, bottom = 1275
        )
        val hashChild = testNode(
            depth = 12, className = "android.widget.TextView", text = "400890251b7c9e8a1234",
            left = 30, top = 1080, right = 200, bottom = 1110, clickableAncestorSteps = 2
        )
        val titleChild = testNode(
            depth = 12, className = "android.widget.TextView", text = "每日来京东特价(0/5)",
            left = 230, top = 1100, right = 600, bottom = 1160, clickableAncestorSteps = 2
        )
        val btnChild = testNode(
            depth = 12, className = "android.widget.TextView", text = "去看看",
            left = 800, top = 1140, right = 980, bottom = 1210, clickableAncestorSteps = 2
        )
        // 真实任务页有多个同名「去看看」按钮
        val otherCardBtn = testNode(
            depth = 12, className = "android.widget.TextView", text = "去看看",
            left = 800, top = 1540, right = 980, bottom = 1610, clickableAncestorSteps = 2
        )
        val taskProposals = NodeSelectorEngine.propose(taskCard, listOf(taskCard, hashChild, titleChild, btnChild, otherCardBtn))
        assertTrue(taskProposals.isNotEmpty())
        assertEquals("每日来京东特价(0/5)", taskProposals.first().value, "屏幕唯一的可读中文任务标题必须排在哈希串与重名按钮前面：${taskProposals.map { it.value }}")
        assertTrue(taskProposals.any { it.value == "去看看" }, "按钮中文锚点应一并保留供用户点选：${taskProposals.map { it.value }}")
        assertTrue(taskProposals.indexOfFirst { it.value == "每日来京东特价(0/5)" } < taskProposals.indexOfFirst { it.value == "400890251b7c9e8a1234" }.let { if (it < 0) Int.MAX_VALUE else it })
    }

    @Test
    fun `non-clickable child text with parent compass p3 uses live coordinate click while preserving selector`() {
        val returnText = testNode(
            depth = 9,
            className = "android.widget.TextView",
            text = "点击立即返回",
            id = "com.jingdong.app.mall:id/task_sub_text",
            clickable = false,
            left = 833, top = 1602, right = 1012, bottom = 1639,
            clickableAncestorSteps = 3
        )
        val proposals = NodeSelectorEngine.propose(returnText, listOf(returnText))
        assertTrue(proposals.isNotEmpty())
        val p3 = proposals.first()
        val resolved = resolveStepSelectorFromProposal(p3, returnText)
        assertNotNull(resolved)
        assertEquals("text", resolved.first)
        assertEquals("点击立即返回", resolved.second)
        assertEquals("p3", resolved.third)
        assertTrue(
            shouldUseCoordinateForLiveClick(returnText, usePoint = false, compass = resolved.third, proposal = p3),
            "自身 clickable=false 且需 compass=p3 寻父的节点，真机实时点击必须走中心坐标触控触发"
        )

        val directBtn = testNode(
            depth = 6,
            className = "android.widget.Button",
            text = "立即签到",
            clickable = true,
            left = 300, top = 800, right = 700, bottom = 920,
            clickableAncestorSteps = 0
        )
        assertFalse(
            shouldUseCoordinateForLiveClick(directBtn, usePoint = false, compass = "", proposal = null),
            "自身直接可点且无寻父路径的唯一按钮可继续走无障碍选择器点击"
        )
    }
}
