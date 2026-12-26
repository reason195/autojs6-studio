package com.autojs6.studio.platform

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.TimeUnit

private val WHITESPACE_RE = Regex("\\s+")

/**
 * adb 输出的设备序列号只会是字母数字和少量符号；收紧字符集，并且不许以 `-` 开头，
 * 拼进命令行后才不会被当成别的参数。
 */
private val SERIAL_RE = Regex("[A-Za-z0-9._][A-Za-z0-9._-]{3,63}")

private val DEVICE_STATES = setOf("device", "offline", "unauthorized")

/**
 * 桌面端通过 USB 连接手机上的 AutoJs6 MCP Server：
 *
 * ```
 * adb -s <序列号> forward tcp:<本机端口> tcp:9637
 * ```
 *
 * 之后的 `http://127.0.0.1:<本机端口>/mcp` 就是手机上的服务：不依赖 Wi-Fi，手机上也无须打开
 * 「允许局域网连接」。本机端口固定从 9637 起试——地址稳定，上次记住的令牌下次还能直接用。
 *
 * 进程调用收口在 [runner]（默认真的执行 adb）；测试换成假实现就能覆盖设备选择与端口回退。
 */
class AdbUsbBridge(
    private val env: Map<String, String> = System.getenv(),
    private val runner: (List<String>) -> String = ::exec,
    private val windows: Boolean = System.getProperty("os.name").orEmpty().contains("win", ignoreCase = true),
    private val remotePort: Int = 9637,
    private val localPorts: IntRange = IntRange(9637, 9646)
) : UsbBridge {

    private var adb: File? = null
    private var active: Pair<String, Int>? = null

    override suspend fun open(): String = withContext(Dispatchers.IO) { openBlocking() }

    @Synchronized
    private fun openBlocking(): String {
        val adb = this.adb ?: locateAdb()?.also { this.adb = it }
            ?: throw IllegalStateException(
                "没找到 adb：请安装 Android platform-tools，或把 ANDROID_HOME 指向 Android SDK"
            )
        val serial = pickDevice(adb)
        // 已经挂着转发规则的本机端口要避让：对它再 forward，adb 不报错，而是悄悄顶掉别人的规则，
        // 关闭时再一并删掉——别的软件（比如 IDE 自己配的 AutoJs6 MCP 连接）就断了。
        val forwarded = runCatching { runner(listOf(adb.path, "forward", "--list")) }.getOrNull().orEmpty()
            .lines().mapNotNull { it.trim().split(WHITESPACE_RE).getOrNull(1) }
            .mapNotNull { if (it.startsWith("tcp:")) it.removePrefix("tcp:").toIntOrNull() else null }
            .toSet()
        for (port in localPorts) {
            if (port in forwarded) continue
            // 本机端口被别的程序占着时 adb 会报错退出；换下一个端口，别让一次偶发占用挡住连接。
            val out = runCatching { runner(listOf(adb.path, "-s", serial, "forward", "tcp:$port", "tcp:$remotePort")) }
                .getOrNull()
            if (out?.trim() == "$port") {
                active = serial to port
                return "http://127.0.0.1:$port/mcp"
            }
        }
        throw IllegalStateException("本机 ${localPorts.first}–${localPorts.last} 端口都用不了，无法建立 USB 通道")
    }

    override fun close() {
        val adb = adb ?: return
        val (serial, port) = active ?: return
        active = null
        runCatching { runner(listOf(adb.path, "-s", serial, "forward", "--remove", "tcp:$port")) }
    }

    /** 依次找：SDK 环境变量 → 各平台默认 SDK 目录 → PATH。 */
    internal fun locateAdb(): File? {
        val exe = if (windows) "adb.exe" else "adb"
        val roots = listOfNotNull(env["ANDROID_HOME"], env["ANDROID_SDK_ROOT"])
        val candidates = buildList {
            roots.forEach { add(File(it, "platform-tools/$exe")) }
            env["LOCALAPPDATA"]?.let { add(File(it, "Android${File.separator}Sdk${File.separator}platform-tools${File.separator}$exe")) }
            env["HOME"]?.let { add(File(it, "Library/Android/sdk/platform-tools/$exe")) }
            env["PATH"].orEmpty().split(File.pathSeparator).forEach { dir ->
                if (dir.isNotBlank()) add(File(dir, exe))
            }
        }
        return candidates.firstOrNull { it.isFile }
    }

    private fun pickDevice(adb: File): String {
        val rows = runner(listOf(adb.path, "devices", "-l")).lines().mapNotNull { line ->
            val tokens = line.trim().split(WHITESPACE_RE)
            val serial = tokens.getOrNull(0) ?: return@mapNotNull null
            val state = tokens.getOrNull(1) ?: return@mapNotNull null
            if (state !in DEVICE_STATES) return@mapNotNull null
            serial to state
        }
        val ready = rows.firstOrNull { it.second == "device" } ?: throw IllegalStateException(
            when (rows.firstOrNull()?.second) {
                "unauthorized" -> "手机还没允许这台电脑调试：解锁手机，在「允许 USB 调试」弹窗里点允许"
                "offline" -> "USB 设备离线：拔掉数据线重新插一次"
                else -> "没检测到 USB 设备：打开手机的「USB 调试」，用数据线连接电脑"
            }
        )
        require(SERIAL_RE.matches(ready.first)) { "设备序列号格式异常，已拒绝执行：${ready.first}" }
        return ready.first
    }
}

/** 真正执行 adb：合并 stderr，8 秒没结束就强杀，adb 卡住时不能把连接流程一起挂住。 */
private fun exec(cmd: List<String>): String {
    val proc = ProcessBuilder(cmd).redirectErrorStream(true).start()
    try {
        // 先把输出读完再等待退出，避免输出把管道写满后双方互相等。
        val output = proc.inputStream.bufferedReader().readText()
        if (!proc.waitFor(8, TimeUnit.SECONDS)) {
            proc.destroyForcibly()
            throw IllegalStateException("adb 没有响应，请确认 adb 能正常工作")
        }
        if (proc.exitValue() != 0) {
            throw IllegalStateException("adb 执行失败：${output.trim().take(200).ifBlank { "退出码 ${proc.exitValue()}" }}")
        }
        return output
    } finally {
        proc.inputStream.close()
    }
}
