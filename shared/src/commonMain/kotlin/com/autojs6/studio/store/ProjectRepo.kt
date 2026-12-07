package com.autojs6.studio.store

import com.autojs6.studio.model.Block
import com.autojs6.studio.model.Ids
import com.autojs6.studio.model.Project
import com.autojs6.studio.model.ProjectStorage
import com.autojs6.studio.model.Samples
import com.autojs6.studio.model.Scope
import com.autojs6.studio.model.StudioModule
import com.autojs6.studio.model.TestCase
import com.autojs6.studio.model.TreeOps
import com.autojs6.studio.model.newBlock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.serialization.json.Json

/**
 * Single source of truth for the editor: project model, selection, scope and undo stack.
 * Edits go through the small intent methods below so the UI never mutates the tree directly.
 */
class ProjectRepo(private val storage: ProjectStorage) {

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        prettyPrint = false
    }

    // Compose `mutableStateOf`: the UI reads these directly, so a write recomposes immediately.
    //
    // (An earlier version exposed `val project: StateFlow<X> get() = MutableStateFlow(...)`, which
    // built a NEW flow on every property access — reads always "worked" by accident while the
    // observable was thrown away, so nothing ever collected it. Plain Compose state is both
    // cheaper and honest about what it is.)
    private var _projectState by mutableStateOf(Project())
    private var _selectedState by mutableStateOf<String?>(null)
    private var _scopeState by mutableStateOf<Scope>(Scope.Root)
    private var _toastState by mutableStateOf<String?>(null)

    /** Current selection id; [null] means nothing selected. */
    val selectedId: String? get() = _selectedState

    /** Active editing scope (main program or one module). */
    val currentScope: Scope get() = _scopeState

    /** Transient message for the host UI, if any. */
    val toastMessage: String? get() = _toastState

    private val undoStack = ArrayDeque<Pair<String, String>>()
    private val maxUndo = 60

    val current: Project get() = _projectState

    /** Last write failure, surfaced by the UI instead of being swallowed. */
    var lastSaveError: String? = null
        private set

    /**
     * Set when the stored project exists but could not be read. Saving is then refused, so the
     * sample project shown in its place can never overwrite the user's file.
     */
    var saveBlockedReason: String? = null
        private set

    private var lastSavedJson: String? = null

    /**
     * Loads the stored project. Returns a message for the user when the stored file could not be
     * used, or null when everything was fine.
     *
     * A parse failure used to fall back to the sample project silently; the next edit then wrote
     * the sample over the user's file, turning a bad read into permanent data loss. Now the
     * unreadable content is backed up first and the user is told where it went.
     */
    fun load(): String? {
        val raw = try {
            storage.loadRaw()
        } catch (e: Exception) {
            // The file is there but unreadable (locked, permission, I/O error). Treating that as
            // "no project" used to load the sample and overwrite the user's work on the next edit.
            _projectState = Samples.exampleProject()
            saveBlockedReason = "项目文件读取失败（${e.message ?: e}），为防止覆盖，本次不会自动保存。请检查文件后重启。"
            return saveBlockedReason
        }
        saveBlockedReason = null
        if (raw.isNullOrBlank()) {
            _projectState = Samples.exampleProject()
            return null
        }
        val parsed = try {
            json.decodeFromString(Project.serializer(), raw)
        } catch (e: Exception) {
            _projectState = Samples.exampleProject()
            val backup = runCatching { storage.backupBroken(raw) }.getOrNull()
            saveBlockedReason = "项目文件 JSON 无法解析，已载入示例项目；为防止覆盖原文件，自动保存已暂停。"
            return if (backup != null) {
                "$saveBlockedReason 原内容备份在 $backup"
            } else {
                "$saveBlockedReason 原内容无法备份。请先导出当前项目或修复原文件。"
            }
        }
        if (parsed.root.type.isEmpty()) {
            // 结构不完整（例如被截断/旧版本写坏）与"解析失败"同样危险：静默回退到示例项目后，
            // 下一次编辑就会覆盖用户文件。这里同样备份原内容并进入只读保护态。
            _projectState = Samples.exampleProject()
            val backup = runCatching { storage.backupBroken(raw) }.getOrNull()
            saveBlockedReason = "项目文件结构不完整（root.type 为空），为防止覆盖已暂停自动保存。"
            return if (backup != null) {
                "$saveBlockedReason 原内容备份在 $backup"
            } else {
                "$saveBlockedReason 原内容无法备份。"
            }
        }
        _projectState = normalizeProject(parsed)
        lastSavedJson = runCatching {
            json.encodeToString(Project.serializer(), _projectState)
        }.getOrNull()
        return null
    }

    /**
     * M15: a hand-edited or imported file could carry empty or repeated block ids. Every
     * edit addresses blocks by id, so a duplicate made one change hit two blocks. One shared
     * [seen] set across root and all modules gives each block a unique id.
     */
    private fun normalizeProject(p: Project): Project {
        val seen = mutableSetOf<String>()
        // L10: old projects stored the module *name* in moduleCall.module. Codegen now matches
        // by id only, so rewrite a name to that module's id once here, when it is unambiguous.
        val moduleIds = p.modules.map { it.id }.toSet()
        val idByName = p.modules.groupBy { it.name }.filterValues { it.size == 1 }.mapValues { it.value.single().id }
        fun fix(b: Block): Block {
            val id = if (b.id.isEmpty() || !seen.add(b.id)) {
                var fresh = Ids.next()
                while (!seen.add(fresh)) fresh = Ids.next()
                fresh
            } else b.id
            var params = b.params
            if (b.type == "moduleCall") {
                val key = params["module"]?.asText().orEmpty()
                if (key.isNotEmpty() && key !in moduleIds) {
                    idByName[key]?.let { params = params + ("module" to com.autojs6.studio.model.ParamValue.Text(it)) }
                }
            }
            return b.copy(id = id, params = params, children = b.children.mapValues { (_, kids) -> kids.map(::fix) })
        }
        return p.copy(
            root = p.root.copy(children = p.root.children.mapValues { (_, kids) -> kids.map(::fix) }),
            modules = p.modules.map { m -> m.copy(children = m.children.mapValues { (_, v) -> v.map(::fix) }) }
        )
    }

    /**
     * Persists the project. Returns false on failure and records why in [lastSaveError].
     *
     * Silently swallowing this meant "已保存" was shown while the file on disk was stale (full
     * disk, revoked SAF permission, locked file) — the user's work was gone on next launch.
     */
    fun save(): Boolean {
        saveBlockedReason?.let {
            lastSaveError = it
            return false
        }
        return try {
            val encoded = json.encodeToString(Project.serializer(), current)
            // Edits call save() and StudioState.commit() saves again: skip identical writes.
            if (encoded != lastSavedJson) {
                storage.saveRaw(encoded)
                lastSavedJson = encoded
            }
            lastSaveError = null
            true
        } catch (e: Exception) {
            lastSaveError = e.message ?: e.toString()
            false
        }
    }

    fun toast(msg: String) { _toastState = msg }

    fun clearToast() { _toastState = null }

    // ---- undo ---------------------------------------------------------------
    /**
     * Records an undo point. A serialisation failure must never abort the edit the user asked
     * for, so it is caught: losing one undo step is far better than losing the action.
     */
    fun snapshot(label: String) {
        // Any other kind of edit ends a run of keystrokes in one field, so the next keystroke
        // there gets its own undo point (updateParam sets lastEditedField again right after).
        lastEditedField = null
        val encoded = try {
            json.encodeToString(Project.serializer(), current)
        } catch (e: Exception) {
            return
        }
        undoStack.addLast(label to encoded)
        while (undoStack.size > maxUndo) undoStack.removeFirst()
    }

    fun undo(): String? {
        val (label, raw) = undoStack.removeLastOrNull() ?: return null
        _projectState = try { json.decodeFromString(Project.serializer(), raw) } catch (e: Exception) { current }
        _selectedState = null
        // M15: undoing "新建模块" left the scope pointing at a module that no longer exists;
        // later adds then updated nothing while still reporting success.
        if (_scopeState is Scope.Module && currentModule() == null) _scopeState = Scope.Root
        // 撤销之后再输入同一字段必须能被单独撤销：不清掉这个标记就会被当成「同一次连续输入」。
        lastEditedField = null
        save()
        return label
    }

    fun canUndo(): Boolean = undoStack.isNotEmpty()

    // ---- scope --------------------------------------------------------------
    fun setScope(scope: Scope) {
        _scopeState = scope
        _selectedState = null
    }

    fun currentModule(): StudioModule? =
        (_scopeState as? Scope.Module)?.let { s -> current.modules.firstOrNull { it.id == s.id } }

    fun scopeList(): List<Block> =
        currentModule()?.children?.get("body").orEmpty().ifEmpty {
            if (_scopeState is Scope.Module) emptyList() else current.root.children["body"].orEmpty()
        }

    fun scopeLabel(): String = currentModule()?.let { "模块：${it.name}" } ?: "主程序"

    /** Parent id used in tree edits: "root" for the main program, "mod:<id>" for a module. */
    fun scopeRootId(): String = (_scopeState as? Scope.Module)?.let { "mod:${it.id}" } ?: "root"

    // ---- lookups ------------------------------------------------------------
    fun blockById(id: String): Block? {
        TreeOps.find(current.root.children["body"].orEmpty(), id)?.let { return it }
        for (m in current.modules) TreeOps.find(m.children["body"].orEmpty(), id)?.let { return it }
        return null
    }

    /** 查找积木所属作用域（主程序或某个模块），供诊断面板一键跳转使用。 */
    fun scopeOfBlock(id: String): Scope? {
        if (TreeOps.find(current.root.children["body"].orEmpty(), id) != null) return Scope.Root
        for (m in current.modules) {
            if (TreeOps.find(m.children["body"].orEmpty(), id) != null) return Scope.Module(m.id)
        }
        return null
    }

    /**
     * Like [locate] but only inside the scope being edited. Move / shift / duplicate rewrite
     * just that scope's body, so locating a block in another module (M15) used to remove
     * nothing there and insert a second copy with the same id here.
     */
    private fun locateInScope(id: String): com.autojs6.studio.model.LocatedBlock? {
        val loc = locate(id) ?: return null
        val rootId = scopeRootId()
        val inScope = loc.parentId == rootId || TreeOps.find(scopeBodyInternal(), id) != null
        return if (inScope) loc else null
    }

    /** Finds the list + index containing [id], so callers can move or delete it. */
    fun locate(id: String): com.autojs6.studio.model.LocatedBlock? {
        fun search(list: List<Block>, parentId: String, slot: String): com.autojs6.studio.model.LocatedBlock? {
            list.forEachIndexed { i, b ->
                if (b.id == id) {
                    return com.autojs6.studio.model.LocatedBlock(b, list, i, parentId, slot)
                }
                b.children.forEach { (k, kids) -> search(kids, b.id, k)?.let { return it } }
            }
            return null
        }
        search(current.root.children["body"].orEmpty(), "root", "body")?.let { return it }
        for (m in current.modules) {
            search(m.children["body"].orEmpty(), "mod:${m.id}", "body")?.let { return it }
        }
        return null
    }

    fun containerList(parentId: String, slot: String): List<Block>? {
        if (parentId == "root") return current.root.children["body"].orEmpty()
        if (parentId.startsWith("mod:")) {
            val m = current.modules.firstOrNull { it.id == parentId.removePrefix("mod:") } ?: return null
            return m.children[slot].orEmpty()
        }
        return blockById(parentId)?.children?.get(slot).orEmpty()
    }

    // ---- edits --------------------------------------------------------------
    fun setProject(p: Project, label: String, snapshot: Boolean = true) {
        if (snapshot) snapshot(label)
        _projectState = p
        save()
    }

    fun setName(name: String) {
        _projectState = current.copy(name = name)
        save()
    }

    fun select(id: String?) { _selectedState = id }

    /** Replaces the block children of a container (root, module, or block slot). */
    private fun withBody(body: List<Block>): Project {
        return when (val s = _scopeState) {
            is Scope.Module -> current.copy(
                modules = current.modules.map { m ->
                    if (m.id == s.id) m.copy(children = m.children + ("body" to body)) else m
                }
            )
            Scope.Root -> current.copy(root = current.root.copy(children = current.root.children + ("body" to body)))
        }
    }

    private fun updateScopeBody(body: List<Block>) {
        _projectState = withBody(body)
    }

    fun addBlock(type: String, parentId: String? = null, slot: String = "body", index: Int? = null): Block {
        snapshot("添加积木")
        val blk = newBlock(type)

        // Default insertion point: inside the selected container, after the selected block,
        // otherwise at the end of the current scope.
        val targetParent: String
        val targetSlot: String
        val targetIndex: Int
        if (parentId != null) {
            targetParent = parentId
            targetSlot = slot
            targetIndex = index ?: containerList(parentId, slot)?.size ?: 0
        } else {
            val selLoc = _selectedState?.let { locateInScope(it) }
            val selBlock = selLoc?.block
            val selDef = selBlock?.type?.let { com.autojs6.studio.catalog.Catalog.byType(it) }
            if (selBlock != null && selDef != null && selDef.slots.isNotEmpty()) {
                targetParent = selBlock.id
                targetSlot = selDef.slots.first().key
                targetIndex = selBlock.children[targetSlot].orEmpty().size
            } else if (selLoc != null) {
                targetParent = selLoc.parentId
                targetSlot = selLoc.slot
                targetIndex = selLoc.index + 1
            } else {
                targetParent = scopeRootId()
                targetSlot = "body"
                targetIndex = scopeList().size
            }
        }

        val body = insertInto(targetParent, targetSlot, targetIndex, blk)
        updateScopeBody(body)
        _selectedState = blk.id
        save()
        return blk
    }

    private fun insertInto(parentId: String, slot: String, index: Int, blk: Block): List<Block> =
        TreeOps.insert(scopeBodyInternal(), parentId, slot, index, blk, scopeRootId())

    private fun scopeBodyInternal(): List<Block> =
        if (_scopeState is Scope.Module) currentModule()?.children?.get("body").orEmpty()
        else current.root.children["body"].orEmpty()

    fun moveBlock(id: String, parentId: String, slot: String, index: Int): Boolean {
        if (parentId == id || TreeOps.contains(scopeBodyInternal(), id, parentId)) {
            toast("不能把积木放进它自己里面")
            return false
        }
        val loc = locateInScope(id) ?: return false
        snapshot("移动积木")
        val moved = loc.block
        val without = TreeOps.remove(scopeBodyInternal(), id).first
        val inserted = TreeOps.insert(without, parentId, slot, index, moved, scopeRootId())
        updateScopeBody(inserted)
        _selectedState = id
        save()
        return true
    }

    fun shiftBlock(id: String, delta: Int, snapshot: Boolean = true, saveNow: Boolean = true): Boolean {
        val loc = locateInScope(id) ?: return false
        val j = loc.index + delta
        if (j < 0 || j >= loc.list.size) return false
        if (snapshot) snapshot("调整顺序")
        val body = scopeBodyInternal().toMutableList()
        // Reordering a nested block is a re-insert into the same parent.
        if (loc.parentId == scopeRootId() && loc.slot == "body") {
            val b = body[loc.index]
            body.removeAt(loc.index)
            body.add(j, b)
            updateScopeBody(body)
        } else {
            val removed = TreeOps.remove(scopeBodyInternal(), id).first
            updateScopeBody(TreeOps.insert(removed, loc.parentId, loc.slot, j, loc.block, scopeRootId()))
        }
        _selectedState = id
        if (saveNow) save()
        return true
    }

    fun duplicateBlock(id: String) {
        val loc = locateInScope(id) ?: return
        snapshot("复制积木")
        val copy = TreeOps.cloneBlock(loc.block)
        val body = TreeOps.insert(scopeBodyInternal(), loc.parentId, loc.slot, loc.index + 1, copy, scopeRootId())
        updateScopeBody(body)
        _selectedState = copy.id
        save()
    }

    fun removeBlock(id: String) {
        snapshot("删除积木")
        val (body, _) = TreeOps.remove(scopeBodyInternal(), id)
        updateScopeBody(body)
        if (_selectedState == id) _selectedState = null
        save()
    }

    fun updateParam(blockId: String, key: String, value: com.autojs6.studio.model.ParamValue, snapshot: Boolean = false) {
        // Typing in a field calls this on every keystroke. One undo point per field being
        // edited (not per keystroke, and not none at all) makes 撤销 revert just that edit
        // instead of rolling back every earlier parameter change.
        val field = blockId to key
        if (snapshot || field != lastEditedField) snapshot("修改参数")
        lastEditedField = field
        val body = TreeOps.replace(scopeBodyInternal(), blockId) { b ->
            b.copy(params = b.params + (key to value))
        }
        updateScopeBody(body)
        save()
    }

    /** The field the last parameter edit went to; any other edit ends the coalescing run. */
    private var lastEditedField: Pair<String, String>? = null

    /** Call when focus leaves a field so the next edit to it starts a new undo step. */
    fun endParamEdit() { lastEditedField = null }

    /** Applies a param change that may target a block in any scope (picker / audit / recorder). */
    fun patchParams(blockId: String, patch: Map<String, com.autojs6.studio.model.ParamValue>, label: String) {
        snapshot(label)
        _projectState = patchInProject(current, blockId, patch)
        save()
    }

    /** Applies several patches as one undo step (batch fix / audit). */
    fun patchParamsBatch(patches: List<Pair<String, Map<String, com.autojs6.studio.model.ParamValue>>>, label: String) {
        if (patches.isEmpty()) return
        snapshot(label)
        var p = current
        for ((id, patch) in patches) p = patchInProject(p, id, patch)
        _projectState = p
        save()
    }

    private fun patchInProject(p: Project, blockId: String, patch: Map<String, com.autojs6.studio.model.ParamValue>): Project {
        fun apply(list: List<Block>): List<Block> = TreeOps.replace(list, blockId) { b -> b.copy(params = b.params + patch) }
        return p.copy(
            root = p.root.copy(children = p.root.children.mapValues { (_, v) -> apply(v) }),
            modules = p.modules.map { m -> m.copy(children = m.children.mapValues { (_, v) -> apply(v) }) }
        )
    }

    // ---- modules ------------------------------------------------------------
    /** Appends several blocks at once at the end of the current scope (used by the recorder). */
    fun addBlocksAtScopeEnd(blocks: List<Block>) {
        if (blocks.isEmpty()) return
        val body = scopeBodyInternal().toMutableList()
        body += blocks
        updateScopeBody(body)
        _selectedState = blocks.last().id
        save()
    }

    /**
     * Inserts several blocks right before the [kitFinish] guard of the current scope,
     * so steps appended to an auto-generated flow land inside the kit run instead of
     * after its finish block. Falls back to appending at the end when no kitFinish exists.
     */
    fun insertBlocksBeforeKitFinish(blocks: List<Block>) {
        if (blocks.isEmpty()) return
        val body = scopeBodyInternal().toMutableList()
        val idx = body.indexOfLast { it.type == "kitFinish" }
        if (idx >= 0) body.addAll(idx, blocks) else body += blocks
        updateScopeBody(body)
        _selectedState = blocks.last().id
        save()
    }

    /** Suggests a name that is not already taken, so repeated clicks never create duplicates. */
    fun nextModuleName(): String {
        val used = current.modules.map { it.name }.toSet()
        var n = current.modules.size + 1
        while (used.contains("模块$n")) n++
        return "模块$n"
    }

    fun addModule(name: String) {
        snapshot("新建模块")
        val m = StudioModule(
            id = Ids.nextWith("mod"),
            name = name,
            children = mapOf("body" to emptyList())
        )
        _projectState = current.copy(modules = current.modules + m)
        _scopeState = Scope.Module(m.id)
        save()
    }

    /** 创建一个带初始积木的模块，不切换当前编辑作用域（供分步搭建/重复提取使用）。 */
    fun addModuleWithBlocks(
        name: String,
        blocks: List<Block>,
        desc: String = ""
    ): StudioModule {
        snapshot("生成重复动作模块")
        val uniqueName = uniqueModuleName(name)
        val cloned = blocks.map { cloneBlockWithFreshIds(it) }
        val m = StudioModule(
            id = Ids.nextWith("mod"),
            name = uniqueName,
            desc = desc,
            children = mapOf("body" to cloned)
        )
        _projectState = current.copy(modules = current.modules + m)
        save()
        return m
    }

    /**
     * 把当前作用域（主程序或当前模块）中多段不重叠的重复积木范围提取成新模块，
     * 并将每一段原地替换为一条 `moduleCall` 积木（支持一次撤销全部还原）。
     */
    fun extractRangesToModule(
        suggestedName: String,
        ranges: List<IntRange>,
        desc: String = ""
    ): StudioModule? {
        val body = scopeBodyInternal()
        val sorted = ranges.filter { it.first >= 0 && it.last < body.size && !it.isEmpty() }
            .sortedBy { it.first }
        if (sorted.size < 2) return null
        // 防重叠校验
        for (i in 1 until sorted.size) {
            if (sorted[i].first <= sorted[i - 1].last) return null
        }
        val sampleRange = sorted.first()
        val templateBlocks = body.subList(sampleRange.first, sampleRange.last + 1)
            .map { cloneBlockWithFreshIds(it) }
        snapshot("提取重复动作模块")
        val mod = StudioModule(
            id = Ids.nextWith("mod"),
            name = uniqueModuleName(suggestedName),
            desc = desc,
            children = mapOf("body" to templateBlocks)
        )
        val newBody = mutableListOf<Block>()
        var cursor = 0
        for (r in sorted) {
            while (cursor < r.first) {
                newBody += body[cursor]
                cursor++
            }
            newBody += newBlock(
                "moduleCall",
                mapOf("module" to com.autojs6.studio.model.ParamValue.Text(mod.id))
            )
            cursor = r.last + 1
        }
        while (cursor < body.size) {
            newBody += body[cursor]
            cursor++
        }
        _projectState = current.copy(modules = current.modules + mod)
        updateScopeBody(newBody)
        _selectedState = null
        save()
        return mod
    }

    private fun uniqueModuleName(base: String): String {
        val clean = base.trim().ifBlank { nextModuleName() }
        val used = current.modules.map { it.name }.toSet()
        if (clean !in used) return clean
        var n = 2
        while ("${clean}_$n" in used) n++
        return "${clean}_$n"
    }

    private fun cloneBlockWithFreshIds(block: Block): Block = block.copy(
        id = Ids.next(),
        children = block.children.mapValues { (_, list) -> list.map { cloneBlockWithFreshIds(it) } }
    )

    fun updateModule(id: String, name: String? = null, args: String? = null, desc: String? = null) {
        _projectState = current.copy(
            modules = current.modules.map {
                if (it.id == id) it.copy(
                    name = name ?: it.name,
                    args = args ?: it.args,
                    desc = desc ?: it.desc
                ) else it
            }
        )
        save()
    }

    fun removeModule(id: String) {
        snapshot("删除模块")
        _projectState = current.copy(modules = current.modules.filterNot { it.id == id })
        _scopeState = Scope.Root
        save()
    }

    // ---- tests --------------------------------------------------------------
    fun addTest() {
        snapshot("新增测试")
        val n = current.tests.size + 1
        val t = TestCase(
            id = Ids.nextWith("t"),
            name = "用例 $n",
            code = "// 断言示例：\n\$setScreen('jd.coupon');\nassert(text('天天领豆').exists(), '应存在签到按钮');"
        )
        _projectState = current.copy(tests = current.tests + t)
        save()
    }

    fun updateTest(id: String, name: String? = null, code: String? = null) {
        val fieldKey = when {
            name != null && code != null -> "both"
            name != null -> "name"
            else -> "code"
        }
        val field = "test:$id" to fieldKey
        if (field != lastEditedField) snapshot("编辑测试用例")
        lastEditedField = field
        _projectState = current.copy(
            tests = current.tests.map { if (it.id == id) it.copy(name = name ?: it.name, code = code ?: it.code) else it }
        )
        save()
    }

    fun removeTest(id: String) {
        snapshot("删除测试")
        _projectState = current.copy(tests = current.tests.filterNot { it.id == id })
        save()
    }

    // ---- bridge settings ----------------------------------------------------
    fun updateBridgeUrl(url: String) {
        _projectState = current.copy(bridge = current.bridge.copy(url = url))
        save()
    }

    fun saveDevice(url: String, name: String) {
        if (url.isBlank()) return
        val list = current.bridge.devices.toMutableList()
        val hit = list.indexOfFirst { it.url == url }
        val entry = com.autojs6.studio.model.DeviceEntry(url, name.ifBlank { url.removePrefix("http://").removePrefix("https://") })
        if (hit >= 0) list[hit] = entry else list += entry
        _projectState = current.copy(bridge = current.bridge.copy(devices = list))
        save()
    }

    fun removeDevice(url: String) {
        if (url.isBlank()) return
        val next = current.bridge.devices.filterNot { it.url == url }
        if (next.size == current.bridge.devices.size) return
        _projectState = current.copy(bridge = current.bridge.copy(devices = next))
        save()
    }

    fun saveProxyPinDevice(url: String, name: String) {
        if (url.isBlank()) return
        val list = current.bridge.proxyPinDevices.toMutableList()
        val hit = list.indexOfFirst { it.url == url }
        val entry = com.autojs6.studio.model.DeviceEntry(url, name.ifBlank { url.removePrefix("http://").removePrefix("https://") })
        if (hit >= 0) list[hit] = entry else list += entry
        _projectState = current.copy(bridge = current.bridge.copy(proxyPinDevices = list))
        save()
    }

    fun removeProxyPinDevice(url: String) {
        if (url.isBlank()) return
        val next = current.bridge.proxyPinDevices.filterNot { it.url == url }
        if (next.size == current.bridge.proxyPinDevices.size) return
        _projectState = current.copy(bridge = current.bridge.copy(proxyPinDevices = next))
        save()
    }

    fun setProjectDirect(p: Project) {
        // Imported files and templates get the same repair as a loaded file (unique ids,
        // moduleCall name → id); otherwise an imported project could carry duplicate ids
        // or calls that no longer resolve now that modules are matched by id only.
        _projectState = normalizeProject(p)
        _scopeState = Scope.Root
        _selectedState = null
        save()
    }

    /** R-2：用户已确认外部 MCP 修改。只清标记，不动作用域/选中，不记撤销点。 */
    fun markExternalPatchConfirmed() {
        if (!current.externalPatchPending) return
        _projectState = current.copy(externalPatchPending = false)
        save()
    }
}
