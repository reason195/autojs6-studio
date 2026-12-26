package com.autojs6.studio.ai

import com.autojs6.studio.bridge.parseCompactUiDump
import com.autojs6.studio.model.LayoutNode

/**
 * 独立于大模型的高危动作硬拦截护栏：
 * 任何支付、下单、转账、删除、注销、授权、验证码等高风险操作必须经用户明确点击「允许」才放行。
 */
object HighRiskActionGuard {
    private val HIGH_RISK_KEYWORDS = listOf(
        "立即支付", "确认支付", "去付款", "确认付款", "付款", "支付", "支付密码",
        "立即下单", "提交订单", "确认购买", "立即购买", "去结算", "结算",
        "转账", "确认转账", "提现", "充值", "发红包", "打赏",
        "永久删除", "彻底删除", "删除账号", "删除", "清空全部", "解除绑定", "解绑",
        "注销账号", "注销", "确认授权", "同意授权", "授权", "免密", "自动续费", "确认续费",
        "获取验证码", "发送验证码", "验证码",
        "同意协议", "同意并继续", "卸载", "恢复出厂", "格式化"
    )

    private val NODE_TARGET_ACTIONS = setOf(
        AgentActionType.CLICK_NODE,
        AgentActionType.CLICK_XY,
        AgentActionType.INPUT_TEXT
    )

    fun detectRiskReason(
        decision: AgentDecision,
        targetNode: LayoutNode?,
        observation: AgentObservation? = null
    ): String? {
        if (decision.riskReason.isNotBlank()) return decision.riskReason.trim()
        // 打开链接不看“文案关键词”：屏幕文本可被注入。非 http(s) scheme（intent/file/content…）
        // 一律人工确认，避免页面文字诱导 AI 无确认拉起任意组件。
        if (decision.action == AgentActionType.OPEN_URL) {
            val scheme = decision.url.trim().substringBefore(':', "").lowercase()
            if (scheme != "http" && scheme != "https") {
                return "要打开非 http(s) 链接（${scheme.ifBlank { "空 scheme" }}），可能触发系统组件或本地文件，需人工确认"
            }
        }
        if (decision.action !in setOf(
                AgentActionType.CLICK_NODE,
                AgentActionType.CLICK_XY,
                AgentActionType.INPUT_TEXT,
                AgentActionType.OPEN_URL
            )
        ) {
            return null
        }

        // 解析动作真正指向的节点：此前只看 nodeIndex 对应的节点，模型改用 nodeRef / by-value /
        // 坐标绕过 nodeIndex 时（甚至故意把 nodeIndex 设为 null），实际点击的“立即支付”完全
        // 不在关键词检查范围内。这里把三类目标都还原出来再判断。
        val observedNodes = observation?.nodes.orEmpty()
        val compactNodes = observation?.compactTreeText
            ?.takeIf { it.isNotBlank() }
            ?.let { runCatching { parseCompactUiDump(it).nodes }.getOrDefault(emptyList()) }
            .orEmpty()
        var resolved = false
        val nodeContext = StringBuilder()
        fun appendNode(text: String, desc: String, id: String) {
            if (text.isNotBlank()) nodeContext.append(text).append(' ')
            if (desc.isNotBlank()) nodeContext.append(desc).append(' ')
            if (id.isNotBlank()) nodeContext.append(id).append(' ')
        }
        if (targetNode != null) {
            resolved = true
            appendNode(targetNode.text, targetNode.desc, targetNode.id)
        }
        val ref = decision.nodeRef.trim()
        if (ref.isNotEmpty()) {
            val refNode = compactNodes.firstOrNull { it.ref.equals(ref, ignoreCase = true) }
            if (refNode != null) {
                resolved = true
                appendNode(refNode.text, refNode.desc, refNode.id)
            }
        }
        if (decision.value.isNotBlank()) {
            val by = decision.by.trim().lowercase()
            val v = decision.value.trim()
            val matched = observedNodes.filter { n ->
                when (by) {
                    "text" -> n.text == v
                    "textcontains" -> n.text.contains(v, ignoreCase = true)
                    "textmatches", "textmatch" -> runCatching { Regex(v).containsMatchIn(n.text) }.getOrDefault(false)
                    "desc" -> n.desc == v
                    "desccontains" -> n.desc.contains(v, ignoreCase = true)
                    "descmatches", "descmatch" -> runCatching { Regex(v).containsMatchIn(n.desc) }.getOrDefault(false)
                    "id" -> n.id == v || n.id.endsWith("/" + v)
                    "idcontains", "idmatch" -> n.id.contains(v, ignoreCase = true)
                    else -> n.text == v || n.desc == v || n.id == v
                }
            }
            if (matched.isNotEmpty()) {
                resolved = true
                matched.take(6).forEach { appendNode(it.text, it.desc, it.id) }
            }
        }
        if (decision.action == AgentActionType.CLICK_XY) {
            val x = decision.x ?: targetNode?.centerX
            val y = decision.y ?: targetNode?.centerY
            if (x != null && y != null) {
                val hitNode = observedNodes
                    .filter { it.hasValidBounds && x >= it.left && x <= it.right && y >= it.top && y <= it.bottom }
                    .sortedWith(
                        compareByDescending<LayoutNode> { it.clickable }
                            .thenBy { (it.right - it.left).toLong() * (it.bottom - it.top).toLong() }
                            .thenByDescending { it.depth }
                    )
                    .firstOrNull()
                if (hitNode != null) {
                    resolved = true
                    appendNode(hitNode.text, hitNode.desc, hitNode.id)
                }
            }
        }

        val combined = buildString {
            append(decision.label).append(' ')
            append(decision.value).append(' ')
            append(decision.text).append(' ')
            append(decision.url).append(' ')
            append(nodeContext)
        }
        val hit = HIGH_RISK_KEYWORDS.firstOrNull { kw -> combined.contains(kw, ignoreCase = true) }
        if (hit != null) return "动作涉及敏感操作「$hit」，需人工确认后才允许执行"
        // 目标解析不出来时无法排除风险（例如 nodeRef 已过期/选择器未命中/坐标落在无节点区域），
        // 一律默认人工确认，不能再“没看到关键词就放行”。
        if (decision.action in NODE_TARGET_ACTIONS && !resolved) {
            return when (decision.action) {
                AgentActionType.CLICK_XY ->
                    "坐标点击 (${decision.x ?: "?"},${decision.y ?: "?"}) 未匹配到界面节点，无法确认目标内容，需人工确认后才允许执行"
                else ->
                    "未能解析到目标控件（节点引用/选择器在当前界面不存在），无法确认操作内容，需人工确认后才允许执行"
            }
        }
        return null
    }
}
