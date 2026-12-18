/**
 * Standalone External Reverse Proxy Server (Node.js >= 18, zero external npm dependencies)
 * Deploy on any non-Cloudflare VPS (Ubuntu/Debian/Render/Fly/Railway) to completely eliminate
 * "CF Worker access not allowed" and "?ref=cfwr" blocks.
 *
 * Features:
 * - Zero Cloudflare IPs or `cf-worker` headers
 * - Strips `ref=cfwr` query params & proxy-leaking headers (`cf-*`, `x-forwarded-*`, `via`)
 * - Spoofs modern Android Chrome headers + sets `Origin` & `Referer` to target site's own origin
 * - Built-in per-session + per-host Cookie Jar
 * - Strips `X-Frame-Options` & `Content-Security-Policy` frame restrictions + sets `Access-Control-Allow-Origin: *`
 * - Supports HTML / CSS / HLS (.m3u8) URL rewriting (when `raw=1` is NOT set) AND raw streaming (`raw=1`)
 * - Supports HTTP methods (GET/HEAD/POST/PUT/DELETE/OPTIONS) + WebSocket (`Upgrade: websocket`) tunneling
 */

import http from "node:http";
import https from "node:https";
import net from "node:net";
import tls from "node:tls";
import { URL } from "node:url";

const PORT = Number.parseInt(process.env.PORT || "8787", 10) || 8787;
const HOST = process.env.HOST || "0.0.0.0";
const PROXY_TOKEN = String(process.env.PROXY_TOKEN || "").trim();
const PUBLIC_BASE_URL = String(process.env.PUBLIC_BASE_URL || "").trim().replace(/\/+$/, "");

const DEFAULT_UA =
  "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/134.0.0.0 Mobile Safari/537.36";

// In-memory Cookie Jar: sessionKey -> Map<domain, Map<cookieName, { name, value, path, expiresAt }>>
const cookieJar = new Map();

function pruneAndGetCookies(sessionKey, targetUrl) {
  const host = targetUrl.hostname.toLowerCase();
  const path = targetUrl.pathname || "/";
  const sess = cookieJar.get(sessionKey);
  if (!sess) return "";
  const now = Date.now();
  const pairs = [];
  for (const [cookieDomain, nameMap] of sess.entries()) {
    const cleanDom = cookieDomain.replace(/^\./, "");
    const domainMatch = host === cleanDom || host.endsWith("." + cleanDom);
    if (!domainMatch) continue;
    for (const [cName, cObj] of nameMap.entries()) {
      if (cObj.expiresAt && cObj.expiresAt <= now) {
        nameMap.delete(cName);
        continue;
      }
      if (!path.startsWith(cObj.path || "/")) continue;
      pairs.push(`${cObj.name}=${cObj.value}`);
    }
  }
  return pairs.join("; ");
}

function storeSetCookieHeaders(sessionKey, targetUrl, setCookies) {
  if (!Array.isArray(setCookies) || setCookies.length === 0) return;
  let sess = cookieJar.get(sessionKey);
  if (!sess) {
    sess = new Map();
    cookieJar.set(sessionKey, sess);
  }
  if (cookieJar.size > 2000) {
    const oldestKey = cookieJar.keys().next().value;
    if (oldestKey) cookieJar.delete(oldestKey);
  }
  for (const raw of setCookies) {
    const parts = String(raw || "").split(";").map((s) => s.trim()).filter(Boolean);
    if (parts.length === 0) continue;
    const eqIdx = parts[0].indexOf("=");
    if (eqIdx <= 0) continue;
    const name = parts[0].slice(0, eqIdx).trim();
    const value = parts[0].slice(eqIdx + 1).trim();
    let domain = targetUrl.hostname.toLowerCase();
    let cookiePath = "/";
    let expiresAt = 0;
    for (let i = 1; i < parts.length; i++) {
      const p = parts[i];
      const low = p.toLowerCase();
      if (low.startsWith("domain=")) {
        const d = p.slice(7).trim().toLowerCase().replace(/^\./, "");
        if (d) domain = d;
      } else if (low.startsWith("path=")) {
        const cp = p.slice(5).trim();
        if (cp) cookiePath = cp;
      } else if (low.startsWith("max-age=")) {
        const sec = Number.parseInt(p.slice(8).trim(), 10);
        if (!Number.isNaN(sec)) expiresAt = Date.now() + sec * 1000;
      } else if (low.startsWith("expires=")) {
        const ts = Date.parse(p.slice(8).trim());
        if (!Number.isNaN(ts)) expiresAt = ts;
      }
    }
    let domMap = sess.get(domain);
    if (!domMap) {
      domMap = new Map();
      sess.set(domain, domMap);
    }
    domMap.set(name, { name, value, path: cookiePath, expiresAt });
  }
}

