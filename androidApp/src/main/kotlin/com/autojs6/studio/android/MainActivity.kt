package com.autojs6.studio.android

import com.autojs6.studio.ui.*

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.flow.distinctUntilChanged
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Surface
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.autojs6.studio.ui.AndroidColors
import com.autojs6.studio.ui.AndroidStyle
import com.autojs6.studio.ui.Palette
import com.autojs6.studio.ui.StudioApp
import com.autojs6.studio.ui.StudioColors
import com.autojs6.studio.ui.StudioStyle
import com.autojs6.studio.ui.StudioTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream

/**
 * Android host. The same Compose UI as desktop; only storage, clipboard and the file pickers
 * differ. Files are exchanged through the Storage Access Framework so no runtime permission
 * is required on any supported API level.
 */
class MainActivity : ComponentActivity() {

    private val vm: StudioViewModel by viewModels()

    /** The Activity is the only thing that can launch a file picker, so it registers itself here. */
    private val safHost = object : SafBridge.Host {
        override fun launchOpen(mimes: Array<String>) { openLauncher.launch(mimes) }
        override fun launchSave(suggestedName: String) { saveLauncher.launch(suggestedName) }
    }

    private val notifPermLauncher = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestPermission()
    ) { /* 拒绝也不影响前台服务启动，只是通知不显示 */ }

    /**
     * 通知权限只在真正要用前台服务（保活 / 悬浮控制条）之前申请，每个进程最多申请一次。
     * 以前是一打开应用就弹，用户还没看到界面就先被要权限；而前台服务并不依赖它——
     * 没有这个权限时服务照常运行，只是通知不显示，所以拒绝也不影响启动。
     */
    private fun ensureNotificationPermission() {
        if (notifPermAsked || Build.VERSION.SDK_INT < 33 ||
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        ) return
        notifPermAsked = true
        notifPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    private val openLauncher = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) { SafBridge.onOpenResult(com.autojs6.studio.platform.OpenFileResult.Cancelled); return@registerForActivityResult }
        val appCtx = applicationContext
        vm.state.scope.launch(Dispatchers.IO) {
            val read = runCatching { readSharedText(appCtx, uri) }
            val name = SafBridge.displayName(appCtx, uri) ?: "project.json"
            val result = read.fold(
                onSuccess = { com.autojs6.studio.platform.OpenFileResult.Opened(name, it) },
                onFailure = { com.autojs6.studio.platform.OpenFileResult.Failed(it.message ?: "读取文件失败") }
            )
            withContext(Dispatchers.Main) {
                SafBridge.onOpenResult(result)
            }
        }
    }

    /** 读取通过文件选择器、「用其他应用打开」或分享递进来的文本；超过 10MB 直接拒绝。在 IO 线程上调用。 */
    private fun readSharedText(appCtx: android.content.Context, uri: android.net.Uri): String =
        appCtx.contentResolver.openInputStream(uri)?.use { input ->
            val out = ByteArrayOutputStream()
            val buf = ByteArray(8192)
            var total = 0
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                total += n
                if (total > MAX_OPEN_BYTES) throw java.io.IOException("文件超过 10MB 上限")
                out.write(buf, 0, n)
            }
            out.toString(Charsets.UTF_8.name())
        } ?: throw java.io.IOException("无法打开文件输入流")

    /**
     * 「用其他应用打开」一个 .js / 工程文件，或把一段文本「分享」到 Studio（比如 AutoJs6 插件页导出的连接配置）：
     * 按内容判断是工程、MCP 连接配置还是脚本再导入。只在真正打开 / 分享的那一刻处理一次——
     * 处理完把 action 清掉，转屏重建拿到同一个 Intent 时不会又导入一遍。
     */
    private fun intakeFromIntent(intent: android.content.Intent?) {
        intent ?: return
        val state = vm.state
        when (intent.action) {
            android.content.Intent.ACTION_VIEW -> {
                val uri = intent.data ?: return
                intent.action = null
                val appCtx = applicationContext
                state.scope.launch(Dispatchers.IO) {
                    val read = runCatching { readSharedText(appCtx, uri) }
                    val name = SafBridge.displayName(appCtx, uri) ?: uri.lastPathSegment ?: "打开的文件"
                    withContext(Dispatchers.Main) {
                        read
                            .onSuccess { openIncoming(name, it) }
                            .onFailure { state.toast("读取文件失败：${it.message ?: "未知原因"}") }
                    }
                }
            }
            android.content.Intent.ACTION_SEND -> {
                val text = intent.getStringExtra(android.content.Intent.EXTRA_TEXT) ?: return
                intent.action = null
                openIncoming(intent.getStringExtra(android.content.Intent.EXTRA_SUBJECT) ?: "分享的文本", text)
            }
        }
    }

    private fun openIncoming(name: String, content: String) {
        val state = vm.state
        // 首次启动时「快速开始」正盖在画布上：先让它让开，回到画布，导入的结果才看得见。
        state.dismissGuide()
        state.mobileSheet = MobileSheet.CANVAS
        state.scope.launch { state.openIncoming(name, content, "分享") }
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        intakeFromIntent(intent)
    }

    private val saveLauncher = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.CreateDocument("text/plain")
    ) { uri ->
        if (uri == null) { SafBridge.onSaveResult(com.autojs6.studio.platform.SaveFileResult.Cancelled); return@registerForActivityResult }
        // Writing happens off the main thread using applicationContext so rotation cannot drop it.
        val appCtx = applicationContext
        vm.state.scope.launch(Dispatchers.IO) {
            val wrote = SafBridge.writePendingTo(appCtx, uri)
            val displayName = SafBridge.displayName(appCtx, uri)
            val result = if (wrote) {
                com.autojs6.studio.platform.SaveFileResult.Saved(displayName ?: "已保存文件")
            } else {
                com.autojs6.studio.platform.SaveFileResult.Failed("写入目标文件失败")
            }
            withContext(Dispatchers.Main) {
                SafBridge.onSaveResult(result)
            }
        }
    }

    private companion object {
        const val MAX_OPEN_BYTES = 10 * 1024 * 1024
        /** 进程内只申请一次通知权限；放在 companion 里，转屏重建 Activity 后不会再弹。 */
        var notifPermAsked = false
    }

    override fun onStop() {
        // 进程可能在后台被直接杀掉、dispose 不会执行：离开前台时把防抖窗口里的编辑落盘。
        // 编码/写盘/等锁放到 IO 线程，避免大工程在 onStop 阻塞主线程导致 ANR。
        vm.state.scope.launch(Dispatchers.IO) { vm.state.flushSave() }
        super.onStop()
    }

    override fun onDestroy() {
        SafBridge.detach(safHost)
        // StudioRuntime.state 由 StudioViewModel.onCleared 解绑；这里置空会让存活的悬浮条在转屏后失灵。
        super.onDestroy()
    }

    /** 已请求悬浮窗权限，等用户从系统授权页回来后再真正启动。 */
    private var pendingFloatingBar = false

    /**
     * 开关悬浮控制条。
     *
     * 没有「显示在其他应用上层」权限时先跳授权页，并抛错让共享状态回写成关闭，
     * 避免界面上开关是开的、实际却没有悬浮条。服务真正创建成功/失败由
     * [FloatingControlService] 通过 `markFloatingBarRunning` 异步回写，这里不做乐观更新。
     */
    private fun applyFloatingBar(on: Boolean) {
        if (!on) {
            pendingFloatingBar = false
            if (!FloatingControlService.stop(this)) {
                throw IllegalStateException("系统拒绝停止悬浮条服务")
            }
            return
        }
        if (!android.provider.Settings.canDrawOverlays(this)) {
            pendingFloatingBar = true
            startActivity(
                android.content.Intent(
                    android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    android.net.Uri.parse("package:$packageName")
                )
            )
            throw IllegalStateException("需要「显示在其他应用上层」权限，已打开授权页，授权后会自动开启")
        }
        ensureNotificationPermission()
        if (!FloatingControlService.start(this)) {
            throw IllegalStateException("系统拒绝启动悬浮条前台服务")
        }
    }

    override fun onResume() {
        super.onResume()
        val canOverlay = android.provider.Settings.canDrawOverlays(this)
        if (pendingFloatingBar && canOverlay) {
            pendingFloatingBar = false
            // 启动结果由服务回报，成功才显示开启；系统当场拒绝则明确写回失败。
            ensureNotificationPermission()
            if (!FloatingControlService.start(this)) {
                vm.state.markFloatingBarRunning(false, "悬浮条开启失败：系统拒绝启动前台服务")
            }
        } else if (FloatingControlService.running && !canOverlay) {
            // 用户可能在系统设置里撤销了悬浮窗权限：系统只会隐藏已有悬浮窗，
            // 不会销毁服务，running 仍是 true。回到前台时主动收口，避免 UI 一直显示开启。
            FloatingControlService.stop(this)
            vm.state.markFloatingBarRunning(false, "悬浮条已关闭：悬浮窗权限已被撤销")
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // 必须在 snapshotFlow 之外先创建 ViewModel：其 init 会写 Compose 状态，
        // 若首次访问发生在 snapshotFlow 的只读快照内会抛 IllegalStateException 导致闪退。
        val studioState = vm.state
        // 悬浮控制条和 Activity 共用同一份状态：登记进来，服务才能读到桥接配置。
        StudioRuntime.state = studioState
        studioState.onFloatingBarToggle = { on -> applyFloatingBar(on) }
        // Activity 重建（配置变更或从后台回来）时以服务实际存活状态为准：
        // 服务还在就把开关恢复成开启，避免 UI 显示关闭但悬浮条实际还在。
        if (FloatingControlService.running) {
            studioState.markFloatingBarRunning(true, "悬浮条已开启：切到别的 App 也能控制目标设备")
        }
        // 保活只在一处管：随真实运行态（分步搭建/AI控机/真机脚本运行）统一启停。忙碌总由前台操作触发，此时启动前台服务不受后台限制。
        lifecycleScope.launch {
            snapshotFlow { studioState.stepBusy || studioState.aiAgentRunning || studioState.running }
                .distinctUntilChanged()
                .collect { busy ->
                    if (busy) {
                        ensureNotificationPermission()
                        // 启动失败（如后台启动前台服务受限）要明确告诉用户：否则界面看似在跑，
                        // 采集到一半进程被系统回收，状态与结果全丢。
                        if (!KeepAliveService.start(this@MainActivity)) {
                            studioState.toast("采集保活启动失败：系统未允许前台服务，采集期间后台可能被回收")
                        }
                    } else {
                        KeepAliveService.stop(this@MainActivity)
                    }
                }
        }
        enableEdgeToEdge()
        SafBridge.attach(safHost)
        // 从文件管理器「用其他应用打开」、或从别的应用「分享」进来的内容。
        intakeFromIntent(intent)

        // Build a StudioStyle for Android.
        // On Android 12+ (API 31+) pull the system dynamic palette and map it onto StudioColors
        // so the app feels native to the user's wallpaper colour.
        // Below Android 12 use the fixed Material You purple fallback (AndroidColors).
        fun buildAndroidStyle(dark: Boolean): StudioStyle = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val dyn = if (dark) dynamicDarkColorScheme(this) else dynamicLightColorScheme(this)
            // 语义色（成功/警告/错误/信息）在暗色表面上要换成暗色变体，否则对比度掉到 4.5:1 以下。
            val semantic = if (dark) AndroidDarkColors else AndroidColors
            val dynColors = StudioColors(
                bg         = if (dark) dyn.surfaceContainerLowest else dyn.surfaceContainerLow,
                panel      = if (dark) dyn.surfaceContainer else dyn.surfaceContainerLowest,
                panelAlt   = dyn.surfaceVariant,
                border     = dyn.outline,
                borderSoft = dyn.outlineVariant,
                text       = dyn.onSurface,
                textDim    = dyn.onSurfaceVariant,
                accent     = dyn.primary,
                onAccent   = dyn.onPrimary,
                ok         = semantic.ok,
                warn       = semantic.warn,
                err        = semantic.err,
                info       = semantic.info,
                codeBg     = dyn.surfaceContainer,
                codeHl     = dyn.primaryContainer,
                scrim      = if (dark) AndroidDarkColors.scrim else AndroidColors.scrim,
                card       = if (dark) dyn.surfaceContainerHigh else dyn.surfaceContainerLowest,
                isDark     = dark,
            )
            AndroidStyle.copy(colors = dynColors)
        } else {
            if (dark) AndroidDarkStyle else AndroidStyle
        }

        setContent {
            // State lives in the ViewModel: rotation / dark-mode / font-size changes keep the
            // project, undo stack, tokens, a running simulation and an open panel.
            val state = vm.state
            val dark = state.themeMode.resolveDark()
            val androidStyle = androidx.compose.runtime.remember(dark) { buildAndroidStyle(dark) }
            StudioTheme(style = androidStyle) {
                Surface(Modifier.fillMaxSize(), color = Palette.bg) {
                    androidx.compose.foundation.layout.Box(Modifier.fillMaxSize().imePadding().padding(0.dp)) {
                        StudioApp(state)
                    }
                }
            }
        }
    }
}
