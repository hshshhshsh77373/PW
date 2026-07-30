import express from 'express';
import { createRequire } from 'module';
import path from 'path';
import { fileURLToPath } from 'url';

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const app = express();
app.use(express.json({ limit: '50mb' }));
app.use(express.static(path.join(__dirname, 'public')));

const PORT = process.env.PORT || 5000;
const PAT  = process.env.GITHUB_PAT || '';

// ── /api/status ──────────────────────────────────────────────────────────────
app.get('/api/status', (_req, res) => {
  res.json({ patConfigured: !!PAT });
});

// ── /api/favicon ─────────────────────────────────────────────────────────────
// Proxies favicon images server-side so the browser avoids CORS issues
app.get('/api/favicon', async (req, res) => {
  const domain = req.query.domain;
  if (!domain) return res.status(400).json({ error: 'domain required' });

  const sources = [
    `https://logo.clearbit.com/${domain}`,
    `https://t0.gstatic.com/faviconV2?client=SOCIAL&type=FAVICON&fallback_opts=TYPE,SIZE,URL&url=https://${domain}&size=256`,
    `https://icons.duckduckgo.com/ip3/${domain}.ico`,
    `https://${domain}/favicon.ico`,
    `https://www.${domain}/favicon.ico`,
  ];

  for (const src of sources) {
    try {
      const r = await fetch(src, {
        headers: { 'User-Agent': 'Mozilla/5.0' },
        signal: AbortSignal.timeout(5000),
        redirect: 'follow',
      });
      if (!r.ok) continue;
      const ct = r.headers.get('content-type') || 'image/png';
      if (!ct.startsWith('image/') && !ct.includes('icon') && !ct.includes('octet')) continue;
      const buf = await r.arrayBuffer();
      if (buf.byteLength < 100) continue; // skip tiny/empty responses
      res.setHeader('Content-Type', ct.includes('svg') ? 'image/svg+xml' : 'image/png');
      res.setHeader('Cache-Control', 'public,max-age=3600');
      res.setHeader('Access-Control-Allow-Origin', '*');
      return res.send(Buffer.from(buf));
    } catch { /* try next */ }
  }
  res.status(404).json({ error: 'favicon not found' });
});

// ── /api/github ──────────────────────────────────────────────────────────────
// Generic GitHub API proxy — keeps PAT server-side
app.post('/api/github', async (req, res) => {
  const { endpoint, method = 'GET', body = null, pat: clientPat } = req.body;
  const token = PAT || clientPat;
  if (!token) return res.status(401).json({ error: 'No PAT configured' });
  if (!endpoint) return res.status(400).json({ error: 'endpoint required' });

  try {
    const ghRes = await fetch(`https://api.github.com${endpoint}`, {
      method,
      headers: {
        'Authorization': `Bearer ${token}`,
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
  const { owner, repo, jobId, pat: clientPat } = req.query;
  const token = PAT || clientPat;
  if (!token || !owner || !repo || !jobId)
    return res.status(400).json({ error: 'missing params' });

  try {
    const r = await fetch(
      `https://api.github.com/repos/${owner}/${repo}/actions/jobs/${jobId}/logs`,
      {
        headers: {
          'Authorization': `Bearer ${token}`,
          'Accept': 'application/vnd.github+json',
        },
        redirect: 'follow',
        signal: AbortSignal.timeout(20000),
      }
    );
    const text = await r.text();
    res.setHeader('Content-Type', 'text/plain');
    res.send(text);
  } catch (err) {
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
