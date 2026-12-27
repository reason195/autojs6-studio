package com.autojs6.studio

import com.autojs6.studio.bridge.DeviceInfo
import com.autojs6.studio.model.*
import com.autojs6.studio.platform.HeadlessPlatform
import com.autojs6.studio.platform.Platform
import com.autojs6.studio.runtime.*
import com.autojs6.studio.ui.*
import com.sun.net.httpserver.HttpServer
import io.ktor.client.engine.cio.CIO
import java.net.InetSocketAddress
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.*
import kotlin.test.*

/** 只记录传入模拟 MCP 的源码及文件操作，不执行任何脚本。 */
class DeviceWorkflowIntegrationTest {
    private class Device(val model: String = "Test A") : AutoCloseable {
        private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val url = "http://127.0.0.1:${server.address.port}/mcp"
        val sources = CopyOnWriteArrayList<String>()
        val tools = CopyOnWriteArrayList<String>()
        val writes = CopyOnWriteArrayList<JsonObject>()
        @Volatile var remote = "old"
        @Volatile var failRead = false
        @Volatile var failRun = false
        @Volatile var entries = "[]"

        init {
            server.createContext("/mcp") { ex ->
                ex.use {
                    val request = Json.parseToJsonElement(ex.requestBody.readBytes().decodeToString()).jsonObject
                    val params = request["params"]?.jsonObject
                    val tool = params?.get("name")?.jsonPrimitive?.content
                    val args = params?.get("arguments")?.jsonObject ?: buildJsonObject {}
                    if (tool != null) tools += tool
                    val reply = when (tool) {
                        "device_info" -> """{"model":"$model","screenWidth":720,"screenHeight":1280,"accessibility":{"operational":true}}"""
                        "console_tail" -> """{"entries":$entries,"latestId":1,"nextSinceId":1}"""
                        "script_run" -> {
                            val source = args.getValue("source").jsonPrimitive.content
                            sources += source
                            val line = source.lines().indexOfFirst { "middle-step" in it } + 1
                            if (failRun) """{"status":"error","exception":{"message":"test error","line":$line}}"""
                            else """{"status":"finished"}"""
                        }
                        "files_read" -> if (failRead) "unavailable" else """{"content":${JsonPrimitive(remote)}}"""
                        "files_write" -> {
                            writes += args
                            remote = args.getValue("content").jsonPrimitive.content
                            "{}"
                        }
                        "files_list" -> """{"entries":[]}"""
                        else -> "{}"
                    }
                    val error = tool == "files_read" && failRead
                    val result = if (tool == null) "{}" else
                        """{"isError":$error,"content":[{"type":"text","text":${JsonPrimitive(reply)}}]}"""
                    val data = """{"jsonrpc":"2.0","id":${request["id"] ?: 1},"result":$result}""".toByteArray()
                    ex.responseHeaders.add("Content-Type", "application/json")
                    ex.responseHeaders.add("Mcp-Session-Id", "local-workflow-test")
                    ex.sendResponseHeaders(200, data.size.toLong())
                    ex.responseBody.write(data)
                }
            }
            server.start()
        }

        override fun close() = server.stop(0)
    }

    private fun workflow(test: suspend StudioState.(Device, List<Block>) -> Unit) = runBlocking(Dispatchers.Main) {
        Device().use { phone ->
            val files = mutableMapOf<String, String>()
            val platform = object : Platform by HeadlessPlatform {
                override fun readTextFile(path: String) = files[path]
                override fun writeTextFile(path: String, content: String): Boolean {
                    files[path] = content
                    return true
                }
            }
            val state = StudioState(platform, MemoryProjectStorage(), CIO)
            val steps = listOf("first-step", "middle-step", "last-step").map {
                newBlock("log", mapOf("text" to ParamValue.Text(it)))
            }
            try {
                state.repo.setProjectDirect(Project(name = "test", createdAt = 70,
                    root = Project.rootBlock().copy(children = mapOf("body" to steps))))
                state.bridgeUrl = phone.url
                state.deviceInfo = DeviceInfo(model = phone.model)
                state.deviceStatusLevel = "ok"
                withTimeout(20_000) { state.test(phone, steps) }
            } finally {
                state.dispose()
            }
        }
    }

    @Test fun partialAndManualVersionsDoNotReplaceFullSuccess() = workflow { phone, steps ->
        runOnDevice()
        runJob!!.join()
        val full = assertNotNull(latestSuccessfulVersion)
        assertEquals(3, full.steps)
        runBlockOnly(steps[1].id)
        runJob!!.join()
        assertEquals(1, projectVersions.size)
        assertFalse("first-step" in phone.sources.last())
        assertTrue("middle-step" in phone.sources.last())
        assertFalse("last-step" in phone.sources.last())
        repo.addBlock("sleep")
        saveVersionNow()
        assertEquals("manual", projectVersions.first().status)
        assertEquals(full, versionStore.load().latestSuccess(projectKey(repo.current)))
        restoreLatestSuccessful()
        assertEquals(steps, repo.scopeList())
        undo()
        assertEquals(4, repo.scopeList().size)
    }

