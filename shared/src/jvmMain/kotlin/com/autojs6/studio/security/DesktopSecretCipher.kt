package com.autojs6.studio.security

import java.io.File
import java.nio.ByteBuffer
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.nio.file.attribute.AclEntry
import java.nio.file.attribute.AclEntryPermission
import java.nio.file.attribute.AclEntryType
import java.nio.file.attribute.AclFileAttributeView
import java.nio.file.attribute.PosixFilePermissions
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * 桌面端凭据文件静态加密（AES-256-GCM）。
 *
 * - 密钥文件 `a6studio.key.v1` 的内容是 `<方案>:v1:<封装后的密钥>`，方案见 [KeyVault]；没有系统密钥服务时
 *   是 Base64 原文，只靠文件权限保护。旧版的原文密钥在第一次使用时换成系统保管，密钥本身不变，旧密文照常能解。
 * - 密文格式：`A6ENC:v1:<base64(iv_12B)>:<base64(ciphertext+tag)>`。
 * - 密钥文件存在但打不开时，只要还有用它加密的令牌文件，就不会新建密钥，否则那些密文再也解不开。
 */
class DesktopSecretCipher(
    private val configDir: File,
    private val vault: KeyVault? = KeyVault.forCurrentOs()
) : SecretCipher {
    /** 系统密钥服务可能要起子进程，打开一次后留在内存里。 */
    private var cachedKey: SecretKeySpec? = null

    override fun isEncrypted(raw: String): Boolean = raw.startsWith(PREFIX)

    override fun encrypt(plaintext: String): String? = runCatching {
        val key = getOrCreateKey() ?: return null
        val iv = ByteArray(IV_BYTES).also { rng.nextBytes(it) }
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(TAG_BITS, iv))
        val ct = cipher.doFinal(plaintext.toByteArray(Charsets.UTF_8))
        val enc = Base64.getEncoder()
        "$PREFIX${enc.encodeToString(iv)}:${enc.encodeToString(ct)}"
    }.getOrNull()

    override fun decrypt(raw: String): String? {
        if (!isEncrypted(raw)) return raw
        return runCatching {
            val parts = raw.removePrefix(PREFIX).split(':', limit = 2)
            if (parts.size != 2) return null
            val key = existingKey() ?: return null
            val dec = Base64.getDecoder()
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, dec.decode(parts[0])))
            cipher.doFinal(dec.decode(parts[1])).toString(Charsets.UTF_8)
        }.getOrNull()
    }

    private val keyFile = File(configDir, KEY_FILE_NAME)

    @Synchronized
    private fun existingKey(): SecretKeySpec? {
        cachedKey?.let { return it }
        if (!keyFile.isFile) return null
        val stored = runCatching { keyFile.readText(Charsets.UTF_8).trim() }.getOrNull() ?: return null
        val sealed = SEALED_RE.matchEntire(stored)
        val bytes = if (sealed != null) {
            val (scheme, payload) = sealed.destructured
            vault?.takeIf { it.scheme == scheme }?.open(payload)
        } else {
            runCatching { Base64.getDecoder().decode(stored) }.getOrNull()
        }?.takeIf { it.size == KEY_BYTES } ?: return null
        // 升级失败不影响使用：原文件还在，下次启动再试。
        if (sealed == null && vault != null) runCatching { sealedContent(bytes)?.let(::writeKeyFile) }
        return SecretKeySpec(bytes, "AES").also { cachedKey = it }
    }

    @Synchronized
    private fun getOrCreateKey(): SecretKeySpec? {
        existingKey()?.let { return it }
        if (keyFile.exists() && hasEncryptedTokens()) return null
        configDir.mkdirs()
        val bytes = ByteArray(KEY_BYTES).also { rng.nextBytes(it) }
        writeKeyFile(sealedContent(bytes) ?: Base64.getEncoder().encodeToString(bytes))
        return SecretKeySpec(bytes, "AES").also { cachedKey = it }
    }

    private fun sealedContent(key: ByteArray): String? = vault?.let { v -> v.seal(key)?.let { "${v.scheme}:v1:$it" } }

    private fun hasEncryptedTokens(): Boolean =
        configDir.listFiles { f -> f.isFile && f.name.startsWith(TOKEN_FILE_PREFIX) }.orEmpty()
            .any { f -> runCatching { isEncrypted(f.readText(Charsets.UTF_8)) }.getOrDefault(true) }

    private fun writeKeyFile(content: String) {
        val encoded = content.toByteArray(Charsets.UTF_8)
        val target = keyFile
        val tmp = File(configDir, "$KEY_FILE_NAME.${System.nanoTime()}.tmp")
        try {
            Files.deleteIfExists(tmp.toPath())
            try {
                val perms = PosixFilePermissions.fromString("rw-------")
                Files.newByteChannel(
                    tmp.toPath(),
                    setOf(StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE),
                    PosixFilePermissions.asFileAttribute(perms)
                ).use { it.write(ByteBuffer.wrap(encoded)) }
            } catch (_: UnsupportedOperationException) {
                Files.write(tmp.toPath(), encoded)
                restrictWindowsOwnerOnly(tmp)
            }
            Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
            restrictWindowsOwnerOnly(target)
        } finally {
            runCatching { Files.deleteIfExists(tmp.toPath()) }
        }
    }

    private fun restrictWindowsOwnerOnly(file: File) {
        runCatching {
            val view = Files.getFileAttributeView(file.toPath(), AclFileAttributeView::class.java) ?: return
            val owner = view.owner ?: return
            val allowOwner = AclEntry.newBuilder()
                .setType(AclEntryType.ALLOW)
                .setPrincipal(owner)
                .setPermissions(*AclEntryPermission.values())
                .build()
            view.acl = listOf(allowOwner)
        }
    }

    companion object {
        /** 令牌文件名前缀；平台按它决定哪些文件走加密存储。 */
        const val TOKEN_FILE_PREFIX = "a6studio.tokens"
        private const val PREFIX = "A6ENC:v1:"
        private const val KEY_FILE_NAME = "a6studio.key.v1"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val KEY_BYTES = 32
        private const val IV_BYTES = 12
        private const val TAG_BITS = 128
        private val SEALED_RE = Regex("([A-Z]+):v1:(.+)")
        private val rng = SecureRandom()
    }
}
