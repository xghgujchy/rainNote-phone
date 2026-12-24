/* 测试用 preload：在页面脚本运行前注入 window.mojiRich（模拟 Android addJavascriptInterface） */
const calls = [];
window.__calls = calls;
window.mojiRich = {
  getInitialHtml: function () { return '<h1>周报</h1><p>本周完成 <b>富文本</b> 编辑</p>'; },
  getInitialTitle: function () { return '周报'; },
  onReady: function () { calls.push(['ready']); },
  onChanged: function (h, w) { calls.push(['changed', h, w]); },
  save: function (h, t) { calls.push(['save', h, t]); },
  cancel: function () { calls.push(['cancel']); },
  onPreview: function (v) { calls.push(['preview', v]); },
  pickImage: function () { calls.push(['pick']); },
  saveImageDataUrl: function (d) { calls.push(['dataurl', String(d).slice(0, 22)]); return 'img_paste.png'; },
  openGuide: function () { calls.push(['guide']); },
  toast: function (m) { calls.push(['toast', m]); }
};
