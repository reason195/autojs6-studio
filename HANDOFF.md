# AutoJs6 Studio 1.3.1 交接

## 1. 当前总目标与验收标准

保持 1.3.1 和现有 17 项未提交改动，仅用一加 .6 的独立离线工程核对目标锁定与切换、窄屏确认与取消、画布拖放及三处首屏现象。验收按实际交互记录，区分状态模拟与完整任务，结束时移除临时包并核对原状态。

## 2. 已完成改动清单

**本次续接仅更新验证记录**

- 更新 `docs/BUILDING.md` 与 `HANDOFF.md`。未改源码、版本或测试，未重跑已有单测、Gradle 构建和审计。下列源码改动均为前序工作。

本轮 UI 文件均位于 `shared/src/commonMain/kotlin/com/autojs6/studio/ui/`。

- `canvas/PaletteDrag.kt` 的 `end` 松手时重新计算落点。`StudioStateEditor.kt` 的 `dropBlock` 核对作用域、容器和索引，有效插入后定位新积木。
- `StudioStateAiDiagnosis.kt`、`StudioStateAiTests.kt`、`StudioStateAiInline.kt`、`StudioStateAiWorkflow.kt` 的确认入口核对待发送预览、项目、模型配置及相关输入，拒绝失效请求。
- `StudioStateAiAgent.kt` 的 `AiAgentRequest`、`confirmAiAgentCloudStart` 固定任务设置并核对目标。更新 `StudioState.kt` 中的待确认状态和设备设置入口，`StudioStateRun.kt` 的 `guardRunTargetChange` 拦截运行中的目标切换。
- `AiCockpitCards.kt` 提供 `AiCloudActions`，`AiTrafficPane.kt` 复用换行操作区。`AiInlineCopilotBar.kt` 同步忙碌状态，其他 AI 工作占用时仍允许取消。
- `shared/src/jvmTest/kotlin/com/autojs6/studio/WorkspaceContinuityTest.kt` 新增 11 项回归。`README.md`、`docs/release-notes.md`、`docs/BUILDING.md` 和 `HANDOFF.md` 已同步。

**前序已推送工作记录**

基线 master 4e45f18，开始时 git status 干净，版本保持 1.3.1。下列 Kotlin 文件相对 shared/src/commonMain/kotlin/com/autojs6/studio/ui/。

- Workspace.kt 的 InspectorShortcut、Inspector、InspectorSheet，StudioStateInsert.kt 的 openInsertBefore/openInsertAfter，canvas/InsertionButton.kt、canvas/CanvasPanel.kt、canvas/BlockActionBar.kt。手机选中后前后插，空分支可加，桌面逐位置入口保留，试跑提前。抽屉按可见高度约束滚动区。
- AiInlineCopilotBar.kt、panes/SmallButton.kt、StudioStateAiInline.kt。副驾等宽双列或四列，预览可滚动，确认操作独立。确认发送前检查目标和工程。
- panes/StepGuidePane.kt 的 StepStageNav，panes/RunButton.kt 的 MobileRunBar/runTargetLabel，StudioState.kt、StudioStateDevice.kt 的 bridgeUrl/resetDeviceSummary。阶段触控高度、设备型号和状态分行、换址清除旧型号。
- panes/CodeRunPanes.kt、panes/DiagPane.kt、panes/DevicePane.kt、panes/HelpPane.kt、AiTrafficPane.kt、ScreenEditor.kt、Beginner.kt、StudioApp.kt、CommandOverlay.kt、Overlays.kt、ReviewOverlay.kt、StarterOverlay.kt。代码行号、运行、诊断、设备、帮助、AI、候选操作、快速开始与示例、项目库、功能搜索、流程图、体检、录制、运行前检查、场景模板逐页调整。
- shared/src/jvmTest/kotlin/com/autojs6/studio/WorkspaceContinuityTest.kt 新增 5 项回归。README.md、docs/release-notes.md、docs/BUILDING.md 与本文件同步。
- 仓库外本轮临时目录 /tmp/studio-131.YubNjM4Q。原 /tmp/studio-review.nXL84QXj/ 的 beans.a6proj.json、beans.js 及 build.py 未改，原工程 allowLive=false。

本次续接在上述工作区基础上另改以下文件。

