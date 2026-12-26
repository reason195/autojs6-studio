package com.autojs6.studio.ui

import com.autojs6.studio.diagnose.Level
import com.autojs6.studio.model.Block
import com.autojs6.studio.model.Project
import com.autojs6.studio.security.Redaction
import com.autojs6.studio.ui.panes.formatLogTime

/**
 * 复制一份脱敏的诊断信息：版本、连接状态、设备、最近运行与日志。
 * 报问题时直接粘贴，对方不用再逐项追问；令牌先按已知值逐个抹掉，再过一遍通用脱敏。
 */
fun StudioState.copyDiagnostics() {
    val text = buildDiagnostics()
    platform.copyToClipboard(text)
    toast("诊断信息已复制（不含令牌与密钥）")
}

internal fun StudioState.buildDiagnostics(): String {
    // 已知的令牌值（内存里有的都算）：先按原值整体替换，再做模式脱敏，双保险。
    val known = (bridge.authMap().values.map { it.removePrefix("Bearer ").trim() } + listOf(bridgeToken, proxyPinToken))
        .filter { it.length >= 8 }
        .distinct()
    fun scrub(s: String): String {
        var t = s
        known.forEach { t = t.replace(it, "<已隐去令牌>") }
        return t
    }
    val text = buildString {
        appendLine("AutoJs6 Studio 诊断信息")
        appendLine("版本：${platform.appVersion} · 平台：${platform.name}")
        appendLine("工程：${repo.current.name} · ${countAllBlocks(repo.current)} 块积木 · ${repo.current.modules.size} 个模块")
        appendLine("AutoJs6：${connStateText(autojs6Conn)} · $deviceStatusText · ${redactUrlForLog(bridgeUrl)}")
        appendLine("ProxyPin：${connStateText(proxyPinConn)} · ${redactUrlForLog(proxyPinUrl)}")
        deviceInfo?.let {
            appendLine(
                "设备：${it.label} · Android ${it.androidRelease}（API ${it.androidApi}）· " +
                    "${it.screenWidth}x${it.screenHeight} · 无障碍${if (it.accessibilityReady) "已开启" else "未开启"} · " +
                    "AutoJs6 ${it.versionName} · MCP 插件 ${it.plugin}"
            )
        }
        appendLine("诊断：错误 ${issues.count { it.level == Level.ERROR }} · 警告 ${issues.count { it.level == Level.WARN }}")
        appendLine("最近运行：")
        runHistory.takeLast(3).forEach { r ->
            appendLine("  ${formatLogTime(r.at)} · ${r.statusLabel} · ${r.durationMs}ms · ${r.steps} 块${r.error?.let { " · $it" }.orEmpty()}")
        }
        appendLine("最近设备日志：")
        deviceLog.takeLast(30).forEach { appendLine("  [${it.level}] ${it.msg}") }
    }
    return Redaction.redactTextPatterns(scrub(text), allowTruncate = false).text
}

private fun countAllBlocks(p: Project): Int {
    fun n(l: List<Block>): Int = l.sumOf { 1 + it.children.values.sumOf(::n) }
    return n(p.root.children["body"].orEmpty()) + p.modules.sumOf { n(it.children["body"].orEmpty()) }
}
