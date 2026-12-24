/* rainNote · 编辑页实时预览（支持 Markdown 与富文本 HTML） */
(function () {
  'use strict';
  var el = document.getElementById('preview');
  var lastLen = 0;

  function wrapImages(root) {
    var imgs = root.querySelectorAll('img');
    for (var i = 0; i < imgs.length; i++) {
      imgs[i].addEventListener('error', function () {
        if (!this.dataset.failed) {
          this.dataset.failed = '1';
          this.style.display = 'none';
        }
      });
    }
  }

  function render(text) {
    try {
      window.MojiMd.render(el, text || '');
      wrapImages(el);
    } catch (e) {
      el.innerHTML = '<p style="color:#DC2626">预览出错：' + String(e.message || e) + '</p>';
    }
  }

  function renderHtml(html) {
    try {
      var clean = String(html || '')
        .replace(/<script[\s\S]*?<\/script>/gi, '')
        .replace(/<style[\s\S]*?<\/style>/gi, '')
        .replace(/<iframe[\s\S]*?<\/iframe>/gi, '')
        .replace(/\son\w+\s*=\s*"[^"]*"/gi, '')
        .replace(/\son\w+\s*=\s*'[^']*'/gi, '')
        .replace(/javascript:/gi, '');
      el.innerHTML = '<div class="md-body rich-body-html">' + clean + '</div>';
      wrapImages(el);
    } catch (e) {
      el.innerHTML = '<p style="color:#DC2626">预览出错：' + String(e.message || e) + '</p>';
    }
  }

  if (typeof window.MojiBridge !== 'undefined' && window.MojiBridge && window.MojiBridge.onReady) {
    try { window.MojiBridge.onReady(); } catch (e) { /* 兼容旧桥接，忽略 */ }
  }

  window.MojiPreview = {
    set: function (text, format) {
      lastLen = (text || '').length;
      if (format === 'html') { renderHtml(text); } else { render(text); }
    },
    setHtml: function (html) { lastLen = (html || '').length; renderHtml(html); },
    clear: function () { el.innerHTML = ''; lastLen = 0; },
    length: function () { return lastLen; }
  };

})();