    @Test fun breakpointsAdvanceInOrderAndNeverWrap() = workflow { phone, steps ->
        steps.reversed().forEach { toggleBreakpoint(it.id) }
        for ((index, step) in steps.withIndex()) {
            if (index == 0) runUntilBreakpoint() else continueToNextBreakpoint()
            runJob!!.join()
            assertEquals(step.id, runStoppedAtBreakpointId)
            steps.forEachIndexed { i, block ->
                assertEquals(i < index, block.params.getValue("text").asText() in phone.sources.last())
            }
        }
        assertNull(nextBreakpointPlan())
        continueToNextBreakpoint()
        assertEquals(3, phone.sources.size)
        assertNull(latestSuccessfulVersion)
    }

    @Test fun failureRetriesSendOnlyTheChosenRange() = workflow { phone, steps ->
        phone.failRun = true
        runOnDevice()
        runJob!!.join()
        val id = assertNotNull(runFailedBlockId)
        assertEquals(steps[1].id, id)
        phone.failRun = false
        runBlockOnly(id)
        runJob!!.join()
        runFromBlock(id)
        runJob!!.join()
        assertEquals(listOf(listOf(true, true, true), listOf(false, true, false), listOf(false, true, true)),
            phone.sources.map { src -> steps.map { it.params.getValue("text").asText() in src } })
        assertNull(latestSuccessfulVersion)
        assertNull(runFailureText)
    }

    @Test fun missingControlCannotCreateAnAutomaticSuccess() = workflow { phone, _ ->
        val click = repo.addBlock("clickNode", overrides = mapOf("value" to ParamValue.Text("test-control")))
        phone.entries = """[{"id":1,"level":"info","message":"${RunTrace.PREFIX}${click.id}|10"},
            {"id":2,"level":"info","message":"未找到控件: test-control"}]"""
        runOnDevice()
        runJob!!.join()
        assertEquals(click.id, runFailedBlockId)
        assertEquals("error", runHistory.first().status)
        assertNull(latestSuccessfulVersion)
    }

    @Test fun watchValuesStayOutOfProjectAndRunHistory() = workflow { phone, _ ->
        val variable = repo.addBlock("varSet", overrides = mapOf("expr" to ParamValue.Text("42")))
        watchEnabled = true
        val line = "${RunTrace.VALUE_PREFIX}${variable.id}|42"
        phone.entries = """[{"id":1,"level":"info","message":"$line"}]"""
        runOnDevice()
        runJob!!.join()
        assertContains(phone.sources.single(), RunTrace.VALUE_PREFIX)
        assertEquals("42", watchValues[variable.id])
        assertTrue(runHistory.first().logs.none { it.msg.contains(RunTrace.VALUE_PREFIX) })
        assertFalse(RunTrace.VALUE_PREFIX in com.autojs6.studio.catalog.CodeGen.code(repo.current))
        assertTrue(inspectValue("${RunTrace.VALUE_PREFIX}${variable.id}|ignored"))
        assertEquals("42", watchValues[variable.id])
    }

    @Test fun syncChecksAgainAfterConfirmationAndNeverBlindlyOverwrites() = workflow { phone, _ ->
        pushCurrentProjectToDevice("task.js")
        deviceScriptsJob!!.join()
        val conflict = assertNotNull(syncConflict)
        assertTrue(phone.writes.isEmpty())
        phone.remote = "second edit"
        pushScript("task.js", conflict)
        deviceScriptsJob!!.join()
        val again = assertNotNull(syncConflict)
        assertEquals("second edit", again.remote.content)
        assertTrue(phone.writes.isEmpty())
        pushScript("task.js", again)
        deviceScriptsJob!!.join()
        assertEquals("true", phone.writes.single().getValue("overwrite").jsonPrimitive.content)
        assertTrue("middle-step" in phone.remote)
        phone.failRead = true
        pushCurrentProjectToDevice("other.js")
        deviceScriptsJob!!.join()
        assertEquals("false", phone.writes.last().getValue("overwrite").jsonPrimitive.content)
    }

    @Test fun compatibilityChecksAreReadOnlyAndDoNotSwitchTheCurrentDevice() = workflow { phone, _ ->
        Device("Test B").use { other ->
            repo.saveDevice(other.url, "B")
            checkReadiness(listOf(phone.url, other.url))
            preflightJob!!.join()
            assertContains(preflight, "Test A")
            assertContains(preflight, "Test B")
            assertContains(preflight, "720 × 1280")
            assertEquals(listOf("device_info"), phone.tools.toList())
            assertEquals(listOf("device_info"), other.tools.toList())
            assertEquals(phone.url, bridgeUrl)
        }
    }

    @Test fun scheduleRunsOnceAndReportsFailureOrChangedProject() = workflow { phone, _ ->
        phone.failRun = true
        planRun(1)
        val first = assertNotNull(schedule)
        executeSchedule(first) { first.due - 1 }
        assertTrue(phone.sources.isEmpty())
        executeSchedule(first) { first.due }
        runJob!!.join()
        executeSchedule(first) { first.due }
        assertEquals(1, phone.sources.size)
        assertTrue(runHistory.single().scheduled)
        assertEquals("error", runHistory.single().status)
        assertNotNull(scheduleAlert)
        scheduleAlert = null
        planRun(1)
        val second = assertNotNull(schedule)
        repo.addBlock("log")
        executeSchedule(second) { second.due }
        assertEquals("skipped", runHistory.first().status)
        assertEquals(1, phone.sources.size)
        assertNotNull(scheduleAlert)
    }
}
