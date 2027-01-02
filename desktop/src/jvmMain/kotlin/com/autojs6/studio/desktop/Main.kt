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
import com.autojs6.studio.ui.closeUsbTunnel
import com.autojs6.studio.ui.openAudit
import com.autojs6.studio.ui.dismissGuide
import com.autojs6.studio.ui.isWideWorkspace
import com.autojs6.studio.ui.openInspector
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

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.draganddrop.dragAndDropTarget
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.draw.clip
import androidx.compose.ui.Modifier
import androidx.compose.ui.draganddrop.DragAndDropEvent
import androidx.compose.ui.draganddrop.DragAndDropTarget
import androidx.compose.ui.draganddrop.DragData
import androidx.compose.ui.draganddrop.dragData
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.WindowPosition
import com.autojs6.studio.platform.SecretRead
import com.autojs6.studio.platform.SecretStore
import com.autojs6.studio.platform.SecretWrite
import com.autojs6.studio.platform.SingleInstance
import com.autojs6.studio.platform.WindowPlacement
import com.autojs6.studio.security.DesktopSecretCipher
import com.autojs6.studio.security.EncryptedSecretStore
import com.autojs6.studio.ui.Palette
import com.autojs6.studio.ui.openIncoming
import kotlinx.coroutines.launch

/**
 * Desktop host: one Compose window and native AWT file dialogs so the shared Compose UI runs
 * cleanly on Windows / macOS / Linux.
 */
