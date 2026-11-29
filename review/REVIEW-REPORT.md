# AutoJs6 Studio 代码审查报告：文案 / UI / App 行为一致性

- 审查对象：`/root/workspace/autojs6-studio`（Kotlin Multiplatform，一套 shared 代码出 Compose Desktop + Android 两个原生 App，模拟器用 Rhino 跑生成的脚本）
- 审查维度：**user-facing 文案（README / 界面文字 / 积木说明 / 帮助 / 报错提示） ↔ UI 结构 ↔ 实际代码行为** 三者是否一致
- 审查方式：Lead 全量通读 `catalog / diagnose / beginner / templates / StudioApp / Shortcuts / README`；三个子审查员分别深挖 `runtime / ui 面板弹层 / bridge 设备抓包`，逐条回到源码用 `文件:行` 核对（Lead 已抽验高、中优先级条目）
- 只读审查，未改动任何源码。

---

## 一、总体结论

主干质量很高：**积木目录与代码生成、诊断规则与新手改写、桥接调用链、错误码翻译、工具中文名、Rhino 语法守卫**这些核心部分文案与行为基本对得上（见第五节「核对通过」）。

但仍存在 **3 个高优先级、10 个中优先级、22 个低优先级**（共 35 条）的文案 / UI / 行为不一致。最需要先处理的是：

1. **源码里硬编码了真实 Bearer 令牌，且「默认只存内存」实为「默认落盘」**（安全 + 文案双重问题）；
2. **手机端「去运行 / 去真机页」按钮点了没有可见跳转**（按钮文案承诺的路由在窄屏失效）；
3. **帮助、README、搜索框都宣传「Ctrl+K 搜索积木」，但快捷键根本没实现**；
4. README 的核心描述（默认简单模式、首启 5 步向导、模板 5 个、积木 67/68 个、页签 6 个）已与实现明显脱节。

> 说明：大量「不一致」是 **产品已改、文档没跟上**（README 漂移）。它们不影响程序运行，但会误导使用者与后续维护者，属于本次审查要抓的重点。

