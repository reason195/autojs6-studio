# AutoJs6 Studio 代码审查报告

- **审查日期**：2026-12-06
- **审查对象**：`I:\Github\autojs6-studio`（Kotlin Multiplatform / Compose，桌面 + Android）
- **审查范围**：`shared`、`desktop`、`androidApp` 三个 Gradle 模块；`legacy-web`、`tools`、CI 仅作结构/发布链路参考
- **代码状态**：工作树包含未提交改动（`git status` 显示 24 个文件、约 +4694/−2114 行），本报告审查的是**当前工作树**，包含这些改动（例如新增的 `compass`、`notifications` 能力）
- **审查方式**：静态代码走查 + 调用链核对 + 关键断言复验；**未执行构建与测试**（本机未运行 Gradle），测试结论基于源码与既有测试清单
- **说明**：项目 `review/` 下已有 2026-12-02 的历史报告；本报告不复述其已修复项，只对**当前代码仍然成立**的问题重新定级，并补充新发现

---

## 0. 结论摘要

整体评价：这是一个**成熟度较高**的工程。安全与健壮性方面做了很多正确的事：原子文件写入、项目损坏备份与只读保护、SSRF 校验（含 IPv4/IPv6 非标准写法）、MCP 令牌 CR/LF 注入拦截、SSE 帧解析与连接释放、Rhino 沙箱与指令计数超时、桌面 MCP 服务端的 Host/Origin/Token 校验、undo 快照与保存失败提示等。测试数量也可观（`shared/src/jvmTest` 共 44 个测试类、296 个 `@Test`）。

但仍有几处**高风险**问题，其中两项会直接造成凭据泄露或导入脚本行为被静默改变，建议优先处理：

| 级别 | 数量 | 代表问题 |
|---|---|---|
| 高 | 4 | 源码硬编码真实 MCP 令牌；导入器把行尾注释里的代码变成可执行语句；每次按键同步全量落盘 + 两次 CodeGen；MCP 会话/地址竞态与共享客户端串台 |
| 中 | 14 | 模拟器缺少新 API 存根、RunControl 被污染、批量插入不可撤销、分步任务未取消、LLM 自由文本未脱敏、深递归栈溢出等 |
| 低 | 12 | 随机数区间语义、导入器正则字面量、死代码、测试基准偏差等 |

---

## 1. 项目结构与模块职责

```
autojs6-studio/
├─ shared/          KMP 共享模块（commonMain + jvmAndroidMain + jvmMain + androidMain）
│  ├─ model/        领域模型、树操作、模板、示例、原子文件
│  ├─ store/        ProjectRepo（编辑/撤销/保存）
│  ├─ catalog/      积木定义、代码生成、Kit 策略
│  ├─ runtime/      RunEngine 接口、Rhino 模拟器、护栏运行时
│  ├─ bridge/       MCP 客户端、ProxyPin、双网关、本地 MCP 服务端
│  ├─ security/     SSRF 校验、脱敏、密钥扫描
│  ├─ ai/           LLM 客户端、积木补丁
│  ├─ importer/     JS / Flow IR 导入
│  ├─ picker/ recorder/ audit/ step/ diagnose/ config/ platform/
│  └─ ui/           Compose UI 与 StudioState（约 15,276 行）
├─ desktop/         Compose Desktop host（窗口、AWT 文件对话框、本地 MCP）
├─ androidApp/      Android host（Activity/ViewModel/前台服务/SAF）
├─ legacy-web/      旧 Electron/Web 实现（不参与 Gradle 构建）
└─ tools/           CI、打包、发布脚本
```

**职责划分总体合理**：

- `shared` 承载领域逻辑与 UI，`desktop` / `androidApp` 是薄宿主，只负责平台能力注入（`Platform`、`ProjectStorage`、`HttpClientEngineFactory`、`RunEngine`），这个方向是对的。
- `RunEngine` 是接口，Rhino 实现放在 `jvmAndroidMain`，UI 不直接依赖 Rhino，分层正确。
- `Platform` 用 `expect/actual` 隔离剪贴板、文件、保活等平台差异，Android/Desktop 各自实现，边界清晰。
- `shared` 用 `api(ktor-client-core)` 让宿主提供引擎，避免把 OkHttp/CIO 绑死在共享层，设计得当。

**主要结构性问题**：

1. **`shared` 是单体模块**，领域、网络、安全、UI 全部在同一模块，编译期没有任何边界约束；`ui` 可以随意 import `bridge` 的具体实现。随着代码量增长（`commonMain` 约 27,522 行），建议后续按 `core/domain`、`data/bridge`、`feature/*` 拆分，至少把 `ui` 与 `model/store/catalog` 分开。
2. **`StudioState` 是事实上的“上帝对象”**：主文件 930 行、224 个成员，另有 6 个 `StudioState*.kt` 扩展文件，合计约 **6,185 行**、**202 个 `fun StudioState.` 扩展函数**。设备、分步、AI、工作台、运行、工程等职责全部挂在同一个类上，修改互相牵连，单测也难以隔离。
3. **`ProjectRepo`（`store/`，领域层）直接依赖 Compose `mutableStateOf`**（`ProjectRepo.kt:43-46`）。这让持久化/编辑逻辑与 UI 框架耦合，无法在纯 JVM 逻辑测试中脱离 Compose runtime 使用，也让“谁在什么时候写状态”变得不透明。
4. **UI 层硬编码平台判断与包名**：`StudioApp.kt:906` 用 `platformRef.name == "android"` 判断能力；`StudioStateStep.kt` / `StudioStateDevice.kt` 中约 10 处硬编码 `"com.autojs6.studio"`。改包名或新增平台时容易漏改。

---

## 2. 架构设计评估

### 2.1 做得好的部分

