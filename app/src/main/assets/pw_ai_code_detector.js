(function () {
  'use strict';

  var VERSION = 'pw-ai-code-detector-v1';
  if (window.__pwAiCodeDetectorVersion === VERSION) {
    if (window.__pwRefreshCodeBlocks) window.__pwRefreshCodeBlocks();
    return;
  }

  document.querySelectorAll('[data-pw-ai-code-row="1"]').forEach(function (row) {
    row.remove();
  });
  window.__pwAiCodeDetectorVersion = VERSION;

  var style = document.getElementById('pw-ai-code-detector-style');
  if (style) style.remove();
  style = document.createElement('style');
  style.id = 'pw-ai-code-detector-style';
  style.textContent =
    '.pw-ai-code-row{display:flex;gap:5px;padding:6px 8px;background:#171923;' +
    'flex-wrap:wrap;border-top:1px solid #303545;margin-top:2px;border-radius:0 0 7px 7px}' +
    '.pw-ai-code-btn{border:1px solid #353b4a;padding:5px 10px;border-radius:6px;' +
    'cursor:pointer;font-size:11px;font-weight:700;font-family:system-ui,sans-serif}' +
    '.pw-ai-code-run{background:#16866c;color:#fff;border-color:#16866c}' +
    '.pw-ai-code-toggle{background:#684bd1;color:#fff;border-color:#684bd1}' +
    '.pw-ai-code-copy,.pw-ai-code-console{background:#222733;color:#d6d9e0}';
  document.head.appendChild(style);

  var javascriptLanguages = /^(js|javascript|mjs|cjs|ecmascript|jsx|tsx|ts|typescript|node|nodejs|vanilla|es[0-9]+|esnext|babel|react|vue|svelte|angular|solid|next|nuxt|astro)$/i;
  var nonJavaScriptLanguages = /^(html|xml|css|scss|less|json|jsonc|yaml|yml|toml|markdown|md|python|py|java|kotlin|kt|swift|go|golang|rust|rs|c|cpp|c\+\+|csharp|cs|sql|bash|sh|shell|powershell|ps1|ruby|rb|php|dart|r|diff|dockerfile)$/i;
  var candidateSelector =
    'pre,[data-testid*="code-block" i],[class*="code-block" i],[data-block-type="code"]';

  function hostFor(element) {
    if (!element || element.nodeType !== 1) return null;
    if (element.tagName === 'PRE') return element;
    var parentPre = element.closest('pre');
    if (parentPre) return parentPre;
    var block = element.closest(
      'pre,[data-testid*="code-block" i],[class*="code-block" i],[data-block-type="code"]'
    );
    if (!block) return null;
    return block.querySelector('pre') || block;
  }

  function codeElement(host) {
    if (host.tagName === 'CODE') return host;
    return host.querySelector('pre code,code') || host;
  }

  function readCode(host) {
    var code = codeElement(host);
    return ((code.innerText || code.textContent || '').replace(/\r\n?/g, '\n')).trim();
  }

  function language(host) {
    var code = codeElement(host);
    var classes = ((code.className || '') + ' ' + (host.className || '')).toString();
    var match = classes.match(/(?:language|lang)-([a-z0-9+#-]+)/i);
    if (match) return match[1].toLowerCase();
    var value = code.getAttribute('data-language') || code.getAttribute('data-lang') ||
      host.getAttribute('data-language') || host.getAttribute('data-lang') || '';
    return value.trim().toLowerCase();
  }

  function isBalanced(code) {
    var stack = [];
    var single = false, double = false, template = false;
    var line = false, block = false;
    for (var i = 0; i < code.length; i++) {
      var ch = code[i], next = code[i + 1];
      if (line) { if (ch === '\n') line = false; continue; }
      if (block) {
        if (ch === '*' && next === '/') { block = false; i++; }
        continue;
      }
      if (single) { if (ch === '\\') i++; else if (ch === "'") single = false; continue; }
      if (double) { if (ch === '\\') i++; else if (ch === '"') double = false; continue; }
      if (template) { if (ch === '\\') i++; else if (ch === '`') template = false; continue; }
      if (ch === '/' && next === '/') { line = true; i++; continue; }
      if (ch === '/' && next === '*') { block = true; i++; continue; }
      if (ch === "'") { single = true; continue; }
      if (ch === '"') { double = true; continue; }
      if (ch === '`') { template = true; continue; }
      if (ch === '(' || ch === '[' || ch === '{') stack.push(ch);
      else if (ch === ')' || ch === ']' || ch === '}') {
        var open = stack.pop();
        if ((ch === ')' && open !== '(') ||
            (ch === ']' && open !== '[') ||
            (ch === '}' && open !== '{')) return false;
      }
    }
    return !single && !double && !template && !block && stack.length === 0;
  }

  function hasIncompleteEnding(code) {
    var text = '', state = 'normal', escaped = false;
    for (var i = 0; i < code.length; i++) {
      var ch = code[i], next = code[i + 1];
      if (state === 'line') { if (ch === '\n') { state = 'normal'; text += '\n'; } continue; }
      if (state === 'block') { if (ch === '*' && next === '/') { state = 'normal'; i++; } continue; }
      if (state === 'single' || state === 'double' || state === 'template') {
        if (escaped) { escaped = false; continue; }
        if (ch === '\\') { escaped = true; continue; }
        if ((state === 'single' && ch === "'") ||
            (state === 'double' && ch === '"') ||
            (state === 'template' && ch === '`')) {
          state = 'normal';
          text += 'x';
        }
        continue;
      }
      if (ch === '/' && next === '/') { state = 'line'; i++; continue; }
      if (ch === '/' && next === '*') { state = 'block'; i++; continue; }
      if (ch === "'") { state = 'single'; continue; }
      if (ch === '"') { state = 'double'; continue; }
      if (ch === '`') { state = 'template'; continue; }
      text += ch;
    }
    text = text.trimEnd();
    return /(?:=>|&&|\|\||\?\?|(?<![=<>!])=(?!=|>)|(?<!\+)\+(?!\+)|(?<!-)-(?!-)|[*.%,?:])\s*$/.test(text) ||
      /\b(?:const|let|var|new|throw|extends|import|export|await|else|try|finally)\s*$/.test(text) ||
      /\b(?:const|let|var|function|class)\s+[$A-Z_a-z][\w$]*\s*(?:\([^)]*\))?\s*$/.test(text) ||
      /\b(?:if|for|while|switch|catch)\s*\([^)]*\)\s*$/.test(text);
  }

  function hasShortJavaScriptForm(code) {
    var value = code.trim();
    return /^(?:[$A-Z_a-z][\w$]*(?:\s*(?:\?\.|\.)\s*[$A-Z_a-z][\w$]*)*\s*\([^;\n]*\)|(?:\+\+|--)\s*[$A-Z_a-z][\w$]*|[$A-Z_a-z][\w$]*\s*(?:\+\+|--))\s*;?$/.test(value) ||
      /^(?:[$A-Z_a-z][\w$]*)(?:\s*(?:\?\.|\.)\s*[$A-Z_a-z][\w$]*)*\s*=(?!=|>)\s*\S[\s\S]*;?$/.test(value) ||
      /^-?\d+(?:\.\d+)?(?:\s*(?:\*\*|[+\-*/%])\s*-?\d+(?:\.\d+)?)+\s*;?$/.test(value) ||
      /^(?:true|false|null|undefined|NaN|Infinity)\s*;?$/.test(value);
  }

  function looksLikeJavaScript(host, code) {
    var lang = language(host);
    var plainTextLanguage = /^(text|plain|plaintext|txt)$/i.test(lang);
    if (!code || !code.trim()) return false;
    if (lang && !javascriptLanguages.test(lang) && !plainTextLanguage) return false;
    if (nonJavaScriptLanguages.test(lang)) return false;
    if (!isBalanced(code) || hasIncompleteEnding(code)) return false;
    if (/^\s*(?:<(!doctype|html|head|body|style|script|div)\b|#!\/|SELECT\s|def\s)/i.test(code)) return false;
    if (/^\s*(?:body|html|#[\w-]+|\.[\w-]+)\s*\{[\s\S]*\}\s*$/i.test(code)) return false;
    if (lang && javascriptLanguages.test(lang)) return true;
    return /(?:\b(?:const|let|var|function|class|async|await|return|new|throw|try|catch|if|for|while|switch|typeof|delete|void)\b|=>|\b(?:document|window|console|location|navigator|fetch|setTimeout|setInterval|requestAnimationFrame|alert|confirm|prompt)\s*[.(]|(?:^|[;\n])\s*[$A-Z_a-z][\w$]*\s*=(?!=|>)\s*\S|(?:\+\+|--)\s*[$A-Z_a-z][\w$]*|\b[$A-Z_a-z][\w$]*\s*(?:\+\+|--))/m.test(code) ||
      hasShortJavaScriptForm(code);
  }

  function isGenerating() {
    var controls = document.querySelectorAll(
      '[aria-label*="stop" i],[data-testid*="stop" i],button[title*="stop" i]'
    );
    for (var i = 0; i < controls.length; i++) {
      var control = controls[i];
      if (control.disabled) continue;
      var rect = control.getBoundingClientRect();
      if (rect.width > 0 && rect.height > 0) return true;
    }
    return false;
  }

  function removeRow(host) {
    if (host.__pwAiCodeRow) {
      host.__pwAiCodeRow.remove();
      host.__pwAiCodeRow = null;
    }
    var next = host.nextElementSibling;
    if (next && next.dataset && next.dataset.pwAiCodeRow === '1') next.remove();
  }

  function addButton(row, label, className, action) {
    var button = document.createElement('button');
    button.type = 'button';
    button.className = 'pw-ai-code-btn ' + className;
    button.textContent = label;
    button.addEventListener('click', function (event) {
      event.preventDefault();
      event.stopPropagation();
      action(button);
    });
    row.appendChild(button);
    return button;
  }

  function attachButtons(host) {
    var code = readCode(host);
    var lang = language(host);
    if (!looksLikeJavaScript(host, code)) {
      removeRow(host);
      host.__pwAiCodeRejected = lang + '\n' + code;
      return;
    }
    removeRow(host);
    host.__pwAiCode = code;
    host.__pwAiCodeRejected = '';
    var row = document.createElement('div');
    row.className = 'pw-ai-code-row';
    row.dataset.pwAiCodeRow = '1';
    row.setAttribute('contenteditable', 'false');

    function freshCode(button) {
      var latest = readCode(host);
      if (!looksLikeJavaScript(host, latest)) {
        button.textContent = '↻ Refreshing…';
        try { window.PwBridge.refetchCodeBlocks(); } catch (_) {}
        window.setTimeout(function () { button.textContent = '▶ Run'; }, 2200);
        return null;
      }
      return latest;
    }

    addButton(row, '▶ Run', 'pw-ai-code-run', function (button) {
      var latest = freshCode(button);
      if (latest !== null) {
        try { window.PwBridge.runCode(latest, lang); } catch (_) {}
      }
    });
    addButton(row, '⚡ Make Toggle', 'pw-ai-code-toggle', function (button) {
      var latest = freshCode(button);
      if (latest !== null) {
        try { window.PwBridge.makeToggle(latest, lang); } catch (_) {}
      }
    });
    addButton(row, '📋 Copy', 'pw-ai-code-copy', function () {
      try { window.PwBridge.copyCode(readCode(host)); } catch (_) {}
    });
    addButton(row, '🖥 Console', 'pw-ai-code-console', function () {
      try { window.PwBridge.openConsole(); } catch (_) {}
    });

    if (host.parentNode) {
      host.parentNode.insertBefore(row, host.nextSibling);
      host.__pwAiCodeRow = row;
    }
  }

  function schedule(host) {
    if (!host || host.closest('[data-pw-ai-code-row="1"]')) return;
    var current = readCode(host);
    var lang = language(host);
    var key = lang + '\n' + current;
    if (host.__pwAiCodeTimer && host.__pwAiCodeScheduled === key) return;
    if (host.__pwAiCode === current && host.__pwAiCodeLang === lang &&
        host.__pwAiCodeRow && host.__pwAiCodeRow.isConnected) return;
    if (host.__pwAiCodeRejected === key) return;
    if (host.__pwAiCodeTimer) window.clearTimeout(host.__pwAiCodeTimer);
    host.__pwAiCodeScheduled = key;
    host.__pwAiCodeTimer = window.setTimeout(function () {
      host.__pwAiCodeTimer = null;
      var first = readCode(host);
      var firstLang = language(host);
      window.setTimeout(function () {
        var latest = readCode(host);
        if (first !== latest || firstLang !== language(host) || isGenerating()) {
          schedule(host);
          return;
        }
        if (!looksLikeJavaScript(host, latest)) {
          removeRow(host);
          host.__pwAiCodeRejected = firstLang + '\n' + latest;
          return;
        }
        host.__pwAiCodeLang = firstLang;
        attachButtons(host);
      }, 750);
    }, 1700);
  }

  function scan() {
    var seen = new Set();
    document.querySelectorAll(candidateSelector).forEach(function (element) {
      var host = hostFor(element);
      if (!host || seen.has(host) || (host.parentElement && host.parentElement.closest('pre'))) return;
      seen.add(host);
      schedule(host);
    });
  }

  window.__pwRefreshCodeBlocks = function () {
    document.querySelectorAll(candidateSelector).forEach(function (element) {
      var host = hostFor(element);
      if (!host) return;
      removeRow(host);
      host.__pwAiCode = '';
      host.__pwAiCodeLang = '';
      host.__pwAiCodeRejected = '';
      if (host.__pwAiCodeTimer) window.clearTimeout(host.__pwAiCodeTimer);
      host.__pwAiCodeTimer = null;
    });
    scan();
  };

  var observer = new MutationObserver(function (records) {
    scan();
    records.forEach(function (record) {
      if (record.target && record.target.closest &&
          record.target.closest('[data-pw-ai-code-row="1"]')) return;
      var target = record.target && record.target.nodeType === 1
        ? record.target
        : record.target && record.target.parentElement;
      var host = hostFor(target);
      if (host) schedule(host);
      Array.prototype.forEach.call(record.addedNodes || [], function (node) {
        if (node.nodeType !== 1) return;
        var addedHost = hostFor(node);
        if (addedHost) schedule(addedHost);
        if (node.querySelectorAll) {
          node.querySelectorAll(candidateSelector).forEach(function (element) {
            var nestedHost = hostFor(element);
            if (nestedHost) schedule(nestedHost);
          });
        }
      });
    });
  });

  function start() {
    if (!document.body) {
      window.setTimeout(start, 50);
      return;
    }
    observer.observe(document.body, {
      childList: true,
      subtree: true,
      characterData: true,
      attributes: true,
      attributeFilter: ['class', 'data-language', 'data-lang']
    });
    scan();
  }
  start();
})();
