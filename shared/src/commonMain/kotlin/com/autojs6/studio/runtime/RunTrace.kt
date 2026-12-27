package com.autojs6.studio.runtime

/**
 * 真机执行进度标记。
 *
 * 打开「记录执行进度」后，生成的脚本每进入一个积木就先写一行 `[a6s:step]|<积木 id>|<毫秒时间戳>`，
 * 桌面端从 console_tail 里认出这些行，用来高亮"正在执行的积木"、统计每块耗时，并在报错时
 * 保留失败现场。标记行不显示在运行日志面板里（只用于进度），用户自己的 log 完全不受影响。
 *
 * 用 console.log 而不是别的通道：AutoJs6 一定有 console，脚本不会因为缺少依赖而崩；
 * 上报函数整体包在 try 里，即使 console 被禁用也只是没有进度，不影响脚本本身的动作。
 */
object RunTrace {
    /** 日志前缀：纯 ASCII + 竖线，和用户中文日志不会撞。 */
    const val VALUE_PREFIX = "[a6s:value]|"
    const val PREFIX = "[a6s:step]|"

    /** 生成脚本顶部的上报函数（一行，声明提升，放在主流程之后也能被调用）。 */
    const val HELPER = "function __a6sStep(id) { try { console.log(\"" + PREFIX + "\" + id + \"|\" + Date.now()); } catch (e) {} }"

    /** 单个积木的入口上报语句；[blockId] 必须是 idSafe 后的积木 id。 */
    fun callLine(blockId: String): String = "__a6sStep(\"" + blockId + "\");"

    data class Step(val blockId: String, val at: Long)

    /** 进度上报行（用于从日志面板里过滤掉）。 */
    fun isTrace(message: String): Boolean = message.startsWith(PREFIX)

    /**
     * 解析一条日志；不是进度标记、或格式不完整时返回 null。
     * 时间戳缺失/非法按 0 处理，由调用方回退到本机时钟。
     */
    fun parse(message: String): Step? {
        if (!message.startsWith(PREFIX)) return null
        val rest = message.substring(PREFIX.length)
        val bar = rest.indexOf('|')
        if (bar <= 0) return null
        val id = rest.substring(0, bar)
        if (id.isEmpty()) return null
        val at = rest.substring(bar + 1).trim().toLongOrNull() ?: 0L
        return Step(id, at)
    }
}