- panes/CodeRunPanes.kt 的 CodePane 移除字符数估宽，按实际排版和视口宽度设置行宽。StudioStateAiInline.kt 的 applyAiInlinePreview 在应用前再次核对目标，cancelAiInlineWork 清掉旧目标。
- shared/src/jvmTest/kotlin/com/autojs6/studio/WorkspaceContinuityTest.kt 增加 scrollingToTheRightKeepsTheEndOfLongCodeVisible，补充切换选中后旧回调不能应用补丁的断言。
- README.md、docs/release-notes.md、docs/BUILDING.md、HANDOFF.md 同步。临时目录 /tmp/studio-check.RaKhnw8z 仅供本机验证。review.html 内含全部 24 张离屏图，没有手机截图。

本次续验仅补充 `docs/BUILDING.md` 和 `HANDOFF.md` 的验证记录。仓库外的 `/tmp/studio-review-local.3vawpp2j/review.html` 按本轮 4 张、历史 24 张分组，默认原尺寸，可翻页和切换适应窗口。该页引用原临时目录中的离屏 PNG，清理目录后链接会失效。

## 3. 已运行验证与真实结果

**一加 360dp 隔离离线复验（1.3.1）**

- 指挥官已逐图核对旧图 24 张和新图 4 张。均为离屏图，不能据此判断真机滚动和触控。
- 仅在一加 CPH2581 上使用独立临时包，屏幕 1440 × 3168、密度 640（360dp）、系统字体 1.0。复用已有 debug 构建产物，使用内存练习工程和隔离平台，安装前核对包名、权限和设备，运行时确认无网络权限。未启动或覆盖原应用，未导入、运行或撤销用户工程。
- 实体屏首轮仅用内存状态模拟运行。AI 真机任务标记开启时，直接改目标被拦截，关闭标记后可切换。普通脚本的运行标记单独开启时，直接给内部地址属性赋值未被拦截。下述设备页更新入口另测，不能用内部赋值结果推断设备页允许切换。
- 随后手机锁屏，未解锁或对系统发送触控。以下为一加机上离屏测试，在临时包的独立窗口中向应用自身分发触控事件，按既有系统栏测量留出空间，内容区 1440 × 2944（360 × 736dp）。实体屏手势、系统栏遮挡和原应用端到端交互未验。
- 将任务状态设为运行中，设备页使用的 updateBridgeUrl 对 AI 真机任务和普通脚本均拒绝切换。调用 stopAiDeviceAgent 或结束模拟脚本状态后均可换至另一个虚构目标。没有启动真实任务，任务自然结束后的切换未验。
- 窄屏确认区使用本地计数回调。336dp 宽、常规字号和 176dp 宽、1.5 倍字号均可确认和取消，后一组两按钮分行。点击确认和取消各一次后，忙碌时再各点一次，最终均为确认 1 次、取消 2 次。无模型请求。
- 帮助页首次进入时，选中的帮助标签仅露出一部分。横向左滑后滚动量从 0 到 121 像素，文字与点击区均完整可见。
- 分步搭建依次切换第 1 至 5 阶段再回到第 1 阶段，当前阶段均有独立强调色，字重 600，其余为 400，当前阶段可按位置和样式区分。五个标题均报告水平溢出，未报告排版省略号。实体屏文字是否截断未验。
- 场景模板在该窗口首屏已完整显示生成按钮，初始禁用。上滑到底移动 41 像素，按钮完整落在滚动区内。在控件文字栏填入练习文字后，按钮启用并带点击操作，未点生成。打开模板前与填入文字后练习工程相等，根节点及积木顺序未变。三处离屏记录均不作为实体屏缺陷结论。
- 画布在 360dp 单栏没有跨栏拖放入口。临时并排放置积木库和画布组件，长按拖放后积木从 3 个增至 4 个，新增项被选中，撤销后原有标识与顺序一致。取消拖动未新增积木。
- 两次机上离屏测试分别在 65 秒、200 秒到达等待上限，上述结果只采用实际收回的分项记录。960dp 布局按默认面板宽度收起了积木库，未完成整页拖放。\n- 前几次临时包均核对一致后卸载。实体屏首轮已核对前台应用恢复，前几次机上离屏结束后核对前台和锁屏标记未变。最后一次补验期间原调试连接中断，重连一度报 No route to host。连接恢复后仅核对一加 .6，确认临时包哈希与本地一致后卸载，再查临时包不存在、原应用仍在、设备仍处锁屏。未收回该轮有效记录，1200dp 整页拖放与落点失效保护的机上验证均未验。

