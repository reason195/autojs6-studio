package com.autojs6.studio.ui.canvas

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddCircle
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Clear
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.zIndex
import com.autojs6.studio.step.RepeatedBlockPattern
import com.autojs6.studio.step.detectRepeatedBlockPatterns
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.autojs6.studio.catalog.BlockDef
import com.autojs6.studio.catalog.Catalog
import com.autojs6.studio.catalog.ParamDef
import com.autojs6.studio.catalog.ParamKind
import com.autojs6.studio.catalog.SelectOption
import com.autojs6.studio.model.Block
import com.autojs6.studio.model.ParamValue
import com.autojs6.studio.model.Project
import com.autojs6.studio.model.Scope
import com.autojs6.studio.picker.PickKind
import com.autojs6.studio.store.ProjectRepo
import com.autojs6.studio.ui.Palette as P
import com.autojs6.studio.ui.components.EmptyHint
import com.autojs6.studio.ui.components.EmptyStateCard
import com.autojs6.studio.ui.components.StudioCard
import com.autojs6.studio.ui.currentStudioStyle
import com.autojs6.studio.ui.fields.InlineField
import com.autojs6.studio.ui.panes.SmallButton

/** Blocks that can have a param picked from the device, and which kind of pick it is. */
// 积木参数行、字段编辑器与摘要格式化（从 CanvasPanel.kt 拆出）。

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ParamRow(
    block: Block,
    params: List<ParamDef>,
    repo: ProjectRepo,
    onPick: (String, String, PickKind) -> Unit,
    onCommit: () -> Unit
) {
    FlowRow(
        Modifier.fillMaxWidth().padding(start = 13.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        params.forEach { param ->
            val value = block.params[param.key]?.takeUnless { it.isBlank() } ?: param.default
            if (block.type == "comment" && param.key == "text") {
                CommentParamField(block, param, value, repo, onCommit)
                return@forEach
            }
            if (param.kind == ParamKind.CODE) {
                CodeParamField(block, param, value, repo, onCommit)
                return@forEach
            }
            // 参数下面跟一行人话说明：内容在 ParamHint（独立文件），文案在 Friendly.paramHint。
            Column(Modifier.align(Alignment.CenterVertically)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (param.kind == ParamKind.CHECKBOX) {
                        CheckChip(param.label, value.asBool()) {
                            repo.updateParam(block.id, param.key, ParamValue.of(it))
                            onCommit()
                        }
                    } else {
                        Text(
                            param.label,
                            fontSize = 11.5.sp,
                            color = P.textDim,
                            maxLines = 1,
                            softWrap = false
                        )
                        when (param.kind) {
                            ParamKind.SELECT -> SelectField(block, param, value, repo, onCommit)
                            ParamKind.NUMBER -> NumberField(block, param, value, repo, onCommit)
                            ParamKind.EXPR -> InlineField(
                                value = value.asText(),
                                onValueChange = { repo.updateParam(block.id, param.key, ParamValue.Text(it)); onCommit() },
                                placeholder = param.label,
                                mono = true,
                                modifier = Modifier.widthIn(min = 96.dp, max = 260.dp),
                                onEditingFinished = { repo.endParamEdit() }
                            )
                            else -> InlineField(
                                value = value.asText(),
                                onValueChange = { repo.updateParam(block.id, param.key, ParamValue.Text(it)); onCommit() },
                                placeholder = param.label,
                                modifier = Modifier.widthIn(min = 80.dp, max = 210.dp),
                                onEditingFinished = { repo.endParamEdit() }
                            )
                        }
                        val pick = pickKindFor(block, param)
                        if (pick != null) {
                            Row(
                                Modifier
                                    .clip(RoundedCornerShape(7.dp))
                                    .background(P.accent.copy(alpha = 0.10f))
                                    .clickable { onPick(block.id, param.key, pick) }
                                    .padding(horizontal = 7.dp, vertical = 5.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(3.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Search,
                                    contentDescription = "从真机拾取",
                                    tint = P.accent,
                                    modifier = Modifier.size(13.dp)
                                )
                                Text("拾取", fontSize = 10.5.sp, fontWeight = FontWeight.Medium, color = P.accent)
                            }
                        }
                    }
                }
                ParamHint(block, param)
            }
        }
    }
}

@Composable
private fun NumberField(block: Block, param: ParamDef, value: ParamValue, repo: ProjectRepo, onCommit: () -> Unit) {
    var text by remember(block.id, param.key) { mutableStateOf(value.asText()) }
    val modelText = value.asText()
    // 外部改值（撤销 / 拾取器回写）时同步输入框；放在副作用里，避免组合期写状态。
    // 用户自己的输入（"12.50" 与模型 12.5 数值相等）不会被“规整”掉。
    LaunchedEffect(modelText) {
        val typed = text.toDoubleOrNull() ?: return@LaunchedEffect
        if (typed != value.asNumber(Double.NaN)) text = modelText
    }
    InlineField(
        value = text,
        onValueChange = { raw ->
            val cleaned = raw.filter { it.isDigit() || it == '.' || it == '-' }
            text = cleaned
            val n = cleaned.toDoubleOrNull()
            if (n != null && n.isFinite()) {
                repo.updateParam(block.id, param.key, ParamValue.Num(n))
                onCommit()
            }
        },
        placeholder = param.label,
        mono = true,
        modifier = Modifier.width(84.dp),
        onEditingFinished = { repo.endParamEdit() }
    )
}

/**
 * 多行代码参数：超过 8 行时默认折叠到紧凑预览高度（6 行），支持一键展开完整编辑，
 * 避免导入的长脚本积木直接霸占整屏画布。
 */
@Composable
private fun CodeParamField(
    block: Block,
    param: ParamDef,
    value: ParamValue,
    repo: ProjectRepo,
    onCommit: () -> Unit
) {
    val lines = value.asText().lines().size
    val canFold = lines > 8
    var expanded by remember(block.id, param.key) { mutableStateOf(false) }

    Column(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(param.label, fontSize = 11.sp, fontWeight = FontWeight.Medium, color = P.textDim)
            Text("$lines 行", fontSize = 10.5.sp, color = P.textDim.copy(alpha = 0.75f))
            Spacer(Modifier.weight(1f))
            if (canFold) {
                Text(
                    if (expanded) "收起预览" else "展开全部 ($lines 行)",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                    color = P.accent,
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .clickable { expanded = !expanded }
                        .padding(horizontal = 6.dp, vertical = 2.dp)
                )
            }
        }
        Spacer(Modifier.height(4.dp))
        InlineField(
            value = value.asText(),
            onValueChange = { repo.updateParam(block.id, param.key, ParamValue.Text(it)); onCommit() },
            placeholder = param.label,
            mono = true,
            singleLine = false,
            minLines = if (expanded) lines.coerceIn(6, 16) else lines.coerceIn(2, 6),
            maxLines = if (expanded) 40 else 6,
            modifier = Modifier.fillMaxWidth()
        )
    }
}

