# AutoJs6 Studio（原生版）

可视化、模块化编写 AutoJs6 脚本的工作台。**一套 Kotlin 代码，两个原生 App**：
Windows / macOS / Linux 桌面端用 Compose Desktop，Android 用 Jetpack Compose。
界面、积木库、代码生成、静态体检、MCP 真机桥接、拾取器、录制全部共享同一份 `shared` 模块。本工具**真机优先**：不内置模拟器，脚本一律在连接的 AutoJs6 真机上运行。

> 旧的纯前端版本（`index.html` + 浏览器 / Electron / PWA）完整保留在 [`legacy-web/`](legacy-web/)，
> 功能对等，可继续使用；本仓库根目录现在是原生工程。

## 构建与运行

需要 JDK 17+（开发用 21）、Android SDK（platform 35+）。

```bash
# 桌面端（Windows / macOS / Linux）
./gradlew :desktop:run

# 桌面可分发包（免安装目录）
./gradlew :desktop:createDistributable

# Windows 安装包（MSI，需管理员权限安装）
./gradlew :desktop:packageMsi
# 产物：desktop/build/compose/binaries/main/msi/AutoJs6 Studio-<版本>.msi
# 版本号只有一个来源：gradle.properties 的 a6studio.version（桌面 packageVersion 与
# Android versionName 都读它；Android versionCode 由它自动推导（major*10000+minor*100+patch），不必手改）
# 注意：nativeDistributions.description 必须是纯 ASCII —— jpackage 会把它写进 MSI
# 摘要信息，WiX 3.x 遇到中文只报一个 `light.exe ... exited with 311 code`（无更多信息）。

# Android APK
./gradlew :androidApp:assembleDebug
# 产物：androidApp/build/outputs/apk/debug/androidApp-debug.apk
# debug 与 release 使用同一 applicationId（com.autojs6.studio），不区分、共享同一份私有数据。

# 核心逻辑单测（约 460 项）
./gradlew :shared:jvmTest

# 仓库自检（不需要 JDK：颜色写死、单文件超预算、注释占位符、文档漂移、函数体里现编正则）
python3 tools/audit.py
```

其中 `LegacyParityTest` 会把 Kotlin 代码生成器的输出与旧 Web 生成器逐行对比。先生成夹具
（`legacy-web/js/codegen.js` 原样运行）：

```bash
node tools/legacy-gen.mjs     # 写出 build/crosscheck/legacy*.js
./gradlew :shared:jvmTest
```

没有夹具时该用例会打印 `SKIP` 并直接返回，其余用例照常执行。

**在 ARM Linux / 手机（proot Ubuntu）上构建**：Google 不发 arm64 的 `aapt2`，`sdkmanager`
装下来的那个一执行就是 `Exec format error`，而 Ubuntu 自带的 `aapt2 2.19` 又读不了 API 35 的
`android.jar`。可行做法是用 Termux 的 aapt2（2.20+）配 Termux 运行时库，套一层只给它设
`LD_LIBRARY_PATH` 的包装脚本，再 `-Pandroid.aapt2FromMavenOverride=<wrapper>` 交给 AGP；
完整步骤与踩坑记录见 [审查与优化-2026-12-10.md](docs/审查与优化-2026-12-10.md) 第 5.2 节。
另外 `/sdcard`（FUSE）不支持可执行位，用 `sh gradlew`，并把仓库拷到 `/root` 之类真实文件系统上编译。

真机链路（握手 / device_info / ui_dump / script_run / console_tail）只能在本机跑：GitHub 的
runner 在局域网外，连不到 `192.168.x.x`，令牌也不该进仓库。把 AutoJs6 插件页导出的 MCP 配置
存成仓库根目录的 `mcp.txt`（支持多段 JSON，已在 `.gitignore` 里），然后：

```bash
python tools/live-check.py                 # 默认读 ./mcp.txt
python tools/live-check.py --config ~/mcp.json
```

脚本会逐台设置 `A6_MCP_URL` / `A6_MCP_TOKEN` 跑 `LiveMcpTest`，打印每台的 ping 延迟、设备型号、
`ui_dump` 与 `script_run` 结果，令牌在输出里打码。`shared/build.gradle.kts` 把这两个变量声明成了
测试任务的输入，换设备不会再用上一次的缓存结果。

