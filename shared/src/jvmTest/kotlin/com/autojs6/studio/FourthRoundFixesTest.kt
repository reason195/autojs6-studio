package com.autojs6.studio

import com.autojs6.studio.ai.AgentActionType
import com.autojs6.studio.ai.AgentDecision
import com.autojs6.studio.ai.AgentDeviceDriver
import com.autojs6.studio.ai.AgentObservation
import com.autojs6.studio.ai.AgentScriptRunResult
import com.autojs6.studio.ai.AiDeviceAgentEngine
import com.autojs6.studio.model.ProjectStorage
import com.autojs6.studio.platform.HeadlessPlatform
import com.autojs6.studio.ui.LayoutNode
import com.autojs6.studio.ui.StudioState
import com.autojs6.studio.ui.fetchProxyPinTraffic
import com.autojs6.studio.ui.loadProxyPinHistories
import com.autojs6.studio.ui.refreshQuickControlForeground
import com.autojs6.studio.ui.stepperFetchDeepLinksFromProxyPin
import com.autojs6.studio.ui.testLlmConnection
import io.ktor.client.engine.cio.CIO
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/**
 * 第四轮审查（2026-12-10）：并发收尾。
 * busy 必须在 scope.launch 之前同步置位——launch 只是把协程体排进 Main 队列，
 * 若在协程体内才置位，排队期间的第二次点击照样能穿过守卫，起出两个并发任务。
 * 另含取消透传：driver 抛出的 CancellationException 不得被当成「执行失败」吞掉。
 */
class FourthRoundFixesTest {

    private class MemStorage : ProjectStorage {
        var raw: String? = null
        override fun loadRaw(): String? = raw
        override fun saveRaw(json: String) { raw = json }
        override fun librarySlots(): List<String> = emptyList()
        override fun libraryRead(slot: String): String? = null
        override fun libraryWrite(slot: String, json: String) {}
        override fun libraryDelete(slot: String) {}
    }

    private fun withState(block: (StudioState) -> Unit) = runBlocking(Dispatchers.Main) {
        val state = StudioState(HeadlessPlatform, MemStorage(), CIO).also { it.init() }
        try { block(state) } finally { state.dispose() }
    }

    private fun StudioState.children() = scope.coroutineContext[Job]!!.children.count()

    /** 全程不挂起：协程体一行都没跑，此时守卫只能靠同步置位的 busy。 */
    private fun StudioState.assertSingleLaunch(name: String, busy: () -> Boolean, click: () -> Unit) {
        val before = children()
        click()
        assertTrue(busy(), "$name：busy 必须在 launch 之前同步置位")
        val afterFirst = children()
        assertEquals(before + 1, afterFirst, "$name：第一下应只起一个任务")
        click()
        assertEquals(afterFirst, children(), "$name：连点第二下不得再起任务")
    }

    @Test
    fun busyFlagsAreSetBeforeLaunchAndDuplicateClicksAreIgnored() = withState { s ->
        s.assertSingleLaunch("testLlmConnection", { s.llmTestBusy }) { s.testLlmConnection() }
        s.assertSingleLaunch("loadProxyPinHistories", { s.proxyPinActionBusy }) { s.loadProxyPinHistories() }
        s.assertSingleLaunch("fetchProxyPinTraffic", { s.aiBusy }) { s.fetchProxyPinTraffic() }
        s.assertSingleLaunch("refreshQuickControlForeground", { s.quickControlBusy }) { s.refreshQuickControlForeground() }
        s.assertSingleLaunch("stepperFetchDeepLinksFromProxyPin", { s.stepDeepLinkBusy }) { s.stepperFetchDeepLinksFromProxyPin() }
    }

    @Test
    fun exploreLoopPropagatesCancellationThrownByDriver(): Unit = runBlocking {
        var launches = 0
        val driver = object : AgentDeviceDriver {
            override suspend fun observe(includeScreenshot: Boolean) = AgentObservation(packageName = "com.example.app")
            override suspend fun launchApp(pkg: String): String { launches++; throw CancellationException("用户紧急停止") }
            override suspend fun openDeepLink(url: String) = "ok"
            override suspend fun clickNode(node: LayoutNode?, by: String, value: String, compass: String) = "ok"
            override suspend fun clickXy(x: Int, y: Int) = "ok"
            override suspend fun inputText(node: LayoutNode?, text: String) = "ok"
            override suspend fun swipe(direction: String, screenWidth: Int, screenHeight: Int) = "ok"
            override suspend fun pressKey(key: String) = "ok"
            override suspend fun waitMs(ms: Long) {}
            override suspend fun runScriptAndInspect(jsSource: String, scriptName: String, observeAfterMs: Long) =
                AgentScriptRunResult(ok = true, consoleLog = "")
            override suspend fun stopAllScripts() {}
        }
        assertFailsWith<CancellationException> {
            AiDeviceAgentEngine.runExploreLoop(
                goal = "打开应用",
                driver = driver,
                decideStep = { AgentDecision(action = AgentActionType.LAUNCH_APP, label = "启动", pkg = "com.example.app") },
                maxSteps = 5
            )
        }
        assertEquals(1, launches, "取消必须立即终止探索循环，不得记成失败步骤后继续")
    }
}
