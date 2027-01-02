#!/usr/bin/env python3
"""Fake AutoJs6 MCP server for offline picker / tool / bridge verification.

Implements the JSON-RPC surface the Studio client uses:
  initialize -> notifications/initialized -> tools/list -> tools/call
Includes a 9-node UI tree fixture (with two duplicate 「立即领取」 buttons to test
picker uniqueness checks). Binds 127.0.0.1 by default; pass --host 0.0.0.0 when needed.
"""
import argparse
import json
import re
import sys
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

WINDOW = {
    "packageName": "com.jingdong.app.mall",
    "activityName": "com.jd.lib.ttt.page.TTTMultiPageActivity",
    "bounds": {"left": 0, "top": 0, "right": 1080, "bottom": 2376},
}

TINY_PNG_B64 = (
    "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8BQDwAEhQGAhKmMIQAAAABJRU5ErkJggg=="
)


def _node(depth, index, child_count, class_name, bounds, **extra):
    base = {
        "depth": depth,
        "index": index,
        "childCount": child_count,
        "className": class_name,
        "text": "",
        "desc": "",
        "id": "",
        "bounds": bounds,
        "center": [
            round((bounds["left"] + bounds["right"]) / 2),
            round((bounds["top"] + bounds["bottom"]) / 2),
        ],
        "visible": True,
        "enabled": True,
        "clickable": False,
        "longClickable": False,
        "scrollable": False,
        "checkable": False,
        "checked": False,
        "editable": False,
        "focused": False,
        "selected": False,
    }
    base.update(extra)
    return base


def _b(left, top, right, bottom):
    return {"left": left, "top": top, "right": right, "bottom": bottom}


FIXTURE_NODES = [
    _node(0, -1, 2, "android.widget.FrameLayout", _b(0, 0, 1080, 2376)),
    _node(1, 0, 4, "android.widget.LinearLayout", _b(0, 0, 1080, 2328), id="com.jingdong.app.mall:id/layout_main"),
    _node(2, 0, 0, "android.widget.TextView", _b(60, 120, 420, 200), text="领券中心"),
    _node(2, 1, 1, "android.view.ViewGroup", _b(580, 280, 1020, 440), id="com.jingdong.app.mall:id/coupon-sign-wrap"),
    _node(2, 1, 0, "android.widget.Button", _b(600, 300, 1000, 420), text="天天领豆", id="com.jingdong.app.mall:id/coupon-sign", clickable=True),
    _node(2, 2, 0, "android.widget.Button", _b(80, 520, 500, 620), text="立即领取", clickable=True),
    _node(2, 3, 0, "android.widget.Button", _b(560, 520, 1000, 620), text="立即领取", clickable=True),
    _node(1, 1, 2, "android.view.ViewGroup", _b(0, 700, 1080, 2328), id="com.jingdong.app.mall:id/ttt_layout_id_root"),
    _node(2, 0, 0, "android.view.View", _b(40, 760, 520, 860), desc="更多任务", id="com.jingdong.app.mall:id/coupon-left-entry", clickable=True),
    _node(2, 1, 0, "android.widget.ImageView", _b(900, 760, 1040, 860), clickable=True),
]


def _match_node(node, sel):
    for k, v in (sel or {}).items():
        if k == "text":
            if node.get("text", "") != v:
                return False
        elif k == "textContains":
            if str(v) not in node.get("text", ""):
                return False
        elif k == "textMatches":
            if not re.search(str(v), node.get("text", "")):
                return False
        elif k == "desc":
            if node.get("desc", "") != v:
                return False
        elif k == "descContains":
            if str(v) not in node.get("desc", ""):
                return False
        elif k == "descMatches":
            if not re.search(str(v), node.get("desc", "")):
                return False
        elif k == "id":
            if node.get("id", "") != v:
                return False
        elif k == "idMatches":
            if not re.search(str(v), node.get("id", "")):
                return False
        elif k == "className":
            if node.get("className", "") != v:
                return False
        elif k == "boundsInside":
            b = node["bounds"]
            if not (b["left"] >= v["left"] and b["top"] >= v["top"] and b["right"] <= v["right"] and b["bottom"] <= v["bottom"]):
                return False
        elif k == "boundsContains":
            b = node["bounds"]
            if not (b["left"] <= v["left"] and b["top"] <= v["top"] and b["right"] >= v["right"] and b["bottom"] >= v["bottom"]):
                return False
        elif k in ("clickable", "enabled", "scrollable"):
            if bool(node.get(k)) != bool(v):
                return False
        else:
            return False
    return True

