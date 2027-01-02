package com.autojs6.studio.security

import com.autojs6.studio.platform.SecretRead
import com.autojs6.studio.platform.SecretStore
import com.autojs6.studio.platform.SecretWrite

interface SecretCipher {
    fun isEncrypted(raw: String): Boolean
    /** 加密失败返回 null。 */
    fun encrypt(plaintext: String): String?
    /** 解密失败返回 null。 */
    fun decrypt(raw: String): String?
}

/**
 * 桌面与 Android 共用的凭据落盘规则，平台只提供加密实现和原始文件读写：
 * - 旧版明文照常读取，下次保存时升级成密文。
 * - 加密失败时，磁盘上已有密文就拒绝写入，绝不用明文顶掉它；从未加密过才退回明文，并如实上报。
 * - 文件存在但读取出错，同样算「读不出来」，不能当成没有。
 * - 空对象 `{}` 不含凭据（关闭「记住令牌」时写入），直接写，不依赖加密是否可用。
 */
class EncryptedSecretStore(
    private val cipher: SecretCipher,
    /** 文件不存在返回 null；存在但读取失败必须抛异常。 */
    private val readRaw: (path: String) -> String?,
    private val writeRaw: (path: String, content: String) -> Unit
) : SecretStore {
    override fun read(path: String): SecretRead = runCatching {
        val raw = readRaw(path) ?: return@runCatching SecretRead.Missing
        if (!cipher.isEncrypted(raw)) return@runCatching SecretRead.Ok(raw)
        cipher.decrypt(raw)?.let { SecretRead.Ok(it) } ?: SecretRead.Unreadable
    }.getOrDefault(SecretRead.Unreadable)

    override fun write(path: String, content: String): SecretWrite = runCatching {
        if (content == EMPTY) {
            writeRaw(path, content)
            return@runCatching SecretWrite.SAVED
        }
        val encrypted = cipher.encrypt(content)
        when {
            encrypted != null -> { writeRaw(path, encrypted); SecretWrite.SAVED }
            readRaw(path)?.let(cipher::isEncrypted) == true -> SecretWrite.FAILED
            else -> { writeRaw(path, content); SecretWrite.SAVED_PLAINTEXT }
        }
    }.getOrDefault(SecretWrite.FAILED)

    private companion object {
        const val EMPTY = "{}"
    }
}
