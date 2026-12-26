#!/usr/bin/env python3
"""对 mcp.txt 里列出的每台手机跑一遍真机链路（LiveMcpTest）。

CI 跑不了这一步：GitHub 的 runner 在你家局域网外面，连不到 192.168.x.x，而且令牌不该进仓库。
所以真机验证只能在本机跑，这个脚本把「改环境变量 → 找对设备 → 看日志」压成一条命令。

配置文件就是 AutoJs6 插件页导出的 MCP 配置，可以有多段（多个 JSON 对象直接拼接）：

    {"mcpServers": {"AutoJs6-Oneplus-12": {"url": "http://192.0.2.10:9637/mcp",
      "headers": {"Authorization": "Bearer <令牌>"}}}}
    {"mcpServers": {"AutoJs6-Meizu-17-Pro": {"url": "http://192.0.2.20:9637/mcp", ...}}}

    python tools/live-check.py --config mcp.txt

USB 直连（桌面端真机页「通过 USB 连接」走的那条路）用真实 adb 建通道再握手，需要手机插着数据线、打开 USB 调试，
并在 AutoJs6 里打开 MCP Server：

    python tools/live-check.py --usb
    python tools/live-check.py --usb --device Meizu

手机上 AutoJs6 被系统清理或重启过后，MCP Server 可能停掉监听——抽屉里的开关看起来还是开着的，端口却没人听；
把它打开一次就恢复。所以 --usb 会先用 adb 把 AutoJs6 的主界面拉到前台再测。通道地址固定，分不清插的是哪一台，
于是逐台拿 mcp.txt 里的令牌去试，哪台应答就算哪台。

令牌只在本进程的环境变量里出现，打印时打码。
"""

from __future__ import annotations

import argparse
import json
import os
import pathlib
import re
import subprocess
import sys
import time

ROOT = pathlib.Path(__file__).resolve().parent.parent
RESULT = ROOT / "shared" / "build" / "test-results" / "jvmTest" / "TEST-com.autojs6.studio.LiveMcpTest.xml"
TEST = "com.autojs6.studio.LiveMcpTest"
AUTOJS6_MAIN = "org.autojs.autojs6/org.autojs.autojs.ui.main.MainActivity"


def load_servers(path: pathlib.Path) -> list[tuple[str, dict]]:
    """读取一份或多份拼接的 MCP 配置（AutoJs6 导出的文件常是两段 JSON 摞在一起）。"""
    # AutoJs6 在 Windows 上导出的配置常带 UTF-8 BOM；用 utf-8 读会把 BOM 当成第一个字符，
    # 下面的 raw_decode 直接抛 JSONDecodeError。
    text = path.read_text(encoding="utf-8-sig")
    dec = json.JSONDecoder()
    servers: list[tuple[str, dict]] = []
    i = 0
    while i < len(text):
        if text[i].isspace():
            i += 1
            continue
        obj, i = dec.raw_decode(text, i)
        servers += list((obj.get("mcpServers") or {}).items())
    if not servers:
        raise SystemExit(f"{path} 里没有 mcpServers")
    return servers


def mask(token: str) -> str:
    # 只露末 2 位：足以核对「是不是这台设备的令牌」，又不泄露前缀（前缀熵低时可能被猜出）。
    return f"…{token[-2:]}" if len(token) > 2 else "…"


def gradlew() -> str:
    # 绝对路径：subprocess 在 Windows 上不会在 cwd 里找 gradlew.bat。
    return str(ROOT / ("gradlew.bat" if sys.platform == "win32" else "gradlew"))


def bring_autojs6_forward() -> None:
    """把 AutoJs6 打开一次：它被系统清理过后 MCP Server 可能停了监听，而开关显示还是开着的。"""
    try:
        subprocess.run(["adb", "shell", "am", "start", "-n", AUTOJS6_MAIN], capture_output=True, text=True, timeout=15)
        time.sleep(2)
    except (OSError, subprocess.SubprocessError) as e:
        print(f"  没能把 AutoJs6 拉到前台（{type(e).__name__}），继续尝试")