| 编号 | 级别 | 领域 | 位置 | 一句话 |
|---|---|---|---|---|
| H1 | 高 | 配置/安全 | AppConfig.kt:28-35, StudioState.kt:500/538, StudioStateWorkbench.kt:1091-1097 | 源码硬编码真实令牌 + 首启默认写入本机存储，与「默认只存内存 / 令牌不该进仓库」相反 |
| H2 | 高 | UI/行为 | OtherPanes.kt:630, Overlays.kt:211 | 手机端「去运行 / 去真机页」只改 pane 不切手机分栏，点击无可见跳转；「去运行」还不关分步弹层 |
| H3 | 高 | 文案/功能 | OtherPanes.kt:1058, PalettePanel.kt:140, README:159 | 宣传「Ctrl+K 搜索积木」，Shortcuts.kt 无 Key.K 实现，按下无反应 |
| M1 | 中 | 文案/行为 | README:135-145, StudioState.kt:572-584 | 「打开就是简单模式」「首启 5 步向导」与实现相反：默认完整模式、首启是单页「快速开始」 |
| M2 | 中 | 文案/行为 | README:138/300, Templates.kt(18个), Beginner.kt(TemplateOverlay) | README 说 5 个模板，实际 18 个；弹层底部「都能在模拟器跑、不需要真机」与 17/18「需要手机」徽标矛盾 |
| M3 | 中 | 文案/行为 | BeginnerCopy.kt:88, StudioStateRun.kt:193-210 | 「真机不可用 / 真机返回异常」在新手模式被显示成「在真机上跑完了」（红色徽标 + 成功文案） |
| M4 | 中 | 积木说明/行为 | Friendly.kt:91, Aj6KitRuntime.kt:2041 | kitFinish「有未完成任务→WARN」实际只认 reportLeftover，跳过/屏上剩余都不算，仍报 SUCCESS |
| M5 | 中 | 积木说明/行为 | Aj6KitRuntime.kt:284-286/901-917, KitPolicy.kt:23 | skipKeywords（下单/支付/绑卡…）只在 probe() 里读，无任何积木生成 $kit.probe，护栏对生成脚本失效 |
| M6 | 中 | 文案/行为 | README:209/211/213, SimState.kt:10/179, SimRuntime.kt:912 | 示例的 crossApp 是死字段、任务不会跨到京东金融；jdDoTask 用 back() 已退弹窗，jdClosePopup 空转——README 的「跨 app 切回」「先关弹窗再重读」模拟器未真正复现 |
| M7 | 中 | 帮助文案 | OtherPanes.kt:1016/1049 | 帮助用「左/中/右」描述栏位，只在宽屏成立；手机是画布上、积木下的上下分栏，且无右侧代码栏 |
| M8 | 中 | 报错文案 | McpClient.kt:414-416, StudioStateWorkbench.kt:993 | TIMEOUT 提示只让「停脚本/重启服务」，未覆盖 README 点名的「MCP 插件开关 / 允许局域网连接」 |
| M9 | 中 | UI/行为 | OtherPanes.kt:303 | 「先点左侧『连接』页」位置错：连接是顶部分段页签，两种布局都不在左侧 |
| M10 | 中 | 文档/功能 | README:232, McpClient.kt:647-648 | 承诺「ui_dump 超 400 节点→提示区域下钻」，实际只是静默 coerceIn 截断，无任何提示 |
| L1 | 低 | 文案/行为 | README:163-164, CanvasPanel.kt:354-360 | README 说卡片「上移/下移/复制/删除收在⋯里」，实现恰好相反：直接四个常驻图标 ↑↓⧉✕ |
| L2 | 低 | 文档 | README:153/118, StudioApp.kt(7 tabs) | 「六个页签」漏了「抓包」，实际 7 个（代码/运行/测试/诊断/真机/抓包/帮助） |
| L3 | 低 | 文档 | README:139/166 vs Catalog(77) | 「67 个积木」「想看全部 68 个」过时，实际 77（UI 动态计数 77 是对的，仅 README 静态数字旧） |
| L4 | 低 | 文档 | README:156 | 「顶栏只有三个控件」不符：还有项目名、主页入口；撤销无「↶」字形 |
| L5 | 低 | 文档 | README:147/157-158 | 「顶部『高级』」实为「切换到完整模式」；⋯ 分组实为「常用/检查/视图·项目」，无「文件」组 |
| L6 | 低 | 文案 | OtherPanes.kt:132 | 「点 ↶ 可撤销」的 ↶ 按钮不存在（实际按钮文案是「撤销」） |
| L7 | 低 | 文案/时态 | Overlays.kt:855 | 分步面板在「生成脚本并保存」前就说「已同步成脚本积木」，易让人误以为已保存而丢步骤 |
| L8 | 低 | 编号 | Overlays.kt:704 | 单步面板只有孤立「① 识别当前页」，没有 ② ③，编号突兀 |
| L9 | 低 | 文案/行为 | OtherPanes.kt:210/227-235 | 诊断「点任意一行跳到对应积木」对无 blockId 的行（项目级问题）点击无反应 |
| L10 | 低 | 死分支 | Fields.kt:355-361/325 | 「暂无预置项，可手输」分支基本不可达（展开按钮仅在 items 非空时渲染） |
| L11 | 低 | 注释 | OtherPanes.kt:289-290, StudioState.kt:264 | 注释残留过时页签名（一键上手/一键自检/真机输出），实际是「连接/分步搭建/工具」 |
| L12 | 低 | 参数说明 | McpToolLabels.kt:204/254/212/282/229/331/230/332/294 | 通用参数名张冠李戴：id/query/type/url/text 在 ProxyPin、app_list、create_block、send_request、toast 里含义不同却共用一条说明 |
| L13 | 低 | 报错文案 | McpClient.kt:794-796, README:226 | 「encoding 只能传 utf-8」不准：真实枚举是 utf-8 / base64 |
| L14 | 低 | 文案 | README:237-241 | 「先在手机上做两件事（这两条）」后面实列三条 |
| L15 | 低 | 积木说明/行为 | Friendly.kt:89, Aj6KitRuntime.kt:691-713 | kitClick「避免误点屏幕边缘」实际只挡底部约 270px 禁点带，且落地页时该防护被跳过 |
| L16 | 低 | 积木说明/行为 | Friendly.kt:83, Aj6KitRuntime.kt:373-387 | kitBoot「自动拦截风控验证码」实为检测到后暂停等人（超时停手），无法拦截验证码 |
| L17 | 低 | 积木说明/行为 | Friendly.kt:90, Catalog.kt:753/1825 | kitWaitCountdown「多等几秒」默认 graceSec 实为 2 秒 |
| L18 | 低 | 文档 | README:321-323, SimRuntime.kt:96/866/875 | 「模拟器边界」引用的日志非逐字；实际 setClassShutter{false} 拦所有 Java 类（不止列出的四类） |
| L19 | 低 | 文档 | README:223 | 「实测对齐」表首行易被读成模拟器支持 class/async，实际用 Rhino 1.9.2 不支持 |
| L20 | 低 | 策略注释 | KitPolicy.kt:15-16/56/86-90 | 白名单说「其余丢弃」，但 maxRuntimeMs 被列为 known，既不生效也不告警 |
| L21 | 低 | 文档 | README:33/290 | 「130 项」测试过时，实际 @Test 约 248 个 |
| L22 | 低 | 死代码 | AiTrafficPane.kt:50-51, StudioStateAi.kt:82-157, StudioStateProject.kt:155-315 | 注释称「大模型提炼链路已移除」，代码仍完整保留（仅无 UI 入口） |