2026-11-22 实测：一加 CPH2581（Android 16 / API 36）ping 341–455ms，魅族 17 Pro（Android 13 /
API 33）ping 455–771ms，两台 `script_run` 都是 `finished` 且控制台回读到标记。

想让它也跑在 CI 里，需要一台和手机同网段的自托管 runner（托管 runner 出不去局域网）：

1. 在一台常开的机器上装 self-hosted runner，打上标签 `a6studio-lan`
2. 把 `mcp.txt` 的内容存成仓库 secret `A6_MCP_CONFIG`
3. 把仓库变量 `LIVE_DEVICES` 设为 `true`（不设就跳过该 job，避免任务在队列里干等）

然后手动触发 workflow（Actions → build → Run workflow）。`live-devices` job 会写临时 `mcp.txt`、
跑 `tools/live-check.py`、结束时删掉它；令牌只在 secret 与 runner 的临时工作目录里出现。

CI（`.github/workflows/ci.yml`）在 Windows runner 上跑同一套命令：单测 → Android APK →
MSI → 免安装包，产物以 `windows-x64` 附件上传；jpackage 失败时会把 `desktop/build/compose/logs`
一并存下来（它只会报一个 `exit 311`，日志才是线索）。

同一份 workflow 还有两个 job：`linux` 跑单测 + 桌面可分发目录，并顺带跑
`:androidApp:lintDebug`（只有 error 级别挡构建，报告在失败时作为 `android-lint-report` 附件上传）；
`android-instrumented` 在 API 30 / 35 两个模拟器上并行跑 `androidTest` —— 悬浮条服务的启动/停止、
运行中撤销悬浮窗权限、`addView` 失败收口这三条真机上难以稳定复现，只能靠它（失败时上传
`androidTest-reports-<api>`）。跑测试的脚本是 `tools/ci-androidtest.sh`，接了模拟器/真机就能本地跑：
它会在 Gradle 成功但「0 个用例」时判失败（避免用例被跳过却显示绿的假绿），并兼容 dash
（`android-emulator-runner` 的 `script` 是逐行交给 `/usr/bin/sh` 的，`rc=$?` 跨行拿不到）。

**发版就一个动作**：把 `gradle.properties` 的版本号改好、在 `docs/release-notes.md` 里加一节
`## v<版本>`、提交后推 tag（`git tag v1.0.1 && git push origin v1.0.1`）。CI 会构建三件产物、
算 SHA-256、创建或更新同名 Release，并把该版本小节的说明写进正文——发布说明里的哈希永远等于
上传的文件。本地复现同一套产物：

```bash
./gradlew :shared:jvmTest :androidApp:assembleDebug :desktop:packageMsi :desktop:createDistributable
python tools/make-zip.py --out build/release/AutoJs6Studio-<版本>-windows-x64.zip
python tools/release-notes.py <版本> --dist build/release   # 打印 Release 正文（含哈希）
```

免安装 zip 必须用 `tools/make-zip.py` 打：`Compress-Archive` 会把条目分隔符写成反斜杠，
在 Linux/macOS 上解压得到的是一个名字带 `\` 的文件，而不是目录树。

Android 首次构建需要在仓库根目录放 `local.properties` 指向 SDK：

```properties
sdk.dir=C\:\\Users\\<你>\\AppData\\Local\\Android\\Sdk
```

桌面端布局预览/回归截图（无需人工看屏幕）：

```bash
A6STUDIO_SCREENSHOT=/tmp/shot.png ./gradlew :desktop:run
# 可加 A6STUDIO_SCREENSHOT_PANE=run|test|diag|device|help
#   与 A6STUDIO_SCREENSHOT_ACTION=run|tests|audit|recorder
# 窄屏（手机）布局：A6STUDIO_WIDTH=760 A6STUDIO_HEIGHT=900
```

## 工程结构

```
shared/                      一套代码，两端复用
  src/commonMain/            平台无关：模型、积木目录、代码生成、诊断、桥接、拾取/体检/录制、Compose UI
    model/                   Project / Block / TreeOps / 示例项目 / 持久化接口
    catalog/                 60+ 积木定义 + AutoJs6 代码模板 + 代码生成器
    runtime/                 运行时类型 + RunEngine 接口 + 模拟设备状态机
    diagnose/                静态规则 + 运行日志回放
    bridge/                  MCP over HTTP 客户端（Ktor）
    picker/                  控件拾取：候选合成、唯一性校验、兜底表达式、区域下钻
    audit/                   选择器体检（逐条校验 + 可一键修好）
    recorder/                真机录制（设备侧监听脚本 + 事件转积木）
    ui/                      Compose UI：三栏布局、画布、七个页签、六个弹层
  src/jvmAndroidMain/        Rhino 引擎（桌面与 Android 共用）
  src/jvmMain/               桌面：项目存储 + 图片解码
  src/androidMain/           Android：项目存储 + 图片解码
