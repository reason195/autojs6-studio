# 给自动化代理（agent）的约定

这个仓库经常由多个 agent 同时修改。本文件是硬性约定的单一出处：违反其中任何一条，
要么 CI 会红，要么会把真实用户的手机或数据搞坏。先读完再动手。

- 用户文档：[README.md](README.md)；构建 / 真机联调 / CI / 发版：[docs/BUILDING.md](docs/BUILDING.md)
- 每个版本改了什么：[docs/release-notes.md](docs/release-notes.md)；安全边界与凭据存放：[SECURITY.md](SECURITY.md)

## 不能破的约束

1. **仓库是公开的。** 真实内网 IP、MCP 令牌、模型 API Key 一律不进代码、文档、提交、截图和日志输出。
   `mcp.txt`、`tokens.presets.local.json` 已在 `.gitignore` 里；不要把它们的内容读出来再贴到任何地方，
   测试里要凭据就用假的。
2. **Rhino 只用于解析，不执行。** 导入 `.js`（`JsAstImporter`）和静态体检（`ScriptLint`）都用 Parser，
   生产代码里没有 `Context.enter`、互操作或模拟器，也不要加回来——脚本一律在真机上跑。
   版本是 1.9.2：不支持 `class`、`async/await`、`for (const x of …)`（要用 `let`）。每个积木生成的代码都要能被它解析
   （`GeneratedSyntaxTest` 守着）。
3. Android `minSdk` 是 26（Rhino 1.9.2 依赖 `MethodHandle.invoke`），不要往下调。
4. **界面状态用 Compose `mutableStateOf`，不要用 StateFlow。** UI 直接读 StateFlow 的值不会触发重组，
   以前表现为「模块那一排按钮点了没反应」。`StudioState` 的新字段放 `StudioState.kt`，
   逻辑写成同包的扩展函数放到独立文件（`StudioStateXxx.kt`）。
5. **版本号只有一个来源**：`gradle.properties` 的 `a6studio.version`。桌面的 `packageVersion`、
   Android 的 `versionName` / `versionCode`、jar 的 manifest 都从它来，不要在别处再写一份。
6. `desktop` 的 `nativeDistributions.description` 必须是**纯 ASCII**（WiX 遇到中文只会报 `exit 311`，没有任何细节）；
   `copyright` 必须和 `LICENSE` 一致。
7. 不要在 `jvmArgs` 里重复声明 `skiko.library.path` / `resources.dir` / `swing.globals`——Compose 插件已经写进打包出的 `.cfg`。
8. 新增任何存放凭据的文件，必须同时加进 Android 的 `backup_rules.xml` 和 `data_extraction_rules.xml`
   （`tools/audit.py` 的 `backup-exclusion` 规则会查）。
9. 不要用「清空应用数据」的方式去看首次启动界面（`adb shell pm clear` 等）——那会删掉用户手机上的项目和令牌。
   需要干净环境就用模拟器。

## 提交前必须跑

```bash
./gradlew :shared:jvmTest                      # 全量单测
python tools/audit.py                           # 仓库自检，0 error 才算过
./gradlew :androidApp:assembleDebug :desktop:compileKotlinJvm
```

- **行数棘轮**：`tools/audit.py` 的 `FILE_SIZE_BUDGETS` 给若干大文件记着上限，**只准变小**。要加代码时优先把新逻辑放进新文件；
  确实要加行，就把上限同步成新行数并在旁边写清原因——这一步就是「我确认过它又变长了」的签字。
- 函数体里不要现编 `Regex`（提成 `private val`）；颜色用 `Palette`，不要写死；不要留 TODO / FIXME 占位。
- 测试按**主题**命名并放进对应主题的测试文件；不要再新建「第 N 轮修复」这种按轮次命名的测试文件。
- 用脚本批量改文件时，先断言锚点再改，改完 `git diff` 看一眼；尤其是构建脚本和 CI 这类配置文件。

## 验证口径：不要凭代码推断就下结论

- **界面改动**：桌面端用离屏截图（`A6STUDIO_SCREENSHOT`，用法见 BUILDING.md）至少出宽屏 1280×860 和窄屏 760×900
  两张图逐项核对；深色主题也要看一眼。
- **Android 改动**：360dp 宽度、edge-to-edge、返回键、权限弹窗这类问题只有真机才暴露，必须装机确认。
- **打包产物**：发布的判据是真的安装 → 真的启动 → 界面渲染出内容；进程存在不算通过。
- 判断 UI 问题前先强杀重启应用再截图，一张截图不能当结论。
- 做不到的验证就如实写「未验证」（写进 `docs/BUILDING.md` 的验证情况一节），不要写成已验证。

## 多个 agent 同时改这个仓库时

- 动手前先看 `git status`，确认哪些在途改动不是自己的；提交前逐文件确认归属，不是自己这轮的改动不要一起 `git add`。
- 不要 `git stash` 别人的在途文件；需要干净工作区时用 `git worktree`。

## 文档放哪

- `README.md` 只放用户需要的内容（安装、连接、界面、排障、安全摘要）。
- 构建、CI、发版、真机联调、踩过的坑放 `docs/BUILDING.md`；已移除功能的存档放 `docs/历史说明.md`。
- 改了行为就同步改 README，并在 `docs/release-notes.md` 顶部加上对应版本的小节（标题格式 `## v<版本号>`，
  发版脚本靠它切分）。