---

## 二、高优先级（建议尽快修）

### H1 源码硬编码真实令牌 + 首启默认落盘，与「只存内存 / 不该进仓库」相反
- **位置**：`config/AppConfig.kt:28-35`；`ui/StudioState.kt:500`、`:531-538`；`ui/StudioStateWorkbench.kt:1091-1097`；文案 `README.md:179`、`:247`、`:48-49`、`ui/panes/OtherPanes.kt:738`
- **文案原文**：
  - README:179「令牌默认只在内存，可勾选记住（写本机存储）。」
  - README:247「令牌走 `Authorization: Bearer`，默认只存内存。」
  - OtherPanes.kt:738「令牌（可选，开启下方开关后自动保存在本机）」
  - README:48-49「…令牌也不该进仓库。」
- **实际行为/证据**：
  - `AppConfig.defaultTokens` 硬编码了 4 台设备（一加/魅族 AutoJs6 + ProxyPin）的 Bearer 令牌（本环境已被占位符脱敏，真实仓库里是明文）。
  - `StudioState.kt:500` `rememberToken = platform.readTextFile(marker) != "0"`：首次安装标记不存在（读回 null）→ **默认 true**。
  - 初始化 `StudioState.kt:531-538` 把 `AppConfig.defaultTokens` 注入 bridge，然后 `persistTokens()`（`Workbench.kt:1091-1097`）在 rememberToken 为真时把整张令牌表写入本机文件。
- **为什么不一致**：文档和界面把「默认只在内存」当卖点，实际开箱即把（且是硬编码的）令牌落盘；同时「令牌不该进仓库」与源码里就有明文令牌直接冲突。这是安全问题，不只是文案问题。
- **建议**：① 把 `rememberToken` 默认改为 `== "1"`（默认不记住）；② 删除 `AppConfig.defaultTokens` 的硬编码令牌，改由导入/首启输入；③ 同步修正 README:179/247/48-49 与 OtherPanes.kt:738。若历史提交里已含真实令牌，应视为已泄露并轮换。

### H2 手机端「去运行 / 去真机页」点击无可见跳转（且「去运行」不关分步弹层）
- **位置**：`ui/panes/OtherPanes.kt:629-630`；`ui/Overlays.kt:211`；`ui/StudioState.kt`（`showPane`）
- **按钮原文**：`SmallButton("去运行") { state.showPane(Pane.RUN) }`、`SmallButton("去真机页") { state.closeOverlay(); state.showPane(Pane.DEVICE) }`
- **实际行为/证据**：`showPane` 只 `this.pane = pane`，**不改 `mobileSheet`**。手机窄屏靠 `mobileSheet` 决定显示哪块（`StudioApp.kt:109-131`），默认 `MobileSheet.CANVAS`（`StudioState.kt:263`）。`DevicePane` 只在 `MobileSheet.DEVICE` 分栏渲染。所以手机点「去运行 / 去真机页」时 pane 变了，但屏幕仍停在原分栏，用户看不到目标页。对照 `run()` 会显式 `mobileSheet = MobileSheet.PANE`（`StudioStateRun.kt:85`）——说明切分栏必须显式设置，这里漏了。另外「去运行」没有 `closeOverlay()`，分步弹层（`Overlay.STEPPER`）仍盖在最上层，等于点了没反应。
- **为什么**：按钮文案承诺的「去运行 / 去真机页」在本项目主设备（手机）上不成立；宽屏恰好因为 pane 直接渲染右栏才「看起来正常」。
- **建议**：两处 onClick 补 `state.mobileSheet = MobileSheet.PANE / DEVICE`；「去运行」补 `state.closeOverlay()`（或让 `showPane(DEVICE/RUN)` 内部统一映射 mobileSheet 并关闭覆盖当前 pane 的弹层）。

