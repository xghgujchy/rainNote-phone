/*
 * 手机端富文本 Web 编辑页测试（Electron 无头加载 assets/web/rich.html，模拟 mojiRich 桥）
 * 运行：env -u ELECTRON_RUN_AS_NODE node_modules/.bin/electron build/test-rich.js
 * （在 computer 目录下运行，复用其 electron 依赖）
 */
const { app, BrowserWindow } = require('electron');
const http = require('http');
const fs = require('fs');
const path = require('path');

const ASSETS = path.join(__dirname, '../app/src/main/assets');
// 测试用本地图片目录（对应手机 files/images/）
const IMG_DIR = path.join(__dirname, '.work', 'phone-images');
const MIME = { '.html': 'text/html; charset=utf-8', '.js': 'application/javascript; charset=utf-8', '.css': 'text/css; charset=utf-8' };
if (!fs.existsSync(IMG_DIR)) { fs.mkdirSync(IMG_DIR, { recursive: true }); }

const server = http.createServer((req, res) => {
  const u = new URL(req.url, 'http://x');
  if (u.pathname.startsWith('/img/')) {
    const f = path.join(IMG_DIR, decodeURIComponent(u.pathname.slice(5)));
    if (!fs.existsSync(f)) { res.writeHead(404); res.end('nf'); return; }
    res.writeHead(200, { 'Content-Type': 'image/png' });
    res.end(fs.readFileSync(f));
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
  const win = new BrowserWindow({
    width: 420, height: 860, show: false,
    webPreferences: { preload: path.join(__dirname, 'test-rich-preload.js'), contextIsolation: false, nodeIntegration: false }
  });
  let failed = 0;
  const check = (name, ok, extra) => { if (!ok) failed++; console.log(`[${ok ? 'PASS' : 'FAIL'}] ${name}${extra ? ' ' + JSON.stringify(extra) : ''}`); };

  // ---- 1. 页面加载 + 初始内容 + 桥接就绪 ----
  await win.loadURL(`http://127.0.0.1:${port}/web/rich.html`);
  await wait(500);
  const init = await win.webContents.executeJavaScript(`(function(){
    return { h1: document.querySelector('#rich h1') && document.querySelector('#rich h1').textContent,
             b: document.querySelector('#rich b') && document.querySelector('#rich b').textContent,
             ready: window.__calls.some(c => c[0]==='ready'),
             empty: document.getElementById('rich').classList.contains('empty'),
             stat: document.getElementById('stat').textContent,
             toolCount: document.querySelectorAll('#toolbar button').length };
  })()`);
  check('页面加载与初始 HTML 渲染', init.h1 === '周报' && init.b === '富文本' && init.ready && init.toolCount >= 20, init);

  // ---- 2. 选中文字后工具栏加粗 ----
  await win.webContents.executeJavaScript(`(function(){
    var p = document.querySelector('#rich p');
    var r = document.createRange();
    r.setStart(p.firstChild, 0); r.setEnd(p.firstChild, 4); // "本周完成"
    var s = window.getSelection(); s.removeAllRanges(); s.addRange(r);
    document.getElementById('rich').focus();
    // 重新设置一次选区（focus 可能重置）
    s.removeAllRanges(); s.addRange(r);
    document.querySelector('#toolbar [data-act="bold"]').click();
  })()`);
  await wait(200);
  const boldRes = await win.webContents.executeJavaScript(`(function(){
    var c = window.__calls.filter(x => x[0]==='changed');
    var html = document.getElementById('rich').innerHTML;
    var bolded = /<(b|strong)[^>]*>本周完成<\\/(b|strong)>/.test(html) ||
      /font-weight:\\s*(bold|700)[^>]*>本周完成</.test(html);
    return { changed: c.length, lastHtml: c.length ? c[c.length-1][1] : '', html: html, words: c.length ? c[c.length-1][2] : 0,
             bolded: bolded };
  })()`);
  check('工具栏加粗选中文字并触发 onChanged', boldRes.changed > 0 && boldRes.bolded && boldRes.words > 0, boldRes);

  // ---- 3. H2 切换 + 清除格式 ----
  await win.webContents.executeJavaScript(`(function(){
    var p = document.querySelector('#rich p');
    var r = document.createRange(); r.selectNodeContents(p);
    var s = window.getSelection(); s.removeAllRanges(); s.addRange(r);
    document.querySelector('#toolbar [data-act="h2"]').click();
  })()`);
  await wait(150);
  const h2 = await win.webContents.executeJavaScript(`document.querySelectorAll('#rich h2').length`);
  check('工具栏切换为 H2', h2 >= 1, { h2 });

  // ---- 4. 插入图片（原生回调 insertImage） ----
  // 先用 canvas 生成一张真实 PNG 存到测试图片目录
  const pngBase64 = await win.webContents.executeJavaScript(`(function(){
    var c = document.createElement('canvas'); c.width = 64; c.height = 48;
    var g = c.getContext('2d'); g.fillStyle = '#2563EB'; g.fillRect(0,0,64,48); g.fillStyle='#fff'; g.fillRect(8,8,30,20);
    return c.toDataURL('image/png').split(',')[1];
  })()`);
  fs.writeFileSync(path.join(IMG_DIR, 'img_test.png'), Buffer.from(pngBase64, 'base64'));
  await win.webContents.executeJavaScript(`window.MojiRichEditor.insertImage('/img/img_test.png')`);
  await wait(500);
  const imgRes = await win.webContents.executeJavaScript(`(function(){
    var img = document.querySelector('#rich img');
    return { exists: !!img, src: img ? img.getAttribute('src') : '', w: img ? img.naturalWidth : 0, h: img ? img.naturalHeight : 0 };
  })()`);
  check('插入本地图片并加载显示', imgRes.exists && imgRes.src === '/img/img_test.png' && imgRes.w === 64 && imgRes.h === 48, imgRes);

  // ---- 5. 点「图片」工具栏触发 pickImage 桥 ----
  await win.webContents.executeJavaScript(`document.querySelector('#toolbar [data-act="image"]').click()`);
  await wait(150);
  const pick = await win.webContents.executeJavaScript(`window.__calls.some(c => c[0]==='pick')`);
  check('点图片按钮触发原生选图', pick, {});

  // ---- 6. 预览模式：contenteditable=false + onPreview 通知 ----
  await win.webContents.executeJavaScript(`document.querySelector('#toolbar [data-act="preview"]').click()`);
  await wait(200);
  const prev = await win.webContents.executeJavaScript(`(function(){
    return { ce: document.getElementById('rich').getAttribute('contenteditable'),
             cls: document.body.classList.contains('previewing'),
             bar: !document.getElementById('previewBar').hidden,
             ev: window.__calls.filter(c => c[0]==='preview').map(c => c[1]) };
  })()`);
  check('预览模式可切换且通知原生', prev.ce === 'false' && prev.cls && prev.bar && prev.ev.indexOf(true) >= 0, prev);

  // 预览模式下编辑区输入无效（contenteditable=false）
  const prevHtmlBefore = await win.webContents.executeJavaScript(`document.getElementById('rich').innerHTML`);
  await win.webContents.executeJavaScript(`(function(){ try { document.execCommand('insertText', false, '不应插入'); } catch(e){} })()`);
  await wait(100);
  const prevHtmlAfter = await win.webContents.executeJavaScript(`document.getElementById('rich').innerHTML`);
  check('预览模式下不可编辑', prevHtmlBefore === prevHtmlAfter, {});

  // 退出预览
  await win.webContents.executeJavaScript(`document.getElementById('btnExitPreview').click()`);
  await wait(200);
  const ceBack = await win.webContents.executeJavaScript(`document.getElementById('rich').getAttribute('contenteditable')`);
  check('退出预览恢复可编辑', ceBack === 'true', { ceBack });

  // ---- 7. 保存：回传 html 给桥 ----
  await win.webContents.executeJavaScript(`document.querySelector('#toolbar [data-act="save"]').click()`);
  await wait(200);
  const saveRes = await win.webContents.executeJavaScript(`(function(){
    var s = window.__calls.filter(c => c[0]==='save');
    return { called: s.length, html: s.length ? s[0][1] : '' };
  })()`);
  check('保存回传 HTML', saveRes.called === 1 && saveRes.html.indexOf('周报') >= 0 && saveRes.html.indexOf('/img/img_test.png') >= 0, { called: saveRes.called });

  // ---- 8. 预览页支持富文本 HTML（MojiPreview.set(text,'html')） ----
  await win.loadURL(`http://127.0.0.1:${port}/web/preview.html`);
  await wait(400);
  const pv = await win.webContents.executeJavaScript(`(function(){
    window.MojiPreview.set('<h1>富文本预览</h1><p>带 <b>粗体</b> 与 <span style="color:#DC2626">红色</span></p><img src="/img/img_test.png"><table><tr><th>A</th></tr><tr><td>1</td></tr></table><script>window.__hacked=1<\\/script>', 'html');
    var el = document.getElementById('preview');
    return { h1: el.querySelectorAll('h1').length, b: el.querySelectorAll('b').length, span: el.querySelectorAll('span[style]').length,
             img: el.querySelectorAll('img').length, table: el.querySelectorAll('table').length,
             script: el.querySelectorAll('script').length, hacked: !!window.__hacked, md: el.querySelectorAll('.md-body').length,
             title: el.querySelector('h1') ? el.querySelector('h1').textContent : '' };
  })()`);
  check('预览页渲染富文本 HTML 并过滤脚本', pv.h1 === 1 && pv.b === 1 && pv.span === 1 && pv.img === 1 && pv.table === 1 && pv.script === 0 && !pv.hacked && pv.md === 1 && pv.title === '富文本预览', pv);

  // Markdown 预览仍正常
  const pvMd = await win.webContents.executeJavaScript(`(function(){
    window.MojiPreview.set('# Markdown 标题\\n\\n- a\\n- b', 'md');
    var el = document.getElementById('preview');
    return { h1: el.querySelectorAll('h1').length, li: el.querySelectorAll('li').length };
  })()`);
  check('预览页 Markdown 渲染未受影响', pvMd.h1 === 1 && pvMd.li === 2, pvMd);

  console.log(failed === 0 ? '\nALL PASS' : `\n${failed} FAILED`);
  app.exit(failed === 0 ? 0 : 1);
}).catch(e => { console.error(e); app.exit(1); });