desktop/                    Compose Desktop 壳（窗口 + AWT 文件对话框）
androidApp/                 Jetpack Compose 壳（SAF 文件读写 + 剪贴板）
legacy-web/                 旧 Web 版（HTML/CSS/JS + Electron 壳 + MCP 转发 + Mock）
```

关键点：**Rhino 只用于解析，不用于运行**——导入 `.js` 转积木（`JsAstImporter`）和脚本级静态体检（`ScriptLint`：语法错误、const 重赋值、不可达代码、无出口死循环、图片未 `recycle()`）都基于 Rhino Parser；脚本执行全部在真机上。注意版本差异：AutoJs6 6.8.0 用 Rhino `2.0.0-SNAPSHOT`，Maven Central 上
最新正式版是 `1.9.2`，因此本工程用的是 1.9.2 —— 它支持 `let`/`const`/箭头函数/模板字符串/
可选链/解构/`for…let of`，但**不支持** `class`、`async/await`、`for (const x of …)`。
`GeneratedSyntaxTest` 会逐个编译积木生成的代码，防止生成这些引擎不认的语法。

## 新手入口（简单模式已移除）

从 v1.0.8 起**不再有简单模式**：界面永远是完整版，代码/真机/全部积木/体检/录制都在，不再需要先"切换模式"。
新用户仍有一条清晰的入门路径：

- **首次启动停在「快速开始」整页**：一屏讲清三条路（从模板开始 / 真机引导生成 / 从空白自己拼），点一下就能开始。
  另有「重看 2 分钟指南」的 5 步向导，每步一屏，右上角可跳过。
- **模板库**：18 个现成脚本（5 个基础 + 13 个京东 aj6_kit 护栏模板），每个都标明「需要手机 / 可直接运行」。
- **点「运行」就在当前页看结果**：运行按钮在「运行」页右上角，脚本在真机执行，运行期间每 2.5 秒增量回读日志，
  日志行能「定位 →」到对应积木。
- **报错仍说人话**：诊断结果里既有技术原因，也有一句 `plainReason`（如「屏幕上看不到这个文字，可能已经变了」）。

---
## 界面

三栏：左侧积木库、中间画布、右侧七个页签（代码 / 运行 / 测试 / 诊断 / 真机 / 抓包 / 帮助）。
窄屏（手机）自动切换成「编辑（画布 + 积木）/ 面板 / 引导生成」三个视图。

**没有顶栏**。全局入口都在底栏：

- **窄屏**：`画布 / 工作台 / 真机 / 分步搭建`，最右是「⋯」；真机图标**左侧灯 = AutoJs6 连接状态、右侧灯 = ProxyPin 连接状态**
  （30 秒心跳探活，灰=未配置、蓝=连接中、绿=通、红=不通，互不影响）。
- **宽屏**：底栏变成状态条——可编辑的项目名、撤销/重做、两个连接灯、保存、「⋯」。
- **运行/停止**在「运行」页右上角，**撤销/重做**在画布顶部（宽屏在底栏）；F5 / Ctrl+Z 等快捷键不变。
模板库、新手引导、体检、录制、导入导出、新建等都在「⋯」里按「常用 / 真机与调试 / 模板与工程文件 / 偏好与帮助」分组。

1. **画布**：点积木追加到选中位置（选中容器就进容器，选中普通积木就插到它后面），
   卡片上的参数就地编辑，「面板 → 代码」实时刷新并高亮该积木生成的代码行（含子积木）。
   长按卡片左侧 `⠿` 上下拖动排序；上移/下移/复制/删除是卡片右侧常驻的 `↑ ↓ ⧉ ✕` 四个小按钮
   （曾收进 `⋯` 菜单、要连点两下，已改回常显）。
2. **积木库**：顶部搜索，下面 8 个「常用」积木一点即加，再往下是分类列表——分类默认收起，
   点一下才展开。
3. **运行**：通过 MCP 把生成的脚本发给已连接的 AutoJs6 真机执行，运行中实时增量回读日志。
   从手机拉取或推送过的脚本会记住路径，代码页顶栏「↑ 同步到 xxx.js」一键写回。
4. **测试**：每个用例是一段可执行断言，可用 `$setScreen` / `$state` / `$run` / `$log` / `assert`。
5. **诊断**：积木级静态规则（空定位、无 `auto.waitFor()`、无收工判定等）+ 脚本级 AST 静态线索（带代码行号，点代码行可反选积木）
   + 真机运行日志回放。
6. **拾取**：参数旁 `⌖` 连真机取控件，按 `id → id 正则 → text → desc → textContains` 合成候选，
   逐个 `ui_find` 验唯一并评分；可写 `by/value`、单表达式、或 `A.exists() ? A : B` 兜底链。
   截图视图按控件 bounds 叠热区，点空白取坐标，点两下取滑动起止点，拖拽框选区域下钻。
7. **体检（F8）**：把项目里所有 `by/value` 选择器逐个校验：唯一 / 命中多个 / 未找到（附
   `ui_explain_selector` 的首个失败条件）；命中多个时从命中节点反推候选并给一键修好。
8. **录制（F9）**：把监听脚本推到手机，在手机上操作，回 IDE「读取并生成」把点击/滑动/按键转成积木。
   也支持「导出脚本」离线录制 + 「导入文件」。
9. **多设备**：常用设备地址写进项目，下拉直接切换；令牌只存本机（默认记住在本机私有存储，可关闭「记住令牌」改为只留内存）。本机存储是明文 JSON，依赖应用私有目录与系统文件权限隔离；不要同步、分享或提交 `~/.a6studio/`。**源码与仓库里没有任何令牌**：想要开箱即用，把令牌写进本机 `~/.a6studio/tokens.presets.local.json`（格式见下），文件不会入库。

## 快捷键

`F5` 运行 · `Shift+F5` 停止 · `F6` 测试 · `F7` 诊断 · `F8` 体检 · `F9` 录制
`Ctrl+S` 保存 · `Ctrl+Z` 撤销 · `Ctrl+E` 导出 JS · `Esc` 关闭面板/取消选中
`Delete` 删除选中积木

## 积木覆盖的 AutoJs6 能力

| 类别 | 覆盖 |
| --- | --- |
| 流程 | 注释、`auto.waitFor()`、`console.show`、`log`、`toast`、`sleep`、变量、if/else、for、for…of、带保护的 while、try/catch、函数、调用、重试、`exit()` |
| 应用/设备 | `app.launchPackage` / `app.openUrl` / `app.kill`、`currentPackage`、`waitForPackage`、`device.keepScreenOn` / `device.vibrate`、剪贴板、`shell` |
| UI 无障碍 | `text/desc/id/className/textContains/textMatches` 定位、`findOne` / `exists` / `waitFor`、点击 / 长按 / 输入 / 读文本、滚动、`back` / `home`、坐标点击 |
| 手势 | `swipe`、列表上滑、左边缘右滑切回上个应用、`press` |
| 图像 / OCR | `images.requestScreenCapture`、`findImage`、`captureScreen`、`ocr.recognizeText`、截图保存 |
| 数据 | `files` 读写、`storages`、`http.get` / `http.postJson`、`threads.start` |
| 调试 | 断言、计时、控件摘要 |
| 实战模板 | 京东领券中心 8 步流程（进入 / 签到 / 开浮层 / 遍历任务 / 执行任务 / 跨 app / 关弹窗重读 / 收工判定） |

> 标注「⚠ 依赖插件」的能力（如 YOLO 检测）未内置积木，避免生成不存在的 API。

## 历史示例说明（已移除）

> 自 `dccae14` 起内置京东示例与模拟器均已删除，以下仅保留当时沉淀的真机实测规则供参考。

示例项目曾按 `https://www.dumate.cn/s/LTkRUX1b` 里三个 go.dshtui.com 分享会话（同一次
`jd_频道_领券中心.js` 调试的第 2/3/4 段）沉淀的实测规则搭成：

