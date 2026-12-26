#!/usr/bin/env python3
"""AutoJs6 Studio 仓库自检：不需要 JDK，也能挡住一类"会慢慢变脏"的问题。

为什么要有这个脚本：手机 / 纯文档环境里没有 JDK，跑不了 `./gradlew`，
但下面这些规则只需要读源码就能判定，而且每一条都对应过真实踩坑：

  - 颜色写死：主题切换后某块界面不跟着变（深色模式下白底白字）。
  - 单文件失控：`Aj6KitRuntime` 这种上千行的文件，改一处要读一遍全文。
  - 注释占位符：TODO/FIXME 留在主干上，后面没人认领。
  - 文档漂移：README 写"约 250 项单测"，实际 359 项，看文档的人被误导。
  - 许可漂移：安装包 copyright 写着 MPL-2.0，仓库里却没有 LICENSE（GitHub 显示 no license）。
  - 备份漏掉凭据：新加了一个存令牌的文件，忘了写进 backup_rules.xml，于是它随云备份出境。
  - 热点路径现编正则：`Regex(...)` 写在函数体里，每次调用重新编译。

用法：
    python3 tools/audit.py            # 人读的报告，有 error 时退出码 1
    python3 tools/audit.py --strict   # warning 也算失败（CI 收紧时用）
    python3 tools/audit.py --json     # 机器可读，方便接别的看板

规则集中在 CHECKS 里，加一条规则 = 加一个函数 + 一行注册。
"""

from __future__ import annotations

import argparse
import json
import re
import sys
from dataclasses import dataclass, field
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent

SOURCE_ROOTS = [
    ROOT / "shared" / "src",
    ROOT / "androidApp" / "src",
    ROOT / "desktop" / "src",
]

TEST_MARKERS = ("/jvmTest/", "/androidTest/", "/commonTest/")


# ─────────────────────────────────────────────────────────────────
# 结果模型
# ─────────────────────────────────────────────────────────────────

@dataclass
class Finding:
    rule: str
    severity: str  # "error" | "warn" | "info"
    message: str
    location: str = ""


@dataclass
class Report:
    findings: list[Finding] = field(default_factory=list)
    notes: list[str] = field(default_factory=list)

    def add(self, rule: str, severity: str, message: str, location: str = "") -> None:
        self.findings.append(Finding(rule, severity, message, location))

    def error(self, rule: str, message: str, location: str = "") -> None:
        self.add(rule, "error", message, location)

    def warn(self, rule: str, message: str, location: str = "") -> None:
        self.add(rule, "warn", message, location)

    def info(self, rule: str, message: str, location: str = "") -> None:
        self.add(rule, "info", message, location)

    @property
    def errors(self) -> list[Finding]:
        return [f for f in self.findings if f.severity == "error"]

    @property
    def warnings(self) -> list[Finding]:
        return [f for f in self.findings if f.severity == "warn"]


# ─────────────────────────────────────────────────────────────────
# 通用工具
# ─────────────────────────────────────────────────────────────────

def kotlin_files() -> list[Path]:
    out: list[Path] = []
    for base in SOURCE_ROOTS:
        if base.exists():
            out.extend(sorted(base.rglob("*.kt")))
    return out


def is_test_file(path: Path) -> bool:
    return any(marker in path.as_posix() for marker in TEST_MARKERS)


def rel(path: Path) -> str:
    return path.relative_to(ROOT).as_posix()


def read_text(path: Path) -> str:
    return path.read_text(encoding="utf-8", errors="replace")


def line_of(text: str, index: int) -> int:
    return text.count("\n", 0, index) + 1


# ─────────────────────────────────────────────────────────────────
# 规则
# ─────────────────────────────────────────────────────────────────

# 这些文件就是颜色的唯一来源，允许出现字面量。
COLOR_ALLOWLIST = {
    "shared/src/commonMain/kotlin/com/autojs6/studio/ui/Theme.kt",
    # JS 语法高亮自带一套 Light/Dark 色板，和 StudioColors 是两套语义。
    "shared/src/commonMain/kotlin/com/autojs6/studio/ui/code/JsSyntaxHighlighter.kt",
    # 画布上的节点框：AutoJs6 荧光绿 / YOLO 橙 / OCR 青是"设备侧语义色"，
    # 不属于应用主题，集中在这里维护（值本身在 ui/Theme.kt 的 OverlayColors）。
    "shared/src/commonMain/kotlin/com/autojs6/studio/ui/components/LayoutBoundsView.kt",
    # 悬浮控制条是 WindowManager 里的原生 View（不是 Compose），颜色写在 GradientDrawable 上，
    # 没有 Palette 可用；这几个半透明白只服务于"浮在别人 App 上面"这一种场景。
    "androidApp/src/main/kotlin/com/autojs6/studio/android/FloatingControlService.kt",
}

