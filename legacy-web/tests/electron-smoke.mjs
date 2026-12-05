/* Electron 打包启动冒烟测试（不需要安装 Electron）。
 *
 * 覆盖之前真实踩过的打包 bug：package.json 的 main 在 electron/ 下，页面在上一级；
 * 早期写成 __dirname/index.html，开发时能跑、打包后白屏。这里用 vm + 假的 electron
 * 模块执行 electron/main.js，拿到真实传给 loadFile 的路径并校验文件存在。
 *
 * 另外校验 index.html 引用的本地 js/css 都存在、electron 打包依赖已声明。
 *
 * 运行：node legacy-web/tests/electron-smoke.mjs（只用 Node 内置模块）
 */
import fs from 'node:fs';
import path from 'node:path';
import vm from 'node:vm';
import { fileURLToPath } from 'node:url';

const here = path.dirname(fileURLToPath(import.meta.url));
const root = path.resolve(here, '..'); // legacy-web/

let fail = 0;
function ok(name, cond, detail) {
  if (cond) {
    console.log('PASS', name);
  } else {
    fail++;
    console.log('FAIL', name, detail ? '→ ' + detail : '');
  }
}
function eq(name, got, want) {
  ok(name, JSON.stringify(got) === JSON.stringify(want), `got ${JSON.stringify(got)} want ${JSON.stringify(want)}`);
}

const pkgPath = path.join(root, 'package.json');
const pkg = JSON.parse(fs.readFileSync(pkgPath, 'utf8'));

/* ---------- 1. package.json 入口 ---------- */
ok('package.json 声明了 main', typeof pkg.main === 'string' && pkg.main.length > 0);
const mainFile = path.resolve(root, pkg.main);
ok('main 指向的文件存在', fs.existsSync(mainFile), mainFile);

ok('声明了 electron devDependency', !!pkg.devDependencies?.electron, String(pkg.devDependencies?.electron));
ok('声明了 electron-packager devDependency', !!pkg.devDependencies?.['electron-packager'], String(pkg.devDependencies?.['electron-packager']));
ok('start 脚本以 electron . 运行', pkg.scripts?.start === 'electron .', pkg.scripts?.start);
ok('pack 脚本从当前目录打包', /electron-packager\s+\.\s/.test(pkg.scripts?.['pack:win'] || ''), pkg.scripts?.['pack:win']);

/* ---------- 2. 在 vm 里执行 main.js，捕获 loadFile ---------- */
const windows = [];
const external = [];
class FakeBrowserWindow {
  constructor(options) {
    this.options = options;
    this.loadedFile = null;
    this.windowOpenHandler = null;
    this.webContents = {
      setWindowOpenHandler: handler => { this.windowOpenHandler = handler; }
    };
    windows.push(this);
  }
  loadFile(file) { this.loadedFile = file; }
  static getAllWindows() { return windows; }
}

const electronStub = {
  app: {
    whenReady: () => Promise.resolve(),
    on() { },
    quit() { }
  },
  BrowserWindow: FakeBrowserWindow,
  shell: { openExternal: url => external.push(url) }
};

const sandbox = {
  require: id => {
    if (id === 'electron') return electronStub;
    if (id === 'path') return path;
    throw new Error('unexpected require: ' + id);
  },
  __dirname: path.dirname(mainFile),
  console,
  process: { platform: 'win32' },
  Promise
};
vm.runInNewContext(fs.readFileSync(mainFile, 'utf8'), sandbox, { filename: mainFile });

// app.whenReady().then(createWindow) 是微任务，等一轮即可。
await Promise.resolve();
await Promise.resolve();

ok('创建了一个主窗口', windows.length === 1, `created ${windows.length}`);
const win = windows[0];
ok('窗口调用了 loadFile', !!win?.loadedFile, String(win?.loadedFile));
const expectedPage = path.join(root, 'index.html');
eq('loadFile 指向 legacy-web/index.html', win?.loadedFile, expectedPage);
ok('loadFile 的文件真实存在', !!win?.loadedFile && fs.existsSync(win.loadedFile), String(win?.loadedFile));

/* 安全配置不能被回退：渲染进程不能直接拿 Node。 */
ok('contextIsolation 开启', win?.options?.webPreferences?.contextIsolation === true);
ok('nodeIntegration 关闭', win?.options?.webPreferences?.nodeIntegration === false);

const handler = win?.windowOpenHandler?.({ url: 'https://example.com/x' });
eq('外链交给系统浏览器', external, ['https://example.com/x']);
eq('窗口内不允许打开外链', handler, { action: 'deny' });

/* ---------- 3. index.html 引用的本地资源都存在 ---------- */
const html = fs.readFileSync(path.join(root, 'index.html'), 'utf8');
const refs = [...html.matchAll(/(?:src|href)="([^"]+)"/g)]
  .map(m => m[1])
  .filter(u => !/^(https?:|data:|#|\/\/)/i.test(u))
  .map(u => u.split('?')[0].split('#')[0]);

ok('index.html 至少引用了一个本地脚本', refs.some(r => r.endsWith('.js')), refs.join(', '));
for (const ref of [...new Set(refs)]) {
  const target = path.resolve(root, ref);
  ok(`资源存在：${ref}`, fs.existsSync(target), target);
}

console.log(fail ? `\n${fail} 项失败` : '\n全部通过');
process.exit(fail ? 1 : 0);
