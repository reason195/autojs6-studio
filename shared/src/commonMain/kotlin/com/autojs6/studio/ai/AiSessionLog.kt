package com.autojs6.studio.ai

import com.autojs6.studio.ai.BlockPatchOp
import com.autojs6.studio.security.Redaction
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * P4：可选的 AI 会话与来源追踪记录。
 *
 * 只保存：时间、入口、Provider/模型、脱敏后的请求摘要、来源引用（积木/诊断/方案）、
 * 应用补丁 ID 与本地验证结果。默认不保存原始密钥、完整工程、抓包原文或完整敏感上下文。
 */
@Serializable
data class AiSessionEntry(
    val id: String,
    val at: Long,
    /** 记录时的本机可读时间（YYYY-MM-DD HH:mm），便于界面直接显示。 */
    val atText: String = "",
    val kind: String,
    val title: String,
    val provider: String = "",
    val model: String = "",
    /** 已脱敏的请求摘要（最多 400 字，构造时强制脱敏）。 */
    val requestSummary: String = "",
    /** 来源引用：如 "block:xxx" / "issue:rule@loc" / "candidate:cand-1"。 */
    val references: List<String> = emptyList(),
    /** 发起时的工程名（便于区分）。 */
    val projectName: String = "",
    val status: String = "recorded",
    /** 用户确认后真正应用到工程的补丁 ID。 */
    val appliedPatchIds: List<String> = emptyList(),
    /** 本地验证结果（如 "本地校验通过 / 2/3 用例通过 / 静态诊断 4→2"）。 */
    val verification: String = "",
    /** 数据位置说明：localFile 或 memory（本次会话未持久化）。 */
    val storage: String = "localFile",
    /** 请求数据发往的位置说明（云端模型服务 / 本地模型服务 / 自动路由）。 */
    val dataBoundary: String = ""
)

/** 单个记录最多保存 200 条；数据以本机文本文件保存，可一键清除。 */
object AiSessionLog {
    const val PATH = "a6studio.ai.sessions.v1"
    const val MAX_ENTRIES = 200
    const val SUMMARY_MAX = 400

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val WS_RE = Regex("\\s+")

    fun sanitizeSummary(text: String): String {
        val safe = Redaction.redactTextPatterns(
            text,
            maxStringLength = SUMMARY_MAX
        ).text
        return safe.replace(WS_RE, " ").trim().take(SUMMARY_MAX)
    }

    fun sanitizeReferences(refs: List<String>): List<String> =
        refs.map { Redaction.redactAndTruncate(it.trim(), 120) }.filter { it.isNotEmpty() }.distinct().take(12)

    fun newEntry(
        kind: String,
        title: String,
        provider: String = "",
        model: String = "",
        requestSummary: String = "",
        references: List<String> = emptyList(),
        projectName: String = "",
        status: String = "recorded",
        appliedPatchIds: List<String> = emptyList(),
        verification: String = "",
        storage: String = "localFile",
        dataBoundary: String = "",
        at: Long = com.autojs6.studio.platform.nowMillis()
    ): AiSessionEntry = AiSessionEntry(
        id = "s_" + com.autojs6.studio.model.Ids.randomHex(10),
        at = at,
        atText = localTimeText(),
        kind = kind.take(24),
        title = sanitizeSummary(title).take(80),
        provider = Redaction.redactAndTruncate(provider, 40),
        model = Redaction.redactAndTruncate(model, 80),
        requestSummary = sanitizeSummary(requestSummary),
        references = sanitizeReferences(references),
        projectName = sanitizeSummary(projectName).take(60),
        status = Redaction.redactAndTruncate(status, 30),
        appliedPatchIds = appliedPatchIds.take(6),
        verification = sanitizeSummary(verification),
        storage = storage,
        dataBoundary = dataBoundary.take(40)
    )