HARDCODED_COLOR_RE = re.compile(r"Color\(0x[0-9A-Fa-f]{6,8}\)")
PRINTLN_RE = re.compile(r"(?<![\w.])println\(")
TODO_RE = re.compile(r"\b(TODO\(|FIXME|XXX:)\s*")
INLINE_REGEX_RE = re.compile(r"(?<![\w.])Regex\(")
VERSION_RE = re.compile(r"^(\d+)\.(\d+)\.(\d+)$")

# versionCode 的唯一口径。shared 的 VersionCode.kt 与 androidApp/build.gradle.kts 必须一致。
VERSION_CODE_FORMULA = "major*10000+minor*100+patch"

# 许可的唯一口径：LICENSE 正文是 MPL-2.0，desktop 的 MSI copyright 必须写同一个 SPDX 标识。
LICENSE_FILE = "LICENSE"
LICENSE_HEADING = "Mozilla Public License Version 2.0"
LICENSE_SPDX = "MPL-2.0"

# 能在手机上跑脚本 / 花模型钱的凭据文件：必须出现在 Android 的备份排除清单里，否则会随云备份
# 或换机迁移出境。名字的最终来源是 shared 里的常量（tokenPath() / AI_TOKENS_PATH / AI_CONFIG_PATH
# 以及 PresetTokens.PATH），这里列出来是为了在「新增了一个凭据文件却没加排除」时能被拦住。
SENSITIVE_FILES = ["a6studio.tokens.v1", "a6studio.tokens.ai.v1", "a6studio.ai.v1"]
PRESET_TOKENS_KT = "shared/src/commonMain/kotlin/com/autojs6/studio/config/PresetTokens.kt"
BACKUP_RULE_FILES = [
    "androidApp/src/main/res/xml/backup_rules.xml",
    "androidApp/src/main/res/xml/data_extraction_rules.xml",
]

# Studio 自身包名只允许出现在这个文件里；其他地方一律走 StudioAppIds.isStudio(...)。
STUDIO_APP_IDS = "shared/src/commonMain/kotlin/com/autojs6/studio/config/StudioAppIds.kt"
VERSION_CODE_KT = "shared/src/commonMain/kotlin/com/autojs6/studio/config/VersionCode.kt"
STUDIO_PKG_RE = re.compile(r'"(com\.autojs6\.studio(?:\.debug)?)"')

# 单文件预算。900 行以上提醒拆分；已经超标的文件按"棘轮"处理：只准变小，
# 记录当前行数当上限，想再往里塞代码就先拆。新文件超过 900 行会直接报警。
#
# 基线是有意刷新的：某次改动确实要在这几个文件里加代码（补注释、修 bug）时，改完把这里的
# 数字同步到新行数即可——这一步本身就是"我确认过这个文件又变长了"的签字。
# 目标始终是往下拆（比如把 Overlays 的三种模态外壳合成一个 ModalFrame）。
FILE_SIZE_WARN = 900
FILE_SIZE_BUDGETS = {
    "shared/src/commonMain/kotlin/com/autojs6/studio/ai/AiDeviceAgent.kt": 967,
    "shared/src/commonMain/kotlin/com/autojs6/studio/bridge/McpClient.kt": 1602,
    "shared/src/commonMain/kotlin/com/autojs6/studio/catalog/Catalog.kt": 971,
    "shared/src/commonMain/kotlin/com/autojs6/studio/diagnose/Diagnose.kt": 937,
    "shared/src/commonMain/kotlin/com/autojs6/studio/ui/AiTrafficPane.kt": 1484,
    "shared/src/commonMain/kotlin/com/autojs6/studio/ui/Overlays.kt": 974,
    "shared/src/commonMain/kotlin/com/autojs6/studio/ui/StudioApp.kt": 1268,
    # 1041 → 1079：代码渲染/体检挪到 Dispatchers.Default 时加了必要的说明与快照变量。
    # 下一步该把「code / diagnostics」这一段（refreshCode / renderCodeLines / recomputeDiag /
    # commit）整体拆成 StudioStateCode.kt，届时这里的数字必须跟着降。
    "shared/src/commonMain/kotlin/com/autojs6/studio/ui/StudioState.kt": 1045,
    "shared/src/commonMain/kotlin/com/autojs6/studio/ui/StudioStateStep.kt": 1674,
    "shared/src/commonMain/kotlin/com/autojs6/studio/ui/StudioStateWorkbench.kt": 1592,
    # 1052 → 1046：操作条的位置（宽画布常驻右侧 / 窄画布底部展开）和摘要的计算挪到 canvas/BlockBody.kt
    # 与 canvas/BlockActionBar.kt（BlockBody / BlockFooterBar / blockSummaryChips），这里只剩调用。
    "shared/src/commonMain/kotlin/com/autojs6/studio/ui/canvas/CanvasPanel.kt": 1046,
    "shared/src/commonMain/kotlin/com/autojs6/studio/ui/components/LayoutBoundsView.kt": 1042,
    "shared/src/commonMain/kotlin/com/autojs6/studio/ui/panes/DevicePane.kt": 1562,
    "shared/src/commonMain/kotlin/com/autojs6/studio/ui/panes/StepGuidePane.kt": 1762,
}