- **接口隔离**：`RunEngine`、`Platform`、`ProjectStorage`、`SimSink`、`RunControl` 都是清晰的小接口，依赖方向正确。
- **依赖注入的雏形**：`StudioState` 构造函数接收 `Platform`、`ProjectStorage`、`HttpClientEngineFactory`、`RunEngine`，比直接 new 单例好很多。
- **安全边界**：`UrlSecurity` 对 userinfo、非标准 IPv4（十进制/十六进制/八进制/缺段）、IPv4-mapped IPv6、云元数据地址、DNS 解析后地址都做了校验；`followRedirects = false` 关闭了重定向 SSRF；`DesktopMcpServer` 只绑定 `127.0.0.1`，校验 Host/Origin/Bearer/Content-Type/1MB 上限。
- **资源管理**：`HttpClient` 由 `StudioState.dispose()` 统一关闭；`SimRuntime` 用单线程 executor 并在 `close()` 中 `shutdownNow()`；SSE 读取在 `finally` 中 `channel.cancel(null)`；桌面端在窗口关闭和截图冒烟退出前都调用了 `dispose()`。
- **数据安全**：`AtomicFiles` 采用临时文件 + fsync + 原子 rename + `.bak`；`ProjectRepo.load()` 对解析失败/结构不完整做备份并进入只读保护，避免“坏读 → 示例项目 → 覆盖用户文件”。

### 2.2 架构问题

1. **状态层直接构造具体实现**：`StudioState` 内部 `HttpClient(...)`、`McpClient(http)`、`ProxyPinBridge(http, bridge)`、`LlmClient(http)`、`PickerController(bridge)`、`AuditController(bridge)`、`RecorderController(bridge)` 全部 new 出来（`StudioState.kt:101-129`、`555-577`）。没有 `BridgeApi` / `PickerApi` / `AuditApi` / `RecorderApi` 接口，导致：
   - 无法在测试中替换为假实现（现有测试只能测纯函数，`StudioState` 几乎无测试）；
   - `dispose()` 需要手工知道要关哪些资源，新增资源容易漏；
   - 桌面/Android 想换 MCP 实现必须改 `StudioState` 本体。
2. **共享客户端被多路复用**：`McpClient` 的 `url` / `authHeader` / `sessionId` 是**全局单值**，而 `DualMcpGateway.call()` 每次按调用参数 `setUrl` / `setAuth`（`DualMcpGateway.kt:386-394`）。并发调用时（工具页在 `Dispatchers.Default`、自动发现/界面操作在 Main）会互相覆盖，详见 4-H4。
3. **UI 组合期写状态**：`StudioApp.kt:159` 在 composable 函数体内直接 `state.showPane(Pane.RUN)`，属于 Compose 的 “backwards write”，会产生额外重组和运行时告警，应改为 `LaunchedEffect`/`SideEffect`。

---

## 3. 代码质量

### 3.1 命名与可读性

- 命名整体清晰，领域词汇（Block、Scope、Module、Picker、Audit、Recorder、Kit）一致；注释质量高，很多地方写明了“为什么”和历史 bug，值得保留。
- 中英混用注释可接受；但部分错误文案/日志是中文，代码标识符是英文，维护时需注意一致性。

### 3.2 重复代码

- `StudioState*.kt` 每个文件头部重复约 70–80 行 import（多数未使用），10 个文件重复同一大段（`StudioState.kt`、`StudioStateRun.kt` 等）。
- `FlowIrImporter` 的两个 importer（`importJingdouIr` / `importOmniForgeIr`）的 unmapped 汇总与项目构造几乎一样（`FlowIrImporter.kt:206-218` 与 `282-292`）。
- `SimRuntime` 中 own-context 的 `Context.enter()/exit()` 处理在 `ocr.detect`（`SimRuntime.kt:766-789`）和普通 helper 中重复实现。
- `model/Time.kt`（`expect fun currentTimeMillis()`）与 `platform/Clock.kt`（`expect fun nowMillis()`）是两套并存的时钟抽象，容易混用。

### 3.3 过长函数/类

| 位置 | 规模 | 说明 |
|---|---|---|
| `shared/.../ui/panes/OtherPanes.kt` | 1,906 行 | 多个面板与浮层混在一个文件 |
| `shared/.../ui/panes/StepGuidePane.kt` | 1,128 行 | 分步搭建全屏 UI |
| `shared/.../ui/StudioStateWorkbench.kt` | 1,566 行 | 工作台/工具/抓包/AI 配置 |
| `shared/.../ui/panes/OtherPanes.kt:310-848` `DevicePane` | 约 538 行 | 单个 composable 过长，建议拆子组件 |
| `shared/.../runtime/SimRuntime.kt:626-856` `installDataAndDebug` | 约 230 行 | 模拟器 API 安装 |
| `shared/.../importer/FlowIrImporter.kt:60-219` `importJingdouIr` | 约 160 行 | 单函数承载整套 IR 映射 |

### 3.4 异常处理

- 大量使用 `runCatching { ... }.getOrNull()`（`commonMain` 约 86 处）。多数是有意的容错，但有两类风险：
  1. **吞掉 `CancellationException`**：`McpClient.uiDumpSupplemented` 的 `runCatching` 会捕获协程取消（`McpClient.kt:729,733`），取消后仍继续发第二个请求；`FlowIrImporter.tryImport` 用 `runCatching` 吞掉一切 `Throwable`（`FlowIrImporter.kt:46-58`），IR 解析失败会被静默当成普通 JS 导入。
  2. **静默回退**：`TreeOps.insert` 找不到父节点时原样返回（`TreeOps.kt:68-77`），调用方仍 `save()` 并报告成功；`ProjectRepo.removeBlock` 不校验 id 是否属于当前 scope。
- 建议：区分“可恢复错误”和“取消/编程错误”；对 `CancellationException` 一律重新抛出；对用户可见的失败给出明确文案。

### 3.5 并发安全

