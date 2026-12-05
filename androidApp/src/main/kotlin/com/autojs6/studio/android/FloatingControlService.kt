package com.autojs6.studio.android

import android.app.AppOpsManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.IBinder
import android.provider.Settings
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import com.autojs6.studio.ui.markFloatingBarRunning
import com.autojs6.studio.ui.quickPressKey
import com.autojs6.studio.ui.quickScroll
import com.autojs6.studio.ui.StudioState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * 悬浮控制条：浮在别的 App 上面，用来操作**目标设备**（AutoJs6 那台），
 * 这样在魅族上看别的界面时也能继续按返回/滑动一加，不用切回 Studio。
 *
 * 注意它操作的是远程目标设备，不是本机——本机的触摸由系统自己处理。
 * 悬浮条只借用本机的悬浮窗权限来放按钮。
 */
class FloatingControlService : Service() {

    private lateinit var wm: WindowManager
    private var root: View? = null
    private var statusView: TextView? = null
    private var params: WindowManager.LayoutParams? = null
    private var scope: CoroutineScope? = null
    private var statusJob: Job? = null

    /**
     * 本实例的代号。快速 stop→start 时旧实例的 onDestroy 可能晚于新实例的 onCreate，
     * 只有仍为当前代号的实例才能回写 UI 状态，避免旧实例把新悬浮条标成「已关闭」。
     */
    private var myToken = 0L
    private var appOps: AppOpsManager? = null

