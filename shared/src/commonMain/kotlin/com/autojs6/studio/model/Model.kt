package com.autojs6.studio.model

import androidx.compose.runtime.Immutable
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import com.autojs6.studio.platform.nextUniqueSeq
import com.autojs6.studio.platform.nowMillis
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlin.random.Random

/**
 * A single visual block. Children are keyed by slot name ("body", "else", "catch"…),
 * matching the original web model so existing .a6proj.json files still load.
 */
@Immutable
@Serializable
data class Block(
    val id: String,
    val type: String,
    val params: Map<String, ParamValue> = emptyMap(),
    val children: Map<String, List<Block>> = emptyMap(),
    /** C1：跳过（禁用）此积木；生成代码时只留一行注释。旧文件无此字段按 false 读取。 */
    val disabled: Boolean = false
)

/**
 * Parameter values are dynamically typed in the original model (text / number / bool),
 * so we keep the JSON union rather than coercing eagerly.
 */
@Immutable
@Serializable(with = ParamValueSerializer::class)
sealed interface ParamValue {
    data class Text(val value: String) : ParamValue
    data class Num(val value: Double) : ParamValue
    data class Bool(val value: Boolean) : ParamValue

    /** String form used by code generation, mirroring JS `String(v)`. */
    fun asText(): String = when (this) {
        is Text -> value
        is Num -> if (value == value.toLong().toDouble()) value.toLong().toString() else value.toString()
        is Bool -> if (value) "true" else "false"
    }

    fun asNumber(fallback: Double = 0.0): Double = when (this) {
        // NaN / ±Infinity 不是可用的数值：toDoubleOrNull 接受 "NaN"/"Infinity"，序列化后的非有限 Num
        // 也会读回成这类 Text。放行的话 sleep(Inf.toLong()) 就是永久挂起。fallback 传 NaN 的哨兵用法不受影响。
        is Num -> if (value.isFinite()) value else fallback
        is Text -> value.trim().toDoubleOrNull()?.takeIf { it.isFinite() } ?: fallback
        is Bool -> if (value) 1.0 else 0.0
    }

    fun asBool(): Boolean = when (this) {
        is Bool -> value
        is Num -> value != 0.0
        is Text -> value.isNotEmpty()
    }

    fun isBlank(): Boolean = this is Text && value.isBlank()

    companion object {
        fun of(raw: String?): ParamValue = Text(raw ?: "")
        fun of(raw: Number?): ParamValue = Num(raw?.toDouble() ?: 0.0)
        fun of(raw: Boolean?): ParamValue = Bool(raw == true)
    }
}

object ParamValueSerializer : kotlinx.serialization.KSerializer<ParamValue> {
    private val delegate = JsonPrimitive.serializer()
    private val element = JsonElement.serializer()

    override val descriptor = delegate.descriptor

    override fun serialize(encoder: kotlinx.serialization.encoding.Encoder, value: ParamValue) {
        val prim = when (value) {
            is ParamValue.Text -> JsonPrimitive(value.value)
            // JSON has no Infinity/NaN, and encoding one throws — which made the whole project
            // unsavable. Write it as text so the save goes through and codegen still sees it.
            is ParamValue.Num -> if (value.value.isFinite()) JsonPrimitive(value.value) else JsonPrimitive(value.asText())
            is ParamValue.Bool -> JsonPrimitive(value.value)
        }
        delegate.serialize(encoder, prim)
    }

    /**
     * 参数值只应是 primitive。手改文件或旧版本写出的 `{"ms": [500]}` / `{"name": {"a": 1}}`
     * 以前会让**整个工程**解析失败并进入只读保护；现在降级成它的 JSON 文本，
     * 其余积木照常读出来，这一项参数在编辑器里可见、可改。
     */
    override fun deserialize(decoder: kotlinx.serialization.encoding.Decoder): ParamValue {
        val el = decoder.decodeSerializableValue(element)
        val prim = el as? JsonPrimitive ?: return ParamValue.Text(el.toString())
        if (!prim.isString) {
            val numeric = prim.content.toDoubleOrNull()
            if (numeric != null) return ParamValue.Num(numeric)
            if (prim.content == "true" || prim.content == "false") return ParamValue.Bool(prim.content == "true")
        }
        return ParamValue.Text(prim.content)
    }
}

