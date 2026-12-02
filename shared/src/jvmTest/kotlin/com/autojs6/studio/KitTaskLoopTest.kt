package com.autojs6.studio

import org.mozilla.javascript.Context
import org.mozilla.javascript.NativeArray
import org.mozilla.javascript.NativeObject
import org.mozilla.javascript.ScriptableObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Kit 运行时里 taskLoop（通用「做任务」循环）的行为回归。
 *
 * 这段逻辑抄自跑通脚本 jd_家电家居.js 的 pickNext + doTask，是 Studio 分步搭建能复现
 * 「扫面板 → 做任务 → 领取」这类脚本的唯一依托，所以单独用 Rhino 跑一遍状态机：
 *  - 先领「领取」再做「去完成」；
 *  - 同一行连点 3 次没进展就拉黑，不死循环；
 *  - 面板空了就收工，返回 done / claimed / failed。
 *
 * 原语（probe / tapPoint / signature …）全部 mock，只验证控制流。
 */
class KitTaskLoopTest {

    /** 从运行时字符串里把 taskLoop 抠出来，配上 mock 原语跑。 */
    private fun runLoop(scenario: String): NativeObject {
        val src = java.io.File("src/commonMain/kotlin/com/autojs6/studio/runtime/Aj6KitRuntime.kt")
            .readText()
        val i = src.indexOf("        function taskLoop(o) {")
        assertTrue(i >= 0, "运行时里应有 taskLoop")
        var depth = 0; var j = i
        while (true) {
            val c = src[j]
            if (c == '{') depth++ else if (c == '}') { depth--; if (depth == 0) break }
            j++
        }
        val fn = src.substring(i, j + 1)
            .replace("\${'$'}", "$")

        val harness = """
            var LOG = [];
            var state = $scenario;
            // ---- mock 原语 ----
            function guard() { return true; }
            function log(m) { LOG.push(String(m)); }
            function probe(sel) {
                var out = [];
                for (var i = 0; i < state.panel.length; i++) {
                    var r = state.panel[i];
                    if (sel.value === r.btn) out.push({ title: r.title, sub: r.sub || '', prog: r.prog || null,
                        dwellSec: r.dwellSec || null, label: r.title, x: 100 + i * 10, y: 200 + i * 50,
                        raw: { t: r.btn, d: '' } });
                }
                return out;
            }
            function signature() { return { act: 'Landing' }; }
            function tapPoint(x, y, label) {
                log('TAP ' + label);
                state.taps.push(label);
                // 每次点「去完成」都模拟：做完一条任务面板就变
                if (label === state.doLabel) {
                    state.doClicks++;
                    state.landing = true;                 // 去做 → 进落地页
                    if (state.onDo) state.panel = state.onDo(state.doClicks, state.panel);
                } else if (label === '领取') {
                    if (state.onClaim) state.panel = state.onClaim(state.panel);
                } else if (label === '立即返回') {
                    state.landing = false;                // 回面板
                }
                return true;
            }
            function atRisk() { return false; }
            function inOtherApp() { return false; }
            // 真实语义：点「去完成」→ 进落地页；点「立即返回」或 back → 回面板
            function isLandingPage() { return state.landing === true; }
            function exists(sel) {
                if (state.landing) return false;
                for (var i = 0; i < state.panel.length; i++) {
                    var r = state.panel[i];
                    if (sel.match === 'eq' && r.btn === sel.value) return true;
                    if (sel.match === 'contains' && r.btn.indexOf(sel.value) >= 0) return true;
                }
                return false;
            }
            function dismissDialogs() {}
            function recoverForeground() {}
            function findReturnButton() { return state.landing ? { t: '立即返回', cx: 1, cy: 1 } : null; }
            function back() { if (state.landing) { state.landing = false; } }
            function isFg() { return true; }
            function launch() {}
            function snap() { return []; }
            function invalidate() {}
            var PRIM = { now: function () { return Date.now(); }, sleepIn: function (ms) {}, currentPackage: function () { return 'x'; } };
            var taskLoopRef;
            $fn
            taskLoopRef = taskLoop;
            var res = taskLoopRef({ doLabel: state.doLabel || '去完成', maxRounds: state.maxRounds || 10, maxClickSame: 2 });
            res._log = LOG;
            res;
        """.trimIndent()

        val cx = Context.enter()
        return try {
            cx.languageVersion = Context.VERSION_ES6
            val scope = cx.initStandardObjects() as ScriptableObject
            cx.evaluateString(scope, harness, "taskloop", 1, null) as NativeObject
        } finally {
            Context.exit()
        }
    }

