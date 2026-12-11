package com.autojs6.studio.runtime

/**
 * aj6_kit.js 第 3 段：boot 中段：验证（四信号投票）、任务行四元组绑定、探针、等待、其它动作。
 *
 * 只由 [Aj6KitRuntime.SOURCE] 按固定顺序拼接使用；段边界可能落在 IIFE 或 boot 函数体中间，
 * 不能单独执行，也不要调整拼接顺序。JS 里的 `$` 一律写成 `${'$'}`。
 */
internal val KIT_SRC_FLOW = """
        /* ---------------- 验证（四信号投票） ---------------- */

        function pageTitle() {
            var nodes = snap();
            var best = null;
            for (var i = 0; i < nodes.length; i++) {
                var it = nodes[i];
                if (!it.t) continue;
                if (it.cy > 320 || it.cy < 60) continue;
                if (!best || it.cy < best.cy) best = it;
            }
            return best ? best.t : '';
        }

        function signature() {
            return {
                act: PRIM.currentActivity(),
                title: pageTitle(),
                container: (cfg.containerSel ? exists(cfg.containerSel) : null),
                text: (cfg.anchorSel ? exists(cfg.anchorSel) : null),
                at: PRIM.now()
            };
        }

        function waitVerify(v, before) {
            var ms = v.timeoutMs || 4000;
            var st = PRIM.now();
            while (PRIM.now() - st < ms) {
                var sigs = v.signals || ['activityChanged'];
                for (var i = 0; i < sigs.length; i++) {
                    var s = sigs[i];
                    if (s === 'activityChanged' && before && PRIM.currentActivity() !== before.act) return true;
                    if (s === 'titleChanged' && before) {
                        var tt = pageTitle();
                        if (tt && tt !== before.title) return true;
                    }
                    if (s === 'containerGone' && cfg.containerSel) { invalidate(); if (!exists(cfg.containerSel)) return true; }
                    if (s === 'nodeGone' && v.expect) { invalidate(); if (!exists(v.expect)) return true; }
                    if (s === 'textAppeared' && v.expect) { invalidate(); if (exists(v.expect)) return true; }
                }
                PRIM.sleepIn(300);
            }
            return false;
        }

        /* ---------------- 任务行四元组绑定 ---------------- */

        /**
         * 从「按钮锚点」反推整行：标题/进度/副标题必须同横带且左对齐。
         * 抽象自 jd_9.9包邮.js parseTasks()：不做行结构校验时，会把浮层背后
         * 商品流里的频道入口错绑成任务行（实测「1元包邮」@189 两次误杀）。
         */
        function rowBind(anchor, rb) {
            rb = rb || {};
            var nodes = snap();
            var out = { title: '', sub: '', prog: null, bad: '' };
            var titleDy = rb.titleDy || [-25, 20];
            var subDy = rb.subDy || [20, 110];
            var xTol = (typeof rb.xTolerance === 'number') ? rb.xTolerance : 12;
            var titleCand = null, progCand = null, subPool = [];
            for (var i = 0; i < nodes.length; i++) {
                var it = nodes[i];
                if (it.clickable) continue;
                if (!it.t) continue;
                if (it.left < 150 || it.left > 790) continue;
                if (it.t === '(' || it.t === ')' || it.t === '+') continue;
                if (/^\d+${'$'}/.test(it.t)) continue;
                var d = it.top - anchor.top;
                if (d >= titleDy[0] && d <= titleDy[1]) {
                    var pm = /^[(（]?\s*(\d+)\s*\/\s*(\d+)\s*[）)]?${'$'}/.exec(it.t);
                    if (pm) { if (!progCand) progCand = { cur: parseInt(pm[1], 10), total: parseInt(pm[2], 10) }; continue; }
                    if (!titleCand || Math.abs(it.top - anchor.top) < Math.abs(titleCand.top - anchor.top)) titleCand = it;
                } else if (d > subDy[0] && d <= subDy[1]) {
                    subPool.push(it);
                }
            }
            var subCand = null;
            if (titleCand && subPool.length) {
                for (var s = 0; s < subPool.length; s++) {
                    if (Math.abs(subPool[s].left - titleCand.left) <= xTol) { subCand = subPool[s]; break; }
                }
            }
            out.title = titleCand ? titleCand.t : '';
            out.sub = subCand ? subCand.t : '';
            out.prog = progCand;
            if (!titleCand) out.bad = '无标题';
            else if (Math.abs(titleCand.top - anchor.top) > 25) out.bad = '标题偏移';
            else if (subCand && Math.abs(subCand.top - titleCand.top) < 15) out.bad = '副标题过近';
            else if (subCand && Math.abs(subCand.left - titleCand.left) > xTol) out.bad = '副标题未左对齐';
            return out;
        }

        /* ---------------- 探针 ---------------- */

        function quantKey(label, x, y) {
            return label + '|' + Math.round(x / 30) + '|' + Math.round(y / 30);
        }

        function probe(sel) {
            var list = findAll(sel);
            var out = [];
            var rb = sel.rowBind;
            var scan = sel.dwellScan;
            for (var i = 0; i < list.length; i++) {
                var it = list[i];
                var row = rb ? rowBind(it, rb) : { title: it.t, sub: it.d, prog: null, bad: '' };

                /**
                 * 停留秒数在「点击前」就要读到 —— 点完页面跳走，卡片上的小字就没了。
                 * 三个来源（按可靠性排序）：
                 *   ① rowBind 的副标题（任务行结构里最准）
                 *   ② dwellScan：卡片 bounds 附近所有文本里的「浏览N秒」
                 *      （jd_秒杀.js 的卡片 desc 只有「做任务解锁刮卡 任务名」，
                 *       秒数写在同一横带的副标题上，不扫描就永远读不到）
                 *   ③ 调用方默认值
                 */
                var dwell = parseDwellSec(row.sub, 0) || parseDwellSec(it.d, 0) || parseDwellSec(it.t, 0) || null;
                if (!dwell && scan) {
                    /**
                     * 只在「这张卡自己的范围」内扫 —— 轮播卡是并排的，
                     * 横向放宽到 400px 会把隔壁卡片的「浏览15秒」读进来，
                     * 结果所有任务的停留时长都变成同一个错误值（模拟器抓出来的真实 bug）。
                     * 默认横向范围 = [卡片左边缘, 卡片右边缘 + 20]。
                     */
                    var dy = scan.dyRange || [-30, 240];
                    var dx = scan.dxRange || [0, (it.w || 240) + 20];
                    var nodes = snap();
                    for (var s = 0; s < nodes.length; s++) {
                        var nb = nodes[s];
                        var relY = nb.top - it.top;
                        var relX = nb.left - it.left;
                        if (relY < dy[0] || relY > dy[1]) continue;
                        if (relX < dx[0] || relX > dx[1]) continue;
                        var v = parseDwellSec(nb.t, 0) || parseDwellSec(nb.d, 0);
                        if (v) { dwell = v; break; }
                    }
                }

                out.push({
                    key: quantKey(row.title || it.t || it.d, it.cx, it.cy),
                    label: row.title || it.t || it.d,
                    title: row.title, sub: row.sub, prog: row.prog, bad: row.bad,
                    dwellSec: dwell,
                    x: it.cx, y: it.cy, node: it.node, raw: it
                });
            }

            /**
             * skipKeywords 过滤：命中就剔除，**但记账**。
             *
             * 为什么不在 findAll 阶段过滤：那里还不知道 title，
             * 而黑名单是拿 title 匹配的（按钮文案可能都是「去完成」）。
             * 所以只能在这里、rowBind 之后过滤。
             */
            if (skipKws.length) {
                var kept = [];
                for (var q = 0; q < out.length; q++) {
                    var ttl = out[q].title || out[q].label || '';
                    var hitKw = null;
                    for (var k = 0; k < skipKws.length; k++) {
                        if (skipKws[k] && ttl.indexOf(skipKws[k]) >= 0) { hitKw = skipKws[k]; break; }
                    }
                    if (hitKw) {
                        stats.skipped++;
                        log('  ⤼ 跳过「' + ttl + '」（命中 skipKeywords: ' + hitKw + '，需人工操作）');
                    } else {
                        kept.push(out[q]);
                    }
                }
                out = kept;
            }
            return out;
        }

        /* ---------------- 等待 ---------------- */

        function waitFor(sel, ms, itv) {
            var st = PRIM.now();
            var step = itv || 500;
            do {
                if (!guardRisk()) return null;
                invalidate();
                var it = findOne(sel);
                if (it) return it;
                PRIM.sleepIn(step);
            } while (PRIM.now() - st < (ms || 10000));
            return null;
        }

        function waitGone(sel, ms) {
            var st = PRIM.now();
            do {
                invalidate();
                if (!exists(sel)) return true;
                PRIM.sleepIn(400);
            } while (PRIM.now() - st < (ms || 6000));
            return false;
        }

        /**
         * 从任务副标题里读停留秒数。
         * 来源优先级（jd_秒杀.js browseCard 实测）：
         *   ① 「全部任务」面板读到的时长表（最准，含「点击5个商品且浏览15秒」）
         *   ② 卡片 desc / 副标题里的「浏览N秒」
         *   ③ 调用方给的默认值（该脚本用 15 秒兜底）
         * 关键在于**必须在点击前读**——点完页面就跳走了，副标题也就没了。
         */
        function parseDwellSec(text, dflt) {
            // 数字直接返回：probe 已经把 dwellSec 算成 number，
            // 若这里再当字符串去 match「浏览N秒」，必然失配并退回默认值
            // （实测 bug：读到了 3，却全部按 15s 停留）。
            if (typeof text === 'number') return text > 0 ? text : (typeof dflt === 'number' ? dflt : 0);
            if (text) {
                var s = String(text);
                var m = s.match(/浏览\s*(\d+)\s*[秒sS]/);
                if (m) return parseInt(m[1], 10);
                m = s.match(/剩余\s*(\d+)\s*[秒sS]/);
                if (m) return parseInt(m[1], 10);
                m = s.match(/^(\d{1,3})\s*[秒sS]?${'$'}/);
                if (m) return parseInt(m[1], 10);
            }
            return (typeof dflt === 'number') ? dflt : 0;
        }

        /**
         * 把目标 App 拉回前台。
         * jd_秒杀.js 实测两条路：
         *   ① app.launch —— 保留任务栈，首选；
         *   ② 手势条横滑 —— 跨 App（跳到了别家的页面）时，launch 往往回到首页、
         *      把秒杀页的进度冲掉，只能从底部手势条横滑切回。
         * 顺序很重要：先 launch（便宜、无损），失败再横滑。
         */
        /**
         * goDesktop —— 回到桌面，并确认「真的停在桌面」而不是应用抽屉。
         *
         * 为什么需要它：jd_秒杀.js 的 findWidgetByDesc() 第一件事就是 home()，
         * 然后**检查是不是停在应用抽屉**（一堆应用图标、没有小组件），
         * 是的话 back 退出。原脚本注释写得很清楚：
         *   「home() 有时会停在应用抽屉（一堆应用图标、没有小组件），
         *     此时点坐标会点到别的 App」
         * IR 原先没有这个能力，于是入口节点直接在当前页面（可能是 AutoJs6、
         * 可能是京东）找桌面组件，必然 not_found（2026-11-23 真机实测两次）。
         *
         * 判据：isDesktop() 只看包名（launcher|home|桌面），
         *   应用抽屉的包名通常也是 launcher —— 所以还要看有没有小组件容器
         *   `com.android.launcher3.widget.CustomLauncherAppWidgetHostView`。
         */
        function goDesktop() {
            var WIDGET_CLS = 'com.android.launcher3.widget.CustomLauncherAppWidgetHostView';
            function hasWidget() {
                try { return PRIM.className(WIDGET_CLS).find().size() > 0; } catch (e) { kitRethrowStop(e); return false; }
            }
            log('  · 回桌面找小组件');
            for (var attempt = 0; attempt < 3; attempt++) {
                try { PRIM.homeIn(); } catch (e) { kitRethrowStop(e); }
                PRIM.sleepIn(1800);
                if (!isDesktop()) continue;
                if (hasWidget()) { invalidate(); return true; }
                // 像是应用抽屉：没有小组件容器 → back 退出抽屉
                log('  · 当前像是应用抽屉（无小组件），back 退出');
                try { PRIM.backIn(); } catch (e) { kitRethrowStop(e); }
                PRIM.sleepIn(1600);
                if (hasWidget()) { invalidate(); return true; }
            }
            invalidate();
            var ok = isDesktop();
            log(ok ? '  · 已回桌面（但没看到小组件容器）' : '  · 回桌面失败（当前 ' + PRIM.currentPackage() + '）');
            return ok;
        }

        /**
         * findDesktopWidget —— 在桌面上翻页找小组件，返回 {x, y, label} 或 null。
         *
         * 为什么必须翻页：真机实测（2026-11-23 13:33，CPH2581 1080x2376）：
         *   第 1 页：[时钟] 在屏内（left=48 width=984），其余 6 个组件**全在屏外**
         *           [京东秒杀] left=3291 right=1080 宽=-2211  ← 负宽度
         *   第 2 页：[时钟] width=-49（已滑出），[每日领京豆] left=1129 仍在左侧外
         *   第 3 页：[每日领京豆] left=48 width=492 ← 终于进屏
         * 也就是：桌面有 5~6 屏，目标组件可能在任意一屏。
         * 原脚本 jd_秒杀.js:870-890 就是 `for(var p=0;p<6;p++)` + `swipe(900,1200,150,1200,300)` 翻页。
         *
         * 离屏判据（照抄原脚本的实测结论，不要用通用的 inScreen）：
         *   `b.left > device.width`  → 在右侧屏
         *   `b.right <= b.left`      → 宽度为负，被裁掉
         */
        function findDesktopWidget(kws, maxPages) {
            maxPages = maxPages || 6;
            var CLS = 'com.android.launcher3.widget.CustomLauncherAppWidgetHostView';
            var wanted = [];
            if (isArr(kws)) wanted = kws; else if (kws) wanted = [String(kws)];

            function scanOnce() {
                var arr = null;
                try { arr = PRIM.className(CLS).find(); } catch (e) { kitRethrowStop(e); return null; }
                var n = 0;
                try { n = arr.size(); } catch (e) { kitRethrowStop(e); return null; }
                for (var i = 0; i < n; i++) {
                    var it = null, b = null, d = '';
                    try { it = arr.get(i); } catch (e) { kitRethrowStop(e); continue; }
                    try { b = it.bounds(); } catch (e) { kitRethrowStop(e); b = null; }
                    try { d = it.desc() || ''; } catch (e) { kitRethrowStop(e); d = ''; }
                    if (!b) continue;
                    if (b.left > W) continue;            // 在右侧屏
                    if (b.right <= b.left) continue;     // 宽度为负（被裁）
                    for (var k = 0; k < wanted.length; k++) {
                        if (d.indexOf(wanted[k]) >= 0) {
                            return { x: Math.round((b.left + b.right) / 2), y: Math.round((b.top + b.bottom) / 2), label: d, rect: b };
                        }
                    }
                }
                return null;
            }

            for (var p = 0; p < maxPages; p++) {
                var hit = scanOnce();
                if (hit) {
                    if (p > 0) log('  · 翻到第 ' + (p + 1) + ' 屏找到「' + hit.label + '」');
                    return hit;
                }
                log('  · 第 ' + (p + 1) + ' 屏没有，右滑翻页');
                try { PRIM.swipeIn(Math.round(W * 0.83), Math.round(H * 0.5), Math.round(W * 0.14), Math.round(H * 0.5), 300); } catch (e) { kitRethrowStop(e); }
                PRIM.sleepIn(1300);
                invalidate();
            }
            return null;
        }

        function recoverForeground(opts) {
            opts = opts || {};
            if (isFg()) return true;
            var strategies = opts.strategies || ['launch', 'gestureBar'];
            for (var i = 0; i < strategies.length; i++) {
                var s = strategies[i];
                if (s === 'launch') {
                    log('  · 目标 App 不在前台（' + PRIM.currentPackage() + '），先 launch 拉回');
                    PRIM.launchApp(pkg);
                    var st = PRIM.now();
                    while (PRIM.now() - st < (opts.waitMs || 8000)) {
                        if (isFg()) { invalidate(); return true; }
                        PRIM.sleepIn(400);
                    }
                } else if (s === 'gestureBar') {
                    // 底部手势条横滑切回上一个 App。y 取 screenH-10（手势条本身），
                    // 让系统识别为「横滑切换」而不是页面内滑动。
                    log('  · launch 未拉回，改用手势条横滑切回');
                    var y = H - 10;
                    for (var k = 0; k < 3; k++) {
                        try { PRIM.swipeIn(Math.round(W * 0.3), y, Math.round(W * 0.7), y, 110); } catch (e) { kitRethrowStop(e); }
                        PRIM.sleepIn(1200);
                        if (isFg()) { invalidate(); log('  · 已切回目标 App'); return true; }
                    }
                }
            }
            log('  ! 未能拉回目标 App');
            return false;
        }

        /* ---------------- 其它动作 ---------------- */

        function swipePx(x1, y1, x2, y2, ms) {
            var ax1 = Math.round(x1), ay1 = Math.round(y1);
            var ax2 = Math.round(x2), ay2 = Math.round(y2);
            log('  · 滑动 (' + ax1 + ',' + ay1 + ') → (' + ax2 + ',' + ay2 + ')');
            try { PRIM.swipeIn(ax1, ay1, ax2, ay2, ms || 500); } catch (e) { kitRethrowStop(e); log('  ! 滑动失败 ' + e); }
            stat('scrolls');
            invalidate();
            PRIM.sleepIn(cfg.afterSwipeMs || 1100);
        }

        function swipeByRatio(r, ms) {
            swipePx(W * r[0], H * r[1], W * r[2], H * r[3], ms);
        }

        function inputText(sel, text) {
            var it = findOne(sel);
            if (!it) return false;
            tapNode(it, '输入框');
            PRIM.sleepIn(400);
            try { PRIM.inputIn(String(text)); } catch (e) { kitRethrowStop(e);
                try { PRIM.setTextIn(0, String(text)); } catch (e2) { kitRethrowStop(e2); return false; }
            }
            PRIM.sleepIn(300);
            return true;
        }

        function longPress(sel, ms) {
            var it = findOne(sel);
            if (!it) return false;
            try { PRIM.longClick(it.cx, it.cy); } catch (e) { kitRethrowStop(e); return false; }
            invalidate();
            PRIM.sleepIn(ms || 800);
            return true;
        }

        function back(opts) {
            log('  · back');
            try { PRIM.backIn(); } catch (e) { kitRethrowStop(e); }
            invalidate();
            PRIM.sleepIn(900);
            if (opts && opts.dismissLeave) {
                dismissLeaveDialog();
            }
        }

        /**
         * backToBean —— 不管落在哪个页面，都把「京豆任务页」弄回来。
         *
         * 真机事故（2026-11-23 14:33）：点「去浏览」后落到
         * `com.jd.lib.productdetail.ProductDetailActivity`（裸商品详情页），
         * 那里**既没有「立即返回」按钮、也没有任务倒计时**，只有商品内容。
         * waitCountdown 找不到返回按钮就只记一句日志，于是流程卡在商品页，
         * 后续每轮都「找不到全部任务」直到 idle 退出。
         *
         * 原脚本 jd_秒杀.js 的 doLandingStay 结尾有兜底：
         *   没有「立即返回」→ back() → 若弹挽留弹窗（确定离开/残忍离开）再点一次。
         * 这里把同一套逻辑收进运行时，并用 isBeanPage 判定收工。
         *
         * 判定「已经是京豆页就不 back」：照抄原脚本 safeBack 的教训 ——
         * 在天铁领豆页 back 会直接退出任务浮层（用户明确要求过不要 back）。
         */
        function isBeanPage() {
            // 先看无障碍（快），读不到再看 OCR
            var kws = ['全部任务', '做任务解锁刮卡', '立即刮卡', '天天领豆'];
            for (var i = 0; i < kws.length; i++) {
                try {
                    if (PRIM.descContains(kws[i]).find().size() > 0) return true;
                } catch (e) { kitRethrowStop(e); }
                try {
                    if (PRIM.textContains(kws[i]).find().size() > 0) return true;
                } catch (e) { kitRethrowStop(e); }
            }
            return ocrFindAll(kws, { force: true, match: 'contains' }).length > 0;
        }

        /** 挽留弹窗：京东在 back 之后会弹「确定离开/残忍离开/继续浏览」 */
        function dismissLeaveDialog() {
            var kws = ['确定离开', '残忍离开', '放弃福利', '继续浏览', '再逛逛'];
            for (var i = 0; i < kws.length; i++) {
                var n = null, b = null;
                try { n = PRIM.text(kws[i]).findOnce(); } catch (e) { kitRethrowStop(e); n = null; }
                if (!n) { try { n = PRIM.desc(kws[i]).findOnce(); } catch (e) { kitRethrowStop(e); n = null; } }
                if (n) { try { b = n.bounds(); } catch (e) { kitRethrowStop(e); b = null; } }
                if (b && inScreen(b, H, W)) {
                    log('  · 关闭挽留弹窗「' + kws[i] + '」');
                    PRIM.click(Math.round((b.left + b.right) / 2), Math.round((b.top + b.bottom) / 2));
                    PRIM.sleepIn(1200);
                    invalidate();
                    return true;
                }
            }
            return false;
        }

        /**
         * 回到京豆页。返回 true=已在京豆页。
         * 顺序（每一步都先判「是不是已经在京豆页了」）：
         *   ① 点「立即返回」（任务落地页专用按钮）
         *   ② back（商品详情/普通 H5）
         *   ③ dismissLeaveDialog（京东的挽留弹窗，挡住 back 时）
         *   ④ recoverForeground（跳到了别家 App）
         */
        function backToBean(opts) {
            opts = opts || {};
            var tries = opts.tries || 4;
            if (isBeanPage()) { log('  · 已在京豆页，无需返回'); return true; }
            for (var t = 0; t < tries; t++) {
                /**
                 * ⚠ 先判「有没有退出京东」。
                 *
                 * 真机实测（2026-11-23 14:41）：商品详情页按 back **会直接退出京东**，
                 * 落到微信（com.tencent.mm）。此时再按 back 毫无意义 ——
                 * 那是在别人的 App 里后退，只会把用户越带越远。
                 * 正确做法是立刻 launch 把京东拉回来，而不是继续 back。
                 *
                 * 这也是 14:41:34 那条「没能回到京豆页（当前 BabelActivity）」
                 * 的成因：back 已经把京东切走，recover 又把它拉回来，
                 * 拉回来时页面恰好是 BabelActivity，但等到循环退出时才判，已经晚了。
                 */
                if (!isFg()) {
                    log('  · [回任务页] 已离开京东（当前 ' + PRIM.currentPackage() + '），先 launch 拉回');
                    if (recoverForeground({ strategies: ['launch', 'gestureBar'], waitMs: 8000 })) {
                        // launch 回来通常还停在离开时那一页，需要再判一次
                        var st0 = PRIM.now();
                        while (PRIM.now() - st0 < 6000) {
                            PRIM.sleepIn(700);
                            if (isBeanPage()) { log('  · ✓ 拉回后已在京豆页'); return true; }
                        }
                    }
                    continue;
                }
                // ① 「立即返回」：先无障碍，再 OCR
                var rb = null;
                try {
                    var n = PRIM.textContains('立即返回').findOnce();
                    if (n) { var b = n.bounds(); if (b && inScreen(b, H, W)) rb = b; }
                } catch (e) { kitRethrowStop(e); rb = null; }
                if (!rb) {
                    var hit = ocrFindAll(['立即返回'], { force: true, match: 'contains' })[0];
                    if (hit) rb = { left: hit.left, top: hit.top, right: hit.right, bottom: hit.bottom };
                }
                if (rb) {
                    var cx = Math.round((rb.left + rb.right) / 2);
                    var cy = Math.round((rb.top + rb.bottom) / 2);
                    log('  · [回任务页] 点「立即返回」@(' + cx + ',' + cy + ')');
                    if (!tapPoint(cx, cy, '立即返回')) { PRIM.sleepIn(800); continue; }
                } else {
                    /**
                     * ② back
                     *
                     * ⚠ back 间隔必须短（默认 1.8s），且**不要先等一轮再 back**。
                     *
                     * 真机对照实测（2026-11-23 16:29~16:30，同机同页，两组独立实验）：
                     *   · 间隔 1.8s back 两次 → 第 2 次就到 BabelActivity（两次均成功）
                     *   · 间隔 6.0s back 四次 → **四次都停在小程序里**（IR 的 backToBean 实测）
                     *
                     * 原因是小程序容器（MantoActivityUp1）的落地页会自己重置状态：
                     * 等 6 秒再 back，等于每次都回到「刚进入」的样子，永远退不出。
                     * 这是「等太久反而退不出」，不是超时不够 —— 别去调大 waitMs。
                     */
                    var gap = opts.backGapMs || 1800;
                    log('  · [回任务页] 没看到「立即返回」，直接 back 第 ' + (t + 1) + ' 次');
                    try { PRIM.backIn(); } catch (e) { kitRethrowStop(e); }
                    invalidate();
                    /**
                     * back 之后就在 gap 内复查，**不要额外再加等待**。
                     *
                     * 实测有效的节奏是「back → 约 1.8s → back」（2 次就出去）。
                     * 早期写成 back → sleep(gap) → 再复查 1.5s，实际间隔变成 3.3s，
                     * 加上 waitMs 剩下的时间甚至到 8s —— 全都不行。
                     * 所以复查必须**嵌在 gap 里**：总间隔 = gap，不多不少。
                     */
                    var gst = PRIM.now();
                    var got = false;
                    while (PRIM.now() - gst < gap) {
                        PRIM.sleepIn(500);
                        /**
                         * 命中后必须 invalidate()。
                         *
                         * 真机 / 模拟器都踩到过：页面刚从落地页回到京豆页时，
                         * 1.2s 的节点快照缓存里还是**落地页**的内容。
                         * 这里若不清缓存，紧接着的判据（「回来看到立即刮卡吗」）
                         * 读到的仍是旧帧 → 把已成功的任务判成「未计入」。
                         */
                        if (isBeanPage()) { got = true; break; }
                    }
                    if (got) { invalidate(); log('  · ✓ 已回到京豆页'); return true; }
                    // ③ 挽留弹窗
                    dismissLeaveDialog();
                    continue;
                }
                /**
                 * 每次动作后给页面时间渲染 —— 但**复查窗口要短**。
                 *
                 * 早期这里写成「等满 waitMs 再去下一轮」，于是 back 的实际间隔
                 * 就等于 waitMs（6s），正好踩中上面那个「等太久退不出」的坑：
                 * 真机实测 back 间隔 6s × 5 次全部失败，间隔 1.8s × 2 次就成功。
                 * 现在：这一轮只复查 1.5s（够 Babel 渲染），不回去就**立刻进下一轮 back**。
                 * waitMs 只作为「单轮最多等多久」的上限，不再决定 back 节奏。
                 */
                var st = PRIM.now();
                var probeUntil = st + 1500;
                while (PRIM.now() < probeUntil) {
                    PRIM.sleepIn(500);
                    /**
                     * 命中后必须 invalidate()。
                     *
                     * 真机 / 模拟器都踩到过：页面刚从落地页回到京豆页时，
                     * 1.2s 的节点快照缓存里还是**落地页**的内容。
                     * 这里若不清缓存，紧接着的判据（「回来看到立即刮卡吗」）
                     * 读到的仍是旧帧 → 把已成功的任务判成「未计入」，
                     * 白跑一轮还记一条 ✗（真机 15:02 就是这么误报的）。
                     */
                    if (isBeanPage()) {
                        invalidate();
                        log('  · ✓ 已回到京豆页');
                        return true;
                    }
                }
            }
            // 兜底：可能 bp 后又跑偏了
            if (!isFg() && recoverForeground({ waitMs: 6000 }) && isBeanPage()) {
                log('  · ✓ 最终 recover 后已在京豆页');
                return true;
            }
            log('  ! 没能回到京豆页（当前 ' + PRIM.currentActivity() + '）');
            return false;
        }

"""
