package com.autojs6.studio.ui

// 从 StudioState 主文件拆出的导航/模板/主题/引导入口，避免主文件超过行数棘轮上限。

fun StudioState.dismissGuide() {
    showGuide = false
    if (overlay == Overlay.GUIDE) overlay = Overlay.NONE
    platform.writeTextFile(StudioState.GUIDE_MARKER, "1")
}

/** Closes the [Overlay.GUIDE] QuickStart home and opens one of its three paths. */
fun StudioState.openFromQuickStart(openPath: () -> Unit) {
    dismissGuide()
    openPath()
}

/** 随时把「快速开始」整页入口重新打开出来（更多菜单 → 快速开始）。 */
fun StudioState.openQuickStart() {
    showGuide = false
    overlay = Overlay.GUIDE
}

fun StudioState.changeThemeMode(mode: ThemeMode) {
    themeMode = mode
    platform.writeTextFile(StudioState.THEME_PATH, mode.name)
}

/** 跟随系统 → 浅色 → 暗色 循环切换。 */
fun StudioState.cycleThemeMode() = changeThemeMode(themeMode.next())

/** 顶栏真机状态点击入口：直达连接页，不改模式、不改工作区状态。 */
fun StudioState.openDeviceConnection() {
    // 用户手动点进来时，之前挂起的「连上之后去做 X」已经失效，先清掉再改页面。
    afterConnect = null
    stepFullscreen = false
    pane = Pane.DEVICE
    deviceTab = "connect"
    mobileSheet = MobileSheet.DEVICE
}

/** 进入分步搭建前校验阶段：若无已录步骤且停留在空审查页或空会话，自动归位到阶段 0（目标 App），避免一打开就落在「⑤ 审查生成」。 */
private fun StudioState.normalizeStepStageOnEnter() {
    val noData = stepEntries.isEmpty() && stepAllBoundsNodes.isEmpty() && stepLayoutNodes.isEmpty()
    if (noData || (stepWizardStage == 4 && stepEntries.isEmpty())) {
        stepWizardStage = if (stepAllBoundsNodes.isNotEmpty() || stepLayoutNodes.isNotEmpty()) 2 else 0
        if (stepStatus.startsWith("已跳过可选阶段")) stepStatus = ""
    }
}

/** 快速开始 → 真机入口：已连接直接进「分步搭建」，未连接先落到连接页。 */
fun StudioState.openDeviceGuide() {
    // 首页按钮在已连接时写的是「开始引导生成」，落到连接页会让用户以为没生效。
    if (deviceInfo != null || deviceStatusLevel == "ok") {
        openStepBuilder()
    } else {
        // 未连接：落到连接页，连上之后自动进入分步搭建，不用用户再点一次。
        connectThen(AfterConnect.STEPS)
        stepFullscreen = false
    }
}

/**
 * 进入分步搭建。
 *  - 手机：独立的主分栏（底部导航的第四个按钮），和其它三个入口平级，不再藏在「真机」子页签里；
 *  - 桌面：仍是沉浸式全屏页，返回后落回真机连接页。
 */
fun StudioState.openStepBuilder() {
    pane = Pane.DEVICE
    deviceTab = "guide"
    normalizeStepStageOnEnter()
    if (platform.name == "android") {
        mobileSheet = MobileSheet.STEP
        stepFullscreen = false
    } else {
        mobileSheet = MobileSheet.DEVICE
        stepFullscreen = true
    }
}

/** 兼容旧调用：进入分步搭建（手机端走独立分栏，桌面端走全屏）。 */
fun StudioState.enterStepFullscreen() = openStepBuilder()

/** 退出全屏；桌面上退回真机连接页，避免落在一个不存在子页签的空白页。 */
fun StudioState.exitStepFullscreen() {
    stepFullscreen = false
    if (deviceTab == "guide") deviceTab = "connect"
}

fun StudioState.openTemplates() { showTemplatePicker = true }

fun StudioState.closeTemplates() { showTemplatePicker = false }

/** Loads a ready-made script and tells the user what to do next. */
fun StudioState.applyTemplate(template: com.autojs6.studio.model.Template) {
    clearAiProjectDrafts()
    repo.snapshot("选择模板")
    repo.setProjectDirect(template.build())
    showTemplatePicker = false
    refreshAll()
    showPane(Pane.RUN)
    toast("已载入「${template.title}」，点「▶ 运行」看看效果")
}

