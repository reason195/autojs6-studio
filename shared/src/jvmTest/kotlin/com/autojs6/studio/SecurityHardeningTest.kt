package com.autojs6.studio

import com.autojs6.studio.model.MemoryProjectStorage
import com.autojs6.studio.platform.HeadlessPlatform
import com.autojs6.studio.platform.Platform
import com.autojs6.studio.platform.SecretRead
import com.autojs6.studio.platform.SecretStore
import com.autojs6.studio.platform.SecretWrite
import com.autojs6.studio.platform.SingleInstance
import com.autojs6.studio.security.DesktopSecretCipher
import com.autojs6.studio.security.EncryptedSecretStore
import com.autojs6.studio.security.KeyVault
import com.autojs6.studio.security.SecretCipher
import com.autojs6.studio.ui.StudioState
import com.autojs6.studio.ui.changeRememberToken
import com.autojs6.studio.ui.persistTokens
import io.ktor.client.engine.cio.CIO
import java.io.File
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.StandardOpenOption
import java.util.Base64
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 安全加固回归测试：桌面单实例文件锁与鉴权、系统密钥封装、解密失败防覆盖与降级告警。 */
class SecurityHardeningTest {

    @Test
    fun singleInstanceRejectsWrongNonceAndAcceptsAuthorizedHandover() {
        val dir = Files.createTempDirectory("a6studio-single-instance").toFile()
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

            Socket().use { s ->
                s.connect(InetSocketAddress(InetAddress.getLoopbackAddress(), port), 1_500)
                s.soTimeout = 1_500
                s.getOutputStream().write("a6studio-single-instance/2 wrong-nonce\n/etc/passwd\n\n".toByteArray())
                s.getOutputStream().flush()
                assertEquals(-1, s.getInputStream().read(), "错误令牌连接应被服务端关闭")
            }
            assertTrue(received.isEmpty(), "未通过鉴权的请求不得触发打开文件")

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
    fun singleInstanceClaimUsesFileLockBuffersEarlyFilesAndDetectsUnresponsiveHolder() {
        val dir = Files.createTempDirectory("a6studio-claim").toFile()
        val lockFile = File(dir, "instance.lock")
        try {
            val primary = assertIs<SingleInstance.Claim.Primary>(
                SingleInstance.claim(emptyList(), lockFile = lockFile, handOverTimeoutMs = 1_500)
            )
            try {
                // 界面尚未调用 onOpenFiles 前，第二个进程就已交来文件：Inbox 必须暂存并在绑定后补发
                val second = SingleInstance.claim(listOf("early.js"), lockFile = lockFile, handOverTimeoutMs = 2_000)
                assertIs<SingleInstance.Claim.HandedOver>(second)

                val delivered = mutableListOf<List<String>>()
                val latch = CountDownLatch(1)
                primary.onOpenFiles { files ->
                    delivered += files
                    latch.countDown()
                }
                assertTrue(latch.await(2, TimeUnit.SECONDS), "早到的文件请求应在绑定监听后立刻补发")
                assertEquals(listOf(listOf("early.js")), delivered)
            } finally {
                primary.close()
            }

            // 模拟占着文件锁但无端口监听的僵死进程：claim 必须返回 Unresponsive 而不能并行起双实例
            val guardFile = File(dir, "instance.guard")
            FileChannel.open(guardFile.toPath(), StandardOpenOption.CREATE, StandardOpenOption.WRITE).use { ch ->
                val lock = assertNotNull(ch.tryLock())
                try {
                    val third = SingleInstance.claim(emptyList(), lockFile = lockFile, handOverTimeoutMs = 250)
                    assertIs<SingleInstance.Claim.Unresponsive>(third)
                } finally {
                    lock.release()
                }
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun desktopSecretCipherRoundTripsSealsKeyWithVaultUpgradesLegacyKeyAndRefusesRegenOnCorruptKey() {
        val dir = Files.createTempDirectory("a6studio-secret-cipher").toFile()
        val fakeVault = object : KeyVault {
            override val scheme = "TESTVAULT"
            override fun seal(key: ByteArray): String = Base64.getEncoder().encodeToString(key.reversedArray())
            override fun open(sealed: String): ByteArray? =
                runCatching { Base64.getDecoder().decode(sealed).reversedArray() }.getOrNull()
        }
        try {
            val cipher = DesktopSecretCipher(dir, vault = fakeVault)
            val plaintext = """{"http://127.0.0.1:9637/mcp":"fake-token-123"}"""
            val enc1 = assertNotNull(cipher.encrypt(plaintext))
            val enc2 = assertNotNull(cipher.encrypt(plaintext))
            assertTrue(cipher.isEncrypted(enc1))
            assertNotEquals(enc1, enc2, "每次加密应使用随机 IV，密文不可重复")
            assertFalse(enc1.contains("fake-token-123"), "密文中不得出现明文令牌")

            val keyFile = File(dir, "a6studio.key.v1")
            assertTrue(keyFile.readText().trim().startsWith("TESTVAULT:v1:"), "新密钥应经 KeyVault 封装落盘")

            // 重新实例化 cipher 验证从磁盘重新解封读取
            val reloaded = DesktopSecretCipher(dir, vault = fakeVault)
            assertEquals(plaintext, reloaded.decrypt(enc1))
            assertEquals(plaintext, reloaded.decrypt(enc2))

            // 篡改密文末尾字节应触发 AES-GCM 认证标签校验失败并返回 null
            val tampered = enc1.dropLast(2) + if (enc1.endsWith("AA")) "BB" else "AA"
            assertNull(reloaded.decrypt(tampered), "被篡改的密文必须拒绝解密")

            // 旧版明文 JSON 透传读取
            assertEquals(plaintext, reloaded.decrypt(plaintext))

            // 模拟旧版明文 Base64 密钥自动升级到 KeyVault（且仍可解密旧密文）
            val rawKey = fakeVault.open(keyFile.readText().trim().removePrefix("TESTVAULT:v1:"))!!
            keyFile.writeText(Base64.getEncoder().encodeToString(rawKey))
            val upgrader = DesktopSecretCipher(dir, vault = fakeVault)
            assertEquals(plaintext, upgrader.decrypt(enc1))
            assertTrue(keyFile.readText().trim().startsWith("TESTVAULT:v1:"), "旧版裸密钥读取后应自动升级为 KeyVault 封装")

            // 当磁盘已有加密令牌文件且密钥文件损坏时，绝不能新建密钥覆盖原密钥文件
            File(dir, "a6studio.tokens.v1").writeText(enc1)
            keyFile.writeText("TESTVAULT:v1:!!!corrupted!!!")
            val broken = DesktopSecretCipher(dir, vault = fakeVault)
            assertNull(broken.decrypt(enc1), "损坏密钥下应返回 null")
            assertNull(broken.encrypt("""{"k":"v"}"""), "存在加密令牌文件且密钥损坏时不得重建密钥")
            assertEquals("TESTVAULT:v1:!!!corrupted!!!", keyFile.readText(), "不得覆盖已损坏的密钥文件")

            // 在 Windows 上顺手真跑一次系统 DPAPI 封装/解封闭环
            if (System.getProperty("os.name").orEmpty().startsWith("Windows", ignoreCase = true)) {
                val winDir = Files.createTempDirectory("a6studio-dpapi").toFile()
                try {
                    val winCipher = DesktopSecretCipher(winDir)
                    val winEnc = assertNotNull(winCipher.encrypt(plaintext))
                    assertTrue(File(winDir, "a6studio.key.v1").readText().trim().startsWith("DPAPI:v1:"))
                    assertEquals(plaintext, DesktopSecretCipher(winDir).decrypt(winEnc))
                } finally {
                    winDir.deleteRecursively()
                }
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun unreadableSecretLocksFilePreventsOverwriteOnInitAndShowsNoticeUntilExplicitClear() {
        val rawFiles = mutableMapOf("a6studio.tokens.v1" to "A6ENC:v1:broken:ciphertext")
        var decryptable = false
        var encryptable = true
        val cipher = object : SecretCipher {
            override fun isEncrypted(raw: String) = raw.startsWith("A6ENC:v1:")
            override fun encrypt(plaintext: String): String? = if (encryptable) "A6ENC:v1:ok:$plaintext" else null
            override fun decrypt(raw: String): String? =
                if (decryptable && raw.startsWith("A6ENC:v1:ok:")) raw.removePrefix("A6ENC:v1:ok:") else null
        }
        val store = EncryptedSecretStore(
            cipher = cipher,
            readRaw = { path -> rawFiles[path] },
            writeRaw = { path, content -> rawFiles[path] = content }
        )
        val platform = object : Platform by HeadlessPlatform {
            override val secretStore: SecretStore = store
            override fun readTextFile(path: String): String? =
                if (path.startsWith("a6studio.tokens")) (store.read(path) as? SecretRead.Ok)?.text else rawFiles[path]
            override fun writeTextFile(path: String, content: String): Boolean {
                if (path.startsWith("a6studio.tokens")) return store.write(path, content) != SecretWrite.FAILED
                rawFiles[path] = content
                return true
            }
        }

        val state = StudioState(platform, MemoryProjectStorage(), CIO)
        try {
            state.init()
            // 启动流程会调用 persistTokens()，但原密文绝对不能被覆盖！
            assertEquals("A6ENC:v1:broken:ciphertext", rawFiles["a6studio.tokens.v1"], "解密失败时原密文必须保留在磁盘上")
            assertTrue(state.secrets.isLocked("a6studio.tokens.v1"))
            val notice = assertNotNull(state.secrets.notice, "解密失败后必须展示明确告警提示")
            assertTrue(notice.contains("解密失败"))

            // 后续自动保存同样不得覆盖原密文
            state.persistTokens()
            assertEquals("A6ENC:v1:broken:ciphertext", rawFiles["a6studio.tokens.v1"])

            // 只有用户显式关闭「记住令牌」才会清空原文件并解除锁定
            state.changeRememberToken(false)
            assertEquals("{}", rawFiles["a6studio.tokens.v1"])
            assertFalse(state.secrets.isLocked("a6studio.tokens.v1"))

            // 加密不可用时：对已有密文文件拒绝明文覆盖；对空/新文件退回明文并上报 SAVED_PLAINTEXT
            rawFiles["a6studio.tokens.v1"] = "A6ENC:v1:existing:ct"
            encryptable = false
            assertEquals(SecretWrite.FAILED, store.write("a6studio.tokens.v1", """{"a":"b"}"""))
            assertEquals("A6ENC:v1:existing:ct", rawFiles["a6studio.tokens.v1"], "加密失败时不得用明文顶掉磁盘已有密文")

            rawFiles.remove("a6studio.tokens.ai.v1")
            assertEquals(SecretWrite.SAVED_PLAINTEXT, store.write("a6studio.tokens.ai.v1", """{"geminiApiKey":"k"}"""))
            state.secrets.write("a6studio.tokens.ai.v1", """{"geminiApiKey":"k"}""")
            assertTrue(state.secrets.notice.orEmpty().contains("明文"), "退回明文保存时必须提示用户")
        } finally {
            state.dispose()
        }
    }
}