### H3「Ctrl+K 搜索积木」宣传了但没实现
- **位置**：`ui/panes/OtherPanes.kt:1058`；`ui/palette/PalettePanel.kt:140`；`README.md:159`；实现 `ui/Shortcuts.kt:30-58`
- **原文**：`HelpItem("Ctrl+S 保存 · Ctrl+Z 撤销 · Ctrl+E 导出 JS · Ctrl+K 搜索积木")`；`placeholder = "搜索积木（Ctrl+K）"`
- **证据**：`Shortcuts.kt` 的 `onKeyEvent` 只处理 F5/Shift+F5/F6/F7/F8/F9、Ctrl+S、Ctrl+Z、Ctrl+E、Escape、Delete，**无 `Key.K` 分支**；全仓 `grep "Key.K"` 无结果；README 的「快捷键」小节也没列 Ctrl+K（自相矛盾）。
- **建议**：在 `Shortcuts.kt` 实现 Ctrl+K（聚焦/展开积木搜索），或删掉帮助、README、搜索框占位里的 Ctrl+K 字样。

---

## 三、中优先级（逐条）

### M1 README「打开就是简单模式」「首启 5 步向导」与实现相反
- **位置**：`README.md:135-145`、`:137`；`StudioState.kt:572-584`；`StudioApp.kt`（`Overlay.GUIDE -> QuickStart`）
- **文案**：README:135「打开就是「简单模式」，不需要懂任何术语」；README:137「首次启动有 5 步向导…每步一屏，右上角可跳过」
- **证据**：`StudioState.kt:573-574` 注释「直接显示完整模式：默认不再进入简单模式」，`beginnerMode = readTextFile(BEGINNER_MARKER) == "1"`，首启无标记 → **默认完整模式**。首启 `overlay = Overlay.GUIDE`（`:582`）渲染的是 `QuickStart` 单页三卡，**不是 5 步 `GuideOverlay`**（后者只在「更多→怎么做 / 重看指南」触发）。
- **建议**：按现状改 README：默认完整模式；首启为「快速开始」单页；5 步向导是「重看指南」入口。

### M2 模板数量与「都能在模拟器跑」自相矛盾
- **位置**：`README.md:138`、`:300`；`model/Templates.kt`（18 个）；`ui/Beginner.kt`（TemplateOverlay 底部文案、TemplateCard 徽标）
- **证据**：`Templates.all` 实际 18 个（5 个基础 + 13 个 aj6_kit 京东模板），README 两处写「5 个」。模板弹层底部固定文案「这些模板都能在内置模拟手机里跑起来，不需要先连真机。」，但 17/18 个模板 `needsDevice=true`（卡片显示「需要手机」），只有 `jdCoupon` 是「可直接运行」。同一屏内文案与徽标互相打脸。
- **建议**：README 更新数量与清单；弹层底部文案改为「京东领券示例可在模拟器直接跑；其余模板需连真机」，或按 `needsDevice` 分区展示。

### M3 新手模式把「真机失败」显示成「在真机上跑完了」
- **位置**：`ui/BeginnerCopy.kt:73-89`；状态来源 `ui/StudioStateRun.kt:193-210`
- **证据**：`runStatus()` 里 `status.startsWith("真机") -> "在真机上跑完了"`。但真机失败态是 `"真机不可用"`（`:200`，level=err）和 `"真机返回异常"`（`:209`，level=err），二者都以「真机」开头 → 命中成功文案，出现「红色徽标 + 在真机上跑完了」。`BeginnerCopyTest` 只测了成功/失败模拟态，漏了真机失败态。
- **建议**：把分支改成 `status == "真机 · 完成"` 才算成功；`真机不可用/真机返回异常` 分别给「真机连不上」「真机返回看不懂」等错误文案；补测试。

