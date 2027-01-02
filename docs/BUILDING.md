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

# 核心逻辑单测（各版本结果见「已验证与未验证」）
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

# 编辑属性。依次启动两个新进程，分别检查窄屏抽屉和宽屏右栏
A6STUDIO_SCREENSHOT=/tmp/sheet.png A6STUDIO_WIDTH=760 A6STUDIO_HEIGHT=900 \
  A6STUDIO_SCREENSHOT_ACTION=inspector A6STUDIO_SCREENSHOT_FRAMES=7 ./gradlew --offline --no-parallel --max-workers=2 :desktop:run
A6STUDIO_SCREENSHOT=/tmp/properties.png A6STUDIO_WIDTH=1280 A6STUDIO_HEIGHT=860 \
  A6STUDIO_SCREENSHOT_ACTION=inspector ./gradlew --offline --no-parallel --max-workers=2 :desktop:run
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

桌面端令牌经 AES-256-GCM 加密落盘（密钥 `a6studio.key.v1` 使用 600 / 当前用户独占 ACL 保护）；Android 端令牌经 `AndroidKeyStore`（AES-256-GCM）加密后存放在应用私有目录。**如果旧版本的令牌曾经进过
仓库，请在手机上重新生成一次令牌**——git 历史删掉文件也照样看得到内容。

没有真机也能试拾取器：`python verify/fake_mcp_server.py` 可起一个本机假设备（默认 `127.0.0.1:9637`，内置 10 节点样例树，故意放两个同名「立即领取」用于验证「不唯一不允许直接填入」）。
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

**1.3.1 分步引导的标签与点击区域**

- 复现并修复了均分宽度取整导致的标题裁切。360 × 736 离屏窗口中，1.5 倍字号的第一项标题需要 64 像素高，原来只分到 46 像素。修复后用每项实际分配的整数宽度计算统一行高。JVM 回归同时覆盖紧凑布局和普通布局，比较普通布局在 265 和 268 像素宽、两倍字号时的行高，并点击各非当前项的下边缘。
- 离线顺序执行 `:shared:jvmTest`，100 个测试类共 635 项通过，零失败、零跳过。`:androidApp:assembleDebug :desktop:compileKotlinJvm` 和 `git diff --check` 通过。受禁读范围限制，只在隔离副本对两个变更的 Kotlin 文件运行了 `tools/audit.py` 的六项代码检查，零发现。隔离副本缺少安装器和备份规则所需的源码，未完成全仓审计。
- 使用空用户目录、禁止网络连接的临时 JVM 和 `A6STUDIO_SCREENSHOT_ACTION=step` 生成 1280 × 860、760 × 900、深色 1280 × 860 和 360 × 736 四张桌面离屏图。已检查尺寸、非空内容和浅深色差异。文字识别未完整覆盖五项标题，未逐图目视。
- 另用内存工程在 Compose 离屏场景检查 268、540 像素宽的紧凑和普通布局，以及 360 × 736 的分步整页。三档字号为 1、1.5、2 倍。15 组共 90 帧，逐次点击标签下边缘，从第一项切到第五项再回到第一项。每帧五项等高，只有当前标签选中。450 次标题排版检查均无溢出或省略。整页的标签高度分别为 48、74、100 像素，18 帧均有可见正文和滚动操作语义。未实测滚动到底。
- 当前 ADB 列表没有指定的一加。未验证实体屏文字末尾、触控、系统栏遮挡、读屏朗读及原应用交互。下文的一加结果来自此前版本的验证。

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
- 续验时将本轮 4 张离屏图与修改前的 24 张参考图分组。无头 Chromium 在 1280×860、760×900、360×820 三个固定视口下分别核对了 28 张图的原尺寸、翻页、滚至右下角及适应窗口，均通过。直接设置浏览器窗口宽度可能受最小窗口限制，验证时应读取实际视口尺寸。
- 本次没有可见桌面，原尺寸逐页目视未验证。指定一加未在 ADB 列表中，设备页更新入口、窄屏确认与取消、帮助标签横向滚动、五阶段选中样式与文字末尾、模板按钮滚动与可达性均未补验。360dp 单栏不支持跨栏拖放，积木库可见时松手前落点消失的场景仍待复核。

**v1.3.1 画布拖放与 AI 确认复核**