- 入口固定深链 `pro.m.jd.com/mall/active/VAjs3vpayA513UwxL5XC4eGBXqY/index.html`；
- 签到标志物是按钮从「天天领豆」变成「更多任务」，`id=coupon-left-entry` 文案会变，坐标不能缓存；
- 完成任务会弹无文字空弹窗，**必须先关弹窗再重读**，否则任务数读成 0 会误收工；
- 浮层首屏可能全是抽奖/券，0 任务要下滑扫描（最多 12 轮）后再判收工；
- 跨 app 任务跳到京东金融后立即手势右滑切回，在京东落地页等倒计时。


## 与 AutoJs6 6.8.0 的实测对齐

参考 AutoJs6 官方仓库（`SuperMonster003/AutoJs6`，v6.8.0）与旧版构建对话里记录的真机实测结论，
本次原生移植逐条核对并落实：

| 实测结论 | 本项目中的落点 |
| --- | --- |
| AutoJs6 用 Rhino `2.0.0-SNAPSHOT`（支持 class / async / optional chaining） | 桌面与 Android 共用同一 Rhino Parser 做导入与静态体检，但**实际依赖是 1.9.2，不支持 `class`/`async`，与真机 2.0.0 有差异**；`GeneratedSyntaxTest` 保证每个积木生成的代码都能被本引擎解析 |
| `for (const x of …)` 在 Rhino 1.9.x 里**解析失败**，`for (let x of …)` 正常 | `forOf` 积木改为生成 `let`；这就是新增语法守卫发现的真实缺陷 |
| 魅族触摸事件按 **1/100 像素**上报（`7606,30482` → `1080x2340` 屏） | 设备侧脚本先归一化再判点击/滑动，导入侧 `normalizeEvents` 再兜一次（两层保险） |
| `files_read` 的 `encoding` 只接受 `utf-8` / `base64`，`utf8`（无连字符）会报 `INVALID_ARGUMENTS` | 桥接固定传 `utf-8`，并把 `INVALID_ARGUMENTS` 翻译成可读提示 |
| 首次工具调用返回 `PAIRING_REQUIRED`（手机上 59 秒内点允许） | 桥接把该错误单独分类，界面提示「现在去手机上点允许，然后重连」 |
| `screen_capture` 限流 30 次/分钟 | 分类为 `RATE_LIMITED` 并带上 `retryAfterMs` |
| `ui_find` 返回的 selector 用 bounds 固定节点，**不适合写进脚本** | 只用它验「能否点到」；真正写回积木的选择器由我们按 `id → idMatches → text → desc → textContains` 自行合成并逐个验唯一 |
| 手机 MCP 端口在听但不应答（录制脚本占住主线程） | 超时错误给出「停止手机上脚本、重启 MCP Server」的具体指引 |
| AutoJs6 工作目录不存在导致 `HOST_ERROR` | 归为该错误码并提示在手机建「脚本」文件夹 |
| `ui_dump` 上限 400 节点 | 桥接层按 400 节点 / 32 层静默夹取，避免被判 `INVALID_ARGUMENTS`；要取更多请用区域下钻（`ui_find` + `boundsInside`，见拾取器） |

