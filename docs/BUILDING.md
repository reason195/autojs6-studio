# 构建、测试与发布

面向改这个仓库的人。只想装来用的话看 [README](../README.md) 就够了。

给自动化代理（agent）看的硬性约定在根目录的 [AGENTS.md](../AGENTS.md)。

---

## 构建与运行

需要 JDK 17+（开发用 21）、Android SDK（platform 35+）。

```bash
# 桌面端（Windows / macOS / Linux）
./gradlew :desktop:run

# 桌面可分发包（免安装目录）
./gradlew :desktop:createDistributable

# Windows 安装包（MSI，按机器安装：需要管理员权限，会自动覆盖升级旧版）
./gradlew :desktop:packageMsi
# 产物：desktop/build/compose/binaries/main/msi/AutoJs6 Studio-<版本>.msi
# 版本号只有一个来源：gradle.properties 的 a6studio.version（桌面 packageVersion 与
# Android versionName 都读它；Android versionCode 由它自动推导（major*10000+minor*100+patch），不必手改）
# 注意：nativeDistributions.description 必须是纯 ASCII —— jpackage 会把它写进 MSI
# 摘要信息，WiX 3.x 遇到中文只报一个 `light.exe ... exited with 311 code`（无更多信息）。
# 不要打开 windows { perUserInstall = true }：按用户安装虽然不需要管理员权限，但 Windows Installer 在
#   非提权的按用户安装里同样会发现按机器安装的旧版（MsiEnumRelatedProducts 不分上下文），随后
#   RemoveExistingProducts 去卸载旧版却拿不到管理员权限——装过 v1.2.0 及更早版本的电脑上安装会中途失败。
#   没有管理员权限的用户用免安装的 zip。依据见「已验证与未验证」。

# Android APK
./gradlew :androidApp:assembleDebug
# 产物：androidApp/build/outputs/apk/debug/androidApp-debug.apk
# debug 与 release 使用同一 applicationId（com.autojs6.studio），不区分、共享同一份私有数据。
# ⚠ debug APK 用仓库里公开的 tools/debug.keystore 签名，任何人都能伪造升级包；
#   只用于本机调试，不要分发或覆盖正式版安装，正式发布必须使用正式签名的 release 包。

# 核心逻辑单测（约 599 项）
./gradlew :shared:jvmTest

# 仓库自检（不需要 JDK：颜色写死、单文件超预算、注释占位符、文档漂移、函数体里现编正则）
python tools/audit.py   # Linux/macOS 可用 python3 tools/audit.py
```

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

USB 直连的端到端（`LiveMcpTest` 里用**真实 adb** 建通道的用例）是同一条命令加 `--usb`。前提：手机插着
数据线、USB 调试已授权、AutoJs6 → 插件 → MCP Server 已打开：

```bash
python tools/live-check.py --usb                 # 逐台拿 mcp.txt 里的令牌去试，哪台应答就算哪台
python tools/live-check.py --usb --device Meizu   # 只用某台的令牌
```

`--usb` 跑的是完整链路（握手、设备信息、控件树、当前窗口、真机执行一段脚本、控制台回读），并会先用 `adb shell am start`
把 AutoJs6 打开一次：它被系统清理或重启过后，MCP Server 可能停了监听，而抽屉里的开关显示还是开着的，打开一次就恢复。

⚠ `adb forward` 的本机端口由 adb 自己监听，**永远连得上**，不能用「本机端口通不通」判断手机上的服务开没开。
手机那边没在监听时，表现是「连接被提前关闭」（the server prematurely closed the connection），而不是
「连接被拒绝」；从电脑上 `telnet 127.0.0.1 <端口>` 看到的「能连上」不算数。要确认手机上的状态，在手机里查：

```bash
adb shell "printf 'POST /mcp HTTP/1.1\r\nHost: 127.0.0.1:9637\r\nContent-Length: 0\r\n\r\n' | toybox nc -w 4 127.0.0.1 9637"
#   返回 401 = 服务在听（要令牌）；Connection refused = 没在听
adb shell "dumpsys activity services | grep -iE 'ServiceRecord.*mcp'"   # 只有服务进程在，不代表监听在
adb shell "am start -n org.autojs.autojs6/org.autojs.autojs.ui.main.MainActivity"   # 打开一次 AutoJs6，恢复监听
```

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
`## v<版本>`、提交后推 tag（`git tag v<版本> && git push origin v<版本>`）。CI 会构建三件产物、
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