- `:shared:jvmTest` 共 634 项通过，无失败或跳过。新增 11 项覆盖拖放落点与撤销、AI 预览失效、真机目标切换和窄屏确认。使用内存项目与模拟配置，确认前停止发送协程。窄屏测试在 176 像素宽的确认区、1.3 倍字体下实际点击确认和取消。
- 离线顺序构建 `:androidApp:assembleDebug :desktop:compileKotlinJvm` 通过。对排除 26 个受限文件的临时副本运行 `python3 tools/audit.py`，0 错误、0 警告。全仓审计未验证。
- 按上面的离屏方法生成 AI 页 1280×860、760×900、760×900 深色和 360×820 四张图，均通过原尺寸解码和非空白检查。既有审查页 24 张内嵌图也通过相同检查。没有可见桌面，逐页目视复核未验证。
- 本次未安装到手机。首次授权与配对、真实模型发送、真机任务期间切换设备以及 Android 窄屏实机操作均未验证。

**v1.3.1 一加 360dp 复测与长行修复（2026-12-30，工作区改动）**

- 一加 CPH2581 为 Android 17、1440×3168、640dpi。保留数据升级后，系统状态栏下缘 y=160，手势区起点 y=3104。测试工程标题触控区从 y=184 开始，底部导航到 y=3101。分步搭建五个阶段的触控区均为 y=204–396。点第二阶段 y=203 未切换，点 y=205 切换成功。系统返回回到画布。
- 独立单块日志工程的属性抽屉半展开时，滚动区为 y=1952–3104，「查看变量与运行检查」触控区为 y=2813–3005。向上滑动或发送无障碍前滚操作都会先把抽屉展开，「密度」出现在 y=2357–2549，检查按钮可进入运行前检查。系统返回、左边缘返回手势和「完成」都能关闭抽屉。这里验证的是从半展开滑到末项，未验证保持半展开时单独滚动内容。
- 选中后「试跑」在首位。前插连续添加日志和等待，位置提示从第 1 个前进到第 3 个，画布顺序正确。后插从第 2 个位置开始。分别撤销后恢复单块。测试中检测到该块处于跳过状态，原因未确认，撤销后重新核实了内容和启用状态。用原连接向魅族单独试跑这一条日志，读回测试标记，历史显示成功。底栏的型号文字在 y=2739–2796，局部试跑状态在 y=2796–2853。已撤销测试导入，保留 Studio 自动备份。
- 另用无联网权限的独立测试包加载同一份共享界面和内存工程，只在该包内设 1.5 倍字号。模拟长型号、进度和完成状态能分行显示，设备详情可展开。副驾长预览滚动后审批按钮仍在原位，取消发送、换块禁用应用、放弃、应用本地模拟补丁和撤销均通过。未向外部模型发送请求。
- 同一测试包的代码页，含 600 个英文字母或 300 个汉字的长行滑到最右侧时，原先采样区域均为空白。改为按实际排版测宽后，两种行尾边界均为 x=1392，连续横滑四次和六次的字形采样结果分别稳定，均可见内容。新增 JVM 离屏测试用空格隔开行首和末尾标记，验证横滑后出现末尾标记。
- 修复后离线运行 `:shared:jvmTest --rerun`，100 份 XML 共 623 项，失败、错误和跳过均为 0。Android debug APK、桌面 Kotlin 和临时测试包构建通过。仓库自检 0 error / 0 warn / 0 info。最终 APK 与一加已安装包 SHA-256 一致。安装后首次未观察到冷启动标记，切回画布并强停重启后为 COLD，确认原画布、原连接和五个阶段按钮边界。两个临时包均已卸载。
- 用独立进程重新生成 19 页 360×820 离屏图及五组属性图，核对尺寸与中文 OCR。360×820 浅色、760×900 和 1280×860 浅深色属性图的第 4–6 帧各自相同。24 张图已汇总到本机临时文件 `/tmp/studio-check.RaKhnw8z/review.html`，内嵌图片与原 PNG 逐一核对。人工目视、首次授权与配对、外部模型实发未验证。没有修改系统字号、重置权限或清除应用数据。

**v1.3.1 界面复测（2026-12-30，魅族及首轮离屏验证）**

