# 桥接 / 设备 / 抓包 AI 文案 × 代码行为 匹配审查（task-3）

> 一句话结论：桥接主干（端口/地址约定、`initialize → notifications/initialized → tools/call`、SSE 注释帧、keep-alive、device_info 嵌套、401/空响应翻译、工具中文名）与代码基本一致，README「四个真实 bug」确实都按要求修好了；但仍有 **3 条中等问题**（超时提示未覆盖「插件开关/局域网开关」、令牌「默认只存内存」与默认落盘相反、README 承诺的 `ui_dump` 超限提示未实现）与 **4 条低等问题**（McpToolLabels 通用参数说明多处张冠李戴、encoding 只能 utf-8 说法不准、README「两件事」实为三条、AiTrafficPane 注释称大模型链路已移除但代码仍在）。共 **7 条**问题：**高 0 / 中 3 / 低 4**。

审查依据：`bridge/`（`McpClient.kt`、`DualMcpGateway.kt`、`McpToolLabels.kt`、`McpConfigParser.kt`、`McpImportCheck.kt`、`ProxyPinBridge.kt`、`ProxyPinImport.kt`、`ProxyPinFlow.kt`、`BridgeTypes.kt`）、`ui/StudioStateDevice.kt`、`ui/StudioStateBridgeConfig.kt`、`ui/StudioStateAi.kt`、`ui/AiTrafficPane.kt`（并顺带核对了被这些文案引用的 `StudioState.kt` / `StudioStateWorkbench.kt` / `StudioStateProject.kt` / `panes/OtherPanes.kt`）与 `README.md` 的「真机桥接」「为什么以前一次都没连上（四个真实 bug）」「与 AutoJs6 6.8.0 的实测对齐」章节。只读核对，未改动任何源码；工具中文名对照本会话实际可用的 autojs6 / ProxyPin MCP 工具清单。

---

## 中（3 条）

### 中-1｜连接超时（TIMEOUT）提示没有覆盖 README 点名的「MCP 插件开关 / 允许局域网连接」，排查方向仍会跑偏
- **严重度**：中（文案承诺 vs 实际提示）
- **文件:行**：`README.md:239`、`README.md:275`；`shared/src/commonMain/kotlin/com/autojs6/studio/bridge/McpClient.kt:411-420`；`shared/src/commonMain/kotlin/com/autojs6/studio/ui/StudioStateWorkbench.kt:988-1003`（TIMEOUT 分支在 `:993`）
- **原文引用**：
  - `README.md:239`「AutoJs6 → **插件** → MCP Server 的开关必须是**打开**的（关着时端口可能还残留监听，连接会超时）。」
  - `README.md:275`「现在分别提示…「检查插件开关 / 局域网开关」。」
  - `McpClient.kt:414-416`（label=手机 AutoJs6 的 TIMEOUT 文案）「端口在听却不应答，通常是 手机 AutoJs6 主线程被占满（正在跑的录制脚本、无障碍查询卡住）。处理：在手机上按音量下键停掉录制脚本，或从 AutoJs6 停止全部脚本，再重启 MCP Server 后重连。」
  - `StudioStateWorkbench.kt:993`「TIMEOUT -> 手机端口在听但不应答：多半是录制脚本或无障碍查询占住了 AutoJs6 主线程。在手机上停止脚本、重启 MCP Server 后重连。」
- **实际行为/证据**：`describeBridgeFailure` 是全 UI 连接失败（`StudioStateDevice.kt:127` 的 `connectDevice`）用的翻译函数；其 `TIMEOUT` 分支与 `McpClient.timeoutMessage` 都只把原因归到「主线程被占/录制脚本」，全程没有出现「MCP Server 开关」或「允许局域网连接」。而 README 明确说「插件开关关着 → 连接会超时」。于是按 README 最容易踩的「忘了开插件/局域网」场景，用户拿到的却是「去停脚本、重启 MCP Server」，无法回到真正要检查的开关。
- **为什么不一致**：README 把「插件关→超时」列为主因，并承诺超时类提示要引导检查插件/局域网；代码的超时提示只覆盖了另一个原因（主线程占用），漏掉了最常见的那一个。
- **建议**：在 `timeoutMessage`/`describeBridgeFailure` 的 TIMEOUT 分支前加一句「先确认 MCP Server 开关已打开、『允许局域网连接』已打开」，再给「主线程被录制脚本占住」的处理；或按 README 的场景拆分文案。

