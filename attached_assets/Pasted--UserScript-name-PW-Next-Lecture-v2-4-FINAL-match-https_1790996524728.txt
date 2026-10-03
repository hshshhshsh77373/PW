// ==UserScript==
// @name         PW Next-Lecture v2.4 FINAL
// @match        https://www.pw.live/*
// @run-at       document-idle
// @grant        none
// ==/UserScript==

(function PWNextV24() {
    'use strict';
    if (window.__PWNextV24?.destroy) { try { window.__PWNextV24.destroy(); } catch(e){} }

    // ============ STORAGE ============
    const SKEY = 'pw_next_v24_settings';
    const CKEY = 'pw_next_v24_cache';
    const PKEY = 'pw_next_v24_bar_pos';
    const S = (() => {
        try { return JSON.parse(localStorage.getItem(SKEY)) || { autoAdvance: true }; }
        catch { return { autoAdvance: true }; }
    })();
    const saveS = () => localStorage.setItem(SKEY, JSON.stringify(S));

    function loadCache() {
        try { return JSON.parse(localStorage.getItem(CKEY)) || null; } catch { return null; }
    }
    function saveCache(d) { localStorage.setItem(CKEY, JSON.stringify(d)); }

    // ============ UTIL ============
    const esc = s => String(s).replace(/[&<>"]/g, c => ({'&':'&amp;','<':'&lt;','>':'&gt;','"':'&quot;'}[c]));

    let toastT = null;
    function toast(msg, ms = 2200) {
        const t = document.getElementById('pwv24-toast');
        if (!t) { console.log('[v24]', msg); return; }
        t.textContent = msg; t.classList.add('show');
        clearTimeout(toastT);
        toastT = setTimeout(() => t.classList.remove('show'), ms);
    }

    // ============ CARD SCAN ============
    function findButton(card) {
        const b = card.querySelector('button[class*="_actionButton_"]');
        if (b) return b;
        return [...card.querySelectorAll('button')].find(x =>
            /^(Watch|Resume|Start|Continue|Play)$/i.test((x.textContent||'').trim())
        ) || null;
    }
    function extractTitle(card) {
        let text = (card.textContent || '').replace(/\s+/g, ' ').trim();
        text = text.replace(/Lecture\s*[•·]\s*/gi, ' ')
            .replace(/\b\d{1,2}\s+(Jan|Feb|Mar|Apr|May|Jun|Jul|Aug|Sep|Oct|Nov|Dec)\s+\d{4}\b/gi, ' ')
            .replace(/\b\d+h:?\d+m\b/g, ' ')
            .replace(/\bWatch\b|\bResume\b|\bStart\b|\bContinue\b/g, ' ')
            .replace(/Notes\s*&\s*more/gi, ' ')
            .replace(/Attempt\s*DPP/gi, ' ')
            .replace(/\s+/g, ' ').trim();
        let main = text.split(/Cell Cycle and Cell Division\s*:\s*DPP/i)[0].trim();
        if (!main || main.length < 6) main = text;
        if (main.length > 40 && main.includes('||')) {
            const first = main.split('||')[0].trim();
            if (first.length > 15) main = first;
        }
        return main.slice(0, 140);
    }
    function scanCards() {
        const set = new Set();
        document.querySelectorAll('[class*="_card_"]').forEach(el => {
            if (el.closest('[data-pwnf-ui]')) return;
            if (el.parentElement?.closest('[class*="_card_"]')) return;
            if (!findButton(el)) return;
            set.add(el);
        });
        const cards = [];
        set.forEach(el => {
            const btn = findButton(el);
            const title = extractTitle(el);
            if (!title) return;
            const m = title.match(/(\d{1,3})\s*[:.\-–]/);
            cards.push({
                el, btn, title,
                num: m ? parseInt(m[1],10) : null,
                isResume: /Resume/i.test(btn.textContent || '')
            });
        });
        cards.sort((a, b) => {
            const cmp = a.el.compareDocumentPosition(b.el);
            return (cmp & Node.DOCUMENT_POSITION_FOLLOWING) ? -1 : 1;
        });
        return cards;
    }

    // ============ CACHE + CLICK HOOK ============
    function hookCardClicks(cards) {
        if (!cards.length) return;
        const url = location.href;
        const subj = (url.match(/subjects\/([^\/]+)/) || [])[1] || 'unknown';
        const chap = (url.match(/chapterId=([a-f0-9]+)/i) || [])[1] || 'unknown';
        saveCache({
            savedAt: Date.now(),
            sourceUrl: url,
            subjectSlug: decodeURIComponent(subj),
            chapterId: chap,
            cards: cards.map((c, i) => ({
                idx: i, title: c.title, num: c.num, isResume: c.isResume
            }))
        });
        cards.forEach((c, i) => {
            if (c.btn.__pwv24Hooked) return;
            c.btn.__pwv24Hooked = true;
            c.btn.addEventListener('click', () => {
                localStorage.setItem('pw_next_v24_current_idx', String(i));
                localStorage.setItem('pw_next_v24_current_title', c.title);
                localStorage.setItem('pw_next_v24_current_num', String(c.num ?? ''));
            }, true);
        });
    }

    // ============ CURRENT / NEXT ============
    function getCache() {
        const c = loadCache();
        if (!c) return null;
        if (Date.now() - c.savedAt > 24 * 60 * 60 * 1000) return null;
        return c;
    }
    function currentIdxFromCache() {
        const raw = localStorage.getItem('pw_next_v24_current_idx');
        if (raw != null) {
            const i = parseInt(raw, 10);
            if (!isNaN(i)) return i;
        }
        const t = localStorage.getItem('pw_next_v24_current_title');
        const cache = getCache();
        if (t && cache) {
            const i = cache.cards.findIndex(c => c.title === t);
            if (i >= 0) return i;
        }
        return -1;
    }

    // ============ NAVIGATION (off-by-one fix) ============
    function nextIdxOf(cur, len) {
        if (cur > 0) return cur - 1;
        if (cur === 0) return -1;
        if (cur === -1) return len - 1;
        return -1;
    }

    function goNextFromChapter(manual) {
        const cards = scanCards();
        if (!cards.length) { toast('❌ No cards'); return; }
        const cur = cards.findIndex(c => c.isResume);
        const nxt = nextIdxOf(cur, cards.length);
        if (nxt < 0) { toast('�� End of series'); return; }
        const t = cards[nxt];
        localStorage.setItem('pw_next_v24_current_idx', String(nxt));
        localStorage.setItem('pw_next_v24_current_title', t.title);
        toast(`⏭ ${manual ? '' : 'Auto · '}${t.title.slice(0, 45)}…`);
        try { t.el.scrollIntoView({ block: 'center', behavior: 'smooth' }); } catch(e){}
        setTimeout(() => { try { t.btn.click(); } catch(e){} }, 450);
    }

    function goNextFromVideo(manual) {
        const cache = getCache();
        if (!cache) { toast('❌ No cache. Open chapter page once.'); return; }
        const cur = currentIdxFromCache();
        const nxt = nextIdxOf(cur, cache.cards.length);
        if (nxt < 0) { toast('?� End of series'); return; }
        const t = cache.cards[nxt];
        localStorage.setItem('pw_next_v24_pending', JSON.stringify({ idx: nxt, title: t.title }));
        localStorage.setItem('pw_next_v24_current_idx', String(nxt));
        localStorage.setItem('pw_next_v24_current_title', t.title);
        toast(`⏭ ${manual ? '' : 'Auto · '}${t.title.slice(0, 45)}…`);
        window.location.href = cache.sourceUrl;
    }

    function handlePending() {
        const p = localStorage.getItem('pw_next_v24_pending');
        if (!p) return;
        localStorage.removeItem('pw_next_v24_pending');
        const { idx } = JSON.parse(p);
        setTimeout(() => {
            const cards = scanCards();
            const t = cards[idx];
            if (!t) { toast('⚠ Target not found'); return; }
            toast(`▶ Resuming ${t.title.slice(0, 42)}…`);
            try { t.el.scrollIntoView({ block: 'center', behavior: 'smooth' }); } catch(e){}
            setTimeout(() => { try { t.btn.click(); } catch(e){} }, 600);
        }, 1500);
    }

    // ============ VIDEO PAGE ============
    function isVideoPage() {
        if (location.pathname.startsWith('/watch')) return true;
        if (document.querySelector('video')) return true;
        return false;
    }
    let armed = true;
    function attachEndedWatcher() {
        if (!S.autoAdvance) return;
        if (!isVideoPage()) return;
        armed = true;
        document.querySelectorAll('video').forEach(v => {
            if (v.__pwv24) return;
            v.__pwv24 = true;
            v.addEventListener('ended', () => onEnded('ended'));
            v.addEventListener('timeupdate', () => {
                if (v.duration && v.duration - v.currentTime < 2 && v.currentTime > 5) onEnded('near-end');
            });
        });
    }
    function onEnded(src) {
        if (!armed || !S.autoAdvance) return;
        armed = false;
        console.log('[v24] ended via', src);
        toast('▶ Auto-advancing…');
        setTimeout(() => goNextFromVideo(false), 900);
    }

    // ============ DRAG / POSITION MEMORY ============
    function loadPos() {
        try { return JSON.parse(localStorage.getItem(PKEY)) || null; } catch { return null; }
    }
    function savePos(x, y) {
        localStorage.setItem(PKEY, JSON.stringify({ x, y, w: innerWidth, h: innerHeight }));
    }

    function clampToViewport(x, y, el) {
        const w = el.offsetWidth, h = el.offsetHeight;
        const pad = 4;
        x = Math.max(pad, Math.min(innerWidth - w - pad, x));
        y = Math.max(pad, Math.min(innerHeight - h - pad, y));
        return { x, y };
    }

    // ============ AUTO-DIM / HOVER-RESTORE ============
    // BASE_SIZE = 0.75  →  initial state is 75% (25% smaller than the raw size)
    // DIM_SIZE  = 0.90 × base = ~0.675  →  when dimmed, slightly smaller again
    const BASE_SIZE = 0.75;   // ← your requested 25% reduction
    const DIM_SIZE  = 0.90;   // ← 10% further reduction only in dimmed state

    let dimTimer = null;
    function scheduleDim(bar) {
        clearTimeout(dimTimer);
        dimTimer = setTimeout(() => {
            if (bar.classList.contains('dragging')) { scheduleDim(bar); return; }
            bar.classList.add('dimmed');
        }, 10000);
    }
    function undim(bar) {
        bar.classList.remove('dimmed');
        scheduleDim(bar);
    }
    function attachDimBehavior(bar) {
        bar.addEventListener('mouseenter', () => { undim(bar); });
        bar.addEventListener('mouseleave', () => { scheduleDim(bar); });
        bar.addEventListener('pointerdown', () => { undim(bar); });
        scheduleDim(bar);
    }

    function attachDrag(bar, handle) {
        let dragging = false;
        let startX = 0, startY = 0;
        let origLeft = 0, origTop = 0;
        let moved = false;
        const THRESHOLD = 6;

        const onDown = (e) => {
            dragging = true;
            moved = false;

            const rect = bar.getBoundingClientRect();
            startX = e.clientX;
            startY = e.clientY;
            origLeft = rect.left;
            origTop = rect.top;

            bar.style.left = origLeft + 'px';
            bar.style.top = origTop + 'px';
            bar.style.right = 'auto';
            bar.style.bottom = 'auto';
            bar.style.transform = 'scale(1)';
            bar.style.transition = 'none';

            bar.classList.remove('dimmed');
            clearTimeout(dimTimer);

            try { handle.setPointerCapture(e.pointerId); } catch(err) {}
            e.preventDefault();
        };

        const onMove = (e) => {
            if (!dragging) return;
            const dx = e.clientX - startX;
            const dy = e.clientY - startY;
            if (!moved && Math.hypot(dx, dy) > THRESHOLD) {
                moved = true;
                bar.classList.add('dragging');
            }
            if (!moved) return;

            const { x, y } = clampToViewport(origLeft + dx, origTop + dy, bar);
            bar.style.left = x + 'px';
            bar.style.top = y + 'px';
        };

        const onUp = (e) => {
            if (!dragging) return;
            dragging = false;
            bar.classList.remove('dragging');
            try { handle.releasePointerCapture(e.pointerId); } catch(err) {}

            if (moved) {
                const rect = bar.getBoundingClientRect();
                savePos(rect.left, rect.top);

                const clickBlocker = (ev) => {
                    ev.stopPropagation();
                    ev.preventDefault();
                };
                bar.addEventListener('click', clickBlocker, { capture: true, once: true });
                setTimeout(() => bar.removeEventListener('click', clickBlocker, { capture: true }), 100);
            } else {
                applySavedPos(bar);
            }
            scheduleDim(bar);
        };

        handle.addEventListener('pointerdown', onDown);
        handle.addEventListener('pointermove', onMove);
        handle.addEventListener('pointerup', onUp);
        handle.addEventListener('pointercancel', onUp);
    }

    function applySavedPos(bar) {
        const pos = loadPos();
        const sizeChanged = pos && (
            Math.abs(pos.w - innerWidth) > 200 ||
            Math.abs(pos.h - innerHeight) > 200
        );
        if (pos && !sizeChanged) {
            const { x, y } = clampToViewport(pos.x, pos.y, bar);
            bar.style.left = x + 'px';
            bar.style.top = y + 'px';
            bar.style.right = 'auto';
            bar.style.bottom = 'auto';
            bar.style.transform = `scale(${BASE_SIZE})`;
            bar.style.transformOrigin = 'top left';
        } else {
            bar.style.left = '50%';
            bar.style.top = 'auto';
            bar.style.bottom = '16px';
            bar.style.right = 'auto';
            bar.style.transform = `translateX(-50%) scale(${BASE_SIZE})`;
            bar.style.transformOrigin = 'center bottom';
        }
    }

    // ============ UI ============
    const CSS = `
        #pwv24-bar { position:fixed; bottom:16px; left:50%;
            transform:translateX(-50%) scale(${BASE_SIZE});
            transform-origin:center bottom;
            display:flex; align-items:center; gap:8px;
            background:rgba(6,20,12,.92); border:1.5px solid #00ff66;
            border-radius:50px; padding:6px 10px 6px 6px;
            z-index:2147483000; backdrop-filter:blur(12px);
            box-shadow:0 4px 24px rgba(0,255,102,.35);
            font-family:'Segoe UI',system-ui,sans-serif;
            transition:opacity .45s ease, transform .35s ease;
            touch-action:none;
            user-select:none;
            cursor:grab;
            opacity:1;
            will-change:opacity, transform;
        }
        /* Dimmed state — after 10s idle: dim opacity + slightly smaller */
        #pwv24-bar.dimmed {
            opacity:.25;
        }
        #pwv24-bar:not(.custom-pos).dimmed {
            transform:translateX(-50%) scale(${BASE_SIZE * DIM_SIZE});
        }
        /* Custom-positioned bar keeps its own scale-only for dim */
        #pwv24-bar.custom-pos { transform:scale(${BASE_SIZE}); transform-origin:top left; }
        #pwv24-bar.custom-pos.dimmed {
            opacity:.25;
            transform:scale(${BASE_SIZE * DIM_SIZE});
        }
        /* Hover restores full */
        #pwv24-bar:hover,
        #pwv24-bar.dimmed:hover {
            opacity:1;
        }
        #pwv24-bar:not(.custom-pos):hover,
        #pwv24-bar:not(.custom-pos).dimmed:hover {
            transform:translateX(-50%) scale(${BASE_SIZE});
        }
        #pwv24-bar.custom-pos:hover,
        #pwv24-bar.custom-pos.dimmed:hover {
            transform:scale(${BASE_SIZE});
        }
        /* Drag overrides everything */
        #pwv24-bar.dragging {
            cursor:grabbing;
            opacity:1 !important;
            box-shadow:0 8px 40px rgba(0,255,102,.6);
            transform:scale(1.03) !important;
            transition:none;
        }
        #pwv24-bar button { cursor:pointer; }
        #pwv24-drag-handle {
            width:18px; height:32px; border-radius:6px;
            display:flex; align-items:center; justify-content:center;
            color:#4a8; font-size:14px; font-weight:900;
            cursor:grab; touch-action:none;
            letter-spacing:-2px;
        }
        #pwv24-drag-handle:active { cursor:grabbing; }
        #pwv24-next { background:linear-gradient(135deg,#00ff66,#00aa44); color:#000;
            border:none; border-radius:50px; padding:8px 16px;
            font-size:13px; font-weight:900;
            display:flex; align-items:center; gap:6px;
            box-shadow:0 0 14px rgba(0,255,102,.55);
            -webkit-tap-highlight-color:transparent; }
        #pwv24-next:active { transform:scale(.94); }
        #pwv24-info { font-size:10px; color:#8fe; max-width:170px;
            overflow:hidden; text-overflow:ellipsis; white-space:nowrap; }
        #pwv24-more { background:rgba(0,255,102,.15); color:#8fe;
            border:1px solid rgba(0,255,102,.4); border-radius:50%;
            width:32px; height:32px; font-size:14px;
            display:flex; align-items:center; justify-content:center; }
        #pwv24-panel { position:fixed; right:12px; bottom:80px;
            width:min(94vw,420px); max-height:76vh;
            display:none; flex-direction:column;
            background:linear-gradient(135deg,#04140a,#062616);
            border:1.5px solid #00ff66; border-radius:16px;
            z-index:2147483000; color:#eaffea;
            box-shadow:0 0 40px rgba(0,255,102,.35);
            overflow:hidden; font-family:'Segoe UI',system-ui,sans-serif; }
        #pwv24-panel.show { display:flex; }
        .pwv24-head { display:flex; align-items:center; gap:8px; padding:10px 12px;
            border-bottom:1px solid rgba(0,255,102,.25);
            font-weight:800; color:#8fe; font-size:13px; }
        .pwv24-head .grow { flex:1; }
        .pwv24-x { background:#0f5; color:#000; border:none; border-radius:50%;
            width:26px; height:26px; cursor:pointer; font-size:13px; font-weight:800; }
        .pwv24-body { overflow-y:auto; padding:10px 12px 14px; }
        .pwv24-body::-webkit-scrollbar { width:5px; }
        .pwv24-body::-webkit-scrollbar-thumb { background:#0f8; border-radius:10px; }
        .pwv24-sec { background:rgba(0,0,0,.35); border:1px solid rgba(0,255,102,.15);
            border-radius:10px; padding:10px; margin-bottom:10px; }
        .pwv24-lbl { font-size:11px; font-weight:800; color:#8fe; margin-bottom:6px;
            display:flex; align-items:center; gap:6px; }
        .pwv24-lbl small { color:#8a8; font-weight:400; margin-left:auto; }
        .pwv24-btn { background:rgba(0,255,102,.15); color:#8fe;
            border:1px solid rgba(0,255,102,.4); border-radius:8px;
            padding:6px 10px; font-size:11px; font-weight:800; cursor:pointer; }
        .pwv24-btn.solid { background:linear-gradient(135deg,#00ff66,#00aa44); color:#000;
            border:none; width:100%; padding:10px; font-size:13px; border-radius:10px; }
        .pwv24-sw { display:flex; align-items:center; gap:8px; font-size:12px; color:#dfe; }
        .pwv24-sw input { width:18px; height:18px; accent-color:#00ff66; }
        .pwv24-item { display:flex; align-items:center; gap:6px;
            padding:7px 8px; margin-bottom:5px; border-radius:8px;
            background:rgba(0,0,0,.3);
            border:1px solid rgba(0,255,102,.12); font-size:11px; }
        .pwv24-item .num { background:#0f8; color:#000; font-weight:800;
            border-radius:5px; padding:1px 7px; font-size:10px;
            min-width:22px; text-align:center; }
        .pwv24-item .title { flex:1; color:#dfe; overflow:hidden;
            text-overflow:ellipsis; white-space:nowrap; }
        .pwv24-item .go { background:rgba(0,255,102,.2); color:#8fe; border:none;
            border-radius:6px; padding:3px 8px; font-size:9px; font-weight:800; cursor:pointer; }
        .pwv24-item.current { border-color:#ffd93d; background:rgba(255,217,61,.1); }
        .pwv24-item.current .num { background:#ffd93d; }
        .pwv24-item.next { border-color:#00ffff; background:rgba(0,255,255,.08); }
        .pwv24-item.next .num { background:#00ffff; }
        #pwv24-toast { position:fixed; left:50%; bottom:90px; transform:translateX(-50%);
            background:rgba(0,0,0,.9); color:#fff; border:1px solid #00ff66;
            border-radius:20px; padding:8px 16px; font-size:12px;
            z-index:2147483001; opacity:0; pointer-events:none;
            transition:opacity .25s ease; max-width:85vw; text-align:center; }
        #pwv24-toast.show { opacity:1; }
    `;
    function addStyle() {
        document.getElementById('pwv24-style')?.remove();
        const s = document.createElement('style'); s.id='pwv24-style'; s.textContent = CSS;
        document.head.appendChild(s);
    }

    function refreshList() {
        const listEl = document.getElementById('pwv24-list');
        const cntEl = document.getElementById('pwv24-count');
        const subEl = document.getElementById('pwv24-sub');
        const infoEl = document.getElementById('pwv24-info');
        if (!listEl) return;

        const onVideo = isVideoPage();
        const cards = onVideo ? [] : scanCards();

        if (!onVideo && cards.length) {
            hookCardClicks(cards);
            subEl.textContent = 'live · chapter';
            cntEl.textContent = `(${cards.length})`;
            const cur = cards.findIndex(c => c.isResume);
            const nxt = nextIdxOf(cur, cards.length);
            listEl.innerHTML = cards.map((c, i) => {
                const cls = i === cur ? 'current' : (i === nxt ? 'next' : '');
                const badge = i === cur ? 'NOW' : (i === nxt ? 'NEXT' : '▶');
                return `<div class="pwv24-item ${cls}" data-i="${i}">
                    <span class="num">${c.num ?? (i+1)}</span>
                    <span class="title" title="${esc(c.title)}">${esc(c.title)}</span>
                    <button class="go" data-go="${i}">${badge}</button>
                </div>`;
            }).join('');
            listEl.querySelectorAll('[data-go]').forEach(b => b.addEventListener('click', () => {
                const i = +b.dataset.go;
                const t = cards[i];
                localStorage.setItem('pw_next_v24_current_idx', String(i));
                localStorage.setItem('pw_next_v24_current_title', t.title);
                toast(`▶ ${t.title.slice(0, 45)}…`);
                try { t.el.scrollIntoView({ block: 'center', behavior: 'smooth' }); } catch(e){}
                setTimeout(() => { try { t.btn.click(); } catch(e){} }, 400);
            }));
            infoEl.textContent = `now: ${cards[cur]?.num ?? '?'} · next: ${cards[nxt]?.num ?? 'end'}`;
        } else {
            const cache = getCache();
            if (!cache) {
                subEl.textContent = 'no cache';
                cntEl.textContent = '(0)';
                listEl.innerHTML = '<div style="font-size:10px;color:#8a8">Open the chapter page first to load the list.</div>';
                infoEl.textContent = 'no cache';
                return;
            }
            subEl.textContent = `cached · ${new Date(cache.savedAt).toLocaleTimeString().slice(0,5)}`;
            cntEl.textContent = `(${cache.cards.length})`;
            const cur = currentIdxFromCache();
            const nxt = nextIdxOf(cur, cache.cards.length);
            listEl.innerHTML = cache.cards.map((c, i) => {
                const cls = i === cur ? 'current' : (i === nxt ? 'next' : '');
                const badge = i === cur ? 'NOW' : (i === nxt ? 'NEXT' : '▶');
                return `<div class="pwv24-item ${cls}" data-i="${i}">
                    <span class="num">${c.num ?? (i+1)}</span>
                    <span class="title" title="${esc(c.title)}">${esc(c.title)}</span>
                    <button class="go" data-go="${i}">${badge}</button>
                </div>`;
            }).join('');
            listEl.querySelectorAll('[data-go]').forEach(b => b.addEventListener('click', () => {
                const i = +b.dataset.go;
                const t = cache.cards[i];
                localStorage.setItem('pw_next_v24_current_idx', String(i));
                localStorage.setItem('pw_next_v24_current_title', t.title);
                localStorage.setItem('pw_next_v24_pending', JSON.stringify({ idx: i, title: t.title }));
                toast(`▶ Going to ${t.title.slice(0, 40)}…`);
                setTimeout(() => { window.location.href = cache.sourceUrl; }, 400);
            }));
            infoEl.textContent = `now: ${cache.cards[cur]?.num ?? '?'} · next: ${cache.cards[nxt]?.num ?? 'end'}`;
        }
    }

    function mountUI() {
        document.getElementById('pwv24-root')?.remove();
        const root = document.createElement('div');
        root.id = 'pwv24-root';
        root.setAttribute('data-pwnf-ui','1');
        root.innerHTML = `
            <div id="pwv24-bar">
                <div id="pwv24-drag-handle" title="Drag me">⋮⋮</div>
                <button id="pwv24-next">⏭ NEXT</button>
                <span id="pwv24-info">…</span>
                <button id="pwv24-more">⋯</button>
            </div>
            <div id="pwv24-panel">
                <div class="pwv24-head">
                    <span>⏭ Next-Lecture v2.4</span>
                    <span class="grow"></span>
                    <button class="pwv24-x" id="pwv24-close">✕</button>
                </div>
                <div class="pwv24-body">
                    <div class="pwv24-sec">
                        <label class="pwv24-sw"><input type="checkbox" id="pwv24-auto"> Auto-play next when video ends</label>
                        <div style="font-size:9px;color:#8a8;margin-top:6px;line-height:1.4">
                            💡 Drag the bar by the <b>⋮⋮</b> handle to move it anywhere.
                            Position is remembered. After 10s idle, the bar dims to 25% and shrinks slightly;
                            hover (or drag) restores it.
                            <button class="pwv24-btn" id="pwv24-reset" style="margin-top:6px;font-size:10px;padding:4px 8px">↺ Reset bar position</button>
                        </div>
                    </div>
                    <div class="pwv24-sec">
                        <div class="pwv24-lbl">📚 Lectures <span id="pwv24-count"></span>
                            <small id="pwv24-sub"></small>
                        </div>
                        <div id="pwv24-list"></div>
                        <div style="display:flex;gap:6px;margin-top:8px;flex-wrap:wrap">
                            <button class="pwv24-btn" id="pwv24-rescan">🔎 Re-scan</button>
                            <button class="pwv24-btn" id="pwv24-clear">🗑 Clear cache</button>
                        </div>
                    </div>
                    <button class="pwv24-btn solid" id="pwv24-go">⏭ GO TO NEXT LECTURE</button>
                </div>
            </div>
            <div id="pwv24-toast"></div>
        `;
        document.body.appendChild(root);

        const bar = document.getElementById('pwv24-bar');
        const handle = document.getElementById('pwv24-drag-handle');
        attachDrag(bar, handle);
        attachDimBehavior(bar);

        requestAnimationFrame(() => {
            applySavedPos(bar);
            if (loadPos()) bar.classList.add('custom-pos');
        });

        document.getElementById('pwv24-next').addEventListener('click', () => {
            if (isVideoPage()) goNextFromVideo(true); else goNextFromChapter(true);
        });
        document.getElementById('pwv24-go').addEventListener('click', () => {
            if (isVideoPage()) goNextFromVideo(true); else goNextFromChapter(true);
        });
        document.getElementById('pwv24-close').addEventListener('click', () => {
            document.getElementById('pwv24-panel').classList.remove('show');
        });
        document.getElementById('pwv24-more').addEventListener('click', () => {
            const p = document.getElementById('pwv24-panel');
            p.classList.toggle('show');
            if (p.classList.contains('show')) refreshList();
        });
        document.getElementById('pwv24-rescan').addEventListener('click', refreshList);
        document.getElementById('pwv24-clear').addEventListener('click', () => {
            localStorage.removeItem(CKEY);
            ['pw_next_v24_current_idx','pw_next_v24_current_title','pw_next_v24_current_num','pw_next_v24_pending']
                .forEach(k => localStorage.removeItem(k));
            toast('🗑 Cleared');
            refreshList();
        });
        document.getElementById('pwv24-reset').addEventListener('click', () => {
            localStorage.removeItem(PKEY);
            bar.classList.remove('custom-pos');
            applySavedPos(bar);
            toast('↺ Bar position reset');
        });

        const auto = document.getElementById('pwv24-auto');
        auto.checked = S.autoAdvance;
        auto.onchange = () => { S.autoAdvance = auto.checked; saveS(); if (auto.checked) attachEndedWatcher(); };

        refreshList();
        attachEndedWatcher();
    }

    let tmr = null;
    function schedule() {
        clearTimeout(tmr);
        tmr = setTimeout(() => { refreshList(); attachEndedWatcher(); }, 500);
    }

    function run() {
        console.log('%c⏭ PW NEXT-LECTURE v2.4 FINAL', 'color:#0f8;font-size:16px;font-weight:bold');
        addStyle();
        mountUI();
        handlePending();
        const mo = new MutationObserver(schedule);
        mo.observe(document.body, { childList: true, subtree: true });
        window.__pwv24MO = mo;
        const iv = setInterval(() => attachEndedWatcher(), 2500);
        window.__pwv24IV = iv;
        window.addEventListener('resize', () => {
            const bar = document.getElementById('pwv24-bar');
            if (bar) applySavedPos(bar);
        });
    }

    function destroy() {
        try { window.__pwv24MO?.disconnect(); } catch(e){}
        try { clearInterval(window.__pwv24IV); } catch(e){}
        clearTimeout(dimTimer);
        document.querySelectorAll('#pwv24-root,#pwv24-toast').forEach(e => e.remove());
        document.getElementById('pwv24-style')?.remove();
    }
    window.__PWNextV24 = { destroy, refreshList, getCache };

    if (document.readyState === 'complete') setTimeout(run, 600);
    else window.addEventListener('load', () => setTimeout(run, 600), { once: true });
})();