- 离线重跑 JVM 测试。100 份 XML 共 622 项，失败、错误、跳过均为 0。覆盖前后插入、连续插入、分支和模块、撤销、拖拽、多选、项目切换、地址变更、长预览确认区及错位保护。单实例交接测试中途失败一次，最终全量通过。仓库自检为 0 error / 0 warn / 0 info。
- 部分 Gradle 客户端以 143 退出。改为串行，使用 --no-daemon -Pkotlin.compiler.execution.strategy=in-process，限制 JVM 为两个处理器。:androidApp:assembleDebug :desktop:compileKotlinJvm 构建通过。
- 用内存练习工程或空态生成 19 页 360×820 图并做中文 OCR。另生成 360×820 浅色、760×900 与 1280×860 浅色和深色的属性图。五组最后三帧分别一致，均可识别推荐和运行检查文字。人工目视、长行横滑未验证。
- 魅族 17 Pro 保留数据升级，已安装 APK 与构建产物一致。强停冷启后，独立单块工程可见试跑、前插和后插，无逐位置加号。前插打开第 1 个位置，后插打开第 2 个位置。多选隐藏插入和试跑。副驾四个按钮的触控区为两行，宽 498–499 px，高 132 px。属性抽屉的系统返回和完成均可退出。半展开时检查按钮只露出一部分，触控边界 y=2289–2340，仍需确认滚动及手势区。已撤销最后一次布局导入，原画布已恢复。冷启后确认原画布和原连接。检测包已卸载。
- 该轮仅魅族直连 ADB。一加复测、长型号和放大字体等结果见上节。首次通知授权和首次配对未验证。未重置数据、权限或配对，未请求外部模型。



**通用验证记录（各版本的增量验证见下文）**

- `./gradlew :shared:jvmTest` 通过（代码生成、语法守卫、id 唯一性、树操作/撤销、模块作用域、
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
- OCR 在窄屏读到「编辑属性」「完成」，在宽屏右栏读到「属性」，五张图均读到「查看变量与运行检查」。抽屉标题浅色为白底深字，深色为深底浅字。「完成」浅色为 `#2563EB` 底白字，深色为 `#5896FF` 底、`#0B1220` 字。
- 用 `adb install -r` 保留数据升级并强制停止后冷启动，主机 CPH2581 从 1.0.7 升级，对照机 meizu 17 Pro 从 1.3.0 升级。两台均显示 1.3.1，截图有界面内容，点选画布积木后能打开属性抽屉。系统返回和「完成」均关闭抽屉并保留选中状态。对照机的 `uiautomator dump` 报 `could not get idle state`，改用独立测试包通过 Android UiAutomation 核对控件，测后已移除。
- 主机为 Android 17，1440×3168、640dpi，实际宽度 360dp。状态栏下缘 y=160，画布标题框从 y=184 开始，底栏触控区到 y=3101，手势区从 y=3104 开始。「编辑属性」和「完成」的触控高度均为 184 像素（46dp）。选中积木的操作条可横滑，最右侧「试跑」在初始位置仅露出一部分。对照机为 Android 13，1080×2340、440dpi，底栏触控区到 y=2338，系统导航栏起点 y=2340。
- 两台设备原已授予通知权限，冷启动未弹通知授权框。主机观察到悬浮窗权限由未授权变为已授权，服务启动后停止，悬浮窗授权操作本身未由测试复现。
- 对照机冷启动后，在「真机 → 连接」开启悬浮条。UiAutomation 和窗口管理器读到面板边界为 `[33,450][913,797]`，完全盖住「悬浮条 ✓」触控区 `[431,619][633,751]`。点击中心 `(532,684)` 落在面板两排按钮之间，服务仍在。点面板「✕」成功关闭。重新开启，按住顶栏把面板拖到 `[33,1239][913,1586]`，再点同一坐标也成功关闭。两次均核对到悬浮窗口消失、`FloatingControlService` 停止、按钮恢复「悬浮条」，Studio 进程未重启。
- 主机通过 Studio 的已保存连接指向自身。用 Android 分享导入只有一条日志的独立工程，在「运行前检查」里设为 1 分钟并二次确认。保持应用前台，到期自动进入运行页，读回测试标记，运行历史显示定时成功，计划消失。没有在对照机下发定时脚本。
- 主机用独立测试工程复验控件修复，工程只有一个等待文字积木。点「查找控件」，把「分步搭建旧」与相似项「分步搭建」对照，选中后显示唯一匹配。在候选区上滑，点「仅验证」，捕获「已验证唯一匹配，未点击手机」并确认提示随后消失。点「仅替换此块定位」后显示「已修改定位 · 尚未试跑」。点「在真机试跑此块」，主机显示「局部试跑完成」，运行历史为 CPH2581「单独运行此积木」「成功」。分两次撤销，先恢复旧定位，再恢复原画布。已切回原先的对照机连接，移除两机临时检测包，保留 Studio 导入前自动生成的项目库备份。
- 对照机初始未监听，打开 AutoJs6 后 9637 恢复监听。用主机 Studio 内已有的两份连接分别确认设备，勾选两台后点「检查所选设备（2）」，同页读回两个型号、Android 17 / 13 和对应分辨率。兼容性检查为只读。双机同时下发脚本、后台长时运行、外部 AI 模型和正式安装包未验证。

