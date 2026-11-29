# Compose UI 文案 / 编号 / 按钮 与实际行为匹配审查

**结论：共发现 15 处「文案与行为」不一致**——其中高 2、中 4、低 9。最严重的是手机（窄屏）端引导流程里的「去运行」「去真机页」按钮只改了 pane 却没切手机分栏（点下去没有可见跳转），以及帮助里宣传的 `Ctrl+K` 搜索积木快捷键在实际代码里根本没有绑定。其余多为 README「界面」章节与实现相反 / 过时，以及少数编号、位置、时态描述问题。

审查范围：`ui/panes/OtherPanes.kt`、`ui/Overlays.kt`、`ui/canvas/CanvasPanel.kt`、`ui/components/Common.kt`、`ui/fields/Fields.kt`，并对照 `README.md`「界面」章节与 `ui/Shortcuts.kt`。

---

## 高

### H1. 手机端「去运行」「去真机页」点击无可见跳转：只改 pane，不切手机分栏
- **文件:行**：`shared/src/commonMain/kotlin/com/autojs6/studio/ui/panes/OtherPanes.kt:630`；`shared/src/commonMain/kotlin/com/autojs6/studio/ui/Overlays.kt:211`
- **原文**：
  - `OtherPanes.kt:629-630`：`SmallButton("▶ 生成脚本", primary = true) { state.stepperGenerateAndClose() }` / `SmallButton("去运行") { state.showPane(com.autojs6.studio.ui.Pane.RUN) }`
  - `Overlays.kt:211`：`SmallButton("去真机页") { state.closeOverlay(); state.showPane(Pane.DEVICE) }`
- **实际行为/证据**：`StudioState.showPane` 只设置 `this.pane = pane`（`StudioState.kt:694-697`），**不改 `mobileSheet`**。手机窄屏用 `mobileSheet` 决定显示哪块（`StudioApp.kt:109-131`），默认 `mobileSheet = MobileSheet.CANVAS`（`StudioState.kt:263`）。`DevicePane` 在手机上只在 `MobileSheet.DEVICE` 分栏里渲染（`StudioApp.kt:110-115`）。所以在手机点「去运行」时 `pane` 变成 RUN，但 `mobileSheet` 仍是 DEVICE（或 CANVAS），屏幕停在「引导生成 / 编辑」分栏，用户看不到「运行」页。对照：`run()` 会显式 `mobileSheet = MobileSheet.PANE`（`StudioStateRun.kt:85`），诊断行点击也会显式 `state.mobileSheet = MobileSheet.CANVAS`（`OtherPanes.kt:233`）——说明切分栏必须显式设置，这里漏了。
- **为什么不一致**：label 承诺「去运行 / 去真机页」，实际在手机（本项目主设备）上点了没有任何页面切换；宽屏恰好因为 pane 直接渲染右侧栏才"看起来正常"。
- **建议**：两处 onClick 里补切分栏：运行→`state.mobileSheet = MobileSheet.PANE`；真机→`state.mobileSheet = MobileSheet.DEVICE`。或把 `showPane(DEVICE/RUN)` 内部统一按 pane 映射 mobileSheet。

### H2. 帮助宣称 `Ctrl+K 搜索积木`，但快捷键未绑定，按下无反应
- **文件:行**：`shared/src/commonMain/kotlin/com/autojs6/studio/ui/panes/OtherPanes.kt:1058`（旁证 `README.md:159`、`ui/palette/PalettePanel.kt:140`）
- **原文**：`HelpItem("Ctrl+S 保存 · Ctrl+Z 撤销 · Ctrl+E 导出 JS · Ctrl+K 搜索积木")`
- **实际行为/证据**：`ui/Shortcuts.kt` 的 `onKeyEvent` 只处理 F5/Shift+F5/F6/F7/F8/F9、Ctrl+S、Ctrl+Z、Ctrl+E、Escape、Delete（`Shortcuts.kt:30-58`），**没有任何 `Key.K` 分支**；全仓 `grep "Key.K"` 无结果。`README.md:183-185` 的「快捷键」小节也没有列 Ctrl+K（与本行自相矛盾）。
- **为什么不一致**：帮助条目把 Ctrl+K 当成可用快捷键，实际按键不触发任何搜索/聚焦动作（积木库搜索框也未绑定该快捷键）。
- **建议**：要么在 `Shortcuts.kt` 实现 Ctrl+K（聚焦/展开积木搜索），要么删掉帮助与 README、PalettePanel 占位里的 Ctrl+K。