桌面端离屏截图用内存项目，不访问用户的项目目录。可用以下命令复查布局。

```bash
A6STUDIO_SCREENSHOT=/tmp/shot.png ./gradlew :desktop:run
# 可加 A6STUDIO_SCREENSHOT_PANE=code|run|diag|device|ai|help|screen|properties
#   与 A6STUDIO_SCREENSHOT_ACTION=guide|guide-connected|practice|templates|library|audit|recorder|run|step|inspector|commands|flow|starters|review
#   主题：A6STUDIO_SCREENSHOT_THEME=dark|light
# 窄屏（手机）布局：A6STUDIO_WIDTH=760 A6STUDIO_HEIGHT=900

# 编辑属性。用两个新进程分别检查窄屏抽屉和宽屏右栏
A6STUDIO_SCREENSHOT=/tmp/sheet.png A6STUDIO_WIDTH=760 A6STUDIO_HEIGHT=900 \
  A6STUDIO_SCREENSHOT_ACTION=inspector A6STUDIO_SCREENSHOT_FRAMES=7 ./gradlew --offline :desktop:run
A6STUDIO_SCREENSHOT=/tmp/properties.png A6STUDIO_WIDTH=1280 A6STUDIO_HEIGHT=860 \
  A6STUDIO_SCREENSHOT_ACTION=inspector ./gradlew --offline :desktop:run
```

`inspector` 选中练习的第一块积木，先渲染画布，再调用「编辑属性」。此动作按工作区宽度选择布局，忽略 `A6STUDIO_SCREENSHOT_PANE`。
`A6STUDIO_SCREENSHOT_FRAMES` 可设 1–8，默认只存终帧。设为 7 时，`sheet-frame0.png` 至 `sheet-frame6.png` 每隔 100ms 取一帧，`sheet.png` 与末帧相同。
复查时对照 `practice` 的普通画布，确认窄屏遮罩变暗、把手和参数从底部滑入、「完成」可点，宽屏右栏不遮挡画布和底栏。只截到画布、只有遮罩或第一帧就静止展开都不能证明入场动画正常。

## 工程结构

```
shared/                      一套代码，两端复用
  src/commonMain/            平台无关：模型、积木目录、代码生成、诊断、桥接、拾取/体检/录制、Compose UI
    model/                   Project / Block / TreeOps / 示例项目 / 持久化接口
    catalog/                 60+ 积木定义 + AutoJs6 代码模板 + 代码生成器
    runtime/                 运行时类型、RunEngine 接口与内置护栏（Aj6KitRuntime）脚本源码
    diagnose/                静态规则 + 运行日志回放
    bridge/                  MCP over HTTP 客户端（Ktor）
    picker/                  控件拾取：候选合成、唯一性校验、兜底表达式、区域下钻
    audit/                   选择器体检（逐条校验 + 可一键修好）
    recorder/                真机录制（设备侧监听脚本 + 事件转积木）
    ui/                      Compose UI：三栏布局、画布、六个页签（运行/代码/诊断/真机/AI·抓包/帮助）、分步搭建与弹层
    importer/                JS → 积木的转换，以及「外面递进来的文件」按内容分类（Incoming.kt）
  src/jvmAndroidMain/        Rhino 引擎（桌面与 Android 共用）
  src/jvmMain/               桌面：项目存储 + 图片解码 + adb USB 通道 / 单实例 / 窗口位置（platform/）
  src/androidMain/           Android：项目存储 + 图片解码
desktop/                    Compose Desktop 壳（窗口 + AWT 文件对话框）
androidApp/                 Jetpack Compose 壳（SAF 文件读写 + 剪贴板）
legacy-web/                 旧 Web 版（HTML/CSS/JS + Electron 壳 + MCP 转发 + Mock）
```

