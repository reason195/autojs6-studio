package com.autojs6.studio

import com.autojs6.studio.ai.AiPlanDiff
import com.autojs6.studio.ai.AiStepSpec
import com.autojs6.studio.model.Block
import com.autojs6.studio.model.ParamValue
import kotlinx.serialization.json.JsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals

class AiPlanDiffTest {
    @Test fun addModifyRemove() {
        val old = listOf(
            Block("1", "autoWait"),
            Block("2", "clickNode", mapOf("value" to ParamValue.Text("签到"))),
            Block("3", "toast", mapOf("text" to ParamValue.Text("hi")))
        )
        val new = listOf(
            AiStepSpec("autoWait"),
            AiStepSpec("clickNode", params = mapOf("value" to JsonPrimitive("立即签到"))),
            AiStepSpec("sleep", params = mapOf("ms" to JsonPrimitive(500)))
        )
        val d = AiPlanDiff.diff(old, new)
        assertEquals(1, d.added); assertEquals(1, d.modified); assertEquals(1, d.removed)
    }

    @Test fun identicalIsEmpty() {
        val d = AiPlanDiff.diff(listOf(Block("1", "autoWait")), listOf(AiStepSpec("autoWait")))
        assertEquals("无改动", d.badge)
    }
}