# 命令行入口把结果打到 stdout 是它的职责（截图模式给脚本读），不算污染。
PRINTLN_ALLOWLIST = {
    "desktop/src/jvmMain/kotlin/com/autojs6/studio/desktop/Main.kt",
}


def check_hardcoded_colors(report: Report) -> None:
    for path in kotlin_files():
        r = rel(path)
        if r in COLOR_ALLOWLIST:
            continue
        for i, line in enumerate(read_text(path).splitlines(), 1):
            if line.lstrip().startswith("//") or line.lstrip().startswith("*"):
                continue
            if HARDCODED_COLOR_RE.search(line):
                report.warn(
                    "hardcoded-color",
                    f"界面里写死颜色 {HARDCODED_COLOR_RE.search(line).group(0)}，主题切换后不会跟着变；"
                    "请走 Palette.xxx 或在 Theme.kt 里加语义色",
                    f"{r}:{i}",
                )


def check_println(report: Report) -> None:
    for path in kotlin_files():
        if is_test_file(path) or rel(path) in PRINTLN_ALLOWLIST:
            continue
        for i, line in enumerate(read_text(path).splitlines(), 1):
            if PRINTLN_RE.search(line):
                report.error(
                    "println",
                    "主干代码里不要用 println（Android 上不落 logcat，桌面端污染 stdout）；用日志/UI 提示代替",
                    f"{rel(path)}:{i}",
                )


def check_placeholders(report: Report) -> None:
    for path in kotlin_files():
        text = read_text(path)
        for m in TODO_RE.finditer(text):
            report.error(
                "placeholder",
                f"主干里留着占位符 {m.group(1).strip()}，要么实现要么删掉",
                f"{rel(path)}:{line_of(text, m.start())}",
            )


def check_file_size(report: Report) -> None:
    for path in kotlin_files():
        if is_test_file(path):
            continue
        r = rel(path)
        lines = read_text(path).count("\n") + 1
        budget = FILE_SIZE_BUDGETS.get(r)
        if budget is not None:
            if lines > budget:
                report.error(
                    "file-size",
                    f"{lines} 行，超过该文件的棘轮上限 {budget} 行；要加代码先拆文件",
                    r,
                )
        elif lines > FILE_SIZE_WARN:
            report.warn("file-size", f"{lines} 行，超过 {FILE_SIZE_WARN} 行预算，按职责拆分", r)


