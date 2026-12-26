package com.autojs6.studio.importer

import com.autojs6.studio.bridge.McpConfigParser
import com.autojs6.studio.model.LenientProject

/** 从外面递进来的一份文本该按什么处理（拖进窗口、「用其他应用打开」、分享、命令行参数）。 */
enum class IncomingKind { PROJECT, MCP_CONFIG, SCRIPT, UNKNOWN }

/**
 * 按**内容**（而不是只看扩展名）判断一份文本是什么，顺序从严到宽：
 *
 * 1. `.js` 一律按脚本——它不会是另外两种；
 * 2. 能读成 Studio 工程的按工程（需要 `root`，随便一个 JSON 对象不算）；
 * 3. 能解析出设备地址的按 MCP 连接配置（AutoJs6 插件页导出的 JSON，或「地址 + 令牌」那样的文本）；
 * 4. 其余 `.json` / `.txt` 按脚本试一下（以前的文件对话框也允许这两种）；
 * 5. 都不是就明确说「不认识」，不猜。
 */
fun classifyIncoming(fileName: String, content: String): IncomingKind {
    val name = fileName.trim().lowercase()
    if (name.endsWith(".js")) return IncomingKind.SCRIPT
    if (content.isBlank()) return IncomingKind.UNKNOWN
    val isProject = runCatching {
        // 工程的字段全有默认值，严格的 JSON 解码会把任何一个对象（比如导出的 MCP 配置）读成一个空工程；
        // 所以先要求 JSON 里确实有 root / modules，再按工程的规则读。
        val tree = kotlinx.serialization.json.Json.parseToJsonElement(content) as? kotlinx.serialization.json.JsonObject
        (tree?.containsKey("root") == true || tree?.containsKey("modules") == true) &&
            LenientProject.strictOrLenientProject(content) != null
    }.getOrDefault(false) || FlowIrImporter.tryImport(content, "incoming") != null
    if (isProject) return IncomingKind.PROJECT
    val isMcpConfig = runCatching { McpConfigParser.parse(content).isNotEmpty() }.getOrDefault(false)
    if (isMcpConfig) return IncomingKind.MCP_CONFIG
    if (name.endsWith(".json") || name.endsWith(".txt")) return IncomingKind.SCRIPT
    return IncomingKind.UNKNOWN
}
