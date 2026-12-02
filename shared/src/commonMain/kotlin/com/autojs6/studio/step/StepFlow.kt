package com.autojs6.studio.step

import com.autojs6.studio.model.Block
import com.autojs6.studio.model.Ids
import com.autojs6.studio.model.ParamValue
import com.autojs6.studio.model.newBlock

/**
 * 交互式单步识别-生成：用户在被自动化 App 上一步步点，每次点击都
 *  ① 真实下发到手机（bridge.uiClick），让目标 App 翻到下一屏；
 *  ② 在 App 里记下「这一步点了什么 / 插了什么模板动作」，攒成脚本。
 *
 * 每一步都既能回放（真机点击）又能落成积木（生成脚本），两种用途共用一份数据。
 */
sealed interface StepEntry {
    val id: String
    val label: String

    /** 转成脚本积木：节点点击 → 等它可见再点它；模板动作 → 对应该动作的积木序列。 */
    fun toBlocks(): List<Block>
}

/**
 * 定位方式归一化。
 *
 * 候选有三种来源：界面树 text / desc，以及无障碍不可用时的 OCR 文字。
 * 但脚本积木（kitWaitFor / kitClick）只认 text 与 desc，真机 ui_click 的选择器也只有
 * text / textContains / desc …，没有 "ocr" 这个键。OCR 出来的文字本来就是屏幕上的文案，
 * 所以一律按 text + contains 落地，否则生成的脚本里会写进一个不存在的定位方式、运行时静默失败。
 */
fun locatorBy(by: String): String = if (by == "ocr") "text" else by

/**
 * 匹配模式：节点自身可点（[exact]）时用「精确等于」——页面上同时存在「推荐」与「特价推荐」
 * 时只命中前者；文案在不可点子节点上或来自 OCR 时用 contains（运行时另有「精确相等优先」兜底）。
 */
fun locatorMatch(by: String, exact: Boolean = false): String =
    if (exact && by != "ocr") "eq" else "contains"

/** 用户点了识别列表里的某个可点按钮：真实点击它，并记下「点这个按钮」。 */
data class NodeTapStep(
    override val id: String,
    val by: String,   // "text" | "desc" | "ocr"（OCR 会在生成时归一到 text）
    val value: String,
    val pkg: String = "",
    /** 节点自身可点：脚本按「精确等于」匹配，不会被「特价推荐」这类长文案抢走。 */
    val exact: Boolean = false
) : StepEntry {
    override val label: String get() = if (by == "ocr") "点文字「$value」（OCR）" else "点「$value」"

    override fun toBlocks(): List<Block> {
        val loc = locatorBy(by)
        val match = locatorMatch(by, exact)
        return listOf(
            newBlock(
                "kitWaitFor",
                mapOf(
                    "by" to ParamValue.Text(loc),
                    "match" to ParamValue.Text(match),
                    "value" to ParamValue.Text(value),
                    "timeoutMs" to ParamValue.Num(12000.0)
                )
            ),
            newBlock(
                "kitClick",
                mapOf(
                    "by" to ParamValue.Text(loc),
                    "match" to ParamValue.Text(match),
                    "value" to ParamValue.Text(value)
                )
            )
        )
    }
}

/** 用户插的一条模板动作（等待 / 关弹窗 / 等倒计时 / 检测跳 App），可扩展。 */
data class TemplateStep(
    override val id: String,
    val templateId: String,
    override val label: String,
    val blocks: List<Block>
) : StepEntry {
    override fun toBlocks(): List<Block> = blocks
}

/**
 * 可扩展的模板动作表：加一个新动作 = 在这个列表末尾加一项。
 * 每个动作有 id / 展示名 / 一行描述 / 生成积木的回调。
 */
data class TemplateActionDef(
    val id: String,
    val title: String,
    val desc: String,
    val build: () -> List<Block>
)

object StepTemplates {
    /** 「等待 N 秒」：N 由用户在插入时选择，其余参数固定。 */
    fun waitSeconds(defId: String, seconds: Int): TemplateStep {
        val sec = seconds.coerceAtLeast(1)
        val label = "等 $sec 秒"
        return TemplateStep(
            id = defId,
            templateId = "wait",
            label = label,
            blocks = listOf(
                newBlock("log", mapOf("text" to ParamValue.Text("等待 $sec 秒"))),
                newBlock("sleep", mapOf("ms" to ParamValue.Num((sec * 1000).toDouble())))
            )
        )
    }

