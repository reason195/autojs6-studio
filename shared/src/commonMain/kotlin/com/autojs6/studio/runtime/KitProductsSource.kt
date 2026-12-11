package com.autojs6.studio.runtime

/**
 * aj6_kit.js 第 4 段：「点并排商品」类任务：findProductCards 与 tapProducts（含 back 复查的硬上限）。
 *
 * 只由 [Aj6KitRuntime.SOURCE] 按固定顺序拼接使用；段边界可能落在 IIFE 或 boot 函数体中间，
 * 不能单独执行，也不要调整拼接顺序。JS 里的 `$` 一律写成 `${'$'}`。
 */
internal val KIT_SRC_PRODUCTS = """
        /* ---------------- 点「并排商品」（点2个商品 类任务） ---------------- */

        /**
         * findProductCards —— 在视口下方找「并排的商品卡」。
         *
         * 为什么要有这个能力（用户 2026-11-23 口述，真机 15:33~15:34 实测通过）：
         *   「天天刮京豆」页有一个「点2个商品 领3京豆」的任务。做法**不是**点任务卡，
         *   而是直接点页面下方的商品：视口底部并排两张商品图，点左、回来、点右、
         *   回来，任务卡上就出现「点击领取3京豆」，点它才入账。
         *   用户原话：「不用找任务卡，直接点两个商品，视口下方就是并排的两个商品，
         *   点左边再点右边，再找页面上有没有领取的文案，点击就可以领取了。」
         *
         * 判据全部来自真机 ui_dump（1080x2376）：
         *   左商品 clickable bounds [27,1626][534,2328] center=(280,1977)
         *   右商品 clickable bounds [546,1626][1053,2328] center=(799,1977)
         *
         *   · clickable = true    —— 商品卡整块可点
         *   · t / d 都为空       —— 商品卡在这页**没有文字**；有文字的是标题/价格，
         *                           点标题不保证跳转（真机点空过）
         *   · 宽 > 屏宽 30%       —— 并排两卡各约一半宽；滤掉图标、小按钮
         *   · 高 > 屏高 12%       —— 滤掉细长条（tab 栏、分隔线）
         *   · 包含关系去重        —— 父容器与子容器都会 clickable，不去重会点两次同一张
         *
         * 只走无障碍：OCR 读不到「无文字的图片」，所以无障碍全空时这个任务做不了。
         * 这不是缺陷，是页面的物理事实 —— 日志里会如实写「只找到 0 张」。
         */
        function findProductCards(o) {
            o = o || {};
            var band = o.band || null;
            if (!band && o.bandRatio) {
                band = [Math.round(H * o.bandRatio[0]), Math.round(H * o.bandRatio[1])];
            }
            if (!band) band = [Math.round(H * 0.62), H];
            var minW = o.minWidth || Math.round(W * 0.3);
            var minH = o.minHeight || Math.round(H * 0.12);
            var limit = o.limit || 4;

            /**
             * 数据源：全树遍历，不是 snap()。
             * snap() 只留「有文字」的节点，而商品卡是**纯图片**（text/desc 全空），
             * 用 snap() 永远拿到 0 张 —— 模拟器第一次跑就暴露了这一点
             * （日志「只找到 0 张」而画面明明有两张卡）。
             */
            var raw = PRIM.allNodes();
            var out = [];
            var i;
            if (raw && raw.size) {
                for (i = 0; i < raw.size(); i++) {
                    var n = raw.get(i);
                    var ck = false;
                    try { ck = !!n.clickable(); } catch (e) { kitRethrowStop(e); ck = false; }
                    if (!ck) continue;
                    var b = rectOf(n);
                    if (!b) continue;
                    var t = '', d = '';
                    try { t = n.text() || ''; } catch (e) { kitRethrowStop(e); t = ''; }
                    try { d = n.desc() || ''; } catch (e) { kitRethrowStop(e); d = ''; }
                    if (t || d) continue;
                    if (b.cy < band[0] || b.cy > band[1]) continue;
                    if (b.width < minW || b.height < minH) continue;
                    if (forbid.length && inZones(b.cy, forbid)) continue;
                    out.push({
                        node: n, t: '', d: '', clickable: true, src: 'a11y',
                        left: b.left, top: b.top, right: b.right, bottom: b.bottom,
                        cx: b.cx, cy: b.cy, w: b.width, h: b.height
                    });
                }
            } else {
                /** 兜底：容器不给 className 时退回快照（至少不会崩） */
                log('  ! 全树遍历不可用（className.find 返回空），退回快照找商品卡');
                var nodes = snap();
                for (i = 0; i < nodes.length; i++) {
                    var it = nodes[i];
                    if (!it.clickable || it.t || it.d) continue;
                    if (it.cy < band[0] || it.cy > band[1]) continue;
                    if (it.w < minW || it.h < minH) continue;
                    if (forbid.length && inZones(it.cy, forbid)) continue;
                    out.push(it);
                }
            }

            /** 包含关系去重：父子容器都会 clickable，不去重会把同一张卡当两张点两次 */
            var keep = [];
            for (i = 0; i < out.length; i++) {
                var cur = out[i];
                var swallowed = false;
                for (var k = 0; k < out.length; k++) {
                    if (k === i) continue;
                    var oth = out[k];
                    var curInOth = cur.left >= oth.left - 8 && cur.top >= oth.top - 8
                        && cur.right <= oth.right + 8 && cur.bottom <= oth.bottom + 8;
                    if (!curInOth) continue;
                    /** 完全重合时只留一个（用索引次序决定，保证确定性） */
                    if (cur.left === oth.left && cur.top === oth.top
                        && cur.right === oth.right && cur.bottom === oth.bottom) {
                        if (k < i) { swallowed = true; break; }
                        continue;
                    }
                    swallowed = true;
                    break;
                }
                if (!swallowed) keep.push(cur);
            }
            out = keep;

            out.sort(function (a, b) { return a.left - b.left; });
            if (out.length > limit) out = out.slice(0, limit);
            return out;
        }

        /**
         * tapProducts —— 「点 N 个并排商品 → 逐个回到京豆页 → 点领取」。
         *
         * 返回 { ok, tapped, claimed, why }。只有**领到**才算 ok：
         *   点了商品但没出现「已领取」时不记 acted，否则 whileBudget 会一直认为
         *   「这轮有推进」，变成死循环点商品（真机上表现为白点几十次）。
         *
         * 不滑动页面（用户明确要求）。找不到商品卡就直接返回，交给 IR 的 onFail。
         */
        function tapProducts(o) {
            o = o || {};
            var res = { ok: false, tapped: 0, claimed: false, why: '' };
            var need = (typeof o.count === 'number' && o.count > 0) ? o.count : 2;
            var cards = findProductCards(o);

            if (cards.length < need) {
                res.why = '视口下方只找到 ' + cards.length + ' 张并排商品卡（需要 ' + need + ' 张）';
                log('  · ' + res.why);
                if (cards.length) {
                    var brief = [];
                    for (var b = 0; b < cards.length; b++) {
                        brief.push('@(' + cards[b].cx + ',' + cards[b].cy + ')'
                            + cards[b].w + 'x' + cards[b].h);
                    }
                    log('  · 候选商品卡：' + brief.join(' / '));
                }
                return res;
            }

            var afterTap = o.afterTapMs || ((cfg.afterTapMs || 900) + 1600);
            var backWait = o.backWaitMs || 5000;

            for (var c = 0; c < need; c++) {
                if (!guard()) { res.why = '护栏拦下（风控/超时）'; break; }
                var card = cards[c];
                log('  · 点第 ' + (c + 1) + ' 张商品卡 @(' + card.cx + ',' + card.cy + ')');
                if (!tapPoint(card.cx, card.cy, '商品' + (c + 1))) {
                    res.why = '第 ' + (c + 1) + ' 张商品卡点击失败';
                    break;
                }
                PRIM.sleepIn(afterTap);
                if (!isBeanPage()) {
                    log('  · 跳到了 ' + PRIM.currentActivity() + '，back 回京豆页');
                    try { PRIM.backIn(); } catch (e) { kitRethrowStop(e); }
                    invalidate();
                    /**
                     * back 之后**不能只等**：真机上 back 有时被京东的挽留弹窗吃掉，
                     * 有时商品页是「详情页套详情页」需要退两层。
                     * 所以这里每 1.5s 复查一次，依次尝试：关弹窗 → 离开京东就 launch →
                     * 还在京东就再 back（上限 3 次）。全程用 isBeanPage 判定，不靠 activity 名。
                     */
                    var backs = 1, lastAt = PRIM.now(), st = PRIM.now(), backOk = false;
                    var gapBack = o.backGapMs || 1800;
                    // 关弹窗 / 拉回前台都会重置 st：挽留弹窗反复出现时循环永不结束，所以另设硬上限并尊重总时长预算。
                    var hardDeadline = PRIM.now() + backWait * 3;
                    while (PRIM.now() - st < backWait && PRIM.now() < hardDeadline && !overBudget()) {
                        PRIM.sleepIn(500);
                        if (isBeanPage()) { backOk = true; break; }
                        if (PRIM.now() - lastAt < gapBack) continue;
                        lastAt = PRIM.now();
                        if (dismissLeaveDialog()) { st = PRIM.now(); continue; }
                        if (!isFg()) {
                            log('  · 已离开京东（' + PRIM.currentPackage() + '），launch 拉回');
                            recoverForeground({ waitMs: 4000 });
                            st = PRIM.now();
                            continue;
                        }
                        if (backs < 4) {
                            log('  · back 后还没回京豆页，再 back 一次（第 ' + (backs + 1) + ' 次）');
                            try { PRIM.backIn(); } catch (e) { kitRethrowStop(e); }
                            invalidate();
                            backs++;
                            lastAt = PRIM.now();
                        }
                    }
                    if (!backOk) {
                        res.why = '第 ' + (c + 1) + ' 个商品 back 后没回到京豆页（'
                            + PRIM.currentActivity() + '）';
                        log('  ! ' + res.why);
                        break;
                    }
                    log('  · ✓ 已回到京豆页');
                }
                res.tapped++;
            }

            if (res.tapped < need) {
                if (!res.why) res.why = '只点了 ' + res.tapped + '/' + need + ' 张商品';
                return res;
            }

            /**
             * 领取文案。默认**不含**裸「领取」：`contains('领取')` 会命中「已领取奖励」，
             * 于是每轮都去点一个已经领完的按钮（这条坑在 ocrSubstrWarn 里写过同类事故）。
             */
            var claimKws = o.claimKeywords || ['点击领取', '立即领取', '去领取'];
            var doneKws = o.doneKeywords || ['已领取'];
            var tries = o.claimTries || 3;

            for (var t = 0; t < tries; t++) {
                if (t) PRIM.sleepIn(o.claimGapMs || 2000);
                if (!guard()) break;
                var hits = ocrFindAll(claimKws, { force: true, match: 'contains' });
                var pick = null;
                for (var h = 0; h < hits.length; h++) {
                    var line = hits[h];
                    var isDone = false;
                    for (var d = 0; d < doneKws.length; d++) {
                        if (line.t.indexOf(doneKws[d]) >= 0) { isDone = true; break; }
                    }
                    if (isDone) continue;
                    if (!inScreen({ left: line.left, top: line.top, right: line.right, bottom: line.bottom }, H, W)) continue;
                    pick = line;
                    break;
                }
                if (!pick) {
                    log('  · 第 ' + (t + 1) + ' 次没看到可点的领取文案（' + claimKws.join('/') + '）');
                    continue;
                }
                log('  · 看到领取文案「' + pick.t + '」@(' + pick.cx + ',' + pick.cy + ')，点击');
                if (!tapPoint(pick.cx, pick.cy, '领取')) continue;
                PRIM.sleepIn(o.claimWaitMs || 2500);
                invalidate();
                var done = ocrFindAll(doneKws, { force: true, match: 'contains' });
                if (done.length) {
                    res.claimed = true;
                    res.ok = true;
                    log('  · ✓ 领取成功（页面已显示「' + done[0].t + '」）');
                    break;
                }
                log('  · 点了领取但没出现「' + doneKws.join('/') + '」，再试一次');
            }

            if (!res.ok) {
                res.why = res.why || ('点了 ' + res.tapped + ' 张商品，但没领到（没出现已领取文案）');
            }
            return res;
        }

"""
