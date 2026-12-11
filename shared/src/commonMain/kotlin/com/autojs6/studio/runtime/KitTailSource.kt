package com.autojs6.studio.runtime

/**
 * aj6_kit.js 第 5 段：OCR 兜底、启动 / 深链、收尾，以及 Kit 的导出对象与 module.exports。
 *
 * 只由 [Aj6KitRuntime.SOURCE] 按固定顺序拼接使用；段边界可能落在 IIFE 或 boot 函数体中间，
 * 不能单独执行，也不要调整拼接顺序。JS 里的 `$` 一律写成 `${'$'}`。
 */
internal val KIT_SRC_TAIL = """
        /* ---------------- OCR 兜底 ---------------- */

        function ocrLines(band) {
            var img = null, src = null, out = [];
            try {
                img = PRIM.captureScreen();
                if (!img) return [];
                src = img;
                if (band) {
                    src = PRIM.clip(img, 0, band[0], W, band[1] - band[0]) || img;
                }
                var rs = PRIM.ocrDetect(src) || [];
                var dy = band ? band[0] : 0;
                for (var i = 0; i < rs.length; i++) {
                    var b = rs[i].bounds;
                    if (!b) continue;
                    var t = (rs[i].label || rs[i].text || '').replace(/\s/g, '');
                    if (!t) continue;
                    out.push({
                        t: t,
                        left: b.left, top: b.top + dy,
                        right: b.right, bottom: b.bottom + dy,
                        w: b.right - b.left, h: b.bottom - b.top,
                        cx: Math.round((b.left + b.right) / 2),
                        cy: Math.round((b.top + b.bottom) / 2) + dy
                    });
                }
            } catch (e) { kitRethrowStop(e); log('  ! OCR 异常 ' + e); }
            finally {
                if (band && src && src !== img) PRIM.recycle(src);
                if (img) PRIM.recycle(img);
            }
            return out;
        }

        function ocrFind(kws, band) {
            var list = ocrLines(band);
            var arr = isArr(kws) ? kws : [kws];
            for (var i = 0; i < list.length; i++) {
                for (var k = 0; k < arr.length; k++) {
                    if (list[i].t.indexOf(arr[k]) >= 0) return list[i];
                }
            }
            return null;
        }

        /**
         * OCR 快照：同一帧（同 band、未失效）只截一次屏。
         *
         * ttlMs 默认 1500 —— 照抄原脚本 ocrItems() 的缓存窗口。
         * 为什么要给窗口而不是「一直用到失效」：
         *   浮层常有自动播放的动画、倒计时、轮播，画面自己就会变；
         *   1.5s 是原脚本在「天天刮京豆」这类页面调出来的经验值，
         *   再长就会出现「按旧坐标点击，点歪」。
         *
         * force=true 时**强制重截**（倒计时类场景必须绕过缓存，
         * 否则读数滞后会把归零时刻整体推后 —— 这条经验写在 scanLanding 里）。
         */
        function ocrSnap(o) {
            o = o || {};
            var band = o.band || null;
            var ttl = (typeof o.ttlMs === 'number') ? o.ttlMs : 1500;
            if (o.force) { ocache.lines = null; ocache.at = 0; ocache.key = ''; }
            var key = band ? (band[0] + ':' + band[1]) : 'full';
            if (ocache.lines && ocache.key === key && (PRIM.now() - ocache.at) < ttl) {
                return ocache.lines;
            }
            var lines = ocrLines(band);
            ocache.lines = lines;
            ocache.at = PRIM.now();
            ocache.key = key;
            return lines;
        }

        /**
         * 按 OCR 找全部命中行（同一帧内可拿到多个目标）。
         *
         * 为什么要「全部」而不是「第一个」：
         *   京豆任务页一屏上有「签到卡」「刮卡+1」「每日奖励」「开心收下」多个按钮，
         *   需要按坐标排序后逐个处理；只取第一个会漏掉其余（原脚本 ocrItems()
         *   就是返回数组再逐个 filter 的）。
         *
         * opts: { band, match: 'contains'|'eq'|'regex', ttlMs, force, maxY, minY }
         *
         * 子串撞车记录：同一关键词只喊一次，避免每轮刷屏。
         *
         * 必须声明在 ocrFindAll **之前**。早期写在它下面（函数声明会提升、
         * 但 `var _substrWarned = {}` 的赋值不会），于是第一次调用时它是 undefined，
         * `_substrWarned[...] = true` 直接抛 TypeError ——
         * 而 ocrFindAll 的调用方包着 try/catch，异常被吞掉，
         * 表现为「OCR 明明读到那行字，命中数却是 0」。
         * 这个坑在写测试时立刻暴露了（[4d] 命中 0 条）。
         */
        var _substrWarned = {};

        function ocrFindAll(kws, o) {
            o = o || {};
            var arr = isArr(kws) ? kws : (kws == null ? [] : [kws]);
            var list = ocrSnap(o);
            var match = o.match || 'contains';
            var out = [];
            for (var i = 0; i < list.length; i++) {
                var line = list[i];
                if (o.minY != null && line.cy < o.minY) continue;
                if (o.maxY != null && line.cy > o.maxY) continue;
                var hit = false;
                for (var k = 0; k < arr.length && !hit; k++) {
                    var kw = String(arr[k]);
                    if (match === 'eq') hit = (line.t === kw);
                    else if (match === 'regex') {
                        try { hit = new RegExp(kw, 'i').test(line.t); } catch (e) { kitRethrowStop(e); hit = false; }
                    } else hit = (line.t.indexOf(kw) >= 0);
                }
                if (!hit) continue;
                var dup = false;
                for (var d = 0; d < out.length; d++) {
                    if (out[d] === line) { dup = true; break; }
                }
                if (!dup) out.push(line);
            }

            /**
             * 子串撞车告警（真机事故 2026-11-23）。
             *
             * 京豆页中心按钮只有一行字，两态互斥：
             *   「立即刮卡」      → 有卡
             *   「做任务解锁刮卡」→ 没卡
             * 但 `contains('立即刮卡')` **会命中「做任务解锁刮卡」**（后者包含前者）。
             * 后果：明明没卡，`K.exists()` 却返回 true，于是每轮都去点一个
             * 已经不存在的「立即刮卡」，整条「能刮就刮」的分支从未真正执行 ——
             * 而且日志看起来完全正常（「点击「立即刮卡」」）。
             *
             * 这类错误靠读 IR 发现不了，只能运行时把「关键词互为子串」这件事喊出来。
             * 不自动改成 eq：那会让「我要找包含这个字的整行」的场景静默失效。
             */
            if (match === 'contains' && !o._noWarn) {
                for (var w = 0; w < arr.length; w++) {
                    for (var v = 0; v < list.length; v++) {
                        var t = list[v].t;
                        if (t === String(arr[w])) continue;           // 精确相同不算撞车
                        if (t.indexOf(String(arr[w])) >= 0) {
                            _substrWarned[String(arr[w])] = true;
                        }
                    }
                }
            }
            // 稳定排序：同一横带（±30px）内按左→右，否则按上→下。
            // 任务页的按钮常常一行多个，纯按 top 排会把同一行的顺序打乱。
            out.sort(function (a, b) {
                if (Math.abs(a.cy - b.cy) > 30) return a.cy - b.cy;
                return a.left - b.left;
            });
            return out;
        }

        /**
         * 子串撞车日志出口：由调用方在拿到结果后调用（同一关键词只喊一次）。
         */
        function ocrSubstrWarn(kws) {
            var arr = isArr(kws) ? kws : [kws];
            for (var i = 0; i < arr.length; i++) {
                if (_substrWarned[String(arr[i])]) {
                    log('  ⚠ OCR「' + arr[i] + '」是更长文案的子串：contains 会误命中，'
                        + '这类互斥文案请把 match 改成 "eq"');
                    delete _substrWarned[String(arr[i])];
                }
            }
        }

        /** 按 OCR 点击。命中即点，未命中返回 null（调用方决定记失败还是走 onFail） */
        function ocrClick(kws, o) {
            o = o || {};
            var hit = o.all ? ocrFindAll(kws, o)[0] : (function () {
                var all = ocrFindAll(kws, o);
                return all.length ? all[0] : null;
            })();
            if (!hit) {
                log('  ! OCR 未命中「' + (isArr(kws) ? kws.join('/') : kws) + '」');
                return null;
            }
            var label = hit.t + '@ocr';
            if (!tapPoint(hit.cx, hit.cy, label)) return null;
            return hit;
        }

        /** 按 OCR 判断存在（复用缓存；不点击） */
        function ocrExists(kws, o) {
            return ocrFindAll(kws, o).length > 0;
        }

        /**
         * 把 OCR 命中行压成一行日志：「签到卡@(880,1412) / 刮卡+1@(870,1735)」。
         *
         * 排障时需要的是「识别到了什么、在哪」，而不是一个真假值 ——
         * 真机上坐标点歪时，只有把坐标打出来才能一眼看出是 OCR 认错字还是点击没生效。
         * limit 默认 8：canvas 页一屏常有 40+ 行，全打出来会把日志淹掉。
         */
        function ocrBrief(lines, limit) {
            if (!lines || !lines.length) return '（空）';
            var n = Math.min(lines.length, (typeof limit === 'number' ? limit : 8));
            var a = [];
            for (var i = 0; i < n; i++) {
                a.push(lines[i].t + '@(' + lines[i].cx + ',' + lines[i].cy + ')');
            }
            if (lines.length > n) a.push('…还有 ' + (lines.length - n) + ' 行');
            return a.join(' / ');
        }

        /**
         * 解析倒计时秒数。正则沿用 jd_JOY游记.js v1.2 实测集：
         *   继续浏览4秒 / 剩余10秒 / 10秒 / 10s / 00:10
         * 排除「恰好等于当前时刻的 mm:ss」，否则状态栏时间会被当成倒计时。
         */
        function parseCountdown(t) {
            if (!t) return null;
            var s = null, m;
            m = t.match(/(?:继续)?浏览\s*(\d+)\s*[秒sS]/); if (m) s = parseInt(m[1], 10);
            if (s == null) { m = t.match(/剩余\s*(\d+)\s*[秒sS]/); if (m) s = parseInt(m[1], 10); }
            if (s == null && /^\d{1,2}\s*[秒sS]${'$'}/.test(t)) s = parseInt(t, 10);
            if (s == null && /^\d{1,2}[:：]\d{2}${'$'}/.test(t)) {
                var d = new Date();
                var norm = t.replace('：', ':');
                var nowA = d.getHours() + ':' + padStr(d.getMinutes(), 2);
                var nowB = padStr(d.getHours(), 2) + ':' + padStr(d.getMinutes(), 2);
                if (norm !== nowA && norm !== nowB) {
                    var p = norm.split(':');
                    var ss = parseInt(p[1], 10);
                    if (ss <= 59) s = parseInt(p[0], 10) * 60 + ss;
                }
            }
            if (s != null && s >= 0 && s <= 900) return s;
            return null;
        }

        /**
         * 落地页停留（核心）。规则来自 jd_JOY游记 v1.2 的血债：
         * 固定 sleep(11000) 把页面加载算进去，实际有效浏览只有 8~9 秒 → 判「浏览时长不足」。
         * 正确做法：轮询倒计时归零 + graceMs 余量后再点返回；探不到倒计时才用 fallbackDwellMs。
         */
        function waitCountdown(cd) {
            cd = cd || {};
            var grace = cd.graceMs != null ? cd.graceMs : 2000;
            var poll = cd.pollMs || 600;
            var hard = cd.hardLimitMs || 120000;
            var kws = cd.keywords || ['立即返回', '点击立即返回', '已完成，点击立即返回'];
            var band = cd.band || null;

            // 停留时长的三个来源（优先级从高到低）：
            //   ① dwellSec —— 调用方从「当前任务副标题」里读出来的「浏览N秒」
            //   ② fallbackDwellMs
            //   ③ 默认 12s（= 京东常见 10s 要求 + 2s 余量）
            // jd_秒杀.js 的实测：同一个脚本里不同任务标注的秒数不一样（3s~15s），
            // 用统一常量必然有的判「不足」、有的白等。
            var fallback = cd.fallbackDwellMs != null ? cd.fallbackDwellMs : 12000;
            if (cd.dwellSec != null && cd.dwellSec > 0) {
                fallback = (cd.dwellSec + (grace / 1000)) * 1000;
                log('  · 任务标注浏览 ' + cd.dwellSec + 's，按标注时长停留');
            }
            var st = PRIM.now();
            /**
             * doneAt 必须在这里声明。
             * 早期漏了它，第 1324 行 `doneAt = PRIM.now()` 就变成了**隐式全局变量**：
             *   · 非严格模式下能跑，所以一直没报错；
             *   · 但两次 waitCountdown 会共用同一个全局值 —— 第一次结束了、
             *     第二次进循环时 doneAt 还是旧时间戳，于是 `(doneAt + grace) - now` 为负，
             *     余量等待被静默跳过（真实的「浏览时长不足」隐患）。
             */
            var lastSec = null, lastSeenAt = 0, zeroAt = 0, firstCdAt = 0, doneAt = 0;
            var sawCd = false, seq = [];
            log('  · 落地页停留：等倒计时归零（兜底 ' + Math.round(fallback / 1000)
                + 's，上限 ' + Math.round(hard / 1000) + 's）');

            while (PRIM.now() - st < hard) {
                var sc = scanLanding(band, kws, true);
                var sec = sc.sec;

                if (sec != null) {
                    if (!sawCd) firstCdAt = PRIM.now();
                    sawCd = true; lastSeenAt = PRIM.now();
                    if (sec !== lastSec) {
                        seq.push(sec);
                        if (seq.length === 1) log('  · 检测到倒计时 ' + sec + 's，等归零 + ' + Math.round(grace / 1000) + 's 余量');
                        lastSec = sec;
                    }
                    /**
                     * 归零时刻按「读到几秒就还差几秒」推算，并且**只向前收敛**（取 min）。
                     * jd_JOY游记 的教训：读到 1 秒不能算归零 —— 那还差 1 秒，
                     * 提前点返回正是「浏览时长不足」的直接成因（v1.1 八轮全被判不足）。
                     * 只有确实读到 0 秒，才算此刻归零。
                     */
                    var remain = sec > 0 ? sec : 0;
                    var cand = PRIM.now() + remain * 1000;
                    zeroAt = zeroAt ? Math.min(zeroAt, cand) : cand;
                }

                var can = false;
                if (sawCd) {
                    // 读到 0 且已停刷满余量 → 可以走
                    if (lastSec === 0 && PRIM.now() - lastSeenAt >= grace) can = true;
                    // 主路径：推算归零 + 余量已过
                    if (!can && zeroAt && PRIM.now() >= zeroAt + grace) can = true;
                } else if (PRIM.now() - st >= fallback) {
                    // 从未读到倒计时：必须真停满兜底时长，否则就是 v1.1 的固定 sleep 不足
                    log('  · 全程未探到倒计时，已停满兜底 ' + Math.round(fallback / 1000) + 's');
                    can = true;
                }

                if (can) { doneAt = PRIM.now(); break; }

                // 硬上限：读数异常时不要无限轮询
                if (sawCd && firstCdAt) {
                    var cap = Math.min(hard, (firstCdAt - st) + (fallback + grace) + 8000);
                    if (PRIM.now() - st > cap) {
                        log('  ! 停留超预期（已 ' + Math.round((PRIM.now() - st) / 1000) + 's），强制继续');
                        doneAt = PRIM.now(); break;
                    }
                }
                PRIM.sleepIn(sc.src === 'node' ? 400 : poll);   // 无障碍轮询可以更快
            }

            if (seq.length > 1) log('  · 倒计时轨迹: ' + seq.join('→') + '（' + seq.length + ' 次读数）');
            if (!doneAt) {
                log('  ! 到达停留硬上限 ' + Math.round(hard / 1000) + 's，直接尝试返回');
            }

            var rbPt = findReturnButton(band, kws);
            if (!rbPt) { log('  ! 没看到「立即返回」按钮，交给后续节点处理'); return null; }
            // 点击前走一次护栏：京东有些浏览任务落地在结算/下单页，那里绝不能点任何东西
            if (!guard()) { log('  ! 护栏拦截，未点击返回'); return null; }
            log('  · 点「立即返回」@(' + rbPt.cx + ',' + rbPt.cy + ')');
            PRIM.click(rbPt.cx, rbPt.cy);
            invalidate();
            PRIM.sleepIn(1200);
            return rbPt;
        }

        /**
         * 落地页扫描：**无障碍优先，OCR 兜底**。
         * jd_JOY游记 nodeOrOcrScan() 的实测结论：无障碍能拿到原生控件文字，比 OCR
         * 快且准；只有 canvas 页（读不到文本节点）才回退 OCR。原实现在这里只会 OCR，
         * 结果每个扫描周期贵 1.5~1.7s（真机实测 OCR 35 行耗时 1690ms）。
         */
        function scanLanding(band, kws, force) {
            var out = { rb: null, sec: null, src: 'node' };

            // ① 无障碍。倒计时每秒都在变，必须绕过 1.2s 快照缓存，
            //    否则读数滞后会把「归零时刻」整体推后（实测多等 2s）。
            //    jd_JOY游记 的 nodeOrOcrScan 也是每次都重新 find()，不缓存。
            if (force) invalidate();
            var nodes = snap();
            var inBand = function (cy) { return !band || (cy >= band[0] && cy <= band[1]); };
            for (var i = 0; i < nodes.length; i++) {
                var it = nodes[i];
                var txt = (it.t || '') + '|' + (it.d || '');
                if (!it.cy || it.cy < 150 || !inBand(it.cy)) continue;
                if (!out.rb) {
                    for (var k = 0; k < kws.length; k++) {
                        if (txt.indexOf(kws[k]) >= 0) { out.rb = { t: it.t || it.d, cx: it.cx, cy: it.cy }; break; }
                    }
                }
                if (out.sec == null) {
                    var v = parseCountdown(it.t) ;
                    if (v == null) v = parseCountdown(it.d);
                    if (v != null) out.sec = v;
                }
            }
            if (out.rb || out.sec != null) return out;

            // ② OCR 兜底
            out.src = 'ocr';
            var lines = ocrLines(band);
            for (var j = 0; j < lines.length; j++) {
                if (!out.rb) {
                    for (var m = 0; m < kws.length; m++) {
                        if (lines[j].t.indexOf(kws[m]) >= 0) { out.rb = { t: lines[j].t, cx: lines[j].cx, cy: lines[j].cy }; break; }
                    }
                }
                if (out.sec == null) {
                    var w = parseCountdown(lines[j].t);
                    if (w != null) out.sec = w;
                }
            }
            return out;
        }

        function findReturnButton(band, kws) {
            var sc = scanLanding(band, kws, false);   // 循环刚扫过，这里复用缓存即可
            return sc.rb ? { t: sc.rb.t, cx: sc.rb.cx, cy: sc.rb.cy } : null;
        }

        /**
         * toast 抓拍。京东活动 toast 是 H5 内绘制，events.observeToast() 抓不到
         * （jd_频道_京东校园 v7.0 实测），只能「点击后立刻连拍 + 裁剪 OCR」。
         * 实测存活约 1.4s，连拍 84~92ms/帧。
         */
        function toastBurst(kws, o) {
            o = o || {};
            var frames = o.frames || 8;
            var gap = o.gapMs || 110;
            var band = o.band || [850, 1650];
            var arr = isArr(kws) ? kws : [kws];
            var hit = null;
            for (var i = 0; i < frames; i++) {
                var lines = ocrLines(band);
                for (var j = 0; j < lines.length && !hit; j++) {
                    for (var k = 0; k < arr.length; k++) {
                        if (lines[j].t.indexOf(arr[k]) >= 0) { hit = lines[j].t; break; }
                    }
                }
                if (hit) break;
                PRIM.sleepIn(gap);
            }
            if (hit) log('  · 捕获 toast：「' + hit + '」');
            return hit;
        }

        /* ---------------- 启动 / 深链 ---------------- */

        function launch() {
            for (var k = 0; k < 2; k++) {
                if (!isFg()) {
                    log('  · 启动 ' + pkg + (k ? '（重试）' : ''));
                    PRIM.launchApp(pkg);
                }
                var st = PRIM.now();
                while (PRIM.now() - st < 20000) {
                    if (isFg()) return true;
                    PRIM.sleepIn(400);
                }
            }
            return false;
        }

        function openDeepLink(url) {
            log('  · 打开深链 ' + url);
            if (!PRIM.openUrl(url)) { log('  ! 深链打开失败'); return false; }
            var st = PRIM.now();
            while (PRIM.now() - st < (cfg.deeplinkWaitMs || 15000)) {
                if (isFg()) return true;
                PRIM.sleepIn(500);
            }
            return false;
        }

        /* ---------------- 收尾 ---------------- */

        function reportLeftover(title) {
            if (!title) return 0;
            for (var i = 0; i < stats.leftoverTitles.length; i++) {
                if (stats.leftoverTitles[i] === title) return stats.leftover;
            }
            stats.leftoverTitles.push(title);
            stats.leftover += 1;
            return stats.leftover;
        }

        function finish(result) {
            var r = result || (stats.leftover > 0 ? 'warn' : 'success');
            log('==== 结束：动作 ' + stats.acted + ' / 跳过 ' + stats.skipped
                + ' / 失败 ' + stats.failed + ' / 剩余 ' + stats.leftover
                + ' / 用时 ' + Math.round(elapsed() / 1000) + 's ====');
            if (stats.leftoverTitles.length) log('  · 未完成清单：' + stats.leftoverTitles.join('、'));
            PRIM.toastIn((cfg.name || cfg.id || 'flow') + '：' + String(r).toUpperCase());
            var RESULT = (r === 'success' ? true : (r === 'warn' ? 'WARN' : false));
            log('结果: ' + (RESULT === true ? 'SUCCESS' : (RESULT === 'WARN' ? 'WARN(有任务未做完)' : 'FAILED')));
            return RESULT;
        }

        return {
            cfg: cfg, stats: stats, log: log, stat: stat, elapsed: elapsed, overBudget: overBudget,
            curPkg: PRIM.currentPackage, curAct: PRIM.currentActivity,
            isFg: isFg, isDesktop: isDesktop, isSelfApp: isSelfApp,
            guard: guard, guardRisk: guardRisk, guardRisky: guardRisky, atRisk: atRisk, dismissDialogs: dismissDialogs,
            snap: snap, invalidate: invalidate, findOne: findOne, findAll: findAll, exists: exists,
            probe: probe, rowBind: rowBind, pageTitle: pageTitle, signature: signature,
            tapPoint: tapPoint, tapNode: tapNode, click: clickSel, back: back,
            swipe: swipeByRatio, swipePx: swipePx, input: inputText, longPress: longPress, launch: launch, openDeepLink: openDeepLink,
            waitFor: waitFor, waitGone: waitGone, waitVerify: waitVerify, waitCountdown: waitCountdown,
            parseDwellSec: parseDwellSec, recoverForeground: recoverForeground, isLandingPage: isLandingPage,
            goDesktop: goDesktop, findDesktopWidget: findDesktopWidget,
            ocrLines: ocrLines, ocrFind: ocrFind, ocrSnap: ocrSnap, ocrFindAll: ocrFindAll,
            ocrClick: ocrClick, ocrExists: ocrExists, ocrBrief: ocrBrief, ocrSubstrWarn: ocrSubstrWarn,
            isBeanPage: isBeanPage, backToBean: backToBean, dismissLeaveDialog: dismissLeaveDialog,
            findProductCards: findProductCards, tapProducts: tapProducts,
            parseCountdown: parseCountdown, toastBurst: toastBurst,
            finish: finish, reportLeftover: reportLeftover,
            inScreen: function (b) { return inScreen(b, H, W); },
            screen: { W: W, H: H }
        };
    }

    return { boot: boot, rectOf: rectOf, inScreen: inScreen, configure: configure, _prim: PRIM };
})();

if (typeof module !== 'undefined' && module.exports) module.exports = Kit;
"""
