package com.autojs6.studio.bridge

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject

/**
 * 解析 AutoJs6 `device_info` 返回的嵌套或旧版扁平 JSON。
 * 从 McpClient 拆出以保持传输核心简洁、可单测。
 */
internal fun parseDeviceInfoResponse(client: McpClient, rawText: String): DeviceInfo {
    val root = runCatching { client.json.parseToJsonElement(rawText).jsonObject }.getOrNull()
        ?: return DeviceInfo()

    fun JsonObject.text(key: String): String =
        (this[key] as? JsonPrimitive)?.contentOrNull.orEmpty()

    val build = root["build"] as? JsonObject
    val host = root["host"] as? JsonObject
    val acc = root["accessibility"] as? JsonObject
    val pluginsObj = root["plugins"] as? JsonObject
    val families = pluginsObj?.get("families") as? JsonArray
    val parsedPlugins = mutableListOf<DevicePluginStatus>()

    val pluginNames = families?.mapNotNull { fam ->
        val f = fam as? JsonObject ?: return@mapNotNull null
        val famId = f.text("id")
        val famName = f.text("name").ifBlank { famId }
        val famStatus = f.text("status")
        val famHint = f.text("hint")
        val list = f["plugins"] as? JsonArray
        val enabled = list?.mapNotNull { p ->
            val po = p as? JsonObject ?: return@mapNotNull null
            if ((po["enabled"] as? JsonPrimitive)?.contentOrNull == "true") {
                val pkgTail = po.text("packageName").substringAfterLast('.')
                val ver = po.text("versionName")
                val entry = if (ver.isNotBlank()) "$pkgTail $ver".trim() else pkgTail
                entry.takeIf { it.isNotBlank() }
            } else null
        }.orEmpty()
        if (famId.isNotBlank()) {
            val isAvail = famStatus == "available" ||
                (famStatus != "incompatible" && famStatus != "error" && famStatus != "not_installed" && famStatus != "disabled" && enabled.isNotEmpty())
            parsedPlugins += DevicePluginStatus(
                id = famId,
                name = famName,
                available = isAvail,
                activePlugins = enabled,
                hint = famHint
            )
        }
        if (enabled.isEmpty()) null else famId + "(" + enabled.size + ")"
    }.orEmpty()

    val pluginTools = (root["pluginTools"] as? JsonObject)?.get("plugins") as? JsonArray
    pluginTools?.forEach { item ->
        val po = item as? JsonObject ?: return@forEach
        val pkgName = po.text("packageName")
        val rawShort = po.text("shortName").ifBlank { pkgName.substringAfterLast('.') }
        val normalizedId = if (pkgName.contains(".yolo.", ignoreCase = true) || rawShort.contains("yolo", ignoreCase = true)) {
            "yolo"
        } else {
            rawShort
        }
        val status = po.text("status")
        if (normalizedId.isNotBlank() && parsedPlugins.none { it.id.equals(normalizedId, ignoreCase = true) }) {
            parsedPlugins += DevicePluginStatus(
                id = normalizedId,
                name = rawShort.ifBlank { normalizedId }.uppercase(),
                available = status == "available",
                activePlugins = listOfNotNull(pkgName.takeIf { it.isNotBlank() }),
                hint = po.text("trust")
            )
        }
    }

    val screen = screenSizeOf(root)
    return DeviceInfo(
        manufacturer = build?.text("manufacturer")?.ifEmpty { build.text("brand") }
            ?: root.text("manufacturer"),
        model = build?.text("model") ?: root.text("model"),
        androidRelease = build?.text("release") ?: root.text("androidRelease"),
        androidApi = build?.text("sdkInt") ?: root.text("androidApi"),
        versionName = host?.text("versionName") ?: root.text("versionName"),
        versionCode = host?.text("versionCode") ?: root.text("versionCode"),
        plugin = if (pluginNames.isEmpty()) root.text("plugin") else pluginNames.joinToString(", "),
        pluginId = host?.text("packageName") ?: root.text("pluginId"),
        process = host?.text("processName") ?: root.text("process"),
        time = root.text("time"),
        accessibilityReady = (acc?.get("operational") as? JsonPrimitive)?.contentOrNull == "true",
        batteryPercent = (root["battery"] as? JsonObject)?.text("percent").orEmpty(),
        plugins = parsedPlugins,
        screenWidth = screen.first,
        screenHeight = screen.second
    )
}
