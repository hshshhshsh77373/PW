(() => {
  window.__ebatchStop?.();
  const d = document, sleep = ms => new Promise(r => setTimeout(r, ms));
  const $ = (t, c, x) => { const e = d.createElement(t); if (c) e.style.cssText = c; if (x != null) e.textContent = x; return e; };
  const textOf = el => (el.innerText || '').replace(/\s+/g, ' ').trim();
  const shown = el => el.getClientRects().length > 0;
  const visible = el => shown(el) && getComputedStyle(el).visibility !== 'hidden' && getComputedStyle(el).display !== 'none';
  const clean = s => (s || '').replace(/[^\w\- ]+/g, '').trim().replace(/\s+/g, '_').slice(0, 50) || 'book';
  const BRIDGE = { obj: 'Android', method: 'savePdf' };

  let items = [], sel = new Set(), rowState = {}, rowTone = {}, results = [], running = false, stop = false, closed = false, wake = null, curBook = '';
  const chapterHistory = [];
  const listUrl = location.href;

  const BTN = 'background:rgba(255,255,255,.06);color:#e5e7eb;border:1px solid rgba(255,255,255,.12);border-radius:8px;padding:6px 12px;cursor:pointer;font:600 12px system-ui;margin:2px;transition:all .15s';
  const GREEN = 'linear-gradient(135deg,#22c55e,#16a34a)', PINK = 'linear-gradient(135deg,#8b5cf6,#ec4899)', AMBER = 'linear-gradient(135deg,#f59e0b,#d97706)';

  const panel = $('div', 'position:fixed;inset:2vh 2vw;z-index:2147483646;background:linear-gradient(160deg,#0f172a 0%,#111827 60%,#1a1f2e 100%);color:#e5e7eb;border:1px solid rgba(139,92,246,.35);border-radius:16px;display:flex;flex-direction:column;font:13px system-ui;box-shadow:0 30px 90px rgba(0,0,0,.85),0 0 0 1px rgba(139,92,246,.15) inset;overflow:hidden;backdrop-filter:blur(10px)');
  
  const top = $('div', 'display:flex;align-items:center;gap:12px;padding:12px 16px;background:linear-gradient(120deg,rgba(139,92,246,.55),rgba(236,72,153,.35),rgba(59,130,246,.45));border-bottom:1px solid rgba(255,255,255,.08);position:relative');
  const titleWrap = $('div', 'flex:1;display:flex;flex-direction:column;gap:2px');
  titleWrap.append(
    $('div', 'font:800 16px system-ui;letter-spacing:.5px;color:#fff;text-shadow:0 1px 12px rgba(139,92,246,.7)', '✦ EBOOK AUTOMATION (Chapter Walk)'),
    $('div', 'font:500 11px system-ui;color:rgba(255,255,255,.75);letter-spacing:.3px', 'Downloads all books, automatically switches chapters.')
  );
  top.append(titleWrap);

  const headBtnStyle = 'background:rgba(255,255,255,.12);color:#fff;border:1px solid rgba(255,255,255,.2);border-radius:8px;width:30px;height:30px;cursor:pointer;font:700 14px system-ui;display:flex;align-items:center;justify-content:center;transition:all .15s';
  const minBtn = $('button', headBtnStyle, '–'); minBtn.title = 'Minimize';
  const panelCloseBtn = $('button', headBtnStyle + ';background:rgba(239,68,68,.35);border-color:rgba(239,68,68,.5)', '✕'); panelCloseBtn.title = 'Close';
  top.append(minBtn, panelCloseBtn);

  const controls = $('div', 'display:flex;flex-wrap:wrap;gap:6px;padding:8px 12px;background:rgba(0,0,0,.2);border-bottom:1px solid rgba(255,255,255,.06);align-items:center');
  const chapterSelect = $('select', 'background:#1f2937;color:#e5e7eb;border:1px solid #4b5563;border-radius:6px;padding:6px;font:500 12px system-ui;max-width:250px;outline:none;');
  chapterSelect.append(new Option('Loading chapters...', ''));
  const startBtn = $('button', 'background:linear-gradient(135deg,#f59e0b,#d97706);color:#fff;border:none;border-radius:8px;padding:7px 14px;cursor:pointer;font:700 12px system-ui;box-shadow:0 2px 12px rgba(245,158,11,.4);transition:all .15s', '▶ AUTOMATE');
  const stopBtn = $('button', 'background:linear-gradient(135deg,#ef4444,#b91c1c);color:#fff;border:none;border-radius:8px;padding:7px 14px;cursor:pointer;font:700 12px system-ui;opacity:.5', '⏹ Stop');
  
  controls.append(
    $('span', 'color:#9ca3af;font-weight:600;margin-right:4px', 'Start from:'),
    chapterSelect,
    startBtn, stopBtn,
    $('div', 'flex:1'),
    $('button', BTN, 'Rescan'),
    $('button', BTN, 'Load all')
  );

  const tabsRow = $('div', 'display:flex;gap:2px;padding:0 12px;background:rgba(0,0,0,.15);border-bottom:1px solid rgba(255,255,255,.06)');
  const tabBooks = $('button', 'background:transparent;color:#a5b4fc;border:0;border-bottom:2px solid #8b5cf6;padding:10px 16px;cursor:pointer;font:600 12px system-ui;letter-spacing:.3px', '📚 Books');
  const tabHist = $('button', 'background:transparent;color:#64748b;border:0;border-bottom:2px solid transparent;padding:10px 16px;cursor:pointer;font:600 12px system-ui;letter-spacing:.3px', '📜 History');
  tabsRow.append(tabBooks, tabHist);

  const list = $('div', 'flex:1;overflow:auto;padding:8px 12px;display:flex;flex-direction:column;gap:4px');
  const histBox = $('textarea', 'display:none;flex:1;width:100%;box-sizing:border-box;background:#0a0e1a;color:#a5f3fc;border:0;padding:12px;font:11px "SF Mono",Monaco,monospace;white-space:pre;resize:none;outline:none'); histBox.readOnly = true;
  
  const logBox = $('textarea', 'height:64px;box-sizing:border-box;background:#0a0e1a;color:#94a3b8;border:0;border-top:1px solid rgba(255,255,255,.06);padding:8px 12px;font:11px monospace;resize:none'); logBox.readOnly = true;
  const status = $('div', 'padding:8px 16px;background:rgba(0,0,0,.3);color:#a5b4fc;border-top:1px solid rgba(255,255,255,.06);font:600 11px system-ui;letter-spacing:.2px;display:flex;align-items:center;gap:8px');
  const statusDot = $('div', 'width:6px;height:6px;border-radius:50%;background:#22c55e;box-shadow:0 0 8px #22c55e');
  const statusText = $('span', '', 'Ready');
  status.append(statusDot, statusText);

  panel.append(top, controls, tabsRow, list, histBox, logBox, status); 
  d.body.append(panel);

  // --- FLOATING BUBBLE ---
  const bubble = $('div', 'display:none;position:fixed;bottom:24px;right:24px;z-index:2147483647;width:56px;height:56px;border-radius:50%;background:linear-gradient(135deg,#8b5cf6,#ec4899);color:#fff;border:2px solid rgba(255,255,255,.35);cursor:pointer;box-shadow:0 8px 32px rgba(139,92,246,.6),0 0 0 4px rgba(139,92,246,.15);display:flex;align-items:center;justify-content:center;font:700 20px system-ui;user-select:none;transition:transform .15s,box-shadow .15s');
  bubble.textContent = '✦';
  d.body.append(bubble);

  let bDrag = false, bMoved = false, bSX = 0, bSY = 0, bSL = 0, bST = 0;
  bubble.onmousedown = e => {
    bDrag = true; bMoved = false;
    const r = bubble.getBoundingClientRect();
    bSL = r.left; bST = r.top; bSX = e.clientX; bSY = e.clientY;
    bubble.style.transition = 'none'; e.preventDefault();
  };
  d.addEventListener('mousemove', e => {
    if (!bDrag) return;
    const dx = e.clientX - bSX, dy = e.clientY - bSY;
    if (Math.abs(dx) > 3 || Math.abs(dy) > 3) bMoved = true;
    bubble.style.left = (bSL + dx) + 'px';
    bubble.style.top = (bST + dy) + 'px';
    bubble.style.right = 'auto'; bubble.style.bottom = 'auto';
  });
  d.addEventListener('mouseup', () => {
    if (bDrag) {
      bDrag = false; bubble.style.transition = 'transform .15s,box-shadow .15s';
      if (!bMoved) minimize(false);
    }
  });

  const minimize = on => { panel.style.display = on ? 'none' : 'flex'; bubble.style.display = on ? 'flex' : 'none'; };
  minBtn.onclick = () => minimize(true);

  let activeTab = 'books';
  const switchTab = t => {
    activeTab = t;
    tabBooks.style.color = t === 'books' ? '#a5b4fc' : '#64748b';
    tabBooks.style.borderBottomColor = t === 'books' ? '#8b5cf6' : 'transparent';
    tabHist.style.color = t === 'hist' ? '#a5b4fc' : '#64748b';
    tabHist.style.borderBottomColor = t === 'hist' ? '#8b5cf6' : 'transparent';
    list.style.display = t === 'books' ? 'flex' : 'none';
    histBox.style.display = t === 'hist' ? 'block' : 'none';
    if (t === 'hist') renderHistory();
  };
  tabBooks.onclick = () => switchTab('books');
  tabHist.onclick = () => switchTab('hist');

  const say = m => statusText.textContent = m;
  const log = m => { logBox.value += (logBox.value ? '\n' : '') + new Date().toLocaleTimeString() + '  ' + m; logBox.scrollTop = 1e9; say(m); };
  const setProg = (txt, frac) => { say(txt); };
  const waitFor = async (fn, ms) => { const t0 = Date.now(); while (Date.now() - t0 < ms && !stop && !closed) { try { const v = fn(); if (v) return v; } catch {} await sleep(300); } return null; };
  
  const tap = el => {
    if (!el) return;
    const r = el.getBoundingClientRect(), o = { bubbles: true, cancelable: true, view: window, clientX: r.left + r.width / 2, clientY: r.top + r.height / 2 };
    try { for (const t of ['pointerdown', 'mousedown', 'pointerup', 'mouseup']) el.dispatchEvent(new (t.startsWith('pointer') && window.PointerEvent ? PointerEvent : MouseEvent)(t, o)); } catch {}
    el.dispatchEvent(new MouseEvent('click', o));
  };

  // ══════════════════════════════════════════════════════════
  // CHAPTER SWITCHING
  // ══════════════════════════════════════════════════════════
  const findHeaderBar = () => {
    for (const e of d.querySelectorAll('div')) {
      if (panel.contains(e) || bubble.contains(e) || !visible(e)) continue;
      const r = e.getBoundingClientRect();
      const cls = String(e.className || '');
      if (r.top < 20 && r.height > 80 && r.height < 200 && r.width > 800 && /fixed/.test(cls) && /bg-white/.test(cls)) return e;
    }
    return null;
  };

  const findChapterTrigger = () => {
    const hb = findHeaderBar(); if (!hb) return null;
    const cands = [...hb.querySelectorAll('div')].filter(e => visible(e)).map(e => {
      const r = e.getBoundingClientRect(); const cls = String(e.className || '');
      let score = 0;
      if (/cursor-pointer/.test(cls)) score += 3;
      if (e.querySelector('svg')) score += 2;
      if (r.width > 300 && r.width < 700) score += 2;
      if (r.height > 40 && r.height < 150) score += 1;
      if (/\d+\s+[A-Z][a-zA-Z]/.test(textOf(e))) score += 2;
      if (/rounded/.test(cls)) score += 1;
      if (/shadow/.test(cls)) score += 1;
      return { el: e, score };
    }).filter(x => x.score >= 6).sort((a, b) => b.score - a.score);
    return cands[0]?.el || null;
  };

  const findChapterModal = () => {
    const heads = [...d.querySelectorAll('div,span,h1,h2,h3,p')].filter(e => {
      if (panel.contains(e) || bubble.contains(e) || !visible(e)) return false;
      const t = textOf(e);
      return /^select chapter$/i.test(t);
    });
    for (const head of heads) {
      let cur = head;
      for (let i = 0; i < 8 && cur && cur !== d.body; i++) {
        const rows = [...cur.querySelectorAll('div.cursor-pointer, div[class*="radio"], div[class*="row"]')].filter(r => visible(r) && /^\d{1,2}\s+/.test(textOf(r)));
        if (rows.length >= 2) return cur;
        cur = cur.parentElement;
      }
    }
    return null;
  };

  const getChapterRows = (modal) => {
    if (!modal) return [];
    const rows = [...modal.querySelectorAll('div.cursor-pointer, div[class*="radio"], div[class*="row"]')].filter(r => {
      if (panel.contains(r) || bubble.contains(r) || !visible(r)) return false;
      const t = textOf(r);
      return /^\d{1,2}\s+\S/.test(t) && t.length < 200;
    });
    const out = [];
    for (const r of rows) {
      const t = textOf(r);
      const m = t.match(/^(\d{1,2})\s+(.+)$/);
      if (!m) continue;
      out.push({ no: m[1], title: m[2].trim(), el: r });
    }
    const seen = new Set(); const uniq = [];
    for (const r of out) { const k = r.no + '|' + r.title; if (!seen.has(k)) { seen.add(k); uniq.push(r); } }
    return uniq;
  };

  const findDoneButton = () => {
    const btns = [...d.querySelectorAll('button, [role="button"]')].filter(b => shown(b) && !panel.contains(b) && !bubble.contains(b));
    return btns.find(b => /^done$/i.test(textOf(b)));
  };

  const currentChapterId = () => { const m = location.href.match(/\/chapter\/([^/?]+)/); return m ? m[1] : null; };

  const currentChapterHeader = () => {
    const hb = findHeaderBar(); if (!hb) return { no: '', title: '' };
    const t = textOf(hb);
    const cleaned = t.replace(/\s+[A-Z]{2}\s+[A-Z][a-z]+(?:\s+[A-Z][a-z]+)*\s*$/, '').trim();
    const m2 = cleaned.match(/^(\d{1,2})\s+(.+)$/);
    return m2 ? { no: m2[1], title: m2[2].trim() } : { no: '', title: cleaned };
  };

  async function openChapterModal() {
    for (let attempt = 0; attempt < 3; attempt++) {
      const trigger = findChapterTrigger();
      if (!trigger) { await sleep(400); continue; }
      try { trigger.scrollIntoView({ block: 'center' }); } catch {}
      await sleep(250);
      tap(trigger);
      const modal = await waitFor(findChapterModal, 5000);
      if (modal) return modal;
      d.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', bubbles: true }));
      await sleep(400);
    }
    return null;
  }

  async function loadChapterList() {
    const modal = await openChapterModal();
    if (!modal) throw new Error('chapter modal did not open');
    const rows = getChapterRows(modal);
    d.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', bubbles: true }));
    await sleep(300);
    return rows;
  }

  const findEbooksTabEl = () => {
    const c = [...d.querySelectorAll('*')].filter(e => !panel.contains(e) && !bubble.contains(e) && shown(e) && /^e-?books?\s*(\d+\s*\/\s*\d+)?$/i.test(textOf(e)));
    c.sort((a, b) => a.querySelectorAll('*').length - b.querySelectorAll('*').length);
    return c[0] || null;
  };

  const clickEbooksTab = () => {
    const eb = findEbooksTabEl();
    if (eb) tap(eb);
  };

  async function ensureEbooksTab() {
    const deadline = Date.now() + 15000;
    while (Date.now() < deadline && !stop && !closed) {
      const eb = findEbooksTabEl();
      if (eb) {
        tap(eb);
        await sleep(800);
        if (cardsNow().length > 0) return true;
      }
      await sleep(500);
    }
    return cardsNow().length > 0;
  }

  async function switchToChapter(no, title) {
    const idBefore = currentChapterId();
    const modal = await openChapterModal();
    if (!modal) throw new Error('chapter modal did not open');
    const rows = getChapterRows(modal);
    const target = rows.find(r => r.no === no && r.title === title) || rows.find(r => r.title === title) || rows.find(r => r.no === no);
    if (!target) { d.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', bubbles: true })); throw new Error(`chapter "${no} ${title}" not found`); }
    
    log(`Selecting chapter ${no} ${title}...`);
    tap(target.el);
    await sleep(800);

    log(`Tapping Done button...`);
    const doneBtn = findDoneButton();
    if (doneBtn) {
      tap(doneBtn);
    } else {
      log(`⚠ Done button not found, trying Escape...`);
      d.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', bubbles: true }));
    }

    const ok = await waitFor(() => {
      const idNow = currentChapterId();
      const modalNow = findChapterModal();
      return idNow && idNow !== idBefore && !modalNow;
    }, 20000);
    if (!ok) throw new Error(`chapter ${no} did not load or modal did not close`);

    await sleep(1500);

    const onEbooks = await ensureEbooksTab();
    if (!onEbooks) throw new Error(`chapter ${no} loaded but eBooks tab / cards not found`);
    log(`Chapter ${no} ${title}: eBooks visible with ${cardsNow().length} card(s).`);
    return true;
  }

  // ══════════════════════════════════════════════════════════
  // BOOK CARDS & UI
  // ══════════════════════════════════════════════════════════
  const STATE = /^(yet to start|in progress|completed|resume|\d+\s*%.*)$/i;
  const rx = () => { try { return new RegExp('^\\s*(?:\\d+\\s*pages?)\\s*$', 'i'); } catch { return /^\s*\d+\s*pages?\s*$/i; } };
  
  const cardsNow = () => {
    const own = e => panel.contains(e) || bubble.contains(e);
    let R = rx(), leaves = [...d.querySelectorAll('*')].filter(e => !own(e) && !e.children.length && R.test(e.textContent) && shown(e));
    if (!leaves.length) { R = STATE; leaves = [...d.querySelectorAll('*')].filter(e => !own(e) && !e.children.length && R.test(e.textContent.trim()) && shown(e)); }
    const res = [];
    for (const leaf of leaves) {
      let a = leaf;
      for (let up = 0; up < 9; up++) {
        const p = a.parentElement; if (!p || p === d.body || p === d.documentElement) break;
        if (leaves.filter(l => p.contains(l)).length !== 1) break;
        if (p.getBoundingClientRect().height > innerHeight * 0.95) break;
        a = p;
      }
      if (res.some(r => r.el === a)) continue;
      const lines = (a.innerText || '').split('\n').map(s => s.trim()).filter(Boolean);
      const title = lines.find(s => s.length > 2 && !rx().test(s) && !STATE.test(s) && !/^(start|read|open|continue|resume|view|new)$/i.test(s)) || ('Book ' + (res.length + 1));
      res.push({ el: a, title, pages: +((leaf.textContent.match(/\d+/) || [0])[0]), state: lines.find(s => STATE.test(s)) || '' });
    }
    const seen = {};
    res.forEach(r => { seen[r.title] = (seen[r.title] || 0) + 1; r.key = r.title + '#' + seen[r.title]; });
    return res;
  };

  const bigScroller = () => {
    let best = d.scrollingElement || d.documentElement;
    for (const e of d.querySelectorAll('*')) { if (panel.contains(e) || e.scrollHeight <= e.clientHeight + 50) continue; if (/(auto|scroll)/.test(getComputedStyle(e).overflowY) && e.scrollHeight > best.scrollHeight) best = e; }
    return best;
  };

  async function loadAll(quiet) {
    const sc = bigScroller(), top0 = sc.scrollTop; let last = -1, same = 0;
    for (let i = 0; i < 40 && same < 3 && !closed; i++) {
      d.querySelectorAll('button,a,[role=button]').forEach(b => { if (!panel.contains(b) && /^(load|show|view|see)\s+(more|all)$/i.test(textOf(b))) b.click(); });
      sc.scrollTop = sc.scrollHeight; await sleep(450);
      const h = sc.scrollHeight; same = h === last ? same + 1 : 0; last = h;
      if (!quiet) say('Loading the whole list... step ' + (i + 1));
      const c = cardsNow(); c.forEach(x => { if (!items.some(i2 => i2.key === x.key)) items.push({ key: x.key, title: x.title, pages: x.pages, state: x.state }); });
    }
    sc.scrollTop = top0; scan();
  }

  function scan() {
    const cards = cardsNow();
    cards.forEach(c => { const o = items.find(i => i.key === c.key); if (o) { o.pages = c.pages; o.state = c.state; } else { items.push({ key: c.key, title: c.title, pages: c.pages, state: c.state }); sel.add(c.key); } });
    render();
    say(cards.length ? `${cards.length} book card(s) visible now, ${items.length} known.` : `No book cards found.`);
  }

  function render() {
    list.textContent = '';
    if (!items.length) list.append($('div', 'color:#9ca3af;margin-top:30px;text-align:center;font:italic 13px system-ui', 'No books found yet.'));
    items.forEach((it, idx) => {
      const r = $('div', 'display:flex;gap:10px;align-items:center;padding:10px 12px;background:rgba(255,255,255,.03);border:1px solid rgba(255,255,255,.06);border-radius:10px;transition:all .15s');
      r.onmouseenter = () => r.style.background = 'rgba(255,255,255,.06)';
      r.onmouseleave = () => r.style.background = 'rgba(255,255,255,.03)';
      
      const cb = $('input'); cb.type = 'checkbox'; cb.checked = sel.has(it.key); cb.onchange = () => { cb.checked ? sel.add(it.key) : sel.delete(it.key); render(); };
      cb.style.cssText = 'width:16px;height:16px;accent-color:#8b5cf6;cursor:pointer';
      
      const mid = $('div', 'flex:1;min-width:0');
      mid.append(
        $('div', 'font-weight:600;color:#e5e7eb;white-space:nowrap;overflow:hidden;text-overflow:ellipsis', `${idx + 1}. ${it.title}`), 
        $('div', 'color:#64748b;font-size:11px;margin-top:2px', `${it.pages} pages${it.state ? ' · ' + it.state : ''}`)
      );
      
      const tone = { ok: '#4ade80', bad: '#f87171', warn: '#fbbf24' }[rowTone[it.key]] || '#93c5fd';
      const rs = $('div', `font-size:11px;font-weight:600;min-width:80px;text-align:right;color:${tone}`, rowState[it.key] || '');
      
      const btn = $('button', 'background:linear-gradient(135deg,#3b82f6,#1d4ed8);color:#fff;border:none;border-radius:6px;padding:4px 10px;cursor:pointer;font:600 11px system-ui', 'Open');
      btn.onclick = () => testOpen(it.key);
      
      r.append(cb, mid, rs, btn);
      list.append(r);
    });
  }

  function renderHistory() {
    histBox.textContent = '';
    if (!chapterHistory.length) { histBox.textContent = 'No history yet.'; return; }
    const totalChapters = chapterHistory.length;
    const totalBooks = chapterHistory.reduce((s, c) => s + c.books.length, 0);
    const totalSaved = chapterHistory.reduce((s, c) => s + c.books.filter(b => /^(saved|partial|link)$/.test(b.st)).length, 0);
    const lines = [`━━━ HISTORY ━━━`, `Chapters visited: ${totalChapters}`, `Books total: ${totalBooks}   Saved: ${totalSaved}`, ''];
    for (const c of chapterHistory) {
      lines.push(`▶ Chapter ${c.chapterNo} ${c.chapterTitle}${c.switchedOK ? '' : '   ⚠ switch failed'}${c.note ? '   · ' + c.note : ''}`);
      if (!c.books.length) { lines.push('   (no books)'); continue; }
      for (let i = 0; i < c.books.length; i++) {
        const b = c.books[i];
        const icon = b.st === 'saved' ? '✅' : b.st === 'partial' ? '⚠️' : b.st === 'link' ? '🔗' : b.st === 'skipped' ? '⏭' : '❌';
        lines.push(`   ${icon} ${String(i + 1).padStart(2, '0')}. ${b.title}  [${b.st}] ${b.msg ? '· ' + b.msg : ''}`);
      }
      lines.push('');
    }
    histBox.textContent = lines.join('\n');
  }

  const READERS = '.stf__parent,.react-pdf__Page,iframe[src*=".pdf" i],embed[type="application/pdf"],object[type="application/pdf"]';
  const detectReader = () => [...d.querySelectorAll(READERS)].some(e => !panel.contains(e));

  function pdfInfo() {
    const docs = new Set();
    for (const el of d.querySelectorAll('.react-pdf__Page,.react-pdf__Document')) {
      for (let f = (el && Object.keys(el).find(x => x.startsWith('__reactFiber$')) ? el[Object.keys(el).find(x => x.startsWith('__reactFiber$'))] : null), n = 0; f && n < 100; f = f.return, n++) {
        for (const p of [f.memoizedProps, f.memoizedProps?.value, f.memoizedProps?.pdf]) {
          const pdf = p?.pdf || p; try { if (pdf && typeof pdf.getPage === 'function' && pdf.numPages) docs.add(pdf); } catch {}
        }
      }
    }
    return { docs: docs.size, max: Math.max(0, ...[...docs].map(x => x.numPages)) };
  }

  const findOverlay = () => [...d.querySelectorAll('div')].find(e => e !== panel && e !== bubble && e.style.zIndex === '2147483647' && [...e.querySelectorAll('button')].some(b => /Download PDF/i.test(b.textContent)));

  async function waitReaderReady() {
    const t0 = Date.now();
    while (Date.now() - t0 < 45000 && !stop && !closed) {
      const info = pdfInfo();
      if (info.docs > 0 && info.max > 0) break;
      const cvs = [...d.querySelectorAll('.react-pdf__Page canvas, canvas.react-pdf__Page__canvas')].filter(c => c.width > 200 && c.height > 200);
      if (cvs.length) break;
      await sleep(300);
    }
    const t1 = Date.now(); let totalPages = 0;
    while (Date.now() - t1 < 15000 && !stop && !closed) {
      const info = pdfInfo();
      if (info.max > 0) { totalPages = info.max; break; }
      const hint = +(d.querySelector('[class*="page" i]')?.textContent?.match(/\/\s*(\d+)/)?.[1] || 0);
      if (hint) { totalPages = hint; break; }
      await sleep(250);
    }
    if (totalPages > 20) { await sleep(Math.min(4000, 800 + totalPages * 20)); }
    else { await sleep(400); }
  }

  async function tryOpen(card) {
    try { card.el.scrollIntoView({ block: 'center' }); } catch {}
    await sleep(300);
    const before = detectReader(), url0 = location.href, cands = [];
    const add = e => { if (e && !cands.includes(e)) cands.push(e); };
    card.el.querySelectorAll('a[href]').forEach(add);
    [...card.el.querySelectorAll('button,[role=button]')].filter(b => /start|read|open|continue|resume|view/i.test(textOf(b))).forEach(add);
    add([...card.el.querySelectorAll('*')].find(e => !e.children.length && textOf(e) === card.title));
    add(card.el.querySelector('img')); add(card.el); add(card.el.parentElement);
    for (const c of cands) {
      tap(c);
      if (await waitFor(() => (!before && detectReader()) || location.href !== url0, 3500)) return true;
    }
    return false;
  }

  async function ensureList() {
    if (cardsNow().length && !detectReader()) return;
    if (detectReader()) await returnToList();
    if (cardsNow().length) return;
    clickEbooksTab();
    if (!(await waitFor(() => cardsNow().length, 8000))) throw new Error('the book list is not visible');
  }

  const closeBtn = () => [...d.querySelectorAll('[aria-label*="close" i],[aria-label*="back" i],[class*="close" i],[class*="back" i]')].filter(e => !panel.contains(e) && !bubble.contains(e) && shown(e))[0];
  async function returnToList() {
    window.__pdfdlg?.();
    if (location.href !== listUrl) window.history.back(); else { const c = closeBtn(); if (c) tap(c); else d.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', bubbles: true })); }
    const ok = () => cardsNow().length && !detectReader();
    if (await waitFor(ok, 10000)) return true;
    if (location.href !== listUrl) { window.history.back(); if (await waitFor(ok, 8000)) return true; }
    clickEbooksTab();
    return !!(await waitFor(ok, 8000));
  }

  // ══════════════════════════════════════════════════════════
  // CAPTURE PDF LOGIC (runPerfect)
  // ══════════════════════════════════════════════════════════
  async function capture(title, base) {
    let info = pdfInfo();
    for (let i = 0; i < 12 && info.docs === 0; i++) { await sleep(800); info = pdfInfo(); }
    if (info.docs > 0 && info.max <= 1) return { st: 'skipped', msg: 'pages load separately' };

    setProg(`${curBook}: waiting for the reader to settle...`);
    await waitReaderReady();

    setProg(`${curBook}: running your script...`);
    try { await runPerfect(base); } catch (e) { throw new Error('script failed: ' + e.message); }
    const ov = await waitFor(findOverlay, 12000); if (!ov) throw new Error('the script dialog did not appear');

    const isReady = () => {
      if (ov.dataset.pdfDocFound !== '1') {
        const st = ov.querySelector('div:last-child');
        return /All \d+ pages captured/i.test(st?.textContent || '');
      }
      return ov.dataset.previewReady === '1';
    };
    const ready = await waitFor(() => { live(); return isReady(); }, 240000);
    if (stop) { window.__pdfdlg?.(); return { st: 'failed', msg: 'stopped' }; }

    if (ov.dataset.pdfDone === '1') {
      const res0 = ov.dataset.pdfResult || '';
      window.__pdfdlg?.(); await sleep(500);
      return { st: /handed|Shared/i.test(res0) ? 'saved' : 'partial', msg: `${base}.pdf already handed off` };
    }

    const infoEl = ov.querySelector('div:nth-child(2)');
    const n = (infoEl?.textContent.match(/pages:\s*(\d+)/) || [])[1];
    const dl = [...ov.querySelectorAll('button')].find(b => /Download PDF/i.test(b.textContent));
    setProg(`${curBook}: tapping Download PDF${ready ? '' : ' (partial)'}...`);
    dl.click();

    await waitFor(() => {
      live();
      if (ov.dataset.pdfDone === '1') return true;
      const st = ov.querySelector('div:last-child')?.textContent || '';
      return /handed to the app|Shared \(|PDF ready|PDF error|Share cancelled|Nothing available/i.test(st);
    }, 300000);

    const res = ov.dataset.pdfResult || ov.querySelector('div:last-child')?.textContent || '';
    window.__pdfdlg?.(); await sleep(500);

    if (/handed to the app/.test(res)) return { st: ready ? 'saved' : 'partial', msg: `${base}.pdf (${n || '?'} pages) saved to Downloads` };
    if (/Shared \(/.test(res)) return { st: ready ? 'saved' : 'partial', msg: `${base}.pdf shared` };
    if (/PDF ready/.test(res)) return { st: 'link', msg: `${base}.pdf built, only download link offered` };
    throw new Error('download step: ' + res.slice(0, 110));

    function live() {
      const st = ov.querySelector('div:last-child');
      if (st) say(`${curBook}: ${st.textContent.slice(0, 60)}`);
    }
  }

  const TONE = { saved: 'ok', partial: 'warn', link: 'warn', skipped: 'warn', failed: 'bad' };

  async function runChapterBooks(chapterNo, chapterTitle) {
    items = []; sel = new Set(); rowState = {}; rowTone = {};
    scan();
    if (!items.length) { log(`Chapter ${chapterNo} ${chapterTitle}: no books found.`); return []; }
    items.forEach(it => sel.add(it.key));
    render();
    log(`Chapter ${chapterNo} ${chapterTitle}: ${items.length} book(s). Running...`);

    const bookResults = [];
    const base0 = items.map(i => i.key);
    const n = items.length;
    let done = 0;
    for (let k = 0; k < n && !stop; k++) {
      const it = items[k];
      const key = it.key;
      curBook = `[Ch ${chapterNo}] [${k + 1}/${n}] ${it.title}`;
      rowState[key] = 'working...'; rowTone[key] = ''; render();
      let st = 'failed', msg = '';
      try {
        setProg(`${curBook}: finding it on the list...`, done / n);
        await ensureList();
        let card = cardsNow().find(c => c.key === key);
        if (!card) { await loadAll(true); card = cardsNow().find(c => c.key === key); }
        if (!card) throw new Error('not found on the list any more');
        setProg(`${curBook}: opening...`, done / n);
        if (!(await tryOpen(card))) throw new Error('could not open it');
        if (!(await waitFor(detectReader, 45000))) throw new Error('the reader did not appear');
        await sleep(1500);
        const base = `${chapterNo}_${String(base0.indexOf(key) + 1).padStart(2, '0')}_${clean(card.title)}`;
        const r = await capture(card.title, base);
        st = r.st; msg = r.msg;
        rowState[key] = st; rowTone[key] = TONE[st];
        log(`${card.title}: ${st} - ${msg}`);
      } catch (e) {
        st = 'failed'; msg = e.message;
        rowState[key] = 'failed'; rowTone[key] = 'bad';
        log(`${it.title}: FAILED - ${e.message}`);
        window.__pdfdlg?.();
      }
      bookResults.push({ title: it.title, pages: it.pages, st, msg });
      results.push(`${it.title}: ${st} (${msg})`);
      done++; render();
      setProg(`${curBook}: done, going back...`, done / n);
      try { await returnToList(); } catch {}
    }
    return bookResults;
  }

  // ══════════════════════════════════════════════════════════
  // MAIN AUTOMATION LOOP
  // ══════════════════════════════════════════════════════════
  async function runChapterWalk(startChapterNo) {
    if (running) return log('Already running.');
    if (!startChapterNo) return log('Please select a starting chapter first.');
    running = true; stop = false; results = []; chapterHistory.length = 0;
    startBtn.style.opacity = .5; stopBtn.style.opacity = 1; stopBtn.style.boxShadow = '0 2px 12px rgba(239,68,68,.4)';
    try { wake = await navigator.wakeLock?.request('screen'); } catch {}
    minimize(true); setProg('Preparing chapter walk...', 0);

    let chapters = [];
    try {
      await ensureList(); await ensureEbooksTab();
      chapters = await loadChapterList();
    } catch (e) { log('Could not load chapter list: ' + e.message); running = false; minimize(false); return; }

    let startIdx = chapters.findIndex(c => c.no === startChapterNo);
    if (startIdx < 0) { log('Starting chapter not found in list.'); running = false; minimize(false); return; }

    log(`Starting at index ${startIdx}: ${chapters[startIdx].no} ${chapters[startIdx].title}`);
    const todo = [];
    for (let i = startIdx; i < chapters.length; i++) todo.push(chapters[i]);
    log(`Will process ${todo.length} chapter(s): ${todo.map(c => c.no).join(', ')}`);

    for (let ci = 0; ci < todo.length && !stop; ci++) {
      const ch = todo[ci];
      setProg(`[Chapter ${ci + 1}/${todo.length}] ${ch.no} ${ch.title}`, ci / todo.length);

      let switchedOK = true; let note = '';
      // Only switch if we're not already on the correct chapter
      if (currentChapterId() !== currentChapterId() || currentChapterHeader().no !== ch.no) {
        try {
          setProg(`Switching to chapter ${ch.no} ${ch.title}...`, ci / todo.length);
          await switchToChapter(ch.no, ch.title);
          log(`Switched to chapter ${ch.no} ${ch.title}.`);
        } catch (e) {
          switchedOK = false; note = e.message;
          log(`Chapter ${ch.no} ${ch.title}: switch FAILED — ${e.message}`);
        }
      }

      let bookResults = [];
      if (switchedOK) {
        try {
          await ensureEbooksTab();
          bookResults = await runChapterBooks(ch.no, ch.title);
        } catch (e) { log(`Chapter ${ch.no} ${ch.title}: book run failed — ${e.message}`); }
      }

      chapterHistory.push({ chapterNo: ch.no, chapterTitle: ch.title, chapterId: currentChapterId() || '', books: bookResults, switchedOK, note });
      if (activeTab === 'hist') renderHistory();
      if (stop) break;
      await sleep(600);
    }

    running = false; startBtn.style.opacity = 1; stopBtn.style.opacity = .5; stopBtn.style.boxShadow = 'none';
    try { wake?.release(); } catch {}
    
    const totalBooks = chapterHistory.reduce((s, c) => s + c.books.length, 0);
    const totalSaved = chapterHistory.reduce((s, c) => s + c.books.filter(b => /^(saved|partial|link)$/.test(b.st)).length, 0);
    setProg(`${stop ? 'Stopped' : 'All done'}: ${totalSaved}/${totalBooks} saved across ${chapterHistory.length} chapter(s).`, 1);
    log(`${stop ? 'Stopped' : 'All done'}. ${totalSaved}/${totalBooks} saved across ${chapterHistory.length} chapter(s).`);
    render(); renderHistory(); switchTab('hist'); minimize(false);
  }

  // ══════════════════════════════════════════════════════════
  // BUTTON LISTENERS
  // ══════════════════════════════════════════════════════════
  
  // Load chapters into dropdown
  async function refreshDropdown() {
    try {
      const rows = await loadChapterList();
      chapterSelect.innerHTML = '';
      if (!rows.length) chapterSelect.append(new Option('No chapters found', ''));
      else {
        rows.forEach(r => chapterSelect.append(new Option(`${r.no}. ${r.title}`, r.no)));
        // Auto-select current chapter
        const cur = currentChapterHeader();
        if (cur.no) chapterSelect.value = cur.no;
      }
    } catch (e) { log('Failed to load chapters: ' + e.message); }
  }

  startBtn.onclick = () => runChapterWalk(chapterSelect.value);
  stopBtn.onclick = () => { stop = true; log('Stopping after current step...'); };
  panelCloseBtn.onclick = () => {
    if (confirm('Close automation?')) {
      closed = true; stop = true; panel.remove(); bubble.remove(); delete window.__ebatchStop;
    }
  };

  window.__ebatchStop = () => { closed = true; stop = true; panel.remove(); bubble.remove(); delete window.__ebatchStop; };

  // Initial Scan
  scan();
  refreshDropdown();

  // ══════════════════════════════════════════════════════════
  // FULL PDF PAGES DIALOG (runPerfect) — unchanged
  // ══════════════════════════════════════════════════════════
  async function runPerfect(FILE_BASE_NAME) {
    window.__pdfdlg?.();
    const d = document;
    const $ = (t, c, x) => { const e = d.createElement(t); if (c) e.style.cssText = c; if (x != null) e.textContent = x; return e; };
    const sleep = ms => new Promise(r => setTimeout(r, ms));

    const BRIDGE = { obj: 'Android', method: 'savePdf' };
    const FILE_BASE = FILE_BASE_NAME;
    const JPEG_QUALITY = 0.97;
    const MAX_PIXELS = 16e6;
    const PREVIEW_DPR_MAX = 3;

    const BTN = 'background:rgba(255,255,255,.08);color:#f3f4f6;border:1px solid rgba(255,255,255,.18);border-radius:8px;padding:6px 11px;cursor:pointer;font:600 12px system-ui;margin:2px';
    const ACC = ';background:linear-gradient(135deg,#8b5cf6,#ec4899);border:none';
    const FLD = 'background:rgba(255,255,255,.08);color:#fff;border:1px solid rgba(255,255,255,.18);border-radius:8px;padding:5px;font:12px monospace';
    const overlay = $('div', 'position:fixed;inset:0;z-index:2147483647;background:rgba(3,7,18,.78);backdrop-filter:blur(8px);display:flex;align-items:center;justify-content:center');
    const dlg = $('div', 'width:min(960px,96vw);height:94vh;display:flex;flex-direction:column;background:rgba(17,24,39,.94);color:#e5e7eb;font:12px system-ui;border:1px solid rgba(255,255,255,.15);border-radius:16px;box-shadow:0 25px 80px rgba(0,0,0,.7);overflow:hidden');
    const head = $('div', 'display:flex;flex-wrap:wrap;align-items:center;gap:2px;padding:8px 12px;background:linear-gradient(135deg,rgba(139,92,246,.35),rgba(236,72,153,.25))');
    const info = $('div', 'padding:6px 12px;display:flex;flex-wrap:wrap;gap:8px;align-items:center;color:#9ca3af;border-bottom:1px solid rgba(255,255,255,.08)');
    const dots = $('div', 'display:flex;gap:4px;padding:6px 12px;flex-wrap:wrap;border-bottom:1px solid rgba(255,255,255,.08)');
    const stage = $('div', 'flex:1;overflow:auto;padding:12px;background:#0b1220;text-align:center');
    const status = $('div', 'padding:5px 12px;font-size:11px;color:#a5b4fc;min-height:16px;border-top:1px solid rgba(255,255,255,.08)', 'Starting...');
    dlg.append(head, info, dots, stage, status); overlay.append(dlg); d.body.append(overlay);
    const say = m => status.textContent = m;

    const cache = {}, failed = new Set();
    let api = null, pdfDoc = null, cur = 1, z = 1, want = 0, auto = null, closed = false, manualN = 0, origIdx = null, building = false, lastUrl = null, pvTok = 0, pvTask = null;
    let deliveredOnce = false;

    const host = () => d.querySelector('.stf__parent');
    const items = () => [...d.querySelectorAll('.stf__block > .stf__item')];
    const canvases = () => [...d.querySelectorAll('.react-pdf__Page canvas, canvas.react-pdf__Page__canvas')].filter(c => c.width > 200 && c.height > 200 && !overlay.contains(c));
    const keyOf = c => +(c.closest('[data-page-number]')?.dataset.pageNumber || 0);
    const total = () => {
      if (manualN) return manualN;
      try { const n = api?.getPageCount?.(); if (n) return n; } catch {}
      try { if (pdfDoc?.numPages) return pdfDoc.numPages; } catch {}
      const n = items().length; if (n) return n;
      return Math.max(0, ...Object.keys(cache).map(Number));
    };

    const findApi = () => {
      for (let el = host(); el && el !== d.body; el = el.parentElement) {
        const k = Object.keys(el).find(x => x.startsWith('__reactFiber$')); if (!k) continue;
        for (let f = el[k], n = 0; f && n < 60; f = f.return, n++) {
          for (const c of [f.ref?.current, f.stateNode]) {
            if (c && typeof c.pageFlip === 'function') {
              try { const pf = c.pageFlip(); if (pf && typeof pf.turnToPage === 'function') return pf; } catch {}
            }
          }
        }
      }
      return null;
    };
    const findPdf = () => {
      const els = [...d.querySelectorAll('.react-pdf__Page, .react-pdf__Document')];
      for (const el of els) {
        const k = Object.keys(el).find(x => x.startsWith('__reactFiber$')); if (!k) continue;
        for (let f = el[k], n = 0; f && n < 100; f = f.return, n++) {
          for (const p of [f.memoizedProps, f.memoizedProps?.value, f.memoizedProps?.pdf]) {
            const pdf = p?.pdf || p;
            if (pdf && typeof pdf.getPage === 'function' && pdf.numPages) return pdf;
          }
        }
      }
      return null;
    };

    const probe = c => {
      const t = $('canvas'); t.width = 48; t.height = 64;
      const g = t.getContext('2d', { willReadFrequently: true }); g.drawImage(c, 0, 0, 48, 64);
      const a = g.getImageData(0, 0, 48, 64).data; let ink = 0, sig = 0;
      for (let i = 0; i < a.length; i += 4) { if (a[i + 3] > 0 && (a[i] < 235 || a[i + 1] < 235 || a[i + 2] < 235)) ink++; sig = (sig + a[i] * 3 + a[i + 1] * 5 + a[i + 2] * 7 + a[i + 3]) % 1e9; }
      return { ink: ink > 15, sig };
    };
    const clone = c => { const o = $('canvas'); o.width = c.width; o.height = c.height; o.getContext('2d').drawImage(c, 0, 0); return o; };

    const seen = new WeakMap();
    const tick = () => {
      if (closed || pdfDoc) return;
      let changed = false;
      for (const c of canvases()) {
        const key = keyOf(c); if (!key) continue;
        const p = probe(c), s = seen.get(c);
        if (!s || s.sig !== p.sig) { seen.set(c, { sig: p.sig, n: 0 }); continue; }
        s.n++;
        const have = cache[key];
        if (p.ink && s.n >= 2 && !(have && have.ink)) { cache[key] = { c: clone(c), ink: true }; failed.delete(key); changed = true; }
        else if (!p.ink && s.n >= 8 && !have) { cache[key] = { c: clone(c), ink: false }; changed = true; }
        if (changed && want === key) show(key);
      }
      if (changed) paint();
    };
    const timer = setInterval(() => { if (!pdfDoc) tick(); }, 350);

    const synth = async dir => {
      const h = host(); if (!h) return;
      const r = h.getBoundingClientRect(), y = r.top + r.height * .9;
      const x0 = dir > 0 ? r.right - 14 : r.left + 14, x1 = dir > 0 ? r.left + r.width * .2 : r.right - r.width * .2;
      const ev = (type, x) => h.dispatchEvent(new MouseEvent(type, { bubbles: true, cancelable: true, view: window, clientX: x, clientY: y, buttons: type === 'mouseup' ? 0 : 1 }));
      ev('mousemove', x0); ev('mousedown', x0);
      for (let i = 1; i <= 14; i++) { ev('mousemove', x0 + (x1 - x0) * i / 14); await sleep(18); }
      ev('mouseup', x1); await sleep(1100);
    };
    let jl = Promise.resolve();
    const jump = idx => jl = jl.then(async () => {
      if (!api) return;
      try { api.turnToPage(idx); } catch (e) { say('turnToPage failed: ' + e.message); }
      await sleep(300);
    });

    async function sweep() {
      if (pdfDoc) { paint(); return; }
      const N = total();
      if (api) {
        for (let g = 0; g < N * 2 && !closed && !pdfDoc; g++) {
          const miss = Array.from({ length: N }, (_, i) => i + 1).filter(p => !cache[p] && !failed.has(p));
          if (!miss.length) break;
          const p = (want && miss.includes(want)) ? want : miss[0];
          say(`Capturing... ${Object.keys(cache).length}/${N}  (turning to page ${p})`);
          await jump(p - 1);
          const t0 = Date.now(); while (!cache[p] && Date.now() - t0 < 5000 && !closed) await sleep(200);
          if (!cache[p]) failed.add(p);
          paint();
        }
      } else {
        say('No API found, turning pages with simulated drags...');
        for (let i = 0; i < Math.ceil(N / 2) + 2 && !closed; i++) await synth(-1);
        for (let i = 0; i < Math.ceil(N / 2) + 2 && !closed; i++) { say(`Capturing... ${Object.keys(cache).length}/${N}`); await synth(1); await sleep(700); }
      }
      if (!closed && !pdfDoc) {
        const got = Object.keys(cache).length;
        say(got >= N ? `All ${N} pages captured. Press ⬇ Download PDF.` : `Captured ${got}/${N}. Red boxes failed.`);
        paint();
      }
    }

    const enc = new TextEncoder();
    const blobBytes = c => new Promise((res, rej) => c.toBlob(async b => b ? res(new Uint8Array(await b.arrayBuffer())) : rej(new Error('JPEG encode failed')), 'image/jpeg', JPEG_QUALITY));

    const fitScale = (pg, targetW) => {
      const v0 = pg.getViewport({ scale: 1 });
      let s = targetW / v0.width;
      if (v0.width * s * v0.height * s > MAX_PIXELS) s = Math.sqrt(MAX_PIXELS / (v0.width * v0.height));
      return s;
    };

    async function hdPreview(n) {
      const T = ++pvTok;
      try { pvTask?.cancel(); } catch {}
      try {
        const pg = await pdfDoc.getPage(n);
        if (T !== pvTok) return;
        const cssW = Math.max(200, (stage.clientWidth - 24) * z);
        const vp = pg.getViewport({ scale: fitScale(pg, cssW * Math.min(window.devicePixelRatio || 1, PREVIEW_DPR_MAX)) });
        const c = $('canvas'); c.width = Math.floor(vp.width); c.height = Math.floor(vp.height);
        const g = c.getContext('2d'); g.fillStyle = '#fff'; g.fillRect(0, 0, c.width, c.height);
        pvTask = pg.render({ canvasContext: g, viewport: vp });
        await pvTask.promise;
        if (T !== pvTok) return;
        c.style.cssText = `width:${cssW}px;max-width:none;height:auto;background:#fff;border-radius:4px;box-shadow:0 6px 30px rgba(0,0,0,.6)`;
        stage.textContent = ''; stage.append(c); stage.scrollTop = 0;
        overlay.dataset.previewReady = '1';
        say(`Page ${n} of ${total()}  ·  HD preview ${c.width}x${c.height}px  ·  +/− to zoom`);
      } catch (e) {
        if (T !== pvTok) return;
        console.warn('HD preview failed', e); showCached();
        overlay.dataset.previewReady = '1';
      }
    }

    async function hdJpeg(n, targetW) {
      const pg = await pdfDoc.getPage(n), vp = pg.getViewport({ scale: fitScale(pg, targetW) });
      const c = $('canvas'); c.width = Math.floor(vp.width); c.height = Math.floor(vp.height);
      const g = c.getContext('2d'); g.fillStyle = '#fff'; g.fillRect(0, 0, c.width, c.height);
      await pg.render({ canvasContext: g, viewport: vp }).promise;
      const bytes = await blobBytes(c); const out = { bytes, w: c.width, h: c.height };
      c.width = c.height = 0; try { pg.cleanup?.(); } catch {}
      return out;
    }
    async function cachedJpeg(c) {
      const w = $('canvas'); w.width = c.width; w.height = c.height;
      const g = w.getContext('2d'); g.fillStyle = '#fff'; g.fillRect(0, 0, w.width, w.height); g.drawImage(c, 0, 0);
      const bytes = await blobBytes(w); const out = { bytes, w: w.width, h: w.height }; w.width = w.height = 0; return out;
    }

    async function buildPdf(nums, targetW) {
      const parts = [], offsets = []; let len = 0;
      const push = x => { const u = typeof x === 'string' ? enc.encode(x) : x; parts.push(u); len += u.length; };
      const obj = (n, body) => { offsets[n] = len; push(`${n} 0 obj\n${body}\nendobj\n`); };
      const stream = (n, dict, bytes) => { offsets[n] = len; push(`${n} 0 obj\n<< ${dict} /Length ${bytes.length} >>\nstream\n`); push(bytes); push('\nendstream\nendobj\n'); };

      push('%PDF-1.4\n%âãÏÓ\n');
      const N = nums.length, count = 2 + 3 * N;
      obj(1, '<< /Type /Catalog /Pages 2 0 R >>');
      obj(2, `<< /Type /Pages /Kids [${nums.map((_, i) => `${3 + i * 3} 0 R`).join(' ')}] /Count ${N} >>`);

      const SHORT = 595.28, LONG = 841.89; let hdCount = 0, firstDim = '';
      for (let i = 0; i < N; i++) {
        say(`Building PDF... page ${i + 1} of ${N}`);
        let j = null;
        if (pdfDoc) { try { j = await hdJpeg(nums[i], targetW); hdCount++; } catch (e) { console.warn('HD render failed for page', nums[i], e); } }
        if (!j) { if (!cache[nums[i]]) throw new Error('page ' + nums[i] + ' could not be rendered'); j = await cachedJpeg(cache[nums[i]].c); }
        if (!i) firstDim = `${j.w}x${j.h}px`;
        const landscape = j.w > j.h, PW = landscape ? LONG : SHORT, PH = landscape ? SHORT : LONG;
        const s = Math.min(PW / j.w, PH / j.h), dw = j.w * s, dh = j.h * s, x = (PW - dw) / 2, y = (PH - dh) / 2;
        const pg = 3 + i * 3, ct = pg + 1, im = pg + 2;
        obj(pg, `<< /Type /Page /Parent 2 0 R /MediaBox [0 0 ${PW} ${PH}] /Resources << /XObject << /Im0 ${im} 0 R >> >> /Contents ${ct} 0 R >>`);
        stream(ct, '', enc.encode(`q ${dw.toFixed(2)} 0 0 ${dh.toFixed(2)} ${x.toFixed(2)} ${y.toFixed(2)} cm /Im0 Do Q`));
        stream(im, `/Type /XObject /Subtype /Image /Width ${j.w} /Height ${j.h} /ColorSpace /DeviceRGB /BitsPerComponent 8 /Filter /DCTDecode`, j.bytes);
        await sleep(0);
      }
      const xref = len;
      push(`xref\n0 ${count + 1}\n0000000000 65535 f \n`);
      for (let n = 1; n <= count; n++) push(String(offsets[n]).padStart(10, '0') + ' 00000 n \n');
      push(`trailer\n<< /Size ${count + 1} /Root 1 0 R >>\nstartxref\n${xref}\n%%EOF`);
      return { blob: new Blob(parts, { type: 'application/pdf' }), hdCount, firstDim };
    }

    const blobToB64 = b => new Promise((res, rej) => { const r = new FileReader(); r.onload = () => res(String(r.result).split(',')[1]); r.onerror = () => rej(r.error); r.readAsDataURL(b); });

    async function deliver(blob, name) {
      const mb = (blob.size / 1048576).toFixed(1) + ' MB';
      const B = window[BRIDGE.obj];
      if (B && typeof B[BRIDGE.method] === 'function') {
        say(`Sending ${mb} to the app...`);
        B[BRIDGE.method](name, await blobToB64(blob));
        overlay.dataset.pdfDone = '1';
        overlay.dataset.pdfResult = 'handed to the app';
        return say(`PDF handed to the app (${mb}). Check your Downloads.`);
      }
      const file = new File([blob], name, { type: 'application/pdf' });
      try {
        if (navigator.canShare?.({ files: [file] })) {
          await navigator.share({ files: [file], title: name });
          overlay.dataset.pdfDone = '1'; overlay.dataset.pdfResult = 'Shared';
          return say(`Shared (${mb}).`);
        }
      } catch (e) { if (e.name === 'AbortError') { overlay.dataset.pdfDone = '1'; overlay.dataset.pdfResult = 'Share cancelled'; return say('Share cancelled.'); } }
      if (lastUrl) URL.revokeObjectURL(lastUrl);
      lastUrl = URL.createObjectURL(blob);
      const a = $('a', 'color:#4ade80;font-weight:700;text-decoration:underline', `⬇ Tap here to save ${name} (${mb})`);
      a.href = lastUrl; a.download = name; a.target = '_blank';
      info.querySelector('.dl')?.remove(); a.className = 'dl'; info.append(a);
      a.click();
      overlay.dataset.pdfDone = '1'; overlay.dataset.pdfResult = 'PDF ready';
      say(`PDF ready (${mb}). Tap the green link above.`);
    }

    const qSel = $('select', 'background:#1f2937;color:#fff;border:1px solid rgba(255,255,255,.18);border-radius:8px;padding:5px;margin:2px');
    [['Standard 1400px', 1400], ['HD 2000px', 2000], ['Max 2800px', 2800], ['Ultra 3600px', 3600]].forEach(([l, v]) => qSel.append(new Option(l, v)));
    qSel.value = 2800;

    const fromIn = $('input', FLD + ';width:46px;text-align:center'); fromIn.type = 'number'; fromIn.min = 1; fromIn.placeholder = 'from';
    const toIn = $('input', FLD + ';width:46px;text-align:center'); toIn.type = 'number'; toIn.min = 1; toIn.placeholder = 'to';
    [fromIn, toIn].forEach(x => x.onkeydown = e => e.stopPropagation());

    async function downloadPdf() {
      if (building || deliveredOnce) return;
      if (!pdfDoc || pdfDoc.destroyed === true) pdfDoc = findPdf();
      const N = total();
      const a = Math.max(1, +fromIn.value || 1), b = Math.min(N, +toIn.value || N);
      const nums = [], missing = [];
      for (let i = a; i <= b; i++) { if (pdfDoc || cache[i]) nums.push(i); else missing.push(i); }
      if (!nums.length) return say('Nothing available in that range.');
      const name = (a === 1 && b === N) ? `${FILE_BASE}.pdf` : `${FILE_BASE}_${a}-${b}.pdf`;
      building = true; dlBtn.style.opacity = .6;
      try {
        const { blob, hdCount, firstDim } = await buildPdf(nums, +qSel.value);
        await deliver(blob, name);
        deliveredOnce = true;
        const tail = hdCount === nums.length ? `  Sharp mode: ${hdCount} pages rendered, first page ${firstDim}.` : `  Warning: only ${hdCount}/${nums.length} sharp, rest low-res (first page ${firstDim}).`;
        say(status.textContent + tail + (missing.length ? `  Pages ${missing.join(', ')} not included.` : ''));
      } catch (e) { overlay.dataset.pdfDone = '1'; overlay.dataset.pdfResult = 'PDF error: ' + e.message; say('PDF error: ' + e.message); }
      building = false; dlBtn.style.opacity = 1; paint();
    }

    const mk = (t, f, extra = '') => { const b = $('button', BTN + extra, t); b.onclick = () => { try { f(); } catch (e) { say('Error: ' + e.message); } }; head.append(b); return b; };
    head.append($('b', 'margin-right:10px;letter-spacing:.5px', '✦ PDF PAGES'));
    const num = $('input', FLD + ';width:52px;text-align:center'); num.value = 1;
    const of = $('span', 'margin:0 6px', '/ ?');
    const go = n => show(n);

    mk('⏮', () => go(1)); mk('◀', () => go(cur - 1)); head.append(num, of);
    mk('▶', () => go(cur + 1)); mk('⏭', () => go(total()));
    mk('−', () => { z = Math.max(.3, z - .15); show(cur); }); mk('+', () => { z = Math.min(4, z + .15); show(cur); }); mk('Fit', () => { z = 1; show(cur); });
    mk('Re-capture', () => { if (pdfDoc) return show(cur); delete cache[cur]; failed.delete(cur); want = cur; show(cur); sweep(); });
    const sec = $('select', 'background:#1f2937;color:#fff;border:1px solid rgba(255,255,255,.18);border-radius:8px;padding:5px;margin:2px');
    [3, 5, 10, 20].forEach(s => sec.append(new Option(s + 's', s)));
    const autoBtn = mk('Auto-play', () => {
      if (auto) { clearInterval(auto); auto = null; autoBtn.textContent = 'Auto-play'; return say('Auto-play stopped'); }
      autoBtn.textContent = 'Stop'; say('Auto-play every ' + sec.value + 's');
      auto = setInterval(() => { if (cur >= total()) { clearInterval(auto); auto = null; autoBtn.textContent = 'Auto-play'; say('Reached the last page'); } else go(cur + 1); }, +sec.value * 1000);
    }, ACC);
    head.append(sec, qSel, $('span', 'margin:0 2px 0 6px;color:#c4b5fd', 'pages'), fromIn, $('span', '', '–'), toIn);
    const dlBtn = mk('⬇ Download PDF', downloadPdf);
    const xb = mk('✕', () => close()); xb.style.marginLeft = 'auto';
    num.onkeydown = e => { e.stopPropagation(); if (e.key === 'Enter') go(+num.value || 1); };

    const diag = $('span', 'color:#fbbf24');
    const pagesIn = $('input', FLD + ';width:56px'); pagesIn.type = 'number'; pagesIn.title = 'Total pages (override)'; pagesIn.placeholder = 'pages';
    const applyB = $('button', BTN, 'Apply');
    applyB.onclick = () => { manualN = +pagesIn.value || 0; show(cur); paint(); };
    pagesIn.onkeydown = e => { e.stopPropagation(); if (e.key === 'Enter') applyB.onclick(); };
    info.append(diag, pagesIn, applyB);

    const ready = i => !!(cache[i] || pdfDoc);
    const paint = () => {
      const N = total(), got = Object.keys(cache).length, done = N && (pdfDoc || got >= N);
      diag.textContent = `flip API: ${api ? 'found' : 'NOT found'} · pages: ${N} · sharp source: ${pdfDoc ? 'FOUND (HD)' : 'not found (low-res copies)'} · app bridge: ${typeof window[BRIDGE.obj]?.[BRIDGE.method] === 'function' ? 'found' : 'not found'}`;
      dlBtn.style.background = done ? 'linear-gradient(135deg,#22c55e,#16a34a)' : 'rgba(255,255,255,.08)';
      dlBtn.style.border = done ? 'none' : '1px solid rgba(255,255,255,.18)';
      dots.textContent = '';
      for (let i = 1; i <= N; i++) {
        const c = cache[i], bg = pdfDoc ? '#4ade80' : c ? (c.ink ? '#4ade80' : '#fbbf24') : failed.has(i) ? '#f87171' : '#4b5563';
        const b = $('span', `cursor:pointer;min-width:26px;text-align:center;padding:3px 6px;border-radius:6px;font:600 11px monospace;color:#000;background:${bg};${i === cur ? 'outline:2px solid #fff' : ''}`, i);
        b.onclick = () => go(i); dots.append(b);
      }
    };

    function showCached() {
      const N = total(), it = cache[cur];
      if (!it) {
        want = cur; stage.textContent = '';
        stage.append($('div', 'color:#9ca3af;margin-top:60px;font-size:14px', api ? `Page ${cur} is not captured yet. Turning the book to it...` : `Page ${cur} is not captured yet. Wait for the sweep, or flip the book to it by hand.`));
        if (api) jump(cur - 1);
        return;
      }
      want = 0;
      const width = Math.max(200, (stage.clientWidth - 24) * z);
      const out = $('canvas', `width:${width}px;max-width:none;height:auto;background:#fff;border-radius:4px;box-shadow:0 6px 30px rgba(0,0,0,.6)`);
      out.width = it.c.width; out.height = it.c.height; out.getContext('2d').drawImage(it.c, 0, 0);
      stage.textContent = ''; stage.append(out); stage.scrollTop = 0;
      say(`Page ${cur} of ${N}` + (it.ink ? '' : '  ·  looks blank') + `  ·  LOW-RES preview (${it.c.width}px): the real document was not found`);
    }

    function show(n) {
      const N = total();
      if (!N) return say('No flipbook found on this page. Type the page count in the box and press Apply.');
      cur = Math.min(Math.max(1, n), N); num.value = cur; of.textContent = '/ ' + N; paint();
      if (pdfDoc) { want = 0; hdPreview(cur); } else showCached();
    }

    const keys = e => {
      if (e.target.tagName === 'INPUT' || e.target.tagName === 'SELECT') return;
      const k = e.key; let used = true;
      if (k === 'ArrowRight' || k === 'PageDown' || k === ' ') go(cur + 1);
      else if (k === 'ArrowLeft' || k === 'PageUp') go(cur - 1);
      else if (k === 'Home') go(1); else if (k === 'End') go(total());
      else if (k === '+' || k === '=') { z = Math.min(4, z + .15); show(cur); }
      else if (k === '-') { z = Math.max(.3, z - .15); show(cur); }
      else if (k === 'Escape') close(); else used = false;
      if (used) { e.preventDefault(); e.stopPropagation(); }
    };
    d.addEventListener('keydown', keys, true);
    overlay.onclick = e => { if (e.target === overlay) close(); };
    function close() {
      closed = true; pvTok++; try { pvTask?.cancel(); } catch {}
      clearInterval(timer); clearInterval(auto); d.removeEventListener('keydown', keys, true); overlay.remove();
      if (lastUrl) URL.revokeObjectURL(lastUrl);
      try { if (api && origIdx != null) api.turnToPage(origIdx); } catch {}
      delete window.__pdfdlg;
    }
    window.__pdfdlg = close;

    api = findApi();
    pdfDoc = findPdf();
    if (!pdfDoc) {
      const t0 = Date.now();
      while (!pdfDoc && Date.now() - t0 < 3500 && !closed) {
        await sleep(250);
        pdfDoc = findPdf();
      }
    }
    overlay.dataset.pdfDocFound = pdfDoc ? '1' : '0';
    try { origIdx = api?.getCurrentPageIndex?.() ?? null; } catch {}
    const vis = canvases().map(keyOf).filter(Boolean);
    show(vis.length ? Math.min(...vis) : 1);
    if (pdfDoc) {
      say(`Real document found: ${pdfDoc.numPages} pages, HD rendering on demand.`);
      paint();
    } else {
      overlay.dataset.previewReady = '1';
      tick();
      sweep();
    }
  }
})();