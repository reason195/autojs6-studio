package com.autojs6.studio.ai

import com.autojs6.studio.model.Block

/** C3：AI 改写前后主流程的步骤级差异（只比顶层步骤，按积木类型做 LCS 对齐）。 */
data class StepChange(val kind: Kind, val type: String, val before: String = "", val after: String = "") {
    enum class Kind { ADDED, MODIFIED, REMOVED }
}

data class PlanDiff(val changes: List<StepChange>) {
    val added get() = changes.count { it.kind == StepChange.Kind.ADDED }
    val modified get() = changes.count { it.kind == StepChange.Kind.MODIFIED }
    val removed get() = changes.count { it.kind == StepChange.Kind.REMOVED }
    val isEmpty get() = changes.isEmpty()
    val badge: String get() = if (isEmpty) "无改动" else "+$added 新增 · ~$modified 修改 · -$removed 删除"
}

object AiPlanDiff {
    private fun fmt(params: Map<String, String>): String =
        params.entries.filter { it.value.isNotBlank() }.sortedBy { it.key }
            .joinToString(", ") { "${it.key}=${it.value.take(40)}" }

    fun diff(old: List<Block>, new: List<AiStepSpec>): PlanDiff {
        val a = old.map { it.type to it.params.mapValues { (_, v) -> v.asText() } }
        val b = new.map { it.type to it.params.mapValues { (_, v) -> v.content } }
        val n = a.size; val m = b.size
        val dp = Array(n + 1) { IntArray(m + 1) }
        for (i in n - 1 downTo 0) for (j in m - 1 downTo 0) {
            dp[i][j] = if (a[i].first == b[j].first) dp[i + 1][j + 1] + 1 else maxOf(dp[i + 1][j], dp[i][j + 1])
        }
        val out = mutableListOf<StepChange>()
        var i = 0; var j = 0
        while (i < n || j < m) {
            when {
                i < n && j < m && a[i].first == b[j].first -> {
                    val (pa, pb) = fmt(a[i].second) to fmt(b[j].second)
                    if (pa != pb) out += StepChange(StepChange.Kind.MODIFIED, a[i].first, pa, pb)
                    i++; j++
                }
                j < m && (i >= n || dp[i][j + 1] >= dp[i + 1][j]) -> {
                    out += StepChange(StepChange.Kind.ADDED, b[j].first, after = fmt(b[j].second)); j++
                }
                else -> { out += StepChange(StepChange.Kind.REMOVED, a[i].first, before = fmt(a[i].second)); i++ }
            }
        }
        return PlanDiff(out)
    }
}
