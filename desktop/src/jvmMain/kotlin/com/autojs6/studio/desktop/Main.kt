package com.autojs6.studio.desktop

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import com.autojs6.studio.model.DesktopProjectStorage
import com.autojs6.studio.platform.Platform
import com.autojs6.studio.ui.DesktopStyle
import com.autojs6.studio.ui.DesktopDarkStyle
import com.autojs6.studio.ui.resolveDark
import com.autojs6.studio.ui.StudioApp
import com.autojs6.studio.ui.StudioState
import com.autojs6.studio.ui.StudioTheme
import io.ktor.client.engine.cio.CIO
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.awt.FileDialog
import java.awt.Frame
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection
import java.io.File

/**
 * Desktop host: one Compose window and native AWT file dialogs so the shared Compose UI runs
 * cleanly on Windows / macOS / Linux.
 */
private class DesktopPlatform(
    private val onTitleChange: (String) -> Unit
) : Platform {
    override val name = "desktop"
    override val supportsFileDialogs = true

    /** App-private directory for markers, remembered tokens and the project file. */
    private val configDir: File
        get() = File(System.getProperty("user.home"), ".a6studio")

    /**
     * Resolves a storage path. A relative name lives under [configDir] and is **confined** to it:
     * every caller passes an internal constant today, but this is the API other code will use and
     * `../` in a name must not escape into the user's home.
     */
    private fun resolve(path: String): File? {
        // Absolute paths are refused: the doc above says "confined to configDir", and the old
        // pass-through let any caller (or a future plugin) write anywhere in the user's home.
        if (File(path).isAbsolute) return null
        val base = configDir.canonicalFile
        val target = File(configDir, path).canonicalFile
        val inside = target.path == base.path || target.path.startsWith(base.path + File.separator)
        return if (inside) target else null
    }

    override fun readTextFile(path: String): String? =
        resolve(path)?.let { runCatching { it.readText() }.getOrNull() }

    override fun writeTextFile(path: String, content: String): Boolean = runCatching {
        val f = resolve(path) ?: return false
        f.parentFile?.mkdirs()
        // The remembered tokens are credentials. Writing first and chmod-ing afterwards left a
        // window where the file was world-readable (typical umask 022), so create it owner-only
        // from the start: temp file with 600 → atomic rename onto the target.
        if (f.name.startsWith("a6studio.tokens")) writeSecret(f, content) else f.writeText(content)
        true
    }.getOrDefault(false)

    /**
     * Writes [f] so that it is never readable by other users, not even between the write and a
     * later permission fix. Falls back to a plain write where POSIX attributes are unavailable
     * (Windows: %USERPROFILE% is already per-user, so there is nothing to tighten).
     */
    private fun writeSecret(f: File, content: String) {
        val dir = f.absoluteFile.parentFile ?: return
        val tmp = File(dir, f.name + ".tmp")
        val perms = java.nio.file.attribute.PosixFilePermissions.fromString("rw-------")
        try {
            java.nio.file.Files.newByteChannel(
                tmp.toPath(),
                setOf(
                    java.nio.file.StandardOpenOption.CREATE,
                    java.nio.file.StandardOpenOption.TRUNCATE_EXISTING,
                    java.nio.file.StandardOpenOption.WRITE
                ),
                java.nio.file.attribute.PosixFilePermissions.asFileAttribute(perms)
            ).use { ch ->
                ch.write(java.nio.ByteBuffer.wrap(content.toByteArray()))
            }
            java.nio.file.Files.move(
                tmp.toPath(), f.toPath(),
                java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                java.nio.file.StandardCopyOption.ATOMIC_MOVE
            )
        } catch (e: UnsupportedOperationException) {
            runCatching { tmp.delete() }
            f.writeText(content)
        } catch (e: java.io.IOException) {
            runCatching { tmp.delete() }
            throw e
        }
    }

    override suspend fun saveTextAs(suggestedName: String, content: String, mimeType: String): String? {
        val dialog = FileDialog(null as Frame?, "保存", FileDialog.SAVE)
        val (dir, name) = try {
            dialog.file = suggestedName
            dialog.isVisible = true
            dialog.directory to dialog.file
        } finally {
            dialog.dispose()
        }
        if (dir == null || name == null) return null
        val target = File(dir, name)
        return withContext(Dispatchers.IO) { runCatching { target.writeText(content); target.name }.getOrNull() }
    }

    override suspend fun openTextFile(extensions: List<String>): Pair<String, String>? {
        val dialog = FileDialog(null as Frame?, "打开", FileDialog.LOAD)
        val (dir, name) = try {
            if (extensions.isNotEmpty()) {
                dialog.filenameFilter = java.io.FilenameFilter { _, n ->
                    extensions.any { ext -> n.lowercase().endsWith(".${ext.lowercase().removePrefix(".")}") }
                }
            }
            dialog.isVisible = true
            dialog.directory to dialog.file
        } finally {
            dialog.dispose()
        }
        if (dir == null || name == null) return null
        val file = File(dir, name)
        val text = withContext(Dispatchers.IO) { runCatching { file.readText() }.getOrNull() } ?: return null
        return file.name to text
    }

    override fun copyToClipboard(text: String) {
        Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(text), null)
    }

    override fun readClipboard(): String? = runCatching {
        val cb = Toolkit.getDefaultToolkit().systemClipboard
        if (!cb.isDataFlavorAvailable(java.awt.datatransfer.DataFlavor.stringFlavor)) null
        else cb.getData(java.awt.datatransfer.DataFlavor.stringFlavor) as? String
    }.getOrNull()

    override fun setWindowTitle(title: String) {
        onTitleChange(title.ifBlank { "AutoJs6 Studio" })
    }
}

fun main() = application {
    var windowTitle by remember { mutableStateOf("AutoJs6 Studio") }
    val platform = remember { DesktopPlatform { windowTitle = it } }
    val state = remember {
        StudioState(
            platform = platform,
            storage = DesktopProjectStorage(platform),
            engineFactory = CIO
        ).also { it.init() }
    }

    val screen = java.awt.GraphicsEnvironment.getLocalGraphicsEnvironment()
        .defaultScreenDevice.defaultConfiguration
    // Compose Desktop uses the screen's device-pixel-ratio to convert dp→px internally.
    // Reading the AWT screen size gives us physical pixels; dividing by the same ratio
    // gives logical dp values that Compose will honour without any extra scaling.
    val scale = screen.defaultTransform.scaleX.takeIf { it > 0 } ?: 1.0
    val scaleY = screen.defaultTransform.scaleY.takeIf { it > 0 } ?: scale
    val usable = java.awt.Toolkit.getDefaultToolkit().screenSize
    val wPx = (usable.width * 0.80).toInt()
    val hPx = (usable.height * 0.80).toInt()
    val widthDp = (wPx / scale).toInt().dp
    val heightDp = (hPx / scaleY).toInt().dp
    val windowX = (((usable.width - wPx) / 2) / scale).toInt()
    val windowY = (((usable.height - hPx) / 2) / scaleY).toInt()

    val windowState = rememberWindowState(
        width = widthDp,
        height = heightDp,
        position = androidx.compose.ui.window.WindowPosition(windowX.dp, windowY.dp)
    )

    Window(
        onCloseRequest = {
            state.dispose()
            exitApplication()
        },
        title = windowTitle,
        state = windowState
    ) {
        window.minimumSize = java.awt.Dimension(1024, 680)
        StudioTheme(style = if (state.themeMode.resolveDark()) DesktopDarkStyle else DesktopStyle) {
            StudioApp(state)
        }
    }
}