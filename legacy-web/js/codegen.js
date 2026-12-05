/* AutoJs6 Studio · 代码生成
 * 支持两种输出：
 *   A6.gen.code(project)                          → 干净脚本（导出 / 真机运行）
 *   A6.gen.code(project, {markers:true})          → 每块前插一行 `//@积木id`，供编辑器做「点积木→高亮代码」
 */
(function () {
  const IND = '  ';

  function indentLines(text, level) {
    if (!text) return '';
    const pad = IND.repeat(level);
    return text.split('\n').map(l => (l ? pad + l : l)).join('\n');
  }

  function makeCtx(project, opts) {
    opts = opts || {};
    let n = 0;
    const mods = project.modules || [];
    return {
      project: project,
      markers: !!opts.markers,
      v(b, key) {
        const d = A6.catalog.byType(b.type);
        const def = d && d.params.find(p => p.key === key);
        const raw = b.params ? b.params[key] : undefined;
        return raw === undefined || raw === null || raw === '' ? (def ? def.default : '') : raw;
      },
      q(s) { return JSON.stringify(String(s == null ? '' : s)); },
      nv(prefix) { return '_' + (prefix || 'v') + (++n); },
      paramList(raw) { return paramList(raw); },
      commentSafe(s, block) { return commentSafe(s, block); },
      has(b, slot) { return ((b.children || {})[slot] || []).length > 0; },
      body(b, slot, level) {
        const lv = level === undefined || level === true ? 1 : (level === false ? 0 : Number(level));
        return indentLines(genList((b.children || {})[slot] || [], this.project, this), lv);
      },
      sel(b) {
        /* 表达式优先：填入 expr 时直接用它（括号包裹，避免与 .findOne() 结合时优先级出错） */
        const ex = b.params && b.params.expr;
        if (ex && String(ex).trim()) return '(' + String(ex).trim() + ')';
        const by = b.params.by || 'text';
        const value = b.params.value == null ? '' : b.params.value;
        if (by === 'id') return 'id(' + this.q(value) + ')';
        if (by === 'className') return 'className(' + this.q(value) + ')';
        if (by === 'textContains') return 'textContains(' + this.q(value) + ')';
        if (by === 'textMatches') return 'textMatches(' + this.q(value) + ')';
        if (by === 'descContains') return 'descContains(' + this.q(value) + ')';
        if (by === 'desc') return 'desc(' + this.q(value) + ')';
        if (by === 'idMatches') return 'idMatches(' + this.q(value) + ')';
        if (by === 'descMatches') return 'descMatches(' + this.q(value) + ')';
        if (by === 'classNameMatches') return 'classNameMatches(' + this.q(value) + ')';
        return 'text(' + this.q(value) + ')';
      },
      callModule(b) {
        const m = mods.find(x => x.id === b.params.module || x.name === b.params.module);
        if (!m) return '// 未选择模块';
        return moduleName(m) + '(' + (b.params.args || '') + ');';
      }
    };
  }

  function moduleName(m) {
    return 'mod_' + String(m.name == null ? '' : m.name).replace(/[^\w\u4e00-\u9fa5]/g, '_');
  }

  /**
   * 检查一组模块是否存在规范化后函数名冲突：
   * `Foo-Bar` 与 `Foo Bar` 都生成 `mod_Foo_Bar`，后者会静默覆盖前者。
   * 同名模块（或都为空名）同样会生成同一个函数，也必须拦截。
   * 返回第一对冲突的原始名称（[nameA, nameB]），或 null 表示无冲突。
   */
  function detectModuleNameCollision(modules) {
    const seen = {};
    for (const m of modules || []) {
      const normalized = moduleName(m);
      const original = String(m.name == null ? '' : m.name);
      if (Object.prototype.hasOwnProperty.call(seen, normalized)) {
        return [seen[normalized], original];
      }
      seen[normalized] = original;
    }
    return null;
  }

  /* 形参列表是自由文本：只保留普通的非保留字标识符。
   * 否则 `a) {} evil(); function z(b` 会原样拼进 `function name(...)`，在脚本顶层执行。
   * 与 Kotlin 版 Js.paramList 保持一致。 */
  const JS_RESERVED = new Set([
    'break', 'case', 'catch', 'class', 'const', 'continue', 'debugger', 'default', 'delete', 'do',
    'else', 'export', 'extends', 'finally', 'for', 'function', 'if', 'import', 'in', 'instanceof',
    'new', 'return', 'super', 'switch', 'this', 'throw', 'try', 'typeof', 'var', 'void', 'while',
    'with', 'yield', 'let', 'static', 'enum', 'await', 'null', 'true', 'false'
  ]);
  function paramList(raw) {
    return String(raw == null ? '' : raw).split(',')
      .map(s => s.trim())
      .filter(s => /^[A-Za-z_$][\w$]*$/.test(s) && !JS_RESERVED.has(s))
      .join(', ');
  }

  /* 写进注释的文本：任何行终止符都会让行注释的后半句变成代码；块注释里还要拆掉 `*／`，
   * 否则工程名 / 模块说明能提前结束注释。与 Kotlin 版 Js.commentSafe 一致。 */
  function commentSafe(text, block) {
    let out = String(text == null ? '' : text).replace(/\r\n|[\r\n\u2028\u2029]/g, ' ');
    if (block) out = out.split('*/').join('* /');
    return out;
  }

  /* 直接拼进代码的名字（函数名、变量名、循环变量…）必须是普通标识符，
   * 否则 `f() {} evil(); function g` 这样的函数名会在顶层执行。与 Kotlin 版 Diagnose.identifierParams 一致。 */
  const IDENT_PARAMS = {
    varSet: ['name'], varAssign: ['name'], funcDef: ['name'], funcCall: ['name'],
    forRange: ['i'], forOf: ['item'], tryCatch: ['err'],
    currentPkgVar: ['name'], clipGet: ['name'],
    shellCmd: ['var'], nodeTextVar: ['var'], existsVar: ['var'],
    findImage: ['var'], ocrText: ['var'], filesRead: ['var'],
    filesExistsVar: ['var'], storageGet: ['var'],
    httpGet: ['var'], httpPostJson: ['var'],
    timerStart: ['var'], timerLap: ['var'],
    jdTaskLoop: ['taskVar'], jdDoTask: ['taskVar']
  };
  function isIdentifier(s) { return /^[A-Za-z_$][\w$]*$/.test(s) && !JS_RESERVED.has(s); }

  function genBlock(b, project, ctx) {
    const d = A6.catalog.byType(b.type);
    if (!d || !d.gen) return '';
    const c = ctx || makeCtx(project);
    for (const key of IDENT_PARAMS[b.type] || []) {
      const raw = String(c.v(b, key) == null ? '' : c.v(b, key)).trim();
      if (raw && !isIdentifier(raw)) return '// 非法标识符已跳过: ' + commentSafe(b.type + '.' + key + ' = ' + raw);
    }
    let out = '';
    try { out = d.gen(b, c) || ''; } catch (e) { out = '// 生成失败: ' + commentSafe(b.type + ' (' + e.message + ')'); }
    return out;
  }

  function genList(list, project, ctx) {
    return (list || []).map(b => {
      const t = genBlock(b, project, ctx);
      if (!t) return '';
      return ctx && ctx.markers ? '//@' + b.id + '\n' + t : t;
    }).filter(Boolean).join('\n');
  }

  function header(p) {
    const pad = n => String(n).padStart(2, '0');
    const d = new Date();
    return [
      '/**',
      ' * ' + commentSafe(p.name || 'AutoJs6 脚本', true),
      ' * 由 AutoJs6 Studio 可视化积木生成 · ' + d.getFullYear() + '-' + pad(d.getMonth() + 1) + '-' + pad(d.getDate()) + ' ' + pad(d.getHours()) + ':' + pad(d.getMinutes()),
      ' * 目标运行时：AutoJs6 6.x（Rhino）· 语法遵循 AutoJs6 全局 API',
      ' */',
      '"auto";'
    ].join('\n');
  }

  function modulesCode(p, ctx) {
    return (p.modules || []).map(m => {
      const body = genList(m.children.body, p, ctx);
      return '/** 模块：' + commentSafe(m.desc || m.name, true) + ' */\nfunction ' + moduleName(m) + '(' + paramList(m.args) + ') {\n'
        + indentLines(body || '// 空模块', 1) + '\n}';
    }).join('\n\n');
  }

  A6.gen = {
    code(project, opts) {
      const p = project || A6.store.state.project;
      // 规范化后函数名碰撞检查：先于代码生成，避免静默覆盖
      const collision = detectModuleNameCollision(p.modules);
      if (collision) {
        throw new Error('模块名冲突：「' + collision[0] + '」与「' + collision[1] + '」规范化后生成相同函数名，请修改其中一个再生成代码');
      }
      const ctx = makeCtx(p, opts || {});
      const parts = [header(p)];
      const mc = modulesCode(p, ctx);
      if (mc) parts.push(mc);
      const main = genList(p.root.children.body, p, ctx);
      parts.push(main || '// 主程序为空：从左侧拖入积木开始');
      return parts.join('\n\n') + '\n';
    },
    block(b, project) { return genBlock(b, project || A6.store.state.project); },
    moduleName,
    detectModuleNameCollision
  };
})();