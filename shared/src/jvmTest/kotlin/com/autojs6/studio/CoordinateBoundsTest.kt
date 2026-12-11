package com.autojs6.studio

import com.autojs6.studio.bridge.DeviceInfo
import com.autojs6.studio.bridge.screenSizeOf
import com.autojs6.studio.diagnose.Diagnose
import com.autojs6.studio.model.Block
import com.autojs6.studio.model.ParamValue
import com.autojs6.studio.model.Project
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 第七轮审查（2026-12-10）：坐标积木的越界提示。
 * 以前 coordClick / swipe 填了负数或超出屏幕的坐标，诊断一声不吭，真机上只是「点了没反应」。
 */
class CoordinateBoundsTest {
    private fun block(type: String, vararg p: Pair<String, Any>) = Block("b", type, params = p.associate { (k, v) ->
        k to if (v is Number) ParamValue.Num(v.toDouble()) else ParamValue.Text(v.toString())
    })

    private fun issues(b: Block, info: DeviceInfo? = null) =
        Diagnose.scan(Project(root = Project.rootBlock().copy(children = mapOf("body" to listOf(b)))), info)
            .filter { it.ruleId.startsWith("coord_") }

    private val phone = DeviceInfo(screenWidth = 1080, screenHeight = 2400)

    @Test
    fun negativeIsErrorEvenWithoutDevice() {
        val i = issues(block("coordClick", "x" to -5, "y" to 100)).single()
        assertEquals("ERROR", i.level.name)
        assertEquals("coord_negative", i.ruleId)
        assertEquals("b", i.blockId)
        assertTrue("-5" in i.title, i.title)
    }

    @Test
    fun offScreenIsOnlyReportedWhenScreenIsKnown() {
        val b = block("coordClick", "x" to 540, "y" to 3000)
        assertTrue(issues(b).isEmpty(), "不知道分辨率时不猜")
        val i = issues(b, phone).single()
        assertEquals("WARN", i.level.name)
        assertEquals("coord_off_screen", i.ruleId)
    }

    @Test
    fun edgesAndLandscapeAreHandled() {
        assertTrue(issues(block("coordClick", "x" to 1079, "y" to 2399), phone).isEmpty())
        assertTrue(issues(block("coordClick", "x" to 2000, "y" to 500), phone).isEmpty(), "横屏时 x 可以到 2399")
        assertEquals(1, issues(block("coordClick", "x" to 1080, "y" to 2400), phone).size, "坐标从 0 起算，等于宽高已在屏幕外")
    }

    @Test
    fun swipeChecksBothEnds() {
        val one = issues(block("swipe", "x1" to 540, "y1" to 1600, "x2" to 540, "y2" to -10), phone)
        assertEquals(listOf("coord_negative"), one.map { it.ruleId })
        val two = issues(block("kitSwipe", "x1" to -1, "y1" to 0, "x2" to 5000, "y2" to 0), phone)
        assertEquals(listOf("coord_negative", "coord_off_screen"), two.map { it.ruleId })
    }

    @Test
    fun expressionsAndMissingParamsAreSkipped() {
        assertTrue(issues(block("coordClick", "x" to "device.width / 2", "y" to 99999), phone).isEmpty())
        assertTrue(issues(block("coordClick"), phone).isEmpty(), "没填的参数走积木默认值，不报")
        assertTrue(issues(block("sleep", "x" to -1), phone).isEmpty(), "只检查坐标积木")
    }

    @Test
    fun screenSizeIsReadFromEitherShape() {
        fun size(s: String) = screenSizeOf(Json.parseToJsonElement(s).jsonObject)
        assertEquals(1080 to 2400, size("""{"display":{"width":1080,"height":2400}}"""))
        assertEquals(720 to 1600, size("""{"screen":{"width":"720","height":"1600"}}"""))
        assertEquals(1440 to 3200, size("""{"screenWidth":1440,"screenHeight":3200}"""))
        assertEquals(0 to 0, size("""{"build":{}}"""), "没有分辨率时为 0（未知）")
        assertEquals(0 to 0, size("""{"display":{"width":null,"height":-1}}"""))
    }
}
