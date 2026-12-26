package com.autojs6.studio

import com.autojs6.studio.bridge.McpClient
import com.autojs6.studio.platform.AdbUsbBridge
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Live integration check against a real AutoJs6 device. Disabled unless both env vars are set,
 * so it never breaks CI:
 *
 *   A6_MCP_URL=http://<手机IP>:9637/mcp A6_MCP_TOKEN=<令牌> \
 *     ./gradlew :shared:jvmTest --tests "com.autojs6.studio.LiveMcpTest"
 *
 * The USB variant runs the real `adb` (not the fake used by unit tests), so it needs the phone
 * plugged in with USB debugging on, AutoJs6 in the foreground, plus `A6_USB_LIVE=1`:
 *
 *   A6_MCP_TOKEN=<令牌> A6_USB_LIVE=1 ./gradlew :shared:jvmTest --tests "com.autojs6.studio.LiveMcpTest"
 *
 * Both run the same chain; only the way in differs (Wi-Fi vs `adb forward`).
 *
 * This exists because "抓不到真机" was the recurring complaint: the client logic must be verified
 * against the actual server, not against a mock.
 */
class LiveMcpTest {

    private val url = System.getenv("A6_MCP_URL")
    private val token = System.getenv("A6_MCP_TOKEN")

    @Test
    fun `handshake ping and ui dump against a real device`() {
        if (url.isNullOrBlank()) {
            println("SKIP LiveMcpTest: set A6_MCP_URL / A6_MCP_TOKEN")
            return
        }
        runBlocking { exercise(client(url), "LIVE") }
    }

    @Test
    fun `usb bridge opens a real adb tunnel and runs the whole chain through it`() {
        if (System.getenv("A6_USB_LIVE") != "1") {
            println("SKIP UsbLive: plug in the phone and set A6_USB_LIVE=1")
            return
        }
        val bridge = AdbUsbBridge()
        try {
            val tunnel = runBlocking { bridge.open() }
            println("USB LIVE tunnel: $tunnel")
            assertTrue(tunnel.startsWith("http://127.0.0.1:"), "unexpected tunnel url: $tunnel")
            runBlocking { exercise(client(tunnel), "USB LIVE") }
        } finally {
            // 把 forward 拆掉：通道是进程级的，留着会挡住下一次连接的端口。
            bridge.close()
        }
    }

    private fun client(endpoint: String): McpClient = McpClient(HttpClient(CIO)).also {
        it.setUrl(endpoint)
        if (!token.isNullOrBlank()) it.setAuth(token)
    }

    /** 真机链路：握手 → 设备信息 → 控件树 → 当前窗口 → 真的跑一段脚本并把控制台读回来。 */
    private suspend fun exercise(client: McpClient, tag: String) {
        val ms = client.ping()
        println("$tag ping ok in ${ms}ms")
        val info = client.deviceInfo()
        println("$tag device: ${info.label} android=${info.androidRelease} api=${info.androidApi}")
        val dump = client.uiDumpJson(maxNodes = 20, maxDepth = 6)
        println("$tag ui_dump window=${dump["window"]} nodesJsonChars=${dump["nodes"]?.toString()?.length ?: 0}")
        val win = client.currentWindow()
        println("$tag window: ${win.packageName}/${win.activityName}")

        // End-to-end: actually execute a script on the phone and read its console back.
        val run = client.runScript("toast('studio-live-ok'); log('STUDIO_LIVE_RESULT=42');", "a6studio-live")
        println("$tag script_run: ${run.take(200)}")
        println("$tag console has marker: ${client.consoleTail(30).contains("STUDIO_LIVE_RESULT")}")
    }
}
