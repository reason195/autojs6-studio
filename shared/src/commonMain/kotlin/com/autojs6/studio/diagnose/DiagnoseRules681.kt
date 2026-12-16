package com.autojs6.studio.diagnose

import com.autojs6.studio.bridge.DeviceInfo
import com.autojs6.studio.model.Block
import com.autojs6.studio.model.Project

private val REGEX_META_DIAG_RE = Regex("""[\^$.*+?\[\](){}|\\]""")
private val MATCHES_BY_SET = setOf("textMatches", "descMatches", "contentMatches", "idMatches", "classNameMatches")
private val V681_NATIVE_BLOCK_TYPES = setOf(
    "smartClick", "clickIfExists", "clickAny", "scrollUntil",
    "typeInto", "dismissPopups", "waitForStable", "waitForGone",
    "launchAndWait", "backUntil", "backToApp", "toggleNode",
    "selectClick", "agentResult"
)

/**
 * AutoJs6 `6.8.1` 专属静态诊断规则（拆出独立文件，避免超过 Diagnose.kt 的单文件预算）。
 */
internal object DiagnoseRules681 {

    fun scan(project: Project, deviceInfo: DeviceInfo?, add: (Issue) -> Unit) {
        fun walk(list: List<Block>, scope: String) {
            list.forEachIndexed { idx, b ->
                val loc = "$scope · 第 ${idx + 1} 块"
                val by = b.params["by"]?.asText().orEmpty()
                val value = b.params["value"]?.asText().orEmpty()
                if (by in MATCHES_BY_SET && value.isNotBlank() && !REGEX_META_DIAG_RE.containsMatchIn(value)) {
                    val rec = by.removeSuffix("s")
                    add(
                        Issue(
                            level = Level.INFO,
                            title = "$by(\"$value\") 要求整串精确匹配",
                            hint = "AutoJs6 6.8.1 推荐改用 $rec（子串正则）或 ${by.removeSuffix("Matches")}Contains（包含）",
                            loc = loc,
                            blockId = b.id,
                            ruleId = "matches_whole_string_literal",
                            plainReason = "正则 Matches 必须整段文字完全一致才能匹配，多一个符号或空格就会点空。"
                        )
                    )
                }
                if (b.type == "selectClick" && b.params["query"]?.asText().isNullOrBlank()) {
                    add(
                        Issue(
                            level = Level.ERROR,
                            title = "字符串选择器语法为空",
                            hint = "请填写如 text=登录 clickable 或 text~=立即.* clickable",
                            loc = loc,
                            blockId = b.id,
                            ruleId = "empty_select_syntax",
                            plainReason = "没有填写选择器条件，真机运行时无法定位任何控件。"
                        )
                    )
                }
                if (b.type in V681_NATIVE_BLOCK_TYPES && deviceInfo != null) {
                    val vc = deviceInfo.versionCode.toIntOrNull()
                    if (vc != null && vc in 1 until 5298) {
                        add(
                            Issue(
                                level = Level.WARN,
                                title = "当前真机 AutoJs6 版本较旧（build $vc），可能不支持 6.8.1 原生积木 ${b.type}",
                                hint = "建议将手机端 AutoJs6 升级至 6.8.1（build 7732）及 MCP Server 1.4.0",
                                loc = loc,
                                blockId = b.id,
                                ruleId = "host_version_too_old",
                                plainReason = "手机上的 AutoJs6 版本太旧，跑新版原生积木可能会提示函数不存在。"
                            )
                        )
                    }
                }
                b.children.values.forEach { walk(it, scope) }
            }
        }
        walk(project.root.children["body"].orEmpty(), "主程序")
        project.modules.forEach { m -> walk(m.children["body"].orEmpty(), "模块「${m.name}」") }
    }
}