### M4 kitFinish「有未完成任务→WARN」口径偏窄
- **位置**：`catalog/Friendly.kt:91`；`runtime/Aj6KitRuntime.kt:2039-2043`；`catalog/Catalog.kt:767-770`
- **证据**：`finish()` `:2041` `var r = result || (stats.leftover > 0 ? 'warn' : 'success')`；`leftover` 只由 `reportLeftover()`（仅 `kitWaitFor`/`kitClick` 失败分支）增加。被 skipKeywords 跳过的（`stats.skipped`）和屏上自然剩余的任务都不算「未完成」，仍报 SUCCESS；用户选「强制成功」还会压过 leftover。
- **建议**：把 skipped 与「屏上仍存在的任务」并入 WARN 判定；或把说明收窄为「有被记录为失败/剩余的任务时 WARN」。

### M5 skipKeywords 护栏是死代码
- **位置**：`runtime/Aj6KitRuntime.kt:283-286`、`:901-917`；`catalog/KitPolicy.kt:23`
- **证据**：`skipKws`（下单/支付/绑卡/邀请好友/开通）只在 `probe()` 内被读取；`Catalog.kt` 无任何积木生成 `$kit.probe(`（全仓 grep 无结果，kitWaitFor/kitClick 只生成 `$kit.reportLeftover`）。因此 `policy.skipKeywords` 对积木生成的脚本从不生效；注释「收尾 leftover 统计里会看到」也错，实际计入 `stats.skipped`。
- **建议**：新增调用 `$kit.probe` 的积木或在 `guard()`/遍历路径消费 skipKws；否则删/降级该注释并改为「跳过计数 stats.skipped」。

### M6 示例未复现「跨 app 切回」与「先关弹窗再重读」
- **位置**：`runtime/SimState.kt:10`、`:179`；`jvmAndroidMain/runtime/SimRuntime.kt:912`；`catalog/Catalog.kt:556-587`；`model/Samples.kt`；`README.md:209/211/213`
- **证据**：
  - `Task.crossApp`（SimState:10）只在 `SimRuntime.kt:912` 被赋 `= false`，全仓无人读取它做跳转；`jd.panel` 点任务只有「移除 → jd.popup」一条分支（SimState:156-162）。内置示例也没放 `jdCrossApp`。→ README:211「跳到京东金融后手势右滑切回」在模拟器里不存在。
  - `jdDoTask`（Catalog:556-565）结尾 `back();`，经 `SimState` 的 `"jd.popup" -> "jd.panel"`（:179）已经退掉弹窗；等走到第⑦步 `jdClosePopup`（:577-587）时页面上没有「关闭」节点，`closeNode` 为空直接 `break`，只打印「重读任务数: 0」。→ README:209「必须先关弹窗再重读」的隐患在模拟器里从未真正发生。
- **建议**：`SimState.nodeClick` 读 `crossApp==true` → 进 `jd.finance`；`jdDoTask` 完成后停在 `jd.popup`、交 `jdClosePopup` 关闭再重读；或据实修改 README 说明模拟器行为。

### M7 帮助用「左/中/右」描述栏位（手机是上下分栏）
- **位置**：`ui/panes/OtherPanes.kt:1016`、`:1049`
- **证据**：宽屏是三栏（左积木库 / 中画布 / 右面板），但手机是「画布上 0.55 + 积木下 0.45」上下分栏（`StudioApp.kt:126-130`），无右侧代码栏（代码是「面板」里的页签）。文案「左边的积木…加到中间」「右侧实时出代码」在手机上对不上。
- **建议**：改成布局无关表述，或按 `wideLayout` 分支给不同文案。

### M8 TIMEOUT 提示漏了「插件开关 / 局域网开关」
- **位置**：`bridge/McpClient.kt:411-420`；`ui/StudioStateWorkbench.kt:988-1003`（TIMEOUT 在 :993）；`README.md:239/275`
- **证据**：README 把「MCP 插件开关关着 → 连接会超时」列为主因并承诺超时提示要引导检查插件/局域网；但两处 TIMEOUT 文案只归结为「主线程被录制脚本占满」，全程不提开关。
- **建议**：TIMEOUT 分支前面补「先确认 MCP Server 开关已开、『允许局域网连接』已开」，再给主线程占用处理。

### M9「先点左侧『连接』页」位置错
- **位置**：`ui/panes/OtherPanes.kt:303`
- **证据**：「连接 / 分步搭建 / 工具」是 `DevicePane` 顶部横向分段页签（`:278-286`），两种布局都在顶部横向，不在左侧。
- **建议**：改为「先点上方『连接』标签」。

