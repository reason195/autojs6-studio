# AutoJs6 Studio 1.3.1 交接记录（2026-12-29）

## 1. 当前总目标与验收标准

用户最新指令为 **A、B、C 全选，审查并修复项目 UI，同时运行测试脚本在京东金融 App 真实领取京豆，检验生产脚本是否可用**。用户已对这两项明确授权，无需再次询问 UI 方案或领豆授权。先前「本轮不改产品 UI」和「未授权真实领豆」已被最新指令更新。版本保持 1.3.x，当前 1.3.1。

验收要求为完成下方 A/B/C 和逐页问题复核，验证修复后的布局、插入与运行流程，另用独立测试工程在指定真机上实际领取免费的京豆，用同一账户的领取成功提示、领取记录或前后豆数差分核实到账。只报告确实观察到的结果，区分已到账、已领过、无可领、未验证和运行异常。离线样例与脚本返回成功均不能代替到账证据。

**交接状态**　上一任务完成的是审查、离线异常页与双机复测。收到新指令时已达会话交接点，本次仅更新本文件，尚未实施 A/B/C，尚未启动真实领取。主机自身连接已恢复可用，人工目视、首次通知授权和首次配对流程未验证。

## 2. 已完成改动清单

- 基线为 `master`、本地跟踪引用 `origin/master` 同为 `8f239f0`，未联网刷新。`gradle.properties` 中 `a6studio.version=1.3.1`。开始时已有 ` M docs/BUILDING.md` 和 `?? HANDOFF.md`。本轮只更新这两份文档，未改产品、构建配置或测试源码，未暂存、提交、推送或发布。
- `docs/BUILDING.md` 保留上轮记录。在「已验证与未验证」增加「v1.3.1 追加复测」，记录异常页计数和运行历史、系统栏点按坐标、双机读取、恢复清理、构建结果。更新人工目视和首次通知授权的验证条件。
- `HANDOFF.md` 记录逐页审查、范围选项、执行证据和后续步骤。下列方案均未实施。
- 上轮交付目录 `/tmp/studio-review.nXL84QXj/` 原样保留。已读 `review.md`、`build.py`、`test.py`、`finish.py`、`sample/Demo.java`、`probe/UiSample.java`、`Validate.java`。原 `studio-review.zip` 内的 19 张 360×820 图与目录中的图一致。原报告中「异常分支未执行」描述的是上轮，最新结果以本文第 3 节为准。原交付中还有 `beans.a6proj.json` 和 `beans.js`，不要放入公开仓库。
- 本轮在单独临时目录复建测试材料。样例页 `Demo.dump` 增加模式回读，检测器 `UiSample` 只返回预设标签、状态及边界。重新生成的工程与原交付 JSON 逐字节一致。魅族导入的新副本只换了工程名和创建时间，主程序与模块内容未变。一加只导入另一份单积木布局工程。临时包均已卸载。

### 代码核对与已选方案（A、B、C 全部实施）

以下路径相对 `shared/src/commonMain/kotlin/com/autojs6/studio/ui/`。