---

## 中

### M1. 帮助里「左 / 中 / 右」栏位描述只在宽屏成立，手机是上下分栏、无右侧代码栏
- **文件:行**：`shared/src/commonMain/kotlin/com/autojs6/studio/ui/panes/OtherPanes.kt:1016`、`OtherPanes.kt:1049`
- **原文**：
  - `1016`：`HelpItem("左边的积木 = 一个个动作。点一下就会加到中间。")`
  - `1049`：`HelpItem("1. 左侧点积木追加到画布；点积木卡片选中，右侧实时出代码并高亮对应行。")`
- **实际行为/证据**：宽屏确为三栏「左积木库 228dp / 中画布 / 右 420dp 面板」（`StudioApp.kt:99-103`）。但手机窄屏是「画布（上 0.55）+ 积木（下 0.45）」上下分栏（`StudioApp.kt:126-130`），积木在**下方**、画布在**上方**，且没有常驻「右侧代码栏」（代码是「面板」分栏里的一个页签）。
- **为什么不一致**：这是手机主动作引导文案，却按宽屏「左/中/右」描述；新手在手机上按「左边」找积木、按「右侧」找代码都对不上。
- **建议**：改成布局无关的表述，如「在下方/『积木』区的积木点一下会加到上方/画布」「在『面板→代码』看生成代码」，或按 `wideLayout` 分支给不同文案。

### M2. 未连真机提示「先点左侧『连接』页」，但「连接」是顶部分段页签，不在左侧
- **文件:行**：`shared/src/commonMain/kotlin/com/autojs6/studio/ui/panes/OtherPanes.kt:303`
- **原文**：`"还没有连接真机：先点左侧「连接」页连上 AutoJs6，这里才有内容。"`
- **实际行为/证据**：「连接 / 分步搭建 / 工具」是 `SectionTabs` 渲染在 `DevicePane` 顶部的横向分段条（`OtherPanes.kt:278-286`），不是左侧竖向页签。宽屏 `DevicePane` 位于最右 420dp 列（`StudioApp.kt:103`），窄屏它整块就是「引导生成」分栏（`StudioApp.kt:110-115`），两种布局下「连接」都在**顶部横向**，不在左侧。
- **为什么不一致**：位置词「左侧」与实际控件方位不符，用户会往左边找。
- **建议**：改为「先点上方『连接』标签」。

### M3. README 说积木卡的「上移/下移/复制/删除」收在 `⋯` 里，实际是卡片上直接四个图标（方向相反）
- **文件:行**：`README.md:163-164`（实现证据 `shared/src/commonMain/kotlin/com/autojs6/studio/ui/canvas/CanvasPanel.kt:354-360`）
- **原文（README）**：`长按卡片左侧 ⠿ 上下拖动排序；上移/下移/复制/删除收在每张卡右上角的 ⋯ 里（以前是四个并排的图标，一屏十张卡就是四十个点击目标）。`
- **实际行为/证据**：`BlockMenu` 直接在卡片右侧渲染四个图标按钮 `↑`/`↓`/`⧉`/`✕`（`CanvasPanel.kt:354-360`）；且其代码注释明确写着「曾经收进 ⋯ 菜单，但……用户反馈不如直接摆出来」（`CanvasPanel.kt:348-352`）。也就是说 README 描述的是「曾经」，实现是「摆出来」——两者恰好相反。
- **为什么不一致**：README 会让读者以为卡片右上角有一个 `⋯` 菜单，实际没有，动作是四个常驻小图标。
- **建议**：按现实现改写 README：「卡片右侧直接给出 ↑ ↓ ⧉ ✕ 四个小按钮」。

### M4. README 说「六个页签（…真机 / 帮助）」，实际有「抓包」页、宽屏共七个
- **文件:行**：`README.md:153`（另 `README.md:118`）；实现 `shared/src/commonMain/kotlin/com/autojs6/studio/ui/StudioApp.kt:587-601`
- **原文（README:153）**：`三栏：左侧积木库、中间画布、右侧六个页签（代码 / 运行 / 测试 / 诊断 / 真机 / 帮助）。`
- **实际行为/证据**：完整模式页签列表为 `代码 / 运行 / 测试 / 诊断 / 真机 / 抓包 / 帮助`（`StudioApp.kt:591-600`，其中 `Pane.AI to "抓包"` 在 599 行），共 **7** 个；README 枚举的六个名字里**漏了「抓包」**。手机「面板」分栏还会隐藏「真机」（`showDeviceTab=false`，`StudioApp.kt:122`），可见集合随布局变化，但无论如何枚举里都缺「抓包」。
- **为什么不一致**：页签数量与名单均与实现不符（README:118 也写「六个页签」）。
- **建议**：改为「七个页签（代码 / 运行 / 测试 / 诊断 / 真机 / 抓包 / 帮助）」，并说明手机面板隐藏「真机」。