### M10 ui_dump 超 400 节点的「区域下钻」提示未实现
- **位置**：`README.md:232`；`bridge/McpClient.kt:645-654`
- **证据**：`uiDumpJson` 只是 `maxNodes.coerceIn(1,400)` 静默夹取，不触发 INVALID_ARGUMENTS、也无「改用区域下钻」提示；「区域下钻」功能只存在于拾取器的框选里，与 ui_dump 无关。
- **建议**：删除该 README 行，或在超限时返回「已按 400 节点截断，可用区域下钻继续」的提示。

---

## 四、低优先级（要点速览，均含可核对位置）

- **L1** README:163-164 说卡片动作「收在⋯里」，实际 `CanvasPanel.kt:354-360` 是常驻四图标 ↑↓⧉✕（注释明说「曾经收进⋯，用户反馈不如直接摆出来」）——方向相反。
- **L2** README:153/118「六个页签」漏「抓包」，实际 7 个（`StudioApp.kt` PaneTabs：代码/运行/测试/诊断/真机/抓包/帮助）；`README:118`「三个弹层」也过时（非 NONE 的 Overlay 有 6 个：拾取/体检/录制/模板/快速开始/分步）。
- **L3** README:139「67 个积木」/166「想看全部 68 个」过时；`Catalog` 实际 77 个（`Friendly.descriptions` 也 77 条，全部有说明；UI 的「想看全部 ${Catalog.all().size}」动态=77 是对的）。
- **L4** README:156「顶栏只有三个控件」不符：窄屏还有项目名 `PlainNameField`、主页 `HomeRound`；撤销按钮实际只是文字「撤销」，无「↶」。
- **L5** README:147「顶部『高级』」实为菜单项「切换到完整模式 / 切换到简单模式」（`StudioApp.kt:482`）；README:157-158「视图/检查/文件/项目」分组实为「常用 / 检查 / 视图·项目」（`:462/470/481`），无「文件」组。
- **L6** `OtherPanes.kt:132` 提示「点 ↶ 可撤销」，但顶栏按钮文案是「撤销」，无 ↶ 字形。
- **L7** `Overlays.kt:855` 在「生成脚本并保存」前就显示「步骤都真实点过，已同步成脚本积木」，此时步骤只在 `stepEntries`，未写入工程（真正落盘在 `stepperGenerateAndClose()`）；完成时态易让人误以为已保存而直接关闭丢步骤。
- **L8** `Overlays.kt:704` 单步面板只有孤立「① 识别当前页」，无 ②③，编号突兀。
- **L9** `OtherPanes.kt:210`「点任意一行跳到对应积木」，但 `blockId==null` 的行（项目级问题）点击无反应（`:227-235`）。
- **L10** `Fields.kt:355-361`「暂无预置项，可手输」分支不可达：展开按钮只在 `items.isNotEmpty()` 时渲染（`:325`）。
- **L11** `OtherPanes.kt:289-290`、`StudioState.kt:264` 注释残留「一键上手/一键自检/真机输出」，实际标签是「连接/分步搭建/工具」。
- **L12** `McpToolLabels.kt` 通用参数说明张冠李戴：`id`（ProxyPin 抓包流 ID ≠ 脚本 ID）、`query`（app_list 包名 ≠ script_catalog 搜索）、`type`（create_block 是 blockRequest/blockResponse ≠ 规则族）、`url`（send_request 是真实地址 ≠ 匹配规则）、`text`（toast/clipboard ≠ 设置输入框）。工具**中文名**全部正确，问题只在参数说明被通用表挡住。
- **L13** `McpClient.kt:794-796` / README:226「encoding 只能传 utf-8」不准：真实枚举是 `utf-8` / `base64`（真正报错的是无连字符的 `utf8`）；`McpToolLabels.kt:250` 自己就写了「utf-8 或 base64」。
- **L14** README:237「先在手机上做两件事（这两条）」后面实列 1/2/3 三条。
- **L15** `Friendly.kt:89` kitClick「避免误点屏幕边缘」：实际只挡底部 `[[2130,2400]]` 禁点带，且 `isLandingPage()` 为真时跳过防护（`Aj6KitRuntime.kt:691-713`）。
- **L16** `Friendly.kt:83` kitBoot「自动拦截风控验证码」：实际是检测到风险关键词后暂停轮询等人（`Aj6KitRuntime.kt:373-387`），超时停手，无法真正拦截验证码。
- **L17** `Friendly.kt:90` kitWaitCountdown「多等几秒」：默认 `graceSec=2`（`Catalog.kt:753`、`Aj6KitRuntime.kt:1825`），是「2 秒」不是「几秒」。
- **L18** README:321-323 引用日志非逐字；`SimRuntime.kt:96` `setClassShutter{false}` 拦**所有** Java 类（含 io.ktor、com.autojs6），不止列出的 java.*/javax.*/jdk.*/com.sun.*。
- **L19** README:223「实测对齐」表首行把「真机 Rhino 2.0.0 支持 class/async」与「共用同一 Rhino 引擎」并排，易误读为模拟器也支持；实际依赖 1.9.2（`libs.versions.toml`），不支持 class/async（README:128-131 自己写了）。
- **L20** `KitPolicy.kt:15-16` 白名单说「其余丢弃」，但 `known` 含 `maxRuntimeMs`，导致 policyJson 里的 maxRuntimeMs 被静默忽略（既不生效也不计入 dropped）。
- **L21** README:33/290「130 项」测试过时；`@Test` 实际约 248 个。
- **L22** `AiTrafficPane.kt:50-51` 注释称「大模型提炼链路已移除」，但 `StudioStateAi.kt:82-157` / `StudioStateProject.kt:155-315` 仍保留完整 LLM 提炼函数（仅无 UI 入口，属未清理死代码）。