- `canvas/CanvasPanel.kt` 的 `CanvasPanel`、`BlockCard`、`DropLine` 在主程序、模块及展开的分支中按位置显示插入入口。拖拽时另画落点线。`canvas/InsertionButton.kt` 的 `InsertionButton` 在多选或面板拖拽时隐藏。标准、舒适密度下，同一容器的 n 块有 n+1 个位置，Android 每个入口布局高 44dp，10 块合计 484dp，未计间距。紧凑密度只隐藏非空容器的首位加号。空画布另有「添加积木」。
- `StudioStateInsert.kt` 的 `openInsert` 记录工程、作用域、父容器、分支和序号。`openInsertAfter` 使用所选块序号加一。`insertHere` 校验上下文，插入后序号后移以支持连续添加。现有「＋ 下一步」只能后插，不能直接替代首位入口。
- `Workspace.kt` 的 `InspectorShortcut` 提供「编辑属性 / AI 副驾 / ＋ 下一步」，副驾内容区最高 240dp。`AiInlineCopilotBar.kt` 的 `AiInlineCopilotBar` 空闲时将标题和 `InlineActionButtons` 放进同一 `FlowRow`，活跃时四个按钮直接依次放进 `Column`。上轮魅族实测空闲态标题与「解释」「改写」同排，其余两个换行。活跃态的审批按钮可能需要滚动才能找到，此项来自结构审查，未请求模型。
- `panes/RunButton.kt` 的 `MobileRunBar` 优先显示非空闲运行状态，型号会被覆盖。`panes/DevicePane.kt` 的 `buildDeviceConnectSummary` 以设备信息生成型号、系统与无障碍状态。`StudioStateReview.kt` 的 `checkReadiness` 逐台只读，不切换目标。`StudioStateAi.kt` 的 `openIncoming`、`importFromOutside` 在导入前备份非空画布。`StudioStateRun.kt` 的运行结果分支将真机返回的异常写入失败历史。
- 基线已有 `Workspace.kt` 的 `isWideWorkspace`、`openInspector`、`InspectorSheet` 与 `StudioApp.kt` 的 900dp 分界。窄屏使用 `ModalBottomSheet`，宽屏使用右栏。`StudioStateScreen.kt` 的 `confirmScreenAction` 核对唯一匹配，`ScreenEditor.kt` 的试跑入口调用 `runBlockOnly`。桌面截图入口为 `desktop/src/jvmMain/kotlin/com/autojs6/studio/desktop/Main.kt` 的 `runScreenshot`。已有回归位于 `shared/src/jvmTest/kotlin/com/autojs6/studio/WorkspaceContinuityTest.kt`。

| 可选范围 | 用户可见变化 | 取舍及验收重点 |
| --- | --- | --- |
| A 仅副驾排版 | 标题单行，手机四个操作排成等宽两列，宽度足够时同排。「补护栏」附等待和重试说明。空闲、生成、待确认和预览复用同一布局。 | 插入方式不变。预览内容可滚动，确认、取消、应用和放弃保持可达。切换积木后保留错位提示和禁用条件。 |
| B 在 A 基础上精简手机画布 | 非空容器只在选中后显示「前插 / 后插」，空画布、空分支和空模块有明确添加入口。桌面仍保留逐位置加号。 | 长画布省空间，中间插入需先选块。验证首位、中间、末尾、嵌套分支、模块、连续插入、撤销、多选、拖拽落点及工程切换保护。 |
| C 单独处理操作风险，建议优先 | 让分步搭建首排、半展开抽屉按钮避开系统栏，画布把设备型号和运行状态分开显示，试跑提前。 | 可独立于 A、B。360dp 上复测边界内外、手势、返回和长型号，确认运行前后都能核对目标。其余页面另选范围。 |

### 19 页初审与可选改进

依据为上轮离屏练习数据或空状态、中文 OCR、源码及已注明的真机实测。以下改进纳入审查修复范围，尚无人工目视结论。

| 页面与图名 | 观察和可选改进 |
| --- | --- |
| 画布 `practice` | 逐位置加号占高度，试跑初始仅部分可见。按 B 精简入口或按 C 调整操作顺序。 |
| 代码 `code` | 保留复制入口，复核长行横滑时行号与代码的对齐。 |
| 运行 `run` | 未连接引导占用日志空间。压缩提示，运行结果与设备名分开显示。 |
| 诊断 `diag` | 健康、通过、暂无问题重复。保留一条结论和复查入口。 |
| 真机 `device` | 优先展示当前目标和连接，其他服务折叠。悬浮面板遮住开关时保留明显关闭入口。 |
| AI 与抓包 `ai` | 输入和主操作前置，详细配置折叠，保留模型目标与外发提醒。 |
| 画面 `screen` | 连接空态清楚。窄屏选中候选后保持「仅验证」「替换」可见，区分试跑。 |
| 属性 `properties` | 分开参数、推荐和运行检查，给半展开抽屉留出手势区。 |
| 帮助 `help` | 按连接、搭建、运行组织首屏入口，长说明下沉。 |
| 分步搭建 `step` | 顶部阶段按钮避开状态栏，复核长标题和字体放大。 |
| 快速开始 `guide` | 连接和离线练习入口同屏，完整步骤后置。 |
| 官方示例 `templates` | 搜索与示例优先，分清导入、预览和运行。 |
| 项目库 `library` | 区分当前项目、切换与复制，保留删除确认。 |
| 选择器体检 `audit` | 没有可体检项时只显示一次说明。 |
| 录制 `recorder` | 未录制时突出开始，生成与导出放在已有记录的状态。 |
| 功能搜索 `commands` | 按功能和项目分组，减少重复前缀。 |
| 流程图 `flow` | 空状态提供返回画布添加积木的入口。 |
| 场景模板 `starters` | 分组展示练习与常用模板，保留导入前备份提示。 |
| 运行前检查 `review` | 结果置顶，变量、多设备和定时分区可折叠，减少长页查找。 |

