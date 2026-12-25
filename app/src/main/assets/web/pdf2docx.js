/* PDF → Word (.docx)：
 *   读取当前文件（/file）→ pdf.js 逐页提取文字并按坐标重组段落/标题/列表/表格
 *   → 用 JSZip 生成最小 OOXML 文档 → base64 回传 Android 端（MojiConvert.onDocx）保存。
 * 与电脑端 src/main/core/convert.js 的启发式保持一致。 */
(function () {
  'use strict';

  var statusEl = document.getElementById('convStatus');
  var titleEl = document.getElementById('convTitle');
  var textEl = document.getElementById('convText');

  var SENT_END = /[。！？!?；;：:…]["'\u201d\u2019\u300d\u300f\uff09)\]\u3011\u300b.]*$/;
  var BULLET_RE = /^[\u2022\u00b7\u25aa\u25e6\u25cf\u25cb\u25a0\u25a1\u25c6\u25c7\u25ab\u2023\u2043\-–—*]\s*/;
  var ORDERED_RE = /^(?:\d{1,3}|[一二三四五六七八九十]{1,3})\s*[.、．)）]\s*/;
  var CHAPTER_HINT = /^(第\s*[0-9０-９零〇一二三四五六七八九十百千万两]+\s*[章节回卷集篇部幕]|(?:\d+(?:\.\d+){0,3})\s+\S|Chapter\s+[0-9IVXLC]+|序章|序言|前言|引言|楔子|尾声|后记|附录|目录)/i;

  function bridge() { return (window.MojiConvert && typeof window.MojiConvert === 'object') ? window.MojiConvert : null; }

  function fail(msg) {
    var m = String(msg || '未知错误');
    if (statusEl) { statusEl.classList.add('err'); }
    if (titleEl) { titleEl.textContent = '转换失败'; }
    if (textEl) { textEl.textContent = m; }
    try { var b = bridge(); if (b && b.onError) { b.onError(m); } } catch (e) { /* 忽略 */ }
  }

  function getName() {
    try { return new URLSearchParams(location.search).get('name') || ''; } catch (e) { return ''; }
  }

  function stripExt(name) {
    var i = String(name || '').lastIndexOf('.');
    return i > 0 ? name.substring(0, i) : String(name || '');
  }

  function isCjkChar(ch) { return /[\u2e80-\u9fff\uf900-\ufaff\uff00-\uffef\u3000-\u303f]/.test(ch || ''); }

  function weightedMedian(list) {
    if (!list.length) { return 0; }
    var arr = list.slice().sort(function (a, b) { return a.s - b.s; });
    var total = 0, acc = 0, i;
    for (i = 0; i < arr.length; i++) { total += arr[i].n; }
    for (i = 0; i < arr.length; i++) { acc += arr[i].n; if (acc >= total / 2) { return arr[i].s; } }
    return arr[arr.length - 1].s;
  }

  /* ---------------- pdf.js 文字提取 ---------------- */
  function buildSegments(items) {
    var sorted = items.slice().sort(function (a, b) { return a.x - b.x; });
    var segs = [], i;
    for (i = 0; i < sorted.length; i++) {
      var it = sorted[i], size = it.size || 12, s = it.str;
      if (!s || !String(s).trim()) { continue; }
      var last = segs.length ? segs[segs.length - 1] : null;
      if (!last || it.x - last.xEnd > size * 2.2) {
        segs.push({ text: s, xMin: it.x, xEnd: it.x + it.w });
      } else {
        var gap = it.x - last.xEnd;
        if (gap > size * 0.18) {
          var a = last.text.slice(-1), b = String(s).charAt(0);
          if (!(isCjkChar(a) && isCjkChar(b))) { last.text += ' '; }
        }
        last.text += s;
        last.xEnd = Math.max(last.xEnd, it.x + it.w);
      }
    }
    var out = [];
    for (i = 0; i < segs.length; i++) {
      segs[i].text = String(segs[i].text).replace(/\s+/g, ' ').trim();
      if (segs[i].text) { out.push(segs[i]); }
    }
    return out;
  }

  function buildPageLines(items) {
    var lines = [], cur = null;
    function flush() {
      if (!cur) { return; }
      var segs = buildSegments(cur.items);
      if (segs.length) {
        var xMin = Infinity, xEnd = 0, i;
        for (i = 0; i < segs.length; i++) { xMin = Math.min(xMin, segs[i].xMin); xEnd = Math.max(xEnd, segs[i].xEnd); }
        var texts = segs.map(function (sg) { return sg.text; });
        var text = texts.join(' ');
        if (text) {
          lines.push({ y: cur.y, xMin: xMin, xEnd: xEnd, height: cur.height || 12, segments: segs, text: text });
        }
      }
      cur = null;
    }
    for (var i = 0; i < items.length; i++) {
      var it = items[i];
      if (typeof it.str !== 'string') { continue; }
      var tr = it.transform || [1, 0, 0, 1, 0, 0];
      var x = tr[4], y = tr[5];
      var size = Math.abs(it.height || Math.sqrt(tr[2] * tr[2] + tr[3] * tr[3])) || 12;
      var w = Math.abs(it.width || 0) || (it.str.length * size);
      if (!it.str || !it.str.trim()) { if (it.hasEOL) { flush(); } continue; }
      if (!cur) {
        cur = { y: y, height: size, items: [{ str: it.str, x: x, w: w, size: size }] };
      } else {
        var tol = Math.max(2, Math.min(cur.height, size) * 0.45);
        if (Math.abs(y - cur.y) > tol) {
          flush();
          cur = { y: y, height: size, items: [{ str: it.str, x: x, w: w, size: size }] };
        } else {
          cur.items.push({ str: it.str, x: x, w: w, size: size });
          cur.height = Math.max(cur.height, size);
        }
      }
      if (it.hasEOL) { flush(); }
    }
    flush();
    lines.sort(function (a, b) { return Math.abs(b.y - a.y) > 1.5 ? b.y - a.y : a.xMin - b.xMin; });
    return lines;
  }

  /* ---------------- 语义分块（标题/段落/列表/表格） ---------------- */
  function joinPdfText(a, b) {
    if (!a) { return b; }
    if (!b) { return a; }
    if (/[A-Za-z]-$/.test(a) && /^[a-z]/.test(b)) { return a.slice(0, -1) + b; }
    if (/[A-Za-z0-9,.;:!?)]$/.test(a) && /^[A-Za-z0-9(]/.test(b)) { return a + ' ' + b; }
    return a + b;
  }

  function isTableLikeLine(ln) {
    if (!ln.segments || ln.segments.length < 2) { return false; }
    for (var i = 0; i < ln.segments.length; i++) { if (ln.segments[i].text.length > 80) { return false; } }
    for (var j = 1; j < ln.segments.length; j++) {
      if (ln.segments[j].xMin - ln.segments[j - 1].xEnd > Math.max(14, ln.height * 2.2)) { return true; }
    }
    return false;
  }

  function buildTableBlock(run) {
    var colX = [], i, j;
    for (i = 0; i < run.length; i++) {
      for (j = 0; j < run[i].segments.length; j++) {
        var x = run[i].segments[j].xMin, found = false;
        for (var k = 0; k < colX.length; k++) { if (Math.abs(colX[k] - x) <= 12) { found = true; break; } }
        if (!found) { colX.push(x); }
      }
    }
    colX.sort(function (a, b) { return a - b; });
    var rows = [];
    for (i = 0; i < run.length; i++) {
      var cells = [];
      for (j = 0; j < colX.length; j++) { cells.push(''); }
      for (j = 0; j < run[i].segments.length; j++) {
        var sg = run[i].segments[j], best = 0, bestD = Infinity;
        for (var c = 0; c < colX.length; c++) {
          var d = Math.abs(colX[c] - sg.xMin);
          if (d < bestD) { bestD = d; best = c; }
        }
        cells[best] = cells[best] ? (cells[best] + ' ' + sg.text) : sg.text;
      }
      var any = false;
      for (j = 0; j < cells.length; j++) { if (cells[j]) { any = true; break; } }
      if (any) { rows.push(cells); }
    }
    return { type: 'table', rows: rows, text: rows.map(function (r) { return r.join('\t'); }).join('\n') };
  }

  function isHeadingLine(t, height, bodySize) {
    var ratio = height / bodySize;
    if (t.length > 80) { return false; }
    if (SENT_END.test(t) || BULLET_RE.test(t)) { return false; }
    return ratio >= 1.22 || (ratio >= 1.08 && CHAPTER_HINT.test(t));
  }

  function headingLevel(t, height, bodySize) {
    var ratio = height / bodySize;
    if (ratio >= 1.75 || /^第\s*[0-9０-９零〇一二三四五六七八九十百千万两]+\s*[章篇卷部回]/.test(t)) { return 1; }
    if (ratio >= 1.4) { return 2; }
    return 3;
  }

  function linesToBlocks(pages) {
    var sizeStat = [], i, j;
    for (i = 0; i < pages.length; i++) {
      for (j = 0; j < pages[i].lines.length; j++) {
        sizeStat.push({ s: pages[i].lines[j].height, n: pages[i].lines[j].text.length });
      }
    }
    var bodySize = weightedMedian(sizeStat) || 12;
    var blocks = [];
    for (var pi = 0; pi < pages.length; pi++) {
      var lines = pages[pi].lines;
      if (!lines.length) { continue; }
      var pageLeft = Infinity, pageRight = 0;
      for (i = 0; i < lines.length; i++) { pageLeft = Math.min(pageLeft, lines[i].xMin); pageRight = Math.max(pageRight, lines[i].xEnd); }
      var textWidth = Math.max(1, pageRight - pageLeft);
      var open = null;
      var close = function () { if (open) { blocks.push(open); open = null; } };
      for (var idx = 0; idx < lines.length; idx++) {
        var ln = lines[idx];
        var t = ln.text.replace(/\s+/g, ' ').trim();
        if (!t) { continue; }
        if (isTableLikeLine(ln)) {
          var run = [];
          while (idx < lines.length && isTableLikeLine(lines[idx])) { run.push(lines[idx]); idx++; }
          idx--;
          if (run.length >= 2) { close(); blocks.push(buildTableBlock(run)); continue; }
          var one = run[0];
          if (!one) { continue; }
          if (isHeadingLine(one.text, one.height, bodySize)) {
            close();
            blocks.push({ type: 'h', level: headingLevel(one.text, one.height, bodySize), text: one.text });
          } else if (open && !SENT_END.test(open.text) && open.endsNearRight) {
            open.text = joinPdfText(open.text, one.text);
            open.endsNearRight = (one.xEnd - pageLeft) >= textWidth * 0.8;
          } else {
            close();
            open = { type: 'p', text: one.text, endsNearRight: (one.xEnd - pageLeft) >= textWidth * 0.8 };
          }
          continue;
        }
        if (isHeadingLine(t, ln.height, bodySize)) {
          close();
          blocks.push({ type: 'h', level: headingLevel(t, ln.height, bodySize), text: t });
          continue;
        }
        var isBullet = BULLET_RE.test(t);
        var isOrdered = !isBullet && ORDERED_RE.test(t) && t.length <= 220;
        if (isBullet || isOrdered) {
          close();
          open = {
            type: 'li', ordered: isOrdered,
            text: t.replace(isOrdered ? ORDERED_RE : BULLET_RE, ''),
            endsNearRight: (ln.xEnd - pageLeft) >= textWidth * 0.8
          };
          continue;
        }
        if (open && !SENT_END.test(open.text) && open.endsNearRight) {
          open.text = joinPdfText(open.text, t);
          open.endsNearRight = (ln.xEnd - pageLeft) >= textWidth * 0.8;
          continue;
        }
        close();
        open = { type: 'p', text: t, endsNearRight: (ln.xEnd - pageLeft) >= textWidth * 0.8 };
      }
      close();
    }
    return blocks;
  }

  /* ---------------- 生成 .docx（最小 OOXML） ---------------- */
  function escXml(s) {
    return String(s == null ? '' : s).replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;').replace(/"/g, '&quot;').replace(/'/g, '&apos;');
  }

  function runXml(text, opts) {
    opts = opts || {};
    var rPr = '';
    if (opts.b) { rPr += '<w:b/><w:bCs/>'; }
    if (opts.color) { rPr += '<w:color w:val="' + opts.color + '"/>'; }
    if (opts.size) { rPr += '<w:sz w:val="' + opts.size + '"/><w:szCs w:val="' + opts.size + '"/>'; }
    var rPrXml = rPr ? ('<w:rPr>' + rPr + '</w:rPr>') : '';
    return '<w:r>' + rPrXml + '<w:t xml:space="preserve">' + escXml(text) + '</w:t></w:r>';
  }

  function paraXml(runs, opts) {
    opts = opts || {};
    var pPr = '';
    if (opts.style) { pPr += '<w:pStyle w:val="' + opts.style + '"/>'; }
    if (opts.keepNext) { pPr += '<w:keepNext/>'; }
    if (opts.ind) { pPr += '<w:ind w:left="420" w:hanging="210"/>'; }
    pPr += '<w:spacing w:before="' + (opts.before != null ? opts.before : 0) + '" w:after="' + (opts.after != null ? opts.after : 120) + '" w:line="360" w:lineRule="auto"/>';
    return '<w:p><w:pPr>' + pPr + '</w:pPr>' + runs + '</w:p>';
  }

  function tableXml(rows) {
    var cols = 0, i, j;
    for (i = 0; i < rows.length; i++) { cols = Math.max(cols, rows[i].length); }
    if (!cols) { return ''; }
    var w = Math.floor(9000 / cols);
    var borders = ['top', 'left', 'bottom', 'right', 'insideH', 'insideV'].map(function (s) {
      return '<w:' + s + ' w:val="single" w:sz="4" w:space="0" w:color="dbe2ea"/>';
    }).join('');
    var xml = '<w:tbl><w:tblPr><w:tblW w:w="0" w:type="auto"/><w:tblBorders>' + borders + '</w:tblBorders></w:tblPr><w:tblGrid>';
    for (i = 0; i < cols; i++) { xml += '<w:gridCol w:w="' + w + '"/>'; }
    xml += '</w:tblGrid>';
    for (i = 0; i < rows.length; i++) {
      xml += '<w:tr>';
      for (j = 0; j < cols; j++) {
        var cell = rows[i][j] || '';
        var shade = i === 0 ? '<w:shd w:val="clear" w:color="auto" w:fill="f1f5f9"/>' : '';
        var runs = runXml(cell || ' ', i === 0 ? { b: true } : {});
        xml += '<w:tc><w:tcPr><w:tcW w:w="' + w + '" w:type="dxa"/>' + shade + '</w:tcPr><w:p><w:pPr><w:spacing w:before="40" w:after="40"/></w:pPr>' + runs + '</w:p></w:tc>';
      }
      xml += '</w:tr>';
    }
    xml += '</w:tbl>';
    return xml;
  }

  function blocksToBody(blocks) {
    var out = '', i;
    for (i = 0; i < blocks.length; i++) {
      var b = blocks[i];
      if (b.type === 'h') {
        var lvl = b.level || 1;
        var sizes = { 1: 48, 2: 36, 3: 30 };
        out += paraXml(runXml(b.text, { b: true, size: sizes[lvl] || 30, color: '0f172a' }),
          { style: 'Heading' + lvl, keepNext: true, before: lvl <= 2 ? 360 : 240, after: 140 });
      } else if (b.type === 'li') {
        var num = 1;
        // 连续有序列表项：向上回看计数
        if (b.ordered) {
          for (var k = i - 1; k >= 0 && blocks[k].type === 'li' && blocks[k].ordered; k--) { num++; }
        }
        var prefix = b.ordered ? (num + '. ') : '• ';
        out += paraXml(runXml(prefix + b.text, {}), { ind: true, after: 80 });
      } else if (b.type === 'table') {
        out += tableXml(b.rows);
        out += paraXml('', { after: 60 });
      } else {
        out += paraXml(runXml(b.text, {}), { after: 120 });
      }
    }
    return out;
  }

  var NS_W = 'http://schemas.openxmlformats.org/wordprocessingml/2006/main';
  var NS_R = 'http://schemas.openxmlformats.org/officeDocument/2006/relationships';

  function buildDocx(title, bodyXml) {
    var zip = new JSZip();
    zip.file('[Content_Types].xml',
      '<?xml version="1.0" encoding="UTF-8" standalone="yes"?>' +
      '<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">' +
      '<Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>' +
      '<Default Extension="xml" ContentType="application/xml"/>' +
      '<Override PartName="/word/document.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml"/>' +
      '<Override PartName="/word/styles.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.styles+xml"/>' +
      '<Override PartName="/docProps/core.xml" ContentType="application/vnd.openxmlformats-package.core-properties+xml"/>' +
      '</Types>');
    zip.file('_rels/.rels',
      '<?xml version="1.0" encoding="UTF-8" standalone="yes"?>' +
      '<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">' +
      '<Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="word/document.xml"/>' +
      '<Relationship Id="rId2" Type="http://schemas.openxmlformats.org/package/2006/relationships/metadata/core-properties" Target="docProps/core.xml"/>' +
      '</Relationships>');
    var now = new Date().toISOString().replace(/\.\d+Z$/, 'Z');
    zip.file('docProps/core.xml',
      '<?xml version="1.0" encoding="UTF-8" standalone="yes"?>' +
      '<cp:coreProperties xmlns:cp="http://schemas.openxmlformats.org/package/2006/metadata/core-properties" xmlns:dc="http://purl.org/dc/elements/1.1/" xmlns:dcterms="http://purl.org/dc/terms/" xmlns:dcmitype="http://purl.org/dc/dcmitype/" xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance">' +
      '<dc:title>' + escXml(title || '文档') + '</dc:title><dc:creator>rainNote</dc:creator><cp:lastModifiedBy>rainNote</cp:lastModifiedBy>' +
      '<dcterms:created xsi:type="dcterms:W3CDTF">' + now + '</dcterms:created><dcterms:modified xsi:type="dcterms:W3CDTF">' + now + '</dcterms:modified></cp:coreProperties>');
    zip.file('word/styles.xml',
      '<?xml version="1.0" encoding="UTF-8" standalone="yes"?>' +
      '<w:styles xmlns:w="' + NS_W + '"><w:docDefaults><w:rPrDefault><w:rPr>' +
      '<w:rFonts w:ascii="Microsoft YaHei" w:eastAsia="Microsoft YaHei" w:hAnsi="Microsoft YaHei" w:cs="Microsoft YaHei"/>' +
      '<w:sz w:val="22"/><w:szCs w:val="22"/></w:rPr></w:rPrDefault>' +
      '<w:pPrDefault><w:pPr><w:spacing w:after="120" w:line="360" w:lineRule="auto"/></w:pPr></w:pPrDefault></w:docDefaults>' +
      '<w:style w:type="paragraph" w:default="1" w:styleId="Normal"><w:name w:val="Normal"/></w:style>' +
      '<w:style w:type="paragraph" w:styleId="Heading1"><w:name w:val="heading 1"/><w:basedOn w:val="Normal"/><w:next w:val="Normal"/><w:qFormat/><w:pPr><w:outlineLvl w:val="0"/></w:pPr><w:rPr><w:b/><w:sz w:val="48"/></w:rPr></w:style>' +
      '<w:style w:type="paragraph" w:styleId="Heading2"><w:name w:val="heading 2"/><w:basedOn w:val="Normal"/><w:next w:val="Normal"/><w:qFormat/><w:pPr><w:outlineLvl w:val="1"/></w:pPr><w:rPr><w:b/><w:sz w:val="36"/></w:rPr></w:style>' +
      '<w:style w:type="paragraph" w:styleId="Heading3"><w:name w:val="heading 3"/><w:basedOn w:val="Normal"/><w:next w:val="Normal"/><w:qFormat/><w:pPr><w:outlineLvl w:val="2"/></w:pPr><w:rPr><w:b/><w:sz w:val="30"/></w:rPr></w:style>' +
      '</w:styles>');
    zip.file('word/_rels/document.xml.rels',
      '<?xml version="1.0" encoding="UTF-8" standalone="yes"?>' +
      '<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">' +
      '<Relationship Id="rIdStyles" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles" Target="styles.xml"/>' +
      '</Relationships>');
    var docXml = '<?xml version="1.0" encoding="UTF-8" standalone="yes"?>' +
      '<w:document xmlns:w="' + NS_W + '" xmlns:r="' + NS_R + '"><w:body>' + bodyXml +
      '<w:sectPr><w:pgSz w:w="11906" w:h="16838"/><w:pgMar w:top="1440" w:right="1440" w:bottom="1440" w:left="1440" w:header="851" w:footer="992" w:gutter="0"/></w:sectPr>' +
      '</w:body></w:document>';
    zip.file('word/document.xml', docXml);
    return zip.generateAsync({ type: 'base64', compression: 'DEFLATE', compressionOptions: { level: 6 } });
  }

  /* ---------------- 主流程 ---------------- */
  function setStatus(t, s) {
    if (titleEl && t) { titleEl.textContent = t; }
    if (textEl && s) { textEl.textContent = s; }
  }

  function boot() {
    var fileName = getName();
    var title = stripExt(fileName) || 'PDF 文档';
    if (!window.pdfjsLib) { fail('缺少 PDF 解析组件'); return; }
    if (!window.JSZip) { fail('缺少文档打包组件'); return; }
    try { window.pdfjsLib.GlobalWorkerOptions.workerSrc = '/js/pdf.worker.min.js'; } catch (e) { /* 忽略 */ }

    fetch('/file', { cache: 'no-store' }).then(function (resp) {
      if (!resp.ok) { throw new Error('无法读取文件（HTTP ' + resp.status + '）'); }
      return resp.arrayBuffer();
    }).then(function (buf) {
      return window.pdfjsLib.getDocument({
        data: new Uint8Array(buf),
        cMapUrl: '/js/cmaps/',
        cMapPacked: true,
        useSystemFonts: true,
        disableFontFace: true,
        isEvalSupported: false,
        verbosity: 0
      }).promise;
    }).then(function (doc) {
      var pages = [], totalChars = 0;
      function step(p) {
        if (p > doc.numPages) { return Promise.resolve(); }
        if (doc.numPages > 1) { setStatus('正在转换为 Word…', '正在提取文字 ' + p + ' / ' + doc.numPages + ' 页'); }
        return doc.getPage(p).then(function (page) {
          return page.getTextContent().then(function (tc) {
            var lines = buildPageLines(tc.items || []);
            var w = page.view ? Math.abs(page.view[2] - page.view[0]) : 595;
            pages.push({ page: p, width: w, lines: lines });
            for (var i = 0; i < lines.length; i++) { totalChars += lines[i].text.length; }
            return step(p + 1);
          });
        });
      }
      return step(1).then(function () { return { pages: pages, totalChars: totalChars, numPages: doc.numPages }; });
    }).then(function (res) {
      if (!res.totalChars || res.totalChars < 5) {
        throw new Error('未能从 PDF 中提取到文字内容（可能是扫描版 / 纯图片 PDF，需要先做 OCR 识别）');
      }
      var blocks = linesToBlocks(res.pages);
      if (!blocks.length) { throw new Error('未能从 PDF 中提取到可编辑的段落'); }
      var bodyXml = blocksToBody(blocks);
      setStatus('正在生成 Word 文档…', '共 ' + res.numPages + ' 页，' + res.totalChars + ' 字');
      return buildDocx(title, bodyXml).then(function (b64) {
        window.__mojiResult = { pages: res.numPages, chars: res.totalChars, blocks: blocks.length };
        if (statusEl) { statusEl.classList.add('ok'); }
        setStatus('已生成 Word 文档', '正在保存…');
        var b = bridge();
        if (b && b.onDocx) { b.onDocx(b64, title); }
      });
    }).catch(function (e) {
      var msg = (e && e.name === 'PasswordException') ? 'PDF 已加密，无法转换' : (e && e.message ? e.message : String(e));
      fail(msg);
    });
  }

  if (document.readyState === 'loading') {
    document.addEventListener('DOMContentLoaded', boot);
  } else {
    boot();
  }
})();
