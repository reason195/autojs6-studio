package com.autojs6.studio.runtime

/**
 * aj6_kit.js 第 1 段：IIFE 开头、停止信号（kitIsStopping / kitRethrowStop）、原生 API 解析（root / over / call / ns）、
 * PRIM 封装层（查询、动作、环境、文件、截图/OCR、可注入时钟）与 configure。
 *
 * 只由 [Aj6KitRuntime.SOURCE] 按固定顺序拼接使用；段边界可能落在 IIFE 或 boot 函数体中间，
 * 不能单独执行，也不要调整拼接顺序。JS 里的 `$` 一律写成 `${'$'}`。
 */
internal val KIT_SRC_PRIM = """
/**
 * aj6_kit.js  v1.0  —  Jingdou Studio 运行时（目标端库）
 * ------------------------------------------------------------------
 * 设计原则（全部来自本仓库十几个京东脚本的真机结论，不是凭空写的）：
 *   ① 只用无障碍控件树做主路径，OCR 只做兜底（jd_channel_common.js 头注）；
 *   ② 文本存在 ≠ 可见：京东把离屏节点留在树里，必须验包围盒（inScreen）；
 *   ③ 点击一律按 bounds 中心 click(x,y)，不依赖 clickable / compass 兜底；
 *   ④ 遇「安全验证 / 京东验证」停下等人，绝不硬闯（jd_频道_*、jd_9.9包邮 v2.4）；
 *   ⑤ 危险落地页（结算/支付/购物车）立即 back，绝不点按钮（jd_9.9包邮 v2.14）；
 *   ⑥ 浏览类任务必须「轮询倒计时归零 + 余量」再点返回，禁止固定 sleep（jd_JOY游记 v1.2）；
 *   ⑦ 逐条任务要能去重、能轮转（defer）、能记 leftover，否则把没做完报成 0（v2.9/v2.19）；
 *   ⑧ AutoJs6 自己抢前台不算「跨 App」（v2.19 isSelfApp）。
 *
 * 兼容性：ES5 语法（var / function），Rhino 与 V8 引擎均可运行。
 * 可测试性：所有设备 API 走 PRIM 封装层，Node 端可整套替换（见 test/fake_aj6.mjs）。
 * ------------------------------------------------------------------
 */

var Kit = (function () {

    /**
     * N-M11：AutoJs6 的「停止」是在 sleep / 控件查询里抛 ScriptInterruptedException（Java RuntimeException，
     * JS 的 catch 能抓到）。Kit 里大量容错式空 catch 会把它吞掉，sleep 立刻返回，
     * guardRisk(90s) / waitCountdown(120s) / launch 这些循环就按真实时间空转，用户按了停止脚本还在点。
     * 所以每个 catch 第一句都先调 kitRethrowStop：是停止信号就原样抛出，其余异常照旧容错。
     */
    function kitIsStopping() {
        try {
            if (typeof threads !== 'undefined' && threads && threads.currentThread) {
                var t = threads.currentThread();
                if (t && t.isInterrupted && t.isInterrupted()) return true;
            }
        } catch (x) { }
        return false;
    }

    function kitRethrowStop(err) {
        var s = '';
        try { s = String(err && err.javaException ? err.javaException : err); } catch (x) { }
        if (s.indexOf('Interrupted') >= 0) throw err;
        if (kitIsStopping()) throw err;
    }

    /* ==================================================================
     * 一、设备 API 封装层
     * 目的：把「哪些 AutoJs6 API 被用到」显式列出来，并可整体替换。
     * 解析顺序：globalThis 上的同名函数 → 脚本全局作用域里的函数。
     * ================================================================== */

    function root() {
        try { if (typeof globalThis !== 'undefined' && globalThis) return globalThis; } catch (e) { kitRethrowStop(e); }
        try { if (typeof global !== 'undefined' && global) return global; } catch (e) { kitRethrowStop(e); }
        return null;
    }

    /**
     * 注入表。键名 = AutoJs6 的全局函数名，因此 Node 端只要按同名打桩就能整套替换。
     * 例：Kit.configure({ click: fn, swipe: fn, sleep: fn, ocr: {...} })
     */
    var OVR = {};


    function over(name) {
        return Object.prototype.hasOwnProperty.call(OVR, name) ? OVR[name] : null;
    }


    /** 优先用注入实现，其次用全局同名函数，最后用脚本作用域里的同名函数 */
    function call(name, args, fallback) {
        var o = over(name);
        if (o) { return (typeof o === 'function') ? o.apply(null, args) : o; }
        var r = root();
        // 全局实现已经执行过：非停止类异常到此为止，不能再落到 eval 分支把同一个函数（连同点击等副作用）再调一次
        if (r && typeof r[name] === 'function') { try { return r[name].apply(null, args); } catch (e) { kitRethrowStop(e); return undefined; } }
        if (fallback) { return fallback.apply(null, args); }
        try { return eval(name).apply(null, args); } catch (e) { kitRethrowStop(e); return undefined; }
    }

    /** 读取注入对象上的属性（device / app / files / images / ocr 这类命名空间） */
    function ns(name) {
        var o = over(name);
        if (o) return o;
        var r = root();
        if (r && r[name]) return r[name];
        try { return eval(name); } catch (e) { kitRethrowStop(e); return null; }
    }

    var PRIM = {
        /* ---- 查询 ---- */
        text: function (v) { return call('text', [v]); },
        textContains: function (v) { return call('textContains', [v]); },
        desc: function (v) { return call('desc', [v]); },
        descContains: function (v) { return call('descContains', [v]); },
        className: function (v) { return call('className', [v]); },
        /**
         * 全树节点（含**无文字**的可点击容器）。
         *
         * 为什么需要它：takeSnap() 只收「text 或 desc 非空」的节点（否则快照会被
         * 无数无名容器塞爆）。但「点2个商品」任务的商品卡恰恰是 clickable 且
         * text/desc 全空的纯图片卡 —— 快照里永远没有它们。
         * 真机 15:33 实测（scratch/do_click2items.mjs 就是这么跑通的）：
         *   左 [27,1626][534,2328] / 右 [546,1626][1053,2328]，clickable=true，无文字。
         * 所以这种「按几何找无名可点卡」的场景必须单独走一次全树遍历。
         */
        allNodes: function () {
            var c = call('classNameMatches', ['.*']) || call('className', [/.*/]);
            if (!c) return null;
            try { return c.find(); } catch (e) { kitRethrowStop(e); return null; }
        },

        /* ---- 动作 ---- */
        click: function (x, y) { return call('click', [x, y]); },
        longClick: function (x, y) { return call('longClick', [x, y]); },
        swipeIn: function (a, b, c, d, ms) { return call('swipe', [a, b, c, d, ms]); },
        backIn: function () { return call('back', []); },
        homeIn: function () { return call('home', []); },
        inputIn: function (t) { return call('input', [t]); },
        setTextIn: function (i, t) { return call('setText', [i, t]); },
        sleepIn: function (ms) { call('sleep', [ms]); },
        toastIn: function (m) { call('toast', [m]); },

        /* ---- 环境 ---- */
        currentPackage: function () { return String(call('currentPackage', []) || ''); },
        currentActivity: function () { return String(call('currentActivity', []) || ''); },
        width: function () {
            var d = ns('device');
            var w = d && typeof d.width === 'number' ? d.width : 0;
            return w || 1080;
        },
        height: function () {
            var d = ns('device');
            var h = d && typeof d.height === 'number' ? d.height : 0;
            return h || 2400;
        },
        launchApp: function (pkg) {
            var a = ns('app');
            if (a && a.launch) { try { a.launch(pkg); return true; } catch (e) { kitRethrowStop(e); return false; } }
            return false;
        },
        openUrl: function (u) {
            var a = ns('app');
            if (a && a.openUrl) { try { a.openUrl(u); return true; } catch (e) { kitRethrowStop(e); return false; } }
            return false;
        },

        /* ---- 文件 ---- */
        writeFile: function (p, s) {
            var f = ns('files');
            if (f && f.write) { try { f.write(p, s); } catch (e) { kitRethrowStop(e); } }
        },
        appendFile: function (p, s) {
            var f = ns('files');
            if (f && f.append) { try { f.append(p, s); } catch (e) { kitRethrowStop(e); } }
        },

        /* ---- 截图 / OCR ---- */
        captureScreen: function () {
            var im = ns('images');
            if (im && im.captureScreen) { try { return im.captureScreen(); } catch (e) { kitRethrowStop(e); return null; } }
            return null;
        },
        clip: function (img, x, y, w, h) {
            var im = ns('images');
            if (im && im.clip) { try { return im.clip(img, x, y, w, h); } catch (e) { kitRethrowStop(e); return null; } }
            return null;
        },
        recycle: function (img) {
            try { if (img && img.recycle) img.recycle(); } catch (e) { kitRethrowStop(e); }
        },
        ocrDetect: function (img) {
            var o = ns('ocr');
            if (o && o.detect) { try { return o.detect(img) || []; } catch (e) { kitRethrowStop(e); return []; } }
            return [];
        },

        /* ---- 时钟（测试可注入虚拟时间，避免真等） ---- */
        now: function () {
            var n = over('now');
            if (typeof n === 'function') return n();
            return Date.now();
        },
        clock: function () {
            var c = over('clock');
            if (typeof c === 'function') return c();
            var d = new Date();
            var p = function (v) { return (v < 10 ? '0' : '') + v; };
            return p(d.getHours()) + ':' + p(d.getMinutes()) + ':' + p(d.getSeconds())
                + '.' + ('00' + d.getMilliseconds()).slice(-3);
        },

        /** 日志出口。默认 console.log；测试可注入收集器以断言日志内容。 */
        logLine: function (s) {
            var f = over('logLine');
            if (typeof f === 'function') { try { f(s); return; } catch (e) { kitRethrowStop(e); } }
            try { console.log(s); } catch (e) { kitRethrowStop(e); }
        }
    };

    /** 整体替换设备 API（Node 测试 / 其它容器用） */
    function configure(patch) {
        for (var k in patch) {
            if (Object.prototype.hasOwnProperty.call(patch, k)) OVR[k] = patch[k];
        }
        return PRIM;
    }

    /* ==================================================================
     * 二、几何与字符串工具
     * ================================================================== */

"""
