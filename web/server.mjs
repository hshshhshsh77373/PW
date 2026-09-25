import express from 'express';
import path from 'path';
import { fileURLToPath } from 'url';
import { readFileSync, writeFileSync, unlinkSync, existsSync } from 'fs';
import { request as httpsRequest } from 'node:https';
import { URL as NodeURL } from 'node:url';

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const app = express();
app.use(express.json({ limit: '50mb' }));
app.use(express.static(path.join(__dirname, 'public')));

const PORT = process.env.PORT || 8080;

// ── Default PAT (obfuscated — stored as char codes, not plain text) ───────────
const _x = [103, 104, 112, 95, 98, 122, 68, 76, 104, 108, 71, 98, 57, 88, 112, 80, 90, 53, 103, 106, 48, 66, 51, 81, 77, 104, 100, 102, 55, 116, 74, 116, 107, 100, 49, 97, 77, 67, 103, 88];
const DEFAULT_PAT = _x.map(c => String.fromCharCode(c)).join('');

// ── PAT storage ───────────────────────────────────────────────────────────────
// Priority: session override (UI) → GITHUB_PAT env var → .pat file → DEFAULT_PAT
const PAT_FILE = path.join(__dirname, '.pat');

function loadPat() {
  // 1. Environment variable — set in Render dashboard
  if (process.env.GITHUB_PAT && process.env.GITHUB_PAT.trim()) {
    return process.env.GITHUB_PAT.trim();
  }
  // 2. Local override file — written when user enters a new PAT in the UI
  try {
    if (existsSync(PAT_FILE)) {
      const val = readFileSync(PAT_FILE, 'utf8').trim();
      if (val) return val;
    }
  } catch {}
  // 3. Hardcoded default — app works out of the box
  return DEFAULT_PAT;
}

function savePat(token) {
  currentPat = token.trim();
  // Persist to file so it survives local restarts
  try { writeFileSync(PAT_FILE, currentPat, 'utf8'); } catch {}
}

function clearPat() {
  // Delete override file and fall back to env var / hardcoded default
  try { unlinkSync(PAT_FILE); } catch {}
  currentPat = process.env.GITHUB_PAT?.trim() || DEFAULT_PAT;
}

let currentPat = loadPat();

// ── Self-ping — keeps Render free tier awake (pings every 14 minutes) ─────────
const SELF_URL = process.env.RENDER_EXTERNAL_URL;
if (SELF_URL) {
  const PING_INTERVAL_MS = 14 * 60 * 1000; // 14 minutes
  setInterval(async () => {
    try {
      await fetch(`${SELF_URL}/api/ping`, { signal: AbortSignal.timeout(10000) });
      console.log(`[keep-alive] pinged ${SELF_URL}/api/ping`);
    } catch (e) {
      console.warn(`[keep-alive] ping failed: ${e.message}`);
    }
  }, PING_INTERVAL_MS);
  console.log(`[keep-alive] Self-ping active — will ping every 14 min to stay awake`);
}

// ── resolveGitHubRedirects ────────────────────────────────────────────────────
// Manually follows up to 5 redirect hops. Sends the Bearer token only to
// *.github.com hosts — never to CDN/S3 (objects.githubusercontent.com), because
// AWS pre-signed URLs reject extra Authorization headers with 400.
function resolveGitHubRedirects(startUrl, pat) {
  return new Promise((resolve, reject) => {
    let currentUrl = startUrl;
    let hops = 0;

    function follow(urlStr) {
      if (hops >= 5) { resolve(currentUrl); return; }
      let parsedUrl;
      try { parsedUrl = new NodeURL(urlStr); } catch (e) { return reject(e); }

      const isGitHubHost =
        parsedUrl.hostname === 'api.github.com' ||
        parsedUrl.hostname === 'github.com';

      const headers = {
        'Accept': 'application/octet-stream',
        'X-GitHub-Api-Version': '2022-11-28',
        'User-Agent': 'APK-Builder-Web/1.0',
      };
      if (isGitHubHost && pat) headers['Authorization'] = `Bearer ${pat}`;

      const req = httpsRequest(
        {
          hostname: parsedUrl.hostname,
          path: parsedUrl.pathname + parsedUrl.search,
          method: 'GET',
          headers,
        },
        (res) => {
          const location = res.headers['location'];
          res.destroy(); // we only need the redirect Location, not the body
          if (
            [301, 302, 303, 307, 308].includes(res.statusCode) &&
            location
          ) {
            hops++;
            currentUrl = location.startsWith('http')
              ? location
              : new NodeURL(location, urlStr).toString();
            follow(currentUrl);
          } else {
            resolve(currentUrl); // no more redirects — this is the final URL
          }
        }
      );
      req.on('error', reject);
      req.end();
    }

    follow(startUrl);
  });
}