## 3. 已运行验证与真实结果

- 开始时运行 `git status --short` 和 `git diff --check`，只有上述两份在途文档，无空白错误。离线顺序执行以下命令。JVM 100 份 XML 共 617 项，失败、错误、跳过均为 0。Android 55 个任务和桌面 5 个任务均为 `UP-TO-DATE`。已安装 APK 与本次构建 APK 的 SHA-256 一致，两台均为 debug 1.3.1（10301），本轮无需覆盖安装 Studio。

```bash
(unset A6_MCP_TOKEN A6_USB_LIVE A6_MCP_URL
 ./gradlew --offline --console=plain --no-parallel --max-workers=2 :shared:jvmTest --rerun)
./gradlew --offline --console=plain --no-parallel --max-workers=2 :androidApp:assembleDebug
./gradlew --offline --console=plain --no-parallel --max-workers=2 :desktop:compileKotlinJvm
python3 tools/audit.py
git diff --check
git diff --cached --check
```

- 使用临时副本执行 `python3 build.py`、`javac -proc:none -cp "$(cat cp)" Validate.java` 和 `java -cp ".:$(cat cp)" Validate beans.a6proj.json`，再验证两份新工程。复建工程 126 个积木、7 个模块、无 rawJs，0 错误 0 警告。普通、标记、跟踪三种输出均通过 Rhino Parser。单积木布局工程仅有 `WARN UI 操作前没有 auto.waitFor()`，未运行它。
- 重建并验签测试包，安装前确认不存在。每次确认样例模式、焦点与零计数，从魅族「真机 → 连接」核对 CPH2581、Android 17、无障碍已就绪，再回画布核对新副本名称、主程序、`allowLive=false` 和唯一运行按钮。三次底栏均不显示型号。均读回启动标记和对应结束日志，样例保持前台。

| 场景 | 最终阶段 / 操作 / 误点 | 末尾日志与判定 |
| --- | --- | --- |
| `risk` | 0 / 0 / 0 | `JDBEAN_GUARD 需要人工处理，停止`，未点入口。 |
| `duplicate` | 1 / 1 / 0 | `JDBEAN_GUARD 找不到唯一可点击的目标`，仅进入，两个同名领取按钮均未触发。 |
| `empty` | 0 / 0 / 0 | `JDBEAN_GUARD 未识别京豆页，不猜测坐标`，无操作。 |

- 三次行为均符合预期，运行历史均为「失败」，报 `ScriptInterruptedException`。护栏记日志后执行 `exitScript`，生成 `exit()`。长日志可混有上轮完成标记，判定看本次末尾与计数。未将主动退出归类为产品成功，未修改工程退出逻辑。上轮正常样例为阶段 12、操作 12、误点 0，运行历史成功，本轮只补测异常页。
- 一加强停冷启。360dp 主机抽屉按钮触控区 y=2953–3145，手势区始于 3104。固定 x=320，y=3106、3124、3142 和文字内 3050 均进入检查页。分步搭建第二阶段触控区 y=153–329，状态栏下缘 160。固定 x=455，从第一阶段点 y=154、156、159 均未切换，点 164、248 均成功切换并已切回。仅验证 ADB 点按，未验证真实手势冲突。
- 主机「检查所选设备（2）」本次同时读回 CPH2581、Android 17、1440×3168 和 meizu 17 Pro、Android 13、1080×2340。两项均无障碍已就绪、静态检查未发现错误。未出现上轮的等待配对提示，未修改配对或切换目标。未验证新配对弹窗。
- 两机各撤销一次导入，冷启均报告 `COLD`，可见画布控件及位置和原连接均与测试前一致。主机指向魅族，魅族指向主机。确认本轮测试包 `local.studio.beantest` 和 `local.studio.layouttest` 均已卸载，两机 Studio 服务数均为 0。未清空数据、重置权限或运行用户原脚本。保留应用生成的备份和测试历史。
- 上轮已验证双机抽屉返回和完成、主机对准对照机唯一匹配后仅替换定位、单独试跑等待文字积木成功且测试按钮计数始终为零。原已授权条件下，悬浮条打开约 11 秒后两机各有一条系统通知记录，点面板「✕」后服务和通知清零。具体经过保留在 `docs/BUILDING.md`。
- 本轮核对 `/tmp/a6check131/review.html` 中五图及各自最后三帧，均与原图逐字节一致。没有可见桌面，**人工目视未验证**。SDK 无 Emulator、系统镜像和 AVD，双机当前用户通知权限测试前后均为已授予，**首次请求、允许、拒绝未验证**。