**v1.3.1 双机复测（2026-12-29，`8f239f0`）**

- 离线顺序构建成功，APK 的 55 个任务均为 `UP-TO-DATE`，签名校验通过。强制重跑 JVM 测试，100 份报告共 617 项，失败、错误、跳过均为 0。未启用环境变量控制的真机联调测试，真机结果单列如下。桌面编译通过，仓库自检为 0 error、0 warn、0 info。

  ```bash
  ./gradlew --offline --console=plain --no-parallel --max-workers=2 :androidApp:assembleDebug
  (unset A6_MCP_TOKEN A6_USB_LIVE A6_MCP_URL
   ./gradlew --offline --console=plain --no-parallel --max-workers=2 :shared:jvmTest --rerun :desktop:compileKotlinJvm)
  python3 tools/audit.py
  git diff --check
  ```

- 两机原有 debug 版均为 1.3.1。用 `adb install -r` 同版本覆盖安装后，分别核对已安装的 `base.apk` 与本地 APK 的 SHA-256，均一致。两机均为 1.3.1（10301）。强制停止 Studio 后启动，系统均报告 `COLD`。用 UiAutomation 检查界面，在内存中采样测试画布和抽屉的渲染结果，不保存真机画面。
- 两机各通过 Android 分享导入一个独立工程，主程序只有一个等待文字积木。选中后打开「编辑属性」，系统返回和「完成」都能关闭抽屉并保留选中。下表为屏幕像素坐标。

| 设备 | 屏幕与密度 | 状态栏下缘 / 画布标题框上缘 | 底栏触控下缘 / 导航区起点 |
| --- | --- | --- | --- |
| CPH2581，Android 17 | 1440×3168，640dpi，宽 360dp | 160 / 184 | 3101 / 3104 |
| meizu 17 Pro，Android 13 | 1080×2340，440dpi | 120 / 137 | 2338 / 2340 |

- **主机系统栏边界**。画布标题和底栏均在系统栏内侧。「编辑属性」和「完成」的触控高度均为 46dp。初始只露出少量「试跑」文字，横滑操作条可完整显示。抽屉半展开时，「查看变量与运行检查」文字在 y=3021–3078，点击文字成功进入检查页，但触控区到 y=3145，向手势区延伸 41 像素。分步搭建顶排标签文字从 y=224 开始，触控区从 y=153 开始，向状态栏延伸 7 像素。未验证与系统手势重叠部分能否响应。
- 两机在「真机 → 连接」用各自已保存的连接读回对方型号。主机点「检查所选设备（2）」只读到对照机的 Android 13、1080×2340 和无障碍已就绪。主机连接自身提示等待配对确认，**本次双机兼容性检查未全部通过**。未更改配对或令牌。
- 主机保持连接对照机。在对照机启动只含测试文字和可计数按钮的临时页面。主机点「查找控件」，选择「分步搭建」唯一匹配，向上滑动候选区。点「仅验证」后出现「已验证唯一匹配，未点击手机」，随后消失。点「仅替换此块定位」后出现「已修改定位 · 尚未试跑」。点「在真机试跑此块」，运行页显示「局部试跑完成」，历史为「成功」，日志读回「控件已出现」和目标文字。验证前后及试跑结束时按钮点击数均为 0。
- 两机原有通知和悬浮窗授权均保留。冷启未见通知弹窗。打开悬浮条后，面板均遮住开关，系统最初没有 Studio 通知记录，约 11 秒后各有 1 条。点面板「✕」后窗口消失、开关复位、服务和通知记录归零，Studio 进程未重启。未展开通知栏查看通知内容。
- 主机撤销定位修改后读回旧文字，再撤销测试工程导入。对照机撤销导入。再次冷启，原画布可见布局与测试前一致，主机仍连接对照机，对照机仍连接主机。临时检测包和测试页面已卸载，悬浮与保活服务均已停止。未运行用户工程，未清空数据或重置权限，保留应用自动备份与测试历史。

