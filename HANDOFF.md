# AutoJs6 Studio 1.3.1 交接记录（2026-12-30）

## 1. 当前总目标与验收标准

延续用户已选的 A/B/C 和 19 页 UI 审查修复，验证手机系统栏、设备身份、试跑、手机前后插入、内联副驾以及京东金融官方 App 内免费领京豆的生产路径。真实到账只能凭同一账户领取成功提示、记录或差分。一加已接回 ADB，完成两处边界、独立日志工程和放大字体验证。修复长行横滑到底变空白的问题。最终 623 项 JVM 测试和构建通过。本次真机已进京豆页，唯一性护栏在点领取前停止，未领取，未验证到账。不要自动再试领豆或改成点父级、猜坐标。版本保持 1.3.1，未发布。

## 2. 已完成改动清单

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

## 3. 已运行验证与真实结果

- 续接最终结果以 docs/BUILDING.md 的「一加 360dp 复测与长行修复」为准。离线 :shared:jvmTest --rerun 100 份报告，623 项全部通过。:androidApp:assembleDebug :desktop:compileKotlinJvm 和临时测试模块一起构建通过。python3 tools/audit.py 为 0 error / 0 warn / 0 info，git diff --check 和 git diff --cached --check 通过。中途 Gradle 客户端曾退出 143，临时模块首次遇到 No cached version available for offline mode 和 internal setter 编译错误，已改用与宿主一致的依赖和测试模块编译配置。不要使用旧的失败日志作为最终结果。
- 一加系统栏为 y=160 和 y=3104，阶段按钮 y=204–396，y=203 不切换，y=205 能切换。半展开抽屉滚动区到 3104，单日志工程的检查触控区到 3005。上滑先展开，末项可见，检查可打开，系统返回、边缘返回和完成通过。未验证保持半展开单独滚动。独立工程前后插、连续添加与撤销通过。测试中单块曾处于跳过状态，原因未确认，已撤销并核实后才单独试跑。由一加向原连接的魅族发送一条测试日志，读回标记和成功历史，型号与状态分行。已撤销导入、保留自动备份，原画布和连接均恢复。
- 独立无网络测试包在一加实测 1.5 倍字体、模拟长型号和状态、副驾取消、错位保护、应用与撤销。600 字母和 300 汉字长行滑到底原来均为空白，修复后末端 x=1392，继续滑动仍有内容。最终 debug APK 已保留数据升级到一加，校验一致。首次未捕获冷启，切回画布强停后确认为 COLD，再次确认原画布、连接、阶段按钮。两个临时包已卸载，未更改系统字号、权限或配对。上一轮魅族装的是长行修复前的 APK。
- 重新生成 19 页离屏图和 5 组属性图，已检查尺寸、OCR、属性图末三帧及 HTML 内嵌文件一致性。当前工具只返回图像占位，人工目视未验证。

以下为此前验证记录。

- JVM 第一轮新用例误比较归一化前的对象，已修正为比较实际载入后的工程引用。随后 IntakeAndDesktopShellTest 的 a second instance hands its files to the running one 一次报 Expected value to be true。最终 :shared:jvmTest --rerun 100 份 XML，622 项全过，零跳过。:androidApp:assembleDebug :desktop:compileKotlinJvm 60 个任务成功。python3 tools/audit.py 0 error / 0 warn / 0 info，git diff --check 和 git diff --cached --check 无输出。早期 Gradle 客户端数次退出 143，最终采用 serial.sh 中的离线参数，勿直接跑整个脚本，后段有自动装机。
- 19 页和五组属性图复核、魅族 APK 及实测见 docs/BUILDING.md 新段。魅族先导入的各独立脚本均已撤销。最后布局测试从多选恢复后测完抽屉，打开试跑菜单时 UiAutomation 一度 no Studio labels。已撤销最后一次布局导入，原画布已恢复。冷启后确认原画布和原连接。检测包已卸载。
- 魅族 Studio 连接页实时核实 CPH2581、Android 17、无障碍已就绪。独立只读副本先确认屏幕亮但不在京东金融。独立限时副本只保留包名、安全、入口和唯一匹配，去掉浏览及任务列表，普通、标记和跟踪均通过 Rhino Parser。首次限制导航标签未进京豆页。只读核实原生产入口 ID 唯一且可点击后，按原入口进入京豆页，日志有 ENTRY、BEANPAGE 和 DUPLICATE，无 CLICKED。Studio 历史失败。检测器把 OFFER 截成 OFF，不能解读为熄屏。追加只读脚本 counts.py 的 countflags=10001010100000，页面存在单个同名文本，启用、可见，可点击匹配数零，直接父节点也不可点击。没有已领、无可领或到账证据，未点击领取。没有运行用户工程，没有执行登录、支付或任务。临时文件不要提交。

## 4. 未完成事项与下一步第一条指令

1. 先运行 `git status --short && git diff --check`，阅读 docs/BUILDING.md 的一加复测记录。两台设备都已恢复，不要再做撤销。除非有新改动，不重复做已经通过的测试。
2. 在可见桌面打开 `/tmp/studio-check.RaKhnw8z/review.html`，按原尺寸逐页目视复核，尤其是宽窄明暗属性图、代码页和阶段标签。若临时文件已被清理，按 docs/BUILDING.md 的 A6STUDIO_SCREENSHOT 示例重出图。发现实际问题后再改代码，改后重跑门禁。
3. 首次授权与首次配对、真实模型发送未验证。不要重置现有手机环境。京豆仍无领取或到账证据，不得自行扩大操作。未经用户要求不要提交、推送或发布。

## 5. 关键约束与已排雷结论

遵守 AGENTS.md，固定当前模型，不手动压缩。不读出令牌、私有画面、地址、用户脚本。只用新建测试工程，不清数据、不重置权限、不改配对。遇 400/429 立即停止。离线顺序构建，取消 A6_MCP_TOKEN A6_USB_LIVE A6_MCP_URL 环境变量，使用 --offline --console=plain --no-parallel --max-workers=2 --no-daemon -Pkotlin.compiler.execution.strategy=in-process，本轮限制 JVM 处理器数 2 和堆 2650m。手机脚本只有真机执行，Rhino 只做语法解析。原生产脚本和临时副本不能进公开仓库。未经明确要求不提交或发版。
