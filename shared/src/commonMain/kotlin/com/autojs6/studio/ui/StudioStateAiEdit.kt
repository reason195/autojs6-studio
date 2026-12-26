package com.autojs6.studio.ui

import com.autojs6.studio.ai.completeText
import com.autojs6.studio.catalog.Catalog
import com.autojs6.studio.model.Block
import com.autojs6.studio.store.batchTargets
import com.autojs6.studio.store.extractSelectionToModule
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// ---- v1.2.0 AI 局部编辑：把选中的积木合成函数，名字由 AI 来起 -------------------

private val AI_NAME_RE = Regex("\"name\"\\s*:\\s*\"([^\"]*)\"")
private val AI_DESC_RE = Regex("\"desc\"\\s*:\\s*\"([^\"]*)\"")

/**
 * 把选中的连续积木合成模块，然后让 AI 给它起名 + 写说明。
 *
 * 顺序是刻意的：**先本地合成、再请求 AI**。反过来（等 AI 返回再合成）会有两个坏处——
 * 断网时用户以为按钮坏了；AI 给出不合法的名字还得回滚已经改过的画布。
 * 这里即使 AI 完全不可用，重构结果也是完整可用的，只是名字叫「选中片段」。
 */
fun StudioState.aiExtractSelection() {
    val targets = repo.batchTargets()
    if (targets.isEmpty()) {
        toast("先勾选要合成函数的积木")
        return
    }
    val summary = targets.joinToString("\n") { "- " + blockLine(it.block) }
    val module = repo.extractSelectionToModule()
    if (module == null) {
        toast("只能合成同一层里连续的一段：请只勾选相邻的积木后重试")
        return
    }
    commit()
    multiEdit = false
    toast("已合成模块「${module.name}」，正在让 AI 起名…")

    scope.launch {
        val answer = runCatching {
            withContext(Dispatchers.Default) {
                llmClient.completeText(
                    systemPrompt = "你是自动化脚本助手。给用户选中的一段操作起一个不超过 8 个字的函数名，" +
                        "并写一句不超过 40 字的说明。只返回 JSON：{\"name\":\"...\",\"desc\":\"...\"}",
                    userPrompt = "这段操作的步骤：\n$summary\n\n它所在工程：${repo.current.name}",
                    config = llmConfig
                )
            }
        }.getOrNull()
        val suggestion = parseAiModuleSuggestion(answer.orEmpty())
        if (suggestion.first.isBlank() && suggestion.second.isBlank()) {
            toast("AI 暂时不可用，已用默认名「${module.name}」")
            return@launch
        }
        // 等待期间用户可能已经删掉了这个模块：引用不存在就安静放弃，别把名字写到别处。
        if (repo.current.modules.none { it.id == module.id }) return@launch
        if (suggestion.first.isNotBlank()) repo.updateModule(module.id, name = suggestion.first.take(12))
        if (suggestion.second.isNotBlank()) repo.updateModule(module.id, desc = suggestion.second)
        commit()
        toast("AI 已命名为「${suggestion.first.ifBlank { module.name }}」")
    }
}

/** 解析 AI 返回的名字与说明；返回空串表示没解析出来（调用方用默认名兜底）。 */
internal fun parseAiModuleSuggestion(raw: String): Pair<String, String> {
    val text = raw.trim()
    if (text.isEmpty()) return "" to ""
    val name = AI_NAME_RE.find(text)?.groupValues?.getOrNull(1)?.trim().orEmpty()
    val desc = AI_DESC_RE.find(text)?.groupValues?.getOrNull(1)?.trim().orEmpty()
    if (name.isNotEmpty() || desc.isNotEmpty()) return name to desc
    // 模型没按 JSON 回，就取第一行当名字（去掉 markdown 记号），别整段塞进模块名。
    val firstLine = text.lineSequence().firstOrNull { it.isNotBlank() }
        ?.trim()?.trimStart('#', '-', '*', '`', '「')?.trimEnd('`', '」', '。')?.trim()
        .orEmpty()
    return firstLine.take(12) to ""
}

/** 给 AI 看的一行摘要：块名 + 第一条文字参数，足够认出"这段在干什么"。 */
internal fun blockLine(block: Block): String {
    val name = Catalog.byType(block.type)?.name ?: block.type
    val text = block.params.values.firstOrNull { it.asText().isNotBlank() }?.asText()?.take(24).orEmpty()
    return if (text.isEmpty()) name else "$name「$text」"
}
