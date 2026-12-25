/* 测试手机端转换页面：docx2pdf.html（Word→打印排版）与 pdf2docx.html（PDF→docx）
 * 运行（在 computer 目录）：
 *   env -u ELECTRON_RUN_AS_NODE node_modules/.bin/electron ../phone/build/test-convert-pages.js
 */
const { app, BrowserWindow, ipcMain } = require('electron');
const http = require('http');
const fs = require('fs');
const os = require('os');
const path = require('path');

const ASSETS = path.join(__dirname, '../app/src/main/assets');
const COMPUTER = path.join(__dirname, '../../computer');
const FIXTURES = path.join(COMPUTER, 'build/fixtures');
const WORK = path.join(__dirname, '.work');
const MIME = { '.html': 'text/html; charset=utf-8', '.js': 'application/javascript; charset=utf-8', '.css': 'text/css; charset=utf-8', '.bcmap': 'application/octet-stream' };

let current = null;
const wait = (ms) => new Promise(r => setTimeout(r, ms));

function startServer() {
  const server = http.createServer((req, res) => {
    const u = new URL(req.url, 'http://x');
    if (u.pathname === '/file') {
      if (!current) { res.writeHead(404); res.end('no'); return; }
      res.writeHead(200, { 'Content-Type': 'application/octet-stream', 'Access-Control-Allow-Origin': '*' });
      res.end(fs.readFileSync(current));
      return;
    }
    let rel;
    try { rel = decodeURIComponent(u.pathname); } catch (e) { rel = u.pathname; }
    const p = path.normalize(path.join(ASSETS, rel));
    if (!p.startsWith(ASSETS) || !fs.existsSync(p) || !fs.statSync(p).isFile()) { res.writeHead(404); res.end('nf'); return; }
    res.writeHead(200, { 'Content-Type': MIME[path.extname(p).toLowerCase()] || 'application/octet-stream', 'Access-Control-Allow-Origin': '*' });
    res.end(fs.readFileSync(p));
  });
  return new Promise(resolve => server.listen(0, '127.0.0.1', () => resolve(server)));
}

let pass = 0, fail = 0;
function ok(name, cond, extra) {
  if (cond) { pass++; console.log('PASS', name); }
  else { fail++; console.log('FAIL', name, extra != null ? String(extra).slice(0, 400) : ''); }
}

async function printHtmlToPdf(html, tmpName, win) {
  const tmp = path.join(WORK, tmpName);
  fs.writeFileSync(tmp, html, 'utf8');
  const pw = new BrowserWindow({ show: false, width: 900, height: 1200, webPreferences: { sandbox: true } });
  await pw.loadFile(tmp);
  await pw.webContents.executeJavaScript('new Promise(r => setTimeout(r, 300))');
  const pdf = await pw.webContents.printToPDF({ printBackground: true, pageSize: 'A4' });
  pw.destroy();
  return pdf;
}

