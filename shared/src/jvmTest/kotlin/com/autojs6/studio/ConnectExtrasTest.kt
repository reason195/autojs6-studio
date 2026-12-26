package com.autojs6.studio

import com.autojs6.studio.bridge.BridgeException
import com.autojs6.studio.model.MemoryProjectStorage
import com.autojs6.studio.platform.AdbUsbBridge
import com.autojs6.studio.platform.Platform
import com.autojs6.studio.platform.UsbBridge
import com.autojs6.studio.ui.DebouncedPersist
import com.autojs6.studio.ui.LOOPBACK_AUTOJS6_URL
import com.autojs6.studio.ui.StudioState
import com.autojs6.studio.ui.connectLoopbackAutoJs6
import com.autojs6.studio.ui.connectViaUsb
import com.autojs6.studio.ui.describeBridgeFailure
import com.autojs6.studio.ui.flushConfigPersist
import com.autojs6.studio.ui.noteConnectionLost
import com.autojs6.studio.ui.noteConnectionRestored
import com.autojs6.studio.ui.shortConnectionReason
import com.autojs6.studio.ui.updateBridgeToken
import com.autojs6.studio.ui.updateBridgeUrl
import io.ktor.client.engine.cio.CIO
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 连接相关的易用性改动：USB 直连、同机回环、断线说明、输入防抖。 */
class ConnectExtrasTest {

    // ---------- adb：设备选择与端口回退 ----------

    /** 记录每次 adb 调用；`busyPorts` 模拟被别的程序占用的本机端口，`existingForwards` 模拟已有的转发规则。 */
    private class FakeAdb(
        var devicesOutput: String,
        private val busyPorts: Set<Int> = emptySet(),
        private val existingForwards: Set<Int> = emptySet()
    ) {
        val calls = mutableListOf<List<String>>()
        val runner: (List<String>) -> String = { cmd ->
            calls += cmd
            when {
                cmd.contains("devices") -> devicesOutput
                cmd.contains("forward") && cmd.contains("--list") ->
                    existingForwards.joinToString("\n") { "SERIAL9 tcp:$it tcp:9637" }
                cmd.contains("forward") && cmd.contains("--remove") -> ""
                cmd.contains("forward") -> {
                    val local = cmd.first { it.startsWith("tcp:") }.removePrefix("tcp:").toInt()
                    if (local in busyPorts) "cannot bind listener: 127.0.0.1:$local 地址已被占用" else "$local"
                }
                else -> ""
            }
        }
    }

    /** 假的 SDK 目录：里面只有一个空的 adb 文件，让「找 adb」这步通过；真正的调用都走 FakeAdb。 */
    private val fakeSdk: Map<String, String> by lazy {
        val sdk = Files.createTempDirectory("a6-fake-sdk").toFile()
        val tools = java.io.File(sdk, "platform-tools").apply { mkdirs() }
        java.io.File(tools, "adb").writeText("")
        mapOf("ANDROID_HOME" to sdk.path, "PATH" to "")
    }

    private fun bridge(adb: FakeAdb, env: Map<String, String> = fakeSdk) =
        AdbUsbBridge(env = env, runner = adb.runner, windows = false)

    @Test
    fun `usb bridge picks the ready device and forwards on the first port`() = runBlocking {
        val adb = FakeAdb(
            "List of devices attached\n" +
                "A6STUDIO00001          device product:meizu_17Pro_N_CN model:meizu_17_Pro device:meizu17Pro transport_id:4\n" +
                "emulator-5554         offline\n"
        )
        assertEquals("http://127.0.0.1:9637/mcp", bridge(adb).open())
        val forward = adb.calls.single { it.contains("forward") && !it.contains("--list") }
        assertEquals(listOf("forward", "tcp:9637", "tcp:9637"), forward.takeLast(3))
        assertEquals("A6STUDIO00001", forward[forward.indexOf("-s") + 1], "离线的模拟器不能被选中")
    }

    @Test
    fun `usb bridge leaves a port alone when another program already forwards it`() = runBlocking {
        // 对已有规则的端口再 forward，adb 不报错而是直接顶掉，所以必须自己查 --list 再避让。
        val adb = FakeAdb("List of devices attached\nSERIAL1\tdevice\n", existingForwards = setOf(9637))
        assertEquals("http://127.0.0.1:9638/mcp", bridge(adb).open())
        assertEquals(
            listOf("-s", "SERIAL1", "forward", "tcp:9638", "tcp:9637"),
            adb.calls.single { it.contains("forward") && !it.contains("--list") }.drop(1)
        )
    }

    @Test
    fun `usb bridge falls back to the next local port when one is busy`() = runBlocking {
        val adb = FakeAdb("List of devices attached\nSERIAL1\tdevice\n", busyPorts = setOf(9637, 9638))
        assertEquals("http://127.0.0.1:9639/mcp", bridge(adb).open())
    }