def _function_body_lines(path: Path) -> set[int]:
    """返回"位于函数体内部"的行号集合（近似）。

    只为了把 `private val X = Regex(...)` 这种正确写法排除掉：那是在对象初始化时
    编译一次；写在函数体里的 `Regex(...)` 才是每次调用重新编译。
    注释、字符串（含 raw string）里的花括号不参与计数。
    """
    text = read_text(path)
    stack: list[str] = []          # 每层花括号的种类：fun / block
    fun_lines: set[int] = set()
    i, n, line = 0, len(text), 1
    in_line_comment = in_block_comment = False
    in_string = in_raw = in_char = False
    pending_fun = False            # 刚读到 fun/init 声明，等它的 `{`
    bodyless = False               # 刚读到 expect/abstract/external：紧随其后的 fun 没有函数体
    paren = 0                      # 圆括号深度：签名里的默认参数 `a: Int = 1` 不是表达式体
    expr_body = False              # `fun x() = ...` 的表达式体：整段每次调用都会求值
    expr_started = False           # 表达式体的 `=` 之后已经读到代码（`=` 换行续写时还没有）
    expr_depth = 0                 # 表达式体开始时的花括号深度
    line_text = ""                 # 当前行已读到的代码文本（用于识别 fun 声明）

    def mark() -> None:
        if expr_body or any(kind == "fun" for kind in stack):
            fun_lines.add(line)

    while i < n:
        ch = text[i]
        nxt = text[i + 1] if i + 1 < n else ""
        if ch == "\n":
            mark()
            if expr_body and expr_started and paren == 0 and len(stack) == expr_depth:
                # 表达式体到行尾为止：下一行顶层的 `val x = y.let {` 是初始化，不是函数体
                expr_body = False
            line += 1
            line_text = ""
            in_line_comment = False
            i += 1
            continue
        if in_line_comment:
            i += 1
            continue
        if in_block_comment:
            if ch == "*" and nxt == "/":
                in_block_comment = False
                i += 2
                continue
            i += 1
            continue
        if in_raw:
            if ch == '"' and text.startswith('"""', i):
                in_raw = False
                i += 3
                continue
            i += 1
            continue
        if in_char:
            # 字符字面量：`'{'`、`'}'` 里的花括号不能参与计数，否则整段括号配对都会错位
            # （McpConfigParser 的 JSON 扫描器就写着 `'{', '[' -> depth++`）。
            if ch == "\\":
                i += 2
                continue
            if ch == "'":
                in_char = False
            i += 1
            continue
        if in_string:
            if ch == "\\":
                i += 2
                continue
            if ch == '"':
                in_string = False
            i += 1
            continue
        # 正常代码
        if ch == "/" and nxt == "/":
            in_line_comment = True
            i += 2
            continue
        if ch == "/" and nxt == "*":
            in_block_comment = True
            i += 2
            continue
        if ch == "=" and nxt not in ("=", ">") and pending_fun and paren == 0:
            pending_fun = False
            expr_body, expr_started, expr_depth = True, False, len(stack)
            line_text += ch
            i += 1
            continue
        if expr_body and not ch.isspace():
            expr_started = True
        if text.startswith('"""', i):
            in_raw = True
            i += 3
            continue
        if ch == '"':
            in_string = True
            i += 1
            continue
        if ch == "'":
            in_char = True
            i += 1
            continue
        if ch == "{":
            is_fun = pending_fun or re.search(r"\binit\b", line_text) is not None
            stack.append("fun" if is_fun else "block")
            pending_fun = False
            line_text = ""
            i += 1
            continue
        if ch == "}":
            if stack:
                stack.pop()
            if expr_body and len(stack) < expr_depth:
                expr_body = False  # `class A { fun x() = 1 }`：外层先收尾
            line_text = ""
            i += 1
            continue
        if ch == ";":
            pending_fun = False
            if expr_body and len(stack) == expr_depth:
                expr_body = False
            line_text = ""
            i += 1
            continue
        if ch.isalpha() or ch == "_":
            start = i
            while i < n and (text[i].isalnum() or text[i] == "_"):
                i += 1
            word = text[start:i]
            line_text += word + " "
            if word == "fun":
                # expect / abstract / external fun 没有函数体：不能让它把后面第一个 `{`
                # （往往是下一行的 object / class）认成函数体
                pending_fun = not bodyless
                bodyless = False
            elif word in ("expect", "abstract", "external"):
                bodyless = True
            elif word in ("class", "object", "interface"):
                # 接口里的抽象 fun、`fun interface` 同理：类型声明的 `{` 不是函数体
                pending_fun = bodyless = False
            continue
        if ch == "(":
            paren += 1
        elif ch == ")":
            paren = max(0, paren - 1)
        line_text += ch
        i += 1
    return fun_lines


def _is_dynamic_regex(line: str) -> bool:
    """`Regex(...)` 的模式由运行时拼出（变量、`$x` / `${...}` 插值）时提不成常量，不报。"""
    m = INLINE_REGEX_RE.search(line)
    arg = line[m.end():].lstrip() if m else ""
    if not arg.startswith('"'):
        return True
    if arg.startswith('"""'):
        body = arg[3:].split('"""', 1)[0]
    else:
        body = re.match(r'"((?:\\.|[^"\\])*)', arg).group(1)
    return re.search(r"\$[{A-Za-z_]", body) is not None


