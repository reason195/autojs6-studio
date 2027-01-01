# AutoJs6 Studio 工作交接

## 1. 当前总目标与验收标准

在 1.3.1 改善分步引导。五项标题在窄栏和大字号下换行且不丢字，点击区等高，选中状态可供辅助功能识别，正文仍可达。代码修复、JVM 回归、离屏排版检查和构建均已完成。剩余工作为受限审计之外的核验、目视和指定一加真机复核。

## 2. 已完成改动清单

基线为 master 的 `639d5a0`，前一批已提交的 17 项不重复处理。下列六个文件是工作区在途改动，未提交、未推送、未发布。

- `shared/src/commonMain/kotlin/com/autojs6/studio/ui/panes/StepGuidePane.kt` 的 `StepStageNav` 复用原回调，`StepStageChoices` 移除固定行数和末尾省略，保留 `selectableGroup`、`Role.Tab` 与选中态。新增 `StageChoiceRow` 用实际整数列宽测量五项的最大固有高度，按同一宽高放置，剩余像素留在两侧。两种布局的标题使用整列可用宽度。
- `shared/src/jvmTest/kotlin/com/autojs6/studio/WorkspaceContinuityTest.kt` 的 `stageLabelsWrapAtLargeFontAndEveryTabUsesTheFullRowHeight` 覆盖紧凑与普通布局、正常及放大字号和点击区下缘。普通布局新增 265 与 268 像素在两倍字号下行高一致的断言。
- `README.md` 和 `docs/release-notes.md` 的 v1.3.1 说明沿用前序修改。`docs/BUILDING.md` 已按实测更新分步引导验证情况，`HANDOFF.md` 记录本次续接。

## 3. 已运行验证与真实结果

- 初始行高回归通过后，临时 Compose 排版检查仍发现 360 × 736、1.5 倍字号第一项需要 64 像素，分配到 46 像素。仅让文字填满宽度仍有 20 次溢出。改用一致的测量与摆放宽度后解决。
- 最终离线顺序运行 `./gradlew --offline --console=plain --no-parallel --max-workers=2 :shared:jvmTest` 及相同参数的 `:androidApp:assembleDebug :desktop:compileKotlinJvm` 均成功。100 个测试类，635 项通过，无失败、错误或跳过。JDK 21，使用 --no-daemon、Kotlin 进程内编译、2 个处理器、2650m 堆。未安装到手机。
- `git diff --check` 和 `git diff --cached --check` 通过。禁读名单不全，未在全仓运行审计。隔离副本执行 `python3 tools/audit.py --json` 时因缺少依赖，补入许可及备份 XML 后仍有 1 项 license 和 3 项 backup-exclusion 报错。单独对两个变更的 Kotlin 文件调用 6 项代码检查，零发现。不能外推为全仓通过。
- `:desktop:run` 禁止网络、隔离用户目录，生成宽屏、窄屏、深色与 360 像素宽四张离屏图。尺寸、非空白、主题差异通过，OCR 未完整识别全部标题。独立 Compose 场景检查三档字号和两种布局，15 组 90 帧中 450 次标题排版零溢出、零省略，切换 1 → 2 → 3 → 4 → 5 → 1 后每帧仅一个选中项，五项等高。360 × 736 的 18 帧均有正文及滚动语义。未实测滚到底或读屏朗读。无可见桌面，ADB 未匹配指定一加，未操作任何手机。
- 本机临时目录 `/tmp/studio-stage.kjbwMZoy/` 中的 `review.html` 内嵌本轮四张桌面图与六张整页字号对照图。`latest-metrics` 为最终临时检查统计。临时目录会失效，不要提交。

## 4. 未完成事项与下一步第一条指令

1. 先执行 `git status --short && git diff --check`，核对六个在途文件。有可见桌面时打开上节 `review.html` 核对各标题末尾、选中态及正文。已有门禁和离屏检查无需无故重跑。
2. 禁读名单未补齐前维持现有范围。收到完整名单后才可扩大隔离审计范围。只有明确解除相应限制后才能运行会读取受限源码的全仓审计。
3. 只在指定一加 .6 可用时，使用独立无网络测试包及内存练习工程复核五阶段标题、触控与朗读、设备页更新入口、窄屏确认和取消、帮助标签横向滚动、模板按钮滚动与可达性。不点生成。360dp 单栏无跨栏拖放入口。仅在积木库可见时复核整页拖放和松手前落点消失。将实际结果写入 `docs/BUILDING.md`。

## 5. 关键约束与已排雷结论

- 沿用 AGENTS.md 和前序限制，只做 1.3.x。禁 /compact、ping、Say OK，遇 400/429 立即停手回报，不连试、不杀无关进程、不向报错会话发消息。Gradle 离线顺序，取消 A6_MCP_TOKEN、A6_USB_LIVE、A6_MCP_URL 环境变量。
- 禁止全仓扫描。此前禁读禁 grep 的 11 个源码和 15 个测试文件名单未完整移交，明确排除 StudioStateBridgeConfig.kt、StudioStateConfigPersistence.kt。仅处理上列允许文件。命令只输出文件名、行号与统计计数，失败只看用例名。不读本地凭据，不输出地址、隐私画面或用户脚本。
- 不真实启动任务，不碰配对、首次授权、真实模型发送或用户工程，不清应用数据。仅可移除本轮创建且核对过的临时包。没有新指令不提交、推送、发版。桌面截图不能证明真机操作或实际朗读。
