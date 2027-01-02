package com.autojs6.studio.runtime

/**
 * 运行时写进日志的固定标记，运行后诊断（Diagnose.fromRun）只认这些文字。
 *
 * 以前诊断用宽泛的正则去猜中文日志：`timeout`、`结算`、`无障碍服务` 会把用户自己 log 的普通文字
 * 算成故障；而 Kit 运行时实际输出的「命中风控关键词」「安全阀：危险页面」反倒一条都匹配不上。
 * Catalog 生成的积木代码直接引用这里的常量；Kit 运行时（KIT_SRC_CORE）是整段 JS 原文，
 * 改这里时要同步改它，RunLogMarkersTest 会校验两边一致。
 */
object RunLogMarkers {
    /** waitText 积木：等不到控件。 */
    const val WAIT_TIMEOUT = "等待控件超时: "

    /** whileGuard 积木：超过最大轮数被强制跳出。 */
    const val LOOP_GUARD = "循环保护触发: "

    /** Kit guardRisk：页面上出现风控 / 验证关键词，停手等人。 */
    const val RISK_HIT = "命中风控关键词「"

    /** Kit guardRisky：落到结算 / 支付等危险页面，执行一次 back。 */
    const val RISKY_BACK = "安全阀：危险页面 "

    /** Kit guard：连续 back 仍退不出危险页面，安全停止。 */
    const val RISKY_STUCK = "安全阀：连续 4 次 back"

    /** exitScript 积木主动调用 exit() 前写入的标记，用于区分正常提前退出与脚本异常中断。 */
    const val SCRIPT_EXIT = "[A6_EXIT] 脚本主动结束"
}