关键点：**Rhino 只用于解析，不用于运行**——导入 `.js` 转积木（`JsAstImporter`）和脚本级静态体检（`ScriptLint`：语法错误、const 重赋值、不可达代码、无出口死循环、图片未 `recycle()`）都基于 Rhino Parser；脚本执行全部在真机上。注意版本差异：AutoJs6 6.8.0 用 Rhino `2.0.0-SNAPSHOT`，Maven Central 上
最新正式版是 `1.9.2`，因此本工程用的是 1.9.2 —— 它支持 `let`/`const`/箭头函数/模板字符串/
可选链/解构/`for…let of`，但**不支持** `class`、`async/await`、`for (const x of …)`。
`GeneratedSyntaxTest` 会逐个编译积木生成的代码，防止生成这些引擎不认的语法。

---

## 真机桥接的实现细节

连不上的排查步骤在 README 的「连接手机」一节，这里只放实现层面的备忘。

底层调用链为 `initialize` → `notifications/initialized` → `tools/call`，同时兼容普通 JSON 与 `text/event-stream`（SSE）响应；令牌走 `Authorization: Bearer`，默认记住在本机私有存储（可关闭「记住令牌」改为只留内存）。
预置令牌放在本机私有目录，绝不写进源码（公开仓库会永久泄露）：

```json
// ~/.a6studio/tokens.presets.local.json
{
  "http://192.0.2.10:9637/mcp":   "<AutoJs6 令牌>",
  "http://192.0.2.10:9127/mcp":   "<ProxyPin 令牌>"
}
```

桌面端写入带密钥的文件会使用 600 权限；Android 端位于应用私有目录。**如果旧版本的令牌曾经进过
仓库，请在手机上重新生成一次令牌**——git 历史删掉文件也照样看得到内容。

没有真机也能试拾取器：`node legacy-web/tests/mock-mcp.mjs` 可起一个假设备（内置 9 个节点，故意放两个同名「立即领取」用于验证「不唯一不允许直接填入」）。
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

