package com.autojs6.studio.android

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Android 本机凭据静态加密（AndroidKeyStore + AES-256-GCM）。
 *
 * 格式：`A6ENC:v1:<base64(iv)>:<base64(ciphertext+tag)>`。
 * - 兼容旧版明文文件：读取时不带 `A6ENC:v1:` 前缀即按旧版明文透传，下次保存时自动加密迁移。
 * - 若个别 ROM 的 Keystore 不可用，encrypt 返回 null 由调用方降级为私有目录明文落盘，避免锁死用户。
 */
internal object TokenKeystoreCipher {
    private const val PROVIDER = "AndroidKeyStore"
    private const val ALIAS = "a6studio.tokens.aesgcm.v1"
    private const val PREFIX = "A6ENC:v1:"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val TAG_BITS = 128

    fun isEncrypted(raw: String): Boolean = raw.startsWith(PREFIX)

    fun encrypt(plaintext: String): String? = runCatching {
        val key = getOrCreateKey() ?: return null
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key)
        val iv = cipher.iv
        val ct = cipher.doFinal(plaintext.toByteArray(Charsets.UTF_8))
        val ivB64 = Base64.encodeToString(iv, Base64.NO_WRAP)
        val ctB64 = Base64.encodeToString(ct, Base64.NO_WRAP)
        "$PREFIX$ivB64:$ctB64"
    }.getOrNull()

    fun decrypt(raw: String): String? {
        if (!isEncrypted(raw)) return raw
        return runCatching {
            val parts = raw.removePrefix(PREFIX).split(':', limit = 2)
            if (parts.size != 2) return null
            val key = getOrCreateKey() ?: return null
            val iv = Base64.decode(parts[0], Base64.NO_WRAP)
            val ct = Base64.decode(parts[1], Base64.NO_WRAP)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, iv))
            cipher.doFinal(ct).toString(Charsets.UTF_8)
        }.getOrNull()
    }

    private fun getOrCreateKey(): SecretKey? {
        val ks = KeyStore.getInstance(PROVIDER).apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, PROVIDER)
        val spec = KeyGenParameterSpec.Builder(
            ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        gen.init(spec)
        return gen.generateKey()
    }
}
