package com.autojs6.studio.platform

import java.io.BufferedReader
import java.io.File
import java.io.IOException
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.channels.OverlappingFileLockException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.nio.file.attribute.PosixFilePermissions
import java.security.MessageDigest
import java.security.SecureRandom
import kotlin.concurrent.thread

/**
 * 桌面单实例。
 *
 * 两个窗口同时开着，会一起写 `~/.a6studio` 里的同一份项目和配置，后保存的盖掉先保存的。
 * 做法是：第一个实例在 `127.0.0.1` 绑定随机空闲端口并生成 256 位随机握手令牌，以 0600 权限
 * 写入 `~/.a6studio/instance.lock`；后来的实例读取该锁文件，携带同一令牌完成常量时间鉴权，
 * 把要打开的文件路径交给既有实例后自行退出。
 *
 * 既避免固定端口冲突，也阻止同机其他进程或低权限用户向单实例端口注入任意文件路径。
 *
 * 谁是第一个实例由 `instance.guard` 上的系统文件锁决定（见 [claim]）：端口文件有先后读写的空档，两个进程同时
 * 启动会都以为自己是第一个；文件锁没有空档，进程崩溃时系统也会自动释放。
 */
object SingleInstance {
    private const val HELLO_PREFIX = "a6studio-single-instance/2 "
    private val rng = SecureRandom()

    fun defaultLockFile(): File = File(
        File(System.getProperty("user.home"), ".a6studio"),
        "instance.lock"
    )

    sealed interface Claim {
        /** 本进程是唯一实例；[close] 释放锁并停止监听。 */
        class Primary internal constructor(private val inbox: Inbox, private val parts: List<AutoCloseable?>) :
            Claim, AutoCloseable {
            /** 界面就绪后接手请求；之前到达的会立刻补发。 */
            fun onOpenFiles(handler: (List<String>) -> Unit) = inbox.attach(handler)
            override fun close() = parts.forEach { part -> runCatching { part?.close() } }
        }

        /** 已把文件交给正在运行的实例，本进程应当退出。 */
        data object HandedOver : Claim

        /** 有实例占着锁却一直没有回应，本进程不能启动，否则两边会写同一份项目。 */
        data object Unresponsive : Claim
    }

    /** 监听先于界面启动，界面就绪前收到的请求先排队。 */
    internal class Inbox {
        private val waiting = mutableListOf<List<String>>()
        private var handler: ((List<String>) -> Unit)? = null

        @Synchronized
        fun deliver(files: List<String>) { handler?.invoke(files) ?: waiting.add(files) }

        @Synchronized
        fun attach(next: (List<String>) -> Unit) {
            handler = next
            waiting.forEach(next)
            waiting.clear()
        }
    }

    /**
     * 抢占唯一实例。没抢到就把 [args] 交给已有实例；对方可能刚拿到锁、还没写好端口文件，所以在
     * [handOverTimeoutMs] 内反复尝试。
     */
    fun claim(
        args: List<String>,
        lockFile: File = defaultLockFile(),
        handOverTimeoutMs: Long = 8_000
    ): Claim {
        val guard = acquireGuard(File(lockFile.absoluteFile.parentFile, "instance.guard"))
        if (guard != null) {
            val inbox = Inbox()
            return Claim.Primary(inbox, listOf(start(lockFile, inbox::deliver), guard))
        }
        val deadline = System.nanoTime() + handOverTimeoutMs * 1_000_000
        while (true) {
            if (!handOverToRunningInstance(args, lockFile)) return Claim.HandedOver
            if (System.nanoTime() >= deadline) return Claim.Unresponsive
            Thread.sleep(100)
        }
    }

    /** 返回 null 表示锁在别的实例手里。文件系统不支持加锁时放行：宁可失去保护，也不能让应用打不开。 */
    private fun acquireGuard(file: File): AutoCloseable? {
        file.parentFile?.mkdirs()
        val channel = try {
            FileChannel.open(file.toPath(), StandardOpenOption.CREATE, StandardOpenOption.WRITE)
        } catch (_: IOException) {
            return AutoCloseable { }
        }
        val lock = try {
            channel.tryLock()
        } catch (_: OverlappingFileLockException) {
            null
        } catch (_: IOException) {
            return channel
        }
        if (lock == null) channel.close()
        return lock?.let { channel }
    }

    private fun generateNonce(): String {
        val bytes = ByteArray(32)
        rng.nextBytes(bytes)
        return bytes.joinToString("") { "%02x".format(it) }
    }