# USB 直连的端到端（真实 adb 建通道再握手；手机要插着线并打开 MCP Server）
A6_MCP_TOKEN=<令牌> A6_USB_LIVE=1   ./gradlew :shared:jvmTest --tests "com.autojs6.studio.LiveMcpTest"
```

没设环境变量时这两个用例都自动跳过，不会影响常规测试。平时用 `python tools/live-check.py [--usb]`，它会替你设好。

---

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
---

## 已验证与未验证


**已在本次改版中实测：**

- `./gradlew :shared:jvmTest` 约 599 项通过（代码生成、语法守卫、id 唯一性、树操作/撤销、模块作用域、
  Rhino 语法解析与 JS 导入、死循环超时与手动停止控制、SSE 分帧与分块 UTF-8 解码、导入脚本的
  语句顺序与嵌套、AI 控机高危动作拦截与审批、凭据导出保护、拾取器候选/评分/兜底链/区域层级、
  录制解析与坐标归一化、坏项目文件备份与保存失败上报、转义一致性）。
- `./gradlew :androidApp:assembleDebug` 产出 debug APK。
- **Linux 也能构建**：CI 的 `linux` job（ubuntu-latest）跑通编译、单测与 `:desktop:createDistributable`，
  产物里的 `bin/AutoJs6 Studio` 是 22 KB 的可执行启动器。macOS 仍未验证、也未出安装包。
- `./gradlew :desktop:run` 启动成功，逐页截图核对过：代码页（语法高亮与选中行高亮）、运行页、
  诊断页、真机页、AI·抓包页、帮助页、官方示例/体检/录制/分步搭建界面，以及 760px 窄屏的手机布局。
- 快速开始页 + 5 步指南 + 官方示例离线缓存/详情预览已在桌面端与一加 CPH2581 / 魅族 17 Pro 上核对。
- 去顶栏 / 双连接灯 / 运行与撤销归位后的布局，用桌面端离屏渲染（`A6STUDIO_SCREENSHOT`）出
  1280×860 与 760×900 两张图逐项核对，并装到魅族 17 Pro 上实机启动确认。
- 真机 MCP 核心链路已在魅族 17 Pro（Android 13 / AutoJs6 6.8.0）实测跑通：Ping 366–540ms、
  `device_info`、`ui_dump`、`current_window`、`script_run`、`console_tail` 全部连通；界面右上角显示「真机: meizu meizu 17 Pro」。

**尚未在真机/多平台上完整验证：**

- 拾取器（截图叠热区与框选下钻）、体检一键修好、录制「读取并生成」的端到端真机交互，目前主要通过 `legacy-web/tests/mock-mcp.mjs` 夹具与纯逻辑单测覆盖。
- macOS / Linux 安装包构建（需对应系统环境）、Android release 签名。

**v1.3.1 新增内容的验证情况（2026-12-28）**

- 离线顺序构建通过。JVM 全量 617 项，失败、错误和跳过均为 0，包含模拟 MCP 8 项及新增的属性抽屉回归。桌面 Kotlin 编译、离屏运行和 Android debug APK 构建通过。
- 截图复验发现，旧截图分支的抽屉从首帧就静止展开，宽屏也盖住了右栏。去掉单独绘制的抽屉后，先渲染画布再打开属性，按 16ms 推进动画，能在 `ImageComposeScene` 中捕获 Material3 的真实弹层。760×900 浅色图中，100、200、300、400ms 的抽屉顶边分别在 y=817、521、453、450。360×820 的终点为 y=410。两种尺寸最后三帧一致，760×900 默认单帧输出与七帧的终帧一致。
- 桌面新进程中点击练习积木的「编辑属性」，两种窄屏都出现遮罩、把手、参数、建议与检查入口。「完成」可见区域为 50×44 像素，Compose 触控区域为 50×48，点右下角关闭。1280×860 进入 412 像素宽的右栏，参数框位于右栏，画布和底栏仍可见。
- 用无头 Chromium 按 1:1 打开 360×820 浅色、760×900 和 1280×860 浅色及深色共 5 张 PNG，浏览器截图与原图逐像素 RGB 一致。OCR 在窄屏读到「编辑属性」「完成」，在宽屏右栏读到「属性」，五张图均读到「查看变量与运行检查」。抽屉标题浅色为白底深字，深色为深底浅字。「完成」浅色为 `#2563EB` 底白字，深色为 `#5896FF` 底、`#0B1220` 字。当前会话的图片预览只显示占位符，人工目视未验证。
- 用 `adb install -r` 保留数据升级并强制停止后冷启动，主机 CPH2581 从 1.0.7 升级，对照机 meizu 17 Pro 从 1.3.0 升级。两台均显示 1.3.1，截图有界面内容，点选画布积木后能打开属性抽屉。系统返回和「完成」均关闭抽屉并保留选中状态。对照机的 `uiautomator dump` 报 `could not get idle state`，改用独立测试包通过 Android UiAutomation 核对控件，测后已移除。
- 主机为 Android 17，1440×3168、640dpi，实际宽度 360dp。状态栏下缘 y=160，画布标题框从 y=184 开始，底栏触控区到 y=3101，手势区从 y=3104 开始。「编辑属性」和「完成」的触控高度均为 184 像素（46dp）。选中积木的操作条可横滑，最右侧「试跑」在初始位置仅露出一部分。对照机为 Android 13，1080×2340、440dpi，底栏触控区到 y=2338，系统导航栏起点 y=2340。
- 两台设备原已授予通知权限，冷启动未弹通知授权框。当前 SDK 无模拟器和系统镜像，未重置真机授权，通知首次请求及拒绝路径未验证。主机观察到悬浮窗权限由未授权变为已授权，服务启动后停止，授权操作本身未由测试复现。
- 对照机冷启动后，在「真机 → 连接」开启悬浮条。UiAutomation 和窗口管理器读到面板边界为 `[33,450][913,797]`，完全盖住「悬浮条 ✓」触控区 `[431,619][633,751]`。点击中心 `(532,684)` 落在面板两排按钮之间，服务仍在。点面板「✕」成功关闭。重新开启，按住顶栏把面板拖到 `[33,1239][913,1586]`，再点同一坐标也成功关闭。两次均核对到悬浮窗口消失、`FloatingControlService` 停止、按钮恢复「悬浮条」，Studio 进程未重启。
- 主机通过 Studio 的已保存连接指向自身。用 Android 分享导入只有一条日志的独立工程，在「运行前检查」里设为 1 分钟并二次确认。保持应用前台，到期自动进入运行页，读回测试标记，运行历史显示定时成功，计划消失。没有在对照机下发定时脚本。
- 主机用独立测试工程复验控件修复，工程只有一个等待文字积木。点「查找控件」，把「分步搭建旧」与相似项「分步搭建」对照，选中后显示唯一匹配。在候选区上滑，点「仅验证」，捕获「已验证唯一匹配，未点击手机」并确认提示随后消失。点「仅替换此块定位」后显示「已修改定位 · 尚未试跑」。点「在真机试跑此块」，主机显示「局部试跑完成」，运行历史为 CPH2581「单独运行此积木」「成功」。分两次撤销，先恢复旧定位，再恢复原画布。已切回原先的对照机连接，移除两机临时检测包，保留 Studio 导入前自动生成的项目库备份。
- 对照机初始未监听，打开 AutoJs6 后 9637 恢复监听。用主机 Studio 内已有的两份连接分别确认设备，勾选两台后点「检查所选设备（2）」，同页读回两个型号、Android 17 / 13 和对应分辨率。兼容性检查为只读。双机同时下发脚本、后台长时运行、外部 AI 模型和正式安装包未验证。

