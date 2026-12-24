/* rainNote · 阅读模式脚本（小说阅读器风格：舒适排版 / 主题 / 字号 / 行距 / 进度记忆） */
(function () {
  'use strict';

  var scroller = document.getElementById('scroller');
  var contentEl = document.getElementById('content');
  var titleBar = document.getElementById('rTitle');
  var fsVal = document.getElementById('rFs');
  var progressEl = document.getElementById('rProgress');
  var btnLh = document.getElementById('btnLh');
  var btnIndent = document.getElementById('btnIndent');
  var btnFontUp = document.getElementById('btnFontUp');
  var btnFontDown = document.getElementById('btnFontDown');

  var q = new URLSearchParams(location.search);
  var fileKey = q.get('file') || '';
  var restore = q.get('restore') !== '0';
  var docTitle = q.get('name') || '';
  var bridge = window.MojiReader || null;

  var LH_STEPS = [1.6, 1.75, 1.9, 2.1, 2.3];
  var FS_MIN = 14, FS_MAX = 34;
  var state = { fs: 20, lh: 1.9, theme: 'paper', indent: true };
  var paragraphs = [];
  var chapters = [];
  var lastPct = -1;

  function lsGet(k, def) {
    try { var v = localStorage.getItem(k); return v == null ? def : v; } catch (e) { return def; }
  }
  function lsSet(k, v) { try { localStorage.setItem(k, String(v)); } catch (e) { /* 忽略 */ } }

  /* ---------------- 设置：读取 / 应用 ---------------- */
  function loadSettings() {
    var fs = parseInt(lsGet('rn_reader_fs', '20'), 10);
    state.fs = isNaN(fs) ? 20 : Math.max(FS_MIN, Math.min(FS_MAX, fs));
    var lh = parseFloat(lsGet('rn_reader_lh', '1.9'));
    state.lh = isNaN(lh) ? 1.9 : lh;
    var th = lsGet('rn_reader_theme', 'paper');
    state.theme = /^(paper|day|sepia|green|dark)$/.test(th) ? th : 'paper';
    state.indent = lsGet('rn_reader_indent', '1') !== '0';
  }

  function applySettings() {
    document.documentElement.style.setProperty('--fs', state.fs + 'px');
    document.documentElement.style.setProperty('--lh', String(state.lh));
    document.body.setAttribute('data-theme', state.theme);
    document.body.classList.toggle('no-indent', !state.indent);
    fsVal.textContent = String(state.fs);
    btnLh.textContent = '行距 ' + state.lh;
    btnIndent.classList.toggle('on', state.indent);
    var themes = document.querySelectorAll('.r-theme');
    for (var i = 0; i < themes.length; i++) {
      themes[i].classList.toggle('on', themes[i].getAttribute('data-theme') === state.theme);
    }
  }

  /* ---------------- 文本 → 段落 ---------------- */
  function isChapterTitle(line) {
    if (/^第\s*[0-9０-９零〇一二三四五六七八九十百千万两]+\s*[章节回卷集篇部幕]/.test(line)) { return true; }
    if (/^(序章|序言|序幕|楔子|引子|前言|尾声|后记|番外)(\s|$|[：:、·—-])/.test(line)) { return true; }
    if (/^Chapter\s+[0-9IVXLC]+/i.test(line)) { return true; }
    return false;
  }

  function buildParagraphs(text) {
    paragraphs = [];
    chapters = [];
    var raw = String(text == null ? '' : text);
    if (raw.charCodeAt(0) === 0xFEFF) { raw = raw.slice(1); }
    raw = raw.replace(/\r\n?/g, '\n').replace(/\t/g, '    ');
    var lines = raw.split('\n');
    for (var i = 0; i < lines.length; i++) {
      var line = lines[i].replace(/^[\s\u3000]+/, '').replace(/\s+$/, '');
      if (!line) { continue; }
      // 过滤整行都是分隔符的占位行
      if (/^[-=_*#~·—\s]{3,}$/.test(line)) { continue; }
      var ch = isChapterTitle(line);
      if (ch) { chapters.push(paragraphs.length); }
      paragraphs.push({ text: line, chapter: ch });
    }
  }

  function renderContent() {
    contentEl.innerHTML = '';
    if (!paragraphs.length) {
      var em = document.createElement('p');
      em.className = 'r-empty';
      em.textContent = '（这个文件没有可显示的文本内容）';
      contentEl.appendChild(em);
      return;
    }
    var frag = document.createDocumentFragment();
    for (var i = 0; i < paragraphs.length; i++) {
      var p = document.createElement('p');
      if (paragraphs[i].chapter) {
        p.className = 'r-chapter';
        p.setAttribute('data-ch', String(chapters.indexOf(i)));
      }
      p.textContent = paragraphs[i].text;
      frag.appendChild(p);
    }
    contentEl.appendChild(frag);
  }

  /* ---------------- 进度 ---------------- */
  function calcPct() {
    var max = scroller.scrollHeight - scroller.clientHeight;
    if (max <= 0) { return 100; }
    var p = Math.round(scroller.scrollTop / max * 100);
    return Math.max(0, Math.min(100, p));
  }

  function updateProgressUI() {
    var pct = calcPct();
    progressEl.textContent = pct + '%';
    if (pct !== lastPct) {
      lastPct = pct;
      if (bridge && typeof bridge.onProgress === 'function') {
        try { bridge.onProgress(pct); } catch (e) { /* 忽略桥接异常 */ }
      }
    }
  }

  var saveTimer = null;
  var restoring = false;   // 恢复位置期间不写回，避免把未稳定布局下的临时位置覆盖已保存进度
  function saveProgress(immediate) {
    if (!fileKey || restoring) { return; }
    var doSave = function () {
      try { lsSet('rn_reader_pos:' + fileKey, String(scroller.scrollTop)); } catch (e) { /* 忽略 */ }
    };
    if (immediate) { doSave(); return; }
    if (saveTimer) { clearTimeout(saveTimer); }
    saveTimer = setTimeout(doSave, 260);
  }

  function restoreProgress() {
    if (!restore || !fileKey) { return; }
    var pos = parseFloat(lsGet('rn_reader_pos:' + fileKey, '0'));
    if (isNaN(pos) || pos <= 0) { return; }
    restoring = true;
    // 布局 / 字体 / 安全区稳定后再恢复（先粗对齐，位置变化时再精确对齐一次）
    var apply = function () {
      var max = scroller.scrollHeight - scroller.clientHeight;
      if (max > 0) { scroller.scrollTop = Math.min(pos, max); }
      updateProgressUI();
    };
    setTimeout(apply, 80);
    setTimeout(function () {
      if (Math.abs(scroller.scrollTop - Math.min(pos, Math.max(0, scroller.scrollHeight - scroller.clientHeight))) > 8) {
        apply();
      }
      lastPct = calcPct();
      restoring = false;
      saveProgress(true);
    }, 450);
  }

  /* ---------------- 事件 ---------------- */
  function bind() {
    document.getElementById('btnClose').addEventListener('click', function () {
      saveProgress(true);
      if (bridge && typeof bridge.onClose === 'function') {
        try { bridge.onClose(); return; } catch (e) { /* 忽略 */ }
      }
      window.close();
    });

    btnFontDown.addEventListener('click', function () {
      state.fs = Math.max(FS_MIN, state.fs - 1);
      lsSet('rn_reader_fs', state.fs);
      applySettings();
      updateProgressUI();
    });
    btnFontUp.addEventListener('click', function () {
      state.fs = Math.min(FS_MAX, state.fs + 1);
      lsSet('rn_reader_fs', state.fs);
      applySettings();
      updateProgressUI();
    });
    btnLh.addEventListener('click', function () {
      var idx = LH_STEPS.indexOf(state.lh);
      state.lh = LH_STEPS[(idx + 1) % LH_STEPS.length];
      lsSet('rn_reader_lh', state.lh);
      applySettings();
      updateProgressUI();
    });
    btnIndent.addEventListener('click', function () {
      state.indent = !state.indent;
      lsSet('rn_reader_indent', state.indent ? '1' : '0');
      applySettings();
    });

    var themes = document.querySelectorAll('.r-theme');
    for (var i = 0; i < themes.length; i++) {
      themes[i].addEventListener('click', function () {
        state.theme = this.getAttribute('data-theme');
        lsSet('rn_reader_theme', state.theme);
        applySettings();
      });
    }

    // 点正文切换沉浸（隐藏 / 显示上下栏）
    var tapTimer = null;
    contentEl.addEventListener('click', function () {
      var sel = window.getSelection ? String(window.getSelection()) : '';
      if (sel && sel.length > 0) { return; }
      if (tapTimer) { clearTimeout(tapTimer); }
      tapTimer = setTimeout(function () {
        document.body.classList.toggle('immersive');
      }, 30);
    });

    // 滚动：进度百分比节流刷新（不用 rAF，避免后台/隐藏窗口被节流），位置防抖保存
    var lastUi = 0;
    var uiTimer = null;
    scroller.addEventListener('scroll', function () {
      var now = Date.now();
      if (now - lastUi > 120) {
        lastUi = now;
        if (uiTimer) { clearTimeout(uiTimer); uiTimer = null; }
        updateProgressUI();
      } else if (!uiTimer) {
        uiTimer = setTimeout(function () {
          uiTimer = null;
          lastUi = Date.now();
          updateProgressUI();
        }, 140);
      }
      saveProgress(false);
    }, { passive: true });

    window.addEventListener('resize', function () {
      updateProgressUI();
    });
    window.addEventListener('pagehide', function () { saveProgress(true); });
    document.addEventListener('visibilitychange', function () {
      if (document.hidden) { saveProgress(true); }
    });
  }

  /* ---------------- 启动 ---------------- */
  function fail(msg) {
    contentEl.innerHTML = '';
    var p = document.createElement('p');
    p.className = 'r-error';
    p.textContent = msg || '读取失败';
    contentEl.appendChild(p);
  }

  function boot() {
    if (docTitle) { titleBar.textContent = docTitle; document.title = docTitle + ' · 阅读模式'; }
    loadSettings();
    applySettings();
    bind();

    var url = location.origin + '/reader';
    fetch(url).then(function (r) {
      if (!r.ok) { throw new Error('读取失败 (' + r.status + ')'); }
      return r.text();
    }).then(function (text) {
      buildParagraphs(text);
      renderContent();
      restoreProgress();
      updateProgressUI();
      // 供自动化测试读取
      window.__readerState = function () {
        return {
          title: docTitle,
          paragraphs: paragraphs.length,
          chapters: chapters.length,
          pct: calcPct(),
          theme: state.theme,
          fs: state.fs,
          lh: state.lh,
          indent: state.indent,
          scrollTop: Math.round(scroller.scrollTop),
          scrollHeight: scroller.scrollHeight
        };
      };
      if (bridge && typeof bridge.onReady === 'function') {
        try { bridge.onReady(); } catch (e) { /* 忽略 */ }
      }
    }).catch(function (e) {
      fail('无法读取文本：' + (e && e.message ? e.message : '未知错误'));
    });
  }

  if (document.readyState === 'loading') {
    document.addEventListener('DOMContentLoaded', boot);
  } else {
    boot();
  }
})();