**v1.3.1 追加复测（2026-12-29，`8f239f0`）**

沿用上表两台真机和各自的已保存连接。两个测试工程均为本轮新建，分别用于离线异常页和系统栏触控。没有运行用户工程或操作真实账户。

**离线异常页**　重新构建无网络权限的 Android 样例页和仅输出预设标签的 UiAutomation 检测包。复建工程包含 126 个积木、7 个模块，无 `rawJs`，默认 `allowLive=false`。测试副本仅更换工程名和创建时间。静态诊断无错误或警告，普通、带标记和带跟踪的代码均通过 Rhino Parser。

每次先确认 CPH2581 的样例模式、前台焦点和初始计数，再在魅族 Studio「真机 → 连接」核对设备摘要为 CPH2581、Android 17、无障碍已就绪。回画布核对独立工程名、主程序和 `allowLive=false` 后才运行。三次底栏均未显示型号。仅凭底栏状态无法确认目标。

| 样例模式 | 样例最终阶段 | 操作数 | 误点数 | 同次运行末尾的 `JDBEAN_GUARD` 日志 |
| --- | ---: | ---: | ---: | --- |
| `risk` 安全验证 | 0 | 0 | 0 | 需要人工处理，停止 |
| `duplicate` 两个同名按钮 | 1 | 1 | 0 | 找不到唯一可点击的目标 |
| `empty` 无入口 | 0 | 0 | 0 | 未识别京豆页，不猜测坐标 |

三次均读到启动标记。重复按钮页仅进入一次，两个领取按钮均未触发。**三项行为符合预期，Studio 运行历史三次均为「失败」**，显示 `ScriptInterruptedException`。这些分支记日志后执行「结束脚本」积木，生成代码为 `exit()`。复核时结合当次末尾日志、前台焦点和计数判断，不能把零操作或旧日志中的完成标记单独当作通过依据。

**360dp 触控区**　强停并冷启主机 Studio。独立工程只有一个等待文字积木，仅用于选中和打开属性，未执行。离线静态诊断提示 `UI 操作前没有 auto.waitFor()`。以下为 `adb shell input tap` 单点输入的屏幕像素坐标，使用 UiAutomation 核对切换后的页面。

| 控件 | 触控区与系统栏 | 实测结果 |
| --- | --- | --- |
| 半展开属性抽屉「查看变量与运行检查」 | y=2953–3145，手势区从 y=3104 开始 | 固定 x=320，分别点 y=3106、3124、3142 均进入本测试工程的运行前检查页。文字内 y=3050 也能进入。 |
| 分步搭建「2.识别页面」 | y=153–329，状态栏下缘 y=160 | 每次从第 1 阶段开始。固定 x=455，点 y=154、156、159 仍在第 1 阶段。点 y=164、248 均切到「② 识别当前页节点」。未触发识别动作。 |

两处越界仍存在。上方重叠区实测无法切换阶段，下方重叠区仅证实上述点按有效，手指滑动与系统手势的竞争未验证。本轮未改界面。

**自身连接与清理**　主机从运行前检查中勾选两个已保存的设备，点「检查所选设备（2）」。同页读回 CPH2581、Android 17、1440×3168 和 meizu 17 Pro、Android 13、1080×2340，两项均显示「无障碍服务已就绪」和「静态检查未发现错误」。此次主机自身读取成功，未再提示等待配对。没有修改配对或令牌，首次配对弹窗与确认流程未验证。检查期间运行目标仍为魅族。

两机各撤销一次测试导入后再冷启，原画布可见控件及位置与导入前一致。「真机 → 连接」复核主机指向魅族、魅族指向主机。仅卸载本轮安装的样例页与检测包，复查两机均无临时包，Studio 服务数均为 0。保留应用自动备份和运行历史。按上方离线参数依次强制重跑 JVM 测试、构建 debug APK、编译桌面端，均成功。100 份测试报告共 617 项，失败、错误、跳过均为 0。两机已安装 APK 的 SHA-256 与本次构建产物一致。

**v1.3.1 离线练习图复核（2026-12-29，`8f239f0`）**