**v1.3.0 新增内容的验证情况（2026-12-27）：**

- 已验证：
  - 全量单测（599 项）与仓库自检通过；桌面端离屏截图核对过积木说明、参数提示、画布头部快捷入口、
    默认落在「运行」页签、窄屏布局与深色主题。
  - **打包后的桌面程序**（免安装目录里的 `AutoJs6 Studio.exe`，用 `JAVA_TOOL_OPTIONS=-Duser.home=<沙箱>` 隔离，
    不碰真实的 `~/.a6studio`）：带文件参数启动 → 文件被导入、项目落盘；再启动一个实例并带另一个文件 →
    第二个进程把文件交给第一个后自行退出；优雅关闭 → 窗口位置写入 `a6studio.window.v1`。
    jar 的 manifest 里 `Implementation-Version` 是 1.3.0。
  - **APK 1.3.0**：`adb install -r` 覆盖安装到魅族 17 Pro（保留数据）并启动，界面正常渲染，logcat 没有崩溃。
  - **积木操作条常驻、积木库「常用」标签换行**：离屏截图 1900×1000（浅色、深色）、1440×900、1280×860、760×900
    逐张核对——宽画布上操作按钮常驻在参数右侧（选中的带底色、未选中的不带），窄画布回退为选中后底部展开，
    标签全部换行可见。新 APK 装到魅族 17 Pro 后又截图核对了手机端的选中态（底部操作条）和积木库（标签三行）。
  - **USB 直连的完整链路**（`python tools/live-check.py --usb --device Meizu`，魅族 17 Pro / Android 13，
    MCP Server 插件 1.4.0）：真实 adb 先查 `forward --list` 避让已有规则、建立 `adb forward`、握手约 300ms、
    `device_info`、`ui_dump`、`current_window`、`script_run`（`finished`）、`console_tail` 读回标记、用完拆除，全部通过。
    令牌不对时得到的是「手机拒绝了令牌（401）」而不是含糊的网络错误。AutoJs6 源码另确认 MCP Server 无论绑定范围如何
    都在 `http://127.0.0.1:<端口>/mcp` 对 `adb forward` 开放（`McpServerConfig.loopbackEndpoint`）。
  - 踩坑：验证开始时手机上 MCP 开关是开着的、插件的服务进程也在，端口却没人听（手机里连 `127.0.0.1:9637` 被拒绝）。
    用 `am start` 把 AutoJs6 打开一次后立即恢复监听；之后把它退到后台 15 秒再测，监听仍在——所以不是「不在前台就停」。
    遇到「通道建上了但连接被提前关闭」，先把 AutoJs6 打开一次。
