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
 * 桌面端凭据文件静态加密（AES-256-GCM，仅依赖标准 JDK `javax.crypto`，无需额外 jlink 模块）。
 *
 * - 密钥存放在配置目录的 `a6studio.key.v1`（仅桌面端使用；POSIX 上以 0600 新建，Windows 上收紧 NTFS ACL 仅当前用户可读）。
 * - 密文格式：`A6ENC:v1:<base64(iv_12B)>:<base64(ciphertext+tag)>`。
 * - 兼容旧版明文令牌文件：读取时不含 `A6ENC:v1:` 前缀即按明文返回，下次写入自动升级为密文。
 */
object DesktopSecretCipher {
    private const val PREFIX = "A6ENC:v1:"
    private const val KEY_FILE_NAME = "a6studio.key.v1"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val IV_BYTES = 12
    private const val TAG_BITS = 128
    private val rng = SecureRandom()

    fun isEncrypted(raw: String): Boolean = raw.startsWith(PREFIX)

    fun encrypt(configDir: File, plaintext: String): String? = runCatching {
        val key = getOrCreateKey(configDir) ?: return null
        val iv = ByteArray(IV_BYTES).also { rng.nextBytes(it) }
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(TAG_BITS, iv))
        val ct = cipher.doFinal(plaintext.toByteArray(Charsets.UTF_8))
        val enc = Base64.getEncoder()
        "$PREFIX${enc.encodeToString(iv)}:${enc.encodeToString(ct)}"
    }.getOrNull()

    fun decrypt(configDir: File, raw: String): String? {
        if (!isEncrypted(raw)) return raw
        return runCatching {
            val parts = raw.removePrefix(PREFIX).split(':', limit = 2)
            if (parts.size != 2) return null
            val key = readExistingKey(configDir) ?: return null
            val dec = Base64.getDecoder()
            val iv = dec.decode(parts[0])
            val ct = dec.decode(parts[1])
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, iv))
            cipher.doFinal(ct).toString(Charsets.UTF_8)
        }.getOrNull()
    }

    private fun keyFile(configDir: File): File = File(configDir, KEY_FILE_NAME)

    private fun readExistingKey(configDir: File): SecretKeySpec? {
        val f = keyFile(configDir)
        if (!f.isFile) return null
        val bytes = runCatching { Base64.getDecoder().decode(f.readText(Charsets.UTF_8).trim()) }.getOrNull()
            ?: return null
        if (bytes.size != 32) return null
        return SecretKeySpec(bytes, "AES")
    }

    private fun getOrCreateKey(configDir: File): SecretKeySpec? {
        readExistingKey(configDir)?.let { return it }
        configDir.mkdirs()
        val rawKey = ByteArray(32).also { rng.nextBytes(it) }
        val encoded = Base64.getEncoder().encodeToString(rawKey).toByteArray(Charsets.UTF_8)
        val target = keyFile(configDir)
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
        return SecretKeySpec(rawKey, "AES")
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
}