- `McpClient` 大部分字段用了 `@Volatile`，握手用 `Mutex`，并有 `epoch` 机制，方向正确；但仍有缺口（见 4-H4、4-M 系列）。
- `authByUrl` 是普通 `mutableMapOf`（`McpClient.kt:62`），与类内其他并发保护不一致；`setUrl` 可能在后台线程读它，而 `setAuthFor`/`setAuthMap`/`authMap` 在 Main 写/遍历。
- `StudioRuntime.state` 是 `@Volatile` 单例，Activity 销毁时置空；悬浮服务在空档期会显示“Studio 已关闭”，属于可接受的降级，但服务侧没有检查 `state.disposed`。

### 3.6 资源释放

- 总体良好：`HttpClient`、`SimRuntime` executor、SSE channel、`DesktopMcpServer` executor 都有释放路径。
- 待改进：`StudioState.dispose()` 没有取消 `recorderJob`（录制启动没有保存 Job），见 4-M4/M6。

---

## 4. 潜在 Bug 与边界问题（详细）

> 标注“已核验”的条目均经过源码逐行核对；标注“待确认”的条目依赖调用路径推断，建议补测试确认。

### 高优先级

#### H1. 源码硬编码真实 MCP Bearer 令牌，并在启动时无条件注入【已核验】

- **位置**：`shared/src/commonMain/kotlin/com/autojs6/studio/config/AppConfig.kt:30-35`；注入点 `shared/src/commonMain/kotlin/com/autojs6/studio/ui/StudioState.kt:620-623`
- **问题**：`defaultTokens` 中包含 4 个真实可用的 Bearer 令牌（本报告不复述具体值），并随 `AppConfig` 一起被 git 跟踪。远端为 `https://github.com/reason195/autojs6-studio.git`，若该仓库为公开仓库，这些令牌应视为**已泄露**。
- **放大因素**：
  - `StudioState.init()` 对 `defaultTokens` 的注入在 `if (rememberToken)` **之外**无条件执行，即使用户关闭“记住令牌”，令牌也会被装入内存并参与请求；
  - `Samples.emptyProject()` 又把开发者的内网设备地址（`192.168.1.6` / `192.168.1.17`）写进每个新工程，首次启动会自动向这些地址发起连接；
  - Android 端令牌以明文写入 `filesDir`（虽已从云备份排除），桌面端仅靠文件权限 600 保护。
- **影响**：任何能拿到源码/安装包且处于相应局域网的主体，可直接用这些令牌调用设备侧 MCP（包括脚本运行等能力）；普通用户首次启动也可能把开发者的令牌发到同网段的陌生设备。
- **建议**：
  1. 立即从源码删除 `defaultTokens`，并**轮换**这 4 个令牌（视为已泄露）；
  2. 预置设备只保留地址（或干脆不预置），令牌改为用户显式导入/本地配置；
  3. 清理 git 历史中的令牌（`git filter-repo` 或至少确认后续提交不再包含）；
  4. 若产品确实需要“开箱即用”，改为首次启动引导用户填写，而不是内置真实凭据。

#### H2. 导入器按 `;` 切分时不识别行尾 `//` 注释，注释里的代码会被当成积木执行【已核验】

- **位置**：`shared/src/commonMain/kotlin/com/autojs6/studio/importer/ScriptImporter.kt:220`（切分调用）、`279-330`（`splitTopLevelStatements`）；整行注释识别在 `104`、`208`
- **问题**：`splitTopLevelStatements()` 只在引号和括号内跳过 `;`，完全不识别 `//` 行注释；而整行注释的判断 `commentLine.matchEntire(line)` 只对**整行**以 `//` 开头的行生效。因此一行“语句 + 行尾注释 + 分号”会被切开，注释后半段被当成独立语句。
- **最小复现**：
  ```js
  log("done"); // 结束; exit();
  ```
  切分结果：
  1. `log("done");` → 映射为「日志」积木；
  2. ` // 结束;` → 无法映射，进 raw；
  3. ` exit();` → 被 `mapStatement` 识别为「结束脚本」积木。
  最终导入的工程会在日志之后**真的执行 `exit()`**。同理 `// note; back();` 会真的按返回键，`// TODO; toast('x')` 会真的弹 Toast，`// a; someCall()` 会作为 rawJs 执行。
- **影响**：导入真实脚本时静默改变控制流，属于正确性缺陷；现有 `ScriptImportTest` 用 token 集合比较且会先过滤 `//` 开头的行，覆盖不到该场景。
- **建议**：在 `splitTopLevelStatements` 中识别 `//`（到行尾）与 `/* */`；或在遇到行内 `//` 时整行不再切分。补充回归测试：`log("a"); // x; exit();` 导入后不得出现 `exitScript` 积木。

#### H3. 每键入一个字符 → 全量 JSON 序列化 + fsync + 两次 CodeGen + 逐行正则，全部在 UI 线程【已核验】

- **位置**：
  - 输入回调：`shared/.../ui/canvas/CanvasPanel.kt:531,539,583,635,744`（`onValueChange = { repo.updateParam(...); onCommit() }`）
  - `ProjectRepo.updateParam`：`store/ProjectRepo.kt:422-434`（字段切换时 `snapshot()` 全量序列化，然后 `save()` 再序列化一次）
  - `ProjectRepo.save`：`store/ProjectRepo.kt:160-178`
  - `AtomicFiles.write`：`model/AtomicFiles.kt:20-39`（写临时文件 + `flush()` + `fd.sync()` + 复制旧文件为 `.bak` + `ATOMIC_MOVE`）
  - `StudioState.commit` / `refreshCode`：`ui/StudioState.kt:854-859`、`836-844`（`CodeGen.code` 调用两次，`marked.split('\n').map { Regex(...) }` 每行新建正则）
- **问题**：整条链路同步跑在 Compose Main 线程。`AtomicFiles.write` 每次保存实际产生约 2 倍文件写入 + 一次 `fsync`，而 `ScaleTest` 的磁盘基准用的是 `File.writeText`，**低估了真实保存成本**。
- **影响**：工程稍大或脚本较长时，打字明显卡顿、输入法丢字；Android 主线程 fsync 有 ANR 风险。多行 `rawJs` 编辑时最严重。
- **建议**：
  1. 输入期间只更新内存状态，保存做 300–500ms 防抖或失焦提交（`Fields.kt` 已有 `onEditingFinished` 可用）；
  2. 序列化、写盘、`Diagnose.scan` 移到 `Dispatchers.Default/IO`；
  3. `CodeGen.code` 每次 commit 只算一次并复用；
  4. `Regex` 提为文件级常量；
  5. 补一个使用真实 `AtomicFiles.write` 的性能基准，替换/补充 `ScaleTest`。