def run_one(name: str, cfg: dict, usb: bool = False) -> bool:
    url = cfg.get("url", "")
    token = (cfg.get("headers") or {}).get("Authorization", "").removeprefix("Bearer ").strip()
    print(f"\n=== {name}  {'（USB 直连）' if usb else ''}{url}  token={mask(token)}")
    env = dict(os.environ, A6_MCP_TOKEN=token)
    if usb:
        # 只跑 USB 用例：它自己用真实 adb 建通道，不需要地址；不给地址，走局域网的用例会自己跳过。
        env["A6_USB_LIVE"] = "1"
        env.pop("A6_MCP_URL", None)
    else:
        env["A6_MCP_URL"] = url
    RESULT.unlink(missing_ok=True)
    proc = subprocess.run(
        [gradlew(), ":shared:jvmTest", "--offline", "--console=plain", "--tests", TEST],
        cwd=ROOT, env=env, capture_output=True, text=True, encoding="utf-8", errors="replace",
    )
    if not RESULT.exists():
        print(proc.stdout[-2000:] or proc.stderr[-2000:])
        print("FAIL：没有产生测试结果（编译失败或任务被跳过）")
        return False

    xml = RESULT.read_text(encoding="utf-8", errors="replace")
    # 第一条 LIVE 和 CDATA 开头在同一行，所以先取出 CDATA 再按行过滤。
    body = re.search(r"<!\[CDATA\[(.*?)\]\]>", xml, re.S)
    for line in (body.group(1) if body else xml).splitlines():
        if line.startswith(("LIVE ", "USB LIVE ", "SKIP ")):
            print("  " + line.strip())
    failure = re.search(r"<failure[^>]*>(.*?)</failure>", xml, re.S)
    if failure:
        first = failure.group(1).strip().splitlines()[0]
        print("  FAIL: " + first[:300])
        if usb and "prematurely closed" in first:
            print("  提示：电脑这头的通道建上了，但手机上没人应答。多半是 MCP Server 停了监听而开关显示还是开着的"
                  "（AutoJs6 被系统清理过后会这样）——把它打开一次再试。用 adb forward 建的通道在手机那边不通时，"
                  "表现就是「连接被提前关闭」而不是「连接被拒绝」。")
        return False
    skipped = "SKIP UsbLive" if usb else "SKIP LiveMcpTest"
    if skipped in xml:
        print(f"  FAIL：测试自己跳过了，说明环境变量没传进去（{skipped.strip()}）")
        return False
    return proc.returncode == 0


def main() -> int:
    try:
        sys.stdout.reconfigure(encoding="utf-8")
    except (AttributeError, ValueError):
        pass

    ap = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    ap.add_argument("--config", default=str(ROOT / "mcp.txt"),
                    help="MCP 配置文件（默认仓库根目录的 mcp.txt，已在 .gitignore 里）")
    ap.add_argument("--usb", action="store_true",
                    help="改测 USB 直连：用真实 adb 建通道再握手（手机要插着线，并打开 USB 调试和 MCP Server）")
    ap.add_argument("--device", help="只测名字里包含这个关键字的设备")
    args = ap.parse_args()

    path = pathlib.Path(args.config)
    if not path.exists():
        raise SystemExit(f"找不到 {path}：从 AutoJs6 插件页复制 MCP 配置存成它（令牌不要提交）")

    servers = load_servers(path)
    if args.device:
        servers = [(name, cfg) for name, cfg in servers if args.device.lower() in name.lower()]
        if not servers:
            raise SystemExit(f"{path} 里没有名字包含「{args.device}」的设备")
    print(f"{path} 里 {len(servers)} 台设备{'（USB 直连）' if args.usb else ''}")
    if args.usb:
        bring_autojs6_forward()

    results: list[tuple[str, bool]] = []
    for name, cfg in servers:
        ok = run_one(name, cfg, usb=args.usb)
        results.append((name, ok))
        # USB 通道后面只会插着一台手机：有一台应答了，剩下的令牌必然不对，不用再试。
        if args.usb and ok:
            break

    print("\n==== 汇总")
    for name, ok in results:
        print(f"  {'PASS' if ok else 'FAIL'}  {name}")
    return 0 if all(ok for _, ok in results) else 1


if __name__ == "__main__":
    sys.exit(main())