    private fun writeLockFile(lockFile: File, port: Int, nonce: String) {
        val dir = lockFile.absoluteFile.parentFile ?: return
        dir.mkdirs()
        val payload = "$port\n$nonce\n".toByteArray(Charsets.UTF_8)
        val tmp = File(dir, "${lockFile.name}.${System.nanoTime()}.tmp")
        try {
            Files.deleteIfExists(tmp.toPath())
            try {
                val perms = PosixFilePermissions.fromString("rw-------")
                Files.newByteChannel(
                    tmp.toPath(),
                    setOf(StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE),
                    PosixFilePermissions.asFileAttribute(perms)
                ).use { it.write(ByteBuffer.wrap(payload)) }
            } catch (_: UnsupportedOperationException) {
                Files.write(tmp.toPath(), payload)
            }
            Files.move(
                tmp.toPath(),
                lockFile.toPath(),
                StandardCopyOption.REPLACE_EXISTING
            )
        } finally {
            runCatching { Files.deleteIfExists(tmp.toPath()) }
        }
    }

    private fun readLockFile(lockFile: File): Pair<Int, String>? {
        if (!lockFile.isFile) return null
        val lines = runCatching { lockFile.readLines(Charsets.UTF_8) }.getOrNull() ?: return null
        if (lines.size < 2) return null
        val port = lines[0].trim().toIntOrNull()?.takeIf { it in 1..65535 } ?: return null
        val nonce = lines[1].trim().takeIf { it.length >= 32 } ?: return null
        return port to nonce
    }

    private fun constantTimeEquals(a: String?, b: String): Boolean {
        if (a == null) return false
        return MessageDigest.isEqual(a.toByteArray(Charsets.UTF_8), b.toByteArray(Charsets.UTF_8))
    }

    /**
     * 在本实例里监听别的进程发来的「打开这些文件」请求。每个请求是一行一个路径，空行结束。
     * [onOpenFiles] 在监听线程上回调，调用方自己切到界面线程。
     */
    fun start(
        lockFile: File = defaultLockFile(),
        onOpenFiles: (List<String>) -> Unit
    ): AutoCloseable? {
        val server = try {
            ServerSocket(0, 4, InetAddress.getLoopbackAddress())
        } catch (_: IOException) {
            return null
        }
        val port = server.localPort
        val nonce = generateNonce()
        val expectedHello = HELLO_PREFIX + nonce
        try {
            writeLockFile(lockFile, port, nonce)
        } catch (_: Exception) {
            runCatching { server.close() }
            return null
        }
        thread(isDaemon = true, name = "a6studio-single-instance") {
            while (!server.isClosed) {
                val client = try { server.accept() } catch (_: IOException) { break }
                try {
                    client.soTimeout = 2_000
                    val reader = BufferedReader(InputStreamReader(client.getInputStream(), Charsets.UTF_8))
                    val hello = reader.readLine()
                    if (!constantTimeEquals(hello, expectedHello)) continue
                    val writer = client.getOutputStream()
                    writer.write((expectedHello + "\n").toByteArray(Charsets.UTF_8))
                    writer.flush()
                    val files = generateSequence { reader.readLine() }.takeWhile { it.isNotEmpty() }.toList()
                    onOpenFiles(files)
                } catch (_: IOException) {
                    // 对端中途断开：丢掉这次请求即可
                } finally {
                    runCatching { client.close() }
                }
            }
        }
        return AutoCloseable {
            runCatching { server.close() }
            // 只在锁文件仍属于本实例时删除，避免误删后来新启动实例的锁文件。
            val current = readLockFile(lockFile)
            if (current != null && current.first == port && constantTimeEquals(current.second, nonce)) {
                runCatching { lockFile.delete() }
            }
        }
    }

    /**
     * 已经有实例在监听，就把 [args] 交给它并返回 false（调用方应当退出）；应当由自己来当唯一实例时返回 true。
     * 没有锁文件、端口未回应、或握手令牌不匹配时都返回 true（宁可启动新实例也不卡死启动）。
     */
    fun handOverToRunningInstance(
        args: List<String>,
        lockFile: File = defaultLockFile()
    ): Boolean {
        val (port, nonce) = readLockFile(lockFile) ?: return true
        val expectedHello = HELLO_PREFIX + nonce
        val payload = args.filter { it.isNotBlank() }
        return try {
            Socket().use { socket ->
                socket.soTimeout = 2_000
                socket.connect(InetSocketAddress(InetAddress.getLoopbackAddress(), port), 2_000)
                val out = socket.getOutputStream()
                val input = BufferedReader(InputStreamReader(socket.getInputStream(), Charsets.UTF_8))
                out.write((expectedHello + "\n").toByteArray(Charsets.UTF_8))
                out.flush()
                if (!constantTimeEquals(input.readLine(), expectedHello)) return true
                val body = if (payload.isEmpty()) "" else payload.joinToString("\n", postfix = "\n")
                out.write((body + "\n").toByteArray(Charsets.UTF_8))
                out.flush()
                false
            }
        } catch (_: IOException) {
            true
        }
    }
}