def check_inline_regex(report: Report) -> None:
    """函数体里现编 Regex：每次调用都重新编译，热点路径（每条日志/每次请求）代价明显。"""
    for path in kotlin_files():
        if is_test_file(path):
            continue
        fun_lines = _function_body_lines(path)
        if not fun_lines:
            continue
        for i, line in enumerate(read_text(path).splitlines(), 1):
            if i not in fun_lines or not INLINE_REGEX_RE.search(line):
                continue
            stripped = line.lstrip()
            if stripped.startswith("//") or stripped.startswith("*"):
                continue
            if _is_dynamic_regex(line):
                continue
            report.info(
                "inline-regex",
                "函数体里现编正则，每次调用都会重新编译；提到文件顶层的 private val 常量",
                f"{rel(path)}:{i}",
            )


def check_doc_test_count(report: Report) -> None:
    readme = ROOT / "README.md"
    if not readme.exists():
        return
    actual = 0
    for path in (ROOT / "shared" / "src").rglob("*.kt"):
        if "/jvmTest/" in path.as_posix() or "/androidTest/" in path.as_posix():
            actual += read_text(path).count("@Test")
    text = read_text(readme)
    for m in re.finditer(r"约\s*(\d+)\s*项", text):
        claimed = int(m.group(1))
        if actual and abs(claimed - actual) / actual > 0.10:
            report.warn(
                "doc-drift",
                f"README 写「约 {claimed} 项」单测，实际 {actual} 项；文档跟着代码走",
                f"README.md:{line_of(text, m.start())}",
            )


SCREENSHOT_ENV_RE = re.compile(r"A6STUDIO_SCREENSHOT_(PANE|ACTION)=([A-Za-z0-9_|]+)")
README_FKEY_RE = re.compile(r"\bF(\d{1,2})\b")
DOLLAR_REF_RE = re.compile(r"\$[A-Za-z_][A-Za-z0-9_]*")


def _when_case_labels(text: str, marker: str) -> set[str]:
    """提取 marker 所在 when 分支里的字符串标签（用于核对文档写的截图环境变量取值）。"""
    lines = text.splitlines()
    start = next((i for i, line in enumerate(lines) if marker in line), None)
    if start is None:
        return set()
    i = start
    while i < len(lines) and "when (" not in lines[i]:
        i += 1
    if i >= len(lines):
        return set()
    indent = len(lines[i]) - len(lines[i].lstrip())
    labels: set[str] = set()
    i += 1
    while i < len(lines):
        line = lines[i]
        if line.strip() == "}" and len(line) - len(line.lstrip()) == indent:
            break
        m = re.match(r'\s*"([A-Za-z0-9_-]+)"\s*->', line)
        if m:
            labels.add(m.group(1))
        i += 1
    return labels


def doc_code_ref_warnings(readme_text: str, main_text: str, shortcuts_text: str, source_text: str) -> list[tuple[str, int]]:
    """README 里写的截图环境变量 / 快捷键 / 伪 API 必须能在源码里找到。"""
    warnings: list[tuple[str, int]] = []
    main_labels = {
        "PANE": _when_case_labels(main_text, 'when (System.getenv("A6STUDIO_SCREENSHOT_PANE")'),
        "ACTION": _when_case_labels(main_text, "when (action)"),
    }
    for m in SCREENSHOT_ENV_RE.finditer(readme_text):
        kind = m.group(1)
        values = m.group(2).split("|")
        actual = main_labels[kind]
        if actual:
            missing = [v for v in values if v not in actual]
            if missing:
                warnings.append((
                    f"README 的 A6STUDIO_SCREENSHOT_{kind} 写了代码不支持的值 {', '.join(missing)}"
                    f"（支持：{'|'.join(sorted(actual))}）",
                    m.start(),
                ))
    fkeys_code = set(re.findall(r"Key\.F(\d+)", shortcuts_text))
    if fkeys_code:
        for m in README_FKEY_RE.finditer(readme_text):
            if m.group(1) not in fkeys_code:
                existing = ", ".join("F" + k for k in sorted(fkeys_code, key=int))
                warnings.append((
                    f"README 提到 F{m.group(1)} 快捷键，但 Shortcuts.kt 没有绑定（现有：{existing}）",
                    m.start(),
                ))
    if source_text:
        for m in DOLLAR_REF_RE.finditer(readme_text):
            ref = m.group(0)
            if ref not in source_text:
                warnings.append((f"README 引用 {ref}，但源码里找不到同名标识符", m.start()))
    stale_index = readme_text.find("测试页")
    if stale_index >= 0:
        warnings.append(("README 仍提到已不存在的「测试页」（当前 Pane 只有代码/运行/诊断/真机/AI·抓包/帮助）", stale_index))
    return warnings


