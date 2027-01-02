package com.autojs6.studio.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.autojs6.studio.platform.Platform
import com.autojs6.studio.platform.SecretRead
import com.autojs6.studio.platform.SecretWrite
import com.autojs6.studio.platform.readSecret
import com.autojs6.studio.platform.writeSecret

/**
 * 「在本机记住令牌」的读写入口。
 *
 * 文件读不出来时把它锁住：之后的自动保存一律跳过，原密文留在磁盘上，等下次能解密时恢复。
 * 只有用户关闭「记住令牌」（[clear]）才会真正清掉它。[notice] 常驻显示在令牌设置旁。
 */
internal class RememberedSecrets(private val platform: Platform) {
    private val locked = mutableSetOf<String>()
    private var plaintext by mutableStateOf(false)
    private var writeFailed by mutableStateOf(false)
    private var unreadable by mutableStateOf(false)

    val notice: String?
        get() = when {
            unreadable -> "本机保存的令牌解密失败，原文件已保留，没有被覆盖。重新填写的令牌本次可用，但不会保存；" +
                "要重新开始保存，请先关闭再打开「在本机记住令牌」（会清除原来保存的令牌）。"
            writeFailed -> "令牌没有保存成功，重启后需要重新填写。"
            plaintext -> "系统加密不可用，令牌以明文保存在应用私有目录。不想这样保存，请关闭「在本机记住令牌」。"
            else -> null
        }

    fun isLocked(path: String): Boolean = path in locked

    fun read(path: String): String? = when (val result = platform.readSecret(path)) {
        is SecretRead.Ok -> { unlock(path); result.text }
        SecretRead.Missing -> { unlock(path); null }
        SecretRead.Unreadable -> { locked += path; unreadable = true; null }
    }

    fun write(path: String, content: String) {
        if (isLocked(path)) return
        when (platform.writeSecret(path, content)) {
            SecretWrite.SAVED -> writeFailed = false
            SecretWrite.SAVED_PLAINTEXT -> { writeFailed = false; plaintext = true }
            SecretWrite.FAILED -> writeFailed = true
        }
    }

    fun clear(path: String) {
        writeFailed = platform.writeSecret(path, "{}") == SecretWrite.FAILED
        if (!writeFailed) unlock(path)
        plaintext = false
    }

    private fun unlock(path: String) {
        locked -= path
        unreadable = locked.isNotEmpty()
    }
}
