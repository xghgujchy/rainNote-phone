/*
 * 手机端 Web 渲染层功能测试：转为笔记(Markdown 提取) + 编辑页实时预览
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

  // ---- 1. 编辑页实时预览 ----
  await win.loadURL(`http://127.0.0.1:${port}/web/preview.html`);
  await wait(400);
  const previewRes = await win.webContents.executeJavaScript(`(function(){
    window.MojiPreview.set('# 标题\\n\\n- [x] 完成\\n- [ ] 待办\\n\\n**粗体** 与 \`code\`\\n\\n\`\`\`js\\nconst a = 1;\\n\`\`\`\\n\\n| A | B |\\n|---|---|\\n| 1 | 2 |');
    var el = document.getElementById('preview');
    return { h1: el.querySelectorAll('h1').length, task: el.querySelectorAll('.task-box').length,
             taskChecked: el.querySelectorAll('.task-box.checked').length, pre: el.querySelectorAll('pre').length,
             table: el.querySelectorAll('table').length, hl: el.querySelectorAll('.hljs-keyword, .hljs-string, .hljs-number').length,
             strong: el.querySelectorAll('strong').length, code: el.querySelectorAll('code').length };
  })()`);
  const pOk = previewRes.h1 === 1 && previewRes.task === 2 && previewRes.taskChecked === 1 && previewRes.pre === 1 && previewRes.table === 1 && previewRes.strong === 1;
  if (!pOk) failed++;
  console.log(`[${pOk ? 'PASS' : 'FAIL'}] 编辑页实时预览`, JSON.stringify(previewRes));

  // ---- 2. 转为笔记（各类型提取 Markdown） ----
  const cases = [
    { name: 'docx->md', kind: 'docx', ext: 'docx', file: path.join(FIXTURES, 'summary.docx'), expect: ['季度总结', '工作回顾', '项目 A'] },
    { name: 'xlsx->md', kind: 'sheet', ext: 'xlsx', file: path.join(FIXTURES, 'sales.xlsx'), expect: ['销售明细', '张三', '汇总'] },
    { name: 'pptx->md', kind: 'pptx', ext: 'pptx', file: path.join(FIXTURES, 'deck.pptx'), expect: ['2026 年度产品规划', '核心目标'] },
    { name: 'epub->md', kind: 'epub', ext: 'epub', file: path.join(FIXTURES, 'ocean.epub'), expect: ['第一章', '一八六六年'] },
    { name: 'md->md', kind: 'md', ext: 'md', text: '# 我的笔记\n\n- 一\n- 二\n\n**重点**', expect: ['我的心笔记'.slice(0, 0) + '我的笔记', '重点'] },
    { name: 'js->md', kind: 'text', ext: 'js', file: path.join(FIXTURES, 'demo.js'), expect: ['const greeting'] }
  ];
  for (const c of cases) {
    if (c.text != null) {
      const tmp = path.join(__dirname, '.work', 'feat_' + c.name.replace(/[^a-z]/g, '') + '.' + c.ext);
      fs.mkdirSync(path.dirname(tmp), { recursive: true });
      fs.writeFileSync(tmp, c.text);
      current = tmp;
    } else current = c.file;
    await win.loadURL(`http://127.0.0.1:${port}/web/viewer.html?kind=${encodeURIComponent(c.kind)}&ext=${encodeURIComponent(c.ext)}&name=${encodeURIComponent(path.basename(current))}`);
    await wait(800);
    const md = await win.webContents.executeJavaScript(`(function(){ try { return window.__mojiToMarkdown(); } catch(e){ return 'ERR:' + e.message; } })()`);
    const missing = c.expect.filter(k => md.indexOf(k) < 0);
    const ok = missing.length === 0 && md.length > 20;
    if (!ok) failed++;
    console.log(`[${ok ? 'PASS' : 'FAIL'}] ${c.name.padEnd(9)} mdLen=${md.length} missing=${JSON.stringify(missing)}`);
    if (!ok || c.name === 'docx->md') console.log('   ---- md 预览 ----\n' + md.split('\n').slice(0, 14).map(l => '   | ' + l).join('\n'));
  }
  console.log(failed === 0 ? '\nALL PASS' : `\n${failed} FAILED`);
  app.exit(failed === 0 ? 0 : 1);
}).catch(e => { console.error(e); app.exit(1); });
