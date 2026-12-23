/* 手机端 Web 渲染层截图（手机尺寸 390x844） */
const { app, BrowserWindow } = require('electron');
const http = require('http');
const fs = require('fs');
const path = require('path');

const ASSETS = path.join(__dirname, '../app/src/main/assets');
const FIXTURES = 'D:/8153/createlearn/computer/build/fixtures';
const OUT = path.join(__dirname, 'shots');
const MIME = { '.html': 'text/html; charset=utf-8', '.js': 'application/javascript; charset=utf-8', '.css': 'text/css; charset=utf-8' };
let current = null;
const server = http.createServer((req, res) => {
  const u = new URL(req.url, 'http://x');
  if (u.pathname === '/file' || u.pathname === '/text') {
    if (!current) { res.writeHead(404); res.end('no'); return; }
    res.writeHead(200, { 'Content-Type': u.pathname === '/text' ? 'text/plain; charset=utf-8' : 'application/octet-stream' });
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
  fs.mkdirSync(OUT, { recursive: true });
  await new Promise(r => server.listen(0, '127.0.0.1', r));
  const port = server.address().port;
  const win = new BrowserWindow({ width: 390, height: 844, show: false, webPreferences: { zoomFactor: 1 } });
  await win.loadURL('about:blank');

  const mdText = '# 手机端渲染测试\n\n这是一段正文，包含 **加粗**、*斜体* 与 `行内代码`。\n\n- [x] 已完成事项\n- [ ] 待办事项\n- 普通列表项\n\n> 引用：好的笔记是思考的痕迹。\n\n| 名称 | 数量 | 状态 |\n| --- | --- | --- |\n| 苹果 | 3 | 采购 |\n| 香蕉 | 5 | 到货 |\n\n```js\nfunction greet(name) {\n  return `Hello, ${name}!`;\n}\nconsole.log(greet("rainNote"));\n```\n\n### 二级标题\n\n1. 第一步\n2. 第二步\n';
  const tmp = path.join(__dirname, '.work', 'shot.md');
  fs.mkdirSync(path.dirname(tmp), { recursive: true });
  fs.writeFileSync(tmp, mdText);

  const shots = [
    { name: '01-markdown', kind: 'md', ext: 'md', file: tmp },
    { name: '02-docx', kind: 'docx', ext: 'docx', file: path.join(FIXTURES, 'summary.docx') },
    { name: '03-xlsx', kind: 'sheet', ext: 'xlsx', file: path.join(FIXTURES, 'sales.xlsx') },
    { name: '04-pptx', kind: 'pptx', ext: 'pptx', file: path.join(FIXTURES, 'deck.pptx') },
    { name: '05-epub', kind: 'epub', ext: 'epub', file: path.join(FIXTURES, 'ocean.epub') }
  ];
  for (const s of shots) {
    current = s.file;
    await win.loadURL(`http://127.0.0.1:${port}/web/viewer.html?kind=${encodeURIComponent(s.kind)}&ext=${encodeURIComponent(s.ext)}&name=${encodeURIComponent(path.basename(s.file))}`);
    await wait(900);
    const img = await win.webContents.capturePage();
    fs.writeFileSync(path.join(OUT, s.name + '.png'), img.toPNG());
    console.log('shot', s.name);
  }
  app.exit(0);
}).catch(e => { console.error(e); app.exit(1); });
