package com.autojs6.studio.ui

import androidx.compose.runtime.mutableStateMapOf
import com.autojs6.studio.step.NodeTapStep
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * C1：审查页步骤「测一下」的结果，按 step.id 记录：
 * "ok:…" 唯一命中 / "warn:…" 0 或多命中 / "err:…" 调用失败 / "run" 检查中。
 */
val stepVerifyResults = mutableStateMapOf<String, String>()

/** 把锚点转成 AutoJs6 MCP ui_find 选择器（contains→xxxContains，eq→xxx，regex→xxxMatches）。 */
internal fun NodeTapStep.toFindSelector() = buildJsonObject {
    val base = if (by == "desc") "desc" else "text"
    val key = when (match) {
        "eq" -> base
        "regex" -> "${base}Matches"
        else -> "${base}Contains"
    }
    put(key, value)
}

/** 在当前真机屏幕上验证这一步的锚点能否唯一命中；不点击、不记步。 */
fun StudioState.verifyStepAnchor(step: NodeTapStep) {
    stepVerifyResults[step.id] = "run"
    applyBridgeConfig()
    scope.launch {
        val sel = step.toFindSelector()
        val msg = try {
            val r = withContext(Dispatchers.Default) { bridge.uiFind(sel, limit = 5, timeoutMs = 8_000) }
            when (r.count) {
                1 -> "ok:当前页面唯一命中"
                0 -> {
                    val why = runCatching { withContext(Dispatchers.Default) { bridge.explainSelector(sel) } }
                        .getOrDefault("").take(120)
                    "warn:当前页面没找到" + if (why.isNotBlank()) "（$why）" else "，可能不在这一屏"
                }
                else -> "warn:命中 ${r.count} 个，建议换成更精确的锚点"
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            "err:检查失败：${safeErrorMessage(e)}"
        }
        stepVerifyResults[step.id] = msg
    }
}