### 中-2｜令牌「默认只存内存 / 开启开关后保存」与代码默认 `rememberToken=true` 首启即落盘相反；源码 `AppConfig` 还内置了真机令牌
- **严重度**：中（文案 vs 行为，涉及凭据落盘预期）
- **文件:行**：`README.md:179`、`README.md:247`、`README.md:48-49`；`shared/src/commonMain/kotlin/com/autojs6/studio/ui/panes/OtherPanes.kt:738`；`shared/src/commonMain/kotlin/com/autojs6/studio/ui/StudioState.kt:500`、`:538`；`shared/src/commonMain/kotlin/com/autojs6/studio/ui/StudioStateWorkbench.kt:1091-1097`；`shared/src/commonMain/kotlin/com/autojs6/studio/config/AppConfig.kt:29-34`
- **原文引用**：
  - `README.md:179`「令牌默认只在内存，可勾选记住（写本机存储）。」
  - `README.md:247`「令牌走 `Authorization: Bearer`，默认只存内存。」
  - `OtherPanes.kt:738`「令牌（可选，开启下方开关后自动保存在本机）」（暗示默认不保存）
  - `README.md:48-49`「…令牌也不该进仓库。」
- **实际行为/证据**：`StudioState.kt:500` `rememberToken = platform.readTextFile(rememberMarkerPath()) != "0"` —— 首次安装标记文件不存在（读回 null）时结果为 `true`，即默认开启「记住」。`StudioState.kt:538`（init 内）无条件调用 `persistTokens()`；`StudioStateWorkbench.kt:1092-1097` 的 `persistTokens()` 在 `rememberToken` 为真时把整张 `bridge.authMap()` 写入 `tokenPath()` 文件。因此**开箱即默认把令牌落盘**，界面上「记住本机令牌与密钥」开关默认也处于开。另 `AppConfig.kt:29-34` 的 `defaultTokens` 直接硬编码了四台设备（一加/魅族 AutoJs6 与 ProxyPin）的 Bearer 令牌（值在本环境已被脱敏替换），与 README「令牌也不该进仓库」相反。
- **为什么不一致**：文档两处 + 界面提示把「默认只在内存」当卖点，代码默认却会写本机私有存储，并把内置令牌在首次启动时一并写入；对隐私/凭据处理的承诺和行为不符。
- **建议**：把默认值改为 `== "1"`（默认不记住），或在首次安装不写 `tokenPath()`；同时移除 `AppConfig.defaultTokens` 的硬编码令牌、改由导入/首启输入；同步修订 README:179/247 与 `OtherPanes.kt:738` 文案。

### 中-3｜README 实测对齐表承诺「`ui_dump` 超 400 节点时提示改用区域下钻」，代码只是静默夹取，无任何提示
- **严重度**：中（承诺的引导/功能未实现）
- **文件:行**：`README.md:232`；`shared/src/commonMain/kotlin/com/autojs6/studio/bridge/McpClient.kt:645-654`（夹取在 `:647-648`）；对照 `shared/src/commonMain/kotlin/com/autojs6/studio/picker/PickerController.kt:187-219`
- **原文引用**：`README.md:232`「`ui_dump` 上限 400 节点 | 超限时提示改用区域下钻（`ui_find` + `boundsInside`）」
- **实际行为/证据**：`McpClient.uiDumpJson`（`:640-656`）把入参 `maxNodes.coerceIn(1, 400)`、`maxDepth.coerceIn(1, 32)` 后发请求，并注明「传超会被判 INVALID_ARGUMENTS，所以这里统一夹住」——即**超限是静默截断，不会报 INVALID_ARGUMENTS，也没有任何「改用区域下钻」的提示**。`classifyToolError` 的 INVALID_ARGUMENTS 文案（`:794-796`）也只举 `files_read` 的 encoding 例子。全仓「区域下钻」只存在于拾取器的拖拽框选功能（`PickerController.kt:187-219`、`Overlays.kt:257`）与「`ui_dump` 超限」无关。
- **为什么不一致**：README 把「超限 → 提示区域下钻」列为已落地的对齐点，实际代码既不提示、也不会触发 INVALID_ARGUMENTS（被夹住后正常返回被截断的结果），用户永远看不到这条引导。
- **建议**：要么删除该行 README；要么在 `uiDumpJson` 检测到调用方请求值超过设备上限时，向 UI 返回「结果已按 400 节点截断，可用区域下钻（`ui_find` + `boundsInside`）继续取」的提示。

---

## 低（4 条）

