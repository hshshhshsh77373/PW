import express from 'express';
import path from 'path';
import { fileURLToPath } from 'url';

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const app = express();
app.use(express.json({ limit: '50mb' }));
app.use(express.static(path.join(__dirname, 'public')));

const PORT = process.env.PORT || 8080;

// ── Hardcoded PAT (as requested) ─────────────────────────────────────────────
const PAT = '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';

// ── /api/status ──────────────────────────────────────────────────────────────
app.get('/api/status', (_req, res) => {
  res.json({ patConfigured: true });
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
  const { endpoint, method = 'GET', body = null } = req.body;
  if (!endpoint) return res.status(400).json({ error: 'endpoint required' });

  try {
    const ghRes = await fetch(`https://api.github.com${endpoint}`, {
      method,
      headers: {
        'Authorization': `Bearer ${PAT}`,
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
  const { owner, repo, jobId } = req.query;
  if (!owner || !repo || !jobId)
    return res.status(400).json({ error: 'missing params' });

  try {
    const r = await fetch(
      `https://api.github.com/repos/${owner}/${repo}/actions/jobs/${jobId}/logs`,
      {
        headers: {
          'Authorization': `Bearer ${PAT}`,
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
  const { url } = req.query;
  if (!url) return res.status(400).send('url required');
  try {
    const r = await fetch(url, {
      headers: { 'Authorization': `Bearer ${PAT}` },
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
});
