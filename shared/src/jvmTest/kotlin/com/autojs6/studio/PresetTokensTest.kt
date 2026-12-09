package com.autojs6.studio

import com.autojs6.studio.config.PresetTokens
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PresetTokensTest {

    @Test
    fun parsesFlatUrlTokenMap() {
        val raw = """
            {
              "http://192.168.1.6:9637/mcp": "abc123",
              "https://phone.lan:9127/mcp": " xyz "
            }
        """.trimIndent()
        val tokens = PresetTokens.parse(raw)
        assertEquals("abc123", tokens["http://192.168.1.6:9637/mcp"])
        assertEquals("xyz", tokens["https://phone.lan:9127/mcp"])
    }

    @Test
    fun ignoresNonUrlKeysAndBlankValues() {
        val raw = """
            {
              "_comment": "tokens live here",
              "http://192.168.1.6:9637/mcp": "   ",
              "ftp://phone/mcp": "nope"
            }
        """.trimIndent()
        assertTrue(PresetTokens.parse(raw).isEmpty())
    }

    @Test
    fun malformedOrMissingFileIsEmptyNotFatal() {
        assertTrue(PresetTokens.parse(null).isEmpty())
        assertTrue(PresetTokens.parse("").isEmpty())
        assertTrue(PresetTokens.parse("{not json").isEmpty())
        assertTrue(PresetTokens.parse("[1,2,3]").isEmpty())
    }
}