    private fun localTimeText(): String {
        val t = com.autojs6.studio.platform.nowLocal()
        fun p(n: Int) = n.toString().padStart(2, '0')
        return "${t.year}-${p(t.month)}-${p(t.day)} ${p(t.hour)}:${p(t.minute)}"
    }

    /** 明确每个 Provider 的数据位置（按实际端点主机判断，界面展示用，不代表绝对安全）。 */
    fun providerLocationLabel(pid: LlmProviderId, config: LlmConfig = LlmConfig()): String =
        config.providerDataBoundaryLabel(pid)

    fun encode(entries: List<AiSessionEntry>): String = json.encodeToString(
        kotlinx.serialization.builtins.ListSerializer(AiSessionEntry.serializer()),
        entries.takeLast(MAX_ENTRIES)
    )

    fun decode(raw: String?): List<AiSessionEntry> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            json.decodeFromString(
                kotlinx.serialization.builtins.ListSerializer(AiSessionEntry.serializer()),
                raw
            ).takeLast(MAX_ENTRIES)
        }.getOrDefault(emptyList())
    }

    /** 兼容未来对象包装 `{"version":1,"entries":[...]}` 的读取。 */
    fun decodeAny(raw: String?): List<AiSessionEntry> {
        if (raw.isNullOrBlank()) return emptyList()
        decode(raw).takeIf { it.isNotEmpty() }?.let { return it }
        return runCatching {
            val obj = json.parseToJsonElement(raw) as? JsonObject ?: return emptyList()
            val arr = obj["entries"] as? JsonArray ?: return emptyList()
            arr.takeLast(MAX_ENTRIES).mapNotNull { el ->
                (el as? JsonObject)?.let { o ->
                    AiSessionEntry(
                        id = (o["id"] as? JsonPrimitive)?.content ?: "",
                        at = (o["at"] as? JsonPrimitive)?.content?.toLongOrNull() ?: 0L,
                        atText = (o["atText"] as? JsonPrimitive)?.content ?: "",
                        kind = (o["kind"] as? JsonPrimitive)?.content ?: "",
                        title = (o["title"] as? JsonPrimitive)?.content ?: "",
                        provider = (o["provider"] as? JsonPrimitive)?.content ?: "",
                        model = (o["model"] as? JsonPrimitive)?.content ?: "",
                        requestSummary = (o["requestSummary"] as? JsonPrimitive)?.content ?: "",
                        references = (o["references"] as? JsonArray)?.mapNotNull {
                            (it as? JsonPrimitive)?.content
                        }.orEmpty(),
                        projectName = (o["projectName"] as? JsonPrimitive)?.content ?: "",
                        status = (o["status"] as? JsonPrimitive)?.content ?: "",
                        appliedPatchIds = (o["appliedPatchIds"] as? JsonArray)?.mapNotNull {
                            (it as? JsonPrimitive)?.content
                        }.orEmpty(),
                        verification = (o["verification"] as? JsonPrimitive)?.content ?: "",
                        storage = (o["storage"] as? JsonPrimitive)?.content ?: "localFile",
                        dataBoundary = (o["dataBoundary"] as? JsonPrimitive)?.content ?: ""
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    /** 应用补丁后给对应的最近记录补上补丁 ID 与验证结果，返回新列表。 */
    fun attachPatchResult(
        entries: List<AiSessionEntry>,
        entryId: String,
        patchId: String,
        verification: String
    ): List<AiSessionEntry> = entries.map { e ->
        if (e.id != entryId) e
        else e.copy(
            status = "applied",
            appliedPatchIds = (e.appliedPatchIds + patchId).takeLast(6),
            verification = sanitizeSummary(verification)
        )
    }

    fun newPatchId(ops: List<BlockPatchOp>): String = newPatchIdForCount(ops.size)

    fun newPatchIdForCount(count: Int): String =
        "p_" + com.autojs6.studio.model.Ids.randomHex(8) + "_" + count.coerceAtLeast(0)
}
