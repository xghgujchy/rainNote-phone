/* rainNote · 移动端 Web 渲染层：Markdown / DOCX / XLSX / PPTX / EPUB / 文本 */
(function () {
  'use strict';

  var docEl = document.getElementById('doc');
  var bridge = window.MojiBridge || null;

  function callBridge(fn) {
    if (!bridge) { return; }
    try {
      var args = Array.prototype.slice.call(arguments, 1);
      if (typeof bridge[fn] === 'function') { bridge[fn].apply(bridge, args); }
    } catch (e) { /* 忽略桥接错误 */ }
  }
  function postError(msg) { callBridge('onError', String(msg || '渲染失败')); }
  function postReady() { callBridge('onReady'); }

  function esc(s) {
    return String(s == null ? '' : s)
      .replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;')
      .replace(/"/g, '&quot;').replace(/'/g, '&#39;');
  }

  /* ---------------- Markdown ---------------- */
  var MojiMd = window.MojiMd;

  function esc(s) { return MojiMd.esc(s); }

  function renderMarkdown(text) {
    MojiMd.render(docEl, text);
  }

  /* ---------------- 通用获取 ---------------- */
  var BASE = location.origin;
  function fetchBytes() {
    return fetch(BASE + '/file').then(function (r) {
      if (!r.ok) { throw new Error('读取文件失败 (' + r.status + ')'); }
      return r.arrayBuffer();
    });
  }
  function fetchText() {
    return fetch(BASE + '/text').then(function (r) {
      if (!r.ok) { throw new Error('读取文件失败 (' + r.status + ')'); }
      return r.text();
    });
  }

  /* ---------------- DOCX（mammoth） ---------------- */
  function renderDocx(buf) {
    var opts = {
      arrayBuffer: buf,
      convertImage: window.mammoth.images.imgElement(function (image) {
        return image.read('base64').then(function (b64) {
          return { src: 'data:' + image.contentType + ';base64,' + b64 };
        });
      })
    };
    return window.mammoth.convertToHtml(opts).then(function (res) {
      var html = res.value || '<p class="muted">（文档为空）</p>';
      docEl.innerHTML = '<div class="docx-art">' + html + '</div>';
      MojiMd.wrapTables(docEl);
    });
  }

  /* ---------------- XLSX / CSV（SheetJS） ---------------- */
  var workbookState = null;

  function cellText(v) {
    if (v == null) { return ''; }
    if (v instanceof Date) {
      return v.getFullYear() + '-' + pad2(v.getMonth() + 1) + '-' + pad2(v.getDate());
    }
    return String(v);
  }
  function pad2(n) { return n < 10 ? '0' + n : '' + n; }

  function renderSheetIndex(si) {
    var wb = workbookState;
    if (!wb) { return; }
    var name = wb.SheetNames[si];
    var ws = wb.Sheets[name];
    var rows = window.XLSX.utils.sheet_to_json(ws, { header: 1, defval: '', raw: false, blankrows: false });
    var maxCols = 0;
    for (var i = 0; i < rows.length; i++) { if (rows[i].length > maxCols) { maxCols = rows[i].length; } }
    var html = '<div class="sheet-tabs">';
    for (var t = 0; t < wb.SheetNames.length; t++) {
      html += '<button class="sheet-tab' + (t === si ? ' active' : '') + '" data-idx="' + t + '">' + esc(wb.SheetNames[t]) + '</button>';
    }
    html += '</div>';
    html += '<div class="sheet-meta">共 ' + rows.length + ' 行 · ' + maxCols + ' 列</div>';
    html += '<div class="sheet-wrap"><table>';
    for (var r = 0; r < rows.length; r++) {
      html += '<tr>';
      for (var c = 0; c < maxCols; c++) {
        var val = cellText(rows[r][c]);
        if (r === 0) { html += '<th>' + esc(val) + '</th>'; }
        else { html += '<td>' + esc(val) + '</td>'; }
      }
      html += '</tr>';
    }
    html += '</table></div>';
    docEl.innerHTML = html;
    var tabs = docEl.querySelectorAll('.sheet-tab');
    for (var k = 0; k < tabs.length; k++) {
      tabs[k].addEventListener('click', function () {
        renderSheetIndex(parseInt(this.getAttribute('data-idx'), 10));
      });
    }
    workbookState.activeSheet = si;
  }

  function renderWorkbook(buf) {
    var wb = window.XLSX.read(new Uint8Array(buf), { type: 'array', cellDates: true });
    if (!wb || !wb.SheetNames || !wb.SheetNames.length) {
      docEl.innerHTML = '<p class="muted">（表格为空）</p>';
      return;
    }
    workbookState = { wb: wb, SheetNames: wb.SheetNames, Sheets: wb.Sheets, activeSheet: 0 };
    renderSheetIndex(0);
  }

  /* ---------------- PPTX ---------------- */
  function renderPptx(buf) {
    return window.JSZip.loadAsync(buf).then(function (zip) {
      var slideNames = [];
      zip.forEach(function (rel, file) {
        var m = /^ppt\/slides\/slide(\d+)\.xml$/.exec(rel);
        if (m) { slideNames.push({ rel: rel, no: parseInt(m[1], 10) }); }
      });
      slideNames.sort(function (a, b) { return a.no - b.no; });
      if (!slideNames.length) {
        docEl.innerHTML = '<p class="muted">（未找到幻灯片内容）</p>';
        return null;
      }
      var html = '';
      var chain = Promise.resolve();
      slideNames.forEach(function (s) {
        chain = chain.then(function () {
          return zip.file(s.rel).async('string').then(function (xml) {
            var doc = new DOMParser().parseFromString(xml, 'application/xml');
            var nodes = doc.getElementsByTagName('a:t');
            var lines = [];
            for (var i = 0; i < nodes.length; i++) {
              var txt = (nodes[i].textContent || '').trim();
              if (txt) { lines.push(txt); }
            }
            var title = lines.length ? lines[0] : ('幻灯片 ' + s.no);
            var body = lines.slice(1);
            html += '<div class="slide-card"><div class="slide-no">SLIDE ' + s.no + '</div>';
            html += '<h3>' + esc(title) + '</h3>';
            for (var j = 0; j < body.length; j++) { html += '<p>' + esc(body[j]) + '</p>'; }
            html += '</div>';
          });
        });
      });
      return chain.then(function () {
        docEl.innerHTML = '<div class="pptx-art">' + html + '</div>';
      });
    });
  }

  /* ---------------- EPUB ---------------- */
  var epubState = null;

  function stripHtmlTags(html) {
    return String(html || '').replace(/<[^>]+>/g, ' ').replace(/\s+/g, ' ').trim();
  }

  function renderEpubChapter(idx) {
    var st = epubState;
    if (!st) { return; }
    var spine = st.spine;
    if (idx < 0) { idx = 0; }
    if (idx >= spine.length) { idx = spine.length - 1; }
    var item = spine[idx];
    var html = '';
    var tocHtml = '<div class="toc"><div class="toc-title">目录</div>';
    for (var i = 0; i < spine.length; i++) {
      tocHtml += '<button class="toc-item" data-idx="' + i + '"' +
        (i === idx ? ' style="font-weight:700;color:#1C1B19"' : '') + '>' +
        esc(spine[i].title || ('第 ' + (i + 1) + ' 章')) + '</button>';
    }
    tocHtml += '</div>';
    html += tocHtml;
    html += '<div class="epub-body">' + st.contents[idx] + '</div>';
    html += '<div class="chapter-nav">' +
      '<button id="prevCh" ' + (idx <= 0 ? 'disabled' : '') + '>上一章</button>' +
      '<button id="nextCh" ' + (idx >= spine.length - 1 ? 'disabled' : '') + '>下一章</button></div>';
    docEl.innerHTML = html;
    var tocs = docEl.querySelectorAll('.toc-item');
    for (var k = 0; k < tocs.length; k++) {
      tocs[k].addEventListener('click', function () {
        renderEpubChapter(parseInt(this.getAttribute('data-idx'), 10));
        window.scrollTo(0, 0);
      });
    }
    var prev = docEl.querySelector('#prevCh');
    var next = docEl.querySelector('#nextCh');
    if (prev) { prev.addEventListener('click', function () { renderEpubChapter(idx - 1); window.scrollTo(0, 0); }); }
    if (next) { next.addEventListener('click', function () { renderEpubChapter(idx + 1); window.scrollTo(0, 0); }); }
  }

  function renderEpub(buf) {
    return window.JSZip.loadAsync(buf).then(function (zip) {
      var containerFile = zip.file('META-INF/container.xml');
      if (!containerFile) { throw new Error('不是有效的 EPUB 文件'); }
      return containerFile.async('string').then(function (cxml) {
        var cdoc = new DOMParser().parseFromString(cxml, 'application/xml');
        var rootNode = cdoc.querySelector('rootfile');
        var opfPath = rootNode ? rootNode.getAttribute('full-path') : '';
        if (!opfPath) { throw new Error('EPUB 缺少 OPF 清单'); }
        var baseDir = opfPath.indexOf('/') >= 0 ? opfPath.replace(/[^/]+$/, '') : '';
        return zip.file(opfPath).async('string').then(function (opf) {
          var odoc = new DOMParser().parseFromString(opf, 'application/xml');
          var manifestNodes = odoc.getElementsByTagName('item');
          var manifest = {};
          for (var i = 0; i < manifestNodes.length; i++) {
            var n = manifestNodes[i];
            manifest[n.getAttribute('id')] = { href: n.getAttribute('href'), type: n.getAttribute('media-type') || '' };
          }
          var titles = {};
          var titleNodes = odoc.getElementsByTagName('dc:title');
          if (titleNodes.length) { titles.title = titleNodes[0].textContent; }
          var spineNodes = odoc.getElementsByTagName('itemref');
          var items = [];
          for (var j = 0; j < spineNodes.length; j++) {
            var idref = spineNodes[j].getAttribute('idref');
            if (manifest[idref]) { items.push(manifest[idref]); }
          }
          var spine = [];
          var chain = Promise.resolve();
          items.forEach(function (it, k) {
            chain = chain.then(function () {
              var path = baseDir + it.href;
              return zip.file(path).async('string').then(function (xhtml) {
                var bodyMatch = /<body[^>]*>([\s\S]*?)<\/body>/i.exec(xhtml);
                var body = bodyMatch ? bodyMatch[1] : xhtml;
                spine.push({ title: '', html: body });
              });
            });
          });
          return chain.then(function () {
            // 若有 toc.ncx，尝试提取章节标题
            var ncxFile = null;
            zip.forEach(function (rel, f) { if (/\.ncx$/i.test(rel)) { ncxFile = f; } });
            var ncxChain = ncxFile && typeof ncxFile.async === 'function'
              ? ncxFile.async('string').then(function (ncx) {
                  var nd = new DOMParser().parseFromString(ncx, 'application/xml');
                  var navs = nd.getElementsByTagName('navPoint');
                  var map = {};
                  for (var q = 0; q < navs.length; q++) {
                    var lbl = navs[q].getElementsByTagName('text');
                    var cnt = navs[q].getElementsByTagName('content');
                    if (lbl.length) {
                      var label = (lbl[0].textContent || '').trim();
                      var src = cnt.length ? (cnt[0].getAttribute('src') || '') : '';
                      map[src.split('#')[0].split('/').pop()] = label;
                    }
                  }
                  spine.forEach(function (sp, idx) {
                    var fn = spliteLast(items[idx] ? items[idx].href : '');
                    if (map[fn]) { sp.title = map[fn]; }
                  });
                }).catch(function () { /* 忽略目录解析失败 */ })
              : Promise.resolve();
            return ncxChain.then(function () {
              spine.forEach(function (sp, idx) { if (!sp.title) { sp.title = '第 ' + (idx + 1) + ' 章'; } });
              epubState = { spine: spine, contents: spine.map(function (s) { return s.html; }), index: 0 };
              renderEpubChapter(0);
            });
          });
        });
      });
    });
  }
  function spliteLast(p) {
    var parts = String(p || '').split('/');
    return parts[parts.length - 1];
  }

  /* ---------------- 文本 / 代码 / SVG / HTML ---------------- */
  var EXT_LANG = {
    js: 'javascript', mjs: 'javascript', cjs: 'javascript', ts: 'typescript', jsx: 'javascript',
    json: 'json', xml: 'xml', html: 'xml', htm: 'xml', css: 'css', scss: 'scss', less: 'less',
    md: 'markdown', py: 'python', java: 'java', c: 'c', h: 'c', cpp: 'cpp', cc: 'cpp', hpp: 'cpp',
    cs: 'csharp', go: 'go', rs: 'rust', rb: 'ruby', php: 'php', sh: 'bash', bash: 'bash', zsh: 'bash',
    sql: 'sql', yml: 'yaml', yaml: 'yaml', toml: 'ini', ini: 'ini', vb: 'vbnet', swift: 'swift',
    kt: 'kotlin', lua: 'lua', r: 'r', dart: 'dart', gradle: 'gradle', bat: 'dos', ps1: 'powershell', vue: 'xml'
  };

  function renderCode(text, ext) {
    var lang = EXT_LANG[ext] || '';
    var body = '<div class="notice"><b>' + esc(lang ? lang.toUpperCase() + ' 代码' : '纯文本') + '</b></div>';
    body += '<pre';
    if (lang) { body += ' data-lang="' + esc(lang) + '"'; }
    body += '><code class="hljs">';
    var highlighted = '';
    try {
      if (lang && window.hljs && window.hljs.getLanguage(lang)) {
        highlighted = window.hljs.highlight(text, { language: lang, ignoreIllegals: true }).value;
      } else if (window.hljs) {
        highlighted = window.hljs.highlightAuto(text).value;
      }
    } catch (e) { highlighted = ''; }
    body += highlighted || esc(text);
    body += '</code></pre>';
    docEl.innerHTML = body;
  }

  function renderSvg(text) {
    docEl.innerHTML = '<div class="svg-box">' + text + '</div>';
  }

  function renderHtml(text) {
    // 用 srcdoc 加载（无需访问跨域 contentDocument），sandbox 限制脚本能力
    var frame = document.createElement('iframe');
    frame.className = 'html-frame';
    frame.setAttribute('sandbox', 'allow-same-origin');
    frame.setAttribute('srcdoc', text || '');
    frame.style.height = '70vh';
    docEl.innerHTML = '';
    docEl.appendChild(frame);
  }

  /* ---------------- 渲染入口 ---------------- */
  function renderKind(kind, ext) {
    if (kind === 'md') {
      return fetchText().then(function (t) {
        renderMarkdown(t);
        window.__mojiSource = t;
      });
    }
    if (kind === 'text') {
      return fetchText().then(function (t) {
        window.__mojiSource = t;
        if (ext === 'svg' || ext === 'svgz') { renderSvg(t); }
        else if (ext === 'html' || ext === 'htm') { renderHtml(t); }
        else { renderCode(t, ext); }
      });
    }
    if (kind === 'docx') {
      return fetchBytes().then(function (buf) { return renderDocx(buf); });
    }
    if (kind === 'sheet') {
      return fetchBytes().then(function (buf) { renderWorkbook(buf); });
    }
    if (kind === 'pptx') {
      return fetchBytes().then(function (buf) { return renderPptx(buf); });
    }
    if (kind === 'epub') {
      return fetchBytes().then(function (buf) { return renderEpub(buf); });
    }
    docEl.innerHTML = '<p class="muted">暂不支持该类型的内置渲染。</p>';
    return Promise.resolve();
  }

  /* ---------------- 转为笔记：导出 Markdown ---------------- */
  function inlineMd(node) {
    var out = '';
    var kids = node.childNodes;
    for (var i = 0; i < kids.length; i++) {
      var n = kids[i];
      if (n.nodeType === 3) { out += n.nodeValue; continue; }
      if (n.nodeType !== 1) { continue; }
      var tag = n.tagName.toLowerCase();
      if (tag === 'br') { out += '  \n'; continue; }
      if (tag === 'strong' || tag === 'b') { out += '**' + inlineMd(n).trim() + '**'; continue; }
      if (tag === 'em' || tag === 'i') { out += '*' + inlineMd(n).trim() + '*'; continue; }
      if (tag === 'del' || tag === 's') { out += '~~' + inlineMd(n).trim() + '~~'; continue; }
      if (tag === 'code') { out += '`' + n.textContent + '`'; continue; }
      if (tag === 'a') { out += '[' + inlineMd(n).trim() + '](' + (n.getAttribute('href') || '') + ')'; continue; }
      if (tag === 'img') { out += '![' + (n.getAttribute('alt') || '') + '](' + (n.getAttribute('src') || '') + ')'; continue; }
      out += inlineMd(n);
    }
    return out;
  }

  function blockMd(node, indent) {
    indent = indent || '';
    var out = '';
    var kids = node.childNodes;
    for (var i = 0; i < kids.length; i++) {
      var n = kids[i];
      if (n.nodeType === 3) {
        var t = n.nodeValue.replace(/\s+/g, ' ').trim();
        if (t) { out += indent + t + '\n\n'; }
        continue;
      }
      if (n.nodeType !== 1) { continue; }
      var tag = n.tagName.toLowerCase();
      if (/^h[1-6]$/.test(tag)) {
        out += '#'.repeat(parseInt(tag.slice(1), 10)) + ' ' + inlineMd(n).trim() + '\n\n';
      } else if (tag === 'p') {
        var pt = inlineMd(n).trim();
        if (pt) { out += indent + pt + '\n\n'; }
      } else if (tag === 'ul' || tag === 'ol') {
        var lis = n.children;
        for (var j = 0; j < lis.length; j++) {
          var li = lis[j];
          var prefix = tag === 'ol' ? ((j + 1) + '. ') : '- ';
          var txt = '';
          var nested = '';
          for (var k = 0; k < li.childNodes.length; k++) {
            var c = li.childNodes[k];
            if (c.nodeType === 1 && (c.tagName.toLowerCase() === 'ul' || c.tagName.toLowerCase() === 'ol')) {
              nested += blockMd(c, indent + '  ');
            } else if (c.nodeType === 1 && c.tagName.toLowerCase() === 'p') {
              txt += inlineMd(c).trim() + ' ';
            } else if (c.nodeType === 1) {
              txt += inlineMd(c);
            } else {
              txt += c.nodeValue;
            }
          }
          out += indent + prefix + txt.trim() + '\n';
          if (nested) { out += nested; }
        }
        out += '\n';
      } else if (tag === 'table') {
        out += tableToMd(n) + '\n';
      } else if (tag === 'pre') {
        var code = n.querySelector('code');
        var lang = '';
        if (code) {
          var cls = code.className || '';
          var mm = /language-([\w-]+)/.exec(cls);
          if (mm) { lang = mm[1]; }
        }
        out += '```' + lang + '\n' + (code ? code.textContent : n.textContent).replace(/\n$/, '') + '\n```\n\n';
      } else if (tag === 'blockquote') {
        var inner = blockMd(n, '');
        inner.split('\n').forEach(function (line) { out += '> ' + line + '\n'; });
        out += '\n';
      } else if (tag === 'hr') {
        out += '---\n\n';
      } else if (tag === 'div' || tag === 'section' || tag === 'article' || tag === 'body') {
        out += blockMd(n, indent);
      } else {
        var it = inlineMd(n).trim();
        if (it) { out += indent + it + '\n\n'; }
      }
    }
    return out;
  }

  function tableToMd(table) {
    var rows = table.querySelectorAll('tr');
    if (!rows.length) { return ''; }
    var lines = [];
    var maxCols = 0;
    var matrix = [];
    for (var i = 0; i < rows.length; i++) {
      var cells = rows[i].querySelectorAll('td,th');
      var arr = [];
      for (var j = 0; j < cells.length; j++) {
        arr.push(inlineMd(cells[j]).replace(/\|/g, '\\|').replace(/\n+/g, ' ').trim());
      }
      if (arr.length > maxCols) { maxCols = arr.length; }
      matrix.push(arr);
    }
    for (var r = 0; r < matrix.length; r++) {
      while (matrix[r].length < maxCols) { matrix[r].push(''); }
      lines.push('| ' + matrix[r].join(' | ') + ' |');
      if (r === 0) {
        var sep = [];
        for (var c = 0; c < maxCols; c++) { sep.push('---'); }
        lines.push('| ' + sep.join(' | ') + ' |');
      }
    }
    return lines.join('\n');
  }

  function toMarkdown() {
    if (workbookState) {
      var wb = workbookState;
      var out = [];
      wb.SheetNames.forEach(function (name) {
        var ws = wb.Sheets[name];
        var rows = window.XLSX.utils.sheet_to_json(ws, { header: 1, defval: '', raw: false, blankrows: false });
        var maxCols = 0;
        rows.forEach(function (r) { if (r.length > maxCols) { maxCols = r.length; } });
        out.push('## ' + name + '\n');
        rows.forEach(function (r, ri) {
          var cells = [];
          for (var c = 0; c < maxCols; c++) { cells.push(cellText(r[c]).replace(/\|/g, '\\|').replace(/\n+/g, ' ')); }
          out.push('| ' + cells.join(' | ') + ' |');
          if (ri === 0) {
            var sep = [];
            for (var s = 0; s < maxCols; s++) { sep.push('---'); }
            out.push('| ' + sep.join(' | ') + ' |');
          }
        });
        out.push('');
      });
      return out.join('\n');
    }
    if (epubState) {
      var parts = epubState.spine.map(function (sp) { return blockMd(sp.html ? htmlToNode(sp.html) : document.createElement('div'), ''); });
      return parts.join('\n');
    }
    if (window.__mojiSource != null) { return String(window.__mojiSource); }
    if (docEl.querySelector('.md-body')) { return markdownToMd(docEl.querySelector('.md-body')); }
    if (docEl.querySelector('.pptx-art')) {
      var slides = docEl.querySelectorAll('.slide-card');
      var lines = [];
      slides.forEach(function (s) {
        lines.push('## ' + (s.querySelector('h3') ? s.querySelector('h3').textContent : '') + '\n');
        s.querySelectorAll('p').forEach(function (p) { lines.push('- ' + p.textContent); });
        lines.push('');
      });
      return lines.join('\n');
    }
    return blockMd(docEl, '');
  }

  function htmlToNode(html) {
    var d = document.createElement('div');
    d.innerHTML = html;
    return d;
  }

  // 预览模式下（md 已直接渲染为 HTML）的逆向转换
  function markdownToMd(root) { return blockMd(root, ''); }

  window.__mojiToMarkdown = function () {
    try { return toMarkdown(); } catch (e) { return ''; }
  };
  window.__mojiRenderMarkdown = function (text) {
    try {
      renderMarkdown(text);
      if (typeof window.__mojiOnRendered === 'function') { window.__mojiOnRendered(); }
      return 'ok';
    } catch (e) { return 'err: ' + e.message; }
  };

  /* ---------------- 便捷提取：直接由原始字节生成 Markdown（不依赖渲染结果） ---------------- */
  function simpleTableMd(rows, maxCols) {
    if (!rows.length) { return ''; }
    var lines = [];
    for (var r = 0; r < rows.length; r++) {
      var cells = [];
      for (var c = 0; c < maxCols; c++) {
        cells.push(String(rows[r][c] == null ? '' : rows[r][c]).replace(/\|/g, '\\|').replace(/\r?\n/g, ' '));
      }
      lines.push('| ' + cells.join(' | ') + ' |');
      if (r === 0) {
        var sep = [];
        for (var k = 0; k < maxCols; k++) { sep.push('---'); }
        lines.push('| ' + sep.join(' | ') + ' |');
      }
    }
    return lines.join('\n');
  }

  function sheetToMdWorkbook(wb) {
    var out = [];
    for (var i = 0; i < wb.SheetNames.length; i++) {
      var name = wb.SheetNames[i];
      var ws = wb.Sheets[name];
      var rows = window.XLSX.utils.sheet_to_json(ws, { header: 1, defval: '', raw: false, blankrows: false });
      var maxCols = 0;
      for (var r = 0; r < rows.length; r++) { if (rows[r].length > maxCols) { maxCols = rows[r].length; } }
      out.push('## ' + name + '\n');
      out.push(simpleTableMd(rows, maxCols));
      out.push('');
    }
    return out.join('\n');
  }

  function pptxToMd(buf) {
    return window.JSZip.loadAsync(buf).then(function (zip) {
      var names = [];
      zip.forEach(function (rel) { var m = /^ppt\/slides\/slide(\d+)\.xml$/.exec(rel); if (m) { names.push({ rel: rel, no: parseInt(m[1], 10) }); } });
      names.sort(function (a, b) { return a.no - b.no; });
      var html = '';
      var chain = Promise.resolve();
      names.forEach(function (s) {
        chain = chain.then(function () {
          return zip.file(s.rel).async('string').then(function (xml) {
            var doc = new DOMParser().parseFromString(xml, 'application/xml');
            var nodes = doc.getElementsByTagName('a:t');
            var lines = [];
            for (var i = 0; i < nodes.length; i++) { var t = (nodes[i].textContent || '').trim(); if (t) { lines.push(t); } }
            if (!lines.length) { return; }
            html += '<div class="slide-card"><div class="slide-no">SLIDE ' + s.no + '</div><h3>' + esc(lines[0]) + '</h3>';
            for (var j = 1; j < lines.length; j++) { html += '<p>' + esc(lines[j]) + '</p>'; }
            html += '</div>';
          });
        });
      });
      return chain.then(function () {
        var tmp = document.createElement('div');
        tmp.innerHTML = html;
        return blockMd(tmp, '');
      });
    });
  }

  function docxToMd(buf) {
    var opts = {
      arrayBuffer: buf,
      convertImage: window.mammoth.images.imgElement(function (image) {
        return image.read('base64').then(function (b64) {
          return { src: 'data:' + image.contentType + ';base64,' + b64 };
        });
      })
    };
    return window.mammoth.convertToHtml(opts).then(function (res) {
      var d = document.createElement('div');
      d.innerHTML = res.value || '';
      return blockMd(d, '');
    });
  }

  function fetchPlainText() {
    return fetch(BASE + '/text').then(function (r) { return r.text(); });
  }

  /** 直接从字节提取 Markdown，返回 Promise<string>；不适合的类型返回 null */
  window.__mojiExtractMarkdown = function () {
    var q = new URLSearchParams(location.search);
    var k = q.get('kind') || '';
    var e = (q.get('ext') || '').toLowerCase();
    try {
      if (k === 'md' || k === 'text') {
        if (e === 'html' || e === 'htm') { return Promise.resolve(null); }
        return fetchPlainText();
      }
      if (k === 'docx') { return fetchBytes().then(docxToMd); }
      if (k === 'pptx') { return fetchBytes().then(pptxToMd); }
      if (k === 'epub') {
        return window.JSZip.loadAsync(fetchBytes()).then(function (zip) {
          var container = zip.file('META-INF/container.xml');
          if (!container) { throw new Error('不是有效的 EPUB'); }
          return container.async('string').then(function (cxml) {
            var cd = new DOMParser().parseFromString(cxml, 'application/xml');
            var rf = cd.querySelector('rootfile');
            var opf = rf ? rf.getAttribute('full-path') : '';
            if (!opf) { throw new Error('缺少 OPF'); }
            var base = opf.indexOf('/') >= 0 ? opf.replace(/[^/]+$/, '') : '';
            return zip.file(opf).async('string').then(function (opfXml) {
              var od = new DOMParser().parseFromString(opfXml, 'application/xml');
              var items = od.getElementsByTagName('item');
              var man = {};
              for (var i = 0; i < items.length; i++) { man[items[i].getAttribute('id')] = items[i].getAttribute('href'); }
              var refs = od.getElementsByTagName('itemref');
              var parts = [];
              var chain = Promise.resolve();
              for (var j = 0; j < refs.length; j++) {
                (function (j) {
                  var href = man[refs[j].getAttribute('idref')];
                  if (!href) { return; }
                  chain = chain.then(function () {
                    return zip.file(base + href).async('string').then(function (xhtml) {
                      var m = /<body[^>]*>([\s\S]*?)<\/body>/i.exec(xhtml);
                      var body = m ? m[1] : xhtml;
                      var d = document.createElement('div');
                      d.innerHTML = body;
                      parts.push(blockMd(d, ''));
                    });
                  });
                })(j);
              }
              return chain.then(function () { return parts.join('\n'); });
            });
          });
        });
      }
      return Promise.resolve(null);
    } catch (err) {
      return Promise.reject(err);
    }
  };

  /** 表格文件（csv/xlsx）：按原始数据生成 Markdown */
  window.__mojiSpreadsheetMarkdown = function () {
    return fetchBytes().then(function (buf) {
      var wb = window.XLSX.read(new Uint8Array(buf), { type: 'array', cellDates: true });
      return sheetToMdWorkbook(wb);
    });
  };

  /* ---------------- 启动 ---------------- */
  function boot() {
    var q = new URLSearchParams(location.search);
    var kind = q.get('kind') || 'text';
    var ext = (q.get('ext') || '').toLowerCase();
    var name = q.get('name') || '';
    if (name) { document.title = name; }
    try {
      renderKind(kind, ext).then(function () {
        postReady();
      }).catch(function (e) {
        docEl.innerHTML = '<div class="notice"><b>打开失败</b>' + esc(e && e.message ? e.message : '无法解析该文件') + '</div>';
        postError(e && e.message ? e.message : String(e));
      });
    } catch (e) {
      docEl.innerHTML = '<div class="notice"><b>打开失败</b>' + esc(e && e.message ? e.message : String(e)) + '</div>';
      postError(e && e.message ? e.message : String(e));
    }
  }

  if (document.readyState === 'loading') {
    document.addEventListener('DOMContentLoaded', boot);
  } else {
    boot();
  }
})();