    /** 「检测弹窗并关闭」：护栏 runtime 的 dismissDialogs() 只点取消/暂不/以后再说类按钮。
     *  用 kitGuard 把风控 + 系统弹窗 + 危险页面一起兜住。 */
    fun closeDialogs(defId: String): TemplateStep = TemplateStep(
        id = defId,
        templateId = "closeDialogs",
        label = "检测弹窗并关闭",
        blocks = listOf(
            newBlock("kitGuard")
        )
    )

    /** 「检测倒计时器并等待」：等屏幕上倒计时归零 + 余量（kitWaitCountdown）。 */
    fun waitCountdown(defId: String, minSec: Int = 12, graceSec: Int = 2): TemplateStep = TemplateStep(
        id = defId,
        templateId = "waitCountdown",
        label = "等倒计时归零",
        blocks = listOf(
            newBlock(
                "kitWaitCountdown",
                mapOf(
                    "minDwellSec" to ParamValue.Num(minSec.toDouble()),
                    "graceSec" to ParamValue.Num(graceSec.toDouble())
                )
            )
        )
    )

    /** 「检测是否跳转到其他 App」：目标 App 不在前台时用 launch 拉回（recoverForeground）。 */
    fun ensureForeground(defId: String): TemplateStep = TemplateStep(
        id = defId,
        templateId = "ensureForeground",
        label = "检测跳转并拉回",
        blocks = listOf(
            newBlock("kitEnsureForeground")
        )
    )

    /**
     * 「做任务循环」：扫面板 → 做「去完成」→ 等倒计时 → 领取，直到没有可做的。
     * 这是 jd_家电家居.js 等跑通脚本的核心，收成一个动作后分步搭建也能复现同类脚本。
     */
    fun taskLoop(defId: String, doLabel: String = "去完成", claimLabel: String = "领取|点击领取|立即领取", maxRounds: Int = 30): TemplateStep = TemplateStep(
        id = defId,
        templateId = "taskLoop",
        label = "做任务循环（点「$doLabel」→ 等倒计时 → 领取）",
        blocks = listOf(
            newBlock(
                "kitTaskLoop",
                mapOf(
                    "doLabel" to ParamValue.Text(doLabel),
                    "claimLabel" to ParamValue.Text(claimLabel),
                    "maxRounds" to ParamValue.Num(maxRounds.toDouble())
                )
            )
        )
    )

    val menu: List<TemplateActionDef> = listOf(
        TemplateActionDef("taskLoop", "做任务循环", "扫面板 → 做「去完成」→ 等倒计时 → 领取，直到做完（京东任务面板通用）", { taskLoop(Ids.next()).blocks }),
        TemplateActionDef("wait", "等待 N 秒", "原地停 N 秒，适合等动画/加载", { waitSeconds(Ids.next(), 3).blocks }),
        TemplateActionDef("closeDialogs", "检测弹窗并关闭", "只点「取消/暂不/以后再说」，不代授权", { closeDialogs(Ids.next()).blocks }),
        TemplateActionDef("waitCountdown", "检测倒计时器并等待", "等倒计时归零 + 2s 余量（浏览时长类任务）", { waitCountdown(Ids.next()).blocks }),
        TemplateActionDef("ensureForeground", "检测是否跳转到其他 App", "离开目标 App 时自动 launch 拉回（防跳飞）", { ensureForeground(Ids.next()).blocks })
    )

    fun byId(id: String): TemplateActionDef? = menu.firstOrNull { it.id == id }
}
/**
 * 已录步骤的纯函数编辑：删除 / 上移 / 下移 / 撤销最后一步 / 统计积木数。
 *
 * 抽成纯函数的原因：界面只负责画按钮，顺序和边界（第一条不能再上移、最后一条不能再下移）
 * 全在这里定死，单元测试不用起 Compose 就能覆盖。
 */
fun List<StepEntry>.withEntryRemoved(id: String): List<StepEntry> = filterNot { it.id == id }

/** delta = -1 上移，+1 下移；越界时原样返回（不抛异常，按钮可以一直点）。 */
fun List<StepEntry>.withEntryMoved(id: String, delta: Int): List<StepEntry> {
    val from = indexOfFirst { it.id == id }
    if (from < 0 || isEmpty()) return this
    val to = (from + delta).coerceIn(0, lastIndex)
    if (to == from) return this
    val out = toMutableList()
    val item = out.removeAt(from)
    out.add(to, item)
    return out
}

