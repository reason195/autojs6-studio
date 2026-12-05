/* legacy-web 回归测试：本轮修复的行为必须可重复验证。
 *
 * 覆盖：
 *   1. 模块名规范化冲突检测（codegen + diagnose）
 *   2. 项目结构校验与损坏 localStorage 备份
 *   3. 录制「启动未返回时点停止」的补发 stop 与旧 executionId 清理
 *
 * 运行：node legacy-web/tests/legacy-regression.mjs（只用 Node 内置模块）
 */
import fs from 'node:fs';
import vm from 'node:vm';

const read = f => fs.readFileSync(new URL('../js/' + f, import.meta.url), 'utf8');

let fail = 0;
function eq(name, got, want) {
  const ok = JSON.stringify(got) === JSON.stringify(want);
  if (!ok) {
    fail++;
    console.log('FAIL', name, '\n  got :', JSON.stringify(got), '\n  want:', JSON.stringify(want));
  } else {
    console.log('PASS', name);
  }
}
function ok(name, cond) { eq(name, !!cond, true); }
function throws(name, fn, re) {
  try {
    fn();
    fail++;
    console.log('FAIL', name, '(expected throw, got none)');
  } catch (e) {
    const good = !re || re.test(String(e.message));
    if (!good) fail++;
    console.log(good ? 'PASS' : 'FAIL', name, good ? '' : '→ ' + e.message);
  }
}

/* ---------- 主上下文：catalog / store / codegen / diagnose ---------- */
const A6 = {};
const storage = new Map();
const ctx = vm.createContext({
  A6, console, JSON, Date, Math, String, Number, Object, Array, Error, RegExp,
  localStorage: {
    getItem: k => (storage.has(k) ? storage.get(k) : null),
    setItem: (k, v) => storage.set(k, String(v)),
    removeItem: k => storage.delete(k)
  },
  document: { getElementById: () => null, querySelector: () => null, addEventListener() { }, readyState: 'complete' }
});
ctx.window = ctx;
for (const f of ['catalog.js', 'store.js', 'codegen.js', 'diagnose.js']) {
  vm.runInContext(read(f), ctx, { filename: f });
}

const S = A6.store;
const G = A6.gen;

/* ---------- 1. 模块名规范化冲突 ---------- */
eq('冲突：不同原始名的相同规范化结果', G.detectModuleNameCollision([{ name: 'Foo-Bar' }, { name: 'Foo Bar' }]), ['Foo-Bar', 'Foo Bar']);
eq('冲突：完全同名', G.detectModuleNameCollision([{ name: 'Same' }, { name: 'Same' }]), ['Same', 'Same']);
eq('冲突：都为空名', G.detectModuleNameCollision([{ name: null }, { name: '' }]), ['', '']);
eq('无冲突返回 null', G.detectModuleNameCollision([{ name: 'A' }, { name: 'B' }]), null);

const collisionProject = {
  name: 'p',
  root: { children: { body: [] } },
  modules: [
    { id: 'm1', name: 'X-Y', args: '', children: { body: [] } },
    { id: 'm2', name: 'X Y', args: '', children: { body: [] } }
  ]
};
throws('codegen 冲突时阻止生成', () => G.code(collisionProject), /模块名冲突/);

const diagIssues = A6.diag.scan(collisionProject);
ok('diagnose 报告模块名冲突', diagIssues.some(i => i.level === 'error' && /模块名规范化后冲突/.test(i.title)));

/* ---------- 2. 项目结构校验 ---------- */
const valid = p => { try { S.validateProject(p); return true; } catch (e) { return false; } };
ok('合法最小项目通过', valid({ root: { children: { body: [] } } }));
ok('非对象被拒绝', !valid([]));
ok('缺 root 被拒绝', !valid({}));
ok('root.children.body 非数组被拒绝', !valid({ root: { children: { body: {} } } }));
ok('modules 非数组被拒绝', !valid({ root: { children: { body: [] } }, modules: {} }));
ok('模块缺 children.body 被拒绝', !valid({ root: { children: { body: [] } }, modules: [{ name: 'm' }] }));
ok('积木 children 非对象被拒绝', !valid({ root: { children: { body: [{ children: { body: 'x' } }] } } }));

