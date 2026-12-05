package com.autojs6.studio.android

import android.app.ActivityManager
import android.content.Context
import android.os.SystemClock
import android.provider.Settings
import android.view.WindowManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * 悬浮条服务的生命周期回归测试。
 *
 * 覆盖真机上难以稳定复现、但每次改动状态同步逻辑都最容易被破坏的三条路径：
 *  1. 有权限 → 服务进入运行态，stop 后退出；
 *  2. 运行中通过 appops 撤销悬浮窗权限 → 服务自己停掉（不再显示「已开启」）；
 *  3. addView 抛异常 → onCreate 收口、服务停止，running 不会残留为 true。
 *
 * 权限用 `appops set` 直接改，不弹系统设置页；因此可以无人值守地跑在模拟器上。
 */
@RunWith(AndroidJUnit4::class)
class FloatingControlServiceTest {

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val ctx: Context = instrumentation.targetContext
    private val pkg = ctx.packageName

    @Before
    fun grantOverlayPermission() {
        FloatingControlService.overlayAdder = null
        setOverlayPermission(true)
        assertTrue("悬浮窗权限未授予成功", waitFor(5_000) { Settings.canDrawOverlays(ctx) })
    }

    @After
    fun cleanUp() {
        FloatingControlService.overlayAdder = null
        FloatingControlService.stop(ctx)
        waitFor(5_000) { !FloatingControlService.running }
        setOverlayPermission(false)
        waitFor(5_000) { !Settings.canDrawOverlays(ctx) }
    }

    @Test
    fun startWithPermission_runsAndStopClearsIt() {
        assertTrue("start() 被系统拒绝", FloatingControlService.start(ctx))
        assertTrue("服务未进入运行态", waitFor(10_000) { FloatingControlService.running })
        assertTrue("服务未真正出现在 ActivityManager 中", waitFor(5_000) { isServiceAlive() })

        assertTrue("stop() 调用失败", FloatingControlService.stop(ctx))
        assertTrue("服务未停止", waitFor(10_000) { !FloatingControlService.running })
        assertTrue("服务进程仍存活", waitFor(5_000) { !isServiceAlive() })
    }

    @Test
    fun revokePermissionWhileRunning_stopsService() {
        assertTrue(FloatingControlService.start(ctx))
        assertTrue("服务未进入运行态", waitFor(10_000) { FloatingControlService.running })

        // 模拟用户在系统设置里关掉「显示在其他应用上层」：只改 appops，不回调 onDestroy。
        setOverlayPermission(false)

        assertTrue("撤销权限后服务未自行停止", waitFor(10_000) { !FloatingControlService.running })
        assertTrue("服务实例仍然存活", waitFor(5_000) { !isServiceAlive() })
        assertFalse("权限已撤销，running 不应残留", FloatingControlService.running)
    }

    @Test
    fun addViewFailure_stopsServiceAndDoesNotMarkRunning() {
        val attempted = CountDownLatch(1)
        FloatingControlService.overlayAdder = { _, _ ->
            attempted.countDown()
            throw WindowManager.BadTokenException("injected by instrumentation test")
        }

        assertTrue("start() 被系统拒绝", FloatingControlService.start(ctx))
        assertTrue(
            "addView 没有被调用（服务可能在 onCreate 更早的位置就失败了）",
            attempted.await(10, TimeUnit.SECONDS)
        )

        assertTrue("addView 失败后服务没有停止", waitFor(5_000) { !isServiceAlive() })
        assertFalse("addView 失败后 running 不应为 true", FloatingControlService.running)
    }

    // ---- helpers -------------------------------------------------------------

    private fun setOverlayPermission(allow: Boolean) {
        val mode = if (allow) "allow" else "ignore"
        // 用 `cmd appops`：部分模拟器镜像里没有独立的 `appops` 可执行文件。
        val cmd = "cmd appops set $pkg SYSTEM_ALERT_WINDOW $mode"
        // 最多重试 3 次：executeShellCommand 是异步启动的，个别镜像上管道不会 EOF，
        // 不能直接 readBytes()（会永久挂住），所以后台读、限时等，再轮询 Settings 确认生效。
        repeat(3) {
            shell(cmd)
            if (waitFor(2_000) { Settings.canDrawOverlays(ctx) == allow }) return
        }
    }

    /** 以 shell 身份执行命令；不依赖 stdout 的 EOF（该镜像上可能永远不关）。 */
    private fun shell(cmd: String) {
        val pfd = instrumentation.uiAutomation.executeShellCommand(cmd)
        val reader = Thread {
            runCatching {
                android.os.ParcelFileDescriptor.AutoCloseInputStream(pfd).use { it.readBytes() }
            }
        }.apply {
            isDaemon = true
            start()
        }
        reader.join(2_000)
        runCatching { pfd.close() }
    }

    private fun isServiceAlive(): Boolean {
        val am = ctx.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        return am.getRunningServices(50).any {
            it.service.className == FloatingControlService::class.java.name
        }
    }

    private fun waitFor(timeoutMs: Long, cond: () -> Boolean): Boolean {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            if (cond()) return true
            Thread.sleep(100)
        }
        return cond()
    }
}