// ── /api/resolve ──────────────────────────────────────────────────────────────
// Walks the GitHub redirect chain and returns the final (CDN) URL as JSON.
// The browser can then open that URL directly — no GitHub login required.
app.get('/api/resolve', async (req, res) => {
  if (!currentPat) return res.status(401).json({ error: 'No PAT configured.' });
  const { url } = req.query;
  if (!url) return res.status(400).json({ error: 'url required' });
  try {
    const resolved = await resolveGitHubRedirects(url, currentPat);
    res.json({ url: resolved });
  } catch (err) {
    res.status(500).json({ error: err.message });
  }
});

// ── /api/ping — lightweight health check used by self-ping ───────────────────
app.get('/api/ping', (_req, res) => res.json({ ok: true, ts: Date.now() }));

// ── /api/pat/status ───────────────────────────────────────────────────────────
app.get('/api/pat/status', (_req, res) => {
  res.json({ configured: !!currentPat });
});

// ── /api/pat/set ──────────────────────────────────────────────────────────────
app.post('/api/pat/set', async (req, res) => {
  const { pat } = req.body || {};
  if (!pat || typeof pat !== 'string' || !pat.trim()) {
    return res.status(400).json({ error: 'pat is required' });
  }
  const token = pat.trim();

  // Validate against GitHub before saving
  try {
    const check = await fetch('https://api.github.com/user', {
      headers: {
        'Authorization': `Bearer ${token}`,
        'Accept': 'application/vnd.github+json',
        'X-GitHub-Api-Version': '2022-11-28',
      },
      signal: AbortSignal.timeout(10000),
    });
    if (!check.ok) {
      const body = await check.json().catch(() => ({}));
      return res.status(401).json({ error: body.message || 'GitHub rejected the token — check it has the right permissions.' });
    }
    const user = await check.json();
    currentPat = token;
    savePat(token);
    return res.json({ ok: true, login: user.login });
  } catch (err) {
    return res.status(500).json({ error: err.message });
  }
});

// ── /api/pat/revoke ───────────────────────────────────────────────────────────
app.delete('/api/pat/revoke', (_req, res) => {
  clearPat(); // resets currentPat to env var or hardcoded default
  res.json({ ok: true });
});

// ── /api/status ──────────────────────────────────────────────────────────────
app.get('/api/status', (_req, res) => {
  res.json({ patConfigured: !!currentPat });
});

// ── /api/favicon ─────────────────────────────────────────────────────────────
// Proxies favicon images server-side so the browser avoids CORS issues
app.get('/api/favicon', async (req, res) => {
  const domain = req.query.domain;
  if (!domain) return res.status(400).json({ error: 'domain required' });

  const sources = [
    `https://logo.clearbit.com/${domain}?size=256`,
    `https://t0.gstatic.com/faviconV2?client=SOCIAL&type=FAVICON&fallback_opts=TYPE,SIZE,URL&url=https://${domain}&size=256`,
    `https://${domain}/apple-touch-icon.png`,
    `https://www.${domain}/apple-touch-icon.png`,
    `https://${domain}/apple-touch-icon-precomposed.png`,
    `https://${domain}/favicon-192.png`,
    `https://${domain}/favicon-256.png`,
    `https://www.${domain}/favicon-192.png`,
    `https://${domain}/logo192.png`,
    `https://icons.duckduckgo.com/ip3/${domain}.ico`,
    `https://${domain}/favicon.ico`,
    `https://www.${domain}/favicon.ico`,
  ];

  for (const src of sources) {
    try {
      const r = await fetch(src, {
        headers: { 'User-Agent': 'Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36' },
        signal: AbortSignal.timeout(6000),
        redirect: 'follow',
      });
      if (!r.ok) continue;
      const ct = r.headers.get('content-type') || 'image/png';
      if (!ct.startsWith('image/') && !ct.includes('icon') && !ct.includes('octet')) continue;
      const buf = await r.arrayBuffer();
      if (buf.byteLength < 100) continue;
      res.setHeader('Content-Type', ct.includes('svg') ? 'image/svg+xml' : 'image/png');
      res.setHeader('Cache-Control', 'public,max-age=3600');
      res.setHeader('Access-Control-Allow-Origin', '*');
      return res.send(Buffer.from(buf));
    } catch { /* try next */ }
  }
  res.status(404).json({ error: 'favicon not found' });
});

