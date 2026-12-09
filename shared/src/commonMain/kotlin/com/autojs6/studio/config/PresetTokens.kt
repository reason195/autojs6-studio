package com.autojs6.studio.config

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * 本机预置令牌：把「开箱即用」留在本机，而不是把密钥写进公开仓库。
 *
 * 文件放在平台私有目录（桌面 `~/.a6studio/`，Android 应用私有目录），内容是一张扁平表：
 *
 * ```json
 * {
 *   "http://192.168.1.6:9637/mcp": "<AutoJs6 令牌>",
 *   "http://192.168.1.6:9127/mcp": "<ProxyPin 令牌>"
 * }
 * ```
 *
 * 仓库里的 `mcp.txt` 是给真机活体测试用的另一种格式；两者互不影响。
 * 解析失败一律返回空表：令牌是便利项，任何格式问题都不该挡住启动。
 */
object PresetTokens {
    /** 平台私有目录下的文件名（不含路径）。 */
    const val PATH = "tokens.presets.local.json"

    private val json = Json { ignoreUnknownKeys = true }

    fun parse(raw: String?): Map<String, String> {
        if (raw.isNullOrBlank()) return emptyMap()
        return runCatching {
            val root = json.parseToJsonElement(raw) as? JsonObject ?: return emptyMap()
            root.entries.mapNotNull { (url, value) ->
                val token = (value as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
                // 只接受 http(s) 地址 + 非空令牌，避免把说明字段/空串当成设备。
                if (url.startsWith("http://") || url.startsWith("https://")) {
                    if (token.isNotEmpty()) url.trim() to token else null
                } else null
            }.toMap()
        }.getOrDefault(emptyMap())
    }
}
