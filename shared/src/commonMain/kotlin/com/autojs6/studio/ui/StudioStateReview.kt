package com.autojs6.studio.ui

import com.autojs6.studio.catalog.Catalog
import com.autojs6.studio.catalog.ParamKind
import com.autojs6.studio.diagnose.Diagnose
import com.autojs6.studio.diagnose.Level
import com.autojs6.studio.model.Block
import com.autojs6.studio.model.TreeOps
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal data class VariableInfo(val name: String, val source: String, val block: String, val references: List<String>)
private val identifier = Regex("[A-Za-z_$][A-Za-z0-9_$]*")
internal fun variablesOf(body: List<Block>): List<VariableInfo> {
    val refs = mutableMapOf<String, MutableSet<String>>()
    val defs = mutableListOf<Triple<String, String, String>>()
    TreeOps.walk(body) { b ->
        val def = Catalog.byType(b.type) ?: return@walk
        val reads = b.type in setOf("varAssign", "timerLap")
        val keys = Diagnose.identifierParams[b.type].orEmpty()
        if (!reads && b.type !in setOf("funcCall", "funcDef")) {
            keys.forEach { k ->
                val name = b.params[k]?.asText()?.trim().orEmpty()
                if (name.isNotEmpty()) defs += Triple(name, Catalog.cleanName(def), b.id)
            }
        }
        def.params.filter { it.kind == ParamKind.EXPR || it.kind == ParamKind.CODE || (reads && it.key in keys) }.forEach { p ->
            identifier.findAll(b.params[p.key]?.asText().orEmpty()).forEach {
                refs.getOrPut(it.value) { mutableSetOf() }.add(b.id)
            }
        }
    }
    return defs.map { (name, source, block) -> VariableInfo(name, source, block, refs[name]?.toList().orEmpty()) }
}

internal fun StudioState.openReview() {
    overlay = Overlay.REVIEW
    checkReadiness()
}

/** 逐台按地址绑定客户端，保持运行目标不变。检查不下发脚本或操作控件。 */
internal fun StudioState.checkReadiness(targets: List<String> = listOf(bridgeUrl)) {
    preflightJob?.cancel()
    val project = repo.current
    val device = normUrl(bridgeUrl)
    val known = project.bridge.devices.map { normUrl(it.url) }.toSet() + device
    val devices = targets.map(::normUrl).distinct().filter { it in known && it.isNotBlank() }
    preflight = "正在检查工程与设备…"
    preflightJob = scope.launch {
        val blocks = mutableListOf<Block>()
        fun collect(body: List<Block>) {
            for (block in body) {
                if (block.disabled) continue
                blocks += block
                block.children.values.forEach(::collect)
            }
        }
        collect(project.root.children["body"].orEmpty())
        project.modules.forEach { collect(it.children["body"].orEmpty()) }
        val apps = blocks.filter { it.type in setOf("launchPackage", "launchAndWait", "waitForPackage", "kitBoot") }
            .mapNotNull { it.params["pkg"]?.asText()?.takeIf(String::isNotBlank) }.distinct()
        val notes = mutableListOf<String>()
        if (project.root.children["body"].orEmpty().none { !it.disabled }) notes += "主程序为空或全部跳过"
        if (blocks.any { Catalog.byType(it.type)?.cat == "vision" }) {
            notes += if (blocks.any { it.type == "requestCapture" }) "截屏需在运行时由手机授权" else "请检查是否需要申请截屏权限"
        }
        suspend fun diagnose(info: com.autojs6.studio.bridge.DeviceInfo?) {
            val issues = withContext(Dispatchers.Default) { Diagnose.scan(project, info) }
            val errors = issues.filter { it.level == Level.ERROR }
            notes += if (errors.isEmpty()) "静态检查未发现错误" else "发现 ${errors.size} 个错误"
            (errors + issues.filter { it.level == Level.WARN }).take(5).forEach { notes += it.title }
        }
        if (devices.isEmpty()) {
            notes += "未配置真机，请先连接"
            diagnose(null)
        }
        for ((index, target) in devices.withIndex()) {
            if (project !== repo.current || device != normUrl(bridgeUrl)) break
            val title = project.bridge.devices.firstOrNull { normUrl(it.url) == target }?.name.orEmpty()
            notes += "\n${index + 1}. ${title.ifBlank { "当前设备" }}"
            preflight = notes.joinToString("\n") + " · 检查中…"
            runSuspendCatching {
                val client = boundDevice(target)
                val info = client.deviceInfo()
                notes += "${info.label} · Android ${info.androidRelease.ifBlank { "未知" }} · AutoJs6 ${info.versionName.ifBlank { "未知" }}"
                notes += if (info.screenWidth > 0 && info.screenHeight > 0) "${info.screenWidth} × ${info.screenHeight}" else "未提供分辨率"
                if (blocks.any { Catalog.byType(it.type)?.cat == "ui" || it.type == "autoWait" }) {
                    notes += if (info.accessibilityReady) "无障碍服务已就绪" else "请在手机上开启无障碍服务"
                }
                diagnose(info)
                if (apps.isNotEmpty()) {
                    val installed = client.listApps().map { it.first }.toSet()
                    apps.forEach { notes += if (it in installed) "已安装 · $it" else "应用列表中未发现 · $it" }
                }
            }.onFailure { notes += "设备检查未完成 · ${safeErrorMessage(it)}" }
        }
        preflight = if (project === repo.current && device == normUrl(bridgeUrl)) notes.joinToString("\n")
            else "设备或工程发生变化，请重新检查"
    }
}

internal fun StudioState.inspectValue(message: String): Boolean {
    if (!message.startsWith(WATCH_PREFIX)) return false
    val id = message.removePrefix(WATCH_PREFIX).substringBefore('|')
    val value = message.removePrefix(WATCH_PREFIX).substringAfter('|', "")
    if (watchEnabled && id.length in 1..120 && repo.blockById(id) != null && (value in setOf("true", "false") || value.toDoubleOrNull()?.isFinite() == true)) {
        watchValues = watchValues + (id to value.take(32))
    }
    return true
}

internal const val WATCH_PREFIX = com.autojs6.studio.runtime.RunTrace.VALUE_PREFIX
