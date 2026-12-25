/* Word (.docx) → 结构化文档模型 + 打印排版页面：
 *   1) 用 mammoth 把 docx 转 HTML 显示在页面里（排版预览 / 可打印）
 *   2) 同时把 HTML 抽成结构化模型 window.__mojiDocModel()，Android 端用系统字体
 *      通过 PdfDocument 直接绘制成 PDF（自动保存，不依赖系统打印界面）。
 *   完成后通过 MojiConvert.onReady() 通知 Android 端。 */
(function () {
  'use strict';

  var statusEl = document.getElementById('convStatus');
  var titleEl = document.getElementById('convTitle');
  var textEl = document.getElementById('convText');
  var docEl = document.getElementById('print-doc');

  function bridge() { return (window.MojiConvert && typeof window.MojiConvert === 'object') ? window.MojiConvert : null; }

  function fail(msg) {
    var m = String(msg || '未知错误');
    if (statusEl) {
      statusEl.style.display = '';
      statusEl.classList.add('err');
      statusEl.style.position = 'static';
      statusEl.style.minHeight = '100vh';
    }
    if (titleEl) { titleEl.textContent = '转换失败'; }
    if (textEl) { textEl.textContent = m; }
    try { var b = bridge(); if (b && b.onError) { b.onError(m); } } catch (e) { /* 忽略 */ }
  }

  function getName() {
    try { return new URLSearchParams(location.search).get('name') || ''; } catch (e) { return ''; }
  }

  function waitImages(root) {
    var imgs = Array.prototype.slice.call(root.querySelectorAll ? root.querySelectorAll('img') : []);
    var waits = imgs.map(function (im) {
      if (im.complete) { return Promise.resolve(); }
      return new Promise(function (resolve) { im.onload = resolve; im.onerror = resolve; });
    });
    return Promise.all(waits);
  }

  /* ---------------- HTML → 结构化块模型（供 Android 端 PdfDocument 绘制） ---------------- */
  function inlineText(node) {
    var out = '';
    var kids = node.childNodes || [];
    for (var i = 0; i < kids.length; i++) {
      var k = kids[i];
      if (k.nodeType === 3) {
        out += k.nodeValue;
      } else if (k.nodeType === 1) {
        var tag = k.tagName.toLowerCase();
        if (tag === 'script' || tag === 'style') { continue; }
        if (tag === 'br') { out += '\n'; continue; }
        if (tag === 'img') { continue; }
        out += inlineText(k);
      }
    }
    return out;
  }

  function clean(t) {
    return String(t || '').replace(/[ \t\r\f\v]+/g, ' ').replace(/ *\n */g, '\n').replace(/\n{3,}/g, '\n\n').trim();
  }

  /* 内嵌图片总预算（避免跨桥接回传的 JSON 过大）；单页加载内累计 */
  var IMG_BUDGET = 3500000;

  function pushImage(blocks, im) {
    var src = im.getAttribute('src') || '';
    if (!/^data:image\//i.test(src)) { return; }
    if (src.length > IMG_BUDGET) { return; } // 超出预算的图片跳过，避免桥接参数过大
    IMG_BUDGET -= src.length;
    blocks.push({ t: 'img', data: src });
  }

  function liOwnText(li) {
    var clone = li.cloneNode(true);
    var subs = clone.querySelectorAll('ul,ol');
    for (var s = 0; s < subs.length; s++) {
      if (subs[s].parentNode) { subs[s].parentNode.removeChild(subs[s]); }
    }
    return clean(inlineText(clone));
  }

  function pushList(blocks, listEl, ordered) {
    var children = listEl.children || [];
    for (var i = 0; i < children.length; i++) {
      var li = children[i];
      if (li.tagName.toLowerCase() !== 'li') { continue; }
      var t = liOwnText(li);
      if (t) { blocks.push({ t: 'li', o: ordered, text: t }); }
      // 直接嵌套的子列表
      for (var j = 0; j < li.children.length; j++) {
        var sub = li.children[j];
        var stag = sub.tagName.toLowerCase();
        if (stag === 'ul' || stag === 'ol') { pushList(blocks, sub, stag === 'ol' ? 1 : 0); }
      }
    }
  }

  function buildModel(root) {
    var blocks = [];
    var BLOCK_TAGS = /^(h[1-6]|p|div|section|ul|ol|table|blockquote|pre|figure|article|header|footer|hr)$/;

    function walk(node) {
      var kids = node.childNodes || [];
      for (var i = 0; i < kids.length; i++) {
        var k = kids[i];
        if (k.nodeType === 3) {
          var tx = clean(k.nodeValue);
          if (tx) { blocks.push({ t: 'p', text: tx }); }
          continue;
        }
        if (k.nodeType !== 1) { continue; }
        var tag = k.tagName.toLowerCase();
        if (tag === 'script' || tag === 'style' || tag === 'head' || tag === 'hr') { continue; }
        if (/^h[1-6]$/.test(tag)) {
          var ht = clean(inlineText(k));
          if (ht) { blocks.push({ t: 'h', l: parseInt(tag.charAt(1), 10), text: ht }); }
          continue;
        }
        if (tag === 'ul' || tag === 'ol') {
          pushList(blocks, k, tag === 'ol' ? 1 : 0);
          continue;
        }
        if (tag === 'table') {
          var rows = [];
          var trs = k.querySelectorAll('tr');
          for (var r = 0; r < trs.length; r++) {
            var cells = trs[r].children || [];
            var row = [];
            for (var c = 0; c < cells.length; c++) {
              row.push(clean(inlineText(cells[c])));
            }
            if (row.length) { rows.push(row); }
          }
          if (rows.length) { blocks.push({ t: 'table', rows: rows }); }
          continue;
        }
        if (tag === 'blockquote') {
          var q = clean(inlineText(k));
          if (q) { blocks.push({ t: 'quote', text: q }); }
          continue;
        }
        if (tag === 'pre') {
          var pre = String(k.textContent || '').replace(/\r\n?/g, '\n').replace(/^\n+|\n+$/g, '');
          if (pre) { blocks.push({ t: 'pre', text: pre }); }
          continue;
        }
        if (tag === 'img') {
          pushImage(blocks, k);
          continue;
        }
        if (tag === 'p' || tag === 'div' || tag === 'section' || tag === 'article' || tag === 'header' || tag === 'footer' || tag === 'figure' || tag === 'figcaption') {
          var hasBlockChild = false;
          for (var j = 0; j < k.children.length; j++) {
            if (BLOCK_TAGS.test(k.children[j].tagName.toLowerCase())) { hasBlockChild = true; break; }
          }
          var imgs = Array.prototype.slice.call(k.querySelectorAll('img'));
          if (imgs.length) {
            var rest = clean(inlineText(k));
            if (rest) { blocks.push({ t: 'p', text: rest }); }
            for (var m = 0; m < imgs.length; m++) { pushImage(blocks, imgs[m]); }
            if (!hasBlockChild) { continue; }
          } else if (!hasBlockChild) {
            var pt = clean(inlineText(k));
            if (pt) { blocks.push({ t: 'p', text: pt }); }
            continue;
          }
          if (hasBlockChild) {
            // 容器：递归子块（自身直接文本由子节点文本节点处理）
            walk(k);
          }
          continue;
        }
        walk(k);
      }
    }
    walk(root);
    return { blocks: blocks };
  }

  /* ---------------- 主流程 ---------------- */
  function boot() {
    var name = getName();
    if (name) { document.title = name; }
    fetch('/file', { cache: 'no-store' }).then(function (resp) {
      if (!resp.ok) { throw new Error('无法读取文件（HTTP ' + resp.status + '）'); }
      return resp.arrayBuffer();
    }).then(function (buf) {
      if (!window.mammoth || typeof window.mammoth.convertToHtml !== 'function') {
        throw new Error('缺少 Word 解析组件');
      }
      return window.mammoth.convertToHtml({ arrayBuffer: buf });
    }).then(function (res) {
      var html = (res && res.value) ? String(res.value) : '';
      if (!html.trim()) { throw new Error('Word 文档中没有可转换为 PDF 的内容'); }
      docEl.innerHTML = html;
      var imgs = Array.prototype.slice.call(docEl.querySelectorAll('img'));
      imgs.forEach(function (im) { im.style.maxWidth = '100%'; });
      var model = buildModel(docEl);
      if (!model.blocks.length) { throw new Error('Word 文档中没有可转换为 PDF 的内容'); }
      window.__mojiModel = model;
      return waitImages(docEl).then(function () {
        var fonts = (document.fonts && document.fonts.ready) ? document.fonts.ready : Promise.resolve();
        return fonts.catch(function () {});
      }).then(function () {
        return new Promise(function (r) { setTimeout(r, 100); });
      });
    }).then(function () {
      if (statusEl) { statusEl.style.display = 'none'; }
      window.__mojiReady = true;
      var b = bridge();
      if (b && b.onReady) { b.onReady(); }
    }).catch(function (e) {
      fail(e && e.message ? e.message : String(e));
    });
  }

  /* 结构化模型（Android 端 evaluateJavascript 读取） */
  window.__mojiDocModel = function () {
    return window.__mojiModel || { blocks: [] };
  };

  /* 供 Android 端在绘制失败时回退为「纯文字 PDF」 */
  window.__mojiPlainText = function () {
    try { return (docEl.innerText || '').replace(/\n{3,}/g, '\n\n').trim(); } catch (e) { return ''; }
  };

  if (document.readyState === 'loading') {
    document.addEventListener('DOMContentLoaded', boot);
  } else {
    boot();
  }
})();
