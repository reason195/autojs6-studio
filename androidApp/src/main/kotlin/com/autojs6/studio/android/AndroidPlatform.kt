package com.autojs6.studio.android

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import com.autojs6.studio.model.AtomicFiles
import com.autojs6.studio.platform.Platform
import com.autojs6.studio.platform.SecretRead
import com.autojs6.studio.platform.SecretStore
import com.autojs6.studio.platform.SecretWrite
import com.autojs6.studio.security.EncryptedSecretStore
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/**
 * Android implementation of [Platform]. Takes an application context, so it can outlive a single
 * Activity: the state holder (ViewModel) keeps it across rotation.
 *
 * Dialogs go through [SafBridge] because the actual launchers belong to the Activity currently
 * on screen — that is the one piece that has to be swapped on every recreation.
 */
class AndroidPlatform(private val ctx: Context) : Platform {
    override val name = "android"
    override val supportsFileDialogs = true

    /** 已安装 APK 的 versionName（打包时同样取自 a6studio.version）；读不到时显示 unknown。 */
    @Suppress("DEPRECATION")
    override val appVersion: String = runCatching {
        ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName
    }.getOrNull()?.takeIf { it.isNotBlank() } ?: "unknown"

    /** 装在手机上的正式版本才在启动后自动查更新；测试与无头平台保持关闭。 */
    override val autoCheckUpdates = true

    override fun openUrl(url: String): Boolean = runCatching {
        ctx.startActivity(
            android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(url))
                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
        )
        true
    }.getOrDefault(false)

    /**
     * Relative storage names are confined to filesDir, mirroring the desktop platform: the
     * callers all pass internal constants today, but `../` must not be able to write outside
     * the app's private directory.
     */
    private fun resolve(path: String): java.io.File? {
        if (java.io.File(path).isAbsolute) return null
        val base = ctx.filesDir.canonicalFile
        val target = java.io.File(base, path).canonicalFile
        val inside = target.path == base.path || target.path.startsWith(base.path + java.io.File.separator)
        return if (inside) target else null
    }

    override fun readTextFile(path: String): String? =
        resolve(path)?.let { f ->
            if (isEncryptedTokenFile(f.name)) (secretStore.read(path) as? SecretRead.Ok)?.text
            else runCatching { f.readText() }.getOrNull()
        }

    override val secretStore: SecretStore = EncryptedSecretStore(
        cipher = TokenKeystoreCipher,
        readRaw = { path -> resolve(path)?.takeIf { it.isFile }?.readText() },
        writeRaw = { path, content -> writeSecretFile(checkNotNull(resolve(path)), content) }
    )

    /**
     * 凭据不留 `.bak`：备份规则只按精确文件名排除，`.bak` 会随云备份/换机迁移带走；
     * 而「关闭记住令牌」写入 `{}` 时，旧令牌恰好被备份进 `.bak`，用户以为删了却还在。
     */
    private fun writeSecretFile(f: java.io.File, content: String) {
        AtomicFiles.write(f, content, keepBackup = false)
        runCatching { java.io.File(f.path + ".bak").delete() }
    }

    override fun writeTextFile(path: String, content: String): Boolean = runCatching {
        val f = resolve(path) ?: return false
        // 令牌/配置/界面状态都走这里：直接 writeText 会在崩溃/断电时留下半截 JSON，
        // 下次启动解析失败就把已记住的令牌全丢了。复用临时文件 + fsync + 原子 rename。
        if (isEncryptedTokenFile(f.name)) return secretStore.write(path, content) != SecretWrite.FAILED
        if (isSecret(f.name)) writeSecretFile(f, content) else AtomicFiles.write(f, content)
        true
    }.getOrDefault(false)

    private fun isEncryptedTokenFile(name: String) = name.startsWith("a6studio.tokens")

    /**
     * 能驱动真机（MCP 令牌 / 本机预置令牌）或调用付费模型（AI key）的文件。
     * 工具模块配置里也可能带默认令牌或端点，同样不保留 `.bak`。
     */
    private fun isSecret(name: String) =
        name.startsWith("a6studio.tokens") ||
            name.startsWith("a6studio.ai.") ||
            name.startsWith("tokens.presets.local") ||
            name.startsWith("a6studio.toolmodules")

    override suspend fun saveTextAs(suggestedName: String, content: String, mimeType: String): String? =
        (saveTextAsResult(suggestedName, content, mimeType) as? com.autojs6.studio.platform.SaveFileResult.Saved)?.name

    override suspend fun openTextFile(extensions: List<String>): Pair<String, String>? {
        val result = openTextFileResult(extensions)
        return (result as? com.autojs6.studio.platform.OpenFileResult.Opened)?.let { it.name to it.content }
    }

    override suspend fun saveTextAsResult(
        suggestedName: String,
        content: String,
        mimeType: String
    ): com.autojs6.studio.platform.SaveFileResult =
        suspendCancellableCoroutine { cont ->
            val cb: (com.autojs6.studio.platform.SaveFileResult) -> Unit = { result ->
                if (cont.isActive) cont.resume(result)
            }
            cont.invokeOnCancellation { SafBridge.cancelSave(cb) }
            val started = SafBridge.saveText(suggestedName, content, cb)
            if (!started && cont.isActive) {
                cont.resume(com.autojs6.studio.platform.SaveFileResult.Failed("当前界面无法打开保存对话框"))
            }
        }

    override suspend fun openTextFileResult(
        extensions: List<String>
    ): com.autojs6.studio.platform.OpenFileResult =
        suspendCancellableCoroutine { cont ->
            val mimes = if (extensions.contains("json")) {
                arrayOf("application/json", "text/plain", "*/*")
            } else {
                arrayOf("text/plain", "*/*")
            }
            val cb: (com.autojs6.studio.platform.OpenFileResult) -> Unit = { result ->
                if (cont.isActive) cont.resume(result)
            }
            cont.invokeOnCancellation { SafBridge.cancelOpen(cb) }
            val started = SafBridge.openText(mimes, cb)
            if (!started && cont.isActive) {
                cont.resume(com.autojs6.studio.platform.OpenFileResult.Failed("当前界面无法打开文件选择器"))
            }
        }

    override fun copyToClipboard(text: String) {
        val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("AutoJs6 Studio", text))
    }

    // Android 10+ only lets the foreground app read the clipboard; this is called from a
    // button tap, so the app is in front.
    override fun readClipboard(): String? = runCatching {
        val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(ctx)?.toString()
    }.getOrNull()

    override fun setWindowTitle(title: String) { }

    // 用 applicationContext：Activity 旋转/离开都不影响前台服务。结果透传给调用方，失败时 UI 能提示。
    override fun startKeepAlive(): Boolean = KeepAliveService.start(ctx.applicationContext)

    override fun stopKeepAlive(): Boolean = KeepAliveService.stop(ctx.applicationContext)
}