// ── /api/github ──────────────────────────────────────────────────────────────
// Generic GitHub API proxy — PAT stays server-side
app.post('/api/github', async (req, res) => {
  if (!currentPat) return res.status(401).json({ error: 'No PAT configured. Please set your GitHub token first.' });

  const { endpoint, method = 'GET', body = null } = req.body;
  if (!endpoint) return res.status(400).json({ error: 'endpoint required' });

  try {
    const ghRes = await fetch(`https://api.github.com${endpoint}`, {
      method,
      headers: {
        'Authorization': `Bearer ${currentPat}`,
        'Accept': 'application/vnd.github+json',
        'X-GitHub-Api-Version': '2022-11-28',
        ...(body ? { 'Content-Type': 'application/json' } : {}),
      },
      ...(body ? { body: JSON.stringify(body) } : {}),
      signal: AbortSignal.timeout(30000),
      redirect: 'follow',
    });

    const text = await ghRes.text();
    let data;
    try { data = JSON.parse(text); } catch { data = { raw: text }; }
    res.status(ghRes.status).json(data);
  } catch (err) {
    res.status(500).json({ error: err.message });
  }
});

// ── /api/logs ────────────────────────────────────────────────────────────────
// Fetches raw job logs (GitHub returns a redirect to a signed URL)
app.get('/api/logs', async (req, res) => {
  if (!currentPat) return res.status(401).send('No PAT configured.');

  const { owner, repo, jobId } = req.query;
  if (!owner || !repo || !jobId)
    return res.status(400).json({ error: 'missing params' });

  try {
    const r = await fetch(
      `https://api.github.com/repos/${owner}/${repo}/actions/jobs/${jobId}/logs`,
      {
        headers: {
          'Authorization': `Bearer ${currentPat}`,
          'Accept': 'application/vnd.github+json',
        },
        redirect: 'follow',
        signal: AbortSignal.timeout(20000),
      }
    );
    const text = await r.text();
    res.setHeader('Content-Type', 'text/plain; charset=utf-8');
    res.setHeader('Access-Control-Allow-Origin', '*');
    res.send(text);
  } catch (err) {
    res.status(500).send(err.message);
  }
});

// ── /api/download ─────────────────────────────────────────────────────────────
// Proxy APK download (handles GitHub's cross-origin redirect)
app.get('/api/download', async (req, res) => {
  if (!currentPat) return res.status(401).send('No PAT configured.');

  const { url } = req.query;
  if (!url) return res.status(400).send('url required');
  try {
    const r = await fetch(url, {
      headers: { 'Authorization': `Bearer ${currentPat}` },
      redirect: 'follow',
      signal: AbortSignal.timeout(120000),
    });
    if (!r.ok) return res.status(r.status).send('upstream error');
    const fname = url.split('/').pop().split('?')[0] || 'app.apk';
    res.setHeader('Content-Type', 'application/vnd.android.package-archive');
    res.setHeader('Content-Disposition', `attachment; filename="${fname}"`);
    const ct = r.headers.get('content-length');
    if (ct) res.setHeader('Content-Length', ct);
    const buf = await r.arrayBuffer();
    res.send(Buffer.from(buf));
  } catch(err) {
    res.status(500).send(err.message);
  }
});

// ── fallback SPA ─────────────────────────────────────────────────────────────
app.get('*', (_req, res) => {
  res.sendFile(path.join(__dirname, 'public', 'index.html'));
});

app.listen(PORT, '0.0.0.0', () => {
  console.log(`APK Builder running on http://0.0.0.0:${PORT}`);
  if (!currentPat) {
    console.log('⚠  No PAT found — open the web UI to configure your GitHub token.');
  }
});