- `/tmp/a6check131/review.html` 内嵌的五张图与同目录原文件逐字节一致。无头 Chromium 离线逐个切换页签，再分别直接打开 PNG。缩放 100%、设备像素比为 1 时，两种入口均按原尺寸显示，10 组截图与原图逐像素 RGB 一致，未发出外部请求。760 像素宽的窗口可横向滚动宽图，关闭「适应窗口」可恢复原尺寸。
- 双机复测后再次比对五张原图、内嵌文件和各自的最后三帧，均一致。对抽屉和右栏分区做中文 OCR，三张窄屏图均识别到「编辑属性」「完成」，两张宽屏图的右栏均识别到「属性」，五张图均识别到「查看变量与运行检查」。

| 原图 | 像素尺寸 | 主题 | 人工复核要点 |
| --- | --- | --- | --- |
| `focus.png` | 360×820 | 浅色 | 抽屉标题、「完成」和参数框无裁切 |
| `narrow.png` / `night.png` | 760×900 | 浅色 / 深色 | 遮罩、把手、字段和按钮文字清晰 |
| `wide.png` / `dark.png` | 1280×860 | 浅色 / 深色 | 属性在右栏，画布、底栏可见，无底部抽屉 |

**人工目视未验证**。追加复测时五张 PNG 与 HTML 中的内嵌图片、各自第 4–6 号帧逐字节一致。当前没有可见桌面。用浏览器离线打开上述页面，缩放设为 100%，取消「适应窗口」，按表逐图检查。临时文件若被回收，可按上方 `inspector` 示例替换输出路径和宽高，将 `A6STUDIO_SCREENSHOT_THEME` 设为 `light` 或 `dark`，依次重出五张 PNG 并直接打开。

**通知权限的首次请求、允许、拒绝均未验证**。追加复测确认本机 SDK 只有 Android 35 编译平台，未安装 Android Emulator 和系统镜像，也未发现 AVD。两台真机当前用户的通知权限在测试前和冷启后均为已授予，未清空数据或重置权限。以下为补验步骤和预期结果。

1. 在支持悬浮窗的干净 Android 13 及以上模拟器安装 debug APK，不恢复备份、不预授予通知权限。首次冷启动应无通知弹窗。在系统设置中只授予 Studio「显示在其他应用上层」，保存此时的模拟器快照。
2. 回到 Studio，点「真机 → 连接 → 悬浮条」，应首次出现通知权限请求。点「允许」，确认面板可用。系统可能延迟显示前台服务通知，稍后检查通知栏是否出现「悬浮控制条已开启」。
3. 恢复同一快照，再次触发首次请求并点「拒绝」。确认面板仍可用，等待与上一步相同的时间后，通知栏应无该通知。同一进程内关闭再开启悬浮条，确认不重复请求。分别记录系统版本、弹窗时机、权限选择、面板与通知栏结果。不要重置真机权限或数据。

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

`.github/workflows/ci.yml`：`windows`（单测 → debug APK → MSI → 免安装目录）、`linux`（自检 → 单测 → Android Lint → 桌面可分发目录）、`android-instrumented`（API 30 / 35 模拟器跑 `androidTest`）、`macos-release`（推 tag 时构建 `.dmg`）、`linux-release`（推 tag 时构建 `.deb`）、`release`（推 tag 时汇总 Windows / macOS / Linux / Android 正式签名产物发布）、`live-devices`（手动触发，连局域网真机）。

历史多轮审查与合并记录已归档至 `docs/archive/`。

只改文档（`docs/`、`*.md`、`legacy-web/`、`review/`）的提交不会触发任何 job；**推 tag 不受路径过滤影响**，发布流程照常。

旧 Web 版（`legacy-web/`）已归档，它的三个 Node 测试不再在 CI 里跑；需要时手动执行`node legacy-web/tests/picker-unit.mjs` 等。

## 本轮架构 / 性能 / 安全优化验证情况