TOOLS = [
    # ---- script 组（前缀 script_）----
    {"name": "script_run", "description": "在 AutoJs6 里运行脚本，可等待完成并收集输出。",
     "inputSchema": {"type": "object", "properties": {
         "source": {"type": "string", "description": "要执行的 JavaScript 源码"},
         "name": {"type": "string", "description": "脚本名称（仅用于显示与日志）"},
         "waitForCompletion": {"type": "boolean", "description": "是否等待脚本执行完才返回"},
         "timeoutMs": {"type": "integer", "description": "等待超时毫秒", "default": 60000},
         "captureConsole": {"type": "boolean", "description": "是否捕获 console 输出"},
         "arguments": {"type": "object", "description": "传给脚本的实参对象"}},
         "required": ["source"]}},
    {"name": "script_stop", "description": "按 executionId 停止一个运行中的脚本。",
     "inputSchema": {"type": "object", "properties": {
         "executionId": {"type": "integer", "description": "脚本执行 ID"}},
         "required": ["executionId"]}},
    {"name": "script_stop_all", "description": "停止所有正在运行的脚本。",
     "inputSchema": {"type": "object", "properties": {}}},
    {"name": "script_list", "description": "列出当前运行的脚本。",
     "inputSchema": {"type": "object", "properties": {}}},
    {"name": "script_catalog", "description": "列出已注册可供模型运行的 @agent 脚本。",
     "inputSchema": {"type": "object", "properties": {"tag": {"type": "string"}, "limit": {"type": "integer"}}}},
    {"name": "script_registered_run", "description": "运行已注册 @agent 脚本并返回结果。",
     "inputSchema": {"type": "object", "properties": {"id": {"type": "string"}, "arguments": {"type": "object"}}, "required": ["id"]}},
    {"name": "editor_open", "description": "在手机编辑器打开指定文件并定位到行。",
     "inputSchema": {"type": "object", "properties": {"path": {"type": "string"}, "line": {"type": "integer"}, "column": {"type": "integer"}}, "required": ["path"]}},
    # ---- app 组（前缀 app_）----
    {"name": "app_launch", "description": "启动一个已安装的应用。",
     "inputSchema": {"type": "object", "properties": {
         "packageName": {"type": "string", "description": "应用包名"},
         "waitForForeground": {"type": "boolean", "description": "是否等待应用进入前台"}},
         "required": ["packageName"]}},
    {"name": "app_list", "description": "列出所有已安装应用。",
     "inputSchema": {"type": "object", "properties": {
         "includeSystem": {"type": "boolean", "description": "是否包含系统应用"}}}},
    {"name": "app_kill", "description": "结束指定应用进程。",
     "inputSchema": {"type": "object", "properties": {
         "packageName": {"type": "string", "description": "应用包名"}},
         "required": ["packageName"]}},
    # ---- ui 组（前缀 ui_）----
    {"name": "ui_dump", "description": "读取当前界面的无障碍控件树。",
     "inputSchema": {"type": "object", "properties": {
         "format": {"type": "string", "description": "输出格式", "enum": ["json", "text"], "default": "json"},
         "maxNodes": {"type": "integer", "description": "最大节点数", "default": 400},
         "maxDepth": {"type": "integer", "description": "最大深度", "default": 32},
         "visibleOnly": {"type": "boolean", "description": "只保留可见节点", "default": True}},
         "required": []}},
    {"name": "ui_find", "description": "按选择器查找控件。",
     "inputSchema": {"type": "object", "properties": {
         "selector": {"type": "object", "description": "选择器对象，如 {\"text\": \"首页\"}"},
         "limit": {"type": "integer", "description": "最多返回几个", "default": 20}},
         "required": ["selector"]}},
    {"name": "ui_explain_selector", "description": "解释选择器匹配逻辑。",
     "inputSchema": {"type": "object", "properties": {
         "selector": {"type": "object", "description": "选择器对象"}},
         "required": ["selector"]}},
    {"name": "ui_current_window", "description": "读取当前前台窗口信息。",
     "inputSchema": {"type": "object", "properties": {}}},
    # ---- files 组（前缀 files_）----
    {"name": "files_read", "description": "读取文件内容。",
     "inputSchema": {"type": "object", "properties": {
         "path": {"type": "string", "description": "文件绝对路径"},
         "encoding": {"type": "string", "description": "编码", "enum": ["utf-8", "utf-16", "gbk"], "default": "utf-8"}},
         "required": ["path"]}},
    {"name": "files_write", "description": "写入文件。",
     "inputSchema": {"type": "object", "properties": {
         "path": {"type": "string", "description": "文件绝对路径"},
         "content": {"type": "string", "description": "内容"},
         "encoding": {"type": "string", "description": "编码", "default": "utf-8"},
         "append": {"type": "boolean", "description": "是否追加", "default": False}},
         "required": ["path", "content"]}},
    {"name": "files_list", "description": "列出目录内容。",
     "inputSchema": {"type": "object", "properties": {
         "path": {"type": "string", "description": "目录路径"}},
         "required": ["path"]}},
    # ---- device 组（前缀 device_）----
    {"name": "device_info", "description": "读取设备与 AutoJs6 环境信息。",
     "inputSchema": {"type": "object", "properties": {}}},
    {"name": "device_ping", "description": "连通性测试。",
     "inputSchema": {"type": "object", "properties": {}}},
    {"name": "device_battery", "description": "读取电池电量。",
     "inputSchema": {"type": "object", "properties": {}}},
    # ---- screen 组（前缀 screen_）----
    {"name": "screen_capture", "description": "截取当前屏幕。",
     "inputSchema": {"type": "object", "properties": {
         "format": {"type": "string", "description": "图片格式", "enum": ["jpeg", "png"], "default": "jpeg"},
         "quality": {"type": "integer", "description": "JPEG 质量 1-100", "default": 70},
         "maxWidth": {"type": "integer", "description": "最大宽度", "default": 1080},
         "annotate": {"type": "boolean", "description": "是否叠加 Set-of-Mark 编号框", "default": False}},
         "required": []}},
    # ---- shell 组（前缀 shell_）----
    {"name": "shell_exec", "description": "执行一条 shell 命令。",
     "inputSchema": {"type": "object", "properties": {
         "cmd": {"type": "string", "description": "命令内容"},
         "timeoutMs": {"type": "integer", "description": "超时毫秒", "default": 10000}},
         "required": ["cmd"]}},
    # ---- console / clipboard / http / image / ocr / media 组 ----
    {"name": "console_tail", "description": "读取 AutoJs6 控制台最近输出。",
     "inputSchema": {"type": "object", "properties": {
         "lines": {"type": "integer", "description": "行数", "default": 100},
         "sinceId": {"type": "integer", "description": "增量游标 ID"},
         "level": {"type": "string", "description": "日志级别过滤"}},
         "required": []}},
    {"name": "clipboard_get", "description": "读取剪贴板。",
     "inputSchema": {"type": "object", "properties": {}}},
    {"name": "clipboard_set", "description": "写入剪贴板。",
     "inputSchema": {"type": "object", "properties": {
         "text": {"type": "string", "description": "文本内容"}},
         "required": ["text"]}},
    {"name": "http_get", "description": "发起 HTTP GET 请求。",
     "inputSchema": {"type": "object", "properties": {
         "url": {"type": "string", "description": "URL"},
         "timeoutMs": {"type": "integer", "description": "超时毫秒", "default": 10000}},
         "required": ["url"]}},
    {"name": "image_match", "description": "在屏幕截图中查找模板图。",
     "inputSchema": {"type": "object", "properties": {
         "templatePath": {"type": "string", "description": "模板图路径"},
         "threshold": {"type": "number", "description": "相似度阈值", "default": 0.85}},
         "required": ["templatePath"]}},
    {"name": "ocr_recognize", "description": "识别屏幕文字。",
     "inputSchema": {"type": "object", "properties": {
         "language": {"type": "string", "description": "语言", "enum": ["chinese", "english"], "default": "chinese"}},
         "required": []}},
    {"name": "media_volume", "description": "读取或设置媒体音量。",
     "inputSchema": {"type": "object", "properties": {
         "action": {"type": "string", "description": "操作", "enum": ["get", "set"], "default": "get"},
         "level": {"type": "integer", "description": "音量级别（set 时）"}},
         "required": []}},
]


