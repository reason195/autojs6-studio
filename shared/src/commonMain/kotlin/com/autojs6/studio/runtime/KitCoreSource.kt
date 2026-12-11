package com.autojs6.studio.runtime

/**
 * aj6_kit.js 第 2 段：几何工具（rectOf / inScreen / inZones）与 boot 前半：日志、前台判断、风控与系统弹窗、
 * 控件树快照、选择器、点击。
 *
 * 只由 [Aj6KitRuntime.SOURCE] 按固定顺序拼接使用；段边界可能落在 IIFE 或 boot 函数体中间，
 * 不能单独执行，也不要调整拼接顺序。JS 里的 `$` 一律写成 `${'$'}`。
 */
internal val KIT_SRC_CORE = """
    function isArr(v) { return Object.prototype.toString.call(v) === '[object Array]'; }

    function rectOf(n) {
        var b = null;
        try { b = n.bounds(); } catch (e) { kitRethrowStop(e); b = null; }
        if (!b) return null;
        var l = b.left, t = b.top, r = b.right, bo = b.bottom;
        if (typeof l !== 'number' || typeof t !== 'number') return null;
        return {
            left: l, top: t, right: r, bottom: bo,
            width: r - l, height: bo - t,
            cx: Math.round((l + r) / 2), cy: Math.round((t + bo) / 2)
        };
    }

    /**
     * 在屏内判定。容差 +40 是 jd_channel_common.js 的实测值：
     * 京东某些卡片底部被系统手势条压住 2~4px，严格 <= H 会全部被丢弃。
     */
    function inScreen(b, H, W, slack) {
        if (!b) return false;
        var s = (typeof slack === 'number') ? slack : 40;
        return (b.right - b.left) > 0 && (b.bottom - b.top) > 0
            && b.top >= -s && b.bottom <= H + s
            && b.left >= -s && b.right <= W + s;
    }

    function inZones(cy, zones) {
        if (!zones || !zones.length) return false;
        for (var i = 0; i < zones.length; i++) {
            var z = zones[i];
            if (cy >= z[0] && cy <= z[1]) return true;
        }
        return false;
    }

    function padStr(s, n) { var r = String(s); while (r.length < n) r = '0' + r; return r; }

    /* ==================================================================
     * 三、引擎
     * ================================================================== */

    function boot(cfgIn) {
        var cfg = cfgIn || {};
        var pol = cfg.policy || {};
        var pkg = cfg.pkg || '';
        var selfRe = cfg.selfPkgPattern ? new RegExp(cfg.selfPkgPattern, 'i') : /autojs6|org\.autojs/i;
        var riskKws = pol.riskKeywords || ['检测到安全风险', '京东验证', '请完成验证', '安全验证'];
        var riskyRe = null;
        if (pol.riskyActivityRe) {
            // KitPolicy 只按 Kotlin Regex 校验过；万一仍有 JS 不认的写法，回退默认危险页正则，
            // 不能让 Kit 初始化整体抛错（那样所有护栏都不生效）。默认值与 KitPolicy.DEFAULT_RISKY_RE 保持一致。
            try { riskyRe = new RegExp(pol.riskyActivityRe, 'i'); } catch (e) {
                riskyRe = /Settlement|Checkout|ConfirmOrder|OrderSubmit|Pay|Cart|trade|permissioncontroller|GrantPermissions/i;
                try { log('! 危险页正则无法编译，已回退默认值：' + e); } catch (e2) { }
            }
        }
        var forbid = pol.forbiddenZones || [];
        /**
         * skipKeywords：任务标题命中这些词就整条跳过，不点。
         *
         * 来源：jd_京东服务.js 的 CFG.skipKeywords —— 「邀请好友 / 下单 / 支付 / 绑卡」
         * 这类任务**不是浏览类**，点进去会跳出京东、要求真实操作（下单/实名），
         * 自动化去做要么做不成、要么动到用户的钱。原脚本是手写黑名单逐个判断，
         * 这里提到 policy 层，所有流程共用一份，且 AI 补丁改不动（guardOps 保护 policy）。
         *
         * 命中后的动作：记入 stats.skipped + 记一行日志 + **不点**，继续下一条。
         * 不是「静默丢弃」——命中会计入 stats.skipped（跳过计数，收尾日志「跳过 N」可见）。
         * 消费点：probe()（遍历任务时过滤）与 clickSel()（kitClick 点击前二次拦截）都读 skipKeywords。
         */
        var skipKws = pol.skipKeywords || [];
        var maxRuntime = pol.maxRuntimeMs || 540000;
        var riskWait = pol.riskWaitMs || 90000;
        var W = PRIM.width(), H = PRIM.height();

        var t0 = PRIM.now();
        var logFile = cfg.logFile || ('jdstudio_' + (cfg.id || 'flow') + '.log');
        var stats = { acted: 0, skipped: 0, failed: 0, leftover: 0, leftoverTitles: [], scrolls: 0, clicks: 0 };
        var cache = { nodes: null, at: 0 };

        /**
         * OCR 快照缓存。
         *
         * 为什么要缓存：真机实测一次全屏 OCR 1643ms（jd_JOY游记 实测 1690ms），
         * 而 canvas 页（BabelActivity，无障碍节点总数 = 0）一个流程里要在同一帧上
         * 连问好几个问题（「有没有签到卡」「有没有刮卡+1」「有没有开心收下」）。
         * 不缓存就是每问一次重截一次屏 —— 3 个问题 = 5s 纯等待。
         *
         * 缓存键带 band：不同裁剪区是不同的帧内容，不能混用。
         * 失效时机：任何会改变画面的动作（点击 / 滑动 / 返回 / 切 App）都会走
         * invalidate()，那里一并清掉 —— 忘了清就会拿旧帧做判断，
         * 表现为「点了没反应」（看着像点击失效，其实是读了旧截图）。
         */
        var ocache = { lines: null, at: 0, key: '' };
        var _lastRiskAt = 0;

        /* ---------------- 日志 ---------------- */

        function log(m) {
            var line = '[' + PRIM.clock() + '] ' + m;
            PRIM.logLine(line);
            PRIM.appendFile(logFile, line + '\n');
        }

        function stat(k, d) {
            if (typeof stats[k] !== 'number') stats[k] = 0;
            stats[k] += (typeof d === 'number' ? d : 1);
        }

        function elapsed() { return PRIM.now() - t0; }

        function overBudget() {
            if (elapsed() > maxRuntime) {
                log('  ! 已达单次运行上限 ' + Math.round(maxRuntime / 1000) + 's，收工');
                return true;
            }
            return false;
        }

        /* ---------------- 前台判断 ---------------- */

        function isSelfApp() { return selfRe.test(PRIM.currentPackage()); }

        function isFg() {
            var p = PRIM.currentPackage();
            if (!pkg) return true;
            if (p === pkg) return true;
            return isSelfApp();   // AutoJs6 自己抢前台 ≠ 离开目标 App
        }

        /**
         * 跨 App 时控件树是别家的，缓存会污染后续判断（jd_秒杀.js 的坑：
         * 跨 App 落地页回来缓存还是上一屏 → 判成「没跳走」→ 反复重点）。
         */
        function inOtherApp() {
            var p = PRIM.currentPackage();
            return !!(p && pkg && p !== pkg && !isSelfApp());
        }

        /** 桌面由 launcher 承载，组件内部可能仍是目标 App 的 WebView，只能看包名 */
        function isDesktop() {
            return /launcher|home|桌面/i.test(PRIM.currentPackage());
        }

        /* ---------------- 风控与系统弹窗 ---------------- */

        function atRisk() {
            for (var i = 0; i < riskKws.length; i++) {
                try { if (PRIM.textContains(riskKws[i]).exists()) return riskKws[i]; } catch (e) { kitRethrowStop(e); }
            }
            return null;
        }

        /**
         * 遇到验证页：通知人 → 等（默认 90s）。等不到就停手，绝不尝试绕过。
         * 3 秒内重复调用直接返回 false，避免同一个验证页被反复 toast 刷屏。
         */
        function guardRisk() {
            var hit = atRisk();
            if (!hit) return true;
            if (PRIM.now() - _lastRiskAt < 3000) return false;
            _lastRiskAt = PRIM.now();
            log('  ⚠ 命中风控关键词「' + hit + '」，等待人工完成（上限 ' + Math.round(riskWait / 1000) + 's）');
            PRIM.toastIn('检测到安全验证，请在手机上完成后脚本自动继续');
            var st = PRIM.now();
            while (PRIM.now() - st < riskWait) {
                if (!atRisk()) { log('  · 验证已通过，继续'); return true; }
                PRIM.sleepIn(1500);
            }
            log('  ✗ 验证未在时限内通过，停止本次流程');
            return false;
        }

        /** 系统定位/通知弹窗：只点「取消」类按钮，绝不代为授权 */
        function dismissDialogs() {
            var kws = ['定位服务未开启', '使用您的定位信息', '开启定位', '允许通知'];
            var present = false;
            for (var i = 0; i < kws.length; i++) {
                try { if (PRIM.textContains(kws[i]).exists()) { present = true; break; } } catch (e) { kitRethrowStop(e); }
            }
            if (!present) return false;
            var labels = ['取消', '以后再说', '暂不', '不允许', '关闭'];
            for (var k = 0; k < labels.length; k++) {
                var n = null;
                try { n = PRIM.text(labels[k]).findOnce(); } catch (e) { kitRethrowStop(e); n = null; }
                var b = n ? rectOf(n) : null;
                if (b && inScreen(b, H, W)) {
                    log('  · 关闭系统弹窗「' + labels[k] + '」');
                    PRIM.click(b.cx, b.cy);
                    PRIM.sleepIn(800);
                    return true;
                }
            }
            return false;
        }

        /** 危险落地页（结算/下单/支付/购物车）立即后退出，绝不点任何按钮 */
        function guardRisky() {
            if (!riskyRe) return false;
            for (var i = 0; i < 4; i++) {
                var a = PRIM.currentActivity();
                if (!riskyRe.test(a)) return i > 0;
                log('  · 安全阀：危险页面 ' + a + '，back 退出');
                PRIM.backIn();
                PRIM.sleepIn(1500);
            }
            return true;
        }

        /** 每个动作前的统一护栏。返回 false = 必须停手 */
        function guard() {
            if (overBudget()) return false;
            if (!guardRisk()) return false;
            dismissDialogs();
            guardRisky();
            if (riskyRe && riskyRe.test(PRIM.currentActivity())) {
                log('  ! 安全阀：连续 4 次 back 仍停留在危险页面 ' + PRIM.currentActivity() + '，安全停止');
                return false;
            }
            return true;
        }

        /* ---------------- 控件树快照 ---------------- */

        /**
         * 一次遍历抓全屏节点。对应 jd_9.9包邮.js 的 snap()：
         * 单次抓取 + 1.2s 缓存，避免同一屏反复 find() 把单步耗时从 300ms 抬到 2s。
         */
        function takeSnap() {
            var out = [];

            function push(n, viaDesc) {
                var b = rectOf(n);
                if (!b) return null;
                var t = '', d = '';
                try { t = n.text() || ''; } catch (e) { kitRethrowStop(e); }
                try { d = n.desc() || ''; } catch (e) { kitRethrowStop(e); }
                if (!t && !d) return null;
                var ck = false;
                try { ck = !!n.clickable(); } catch (e) { kitRethrowStop(e); }
                var it = {
                    node: n, t: t, d: d, clickable: ck, viaDesc: !!viaDesc,
                    left: b.left, top: b.top, right: b.right, bottom: b.bottom,
                    cx: b.cx, cy: b.cy, w: b.width, h: b.height
                };
                out.push(it);
                return it;
            }

            // ① 文本节点
            try {
                var arr = PRIM.textContains('').find();
                if (arr) { for (var i = 0; i < arr.size(); i++) push(arr.get(i), false); }
            } catch (e) { kitRethrowStop(e); }

            // ② desc 节点单独抓一遍：京东大量图标只有 desc（「sign icon」「9.9包邮, 1元特价」）
            //    同一节点若已被文本遍历收录（t 非空），这里按坐标去重
            try {
                var arr2 = PRIM.descContains('').find();
                if (arr2) {
                    for (var j = 0; j < arr2.size(); j++) {
                        var n2 = arr2.get(j);
                        var b2 = rectOf(n2);
                        if (!b2) continue;
                        var d2 = '';
                        try { d2 = n2.desc() || ''; } catch (e) { kitRethrowStop(e); }
                        if (!d2) continue;
                        var dup = false;
                        for (var k = 0; k < out.length; k++) {
                            if (out[k].left === b2.left && out[k].top === b2.top
                                && out[k].right === b2.right && out[k].bottom === b2.bottom) { dup = true; break; }
                        }
                        if (dup) continue;
                        push(n2, true);
                    }
                }
            } catch (e) { kitRethrowStop(e); }

            return out;
        }

        function snap() {
            if (cache.nodes && (PRIM.now() - cache.at) < 1200 && !inOtherApp()) return cache.nodes;
            cache.nodes = takeSnap();
            cache.at = PRIM.now();
            return cache.nodes;
        }

        function invalidate() { cache.nodes = null; cache.at = 0; ocache.lines = null; ocache.at = 0; ocache.key = ''; }

        /* ---------------- 选择器 ---------------- */

        function matchStr(actual, sel) {
            if (sel.match === 'regex') {
                try { return new RegExp(sel.value, 'i').test(actual); } catch (e) { kitRethrowStop(e); return false; }
            }
            if (sel.match === 'contains') return actual.indexOf(sel.value) >= 0;
            return actual === sel.value;
        }

        function passFilters(it, f) {
            if (!f) {
                if (forbid.length && inZones(it.cy, forbid)) return false;
                return true;
            }
            if (f.inScreen !== false && !inScreen({ left: it.left, top: it.top, right: it.right, bottom: it.bottom }, H, W)) return false;
            if (f.minSize) { if (it.w < f.minSize[0] || it.h < f.minSize[1]) return false; }
            if (f.topBand) { if (it.cy < f.topBand[0] || it.cy > f.topBand[1]) return false; }
            if (f.requireClickable && !it.clickable) return false;
            if (f.excludeZones && inZones(it.cy, f.excludeZones)) return false;
            if (forbid.length && inZones(it.cy, forbid)) return false;   // 全局禁点带优先
            return true;
        }

        /** 按 sel.pick 排序（first=上→下、center=最靠近屏幕中线、lowest=最靠下） */
        function sortPick(list, sel) {
            if (sel.pick === 'center') {
                list.sort(function (a, b) {
                    return Math.abs(a.cy - H / 2) - Math.abs(b.cy - H / 2);
                });
            } else if (sel.pick === 'lowest') {
                list.sort(function (a, b) { return b.cy - a.cy; });
            } else {
                list.sort(function (a, b) { return a.top - b.top || a.left - b.left; });
            }
            return list;
        }

        /** 按 selector 找全部候选；candidates 逐个尝试，命中即止（多用作文案兜底） */
        function findAll(sel) {
            if (!sel) return [];
            var nodes = snap();
            var vals = (sel.candidates && sel.candidates.length) ? sel.candidates
                : (sel.value != null ? [String(sel.value)] : []);
            if (sel.by === 'point') {
                return [{
                    node: null, t: '', d: '', clickable: true,
                    left: sel.point[0], top: sel.point[1],
                    right: sel.point[0] + 1, bottom: sel.point[1] + 1,
                    cx: sel.point[0], cy: sel.point[1], w: 1, h: 1
                }];
            }

            /**
             * 桌面小组件：不能走快照 + 通用过滤，必须**翻页找**。
             * 见 findDesktopWidget 的注释（真机实测：目标组件常在屏外，
             * left 远大于屏幕宽、宽度为负）。这里包成一个 node-like 对象，
             * 让 clickSel/tapNode 照常工作。
             */
            if (sel.by === 'desktopWidget') {
                var kws = (sel.candidates && sel.candidates.length) ? sel.candidates
                    : (sel.value != null ? [String(sel.value)] : []);
                var w = findDesktopWidget(kws, sel.maxPages || 6);
                if (!w) return [];
                return [{
                    node: null, t: '', d: w.label, clickable: true,
                    left: w.rect.left, top: w.rect.top, right: w.rect.right, bottom: w.rect.bottom,
                    cx: w.x, cy: w.y, w: w.rect.right - w.rect.left, h: w.rect.bottom - w.rect.top
                }];
            }
            /**
             * by:'ocr' —— 读屏幕上「没有无障碍文本」的区域。
             *
             * 真机实测（2026-11-23）两个都要记住，别只看一条：
             *   ① 13:40 首次进 BabelActivity，H5 还没渲染完，ui_dump 节点总数 = 0，
             *      OCR 能读到 50 行 →「无障碍全空、只能靠 OCR」；
             *   ② 13:56 同一页面渲染完成后，ui_dump 有 128 行、51 个文字节点，
             *      desc 里就是完整任务信息（如 `做任务解锁刮卡 逛精选活动 浏览6s 刮卡加1次`）。
             *
             * 由此得出两条硬约束（都是真机上踩出来的）：
             *   · OCR 不能替代无障碍 —— 同一份 IR 在「① 时刻」能跑，在「② 时刻」会点歪：
             *     「签到卡」OCR 命中左侧已刮过的装饰卡 @82,526，而真正的签到入口是
             *     无障碍 desc「今日已刮过签到卡，好运符」；「刮卡+1」OCR 命中的是任务卡上的
             *     说明文字 `80/5|浏览6s刮卡+1` @547,668，点它不会刮卡。
             *     → 所以 sel.by='ocr' 加了 a11yFirst：先用无障碍 desc/text 找同关键词，
             *       找到就用无障碍的坐标（更准、可点、带层级语义）。
             *   · OCR 只适合无障碍真的读不到的地方。默认 a11yFirst = true。
             */
            if (sel.by === 'ocr') {
                var ocrF = sel.filters || {};
                var ocrX = sel.ocr || {};

                /**
                 * 无障碍优先：用同一组关键词去无障碍 desc/text 里找。
                 * 关掉的条件只有「明确知道这段是 canvas 自绘、无障碍读不到」，
                 * 或者调试时想看 OCR 原始命中（ocr.a11yFirst = false）。
                 */
                if (ocrX.a11yFirst !== false) {
                    var a11yHits = [];
                    for (var av = 0; av < vals.length; av++) {
                        for (var ai = 0; ai < nodes.length; ai++) {
                            var an = nodes[ai];
                            if (!matchStr(an.d, { match: sel.match, value: vals[av] })
                                && !matchStr(an.t, { match: sel.match, value: vals[av] })) continue;
                            if (ocrX.requireClickable && !an.clickable) continue;
                            if (!passFilters(an, sel.filters)) continue;
                            var adup = false;
                            for (var ak = 0; ak < a11yHits.length; ak++) {
                                if (a11yHits[ak] === an) { adup = true; break; }
                            }
                            if (!adup) a11yHits.push(an);
                        }
                        if (a11yHits.length && sel.pick !== 'all') break;
                    }
                    if (a11yHits.length) {
                        // 打上 src 便于日志区分：到底走的是无障碍还是 OCR
                        for (var az = 0; az < a11yHits.length; az++) a11yHits[az].src = 'a11y';
                        return sortPick(a11yHits, sel);
                    }
                }
                var ocrHits = ocrFindAll(vals, {
                    band: ocrX.band || (ocrF.topBand ? [ocrF.topBand[0], ocrF.topBand[1]] : null),
                    match: sel.match || 'contains',
                    ttlMs: ocrX.ttlMs,
                    force: ocrX.force,
                    minY: ocrX.minY,
                    maxY: ocrX.maxY
                });
                ocrSubstrWarn(vals);
                var ocrOut = [];
                for (var oi = 0; oi < ocrHits.length; oi++) {
                    var lh = ocrHits[oi];
                    var hw = lh.right != null ? (lh.right - lh.left) : 120;
                    var hh = lh.bottom != null ? (lh.bottom - lh.top) : 40;
                    var cand = {
                        node: null, t: lh.t, d: '', clickable: true,
                        left: lh.left, top: lh.top,
                        right: lh.left + hw, bottom: lh.top + hh,
                        cx: lh.cx, cy: lh.cy, w: hw, h: hh, src: 'ocr'
                    };
                    // OCR 文字节点本身没有 clickable 属性，requireClickable 对 OCR 无意义，
                    // 这里只对「尺寸/屏内/禁点带」这类几何条件生效。
                    if (!passFilters(cand, sel.filters ? {
                        inScreen: sel.filters.inScreen !== false,
                        minSize: sel.filters.minSize,
                        topBand: sel.filters.topBand,
                        excludeZones: sel.filters.excludeZones
                    } : null)) continue;
                    ocrOut.push(cand);
                }
                return sortPick(ocrOut, sel);
            }

            var out = [];
            for (var v = 0; v < vals.length; v++) {
                for (var i = 0; i < nodes.length; i++) {
                    var it = nodes[i];
                    var hit = false;
                    if (sel.by === 'text') hit = matchStr(it.t, { match: sel.match, value: vals[v] });
                    else if (sel.by === 'desc') hit = matchStr(it.d, { match: sel.match, value: vals[v] });
                    else if (sel.by === 'desc-or-text') hit = matchStr(it.d, { match: sel.match, value: vals[v] }) || matchStr(it.t, { match: sel.match, value: vals[v] });
                    if (!hit) continue;
                    if (!passFilters(it, sel.filters)) continue;
                    var dup = false;
                    for (var k = 0; k < out.length; k++) if (out[k] === it) { dup = true; break; }
                    if (!dup) out.push(it);
                }
                if (out.length && sel.pick !== 'all') break;
            }
            return sortPick(out, sel);
        }

        function findOne(sel) { var a = findAll(sel); return a.length ? a[0] : null; }
        function exists(sel) { return !!findOne(sel); }

        /* ---------------- 点击 ---------------- */

        function tapPoint(x, y, label) {
            // 禁点带语义：只在「目标 App 自己的容器页」上防误点：
            // 京东首页/浮层的底部 tab 栏在 y≈2130~2400，误点会直接退出任务浮层。
            // 但落地页（H5/商品详情）的「立即返回」也在同一高度，那里必须能点，
            // 所以按当前页面类型放行 —— 无脑全局禁点会把所有落地页返回点死。
            if (inZones(y, forbid) && !isLandingPage()) {
                log('  ✗ 拒绝点击禁点带 y=' + y + '（' + label + '）');
                return false;
            }
            log('  · 点击「' + label + '」@(' + x + ',' + y + ')');
            PRIM.click(x, y);
            stat('clicks');
            invalidate();
            PRIM.sleepIn(cfg.afterTapMs || 900);
            return true;
        }

        /**
         * 落地页判定：京东活动/浏览任务的落地页都是 WebView 或商品详情，
         * 与「首页/浮层」（MainFrame / TTTMultiPage）区分为不同 activity。
         */
        function isLandingPage() {
            var a = PRIM.currentActivity();
            var p = PRIM.currentPackage();
            if (p && pkg && p !== pkg) return false;
            if (/MainFrameActivity|TTTMultiPage|SplashActivity/i.test(a)) return false;
            return /WebView|WebActivity|ProductDetail|Taro|BrowserActivity|TMall|H5/i.test(a);
        }

        /**
         * 解析 AutoJs6 compass 相对路径：
         *  1. 优先调用原生 node.compass(expr)（AutoJs6 6.8+ 原生支持 p/c/s/kN）；
         *  2. 若旧版 AutoJs6 不认识 k 指令、或裸 "k"（原生只查 1 级父节点）未命中深层可点容器，
         *     自动按 parent() 向上兜底查找（裸 "k" 最多向上 6 层，"kN" 最多 N 层，"pN" 精确向上 N 层）。
         */
        function resolveCompassNode(node, rawExpr) {
            if (!node || !rawExpr) return null;
            var expr = String(rawExpr).replace(/^\s+|\s+${'$'}/g, '');
            if (!expr) return null;
            if (typeof node.compass === 'function') {
                try {
                    var hit = node.compass(expr);
                    if (hit) return hit;
                } catch (e) { kitRethrowStop(e); }
            }
            var km = /^k(\d*)${'$'}/.exec(expr);
            if (km) {
                var maxUp = km[1] ? parseInt(km[1], 10) : 6;
                if (isNaN(maxUp) || maxUp < 1) maxUp = 6;
                var cur = node;
                for (var i = 0; i <= maxUp && cur; i++) {
                    var ck = false;
                    try { ck = !!cur.clickable(); } catch (e) { kitRethrowStop(e); ck = false; }
                    if (ck) return cur;
                    try { cur = cur.parent(); } catch (e) { kitRethrowStop(e); cur = null; }
                }
                return null;
            }
            var pm = /^p(\d*)${'$'}/.exec(expr);
            if (pm) {
                var steps = pm[1] ? parseInt(pm[1], 10) : 1;
                if (isNaN(steps) || steps < 1) steps = 1;
                var pcur = node;
                for (var j = 0; j < steps && pcur; j++) {
                    try { pcur = pcur.parent(); } catch (e) { kitRethrowStop(e); pcur = null; }
                }
                return pcur;
            }
            return null;
        }

        function tapNode(it, label, sel) {
            if (!it) return false;
            var tag = label || it.t || it.d || '?';
            // 支持 AutoJs6 compass 相对路径（如 "p2" / "k4"）：优先对目标父/子容器执行无障碍 click()，
            // 若返回 false 再降级到该目标容器（或原节点）的 bounds 中心坐标点击。
            if (sel && sel.compass && it.node) {
                var target = resolveCompassNode(it.node, sel.compass);
                if (target) {
                    var clicked = false;
                    try { clicked = !!target.click(); } catch (e) { kitRethrowStop(e); clicked = false; }
                    if (clicked) {
                        log('  · 无障碍点击「' + tag + '」（compass ' + sel.compass + '）');
                        stat('clicks');
                        invalidate();
                        PRIM.sleepIn(cfg.afterTapMs || 900);
                        return true;
                    }
                    var tb = rectOf(target);
                    if (tb) return tapPoint(tb.cx, tb.cy, tag + ' (' + sel.compass + ')');
                }
            }
            return tapPoint(it.cx, it.cy, tag);
        }

        /** 点击 + 验证 + 重试。坐标失效问题由内部重找解决，调用方不必管 */
        function clickSel(sel, opts) {
            opts = opts || {};
            var attempts = (opts.retry && opts.retry.attempts) || 1;
            var backoff = (opts.retry && opts.retry.backoffMs) || 800;
            for (var a = 0; a < attempts; a++) {
                if (!guard()) return { ok: false, reason: 'guard' };
                var it = findOne(sel);
                if (!it) {
                    log('  ! 第 ' + (a + 1) + ' 次未找到目标：' + JSON.stringify(sel.value || sel.candidates || sel.point));
                    PRIM.sleepIn(backoff);
                    continue;
                }
                // skipKeywords 黑名单：目标标题/描述命中就跳过（下单/支付/绑卡/邀请好友/开通这类需人工操作）。
                // 这样由积木生成的 kitClick 也会受 policy.skipKeywords 约束，而不只有 probe() 生效。
                if (skipKws.length) {
                    var _tt = (it.t || '') + ' ' + (it.d || '');
                    var _hk = null;
                    for (var _kk = 0; _kk < skipKws.length; _kk++) {
                        if (skipKws[_kk] && _tt.indexOf(skipKws[_kk]) >= 0) { _hk = skipKws[_kk]; break; }
                    }
                    if (_hk) {
                        stats.skipped++;
                        log('  ⤼ 跳过「' + (it.t || it.d || sel.value || '') + '」（命中 skipKeywords: ' + _hk + '，需人工操作）');
                        return { ok: false, reason: 'skip' };
                    }
                }
                var before = signature();
                if (!tapNode(it, opts.label || sel.value, sel)) { PRIM.sleepIn(backoff); continue; }
                if (!opts.verify) return { ok: true, x: it.cx, y: it.cy, label: it.t || it.d };
                if (waitVerify(opts.verify, before)) return { ok: true, x: it.cx, y: it.cy, label: it.t || it.d };
                log('  ! 点击后未观察到预期变化，重试');
                invalidate();
                PRIM.sleepIn(backoff);
            }
            return { ok: false, reason: opts.retry && opts.retry.onFail === 'abort_flow' ? 'abort' : 'not_found' };
        }

"""
