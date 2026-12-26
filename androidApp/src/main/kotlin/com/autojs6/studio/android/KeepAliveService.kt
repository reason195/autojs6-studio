package com.autojs6.studio.android

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log

/**
 * 采集目标 App 期间的轻量前台保活。
 *
 * 实测：在 Studio 里 app_launch 拉起京东这种重应用后，系统会把 Studio 进程回收，
 * 回到 Studio 时状态全丢、采集结果也没了。这里用前台服务把进程钉住，采集结束再关掉。
 * 不做任何网络/后台计算，只是持有前台通知。
 */
class KeepAliveService : Service() {
    override fun onCreate() {
        super.onCreate()
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, "采集保活", NotificationManager.IMPORTANCE_MIN).apply {
                description = "在采集目标 App 期间保持 AutoJs6 Studio 运行"
                setShowBadge(false)
            }
        )
        val n: Notification = Notification.Builder(this, CHANNEL)
            .setContentTitle("AutoJs6 Studio 正在采集目标 App")
            .setContentText("采集完成后会自动结束")
            .setSmallIcon(android.R.drawable.ic_menu_view)
            .setOngoing(true)
            .build()
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startForeground(NOTIFICATION_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            } else {
                startForeground(NOTIFICATION_ID, n)
            }
        }.onFailure {
            Log.w("KeepAliveService", "startForeground 失败，结束服务", it)
            stopSelf()
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_NOT_STICKY

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val CHANNEL = "a6studio_keepalive"
        const val NOTIFICATION_ID = 4101

        /** 启动前台保活；返回 false 表示系统拒绝了启动（例如后台启动前台服务受限）。 */
        fun start(ctx: Context): Boolean = runCatching {
            ctx.startForegroundService(Intent(ctx, KeepAliveService::class.java))
            true
        }.onFailure {
            Log.w("KeepAliveService", "前台保活启动失败", it)
        }.getOrDefault(false)

        /** 停止前台保活；返回 false 表示停止调用本身抛了异常。 */
        fun stop(ctx: Context): Boolean = runCatching {
            ctx.stopService(Intent(ctx, KeepAliveService::class.java))
            true
        }.onFailure {
            Log.w("KeepAliveService", "前台保活停止失败", it)
        }.getOrDefault(false)
    }
}
