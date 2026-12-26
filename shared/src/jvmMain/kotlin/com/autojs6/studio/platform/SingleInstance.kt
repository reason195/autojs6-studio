package com.autojs6.studio.platform

import java.io.BufferedReader
import java.io.IOException
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import kotlin.concurrent.thread

/**
 * 桌面单实例。
 *
 * 两个窗口同时开着，会一起写 `~/.a6studio` 里的同一份项目和配置，后保存的盖掉先保存的。
 * 做法是：第一个实例在本机回环的固定端口上监听；后来的实例连上它，把命令行参数（要打开的文件）
 * 交给它，自己直接退出。先前的实例收到后把自己拉到前台并打开那些文件。
 *
 * 端口被别的程序占着时（握手对不上暗号或超时）**不拦截**：宁可多开一个窗口，也不能让应用打不开。
 * 只监听 127.0.0.1，别的机器连不进来。
 */
object SingleInstance {
    /** 回环端口。与其他常见服务都不冲突即可；被占用时自动退化为允许多开。 */
    const val PORT = 47613
    private const val HELLO = "a6studio-single-instance/1"

    /**
     * 在本实例里监听别的进程发来的「打开这些文件」请求。每个请求是一行一个路径，空行结束。
     * [onOpenFiles] 在监听线程上回调，调用方自己切到界面线程。端口被占时返回 null。
     */
    fun start(onOpenFiles: (List<String>) -> Unit): AutoCloseable? {
        val server = try {
            ServerSocket(PORT, 1, InetAddress.getLoopbackAddress())
        } catch (e: IOException) {
            return null
        }
        thread(isDaemon = true, name = "a6studio-single-instance") {
            while (!server.isClosed) {
                val client = try { server.accept() } catch (e: IOException) { break }
                try {
                    client.soTimeout = 2_000
                    val reader = BufferedReader(InputStreamReader(client.getInputStream(), Charsets.UTF_8))
                    if (reader.readLine() != HELLO) continue
                    val writer = client.getOutputStream()
                    writer.write((HELLO + "\n").toByteArray(Charsets.UTF_8))
                    writer.flush()
                    val files = generateSequence { reader.readLine() }.takeWhile { it.isNotEmpty() }.toList()
                    onOpenFiles(files)
                } catch (e: IOException) {
                    // 对端中途断开：丢掉这次请求即可
                } finally {
                    runCatching { client.close() }
                }
            }
        }
        return AutoCloseable { runCatching { server.close() } }
    }

    /**
     * 已经有实例在监听，就把 [args] 交给它并返回 false（调用方应当退出）；应当由自己来当唯一实例时返回 true。
     * 没有实例、端口被别的程序占着、或者对方没回应，都返回 true。
     */
    fun handOverToRunningInstance(args: List<String>): Boolean {
        val payload = args.filter { it.isNotBlank() }
        return try {
            Socket().use { socket ->
                socket.soTimeout = 2_000
                socket.connect(InetSocketAddress(InetAddress.getLoopbackAddress(), PORT), 2_000)
                val out = socket.getOutputStream()
                val input = BufferedReader(InputStreamReader(socket.getInputStream(), Charsets.UTF_8))
                out.write((HELLO + "\n").toByteArray(Charsets.UTF_8))
                out.flush()
                if (input.readLine() != HELLO) return true // 端口被别的程序占着，不是我们的实例
                val body = if (payload.isEmpty()) "" else payload.joinToString("\n", postfix = "\n")
                out.write((body + "\n").toByteArray(Charsets.UTF_8))
                out.flush()
                false
            }
        } catch (e: IOException) {
            true
        }
    }
}
