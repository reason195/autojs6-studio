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
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.IBinder
import android.provider.Settings
import android.text.TextUtils
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.autojs6.studio.ui.StudioState
import com.autojs6.studio.ui.markFloatingBarRunning
import com.autojs6.studio.ui.stepperQuickPressKey
import com.autojs6.studio.ui.stepperQuickScroll
import com.autojs6.studio.ui.stepperRecognize
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * 悬浮控制条：浮在别的 App 上面，用来操作**目标设备**（AutoJs6 那台）。
 *
 * 支持「展开面板 ↔ 圆形悬浮球」一键切换、松手贴边与边界防越界、
 * 遥控按键/滑动按需记入「分步搭建」脚本步骤、一键识屏、以及一键返回 Studio。
 */
class FloatingControlService : Service() {

    private lateinit var wm: WindowManager
    private var root: FrameLayout? = null
    private var expandedPanel: LinearLayout? = null
    private var collapsedBall: FrameLayout? = null
    private var collapsedDot: View? = null
    private var statusView: TextView? = null
    private var recordChip: TextView? = null
    private var params: WindowManager.LayoutParams? = null
    private var scope: CoroutineScope? = null
    private var statusJob: Job? = null

    /** 当前是否折叠成圆形悬浮球。 */
    private var collapsed: Boolean = false

