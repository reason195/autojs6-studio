package com.autojs6.studio.diagnose

import com.autojs6.studio.runtime.RunLogMarkers
import com.autojs6.studio.runtime.RunResult

/**
 * 运行后诊断：只根据本次运行的日志与状态推断问题。
 *
 * 从 [Diagnose] 拆出来：诊断文件有行数棘轮，而这块逻辑只依赖 [RunResult]/[RunLogMarkers]，
 * 与静态规则的改动互不影响。调用方仍写 `Diagnose.fromRun(lastRun)`。
 */
private val accessibilityErrorRe = Regex("无障碍服务|AccessibilityService|accessibility", RegexOption.IGNORE_CASE)

internal fun runIssuesFromRun(run: RunResult?): List<Issue> {
    if (run == null) return emptyList()
    val issues = mutableListOf<Issue>()
    if (run.status == "error" && run.error != null) {
        issues += Issue(Level.ERROR, "真机运行抛出异常", run.error, "运行日志")
    }
    if (run.status == "timeout") {
        issues += Issue(Level.ERROR, "真机运行超时被停止", run.error ?: "脚本可能卡在等待或死循环里", "运行日志")
    }
    // 只认运行时自己写出的固定标记（见 RunLogMarkers），用户脚本里 log 的普通文字不算。
    val logs = run.logs
    fun count(vararg markers: String) = logs.count { e -> markers.any { e.msg.contains(it) } }

    count(RunLogMarkers.WAIT_TIMEOUT).let { miss ->
        if (miss > 0) issues += Issue(Level.WARN, "有 $miss 次控件等待超时", "请检查目标控件文本/desc/id 是否变化，或是否需要先进入对应活动页/延长超时", "运行日志")
    }
    count(RunLogMarkers.LOOP_GUARD).let { guard ->
        if (guard > 0) issues += Issue(Level.ERROR, "循环保护触发 $guard 次", "循环条件可能永远为真，或没在成功分支里更新条件", "运行日志")
    }
    // 无障碍异常由 AutoJs6 自己抛错报告：只看 error 级别，「等待无障碍服务就绪」之类的提示不算
    logs.count { it.level == "error" && accessibilityErrorRe.containsMatchIn(it.msg) }.let { acc ->
        if (acc > 0) issues += Issue(Level.ERROR, "无障碍服务异常（$acc 次）", "请到「真机」页检测并重新开启 AutoJs6 无障碍服务", "运行日志")
    }
    count(RunLogMarkers.RISK_HIT).let { risk ->
        if (risk > 0) issues += Issue(Level.WARN, "触发安全验证或风控停手（$risk 次）", "护栏已自动暂停等待人工处理，请勿强行重试", "运行日志")
    }
    count(RunLogMarkers.RISKY_BACK, RunLogMarkers.RISKY_STUCK).let { risky ->
        if (risky > 0) issues += Issue(Level.WARN, "拦截危险落地页并回退（$risky 次）", "请检查点击目标选择器是否过宽误点到商品/结算入口", "运行日志")
    }
    return issues
}