function stripCfwrParam(rawUrl) {
  try {
    const u = new URL(rawUrl);
    if (u.searchParams.has("ref") && String(u.searchParams.get("ref") || "").toLowerCase() === "cfwr") {
      u.searchParams.delete("ref");
    }
    return u.toString();
  } catch {
    return rawUrl;
  }
}

function isPrivateOrBlockedHost(hostname) {
  const h = String(hostname || "").toLowerCase().replace(/^\[|\]$/g, "");
  if (!h) return true;
  if (h === "localhost" || h === "0.0.0.0" || h === "::1" || h.endsWith(".local") || h.endsWith(".internal")) {
    return true;
  }
  if (net.isIPv4(h)) {
    const octets = h.split(".").map((n) => Number.parseInt(n, 10));
    const [a, b] = octets;
    if (a === 127 || a === 10 || a === 0) return true;
    if (a === 169 && b === 254) return true;
    if (a === 192 && b === 168) return true;
    if (a === 172 && b >= 16 && b <= 31) return true;
    if (a === 100 && b >= 64 && b <= 127) return true;
  }
  if (net.isIPv6(h)) {
    if (h === "::1" || h === "::" || h.startsWith("fc") || h.startsWith("fd") || h.startsWith("fe80")) {
      return true;
    }
  }
  return false;
}

function buildSpoofedHeaders(targetUrl, clientReq) {
  const h = {};
  h["User-Agent"] = String(clientReq.headers["user-agent"] || DEFAULT_UA);
  h["Accept"] = String(
    clientReq.headers["accept"] ||
      "text/html,application/xhtml+xml,application/xml;q=0.9,image/avif,image/webp,*/*;q=0.8"
  );
  h["Accept-Language"] = String(clientReq.headers["accept-language"] || "ar,en-US;q=0.9,en;q=0.8");
  h["Accept-Encoding"] = "identity";
  h["Origin"] = targetUrl.origin;
  const rawRef = String(clientReq.headers["x-proxy-referer"] || "").trim();
  if (rawRef) {
    try {
      const refUrl = new URL(rawRef);
      h["Referer"] = refUrl.origin === targetUrl.origin ? rawRef : `${targetUrl.origin}/`;
    } catch {
      h["Referer"] = `${targetUrl.origin}/`;
    }
  } else {
    h["Referer"] = `${targetUrl.origin}/`;
  }
  if (clientReq.headers["range"]) {
    h["Range"] = String(clientReq.headers["range"]);
  }
  if (clientReq.headers["content-type"] && clientReq.method !== "GET" && clientReq.method !== "HEAD") {
    h["Content-Type"] = String(clientReq.headers["content-type"]);
  }
  h["Sec-Fetch-Dest"] = "document";
  h["Sec-Fetch-Mode"] = "navigate";
  h["Sec-Fetch-Site"] = "same-origin";
  h["Upgrade-Insecure-Requests"] = "1";

  const sessionKey = String(
    clientReq.headers["x-proxy-session"] ||
      clientReq.socket?.remoteAddress ||
      "default"
  );
  const jarCookie = pruneAndGetCookies(sessionKey, targetUrl);
  const clientCookie = String(clientReq.headers["x-proxy-cookie"] || "").trim();
  const mergedCookie = [jarCookie, clientCookie].filter(Boolean).join("; ");
  if (mergedCookie) {
    h["Cookie"] = mergedCookie;
  }
  return { headers: h, sessionKey };
}