**前序代码验证（未在本次重跑）**

- 修复前 4 项 AI 确认回归失败。修复后定向测试 8 项中仅 2 项拖放回归仍失败。随后修复拖放并补齐定位调用参数，最终全量通过。
- Gradle 均使用 `--offline --console=plain --no-parallel --max-workers=2` 顺序运行。`:shared:jvmTest` 共 100 个测试类、634 项通过，无失败或跳过。`:androidApp:assembleDebug :desktop:compileKotlinJvm` 通过，未安装到手机。
- `git diff --check` 通过。在排除指定 26 个文件的临时副本中运行 `python3 tools/audit.py`，0 错误、0 警告。未执行会读取受限文件的全仓审计。
- `:desktop:run` 离屏生成 `/tmp/studio-review.jjmWF7GG/` 下的 `wide.png`、`narrow.png`、`dark.png`、`mobile.png`。四张新图和原审查页 24 张内嵌图均通过原尺寸解码和非空白检查。离屏点击测试覆盖了窄屏放大字体时的确认、取消和忙碌状态。此后指挥官已补齐 28 张图的目视核对。

**前序验证记录，仅供追溯**

- 续接最终结果以 docs/BUILDING.md 的「一加 360dp 复测与长行修复」为准。离线 :shared:jvmTest --rerun 100 份报告，623 项全部通过。:androidApp:assembleDebug :desktop:compileKotlinJvm 和临时测试模块一起构建通过。python3 tools/audit.py 为 0 error / 0 warn / 0 info，git diff --check 和 git diff --cached --check 通过。中途 Gradle 客户端曾退出 143，临时模块首次遇到 No cached version available for offline mode 和 internal setter 编译错误，已改用与宿主一致的依赖和测试模块编译配置。不要使用旧的失败日志作为最终结果。
- 一加系统栏为 y=160 和 y=3104，阶段按钮 y=204–396，y=203 不切换，y=205 能切换。半展开抽屉滚动区到 3104，单日志工程的检查触控区到 3005。上滑先展开，末项可见，检查可打开，系统返回、边缘返回和完成通过。未验证保持半展开单独滚动。独立工程前后插、连续添加与撤销通过。测试中单块曾处于跳过状态，原因未确认，已撤销并核实后才单独试跑。由一加向原连接的魅族发送一条测试日志，读回标记和成功历史，型号与状态分行。已撤销导入、保留自动备份，原画布和连接均恢复。
- 独立无网络测试包在一加实测 1.5 倍字体、模拟长型号和状态、副驾取消、错位保护、应用与撤销。600 字母和 300 汉字长行滑到底原来均为空白，修复后末端 x=1392，继续滑动仍有内容。最终 debug APK 已保留数据升级到一加，校验一致。首次未捕获冷启，切回画布强停后确认为 COLD，再次确认原画布、连接、阶段按钮。两个临时包已卸载，未更改系统字号、权限或配对。上一轮魅族装的是长行修复前的 APK。
- 重新生成 19 页离屏图和 5 组属性图，已检查尺寸、OCR、属性图末三帧及 HTML 内嵌文件一致性。当前工具只返回图像占位，人工目视未验证。

以下为此前验证记录。

- JVM 第一轮新用例误比较归一化前的对象，已修正为比较实际载入后的工程引用。随后 IntakeAndDesktopShellTest 的 a second instance hands its files to the running one 一次报 Expected value to be true。最终 :shared:jvmTest --rerun 100 份 XML，622 项全过，零跳过。:androidApp:assembleDebug :desktop:compileKotlinJvm 60 个任务成功。python3 tools/audit.py 0 error / 0 warn / 0 info，git diff --check 和 git diff --cached --check 无输出。早期 Gradle 客户端数次退出 143，最终采用 serial.sh 中的离线参数，勿直接跑整个脚本，后段有自动装机。
- 19 页和五组属性图复核、魅族 APK 及实测见 docs/BUILDING.md 新段。魅族先导入的各独立脚本均已撤销。最后布局测试从多选恢复后测完抽屉，打开试跑菜单时 UiAutomation 一度 no Studio labels。已撤销最后一次布局导入，原画布已恢复。冷启后确认原画布和原连接。检测包已卸载。
- 魅族 Studio 连接页实时核实 CPH2581、Android 17、无障碍已就绪。独立只读副本先确认屏幕亮但不在京东金融。独立限时副本只保留包名、安全、入口和唯一匹配，去掉浏览及任务列表，普通、标记和跟踪均通过 Rhino Parser。首次限制导航标签未进京豆页。只读核实原生产入口 ID 唯一且可点击后，按原入口进入京豆页，日志有 ENTRY、BEANPAGE 和 DUPLICATE，无 CLICKED。Studio 历史失败。检测器把 OFFER 截成 OFF，不能解读为熄屏。追加只读脚本 counts.py 的 countflags=10001010100000，页面存在单个同名文本，启用、可见，可点击匹配数零，直接父节点也不可点击。没有已领、无可领或到账证据，未点击领取。没有运行用户工程，没有执行登录、支付或任务。临时文件不要提交。