- 尚未验证，需要真机或真人操作：
  - **同机回环**（Android 上「连接本机 AutoJs6」）：回环端点本身已在真机证实——手机内部访问 `127.0.0.1:9637` 返回 401
    （服务在、要令牌），AutoJs6 抽屉里也直接列出这个地址；经 adb forward 打到同一个回环端点、用这台手机的令牌握手成功。
    但 Studio 里的按钮没点过——要往手机上的 Studio 填令牌，没有替用户操作。
  - **桌面拖入文件**：只能靠真实桌面交互验证，截图工具覆盖不到。
  - **Android「用其他应用打开 / 分享」、首次启动不弹通知权限、快速开始页的返回键**：已编译、已装机启动，
    但这几个交互没有逐个点过（没有可用的模拟器，也不能在用户的手机上清数据）。
  - **MSI 的实际安装与覆盖升级**：按机器安装需要点 UAC 确认，自动化环境过不去，也没有在用户的电脑上擅自安装。
    只读查过安装库：`ALLUSERS=1`、安装目录在 Program Files、升级规则会在提权后卸载同 UpgradeCode 的旧版本。
    这台电脑上装着按机器安装的 1.0.1，正好可以手测覆盖升级。
- 踩过的坑——**按用户安装的 MSI 已回退**：一度改成 `perUserInstall = true`（免管理员权限）。只读探测发现，
  非提权进程调用 `MsiEnumRelatedProducts` 能看到按机器安装的旧版，而 jpackage 的升级规则会据此执行
  `RemoveExistingProducts`；卸载按机器安装的产品需要管理员权限，于是装过旧版的电脑上安装会中途失败，
  非管理员用户还会卡在「新版装不上、旧版卸不掉」。存量用户全是按机器安装，所以保持原样，
  没有管理员权限的用户用免安装的 zip。

**与旧 Web 版的差异：**

- 桌面宽屏支持从积木库直接拖拽积木到画布（插入/嵌套），也保留点击追加与长按卡片拖动排序；手机端以点击追加 + 长按排序为主。
- 旧版内置模拟运行已移除，脚本一律在真机上执行；电脑端只用 Rhino 做导入与静态体检（不支持 `class` / `async` 等真机独有的 Rhino 2.0 语法）。

---

## 录制的边界（沿用旧版实测结论）


真机录制对系统状态有要求，实测魅族 17 Pro（Android 13 / AutoJs6 6.8.0）：

- `events.observeTouch()` 注册不报错，但 `onTouch` 一次都不触发，录出的文件只有 `start` / `ready`
  两行——系统没把触摸分发给无障碍服务（9 个无障碍服务同时开启时 AutoJs6 抢不到分发）。
- `observeTouch()` 一旦常驻，**同进程的 MCP Server 就不再应答**（端口在听、HTTP 全超时）。所以本版
  是「录制期不通信」：开始录制 → 在手机上操作 → 在手机上停止脚本 → 回页面「读取并生成」。

录制不可用时，⌖ 拾取器、导入文件、adb 直取都能用；详见 `legacy-web/README.md`。

---

## 仓库自检与行数上限

`python tools/audit.py` 不需要 JDK，CI 的 Linux job 每次都会跑。它检查：颜色写死、`println`、占位注释（TODO / FIXME）、单文件行数、函数体里现编正则、README 与代码漂移（单测数量、截图环境变量、快捷键、`$标识符`）、版本号只有一个来源、许可一致、凭据文件排除备份、Studio 包名单一来源。

行数规则是「棘轮」：900 行以上提醒拆分；`FILE_SIZE_BUDGETS` 里的文件记着当前行数当上限，**只准变小**。确实要往里加代码时，把新逻辑放进新文件，或者改完后把上限同步成新行数（这一步就是「我确认过它又变长了」的签字）。

## CI

`.github/workflows/ci.yml`：`windows`（单测 → debug APK → MSI → 免安装目录）、`linux`（自检 → 单测 → Android Lint → 桌面可分发目录）、`android-instrumented`（API 30 / 35 模拟器跑 `androidTest`）、`release`（推 tag 时构建并发布）、`live-devices`（手动触发，连局域网真机）。

只改文档（`docs/`、`*.md`、`legacy-web/`、`review/`）的提交不会触发任何 job；**推 tag 不受路径过滤影响**，发布流程照常。

旧 Web 版（`legacy-web/`）已归档，它的三个 Node 测试不再在 CI 里跑；需要时手动执行`node legacy-web/tests/picker-unit.mjs` 等。
