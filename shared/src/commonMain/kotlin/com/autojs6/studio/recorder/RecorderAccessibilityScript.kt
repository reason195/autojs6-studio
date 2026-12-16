package com.autojs6.studio.recorder

/**
 * 基于 AutoJs6 `6.8.1` `auto.registerEvent`（借鉴宿主 `AccessibilityActionRecorder`）的无障碍事件录制脚本。
 *
 * 相比旧版 `events.observeTouch()` 触摸录制脚本的优势：
 *  1) 不依赖触摸分发或 Root，在魅族 / Android 13–16 多无障碍服务场景下同样稳定触发；
 *  2) 不占用主线程触摸监听，不会导致同进程 MCP Server 无响应；
 *  3) 直接从 `AccessibilityEvent.source` 获取被点击/长按/输入/滚动的真实控件属性与输入文本，
 *     不再靠 420ms 后按坐标反查（页面已跳转时常反查失败）。
 */
object RecorderAccessibilityScript {

    val DEVICE_SCRIPT: String = """
var ARGS = (engines.myEngine().execArgv && engines.myEngine().execArgv) || {};
var OUT = ARGS.out || "/sdcard/studio-record.jsonl";
var MAX = Number(ARGS.max || 300);
var n = 0;
try { files.write(OUT, ""); } catch (e) { try { files.remove(OUT); } catch (e2) {} }
function emit(o) {
  if (n >= MAX) return;
  n++;
  try { files.append(OUT, JSON.stringify(o) + "\n"); } catch (e) { console.error("emit " + e); }
}
function cnt(f) { try { var r = f.find(); return r ? r.length : 0; } catch (e) { return -1; } }
function extractNode(src) {
  if (!src) return null;
  try {
    var b = src.bounds ? src.bounds() : null;
    var txt = String((src.text && src.text()) || "");
    var dsc = String((src.desc && src.desc()) || "");
    var vid = String((src.id && src.id()) || "");
    var cls = String((src.className && src.className()) || "");
    var cs = { id: -1, text: -1, textContains: -1, desc: -1 };
    if (vid) cs.id = cnt(id(vid));
    if (cs.id !== 1 && txt) cs.text = cnt(text(txt));
    if (cs.id !== 1 && cs.text !== 1 && txt) cs.textContains = cnt(textContains(txt));
    if (cs.id !== 1 && cs.text !== 1 && cs.textContains !== 1 && dsc) cs.desc = cnt(desc(dsc));
    return {
      text: txt, desc: dsc, id: vid, className: cls,
      bounds: b ? { left: b.left, top: b.top, right: b.right, bottom: b.bottom } : null,
      counts: cs
    };
  } catch (e) { return null; }
}
function centerOf(node) {
  if (node && node.bounds) {
    return {
      x: Math.round((node.bounds.left + node.bounds.right) / 2),
      y: Math.round((node.bounds.top + node.bounds.bottom) / 2)
    };
  }
  return { x: 0, y: 0 };
}
auto.waitFor();
emit({
  type: "start",
  mode: "accessibility",
  t: Date.now(),
  path: OUT,
  screen: { w: device.width, h: device.height },
  pkg: (function () { try { return currentPackage(); } catch (e) { return ""; } })()
});
try { toast("无障碍录制已开始：正常操作手机，按音量下键或点 Studio 停止"); } catch (e) {}

function onA11y(kind, ev) {
  try {
    var src = ev && (ev.source || (typeof ev.getSource === "function" ? ev.getSource() : null));
    var pkg = String((ev && ev.packageName) || (function () { try { return currentPackage(); } catch (e) { return ""; } })());
    var node = extractNode(src);
    var pt = centerOf(node);
    if (kind === "input") {
      var val = (node && node.text) || String((ev && ev.text && ev.text.join ? ev.text.join("") : "") || "");
      emit({ type: "input", t: Date.now(), x: pt.x, y: pt.y, pkg: pkg, text: val, node: node });
    } else if (kind === "scroll") {
      emit({ type: "scroll", t: Date.now(), x: pt.x, y: pt.y, pkg: pkg, dir: "forward", node: node });
    } else if (kind === "long_click") {
      emit({ type: "long_click", t: Date.now(), x: pt.x, y: pt.y, pkg: pkg, node: node });
    } else {
      emit({ type: "tap", t: Date.now(), x: pt.x, y: pt.y, pkg: pkg, node: node });
    }
  } catch (e) {}
}

var ok = true, why = "";
try {
  if (typeof auto.registerEvent === "function") {
    auto.registerEvent("view_clicked", { onAccessibilityEvent: function (ev) { onA11y("tap", ev); } }, { distinct: "source", within: 350 });
    auto.registerEvent("view_long_clicked", { onAccessibilityEvent: function (ev) { onA11y("long_click", ev); } }, { distinct: "source", within: 500 });
    auto.registerEvent("view_text_changed", { onAccessibilityEvent: function (ev) { onA11y("input", ev); } }, { debounce: 600 });
    auto.registerEvent("view_scrolled", { onAccessibilityEvent: function (ev) { onA11y("scroll", ev); } }, { distinct: "window", within: 800 });
  } else {
    ok = false;
    why = "auto.registerEvent 不可用，请升级 AutoJs6 至 6.8.x 或切换触摸模式";
  }
} catch (e) { ok = false; why = String(e); }
if (!ok) emit({ type: "error", t: Date.now(), message: why });
try {
  if (typeof events.observeKey === "function") {
    events.observeKey();
    events.onKeyDown("back", function () { emit({ type: "key", key: "back", t: Date.now() }); });
    events.onKeyDown("home", function () { emit({ type: "key", key: "home", t: Date.now() }); });
    events.onKeyDown("volume_down", function () { try { toast("无障碍录制已停止"); } catch (e) {} exit(); });
  }
} catch (e) {}
setInterval(function () {}, 1000);
""".trimIndent()
}
