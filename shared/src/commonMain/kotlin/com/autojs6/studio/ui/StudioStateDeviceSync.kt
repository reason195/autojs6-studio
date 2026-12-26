package com.autojs6.studio.ui

import com.autojs6.studio.model.Block

/**
 * C4：会改写手机状态的 MCP 工具，一键直发前需要轻确认。
 *
 * 覆盖范围：
 * - shell / 执行命令、安装卸载、重启/杀进程；
 * - 文件写入/删除/移动/新建目录；
 * - 运行或停止脚本；
 * - ProxyPin 的规则/断点/映射/主机/脚本等写操作（create/update/remove/add/toggle/set…）；
 * - camelCase 形式（writeFile / deleteFile / runScript / killApp 等），防止换名绕过。
 */
private val RISKY_TOOL_RE = Regex(
    """(^|_)(shell|exec|install|uninstall|reboot|kill|delete|remove|write|mkdir|rename|move|run|stop|clear|replay|send|toggle|create|update|add|set|enable|disable|start)($|_)|""" +
        """files?_(write|delete|remove|move|rename|mkdir)|app_(kill|uninstall|clear)|script_(run|stop)|""" +
        """writeFile|deleteFile|removeFile|moveFile|renameFile|mkdir|exec|shell|runScript|stopScript|killApp|installApp|uninstallApp|clearApp|reboot""",
    RegexOption.IGNORE_CASE
)

fun isRiskyDeviceTool(name: String): Boolean = RISKY_TOOL_RE.containsMatchIn(name)

/** 代码页顶栏「↑ 同步到 xxx.js」的文字；工程未关联手机脚本时为空串（不显示按钮）。 */
val StudioState.deviceSyncLabel: String
    get() = repo.current.deviceScriptPath.takeIf { it.isNotBlank() }
        ?.let { "↑ 同步到 ${it.substringAfterLast('/')}" }.orEmpty()

/** 一键把当前画布脚本写回关联的手机路径（复用推送逻辑与明文凭据拦截）。 */
fun StudioState.syncToDevice() {
    val path = repo.current.deviceScriptPath
    if (path.isBlank()) {
        toast("当前工程还没有关联手机脚本，请先从手机拉取或推送一次")
        return
    }
    flushSave()
    pushCurrentProjectToDevice(path)
}

/**
 * 日志行 → 积木：按日志里出现的积木关键参数（控件文本/desc/id、toast/log 文本）反查。
 * 只在唯一命中时返回，避免误导。
 */
fun StudioState.locateBlockForLog(msg: String): String? {
    if (msg.length < 2) return null
    // 日志列表每帧都会对可见行调用一次；工程没变时同一行重复全树遍历很浪费。
    // 按“工程实例 + 日志原文”缓存，工程一编辑（生成新的 Project 实例）就整体失效。
    val project = repo.current
    if (logLocateProject !== project) {
        logLocateProject = project
        logLocateCache.clear()
    }
    if (logLocateCache.containsKey(msg)) return logLocateCache[msg]

    val keys = listOf("value", "text", "match", "title")
    val hits = mutableListOf<String>()
    fun walk(list: List<Block>) {
        list.forEach { b ->
            val hit = keys.any { k ->
                val v = b.params[k]?.asText()?.trim().orEmpty()
                v.length >= 2 && msg.contains(v)
            }
            if (hit) hits += b.id
            b.children.values.forEach(::walk)
        }
    }
    walk(project.root.children["body"].orEmpty())
    project.modules.forEach { walk(it.children["body"].orEmpty()) }
    val result = hits.singleOrNull()
    logLocateCache[msg] = result
    return result
}