def check_doc_code_refs(report: Report) -> None:
    readme = ROOT / "README.md"
    main = ROOT / "desktop" / "src" / "jvmMain" / "kotlin" / "com" / "autojs6" / "studio" / "desktop" / "Main.kt"
    shortcuts = ROOT / "shared" / "src" / "commonMain" / "kotlin" / "com" / "autojs6" / "studio" / "ui" / "Shortcuts.kt"
    if not (readme.exists() and main.exists() and shortcuts.exists()):
        return
    source_text = "\n".join(read_text(p) for p in kotlin_files() if not is_test_file(p))
    text = read_text(readme)
    for message, index in doc_code_ref_warnings(
        text, read_text(main), read_text(shortcuts), source_text
    ):
        report.warn("doc-drift", message, f"README.md:{line_of(text, index)}")


def version_code(version: str) -> int:
    """与 shared 的 VersionCode.of 同口径：major * 10000 + minor * 100 + patch。

    非法版本号抛 ValueError；每段限制在 0..99，保证相邻版本不会撞号。
    """
    m = VERSION_RE.match(version.strip())
    if not m:
        raise ValueError(f"版本号必须形如 x.y.z：{version!r}")
    major, minor, patch = (int(g) for g in m.groups())
    if not all(0 <= n <= 99 for n in (major, minor, patch)):
        raise ValueError(f"版本号每段必须在 0..99：{version!r}")
    return major * 10000 + minor * 100 + patch


def _squash(text: str) -> str:
    """去掉所有空白，便于忽略换行/缩进后比较同一段表达式。"""
    return re.sub(r"\s+", "", text)


def version_code_derivation_errors(build_text: str) -> list[str]:
    """检查 build.gradle.kts 里的 versionCode 是否由版本号推导（而不是手写字面量）。"""
    errors: list[str] = []
    if re.search(r"\bversionCode\s*=\s*\d+", build_text):
        errors.append("versionCode 写死了字面量；应由版本号推导（major*10000+minor*100+patch）")
    if not re.search(r"\bversionCode\s*=\s*versionCodeOf\s*\(", build_text):
        errors.append("versionCode 应由 versionCodeOf(...) 推导；见 config/VersionCode.kt")
    if VERSION_CODE_FORMULA not in _squash(build_text):
        errors.append("androidApp 的 versionCode 公式必须与 VersionCode 一致："
                      "major*10000+minor*100+patch")
    return errors


def studio_package_literal_lines(text: str) -> list[int]:
    """返回写了 Studio 自身包名字面量的行号；注释行不算。"""
    lines: list[int] = []
    for i, line in enumerate(text.splitlines(), 1):
        stripped = line.lstrip()
        if stripped.startswith("//") or stripped.startswith("*"):
            continue
        if STUDIO_PKG_RE.search(line):
            lines.append(i)
    return lines


def check_studio_package_single_source(report: Report) -> None:
    """shared/ 里不得把 Studio 包名写成运行时字面量，必须走 StudioAppIds 单一来源。

    允许 package/import 声明与全限定符号引用（它们不带引号），也不查测试文件。
    """
    shared = ROOT / "shared"
    if not shared.exists():
        return
    for path in sorted(shared.rglob("*.kt")):
        if is_test_file(path):
            continue
        r = rel(path)
        if r == STUDIO_APP_IDS:
            continue
        for line in studio_package_literal_lines(read_text(path)):
            report.error(
                "studio-package",
                "Studio 自身包名写死；请用 StudioAppIds.isStudio(...)",
                f"{r}:{line}",
            )