## 4. 未完成事项与下一步第一条指令

1. 执行 `git status --short && git diff --check`，读完本文件、`docs/BUILDING.md` 中的追加复测及第 2 节关键文件。**直接实施 C、A、B 并逐页复核**，不再等待方案选择。先处理 `panes/StepGuidePane.kt` 的 `StepGuideHeader` / `StepStageNav`、`Workspace.kt` 的 `InspectorSheet`、`panes/RunButton.kt` 的 `MobileRunBar` 和窄屏试跑，再统一副驾布局、精简插入入口。逐页区分已复现问题与建议，按仓库约定补回归、README 和对应 1.3.x 版本说明。
2. **独立推进真实领豆**。阅读 `/tmp/studio-review.nXL84QXj/build.py`、`beans.a6proj.json` 和 `beans.js`，核对实际生成逻辑和真机前台。以魅族 Studio 为控制端，从「真机 → 连接」核对 CPH2581，回画布核对新建专用测试副本。已有工程的真实分支还包含浏览、任务列表等动作，先把本次运行范围限定为京东金融官方 App 内免费领豆，复用生产入口和唯一匹配逻辑，保留包名、风控、支付、重复目标等停止条件。公开及原始工程保持 `allowLive=false`，只对本次独立副本启用真实领取。使用 Studio 真机运行脚本，核实领取前后状态和实际到账，不运行用户原脚本，不代办登录、验证、付费、购买、签约或其他账户操作，不记下任何私人画面、账户信息或凭据。若没有可领京豆或触发安全验证，记录实际状态，不能宣称领取成功。完成后恢复画布、原连接并清理本轮临时包。
3. 按第 3 节离线顺序运行回归、构建和仓库自检，按 `docs/BUILDING.md` 生成宽窄屏和深色截图，在 360dp 真机复测两处系统栏边界、前后插入、审批操作可达性及设备名常驻。同步更新验证记录。无可见桌面和干净模拟器时继续标明人工目视与首次通知授权未验证。已有连接可用，不为制造弹窗解除配对。

## 5. 关键约束与已排雷结论

- 遵守 `AGENTS.md`。锁定 1.3.x，当前 1.3.1。固定当前模型，不切换、不压缩、不做测活。Gradle 离线顺序执行，显式传 `--offline --console=plain --no-parallel --max-workers=2`。遇 400/429 立即停手回报，不连续重试或杀无关进程。未获明确指令不提交、推送或发布。
- 不读本地凭据，不记录真实地址、令牌、私人画面或用户脚本。不清空数据、不重置权限。只用新建独立测试工程。用户已单独授权在京东金融真实领取京豆，授权限于本次免费领豆测试，默认仍为 `allowLive=false`。Rhino 只做解析。
- 旧 `test.py` 写死传输编号且运行前依赖底栏型号，不能直接复用。先验设备型号，再核对连接页实时设备摘要和画布身份；识别不到即停。旧 `finish.py` 的两次撤销只适用于上轮两次导入。本轮每机只导入一次，各撤销一次。撤销栈在内存中，恢复前不要重启 Studio。
- UiAutomation 保留无障碍服务，仅输出预设标签和边界。先核对包不存在，测试后只卸载本轮安装的临时包。已有备份和历史保留。仓库自检 `python3 tools/audit.py` 为 0 error / 0 warn / 0 info，暂存区为空。