**本次续验（沿用 46b3836 及 17 项在途改动）**

- `git status --short` 与 `git diff --check` 通过。沿用已通过的门禁，未重复运行 Gradle 或真机用例。
- 旧的 24 图页面早于在途改动。本轮 4 张中仅 mobile.png 与旧页的 ai.png 逐字节一致。无头 Chromium 在 1280×860、760×900、360×820 三个固定视口分别逐张检查，均为 28/28 加载成功、原尺寸匹配、可翻页、可滚至右下角并可适应窗口。直接指定窗口宽 360 时实际视口宽为 500，已改用固定视口并读取实际宽高确认。
- 当前无可见桌面，逐页目视未验证。ADB 列表没有指定一加，未操作其他设备。下节所列真机交互仍待验。

## 4. 未完成事项与下一步第一条指令

1. 如需续验，先执行 `git status --short && git diff --check`。保持既有 17 项改动，不重复已通过的测试。确认唯一一加 .6 和屏幕可用后，仅用独立无网络测试包及内存练习工程。
2. 实体屏尚需复核设备页更新入口、窄屏确认与取消、帮助标签横向滚动、五阶段选中样式及文字末尾、模板按钮滚动与可达性。只测到按钮可用，不点生成。360dp 单栏不提供跨栏拖放，需区分独立组件与正式工作区。如补验整页拖放，请保证积木库可见，并重新验证松手前落点消失的情况。
3. 未真实启动任务，不能外推自然结束后的切换。首次授权、配对、真实模型发送及用户脚本均不在授权范围内，不要为补验执行这些操作。卸载仅限本次创建并核对过的临时包，勿对原工程执行撤销。

续验入口见第 2 节的分组页面。有可见桌面时先看本轮 4 张，旧 24 张仅供对照。未匹配到指定一加时不操作其他设备。

## 5. 关键约束与已排雷结论

本次范围仅限交接文档、安全 UI、`shared/src/jvmTest/kotlin/com/autojs6/studio/WorkspaceContinuityTest.kt` 和指定的验证记录更新。排除 `StudioStateBridgeConfig.kt`、`StudioStateConfigPersistence.kt`。禁止全仓扫描、读取凭据、回显认证或隐私信息。只用一加 .6，其他设备不操作。不得执行用户工程、发起模型请求、点生成、改配对或账户、清数据、重置手机。版本保持 1.3.x，不提交、不推送、不发布。

保留用户列出的 11 个源码和 15 个测试文件的禁读限制。命令仅输出文件名、行号、统计计数，测试失败只看用例名。不要读取本地凭据或输出隐私画面。受限审计不能替代完整审计，图像解码不能替代目视验收。没有明确指令不要提交、推送、发布。

遵守 AGENTS.md，固定当前模型，不手动压缩。不读出令牌、私有画面、地址、用户脚本。只用新建测试工程，不清数据、不重置权限、不改配对。遇 400/429 立即停止。离线顺序构建，取消 A6_MCP_TOKEN A6_USB_LIVE A6_MCP_URL 环境变量，使用 --offline --console=plain --no-parallel --max-workers=2 --no-daemon -Pkotlin.compiler.execution.strategy=in-process，本轮限制 JVM 处理器数 2 和堆 2650m。手机脚本只有真机执行，Rhino 只做语法解析。原生产脚本和临时副本不能进公开仓库。未经明确要求不提交或发版。