def check_version_single_source(report: Report) -> None:
    props = ROOT / "gradle.properties"
    if not props.exists():
        return
    m = re.search(r"^a6studio\.version=(.+)$", read_text(props), re.MULTILINE)
    if not m:
        report.error("version", "gradle.properties 缺少 a6studio.version（版本号唯一来源）")
        return
    version = m.group(1).strip()

    # 版本号必须能解析成 x.y.z，否则 androidApp 构建时 versionCodeOf 会直接失败。
    try:
        version_code(version)
    except ValueError as e:
        report.error("version", f"gradle.properties 的版本号无法推导 versionCode：{e}")

    for path in [ROOT / "androidApp" / "build.gradle.kts", ROOT / "desktop" / "build.gradle.kts"]:
        if not path.exists():
            continue
        body = read_text(path)
        if re.search(r"versionName\s*=\s*\"", body):
            report.error("version", "versionName 写成了字面量；应读 a6studio.version", rel(path))
        if re.search(r"packageVersion\s*=\s*\"", body):
            report.error("version", "packageVersion 写成了字面量；应读 a6studio.version", rel(path))

    android_build = ROOT / "androidApp" / "build.gradle.kts"
    if android_build.exists():
        for msg in version_code_derivation_errors(read_text(android_build)):
            report.error("version", msg, rel(android_build))

    version_code_kt = ROOT / VERSION_CODE_KT
    if not version_code_kt.exists():
        report.error("version", "缺少 config/VersionCode.kt（versionCode 推导的唯一口径）")
    elif VERSION_CODE_FORMULA not in _squash(read_text(version_code_kt)):
        report.error("version", "VersionCode.kt 的公式必须为 major*10000+minor*100+patch", rel(version_code_kt))

    notes = ROOT / "docs" / "release-notes.md"
    if notes.exists() and f"## v{version}" not in read_text(notes):
        report.warn(
            "version",
            f"docs/release-notes.md 里没有 v{version} 小节（发版时 release-notes.py 会切不出说明）",
        )


def check_duplicate_ui_colors(report: Report) -> None:
    """同一串颜色字面量在多处重复 = 语义色没有归位。"""
    seen: dict[str, list[str]] = {}
    for path in kotlin_files():
        # 定义点（Theme / 语法高亮 / 叠加层色板）本来就会与调用点重复，不参与统计。
        if rel(path) in COLOR_ALLOWLIST:
            continue
        for i, line in enumerate(read_text(path).splitlines(), 1):
            for m in HARDCODED_COLOR_RE.finditer(line):
                seen.setdefault(m.group(0), []).append(f"{rel(path)}:{i}")
    for color, places in sorted(seen.items()):
        files = {p.rsplit(":", 1)[0] for p in places}
        if len(files) > 1:
            report.warn(
                "duplicate-color",
                f"{color} 在 {len(files)} 个文件里各写了一遍：{', '.join(sorted(files))}；提到一处共用常量",
            )


def license_text_errors(text: str | None) -> list[str]:
    """LICENSE 正文是否就是 [LICENSE_HEADING] 的正文；缺文件时单独报一条。"""
    if text is None:
        return ["仓库根目录缺少 LICENSE（安装包 copyright 已声明 MPL-2.0；没有它 GitHub 会显示 no license，"
                "任何人都拿不到复用授权）"]
    if LICENSE_HEADING not in text:
        return [f"LICENSE 里没有 {LICENSE_HEADING!r} 的标题行，正文可能被改写或截断"]
    return []


def install_copyright_errors(build_text: str) -> list[str]:
    """desktop 的 nativeDistributions.copyright 是否与 LICENSE 的 SPDX 标识一致。"""
    m = re.search(r'copyright\s*=\s*"([^"]*)"', build_text)
    if not m:
        return ["desktop 的 nativeDistributions.copyright 缺失（MSI 的应用列表里会显示 Unknown）"]
    declared = m.group(1).strip()
    if declared.upper() != LICENSE_SPDX.upper():
        return [f"MSI copyright 写的是 {declared!r}，与 LICENSE 的 {LICENSE_SPDX} 不一致；两处必须同步改"]
    return []


def check_license_matches_installer(report: Report) -> None:
    """LICENSE 与安装包版权声明必须一致。

    这两处最容易只改一边：换了许可（或加了个 LICENSE）却忘了安装包里的说明，或者反过来——
    MSI 里写着 MPL-2.0，而仓库根目录根本没有 LICENSE。后者在法律上等于「保留所有权利」，
    读 README 的人以为能复用，实际没有任何授权。
    """
    lic = ROOT / LICENSE_FILE
    for msg in license_text_errors(read_text(lic) if lic.exists() else None):
        report.error("license", msg, LICENSE_FILE)

    build = ROOT / "desktop" / "build.gradle.kts"
    body = read_text(build) if build.exists() else ""
    for msg in install_copyright_errors(body):
        report.error("license", msg, rel(build) if build.exists() else "desktop/build.gradle.kts")


def preset_token_file_name(source: str) -> str | None:
    """从 PresetTokens.kt 里取 `const val PATH = "..."` 的文件名。"""
    m = re.search(r'const val PATH = "([^"]+)"', source)
    return m.group(1) if m else None