---
## 真机桥接（已实测连通）

**先在手机上做三件事**，否则一定连不上（这三条是实测踩出来的）：

1. AutoJs6 → **插件** → MCP Server 的开关必须是**打开**的（关着时端口可能还残留监听，连接会超时）。
2. 同页「**设置**」→ 打开「**允许局域网连接**」（默认关闭！关着时手机本地能应答、电脑连不上）。
3. 在同一个设置页复制「**令牌 / Token**」，粘贴到 Studio 真机页的令牌框。

地址可填：
- 真机直连：`http://<手机IP>:9637/mcp`（手机 IP 在设置页「当前局域网地址」里直接看得到）
- 本机中转：先跑 `legacy-web/bridge/mcp-bridge.mjs`（带 CORS 的透明转发），再填 `http://127.0.0.1:8765/mcp`

底层调用链为 `initialize` → `notifications/initialized` → `tools/call`，同时兼容普通 JSON 与 `text/event-stream`（SSE）响应；令牌走 `Authorization: Bearer`，默认记住在本机私有存储（可关闭「记住令牌」改为只留内存）。

预置令牌放在本机私有目录，绝不写进源码（公开仓库会永久泄露）：

```json
// ~/.a6studio/tokens.presets.local.json
{
  "http://192.168.1.6:9637/mcp":   "<AutoJs6 令牌>",
  "http://192.168.1.6:9127/mcp":   "<ProxyPin 令牌>"
}
```

