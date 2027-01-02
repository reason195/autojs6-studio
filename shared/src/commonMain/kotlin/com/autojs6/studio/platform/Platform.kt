package com.autojs6.studio.platform

/** 用户选择文件的结果：区分「用户取消」与「选择成功但读写失败」。 */
sealed interface OpenFileResult {
    data class Opened(val name: String, val content: String) : OpenFileResult
    data object Cancelled : OpenFileResult
    data class Failed(val message: String) : OpenFileResult
}

sealed interface SaveFileResult {
    data class Saved(val name: String) : SaveFileResult
    data object Cancelled : SaveFileResult
    data class Failed(val message: String) : SaveFileResult
}

/** 桌面端通过 USB（`adb forward`）接到手机上 AutoJs6 MCP Server 的通道。 */
interface UsbBridge {
    /**
     * 建立通道，返回可直接填入地址栏的 `http://127.0.0.1:<端口>/mcp`。
     * 失败时抛异常，消息要能直接给用户看（没插线、没开 USB 调试、没授权、找不到 adb……）。
     */
    suspend fun open(): String

    /** 关闭通道；没有建立过或已经关过时什么都不做。 */
    fun close()
}

/** Host services the shared UI needs but only a platform can provide. */
interface Platform {
    val name: String

    /** True when the host can open native file pickers / save dialogs. */
    val supportsFileDialogs: Boolean

    /**
     * 桌面端用 `adb forward` 建立的 USB 通道：不依赖 Wi-Fi，也不受手机「允许局域网连接」开关影响。
     * 不支持的平台（Android、无头模式、测试）为 null，界面上也就不出现「通过 USB 连接」。
     */
    val usbBridge: UsbBridge? get() = null

    /** 当前安装的版本号（打包时取自 a6studio.version）；开发运行或拿不到时是占位文字。 */
    val appVersion: String get() = "unknown"

    /**
     * 启动几秒后要不要自动查一次更新（只读 GitHub 上最新发布的版本号，不上传任何东西）。
     * 只有真正装在用户设备上的桌面 / 安卓宿主才打开；测试与无头平台保持关闭，不会发网络请求。
     */
    val autoCheckUpdates: Boolean get() = false

    /** 用系统浏览器打开链接；平台不支持或打开失败时返回 false，界面据此改为复制地址。 */
    fun openUrl(url: String): Boolean = false

    fun readTextFile(path: String): String?
    fun writeTextFile(path: String, content: String): Boolean

    /** 凭据文件的加密读写；null = 平台没有专用存储，按普通文件处理。 */
    val secretStore: SecretStore? get() = null

    /** Writes `content` into a user-chosen location; returns the chosen display name or null. */
    suspend fun saveTextAs(suggestedName: String, content: String, mimeType: String): String?

    /** Reads a user-chosen text file; returns its content or null when cancelled. */
    suspend fun openTextFile(extensions: List<String>): Pair<String, String>?

    /** 带失败原因的文件保存结果；默认适配旧实现，平台可覆盖以区分取消与失败。 */
    suspend fun saveTextAsResult(suggestedName: String, content: String, mimeType: String): SaveFileResult {
        val name = saveTextAs(suggestedName, content, mimeType)
        return if (name != null) SaveFileResult.Saved(name) else SaveFileResult.Cancelled
    }

    /** 带失败原因的文件打开结果；默认适配旧实现，平台可覆盖以区分取消与失败。 */
    suspend fun openTextFileResult(extensions: List<String>): OpenFileResult {
        val picked = openTextFile(extensions)
        return if (picked != null) OpenFileResult.Opened(picked.first, picked.second) else OpenFileResult.Cancelled
    }

    fun copyToClipboard(text: String)
    /** Current clipboard text, or null when empty / not text / not available. */
    fun readClipboard(): String? = null
    fun setWindowTitle(title: String)

    /**
     * 采集目标 App 期间保活（Android 用前台服务）。
     * 返回是否成功启动；没有前台服务的平台返回 true（不需要保活，不算失败）。
     */
    fun startKeepAlive(): Boolean = true

    /** 结束保活；返回是否成功停止。 */
    fun stopKeepAlive(): Boolean = true
}

/** Default used by previews and tests. */
object HeadlessPlatform : Platform {
    override val name = "headless"
    override val supportsFileDialogs = false
    private val files = mutableMapOf<String, String>()
    private var clipboard: String = ""

    override fun readTextFile(path: String): String? = files[path]
    override fun writeTextFile(path: String, content: String): Boolean { files[path] = content; return true }
    override suspend fun saveTextAs(suggestedName: String, content: String, mimeType: String): String? {
        files[suggestedName] = content; return suggestedName
    }
    override suspend fun openTextFile(extensions: List<String>): Pair<String, String>? =
        files.entries.firstOrNull()?.let { it.key to it.value }
    override fun copyToClipboard(text: String) { clipboard = text }
    override fun setWindowTitle(title: String) { }
}