let deep = { type: 'comment', children: {} };
const deepRoot = deep;
for (let i = 0; i < 201; i++) {
  const n = { type: 'comment', children: {} };
  deep.children.body = [n];
  deep = n;
}
ok('嵌套超过 200 层被拒绝', !valid({ root: { children: { body: [deepRoot] } } }));

const normalized = S.validateProject({ root: { children: { body: [] } } });
eq('缺省 modules/tests 补为空数组', [normalized.modules, normalized.tests], [[], []]);

const KEY = 'a6studio.project.v1';
storage.set(KEY, JSON.stringify({ name: '恢复项目', root: { children: { body: [] } } }));
S.load();
eq('localStorage 合法项目被恢复', S.state.project.name, '恢复项目');
eq('恢复后 modules 为空数组', S.state.project.modules, []);

storage.set(KEY, '{broken json');
S.load();
eq('损坏 JSON 回退示例项目', S.state.project.name, '京东领券中心 · 实战示例');
eq('损坏原文备份到 .broken', storage.get(KEY + '.broken'), '{broken json');

/* ---------- 3. 录制启动/停止竞态 ---------- */
function recorderHarness() {
  const RA6 = {
    store: S,
    ui: { toast() { }, commit() { } },
    bridge: null
  };
  const els = new Map();
  const el = () => ({
    textContent: '', disabled: false, innerHTML: '',
    classList: { add() { }, remove() { }, contains() { return false; } },
    appendChild() { }, onclick: null
  });
  const c = vm.createContext({
    A6: RA6, console, JSON, Date, Math, String, Number, Object, Array, Error, RegExp, Promise, setTimeout, clearTimeout,
    document: {
      readyState: 'complete',
      getElementById: id => { if (!els.has(id)) els.set(id, el()); return els.get(id); },
      querySelector: () => null,
      addEventListener() { },
      createElement: () => el(),
      body: { appendChild() { } }
    }
  });
  c.window = c;
  vm.runInContext(read('recorder.js'), c, { filename: 'recorder.js' });
  return RA6;
}

async function recorderRace() {
  const R = recorderHarness();
  let resolveRun;
  const stops = [];
  R.bridge = {
    scriptRun: () => new Promise(res => { resolveRun = res; }),
    scriptStop: id => { stops.push(id); return Promise.resolve({}); }
  };

  const p = R.recorder.start();
  await Promise.resolve();
  await R.recorder.stop();
  eq('启动期间 stop 不发送 stop', stops, []);
  eq('启动期间 stop 标记已置位', R.recorder.state().stopRequestedDuringStart, true);

  resolveRun({ executionId: 'exec-new' });
  await p;
  eq('启动返回后补发 stop 到新 executionId', stops, ['exec-new']);
  eq('补发 stop 后 running=false', R.recorder.state().running, false);
}

async function recorderStaleExecutionId() {
  const R = recorderHarness();
  const resolvers = [];
  const stops = [];
  R.bridge = {
    scriptRun: () => new Promise(res => { resolvers.push(res); }),
    scriptStop: id => { stops.push(id); return Promise.resolve({}); }
  };

  const p1 = R.recorder.start();
  resolvers[0]({ executionId: 'exec-old' });
  await p1;
  await R.recorder.stop();
  eq('第一次录制正常停止', stops, ['exec-old']);

  const p2 = R.recorder.start();
  await R.recorder.stop(); // 启动尚未返回
  eq('第二次启动期间不误停旧 executionId', stops, ['exec-old']);

  resolvers[1]({ executionId: 'exec-new2' });
  await p2;
  eq('第二次启动返回后只停新 executionId', stops, ['exec-old', 'exec-new2']);
}

await recorderRace();
await recorderStaleExecutionId();

console.log(fail ? '\n' + fail + ' 项失败' : '\n全部通过');
process.exit(fail ? 1 : 0);
