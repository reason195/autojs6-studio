# 运行时行为 × user-facing 文案 匹配审查（task-1）

> 一句话结论：护栏运行时本身能加载、点击/倒计时/危险页拦截等主干行为与文案基本一致，但**「跳过危险任务(skipKeywords)」这条护栏在生成的脚本里根本不会执行**，`kitFinish` 的 WARN 口径比文案窄，README「内置示例」里的**跨 App** 与**关弹窗重读**两环在模拟器里也没有被真正复现。共 **10 条**问题：**高 0 / 中 4 / 低 6**。

审查依据：`Aj6KitRuntime.kt`、`SimRuntime.kt`、`SimState.kt`、`RunEngine.kt`、`ScriptableHarness.kt`、`RhinoRunEngine.kt`、`catalog/Friendly.kt`、`catalog/KitPolicy.kt`、`catalog/Catalog.kt`、`model/Samples.kt`、`model/Templates.kt`、`README.md`。只读核对，未改动任何源码。

---

## 中（4 条）

### 中-1｜`skipKeywords` 护栏在生成的脚本里完全失效，且注释「leftover 统计里会看到」写错
- **严重度**：中（功能缺失 ＋ 注释与实现不符）
- **文件:行**：`shared/src/commonMain/kotlin/com/autojs6/studio/runtime/Aj6KitRuntime.kt:284`、`:286`、`:901-917`；`shared/src/commonMain/kotlin/com/autojs6/studio/catalog/KitPolicy.kt:23`
- **原文引用**：`Aj6KitRuntime.kt:284`「不是「静默丢弃」—— 收尾的 leftover 统计里会看到。」；`Aj6KitRuntime.kt:283`「命中后的动作：记入 stats.skipped + 记一行日志 + **不点**，继续下一条。」；`KitPolicy.kt:23` `DEFAULT_SKIP = listOf("下单", "支付", "绑卡", "邀请好友", "开通")`
- **实际行为/证据**：`skipKws`（`:286`）只在 `probe()` 内被读取（`:901-917`，命中走 `stats.skipped++` 于 `:910`）。而 `catalog/` 下没有任何积木生成 `$kit.probe(`（全仓 `grep "$kit.probe"` 无结果；`kitWaitFor/kitClick` 只生成 `$kit.reportLeftover`，见 `Catalog.kt:721,743`）。因此 `policy.skipKeywords`（下单/支付/绑卡/邀请好友/开通）对由积木生成的脚本**从不生效**；即便生效也只会增加 `stats.skipped`，而 `finish()`（`:2041`）只按 `stats.leftover` 判 WARN。
- **为什么不一致**：注释把「命中就跳过、且收尾 leftover 可见」当作已落地行为；实际没有任何积木走这条路径，且计入的是 `stats.skipped` 而非 `stats.leftover`（`finish` 日志里只出现在「跳过 N」，不进 leftoverTitles，不影响 WARN）。
- **建议**：要么新增一个真正调用 `$kit.probe` / 接入 `skipKeywords` 的积木（或在 `guard()`/遍历路径中消费 `skipKws`）；要么删掉/降级该注释，并把「leftover 统计里会看到」改成「跳过计数 stats.skipped」。

### 中-2｜`kitFinish`「有未完成任务时标记 WARN」的判定口径明显偏窄
- **严重度**：中（文案 vs 行为）
- **文件:行**：`shared/src/commonMain/kotlin/com/autojs6/studio/catalog/Friendly.kt:91`；`Aj6KitRuntime.kt:2041`；`Catalog.kt:767-770`
- **原文引用**：`Friendly.kt:91`「按实际完成情况输出汇总，有未完成任务时标记 WARN」
- **实际行为/证据**：`finish()` `:2041` `var r = result || (stats.leftover > 0 ? 'warn' : 'success');`。`leftover` 只由 `reportLeftover()` 增加，而 `reportLeftover` 只在 `kitWaitFor`（`Catalog.kt:721-723`）与 `kitClick`（`:743-744`）的失败分支被调用。于是：① 被 `skipKeywords` 跳过的任务（`stats.skipped`，同为「需人工的未完成」）不计；② 屏幕上自然剩下、但没被任何块触及的任务不计；这两种情况 `finish(auto)` 仍报 SUCCESS。③ 用户在 `kitFinish` 选「强制成功」时（`Catalog.kt:770` `$kit.finish("success")`）会直接压过 `leftover`。
- **为什么不一致**：文案承诺「有未完成任务 → WARN」，实际只对「某次等待/点击失败并显式 reportLeftover」生效；「跳过」和「剩余未做」都不算未完成。
- **建议**：把 `stats.skipped` 以及「仍在屏上的任务」并入 WARN 判定；或把文案收窄为「有被 reportLeftover 记录的任务时 WARN」，并在强制成功但仍有剩余时给提示。