#### H4. MCP 会话与地址竞态：`initialize` 不校验 epoch、401 不校验 epoch、共享客户端被并发改地址/令牌【已核验】

- **位置**：
  - `McpClient.initializeLocked`：`bridge/McpClient.kt:514-553`（拿到响应后直接改 `protocolVersion`、向当前 `url` 发 `notifications/initialized`、`ready = true`、`epoch++`，**没有校验发送时的 epoch/url**）
  - 401 分支：`bridge/McpClient.kt:314-324`（直接 `ready = false; sessionId = ""`，没有 `epochAtSend == epoch` 保护）
  - 共享客户端被改地址/令牌：`bridge/DualMcpGateway.kt:386-394`（每次 `call` 都 `client.setUrl` / `client.setAuth`）
  - 自动发现复用共享客户端且失败不恢复：`ui/StudioStateWorkbench.kt:960-1011`
- **问题 A（initialize 竞态）**：用户在“连接/Ping”握手期间切换设备或修改地址，`setUrl` 会把 `epoch` 前移并置 `ready=false`；但旧设备的 initialize 响应回来后，`initializeLocked` 不检查 epoch，仍会用旧设备的协议版本、向**新设备**发 initialized 通知，并把 `ready` 重新置真。下一次 `tools/call` 可能带着错误协议头/空 session 发往新设备，表现为莫名的 400/HTTP_ERROR，或命令发到非预期设备。
- **问题 B（401 竞态）**：请求发往设备 A 后用户切到 B 并完成握手；A 的旧请求此时返回 401，会把 B 的 `sessionId`/`ready` 清掉。
- **问题 C（共享客户端串台）**：`McpClient` 的 `url`/`authHeader`/`sessionId` 是全局单值，`post()` 分别读取（`McpClient.kt:186-196`），三者不是原子快照。`DualMcpGateway.call()` 每次按参数改共享客户端；两个并发调用（工具页在 `Dispatchers.Default`、自动发现/界面在 Main）交错时，A 请求可能带着 B 的 Authorization/session 发到 A 的地址。`autoDiscoverLocalServices` 在没找到服务时只更新界面 `proxyUrl`，**不恢复** `bridge` 的 url/auth/session，之后 picker/audit 的下一次请求可能发到 `127.0.0.1:9127`。
- **建议**：
  1. `initializeLocked` 在发送前快照 `(epoch, url)`，响应后仅当两者未变时才更新协议版本、发通知、置 `ready`；否则丢弃并抛可重试错误；
  2. 401 分支同样加 `epochAtSend == epoch` 保护；
  3. 按 endpoint 维护 `McpClient` 实例（`Map<url, client>`），或把 `(url, authHeader, sessionId)` 做成不可变快照，`post()` 入口一次读取并只使用该快照；
  4. `autoDiscoverLocalServices` 使用一次性客户端，或在 finally 中恢复原 url/auth/session。

---

### 中优先级

#### M1. 模拟器缺少 `compass` 与 `notifications` 存根，新积木在本地运行必崩【已核验】

- **位置**：`runtime/SimRuntime.kt:350-397`（`nodeObject` 没有 `compass`）；`catalog/Catalog.kt:286-295`（`clickNode` 生成 `_anchor.compass("p2")`）；`catalog/Catalog.kt:388`（`pressKey` 生成 `notifications();`）；`SimRuntime.kt:436-594`（未安装 `notifications`）
- **问题**：
  - 任一「点击控件」积木把「相对路径」填成 `p2`，本地模拟运行会报 `TypeError: _anchor.compass is not a function`；
  - 「按键=通知栏」生成 `notifications()`，模拟器没有该全局函数，报 `ReferenceError: notifications is not defined`。
- **影响**：新功能（工作树中刚加入的 `compass`/`notifications`）在模拟器里完全不可用，用户会以为积木坏了。
- **建议**：给 `nodeObject` 增加 `compass` 存根（返回 null/自身），并在 `installDeviceAndApp` 补 `notifications` 存根；生成代码也可加 `typeof _anchor.compass === 'function'` 守卫（`Aj6KitRuntime` 已有类似守卫）。

#### M2. `RunControl` 被模拟器兜底分支 `cancel()`，测试运行会连锁跳过后续用例【已核验】

- **位置**：`runtime/SimRuntime.kt:144-166`（`control.cancel()` 在“超出预算 + GRACE 仍未返回”分支）；`runtime/Runner.kt:36-58`（`runTests` 对所有用例复用同一个 `control`，每轮开头检查 `control.cancelled`）
- **问题**：某个用例卡在原生代码（如灾难性回溯正则）触发兜底 `control.cancel()` 后，共享 `RunControl` 永久为 cancelled，**其余用例全部被跳过**并报“已手动停止”，而不是各自计时运行。
- **建议**：兜底分支改用运行时内部标志（不要污染调用方的 `RunControl`），或 `runTests` 每个用例新建 `RunControl`（只把用户“停止”信号单独传递）。

#### M3. 批量插入积木没有 undo 快照，无法撤销【已核验】

- **位置**：`store/ProjectRepo.kt:469-494`（`addBlocksAtScopeEnd` / `insertBlocksBeforeKitFinish` 内部不 `snapshot`）；调用方 `ui/StudioStateDevice.kt:779`（`autoAppendStep`）、`ui/StudioStateWorkbench.kt:1206`（`autoGenerateRequestFromTraffic`）均未补 `snapshot`
- **对比**：`ui/StudioStateAi.kt:507`（录制生成）在调用前有 `repo.snapshot("录制生成积木")`，说明这是遗漏而非设计。
- **影响**：用户“追加下一步”或“按抓包生成请求”后无法用撤销回退，只能手动删除。
- **建议**：把 `snapshot` 放进这两个 repo 方法内部（与 `addBlock` 一致），或在两个调用方补齐。

