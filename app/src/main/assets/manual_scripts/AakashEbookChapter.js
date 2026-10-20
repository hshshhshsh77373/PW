(() => {
  window.__pdfdlg?.();
  const d = document;
  const $ = (t, c, x) => { const e = d.createElement(t); if (c) e.style.cssText = c; if (x != null) e.textContent = x; return e; };
  const sleep = ms => new Promise(r => setTimeout(r, ms));

  // ---- CONFIG: the Android bridge your app exposes ----
  const BRIDGE = { obj: 'Android', method: 'savePdf' };   // window.Android.savePdf(fileName, base64)
  const FILE_NAME = 'pages.pdf';
  const JPEG_QUALITY = 0.92;
  const MAX_PIXELS = 16e6;                                 // safety cap per page (WebView canvas limit)

  // ---------- UI ----------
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

  // ---------- state ----------
  const cache = {}, failed = new Set();
  let api = null, pdfDoc = null, cur = 1, z = 1, want = 0, auto = null, closed = false, manualN = 0, origIdx = null, building = false, lastUrl = null;

  // ---------- book helpers ----------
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

  // page-flip API out of React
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

  // the real pdf.js document (PDFDocumentProxy) that react-pdf loaded, for sharp re-rendering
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

  // ---------- pixel helpers ----------
  const probe = c => {
    const t = $('canvas'); t.width = 48; t.height = 64;
    const g = t.getContext('2d', { willReadFrequently: true }); g.drawImage(c, 0, 0, 48, 64);
    const a = g.getImageData(0, 0, 48, 64).data; let ink = 0, sig = 0;
    for (let i = 0; i < a.length; i += 4) { if (a[i + 3] > 0 && (a[i] < 235 || a[i + 1] < 235 || a[i + 2] < 235)) ink++; sig = (sig + a[i] * 3 + a[i + 1] * 5 + a[i + 2] * 7 + a[i + 3]) % 1e9; }
    return { ink: ink > 15, sig };
  };
  const clone = c => { const o = $('canvas'); o.width = c.width; o.height = c.height; o.getContext('2d').drawImage(c, 0, 0); return o; };

  // ---------- passive collector ----------
  const seen = new WeakMap();
  const tick = () => {
    if (closed) return;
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
  const timer = setInterval(tick, 350);

  // ---------- turning the book ----------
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
    const N = total();
    if (api) {
      for (let g = 0; g < N * 2 && !closed; g++) {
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
    if (!closed) {
      const got = Object.keys(cache).length;
      say(got >= N ? `All ${N} pages captured. Choose a quality and press ⬇ Download PDF.` : `Captured ${got}/${N}. Red boxes failed: flip the book to them by hand and they will be picked up, or press Re-capture.`);
      paint();
    }
  }

  // ---------- PDF builder ----------
  const enc = new TextEncoder();
  const blobBytes = c => new Promise((res, rej) => c.toBlob(async b => b ? res(new Uint8Array(await b.arrayBuffer())) : rej(new Error('JPEG encode failed')), 'image/jpeg', JPEG_QUALITY));

  // from a captured (small) canvas: flatten onto white, encode
  const toJpeg = async c => {
    const w = $('canvas'); w.width = c.width; w.height = c.height;
    const g = w.getContext('2d'); g.fillStyle = '#fff'; g.fillRect(0, 0, w.width, w.height); g.drawImage(c, 0, 0);
    const bytes = await blobBytes(w); const out = { bytes, w: w.width, h: w.height }; w.width = w.height = 0; return out;
  };

  // from the real PDF document: re-render sharply at the chosen width
  const hdJpeg = async (n, targetW) => {
    const pg = await pdfDoc.getPage(n), v0 = pg.getViewport({ scale: 1 });
    let scale = targetW / v0.width;
    if (v0.width * scale * v0.height * scale > MAX_PIXELS) scale = Math.sqrt(MAX_PIXELS / (v0.width * v0.height));
    const vp = pg.getViewport({ scale });
    const c = $('canvas'); c.width = Math.floor(vp.width); c.height = Math.floor(vp.height);
    const g = c.getContext('2d'); g.fillStyle = '#fff'; g.fillRect(0, 0, c.width, c.height);
    await pg.render({ canvasContext: g, viewport: vp }).promise;
    const bytes = await blobBytes(c); const out = { bytes, w: c.width, h: c.height };
    c.width = c.height = 0; try { pg.cleanup?.(); } catch {}
    return out;
  };

  async function buildPdf(nums, targetW) {
    const parts = [], offsets = []; let len = 0;
    const push = x => { const u = typeof x === 'string' ? enc.encode(x) : x; parts.push(u); len += u.length; };
    const obj = (n, body) => { offsets[n] = len; push(`${n} 0 obj\n${body}\nendobj\n`); };
    const stream = (n, dict, bytes) => { offsets[n] = len; push(`${n} 0 obj\n<< ${dict} /Length ${bytes.length} >>\nstream\n`); push(bytes); push('\nendstream\nendobj\n'); };

    push('%PDF-1.4\n%âãÏÓ\n');
    const N = nums.length, count = 2 + 3 * N;
    obj(1, '<< /Type /Catalog /Pages 2 0 R >>');
    obj(2, `<< /Type /Pages /Kids [${nums.map((_, i) => `${3 + i * 3} 0 R`).join(' ')}] /Count ${N} >>`);

    const SHORT = 595.28, LONG = 841.89; let hdCount = 0;
    for (let i = 0; i < N; i++) {
      say(`Building PDF... page ${i + 1} of ${N}`);
      let j = null;
      if (pdfDoc) { try { j = await hdJpeg(nums[i], targetW); hdCount++; } catch (e) { console.warn('HD render failed for page', nums[i], e); } }
      if (!j) { if (!cache[nums[i]]) throw new Error('page ' + nums[i] + ' could not be rendered or captured'); j = await toJpeg(cache[nums[i]].c); }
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
    return { blob: new Blob(parts, { type: 'application/pdf' }), hdCount };
  }

  const blobToB64 = b => new Promise((res, rej) => { const r = new FileReader(); r.onload = () => res(String(r.result).split(',')[1]); r.onerror = () => rej(r.error); r.readAsDataURL(b); });

  async function deliver(blob, name) {
    const mb = (blob.size / 1048576).toFixed(1) + ' MB';
    const B = window[BRIDGE.obj];
    if (B && typeof B[BRIDGE.method] === 'function') {
      say(`Sending ${mb} to the app...`);
      B[BRIDGE.method](name, await blobToB64(blob));
      return say(`PDF handed to the app (${mb}). Check your Downloads.`);
    }
    const file = new File([blob], name, { type: 'application/pdf' });
    try {
      if (navigator.canShare?.({ files: [file] })) { await navigator.share({ files: [file], title: name }); return say(`Shared (${mb}).`); }
    } catch (e) { if (e.name === 'AbortError') return say('Share cancelled.'); }
    if (lastUrl) URL.revokeObjectURL(lastUrl);
    lastUrl = URL.createObjectURL(blob);
    const a = $('a', 'color:#4ade80;font-weight:700;text-decoration:underline', `⬇ Tap here to save ${name} (${mb})`);
    a.href = lastUrl; a.download = name; a.target = '_blank';
    info.querySelector('.dl')?.remove(); a.className = 'dl'; info.append(a);
    a.click();
    say(`PDF ready (${mb}). If nothing downloaded, tap the green link above (WebView needs the app bridge).`);
  }

  const qSel = $('select', 'background:#1f2937;color:#fff;border:1px solid rgba(255,255,255,.18);border-radius:8px;padding:5px;margin:2px');
  [['Standard 1400px', 1400], ['HD 2000px', 2000], ['Max 2800px', 2800]].forEach(([l, v]) => qSel.append(new Option(l, v)));
  qSel.value = 2000;

  async function downloadPdf() {
    if (building) return;
    if (!pdfDoc || (pdfDoc.destroyed === true)) pdfDoc = findPdf();
    const N = total(), nums = [], missing = [];
    for (let i = 1; i <= N; i++) { if (pdfDoc || cache[i]) nums.push(i); else missing.push(i); }
    if (!nums.length) return say('Nothing captured yet, nothing to save.');
    building = true; dlBtn.style.opacity = .6;
    try {
      const { blob, hdCount } = await buildPdf(nums, +qSel.value);
      await deliver(blob, FILE_NAME);
      const tail = hdCount === nums.length ? `  Sharp mode: all ${hdCount} pages rendered at ${qSel.value}px.` : `  Warning: only ${hdCount}/${nums.length} pages were sharp, the rest used the small captured copies.`;
      say(status.textContent + tail + (missing.length ? `  Pages ${missing.join(', ')} not included.` : ''));
    } catch (e) { say('PDF error: ' + e.message); }
    building = false; dlBtn.style.opacity = 1; paint();
  }

  // ---------- controls ----------
  const mk = (t, f, extra = '') => { const b = $('button', BTN + extra, t); b.onclick = () => { try { f(); } catch (e) { say('Error: ' + e.message); } }; head.append(b); return b; };
  head.append($('b', 'margin-right:10px;letter-spacing:.5px', '✦ PDF PAGES'));
  const num = $('input', FLD + ';width:52px;text-align:center'); num.value = 1;
  const of = $('span', 'margin:0 6px', '/ ?');
  const go = n => show(n);

  mk('⏮', () => go(1)); mk('◀', () => go(cur - 1)); head.append(num, of);
  mk('▶', () => go(cur + 1)); mk('⏭', () => go(total()));
  mk('−', () => { z = Math.max(.3, z - .15); show(cur); }); mk('+', () => { z = Math.min(4, z + .15); show(cur); }); mk('Fit', () => { z = 1; show(cur); });
  mk('Re-capture', () => { delete cache[cur]; failed.delete(cur); want = cur; show(cur); sweep(); });
  const sec = $('select', 'background:#1f2937;color:#fff;border:1px solid rgba(255,255,255,.18);border-radius:8px;padding:5px;margin:2px');
  [3, 5, 10, 20].forEach(s => sec.append(new Option(s + 's', s)));
  const autoBtn = mk('Auto-play', () => {
    if (auto) { clearInterval(auto); auto = null; autoBtn.textContent = 'Auto-play'; return say('Auto-play stopped'); }
    autoBtn.textContent = 'Stop'; say('Auto-play every ' + sec.value + 's');
    auto = setInterval(() => { if (cur >= total()) { clearInterval(auto); auto = null; autoBtn.textContent = 'Auto-play'; say('Reached the last page'); } else go(cur + 1); }, +sec.value * 1000);
  }, ACC);
  head.append(sec, qSel);
  const dlBtn = mk('⬇ Download PDF', downloadPdf);
  const xb = mk('✕', () => close()); xb.style.marginLeft = 'auto';
  num.onkeydown = e => { e.stopPropagation(); if (e.key === 'Enter') go(+num.value || 1); };

  const diag = $('span', 'color:#fbbf24');
  const pagesIn = $('input', FLD + ';width:56px'); pagesIn.type = 'number'; pagesIn.title = 'Total pages (override)'; pagesIn.placeholder = 'pages';
  const applyB = $('button', BTN, 'Apply');
  applyB.onclick = () => { manualN = +pagesIn.value || 0; show(cur); paint(); };
  pagesIn.onkeydown = e => { e.stopPropagation(); if (e.key === 'Enter') applyB.onclick(); };
  info.append(diag, pagesIn, applyB);

  const paint = () => {
    const N = total(), got = Object.keys(cache).length, done = N && (got >= N || pdfDoc);
    diag.textContent = `flip API: ${api ? 'found' : 'NOT found'} · pages: ${N} · captured: ${got} · sharp source: ${pdfDoc ? 'FOUND (HD)' : 'not found (low quality)'} · app bridge: ${typeof window[BRIDGE.obj]?.[BRIDGE.method] === 'function' ? 'found' : 'not found'}`;
    dlBtn.style.background = done ? 'linear-gradient(135deg,#22c55e,#16a34a)' : 'rgba(255,255,255,.08)';
    dlBtn.style.border = done ? 'none' : '1px solid rgba(255,255,255,.18)';
    dots.textContent = '';
    for (let i = 1; i <= N; i++) {
      const c = cache[i], bg = c ? (c.ink ? '#4ade80' : '#fbbf24') : failed.has(i) ? '#f87171' : '#4b5563';
      const b = $('span', `cursor:pointer;min-width:26px;text-align:center;padding:3px 6px;border-radius:6px;font:600 11px monospace;color:#000;background:${bg};${i === cur ? 'outline:2px solid #fff' : ''}`, i);
      b.onclick = () => go(i); dots.append(b);
    }
  };

  function show(n) {
    const N = total();
    if (!N) return say('No flipbook found on this page. Type the page count in the box and press Apply.');
    cur = Math.min(Math.max(1, n), N); num.value = cur; of.textContent = '/ ' + N; paint();
    const it = cache[cur];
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
    say(`Page ${cur} of ${N}` + (it.ink ? '' : '  ·  looks blank (genuinely empty, or press Re-capture)') + '  ·  preview is low-res, the PDF will be sharp');
  }

  // ---------- keys & cleanup ----------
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
    closed = true; clearInterval(timer); clearInterval(auto); d.removeEventListener('keydown', keys, true); overlay.remove();
    if (lastUrl) URL.revokeObjectURL(lastUrl);
    try { if (api && origIdx != null) api.turnToPage(origIdx); } catch {}
    delete window.__pdfdlg;
  }
  window.__pdfdlg = close;

  // ---------- start ----------
  api = findApi();
  pdfDoc = findPdf();
  try { origIdx = api?.getCurrentPageIndex?.() ?? null; } catch {}
  const vis = canvases().map(keyOf).filter(Boolean);
  show(vis.length ? Math.min(...vis) : 1);
  tick();
  sweep();
})();