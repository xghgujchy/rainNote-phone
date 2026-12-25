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

  /* ---------------- 标题折叠 + 目录（大纲） ---------------- */
  function headingLevel(node) {
    if (!node || node.nodeType !== 1) { return 0; }
    var m = /^h([1-6])$/i.exec(node.tagName || '');
    return m ? parseInt(m[1], 10) : 0;
  }

  function foldMapOf(root) {
    if (!root.__mdFolded) { root.__mdFolded = {}; }
    return root.__mdFolded;
  }

  // 按各标题的折叠状态，隐藏属于折叠标题的内容（直到下一个同级或更高级标题）
  function applyFold(body) {
    var stack = [];
    var kids = body.children;
    for (var i = 0; i < kids.length; i++) {
      var child = kids[i];
      var lv = headingLevel(child);
      var hide = false;
      var s;
      if (lv) {
        while (stack.length && stack[stack.length - 1].lv >= lv) { stack.pop(); }
        for (s = 0; s < stack.length; s++) { if (stack[s].folded) { hide = true; break; } }
        if (hide) { child.classList.add('md-collapsed'); } else { child.classList.remove('md-collapsed'); }
        stack.push({ lv: lv, folded: child.classList.contains('md-folded') });
      } else {
        for (s = 0; s < stack.length; s++) { if (stack[s].folded) { hide = true; break; } }
        if (hide) { child.classList.add('md-collapsed'); } else { child.classList.remove('md-collapsed'); }
      }
    }
  }

  function setFolded(head, on, foldedMap) {
    if (on) { head.classList.add('md-folded'); } else { head.classList.remove('md-folded'); }
    foldedMap[head.getAttribute('data-fold-key')] = on;
  }

  // 展开目标标题的所有上级折叠标题
  function unfoldAncestors(headings, idx, foldedMap) {
    var lv = parseInt(headings[idx].getAttribute('data-level'), 10);
    for (var i = idx - 1; i >= 0; i--) {
      var l2 = parseInt(headings[i].getAttribute('data-level'), 10);
      if (l2 < lv) {
        if (headings[i].classList.contains('md-folded')) { setFolded(headings[i], false, foldedMap); }
        lv = l2;
      }
    }
  }

  function enhanceHeadings(root, mdBody) {
    var headings = mdBody.querySelectorAll('h1, h2, h3, h4, h5, h6');
    if (!headings.length) { return; }
    var foldedMap = foldMapOf(root);
    var i, h, lv, key, text;

    for (i = 0; i < headings.length; i++) {
      h = headings[i];
      lv = headingLevel(h);
      text = (h.textContent || '').replace(/\s+/g, ' ').trim();
      key = lv + ':' + text;
      h.setAttribute('data-level', String(lv));
      h.setAttribute('data-fold-key', key);
      h.setAttribute('id', 'md-h-' + i);
      h.classList.add('md-h');
      if (foldedMap[key]) { h.classList.add('md-folded'); }
      h.addEventListener('click', (function (head) {
        return function (ev) {
          var t = ev.target;
          if (t && t.closest && t.closest('a')) { return; } // 标题里的链接正常点击
          if (window.getSelection && String(window.getSelection()).length > 0) { return; } // 选字时不触发折叠
          var on = !head.classList.contains('md-folded');
          setFolded(head, on, foldedMap);
          applyFold(mdBody);
        };
      })(h));
    }

    // 2 个及以上标题才生成目录
    if (headings.length >= 2) {
      var base = 6;
      for (i = 0; i < headings.length; i++) {
        base = Math.min(base, parseInt(headings[i].getAttribute('data-level'), 10));
      }
      var toc = document.createElement('div');
      toc.className = 'md-toc';
      toc.setAttribute('data-open', '1');
      var html = '<button class="md-toc-head" type="button" aria-expanded="true">' +
        '<span class="md-toc-ico">▾</span><span class="md-toc-title">目录</span>' +
        '<span class="md-toc-count">' + headings.length + ' 个标题</span></button>' +
        '<div class="md-toc-list">';
      for (i = 0; i < headings.length; i++) {
        lv = parseInt(headings[i].getAttribute('data-level'), 10);
        var label = (headings[i].textContent || '').replace(/\s+/g, ' ').trim();
        if (!label) { label = '标题 ' + (i + 1); }
        var dep = Math.max(0, Math.min(5, lv - base));
        html += '<button class="md-toc-item lv' + dep + '" type="button" data-idx="' + i + '">' + esc(label) + '</button>';
      }
      html += '</div>';
      toc.innerHTML = html;
      mdBody.parentNode.insertBefore(toc, mdBody);

      var headBtn = toc.querySelector('.md-toc-head');
      headBtn.addEventListener('click', function () {
        var closing = toc.getAttribute('data-open') !== '0';
        toc.setAttribute('data-open', closing ? '0' : '1');
        headBtn.setAttribute('aria-expanded', closing ? 'false' : 'true');
        var ico = toc.querySelector('.md-toc-ico');
        if (ico) { ico.textContent = closing ? '▸' : '▾'; }
      });

      var items = toc.querySelectorAll('.md-toc-item');
      for (i = 0; i < items.length; i++) {
        items[i].addEventListener('click', (function (idx) {
          return function () {
            var all = mdBody.querySelectorAll('h1, h2, h3, h4, h5, h6');
            if (idx >= all.length) { return; }
            unfoldAncestors(all, idx, foldedMap);
            var target = all[idx];
            if (target.classList.contains('md-folded')) { setFolded(target, false, foldedMap); }
            applyFold(mdBody);
            target.classList.add('md-flash');
            setTimeout(function () { target.classList.remove('md-flash'); }, 1200);
            if (target.scrollIntoView) { target.scrollIntoView({ block: 'start' }); }
          };
        })(i));
      }
    }

    applyFold(mdBody);
  }

  function renderMarkdown(el, text) {
    el.innerHTML = '<div class="md-body">' + getMd().render(String(text == null ? '' : text)) + '</div>';
    wrapTables(el);
    var body = el.querySelector('.md-body');
    if (body) {
      try { enhanceHeadings(el, body); } catch (e) { /* 目录/折叠异常不影响正文渲染 */ }
    }
  }

  window.MojiMd = { esc: esc, md: getMd, render: renderMarkdown, wrapTables: wrapTables };
})();