    /** 遥控按键与滑动是否同时记入分步搭建步骤。 */
    private var recordToScript: Boolean = true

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
            // 回调发生在 Binder 线程；Compose 状态与 stopSelf 都切回主线程执行。
            android.os.Handler(android.os.Looper.getMainLooper()).post {
                if (!Settings.canDrawOverlays(this@FloatingControlService)) {
                    report(false, "悬浮条已关闭：悬浮窗权限已被撤销")
                    stopSelf()
                }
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
            Log.w(TAG, "监听悬浮窗权限失败", it)
        }
    }

    override fun onDestroy() {
        val wasRunning = running
        val isCurrent = myToken != 0L && myToken == instanceToken
        if (isCurrent) running = false
        runCatching { appOps?.stopWatchingMode(overlayOpListener) }
        appOps = null
        statusJob?.cancel()
        scope?.cancel()
        root?.let { v -> runCatching { wm.removeView(v) } }
        root = null
        expandedPanel = null
        collapsedBall = null
        collapsedDot = null
        statusView = null
        recordChip = null
        if (isCurrent) {
            if (wasRunning && Settings.canDrawOverlays(this)) report(false, "悬浮条已关闭")
            instanceToken++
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

        val container = FrameLayout(this)

        // 1) 展开态悬浮控制面板：顶栏（拖动/状态/折叠/关闭）+ 分隔线 + 遥控排 + 录制与联动排
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            minimumWidth = panelTargetWidthPx()
            background = GradientDrawable().apply {
                cornerRadius = dp(16).toFloat()
                setColor(0xF20D1117.toInt())
                setStroke(dp(1), 0x4D5896FF.toInt())
            }
            elevation = dp(8).toFloat()
            setPadding(dp(10), dp(8), dp(10), dp(9))
        }

        // 顶栏（按住整条顶栏均可拖动）
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(6))
        }

        val badge = TextView(this).apply {
            text = "A6"
            setTextColor(0xFF0B1220.toInt())
            setTypeface(null, Typeface.BOLD)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(0xFF5896FF.toInt())
            }
            layoutParams = LinearLayout.LayoutParams(dp(22), dp(22)).apply {
                marginEnd = dp(7)
            }
            setOnClickListener { toggleCollapsed() }
        }

        statusView = TextView(this).apply {
            setTextColor(0xFFD6DCE8.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
            isSingleLine = true
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            includeFontPadding = false
            val connected = StudioRuntime.state?.let { it.deviceStatusLevel == "ok" || it.deviceInfo != null } == true
            text = if (connected) "已连接 · 控制目标设备" else "控制目标设备"
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(6)
            }
        }

        val collapseBtn = TextView(this).apply {
            text = "● 缩点"
            setTextColor(0xFFE8EDF6.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                cornerRadius = dp(7).toFloat()
                setColor(0x28FFFFFF)
            }
            setPadding(dp(7), 0, dp(7), 0)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(24)).apply {
                marginStart = dp(4)
            }
            isClickable = true
            setOnClickListener { toggleCollapsed() }
        }
        val closeBtn = headerIcon("✕", danger = true) { stopSelf() }

        header.addView(badge)
        header.addView(statusView)
        header.addView(collapseBtn)
        header.addView(closeBtn)

        val divider = View(this).apply {
            setBackgroundColor(0x1FFFFFFF)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1).apply {
                bottomMargin = dp(6)
            }
        }

        // 第一排：设备遥控（返回 / 主页 / 最近 / 上滑 / 下滑）
        val navRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        navRow.addView(navButton("←", "返回") {
            act("返回") { stepperQuickPressKey("back", "返回", recordToScript = recordToScript) }
        })
        navRow.addView(navButton("⌂", "主页") {
            act("主页") { stepperQuickPressKey("home", "主页", recordToScript = recordToScript) }
        })
        navRow.addView(navButton("▣", "最近") {
            act("最近任务") { stepperQuickPressKey("recents", "最近任务", recordToScript = recordToScript) }
        })
        navRow.addView(navButton("↑", "上滑") {
            act("页面上滑") { stepperQuickScroll(false, "页面上滑", recordToScript = recordToScript) }
        })
        navRow.addView(navButton("↓", "下滑", last = true) {
            act("页面下滑") { stepperQuickScroll(true, "页面下滑", recordToScript = recordToScript) }
        })

        // 第二排：录制开关 + 一键识屏 + 返回工作台
        val actionRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(6), 0, 0)
        }
        val recBtn = actionChip("● 记步骤", active = true) {
            recordToScript = !recordToScript
            refreshRecordChip()
        }
        recordChip = recBtn
        actionRow.addView(recBtn)
        actionRow.addView(actionChip("◎ 识屏") {
            act("识别页面") { stepperRecognize() }
        })
        actionRow.addView(actionChip("↩ 回工作台", last = true) {
            bringStudioToFront()
        })

        panel.addView(header)
        panel.addView(divider)
        panel.addView(navRow)
        panel.addView(actionRow)

        // 2) 折叠态极简圆点：20dp 贴边半透明发光小圆点（外层 36dp 易点热区），拖动贴边、轻点展开
        val dot = View(this).apply {
            background = buildDotBackground()
            elevation = dp(4).toFloat()
            layoutParams = FrameLayout.LayoutParams(dp(20), dp(20), Gravity.CENTER)
        }
        val ball = FrameLayout(this).apply {
            layoutParams = FrameLayout.LayoutParams(dp(36), dp(36))
            visibility = View.GONE
            addView(dot)
        }

        container.addView(panel)
        container.addView(ball)

        // 拖动绑定：展开态按住顶栏或空白区域拖动；折叠态拖动小圆点且松手贴边，轻点展开
        attachDrag(header, container, lp, snapToEdge = false)
        attachDrag(panel, container, lp, snapToEdge = false)
        attachDrag(ball, container, lp, snapToEdge = true, onTap = { toggleCollapsed() })

        // 测试注入点：真机上 addView 抛 BadTokenException / 厂商拦截无法稳定复现，
        // instrumentation 覆盖它来验证这条失败路径确实会收口并停掉服务。
        (overlayAdder ?: { v: View, p: WindowManager.LayoutParams -> wm.addView(v, p) })(container, lp)
        root = container
        expandedPanel = panel
        collapsedBall = ball
        collapsedDot = dot
        params = lp
        refreshRecordChip()
        watchStatus()
        running = true
    }

    private fun buildDotBackground(): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        setColor(if (recordToScript) 0xCC34C77B.toInt() else 0xCC5896FF.toInt())
        setStroke(dp(2), 0xE6FFFFFF.toInt())
    }

    private fun toggleCollapsed() {
        collapsed = !collapsed
        expandedPanel?.visibility = if (collapsed) View.GONE else View.VISIBLE
        collapsedBall?.visibility = if (collapsed) View.VISIBLE else View.GONE
        collapsedDot?.background = buildDotBackground()
        val lp = params ?: return
        val v = root ?: return
        clampPosition(lp, snapToEdge = collapsed)
        runCatching { wm.updateViewLayout(v, lp) }
    }

    private fun refreshRecordChip() {
        val chip = recordChip ?: return
        chip.text = if (recordToScript) "● 记步骤" else "○ 仅控制"
        chip.setTextColor(if (recordToScript) 0xFF7BE8B0.toInt() else 0xFFB8C0CE.toInt())
        chip.background = GradientDrawable().apply {
            cornerRadius = dp(9).toFloat()
            setColor(if (recordToScript) 0x3334B578 else 0x26FFFFFF)
            if (recordToScript) setStroke(dp(1), 0x8052C48A.toInt())
        }
        collapsedDot?.background = buildDotBackground()
    }

    private fun bringStudioToFront() {
        runCatching {
            val intent = Intent(this, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
            }
            startActivity(intent)
        }.onFailure {
            statusView?.text = "返回 Studio 失败：${it.message}"
        }
    }

    private fun attachDrag(
        target: View,
        overlayRoot: View,
        lp: WindowManager.LayoutParams,
        snapToEdge: Boolean,
        onTap: (() -> Unit)? = null
    ) {
        target.setOnTouchListener(object : View.OnTouchListener {
            private var downX = 0f
            private var downY = 0f
            private var startX = 0
            private var startY = 0
            private var dragging = false

            override fun onTouch(v: View, e: MotionEvent): Boolean {
                when (e.action) {
                    MotionEvent.ACTION_DOWN -> {
                        downX = e.rawX
                        downY = e.rawY
                        startX = lp.x
                        startY = lp.y
                        dragging = false
                        return true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val dx = (e.rawX - downX).toInt()
                        val dy = (e.rawY - downY).toInt()
                        if (!dragging && (abs(dx) > dp(6) || abs(dy) > dp(6))) dragging = true
                        if (dragging) {
                            lp.x = startX + dx
                            lp.y = startY + dy
                            clampPosition(lp, snapToEdge = false)
                            runCatching { wm.updateViewLayout(overlayRoot, lp) }
                        }
                        return true
                    }
                    MotionEvent.ACTION_UP -> {
                        if (dragging) {
                            clampPosition(lp, snapToEdge = snapToEdge)
                            runCatching { wm.updateViewLayout(overlayRoot, lp) }
                        } else {
                            onTap?.invoke()
                        }
                        return true
                    }
                }
                return false
            }
        })
    }

    /** 根据屏幕宽度计算展开面板的安全宽度，避免窄屏越界。 */
    private fun panelTargetWidthPx(): Int {
        val available = (resources.displayMetrics.widthPixels - dp(16)).coerceAtLeast(dp(180))
        return dp(268).coerceAtMost(available)
    }

    /** 限制悬浮窗停留在屏幕安全区内；缩成小圆点时松手紧贴左/右边。 */
    private fun clampPosition(lp: WindowManager.LayoutParams, snapToEdge: Boolean) {
        val dm = resources.displayMetrics
        val margin = if (collapsed) dp(2) else dp(8)
        val estWidth = if (collapsed) dp(36) else (expandedPanel?.width?.takeIf { it > 0 } ?: panelTargetWidthPx())
        val estHeight = if (collapsed) dp(36) else (expandedPanel?.height?.takeIf { it > 0 } ?: dp(122))
        val maxX = (dm.widthPixels - estWidth - margin).coerceAtLeast(margin)
        val minY = dp(24)
        val maxY = (dm.heightPixels - estHeight - dp(36)).coerceAtLeast(minY)
        lp.x = lp.x.coerceIn(margin, maxX)
        lp.y = lp.y.coerceIn(minY, maxY)
        if (snapToEdge) {
            val mid = dm.widthPixels / 2
            lp.x = if (lp.x + estWidth / 2 < mid) margin else maxX
        }
    }

    private fun headerIcon(label: String, danger: Boolean = false, onClick: () -> Unit): TextView =
        TextView(this).apply {
            text = label
            setTextColor(if (danger) 0xFFFF8A80.toInt() else 0xFFD0D6E2.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                cornerRadius = dp(7).toFloat()
                setColor(if (danger) 0x33FF6B6B else 0x24FFFFFF)
            }
            layoutParams = LinearLayout.LayoutParams(dp(26), dp(24)).apply {
                marginStart = dp(5)
            }
            isClickable = true
            setOnClickListener { onClick() }
        }

    private fun navButton(icon: String, sub: String, last: Boolean = false, onClick: () -> Unit): LinearLayout =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                cornerRadius = dp(10).toFloat()
                setColor(0x1FFFFFFF)
            }
            layoutParams = LinearLayout.LayoutParams(0, dp(38), 1f).apply {
                if (!last) marginEnd = dp(5)
            }
            addView(TextView(context).apply {
                text = icon
                setTextColor(Color.WHITE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                gravity = Gravity.CENTER
                includeFontPadding = false
            })
            addView(TextView(context).apply {
                text = sub
                setTextColor(0xFFB4BDCC.toInt())
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 9f)
                maxLines = 1
                gravity = Gravity.CENTER
                includeFontPadding = false
            })
            isClickable = true
            setOnClickListener { onClick() }
        }

    private fun actionChip(
        label: String,
        active: Boolean = false,
        last: Boolean = false,
        onClick: () -> Unit
    ): TextView = TextView(this).apply {
        text = label
        setTextColor(if (active) 0xFF7BE8B0.toInt() else 0xFFF2F5FA.toInt())
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
        isSingleLine = true
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
        gravity = Gravity.CENTER
        setPadding(dp(6), dp(5), dp(6), dp(5))
        background = GradientDrawable().apply {
            cornerRadius = dp(9).toFloat()
            setColor(if (active) 0x3334B578 else 0x22FFFFFF)
        }
        layoutParams = LinearLayout.LayoutParams(0, dp(30), 1f).apply {
            if (!last) marginEnd = dp(5)
        }
        isClickable = true
        setOnClickListener { onClick() }
    }

    /** 执行一次控制并刷新顶部状态；目标设备没连上时给出人话提示。 */
    private fun act(label: String, block: StudioState.() -> Unit) {
        val state = StudioRuntime.state
        if (state == null) {
            statusView?.text = "Studio 已关闭，先在 Studio 里连接设备"
            return
        }
        statusView?.text = "执行中：$label…"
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
                    st.quickControlStatus.isNotBlank() && !st.quickControlStatus.startsWith("准备就绪") ->
                        st.quickControlStatus
                    st.stepTargetApp.isNotBlank() ->
                        "${st.stepTargetApp} · 已录 ${st.stepEntries.size} 步"
                    st.deviceInfo != null ->
                        "${st.deviceInfo?.model?.ifBlank { "已连接设备" }} · 已录 ${st.stepEntries.size} 步"
                    st.quickControlForeground.isNotBlank() ->
                        st.quickControlForeground.replace("\n", " · ")
                    else -> "控制目标设备 · 已录 ${st.stepEntries.size} 步"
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
            .setContentText("支持遥控设备、记入步骤、识屏与悬浮球折叠")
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

        fun start(ctx: Context): Boolean = runCatching {
            ctx.startForegroundService(Intent(ctx, FloatingControlService::class.java))
            true
        }.getOrElse {
            Log.w(TAG, "悬浮条启动失败", it)
            false
        }

        fun stop(ctx: Context): Boolean = runCatching {
            ctx.stopService(Intent(ctx, FloatingControlService::class.java))
            true
        }.getOrElse {
            Log.w(TAG, "悬浮条停止失败", it)
            false
        }
    }
}
