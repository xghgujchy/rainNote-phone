/*
 * 手机端 Web 渲染层自动化测试（用 Electron 作 Chromium 内核模拟 WebView）
 * 用法: electron test-web-viewer.js
 */
const { app, BrowserWindow } = require('electron');
const http = require('http');
const fs = require('fs');
const path = require('path');

const ASSETS = path.join(__dirname, '../app/src/main/assets');
const FIXTURES = 'D:/8153/createlearn/computer/build/fixtures';

const MIME = { '.html': 'text/html; charset=utf-8', '.js': 'application/javascript; charset=utf-8', '.css': 'text/css; charset=utf-8' };

let current = null;
const server = http.createServer((req, res) => {
  const u = new URL(req.url, 'http://x');
  if (u.pathname === '/file' || u.pathname === '/text') {
    if (!current) { res.writeHead(404); res.end('no file'); return; }
    const data = fs.readFileSync(current.path);
    res.writeHead(200, { 'Content-Type': u.pathname === '/text' ? 'text/plain; charset=utf-8' : 'application/octet-stream', 'Access-Control-Allow-Origin': '*' });
    res.end(data);
    return;
  }
  let p = path.join(ASSETS, decodeURIComponent(u.pathname));
  if (!fs.existsSync(p)) { res.writeHead(404); res.end('nf'); return; }
  res.writeHead(200, { 'Content-Type': MIME[path.extname(p)] || 'application/octet-stream' });
  res.end(fs.readFileSync(p));
});

const wait = (ms) => new Promise(r => setTimeout(r, ms));

app.whenReady().then(async () => {
  await new Promise(r => server.listen(0, '127.0.0.1', r));
  const port = server.address().port;
  const win = new BrowserWindow({ width: 420, height: 860, show: false, webPreferences: { offscreen: false } });
  await win.loadURL('about:blank');

  const cases = [
    { name: 'markdown', kind: 'md', ext: 'md', file: path.join(FIXTURES, '..', '..', 'src', 'renderer', 'vendor', 'bundle', 'markdown.js'), text: '# 手机端测试\n\n**加粗** *斜体* `inline`\n\n- [x] 已完成\n- [ ] 待办\n\n| 名称 | 数量 |\n| --- | --- |\n| 苹果 | 3 |\n\n```js\nfunction hi(){ return 1; }\n```\n\n> 引用一段话\n' },
    { name: 'docx', kind: 'docx', ext: 'docx', file: path.join(FIXTURES, 'summary.docx') },
    { name: 'xlsx', kind: 'sheet', ext: 'xlsx', file: path.join(FIXTURES, 'sales.xlsx') },
    { name: 'pptx', kind: 'pptx', ext: 'pptx', file: path.join(FIXTURES, 'deck.pptx') },
    { name: 'epub', kind: 'epub', ext: 'epub', file: path.join(FIXTURES, 'ocean.epub') },
    { name: 'js', kind: 'text', ext: 'js', file: path.join(FIXTURES, 'demo.js') },
    { name: 'svg', kind: 'text', ext: 'svg', file: path.join(FIXTURES, 'logo.svg') },
    { name: 'html', kind: 'text', ext: 'html', file: path.join(FIXTURES, 'page.html') }
  ];

  let failed = 0;
  for (const c of cases) {
    // 用内存文件对象
    if (c.text != null) {
      const tmp = path.join(__dirname, '.work', 'case_' + c.name + '.' + c.ext);
      fs.mkdirSync(path.dirname(tmp), { recursive: true });
      fs.writeFileSync(tmp, c.text);
      current = { path: tmp };
    } else {
      current = { path: c.file };
    }
    const errs = [];
    win.webContents.on('console-message', (e, level, msg) => { if (level >= 2) errs.push(msg); });
    const url = `http://127.0.0.1:${port}/web/viewer.html?kind=${encodeURIComponent(c.kind)}&ext=${encodeURIComponent(c.ext)}&name=${encodeURIComponent(path.basename(current.path))}`;
    await win.loadURL(url);
    await wait(900);
    const info = await win.webContents.executeJavaScript(`(function(){
      var d=document.getElementById('doc');
      return { text: (d.innerText||'').replace(/\\s+/g,' ').slice(0,180), len: d.innerHTML.length,
               tables: d.querySelectorAll('table').length, h: d.querySelectorAll('h1,h2,h3').length,
               pre: d.querySelectorAll('pre').length, slides: d.querySelectorAll('.slide-card').length,
               tabs: d.querySelectorAll('.sheet-tab').length, imgs: d.querySelectorAll('img').length,
               err: !!d.querySelector('.notice b') && !d.querySelector('pre, table, .md-body, .docx-art, .slide-card, .sheet-tabs, .toc, svg, iframe') };
    })()`);
    const ok = info.len > 0 && !info.err;
    if (!ok) failed++;
    console.log(`[${ok ? 'PASS' : 'FAIL'}] ${c.name.padEnd(9)} len=${info.len} text="${info.text}" tables=${info.tables} h=${info.h} pre=${info.pre} slides=${info.slides} tabs=${info.tabs} imgs=${info.imgs} err=${info.err}`);
    if (errs.length) console.log('   console errors:', errs.slice(0, 3));
  }
  console.log(failed === 0 ? '\nALL PASS' : `\n${failed} FAILED`);
  app.exit(failed === 0 ? 0 : 1);
}).catch(e => { console.error(e); app.exit(1); });