function makeProxyHref(proxyBase, absUrl) {
  return `${proxyBase}/proxy?url=${encodeURIComponent(stripCfwrParam(absUrl))}`;
}

function rewriteCssContent(css, baseUrl, proxyBase) {
  return css.replace(/url\(\s*(['"]?)([^)'"]+)\1\s*\)/gi, (full, q, rawRef) => {
    const clean = String(rawRef || "").trim();
    if (!clean || clean.startsWith("data:") || clean.startsWith("blob:") || clean.startsWith("#")) {
      return full;
    }
    try {
      const abs = new URL(clean, baseUrl).toString();
      return `url(${q}${makeProxyHref(proxyBase, abs)}${q})`;
    } catch {
      return full;
    }
  });
}

function rewriteM3u8Content(m3u8, baseUrl, proxyBase) {
  return m3u8
    .split("\n")
    .map((line) => {
      const trimmed = line.trim();
      if (!trimmed) return line;
      if (trimmed.startsWith("#")) {
        return line.replace(/URI="([^"]+)"/gi, (_m, uriRef) => {
          try {
            const abs = new URL(uriRef, baseUrl).toString();
            return `URI="${makeProxyHref(proxyBase, abs)}"`;
          } catch {
            return _m;
          }
        });
      }
      try {
        const abs = new URL(trimmed, baseUrl).toString();
        return makeProxyHref(proxyBase, abs);
      } catch {
        return line;
      }
    })
    .join("\n");
}

