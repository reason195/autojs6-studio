package com.autojs6.studio.desktop

import com.autojs6.studio.ui.*

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import com.autojs6.studio.bridge.DesktopMcpServer
import com.autojs6.studio.model.DesktopProjectStorage
import com.autojs6.studio.platform.Platform
import com.autojs6.studio.runtime.RhinoRunEngine
import com.autojs6.studio.ui.StudioApp
import com.autojs6.studio.ui.StudioState
import com.autojs6.studio.ui.StudioTheme
import com.autojs6.studio.ui.DesktopStyle
import io.ktor.client.engine.cio.CIO
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.awt.FileDialog
import java.awt.Frame
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection
import java.io.File
import javax.imageio.ImageIO

/**
 * Desktop host: one Compose window, native file dialogs (AWT, no extra dependency), and the
 * Rhino-backed simulator so the exact same UI runs on Windows / macOS / Linux.
 */
private class DesktopPlatform : Platform {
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

    override fun setWindowTitle(title: String) { }
}

fun main() = application {
    val platform = remember { DesktopPlatform() }
    val state = remember {
        StudioState(
            platform = platform,
            storage = DesktopProjectStorage(platform),
            engineFactory = CIO,
            engine = RhinoRunEngine
        ).also { it.init() }
    }
    val mcpServerHolder = remember { arrayOfNulls<DesktopMcpServer>(1) }
    remember(state) {
        state.onToggleLocalMcp = { enable ->
            mcpServerHolder[0]?.let {
                runCatching { it.stop() }
                mcpServerHolder[0] = null
            }
            if (enable) {
                val port = (System.getenv("A6STUDIO_MCP_PORT") ?: System.getProperty("a6studio.mcpPort"))
                    ?.toIntOrNull() ?: 0
                // R-3：MCP 线程等 EDT 必须有上限。EDT 卡住/正在关闭时，HTTP 线程（池里只有 2 个）
                // 不能被永久挂死；超时就抛出，由 DesktopMcpServer 的 catch 转成 JSON-RPC -32603。
                fun <T> onMain(block: () -> T): T = kotlinx.coroutines.runBlocking {
                    kotlinx.coroutines.withTimeout(5_000) {
                        kotlinx.coroutines.withContext(Dispatchers.Main) { block() }
                    }
                }
                // 原先 runCatching 会把 NoClassDefFoundError（打包缺 jdk.httpserver）和
                // BindException 一起静默吞掉（N-M10）；这里分类捕获并把原因显示给用户。
                try {
                    DesktopMcpServer(
                        getProject = { onMain { state.repo.current } },
                        setProject = { p ->
                            onMain {
                                state.applyExternalMcpProject(p)
                            }
                        },
                        port = port,
                        mutateProjectSync = { transform ->
                            onMain {
                                val res = transform(state.repo.current)
                                if (res.accepted) {
                                    state.applyExternalMcpProject(res.project)
                                }
                                res
                            }
                        }
                    ).also {
                        it.start()
                        mcpServerHolder[0] = it
                        state.attachLocalMcpEndpoint(it.endpointUrl, it.authToken)
                    }
                } catch (e: LinkageError) {
                    state.attachLocalMcpEndpoint(null, null)
                    state.toast("本地 MCP 启动失败：运行时缺少 jdk.httpserver 模块（${e::class.simpleName}），请使用新版安装包")
                } catch (e: java.net.BindException) {
                    state.attachLocalMcpEndpoint(null, null)
                    state.toast("本地 MCP 启动失败：端口 $port 已被占用")
                } catch (e: Exception) {
                    state.attachLocalMcpEndpoint(null, null)
                    state.toast("本地 MCP 启动失败：${e.message ?: e::class.simpleName}")
                }
            } else {
                state.attachLocalMcpEndpoint(null, null)
            }
        }
        true
    }

    val widthDp: androidx.compose.ui.unit.Dp
    val heightDp: androidx.compose.ui.unit.Dp
    val windowX: Int
    val windowY: Int
    // Respect A6STUDIO_WIDTH/HEIGHT for smoke-test screenshots; otherwise use 80% of the
    // usable screen area, centred. We read the AWT screen size *outside* Compose so we can
    // pass it to rememberWindowState before the first frame.
    if (System.getenv("A6STUDIO_WIDTH") != null) {
        widthDp  = (System.getenv("A6STUDIO_WIDTH")  ?: "760").toIntOrNull()?.dp ?: 760.dp
        heightDp = (System.getenv("A6STUDIO_HEIGHT") ?: "900").toIntOrNull()?.dp ?: 900.dp
        windowX  = 0; windowY = 0
    } else {
        val screen = java.awt.GraphicsEnvironment.getLocalGraphicsEnvironment()
            .defaultScreenDevice.defaultConfiguration
        // Compose Desktop uses the screen's device-pixel-ratio to convert dp→px internally.
        // Reading the AWT screen size gives us physical pixels; dividing by the same ratio
        // gives logical dp values that Compose will honour without any extra scaling.
        val scale = screen.defaultTransform.scaleX.takeIf { it > 0 } ?: 1.0   // e.g. 1.5 on a 150% HiDPI display
        val scaleY = screen.defaultTransform.scaleY.takeIf { it > 0 } ?: scale
        println("A6STUDIO HiDPI scale=$scale (${screen.bounds.width}x${screen.bounds.height} px)")
        val usable = java.awt.Toolkit.getDefaultToolkit().screenSize
        val wPx = (usable.width  * 0.80).toInt()
        val hPx = (usable.height * 0.80).toInt()
        widthDp  = (wPx  / scale).toInt().dp
        heightDp = (hPx / scaleY).toInt().dp
        windowX  = (((usable.width  - wPx) / 2) / scale).toInt()
        windowY  = (((usable.height - hPx) / 2) / scaleY).toInt()
    }
    val windowState = rememberWindowState(
        width  = widthDp,
        height = heightDp,
        position = androidx.compose.ui.window.WindowPosition(windowX.dp, windowY.dp)
    )

    Window(
        onCloseRequest = {
            // Release the local MCP server, coroutine scope and connection pool before exit.
            runCatching { mcpServerHolder[0]?.stop() }
            state.dispose()
            exitApplication()
        },
        title = "AutoJs6 Studio",
        state = windowState
    ) {
        if (System.getenv("A6STUDIO_WIDTH") == null) {
            window.minimumSize = java.awt.Dimension(1024, 680)
        } else {
            window.minimumSize = java.awt.Dimension(360, 640)
        }

        val shotPath = System.getProperty("a6studio.screenshot") ?: System.getenv("A6STUDIO_SCREENSHOT")
        // Optional pane/action chosen by the smoke test, so one run can cover every screen.
        val shotPane = System.getProperty("a6studio.screenshotPane") ?: System.getenv("A6STUDIO_SCREENSHOT_PANE")
        val shotAction = System.getProperty("a6studio.screenshotAction") ?: System.getenv("A6STUDIO_SCREENSHOT_ACTION")
        val graphicsLayer = rememberGraphicsLayer()

        StudioTheme(style = DesktopStyle) {
            Box(
                Modifier.fillMaxSize().drawWithContent {
                    graphicsLayer.record { this@drawWithContent.drawContent() }
                    drawLayer(graphicsLayer)
                }
            ) {
                StudioApp(state)
            }
        }

        // Layout smoke test: dump the composed window to a PNG, then exit. Capture goes through
        // GraphicsLayer because Skia surfaces render blank when repainted via AWT.
        if (shotPath != null) {
            LaunchedEffect(Unit) {
                shotPane?.let { name ->
                    val pane = runCatching {
                        com.autojs6.studio.ui.Pane.valueOf(name.uppercase())
                    }.getOrNull()
                    if (pane != null) state.showPane(pane)
                }
                when (shotAction) {
                    "template-run" -> {
                        state.applyTemplate(com.autojs6.studio.model.Templates.byId("jdCoupon")!!)
                        delay(300)
                        state.run()
                    }
                    "connect" -> {
                        state.changeBeginnerMode(false)
                        state.showPane(com.autojs6.studio.ui.Pane.DEVICE)
                        state.updateBridgeUrl(
                            System.getenv("A6_MCP_URL").orEmpty()
                        )
                        System.getenv("A6_MCP_TOKEN")?.let { state.updateBridgeToken(it) }
                        delay(400)
                        state.connectDevice()
                        delay(4000)
                    }
                    "addmodule" -> {
                        state.changeBeginnerMode(false)
                        delay(300)
                        // Exactly what the button does, including the name helper.
                        state.repo.addModule(state.repo.nextModuleName())
                        state.commit()
                        delay(600)
                    }
                    "templates" -> state.openTemplates()
                    "quickstart" -> state.openQuickStart()
                    "device-guide" -> {
                        state.showPane(com.autojs6.studio.ui.Pane.DEVICE)
                        state.deviceTab = "guide"
                    }
                    // 截图冒烟：喂一组固定的步骤指示器状态，验证 bus 进度条与 fail 胶囊的渲染
                    "device-guide-busy" -> {
                        state.showPane(com.autojs6.studio.ui.Pane.DEVICE)
                        state.deviceTab = "guide"
                        state.smokeFeedAuto("detect", "3 秒后采集：现在请切到要自动化的 App（保持屏幕亮着）…", busy = true)
                    }
                    "device-guide-fail" -> {
                        state.showPane(com.autojs6.studio.ui.Pane.DEVICE)
                        state.deviceTab = "guide"
                        state.smokeFeedAuto("fail", "❌ 还没连上 AutoJs6：请确认手机端 TCP 服务已启动，再点左侧「连接」页。", busy = false)
                    }
                    "guide" -> state.showGuide = true
                    "run" -> state.run()
                    "tests" -> state.runTests()
                    "audit" -> state.openAudit()
                    "recorder" -> state.openRecorder()
                    // 拾取器要连真机才有数据；截图核对布局时用一份固定样本，避免依赖设备。
                    "picker" -> {
                        state.changeBeginnerMode(false)
                        val body = state.repo.current.root.children["body"].orEmpty()
                        val anchor = body.firstOrNull { it.params.containsKey("value") } ?: body.firstOrNull()
                        val nodes = listOf(
                            com.autojs6.studio.picker.UiNode(
                                0, "android.widget.FrameLayout", left = 0, top = 0, right = 1080, bottom = 2376
                            ),
                            com.autojs6.studio.picker.UiNode(
                                1, "android.widget.TextView", text = "京东金融 · 签到", left = 40, top = 180, right = 640, bottom = 260
                            ),
                            com.autojs6.studio.picker.UiNode(
                                2, "android.widget.Button", text = "立即领取", desc = "领券按钮",
                                left = 120, top = 560, right = 960, bottom = 680, clickable = true
                            ),
                            com.autojs6.studio.picker.UiNode(
                                3, "android.widget.Button", text = "更多任务", left = 120, top = 720, right = 960, bottom = 840, clickable = true
                            ),
                            com.autojs6.studio.picker.UiNode(
                                4, "androidx.recyclerview.widget.RecyclerView", desc = "任务列表",
                                left = 0, top = 900, right = 1080, bottom = 2200, scrollable = true
                            )
                        )
                        // 截图页要一张图才看得出布局；给个本地 PNG 路径塞进去，免得为了截图去连真机。
                        val shotPathEnv = System.getenv("A6STUDIO_PICKER_SHOT").orEmpty()
                        val shot = if (shotPathEnv.isEmpty()) null else runCatching {
                            java.util.Base64.getEncoder().encodeToString(java.io.File(shotPathEnv).readBytes())
                        }.getOrNull()
                        val candidates = listOf(
                            com.autojs6.studio.picker.Candidate("id", "btn_claim", "id(btn_claim)", count = 1, score = 96),
                            com.autojs6.studio.picker.Candidate("text", "立即领取", "text(立即领取)", count = 1, score = 100),
                            com.autojs6.studio.picker.Candidate("textContains", "领取", "textContains(领取)", count = 3, score = 70)
                        )
                        state.previewPicker(com.autojs6.studio.picker.PickerState(
                            target = com.autojs6.studio.picker.PickTarget(
                                blockId = anchor?.id.orEmpty(),
                                paramKey = "value",
                                kind = com.autojs6.studio.picker.PickKind.SELECTOR
                            ),
                            nodes = nodes,
                            selected = nodes[2],
                            candidates = candidates,
                            chosen = candidates[1],
                            meta = "1080x2376 · 5 个节点",
                            view = if (shot != null) com.autojs6.studio.picker.PickerView.SHOT else com.autojs6.studio.picker.PickerView.LIST,
                            shotBase64 = shot,
                            deviceWidth = 1080,
                            deviceHeight = 2376
                        ))
                    }
                }
                delay(if (shotAction == null) 2500 else 4000)
                if (shotAction in setOf("templates", "audit", "recorder", "template-run", "connect")) delay(if (shotAction == "template-run") 5000 else 1200)
                runCatching {
                    val bmp = graphicsLayer.toImageBitmap()
                    ImageIO.write(bmp.toAwtImage(), "png", File(shotPath))
                    println("SCREENSHOT ok=${bmp.width}x${bmp.height} -> $shotPath")
                }.onFailure { println("SCREENSHOT FAILED: $it") }
                delay(200)
                // N-L12：截图冒烟退出前先释放资源，避免 jdk.httpserver 调度线程阻止 JVM 退出
                runCatching { mcpServerHolder[0]?.stop() }
                state.dispose()
                exitApplication()
            }
        }
    }
}