---

## 五、核对通过（文案与行为一致，抽取代表项）

1. **积木目录与代码生成**：77 个 `def(...)`，77 条 `Friendly` 说明一一对应，无缺失/多余；所有积木名里的 `{占位}` 都能在上文参数中找到；11 个分类与 `CATS` 完全一致；`starterBlocks`/`POPULAR` 均真实存在。
2. **积木说明 ↔ 生成代码**：抽查 flow/app/ui/gesture/vision/data/debug/jd/kit 各类（sleep/clickNode/launchPackage/swipe/forOf/kitClick/kitWaitCountdown 等），名字、参数默认值与生成代码语义一致（如 `forOf` 生成 `for (let … of …)`，符合 Rhino 1.9.x）。
3. **诊断文案 ↔ 规则**：`Diagnose.scan/fromRun` 发射的 22 个技术标题与 `BeginnerCopy.titles` 键名逐一对上（新手改写能命中）；`runStatus` 对「未运行/运行中/异常/已退出/已停止/超时/完成·模拟」均正确改写（真机失败态除外，见 M3）。
4. **运行自动跳结果**：`run()` 显式 `showPane(Pane.RUN)` + `mobileSheet = PANE`，与 README「点运行自动跳到结果」一致。
5. **桥接主干**：端口/地址约定（AutoJs6 9637、ProxyPin 9127、裸 IP 自动补 `/mcp`）、`initialize → notifications/initialized → tools/call`、SSE 注释帧分帧、keep-alive 读首块即返回、`device_info` 嵌套解析、401「去手机复制令牌」、空响应「检查插件开关」、`PAIRING_REQUIRED / RATE_LIMITED(+retryAfterMs) / INVALID_ARGUMENTS / NODE_REF_STALE / HOST_ERROR` 翻译——均与 README 描述一致。
6. **工具中文名**：本会话 AutoJs6 的 46 个工具 + ProxyPin 全部读写/规则工具，在 `McpToolLabels.toolNames` 中一一对应，无缺失无拼错（仅参数说明问题，见 L12）。
7. **kit 主干行为**：`kitWaitFor` 的 `inScreen:true` 确实忽略离屏节点；`kitWaitCountdown` 默认 12s 保底 + 2s 余量与运行时一致；`kitBoot` 危险页正则与运行时判定对应；内置示例 3 个任务 + 收工轮次可走通。

---

## 六、修复优先级建议

1. **先修 H1**（移除硬编码令牌 + 默认不落盘），这是唯一涉及凭据安全的问题，且与文档承诺直接冲突。
2. **再修 H2 / H3**（手机端路由跳转 + Ctrl+K），都是用户高频点击/按键路径上的「点了没反应」。
3. **批量更新 README 漂移**（M1/M2、L2/L3/L4/L5、L21 等一键可改）：产品已改、文档没跟上，属于阅读即误导。
4. **回归 M3 / M4 / M5 / M6 的行为**（新手失败态文案、护栏 WARN 口径、skipKeywords 死代码、示例两环），需要改代码 + 补测试。