private class DesktopPlatform(
    private val onTitleChange: (String) -> Unit
) : Platform {
    override val name = "desktop"
    override val supportsFileDialogs = true
    /** 「通过 USB 连接」：用 adb forward 把本机端口接到手机上的 MCP Server，不依赖 Wi-Fi。 */
    override val usbBridge = com.autojs6.studio.platform.AdbUsbBridge()

    /** 打包进 jar 的版本号（desktop/build.gradle.kts 写入 manifest）；`gradle run` 时没有，显示为 dev。 */
    override val appVersion: String =
        DesktopPlatform::class.java.`package`?.implementationVersion?.takeIf { it.isNotBlank() } ?: "dev"

    /** 装在用户电脑上的正式版本才在启动后自动查更新；截图模式与测试走 HeadlessPlatform，不会联网。 */
    override val autoCheckUpdates = true

    override fun openUrl(url: String): Boolean = runCatching {
        val desktop = java.awt.Desktop.getDesktop()
        check(desktop.isSupported(java.awt.Desktop.Action.BROWSE)) { "系统没有可用的浏览器" }
        desktop.browse(java.net.URI(url))
        true
    }.getOrDefault(false)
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
        resolve(path)?.let { f ->
            if (isTokenFile(f)) (secretStore.read(path) as? SecretRead.Ok)?.text
            else runCatching { f.readText() }.getOrNull()
        }

    private fun isTokenFile(f: File) = f.name.startsWith(DesktopSecretCipher.TOKEN_FILE_PREFIX)

    override val secretStore: SecretStore = EncryptedSecretStore(
        cipher = DesktopSecretCipher(configDir),
        readRaw = { path -> resolve(path)?.takeIf { it.isFile }?.readText() },
        writeRaw = { path, content ->
            val f = checkNotNull(resolve(path))
            f.parentFile?.mkdirs()
            // 先写后改权限会留下一段人人可读的窗口（常见 umask 022），所以从创建起就只给本人：
            // 0600 临时文件 → 原子改名到目标。
            writeSecret(f, content)
        }
    )

    override fun writeTextFile(path: String, content: String): Boolean = runCatching {
        val f = resolve(path) ?: return false
        if (isTokenFile(f)) return secretStore.write(path, content) != SecretWrite.FAILED
        f.parentFile?.mkdirs()
        writeAtomic(f, content)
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
 *  - `A6STUDIO_SCREENSHOT_PANE=code|run|diag|device|ai|help|screen|properties`
 *  - `A6STUDIO_SCREENSHOT_ACTION=guide|guide-connected|practice|templates|library|audit|recorder|run|step|inspector|commands|flow|starters|review`
 *  - `A6STUDIO_SCREENSHOT_THEME=dark|light`
 *  - `A6STUDIO_SCREENSHOT_FRAMES=1..8`（可选，保存 `-frame0..N.png` 并保留最终路径）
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
            "practice", "inspector" -> {
                state.repo.setProjectDirect(com.autojs6.studio.model.Samples.practiceProject())
                state.repo.select(state.repo.scopeList().first().id)
                state.refreshCode()
                state.recomputeDiag()
            }
            "templates" -> state.openTemplates()
            "commands", "flow", "starters", "review" ->
                setInternal(state, "overlay", com.autojs6.studio.ui.Overlay.valueOf(action.uppercase()))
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
        if (action != "inspector") when (System.getenv("A6STUDIO_SCREENSHOT_PANE")?.trim()?.lowercase()) {
            "properties" -> state.showPane(Pane.PROPERTIES)
            "screen" -> state.showPane(Pane.SCREEN)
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
            scene.render(0).close()
            // 给 LaunchedEffect 里的 Dispatchers.Default 查询（如最近项目）留出落回 UI 状态的时间。
            Thread.sleep(150)
            // UI 核对用：连接灯在没连设备时是灰的/不显示。A6STUDIO_FAKE_CONN=ok,err 可强制两路状态，
            // 用来核对灯的位置与配色（只影响截图进程；放在首帧之后，避免被 30s 心跳覆盖）。
            System.getenv("A6STUDIO_FAKE_CONN")?.split(',')?.let { parts ->
                state.setScreenshotConnectionStates(
                    autojs6 = parts.getOrNull(0)?.trim(),
                    proxyPin = parts.getOrNull(1)?.trim()
                )
            }
            // 先让画布完成布局，再走「编辑属性」的同一入口。Material3 的 Dialog 在后续帧建立锚点并滑入。
            val inspector = action == "inspector"
            if (inspector) state.openInspector(isWideWorkspace(width.dp))
            val frameCount = System.getenv("A6STUDIO_SCREENSHOT_FRAMES")?.toIntOrNull()?.coerceIn(1, 8) ?: 1
            val frameTimes = if (frameCount == 1) listOf(600_000_000L)
            else (0 until frameCount).map { 600_000_000L * it / (frameCount - 1) }
            var nextTick = 0L
            frameTimes.forEachIndexed { index, frameTime ->
                // 即使只保存终帧也要推进动画，避免从首帧直接跳到 600ms 时抽屉还在屏外。
                if (inspector) {
                    while (nextTick < frameTime) {
                        scene.render(nextTick).close()
                        nextTick += 16_000_000L
                    }
                    if (nextTick == frameTime) nextTick += 16_000_000L
                }
                val bytes = scene.render(frameTime).use { image ->
                    image.encodeToData(EncodedImageFormat.PNG)?.use { it.bytes } ?: error("PNG 编码失败")
                }
                val output = if (frameCount == 1) File(path) else {
                    val file = File(path)
                    File(file.parentFile, "${file.nameWithoutExtension}-frame$index.${file.extension}")
                }
                output.absoluteFile.parentFile?.mkdirs()
                output.writeBytes(bytes)
                if (frameCount > 1 && index == frameTimes.lastIndex) File(path).writeBytes(bytes)
            }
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

/** 记住窗口位置用的文件名（相对 ~/.a6studio，DesktopPlatform 会把它限制在配置目录内）。 */
private const val WINDOW_STATE_PATH = "a6studio.window.v1"

/** 默认窗口：主屏幕可用区域的 80%，居中（扣掉任务栏 / Dock，否则底边会压在任务栏下面）。 */
private fun defaultPlacement(): WindowPlacement.Rect {
    val screen = java.awt.GraphicsEnvironment.getLocalGraphicsEnvironment().defaultScreenDevice.defaultConfiguration
    // Java 9+ 的 AWT 坐标已经是逻辑像素（HiDPI 缩放由 JDK 处理），Compose 的窗口 dp 与之一一对应；
    // 旧代码再除一次 defaultTransform.scale，在 150% 缩放的屏上窗口只剩约一半大小。
    val bounds = screen.bounds
    val insets = java.awt.Toolkit.getDefaultToolkit().getScreenInsets(screen)
    val usableW = (bounds.width - insets.left - insets.right).coerceAtLeast(1)
    val usableH = (bounds.height - insets.top - insets.bottom).coerceAtLeast(1)
    val w = (usableW * 0.80).toInt()
    val h = (usableH * 0.80).toInt()
    return WindowPlacement.Rect(
        bounds.x + insets.left + (usableW - w) / 2,
        bounds.y + insets.top + (usableH - h) / 2,
        w, h
    )
}

/** 把拖进来 / 命令行传入 / 别的进程转来的文件交给工程：读取在 IO 线程，导入在界面线程。 */
private fun openFiles(state: StudioState, files: List<String>, source: String) {
    state.scope.launch(Dispatchers.IO) {
        for (path in files) {
            val file = File(path)
            if (!file.isFile) continue
            val text = runCatching { file.readText() }
            withContext(Dispatchers.Main) {
                // 首次启动时「快速开始」正盖在画布上：先让它让开，导入的结果才看得见。
                state.dismissGuide()
                text
                    .onSuccess { state.openIncoming(file.name, it, source) }
                    .onFailure { state.toast("读取文件失败：${file.name}（${it.message ?: it::class.simpleName}）") }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class, ExperimentalComposeUiApi::class)
fun main(args: Array<String>) {
    System.getenv("A6STUDIO_SCREENSHOT")?.takeIf { it.isNotBlank() }?.let { out ->
        runScreenshot(out)
        return
    }
    // 已经开着一份 Studio：把要打开的文件交给它、把它拉到前台，自己退出。两个窗口会同时写
    // ~/.a6studio 里的同一份项目与配置，后保存的盖掉先保存的。
    val instance = when (val claim = SingleInstance.claim(args.toList())) {
        is SingleInstance.Claim.Primary -> claim
        SingleInstance.Claim.HandedOver -> return
        SingleInstance.Claim.Unresponsive -> {
            javax.swing.JOptionPane.showMessageDialog(
                null,
                "AutoJs6 Studio 已经在运行，但没有响应。\n请先关闭它（必要时在任务管理器里结束进程），再重新打开。",
                "AutoJs6 Studio",
                javax.swing.JOptionPane.WARNING_MESSAGE
            )
            return
        }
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
    // 必须放在 remember 里：application {} 这一层会被重组（比如被第二个实例拉到前台时），
    // 普通 var 会跟着重新初始化成空，关闭时就找不到窗口、记不下位置。
    val appWindow = remember { mutableStateOf<Frame?>(null) }

    // 单实例：别的进程带着文件启动时，监听线程收到请求 → 切到界面线程 → 这里拉到前台并打开文件。
    val pendingFiles = remember { mutableStateOf<List<String>>(emptyList()) }
    val frontRequests = remember { mutableStateOf(0) }
    val startupFiles = remember { mutableStateOf(args.filter { File(it).isFile }) }
    DisposableEffect(Unit) {
        instance.onOpenFiles { files ->
            javax.swing.SwingUtilities.invokeLater {
                pendingFiles.value = pendingFiles.value + files
                frontRequests.value = frontRequests.value + 1
            }
        }
        onDispose { instance.close() }
    }

    // 上次关闭时的位置；没有记录、或者那个位置已经落到所有屏幕之外（换了分辨率、拔了显示器）就退回默认。
    val screenAreas = java.awt.GraphicsEnvironment.getLocalGraphicsEnvironment().screenDevices.map { d ->
        val b = d.defaultConfiguration.bounds
        WindowPlacement.Area(b.x, b.y, b.width, b.height)
    }
    val saved = remember { WindowPlacement.parse(platform.readTextFile(WINDOW_STATE_PATH)) }
    val placement = saved?.takeIf { WindowPlacement.isVisibleOn(it, screenAreas) } ?: defaultPlacement()

    val windowState = rememberWindowState(
        width = placement.width.dp,
        height = placement.height.dp,
        position = WindowPosition(placement.x.dp, placement.y.dp)
    )

    Window(
        onCloseRequest = {
            // 最小化时的坐标没有意义，不记；其余情况把这次的位置和大小留给下次。
            appWindow.value?.takeIf { it.extendedState and java.awt.Frame.ICONIFIED == 0 }?.bounds?.let {
                platform.writeTextFile(
                    WINDOW_STATE_PATH,
                    WindowPlacement.encode(WindowPlacement.Rect(it.x, it.y, it.width, it.height))
                )
            }
            state.closeUsbTunnel()
            state.dispose()
            exitApplication()
        },
        title = windowTitle,
        state = windowState
    ) {
        androidx.compose.runtime.DisposableEffect(window) {
            appWindow.value = window
            platform.ownerFrame = window
            onDispose { if (platform.ownerFrame === window) platform.ownerFrame = null }
        }
        window.minimumSize = java.awt.Dimension(1024, 680)

        // 另一个进程带着文件启动：把自己拉到前台（最小化也还原），文件在下面那个 effect 里打开。
        LaunchedEffect(frontRequests.value) {
            if (frontRequests.value > 0) {
                windowState.isMinimized = false
                window.toFront()
                window.requestFocus()
            }
        }
        // 启动参数（「打开方式」、命令行）与别的进程转来的文件统一在这里打开；每个文件只处理一次。
        LaunchedEffect(startupFiles.value, pendingFiles.value) {
            val files = (startupFiles.value + pendingFiles.value).distinct()
            if (files.isNotEmpty()) {
                startupFiles.value = emptyList()
                pendingFiles.value = emptyList()
                openFiles(state, files, "打开的文件")
            }
        }

        // 把文件从资源管理器拖进窗口：.js 脚本 / .a6proj.json 工程 / 导出的 MCP 连接配置都能直接导入。
        var dragging by remember { mutableStateOf(false) }
        val dropTarget = remember {
            object : DragAndDropTarget {
                override fun onStarted(event: DragAndDropEvent) { dragging = true }
                override fun onEnded(event: DragAndDropEvent) { dragging = false }
                override fun onDrop(event: DragAndDropEvent): Boolean {
                    dragging = false
                    val files = (event.dragData() as? DragData.FilesList)
                        ?.let { runCatching { it.readFiles() }.getOrNull() }
                        ?: return false
                    if (files.isEmpty()) return false
                    openFiles(state, files, "拖进来的文件")
                    return true
                }
            }
        }
        Box(
            Modifier.fillMaxSize().dragAndDropTarget(
                shouldStartDragAndDrop = { it.dragData() is DragData.FilesList },
                target = dropTarget
            )
        ) {
            StudioTheme(style = if (state.themeMode.resolveDark()) DesktopDarkStyle else DesktopStyle) {
                StudioApp(state)
            }
            if (dragging) {
                Column(
                    Modifier
                        .fillMaxSize()
                        .padding(28.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(Palette.card.copy(alpha = 0.96f))
                        .border(2.dp, Palette.accent, RoundedCornerShape(16.dp))
                        .padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    BasicText(
                        "松手导入",
                        style = androidx.compose.ui.text.TextStyle(fontSize = 20.sp, fontWeight = FontWeight.SemiBold, color = Palette.text)
                    )
                    BasicText(
                        "支持 .js 脚本、.a6proj.json 工程文件、导出的 MCP 连接配置；当前项目会先存入项目库",
                        style = androidx.compose.ui.text.TextStyle(fontSize = 13.sp, color = Palette.textDim)
                    )
                }
            }
        }
    }
    }
}
