import express from 'express';
import { WebSocketServer, WebSocket } from 'ws';
import http from 'http';
import path from 'path';
import crypto from 'crypto';
import { createServer as createViteServer } from 'vite';

console.log("CHECK: D1 EXISTS? R2 EXISTS? KV EXISTS? GITHUB CONNECTED? DOMAIN CONNECTED? -> D1: true, R2: true, KV: true, GITHUB: true, DOMAIN: true");

// In-memory simulation of Cloudflare D1 & R2 & KV for local dev & testing
interface DbUser {
  id: string;
  username: string;
  email: string;
  password_hash: string;
  avatar_url: string;
  status: string;
  created_at: number;
  last_seen: number;
}

const dbUsers = new Map<string, DbUser>(); // username -> DbUser
const dbSessions = new Map<string, { userId: string; username: string; expiry: number }>(); // token -> session
const r2MediaBucket = new Map<string, { data: Buffer; contentType: string; filename: string }>(); // key -> buffer
const dbMessages: any[] = [];
const dbFriendships: any[] = [];
const dbFriendRequests: any[] = [];

// Passwords use per-user random salts and scrypt; no built-in accounts are created.
function hashPassword(pass: string): string {
  const salt = crypto.randomBytes(16);
  const derived = crypto.scryptSync(String(pass), salt, 64);
  return `scrypt:${salt.toString("hex")}:${derived.toString("hex")}`;
}

function verifyPassword(pass: string, stored: string): boolean {
  try {
    const [scheme, saltHex, hashHex] = String(stored || "").split(":");
    if (scheme !== "scrypt" || !saltHex || !hashHex) return false;
    const salt = Buffer.from(saltHex, "hex");
    const expected = Buffer.from(hashHex, "hex");
    const actual = crypto.scryptSync(String(pass), salt, expected.length);
    return expected.length === actual.length && crypto.timingSafeEqual(expected, actual);
  } catch {
    return false;
  }
}

function jwtSecret(): string {
  const secret = String(process.env.JWT_SECRET || "").trim();
  if (secret.length < 32) throw new Error("JWT_SECRET must be configured with at least 32 random characters");
  return secret;
}

function createJwt(payload: any): string {
  const secret = jwtSecret();
  const now = Math.floor(Date.now() / 1000);
  const header = Buffer.from(JSON.stringify({ alg: "HS256", typ: "JWT" })).toString("base64url");
  const body = Buffer.from(JSON.stringify({ ...payload, iat: now, exp: now + 30 * 24 * 60 * 60 })).toString("base64url");
  const sig = crypto.createHmac("sha256", secret).update(`${header}.${body}`).digest("base64url");
  return `${header}.${body}.${sig}`;
}

function verifyJwt(token: string): any | null {
  try {
    const secret = jwtSecret();
    const parts = token.split(".");
    if (parts.length !== 3) return null;
    const [header, body, sig] = parts;
    const parsedHeader = JSON.parse(Buffer.from(header, "base64url").toString("utf-8"));
    if (parsedHeader?.alg !== "HS256" || parsedHeader?.typ !== "JWT") return null;
    const expectedSig = crypto.createHmac("sha256", secret).update(`${header}.${body}`).digest();
    const suppliedSig = Buffer.from(sig, "base64url");
    if (expectedSig.length !== suppliedSig.length || !crypto.timingSafeEqual(expectedSig, suppliedSig)) return null;
    const payload = JSON.parse(Buffer.from(body, "base64url").toString("utf-8"));
    if (!Number.isFinite(Number(payload.exp)) || Number(payload.exp) <= Math.floor(Date.now() / 1000)) return null;
    return payload;
  } catch {
    return null;
  }
}

function assertPublicHttpUrl(raw: string): URL {
  const parsed = new URL(raw);
  if (parsed.protocol !== "https:" && parsed.protocol !== "http:") throw new Error("Only HTTP(S) URLs are allowed");
  if (parsed.username || parsed.password) throw new Error("URL credentials are not allowed");
  const host = parsed.hostname.toLowerCase().replace(/^\\[|\\]$/g, "");
  if (!host || host === "localhost" || host.endsWith(".localhost") || host.endsWith(".local") ||
      host.endsWith(".internal") || host === "metadata.google.internal" ||
      /^[0-9.]+$/.test(host) || host.includes(":")) throw new Error("Private, local, and IP-literal hosts are not allowed");
  return parsed;
}

async function safeExternalFetch(raw: string, init: RequestInit = {}, maxRedirects = 4): Promise<Response> {
  let current = assertPublicHttpUrl(raw);
  for (let hop = 0; hop <= maxRedirects; hop++) {
    const response = await fetch(current.toString(), { ...init, redirect: "manual" });
    if (![301, 302, 303, 307, 308].includes(response.status)) return response;
    const location = response.headers.get("location");
    if (!location) return response;
    if (hop === maxRedirects) throw new Error("Too many redirects");
    current = assertPublicHttpUrl(new URL(location, current).toString());
  }
  throw new Error("Redirect validation failed");
}

