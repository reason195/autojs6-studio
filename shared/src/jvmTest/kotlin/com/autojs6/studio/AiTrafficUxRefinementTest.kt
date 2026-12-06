package com.autojs6.studio

import com.autojs6.studio.ai.AiStepSpec
import com.autojs6.studio.ui.TrafficFlow
import com.autojs6.studio.ui.TrafficMethodFilter
import com.autojs6.studio.ui.filterAndGroupTrafficFlows
import com.autojs6.studio.ui.formatAiStepSummary
import com.autojs6.studio.ui.isStaticNoiseTrafficFlow
import com.autojs6.studio.ui.normalizeTrafficPathForDedupe
import kotlinx.serialization.json.JsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AiTrafficUxRefinementTest {

    @Test
    fun `static noise filter detects images fonts and media with query strings`() {
        assertTrue(isStaticNoiseTrafficFlow(TrafficFlow("1", "GET", "https://cdn.example.com/a.png?w=800", "cdn.example.com", "/a.png?w=800")))
        assertTrue(isStaticNoiseTrafficFlow(TrafficFlow("2", "GET", "https://cdn.example.com/font.woff2#v1", "cdn.example.com", "/font.woff2#v1")))
        assertTrue(isStaticNoiseTrafficFlow(TrafficFlow("3", "GET", "https://cdn.example.com/hero.WEBP", "cdn.example.com", "/hero.WEBP")))
        assertTrue(isStaticNoiseTrafficFlow(TrafficFlow("4", "GET", "https://cdn.example.com/clip.mp4", "cdn.example.com", "/clip.mp4")))

        assertFalse(isStaticNoiseTrafficFlow(TrafficFlow("5", "POST", "https://api.example.com/log/sdk/v2", "api.example.com", "/log/sdk/v2")))
        assertFalse(isStaticNoiseTrafficFlow(TrafficFlow("6", "GET", "https://api.example.com/client.action?functionId=sign", "api.example.com", "/client.action?functionId=sign")))
        assertFalse(isStaticNoiseTrafficFlow(TrafficFlow("7", "GET", "wss://ws.example.com/stream.ts", "ws.example.com", "/stream.ts", isWebSocket = true)))
    }

    @Test
    fun `dedupe merges repeated telemetry requests while keeping distinct route actions`() {
        val flows = listOf(
            TrafficFlow("", "POST", "https://log.example.com/log/sdk/v2?t=1001&nonce=abc", "log.example.com", "/log/sdk/v2?t=1001&nonce=abc", status = 200),
            TrafficFlow("f-2", "POST", "https://log.example.com/log/sdk/v2?t=1002&nonce=def", "log.example.com", "/log/sdk/v2?t=1002&nonce=def", status = 200),
            TrafficFlow("f-3", "POST", "https://log.example.com/log/sdk/v2?ts=1003", "log.example.com", "/log/sdk/v2?ts=1003", status = 200),
            TrafficFlow("f-4", "POST", "https://api.example.com/client.action?functionId=sign&t=10", "api.example.com", "/client.action?functionId=sign&t=10", status = 200),
            TrafficFlow("f-5", "POST", "https://api.example.com/client.action?functionId=home&t=11", "api.example.com", "/client.action?functionId=home&t=11", status = 200),
            TrafficFlow("f-6", "GET", "https://img.example.com/banner.png?w=600", "img.example.com", "/banner.png?w=600", status = 200)
        )

        val grouped = filterAndGroupTrafficFlows(flows, hideStaticNoise = true, dedupeSimilar = true)
        assertEquals(3, grouped.size)

        val telemetryGroup = grouped.first { it.normalizedPath == "/log/sdk/v2" }
        assertEquals(3, telemetryGroup.count)
        // 优先挑选带有 flowId 的代表条目以便查看详情与重放
        assertEquals("f-2", telemetryGroup.representative.flowId)

        assertTrue(grouped.any { it.normalizedPath == "/client.action?functionId=sign" && it.count == 1 })
        assertTrue(grouped.any { it.normalizedPath == "/client.action?functionId=home" && it.count == 1 })

        val ungrouped = filterAndGroupTrafficFlows(flows, hideStaticNoise = false, dedupeSimilar = false)
        assertEquals(6, ungrouped.size)
        assertTrue(ungrouped.all { it.count == 1 })
    }

    @Test
    fun `method and keyword filter match path domain and status code`() {
        val flows = listOf(
            TrafficFlow("1", "POST", "https://api.jd.com/sign", "api.jd.com", "/sign", status = 200),
            TrafficFlow("2", "GET", "https://api.jd.com/user/profile", "api.jd.com", "/user/profile", status = 200),
            TrafficFlow("3", "POST", "https://api.jd.com/order/check", "api.jd.com", "/order/check", status = 502)
        )

        val postOnly = filterAndGroupTrafficFlows(flows, methodFilter = TrafficMethodFilter.POST)
        assertEquals(2, postOnly.size)

        val getOnly = filterAndGroupTrafficFlows(flows, methodFilter = TrafficMethodFilter.GET)
        assertEquals(1, getOnly.size)
        assertEquals("/user/profile", getOnly.first().representative.path)

        val byStatus = filterAndGroupTrafficFlows(flows, keyword = "502")
        assertEquals(1, byStatus.size)
        assertEquals("3", byStatus.first().representative.flowId)

        val byPathCaseInsensitive = filterAndGroupTrafficFlows(flows, keyword = "PROFILE")
        assertEquals(1, byPathCaseInsensitive.size)
        assertEquals("2", byPathCaseInsensitive.first().representative.flowId)
    }

    @Test
    fun `normalizeTrafficPathForDedupe strips volatile keys safely`() {
        assertEquals("/", normalizeTrafficPathForDedupe("   "))
        assertEquals("/api/task", normalizeTrafficPathForDedupe("/api/task?t=123&_t=456&sign=xyz#top"))
        assertEquals(
            "/client.action?functionId=receiveBean",
            normalizeTrafficPathForDedupe("/client.action?t=999&functionId=receiveBean&nonce=ab")
        )
    }

    @Test
    fun `formatAiStepSummary handles empty params duration units and truncation`() {
        assertEquals("", formatAiStepSummary(AiStepSpec(type = "autoWait")))

        val sleepShort = AiStepSpec(type = "sleep", params = mapOf("ms" to JsonPrimitive("500")))
        assertEquals("等待 500ms", formatAiStepSummary(sleepShort))

        val sleepHalfSec = AiStepSpec(type = "sleep", params = mapOf("ms" to JsonPrimitive("1500")))
        assertEquals("等待 1.5秒", formatAiStepSummary(sleepHalfSec))

        val sleepExactSec = AiStepSpec(type = "sleep", params = mapOf("ms" to JsonPrimitive("2000")))
        assertEquals("等待 2秒", formatAiStepSummary(sleepExactSec))

        val longText = "这是一个非常非常长的按钮文案用来测试超长截断是否正常工作"
        val clickLong = AiStepSpec(
            type = "clickNode",
            params = mapOf(
                "value" to JsonPrimitive(longText),
                "url" to JsonPrimitive("https://example.com/very/long/path/that/exceeds/limit"),
                "pkg" to JsonPrimitive("com.example.app"),
                "ms" to JsonPrimitive("1000")
            )
        )
        val summary = formatAiStepSummary(clickLong)
        assertTrue(summary.startsWith("目标「"))
        assertTrue(summary.contains("…"))
        // 最多保留 3 项参数，第 4 项 ms 不应出现
        assertFalse(summary.contains("等待"))
    }
}