/** 撤销最后一步：误点了真机（比如点到广告）时先把它从脚本里去掉。 */
fun List<StepEntry>.withoutLast(): List<StepEntry> = if (isEmpty()) this else dropLast(1)

/** 生成时会写出多少个积木（步骤预览与「生成」按钮上的数字共用）。 */
fun List<StepEntry>.totalBlockCount(): Int = sumOf { it.toBlocks().size }

/**
 * 分步搭建的「下一步点哪」提示。
 *
 * 这个页面上有 5 个带圈编号的区块，空手进来最容易卡在「不知道先点哪个」。
 * 提示只给一条、且永远指向当前唯一该做的动作，按流程先后排优先级：
 * 忙 → 先等；没连真机 → 去连接；没目标 App → 先识别；识别不到节点 → 说明原因；没步骤 → 点一个；有步骤 → 可以生成。
 */
fun stepperHint(
    busy: Boolean,
    connected: Boolean,
    hasTarget: Boolean,
    candidateCount: Int,
    entryCount: Int,
    hasWaitDialog: Boolean = false
): String = when {
    busy -> "正在处理，等这一步完成（最长约 12 秒）。"
    hasWaitDialog -> "填好秒数后点「插入」。"
    !connected -> "先连真机：点顶部「连接」读设备，连上后这里才能识别页面。"
    !hasTarget -> "第一步：把手机切到要自动化的 App，再点「② 识别当前页节点」。"
    candidateCount == 0 -> "没读到可点按钮：确认目标 App 在前台，再点「② 识别」；无障碍不可用时改用「OCR 识别」。"
    entryCount == 0 -> "第二步：点上面任意一个可点节点——它会真的点一下手机，并记成脚本的第 1 步。"
    else -> "继续点下一个节点，或点「▶ 生成脚本」把 $entryCount 步拼成脚本。"
}

// ============================================================================
// 草稿持久化
// ============================================================================

/**
 * 「分步搭建」的草稿。
 *
 * 录步骤要一步步真机点击，一次误杀进程或切出后台被系统回收就全没了——这是这个功能
 * 最贵的一次失败。所以每次改动都落盘，下次进来接着录；生成脚本后草稿自动清空。
 */
@kotlinx.serialization.Serializable
data class StepDraftDto(
    val targetPkg: String = "",
    val targetApp: String = "",
    val entries: List<StepEntryDto> = emptyList()
)

/** 单条步骤的落盘形式：node（点了哪个按钮）/ tpl（插了哪段动作，含积木参数）。 */
@kotlinx.serialization.Serializable
data class StepEntryDto(
    val kind: String,
    val id: String,
    val by: String = "",
    val value: String = "",
    val pkg: String = "",
    val exact: Boolean = false,
    val templateId: String = "",
    val label: String = "",
    val blocks: List<Block> = emptyList()
)

fun List<StepEntry>.toDtos(): List<StepEntryDto> = map { e ->
    when (e) {
        is NodeTapStep -> StepEntryDto(
            kind = "node", id = e.id, by = e.by, value = e.value, pkg = e.pkg, exact = e.exact
        )
        is TemplateStep -> StepEntryDto(
            kind = "tpl", id = e.id, templateId = e.templateId, label = e.label, blocks = e.blocks
        )
    }
}

/** 反序列化时挡住坏数据：缺 id 或 node 没有 value 的条目直接丢掉，不让它变成空点击步骤。 */
fun List<StepEntryDto>.toSteps(): List<StepEntry> = mapNotNull { d ->
    when (d.kind) {
        "node" -> if (d.id.isBlank() || d.value.isBlank()) null
        else NodeTapStep(id = d.id, by = d.by.ifBlank { "text" }, value = d.value, pkg = d.pkg, exact = d.exact)
        "tpl" -> if (d.id.isBlank()) null
        else TemplateStep(id = d.id, templateId = d.templateId, label = d.label, blocks = d.blocks)
        else -> null
    }
}

/**
 * 草稿 JSON：宽容解析（旧版本多出来的字段不影响恢复），编码时保留默认值，
 * 否则空字段会被省略、恢复时拿不到原始结构。
 */
val stepDraftJson: kotlinx.serialization.json.Json = kotlinx.serialization.json.Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
}