### 中-3｜模拟器没有实现「点任务 → 跳京东金融 → 手势切回」的 cross-app 环节
- **严重度**：中（README 承诺 vs 模拟器实现缺失）
- **文件:行**：`shared/src/commonMain/kotlin/com/autojs6/studio/runtime/SimState.kt:10`、`:193-197`（t1 `crossApp = true`）、`:139-175`（`nodeClick` 不读 `crossApp`）；`SimRuntime.kt:912`；`README.md:211`、`:213`
- **原文引用**：`README.md:211`「跨 app 任务跳到京东金融后立即手势右滑切回，在京东落地页等倒计时」；`README.md:213`「模拟器把这套状态机做进去了，点「运行」能真的走完…」
- **实际行为/证据**：`Task.crossApp`（`SimState.kt:10`）仅在 `syncFromStateObject`（`SimRuntime.kt:912` `crossApp = false`）被赋值，全仓没有任何地方读取它来做跳转。`jd.panel` 里点任务只有一条分支（`SimState.kt:156-162`：remove → `screen="jd.popup"`），不会因 `crossApp==true` 进入 `jd.finance`。`jd.finance` 只能通过显式 `app.launchPackage("com.jd.jrapp")` / `startActivity`（`SimRuntime.kt:452-470`）到达；而内置示例（`Samples.kt:28-45`）根本没放 `jdCrossApp` 块。
- **为什么不一致**：README 说状态机含「任务自动跨到京东金融再切回」，但模拟器里任务点击永远不会跨到金融，内置示例也不触发这条路径。
- **建议**：在 `SimState.nodeClick` 里读 `crossApp==true` → `screen="jd.finance"`（配合已有 `gesture`/`swipe` 的 `jd.finance→jd.panel`）；或在 README 明确「模拟器不模拟任务自动跨 App，需显式 launch 金融 App」。

### 中-4｜示例主流程并未真正走「关弹窗 → 重读」，`jdClosePopup` 运行时已无弹窗
- **严重度**：中（README 关键步骤 vs 模拟器实际路径）
- **文件:行**：`SimState.kt:120`（`jd.popup` 的 `push("", desc = "关闭", id = "popup-close", clickable = true)`）、`:179`（`"jd.popup" to "jd.panel"`）；`Catalog.kt:556-565`（`jdDoTask` 结尾 `back();`）、`:577-587`（`jdClosePopup`）；`README.md:209`、`:213`
- **原文引用**：`README.md:209`「完成任务会弹无文字空弹窗，**必须先关弹窗再重读**，否则任务数读成 0 会误收工」；`README.md:213`「…空弹窗 → 收工」
- **实际行为/证据**：`jdDoTask` 点任务后进 `jd.popup`，随后靠 `back()`（`Catalog.kt:563`）经 `SimState.back()` 的 `"jd.popup" → "jd.panel"`（`SimState.kt:179`）**把弹窗退掉**。等流程走到第 ⑦ 步 `jdClosePopup`（`Catalog.kt:577-587`）时页面已是 `jd.panel`、没有「关闭」节点，`closeNode` 为空直接 `break`，仅打印「重读任务数: 0」（`:585`）。也就是「关弹窗」块没有关闭任何弹窗，「不关就会误收工」的隐患在模拟器里从未真正发生。
- **为什么不一致**：README 把「先关弹窗再重读」当作被模拟器复现的关键步骤；实际是 `jdDoTask` 的 `back()` 顺手清掉弹窗，专门的关弹窗块空转。
- **建议**：让 `jdDoTask` 完成后停在 `jd.popup`、交给 `jdClosePopup` 通过 `desc("关闭")` 关闭再重读；或改 README 说明「模拟器里弹窗用 back/关闭均可退出」。