桌面端写入带密钥的文件会使用 600 权限；Android 端位于应用私有目录。**如果旧版本的令牌曾经进过
仓库，请在手机上重新生成一次令牌**——git 历史删掉文件也照样看得到内容。

没有真机也能试拾取器：`node legacy-web/tests/mock-mcp.mjs` 可起一个假设备（内置 9 个节点，故意放两个同名「立即领取」用于验证「不唯一不允许直接填入」）。

### 实测记录（魅族 17 Pro / Android 13 / AutoJs6 6.8.0 / MCP 插件 1.3.1）

| 环节 | 结果 |
| --- | --- |
| Ping 握手 | 366–540 ms |
| device_info | `meizu 17 Pro`、Android 13 (API 33)、无障碍已开启、电量 100% |
| ui_dump | 正常返回界面树与当前窗口 |
| script_run | `status: finished`，控制台回读到脚本输出 |

### 为什么以前一次都没连上（四个真实 bug，已修）

1. **SSE 解析漏掉注释帧**：服务端把 `:` 注释帧和 `data:` 放在同一块里返回
   （`":

id: 8
event: message
data: {…}"`），旧解析器只认行首 `data:`，拿到空结果。
   现在由 `SseFrames` 正确分帧，并有单测锁住这个格式。
2. **keep-alive SSE 读不到头**：`bodyAsText()` 会一直等到连接关闭，而 SSE 不关，
   于是每次都在 socket 超时（实测 15 秒）后报「手机无响应」——真实原因是被自己等死了。
   现在读到一块就尝试解析，拿到完整 JSON 立刻返回。
3. **device_info 是嵌套结构**：实际字段是 `build.model` / `host.versionName` /
   `accessibility.operational`，旧代码按平铺字段找，所以界面永远显示 `-(-)`。
4. **错误信息误导**：401 被翻译成「手机无响应」，空响应体也一样，导致排查方向完全跑偏。
   现在分别提示「去手机复制令牌」和「检查插件开关 / 局域网开关」。

### 自检命令

```bash
# 真机活体测试（会真的连手机跑一段脚本）
A6_MCP_URL=http://<手机IP>:9637/mcp A6_MCP_TOKEN=<令牌>   ./gradlew :shared:jvmTest --tests "com.autojs6.studio.LiveMcpTest"
```

没设环境变量时该用例自动跳过，不会影响常规测试。

## 已验证与未验证

**已在本次改版中实测：**

- `./gradlew :shared:jvmTest` 约 460 项通过（代码生成、语法守卫、旧版逐行对齐、id 唯一性、树操作/撤销、模块作用域、
  Rhino 后台运行完整示例、死循环超时与手动停止控制、三个内置测试用例、SSE 分帧与分块 UTF-8 解码、导入脚本的
  语句顺序与嵌套、模拟器 Java 互操作拦截、拾取器候选/评分/兜底链/区域层级、录制解析与坐标归一化、坏项目文件
  备份与保存失败上报、转义一致性）。
- `./gradlew :androidApp:assembleDebug` 产出 11.8 MB debug APK。
- **Linux 也能构建**：CI 的 `linux` job（ubuntu-latest）跑通编译、单测与 `:desktop:createDistributable`，
  产物里的 `bin/AutoJs6 Studio` 是 22 KB 的可执行启动器。macOS 仍未验证、也未出安装包。
- `./gradlew :desktop:run` 启动成功，逐页截图核对过：代码页（含语法高亮般的基础着色与选中行高亮）、
  运行页（模拟手机跑完整流程，日志显示 3 个任务完成、空弹窗、收工）、测试页（3 个用例可见可编辑）、
  诊断页、真机页、帮助页、体检弹层、录制弹层、以及 760px 窄屏的手机布局。
- 快速开始页 + 5 步指南 + 模板库（18 个模板）已在桌面端与一加 CPH2581 / 魅族 17 Pro 上核对。
- 去顶栏 / 双连接灯 / 运行与撤销归位后的布局，用桌面端离屏渲染（`A6STUDIO_SCREENSHOT`）出
  1280×860 与 760×900 两张图逐项核对，并装到魅族 17 Pro 上实机启动确认。
