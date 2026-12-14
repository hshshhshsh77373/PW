/* pw_console.js — Production-Grade DevTools Console v2.0
 * Chrome/Kiwi DevTools quality JavaScript console for Android WebView
 * Wraps all console methods non-destructively. Renders as an in-page overlay.
 * No network requests used for logging. Works fully offline.
 */
(function (g) {
  'use strict';
  if (g.__pwConsole) { g.__pwConsole.show(); return; }  // already initialised — just show

  // ─── CONSTANTS ─────────────────────────────────────────────────────────────
  var MAX_ENTRIES  = 10000;
  var TRIM_TO      = 9000;
  var MAX_HISTORY  = 500;
  var HISTORY_KEY  = '__pw_console_hist__';
  var BATCH_MS     = 32;
  var RENDER_BATCH_SIZE = 16;
  var RENDER_WINDOW_SIZE = 160;

  // ─── STATE ─────────────────────────────────────────────────────────────────
  var entries      = [];
  var filtered     = [];
  var filterLevel  = 'all';
  var searchText   = '';
  var searchRegex  = false;
  var searchCase   = false;
  var timers_      = {};
  var counters_    = {};
  var groupDepth_  = 0;
  var entryId_     = 0;
  var objId_       = 0;
  var $_;
  var $refs_       = [undefined,undefined,undefined,undefined,undefined];
  var history_     = [];
  var histIdx_     = -1;
  var savedInput_  = '';
  var autoScroll_  = true;
  var isVisible_   = false;
  var pendingRender_ = false;
  var pendingEntries_ = [];
  var filteredEntrySet_ = new WeakSet();
  var warningCount_ = 0;
  var errorCount_ = 0;
  var renderToken_ = 0;
  var renderingAll_ = false;
  var renderedEntryCount_ = 0;
  var renderLimit_ = RENDER_WINDOW_SIZE;
  var loadOlderBtn_ = null;
  var lastNativeBadgeSync_ = 0;
  var nativeBadgeSyncTimer_ = null;

  // Live object store (id → ref, kept alive as long as panel exists)
  var objStore_ = {};

  // Promise display store (pid → {state,value,el})
  var promiseStore_ = {};
  var promiseId_    = 0;

  // Hook references are retained so DevTools can temporarily use native page behavior.
  var myHooks_ = {};
  var originalMethods_ = {};
  var hookedMethodNames_ = [
    'log','info','warn','error','debug','trace','clear','table',
    'group','groupCollapsed','groupEnd','count','countReset',
    'assert','time','timeLog','timeEnd','dir','dirxml'
  ];
  var instrumentationEnabled_ = false;
  var previousOnError_ = null;
  var onErrorHook_ = null;
  var unhandledRejectionHook_ = null;

  // DOM refs (set when UI is built)
  var panelEl_, logListEl_, logAreaEl_, inputEl_, acDropEl_, newMsgEl_;
  var panelStyleBeforePanelTab_ = null;

  // ─── UTILITIES ──────────────────────────────────────────────────────────────

  function esc(s) {
    return String(s)
      .replace(/&/g,'&amp;').replace(/</g,'&lt;')
      .replace(/>/g,'&gt;').replace(/"/g,'&quot;');
  }

  function escStr(s) {
    return s.replace(/\\/g,'\\\\').replace(/"/g,'\\"')
            .replace(/\n/g,'\\n').replace(/\r/g,'\\r').replace(/\t/g,'\\t');
  }

  function getType(v) {
    if (v === null)      return 'null';
    if (v === undefined) return 'undefined';
    var t = typeof v;
    if (t === 'number')   return 'number';
    if (t === 'string')   return 'string';
    if (t === 'boolean')  return 'boolean';
    if (t === 'bigint')   return 'bigint';
    if (t === 'symbol')   return 'symbol';
    if (t === 'function') return 'function';
    if (Array.isArray(v)) return 'array';
    // Specific object subtypes
    try {
      if (v instanceof Error)           return 'error';
      if (v instanceof Date)            return 'date';
      if (v instanceof RegExp)          return 'regexp';
      if (v instanceof Map)             return 'map';
      if (v instanceof Set)             return 'set';
      if (v instanceof WeakMap)         return 'weakmap';
      if (v instanceof WeakSet)         return 'weakset';
      if (typeof Promise !== 'undefined' && v instanceof Promise) return 'promise';
      if (typeof v.then === 'function') return 'promise'; // duck-typed
      if (typeof ArrayBuffer !== 'undefined' && (v instanceof ArrayBuffer)) return 'arraybuffer';
      if (typeof SharedArrayBuffer !== 'undefined' && (v instanceof SharedArrayBuffer)) return 'arraybuffer';
      if (typeof DataView !== 'undefined' && v instanceof DataView) return 'dataview';
      if (typeof Blob !== 'undefined' && v instanceof Blob) return 'blob';
      if (typeof File !== 'undefined' && v instanceof File) return 'file';
      if (typeof FileList !== 'undefined' && v instanceof FileList) return 'filelist';
      if (typeof Headers !== 'undefined' && v instanceof Headers) return 'headers';
      if (typeof FormData !== 'undefined' && v instanceof FormData) return 'formdata';
      if (typeof Response !== 'undefined' && v instanceof Response) return 'response';
      if (typeof Request !== 'undefined' && v instanceof Request) return 'request';
      if (typeof MediaStream !== 'undefined' && v instanceof MediaStream) return 'mediastream';
      if (typeof HTMLElement !== 'undefined' && v instanceof HTMLElement) return 'element';
      if (typeof Node !== 'undefined' && v instanceof Node) return 'node';
      // TypedArrays
      var TAs = ['Int8Array','Uint8Array','Uint8ClampedArray','Int16Array','Uint16Array',
                 'Int32Array','Uint32Array','Float32Array','Float64Array','BigInt64Array','BigUint64Array'];
      for (var i = 0; i < TAs.length; i++) {
        if (typeof g[TAs[i]] !== 'undefined' && v instanceof g[TAs[i]]) return 'typedarray';
      }
    } catch(e) {}
    return 'object';
  }

  function nodePreview(n) {
    if (!n || !n.nodeName) return String(n);
    var s = '<' + n.nodeName.toLowerCase();
    if (n.id) s += '#' + n.id;
    if (n.className && typeof n.className === 'string' && n.className.trim())
      s += '.' + n.className.trim().replace(/\s+/g,'.');
    return s + '>';
  }

  function quickPreview(v, depth) {
    depth = depth || 0;
    if (depth > 2) return '…';
    var t = getType(v);
    if (v === null)      return 'null';
    if (v === undefined) return 'undefined';
    if (t === 'string') {
      var s = v.length > 80 ? v.slice(0,80)+'…' : v;
      return depth > 0 ? '"'+escStr(s)+'"' : s;
    }
    if (t === 'number' || t === 'boolean') return String(v);
    if (t === 'bigint')  return v.toString()+'n';
    if (t === 'symbol')  return v.toString();
    if (t === 'function') return 'ƒ '+(v.name||'')+'()';
    if (t === 'date')    return v.toISOString();
    if (t === 'regexp')  return v.toString();
    if (t === 'error')   return v.toString();
    if (t === 'promise') return 'Promise {<pending>}';
    if (t === 'element' || t === 'node') return nodePreview(v);
    if (t === 'array')   return '('+ v.length +') [' + (v.length ? '…' : '') + ']';
    if (t === 'map')     return 'Map('+ v.size +') {}';
    if (t === 'set')     return 'Set('+ v.size +') {}';
    if (t === 'blob')    return 'Blob {size:'+v.size+'}';
    if (t === 'file')    return 'File "'+v.name+'"';
    if (t === 'arraybuffer') return 'ArrayBuffer('+v.byteLength+')';
    if (t === 'typedarray')  return v.constructor.name+'('+v.length+')';
    if (t === 'mediastream') return 'MediaStream {}';
    try {
      var keys = Object.keys(v);
      if (keys.length === 0) return '{}';
      var parts = [];
      for (var i = 0; i < Math.min(keys.length, 3); i++) {
        try { parts.push(keys[i]+': '+quickPreview(v[keys[i]], depth+1)); } catch(e) { parts.push(keys[i]+': …'); }
      }
      if (keys.length > 3) parts.push('…');
      return '{'+parts.join(', ')+'}';
    } catch(e) { return '{…}'; }
  }

  // ─── OBJECT STORE ──────────────────────────────────────────────────────────

  function storeObj(v) {
    var id = ++objId_;
    objStore_[id] = v;
    return id;
  }

  // ─── VALUE ELEMENT BUILDER (the core inspector) ─────────────────────────────

  function mkEl(tag, cls, text) {
    var el = document.createElement(tag);
    if (cls) el.className = cls;
    if (text !== undefined) el.textContent = text;
    return el;
  }

  function buildVal(v, depth) {
    depth = depth == null ? 0 : depth;
    var t = getType(v);
    var el;

    // Primitives — inline, colored
    if (v === null)      { el = mkEl('span','pw-null','null'); return el; }
    if (v === undefined) { el = mkEl('span','pw-undef','undefined'); return el; }

    if (t === 'string') {
      el = mkEl('span','pw-str');
      var s = depth > 0 ? '"'+escStr(v.length>200?v.slice(0,200)+'…':v)+'"' : (v.length>200?v.slice(0,200)+'…':v);
      el.textContent = s;
      if (v.length > 200) { el.title='('+v.length+' chars)'; el.style.cursor='pointer'; el.addEventListener('click',function(e){e.stopPropagation();el.textContent=depth>0?'"'+escStr(v)+'"':v;}); }
      // Color swatch
      if (/^(#[0-9a-fA-F]{3,8}|rgba?\(|hsla?\()/.test(v)) {
        var sw = mkEl('span','pw-swatch'); try { sw.style.background=v; el.prepend(sw); } catch(e){}
      }
      return el;
    }
    if (t === 'number')  return mkEl('span','pw-num',String(v));
    if (t === 'bigint')  return mkEl('span','pw-num',v.toString()+'n');
    if (t === 'boolean') return mkEl('span','pw-bool',String(v));
    if (t === 'symbol')  return mkEl('span','pw-sym',v.toString());

    if (t === 'regexp') return mkEl('span','pw-regex',v.toString());
    if (t === 'date')   return mkEl('span','pw-date','Date '+v.toString());

    if (t === 'error')  { if (depth > 0) return mkEl('span','pw-err-inline',v.name+': '+v.message); return buildErrorEl(v); }
    if (t === 'promise') return buildPromiseEl(v);
    if (t === 'element'||t==='node') { if (depth>2) return mkEl('span','pw-dom-tag',nodePreview(v)); return buildDomEl(v); }
    if (t === 'blob')   return mkEl('span','pw-type','Blob {size:'+v.size+', type:"'+v.type+'"}');
    if (t === 'file')   return mkEl('span','pw-type','File {name:"'+v.name+'", size:'+v.size+'}');
    if (t === 'filelist') return mkEl('span','pw-type','FileList('+v.length+')');
    if (t === 'arraybuffer') return mkEl('span','pw-type','ArrayBuffer('+v.byteLength+')');
    if (t === 'dataview')    return mkEl('span','pw-type','DataView {byteLength:'+v.byteLength+'}');
    if (t === 'typedarray')  return mkEl('span','pw-type',v.constructor.name+'('+v.length+')');
    if (t === 'headers')  { el=mkEl('span','pw-type'); try{el.textContent='Headers {'+Array.from(v.entries()).map(function(p){return p[0]+': '+p[1];}).join(', ')+'}';} catch(e){el.textContent='Headers {}';} return el; }
    if (t === 'formdata') return mkEl('span','pw-type','FormData {}');
    if (t === 'response') return mkEl('span','pw-type','Response {status:'+v.status+', url:"'+v.url+'"}');
    if (t === 'request')  return mkEl('span','pw-type','Request {url:"'+v.url+'"}');
    if (t === 'mediastream') return buildMediaEl(v);
    if (t === 'weakmap')  return mkEl('span','pw-type','WeakMap {}');
    if (t === 'weakset')  return mkEl('span','pw-type','WeakSet {}');

    if (depth >= 4) return mkEl('span','pw-preview',quickPreview(v,depth));

    // Function
    if (t === 'function') {
      var oid = storeObj(v);
      el = mkEl('span','pw-expandable');
      el.dataset.oid = oid; el.dataset.vtype = 'function';
      el.appendChild(mkEl('span','pw-arrow','▶'));
      el.appendChild(mkEl('span','pw-func','ƒ '+(v.name||'anonymous')+'()'));
      addExpand(el, oid, 'function', depth);
      return el;
    }

    // Array / Map / Set / Object
    var oid = storeObj(v);
    el = mkEl('span','pw-expandable');
    el.dataset.oid = oid; el.dataset.vtype = t;
    el.appendChild(mkEl('span','pw-arrow','▶'));
    var preview = mkEl('span','pw-preview');
    preview.textContent = buildPreviewText(v, t);
    el.appendChild(preview);
    addExpand(el, oid, t, depth);
    return el;
  }

  function buildPreviewText(v, t) {
    if (t === 'array') {
      var parts = []; for (var i=0;i<Math.min(v.length,6);i++) { try{parts.push(quickPreview(v[i],1));}catch(e){parts.push('…');} }
      if (v.length>6) parts.push('…');
      return '('+v.length+') ['+parts.join(', ')+']';
    }
    if (t === 'map')       return 'Map('+v.size+') {}';
    if (t === 'set')       return 'Set('+v.size+') {}';
    if (t === 'typedarray') return v.constructor.name+'('+v.length+')';
    try {
      var keys = Object.keys(v);
      if (!keys.length) return '{}';
      var c = v.constructor;
      var prefix = (c && c !== Object && c.name) ? c.name+' ' : '';
      var parts2 = [];
      for (var i=0;i<Math.min(keys.length,4);i++) { try{parts2.push(keys[i]+': '+quickPreview(v[keys[i]],1));}catch(e){parts2.push(keys[i]+': …');} }
      if (keys.length>4) parts2.push('…');
      return prefix+'{'+parts2.join(', ')+'}';
    } catch(e) { return '{…}'; }
  }

  function addExpand(el, oid, t, depth) {
    el.addEventListener('click', function(ev) {
      ev.stopPropagation();
      var ch = el.querySelector(':scope>.pw-children');
      if (ch) {
        el.querySelector('.pw-arrow').textContent = '▶';
        el.removeChild(ch);
        el.classList.remove('pw-open');
      } else {
        el.querySelector('.pw-arrow').textContent = '▼';
        el.classList.add('pw-open');
        var children = mkEl('div','pw-children');
        buildChildren(objStore_[oid], t, children, depth+1);
        el.appendChild(children);
      }
    });
  }

  function buildChildren(v, t, container, depth) {
    depth = depth || 1;
    try {
      if (t === 'array' || t === 'typedarray') {
        var lim = Math.min(v.length, 100);
        for (var i=0;i<lim;i++) addProp(container, String(i), safeGet(v,i), depth);
        if (v.length > 100) container.appendChild(mkEl('div','pw-more','… '+(v.length-100)+' more'));
      } else if (t === 'map') {
        var ci=0; v.forEach(function(val,key){
          if (ci++>=100) return;
          var row = mkEl('div','pw-row');
          row.appendChild(buildVal(key, depth));
          row.appendChild(document.createTextNode(' → '));
          row.appendChild(buildVal(val, depth));
          container.appendChild(row);
        });
      } else if (t === 'set') {
        var ci=0; v.forEach(function(val){ if(ci>=100)return; addProp(container, String(ci++), val, depth); });
      } else if (t === 'function') {
        addProp(container,'name',v.name,depth);
        addProp(container,'length',v.length,depth);
        try { var src=Function.prototype.toString.call(v); var pre=mkEl('pre','pw-src'); pre.textContent=src.slice(0,600); container.appendChild(pre); } catch(e) {}
      } else {
        var keys; try{keys=Object.keys(v);}catch(e){keys=[];}
        var lim = Math.min(keys.length, 100);
        for (var i=0;i<lim;i++) addProp(container, keys[i], safeGet(v,keys[i]), depth);
        if (keys.length > 100) container.appendChild(mkEl('div','pw-more','… '+(keys.length-100)+' more'));
      }
      // Prototype
      try {
        var proto = Object.getPrototypeOf(v);
        if (proto && proto !== Object.prototype && proto !== Array.prototype && proto !== Function.prototype) {
          var row = mkEl('div','pw-row pw-muted');
          row.appendChild(mkEl('span','pw-key','[[Prototype]]: '));
          row.appendChild(mkEl('span','pw-preview',(proto.constructor&&proto.constructor.name)||'Object'));
          container.appendChild(row);
        }
      } catch(e) {}
    } catch(e) {
      container.appendChild(mkEl('div','pw-muted','[Error: '+e.message+']'));
    }
  }

  function safeGet(obj, key) { try { return obj[key]; } catch(e) { return '[Getter throws: '+e.message+']'; } }

  function addProp(container, key, val, depth) {
    var row = mkEl('div','pw-row');
    row.appendChild(mkEl('span','pw-key',key+': '));
    row.appendChild(buildVal(val, depth));
    container.appendChild(row);
  }

  // ─── PROMISE INSPECTOR ──────────────────────────────────────────────────────

  function buildPromiseEl(p) {
    var el = mkEl('span','pw-promise');
    var pid = ++promiseId_;
    promiseStore_[pid] = {state:'pending', value:undefined, el:el};

    el.textContent = '';
    el.appendChild(document.createTextNode('Promise {'));
    var stEl = mkEl('span','pw-p-pending','<pending>');
    el.appendChild(stEl);
    el.appendChild(document.createTextNode('}'));

    try {
      Promise.resolve(p).then(
        function(v) { resolvePromiseEl(pid,'fulfilled',v); },
        function(r) { resolvePromiseEl(pid,'rejected',r); }
      );
    } catch(e) {}
    return el;
  }

  function resolvePromiseEl(pid, state, value) {
    var info = promiseStore_[pid];
    if (!info) return;
    info.state = state; info.value = value;
    var el = info.el;
    if (!el) return;
    el.innerHTML = '';
    el.appendChild(document.createTextNode('Promise {'));
    if (state === 'fulfilled') {
      el.appendChild(mkEl('span','pw-p-ok','<fulfilled>: '));
      el.appendChild(buildVal(value, 0));
    } else {
      el.appendChild(mkEl('span','pw-p-err','<rejected>: '));
      el.appendChild(buildVal(value, 0));
    }
    el.appendChild(document.createTextNode('}'));
  }

  // ─── ERROR RENDERER ─────────────────────────────────────────────────────────

  function buildErrorEl(err) {
    var el = mkEl('div','pw-err-block');
    el.appendChild(mkEl('span','pw-err-msg',(err.name||'Error')+': '+(err.message||'')));
    if (err.stack) {
      var frames = parseStack(err.stack);
      if (frames.length) {
        var st = mkEl('div','pw-stack');
        frames.forEach(function(f) {
          st.appendChild(mkEl('div','pw-frame','    at '+f.fn+' ('+f.file+':'+f.line+':'+f.col+')'));
        });
        el.appendChild(st);
      }
    }
    if (err.cause) {
      var row = mkEl('div','pw-row');
      row.appendChild(mkEl('span','pw-key pw-muted','cause: '));
      row.appendChild(buildVal(err.cause, 1));
      el.appendChild(row);
    }
    if (err.errors) { // AggregateError
      var row = mkEl('div','pw-row');
      row.appendChild(mkEl('span','pw-key pw-muted','errors: '));
      row.appendChild(buildVal(err.errors, 1));
      el.appendChild(row);
    }
    return el;
  }

  function parseStack(stack) {
    var frames = [];
    (stack||'').split('\n').forEach(function(line) {
      var m = line.match(/at\s+(.+?)\s+\((.+?):(\d+):(\d+)\)/) ||
              line.match(/at\s+(.+?):(\d+):(\d+)/) ||
              line.match(/(.+?)@(.+?):(\d+):(\d+)/);
      if (!m) return;
      if (m[4]) frames.push({fn:m[1],file:m[2],line:m[3],col:m[4]});
      else      frames.push({fn:'<anonymous>',file:m[1],line:m[2],col:m[3]});
    });
    return frames;
  }

  // ─── DOM INSPECTOR ──────────────────────────────────────────────────────────

  function buildDomEl(node) {
    var el = mkEl('span','pw-expandable pw-dom-node');
    var oid = storeObj(node);
    el.dataset.oid = oid;
    el.appendChild(mkEl('span','pw-arrow','▶'));
    el.appendChild(mkEl('span','pw-dom-tag', nodePreview(node)));
    el.addEventListener('click', function(ev) {
      ev.stopPropagation();
      var ch = el.querySelector(':scope>.pw-children');
      if (ch) { el.querySelector('.pw-arrow').textContent='▶'; el.removeChild(ch); }
      else {
        el.querySelector('.pw-arrow').textContent='▼';
        var children = mkEl('div','pw-children');
        var n = objStore_[oid];
        if (n.attributes) Array.from(n.attributes).forEach(function(a) {
          var row = mkEl('div','pw-row'); row.appendChild(mkEl('span','pw-key',a.name+': ')); row.appendChild(mkEl('span','pw-str','"'+esc(a.value)+'"')); children.appendChild(row);
        });
        if (n.childNodes && n.childNodes.length) {
          var row = mkEl('div','pw-row pw-muted'); row.textContent = n.childNodes.length+' child node'+(n.childNodes.length>1?'s':''); children.appendChild(row);
        }
        var txt = (n.textContent||'').trim().slice(0,100);
        if (txt) { var row=mkEl('div','pw-row'); row.appendChild(mkEl('span','pw-key pw-muted','[[text]]: ')); row.appendChild(mkEl('span','pw-str','"'+esc(txt)+'"')); children.appendChild(row); }
        el.appendChild(children);
      }
    });
    return el;
  }

  // ─── MEDIA ELEMENT INSPECTOR ────────────────────────────────────────────────

  function buildMediaEl(ms) {
    var el = mkEl('span','pw-expandable');
    var oid = storeObj(ms);
    el.dataset.oid = oid;
    el.appendChild(mkEl('span','pw-arrow','▶'));
    el.appendChild(mkEl('span','pw-type','MediaStream {active:'+ms.active+'}'));
    addExpand(el, oid, 'object', 0);
    return el;
  }

  // ─── FORMAT SPECIFIERS ──────────────────────────────────────────────────────

  function applyFmt(args) {
    if (!args || !args.length) return [];
    var first = args[0];
    if (typeof first !== 'string' || !/[%]/.test(first)) {
      return args.map(function(a) { return buildVal(a, 0); });
    }
    var out = []; var str = first; var ai = 1; var i = 0;
    while (i < str.length) {
      var p = str.indexOf('%', i);
      if (p < 0 || p === str.length-1) { var sp=mkEl('span'); sp.textContent=str.slice(i); out.push(sp); break; }
      if (p > i) { var sp=mkEl('span'); sp.textContent=str.slice(i,p); out.push(sp); }
      var spec = str[p+1]; i = p+2;
      if (spec==='s')          { var sp=mkEl('span'); sp.textContent=ai<args.length?String(args[ai++]):''; out.push(sp); }
      else if (spec==='d'||spec==='i') { var sp=mkEl('span','pw-num'); sp.textContent=ai<args.length?String(parseInt(args[ai++],10)):'NaN'; out.push(sp); }
      else if (spec==='f')     { var sp=mkEl('span','pw-num'); sp.textContent=ai<args.length?String(parseFloat(args[ai++])):'NaN'; out.push(sp); }
      else if (spec==='o'||spec==='O') { out.push(ai<args.length?buildVal(args[ai++],0):mkEl('span')); }
      else if (spec==='c') {
        var css = ai < args.length ? String(args[ai++]) : '';
        // Consume text up to next %c or end
        var np = str.indexOf('%c', i);
        var chunk = np >= 0 ? str.slice(i, np) : str.slice(i);
        if (np >= 0) i = np; else i = str.length;
        var sp = mkEl('span'); try { sp.style.cssText = css; } catch(e) {}
        sp.textContent = chunk; out.push(sp);
      } else { var sp=mkEl('span'); sp.textContent='%'+spec; out.push(sp); }
    }
    // Remaining args
    for (var j=ai;j<args.length;j++) { out.push(document.createTextNode(' ')); out.push(buildVal(args[j],0)); }
    return out;
  }

  // ─── SYNTAX HIGHLIGHTER ─────────────────────────────────────────────────────

  var KWS = new Set(['async','await','break','case','catch','class','const','continue',
    'debugger','default','delete','do','else','export','extends','finally','for','from',
    'function','if','import','in','instanceof','let','new','of','return','static','super',
    'switch','this','throw','try','typeof','var','void','while','with','yield']);
  var BLTINS = new Set(['true','false','null','undefined','NaN','Infinity','console',
    'window','document','navigator','Math','JSON','Promise','Array','Object','String',
    'Number','Boolean','Date','RegExp','Error','Map','Set','Symbol','Proxy','Reflect',
    'fetch','performance','localStorage','sessionStorage','indexedDB','crypto']);

  function highlight(code) {
    var out = ''; var i = 0; var len = code.length;
    function ch(j) { return code[j==null?i:j]||''; }
    function span(cls,txt) { return '<span class="'+cls+'">'+esc(txt)+'</span>'; }
    while (i < len) {
      // Template literal
      if (ch()==='`') {
        var j=i+1; while(j<len&&(ch(j)!=='`'||code[j-1]==='\\'))j++; j++;
        out+=span('ph-s',code.slice(i,j)); i=j; continue;
      }
      // String
      if (ch()==='"'||ch()==="'") {
        var q=ch(),j=i+1; while(j<len){if(ch(j)==='\\'){ j+=2; continue; } if(ch(j)===q){j++;break;} j++;}
        out+=span('ph-s',code.slice(i,j)); i=j; continue;
      }
      // Block comment
      if (ch()==='/'&&ch(i+1)==='*') {
        var j=code.indexOf('*/',i+2); if(j<0)j=len-2; j+=2;
        out+=span('ph-c',code.slice(i,j)); i=j; continue;
      }
      // Line comment
      if (ch()==='/'&&ch(i+1)==='/') {
        var j=code.indexOf('\n',i); if(j<0)j=len;
        out+=span('ph-c',code.slice(i,j)); i=j; continue;
      }
      // Number
      if (/\d/.test(ch())||(ch()==='.'&&/\d/.test(ch(i+1)))) {
        var j=i; while(j<len&&/[\d.xXoObBeEn_a-fA-F+\-]/.test(ch(j)))j++;
        out+=span('ph-n',code.slice(i,j)); i=j; continue;
      }
      // Identifier / keyword
      if (/[a-zA-Z_$]/.test(ch())) {
        var j=i; while(j<len&&/[\w$]/.test(ch(j)))j++;
        var w=code.slice(i,j);
        if (KWS.has(w))    out+=span('ph-kw',w);
        else if(BLTINS.has(w)) out+=span('ph-bi',w);
        else out+=esc(w);
        i=j; continue;
      }
      out+=esc(ch()); i++;
    }
    return out;
  }

  // ─── TABLE RENDERER ──────────────────────────────────────────────────────────

  function buildTable(data, cols) {
    var wrap = mkEl('div','pw-tbl-wrap');
    if (!data || typeof data !== 'object') { wrap.textContent = String(data); return wrap; }

    var isArr = Array.isArray(data);
    var rows = isArr ? data : Object.entries(data).map(function(e) {
      if (typeof e[1]==='object'&&e[1]) { var o={'(index)':e[0]}; Object.assign(o,e[1]); return o; }
      return {'(index)':e[0],'Value':e[1]};
    });

    // Collect column names
    var allCols = ['(index)'];
    rows.forEach(function(r,i) {
      if (r && typeof r === 'object') Object.keys(r).forEach(function(k){ if(k!='(index)'&&allCols.indexOf(k)<0) allCols.push(k); });
      else if (allCols.indexOf('Value')<0) allCols.push('Value');
    });
    if (cols && cols.length) allCols = ['(index)'].concat(cols.filter(function(c){return c!='(index)';}));

    var tbl = document.createElement('table'); tbl.className='pw-tbl';
    var thead = document.createElement('thead'); var hr = document.createElement('tr');
    allCols.forEach(function(c) {
      var th = document.createElement('th'); th.textContent=c;
      var dir=1;
      th.onclick=function(){
        var rs=Array.from(tbl.tBodies[0].rows);
        var idx=allCols.indexOf(c);
        rs.sort(function(a,b){var at=(a.cells[idx]&&a.cells[idx].textContent)||'',bt=(b.cells[idx]&&b.cells[idx].textContent)||'';return dir*(isNaN(at-bt)?at.localeCompare(bt):(+at)-(+bt));});
        dir*=-1; rs.forEach(function(r){tbl.tBodies[0].appendChild(r);});
        tbl.querySelectorAll('th').forEach(function(t){t.textContent=t.textContent.replace(/ [▲▼]$/,'');});
        th.textContent=c+(dir<0?'  ▲':'  ▼');
      };
      hr.appendChild(th);
    });
    thead.appendChild(hr); tbl.appendChild(thead);

    var tbody = document.createElement('tbody');
    if (isArr) {
      data.forEach(function(item,i) {
        var tr=document.createElement('tr');
        var td0=document.createElement('td'); td0.className='pw-idx'; td0.textContent=String(i); tr.appendChild(td0);
        allCols.slice(1).forEach(function(c){ var td=document.createElement('td'); var v=(item&&typeof item==='object')?item[c]:(c==='Value'?item:undefined); td.appendChild(buildVal(v,1)); tr.appendChild(td); });
        tbody.appendChild(tr);
      });
    } else {
      Object.entries(data).forEach(function(kv) {
        var tr=document.createElement('tr');
        var td0=document.createElement('td'); td0.className='pw-idx'; td0.textContent=String(kv[0]); tr.appendChild(td0);
        allCols.slice(1).forEach(function(c){ var td=document.createElement('td'); var val=typeof kv[1]==='object'&&kv[1]?kv[1][c]:kv[1]; td.appendChild(buildVal(val,1)); tr.appendChild(td); });
        tbody.appendChild(tr);
      });
    }
    tbl.appendChild(tbody); wrap.appendChild(tbl);
    return wrap;
  }

  // ─── ENTRY CREATION ──────────────────────────────────────────────────────────

  function createEntry(type, args, extra) {
    var id = ++entryId_;
    var e = { id:id, type:type, args:args||[], ts:Date.now(), depth:groupDepth_, extra:extra||{} };
    entries.push(e);
    if (type === 'warn') warningCount_++;
    if (type === 'error' || type === 'assert') errorCount_++;
    if (entries.length > MAX_ENTRIES) {
      var dropped = entries.splice(0, entries.length - TRIM_TO);
      dropped.forEach(function(old) {
        if (old.type === 'warn') warningCount_--;
        if (old.type === 'error' || old.type === 'assert') errorCount_--;
      });
      var droppedSet = new Set(dropped);
      filtered = filtered.filter(function(old) { return !droppedSet.has(old); });
      pendingEntries_ = pendingEntries_.filter(function(old) { return !droppedSet.has(old); });
      filteredEntrySet_ = new WeakSet();
      filtered.forEach(function(old) { filteredEntrySet_.add(old); });
    }

    refilter1(e);
    scheduleAppend(e);
    updateBadges();

    // Android bridge (best-effort)
    try {
      if (g.AndroidConsole) {
        var msg = args.map(function(a){return quickPreview(a,0);}).join(' ');
        g.AndroidConsole.log(type, msg);
      }
    } catch(_) {}

    return e;
  }

  function refilter1(e) {
    if (matchesFilter(e)) {
      filtered.push(e);
      filteredEntrySet_.add(e);
    }
  }

  function matchesFilter(e) {
    if (filterLevel !== 'all' && e.type !== filterLevel &&
        !(filterLevel==='error'&&e.type==='assert')) return false;
    if (!searchText) return true;
    var text = e.args.map(function(a){return quickPreview(a,0);}).join(' ');
    if (searchRegex) {
      try { return new RegExp(searchText, searchCase?'':'i').test(text); }
      catch(_) { return false; }
    }
    return searchCase ? text.includes(searchText) : text.toLowerCase().includes(searchText.toLowerCase());
  }

  function refilterAll() {
    filtered = entries.filter(matchesFilter);
    filteredEntrySet_ = new WeakSet();
    filtered.forEach(function(e) { filteredEntrySet_.add(e); });
  }

  function scheduleAppend(e) {
    if (!isVisible_) return;
    pendingEntries_.push(e);
    if (!pendingRender_) {
      pendingRender_ = true;
      setTimeout(flushPendingEntries, BATCH_MS);
    }
  }

  function flushPendingEntries() {
    pendingRender_ = false;
    if (!logListEl_ || !isVisible_) {
      pendingEntries_.length = 0;
      return;
    }
    if (renderingAll_) {
      if (pendingEntries_.length && !pendingRender_) {
        pendingRender_ = true;
        setTimeout(flushPendingEntries, BATCH_MS);
      }
      return;
    }
    var toAdd = pendingEntries_.splice(0, RENDER_BATCH_SIZE);
    var frag = document.createDocumentFragment();
    toAdd.forEach(function(e) {
      if (filteredEntrySet_.has(e)) {
        frag.appendChild(buildEntryEl(e));
        renderedEntryCount_++;
      }
    });
    logListEl_.appendChild(frag);
    while (renderedEntryCount_ > renderLimit_) {
      var firstRendered = logListEl_.querySelector('.pw-e');
      if (!firstRendered) break;
      firstRendered.remove();
      renderedEntryCount_--;
    }
    refreshLoadOlderButton();
    if (autoScroll_ && logAreaEl_) logAreaEl_.scrollTop = logAreaEl_.scrollHeight;
    else if (newMsgEl_) newMsgEl_.style.display = 'block';
    if (pendingEntries_.length && !pendingRender_) {
      pendingRender_ = true;
      setTimeout(flushPendingEntries, BATCH_MS);
    }
  }

  function clearEntries() {
    entries.length = 0;
    filtered.length = 0;
    pendingEntries_.length = 0;
    pendingRender_ = false;
    warningCount_ = 0;
    errorCount_ = 0;
    filteredEntrySet_ = new WeakSet();
    renderToken_++;
    renderingAll_ = false;
    renderedEntryCount_ = 0;
    renderLimit_ = RENDER_WINDOW_SIZE;
    loadOlderBtn_ = null;
    if (logListEl_) logListEl_.innerHTML = '';
    updateBadges();
  }

  function pauseRendering() {
    renderToken_++;
    renderingAll_ = false;
    pendingEntries_.length = 0;
    pendingRender_ = false;
  }

  // ─── CONSOLE HOOKS ───────────────────────────────────────────────────────────

  var _orig = {};
  function hookAll() {
    if (instrumentationEnabled_) return;
    hookedMethodNames_.forEach(function(m) {
      try {
        originalMethods_[m] = console[m];
        _orig[m] = console[m] ? console[m].bind(console) : function(){};
      } catch(e) {
        originalMethods_[m] = undefined;
        _orig[m] = function(){};
      }
    });
    console.log = function() { var a=arga(arguments); createEntry('log',a); _orig.log.apply(console,arguments); };
    console.info = function() { var a=arga(arguments); createEntry('info',a); _orig.info.apply(console,arguments); };
    console.warn = function() { var a=arga(arguments); createEntry('warn',a); _orig.warn.apply(console,arguments); };
    console.error = function() { var a=arga(arguments); createEntry('error',a); _orig.error.apply(console,arguments); };
    console.debug = function() { var a=arga(arguments); createEntry('debug',a); _orig.debug.apply(console,arguments); };
    console.trace = function() {
      var a=arga(arguments);
      var stk = (new Error()).stack||'';
      createEntry('trace',a.length?a:['console.trace()'], {stack:stk});
      _orig.trace.apply(console,arguments);
    };
    console.clear = function() {
      clearEntries();
      createEntry('system',['Console was cleared']);
      _orig.clear.apply(console,arguments);
    };
    console.table = function(data,cols) {
      createEntry('table',[data],{cols:cols||null});
      _orig.table.apply(console,arguments);
    };
    console.group = function() {
      createEntry('group',arga(arguments),{collapsed:false});
      groupDepth_++;
      _orig.group.apply(console,arguments);
    };
    console.groupCollapsed = function() {
      createEntry('groupCollapsed',arga(arguments),{collapsed:true});
      groupDepth_++;
      _orig.groupCollapsed.apply(console,arguments);
    };
    console.groupEnd = function() {
      if(groupDepth_>0) groupDepth_--;
      createEntry('groupEnd',[]);
      _orig.groupEnd.apply(console,arguments);
    };
    console.count = function(label) {
      var l = label!==undefined ? String(label) : 'default';
      counters_[l] = (counters_[l]||0)+1;
      createEntry('count',[l+': '+counters_[l]]);
      _orig.count.apply(console,arguments);
    };
    console.countReset = function(label) {
      var l = label!==undefined ? String(label) : 'default';
      counters_[l] = 0;
      createEntry('count',[l+': 0']);
      _orig.countReset.apply(console,arguments);
    };
    console.assert = function(cond) {
      if(!cond) {
        var a = Array.prototype.slice.call(arguments,1);
        createEntry('assert', a.length ? ['Assertion failed: '+a[0]].concat(a.slice(1)) : ['Assertion failed']);
      }
      _orig.assert.apply(console,arguments);
    };
    console.time = function(label) {
      var l=label!==undefined?String(label):'default';
      timers_[l]=performance.now();
      _orig.time.apply(console,arguments);
    };
    console.timeLog = function(label) {
      var l=label!==undefined?String(label):'default';
      if(l in timers_) createEntry('time',[l+': '+(performance.now()-timers_[l]).toFixed(3)+'ms']);
      _orig.timeLog.apply(console,arguments);
    };
    console.timeEnd = function(label) {
      var l=label!==undefined?String(label):'default';
      if(l in timers_){ createEntry('time',[l+': '+(performance.now()-timers_[l]).toFixed(3)+'ms - timer ended']); delete timers_[l]; }
      _orig.timeEnd.apply(console,arguments);
    };
    console.dir = function(v) { createEntry('dir',[v]); _orig.dir.apply(console,arguments); };
    console.dirxml = function(v) { createEntry('dir',[v]); _orig.dirxml.apply(console,arguments); };

    // ── Save references so reapplyHooks_() can restore overridden methods ────
    hookedMethodNames_.forEach(function(m) { myHooks_[m] = console[m]; });
    instrumentationEnabled_ = true;
  }

  // Re-apply any of our hooks that the page has overridden since injection.
  // Called before every eval so that console.table/group/time/count always work.
  function reapplyHooks_() {
    if (!instrumentationEnabled_) return;
    Object.keys(myHooks_).forEach(function(m) {
      try { if (console[m] !== myHooks_[m]) console[m] = myHooks_[m]; } catch(_) {}
    });
  }

  function arga(a) { return Array.prototype.slice.call(a); }

  // ─── ERROR CAPTURE ───────────────────────────────────────────────────────────

  function setupErrors() {
    if (onErrorHook_) return;
    previousOnError_ = g.onerror;
    onErrorHook_ = function(msg, src, line, col, err) {
      try {
        if (err) createEntry('error',[err]);
        else createEntry('error',[(msg||'Script error')+(src?' @ '+src+(line?':'+line+(col?':'+col:''):''):'')]);
      } catch(_) {}
      return previousOnError_ ? previousOnError_.apply(this,arguments) : false;
    };
    g.onerror = onErrorHook_;
    unhandledRejectionHook_ = function(ev) {
      try {
        var r = ev.reason;
        createEntry('error', [r instanceof Error ? r : 'Unhandled rejection: '+quickPreview(r,0)]);
      } catch(_) {}
    };
    g.addEventListener('unhandledrejection', unhandledRejectionHook_);
  }

  function setInstrumentationEnabled(enabled) {
    if (enabled) {
      hookAll();
      setupErrors();
      return;
    }

    hookedMethodNames_.forEach(function(m) {
      try {
        if (console[m] === myHooks_[m]) console[m] = originalMethods_[m];
      } catch(_) {}
    });
    if (onErrorHook_) {
      if (g.onerror === onErrorHook_) g.onerror = previousOnError_;
      g.removeEventListener('unhandledrejection', unhandledRejectionHook_);
      previousOnError_ = null;
      onErrorHook_ = null;
      unhandledRejectionHook_ = null;
    }
    instrumentationEnabled_ = false;
  }

  // ─── EVALUATOR ───────────────────────────────────────────────────────────────

  function doEval(code) {
    addHist(code);
    histIdx_ = -1;
    createEntry('input', [code]);

    // Re-apply console hooks while the in-app console is actively evaluating code.
    reapplyHooks_();

    // ── Stage 1: expression mode ─────────────────────────────────────────────
    // Strip trailing semicolons/whitespace so "expr;" → "return(expr)" works.
    // Wrap the result in {__pw_v__: r} to prevent the async wrapper from
    // auto-awaiting a rejected Promise (so Promise.reject() shows as a Promise
    // object, not an uncaught error — exactly like Chrome DevTools).
    var trimCode = code.trim().replace(/;+\s*$/, '');
    var p = null;
    try {
      p = (0, eval)('(async function __pw__(){var __r__=('+trimCode+');return{__pw_v__:__r__}})()');
    } catch (_) {
      p = null; // parse-time SyntaxError: not a single expression → fall to stage 2
    }

    if (p !== null) {
      p.then(function(w) {
        var res = w.__pw_v__;
        $_ = res;
        createEntry('result', [res]);
      }).catch(function(runtimeErr) {
        // Expression was syntactically valid but threw at runtime
        createEntry('error', [runtimeErr]);
      });
      return;
    }

    // ── Stage 2: statement / program mode ───────────────────────────────────
    // Inject code directly into an async function body.  This is the most
    // reliable approach: it handles every JS statement form (const/let/var,
    // function/class declarations, for/while/do-while, if/switch/try-catch,
    // IIFEs, multi-statement blocks, top-level await) without any string
    // serialisation that could mangle template literals, regex, Unicode, etc.
    var stmtP = null;
    try {
      stmtP = (0, eval)('(async function __pw__(){'+code+'})()');
    } catch (e) {
      createEntry('error', [e]);
      return;
    }
    stmtP.then(function(res) {
      $_ = res;
      if (res !== undefined) createEntry('result', [res]);
    }).catch(function(err) {
      createEntry('error', [err]);
    });
  }

  // ─── HISTORY ─────────────────────────────────────────────────────────────────

  function loadHist() {
    try { var s=localStorage.getItem(HISTORY_KEY); if(s) history_=JSON.parse(s); } catch(_) {}
  }
  function addHist(code) {
    if (!code.trim()) return;
    var idx = history_.indexOf(code); if(idx>=0) history_.splice(idx,1);
    history_.unshift(code);
    if(history_.length>MAX_HISTORY) history_.length=MAX_HISTORY;
    try { localStorage.setItem(HISTORY_KEY,JSON.stringify(history_)); } catch(_) {}
  }

  // ─── AUTOCOMPLETE ────────────────────────────────────────────────────────────

  function getCompletions(input) {
    if (!input) return [];
    var dot = input.lastIndexOf('.');
    var base, prefix;
    if (dot >= 0) { base=input.slice(0,dot); prefix=input.slice(dot+1); }
    else { base=null; prefix=input; }
    var obj;
    if (base) { try{ obj=(0,eval)(base); } catch(_){ return []; } }
    else obj = g;
    if (obj==null) return [];
    var seen=new Set(), keys=[];
    try {
      var cur=obj;
      for(var d=0;d<4&&cur;d++){
        try{ Object.getOwnPropertyNames(cur).forEach(function(k){
          if(!seen.has(k)&&k.startsWith(prefix)){ seen.add(k); keys.push({k:k,t:typeof cur[k]}); }
        }); }catch(_){}
        try{ cur=Object.getPrototypeOf(cur); }catch(_){ cur=null; }
      }
    } catch(_) {}
    return keys.sort(function(a,b){return a.k<b.k?-1:1;}).slice(0,40);
  }

  // ─── CSS ─────────────────────────────────────────────────────────────────────

  var CSS_TEXT = [
  '#pw-con{position:fixed;bottom:0;left:0;right:0;height:55vh;min-height:180px;max-height:92vh;',
  'z-index:2147483647;display:flex;flex-direction:column;background:#1e1e1e;',
  'border-top:1px solid #3c3c3c;box-shadow:0 -4px 24px rgba(0,0,0,.6);',
  "font-family:'Menlo','Monaco','Consolas','Courier New',monospace;font-size:12px;color:#d4d4d4;}",
  '#pw-con.ph{display:none;}',
  '#pw-rzh{height:4px;background:#3c3c3c;cursor:ns-resize;flex-shrink:0;touch-action:none;}',
  '#pw-rzh:hover,#pw-rzh:active{background:#569cd6;}',
  '#pw-tb{display:flex;align-items:center;background:#2d2d30;border-bottom:1px solid #3c3c3c;',
  'height:28px;flex-shrink:0;padding:0 4px;gap:1px;overflow:hidden;}',
  '#pw-tb button{background:none;border:none;color:#858585;cursor:pointer;padding:2px 7px;',
  'border-radius:2px;font-size:11px;font-family:inherit;white-space:nowrap;}',
  '#pw-tb button:hover{background:rgba(255,255,255,.07);color:#d4d4d4;}',
  '#pw-tb button.on{color:#d4d4d4;border-bottom:2px solid #569cd6;}',
  '#pw-tb button.on.w{border-color:#dca700;color:#dca700;}',
  '#pw-tb button.on.e{border-color:#f44747;color:#f44747;}',
  '.pw-bdg{font-size:10px;padding:1px 5px;border-radius:8px;margin-left:1px;}',
  '#pw-bdg-w{background:#3d2d00;color:#dca700;}',
  '#pw-bdg-e{background:#4a1515;color:#f44747;}',
  '#pw-srch{background:#1e1e1e;border:1px solid #3c3c3c;color:#d4d4d4;padding:1px 6px;',
  'border-radius:2px;font-size:11px;font-family:inherit;width:140px;margin-left:auto;}',
  '#pw-srch:focus{outline:none;border-color:#569cd6;}',
  '#pw-btn-cl{color:#f44747!important;margin-left:3px;}',
  '#pw-btn-x{margin-left:2px;}',
  '#pw-la{flex:1;overflow-y:auto;overflow-x:hidden;position:relative;}',
  '#pw-ll{display:flex;flex-direction:column;}',
  '.pw-e{display:flex;align-items:flex-start;padding:2px 8px 2px 6px;',
  'border-bottom:1px solid rgba(255,255,255,.035);min-height:20px;}',
  '.pw-e:hover{background:rgba(255,255,255,.04);}',
  '.pw-e.ew{background:rgba(255,204,0,.07);border-left:2px solid #dca700;}',
  '.pw-e.ee,.pw-e.ea{background:rgba(255,0,0,.07);border-left:2px solid #f44747;}',
  '.pw-e.ei{border-left:2px solid #569cd6;}',
  '.pw-e.ed{opacity:.65;}',
  '.pw-e.einput{border-left:2px solid #569cd6;background:rgba(86,156,214,.06);}',
  '.pw-e.eresult{border-left:2px solid #4ec9b0;background:rgba(78,201,176,.05);}',
  '.pw-e.esystem{color:#858585;font-style:italic;}',
  '.pw-e.etrace{border-left:2px solid #c678dd;}',
  '.pw-e.etime,.pw-e.ecount{color:#858585;}',
  '.pw-e.egroup,.pw-e.egroupCollapsed{font-weight:600;}',
  '.pw-ico{flex-shrink:0;width:14px;font-size:10px;margin-top:2px;text-align:center;color:#858585;}',
  '.pw-ts{flex-shrink:0;color:#858585;font-size:10px;margin-top:3px;padding:0 5px 0 3px;white-space:nowrap;}',
  '.pw-ct{flex:1;word-break:break-word;white-space:pre-wrap;line-height:1.45;min-width:0;}',
  // Object tree
  '.pw-expandable{cursor:pointer;display:inline-flex;align-items:baseline;gap:2px;max-width:100%;}',
  '.pw-expandable:hover > .pw-arrow{color:#d4d4d4;}',
  '.pw-arrow{color:#858585;font-size:9px;user-select:none;flex-shrink:0;width:8px;}',
  '.pw-children{margin-left:14px;border-left:1px solid #3c3c3c;padding-left:2px;}',
  '.pw-row{display:flex;align-items:baseline;flex-wrap:wrap;gap:2px;padding:1px 2px;}',
  '.pw-row:hover{background:rgba(255,255,255,.04);}',
  '.pw-key{color:#9cdcfe;}',
  '.pw-more{color:#858585;font-style:italic;padding-left:6px;}',
  '.pw-muted{color:#858585;}',
  '.pw-src{font-size:11px;color:#858585;white-space:pre-wrap;word-break:break-all;',
  'margin:2px 0 2px 4px;max-height:180px;overflow:auto;border:1px solid #3c3c3c;padding:4px;}',
  '.pw-preview{color:#d4d4d4;}',
  // Type colors
  '.pw-str{color:#ce9178;}.pw-num{color:#b5cea8;}.pw-bool{color:#569cd6;}',
  '.pw-null,.pw-undef{color:#808080;font-style:italic;}.pw-sym{color:#4ec9b0;}',
  '.pw-func{color:#dcdcaa;}.pw-regex{color:#d16969;}.pw-date{color:#4ec9b0;}',
  '.pw-type{color:#4ec9b0;}.pw-promise{color:#4ec9b0;}',
  '.pw-p-pending{font-style:italic;color:#858585;}',
  '.pw-p-ok{font-style:italic;color:#4ec9b0;}',
  '.pw-p-err{font-style:italic;color:#f44747;}',
  '.pw-dom-tag{color:#4ec9b0;}.pw-dom-node{display:inline-flex;align-items:baseline;gap:2px;}',
  '.pw-err-block{display:flex;flex-direction:column;gap:1px;}',
  '.pw-err-msg{color:#f44747;}.pw-err-inline{color:#f44747;}',
  '.pw-stack{color:#858585;font-size:11px;}.pw-frame{color:#858585;padding-left:10px;}',
  '.pw-swatch{display:inline-block;width:10px;height:10px;border-radius:2px;',
  'border:1px solid rgba(255,255,255,.2);margin-right:3px;vertical-align:middle;}',
  // Table
  '.pw-tbl-wrap{overflow-x:auto;max-width:100%;}',
  '.pw-tbl{border-collapse:collapse;font-size:11px;}',
  '.pw-tbl th{background:#2d2d30;color:#d4d4d4;padding:3px 8px;border:1px solid #3c3c3c;cursor:pointer;white-space:nowrap;}',
  '.pw-tbl th:hover{background:#3c3f42;}.pw-tbl td{padding:2px 8px;border:1px solid #3c3c3c;color:#d4d4d4;}',
  '.pw-tbl tr:nth-child(even) td{background:rgba(255,255,255,.02);}',
  '.pw-idx{color:#858585;background:#252526;}',
  // Input bar — premium redesign
  '#pw-ib{display:flex;align-items:stretch;',
  'background:linear-gradient(180deg,#1a1a2e 0%,#20202e 100%);',
  'border-top:2px solid #3a3a5a;flex-shrink:0;position:relative;}',
  '#pw-prt{color:#569cd6;padding:11px 8px 11px 10px;flex-shrink:0;font-size:17px;',
  'line-height:1.4;user-select:none;font-weight:700;letter-spacing:-0.5px;}',
  '#pw-inp{flex:1;background:transparent;border:none;color:#e0e0f0;',
  "font-family:'Menlo','Monaco','Consolas','Courier New',monospace;font-size:13px;",
  'padding:11px 6px;resize:none;outline:none;min-height:46px;max-height:140px;line-height:1.5;',
  'overflow-y:auto;caret-color:#569cd6;letter-spacing:0.2px;}',
  // Autocomplete
  '#pw-ac{position:absolute;bottom:100%;left:0;background:#2d2d30;border:1px solid #3c3c3c;',
  'max-height:160px;overflow-y:auto;z-index:100;min-width:200px;',
  'box-shadow:0 -4px 12px rgba(0,0,0,.5);}',
  '.pw-aci{padding:3px 10px;cursor:pointer;color:#d4d4d4;font-size:12px;}',
  '.pw-aci:hover,.pw-aci.sel{background:#264f78;}',
  '.pw-acf::after{content:"()";color:#858585;margin-left:2px;font-size:10px;}',
  // New-message badge
  '#pw-nm{position:absolute;bottom:8px;right:12px;background:#569cd6;color:#fff;',
  'padding:3px 12px;border-radius:10px;cursor:pointer;font-size:11px;display:none;',
  'box-shadow:0 2px 8px rgba(0,0,0,.4);}',
  // Scrollbars
  '#pw-la::-webkit-scrollbar{width:6px;}#pw-la::-webkit-scrollbar-track{background:#1e1e1e;}',
  '#pw-la::-webkit-scrollbar-thumb{background:#3c3c3c;border-radius:3px;}',
  '#pw-inp::-webkit-scrollbar{width:4px;}#pw-inp::-webkit-scrollbar-thumb{background:#3c3c3c;}',
  // Highlight
  '.ph-kw{color:#569cd6;}.ph-s{color:#ce9178;}.ph-n{color:#b5cea8;}',
  '.ph-c{color:#6a9955;}.ph-bi{color:#4ec9b0;}',
  // ── Action bar (above filter chips) ──────────────────────────────────────
  '#pw-act{display:flex;align-items:center;background:#16161e;border-bottom:1px solid #2a2a3a;',
  'height:34px;flex-shrink:0;padding:0 8px;gap:2px;}',
  '#pw-act-label{flex:1;color:#569cd6;font-size:10px;font-weight:700;letter-spacing:.8px;',
  'text-transform:uppercase;font-family:inherit;user-select:none;padding-left:2px;}',
  '.pw-ab{background:none;border:none;cursor:pointer;padding:5px 8px;border-radius:5px;',
  'color:#6e7a8a;font-size:15px;line-height:1;font-family:inherit;transition:all .15s;',
  'display:flex;align-items:center;gap:4px;white-space:nowrap;}',
  '.pw-ab:hover{background:rgba(255,255,255,.08);}',
  '.pw-ab-copy:hover{color:#4ec9b0;background:rgba(78,201,176,.12);}',
  '.pw-ab-copy.flash{color:#4ec9b0;background:rgba(78,201,176,.18);}',
  '.pw-ab-back:hover{color:#f44747;background:rgba(244,71,71,.12);}',
  '.pw-ab-coll:hover{color:#dca700;background:rgba(220,167,0,.12);}',
  '.pw-ab-clr:hover{color:#f44747;background:rgba(244,71,71,.12);}',
  '.pw-ab-clr.flash{color:#4ec9b0;background:rgba(78,201,176,.12);}',
  '.pw-ab-lbl{font-size:10px;font-weight:600;letter-spacing:.3px;}',
  // ── Paste-and-run button (premium) ───────────────────────────────────────
  '#pw-paste-run{background:none;border:none;cursor:pointer;padding:0 16px;',
  'color:#569cd6;display:flex;align-items:center;justify-content:center;',
  'border-left:1px solid #3a3a5a;flex-shrink:0;align-self:stretch;',
  'transition:color .15s,background .15s,transform .1s;}',
  '#pw-paste-run:hover{color:#4ec9b0;background:rgba(78,201,176,.12);}',
  '#pw-paste-run:active{background:rgba(78,201,176,.22);transform:scale(.9);}',
  '#pw-paste-run.flash{color:#4ec9b0;background:rgba(78,201,176,.18);}',
  // ── Per-entry copy button ─────────────────────────────────────────────────
  '.pw-e-cp{flex-shrink:0;background:none;border:none;cursor:pointer;',
  'width:20px;height:20px;border-radius:3px;color:transparent;font-size:12px;',
  'display:flex;align-items:center;justify-content:center;',
  'transition:background .12s,color .12s;margin-left:2px;margin-top:1px;align-self:flex-start;}',
  '.pw-e:hover .pw-e-cp{color:#555e6b;}',
  '.pw-e-cp:hover{background:rgba(78,201,176,.15)!important;color:#4ec9b0!important;}',
  '.pw-e-cp.pw-copied{color:#4ec9b0!important;background:rgba(78,201,176,.18)!important;}',
  // ── Collapse bubble ───────────────────────────────────────────────────────
  '#pw-bubble{position:fixed;bottom:90px;right:14px;z-index:2147483646;',
  'width:50px;height:50px;border-radius:50%;',
  'background:linear-gradient(145deg,#1e2030,#2d2d40);',
  'border:1.5px solid #3a3a5a;',
  'box-shadow:0 6px 24px rgba(0,0,0,.8),0 0 0 1px rgba(86,156,214,.15);',
  'display:none;align-items:center;justify-content:center;',
  'cursor:pointer;user-select:none;touch-action:none;',
  'transition:box-shadow .2s,transform .1s;}',
  '#pw-bubble:hover{box-shadow:0 8px 28px rgba(0,0,0,.9),0 0 0 2px rgba(86,156,214,.4);',
  'transform:scale(1.06);}',
  '#pw-bubble:active{transform:scale(.94);}',
  '#pw-bubble-icon{display:flex;align-items:center;justify-content:center;',
  'pointer-events:none;width:32px;height:32px;}',
  '#pw-bubble-badge{position:absolute;top:-3px;right:-3px;',
  'background:linear-gradient(135deg,#f44747,#c0392b);color:#fff;',
  'font-size:9px;font-weight:700;min-width:16px;height:16px;border-radius:8px;',
  'display:none;align-items:center;justify-content:center;padding:0 3px;',
  'font-family:inherit;pointer-events:none;',
  'box-shadow:0 2px 6px rgba(0,0,0,.5);}',
  ].join('');

  // ─── COPY HELPERS ────────────────────────────────────────────────────────────

  function copyText(t) {
    try { navigator.clipboard.writeText(t); } catch(_) {
      var ta = document.createElement('textarea');
      ta.value = t;
      ta.style.cssText = 'position:fixed;top:-9999px;left:-9999px;opacity:0;pointer-events:none';
      document.body.appendChild(ta); ta.select();
      try { document.execCommand('copy'); } catch(_) {}
      document.body.removeChild(ta);
    }
  }

  // Type-aware text serializer for copy/export — never uses raw JSON.stringify on
  // special objects that serialize as "{}" (Map, Set, Date, RegExp, Error, etc.)
  function serializeForCopy(v, depth) {
    depth = depth == null ? 0 : depth;
    if (v === null)      return 'null';
    if (v === undefined) return 'undefined';
    var t = typeof v;
    if (t === 'string')  return depth > 0 ? '"' + escStr(v) + '"' : v;
    if (t === 'number' || t === 'boolean' || t === 'bigint') return String(v);
    if (t === 'symbol')  return v.toString();
    if (t === 'function') return 'ƒ ' + (v.name || 'anonymous') + '()';
    if (v instanceof Error)  return v.name + ': ' + v.message + (v.stack ? '\n' + v.stack : '');
    if (v instanceof Date)   return v.toISOString();
    if (v instanceof RegExp) return v.toString();
    if (depth > 2) return quickPreview(v, depth);
    if (v instanceof Map) {
      if (!v.size) return 'Map(0) {}';
      var parts = []; v.forEach(function(val, key) { parts.push(serializeForCopy(key,depth+1)+' => '+serializeForCopy(val,depth+1)); });
      return 'Map(' + v.size + ') {' + parts.join(', ') + '}';
    }
    if (v instanceof Set) {
      if (!v.size) return 'Set(0) {}';
      var parts = []; v.forEach(function(val) { parts.push(serializeForCopy(val,depth+1)); });
      return 'Set(' + v.size + ') {' + parts.join(', ') + '}';
    }
    if (Array.isArray(v)) {
      if (!v.length) return '[]';
      var parts = v.slice(0, 20).map(function(x) { return serializeForCopy(x, depth+1); });
      if (v.length > 20) parts.push('… '+(v.length-20)+' more');
      return '[' + parts.join(', ') + ']';
    }
    try {
      var str = JSON.stringify(v, null, 2);
      // JSON.stringify returns "{}" for Map/Set/WeakMap/etc — already handled above.
      // For plain objects it gives the right output.
      return str || String(v);
    } catch (_) { return String(v); }
  }

  function getEntryText(e) {
    var ts = fmtTs(e.ts);
    var tag = e.type.toUpperCase();
    var prefix = '[' + ts + '] [' + tag + '] ';

    if (e.type === 'input')  return '> ' + (e.args[0] || '');
    if (e.type === 'result') return '<- ' + serializeForCopy(e.args[0]);
    if (e.type === 'table') {
      return prefix + '(table)\n' + serializeForCopy(e.args[0]);
    }

    var msg = e.args.map(function(a) { return serializeForCopy(a); }).join(' ');
    var out = prefix + msg;
    if (e.extra && e.extra.stack) out += '\n' + e.extra.stack;
    return out;
  }

  function copyAllFiltered() {
    var text = filtered.map(getEntryText).join('\n');
    copyText(text || '(no entries)');
  }

  function copyEntry(e) {
    copyText(getEntryText(e));
  }

  // ─── BUBBLE ──────────────────────────────────────────────────────────────────

  var bubbleEl_ = null;
  var bubbleBadgeEl_ = null;

  function buildBubble() {
    if (document.getElementById('pw-bubble')) return document.getElementById('pw-bubble');
    var bbl = mkEl('div'); bbl.id = 'pw-bubble';

    var icon = mkEl('div'); icon.id = 'pw-bubble-icon';
    // Terminal / console SVG icon — fills the bubble cleanly
    icon.innerHTML = '<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 24 24" width="30" height="30" fill="none" stroke-linecap="round" stroke-linejoin="round">'
      + '<rect x="2" y="3" width="20" height="18" rx="3" fill="#0d1117" stroke="#569cd6" stroke-width="1.6"/>'
      + '<polyline points="6 8.5 11 13 6 17.5" fill="none" stroke="#4ec9b0" stroke-width="2"/>'
      + '<line x1="13" y1="17.5" x2="19" y2="17.5" stroke="#4ec9b0" stroke-width="2"/>'
      + '</svg>';
    bbl.appendChild(icon);

    var badge = mkEl('div'); badge.id = 'pw-bubble-badge';
    bbl.appendChild(badge);
    bubbleBadgeEl_ = badge;

    // Drag logic
    var dragged_ = false;
    var startX_, startY_, origLeft_, origBottom_;

    function getPos() {
      var r = bbl.getBoundingClientRect();
      return { l: r.left, t: r.top };
    }
    function applyPos(left, top) {
      var maxL = g.innerWidth  - bbl.offsetWidth  - 4;
      var maxT = g.innerHeight - bbl.offsetHeight - 4;
      left = Math.max(4, Math.min(maxL, left));
      top  = Math.max(4, Math.min(maxT, top));
      bbl.style.left   = left + 'px';
      bbl.style.top    = top  + 'px';
      bbl.style.right  = 'auto';
      bbl.style.bottom = 'auto';
    }

    function onStart(cx, cy) {
      dragged_ = false;
      var p = getPos();
      startX_ = cx; startY_ = cy;
      origLeft_ = p.l; origBottom_ = p.t;
    }
    function onMove(cx, cy) {
      var dx = cx - startX_, dy = cy - startY_;
      if (!dragged_ && Math.abs(dx) < 4 && Math.abs(dy) < 4) return;
      dragged_ = true;
      applyPos(origLeft_ + dx, origBottom_ + dy);
    }
    function onEnd() {
      if (!dragged_) { expandFromBubble(); }
    }

    bbl.addEventListener('mousedown', function(e) {
      e.preventDefault();
      onStart(e.clientX, e.clientY);
      var mm = function(e) { onMove(e.clientX, e.clientY); };
      var mu = function() { document.removeEventListener('mousemove', mm); document.removeEventListener('mouseup', mu); onEnd(); };
      document.addEventListener('mousemove', mm);
      document.addEventListener('mouseup', mu);
    });
    bbl.addEventListener('touchstart', function(e) {
      onStart(e.touches[0].clientX, e.touches[0].clientY);
      e.preventDefault();
    }, { passive: false });
    bbl.addEventListener('touchmove', function(e) {
      onMove(e.touches[0].clientX, e.touches[0].clientY);
      e.preventDefault();
    }, { passive: false });
    bbl.addEventListener('touchend', function(e) {
      e.preventDefault(); onEnd();
    }, { passive: false });

    document.body.appendChild(bbl);
    bubbleEl_ = bbl;
    return bbl;
  }

  function collapseToMini() {
    if (!panelEl_) return;
    panelEl_.classList.add('ph');
    isVisible_ = false;
    pauseRendering();
    if (!bubbleEl_) buildBubble();
    bubbleEl_.style.display = 'flex';
    updateBubbleBadge();
    try { if (g.AndroidConsole && g.AndroidConsole.onHide) g.AndroidConsole.onHide(); } catch(_) {}
  }

  function expandFromBubble() {
    if (bubbleEl_) bubbleEl_.style.display = 'none';
    if (!panelEl_) panelEl_ = buildUI();
    panelEl_.classList.remove('ph');
    isVisible_ = true;
    refilterAll(); renderAll(); updateBadges();
    setTimeout(function() { if (inputEl_) inputEl_.focus(); }, 60);
    try { if (g.AndroidConsole && g.AndroidConsole.onShow) g.AndroidConsole.onShow(); } catch(_) {}
  }

  function updateBubbleBadge() {
    if (!bubbleBadgeEl_) return;
    var ec = errorCount_;
    if (ec > 0) {
      bubbleBadgeEl_.textContent = ec > 99 ? '99+' : String(ec);
      bubbleBadgeEl_.style.display = 'flex';
    } else {
      bubbleBadgeEl_.style.display = 'none';
    }
  }

  // ─── UI BUILD ────────────────────────────────────────────────────────────────

  var ICONS = {
    log:'', info:'ℹ', warn:'⚠', error:'✖', debug:'◌',
    trace:'⋮', input:'▶', result:'◀', table:'▦', dir:'',
    group:'▼', groupCollapsed:'▶', groupEnd:'', count:'#',
    time:'⏱', assert:'✖', system:'', dirxml:''
  };

  function fmtTs(ms) {
    var d=new Date(ms), h=d.getHours(), m=d.getMinutes(), s=d.getSeconds(), ms2=d.getMilliseconds();
    return (h<10?'0'+h:h)+':'+(m<10?'0'+m:m)+':'+(s<10?'0'+s:s)+'.'+(ms2<10?'00'+ms2:ms2<100?'0'+ms2:ms2);
  }

  function buildEntryEl(e) {
    var row = mkEl('div','pw-e e'+e.type);
    if (e.type==='assert') row.classList.add('ee');
    if (e.depth>0) row.style.paddingLeft=(6+e.depth*16)+'px';

    row.appendChild(mkEl('span','pw-ico',ICONS[e.type]||''));
    row.appendChild(mkEl('span','pw-ts',fmtTs(e.ts)));

    var ct = mkEl('div','pw-ct');
    if (e.type==='table') {
      ct.appendChild(buildTable(e.args[0], e.extra.cols));
    } else if (e.type==='system') {
      ct.textContent = e.args[0]||'';
    } else if (e.type==='groupEnd') {
      // no content
    } else if (e.type==='trace' && e.extra.stack) {
      var label = e.args.length ? e.args.map(function(a){return quickPreview(a,0);}).join(' ') : 'console.trace()';
      ct.textContent = label;
      var st = mkEl('div','pw-stack');
      parseStack(e.extra.stack).forEach(function(f){
        st.appendChild(mkEl('div','pw-frame','    at '+f.fn+' ('+f.file+':'+f.line+':'+f.col+')'));
      });
      ct.appendChild(st);
    } else if (e.type==='input') {
      // syntax-highlighted input
      var pre = mkEl('span');
      pre.innerHTML = highlight(e.args[0]||'');
      ct.appendChild(pre);
    } else {
      var args = e.args;
      // Apply format specifiers
      var nodes;
      if (args.length>0 && typeof args[0]==='string' && args[0].indexOf('%')>=0) {
        nodes = applyFmt(args);
      } else {
        nodes = args.map(function(a){return buildVal(a,0);});
      }
      nodes.forEach(function(n,i){ if(i>0)ct.appendChild(document.createTextNode(' ')); ct.appendChild(n); });
    }
    row.appendChild(ct);

    // Per-entry copy button (revealed on row hover)
    var cpBtn = document.createElement('button');
    cpBtn.className = 'pw-e-cp';
    cpBtn.title = 'Copy entry';
    cpBtn.textContent = '⎘';
    (function(entry, btn) {
      btn.addEventListener('click', function(ev) {
        ev.stopPropagation();
        copyEntry(entry);
        btn.classList.add('pw-copied');
        btn.textContent = '✓';
        setTimeout(function() { btn.classList.remove('pw-copied'); btn.textContent = '⎘'; }, 1200);
      });
    }(e, cpBtn));
    row.appendChild(cpBtn);

    return row;
  }

  function refreshLoadOlderButton() {
    if (!logListEl_) return;
    var olderCount = Math.max(0, filtered.length - renderedEntryCount_);
    if (olderCount <= 0) {
      if (loadOlderBtn_) loadOlderBtn_.remove();
      loadOlderBtn_ = null;
      return;
    }
    if (!loadOlderBtn_) {
      loadOlderBtn_ = document.createElement('button');
      loadOlderBtn_.type = 'button';
      loadOlderBtn_.className = 'pw-load-older';
      loadOlderBtn_.style.cssText =
        'display:block;width:100%;padding:9px;margin:4px 0 8px;border:1px solid #3c3c3c;' +
        'border-radius:7px;background:#252526;color:#9da1a6;font-size:12px;' +
        'font-family:inherit;text-align:center;';
      loadOlderBtn_.addEventListener('click', function() {
        autoScroll_ = false;
        renderLimit_ = Math.min(filtered.length, renderLimit_ + RENDER_WINDOW_SIZE);
        renderAll(false);
      });
      logListEl_.insertBefore(loadOlderBtn_, logListEl_.firstChild);
    }
    loadOlderBtn_.textContent = 'Load earlier messages · ' + olderCount;
  }

  function renderAll(resetWindow) {
    if (!logListEl_) return;
    if (resetWindow !== false) renderLimit_ = RENDER_WINDOW_SIZE;

    var token = ++renderToken_;
    var snapshot = filtered.slice();
    var start = Math.max(0, snapshot.length - renderLimit_);
    var visibleEntries = snapshot.slice(start);
    var index = 0;
    pendingEntries_.length = 0;
    logListEl_.innerHTML = '';
    loadOlderBtn_ = null;
    renderedEntryCount_ = 0;
    renderingAll_ = true;

    function appendNextBatch() {
      if (token !== renderToken_ || !logListEl_) return;
      if (!isVisible_) {
        renderingAll_ = false;
        return;
      }

      var end = Math.min(index + RENDER_BATCH_SIZE, visibleEntries.length);
      var fragment = document.createDocumentFragment();
      for (; index < end; index++) {
        fragment.appendChild(buildEntryEl(visibleEntries[index]));
        renderedEntryCount_++;
      }
      logListEl_.appendChild(fragment);

      if (index < visibleEntries.length) {
        setTimeout(appendNextBatch, BATCH_MS);
        return;
      }

      renderingAll_ = false;
      refreshLoadOlderButton();
      if (autoScroll_ && logAreaEl_) logAreaEl_.scrollTop = logAreaEl_.scrollHeight;
      if (pendingEntries_.length && !pendingRender_) {
        pendingRender_ = true;
        setTimeout(flushPendingEntries, BATCH_MS);
      }
    }

    appendNextBatch();
  }

  function syncNativeBadge() {
    if (!g.AndroidConsole || !g.AndroidConsole.updateBadge) return;
    var remaining = 1000 - (Date.now() - lastNativeBadgeSync_);
    if (remaining > 0) {
      if (nativeBadgeSyncTimer_ === null) {
        nativeBadgeSyncTimer_ = setTimeout(function() {
          nativeBadgeSyncTimer_ = null;
          syncNativeBadge();
        }, remaining);
      }
      return;
    }

    lastNativeBadgeSync_ = Date.now();
    try {
      g.AndroidConsole.updateBadge(entries.length, errorCount_, warningCount_);
    } catch(_) {}
  }

  function updateBadges() {
    var wc = warningCount_;
    var ec = errorCount_;
    var bw = document.getElementById('pw-bdg-w');
    var be = document.getElementById('pw-bdg-e');
    if (bw) { bw.textContent=wc; bw.style.display=wc?'inline':'none'; }
    if (be) { be.textContent=ec; be.style.display=ec?'inline':'none'; }
    syncNativeBadge();
    // Sync bubble badge
    updateBubbleBadge();
  }

  var acItems_ = [], acIdx_ = -1;

  function buildUI() {
    // Style
    var styleEl = document.createElement('style');
    styleEl.id = 'pw-css'; styleEl.textContent = CSS_TEXT;
    document.head.appendChild(styleEl);

    // Panel
    var panel = mkEl('div'); panel.id='pw-con'; panel.classList.add('ph');

    // Resize handle
    var rzh = mkEl('div'); rzh.id='pw-rzh'; panel.appendChild(rzh);

    // ── Action bar (above filter chips) ──────────────────────────────────
    var act = mkEl('div'); act.id='pw-act';

    var actLabel = mkEl('span'); actLabel.id='pw-act-label'; actLabel.textContent='JS Console';
    act.appendChild(actLabel);

    // Copy All button
    var copyAllBtn = document.createElement('button');
    copyAllBtn.className='pw-ab pw-ab-copy';
    copyAllBtn.title='Copy all visible entries';
    copyAllBtn.innerHTML='<span style="font-size:14px">⎘</span><span class="pw-ab-lbl">Copy All</span>';
    copyAllBtn.addEventListener('click', function() {
      copyAllFiltered();
      copyAllBtn.classList.add('flash');
      copyAllBtn.innerHTML='<span style="font-size:14px">✓</span><span class="pw-ab-lbl">Copied!</span>';
      setTimeout(function() {
        copyAllBtn.classList.remove('flash');
        copyAllBtn.innerHTML='<span style="font-size:14px">⎘</span><span class="pw-ab-lbl">Copy All</span>';
      }, 1400);
    });
    act.appendChild(copyAllBtn);

    // Clear All button
    var clearAllBtn = document.createElement('button');
    clearAllBtn.className='pw-ab pw-ab-clr';
    clearAllBtn.title='Clear all log entries';
    clearAllBtn.innerHTML='<svg xmlns="http://www.w3.org/2000/svg" width="13" height="13" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round" stroke-linejoin="round"><polyline points="3 6 5 6 21 6"/><path d="M19 6l-1 14H6L5 6"/><path d="M10 11v6"/><path d="M14 11v6"/><path d="M9 6V4h6v2"/></svg><span class="pw-ab-lbl">Clear</span>';
    clearAllBtn.addEventListener('click', function() {
      clearEntries();
      clearAllBtn.classList.add('flash');
      clearAllBtn.innerHTML='<span style="font-size:13px">✓</span><span class="pw-ab-lbl">Cleared!</span>';
      setTimeout(function() {
        clearAllBtn.classList.remove('flash');
        clearAllBtn.innerHTML='<svg xmlns="http://www.w3.org/2000/svg" width="13" height="13" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round" stroke-linejoin="round"><polyline points="3 6 5 6 21 6"/><path d="M19 6l-1 14H6L5 6"/><path d="M10 11v6"/><path d="M14 11v6"/><path d="M9 6V4h6v2"/></svg><span class="pw-ab-lbl">Clear</span>';
      }, 1400);
    });
    act.appendChild(clearAllBtn);

    // Collapse to bubble button
    var collBtn = document.createElement('button');
    collBtn.className='pw-ab pw-ab-coll';
    collBtn.title='Minimise to floating bubble';
    collBtn.innerHTML='<span style="font-size:15px">⊟</span>';
    collBtn.addEventListener('click', function() { collapseToMini(); });
    act.appendChild(collBtn);

    // Back / Close button
    var backBtn = document.createElement('button');
    backBtn.className='pw-ab pw-ab-back';
    backBtn.title='Close console (back to settings)';
    backBtn.innerHTML='<span style="font-size:15px">✕</span>';
    backBtn.addEventListener('click', function() { hide(); });
    act.appendChild(backBtn);

    panel.appendChild(act);

    // Toolbar (filter chips)
    var tb = mkEl('div'); tb.id='pw-tb';
    var fDefs = [{id:'all',lbl:'All'},{id:'log',lbl:'Log'},{id:'info',lbl:'Info'},
                 {id:'warn',lbl:'Warn'},{id:'error',lbl:'Errors'},{id:'debug',lbl:'Debug'}];
    var fBtns = {};
    fDefs.forEach(function(f) {
      var b = document.createElement('button');
      b.textContent=f.lbl; b.className=(f.id==='all'?'on':'')+(f.id==='warn'?' w':f.id==='error'?' e':'');
      b.onclick=function(){
        Object.values(fBtns).forEach(function(x){x.classList.remove('on');});
        b.classList.add('on'); filterLevel=f.id; refilterAll(); renderAll();
      };
      fBtns[f.id]=b; tb.appendChild(b);
    });

    var bdgW = mkEl('span','pw-bdg',''); bdgW.id='pw-bdg-w'; bdgW.style.display='none'; tb.appendChild(bdgW);
    var bdgE = mkEl('span','pw-bdg',''); bdgE.id='pw-bdg-e'; bdgE.style.display='none'; tb.appendChild(bdgE);

    var srch = document.createElement('input'); srch.id='pw-srch'; srch.type='search'; srch.placeholder='Filter';
    srch.oninput=function(){ searchText=srch.value; refilterAll(); renderAll(); };
    tb.appendChild(srch);

    var clrBtn = document.createElement('button'); clrBtn.id='pw-btn-cl'; clrBtn.textContent='⊘ Clear';
    clrBtn.onclick=function(){ clearEntries(); };
    tb.appendChild(clrBtn);

    var xBtn = document.createElement('button'); xBtn.id='pw-btn-x'; xBtn.textContent='✕';
    xBtn.onclick=function(){ hide(); };
    tb.appendChild(xBtn);

    panel.appendChild(tb);

    // Log area
    var la = mkEl('div'); la.id='pw-la'; logAreaEl_=la;
    var ll = mkEl('div'); ll.id='pw-ll'; logListEl_=ll; la.appendChild(ll);

    var nm = mkEl('div'); nm.id='pw-nm'; nm.textContent='↓ New messages';
    nm.onclick=function(){ autoScroll_=true; la.scrollTop=la.scrollHeight; nm.style.display='none'; };
    la.appendChild(nm); newMsgEl_=nm;

    la.addEventListener('scroll',function(){
      var atB = la.scrollHeight - la.scrollTop - la.clientHeight < 30;
      autoScroll_=atB; if(atB&&nm) nm.style.display='none';
    });

    panel.appendChild(la);

    // Input bar
    var ib = mkEl('div'); ib.id='pw-ib';
    var prt = mkEl('div'); prt.id='pw-prt'; prt.textContent='>'; ib.appendChild(prt);

    var inp = document.createElement('textarea'); inp.id='pw-inp'; inp.rows=1;
    inp.placeholder='// Enter JS…'; inp.spellcheck=false; inputEl_=inp;

    inp.oninput=function(){
      inp.style.height='auto'; inp.style.height=Math.min(inp.scrollHeight,120)+'px';
      updateAC();
    };
    inp.onkeydown=function(ev) {
      if (ev.key==='Enter'&&!ev.shiftKey) {
        ev.preventDefault(); var code=inp.value.trim();
        if (code) { hideAC(); doEval(code); inp.value=''; inp.style.height=''; }
        return;
      }
      if (ev.key==='Enter'&&ev.ctrlKey) {
        ev.preventDefault(); var code=inp.value.trim();
        if (code) { hideAC(); doEval(code); inp.value=''; inp.style.height=''; }
        return;
      }
      if (ev.key==='ArrowUp'&&!ev.shiftKey) { ev.preventDefault(); navHist(1); return; }
      if (ev.key==='ArrowDown'&&!ev.shiftKey) { ev.preventDefault(); navHist(-1); return; }
      if (ev.key==='l'&&ev.ctrlKey) { ev.preventDefault(); clearEntries(); return; }
      if (ev.key==='Tab') {
        ev.preventDefault();
        var sel=document.querySelector('.pw-aci.sel');
        if(sel) applyAC(sel.dataset.val||sel.textContent.replace(/\(\)$/,''));
        else inp.value+='  ';
        hideAC(); return;
      }
      if (ev.key==='ArrowDown'&&acItems_.length) { ev.preventDefault(); acIdx_=Math.min(acIdx_+1,acItems_.length-1); refreshACsel(); return; }
      if (ev.key==='ArrowUp'&&acItems_.length) { ev.preventDefault(); acIdx_=Math.max(acIdx_-1,0); refreshACsel(); return; }
      if (ev.key==='Escape') { hideAC(); }
    };
    ib.appendChild(inp);

    // Paste + Run button (premium — larger icon, Android-native clipboard bridge)
    var pasteRunBtn = document.createElement('button');
    pasteRunBtn.id='pw-paste-run';
    pasteRunBtn.title='Paste from clipboard & run instantly';
    // Larger clipboard SVG with a ▶ play badge overlay
    pasteRunBtn.innerHTML=
      '<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 24 24" width="22" height="22" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">'
      +'<path d="M16 4h2a2 2 0 0 1 2 2v14a2 2 0 0 1-2 2H6a2 2 0 0 1-2-2V6a2 2 0 0 1 2-2h2"/>'
      +'<rect x="8" y="2" width="8" height="4" rx="1.5" ry="1.5"/>'
      +'<polyline points="9.5 13.5 11.5 15.5 15.5 11.5" stroke-width="2"/>'
      +'</svg>';

    function runPasted(code) {
      code = (code||'').trim();
      if (!code) return;
      hideAC();
      // Flash the button teal
      pasteRunBtn.classList.add('flash');
      setTimeout(function(){ pasteRunBtn.classList.remove('flash'); }, 600);
      doEval(code);
      if (inputEl_) { inputEl_.value=''; inputEl_.style.height=''; }
    }

    pasteRunBtn.addEventListener('click', function() {
      // 1️⃣ Android native bridge — most reliable inside WebView (any URL scheme)
      try {
        if (g.AndroidConsole && typeof g.AndroidConsole.getClipboard === 'function') {
          var txt = g.AndroidConsole.getClipboard();
          if (txt && txt.trim()) { runPasted(txt); return; }
        }
      } catch(_) {}

      // 2️⃣ Clipboard API (works on HTTPS / localhost)
      try {
        navigator.clipboard.readText().then(function(txt) {
          if (txt && txt.trim()) { runPasted(txt); }
          else if (inputEl_) inputEl_.focus();
        }).catch(function() {
          // 3️⃣ Last resort: focus input so user can long-press paste manually
          if (inputEl_) inputEl_.focus();
        });
      } catch(_) {
        if (inputEl_) inputEl_.focus();
      }
    });
    ib.appendChild(pasteRunBtn);

    // Autocomplete dropdown
    var ac = mkEl('div'); ac.id='pw-ac'; ac.style.display='none'; acDropEl_=ac;
    ib.appendChild(ac);

    panel.appendChild(ib);
    document.body.appendChild(panel);

    setupResize(rzh, panel);
    return panel;
  }

  function updateAC() {
    var val = inputEl_ ? inputEl_.value : '';
    var completions = getCompletions(val);
    if (!completions.length || !val || !acDropEl_) { hideAC(); return; }
    acDropEl_.innerHTML=''; acItems_=[]; acIdx_=-1;
    completions.forEach(function(c) {
      var item = mkEl('div','pw-aci'); item.dataset.val=c.k;
      item.textContent = c.k; if(c.t==='function') item.classList.add('pw-acf');
      item.onmousedown=function(e){e.preventDefault();applyAC(c.k);};
      acItems_.push(item); acDropEl_.appendChild(item);
    });
    acDropEl_.style.display='block';
  }

  function hideAC() { if(acDropEl_) acDropEl_.style.display='none'; acItems_=[]; acIdx_=-1; }

  function applyAC(val) {
    if (!inputEl_) return;
    var cur=inputEl_.value, dot=cur.lastIndexOf('.');
    inputEl_.value = dot>=0 ? cur.slice(0,dot+1)+val : val;
    hideAC(); inputEl_.focus();
  }

  function refreshACsel() {
    acItems_.forEach(function(it,i){ it.classList.toggle('sel',i===acIdx_); });
  }

  function navHist(dir) {
    if (!history_.length) return;
    if (histIdx_===-1&&dir>0) { savedInput_=inputEl_?inputEl_.value:''; histIdx_=0; }
    else histIdx_=Math.max(-1,Math.min(history_.length-1,histIdx_+dir));
    if (inputEl_) inputEl_.value = histIdx_>=0 ? history_[histIdx_] : savedInput_;
  }

  function setupResize(handle, panel) {
    var sy, sh;
    function start(y) { sy=y; sh=panel.offsetHeight; }
    function move(y) { panel.style.height=Math.max(150,Math.min(g.innerHeight*.92,sh-(y-sy)))+'px'; }
    handle.addEventListener('mousedown',function(e){start(e.clientY); var mm=function(e){move(e.clientY);}; var mu=function(){document.removeEventListener('mousemove',mm);document.removeEventListener('mouseup',mu);}; document.addEventListener('mousemove',mm); document.addEventListener('mouseup',mu);});
    handle.addEventListener('touchstart',function(e){start(e.touches[0].clientY);e.preventDefault();},{passive:false});
    handle.addEventListener('touchmove',function(e){move(e.touches[0].clientY);e.preventDefault();},{passive:false});
  }

  // ─── DEVTOOLS HELPERS ────────────────────────────────────────────────────────

  function injectHelpers() {
    try {
      Object.defineProperty(g,'$_',{get:function(){return $_;},configurable:true});
      ['$0','$1','$2','$3','$4'].forEach(function(n,i){
        Object.defineProperty(g,n,{get:function(){return $refs_[i];},configurable:true});
      });
    } catch(_) {}
    if (!g.$)  g.$ = function(s,ctx){return(ctx||document).querySelector(s);};
    if (!g.$$) g.$$ = function(s,ctx){return Array.from((ctx||document).querySelectorAll(s));};
    g.copy = function(v) {
      var t=typeof v==='string'?v:JSON.stringify(v,null,2);
      try{navigator.clipboard.writeText(t);}catch(_){var ta=document.createElement('textarea');ta.value=t;document.body.appendChild(ta);ta.select();document.execCommand('copy');document.body.removeChild(ta);}
    };
    g.keys = function(o){return Object.keys(o);};
    g.values = function(o){return Object.values(o);};
    g.dir = function(o){console.dir(o);};
    g.clear = function(){console.clear();};
    g.inspect = function(o){createEntry('log',[o]);show();};
    g.monitor = function(fn){var n=fn.name||'fn';return function(){_orig.log.call(console,'function '+n+' called');return fn.apply(this,arguments);};};
    g.unmonitor = function(){};
    g.getEventListeners = function(el){
      // Best-effort: not natively accessible in WebView
      return {};
    };
  }

  // ─── INIT ───────────────────────────────────────────────────────────────────

  function init() {
    loadHist();
    hookAll();
    setupErrors();
    injectHelpers();
    if (document.body) { panelEl_=buildUI(); }
    else { document.addEventListener('DOMContentLoaded',function(){panelEl_=buildUI();}); }
  }

  // ─── PUBLIC API ──────────────────────────────────────────────────────────────

  function show() {
    if (!panelEl_) { panelEl_=buildUI(); }
    panelEl_.classList.remove('ph');
    isVisible_=true;
    // Hide bubble if it was showing
    if (bubbleEl_) bubbleEl_.style.display='none';
    refilterAll(); renderAll(); updateBadges();
    setTimeout(function(){if(inputEl_)inputEl_.focus();},60);
    try{if(g.AndroidConsole&&g.AndroidConsole.onShow)g.AndroidConsole.onShow();}catch(_){}
  }

  function hide() {
    if(panelEl_) panelEl_.classList.add('ph');
    isVisible_=false;
    pauseRendering();
    try{if(g.AndroidConsole&&g.AndroidConsole.onHide)g.AndroidConsole.onHide();}catch(_){}
  }

  function toggle() { isVisible_?hide():show(); }

  // Temporarily place this same console inside the native settings panel's
  // Terminal tab. The saved inline styles let the original full-screen route
  // return to its exact prior layout when the tab is left.
  function setPanelBounds(leftPx, topPx, widthPx, heightPx, viewWidthPx, viewHeightPx) {
    if (!panelEl_) panelEl_ = buildUI();
    if (!panelStyleBeforePanelTab_) {
      panelStyleBeforePanelTab_ = {};
      ['position','top','right','bottom','left','width','height','minHeight','maxHeight']
        .forEach(function(key) { panelStyleBeforePanelTab_[key] = panelEl_.style[key]; });
    }
    var scaleX = g.innerWidth / Math.max(1, viewWidthPx || g.innerWidth);
    var scaleY = g.innerHeight / Math.max(1, viewHeightPx || g.innerHeight);
    panelEl_.style.position = 'fixed';
    panelEl_.style.top = (topPx * scaleY) + 'px';
    panelEl_.style.left = (leftPx * scaleX) + 'px';
    panelEl_.style.right = 'auto';
    panelEl_.style.bottom = 'auto';
    panelEl_.style.width = (widthPx * scaleX) + 'px';
    panelEl_.style.height = (heightPx * scaleY) + 'px';
    panelEl_.style.minHeight = '0';
    panelEl_.style.maxHeight = 'none';
  }

  function clearPanelBounds() {
    if (!panelEl_ || !panelStyleBeforePanelTab_) return;
    Object.keys(panelStyleBeforePanelTab_).forEach(function(key) {
      panelEl_.style[key] = panelStyleBeforePanelTab_[key];
    });
    panelStyleBeforePanelTab_ = null;
  }

  init();

  g.__pwConsole = {
    show:show, hide:hide, toggle:toggle,
    setInstrumentationEnabled:setInstrumentationEnabled,
    setPanelBounds:setPanelBounds, clearPanelBounds:clearPanelBounds,
    collapse:collapseToMini, expand:expandFromBubble,
    eval:doEval,
    getEntries:function(){return entries;},
    getFiltered:function(){return filtered;},
    copyAll:copyAllFiltered,
    addEntry:function(type,args){createEntry(type,Array.isArray(args)?args:[args]);}
  };

}(typeof globalThis!=='undefined'?globalThis:window));