---

### 附：分部审查明细
- `review/runtime.md`（runtime 行为 × 文案，10 条）
- `review/ui.md`（UI 面板/弹层 × 文案，15 条）
- `review/bridge.md`（桥接/设备/抓包 AI × 文案，7 条）
- 本报告（Lead 汇总 + 自身对 catalog/diagnose/beginner/templates/StudioApp/Shortcuts/README 的审查）

---

## 七、本轮改动清单
> 已通过 `:shared:compileKotlinJvm` 与完整 `:shared:jvmTest`（全部通过）。**按你的要求，预置令牌已恢复**（非删除），相关测试与文案同步恢复/校准。

**令牌（恢复）**
- `config/AppConfig.kt` 的 `defaultTokens` 恢复为 4 台设备预置令牌；`ProxyPinImportTest` 夹具令牌恢复；`P2FixesTest` 两个「预置令牌」用例恢复原状。
- 文案校准为「已预置一加 12 / 魅族 17 Pro 内网令牌 + 默认记住在本机私有存储，可关闭」。
- ⚠ 提醒：仓库因此**含内网 Bearer 令牌**，请确保仓库与构建产物不外泄；一旦外泄立即轮换这四台设备的令牌。

**高 / 中（行为与文案）**
- **H2** 手机端「去运行 / 去真机页」补 `mobileSheet` 切换并关闭弹层。
- **H3** 实现 `Ctrl+K` 聚焦积木搜索框（`Shortcuts` + `StudioState.paletteSearchTick` + `PalettePanel` 的 `FocusRequester` + `SearchField`）。
- **M1** README 默认模式 / 首启向导改写；**M2** 模板数 5→18 + 模板弹层底部按「需要手机 / 可直接运行」说明；**M3** 「真机不可用 / 返回异常」不再显示成「在真机上跑完了」；**M7** 帮助栏位改为布局无关；**M8** TIMEOUT 提示补「插件开关 / 允许局域网连接」；**M9** 「左侧连接」→「上方标签」；**M10** README `ui_dump` 说明改为静默夹取。
- **M4** 以文案一致收口：`Friendly.kt` 的 kitBoot / kitClick / kitWaitCountdown / kitFinish 说明按真实行为重写；`KitPolicy` 注明 policyJson 里的 maxRuntimeMs 被忽略。
- **M5 真实实现**（改运行逻辑）：`Aj6KitRuntime.clickSel` 在点击前按 `skipKeywords` 二次拦截（`stats.skipped++`、返回 `reason:'skip'`、不点击）；`Catalog` 的 `kitClick` 把 `skip` 当良性跳过（不计 leftover/failed）；新增集成测试 `kitClickSkipsTasksMatchingSkipKeywords`。
- **M6（跨 App 部分）真实实现**：`SimState.nodeClick` 对 `crossApp` 任务真的切到 `jd.finance`，再由 `back()`/手势回到 `jd.panel`；示例流程与 `RuntimeTest` 仍通过。

**低**：L1 卡片四图标描述、L2 七页签/六弹层、L3 77 积木、L4 顶栏控件、L5「切换到完整模式」+分组名、L6 撤销提示、L7「已同步」时态、L9 诊断跳转措辞、L10 删除不可达「暂无预置项」分支、L11 过时注释、L12 模糊 MCP 参数改为「视工具而定」、L13 encoding=utf-8/base64、L14 三件事、L15/L16/L17 kit 措辞、L18 Java 边界日志、L19 Rhino 版本、L20 KitPolicy 注记、L21 约 250 项、L22 AI 面板注释校准。

## 八、仍建议跟进
- **M6（关弹窗→重读）**：目前模拟器里 `jdDoTask` 用 `back()` 顺手退掉了空弹窗，`jdClosePopup` 多为空操作（README 已如实说明）。要按真机复现，需要让 `jdDoTask` 停在弹窗、由 `jdClosePopup` 关闭并重读，且重排示例循环——会改动运行路径，建议单独立项并同步改测试。
- **L8**：单步面板孤立「①」编号（改动需同步多处引用文案）。
- 说明：M5 已实做并补测试（见第七节）；M4 仍为「文案与代码一致」处理。
