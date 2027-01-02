package com.autojs6.studio.diagnose

import com.autojs6.studio.bridge.DeviceInfo
import com.autojs6.studio.catalog.Catalog
import com.autojs6.studio.model.Block
import com.autojs6.studio.model.ParamValue
import com.autojs6.studio.model.Project
import com.autojs6.studio.model.TreeOps
import com.autojs6.studio.model.newBlock
import com.autojs6.studio.picker.NodeSelectorEngine
import com.autojs6.studio.runtime.RunLogMarkers
import com.autojs6.studio.runtime.RunResult

// 诊断一键修复纯函数实现（从 Diagnose.kt 拆出）。

/**
 * 对单条支持自动修复的诊断问题应用纯函数修复，返回修复后的新 [Project]；
 * 若不支持修复或已无需修改则返回 null。
 */
internal fun applyQuickFixImpl(project: Project, issue: Issue): Project? {
    val fix = issue.quickFix ?: return null
    val targetId = fix.targetBlockId ?: issue.blockId
    val next = when (fix.kind) {
        QuickFixKind.PREPEND_AUTO_WAIT -> {
            val mainBody = project.root.children["body"].orEmpty()
            if (mainBody.firstOrNull()?.type == "autoWait") return null
            // 顶层已有一块但排在 UI 操作之后：挪到最前面（保留原参数），不再叠一块新的
            val existing = mainBody.firstOrNull { it.type == "autoWait" } ?: newBlock("autoWait")
            updateMainBody(project, listOf(existing) + mainBody.filter { it !== existing })
        }
        QuickFixKind.PREPEND_KIT_BOOT -> {
            val mainBody = project.root.children["body"].orEmpty()
            if (mainBody.any { it.type == "kitBoot" }) return null
            updateMainBody(project, listOf(newBlock("kitBoot")) + mainBody)
        }
        QuickFixKind.APPEND_KIT_FINISH -> {
            val mainBody = project.root.children["body"].orEmpty()
            if (mainBody.any { it.type == "kitFinish" }) return null
            updateMainBody(project, mainBody + newBlock("kitFinish"))
        }
        QuickFixKind.MOVE_KIT_BOOT_FIRST -> {
            val mainBody = project.root.children["body"].orEmpty()
            val bootBlock = mainBody.firstOrNull { it.type == "kitBoot" } ?: return null
            val remaining = mainBody.filterNot { it.id == bootBlock.id }
            val firstKitIdx = remaining.indexOfFirst { it.type.startsWith("kit") && it.type != "kitBoot" }
            if (firstKitIdx < 0) return null
            val reordered = remaining.toMutableList().apply { add(firstKitIdx, bootBlock) }
            updateMainBody(project, reordered)
        }
        QuickFixKind.ADD_LOOP_SLEEP -> {
            val id = targetId ?: return null
            updateBlockById(project, id) { b ->
                val body = b.children["body"].orEmpty()
                if (Diagnose.containsWaitBlock(body)) b
                else b.copy(
                    children = b.children + (
                        "body" to (body + newBlock("sleep", mapOf("ms" to ParamValue.Num(500.0))))
                        )
                )
            }
        }
        QuickFixKind.FIX_SLEEP_ZERO -> {
            val id = targetId ?: return null
            updateBlockById(project, id) { b ->
                if ((b.params["ms"]?.asNumber() ?: 0.0) > 0.0) b
                else b.copy(params = b.params + ("ms" to ParamValue.Num(500.0)))
            }
        }
        QuickFixKind.CAP_SLEEP_MAX -> {
            val id = targetId ?: return null
            updateBlockById(project, id) { b ->
                if ((b.params["ms"]?.asNumber() ?: 0.0) <= 30000.0) b
                else b.copy(params = b.params + ("ms" to ParamValue.Num(15000.0)))
            }
        }
        QuickFixKind.FIX_WAIT_TIMEOUT -> {
            val id = targetId ?: return null
            updateBlockById(project, id) { b ->
                if ((b.params["timeout"]?.asNumber() ?: 0.0) > 0.0) b
                else b.copy(params = b.params + ("timeout" to ParamValue.Num(8000.0)))
            }
        }
        QuickFixKind.FIX_KIT_WAIT_TIMEOUT -> {
            val id = targetId ?: return null
            updateBlockById(project, id) { b ->
                if ((b.params["timeoutMs"]?.asNumber() ?: 0.0) > 0.0) b
                else b.copy(params = b.params + ("timeoutMs" to ParamValue.Num(10000.0)))
            }
        }
        QuickFixKind.CAP_WHILE_MAX -> {
            val id = targetId ?: return null
            updateBlockById(project, id) { b ->
                if ((b.params["max"]?.asNumber() ?: 0.0) <= 50.0) b
                else b.copy(params = b.params + ("max" to ParamValue.Num(30.0)))
            }
        }
        QuickFixKind.FIX_RAWJS_CONST_REASSIGN -> {
            val id = targetId ?: return null
            val cname = fix.detail.trim()
            if (cname.isEmpty()) return null
            val re = Regex("""(?<![A-Za-z0-9_$])const(\s+${Regex.escape(cname)}\b)""")
            updateBlockById(project, id) { b ->
                val code = b.params["code"]?.asText().orEmpty()
                val replaced = re.replace(code, "let$1")
                if (replaced == code) b
                else b.copy(params = b.params + ("code" to ParamValue.Text(replaced)))
            }
        }
        QuickFixKind.UPGRADE_RAW_GESTURE_TO_KIT -> {
            val id = targetId ?: return null
            updateBlockById(project, id) { b ->
                when (b.type) {
                    "swipeUpList" -> b.copy(type = "kitSwipeUp", params = emptyMap())
                    "swipe" -> b.copy(type = "kitSwipe")
                    "pressBack" -> b.copy(
                        type = "kitBack",
                        params = mapOf("dismissLeave" to ParamValue.Bool(true))
                    )
                    "pressKey" -> if (b.params["key"]?.asText().orEmpty().ifEmpty { "back" } == "back") {
                        b.copy(type = "kitBack", params = mapOf("dismissLeave" to ParamValue.Bool(true)))
                    } else b
                    else -> b
                }
            }
        }
        QuickFixKind.INSERT_KIT_WAIT_COUNTDOWN -> {
            val id = targetId ?: return null
            insertBeforeBlockById(
                project,
                id,
                newBlock(
                    "kitWaitCountdown",
                    mapOf(
                        "minDwellSec" to ParamValue.Num(12.0),
                        "graceSec" to ParamValue.Num(2.0)
                    )
                )
            )
        }
        QuickFixKind.SLEEP_TO_WAIT -> {
            val id = targetId ?: return null
            SmartWait.apply(project, id, fix.detail)
        }
        QuickFixKind.FIX_INVALID_COMPASS -> {
            val id = targetId ?: return null
            updateBlockById(project, id) { b ->
                val raw = b.params["compass"]?.asText().orEmpty().trim()
                if (NodeSelectorEngine.isValidCompass(raw)) return@updateBlockById b
                val repaired = raw.replace(Diagnose.compassStrayGtRe, "$1")
                // 修不好时保留原值，不能把 compass 清空改变定位语义
                val finalCompass = if (NodeSelectorEngine.isValidCompass(repaired)) repaired else raw
                if (finalCompass == raw) b
                else b.copy(params = b.params + ("compass" to ParamValue.Text(finalCompass)))
            }
        }
    }
    return if (next == project) null else next
}