    /**
     * 系统设置里撤销悬浮窗权限时，Android 只把窗口设为不可见，不会回调 onDestroy。
     * 监听 appops 变化，撤销瞬间就停掉服务并回写状态，避免 UI 一直显示「已开启」。
     */
    private val overlayOpListener = object : AppOpsManager.OnOpChangedListener {
        override fun onOpChanged(op: String?, packageName: String?) {
            if (op != AppOpsManager.OPSTR_SYSTEM_ALERT_WINDOW) return
            if (packageName != null && packageName != this@FloatingControlService.packageName) return
            if (!Settings.canDrawOverlays(this@FloatingControlService)) {
                report(false, "悬浮条已关闭：悬浮窗权限已被撤销")
                stopSelf()
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        myToken = ++instanceToken
        try {
            startForeground(NOTIFICATION_ID, buildNotification())
            if (!Settings.canDrawOverlays(this)) {
                report(false, "悬浮条开启失败：缺少「显示在其他应用上层」权限")
                stopSelf()
                return
            }
            wm = getSystemService(WINDOW_SERVICE) as WindowManager
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
            showOverlay()
            watchOverlayPermission()
            report(true, "悬浮条已开启：切到别的 App 也能控制目标设备")
        } catch (e: Exception) {
            // 前台服务启动限制、WindowManager 拒绝 addView、通知渠道异常等都在这里收口：
            // 必须把失败回报给 UI，否则开关会停留在「已开启」。
            Log.w(TAG, "悬浮条创建失败", e)
            report(false, "悬浮条开启失败：${e.message ?: e.javaClass.simpleName}")
            stopSelf()
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_NOT_STICKY

    override fun onBind(intent: Intent?): IBinder? = null

    private fun watchOverlayPermission() {
        runCatching {
            appOps = getSystemService(APP_OPS_SERVICE) as AppOpsManager
            appOps?.startWatchingMode(AppOpsManager.OPSTR_SYSTEM_ALERT_WINDOW, packageName, overlayOpListener)
        }.onFailure {
            // 监听失败不阻止悬浮条本身；onResume 里还有一次兜底检查。
            Log.w(TAG, "监听悬浮窗权限失败", it)
        }
    }

    override fun onDestroy() {
        val wasRunning = running
        val isCurrent = myToken != 0L && myToken == instanceToken
        // 旧实例的 onDestroy 可能晚于新实例的 onCreate；只有当前实例能清 running，
        // 否则会把刚启动的新悬浮条标成未运行。
        if (isCurrent) running = false
        runCatching { appOps?.stopWatchingMode(overlayOpListener) }
        appOps = null
        statusJob?.cancel()
        scope?.cancel()
        root?.let { v -> runCatching { wm.removeView(v) } }
        root = null
        statusView = null
        if (isCurrent) {
            // 只有真正显示过悬浮条的实例才回写「已关闭」；创建失败时 running=false，
            // 此时保留 onCreate 里写好的失败原因，不能被「已关闭」覆盖。
            // 权限被撤销时系统只是隐藏窗口，具体原因由宿主 onResume 回写，这里不要覆盖。
            if (wasRunning && Settings.canDrawOverlays(this)) report(false, "悬浮条已关闭")
            instanceToken++ // 让本实例后续回调失效
        }
        super.onDestroy()
    }

    /** 把悬浮条的真实状态回写给共享 UI 状态；已不是当前实例时丢弃。 */
    private fun report(on: Boolean, note: String) {
        if (myToken != 0L && myToken != instanceToken) return
        StudioRuntime.state?.markFloatingBarRunning(on, note)
    }

    // ---- overlay -------------------------------------------------------------

    private fun showOverlay() {
        val pad = dp(6)
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                cornerRadius = dp(14).toFloat()
                setColor(0xF2181B22.toInt())
                setStroke(dp(1), 0x66FFFFFF)
            }
            setPadding(pad, dp(4), pad, dp(4))
        }

        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        row.addView(chip("←") { act("返回") { quickPressKey("back", "返回") } })
        row.addView(chip("⌂") { act("主页") { quickPressKey("home", "主页") } })
        row.addView(chip("▣") { act("最近任务") { quickPressKey("recents", "最近任务") } })
        row.addView(chip("⌃") { act("页面上滑") { quickScroll(false, "页面上滑") } })
        row.addView(chip("⌄") { act("页面下滑") { quickScroll(true, "页面下滑") } })
        row.addView(chip("✕", accent = true) { stopSelf() })

        statusView = TextView(this).apply {
            setTextColor(0xFFB9C2D0.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 8.5f)
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            maxWidth = dp(200)
            text = "控制目标设备"
            setPadding(dp(6), dp(2), dp(6), 0)
        }

        container.addView(row)
        container.addView(statusView)

        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = dp(12)
            y = dp(120)
        }

        // 拖动：按住非按钮区域移动悬浮条
        container.setOnTouchListener(object : View.OnTouchListener {
            private var downX = 0f
            private var downY = 0f
            private var startX = 0
            private var startY = 0
            private var dragging = false

            override fun onTouch(v: View, e: MotionEvent): Boolean {
                when (e.action) {
                    MotionEvent.ACTION_DOWN -> {
                        downX = e.rawX; downY = e.rawY
                        startX = lp.x; startY = lp.y
                        dragging = false
                        return true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val dx = (e.rawX - downX).toInt()
                        val dy = (e.rawY - downY).toInt()
                        if (!dragging && (kotlin.math.abs(dx) > dp(6) || kotlin.math.abs(dy) > dp(6))) dragging = true
                        if (dragging) {
                            lp.x = startX + dx
                            lp.y = startY + dy
                            runCatching { wm.updateViewLayout(container, lp) }
                        }
                        return true
                    }
                    MotionEvent.ACTION_UP -> {
                        return true
                    }
                }
                return false
            }
        })

        // 测试注入点：真机上 addView 抛 BadTokenException / 厂商拦截无法稳定复现，
        // instrumentation 覆盖它来验证这条失败路径确实会收口并停掉服务。
        (overlayAdder ?: { v: View, p: WindowManager.LayoutParams -> wm.addView(v, p) })(container, lp)
        root = container
        params = lp
        // 先确认状态轮询也建好，再标记 running；这样 onCreate 里任何一步抛错都不会
        // 留下「running=true 但悬浮条不存在」的中间态。
        watchStatus()
        running = true
    }

    private fun chip(label: String, accent: Boolean = false, onClick: () -> Unit): TextView =
        TextView(this).apply {
            text = label
            setTextColor(if (accent) 0xFFFF8A80.toInt() else Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            gravity = Gravity.CENTER
            // 6 个按钮要塞进一条窄条：单格 28dp，超了就会被系统裁掉最后几个。
            val size = dp(28)
            minWidth = size
            minHeight = dp(30)
            setPadding(dp(4), 0, dp(4), 0)
            background = GradientDrawable().apply {
                cornerRadius = dp(8).toFloat()
                setColor(0x33FFFFFF)
            }
            isClickable = true
            setOnClickListener { onClick() }
        }

    /** 执行一次控制并刷新底部状态；目标设备没连上时给出人话提示。 */
    private fun act(label: String, block: StudioState.() -> Unit) {
        val state = StudioRuntime.state
        if (state == null) {
            statusView?.text = "Studio 已关闭，先在 Studio 里连接设备"
            return
        }
        statusView?.text = "正在执行：$label…"
        runCatching { state.block() }.onFailure {
            statusView?.text = "$label 失败：${it.message}"
        }
    }

    private fun watchStatus() {
        statusJob?.cancel()
        statusJob = scope?.launch {
            while (isActive) {
                val st = StudioRuntime.state
                statusView?.text = when {
                    st == null -> "Studio 已关闭"
                    st.quickControlStatus.isNotBlank() -> st.quickControlStatus
                    st.quickControlForeground.isNotBlank() -> st.quickControlForeground.replace("\n", " · ")
                    else -> "控制目标设备"
                }
                delay(700)
            }
        }
    }

    private fun buildNotification(): Notification {
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, "悬浮控制条", NotificationManager.IMPORTANCE_LOW).apply {
                description = "悬浮条显示期间保持控制通道可用"
                setShowBadge(false)
            }
        )
        return Notification.Builder(this, CHANNEL)
            .setContentTitle("悬浮控制条已开启")
            .setContentText("可操作目标设备：返回 / 主页 / 最近任务 / 上下滑")
            .setSmallIcon(android.R.drawable.ic_menu_view)
            .setOngoing(true)
            .build()
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    companion object {
        private const val TAG = "FloatingControl"
        private const val CHANNEL = "a6studio_floating"
        private const val NOTIFICATION_ID = 4102

        @Volatile
        var running: Boolean = false
            internal set

        /** 实例代号；见 [myToken]。 */
        @Volatile
        private var instanceToken = 0L

        /** 仅测试使用；null 时走真实的 [WindowManager.addView]。 */
        @Volatile
        internal var overlayAdder: ((View, WindowManager.LayoutParams) -> Unit)? = null

        /**
         * 只负责把启动请求交给系统。返回 false 表示系统当场拒绝（后台启动限制、
         * 缺少前台服务权限等），调用方必须把失败回报给 UI；服务真正创建成功/失败
         * 由 [report] 异步回写。
         */
        fun start(ctx: Context): Boolean = runCatching {
            ctx.startForegroundService(Intent(ctx, FloatingControlService::class.java))
            true
        }.getOrElse {
            Log.w(TAG, "悬浮条启动失败", it)
            false
        }

        /**
         * 返回 false 表示系统调用本身抛错（极少数厂商限制）；服务本来就没在运行时
         * `stopService` 返回 false 不算失败，因此这里只把异常视为失败。
         */
        fun stop(ctx: Context): Boolean = runCatching {
            ctx.stopService(Intent(ctx, FloatingControlService::class.java))
            true
        }.getOrElse {
            Log.w(TAG, "悬浮条停止失败", it)
            false
        }
    }
}