def credential_backup_errors(
    names: list[str], xml_texts: dict[str, str], shared_source: str
) -> list[str]:
    """每个凭据文件都必须：① 名字仍是 shared 源码里的字面量；② 被两份备份规则精确排除。

    ① 防的是「改了常量名、XML 还写旧名」——两边都不报错，排除规则静默失效；
    ② 防的是「新增了一个存令牌的文件，忘了加排除」，那正是 tokens.presets.local.json 踩过的坑。
    """
    errors: list[str] = []
    for name in names:
        if f'"{name}"' not in shared_source:
            errors.append(
                f"凭据文件名 {name!r} 在 shared 源码里找不到：常量可能改名了，备份排除规则会随之失效"
            )
        for path, text in xml_texts.items():
            if f'path="{name}"' not in text:
                errors.append(
                    f"{path} 没有排除凭据文件 {name}：它会随云备份 / 换机迁移出境"
                )
    return errors


def check_credential_backup_exclusions(report: Report) -> None:
    """令牌类文件不得随 Android 云备份与换机迁移带走（见 SECURITY.md 的凭据清单）。"""
    names = list(SENSITIVE_FILES)
    preset_kt = ROOT / PRESET_TOKENS_KT
    if preset_kt.exists():
        preset = preset_token_file_name(read_text(preset_kt))
        if preset is None:
            report.error("backup-exclusion", "PresetTokens.kt 里没有 const val PATH，无法核对排除规则",
                         PRESET_TOKENS_KT)
        elif preset not in names:
            names.append(preset)

    xml_texts = {
        name: read_text(ROOT / name) for name in BACKUP_RULE_FILES if (ROOT / name).exists()
    }
    if len(xml_texts) != len(BACKUP_RULE_FILES):
        report.error("backup-exclusion", "缺少 Android 备份规则文件（backup_rules.xml / data_extraction_rules.xml）")
        return

    shared = ROOT / "shared" / "src"
    shared_source = "\n".join(read_text(p) for p in sorted(shared.rglob("*.kt"))) if shared.exists() else ""
    for msg in credential_backup_errors(names, xml_texts, shared_source):
        report.error("backup-exclusion", msg)


CHECKS = [
    check_hardcoded_colors,
    check_duplicate_ui_colors,
    check_println,
    check_placeholders,
    check_file_size,
    check_inline_regex,
    check_doc_test_count,
    check_doc_code_refs,
    check_version_single_source,
    check_license_matches_installer,
    check_credential_backup_exclusions,
    check_studio_package_single_source,
]


# ─────────────────────────────────────────────────────────────────
# 输出
# ─────────────────────────────────────────────────────────────────

ICON = {"error": "✗", "warn": "!", "info": "·"}


def print_report(report: Report) -> None:
    grouped: dict[str, list[Finding]] = {}
    for f in report.findings:
        grouped.setdefault(f.rule, []).append(f)

    for rule in sorted(grouped):
        items = grouped[rule]
        worst = "error" if any(i.severity == "error" for i in items) else (
            "warn" if any(i.severity == "warn" for i in items) else "info"
        )
        print(f"\n[{worst.upper()}] {rule}  ({len(items)} 条)")
        for item in items:
            where = f"  {item.location}" if item.location else ""
            print(f"  {ICON[item.severity]} {item.message}{where}")

    print()
    print(f"合计：{len(report.errors)} error / {len(report.warnings)} warn / "
          f"{len(report.findings) - len(report.errors) - len(report.warnings)} info")


def _force_utf8_stdio() -> None:
    """Windows 默认 GBK 控制台打印 ✗ / 中文时会 UnicodeEncodeError；统一改成 UTF-8 并容错。"""
    for stream in (sys.stdout, sys.stderr):
        reconfigure = getattr(stream, "reconfigure", None)
        if reconfigure is not None:
            try:
                reconfigure(encoding="utf-8", errors="replace")
            except (AttributeError, ValueError, OSError):
                pass


def main(argv: list[str]) -> int:
    _force_utf8_stdio()
    parser = argparse.ArgumentParser(description="AutoJs6 Studio 仓库自检（无需 JDK）")
    parser.add_argument("--strict", action="store_true", help="warning 也当失败")
    parser.add_argument("--json", action="store_true", help="输出 JSON")
    args = parser.parse_args(argv)

    report = Report()
    for check in CHECKS:
        check(report)

    if args.json:
        print(json.dumps(
            {
                "errors": len(report.errors),
                "warnings": len(report.warnings),
                "findings": [f.__dict__ for f in report.findings],
            },
            ensure_ascii=False,
            indent=2,
        ))
    else:
        print_report(report)

    if report.errors:
        return 1
    if args.strict and report.warnings:
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
