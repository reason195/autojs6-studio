package com.autojs6.studio.ui.canvas

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.autojs6.studio.model.Block
import com.autojs6.studio.model.TreeOps
import com.autojs6.studio.store.ProjectRepo
import com.autojs6.studio.ui.MobileSheet
import com.autojs6.studio.ui.Palette
import com.autojs6.studio.ui.StudioState

/** 折叠只影响当前编辑视图，不进入项目、撤销栈和生成的脚本。 */
internal class CanvasNavigation {
    private var folded by mutableStateOf(emptySet<String>())
    class Request(val id: String, val rootId: String)
    var pending by mutableStateOf<Request?>(null)
        private set
    var visible by mutableStateOf<Request?>(null)
        private set

    fun reset() {
        folded = emptySet()
        pending = null
        visible = null
    }

    fun isFolded(id: String) = id in folded

    fun toggle(repo: ProjectRepo, block: Block) {
        if (isFolded(block.id)) {
            folded -= block.id
        } else {
            val selected = repo.selectedId
            if (selected != null && block.children.values.any { TreeOps.find(it, selected) != null }) {
                repo.select(block.id)
            }
            folded += block.id
        }
    }

    fun locate(repo: ProjectRepo, id: String): Boolean = request(repo, id, select = true)

    /**
     * 运行进度跟随：只把正在执行的积木滚到可见位置，不改选中、不切作用域。
     * 用户正在别的模块里编辑时不打断（返回 false），避免运行时抢走编辑位置。
     */
    fun follow(repo: ProjectRepo, id: String): Boolean = request(repo, id, select = false)

    private fun request(repo: ProjectRepo, id: String, select: Boolean): Boolean {
        val scope = repo.scopeOfBlock(id) ?: return false
        if (scope != repo.currentScope) {
            if (!select) return false
            repo.setScope(scope)
        }
        val parents = mutableListOf<String>()
        fun find(block: Block): Boolean {
            if (block.id == id) return true
            if (!block.children.values.any { it.any(::find) }) return false
            parents.add(block.id)
            return true
        }
        val root = repo.scopeList().firstOrNull(::find) ?: return false
        folded -= parents.toSet()
        if (select) repo.select(id)
        visible = null
        pending = Request(id, root.id)
        return true
    }

    /** 先滚到 LazyColumn 的顶层项，等嵌套卡片完成布局再定位标题。 */
    @Composable
    fun ScrollToRequest(list: LazyListState, body: List<Block>, headerCount: Int) {
        val request = pending ?: return
        LaunchedEffect(request, headerCount) {
            val index = body.indexOfFirst { it.id == request.rootId }
            if (index >= 0) {
                if (list.layoutInfo.visibleItemsInfo.none { it.key == request.rootId }) {
                    list.scrollToItem(index + headerCount)
                }
                visible = request
            }
            if (pending === request) pending = null
        }
    }

    @OptIn(ExperimentalFoundationApi::class)
    @Composable
    fun headerModifier(id: String): Modifier {
        val request = visible?.takeIf { it.id == id } ?: return Modifier
        val requester = remember { BringIntoViewRequester() }
        LaunchedEffect(request) {
            withFrameNanos { }
            requester.bringIntoView()
            if (visible === request) visible = null
        }
        return Modifier.bringIntoViewRequester(requester)
    }
}

@Composable
internal fun FoldButton(nav: CanvasNavigation, repo: ProjectRepo, block: Block) {
    val count = block.children.values.sumOf { it.size }
    if (count == 0) return
    Text(
        if (nav.isFolded(block.id)) "展开 $count" else "收起",
        color = Palette.accent, fontSize = 12.sp,
        modifier = Modifier.clickable { nav.toggle(repo, block) }.padding(horizontal = 6.dp, vertical = 8.dp)
    )
}

internal fun StudioState.locateOnCanvas(id: String): Boolean {
    if (!canvasNavigation.locate(repo, id)) return false
    stepFullscreen = false
    mobileSheet = MobileSheet.CANVAS
    return true
}