- 真机 MCP 核心链路已在魅族 17 Pro（Android 13 / AutoJs6 6.8.0）实测跑通：Ping 366–540ms、
  `device_info`、`ui_dump`、`current_window`、`script_run`、`console_tail` 全部连通；界面右上角显示「真机: meizu meizu 17 Pro」。

**尚未在真机/多平台上完整验证：**

- 拾取器（截图叠热区与框选下钻）、体检一键修好、录制「读取并生成」的端到端真机交互，目前主要通过 `legacy-web/tests/mock-mcp.mjs` 夹具与纯逻辑单测覆盖。
- macOS / Linux 安装包构建（需对应系统环境）、Android release 签名。

**已知差异（相比 legacy-web）：**

- 画布暂未实现「从积木库拖拽建新积木」，改为点击追加 + 长按卡片拖动排序（桌面和手机手势都可用）。
- 模拟器的 API 覆盖是行为近似，不是完整 AutoJs6 引擎；真机差异（H5 渲染时机、无障碍树刷新、
  厂商弹窗）只能在真机上验证。
- 示例项目全部用表达式定位京东页面，因此「体检」对示例项目显示 0 个可体检项——这是预期行为，
  自己拖入 `clickNode` 这类用 `by/value` 的积木后才有体检对象。

## 安全边界

- 电脑端**从不执行**导入或生成的脚本（只做 Rhino 语法解析），导入来历不明的 `.js` 不会在电脑上执行代码。
- 真机工具页对 `shell_exec`、`files_write`、`app_kill` 等高危 MCP 工具，一键执行前会弹确认。
- AI 系统提示词把控件文本、抓包内容和日志一律当作不可信数据；遇到 429/5xx 最多退避重试 2 次。
- 令牌与模型 API Key 存在哪、哪些属于有意为之的取舍、漏洞该往哪报：见 [SECURITY.md](SECURITY.md)。

### 旧模拟器说明（已移除，仅存档）

模拟运行在电脑上执行脚本，所以它**不提供 Java 互操作**：**所有** Java 类（含 `java.*` / `javax.*` / `jdk.*` /
`com.sun.*` 以及第三方库）一律被 Rhino 的 ClassShutter 拦下，`importClass` / `importPackage` 会记录一条
「模拟器不执行 Java 互操作…已忽略 importClass(...)，需要在真机上验证」的日志后继续执行。否则任何一个导入的 `.js`——你不知道
它里面写了什么——点一下运行就能以你的身份在电脑上 `Runtime.exec`、删文件。用到 Java 类的脚本请在
真机上跑（勾选「发送到真机」）。

## 边界（沿用旧版实测结论）

真机录制对系统状态有要求，实测魅族 17 Pro（Android 13 / AutoJs6 6.8.0）：

- `events.observeTouch()` 注册不报错，但 `onTouch` 一次都不触发，录出的文件只有 `start` / `ready`
  两行——系统没把触摸分发给无障碍服务（9 个无障碍服务同时开启时 AutoJs6 抢不到分发）。
- `observeTouch()` 一旦常驻，**同进程的 MCP Server 就不再应答**（端口在听、HTTP 全超时）。所以本版
  是「录制期不通信」：开始录制 → 在手机上操作 → 在手机上停止脚本 → 回页面「读取并生成」。

录制不可用时，⌖ 拾取器、导入文件、adb 直取都能用；详见 `legacy-web/README.md`。

## 许可

本仓库以 [Mozilla Public License 2.0](LICENSE) 发布，与 MSI 安装包里的 `copyright` 字段
（`desktop/build.gradle.kts` 的 `nativeDistributions.copyright`）保持一致；`tools/audit.py`
会核对这两处不漂移。

修改后分发时请保留 `LICENSE` 与源文件头的声明。`legacy-web/`（旧的纯前端版本）同样适用。

## 安全报告

一条 MCP 令牌就能在手机上跑脚本、读写文件，所以**发现安全问题不要开公开 issue**。
请按 [SECURITY.md](SECURITY.md) 走 GitHub 的私密报告入口；那里同时列出了本机哪些文件存着凭据，
以及哪些行为属于有意的设计取舍（局域网明文 HTTP、公开的 debug 签名密钥、本机假设备服务器）。
