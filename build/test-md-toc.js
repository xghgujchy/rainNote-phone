/*
 * 手机端 Markdown 目录与标题折叠测试
 * 覆盖：preview.html（编辑页实时预览）与 viewer.html（md 文件查看）共用的 mdlib.js
 */
const { app, BrowserWindow } = require('electron');
const http = require('http');
const fs = require('fs');
const path = require('path');

const ASSETS = path.join(__dirname, '../app/src/main/assets');
const MIME = {
  '.html': 'text/html; charset=utf-8', '.js': 'application/javascript; charset=utf-8',
  '.css': 'text/css; charset=utf-8', '.json': 'application/json; charset=utf-8',
};
let currentText = '';

const server = http.createServer((req, res) => {
  const u = new URL(req.url, 'http://x');
  if (u.pathname === '/text' || u.pathname === '/file') {
    res.writeHead(200, { 'Content-Type': 'text/plain; charset=utf-8', 'Access-Control-Allow-Origin': '*' });
    res.end(currentText);
    return;
  }
  const p = path.join(ASSETS, decodeURIComponent(u.pathname));
  if (!fs.existsSync(p) || fs.statSync(p).isDirectory()) { res.writeHead(404); res.end('nf'); return; }
  res.writeHead(200, { 'Content-Type': MIME[path.extname(p)] || 'application/octet-stream' });
  res.end(fs.readFileSync(p));
});
const wait = (ms) => new Promise(r => setTimeout(r, ms));

const SAMPLE = [
  '# 第一章 总览', '', '开头一段。', '',
  '## 1.1 背景', '', '背景内容一', '', '背景内容二', '',
  '## 1.2 目标', '', '目标内容', '',
  '### 1.2.1 细节', '', '细节内容', '',
  '# 第二章 其他', '', '其他内容', '',
].join('\n');

