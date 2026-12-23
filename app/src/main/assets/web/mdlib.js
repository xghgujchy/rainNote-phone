/* rainNote · Markdown 渲染公共模块（预览页与文件查看页共用） */
(function () {
  'use strict';

  function esc(s) {
    return String(s == null ? '' : s)
      .replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;')
      .replace(/"/g, '&quot;').replace(/'/g, '&#39;');
  }

  var mdInstance = null;
  function getMd() {
    if (mdInstance) { return mdInstance; }
    var md = window.markdownit({
      html: true, linkify: true, typographer: false, breaks: false, langPrefix: 'language-'
    });
    md.core.ruler.after('inline', 'tasklists', function (state) {
      var tokens = state.tokens;
      for (var i = 2; i < tokens.length; i++) {
        if (tokens[i].type !== 'inline') { continue; }
        if (tokens[i - 1].type !== 'paragraph_open' || tokens[i - 2].type !== 'list_item_open') { continue; }
        var inline = tokens[i];
        var m = /^\[([ xX])\]\s+/.exec(inline.content);
        if (!m) { continue; }
        var checked = m[1].toLowerCase() === 'x';
        inline.content = inline.content.slice(m[0].length);
        if (inline.children && inline.children[0] && inline.children[0].type === 'text') {
          inline.children[0].content = inline.children[0].content.replace(/^\[([ xX])\]\s+/, '');
        }
        var box = new state.Token('html_inline', '', 0);
        box.content = '<span class="task-box' + (checked ? ' checked' : '') + '">' + (checked ? '✓' : '') + '</span>';
        inline.children.unshift(box);
        tokens[i - 2].attrJoin('class', 'task-item');
      }
    });
    var defaultFence = md.renderer.rules.fence;
    md.renderer.rules.fence = function (tokens, idx, options, env, self) {
      var info = (tokens[idx].info || '').trim().split(/\s+/)[0];
      var html = defaultFence(tokens, idx, options, env, self);
      if (!info || html.indexOf('data-lang=') >= 0) { return html; }
      return html.replace('<pre>', '<pre data-lang="' + esc(info) + '">');
    };
    md.options.highlight = function (str, lang) {
      try {
        if (lang && window.hljs && window.hljs.getLanguage(lang)) {
          return '<pre data-lang="' + esc(lang) + '"><code class="hljs language-' + esc(lang) + '">' +
            window.hljs.highlight(str, { language: lang, ignoreIllegals: true }).value + '</code></pre>';
        }
        if (window.hljs) {
          var auto = window.hljs.highlightAuto(str);
          if (auto && auto.language) {
            return '<pre data-lang="' + esc(auto.language) + '"><code class="hljs language-' + esc(auto.language) + '">' + auto.value + '</code></pre>';
          }
        }
      } catch (e) { /* 降级为纯文本 */ }
      return '';
    };
    mdInstance = md;
    return md;
  }

  function wrapTables(root) {
    var tables = root.querySelectorAll('table');
    for (var i = 0; i < tables.length; i++) {
      var t = tables[i];
      if (t.parentNode && t.parentNode.classList && t.parentNode.classList.contains('table-scroll')) { continue; }
      var wrap = document.createElement('div');
      wrap.className = 'table-scroll';
      t.parentNode.insertBefore(wrap, t);
      wrap.appendChild(t);
    }
  }

  function renderMarkdown(el, text) {
    el.innerHTML = '<div class="md-body">' + getMd().render(String(text == null ? '' : text)) + '</div>';
    wrapTables(el);
  }

  window.MojiMd = { esc: esc, md: getMd, render: renderMarkdown, wrapTables: wrapTables };
})();
