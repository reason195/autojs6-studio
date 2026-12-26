package com.autojs6.studio.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull

/**
 * 工程文件的宽松读入。
 *
 * 正常解析失败时才启用。手改文件、其它工具导出、旧版本写出的工程常见这几类结构问题，
 * 以前任何一种都会让**整个工程**打不开、落进只读保护，用户看到的是一份空白画布：
 *  - 积木没有 `id`，或 `id` / `type` 是 null：补新 id；空 `type` 的积木丢弃。
 *  - `params` / `children` 是 null 或不是对象：当作空。
 *  - `params` 里的值不是 primitive：保留为它的 JSON 文本（与 [ParamValueSerializer] 一致）。
 *  - 子积木列表里混进了非对象：丢弃该项。
 *
 * 写出统一走 [encode]，文件格式不变；嵌套超过 [MAX_NESTING] 的文件直接按读不出处理。
 */
object LenientProject {

    /** 与 [Project] 字段一一对应；仅 [root] 必须存在，其余缺失或类型不对时取默认值。 */
    @Serializable
    private data class LProject(
        val name: String? = null,
        val root: JsonElement? = null,
        val modules: JsonElement? = null,
        val bridge: JsonElement? = null,
        @SerialName("createdAt") val createdAt: Long? = null,
        @SerialName("externalPatchPending") val externalPatchPending: Boolean? = null,
        @SerialName("deviceScriptPath") val deviceScriptPath: String? = null,
        @SerialName("agentMeta") val agentMeta: JsonElement? = null,
        @SerialName("testSuite") val testSuite: JsonElement? = null
    )

    private val json = Json { ignoreUnknownKeys = true; coerceInputValues = true }

    /**
     * 工程文件唯一的写出格式：当前项目（project.json）与项目库（projects/<slot>.json）共用，
     * 两边写出的文本逐字一致。以前 ProjectRepo、ProjectLibrary 各配一个 Json（库里还多一个只影响
     * 读取的 isLenient），谁改了 encodeDefaults / prettyPrint，两边的文件格式就会悄悄分叉。
     */
    private val writer = Json { encodeDefaults = true }

    fun encode(p: Project): String = writer.encodeToString(Project.serializer(), p)

    /**
     * JSON 嵌套深度上限。每层积木约占 3 层（积木对象 → children → 槽位数组），600 约合 200 层积木，
     * 远超手工能搭出的深度。解码、[TreeOps]、归一化与代码生成都是递归的：超深文件以前在项目库的
     * 列表 / 切换 / 重命名里直接抛 StackOverflowError（只有 ProjectRepo.load 自己兜了 Throwable），
     * 现在在入口统一挡掉，按「读不出」交给调用方。
     */
    const val MAX_NESTING = 600

    /** [raw] 里 `{` / `[` 的嵌套是否超过 [limit]；字符串里的括号不算。只扫一遍，不递归。 */
    fun nestingExceeds(raw: String, limit: Int = MAX_NESTING): Boolean {
        var depth = 0
        var inStr = false
        var esc = false
        for (c in raw) {
            if (inStr) {
                when {
                    esc -> esc = false
                    c == '\\' -> esc = true
                    c == '"' -> inStr = false
                }
                continue
            }
            when (c) {
                '"' -> inStr = true
                '{', '[' -> if (++depth > limit) return true
                '}', ']' -> depth--
            }
        }
        return false
    }

    /**
     * 严格阶段不能带 coerceInputValues：它会把 `"params": null` 这类字段静默换成默认值，
     * 文件被判成「格式规范」，修补结果就不会落盘。
     */
    private val strict = Json { ignoreUnknownKeys = true }

    /**
     * 工程文件的统一读入入口：先按原格式严格解析，失败时再按宽松规则读一次。
     * 返回 null 表示连宽松规则也读不出来（不是 JSON、没有 root 等），由调用方按损坏文件处理。
     *
     * 第二个元素为 true 表示这次读取修补过内容，文件与内存里的工程已经不一致，应当尽快重新保存。
     */
    fun read(raw: String): Pair<Project, Boolean>? {
        if (nestingExceeds(raw)) return null
        runCatching { strict.decodeFromString(Project.serializer(), raw) }.getOrNull()?.let { return it to false }
        return parse(raw)?.let { it to true }
    }