### 低-1｜`McpToolLabels` 把「通用参数」当成同名同义，多处对真实工具张冠李戴（`id` / `query` / `type` / `url` / `text`）
- **严重度**：低（仅显示层，不影响实际调用）
- **文件:行**：`shared/src/commonMain/kotlin/com/autojs6/studio/bridge/McpToolLabels.kt:204`、`:254`、`:212`、`:282`、`:229`、`:331`、`:230`、`:332`、`:294`
- **原文引用 / 实际语义**：
  - `:204` `"id" to "脚本 ID"`、`:254` `"id" to "script_catalog 里的注册 ID（与 path 二选一）"` —— 但 ProxyPin 的 `get_flow_detail` / `get_flow_body` / `get_flow_messages` / `export_flow_curl` 的 `id` 是**抓包流 ID**，面板会把它显示成「脚本 ID」。
  - `:212` `"query" to "查询"`、`:282` `"query" to "在 id / 描述 / 标签 / 示例中做不区分大小写的搜索"` —— 这是 `script_catalog` 的语义；`app_list` 的 `query` 是**包名/应用名子串**。
  - `:229` `"type" to "类型"`、`:331` `"type" to "规则类型：breakpoint/block/map/rewrite/script 等"` —— `create_block` 的 `type` 实际是 `blockRequest` / `blockResponse`，不是规则族。
  - `:230` `"url" to "URL 规则"`、`:332` `"url" to "URL 匹配规则（正则或通配，视工具而定）"` —— `send_request` 的 `url` 是**真实请求地址**，不是匹配规则。
  - `:294` `"text" to "要设置 / 追加的文字"` —— `toast` / `clipboard_set` 的 `text` 不是「设置/追加到输入框」。
- **为什么不一致**：`McpToolLabels` 顶部声明「通用参数名（不同工具同名参数含义基本一致）」，但这些同名参数在真实工具里含义并不一致；工具页用 `paramLabel`/`paramDesc` 渲染时（`OtherPanes.kt:941`、`:958`）就会给出误导性提示。工具**中文名**全部正确（见文末核对通过），问题只在参数说明。
- **建议**：参数说明改为按 `(toolName, param)` 优先覆盖，或对拿不准的参数直接回退服务器原始 description（如 `paramDesc` 现在已有 fallback 机制，只是被通用表挡住了）。

### 低-2｜`INVALID_ARGUMENTS` 提示与 README 说「`files_read` 的 encoding 只能传 utf-8」，但真实枚举是 utf-8 / base64
- **严重度**：低（报错提示措辞不准）
- **文件:行**：`shared/src/commonMain/kotlin/com/autojs6/studio/bridge/McpClient.kt:794-796`；`README.md:226`；对照 `shared/src/commonMain/kotlin/com/autojs6/studio/bridge/McpToolLabels.kt:250`
- **原文引用**：`McpClient.kt:795`「（例如 files_read 的 encoding 只能传 utf-8）」；`README.md:226`「`files_read` 的 `encoding` 只能传 `utf-8`，`utf8` 会报 `INVALID_ARGUMENTS`」
- **实际行为/证据**：本会话 `files_read` 的 `encoding` 枚举是 `["utf-8", "base64"]`；`McpToolLabels.kt:250` 的 `paramDesc` 也写「内容编码：utf-8 或 base64」。所以「只能传 utf-8」不准确——真正会报错的是无连字符的 `utf8`，而 `base64` 是合法值。
- **为什么不一致**：错误提示/README 把「utf-8 是唯一合法值」当作事实，与工具 schema（utf-8/base64）及本仓自己的参数说明自相矛盾，会误导用户以为 base64 不能用。
- **建议**：改为「encoding 只接受 `utf-8` / `base64`（注意是 `utf-8` 不是 `utf8`）」，并同步修 README:226。

### 低-3｜README 连接步骤写「先在手机上做两件事 / 这两条」，实际列了三条
- **严重度**：低（文案自相矛盾）
- **文件:行**：`README.md:237`、`:239-241`
- **原文引用**：`README.md:237`「**先在手机上做两件事**，否则一定连不上（这两条是实测踩出来的）：」；随后 `:239`（打开 MCP Server 开关）、`:240`（打开「允许局域网连接」）、`:241`（复制「令牌 / Token」）共三条。
- **实际行为/证据**：正文编号为 1/2/3，共三项，但引导句说「两件事」「这两条」。
- **为什么不一致**：数字与列表不符，属纯文案错误。
- **建议**：改为「三件事」「这三条」。