function rewriteHtmlContent(html, baseUrl, proxyBase) {
  let out = html;
  // Rewrite src / href / action / poster attributes cleanly
  out = out.replace(
    /\b(src|href|action|poster|data-src)\s*=\s*(["'])([^"']+)\2/gi,
    (full, attr, quote, val) => {
      const v = String(val || "").trim();
      if (
        !v ||
        v.startsWith("#") ||
        v.startsWith("javascript:") ||
        v.startsWith("mailto:") ||
        v.startsWith("tel:") ||
        v.startsWith("data:") ||
        v.startsWith("blob:")
      ) {
        return full;
      }
      try {
        const abs = new URL(v, baseUrl).toString();
        return `${attr}=${quote}${makeProxyHref(proxyBase, abs)}${quote}`;
      } catch {
        return full;
      }
    }
  );
  // Inject lightweight runtime fetch/XHR hook inside <head> so dynamic client requests stay proxied
  const hookScript = `<script>(function(){try{var PB=${JSON.stringify(
    proxyBase
  )};var BU=${JSON.stringify(baseUrl)};function wp(u){if(!u||typeof u!=='string')return u;if(u.indexOf(PB+'/proxy')===0||u.indexOf('data:')===0||u.indexOf('blob:')===0)return u;try{var a=new URL(u,BU).href;return PB+'/proxy?url='+encodeURIComponent(a);}catch(e){return u;}}var of=window.fetch;if(typeof of==='function'){window.fetch=function(i,init){if(typeof i==='string')i=wp(i);else if(i&&i.url)i=new Request(wp(i.url),i);return of.call(this,i,init);};}var oo=XMLHttpRequest.prototype.open;XMLHttpRequest.prototype.open=function(m,u){if(u)arguments[1]=wp(u);return oo.apply(this,arguments);};}catch(e){}})();</script>`;
  if (/<head[^>]*>/i.test(out)) {
    out = out.replace(/<head[^>]*>/i, (m) => `${m}\n${hookScript}`);
  } else {
    out = `${hookScript}\n${out}`;
  }
  return out;
}

function sendCorsHeaders(headersObj) {
  headersObj["Access-Control-Allow-Origin"] = "*";
  headersObj["Access-Control-Allow-Methods"] = "GET,HEAD,POST,PUT,DELETE,OPTIONS";
  headersObj["Access-Control-Allow-Headers"] =
    "Content-Type, Range, Accept, Accept-Language, X-Proxy-Cookie, X-Proxy-Referer, X-Proxy-Session, X-Proxy-Token";
  headersObj["Access-Control-Expose-Headers"] =
    "Content-Type, Content-Length, Content-Range, Accept-Ranges, X-Proxy-Set-Cookie, X-Proxy-Final-Url, X-Proxy-Cf-Blocked";
}

function verifyTokenIfRequired(req, parsedReqUrl) {
  if (!PROXY_TOKEN) return true;
  const tok = String(
    req.headers["x-proxy-token"] || parsedReqUrl.searchParams.get("token") || ""
  ).trim();
  return tok === PROXY_TOKEN;
}

function requestUpstream(targetUrl, method, headers, bodyBuffer, maxRedirects = 5, manualRedirect = false) {
  return new Promise((resolve, reject) => {
    const client = targetUrl.protocol === "https:" ? https : http;
    const req = client.request(
      targetUrl,
      {
        method,
        headers,
        timeout: 22000
      },
      (res) => {
        const status = res.statusCode || 200;
        const loc = res.headers.location;
        if (!manualRedirect && status >= 300 && status < 400 && loc && maxRedirects > 0) {
          res.resume();
          try {
            const nextUrl = new URL(stripCfwrParam(loc), targetUrl.toString());
            if (isPrivateOrBlockedHost(nextUrl.hostname)) {
              return reject(new Error("Blocked redirect to private host"));
            }
            const nextHeaders = { ...headers, Origin: nextUrl.origin, Referer: targetUrl.toString() };
            return resolve(
              requestUpstream(
                nextUrl,
                status === 303 ? "GET" : method,
                nextHeaders,
                status === 303 ? null : bodyBuffer,
                maxRedirects - 1,
                false
              )
            );
          } catch (err) {
            return reject(err);
          }
        }
        resolve({ res, finalUrl: targetUrl.toString() });
      }
    );
    req.on("timeout", () => {
      req.destroy(new Error("Upstream request timeout"));
    });
    req.on("error", reject);
    if (bodyBuffer && bodyBuffer.length > 0 && method !== "GET" && method !== "HEAD") {
      req.write(bodyBuffer);
    }
    req.end();
  });
}

function readRequestBody(req) {
  return new Promise((resolve, reject) => {
    const chunks = [];
    let size = 0;
    req.on("data", (c) => {
      size += c.length;
      if (size > 16 * 1024 * 1024) {
        reject(new Error("Body too large"));
        req.destroy();
        return;
      }
      chunks.push(c);
    });
    req.on("end", () => resolve(Buffer.concat(chunks)));
    req.on("error", reject);
  });
}

const server = http.createServer(async (req, res) => {
  const reqOriginBase =
    PUBLIC_BASE_URL ||
    `${req.headers["x-forwarded-proto"] || "http"}://${req.headers.host || "localhost:" + PORT}`;
  let parsedUrl;
  try {
    parsedUrl = new URL(req.url || "/", reqOriginBase);
  } catch {
    res.writeHead(400, { "Content-Type": "application/json" });
    return res.end(JSON.stringify({ error: "Invalid request URL" }));
  }

  if (req.method === "OPTIONS") {
    const preflight = {};
    sendCorsHeaders(preflight);
    res.writeHead(204, preflight);
    return res.end();
  }

  if (parsedUrl.pathname === "/health") {
    const hdr = { "Content-Type": "application/json" };
    sendCorsHeaders(hdr);
    res.writeHead(200, hdr);
    return res.end(JSON.stringify({ ok: true, mode: "external-vps-reverse-proxy", ts: Date.now() }));
  }

  if (parsedUrl.pathname !== "/proxy" && parsedUrl.pathname !== "/api/web-proxy") {
    res.writeHead(404, { "Content-Type": "application/json" });
    return res.end(JSON.stringify({ error: "Use /proxy?url=..." }));
  }

  if (!verifyTokenIfRequired(req, parsedUrl)) {
    res.writeHead(401, { "Content-Type": "application/json" });
    return res.end(JSON.stringify({ error: "Unauthorized" }));
  }

  const targetRaw = stripCfwrParam(String(parsedUrl.searchParams.get("url") || "").trim());
  const rawMode = parsedUrl.searchParams.get("raw") === "1";
  const manualRedirect = parsedUrl.searchParams.get("manual_redirect") === "1";

  let targetUrl;
  try {
    targetUrl = new URL(targetRaw);
  } catch {
    res.writeHead(400, { "Content-Type": "application/json" });
    return res.end(JSON.stringify({ error: "Invalid target url" }));
  }

  if (targetUrl.protocol !== "http:" && targetUrl.protocol !== "https:") {
    res.writeHead(400, { "Content-Type": "application/json" });
    return res.end(JSON.stringify({ error: "Unsupported protocol" }));
  }
  if (isPrivateOrBlockedHost(targetUrl.hostname)) {
    res.writeHead(403, { "Content-Type": "application/json" });
    return res.end(JSON.stringify({ error: "Private network access denied" }));
  }

  try {
    const method = (req.method || "GET").toUpperCase();
    const bodyBuf = method !== "GET" && method !== "HEAD" ? await readRequestBody(req) : null;
    const { headers, sessionKey } = buildSpoofedHeaders(targetUrl, req);
    const { res: upRes, finalUrl } = await requestUpstream(
      targetUrl,
      method,
      headers,
      bodyBuf,
      5,
      manualRedirect
    );

    const rawSetCookies = upRes.headers["set-cookie"];
    const setCookiesArr = Array.isArray(rawSetCookies)
      ? rawSetCookies
      : rawSetCookies
      ? [rawSetCookies]
      : [];
    if (setCookiesArr.length > 0) {
      storeSetCookieHeaders(sessionKey, new URL(finalUrl), setCookiesArr);
    }

    const outHeaders = {};
    const passKeys = [
      "content-type",
      "content-length",
      "content-range",
      "accept-ranges",
      "cache-control",
      "last-modified",
      "etag"
    ];
    for (const k of passKeys) {
      if (upRes.headers[k]) outHeaders[k] = String(upRes.headers[k]);
    }
    if (upRes.headers.location) {
      try {
        outHeaders["Location"] = stripCfwrParam(new URL(upRes.headers.location, finalUrl).toString());
      } catch {
        outHeaders["Location"] = stripCfwrParam(String(upRes.headers.location));
      }
    }
    outHeaders["X-Proxy-Final-Url"] = stripCfwrParam(finalUrl);
    if (setCookiesArr.length > 0) {
      outHeaders["X-Proxy-Set-Cookie"] = setCookiesArr;
    }
    sendCorsHeaders(outHeaders);

    const ct = String(upRes.headers["content-type"] || "").toLowerCase();
    const shouldRewrite =
      !rawMode &&
      method === "GET" &&
      (ct.includes("text/html") ||
        ct.includes("text/css") ||
        ct.includes("application/vnd.apple.mpegurl") ||
        ct.includes("application/x-mpegurl") ||
        finalUrl.toLowerCase().includes(".m3u8"));

    if (!shouldRewrite || method === "HEAD") {
      res.writeHead(upRes.statusCode || 200, outHeaders);
      if (method === "HEAD") {
        upRes.resume();
        return res.end();
      }
      return upRes.pipe(res);
    }

    const chunks = [];
    let total = 0;
    for await (const chunk of upRes) {
      total += chunk.length;
      if (total > 10 * 1024 * 1024) {
        // Fallback to raw streaming if oversized
        res.writeHead(upRes.statusCode || 200, outHeaders);
        res.write(Buffer.concat(chunks));
        return upRes.pipe(res);
      }
      chunks.push(chunk);
    }
    const text = Buffer.concat(chunks).toString("utf8");
    let rewritten = text;
    if (ct.includes("text/html")) {
      rewritten = rewriteHtmlContent(text, finalUrl, reqOriginBase);
    } else if (ct.includes("text/css")) {
      rewritten = rewriteCssContent(text, finalUrl, reqOriginBase);
    } else if (
      ct.includes("mpegurl") ||
      finalUrl.toLowerCase().includes(".m3u8")
    ) {
      rewritten = rewriteM3u8Content(text, finalUrl, reqOriginBase);
    }
    const outBuf = Buffer.from(rewritten, "utf8");
    outHeaders["content-length"] = String(outBuf.length);
    res.writeHead(upRes.statusCode || 200, outHeaders);
    res.end(outBuf);
  } catch (err) {
    const hdr = { "Content-Type": "application/json" };
    sendCorsHeaders(hdr);
    res.writeHead(502, hdr);
    res.end(JSON.stringify({ error: err?.message || "Reverse proxy error" }));
  }
});

// WebSocket reverse-proxy tunneling
server.on("upgrade", (req, socket, head) => {
  try {
    const reqUrl = new URL(req.url || "/", `http://${req.headers.host || "localhost"}`);
    if (!verifyTokenIfRequired(req, reqUrl)) {
      socket.write("HTTP/1.1 401 Unauthorized\r\n\r\n");
      return socket.destroy();
    }
    const rawTarget = stripCfwrParam(String(reqUrl.searchParams.get("url") || "").trim());
    const targetUrl = new URL(rawTarget);
    if (
      (targetUrl.protocol !== "ws:" && targetUrl.protocol !== "wss:" && targetUrl.protocol !== "http:" && targetUrl.protocol !== "https:") ||
      isPrivateOrBlockedHost(targetUrl.hostname)
    ) {
      socket.write("HTTP/1.1 403 Forbidden\r\n\r\n");
      return socket.destroy();
    }
    const isSecure = targetUrl.protocol === "wss:" || targetUrl.protocol === "https:";
    const port = Number(targetUrl.port || (isSecure ? 443 : 80));
    const connectOpts = { host: targetUrl.hostname, port, servername: targetUrl.hostname };
    const upstreamSock = isSecure ? tls.connect(connectOpts) : net.connect(connectOpts);

    upstreamSock.on("connect", () => {
      const pathWithQuery = `${targetUrl.pathname || "/"}${targetUrl.search || ""}`;
      const lines = [
        `GET ${pathWithQuery} HTTP/1.1`,
        `Host: ${targetUrl.host}`,
        `Origin: ${isSecure ? "https" : "http"}://${targetUrl.host}`,
        `User-Agent: ${req.headers["user-agent"] || DEFAULT_UA}`,
        `Upgrade: websocket`,
        `Connection: Upgrade`
      ];
      for (const hName of ["sec-websocket-key", "sec-websocket-version", "sec-websocket-protocol", "sec-websocket-extensions"]) {
        if (req.headers[hName]) lines.push(`${hName}: ${req.headers[hName]}`);
      }
      upstreamSock.write(lines.join("\r\n") + "\r\n\r\n");
      if (head && head.length) upstreamSock.write(head);
      socket.pipe(upstreamSock);
      upstreamSock.pipe(socket);
    });
    upstreamSock.on("error", () => socket.destroy());
    socket.on("error", () => upstreamSock.destroy());
  } catch {
    socket.destroy();
  }
});

server.listen(PORT, HOST, () => {
  console.log(`Al-Mahala External Reverse Proxy listening on http://${HOST}:${PORT}`);
});