    @Test
    fun claimsFirstThenDoesTasksAndStopsWhenEmpty() {
        val res = runLoop("""
            {
              doLabel: '去完成', doClicks: 0, taps: [], landing: false,
              panel: [
                { title: '看视频', btn: '领取', prog: {cur:1,total:1} },
                { title: '逛外卖', btn: '去完成', prog: {cur:0,total:1} }
              ],
              onClaim: function (p) { var o=[]; for (var i=0;i<p.length;i++) if (p[i].btn!=='领取') o.push(p[i]); return o; },
              onDo: function (n, p) { return []; }   // 做完一次面板就空
            }
        """)
        val taps = (res.get("taps", res) as? NativeArray)?.let { arr -> (0 until arr.length.toInt()).map { arr.get(it) } }
        val log = (res.get("_log", res) as NativeArray).let { arr -> (0 until arr.length.toInt()).map { arr.get(it).toString() } }
        // 先领取、再去完成
        assertTrue(log.any { it.contains("★ 领取「看视频」") }, "应先领取：$log")
        assertTrue(log.any { it.contains("▶ 逛外卖") }, "再去完成：$log")
        assertTrue(log.any { it.contains("任务循环结束") }, "应正常收工：$log")
        val claimed = (res.get("claimed", res) as NativeArray).length.toInt()
        assertEquals(1, claimed, "应领取 1 个：$log")
    }

    @Test
    fun stuckRowIsBlacklistedInsteadOfLoopingForever() {
        // 「去完成」点了面板永远不变 → 连点 maxClickSame 次后拉黑，idle 收工
        val res = runLoop("""
            {
              doLabel: '去完成', doClicks: 0, taps: [], landing: false,
              panel: [ { title: '卡住的任务', btn: '去完成', prog: {cur:0,total:3} } ],
              onDo: function (n, p) { return p; },
              maxRounds: 20
            }
        """)
        val log = (res.get("_log", res) as NativeArray).let { arr -> (0 until arr.length.toInt()).map { arr.get(it).toString() } }
        val doTaps = log.count { it == "TAP 去完成" }
        // 每轮 doTask 最多点 2 次（首次 + 「没跳转就重试」一次），连点 maxClickSame=2 轮后拉黑 → 最多 4 次
        assertTrue(doTaps in 2..4, "应在 2 轮内拉黑，不应死循环：点了 $doTaps 次；$log")
        assertTrue(log.any { it.contains("拉黑") }, "应记录拉黑：$log")
        val failed = (res.get("failed", res) as NativeArray).length.toInt()
        assertEquals(1, failed, "卡住的行应进 failed")
    }

    @Test
    fun skipKeywordsAreHonoured() {
        val res = runLoop("""
            {
              doLabel: '去完成', doClicks: 0, taps: [], landing: false,
              panel: [
                { title: '分享好友助力', btn: '去完成', prog: {cur:0,total:11} },
                { title: '逛频道', btn: '去完成', prog: {cur:0,total:1} }
              ],
              onDo: function (n, p) { return []; }
            }
        """)
        val log = (res.get("_log", res) as NativeArray).let { arr -> (0 until arr.length.toInt()).map { arr.get(it).toString() } }
        assertTrue(log.none { it.contains("▶ 分享好友助力") }, "分享类任务不该做：$log")
        assertTrue(log.any { it.contains("▶ 逛频道") }, "普通任务要做：$log")
    }
}