app.on('window-all-closed', () => {});
app.whenReady().then(async () => {
  fs.mkdirSync(WORK, { recursive: true });
  const JSZip = require(path.join(COMPUTER, 'node_modules/jszip'));
  const mammoth = require(path.join(COMPUTER, 'node_modules/mammoth'));
  const server = await startServer();
  const port = server.address().port;

  const events = [];
  ipcMain.on('conv:ready', () => events.push({ type: 'ready' }));
  ipcMain.on('conv:error', (e, msg) => events.push({ type: 'error', msg }));
  ipcMain.on('conv:docx', (e, payload) => events.push({ type: 'docx', payload }));

  const win = new BrowserWindow({
    width: 420, height: 860, show: false,
    webPreferences: { preload: path.join(__dirname, 'test-convert-preload.js'), contextIsolation: false, nodeIntegration: false, sandbox: false },
  });
  const logs = [];
  win.webContents.on('console-message', (e) => { if (e.level >= 2 && !/Electron Security Warning/.test(e.message)) logs.push(e.message.slice(0, 200)); });

  /* ---------- 1. Word → 打印排版页面 ---------- */
  try {
    current = path.join(FIXTURES, 'summary.docx');
    events.length = 0;
    await win.loadURL(`http://127.0.0.1:${port}/web/docx2pdf.html?name=${encodeURIComponent('summary.docx')}`);
    let ready = false;
    for (let i = 0; i < 80; i++) {
      await wait(100);
      ready = await win.webContents.executeJavaScript('!!window.__mojiReady');
      if (ready) break;
    }
    ok('docx2pdf 页面解析完成并触发 onReady', ready && events.some(e => e.type === 'ready'), JSON.stringify(events) + ' | ' + (await win.webContents.executeJavaScript('document.getElementById("convStatus").innerText')));
    const r = await win.webContents.executeJavaScript(`(() => {
      const d = document.getElementById('print-doc');
      const st = document.getElementById('convStatus');
      return { text: d.innerText, tables: d.querySelectorAll('table').length, h1: d.querySelectorAll('h1').length, h2: d.querySelectorAll('h2').length, ul: d.querySelectorAll('ul li').length, strong: d.querySelectorAll('strong').length, statusHidden: st.style.display === 'none', plain: window.__mojiPlainText(), model: window.__mojiDocModel() };
    })()`);
    ok('docx2pdf 渲染正文完整', ['季度总结', '工作回顾', '本季度完成了', '项目 A', '项目 B', '项目 C', '指标', '收入', '120万', '下一季度重点', 'print("hello")'].every(s => r.text.includes(s)), r.text);
    ok('docx2pdf 保留标题/列表/表格/加粗', r.h1 >= 1 && r.h2 >= 1 && r.ul === 3 && r.tables === 1 && r.strong >= 1, JSON.stringify({ h1: r.h1, h2: r.h2, ul: r.ul, tables: r.tables, strong: r.strong }));
    ok('docx2pdf 就绪后隐藏状态浮层', r.statusHidden);
    ok('docx2pdf 提供纯文本回退', r.plain.includes('季度总结') && r.plain.includes('项目 A'));
    const mb = r.model.blocks || [];
    const hb = mb.filter(x => x.t === 'h');
    const lis = mb.filter(x => x.t === 'li');
    const tbl = mb.find(x => x.t === 'table');
    ok('docx2pdf 结构化模型：标题', hb.length >= 2 && hb.some(x => x.l === 1 && x.text.includes('季度总结')) && hb.some(x => x.l === 2 && x.text.includes('工作回顾')), JSON.stringify(hb));
    ok('docx2pdf 结构化模型：段落/列表', mb.some(x => x.t === 'p' && x.text.includes('本季度完成了')) && lis.length === 3 && lis.every(x => x.o === 0) && lis.some(x => x.text.includes('项目 A')), JSON.stringify(mb.slice(0, 8)));
    ok('docx2pdf 结构化模型：表格单元格', !!tbl && tbl.rows.length === 3 && tbl.rows[0].includes('指标') && tbl.rows[1].includes('120万') && tbl.rows[2].includes('8000'), JSON.stringify(tbl));
    ok('docx2pdf 结构化模型：代码块/纯文本段落', mb.some(x => x.t === 'p' && /print\("hello"\)/.test(x.text)), JSON.stringify(mb));
    const pdf = await win.webContents.printToPDF({ printBackground: true, pageSize: 'A4', printSelectionOnly: false, pageRanges: '' });
    fs.writeFileSync(path.join(WORK, 'page-docx2pdf.pdf'), pdf);
    ok('docx2pdf 页面可打印出 PDF', pdf.length > 5000 && pdf.slice(0, 5).toString() === '%PDF-', pdf.length);
  } catch (e) { ok('docx2pdf 测试', false, e.stack || e); }

  /* ---------- 2. PDF → Word（report.pdf 单页含标题/段落/表格） ---------- */
  try {
    current = path.join(FIXTURES, 'report.pdf');
    events.length = 0;
    await win.loadURL(`http://127.0.0.1:${port}/web/pdf2docx.html?name=${encodeURIComponent('report.pdf')}`);
    let ev = null;
    for (let i = 0; i < 120; i++) {
      await wait(100);
      ev = events.find(e => e.type === 'docx' || e.type === 'error');
      if (ev) break;
    }
    ok('pdf2docx 通过桥接回传 docx', !!ev && ev.type === 'docx' && ev.payload.base64.length > 1000, JSON.stringify(events).slice(0, 300));
    if (ev && ev.type === 'docx') {
      const buf = Buffer.from(ev.payload.base64, 'base64');
      fs.writeFileSync(path.join(WORK, 'phone-report.docx'), buf);
      ok('pdf2docx 文件名取原文件名', ev.payload.name === 'report', ev.payload.name);
      const zip = await JSZip.loadAsync(buf);
      const names = Object.keys(zip.files);
      ok('生成的 docx 是合法 OOXML', ['[Content_Types].xml', '_rels/.rels', 'word/document.xml', 'word/styles.xml', 'word/_rels/document.xml.rels', 'docProps/core.xml'].every(n => names.includes(n)), names.join(','));
      const docXml = await zip.file('word/document.xml').async('string');
      const coreXml = await zip.file('docProps/core.xml').async('string');
      ok('docx 含标题层级与表格', docXml.includes('Heading1') && docXml.includes('Heading2') && docXml.includes('<w:tbl>') && docXml.includes('模块'));
      ok('docx 标题属性为原文件名', coreXml.includes('<dc:title>report</dc:title>'));
      const back = await mammoth.convertToHtml({ buffer: buf });
      ok('生成的 docx 可被 mammoth 解析', back.value.includes('<h1>') && back.value.includes('<h2>') && back.value.includes('<table>') && back.value.includes('<strong>'), back.value);
      ok('docx 正文中文完整', ['产品需求文档', '背景', '目标', '越来越多用户希望在同一个工具中完成笔记记录与文档阅读', '支持 Markdown 笔记', '一键导出 Word / PDF', '预计 12 月完成第一版'].every(s => back.value.includes(s)), back.value);
    }
  } catch (e) { ok('pdf2docx 单页测试', false, e.stack || e); }

  /* ---------- 3. PDF → Word（多页 PDF） ---------- */
  try {
    const md = ['# 多页测试文档', ''].concat(Array.from({ length: 40 }, (_, i) => `## 第 ${i + 1} 节\n\n这是第 ${i + 1} 节的正文内容，用来撑开足够多的页面以便验证多页 PDF 转 Word 时的分段与分页处理。（结束标记 ${i + 1}）\n`)).join('\n');
    const html = `<!DOCTYPE html><html><head><meta charset="utf-8"><style>body{font-family:"Microsoft YaHei",sans-serif;font-size:11pt;line-height:1.7}h1{font-size:20pt}h2{font-size:15pt}p{margin:0 0 8pt}</style></head><body>${md.replace(/^# (.+)$/gm, '<h1>$1</h1>').replace(/^## (.+)$/gm, '<h2>$1</h2>').replace(/^(?!<h)(.+)$/gm, '<p>$1</p>')}</body></html>`;
    const pdf = await printHtmlToPdf(html, 'multi.html', win);
    const multi = path.join(WORK, 'multi.pdf');
    fs.writeFileSync(multi, pdf);
    current = multi;
    events.length = 0;
    await win.loadURL(`http://127.0.0.1:${port}/web/pdf2docx.html?name=${encodeURIComponent('multi.pdf')}`);
    let ev = null;
    for (let i = 0; i < 150; i++) { await wait(100); ev = events.find(e => e.type === 'docx' || e.type === 'error'); if (ev) break; }
    ok('多页 PDF 转 docx 成功', !!ev && ev.type === 'docx', JSON.stringify(events).slice(0, 300));
    if (ev && ev.type === 'docx') {
      const buf = Buffer.from(ev.payload.base64, 'base64');
      fs.writeFileSync(path.join(WORK, 'phone-multi.docx'), buf);
      const back = await mammoth.convertToHtml({ buffer: buf });
      ok('多页 docx 首尾内容都在', back.value.includes('多页测试文档') && back.value.includes('结束标记 1') && back.value.includes('结束标记 40'));
      ok('多页 docx 含多级标题', (back.value.match(/<h[123]>/g) || []).length >= 10, (back.value.match(/<h[123]>/g) || []).length);
      const meta = await win.webContents.executeJavaScript('window.__mojiResult');
      ok('多页 PDF 解析页数 ≥ 2', meta && meta.pages >= 2, JSON.stringify(meta));
    }
  } catch (e) { ok('pdf2docx 多页测试', false, e.stack || e); }

  /* ---------- 4. 无文字（扫描型）PDF 给出明确提示 ---------- */
  try {
    const blankHtml = '<!DOCTYPE html><html><body><p style="height:700px"></p></body></html>';
    const pdf = await printHtmlToPdf(blankHtml, 'blank.html', win);
    const blank = path.join(WORK, 'blank.pdf');
    fs.writeFileSync(blank, pdf);
    current = blank;
    events.length = 0;
    await win.loadURL(`http://127.0.0.1:${port}/web/pdf2docx.html?name=${encodeURIComponent('blank.pdf')}`);
    let ev = null;
    for (let i = 0; i < 80; i++) { await wait(100); ev = events.find(e => e.type === 'error' || e.type === 'docx'); if (ev) break; }
    ok('无文字 PDF 触发错误桥接', !!ev && ev.type === 'error' && /未能从 PDF 中提取到文字/.test(ev.msg), JSON.stringify(events).slice(0, 300));
    const shown = await win.webContents.executeJavaScript('document.getElementById("convTitle").innerText + " | " + document.getElementById("convText").innerText');
    ok('无文字 PDF 页面显示失败原因', /转换失败/.test(shown) && /未能从 PDF 中提取到文字/.test(shown), shown);
  } catch (e) { ok('pdf2docx 空白 PDF 测试', false, e.stack || e); }

  ok('页面无脚本错误', logs.length === 0, logs.join(' || '));

  console.log(`\n${pass + fail} 项测试：PASS ${pass} / FAIL ${fail}`);
  console.log('输出目录: ' + WORK);
  app.exit(fail ? 1 : 0);
}).catch(e => { console.error(e); app.exit(1); });