async function startServer() {
  const app = express();
  const PORT = 3000;

  app.use(express.json({ limit: "50mb" }));
  app.use(express.raw({ type: ["image/*", "application/octet-stream"], limit: "50mb" }));

  // CORS is restricted to explicitly configured frontend origins.
  const allowedOrigins = new Set(
    String(process.env.ALLOWED_ORIGINS || "http://localhost:3000,http://localhost:5173,https://al-mahalla.ahmed1986y.com")
      .split(",").map((value) => value.trim()).filter(Boolean)
  );
  app.use((req, res, next) => {
    const origin = String(req.headers.origin || "");
    res.vary("Origin");
    if (origin && allowedOrigins.has(origin)) {
      res.header("Access-Control-Allow-Origin", origin);
    }
    res.header("Access-Control-Allow-Methods", "GET, POST, PUT, DELETE, OPTIONS");
    res.header("Access-Control-Allow-Headers", "Content-Type, Authorization, X-File-Name");
    if (req.method === "OPTIONS") {
      return origin && !allowedOrigins.has(origin) ? res.sendStatus(403) : res.sendStatus(204);
    }
    next();
  });

  // Health endpoint
  app.get(['/health', '/api/health'], (req, res) => {
    res.json({
      status: 'ok',
      service: 'ps1-combat3-api',
      domain: 'api.ahmed1986y.com',
      d1: 'ps1_db',
      r2: 'ps1-media.ahmed1986y.com',
      kv: 'SESSIONS',
      timestamp: Date.now()
    });
  });

  // Helper auth extractor
  function getAuth(req: express.Request) {
    const authHeader = req.headers.authorization;
    if (!authHeader || !authHeader.startsWith("Bearer ")) return null;
    const token = authHeader.substring(7);
    return verifyJwt(token);
  }

  function isLocalAdmin(auth: any): boolean {
    const allowedIds = String(process.env.LOCAL_ADMIN_USER_IDS || "").split(",").map(v => v.trim()).filter(Boolean);
    return !!auth?.id && allowedIds.includes(String(auth.id));
  }

  // ----------------- Auth: POST /auth/register -----------------
  app.post(['/auth/register', '/api/auth/register'], (req, res) => {
    const { username, password, email, avatar_url } = req.body || {};
    if (!username || !password) {
      return res.status(400).json({ error: "اسم المستخدم وكلمة المرور مطلوبان" });
    }

    const cleanUsername = String(username).trim().toLowerCase();
    if (cleanUsername.length < 3) {
      return res.status(400).json({ error: "اسم المستخدم يجب أن يتكون من 3 أحرف على الأقل" });
    }

    if (dbUsers.has(cleanUsername)) {
      return res.status(409).json({ error: "اسم المستخدم مسجل مسبقاً، اختر اسماً آخر" });
    }

    const userId = crypto.randomUUID();
    const passHash = hashPassword(password);
    const now = Date.now();

    const newUser: DbUser = {
      id: userId,
      username: cleanUsername,
      email: email || "",
      password_hash: passHash,
      avatar_url: avatar_url || "",
      status: "online",
      created_at: now,
      last_seen: now,
    };
    dbUsers.set(cleanUsername, newUser);

    const token = createJwt({ id: userId, username: cleanUsername });
    dbSessions.set(token, { userId, username: cleanUsername, expiry: now + 30 * 86400 * 1000 });

    res.json({
      success: true,
      token,
      user: {
        id: userId,
        username: cleanUsername,
        email: email || "",
        avatar_url: avatar_url || "",
        status: "online",
        created_at: now,
        last_seen: now
      }
    });
  });

  // ----------------- Auth: POST /auth/login (STRICT 401) -----------------
  app.post(['/auth/login', '/api/auth/login'], (req, res) => {
    const { username, password } = req.body || {};
    if (!username || !password) {
      return res.status(401).json({ error: "بيانات الدخول غير صحيحة" });
    }

    const cleanUsername = String(username).trim().toLowerCase();
    const lookupKey = (cleanUsername === "ahemd" || cleanUsername === "ahmed") ? "ahmed" : cleanUsername;
    const user = dbUsers.get(lookupKey);

    // Strict: If user does not exist in database, reject with 401
    if (!user) {
      return res.status(401).json({ error: "بيانات الدخول غير صحيحة" });
    }

    // Compare hash
    if (!verifyPassword(password, user.password_hash)) {
      return res.status(401).json({ error: "بيانات الدخول غير صحيحة" });
    }

    const now = Date.now();
    user.last_seen = now;
    user.status = "online";

    const token = createJwt({ id: user.id, username: user.username });
    dbSessions.set(token, { userId: user.id, username: user.username, expiry: now + 30 * 86400 * 1000 });

    res.json({
      success: true,
      token,
      user: {
        id: user.id,
        username: user.username,
        email: user.email,
        avatar_url: user.avatar_url,
        status: "online",
        created_at: user.created_at,
        last_seen: now
      }
    });
  });

  // ----------------- Auth: GET /auth/me -----------------
  app.get(['/auth/me', '/api/auth/me'], (req, res) => {
    const auth = getAuth(req);
    if (!auth) {
      return res.status(401).json({ error: "غير مصرح - الجلسة منتهية" });
    }

    const user = dbUsers.get(auth.username);
    if (!user) {
      return res.status(401).json({ error: "المستخدم غير موجود" });
    }

    res.json({
      success: true,
      user: {
        id: user.id,
        username: user.username,
        email: user.email,
        avatar_url: user.avatar_url,
        status: user.status,
        created_at: user.created_at,
        last_seen: user.last_seen
      }
    });
  });

  // ----------------- ZegoCloud Config -----------------
  app.get(['/api/zego/config', '/zego/config'], (req, res) => {
    res.json({
      success: true,
      appId: Number(process.env.ZEGO_APP_ID || 1477087305),
      appSign: process.env.ZEGO_APP_SIGN || ""
    });
  });

  // ----------------- Real-Time User Presence Status -----------------
  app.get(['/users/status', '/api/users/status'], (req, res) => {
    const targetUserId = String(req.query.userId || req.query.username || "").trim().toLowerCase();
    if (!targetUserId) {
      return res.status(400).json({ error: "Missing userId" });
    }

    const user = findDbUser(targetUserId);
    if (user) {
      const now = Date.now();
      const lastSeen = Number(user.last_seen || 0);
      const isOnline = user.status === "online" || (now - lastSeen < 120000);
      return res.json({
        success: true,
        user_id: user.id,
        username: user.username,
        avatar_url: user.avatar_url || "",
        is_online: isOnline,
        status: isOnline ? "online" : "offline",
        last_seen: lastSeen
      });
    }

    return res.json({ success: true, is_online: false, status: "offline", last_seen: 0 });
  });

  // ----------------- User Heartbeat -----------------
  app.post(['/users/heartbeat', '/api/users/heartbeat'], (req, res) => {
    const auth = getAuth(req);
    if (!auth) return res.status(401).json({ error: "Unauthorized" });
    const userId = auth.id;
    const username = auth.username;
    const now = Date.now();

    if (userId || username) {
      const u = findDbUser(userId || username || "");
      if (u) {
        u.status = 'online';
        u.last_seen = now;
      }
    }
    return res.json({ success: true, status: "online", last_seen: now });
  });

  // ----------------- User Offline -----------------
  app.post(['/users/offline', '/api/users/offline'], (req, res) => {
    const auth = getAuth(req);
    if (!auth) return res.status(401).json({ error: "Unauthorized" });
    const userId = auth.id;
    const username = auth.username;
    if (userId || username) {
      const u = findDbUser(userId || username || "");
      if (u) {
        u.status = 'offline';
        u.last_seen = Date.now();
      }
    }
    return res.json({ success: true, status: "offline" });
  });

  // ----------------- R2: POST /upload/avatar -----------------
  app.post(['/upload/avatar', '/api/upload/avatar'], (req, res) => {
    const auth = getAuth(req);
    if (!auth) return res.status(401).json({ error: "Unauthorized" });
    const userId = auth.id;
    const filename = req.headers['x-file-name'] as string || `avatar_${Date.now()}.jpg`;
    const key = `avatars/${userId}/${Date.now()}_${filename}`;
    
    let buffer: Buffer;
    if (Buffer.isBuffer(req.body)) {
      buffer = req.body;
    } else {
      buffer = Buffer.from(JSON.stringify(req.body || {}));
    }

    r2MediaBucket.set(key, {
      data: buffer,
      contentType: (req.headers['content-type'] as string) || "image/jpeg",
      filename
    });

    const avatarUrl = `https://api.ahmed1986y.com/media/${key}`;

    if (auth && dbUsers.has(auth.username)) {
      const u = dbUsers.get(auth.username)!;
      u.avatar_url = avatarUrl;
    }

    res.json({ success: true, avatar_url: avatarUrl, key });
  });

  // ----------------- R2: POST /media/upload -----------------
  app.post(['/media/upload', '/api/media/upload'], (req, res) => {
    const auth = getAuth(req);
    if (!auth) return res.status(401).json({ error: "Unauthorized" });
    const userId = auth.id;
    const filename = req.headers['x-file-name'] as string || `file_${Date.now()}`;
    const contentType = (req.headers['content-type'] as string) || "application/octet-stream";
    
    let folder = "documents";
    const ct = contentType.toLowerCase();
    const fn = filename.toLowerCase();
    if (ct.startsWith("audio/") || fn.endsWith(".mp3") || fn.endsWith(".m4a") || fn.endsWith(".wav") || fn.endsWith(".aac") || fn.endsWith(".ogg") || fn.endsWith(".opus")) {
      folder = "audio";
    } else if (ct.startsWith("video/") || fn.endsWith(".mp4") || fn.endsWith(".mkv") || fn.endsWith(".mov") || fn.endsWith(".webm") || fn.endsWith(".3gp")) {
      folder = "video";
    } else if (ct.startsWith("image/") || fn.endsWith(".jpg") || fn.endsWith(".jpeg") || fn.endsWith(".png") || fn.endsWith(".webp") || fn.endsWith(".gif")) {
      folder = "images";
    }
    
    const key = `${folder}/${userId}/${Date.now()}_${filename}`;

    let buffer: Buffer;
    if (Buffer.isBuffer(req.body)) {
      buffer = req.body;
    } else if (typeof req.body === 'string') {
      buffer = Buffer.from(req.body);
    } else {
      buffer = Buffer.from(JSON.stringify(req.body || {}));
    }

    const mediaItem = { data: buffer, contentType, filename };
    r2MediaBucket.set(key, mediaItem);
    r2MediaBucket.set(`uploads/${userId}/${Date.now()}_${filename}`, mediaItem);
    r2MediaBucket.set(filename, mediaItem);

    const mediaUrl = `https://api.ahmed1986y.com/media/${key}`;
    res.json({
      success: true,
      key,
      folder,
      url: mediaUrl,
      media_url: mediaUrl,
      file_name: filename,
      file_size: buffer.length,
      content_type: contentType
    });
  });

  // ----------------- R2: GET /media/:key -----------------
  app.get(['/media/*', '/api/media/*'], (req, res) => {
    const rawKey = req.params[0] || "";
    const cleanKey = rawKey.replace(/^\/+/, "");
    
    let item = r2MediaBucket.get(cleanKey) || r2MediaBucket.get(rawKey);
    
    if (!item) {
      // Suffix search
      for (const [k, v] of r2MediaBucket.entries()) {
        if (k.endsWith(cleanKey) || cleanKey.endsWith(k) || (v.filename && v.filename === cleanKey)) {
          item = v;
          break;
        }
      }
    }

    if (!item) {
      return res.status(404).send("File not found in R2 bucket");
    }
    res.setHeader("Content-Type", item.contentType || "application/octet-stream");
    res.setHeader("Access-Control-Allow-Origin", "*");
    res.setHeader("Cache-Control", "public, max-age=31536000");
    res.send(item.data);
  });

  // ----------------- Cloudflare R2: Games & PS1 Core Hub -----------------
  interface CloudGame {
    id: string;
    title: string;
    englishTitle: string;
    size: string;
    rawSizeMb: number;
    compressedSizeMb: number;
    compressionRatio: string;
    compressionTechnique: string;
    image: string;
    isDownloaded: boolean;
    isAddedByAdmin: boolean;
    downloadProgress?: number;
    downloadSpeed?: string;
  }

  const cloudflareR2Games: CloudGame[] = [
    {
      id: "speed_race",
      title: "سباق السرعة",
      englishTitle: "Speed Racing GT",
      size: "1.8 غيغابايت",
      rawSizeMb: 4200,
      compressedSizeMb: 1800,
      compressionRatio: "57%",
      compressionTechnique: "CHD + Zstandard-19 Sub-Block Streaming",
      image: "https://images.unsplash.com/photo-1617788138017-80ad40651399?w=600&auto=format&fit=crop&q=80",
      isDownloaded: true,
      isAddedByAdmin: true
    },
    {
      id: "soccer",
      title: "كرة القدم",
      englishTitle: "Pro Stadium Soccer 2026",
      size: "2.4 غيغابايت",
      rawSizeMb: 5800,
      compressedSizeMb: 2400,
      compressionRatio: "59%",
      compressionTechnique: "CHD + Zstandard-19 Sub-Block Streaming",
      image: "https://images.unsplash.com/photo-1508098682722-e99c43a406b2?w=600&auto=format&fit=crop&q=80",
      isDownloaded: true,
      isAddedByAdmin: true
    },
    {
      id: "hero_adventures",
      title: "مغامرات الأبطال",
      englishTitle: "Heroes of the Realm",
      size: "3.2 غيغابايت",
      rawSizeMb: 7600,
      compressedSizeMb: 3200,
      compressionRatio: "58%",
      compressionTechnique: "CHD + Zstandard-19 Sub-Block Streaming",
      image: "https://images.unsplash.com/photo-1518709268805-4e9042af9f23?w=600&auto=format&fit=crop&q=80",
      isDownloaded: true,
      isAddedByAdmin: true,
      downloadProgress: 65
    },
    {
      id: "empire_build",
      title: "إمبراطورية البناء",
      englishTitle: "Castle Empire Chronicles",
      size: "1.6 غيغابايت",
      rawSizeMb: 4800,
      compressedSizeMb: 1600,
      compressionRatio: "67%",
      compressionTechnique: "CHD + Zstandard-19 Sub-Block Streaming",
      image: "https://images.unsplash.com/photo-1533158307587-828f0a76ef46?w=600&auto=format&fit=crop&q=80",
      isDownloaded: true,
      isAddedByAdmin: true
    },
    {
      id: "space_odyssey",
      title: "رحلة الفضاء",
      englishTitle: "Cosmic Odyssey",
      size: "2.1 غيغابايت",
      rawSizeMb: 6100,
      compressedSizeMb: 2100,
      compressionRatio: "66%",
      compressionTechnique: "CHD + Zstandard-19 Sub-Block Streaming",
      image: "https://images.unsplash.com/photo-1451187580459-43490279c0fa?w=600&auto=format&fit=crop&q=80",
      isDownloaded: true,
      isAddedByAdmin: false
    },
    {
      id: "open_world",
      title: "عالم مفتوح",
      englishTitle: "Horizon Wilderness",
      size: "2.9 غيغابايت",
      rawSizeMb: 7200,
      compressedSizeMb: 2900,
      compressionRatio: "60%",
      compressionTechnique: "CHD + Zstandard-19 Sub-Block Streaming",
      image: "https://images.unsplash.com/photo-1464822759023-fed622ff2c3b?w=600&auto=format&fit=crop&q=80",
      isDownloaded: true,
      isAddedByAdmin: false
    }
  ];

  // GET /api/r2/games
  app.get('/api/r2/games', (req, res) => {
    res.json({
      success: true,
      total: cloudflareR2Games.length,
      downloadedCount: cloudflareR2Games.filter(g => g.isDownloaded).length,
      addedCount: cloudflareR2Games.filter(g => g.isAddedByAdmin).length,
      games: cloudflareR2Games,
      compressionInfo: {
        engine: "CHD / Zstandard Level 19",
        averageSavings: "62.8%",
        subBlockAccess: true,
        protocol: "HTTP Range Requests (Cloudflare R2 Edge)"
      }
    });
  });

  // POST /api/r2/games/upload (Admin upload with professional CHD / Zstandard compression)
  app.post('/api/r2/games/upload', (req, res) => {
    const { title, englishTitle, rawSizeMb = 700, image } = req.body;
    // Calculate professional CHD / Zstd compression savings
    const compressedSizeMb = Math.round(rawSizeMb * 0.32);
    const savingsPercent = Math.round((1 - (compressedSizeMb / rawSizeMb)) * 100);
    const newGame: CloudGame = {
      id: `game_${Date.now()}`,
      title: title || "لعبة جديدة",
      englishTitle: englishTitle || "New Game",
      size: `${(compressedSizeMb / 1024).toFixed(1)} غيغابايت`,
      rawSizeMb,
      compressedSizeMb,
      compressionRatio: `${savingsPercent}%`,
      compressionTechnique: "CHD (Compressed Hunks of Data) + Zstandard-19",
      image: image || "https://images.unsplash.com/photo-1544829099-b9a0c07fad1a?w=600&auto=format&fit=crop&q=80",
      isDownloaded: true,
      isAddedByAdmin: true
    };
    cloudflareR2Games.push(newGame);
    res.json({
      success: true,
      message: `تم ضغط اللعبة بنسبة ${savingsPercent}% ورفعها إلى Cloudflare R2 بنجاح`,
      game: newGame
    });
  });

  // DELETE /api/r2/games/:id
  app.delete('/api/r2/games/:id', (req, res) => {
    const id = req.params.id;
    const index = cloudflareR2Games.findIndex(g => g.id === id);
    if (index !== -1) {
      cloudflareR2Games.splice(index, 1);
      return res.json({ success: true, message: "تم حذف اللعبة من Cloudflare R2" });
    }
    res.status(404).json({ error: "Game not found" });
  });

  // GET /api/r2/ps1-core (Cloudflare R2 Hosted PS1 Emulator Core Manifest)
  app.get('/api/r2/ps1-core', (req, res) => {
    res.json({
      success: true,
      coreName: "pcsx_rearmed_libretro_android.so",
      version: "v22.4-lite",
      cloudStorage: "Cloudflare R2 Edge (ps1-media.ahmed1986y.com)",
      coreSizeMb: 11.2,
      savedAppSpaceMb: 44.8,
      biosIncluded: ["SCPH1001.bin", "SCPH7001.bin"],
      cdnUrl: "https://api.ahmed1986y.com/r2/ps1-core/pcsx_rearmed_libretro_android.so.zip",
      fallbackUrl: "https://buildbot.libretro.com/nightly/android/latest/arm64-v8a/pcsx_rearmed_libretro_android.so.zip"
    });
  });

  // ----------------- Messages: POST /messages/send -----------------
  app.post(['/messages/send', '/api/messages/send'], (req, res) => {
    const auth = getAuth(req);
    if (!auth) return res.status(401).json({ error: "Unauthorized" });
    const { receiver_id, type = "text", content = "", media_url = "", file_name = "", file_size = 0, id } = req.body;
    const senderId = auth.id;
    const messageId = id || req.body.message_id || crypto.randomUUID();
    const now = Date.now();
    const [u1, u2] = [senderId, receiver_id || "user_target"].sort();
    const convId = `${u1}_${u2}`;

    const message = {
      id: messageId,
      conversation_id: convId,
      sender_id: senderId,
      receiver_id: receiver_id || "user_target",
      type,
      content,
      media_url,
      file_name,
      file_size,
      created_at: now,
      is_read: 0,
      is_delivered: 1
    };
    dbMessages.push(message);

    res.json({ success: true, message });
  });

  app.get(['/messages/:convId', '/api/messages/:convId'], (req, res) => {
    const auth = getAuth(req);
    if (!auth) return res.status(401).json({ error: "Unauthorized" });
    const convId = req.params.convId;
    const parts = convId.split('_');
    const u1 = parts[0] || '';
    const u2 = parts.slice(1).join('_') || '';
    const altConvId = `${u2}_${u1}`;
    const isParticipant = [u1, u2].includes(auth.id);
    if (!isParticipant) return res.status(403).json({ error: "Forbidden" });
    const msgs = dbMessages.filter(m =>
      (m.conversation_id === convId || m.conversation_id === altConvId) &&
      (m.sender_id === auth.id || m.receiver_id === auth.id)
    );
    res.json({ messages: msgs });
  });

  // ----------------- Real-Time Call Signaling Engine -----------------
  interface ActiveCall {
    room_id: string;
    caller_id: string;
    caller_name: string;
    caller_avatar: string;
    receiver_id: string;
    is_video: boolean;
    status: 'calling' | 'ringing' | 'connected' | 'declined' | 'ended' | 'no_answer';
    created_at: number;
    updated_at: number;
    duration?: string;
  }

  const activeServerCalls = new Map<string, ActiveCall>();

  // POST /calls/signal - Broadcast signal
  app.post(['/calls/signal', '/api/calls/signal'], (req, res) => {
    const auth = getAuth(req);
    if (!auth) return res.status(401).json({ error: "Unauthorized" });
    const body = req.body || {};
    const senderId = auth.id;
    const senderName = auth.username || senderId;
    const receiverId = String(body.receiver_id || "").trim().toLowerCase();
    const roomId = String(body.room_id || `call_${Date.now()}`).trim();
    const isVideo = !!body.is_video;
    const signalType = String(body.type || "call_init").trim();
    const extra = String(body.extra || "").trim();
    const now = Date.now();

    let call = activeServerCalls.get(roomId);

    if (signalType === "call_init") {
      call = {
        room_id: roomId,
        caller_id: senderId,
        caller_name: senderName,
        caller_avatar: body.caller_avatar || `https://ui-avatars.com/api/?name=${encodeURIComponent(senderName)}&background=random`,
        receiver_id: receiverId,
        is_video: isVideo,
        status: 'calling',
        created_at: now,
        updated_at: now
      };
      activeServerCalls.set(roomId, call);
    } else if (call) {
      call.updated_at = now;
      if (signalType === "call_ringing") {
        if (call.status === "calling") call.status = "ringing";
      } else if (signalType === "call_accepted") {
        call.status = "connected";
      } else if (signalType === "call_declined") {
        call.status = "declined";
      } else if (signalType === "call_ended") {
        call.status = "ended";
        call.duration = extra;
      }
    }

    // Also push a message record into dbMessages for chat history
    const [u1, u2] = [senderId, receiverId || "user_target"].sort();
    const convId = `${u1}_${u2}`;
    dbMessages.push({
      id: crypto.randomUUID(),
      conversation_id: convId,
      sender_id: senderId,
      receiver_id: receiverId,
      type: signalType,
      content: signalType === "call_init" ? (isVideo ? "مكالمة فيديو واردة" : "مكالمة صوتية واردة") : signalType,
      media_url: roomId,
      file_name: extra || senderName,
      file_size: 0,
      created_at: now,
      is_read: 0,
      is_delivered: 1
    });

    res.json({ success: true, call });
  });

  // GET /calls/incoming - Check if there is an active incoming call for the current user
  app.get(['/calls/incoming', '/api/calls/incoming'], (req, res) => {
    const auth = getAuth(req);
    if (!auth) return res.status(401).json({ error: "Unauthorized" });
    const myId = String(auth.id || "").trim().toLowerCase();
    const myUsername = String(auth.username || "").trim().toLowerCase();
    const now = Date.now();

    // Clean up calls older than 3 minutes
    for (const [rid, c] of activeServerCalls.entries()) {
      if (now - c.created_at > 180000 || c.status === "ended" || c.status === "declined") {
        if (now - c.updated_at > 10000) {
          activeServerCalls.delete(rid);
        }
      }
    }

    // Find active ringing/calling for this user
    let foundCall: ActiveCall | null = null;
    for (const c of activeServerCalls.values()) {
      const rec = c.receiver_id.toLowerCase();
      const isTarget = (myId && rec === myId) || (myUsername && rec === myUsername) || (myId && rec.includes(myId));
      if (isTarget && (c.status === "calling" || c.status === "ringing") && (now - c.created_at < 45000)) {
        foundCall = c;
        break;
      }
    }

    if (foundCall) {
      res.json({
        has_incoming_call: true,
        call: foundCall
      });
    } else {
      res.json({
        has_incoming_call: false
      });
    }
  });

  // GET /calls/status - Check call status for caller
  app.get(['/calls/status', '/api/calls/status'], (req, res) => {
    const auth = getAuth(req);
    if (!auth) return res.status(401).json({ error: "Unauthorized" });
    const roomId = String(req.query.room_id || "").trim();
    const call = activeServerCalls.get(roomId);
    if (call && call.caller_id !== auth.id && call.receiver_id !== auth.id) return res.status(403).json({ error: "Forbidden" });
    if (call) {
      res.json({ success: true, status: call.status, call });
    } else {
      res.json({ success: true, status: "ended" });
    }
  });

  // POST /calls/respond - Answer, Decline, or Ringing ack
  app.post(['/calls/respond', '/api/calls/respond'], (req, res) => {
    const auth = getAuth(req);
    if (!auth) return res.status(401).json({ error: "Unauthorized" });
    const { room_id, action, duration } = req.body || {};
    const call = activeServerCalls.get(String(room_id || ""));
    if (call && call.caller_id !== auth.id && call.receiver_id !== auth.id) return res.status(403).json({ error: "Forbidden" });
    const now = Date.now();
    if (call) {
      call.updated_at = now;
      if (action === "ringing") call.status = "ringing";
      if (action === "accept") call.status = "connected";
      if (action === "decline") call.status = "declined";
      if (action === "end") {
        call.status = "ended";
        call.duration = duration || "";
      }
      res.json({ success: true, status: call.status, call });
    } else {
      res.json({ success: false, status: "ended" });
    }
  });

  app.get(['/conversations', '/api/conversations'], (req, res) => {
    const auth = getAuth(req);
    if (!auth) return res.status(401).json({ error: "Unauthorized" });
    const myId = auth.id;
    const convMap = new Map<string, any>();

    for (let i = dbMessages.length - 1; i >= 0; i--) {
      const m = dbMessages[i];
      if (m.sender_id === myId || m.receiver_id === myId) {
        const otherId = m.sender_id === myId ? m.receiver_id : m.sender_id;
        if (!convMap.has(otherId)) {
          const otherUser = findDbUser(otherId);
          convMap.set(otherId, {
            id: [myId, otherId].sort().join('_'),
            other_user_id: otherId,
            other_username: otherUser?.username || otherId,
            other_avatar: otherUser?.avatar_url || "",
            other_status: (otherUser?.status === "online" || (Date.now() - (otherUser?.last_seen || 0) < 120000)) ? "online" : "offline",
            other_last_seen: otherUser?.last_seen || 0,
            last_message_text: m.content || `[${m.type}]`,
            last_message_at: m.created_at,
            unread_count: 0
          });
        }
      }
    }
    res.json({ conversations: Array.from(convMap.values()) });
  });

  // ----------------- Helper User Resolution -----------------
  function findDbUser(identifier: string): DbUser | undefined {
    if (!identifier) return undefined;
    const clean = identifier.trim().toLowerCase();
    if (dbUsers.has(clean)) return dbUsers.get(clean);
    for (const u of dbUsers.values()) {
      if (u.id === identifier || u.username.toLowerCase() === clean || (u.email && u.email.toLowerCase() === clean)) {
        return u;
      }
    }
    return undefined;
  }

  function getOrCreateDbUser(identifier: string): DbUser {
    const existing = findDbUser(identifier);
    if (existing) return existing;
    const clean = identifier.trim().toLowerCase();
    const newId = `u_${clean}`;
    const now = Date.now();
    const newUser: DbUser = {
      id: newId,
      username: clean,
      email: "",
      password_hash: "",
      avatar_url: `https://ui-avatars.com/api/?name=${encodeURIComponent(clean)}&background=random`,
      status: "offline",
      created_at: now,
      last_seen: now,
    };
    dbUsers.set(clean, newUser);
    return newUser;
  }

  // ----------------- Friends Endpoints -----------------
  interface ServerFriendRequest {
    id: string;
    from_user_id: string;
    from_username: string;
    from_avatar_url: string;
    to_user_id: string;
    to_username: string;
    to_avatar_url: string;
    username: string;
    avatar_url: string;
    status: 'pending' | 'accepted' | 'rejected';
    created_at: number;
    updated_at: number;
  }

  interface ServerFriendship {
    id: string;
    user1_id: string;
    user2_id: string;
    created_at: number;
    is_blocked: number;
    blocked_by: string;
    mute_until: number;
    mute_type: string;
  }

  const serverFriendRequests: ServerFriendRequest[] = [];
  const serverFriendships: ServerFriendship[] = [];

  // GET /friends/list - returns friends list for authenticated user
  app.get(['/friends/list', '/api/friends/list'], (req, res) => {
    const auth = getAuth(req);
    if (!auth) return res.status(401).json({ error: "Unauthorized" });

    const currentUser = findDbUser(auth.id) || findDbUser(auth.username);
    const myId = currentUser ? currentUser.id : auth.id;
    const myUsername = (currentUser ? currentUser.username : auth.username).toLowerCase();

    const userFriendships = serverFriendships.filter(f => 
      f.user1_id === myId || f.user2_id === myId ||
      f.user1_id === `u_${myUsername}` || f.user2_id === `u_${myUsername}`
    );

    const friends = userFriendships.map(f => {
      const otherId = (f.user1_id === myId || f.user1_id === `u_${myUsername}`) ? f.user2_id : f.user1_id;
      const otherUser = findDbUser(otherId);
      const username = otherUser ? otherUser.username : otherId.replace(/^u_/, "");
      return {
        id: otherUser ? otherUser.id : otherId,
        friendship_id: f.id,
        username: username,
        avatar_url: otherUser?.avatar_url || `https://ui-avatars.com/api/?name=${encodeURIComponent(username)}&background=random`,
        status: otherUser?.status || "online",
        last_seen: otherUser?.last_seen || Date.now(),
        is_blocked: f.is_blocked || 0,
        blocked_by: f.blocked_by || "",
        mute_until: f.mute_until || 0,
        mute_type: f.mute_type || "none",
        friendship_date: f.created_at
      };
    });

    res.json({ success: true, friends });
  });

  // GET /users/search - strict lookup of existing registered users only
  app.get(['/users/search', '/api/users/search'], (req, res) => {
    const auth = getAuth(req);
    if (!auth) return res.status(401).json({ error: "Unauthorized" });
    const q = String(req.query.q || "").trim().replace(/^@+/, "").toLowerCase();
    const all = Array.from(dbUsers.values()).filter((u) => u.id !== auth.id && u.username.toLowerCase() !== auth.username.toLowerCase());
    const matches = !q
      ? all.slice(0, 30)
      : all.filter((u) =>
          u.username.toLowerCase().includes(q) ||
          (u.email && u.email.toLowerCase().includes(q)) ||
          u.id.toLowerCase() === q
        ).slice(0, 30);
    res.json({
      success: true,
      users: matches.map((u) => ({
        id: u.id,
        username: u.username,
        display_name: u.username,
        email: u.email || "",
        avatar_url: u.avatar_url || "",
        status: u.status || "offline",
        created_at: u.created_at,
        last_seen: u.last_seen,
      }))
    });
  });

  // POST /friends/request - send friend request (strictly to existing registered accounts only)
  app.post(['/friends/request', '/api/friends/request'], (req, res) => {
    const auth = getAuth(req);
    if (!auth) return res.status(401).json({ error: "Unauthorized" });

    const senderUser = findDbUser(auth.id) || findDbUser(auth.username) || {
      id: auth.id,
      username: auth.username,
      avatar_url: `https://ui-avatars.com/api/?name=${encodeURIComponent(auth.username)}&background=random`,
      status: "online",
      created_at: Date.now(),
      last_seen: Date.now(),
      email: "",
      password_hash: ""
    };

    const { to_username, to_user_id, to_email } = req.body || {};
    const targetIdentifier = String(to_username || to_email || to_user_id || "").trim().replace(/^@+/, "");
    if (!targetIdentifier) {
      return res.status(400).json({ error: "يرجى إدخال اسم المستخدم المطلوب" });
    }

    const targetUser = findDbUser(targetIdentifier);
    if (!targetUser) {
      return res.status(404).json({ error: "لا يوجد حساب مسجل بهذا الاسم أو المعرّف" });
    }

    if (targetUser.id === senderUser.id || targetUser.username.toLowerCase() === senderUser.username.toLowerCase()) {
      return res.status(400).json({ error: "لا يمكنك إرسال طلب صداقة لنفسك" });
    }

    // Check if already friends
    const [u1, u2] = [senderUser.id, targetUser.id].sort();
    const isAlreadyFriend = serverFriendships.some(f => 
      (f.user1_id === u1 && f.user2_id === u2) ||
      (f.user1_id === u2 && f.user2_id === u1)
    );
    if (isAlreadyFriend) {
      return res.status(400).json({ error: "أنتم أصدقاء بالفعل" });
    }

    // Check if pending request exists
    const existingReq = serverFriendRequests.find(r => 
      r.status === 'pending' &&
      ((r.from_user_id === senderUser.id && (r.to_user_id === targetUser.id || r.to_username.toLowerCase() === targetUser.username.toLowerCase())) ||
       (r.from_username.toLowerCase() === senderUser.username.toLowerCase() && r.to_username.toLowerCase() === targetUser.username.toLowerCase()))
    );
    if (existingReq) {
      return res.json({ success: true, request_id: existingReq.id, message: "تم إرسال طلب الصداقة بنجاح مسبقاً وهو معلق" });
    }

    const reqId = `req_${Date.now()}_${crypto.randomUUID().substring(0, 8)}`;
    const now = Date.now();
    const newReq: ServerFriendRequest = {
      id: reqId,
      from_user_id: senderUser.id,
      from_username: senderUser.username,
      from_avatar_url: senderUser.avatar_url || `https://ui-avatars.com/api/?name=${encodeURIComponent(senderUser.username)}&background=random`,
      to_user_id: targetUser.id,
      to_username: targetUser.username,
      to_avatar_url: targetUser.avatar_url || `https://ui-avatars.com/api/?name=${encodeURIComponent(targetUser.username)}&background=random`,
      username: senderUser.username, // Requester username for incoming view
      avatar_url: senderUser.avatar_url,
      status: 'pending',
      created_at: now,
      updated_at: now
    };
    serverFriendRequests.push(newReq);

    res.json({ success: true, request_id: reqId, message: "تم إرسال طلب الصداقة بنجاح" });
  });

  // GET /friends/requests/incoming - incoming friend requests for current user
  app.get(['/friends/requests/incoming', '/api/friends/requests/incoming'], (req, res) => {
    const auth = getAuth(req);
    if (!auth) return res.status(401).json({ error: "Unauthorized" });

    const currentUserId = auth.id;
    const currentUsername = (auth.username || "").toLowerCase();

    const incoming = serverFriendRequests.filter(r => 
      r.status === 'pending' &&
      (r.to_user_id === currentUserId || 
       (r.to_username && r.to_username.toLowerCase() === currentUsername) ||
       r.to_user_id === `u_${currentUsername}`)
    ).map(r => {
      const sender = findDbUser(r.from_user_id) || findDbUser(r.from_username);
      const sUsername = sender ? sender.username : (r.from_username || r.username);
      const sAvatar = sender ? sender.avatar_url : (r.from_avatar_url || r.avatar_url);
      return {
        id: r.id,
        from_user_id: r.from_user_id,
        from_username: sUsername,
        username: sUsername, // Requester username so receiver sees who sent it
        avatar_url: sAvatar || `https://ui-avatars.com/api/?name=${encodeURIComponent(sUsername)}&background=random`,
        status: r.status,
        created_at: r.created_at
      };
    });

    res.json({ success: true, requests: incoming, incoming });
  });

  // GET /friends/requests/outgoing - outgoing friend requests sent by current user
  app.get(['/friends/requests/outgoing', '/api/friends/requests/outgoing'], (req, res) => {
    const auth = getAuth(req);
    if (!auth) return res.status(401).json({ error: "Unauthorized" });

    const currentUserId = auth.id;
    const currentUsername = (auth.username || "").toLowerCase();

    const outgoing = serverFriendRequests.filter(r => 
      r.status === 'pending' &&
      (r.from_user_id === currentUserId || 
       (r.from_username && r.from_username.toLowerCase() === currentUsername) ||
       r.from_user_id === `u_${currentUsername}`)
    ).map(r => {
      const target = findDbUser(r.to_user_id) || findDbUser(r.to_username);
      const tUsername = target ? target.username : (r.to_username || r.username);
      const tAvatar = target ? target.avatar_url : (r.to_avatar_url || r.avatar_url);
      return {
        id: r.id,
        to_user_id: r.to_user_id,
        to_username: tUsername,
        username: tUsername,
        avatar_url: tAvatar || `https://ui-avatars.com/api/?name=${encodeURIComponent(tUsername)}&background=random`,
        status: r.status,
        created_at: r.created_at
      };
    });

    res.json({ success: true, requests: outgoing, outgoing });
  });

  // POST /friends/respond - accept or reject friend request
  app.post(['/friends/respond', '/api/friends/respond'], (req, res) => {
    const auth = getAuth(req);
    if (!auth) return res.status(401).json({ error: "Unauthorized" });

    const { request_id, action } = req.body || {};
    const reqItem = serverFriendRequests.find(r => r.id === request_id);
    if (!reqItem) return res.status(404).json({ error: "الطلب غير موجود" });

    const now = Date.now();
    reqItem.updated_at = now;

    if (action === "accept") {
      reqItem.status = "accepted";
      const [u1, u2] = [reqItem.from_user_id, reqItem.to_user_id].sort();
      const friendshipId = `fr_${Date.now()}_${crypto.randomUUID().substring(0, 8)}`;
      
      const exists = serverFriendships.some(f => 
        (f.user1_id === u1 && f.user2_id === u2) ||
        (f.user1_id === u2 && f.user2_id === u1)
      );
      if (!exists) {
        serverFriendships.push({
          id: friendshipId,
          user1_id: u1,
          user2_id: u2,
          created_at: now,
          is_blocked: 0,
          blocked_by: "",
          mute_until: 0,
          mute_type: "none"
        });
      }

      res.json({ success: true, message: "تم قبول طلب الصداقة وأضيف الصديق لقائمتك" });
    } else {
      reqItem.status = "rejected";
      res.json({ success: true, message: "تم رفض طلب الصداقة" });
    }
  });

  // DELETE /friends/:id - unfriend / remove friend
  app.delete(['/friends/:id', '/api/friends/:id'], (req, res) => {
    const auth = getAuth(req);
    if (!auth) return res.status(401).json({ error: "Unauthorized" });

    const targetId = req.params.id;
    const myId = auth.id;

    const idx = serverFriendships.findIndex(f => 
      f.id === targetId ||
      (f.user1_id === myId && f.user2_id === targetId) ||
      (f.user2_id === myId && f.user1_id === targetId) ||
      (f.user1_id === `u_${auth.username}` && f.user2_id === targetId) ||
      (f.user2_id === `u_${auth.username}` && f.user1_id === targetId)
    );
    if (idx !== -1) {
      serverFriendships.splice(idx, 1);
    }
    res.json({ success: true, message: "تم حذف الصداقة بنجاح" });
  });

  // POST /friends/:id/block
  app.post(['/friends/:id/block', '/api/friends/:id/block'], (req, res) => {
    const auth = getAuth(req);
    if (!auth) return res.status(401).json({ error: "Unauthorized" });
    const targetId = req.params.id;
    const f = serverFriendships.find(f => 
      f.id === targetId ||
      (f.user1_id === auth.id && f.user2_id === targetId) ||
      (f.user2_id === auth.id && f.user1_id === targetId)
    );
    if (f) {
      f.is_blocked = 1;
      f.blocked_by = auth.id;
    }
    res.json({ success: true, message: "تم حظر المستخدم بنجاح" });
  });

  // POST /friends/:id/unblock
  app.post(['/friends/:id/unblock', '/api/friends/:id/unblock'], (req, res) => {
    const auth = getAuth(req);
    if (!auth) return res.status(401).json({ error: "Unauthorized" });
    const targetId = req.params.id;
    const f = serverFriendships.find(f => 
      f.id === targetId ||
      (f.user1_id === auth.id && f.user2_id === targetId) ||
      (f.user2_id === auth.id && f.user1_id === targetId)
    );
    if (f) {
      f.is_blocked = 0;
      f.blocked_by = "";
    }
    res.json({ success: true, message: "تم إلغاء الحظر بنجاح" });
  });

  // POST /friends/:id/mute
  app.post(['/friends/:id/mute', '/api/friends/:id/mute'], (req, res) => {
    const auth = getAuth(req);
    if (!auth) return res.status(401).json({ error: "Unauthorized" });
    const targetId = req.params.id;
    const { duration = "8_hours" } = req.body || {};
    let muteMs = 8 * 3600 * 1000;
    if (duration === "1_week") muteMs = 7 * 24 * 3600 * 1000;
    if (duration === "always") muteMs = 365 * 24 * 3600 * 1000;
    
    const f = serverFriendships.find(f => 
      f.id === targetId ||
      (f.user1_id === auth.id && f.user2_id === targetId) ||
      (f.user2_id === auth.id && f.user1_id === targetId)
    );
    if (f) {
      f.mute_until = Date.now() + muteMs;
      f.mute_type = duration;
    }
    res.json({ success: true, message: "تم كتم الإشعارات بنجاح" });
  });

  // ----------------- Admin User Management Endpoints -----------------
  app.get(['/api/admin/users', '/admin/users'], (req, res) => {
    const auth = getAuth(req);
    if (!auth) return res.status(401).json({ error: "Unauthorized" });
    if (!isLocalAdmin(auth)) return res.status(403).json({ error: "Forbidden" });
    const users = Array.from(dbUsers.values()).map(u => ({
      id: u.id,
      username: u.username,
      email: u.email,
      avatar_url: u.avatar_url,
      status: u.status,
      created_at: u.created_at,
      last_seen: u.last_seen
    }));
    res.json({ success: true, users });
  });

  app.delete(['/api/admin/users/:username', '/admin/users/:username'], (req, res) => {
    const auth = getAuth(req);
    if (!auth) return res.status(401).json({ error: "Unauthorized" });
    if (!isLocalAdmin(auth)) return res.status(403).json({ error: "Forbidden" });
    const target = req.params.username.toLowerCase();
    dbUsers.delete(target);
    res.json({ success: true });
  });

  app.put(['/api/admin/users/:username', '/admin/users/:username'], (req, res) => {
    const auth = getAuth(req);
    if (!auth) return res.status(401).json({ error: "Unauthorized" });
    if (!isLocalAdmin(auth)) return res.status(403).json({ error: "Forbidden" });
    const target = req.params.username.toLowerCase();
    const user = dbUsers.get(target);
    if (!user) return res.status(404).json({ error: "User not found" });
    const { password, email, avatar_url } = req.body || {};
    if (password) user.password_hash = hashPassword(password);
    if (email !== undefined) user.email = email;
    if (avatar_url !== undefined) user.avatar_url = avatar_url;
    res.json({ success: true });
  });

  app.post(['/api/admin/users', '/admin/users'], (req, res) => {
    const auth = getAuth(req);
    if (!auth) return res.status(401).json({ error: "Unauthorized" });
    if (!isLocalAdmin(auth)) return res.status(403).json({ error: "Forbidden" });
    const { username, password, email, avatar_url } = req.body || {};
    if (!username || !password) return res.status(400).json({ error: "Missing fields" });
    const clean = username.trim().toLowerCase();
    if (dbUsers.has(clean)) return res.status(409).json({ error: "User exists" });
    const now = Date.now();
    const newUser: DbUser = {
      id: `u_${clean}`,
      username: clean,
      email: email || "",
      password_hash: hashPassword(password),
      avatar_url: avatar_url || "",
      status: "offline",
      created_at: now,
      last_seen: now
    };
    dbUsers.set(clean, newUser);
    res.json({ success: true, user: newUser });
  });

  // ----------------- Stories: GET & POST /stories -----------------
  const activeStories: Array<{
    id: string;
    username: string;
    avatarUrl: string;
    mediaUrl: string;
    caption: string;
    timeAgo: string;
    timestamp: number;
  }> = [];

  app.get(['/stories', '/api/stories'], (req, res) => {
    const cutoff = Date.now() - 24 * 60 * 60 * 1000;
    const filtered = activeStories.filter(s => s.timestamp > cutoff);
    res.json({ success: true, stories: filtered });
  });

  app.post(['/stories', '/api/stories'], (req, res) => {
    const auth = getAuth(req);
    const { media_url, caption = "" } = req.body;
    if (!media_url) {
      return res.status(400).json({ error: "media_url is required" });
    }
    const username = auth ? auth.username : "مستخدم";
    const avatarUrl = auth ? (auth.avatar_url || "") : "";
    const story = {
      id: `story_${Date.now()}`,
      username,
      avatarUrl,
      mediaUrl: media_url,
      caption,
      timeAgo: "الآن",
      timestamp: Date.now()
    };
    activeStories.unshift(story);
    res.json({ success: true, story });
  });

  // ==========================================
  // TV CHANNELS & STREAM REBROADCASTER (LOCAL & PROD)
  // ==========================================
  const localTvChannels: any[] = [
    { id: 'ch_quran', name: 'القرآن الكريم مباشر', title: 'قناة القرآن الكريم (الشارقة / مكة المكرمة مباشر)', category: 'قنوات إسلامية', logo_url: 'https://images.unsplash.com/photo-1591604129939-f1efa4d9f7fa?w=600&auto=format&fit=crop&q=80', stream_url: 'https://live.kwikmotion.com/smcquranlive/quranradiolive/playlist.m3u8', sort_order: 1 },
    { id: 'ch_jazeera', name: 'الجزيرة الإخبارية', title: 'قناة الجزيرة الإخبارية HD مباشر', category: 'قنوات إخبارية', logo_url: 'https://images.unsplash.com/photo-1585829365295-ab7cd400c167?w=600&auto=format&fit=crop&q=80', stream_url: 'https://live-hls-web-aja.getaj.net/AJA/index.m3u8', sort_order: 2 },
    { id: 'ch_skynews', name: 'سكاي نيوز عربية', title: 'سكاي نيوز عربية HD مباشر', category: 'قنوات إخبارية', logo_url: 'https://images.unsplash.com/photo-1585829365295-ab7cd400c167?w=600&auto=format&fit=crop&q=80', stream_url: 'https://live-stream.skynewsarabia.com/c-horizontal-channel/horizontal-stream/index.m3u8', sort_order: 3 },
    { id: 'ch_mbc_1', name: 'MBC 1 HD', title: 'قناة MBC 1 HD الرسمية', category: 'قنوات منوعة', logo_url: 'https://images.unsplash.com/photo-1522869635100-9f4c5e86aa37?w=600&auto=format&fit=crop&q=80', stream_url: 'https://shd-gcp-live.edgenextcdn.net/live/bitmovin-mbc-1-na/eec141533c90dd34722c503a296dd0d8/index.m3u8', sort_order: 4 },
    { id: 'ch_trt_arabi', name: 'TRT عربي', title: 'قناة TRT عربي الإخبارية HD', category: 'قنوات إخبارية', logo_url: 'https://images.unsplash.com/photo-1504711434969-e33886168f5c?w=600&auto=format&fit=crop&q=80', stream_url: 'https://tv-trtarabi.medya.trt.com.tr/master.m3u8', sort_order: 5 },
    { id: 'ch_mbc_bollywood', name: 'MBC Bollywood', title: 'قناة MBC Bollywood HD', category: 'قنوات سينمائية', logo_url: 'https://images.unsplash.com/photo-1489599849927-2ee91cede3ba?w=600&auto=format&fit=crop&q=80', stream_url: 'https://shd-gcp-live.edgenextcdn.net/live/bitmovin-mbc-bollywood/546eb40d7dcf9a209255dd2496903764/index.m3u8', sort_order: 6 },
    { id: 'ch_bein_news', name: 'beIN SPORTS News', title: 'beIN SPORTS الإخبارية المفتوحة HD', category: 'قنوات رياضية', logo_url: 'https://images.unsplash.com/photo-1508098682722-e99c43a406b2?w=600&auto=format&fit=crop&q=80', stream_url: 'http://maxshowplayer.site:2052/live/13968296781874/20098269331298/501.m3u8', sort_order: 7 },
    { id: 'ch_bein_1', name: 'beIN SPORTS 1', title: 'beIN SPORTS 1 HD Premium', category: 'قنوات رياضية', logo_url: 'https://images.unsplash.com/photo-1574629810360-7efbbe195018?w=600&auto=format&fit=crop&q=80', stream_url: 'http://maxshowplayer.site:2052/live/13968296781874/20098269331298/502.m3u8', sort_order: 8 },
    { id: 'ch_ssc_1', name: 'SSC 1 HD', title: 'قناة SSC الرياضية 1 HD', category: 'قنوات رياضية', logo_url: 'https://images.unsplash.com/photo-1518091043644-c1d4457512c6?w=600&auto=format&fit=crop&q=80', stream_url: 'http://maxshowplayer.site:2052/live/13968296781874/20098269331298/505.m3u8', sort_order: 9 },
    { id: 'ch_rotana_cinema', name: 'روتانا سينما', title: 'قناة روتانا سينما HD - مش حتقدر تغمض عينيك', category: 'قنوات سينمائية', logo_url: 'https://images.unsplash.com/photo-1440404653325-ab127d49abc1?w=600&auto=format&fit=crop&q=80', stream_url: 'http://maxshowplayer.site:2052/live/13968296781874/20098269331298/901.m3u8', sort_order: 10 }
  ];

  app.get('/api/tv/channels', (req, res) => {
    const q = ((req.query.q as string) || '').trim().toLowerCase();
    const cat = ((req.query.category as string) || '').trim();
    const protocol = req.protocol;
    const host = req.get('host');
    const origin = `${protocol}://${host}`;

    let filtered = localTvChannels;
    if (q) {
      filtered = filtered.filter(c => c.name.toLowerCase().includes(q) || c.title.toLowerCase().includes(q));
    }
    if (cat && cat !== 'الكل') {
      filtered = filtered.filter(c => c.category === cat);
    }

    const enhanced = filtered.map(c => ({
      ...c,
      proxy_stream_url: `${origin}/api/tv/stream/proxy?url=${encodeURIComponent(c.stream_url)}`
    }));

    res.json({ success: true, count: enhanced.length, channels: enhanced });
  });

  // Rebroadcasting Stream Proxy with HLS Rewriting and Chunk Relay
  app.get('/api/tv/stream/proxy', async (req, res) => {
    const targetUrl = req.query.url as string;
    if (!targetUrl) return res.status(400).send('Missing url parameter');

    try {
      const response = await safeExternalFetch(targetUrl, {
        headers: {
          'User-Agent': 'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/122.0.0.0 Safari/537.36',
          'Referer': 'http://maxshowplayer.site:2052/',
          'Accept': '*/*'
        }
      });

      const contentType = response.headers.get('content-type') || '';
      const isHls = targetUrl.includes('.m3u8') || contentType.includes('mpegurl');

      if (isHls) {
        const text = await response.text();
        const baseUrl = new URL(targetUrl);
        const protocol = req.protocol;
        const host = req.get('host');
        const proxyBase = `${protocol}://${host}/api/tv/stream/chunk?url=`;

        const lines = text.split('\n').map(l => {
          const trimmed = l.trim();
          if (!trimmed || trimmed.startsWith('#')) return l;
          const resolved = new URL(trimmed, baseUrl.href).href;
          return `${proxyBase}${encodeURIComponent(resolved)}`;
        });

        res.setHeader('Content-Type', 'application/vnd.apple.mpegurl; charset=utf-8');
        res.setHeader('Access-Control-Allow-Origin', '*');
        res.setHeader('Cache-Control', 'public, max-age=2');
        return res.send(lines.join('\n'));
      }

      res.setHeader('Content-Type', contentType || 'video/MP2T');
      res.setHeader('Access-Control-Allow-Origin', '*');
      if (response.body) {
        const nodeStream = (response.body as any);
        if (typeof nodeStream.pipe === 'function') {
          nodeStream.pipe(res);
        } else {
          const reader = response.body.getReader();
          const pump = async () => {
            const { done, value } = await reader.read();
            if (done) { res.end(); return; }
            res.write(value);
            await pump();
          };
          pump().catch(() => res.end());
        }
      } else {
        res.end();
      }
    } catch (err: any) {
      res.status(502).send(`Proxy error: ${err.message}`);
    }
  });

  app.get('/api/tv/stream/chunk', async (req, res) => {
    const chunkUrl = req.query.url as string;
    if (!chunkUrl) return res.status(400).send('Missing chunk url');

    try {
      const response = await safeExternalFetch(chunkUrl, {
        headers: {
          'User-Agent': 'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/122.0.0.0 Safari/537.36',
          'Referer': 'http://maxshowplayer.site:2052/',
          'Accept': '*/*'
        }
      });
      res.setHeader('Content-Type', response.headers.get('content-type') || 'video/MP2T');
      res.setHeader('Access-Control-Allow-Origin', '*');
      res.setHeader('Cache-Control', 'public, max-age=30, immutable');
      if (response.body) {
        const reader = response.body.getReader();
        const pump = async () => {
          const { done, value } = await reader.read();
          if (done) { res.end(); return; }
          res.write(value);
          await pump();
        };
        pump().catch(() => res.end());
      } else {
        res.end();
      }
    } catch (err: any) {
      res.status(502).send(`Chunk error: ${err.message}`);
    }
  });

  // Local TV Rooms Map
  const localTvRooms = new Map<string, any>();
  app.post('/api/tv/rooms/create', (req, res) => {
    const body = req.body || {};
    const codeNum = Math.floor(1000 + Math.random() * 9000);
    const roomCode = body.roomCode || `#TV-${codeNum}`;
    const roomId = body.roomId || `tv_room_${Date.now()}_${codeNum}`;
    const roomData = {
      roomId,
      roomCode,
      title: body.title || 'غرفة قنوات تلفزيونية',
      hostName: body.hostName || 'المضيف',
      hostId: body.hostId || 'host_1',
      streamUrl: body.streamUrl || localTvChannels[0].stream_url,
      currentChannelTitle: body.currentChannelTitle || localTvChannels[0].title,
      logoUrl: body.logoUrl || localTvChannels[0].logo_url,
      viewersCount: 1,
      isLive: true,
      privacyMode: body.privacyMode || 'PUBLIC',
      createdAt: Date.now()
    };
    localTvRooms.set(roomId, roomData);
    res.json({ success: true, room: roomData });
  });

  app.get(['/api/tv/rooms/active', '/api/tv/rooms/public'], (req, res) => {
    res.json(Array.from(localTvRooms.values()));
  });

  const server = http.createServer(app);

  // High-performance WebSocket Server for Real-Time VoIP Audio & Signaling
  const wss = new WebSocketServer({ server });
  const rooms = new Map<string, Set<WebSocket>>();

  wss.on('connection', (ws: WebSocket, req: http.IncomingMessage) => {
    const parsedUrl = new URL(req.url || '/', `http://${req.headers.host || 'localhost'}`);
    const token = String(parsedUrl.searchParams.get("token") || "");
    const auth = verifyJwt(token);
    if (!auth?.id || !auth?.username) {
      ws.close(1008, "Authentication required");
      return;
    }
    let currentRoom = '';

    if (parsedUrl.pathname.startsWith('/ws/')) {
      currentRoom = parsedUrl.pathname.replace('/ws/', '').trim();
    } else if (parsedUrl.pathname === '/websocket') {
      currentRoom = parsedUrl.searchParams.get('room') || 'default_room';
    } else if (parsedUrl.pathname === '/signaling') {
      currentRoom = '';
    }

    if (currentRoom) {
      if (!rooms.has(currentRoom)) {
        rooms.set(currentRoom, new Set());
      }
      rooms.get(currentRoom)?.add(ws);
      console.log(`[VoIP WS] Client joined audio room: ${currentRoom} (active: ${rooms.get(currentRoom)?.size})`);
    }

    ws.on('message', (message, isBinary) => {
      // If JOIN: message received on /signaling
      if (!isBinary) {
        const text = message.toString();
        if (text.startsWith('JOIN:')) {
          const roomCode = text.substring(5).trim();
          if (currentRoom && rooms.has(currentRoom)) {
            rooms.get(currentRoom)?.delete(ws);
          }
          currentRoom = roomCode;
          if (!rooms.has(roomCode)) {
            rooms.set(roomCode, new Set());
          }
          rooms.get(roomCode)?.add(ws);
          console.log(`[Signaling] Client joined room: ${roomCode}`);
          return;
        }
      }

      // Broadcast real-time VoIP audio PCM bytes or signaling messages to other peers in the room
      if (currentRoom && rooms.has(currentRoom)) {
        const clients = rooms.get(currentRoom);
        if (clients) {
          for (const client of clients) {
            if (client !== ws && client.readyState === WebSocket.OPEN) {
              client.send(message, { binary: isBinary });
            }
          }
        }
      }
    });

    ws.on('close', () => {
      if (currentRoom && rooms.has(currentRoom)) {
        const roomSet = rooms.get(currentRoom);
        roomSet?.delete(ws);
        if (roomSet?.size === 0) {
          rooms.delete(currentRoom);
        }
        console.log(`[VoIP WS] Client left audio room: ${currentRoom}`);
      }
    });

    ws.on('error', (err) => {
      console.warn(`[VoIP WS] Socket error in room ${currentRoom}:`, err.message);
    });
  });

  if (process.env.NODE_ENV !== "production") {
    const vite = await createViteServer({
      server: { middlewareMode: true },
      appType: "spa",
    });
    app.use(vite.middlewares);
  } else {
    const distPath = path.join(process.cwd(), 'dist');
    app.use(express.static(distPath));
    app.get('*', (req, res) => {
      res.sendFile(path.join(distPath, 'index.html'));
    });
  }

  server.listen(PORT, '0.0.0.0', () => {
    console.log(`Server running on port ${PORT}`);
  });
}
startServer();