    /**
     * 给导入入口用的读法：先严格解析，失败时再按宽松规则读一次；都读不出时返回 null，
     * 由调用方提示「不是可识别的工程文件」。
     */
    fun strictOrLenientProject(raw: String): Project? =
        read(raw)?.first

    /** 尽力读出工程；[raw] 连 JSON 都不是时返回 null（交给调用方按损坏文件处理）。 */
    fun parse(raw: String): Project? {
        if (nestingExceeds(raw)) return null
        val tree = runCatching { json.parseToJsonElement(raw) }.getOrNull() ?: return null
        val p = runCatching { json.decodeFromJsonElement(LProject.serializer(), tree) }.getOrNull() ?: return null
        val root = block(p.root?.let { it as? JsonObject })
            ?: return null
        return Project(
            name = p.name ?: "未命名项目",
            root = root,
            modules = p.modules.modules().mapNotNull { m ->
                val o = m as? JsonObject ?: return@mapNotNull null
                val name = o.text("name") ?: return@mapNotNull null
                StudioModule(
                    id = o.text("id")?.takeIf { it.isNotBlank() } ?: Ids.next(),
                    name = name,
                    args = o.text("args").orEmpty(),
                    desc = o.text("desc").orEmpty(),
                    children = o["children"].slots()
                )
            },
            bridge = p.bridge.let { it as? JsonObject }?.let { b ->
                BridgeSettings(
                    url = b.text("url").orEmpty(),
                    devices = b.devices("devices"),
                    proxyPinDevices = b.devices("proxyPinDevices")
                )
            } ?: BridgeSettings(),
            createdAt = p.createdAt ?: 0L,
            externalPatchPending = p.externalPatchPending ?: false,
            deviceScriptPath = p.deviceScriptPath ?: "",
            agentMeta = p.agentMeta?.let { el ->
                runCatching { json.decodeFromJsonElement(AgentExportMeta.serializer(), el) }.getOrNull()
            },
            testSuite = p.testSuite?.let { el ->
                runCatching { json.decodeFromJsonElement(ProjectTestSuite.serializer(), el) }.getOrNull()
            }
        )
    }

    private fun JsonObject.devices(key: String): List<DeviceEntry> =
        (this[key] as? JsonArray)?.mapNotNull { e ->
            val o = e as? JsonObject ?: return@mapNotNull null
            DeviceEntry(url = o.text("url") ?: return@mapNotNull null, name = o.text("name").orEmpty())
        }.orEmpty()

    /** `children` 的每个槽位：不是数组的槽位丢弃，数组里不是对象的项丢弃。 */
    private fun JsonElement?.slots(): Map<String, List<Block>> {
        val obj = this as? JsonObject ?: return emptyMap()
        val out = LinkedHashMap<String, List<Block>>()
        for ((slot, v) in obj) {
            val kids = (v as? JsonArray)?.mapNotNull { block(it as? JsonObject) }
                ?: continue
            out[slot] = kids
        }
        return out
    }

    private fun block(o: JsonObject?): Block? {
        o ?: return null
        val type = o.text("type")?.trim().orEmpty()
        if (type.isEmpty()) return null
        val params = LinkedHashMap<String, ParamValue>()
        (o["params"] as? JsonObject)?.forEach { (k, v) -> params[k] = toParam(v) }
        return Block(
            id = o.text("id")?.takeIf { it.isNotBlank() } ?: Ids.next(),
            type = type,
            params = params,
            children = o["children"].slots(),
            disabled = (o["disabled"] as? JsonPrimitive)?.booleanOrNull ?: false
        )
    }

    /** 只认字符串 / 数字 / 布尔；数组、对象、null 保留成 JSON 文本，积木和其余参数照常读出。 */
    private fun toParam(v: JsonElement): ParamValue = when (v) {
        is JsonPrimitive ->
            if (v.isString) ParamValue.Text(v.content) else v.booleanOrNull?.let { ParamValue.Bool(it) }
                ?: v.doubleOrNull?.let { ParamValue.Num(it) } ?: ParamValue.Text(v.content)
        else -> ParamValue.Text(v.toString())
    }

    private fun JsonObject.text(key: String): String? =
        (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

    private fun JsonElement?.modules(): List<JsonElement> = (this as? JsonArray)?.toList().orEmpty()
}
