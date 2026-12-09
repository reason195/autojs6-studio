package com.autojs6.studio.ui

/** 只读保护横幅文案；为空串表示无需显示。 */
val StudioState.saveBlockedBanner: String
    get() = repo.saveBlockedReason.orEmpty()

val StudioState.canRestoreBackup: Boolean
    get() = repo.canRestoreFromBackup()

/** 横幅「从上一份 .bak 恢复」按钮。 */
fun StudioState.restoreProjectFromBackup() {
    val err = repo.restoreFromBackup()
    if (err == null) {
        refreshAll()
        toast("已从备份恢复项目，自动保存已恢复")
    } else {
        toast(err)
    }
}
