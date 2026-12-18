# External VPS Reverse Proxy (Bypasses `CF Worker access not allowed` & `?ref=cfwr`)

Cloudflare Workers automatically attach the `cf-worker` header and originate from Cloudflare Worker egress IPs, which causes protected websites to return `CF Worker access not allowed` or redirect to `?ref=cfwr`.

Running this standalone server on any external VPS (Ubuntu, Debian, Docker, Railway, Render, Fly.io) places outbound traffic outside Cloudflare completely.

## Quick Start (Ubuntu / Debian VPS)

```bash
cd vps-proxy
PORT=8787 PUBLIC_BASE_URL=https://proxy.your-domain.com node server.mjs
```

### Run persistently with PM2
```bash
npm install -g pm2
PORT=8787 PUBLIC_BASE_URL=https://proxy.your-domain.com pm2 start server.mjs --name almahala-proxy
pm2 save
```

## Connecting to the App & Worker

1. **Direct in Android M3U Browser (Zero Cloudflare hops):**
   - Long-press the **Shield** icon inside the URL bar in M3U Room Browser.
   - Enter `https://proxy.your-domain.com` and save.
2. **Global via Cloudflare Worker (All users automatically):**
   - Set `EXTERNAL_PROXY_URL = "https://proxy.your-domain.com"` in `worker/wrangler.toml` (or via `POST /api/web-proxy/config` with Admin token).