---

## 低

### L1. README 说点顶栏「高级」切换，实际菜单项叫「切换到完整模式 / 切换到简单模式」
- **文件:行**：`README.md:147`（实现 `shared/src/commonMain/kotlin/com/autojs6/studio/ui/StudioApp.kt:482`）
- **原文**：`需要完整能力时点顶栏「高级」切换，选择会被记住。`
- **实际行为/证据**：`⋯` 菜单项为 `if (state.beginnerMode) "切换到完整模式" else "切换到简单模式"`（`StudioApp.kt:482`）；全仓 UI 无「高级」字样（`grep "「高级」|\"高级\""` 在 shared 无结果）。
- **为什么不一致**：读者按 README 去找「高级」找不到。
- **建议**：统一用「切换到完整模式 / 简单模式」。

### L2. README 说 `⋯` 菜单按「视图 / 检查 / 文件 / 项目」分组，实际分组是「常用 / 检查 / 视图 / 项目」
- **文件:行**：`README.md:157-158`（实现 `shared/src/commonMain/kotlin/com/autojs6/studio/ui/StudioApp.kt:462,470,481`）
- **原文**：`…全部在「⋯」里按 视图 / 检查 / 文件 / 项目分组…`
- **实际行为/证据**：`MoreMenu` 的三处 `groupTitle` 依次为「常用」「检查」「视图 / 项目」（`StudioApp.kt:462/470/481`）。没有「文件」组，「常用」组 README 未提。
- **为什么不一致**：分组名与数量都和实际菜单不同。
- **建议**：按实现更新为「常用 / 检查 / 视图 \/ 项目」。

### L3. README 说「顶栏只有三个控件」，实际窄屏还有主页按钮、项目名，宽屏更多；且撤销无 `↶`
- **文件:行**：`README.md:156`（实现 `shared/src/commonMain/kotlin/com/autojs6/studio/ui/StudioApp.kt:191-215`、`231-268`）
- **原文**：`顶栏只有三个控件：蓝色「▶ 运行」（运行中变成「■ 停止」）、↶ 撤销、⋯ 更多。`
- **实际行为/证据**：窄屏顶栏含 `BrandMark`+`StatusDot`、项目名 `PlainNameField`、`HomeRound`(⌂ 分步搭建)、`QuietTextAction("撤销")`、`MoreMenu("⋯")`、`RunButton`（`StudioApp.kt:194-215`）；宽屏还有「保存/导出 JS/测试/诊断/体检/录制/模板/示例」等 `ToolbarText`（`StudioApp.kt:246-268`）。撤销按钮实际文案是「撤销」，无 `↶` 字形。
- **为什么不一致**：控件数量、字形都与描述不符（属概述偏差）。
- **建议**：改为「主操作是 运行 / 撤销 / 更多，其余收在 ⋯」。

### L4. 单步面板称「已同步成脚本积木」，但此时步骤只是记录下来，必须点「生成脚本并保存」才写进脚本
- **文件:行**：`shared/src/commonMain/kotlin/com/autojs6/studio/ui/Overlays.kt:855`
- **原文**：`if (entries.isNotEmpty()) "步骤都真实点过，已同步成脚本积木。"`
- **实际行为/证据**：点候选按钮只把 `NodeTapStep` 追加进 `stepEntries`（`StudioStateStep.kt:157-160`），**并不写入画布/工程**；真正把步骤展开成积木、替换工程发生在 `stepperGenerateAndClose()`（`StudioStateStep.kt:269-306`，`repo.setProjectDirect(project)`）。此提示出现在「生成脚本并保存」按钮**之前**。
- **为什么不一致**：文案用完成时「已同步」，易让用户以为不点生成也已保存而直接关闭，从而丢失已录步骤。
- **建议**：改为「步骤都真实点过了；点『生成脚本并保存』把它们写进脚本」。