#### M4. 退出分步全屏 / 切换到其它面板不会取消 `stepperJob`，后台仍会操作手机【已核验】

- **位置**：`ui/StudioState.kt:785-787`（`exitStepFullscreen()` 只置 `stepFullscreen = false`）；`ui/StudioState.kt:818-823`（`showPane()` 不取消 `stepperJob`）；`ui/StudioState.kt:928-931`（`launchStepper` 注释明确“关闭面板必须取消”）；`ui/panes/StepGuidePane.kt:84-91`（`BackHandler` → `onExit`）
- **问题**：`closeOverlay()` 会取消 `stepperJob`（`StudioStateAi.kt:303-313`），但 `exitStepFullscreen()` 和 `showPane()` 不会。用户点“点击节点”进入最长 12s 的轮询等待后按返回键/切到其它 pane，协程继续对手机执行点击/轮询，`stepBusy` 保持 true，返回后 UI 卡在忙碌态。
- **建议**：在 `exitStepFullscreen()`、`showPane()`（离开 DEVICE/STEP 时）以及 `StepGuidePane` 的 `DisposableEffect.onDispose` 中 `stepperJob?.cancel()` 并复位 `stepBusy`；`launchStepper` 可加 generation token，避免旧 job 的 `finally` 覆盖新 job 的忙碌态。

#### M5. LLM 提炼只脱敏抓包/设备状态，`goal`/`workflowName` 等自由文本原样发往云端【已核验】

- **位置**：`ai/LlmClient.kt:124-127`（只对 `proxypinTraffic`/`autojsState` 做 `Redaction`）；`ai/LlmClient.kt:486-497`（`buildUserPrompt` 直接拼 `goal`、`workflowName`、`appPackage`、`fallbackKeywords`）
- **问题**：用户输入的“目标描述”和项目名未经脱敏就进入发往 Gemini/OpenAI 兼容端点的请求体。用户很可能在 `goal` 里粘贴令牌、手机号、Cookie 或接口示例。
- **建议**：对 `goal`/`workflowName`/`appPackage`/`fallbackKeywords` 也跑 `Redaction.redactTextPatterns(..., allowTruncate = false)`，或在 `buildUserPrompt` 入口对整段 prompt 统一脱敏。

#### M6. 脱敏/导出密钥扫描漏掉“无前缀高熵令牌”（正是本应用自己的令牌格式）【已核验】

- **位置**：`security/Redaction.kt:158-167`（`EXPORT_FORBIDDEN_SECRET_PATTERNS` 只认 `AIza`/`sk-`/`gh*`/`AKIA`/JWT/`Bearer` 前缀）；`shared/src/jvmMain/.../bridge/DesktopMcpServer.kt:215-277`（`studio_get_project` / `studio_generate_code` 的字符串脱敏）
- **问题**：`AppConfig.defaultTokens` 这类 40 位无前缀字母数字令牌不匹配任何现有正则。若用户把设备令牌/自定义密钥写进 `rawJs`、TEXT 参数或注释，`studio_get_project` 会原样回传给 AI，导出时也不会拦截。
- **建议**：补充高熵/固定长度（32–64 位 base64url、无分隔符）检测；把当前 `authMap()` 的值做精确匹配脱敏；`DesktopMcpServer.redactStrings` 改为携带父键名（键名敏感则整值脱敏）。

#### M7. 网关把超时硬压到 ≤30s，与设备侧长工具（`script_run` 60s）不一致【已核验】

- **位置**：`bridge/DualMcpGateway.kt:348`（`opts.timeoutMs.coerceIn(300L, 30_000L)`）；`ui/StudioStateTools.kt:109-123`（未传 `timeoutMs`，用默认 10s）；对比 `bridge/McpClient.kt:655-663`（`runScript` 用 70s）
- **问题**：工具模块可以选择 `script_run`，但网关调用默认 10s、上限 30s；客户端先超时，设备上的脚本仍在跑，用户重试会重复执行（点击/上报重复）。
- **建议**：按工具名给默认超时（`script_run`/`screen_capture`/`app_list` 等），允许 `opts.timeoutMs` 超过 30s；超时后提示“设备可能仍在执行”，或调用 `script_stop`。

#### M8. 项目加载/树操作深递归，无深度上限，深嵌套工程会 `StackOverflowError`【已核验结构，场景待复现】

- **位置**：`model/TreeOps.kt:28-91`（`walk/find/replace/remove/count/cloneBlock/subtreeIds` 全部递归）；`store/ProjectRepo.kt:127-152`（`normalizeProject` 的 `fix()` 递归）；`store/ProjectRepo.kt:115` 附近（`normalizeProject(parsed)` 在 `load()` 的 `try` 之外）
- **问题**：手写/外部导入一个约 5000+ 层嵌套的 `.a6proj.json`，`json.decode...` 或 `normalizeProject` 都可能抛 `StackOverflowError`；`load()` 的 `catch (e: Exception)` 捕不到 `Error`，会直接冒到全局异常处理器。运行/编辑时的 `TreeOps.find` 同样会崩。
- **建议**：`normalizeProject` 纳入 `load()` 的 try 并显式捕获 `StackOverflowError`；`TreeOps` 改为显式栈迭代，或在导入/加载时加深度上限（导入器已有 32 层上限，项目文件加载也应加）。

#### M9. 模块名冲突 / `Kit`/`$kit` 保留名只在诊断面板报错，不阻止生成与运行【已核验】