---

## 低（6 条）

### 低-1｜`kitClick` 说「避免误点屏幕边缘」，实际只避开底部禁点带
- **严重度**：低
- **文件:行**：`Friendly.kt:89`；`Aj6KitRuntime.kt:691-694`、`:707-713`、`:236`、`:717`
- **原文引用**：`Friendly.kt:89`「按控件中心点安全点击，避免误点屏幕边缘」
- **实际行为/证据**：「中心点」成立——`rectOf`（`:236`）算出 `cx/cy = bounds 中心`，`tapNode`（`:717`）`tapPoint(it.cx, it.cy)`。但「边缘」防护只有 `tapPoint` 的 `inZones(y, forbid)`（`:691`），`forbid` 默认 `[[2130,2400]]`（`KitPolicy.kt:26` DEFAULT_ZONES），即只挡屏幕**底部约 270px**；且 `isLandingPage()` 为真时（`:691` `&& !isLandingPage()`，定义 `:707-713`）该防护被直接跳过。左右/顶部边缘没有任何专门防护。
- **建议**：文案改「避免误点底部 tab / 禁点带」，或补全真正的边缘检测。

### 低-2｜README「模拟器的边界」引用的日志原文非逐字，且实际拦截范围比列出的更大
- **严重度**：低
- **文件:行**：`README.md:321-323`；`SimRuntime.kt:96`、`:866`、`:875`
- **原文引用**：`README.md:321-323`「`java.*` / `javax.*` / `jdk.*` / `com.sun.*` 等包名一律被 Rhino 的 ClassShutter 拦下，`importClass` / `importPackage` 会记录一条「模拟器不执行 Java 互操作，需要在真机验证」的日志后继续执行」
- **实际行为/证据**：`setClassShutter { false }`（`:96`）对**所有** Java 类一律拦截（不止列出的四类，连 `io.ktor` / `com.autojs6` 等也拦）。stub 实际日志为 `note`（`:866`）=「模拟器不执行 Java 互操作（防止导入的脚本在电脑上执行任意 Java 代码）」＋「：已忽略 importClass(...)，需要在真机上验证」（`:875`）。README 引号内的句子与真实日志不一致。
- **建议**：引用改成真实日志串；把「等包名」改写为「所有 Java 类（含第三方库）一律拦截」。

### 低-3｜「与 AutoJs6 6.8.0 的实测对齐」表首行会被读成模拟器支持 class/async，实则用的是 Rhino 1.9.2
- **严重度**：低
- **文件:行**：`README.md:223`；`README.md:128-131`；`gradle/libs.versions.toml:8`
- **原文引用**：`README.md:223`「AutoJs6 用 Rhino `2.0.0-SNAPSHOT`（支持 class / async / optional chaining）| 桌面与 Android 共用同一 Rhino 引擎跑模拟」
- **实际行为/证据**：工程实际依赖 `rhino = "1.9.2"`（`libs.versions.toml:8`），且 `README.md:128-131` 自己写明 1.9.2「**不支持** `class`、`async/await`」。所以这张「实测对齐」表首行并列时，会让人误以为模拟器与 2.0.0 的 class/async 能力对齐，实际不支持。
- **建议**：在该行注明「模拟器用 1.9.2，不支持 class/async，与真机 2.0.0 存在差异」。