### 低-4｜`AiTrafficPane` 注释称「大模型提炼链路已移除」，但 `StudioStateAi.kt` / `StudioStateProject.kt` 仍保留完整 LLM 提炼实现（仅无 UI 入口）
- **严重度**：低（注释与代码不符 / 未清理死代码）
- **文件:行**：`shared/src/commonMain/kotlin/com/autojs6/studio/ui/AiTrafficPane.kt:50-51`；`shared/src/commonMain/kotlin/com/autojs6/studio/ui/StudioStateAi.kt:82-157`；`shared/src/commonMain/kotlin/com/autojs6/studio/ui/StudioStateProject.kt:155-315`；`shared/src/commonMain/kotlin/com/autojs6/studio/ui/StudioState.kt:157`
- **原文引用**：`AiTrafficPane.kt:51`「原『连接模型 / AI 分析 / 提炼结果』及大模型提炼链路已移除（由拾取器 / 界面树识别 / 可点击 layouts 取代）。」
- **实际行为/证据**：`StudioStateAi.kt:82-157` 仍有 `fetchLlmModels` / `selectLlmModel` / `applyRefinedToSelectedOrInsert`（引用 `lastRefineOutput`）；`StudioStateProject.kt:155-315` 仍有 `analyzeCurrentScreenWithAi` / `requestAiRefine` / `confirmCloudRefine` / `runAiRefine` 整条云端/离线提炼链路；`StudioState.kt:157` 仍声明 `lastRefineOutput`。全仓仅 `StudioStateProject` 内部互相调用，没有任何 Compose 面板再调用它们——即「UI 入口已删、后端链路还在」。
- **为什么不一致**：注释说「大模型提炼链路已移除」，但代码里链路完整存在（只是不可达），属遗留死代码，注释描述过头。
- **建议**：删除这些无入口的 LLM/提炼函数与状态字段，或把注释改为「AI 分析面板已移除，相关提炼代码暂留未清理」。

---

## 核对通过（无问题，供对照）

1. **端口 / 地址格式**：`McpConfigParser.DEFAULT_PORT = 9637` + `normalizeUrl` 对裸 IP 补 `:9637/mcp`（`McpConfigParser.kt:32,172-183`）；`ProxyPinImport.DEFAULT_PORT = 9127`（`ProxyPinImport.kt:15`）；UI 占位 `http://IP:9637/mcp`、`http://127.0.0.1:8765/mcp`、`http://127.0.0.1:9127/mcp`（`OtherPanes.kt:723,735,832`）与 README:244-245 一致。
2. **调用链**：`initialize → notifications/initialized → tools/call`（`McpClient.kt:468-509,241-273,521-544`）与 README:247 一致；同时兼容 `application/json` 与 `text/event-stream`（`McpClient.kt:312-334`）。
3. **四个真实 bug 均已按 README 修好**：
   - SSE 注释帧：`SseFrames.extractPayload` 跳过 `:` 注释帧并按 `data:` 重组（`McpClient.kt:872-896`），有 `SseParseTest` 锁格式；
   - keep-alive：`post` 用 `preparePost(...).execute{}` 读实时响应，`readFirstSsePayload` 收满一个 JSON 立即返回、不再等 EOF（`McpClient.kt:191-203,346-368`）；
   - device_info 嵌套：读 `build.{model,brand,manufacturer,release,sdkInt}` / `host.{versionName,versionCode,packageName,processName}` / `accessibility.operational` / `battery.percent`（`McpClient.kt:563-610`）；
   - 401 与空响应误导：401 明确「去手机复制令牌」（`McpClient.kt:289-300`），空响应体给「关/开 MCP Server 插件」并由 `describeBridgeFailure` 补「允许局域网连接」（`McpClient.kt:222-230`、`StudioStateWorkbench.kt:1000`）。
4. **错误码中文映射**：`PAIRING_REQUIRED`、`RATE_LIMITED`（含 `retryAfterMs` 解析并换算秒数）、`INVALID_ARGUMENTS`、`NODE_REF_STALE`、`HOST_ERROR` 在 `classifyToolError`（`McpClient.kt:782-808`）与 `describeBridgeFailure`（`StudioStateWorkbench.kt:988-1004`）均有对应可操作提示；`RATE_LIMITED+retryAfterMs` 与 README:228 一致。
5. **工具中文名**：本会话 autojs6 的 46 个工具（`app_launch` … `yolo_detect`）与 ProxyPin 全部读写/规则工具均在 `McpToolLabels.toolNames`（`McpToolLabels.kt:12-103`）中一一对应，无缺失、无拼错（问题只在低-1 的参数说明）。
6. **ProxyPin 解析安全规则**：`ProxyPinFlow.requestBody` 只读 `request.body` 不读 `response.body`，脱敏/截断字段不进入生成脚本（`ProxyPinFlow.kt:29-63`）；导入前地址/令牌双门槛（`ProxyPinImport.checkBeforeWrite:`、`McpImportCheck.reject:`）与代码行为一致。
