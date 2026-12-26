package com.autojs6.studio.ui

import com.autojs6.studio.config.VersionCode
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsText
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** GitHub 的「最新发布」接口：未登录也能读，限 60 次/小时 / IP，每次启动最多打一次。 */
const val RELEASES_LATEST_API = "https://api.github.com/repos/reason195/autojs6-studio/releases/latest"
const val RELEASES_PAGE = "https://github.com/reason195/autojs6-studio/releases/latest"

data class LatestRelease(val tag: String, val url: String)

/**
 * 检查更新：只读 GitHub 上最新发布的版本号，和当前安装的版本比一下。
 *
 * - 启动后的自动检查（宿主平台打开了 [com.autojs6.studio.platform.Platform.autoCheckUpdates] 时）
 *   只在发现新版本时弹一条提示；网络不通、被限流一律静默。
 * - 手动检查（「⋯ → 检查更新」）把结果写进 [StudioState.updateNote]；已经知道有新版本时再点一次直接打开发布页。
 */
fun StudioState.checkForUpdate(manual: Boolean) {
    if (updateChecking) return
    if (manual && updateReleaseUrl.isNotBlank()) {
        openReleasePage()
        return
    }
    updateChecking = true
    if (manual) updateNote = "正在检查更新…"
    scope.launch {
        val result = runCatching {
            parseLatestRelease(http.get(RELEASES_LATEST_API) { header("Accept", "application/vnd.github+json") }.bodyAsText())
        }
        updateChecking = false
        result.onSuccess { applyUpdateResult(it, manual) }
            .onFailure { if (manual) updateNote = "检查更新失败：连不上 GitHub（网络不通或被限流），稍后再试" }
    }
}

internal fun StudioState.applyUpdateResult(latest: LatestRelease, manual: Boolean) {
    val mine = platform.appVersion
    val compared = compareVersions(mine, latest.tag)
    when {
        compared == null -> if (manual) updateNote = "无法比较版本（当前显示为「$mine」）；最新发布是 ${latest.tag}"
        compared >= 0 -> if (manual) updateNote = "已是最新版本（$mine）"
        else -> {
            updateReleaseUrl = latest.url
            updateNote = "有新版本 ${latest.tag}（当前 $mine）——点这里打开发布页"
            if (!manual) toast("发现新版本 ${latest.tag}：「⋯ → 检查更新」可以打开发布页")
        }
    }
}

/** 打开发布页；系统不配合（没有默认浏览器等）就把地址复制出来，不让用户白点。 */
fun StudioState.openReleasePage() {
    val url = updateReleaseUrl.ifBlank { RELEASES_PAGE }
    if (!platform.openUrl(url)) {
        platform.copyToClipboard(url)
        toast("无法自动打开浏览器，发布页地址已复制：$url")
    }
}

fun StudioState.toggleCheckUpdatesOnStart() {
    checkUpdatesOnStart = !checkUpdatesOnStart
    persistUiState()
    toast(if (checkUpdatesOnStart) "已开启：启动后自动检查更新" else "已关闭：启动后不再联网检查更新")
}

/** 解析 GitHub `releases/latest` 的响应；不是合法响应时抛异常。tag 去掉前面的 `v`。 */
internal fun parseLatestRelease(json: String): LatestRelease {
    val obj = Json.parseToJsonElement(json).jsonObject
    val tag = obj["tag_name"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
    require(tag.isNotEmpty()) { "响应里没有 tag_name" }
    val url = obj["html_url"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty().ifEmpty { RELEASES_PAGE }
    return LatestRelease(tag.removePrefix("v"), url)
}

/** 比较两个 `x.y.z`：负数 = 有新版本，0 = 相同，正数 = 当前比发布的新。任一版本号不合规时返回 null，不猜。 */
internal fun compareVersions(current: String, latest: String): Int? = runCatching {
    VersionCode.of(current.trim().removePrefix("v")).compareTo(VersionCode.of(latest.trim().removePrefix("v")))
}.getOrNull()
