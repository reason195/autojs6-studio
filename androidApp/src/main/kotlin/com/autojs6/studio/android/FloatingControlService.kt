package com.autojs6.studio.android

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

    override fun onCreate() {
        super.onCreate()
        startForeground(NOTIFICATION_ID, buildNotification())
        if (!Settings.canDrawOverlays(this)) {
            stopSelf()
            return
        }
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        runCatching { showOverlay() }.onFailure {
            Log.w(TAG, "悬浮条创建失败", it)
            stopSelf()
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_NOT_STICKY

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        running = false
        statusJob?.cancel()
        scope?.cancel()
        root?.let { v -> runCatching { wm.removeView(v) } }
        root = null
        statusView = null
        super.onDestroy()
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

        wm.addView(container, lp)
        root = container
        params = lp
        running = true
        watchStatus()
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

        fun start(ctx: Context) {
            runCatching {
                ctx.startForegroundService(Intent(ctx, FloatingControlService::class.java))
            }.onFailure { Log.w(TAG, "悬浮条启动失败", it) }
        }

        fun stop(ctx: Context) {
            runCatching { ctx.stopService(Intent(ctx, FloatingControlService::class.java)) }
                .onFailure { Log.w(TAG, "悬浮条停止失败", it) }
        }
    }
}
