package com.autojs6.studio

import com.autojs6.studio.bridge.McpClient
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** A trailing slash in the address must not silently drop the token. */
class AuthKeyTest {

    @Test
    fun `trailing slash address still sends the token`() {
        val c = McpClient(HttpClient(CIO))
        c.setUrl("http://192.168.1.5:9637/mcp/")
        c.setAuthFor("http://192.168.1.5:9637/mcp/", "SECRET123")
        val auth = c.currentAuthHeader()
        println("AUTH header=$auth url=${c.currentUrl} keys=${c.authMap().keys}")
        assertEquals("Bearer SECRET123", auth)
        assertEquals("http://192.168.1.5:9637/mcp", c.currentUrl)
    }

    @Test
    fun `token survives url set after auth`() {
        val c = McpClient(HttpClient(CIO))
        // Reverse order: token first, then address (what switchDevice / applyBridgeConfig do).
        c.setAuthFor("http://192.168.1.5:9637/mcp", "abc")
        c.setUrl("http://192.168.1.5:9637/mcp")
        assertTrue(c.currentAuthHeader() == "Bearer abc", "token lost")
    }

    @Test
    fun `setAuth then setUrl keeps the token`() {
        val c = McpClient(HttpClient(CIO))
        val url = "http://192.168.1.5:9637/mcp"
        // 网关的调用顺序就是 setUrl → setAuth，随后每个设备动作前又会重新应用桥接配置
        // （setUrl 同一地址）。setAuth 只写 authHeader 不写 authByUrl 时，那次 setUrl 会把令牌抹成
        // null，界面显示「手机拒绝了令牌」，而令牌框里明明是对的。
        c.setUrl(url)
        c.setAuth("abc")
        c.setUrl(url)
        assertEquals("Bearer abc", c.currentAuthHeader())
    }

    @Test
    fun `clearing the token also clears it for the address`() {
        val c = McpClient(HttpClient(CIO))
        val url = "http://192.168.1.5:9637/mcp"
        c.setUrl(url)
        c.setAuth("abc")
        c.setAuth("")
        c.setUrl(url)
        assertEquals(null, c.currentAuthHeader())
        assertTrue(c.authMap().isEmpty(), "空令牌不该留在 authByUrl 里")
    }

    @Test
    fun `legacy stored keys with slash are folded`() {
        val c = McpClient(HttpClient(CIO))
        c.setAuthMap(mapOf("http://h:9637/mcp/" to "Bearer old"))
        c.setUrl("http://h:9637/mcp")
        assertEquals("Bearer old", c.currentAuthHeader())
    }
}