- **位置**：`diagnose/Diagnose.kt:215-224`（模块名清洗后冲突报 `ERROR`）；`diagnose/Diagnose.kt:183-188`（`Kit`/`$kit` 保留名报 `ERROR`）；`catalog/CodeGen.kt:88-93`（仍用 `Js.moduleName(m.name)` 生成同名函数）；`ui/StudioStateRun.kt` 的 `run()` 不检查诊断结果
- **问题**：两个模块名清洗后相同（如 `Foo-Bar` 与 `Foo Bar`）会生成两个同名 `function mod_Foo_Bar`，后声明覆盖先声明，`moduleCall` 静默执行错误模块；用户把变量/函数命名为 `Kit`/`$kit` 会与运行时声明冲突，整段脚本编译失败。诊断面板虽然报 ERROR，但“运行/导出”仍照常生成坏代码。
- **建议**：在 `CodeGen.code()` 入口检测模块名冲突/保留名并抛错（或自动改名），或在 `run()`/`export` 前拦截 `ERROR` 级诊断；至少给用户一个“仍有错误，确定要运行吗？”的确认。

#### M10. 地址/令牌输入逐字符落盘、重置会话【已核验】

- **位置**：`ui/StudioStateWorkbench.kt:1250-1277`（`updateBridgeUrl`）、`1279-1287`（`updateBridgeToken`）；`ui/panes/OtherPanes.kt:523,531-538`（`InlineField` 的 `onValueChange`）
- **问题**：`InlineField` 每个按键都调用 `updateBridgeUrl`/`updateBridgeToken`。URL 主机/端口变化时会清空已保存 token、弹 toast、`repo.updateBridgeUrl`（内部 `save()`）、再 `persistBridgeConfig()`（第二次落盘）；token 每个字符都会 `setAuthFor`（`ready=false; sessionId=""; epoch++`）+ `persistTokens`（写密钥文件）。输入一个长 URL/token 会触发十几次同步写盘与 MCP 会话重置。
- **建议**：URL/token 输入用本地 `remember` 状态 + `onEditingFinished`/防抖提交；提交时只处理一次地址变更与令牌校验。

#### M11. 脚本导入在 Main 线程执行且无大小上限【已核验】

- **位置**：`ui/StudioStateAi.kt:174-198`（`importScript` 用 `scope.launch`，`scope` 是 `Dispatchers.Main`）；`importer/ScriptImporter.kt:170` 起（逐行跑 14 条正则）
- **问题**：导入一个几 MB 的压缩/混淆 `.js`（或超长单行）会卡住整个 UI 直到导入完成；`importProject` 的 `FlowIrImporter.tryImport` 同样在主线程解析整份 JSON。
- **建议**：`withContext(Dispatchers.Default)` 执行导入；加文件大小/行数上限，超限提示。

#### M12. `addModule` 不清理跨作用域选中；`removeBlock` 不校验作用域【已核验】

- **位置**：`store/ProjectRepo.kt:501-511`（`addModule` 直接改 `_scopeState`，不重置 `_selectedState`）；`store/ProjectRepo.kt:414-420`（`removeBlock` 不检查 id 是否在当前 scope）
- **问题**：`addModule` 后 `selectedId` 可能仍指向旧 scope 的块，参数编辑会静默无操作；`removeBlock` 对不在当前 scope 的 id 仍会 `snapshot` + `save`，但树没变。
- **建议**：`addModule` 后 `_selectedState = null`（或选中新模块）；`removeBlock` 返回是否真正删除，未命中时不记录 undo/不保存。

#### M13. Compose 组合期写状态【已核验】

- **位置**：`ui/StudioApp.kt:159`
- **问题**：`if (state.pane == Pane.DEVICE) state.showPane(Pane.RUN)` 在 composable 函数体内直接写 snapshot state，属于 backwards write，会触发额外重组与运行时告警。
- **建议**：改为 `LaunchedEffect(state.pane) { ... }` 或 `SideEffect`；更彻底地把“DEVICE 默认跳 RUN”放到导航层/初始化。

#### M14. `initializeLocked` 不校验响应 `id`/`result`，畸形回包也会标记为已就绪【已核验】

- **位置**：`bridge/McpClient.kt:529-552`
- **问题**：`rpcOnce` 会校验 `id` 并拒绝“既无 result 也无 error”的响应（`McpClient.kt:498-504`），但 `initializeLocked` 只检查 `error`，`result` 为 null 时仍 `postNotification` 并 `ready = true`。任何 `{"jsonrpc":"2.0","id":N}`（无 result）都会被当作握手成功。
- **建议**：校验 `obj["id"]` 与本请求 id 一致且 `result` 为非空对象后再置 `ready`。

#### M15. 网络错误消息把原始异常文本拼进提示，可能带出 URL 查询串中的凭据【已核验】

- **位置**：`bridge/McpClient.kt:232-241`（`detail = e.message`）、`457-459`（`networkMessage` 只对 `target` 做 `redactUrl`，`detail` 原样拼接）
- **问题**：Ktor 异常消息常包含完整 URL（如 `Connect timeout ... [url=http://host/mcp?token=abc]`）。若用户把令牌放在查询串里，超时后凭据会出现在界面日志/toast 与网关 `errorMessage`。
- **建议**：对 `detail` 也执行 `redactUrl`（并剥离 `?query`/userinfo），或只保留异常类名 + 简短原因；网关 `errorMessage` 统一脱敏。

---

### 低优先级