@Immutable
@Serializable
data class StudioModule(
    val id: String,
    val name: String,
    val args: String = "",
    val desc: String = "",
    val children: Map<String, List<Block>> = mapOf("body" to emptyList())
)

@Immutable
@Serializable
data class DeviceEntry(
    val url: String,
    val name: String = ""
)

@Immutable
@Serializable
data class BridgeSettings(
    val url: String = "",
    val devices: List<DeviceEntry> = emptyList(),
    /** ProxyPin MCP 已保存的设备列表（与 AutoJs6 的 devices 同级，可记忆/删除）。 */
    val proxyPinDevices: List<DeviceEntry> = emptyList()
)

@Immutable
@Serializable
data class AgentParamSpec(
    val name: String,
    val type: String = "string",
    val required: Boolean = true,
    val defaultValue: String = "",
    val description: String = ""
)

@Immutable
@Serializable
data class AgentExportMeta(
    val enabled: Boolean = false,
    val description: String = "",
    val risk: String = "normal",
    val confirm: String = "never",
    val timeoutMs: Long = 60_000L,
    val params: List<AgentParamSpec> = emptyList(),
    val tags: List<String> = emptyList()
)

@Immutable
@Serializable
data class Project(
    val name: String = "未命名项目",
    val root: Block = rootBlock(),
    val modules: List<StudioModule> = emptyList(),
    val bridge: BridgeSettings = BridgeSettings(),
    @SerialName("createdAt") val createdAt: Long = 0L,
    /**
     * R-2：工程被外部 MCP 补丁改过、且用户尚未确认。随工程一起落盘，重启/重新导入后仍然有效，
     * 真机运行前必须先确认。默认 false，旧工程文件无此字段时按 false 读取（向后兼容）。
     * 撤销到补丁前的快照时会自然恢复为 false。
     */
    @SerialName("externalPatchPending") val externalPatchPending: Boolean = false,
    /** C4：关联的手机工作区脚本路径（拉取/推送成功后记住，用于一键同步）。旧文件无此字段按空串读取。 */
    @SerialName("deviceScriptPath") val deviceScriptPath: String = "",
    /** AutoJs6 6.8.1 `@agent` 已登记脚本元数据；未启用或旧工程为 null。 */
    @SerialName("agentMeta") val agentMeta: AgentExportMeta? = null,
    /** P3：本地可执行断言测试 DSL；旧工程文件无此字段按 null 读取。 */
    @SerialName("testSuite") val testSuite: ProjectTestSuite? = null
) {
    companion object {
        fun rootBlock() = Block(
            id = "root",
            type = "program",
            params = emptyMap(),
            children = mapOf("body" to emptyList())
        )
    }
}

/**
 * Stable, collision-resistant ids, shaped like the web `b_<ts>_<n>` scheme.
 *
 * The old implementation bumped a shared `counter`, which is not thread-safe: two blocks created
 * from different threads in the same millisecond could receive the same id and then collide in
 * selection/undo. A random numeric suffix keeps the exact `b_<ts>_<digits>` shape the legacy
 * parity fixture normalises, without any shared mutable state.
 */
object Ids {
    fun next(): String = "b_" + nowMillis().toString(36) + "_" + nextUniqueSeq()

    fun nextWith(prefix: String): String =
        prefix + "_" + nowMillis().toString(36) + "_" + nextUniqueSeq()

    fun randomHex(len: Int = 8): String =
        (1..len).map { "0123456789abcdef"[Random.nextInt(16)] }.joinToString("")
}
