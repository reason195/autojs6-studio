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

/** Host services the shared UI needs but only a platform can provide. */
interface Platform {
    val name: String

    /** True when the host can open native file pickers / save dialogs. */
    val supportsFileDialogs: Boolean

    fun readTextFile(path: String): String?
    fun writeTextFile(path: String, content: String): Boolean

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