    @Test
    fun `usb bridge explains why it could not connect instead of failing silently`() = runBlocking {
        val unauthorized = FakeAdb("List of devices attached\nSERIAL1\tunauthorized\n")
        val message = runCatching { bridge(unauthorized).open() }.exceptionOrNull()?.message.orEmpty()
        assertTrue(message.contains("允许 USB 调试"), message)

        val none = FakeAdb("List of devices attached\n\n")
        val empty = runCatching { bridge(none).open() }.exceptionOrNull()?.message.orEmpty()
        assertTrue(empty.contains("没检测到 USB 设备"), empty)

        // adb 自己没装：提示里要说清去装什么，而不是一句「执行失败」
        val missing = runCatching { bridge(FakeAdb(""), env = emptyMap()).open() }.exceptionOrNull()?.message.orEmpty()
        assertTrue(missing.contains("没找到 adb"), missing)
    }

    @Test
    fun `usb bridge refuses a serial that could be mistaken for another argument`() = runBlocking {
        val odd = FakeAdb("List of devices attached\n--evil-flag\tdevice\n")
        val error = runCatching { bridge(odd).open() }.exceptionOrNull()
        assertTrue(error is IllegalArgumentException, "expected a rejection, got $error")
    }

    @Test
    fun `usb bridge removes its forward on close and ignores a second close`() = runBlocking {
        val adb = FakeAdb("List of devices attached\nSERIAL1\tdevice\n")
        val usb = bridge(adb)
        usb.close()
        assertTrue(adb.calls.isEmpty(), "没建立过通道时 close 不该去调用 adb")

        usb.open()
        usb.close()
        usb.close()
        val removals = adb.calls.filter { it.contains("--remove") }
        assertEquals(1, removals.size)
        assertEquals(listOf("forward", "--remove", "tcp:9637"), removals.single().takeLast(3))
    }

    @Test
    fun `adb is looked up under ANDROID_HOME before falling back to PATH`() {
        val sdk = Files.createTempDirectory("a6-sdk").toFile()
        val tools = java.io.File(sdk, "platform-tools").apply { mkdirs() }
        java.io.File(tools, "adb").writeText("#!/bin/sh\n")
        val usb = AdbUsbBridge(env = mapOf("ANDROID_HOME" to sdk.path, "PATH" to ""), runner = { "" }, windows = false)
        assertEquals(java.io.File(tools, "adb").path, usb.locateAdb()?.path)

        val none = AdbUsbBridge(env = mapOf("PATH" to ""), runner = { "" }, windows = false)
        assertNull(none.locateAdb())
    }

    // ---------- 输入防抖 ----------