/**
 * 批量「一键修复全部可自动修复项」纯函数，返回 `(修复后 Project, 实际修复项数)`。
 * 迭代执行直到没有更多可自动修复的告警，天然保证幂等性。
 */
internal fun applyAllAutoFixesImpl(project: Project, deviceInfo: DeviceInfo? = null): Pair<Project, Int> {
    var current = project
    var fixedCount = 0
    repeat(200) {
        val issues = Diagnose.scan(current, deviceInfo)
        var nextProject: Project? = null
        for (issue in issues) {
            if (!issue.canAutoFix) continue
            val candidate = applyQuickFixImpl(current, issue)
            if (candidate != null && candidate != current) {
                nextProject = candidate
                break
            }
        }
        if (nextProject == null) return current to fixedCount
        current = nextProject
        fixedCount++
    }
    return current to fixedCount
}

private fun updateMainBody(project: Project, nextBody: List<Block>): Project =
    project.copy(root = project.root.copy(children = project.root.children + ("body" to nextBody)))

private fun updateBlockById(project: Project, id: String, transform: (Block) -> Block): Project {
    val rootBody = project.root.children["body"].orEmpty()
    val nextRootBody = TreeOps.replace(rootBody, id, transform)
    val nextModules = project.modules.map { m ->
        val mBody = m.children["body"].orEmpty()
        val updated = TreeOps.replace(mBody, id, transform)
        if (updated == mBody) m else m.copy(children = m.children + ("body" to updated))
    }
    return project.copy(
        root = project.root.copy(children = project.root.children + ("body" to nextRootBody)),
        modules = nextModules
    )
}

private fun insertBeforeBlockById(project: Project, targetId: String, toInsert: Block): Project {
    fun insertInList(list: List<Block>): Pair<List<Block>, Boolean> {
        val out = mutableListOf<Block>()
        var inserted = false
        for (b in list) {
            if (!inserted && b.id == targetId) {
                out += toInsert
                out += b
                inserted = true
            } else {
                var childChanged = false
                val nextChildren = b.children.mapValues { (_, kids) ->
                    if (inserted) kids else {
                        val (nextKids, hit) = insertInList(kids)
                        if (hit) {
                            inserted = true
                            childChanged = true
                        }
                        nextKids
                    }
                }
                out += if (childChanged) b.copy(children = nextChildren) else b
            }
        }
        return out to inserted
    }
    val rootBody = project.root.children["body"].orEmpty()
    val (nextRoot, hitRoot) = insertInList(rootBody)
    if (hitRoot) {
        return project.copy(root = project.root.copy(children = project.root.children + ("body" to nextRoot)))
    }
    val nextModules = project.modules.map { m ->
        val mBody = m.children["body"].orEmpty()
        val (nextBody, hit) = insertInList(mBody)
        if (hit) m.copy(children = m.children + ("body" to nextBody)) else m
    }
    return project.copy(modules = nextModules)
}