| # | 位置 | 问题 | 建议 |
|---|---|---|---|
| L1 | `runtime/SimRuntime.kt:589-593` | `random()` 用 `(from until maxOf(from+1, to))`：真机 `random(1,10)` 含 10，模拟器只能到 9；`random(5,5)` 得到空区间抛 `NoSuchElementException`；`from+1` 在 `Int.MAX_VALUE` 溢出 | 按 AutoJs6 语义返回闭区间 `[from, to]`，`to < from` 明确报错 |
| L2 | `diagnose/Diagnose.kt:157-160` | `kitBoot` 只检查 `it.scope != "主程序"`，不检查 `ancestors`；放进 `funcDef`/`threadStart` 时 `$kit` 是函数局部变量，诊断不报错，顶层 `$kit.guard()` 会 `ReferenceError` | 用 `ancestors` 判断 `kitBoot` 是否位于 `funcDef`/`threadStart` 内并报 ERROR |
| L3 | `importer/ScriptImporter.kt:115-167,279-330` | 扫描/切分不识别正则字面量：`/a;b/` 会被按 `;` 切开，`/'/` 会被当成字符串起点，导致括号/引号计数错乱 | 识别正则字面量，或对含 `/` 的可疑行整行保留为 raw |
| L4 | `runtime/ScriptableHarness.kt:21-34` + `SimRuntime.kt:169-181` | 同一测试调用两次 `$run()` 会在同一 scope 重复 `evaluateString` 主程序，顶层 `let` 触发 `redeclaration of let` | `$run` 用新的子 scope，或主程序包成函数只执行一次 |
| L5 | `importer/FlowIrImporter.kt:46-58` | `runCatching { ... }.getOrNull()` 吞掉一切异常（含 OOM/StackOverflow），IR 解析失败会静默回退成普通 JS 导入 | 区分“不是 IR”和“IR 解析失败”，后者向上报告 |
| L6 | `catalog/CodeGen.kt:103` + `Diagnose.kt:215-225` | 模块 `args` 非法时被 `Js.paramList` 静默丢弃，诊断从不检查 `StudioModule.args`，运行时可能 `ReferenceError` | 在 Diagnose 中对 `m.args` 复用 `isJsIdentifierList` 报警 |
| L7 | `store/ProjectRepo.kt:127-152,160-178` | `load()` 把 `lastSavedJson` 设为**归一化后**的 JSON；若 `normalizeProject` 改了 id/模块引用，`save()` 因 `encoded == lastSavedJson` 跳过写盘，归一化结果不会持久化 | `lastSavedJson` 设为原始 `raw`（或 null），让首次保存写入归一化结果 |
| L8 | `androidApp/build.gradle.kts:30` | `versionCode = 6` 与 `versionName`（来自 gradle 属性）分离，靠注释提醒同步，容易漏 | 从版本号推导 `versionCode`（如 semver → 整数），或在 CI 校验两者同步 |
| L9 | `androidApp/build.gradle.kts:65` | release `isMinifyEnabled = false`，包体偏大、符号未混淆 | 视需要开启 R8，并配置 keep 规则（Compose/Ktor/Rhino） |
| L10 | `androidApp/.../MainActivity.kt:190-212` | 只使用 `dynamicLightColorScheme`，系统深色模式下仍给浅色动态配色 | 按 `isSystemInDarkTheme()` 选择 `dynamicDarkColorScheme`，或明确产品只支持浅色 |
| L11 | `catalog/BlockDef.kt:155`、`CodeGen.kt:120`、`TreeOps.kt:21`、`Diagnose.kt:279/285`、`Catalog.kt:825` | 若干无调用方的死代码；`model/Time.kt` 与 `platform/Clock.kt` 两套时钟抽象并存 | 清理死代码，统一时钟抽象 |
| L12 | `shared/src/jvmTest/.../ScaleTest.kt:42-44` | 磁盘基准用 `tmp.writeText(json)`，不是真实的 `AtomicFiles.write`（fsync + .bak + rename），低估每键保存成本 | 用 `AtomicFiles.write` 做基准，或直接测 `repo.save()` 端到端 |

---

## 5. 测试覆盖评估

### 5.1 现状

- `shared/src/jvmTest`：44 个测试类、**296 个 `@Test`**，覆盖代码生成、导入、选择器、存储安全、SSRF、SSE、撤销合并、运行控制、规模、护栏、模块响应式等。
- `androidApp/src/androidTest`：1 个 instrumentation 测试类（`FloatingControlServiceTest`，3 条路径），覆盖悬浮窗权限授予/撤销、`addView` 失败。
- CI（`.github/workflows/ci.yml`）会跑 `:shared:jvmTest`、legacy-web 的 Node 测试、Android debug APK、桌面 MSI/portable、Linux 编译与单测。

### 5.2 覆盖较好的部分

- 纯逻辑层（`CodeGen`、`ScriptImporter`、`PickerLogic`、`TreeOps`、`ProjectRepo`、`Redaction`、`UrlSecurity`、`SseFrames`）测试较扎实。
- 关键回归有对应测试：存储损坏保护（`StorageSafetyTest`）、SSE 通知帧（`ReviewFixTest`）、MCP 会话代数（`McpSessionEpochTest`）、撤销合并（`UndoCoalesceTest`）、悬浮条状态（`FloatingBarStateTest`）。
- 有 `GeneratedSyntaxTest` 用 Rhino 实际解析生成代码，能挡住语法级回归。

### 5.3 明显缺口

1. **`StudioState` / Compose UI 几乎无测试**：6,185 行的状态层没有单元测试，面板/浮层的交互只能靠人工冒烟。
2. **网络集成测试不足**：`McpClient` 只有 SSE 解析与会话代数的局部测试，没有 mock HTTP 服务端覆盖 initialize/401/404/超时/SSE 通知帧的完整链路；`LlmClient` 只有模型列表测试。
3. **本次发现的高风险点没有回归测试**：
   - 导入器行尾注释分号（H2）；
   - 模拟器 `compass`/`notifications` 存根（M1）；
   - `RunControl` 跨用例污染（M2）；
   - 批量插入撤销（M3）；
   - `initialize` epoch 竞态（H4）。
4. **`ScaleTest` 的基准对象不是真实保存路径**（L12），给出的“不需要防抖”结论缺乏说服力。
5. **Android 侧只有悬浮服务的 instrumentation 测试**，Activity/ViewModel/SAF 文件读写、配置变更后的状态保持没有自动化覆盖。

### 5.4 建议

- 为每个高/中优先级 bug 补一个最小回归测试（尤其是 H2、M1、M2、M3、H4）。
- 引入一个轻量 mock MCP HTTP server（可用 JDK `HttpServer`，已有 `DesktopMcpServer` 可复用），覆盖 initialize/401/404/SSE/超时。
- 给 `StudioState` 抽出可注入的 `BridgeApi` 等接口后，补状态机级测试（运行/停止、连接/断开、面板切换、取消）。
- 用真实 `AtomicFiles.write` 重写规模基准，或直接用 `ProjectRepo.save()` 测端到端耗时。

