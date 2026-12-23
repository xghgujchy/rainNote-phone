/* rainNote · 编辑页实时预览 */
(function () {
  'use strict';
  var el = document.getElementById('preview');
  var lastLen = 0;

  function render(text) {
    try {
      window.MojiMd.render(el, text || '');
      var imgs = el.querySelectorAll('img');
      for (var i = 0; i < imgs.length; i++) {
        imgs[i].addEventListener('error', function () {
          if (!this.dataset.failed) {
            this.dataset.failed = '1';
            this.style.display = 'none';
          }
        });
      }
    } catch (e) {
      el.innerHTML = '<p style="color:#DC2626">预览出错：' + String(e.message || e) + '</p>';
    }
  }

  if (typeof window.MojiBridge !== 'undefined' && window.MojiBridge && window.MojiBridge.onReady) {
    try { window.MojiBridge.onReady(); } catch (e) { /* 兼容旧桥接，忽略 */ }
  }

  window.MojiPreview = {
    set: function (text) {
      lastLen = (text || '').length;
      render(text);
    },
    clear: function () { el.innerHTML = ''; lastLen = 0; },
    length: function () { return lastLen; }
  };

})();
