package com.autojs6.studio

import com.autojs6.studio.ai.AiWorkflowBuilder
import com.autojs6.studio.ai.LlmProviderId
import kotlinx.serialization.json.JsonPrimitive
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Deterministic property-style coverage for the project-name boundary normalization. */
class AiProjectNamePropertyTest {
    @Test
    fun `parsed project names are always bounded and filesystem safe`() {
        val samples = buildList {
            add("")
            add("   ")
            add("safe-name_123")
            add("../secret\\path:name*?\"<>|\u0000\u001f")
            // Exercise every ASCII control character in multiple positions.
            for (code in 0..0x1f) {
                val control = code.toChar()
                add("a${control}b")
                add("${control}x${control}")
            }
            // Include varied lengths and all unsafe punctuation in longer inputs.
            for (length in 1..80) {
                val body = CharArray(length) { index ->
                    when (index % 8) {
                        0 -> 'a'
                        1 -> '/'
                        2 -> '\\'
                        3 -> ':'
                        4 -> '?'
                        5 -> '\u0007'
                        6 -> '中'
                        else -> '_'
                    }
                }.concatToString()
                add(body)
            }
        }

        samples.forEach { input ->
            val json = """{"projectName":${JsonPrimitive(input)},"steps":[{"type":"autoWait"}]}"""
            val normalized = AiWorkflowBuilder.parsePlanJson(json, LlmProviderId.AUTO, "property-test", "").projectName

            assertTrue(normalized.isNotBlank(), "blank name for input ${input.toCharArray().contentToString()}")
            assertTrue(normalized.length <= 48, "unbounded name for input length ${input.length}")
            assertFalse(normalized.any { it in "\\/:*?\"<>|" || it.code in 0..0x1f }, "unsafe name: $normalized")
        }
    }
}