app.whenReady().then(async () => {
  await new Promise(r => server.listen(0, '127.0.0.1', r));
  const port = server.address().port;
  const win = new BrowserWindow({ width: 420, height: 860, show: false });
  const errors = [];
  win.webContents.on('console-message', (e, level, msg) => {
    if (level >= 2 && !/Electron Security Warning/.test(msg)) { errors.push(msg); }
  });
  await win.loadURL('about:blank');
  let failed = 0;
  const ok = (name, cond, extra) => {
    if (!cond) failed++;
    console.log(`[${cond ? 'PASS' : 'FAIL'}] ${name}` + (extra !== undefined ? ' ' + (typeof extra === 'string' ? extra : JSON.stringify(extra)) : ''));
  };

  /* ---------- 1. preview.html：目录生成 ---------- */
  await win.loadURL(`http://127.0.0.1:${port}/web/preview.html`);
  await wait(400);
  await win.webContents.executeJavaScript(`window.MojiPreview.set(${JSON.stringify(SAMPLE)})`);
  const base = await win.webContents.executeJavaScript(`(function(){
    var el = document.getElementById('preview');
    var toc = el.querySelector('.md-toc');
    var hs = el.querySelectorAll('.md-body h1, .md-body h2, .md-body h3');
    var items = el.querySelectorAll('.md-toc-item');
    var arr = [];
    for (var i = 0; i < items.length; i++) {
      arr.push({ t: items[i].textContent, cls: items[i].className, idx: items[i].getAttribute('data-idx') });
    }
    var hl = [];
    for (var j = 0; j < hs.length; j++) { hl.push(hs[j].textContent + '|' + hs[j].getAttribute('data-level')); }
    var h2 = hs[1];
    return {
      tocBeforeBody: toc && toc.nextElementSibling === el.querySelector('.md-body'),
      tocCount: items.length, items: arr, headings: hl,
      mdBody: el.querySelectorAll('.md-body').length,
      collapsed0: el.querySelectorAll('.md-collapsed').length,
      arrow: h2 ? getComputedStyle(h2, '::before').content : null,
      tocDisplay: toc ? getComputedStyle(toc.querySelector('.md-toc-list')).display : null,
    };
  })()`);
  ok('生成目录且位于正文之前', base.tocBeforeBody === true && base.mdBody === 1, { before: base.tocBeforeBody, mdBody: base.mdBody });
  ok('目录条目数与标题一致（5 项）', base.tocCount === 5 && base.items.map(x => x.t).join(',') === '第一章 总览,1.1 背景,1.2 目标,1.2.1 细节,第二章 其他', base.items.map(x => x.t));
  ok('目录层级缩进正确', base.items[1].cls.indexOf('lv1') >= 0 && base.items[2].cls.indexOf('lv1') >= 0 && base.items[3].cls.indexOf('lv2') >= 0 && base.items[4].cls.indexOf('lv0') >= 0, base.items.map(x => x.cls));
  ok('标题带折叠标记与层级', base.headings.join(',') === '第一章 总览|1,1.1 背景|2,1.2 目标|2,1.2.1 细节|3,第二章 其他|1', base.headings);
  ok('初始全部展开', base.collapsed0 === 0);
  ok('标题折叠箭头伪元素存在', base.arrow === '"▾"' || base.arrow === '▾', base.arrow);
  ok('目录默认展开', base.tocDisplay !== 'none' && base.tocDisplay !== '', base.tocDisplay);

  /* ---------- 2. 点击二级标题折叠其下内容 ---------- */
  const fold1 = await win.webContents.executeJavaScript(`(function(){
    var el = document.getElementById('preview');
    var hs = el.querySelectorAll('.md-body h1, .md-body h2, .md-body h3');
    hs[1].click(); // 折叠 1.1 背景
    var vis = [], hidden = [];
    var body = el.querySelector('.md-body');
    for (var i = 0; i < body.children.length; i++) {
      var c = body.children[i];
      (c.classList.contains('md-collapsed') ? hidden : vis).push(c.textContent.slice(0, 14));
    }
    return { cls: hs[1].className, vis: vis, hidden: hidden,
      arrow: getComputedStyle(hs[1], '::before').content };
  })()`);
  ok('折叠二级标题后隐藏其下两段内容', fold1.hidden.length === 2 && fold1.hidden[0].indexOf('背景内容一') === 0 && fold1.hidden[1].indexOf('背景内容二') === 0 && fold1.vis.some(t => t.indexOf('目标内容') === 0) && fold1.vis.some(t => t.indexOf('细节内容') === 0), fold1);
  ok('折叠后箭头变为 ▸ 且标题带 md-folded', /md-folded/.test(fold1.cls) && (fold1.arrow === '"▸"' || fold1.arrow === '▸'), fold1);

  /* ---------- 3. 折叠一级标题连同子标题一起折叠 ---------- */
  const fold2 = await win.webContents.executeJavaScript(`(function(){
    var el = document.getElementById('preview');
    var hs = el.querySelectorAll('.md-body h1, .md-body h2, .md-body h3');
    hs[0].click(); // 折叠 第一章
    var hidden = [], vis = [];
    var body = el.querySelector('.md-body');
    for (var i = 0; i < body.children.length; i++) {
      var c = body.children[i];
      (c.classList.contains('md-collapsed') ? hidden : vis).push(c.textContent.slice(0, 14));
    }
    return { hidden: hidden, vis: vis, h1: hs[0].className };
  })()`);
  ok('折叠一级标题会折叠所有下级标题与内容', fold2.hidden.length === 8 && fold2.vis.length === 3 && fold2.vis[0].indexOf('第一章 总览') === 0 && fold2.vis[1].indexOf('第二章 其他') === 0 && fold2.vis[2].indexOf('其他内容') === 0, { hidden: fold2.hidden.length, vis: fold2.vis });

  /* ---------- 4. 点目录跳转：自动展开上级并定位 ---------- */
  const jump = await win.webContents.executeJavaScript(`(function(){
    var el = document.getElementById('preview');
    var items = el.querySelectorAll('.md-toc-item');
    items[3].click(); // 1.2.1 细节（上级 第一章 处于折叠；1.1 之前已单独折叠）
    var hs = el.querySelectorAll('.md-body h1, .md-body h2, .md-body h3');
    var r = hs[3].getBoundingClientRect();
    return { collapsed: el.querySelectorAll('.md-collapsed').length, folded: el.querySelectorAll('.md-folded').length,
      h1Folded: hs[0].classList.contains('md-folded'), targetCollapsed: hs[3].classList.contains('md-collapsed'),
      top: Math.round(r.top), flash: /md-flash/.test(hs[3].className), winH: window.innerHeight };
  })()`);
  ok('点目录自动展开上级折叠并滚动定位', jump.h1Folded === false && jump.targetCollapsed === false && jump.collapsed === 2 && jump.folded === 1 && jump.flash === true && jump.top >= -4 && jump.top < jump.winH, jump);

  /* ---------- 5. 再点目录项会展开目标本身 ---------- */
  const jump2 = await win.webContents.executeJavaScript(`(function(){
    var el = document.getElementById('preview');
    var hs = el.querySelectorAll('.md-body h1, .md-body h2, .md-body h3');
    hs[2].click(); // 折叠 1.2 目标（隐藏 3 个块，加上 1.1 折叠的 2 个共 5 个）
    var before = el.querySelectorAll('.md-collapsed').length;
    el.querySelectorAll('.md-toc-item')[2].click(); // 目录点 1.2 目标
    return { before: before, after: el.querySelectorAll('.md-collapsed').length, folded: el.querySelectorAll('.md-folded').length };
  })()`);
  ok('点目录项会展开已折叠的目标标题', jump2.before === 5 && jump2.after === 2 && jump2.folded === 1, jump2);

  /* ---------- 6. 目录可收起/展开 ---------- */
  const tocToggle = await win.webContents.executeJavaScript(`(function(){
    var el = document.getElementById('preview');
    var toc = el.querySelector('.md-toc');
    var head = toc.querySelector('.md-toc-head');
    head.click();
    var closed = { open: toc.getAttribute('data-open'), display: getComputedStyle(toc.querySelector('.md-toc-list')).display, ico: toc.querySelector('.md-toc-ico').textContent };
    head.click();
    var opened = { open: toc.getAttribute('data-open'), display: getComputedStyle(toc.querySelector('.md-toc-list')).display, ico: toc.querySelector('.md-toc-ico').textContent };
    return { closed: closed, opened: opened };
  })()`);
  ok('点目录标题可收起/展开目录', tocToggle.closed.open === '0' && tocToggle.closed.display === 'none' && tocToggle.closed.ico === '▸' && tocToggle.opened.open === '1' && tocToggle.opened.display !== 'none' && tocToggle.opened.ico === '▾', tocToggle);

  /* ---------- 7. 重新渲染（编辑时刷新预览）保留折叠状态 ---------- */
  const persist = await win.webContents.executeJavaScript(`(function(){
    var el = document.getElementById('preview');
    var hs = el.querySelectorAll('.md-body h1, .md-body h2, .md-body h3');
    if (!hs[1].classList.contains('md-folded')) { hs[1].click(); } // 确保 1.1 背景处于折叠
    window.MojiPreview.set(${JSON.stringify(SAMPLE)});
    var hs2 = el.querySelectorAll('.md-body h1, .md-body h2, .md-body h3');
    return { folded: hs2[1].classList.contains('md-folded'), collapsed: el.querySelectorAll('.md-collapsed').length,
      toc: el.querySelectorAll('.md-toc-item').length };
  })()`);
  ok('重新渲染后保留折叠状态', persist.folded === true && persist.collapsed === 2 && persist.toc === 5, persist);

  /* ---------- 8. 单个标题 / 无标题文档 ---------- */
  const edge = await win.webContents.executeJavaScript(`(function(){
    var el = document.getElementById('preview');
    window.MojiPreview.set('# 只有一个标题\\n\\n正文一段');
    var one = { toc: el.querySelectorAll('.md-toc').length, h: el.querySelectorAll('.md-h').length };
    el.querySelector('.md-body h1').click();
    one.collapsed = el.querySelectorAll('.md-collapsed').length;
    window.MojiPreview.set('没有标题的正文\\n\\n第二段');
    var none = { toc: el.querySelectorAll('.md-toc').length, h: el.querySelectorAll('.md-h').length, text: el.innerText.trim() };
    return { one: one, none: none };
  })()`);
  ok('单标题不生成目录但仍可折叠', edge.one.toc === 0 && edge.one.h === 1 && edge.one.collapsed === 1, edge.one);
  ok('无标题文档不生成目录', edge.none.toc === 0 && edge.none.h === 0 && edge.none.text.indexOf('没有标题的正文') >= 0, edge.none);

  /* ---------- 9. viewer.html（md 文件查看）同样生效 ---------- */
  currentText = SAMPLE;
  await win.loadURL(`http://127.0.0.1:${port}/web/viewer.html?kind=md&ext=md&name=${encodeURIComponent('toc-test.md')}`);
  await wait(800);
  const viewer = await win.webContents.executeJavaScript(`(function(){
    var d = document.getElementById('doc');
    var hs = d.querySelectorAll('.md-body h2');
    var before = d.querySelectorAll('.md-collapsed').length;
    if (hs[0]) { hs[0].click(); }
    return { toc: d.querySelectorAll('.md-toc-item').length, h: d.querySelectorAll('.md-h').length,
      before: before, collapsed: d.querySelectorAll('.md-collapsed').length,
      source: typeof window.__mojiSource === 'string' && window.__mojiSource.indexOf('## 1.1 背景') >= 0,
      h1: d.querySelectorAll('.md-body h1').length, h2: d.querySelectorAll('.md-body h2').length };
  })()`);
  ok('文件查看页显示目录并可折叠二级标题', viewer.toc === 5 && viewer.h === 5 && viewer.before === 0 && viewer.collapsed === 2 && viewer.h1 === 2 && viewer.h2 === 2, viewer);
  ok('折叠不影响原始 Markdown 提取', viewer.source === true);

  ok('无控制台错误', errors.length === 0, errors);

  console.log(failed === 0 ? '\nALL PASS' : `\n${failed} FAILED`);
  app.exit(failed === 0 ? 0 : 1);
}).catch(e => { console.error(e); app.exit(1); });