---

## 6. 改进建议（按优先级）

### 高优先级（建议本周处理）

1. **移除并轮换硬编码令牌**（H1）：删除 `AppConfig.defaultTokens`，清理 git 历史，预置设备只保留地址；首次启动改为引导用户填写。
2. **修复导入器注释切分**（H2）：`splitTopLevelStatements` 识别 `//` 与 `/* */`；补回归测试。
3. **把保存/代码生成移出 UI 线程**（H3）：输入期间只更新内存，防抖 300–500ms 保存；`AtomicFiles.write`、`CodeGen.code`、`Diagnose.scan` 放到 `Dispatchers.Default/IO`；`CodeGen` 每次 commit 只算一次。
4. **修复 MCP 会话竞态**（H4）：`initializeLocked` 校验 `(epoch, url)`；401 分支加 epoch 保护；按 endpoint 隔离客户端或使用不可变快照；自动发现使用一次性客户端。

### 中优先级（2–4 周）

5. 补齐模拟器存根（M1：`compass`、`notifications`），并给新积木加生成守卫。
6. `RunControl` 不被模拟器兜底分支污染（M2）。
7. 批量插入补 `snapshot`（M3），统一 repo 方法的撤销语义。
8. `stepperJob` 在退出全屏/切面板时取消（M4）。
9. LLM 自由文本脱敏（M5）；补充高熵令牌检测（M6）。
10. 网关按工具名设置超时（M7）。
11. 深递归改为迭代或加深度上限（M8）。
12. 模块名冲突/保留名在 CodeGen 入口拦截（M9）。
13. URL/token 输入改为失焦/防抖提交（M10）。
14. 导入移到后台线程并加大小上限（M11）。
15. `addModule` 清选中、`removeBlock` 校验 scope（M12）。
16. 组合期写状态改为 `LaunchedEffect`（M13）；`initialize` 校验 id/result（M14）；错误消息 detail 脱敏（M15）。

### 低优先级（随迭代清理）

17. `random()` 闭区间语义（L1）；`kitBoot` 祖先诊断（L2）；导入器正则字面量（L3）；`$run` 作用域（L4）；`FlowIrImporter` 异常分类（L5）；模块 args 诊断（L6）；`lastSavedJson` 归一化持久化（L7）。
18. `versionCode` 自动推导（L8）；release 开启 R8（L9）；Android 深色动态配色（L10）；死代码/时钟抽象清理（L11）；`ScaleTest` 基准修正（L12）。

### 架构层面的中长期建议

- 把 `StudioState` 按 `DeviceState` / `StepState` / `AiState` / `WorkbenchState` / `RunState` 拆成独立协作者类，通过接口注入；`StudioState` 只做组合根。
- 把 `ProjectRepo` 的 Compose 依赖抽掉（用普通 `StateFlow` 或回调），让 `store` 成为纯 Kotlin 领域层。
- 将 `shared` 拆成 `core`（model/store/catalog/runtime/security）与 `ui`（Compose），用 Gradle 模块边界强制分层。
- 用 `Platform` 暴露 `isAndroid`/`packageName` 等能力，替代 `platform.name == "android"` 与硬编码包名。

---

## 7. 已核对、未发现问题的部分（供对照）

以下部分经代码走查确认设计正确，未列入问题清单：

- **`DesktopMcpServer` 边界防护**：只绑定 `127.0.0.1`；校验 `Host`；拒绝任何 `Origin`；常量时间比较 Bearer；强制 `application/json`；1MB 请求体上限；补丁通过 `mutateProjectSync` 串行化。
- **SSRF 防护**：`followRedirects = false`；`UrlSecurity` 对 userinfo、非标准 IPv4、IPv4-mapped IPv6、云元数据、DNS 解析后地址的处理正确；`validateEndpointUrlResolved` 能拦截解析到元数据的域名。
- **SSE 读取**：`preparePost { }.execute { }` 保证连接在块结束时释放；`readFirstSsePayload` 有 `withTimeout` + `finally { channel.cancel(null) }`；`SseFrames` 能跳过通知帧。
- **原子写入**：临时文件 + `fd.sync()` + `.bak` + `ATOMIC_MOVE`，崩溃/断电不会留下半写 JSON。
- **Rhino 沙箱**：`setClassShutter { false }` 拒绝所有 Java 类；`maximumInterpreterStackDepth` 限制递归；指令观察器支持停止/超时；`Context.enter()/exit()` 配对（含嵌套 `$run()` 的 outer-frame 处理）。
- **字符串/标识符转义**：`Js.quote` 处理引号、反斜杠、控制字符、U+2028/2029；`commentSafe` 处理 CR/LF 与 `*/`；`generateBlock` 拦截非法标识符参数。
- **存储安全**：项目解析失败/结构不完整时备份原内容并设置 `saveBlockedReason`，`save()` 拒绝写盘；Android 备份规则排除了令牌文件。

---

## 8. 审查方法与限制

- 本次为**静态审查**，未执行 `./gradlew` 构建/测试；结论基于源码、调用链与既有测试清单。建议在合并前跑一遍 `:shared:jvmTest` 与 `:androidApp:assembleDebug`。
- 工作树包含未提交改动（24 个文件），本报告对当前工作树负责；部分问题（`compass`/`notifications` 存根、批量插入撤销）与这些改动直接相关。
- 历史报告 `review/代码审查_2026-12-02.md` 已将“硬编码令牌”列为 P1 并注明“迁移待用户决定”；本次再次列为 H1，因为当前代码仍未移除，且远端为 GitHub 仓库。
- 未对 `legacy-web` 做深入审查（不参与 Gradle 构建，仅作为代码生成/导入的对照实现）。

---

*报告生成：2026-12-06 · 审查范围：shared / desktop / androidApp（当前工作树）*
