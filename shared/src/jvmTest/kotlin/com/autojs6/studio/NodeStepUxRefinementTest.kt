package com.autojs6.studio

import com.autojs6.studio.picker.NodeSelectorEngine
import com.autojs6.studio.ui.LayoutNode
import com.autojs6.studio.ui.components.computeNodeCardMaxHeightFraction
import com.autojs6.studio.ui.components.hitTestLayoutNodes
import com.autojs6.studio.ui.components.shouldDockNodeCardAtTop
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class NodeStepUxRefinementTest {

    private fun testNode(
        depth: Int = 6,
        className: String = "android.widget.TextView",
        text: String = "",
        desc: String = "",
        id: String = "",
        clickable: Boolean = false,
        left: Int = 0,
        top: Int = 0,
        right: Int = 100,
        bottom: Int = 100,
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
    fun `special characters in text and desc are safely escaped and title is single line`() {
        val trickyText = "第1行 \"领券\"\n第2行 C:\\path\\to\\item"
        val node = testNode(
            depth = 5,
            text = trickyText,
            clickable = true,
            left = 100,
            top = 200,
            right = 400,
            bottom = 280
        )

        val direct = NodeSelectorEngine.buildLocateCode("text", trickyText)
        assertTrue(direct.contains("""\"领券\""""), direct)
        assertTrue(direct.contains("""\n"""), direct)
        assertTrue(direct.contains("""C:\\path\\to\\item"""), direct)
        assertFalse(direct.contains("\n第2行"), "生成代码字面量不得包含裸换行: $direct")

        val pickup = NodeSelectorEngine.buildPickupCode(node)
        assertTrue(pickup.contains("""pickup({"""), pickup)
        assertTrue(pickup.contains("""\"领券\""""), pickup)
        assertTrue(pickup.contains("""C:\\path\\to\\item"""), pickup)
        assertFalse(pickup.contains('\n'), "pickup 单行代码不得包含换行: $pickup")

        val proposals = NodeSelectorEngine.propose(node, listOf(node))
        assertTrue(proposals.isNotEmpty())
        proposals.forEach { p ->
            assertFalse(p.title.contains('\n'), "方案标题应折叠换行: ${p.title}")
            assertFalse(p.title.contains('\r'), "方案标题应折叠回车: ${p.title}")
        }
    }

    @Test
    fun `long or multiline text prefers textContains or descContains over brittle exact match`() {
        val longText = "限时特惠活动专场 满299减50 仅剩02:15:09 立即抢购更多精选好物别错过"
        val longNode = testNode(
            depth = 10,
            text = longText,
            clickable = false,
            clickableAncestorSteps = 2,
            left = 60,
            top = 400,
            right = 900,
            bottom = 480
        )
        val proposals = NodeSelectorEngine.propose(longNode, listOf(longNode))
        val best = proposals.first()
        assertEquals("textContains", best.by, "超长文本首选应切换为 textContains，实际: $proposals")
        assertEquals("p2", best.compass)
        assertTrue(best.value.length <= 24, "截取片段应紧凑稳定: ${best.value}")
        assertTrue(best.code.contains("textContains("), best.code)
        assertTrue(best.code.contains(""".compass("p2")"""), best.code)
        assertTrue(proposals.any { it.by == "text" && it.value == longText }, "仍应保留精确匹配备选方案")

        val multilineDesc = "超级补贴专区\n满100减20元"
        val descNode = testNode(
            depth = 8,
            className = "android.view.View",
            desc = multilineDesc,
            clickable = true,
            left = 40,
            top = 600,
            right = 500,
            bottom = 720
        )
        val descBest = NodeSelectorEngine.propose(descNode, listOf(descNode)).first()
        assertEquals("descContains", descBest.by)
        assertEquals("超级补贴专区", descBest.value)
        assertTrue(descBest.code.contains("""descContains("超级补贴专区")"""), descBest.code)
    }

    @Test
    fun `sibling anchor ranks nearest unique sibling first and deduplicates compass`() {
        val parent = testNode(
            depth = 5,
            className = "android.widget.LinearLayout",
            left = 0,
            top = 300,
            right = 1080,
            bottom = 600,
            parentIndex = -1,
            indexInParent = 0
        )
        val farSibling = testNode(
            text = "很远的活动标题",
            left = 20,
            top = 320,
            right = 200,
            bottom = 380,
            parentIndex = 0,
            indexInParent = 0
        )
        val midNoise = testNode(
            className = "android.widget.Button",
            text = "领取",
            clickable = true,
            left = 220,
            top = 320,
            right = 360,
            bottom = 380,
            parentIndex = 0,
            indexInParent = 1
        )
        val nearSibling = testNode(
            text = "每日签到",
            id = "com.demo:id/sign_title",
            left = 380,
            top = 320,
            right = 600,
            bottom = 380,
            parentIndex = 0,
            indexInParent = 2
        )
        val targetDupBtn = testNode(
            className = "android.widget.Button",
            text = "领取",
            clickable = true,
            left = 700,
            top = 320,
            right = 900,
            bottom = 380,
            parentIndex = 0,
            indexInParent = 3
        )
        val all = listOf(parent, farSibling, midNoise, nearSibling, targetDupBtn)
        val proposals = NodeSelectorEngine.propose(targetDupBtn, all)
        val siblingProposals = proposals.filter { it.strategy == "sibling_compass" }
        assertTrue(siblingProposals.isNotEmpty(), "重名按钮应生成兄弟锚点方案: $proposals")
        assertEquals("s>1", siblingProposals.first().compass, "应优先选择距离最近的紧邻兄弟（index 2 -> 3，s>1）")
        assertEquals("每日签到", siblingProposals.first().value)
        assertEquals(
            siblingProposals.map { it.compass }.distinct().size,
            siblingProposals.size,
            "兄弟锚点 compass 不应重复: $siblingProposals"
        )
    }

    @Test
    fun `bottom half node docks card at top without obscuring target`() {
        val bottomNode = testNode(
            className = "android.widget.Button",
            text = "立即结算",
            clickable = true,
            left = 600,
            top = 1850,
            right = 1020,
            bottom = 2000
        )
        assertTrue(shouldDockNodeCardAtTop(bottomNode, 2400), "下半屏节点弹窗应自动置顶避让")
        val frac = computeNodeCardMaxHeightFraction(bottomNode, 2400, dockTop = true)
        assertTrue(frac in 0.24f..0.46f, "最大高度占比应在安全区间: $frac")

        val hits = hitTestLayoutNodes(listOf(bottomNode), 800, 1920, 1080, 2400)
        assertEquals(listOf(bottomNode), hits)
    }
}
