package com.autojs6.studio.security

import com.sun.jna.platform.win32.Crypt32Util
import com.sun.jna.platform.win32.WinCrypt
import java.util.Base64
import java.util.concurrent.TimeUnit

/** 把桌面端的数据密钥交给操作系统保管。 */
interface KeyVault {
    /** 写进密钥文件的方案名，换方案时靠它认出旧文件。 */
    val scheme: String

    /** 封装密钥，返回写进密钥文件的内容；系统不支持或失败返回 null。 */
    fun seal(key: ByteArray): String?

    /** 取回密钥；失败返回 null。 */
    fun open(sealed: String): ByteArray?

    companion object {
        /** Linux 桌面没有统一可用的密钥服务，返回 null：密钥仍是 0600 文件。 */
        fun forCurrentOs(osName: String = System.getProperty("os.name").orEmpty()): KeyVault? = when {
            osName.startsWith("Windows", ignoreCase = true) -> DpapiVault
            osName.startsWith("Mac", ignoreCase = true) -> KeychainVault()
            else -> null
        }
    }
}

/** Windows DPAPI：只有同一台电脑上的同一个 Windows 用户能解开，把配置目录整个拷走也没用。 */
internal object DpapiVault : KeyVault {
    override val scheme = "DPAPI"
    private val entropy = "AutoJs6 Studio token key".toByteArray(Charsets.UTF_8)

    override fun seal(key: ByteArray): String? = runCatching {
        Base64.getEncoder().encodeToString(
            Crypt32Util.cryptProtectData(key, entropy, WinCrypt.CRYPTPROTECT_UI_FORBIDDEN, "", null)
        )
    }.getOrNull()

    override fun open(sealed: String): ByteArray? = runCatching {
        Crypt32Util.cryptUnprotectData(
            Base64.getDecoder().decode(sealed), entropy, WinCrypt.CRYPTPROTECT_UI_FORBIDDEN, null
        )
    }.getOrNull()
}

/**
 * macOS 钥匙串。密钥经标准输入交给系统自带的 `security`，不出现在命令行参数里（`ps` 能看到参数）。
 * 密钥文件里只留条目名。
 */
internal class KeychainVault(
    private val run: (command: List<String>, stdin: String) -> String? = ::runCommand
) : KeyVault {
    override val scheme = "KEYCHAIN"

    override fun seal(key: ByteArray): String? {
        val encoded = Base64.getEncoder().encodeToString(key)
        run(
            listOf(SECURITY, "-i"),
            "add-generic-password -U -a $ACCOUNT -s $SERVICE -w $encoded\n"
        ) ?: return null
        // `security -i` 里的子命令失败时退出码不可靠，读回来一致才算存好。
        return SERVICE.takeIf { open(SERVICE)?.contentEquals(key) == true }
    }

    override fun open(sealed: String): ByteArray? {
        if (sealed != SERVICE) return null
        val out = run(listOf(SECURITY, "find-generic-password", "-a", ACCOUNT, "-s", SERVICE, "-w"), "") ?: return null
        return runCatching { Base64.getDecoder().decode(out.trim()) }.getOrNull()
    }

    private companion object {
        const val SECURITY = "/usr/bin/security"
        const val ACCOUNT = "a6studio"
        const val SERVICE = "com.autojs6.studio.token-key"
    }
}

private fun runCommand(command: List<String>, stdin: String): String? = runCatching {
    val process = ProcessBuilder(command).redirectError(ProcessBuilder.Redirect.DISCARD).start()
    process.outputStream.use { it.write(stdin.toByteArray(Charsets.UTF_8)) }
    // 输出只有一行密钥，放得进管道缓冲区，可以先等退出再读；超时说明系统在等用户操作。
    if (!process.waitFor(10, TimeUnit.SECONDS)) {
        process.destroyForcibly()
        return null
    }
    process.inputStream.readBytes().toString(Charsets.UTF_8).takeIf { process.exitValue() == 0 }
}.getOrNull()
