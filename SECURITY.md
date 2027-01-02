# 安全策略

AutoJs6 Studio 用一条 MCP 令牌驱动真机（`script_run` / `shell_exec` / `files_write`），
也可能在本机保存模型 API Key。这两类凭据一旦泄漏，等同于把手机控制权或模型账单交出去。
所以下面这几条不是流程装饰，而是这个项目的前提。

## 报告漏洞

- **不要开公开 issue**，也不要在截图、日志、粘贴的配置里带真实令牌。
- 请用 GitHub 的私密报告入口：仓库页 → **Security** → **Report a vulnerability**
  （GitHub Security Advisories）。它默认私密，并且会同时通知维护者。
- 报告里请写清：受影响的版本（`gradle.properties` 的 `a6studio.version`）、平台
  （桌面 / Android 版本）、复现步骤、你判断的影响范围。
- 需要贴凭据时一律替换成 `[REDACTED]`。确实需要真实值才能复现的，先说一声，我们再给带外渠道。

维护者会在 Advisory 里同步确认与修复进展；修复随版本发布时记进
[`docs/release-notes.md`](docs/release-notes.md)，不点名报告者（除非你希望署名）。

## 本机上存着凭据的文件

| 位置 | 内容 | 说明 |
| --- | --- | --- |
| `files/a6studio.tokens.v1`（Android 私有目录）<br>`~/.a6studio/a6studio.tokens.v1`（桌面） | 按设备地址保存的 MCP 令牌 | 关闭「在本机记住令牌」时写成 `{}`；Android 经 `AndroidKeyStore`（AES-256-GCM）加密落盘，桌面端经 AES-256-GCM 加密。解密失败时锁定文件、不覆盖原密文并在界面提示；加密不可用时绝不用明文覆盖已有密文，首次降级明文也会在界面明确提示 |
| `a6studio.tokens.ai.v1` | ProxyPin 令牌 + 模型 API Key | 同上；Android / 桌面均按静态加密凭据处理 |
| `~/.a6studio/a6studio.key.v1`（仅桌面端） | 桌面端本地令牌加密密钥 | Windows 经系统 DPAPI 封装、macOS 存入系统钥匙串（文件仅存条目名）、Linux 以 `0600` 文件存放；旧版裸密钥会自动升级为系统封装，密钥损坏且存在密文时拒绝重建；Android 端不生成此文件（密钥由 `AndroidKeyStore` 托管） |
| `a6studio.ai.v1` | AI / ProxyPin 配置（模型名、地址） | 旧版曾把凭据写在这里，启动时会迁移到上面那个文件并清掉 |
| 仓库根目录 `mcp.txt` | 真机活体测试用的令牌 | 已在 `.gitignore`；**绝不提交** |
| `tokens.presets.local.json` | 预置设备的令牌 | 平台私有目录，不随仓库分发 |

Android 的云备份与换机迁移按文件名排除了以上**全部**凭据（含只读的 `tokens.presets.local.json`），
见 `androidApp/src/main/res/xml/backup_rules.xml` 与 `data_extraction_rules.xml`。
**新增任何存放凭据的文件，必须同时加进这两份规则**——`tools/audit.py` 的 `backup-exclusion`
规则会在漏掉时报错（`tokens.presets.local.json` 就是这么被发现的）。

## 有意的设计取舍（不是漏洞）

- **局域网明文 HTTP**：AutoJs6 的 MCP Server 只提供 `http://<内网 IP>:<端口>`，没有 TLS，
  而 `domain-config` 也不支持按网段放行，所以 `network_security_config` 放开了明文。
  出站地址仍会做 SSRF 校验：云元数据地址始终拦截，解析后再逐个地址复核（`security/UrlSecurity.kt`）。
- **公开的 `tools/debug.keystore`**：只签 debug 包，口令 `a6studio` 是公开的。
  正式发布物只用 release 私钥签名，CI 的发布 job 会主动拒绝任何 `*-debug.apk`。
- **`verify/fake_mcp_server.py`**：本机联调用的假设备，本身没有任何鉴权，默认仅监听 `127.0.0.1`（仅在需要局域网调试时才传 `--host 0.0.0.0`）。
  不要把它的端口暴露到不受信任的网段。
- **电脑端不执行导入的脚本**：生产代码里 Rhino 只做语法解析与静态体检（`ScriptLint`），没有任何
  执行入口；脚本一律在连接的 AutoJs6 真机上运行。
- **启动时检查更新**：装在用户设备上的版本在启动几秒后会请求一次
  `https://api.github.com/repos/reason195/autojs6-studio/releases/latest`，只读取最新发布的版本号。
  这是未登录的 GitHub 接口（限 60 次 / 小时 / IP），请求里只有常规的 `Accept` 头，不携带任何用户数据；
  可以在「⋯ → 启动时检查更新」里关闭。测试与无头平台不发这个请求。
- **通过 USB 连接**（桌面端）：Studio 会调用本机 Android SDK 里的 `adb` 执行 `adb devices` 和
  `adb forward tcp:<本机端口> tcp:9637`，只把本机回环端口接到手机，不对手机做任何写操作；退出时移除转发。
- **「复制诊断信息」**：生成的文本先按内存里已知的令牌值逐个抹掉，再过一遍通用脱敏；仍然提醒用户粘贴前看一眼。
- **桌面单实例**：通过 `~/.a6studio/instance.guard` 的操作系统文件锁消除并发启动竞态；主实例在 `127.0.0.1` 绑定随机空闲端口并生成 256 位随机握手令牌，以 `0600` 权限写入 `~/.a6studio/instance.lock`，后来实例携带同一令牌经常量时间校验后移交文件并退出；若占锁实例无响应则明确提示而不是并行启动双实例。

## 不在范围内

- AutoJs6 本体与其 MCP Server 插件自身的实现问题——请报到对应项目。
- 第三方 MCP 服务（ProxyPin 等）与模型提供方的服务端问题。
- 需要先物理接触已解锁设备、或需要用户主动把令牌粘进不可信页面才能触发的场景。
