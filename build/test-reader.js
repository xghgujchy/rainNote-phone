/*
 * 手机端阅读模式（reader.html / reader.js）自动化测试
 * 用法：env -u ELECTRON_RUN_AS_NODE node_modules/.bin/electron build/test-reader.js
 * （在 computer 目录下运行，复用其 electron 依赖；路径按 phone/build 相对定位）
 */
const { app, BrowserWindow } = require('electron');
const http = require('http');
const fs = require('fs');
const path = require('path');

const ASSETS = path.join(__dirname, '../app/src/main/assets');
const MIME = { '.html': 'text/html; charset=utf-8', '.js': 'application/javascript; charset=utf-8', '.css': 'text/css; charset=utf-8' };

let readerText = '';
const server = http.createServer((req, res) => {
  const u = new URL(req.url, 'http://x');
  if (u.pathname === '/reader') {
    res.writeHead(200, { 'Content-Type': 'text/plain; charset=utf-8', 'Access-Control-Allow-Origin': '*' });
    res.end(readerText);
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
    webPreferences: { preload: path.join(__dirname, 'test-reader-preload.js'), contextIsolation: false, nodeIntegration: false }
  });
  let failed = 0;
  const check = (name, ok, extra) => { if (!ok) failed++; console.log(`[${ok ? 'PASS' : 'FAIL'}] ${name}${extra ? ' ' + JSON.stringify(extra) : ''}`); };

  // ---- 样本文本：带章节标题的“小说”文本 ----
  const sample = [
    '第一章 雨夜',
    '',
    '　　雨下了一整夜，窗外的街灯在积水里拉出长长的光。',
    '　　他站在门口，手里攥着那封没有寄出的信。',
    '',
    '第二章 归途',
    '',
    '　　清晨的班车开得很慢，路边的梧桐叶落了一地。',
    '　　她靠在车窗边，想起很多年前的那个夏天。'
  ].join('\n');
  readerText = sample;

  const errs = [];
  win.webContents.on('console-message', (e, level, msg) => {
    if (level >= 2 && !/Electron Security Warning/.test(msg)) { errs.push(msg); }
  });

  // ---- 1. 加载与段落/章节识别 ----
  await win.loadURL(`http://127.0.0.1:${port}/web/reader.html?file=novel.txt&name=${encodeURIComponent('测试小说.txt')}&restore=0`);
  await wait(700);
  let st = await win.webContents.executeJavaScript(`(function(){
    var s = window.__readerState ? window.__readerState() : null;
    var ps = document.querySelectorAll('#content p');
    var chs = document.querySelectorAll('#content p.r-chapter');
    return { s: s, pCount: ps.length, chCount: chs.length, chText: chs.length ? chs[0].textContent : '',
             title: document.getElementById('rTitle').textContent,
             firstText: ps.length ? ps[0].textContent : '',
             bodyText: document.getElementById('content').innerText };
  })()`);
  check('加载文本并分章分段', st.s && st.s.paragraphs === 6 && st.s.chapters === 2 && st.chCount === 2 && st.chText.indexOf('第一章') === 0, st.s);
  check('章节标题样式 class=r-chapter', st.chCount === 2 && st.chText === '第一章 雨夜');
  check('标题栏显示文件名', st.title === '测试小说.txt');
  check('正文内容完整', st.bodyText.indexOf('窗外的街灯') >= 0 && st.bodyText.indexOf('梧桐叶') >= 0 && st.bodyText.indexOf('　　') < 0);

  // ---- 2. 字号调节 + 持久化 ----
  const fsRes = await win.webContents.executeJavaScript(`(function(){
    var before = document.documentElement.style.getPropertyValue('--fs');
    document.getElementById('btnFontUp').click();
    document.getElementById('btnFontUp').click();
    var afterUp = document.documentElement.style.getPropertyValue('--fs');
    document.getElementById('btnFontDown').click();
    var afterDown = document.documentElement.style.getPropertyValue('--fs');
    return { before: before, afterUp: afterUp, afterDown: afterDown, ls: localStorage.getItem('rn_reader_fs'), label: document.getElementById('rFs').textContent };
  })()`);
  check('字号 A+ / A- 调节并写入本地存储', fsRes.before === '20px' && fsRes.afterUp === '22px' && fsRes.afterDown === '21px' && fsRes.ls === '21' && fsRes.label === '21', fsRes);

  // ---- 3. 主题切换 + 持久化 ----
  const thRes = await win.webContents.executeJavaScript(`(function(){
    var out = [];
    var btns = document.querySelectorAll('.r-theme');
    for (var i = 0; i < btns.length; i++) {
      if (btns[i].getAttribute('data-theme') === 'dark') { btns[i].click(); }
    }
    out.push(document.body.getAttribute('data-theme'));
    out.push(localStorage.getItem('rn_reader_theme'));
    out.push(getComputedStyle(document.body).backgroundColor);
    // 切回纸感
    for (var j = 0; j < btns.length; j++) {
      if (btns[j].getAttribute('data-theme') === 'paper') { btns[j].click(); }
    }
    out.push(document.body.getAttribute('data-theme'));
    return out;
  })()`);
  check('主题切换（夜间/纸感）并持久化', thRes[0] === 'dark' && thRes[1] === 'dark' && thRes[3] === 'paper', thRes);

  // ---- 4. 行距 / 缩进 ----
  const lhRes = await win.webContents.executeJavaScript(`(function(){
    var b = document.getElementById('btnLh');
    var first = b.textContent;
    b.click();
    var second = b.textContent;
    var lh = document.documentElement.style.getPropertyValue('--lh');
    var ind = document.getElementById('btnIndent');
    var before = document.body.classList.contains('no-indent');
    ind.click();
    var after = document.body.classList.contains('no-indent');
    ind.click();
    return { first: first, second: second, lh: lh, before: before, after: after, ls: localStorage.getItem('rn_reader_lh'), indentOn: ind.classList.contains('on') };
  })()`);
  check('行距循环与缩进切换', lhRes.first === '行距 1.9' && lhRes.second === '行距 2.1' && lhRes.lh === '2.1' && lhRes.ls === '2.1' && lhRes.before === false && lhRes.after === true && lhRes.indentOn === true, lhRes);

  // ---- 5. 滚动进度 + 位置保存 ----
  const scRes = await win.webContents.executeJavaScript(`(function(){
    var sc = document.getElementById('scroller');
    // 制造可滚动内容
    var c = document.getElementById('content');
    for (var i = 0; i < 120; i++) {
      var p = document.createElement('p');
      p.textContent = '补充段落 ' + i + ' 用来测试滚动进度显示与位置记忆。';
      c.appendChild(p);
    }
    sc.scrollTop = (sc.scrollHeight - sc.clientHeight) * 0.5;
    sc.dispatchEvent(new Event('scroll'));
    return new Promise(function (resolve) {
      setTimeout(function () {
        var pctText = document.getElementById('rProgress').textContent;
        var saved = localStorage.getItem('rn_reader_pos:novel.txt');
        resolve({ scrollTop: Math.round(sc.scrollTop), saved: saved, pctText: pctText, max: sc.scrollHeight - sc.clientHeight });
      }, 400);
    });
  })()`);
  const savedNum = parseFloat(scRes.saved || '0');
  check('滚动更新进度百分比并保存位置', parseInt(scRes.pctText) >= 40 && parseInt(scRes.pctText) <= 60 && savedNum > 0 && Math.abs(savedNum - scRes.scrollTop) < 40, scRes);

  // ---- 6. 进度记忆恢复（restore=1） ----
  await win.loadURL(`http://127.0.0.1:${port}/web/reader.html?file=novel.txt&name=${encodeURIComponent('测试小说.txt')}&restore=1`);
  await wait(120);
  // 重载后正文只有 6 段，先补足长度以模拟长文（与保存进度时一致）
  await win.webContents.executeJavaScript(`(function(){
    var c = document.getElementById('content');
    for (var i = 0; i < 120; i++) {
      var p = document.createElement('p');
      p.textContent = '补充段落 ' + i + ' 用来测试滚动进度显示与位置记忆。';
      c.appendChild(p);
    }
  })()`);
  await wait(900);
  const restRes = await win.webContents.executeJavaScript(`(function(){
    var sc = document.getElementById('scroller');
    var s = window.__readerState ? window.__readerState() : null;
    return { scrollTop: Math.round(sc.scrollTop), saved: parseFloat(localStorage.getItem('rn_reader_pos:novel.txt') || '0'), pct: s ? s.pct : -1, theme: s ? s.theme : '', fs: s ? s.fs : 0 };
  })()`);
  check('重新进入恢复阅读位置与设置', restRes.scrollTop > 100 && Math.abs(restRes.scrollTop - restRes.saved) < 80 && restRes.theme === 'paper' && restRes.fs === 21, restRes);

  // ---- 7. 空文件提示 ----
  readerText = '';
  await win.loadURL(`http://127.0.0.1:${port}/web/reader.html?file=empty.txt&name=empty.txt&restore=0`);
  await wait(500);
  const emptyRes = await win.webContents.executeJavaScript(`(function(){
    var p = document.querySelector('#content .r-empty');
    return { has: !!p, text: p ? p.textContent : '', s: window.__readerState ? window.__readerState() : null };
  })()`);
  check('空文本给出友好提示', emptyRes.has && emptyRes.s && emptyRes.s.paragraphs === 0, emptyRes);

  // ---- 8. 关闭按钮走桥接 ----
  const closeRes = await win.webContents.executeJavaScript(`(function(){
    document.getElementById('btnClose').click();
    return { called: (window.__readerCalls || []).indexOf('close') >= 0 };
  })()`);
  check('关闭按钮调用原生桥接', closeRes.called, closeRes);

  if (errs.length) console.log('   console errors:', errs.slice(0, 5));
  check('无控制台错误', errs.length === 0, errs.slice(0, 3));
  console.log(failed === 0 ? '\nALL PASS' : `\n${failed} FAILED`);
  app.exit(failed === 0 ? 0 : 1);
}).catch(e => { console.error(e); app.exit(1); });
