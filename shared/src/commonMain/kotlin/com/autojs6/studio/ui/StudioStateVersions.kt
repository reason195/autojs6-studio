package com.autojs6.studio.ui

import com.autojs6.studio.model.LenientProject
import com.autojs6.studio.model.Project
import com.autojs6.studio.platform.nowMillis
import com.autojs6.studio.runtime.ProjectVersion
import com.autojs6.studio.runtime.projectKey
import com.autojs6.studio.runtime.withVersion
import com.autojs6.studio.runtime.withoutVersion
import com.autojs6.studio.runtime.withoutVersions

// ---- v1.2.0 项目版本：运行成功后自动存档、一键回退 ------------------------------

/**
 * 运行结束时存一版。
 *
 * 只存**运行成功**的版本：失败运行存下来的"最新版本"会变成陷阱——用户点「回退到上次成功版本」，
 * 拿回来的却是刚跑挂的那份代码。
 */
internal fun StudioState.captureRunVersion(project: Project, ok: Boolean, steps: Int) {
    if (!ok) return
    val saved = ProjectVersion(
        at = nowMillis(),
        label = "完整运行成功",
        status = "ok",
        steps = steps,
        projectJson = LenientProject.encode(project)
    )
    val next = versionsMap.withVersion(projectKey(project), saved)
    // 内容与上一版完全相同（连跑几次没改代码）时不重复记，见 withVersion。
    if (next === versionsMap) return
    versionsMap = next
    versionStore.save(next)
}

/** 手动存一版（改完还没跑过，但觉得"现在是好的"时用）。 */
fun StudioState.saveVersionNow() {
    val project = repo.current
    val next = versionsMap.withVersion(
        projectKey(project),
        ProjectVersion(
            at = nowMillis(),
            label = "手动存档",
            status = "manual",
            steps = com.autojs6.studio.outline.Outline.stepCount(project, repo.currentScope),
            projectJson = LenientProject.encode(project)
        )
    )
    if (next === versionsMap) {
        toast("当前内容和最近一版完全一样，不用重复存档")
        return
    }
    versionsMap = next
    versionStore.save(next)
    toast("已存档为「手动存档」版本")
}

/** 回退到某一版：可撤销（先压一个撤销点），回退后立刻落盘。 */
fun StudioState.restoreVersion(version: ProjectVersion) {
    if (running) {
        toast("真机脚本正在运行，请先停止再回退版本")
        return
    }
    val restored = version.project()
    if (restored == null) {
        toast("这一版的工程内容读不出来，无法回退")
        return
    }
    repo.snapshot("回退到 ${version.label}")
    repo.setProjectDirect(restored)
    canvasNavigation.reset()
    refreshAll()
    closeVersions()
    toast("已回退到 ${version.label}（错了可以撤销）")
}

/** 回退到最近一次运行成功的版本；没有成功过就直说，不给假按钮。 */
fun StudioState.restoreLatestSuccessful() {
    val version = latestSuccessfulVersion
    if (version == null) {
        toast("还没有运行成功的版本可回退")
        return
    }
    restoreVersion(version)
}

fun StudioState.deleteVersion(version: ProjectVersion) {
    val next = versionsMap.withoutVersion(projectKey(repo.current), version.at)
    versionsMap = next
    versionStore.save(next)
    toast("已删除这一版快照")
}

/** 清空当前项目的版本快照（不影响运行历史与工程本身）。 */
fun StudioState.clearVersions() {
    val next = versionsMap.withoutVersions(projectKey(repo.current))
    versionsMap = next
    versionStore.save(next)
    toast("已清空本项目的版本快照")
}

fun StudioState.openVersions() {
    overlay = Overlay.VERSIONS
}

fun StudioState.closeVersions() {
    if (overlay == Overlay.VERSIONS) overlay = Overlay.NONE
}
