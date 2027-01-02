package com.autojs6.studio

import com.autojs6.studio.platform.SingleInstance
import com.autojs6.studio.security.DesktopSecretCipher
import java.io.File
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 桌面单实例端口鉴权与本机凭据静态加密回归测试。 */
class SecurityHardeningTest {

    @Test
    fun singleInstanceHandoverRequiresMatchingNonceAndCleansLockFile() {
        val dir = Files.createTempDirectory("a6studio-single-inst").toFile()
        val lockFile = File(dir, "instance.lock")
        val received = mutableListOf<List<String>>()
        val latch = CountDownLatch(1)

        val handle = SingleInstance.start(
            lockFile = lockFile,
            onOpenFiles = { files ->
                received += files
                latch.countDown()
            }
        )
        assertNotNull(handle, "单实例监听应成功绑定随机回环端口")
        try {
            assertTrue(lockFile.isFile, "锁文件应已创建")
            val lockLines = lockFile.readLines()
            val port = lockLines[0].toInt()
            val nonce = lockLines[1]
            assertTrue(port in 1..65535)
            assertTrue(nonce.length >= 64)

            // 1. 伪造错误握手令牌的本地连接必须被拒绝，不得触发 onOpenFiles
            Socket().use { s ->
                s.soTimeout = 1_500
                s.connect(InetSocketAddress(InetAddress.getLoopbackAddress(), port), 1_500)
                s.getOutputStream().write("a6studio-single-instance/2 wrong-nonce\n/etc/passwd\n\n".toByteArray())
                s.getOutputStream().flush()
                assertEquals(-1, s.getInputStream().read(), "错误令牌连接应被服务端关闭")
            }
            assertTrue(received.isEmpty(), "未通过鉴权的请求不得触发打开文件")

            // 2. 读取同一锁文件的合法二次启动实例可顺利移交参数并返回 false（退出）
            val shouldStartSelf = SingleInstance.handOverToRunningInstance(
                listOf("demo.a6proj.json", "sample.js"),
                lockFile = lockFile
            )
            assertFalse(shouldStartSelf, "已有合法实例运行时应移交参数并退出")
            assertTrue(latch.await(3, TimeUnit.SECONDS), "主实例应在超时内收到文件列表")
            assertEquals(listOf(listOf("demo.a6proj.json", "sample.js")), received)
        } finally {
            handle.close()
        }
        assertFalse(lockFile.exists(), "主实例退出时应清理自己的锁文件")
        dir.deleteRecursively()
    }

    @Test
    fun desktopSecretCipherRoundTripsDetectsTamperingAndReadsLegacyPlaintext() {
        val dir = Files.createTempDirectory("a6studio-secret-cipher").toFile()
        try {
            val plaintext = """{"http://127.0.0.1:9637/mcp":"fake-token-123"}"""
            val enc1 = assertNotNull(DesktopSecretCipher.encrypt(dir, plaintext))
            val enc2 = assertNotNull(DesktopSecretCipher.encrypt(dir, plaintext))
            assertTrue(DesktopSecretCipher.isEncrypted(enc1))
            assertNotEquals(enc1, enc2, "每次加密应使用随机 IV，密文不可重复")
            assertFalse(enc1.contains("fake-token-123"), "密文中不得出现明文令牌")

            assertEquals(plaintext, DesktopSecretCipher.decrypt(dir, enc1))
            assertEquals(plaintext, DesktopSecretCipher.decrypt(dir, enc2))

            // 篡改密文末尾字节应触发 AES-GCM 认证标签校验失败并返回 null
            val tampered = enc1.dropLast(2) + if (enc1.endsWith("AA")) "BB" else "AA"
            assertNull(DesktopSecretCipher.decrypt(dir, tampered), "被篡改的密文必须拒绝解密")

            // 旧版明文 JSON 透传读取，保障升级零迁移
            assertEquals(plaintext, DesktopSecretCipher.decrypt(dir, plaintext))
        } finally {
            dir.deleteRecursively()
        }
    }
}
