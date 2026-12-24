/* rainNote · 移动端富文本编辑页（WebView contenteditable） */
(function () {
  'use strict';

  var doc = document.getElementById('rich');
  var scroller = document.getElementById('scroller');
  var statEl = document.getElementById('stat');
  var previewBar = document.getElementById('previewBar');
  var palette = document.getElementById('palette');
  var linkPanel = document.getElementById('linkPanel');
  var bridge = (typeof window.mojiRich !== 'undefined' && window.mojiRich) ? window.mojiRich : null;

  var previewing = false;
  var savedRange = null;
  var statTimer = null;
  var changeTimer = null;
  var userEdited = false;

  /* ------------------------ 与原生桥接（容错） ------------------------ */
  function callBridge(name, args) {
    if (!bridge || typeof bridge[name] !== 'function') { return undefined; }
    try { return bridge[name].apply(bridge, args || []); } catch (e) { return undefined; }
  }

  function plainText() {
    return (doc.innerText || doc.textContent || '').replace(/\u200b/g, '');
  }

  function wordCount() {
    return plainText().replace(/\s+/g, '').length;
  }

  function notifyChanged() {
    if (changeTimer) { clearTimeout(changeTimer); changeTimer = null; }
    callBridge('onChanged', [serializeHtml(), wordCount()]);
  }

  function updateStat() {
    if (statTimer) { clearTimeout(statTimer); }
    statTimer = setTimeout(function () {
      statTimer = null;
      var t = plainText();
      var chars = t.replace(/\s+/g, '').length;
      var lines = t.length === 0 ? 0 : t.split('\n').length;
      statEl.textContent = chars + ' 字 · ' + lines + ' 行';
    }, 80);
  }

  function syncEmpty() {
    var html = doc.innerHTML || '';
    var text = plainText().trim();
    var hasMedia = !!doc.querySelector('img,table,hr,video');
    if (text.length === 0 && !hasMedia && html.replace(/<br\s*\/?>/gi, '').trim().length === 0) {
      doc.classList.add('empty');
    } else {
      doc.classList.remove('empty');
    }
  }

  function onInput() {
    userEdited = true;
    syncEmpty();
    updateStat();
    notifyChanged();
  }

  /* ------------------------ 选区记忆 ------------------------ */
  function rangeInDoc() {
    var sel = window.getSelection();
    if (!sel || sel.rangeCount === 0) { return null; }
    var r = sel.getRangeAt(0);
    if (!doc.contains(r.commonAncestorContainer)) { return null; }
    return r.cloneRange();
  }

  document.addEventListener('selectionchange', function () {
    var r = rangeInDoc();
    if (r && !previewing) { savedRange = r; }
  });

  function restoreSelection() {
    doc.focus();
    // 当前活动选区还在编辑区内时直接沿用，避免丢失最新选区
    var live = rangeInDoc();
    if (live) { savedRange = live.cloneRange(); return; }
    if (!savedRange) { return; }
    try {
      var sel = window.getSelection();
      sel.removeAllRanges();
      sel.addRange(savedRange);
    } catch (e) { /* 忽略 */ }
  }

  function placeCaretAtEnd() {
    doc.focus();
    try {
      var sel = window.getSelection();
      var r = document.createRange();
      r.selectNodeContents(doc);
      r.collapse(false);
      sel.removeAllRanges();
      sel.addRange(r);
      savedRange = r.cloneRange();
    } catch (e) { /* 忽略 */ }
  }

  function insertNodeAtCaret(node) {
    restoreSelection();
    doc.focus();
    var sel = window.getSelection();
    var r = null;
    try { r = rangeInDoc(); } catch (e) { r = null; }
    if (!r) {
      var range = document.createRange();
      range.selectNodeContents(doc);
      range.collapse(false);
      r = range;
    }
    r.deleteContents();
    r.insertNode(node);
    // 光标移到插入节点之后
    var after = document.createRange();
    after.setStartAfter(node);
    after.collapse(true);
    try {
      sel.removeAllRanges();
      sel.addRange(after);
      savedRange = after.cloneRange();
    } catch (e) { /* 忽略 */ }
    onInput();
  }

  /* ------------------------ 格式化命令 ------------------------ */
  function exec(cmd, val) {
    if (previewing) { return; }
    restoreSelection();
    try { document.execCommand('styleWithCSS', false, true); } catch (e) { /* 忽略 */ }
    try { document.execCommand(cmd, false, val == null ? null : val); } catch (e) { /* 忽略 */ }
    savedRange = rangeInDoc() || savedRange;
    onInput();
  }

  function currentFontSize() {
    var sel = window.getSelection();
    if (!sel || sel.rangeCount === 0) { return 15; }
    var node = sel.getRangeAt(0).startContainer;
    var el = node && node.nodeType === 1 ? node : (node ? node.parentElement : null);
    if (!el || !doc.contains(el)) { return 15; }
    return parseFloat(window.getComputedStyle(el).fontSize) || 15;
  }

  function changeFontSize(delta) {
    if (previewing) { return; }
    restoreSelection();
    var sel = window.getSelection();
    if (!sel || sel.rangeCount === 0 || sel.isCollapsed) {
      callBridge('toast', ['请先选中要调整的文字']);
      return;
    }
    var cur = currentFontSize();
    var next = Math.max(10, Math.min(40, Math.round(cur + delta)));
    try { document.execCommand('styleWithCSS', false, true); } catch (e) { /* 忽略 */ }
    var ok = false;
    try { ok = document.execCommand('fontSize', false, '7'); } catch (e) { ok = false; }
    if (!ok) { return; }
    var fonts = doc.querySelectorAll('font[size="7"]');
    for (var i = 0; i < fonts.length; i++) {
      var f = fonts[i];
      var span = document.createElement('span');
      span.style.fontSize = next + 'px';
      while (f.firstChild) { span.appendChild(f.firstChild); }
      f.parentNode.replaceChild(span, f);
    }
    savedRange = rangeInDoc() || savedRange;
    onInput();
  }

  function insertTable() {
    if (previewing) { return; }
    var wrap = document.createElement('div');
    var rows = 3, cols = 3;
    for (var r = 0; r < rows; r++) {
      var tr = document.createElement('tr');
      for (var c = 0; c < cols; c++) {
        var cell = document.createElement(r === 0 ? 'th' : 'td');
        cell.innerHTML = '<br>';
        tr.appendChild(cell);
      }
      wrap.appendChild(tr);
    }
    var table = document.createElement('table');
    while (wrap.firstChild) { table.appendChild(wrap.firstChild); }
    insertNodeAtCaret(table);
    var p = document.createElement('p');
    p.innerHTML = '<br>';
    table.parentNode.insertBefore(p, table.nextSibling);
    try {
      var range = document.createRange();
      range.selectNodeContents(table.querySelector('th'));
      range.collapse(true);
      var sel = window.getSelection();
      sel.removeAllRanges();
      sel.addRange(range);
      savedRange = range.cloneRange();
    } catch (e) { /* 忽略 */ }
  }

  function insertHr() {
    if (previewing) { return; }
    var hr = document.createElement('hr');
    insertNodeAtCaret(hr);
    var p = document.createElement('p');
    p.innerHTML = '<br>';
    hr.parentNode.insertBefore(p, hr.nextSibling);
  }

  function clearFormat() {
    if (previewing) { return; }
    restoreSelection();
    try { document.execCommand('removeFormat', false, null); } catch (e) { /* 忽略 */ }
    try { document.execCommand('formatBlock', false, 'p'); } catch (e) { /* 忽略 */ }
    savedRange = rangeInDoc() || savedRange;
    onInput();
  }

  function insertImageUrl(url) {
    if (!url) { return; }
    if (previewing) { togglePreview(); }
    var img = document.createElement('img');
    // 记录相对路径，换端口后仍可显示
    var m = String(url).match(/\/img\/([^\/?#]+)/);
    img.alt = '';
    if (m) {
      img.setAttribute('data-img', '/img/' + m[1]);
      img.setAttribute('src', '/img/' + m[1]);
    } else {
      img.setAttribute('src', url);
    }
    insertNodeAtCaret(img);
    var p = document.createElement('p');
    p.innerHTML = '<br>';
    img.parentNode.insertBefore(p, img.nextSibling);
    scroller.scrollTop = img.offsetTop - 60;
    onInput();
  }

  /* ------------------------ 面板：颜色 / 链接 ------------------------ */
  function hidePanels() {
    palette.hidden = true;
    linkPanel.hidden = true;
  }

  function openPalette() {
    linkPanel.hidden = true;
    var opening = palette.hidden;
    if (opening) { savedRange = rangeInDoc() || savedRange; }
    palette.hidden = !opening;
  }

  function openLinkPanel() {
    palette.hidden = true;
    var opening = linkPanel.hidden;
    if (opening) { savedRange = rangeInDoc() || savedRange; }
    linkPanel.hidden = !opening;
    if (opening) {
      document.getElementById('linkUrl').value = '';
      document.getElementById('linkText').value = '';
      setTimeout(function () {
        try { document.getElementById('linkUrl').focus(); } catch (e) { /* 忽略 */ }
      }, 30);
    }
  }

  function applyLink() {
    var url = (document.getElementById('linkUrl').value || '').trim();
    var text = (document.getElementById('linkText').value || '').trim();
    if (!url) { callBridge('toast', ['请输入链接地址']); return; }
    if (!/^[a-zA-Z][a-zA-Z0-9+.-]*:/.test(url)) { url = 'https://' + url; }
    hidePanels();
    restoreSelection();
    doc.focus();
    var sel = window.getSelection();
    if (text.length > 0) {
      var a = document.createElement('a');
      a.href = url;
      a.textContent = text;
      insertNodeAtCaret(a);
    } else {
      var r = rangeInDoc();
      if (r && !r.collapsed) {
        try { document.execCommand('createLink', false, url); } catch (e) { /* 忽略 */ }
      } else {
        var a2 = document.createElement('a');
        a2.href = url;
        a2.textContent = url;
        insertNodeAtCaret(a2);
      }
      onInput();
    }
  }

  /* ------------------------ 预览 ------------------------ */
  function togglePreview(force) {
    var next = (typeof force === 'boolean') ? force : !previewing;
    if (next === previewing) { return; }
    previewing = next;
    if (previewing) {
      hidePanels();
      savedRange = rangeInDoc() || savedRange;
      doc.setAttribute('contenteditable', 'false');
      document.body.classList.add('previewing');
      previewBar.hidden = false;
      try { window.getSelection().removeAllRanges(); } catch (e) { /* 忽略 */ }
    } else {
      doc.setAttribute('contenteditable', 'true');
      document.body.classList.remove('previewing');
      previewBar.hidden = true;
      try { doc.blur(); doc.focus(); } catch (e) { /* 忽略 */ }
    }
    callBridge('onPreview', [previewing]);
  }

  /* ------------------------ 工具栏事件 ------------------------ */
  var toolbar = document.getElementById('toolbar');
  toolbar.addEventListener('mousedown', function (e) {
    if (e.target && e.target.closest && e.target.closest('button')) { e.preventDefault(); }
  });
  toolbar.addEventListener('click', function (e) {
    var btn = e.target && e.target.closest ? e.target.closest('button') : null;
    if (!btn) { return; }
    var act = btn.getAttribute('data-act');
    if (act === 'preview') { togglePreview(); return; }
    if (act === 'save') { doSave(); return; }
    if (act === 'image') { callBridge('pickImage', []); return; }
    if (previewing) { callBridge('toast', ['预览模式下不可编辑']); return; }
    switch (act) {
      case 'undo': exec('undo'); break;
      case 'redo': exec('redo'); break;
      case 'bold': exec('bold'); break;
      case 'italic': exec('italic'); break;
      case 'underline': exec('underline'); break;
      case 'strike': exec('strikeThrough'); break;
      case 'size+': changeFontSize(2); break;
      case 'size-': changeFontSize(-2); break;
      case 'color': openPalette(); break;
      case 'h1': exec('formatBlock', '<h1>'); break;
      case 'h2': exec('formatBlock', '<h2>'); break;
      case 'h3': exec('formatBlock', '<h3>'); break;
      case 'p': exec('formatBlock', '<p>'); break;
      case 'ul': exec('insertUnorderedList'); break;
      case 'ol': exec('insertOrderedList'); break;
      case 'quote': exec('formatBlock', '<blockquote>'); break;
      case 'code': exec('formatBlock', '<pre>'); break;
      case 'table': insertTable(); break;
      case 'link': openLinkPanel(); break;
      case 'hr': insertHr(); break;
      case 'clear': clearFormat(); break;
      default: break;
    }
  });

  palette.addEventListener('click', function (e) {
    var sw = e.target;
    if (!sw || !sw.getAttribute || !sw.getAttribute('data-color')) { return; }
    var color = sw.getAttribute('data-color');
    var kind = sw.parentNode.getAttribute('data-kind');
    hidePanels();
    restoreSelection();
    try { document.execCommand('styleWithCSS', false, true); } catch (err) { /* 忽略 */ }
    try {
      if (kind === 'bg') { document.execCommand('hiliteColor', false, color); }
      else { document.execCommand('foreColor', false, color); }
    } catch (err2) { /* 忽略 */ }
    savedRange = rangeInDoc() || savedRange;
    onInput();
  });

  document.getElementById('linkOk').addEventListener('click', applyLink);
  document.getElementById('linkCancel').addEventListener('click', function () { linkPanel.hidden = true; });
  document.getElementById('btnExitPreview').addEventListener('click', function () { togglePreview(false); });

  /* 点空白处关闭面板 */
  document.addEventListener('touchstart', function (e) {
    if (palette.hidden && linkPanel.hidden) { return; }
    var t = e.target;
    if (palette.contains(t) || linkPanel.contains(t)) { return; }
    var actBtn = t && t.closest ? t.closest('button[data-act]') : null;
    if (actBtn) { return; }
    hidePanels();
  }, true);

  /* ------------------------ 编辑区事件 ------------------------ */
  doc.addEventListener('input', onInput);
  doc.addEventListener('focus', function () {
    if (doc.classList.contains('empty')) { doc.classList.remove('empty'); }
  });
  doc.addEventListener('blur', function () {
    savedRange = rangeInDoc() || savedRange;
    syncEmpty();
  });

  doc.addEventListener('paste', function (e) {
    if (previewing) { e.preventDefault(); return; }
    var cd = e.clipboardData;
    if (!cd) { return; }
    var items = cd.items || [];
    for (var i = 0; i < items.length; i++) {
      if (items[i].kind === 'file' && /^image\//.test(items[i].type)) {
        e.preventDefault();
        var file = items[i].getAsFile();
        if (!file) { return; }
        var reader = new FileReader();
        reader.onload = function () {
          var dataUrl = String(reader.result || '');
          var name = callBridge('saveImageDataUrl', [dataUrl]);
          if (name && name.length > 0) {
            var base = location.origin;
            insertImageUrl(base + '/img/' + encodeURIComponent(name));
          } else {
            callBridge('toast', ['图片保存失败']);
          }
        };
        reader.readAsDataURL(file);
        return;
      }
    }
    // 富文本粘贴：只保留文本和基本标签，避免带入脚本/样式
    var html = cd.getData ? cd.getData('text/html') : '';
    if (html && html.length > 0) {
      e.preventDefault();
      var clean = html.replace(/<script[\s\S]*?<\/script>/gi, '')
        .replace(/<style[\s\S]*?<\/style>/gi, '')
        .replace(/<iframe[\s\S]*?<\/iframe>/gi, '')
        .replace(/\son\w+\s*=\s*"[^"]*"/gi, '')
        .replace(/\son\w+\s*=\s*'[^']*'/gi, '')
        .replace(/javascript:/gi, '');
      try { document.execCommand('insertHTML', false, clean); } catch (err) { /* 忽略 */ }
      onInput();
    }
  });

  doc.addEventListener('drop', function (e) {
    if (!e.dataTransfer) { return; }
    var files = e.dataTransfer.files;
    if (files && files.length > 0 && /^image\//.test(files[0].type)) {
      e.preventDefault();
      var reader = new FileReader();
      reader.onload = function () {
        var dataUrl = String(reader.result || '');
        var name = callBridge('saveImageDataUrl', [dataUrl]);
        if (name && name.length > 0) {
          insertImageUrl(location.origin + '/img/' + encodeURIComponent(name));
        }
      };
      reader.readAsDataURL(files[0]);
    }
  });

  /* ------------------------ 保存 ------------------------ */
  /** 输出 HTML：把 /img/<name> 归一化为绝对地址，换端口/重启后仍可显示 */
  function serializeHtml() {
    var clone = doc.cloneNode(true);
    var imgs = clone.querySelectorAll('img');
    for (var i = 0; i < imgs.length; i++) {
      var src = imgs[i].getAttribute('src') || '';
      var m = src.match(/\/img\/([^\/?#]+)/);
      if (m) { imgs[i].setAttribute('src', location.origin + '/img/' + m[1]); }
      imgs[i].removeAttribute('data-img');
    }
    return clone.innerHTML;
  }

  function doSave() {
    if (changeTimer) { clearTimeout(changeTimer); changeTimer = null; }
    syncEmpty();
    callBridge('save', [serializeHtml(), '']);
  }

  /* 页面退到后台/被销毁前再同步一次，避免原生 onPause 保存到旧 HTML（仅用户编辑过才同步） */
  function syncNow() {
    if (!userEdited) { return; }
    syncEmpty();
    try { callBridge('onChanged', [serializeHtml(), wordCount()]); } catch (e) { /* 忽略 */ }
  }
  document.addEventListener('visibilitychange', function () {
    if (document.visibilityState === 'hidden') { syncNow(); }
  });
  window.addEventListener('pagehide', syncNow);
  window.addEventListener('blur', function () { savedRange = rangeInDoc() || savedRange; });

  /* 原生回插图片：window.MojiRichEditor.insertImage('/img/<name>') 或完整地址 */
  window.MojiRichEditor = {
    insertImage: function (url) {
      if (!url) { return; }
      var full;
      if (/^https?:\/\//.test(url)) {
        full = url;
      } else if (url.charAt(0) === '/') {
        full = location.origin + url;
      } else {
        var name = url.replace(/^\/?img\//, '').replace(/^\/+/, '');
        full = location.origin + '/img/' + encodeURIComponent(name);
      }
      insertImageUrl(full);
    },
    getHtml: function () { return doc.innerHTML; },
    getText: function () { return plainText(); },
    focus: function () { placeCaretAtEnd(); },
    setPreview: function (v) { togglePreview(!!v); }
  };

  /* ------------------------ 初始化 ------------------------ */
  function init() {
    var html = callBridge('getInitialHtml', []) || '';
    // 旧数据可能是 Markdown 或空：空内容直接显示占位符
    doc.innerHTML = html;
    // 把内部图片地址统一为相对 /img/，避免换端口/重启后失效
    var imgs = doc.querySelectorAll('img');
    for (var i = 0; i < imgs.length; i++) {
      var src = imgs[i].getAttribute('src') || '';
      var m = src.match(/\/img\/([^\/?#]+)/);
      if (m) { imgs[i].setAttribute('src', '/img/' + m[1]); }
    }
    var t = doc.querySelectorAll('script,iframe,object,embed');
    for (var j = 0; j < t.length; j++) { t[j].parentNode.removeChild(t[j]); }
    syncEmpty();
    updateStat();
    doc.setAttribute('contenteditable', 'true');
    callBridge('onReady', []);
    setTimeout(function () { try { doc.focus(); } catch (e) { /* 忽略 */ } }, 120);
  }

  try { document.execCommand('defaultParagraphSeparator', false, 'p'); } catch (e) { /* 忽略 */ }

  if (document.readyState === 'loading') {
    document.addEventListener('DOMContentLoaded', init);
  } else {
    init();
  }
})();