@Composable
private fun SelectField(block: Block, param: ParamDef, value: ParamValue, repo: ProjectRepo, onCommit: () -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    val options = if (block.type == "moduleCall" && param.key == "module") {
        listOf(SelectOption("", "选择模块")) +
            repo.current.modules.map { SelectOption(it.id, it.name) }
    } else param.options

    val currentLabel = options.firstOrNull { it.value == value.asText() }?.label ?: value.asText()

    Box {
        Row(
            Modifier
                .clip(RoundedCornerShape(8.dp))
                .background(P.codeBg)
                .border(1.dp, P.border, RoundedCornerShape(8.dp))
                .clickable { expanded = true }
                .padding(horizontal = 9.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(currentLabel, fontSize = 12.sp, color = P.text, maxLines = 1)
            Icon(
                imageVector = Icons.Filled.KeyboardArrowDown,
                contentDescription = null,
                tint = P.textDim,
                modifier = Modifier.size(15.dp)
            )
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            options.forEach { opt ->
                DropdownMenuItem(
                    text = { Text(opt.label, fontSize = 12.sp) },
                    onClick = {
                        expanded = false
                        repo.updateParam(block.id, param.key, ParamValue.Text(opt.value), snapshot = true)
                        repo.endParamEdit()
                        onCommit()
                    }
                )
            }
        }
    }
}

@Composable
private fun CheckChip(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(if (checked) P.accent.copy(alpha = 0.12f) else P.panelAlt)
            .border(1.dp, if (checked) P.accent.copy(alpha = 0.45f) else P.borderSoft, RoundedCornerShape(8.dp))
            .clickable { onChange(!checked) }
            .padding(horizontal = 9.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        Box(
            Modifier
                .size(12.dp)
                .clip(CircleShape)
                .background(if (checked) P.accent else P.border)
        )
        Text(
            label,
            fontSize = 11.5.sp,
            fontWeight = if (checked) FontWeight.SemiBold else FontWeight.Normal,
            color = if (checked) P.accent else P.textDim
        )
    }
}

@Composable
private fun CommentParamField(
    block: Block,
    param: ParamDef,
    value: ParamValue,
    repo: ProjectRepo,
    onCommit: () -> Unit
) {
    var expanded by remember(block.id) { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().padding(top = 2.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("注释内容", fontSize = 11.sp, color = P.textDim, modifier = Modifier.weight(1f))
            Text(
                if (expanded) "收起" else "展开",
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
                color = P.accent,
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .clickable { expanded = !expanded }
                    .padding(horizontal = 6.dp, vertical = 2.dp)
            )
        }
        Spacer(Modifier.height(4.dp))
        InlineField(
            value = value.asText(),
            onValueChange = { repo.updateParam(block.id, param.key, ParamValue.Text(it)); onCommit() },
            placeholder = "写点备注说明…",
            singleLine = false,
            minLines = if (expanded) 8 else 3,
            maxLines = if (expanded) 24 else 6,
            modifier = Modifier.fillMaxWidth(),
            onEditingFinished = { repo.endParamEdit() }
        )
    }
}

internal fun formatDurationMs(ms: Double): String {
    if (!ms.isFinite() || ms <= 0.0) return "0ms"
    if (ms < 1000.0) return "${ms.toLong()}ms"
    val tenths = kotlin.math.round(ms / 100.0).toLong()
    val whole = tenths / 10
    val frac = tenths % 10
    return if (frac == 0L) "${whole}s" else "${whole}.${frac}s"
}

internal fun selectorByLabel(by: String): String = when (by) {
    "text" -> "按文字"
    "desc" -> "按描述"
    "content" -> "按文本或描述"
    "id" -> "按ID"
    "textContains" -> "文字包含"
    "textMatch" -> "文字正则"
    "textMatches" -> "文字匹配"
    "descContains" -> "描述包含"
    "descMatch" -> "描述正则"
    "descMatches" -> "描述匹配"
    "contentContains" -> "文本或描述包含"
    "contentMatch" -> "文本或描述正则"
    "contentMatches" -> "文本或描述匹配"
    "idContains" -> "ID包含"
    "idMatch" -> "ID正则"
    "idMatches" -> "ID匹配"
    "className" -> "按类名"
    "classNameContains" -> "类名包含"
    "classNameMatch" -> "类名正则"
    "classNameMatches" -> "类名匹配"
    else -> by
}

internal fun paramVal(block: Block, def: BlockDef, key: String): ParamValue =
    block.params[key]?.takeUnless { it.isBlank() }
        ?: def.params.firstOrNull { it.key == key }?.default
        ?: ParamValue.Text("")

internal fun selectOptionLabel(def: BlockDef, key: String, raw: String): String =
    def.params.firstOrNull { it.key == key }?.options?.firstOrNull { it.value == raw }?.label ?: raw

/** 将积木参数转为不懂代码的用户也能看懂的中文人话摘要标签。 */
internal fun formatBlockSummary(block: Block, def: BlockDef): List<String> {
    if (def.params.isEmpty()) return emptyList()
    fun str(key: String) = paramVal(block, def, key).asText().trim()
    fun num(key: String) = paramVal(block, def, key).asNumber(0.0)

    return when (block.type) {
        "clickNode" -> buildList {
            val v = str("value")
            val expr = str("expr")
            val by = str("by")
            val compass = str("compass")
            if (expr.isNotEmpty() && v.isEmpty()) {
                add("点自定义控件" + if (compass.isNotEmpty()) " ↑$compass" else "")
            } else {
                val target = shortSummaryText(v.ifEmpty { "未填写" })
                val compassSuffix = if (compass.isNotEmpty()) " ↑$compass" else ""
                add("点「$target」$compassSuffix")
                if (by.isNotEmpty() && by != "text") add(selectorByLabel(by))
            }
            val timeout = num("timeout")
            if (timeout > 0 && timeout != 3000.0) add("超时 ${formatDurationMs(timeout)}")
        }
        "longClickNode" -> buildList {
            val v = shortSummaryText(str("value").ifEmpty { "未填写" })
            add("长按「$v」")
            val by = str("by")
            if (by.isNotEmpty() && by != "text") add(selectorByLabel(by))
        }
        "setTextNode" -> listOf(
            "向「${shortSummaryText(str("value").ifEmpty { "输入框" })}」输入「${shortSummaryText(str("text"))}」"
        )
        "waitText" -> buildList {
            add("等「${shortSummaryText(str("value").ifEmpty { "控件" })}」出现")
            val t = num("timeout")
            if (t > 0) add("最多 ${formatDurationMs(t)}")
        }
        "nodeTextVar" -> listOf("读「${shortSummaryText(str("value"))}」文字 → ${str("var").ifEmpty { "t" }}")
        "existsVar" -> listOf("查「${shortSummaryText(str("value"))}」是否存在 → ${str("var").ifEmpty { "ok" }}")
        "scrollNode" -> buildList {
            add(if (str("dir") == "backward") "向上/后滚动" else "向下/前滚动")
            val times = num("times").toLong()
            if (times > 1) add("${times} 次")
        }
        "sleep" -> listOf("等 ${formatDurationMs(num("ms"))}")
        "keepScreenOn" -> listOf("常亮 ${formatDurationMs(num("ms"))}")
        "vibrate" -> listOf("震动 ${formatDurationMs(num("ms"))}")
        "coordClick" -> listOf("点坐标 (${num("x").toLong()}, ${num("y").toLong()})")
        "swipe" -> buildList {
            add("(${num("x1").toLong()},${num("y1").toLong()}) → (${num("x2").toLong()},${num("y2").toLong()})")
            val dur = num("dur")
            if (dur > 0) add("耗时 ${formatDurationMs(dur)}")
        }
        "launchPackage" -> buildList {
            add("打开 ${shortSummaryText(str("pkg"), 22)}")
            val wait = num("wait")
            if (wait > 0) add("等 ${formatDurationMs(wait)}")
        }
        "killApp" -> listOf("关闭 ${shortSummaryText(str("pkg"), 22)}")
        "waitForPackage" -> listOf(
            "等应用 ${shortSummaryText(str("pkg"), 20)}",
            "最多 ${formatDurationMs(num("timeout"))}"
        )
        "openUrl" -> listOf("打开 ${shortSummaryText(str("url"), 24)}")
        "toast" -> listOf("提示「${shortSummaryText(str("text"))}」")
        "log" -> listOf("记录「${shortSummaryText(str("text"))}」")
        "comment" -> listOf(shortSummaryText(str("text").ifEmpty { "备注" }, 30))
        "forRange" -> listOf("重复 ${num("n").toLong()} 次")
        "retry" -> listOf("失败重试 ${num("times").toLong()} 次", "间隔 ${formatDurationMs(num("delay"))}")
        "whileGuard" -> listOf("最多循环 ${num("max").toLong()} 轮")
        "flowWhenPresent" -> listOf("出现「${shortSummaryText(str("value"))}」时执行")
        "flowRepeatUntil" -> listOf(
            "重复直到出现「${shortSummaryText(str("value"))}」",
            "最多 ${num("max").toLong()} 轮"
        )
        "if" -> listOf("条件：${shortSummaryText(str("cond"), 24)}")
        "varSet", "varAssign" -> listOf("${str("name").ifEmpty { "v" }} = ${shortSummaryText(str("expr"), 20)}")
        "funcDef", "funcCall" -> listOf("${str("name").ifEmpty { "fn" }}(${shortSummaryText(str("args"), 16)})")
        "pressKey" -> listOf("按「${selectOptionLabel(def, "key", str("key"))}」键")
        "ocrSelect" -> listOf("${selectOptionLabel(def, "engine", str("engine"))} → ${str("var").ifEmpty { "ocrTxt" }}")
        else -> def.params.mapNotNull { param ->
            val v = paramVal(block, def, param.key)
            val txt = v.asText().trim()
            when (param.kind) {
                ParamKind.CHECKBOX -> if (v.asBool()) param.label else null
                ParamKind.CODE -> if (txt.isNotEmpty()) "${param.label} · ${txt.lines().size} 行" else null
                ParamKind.SELECT -> {
                    val opt = selectOptionLabel(def, param.key, txt)
                    if (opt.isNotEmpty()) "${param.label}：$opt" else null
                }
                ParamKind.NUMBER -> {
                    val isTime = param.key in setOf("ms", "timeout", "delay", "wait", "dur", "gapMs") ||
                        param.label.contains("毫秒") || param.label.contains("超时") ||
                        param.label.contains("时长") || param.label.contains("间隔")
                    if (isTime) "${param.label} ${formatDurationMs(v.asNumber(0.0))}"
                    else "${param.label} ${txt}"
                }
                else -> if (txt.isNotEmpty()) "${param.label}：${shortSummaryText(txt)}" else null
            }
        }.take(3)
    }
}
