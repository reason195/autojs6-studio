package com.autojs6.studio.desktop

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.use
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import com.autojs6.studio.model.DesktopProjectStorage
import com.autojs6.studio.model.MemoryProjectStorage
import com.autojs6.studio.platform.HeadlessPlatform
import com.autojs6.studio.platform.Platform
import com.autojs6.studio.ui.DesktopStyle
import com.autojs6.studio.ui.DesktopDarkStyle
import com.autojs6.studio.ui.Pane
import com.autojs6.studio.ui.openAudit
import com.autojs6.studio.ui.dismissGuide
import com.autojs6.studio.ui.openQuickStart
import com.autojs6.studio.ui.openTemplates
import com.autojs6.studio.ui.openStepBuilder
import com.autojs6.studio.ui.openProjectLibrary
import com.autojs6.studio.ui.openRecorder
import com.autojs6.studio.ui.stepperGoToStage
import com.autojs6.studio.ui.resolveDark
import com.autojs6.studio.ui.StudioApp
import com.autojs6.studio.ui.StudioState
import com.autojs6.studio.ui.StudioTheme
import io.ktor.client.engine.cio.CIO
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jetbrains.skia.EncodedImageFormat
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
    var ownerFrame: Frame? = null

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
        if (f.name.startsWith("a6studio.tokens")) writeSecret(f, content) else writeAtomic(f, content)
        true
    }.getOrDefault(false)

    /** 非敏感配置文件同样先写临时文件再原子替换，避免崩溃/磁盘满留下截断 JSON。 */
    private fun writeAtomic(f: File, content: String) {
        val dir = f.absoluteFile.parentFile ?: return
        val tmp = File(dir, f.name + ".tmp")
        try {
            runCatching { java.nio.file.Files.deleteIfExists(tmp.toPath()) }
            java.nio.file.Files.newByteChannel(
                tmp.toPath(),
                setOf(java.nio.file.StandardOpenOption.CREATE_NEW, java.nio.file.StandardOpenOption.WRITE)
            ).use { ch -> ch.write(java.nio.ByteBuffer.wrap(content.toByteArray())) }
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
            // 权限属性只在**新建**时生效：上次崩溃残留的 tmp（可能是 644）若被 TRUNCATE 复用，
            // rename 后令牌文件就带着宽权限。先删掉残留，再用 CREATE_NEW 保证文件是本次新建的。
            java.nio.file.Files.deleteIfExists(tmp.toPath())
            java.nio.file.Files.newByteChannel(
                tmp.toPath(),
                setOf(
                    java.nio.file.StandardOpenOption.CREATE_NEW,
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

    override suspend fun saveTextAs(suggestedName: String, content: String, mimeType: String): String? =
        (saveTextAsResult(suggestedName, content, mimeType) as? com.autojs6.studio.platform.SaveFileResult.Saved)?.name

    override suspend fun saveTextAsResult(
        suggestedName: String,
        content: String,
        mimeType: String
    ): com.autojs6.studio.platform.SaveFileResult {
        val dialog = FileDialog(ownerFrame, "保存", FileDialog.SAVE)
        val (dir, name) = try {
            dialog.file = suggestedName
            dialog.isVisible = true
            dialog.directory to dialog.file
        } finally {
            dialog.dispose()
        }
        if (dir == null || name == null) return com.autojs6.studio.platform.SaveFileResult.Cancelled
        val target = File(dir, name)
        val result = withContext(Dispatchers.IO) { runCatching { target.writeText(content); target.name } }
        return result.fold(
            onSuccess = { com.autojs6.studio.platform.SaveFileResult.Saved(it) },
            onFailure = { com.autojs6.studio.platform.SaveFileResult.Failed(it.message ?: "写入文件失败") }
        )
    }

    override suspend fun openTextFile(extensions: List<String>): Pair<String, String>? =
        (openTextFileResult(extensions) as? com.autojs6.studio.platform.OpenFileResult.Opened)?.let { it.name to it.content }

    override suspend fun openTextFileResult(extensions: List<String>): com.autojs6.studio.platform.OpenFileResult {
        val dialog = FileDialog(ownerFrame, "打开", FileDialog.LOAD)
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
        if (dir == null || name == null) return com.autojs6.studio.platform.OpenFileResult.Cancelled
        val file = File(dir, name)
        val read = withContext(Dispatchers.IO) { runCatching { file.readText() } }
        return read.fold(
            onSuccess = { com.autojs6.studio.platform.OpenFileResult.Opened(file.name, it) },
            onFailure = { com.autojs6.studio.platform.OpenFileResult.Failed(it.message ?: "读取文件失败") }
        )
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

/**
 * 无窗口截图模式（README「桌面端布局预览/回归截图」）：
 * `A6STUDIO_SCREENSHOT=/tmp/shot.png ./gradlew :desktop:run`
 *
 * 用内存工程 + [HeadlessPlatform]，绝不读写用户的 `~/.a6studio`。可选环境变量：
 *  - `A6STUDIO_WIDTH` / `A6STUDIO_HEIGHT`（像素，默认 1440×900）
 *  - `A6STUDIO_SCREENSHOT_PANE=code|run|diag|device|ai|help`
 *  - `A6STUDIO_SCREENSHOT_ACTION=guide|guide-connected|practice|templates|library|audit|recorder|run|step`
 *  - `A6STUDIO_SCREENSHOT_THEME=dark|light`
 */
private fun runScreenshot(path: String) {
    val width = System.getenv("A6STUDIO_WIDTH")?.toIntOrNull()?.coerceIn(320, 4000) ?: 1440
    val height = System.getenv("A6STUDIO_HEIGHT")?.toIntOrNull()?.coerceIn(480, 4000) ?: 900
    val dark = System.getenv("A6STUDIO_SCREENSHOT_THEME")?.equals("dark", true) == true

    // 内存项目库：仅供 guide-connected 截图核对「最近项目」卡片，不读写用户磁盘。
    val fakeLibrary = linkedMapOf<String, Pair<String, Long>>()
    val screenshotStorage = object : com.autojs6.studio.model.ProjectStorage by MemoryProjectStorage() {
        override fun librarySlots() = fakeLibrary.keys.toList()
        override fun libraryModifiedAt(slot: String) = fakeLibrary[slot]?.second ?: 0L
        override fun libraryRead(slot: String) = fakeLibrary[slot]?.first
        override fun libraryWrite(slot: String, json: String) {
            fakeLibrary[slot] = json to (fakeLibrary.size.toLong() + 1L)
        }
        override fun libraryDelete(slot: String) { fakeLibrary.remove(slot) }
    }
    val state = StudioState(
        platform = HeadlessPlatform,
        storage = screenshotStorage,
        engineFactory = CIO
    )
    try {
        state.init()
        // 首次运行默认停在「快速开始」整页；截图默认要看主工作区，除非明确要求 guide。
        state.dismissGuide()
        val action = System.getenv("A6STUDIO_SCREENSHOT_ACTION")?.trim()?.lowercase()
        when (action) {
            "guide" -> state.openQuickStart()
            "guide-connected" -> {
                listOf("每日签到", "自动浏览资讯任务", "数据采集与上报（很长的项目名称用来核对省略号显示）").forEachIndexed { i, name ->
                    val p = com.autojs6.studio.model.Samples.emptyProject(name)
                    fakeLibrary["demo_$i"] = com.autojs6.studio.model.LenientProject.encode(p) to (i + 1).toLong()
                }
                setInternal(state, "deviceStatusLevel", "ok")
                setInternal(state, "deviceStatusText", "真机：Pixel 7 (已连接)")
                state.openQuickStart()
            }
            "practice" -> {
                state.repo.setProjectDirect(com.autojs6.studio.model.Samples.practiceProject())
                state.repo.select(state.repo.scopeList().first().id)
                state.refreshCode()
                state.recomputeDiag()
            }
            "templates" -> state.openTemplates()
            "library" -> state.openProjectLibrary()
            "audit" -> state.openAudit()
            "recorder" -> state.openRecorder()
            "run" -> state.showPane(Pane.RUN)
            // 分步搭建第 3 步（选择节点/布局框），用来核对该页的头与工具栏。
            "step" -> {
                state.openStepBuilder()
                state.stepperGoToStage(2)
                // 给一张合成"手机截图"和几个布局框，截图模式下才能看到布局框的缩放效果。
                // 这些字段是 internal（模块内可见），desktop 模块用反射写入（与单测里的做法一致）。
                setInternal(state, "stepScreenWidth", 1080)
                setInternal(state, "stepScreenHeight", 2376)
                setInternal(state, "stepScreenshotBase64", fakePhoneScreenshot())
                setInternal(state, "stepAllBoundsNodes", fakeLayoutNodes())
                setInternal(state, "stepLayoutNodes", fakeLayoutNodes())
            }
        }
        when (System.getenv("A6STUDIO_SCREENSHOT_PANE")?.trim()?.lowercase()) {
            "code" -> state.showPane(Pane.CODE)
            "run" -> state.showPane(Pane.RUN)
            "diag" -> state.showPane(Pane.DIAG)
            "device" -> state.showPane(Pane.DEVICE)
            "ai" -> state.showPane(Pane.AI)
            "help" -> state.showPane(Pane.HELP)
        }

        val style = if (dark) DesktopDarkStyle else DesktopStyle
        ImageComposeScene(
            width = width,
            height = height,
            density = Density(1f),
            coroutineContext = Dispatchers.Unconfined
        ) {
            StudioTheme(style = style) { StudioApp(state) }
        }.use { scene ->
            // 第一帧建立布局；第二帧让入场动画与 LaunchedEffect 收敛后再截。
            scene.render(0)
            // 给 LaunchedEffect 里的 Dispatchers.Default 查询（如最近项目）留出落回 UI 状态的时间。
            Thread.sleep(150)
            // UI 核对用：连接灯在没连设备时是灰的/不显示。A6STUDIO_FAKE_CONN=ok,err 可强制两路状态，
            // 用来核对灯的位置与配色（只影响截图进程；放在首帧之后，避免被 30s 心跳覆盖）。
            System.getenv("A6STUDIO_FAKE_CONN")?.split(',')?.let { parts ->
                parts.getOrNull(0)?.trim()?.takeIf { it.isNotEmpty() }?.let { state.autojs6Conn = it }
                parts.getOrNull(1)?.trim()?.takeIf { it.isNotEmpty() }?.let { state.proxyPinConn = it }
            }
            val image = scene.render(600_000_000L)
            val data = image.encodeToData(EncodedImageFormat.PNG)
                ?: error("PNG 编码失败")
            File(path).absoluteFile.parentFile?.mkdirs()
            File(path).writeBytes(data.bytes)
        }
        println("screenshot: ${File(path).absolutePath} (${width}x$height, ${if (dark) "dark" else "light"})")
    } finally {
        state.dispose()
    }
}
// ---- 截图模式专用脚手架：仅由 runScreenshot 调用；正常 main 不经过这些函数。 ----
// 反射与合成截图只用于无窗口 UI 回归，不是桌面运行时的业务路径。

/** 反射写 internal 属性：Kotlin 会给 internal setter 加模块后缀（如 `setStepScreenWidth$shared`）。 */
private fun setInternal(target: Any, name: String, value: Any?) {
    val setter = "set" + name.replaceFirstChar { it.uppercaseChar() }
    target.javaClass.declaredMethods.firstOrNull { m ->
        (m.name == setter || m.name.startsWith("$setter$")) && m.parameterCount == 1
    }?.apply { isAccessible = true }?.invoke(target, value)
}

/** 截图核对专用：画一张 1080×2376 的假"手机截图"（顶部状态条 + 中部卡片 + 底部按钮）。 */
private fun fakePhoneScreenshot(): String {
    val w = 1080; val h = 2376
    val img = java.awt.image.BufferedImage(w, h, java.awt.image.BufferedImage.TYPE_INT_RGB)
    val g = img.createGraphics()
    g.color = java.awt.Color(0xF7, 0xF8, 0xFA); g.fillRect(0, 0, w, h)
    g.color = java.awt.Color(0xD9, 0x2C, 0x2C); g.fillRect(0, 0, w, 120)
    g.color = java.awt.Color(0x25, 0x63, 0xEB); g.fillRect(60, 400, w - 120, 700)
    g.color = java.awt.Color(0x15, 0x80, 0x3D); g.fillRect(60, 1400, w - 120, 300)
    g.color = java.awt.Color(0xB4, 0x53, 0x09); g.fillRect(60, 1900, w - 120, 220)
    g.dispose()
    val out = java.io.ByteArrayOutputStream()
    javax.imageio.ImageIO.write(img, "png", out)
    return java.util.Base64.getEncoder().encodeToString(out.toByteArray())
}

/** 截图核对专用：与假截图对应的几个可点/普通布局框。 */
private fun fakeLayoutNodes(): List<com.autojs6.studio.model.LayoutNode> = listOf(
    com.autojs6.studio.model.LayoutNode(0, "android.widget.FrameLayout", "", "", "", false, 0, 0, 1080, 2376),
    com.autojs6.studio.model.LayoutNode(1, "android.widget.TextView", "立即领取", "", "id/claim", true, 60, 1400, 1020, 1700),
    com.autojs6.studio.model.LayoutNode(1, "android.widget.TextView", "查看详情", "", "id/detail", true, 60, 1900, 1020, 2120),
    com.autojs6.studio.model.LayoutNode(1, "android.widget.ImageView", "", "", "", false, 60, 400, 1020, 1100)
)

fun main() {
    System.getenv("A6STUDIO_SCREENSHOT")?.takeIf { it.isNotBlank() }?.let { out ->
        runScreenshot(out)
        return
    }
    application {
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
    // Java 9+ 的 AWT 坐标已经是逻辑像素（HiDPI 缩放由 JDK 处理），Compose 的窗口 dp 与之一一对应；
    // 旧代码再除一次 defaultTransform.scale，在 150% 缩放的屏上窗口只剩约一半大小。
    // 另外要扣掉任务栏/Dock（screen insets），否则窗口居中后底边会压在任务栏下面。
    val bounds = screen.bounds
    val insets = java.awt.Toolkit.getDefaultToolkit().getScreenInsets(screen)
    val usableW = (bounds.width - insets.left - insets.right).coerceAtLeast(1)
    val usableH = (bounds.height - insets.top - insets.bottom).coerceAtLeast(1)
    val wPx = (usableW * 0.80).toInt()
    val hPx = (usableH * 0.80).toInt()
    val widthDp = wPx.dp
    val heightDp = hPx.dp
    val windowX = bounds.x + insets.left + (usableW - wPx) / 2
    val windowY = bounds.y + insets.top + (usableH - hPx) / 2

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
        androidx.compose.runtime.DisposableEffect(window) {
            platform.ownerFrame = window
            onDispose { if (platform.ownerFrame === window) platform.ownerFrame = null }
        }
        window.minimumSize = java.awt.Dimension(1024, 680)
        StudioTheme(style = if (state.themeMode.resolveDark()) DesktopDarkStyle else DesktopStyle) {
            StudioApp(state)
        }
    }
    }
}