- **已验证**：
  - 全量单测 `./gradlew :shared:jvmTest`：103 个测试类、643 项用例全部通过（含新增的 `SecurityHardeningTest`、`ProjectLibraryIndexTest`、`AiPromptAndStreamingTest` 以及 `exitScript` / `runTargetLabel` 回归用例）。
  - 仓库自检 `python tools/audit.py`：0 error / 0 warn / 0 info；`tools/test_audit.py` 30 项自检单测全部通过。
  - 构建产物：`:androidApp:assembleDebug`（13.46 MB）、启用 R8 与资源裁剪后的 `:androidApp:assembleRelease`（2.43 MB，含 `:androidApp:lintVitalRelease`）、`:desktop:compileKotlinJvm` 全部构建通过。
  - 桌面端离屏截图逐张核对：宽屏 `1280×860`（浅色）、窄屏 `760×900`（浅色属性抽屉）、宽屏 `1280×860`（深色分步搭建）均渲染正常无裁切。
  - **真机实测（魅族 17 Pro，Android 13 / SDK 33，1080×2340，440dpi）**：
    - `adb install -r` 覆盖安装新版 `androidApp-debug.apk`（保留本机数据），核对手机 `base.apk` 与本地 APK SHA-256 一致；强杀冷启成功（`LaunchState: COLD`，969ms），logcat 无崩溃/异常。
    - `AndroidKeyStore` AES-256-GCM 静态加密实测生效：旧明文 `a6studio.tokens.v1` 自动迁移为 `A6ENC:v1:` 前缀密文，且重启后正常解密并完成局域网 MCP 握手（121ms）。
    - 手机画布底栏在未连接前显示已保存设备名「待确认」，连接后更新为已确认设备型号；分步搭建顶部安全区无越界且可切换至阶段②；属性抽屉滚到底部后「查看变量与运行检查」与「密度 · 标准」位于系统导航栏之上；临时添加积木已撤销还原。
    - 用 `tools/debug.keystore` 临时签名 2.43 MB 的 R8 Release APK 覆盖安装复测（各 10 次冷启取中位数）：魅族 17 Pro 上 Debug 冷启中位数 **`933 ms`**（`921–951 ms`），R8 Release 冷启中位数 **`311.5 ms`**（`306–333 ms`）；正常解密 Keystore 令牌并连上目标设备、0 `ClassNotFoundException`/`SerializationException` 报错；测后已覆盖装回 `androidApp-debug.apk` 并确认冷启与加密令牌完好。
  - **真机实测（一加 CPH2581，Android 17 / SDK 37，1440×3168，640dpi = 360dp）**：
    - `adb install -r` 覆盖安装 `androidApp-debug.apk`（保留本机数据与工程），SHA-256 一致；10 次强杀冷启中位数 **`856.5 ms`**（`755–907 ms`），logcat 0 应用崩溃/异常。
    - `AndroidKeyStore`（SDK 37）实测将 `a6studio.tokens.v1` 自动加密迁移为 `A6ENC:v1:`；画布底栏未连上设备前即显示已保存设备名「待确认」。
    - **分步搭建顶部状态栏边界（状态栏下缘 `y=160`）**：`uiautomator dump` 测得阶段 2–5 可点击触控区均为 `y=212..404`（高 `192px = 48dp`，顶边低于状态栏下缘 `52px`，彻底消除原 `y=153` 向上侵入状态栏 7px 的越界）；实测点按 `y=154 / 158` 不误触，点按 `y=240` 稳定切换至阶段②。
    - **半展开属性抽屉底部边界（屏高 `3168`）**：半展开初始态 `clipToBounds()` 裁剪屏外按钮，最底端可点击项为 `y=2842..3034`（距屏底 `134px`）；展开滚到底部后「查看变量与运行检查」触控区 `y=2510..2702`、「密度 · 标准」触控区 `y=2742..2934`（距屏底 `234px`）。注：本次测试期间设备隐藏了底部手势指示条（`navigationBars frame=[0,3168][1440,3168]`）。
  - 离线假设备 `verify/fake_mcp_server.py` 端到端冒烟通过（`initialize` / `ui_dump` 10 节点 / `ui_find` 重复「立即领取」=2、唯一「天天领豆」=1 / `screen_capture`）。
- **未验证（需其他配置 / 云端 CI）**：
  - 一加 360dp 开启可见底部手势条（`navigationBars` 非 0）时的半展开抽屉极限底边复测。
  - R8 Release APK 下的外部 `.js` 文件分享导入与 Rhino `JsAstImporter` 解析实机交互。
  - `macos-release`（`.dmg`）与 `linux-release`（`.deb`）在 GitHub Actions 对应 runner 上的实际打 tag 发布流程。
  - 真实外部大模型（Gemini / OpenAI 兼容 / Ollama）在线 SSE 流式响应与 `response_format` 兼容回退（当前由本地 mock HTTP 服务端单测覆盖）。