### 低-4｜`kitWaitCountdown` 说「多等几秒余量」，默认 graceSec 实为 2 秒
- **严重度**：低
- **文件:行**：`Friendly.kt:90`；`Catalog.kt:753`；`Aj6KitRuntime.kt:1825`
- **原文引用**：`Friendly.kt:90`「轮询落地页倒计时归零并多等几秒余量再返回，防止浏览时长不足」
- **实际行为/证据**：块默认 `graceSec = 2.0`（`Catalog.kt:753`），运行时默认 `graceMs = 2000`（`:1825`）。默认是「多等 2 秒」，称不上「几秒」。
- **建议**：文案改「多等 2 秒余量（默认，可调）」，或把默认调到能称「几秒」的值。

### 低-5｜`kitBoot` 说「自动拦截风控验证码」，实际是检测后暂停/停手，无法拦截验证码
- **严重度**：低
- **文件:行**：`Friendly.kt:83`；`Aj6KitRuntime.kt:373-387`、`:288`
- **原文引用**：`Friendly.kt:83`「启动护栏底座：自动拦截风控验证码、支付/结算页面和底部禁点区」
- **实际行为/证据**：`guardRisk()`（`:373-387`）只做 `textContains(riskKw).exists()` 命中后 toast 提示 + 轮询等待 `riskWait`（默认 `90000` ms，`:288`），等不到就 `return false` 让流程停手。它无法「拦截/处理」验证码（验证码需人工完成），只是「识别到后暂停等人（超时停止）」。
- **建议**：文案改「识别到安全验证时暂停并等人处理（超时停手）」。

### 低-6｜`KitPolicy` 白名单文档说「其余丢弃」，但 `maxRuntimeMs` 被列为 known，既不生效也不报丢弃
- **严重度**：低
- **文件:行**：`KitPolicy.kt:15-16`；`KitPolicy.kt:56`；`KitPolicy.kt:86-90`；`Catalog.kt:645`
- **原文引用**：`KitPolicy.kt:15-16`「只认白名单字段（skipKeywords / riskKeywords / riskyActivityRe / forbiddenZones / riskWaitMs），其余丢弃」
- **实际行为/证据**：`known`（`:56`）额外包含 `"maxRuntimeMs"`，因此 `policyJson` 里的 `maxRuntimeMs` 不会被计入 `dropped`；而 `renderJs`（`:86-90`）实际使用的是入参 `maxRuntimeMs`（来自积木参数 `c.num(b,"maxRuntimeMs")`，`Catalog.kt:645`），`policyJson` 里的 `maxRuntimeMs` 被静默忽略，既不生效也不告警。
- **建议**：从 `known` 移除 `maxRuntimeMs`（让它被明确标注丢弃），或在 `parse` 里真正读取它、与积木参数取更严值。

---

## 抽查一致（无问题，供参考）

- `kitWaitFor` 的 `filters:{inScreen:true}`（`Catalog.kt:719`）→ `passFilters` 的 `inScreen` 判断（`Aj6KitRuntime.kt:524`）确实会忽略离屏节点，与 `Friendly.kt:88` 一致。
- `kitWaitCountdown` 默认 `minDwellSec=12` / `graceSec=2`（`Catalog.kt:752-753`）与运行时 `fallback 12000` / `grace 2000`（`Aj6KitRuntime.kt:1825,1837`）一致。
- `kitBoot` 危险页正则 `Settlement|Checkout|ConfirmOrder|OrderSubmit|Pay|Cart|trade|...`（`KitPolicy.kt:22`）与 `guardRisky`（`Aj6KitRuntime.kt:416-426`）对应，`Aj6KitIntegrationTest.kitBootPolicyReachesRuntime` 有覆盖。
- `forOf` 生成 `for (let ... of ...)`（`Catalog.kt:155`），与 `README.md:224` 一致；Rhino 版本 1.9.2 属实（`libs.versions.toml:8`）。
- `README.md:213` 主流程「3 个任务 → 收工」按代码推演成立：`SimState.seedTasks()` 恰为 3 个（`SimState.kt:193-197`），`jdTaskLoop` 处理、`jdFinishGuard` 默认 12 轮 / zero=3 收工（`Catalog.kt:589-605`，`Samples.kt:44`）。
