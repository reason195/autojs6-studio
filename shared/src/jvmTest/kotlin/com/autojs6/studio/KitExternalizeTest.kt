package com.autojs6.studio

import com.autojs6.studio.catalog.CodeGen
import com.autojs6.studio.model.ParamValue
import com.autojs6.studio.model.Project
import com.autojs6.studio.model.newBlock
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * 外置护栏运行时（aj6_kit.js）的回归。
 *
 * 背景（2026-12-02 真机实测）：MCP 桥接单次请求体有硬上限——payload 32 KB 通过、48 KB 起返回
 * 400 `LIMIT_EXCEEDED: the encoded bridge request exceeds ...`。而带运行时的脚本 JSON 编码后
 * 约 129 KB，于是「Studio 生成的真机脚本」根本发不到手机上，点「发送到真机」必失败。
 *
 * 修法：运行时外置成设备文件，主脚本只剩几 KB，用 `new Function` 读文件取回 `var Kit`。
 */
class KitExternalizeTest {

    private fun kitProject(): Project {
        val body = listOf(
            newBlock("autoWait"),
            newBlock("kitBoot", mapOf(
                "pkg" to ParamValue.Text("com.jingdong.app.mall"),
                "name" to ParamValue.Text("交互 · 京东")
            )),
            newBlock("kitLaunch"),
            newBlock("kitGuard"),
            newBlock("kitTaskLoop"),
            newBlock("kitFinish")
        )
        return Project(name = "交互 · 京东", root = Project.rootBlock().copy(children = mapOf("body" to body)))
    }

    @Test
    fun inlineModeStillEmbedsRuntimeAndBreaksTheBridgeLimit() {
        val code = CodeGen.code(kitProject())
        val bytes = code.toByteArray(Charsets.UTF_8).size
        assertTrue(code.contains("var Kit = (function () {"), "内联模式仍应有运行时定义")
        // 这就是为什么必须外置：实测 129 KB，远超 32 KB 的桥接安全线
        assertTrue(bytes > 32 * 1024, "内联脚本应超过桥接上限（实测 $bytes 字节）")
    }

    @Test
    fun externalModeShrinksScriptAndLoadsFromDevicePath() {
        val path = "/storage/emulated/0/脚本/a6studio/aj6_kit.js"
        val code = CodeGen.code(kitProject(), externalKitPath = path)
        val bytes = code.toByteArray(Charsets.UTF_8).size
        // 主脚本要能塞进桥接上限，否则修了等于没修
        assertTrue(bytes < 32 * 1024, "外置后主脚本应远小于 32 KB（实测 $bytes 字节）")
        assertTrue(code.contains("files.read("), "应通过 files.read 读取运行时文件")
        assertTrue(code.contains("new Function("), "应通过 new Function 执行并取回 var Kit")
        assertTrue(code.contains(path), "应引用给定的设备路径")
        assertFalse(code.contains("function kitIsStopping"), "外置模式下不再内联运行时实现")
    }

    @Test
    fun externalModeKeepsTheSameMainProgram() {
        val a = CodeGen.code(kitProject())
        val b = CodeGen.code(kitProject(), externalKitPath = "/x/aj6_kit.js")
        // 两种模式的主程序部分（积木生成结果）必须一致：外置只影响运行时的注入方式
        assertEquals(
            a.substringAfter("var _tl =").substringBefore("\n\n") ,
            b.substringAfter("var _tl =").substringBefore("\n\n"),
            "主程序生成结果不应因运行时外置而改变"
        )
    }
}