### L5. 单步面板只有「① 识别当前页」一个孤立编号，没有 ② ③，编号突兀
- **文件:行**：`shared/src/commonMain/kotlin/com/autojs6/studio/ui/Overlays.kt:704`
- **原文**：`SmallButton(if (s.stepBusy) "识别中…" else "① 识别当前页", primary = true) { s.stepperRecognize() }`
- **实际行为/证据**：整段 `StepperOverlay` 其余动作（可点按钮区、插入模板动作、已录步骤、生成）均无编号，只有此处出现「①」，没有对应的 ②/③。
- **为什么不一致**：单步编号暗示有后续步骤却不存在，易误解为缺了一段。
- **建议**：去掉「①」只写「识别当前页」，或把后续环节也补齐编号。

### L6. 诊断面板「点任意一行跳到对应积木」，但没有 blockId 的行点击无任何反应
- **文件:行**：`shared/src/commonMain/kotlin/com/autojs6/studio/ui/panes/OtherPanes.kt:210`（逻辑 `OtherPanes.kt:227-235`）
- **原文**：`Text("点任意一行跳到对应积木；改完再回来检查一次", …)`
- **实际行为/证据**：行 `clickable { issue.blockId?.let { id -> … select / setScope / mobileSheet=CANVAS } }`，当 `issue.blockId == null`（如整项目级的运行日志问题）时点击不做任何事（`OtherPanes.kt:228`）。
- **为什么不一致**：「任意一行」都能跳的说法对无 blockId 的条目成立不了。
- **建议**：改为「点有积木位置的行可跳转」，或对无 blockId 行显示不可点样式。

### L7. 用例删除提示「点 ↶ 可撤销」，顶栏撤销按钮文案是「撤销」、无 ↶ 符号
- **文件:行**：`shared/src/commonMain/kotlin/com/autojs6/studio/ui/panes/OtherPanes.kt:132`（实现 `StudioApp.kt:207`、`267`）
- **原文**：`state.toast("已删除用例，点 ↶ 可撤销")`
- **实际行为/证据**：顶栏撤销按钮是 `QuietTextAction("撤销")`（纯文字「撤销」，`StudioApp.kt:207/267`），界面上并没有 `↶` 字形按钮。
- **为什么不一致**：提示里的图标与真实按钮对不上，用户会找带 ↶ 的按钮。
- **建议**：提示改为「点顶栏『撤销』可恢复」。

### L8. `EditableDropdownField` 的「暂无预置项，可手输」分支基本不可达
- **文件:行**：`shared/src/commonMain/kotlin/com/autojs6/studio/ui/fields/Fields.kt:355-361`（展开入口 `Fields.kt:325-343`）
- **原文**：`Text("暂无预置项，可手输", …)`（在 `if (expanded) { … if (items.isEmpty()) { … } }` 内）
- **实际行为/证据**：`expanded` 只能通过右侧「预置 ▾」按钮置真，而该按钮仅在 `if (items.isNotEmpty())` 时才渲染（`Fields.kt:325`）。因此只要渲染了展开按钮，`items` 就非空，进到展开区时 `items.isEmpty()` 基本不成立；该文案正常情况下永远不会显示。
- **为什么不一致**：这条「空状态提示」与其真实触发条件不匹配（多为死分支）。
- **建议**：删除该死分支，或当 `items` 为空时也允许展开并提示可手输。

### L9. 内部注释残留过时的页签/按钮名（「一键上手」「一键自检」「真机输出」）——仅注释，不影响运行
- **文件:行**：`shared/src/commonMain/kotlin/com/autojs6/studio/ui/panes/OtherPanes.kt:289-290`、`shared/src/commonMain/kotlin/com/autojs6/studio/ui/StudioState.kt:264`
- **原文**：`// …但「一键上手」里有「一键自检」可以现场探活并给人话提示…`；`/** 真机页当前标签（连接 / 一键上手 / 工具 / 真机输出）… */`
- **实际行为/证据**：真机页 `SectionTabs` 实际标签是「连接 / 分步搭建 / 工具」（`OtherPanes.kt:279-283`），不存在「一键上手」「一键自检」「真机输出」标签或按钮（`grep "一键自检"` 在 UI 无对应按钮）。
- **为什么不一致**：注释描述的控件名已过时，后续维护者会被误导；对最终用户无直接影响，故列低。
- **建议**：同步注释为「分步搭建」等现名，或删除过时说明。

---

> 说明：本次为只读审查，未改动任何源码。以上每条均可由所列 `文件:行` 代码直接核对。