    @Test
    fun `debounced persist writes once after a pause and flush writes immediately`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        var writes = 0
        val persist = DebouncedPersist(scope, delayMs = 80) { writes++ }
        try {
            repeat(5) { persist.schedule(); delay(20) }
            assertEquals(0, writes, "还在连续输入时不应写盘")
            delay(200)
            assertEquals(1, writes, "停手后只写一次")

            persist.schedule()
            persist.flush()
            persist.flush()
            assertEquals(2, writes, "flush 立即写一次，重复 flush 不多写")
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `typing an address or token does not hit the disk until something flushes`() {
        val platform = MemPlatform()
        val state = StudioState(platform, MemoryProjectStorage(), CIO)
        try {
            state.init()
            platform.files.clear()

            state.updateBridgeUrl("http://192.0.2.9:9637/mcp")
            state.updateBridgeToken("tok-typed-001")
            assertNull(platform.files[StudioState.BRIDGE_CONFIG_PATH], "按键时不应立刻写配置")
            assertNull(platform.files["a6studio.tokens.v1"], "按键时不应立刻写令牌")

            state.flushConfigPersist()
            assertTrue(platform.files[StudioState.BRIDGE_CONFIG_PATH].orEmpty().contains("192.0.2.9"))
            assertTrue(platform.files["a6studio.tokens.v1"].orEmpty().contains("tok-typed-001"))
        } finally {
            state.dispose()
        }
    }

    // ---------- 同机回环 ----------

    @Test
    fun `connecting to AutoJs6 on the same phone fills the loopback address and keeps it as a saved device`() {
        val platform = MemPlatform()
        val state = StudioState(platform, MemoryProjectStorage(), CIO)
        try {
            state.init()
            state.connectLoopbackAutoJs6()

            assertEquals(LOOPBACK_AUTOJS6_URL, state.bridgeUrl)
            assertTrue(state.repo.current.bridge.devices.any { it.url == LOOPBACK_AUTOJS6_URL })
            assertTrue(platform.files[StudioState.BRIDGE_CONFIG_PATH].orEmpty().contains("127.0.0.1:9637"), "连接前应已落盘")
            // 再点一次不应重复保存同一台设备
            state.connectLoopbackAutoJs6()
            assertEquals(1, state.repo.current.bridge.devices.count { it.url == LOOPBACK_AUTOJS6_URL })
        } finally {
            state.dispose()
        }
    }

    @Test
    fun `usb connect applies the tunnel address and explains failures`() {
        fun pumpUntil(condition: () -> Boolean) {
            val deadline = System.currentTimeMillis() + 5_000
            while (!condition() && System.currentTimeMillis() < deadline) {
                javax.swing.SwingUtilities.invokeAndWait { }
                Thread.sleep(20)
            }
        }

        val failing = object : UsbBridge {
            override suspend fun open(): String = throw IllegalStateException("没检测到 USB 设备")
            override fun close() = Unit
        }
        val failed = StudioState(MemPlatform(failing), MemoryProjectStorage(), CIO)
        try {
            failed.init()
            failed.connectViaUsb()
            pumpUntil { !failed.usbBusy }
            assertFalse(failed.usbBusy)
            assertTrue(failed.usbNote.contains("没检测到 USB 设备"), failed.usbNote)
        } finally {
            failed.dispose()
        }

        val working = object : UsbBridge {
            override suspend fun open(): String = "http://127.0.0.1:9638/mcp"
            override fun close() = Unit
        }
        val platform = MemPlatform(working)
        val state = StudioState(platform, MemoryProjectStorage(), CIO)
        try {
            state.init()
            platform.files.clear()
            state.connectViaUsb()
            pumpUntil { !state.usbBusy }
            assertEquals("http://127.0.0.1:9638/mcp", state.bridgeUrl)
            assertEquals("http://127.0.0.1:9638/mcp", state.usbTunnelUrl)
            assertTrue(state.usbNote.contains("USB 通道已建立"))
            assertTrue(platform.files[StudioState.BRIDGE_CONFIG_PATH].orEmpty().contains("127.0.0.1:9638"), "连接前应已落盘")
        } finally {
            state.dispose()
        }
    }

    // ---------- 断线说明与提示语 ----------

    @Test
    fun `connection hints match how the device is actually reached`() {
        val lan = StudioState(MemPlatform(), MemoryProjectStorage(), CIO)
        val local = StudioState(MemPlatform(), MemoryProjectStorage(), CIO)
        try {
            lan.updateBridgeUrl("http://192.0.2.10:9637/mcp")
            val lanHint = lan.describeBridgeFailure(BridgeException("x", "TIMEOUT"))
            assertTrue(lanHint.contains("允许局域网连接"), "跨设备连接要提醒打开局域网开关")
            assertFalse(lanHint.contains("手机与电脑同一 Wi-Fi"), "Studio 也可能装在手机上，不要写死「电脑」")

            local.updateBridgeUrl(LOOPBACK_AUTOJS6_URL)
            assertFalse(local.describeBridgeFailure(BridgeException("x", "TIMEOUT")).contains("允许局域网连接"))

            local.usbTunnelUrl = "http://127.0.0.1:9637/mcp"
            assertTrue(local.describeBridgeFailure(BridgeException("x", "TIMEOUT")).contains("USB 通道"), "USB 下要指向手机上的 MCP 开关")
            // 令牌问题与通道无关，仍走原来的说法
            assertFalse(local.describeBridgeFailure(BridgeException("x", "UNAUTHORIZED")).contains("USB"))
        } finally {
            lan.dispose()
            local.dispose()
        }
    }

    @Test
    fun `heartbeat failure explains the red dot once and recovery clears it`() {
        val state = StudioState(MemPlatform(), MemoryProjectStorage(), CIO)
        try {
            state.deviceStatusText = "真机：meizu 17 Pro"
            state.noteConnectionLost("ok", BridgeException("x", "TIMEOUT"))
            assertEquals("真机连接中断：手机不应答", state.deviceStatusText)
            val logSize = state.deviceLog.size
            assertTrue(logSize > 0, "断线原因要写进日志")

            state.noteConnectionLost("err", BridgeException("x", "TIMEOUT"))
            assertEquals(logSize, state.deviceLog.size, "之后每一轮心跳不应重复刷同一条")

            state.noteConnectionRestored("err")
            assertTrue(state.deviceStatusText.startsWith("真机：") && !state.deviceStatusText.contains("中断"))
        } finally {
            state.dispose()
        }
    }

    @Test
    fun `short connection reasons cover the common failure codes`() {
        assertEquals("手机不应答", shortConnectionReason(BridgeException("x", "TIMEOUT")))
        assertEquals("网络连不上", shortConnectionReason(BridgeException("x", "NETWORK")))
        assertEquals("令牌被拒", shortConnectionReason(BridgeException("x", "UNAUTHORIZED")))
        assertEquals("连接断开", shortConnectionReason(IllegalStateException()))
        assertEquals("boom", shortConnectionReason(IllegalStateException("boom")))
    }

    /** 测试用平台：带内存文件表，可指定 USB 通道。 */
    private class MemPlatform(override val usbBridge: UsbBridge? = null) : Platform {
        val files = mutableMapOf<String, String>()
        override val name = "desktop"
        override val supportsFileDialogs = false
        override fun readTextFile(path: String): String? = files[path]
        override fun writeTextFile(path: String, content: String): Boolean { files[path] = content; return true }
        override suspend fun saveTextAs(suggestedName: String, content: String, mimeType: String): String? {
            files[suggestedName] = content; return suggestedName
        }
        override suspend fun openTextFile(extensions: List<String>): Pair<String, String>? =
            files.entries.firstOrNull()?.let { it.key to it.value }
        override fun copyToClipboard(text: String) { }
        override fun setWindowTitle(title: String) { }
    }
}
