package com.autojs6.studio

import com.autojs6.studio.bridge.BridgeException
import com.autojs6.studio.catalog.Catalog
import com.autojs6.studio.model.Block
import com.autojs6.studio.model.ParamValue
import com.autojs6.studio.runtime.LogEntry
import com.autojs6.studio.ui.DeviceBridgeFailureKind
import com.autojs6.studio.ui.canvas.formatBlockSummary
import com.autojs6.studio.ui.canvas.formatDurationMs
import com.autojs6.studio.ui.classifyDeviceBridgeError
import com.autojs6.studio.ui.panes.RunLogFilter
import com.autojs6.studio.ui.panes.filterRunLogs
import com.autojs6.studio.ui.panes.formatLogsForCopy
import com.autojs6.studio.ui.panes.isProblemLog
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class RunCanvasUxTest {

    @Test
    fun `log problem filter keeps errors warnings and failure keywords`() {
        val logs = listOf(
            LogEntry("sys", "正在发送脚本到真机执行…", 10),
            LogEntry("info", "点击: 立即领取", 20),
            LogEntry("warn", "重试第 1 次", 30),
            LogEntry("info", "未找到控件: 签到按钮", 40),
            LogEntry("error", "真机调用失败：LIMIT_EXCEEDED", 50),
            LogEntry("ok", "任务完成", 60)
        )

        assertFalse(isProblemLog(logs[0]))
        assertFalse(isProblemLog(logs[1]))
        assertTrue(isProblemLog(logs[2]))
        assertTrue(isProblemLog(logs[3]))
        assertTrue(isProblemLog(logs[4]))
        assertFalse(isProblemLog(logs[5]))

        assertEquals(logs, filterRunLogs(logs, RunLogFilter.ALL))
        val problems = filterRunLogs(logs, RunLogFilter.PROBLEMS)
        assertEquals(3, problems.size)
        assertEquals(listOf(logs[2], logs[3], logs[4]), problems)
    }

    @Test
    fun `formatLogsForCopy renders readable timestamps and chinese level tags`() {
        assertEquals("", formatLogsForCopy(emptyList()))

        val logs = listOf(
            LogEntry("sys", "开始执行", 0),
            LogEntry("info", "打开首页", 120),
            LogEntry("warn", "等待超时", 450),
            LogEntry("error", "脚本异常", 900)
        )
        val formatted = formatLogsForCopy(logs)
        assertEquals(
            listOf(
                "[系统] 开始执行",
                "[120] [信息] 打开首页",
                "[450] [警告] 等待超时",
                "[900] [错误] 脚本异常"
            ).joinToString("\n"),
            formatted
        )
    }

    @Test
    fun `block summary formats clickNode with compass and sleep durations into human chinese`() {
        val clickDef = Catalog.byType("clickNode")!!
        val clickBlock = Block(
            id = "b1",
            type = "clickNode",
            params = mapOf(
                "by" to ParamValue.Text("desc"),
                "value" to ParamValue.Text("sign icon"),
                "compass" to ParamValue.Text("p3")
            )
        )
        val clickSummary = formatBlockSummary(clickBlock, clickDef)
        assertEquals("点「sign icon」 ↑p3", clickSummary[0])
        assertEquals("按描述", clickSummary[1])

        val sleepDef = Catalog.byType("sleep")!!
        assertEquals(
            listOf("等 1.5s"),
            formatBlockSummary(Block("b2", "sleep", mapOf("ms" to ParamValue.Num(1500.0))), sleepDef)
        )
        assertEquals("500ms", formatDurationMs(500.0))
        assertEquals("3s", formatDurationMs(3000.0))
        assertEquals("1.5s", formatDurationMs(1500.0))
    }

    @Test
    fun `block summary formats common blocks without raw english param keys`() {
        val waitDef = Catalog.byType("waitText")!!
        val waitSummary = formatBlockSummary(
            Block("w1", "waitText", mapOf("value" to ParamValue.Text("立即领奖"), "timeout" to ParamValue.Num(8000.0))),
            waitDef
        )
        assertEquals(listOf("等「立即领奖」出现", "最多 8s"), waitSummary)

        val setDef = Catalog.byType("setTextNode")!!
        assertEquals(
            listOf("向「搜索框」输入「手机」"),
            formatBlockSummary(
                Block("s1", "setTextNode", mapOf("value" to ParamValue.Text("搜索框"), "text" to ParamValue.Text("手机"))),
                setDef
            )
        )

        val coordDef = Catalog.byType("coordClick")!!
        assertEquals(
            listOf("点坐标 (540, 1200)"),
            formatBlockSummary(
                Block("c1", "coordClick", mapOf("x" to ParamValue.Num(540.0), "y" to ParamValue.Num(1200.0))),
                coordDef
            )
        )

        val launchDef = Catalog.byType("launchPackage")!!
        assertEquals(
            listOf("打开 com.example.app", "等 1.5s"),
            formatBlockSummary(
                Block("l1", "launchPackage", mapOf("pkg" to ParamValue.Text("com.example.app"), "wait" to ParamValue.Num(1500.0))),
                launchDef
            )
        )
    }

    @Test
    fun `classifyDeviceBridgeError separates payload limit and tool errors from disconnection`() {
        assertEquals(
            DeviceBridgeFailureKind.PAYLOAD_LIMIT,
            classifyDeviceBridgeError(BridgeException("LIMIT_EXCEEDED: encoded request > 98304", code = "TOOL_ERROR"))
        )
        assertEquals(
            DeviceBridgeFailureKind.PAYLOAD_LIMIT,
            classifyDeviceBridgeError(BridgeException("exceeds the negotiated byte budget"))
        )
        assertEquals(
            DeviceBridgeFailureKind.BIZ_TOOL_ERROR,
            classifyDeviceBridgeError(BridgeException("bad path", code = "INVALID_ARGUMENTS"))
        )
        assertEquals(
            DeviceBridgeFailureKind.BIZ_TOOL_ERROR,
            classifyDeviceBridgeError(BridgeException("script syntax error", code = "TOOL_ERROR"))
        )
        assertEquals(
            DeviceBridgeFailureKind.BIZ_TOOL_ERROR,
            classifyDeviceBridgeError(BridgeException("runtime failure", code = "MCP_TOOL_ERROR"))
        )
        assertEquals(
            DeviceBridgeFailureKind.DISCONNECTED,
            classifyDeviceBridgeError(BridgeException("Connection refused", code = "NETWORK_ERROR"))
        )
        assertEquals(
            DeviceBridgeFailureKind.DISCONNECTED,
            classifyDeviceBridgeError(BridgeException("timeout"))
        )
    }
}