class Handler(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"

    def log_message(self, fmt, *args):
        sys.stderr.write("[mcp-fake] %s\n" % (fmt % args))

    def _send(self, code, obj):
        body = json.dumps(obj, ensure_ascii=False).encode("utf-8")
        self.send_response(code)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def do_POST(self):
        length = int(self.headers.get("Content-Length", "0"))
        try:
            req = json.loads(self.rfile.read(length).decode("utf-8"))
        except Exception:
            self._send(400, {"jsonrpc": "2.0", "id": None, "error": {"code": -32700, "message": "parse error"}})
            return
        method = req.get("method")
        rid = req.get("id")
        if method == "initialize":
            result = {
                "protocolVersion": "2025-11-25",
                "capabilities": {"tools": {}, "resources": {}, "prompts": {}},
                "serverInfo": {"name": "fake-autojs6-mcp", "version": "1.4.0"},
            }
            self._send(200, {"jsonrpc": "2.0", "id": rid, "result": result})
        elif method == "notifications/initialized":
            self.send_response(202)
            self.send_header("Content-Length", "0")
            self.end_headers()
        elif method == "tools/list":
            self._send(200, {"jsonrpc": "2.0", "id": rid, "result": {"tools": TOOLS}})
        elif method == "resources/list":
            self._send(200, {"jsonrpc": "2.0", "id": rid, "result": {"resources": [
                {"uri": "autojs6://samples/hello.js", "name": "hello.js", "description": "AutoJs6 6.8.1 示例"}
            ]}})
        elif method == "resources/read":
            uri = (req.get("params") or {}).get("uri", "")
            self._send(200, {"jsonrpc": "2.0", "id": rid, "result": {"contents": [
                {"uri": uri, "mimeType": "text/javascript", "text": "\"auto\";\nsmartClick(text(\"确定\"), { timeout: 3000 });\n"}
            ]}})
        elif method == "prompts/list":
            self._send(200, {"jsonrpc": "2.0", "id": rid, "result": {"prompts": [
                {"name": "debug_selector", "description": "诊断 AutoJs6 选择器不匹配原因"}
            ]}})
        elif method == "prompts/get":
            pname = (req.get("params") or {}).get("name", "")
            self._send(200, {"jsonrpc": "2.0", "id": rid, "result": {"messages": [
                {"role": "user", "content": {"type": "text", "text": "Prompt(%s): 使用 smartClick 与 select() 定位控件。" % pname}}
            ]}})
        elif method == "tools/call":
            params = req.get("params") or {}
            name = params.get("name", "")
            args = params.get("arguments") or {}
            if name == "screen_capture":
                meta = {"width": 1080, "height": 2376, "format": "png", "mock": True}
                self._send(200, {"jsonrpc": "2.0", "id": rid, "result": {
                    "content": [
                        {"type": "text", "text": json.dumps(meta, ensure_ascii=False)},
                        {"type": "image", "data": TINY_PNG_B64, "mimeType": "image/png"},
                    ],
                    "structuredContent": meta,
                    "isError": False,
                }})
                return
            payload = {"ok": True, "tool": name}
            if name == "device_ping":
                payload = {"pong": True, "mock": True}
            elif name == "device_info":
                payload = {
                    "build": {"manufacturer": "Mock", "brand": "Mock", "model": "FakePhone", "release": "14", "sdkInt": "34"},
                    "host": {"packageName": "org.autojs.autojs6", "versionName": "6.8.1", "versionCode": "681"},
                    "accessibility": {"operational": True},
                    "battery": {"percent": "95"},
                    "screen": {"width": 1080, "height": 2376},
                }
            elif name == "ui_current_window":
                payload = dict(WINDOW)
            elif name == "ui_dump":
                max_nodes = min(int(args.get("maxNodes", 400)), 400)
                max_depth = min(int(args.get("maxDepth", 32)), 32)
                visible_only = args.get("visibleOnly", True) is not False
                nodes = [n for n in FIXTURE_NODES if n["depth"] <= max_depth and (not visible_only or n["visible"])][:max_nodes]
                payload = {
                    "format": "json",
                    "window": dict(WINDOW),
                    "roots": 1,
                    "nodeCount": len(nodes),
                    "truncated": len(nodes) < len(FIXTURE_NODES),
                    "nodes": nodes,
                }
            elif name == "ui_find":
                sel = args.get("selector") or {}
                limit = max(1, int(args.get("limit", 20)))
                matched = [n for n in FIXTURE_NODES if _match_node(n, sel)]
                payload = {
                    "count": len(matched),
                    "returned": min(len(matched), limit),
                    "truncated": len(matched) > limit,
                    "nodes": matched[:limit],
                }
            elif name == "ui_explain_selector":
                sel = args.get("selector") or {}
                matched = [n for n in FIXTURE_NODES if _match_node(n, sel)]
                payload = {"selector": sel, "count": len(matched), "unique": len(matched) == 1}
            elif name == "console_tail":
                payload = {"entries": [], "nextSinceId": 0}
            elif name == "script_catalog":
                payload = {"scripts": [{"id": "demo-sign", "description": "示例签到脚本", "risk": "normal", "confirm": "never"}]}
            self._send(200, {"jsonrpc": "2.0", "id": rid, "result": {
                "content": [{"type": "text", "text": json.dumps(payload, ensure_ascii=False)}],
                "structuredContent": payload,
                "isError": False,
            }})
        else:
            self._send(200, {"jsonrpc": "2.0", "id": rid, "result": {}})

    def do_GET(self):
        self._send(200, {"ok": True, "note": "fake autojs6 mcp for verification"})


if __name__ == "__main__":
    ap = argparse.ArgumentParser(description="Fake AutoJs6 MCP server")
    ap.add_argument("port", nargs="?", type=int, default=9637)
    ap.add_argument("--host", default="127.0.0.1", help="bind host (default: 127.0.0.1)")
    ns = ap.parse_args()
    srv = ThreadingHTTPServer((ns.host, ns.port), Handler)
    sys.stderr.write("listening on %s:%d, %d tools\n" % (ns.host, ns.port, len(TOOLS)))
    srv.serve_forever()