/* 测试：__mojiExtractMarkdown / __mojiSpreadsheetMarkdown（不依赖已渲染 DOM） */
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
    if (!current) { res.writeHead(404); res.end('no'); return; }
    res.writeHead(200, { 'Content-Type': u.pathname === '/text' ? 'text/plain; charset=utf-8' : 'application/octet-stream', 'Access-Control-Allow-Origin': '*' });
    res.end(fs.readFileSync(current));
    return;
  }
  const p = path.join(ASSETS, decodeURIComponent(u.pathname));
  if (!fs.existsSync(p)) { res.writeHead(404); res.end('nf'); return; }
  res.writeHead(200, { 'Content-Type': MIME[path.extname(p)] || 'application/octet-stream' });
  res.end(fs.readFileSync(p));
});
const wait = (ms) => new Promise(r => setTimeout(r, ms));

app.whenReady().then(async () => {
  await new Promise(r => server.listen(0, '127.0.0.1', r));
  const port = server.address().port;
  const win = new BrowserWindow({ width: 420, height: 860, show: false });
  await win.loadURL('about:blank');
  let failed = 0;

  const cases = [
    { name: 'docx', kind: 'docx', ext: 'docx', file: path.join(FIXTURES, 'summary.docx'), expect: ['季度总结', '工作回顾', '项目 A', '| --- |'], api: '__mojiExtractMarkdown' },
    { name: 'xlsx', kind: 'sheet', ext: 'xlsx', file: path.join(FIXTURES, 'sales.xlsx'), expect: ['## 销售明细', '张三', '## 汇总', '| 姓名 |'], api: '__mojiSpreadsheetMarkdown' },
    { name: 'csv', kind: 'text', ext: 'csv', file: path.join(FIXTURES, 'contacts.csv'), expect: ['姓名', '部门'], api: '__mojiExtractMarkdown' },
    { name: 'pptx', kind: 'pptx', ext: 'pptx', file: path.join(FIXTURES, 'deck.pptx'), expect: ['2026 年度产品规划', 'SLIDE 1', '核心目标'], api: '__mojiExtractMarkdown' },
    { name: 'epub', kind: 'epub', ext: 'epub', file: path.join(FIXTURES, 'ocean.epub'), expect: ['第一章', '一八六六年'], api: '__mojiExtractMarkdown' },
    { name: 'md', kind: 'md', ext: 'md', text: '# 笔记标题\n\n- 一\n- 二\n', expect: ['# 笔记标题', '- 一'], api: '__mojiExtractMarkdown' },
    { name: 'js', kind: 'text', ext: 'js', file: path.join(FIXTURES, 'demo.js'), expect: ['const greeting'], api: '__mojiExtractMarkdown' },
    { name: 'html', kind: 'text', ext: 'html', file: path.join(FIXTURES, 'page.html'), expect: null, api: '__mojiExtractMarkdown' }
  ];
  for (const c of cases) {
    let f = c.file;
    if (c.text != null) {
      f = path.join(__dirname, '.work', 'ex_' + c.name + '.' + c.ext);
      fs.mkdirSync(path.dirname(f), { recursive: true });
      fs.writeFileSync(f, c.text);
    }
    current = f;
    await win.loadURL(`http://127.0.0.1:${port}/web/viewer.html?kind=${encodeURIComponent(c.kind)}&ext=${encodeURIComponent(c.ext)}&name=${encodeURIComponent(path.basename(f))}`);
    await wait(500);
    const res = await win.webContents.executeJavaScript(`(function(){ try { var p = window.${c.api}(); if (!p || !p.then) return 'not-promise'; return p.then(function(m){return m;}).catch(function(e){return 'ERR:'+e.message;}); } catch(e){ return 'SYNCERR:'+e.message; } })()`);
    if (c.expect === null) {
      const ok = res === null || res === '';
      if (!ok) failed++;
      console.log(`[${ok ? 'PASS' : 'FAIL'}] ${c.name.padEnd(6)} 应为 null/空 -> ${JSON.stringify(res)}`);
      continue;
    }
    const md = res == null ? '' : String(res);
    const missing = c.expect.filter(k => md.indexOf(k) < 0);
    const ok = missing.length === 0;
    if (!ok) failed++;
    console.log(`[${ok ? 'PASS' : 'FAIL'}] ${c.name.padEnd(6)} len=${md.length} missing=${JSON.stringify(missing)}`);
    if (c.name === 'xlsx' || c.name === 'pptx') console.log(md.split('\n').slice(0, 12).map(l => '   | ' + l).join('\n'));
  }
  console.log(failed === 0 ? '\nALL PASS' : `\n${failed} FAILED`);
  app.exit(failed === 0 ? 0 : 1);
}).catch(e => { console.error(e); app.exit(1); });
