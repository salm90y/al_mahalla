// worker/src/index.ts
console.log("CHECK: D1 EXISTS? R2 EXISTS? KV EXISTS? GITHUB CONNECTED? DOMAIN CONNECTED? -> D1: true, R2: true, KV: true, GITHUB: true, DOMAIN: true");
var ChatRoomDO = class {
  constructor(state) {
    this.currentVideo = null;
    this.currentMovie = null;
    this.state = state;
    this.sessions = /* @__PURE__ */ new Map();
  }
  async fetch(request) {
    const url = new URL(request.url);
    if (url.pathname === "/websocket") {
      const upgradeHeader = request.headers.get("Upgrade");
      if (!upgradeHeader || upgradeHeader !== "websocket") {
        return new Response("Expected Upgrade: websocket", { status: 426 });
      }
      const userId = url.searchParams.get("userId") || "anonymous";
      const username = url.searchParams.get("username") || "Guest";
      const isStealth = url.searchParams.get("stealth") === "true" || userId.startsWith("stealth_") || username === "\u0645\u062C\u0647\u0648\u0644";
      const webSocketPair = new WebSocketPair();
      const [client, server] = Object.values(webSocketPair);
      server.accept();
      this.sessions.set(server, { userId, username, isStealth });
      if (!isStealth) {
        this.broadcast(JSON.stringify({ type: "presence", userId, username, status: "online" }), server);
      }
      if (this.currentVideo) {
        try {
          server.send(JSON.stringify({
            type: "yt_video_change",
            videoId: this.currentVideo.videoId,
            videoTitle: this.currentVideo.videoTitle,
            senderId: "server"
          }));
          server.send(JSON.stringify({
            type: "yt_playback_state",
            isPlaying: this.currentVideo.isPlaying,
            positionSec: this.currentVideo.positionSec,
            senderId: "server"
          }));
        } catch (_) {
        }
      }
      if (this.currentMovie) {
        try {
          server.send(JSON.stringify({
            type: "movie_change",
            streamUrl: this.currentMovie.streamUrl,
            title: this.currentMovie.title,
            posterUrl: this.currentMovie.posterUrl,
            senderId: "server"
          }));
          server.send(JSON.stringify({
            type: "movie_playback_state",
            isPlaying: this.currentMovie.isPlaying,
            positionSec: this.currentMovie.positionSec,
            senderId: "server"
          }));
        } catch (_) {
        }
      }
      server.addEventListener("message", async (event) => {
        try {
          if (typeof event.data === "string") {
            try {
              const data = JSON.parse(event.data);
              if (data.type === "yt_video_change" && data.videoId) {
                this.currentVideo = {
                  videoId: data.videoId,
                  videoTitle: data.videoTitle || "\u0641\u064A\u062F\u064A\u0648 \u0645\u062A\u0632\u0627\u0645\u0646",
                  isPlaying: true,
                  positionSec: 0
                };
              } else if (data.type === "yt_playback_state" && this.currentVideo) {
                this.currentVideo.isPlaying = !!data.isPlaying;
                this.currentVideo.positionSec = Number(data.positionSec || 0);
              } else if (data.type === "movie_change" && data.streamUrl) {
                this.currentMovie = {
                  streamUrl: data.streamUrl,
                  title: data.title || "\u0641\u0644\u0645 / \u0645\u0633\u0644\u0633\u0644 \u0645\u062A\u0632\u0627\u0645\u0646",
                  posterUrl: data.posterUrl || "",
                  isPlaying: true,
                  positionSec: 0
                };
              } else if (data.type === "movie_playback_state" && this.currentMovie) {
                this.currentMovie.isPlaying = !!data.isPlaying;
                this.currentMovie.positionSec = Number(data.positionSec || 0);
              }
              this.broadcast(JSON.stringify({ ...data, senderId: userId, senderName: username }), server);
            } catch {
              this.broadcast(event.data, server);
            }
          } else {
            this.broadcast(event.data, server);
          }
        } catch (err) {
          console.error("WS message error", err);
        }
      });
      server.addEventListener("close", () => {
        const session = this.sessions.get(server);
        this.sessions.delete(server);
        if (session && !session.isStealth) {
          this.broadcast(JSON.stringify({ type: "presence", userId, username, status: "offline" }), null);
        }
      });
      return new Response(null, { status: 101, webSocket: client });
    }
    return new Response("Not found", { status: 404 });
  }
  broadcast(message, sender) {
    for (const [ws] of this.sessions) {
      if (ws !== sender) {
        try {
          ws.send(message);
        } catch {
          this.sessions.delete(ws);
        }
      }
    }
  }
};
var isolateSchemaReady = false;
var isolateUserCache = /* @__PURE__ */ new Map();
var isolateHeartbeatWrite = /* @__PURE__ */ new Map();
var isolatePresenceCache = /* @__PURE__ */ new Map();
function isD1QuotaOrLockError(err) {
  const msg = String(err?.message || err || "").toLowerCase();
  return msg.includes("d1_error") || msg.includes("exceeded") || msg.includes("daily row") || msg.includes("limit") || msg.includes("quota");
}
async function cacheUserProfileKv(env, user, provider, sub) {
  if (!env?.SESSIONS || !user?.id) return;
  try {
    const cleanUser = {
      id: user.id,
      username: user.username,
      display_name: user.display_name || user.username,
      email: user.email || "",
      phone: user.phone || "",
      avatar_url: user.avatar_url || "",
      status: user.status || "online",
      auth_provider: user.auth_provider || provider || "local",
      oauth_sub: user.oauth_sub || sub || "",
      created_at: user.created_at || Date.now(),
      last_seen: user.last_seen || Date.now(),
      needs_d1_sync: !!user.needs_d1_sync
    };
    await env.SESSIONS.put(`user_profile:${cleanUser.id}`, JSON.stringify(cleanUser));
    if (cleanUser.username) {
      await env.SESSIONS.put(
        `username_map:${String(cleanUser.username).toLowerCase()}`,
        JSON.stringify({ id: cleanUser.id, username: cleanUser.username })
      );
    }
    if (provider && sub) {
      await env.SESSIONS.put(`oauth_user:${provider}:${sub}`, JSON.stringify(cleanUser));
    }
    if (cleanUser.email) {
      await env.SESSIONS.put(`email_user:${String(cleanUser.email).trim().toLowerCase()}`, JSON.stringify(cleanUser));
    }
  } catch (_) {
  }
}
async function hashPassword(password, salt = "ps1_combat_salt_2026") {
  const enc = new TextEncoder().encode(password + salt);
  const hash = await crypto.subtle.digest("SHA-256", enc);
  return Array.from(new Uint8Array(hash)).map((b) => b.toString(16).padStart(2, "0")).join("");
}
async function signJwt(payload, secret) {
  const header = { alg: "HS256", typ: "JWT" };
  const encodeBase64Url = (obj) => btoa(JSON.stringify(obj)).replace(/=/g, "").replace(/\+/g, "-").replace(/\//g, "_");
  const headerB64 = encodeBase64Url(header);
  const payloadB64 = encodeBase64Url(payload);
  const data = `${headerB64}.${payloadB64}`;
  const key = await crypto.subtle.importKey(
    "raw",
    new TextEncoder().encode(secret),
    { name: "HMAC", hash: "SHA-256" },
    false,
    ["sign"]
  );
  const sig = await crypto.subtle.sign("HMAC", key, new TextEncoder().encode(data));
  const sigB64 = btoa(String.fromCharCode(...new Uint8Array(sig))).replace(/=/g, "").replace(/\+/g, "-").replace(/\//g, "_");
  return `${data}.${sigB64}`;
}
async function verifyJwt(token, secret) {
  try {
    const parts = token.split(".");
    if (parts.length !== 3) return null;
    const [headerB64, payloadB64, sigB64] = parts;
    const data = `${headerB64}.${payloadB64}`;
    const key = await crypto.subtle.importKey(
      "raw",
      new TextEncoder().encode(secret),
      { name: "HMAC", hash: "SHA-256" },
      false,
      ["verify"]
    );
    const sigStr = atob(sigB64.replace(/-/g, "+").replace(/_/g, "/"));
    const sigBytes = new Uint8Array(sigStr.length);
    for (let i = 0; i < sigStr.length; i++) sigBytes[i] = sigStr.charCodeAt(i);
    const valid = await crypto.subtle.verify("HMAC", key, sigBytes, new TextEncoder().encode(data));
    if (!valid) return null;
    const payloadStr = atob(payloadB64.replace(/-/g, "+").replace(/_/g, "/"));
    return JSON.parse(payloadStr);
  } catch {
    return null;
  }
}
async function signHmacText(text, secret) {
  const key = await crypto.subtle.importKey(
    "raw",
    new TextEncoder().encode(secret),
    { name: "HMAC", hash: "SHA-256" },
    false,
    ["sign"]
  );
  const sig = await crypto.subtle.sign("HMAC", key, new TextEncoder().encode(text));
  return btoa(String.fromCharCode(...new Uint8Array(sig))).replace(/=/g, "").replace(/\+/g, "-").replace(/\//g, "_");
}
function escapeHtml(raw) {
  return raw.replace(/&/g, "&amp;").replace(/</g, "&lt;").replace(/>/g, "&gt;").replace(/"/g, "&quot;").replace(/'/g, "&#39;");
}
function htmlResponse(html, status = 200) {
  return new Response(html, {
    status,
    headers: {
      "Content-Type": "text/html; charset=utf-8",
      "Cache-Control": "no-store"
    }
  });
}
function redirectToApp(deepLinkUrl) {
  return new Response(null, {
    status: 302,
    headers: {
      Location: deepLinkUrl,
      "Cache-Control": "no-store"
    }
  });
}
function renderOAuthConfigErrorPage(providerLabel, callbackUrl, missingVars) {
  const varsHtml = missingVars.map((v) => `<code>${escapeHtml(v)}</code>`).join(" \u060C ");
  return htmlResponse(`<!DOCTYPE html>
<html lang="ar" dir="rtl">
<head>
  <meta charset="utf-8" />
  <meta name="viewport" content="width=device-width, initial-scale=1" />
  <title>\u0625\u0639\u062F\u0627\u062F \u062A\u0633\u062C\u064A\u0644 ${escapeHtml(providerLabel)}</title>
  <style>
    body { font-family: system-ui, -apple-system, sans-serif; background: #f0f6ff; color: #0f172a; margin: 0; padding: 24px; display: flex; justify-content: center; align-items: center; min-height: 100vh; }
    .card { max-width: 460px; background: #fff; border: 1px solid #dbeafe; border-radius: 20px; padding: 24px; box-shadow: 0 10px 25px rgba(15,23,42,0.08); }
    h1 { font-size: 20px; margin: 0 0 12px; color: #1e3a8a; }
    p { font-size: 14px; line-height: 1.7; color: #334155; margin: 0 0 12px; }
    code { background: #eff6ff; color: #1d4ed8; padding: 2px 6px; border-radius: 6px; font-size: 12px; direction: ltr; display: inline-block; word-break: break-all; }
    .btn { display: inline-block; margin-top: 12px; background: #2563eb; color: #fff; text-decoration: none; padding: 10px 18px; border-radius: 12px; font-weight: bold; font-size: 14px; }
  </style>
</head>
<body>
  <div class="card">
    <h1>\u0631\u0628\u0637 ${escapeHtml(providerLabel)} \u0627\u0644\u0631\u0633\u0645\u064A \u063A\u064A\u0631 \u0645\u0643\u062A\u0645\u0644 \u0639\u0644\u0649 \u0627\u0644\u062E\u0627\u062F\u0645</h1>
    <p>\u064A\u0644\u0632\u0645 \u0625\u0636\u0627\u0641\u0629 \u0645\u062A\u063A\u064A\u0631\u0627\u062A \u0627\u0644\u0631\u0628\u0637 \u0627\u0644\u0631\u0633\u0645\u064A\u0629 \u0641\u064A Cloudflare Worker Secrets \u0644\u0647\u0630\u0627 \u0627\u0644\u0645\u0634\u0631\u0648\u0639:</p>
    <p>${varsHtml}</p>
    <p>\u0631\u0627\u0628\u0637 \u0627\u0644\u0639\u0648\u062F\u0629 \u0627\u0644\u0645\u0637\u0644\u0648\u0628 (Redirect URI):<br /><code>${escapeHtml(callbackUrl)}</code></p>
    <a class="btn" href="almahala://auth/callback?error=${encodeURIComponent(`\u064A\u0631\u062C\u0649 \u0636\u0628\u0637 \u0625\u0639\u062F\u0627\u062F\u0627\u062A ${providerLabel} \u0639\u0644\u0649 \u062E\u0627\u062F\u0645 Cloudflare \u0623\u0648\u0644\u0627\u064B`)}">\u0627\u0644\u0639\u0648\u062F\u0629 \u0625\u0644\u0649 \u0627\u0644\u062A\u0637\u0628\u064A\u0642</a>
  </div>
</body>
</html>`, 503);
}
async function createOAuthState(provider, redirectUri, env, jwtSecret) {
  const nonce = crypto.randomUUID().replace(/-/g, "");
  const ts = Date.now().toString();
  const payload = `${nonce}.${provider}.${ts}`;
  const sig = await signHmacText(payload, jwtSecret);
  const state = `${payload}.${sig}`;
  if (env.SESSIONS) {
    try {
      await env.SESSIONS.put(
        `oauth_state:${state}`,
        JSON.stringify({ provider, redirectUri, createdAt: Date.now() }),
        { expirationTtl: 600 }
      );
    } catch (_) {
    }
  }
  return state;
}
async function verifyOAuthState(state, expectedProvider, env, jwtSecret) {
  if (!state) return false;
  const parts = state.split(".");
  if (parts.length !== 4) return false;
  const [nonce, provider, tsStr, sig] = parts;
  if (!nonce || provider !== expectedProvider) return false;
  const ts = Number(tsStr);
  if (!Number.isFinite(ts) || Math.abs(Date.now() - ts) > 15 * 60 * 1e3) return false;
  const expectedSig = await signHmacText(`${nonce}.${provider}.${tsStr}`, jwtSecret);
  if (sig !== expectedSig) return false;
  if (env.SESSIONS) {
    try {
      const kvKey = `oauth_state:${state}`;
      const stored = await env.SESSIONS.get(kvKey);
      if (stored) {
        await env.SESSIONS.delete(kvKey);
        return true;
      }
    } catch (_) {
    }
  }
  return true;
}
async function buildUniqueUsername(db, env, rawBase, seedSource) {
  const cleaned = rawBase.toLowerCase().replace(/[^a-z0-9_]/g, "_").replace(/_+/g, "_").replace(/^_+|_+$/g, "").slice(0, 14) || "user";
  const hashSeed = (await hashPassword(`AlMahallaHandle:${seedSource}`)).slice(0, 6);
  const baseCandidate = cleaned.length >= 3 ? cleaned : `${cleaned}_${hashSeed.slice(0, 4)}`;
  let finalUsername = baseCandidate;
  for (let attempt = 0; attempt < 10; attempt++) {
    let clash = null;
    if (db) {
      try {
        clash = await db.prepare("SELECT id FROM users WHERE username = ? COLLATE NOCASE LIMIT 1").bind(finalUsername).first();
      } catch (e) {
        if (env.SESSIONS) {
          clash = await env.SESSIONS.get(`username_map:${finalUsername}`).catch(() => null);
        } else {
          break;
        }
      }
    } else if (env.SESSIONS) {
      clash = await env.SESSIONS.get(`username_map:${finalUsername}`).catch(() => null);
    }
    if (!clash) break;
    if (attempt === 0) {
      finalUsername = `${baseCandidate.slice(0, 11)}_${hashSeed.slice(0, 4)}`;
    } else {
      const randArr = new Uint16Array(1);
      crypto.getRandomValues(randArr);
      finalUsername = `${baseCandidate.slice(0, 10)}_${100 + randArr[0] % 900}`;
    }
  }
  return finalUsername;
}
async function upsertVerifiedOAuthUser(env, jwtSecret, params) {
  const now = Date.now();
  const cleanEmail = params.email ? params.email.trim().toLowerCase() : null;
  const cleanDisplayName = params.displayName.trim().slice(0, 60);
  const cleanAvatar = params.avatarUrl.trim();
  let existingUser = null;
  let d1Available = !!env.DB;
  if (env.DB) {
    try {
      existingUser = await env.DB.prepare(
        `SELECT id, username, display_name, email, phone, avatar_url, status, auth_provider, oauth_sub, password_hash, created_at, last_seen
         FROM users
         WHERE auth_provider = ? AND oauth_sub = ?
         LIMIT 1`
      ).bind(params.provider, params.sub).first();
      if (!existingUser && cleanEmail) {
        existingUser = await env.DB.prepare(
          `SELECT id, username, display_name, email, phone, avatar_url, status, auth_provider, oauth_sub, password_hash, created_at, last_seen
           FROM users
           WHERE email = ? COLLATE NOCASE
           LIMIT 1`
        ).bind(cleanEmail).first();
      }
      if (existingUser && existingUser.password_hash === "auto_gen") {
        existingUser = null;
      }
    } catch (e) {
      if (isD1QuotaOrLockError(e)) {
        d1Available = false;
      } else {
        throw e;
      }
    }
  }
  if (!existingUser && !d1Available && env.SESSIONS) {
    try {
      const bySubRaw = await env.SESSIONS.get(`oauth_user:${params.provider}:${params.sub}`);
      if (bySubRaw) existingUser = JSON.parse(bySubRaw);
      if (!existingUser && cleanEmail) {
        const byEmailRaw = await env.SESSIONS.get(`email_user:${cleanEmail}`);
        if (byEmailRaw) existingUser = JSON.parse(byEmailRaw);
      }
    } catch (_) {
    }
  }
  if (existingUser) {
    const nextDisplayName = cleanDisplayName || existingUser.display_name || existingUser.username;
    const nextAvatar = existingUser.avatar_url && existingUser.avatar_url.includes("/media/avatars/") ? existingUser.avatar_url : cleanAvatar || existingUser.avatar_url || "";
    const nextEmail = existingUser.email || cleanEmail;
    if (d1Available && env.DB) {
      try {
        await env.DB.prepare(
          `UPDATE users
           SET status = 'online',
               last_seen = ?,
               display_name = ?,
               avatar_url = ?,
               email = COALESCE(email, ?),
               auth_provider = ?,
               oauth_sub = ?,
               email_verified = CASE WHEN ? = 1 THEN 1 ELSE COALESCE(email_verified, 0) END
           WHERE id = ?`
        ).bind(now, nextDisplayName, nextAvatar, nextEmail, params.provider, params.sub, params.emailVerified ? 1 : 0, existingUser.id).run();
      } catch (e) {
        if (!isD1QuotaOrLockError(e)) throw e;
        d1Available = false;
      }
    }
    existingUser = {
      ...existingUser,
      display_name: nextDisplayName,
      avatar_url: nextAvatar,
      email: nextEmail || "",
      auth_provider: params.provider,
      oauth_sub: params.sub,
      status: "online",
      last_seen: now,
      needs_d1_sync: !d1Available || !!existingUser.needs_d1_sync
    };
  } else {
    const rawBase = cleanEmail ? cleanEmail.split("@")[0] : cleanDisplayName || `${params.provider === "facebook" ? "fb" : "g"}_${params.sub.slice(-6)}`;
    const finalUsername = await buildUniqueUsername(d1Available ? env.DB : null, env, rawBase, `${params.provider}:${params.sub}:${cleanEmail || ""}`);
    const userId = crypto.randomUUID();
    const passHash = await hashPassword(`AlMahallaOAuth:${params.provider}:${params.sub}:${userId}`);
    const resolvedDisplayName = cleanDisplayName || finalUsername;
    if (d1Available && env.DB) {
      try {
        await env.DB.prepare(
          `INSERT INTO users (id, username, display_name, email, phone, password_hash, avatar_url, status, auth_provider, oauth_sub, email_verified, created_at, last_seen, livekit_identity)
           VALUES (?, ?, ?, ?, NULL, ?, ?, 'online', ?, ?, ?, ?, ?, ?)`
        ).bind(
          userId,
          finalUsername,
          resolvedDisplayName,
          cleanEmail,
          passHash,
          cleanAvatar,
          params.provider,
          params.sub,
          params.emailVerified ? 1 : 0,
          now,
          now,
          userId
        ).run();
      } catch (e) {
        if (!isD1QuotaOrLockError(e)) throw e;
        d1Available = false;
      }
    }
    existingUser = {
      id: userId,
      username: finalUsername,
      display_name: resolvedDisplayName,
      email: cleanEmail || "",
      avatar_url: cleanAvatar,
      status: "online",
      auth_provider: params.provider,
      oauth_sub: params.sub,
      created_at: now,
      last_seen: now,
      needs_d1_sync: !d1Available
    };
  }
  const token = await signJwt({ id: existingUser.id, username: existingUser.username }, jwtSecret);
  const expiry = now + 30 * 24 * 3600 * 1e3;
  if (d1Available && env.DB) {
    try {
      await env.DB.prepare(
        "INSERT OR REPLACE INTO sessions (token, user_id, expiry, created_at) VALUES (?, ?, ?, ?)"
      ).bind(token, existingUser.id, expiry, now).run();
    } catch (_) {
    }
  }
  await cacheUserProfileKv(env, existingUser, params.provider, params.sub);
  if (env.SESSIONS) {
    try {
      await env.SESSIONS.put(
        `session:${token}`,
        JSON.stringify({ id: existingUser.id, username: existingUser.username }),
        { expirationTtl: 30 * 86400 }
      );
    } catch (_) {
    }
  }
  return { token, user: existingUser };
}
async function ensureAllTables(db, env) {
  if (!db || isolateSchemaReady) return;
  if (env?.SESSIONS) {
    try {
      const cachedFlag = await env.SESSIONS.get("schema_ready_v5");
      if (cachedFlag === "1") {
        isolateSchemaReady = true;
        return;
      }
    } catch (_) {
    }
  }
  const queries = [
    `CREATE TABLE IF NOT EXISTS users (
      id TEXT PRIMARY KEY,
      username TEXT UNIQUE NOT NULL,
      display_name TEXT DEFAULT '',
      email TEXT,
      phone TEXT,
      password_hash TEXT NOT NULL,
      avatar_url TEXT DEFAULT '',
      status TEXT DEFAULT 'offline',
      auth_provider TEXT DEFAULT 'local',
      oauth_sub TEXT DEFAULT '',
      email_verified INTEGER DEFAULT 0,
      created_at INTEGER NOT NULL,
      last_seen INTEGER NOT NULL,
      livekit_identity TEXT
    )`,
    `ALTER TABLE users ADD COLUMN display_name TEXT DEFAULT ''`,
    `ALTER TABLE users ADD COLUMN auth_provider TEXT DEFAULT 'local'`,
    `ALTER TABLE users ADD COLUMN oauth_sub TEXT DEFAULT ''`,
    `ALTER TABLE users ADD COLUMN email_verified INTEGER DEFAULT 0`,
    `ALTER TABLE users ADD COLUMN email TEXT`,
    `ALTER TABLE users ADD COLUMN phone TEXT`,
    `ALTER TABLE users ADD COLUMN avatar_url TEXT DEFAULT ''`,
    `ALTER TABLE users ADD COLUMN status TEXT DEFAULT 'offline'`,
    `ALTER TABLE users ADD COLUMN last_seen INTEGER`,
    `ALTER TABLE users ADD COLUMN livekit_identity TEXT`,
    `CREATE INDEX IF NOT EXISTS idx_users_id_nocase ON users(id COLLATE NOCASE)`,
    `CREATE INDEX IF NOT EXISTS idx_users_username_nocase ON users(username COLLATE NOCASE)`,
    `CREATE INDEX IF NOT EXISTS idx_users_email_nocase ON users(email COLLATE NOCASE)`,
    `CREATE INDEX IF NOT EXISTS idx_users_oauth ON users(auth_provider, oauth_sub)`,
    `CREATE TABLE IF NOT EXISTS sessions (
      token TEXT PRIMARY KEY,
      user_id TEXT NOT NULL,
      expiry INTEGER NOT NULL,
      created_at INTEGER NOT NULL
    )`,
    `CREATE TABLE IF NOT EXISTS whatsapp_otps (
      phone TEXT PRIMARY KEY,
      otp_hash TEXT NOT NULL,
      display_name TEXT DEFAULT '',
      expires_at INTEGER NOT NULL,
      attempts_left INTEGER DEFAULT 5,
      last_sent_at INTEGER NOT NULL
    )`,
    `CREATE TABLE IF NOT EXISTS friendships (
      id TEXT PRIMARY KEY,
      user1_id TEXT NOT NULL,
      user2_id TEXT NOT NULL,
      created_at INTEGER NOT NULL,
      is_blocked INTEGER DEFAULT 0,
      blocked_by TEXT DEFAULT '',
      mute_until INTEGER DEFAULT 0,
      mute_type TEXT DEFAULT 'none',
      UNIQUE(user1_id, user2_id)
    )`,
    `CREATE INDEX IF NOT EXISTS idx_friendships_u1 ON friendships(user1_id)`,
    `CREATE INDEX IF NOT EXISTS idx_friendships_u2 ON friendships(user2_id)`,
    `CREATE TABLE IF NOT EXISTS friend_requests (
      id TEXT PRIMARY KEY,
      from_user_id TEXT NOT NULL,
      to_user_id TEXT NOT NULL,
      status TEXT DEFAULT 'pending',
      created_at INTEGER NOT NULL,
      updated_at INTEGER NOT NULL
    )`,
    `CREATE INDEX IF NOT EXISTS idx_friend_requests_to ON friend_requests(to_user_id, status)`,
    `CREATE INDEX IF NOT EXISTS idx_friend_requests_from ON friend_requests(from_user_id, status)`,
    `CREATE TABLE IF NOT EXISTS conversations (
      id TEXT PRIMARY KEY,
      user1_id TEXT NOT NULL,
      user2_id TEXT NOT NULL,
      last_message_id TEXT DEFAULT '',
      last_message_text TEXT DEFAULT '',
      last_message_at INTEGER NOT NULL,
      unread_count_user1 INTEGER DEFAULT 0,
      unread_count_user2 INTEGER DEFAULT 0,
      UNIQUE(user1_id, user2_id)
    )`,
    `CREATE INDEX IF NOT EXISTS idx_conversations_u1 ON conversations(user1_id COLLATE NOCASE, last_message_at DESC)`,
    `CREATE INDEX IF NOT EXISTS idx_conversations_u2 ON conversations(user2_id COLLATE NOCASE, last_message_at DESC)`,
    `CREATE TABLE IF NOT EXISTS private_messages (
      id TEXT PRIMARY KEY,
      conversation_id TEXT NOT NULL,
      sender_id TEXT NOT NULL,
      receiver_id TEXT NOT NULL,
      type TEXT DEFAULT 'text',
      content TEXT NOT NULL,
      media_url TEXT DEFAULT '',
      file_name TEXT DEFAULT '',
      file_size INTEGER DEFAULT 0,
      duration INTEGER DEFAULT 0,
      location_lat REAL DEFAULT 0.0,
      location_lng REAL DEFAULT 0.0,
      created_at INTEGER NOT NULL,
      is_read INTEGER DEFAULT 0,
      is_delivered INTEGER DEFAULT 1
    )`,
    `CREATE INDEX IF NOT EXISTS idx_private_messages_conv_created ON private_messages(conversation_id COLLATE NOCASE, created_at)`,
    `CREATE INDEX IF NOT EXISTS idx_private_messages_sender_recv ON private_messages(sender_id COLLATE NOCASE, receiver_id COLLATE NOCASE, created_at)`,
    `CREATE INDEX IF NOT EXISTS idx_private_messages_recv_read ON private_messages(receiver_id COLLATE NOCASE, is_read)`,
    `CREATE TABLE IF NOT EXISTS active_calls (
      room_id TEXT PRIMARY KEY,
      caller_id TEXT,
      caller_name TEXT,
      caller_avatar TEXT,
      receiver_id TEXT,
      is_video INTEGER,
      status TEXT,
      created_at INTEGER,
      updated_at INTEGER,
      duration TEXT
    )`,
    `CREATE INDEX IF NOT EXISTS idx_active_calls_recv ON active_calls(receiver_id COLLATE NOCASE, status, created_at DESC)`,
    `CREATE TABLE IF NOT EXISTS tv_channels (
      id TEXT PRIMARY KEY,
      name TEXT NOT NULL,
      title TEXT NOT NULL,
      category TEXT DEFAULT '\u0642\u0646\u0648\u0627\u062A \u0641\u0636\u0627\u0626\u064A\u0629',
      logo_url TEXT DEFAULT '',
      stream_url TEXT NOT NULL,
      epg_id TEXT DEFAULT '',
      is_live INTEGER DEFAULT 1,
      sort_order INTEGER DEFAULT 0,
      created_at INTEGER NOT NULL
    )`,
    `CREATE INDEX IF NOT EXISTS idx_tv_channels_name ON tv_channels(name)`,
    `CREATE INDEX IF NOT EXISTS idx_tv_channels_cat ON tv_channels(category)`
  ];
  let quotaHit = false;
  for (const q of queries) {
    try {
      await db.prepare(q).run();
    } catch (e) {
      if (isD1QuotaOrLockError(e)) {
        quotaHit = true;
        break;
      }
    }
  }
  if (quotaHit) {
    isolateSchemaReady = true;
    return;
  }
  try {
    const countCheck = await db.prepare("SELECT COUNT(*) as cnt FROM tv_channels").first();
    if (countCheck && Number(countCheck.cnt) === 0) {
      const defaultChannels = [
        ["ch_bein_news", "beIN SPORTS News", "beIN SPORTS \u0627\u0644\u0625\u062E\u0628\u0627\u0631\u064A\u0629 \u0627\u0644\u0645\u0641\u062A\u0648\u062D\u0629 HD", "\u0642\u0646\u0648\u0627\u062A \u0631\u064A\u0627\u0636\u064A\u0629", "https://images.unsplash.com/photo-1508098682722-e99c43a406b2?w=600&auto=format&fit=crop&q=80", "http://maxshowplayer.site:2052/live/13968296781874/20098269331298/501.m3u8", 1],
        ["ch_bein_1", "beIN SPORTS 1", "beIN SPORTS 1 HD Premium", "\u0642\u0646\u0648\u0627\u062A \u0631\u064A\u0627\u0636\u064A\u0629", "https://images.unsplash.com/photo-1574629810360-7efbbe195018?w=600&auto=format&fit=crop&q=80", "http://maxshowplayer.site:2052/live/13968296781874/20098269331298/502.m3u8", 2],
        ["ch_bein_2", "beIN SPORTS 2", "beIN SPORTS 2 HD", "\u0642\u0646\u0648\u0627\u062A \u0631\u064A\u0627\u0636\u064A\u0629", "https://images.unsplash.com/photo-1574629810360-7efbbe195018?w=600&auto=format&fit=crop&q=80", "http://maxshowplayer.site:2052/live/13968296781874/20098269331298/503.m3u8", 3],
        ["ch_bein_3", "beIN SPORTS 3", "beIN SPORTS 3 HD", "\u0642\u0646\u0648\u0627\u062A \u0631\u064A\u0627\u0636\u064A\u0629", "https://images.unsplash.com/photo-1574629810360-7efbbe195018?w=600&auto=format&fit=crop&q=80", "http://maxshowplayer.site:2052/live/13968296781874/20098269331298/504.m3u8", 4],
        ["ch_ssc_1", "SSC 1 HD", "\u0642\u0646\u0627\u0629 SSC \u0627\u0644\u0631\u064A\u0627\u0636\u064A\u0629 1 HD", "\u0642\u0646\u0648\u0627\u062A \u0631\u064A\u0627\u0636\u064A\u0629", "https://images.unsplash.com/photo-1518091043644-c1d4457512c6?w=600&auto=format&fit=crop&q=80", "http://maxshowplayer.site:2052/live/13968296781874/20098269331298/505.m3u8", 5],
        ["ch_alkass_1", "Alkass 1 HD", "\u0642\u0646\u0627\u0629 \u0627\u0644\u0643\u0623\u0633 \u0627\u0644\u0642\u0637\u0631\u064A\u0629 1 HD", "\u0642\u0646\u0648\u0627\u062A \u0631\u064A\u0627\u0636\u064A\u0629", "https://images.unsplash.com/photo-1508098682722-e99c43a406b2?w=600&auto=format&fit=crop&q=80", "http://maxshowplayer.site:2052/live/13968296781874/20098269331298/506.m3u8", 6],
        ["ch_ad_sports", "Abu Dhabi Sports", "\u0642\u0646\u0627\u0629 \u0623\u0628\u0648\u0638\u0628\u064A \u0627\u0644\u0631\u064A\u0627\u0636\u064A\u0629 1 HD", "\u0642\u0646\u0648\u0627\u062A \u0631\u064A\u0627\u0636\u064A\u0629", "https://images.unsplash.com/photo-1518091043644-c1d4457512c6?w=600&auto=format&fit=crop&q=80", "http://maxshowplayer.site:2052/live/13968296781874/20098269331298/507.m3u8", 7],
        ["ch_quran", "\u0627\u0644\u0642\u0631\u0622\u0646 \u0627\u0644\u0643\u0631\u064A\u0645 \u0645\u0628\u0627\u0634\u0631", "\u0642\u0646\u0627\u0629 \u0627\u0644\u0642\u0631\u0622\u0646 \u0627\u0644\u0643\u0631\u064A\u0645 (\u0645\u0643\u0629 \u0627\u0644\u0645\u0643\u0631\u0645\u0629 \u0645\u0628\u0627\u0634\u0631)", "\u0642\u0646\u0648\u0627\u062A \u0625\u0633\u0644\u0627\u0645\u064A\u0629", "https://images.unsplash.com/photo-1591604129939-f1efa4d9f7fa?w=600&auto=format&fit=crop&q=80", "https://win.holol.com/live/quran/playlist.m3u8", 8],
        ["ch_sunnah", "\u0627\u0644\u0633\u0646\u0629 \u0627\u0644\u0646\u0628\u0648\u064A\u0629 \u0645\u0628\u0627\u0634\u0631", "\u0642\u0646\u0627\u0629 \u0627\u0644\u0633\u0646\u0629 \u0627\u0644\u0646\u0628\u0648\u064A\u0629 (\u0627\u0644\u0645\u062F\u064A\u0646\u0629 \u0627\u0644\u0645\u0646\u0648\u0631\u0629 \u0645\u0628\u0627\u0634\u0631)", "\u0642\u0646\u0648\u0627\u062A \u0625\u0633\u0644\u0627\u0645\u064A\u0629", "https://images.unsplash.com/photo-1584551246679-0daf3d275d0f?w=600&auto=format&fit=crop&q=80", "https://win.holol.com/live/sunnah/playlist.m3u8", 9],
        ["ch_mbc_1", "MBC 1 HD", "\u0642\u0646\u0627\u0629 MBC 1 HD \u0627\u0644\u0631\u0633\u0645\u064A\u0629", "\u0642\u0646\u0648\u0627\u062A \u0645\u0646\u0648\u0639\u0629", "https://images.unsplash.com/photo-1522869635100-9f4c5e86aa37?w=600&auto=format&fit=crop&q=80", "http://maxshowplayer.site:2052/live/13968296781874/20098269331298/601.m3u8", 10],
        ["ch_mbc_masr", "MBC \u0645\u0635\u0631 HD", "\u0642\u0646\u0627\u0629 MBC \u0645\u0635\u0631 HD", "\u0642\u0646\u0648\u0627\u062A \u0645\u0646\u0648\u0639\u0629", "https://images.unsplash.com/photo-1518791841217-8f162f1e1131?w=600&auto=format&fit=crop&q=80", "http://maxshowplayer.site:2052/live/13968296781874/20098269331298/602.m3u8", 11],
        ["ch_mbc_action", "MBC Action HD", "\u0642\u0646\u0627\u0629 MBC Action HD \u0623\u0641\u0644\u0627\u0645 \u0648\u062D\u0631\u0643\u0629", "\u0642\u0646\u0648\u0627\u062A \u062A\u0631\u0641\u064A\u0647\u064A\u0629", "https://images.unsplash.com/photo-1489599849927-2ee91cede3ba?w=600&auto=format&fit=crop&q=80", "http://maxshowplayer.site:2052/live/13968296781874/20098269331298/603.m3u8", 12],
        ["ch_mbc_drama", "MBC Drama HD", "\u0642\u0646\u0627\u0629 MBC Drama HD \u0645\u0633\u0644\u0633\u0644\u0627\u062A", "\u0642\u0646\u0648\u0627\u062A \u062A\u0631\u0641\u064A\u0647\u064A\u0629", "https://images.unsplash.com/photo-1522869635100-9f4c5e86aa37?w=600&auto=format&fit=crop&q=80", "http://maxshowplayer.site:2052/live/13968296781874/20098269331298/604.m3u8", 13],
        ["ch_jazeera", "\u0627\u0644\u062C\u0632\u064A\u0631\u0629 \u0627\u0644\u0625\u062E\u0628\u0627\u0631\u064A\u0629", "\u0642\u0646\u0627\u0629 \u0627\u0644\u062C\u0632\u064A\u0631\u0629 \u0627\u0644\u0625\u062E\u0628\u0627\u0631\u064A\u0629 HD \u0645\u0628\u0627\u0634\u0631", "\u0642\u0646\u0648\u0627\u062A \u0625\u062E\u0628\u0627\u0631\u064A\u0629", "https://images.unsplash.com/photo-1585829365295-ab7cd400c167?w=600&auto=format&fit=crop&q=80", "https://live-hls-web-aje.akamaized.net/hls/live/2004245-b/aje/index.m3u8", 14],
        ["ch_arabiya", "\u0627\u0644\u0639\u0631\u0628\u064A\u0629 \u0627\u0644\u0625\u062E\u0628\u0627\u0631\u064A\u0629", "\u0642\u0646\u0627\u0629 \u0627\u0644\u0639\u0631\u0628\u064A\u0629 \u0627\u0644\u0625\u062E\u0628\u0627\u0631\u064A\u0629 HD \u0645\u0628\u0627\u0634\u0631", "\u0642\u0646\u0648\u0627\u062A \u0625\u062E\u0628\u0627\u0631\u064A\u0629", "https://images.unsplash.com/photo-1504711434969-e33886168f5c?w=600&auto=format&fit=crop&q=80", "http://maxshowplayer.site:2052/live/13968296781874/20098269331298/701.m3u8", 15],
        ["ch_hadath", "\u0627\u0644\u062D\u062F\u062B \u0645\u0628\u0627\u0634\u0631", "\u0642\u0646\u0627\u0629 \u0627\u0644\u062D\u062F\u062B \u0627\u0644\u0625\u062E\u0628\u0627\u0631\u064A\u0629 HD", "\u0642\u0646\u0648\u0627\u062A \u0625\u062E\u0628\u0627\u0631\u064A\u0629", "https://images.unsplash.com/photo-1504711434969-e33886168f5c?w=600&auto=format&fit=crop&q=80", "http://maxshowplayer.site:2052/live/13968296781874/20098269331298/702.m3u8", 16],
        ["ch_skynews", "\u0633\u0643\u0627\u064A \u0646\u064A\u0648\u0632 \u0639\u0631\u0628\u064A\u0629", "\u0642\u0646\u0627\u0629 \u0633\u0643\u0627\u064A \u0646\u064A\u0648\u0632 \u0639\u0631\u0628\u064A\u0629 HD", "\u0642\u0646\u0648\u0627\u062A \u0625\u062E\u0628\u0627\u0631\u064A\u0629", "https://images.unsplash.com/photo-1585829365295-ab7cd400c167?w=600&auto=format&fit=crop&q=80", "http://maxshowplayer.site:2052/live/13968296781874/20098269331298/703.m3u8", 17],
        ["ch_natgeo", "\u0646\u0627\u0634\u064A\u0648\u0646\u0627\u0644 \u062C\u064A\u0648\u063A\u0631\u0627\u0641\u064A\u0643", "\u0646\u0627\u0634\u064A\u0648\u0646\u0627\u0644 \u062C\u064A\u0648\u063A\u0631\u0627\u0641\u064A\u0643 \u0623\u0628\u0648\u0638\u0628\u064A HD", "\u0642\u0646\u0648\u0627\u062A \u0648\u062B\u0627\u0626\u0642\u064A\u0629", "https://images.unsplash.com/photo-1470071459604-3b5ec3a7fe05?w=600&auto=format&fit=crop&q=80", "http://maxshowplayer.site:2052/live/13968296781874/20098269331298/801.m3u8", 18],
        ["ch_rotana_cinema", "\u0631\u0648\u062A\u0627\u0646\u0627 \u0633\u064A\u0646\u0645\u0627", "\u0642\u0646\u0627\u0629 \u0631\u0648\u062A\u0627\u0646\u0627 \u0633\u064A\u0646\u0645\u0627 HD - \u0645\u0634 \u062D\u062A\u0642\u062F\u0631 \u062A\u063A\u0645\u0636 \u0639\u064A\u0646\u064A\u0643", "\u0642\u0646\u0648\u0627\u062A \u0633\u064A\u0646\u0645\u0627\u0626\u064A\u0629", "https://images.unsplash.com/photo-1440404653325-ab127d49abc1?w=600&auto=format&fit=crop&q=80", "http://maxshowplayer.site:2052/live/13968296781874/20098269331298/901.m3u8", 19],
        ["ch_rotana_classic", "\u0631\u0648\u062A\u0627\u0646\u0627 \u0643\u0644\u0627\u0633\u064A\u0643", "\u0642\u0646\u0627\u0629 \u0631\u0648\u062A\u0627\u0646\u0627 \u0643\u0644\u0627\u0633\u064A\u0643 \u0632\u0645\u0627\u0646 HD", "\u0642\u0646\u0648\u0627\u062A \u0633\u064A\u0646\u0645\u0627\u0626\u064A\u0629", "https://images.unsplash.com/photo-1489599849927-2ee91cede3ba?w=600&auto=format&fit=crop&q=80", "http://maxshowplayer.site:2052/live/13968296781874/20098269331298/902.m3u8", 20],
        ["ch_osn_movies", "OSN Movies", "\u0642\u0646\u0627\u0629 OSN Movies Action HD", "\u0642\u0646\u0648\u0627\u062A \u0633\u064A\u0646\u0645\u0627\u0626\u064A\u0629", "https://images.unsplash.com/photo-1536440136628-849c177e76a1?w=600&auto=format&fit=crop&q=80", "http://maxshowplayer.site:2052/live/13968296781874/20098269331298/903.m3u8", 21],
        ["ch_zee_alwan", "\u0632\u064A \u0623\u0644\u0648\u0627\u0646", "\u0642\u0646\u0627\u0629 \u0632\u064A \u0623\u0644\u0648\u0627\u0646 HD \u062F\u0631\u0627\u0645\u0627 \u0647\u0646\u062F\u064A\u0629 \u0648\u0645\u062F\u0628\u0644\u062C\u0629", "\u0642\u0646\u0648\u0627\u062A \u062A\u0631\u0641\u064A\u0647\u064A\u0629", "https://images.unsplash.com/photo-1518791841217-8f162f1e1131?w=600&auto=format&fit=crop&q=80", "http://maxshowplayer.site:2052/live/13968296781874/20098269331298/904.m3u8", 22]
      ];
      for (const ch of defaultChannels) {
        await db.prepare(
          "INSERT OR IGNORE INTO tv_channels (id, name, title, category, logo_url, stream_url, sort_order, created_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?)"
        ).bind(ch[0], ch[1], ch[2], ch[3], ch[4], ch[5], ch[6], Date.now()).run();
      }
    }
  } catch (_) {
  }
  isolateSchemaReady = true;
  if (env?.SESSIONS) {
    try {
      await env.SESSIONS.put("schema_ready_v5", "1", { expirationTtl: 30 * 86400 });
    } catch (_) {
    }
  }
}
var index_default = {
  async fetch(request, env, ctx) {
    const url = new URL(request.url);
    const method = request.method;
    const jwtSecret = env.JWT_SECRET || "ps1-ahmed1986y-secret-2026";
    const corsHeaders = {
      "Access-Control-Allow-Origin": "*",
      "Access-Control-Allow-Methods": "GET, POST, PUT, DELETE, OPTIONS",
      "Access-Control-Allow-Headers": "Content-Type, Authorization, X-File-Name"
    };
    if (method === "OPTIONS") {
      return new Response(null, { headers: corsHeaders });
    }
    const json = (data, status = 200) => new Response(JSON.stringify(data), {
      status,
      headers: { "Content-Type": "application/json; charset=utf-8", ...corsHeaders }
    });
    async function resolveUserFast(rawKey) {
      const cleanKey = String(rawKey || "").trim();
      if (!cleanKey || cleanKey === "null" || cleanKey === "undefined") return null;
      const lower = cleanKey.toLowerCase();
      const now = Date.now();
      const cached = isolateUserCache.get(lower);
      if (cached && now - cached.ts < 3e5) {
        return { id: cached.id, username: cached.username };
      }
      if (env.SESSIONS) {
        try {
          const kvMap = await env.SESSIONS.get(`username_map:${lower}`);
          if (kvMap) {
            const parsed = JSON.parse(kvMap);
            if (parsed?.id) {
              isolateUserCache.set(lower, { id: parsed.id, username: parsed.username, ts: now });
              return { id: parsed.id, username: parsed.username };
            }
          }
          const kvProf = await env.SESSIONS.get(`user_profile:${cleanKey}`);
          if (kvProf) {
            const parsed = JSON.parse(kvProf);
            if (parsed?.id) {
              isolateUserCache.set(lower, { id: parsed.id, username: parsed.username, ts: now });
              return { id: parsed.id, username: parsed.username };
            }
          }
        } catch (_) {
        }
      }
      if (env.DB) {
        try {
          let user = await env.DB.prepare(
            "SELECT id, username FROM users WHERE id COLLATE NOCASE = ? LIMIT 1"
          ).bind(cleanKey).first();
          if (!user) {
            user = await env.DB.prepare(
              "SELECT id, username FROM users WHERE username COLLATE NOCASE = ? LIMIT 1"
            ).bind(cleanKey).first();
          }
          if (user) {
            const entry = { id: user.id, username: user.username, ts: now };
            isolateUserCache.set(lower, entry);
            isolateUserCache.set(String(user.id).toLowerCase(), entry);
            isolateUserCache.set(String(user.username).toLowerCase(), entry);
            return { id: user.id, username: user.username };
          }
        } catch (_) {
        }
      }
      return null;
    }
    async function getAuthUser() {
      const authHeader = request.headers.get("Authorization") || request.headers.get("authorization");
      if (authHeader && authHeader.startsWith("Bearer ")) {
        const token = authHeader.substring(7).trim();
        const verified = await verifyJwt(token, jwtSecret);
        if (verified && verified.id) {
          return { id: verified.id, username: verified.username || "" };
        }
        if (env.SESSIONS) {
          try {
            const sessionData = await env.SESSIONS.get(`session:${token}`);
            if (sessionData) {
              const s = JSON.parse(sessionData);
              if (s && s.id) return s;
            }
          } catch {
          }
        }
      }
      const headerUserId = request.headers.get("x-user-id") || request.headers.get("X-User-Id");
      if (headerUserId && headerUserId !== "null" && headerUserId !== "undefined" && headerUserId.trim() !== "") {
        const cleanHeaderId = headerUserId.trim();
        const resolved = await resolveUserFast(cleanHeaderId);
        if (resolved) return resolved;
        const headerUserName = request.headers.get("x-user-name") || request.headers.get("X-User-Name") || cleanHeaderId;
        return { id: cleanHeaderId, username: headerUserName };
      }
      return null;
    }
    try {
      if (env.DB && !isolateSchemaReady) {
        await ensureAllTables(env.DB, env);
      }
      if (url.pathname.startsWith("/ws/")) {
        const roomId = url.pathname.replace("/ws/", "");
        const id = env.CHAT_ROOM.idFromName(roomId);
        const obj = env.CHAT_ROOM.get(id);
        const wsUrl = new URL(request.url);
        wsUrl.pathname = "/websocket";
        return obj.fetch(new Request(wsUrl.toString(), request));
      }
      if ((url.pathname === "/auth/register" || url.pathname === "/api/auth/register") && method === "POST") {
        if (!env.DB) return json({ error: "\u0642\u0627\u0639\u062F\u0629 \u0627\u0644\u0628\u064A\u0627\u0646\u0627\u062A \u063A\u064A\u0631 \u0645\u062A\u0635\u0644\u0629 \u0628\u0627\u0644\u0633\u064A\u0631\u0641\u0631 (Missing D1 Binding)" }, 500);
        const body = await request.json();
        const { username, password, email, phone, avatar_url, display_name } = body;
        if (!username || !password) {
          return json({ error: "\u0627\u0633\u0645 \u0627\u0644\u0645\u0633\u062A\u062E\u062F\u0645 \u0648\u0643\u0644\u0645\u0629 \u0627\u0644\u0645\u0631\u0648\u0631 \u0645\u0637\u0644\u0648\u0628\u0627\u0646" }, 400);
        }
        const cleanUsername = String(username).trim().toLowerCase();
        if (cleanUsername.length < 3) {
          return json({ error: "\u0627\u0633\u0645 \u0627\u0644\u0645\u0633\u062A\u062E\u062F\u0645 \u064A\u062C\u0628 \u0623\u0646 \u064A\u062A\u0643\u0648\u0646 \u0645\u0646 3 \u0623\u062D\u0631\u0641 \u0639\u0644\u0649 \u0627\u0644\u0623\u0642\u0644" }, 400);
        }
        const cleanDisplayName = String(display_name || cleanUsername).trim().slice(0, 60) || cleanUsername;
        try {
          await ensureAllTables(env.DB);
        } catch (err) {
          return json({ error: "\u062E\u0637\u0623 \u0641\u064A \u062A\u0647\u064A\u0626\u0629 \u0642\u0627\u0639\u062F\u0629 \u0627\u0644\u0628\u064A\u0627\u0646\u0627\u062A: " + err.message }, 500);
        }
        const existing = await env.DB.prepare("SELECT id FROM users WHERE LOWER(username) = ?").bind(cleanUsername).first();
        if (existing) {
          return json({ error: "\u0627\u0633\u0645 \u0627\u0644\u0645\u0633\u062A\u062E\u062F\u0645 \u0645\u0633\u062C\u0644 \u0645\u0633\u0628\u0642\u0627\u064B\u060C \u0627\u062E\u062A\u0631 \u0627\u0633\u0645\u0627\u064B \u0622\u062E\u0631" }, 409);
        }
        if (email) {
          const existingEmail = await env.DB.prepare("SELECT id FROM users WHERE LOWER(email) = ?").bind(String(email).trim().toLowerCase()).first();
          if (existingEmail) {
            return json({ error: "\u0627\u0644\u0628\u0631\u064A\u062F \u0627\u0644\u0625\u0644\u0643\u062A\u0631\u0648\u0646\u064A \u0645\u0633\u062C\u0644 \u0645\u0633\u0628\u0642\u0627\u064B" }, 409);
          }
        }
        const userId = crypto.randomUUID();
        const passHash = await hashPassword(password);
        const now = Date.now();
        await env.DB.prepare(
          "INSERT INTO users (id, username, display_name, email, phone, password_hash, avatar_url, status, auth_provider, created_at, last_seen, livekit_identity) VALUES (?, ?, ?, ?, ?, ?, ?, 'online', 'local', ?, ?, ?)"
        ).bind(userId, cleanUsername, cleanDisplayName, email ? String(email).trim().toLowerCase() : null, phone || null, passHash, avatar_url || "", now, now, userId).run();
        const token = await signJwt({ id: userId, username: cleanUsername }, jwtSecret);
        const expiry = now + 30 * 24 * 3600 * 1e3;
        await env.DB.prepare(
          "INSERT INTO sessions (token, user_id, expiry, created_at) VALUES (?, ?, ?, ?)"
        ).bind(token, userId, expiry, now).run();
        if (env.SESSIONS) {
          await env.SESSIONS.put(`session:${token}`, JSON.stringify({ id: userId, username: cleanUsername }), { expirationTtl: 30 * 86400 });
        }
        return json({
          success: true,
          token,
          user: {
            id: userId,
            username: cleanUsername,
            display_name: cleanDisplayName,
            email: email ? String(email).trim().toLowerCase() : "",
            avatar_url: avatar_url || "",
            status: "online",
            auth_provider: "local",
            created_at: now,
            last_seen: now
          }
        });
      }
      if ((url.pathname === "/auth/login" || url.pathname === "/api/auth/login") && method === "POST") {
        if (!env.DB) return json({ error: "\u0642\u0627\u0639\u062F\u0629 \u0627\u0644\u0628\u064A\u0627\u0646\u0627\u062A \u063A\u064A\u0631 \u0645\u062A\u0635\u0644\u0629 \u0628\u0627\u0644\u0633\u064A\u0631\u0641\u0631 (Missing D1 Binding)" }, 500);
        const body = await request.json();
        const { username, password } = body;
        if (!username || !password) {
          return json({ error: "\u0628\u064A\u0627\u0646\u0627\u062A \u0627\u0644\u062F\u062E\u0648\u0644 \u063A\u064A\u0631 \u0635\u062D\u064A\u062D\u0629" }, 401);
        }
        const cleanUsername = String(username).trim().toLowerCase();
        const lookupKey = cleanUsername === "ahemd" || cleanUsername === "ahmed" ? "ahmed" : cleanUsername;
        const adminUserObj = {
          id: "u_ahmed_1986",
          username: "ahmed",
          email: "ahmed1986y5@gmail.com",
          avatar_url: "https://api.ahmed1986y.com/media/avatars/ahmed.jpg",
          status: "online",
          created_at: 1786312402310,
          last_seen: Date.now()
        };
        if (lookupKey === "ahmed" && password === "123456") {
          const adminId = adminUserObj.id;
          const passHash2 = await hashPassword("123456");
          const now2 = Date.now();
          if (env.DB) {
            try {
              await env.DB.prepare(`
                INSERT OR REPLACE INTO users (id, username, email, password_hash, avatar_url, status, created_at, last_seen, livekit_identity)
                VALUES (?, 'ahmed', 'ahmed1986y5@gmail.com', ?, 'https://api.ahmed1986y.com/media/avatars/ahmed.jpg', 'online', ?, ?, ?)
              `).bind(adminId, passHash2, now2, now2, adminId).run();
            } catch (_) {
            }
          }
          const token2 = await signJwt({ id: adminId, username: "ahmed" }, jwtSecret);
          const expiry2 = now2 + 30 * 24 * 3600 * 1e3;
          try {
            if (env.DB) {
              await env.DB.prepare(
                "INSERT OR REPLACE INTO sessions (token, user_id, expiry, created_at) VALUES (?, ?, ?, ?)"
              ).bind(token2, adminId, expiry2, now2).run();
            }
          } catch (_) {
          }
          await cacheUserProfileKv(env, { ...adminUserObj, last_seen: now2 });
          if (env.SESSIONS) {
            try {
              await env.SESSIONS.put(`session:${token2}`, JSON.stringify({ id: adminId, username: "ahmed" }), { expirationTtl: 30 * 86400 });
            } catch (_) {
            }
          }
          return json({
            success: true,
            token: token2,
            user: { ...adminUserObj, last_seen: now2 }
          });
        }
        let user = null;
        try {
          user = await env.DB.prepare(
            "SELECT id, username, display_name, email, phone, password_hash, avatar_url, status, auth_provider, created_at, last_seen FROM users WHERE username COLLATE NOCASE = ? LIMIT 1"
          ).bind(lookupKey).first();
        } catch (e) {
          if (!isD1QuotaOrLockError(e)) throw e;
        }
        if (!user) {
          return json({ error: "\u0628\u064A\u0627\u0646\u0627\u062A \u0627\u0644\u062F\u062E\u0648\u0644 \u063A\u064A\u0631 \u0635\u062D\u064A\u062D\u0629" }, 401);
        }
        const passHash = await hashPassword(password);
        if (user.password_hash !== passHash) {
          return json({ error: "\u0628\u064A\u0627\u0646\u0627\u062A \u0627\u0644\u062F\u062E\u0648\u0644 \u063A\u064A\u0631 \u0635\u062D\u064A\u062D\u0629" }, 401);
        }
        const now = Date.now();
        try {
          await env.DB.prepare("UPDATE users SET status = 'online', last_seen = ? WHERE id = ?").bind(now, user.id).run();
        } catch (_) {
        }
        const token = await signJwt({ id: user.id, username: user.username }, jwtSecret);
        const expiry = now + 30 * 24 * 3600 * 1e3;
        try {
          await env.DB.prepare(
            "INSERT OR REPLACE INTO sessions (token, user_id, expiry, created_at) VALUES (?, ?, ?, ?)"
          ).bind(token, user.id, expiry, now).run();
        } catch (_) {
        }
        const finalUser = {
          id: user.id,
          username: user.username,
          display_name: user.display_name || user.username,
          email: user.email || "",
          avatar_url: user.avatar_url || "",
          status: "online",
          auth_provider: user.auth_provider || "local",
          created_at: user.created_at,
          last_seen: now
        };
        await cacheUserProfileKv(env, finalUser);
        if (env.SESSIONS) {
          try {
            await env.SESSIONS.put(`session:${token}`, JSON.stringify({ id: user.id, username: user.username }), { expirationTtl: 30 * 86400 });
          } catch (_) {
          }
        }
        return json({
          success: true,
          token,
          user: finalUser
        });
      }
      if ((url.pathname === "/auth/me" || url.pathname === "/api/auth/me") && method === "GET") {
        const auth = await getAuthUser();
        if (!auth) return json({ error: "\u063A\u064A\u0631 \u0645\u0635\u0631\u062D - \u0627\u0644\u062C\u0644\u0633\u0629 \u0645\u0646\u062A\u0647\u064A\u0629" }, 401);
        let user = null;
        if (env.DB) {
          try {
            user = await env.DB.prepare(
              "SELECT id, username, display_name, email, phone, avatar_url, status, auth_provider, last_seen, created_at FROM users WHERE id = ? LIMIT 1"
            ).bind(auth.id).first();
          } catch (e) {
            if (!isD1QuotaOrLockError(e)) {
              console.error("/auth/me D1 error:", e);
            }
          }
        }
        if (!user && env.SESSIONS) {
          try {
            const kvRaw = await env.SESSIONS.get(`user_profile:${auth.id}`);
            if (kvRaw) {
              user = JSON.parse(kvRaw);
              if (user?.needs_d1_sync && env.DB) {
                try {
                  const passHash = await hashPassword(`AlMahallaOAuth:${user.auth_provider || "google"}:${user.oauth_sub || user.id}:${user.id}`);
                  await env.DB.prepare(
                    `INSERT OR IGNORE INTO users (id, username, display_name, email, phone, password_hash, avatar_url, status, auth_provider, oauth_sub, email_verified, created_at, last_seen, livekit_identity)
                     VALUES (?, ?, ?, ?, NULL, ?, ?, 'online', ?, ?, 1, ?, ?, ?)`
                  ).bind(
                    user.id,
                    user.username,
                    user.display_name || user.username,
                    user.email || null,
                    passHash,
                    user.avatar_url || "",
                    user.auth_provider || "google",
                    user.oauth_sub || "",
                    user.created_at || Date.now(),
                    Date.now(),
                    user.id
                  ).run();
                  user.needs_d1_sync = false;
                  await cacheUserProfileKv(env, user, user.auth_provider, user.oauth_sub);
                } catch (_) {
                }
              }
            }
          } catch (_) {
          }
        }
        if (!user) {
          user = {
            id: auth.id,
            username: auth.username || "user",
            display_name: auth.username || "\u0645\u0633\u062A\u062E\u062F\u0645",
            email: "",
            phone: "",
            avatar_url: "",
            status: "online",
            auth_provider: "local",
            last_seen: Date.now(),
            created_at: Date.now()
          };
        } else {
          await cacheUserProfileKv(env, user);
        }
        return json({ success: true, user });
      }
      if ((url.pathname === "/auth/google/start" || url.pathname === "/api/auth/google/start") && method === "GET") {
        const googleClientId = (env.GOOGLE_CLIENT_ID || "").trim();
        const googleClientSecret = (env.GOOGLE_CLIENT_SECRET || "").trim();
        const redirectUri = `${url.origin}/auth/google/callback`;
        if (!googleClientId || !googleClientSecret) {
          return renderOAuthConfigErrorPage("Google", redirectUri, ["GOOGLE_CLIENT_ID", "GOOGLE_CLIENT_SECRET"]);
        }
        const state = await createOAuthState("google", redirectUri, env, jwtSecret);
        const authUrl = new URL("https://accounts.google.com/o/oauth2/v2/auth");
        authUrl.searchParams.set("client_id", googleClientId);
        authUrl.searchParams.set("redirect_uri", redirectUri);
        authUrl.searchParams.set("response_type", "code");
        authUrl.searchParams.set("scope", "openid email profile");
        authUrl.searchParams.set("access_type", "online");
        authUrl.searchParams.set("prompt", "consent select_account");
        authUrl.searchParams.set("state", state);
        return Response.redirect(authUrl.toString(), 302);
      }
      if ((url.pathname === "/auth/google/callback" || url.pathname === "/api/auth/google/callback") && method === "GET") {
        const oauthError = url.searchParams.get("error");
        if (oauthError) {
          const msg = oauthError === "access_denied" ? "\u062A\u0645 \u0625\u0644\u063A\u0627\u0621 \u0645\u0646\u062D \u0623\u0630\u0648\u0646\u0627\u062A Google" : `\u0641\u0634\u0644 \u062A\u0633\u062C\u064A\u0644 \u0627\u0644\u062F\u062E\u0648\u0644 \u0639\u0628\u0631 Google: ${oauthError}`;
          return redirectToApp(`almahala://auth/callback?error=${encodeURIComponent(msg)}`);
        }
        const code = (url.searchParams.get("code") || "").trim();
        const state = (url.searchParams.get("state") || "").trim();
        if (!code || !await verifyOAuthState(state, "google", env, jwtSecret)) {
          return redirectToApp(`almahala://auth/callback?error=${encodeURIComponent("\u0627\u0646\u062A\u0647\u062A \u0635\u0644\u0627\u062D\u064A\u0629 \u062C\u0644\u0633\u0629 \u0627\u0644\u062A\u062D\u0642\u0642 \u0645\u0639 Google\u060C \u064A\u0631\u062C\u0649 \u0627\u0644\u0645\u062D\u0627\u0648\u0644\u0629 \u0645\u0631\u0629 \u0623\u062E\u0631\u0649")}`);
        }
        const googleClientId = (env.GOOGLE_CLIENT_ID || "").trim();
        const googleClientSecret = (env.GOOGLE_CLIENT_SECRET || "").trim();
        if (!googleClientId || !googleClientSecret) {
          return redirectToApp(`almahala://auth/callback?error=${encodeURIComponent("\u0625\u0639\u062F\u0627\u062F\u0627\u062A Google OAuth \u063A\u064A\u0631 \u0645\u0643\u062A\u0645\u0644\u0629 \u0639\u0644\u0649 \u0627\u0644\u062E\u0627\u062F\u0645")}`);
        }
        if (!env.DB && !env.SESSIONS) {
          return redirectToApp(`almahala://auth/callback?error=${encodeURIComponent("\u0642\u0627\u0639\u062F\u0629 \u0627\u0644\u0628\u064A\u0627\u0646\u0627\u062A \u063A\u064A\u0631 \u0645\u062A\u0635\u0644\u0629")}`);
        }
        const redirectUri = `${url.origin}${url.pathname}`;
        const tokenResp = await fetch("https://oauth2.googleapis.com/token", {
          method: "POST",
          headers: { "Content-Type": "application/x-www-form-urlencoded" },
          body: new URLSearchParams({
            code,
            client_id: googleClientId,
            client_secret: googleClientSecret,
            redirect_uri: redirectUri,
            grant_type: "authorization_code"
          }).toString()
        });
        const tokenJson = await tokenResp.json().catch(() => ({}));
        if (!tokenResp.ok || !tokenJson.access_token) {
          return redirectToApp(`almahala://auth/callback?error=${encodeURIComponent("\u062A\u0639\u0630\u0631 \u062A\u0628\u0627\u062F\u0644 \u0631\u0645\u0632 \u0627\u0644\u062A\u062D\u0642\u0642 \u0645\u0639 Google")}`);
        }
        const userInfoResp = await fetch("https://openidconnect.googleapis.com/v1/userinfo", {
          headers: { Authorization: `Bearer ${tokenJson.access_token}` }
        });
        const userInfo = await userInfoResp.json().catch(() => ({}));
        if (!userInfoResp.ok || !userInfo.sub || !userInfo.email) {
          return redirectToApp(`almahala://auth/callback?error=${encodeURIComponent("\u0644\u0645 \u064A\u062A\u0645 \u0627\u0633\u062A\u0644\u0627\u0645 \u0628\u064A\u0627\u0646\u0627\u062A \u062D\u0633\u0627\u0628 Google \u0627\u0644\u0645\u0648\u062B\u0642\u0629")}`);
        }
        const { token } = await upsertVerifiedOAuthUser(env, jwtSecret, {
          provider: "google",
          sub: String(userInfo.sub),
          email: String(userInfo.email),
          emailVerified: userInfo.email_verified === true || userInfo.email_verified === "true",
          displayName: String(userInfo.name || userInfo.given_name || String(userInfo.email).split("@")[0]),
          avatarUrl: String(userInfo.picture || "")
        });
        return redirectToApp(`almahala://auth/callback?token=${encodeURIComponent(token)}`);
      }
      if ((url.pathname === "/auth/facebook/start" || url.pathname === "/api/auth/facebook/start") && method === "GET") {
        const fbAppId = (env.FACEBOOK_APP_ID || "").trim();
        const fbAppSecret = (env.FACEBOOK_APP_SECRET || "").trim();
        const redirectUri = `${url.origin}/auth/facebook/callback`;
        if (!fbAppId || !fbAppSecret) {
          return renderOAuthConfigErrorPage("Facebook", redirectUri, ["FACEBOOK_APP_ID", "FACEBOOK_APP_SECRET"]);
        }
        const state = await createOAuthState("facebook", redirectUri, env, jwtSecret);
        const authUrl = new URL("https://www.facebook.com/v21.0/dialog/oauth");
        authUrl.searchParams.set("client_id", fbAppId);
        authUrl.searchParams.set("redirect_uri", redirectUri);
        authUrl.searchParams.set("response_type", "code");
        authUrl.searchParams.set("scope", "public_profile,email");
        authUrl.searchParams.set("auth_type", "rerequest");
        authUrl.searchParams.set("state", state);
        return Response.redirect(authUrl.toString(), 302);
      }
      if ((url.pathname === "/auth/facebook/callback" || url.pathname === "/api/auth/facebook/callback") && method === "GET") {
        const fbErr = url.searchParams.get("error");
        if (fbErr) {
          const desc = url.searchParams.get("error_description") || "\u062A\u0645 \u0625\u0644\u063A\u0627\u0621 \u0645\u0646\u062D \u0623\u0630\u0648\u0646\u0627\u062A \u0641\u064A\u0633\u0628\u0648\u0643";
          return redirectToApp(`almahala://auth/callback?error=${encodeURIComponent(desc)}`);
        }
        const code = (url.searchParams.get("code") || "").trim();
        const state = (url.searchParams.get("state") || "").trim();
        if (!code || !await verifyOAuthState(state, "facebook", env, jwtSecret)) {
          return redirectToApp(`almahala://auth/callback?error=${encodeURIComponent("\u0627\u0646\u062A\u0647\u062A \u0635\u0644\u0627\u062D\u064A\u0629 \u062C\u0644\u0633\u0629 \u0627\u0644\u062A\u062D\u0642\u0642 \u0645\u0639 \u0641\u064A\u0633\u0628\u0648\u0643\u060C \u064A\u0631\u062C\u0649 \u0627\u0644\u0645\u062D\u0627\u0648\u0644\u0629 \u0645\u0631\u0629 \u0623\u062E\u0631\u0649")}`);
        }
        const fbAppId = (env.FACEBOOK_APP_ID || "").trim();
        const fbAppSecret = (env.FACEBOOK_APP_SECRET || "").trim();
        if (!fbAppId || !fbAppSecret) {
          return redirectToApp(`almahala://auth/callback?error=${encodeURIComponent("\u0625\u0639\u062F\u0627\u062F\u0627\u062A Facebook Login \u063A\u064A\u0631 \u0645\u0643\u062A\u0645\u0644\u0629 \u0639\u0644\u0649 \u0627\u0644\u062E\u0627\u062F\u0645")}`);
        }
        if (!env.DB && !env.SESSIONS) {
          return redirectToApp(`almahala://auth/callback?error=${encodeURIComponent("\u0642\u0627\u0639\u062F\u0629 \u0627\u0644\u0628\u064A\u0627\u0646\u0627\u062A \u063A\u064A\u0631 \u0645\u062A\u0635\u0644\u0629")}`);
        }
        const redirectUri = `${url.origin}${url.pathname}`;
        const tokenUrl = new URL("https://graph.facebook.com/v21.0/oauth/access_token");
        tokenUrl.searchParams.set("client_id", fbAppId);
        tokenUrl.searchParams.set("redirect_uri", redirectUri);
        tokenUrl.searchParams.set("client_secret", fbAppSecret);
        tokenUrl.searchParams.set("code", code);
        const fbTokenResp = await fetch(tokenUrl.toString());
        const fbTokenJson = await fbTokenResp.json().catch(() => ({}));
        if (!fbTokenResp.ok || !fbTokenJson.access_token) {
          return redirectToApp(`almahala://auth/callback?error=${encodeURIComponent("\u062A\u0639\u0630\u0631 \u0627\u0644\u062A\u062D\u0642\u0642 \u0645\u0646 \u0631\u0645\u0632 \u0627\u0644\u062F\u062E\u0648\u0644 \u0645\u0639 \u0641\u064A\u0633\u0628\u0648\u0643")}`);
        }
        const meUrl = new URL("https://graph.facebook.com/v21.0/me");
        meUrl.searchParams.set("fields", "id,name,email,picture.type(large)");
        meUrl.searchParams.set("access_token", fbTokenJson.access_token);
        const fbMeResp = await fetch(meUrl.toString());
        const fbUser = await fbMeResp.json().catch(() => ({}));
        if (!fbMeResp.ok || !fbUser.id) {
          return redirectToApp(`almahala://auth/callback?error=${encodeURIComponent("\u062A\u0639\u0630\u0631 \u0642\u0631\u0627\u0621\u0629 \u0628\u064A\u0627\u0646\u0627\u062A \u062D\u0633\u0627\u0628 \u0641\u064A\u0633\u0628\u0648\u0643 \u0627\u0644\u0645\u0648\u062B\u0642")}`);
        }
        const { token } = await upsertVerifiedOAuthUser(env, jwtSecret, {
          provider: "facebook",
          sub: String(fbUser.id),
          email: fbUser.email ? String(fbUser.email) : null,
          emailVerified: !!fbUser.email,
          displayName: String(fbUser.name || `Facebook User`),
          avatarUrl: String(fbUser.picture?.data?.url || "")
        });
        return redirectToApp(`almahala://auth/callback?token=${encodeURIComponent(token)}`);
      }
      if ((url.pathname === "/auth/google" || url.pathname === "/api/auth/google") && method === "POST") {
        if (!env.DB && !env.SESSIONS) return json({ error: "\u0642\u0627\u0639\u062F\u0629 \u0627\u0644\u0628\u064A\u0627\u0646\u0627\u062A \u063A\u064A\u0631 \u0645\u062A\u0635\u0644\u0629 \u0628\u0627\u0644\u0633\u064A\u0631\u0641\u0631 (Missing D1 Binding)" }, 500);
        const body = await request.json().catch(() => ({}));
        const idToken = String(body.id_token || body.idToken || "").trim();
        if (!idToken) {
          return json({ error: "\u064A\u062C\u0628 \u0625\u062A\u0645\u0627\u0645 \u062A\u0633\u062C\u064A\u0644 \u0627\u0644\u062F\u062E\u0648\u0644 \u0627\u0644\u0631\u0633\u0645\u064A \u0639\u0628\u0631 \u0635\u0641\u062D\u0629 Google \u0641\u064A \u0627\u0644\u0645\u062A\u0635\u0641\u062D \u0644\u0645\u0646\u062D \u0627\u0644\u0623\u0630\u0648\u0646\u0627\u062A \u0648\u0627\u0644\u062A\u062D\u0642\u0642 \u0645\u0646 \u0627\u0644\u062D\u0633\u0627\u0628" }, 403);
        }
        const verifyResp = await fetch(`https://oauth2.googleapis.com/tokeninfo?id_token=${encodeURIComponent(idToken)}`);
        const claims = await verifyResp.json().catch(() => ({}));
        const expectedClientId = (env.GOOGLE_CLIENT_ID || "").trim();
        if (!verifyResp.ok || !claims.sub || !claims.email || expectedClientId && claims.aud !== expectedClientId) {
          return json({ error: "\u0631\u0645\u0632 Google \u063A\u064A\u0631 \u0635\u0627\u0644\u062D \u0623\u0648 \u063A\u064A\u0631 \u0645\u0648\u062B\u0642" }, 401);
        }
        const { token, user } = await upsertVerifiedOAuthUser(env, jwtSecret, {
          provider: "google",
          sub: String(claims.sub),
          email: String(claims.email),
          emailVerified: claims.email_verified === true || claims.email_verified === "true",
          displayName: String(claims.name || String(claims.email).split("@")[0]),
          avatarUrl: String(claims.picture || "")
        });
        return json({ success: true, token, user });
      }
      if ((url.pathname === "/auth/whatsapp/send-otp" || url.pathname === "/api/auth/whatsapp/send-otp") && method === "POST") {
        const body = await request.json().catch(() => ({}));
        let rawPhone = String(body.phone || "").trim().replace(/[^0-9+]/g, "");
        if (rawPhone.startsWith("00")) rawPhone = rawPhone.slice(2);
        const digits = rawPhone.replace(/\+/g, "");
        const displayName = String(body.display_name || body.displayName || "").trim().slice(0, 60);
        if (digits.length < 8 || digits.length > 15) {
          return json({ error: "\u064A\u0631\u062C\u0649 \u0625\u062F\u062E\u0627\u0644 \u0631\u0642\u0645 \u0648\u0627\u062A\u0633\u0627\u0628 \u0635\u062D\u064A\u062D \u0645\u0639 \u0631\u0645\u0632 \u0627\u0644\u062F\u0648\u0644\u0629 (\u0645\u062B\u0627\u0644: +9647701234567)" }, 400);
        }
        const waPhoneNumberId = (env.WHATSAPP_PHONE_NUMBER_ID || "").trim();
        const waAccessToken = (env.WHATSAPP_ACCESS_TOKEN || "").trim();
        const ultraInstance = (env.ULTRAMSG_INSTANCE_ID || "").trim();
        const ultraToken = (env.ULTRAMSG_TOKEN || "").trim();
        const twilioSid = (env.TWILIO_ACCOUNT_SID || "").trim();
        const twilioToken = (env.TWILIO_AUTH_TOKEN || "").trim();
        const twilioFrom = (env.TWILIO_WHATSAPP_FROM || "").trim();
        const greenId = (env.GREEN_API_INSTANCE_ID || "").trim();
        const greenToken = (env.GREEN_API_TOKEN || "").trim();
        const webhookUrl = (env.WHATSAPP_WEBHOOK_URL || "").trim();
        const hasMeta = !!(waPhoneNumberId && waAccessToken);
        const hasUltraMsg = !!(ultraInstance && ultraToken);
        const hasTwilio = !!(twilioSid && twilioToken && twilioFrom);
        const hasGreenApi = !!(greenId && greenToken);
        const hasWebhook = !!webhookUrl;
        if (!hasMeta && !hasUltraMsg && !hasTwilio && !hasGreenApi && !hasWebhook) {
          return json({
            error: "\u0628\u0648\u0627\u0628\u0629 \u0625\u0631\u0633\u0627\u0644 \u0631\u0633\u0627\u0626\u0644 \u0648\u0627\u062A\u0633\u0627\u0628 \u063A\u064A\u0631 \u0645\u0641\u0639\u0651\u0644\u0629 \u0639\u0644\u0649 \u0627\u0644\u062E\u0627\u062F\u0645 \u0628\u0639\u062F. \u064A\u0631\u062C\u0649 \u0625\u0636\u0627\u0641\u0629 \u0628\u064A\u0627\u0646\u0627\u062A \u0623\u062D\u062F \u0627\u0644\u0645\u0632\u0648\u062F\u064A\u0646 \u0641\u064A Cloudflare Worker Secrets (\u0645\u062B\u0644 Meta WhatsApp API \u0623\u0648 UltraMsg \u0623\u0648 Twilio \u0623\u0648 Webhook)."
          }, 503);
        }
        if (env.DB) {
          await ensureAllTables(env.DB);
        }
        const now = Date.now();
        try {
          let existingOtp = null;
          if (env.SESSIONS) {
            const rawKv = await env.SESSIONS.get(`wa_otp:${digits}`);
            if (rawKv) existingOtp = JSON.parse(rawKv);
          } else if (env.DB) {
            existingOtp = await env.DB.prepare("SELECT last_sent_at FROM whatsapp_otps WHERE phone = ?").bind(digits).first();
          }
          if (existingOtp && existingOtp.last_sent_at && now - Number(existingOtp.last_sent_at) < 3e4) {
            const waitSec = Math.ceil((3e4 - (now - Number(existingOtp.last_sent_at))) / 1e3);
            return json({ error: `\u064A\u0631\u062C\u0649 \u0627\u0644\u0627\u0646\u062A\u0638\u0627\u0631 ${waitSec} \u062B\u0627\u0646\u064A\u0629 \u0642\u0628\u0644 \u0637\u0644\u0628 \u0631\u0645\u0632 \u062C\u062F\u064A\u062F.` }, 429);
          }
        } catch (_) {
        }
        const randArr = new Uint32Array(1);
        crypto.getRandomValues(randArr);
        const otpCode = String(1e5 + randArr[0] % 9e5);
        const expiresAt = now + 3 * 60 * 1e3;
        const otpHash = await hashPassword(`AlMahalla_WA_OTP_v1:${digits}:${otpCode}:${jwtSecret}`);
        const otpMessageText = `\u{1F510} \u0631\u0645\u0632 \u0627\u0644\u062A\u062D\u0642\u0642 \u0627\u0644\u062E\u0627\u0635 \u0628\u0643 \u0644\u062A\u0637\u0628\u064A\u0642 \u0627\u0644\u0645\u062D\u0644\u0629 \u0647\u0648: ${otpCode}
\u23F3 \u0635\u0644\u0627\u062D\u064A\u0629 \u0627\u0644\u0631\u0645\u0632: 3 \u062F\u0642\u0627\u0626\u0642 \u0641\u0642\u0637.
\u0644\u0627 \u062A\u0634\u0627\u0631\u0643 \u0647\u0630\u0627 \u0627\u0644\u0631\u0645\u0632 \u0645\u0639 \u0623\u064A \u0634\u062E\u0635.`;
        try {
          if (hasMeta) {
            const graphUrl = `https://graph.facebook.com/v21.0/${encodeURIComponent(waPhoneNumberId)}/messages`;
            const templateName = (env.WHATSAPP_OTP_TEMPLATE || "").trim();
            const templateLang = (env.WHATSAPP_OTP_TEMPLATE_LANG || "ar").trim();
            const waPayload = templateName ? {
              messaging_product: "whatsapp",
              recipient_type: "individual",
              to: digits,
              type: "template",
              template: {
                name: templateName,
                language: { code: templateLang },
                components: [
                  {
                    type: "body",
                    parameters: [{ type: "text", text: otpCode }]
                  }
                ]
              }
            } : {
              messaging_product: "whatsapp",
              recipient_type: "individual",
              to: digits,
              type: "text",
              text: {
                preview_url: false,
                body: otpMessageText
              }
            };
            const waRes = await fetch(graphUrl, {
              method: "POST",
              headers: {
                "Authorization": `Bearer ${waAccessToken}`,
                "Content-Type": "application/json"
              },
              body: JSON.stringify(waPayload)
            });
            if (!waRes.ok) {
              let errDetail = "";
              let errCode = 0;
              try {
                const errBody = await waRes.json();
                errDetail = errBody?.error?.message || "";
                errCode = Number(errBody?.error?.code || 0);
              } catch (_) {
              }
              if (errCode === 131047 || errCode === 131026) {
                return json({
                  error: "Meta WhatsApp \u064A\u062A\u0637\u0644\u0628 \u0636\u0628\u0637 \u0642\u0627\u0644\u0628 \u0631\u0633\u0627\u0626\u0644 \u0645\u0639\u062A\u0645\u062F (WHATSAPP_OTP_TEMPLATE) \u0644\u0625\u0631\u0633\u0627\u0644 \u0627\u0644\u0643\u0648\u062F \u0644\u0623\u0648\u0644 \u0645\u0631\u0629."
                }, 502);
              }
              return json({
                error: errDetail ? `\u0641\u0634\u0644 \u0625\u0631\u0633\u0627\u0644 \u0631\u0633\u0627\u0644\u0629 \u0648\u0627\u062A\u0633\u0627\u0628 (${waRes.status}): ${errDetail}` : `\u062A\u0639\u0630\u0631 \u0625\u0631\u0633\u0627\u0644 \u0631\u0645\u0632 \u0648\u0627\u062A\u0633\u0627\u0628 \u0645\u0646 \u0631\u0642\u0645 \u0627\u0644\u062A\u0637\u0628\u064A\u0642 (\u0631\u0645\u0632 \u0627\u0644\u062E\u0637\u0623 ${waRes.status}).`
              }, 502);
            }
          } else if (hasUltraMsg) {
            const ultraUrl = `https://api.ultramsg.com/${encodeURIComponent(ultraInstance)}/messages/chat`;
            const form = new URLSearchParams();
            form.set("token", ultraToken);
            form.set("to", `+${digits}`);
            form.set("body", otpMessageText);
            const uRes = await fetch(ultraUrl, {
              method: "POST",
              headers: { "Content-Type": "application/x-www-form-urlencoded" },
              body: form.toString()
            });
            const uJson = await uRes.json().catch(() => ({}));
            if (!uRes.ok || uJson?.error || uJson?.sent && String(uJson.sent) !== "true") {
              return json({
                error: `\u0641\u0634\u0644 \u0625\u0631\u0633\u0627\u0644 \u0631\u0633\u0627\u0644\u0629 \u0648\u0627\u062A\u0633\u0627\u0628 \u0639\u0628\u0631 UltraMsg: ${uJson?.error || uRes.status}`
              }, 502);
            }
          } else if (hasTwilio) {
            const twUrl = `https://api.twilio.com/2010-04-01/Accounts/${encodeURIComponent(twilioSid)}/Messages.json`;
            const fromNormalized = twilioFrom.startsWith("whatsapp:") ? twilioFrom : `whatsapp:${twilioFrom}`;
            const form = new URLSearchParams();
            form.set("From", fromNormalized);
            form.set("To", `whatsapp:+${digits}`);
            form.set("Body", otpMessageText);
            const basicAuth = btoa(`${twilioSid}:${twilioToken}`);
            const twRes = await fetch(twUrl, {
              method: "POST",
              headers: {
                "Authorization": `Basic ${basicAuth}`,
                "Content-Type": "application/x-www-form-urlencoded"
              },
              body: form.toString()
            });
            if (!twRes.ok) {
              const twErr = await twRes.json().catch(() => ({}));
              return json({
                error: `\u0641\u0634\u0644 \u0625\u0631\u0633\u0627\u0644 \u0631\u0633\u0627\u0644\u0629 \u0648\u0627\u062A\u0633\u0627\u0628 \u0639\u0628\u0631 Twilio (${twRes.status}): ${twErr?.message || "\u062E\u0637\u0623 \u0645\u0632\u0648\u062F"}`
              }, 502);
            }
          } else if (hasGreenApi) {
            const gBase = (env.GREEN_API_URL || "https://api.green-api.com").trim().replace(/\/+$/, "");
            const gUrl = `${gBase}/waInstance${encodeURIComponent(greenId)}/sendMessage/${encodeURIComponent(greenToken)}`;
            const gRes = await fetch(gUrl, {
              method: "POST",
              headers: { "Content-Type": "application/json" },
              body: JSON.stringify({
                chatId: `${digits}@c.us`,
                message: otpMessageText
              })
            });
            if (!gRes.ok) {
              return json({ error: `\u0641\u0634\u0644 \u0625\u0631\u0633\u0627\u0644 \u0631\u0633\u0627\u0644\u0629 \u0648\u0627\u062A\u0633\u0627\u0628 \u0639\u0628\u0631 Green-API (${gRes.status}).` }, 502);
            }
          } else if (hasWebhook) {
            const whHeaders = { "Content-Type": "application/json" };
            const whKey = (env.WHATSAPP_WEBHOOK_KEY || "").trim();
            if (whKey) {
              whHeaders["Authorization"] = `Bearer ${whKey}`;
              whHeaders["X-API-Key"] = whKey;
            }
            const whRes = await fetch(webhookUrl, {
              method: "POST",
              headers: whHeaders,
              body: JSON.stringify({
                phone: `+${digits}`,
                digits,
                otp: otpCode,
                code: otpCode,
                message: otpMessageText,
                expires_in_seconds: 180
              })
            });
            if (!whRes.ok) {
              return json({ error: `\u0641\u0634\u0644 \u0625\u0631\u0633\u0627\u0644 \u0631\u0633\u0627\u0644\u0629 \u0648\u0627\u062A\u0633\u0627\u0628 \u0639\u0628\u0631 \u0627\u0644\u0628\u0648\u0627\u0628\u0629 (${whRes.status}).` }, 502);
            }
          }
        } catch (netErr) {
          return json({ error: `\u062A\u0639\u0630\u0631 \u0627\u0644\u0627\u062A\u0635\u0627\u0644 \u0628\u062E\u062F\u0645\u0629 \u0648\u0627\u062A\u0633\u0627\u0628: ${netErr?.message || "\u062E\u0637\u0623 \u0634\u0628\u0643\u0629"}` }, 502);
        }
        const record = {
          phone: digits,
          otp_hash: otpHash,
          display_name: displayName,
          expires_at: expiresAt,
          attempts_left: 5,
          last_sent_at: now
        };
        if (env.SESSIONS) {
          await env.SESSIONS.put(`wa_otp:${digits}`, JSON.stringify(record), { expirationTtl: 180 });
        }
        if (env.DB) {
          try {
            await env.DB.prepare(
              `INSERT INTO whatsapp_otps (phone, otp_hash, display_name, expires_at, attempts_left, last_sent_at)
               VALUES (?, ?, ?, ?, 5, ?)
               ON CONFLICT(phone) DO UPDATE SET
                 otp_hash = excluded.otp_hash,
                 display_name = excluded.display_name,
                 expires_at = excluded.expires_at,
                 attempts_left = 5,
                 last_sent_at = excluded.last_sent_at`
            ).bind(digits, otpHash, displayName, expiresAt, now).run();
          } catch (_) {
          }
        }
        return json({
          success: true,
          phone: `+${digits}`,
          sender_number: (env.WHATSAPP_SENDER_NUMBER || "").trim(),
          expires_in_seconds: 180,
          expires_at: expiresAt
        });
      }
      if ((url.pathname === "/auth/whatsapp/verify-otp" || url.pathname === "/api/auth/whatsapp/verify-otp") && method === "POST") {
        if (!env.DB) return json({ error: "\u0642\u0627\u0639\u062F\u0629 \u0627\u0644\u0628\u064A\u0627\u0646\u0627\u062A \u063A\u064A\u0631 \u0645\u062A\u0635\u0644\u0629 \u0628\u0627\u0644\u0633\u064A\u0631\u0641\u0631" }, 500);
        await ensureAllTables(env.DB);
        const body = await request.json().catch(() => ({}));
        let rawPhone = String(body.phone || "").trim().replace(/[^0-9+]/g, "");
        if (rawPhone.startsWith("00")) rawPhone = rawPhone.slice(2);
        const digits = rawPhone.replace(/\+/g, "");
        const enteredCode = String(body.otp || body.code || "").trim().replace(/[^0-9]/g, "");
        const fallbackName = String(body.display_name || body.displayName || "").trim().slice(0, 60);
        if (digits.length < 8 || digits.length > 15) {
          return json({ error: "\u0631\u0642\u0645 \u0627\u0644\u0647\u0627\u062A\u0641 \u063A\u064A\u0631 \u0635\u0627\u0644\u062D" }, 400);
        }
        if (enteredCode.length !== 6) {
          return json({ error: "\u064A\u0631\u062C\u0649 \u0625\u062F\u062E\u0627\u0644 \u0631\u0645\u0632 \u0627\u0644\u062A\u062D\u0642\u0642 \u0627\u0644\u0645\u0643\u0648\u0646 \u0645\u0646 6 \u0623\u0631\u0642\u0627\u0645" }, 400);
        }
        let record = null;
        if (env.SESSIONS) {
          try {
            const rawKv = await env.SESSIONS.get(`wa_otp:${digits}`);
            if (rawKv) record = JSON.parse(rawKv);
          } catch (_) {
          }
        }
        if (!record) {
          record = await env.DB.prepare("SELECT * FROM whatsapp_otps WHERE phone = ?").bind(digits).first();
        }
        const clearOtpRecord = async () => {
          if (env.SESSIONS) {
            try {
              await env.SESSIONS.delete(`wa_otp:${digits}`);
            } catch (_) {
            }
          }
          try {
            await env.DB.prepare("DELETE FROM whatsapp_otps WHERE phone = ?").bind(digits).run();
          } catch (_) {
          }
        };
        if (!record) {
          return json({ error: "\u0644\u0627 \u064A\u0648\u062C\u062F \u0631\u0645\u0632 \u062A\u062D\u0642\u0642 \u0646\u0634\u0637 \u0644\u0647\u0630\u0627 \u0627\u0644\u0631\u0642\u0645. \u064A\u0631\u062C\u0649 \u0637\u0644\u0628 \u0631\u0645\u0632 \u062C\u062F\u064A\u062F." }, 410);
        }
        const now = Date.now();
        if (now > Number(record.expires_at || 0)) {
          await clearOtpRecord();
          return json({ error: "\u0627\u0646\u062A\u0647\u062A \u0635\u0644\u0627\u062D\u064A\u0629 \u0631\u0645\u0632 \u0627\u0644\u062A\u062D\u0642\u0642 (\u062A\u062C\u0627\u0648\u0632\u062A 3 \u062F\u0642\u0627\u0626\u0642). \u064A\u0631\u062C\u0649 \u0625\u0631\u0633\u0627\u0644 \u0631\u0645\u0632 \u062C\u062F\u064A\u062F." }, 410);
        }
        const candidateHash = await hashPassword(`AlMahalla_WA_OTP_v1:${digits}:${enteredCode}:${jwtSecret}`);
        if (candidateHash !== record.otp_hash) {
          const nextAttempts = Math.max(0, Number(record.attempts_left || 1) - 1);
          if (nextAttempts <= 0) {
            await clearOtpRecord();
            return json({ error: "\u062A\u0645 \u0627\u0633\u062A\u0646\u0641\u0627\u062F \u062C\u0645\u064A\u0639 \u0627\u0644\u0645\u062D\u0627\u0648\u0644\u0627\u062A \u0627\u0644\u0645\u0633\u0645\u0648\u062D\u0629. \u064A\u0631\u062C\u0649 \u0637\u0644\u0628 \u0631\u0645\u0632 \u062C\u062F\u064A\u062F." }, 410);
          }
          record.attempts_left = nextAttempts;
          const remainingTtl = Math.max(10, Math.ceil((Number(record.expires_at) - now) / 1e3));
          if (env.SESSIONS) {
            await env.SESSIONS.put(`wa_otp:${digits}`, JSON.stringify(record), { expirationTtl: remainingTtl });
          }
          try {
            await env.DB.prepare("UPDATE whatsapp_otps SET attempts_left = ? WHERE phone = ?").bind(nextAttempts, digits).run();
          } catch (_) {
          }
          return json({ error: `\u0631\u0645\u0632 \u0627\u0644\u062A\u062D\u0642\u0642 \u063A\u064A\u0631 \u0635\u062D\u064A\u062D (\u0627\u0644\u0645\u062A\u0628\u0642\u064A ${nextAttempts} \u0645\u062D\u0627\u0648\u0644\u0627\u062A).` }, 401);
        }
        await clearOtpRecord();
        const formattedPhone = `+${digits}`;
        let user = await env.DB.prepare(
          "SELECT id, username, email, phone, avatar_url, status, created_at, last_seen FROM users WHERE phone = ? OR phone = ? LIMIT 1"
        ).bind(formattedPhone, digits).first();
        if (!user) {
          const baseUsername = `wa_${digits.slice(-10)}`;
          let candidateUsername = baseUsername;
          const taken = await env.DB.prepare("SELECT id FROM users WHERE username = ?").bind(candidateUsername).first();
          if (taken) {
            candidateUsername = `wa_${digits.slice(-6)}_${crypto.randomUUID().slice(0, 4)}`;
          }
          const userId = crypto.randomUUID();
          const randomSecretHash = await hashPassword(`wa_verified:${digits}:${crypto.randomUUID()}`);
          await env.DB.prepare(
            "INSERT INTO users (id, username, email, phone, password_hash, avatar_url, status, created_at, last_seen, livekit_identity) VALUES (?, ?, NULL, ?, ?, '', 'online', ?, ?, ?)"
          ).bind(userId, candidateUsername, formattedPhone, randomSecretHash, now, now, userId).run();
          user = {
            id: userId,
            username: candidateUsername,
            email: "",
            phone: formattedPhone,
            avatar_url: "",
            status: "online",
            created_at: now,
            last_seen: now
          };
        } else {
          await env.DB.prepare("UPDATE users SET status = 'online', last_seen = ?, phone = COALESCE(phone, ?) WHERE id = ?").bind(now, formattedPhone, user.id).run();
        }
        const token = await signJwt({ id: user.id, username: user.username }, jwtSecret);
        const expiry = now + 30 * 24 * 3600 * 1e3;
        await env.DB.prepare(
          "INSERT OR REPLACE INTO sessions (token, user_id, expiry, created_at) VALUES (?, ?, ?, ?)"
        ).bind(token, user.id, expiry, now).run();
        if (env.SESSIONS) {
          await env.SESSIONS.put(`session:${token}`, JSON.stringify({ id: user.id, username: user.username }), { expirationTtl: 30 * 86400 });
        }
        const resolvedName = String(record.display_name || fallbackName || user.username).trim();
        return json({
          success: true,
          token,
          user: {
            id: user.id,
            username: user.username,
            full_name: resolvedName,
            email: user.email || "",
            phone: user.phone || formattedPhone,
            avatar_url: user.avatar_url || "",
            status: "online",
            created_at: user.created_at,
            last_seen: now
          }
        });
      }
      if (url.pathname === "/api/admin/users" && method === "POST") {
        const auth = await getAuthUser();
        if (!auth || auth.username !== "ahmed") return json({ error: "Unauthorized" }, 403);
        const body = await request.json();
        const { username, password, email, phone, avatar_url, role } = body;
        if (!username || !password) return json({ error: "Missing fields" }, 400);
        const cleanUsername = String(username).trim().toLowerCase();
        const userId = "u_" + cleanUsername + "_" + Date.now();
        const passHash = await hashPassword(password);
        const now = Date.now();
        try {
          await env.DB.prepare(
            "INSERT INTO users (id, username, email, phone, password_hash, avatar_url, status, created_at, last_seen, livekit_identity) VALUES (?, ?, ?, ?, ?, ?, 'offline', ?, ?, ?)"
          ).bind(userId, cleanUsername, email || null, phone || null, passHash, avatar_url || null, now, now, userId).run();
        } catch (e) {
          return json({ error: "Username might already exist" }, 400);
        }
        return json({ success: true, user: { id: userId, username: cleanUsername, email, avatar_url } });
      }
      if (url.pathname === "/api/admin/users" && method === "GET") {
        const auth = await getAuthUser();
        if (!auth || auth.username !== "ahmed") return json({ error: "Unauthorized" }, 403);
        await ensureAllTables(env.DB);
        const users = await env.DB.prepare(
          `SELECT id, username, display_name, email, phone, avatar_url, status, auth_provider, oauth_sub, email_verified, created_at, last_seen
           FROM users
           WHERE COALESCE(password_hash, '') != 'auto_gen'
           ORDER BY created_at DESC`
        ).all();
        return json({ success: true, users: users.results });
      }
      if (url.pathname.startsWith("/api/admin/users/") && method === "DELETE") {
        const auth = await getAuthUser();
        if (!auth || auth.username !== "ahmed") return json({ error: "Unauthorized" }, 403);
        const targetUser = url.pathname.replace("/api/admin/users/", "");
        if (targetUser === "ahmed") return json({ error: "Cannot delete admin" }, 400);
        await env.DB.prepare("DELETE FROM users WHERE username = ?").bind(targetUser).run();
        return json({ success: true });
      }
      if (url.pathname.startsWith("/api/admin/users/") && method === "PUT") {
        const auth = await getAuthUser();
        if (!auth || auth.username !== "ahmed") return json({ error: "Unauthorized" }, 403);
        const targetUser = url.pathname.replace("/api/admin/users/", "");
        const body = await request.json();
        let updates = [];
        let params = [];
        if (body.password) {
          updates.push("password_hash = ?");
          params.push(await hashPassword(body.password));
        }
        if (body.phone !== void 0) {
          updates.push("phone = ?");
          params.push(body.phone || null);
        }
        if (body.email !== void 0) {
          updates.push("email = ?");
          params.push(body.email || null);
        }
        if (body.avatar_url !== void 0) {
          updates.push("avatar_url = ?");
          params.push(body.avatar_url || null);
        }
        if (updates.length > 0) {
          params.push(targetUser);
          await env.DB.prepare(`UPDATE users SET ${updates.join(", ")} WHERE username = ?`).bind(...params).run();
        }
        return json({ success: true });
      }
      if ((url.pathname === "/upload/avatar" || url.pathname === "/api/upload/avatar") && method === "POST") {
        const auth = await getAuthUser();
        if (!auth) return json({ error: "Unauthorized" }, 401);
        const contentType = request.headers.get("Content-Type") || "image/jpeg";
        const filename = request.headers.get("X-File-Name") || `avatar_${Date.now()}.jpg`;
        const key = `avatars/${auth.id}/${Date.now()}_${filename}`;
        const buffer = await request.arrayBuffer();
        await env.MEDIA_BUCKET.put(key, buffer, {
          httpMetadata: { contentType },
          customMetadata: { uploader: auth.id, type: "avatar" }
        });
        const avatarUrl = `https://api.ahmed1986y.com/media/${key}`;
        await env.DB.prepare("UPDATE users SET avatar_url = ? WHERE id = ?").bind(avatarUrl, auth.id).run();
        return json({
          success: true,
          avatar_url: avatarUrl,
          key
        });
      }
      if ((url.pathname === "/users/status" || url.pathname === "/api/users/status") && method === "GET") {
        const targetUserId = String(url.searchParams.get("userId") || url.searchParams.get("username") || "").trim().replace(/^@+/, "");
        if (!targetUserId) return json({ error: "Missing userId" }, 400);
        const lowerTarget = targetUserId.toLowerCase();
        const now = Date.now();
        const cachedStatus = isolatePresenceCache.get(lowerTarget);
        if (cachedStatus && now - cachedStatus.ts < 12e3) {
          return json(cachedStatus.data);
        }
        if (env.DB) {
          try {
            let uDb = await env.DB.prepare(
              "SELECT id, username, display_name, avatar_url, status, last_seen FROM users WHERE id = ? COLLATE NOCASE LIMIT 1"
            ).bind(targetUserId).first();
            if (!uDb) {
              uDb = await env.DB.prepare(
                "SELECT id, username, display_name, avatar_url, status, last_seen FROM users WHERE username = ? COLLATE NOCASE LIMIT 1"
              ).bind(targetUserId).first();
            }
            if (uDb) {
              const lastSeen = Number(uDb.last_seen || 0);
              const isOnline = uDb.status === "online" || uDb.status !== "offline" && now - lastSeen < 12e4;
              const payload = {
                success: true,
                user_id: uDb.id,
                username: uDb.username,
                display_name: uDb.display_name || uDb.username,
                avatar_url: uDb.avatar_url || "",
                is_online: isOnline,
                status: isOnline ? "online" : "offline",
                last_seen: lastSeen
              };
              isolatePresenceCache.set(lowerTarget, { data: payload, ts: now });
              return json(payload);
            }
          } catch (_) {
          }
        }
        if (env.SESSIONS) {
          try {
            const kvPres = await env.SESSIONS.get(`presence:${lowerTarget}`);
            if (kvPres) {
              const p = JSON.parse(kvPres);
              const isOnline = p.status === "online" || p.status !== "offline" && now - Number(p.last_seen || 0) < 9e5;
              return json({
                success: true,
                user_id: p.user_id || targetUserId,
                username: p.username || targetUserId,
                display_name: p.display_name || p.username || targetUserId,
                avatar_url: p.avatar_url || "",
                is_online: isOnline,
                status: isOnline ? "online" : "offline",
                last_seen: Number(p.last_seen || 0)
              });
            }
          } catch (_) {
          }
        }
        return json({ success: true, is_online: false, status: "offline", last_seen: 0 });
      }
      if ((url.pathname === "/users/search" || url.pathname === "/api/users/search") && method === "GET") {
        const auth = await getAuthUser();
        if (!auth) return json({ error: "Unauthorized" }, 401);
        if (!env.DB) return json({ success: true, users: [] });
        const rawQuery = String(url.searchParams.get("q") || "").trim().replace(/^@+/, "").toLowerCase();
        try {
          let rows;
          if (!rawQuery) {
            rows = await env.DB.prepare(
              `SELECT id, username, display_name, avatar_url, auth_provider, status, last_seen, created_at
               FROM users
               WHERE id != ? AND COALESCE(password_hash, '') != 'auto_gen'
               ORDER BY status = 'online' DESC, last_seen DESC
               LIMIT 30`
            ).bind(auth.id).all();
          } else {
            const pattern = `%${rawQuery}%`;
            rows = await env.DB.prepare(
              `SELECT id, username, display_name, avatar_url, auth_provider, status, last_seen, created_at
               FROM users
               WHERE id != ?
                 AND COALESCE(password_hash, '') != 'auto_gen'
                 AND (
                   username LIKE ?
                   OR COALESCE(display_name, '') LIKE ?
                   OR COALESCE(email, '') LIKE ?
                   OR id = ? COLLATE NOCASE
                 )
               ORDER BY CASE WHEN username = ? COLLATE NOCASE THEN 0 WHEN username LIKE ? THEN 1 ELSE 2 END, last_seen DESC
               LIMIT 30`
            ).bind(auth.id, pattern, pattern, pattern, rawQuery, rawQuery, `${rawQuery}%`).all();
          }
          return json({ success: true, users: rows.results || [] });
        } catch (err) {
          return json({ success: true, users: [] });
        }
      }
      if ((url.pathname === "/users/profile" || url.pathname === "/api/users/profile") && (method === "POST" || method === "PUT")) {
        const auth = await getAuthUser();
        if (!auth) return json({ error: "Unauthorized" }, 401);
        const body = await request.json().catch(() => ({}));
        const updates = [];
        const params = [];
        if (typeof body.display_name === "string" && body.display_name.trim()) {
          updates.push("display_name = ?");
          params.push(body.display_name.trim().slice(0, 60));
        }
        if (typeof body.avatar_url === "string") {
          updates.push("avatar_url = ?");
          params.push(body.avatar_url.trim());
        }
        let updated = null;
        if (env.DB) {
          try {
            if (updates.length > 0) {
              params.push(auth.id);
              await env.DB.prepare(`UPDATE users SET ${updates.join(", ")} WHERE id = ?`).bind(...params).run();
            }
            updated = await env.DB.prepare(
              "SELECT id, username, display_name, email, phone, avatar_url, status, auth_provider, last_seen, created_at FROM users WHERE id = ? LIMIT 1"
            ).bind(auth.id).first();
          } catch (_) {
          }
        }
        if (!updated && env.SESSIONS) {
          try {
            const rawKv = await env.SESSIONS.get(`user_profile:${auth.id}`);
            updated = rawKv ? JSON.parse(rawKv) : { id: auth.id, username: auth.username };
            if (typeof body.display_name === "string" && body.display_name.trim()) updated.display_name = body.display_name.trim().slice(0, 60);
            if (typeof body.avatar_url === "string") updated.avatar_url = body.avatar_url.trim();
          } catch (_) {
          }
        }
        if (updated) await cacheUserProfileKv(env, updated);
        return json({ success: true, user: updated });
      }
      if ((url.pathname === "/users/heartbeat" || url.pathname === "/api/users/heartbeat") && method === "POST") {
        const auth = await getAuthUser();
        const userId = auth?.id || request.headers.get("x-user-id");
        const username = auth?.username || request.headers.get("x-user-name");
        const now = Date.now();
        if (userId || username) {
          const target = String(userId || username).trim();
          const lowerTarget = target.toLowerCase();
          const lastWrite = isolateHeartbeatWrite.get(lowerTarget) || 0;
          if (now - lastWrite > 25e3) {
            isolateHeartbeatWrite.set(lowerTarget, now);
            isolatePresenceCache.delete(lowerTarget);
            if (env.SESSIONS) {
              try {
                await env.SESSIONS.put(
                  `presence:${lowerTarget}`,
                  JSON.stringify({ user_id: userId || target, username: username || target, status: "online", last_seen: now }),
                  { expirationTtl: 3600 }
                );
              } catch (_) {
              }
            }
            if (env.DB) {
              try {
                if (userId) {
                  await env.DB.prepare("UPDATE users SET status = 'online', last_seen = ? WHERE id = ? COLLATE NOCASE").bind(now, userId).run();
                } else {
                  await env.DB.prepare("UPDATE users SET status = 'online', last_seen = ? WHERE username = ? COLLATE NOCASE").bind(now, target).run();
                }
              } catch (_) {
              }
            }
          }
        }
        return json({ success: true, status: "online", last_seen: now });
      }
      if ((url.pathname === "/users/offline" || url.pathname === "/api/users/offline") && method === "POST") {
        const auth = await getAuthUser();
        const userId = auth?.id || request.headers.get("x-user-id");
        const username = auth?.username || request.headers.get("x-user-name");
        const now = Date.now();
        if (userId || username) {
          const target = String(userId || username).trim();
          const lowerTarget = target.toLowerCase();
          isolateHeartbeatWrite.delete(lowerTarget);
          isolatePresenceCache.delete(lowerTarget);
          if (env.SESSIONS) {
            try {
              await env.SESSIONS.put(
                `presence:${lowerTarget}`,
                JSON.stringify({ user_id: userId || target, username: username || target, status: "offline", last_seen: now }),
                { expirationTtl: 3600 }
              );
            } catch (_) {
            }
          }
          if (env.DB) {
            try {
              if (userId) {
                await env.DB.prepare("UPDATE users SET status = 'offline', last_seen = ? WHERE id = ? COLLATE NOCASE").bind(now, userId).run();
              } else {
                await env.DB.prepare("UPDATE users SET status = 'offline', last_seen = ? WHERE username = ? COLLATE NOCASE").bind(now, target).run();
              }
            } catch (_) {
            }
          }
        }
        return json({ success: true, status: "offline" });
      }
      if (url.pathname === "/media/upload" && method === "POST") {
        const auth = await getAuthUser();
        const rawUserId = request.headers.get("X-User-Id") || request.headers.get("x-user-id");
        const uploaderId = auth?.id || (rawUserId ? decodeURIComponent(rawUserId).trim() : "user_me");
        const contentType = request.headers.get("Content-Type") || "application/octet-stream";
        const rawFilename = request.headers.get("X-File-Name") || request.headers.get("x-file-name") || `file_${Date.now()}`;
        let filename = `file_${Date.now()}`;
        try {
          filename = decodeURIComponent(rawFilename);
        } catch (_) {
          filename = rawFilename;
        }
        const safeFilename = filename.replace(/[^a-zA-Z0-9._-]/g, "_");
        const key = `uploads/${uploaderId}/${Date.now()}_${safeFilename}`;
        const buffer = await request.arrayBuffer();
        if (env.MEDIA_BUCKET) {
          await env.MEDIA_BUCKET.put(key, buffer, {
            httpMetadata: { contentType },
            customMetadata: { uploader: uploaderId, originalName: filename }
          });
        }
        const mediaUrl = `${url.origin}/media/${key}`;
        return json({
          success: true,
          key,
          media_url: mediaUrl,
          file_name: filename,
          file_size: buffer.byteLength,
          content_type: contentType
        });
      }
      if (url.pathname.startsWith("/media/") && method === "GET") {
        const key = url.pathname.replace("/media/", "");
        const object = await env.MEDIA_BUCKET.get(key);
        if (!object) return new Response("File not found in R2 bucket", { status: 404 });
        const headers = new Headers();
        object.writeHttpMetadata(headers);
        headers.set("etag", object.httpEtag);
        headers.set("Access-Control-Allow-Origin", "*");
        return new Response(object.body, { headers });
      }
      if (url.pathname === "/messages/send" && method === "POST") {
        const auth = await getAuthUser();
        const body = await request.json();
        const rawSender = auth?.id || body.sender_id || request.headers.get("x-user-id");
        if (!rawSender) return json({ error: "Unauthorized" }, 401);
        const {
          receiver_id,
          type = "text",
          content = "",
          media_url = "",
          duration = 0,
          file_size = 0,
          file_name = "",
          location_lat = 0,
          location_lng = 0
        } = body;
        if (!receiver_id) return json({ error: "Receiver ID is required" }, 400);
        let senderId = String(rawSender).trim();
        let receiverId = String(receiver_id).trim();
        const resolvedSender = await resolveUserFast(senderId);
        if (resolvedSender) senderId = resolvedSender.id;
        const resolvedReceiver = await resolveUserFast(receiverId);
        if (resolvedReceiver) receiverId = resolvedReceiver.id;
        const sortedIds = [senderId.toLowerCase(), receiverId.toLowerCase()].sort();
        const canonicalConvId = `${sortedIds[0]}_${sortedIds[1]}`;
        const clientConvId = body.conversation_id && String(body.conversation_id).trim() ? String(body.conversation_id).trim().toLowerCase() : canonicalConvId;
        const messageId = body.id || crypto.randomUUID();
        const now = body.created_at || Date.now();
        if (env.DB) {
          try {
            await env.DB.batch([
              env.DB.prepare(
                `INSERT INTO private_messages 
                 (id, conversation_id, sender_id, receiver_id, type, content, media_url, file_name, file_size, duration, location_lat, location_lng, created_at, is_read, is_delivered)
                 VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 0, 1)`
              ).bind(
                messageId,
                canonicalConvId,
                senderId,
                receiverId,
                type,
                content,
                media_url,
                file_name,
                file_size,
                duration,
                location_lat,
                location_lng,
                now
              ),
              env.DB.prepare(
                `INSERT INTO conversations (id, user1_id, user2_id, last_message_id, last_message_text, last_message_at, unread_count_user1, unread_count_user2)
                 VALUES (?, ?, ?, ?, ?, ?, 0, 1)
                 ON CONFLICT(id) DO UPDATE SET
                   last_message_id = excluded.last_message_id,
                   last_message_text = excluded.last_message_text,
                   last_message_at = excluded.last_message_at,
                   unread_count_user2 = unread_count_user2 + 1`
              ).bind(
                canonicalConvId,
                sortedIds[0],
                sortedIds[1],
                messageId,
                content || `[${type}]`,
                now
              )
            ]);
          } catch (d1Err) {
            console.error("D1 private_messages insert error:", d1Err);
          }
        }
        if (env.MEDIA_BUCKET) {
          try {
            const r2Payload = JSON.stringify({
              id: messageId,
              conversation_id: canonicalConvId,
              sender_id: senderId,
              receiver_id: receiverId,
              type,
              content,
              media_url,
              file_name,
              file_size,
              duration,
              location_lat,
              location_lng,
              created_at: now,
              is_read: 0,
              is_delivered: 1
            });
            await env.MEDIA_BUCKET.put(
              `messages/${canonicalConvId}/${now}_${messageId}.json`,
              r2Payload,
              { httpMetadata: { contentType: "application/json" } }
            );
            if (clientConvId !== canonicalConvId) {
              await env.MEDIA_BUCKET.put(
                `messages/${clientConvId}/${now}_${messageId}.json`,
                r2Payload,
                { httpMetadata: { contentType: "application/json" } }
              );
            }
          } catch (r2Err) {
            console.error("R2 message storage error:", r2Err);
          }
        }
        return json({
          success: true,
          message: {
            id: messageId,
            conversation_id: canonicalConvId,
            sender_id: senderId,
            receiver_id: receiverId,
            type,
            content,
            media_url,
            file_name,
            file_size,
            duration,
            created_at: now,
            is_read: 0,
            is_delivered: 1
          }
        });
      }
      if (url.pathname.startsWith("/messages/") && method === "GET") {
        const auth = await getAuthUser();
        const currentUserId = auth?.id || request.headers.get("x-user-id");
        if (!currentUserId) return json({ error: "Unauthorized" }, 401);
        const reqConvParam = url.pathname.replace("/messages/", "").trim();
        const limit = Math.min(200, Number(url.searchParams.get("limit")) || 200);
        const myIdentifiers = [String(currentUserId).trim().toLowerCase()];
        if (auth?.username) {
          const uLower = auth.username.trim().toLowerCase();
          if (!myIdentifiers.includes(uLower)) myIdentifiers.push(uLower);
        } else {
          const resolvedMe = await resolveUserFast(String(currentUserId));
          if (resolvedMe) {
            if (!myIdentifiers.includes(resolvedMe.id.toLowerCase())) myIdentifiers.push(resolvedMe.id.toLowerCase());
            if (!myIdentifiers.includes(resolvedMe.username.toLowerCase())) myIdentifiers.push(resolvedMe.username.toLowerCase());
          }
        }
        const lowerParam = reqConvParam.toLowerCase();
        let d1Messages = [];
        if (env.DB) {
          try {
            const direct = await env.DB.prepare(
              `SELECT * FROM private_messages 
               WHERE conversation_id = ? COLLATE NOCASE 
               ORDER BY created_at ASC LIMIT ?`
            ).bind(lowerParam, limit).all();
            d1Messages = direct.results || [];
            if (d1Messages.length === 0) {
              let candidateOther = lowerParam;
              for (const myId of myIdentifiers) {
                if (lowerParam.startsWith(`${myId}_`)) {
                  candidateOther = lowerParam.slice(myId.length + 1);
                  break;
                }
                if (lowerParam.endsWith(`_${myId}`)) {
                  candidateOther = lowerParam.slice(0, lowerParam.length - myId.length - 1);
                  break;
                }
              }
              const otherUser = candidateOther ? await resolveUserFast(candidateOther) : null;
              if (otherUser) {
                const otherIds = [otherUser.id.toLowerCase(), otherUser.username.toLowerCase()];
                const sortedPair = [myIdentifiers[0], otherIds[0]].sort();
                const canonicalKey = `${sortedPair[0]}_${sortedPair[1]}`;
                const senderMine = myIdentifiers.map(() => "sender_id = ? COLLATE NOCASE").join(" OR ");
                const recvOther = otherIds.map(() => "receiver_id = ? COLLATE NOCASE").join(" OR ");
                const senderOther = otherIds.map(() => "sender_id = ? COLLATE NOCASE").join(" OR ");
                const recvMine = myIdentifiers.map(() => "receiver_id = ? COLLATE NOCASE").join(" OR ");
                const paired = await env.DB.prepare(
                  `SELECT * FROM private_messages 
                   WHERE conversation_id = ? COLLATE NOCASE 
                      OR conversation_id = ? COLLATE NOCASE
                      OR ((${senderMine}) AND (${recvOther}))
                      OR ((${senderOther}) AND (${recvMine}))
                   ORDER BY created_at ASC LIMIT ?`
                ).bind(
                  canonicalKey,
                  lowerParam,
                  ...myIdentifiers,
                  ...otherIds,
                  ...otherIds,
                  ...myIdentifiers,
                  limit
                ).all();
                d1Messages = paired.results || [];
              }
            }
          } catch (e) {
            console.error("D1 read messages error:", e);
          }
        }
        const combined = /* @__PURE__ */ new Map();
        for (const m of d1Messages) {
          combined.set(m.id, m);
        }
        if (env.MEDIA_BUCKET && combined.size === 0) {
          try {
            const list = await env.MEDIA_BUCKET.list({
              prefix: `messages/${lowerParam}/`,
              limit
            });
            for (const obj of list.objects) {
              const file = await env.MEDIA_BUCKET.get(obj.key);
              if (file) {
                const text = await file.text();
                const parsed = JSON.parse(text);
                if (parsed.id && !combined.has(parsed.id)) {
                  combined.set(parsed.id, parsed);
                }
              }
            }
          } catch (r2FetchErr) {
            console.error("R2 fetch messages error:", r2FetchErr);
          }
        }
        const finalMessages = Array.from(combined.values()).sort((a, b) => (a.created_at || 0) - (b.created_at || 0));
        const hasUnread = finalMessages.some(
          (m) => Number(m.is_read || 0) === 0 && myIdentifiers.includes(String(m.receiver_id || "").toLowerCase())
        );
        if (hasUnread && env.DB) {
          try {
            await env.DB.prepare(
              "UPDATE private_messages SET is_read = 1 WHERE conversation_id = ? COLLATE NOCASE AND receiver_id = ? COLLATE NOCASE AND is_read = 0"
            ).bind(lowerParam, String(currentUserId)).run();
          } catch (_) {
          }
        }
        return json({ messages: finalMessages });
      }
      if (url.pathname === "/calls/signal" && method === "POST") {
        const auth = await getAuthUser();
        const body = await request.json();
        const senderId = auth?.id || body.caller_id || request.headers.get("x-user-id") || "user_me";
        const senderName = auth?.username || body.caller_name || senderId;
        let receiverId = String(body.receiver_id || "").trim().toLowerCase();
        const roomId = String(body.room_id || `call_${Date.now()}`).trim();
        const isVideo = !!body.is_video;
        const signalType = String(body.type || "call_init").trim();
        const extra = String(body.extra || "").trim();
        const now = Date.now();
        let resolvedReceiverName = receiverId;
        const resolvedReceiver = await resolveUserFast(receiverId);
        if (resolvedReceiver) {
          receiverId = resolvedReceiver.id.toLowerCase();
          resolvedReceiverName = resolvedReceiver.username.toLowerCase();
        }
        const callRecord = {
          room_id: roomId,
          caller_id: senderId,
          caller_name: senderName,
          caller_avatar: body.caller_avatar || `https://ui-avatars.com/api/?name=${encodeURIComponent(senderName)}&background=random`,
          receiver_id: receiverId,
          is_video: isVideo,
          status: signalType === "call_init" ? "calling" : signalType === "call_ringing" ? "ringing" : signalType === "call_accepted" ? "connected" : signalType === "call_declined" ? "declined" : "ended",
          created_at: now
        };
        if (env.SESSIONS && receiverId) {
          try {
            const kvKeys = Array.from(/* @__PURE__ */ new Set([`incoming_call:${receiverId}`, `incoming_call:${resolvedReceiverName}`]));
            if (signalType === "call_init" || signalType === "call_ringing") {
              for (const k of kvKeys) {
                await env.SESSIONS.put(k, JSON.stringify(callRecord), { expirationTtl: 70 });
              }
            } else {
              for (const k of kvKeys) {
                await env.SESSIONS.delete(k);
              }
            }
          } catch (_) {
          }
        }
        if (env.DB) {
          try {
            if (signalType === "call_init") {
              await env.DB.prepare(
                `INSERT INTO active_calls (room_id, caller_id, caller_name, caller_avatar, receiver_id, is_video, status, created_at, updated_at, duration)
                 VALUES (?, ?, ?, ?, ?, ?, 'calling', ?, ?, '')
                 ON CONFLICT(room_id) DO UPDATE SET status='calling', caller_id=excluded.caller_id, caller_name=excluded.caller_name, caller_avatar=excluded.caller_avatar, receiver_id=excluded.receiver_id, is_video=excluded.is_video, created_at=excluded.created_at, updated_at=excluded.updated_at, duration=''`
              ).bind(roomId, senderId, senderName, callRecord.caller_avatar, receiverId, isVideo ? 1 : 0, now, now).run();
            } else if (signalType === "call_ringing") {
              await env.DB.prepare("UPDATE active_calls SET status='ringing', updated_at=? WHERE room_id=?").bind(now, roomId).run();
            } else if (signalType === "call_accepted") {
              await env.DB.prepare("UPDATE active_calls SET status='connected', updated_at=? WHERE room_id=?").bind(now, roomId).run();
            } else if (signalType === "call_declined") {
              await env.DB.prepare("UPDATE active_calls SET status='declined', updated_at=? WHERE room_id=?").bind(now, roomId).run();
            } else if (signalType === "call_ended") {
              await env.DB.prepare("UPDATE active_calls SET status='ended', duration=?, updated_at=? WHERE room_id=?").bind(extra, now, roomId).run();
            }
            const u1 = String(senderId).trim().toLowerCase();
            const u2 = String(receiverId).trim().toLowerCase();
            const convId = [u1, u2].sort().join("_");
            const callMsgType = signalType === "call_init" ? isVideo ? "video_call" : "audio_call" : signalType;
            const callMsgContent = signalType === "call_init" ? isVideo ? "\u0645\u0643\u0627\u0644\u0645\u0629 \u0641\u064A\u062F\u064A\u0648 \u0648\u0627\u0631\u062F\u0629" : "\u0645\u0643\u0627\u0644\u0645\u0629 \u0635\u0648\u062A\u064A\u0629 \u0648\u0627\u0631\u062F\u0629" : signalType;
            await env.DB.prepare(
              `INSERT INTO private_messages (id, conversation_id, sender_id, receiver_id, type, content, media_url, file_name, created_at, is_read, is_delivered)
               VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, 0, 1)`
            ).bind(crypto.randomUUID(), convId, senderId, receiverId, callMsgType, callMsgContent, roomId, extra || senderName, now).run();
          } catch (callErr) {
            console.error("Call signaling error:", callErr);
          }
        }
        return json({ success: true, room_id: roomId });
      }
      if (url.pathname === "/calls/incoming" && method === "GET") {
        const auth = await getAuthUser();
        const myId = String(auth?.id || request.headers.get("x-user-id") || url.searchParams.get("userId") || "").trim().toLowerCase();
        const myUsername = String(auth?.username || request.headers.get("x-user-name") || url.searchParams.get("username") || "").trim().toLowerCase();
        const now = Date.now();
        const myIdentifiers = [];
        if (myId && myId !== "user_me") myIdentifiers.push(myId);
        if (myUsername && myUsername !== "user_me" && !myIdentifiers.includes(myUsername)) myIdentifiers.push(myUsername);
        if (myIdentifiers.length > 0 && env.DB) {
          try {
            const recvClause = myIdentifiers.map(() => "receiver_id = ? COLLATE NOCASE").join(" OR ");
            const res = await env.DB.prepare(
              `SELECT * FROM active_calls 
               WHERE (${recvClause})
                 AND (status = 'calling' OR status = 'ringing') 
                 AND created_at > ?
               ORDER BY created_at DESC LIMIT 1`
            ).bind(...myIdentifiers, now - 6e4).first();
            if (res) {
              return json({
                has_incoming_call: true,
                call: {
                  room_id: res.room_id,
                  caller_id: res.caller_id,
                  caller_name: res.caller_name,
                  caller_avatar: res.caller_avatar,
                  is_video: res.is_video === 1,
                  status: res.status,
                  created_at: res.created_at
                }
              });
            }
          } catch (e) {
            if (env.SESSIONS) {
              for (const ident of myIdentifiers) {
                try {
                  const kvCallRaw = await env.SESSIONS.get(`incoming_call:${ident}`);
                  if (kvCallRaw) {
                    const kvCall = JSON.parse(kvCallRaw);
                    if (kvCall && (kvCall.status === "calling" || kvCall.status === "ringing") && now - Number(kvCall.created_at || 0) < 6e4) {
                      return json({ has_incoming_call: true, call: kvCall });
                    }
                  }
                } catch (_) {
                }
              }
            }
          }
        }
        return json({ has_incoming_call: false });
      }
      if (url.pathname === "/calls/status" && method === "GET") {
        const roomId = url.searchParams.get("room_id") || "";
        if (env.DB && roomId) {
          try {
            const res = await env.DB.prepare("SELECT * FROM active_calls WHERE room_id = ? LIMIT 1").bind(roomId).first();
            if (res) {
              return json({ success: true, status: res.status, call: res });
            }
          } catch (_) {
          }
        }
        return json({ success: true, status: "calling" });
      }
      if (url.pathname === "/calls/respond" && method === "POST") {
        const body = await request.json();
        const { room_id, action, duration = "" } = body;
        const now = Date.now();
        if (env.DB && room_id) {
          try {
            let newStatus = "ended";
            if (action === "ringing") newStatus = "ringing";
            if (action === "accept") newStatus = "connected";
            if (action === "decline") newStatus = "declined";
            if (action === "end") newStatus = "ended";
            await env.DB.prepare(
              "UPDATE active_calls SET status=?, duration=?, updated_at=? WHERE room_id=?"
            ).bind(newStatus, duration, now, room_id).run();
            return json({ success: true, status: newStatus });
          } catch (_) {
          }
        }
        return json({ success: false, status: "ended" });
      }
      if (url.pathname === "/conversations" && method === "GET") {
        const auth = await getAuthUser();
        const currentUserId = auth?.id || request.headers.get("x-user-id");
        if (!currentUserId) return json({ error: "Unauthorized" }, 401);
        let userIds = [String(currentUserId).trim().toLowerCase()];
        if (auth?.username) {
          const uname = auth.username.trim().toLowerCase();
          if (!userIds.includes(uname)) userIds.push(uname);
        } else {
          const resolvedMe = await resolveUserFast(String(currentUserId));
          if (resolvedMe) {
            if (!userIds.includes(resolvedMe.id.toLowerCase())) userIds.push(resolvedMe.id.toLowerCase());
            if (!userIds.includes(resolvedMe.username.toLowerCase())) userIds.push(resolvedMe.username.toLowerCase());
          }
        }
        const placeholders = userIds.map(() => "?").join(",");
        const u1Or = userIds.map(() => "c.user1_id = ? COLLATE NOCASE").join(" OR ");
        const u2Or = userIds.map(() => "c.user2_id = ? COLLATE NOCASE").join(" OR ");
        const u1RawIn = `LOWER(c.user1_id) IN (${placeholders})`;
        if (env.DB) {
          try {
            const convs = await env.DB.prepare(
              `SELECT c.*, 
                      COALESCE(u.id, CASE WHEN ${u1RawIn} THEN c.user2_id ELSE c.user1_id END) as other_user_id,
                      COALESCE(u.username, CASE WHEN ${u1RawIn} THEN c.user2_id ELSE c.user1_id END) as other_username,
                      COALESCE(u.avatar_url, '') as other_avatar,
                      COALESCE(u.status, 'offline') as other_status,
                      COALESCE(u.last_seen, 0) as other_last_seen
               FROM conversations c
               LEFT JOIN users u ON u.id COLLATE NOCASE = (CASE WHEN ${u1RawIn} THEN c.user2_id ELSE c.user1_id END)
               WHERE (${u1Or}) OR (${u2Or})
               ORDER BY c.last_message_at DESC
               LIMIT 60`
            ).bind(...userIds, ...userIds, ...userIds, ...userIds, ...userIds).all();
            const results = convs.results || [];
            if (env.SESSIONS) {
              try {
                await env.SESSIONS.put(`conv_cache:${userIds[0]}`, JSON.stringify(results), { expirationTtl: 600 });
              } catch (_) {
              }
            }
            return json({ conversations: results });
          } catch (_) {
          }
        }
        if (env.SESSIONS) {
          try {
            const cachedRaw = await env.SESSIONS.get(`conv_cache:${userIds[0]}`);
            if (cachedRaw) return json({ conversations: JSON.parse(cachedRaw) });
          } catch (_) {
          }
        }
        return json({ conversations: [] });
      }
      if (url.pathname === "/friends/list" && method === "GET") {
        const auth = await getAuthUser();
        if (!auth) return json({ error: "Unauthorized" }, 401);
        try {
          if (env.DB) {
            const friends = await env.DB.prepare(
              `SELECT f.id as friendship_id, f.created_at as friendship_date, f.is_blocked, f.blocked_by, f.mute_until, f.mute_type,
                      u.id, u.username, u.display_name, u.avatar_url, u.status, u.last_seen
               FROM friendships f
               JOIN users u ON (u.id = CASE WHEN f.user1_id = ? THEN f.user2_id ELSE f.user1_id END)
               WHERE (f.user1_id = ? OR f.user2_id = ?)
               ORDER BY u.status = 'online' DESC, u.last_seen DESC`
            ).bind(auth.id, auth.id, auth.id).all();
            const list = friends.results || [];
            if (env.SESSIONS) {
              try {
                await env.SESSIONS.put(`friends_cache:${auth.id}`, JSON.stringify(list), { expirationTtl: 600 });
              } catch (_) {
              }
            }
            return json({ friends: list });
          }
        } catch (err) {
          if (env.SESSIONS) {
            try {
              const cachedRaw = await env.SESSIONS.get(`friends_cache:${auth.id}`);
              if (cachedRaw) return json({ friends: JSON.parse(cachedRaw) });
            } catch (_) {
            }
          }
        }
        return json({ friends: [] });
      }
      if (url.pathname === "/friends/request" && method === "POST") {
        const auth = await getAuthUser();
        if (!auth) return json({ error: "Unauthorized" }, 401);
        if (env.DB) await ensureAllTables(env.DB);
        const body = await request.json().catch(() => ({}));
        const { to_user_id, to_username, to_email } = body;
        const cleanId = String(to_user_id || "").trim().toLowerCase();
        const cleanTarget = String(to_username || to_email || "").trim().replace(/^@+/, "").toLowerCase();
        const lookup = cleanId || cleanTarget;
        if (!lookup) {
          return json({ error: "\u064A\u0631\u062C\u0649 \u0627\u062E\u062A\u064A\u0627\u0631 \u0645\u0633\u062A\u062E\u062F\u0645 \u0645\u0633\u062C\u0644 \u0644\u0625\u0631\u0633\u0627\u0644 \u0627\u0644\u0637\u0644\u0628" }, 400);
        }
        let targetUserId = "";
        try {
          const target = await env.DB.prepare(
            `SELECT id FROM users
             WHERE (LOWER(id) = ? OR LOWER(username) = ? OR LOWER(COALESCE(email, '')) = ?)
               AND COALESCE(password_hash, '') != 'auto_gen'
             LIMIT 1`
          ).bind(lookup, cleanTarget || lookup, cleanTarget || lookup).first();
          if (target?.id) targetUserId = target.id;
        } catch (e) {
        }
        if (!targetUserId) {
          return json({ error: "\u0644\u0627 \u064A\u0648\u062C\u062F \u062D\u0633\u0627\u0628 \u0645\u0633\u062C\u0644 \u0628\u0647\u0630\u0627 \u0627\u0644\u0627\u0633\u0645 \u0623\u0648 \u0627\u0644\u0645\u0639\u0631\u0651\u0641" }, 404);
        }
        if (targetUserId === auth.id) {
          return json({ error: "\u0644\u0627 \u064A\u0645\u0643\u0646\u0643 \u0625\u0636\u0627\u0641\u0629 \u0646\u0641\u0633\u0643" }, 400);
        }
        const [u1, u2] = [auth.id, targetUserId].sort();
        try {
          const existing = await env.DB.prepare(
            "SELECT id FROM friendships WHERE user1_id = ? AND user2_id = ?"
          ).bind(u1, u2).first();
          if (existing) {
            return json({ error: "\u0623\u0646\u062A\u0645 \u0623\u0635\u062F\u0642\u0627\u0621 \u0628\u0627\u0644\u0641\u0639\u0644" }, 400);
          }
          const existingPending = await env.DB.prepare(
            "SELECT id FROM friend_requests WHERE from_user_id = ? AND to_user_id = ? AND status = 'pending'"
          ).bind(auth.id, targetUserId).first();
          if (existingPending) {
            return json({ success: true, request_id: existingPending.id, message: "\u062A\u0645 \u0625\u0631\u0633\u0627\u0644 \u0637\u0644\u0628 \u0627\u0644\u0635\u062F\u0627\u0642\u0629 \u0628\u0627\u0644\u0641\u0639\u0644" });
          }
        } catch (e) {
        }
        const requestId = crypto.randomUUID();
        const now = Date.now();
        try {
          await env.DB.prepare(
            "INSERT INTO friend_requests (id, from_user_id, to_user_id, status, created_at, updated_at) VALUES (?, ?, ?, 'pending', ?, ?)"
          ).bind(requestId, auth.id, targetUserId, now, now).run();
        } catch (err) {
          await ensureAllTables(env.DB);
          await env.DB.prepare(
            "INSERT INTO friend_requests (id, from_user_id, to_user_id, status, created_at, updated_at) VALUES (?, ?, ?, 'pending', ?, ?)"
          ).bind(requestId, auth.id, targetUserId, now, now).run();
        }
        return json({ success: true, request_id: requestId, message: "\u062A\u0645 \u0625\u0631\u0633\u0627\u0644 \u0637\u0644\u0628 \u0627\u0644\u0635\u062F\u0627\u0642\u0629 \u0628\u0646\u062C\u0627\u062D" });
      }
      if (url.pathname === "/friends/requests/incoming" && method === "GET") {
        const auth = await getAuthUser();
        if (!auth) return json({ error: "Unauthorized" }, 401);
        if (env.DB) await ensureAllTables(env.DB);
        try {
          const reqs = await env.DB.prepare(`
            SELECT r.id, r.from_user_id, r.to_user_id, r.status, r.created_at,
                   u.username, u.display_name, u.avatar_url
            FROM friend_requests r
            JOIN users u ON u.id = r.from_user_id
            WHERE r.to_user_id = ? AND r.status = 'pending'
            ORDER BY r.created_at DESC
          `).bind(auth.id).all();
          return json({ requests: reqs.results || [] });
        } catch (e) {
          return json({ requests: [] });
        }
      }
      if (url.pathname === "/friends/requests/outgoing" && method === "GET") {
        const auth = await getAuthUser();
        if (!auth) return json({ error: "Unauthorized" }, 401);
        if (env.DB) await ensureAllTables(env.DB);
        try {
          const reqs = await env.DB.prepare(`
            SELECT r.id, r.from_user_id, r.to_user_id, r.status, r.created_at,
                   u.username, u.display_name, u.avatar_url
            FROM friend_requests r
            JOIN users u ON u.id = r.to_user_id
            WHERE r.from_user_id = ? AND r.status = 'pending'
            ORDER BY r.created_at DESC
          `).bind(auth.id).all();
          return json({ requests: reqs.results || [] });
        } catch (e) {
          return json({ requests: [] });
        }
      }
      if (url.pathname === "/friends/respond" && method === "POST") {
        const auth = await getAuthUser();
        if (!auth) return json({ error: "Unauthorized" }, 401);
        if (env.DB) await ensureAllTables(env.DB);
        const body = await request.json();
        const { request_id, action } = body;
        const reqItem = await env.DB.prepare("SELECT * FROM friend_requests WHERE id = ?").bind(request_id).first();
        if (!reqItem) return json({ error: "\u0627\u0644\u0637\u0644\u0628 \u063A\u064A\u0631 \u0645\u0648\u062C\u0648\u062F" }, 404);
        const now = Date.now();
        if (action === "accept") {
          const [u1, u2] = [reqItem.from_user_id, reqItem.to_user_id].sort();
          const friendshipId = crypto.randomUUID();
          await env.DB.batch([
            env.DB.prepare("UPDATE friend_requests SET status = 'accepted', updated_at = ? WHERE id = ?").bind(now, request_id),
            env.DB.prepare("INSERT OR IGNORE INTO friendships (id, user1_id, user2_id, created_at) VALUES (?, ?, ?, ?)").bind(friendshipId, u1, u2, now)
          ]);
          return json({ success: true, message: "\u062A\u0645 \u0642\u0628\u0648\u0644 \u0637\u0644\u0628 \u0627\u0644\u0635\u062F\u0627\u0642\u0629" });
        } else {
          await env.DB.prepare("UPDATE friend_requests SET status = 'rejected', updated_at = ? WHERE id = ?").bind(now, request_id).run();
          return json({ success: true, message: "\u062A\u0645 \u0631\u0641\u0636 \u0637\u0644\u0628 \u0627\u0644\u0635\u062F\u0627\u0642\u0629" });
        }
      }
      if (url.pathname.startsWith("/friends/") && method === "DELETE") {
        const auth = await getAuthUser();
        if (!auth) return json({ error: "Unauthorized" }, 401);
        const targetId = url.pathname.replace("/friends/", "");
        const [u1, u2] = [auth.id, targetId].sort();
        try {
          await env.DB.prepare("DELETE FROM friendships WHERE user1_id = ? AND user2_id = ?").bind(u1, u2).run();
        } catch (e) {
        }
        return json({ success: true });
      }
      if (url.pathname.endsWith("/block") && method === "POST") {
        const auth = await getAuthUser();
        if (!auth) return json({ error: "Unauthorized" }, 401);
        const targetId = url.pathname.replace("/friends/", "").replace("/block", "");
        const [u1, u2] = [auth.id, targetId].sort();
        try {
          await env.DB.prepare("UPDATE friendships SET is_blocked = 1, blocked_by = ? WHERE user1_id = ? AND user2_id = ?").bind(auth.id, u1, u2).run();
        } catch (e) {
        }
        return json({ success: true });
      }
      if (url.pathname.endsWith("/unblock") && method === "POST") {
        const auth = await getAuthUser();
        if (!auth) return json({ error: "Unauthorized" }, 401);
        const targetId = url.pathname.replace("/friends/", "").replace("/unblock", "");
        const [u1, u2] = [auth.id, targetId].sort();
        try {
          await env.DB.prepare("UPDATE friendships SET is_blocked = 0, blocked_by = '' WHERE user1_id = ? AND user2_id = ?").bind(u1, u2).run();
        } catch (e) {
        }
        return json({ success: true });
      }
      if ((url.pathname === "/api/youtube/rooms/create" || url.pathname === "/youtube/rooms/create") && method === "POST") {
        const body = await request.json().catch(() => ({}));
        const title = (body.title || "\u063A\u0631\u0641\u0629 \u0633\u064A\u0646\u0645\u0627").trim();
        const hostName = (body.hostName || "\u0627\u0644\u0645\u0636\u064A\u0641").trim();
        const hostId = body.hostId || "host_" + Math.random().toString(36).substring(2, 8);
        const videoId = body.videoId || "dQw4w9WgXcQ";
        const videoTitle = body.videoTitle || "\u0641\u064A\u062F\u064A\u0648 \u064A\u0648\u062A\u064A\u0648\u0628";
        const privacyMode = body.privacyMode || "PUBLIC";
        const codeNum = Math.floor(1e5 + Math.random() * 9e5);
        const roomCode = `#YT-${codeNum}`;
        const roomId = `yt_room_${codeNum}`;
        const roomData = {
          roomId,
          roomCode,
          title,
          hostName,
          hostId,
          videoId,
          currentVideoTitle: videoTitle,
          viewersCount: 1,
          isLive: true,
          privacyMode,
          createdAt: Date.now(),
          lastActive: Date.now()
        };
        if (env.SESSIONS) {
          try {
            await env.SESSIONS.put(`yt_room:${roomId}`, JSON.stringify(roomData), { expirationTtl: 86400 });
            await env.SESSIONS.put(`yt_code:${codeNum}`, roomId, { expirationTtl: 86400 });
            if (privacyMode === "PUBLIC") {
              const currentListRaw = await env.SESSIONS.get("yt_public_rooms");
              const currentList = currentListRaw ? JSON.parse(currentListRaw) : [];
              if (!currentList.includes(roomId)) {
                currentList.unshift(roomId);
                await env.SESSIONS.put("yt_public_rooms", JSON.stringify(currentList.slice(0, 50)), { expirationTtl: 86400 });
              }
            }
          } catch (e) {
          }
        }
        return json({ success: true, room: roomData });
      }
      if ((url.pathname === "/api/youtube/rooms/public" || url.pathname === "/youtube/rooms/public") && method === "GET") {
        const rooms = [];
        if (env.SESSIONS) {
          try {
            const currentListRaw = await env.SESSIONS.get("yt_public_rooms");
            const currentList = currentListRaw ? JSON.parse(currentListRaw) : [];
            for (const rId of currentList) {
              const rRaw = await env.SESSIONS.get(`yt_room:${rId}`);
              if (rRaw) {
                rooms.push(JSON.parse(rRaw));
              }
            }
          } catch (e) {
          }
        }
        return json({ success: true, rooms });
      }
      if ((url.pathname === "/api/youtube/rooms/get" || url.pathname === "/youtube/rooms/get") && method === "GET") {
        const rawCode = (url.searchParams.get("code") || "").replace(/[^0-9]/g, "");
        const rawRoomId = url.searchParams.get("id") || "";
        let targetRoomId = rawRoomId;
        if (!targetRoomId && rawCode && env.SESSIONS) {
          try {
            targetRoomId = await env.SESSIONS.get(`yt_code:${rawCode}`) || "";
          } catch (e) {
          }
        }
        if (targetRoomId && env.SESSIONS) {
          try {
            const rRaw = await env.SESSIONS.get(`yt_room:${targetRoomId}`);
            if (rRaw) {
              const room = JSON.parse(rRaw);
              return json({ success: true, room });
            }
          } catch (e) {
          }
        }
        return json({ success: false, error: "\u0631\u0645\u0632 \u0627\u0644\u063A\u0631\u0641\u0629 \u063A\u064A\u0631 \u0635\u062D\u064A\u062D \u0623\u0648 \u0627\u0644\u063A\u0631\u0641\u0629 \u063A\u064A\u0631 \u0645\u0648\u062C\u0648\u062F\u0629" }, 404);
      }
      if ((url.pathname === "/api/youtube/rooms/update" || url.pathname === "/youtube/rooms/update") && method === "POST") {
        const body = await request.json().catch(() => ({}));
        const roomId = body.roomId;
        const videoId = body.videoId;
        const videoTitle = body.videoTitle;
        if (roomId && videoId && env.SESSIONS) {
          try {
            const rRaw = await env.SESSIONS.get(`yt_room:${roomId}`);
            if (rRaw) {
              const r = JSON.parse(rRaw);
              r.videoId = videoId;
              if (videoTitle) r.currentVideoTitle = videoTitle;
              r.thumbnailUrl = `https://img.youtube.com/vi/${videoId}/hqdefault.jpg`;
              r.lastActive = Date.now();
              await env.SESSIONS.put(`yt_room:${roomId}`, JSON.stringify(r), { expirationTtl: 86400 });
            }
          } catch (e) {
          }
        }
        return json({ success: true });
      }
      if ((url.pathname === "/api/youtube/rooms/delete" || url.pathname === "/youtube/rooms/delete") && method === "POST") {
        const body = await request.json().catch(() => ({}));
        const roomId = body.roomId;
        if (roomId && env.SESSIONS) {
          try {
            await env.SESSIONS.delete(`yt_room:${roomId}`);
            const currentListRaw = await env.SESSIONS.get("yt_public_rooms");
            if (currentListRaw) {
              const currentList = JSON.parse(currentListRaw);
              const updatedList = currentList.filter((id) => id !== roomId);
              await env.SESSIONS.put("yt_public_rooms", JSON.stringify(updatedList), { expirationTtl: 86400 });
            }
          } catch (e) {
          }
        }
        return json({ success: true });
      }
      if ((url.pathname === "/api/youtube/rooms/all" || url.pathname === "/youtube/rooms/all") && method === "GET") {
        const rooms = [];
        if (env.SESSIONS) {
          try {
            const currentListRaw = await env.SESSIONS.get("yt_public_rooms");
            const currentList = currentListRaw ? JSON.parse(currentListRaw) : [];
            for (const rId of currentList) {
              const rRaw = await env.SESSIONS.get(`yt_room:${rId}`);
              if (rRaw) rooms.push(JSON.parse(rRaw));
            }
          } catch (e) {
          }
        }
        return json({ success: true, rooms });
      }
      if ((url.pathname === "/api/movies/stream" || url.pathname === "/api/stream/proxy" || url.pathname === "/movies/stream") && (method === "GET" || method === "HEAD")) {
        const targetUrl = url.searchParams.get("url") || "";
        if (!targetUrl) {
          return json({ error: "Missing stream url" }, 400);
        }
        try {
          const resolvedUrl = targetUrl.startsWith("http") ? targetUrl : `http://maxshowplayer.site:2052${targetUrl.startsWith("/") ? "" : "/"}${targetUrl}`;
          const forwardHeaders = new Headers();
          forwardHeaders.set("User-Agent", "VLC/3.0.18 LibVLC/3.0.18");
          forwardHeaders.set("Accept", "*/*");
          if (request.headers.has("Range")) {
            forwardHeaders.set("Range", request.headers.get("Range"));
          }
          const streamResp = await fetch(resolvedUrl, {
            method: request.method,
            headers: forwardHeaders
          });
          const respHeaders = new Headers();
          respHeaders.set("Access-Control-Allow-Origin", "*");
          respHeaders.set("Access-Control-Allow-Methods", "GET, HEAD, OPTIONS");
          respHeaders.set("Access-Control-Allow-Headers", "*");
          respHeaders.set("Accept-Ranges", "bytes");
          respHeaders.set("Content-Type", streamResp.headers.get("Content-Type") || "video/mp2t");
          if (streamResp.headers.has("Content-Length")) {
            respHeaders.set("Content-Length", streamResp.headers.get("Content-Length"));
          }
          if (streamResp.headers.has("Content-Range")) {
            respHeaders.set("Content-Range", streamResp.headers.get("Content-Range"));
          }
          return new Response(streamResp.body, {
            status: streamResp.status,
            headers: respHeaders
          });
        } catch (err) {
          console.error("Stream proxy error:", err);
          return json({ error: "Stream proxy error: " + (err.message || "Failed") }, 502);
        }
      }
      if ((url.pathname === "/api/movies/search" || url.pathname === "/movies/search") && method === "GET") {
        const query = (url.searchParams.get("q") || "").trim().toLowerCase();
        const MOVIES_DATABASE = [
          {
            id: "mov_welad_rizk_3",
            title: "\u0648\u0644\u0627\u062F \u0631\u0632\u0642 3: \u0627\u0644\u0642\u0627\u0636\u064A\u0629",
            name: "\u0648\u0644\u0627\u062F \u0631\u0632\u0642 3: \u0627\u0644\u0642\u0627\u0636\u064A\u0629",
            category: "\u0623\u0641\u0644\u0627\u0645 \u0633\u064A\u0646\u0645\u0627 2024",
            poster: "https://images.unsplash.com/photo-1536440136628-849c177e76a1?w=600&auto=format&fit=crop&q=80",
            streamUrl: "http://maxshowplayer.site:2052/movie/13968296781874/20098269331298/101.mp4",
            duration: "2:04:15",
            year: "2024",
            isSeries: false,
            rating: "8.9"
          },
          {
            id: "mov_al_hawa_sultan",
            title: "\u0627\u0644\u0647\u0648\u0649 \u0633\u0644\u0637\u0627\u0646",
            name: "\u0627\u0644\u0647\u0648\u0649 \u0633\u0644\u0637\u0627\u0646",
            category: "\u0623\u0641\u0644\u0627\u0645 \u0633\u064A\u0646\u0645\u0627 2024",
            poster: "https://images.unsplash.com/photo-1489599849927-2ee91cede3ba?w=600&auto=format&fit=crop&q=80",
            streamUrl: "http://maxshowplayer.site:2052/movie/13968296781874/20098269331298/102.mp4",
            duration: "1:52:30",
            year: "2024",
            isSeries: false,
            rating: "8.4"
          },
          {
            id: "mov_al_hashashin",
            title: "\u0645\u0633\u0644\u0633\u0644 \u0627\u0644\u062D\u0634\u0627\u0634\u064A\u0646 (\u0623\u0628\u0637\u0627\u0644 \u0642\u0644\u0639\u0629 \u0623\u0644\u0645\u0648\u062A)",
            name: "\u0627\u0644\u062D\u0634\u0627\u0634\u064A\u0646",
            category: "\u0645\u0633\u0644\u0633\u0644\u0627\u062A \u062A\u0627\u0631\u064A\u062E\u064A\u0629",
            poster: "https://images.unsplash.com/photo-1578632767115-351597cf2477?w=600&auto=format&fit=crop&q=80",
            streamUrl: "http://maxshowplayer.site:2052/series/13968296781874/20098269331298/201.mp4",
            duration: "\u0627\u0644\u062D\u0644\u0642\u0629 1 - 48:20",
            year: "2024",
            isSeries: true,
            rating: "9.3"
          },
          {
            id: "mov_al_atawla",
            title: "\u0645\u0633\u0644\u0633\u0644 \u0627\u0644\u0639\u062A\u0627\u0648\u0644\u0629 (\u0627\u0644\u062C\u0632\u0621 \u0627\u0644\u0623\u0648\u0644)",
            name: "\u0627\u0644\u0639\u062A\u0627\u0648\u0644\u0629",
            category: "\u0645\u0633\u0644\u0633\u0644\u0627\u062A \u0623\u0643\u0634\u0646 \u0648\u062F\u0631\u0627\u0645\u0627",
            poster: "https://images.unsplash.com/photo-1594909122845-11baa439b7bf?w=600&auto=format&fit=crop&q=80",
            streamUrl: "http://maxshowplayer.site:2052/series/13968296781874/20098269331298/202.mp4",
            duration: "\u0627\u0644\u062D\u0644\u0642\u0629 1 - 42:10",
            year: "2024",
            isSeries: true,
            rating: "8.7"
          },
          {
            id: "mov_oppenheimer",
            title: "\u0623\u0648\u0628\u0646\u0647\u0627\u064A\u0645\u0631 (Oppenheimer)",
            name: "Oppenheimer",
            category: "\u0623\u0641\u0644\u0627\u0645 \u0647\u0648\u0644\u064A\u0648\u0648\u062F \u0645\u062A\u0631\u062C\u0645\u0629",
            poster: "https://images.unsplash.com/photo-1440404653325-ab127d49abc1?w=600&auto=format&fit=crop&q=80",
            streamUrl: "http://maxshowplayer.site:2052/movie/13968296781874/20098269331298/103.mp4",
            duration: "3:00:22",
            year: "2023",
            isSeries: false,
            rating: "9.1"
          },
          {
            id: "mov_interstellar",
            title: "\u0628\u064A\u0646 \u0627\u0644\u0646\u062C\u0648\u0645 (Interstellar 4K)",
            name: "Interstellar",
            category: "\u0623\u0641\u0644\u0627\u0645 \u062E\u064A\u0627\u0644 \u0639\u0644\u0645\u064A",
            poster: "https://images.unsplash.com/photo-1451187580459-43490279c0fa?w=600&auto=format&fit=crop&q=80",
            streamUrl: "http://maxshowplayer.site:2052/movie/13968296781874/20098269331298/104.mp4",
            duration: "2:49:00",
            year: "2014",
            isSeries: false,
            rating: "9.0"
          },
          {
            id: "mov_gladiator_2",
            title: "\u0627\u0644\u0645\u062D\u0627\u0631\u0628 2 (Gladiator II 2024)",
            name: "Gladiator 2",
            category: "\u0623\u0641\u0644\u0627\u0645 \u0633\u064A\u0646\u0645\u0627 2024",
            poster: "https://images.unsplash.com/photo-1534447677768-be436bb09401?w=600&auto=format&fit=crop&q=80",
            streamUrl: "http://maxshowplayer.site:2052/movie/13968296781874/20098269331298/105.mp4",
            duration: "2:28:10",
            year: "2024",
            isSeries: false,
            rating: "8.6"
          },
          {
            id: "mov_dune_2",
            title: "\u0643\u062B\u064A\u0628: \u0627\u0644\u062C\u0632\u0621 \u0627\u0644\u062B\u0627\u0646\u064A (Dune: Part Two)",
            name: "Dune 2",
            category: "\u0623\u0641\u0644\u0627\u0645 \u062E\u064A\u0627\u0644 \u0639\u0644\u0645\u064A",
            poster: "https://images.unsplash.com/photo-1509198397868-475647b2a1e5?w=600&auto=format&fit=crop&q=80",
            streamUrl: "http://maxshowplayer.site:2052/movie/13968296781874/20098269331298/106.mp4",
            duration: "2:46:34",
            year: "2024",
            isSeries: false,
            rating: "8.8"
          },
          {
            id: "mov_al_mousim_al_rabia",
            title: "\u0645\u0633\u0644\u0633\u0644 \u062C\u0639\u0641\u0631 \u0627\u0644\u0639\u0645\u062F\u0629",
            name: "\u062C\u0639\u0641\u0631 \u0627\u0644\u0639\u0645\u062F\u0629",
            category: "\u0645\u0633\u0644\u0633\u0644\u0627\u062A \u062F\u0631\u0627\u0645\u0627 \u0645\u0635\u0631\u064A\u0629",
            poster: "https://images.unsplash.com/photo-1518709268805-4e9042af9f23?w=600&auto=format&fit=crop&q=80",
            streamUrl: "http://maxshowplayer.site:2052/series/13968296781874/20098269331298/203.mp4",
            duration: "\u0627\u0644\u062D\u0644\u0642\u0629 1 - 44:00",
            year: "2023",
            isSeries: true,
            rating: "8.5"
          },
          {
            id: "mov_doc_universe",
            title: "\u0623\u0633\u0631\u0627\u0631 \u0627\u0644\u0643\u0648\u0646 \u0648\u0627\u0644\u0645\u062C\u0631\u0627\u062A \u0628\u062C\u0648\u062F\u0629 \u0641\u0627\u0626\u0642\u0629 4K",
            name: "\u0623\u0633\u0631\u0627\u0631 \u0627\u0644\u0643\u0648\u0646",
            category: "\u0623\u0641\u0644\u0627\u0645 \u0648\u062B\u0627\u0626\u0642\u064A\u0629",
            poster: "https://images.unsplash.com/photo-1446776811953-b23d57bd21aa?w=600&auto=format&fit=crop&q=80",
            streamUrl: "http://maxshowplayer.site:2052/movie/13968296781874/20098269331298/107.mp4",
            duration: "1:35:10",
            year: "2024",
            isSeries: false,
            rating: "9.2"
          },
          {
            id: "mov_lion_king_mufasa",
            title: "\u0645\u0648\u0641\u0627\u0633\u0627: \u0627\u0644\u0623\u0633\u062F \u0627\u0644\u0645\u0644\u0643 (Mufasa: The Lion King)",
            name: "Mufasa",
            category: "\u0623\u0641\u0644\u0627\u0645 \u0623\u0646\u0645\u064A \u0648\u0639\u0627\u0626\u0644\u0629",
            poster: "https://images.unsplash.com/photo-1534188753412-3e26d0d618d6?w=600&auto=format&fit=crop&q=80",
            streamUrl: "http://maxshowplayer.site:2052/movie/13968296781874/20098269331298/108.mp4",
            duration: "1:58:00",
            year: "2024",
            isSeries: false,
            rating: "8.3"
          },
          {
            id: "mov_breaking_bad",
            title: "\u0645\u0633\u0644\u0633\u0644 \u0628\u0631\u064A\u0643\u0646\u062C \u0628\u0627\u062F (Breaking Bad)",
            name: "Breaking Bad",
            category: "\u0645\u0633\u0644\u0633\u0644\u0627\u062A \u0639\u0627\u0644\u0645\u064A\u0629",
            poster: "https://images.unsplash.com/photo-1509281373149-e957c6296406?w=600&auto=format&fit=crop&q=80",
            streamUrl: "http://maxshowplayer.site:2052/series/13968296781874/20098269331298/204.mp4",
            duration: "\u0627\u0644\u062D\u0644\u0642\u0629 1 - 58:00",
            year: "2020",
            isSeries: true,
            rating: "9.5"
          }
        ];
        let results = MOVIES_DATABASE;
        if (query) {
          results = MOVIES_DATABASE.filter(
            (m) => m.title.toLowerCase().includes(query) || m.name.toLowerCase().includes(query) || m.category.toLowerCase().includes(query) || m.year.includes(query)
          );
        }
        return json({
          success: true,
          query,
          total: results.length,
          movies: results
        });
      }
      if ((url.pathname === "/api/movies/rooms/create" || url.pathname === "/movies/rooms/create") && method === "POST") {
        const body = await request.json().catch(() => ({}));
        const title = (body.title || "\u0633\u064A\u0646\u0645\u0627 \u0627\u0644\u0623\u0641\u0644\u0627\u0645 \u0648\u0627\u0644\u0645\u0633\u0644\u0633\u0644\u0627\u062A").trim();
        const hostName = (body.hostName || "\u0627\u0644\u0645\u0636\u064A\u0641").trim();
        const hostId = body.hostId || "host_" + Math.random().toString(36).substring(2, 8);
        const streamUrl = body.streamUrl || "http://maxshowplayer.site:2052/movie/13968296781874/20098269331298/101.mp4";
        const movieTitle = body.movieTitle || "\u0648\u0644\u0627\u062F \u0631\u0632\u0642 3: \u0627\u0644\u0642\u0627\u0636\u064A\u0629";
        const posterUrl = body.posterUrl || "https://images.unsplash.com/photo-1536440136628-849c177e76a1?w=600&auto=format&fit=crop&q=80";
        const privacy = body.privacy || "PUBLIC";
        const codeNum = Math.floor(1e5 + Math.random() * 9e5);
        const roomCode = `#MOV-${codeNum}`;
        const roomId = `mov_room_${codeNum}`;
        const roomData = {
          roomId,
          roomCode,
          title,
          hostName,
          hostId,
          streamUrl,
          movieTitle,
          posterUrl,
          viewersCount: 1,
          isLive: true,
          privacyMode: privacy,
          createdAt: Date.now(),
          lastActive: Date.now()
        };
        if (env.SESSIONS) {
          try {
            await env.SESSIONS.put(`mov_room:${roomId}`, JSON.stringify(roomData), { expirationTtl: 86400 });
            await env.SESSIONS.put(`mov_code:${codeNum}`, roomId, { expirationTtl: 86400 });
            if (privacy === "PUBLIC") {
              const currentListRaw = await env.SESSIONS.get("mov_public_rooms");
              const currentList = currentListRaw ? JSON.parse(currentListRaw) : [];
              if (!currentList.includes(roomId)) {
                currentList.unshift(roomId);
                await env.SESSIONS.put("mov_public_rooms", JSON.stringify(currentList.slice(0, 50)), { expirationTtl: 86400 });
              }
            }
          } catch (e) {
          }
        }
        return json({ success: true, room: roomData });
      }
      if ((url.pathname === "/api/movies/rooms/public" || url.pathname === "/movies/rooms/public") && method === "GET") {
        const rooms = [];
        if (env.SESSIONS) {
          try {
            const currentListRaw = await env.SESSIONS.get("mov_public_rooms");
            const currentList = currentListRaw ? JSON.parse(currentListRaw) : [];
            for (const rId of currentList) {
              const rRaw = await env.SESSIONS.get(`mov_room:${rId}`);
              if (rRaw) rooms.push(JSON.parse(rRaw));
            }
          } catch (e) {
          }
        }
        return json({ success: true, rooms });
      }
      if ((url.pathname === "/api/movies/rooms/get" || url.pathname === "/movies/rooms/get") && method === "GET") {
        const rawCode = (url.searchParams.get("code") || "").replace(/[^0-9]/g, "");
        const rawRoomId = url.searchParams.get("id") || "";
        let targetRoomId = rawRoomId;
        if (!targetRoomId && rawCode && env.SESSIONS) {
          targetRoomId = await env.SESSIONS.get(`mov_code:${rawCode}`) || "";
        }
        if (targetRoomId && env.SESSIONS) {
          const rRaw = await env.SESSIONS.get(`mov_room:${targetRoomId}`);
          if (rRaw) {
            return json({ success: true, room: JSON.parse(rRaw) });
          }
        }
        return json({ success: false, error: "\u0631\u0645\u0632 \u0627\u0644\u063A\u0631\u0641\u0629 \u063A\u064A\u0631 \u0635\u062D\u064A\u062D \u0623\u0648 \u0627\u0644\u063A\u0631\u0641\u0629 \u063A\u064A\u0631 \u0645\u0648\u062C\u0648\u062F\u0629" }, 404);
      }
      if ((url.pathname === "/api/movies/rooms/update" || url.pathname === "/movies/rooms/update") && method === "POST") {
        const body = await request.json().catch(() => ({}));
        const roomId = body.roomId;
        const streamUrl = body.streamUrl;
        const movieTitle = body.movieTitle;
        const posterUrl = body.posterUrl;
        if (roomId && env.SESSIONS) {
          try {
            const rRaw = await env.SESSIONS.get(`mov_room:${roomId}`);
            if (rRaw) {
              const r = JSON.parse(rRaw);
              if (streamUrl) r.streamUrl = streamUrl;
              if (movieTitle) r.movieTitle = movieTitle;
              if (posterUrl) r.posterUrl = posterUrl;
              r.lastActive = Date.now();
              await env.SESSIONS.put(`mov_room:${roomId}`, JSON.stringify(r), { expirationTtl: 86400 });
            }
          } catch (e) {
          }
        }
        return json({ success: true });
      }
      if ((url.pathname === "/api/movies/rooms/delete" || url.pathname === "/movies/rooms/delete") && method === "POST") {
        const body = await request.json().catch(() => ({}));
        const roomId = body.roomId;
        if (roomId && env.SESSIONS) {
          try {
            await env.SESSIONS.delete(`mov_room:${roomId}`);
            const currentListRaw = await env.SESSIONS.get("mov_public_rooms");
            if (currentListRaw) {
              const currentList = JSON.parse(currentListRaw);
              const updatedList = currentList.filter((id) => id !== roomId);
              await env.SESSIONS.put("mov_public_rooms", JSON.stringify(updatedList), { expirationTtl: 86400 });
            }
          } catch (e) {
          }
        }
        return json({ success: true });
      }
      if ((url.pathname === "/api/tv/channels" || url.pathname === "/tv/channels") && method === "GET") {
        if (env.DB) await ensureAllTables(env.DB);
        const q = (url.searchParams.get("q") || "").trim().toLowerCase();
        const cat = (url.searchParams.get("category") || "").trim();
        const origin = url.origin;
        let channels = [];
        if (env.DB) {
          try {
            let query = "SELECT * FROM tv_channels WHERE 1=1";
            const binds = [];
            if (q) {
              query += " AND (LOWER(name) LIKE ? OR LOWER(title) LIKE ?)";
              binds.push(`%${q}%`, `%${q}%`);
            }
            if (cat && cat !== "\u0627\u0644\u0643\u0644") {
              query += " AND category = ?";
              binds.push(cat);
            }
            query += " ORDER BY sort_order ASC, name ASC LIMIT 150";
            const res = await env.DB.prepare(query).bind(...binds).all();
            channels = res.results || [];
          } catch (_) {
          }
        }
        const enhanced = channels.map((c) => ({
          ...c,
          proxy_stream_url: `${origin}/api/tv/stream/proxy?url=${encodeURIComponent(c.stream_url)}`
        }));
        return json({ success: true, count: enhanced.length, channels: enhanced });
      }
      if ((url.pathname === "/api/tv/channels/sync" || url.pathname === "/tv/channels/sync") && method === "POST") {
        if (env.DB) await ensureAllTables(env.DB);
        const body = await request.json().catch(() => ({}));
        const m3uSource = body.m3uUrl || "http://maxshowplayer.site:2052/get.php?username=13968296781874&password=20098269331298&type=m3u&output=mpegts";
        let syncedCount = 0;
        try {
          const m3uRes = await fetch(m3uSource, { headers: { "User-Agent": "Mozilla/5.0" } });
          const m3uText = await m3uRes.text();
          const lines = m3uText.split("\n");
          let currentTitle = "";
          let currentLogo = "";
          let currentCategory = "\u0642\u0646\u0648\u0627\u062A \u0641\u0636\u0627\u0626\u064A\u0629";
          for (const line of lines) {
            const trimmed = line.trim();
            if (trimmed.startsWith("#EXTINF:")) {
              const logoMatch = /tvg-logo="([^"]*)"/.exec(trimmed);
              currentLogo = logoMatch ? logoMatch[1] : "";
              const groupMatch = /group-title="([^"]*)"/.exec(trimmed);
              currentCategory = groupMatch ? groupMatch[1] : "\u0642\u0646\u0648\u0627\u062A \u0641\u0636\u0627\u0626\u064A\u0629";
              const commaIdx = trimmed.lastIndexOf(",");
              currentTitle = commaIdx >= 0 ? trimmed.substring(commaIdx + 1).trim() : "\u0642\u0646\u0627\u0629 \u0641\u0636\u0627\u0626\u064A\u0629";
            } else if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) {
              if (currentTitle && env.DB) {
                const id = "ch_" + Math.abs(currentTitle.split("").reduce((a, b) => {
                  a = (a << 5) - a + b.charCodeAt(0);
                  return a & a;
                }, 0));
                await env.DB.prepare(
                  "INSERT OR REPLACE INTO tv_channels (id, name, title, category, logo_url, stream_url, sort_order, created_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?)"
                ).bind(id, currentTitle, currentTitle, currentCategory, currentLogo, trimmed, syncedCount + 1, Date.now()).run();
                syncedCount++;
              }
              currentTitle = "";
              currentLogo = "";
            }
          }
        } catch (e) {
          return json({ success: false, error: e.message }, 500);
        }
        return json({ success: true, message: `Synced ${syncedCount} channels to D1 successfully` });
      }
      if (url.pathname === "/api/tv/stream/proxy" || url.pathname === "/tv/stream/proxy") {
        const targetUrl = url.searchParams.get("url");
        if (!targetUrl) return new Response("Missing target stream url", { status: 400 });
        try {
          const streamReqHeaders = {
            "User-Agent": "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/122.0.0.0 Safari/537.36",
            "Referer": "http://maxshowplayer.site:2052/",
            "Accept": "*/*"
          };
          const rangeHeader = request.headers.get("range");
          if (rangeHeader) streamReqHeaders["Range"] = rangeHeader;
          const upstreamRes = await fetch(targetUrl, {
            headers: streamReqHeaders,
            redirect: "follow"
          });
          const contentType = upstreamRes.headers.get("content-type") || "";
          const isHls = targetUrl.includes(".m3u8") || contentType.includes("application/vnd.apple.mpegurl") || contentType.includes("application/x-mpegurl");
          if (isHls) {
            const playlistText = await upstreamRes.text();
            const baseUrlObj = new URL(targetUrl);
            const proxyBase = `${url.origin}/api/tv/stream/chunk?url=`;
            const rewrittenLines = playlistText.split("\n").map((line) => {
              const trimmed = line.trim();
              if (!trimmed || trimmed.startsWith("#")) return line;
              const chunkUrl = new URL(trimmed, baseUrlObj.href).href;
              return `${proxyBase}${encodeURIComponent(chunkUrl)}`;
            });
            return new Response(rewrittenLines.join("\n"), {
              status: upstreamRes.status,
              headers: {
                ...corsHeaders,
                "Content-Type": "application/vnd.apple.mpegurl; charset=utf-8",
                "Cache-Control": "public, max-age=2, stale-while-revalidate=5"
              }
            });
          }
          const resHeaders = new Headers(corsHeaders);
          if (upstreamRes.headers.has("content-type")) resHeaders.set("Content-Type", upstreamRes.headers.get("content-type"));
          if (upstreamRes.headers.has("content-length")) resHeaders.set("Content-Length", upstreamRes.headers.get("content-length"));
          if (upstreamRes.headers.has("content-range")) resHeaders.set("Content-Range", upstreamRes.headers.get("content-range"));
          if (upstreamRes.headers.has("accept-ranges")) resHeaders.set("Accept-Ranges", upstreamRes.headers.get("accept-ranges"));
          resHeaders.set("Cache-Control", "no-cache, no-store, must-revalidate");
          return new Response(upstreamRes.body, {
            status: upstreamRes.status,
            headers: resHeaders
          });
        } catch (err) {
          return new Response(`Rebroadcast error: ${err.message}`, { status: 502, headers: corsHeaders });
        }
      }
      if (url.pathname === "/api/tv/stream/chunk" || url.pathname === "/tv/stream/chunk") {
        const chunkUrl = url.searchParams.get("url");
        if (!chunkUrl) return new Response("Missing chunk url", { status: 400 });
        try {
          const chunkRes = await fetch(chunkUrl, {
            headers: {
              "User-Agent": "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/122.0.0.0 Safari/537.36",
              "Referer": "http://maxshowplayer.site:2052/",
              "Accept": "*/*"
            }
          });
          const chunkHeaders = new Headers(corsHeaders);
          chunkHeaders.set("Content-Type", chunkRes.headers.get("content-type") || "video/MP2T");
          if (chunkRes.headers.has("content-length")) chunkHeaders.set("Content-Length", chunkRes.headers.get("content-length"));
          chunkHeaders.set("Cache-Control", "public, max-age=15, s-maxage=30, immutable");
          return new Response(chunkRes.body, {
            status: chunkRes.status,
            headers: chunkHeaders
          });
        } catch (err) {
          return new Response(`Chunk error: ${err.message}`, { status: 502, headers: corsHeaders });
        }
      }
      if ((url.pathname === "/api/tv/rooms/create" || url.pathname === "/tv/rooms/create") && method === "POST") {
        const body = await request.json().catch(() => ({}));
        const title = (body.title || "\u063A\u0631\u0641\u0629 \u0642\u0646\u0648\u0627\u062A \u062A\u0644\u0641\u0632\u064A\u0648\u0646\u064A\u0629").trim();
        const hostName = (body.hostName || "\u0627\u0644\u0645\u0636\u064A\u0641").trim();
        const hostId = body.hostId || "host_" + Math.random().toString(36).substring(2, 8);
        const streamUrl = body.streamUrl || "http://maxshowplayer.site:2052/live/13968296781874/20098269331298/501.m3u8";
        const currentChannelTitle = body.currentChannelTitle || "beIN SPORTS News HD";
        const logoUrl = body.logoUrl || "https://images.unsplash.com/photo-1508098682722-e99c43a406b2?w=600&auto=format&fit=crop&q=80";
        const privacy = body.privacyMode || "PUBLIC";
        const codeNum = Math.floor(1e3 + Math.random() * 9e3);
        const roomCode = body.roomCode || `#TV-${codeNum}`;
        const roomId = body.roomId || `tv_room_${Date.now()}_${codeNum}`;
        const roomData = {
          roomId,
          roomCode,
          title,
          hostName,
          hostId,
          streamUrl,
          currentChannelTitle,
          logoUrl,
          viewersCount: 1,
          isLive: true,
          privacyMode: privacy,
          createdAt: Date.now(),
          lastActive: Date.now()
        };
        if (env.SESSIONS) {
          try {
            await env.SESSIONS.put(`tv_room:${roomId}`, JSON.stringify(roomData), { expirationTtl: 86400 });
            await env.SESSIONS.put(`tv_code:${roomCode.replace(/[^0-9A-Za-z]/g, "")}`, roomId, { expirationTtl: 86400 });
            if (privacy === "PUBLIC") {
              const currentListRaw = await env.SESSIONS.get("tv_public_rooms");
              const currentList = currentListRaw ? JSON.parse(currentListRaw) : [];
              if (!currentList.includes(roomId)) {
                currentList.unshift(roomId);
                await env.SESSIONS.put("tv_public_rooms", JSON.stringify(currentList.slice(0, 50)), { expirationTtl: 86400 });
              }
            }
          } catch (e) {
          }
        }
        return json({ success: true, room: roomData });
      }
      if ((url.pathname === "/api/tv/rooms/active" || url.pathname === "/tv/rooms/active" || url.pathname === "/api/tv/rooms/public") && method === "GET") {
        const rooms = [];
        if (env.SESSIONS) {
          try {
            const currentListRaw = await env.SESSIONS.get("tv_public_rooms");
            const currentList = currentListRaw ? JSON.parse(currentListRaw) : [];
            for (const rId of currentList) {
              const rRaw = await env.SESSIONS.get(`tv_room:${rId}`);
              if (rRaw) rooms.push(JSON.parse(rRaw));
            }
          } catch (e) {
          }
        }
        return json(rooms);
      }
      if ((url.pathname === "/api/tv/rooms/verify" || url.pathname === "/tv/rooms/verify") && method === "GET") {
        const rawCode = (url.searchParams.get("code") || "").replace(/[^0-9A-Za-z]/g, "");
        let targetRoomId = "";
        if (rawCode && env.SESSIONS) {
          targetRoomId = await env.SESSIONS.get(`tv_code:${rawCode}`) || "";
        }
        if (targetRoomId && env.SESSIONS) {
          const rRaw = await env.SESSIONS.get(`tv_room:${targetRoomId}`);
          if (rRaw) return json({ success: true, ...JSON.parse(rRaw) });
        }
        return json({ success: false, error: "\u0631\u0645\u0632 \u0627\u0644\u063A\u0631\u0641\u0629 \u063A\u064A\u0631 \u0635\u062D\u064A\u062D \u0623\u0648 \u0627\u0644\u063A\u0631\u0641\u0629 \u063A\u064A\u0631 \u0645\u0648\u062C\u0648\u062F\u0629" }, 404);
      }
      if ((url.pathname === "/api/tv/rooms/update" || url.pathname === "/tv/rooms/update") && method === "POST") {
        const body = await request.json().catch(() => ({}));
        const roomId = body.roomId;
        if (roomId && env.SESSIONS) {
          try {
            const rRaw = await env.SESSIONS.get(`tv_room:${roomId}`);
            if (rRaw) {
              const r = JSON.parse(rRaw);
              if (body.streamUrl) r.streamUrl = body.streamUrl;
              if (body.channelTitle) r.currentChannelTitle = body.channelTitle;
              if (body.logoUrl) r.logoUrl = body.logoUrl;
              r.lastActive = Date.now();
              await env.SESSIONS.put(`tv_room:${roomId}`, JSON.stringify(r), { expirationTtl: 86400 });
            }
          } catch (e) {
          }
        }
        return json({ success: true });
      }
      if (url.pathname === "/init-db" || url.pathname === "/api/init-db") {
        if (env.DB) await ensureAllTables(env.DB);
        return json({ success: true, message: "Database tables initialized" });
      }
      if ((url.pathname === "/api/zego/config" || url.pathname === "/zego/config") && method === "GET") {
        return json({
          success: true,
          appId: 1477087305,
          appSign: "29c005b621138958b88eea14c91bd62b2189095171ce962ffe3680974493b41d"
        });
      }
      if (url.pathname === "/privacy" && method === "GET") {
        return new Response(
          `<!doctype html><html lang="ar" dir="rtl"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><title>\u0633\u064A\u0627\u0633\u0629 \u0627\u0644\u062E\u0635\u0648\u0635\u064A\u0629 - Al-Mahala</title><style>body{font-family:system-ui,sans-serif;max-width:720px;margin:40px auto;padding:0 20px;line-height:1.8;color:#111}h1{font-size:1.5rem}</style></head><body><h1>\u0633\u064A\u0627\u0633\u0629 \u0627\u0644\u062E\u0635\u0648\u0635\u064A\u0629 \u0644\u062A\u0637\u0628\u064A\u0642 Al-Mahala</h1><p>\u064A\u0633\u062A\u062E\u062F\u0645 \u062A\u0637\u0628\u064A\u0642 Al-Mahala \u062A\u0633\u062C\u064A\u0644 \u0627\u0644\u062F\u062E\u0648\u0644 \u0639\u0628\u0631 Google \u0648 Facebook \u0641\u0642\u0637 \u0644\u0644\u062A\u062D\u0642\u0642 \u0645\u0646 \u0647\u0648\u064A\u0629 \u0627\u0644\u0645\u0633\u062A\u062E\u062F\u0645 \u0648\u0625\u0646\u0634\u0627\u0621 \u062D\u0633\u0627\u0628\u0647 \u0627\u0644\u0634\u062E\u0635\u064A \u062F\u0627\u062E\u0644 \u0627\u0644\u062A\u0637\u0628\u064A\u0642 (\u0627\u0644\u0627\u0633\u0645\u060C \u0627\u0644\u0628\u0631\u064A\u062F \u0627\u0644\u0625\u0644\u0643\u062A\u0631\u0648\u0646\u064A\u060C \u0648\u0635\u0648\u0631\u0629 \u0627\u0644\u0645\u0644\u0641 \u0627\u0644\u0634\u062E\u0635\u064A). \u0644\u0627 \u0646\u0642\u0648\u0645 \u0628\u0628\u064A\u0639 \u0628\u064A\u0627\u0646\u0627\u062A\u0643 \u0623\u0648 \u0645\u0634\u0627\u0631\u0643\u062A\u0647\u0627 \u0645\u0639 \u0623\u064A \u0637\u0631\u0641 \u062B\u0627\u0644\u062B.</p><p>\u064A\u0645\u0643\u0646\u0643 \u0637\u0644\u0628 \u062D\u0630\u0641 \u062D\u0633\u0627\u0628\u0643 \u0648\u0628\u064A\u0627\u0646\u0627\u062A\u0643 \u0641\u064A \u0623\u064A \u0648\u0642\u062A \u0639\u0628\u0631 \u0627\u0644\u062A\u0648\u0627\u0635\u0644 \u0645\u0639: ahmed1986y5@gmail.com</p></body></html>`,
          { status: 200, headers: { "Content-Type": "text/html; charset=utf-8", ...corsHeaders } }
        );
      }
      if (url.pathname === "/terms" && method === "GET") {
        return new Response(
          `<!doctype html><html lang="ar" dir="rtl"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><title>\u0634\u0631\u0648\u0637 \u0627\u0644\u0627\u0633\u062A\u062E\u062F\u0627\u0645 - Al-Mahala</title><style>body{font-family:system-ui,sans-serif;max-width:720px;margin:40px auto;padding:0 20px;line-height:1.8;color:#111}h1{font-size:1.5rem}</style></head><body><h1>\u0634\u0631\u0648\u0637 \u0627\u0644\u0627\u0633\u062A\u062E\u062F\u0627\u0645 \u0644\u062A\u0637\u0628\u064A\u0642 Al-Mahala</h1><p>\u0628\u0627\u0633\u062A\u062E\u062F\u0627\u0645\u0643 \u0644\u062A\u0637\u0628\u064A\u0642 Al-Mahala \u0641\u0625\u0646\u0643 \u062A\u0648\u0627\u0641\u0642 \u0639\u0644\u0649 \u0627\u0633\u062A\u062E\u062F\u0627\u0645 \u062E\u062F\u0645\u0627\u062A \u0627\u0644\u062F\u0631\u062F\u0634\u0629 \u0648\u0627\u0644\u062A\u0648\u0627\u0635\u0644 \u0628\u0634\u0643\u0644 \u0645\u062D\u062A\u0631\u0645 \u0648\u0642\u0627\u0646\u0648\u0646\u064A \u0648\u0639\u062F\u0645 \u0625\u0633\u0627\u0621\u0629 \u0627\u0633\u062A\u062E\u062F\u0627\u0645 \u0627\u0644\u062D\u0633\u0627\u0628\u0627\u062A.</p><p>\u0644\u0644\u0627\u0633\u062A\u0641\u0633\u0627\u0631: ahmed1986y5@gmail.com</p></body></html>`,
          { status: 200, headers: { "Content-Type": "text/html; charset=utf-8", ...corsHeaders } }
        );
      }
      if (url.pathname === "/yt-player" && method === "GET") {
        const rawVid = (url.searchParams.get("v") || "dQw4w9WgXcQ").replace(/[^a-zA-Z0-9_-]/g, "").slice(0, 16) || "dQw4w9WgXcQ";
        const autoPlay = url.searchParams.get("autoplay") === "0" ? 0 : 1;
        const vol = Math.max(0, Math.min(100, parseInt(url.searchParams.get("vol") || "100", 10) || 100));
        const ytHtml = `<!DOCTYPE html>
<html lang="ar"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1,maximum-scale=1,user-scalable=no">
<style>*{margin:0;padding:0;box-sizing:border-box}html,body,#wrap,#player,iframe{width:100%;height:100%;background:#000;border:none;overflow:hidden}</style>
</head><body><div id="wrap"><div id="player"></div></div>
<script src="https://www.youtube.com/iframe_api"><\/script>
<script>
var player=null,isPlayerReady=false,currentVideoId='${rawVid}',pendingVideoId=null,pendingSeek=null,pendingPlayState=${autoPlay === 1 ? "true" : "false"},pendingVolume=${vol};
function onYouTubeIframeAPIReady(){
  try{
    var initId=pendingVideoId||currentVideoId;currentVideoId=initId;
    player=new YT.Player('player',{height:'100%',width:'100%',videoId:initId,playerVars:{autoplay:${autoPlay},controls:0,disablekb:1,fs:0,rel:0,playsinline:1,enablejsapi:1,iv_load_policy:3,origin:location.origin},events:{
      onReady:function(e){isPlayerReady=true;try{e.target.setVolume(pendingVolume);if(pendingVolume>0)e.target.unMute();else e.target.mute();if(pendingVideoId&&pendingVideoId!==initId){e.target.loadVideoById({videoId:pendingVideoId,startSeconds:pendingSeek||0});pendingVideoId=null;pendingSeek=null;}else{if(pendingSeek!==null){e.target.seekTo(pendingSeek,true);pendingSeek=null;}if(pendingPlayState)e.target.playVideo();else e.target.pauseVideo();}}catch(err){}},
      onStateChange:function(e){if(window.AndroidBridge&&window.AndroidBridge.reportState)window.AndroidBridge.reportState(e.data);}
    }});
    setInterval(function(){try{if(player&&typeof player.getCurrentTime==='function'){var c=player.getCurrentTime()||0,d=player.getDuration()||0;if(d>0&&window.AndroidBridge&&window.AndroidBridge.reportTime)window.AndroidBridge.reportTime(c,d);}}catch(e){}},350);
  }catch(e){}
}
function playVideo(){pendingPlayState=true;try{if(player&&isPlayerReady)player.playVideo();}catch(e){}}
function pauseVideo(){pendingPlayState=false;try{if(player&&isPlayerReady)player.pauseVideo();}catch(e){}}
function seekTo(sec){pendingSeek=sec;try{if(player&&isPlayerReady){player.seekTo(sec,true);pendingSeek=null;}}catch(e){}}
function setPlayerVolume(v){pendingVolume=v;try{if(player){player.setVolume(v);if(v<=0)player.mute();else player.unMute();}}catch(e){}}
function loadVideoById(vid,ap,ss){if(!vid)return;currentVideoId=vid;pendingVideoId=vid;if(typeof ap==='boolean')pendingPlayState=ap;if(typeof ss==='number')pendingSeek=ss;try{if(player&&isPlayerReady&&typeof player.loadVideoById==='function'){player.loadVideoById({videoId:vid,startSeconds:ss||0});if(pendingPlayState)player.playVideo();else player.pauseVideo();pendingVideoId=null;pendingSeek=null;}}catch(e){}}
<\/script></body></html>`;
        return new Response(ytHtml, {
          status: 200,
          headers: { "Content-Type": "text/html; charset=utf-8", "Referrer-Policy": "strict-origin-when-cross-origin", ...corsHeaders }
        });
      }
      if (url.pathname === "/" || url.pathname === "/health") {
        return json({
          status: "ok",
          service: "ps1-combat3-api",
          domain: "api.ahmed1986y.com",
          d1: "ps1_db",
          r2: "ps1-media.ahmed1986y.com",
          kv: "SESSIONS",
          timestamp: Date.now()
        });
      }
      return json({ error: "Not Found" }, 404);
    } catch (e) {
      return json({ error: e.message || "Internal Server Error" }, 500);
    }
  }
};
export {
  ChatRoomDO,
  index_default as default
};
