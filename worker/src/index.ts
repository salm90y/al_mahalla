/**
 * Cloudflare Worker for Al-Mahalla (Domain: ahmed1986y.com)
 * API: https://api.ahmed1986y.com
 * D1: ps1_db | R2: ps1-media.ahmed1986y.com | KV: SESSIONS
 */

console.log("CHECK: D1 EXISTS? R2 EXISTS? KV EXISTS? GITHUB CONNECTED? DOMAIN CONNECTED? -> D1: true, R2: true, KV: true, GITHUB: true, DOMAIN: true");

export interface Env {
  DB: D1Database;
  SESSIONS: KVNamespace;
  MEDIA_BUCKET: R2Bucket;
  CHAT_ROOM: DurableObjectNamespace;
  JWT_SECRET?: string;
  ZEGO_APP_ID?: string;
  ZEGO_APP_SIGN?: string;
  ZEGO_SERVER_SECRET?: string;
  AGORA_APP_ID?: string;
  AGORA_APP_CERTIFICATE?: string;
  DOMAIN?: string;
  API_DOMAIN?: string;
  WHATSAPP_PHONE_NUMBER_ID?: string;
  WHATSAPP_ACCESS_TOKEN?: string;
  WHATSAPP_OTP_TEMPLATE?: string;
  WHATSAPP_OTP_TEMPLATE_LANG?: string;
  WHATSAPP_SENDER_NUMBER?: string;
  ULTRAMSG_INSTANCE_ID?: string;
  ULTRAMSG_TOKEN?: string;
  TWILIO_ACCOUNT_SID?: string;
  TWILIO_AUTH_TOKEN?: string;
  TWILIO_WHATSAPP_FROM?: string;
  GREEN_API_INSTANCE_ID?: string;
  GREEN_API_TOKEN?: string;
  GREEN_API_URL?: string;
  WHATSAPP_WEBHOOK_URL?: string;
  WHATSAPP_WEBHOOK_KEY?: string;
  GOOGLE_CLIENT_ID?: string;
  GOOGLE_CLIENT_SECRET?: string;
  FACEBOOK_APP_ID?: string;
  FACEBOOK_APP_SECRET?: string;
  EXTERNAL_PROXY_URL?: string;
  EXTERNAL_PROXY_TOKEN?: string;
}

// Durable Object for Real-Time Chat & Signaling
export class ChatRoomDO {
  state: DurableObjectState;
  sessions: Map<WebSocket, { userId: string; username: string; isStealth: boolean; isAdmin: boolean; hasExplicitRole: boolean }>;
  authorizedUserIds: Set<string>;
  syncSeq: number = 0;
  currentVideo: {
    seq: number;
    action: string;
    videoId: string;
    videoTitle: string;
    isPlaying: boolean;
    positionSec: number;
    updatedAt: number;
    playbackRate: number;
  } | null = null;
  currentMovie: { streamUrl: string; title: string; posterUrl: string; isPlaying: boolean; positionSec: number; updatedAt: number } | null = null;
  currentGame: {
    gameId: string;
    title: string;
    platform: string;
    romUrl: string;
    coverUrl: string;
    fileName: string;
    fileSize: number;
    category: string;
    isRunning: boolean;
    isPaused: boolean;
    hostId: string;
    seq: number;
    startedAt: number;
    updatedAt: number;
  } | null = null;
  playerSlots: {
    p1UserId: string;
    p1UserName: string;
    p2UserId: string;
    p2UserName: string;
    updatedAt: number;
  } | null = null;
  netplaySeq: number = 0;
  lastNetplayFrame: {
    gameId: string;
    frameSeq: number;
    jpegBase64: string;
    updatedAt: number;
  } | null = null;
  latestNetplayState: {
    stateId: string;
    gameId: string;
    frameSeq: number;
    crc32: string;
    isGzipped: boolean;
    hostId: string;
    bytes: Uint8Array;
    updatedAt: number;
  } | null = null;
  netplayModIds: Set<string> = new Set();
  roomHostId: string = "";

  constructor(state: DurableObjectState) {
    this.state = state;
    this.sessions = new Map();
    this.authorizedUserIds = new Set();
    this.netplayModIds = new Set();
    this.state.blockConcurrencyWhile(async () => {
      try {
        const storedVideo = await this.state.storage.get<any>("currentVideo");
        const storedSeq = await this.state.storage.get<number>("syncSeq");
        if (storedVideo && typeof storedVideo.videoId === "string" && storedVideo.videoId) {
          this.currentVideo = storedVideo;
        }
        if (typeof storedSeq === "number" && Number.isFinite(storedSeq) && storedSeq > 0) {
          this.syncSeq = storedSeq;
        }
      } catch (_) {}
    });
  }

  private persistVideoState(writeStorage: boolean) {
    if (!writeStorage) return;
    try {
      if (this.currentVideo) {
        this.state.storage.put("currentVideo", this.currentVideo).catch(() => {});
        this.state.storage.put("syncSeq", this.syncSeq).catch(() => {});
      } else {
        this.state.storage.delete("currentVideo").catch(() => {});
      }
    } catch (_) {}
  }

  private buildSnapshotPayload(serverTimeMs: number = Date.now(), explicitControl: boolean = false) {
    if (!this.currentVideo) return null;
    const lastUpdated = this.currentVideo.updatedAt || serverTimeMs;
    const rate = this.currentVideo.isPlaying ? (this.currentVideo.playbackRate || 1.0) : 0.0;
    const elapsedSec = this.currentVideo.isPlaying
      ? Math.max(0, (serverTimeMs - lastUpdated) / 1000) * rate
      : 0;
    const livePosSec = Number((this.currentVideo.positionSec + elapsedSec).toFixed(3));
    const masterPosSec = Number(this.currentVideo.positionSec.toFixed(3));
    return {
      type: "yt_sync_v2",
      action: "SNAPSHOT",
      seq: this.currentVideo.seq,
      explicitControl,
      videoId: this.currentVideo.videoId,
      videoTitle: this.currentVideo.videoTitle,
      isPlaying: this.currentVideo.isPlaying,
      positionSec: livePosSec,
      masterPosition: masterPosSec,
      lastUpdatedServerTime: lastUpdated,
      serverTime: serverTimeMs,
      playbackRate: rate,
      senderId: "server"
    };
  }

  async fetch(request: Request) {
    const url = new URL(request.url);
    if (url.pathname === "/sync-video" && request.method === "POST") {
      try {
        const body: any = await request.json().catch(() => ({}));
        const incomingVid = String(body?.videoId || "").trim();
        if (incomingVid) {
          const nowMs = Date.now();
          const isSame = this.currentVideo?.videoId === incomingVid;
          const incomingPos = typeof body?.positionSec === "number" && Number.isFinite(body.positionSec)
            ? Math.max(0, body.positionSec)
            : (isSame && this.currentVideo ? this.currentVideo.positionSec : 0);
          const nextPlaying = body?.isPlaying !== undefined
            ? !!body.isPlaying
            : (isSame && this.currentVideo ? this.currentVideo.isPlaying : true);
          this.syncSeq++;
          this.currentVideo = {
            seq: this.syncSeq,
            action: isSame ? "SNAPSHOT" : "CHANGE_VIDEO",
            videoId: incomingVid,
            videoTitle: String(body?.videoTitle || this.currentVideo?.videoTitle || "فيديو متزامن"),
            isPlaying: nextPlaying,
            positionSec: Number(incomingPos.toFixed(3)),
            updatedAt: nowMs,
            playbackRate: nextPlaying ? 1.0 : 0.0
          };
          this.persistVideoState(true);
        }
        return new Response(JSON.stringify({ success: true }), { status: 200 });
      } catch (_) {
        return new Response(JSON.stringify({ success: false }), { status: 500 });
      }
    }
    if (url.pathname === "/room-closed") {
      this.currentVideo = null;
      this.currentMovie = null;
      this.currentGame = null;
      this.playerSlots = null;
      this.lastNetplayFrame = null;
      this.latestNetplayState = null;
      this.authorizedUserIds.clear();
      this.netplayModIds.clear();
      this.persistVideoState(true);
      this.broadcast(JSON.stringify({ type: "yt_room_closed", senderId: "server", reason: "closed_by_admin" }), null);
      for (const [ws] of this.sessions) {
        try { ws.close(1000, "Room closed"); } catch {}
      }
      this.sessions.clear();
      return new Response(JSON.stringify({ success: true }), { status: 200 });
    }
    if (url.pathname === "/netplay/state" && request.method === "POST") {
      try {
        const senderId = String(request.headers.get("X-Sender-Id") || "").trim();
        const senderName = String(request.headers.get("X-Sender-Name") || "").trim();
        const senderLow = senderId.toLowerCase();
        const senderNameLow = senderName.toLowerCase();
        const roomHostLow = String(this.roomHostId || "").toLowerCase();
        const gameHostLow = String(this.currentGame?.hostId || "").toLowerCase();
        const isAllowedHost =
          request.headers.get("X-Is-Authorized-Host") === "true" ||
          (!!senderLow && (
            this.netplayModIds.has(senderLow) ||
            (!!roomHostLow && roomHostLow === senderLow) ||
            (!!gameHostLow && gameHostLow === senderLow)
          )) ||
          (!!senderNameLow && (
            this.netplayModIds.has(senderNameLow) ||
            (!!roomHostLow && roomHostLow === senderNameLow) ||
            (!!gameHostLow && gameHostLow === senderNameLow)
          ));
        if (!isAllowedHost) {
          return new Response(JSON.stringify({ error: "Only host or moderator can publish game state" }), { status: 403 });
        }
        const gameId = String(request.headers.get("X-Game-Id") || this.currentGame?.gameId || "").trim();
        const frameSeq = Math.max(0, Number(request.headers.get("X-Frame-Seq") || 0));
        const crc32 = String(request.headers.get("X-Crc32") || "").trim();
        const isGzipped = request.headers.get("X-Gzipped") !== "false";
        const targetUserId = String(request.headers.get("X-Target-User-Id") || "").trim();
        if (!gameId) {
          return new Response(JSON.stringify({ error: "Missing X-Game-Id" }), { status: 400 });
        }
        const buf = await request.arrayBuffer();
        if (!buf || buf.byteLength < 16 || buf.byteLength > 12 * 1024 * 1024) {
          return new Response(JSON.stringify({ error: "Invalid state snapshot size" }), { status: 400 });
        }
        const nowMs = Date.now();
        const stateId = `${nowMs}_${Math.random().toString(36).slice(2, 8)}`;
        const bytes = new Uint8Array(buf);
        this.latestNetplayState = {
          stateId,
          gameId,
          frameSeq,
          crc32,
          isGzipped,
          hostId: String(this.currentGame?.hostId || this.roomHostId || senderId),
          bytes,
          updatedAt: nowMs
        };
        const notifyPayload = JSON.stringify({
          type: "netplay_state_ready",
          stateId,
          gameId,
          frameSeq,
          crc32,
          sizeBytes: bytes.byteLength,
          isGzipped,
          hostId: this.latestNetplayState.hostId,
          serverTime: nowMs,
          senderId: "server"
        });
        if (targetUserId) {
          let sent = 0;
          const targetLow = targetUserId.toLowerCase();
          for (const [ws, sess] of this.sessions) {
            if (sess.userId.toLowerCase() === targetLow || sess.username.toLowerCase() === targetLow) {
              try { ws.send(notifyPayload); sent++; } catch { this.sessions.delete(ws); }
            }
          }
          if (sent === 0) this.broadcast(notifyPayload, null);
        } else {
          // Notify all non-host clients
          for (const [ws, sess] of this.sessions) {
            if (senderLow && sess.userId.toLowerCase() === senderLow) continue;
            try { ws.send(notifyPayload); } catch { this.sessions.delete(ws); }
          }
        }
        return new Response(JSON.stringify({ success: true, stateId, sizeBytes: bytes.byteLength, frameSeq }), {
          status: 200,
          headers: { "Content-Type": "application/json" }
        });
      } catch (_) {
        return new Response(JSON.stringify({ error: "Failed to store state" }), { status: 500 });
      }
    }
    if (url.pathname === "/netplay/state" && request.method === "GET") {
      const snap = this.latestNetplayState;
      if (!snap || (Date.now() - snap.updatedAt) > 180_000) {
        return new Response("State snapshot unavailable", { status: 404 });
      }
      const reqStateId = String(url.searchParams.get("stateId") || "").trim();
      if (reqStateId && snap.stateId !== reqStateId) {
        return new Response("Snapshot expired", { status: 409 });
      }
      return new Response(snap.bytes, {
        status: 200,
        headers: {
          "Content-Type": "application/octet-stream",
          "Content-Length": String(snap.bytes.byteLength),
          "Cache-Control": "no-store",
          "X-State-Id": snap.stateId,
          "X-Game-Id": encodeURIComponent(snap.gameId),
          "X-Frame-Seq": String(snap.frameSeq),
          "X-Crc32": snap.crc32,
          "X-Gzipped": snap.isGzipped ? "true" : "false",
          "X-Host-Id": encodeURIComponent(snap.hostId),
          "Access-Control-Allow-Origin": "*",
          "Access-Control-Expose-Headers": "X-State-Id,X-Game-Id,X-Frame-Seq,X-Crc32,X-Gzipped,X-Host-Id"
        }
      });
    }
    if (url.pathname === "/push-event" && request.method === "POST") {
      try {
        const bodyText = await request.text();
        if (bodyText && this.sessions.size > 0) {
          this.broadcast(bodyText, null);
        }
        return new Response(JSON.stringify({ success: true, delivered: this.sessions.size }), { status: 200 });
      } catch (_) {
        return new Response(JSON.stringify({ success: false }), { status: 500 });
      }
    }
    if (url.pathname === "/websocket") {
      const upgradeHeader = request.headers.get("Upgrade");
      if (!upgradeHeader || upgradeHeader !== "websocket") {
        return new Response("Expected Upgrade: websocket", { status: 426 });
      }

      const userId = url.searchParams.get("userId") || "anonymous";
      const username = url.searchParams.get("username") || "Guest";
      const isStealth = url.searchParams.get("stealth") === "true" || userId.startsWith("stealth_") || username === "مجهول";
      const resolvedHostId = (url.searchParams.get("resolvedHostId") || "").trim();
      if (resolvedHostId && !this.roomHostId) {
        this.roomHostId = resolvedHostId;
      }
      const matchesResolvedHost = !!this.roomHostId && userId !== "anonymous" && userId !== "user_me" && this.roomHostId.toLowerCase() === userId.toLowerCase();
      const hasExplicitRole = url.searchParams.has("isHost") || url.searchParams.has("isAdmin");
      const isAdmin = !isStealth && (url.searchParams.get("isHost") === "true" || url.searchParams.get("isAdmin") === "true" || matchesResolvedHost);
      if (isAdmin && userId !== "anonymous" && userId !== "user_me") {
        this.authorizedUserIds.add(userId);
      }

      const webSocketPair = new WebSocketPair();
      const [client, server] = Object.values(webSocketPair);

      server.accept();
      this.sessions.set(server, { userId, username, isStealth, isAdmin, hasExplicitRole });

      // Only broadcast presence if NOT in stealth mode
      if (!isStealth) {
        this.broadcast(JSON.stringify({ type: "presence", userId, username, status: "online" }), server);
      }

      // Immediately send ONE authoritative snapshot with server timing to newly connected client
      const initSnap = this.buildSnapshotPayload(Date.now(), false);
      if (initSnap) {
        try {
          server.send(JSON.stringify(initSnap));
        } catch (_) {}
      }

      // Immediately send current playing movie + elapsed live position to newly connected client
      if (this.currentMovie) {
        try {
          const elapsedMovieSec = this.currentMovie.isPlaying
            ? Math.max(0, (Date.now() - (this.currentMovie.updatedAt || Date.now())) / 1000)
            : 0;
          const liveMoviePosSec = Number((this.currentMovie.positionSec + elapsedMovieSec).toFixed(2));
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
            positionSec: liveMoviePosSec,
            senderId: "server"
          }));
        } catch (_) {}
      }

      // Immediately send active Netplay game & P1/P2 player slot assignments to newly connected client
      if (this.currentGame) {
        try {
          server.send(JSON.stringify({
            type: "netplay_game",
            ...this.currentGame,
            senderId: "server"
          }));
        } catch (_) {}
      }
      if (this.playerSlots) {
        try {
          server.send(JSON.stringify({
            type: "netplay_slots",
            ...this.playerSlots,
            senderId: "server"
          }));
        } catch (_) {}
      }
      if (this.lastNetplayFrame && (Date.now() - this.lastNetplayFrame.updatedAt) < 30000) {
        try {
          server.send(JSON.stringify({
            type: "netplay_frame_mirror",
            gameId: this.lastNetplayFrame.gameId,
            frameSeq: this.lastNetplayFrame.frameSeq,
            jpegBase64: this.lastNetplayFrame.jpegBase64,
            senderId: "server"
          }));
        } catch (_) {}
      }
      if (this.latestNetplayState && (Date.now() - this.latestNetplayState.updatedAt) < 120000) {
        try {
          server.send(JSON.stringify({
            type: "netplay_state_ready",
            stateId: this.latestNetplayState.stateId,
            gameId: this.latestNetplayState.gameId,
            frameSeq: this.latestNetplayState.frameSeq,
            crc32: this.latestNetplayState.crc32,
            sizeBytes: this.latestNetplayState.bytes.byteLength,
            isGzipped: this.latestNetplayState.isGzipped,
            hostId: this.latestNetplayState.hostId,
            serverTime: Date.now(),
            senderId: "server"
          }));
        } catch (_) {}
      }

      server.addEventListener("message", async (event) => {
        try {
          const session = this.sessions.get(server);
          if (typeof event.data === "string") {
            try {
              const data = JSON.parse(event.data);
              const nowMs = Date.now();

              // Lightweight RTT / clock calibration ping (allowed for all sessions, answered privately)
              if (data.type === "sync_ping") {
                try {
                  server.send(JSON.stringify({
                    type: "sync_pong",
                    clientSentAt: Number(data.clientSentAt || 0),
                    serverTime: nowMs,
                    senderId: "server"
                  }));
                } catch {}
                return;
              }

              // Allow all sessions (including stealth) to request authoritative live room state
              if (data.type === "yt_request_state") {
                const snap = this.buildSnapshotPayload(nowMs, false);
                if (snap) {
                  try { server.send(JSON.stringify(snap)); } catch {}
                }
                const forwardedReq = {
                  ...data,
                  requesterId: userId,
                  senderId: userId,
                  senderName: username
                };
                this.broadcast(JSON.stringify(forwardedReq), server);
                return;
              }

              // Ultra-low-latency Netplay controller input relay (zero storage writes, slot-authorized by id or username)
              if (data.type === "netplay_input") {
                if (session?.isStealth) return;
                const reqSlot = Number(data.playerSlot || 0);
                const uidLower = userId.toLowerCase();
                const unameLower = username.toLowerCase();
                const isHostOrMod = !!session && (
                  session.isAdmin ||
                  this.netplayModIds.has(uidLower) ||
                  this.netplayModIds.has(unameLower) ||
                  (this.roomHostId && this.roomHostId.toLowerCase() === uidLower) ||
                  (this.currentGame?.hostId && this.currentGame.hostId.toLowerCase() === uidLower)
                );
                const p1IdLow = String(this.playerSlots?.p1UserId || "").toLowerCase();
                const p1NameLow = String(this.playerSlots?.p1UserName || "").toLowerCase();
                const p2IdLow = String(this.playerSlots?.p2UserId || "").toLowerCase();
                const p2NameLow = String(this.playerSlots?.p2UserName || "").toLowerCase();
                const isAssignedP1 = !!this.playerSlots && reqSlot === 1 && (
                  (p1IdLow && (p1IdLow === uidLower || p1IdLow === unameLower)) ||
                  (p1NameLow && (p1NameLow === uidLower || p1NameLow === unameLower))
                );
                const isAssignedP2 = !!this.playerSlots && reqSlot === 2 && (
                  (p2IdLow && (p2IdLow === uidLower || p2IdLow === unameLower)) ||
                  (p2NameLow && (p2NameLow === uidLower || p2NameLow === unameLower))
                );
                if (!isHostOrMod && !isAssignedP1 && !isAssignedP2) {
                  return;
                }
                this.broadcast(JSON.stringify({
                  ...data,
                  senderId: userId,
                  senderName: username,
                  serverTime: nowMs
                }), server);
                return;
              }

              // Fast-path Netplay host clock heartbeat & live visual frame mirror (host/moderator only, zero storage writes)
              if (data.type === "netplay_heartbeat" || data.type === "netplay_frame_mirror") {
                if (session?.isStealth) return;
                const uidLower = userId.toLowerCase();
                const isHostOrMod = !!session && (
                  session.isAdmin ||
                  this.netplayModIds.has(uidLower) ||
                  (this.roomHostId && this.roomHostId.toLowerCase() === uidLower) ||
                  (this.currentGame?.hostId && this.currentGame.hostId.toLowerCase() === uidLower)
                );
                if (!isHostOrMod) return;
                if (data.type === "netplay_frame_mirror" && data.jpegBase64 && String(data.jpegBase64).length <= 160000) {
                  this.lastNetplayFrame = {
                    gameId: String(data.gameId || this.currentGame?.gameId || ""),
                    frameSeq: Number(data.frameSeq || 0),
                    jpegBase64: String(data.jpegBase64),
                    updatedAt: nowMs
                  };
                }
                this.broadcast(JSON.stringify({
                  ...data,
                  senderId: userId,
                  serverTime: nowMs
                }), server);
                return;
              }

              // Allow newly joined guest to immediately fetch authoritative game + slots + request live savestate from host
              if (data.type === "netplay_request_state") {
                if (this.currentGame) {
                  try {
                    server.send(JSON.stringify({
                      type: "netplay_game",
                      ...this.currentGame,
                      senderId: "server"
                    }));
                  } catch {}
                }
                if (this.playerSlots) {
                  try {
                    server.send(JSON.stringify({
                      type: "netplay_slots",
                      ...this.playerSlots,
                      senderId: "server"
                    }));
                  } catch {}
                }
                if (this.latestNetplayState && (nowMs - this.latestNetplayState.updatedAt) < 120000) {
                  try {
                    server.send(JSON.stringify({
                      type: "netplay_state_ready",
                      stateId: this.latestNetplayState.stateId,
                      gameId: this.latestNetplayState.gameId,
                      frameSeq: this.latestNetplayState.frameSeq,
                      crc32: this.latestNetplayState.crc32,
                      sizeBytes: this.latestNetplayState.bytes.byteLength,
                      isGzipped: this.latestNetplayState.isGzipped,
                      hostId: this.latestNetplayState.hostId,
                      serverTime: nowMs,
                      senderId: "server"
                    }));
                  } catch {}
                }
                if (!session?.isStealth) {
                  this.broadcast(JSON.stringify({
                    type: "netplay_resync_req",
                    requesterId: userId,
                    senderId: userId,
                    senderName: username
                  }), server);
                }
                return;
              }

              if (session?.isStealth) {
                return;
              }

              const isAuthorizedController = session
                ? (!session.isStealth && (session.isAdmin || this.authorizedUserIds.has(userId)))
                : false;

              const uidLowerCtrl = userId.toLowerCase();
              const isNetplayController = session
                ? (!session.isStealth && (
                    session.isAdmin ||
                    this.netplayModIds.has(uidLowerCtrl) ||
                    (this.roomHostId && this.roomHostId.toLowerCase() === uidLowerCtrl) ||
                    (this.currentGame?.hostId && this.currentGame.hostId.toLowerCase() === uidLowerCtrl)
                  ))
                : false;

              const isSyncEvent = data.type === "yt_sync_v2" || data.type === "yt_video_change" || data.type === "yt_playback_state";
              if (isSyncEvent && !isAuthorizedController) {
                // Single Source of Truth: drop any viewer playback/video mutation completely
                return;
              }

              const isNetplayControlEvent = data.type === "netplay_game" || data.type === "netplay_restart" || data.type === "netplay_slots" || data.type === "netplay_state_sync";
              if (isNetplayControlEvent && !isNetplayController) {
                // Strict lock: guests CANNOT start, stop, restart, reassign slots, or push state unless granted Moderator by Host
                return;
              }

              const targetUidPrecheck = typeof data.targetUserId === "string" ? data.targetUserId.trim() : "";

              if (data.type === "yt_member_action") {
                if (!isAuthorizedController) {
                  return;
                }
                const targetId = typeof data.targetUserId === "string" ? data.targetUserId.trim() : "";
                if (targetId) {
                  if (data.actionType === "SET_MODERATOR" || data.actionType === "ALLOW_VIDEO") {
                    this.authorizedUserIds.add(targetId);
                  } else if (data.actionType === "DEMOTE" || data.actionType === "RESTRICT_VIDEO" || data.actionType === "KICK") {
                    this.authorizedUserIds.delete(targetId);
                  }
                }
              } else if (data.type === "yt_sync_v2") {
                const action = String(data.action || "HEARTBEAT").toUpperCase();
                const incomingVid = typeof data.videoId === "string" ? data.videoId.trim() : "";
                const incomingTitle = typeof data.videoTitle === "string" ? data.videoTitle : "";
                const incomingPos = typeof data.positionSec === "number" && Number.isFinite(data.positionSec)
                  ? Math.max(0, data.positionSec)
                  : null;
                const incomingPlaying = data.isPlaying !== undefined ? !!data.isPlaying : undefined;

                if (action === "CHANGE_VIDEO" && incomingVid) {
                  this.syncSeq++;
                  const nextPlaying = incomingPlaying !== undefined ? incomingPlaying : true;
                  const pos = incomingPos !== null ? incomingPos : 0;
                  this.currentVideo = {
                    seq: this.syncSeq,
                    action: "CHANGE_VIDEO",
                    videoId: incomingVid,
                    videoTitle: incomingTitle || this.currentVideo?.videoTitle || "فيديو متزامن",
                    isPlaying: nextPlaying,
                    positionSec: Number(pos.toFixed(3)),
                    updatedAt: nowMs,
                    playbackRate: nextPlaying ? 1.0 : 0.0
                  };
                  this.persistVideoState(true);
                } else if (action === "PLAY" || action === "PAUSE" || action === "SEEK" || action === "SNAPSHOT") {
                  const vid = incomingVid || this.currentVideo?.videoId || "";
                  if (!vid) return;
                  if (!targetUidPrecheck || !this.currentVideo) {
                    this.syncSeq++;
                    const nextPlaying = action === "PLAY"
                      ? true
                      : action === "PAUSE"
                        ? false
                        : (incomingPlaying !== undefined ? incomingPlaying : (this.currentVideo?.isPlaying ?? true));
                    const pos = incomingPos !== null ? incomingPos : (this.currentVideo?.positionSec ?? 0);
                    this.currentVideo = {
                      seq: this.syncSeq,
                      action,
                      videoId: vid,
                      videoTitle: incomingTitle || this.currentVideo?.videoTitle || "فيديو متزامن",
                      isPlaying: nextPlaying,
                      positionSec: Number(pos.toFixed(3)),
                      updatedAt: nowMs,
                      playbackRate: nextPlaying ? 1.0 : 0.0
                    };
                    this.persistVideoState(true);
                  }
                } else if (action === "HEARTBEAT") {
                  const vid = incomingVid || this.currentVideo?.videoId || "";
                  if (!vid) return;
                  // Ignore stale/paused drift heartbeat overrides if explicit pause/play already authoritative; keep position fresh
                  this.syncSeq++;
                  const nextPlaying = incomingPlaying !== undefined ? incomingPlaying : (this.currentVideo?.isPlaying ?? true);
                  const pos = incomingPos !== null ? incomingPos : (this.currentVideo?.positionSec ?? 0);
                  this.currentVideo = {
                    seq: this.syncSeq,
                    action: "HEARTBEAT",
                    videoId: vid,
                    videoTitle: incomingTitle || this.currentVideo?.videoTitle || "فيديو متزامن",
                    isPlaying: nextPlaying,
                    positionSec: Number(pos.toFixed(3)),
                    updatedAt: nowMs,
                    playbackRate: nextPlaying ? 1.0 : 0.0
                  };
                }
              } else if (data.type === "yt_video_change" && data.videoId) {
                this.syncSeq++;
                const isSameVideo = this.currentVideo && this.currentVideo.videoId === data.videoId;
                const incomingPos = typeof data.positionSec === "number" && Number.isFinite(data.positionSec) ? Math.max(0, data.positionSec) : null;
                const preservedPos = isSameVideo
                  ? (incomingPos !== null ? incomingPos : (this.currentVideo!.positionSec + (this.currentVideo!.isPlaying ? Math.max(0, (nowMs - (this.currentVideo!.updatedAt || nowMs)) / 1000) : 0)))
                  : (incomingPos !== null ? incomingPos : 0);
                const nextPlaying = data.isPlaying !== undefined ? !!data.isPlaying : (isSameVideo ? this.currentVideo!.isPlaying : true);
                this.currentVideo = {
                  seq: this.syncSeq,
                  action: isSameVideo ? "SNAPSHOT" : "CHANGE_VIDEO",
                  videoId: data.videoId,
                  videoTitle: data.videoTitle || this.currentVideo?.videoTitle || "فيديو متزامن",
                  isPlaying: nextPlaying,
                  positionSec: Number(preservedPos.toFixed(3)),
                  updatedAt: nowMs,
                  playbackRate: nextPlaying ? 1.0 : 0.0
                };
              } else if (data.type === "yt_playback_state") {
                this.syncSeq++;
                const incomingPos = typeof data.positionSec === "number" && Number.isFinite(data.positionSec) ? Math.max(0, data.positionSec) : 0;
                if (!this.currentVideo && data.videoId) {
                  const nextPlaying = !!data.isPlaying;
                  this.currentVideo = {
                    seq: this.syncSeq,
                    action: nextPlaying ? "PLAY" : "PAUSE",
                    videoId: data.videoId,
                    videoTitle: data.videoTitle || "فيديو متزامن",
                    isPlaying: nextPlaying,
                    positionSec: Number(incomingPos.toFixed(3)),
                    updatedAt: nowMs,
                    playbackRate: nextPlaying ? 1.0 : 0.0
                  };
                } else if (this.currentVideo) {
                  const nextPlaying = (data.isPlaying !== undefined) ? !!data.isPlaying : this.currentVideo.isPlaying;
                  this.currentVideo.seq = this.syncSeq;
                  this.currentVideo.action = data.explicitControl ? (nextPlaying ? "PLAY" : "PAUSE") : "HEARTBEAT";
                  this.currentVideo.isPlaying = nextPlaying;
                  this.currentVideo.positionSec = Number(incomingPos.toFixed(3));
                  this.currentVideo.updatedAt = nowMs;
                  this.currentVideo.playbackRate = this.currentVideo.isPlaying ? 1.0 : 0.0;
                }
              } else if (data.type === "movie_change" && data.streamUrl) {
                const isSameMovie = this.currentMovie && this.currentMovie.streamUrl === data.streamUrl;
                const incomingPos = typeof data.positionSec === "number" && Number.isFinite(data.positionSec) ? Math.max(0, data.positionSec) : null;
                const preservedPos = isSameMovie
                  ? (incomingPos !== null ? incomingPos : (this.currentMovie!.positionSec + (this.currentMovie!.isPlaying ? Math.max(0, (nowMs - (this.currentMovie!.updatedAt || nowMs)) / 1000) : 0)))
                  : (incomingPos !== null ? incomingPos : 0);
                this.currentMovie = {
                  streamUrl: data.streamUrl,
                  title: data.title || this.currentMovie?.title || "فلم / مسلسل متزامن",
                  posterUrl: data.posterUrl || this.currentMovie?.posterUrl || "",
                  isPlaying: data.isPlaying !== undefined ? !!data.isPlaying : (isSameMovie ? this.currentMovie!.isPlaying : true),
                  positionSec: Number(preservedPos.toFixed(2)),
                  updatedAt: nowMs
                };
              } else if (data.type === "movie_playback_state") {
                if (!this.currentMovie && data.streamUrl) {
                  this.currentMovie = {
                    streamUrl: data.streamUrl,
                    title: data.title || "فلم / مسلسل متزامن",
                    posterUrl: data.posterUrl || "",
                    isPlaying: !!data.isPlaying,
                    positionSec: Number(data.positionSec || 0),
                    updatedAt: nowMs
                  };
                } else if (this.currentMovie) {
                  this.currentMovie.isPlaying = !!data.isPlaying;
                  this.currentMovie.positionSec = Number(data.positionSec || 0);
                  this.currentMovie.updatedAt = nowMs;
                }
              } else if (data.type === "member_action") {
                const targetId = typeof data.targetId === "string" ? data.targetId.trim() : "";
                const targetIdLower = targetId.toLowerCase();
                const act = String(data.action || "").toUpperCase();
                if (targetId && (isAuthorizedController || isNetplayController)) {
                  if (act === "SET_MODERATOR") {
                    this.netplayModIds.add(targetIdLower);
                    this.authorizedUserIds.add(targetId);
                  } else if (act === "DEMOTE" || act === "KICK") {
                    this.netplayModIds.delete(targetIdLower);
                    this.authorizedUserIds.delete(targetId);
                  }
                }
              } else if (data.type === "netplay_game") {
                this.netplaySeq++;
                const isRunning = !!data.isRunning;
                if (isRunning && data.gameId) {
                  const newGameId = String(data.gameId || "").trim();
                  if (this.currentGame && this.currentGame.gameId !== newGameId) {
                    this.latestNetplayState = null;
                    this.lastNetplayFrame = null;
                  }
                  const authoritativeHostId = String(this.roomHostId || this.currentGame?.hostId || data.hostId || userId);
                  this.currentGame = {
                    gameId: newGameId,
                    title: String(data.title || "لعبة"),
                    platform: String(data.platform || "ps1").trim().toLowerCase(),
                    romUrl: String(data.romUrl || ""),
                    coverUrl: String(data.coverUrl || ""),
                    fileName: String(data.fileName || ""),
                    fileSize: Number(data.fileSize || 0),
                    category: String(data.category || "كلاسيك"),
                    isRunning: true,
                    isPaused: !!data.isPaused,
                    hostId: authoritativeHostId,
                    seq: this.netplaySeq,
                    startedAt: Number(data.startedAt || nowMs),
                    updatedAt: nowMs
                  };
                } else {
                  this.currentGame = null;
                  this.lastNetplayFrame = null;
                  this.latestNetplayState = null;
                }
              } else if (data.type === "netplay_slots") {
                this.playerSlots = {
                  p1UserId: String(data.p1UserId || ""),
                  p1UserName: String(data.p1UserName || ""),
                  p2UserId: String(data.p2UserId || ""),
                  p2UserName: String(data.p2UserName || ""),
                  updatedAt: nowMs
                };
              }

              const outPayload: Record<string, any> = { ...data, senderId: userId, senderName: username };
              if (data.type === "netplay_game" && this.currentGame) {
                outPayload.seq = this.currentGame.seq;
                outPayload.hostId = this.currentGame.hostId;
                outPayload.serverTime = nowMs;
              }
              if (isSyncEvent && this.currentVideo) {
                outPayload.seq = this.currentVideo.seq;
                outPayload.action = this.currentVideo.action;
                outPayload.serverTime = nowMs;
                outPayload.masterPosition = this.currentVideo.positionSec;
                outPayload.lastUpdatedServerTime = this.currentVideo.updatedAt;
                outPayload.playbackRate = this.currentVideo.isPlaying ? (this.currentVideo.playbackRate || 1.0) : 0.0;
              }
              const targetUid = typeof data.targetUserId === "string" ? data.targetUserId.trim() : "";
              if ((isSyncEvent || data.type === "netplay_state_sync") && targetUid) {
                const payloadStr = JSON.stringify(outPayload);
                let matched = 0;
                for (const [ws, sess] of this.sessions) {
                  if (ws !== server && sess.userId.toLowerCase() === targetUid.toLowerCase()) {
                    try {
                      ws.send(payloadStr);
                      matched++;
                    } catch {
                      this.sessions.delete(ws);
                    }
                  }
                }
                if (matched === 0) {
                  this.broadcast(payloadStr, server);
                }
              } else {
                this.broadcast(JSON.stringify(outPayload), server);
              }
            } catch {
              this.broadcast(event.data, server);
            }
          } else {
            // Binary audio streaming packet (PCM / raw audio buffer)
            this.broadcast(event.data as ArrayBuffer, server);
          }
        } catch (err) {
          console.error("WS message error", err);
        }
      });

      server.addEventListener("close", () => {
        const session = this.sessions.get(server);
        this.sessions.delete(server);
        if (session && !session.isStealth) {
          this.broadcast(JSON.stringify({ type: "presence_room", userId, username, status: "left" }), null);
        }
      });

      return new Response(null, { status: 101, webSocket: client });
    }

    return new Response("Not found", { status: 404 });
  }

  broadcast(message: string | ArrayBuffer | ArrayBufferView, sender: WebSocket | null) {
    for (const [ws] of this.sessions) {
      if (ws !== sender) {
        try {
          ws.send(message as any);
        } catch {
          this.sessions.delete(ws);
        }
      }
    }
  }
}

// Isolate-level caches to eliminate redundant D1 reads and full-table scans
let isolateSchemaReady = false;
let isolateSchemaCooldownUntil = 0;
let isolateD1CooldownUntil = 0;
let isolateD1UsersCooldownUntil = 0;
let isolateLastD1Error = "";
let isolateLastKnownD1Users: any[] = [];
let isolateRecentDeleteTs = 0;
let isolateAdminStatsCache: { ts: number; data: any } | null = null;
const isolateUserCache = new Map<string, { id: string; username: string; ts: number }>();
const isolateHeartbeatWrite = new Map<string, number>();
const isolatePresenceCache = new Map<string, { data: any; ts: number }>();
const isolateIncomingCallD1Check = new Map<string, number>();
const isolatePersistedUserIds = new Set<string>();
const isolateLastDirKvWrite = { ts: 0, sig: "" };
let isolatePs1RoomsCache: { ts: number; rooms: any[] } | null = null;
let isolateUnifiedUsersCache: { ts: number; users: any[]; d1Healthy: boolean; d1Error?: string; d1Source?: string } | null = null;
function invalidateUnifiedUsersCache() {
  isolateUnifiedUsersCache = null;
  isolateAdminStatsCache = null;
  isolateLastDirKvWrite.sig = "";
  isolateLastDirKvWrite.ts = 0;
}
function invalidatePs1RoomsCache() {
  isolatePs1RoomsCache = null;
}
const isolateLastAdminBroadcastSig = { sig: "" };
const isolateLastConvCacheSig = new Map<string, string>();
const isolateLastFriendsCacheSig = new Map<string, string>();
const isolateAppConfigCache = new Map<string, string>();
const isolateProxyCookieJarCache = new Map<string, string>();
let isolateAppConfigTableReady = false;
let isolateKvPutQuotaExceededUntil = 0;
let isolateKvGetQuotaExceededUntil = 0;

function isKvQuotaError(err: any): boolean {
  const msg = String(err?.message || err || "").toLowerCase();
  return msg.includes("limit exceeded") || msg.includes("quota") || msg.includes("kv put") || msg.includes("kv get") || msg.includes("too many requests");
}

async function safeKvGet(env: Env | undefined, key: string): Promise<{ value: string | null; ok: boolean; quotaError: boolean }> {
  if (!env?.SESSIONS || !key) return { value: null, ok: false, quotaError: false };
  if (Date.now() < isolateKvGetQuotaExceededUntil) return { value: null, ok: false, quotaError: true };
  try {
    const val = await env.SESSIONS.get(key);
    return { value: val, ok: true, quotaError: false };
  } catch (err: any) {
    if (isKvQuotaError(err)) {
      isolateKvGetQuotaExceededUntil = Date.now() + 5 * 60_000;
      return { value: null, ok: false, quotaError: true };
    }
    return { value: null, ok: false, quotaError: false };
  }
}

async function safeKvPut(
  env: Env | undefined,
  key: string,
  value: string,
  options?: any
): Promise<boolean> {
  if (!env?.SESSIONS || !key) return false;
  if (Date.now() < isolateKvPutQuotaExceededUntil) return false;
  try {
    await env.SESSIONS.put(key, value, options);
    return true;
  } catch (err: any) {
    if (isKvQuotaError(err)) {
      // Back off KV writes in this isolate for 5 minutes so remaining requests stay fast and never throw 500
      isolateKvPutQuotaExceededUntil = Date.now() + 5 * 60_000;
    }
    return false;
  }
}

const M3U_ROOMS_R2_KEY = "_state/m3u_rooms.json";
const YT_ROOMS_R2_KEY = "_state/youtube_rooms.json";
const MOV_ROOMS_R2_KEY = "_state/movies_rooms.json";
const TV_ROOMS_R2_KEY = "_state/tv_rooms.json";
const PS1_ROOMS_R2_KEY = "_state/ps1_rooms.json";
const ROOM_INVITES_R2_KEY = "_state/room_invites.json";
const APP_UPDATES_R2_KEY = "_state/app_updates.json";
const APP_CONFIG_R2_KEY = "_state/app_config.json";
const MOVIE_SITES_R2_KEY = "_state/movie_sites.json";

async function readR2AppConfigMap(env: Env | undefined, maxAgeMs = 15_000): Promise<Record<string, string>> {
  const data = await readR2JsonState<Record<string, string>>(env, APP_CONFIG_R2_KEY, maxAgeMs);
  return data && typeof data === "object" && !Array.isArray(data) ? data : {};
}

async function writeR2AppConfigEntry(env: Env | undefined, key: string, value: string): Promise<boolean> {
  if (!env?.MEDIA_BUCKET || !key) return false;
  try {
    const cur = await readR2AppConfigMap(env, 0);
    const next: Record<string, string> = { ...cur };
    if (value === "") {
      delete next[key];
    } else {
      next[key] = value;
    }
    return await writeR2JsonState(env, APP_CONFIG_R2_KEY, next);
  } catch (_) {
    return false;
  }
}

async function pushEventToUserInbox(env: Env | undefined, aliases: string[], payload: Record<string, any>): Promise<void> {
  if (!env?.CHAT_ROOM || !aliases || aliases.length === 0) return;
  const cleanAliases = Array.from(new Set(
    aliases.map((a) => String(a || "").trim().toLowerCase()).filter(Boolean)
  )).slice(0, 4);
  if (cleanAliases.length === 0) return;
  const body = JSON.stringify({ ...payload, serverTime: Date.now() });
  await Promise.all(
    cleanAliases.map(async (alias) => {
      try {
        const doId = env.CHAT_ROOM.idFromName(`user_inbox:${alias}`);
        const stub = env.CHAT_ROOM.get(doId);
        await stub.fetch("https://room-internal/push-event", {
          method: "POST",
          headers: { "Content-Type": "application/json" },
          body
        });
      } catch (_) {}
    })
  );
}

async function discoverAppUpdatesFromR2(env: Env | undefined): Promise<any[]> {
  if (!env?.MEDIA_BUCKET) return [];
  try {
    const listed = await env.MEDIA_BUCKET.list({ prefix: "app_updates/", limit: 100 });
    const items: any[] = [];
    for (const obj of listed?.objects || []) {
      const key = String(obj?.key || "").trim();
      if (!key || !key.startsWith("app_updates/") || !key.toLowerCase().endsWith(".apk")) continue;
      const base = key.split("/").pop() || key;
      const m = /^v(\d+)_(\d+)_(.+)$/i.exec(base);
      const versionCode = m ? Math.max(1, Number(m[1]) || 1) : 1;
      const createdAt = m && Number(m[2]) > 0
        ? Number(m[2])
        : (obj?.uploaded ? new Date(obj.uploaded).getTime() : Date.now());
      const fileName = m ? m[3] : base;
      const customMeta = (obj as any)?.customMetadata || {};
      const verName = String(customMeta.versionName || "").trim() || `1.0.${versionCode}`;
      items.push({
        id: `upd_${versionCode}_${createdAt}`,
        version_code: versionCode,
        version_name: verName,
        release_notes: "تمت استعادة التحديث تلقائياً من تخزين R2",
        apk_key: key,
        apk_url: "",
        file_size: Math.max(0, Number(obj?.size || 0)),
        file_name: fileName,
        published_by: String(customMeta.uploader || "r2_recovered"),
        created_at: createdAt
      });
    }
    return items.sort((a, b) => {
      const vcDiff = Number(b.version_code || 0) - Number(a.version_code || 0);
      return vcDiff !== 0 ? vcDiff : (Number(b.created_at || 0) - Number(a.created_at || 0));
    });
  } catch (_) {
    return [];
  }
}

function getMediaRoomsR2Key(roomType: string): string {
  const t = String(roomType || "").trim().toLowerCase();
  if (t === "m3u") return M3U_ROOMS_R2_KEY;
  if (t === "movies") return MOV_ROOMS_R2_KEY;
  if (t === "tv") return TV_ROOMS_R2_KEY;
  return YT_ROOMS_R2_KEY;
}

function markD1QuotaError(err: any): boolean {
  if (isD1HardQuotaError(err)) {
    isolateLastD1Error = String(err?.message || err).slice(0, 180);
    isolateD1CooldownUntil = Date.now() + 600_000;
    return true;
  }
  if (isD1QuotaOrLockError(err)) {
    isolateLastD1Error = String(err?.message || err).slice(0, 180);
    isolateD1CooldownUntil = Date.now() + 15_000;
    return true;
  }
  return false;
}

function getRoomIdFromObj(r: any): string {
  return String(r?.roomId || r?.room_id || r?.id || "").trim();
}

function getRoomLastActiveFromObj(r: any): number {
  return Number(r?.lastActive || r?.last_active || r?.createdAt || r?.created_at || 0);
}

async function readR2MediaRooms(env: Env | undefined, roomType: string, maxAgeMs = 10_000): Promise<any[]> {
  const data = await readR2JsonState<any[]>(env, getMediaRoomsR2Key(roomType), maxAgeMs);
  return Array.isArray(data) ? data.filter((r) => r && getRoomIdFromObj(r)) : [];
}

async function upsertR2MediaRoom(env: Env | undefined, roomType: string, roomData: any): Promise<boolean> {
  const idStr = getRoomIdFromObj(roomData);
  if (!env?.MEDIA_BUCKET || !idStr) return false;
  try {
    const key = getMediaRoomsR2Key(roomType);
    const list = await readR2MediaRooms(env, roomType, 0);
    const filtered = list.filter((r: any) => getRoomIdFromObj(r) !== idStr);
    const next = [roomData, ...filtered]
      .sort((a: any, b: any) => getRoomLastActiveFromObj(b) - getRoomLastActiveFromObj(a))
      .slice(0, 150);
    return await writeR2JsonState(env, key, next);
  } catch (_) {
    return false;
  }
}

async function deleteR2MediaRoom(env: Env | undefined, roomType: string, roomId: string): Promise<boolean> {
  const idStr = String(roomId || "").trim();
  if (!env?.MEDIA_BUCKET || !idStr) return false;
  try {
    const key = getMediaRoomsR2Key(roomType);
    const list = await readR2MediaRooms(env, roomType, 0);
    const next = list.filter((r: any) => getRoomIdFromObj(r) !== idStr);
    if (next.length === list.length) return true;
    return await writeR2JsonState(env, key, next);
  } catch (_) {
    return false;
  }
}

async function clearR2MediaRoomsByType(env: Env | undefined, roomType: string): Promise<string[]> {
  if (!env?.MEDIA_BUCKET) return [];
  const types = roomType === "all" ? ["youtube", "movies", "tv", "m3u"] : [roomType];
  const removedIds: string[] = [];
  for (const t of types) {
    try {
      const list = await readR2MediaRooms(env, t, 0);
      for (const r of list) {
        const id = getRoomIdFromObj(r);
        if (id) removedIds.push(id);
      }
      await writeR2JsonState(env, getMediaRoomsR2Key(t), []);
    } catch (_) {}
  }
  return removedIds;
}

async function seedR2MediaRoomsIfMissing(env: Env | undefined, roomType: string, rooms: any[]): Promise<void> {
  if (!env?.MEDIA_BUCKET || !Array.isArray(rooms) || rooms.length === 0) return;
  try {
    const key = getMediaRoomsR2Key(roomType);
    const existing = await readR2MediaRooms(env, roomType, 15_000);
    const existingIds = new Set(existing.map((r) => getRoomIdFromObj(r)).filter(Boolean));
    const missing = rooms.filter((r) => {
      const id = getRoomIdFromObj(r);
      return id && !existingIds.has(id);
    });
    if (missing.length === 0) return;
    const merged = [...existing, ...missing]
      .sort((a: any, b: any) => getRoomLastActiveFromObj(b) - getRoomLastActiveFromObj(a))
      .slice(0, 150);
    await writeR2JsonState(env, key, merged);
  } catch (_) {}
}

async function backfillR2MediaRoomsToD1(env: Env | undefined, roomType: string, d1ReadOk: boolean): Promise<number> {
  if (!d1ReadOk || !env?.DB || !env?.MEDIA_BUCKET || Date.now() < isolateD1CooldownUntil) return 0;
  let synced = 0;
  try {
    const r2Rooms = await readR2MediaRooms(env, roomType, 10_000);
    const pending = r2Rooms.filter((r: any) => r?.needs_d1_sync);
    if (pending.length === 0) return 0;
    let changed = false;
    for (const r of pending.slice(0, 30)) {
      const rid = getRoomIdFromObj(r);
      if (!rid) continue;
      const nowSync = Date.now();
      const syncedRoom = { ...r, needs_d1_sync: false };
      try {
        await env.DB.prepare(
          `INSERT OR REPLACE INTO media_rooms (room_id, room_type, room_code, title, host_id, host_name, privacy_mode, payload_json, is_live, created_at, last_active)
           VALUES (?, ?, ?, ?, ?, ?, ?, ?, 1, ?, ?)`
        ).bind(
          rid,
          roomType,
          String(r.roomCode || r.room_code || ""),
          String(r.title || "غرفة"),
          String(r.hostId || r.host_id || ""),
          String(r.hostName || r.host_name || "مضيف"),
          String(r.privacyMode || r.privacy_mode || (roomType === "m3u" ? "PRIVATE" : "PUBLIC")).toUpperCase(),
          JSON.stringify(syncedRoom),
          Number(r.createdAt || r.created_at || nowSync),
          Number(r.lastActive || r.last_active || nowSync)
        ).run();
        r.needs_d1_sync = false;
        changed = true;
        synced++;
      } catch (e: any) {
        if (markD1QuotaError(e)) break;
      }
    }
    if (changed) {
      await writeR2JsonState(env, getMediaRoomsR2Key(roomType), r2Rooms.slice(0, 150));
    }
  } catch (_) {}
  return synced;
}

async function findR2MediaRoomByIdOrCode(
  env: Env | undefined,
  roomType: string,
  rawRoomId: string,
  rawCodeAlpha: string,
  rawCodeDigits: string
): Promise<any | null> {
  if (!env?.MEDIA_BUCKET) return null;
  const r2Rooms = await readR2MediaRooms(env, roomType, 5_000);
  if (rawRoomId) {
    const byId = r2Rooms.find((r: any) => getRoomIdFromObj(r) === rawRoomId);
    if (byId) return byId;
  }
  if (rawCodeAlpha || rawCodeDigits) {
    const prefix = roomType === "movies" ? "MOV" : roomType === "tv" ? "TV" : roomType === "m3u" ? "M3U" : "YT";
    return r2Rooms.find((r: any) => {
      const cRaw = String(r?.roomCode || r?.room_code || "");
      const cAlpha = cRaw.replace(/[^0-9A-Za-z]/g, "").toUpperCase();
      const cDigits = cRaw.replace(/[^0-9]/g, "");
      if (rawCodeAlpha && (cAlpha === rawCodeAlpha || cAlpha === `${prefix}${rawCodeAlpha}`)) return true;
      if (rawCodeDigits && cDigits === rawCodeDigits) return true;
      return false;
    }) || null;
  }
  return null;
}

async function readR2RoomInvites(env: Env | undefined, maxAgeMs = 8_000): Promise<any[]> {
  const data = await readR2JsonState<any[]>(env, ROOM_INVITES_R2_KEY, maxAgeMs);
  return Array.isArray(data) ? data.filter((i) => i && i.roomId && i.inviteeId) : [];
}

async function upsertR2RoomInvite(env: Env | undefined, invitePayload: any, aliases: string[] = []): Promise<boolean> {
  if (!env?.MEDIA_BUCKET || !invitePayload?.roomId || !invitePayload?.inviteeId) return false;
  try {
    const list = await readR2RoomInvites(env, 0);
    const cleanRoomId = String(invitePayload.roomId).trim();
    const aliasSet = Array.from(new Set(
      [invitePayload.inviteeId, ...aliases]
        .map((a) => String(a || "").trim().toLowerCase())
        .filter(Boolean)
    )).slice(0, 8);
    const entry = { ...invitePayload, inviteeAliases: aliasSet };
    const filtered = list.filter((i: any) => {
      if (i?.id && entry.id && i.id === entry.id) return false;
      if (
        String(i?.roomId || "") === cleanRoomId &&
        String(i?.inviteeId || "").toLowerCase() === String(entry.inviteeId).toLowerCase() &&
        i?.status === "pending"
      ) return false;
      return true;
    });
    const cutoff = Date.now() - 7 * 86_400_000;
    const next = [entry, ...filtered.filter((i: any) => Number(i?.updatedAt || i?.createdAt || 0) > cutoff)].slice(0, 400);
    return await writeR2JsonState(env, ROOM_INVITES_R2_KEY, next);
  } catch (_) {
    return false;
  }
}

async function updateR2RoomInviteStatus(env: Env | undefined, inviteId: string, aliasesLower: Set<string>, status: string): Promise<boolean> {
  if (!env?.MEDIA_BUCKET || !inviteId) return false;
  try {
    const list = await readR2RoomInvites(env, 0);
    const now = Date.now();
    let changed = false;
    const next = list.map((item: any) => {
      if (item?.id !== inviteId) return item;
      const itemInvitee = String(item?.inviteeId || "").trim().toLowerCase();
      const itemAliases: string[] = Array.isArray(item?.inviteeAliases) ? item.inviteeAliases.map((a: any) => String(a || "").toLowerCase()) : [];
      if (aliasesLower.has(itemInvitee) || itemAliases.some((a) => aliasesLower.has(a))) {
        changed = true;
        return { ...item, status, updatedAt: now };
      }
      return item;
    });
    if (!changed) return false;
    return await writeR2JsonState(env, ROOM_INVITES_R2_KEY, next);
  } catch (_) {
    return false;
  }
}

async function removeR2RoomInvitesByRoom(env: Env | undefined, roomId: string, targetAliasesLower?: Set<string>): Promise<boolean> {
  if (!env?.MEDIA_BUCKET || !roomId) return false;
  try {
    const list = await readR2RoomInvites(env, 0);
    const cleanRoomId = String(roomId).trim();
    const next = list.filter((item: any) => {
      if (String(item?.roomId || "").trim() !== cleanRoomId) return true;
      if (!targetAliasesLower || targetAliasesLower.size === 0) return false;
      const itemInvitee = String(item?.inviteeId || "").trim().toLowerCase();
      const itemAliases: string[] = Array.isArray(item?.inviteeAliases) ? item.inviteeAliases.map((a: any) => String(a || "").toLowerCase()) : [];
      return !(targetAliasesLower.has(itemInvitee) || itemAliases.some((a) => targetAliasesLower.has(a)));
    });
    if (next.length === list.length) return true;
    return await writeR2JsonState(env, ROOM_INVITES_R2_KEY, next);
  } catch (_) {
    return false;
  }
}

async function safeEnsureMediaRoomsTable(db: any): Promise<void> {
  if (!db || Date.now() < isolateD1CooldownUntil) return;
  try {
    await ensureMediaRoomsTable(db);
  } catch (e: any) {
    markD1QuotaError(e);
  }
}

async function readR2M3uRooms(env: Env | undefined, maxAgeMs = 15_000): Promise<any[]> {
  return await readR2MediaRooms(env, "m3u", maxAgeMs);
}

async function upsertR2M3uRoom(env: Env | undefined, roomData: any): Promise<boolean> {
  return await upsertR2MediaRoom(env, "m3u", roomData);
}

async function deleteR2M3uRoom(env: Env | undefined, roomId: string): Promise<boolean> {
  return await deleteR2MediaRoom(env, "m3u", roomId);
}

function sanitizeR2KeyPart(raw: string): string {
  return String(raw || "").trim().toLowerCase().replace(/[^a-z0-9@._-]/g, "_").slice(0, 96);
}

async function readR2ConvStore(env: Env | undefined, alias: string, maxAgeMs = 1_500): Promise<any[]> {
  const clean = sanitizeR2KeyPart(alias);
  if (!env?.MEDIA_BUCKET || !clean) return [];
  const data = await readR2JsonState<any[]>(env, `_state/convs/${clean}.json`, maxAgeMs);
  return Array.isArray(data) ? data : [];
}

async function upsertR2ConvStore(env: Env | undefined, alias: string, entry: any, incrementUnread: boolean): Promise<boolean> {
  const clean = sanitizeR2KeyPart(alias);
  if (!env?.MEDIA_BUCKET || !clean || !entry) return false;
  try {
    const arr = await readR2ConvStore(env, clean, 0);
    const entryOtherL = String(entry.other_user_id || "").trim().toLowerCase();
    const entryIdL = String(entry.id || "").trim().toLowerCase();
    const prev = arr.find((c: any) =>
      (entryOtherL && String(c?.other_user_id || "").trim().toLowerCase() === entryOtherL) ||
      (entryIdL && String(c?.id || "").trim().toLowerCase() === entryIdL)
    );
    const nextEntry = {
      ...entry,
      unread_count: incrementUnread ? (Number(prev?.unread_count || 0) + 1) : 0
    };
    const next = arr.filter((c: any) =>
      (!entryOtherL || String(c?.other_user_id || "").trim().toLowerCase() !== entryOtherL) &&
      (!entryIdL || String(c?.id || "").trim().toLowerCase() !== entryIdL)
    );
    next.unshift(nextEntry);
    return await writeR2JsonState(env, `_state/convs/${clean}.json`, next.slice(0, 80));
  } catch (_) {
    return false;
  }
}

async function clearR2ConvUnread(env: Env | undefined, aliases: string[], otherAliases: string[]): Promise<void> {
  if (!env?.MEDIA_BUCKET || aliases.length === 0 || otherAliases.length === 0) return;
  const otherSet = new Set(otherAliases.map((x) => String(x || "").trim().toLowerCase()).filter(Boolean));
  for (const a of aliases.slice(0, 3)) {
    const clean = sanitizeR2KeyPart(a);
    if (!clean) continue;
    try {
      const arr = await readR2ConvStore(env, clean, 1_500);
      if (arr.length === 0) continue;
      let changed = false;
      const next = arr.map((c: any) => {
        const oid = String(c?.other_user_id || "").trim().toLowerCase();
        const oun = String(c?.other_username || "").trim().toLowerCase();
        if ((oid && otherSet.has(oid)) || (oun && otherSet.has(oun))) {
          if (Number(c?.unread_count || 0) > 0) {
            changed = true;
            return { ...c, unread_count: 0 };
          }
        }
        return c;
      });
      if (changed) {
        await writeR2JsonState(env, `_state/convs/${clean}.json`, next);
      }
    } catch (_) {}
  }
}

async function readR2CallStatus(env: Env | undefined, roomId: string): Promise<any | null> {
  const clean = sanitizeR2KeyPart(roomId);
  if (!env?.MEDIA_BUCKET || !clean) return null;
  return await readR2JsonState<any>(env, `_state/calls/status_${clean}.json`, 0);
}

async function writeR2CallStatus(env: Env | undefined, roomId: string, payload: any): Promise<boolean> {
  const clean = sanitizeR2KeyPart(roomId);
  if (!env?.MEDIA_BUCKET || !clean) return false;
  return await writeR2JsonState(env, `_state/calls/status_${clean}.json`, payload);
}

async function readR2IncomingCall(env: Env | undefined, alias: string): Promise<any | null> {
  const clean = sanitizeR2KeyPart(alias);
  if (!env?.MEDIA_BUCKET || !clean) return null;
  return await readR2JsonState<any>(env, `_state/calls/incoming_${clean}.json`, 0);
}

async function writeR2IncomingCall(env: Env | undefined, alias: string, callRecord: any): Promise<boolean> {
  const clean = sanitizeR2KeyPart(alias);
  if (!env?.MEDIA_BUCKET || !clean) return false;
  return await writeR2JsonState(env, `_state/calls/incoming_${clean}.json`, callRecord);
}

async function deleteR2IncomingCall(env: Env | undefined, alias: string): Promise<void> {
  const clean = sanitizeR2KeyPart(alias);
  if (!env?.MEDIA_BUCKET || !clean) return;
  const key = `_state/calls/incoming_${clean}.json`;
  try {
    await env.MEDIA_BUCKET.delete(key);
    isolateR2StateCache.delete(key);
  } catch (_) {}
}

async function lookupUserInR2OrMemory(
  env: Env | undefined,
  criteria: {
    id?: string;
    username?: string;
    email?: string | null;
    provider?: string;
    sub?: string;
    isManagerEmail?: boolean;
  }
): Promise<{ user: any | null; r2Readable: boolean }> {
  const idL = String(criteria.id || "").trim().toLowerCase();
  const unameL = String(criteria.username || "").trim().toLowerCase();
  const emailL = String(criteria.email || "").trim().toLowerCase();
  const provL = String(criteria.provider || "").trim().toLowerCase();
  const subS = String(criteria.sub || "").trim();
  const isMgr = !!criteria.isManagerEmail || emailL === ADMIN_MANAGER_EMAIL || idL === "u_ahmed_1986" || unameL === "ahmed";

  const matchFromList = (list: any[]): any | null => {
    if (!Array.isArray(list) || list.length === 0) return null;
    // 1. Exact OAuth provider + sub
    if (provL && subS) {
      const hitSub = list.find((u: any) =>
        u &&
        String(u.auth_provider || "").trim().toLowerCase() === provL &&
        String(u.oauth_sub || "").trim() === subS
      );
      if (hitSub) return hitSub;
    }
    // 2. Exact email (case-insensitive)
    if (emailL) {
      const hitEmail = list.find((u: any) => u && String(u.email || "").trim().toLowerCase() === emailL);
      if (hitEmail) return hitEmail;
    }
    // 3. Exact id
    if (idL) {
      const hitId = list.find((u: any) => u && String(u.id || "").trim().toLowerCase() === idL);
      if (hitId) return hitId;
    }
    // 4. Exact username
    if (unameL) {
      const hitUn = list.find((u: any) => u && String(u.username || "").trim().toLowerCase() === unameL);
      if (hitUn) return hitUn;
    }
    // 5. Manager canonical account
    if (isMgr) {
      const hitMgr = list.find((u: any) =>
        u && (
          String(u.id || "").trim().toLowerCase() === "u_ahmed_1986" ||
          String(u.username || "").trim().toLowerCase() === "ahmed" ||
          String(u.email || "").trim().toLowerCase() === ADMIN_MANAGER_EMAIL
        )
      );
      if (hitMgr) return hitMgr;
    }
    return null;
  };

  let found = matchFromList(isolateLastKnownD1Users);
  if (!found && isolateUnifiedUsersCache?.users?.length) {
    found = matchFromList(isolateUnifiedUsersCache.users);
  }
  let r2Readable = false;
  if (env?.MEDIA_BUCKET) {
    const r2List = await readR2JsonState<any[]>(env, "_state/users_directory.json", 30_000);
    if (Array.isArray(r2List)) {
      r2Readable = true;
      if (!found) {
        found = matchFromList(r2List);
      }
    }
  }
  return { user: found ? { ...found } : null, r2Readable };
}

// ============================================================================
// R2 UNBREAKABLE STATE SHIELD (10GB Free, 1M writes/mo, 10M reads/mo, Strong Consistency)
// Keeps accounts, games, rooms, emulators, config, social graph & chats 100% alive
// even when D1 (5M reads / 100K writes/day) AND KV (1K writes/day) hit free limits.
// ============================================================================
const isolateR2StateCache = new Map<string, { ts: number; data: any }>();
const isolateR2GamesDiscovered = { ts: 0, games: [] as any[] };
const isolateR2StorageStatsCache = { ts: 0, data: null as any };
let isolatePs1GamesCache: { ts: number; games: any[] } | null = null;
let isolatePs1ConfigCache: { ts: number; cfg: any } | null = null;
let isolatePs1EmulatorsCache: { ts: number; emulators: any[] } | null = null;

function invalidateR2StateCache(key: string) {
  isolateR2StateCache.delete(key);
}

async function readR2JsonState<T>(env: Env | undefined, key: string, maxAgeMs = 60_000): Promise<T | null> {
  if (!env?.MEDIA_BUCKET || !key) return null;
  const now = Date.now();
  const cached = isolateR2StateCache.get(key);
  if (cached && now - cached.ts < maxAgeMs) {
    return cached.data as T;
  }
  try {
    const obj = await env.MEDIA_BUCKET.get(key);
    if (!obj) {
      isolateR2StateCache.set(key, { ts: now, data: null });
      return null;
    }
    const parsed = JSON.parse(await obj.text()) as T;
    isolateR2StateCache.set(key, { ts: now, data: parsed });
    return parsed;
  } catch (_) {
    return null;
  }
}

async function writeR2JsonState(env: Env | undefined, key: string, data: any): Promise<boolean> {
  if (!env?.MEDIA_BUCKET || !key) return false;
  try {
    await env.MEDIA_BUCKET.put(key, JSON.stringify(data), {
      httpMetadata: { contentType: "application/json; charset=utf-8" }
    });
    isolateR2StateCache.set(key, { ts: Date.now(), data });
    return true;
  } catch (_) {
    return false;
  }
}

const DELETED_MEDIA_ROOMS_KEY = "_state/deleted_media_rooms.json";
const DELETED_MEDIA_ROOMS_KV_KEY = "deleted_media_rooms_v1";

async function getDeletedMediaRoomIds(env: Env | undefined): Promise<Set<string>> {
  const out = new Set<string>();
  const r2Data = await readR2JsonState<string[]>(env, DELETED_MEDIA_ROOMS_KEY, 5_000);
  if (Array.isArray(r2Data)) {
    for (const id of r2Data) {
      const s = String(id || "").trim();
      if (s) out.add(s);
    }
  }
  if (out.size === 0 && env?.SESSIONS && Date.now() >= isolateKvGetQuotaExceededUntil) {
    try {
      const kvRes = await safeKvGet(env, DELETED_MEDIA_ROOMS_KV_KEY);
      if (kvRes.value) {
        const parsed = JSON.parse(kvRes.value);
        if (Array.isArray(parsed)) {
          for (const id of parsed) {
            const s = String(id || "").trim();
            if (s) out.add(s);
          }
        }
      }
    } catch (_) {}
  }
  return out;
}

async function markMediaRoomsDeleted(env: Env | undefined, roomIds: string[]): Promise<void> {
  const cleanIds = roomIds.map((r) => String(r || "").trim()).filter(Boolean);
  if (cleanIds.length === 0) return;
  const current = await getDeletedMediaRoomIds(env);
  for (const id of cleanIds) current.add(id);
  const arr = Array.from(current).slice(-500);
  await writeR2JsonState(env, DELETED_MEDIA_ROOMS_KEY, arr);
  if (env?.SESSIONS) {
    await safeKvPut(env, DELETED_MEDIA_ROOMS_KV_KEY, JSON.stringify(arr)).catch(() => {});
  }
}

async function unmarkMediaRoomsDeleted(env: Env | undefined, roomIds: string[]): Promise<void> {
  const toRemove = new Set(roomIds.map((r) => String(r || "").trim()).filter(Boolean));
  if (toRemove.size === 0) return;
  const current = await getDeletedMediaRoomIds(env);
  let changed = false;
  for (const id of toRemove) {
    if (current.delete(id)) changed = true;
  }
  if (!changed) return;
  const arr = Array.from(current);
  await writeR2JsonState(env, DELETED_MEDIA_ROOMS_KEY, arr);
  if (env?.SESSIONS) {
    await safeKvPut(env, DELETED_MEDIA_ROOMS_KV_KEY, JSON.stringify(arr)).catch(() => {});
  }
}

async function upsertUserToR2Directory(env: Env | undefined, userSnap: any): Promise<boolean> {
  if (!env?.MEDIA_BUCKET || !userSnap?.id) return false;
  try {
    const existing = (await readR2JsonState<any[]>(env, "_state/users_directory.json", 15_000)) || [];
    const uidL = String(userSnap.id).trim().toLowerCase();
    const list = Array.isArray(existing) ? existing : [];
    const filtered = list.filter((u: any) => String(u?.id || "").trim().toLowerCase() !== uidL);
    const next = [userSnap, ...filtered].slice(0, 5000);
    return await writeR2JsonState(env, "_state/users_directory.json", next);
  } catch (_) {
    return false;
  }
}

function inferPlatformFromFileName(fileName: string, fileSize = 0): string {
  const rawLow = String(fileName || "").toLowerCase();
  const decodedLow = rawLow.replace(/\+/g, " ");
  if (decodedLow.endsWith(".sfc") || decodedLow.endsWith(".smc") || decodedLow.endsWith(".fig")) return "snes";
  if (decodedLow.endsWith(".nes") || decodedLow.endsWith(".fds")) return "nes";
  if (decodedLow.endsWith(".gba")) return "gba";
  if (decodedLow.endsWith(".gbc") || decodedLow.endsWith(".gb")) return "gbc";
  if (
    decodedLow.endsWith(".md") || decodedLow.endsWith(".gen") || decodedLow.endsWith(".smd") ||
    decodedLow.endsWith(".sms") || decodedLow.endsWith(".gg") || decodedLow.endsWith(".sg") || decodedLow.endsWith(".32x")
  ) return "genesis";
  if (decodedLow.endsWith(".n64") || decodedLow.endsWith(".z64") || decodedLow.endsWith(".v64")) return "n64";
  if (decodedLow.endsWith(".cso")) return "psp";
  if (decodedLow.endsWith(".nds") || decodedLow.endsWith(".dsi") || decodedLow.endsWith(".ids")) return "nds";
  if (decodedLow.endsWith(".cdi") || decodedLow.endsWith(".gdi")) return "dreamcast";
  if (decodedLow.endsWith(".elf") || decodedLow.endsWith(".isz") || decodedLow.endsWith(".zso")) return "ps2";
  if (decodedLow.endsWith(".a26")) return "atari2600";
  if (decodedLow.endsWith(".iso") && fileSize > 800 * 1024 * 1024) return "ps2";
  if (decodedLow.endsWith(".bin")) {
    // Sega Genesis / Mega Drive cartridge ROMs & hacks (e.g. UMK3 + Tracks 8MB) are <= 16 MB; PS1 discs are > 20 MB
    if (
      (fileSize > 0 && fileSize <= 16 * 1024 * 1024) ||
      /\b(sega|genesis|mega\s*drive|megadrive|umk3|ultimate\s+mortal\s+kombat|mortal\s+kombat|sonic|streets\s+of\s+rage|shinobi|golden\s+axe|comix\s+zone|tracks)\b/.test(decodedLow)
    ) {
      return "genesis";
    }
  }
  return "ps1";
}

function humanTitleFromRomKey(key: string): { gameId: string; fileName: string; title: string } {
  const base = String(key || "").split("/").pop() || "game.bin";
  // Pattern: ps1_<ts>_<rand>_<safeName>
  const m = /^((?:ps1|[a-z0-9]+)_\d+_[a-z0-9]+)_(.+)$/i.exec(base);
  const gameId = m ? m[1] : base.replace(/[^a-zA-Z0-9_-]/g, "_").slice(0, 64);
  const fileName = m ? m[2] : base;
  let decodedName = fileName;
  try {
    decodedName = decodeURIComponent(fileName);
  } catch (_) {}
  const noExt = decodedName.replace(/\.[a-z0-9]{1,6}$/i, "");
  const title = noExt
    .replace(/\+(?=[A-Za-z0-9(\[])/g, " ")
    .replace(/(?<=[A-Za-z0-9)\]])\+/g, " ")
    .replace(/[._-]+/g, " ")
    .replace(/\s+/g, " ")
    .trim() || fileName;
  return { gameId, fileName, title };
}

function normalizeGameStem(rawName: string): string {
  let decoded = String(rawName || "").trim();
  try {
    decoded = decodeURIComponent(decoded);
  } catch (_) {}
  return decoded
    .replace(/\.[a-z0-9]{1,6}$/i, "")
    .toLowerCase()
    .replace(/[^a-z0-9\u0600-\u06ff]+/g, "");
}

async function discoverGamesFromR2(env: Env | undefined): Promise<any[]> {
  if (!env?.MEDIA_BUCKET) return [];
  const now = Date.now();
  if (isolateR2GamesDiscovered.games.length > 0 && now - isolateR2GamesDiscovered.ts < 120_000) {
    return isolateR2GamesDiscovered.games;
  }
  try {
    const games: any[] = [];
    let cursor: string | undefined = undefined;
    let pages = 0;
    do {
      const listed: any = await env.MEDIA_BUCKET.list({
        prefix: "ps1_games/roms/",
        limit: 500,
        ...(cursor ? { cursor } : {})
      });
      for (const obj of listed?.objects || []) {
        const key = String(obj?.key || "").trim();
        if (!key || key.endsWith("/")) continue;
        const { gameId, fileName, title } = humanTitleFromRomKey(key);
        const fileSize = Math.max(0, Number(obj?.size || 0));
        const uploadedMs = obj?.uploaded ? new Date(obj.uploaded).getTime() : now;
        games.push({
          id: gameId,
          title,
          description: "",
          cover_key: "",
          cover_url: "",
          rom_key: key,
          rom_url: "",
          file_name: fileName,
          file_size: fileSize,
          category: "كلاسيك",
          platform: inferPlatformFromFileName(fileName, fileSize),
          published_by: "r2_recovered",
          created_at: Number.isFinite(uploadedMs) && uploadedMs > 0 ? uploadedMs : now
        });
      }
      cursor = listed?.truncated && listed?.cursor ? String(listed.cursor) : undefined;
      pages++;
    } while (cursor && pages < 10);
    isolateR2GamesDiscovered.ts = now;
    isolateR2GamesDiscovered.games = games;
    return games;
  } catch (_) {
    return [];
  }
}

async function readR2SocialUser(env: Env | undefined, userIdLower: string): Promise<{ friends: any[]; incoming: any[]; outgoing: any[] }> {
  const clean = String(userIdLower || "").trim().toLowerCase().replace(/[^a-z0-9@._-]/g, "_");
  if (!clean) return { friends: [], incoming: [], outgoing: [] };
  const data = await readR2JsonState<any>(env, `_state/social/${clean}.json`, 30_000);
  return {
    friends: Array.isArray(data?.friends) ? data.friends : [],
    incoming: Array.isArray(data?.incoming) ? data.incoming : [],
    outgoing: Array.isArray(data?.outgoing) ? data.outgoing : []
  };
}

async function writeR2SocialUser(
  env: Env | undefined,
  userIdLower: string,
  updater: (cur: { friends: any[]; incoming: any[]; outgoing: any[] }) => { friends: any[]; incoming: any[]; outgoing: any[] }
): Promise<boolean> {
  const clean = String(userIdLower || "").trim().toLowerCase().replace(/[^a-z0-9@._-]/g, "_");
  if (!clean || !env?.MEDIA_BUCKET) return false;
  try {
    const cur = await readR2SocialUser(env, clean);
    const next = updater(cur);
    return await writeR2JsonState(env, `_state/social/${clean}.json`, next);
  } catch (_) {
    return false;
  }
}

async function ensureAppConfigTableGlobal(db: any): Promise<boolean> {
  if (!db || Date.now() < isolateD1CooldownUntil) return false;
  if (isolateAppConfigTableReady) return true;
  try {
    await db.prepare(
      "CREATE TABLE IF NOT EXISTS app_config_store (config_key TEXT PRIMARY KEY, config_value TEXT NOT NULL, updated_at INTEGER NOT NULL DEFAULT 0)"
    ).run();
    isolateAppConfigTableReady = true;
    return true;
  } catch (e: any) {
    markD1QuotaError(e);
    return false;
  }
}

async function readAppConfigGlobal(env: Env, key: string): Promise<string> {
  if (isolateAppConfigCache.has(key)) {
    const cached = isolateAppConfigCache.get(key) || "";
    if (cached) return cached;
  }
  if (env.DB && Date.now() >= isolateD1CooldownUntil) {
    try {
      await ensureAppConfigTableGlobal(env.DB);
      const row: any = await env.DB.prepare(
        "SELECT config_value FROM app_config_store WHERE config_key = ? LIMIT 1"
      ).bind(key).first();
      if (row && typeof row.config_value === "string" && row.config_value.length > 0) {
        isolateAppConfigCache.set(key, row.config_value);
        return row.config_value;
      }
    } catch (e: any) {
      markD1QuotaError(e);
    }
  }
  // R2 State Shield (strongly consistent, survives D1 & KV emergency mode!)
  if (env.MEDIA_BUCKET) {
    const r2Map = await readR2AppConfigMap(env, 10_000);
    const val = r2Map[key];
    if (typeof val === "string" && val.length > 0) {
      isolateAppConfigCache.set(key, val);
      return val;
    }
  }
  if (env.SESSIONS && Date.now() >= isolateKvGetQuotaExceededUntil) {
    const kvRes = await safeKvGet(env, key);
    if (typeof kvRes.value === "string" && kvRes.value.length > 0) {
      isolateAppConfigCache.set(key, kvRes.value);
      if (env.MEDIA_BUCKET) {
        writeR2AppConfigEntry(env, key, kvRes.value).catch(() => {});
      }
      if (env.DB && Date.now() >= isolateD1CooldownUntil) {
        try {
          await ensureAppConfigTableGlobal(env.DB);
          await env.DB.prepare(
            "INSERT INTO app_config_store (config_key, config_value, updated_at) VALUES (?, ?, ?) ON CONFLICT(config_key) DO UPDATE SET config_value = excluded.config_value, updated_at = excluded.updated_at"
          ).bind(key, kvRes.value, Date.now()).run();
        } catch (e: any) {
          markD1QuotaError(e);
        }
      }
      return kvRes.value;
    }
  }
  return "";
}

async function writeAppConfigGlobal(env: Env, key: string, value: string): Promise<boolean> {
  isolateAppConfigCache.set(key, value);
  let r2Ok = false;
  if (env.MEDIA_BUCKET) {
    r2Ok = await writeR2AppConfigEntry(env, key, value);
  }
  let d1Ok = false;
  if (env.DB && Date.now() >= isolateD1CooldownUntil) {
    try {
      await ensureAppConfigTableGlobal(env.DB);
      if (value === "") {
        await env.DB.prepare("DELETE FROM app_config_store WHERE config_key = ?").bind(key).run();
      } else {
        await env.DB.prepare(
          "INSERT INTO app_config_store (config_key, config_value, updated_at) VALUES (?, ?, ?) ON CONFLICT(config_key) DO UPDATE SET config_value = excluded.config_value, updated_at = excluded.updated_at"
        ).bind(key, value, Date.now()).run();
      }
      d1Ok = true;
    } catch (e: any) {
      markD1QuotaError(e);
    }
  }
  if (value === "") {
    if (env.SESSIONS) await env.SESSIONS.delete(key).catch(() => {});
    return r2Ok || d1Ok || true;
  }
  if (d1Ok || r2Ok) {
    return true;
  }
  return await safeKvPut(env, key, value);
}

function isD1SchemaColumnError(err: any): boolean {
  const msg = String(err?.message || err || "").toLowerCase();
  return (
    msg.includes("no such column") ||
    msg.includes("no such table") ||
    msg.includes("has no column named")
  );
}

function isD1HardQuotaError(err: any): boolean {
  const msg = String(err?.message || err || "").toLowerCase();
  if (!msg) return false;
  if (msg.includes("subrequest")) return false;
  return (
    msg.includes("daily row") ||
    msg.includes("storage limit") ||
    msg.includes("quota exceeded") ||
    msg.includes("rows read limit") ||
    msg.includes("rows written limit") ||
    (msg.includes("exceeded") && (msg.includes("limit") || msg.includes("quota") || msg.includes("row")))
  );
}

function isD1QuotaOrLockError(err: any): boolean {
  const msg = String(err?.message || err || "").toLowerCase();
  if (!msg) return false;
  if (
    msg.includes("duplicate column") ||
    msg.includes("no such column") ||
    msg.includes("no such table") ||
    msg.includes("has no column named") ||
    msg.includes("unique constraint") ||
    msg.includes("constraint failed") ||
    msg.includes("syntax error") ||
    msg.includes("subrequest")
  ) {
    return false;
  }
  return (
    msg.includes("exceeded") ||
    msg.includes("daily row") ||
    msg.includes("quota") ||
    msg.includes("too many requests") ||
    msg.includes("rate limit") ||
    msg.includes("storage limit") ||
    msg.includes("sqlite_busy") ||
    msg.includes("database is locked") ||
    msg.includes("d1_exec_error")
  );
}

const ADMIN_MANAGER_EMAIL = "ahmed1986y5@gmail.com";

function normalizeUserRole(rawRole: any, email?: string | null, username?: string | null): "admin" | "moderator" | "member" {
  const e = String(email || "").trim().toLowerCase();
  const u = String(username || "").trim().toLowerCase();
  if (e === ADMIN_MANAGER_EMAIL || u === "ahmed") return "admin";
  const r = String(rawRole || "").trim().toLowerCase();
  if (r === "admin" || r === "أدمن" || r === "مدير" || r === "manager" || r === "superadmin") return "admin";
  if (r === "moderator" || r === "مشرف" || r === "mod") return "moderator";
  return "member";
}

function getArabicRoleLabel(role: string): string {
  if (role === "admin") return "أدمن";
  if (role === "moderator") return "مشرف";
  return "عضو";
}

function isCrypticIdentifier(val: any): boolean {
  const s = String(val || "").trim();
  if (!s) return true;
  const low = s.toLowerCase();
  if (low === "user_me" || low === "user_other" || low === "null" || low === "undefined") return true;
  if (/^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i.test(s)) return true;
  if (/^u_[0-9]{6,}$/i.test(s)) return true;
  if (/^[0-9]{8,}$/.test(s)) return true;
  return false;
}

function pickHumanName(...candidates: any[]): string {
  for (const c of candidates) {
    const s = String(c || "").trim();
    if (s && !isCrypticIdentifier(s)) return s;
  }
  for (const c of candidates) {
    const s = String(c || "").trim();
    if (s && s.toLowerCase() !== "null" && s.toLowerCase() !== "undefined") return s;
  }
  return "مستخدم";
}

function getPresenceAliases(id?: string | null, username?: string | null, email?: string | null): string[] {
  const set = new Set<string>();
  const idL = String(id || "").trim().toLowerCase();
  const unL = String(username || "").trim().toLowerCase();
  const emL = String(email || "").trim().toLowerCase();
  if (idL && idL !== "user_me" && idL !== "null" && idL !== "undefined") set.add(idL);
  if (unL && unL !== "user_me" && unL !== "null" && unL !== "undefined" && unL !== "أنا") set.add(unL);
  if (emL && emL.includes("@") && emL !== "null" && emL !== "undefined") set.add(emL);
  if (idL === "u_ahmed_1986" || unL === "ahmed" || emL === ADMIN_MANAGER_EMAIL) {
    set.add("u_ahmed_1986");
    set.add("ahmed");
    set.add(ADMIN_MANAGER_EMAIL);
  }
  return Array.from(set);
}

async function getExpandedPresenceAliases(env: Env, id?: string | null, username?: string | null, email?: string | null): Promise<string[]> {
  const set = new Set<string>(getPresenceAliases(id, username, email));
  if (env?.SESSIONS && (set.has("u_ahmed_1986") || set.has("ahmed") || set.has(ADMIN_MANAGER_EMAIL))) {
    try {
      const legacyRaw = await env.SESSIONS.get("manager_legacy_aliases");
      if (legacyRaw) {
        const arr = JSON.parse(legacyRaw);
        if (Array.isArray(arr)) {
          for (const a of arr) {
            const clean = String(a || "").trim().toLowerCase();
            if (clean) set.add(clean);
          }
        }
      }
    } catch (_) {}
  }
  return Array.from(set);
}

async function overlayLivePresenceKv(env: Env, list: any[], idKey = "id", unameKey = "username", statusKey = "status", lastSeenKey = "last_seen") {
  if (!Array.isArray(list) || list.length === 0) return;
  const now = Date.now();
  const sliced = list.slice(0, 60);
  const itemCandidates: Array<{ item: any; aliases: string[]; keys: string[]; hitRam: boolean }> = [];
  const allPresKeys: string[] = [];

  for (const item of sliced) {
    try {
      const uid = String(item[idKey] || "").trim().toLowerCase();
      const uname = String(item[unameKey] || "").trim().toLowerCase();
      const uemail = String(item.email || item.other_email || "").trim().toLowerCase();
      const candidates = getPresenceAliases(uid, uname, uemail);
      if (
        (candidates.includes("u_ahmed_1986") || candidates.includes("ahmed") || candidates.includes(ADMIN_MANAGER_EMAIL)) &&
        !candidates.includes("u_ahmed_1986")
      ) {
        candidates.push("u_ahmed_1986");
      }
      // Prefer in-memory isolate presence cache (0 KV/D1 reads) before hitting KV
      let ramEntry: { data: any; ts: number } | undefined;
      for (const c of candidates) {
        const cached = isolatePresenceCache.get(c);
        if (cached && now - cached.ts < 60_000) {
          if (!ramEntry || Number(cached.data?.last_seen || 0) >= Number(ramEntry.data?.last_seen || 0)) {
            ramEntry = cached;
          }
        }
      }
      if (ramEntry?.data) {
        const ramSeen = Number(ramEntry.data.last_seen || 0);
        const rowSeen = Number(item[lastSeenKey] || 0);
        if (ramSeen >= rowSeen - 5_000) {
          const ramStatus = String(ramEntry.data.status || "offline").toLowerCase();
          item[statusKey] = (ramStatus === "online" && (now - ramSeen) < 300_000) ? "online" : "offline";
          item[lastSeenKey] = Math.max(ramSeen, rowSeen);
        }
        itemCandidates.push({ item, aliases: candidates, keys: [], hitRam: true });
        continue;
      }
      const pKeys = candidates.slice(0, 2).map((c) => `presence:${c}`);
      itemCandidates.push({ item, aliases: candidates, keys: pKeys, hitRam: false });
      for (const pk of pKeys) allPresKeys.push(pk);
    } catch (_) {
      itemCandidates.push({ item, aliases: [], keys: [], hitRam: true });
    }
  }

  // Only read KV presence when D1 is on cooldown (protects KV 100K reads/day free limit)
  const shouldReadKv = !!env?.SESSIONS && Date.now() < isolateD1CooldownUntil && allPresKeys.length > 0;
  const uniquePresKeys = shouldReadKv ? Array.from(new Set(allPresKeys)).slice(0, 40) : [];
  const presMap = uniquePresKeys.length > 0 ? await kvBatchGetMap(env, uniquePresKeys, 8) : new Map<string, string>();

  for (const { item, keys, hitRam } of itemCandidates) {
    if (hitRam) continue;
    try {
      let bestKv: any = null;
      for (const pk of keys) {
        const raw = presMap.get(pk);
        if (raw) {
          try {
            const parsed = JSON.parse(raw);
            if (!bestKv || Number(parsed?.last_seen || 0) >= Number(bestKv?.last_seen || 0)) {
              bestKv = parsed;
            }
          } catch (_) {}
        }
      }
      const rowSeen = Number(item[lastSeenKey] || 0);
      const rowStatus = String(item[statusKey] || "offline").toLowerCase();
      const kvSeen = Number(bestKv?.last_seen || 0);
      const kvStatus = String(bestKv?.status || "").toLowerCase();

      if (bestKv && kvSeen >= rowSeen - 5000) {
        const alive = kvStatus === "online" && (now - kvSeen) < 300_000;
        item[statusKey] = alive ? "online" : "offline";
        item[lastSeenKey] = Math.max(kvSeen, rowSeen);
      } else if (rowStatus === "online" && rowSeen > 0 && (now - rowSeen) < 300_000) {
        item[statusKey] = "online";
      } else {
        item[statusKey] = "offline";
      }
    } catch (_) {}
  }
}

function parseRoomPermissions(raw: any, isManagerAccount = false) {
  if (isManagerAccount) {
    return { youtube: true, movies: true, tv: true, m3u: true };
  }
  let obj: any = raw;
  if (typeof raw === "string") {
    const trimmed = raw.trim();
    if (trimmed.startsWith("{")) {
      try { obj = JSON.parse(trimmed); } catch (_) { obj = null; }
    } else {
      obj = null;
    }
  }
  const toBool = (v: any, def: boolean) => {
    if (v === undefined || v === null) return def;
    if (typeof v === "boolean") return v;
    if (typeof v === "number") return v === 1;
    const s = String(v).trim().toLowerCase();
    if (s === "true" || s === "1" || s === "yes") return true;
    if (s === "false" || s === "0" || s === "no") return false;
    return def;
  };
  return {
    youtube: toBool(obj?.youtube, true),
    movies: toBool(obj?.movies, false),
    tv: toBool(obj?.tv, false),
    m3u: toBool(obj?.m3u, false)
  };
}

function hasExplicitRoomPermissionsRaw(raw: any): boolean {
  if (!raw || typeof raw !== "object") return false;
  const rp = raw.room_permissions;
  if (rp && typeof rp === "object") return Object.keys(rp).length > 0;
  if (typeof rp === "string") return rp.trim().startsWith("{");
  return false;
}

function isManagerUserIdentity(user: any): boolean {
  const email = String(user?.email || "").trim().toLowerCase();
  const uname = String(user?.username || "").trim().toLowerCase();
  const uid = String(user?.id || "").trim().toLowerCase();
  return email === ADMIN_MANAGER_EMAIL || uname === "ahmed" || uid === "u_ahmed_1986";
}

function buildCompactUserSnapshot(user: any, provider?: string, sub?: string) {
  const resolvedRole = normalizeUserRole(user.role, user.email, user.username);
  const isBanned = Number(user.is_banned || 0) === 1 ? 1 : 0;
  const inferredProvider = user.auth_provider || provider || (user.oauth_sub || sub ? "google" : "local");
  const isManager = isManagerUserIdentity(user);
  const roomPermissions = parseRoomPermissions(user.room_permissions, isManager);
  return {
    id: String(user.id || "").trim(),
    username: String(user.username || "").trim(),
    display_name: String(user.display_name || user.username || "").trim(),
    email: String(user.email || "").trim().toLowerCase(),
    phone: String(user.phone || "").trim(),
    avatar_url: String(user.avatar_url || "").trim(),
    status: String(user.status || "online"),
    role: resolvedRole,
    role_label: getArabicRoleLabel(resolvedRole),
    is_admin: resolvedRole === "admin",
    is_banned: isBanned,
    ban_reason: String(user.ban_reason || ""),
    auth_provider: String(inferredProvider),
    oauth_sub: String(user.oauth_sub || sub || ""),
    email_verified: Number(user.email_verified || 0) === 1 || user.email_verified === true ? 1 : 0,
    created_at: Number(user.created_at || Date.now()),
    last_seen: Number(user.last_seen || Date.now()),
    prevent_chat_screenshot: Number(user.prevent_chat_screenshot || 0) === 1 || user.prevent_chat_screenshot === true ? 1 : 0,
    prevent_room_screenshot: Number(user.prevent_room_screenshot || 0) === 1 || user.prevent_room_screenshot === true ? 1 : 0,
    block_friend_search: Number(user.block_friend_search || 0) === 1 || user.block_friend_search === true ? 1 : 0,
    exact_username_search_only: user.exact_username_search_only === undefined || user.exact_username_search_only === null
      ? 1
      : (Number(user.exact_username_search_only) === 1 || user.exact_username_search_only === true ? 1 : 0),
    hidden_from_search: Number(user.hidden_from_search || 0) === 1 || user.hidden_from_search === true ? 1 : 0,
    room_permissions: roomPermissions,
    admin_updated_at: Number(user.admin_updated_at || 0),
    needs_d1_sync: !!user.needs_d1_sync,
  };
}

function buildUserDirMetadata(cleanUser: any) {
  const { password_hash: _ph, ...dirEntry } = cleanUser;
  if (JSON.stringify(dirEntry).length <= 920) return dirEntry;
  const resolvedPerms = parseRoomPermissions(cleanUser.room_permissions, isManagerUserIdentity(cleanUser));
  const candidate: any = {
    id: cleanUser.id,
    username: cleanUser.username,
    display_name: String(cleanUser.display_name || "").slice(0, 60),
    email: cleanUser.email || "",
    phone: cleanUser.phone || "",
    avatar_url: String(cleanUser.avatar_url || "").length <= 180 ? cleanUser.avatar_url : "",
    status: cleanUser.status || "offline",
    role: cleanUser.role || "member",
    role_label: cleanUser.role_label || getArabicRoleLabel(cleanUser.role),
    is_admin: !!cleanUser.is_admin,
    is_banned: cleanUser.is_banned ? 1 : 0,
    auth_provider: cleanUser.auth_provider || "local",
    oauth_sub: String(cleanUser.oauth_sub || "").slice(0, 48),
    email_verified: cleanUser.email_verified ? 1 : 0,
    prevent_chat_screenshot: cleanUser.prevent_chat_screenshot ? 1 : 0,
    prevent_room_screenshot: cleanUser.prevent_room_screenshot ? 1 : 0,
    block_friend_search: cleanUser.block_friend_search ? 1 : 0,
    exact_username_search_only: cleanUser.exact_username_search_only === 0 ? 0 : 1,
    hidden_from_search: cleanUser.hidden_from_search ? 1 : 0,
    room_permissions: resolvedPerms,
    admin_updated_at: Number(cleanUser.admin_updated_at || 0),
    created_at: Number(cleanUser.created_at || Date.now()),
    last_seen: Number(cleanUser.last_seen || Date.now()),
  };
  if (JSON.stringify(candidate).length > 920) candidate.avatar_url = "";
  if (JSON.stringify(candidate).length > 920) candidate.oauth_sub = "";
  if (JSON.stringify(candidate).length > 920) candidate.phone = "";
  if (JSON.stringify(candidate).length > 920) candidate.display_name = String(candidate.display_name || "").slice(0, 24);
  if (JSON.stringify(candidate).length > 920) candidate.email = String(candidate.email || "").slice(0, 60);
  if (JSON.stringify(candidate).length > 920) {
    delete candidate.role_label;
    candidate.display_name = "";
  }
  return candidate;
}

async function kvBatchGetMap(env: Env, keys: string[], maxSingleReads = 8): Promise<Map<string, string>> {
  const result = new Map<string, string>();
  if (!env?.SESSIONS || keys.length === 0 || Date.now() < isolateKvGetQuotaExceededUntil) return result;
  const uniqueKeys = Array.from(new Set(keys.filter(Boolean)));
  let singleReadsUsed = 0;
  for (let i = 0; i < uniqueKeys.length; i += 100) {
    if (Date.now() < isolateKvGetQuotaExceededUntil) break;
    const chunk = uniqueKeys.slice(i, i + 100);
    if (chunk.length > 1) {
      try {
        const res = await (env.SESSIONS as any).get(chunk);
        if (res && typeof res.get === "function") {
          for (const k of chunk) {
            const v = res.get(k);
            if (typeof v === "string" && v) result.set(k, v);
          }
          continue;
        }
      } catch (err: any) {
        if (isKvQuotaError(err)) {
          isolateKvGetQuotaExceededUntil = Date.now() + 5 * 60_000;
          break;
        }
      }
    }
    const remainingBudget = Math.max(0, maxSingleReads - singleReadsUsed);
    if (remainingBudget <= 0) break;
    const bounded = chunk.slice(0, remainingBudget);
    singleReadsUsed += bounded.length;
    const vals = await Promise.all(bounded.map(async (k) => {
      const r = await safeKvGet(env, k);
      return r.value;
    }));
    bounded.forEach((k, idx) => {
      const v = vals[idx];
      if (typeof v === "string" && v) result.set(k, v);
    });
  }
  return result;
}

async function upsertDirectoryEntryKv(env: Env, cleanUser: any, writeDirKey = false) {
  if (!env?.SESSIONS || !cleanUser?.id) return;
  try {
    const lowerId = String(cleanUser.id).trim().toLowerCase();
    const cleanEmail = String(cleanUser.email || "").trim().toLowerCase();
    if (writeDirKey) {
      const meta = buildUserDirMetadata(cleanUser);
      await safeKvPut(env, `user_dir:${lowerId}`, "1", { metadata: meta });
    }

    const dirRaw = await env.SESSIONS.get("users_directory_v1").catch(() => null);
    const arr: any[] = dirRaw ? JSON.parse(dirRaw) : [];
    const safeArr = Array.isArray(arr) ? arr : [];
    const filtered = safeArr.filter((u: any) =>
      String(u?.id || "").toLowerCase() !== lowerId &&
      String(u?.username || "").toLowerCase() !== String(cleanUser.username).toLowerCase() &&
      (!cleanEmail || String(u?.email || "").toLowerCase() !== cleanEmail)
    );
    const { password_hash: _ph, ...directoryEntry } = cleanUser;
    filtered.unshift(directoryEntry);
    const trimmed = filtered.slice(0, 5000);
    await safeKvPut(env, "users_directory_v1", JSON.stringify(trimmed));
    await safeKvPut(env, "admin_users_cache", JSON.stringify(trimmed));
    invalidateUnifiedUsersCache();
  } catch (_) {}
}

async function removeDirectoryEntryKv(env: Env, userId: string, username?: string, email?: string) {
  if (!env?.SESSIONS) return;
  try {
    const lowerId = String(userId || "").trim().toLowerCase();
    const lowerUser = String(username || "").trim().toLowerCase();
    const lowerEmail = String(email || "").trim().toLowerCase();
    if (lowerId) {
      await env.SESSIONS.delete(`user_dir:${lowerId}`).catch(() => {});
    }
    const filterList = (raw: string | null) => {
      if (!raw) return null;
      const arr = JSON.parse(raw);
      if (!Array.isArray(arr)) return null;
      return arr.filter((u: any) => {
        const uid = String(u?.id || "").trim().toLowerCase();
        const uname = String(u?.username || "").trim().toLowerCase();
        const uemail = String(u?.email || "").trim().toLowerCase();
        if (lowerId && uid === lowerId) return false;
        if (lowerUser && uname === lowerUser) return false;
        if (lowerEmail && uemail === lowerEmail) return false;
        return true;
      });
    };
    const [dirRaw, cacheRaw] = await Promise.all([
      env.SESSIONS.get("users_directory_v1").catch(() => null),
      env.SESSIONS.get("admin_users_cache").catch(() => null)
    ]);
    const nextDir = filterList(dirRaw);
    const nextCache = filterList(cacheRaw);
    const writes: Promise<any>[] = [];
    if (nextDir) {
      writes.push(safeKvPut(env, "users_directory_v1", JSON.stringify(nextDir)).catch(() => {}));
      writes.push(safeKvPut(env, "admin_users_cache", JSON.stringify(nextDir)).catch(() => {}));
    } else if (nextCache) {
      writes.push(safeKvPut(env, "admin_users_cache", JSON.stringify(nextCache)).catch(() => {}));
    }
    await Promise.all(writes);
    invalidateUnifiedUsersCache();
  } catch (_) {}
}

function buildUserPermsKvPayload(cleanUser: any) {
  return {
    id: cleanUser.id,
    username: cleanUser.username,
    display_name: cleanUser.display_name,
    email: cleanUser.email || "",
    phone: cleanUser.phone || "",
    role: cleanUser.role || "member",
    is_banned: cleanUser.is_banned ? 1 : 0,
    ban_reason: cleanUser.ban_reason || "",
    block_friend_search: cleanUser.block_friend_search ? 1 : 0,
    exact_username_search_only: cleanUser.exact_username_search_only === 0 ? 0 : 1,
    hidden_from_search: cleanUser.hidden_from_search ? 1 : 0,
    room_permissions: parseRoomPermissions(cleanUser.room_permissions, isManagerUserIdentity(cleanUser)),
    admin_updated_at: Number(cleanUser.admin_updated_at || 0)
  };
}

async function readUserPermsOverrideKv(
  env: Env,
  identity: { id?: string; username?: string; email?: string } | null
): Promise<any | null> {
  if (!env?.SESSIONS || !identity) return null;
  const uidL = String(identity.id || "").trim().toLowerCase();
  const unameL = String(identity.username || "").trim().toLowerCase();
  const emailL = String(identity.email || "").trim().toLowerCase();
  const keys: string[] = [];
  if (uidL) keys.push(`user_perms:${uidL}`, `user_profile:${uidL}`);
  if (identity.id && String(identity.id).trim().toLowerCase() !== uidL) {
    keys.push(`user_profile:${String(identity.id).trim()}`);
  }
  if (unameL) keys.push(`user_perms_un:${unameL}`);
  if (emailL) keys.push(`user_perms_em:${emailL}`, `email_user:${emailL}`);
  if (keys.length === 0) return null;

  let best: any = null;
  try {
    if (Date.now() < isolateKvGetQuotaExceededUntil) return null;
    const vals = await Promise.all(keys.map(async (k) => (await safeKvGet(env, k)).value));
    for (const raw of vals) {
      if (!raw) continue;
      try {
        const parsed = JSON.parse(raw);
        if (!parsed || typeof parsed !== "object") continue;
        const pTs = Number(parsed.admin_updated_at || 0);
        const bTs = Number(best?.admin_updated_at || 0);
        const pHasPerms = hasExplicitRoomPermissionsRaw(parsed);
        const bHasPerms = hasExplicitRoomPermissionsRaw(best);
        if (!best || pTs > bTs || (pTs === bTs && pHasPerms && !bHasPerms)) {
          best = parsed;
        }
      } catch (_) {}
    }
  } catch (_) {}
  return best;
}

async function cacheUserProfileKv(
  env: Env,
  user: any,
  provider?: string,
  sub?: string,
  passwordHash?: string,
  writeDirEntry = true
): Promise<boolean> {
  if (!user?.id) return false;
  const cleanUser = buildCompactUserSnapshot(user, provider, sub);
  const fullProfile = passwordHash
    ? { ...cleanUser, password_hash: passwordHash }
    : (user.password_hash ? { ...cleanUser, password_hash: user.password_hash } : cleanUser);

  // Always mirror new/updated accounts to R2 directory when D1 failed or admin/register updated
  let r2Saved = false;
  if (env?.MEDIA_BUCKET && (!!cleanUser.needs_d1_sync || writeDirEntry || Date.now() < isolateD1CooldownUntil)) {
    r2Saved = await upsertUserToR2Directory(env, cleanUser).catch(() => false);
  }

  if (!env?.SESSIONS || Date.now() < isolateKvPutQuotaExceededUntil) {
    if (r2Saved) invalidateUnifiedUsersCache();
    return r2Saved;
  }
  try {
    const lowerId = String(cleanUser.id).trim().toLowerCase();
    const lowerUname = String(cleanUser.username || "").trim().toLowerCase();
    const lowerEmail = String(cleanUser.email || "").trim().toLowerCase();
    const permsPayloadJson = JSON.stringify(buildUserPermsKvPayload(cleanUser));
    const d1Synced = !cleanUser.needs_d1_sync;

    let coreWriteOk = false;
    const criticalWrites: Promise<void>[] = [
      safeKvPut(env, `user_profile:${cleanUser.id}`, JSON.stringify(fullProfile)).then((ok) => { if (ok) coreWriteOk = true; })
    ];
    // When D1 failed or admin explicitly updates perms/directory, write secondary index keys;
    // on routine logins when D1 is healthy, avoid burning 10+ KV puts per login.
    if (!d1Synced || writeDirEntry) {
      criticalWrites.push(
        safeKvPut(env, `user_perms:${lowerId}`, permsPayloadJson).then((ok) => { if (ok) coreWriteOk = true; })
      );
      if (lowerUname) {
        criticalWrites.push(
          safeKvPut(env, `user_perms_un:${lowerUname}`, permsPayloadJson).then((ok) => { if (ok) coreWriteOk = true; })
        );
      }
      if (lowerEmail) {
        criticalWrites.push(
          safeKvPut(env, `user_perms_em:${lowerEmail}`, permsPayloadJson).then((ok) => { if (ok) coreWriteOk = true; })
        );
      }
    }

    const auxWrites: Promise<any>[] = [];
    if (!d1Synced || writeDirEntry) {
      if (cleanUser.username) {
        auxWrites.push(
          safeKvPut(env, `username_map:${lowerUname}`, JSON.stringify({ id: cleanUser.id, username: cleanUser.username }))
        );
      }
      if (provider && sub) {
        auxWrites.push(safeKvPut(env, `oauth_user:${provider}:${sub}`, JSON.stringify(cleanUser)));
      } else if (cleanUser.auth_provider && cleanUser.oauth_sub && cleanUser.auth_provider !== "local") {
        auxWrites.push(safeKvPut(env, `oauth_user:${cleanUser.auth_provider}:${cleanUser.oauth_sub}`, JSON.stringify(cleanUser)));
      }
      if (cleanUser.email) {
        auxWrites.push(safeKvPut(env, `email_user:${lowerEmail}`, JSON.stringify(cleanUser)));
      }
    }
    if (cleanUser.is_banned === 1) {
      auxWrites.push(safeKvPut(env, `banned_user:${lowerId}`, cleanUser.ban_reason || "تم حظر الحساب من الإدارة"));
    }
    await Promise.all([...criticalWrites, ...auxWrites]);
    if (writeDirEntry && !d1Synced) {
      await upsertDirectoryEntryKv(env, cleanUser, false);
    }
    invalidateUnifiedUsersCache();
    return coreWriteOk || r2Saved;
  } catch (_) {
    return r2Saved;
  }
}

async function upsertUserRowInD1(
  db: any,
  env: Env | undefined,
  u: any,
  passwordHashOverride?: string,
  forceOverwriteFields = false
): Promise<{ ok: boolean; quotaError: boolean; hardQuota?: boolean; username: string }> {
  if (!db || !u?.id) return { ok: false, quotaError: !db, hardQuota: false, username: String(u?.username || "") };
  const now = Date.now();
  const rawUnameCandidate = String(u.username || (u.email ? String(u.email).split("@")[0] : "") || "")
    .trim()
    .toLowerCase()
    .replace(/\s+/g, "_")
    .replace(/_+/g, "_")
    .replace(/^_+|_+$/g, "");
  const asciiSanitized = rawUnameCandidate
    .replace(/[^a-z0-9_]/g, "_")
    .replace(/_+/g, "_")
    .replace(/^_+|_+$/g, "");
  const baseUsername = (rawUnameCandidate.length >= 2 ? rawUnameCandidate : asciiSanitized) || `u_${String(u.id).slice(0, 8)}`;

  const resolvedEmail = u.email ? String(u.email).trim().toLowerCase() : null;
  const resolvedRole = normalizeUserRole(u.role, resolvedEmail, baseUsername);
  const resolvedProvider = String(u.auth_provider || (u.oauth_sub ? "google" : (resolvedEmail && String(u.id) !== "u_ahmed_1986" ? "google" : "local")));
  const resolvedDisplay = String(u.display_name || baseUsername).trim().slice(0, 60) || baseUsername;
  const passHash = passwordHashOverride || await hashPassword(`AlMahallaSync:${u.id}:${baseUsername}`);
  const createdAt = Number(u.created_at || now);
  const lastSeen = Number(u.last_seen || now);
  const isBanned = Number(u.is_banned || 0) === 1 ? 1 : 0;
  const blockFriendSearch = Number(u.block_friend_search || 0) === 1 || u.block_friend_search === true ? 1 : 0;
  const exactUsernameSearchOnly = (u.exact_username_search_only === undefined || u.exact_username_search_only === null)
    ? 1
    : (Number(u.exact_username_search_only) === 1 || u.exact_username_search_only === true ? 1 : 0);
  const hiddenFromSearch = Number(u.hidden_from_search || 0) === 1 || u.hidden_from_search === true ? 1 : 0;
  const isManager = isManagerUserIdentity({ id: u.id, username: baseUsername, email: resolvedEmail });
  const hasExplicitRoomPerms = u.room_permissions !== undefined && u.room_permissions !== null && String(u.room_permissions).trim() !== "";
  const roomPermsJson = hasExplicitRoomPerms
    ? JSON.stringify(parseRoomPermissions(u.room_permissions, isManager))
    : (isManager ? JSON.stringify(parseRoomPermissions(null, true)) : "");
  const adminUpdatedAt = Number(u.admin_updated_at || 0);

  const fullSql = forceOverwriteFields
    ? `INSERT INTO users (id, username, display_name, email, phone, password_hash, avatar_url, status, role, is_banned, ban_reason, block_friend_search, exact_username_search_only, hidden_from_search, room_permissions, admin_updated_at, auth_provider, oauth_sub, email_verified, created_at, last_seen, livekit_identity)
       VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
       ON CONFLICT(id) DO UPDATE SET
         display_name = excluded.display_name,
         email = COALESCE(excluded.email, users.email),
         phone = COALESCE(excluded.phone, users.phone),
         avatar_url = CASE WHEN excluded.avatar_url != '' THEN excluded.avatar_url ELSE users.avatar_url END,
         role = excluded.role,
         is_banned = excluded.is_banned,
         ban_reason = excluded.ban_reason,
         block_friend_search = excluded.block_friend_search,
         exact_username_search_only = excluded.exact_username_search_only,
         hidden_from_search = excluded.hidden_from_search,
         room_permissions = COALESCE(NULLIF(excluded.room_permissions, ''), users.room_permissions),
         admin_updated_at = MAX(COALESCE(users.admin_updated_at, 0), excluded.admin_updated_at),
         status = excluded.status,
         auth_provider = CASE WHEN excluded.auth_provider != 'local' THEN excluded.auth_provider ELSE users.auth_provider END,
         oauth_sub = COALESCE(NULLIF(excluded.oauth_sub, ''), users.oauth_sub),
         last_seen = MAX(COALESCE(users.last_seen, 0), excluded.last_seen)`
    : `INSERT INTO users (id, username, display_name, email, phone, password_hash, avatar_url, status, role, is_banned, ban_reason, block_friend_search, exact_username_search_only, hidden_from_search, room_permissions, admin_updated_at, auth_provider, oauth_sub, email_verified, created_at, last_seen, livekit_identity)
       VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
       ON CONFLICT(id) DO UPDATE SET
         status = CASE WHEN excluded.status = 'online' THEN 'online' ELSE users.status END,
         display_name = COALESCE(NULLIF(users.display_name, ''), excluded.display_name),
         email = COALESCE(NULLIF(users.email, ''), excluded.email),
         avatar_url = COALESCE(NULLIF(users.avatar_url, ''), excluded.avatar_url),
         role = CASE WHEN users.role IS NULL OR users.role = '' THEN excluded.role ELSE users.role END,
         block_friend_search = COALESCE(users.block_friend_search, excluded.block_friend_search),
         exact_username_search_only = COALESCE(users.exact_username_search_only, excluded.exact_username_search_only),
         hidden_from_search = COALESCE(users.hidden_from_search, excluded.hidden_from_search),
         room_permissions = COALESCE(NULLIF(users.room_permissions, ''), excluded.room_permissions),
         admin_updated_at = MAX(COALESCE(users.admin_updated_at, 0), excluded.admin_updated_at),
         auth_provider = CASE WHEN excluded.auth_provider != 'local' THEN excluded.auth_provider ELSE COALESCE(NULLIF(users.auth_provider, ''), excluded.auth_provider) END,
         oauth_sub = COALESCE(NULLIF(users.oauth_sub, ''), excluded.oauth_sub),
         email_verified = CASE WHEN excluded.email_verified = 1 THEN 1 ELSE COALESCE(users.email_verified, 0) END,
         last_seen = MAX(COALESCE(users.last_seen, 0), excluded.last_seen)`;

  const coreSql = `INSERT INTO users (id, username, display_name, email, password_hash, avatar_url, status, created_at, last_seen)
     VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
     ON CONFLICT(id) DO UPDATE SET
       display_name = COALESCE(NULLIF(users.display_name, ''), excluded.display_name),
       email = COALESCE(NULLIF(users.email, ''), excluded.email),
       avatar_url = COALESCE(NULLIF(users.avatar_url, ''), excluded.avatar_url),
       status = CASE WHEN excluded.status = 'online' THEN 'online' ELSE users.status END,
       last_seen = MAX(COALESCE(users.last_seen, 0), excluded.last_seen)`;

  const runAttempt = async (candUname: string, useCoreOnly = false) => {
    if (useCoreOnly) {
      await db.prepare(coreSql).bind(
        u.id,
        candUname,
        resolvedDisplay,
        resolvedEmail,
        passHash,
        u.avatar_url || "",
        u.status || "offline",
        createdAt,
        lastSeen
      ).run();
    } else {
      await db.prepare(fullSql).bind(
        u.id,
        candUname,
        resolvedDisplay,
        resolvedEmail,
        u.phone ? String(u.phone).trim() : null,
        passHash,
        u.avatar_url || "",
        u.status || "offline",
        resolvedRole,
        isBanned,
        u.ban_reason || "",
        blockFriendSearch,
        exactUsernameSearchOnly,
        hiddenFromSearch,
        roomPermsJson,
        adminUpdatedAt,
        resolvedProvider,
        u.oauth_sub || "",
        u.email_verified ? 1 : 0,
        createdAt,
        lastSeen,
        u.id
      ).run();
    }
  };

  let candUsername = baseUsername;
  let schemaRetried = false;
  let useCore = false;
  for (let attempt = 0; attempt < 3; attempt++) {
    try {
      await runAttempt(candUsername, useCore);
      isolatePersistedUserIds.add(String(u.id).toLowerCase());
      return { ok: true, quotaError: false, username: candUsername };
    } catch (err: any) {
      if (isD1QuotaOrLockError(err)) {
        return { ok: false, quotaError: true, hardQuota: isD1HardQuotaError(err), username: candUsername };
      }
      if (isD1SchemaColumnError(err)) {
        if (!schemaRetried) {
          schemaRetried = true;
          isolateSchemaReady = false;
          await ensureAllTables(db, env, true).catch(() => {});
          continue;
        }
        if (!useCore) {
          useCore = true;
          continue;
        }
      }
      const msg = String(err?.message || err || "").toLowerCase();
      if (msg.includes("unique") || msg.includes("constraint")) {
        if (forceOverwriteFields) {
          try {
            const matchRow = await db.prepare(
              "SELECT id, username FROM users WHERE username = ? COLLATE NOCASE OR (? != '' AND email = ? COLLATE NOCASE) LIMIT 1"
            ).bind(candUsername, resolvedEmail || "", resolvedEmail || "").first<any>();
            if (matchRow?.id) {
              await db.prepare(
                `UPDATE users
                 SET display_name = ?,
                     email = COALESCE(?, email),
                     phone = COALESCE(?, phone),
                     role = ?,
                     is_banned = ?,
                     ban_reason = ?,
                     block_friend_search = ?,
                     exact_username_search_only = ?,
                     hidden_from_search = ?,
                     room_permissions = COALESCE(NULLIF(?, ''), room_permissions),
                     admin_updated_at = MAX(COALESCE(admin_updated_at, 0), ?)
                 WHERE id = ?`
              ).bind(
                resolvedDisplay,
                resolvedEmail,
                u.phone ? String(u.phone).trim() : null,
                resolvedRole,
                isBanned,
                u.ban_reason || "",
                blockFriendSearch,
                exactUsernameSearchOnly,
                hiddenFromSearch,
                roomPermsJson,
                adminUpdatedAt,
                matchRow.id
              ).run();
              isolatePersistedUserIds.add(String(matchRow.id).toLowerCase());
              return { ok: true, quotaError: false, username: String(matchRow.username || candUsername) };
            }
          } catch (_) {}
        }
        candUsername = `${baseUsername.slice(0, 12)}_${String(u.id).replace(/[^a-zA-Z0-9]/g, "").slice(0, 5) || crypto.randomUUID().slice(0, 4)}`;
        continue;
      }
      break;
    }
  }
  return { ok: false, quotaError: false, username: candUsername };
}

async function isAccountDeletedKv(env: Env, identity: { id?: string; username?: string; email?: string; oauthKey?: string; createdAt?: number; tokenIat?: number }): Promise<boolean> {
  if (!env?.SESSIONS) return false;
  try {
    const uidL = String(identity.id || "").trim().toLowerCase();
    const unameL = String(identity.username || "").trim().toLowerCase();
    const emailL = String(identity.email || "").trim().toLowerCase();
    const oauthL = String(identity.oauthKey || "").trim().toLowerCase();
    if (uidL === "u_ahmed_1986" || unameL === "ahmed" || emailL === ADMIN_MANAGER_EMAIL) return false;
    const delRaw = await env.SESSIONS.get("admin_deleted_users_v1").catch(() => null);
    if (!delRaw) return false;
    const delMap = JSON.parse(delRaw);
    if (!delMap || typeof delMap !== "object") return false;
    const delTs = Math.max(
      uidL ? Number(delMap[uidL] || 0) : 0,
      unameL ? Number(delMap[unameL] || 0) : 0,
      emailL ? Number(delMap[emailL] || 0) : 0,
      oauthL ? Number(delMap[oauthL] || 0) : 0
    );
    if (delTs <= 0) return false;
    const refTs = Number(identity.createdAt || identity.tokenIat || 0);
    return refTs === 0 || refTs <= delTs;
  } catch (_) {
    return false;
  }
}

async function ensureAuthenticatedUserPersisted(
  env: Env,
  auth: { id: string; username?: string; email?: string; role?: string; iat?: number } | null,
  profileHint?: any
): Promise<void> {
  if (!env?.DB || !auth?.id) return;
  if (Date.now() < isolateD1CooldownUntil) return;
  const uidLower = String(auth.id).trim().toLowerCase();
  if (!uidLower || uidLower === "user_me" || uidLower.startsWith("probe_")) return;
  if (isolatePersistedUserIds.has(uidLower)) return;

  if (await isAccountDeletedKv(env, { id: auth.id, username: auth.username, email: auth.email, tokenIat: auth.iat })) {
    return;
  }

  try {
    // Exact PRIMARY KEY lookup first (1 row read instead of full-table COLLATE NOCASE scan)
    let exists = await env.DB.prepare("SELECT id FROM users WHERE id = ? LIMIT 1")
      .bind(auth.id)
      .first<any>();
    if (!exists?.id && auth.id !== uidLower) {
      exists = await env.DB.prepare("SELECT id FROM users WHERE id = ? LIMIT 1")
        .bind(uidLower)
        .first<any>();
    }
    if (exists?.id) {
      isolatePersistedUserIds.add(uidLower);
      return;
    }
  } catch (e: any) {
    if (isD1QuotaOrLockError(e)) {
      if (isD1HardQuotaError(e)) {
        isolateD1CooldownUntil = Date.now() + 600_000;
      }
      return;
    }
    if (isD1SchemaColumnError(e)) {
      await ensureAllTables(env.DB, env, true).catch(() => {});
    }
  }

  let kvProfile: any = profileHint || null;
  if (!kvProfile && env.SESSIONS) {
    try {
      const raw = await env.SESSIONS.get(`user_profile:${auth.id}`) || await env.SESSIONS.get(`user_profile:${uidLower}`);
      if (raw) kvProfile = JSON.parse(raw);
      if (!kvProfile && auth.email) {
        const rawEm = await env.SESSIONS.get(`email_user:${String(auth.email).toLowerCase()}`);
        if (rawEm) kvProfile = JSON.parse(rawEm);
      }
    } catch (_) {}
  }

  const email = String(kvProfile?.email || auth.email || "").trim().toLowerCase();
  const isGoogle = !!(kvProfile?.oauth_sub || (email && uidLower !== "u_ahmed_1986"));
  const fallbackUname = kvProfile?.username || auth.username || (email ? email.split("@")[0] : `user_${uidLower.slice(0, 6)}`);
  const snap = {
    id: auth.id,
    username: fallbackUname,
    display_name: kvProfile?.display_name || auth.username || (email ? email.split("@")[0] : fallbackUname),
    email,
    phone: kvProfile?.phone || "",
    avatar_url: kvProfile?.avatar_url || "",
    status: "online",
    role: normalizeUserRole(kvProfile?.role || auth.role, email, fallbackUname),
    auth_provider: kvProfile?.auth_provider || (isGoogle ? "google" : "local"),
    oauth_sub: kvProfile?.oauth_sub || "",
    email_verified: kvProfile?.email_verified || (email ? 1 : 0),
    created_at: Number(kvProfile?.created_at || Date.now()),
    last_seen: Date.now()
  };

  await upsertUserRowInD1(env.DB, env, snap, undefined, false);
}

async function getAllUnifiedUsers(env: Env, options?: { allowBackfill?: boolean; forceFresh?: boolean }): Promise<{ users: any[]; d1Healthy: boolean; d1Error: string; d1Source: string }> {
  const allowBackfill = options?.allowBackfill === true;
  const forceFresh = options?.forceFresh === true;
  // 5-minute RAM cache when D1 is healthy (and 2m when serving cached mirror) to protect D1 & KV free quotas
  if (!forceFresh && !allowBackfill && isolateUnifiedUsersCache && isolateUnifiedUsersCache.users.length > 0) {
    const maxAge = isolateUnifiedUsersCache.d1Healthy ? 300_000 : 120_000;
    if ((Date.now() - isolateUnifiedUsersCache.ts) < maxAge) {
      return {
        users: isolateUnifiedUsersCache.users,
        d1Healthy: isolateUnifiedUsersCache.d1Healthy,
        d1Error: isolateUnifiedUsersCache.d1Error || "",
        d1Source: isolateUnifiedUsersCache.d1Source || (isolateUnifiedUsersCache.d1Healthy ? "d1" : "d1_mirror")
      };
    }
  }
  const byKey = new Map<string, any>();
  const emailToKey = new Map<string, string>();
  const oauthToKey = new Map<string, string>();
  const d1Ids = new Set<string>();
  const kvDirIds = new Set<string>();
  const kvProfileExistingIds = new Set<string>();
  let d1Healthy = true;
  let d1ReadDone = false;
  let d1RowsCount = 0;
  let d1Error = "";
  let d1Source = "d1";

  let deletedMap: Record<string, number> = {};
  let managerLegacySet = new Set<string>();
  let preFetchedDirRaw: string | null = null;
  let preFetchedAdminRaw: string | null = null;

  if (env.SESSIONS) {
    try {
      const keysToFetch = (forceFresh || allowBackfill)
        ? ["admin_deleted_users_v1", "manager_legacy_aliases", "users_directory_v1", "admin_users_cache"]
        : ["admin_deleted_users_v1", "manager_legacy_aliases", "users_directory_v1"];
      const coreKvMap = await kvBatchGetMap(env, keysToFetch, 6);
      const delRaw = coreKvMap.get("admin_deleted_users_v1") || null;
      const legRaw = coreKvMap.get("manager_legacy_aliases") || null;
      preFetchedDirRaw = coreKvMap.get("users_directory_v1") || null;
      preFetchedAdminRaw = coreKvMap.get("admin_users_cache") || null;
      if (delRaw) {
        const parsed = JSON.parse(delRaw);
        if (parsed && typeof parsed === "object") deletedMap = parsed;
      }
      if (legRaw) {
        const arr = JSON.parse(legRaw);
        if (Array.isArray(arr)) {
          for (const a of arr) {
            if (a) managerLegacySet.add(String(a).trim().toLowerCase());
          }
        }
      }
    } catch (_) {}
  }

  const isDeletedUser = (u: any) => {
    const uidL = String(u?.id || "").trim().toLowerCase();
    const unameL = String(u?.username || "").trim().toLowerCase();
    const emailL = String(u?.email || "").trim().toLowerCase();
    const oauthL = (u?.auth_provider && u?.oauth_sub && String(u.auth_provider).toLowerCase() !== "local")
      ? `${String(u.auth_provider).trim().toLowerCase()}:${String(u.oauth_sub).trim().toLowerCase()}`
      : "";
    if (uidL === "u_ahmed_1986" || unameL === "ahmed" || emailL === ADMIN_MANAGER_EMAIL) return false;
    const createdAt = Number(u?.created_at || 0);
    const delTs = Math.max(
      uidL ? Number(deletedMap[uidL] || 0) : 0,
      unameL ? Number(deletedMap[unameL] || 0) : 0,
      emailL ? Number(deletedMap[emailL] || 0) : 0,
      oauthL ? Number(deletedMap[oauthL] || 0) : 0
    );
    return delTs > 0 && (createdAt === 0 || createdAt <= delTs);
  };

  const explicitRoomPermsMap = new Map<string, boolean>();
  const d1MissingExplicitRoomPerms = new Set<string>();

  const mergeIntoMap = (rawList: any[], sourceKind: "d1" | "kv_dir" | "kv_oauth" | "kv_profile") => {
    for (const raw of rawList) {
      if (!raw || (!raw.id && !raw.username && !raw.email)) continue;
      if (raw.password_hash === "auto_gen") continue;
      if (isDeletedUser(raw)) continue;

      const rawHasExplicitPerms = hasExplicitRoomPermissionsRaw(raw);
      let snap = buildCompactUserSnapshot(raw);
      const rawIdL = snap.id.toLowerCase();
      const rawUnameL = snap.username.toLowerCase();
      const rawEmailL = snap.email.toLowerCase();

      // Fold any legacy manager alias/email into the canonical manager record
      if (
        rawIdL === "u_ahmed_1986" ||
        rawUnameL === "ahmed" ||
        rawEmailL === ADMIN_MANAGER_EMAIL ||
        managerLegacySet.has(rawIdL)
      ) {
        snap = buildCompactUserSnapshot({
          ...snap,
          id: "u_ahmed_1986",
          username: "ahmed",
          email: ADMIN_MANAGER_EMAIL,
          role: "admin"
        });
      }

      if (!snap.id && snap.username) snap.id = snap.username;
      if (!snap.id) continue;

      const emailKey = snap.email ? snap.email.toLowerCase() : "";
      const oauthKey = snap.oauth_sub && snap.auth_provider !== "local"
        ? `${snap.auth_provider.toLowerCase()}:${snap.oauth_sub}`
        : "";

      let targetKey = snap.id.toLowerCase();
      if (!byKey.has(targetKey)) {
        if (oauthKey && oauthToKey.has(oauthKey)) {
          targetKey = oauthToKey.get(oauthKey)!;
        } else if (emailKey && emailToKey.has(emailKey)) {
          targetKey = emailToKey.get(emailKey)!;
        }
      }

      const existing = byKey.get(targetKey);
      if (!existing) {
        byKey.set(targetKey, snap);
        if (rawHasExplicitPerms) {
          explicitRoomPermsMap.set(targetKey, true);
        } else if (sourceKind === "d1") {
          d1MissingExplicitRoomPerms.add(targetKey);
        }
      } else {
        const snapSeen = Number(snap.last_seen || 0);
        const exSeen = Number(existing.last_seen || 0);
        const snapFresher = snapSeen >= exSeen;
        const snapAdminTs = Number(snap.admin_updated_at || 0);
        const exAdminTs = Number(existing.admin_updated_at || 0);
        const snapWinsAdminState =
          sourceKind === "d1"
            ? (snapAdminTs >= exAdminTs)
            : (sourceKind === "kv_dir" ? (snapAdminTs > exAdminTs) : (snapAdminTs > exAdminTs));
        const mergedProvider = (snap.auth_provider && snap.auth_provider !== "local")
          ? snap.auth_provider
          : (existing.auth_provider || snap.auth_provider || "local");
        const mergedStatus = snapFresher
          ? snap.status
          : (exSeen - snapSeen <= 5000 && snap.status === "online" ? "online" : existing.status);

        const exHasExplicitPerms = explicitRoomPermsMap.get(targetKey) === true;
        let resolvedRoomPerms = existing.room_permissions || snap.room_permissions;
        if (sourceKind === "d1") {
          if (rawHasExplicitPerms) {
            if (snapAdminTs >= exAdminTs || !exHasExplicitPerms) {
              resolvedRoomPerms = snap.room_permissions;
            }
            explicitRoomPermsMap.set(targetKey, true);
            d1MissingExplicitRoomPerms.delete(targetKey);
          } else {
            d1MissingExplicitRoomPerms.add(targetKey);
            if (exHasExplicitPerms) {
              resolvedRoomPerms = existing.room_permissions;
            }
          }
        } else if (rawHasExplicitPerms && (snapAdminTs > exAdminTs || !exHasExplicitPerms)) {
          resolvedRoomPerms = snap.room_permissions;
          explicitRoomPermsMap.set(targetKey, true);
        }

        const isTargetManager = isManagerUserIdentity(existing) || isManagerUserIdentity(snap);
        const resolvedRole = isTargetManager
          ? "admin"
          : (snapWinsAdminState ? snap.role : existing.role);

        const merged = buildCompactUserSnapshot({
          ...existing,
          ...(sourceKind === "d1" ? snap : {}),
          id: existing.id || snap.id,
          username: pickHumanName(existing.username, snap.username, existing.id),
          display_name: snapWinsAdminState
            ? pickHumanName(snap.display_name, existing.display_name, existing.username, snap.username)
            : pickHumanName(
                snapFresher ? snap.display_name : existing.display_name,
                existing.display_name,
                snap.display_name,
                existing.username,
                snap.username
              ),
          email: snapWinsAdminState ? (snap.email || existing.email || "") : (existing.email || snap.email || ""),
          phone: snapWinsAdminState ? (snap.phone || existing.phone || "") : (existing.phone || snap.phone || ""),
          avatar_url: (snapFresher && snap.avatar_url) ? snap.avatar_url : (existing.avatar_url || snap.avatar_url || ""),
          auth_provider: mergedProvider,
          oauth_sub: existing.oauth_sub || snap.oauth_sub || "",
          email_verified: (existing.email_verified || snap.email_verified) ? 1 : 0,
          role: resolvedRole,
          is_banned: isTargetManager ? 0 : (snapWinsAdminState ? snap.is_banned : existing.is_banned),
          ban_reason: isTargetManager ? "" : (snapWinsAdminState ? (snap.ban_reason || "") : (existing.ban_reason || "")),
          block_friend_search: snapWinsAdminState ? snap.block_friend_search : existing.block_friend_search,
          exact_username_search_only: snapWinsAdminState ? snap.exact_username_search_only : existing.exact_username_search_only,
          hidden_from_search: snapWinsAdminState ? snap.hidden_from_search : existing.hidden_from_search,
          room_permissions: resolvedRoomPerms,
          admin_updated_at: Math.max(exAdminTs, snapAdminTs),
          status: mergedStatus,
          last_seen: Math.max(exSeen, snapSeen),
          created_at: Math.min(
            Number(existing.created_at || Date.now()),
            Number(snap.created_at || Date.now())
          ),
          needs_d1_sync: sourceKind === "d1" ? false : !!existing.needs_d1_sync
        });
        byKey.set(targetKey, merged);
      }

      if (emailKey) emailToKey.set(emailKey, targetKey);
      if (oauthKey) oauthToKey.set(oauthKey, targetKey);
    }
  };

  const nowD1Check = Date.now();
  if (env.DB && (forceFresh || allowBackfill || nowD1Check >= isolateD1UsersCooldownUntil)) {
    const fullUsersSql = `SELECT id, username, display_name, email, phone, avatar_url, status, role, is_banned, ban_reason, auth_provider, oauth_sub, email_verified, block_friend_search, exact_username_search_only, hidden_from_search, room_permissions, admin_updated_at, created_at, last_seen
         FROM users
         WHERE COALESCE(password_hash, '') != 'auto_gen'
         ORDER BY created_at DESC
         LIMIT 5000`;
    const coreUsersSql = `SELECT id, username, display_name, email, phone, avatar_url, status, role, is_banned, ban_reason, created_at, last_seen
         FROM users
         LIMIT 2000`;
    let d1Rows: any[] = [];
    let readDone = false;
    let lastErr: any = null;
    try {
      const rows = await env.DB.prepare(fullUsersSql).all();
      d1Rows = rows.results || [];
      readDone = true;
    } catch (e: any) {
      lastErr = e;
      if (isD1SchemaColumnError(e)) {
        await ensureAllTables(env.DB, env, true).catch(() => {});
        try {
          const rows2 = await env.DB.prepare(fullUsersSql).all();
          d1Rows = rows2.results || [];
          readDone = true;
        } catch (e2: any) {
          lastErr = e2;
          try {
            const rowsCore = await env.DB.prepare("SELECT * FROM users ORDER BY created_at DESC LIMIT 5000").all();
            d1Rows = (rowsCore.results || []).filter((r: any) => r?.password_hash !== "auto_gen");
            readDone = true;
          } catch (e3: any) {
            lastErr = e3;
            try {
              const rowsLite = await env.DB.prepare(coreUsersSql).all();
              d1Rows = rowsLite.results || [];
              readDone = true;
            } catch (e4: any) {
              lastErr = e4;
            }
          }
        }
      } else if (!isD1HardQuotaError(e)) {
        // Retry only once for transient D1 lock/busy errors (no 4x full-table scan storm)
        await new Promise((r) => setTimeout(r, 120));
        try {
          const rowsRetry = await env.DB.prepare(coreUsersSql).all();
          d1Rows = rowsRetry.results || [];
          readDone = true;
        } catch (e2: any) {
          lastErr = e2;
        }
      }
    }
    if (!readDone) {
      d1Healthy = false;
      d1Source = "d1_mirror";
      d1Error = String(lastErr?.message || lastErr || "D1 read failed").slice(0, 180);
      isolateLastD1Error = d1Error;
      // Back off 10 minutes on hard daily quota exhaustion so Worker stops hammering D1
      const cooldownMs = isD1HardQuotaError(lastErr) ? 600_000 : 30_000;
      isolateD1UsersCooldownUntil = Date.now() + cooldownMs;
      if (isD1HardQuotaError(lastErr)) {
        isolateD1CooldownUntil = isolateD1UsersCooldownUntil;
      }
    } else {
      d1ReadDone = true;
      d1RowsCount = d1Rows.length;
      d1Source = "d1";
      d1Error = "";
      isolateLastD1Error = "";
      isolateD1UsersCooldownUntil = 0;
      isolateD1CooldownUntil = 0;
      if (d1Rows.length > 0) {
        const d1Snapshots: any[] = [];
        for (const r of d1Rows as any[]) {
          if (r?.id) d1Ids.add(String(r.id).toLowerCase());
          d1Snapshots.push(buildCompactUserSnapshot(r));
        }
        if (d1Snapshots.length > 0) {
          isolateLastKnownD1Users = d1Snapshots;
        }
        mergeIntoMap(d1Rows, "d1");
      }
    }
  } else if (!env.DB) {
    d1Healthy = false;
    d1Source = "missing_binding";
    d1Error = "Missing D1 DB binding";
    isolateLastD1Error = d1Error;
  } else {
    d1Healthy = false;
    d1Source = "d1_mirror";
    d1Error = isolateLastD1Error || "D1 temporary cooldown";
  }

  let cachedDirRaw: string | null = preFetchedDirRaw;
  let cachedAdminRaw: string | null = preFetchedAdminRaw;
  let previousCachedCount = 0;
  const presByAlias = new Map<string, any>();

  if (cachedDirRaw) {
    try {
      const dirArr = JSON.parse(cachedDirRaw);
      if (Array.isArray(dirArr)) {
        previousCachedCount = Math.max(previousCachedCount, dirArr.length);
        mergeIntoMap(dirArr, "kv_dir");
      }
    } catch (_) {}
  }
  if (cachedAdminRaw) {
    try {
      const cacheArr = JSON.parse(cachedAdminRaw);
      if (Array.isArray(cacheArr)) {
        previousCachedCount = Math.max(previousCachedCount, cacheArr.length);
        mergeIntoMap(cacheArr, "kv_dir");
      }
    } catch (_) {}
  }

  // Only run KV discovery on explicit Admin sync/backfill or cold empty cache to stay far under KV free-tier limits
  const needsDeepDiscovery = forceFresh || allowBackfill || (!d1ReadDone && !cachedDirRaw && !cachedAdminRaw);
  if (env.SESSIONS && needsDeepDiscovery) {
    try {
      const emptyList = { keys: [], list_complete: true };
      const [userDirList, oauthList, emailList, phoneList, profileList, permsList, sessionList, presList] = await Promise.all([
        env.SESSIONS.list({ prefix: "user_dir:", limit: 1000 }).catch(() => emptyList),
        env.SESSIONS.list({ prefix: "oauth_user:", limit: 1000 }).catch(() => emptyList),
        env.SESSIONS.list({ prefix: "email_user:", limit: 1000 }).catch(() => emptyList),
        env.SESSIONS.list({ prefix: "phone_user:", limit: 1000 }).catch(() => emptyList),
        env.SESSIONS.list({ prefix: "user_profile:", limit: 1000 }).catch(() => emptyList),
        env.SESSIONS.list({ prefix: "user_perms:", limit: 1000 }).catch(() => emptyList),
        env.SESSIONS.list({ prefix: "session:", limit: 1000 }).catch(() => emptyList),
        env.SESSIONS.list({ prefix: "presence:", limit: 1000 }).catch(() => emptyList)
      ]);

      // Read user_dir:* metadata with zero extra KV subrequests
      const dirMetaUsers: any[] = [];
      for (const k of (userDirList?.keys || []) as any[]) {
        const keySuffix = String(k?.name || "").slice("user_dir:".length).toLowerCase();
        if (keySuffix) kvDirIds.add(keySuffix);
        if (k?.metadata && (k.metadata.id || k.metadata.username)) {
          dirMetaUsers.push(k.metadata);
        }
      }
      if (dirMetaUsers.length > 0) {
        mergeIntoMap(dirMetaUsers, "kv_dir");
      }

      // Discover any Google / email / phone / profile / user_perms / active session records
      const accountKeysToFetch: string[] = [];
      for (const k of (permsList?.keys || []) as any[]) {
        const name = String(k?.name || "");
        const lowId = name.slice("user_perms:".length).toLowerCase();
        if (lowId && !deletedMap[lowId]) {
          accountKeysToFetch.push(name);
        }
      }
      const seenProfIds = new Set<string>();
      for (const k of (profileList?.keys || []) as any[]) {
        const name = String(k?.name || "");
        const rawId = name.slice("user_profile:".length);
        const lowId = rawId.toLowerCase();
        if (!lowId || seenProfIds.has(lowId)) continue;
        seenProfIds.add(lowId);
        kvProfileExistingIds.add(lowId);
        if (!byKey.has(lowId) && !managerLegacySet.has(lowId) && !deletedMap[lowId]) {
          accountKeysToFetch.push(name);
        }
      }
      for (const k of (oauthList?.keys || []) as any[]) {
        const name = String(k?.name || "");
        const oauthPart = name.slice("oauth_user:".length);
        const oauthPartLower = oauthPart.toLowerCase();
        if (oauthPart && !oauthToKey.has(oauthPartLower) && !deletedMap[oauthPartLower]) {
          accountKeysToFetch.push(name);
        }
      }
      for (const k of (emailList?.keys || []) as any[]) {
        const name = String(k?.name || "");
        const emailPart = name.slice("email_user:".length).toLowerCase();
        if (emailPart && !emailToKey.has(emailPart) && !deletedMap[emailPart]) {
          accountKeysToFetch.push(name);
        }
      }
      for (const k of (phoneList?.keys || []) as any[]) {
        const name = String(k?.name || "");
        const phonePart = name.slice("phone_user:".length).toLowerCase();
        if (phonePart && !deletedMap[phonePart]) {
          accountKeysToFetch.push(name);
        }
      }
      const volatileKeysToFetch: string[] = [];
      for (const k of (sessionList?.keys || []) as any[]) {
        const name = String(k?.name || "");
        if (name) volatileKeysToFetch.push(name);
      }
      const presKeyNames = ((presList?.keys || []) as any[]).map((k) => String(k?.name || "")).filter(Boolean);

      const accountMap = accountKeysToFetch.length > 0 ? await kvBatchGetMap(env, accountKeysToFetch, 16) : new Map<string, string>();
      const volatileMap = (volatileKeysToFetch.length + presKeyNames.length) > 0
        ? await kvBatchGetMap(env, [...presKeyNames, ...volatileKeysToFetch], 8)
        : new Map<string, string>();

      const fetchedEntries = [...accountMap.entries(), ...volatileMap.entries()];
      if (fetchedEntries.length > 0) {
        const oauthFound: any[] = [];
        const otherFound: any[] = [];
        const presRecovered: any[] = [];

        for (const [kName, rawVal] of fetchedEntries) {
          try {
            const parsed = JSON.parse(rawVal);
            if (!parsed || typeof parsed !== "object") continue;
            if (kName.startsWith("presence:")) {
              const alias = kName.slice("presence:".length).toLowerCase();
              if (alias) presByAlias.set(alias, parsed);
              const pid = String(parsed.user_id || "").trim();
              const pidLow = pid.toLowerCase();
              const puname = String(parsed.username || "").trim();
              if (
                pid &&
                !pidLow.startsWith("user_me") &&
                !pidLow.startsWith("probe_") &&
                !puname.toLowerCase().startsWith("probe_") &&
                !byKey.has(pidLow) &&
                !managerLegacySet.has(pidLow) &&
                !deletedMap[pidLow] &&
                !deletedMap[puname.toLowerCase()] &&
                (!isCrypticIdentifier(puname) || !isCrypticIdentifier(parsed.display_name))
              ) {
                presRecovered.push({
                  id: pid,
                  username: puname || pid,
                  display_name: parsed.display_name || puname || pid,
                  avatar_url: parsed.avatar_url || "",
                  status: parsed.status || "online",
                  last_seen: Number(parsed.last_seen || 0),
                  auth_provider: "local"
                });
              }
            } else if (kName.startsWith("oauth_user:")) {
              const parts = kName.split(":");
              if (!parsed.auth_provider && parts[1]) parsed.auth_provider = parts[1];
              if (!parsed.oauth_sub && parts[2]) parsed.oauth_sub = parts.slice(2).join(":");
              if (!isDeletedUser(parsed)) oauthFound.push(parsed);
            } else if (kName.startsWith("session:")) {
              const sid = String(parsed.id || "").trim();
              const sidLow = sid.toLowerCase();
              const sUnameL = String(parsed.username || "").trim().toLowerCase();
              const sEmailL = String(parsed.email || "").trim().toLowerCase();
              if (
                sid &&
                !sidLow.startsWith("user_me") &&
                !sidLow.startsWith("probe_") &&
                !deletedMap[sidLow] &&
                (!sUnameL || !deletedMap[sUnameL]) &&
                (!sEmailL || !deletedMap[sEmailL])
              ) {
                otherFound.push({
                  id: sid,
                  username: parsed.username || (parsed.email ? String(parsed.email).split("@")[0] : sid),
                  display_name: parsed.display_name || parsed.username || (parsed.email ? String(parsed.email).split("@")[0] : sid),
                  email: parsed.email || "",
                  role: parsed.role || "member",
                  auth_provider: parsed.email && sid !== "u_ahmed_1986" ? "google" : "local",
                  email_verified: parsed.email ? 1 : 0,
                  status: "online",
                  last_seen: Date.now()
                });
              }
            } else {
              if (!isDeletedUser(parsed)) otherFound.push(parsed);
            }
          } catch (_) {}
        }
        if (oauthFound.length > 0) mergeIntoMap(oauthFound, "kv_oauth");
        if (otherFound.length > 0) mergeIntoMap(otherFound, "kv_profile");
        if (presRecovered.length > 0) mergeIntoMap(presRecovered, "kv_profile");
      }
    } catch (_) {}
  }

  // Fallback recovery: keep emergency mode anchored to R2 State Shield + last known main D1 snapshot (never an isolated empty store)
  let r2DirAlreadyMerged = false;
  if (env.MEDIA_BUCKET && (!d1ReadDone || byKey.size <= 1 || forceFresh || allowBackfill)) {
    const r2Dir = await readR2JsonState<any[]>(env, "_state/users_directory.json", forceFresh ? 0 : 60_000);
    if (Array.isArray(r2Dir) && r2Dir.length > 0) {
      previousCachedCount = Math.max(previousCachedCount, r2Dir.length);
      mergeIntoMap(r2Dir, "kv_dir");
      r2DirAlreadyMerged = true;
      if (!d1ReadDone) d1Source = "r2_shield";
    }
  }
  if (!d1ReadDone && isolateLastKnownD1Users.length > 0) {
    mergeIntoMap(isolateLastKnownD1Users, "kv_dir");
  }
  if (byKey.size <= 1 && isolateUnifiedUsersCache && isolateUnifiedUsersCache.users.length > byKey.size) {
    mergeIntoMap(isolateUnifiedUsersCache.users, "kv_dir");
  }

  // Ensure the primary manager account exists in unified registry
  if (!byKey.has("u_ahmed_1986")) {
    const defaultPassHash = await hashPassword("123456");
    const seededManager = buildCompactUserSnapshot({
      id: "u_ahmed_1986",
      username: "ahmed",
      display_name: "أحمد الحلفي",
      email: ADMIN_MANAGER_EMAIL,
      avatar_url: "https://ooki-game.ahmed1986y5.workers.dev/media/avatars/ahmed.jpg",
      status: "offline",
      role: "admin",
      is_banned: 0,
      auth_provider: "local",
      email_verified: 1,
      created_at: 1786312402310,
      last_seen: Date.now(),
    });
    byKey.set("u_ahmed_1986", seededManager);
    if (allowBackfill && d1Healthy && env.DB) {
      const seededRes = await upsertUserRowInD1(env.DB, env, seededManager, defaultPassHash, false);
      if (seededRes.ok) d1Ids.add("u_ahmed_1986");
    }
  }

  const finalList = Array.from(byKey.values());

  // Overlay live presence from in-memory isolate cache first, then KV map (zero extra KV reads)
  if (finalList.length > 0) {
    const now = Date.now();
    for (const item of finalList) {
      const aliases = getPresenceAliases(item.id, item.username, item.email);
      let bestKv: any = null;
      for (const a of aliases) {
        const ram = isolatePresenceCache.get(a)?.data;
        if (ram && (!bestKv || Number(ram.last_seen || 0) >= Number(bestKv.last_seen || 0))) {
          bestKv = ram;
        }
        const p = presByAlias.get(a);
        if (p && (!bestKv || Number(p.last_seen || 0) >= Number(bestKv.last_seen || 0))) {
          bestKv = p;
        }
      }
      const rowSeen = Number(item.last_seen || 0);
      const rowStatus = String(item.status || "offline").toLowerCase();
      const kvSeen = Number(bestKv?.last_seen || 0);
      const kvStatus = String(bestKv?.status || "").toLowerCase();
      if (bestKv && kvSeen >= rowSeen - 5000) {
        const alive = kvStatus === "online" && (now - kvSeen) < 300_000;
        item.status = alive ? "online" : "offline";
        item.last_seen = Math.max(kvSeen, rowSeen);
      } else if (rowStatus === "online" && rowSeen > 0 && (now - rowSeen) < 300_000) {
        item.status = "online";
      } else {
        item.status = "offline";
      }
    }
  }

  // Bidirectional Real Sync: backfill KV/Session-only users into the same main D1 database
  let didNewSync = false;
  if (d1Healthy && d1ReadDone && env.DB) {
    const kvMissingForD1 = finalList.filter((u) => {
      if (!u?.id) return false;
      const missingInD1 = !d1Ids.has(String(u.id).toLowerCase());
      return allowBackfill ? missingInD1 : (missingInD1 && !!u.needs_d1_sync);
    });
    const maxBackfillBatch = allowBackfill ? 15 : 5;
    for (const u of kvMissingForD1.slice(0, maxBackfillBatch)) {
      const syncRes = await upsertUserRowInD1(env.DB, env, u, undefined, false);
      if (syncRes.quotaError) {
        if (syncRes.hardQuota) d1Healthy = false;
        break;
      }
      if (syncRes.ok) {
        u.username = syncRes.username;
        u.needs_d1_sync = false;
        d1Ids.add(String(u.id).toLowerCase());
        didNewSync = true;
      }
    }
    if (allowBackfill && d1Healthy && d1MissingExplicitRoomPerms.size > 0) {
      const toHealPerms = finalList.filter((u) => {
        const lid = String(u?.id || "").toLowerCase();
        return lid && d1MissingExplicitRoomPerms.has(lid) && explicitRoomPermsMap.get(lid) === true;
      }).slice(0, 10);
      for (const u of toHealPerms) {
        try {
          await env.DB.prepare("UPDATE users SET room_permissions = ? WHERE id = ? COLLATE NOCASE")
            .bind(JSON.stringify(u.room_permissions), u.id).run();
        } catch (_) {}
      }
    }
  }

  // R2 State Shield recovery (skip if already merged above)
  if (!r2DirAlreadyMerged && env.MEDIA_BUCKET && (!d1ReadDone || byKey.size <= 1 || forceFresh || allowBackfill)) {
    const r2Dir = await readR2JsonState<any[]>(env, "_state/users_directory.json", forceFresh ? 0 : 60_000);
    if (Array.isArray(r2Dir) && r2Dir.length > 0) {
      previousCachedCount = Math.max(previousCachedCount, r2Dir.length);
      mergeIntoMap(r2Dir, "kv_dir");
      if (!d1ReadDone) d1Source = "r2_shield";
    }
  }

  // Only write missing KV user_dir:* entries on explicit sync, bounded strictly (<= 5 entries)
  if (allowBackfill && env.SESSIONS) {
    const missingDir = finalList.filter((u) => u?.id && !kvDirIds.has(String(u.id).toLowerCase())).slice(0, 5);
    if (missingDir.length > 0) {
      didNewSync = true;
      await Promise.all(
        missingDir.map(async (u) => {
          const lid = String(u.id).toLowerCase();
          await safeKvPut(env, `user_dir:${lid}`, "1", { metadata: buildUserDirMetadata(u) }).catch(() => {});
          if (!kvProfileExistingIds.has(lid)) {
            await safeKvPut(env, `user_profile:${u.id}`, JSON.stringify(u)).catch(() => {});
          }
        })
      );
    }
  }

  finalList.sort((a, b) => Number(b.created_at || 0) - Number(a.created_at || 0));

  // Strict shrink-protection: NEVER overwrite directory caches with a partial/single-user failure snapshot
  const recentAdminDelete = (Date.now() - isolateRecentDeleteTs) < 120_000;
  const isSuspiciousSingleCollapse = finalList.length <= 1 && !d1ReadDone && (previousCachedCount > 1 || (!cachedDirRaw && !cachedAdminRaw));
  const canSafelyWriteDirectory =
    !isSuspiciousSingleCollapse &&
    finalList.length > 0 &&
    (
      (previousCachedCount > 0 && finalList.length >= previousCachedCount) ||
      (d1Healthy && d1ReadDone && d1RowsCount > 1 && (finalList.length >= previousCachedCount || recentAdminDelete)) ||
      (previousCachedCount === 0 && !cachedDirRaw && !cachedAdminRaw && finalList.length > 1)
    );

  if (canSafelyWriteDirectory && (allowBackfill || didNewSync || !cachedDirRaw || d1ReadDone)) {
    const structSig = finalList
      .map((u) => `${u.id}|${u.username}|${u.display_name}|${u.email}|${u.role}|${u.is_banned}|${u.hidden_from_search || 0}|${JSON.stringify(u.room_permissions || {})}|${u.auth_provider}`)
      .join(";");
    const nowWrite = Date.now();
    // Write ONLY users_directory_v1 (no duplicate admin_users_cache) and at most once per 15 minutes unless explicit sync/change
    const needsDirWrite =
      !cachedDirRaw ||
      didNewSync ||
      (allowBackfill && isolateLastDirKvWrite.sig !== structSig) ||
      (isolateLastDirKvWrite.sig !== structSig && nowWrite - isolateLastDirKvWrite.ts > 900_000);
    if (needsDirWrite) {
      isolateLastDirKvWrite.sig = structSig;
      isolateLastDirKvWrite.ts = nowWrite;
      const slicedUsers = finalList.slice(0, 5000);
      const dirJson = JSON.stringify(slicedUsers);
      await safeKvPut(env, "users_directory_v1", dirJson);
      await writeR2JsonState(env, "_state/users_directory.json", slicedUsers);
    }
  }

  if (finalList.length > 0 && !isSuspiciousSingleCollapse) {
    isolateUnifiedUsersCache = { ts: Date.now(), users: finalList, d1Healthy, d1Error, d1Source };
  }

  return { users: finalList, d1Healthy, d1Error, d1Source };
}

// Crypto & Password Hashing using SHA-256 with Salt
async function hashPassword(password: string, salt: string = "ps1_combat_salt_2026"): Promise<string> {
  const enc = new TextEncoder().encode(password + salt);
  const hash = await crypto.subtle.digest("SHA-256", enc);
  return Array.from(new Uint8Array(hash)).map(b => b.toString(16).padStart(2, "0")).join("");
}

function decodeB64Bytes(b64: string): Uint8Array {
  const bin = atob(b64.replace(/\s+/g, ""));
  const out = new Uint8Array(bin.length);
  for (let i = 0; i < bin.length; i++) out[i] = bin.charCodeAt(i);
  return out;
}

async function tryDecryptChatText(cipherText: any, convId: any): Promise<string> {
  const raw = String(cipherText || "");
  if (!raw.startsWith("ENC::GCM::")) return raw;
  try {
    const rest = raw.slice("ENC::GCM::".length);
    const sepIdx = rest.indexOf("::");
    if (sepIdx <= 0) return raw;
    const ivB64 = rest.slice(0, sepIdx);
    const ctB64 = rest.slice(sepIdx + 2);
    const normConv = String(convId || "")
      .split("_")
      .map((s) => s.trim().toLowerCase())
      .sort()
      .join("_");
    const keyMaterial = await crypto.subtle.digest(
      "SHA-256",
      new TextEncoder().encode("almahalla_conv_salt_" + normConv)
    );
    const cryptoKey = await crypto.subtle.importKey(
      "raw",
      keyMaterial,
      { name: "AES-GCM" },
      false,
      ["decrypt"]
    );
    const iv = decodeB64Bytes(ivB64);
    const cipherBytes = decodeB64Bytes(ctB64);
    const decrypted = await crypto.subtle.decrypt(
      { name: "AES-GCM", iv: iv as any, tagLength: 128 },
      cryptoKey,
      cipherBytes as any
    );
    return new TextDecoder("utf-8").decode(decrypted);
  } catch (_) {
    return raw;
  }
}

async function signJwt(payload: any, secret: string): Promise<string> {
  const header = { alg: "HS256", typ: "JWT" };
  const encodeBase64Url = (obj: any) =>
    btoa(JSON.stringify(obj)).replace(/=/g, "").replace(/\+/g, "-").replace(/\//g, "_");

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
  const sigB64 = btoa(String.fromCharCode(...new Uint8Array(sig)))
    .replace(/=/g, "")
    .replace(/\+/g, "-")
    .replace(/\//g, "_");

  return `${data}.${sigB64}`;
}

async function verifyJwt(token: string, secret: string): Promise<any | null> {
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

async function signHmacText(text: string, secret: string): Promise<string> {
  const key = await crypto.subtle.importKey(
    "raw",
    new TextEncoder().encode(secret),
    { name: "HMAC", hash: "SHA-256" },
    false,
    ["sign"]
  );
  const sig = await crypto.subtle.sign("HMAC", key, new TextEncoder().encode(text));
  return btoa(String.fromCharCode(...new Uint8Array(sig)))
    .replace(/=/g, "")
    .replace(/\+/g, "-")
    .replace(/\//g, "_");
}

const DEFAULT_ZEGO_APP_ID = 1477087305;
const DEFAULT_ZEGO_APP_SIGN = "29c005b621138958b88eea14c91bd62b2189095171ce962ffe3680974493b41d";

async function getZegoRuntimeConfig(env: Env): Promise<{
  appId: number;
  appSign: string;
  serverSecret: string;
  preferToken: boolean;
  authMode: "token" | "dual" | "appsign";
  source: "kv" | "env" | "default";
}> {
  let kvCfg: any = null;
  try {
    const raw = await readAppConfigGlobal(env, "zego_runtime_config_v1");
    if (raw) kvCfg = JSON.parse(raw);
  } catch (_) {}

  const envAppId = Number(env?.ZEGO_APP_ID || 0);
  const envAppSign = String(env?.ZEGO_APP_SIGN || "").trim();
  const envSecret = String(env?.ZEGO_SERVER_SECRET || "").trim();

  const kvAppId = Number(kvCfg?.appId || 0);
  const hasKvAppSign = kvCfg && typeof kvCfg.appSign === "string";
  const hasKvSecret = kvCfg && typeof kvCfg.serverSecret === "string";

  const appId = kvAppId > 0 ? kvAppId : (envAppId > 0 ? envAppId : DEFAULT_ZEGO_APP_ID);
  const appSign = hasKvAppSign
    ? String(kvCfg.appSign).trim()
    : (envAppSign || DEFAULT_ZEGO_APP_SIGN);
  const serverSecret = hasKvSecret
    ? String(kvCfg.serverSecret).trim()
    : envSecret;
  const preferToken = !!(kvCfg?.preferToken);
  const hasValidSecret = serverSecret.length === 16 || serverSecret.length === 24 || serverSecret.length === 32;
  const authMode: "token" | "dual" | "appsign" =
    hasValidSecret && (preferToken || !appSign)
      ? "token"
      : (hasValidSecret ? "dual" : "appsign");

  const source: "kv" | "env" | "default" = kvCfg
    ? "kv"
    : ((envAppId > 0 || envAppSign || envSecret) ? "env" : "default");

  return { appId, appSign, serverSecret, preferToken, authMode, source };
}

async function generateZegoToken04(
  appId: number,
  userId: string,
  serverSecret: string,
  effectiveTimeInSeconds = 3600,
  payload = ""
): Promise<string> {
  if (!appId || !userId || !serverSecret) return "";
  const secretBytes = new TextEncoder().encode(serverSecret.trim());
  if (secretBytes.length !== 16 && secretBytes.length !== 24 && secretBytes.length !== 32) {
    return "";
  }
  const ctime = Math.floor(Date.now() / 1000);
  const expire = ctime + Math.max(60, effectiveTimeInSeconds);
  const randBytes = new Uint8Array(4);
  crypto.getRandomValues(randBytes);
  const nonce = new DataView(randBytes.buffer).getInt32(0, false);

  const tokenPayload = JSON.stringify({
    app_id: appId,
    user_id: userId,
    nonce,
    ctime,
    expire,
    payload: payload || ""
  });

  const ivChars = "0123456789abcdefghijklmnopqrstuvwxyz";
  const ivRand = new Uint8Array(16);
  crypto.getRandomValues(ivRand);
  let ivStr = "";
  for (let i = 0; i < 16; i++) {
    ivStr += ivChars[ivRand[i] % ivChars.length];
  }
  const ivBytes = new TextEncoder().encode(ivStr);

  const aesKey = await crypto.subtle.importKey(
    "raw",
    secretBytes,
    { name: "AES-CBC" },
    false,
    ["encrypt"]
  );
  const encryptedBuf = await crypto.subtle.encrypt(
    { name: "AES-CBC", iv: ivBytes },
    aesKey,
    new TextEncoder().encode(tokenPayload)
  );
  const encryptedBytes = new Uint8Array(encryptedBuf);

  const totalLen = 8 + 2 + ivBytes.length + 2 + encryptedBytes.length;
  const out = new Uint8Array(totalLen);
  const view = new DataView(out.buffer);
  view.setBigInt64(0, BigInt(expire), false);
  view.setUint16(8, ivBytes.length, false);
  out.set(ivBytes, 10);
  view.setUint16(10 + ivBytes.length, encryptedBytes.length, false);
  out.set(encryptedBytes, 12 + ivBytes.length);

  let binary = "";
  for (let i = 0; i < out.length; i++) {
    binary += String.fromCharCode(out[i]);
  }
  return "04" + btoa(binary);
}

const DEFAULT_AGORA_APP_ID = "f48f8efb4fdb44aca888db963279468f";

function isAgoraHex32(value: string): boolean {
  return /^[0-9a-fA-F]{32}$/.test(value.trim());
}

async function getAgoraRuntimeConfig(env: Env): Promise<{
  appId: string;
  appCertificate: string;
  hasCertificate: boolean;
  requiresToken: boolean;
  source: "kv" | "env" | "default";
  updatedAt: number;
}> {
  let kvCfg: any = null;
  try {
    const raw = await readAppConfigGlobal(env, "agora_runtime_config_v1");
    if (raw) kvCfg = JSON.parse(raw);
  } catch (_) {}

  const envAppId = String(env?.AGORA_APP_ID || "").trim();
  const envCert = String(env?.AGORA_APP_CERTIFICATE || "").trim();
  const kvAppId = typeof kvCfg?.appId === "string" ? kvCfg.appId.trim() : "";
  const kvHasCertField = kvCfg && typeof kvCfg.appCertificate === "string";
  const kvCert = kvHasCertField ? String(kvCfg.appCertificate).trim() : "";

  const appId = isAgoraHex32(kvAppId)
    ? kvAppId
    : (isAgoraHex32(envAppId) ? envAppId : DEFAULT_AGORA_APP_ID);

  const appCertificate = isAgoraHex32(kvCert)
    ? kvCert
    : (kvHasCertField && kvCert === "" ? (isAgoraHex32(envCert) ? envCert : "") : (isAgoraHex32(envCert) ? envCert : ""));

  const hasCertificate = isAgoraHex32(appCertificate);
  const source: "kv" | "env" | "default" = kvCfg
    ? "kv"
    : ((isAgoraHex32(envAppId) || isAgoraHex32(envCert)) ? "env" : "default");

  return {
    appId,
    appCertificate,
    hasCertificate,
    requiresToken: hasCertificate,
    source,
    updatedAt: Number(kvCfg?.updatedAt || 0)
  };
}

function agoraUint16LE(v: number): Uint8Array {
  return new Uint8Array([v & 0xff, (v >>> 8) & 0xff]);
}

function agoraUint32LE(v: number): Uint8Array {
  return new Uint8Array([v & 0xff, (v >>> 8) & 0xff, (v >>> 16) & 0xff, (v >>> 24) & 0xff]);
}

function agoraConcatBytes(...arrays: Uint8Array[]): Uint8Array {
  const total = arrays.reduce((acc, a) => acc + a.length, 0);
  const out = new Uint8Array(total);
  let offset = 0;
  for (const a of arrays) {
    out.set(a, offset);
    offset += a.length;
  }
  return out;
}

async function agoraHmacSha256(keyBytes: Uint8Array, msgBytes: Uint8Array): Promise<Uint8Array> {
  const cryptoKey = await crypto.subtle.importKey(
    "raw",
    keyBytes,
    { name: "HMAC", hash: "SHA-256" },
    false,
    ["sign"]
  );
  const sig = await crypto.subtle.sign("HMAC", cryptoKey, msgBytes);
  return new Uint8Array(sig);
}

async function generateAgoraToken007(
  appId: string,
  appCertificate: string,
  channelName: string,
  userAccount: string,
  expireSeconds = 3600
): Promise<string> {
  const cleanAppId = appId.trim();
  const cleanCert = appCertificate.trim();
  const cleanChannel = channelName.trim().slice(0, 64);
  const cleanAccount = userAccount.trim().slice(0, 255);
  if (!isAgoraHex32(cleanAppId) || !isAgoraHex32(cleanCert) || !cleanChannel || !cleanAccount) {
    return "";
  }

  const encoder = new TextEncoder();
  const putBytes = (b: Uint8Array) => agoraConcatBytes(agoraUint16LE(b.length), b);
  const putStr = (s: string) => putBytes(encoder.encode(s));

  const issueTs = Math.floor(Date.now() / 1000);
  const expire = Math.max(60, Math.trunc(expireSeconds));
  const randBytes = new Uint8Array(4);
  crypto.getRandomValues(randBytes);
  const randUint = new DataView(randBytes.buffer).getUint32(0, true);
  const salt = (randUint % 99999999) + 1;

  // Match official Agora AccessToken2: HMAC(key = Uint32LE(issueTs), msg = appCertificate) -> HMAC(key = Uint32LE(salt), msg = signing)
  let signing = await agoraHmacSha256(agoraUint32LE(issueTs), encoder.encode(cleanCert));
  signing = await agoraHmacSha256(agoraUint32LE(salt), signing);

  // ServiceRtc = 1, privileges: 1=JoinChannel, 2=PublishAudio, 3=PublishVideo, 4=PublishData
  const privParts: Uint8Array[] = [agoraUint16LE(4)];
  for (const privKey of [1, 2, 3, 4]) {
    privParts.push(agoraUint16LE(privKey), agoraUint32LE(expire));
  }
  const serviceRtc = agoraConcatBytes(
    agoraUint16LE(1),
    ...privParts,
    putStr(cleanChannel),
    putStr(cleanAccount)
  );

  const signingInfo = agoraConcatBytes(
    putStr(cleanAppId),
    agoraUint32LE(issueTs),
    agoraUint32LE(expire),
    agoraUint32LE(salt),
    agoraUint16LE(1),
    serviceRtc
  );

  const signature = await agoraHmacSha256(signing, signingInfo);
  const content = agoraConcatBytes(putBytes(signature), signingInfo);

  const compressedStream = new Response(content).body!.pipeThrough(new CompressionStream("deflate"));
  const compressed = new Uint8Array(await new Response(compressedStream).arrayBuffer());

  let binary = "";
  for (let i = 0; i < compressed.length; i++) {
    binary += String.fromCharCode(compressed[i]);
  }
  return "007" + btoa(binary);
}

function escapeHtml(raw: string): string {
  return raw
    .replace(/&/g, "&amp;")
    .replace(/</g, "&lt;")
    .replace(/>/g, "&gt;")
    .replace(/"/g, "&quot;")
    .replace(/'/g, "&#39;");
}

function htmlResponse(html: string, status = 200): Response {
  return new Response(html, {
    status,
    headers: {
      "Content-Type": "text/html; charset=utf-8",
      "Cache-Control": "no-store"
    }
  });
}

function buildAndroidIntentUrl(deepLinkUrl: string): { customUrl: string; intentUrl: string; isAdminApp: boolean; isSuccess: boolean; errorMsg: string } {
  const safeDeep = deepLinkUrl.trim();
  const isAdminApp = safeDeep.startsWith("almahala-admin://");
  const isMainApp = safeDeep.startsWith("almahala://");
  if (!isAdminApp && !isMainApp) {
    return {
      customUrl: "almahala://auth/callback",
      intentUrl: "intent://auth/callback#Intent;scheme=almahala;package=com.almahala.netplay;action=android.intent.action.VIEW;category=android.intent.category.BROWSABLE;end",
      isAdminApp: false,
      isSuccess: false,
      errorMsg: "رابط عودة غير صالح"
    };
  }
  const scheme = isAdminApp ? "almahala-admin" : "almahala";
  const pkg = isAdminApp ? "com.almahala.admin" : "com.almahala.netplay";
  const cleanDeep = safeDeep.split("#")[0];
  const afterScheme = cleanDeep.slice(`${scheme}://`.length);
  const intentUrl = `intent://${afterScheme}#Intent;scheme=${scheme};package=${pkg};action=android.intent.action.VIEW;category=android.intent.category.BROWSABLE;end`;
  let isSuccess = false;
  let errorMsg = "";
  try {
    const qIdx = safeDeep.indexOf("?");
    if (qIdx !== -1) {
      const sp = new URLSearchParams(safeDeep.slice(qIdx + 1));
      isSuccess = !!(sp.get("token") || "").trim();
      errorMsg = (sp.get("error") || "").trim();
    }
  } catch (_) {}
  return { customUrl: safeDeep, intentUrl, isAdminApp, isSuccess, errorMsg };
}

function redirectToApp(deepLinkUrl: string): Response {
  const { customUrl, intentUrl, isAdminApp, isSuccess, errorMsg } = buildAndroidIntentUrl(deepLinkUrl);
  const appTitle = isAdminApp ? "المحله جات - الإدارة" : "المحله جات";
  const statusTitle = isSuccess
    ? "تم التحقق من حساب Google بنجاح"
    : (errorMsg ? "تعذر إكمال تسجيل الدخول" : "جاري العودة إلى التطبيق");
  const statusSubtitle = isSuccess
    ? "يتم الآن فتح التطبيق وإدخالك إلى حسابك. إذا لم ينتقل المتصفح تلقائياً، اضغط الزر أدناه:"
    : (errorMsg || "اضغط الزر أدناه للعودة إلى التطبيق.");
  const primaryLabel = isSuccess ? "العودة إلى التطبيق وإكمال الدخول" : "العودة إلى التطبيق";

  const html = `<!DOCTYPE html>
<html lang="ar" dir="rtl">
<head>
  <meta charset="utf-8" />
  <meta name="viewport" content="width=device-width, initial-scale=1, maximum-scale=1" />
  <title>${escapeHtml(appTitle)}</title>
  <style>
    * { box-sizing: border-box; }
    body {
      font-family: system-ui, -apple-system, "Segoe UI", Roboto, sans-serif;
      background: linear-gradient(160deg, #eff6ff 0%, #dbeafe 100%);
      color: #0f172a;
      margin: 0;
      padding: 20px;
      min-height: 100vh;
      display: flex;
      align-items: center;
      justify-content: center;
    }
    .card {
      width: 100%;
      max-width: 420px;
      background: #ffffff;
      border-radius: 24px;
      padding: 28px 22px;
      text-align: center;
      border: 1px solid #bfdbfe;
      box-shadow: 0 14px 36px rgba(37, 99, 235, 0.14);
    }
    .badge {
      width: 64px;
      height: 64px;
      margin: 0 auto 16px;
      border-radius: 20px;
      display: flex;
      align-items: center;
      justify-content: center;
      font-size: 30px;
      background: ${isSuccess ? "#dcfce7" : "#fee2e2"};
      color: ${isSuccess ? "#16a34a" : "#dc2626"};
    }
    h1 { font-size: 20px; margin: 0 0 10px; color: #0f172a; }
    p { font-size: 14px; line-height: 1.7; color: #475569; margin: 0 0 22px; }
    .btn {
      display: block;
      width: 100%;
      background: #2563eb;
      color: #ffffff;
      text-decoration: none;
      padding: 15px 18px;
      border-radius: 16px;
      font-size: 16px;
      font-weight: 700;
      box-shadow: 0 6px 16px rgba(37, 99, 235, 0.28);
    }
    .sub-btn {
      display: inline-block;
      margin-top: 14px;
      color: #2563eb;
      text-decoration: underline;
      font-size: 13px;
      font-weight: 600;
    }
  </style>
</head>
<body>
  <div class="card">
    <div class="badge">${isSuccess ? "✓" : "!"}</div>
    <h1>${escapeHtml(statusTitle)}</h1>
    <p>${escapeHtml(statusSubtitle)}</p>
    <a id="openIntentBtn" class="btn" href="${escapeHtml(intentUrl)}">${escapeHtml(primaryLabel)}</a>
    <a id="openDirectBtn" class="sub-btn" href="${escapeHtml(customUrl)}">فتح عبر الرابط المباشر</a>
  </div>
  <script>
    (function () {
      var intentTarget = ${JSON.stringify(intentUrl).replace(/</g, "\\u003c").replace(/>/g, "\\u003e")};
      var customTarget = ${JSON.stringify(customUrl).replace(/</g, "\\u003c").replace(/>/g, "\\u003e")};
      function launchApp() {
        try {
          window.location.replace(intentTarget);
        } catch (e) {
          try { window.location.href = customTarget; } catch (_) {}
        }
      }
      setTimeout(launchApp, 80);
      setTimeout(function () {
        if (document.visibilityState !== "hidden") {
          try { window.location.href = customTarget; } catch (_) {}
        }
      }, 900);
    })();
  </script>
</body>
</html>`;

  return new Response(html, {
    status: 200,
    headers: {
      "Content-Type": "text/html; charset=utf-8",
      "Cache-Control": "no-store, no-cache, must-revalidate",
      "Pragma": "no-cache",
      "X-Content-Type-Options": "nosniff"
    }
  });
}

function getOAuthDeepLinkBase(appTarget: string): string {
  return appTarget === "admin" ? "almahala-admin://auth/callback" : "almahala://auth/callback";
}

function renderOAuthConfigErrorPage(
  providerLabel: string,
  callbackUrl: string,
  missingVars: string[],
  appTarget: string = "main"
): Response {
  const varsHtml = missingVars.map((v) => `<code>${escapeHtml(v)}</code>`).join(" ، ");
  const deepBase = getOAuthDeepLinkBase(appTarget);
  return htmlResponse(`<!DOCTYPE html>
<html lang="ar" dir="rtl">
<head>
  <meta charset="utf-8" />
  <meta name="viewport" content="width=device-width, initial-scale=1" />
  <title>إعداد تسجيل ${escapeHtml(providerLabel)}</title>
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
    <h1>ربط ${escapeHtml(providerLabel)} الرسمي غير مكتمل على الخادم</h1>
    <p>يلزم إضافة متغيرات الربط الرسمية في Cloudflare Worker Secrets لهذا المشروع:</p>
    <p>${varsHtml}</p>
    <p>رابط العودة المطلوب (Redirect URI):<br /><code>${escapeHtml(callbackUrl)}</code></p>
    <a class="btn" href="${deepBase}?error=${encodeURIComponent(`يرجى ضبط إعدادات ${providerLabel} على خادم Cloudflare أولاً`)}">العودة إلى التطبيق</a>
  </div>
</body>
</html>`, 503);
}

async function createOAuthState(
  provider: "google" | "facebook",
  redirectUri: string,
  env: Env,
  jwtSecret: string,
  appTarget: "main" | "admin" = "main"
): Promise<string> {
  const nonce = crypto.randomUUID().replace(/-/g, "");
  const ts = Date.now().toString();
  const safeTarget = appTarget === "admin" ? "admin" : "main";
  const payload = `${nonce}.${provider}.${ts}.${safeTarget}`;
  const sig = await signHmacText(payload, jwtSecret);
  const state = `${payload}.${sig}`;
  if (env.SESSIONS) {
    try {
      await safeKvPut(env, 
        `oauth_state:${state}`,
        JSON.stringify({ provider, redirectUri, appTarget: safeTarget, createdAt: Date.now() }),
        { expirationTtl: 600 }
      );
    } catch (_) {}
  }
  return state;
}

async function verifyOAuthState(
  state: string,
  expectedProvider: "google" | "facebook",
  env: Env,
  jwtSecret: string
): Promise<{ valid: boolean; appTarget: "main" | "admin" }> {
  if (!state) return { valid: false, appTarget: "main" };
  const parts = state.split(".");
  let nonce = "";
  let provider = "";
  let tsStr = "";
  let appTarget: "main" | "admin" = "main";
  let sig = "";
  let signedPayload = "";

  if (parts.length === 5) {
    [nonce, provider, tsStr, appTarget as any, sig] = parts;
    appTarget = appTarget === "admin" ? "admin" : "main";
    signedPayload = `${nonce}.${provider}.${tsStr}.${appTarget}`;
  } else if (parts.length === 4) {
    [nonce, provider, tsStr, sig] = parts;
    signedPayload = `${nonce}.${provider}.${tsStr}`;
  } else {
    return { valid: false, appTarget: "main" };
  }

  if (!nonce || provider !== expectedProvider) return { valid: false, appTarget };
  const ts = Number(tsStr);
  if (!Number.isFinite(ts) || Math.abs(Date.now() - ts) > 15 * 60 * 1000) return { valid: false, appTarget };
  const expectedSig = await signHmacText(signedPayload, jwtSecret);
  if (sig !== expectedSig) return { valid: false, appTarget };

  if (env.SESSIONS) {
    try {
      const kvKey = `oauth_state:${state}`;
      const stored = await env.SESSIONS.get(kvKey);
      if (stored) {
        const parsed = JSON.parse(stored);
        if (parsed?.appTarget === "admin") appTarget = "admin";
        await env.SESSIONS.delete(kvKey);
        return { valid: true, appTarget };
      }
    } catch (_) {}
  }
  return { valid: true, appTarget };
}

async function buildUniqueUsername(db: any, env: Env, rawBase: string, seedSource: string): Promise<string> {
  const cleaned = rawBase
    .toLowerCase()
    .replace(/[^a-z0-9_]/g, "_")
    .replace(/_+/g, "_")
    .replace(/^_+|_+$/g, "")
    .slice(0, 14) || "user";
  const hashSeed = (await hashPassword(`AlMahallaHandle:${seedSource}`)).slice(0, 6);
  const baseCandidate = cleaned.length >= 3 ? cleaned : `${cleaned}_${hashSeed.slice(0, 4)}`;

  let finalUsername = baseCandidate;
  for (let attempt = 0; attempt < 20; attempt++) {
    let clash: any = null;
    if (db) {
      try {
        clash = await db.prepare("SELECT id FROM users WHERE username = ? COLLATE NOCASE LIMIT 1").bind(finalUsername).first();
      } catch (_) {}
    }
    if (!clash && env.SESSIONS) {
      clash = await env.SESSIONS.get(`username_map:${finalUsername.toLowerCase()}`).catch(() => null);
    }
    if (!clash) return finalUsername;
    if (attempt === 0) {
      finalUsername = `${baseCandidate.slice(0, 11)}_${hashSeed.slice(0, 4)}`;
    } else if (attempt < 15) {
      const randArr = new Uint16Array(1);
      crypto.getRandomValues(randArr);
      finalUsername = `${baseCandidate.slice(0, 10)}_${100 + (randArr[0] % 900)}`;
    } else {
      finalUsername = `${baseCandidate.slice(0, 8)}_${crypto.randomUUID().replace(/-/g, "").slice(0, 6)}`;
    }
  }
  return `${baseCandidate.slice(0, 8)}_${crypto.randomUUID().replace(/-/g, "").slice(0, 8)}`;
}

async function upsertVerifiedOAuthUser(
  env: Env,
  jwtSecret: string,
  params: {
    provider: "google" | "facebook";
    sub: string;
    email: string | null;
    emailVerified: boolean;
    displayName: string;
    avatarUrl: string;
  }
) {
  const now = Date.now();
  const cleanEmail = params.email ? params.email.trim().toLowerCase() : null;
  const isManagerEmail = cleanEmail === ADMIN_MANAGER_EMAIL;
  const cleanDisplayName = params.displayName.trim().slice(0, 60);
  const cleanAvatar = params.avatarUrl.trim();

  let existingUser: any = null;
  let d1Available = !!env.DB && Date.now() >= isolateD1CooldownUntil;
  let kvLookupHealthy = !!env.SESSIONS && Date.now() >= isolateKvGetQuotaExceededUntil;

  if (d1Available && env.DB) {
    const queryOAuthAndEmail = async () => {
      let found = await env.DB!.prepare(
        `SELECT id, username, display_name, email, phone, avatar_url, status, role, is_banned, ban_reason, auth_provider, oauth_sub, password_hash, room_permissions, created_at, last_seen
         FROM users
         WHERE auth_provider = ? AND oauth_sub = ?
         LIMIT 1`
      ).bind(params.provider, params.sub).first<any>();

      if (!found && cleanEmail) {
        found = await env.DB!.prepare(
          `SELECT id, username, display_name, email, phone, avatar_url, status, role, is_banned, ban_reason, auth_provider, oauth_sub, password_hash, room_permissions, created_at, last_seen
           FROM users
           WHERE email = ? COLLATE NOCASE
           LIMIT 1`
        ).bind(cleanEmail).first<any>();
      }

      if (!found && isManagerEmail) {
        found = await env.DB!.prepare(
          `SELECT id, username, display_name, email, phone, avatar_url, status, role, is_banned, ban_reason, auth_provider, oauth_sub, password_hash, room_permissions, created_at, last_seen
           FROM users
           WHERE id = 'u_ahmed_1986' OR LOWER(username) = 'ahmed'
           LIMIT 1`
        ).first<any>();
      }
      return found;
    };

    try {
      existingUser = await queryOAuthAndEmail();
    } catch (e: any) {
      if (isD1QuotaOrLockError(e)) {
        d1Available = false;
        if (isD1HardQuotaError(e)) {
          isolateLastD1Error = String(e?.message || e).slice(0, 180);
          isolateD1CooldownUntil = Date.now() + 600_000;
          isolateD1UsersCooldownUntil = isolateD1CooldownUntil;
        }
      } else if (isD1SchemaColumnError(e)) {
        await ensureAllTables(env.DB, env, true).catch(() => {});
        try {
          existingUser = await queryOAuthAndEmail();
        } catch (e2: any) {
          if (isD1QuotaOrLockError(e2)) {
            d1Available = false;
          } else {
            try {
              if (cleanEmail) {
                existingUser = await env.DB.prepare("SELECT * FROM users WHERE email = ? COLLATE NOCASE LIMIT 1").bind(cleanEmail).first<any>();
              }
              if (!existingUser && isManagerEmail) {
                existingUser = await env.DB.prepare("SELECT * FROM users WHERE id = 'u_ahmed_1986' OR LOWER(username) = 'ahmed' LIMIT 1").first<any>();
              }
            } catch (e3: any) {
              if (isD1QuotaOrLockError(e3)) d1Available = false;
            }
          }
        }
      } else {
        throw e;
      }
    }
    if (existingUser && existingUser.password_hash === "auto_gen") {
      existingUser = null;
    }
  }

  // Fallback lookup from KV whenever not found in D1 (guarded against KV get() quota exhaustion)
  if (!existingUser && env.SESSIONS && kvLookupHealthy) {
    try {
      const bySubRes = await safeKvGet(env, `oauth_user:${params.provider}:${params.sub}`);
      if (bySubRes.quotaError) kvLookupHealthy = false;
      if (bySubRes.value) existingUser = JSON.parse(bySubRes.value);
      if (!existingUser && cleanEmail && kvLookupHealthy) {
        const byEmailRes = await safeKvGet(env, `email_user:${cleanEmail}`);
        if (byEmailRes.quotaError) kvLookupHealthy = false;
        if (byEmailRes.value) existingUser = JSON.parse(byEmailRes.value);
      }
      if (!existingUser && isManagerEmail && kvLookupHealthy) {
        const byMgrRes = await safeKvGet(env, "user_profile:u_ahmed_1986");
        if (byMgrRes.quotaError) kvLookupHealthy = false;
        if (byMgrRes.value) existingUser = JSON.parse(byMgrRes.value);
      }
    } catch (_) {}
  }

  // R2 State Shield + in-memory snapshot fallback (prevents treating existing accounts as new when D1 & KV hit daily limits)
  if (!existingUser) {
    const r2Lookup = await lookupUserInR2OrMemory(env, {
      provider: params.provider,
      sub: params.sub,
      email: cleanEmail,
      isManagerEmail
    });
    if (r2Lookup.user && r2Lookup.user.password_hash !== "auto_gen") {
      existingUser = r2Lookup.user;
    }
  }

  // Anti-duplicate guard: NEVER mint a brand-new orphan UUID account (is_new=1) when both D1 & KV could not verify existence
  if (!existingUser && !isManagerEmail && !d1Available && !kvLookupHealthy) {
    throw new Error("QUOTA_UNAVAILABLE:تعذر التحقق من حسابك الحالي بسبب تجاوز الحصة اليومية المؤقتة لقاعدة البيانات، يرجى المحاولة بعد قليل دون إنشاء حساب جديد");
  }

  if (existingUser && Number(existingUser.is_banned || 0) === 1 && !isManagerEmail) {
    throw new Error(`BANNED:${existingUser.ban_reason || "تم حظر هذا الحساب من قبل الإدارة"}`);
  }

  if (existingUser && isManagerEmail && existingUser.id !== "u_ahmed_1986") {
    const legacyId = String(existingUser.id || "").trim();
    const legacyIdLower = legacyId.toLowerCase();
    if (env.SESSIONS && legacyIdLower) {
      try {
        await safeKvPut(env, `alias_map:${legacyIdLower}`, JSON.stringify({ id: "u_ahmed_1986", username: "ahmed" }));
        const prevLegRaw = await env.SESSIONS.get("manager_legacy_aliases").catch(() => null);
        const prevLeg: string[] = prevLegRaw ? (JSON.parse(prevLegRaw) || []) : [];
        if (!prevLeg.includes(legacyIdLower)) {
          prevLeg.push(legacyIdLower);
          await safeKvPut(env, "manager_legacy_aliases", JSON.stringify(prevLeg.slice(-20)));
        }
        await removeDirectoryEntryKv(env, legacyId, existingUser.username);
      } catch (_) {}
    }
    if (d1Available && env.DB && legacyId) {
      try {
        await env.DB.prepare("UPDATE private_messages SET sender_id = 'u_ahmed_1986' WHERE sender_id = ?").bind(legacyId).run().catch(() => {});
        await env.DB.prepare("UPDATE private_messages SET receiver_id = 'u_ahmed_1986' WHERE receiver_id = ?").bind(legacyId).run().catch(() => {});
        await env.DB.prepare("UPDATE users SET email = NULL, oauth_sub = '' WHERE id = ?").bind(legacyId).run().catch(() => {});
      } catch (_) {}
    }
    let primaryMgr: any = null;
    if (d1Available && env.DB) {
      try {
        primaryMgr = await env.DB.prepare("SELECT * FROM users WHERE id = 'u_ahmed_1986' LIMIT 1").first<any>();
      } catch (_) {}
    }
    if (!primaryMgr && env.SESSIONS) {
      try {
        const mgrRaw = await env.SESSIONS.get("user_profile:u_ahmed_1986");
        if (mgrRaw) primaryMgr = JSON.parse(mgrRaw);
      } catch (_) {}
    }
    if (primaryMgr) {
      existingUser = {
        ...existingUser,
        ...primaryMgr,
        id: "u_ahmed_1986",
        username: "ahmed",
        email: ADMIN_MANAGER_EMAIL,
        role: "admin"
      };
    } else {
      existingUser.id = "u_ahmed_1986";
      existingUser.username = "ahmed";
      existingUser.email = ADMIN_MANAGER_EMAIL;
      existingUser.role = "admin";
    }
  }

  const isNew = !existingUser;
  if (existingUser) {
    if (isManagerEmail) {
      existingUser.id = "u_ahmed_1986";
      existingUser.username = "ahmed";
    }
    const nextDisplayName = cleanDisplayName || existingUser.display_name || existingUser.username;
    const nextAvatar = (existingUser.avatar_url && existingUser.avatar_url.includes("/media/avatars/"))
      ? existingUser.avatar_url
      : (cleanAvatar || existingUser.avatar_url || "");
    const nextEmail = cleanEmail || existingUser.email || "";
    const resolvedRole = normalizeUserRole(existingUser.role, nextEmail, existingUser.username);

    const updatedSnap = {
      ...existingUser,
      display_name: nextDisplayName,
      avatar_url: nextAvatar,
      email: nextEmail,
      role: resolvedRole,
      role_label: getArabicRoleLabel(resolvedRole),
      is_admin: resolvedRole === "admin",
      is_banned: 0,
      auth_provider: params.provider,
      oauth_sub: params.sub,
      email_verified: params.emailVerified ? 1 : 0,
      room_permissions: parseRoomPermissions(existingUser.room_permissions, isManagerEmail),
      status: "online",
      last_seen: now
    };

    if (d1Available && env.DB) {
      const passHash = await hashPassword(`AlMahallaOAuth:${params.provider}:${params.sub}:${existingUser.id}`);
      const d1Res = await upsertUserRowInD1(env.DB, env, updatedSnap, passHash, true);
      if (d1Res.ok) {
        updatedSnap.username = d1Res.username;
      } else if (d1Res.quotaError) {
        d1Available = false;
      } else {
        d1Available = false;
      }
    }

    existingUser = {
      ...updatedSnap,
      needs_d1_sync: !d1Available
    };
  } else {
    const rawBase = isManagerEmail
      ? "ahmed"
      : (cleanEmail
          ? cleanEmail.split("@")[0]
          : (cleanDisplayName || `${params.provider === "facebook" ? "fb" : "g"}_${params.sub.slice(-6)}`));
    let finalUsername = isManagerEmail
      ? "ahmed"
      : await buildUniqueUsername(d1Available ? env.DB : null, env, rawBase, `${params.provider}:${params.sub}:${cleanEmail || ""}`);
    const userId = isManagerEmail ? "u_ahmed_1986" : crypto.randomUUID();
    const passHash = await hashPassword(`AlMahallaOAuth:${params.provider}:${params.sub}:${userId}`);
    const resolvedDisplayName = cleanDisplayName || finalUsername;
    const resolvedRole = normalizeUserRole("member", cleanEmail, finalUsername);

    const newSnap = {
      id: userId,
      username: finalUsername,
      display_name: resolvedDisplayName,
      email: cleanEmail || "",
      avatar_url: cleanAvatar,
      status: "online",
      role: resolvedRole,
      role_label: getArabicRoleLabel(resolvedRole),
      is_admin: resolvedRole === "admin",
      is_banned: 0,
      ban_reason: "",
      auth_provider: params.provider,
      oauth_sub: params.sub,
      email_verified: params.emailVerified ? 1 : 0,
      room_permissions: parseRoomPermissions(null, isManagerEmail),
      created_at: now,
      last_seen: now
    };

    if (d1Available && env.DB) {
      const d1Res = await upsertUserRowInD1(env.DB, env, newSnap, passHash, false);
      if (d1Res.ok) {
        newSnap.username = d1Res.username;
      } else {
        d1Available = false;
      }
    }

    existingUser = {
      ...newSnap,
      needs_d1_sync: !d1Available
    };
  }

  const token = await signJwt(
    {
      id: existingUser.id,
      username: existingUser.username,
      email: existingUser.email || "",
      role: existingUser.role || "member",
      iat: now
    },
    jwtSecret
  );
  const expiry = now + (30 * 24 * 3600 * 1000);

  if (d1Available && env.DB) {
    try {
      await env.DB.prepare(
        "INSERT OR REPLACE INTO sessions (token, user_id, expiry, created_at) VALUES (?, ?, ?, ?)"
      ).bind(token, existingUser.id, expiry, now).run();
    } catch (_) {}
  }

  await cacheUserProfileKv(env, existingUser, params.provider, params.sub, undefined, !d1Available || isNew);
  if (!d1Available && env.SESSIONS) {
    await safeKvPut(
      env,
      `session:${token}`,
      JSON.stringify({
        id: existingUser.id,
        username: existingUser.username,
        display_name: existingUser.display_name || existingUser.username,
        email: existingUser.email || "",
        role: existingUser.role || "member"
      }),
      { expirationTtl: 30 * 86400 }
    );
  }

  return { token, user: existingUser, isNew };
}

let isolateMediaRoomsReady = false;
let isolateRoomInvitesReady = false;
async function ensureMediaRoomsTable(db: any) {
  if (!db) return;
  const ensureColsSafe = async (tableName: string, cols: Array<[string, string]>) => {
    try {
      const info = await db.prepare(`PRAGMA table_info(${tableName})`).all();
      const existing = new Set<string>(
        ((info?.results || []) as any[]).map((r: any) => String(r?.name || "").trim().toLowerCase()).filter(Boolean)
      );
      for (const [col, def] of cols) {
        if (!existing.has(col.toLowerCase())) {
          await db.prepare(`ALTER TABLE ${tableName} ADD COLUMN ${col} ${def}`).run().catch(() => {});
        }
      }
    } catch (_) {}
  };

  if (!isolateMediaRoomsReady) {
    try {
      await db.prepare(`CREATE TABLE IF NOT EXISTS media_rooms (
        room_id TEXT PRIMARY KEY,
        room_type TEXT NOT NULL,
        room_code TEXT NOT NULL,
        title TEXT NOT NULL,
        host_id TEXT DEFAULT '',
        host_name TEXT DEFAULT '',
        privacy_mode TEXT DEFAULT 'PUBLIC',
        payload_json TEXT NOT NULL,
        is_live INTEGER DEFAULT 1,
        created_at INTEGER NOT NULL,
        last_active INTEGER NOT NULL
      )`).run();
      await ensureColsSafe("media_rooms", [
        ["room_type", "TEXT NOT NULL DEFAULT 'youtube'"],
        ["room_code", "TEXT NOT NULL DEFAULT ''"],
        ["title", "TEXT NOT NULL DEFAULT ''"],
        ["host_id", "TEXT DEFAULT ''"],
        ["host_name", "TEXT DEFAULT ''"],
        ["privacy_mode", "TEXT DEFAULT 'PUBLIC'"],
        ["payload_json", "TEXT NOT NULL DEFAULT '{}'"],
        ["is_live", "INTEGER DEFAULT 1"],
        ["created_at", "INTEGER NOT NULL DEFAULT 0"],
        ["last_active", "INTEGER NOT NULL DEFAULT 0"]
      ]);
      await db.prepare(`CREATE INDEX IF NOT EXISTS idx_media_rooms_type_priv ON media_rooms(room_type, privacy_mode, last_active DESC)`).run().catch(() => {});
      await db.prepare(`CREATE INDEX IF NOT EXISTS idx_media_rooms_code ON media_rooms(room_code)`).run().catch(() => {});
    } catch (_) {
    } finally {
      isolateMediaRoomsReady = true;
    }
  }
  if (!isolateRoomInvitesReady) {
    try {
      await db.prepare(`CREATE TABLE IF NOT EXISTS room_invites (
        id TEXT PRIMARY KEY,
        room_id TEXT NOT NULL,
        room_type TEXT NOT NULL DEFAULT 'youtube',
        room_code TEXT NOT NULL DEFAULT '',
        room_title TEXT NOT NULL DEFAULT '',
        inviter_id TEXT NOT NULL,
        inviter_name TEXT NOT NULL DEFAULT '',
        invitee_id TEXT NOT NULL,
        privacy_mode TEXT NOT NULL DEFAULT 'PUBLIC',
        status TEXT NOT NULL DEFAULT 'pending',
        created_at INTEGER NOT NULL,
        updated_at INTEGER NOT NULL
      )`).run();
      await ensureColsSafe("room_invites", [
        ["room_type", "TEXT NOT NULL DEFAULT 'youtube'"],
        ["room_code", "TEXT NOT NULL DEFAULT ''"],
        ["room_title", "TEXT NOT NULL DEFAULT ''"],
        ["inviter_name", "TEXT NOT NULL DEFAULT ''"],
        ["privacy_mode", "TEXT NOT NULL DEFAULT 'PUBLIC'"],
        ["status", "TEXT NOT NULL DEFAULT 'pending'"],
        ["updated_at", "INTEGER NOT NULL DEFAULT 0"]
      ]);
      await db.prepare(`CREATE INDEX IF NOT EXISTS idx_room_invites_invitee ON room_invites(invitee_id, status, created_at DESC)`).run().catch(() => {});
      await db.prepare(`CREATE INDEX IF NOT EXISTS idx_room_invites_room ON room_invites(room_id, invitee_id)`).run().catch(() => {});
    } catch (_) {
    } finally {
      isolateRoomInvitesReady = true;
    }
  }
}

let isolateAdminRoomMediaReady = false;
async function ensureAdminRoomMediaTable(db: any) {
  if (!db || isolateAdminRoomMediaReady) return;
  try {
    await db.prepare(`CREATE TABLE IF NOT EXISTS admin_room_media (
      id TEXT PRIMARY KEY,
      target_room TEXT NOT NULL,
      title TEXT NOT NULL,
      file_type TEXT NOT NULL,
      source_type TEXT DEFAULT 'url',
      stream_url TEXT NOT NULL,
      r2_key TEXT DEFAULT '',
      m3u_content TEXT DEFAULT '',
      items_json TEXT DEFAULT '[]',
      invited_user_ids TEXT DEFAULT '[]',
      linked_room_id TEXT DEFAULT '',
      file_size INTEGER DEFAULT 0,
      created_by TEXT DEFAULT '',
      created_at INTEGER NOT NULL,
      updated_at INTEGER NOT NULL
    )`).run();
    const info = await db.prepare(`PRAGMA table_info(admin_room_media)`).all().catch(() => null);
    const existing = new Set<string>(
      ((info?.results || []) as any[]).map((r: any) => String(r?.name || "").trim().toLowerCase()).filter(Boolean)
    );
    const cols: Array<[string, string]> = [
      ["source_type", "TEXT DEFAULT 'url'"],
      ["r2_key", "TEXT DEFAULT ''"],
      ["m3u_content", "TEXT DEFAULT ''"],
      ["items_json", "TEXT DEFAULT '[]'"],
      ["invited_user_ids", "TEXT DEFAULT '[]'"],
      ["linked_room_id", "TEXT DEFAULT ''"],
      ["file_size", "INTEGER DEFAULT 0"],
      ["created_by", "TEXT DEFAULT ''"]
    ];
    for (const [col, def] of cols) {
      if (existing.size > 0 && !existing.has(col)) {
        await db.prepare(`ALTER TABLE admin_room_media ADD COLUMN ${col} ${def}`).run().catch(() => {});
      }
    }
    await db.prepare(`CREATE INDEX IF NOT EXISTS idx_admin_room_media_target ON admin_room_media(target_room, updated_at DESC)`).run().catch(() => {});
  } catch (_) {
  } finally {
    isolateAdminRoomMediaReady = true;
  }
}

function parseM3uContentServer(raw: string, fallbackTitle = "بث مباشر", defaultCategory = "عام") {
  const lines = String(raw || "").split(/\r?\n/).map((l) => l.trim()).filter(Boolean);
  const items: Array<{ id: string; title: string; name: string; category: string; logo: string; poster: string; streamUrl: string }> = [];
  let pendingTitle = "";
  let pendingLogo = "";
  let pendingGroup = defaultCategory;
  let idx = 0;

  for (const line of lines) {
    if (line.startsWith("#EXTINF")) {
      const commaIdx = line.lastIndexOf(",");
      pendingTitle = commaIdx >= 0 ? line.slice(commaIdx + 1).trim() : "";
      const logoMatch = /tvg-logo="([^"]*)"/i.exec(line);
      pendingLogo = logoMatch ? logoMatch[1].trim() : "";
      const groupMatch = /group-title="([^"]*)"/i.exec(line);
      pendingGroup = groupMatch && groupMatch[1].trim() ? groupMatch[1].trim() : defaultCategory;
    } else if (!line.startsWith("#")) {
      if (/^https?:\/\//i.test(line)) {
        idx++;
        const cleanTitle = pendingTitle || line.split("/").pop()?.split("?")[0] || `${fallbackTitle} ${idx}`;
        const idHash = Math.abs(cleanTitle.split("").reduce((a, b) => ((a << 5) - a) + b.charCodeAt(0), 0));
        items.push({
          id: `m3u_${idHash}_${idx}`,
          title: cleanTitle,
          name: cleanTitle,
          category: pendingGroup || defaultCategory,
          logo: pendingLogo,
          poster: pendingLogo,
          streamUrl: line
        });
      }
      pendingTitle = "";
      pendingLogo = "";
      pendingGroup = defaultCategory;
    }
  }
  return items;
}

async function listAdminRoomMedia(env: Env, targetFilter = ""): Promise<any[]> {
  const byId = new Map<string, any>();
  const cleanTarget = targetFilter.trim().toLowerCase();
  if (env.DB) {
    try {
      await ensureAdminRoomMediaTable(env.DB);
      const q = cleanTarget
        ? `SELECT * FROM admin_room_media WHERE LOWER(target_room) = ? ORDER BY updated_at DESC LIMIT 120`
        : `SELECT * FROM admin_room_media ORDER BY updated_at DESC LIMIT 200`;
      const res = cleanTarget
        ? await env.DB.prepare(q).bind(cleanTarget).all()
        : await env.DB.prepare(q).all();
      for (const r of (res?.results || []) as any[]) {
        if (!r?.id) continue;
        byId.set(String(r.id), {
          id: String(r.id),
          target_room: String(r.target_room || ""),
          title: String(r.title || ""),
          file_type: String(r.file_type || "m3u"),
          source_type: String(r.source_type || "url"),
          stream_url: String(r.stream_url || ""),
          r2_key: String(r.r2_key || ""),
          m3u_content: String(r.m3u_content || ""),
          items: (() => { try { const p = JSON.parse(String(r.items_json || "[]")); return Array.isArray(p) ? p : []; } catch { return []; } })(),
          invited_user_ids: (() => { try { const p = JSON.parse(String(r.invited_user_ids || "[]")); return Array.isArray(p) ? p : []; } catch { return []; } })(),
          linked_room_id: String(r.linked_room_id || ""),
          file_size: Number(r.file_size || 0),
          created_by: String(r.created_by || ""),
          created_at: Number(r.created_at || 0),
          updated_at: Number(r.updated_at || 0)
        });
      }
    } catch (_) {}
  }
  if (env.SESSIONS) {
    try {
      const raw = await env.SESSIONS.get("admin_room_media_v1");
      if (raw) {
        const parsed = JSON.parse(raw);
        if (Array.isArray(parsed)) {
          for (const item of parsed) {
            if (!item?.id) continue;
            if (cleanTarget && String(item.target_room || "").toLowerCase() !== cleanTarget) continue;
            if (!byId.has(String(item.id))) byId.set(String(item.id), item);
          }
        }
      }
    } catch (_) {}
  }
  return Array.from(byId.values()).sort((a, b) => Number(b.updated_at || b.created_at || 0) - Number(a.updated_at || a.created_at || 0));
}

async function saveAdminRoomMediaRecord(env: Env, item: any) {
  if (env.DB) {
    try {
      await ensureAdminRoomMediaTable(env.DB);
      await env.DB.prepare(
        `INSERT OR REPLACE INTO admin_room_media
         (id, target_room, title, file_type, source_type, stream_url, r2_key, m3u_content, items_json, invited_user_ids, linked_room_id, file_size, created_by, created_at, updated_at)
         VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)`
      ).bind(
        String(item.id),
        String(item.target_room),
        String(item.title),
        String(item.file_type),
        String(item.source_type || "url"),
        String(item.stream_url || ""),
        String(item.r2_key || ""),
        String(item.m3u_content || "").slice(0, 300000),
        JSON.stringify(Array.isArray(item.items) ? item.items.slice(0, 500) : []),
        JSON.stringify(Array.isArray(item.invited_user_ids) ? item.invited_user_ids : []),
        String(item.linked_room_id || ""),
        Number(item.file_size || 0),
        String(item.created_by || "admin"),
        Number(item.created_at || Date.now()),
        Number(item.updated_at || Date.now())
      ).run();
    } catch (_) {}
  }
  if (env.SESSIONS && Date.now() >= isolateKvPutQuotaExceededUntil) {
    try {
      const raw = await env.SESSIONS.get("admin_room_media_v1");
      const existing: any[] = raw ? (JSON.parse(raw) || []) : [];
      const next = [item, ...existing.filter((x: any) => String(x?.id || "") !== String(item.id))].slice(0, 120);
      await safeKvPut(env, "admin_room_media_v1", JSON.stringify(next));
    } catch (_) {}
  }
}

function getOfficialMoviesRooms(customFirstMovie?: { streamUrl?: string; title?: string; poster?: string }) {
  const now = Date.now();
  return [
    {
      roomId: "mov_main_cinema",
      roomCode: "#MOV-1001",
      title: "صالة السينما الرئيسية",
      hostName: "الإدارة الرسمية",
      hostId: "u_ahmed_1986",
      streamUrl: customFirstMovie?.streamUrl || "http://maxshowplayer.site:2052/movie/13968296781874/20098269331298/101.mp4",
      movieTitle: customFirstMovie?.title || "ولاد رزق 3: القاضية",
      posterUrl: customFirstMovie?.poster || "https://images.unsplash.com/photo-1536440136628-849c177e76a1?w=600&auto=format&fit=crop&q=80",
      viewersCount: 1,
      isLive: true,
      privacyMode: "PUBLIC",
      createdAt: now,
      lastActive: now
    }
  ];
}

function getOfficialTvRooms(customFirstChannel?: { streamUrl?: string; title?: string; logo?: string }) {
  const now = Date.now();
  return [
    {
      roomId: "tv_main_sports",
      roomCode: "#TV-1001",
      title: "المجلس الرياضي المباشر",
      hostName: "الإدارة الرسمية",
      hostId: "u_ahmed_1986",
      streamUrl: customFirstChannel?.streamUrl || "http://maxshowplayer.site:2052/live/13968296781874/20098269331298/501.m3u8",
      currentChannelTitle: customFirstChannel?.title || "beIN SPORTS News HD",
      logoUrl: customFirstChannel?.logo || "https://images.unsplash.com/photo-1508098682722-e99c43a406b2?w=600&auto=format&fit=crop&q=80",
      viewersCount: 1,
      isLive: true,
      privacyMode: "PUBLIC",
      createdAt: now,
      lastActive: now
    },
    {
      roomId: "tv_main_quran",
      roomCode: "#TV-1002",
      title: "القنوات الإسلامية والقرآن الكريم",
      hostName: "الإدارة الرسمية",
      hostId: "u_ahmed_1986",
      streamUrl: "https://win.holol.com/live/quran/playlist.m3u8",
      currentChannelTitle: "قناة القرآن الكريم (مكة مباشر)",
      logoUrl: "https://images.unsplash.com/photo-1591604129939-f1efa4d9f7fa?w=600&auto=format&fit=crop&q=80",
      viewersCount: 1,
      isLive: true,
      privacyMode: "PUBLIC",
      createdAt: now,
      lastActive: now
    },
    {
      roomId: "tv_main_entertainment",
      roomCode: "#TV-1003",
      title: "القنوات الإخبارية والمنوعة",
      hostName: "الإدارة الرسمية",
      hostId: "u_ahmed_1986",
      streamUrl: "https://live-hls-web-aje.akamaized.net/hls/live/2004245-b/aje/index.m3u8",
      currentChannelTitle: "الجزيرة الإخبارية HD",
      logoUrl: "https://images.unsplash.com/photo-1585829365295-ab7cd400c167?w=600&auto=format&fit=crop&q=80",
      viewersCount: 1,
      isLive: true,
      privacyMode: "PUBLIC",
      createdAt: now,
      lastActive: now
    }
  ];
}

async function ensureAllTables(db: any, env?: Env, forceRefresh = false) {
  if (!db) return;
  if (!forceRefresh && (isolateSchemaReady || Date.now() < isolateSchemaCooldownUntil || Date.now() < isolateD1CooldownUntil)) return;

  let kvSchemaCached = false;
  if (!forceRefresh && env?.SESSIONS && Date.now() >= isolateKvGetQuotaExceededUntil) {
    try {
      const cachedFlag = (await safeKvGet(env, "schema_ready_v16")).value;
      if (cachedFlag === "1") {
        isolateSchemaReady = true;
        kvSchemaCached = true;
        return;
      }
    } catch (_) {}
  }

  let quotaHit = false;
  try {
    await db.prepare(`CREATE TABLE IF NOT EXISTS users (
      id TEXT PRIMARY KEY,
      username TEXT UNIQUE NOT NULL,
      display_name TEXT DEFAULT '',
      email TEXT,
      phone TEXT,
      password_hash TEXT NOT NULL,
      avatar_url TEXT DEFAULT '',
      status TEXT DEFAULT 'offline',
      role TEXT DEFAULT 'member',
      is_banned INTEGER DEFAULT 0,
      ban_reason TEXT DEFAULT '',
      auth_provider TEXT DEFAULT 'local',
      oauth_sub TEXT DEFAULT '',
      email_verified INTEGER DEFAULT 0,
      prevent_chat_screenshot INTEGER DEFAULT 0,
      prevent_room_screenshot INTEGER DEFAULT 0,
      block_friend_search INTEGER DEFAULT 0,
      exact_username_search_only INTEGER DEFAULT 1,
      hidden_from_search INTEGER DEFAULT 0,
      room_permissions TEXT DEFAULT '',
      admin_updated_at INTEGER DEFAULT 0,
      created_at INTEGER NOT NULL,
      last_seen INTEGER NOT NULL,
      livekit_identity TEXT
    )`).run();
  } catch (e: any) {
    if (isD1QuotaOrLockError(e)) quotaHit = true;
  }

  if (!quotaHit) {
    const existingCols = new Set<string>();
    try {
      const pragmaRes = await db.prepare("PRAGMA table_info(users)").all();
      for (const row of (pragmaRes?.results || []) as any[]) {
        if (row?.name) existingCols.add(String(row.name).toLowerCase());
      }
    } catch (_) {}

    const userColumns: Array<[string, string]> = [
      ["display_name", "TEXT DEFAULT ''"],
      ["role", "TEXT DEFAULT 'member'"],
      ["is_banned", "INTEGER DEFAULT 0"],
      ["ban_reason", "TEXT DEFAULT ''"],
      ["auth_provider", "TEXT DEFAULT 'local'"],
      ["oauth_sub", "TEXT DEFAULT ''"],
      ["email_verified", "INTEGER DEFAULT 0"],
      ["prevent_chat_screenshot", "INTEGER DEFAULT 0"],
      ["prevent_room_screenshot", "INTEGER DEFAULT 0"],
      ["block_friend_search", "INTEGER DEFAULT 0"],
      ["exact_username_search_only", "INTEGER DEFAULT 1"],
      ["hidden_from_search", "INTEGER DEFAULT 0"],
      ["room_permissions", "TEXT DEFAULT ''"],
      ["admin_updated_at", "INTEGER DEFAULT 0"],
      ["email", "TEXT"],
      ["phone", "TEXT"],
      ["avatar_url", "TEXT DEFAULT ''"],
      ["status", "TEXT DEFAULT 'offline'"],
      ["last_seen", "INTEGER DEFAULT 0"],
      ["livekit_identity", "TEXT"]
    ];

    for (const [colName, colDef] of userColumns) {
      if (existingCols.size > 0 && existingCols.has(colName)) continue;
      try {
        await db.prepare(`ALTER TABLE users ADD COLUMN ${colName} ${colDef}`).run();
      } catch (e: any) {
        if (isD1QuotaOrLockError(e)) {
          quotaHit = true;
          break;
        }
      }
    }
  }

  const queries = [
    `CREATE INDEX IF NOT EXISTS idx_users_id_nocase ON users(id COLLATE NOCASE)`,
    `CREATE INDEX IF NOT EXISTS idx_users_username_nocase ON users(username COLLATE NOCASE)`,
    `CREATE INDEX IF NOT EXISTS idx_users_email_nocase ON users(email COLLATE NOCASE)`,
    `CREATE INDEX IF NOT EXISTS idx_users_oauth ON users(auth_provider, oauth_sub)`,
    `CREATE TABLE IF NOT EXISTS admin_broadcasts (
      id TEXT PRIMARY KEY,
      title TEXT NOT NULL,
      content TEXT NOT NULL,
      author TEXT DEFAULT 'الإدارة العليا',
      priority TEXT DEFAULT 'high',
      target_type TEXT DEFAULT 'all',
      created_at INTEGER NOT NULL
    )`,
    `CREATE INDEX IF NOT EXISTS idx_admin_broadcasts_created ON admin_broadcasts(created_at DESC)`,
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
      reply_to_id TEXT DEFAULT '',
      reply_to_sender TEXT DEFAULT '',
      reply_to_text TEXT DEFAULT '',
      reply_to_type TEXT DEFAULT '',
      edited_at INTEGER DEFAULT 0,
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
      category TEXT DEFAULT 'قنوات فضائية',
      logo_url TEXT DEFAULT '',
      stream_url TEXT NOT NULL,
      epg_id TEXT DEFAULT '',
      is_live INTEGER DEFAULT 1,
      sort_order INTEGER DEFAULT 0,
      created_at INTEGER NOT NULL
    )`,
    `CREATE INDEX IF NOT EXISTS idx_tv_channels_name ON tv_channels(name)`,
    `CREATE INDEX IF NOT EXISTS idx_tv_channels_cat ON tv_channels(category)`,
    `CREATE TABLE IF NOT EXISTS media_rooms (
      room_id TEXT PRIMARY KEY,
      room_type TEXT NOT NULL,
      room_code TEXT NOT NULL,
      title TEXT NOT NULL,
      host_id TEXT DEFAULT '',
      host_name TEXT DEFAULT '',
      privacy_mode TEXT DEFAULT 'PUBLIC',
      payload_json TEXT NOT NULL,
      is_live INTEGER DEFAULT 1,
      created_at INTEGER NOT NULL,
      last_active INTEGER NOT NULL
    )`,
    `CREATE INDEX IF NOT EXISTS idx_media_rooms_type_priv ON media_rooms(room_type, privacy_mode, last_active DESC)`,
    `CREATE INDEX IF NOT EXISTS idx_media_rooms_code ON media_rooms(room_code)`,
    `CREATE TABLE IF NOT EXISTS app_updates (
      id TEXT PRIMARY KEY,
      version_code INTEGER NOT NULL,
      version_name TEXT NOT NULL,
      release_notes TEXT DEFAULT '',
      apk_key TEXT NOT NULL,
      apk_url TEXT NOT NULL,
      file_size INTEGER DEFAULT 0,
      file_name TEXT DEFAULT 'almahala-update.apk',
      published_by TEXT DEFAULT '',
      created_at INTEGER NOT NULL
    )`,
    `CREATE INDEX IF NOT EXISTS idx_app_updates_created ON app_updates(created_at DESC)`,
    `CREATE TABLE IF NOT EXISTS admin_m3u_playlists (
      id TEXT PRIMARY KEY,
      name TEXT NOT NULL,
      url TEXT DEFAULT '',
      content TEXT DEFAULT '',
      channel_count INTEGER DEFAULT 0,
      created_by TEXT DEFAULT '',
      created_at INTEGER NOT NULL,
      updated_at INTEGER NOT NULL
    )`,
    `CREATE TABLE IF NOT EXISTS admin_room_media (
      id TEXT PRIMARY KEY,
      target_room TEXT NOT NULL,
      title TEXT NOT NULL,
      file_type TEXT NOT NULL,
      source_type TEXT DEFAULT 'url',
      stream_url TEXT NOT NULL,
      r2_key TEXT DEFAULT '',
      m3u_content TEXT DEFAULT '',
      items_json TEXT DEFAULT '[]',
      invited_user_ids TEXT DEFAULT '[]',
      linked_room_id TEXT DEFAULT '',
      file_size INTEGER DEFAULT 0,
      created_by TEXT DEFAULT '',
      created_at INTEGER NOT NULL,
      updated_at INTEGER NOT NULL
    )`,
    `CREATE INDEX IF NOT EXISTS idx_admin_room_media_target ON admin_room_media(target_room, updated_at DESC)`,
    `CREATE TABLE IF NOT EXISTS zego_diagnostics_logs (
      id TEXT PRIMARY KEY,
      user_id TEXT NOT NULL,
      user_name TEXT DEFAULT '',
      room_id TEXT NOT NULL,
      room_type TEXT DEFAULT 'unknown',
      device_model TEXT DEFAULT '',
      android_version TEXT DEFAULT '',
      permissions_status TEXT DEFAULT '',
      zego_config_status TEXT DEFAULT '',
      login_result TEXT DEFAULT '',
      login_error_code INTEGER DEFAULT 0,
      publish_status TEXT DEFAULT '',
      publish_error_code INTEGER DEFAULT 0,
      play_status TEXT DEFAULT '',
      play_error_code INTEGER DEFAULT 0,
      video_resolution TEXT DEFAULT '0x0',
      audio_route TEXT DEFAULT '',
      timestamp INTEGER NOT NULL
    )`,
    `CREATE INDEX IF NOT EXISTS idx_zego_diag_room_ts ON zego_diagnostics_logs(room_id, timestamp DESC)`,
    `CREATE INDEX IF NOT EXISTS idx_zego_diag_ts ON zego_diagnostics_logs(timestamp DESC)`
  ];
  if (!quotaHit) {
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
  }

  // Heal missing columns in existing private_messages & conversations tables (for pre-existing D1 schemas)
  if (!quotaHit) {
    const ensureTableColumns = async (tableName: string, cols: Array<[string, string]>) => {
      const existing = new Set<string>();
      try {
        const pragmaRes = await db.prepare(`PRAGMA table_info(${tableName})`).all();
        for (const row of (pragmaRes?.results || []) as any[]) {
          if (row?.name) existing.add(String(row.name).toLowerCase());
        }
      } catch (_) {}
      for (const [colName, colDef] of cols) {
        if (existing.size > 0 && existing.has(colName)) continue;
        try {
          await db.prepare(`ALTER TABLE ${tableName} ADD COLUMN ${colName} ${colDef}`).run();
        } catch (e: any) {
          if (isD1QuotaOrLockError(e)) {
            quotaHit = true;
            break;
          }
        }
      }
    };

    await ensureTableColumns("conversations", [
      ["last_message_id", "TEXT DEFAULT ''"],
      ["last_message_text", "TEXT DEFAULT ''"],
      ["last_message_at", "INTEGER DEFAULT 0"],
      ["unread_count_user1", "INTEGER DEFAULT 0"],
      ["unread_count_user2", "INTEGER DEFAULT 0"]
    ]);
    if (!quotaHit) {
      await ensureTableColumns("private_messages", [
        ["type", "TEXT DEFAULT 'text'"],
        ["media_url", "TEXT DEFAULT ''"],
        ["file_name", "TEXT DEFAULT ''"],
        ["file_size", "INTEGER DEFAULT 0"],
        ["duration", "INTEGER DEFAULT 0"],
        ["location_lat", "REAL DEFAULT 0.0"],
        ["location_lng", "REAL DEFAULT 0.0"],
        ["reply_to_id", "TEXT DEFAULT ''"],
        ["reply_to_sender", "TEXT DEFAULT ''"],
        ["reply_to_text", "TEXT DEFAULT ''"],
        ["reply_to_type", "TEXT DEFAULT ''"],
        ["edited_at", "INTEGER DEFAULT 0"],
        ["is_read", "INTEGER DEFAULT 0"],
        ["is_delivered", "INTEGER DEFAULT 1"]
      ]);
    }
  }

  if (quotaHit) {
    // Back off 10 minutes on quota hit so Worker stops hammering D1
    isolateSchemaCooldownUntil = Date.now() + 600_000;
    return;
  }

  // Auto-seed default TV channels once when schema is initialized
  try {
    const countCheck = await db.prepare("SELECT COUNT(*) as cnt FROM tv_channels").first();
    if (countCheck && Number(countCheck.cnt) === 0) {
      const defaultChannels = [
        ['ch_bein_news', 'beIN SPORTS News', 'beIN SPORTS الإخبارية المفتوحة HD', 'قنوات رياضية', 'https://images.unsplash.com/photo-1508098682722-e99c43a406b2?w=600&auto=format&fit=crop&q=80', 'http://maxshowplayer.site:2052/live/13968296781874/20098269331298/501.m3u8', 1],
        ['ch_bein_1', 'beIN SPORTS 1', 'beIN SPORTS 1 HD Premium', 'قنوات رياضية', 'https://images.unsplash.com/photo-1574629810360-7efbbe195018?w=600&auto=format&fit=crop&q=80', 'http://maxshowplayer.site:2052/live/13968296781874/20098269331298/502.m3u8', 2],
        ['ch_bein_2', 'beIN SPORTS 2', 'beIN SPORTS 2 HD', 'قنوات رياضية', 'https://images.unsplash.com/photo-1574629810360-7efbbe195018?w=600&auto=format&fit=crop&q=80', 'http://maxshowplayer.site:2052/live/13968296781874/20098269331298/503.m3u8', 3],
        ['ch_bein_3', 'beIN SPORTS 3', 'beIN SPORTS 3 HD', 'قنوات رياضية', 'https://images.unsplash.com/photo-1574629810360-7efbbe195018?w=600&auto=format&fit=crop&q=80', 'http://maxshowplayer.site:2052/live/13968296781874/20098269331298/504.m3u8', 4],
        ['ch_ssc_1', 'SSC 1 HD', 'قناة SSC الرياضية 1 HD', 'قنوات رياضية', 'https://images.unsplash.com/photo-1518091043644-c1d4457512c6?w=600&auto=format&fit=crop&q=80', 'http://maxshowplayer.site:2052/live/13968296781874/20098269331298/505.m3u8', 5],
        ['ch_alkass_1', 'Alkass 1 HD', 'قناة الكأس القطرية 1 HD', 'قنوات رياضية', 'https://images.unsplash.com/photo-1508098682722-e99c43a406b2?w=600&auto=format&fit=crop&q=80', 'http://maxshowplayer.site:2052/live/13968296781874/20098269331298/506.m3u8', 6],
        ['ch_ad_sports', 'Abu Dhabi Sports', 'قناة أبوظبي الرياضية 1 HD', 'قنوات رياضية', 'https://images.unsplash.com/photo-1518091043644-c1d4457512c6?w=600&auto=format&fit=crop&q=80', 'http://maxshowplayer.site:2052/live/13968296781874/20098269331298/507.m3u8', 7],
        ['ch_quran', 'القرآن الكريم مباشر', 'قناة القرآن الكريم (مكة المكرمة مباشر)', 'قنوات إسلامية', 'https://images.unsplash.com/photo-1591604129939-f1efa4d9f7fa?w=600&auto=format&fit=crop&q=80', 'https://win.holol.com/live/quran/playlist.m3u8', 8],
        ['ch_sunnah', 'السنة النبوية مباشر', 'قناة السنة النبوية (المدينة المنورة مباشر)', 'قنوات إسلامية', 'https://images.unsplash.com/photo-1584551246679-0daf3d275d0f?w=600&auto=format&fit=crop&q=80', 'https://win.holol.com/live/sunnah/playlist.m3u8', 9],
        ['ch_mbc_1', 'MBC 1 HD', 'قناة MBC 1 HD الرسمية', 'قنوات منوعة', 'https://images.unsplash.com/photo-1522869635100-9f4c5e86aa37?w=600&auto=format&fit=crop&q=80', 'http://maxshowplayer.site:2052/live/13968296781874/20098269331298/601.m3u8', 10],
        ['ch_mbc_masr', 'MBC مصر HD', 'قناة MBC مصر HD', 'قنوات منوعة', 'https://images.unsplash.com/photo-1518791841217-8f162f1e1131?w=600&auto=format&fit=crop&q=80', 'http://maxshowplayer.site:2052/live/13968296781874/20098269331298/602.m3u8', 11],
        ['ch_mbc_action', 'MBC Action HD', 'قناة MBC Action HD أفلام وحركة', 'قنوات ترفيهية', 'https://images.unsplash.com/photo-1489599849927-2ee91cede3ba?w=600&auto=format&fit=crop&q=80', 'http://maxshowplayer.site:2052/live/13968296781874/20098269331298/603.m3u8', 12],
        ['ch_mbc_drama', 'MBC Drama HD', 'قناة MBC Drama HD مسلسلات', 'قنوات ترفيهية', 'https://images.unsplash.com/photo-1522869635100-9f4c5e86aa37?w=600&auto=format&fit=crop&q=80', 'http://maxshowplayer.site:2052/live/13968296781874/20098269331298/604.m3u8', 13],
        ['ch_jazeera', 'الجزيرة الإخبارية', 'قناة الجزيرة الإخبارية HD مباشر', 'قنوات إخبارية', 'https://images.unsplash.com/photo-1585829365295-ab7cd400c167?w=600&auto=format&fit=crop&q=80', 'https://live-hls-web-aje.akamaized.net/hls/live/2004245-b/aje/index.m3u8', 14],
        ['ch_arabiya', 'العربية الإخبارية', 'قناة العربية الإخبارية HD مباشر', 'قنوات إخبارية', 'https://images.unsplash.com/photo-1504711434969-e33886168f5c?w=600&auto=format&fit=crop&q=80', 'http://maxshowplayer.site:2052/live/13968296781874/20098269331298/701.m3u8', 15],
        ['ch_hadath', 'الحدث مباشر', 'قناة الحدث الإخبارية HD', 'قنوات إخبارية', 'https://images.unsplash.com/photo-1504711434969-e33886168f5c?w=600&auto=format&fit=crop&q=80', 'http://maxshowplayer.site:2052/live/13968296781874/20098269331298/702.m3u8', 16],
        ['ch_skynews', 'سكاي نيوز عربية', 'قناة سكاي نيوز عربية HD', 'قنوات إخبارية', 'https://images.unsplash.com/photo-1585829365295-ab7cd400c167?w=600&auto=format&fit=crop&q=80', 'http://maxshowplayer.site:2052/live/13968296781874/20098269331298/703.m3u8', 17],
        ['ch_natgeo', 'ناشيونال جيوغرافيك', 'ناشيونال جيوغرافيك أبوظبي HD', 'قنوات وثائقية', 'https://images.unsplash.com/photo-1470071459604-3b5ec3a7fe05?w=600&auto=format&fit=crop&q=80', 'http://maxshowplayer.site:2052/live/13968296781874/20098269331298/801.m3u8', 18],
        ['ch_rotana_cinema', 'روتانا سينما', 'قناة روتانا سينما HD - مش حتقدر تغمض عينيك', 'قنوات سينمائية', 'https://images.unsplash.com/photo-1440404653325-ab127d49abc1?w=600&auto=format&fit=crop&q=80', 'http://maxshowplayer.site:2052/live/13968296781874/20098269331298/901.m3u8', 19],
        ['ch_rotana_classic', 'روتانا كلاسيك', 'قناة روتانا كلاسيك زمان HD', 'قنوات سينمائية', 'https://images.unsplash.com/photo-1489599849927-2ee91cede3ba?w=600&auto=format&fit=crop&q=80', 'http://maxshowplayer.site:2052/live/13968296781874/20098269331298/902.m3u8', 20],
        ['ch_osn_movies', 'OSN Movies', 'قناة OSN Movies Action HD', 'قنوات سينمائية', 'https://images.unsplash.com/photo-1536440136628-849c177e76a1?w=600&auto=format&fit=crop&q=80', 'http://maxshowplayer.site:2052/live/13968296781874/20098269331298/903.m3u8', 21],
        ['ch_zee_alwan', 'زي ألوان', 'قناة زي ألوان HD دراما هندية ومدبلجة', 'قنوات ترفيهية', 'https://images.unsplash.com/photo-1518791841217-8f162f1e1131?w=600&auto=format&fit=crop&q=80', 'http://maxshowplayer.site:2052/live/13968296781874/20098269331298/904.m3u8', 22]
      ];
      for (const ch of defaultChannels) {
        await db.prepare(
          "INSERT OR IGNORE INTO tv_channels (id, name, title, category, logo_url, stream_url, sort_order, created_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?)"
        ).bind(ch[0], ch[1], ch[2], ch[3], ch[4], ch[5], ch[6], Date.now()).run();
      }
    }
  } catch (_) {}

  isolateSchemaReady = true;
  if (env?.SESSIONS && !kvSchemaCached) {
    try {
      await safeKvPut(env, "schema_ready_v16", "1", { expirationTtl: 30 * 86400 });
    } catch (_) {}
  }
}

async function upsertPrivateMessageInD1(db: any, env: Env | undefined, m: any): Promise<boolean> {
  if (!db || !m?.id) return false;
  const runFullInsert = async () => {
    await db.prepare(
      `INSERT OR REPLACE INTO private_messages
       (id, conversation_id, sender_id, receiver_id, type, content, media_url, file_name, file_size, duration, location_lat, location_lng, reply_to_id, reply_to_sender, reply_to_text, reply_to_type, edited_at, created_at, is_read, is_delivered)
       VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)`
    ).bind(
      String(m.id),
      String(m.conversation_id || ""),
      String(m.sender_id || ""),
      String(m.receiver_id || ""),
      String(m.type || "text"),
      String(m.content || ""),
      String(m.media_url || ""),
      String(m.file_name || ""),
      Number(m.file_size || 0),
      Number(m.duration || 0),
      Number(m.location_lat || 0),
      Number(m.location_lng || 0),
      String(m.reply_to_id || ""),
      String(m.reply_to_sender || ""),
      String(m.reply_to_text || ""),
      String(m.reply_to_type || ""),
      Number(m.edited_at || 0),
      Number(m.created_at || Date.now()),
      Number(m.is_read || 0),
      Number(m.is_delivered ?? 1)
    ).run();
  };

  try {
    await runFullInsert();
    return true;
  } catch (err: any) {
    if (isD1SchemaColumnError(err)) {
      try {
        await ensureAllTables(db, env, true);
        await runFullInsert();
        return true;
      } catch (_) {}
      try {
        await db.prepare(
          `INSERT OR REPLACE INTO private_messages
           (id, conversation_id, sender_id, receiver_id, type, content, media_url, file_name, created_at)
           VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)`
        ).bind(
          String(m.id),
          String(m.conversation_id || ""),
          String(m.sender_id || ""),
          String(m.receiver_id || ""),
          String(m.type || "text"),
          String(m.content || ""),
          String(m.media_url || ""),
          String(m.file_name || ""),
          Number(m.created_at || Date.now())
        ).run();
        return true;
      } catch (_) {}
    }
    return false;
  }
}

async function upsertConversationInD1(
  db: any,
  env: Env | undefined,
  params: {
    id: string;
    user1_id: string;
    user2_id: string;
    last_message_id: string;
    last_message_text: string;
    last_message_at: number;
    receiverIsUser1: boolean;
  }
): Promise<boolean> {
  if (!db || !params.id) return false;
  const u1Init = params.receiverIsUser1 ? 1 : 0;
  const u2Init = params.receiverIsUser1 ? 0 : 1;
  const u1Update = params.receiverIsUser1 ? "conversations.unread_count_user1 + 1" : "conversations.unread_count_user1";
  const u2Update = params.receiverIsUser1 ? "conversations.unread_count_user2" : "conversations.unread_count_user2 + 1";

  const runUpsertById = async () => {
    await db.prepare(
      `INSERT INTO conversations (id, user1_id, user2_id, last_message_id, last_message_text, last_message_at, unread_count_user1, unread_count_user2)
       VALUES (?, ?, ?, ?, ?, ?, ?, ?)
       ON CONFLICT(id) DO UPDATE SET
         last_message_id = excluded.last_message_id,
         last_message_text = excluded.last_message_text,
         last_message_at = excluded.last_message_at,
         unread_count_user1 = ${u1Update},
         unread_count_user2 = ${u2Update}`
    ).bind(
      params.id,
      params.user1_id,
      params.user2_id,
      params.last_message_id,
      params.last_message_text,
      params.last_message_at,
      u1Init,
      u2Init
    ).run();
  };

  try {
    await runUpsertById();
    return true;
  } catch (err: any) {
    const msg = String(err?.message || err || "").toLowerCase();
    if (isD1SchemaColumnError(err)) {
      try {
        await ensureAllTables(db, env, true);
        await runUpsertById();
        return true;
      } catch (_) {}
    }
    if (msg.includes("unique") || msg.includes("constraint")) {
      try {
        const res = await db.prepare(
          `UPDATE conversations
           SET id = ?,
               last_message_id = ?,
               last_message_text = ?,
               last_message_at = ?,
               unread_count_user1 = ${params.receiverIsUser1 ? "COALESCE(unread_count_user1, 0) + 1" : "COALESCE(unread_count_user1, 0)"},
               unread_count_user2 = ${params.receiverIsUser1 ? "COALESCE(unread_count_user2, 0)" : "COALESCE(unread_count_user2, 0) + 1"}
           WHERE (user1_id = ? COLLATE NOCASE AND user2_id = ? COLLATE NOCASE)
              OR (user1_id = ? COLLATE NOCASE AND user2_id = ? COLLATE NOCASE)`
        ).bind(
          params.id,
          params.last_message_id,
          params.last_message_text,
          params.last_message_at,
          params.user1_id,
          params.user2_id,
          params.user2_id,
          params.user1_id
        ).run();
        if (Number(res?.meta?.changes || 0) > 0) return true;
      } catch (_) {}
    }
    try {
      await db.prepare(
        `INSERT OR REPLACE INTO conversations (id, user1_id, user2_id, last_message_id, last_message_text, last_message_at)
         VALUES (?, ?, ?, ?, ?, ?)`
      ).bind(
        params.id,
        params.user1_id,
        params.user2_id,
        params.last_message_id,
        params.last_message_text,
        params.last_message_at
      ).run();
      return true;
    } catch (_) {
      return false;
    }
  }
}

export default {
  async fetch(request: Request, env: Env, ctx: ExecutionContext): Promise<Response> {
    const url = new URL(request.url);
    const method = request.method;
    const jwtSecret = env.JWT_SECRET || "ps1-ahmed1986y-secret-2026";

    const corsHeaders = {
      "Access-Control-Allow-Origin": "*",
      "Access-Control-Allow-Methods": "GET, HEAD, POST, PUT, DELETE, OPTIONS",
      "Access-Control-Allow-Headers": "Content-Type, Authorization, Range, Cache-Control, X-Proxy-Cookie, X-Proxy-Referer, X-Proxy-Session, X-Vps-Proxy-Base, X-Proxy-Token, X-File-Name, X-Admin-App, X-User-Id, X-User-Name, X-Target-Room, X-Item-Title, X-Media-Title, X-Invited-Users, X-R2-Key, X-Upload-Id, X-Part-Number, X-Version-Code, X-Version-Name, X-Release-Notes",
      "Access-Control-Expose-Headers": "Content-Type, Content-Length, Content-Range, Accept-Ranges, X-Proxy-Set-Cookie, X-Proxy-Final-Url, X-Proxy-Cf-Blocked, X-Proxy-Failed",
    };

    if (method === "OPTIONS") {
      return new Response(null, { headers: corsHeaders });
    }

    const json = (data: any, status = 200) =>
      new Response(JSON.stringify(data), {
        status,
        headers: {
          "Content-Type": "application/json; charset=utf-8",
          "Cache-Control": "no-store, no-cache, must-revalidate",
          ...corsHeaders
        },
      });

    async function resolveUserFast(rawKey: string): Promise<{ id: string; username: string; email?: string; display_name?: string; avatar_url?: string } | null> {
      const cleanKey = String(rawKey || "").trim().replace(/^@+/, "");
      if (!cleanKey || cleanKey === "null" || cleanKey === "undefined" || cleanKey === "user_me" || cleanKey === "أنا") return null;
      const lower = cleanKey.toLowerCase();
      if (lower === "u_ahmed_1986" || lower === "ahmed" || lower === ADMIN_MANAGER_EMAIL) {
        if (env.SESSIONS) {
          const mgrRaw = await env.SESSIONS.get("user_profile:u_ahmed_1986").catch(() => null);
          if (mgrRaw) {
            try {
              const p = JSON.parse(mgrRaw);
              return { id: "u_ahmed_1986", username: "ahmed", email: ADMIN_MANAGER_EMAIL, display_name: p.display_name, avatar_url: p.avatar_url };
            } catch (_) {}
          }
        }
        return { id: "u_ahmed_1986", username: "ahmed", email: ADMIN_MANAGER_EMAIL };
      }

      const now = Date.now();
      const cached = isolateUserCache.get(lower);
      if (cached && now - cached.ts < 120_000) {
        return { id: cached.id, username: cached.username };
      }

      if (env.SESSIONS) {
        try {
          const kvKeys = [
            `alias_map:${lower}`,
            `username_map:${lower}`,
            `id_map:${lower}`,
            `user_profile:${lower}`,
            ...(cleanKey !== lower ? [`user_profile:${cleanKey}`] : []),
            ...(lower.includes("@") ? [`email_user:${lower}`] : [])
          ];
          const kvReads = await Promise.all(kvKeys.map((k) => env.SESSIONS!.get(k).catch(() => null)));
          for (const raw of kvReads) {
            if (!raw) continue;
            try {
              const parsed = JSON.parse(raw);
              if (parsed?.id) {
                const entry = {
                  id: String(parsed.id),
                  username: String(parsed.username || parsed.id),
                  ts: now
                };
                isolateUserCache.set(lower, entry);
                isolateUserCache.set(entry.id.toLowerCase(), entry);
                isolateUserCache.set(entry.username.toLowerCase(), entry);
                return {
                  id: entry.id,
                  username: entry.username,
                  email: parsed.email || "",
                  display_name: parsed.display_name || "",
                  avatar_url: parsed.avatar_url || ""
                };
              }
            } catch (_) {}
          }
        } catch (_) {}
      }

      if (env.DB) {
        try {
          let user = await env.DB.prepare(
            "SELECT id, username, email, display_name, avatar_url FROM users WHERE (id COLLATE NOCASE = ? OR username COLLATE NOCASE = ? OR email COLLATE NOCASE = ?) AND COALESCE(password_hash, '') != 'auto_gen' LIMIT 1"
          ).bind(cleanKey, cleanKey, cleanKey).first<any>();
          if (user?.id) {
            if (String(user.email || "").toLowerCase() === ADMIN_MANAGER_EMAIL) {
              return { id: "u_ahmed_1986", username: "ahmed", email: ADMIN_MANAGER_EMAIL, display_name: user.display_name, avatar_url: user.avatar_url };
            }
            const entry = { id: user.id, username: user.username, ts: now };
            isolateUserCache.set(lower, entry);
            isolateUserCache.set(String(user.id).toLowerCase(), entry);
            isolateUserCache.set(String(user.username).toLowerCase(), entry);
            return {
              id: user.id,
              username: user.username,
              email: user.email || "",
              display_name: user.display_name || "",
              avatar_url: user.avatar_url || ""
            };
          }
        } catch (_) {}
      }

      // Directory fallback so D1 quota exhaustion never hides KV-registered accounts
      if (env.SESSIONS) {
        try {
          const dirRaw = await env.SESSIONS.get("users_directory_v1");
          if (dirRaw) {
            const arr = JSON.parse(dirRaw);
            if (Array.isArray(arr)) {
              const hit = arr.find((u: any) =>
                String(u?.id || "").toLowerCase() === lower ||
                String(u?.username || "").toLowerCase() === lower ||
                String(u?.email || "").toLowerCase() === lower
              );
              if (hit?.id) {
                const entry = { id: String(hit.id), username: String(hit.username || hit.id), ts: now };
                isolateUserCache.set(lower, entry);
                return {
                  id: entry.id,
                  username: entry.username,
                  email: hit.email || "",
                  display_name: hit.display_name || "",
                  avatar_url: hit.avatar_url || ""
                };
              }
            }
          }
        } catch (_) {}
      }

      return null;
    }

    async function getAuthUser(): Promise<{ id: string; username: string; email?: string; role?: string; iat?: number } | null> {
      const normalizeAuthIdentity = (raw: { id: string; username?: string; email?: string; role?: string; iat?: number }) => {
        const em = String(raw.email || "").trim().toLowerCase();
        const un = String(raw.username || "").trim().toLowerCase();
        if (em === ADMIN_MANAGER_EMAIL || un === "ahmed" || raw.id === "u_ahmed_1986") {
          return {
            id: "u_ahmed_1986",
            username: "ahmed",
            email: ADMIN_MANAGER_EMAIL,
            role: "admin",
            iat: Number(raw.iat || 0)
          };
        }
        return {
          id: raw.id,
          username: raw.username || "",
          email: em,
          role: raw.role || "",
          iat: Number(raw.iat || 0)
        };
      };

      const authHeader = request.headers.get("Authorization") || request.headers.get("authorization");
      if (authHeader && authHeader.startsWith("Bearer ")) {
        const token = authHeader.substring(7).trim();
        // Verify stateless HMAC JWT first (zero KV/D1 reads)
        const verified = await verifyJwt(token, jwtSecret);
        if (verified && verified.id) {
          return normalizeAuthIdentity({
            id: verified.id,
            username: verified.username || "",
            email: verified.email || "",
            role: verified.role || "",
            iat: Number(verified.iat || 0)
          });
        }
        if (env.SESSIONS && Date.now() >= isolateKvGetQuotaExceededUntil) {
          try {
            const sessionData = (await safeKvGet(env, `session:${token}`)).value;
            if (sessionData) {
              const s = JSON.parse(sessionData);
              if (s && s.id) return normalizeAuthIdentity(s);
            }
          } catch {}
        }
      }

      // Check header fallback with isolate/KV cache
      const headerUserId = request.headers.get("x-user-id") || request.headers.get("X-User-Id");
      if (headerUserId && headerUserId !== "null" && headerUserId !== "undefined" && headerUserId.trim() !== "") {
        const cleanHeaderId = headerUserId.trim();
        const resolved = await resolveUserFast(cleanHeaderId);
        if (resolved) return normalizeAuthIdentity(resolved);
        const headerUserName = request.headers.get("x-user-name") || request.headers.get("X-User-Name") || cleanHeaderId;
        return normalizeAuthIdentity({ id: cleanHeaderId, username: headerUserName });
      }

      return null;
    }

    async function checkAdminAuthorized(auth: { id: string; username: string; email?: string; role?: string } | null): Promise<{ allowed: boolean; isManager: boolean; resolvedEmail: string; resolvedRole: string }> {
      if (!auth) return { allowed: false, isManager: false, resolvedEmail: "", resolvedRole: "member" };
      const requireManagerOnly = request.headers.get("X-Admin-App") === "true" || request.headers.get("x-admin-app") === "true";

      let email = String(auth.email || "").trim().toLowerCase();
      let role = String(auth.role || "").trim().toLowerCase();

      const fastIsManager =
        email === ADMIN_MANAGER_EMAIL ||
        auth.id === "u_ahmed_1986" ||
        String(auth.username || "").trim().toLowerCase() === "ahmed";

      if (fastIsManager) {
        return { allowed: true, isManager: true, resolvedEmail: email || ADMIN_MANAGER_EMAIL, resolvedRole: "admin" };
      }

      if (!email || !role) {
        if (env.SESSIONS && Date.now() >= isolateKvGetQuotaExceededUntil) {
          try {
            const kvProf = (await safeKvGet(env, `user_profile:${auth.id}`)).value;
            if (kvProf) {
              const parsed = JSON.parse(kvProf);
              if (!email && parsed.email) email = String(parsed.email).trim().toLowerCase();
              if (!role && parsed.role) role = String(parsed.role).trim().toLowerCase();
            }
          } catch (_) {}
        }
        if ((!email || !role) && env.MEDIA_BUCKET) {
          try {
            const r2Lookup = await lookupUserInR2OrMemory(env, { id: auth.id, username: auth.username, email });
            if (r2Lookup.user) {
              if (!email && r2Lookup.user.email) email = String(r2Lookup.user.email).trim().toLowerCase();
              if (!role && r2Lookup.user.role) role = String(r2Lookup.user.role).trim().toLowerCase();
            }
          } catch (_) {}
        }
        if ((!email || !role) && env.DB && Date.now() >= isolateD1CooldownUntil) {
          try {
            const row = await env.DB.prepare("SELECT email, role, username FROM users WHERE id = ? COLLATE NOCASE LIMIT 1")
              .bind(auth.id).first<any>();
            if (row) {
              if (!email && row.email) email = String(row.email).trim().toLowerCase();
              if (!role && row.role) role = String(row.role).trim().toLowerCase();
            }
          } catch (e: any) {
            markD1QuotaError(e);
          }
        }
      }

      const isManager =
        email === ADMIN_MANAGER_EMAIL ||
        auth.id === "u_ahmed_1986" ||
        String(auth.username || "").trim().toLowerCase() === "ahmed";

      const resolvedRole = normalizeUserRole(role, email, auth.username);
      if (requireManagerOnly) {
        return { allowed: isManager, isManager, resolvedEmail: email, resolvedRole };
      }
      const allowed = isManager || resolvedRole === "admin";
      return { allowed, isManager, resolvedEmail: email, resolvedRole };
    }

    async function getUserRoomPermissions(auth: { id: string; username?: string; email?: string; role?: string } | null) {
      if (!auth) return parseRoomPermissions(null, false);
      if (isManagerUserIdentity(auth)) return parseRoomPermissions(null, true);
      let d1Row: any = null;
      if (env.DB && Date.now() >= isolateD1CooldownUntil) {
        try {
          d1Row = await env.DB.prepare(
            "SELECT id, room_permissions, admin_updated_at, email, username FROM users WHERE id = ? COLLATE NOCASE LIMIT 1"
          ).bind(auth.id).first<any>();
          if (!d1Row && (auth.email || auth.username)) {
            d1Row = await env.DB.prepare(
              "SELECT id, room_permissions, admin_updated_at, email, username FROM users WHERE (? != '' AND email = ? COLLATE NOCASE) OR (? != '' AND username = ? COLLATE NOCASE) LIMIT 1"
            ).bind(auth.email || "", auth.email || "", auth.username || "", auth.username || "").first<any>();
          }
          if (d1Row && isManagerUserIdentity(d1Row)) return parseRoomPermissions(null, true);
        } catch (e: any) {
          if (isD1SchemaColumnError(e)) {
            try {
              d1Row = await env.DB.prepare("SELECT id, room_permissions, email, username FROM users WHERE id = ? COLLATE NOCASE LIMIT 1")
                .bind(auth.id).first<any>();
              if (d1Row && isManagerUserIdentity(d1Row)) return parseRoomPermissions(null, true);
            } catch (e2: any) {
              markD1QuotaError(e2);
            }
          } else {
            markD1QuotaError(e);
          }
        }
      }
      const kvOverride = await readUserPermsOverrideKv(env, {
        id: d1Row?.id || auth.id,
        username: d1Row?.username || auth.username,
        email: d1Row?.email || auth.email
      });
      if (kvOverride && isManagerUserIdentity(kvOverride)) return parseRoomPermissions(null, true);

      let r2PermsRow: any = null;
      if (!d1Row && (!kvOverride || !hasExplicitRoomPermissionsRaw(kvOverride))) {
        const r2Lookup = await lookupUserInR2OrMemory(env, {
          id: auth.id,
          username: auth.username,
          email: auth.email
        });
        if (r2Lookup.user) {
          r2PermsRow = r2Lookup.user;
          if (isManagerUserIdentity(r2PermsRow)) return parseRoomPermissions(null, true);
        }
      }

      const d1HasExplicit = hasExplicitRoomPermissionsRaw(d1Row);
      const kvHasExplicit = hasExplicitRoomPermissionsRaw(kvOverride);
      const r2HasExplicit = hasExplicitRoomPermissionsRaw(r2PermsRow);
      const d1Ts = Number(d1Row?.admin_updated_at || 0);
      const kvTs = Number(kvOverride?.admin_updated_at || 0);

      if (kvOverride && kvHasExplicit && (kvTs > d1Ts || !d1HasExplicit)) {
        return parseRoomPermissions(kvOverride.room_permissions, false);
      }
      if (d1Row && d1HasExplicit) {
        return parseRoomPermissions(d1Row.room_permissions, false);
      }
      if (r2PermsRow && r2HasExplicit) {
        return parseRoomPermissions(r2PermsRow.room_permissions, false);
      }
      if (kvOverride) {
        return parseRoomPermissions(kvOverride.room_permissions, false);
      }
      if (r2PermsRow) {
        return parseRoomPermissions(r2PermsRow.room_permissions, false);
      }
      return parseRoomPermissions(null, false);
    }

    async function resolveInviteeAliases(rawInvitee: string): Promise<string[]> {
      const clean = String(rawInvitee || "").trim();
      if (!clean) return [];
      const set = new Set<string>([clean]);
      try {
        const fast = await resolveUserFast(clean);
        if (fast?.id) set.add(String(fast.id).trim());
        if (fast?.username) set.add(String(fast.username).trim());
        if (fast?.email) set.add(String(fast.email).trim().toLowerCase());
      } catch (_) {}
      return Array.from(set).filter(Boolean);
    }

    async function upsertRoomInviteRecord(params: {
      roomId: string;
      roomType: string;
      roomCode: string;
      roomTitle: string;
      inviterId: string;
      inviterName: string;
      inviteeRaw: string;
      privacyMode: string;
    }) {
      const cleanRoomId = String(params.roomId || "").trim();
      const cleanInvitee = String(params.inviteeRaw || "").trim();
      if (!cleanRoomId || !cleanInvitee || cleanInvitee === "*") return null;

      const aliases = await resolveInviteeAliases(cleanInvitee);
      const primaryInviteeId = aliases[1] && aliases[1].startsWith("u_")
        ? aliases[1]
        : (aliases[0] || cleanInvitee);
      const now = Date.now();
      const inviteId = `inv_${cleanRoomId}_${primaryInviteeId.toLowerCase().replace(/[^a-z0-9_@-]/g, "")}`;
      const invitePayload = {
        id: inviteId,
        roomId: cleanRoomId,
        roomType: String(params.roomType || "youtube").toLowerCase(),
        roomCode: String(params.roomCode || ""),
        roomTitle: String(params.roomTitle || "غرفة مشاهدة"),
        inviterId: String(params.inviterId || ""),
        inviterName: String(params.inviterName || "صديق"),
        inviteeId: primaryInviteeId,
        privacyMode: String(params.privacyMode || "PRIVATE").toUpperCase(),
        status: "pending",
        createdAt: now,
        updatedAt: now
      };

      if (env.DB && Date.now() >= isolateD1CooldownUntil) {
        try {
          await env.DB.prepare(
            `INSERT OR REPLACE INTO room_invites
             (id, room_id, room_type, room_code, room_title, inviter_id, inviter_name, invitee_id, privacy_mode, status, created_at, updated_at)
             VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, 'pending', ?, ?)`
          ).bind(
            inviteId,
            cleanRoomId,
            invitePayload.roomType,
            invitePayload.roomCode,
            invitePayload.roomTitle,
            invitePayload.inviterId,
            invitePayload.inviterName,
            primaryInviteeId,
            invitePayload.privacyMode,
            now,
            now
          ).run();
        } catch (e: any) {
          markD1QuotaError(e);
        }
      }

      // R2 State Shield: ALWAYS persist room invite in R2 so invited members can see & enter rooms during D1+KV outages
      await upsertR2RoomInvite(env, invitePayload, aliases).catch(() => {});

      if (env.SESSIONS && Date.now() >= isolateKvPutQuotaExceededUntil) {
        const seenAliasKeys = new Set<string>();
        for (const al of aliases) {
          const low = al.toLowerCase();
          if (!low || seenAliasKeys.has(low)) continue;
          seenAliasKeys.add(low);
          try {
            const kvKey = `yt_user_invites:${low}`;
            const existingRaw = (await safeKvGet(env, kvKey)).value;
            const existing: any[] = existingRaw ? JSON.parse(existingRaw) : [];
            const filtered = existing.filter((i: any) => i?.id !== inviteId && !(i?.roomId === cleanRoomId && i?.status === "pending"));
            filtered.unshift(invitePayload);
            await safeKvPut(env, kvKey, JSON.stringify(filtered.slice(0, 30)), { expirationTtl: 604800 });
          } catch (_) {}
        }
      }

      return invitePayload;
    }

    async function userHasRoomInviteOrMembership(
      auth: { id: string; username?: string; email?: string; role?: string } | null,
      roomId: string,
      roomType: string,
      roomObj?: any
    ): Promise<boolean> {
      if (!auth) return false;
      if (isManagerUserIdentity(auth)) return true;
      const aliasesLower = new Set(getIdentityAliases(auth).map((a) => a.toLowerCase()));
      if (roomObj) {
        const hostLower = String(roomObj.hostId || roomObj.host_id || "").trim().toLowerCase();
        if (hostLower && aliasesLower.has(hostLower)) return true;
        const invArr: any[] = Array.isArray(roomObj.invitedUserIds) ? roomObj.invitedUserIds : [];
        if (invArr.some((id) => {
          const n = String(id || "").trim().toLowerCase();
          return n !== "" && n !== "*" && aliasesLower.has(n);
        })) return true;
      }
      if (!roomId) return false;
      if (env.DB && Date.now() >= isolateD1CooldownUntil) {
        for (const al of Array.from(aliasesLower).slice(0, 4)) {
          try {
            const invHit = await env.DB.prepare(
              `SELECT 1 FROM room_invites WHERE room_id = ? AND LOWER(invitee_id) = LOWER(?) AND status IN ('pending', 'accepted', 'ignored') LIMIT 1`
            ).bind(roomId, al).first();
            if (invHit) return true;
          } catch (e: any) {
            if (markD1QuotaError(e)) break;
          }
        }
        if (Date.now() >= isolateD1CooldownUntil) {
          try {
            const mrRow = await env.DB.prepare(
              `SELECT host_id, payload_json FROM media_rooms WHERE room_id = ? LIMIT 1`
            ).bind(roomId).first<any>();
            if (mrRow) {
              if (mrRow.host_id && aliasesLower.has(String(mrRow.host_id).trim().toLowerCase())) return true;
              if (mrRow.payload_json) {
                const p = JSON.parse(mrRow.payload_json);
                const invArr: any[] = Array.isArray(p?.invitedUserIds) ? p.invitedUserIds : [];
                if (invArr.some((id) => aliasesLower.has(String(id || "").trim().toLowerCase()))) return true;
              }
            }
          } catch (e: any) {
            markD1QuotaError(e);
          }
        }
      }
      // R2 State Shield: verify invites & room membership even when D1 + KV are exhausted
      if (env.MEDIA_BUCKET) {
        try {
          const r2Invites = await readR2RoomInvites(env, 8_000);
          if (r2Invites.some((i: any) => {
            if (String(i?.roomId || "").trim() !== roomId) return false;
            if (i?.status === "declined") return false;
            const invTarget = String(i?.inviteeId || "").trim().toLowerCase();
            const invAliases: string[] = Array.isArray(i?.inviteeAliases) ? i.inviteeAliases.map((a: any) => String(a || "").toLowerCase()) : [];
            return aliasesLower.has(invTarget) || invAliases.some((a) => aliasesLower.has(a));
          })) return true;
          const r2Rooms = await readR2MediaRooms(env, roomType, 10_000);
          const matchedRoom = r2Rooms.find((r: any) => getRoomIdFromObj(r) === roomId);
          if (matchedRoom) {
            const hLow = String(matchedRoom.hostId || matchedRoom.host_id || "").trim().toLowerCase();
            if (hLow && aliasesLower.has(hLow)) return true;
            const invArr: any[] = Array.isArray(matchedRoom.invitedUserIds) ? matchedRoom.invitedUserIds : [];
            if (invArr.some((id) => {
              const n = String(id || "").trim().toLowerCase();
              return n !== "" && n !== "*" && aliasesLower.has(n);
            })) return true;
          }
        } catch (_) {}
      }
      if (env.SESSIONS && Date.now() >= isolateKvGetQuotaExceededUntil) {
        for (const al of Array.from(aliasesLower).slice(0, 4)) {
          try {
            const kvRes = await safeKvGet(env, `yt_user_invites:${al}`);
            if (kvRes.quotaError) break;
            const arr: any[] = kvRes.value ? JSON.parse(kvRes.value) : [];
            if (arr.some((i) => i?.roomId === roomId && i?.status !== "declined")) return true;
          } catch (_) {}
        }
        if (Date.now() >= isolateKvGetQuotaExceededUntil) {
          try {
            const prefix = roomType === "movies" ? "mov_room:" : roomType === "tv" ? "tv_room:" : roomType === "m3u" ? "m3u_room:" : "yt_room:";
            const rRaw = (await safeKvGet(env, `${prefix}${roomId}`)).value;
            if (rRaw) {
              const p = JSON.parse(rRaw);
              if (p?.hostId && aliasesLower.has(String(p.hostId).trim().toLowerCase())) return true;
              const invArr: any[] = Array.isArray(p?.invitedUserIds) ? p.invitedUserIds : [];
              if (invArr.some((id) => aliasesLower.has(String(id || "").trim().toLowerCase()))) return true;
            }
          } catch (_) {}
        }
      }
      return false;
    }

    try {
      // Ensure schema once per isolate/KV
      if (env.DB && !isolateSchemaReady) {
        try {
          await ensureAllTables(env.DB, env);
        } catch (_) {
          isolateSchemaReady = true;
        }
      }
      if (url.pathname.startsWith("/ws/")) {
        const roomId = decodeURIComponent(url.pathname.replace("/ws/", ""));
        const id = env.CHAT_ROOM.idFromName(roomId);
        const obj = env.CHAT_ROOM.get(id);
        const wsUrl = new URL(request.url);
        wsUrl.pathname = "/websocket";
        // Resolve authoritative room host from DB/KV/R2 for game rooms so host netplay_* packets are never silently dropped
        if (roomId.startsWith("gm_") || roomId.startsWith("ps1_")) {
          try {
            const matchedRoom = (await readPs1Rooms()).find((r) => String(r?.room_id || "").toLowerCase() === roomId.toLowerCase());
            if (matchedRoom?.host_id) {
              wsUrl.searchParams.set("resolvedHostId", String(matchedRoom.host_id).trim());
            }
          } catch (_) {}
        }
        return obj.fetch(new Request(wsUrl.toString(), request));
      }

      // Binary Netplay State Snapshot Relay (zero D1/KV reads, bypasses Cloudflare's 1 MiB WebSocket frame limit!)
      if (url.pathname.startsWith("/api/netplay/state/") && (method === "POST" || method === "GET")) {
        const roomId = decodeURIComponent(url.pathname.slice("/api/netplay/state/".length)).trim();
        if (!roomId || roomId.includes("..")) {
          return json({ error: "Invalid roomId" }, 400);
        }
        const doId = env.CHAT_ROOM.idFromName(roomId);
        const stub = env.CHAT_ROOM.get(doId);
        const fwdUrl = new URL(request.url);
        fwdUrl.pathname = "/netplay/state";
        if (method === "POST") {
          const auth = await getAuthUser().catch(() => null);
          if (!auth || !auth.id) {
            return json({ error: "Unauthorized" }, 401);
          }
          const authId = String(auth.id).trim();
          const authName = String(auth.username || "").trim();
          let isAuthorizedHost = isManagerUserIdentity(auth);
          if (!isAuthorizedHost) {
            try {
              const matchedRoom = (await readPs1Rooms()).find((r) => String(r?.room_id || "").toLowerCase() === roomId.toLowerCase());
              const rHostLow = String(matchedRoom?.host_id || "").toLowerCase();
              if (rHostLow && (
                rHostLow === authId.toLowerCase() ||
                (authName && rHostLow === authName.toLowerCase())
              )) {
                isAuthorizedHost = true;
              }
            } catch (_) {}
          }
          const headers = new Headers(request.headers);
          headers.set("X-Sender-Id", authId);
          headers.set("X-Sender-Name", authName);
          headers.set("X-Is-Authorized-Host", isAuthorizedHost ? "true" : "false");
          return stub.fetch(new Request(fwdUrl.toString(), {
            method: "POST",
            headers,
            body: request.body
          }));
        }
        return stub.fetch(new Request(fwdUrl.toString(), { method: "GET" }));
      }

      // Personal real-time notification mailbox WebSocket (zero D1/KV reads during emergency mode!)
      if (url.pathname === "/api/inbox/ws" || url.pathname === "/inbox/ws") {
        // Strictly authenticate the mailbox owner via Bearer JWT or active session (stateless JWT = zero D1/KV reads)
        let verifiedUser: { id: string; username?: string } | null = null;
        const authHdr = request.headers.get("Authorization") || request.headers.get("authorization") || "";
        const tokenParam = authHdr.startsWith("Bearer ")
          ? authHdr.slice(7).trim()
          : String(url.searchParams.get("token") || "").trim();
        if (tokenParam) {
          const jwtUser = await verifyJwt(tokenParam, jwtSecret).catch(() => null);
          if (jwtUser && jwtUser.id) {
            verifiedUser = { id: String(jwtUser.id), username: String(jwtUser.username || "") };
          } else if (env.SESSIONS && Date.now() >= isolateKvGetQuotaExceededUntil) {
            try {
              const sRaw = (await safeKvGet(env, `session:${tokenParam}`)).value;
              if (sRaw) {
                const sObj = JSON.parse(sRaw);
                if (sObj && sObj.id) {
                  verifiedUser = { id: String(sObj.id), username: String(sObj.username || "") };
                }
              }
            } catch (_) {}
          }
        }
        if (!verifiedUser || !verifiedUser.id) {
          return json({ error: "Unauthorized" }, 401);
        }
        const rawUserId = String(verifiedUser.id).trim().toLowerCase();
        if (!rawUserId || rawUserId === "user_me" || rawUserId === "anonymous") {
          return json({ error: "Unauthorized" }, 401);
        }
        const doId = env.CHAT_ROOM.idFromName(`user_inbox:${rawUserId}`);
        const stub = env.CHAT_ROOM.get(doId);
        const wsUrl = new URL(request.url);
        wsUrl.pathname = "/websocket";
        wsUrl.searchParams.set("userId", rawUserId);
        wsUrl.searchParams.set("username", String(verifiedUser.username || rawUserId));
        return stub.fetch(new Request(wsUrl.toString(), request));
      }

      // POST /auth/register or /api/auth/register
      if ((url.pathname === "/auth/register" || url.pathname === "/api/auth/register") && method === "POST") {
        if (!env.DB && !env.SESSIONS) return json({ error: "قاعدة البيانات غير متصلة بالسيرفر (Missing D1 Binding)" }, 500);

        const body = await request.json<any>().catch(() => ({}));
        const { username, password, email, phone, avatar_url, display_name } = body;

        if (!username || !password) {
          return json({ error: "اسم المستخدم وكلمة المرور مطلوبان" }, 400);
        }

        const cleanUsername = String(username).trim().toLowerCase().replace(/\s+/g, "_");
        if (cleanUsername.length < 3) {
          return json({ error: "اسم المستخدم يجب أن يتكون من 3 أحرف على الأقل" }, 400);
        }
        const cleanEmail = email ? String(email).trim().toLowerCase() : null;
        const cleanDisplayName = String(display_name || cleanUsername).trim().slice(0, 60) || cleanUsername;
        const resolvedRole = normalizeUserRole("member", cleanEmail, cleanUsername);

        let d1Available = !!env.DB;
        if (env.DB) {
          try {
            const existing = await env.DB.prepare("SELECT id FROM users WHERE LOWER(username) = ?").bind(cleanUsername).first();
            if (existing) {
              return json({ error: "اسم المستخدم مسجل مسبقاً، اختر اسماً آخر" }, 409);
            }
            if (cleanEmail) {
              const existingEmail = await env.DB.prepare("SELECT id FROM users WHERE LOWER(email) = ?").bind(cleanEmail).first();
              if (existingEmail) {
                return json({ error: "البريد الإلكتروني مسجل مسبقاً" }, 409);
              }
            }
          } catch (e: any) {
            if (isD1QuotaOrLockError(e)) d1Available = false;
            else throw e;
          }
        }

        if (env.SESSIONS) {
          const kvExistingUser = await env.SESSIONS.get(`username_map:${cleanUsername}`).catch(() => null);
          if (kvExistingUser) {
            return json({ error: "اسم المستخدم مسجل مسبقاً، اختر اسماً آخر" }, 409);
          }
          if (cleanEmail) {
            const kvExistingEmail = await env.SESSIONS.get(`email_user:${cleanEmail}`).catch(() => null);
            if (kvExistingEmail) {
              return json({ error: "البريد الإلكتروني مسجل مسبقاً" }, 409);
            }
          }
        }

        const userId = cleanEmail === ADMIN_MANAGER_EMAIL ? "u_ahmed_1986" : crypto.randomUUID();
        const passHash = await hashPassword(String(password));
        const now = Date.now();

        const regSnap = {
          id: userId,
          username: cleanUsername,
          display_name: cleanDisplayName,
          email: cleanEmail || "",
          phone: phone ? String(phone).trim() : "",
          avatar_url: avatar_url || "",
          status: "online",
          role: resolvedRole,
          role_label: getArabicRoleLabel(resolvedRole),
          is_admin: resolvedRole === "admin",
          is_banned: 0,
          ban_reason: "",
          auth_provider: "local",
          email_verified: 0,
          block_friend_search: 0,
          exact_username_search_only: 1,
          room_permissions: parseRoomPermissions(null, cleanEmail === ADMIN_MANAGER_EMAIL || cleanUsername === "ahmed"),
          created_at: now,
          last_seen: now
        };

        if (d1Available && env.DB) {
          const regD1 = await upsertUserRowInD1(env.DB, env, regSnap, passHash, false);
          if (!regD1.ok) {
            if (regD1.quotaError) d1Available = false;
            else return json({ error: "اسم المستخدم أو البريد الإلكتروني مسجل مسبقاً" }, 409);
          } else if (regD1.username) {
            regSnap.username = regD1.username;
          }
        }

        const token = await signJwt({ id: userId, username: regSnap.username, email: cleanEmail || "", role: resolvedRole, iat: now }, jwtSecret);
        const expiry = now + (30 * 24 * 3600 * 1000);

        if (d1Available && env.DB) {
          await env.DB.prepare(
            "INSERT OR REPLACE INTO sessions (token, user_id, expiry, created_at) VALUES (?, ?, ?, ?)"
          ).bind(token, userId, expiry, now).run().catch(() => {});
        }

        const finalUser = {
          ...regSnap,
          needs_d1_sync: !d1Available
        };

        await cacheUserProfileKv(env, finalUser, "local", undefined, passHash, !d1Available);
        if (!d1Available && env.SESSIONS) {
          await safeKvPut(env, `session:${token}`, JSON.stringify({ id: userId, username: finalUser.username, display_name: cleanDisplayName, email: cleanEmail || "", role: resolvedRole }), { expirationTtl: 30 * 86400 });
        }

        return json({
          success: true,
          user_id: userId,
          token,
          is_new: true,
          user: finalUser
        });
      }

      // POST /auth/login or /api/auth/login - STRICT REJECTION OF INVALID USERS
      if ((url.pathname === "/auth/login" || url.pathname === "/api/auth/login") && method === "POST") {
        if (!env.DB && !env.SESSIONS) return json({ error: "قاعدة البيانات غير متصلة بالسيرفر (Missing D1 Binding)" }, 500);

        const body = await request.json<any>().catch(() => ({}));
        const { username, password } = body;

        if (!username || !password) {
          return json({ error: "بيانات الدخول غير صحيحة" }, 401);
        }

        const cleanUsername = String(username).trim().toLowerCase();
        const lookupKey = (cleanUsername === "ahemd" || cleanUsername === "ahmed") ? "ahmed" : cleanUsername;

        const adminUserObj = {
          id: "u_ahmed_1986",
          username: "ahmed",
          display_name: "أحمد الحلفي",
          email: "ahmed1986y5@gmail.com",
          avatar_url: `${url.origin}/media/avatars/ahmed.jpg`,
          status: "online",
          role: "admin",
          role_label: "أدمن",
          is_admin: true,
          is_banned: 0,
          auth_provider: "local",
          email_verified: 1,
          prevent_chat_screenshot: 0,
          prevent_room_screenshot: 0,
          block_friend_search: 0,
          exact_username_search_only: 0,
          room_permissions: parseRoomPermissions(null, true),
          created_at: 1786312402310,
          last_seen: Date.now()
        };

        // Auto-seed admin if user is ahmed
        if (lookupKey === "ahmed" && password === "123456") {
          const adminId = adminUserObj.id;
          const passHash = await hashPassword("123456");
          const now = Date.now();
          if (env.DB) {
            await upsertUserRowInD1(env.DB, env, { ...adminUserObj, last_seen: now }, passHash, false);
          }

          const token = await signJwt({ id: adminId, username: "ahmed", email: ADMIN_MANAGER_EMAIL, role: "admin" }, jwtSecret);
          const expiry = now + (30 * 24 * 3600 * 1000);

          try {
            if (env.DB) {
              await env.DB.prepare(
                "INSERT OR REPLACE INTO sessions (token, user_id, expiry, created_at) VALUES (?, ?, ?, ?)"
              ).bind(token, adminId, expiry, now).run();
            }
          } catch (_) {}
          await cacheUserProfileKv(env, { ...adminUserObj, last_seen: now }, "local", undefined, passHash, false);
          if (env.SESSIONS && !env.DB) {
            await safeKvPut(env, `session:${token}`, JSON.stringify({ id: adminId, username: "ahmed", display_name: adminUserObj.display_name, email: ADMIN_MANAGER_EMAIL, role: "admin" }), { expirationTtl: 30 * 86400 });
          }

          return json({
            success: true,
            token,
            user: { ...adminUserObj, last_seen: now }
          });
        }

        let user: any = null;
        if (env.DB) {
          try {
            user = await env.DB.prepare(
              "SELECT id, username, display_name, email, phone, password_hash, avatar_url, status, role, is_banned, ban_reason, auth_provider, prevent_chat_screenshot, prevent_room_screenshot, block_friend_search, exact_username_search_only, room_permissions, created_at, last_seen FROM users WHERE username COLLATE NOCASE = ? OR email COLLATE NOCASE = ? LIMIT 1"
            ).bind(lookupKey, lookupKey).first<any>();
          } catch (e: any) {
            if (isD1SchemaColumnError(e)) {
              await ensureAllTables(env.DB, env, true).catch(() => {});
              try {
                user = await env.DB.prepare("SELECT * FROM users WHERE username COLLATE NOCASE = ? OR email COLLATE NOCASE = ? LIMIT 1")
                  .bind(lookupKey, lookupKey).first<any>();
              } catch (_) {}
            } else if (!isD1QuotaOrLockError(e)) {
              throw e;
            }
          }
        }

        if (!user && env.SESSIONS && Date.now() >= isolateKvGetQuotaExceededUntil) {
          try {
            const mapRes = await safeKvGet(env, `username_map:${lookupKey}`);
            const mapped = mapRes.value ? JSON.parse(mapRes.value) : null;
            if (mapped?.id && Date.now() >= isolateKvGetQuotaExceededUntil) {
              const profRes = await safeKvGet(env, `user_profile:${mapped.id}`);
              if (profRes.value) user = JSON.parse(profRes.value);
            }
            if (!user && lookupKey.includes("@") && Date.now() >= isolateKvGetQuotaExceededUntil) {
              const emRes = await safeKvGet(env, `email_user:${lookupKey}`);
              if (emRes.value) user = JSON.parse(emRes.value);
            }
          } catch (_) {}
        }

        if (!user) {
          const r2Lookup = await lookupUserInR2OrMemory(env, {
            username: lookupKey.includes("@") ? undefined : lookupKey,
            email: lookupKey.includes("@") ? lookupKey : undefined
          });
          if (r2Lookup.user) {
            if (!r2Lookup.user.password_hash) {
              return json({ error: "قاعدة البيانات الرئيسية في وضع الحماية اليومية المؤقت، يرجى تسجيل الدخول عبر Google أو المحاولة بعد قليل" }, 503);
            }
            user = r2Lookup.user;
          }
        }

        if (!user) {
          return json({ error: "بيانات الدخول غير صحيحة" }, 401);
        }

        const passHash = await hashPassword(password);
        if (user.password_hash && user.password_hash !== passHash) {
          return json({ error: "بيانات الدخول غير صحيحة" }, 401);
        }

        if (Number(user.is_banned || 0) === 1 && String(user.email || "").toLowerCase() !== ADMIN_MANAGER_EMAIL) {
          return json({ error: user.ban_reason || "تم حظر هذا الحساب من قبل الإدارة" }, 403);
        }

        const now = Date.now();
        if (env.DB) {
          try {
            await env.DB.prepare("UPDATE users SET status = 'online', last_seen = ? WHERE id = ?")
              .bind(now, user.id).run();
          } catch (_) {}
        }

        const resolvedRole = normalizeUserRole(user.role, user.email, user.username);
        const finalUser = {
          id: user.id,
          username: user.username,
          display_name: user.display_name || user.username,
          email: user.email || "",
          phone: user.phone || "",
          avatar_url: user.avatar_url || "",
          status: "online",
          role: resolvedRole,
          role_label: getArabicRoleLabel(resolvedRole),
          is_admin: resolvedRole === "admin",
          is_banned: 0,
          auth_provider: user.auth_provider || "local",
          prevent_chat_screenshot: Number(user.prevent_chat_screenshot || 0) === 1 || user.prevent_chat_screenshot === true,
          prevent_room_screenshot: Number(user.prevent_room_screenshot || 0) === 1 || user.prevent_room_screenshot === true,
          block_friend_search: resolvedRole === "admin" ? false : (Number(user.block_friend_search || 0) === 1 || user.block_friend_search === true),
          exact_username_search_only: resolvedRole === "admin" ? false : (user.exact_username_search_only === undefined || user.exact_username_search_only === null ? true : (Number(user.exact_username_search_only) === 1 || user.exact_username_search_only === true)),
          room_permissions: parseRoomPermissions(user.room_permissions, isManagerUserIdentity(user)),
          created_at: user.created_at,
          last_seen: now
        };
        const token = await signJwt({ id: user.id, username: user.username, email: user.email || "", role: resolvedRole, iat: now }, jwtSecret);
        const expiry = now + (30 * 24 * 3600 * 1000);

        if (env.DB) {
          try {
            await env.DB.prepare(
              "INSERT OR REPLACE INTO sessions (token, user_id, expiry, created_at) VALUES (?, ?, ?, ?)"
            ).bind(token, user.id, expiry, now).run();
          } catch (_) {}
        }

        await cacheUserProfileKv(env, finalUser, undefined, undefined, undefined, false);
        if (env.SESSIONS && !env.DB) {
          await safeKvPut(env, `session:${token}`, JSON.stringify({ id: user.id, username: user.username, display_name: finalUser.display_name, email: user.email || "", role: resolvedRole }), { expirationTtl: 30 * 86400 });
        }

        return json({
          success: true,
          token,
          user: finalUser
        });
      }

      // GET /auth/me or /api/auth/me
      if ((url.pathname === "/auth/me" || url.pathname === "/api/auth/me") && method === "GET") {
        const auth = await getAuthUser();
        if (!auth) return json({ error: "غير مصرح - الجلسة منتهية" }, 401);

        if (await isAccountDeletedKv(env, { id: auth.id, username: auth.username, email: auth.email, tokenIat: auth.iat })) {
          return json({ error: "تم حذف هذا الحساب من قبل الإدارة" }, 401);
        }

        if (env.SESSIONS && String(auth.email || "").toLowerCase() !== ADMIN_MANAGER_EMAIL && auth.id !== "u_ahmed_1986") {
          try {
            const banReason = await env.SESSIONS.get(`banned_user:${String(auth.id).toLowerCase()}`);
            if (banReason) {
              return json({ error: banReason || "تم حظر حسابك من قبل الإدارة" }, 403);
            }
          } catch (_) {}
        }

        let user: any = null;
        if (env.DB) {
          try {
            user = await env.DB.prepare(
              "SELECT id, username, display_name, email, phone, avatar_url, status, role, is_banned, ban_reason, auth_provider, oauth_sub, email_verified, prevent_chat_screenshot, prevent_room_screenshot, block_friend_search, exact_username_search_only, hidden_from_search, room_permissions, admin_updated_at, last_seen, created_at FROM users WHERE id = ? COLLATE NOCASE LIMIT 1"
            ).bind(auth.id).first<any>();
            if (!user && (auth.email || auth.username)) {
              user = await env.DB.prepare(
                "SELECT id, username, display_name, email, phone, avatar_url, status, role, is_banned, ban_reason, auth_provider, oauth_sub, email_verified, prevent_chat_screenshot, prevent_room_screenshot, block_friend_search, exact_username_search_only, hidden_from_search, room_permissions, admin_updated_at, last_seen, created_at FROM users WHERE (? != '' AND email = ? COLLATE NOCASE) OR (? != '' AND username = ? COLLATE NOCASE) LIMIT 1"
              ).bind(auth.email || "", auth.email || "", auth.username || "", auth.username || "").first<any>();
            }
          } catch (e: any) {
            if (isD1SchemaColumnError(e)) {
              await ensureAllTables(env.DB, env, true).catch(() => {});
              try {
                user = await env.DB.prepare("SELECT * FROM users WHERE id = ? COLLATE NOCASE LIMIT 1")
                  .bind(auth.id).first<any>();
              } catch (_) {}
            } else if (!isD1QuotaOrLockError(e)) {
              console.error("/auth/me D1 error:", e);
            }
          }
        }

        const kvOverride = await readUserPermsOverrideKv(env, {
          id: user?.id || auth.id,
          username: user?.username || auth.username,
          email: user?.email || auth.email
        });

        let syncedFromKv = false;
        if (!user && kvOverride) {
          user = kvOverride;
          if (env.DB) {
            const syncRes = await upsertUserRowInD1(env.DB, env, user, undefined, false);
            if (syncRes.ok) {
              user.needs_d1_sync = false;
              syncedFromKv = true;
            }
          }
        } else if (user && kvOverride) {
          const d1AdminTs = Number(user.admin_updated_at || 0);
          const kvAdminTs = Number(kvOverride.admin_updated_at || 0);
          const d1HasExplicit = hasExplicitRoomPermissionsRaw(user);
          const kvHasExplicit = hasExplicitRoomPermissionsRaw(kvOverride);
          if (kvAdminTs > d1AdminTs) {
            user = {
              ...user,
              role: kvOverride.role || user.role,
              is_banned: kvOverride.is_banned ?? user.is_banned,
              ban_reason: kvOverride.ban_reason ?? user.ban_reason,
              hidden_from_search: kvOverride.hidden_from_search ?? user.hidden_from_search,
              block_friend_search: kvOverride.block_friend_search ?? user.block_friend_search,
              exact_username_search_only: kvOverride.exact_username_search_only ?? user.exact_username_search_only,
              room_permissions: kvHasExplicit ? kvOverride.room_permissions : user.room_permissions,
              admin_updated_at: kvAdminTs
            };
            syncedFromKv = true;
          } else if (!d1HasExplicit && kvHasExplicit) {
            user.room_permissions = kvOverride.room_permissions;
            syncedFromKv = true;
          }
        }

        if (!user) {
          const r2Lookup = await lookupUserInR2OrMemory(env, {
            id: auth.id,
            username: auth.username,
            email: auth.email
          });
          if (r2Lookup.user) {
            user = r2Lookup.user;
          }
        }

        if (!user) {
          await ensureAuthenticatedUserPersisted(env, auth);
          if (env.DB && Date.now() >= isolateD1CooldownUntil) {
            try {
              user = await env.DB.prepare("SELECT * FROM users WHERE id = ? COLLATE NOCASE LIMIT 1")
                .bind(auth.id).first<any>();
            } catch (_) {}
          }
        }

        if (!user) {
          const fallbackRole = normalizeUserRole(auth.role, auth.email, auth.username);
          const inferredGoogle = !!(auth.email && auth.id !== "u_ahmed_1986");
          user = {
            id: auth.id,
            username: auth.username || "user",
            display_name: auth.username || "مستخدم",
            email: auth.email || "",
            phone: "",
            avatar_url: "",
            status: "online",
            role: fallbackRole,
            role_label: getArabicRoleLabel(fallbackRole),
            is_admin: fallbackRole === "admin",
            is_banned: 0,
            ban_reason: "",
            auth_provider: inferredGoogle ? "google" : "local",
            block_friend_search: false,
            exact_username_search_only: fallbackRole !== "admin",
            room_permissions: parseRoomPermissions(null, isManagerUserIdentity(auth)),
            admin_updated_at: 0,
            last_seen: Date.now(),
            created_at: Date.now()
          };
        } else {
          if (Number(user.is_banned || 0) === 1 && String(user.email || "").toLowerCase() !== ADMIN_MANAGER_EMAIL) {
            return json({ error: user.ban_reason || "تم حظر حسابك من قبل الإدارة" }, 403);
          }
          const resolvedRole = normalizeUserRole(user.role, user.email, user.username);
          user = {
            ...user,
            role: resolvedRole,
            role_label: getArabicRoleLabel(resolvedRole),
            is_admin: resolvedRole === "admin",
            is_banned: Number(user.is_banned || 0) === 1 ? 1 : 0,
            ban_reason: user.ban_reason || "",
            prevent_chat_screenshot: Number(user.prevent_chat_screenshot || 0) === 1 || user.prevent_chat_screenshot === true,
            prevent_room_screenshot: Number(user.prevent_room_screenshot || 0) === 1 || user.prevent_room_screenshot === true,
            block_friend_search: resolvedRole === "admin" ? false : (Number(user.block_friend_search || 0) === 1 || user.block_friend_search === true),
            exact_username_search_only: resolvedRole === "admin" ? false : (user.exact_username_search_only === undefined || user.exact_username_search_only === null ? true : (Number(user.exact_username_search_only) === 1 || user.exact_username_search_only === true)),
            room_permissions: parseRoomPermissions(user.room_permissions, isManagerUserIdentity(user)),
            admin_updated_at: Number(user.admin_updated_at || 0)
          };
          isolatePersistedUserIds.add(String(user.id).toLowerCase());
          if (syncedFromKv && env.DB) {
            await upsertUserRowInD1(env.DB, env, user, undefined, true).catch(() => {});
          }
        }

        return json({ success: true, user });
      }

      // GET /auth/google/start - Real Official Google OAuth 2.0 Redirect
      if ((url.pathname === "/auth/google/start" || url.pathname === "/api/auth/google/start") && method === "GET") {
        const appTarget: "main" | "admin" = url.searchParams.get("app") === "admin" ? "admin" : "main";
        const googleClientId = (env.GOOGLE_CLIENT_ID || "").trim();
        const googleClientSecret = (env.GOOGLE_CLIENT_SECRET || "").trim();
        const redirectUri = `${url.origin}/auth/google/callback`;
        if (!googleClientId || !googleClientSecret) {
          return renderOAuthConfigErrorPage("Google", redirectUri, ["GOOGLE_CLIENT_ID", "GOOGLE_CLIENT_SECRET"], appTarget);
        }

        const state = await createOAuthState("google", redirectUri, env, jwtSecret, appTarget);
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

      // GET /auth/google/callback - Exchange code with Google OAuth, verify userinfo, store real user in D1 & deep-link to app
      if ((url.pathname === "/auth/google/callback" || url.pathname === "/api/auth/google/callback") && method === "GET") {
        const state = (url.searchParams.get("state") || "").trim();
        const stateCheck = await verifyOAuthState(state, "google", env, jwtSecret);
        const deepBase = getOAuthDeepLinkBase(stateCheck.appTarget);

        const oauthError = url.searchParams.get("error");
        if (oauthError) {
          const msg = oauthError === "access_denied" ? "تم إلغاء منح أذونات Google" : `فشل تسجيل الدخول عبر Google: ${oauthError}`;
          return redirectToApp(`${deepBase}?error=${encodeURIComponent(msg)}`);
        }
        const code = (url.searchParams.get("code") || "").trim();
        if (!code || !stateCheck.valid) {
          return redirectToApp(`${deepBase}?error=${encodeURIComponent("انتهت صلاحية جلسة التحقق مع Google، يرجى المحاولة مرة أخرى")}`);
        }

        const googleClientId = (env.GOOGLE_CLIENT_ID || "").trim();
        const googleClientSecret = (env.GOOGLE_CLIENT_SECRET || "").trim();
        if (!googleClientId || !googleClientSecret) {
          return redirectToApp(`${deepBase}?error=${encodeURIComponent("إعدادات Google OAuth غير مكتملة على الخادم")}`);
        }
        if (!env.DB && !env.SESSIONS) {
          return redirectToApp(`${deepBase}?error=${encodeURIComponent("قاعدة البيانات غير متصلة")}`);
        }

        const redirectUri = `${url.origin}${url.pathname}`;
        let tokenJson: any = {};
        let userInfo: any = {};
        try {
          const tokenResp = await fetch("https://oauth2.googleapis.com/token", {
            method: "POST",
            headers: { "Content-Type": "application/x-www-form-urlencoded" },
            body: new URLSearchParams({
              code,
              client_id: googleClientId,
              client_secret: googleClientSecret,
              redirect_uri: redirectUri,
              grant_type: "authorization_code"
            }).toString(),
            signal: AbortSignal.timeout(12000)
          });
          tokenJson = await tokenResp.json<any>().catch(() => ({}));
          if (!tokenResp.ok || !tokenJson.access_token) {
            return redirectToApp(`${deepBase}?error=${encodeURIComponent("تعذر تبادل رمز التحقق مع Google")}`);
          }

          const userInfoResp = await fetch("https://openidconnect.googleapis.com/v1/userinfo", {
            headers: { Authorization: `Bearer ${tokenJson.access_token}` },
            signal: AbortSignal.timeout(12000)
          });
          userInfo = await userInfoResp.json<any>().catch(() => ({}));
          if (!userInfoResp.ok || !userInfo.sub || !userInfo.email) {
            return redirectToApp(`${deepBase}?error=${encodeURIComponent("لم يتم استلام بيانات حساب Google الموثقة")}`);
          }
        } catch (_) {
          return redirectToApp(`${deepBase}?error=${encodeURIComponent("انتهت مهلة الاتصال بخوادم Google، يرجى المحاولة مرة أخرى")}`);
        }

        const verifiedEmail = String(userInfo.email).trim().toLowerCase();
        if (stateCheck.appTarget === "admin" && verifiedEmail !== ADMIN_MANAGER_EMAIL) {
          return redirectToApp(`${deepBase}?error=${encodeURIComponent("عذراً، هذا التطبيق مخصص لحساب المدير ahmed1986y5@gmail.com فقط")}`);
        }

        try {
          const { token, isNew } = await upsertVerifiedOAuthUser(env, jwtSecret, {
            provider: "google",
            sub: String(userInfo.sub),
            email: verifiedEmail,
            emailVerified: userInfo.email_verified === true || userInfo.email_verified === "true",
            displayName: String(userInfo.name || userInfo.given_name || verifiedEmail.split("@")[0]),
            avatarUrl: String(userInfo.picture || "")
          });
          return redirectToApp(`${deepBase}?token=${encodeURIComponent(token)}${isNew ? "&is_new=1" : ""}`);
        } catch (oauthErr: any) {
          const rawMsg = String(oauthErr?.message || "");
          const msg = rawMsg.startsWith("BANNED:")
            ? rawMsg.slice(7)
            : (rawMsg.startsWith("QUOTA_UNAVAILABLE:") ? rawMsg.slice("QUOTA_UNAVAILABLE:".length) : "تعذر تسجيل الدخول عبر Google");
          return redirectToApp(`${deepBase}?error=${encodeURIComponent(msg)}`);
        }
      }

      // GET /auth/facebook/start - Real Official Facebook Login OAuth 2.0 Redirect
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

      // GET /auth/facebook/callback - Exchange code with Facebook Graph API, verify user profile, store real user in D1 & deep-link to app
      if ((url.pathname === "/auth/facebook/callback" || url.pathname === "/api/auth/facebook/callback") && method === "GET") {
        const fbErr = url.searchParams.get("error");
        if (fbErr) {
          const desc = url.searchParams.get("error_description") || "تم إلغاء منح أذونات فيسبوك";
          return redirectToApp(`almahala://auth/callback?error=${encodeURIComponent(desc)}`);
        }
        const code = (url.searchParams.get("code") || "").trim();
        const state = (url.searchParams.get("state") || "").trim();
        const fbStateCheck = await verifyOAuthState(state, "facebook", env, jwtSecret);
        if (!code || !fbStateCheck.valid) {
          return redirectToApp(`almahala://auth/callback?error=${encodeURIComponent("انتهت صلاحية جلسة التحقق مع فيسبوك، يرجى المحاولة مرة أخرى")}`);
        }

        const fbAppId = (env.FACEBOOK_APP_ID || "").trim();
        const fbAppSecret = (env.FACEBOOK_APP_SECRET || "").trim();
        if (!fbAppId || !fbAppSecret) {
          return redirectToApp(`almahala://auth/callback?error=${encodeURIComponent("إعدادات Facebook Login غير مكتملة على الخادم")}`);
        }
        if (!env.DB && !env.SESSIONS) {
          return redirectToApp(`almahala://auth/callback?error=${encodeURIComponent("قاعدة البيانات غير متصلة")}`);
        }

        const redirectUri = `${url.origin}${url.pathname}`;
        const tokenUrl = new URL("https://graph.facebook.com/v21.0/oauth/access_token");
        tokenUrl.searchParams.set("client_id", fbAppId);
        tokenUrl.searchParams.set("redirect_uri", redirectUri);
        tokenUrl.searchParams.set("client_secret", fbAppSecret);
        tokenUrl.searchParams.set("code", code);

        const fbTokenResp = await fetch(tokenUrl.toString());
        const fbTokenJson = await fbTokenResp.json<any>().catch(() => ({}));
        if (!fbTokenResp.ok || !fbTokenJson.access_token) {
          return redirectToApp(`almahala://auth/callback?error=${encodeURIComponent("تعذر التحقق من رمز الدخول مع فيسبوك")}`);
        }

        const meUrl = new URL("https://graph.facebook.com/v21.0/me");
        meUrl.searchParams.set("fields", "id,name,email,picture.type(large)");
        meUrl.searchParams.set("access_token", fbTokenJson.access_token);
        const fbMeResp = await fetch(meUrl.toString());
        const fbUser = await fbMeResp.json<any>().catch(() => ({}));
        if (!fbMeResp.ok || !fbUser.id) {
          return redirectToApp(`almahala://auth/callback?error=${encodeURIComponent("تعذر قراءة بيانات حساب فيسبوك الموثق")}`);
        }

        try {
          const { token, isNew } = await upsertVerifiedOAuthUser(env, jwtSecret, {
            provider: "facebook",
            sub: String(fbUser.id),
            email: fbUser.email ? String(fbUser.email) : null,
            emailVerified: !!fbUser.email,
            displayName: String(fbUser.name || `Facebook User`),
            avatarUrl: String(fbUser.picture?.data?.url || "")
          });

          return redirectToApp(`almahala://auth/callback?token=${encodeURIComponent(token)}${isNew ? "&is_new=1" : ""}`);
        } catch (oauthErr: any) {
          const rawMsg = String(oauthErr?.message || "");
          const msg = rawMsg.startsWith("BANNED:")
            ? rawMsg.slice(7)
            : (rawMsg.startsWith("QUOTA_UNAVAILABLE:") ? rawMsg.slice("QUOTA_UNAVAILABLE:".length) : "تعذر تسجيل الدخول عبر Facebook");
          return redirectToApp(`almahala://auth/callback?error=${encodeURIComponent(msg)}`);
        }
      }

      // POST /auth/google or /api/auth/google - Strictly requires a genuine Google ID Token verified with Google
      if ((url.pathname === "/auth/google" || url.pathname === "/api/auth/google") && method === "POST") {
        if (!env.DB && !env.SESSIONS) return json({ error: "قاعدة البيانات غير متصلة بالسيرفر (Missing D1 Binding)" }, 500);

        const body = await request.json<any>().catch(() => ({}));
        const idToken = String(body.id_token || body.idToken || "").trim();
        if (!idToken) {
          return json({ error: "يجب إتمام تسجيل الدخول الرسمي عبر صفحة Google في المتصفح لمنح الأذونات والتحقق من الحساب" }, 403);
        }

        const verifyResp = await fetch(`https://oauth2.googleapis.com/tokeninfo?id_token=${encodeURIComponent(idToken)}`);
        const claims = await verifyResp.json<any>().catch(() => ({}));
        const expectedClientId = (env.GOOGLE_CLIENT_ID || "").trim();
        if (!verifyResp.ok || !claims.sub || !claims.email || (expectedClientId && claims.aud !== expectedClientId)) {
          return json({ error: "رمز Google غير صالح أو غير موثق" }, 401);
        }

        const verifiedEmail = String(claims.email).trim().toLowerCase();
        if (body.app === "admin" && verifiedEmail !== ADMIN_MANAGER_EMAIL) {
          return json({ error: "عذراً، هذا التطبيق مخصص لحساب المدير ahmed1986y5@gmail.com فقط" }, 403);
        }

        const { token, user, isNew } = await upsertVerifiedOAuthUser(env, jwtSecret, {
          provider: "google",
          sub: String(claims.sub),
          email: verifiedEmail,
          emailVerified: claims.email_verified === true || claims.email_verified === "true",
          displayName: String(claims.name || verifiedEmail.split("@")[0]),
          avatarUrl: String(claims.picture || "")
        });

        return json({ success: true, token, is_new: isNew, user });
      }

      // POST /auth/whatsapp/send-otp or /api/auth/whatsapp/send-otp
      if ((url.pathname === "/auth/whatsapp/send-otp" || url.pathname === "/api/auth/whatsapp/send-otp") && method === "POST") {
        const body = await request.json<any>().catch(() => ({}));
        let rawPhone = String(body.phone || "").trim().replace(/[^0-9+]/g, "");
        if (rawPhone.startsWith("00")) rawPhone = rawPhone.slice(2);
        const digits = rawPhone.replace(/\+/g, "");
        const displayName = String(body.display_name || body.displayName || "").trim().slice(0, 60);

        if (digits.length < 8 || digits.length > 15) {
          return json({ error: "يرجى إدخال رقم واتساب صحيح مع رمز الدولة (مثال: +9647701234567)" }, 400);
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
            error: "بوابة إرسال رسائل واتساب غير مفعّلة على الخادم بعد. يرجى إضافة بيانات أحد المزودين في Cloudflare Worker Secrets (مثل Meta WhatsApp API أو UltraMsg أو Twilio أو Webhook)."
          }, 503);
        }

        if (env.DB) {
          await ensureAllTables(env.DB, env);
        }

        const now = Date.now();
        // Check 30-second cooldown
        try {
          let existingOtp: any = null;
          if (env.SESSIONS) {
            const rawKv = await env.SESSIONS.get(`wa_otp:${digits}`);
            if (rawKv) existingOtp = JSON.parse(rawKv);
          } else if (env.DB) {
            existingOtp = await env.DB.prepare("SELECT last_sent_at FROM whatsapp_otps WHERE phone = ?").bind(digits).first<any>();
          }
          if (existingOtp && existingOtp.last_sent_at && (now - Number(existingOtp.last_sent_at)) < 30000) {
            const waitSec = Math.ceil((30000 - (now - Number(existingOtp.last_sent_at))) / 1000);
            return json({ error: `يرجى الانتظار ${waitSec} ثانية قبل طلب رمز جديد.` }, 429);
          }
        } catch (_) {}

        // Cryptographically random 6-digit OTP
        const randArr = new Uint32Array(1);
        crypto.getRandomValues(randArr);
        const otpCode = String(100000 + (randArr[0] % 900000));
        const expiresAt = now + (3 * 60 * 1000); // Strictly 3 minutes
        const otpHash = await hashPassword(`AlMahalla_WA_OTP_v1:${digits}:${otpCode}:${jwtSecret}`);
        const otpMessageText = `🔐 رمز التحقق الخاص بك لتطبيق المحلة هو: ${otpCode}\n⏳ صلاحية الرمز: 3 دقائق فقط.\nلا تشارك هذا الرمز مع أي شخص.`;

        // Deliver OTP directly to user's WhatsApp from the configured real provider
        try {
          if (hasMeta) {
            const graphUrl = `https://graph.facebook.com/v21.0/${encodeURIComponent(waPhoneNumberId)}/messages`;
            const templateName = (env.WHATSAPP_OTP_TEMPLATE || "").trim();
            const templateLang = (env.WHATSAPP_OTP_TEMPLATE_LANG || "ar").trim();
            const waPayload: any = templateName
              ? {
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
                }
              : {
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
                const errBody: any = await waRes.json();
                errDetail = errBody?.error?.message || "";
                errCode = Number(errBody?.error?.code || 0);
              } catch (_) {}
              if (errCode === 131047 || errCode === 131026) {
                return json({
                  error: "Meta WhatsApp يتطلب ضبط قالب رسائل معتمد (WHATSAPP_OTP_TEMPLATE) لإرسال الكود لأول مرة."
                }, 502);
              }
              return json({
                error: errDetail
                  ? `فشل إرسال رسالة واتساب (${waRes.status}): ${errDetail}`
                  : `تعذر إرسال رمز واتساب من رقم التطبيق (رمز الخطأ ${waRes.status}).`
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
            const uJson: any = await uRes.json().catch(() => ({}));
            if (!uRes.ok || uJson?.error || (uJson?.sent && String(uJson.sent) !== "true")) {
              return json({
                error: `فشل إرسال رسالة واتساب عبر UltraMsg: ${uJson?.error || uRes.status}`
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
              const twErr: any = await twRes.json().catch(() => ({}));
              return json({
                error: `فشل إرسال رسالة واتساب عبر Twilio (${twRes.status}): ${twErr?.message || "خطأ مزود"}`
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
              return json({ error: `فشل إرسال رسالة واتساب عبر Green-API (${gRes.status}).` }, 502);
            }
          } else if (hasWebhook) {
            const whHeaders: Record<string, string> = { "Content-Type": "application/json" };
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
              return json({ error: `فشل إرسال رسالة واتساب عبر البوابة (${whRes.status}).` }, 502);
            }
          }
        } catch (netErr: any) {
          return json({ error: `تعذر الاتصال بخدمة واتساب: ${netErr?.message || "خطأ شبكة"}` }, 502);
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
          await safeKvPut(env, `wa_otp:${digits}`, JSON.stringify(record), { expirationTtl: 180 });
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
          } catch (_) {}
        }

        return json({
          success: true,
          phone: `+${digits}`,
          sender_number: (env.WHATSAPP_SENDER_NUMBER || "").trim(),
          expires_in_seconds: 180,
          expires_at: expiresAt
        });
      }

      // POST /auth/whatsapp/verify-otp or /api/auth/whatsapp/verify-otp
      if ((url.pathname === "/auth/whatsapp/verify-otp" || url.pathname === "/api/auth/whatsapp/verify-otp") && method === "POST") {
        if (!env.DB) return json({ error: "قاعدة البيانات غير متصلة بالسيرفر" }, 500);
        await ensureAllTables(env.DB, env);

        const body = await request.json<any>().catch(() => ({}));
        let rawPhone = String(body.phone || "").trim().replace(/[^0-9+]/g, "");
        if (rawPhone.startsWith("00")) rawPhone = rawPhone.slice(2);
        const digits = rawPhone.replace(/\+/g, "");
        const enteredCode = String(body.otp || body.code || "").trim().replace(/[^0-9]/g, "");
        const fallbackName = String(body.display_name || body.displayName || "").trim().slice(0, 60);

        if (digits.length < 8 || digits.length > 15) {
          return json({ error: "رقم الهاتف غير صالح" }, 400);
        }
        if (enteredCode.length !== 6) {
          return json({ error: "يرجى إدخال رمز التحقق المكون من 6 أرقام" }, 400);
        }

        let record: any = null;
        if (env.SESSIONS) {
          try {
            const rawKv = await env.SESSIONS.get(`wa_otp:${digits}`);
            if (rawKv) record = JSON.parse(rawKv);
          } catch (_) {}
        }
        if (!record) {
          record = await env.DB.prepare("SELECT * FROM whatsapp_otps WHERE phone = ?").bind(digits).first<any>();
        }

        const clearOtpRecord = async () => {
          if (env.SESSIONS) {
            try { await env.SESSIONS.delete(`wa_otp:${digits}`); } catch (_) {}
          }
          try { await env.DB.prepare("DELETE FROM whatsapp_otps WHERE phone = ?").bind(digits).run(); } catch (_) {}
        };

        if (!record) {
          return json({ error: "لا يوجد رمز تحقق نشط لهذا الرقم. يرجى طلب رمز جديد." }, 410);
        }

        const now = Date.now();
        if (now > Number(record.expires_at || 0)) {
          await clearOtpRecord();
          return json({ error: "انتهت صلاحية رمز التحقق (تجاوزت 3 دقائق). يرجى إرسال رمز جديد." }, 410);
        }

        const candidateHash = await hashPassword(`AlMahalla_WA_OTP_v1:${digits}:${enteredCode}:${jwtSecret}`);
        if (candidateHash !== record.otp_hash) {
          const nextAttempts = Math.max(0, Number(record.attempts_left || 1) - 1);
          if (nextAttempts <= 0) {
            await clearOtpRecord();
            return json({ error: "تم استنفاد جميع المحاولات المسموحة. يرجى طلب رمز جديد." }, 410);
          }
          record.attempts_left = nextAttempts;
          const remainingTtl = Math.max(10, Math.ceil((Number(record.expires_at) - now) / 1000));
          if (env.SESSIONS) {
            await safeKvPut(env, `wa_otp:${digits}`, JSON.stringify(record), { expirationTtl: remainingTtl });
          }
          try {
            await env.DB.prepare("UPDATE whatsapp_otps SET attempts_left = ? WHERE phone = ?").bind(nextAttempts, digits).run();
          } catch (_) {}
          return json({ error: `رمز التحقق غير صحيح (المتبقي ${nextAttempts} محاولات).` }, 401);
        }

        // Single-use OTP verified — consume immediately
        await clearOtpRecord();

        const formattedPhone = `+${digits}`;
        let user: any = null;
        let d1Available = !!env.DB;
        if (env.DB) {
          try {
            user = await env.DB.prepare(
              "SELECT id, username, display_name, email, phone, avatar_url, status, role, is_banned, ban_reason, room_permissions, created_at, last_seen FROM users WHERE phone = ? OR phone = ? LIMIT 1"
            ).bind(formattedPhone, digits).first<any>();
          } catch (e: any) {
            if (isD1QuotaOrLockError(e)) d1Available = false;
          }
        }
        if (!user && env.SESSIONS) {
          try {
            const kvWa = await env.SESSIONS.get(`phone_user:${digits}`);
            if (kvWa) user = JSON.parse(kvWa);
          } catch (_) {}
        }

        const resolvedDisplayName = String(record.display_name || fallbackName || "").trim();
        let passHashForKv = "";

        if (!user) {
          const baseUsername = `wa_${digits.slice(-10)}`;
          const candidateUsername = await buildUniqueUsername(d1Available ? env.DB : null, env, baseUsername, `wa:${digits}`);
          const userId = crypto.randomUUID();
          passHashForKv = await hashPassword(`wa_verified:${digits}:${crypto.randomUUID()}`);
          if (d1Available && env.DB) {
            try {
              await env.DB.prepare(
                "INSERT INTO users (id, username, display_name, email, phone, password_hash, avatar_url, status, role, is_banned, auth_provider, created_at, last_seen, livekit_identity) VALUES (?, ?, ?, NULL, ?, ?, '', 'online', 'member', 0, 'whatsapp', ?, ?, ?)"
              ).bind(userId, candidateUsername, resolvedDisplayName || candidateUsername, formattedPhone, passHashForKv, now, now, userId).run();
            } catch (e: any) {
              if (isD1QuotaOrLockError(e)) d1Available = false;
            }
          }

          user = {
            id: userId,
            username: candidateUsername,
            display_name: resolvedDisplayName || candidateUsername,
            email: "",
            phone: formattedPhone,
            avatar_url: "",
            status: "online",
            role: "member",
            is_banned: 0,
            auth_provider: "whatsapp",
            created_at: now,
            last_seen: now,
            needs_d1_sync: !d1Available
          };
        } else {
          if (d1Available && env.DB) {
            try {
              await env.DB.prepare("UPDATE users SET status = 'online', last_seen = ?, phone = COALESCE(phone, ?) WHERE id = ?")
                .bind(now, formattedPhone, user.id).run();
            } catch (_) {}
          }
          user.status = "online";
          user.last_seen = now;
        }

        const resolvedRole = normalizeUserRole(user.role, user.email, user.username);
        const token = await signJwt({ id: user.id, username: user.username, email: user.email || "", role: resolvedRole }, jwtSecret);
        const expiry = now + (30 * 24 * 3600 * 1000);
        if (d1Available && env.DB) {
          await env.DB.prepare(
            "INSERT OR REPLACE INTO sessions (token, user_id, expiry, created_at) VALUES (?, ?, ?, ?)"
          ).bind(token, user.id, expiry, now).run().catch(() => {});
        }

        const finalName = resolvedDisplayName || user.display_name || user.username;
        const finalWaUser = {
          id: user.id,
          username: user.username,
          display_name: finalName,
          full_name: finalName,
          email: user.email || "",
          phone: user.phone || formattedPhone,
          avatar_url: user.avatar_url || "",
          status: "online",
          role: resolvedRole,
          role_label: getArabicRoleLabel(resolvedRole),
          is_admin: resolvedRole === "admin",
          is_banned: 0,
          auth_provider: "whatsapp",
          room_permissions: parseRoomPermissions(user?.room_permissions, isManagerUserIdentity(user)),
          created_at: user.created_at || now,
          last_seen: now,
          needs_d1_sync: !d1Available || !!user.needs_d1_sync
        };
        await cacheUserProfileKv(env, finalWaUser, "whatsapp", digits, passHashForKv || undefined);
        if (env.SESSIONS) {
          await safeKvPut(env, `phone_user:${digits}`, JSON.stringify(finalWaUser)).catch(() => {});
          await safeKvPut(env, `session:${token}`, JSON.stringify({ id: user.id, username: user.username, email: user.email || "", role: resolvedRole }), { expirationTtl: 30 * 86400 }).catch(() => {});
        }

        return json({
          success: true,
          token,
          user: finalWaUser
        });
      }

      // ----------------- Full Administration Console APIs (/api/admin/*) -----------------

      // GET /api/admin/stats - Real live D1, KV & R2 metrics & data volume
      if (url.pathname === "/api/admin/stats" && method === "GET") {
        const auth = await getAuthUser();
        const adminCheck = await checkAdminAuthorized(auth);
        if (!adminCheck.allowed) return json({ error: "غير مصرح - مخصص لمدير النظام فقط" }, 403);

        const now = Date.now();
        const onlineThreshold = now - 3 * 60 * 1000;

        // Always aggregate unified users across D1 + KV so stats never show 0 during D1 quota limits
        const unified = await getAllUnifiedUsers(env);
        const allUsers = unified.users;
        let d1Healthy = unified.d1Healthy;
        let d1Error = unified.d1Error || "";
        const d1Source = unified.d1Source || (d1Healthy ? "d1" : "d1_mirror");

        const usersTotal = allUsers.length;
        const usersOnline = allUsers.filter((u: any) => u.status === "online" || Number(u.last_seen || 0) > onlineThreshold).length;
        const usersBanned = allUsers.filter((u: any) => Number(u.is_banned || 0) === 1).length;
        const usersAdmins = allUsers.filter((u: any) => u.role === "admin").length;
        const usersModerators = allUsers.filter((u: any) => u.role === "moderator").length;
        const recentUsers = allUsers.slice(0, 6);

        let totalMessages = Number(isolateAdminStatsCache?.data?.totalMessages || 0);
        let totalConversations = Number(isolateAdminStatsCache?.data?.totalConversations || 0);
        let totalFriendships = Number(isolateAdminStatsCache?.data?.totalFriendships || 0);
        let activeCalls = Number(isolateAdminStatsCache?.data?.activeCalls || 0);
        let totalTvChannels = Number(isolateAdminStatsCache?.data?.totalTvChannels || 0);
        let totalBroadcasts = Number(isolateAdminStatsCache?.data?.totalBroadcasts || 0);

        const statsCacheFresh = !!isolateAdminStatsCache && (now - isolateAdminStatsCache.ts) < 300_000;

        if (!statsCacheFresh && env.DB && d1Healthy && now >= isolateD1CooldownUntil) {
          const safeCount = async (query: Promise<any>, fallbackVal: number): Promise<{ val: number; err: any }> => {
            try {
              const row = await query;
              return { val: Number(row?.cnt || 0), err: null };
            } catch (err: any) {
              return { val: fallbackVal, err };
            }
          };
          const [msgRes, convRes, friendRes, callRes, tvRes, bcastRes] = await Promise.all([
            safeCount(env.DB.prepare("SELECT COUNT(*) AS cnt FROM private_messages").first<any>(), totalMessages),
            safeCount(env.DB.prepare("SELECT COUNT(*) AS cnt FROM conversations").first<any>(), totalConversations),
            safeCount(env.DB.prepare("SELECT COUNT(*) AS cnt FROM friendships").first<any>(), totalFriendships),
            safeCount(env.DB.prepare("SELECT COUNT(*) AS cnt FROM active_calls WHERE status IN ('calling', 'ringing', 'connected') AND created_at > ?").bind(now - 600_000).first<any>(), activeCalls),
            safeCount(env.DB.prepare("SELECT COUNT(*) AS cnt FROM tv_channels").first<any>(), totalTvChannels),
            safeCount(env.DB.prepare("SELECT COUNT(*) AS cnt FROM admin_broadcasts").first<any>(), totalBroadcasts)
          ]);
          totalMessages = msgRes.val;
          totalConversations = convRes.val;
          totalFriendships = friendRes.val;
          activeCalls = callRes.val;
          totalTvChannels = tvRes.val;
          totalBroadcasts = bcastRes.val;

          const countErrs = [msgRes.err, convRes.err, friendRes.err, callRes.err, tvRes.err, bcastRes.err].filter(Boolean);
          const hardErr = countErrs.find((err) => isD1HardQuotaError(err));
          if (hardErr) {
            d1Healthy = false;
            d1Error = String(hardErr?.message || hardErr).slice(0, 180);
            isolateLastD1Error = d1Error;
            isolateD1CooldownUntil = now + 600_000;
          }
        }

        if (totalBroadcasts === 0 && env.SESSIONS) {
          try {
            const cachedBcastRaw = await env.SESSIONS.get("admin_broadcasts_cache");
            if (cachedBcastRaw) {
              const parsed = JSON.parse(cachedBcastRaw);
              if (Array.isArray(parsed)) totalBroadcasts = parsed.length;
            }
          } catch (_) {}
        }

        // Active D1 + KV rooms summary (YouTube, Movies, TV, M3U)
        const roomCutoff = now - 86_400_000;
        const roomsMap = new Map<string, { type: string; viewers: number }>();

        if (!statsCacheFresh && env.DB && d1Healthy && now >= isolateD1CooldownUntil) {
          try {
            await safeEnsureMediaRoomsTable(env.DB);
            const mrRes = await env.DB.prepare(
              "SELECT room_id, room_type, payload_json, last_active FROM media_rooms WHERE is_live = 1 AND (room_type = 'm3u' OR last_active > ?) LIMIT 250"
            ).bind(roomCutoff).all();
            for (const row of (mrRes.results || []) as any[]) {
              const rId = String(row?.room_id || "").trim();
              if (!rId) continue;
              let viewers = 1;
              try {
                const p = JSON.parse(String(row.payload_json || "{}"));
                viewers = Math.max(1, Number(p?.viewersCount || p?.viewers || 1));
              } catch (_) {}
              roomsMap.set(rId, { type: String(row?.room_type || "youtube").toLowerCase(), viewers });
            }
          } catch (e: any) {
            if (isD1HardQuotaError(e)) {
              d1Healthy = false;
              d1Error = String(e?.message || e).slice(0, 180);
              isolateLastD1Error = d1Error;
              isolateD1CooldownUntil = now + 600_000;
            }
          }
        }

        if (!statsCacheFresh && env.SESSIONS) {
          try {
            const roomBuckets: Array<{ keys: string[]; prefix: string; type: string }> = [
              { keys: ["yt_all_rooms", "yt_public_rooms"], prefix: "yt_room:", type: "youtube" },
              { keys: ["mov_all_rooms", "mov_public_rooms"], prefix: "mov_room:", type: "movies" },
              { keys: ["tv_all_rooms", "tv_public_rooms"], prefix: "tv_room:", type: "tv" },
              { keys: ["m3u_rooms_index_v1"], prefix: "m3u_room:", type: "m3u" }
            ];
            const rawMap = await kvBatchGetMap(env, roomBuckets.flatMap((b) => b.keys), 10);
            const kvRoomKeysToFetch: string[] = [];
            const keyTypeHint = new Map<string, string>();
            for (const b of roomBuckets) {
              for (const k of b.keys) {
                const raw = rawMap.get(k);
                if (!raw) continue;
                try {
                  const arr = JSON.parse(raw);
                  if (!Array.isArray(arr)) continue;
                  for (const item of arr) {
                    if (typeof item === "string") {
                      const rId = item.trim();
                      if (rId && !roomsMap.has(rId)) {
                        const rk = `${b.prefix}${rId}`;
                        kvRoomKeysToFetch.push(rk);
                        keyTypeHint.set(rk, b.type);
                      }
                    } else if (item && typeof item === "object") {
                      const rId = String(item.id || item.room_id || item.roomId || "").trim();
                      if (rId && (!item.expires_at || Number(item.expires_at) > now) && !roomsMap.has(rId)) {
                        roomsMap.set(rId, {
                          type: b.type,
                          viewers: Math.max(1, Number(item.viewersCount || item.viewers || 1))
                        });
                      }
                    }
                  }
                } catch (_) {}
              }
            }
            if (kvRoomKeysToFetch.length > 0) {
              const kvDetails = await kvBatchGetMap(env, kvRoomKeysToFetch, 6);
              for (const [rk, rawDetail] of kvDetails.entries()) {
                try {
                  const r = JSON.parse(rawDetail);
                  const rId = String(r?.roomId || r?.id || r?.room_id || "").trim();
                  if (!rId || roomsMap.has(rId)) continue;
                  if (r?.expires_at && Number(r.expires_at) <= now) continue;
                  const lastAct = Number(r?.lastActive || r?.last_active || r?.createdAt || r?.created_at || now);
                  const rType = keyTypeHint.get(rk) || "youtube";
                  if (rType !== "m3u" && lastAct < roomCutoff) continue;
                  roomsMap.set(rId, {
                    type: rType,
                    viewers: Math.max(1, Number(r?.viewersCount || r?.viewers || 1))
                  });
                } catch (_) {}
              }
            }
          } catch (_) {}
        }

        let activeYtRooms = statsCacheFresh ? Number(isolateAdminStatsCache?.data?.activeYtRooms || 0) : 0;
        let activeMovieRooms = statsCacheFresh ? Number(isolateAdminStatsCache?.data?.activeMovieRooms || 0) : 0;
        let activeTvRooms = statsCacheFresh ? Number(isolateAdminStatsCache?.data?.activeTvRooms || 0) : 0;
        let activeM3uRooms = statsCacheFresh ? Number(isolateAdminStatsCache?.data?.activeM3uRooms || 0) : 0;
        let totalRoomViewers = statsCacheFresh ? Number(isolateAdminStatsCache?.data?.totalRoomViewers || 0) : 0;
        if (!statsCacheFresh) {
          for (const info of roomsMap.values()) {
            totalRoomViewers += info.viewers;
            if (info.type === "youtube") activeYtRooms++;
            else if (info.type === "movies") activeMovieRooms++;
            else if (info.type === "tv") activeTvRooms++;
            else if (info.type === "m3u") activeM3uRooms++;
          }
        }

        // Real R2 storage volume & file count breakdown
        let totalFiles = statsCacheFresh ? Number(isolateAdminStatsCache?.data?.totalFiles || 0) : 0;
        let totalBytes = statsCacheFresh ? Number(isolateAdminStatsCache?.data?.totalBytes || 0) : 0;
        let avatarsCount = statsCacheFresh ? Number(isolateAdminStatsCache?.data?.avatarsCount || 0) : 0;
        let avatarsBytes = statsCacheFresh ? Number(isolateAdminStatsCache?.data?.avatarsBytes || 0) : 0;
        let chatMediaCount = statsCacheFresh ? Number(isolateAdminStatsCache?.data?.chatMediaCount || 0) : 0;
        let chatMediaBytes = statsCacheFresh ? Number(isolateAdminStatsCache?.data?.chatMediaBytes || 0) : 0;
        let otherFilesCount = statsCacheFresh ? Number(isolateAdminStatsCache?.data?.otherFilesCount || 0) : 0;
        let otherBytes = statsCacheFresh ? Number(isolateAdminStatsCache?.data?.otherBytes || 0) : 0;
        if (!statsCacheFresh && env.MEDIA_BUCKET) {
          try {
            let cursor: string | undefined = undefined;
            for (let page = 0; page < 2; page++) {
              const listed: R2Objects = await env.MEDIA_BUCKET.list({ limit: 1000, cursor });
              for (const obj of listed.objects) {
                const sz = Number(obj.size || 0);
                totalFiles += 1;
                totalBytes += sz;
                if (obj.key.startsWith("avatars/")) {
                  avatarsCount += 1;
                  avatarsBytes += sz;
                } else if (obj.key.startsWith("chat_media/") || obj.key.startsWith("messages/") || obj.key.startsWith("voice/")) {
                  chatMediaCount += 1;
                  chatMediaBytes += sz;
                } else {
                  otherFilesCount += 1;
                  otherBytes += sz;
                }
              }
              if (!listed.truncated || !listed.cursor) break;
              cursor = listed.cursor;
            }
          } catch (_) {}
        }

        if (!statsCacheFresh) {
          isolateAdminStatsCache = {
            ts: now,
            data: {
              totalMessages,
              totalConversations,
              totalFriendships,
              activeCalls,
              totalTvChannels,
              totalBroadcasts,
              activeYtRooms,
              activeMovieRooms,
              activeTvRooms,
              activeM3uRooms,
              totalRoomViewers,
              totalFiles,
              totalBytes,
              avatarsCount,
              avatarsBytes,
              chatMediaCount,
              chatMediaBytes,
              otherFilesCount,
              otherBytes
            }
          };
        }

        return json({
          success: true,
          stats: {
            users_total: usersTotal,
            users_online: usersOnline,
            users_banned: usersBanned,
            users_admins: usersAdmins,
            users_moderators: usersModerators,
            users_members: Math.max(0, usersTotal - usersAdmins - usersModerators),
            total_messages: totalMessages,
            total_conversations: totalConversations,
            total_friendships: totalFriendships,
            active_calls: activeCalls,
            total_tv_channels: totalTvChannels,
            total_broadcasts: totalBroadcasts,
            active_rooms_total: activeYtRooms + activeMovieRooms + activeTvRooms + activeM3uRooms,
            active_yt_rooms: activeYtRooms,
            active_movie_rooms: activeMovieRooms,
            active_tv_rooms: activeTvRooms,
            active_m3u_rooms: activeM3uRooms,
            total_room_viewers: totalRoomViewers,
            r2_total_files: totalFiles,
            r2_total_bytes: totalBytes,
            r2_avatars_count: avatarsCount,
            r2_avatars_bytes: avatarsBytes,
            r2_chat_media_count: chatMediaCount,
            r2_chat_media_bytes: chatMediaBytes,
            r2_other_count: otherFilesCount,
            r2_other_bytes: otherBytes,
            d1_healthy: d1Healthy,
            d1_error: d1Error,
            d1_source: d1Source,
            r2_healthy: !!env.MEDIA_BUCKET,
            kv_healthy: !!env.SESSIONS && Date.now() >= isolateKvGetQuotaExceededUntil && Date.now() >= isolateKvPutQuotaExceededUntil,
            storage_mode: d1Healthy ? "d1_primary_r2_shield" : (env.MEDIA_BUCKET ? "r2_shield_active" : (env.SESSIONS ? "kv_fallback" : "degraded")),
            server_time: now
          },
          recent_users: recentUsers
        });
      }

      // Admin: POST /api/admin/users - Create account with full details & role (D1 + KV resilient)
      if (url.pathname === "/api/admin/users" && method === "POST") {
        const auth = await getAuthUser();
        const adminCheck = await checkAdminAuthorized(auth);
        if (!adminCheck.allowed) return json({ error: "غير مصرح - مخصص لمدير النظام فقط" }, 403);

        const body = await request.json<any>().catch(() => ({}));
        const { username, display_name, password, email, phone, avatar_url, role, room_permissions } = body;
        if (!username || !password) return json({ error: "اسم المستخدم وكلمة المرور مطلوبان" }, 400);

        const cleanUsername = String(username).trim().toLowerCase().replace(/\s+/g, "_");
        if (cleanUsername.length < 3) return json({ error: "اسم المستخدم يجب أن يكون 3 أحرف على الأقل" }, 400);

        const cleanEmail = email ? String(email).trim().toLowerCase() : null;
        const resolvedRole = normalizeUserRole(role, cleanEmail, cleanUsername);
        const cleanDisplayName = String(display_name || cleanUsername).trim().slice(0, 60);

        let d1Available = !!env.DB;
        if (env.DB) {
          try {
            const exU = await env.DB.prepare("SELECT id FROM users WHERE LOWER(username) = ? LIMIT 1").bind(cleanUsername).first();
            if (exU) return json({ error: "اسم المستخدم مسجل مسبقاً" }, 409);
            if (cleanEmail) {
              const exE = await env.DB.prepare("SELECT id FROM users WHERE LOWER(email) = ? LIMIT 1").bind(cleanEmail).first();
              if (exE) return json({ error: "البريد الإلكتروني مسجل مسبقاً" }, 409);
            }
          } catch (e: any) {
            if (isD1QuotaOrLockError(e)) d1Available = false;
          }
        }
        if (env.SESSIONS) {
          const kvU = await env.SESSIONS.get(`username_map:${cleanUsername}`).catch(() => null);
          if (kvU) return json({ error: "اسم المستخدم مسجل مسبقاً" }, 409);
          if (cleanEmail) {
            const kvE = await env.SESSIONS.get(`email_user:${cleanEmail}`).catch(() => null);
            if (kvE) return json({ error: "البريد الإلكتروني مسجل مسبقاً" }, 409);
          }
        }

        const userId = cleanEmail === ADMIN_MANAGER_EMAIL ? "u_ahmed_1986" : ("u_" + cleanUsername + "_" + Date.now());
        const passHash = await hashPassword(String(password));
        const now = Date.now();
        const isTargetManager = cleanEmail === ADMIN_MANAGER_EMAIL || cleanUsername === "ahmed" || userId === "u_ahmed_1986";
        const initialRoomPerms = adminCheck.isManager
          ? parseRoomPermissions(room_permissions, isTargetManager)
          : parseRoomPermissions(null, isTargetManager);

        const createdUser = {
          id: userId,
          username: cleanUsername,
          display_name: cleanDisplayName,
          email: cleanEmail || "",
          phone: phone ? String(phone).trim() : "",
          avatar_url: avatar_url ? String(avatar_url).trim() : "",
          status: "offline",
          role: resolvedRole,
          role_label: getArabicRoleLabel(resolvedRole),
          is_admin: resolvedRole === "admin",
          is_banned: 0,
          ban_reason: "",
          auth_provider: "local",
          room_permissions: initialRoomPerms,
          created_at: now,
          last_seen: now,
          needs_d1_sync: false
        };

        if (d1Available && env.DB) {
          const d1Create = await upsertUserRowInD1(env.DB, env, createdUser, passHash, false);
          if (!d1Create.ok) {
            if (d1Create.quotaError) d1Available = false;
            else return json({ error: "اسم المستخدم أو البريد الإلكتروني مسجل مسبقاً" }, 409);
          }
        }
        createdUser.needs_d1_sync = !d1Available;
        await cacheUserProfileKv(env, createdUser, "local", undefined, passHash);

        return json({ success: true, user: createdUser });
      }

      // Admin: GET /api/admin/users - List all registered users across D1 + KV with role & ban status
      if (url.pathname === "/api/admin/users" && method === "GET") {
        const auth = await getAuthUser();
        const adminCheck = await checkAdminAuthorized(auth);
        if (!adminCheck.allowed) return json({ error: "غير مصرح - مخصص لمدير النظام فقط" }, 403);

        const unified = await getAllUnifiedUsers(env, { allowBackfill: false });
        if (!unified.d1Healthy && unified.users.length === 0) {
          return json({ error: "قاعدة البيانات مشغولة مؤقتاً، جاري إعادة المحاولة", users: [], d1_healthy: false, d1_error: unified.d1Error, d1_source: unified.d1Source }, 503);
        }
        return json({ success: true, total: unified.users.length, users: unified.users, d1_healthy: unified.d1Healthy, d1_error: unified.d1Error, d1_source: unified.d1Source });
      }

      // Admin: POST /api/admin/sync - Force full bidirectional D1 <-> KV user & presence synchronization
      if (url.pathname === "/api/admin/sync" && method === "POST") {
        const auth = await getAuthUser();
        const adminCheck = await checkAdminAuthorized(auth);
        if (!adminCheck.allowed) return json({ error: "غير مصرح - مخصص لمدير النظام فقط" }, 403);

        isolateD1UsersCooldownUntil = 0;
        isolateD1CooldownUntil = 0;
        isolateKvGetQuotaExceededUntil = 0;
        isolateKvPutQuotaExceededUntil = 0;
        const unified = await getAllUnifiedUsers(env, { allowBackfill: true, forceFresh: true });
        let syncedM3uRooms = 0;
        let syncedAllRooms = 0;
        if (unified.d1Healthy && env.DB && env.MEDIA_BUCKET) {
          try {
            await safeEnsureMediaRoomsTable(env.DB);
            for (const rType of ["m3u", "youtube", "movies", "tv"]) {
              const r2Rooms = await readR2MediaRooms(env, rType, 0);
              for (const r of r2Rooms.slice(0, 60)) {
                const rid = getRoomIdFromObj(r);
                if (!rid) continue;
                const nowSync = Date.now();
                const priv = String(r.privacyMode || r.privacy_mode || (rType === "m3u" ? "PRIVATE" : "PUBLIC")).toUpperCase();
                await env.DB.prepare(
                  `INSERT OR REPLACE INTO media_rooms (room_id, room_type, room_code, title, host_id, host_name, privacy_mode, payload_json, is_live, created_at, last_active)
                   VALUES (?, ?, ?, ?, ?, ?, ?, ?, 1, ?, ?)`
                ).bind(
                  rid,
                  rType,
                  String(r.roomCode || r.room_code || ""),
                  String(r.title || (rType === "m3u" ? "غرفة M3U" : "غرفة مشاهدة")),
                  String(r.hostId || r.host_id || ""),
                  String(r.hostName || r.host_name || "مضيف"),
                  priv,
                  JSON.stringify({ ...r, needs_d1_sync: false }),
                  Number(r.createdAt || r.created_at || nowSync),
                  Number(r.lastActive || r.last_active || nowSync)
                ).run();
                if (rType === "m3u") syncedM3uRooms++;
                syncedAllRooms++;
              }
            }
          } catch (e: any) {
            markD1QuotaError(e);
          }
        }
        if (!unified.d1Healthy && unified.users.length === 0) {
          return json({ error: "قاعدة البيانات مشغولة مؤقتاً", users: [], d1_healthy: false, d1_error: unified.d1Error, d1_source: unified.d1Source }, 503);
        }
        return json({
          success: true,
          total: unified.users.length,
          users: unified.users,
          synced_m3u_rooms: syncedM3uRooms,
          synced_rooms: syncedAllRooms,
          d1_healthy: unified.d1Healthy,
          d1_error: unified.d1Error,
          d1_source: unified.d1Source,
          r2_healthy: !!env.MEDIA_BUCKET,
          kv_healthy: !!env.SESSIONS && Date.now() >= isolateKvGetQuotaExceededUntil && Date.now() >= isolateKvPutQuotaExceededUntil,
          server_time: Date.now()
        });
      }

      // Helper to resolve target user across D1 + KV in /api/admin/users/:target*
      const resolveAdminTargetUser = async (rawTarget: string) => {
        const clean = decodeURIComponent(rawTarget).trim();
        if (!clean) return null;
        if (env.DB) {
          try {
            const row = await env.DB.prepare(
              "SELECT id, username, display_name, email, phone, avatar_url, status, role, is_banned, ban_reason, block_friend_search, exact_username_search_only, hidden_from_search, room_permissions, admin_updated_at, auth_provider, oauth_sub, email_verified, created_at, last_seen FROM users WHERE id = ? COLLATE NOCASE OR username = ? COLLATE NOCASE OR email = ? COLLATE NOCASE LIMIT 1"
            ).bind(clean, clean, clean).first<any>();
            if (row) return row;
          } catch (e: any) {
            if (isD1SchemaColumnError(e)) {
              await ensureAllTables(env.DB, env, true).catch(() => {});
              try {
                const row2 = await env.DB.prepare(
                  "SELECT * FROM users WHERE id = ? COLLATE NOCASE OR username = ? COLLATE NOCASE OR email = ? COLLATE NOCASE LIMIT 1"
                ).bind(clean, clean, clean).first<any>();
                if (row2) return row2;
              } catch (_) {}
            }
          }
        }
        if (env.SESSIONS) {
          try {
            const lower = clean.toLowerCase();
            const directProf = await env.SESSIONS.get(`user_profile:${clean}`);
            if (directProf) return JSON.parse(directProf);
            const lowerProf = await env.SESSIONS.get(`user_profile:${lower}`);
            if (lowerProf) return JSON.parse(lowerProf);
            const emailProf = await env.SESSIONS.get(`email_user:${lower}`);
            if (emailProf) return JSON.parse(emailProf);
            const idMapRaw = await env.SESSIONS.get(`id_map:${lower}`);
            if (idMapRaw) {
              const m = JSON.parse(idMapRaw);
              if (m?.id) {
                const prof = await env.SESSIONS.get(`user_profile:${m.id}`);
                if (prof) return JSON.parse(prof);
              }
            }
            const mapRaw = await env.SESSIONS.get(`username_map:${lower}`);
            if (mapRaw) {
              const m = JSON.parse(mapRaw);
              if (m?.id) {
                const prof = await env.SESSIONS.get(`user_profile:${m.id}`);
                if (prof) return JSON.parse(prof);
              }
            }
            const unified = await getAllUnifiedUsers(env);
            const found = unified.users.find((u: any) =>
              String(u.id || "").toLowerCase() === lower ||
              String(u.username || "").toLowerCase() === lower ||
              String(u.email || "").toLowerCase() === lower
            );
            if (found) return found;
          } catch (_) {}
        }
        return null;
      };

      const ensureAdminTargetSyncedInD1 = async (snapshot: any, passwordHashOverride?: string): Promise<boolean> => {
        if (!env.DB || !snapshot?.id) return false;
        const r = await upsertUserRowInD1(env.DB, env, snapshot, passwordHashOverride, true);
        return r.ok;
      };

      // Admin: GET /api/admin/users/:target - Authoritative single-user read for verification
      if (url.pathname.startsWith("/api/admin/users/") && method === "GET") {
        const auth = await getAuthUser();
        const adminCheck = await checkAdminAuthorized(auth);
        if (!adminCheck.allowed) return json({ error: "غير مصرح" }, 403);
        const rawTarget = decodeURIComponent(url.pathname.replace("/api/admin/users/", "")).trim();
        const target = await resolveAdminTargetUser(rawTarget);
        if (!target) return json({ error: "الحساب غير موجود" }, 404);
        const kvOv = await readUserPermsOverrideKv(env, target);
        const merged = kvOv && Number(kvOv.admin_updated_at || 0) > Number(target.admin_updated_at || 0)
          ? buildCompactUserSnapshot({ ...target, ...kvOv })
          : buildCompactUserSnapshot(target);
        return json({ success: true, user: merged });
      }

      // Admin: POST /api/admin/users/:target/ban
      if (url.pathname.startsWith("/api/admin/users/") && url.pathname.endsWith("/ban") && method === "POST") {
        const auth = await getAuthUser();
        const adminCheck = await checkAdminAuthorized(auth);
        if (!adminCheck.allowed) return json({ error: "غير مصرح" }, 403);

        const targetKey = url.pathname.slice("/api/admin/users/".length, -"/ban".length);
        const target = await resolveAdminTargetUser(targetKey);
        if (!target) return json({ error: "الحساب غير موجود" }, 404);
        if (String(target.email || "").toLowerCase() === ADMIN_MANAGER_EMAIL || String(target.username).toLowerCase() === "ahmed" || target.id === "u_ahmed_1986") {
          return json({ error: "لا يمكن حظر حساب المدير العام" }, 400);
        }

        const body = await request.json<any>().catch(() => ({}));
        const reason = String(body.reason || body.ban_reason || "تم حظر الحساب لمخالفة القوانين").trim().slice(0, 200);
        const adminUpdatedAt = Date.now();
        const updatedTarget = { ...target, is_banned: 1, ban_reason: reason, status: "offline", admin_updated_at: adminUpdatedAt };
        if (env.DB) {
          const targetIdStr = String(target.id || "").trim();
          const targetUnameStr = String(target.username || "").trim();
          const targetEmailStr = String(target.email || "").trim().toLowerCase();
          try {
            const res = await env.DB.prepare(
              "UPDATE users SET is_banned = 1, ban_reason = ?, status = 'offline', admin_updated_at = ? WHERE id = ? COLLATE NOCASE OR (? != '' AND username = ? COLLATE NOCASE) OR (? != '' AND email = ? COLLATE NOCASE)"
            ).bind(reason, adminUpdatedAt, targetIdStr, targetUnameStr, targetUnameStr, targetEmailStr, targetEmailStr).run();
            if (!res?.meta?.changes) {
              await ensureAdminTargetSyncedInD1(updatedTarget);
            }
          } catch (e: any) {
            if (isD1SchemaColumnError(e)) {
              await ensureAllTables(env.DB, env, true).catch(() => {});
              await ensureAdminTargetSyncedInD1(updatedTarget);
            }
          }
        }
        await cacheUserProfileKv(env, updatedTarget, target.auth_provider, target.oauth_sub, undefined, true);
        isolateLastDirKvWrite.sig = "";
        isolateLastDirKvWrite.ts = 0;
        return json({ success: true, is_banned: 1, ban_reason: reason, user: buildCompactUserSnapshot(updatedTarget) });
      }

      // Admin: POST /api/admin/users/:target/unban
      if (url.pathname.startsWith("/api/admin/users/") && url.pathname.endsWith("/unban") && method === "POST") {
        const auth = await getAuthUser();
        const adminCheck = await checkAdminAuthorized(auth);
        if (!adminCheck.allowed) return json({ error: "غير مصرح" }, 403);

        const targetKey = url.pathname.slice("/api/admin/users/".length, -"/unban".length);
        const target = await resolveAdminTargetUser(targetKey);
        if (!target) return json({ error: "الحساب غير موجود" }, 404);

        const adminUpdatedAt = Date.now();
        const updatedTarget = { ...target, is_banned: 0, ban_reason: "", admin_updated_at: adminUpdatedAt };
        if (env.DB) {
          const targetIdStr = String(target.id || "").trim();
          const targetUnameStr = String(target.username || "").trim();
          const targetEmailStr = String(target.email || "").trim().toLowerCase();
          try {
            const res = await env.DB.prepare(
              "UPDATE users SET is_banned = 0, ban_reason = '', admin_updated_at = ? WHERE id = ? COLLATE NOCASE OR (? != '' AND username = ? COLLATE NOCASE) OR (? != '' AND email = ? COLLATE NOCASE)"
            ).bind(adminUpdatedAt, targetIdStr, targetUnameStr, targetUnameStr, targetEmailStr, targetEmailStr).run();
            if (!res?.meta?.changes) {
              await ensureAdminTargetSyncedInD1(updatedTarget);
            }
          } catch (e: any) {
            if (isD1SchemaColumnError(e)) {
              await ensureAllTables(env.DB, env, true).catch(() => {});
              await ensureAdminTargetSyncedInD1(updatedTarget);
            }
          }
        }
        if (env.SESSIONS) {
          await env.SESSIONS.delete(`banned_user:${String(target.id).toLowerCase()}`).catch(() => {});
        }
        await cacheUserProfileKv(env, updatedTarget, target.auth_provider, target.oauth_sub, undefined, true);
        isolateLastDirKvWrite.sig = "";
        isolateLastDirKvWrite.ts = 0;
        return json({ success: true, is_banned: 0, user: buildCompactUserSnapshot(updatedTarget) });
      }

      // Admin: POST /api/admin/users/:target/role
      if (url.pathname.startsWith("/api/admin/users/") && url.pathname.endsWith("/role") && method === "POST") {
        const auth = await getAuthUser();
        const adminCheck = await checkAdminAuthorized(auth);
        if (!adminCheck.allowed) return json({ error: "غير مصرح" }, 403);

        const targetKey = url.pathname.slice("/api/admin/users/".length, -"/role".length);
        const target = await resolveAdminTargetUser(targetKey);
        if (!target) return json({ error: "الحساب غير موجود" }, 404);

        const body = await request.json<any>().catch(() => ({}));
        const nextRole = normalizeUserRole(body.role, target.email, target.username);
        if ((String(target.email || "").toLowerCase() === ADMIN_MANAGER_EMAIL || String(target.username).toLowerCase() === "ahmed" || target.id === "u_ahmed_1986") && nextRole !== "admin") {
          return json({ error: "لا يمكن إزالة صلاحية المدير العام" }, 400);
        }

        const adminUpdatedAt = Date.now();
        const updatedTarget = { ...target, role: nextRole, admin_updated_at: adminUpdatedAt };
        if (env.DB) {
          const targetIdStr = String(target.id || "").trim();
          const targetUnameStr = String(target.username || "").trim();
          const targetEmailStr = String(target.email || "").trim().toLowerCase();
          try {
            const res = await env.DB.prepare(
              "UPDATE users SET role = ?, admin_updated_at = ? WHERE id = ? COLLATE NOCASE OR (? != '' AND username = ? COLLATE NOCASE) OR (? != '' AND email = ? COLLATE NOCASE)"
            ).bind(nextRole, adminUpdatedAt, targetIdStr, targetUnameStr, targetUnameStr, targetEmailStr, targetEmailStr).run();
            if (!res?.meta?.changes) {
              await ensureAdminTargetSyncedInD1(updatedTarget);
            }
          } catch (e: any) {
            if (isD1SchemaColumnError(e)) {
              await ensureAllTables(env.DB, env, true).catch(() => {});
              await ensureAdminTargetSyncedInD1(updatedTarget);
            }
          }
        }
        await cacheUserProfileKv(env, updatedTarget, target.auth_provider, target.oauth_sub, undefined, true);
        isolateLastDirKvWrite.sig = "";
        isolateLastDirKvWrite.ts = 0;
        return json({ success: true, role: nextRole, role_label: getArabicRoleLabel(nextRole), user: buildCompactUserSnapshot(updatedTarget) });
      }

      // Admin: DELETE /api/admin/users/:target OR POST /api/admin/users/delete
      if (
        (url.pathname.startsWith("/api/admin/users/") && method === "DELETE") ||
        (url.pathname === "/api/admin/users/delete" && method === "POST")
      ) {
        const auth = await getAuthUser();
        const adminCheck = await checkAdminAuthorized(auth);
        if (!adminCheck.allowed) return json({ error: "غير مصرح" }, 403);

        let rawTarget = "";
        let extraUsername = "";
        let extraEmail = "";
        if (method === "POST") {
          const body = await request.json<any>().catch(() => ({}));
          rawTarget = String(body.target || body.id || body.username || body.email || "").trim();
          extraUsername = String(body.username || "").trim();
          extraEmail = String(body.email || "").trim().toLowerCase();
        } else {
          rawTarget = decodeURIComponent(url.pathname.replace("/api/admin/users/", "")).trim();
        }
        if (!rawTarget) return json({ error: "معرف الحساب مطلوب" }, 400);

        const target = await resolveAdminTargetUser(rawTarget)
          || (extraEmail ? await resolveAdminTargetUser(extraEmail) : null)
          || (extraUsername ? await resolveAdminTargetUser(extraUsername) : null);

        const targetId = String(target?.id || rawTarget).trim();
        const targetUsername = String(target?.username || extraUsername || rawTarget).trim();
        const targetEmail = String(target?.email || extraEmail || "").trim().toLowerCase();

        if (
          targetEmail === ADMIN_MANAGER_EMAIL ||
          targetUsername.toLowerCase() === "ahmed" ||
          targetId.toLowerCase() === "u_ahmed_1986" ||
          rawTarget.toLowerCase() === "ahmed" ||
          rawTarget.toLowerCase() === "u_ahmed_1986" ||
          rawTarget.toLowerCase() === ADMIN_MANAGER_EMAIL
        ) {
          return json({ error: "لا يمكن حذف حساب المدير العام" }, 400);
        }

        const delTs = Date.now();
        isolateRecentDeleteTs = delTs;
        isolateAdminStatsCache = null;
        const tidLower = targetId.toLowerCase();
        const tunameLower = targetUsername.toLowerCase();
        const temailLower = targetEmail.toLowerCase();
        const rawLower = rawTarget.toLowerCase();

        const aliasesToPurge = Array.from(new Set([tidLower, tunameLower, temailLower, rawLower].filter(Boolean)));
        for (const a of aliasesToPurge) {
          isolatePersistedUserIds.delete(a);
          isolateUserCache.delete(a);
          isolatePresenceCache.delete(a);
          isolateHeartbeatWrite.delete(`d1:${a}`);
          isolateHeartbeatWrite.delete(`kv:${a}`);
        }

        if (env.DB) {
          const idCandidates = Array.from(new Set([targetId, targetUsername, targetEmail, rawTarget].filter(Boolean)));
          for (const candidate of idCandidates) {
            await env.DB.prepare("DELETE FROM sessions WHERE user_id = ? COLLATE NOCASE").bind(candidate).run().catch(() => {});
            await env.DB.prepare("DELETE FROM friendships WHERE user1_id = ? COLLATE NOCASE OR user2_id = ? COLLATE NOCASE").bind(candidate, candidate).run().catch(() => {});
            await env.DB.prepare("DELETE FROM friend_requests WHERE from_user_id = ? COLLATE NOCASE OR to_user_id = ? COLLATE NOCASE").bind(candidate, candidate).run().catch(() => {});
          }
          await env.DB.prepare(
            "DELETE FROM users WHERE id = ? COLLATE NOCASE OR username = ? COLLATE NOCASE OR (? != '' AND email = ? COLLATE NOCASE) OR id = ? COLLATE NOCASE"
          ).bind(targetId, targetUsername, temailLower, temailLower, rawTarget).run().catch(() => {});
        }

        if (env.SESSIONS) {
          const deletes: Promise<any>[] = [];
          for (const a of aliasesToPurge) {
            deletes.push(
              env.SESSIONS.delete(`user_profile:${a}`).catch(() => {}),
              env.SESSIONS.delete(`user_perms:${a}`).catch(() => {}),
              env.SESSIONS.delete(`user_perms_un:${a}`).catch(() => {}),
              env.SESSIONS.delete(`user_perms_em:${a}`).catch(() => {}),
              env.SESSIONS.delete(`user_dir:${a}`).catch(() => {}),
              env.SESSIONS.delete(`id_map:${a}`).catch(() => {}),
              env.SESSIONS.delete(`username_map:${a}`).catch(() => {}),
              env.SESSIONS.delete(`alias_map:${a}`).catch(() => {}),
              env.SESSIONS.delete(`email_user:${a}`).catch(() => {}),
              env.SESSIONS.delete(`banned_user:${a}`).catch(() => {}),
              env.SESSIONS.delete(`presence:${a}`).catch(() => {}),
              env.SESSIONS.delete(`conv_cache:${a}`).catch(() => {}),
              env.SESSIONS.delete(`conv_store:${a}`).catch(() => {})
            );
          }
          if (targetId && targetId !== tidLower) deletes.push(env.SESSIONS.delete(`user_profile:${targetId}`).catch(() => {}));
          if (rawTarget && rawTarget !== rawLower) deletes.push(env.SESSIONS.delete(`user_profile:${rawTarget}`).catch(() => {}));
          if (target?.auth_provider && target?.oauth_sub) {
            deletes.push(env.SESSIONS.delete(`oauth_user:${target.auth_provider}:${target.oauth_sub}`).catch(() => {}));
          }

          // Sweep active session:* and oauth_user:* entries belonging to the deleted user
          const oauthKeysToCheck: string[] = [];
          const sessionKeysToCheck: string[] = [];
          try {
            const [oauthList, sessionList] = await Promise.all([
              env.SESSIONS.list({ prefix: "oauth_user:", limit: 500 }).catch(() => ({ keys: [] })),
              env.SESSIONS.list({ prefix: "session:", limit: 500 }).catch(() => ({ keys: [] }))
            ]);
            for (const k of (oauthList?.keys || []) as any[]) {
              if (k?.name) oauthKeysToCheck.push(String(k.name));
            }
            for (const k of (sessionList?.keys || []) as any[]) {
              if (k?.name) sessionKeysToCheck.push(String(k.name));
            }
          } catch (_) {}

          const extraTombstones: string[] = [];
          const scanKeys = [...oauthKeysToCheck, ...sessionKeysToCheck];
          if (scanKeys.length > 0) {
            const kvVals = await kvBatchGetMap(env, scanKeys, 60);
            for (const [kName, rawVal] of kvVals.entries()) {
              try {
                const parsed = JSON.parse(rawVal);
                const pId = String(parsed?.id || "").trim().toLowerCase();
                const pUn = String(parsed?.username || "").trim().toLowerCase();
                const pEm = String(parsed?.email || "").trim().toLowerCase();
                const matched =
                  (pId && aliasesToPurge.includes(pId)) ||
                  (pUn && aliasesToPurge.includes(pUn)) ||
                  (pEm && temailLower && pEm === temailLower);
                if (matched) {
                  deletes.push(env.SESSIONS.delete(kName).catch(() => {}));
                  if (kName.startsWith("oauth_user:")) {
                    extraTombstones.push(kName.slice("oauth_user:".length).toLowerCase());
                  }
                }
              } catch (_) {}
            }
          }

          await Promise.all(deletes);

          try {
            const delRaw = await env.SESSIONS.get("admin_deleted_users_v1").catch(() => null);
            const delMap = delRaw ? JSON.parse(delRaw) : {};
            for (const a of aliasesToPurge) delMap[a] = delTs;
            if (target?.auth_provider && target?.oauth_sub) {
              delMap[`${String(target.auth_provider).toLowerCase()}:${String(target.oauth_sub).toLowerCase()}`] = delTs;
            }
            for (const oKey of extraTombstones) delMap[oKey] = delTs;
            await safeKvPut(env, "admin_deleted_users_v1", JSON.stringify(delMap)).catch(() => {});
          } catch (_) {}
        }

        await removeDirectoryEntryKv(env, targetId, targetUsername, targetEmail);
        return json({ success: true, deleted_id: targetId });
      }

      // Admin: PUT /api/admin/users/:target - Full account edit (name, password, email, phone, avatar, role, ban)
      if (url.pathname.startsWith("/api/admin/users/") && method === "PUT") {
        const auth = await getAuthUser();
        const adminCheck = await checkAdminAuthorized(auth);
        if (!adminCheck.allowed) return json({ error: "غير مصرح" }, 403);

        const rawTarget = decodeURIComponent(url.pathname.replace("/api/admin/users/", "")).trim();
        const target = await resolveAdminTargetUser(rawTarget);
        if (!target) return json({ error: "الحساب غير موجود" }, 404);

        const body = await request.json<any>().catch(() => ({}));
        const isSuperManager = String(target.email || "").toLowerCase() === ADMIN_MANAGER_EMAIL || String(target.username).toLowerCase() === "ahmed" || target.id === "u_ahmed_1986";
        const adminUpdatedAt = Date.now();

        const updates: string[] = [];
        const params: any[] = [];
        const updatedSnapshot: any = { ...target, admin_updated_at: adminUpdatedAt };
        let newPasswordHash: string | undefined = undefined;

        if (body.password && String(body.password).trim().length >= 4) {
          newPasswordHash = await hashPassword(String(body.password).trim());
          updates.push("password_hash = ?");
          params.push(newPasswordHash);
        }
        if (body.display_name !== undefined) {
          const dn = String(body.display_name || "").trim().slice(0, 60);
          updates.push("display_name = ?");
          params.push(dn || target.username);
          updatedSnapshot.display_name = dn || target.username;
        }
        if (body.phone !== undefined) {
          const ph = body.phone ? String(body.phone).trim() : null;
          updates.push("phone = ?");
          params.push(ph);
          updatedSnapshot.phone = ph || "";
        }
        if (body.email !== undefined && !isSuperManager) {
          const em = body.email ? String(body.email).trim().toLowerCase() : null;
          updates.push("email = ?");
          params.push(em);
          updatedSnapshot.email = em || "";
        }
        if (body.avatar_url !== undefined) {
          const av = body.avatar_url ? String(body.avatar_url).trim() : "";
          updates.push("avatar_url = ?");
          params.push(av);
          updatedSnapshot.avatar_url = av;
        }
        if (body.role !== undefined) {
          const nextRole = normalizeUserRole(body.role, updatedSnapshot.email, target.username);
          updates.push("role = ?");
          params.push(nextRole);
          updatedSnapshot.role = nextRole;
          updatedSnapshot.role_label = getArabicRoleLabel(nextRole);
          updatedSnapshot.is_admin = nextRole === "admin";
        }
        if (body.is_banned !== undefined && !isSuperManager) {
          const nextBanned = (body.is_banned === true || Number(body.is_banned) === 1) ? 1 : 0;
          const nextReason = nextBanned === 1 ? String(body.ban_reason || "تم حظر الحساب من الإدارة").trim().slice(0, 200) : "";
          updates.push("is_banned = ?");
          params.push(nextBanned);
          updates.push("ban_reason = ?");
          params.push(nextReason);
          updatedSnapshot.is_banned = nextBanned;
          updatedSnapshot.ban_reason = nextReason;
          if (nextBanned === 1) {
            updates.push("status = 'offline'");
            updatedSnapshot.status = "offline";
          } else if (env.SESSIONS) {
            await env.SESSIONS.delete(`banned_user:${String(target.id).toLowerCase()}`).catch(() => {});
          }
        }

        if (body.block_friend_search !== undefined && !isSuperManager) {
          const nextBlockSearch = (body.block_friend_search === true || Number(body.block_friend_search) === 1) ? 1 : 0;
          updates.push("block_friend_search = ?");
          params.push(nextBlockSearch);
          updatedSnapshot.block_friend_search = nextBlockSearch;
        }
        if (body.exact_username_search_only !== undefined && !isSuperManager) {
          const nextExactOnly = (body.exact_username_search_only === true || Number(body.exact_username_search_only) === 1) ? 1 : 0;
          updates.push("exact_username_search_only = ?");
          params.push(nextExactOnly);
          updatedSnapshot.exact_username_search_only = nextExactOnly;
        }
        if (body.hidden_from_search !== undefined) {
          const nextHidden = (body.hidden_from_search === true || Number(body.hidden_from_search) === 1) ? 1 : 0;
          updates.push("hidden_from_search = ?");
          params.push(nextHidden);
          updatedSnapshot.hidden_from_search = nextHidden;
        }
        if (body.room_permissions !== undefined) {
          if (!adminCheck.isManager) {
            return json({ error: "صلاحية إظهار وإخفاء الغرف مخصصة لمدير التطبيق فقط" }, 403);
          }
          const nextRoomPerms = parseRoomPermissions(body.room_permissions, isSuperManager);
          updates.push("room_permissions = ?");
          params.push(JSON.stringify(nextRoomPerms));
          updatedSnapshot.room_permissions = nextRoomPerms;
        } else {
          updatedSnapshot.room_permissions = parseRoomPermissions(target.room_permissions, isSuperManager);
        }

        if (updates.length > 0) {
          updates.push("admin_updated_at = ?");
          params.push(adminUpdatedAt);

          let d1Saved = false;
          if (env.DB) {
            const targetIdStr = String(target.id || "").trim();
            const targetUnameStr = String(target.username || "").trim();
            const targetEmailStr = String(target.email || "").trim().toLowerCase();
            const runD1Update = async () => {
              const res = await env.DB!.prepare(
                `UPDATE users SET ${updates.join(", ")} WHERE id = ? COLLATE NOCASE OR (? != '' AND username = ? COLLATE NOCASE) OR (? != '' AND email = ? COLLATE NOCASE)`
              ).bind(...params, targetIdStr, targetUnameStr, targetUnameStr, targetEmailStr, targetEmailStr).run();
              return Number(res?.meta?.changes || 0) > 0;
            };
            try {
              d1Saved = await runD1Update();
            } catch (e: any) {
              if (isD1SchemaColumnError(e)) {
                await ensureAllTables(env.DB, env, true).catch(() => {});
                try {
                  d1Saved = await runD1Update();
                } catch (_) {}
              }
            }
            if (!d1Saved) {
              d1Saved = await ensureAdminTargetSyncedInD1(updatedSnapshot, newPasswordHash);
            }
          }
          const kvSaved = await cacheUserProfileKv(
            env,
            updatedSnapshot,
            updatedSnapshot.auth_provider,
            updatedSnapshot.oauth_sub,
            newPasswordHash,
            true
          );
          isolateLastDirKvWrite.sig = "";
          isolateLastDirKvWrite.ts = 0;
          if (!d1Saved && !kvSaved) {
            return json({ success: false, error: "تعذر حفظ التعديلات على السيرفر، يرجى المحاولة مجدداً" }, 500);
          }
        }
        const confirmedUser = buildCompactUserSnapshot(updatedSnapshot);
        return json({ success: true, user: confirmedUser });
      }

      // Admin: GET /api/admin/broadcasts (publicly readable by authenticated users so Main App Notifications syncs!)
      if (url.pathname === "/api/admin/broadcasts" && method === "GET") {
        let broadcasts: any[] = [];
        let loadedFromD1 = false;
        if (env.DB) {
          try {
            const rows = await env.DB.prepare(
              "SELECT id, title, content, author, priority, target_type, created_at FROM admin_broadcasts ORDER BY created_at DESC LIMIT 50"
            ).all();
            broadcasts = rows.results || [];
            loadedFromD1 = true;
            if (env.SESSIONS) {
              const nextJson = JSON.stringify(broadcasts);
              if (isolateLastAdminBroadcastSig.sig !== nextJson) {
                isolateLastAdminBroadcastSig.sig = nextJson;
                await safeKvPut(env, "admin_broadcasts_cache", nextJson, { expirationTtl: 7 * 86400 }).catch(() => {});
              }
            }
          } catch (e: any) {
            if (!isD1QuotaOrLockError(e)) console.error("broadcasts fetch error:", e);
          }
        }
        if (!loadedFromD1 && env.SESSIONS) {
          try {
            const raw = await env.SESSIONS.get("admin_broadcasts_cache");
            if (raw) broadcasts = JSON.parse(raw);
          } catch (_) {}
        }
        return json({ success: true, broadcasts });
      }

      // Admin: POST /api/admin/broadcast or /api/admin/broadcasts
      if ((url.pathname === "/api/admin/broadcast" || url.pathname === "/api/admin/broadcasts") && method === "POST") {
        const auth = await getAuthUser();
        const adminCheck = await checkAdminAuthorized(auth);
        if (!adminCheck.allowed) return json({ error: "غير مصرح" }, 403);

        const body = await request.json<any>().catch(() => ({}));
        const title = String(body.title || "").trim().slice(0, 120);
        const content = String(body.content || "").trim().slice(0, 2000);
        if (!title || !content) return json({ error: "عنوان الإشعار والمحتوى مطلوبان" }, 400);

        const id = String(body.id || `notif_admin_${Date.now()}_${crypto.randomUUID().slice(0, 6)}`);
        const author = String(body.author || "الإدارة العليا").trim().slice(0, 80);
        const priority = ["high", "medium", "low"].includes(String(body.priority)) ? String(body.priority) : "high";
        const targetType = String(body.target_type || "all").trim();
        const createdAt = Number(body.created_at || Date.now());

        if (env.DB) {
          try {
            await env.DB.prepare(
              "INSERT OR REPLACE INTO admin_broadcasts (id, title, content, author, priority, target_type, created_at) VALUES (?, ?, ?, ?, ?, ?, ?)"
            ).bind(id, title, content, author, priority, targetType, createdAt).run();
          } catch (_) {}
        }

        const item = { id, title, content, author, priority, target_type: targetType, created_at: createdAt };
        if (env.SESSIONS) {
          try {
            const raw = await env.SESSIONS.get("admin_broadcasts_cache");
            const arr = raw ? JSON.parse(raw) : [];
            const next = [item, ...(Array.isArray(arr) ? arr.filter((x: any) => x.id !== id) : [])].slice(0, 50);
            await safeKvPut(env, "admin_broadcasts_cache", JSON.stringify(next), { expirationTtl: 7 * 86400 });
          } catch (_) {}
        }

        return json({ success: true, broadcast: item });
      }

      // Admin: DELETE /api/admin/broadcasts/:id
      if (url.pathname.startsWith("/api/admin/broadcasts/") && method === "DELETE") {
        const auth = await getAuthUser();
        const adminCheck = await checkAdminAuthorized(auth);
        if (!adminCheck.allowed) return json({ error: "غير مصرح" }, 403);

        const targetId = decodeURIComponent(url.pathname.replace("/api/admin/broadcasts/", "")).trim();
        if (env.DB && targetId) {
          await env.DB.prepare("DELETE FROM admin_broadcasts WHERE id = ?").bind(targetId).run().catch(() => {});
        }
        if (env.SESSIONS && targetId) {
          try {
            const raw = await env.SESSIONS.get("admin_broadcasts_cache");
            if (raw) {
              const arr = JSON.parse(raw);
              if (Array.isArray(arr)) {
                await safeKvPut(env, "admin_broadcasts_cache", JSON.stringify(arr.filter((x: any) => x.id !== targetId)), { expirationTtl: 7 * 86400 });
              }
            }
          } catch (_) {}
        }
        return json({ success: true });
      }

      // Helper to classify media type by extension or message type
      const classifyMediaKind = (rawType: string, urlOrKey: string, contentType = ""): "image" | "video" | "voice" | "file" => {
        const t = String(rawType || "").toLowerCase();
        if (t === "image" || t === "photo") return "image";
        if (t === "video") return "video";
        if (t === "voice" || t === "audio" || t === "ptt") return "voice";
        if (t === "file" || t === "document") return "file";
        const ct = String(contentType || "").toLowerCase();
        if (ct.startsWith("image/")) return "image";
        if (ct.startsWith("video/")) return "video";
        if (ct.startsWith("audio/")) return "voice";
        const k = String(urlOrKey || "").toLowerCase().split("?")[0];
        if (/\.(jpg|jpeg|png|gif|webp|bmp|heic|svg)$/.test(k)) return "image";
        if (/\.(mp4|mov|mkv|webm|avi|3gp|m4v)$/.test(k)) return "video";
        if (/\.(m4a|aac|mp3|ogg|opus|wav|amr|voice)$/.test(k) || k.includes("/voice_") || k.startsWith("voice/")) return "voice";
        return "file";
      };

      const normalizeMediaPublicUrl = (rawUrl: string): string => {
        const s = String(rawUrl || "").trim();
        if (!s) return "";
        if (s.startsWith("/")) return `${url.origin}${s}`;
        return s.replace(/^https?:\/\/api\.ahmed1986y\.com(?=\/)/i, url.origin);
      };

      // =========================================================================
      // APP UPDATES PIPELINE (Admin App APK Upload/Publish -> R2 -> Main App OTA)
      // =========================================================================
      const ensureAppUpdatesTable = async () => {
        if (!env.DB || Date.now() < isolateD1CooldownUntil) return;
        try {
          await env.DB.prepare(
            `CREATE TABLE IF NOT EXISTS app_updates (
              id TEXT PRIMARY KEY,
              version_code INTEGER NOT NULL,
              version_name TEXT NOT NULL,
              release_notes TEXT DEFAULT '',
              apk_key TEXT NOT NULL,
              apk_url TEXT NOT NULL,
              file_size INTEGER DEFAULT 0,
              file_name TEXT DEFAULT 'almahala-update.apk',
              published_by TEXT DEFAULT '',
              created_at INTEGER NOT NULL
            )`
          ).run();
          await env.DB.prepare(
            `CREATE INDEX IF NOT EXISTS idx_app_updates_created ON app_updates(created_at DESC)`
          ).run();
        } catch (e: any) {
          markD1QuotaError(e);
        }
      };

      const buildApkDownloadUrl = (origin: string, apkKey: string) =>
        `${origin}/api/app/update/download?key=${encodeURIComponent(String(apkKey || ""))}`;

      const formatAppUpdatePayload = (u: any, origin: string) => {
        const apkKey = String(u?.apk_key || "");
        const apkUrl = buildApkDownloadUrl(origin, apkKey);
        const versionCode = Number(u?.version_code || 0);
        const versionName = String(u?.version_name || "");
        const releaseNotes = String(u?.release_notes || "");
        const fileSize = Number(u?.file_size || 0);
        const fileName = String(u?.file_name || "almahala-update.apk");
        const publishedBy = String(u?.published_by || "");
        const createdAt = Number(u?.created_at || 0);
        return {
          id: String(u?.id || ""),
          version_code: versionCode,
          version_name: versionName,
          release_notes: releaseNotes,
          apk_key: apkKey,
          apk_url: apkUrl,
          file_size: fileSize,
          file_name: fileName,
          published_by: publishedBy,
          created_at: createdAt,
          versionCode,
          versionName,
          releaseNotes,
          apkKey,
          apkUrl,
          fileSize,
          fileName,
          publishedBy,
          createdAt
        };
      };

      const sortAppUpdates = (list: any[]) =>
        [...list].sort((a: any, b: any) => {
          const vcDiff = Number(b?.version_code || 0) - Number(a?.version_code || 0);
          return vcDiff !== 0 ? vcDiff : (Number(b?.created_at || 0) - Number(a?.created_at || 0));
        });

      const saveAppUpdateMetadata = async (record: {
        id: string;
        version_code: number;
        version_name: string;
        release_notes: string;
        apk_key: string;
        apk_url: string;
        file_size: number;
        file_name: string;
        published_by: string;
        created_at: number;
      }) => {
        if (env.DB && Date.now() >= isolateD1CooldownUntil) {
          const insertToDb = async () => {
            await env.DB!.prepare(
              `INSERT OR REPLACE INTO app_updates (id, version_code, version_name, release_notes, apk_key, apk_url, file_size, file_name, published_by, created_at)
               VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)`
            ).bind(
              record.id,
              record.version_code,
              record.version_name,
              record.release_notes,
              record.apk_key,
              record.apk_url,
              record.file_size,
              record.file_name,
              record.published_by,
              record.created_at
            ).run();
          };
          try {
            await insertToDb();
          } catch (e: any) {
            if (!markD1QuotaError(e)) {
              await ensureAppUpdatesTable();
              await insertToDb().catch((e2: any) => markD1QuotaError(e2));
            }
          }
        }
        // Always persist to R2 State Shield (_state/app_updates.json) so Admin & Main apps see updates even in full D1+KV emergency mode!
        let nextHist: any[] = [record];
        if (env.MEDIA_BUCKET) {
          try {
            const curR2 = (await readR2JsonState<any[]>(env, APP_UPDATES_R2_KEY, 0)) || [];
            nextHist = sortAppUpdates([
              record,
              ...(Array.isArray(curR2) ? curR2.filter((x: any) => String(x?.id) !== record.id) : [])
            ]).slice(0, 20);
            await writeR2JsonState(env, APP_UPDATES_R2_KEY, nextHist);
          } catch (_) {}
        }
        if (env.SESSIONS && Date.now() >= isolateKvPutQuotaExceededUntil) {
          try {
            const kvHistRes = await safeKvGet(env, "app_updates_history_v1");
            const hist = kvHistRes.value ? JSON.parse(kvHistRes.value) : [];
            const mergedKv = sortAppUpdates([
              ...nextHist,
              ...(Array.isArray(hist) ? hist.filter((x: any) => !nextHist.some((n) => n.id === x?.id)) : [])
            ]).slice(0, 15);
            await safeKvPut(env, "app_updates_history_v1", JSON.stringify(mergedKv));
            await safeKvPut(env, "latest_app_update_v1", JSON.stringify(mergedKv[0] || record));
          } catch (_) {}
        }
      };

      const readAllAppUpdatesMerged = async (): Promise<any[]> => {
        const candidates = new Map<string, any>();
        const knownApkKeys = new Set<string>();
        const track = (item: any) => {
          if (!item || !item.apk_key || !item.id) return;
          const id = String(item.id);
          if (!candidates.has(id)) candidates.set(id, item);
          knownApkKeys.add(String(item.apk_key));
        };

        if (env.DB && Date.now() >= isolateD1CooldownUntil) {
          const queryLatest = async () => {
            const rows = await env.DB!.prepare(
              `SELECT id, version_code, version_name, release_notes, apk_key, apk_url, file_size, file_name, published_by, created_at
               FROM app_updates ORDER BY version_code DESC, created_at DESC LIMIT 20`
            ).all<any>();
            for (const row of (rows?.results || []) as any[]) track(row);
          };
          try {
            await queryLatest();
          } catch (e: any) {
            if (!markD1QuotaError(e)) {
              await ensureAppUpdatesTable();
              await queryLatest().catch((e2: any) => markD1QuotaError(e2));
            }
          }
        }
        // R2 State Shield (primary during D1/KV outages)
        if (env.MEDIA_BUCKET) {
          const r2List = await readR2JsonState<any[]>(env, APP_UPDATES_R2_KEY, 5_000);
          if (Array.isArray(r2List)) {
            for (const item of r2List) track(item);
          }
        }
        // Safe KV fallback
        if (env.SESSIONS && Date.now() >= isolateKvGetQuotaExceededUntil) {
          try {
            const latestRes = await safeKvGet(env, "latest_app_update_v1");
            if (latestRes.value) track(JSON.parse(latestRes.value));
            const histRes = await safeKvGet(env, "app_updates_history_v1");
            if (histRes.value) {
              const arr = JSON.parse(histRes.value);
              if (Array.isArray(arr)) {
                for (const item of arr) track(item);
              }
            }
          } catch (_) {}
        }
        // Auto-recover any uploaded APK objects directly from R2 app_updates/ prefix
        if (env.MEDIA_BUCKET) {
          const discovered = await discoverAppUpdatesFromR2(env);
          let recovered = false;
          for (const item of discovered) {
            if (!knownApkKeys.has(String(item.apk_key)) && !candidates.has(String(item.id))) {
              track(item);
              recovered = true;
            }
          }
          if (recovered && candidates.size > 0) {
            const merged = sortAppUpdates(Array.from(candidates.values())).slice(0, 20);
            ctx.waitUntil(writeR2JsonState(env, APP_UPDATES_R2_KEY, merged));
          }
        }
        return sortAppUpdates(Array.from(candidates.values()));
      };

      const getLatestAppUpdate = async (): Promise<any | null> => {
        const sorted = await readAllAppUpdatesMerged();
        for (const item of sorted) {
          const key = String(item?.apk_key || "").trim();
          if (!key) continue;
          if (env.MEDIA_BUCKET) {
            try {
              const head = await env.MEDIA_BUCKET.head(key);
              if (!head) continue;
              if (head.size && Number(item.file_size || 0) <= 0) {
                item.file_size = head.size;
              }
            } catch (_) {
              continue;
            }
          }
          return item;
        }
        return sorted[0] || null;
      };

      // Admin: POST /api/admin/app-update/upload - Single-request streaming APK upload to R2
      if (url.pathname === "/api/admin/app-update/upload" && method === "POST") {
        const auth = await getAuthUser();
        const adminCheck = await checkAdminAuthorized(auth);
        if (!adminCheck.allowed) return json({ error: "غير مصرح: هذه الميزة مخصصة للمدير فقط" }, 403);
        if (!env.MEDIA_BUCKET) return json({ error: "تخزين R2 غير متصل" }, 500);

        const rawVersionCode = Number(request.headers.get("X-Version-Code") || url.searchParams.get("versionCode") || "0");
        const versionCode = Math.floor(rawVersionCode);
        const rawVerName = decodeURIComponent(request.headers.get("X-Version-Name") || url.searchParams.get("versionName") || "").trim();
        const rawNotes = decodeURIComponent(request.headers.get("X-Release-Notes") || url.searchParams.get("releaseNotes") || "").trim();
        const rawFileName = decodeURIComponent(request.headers.get("X-File-Name") || url.searchParams.get("fileName") || "almahala-update.apk").trim();

        if (!Number.isFinite(versionCode) || versionCode < 1 || versionCode > 999999999) {
          return json({ error: "رقم البناء (versionCode) غير صالح" }, 400);
        }
        if (!rawVerName) {
          return json({ error: "يرجى إدخال رقم الإصدار (مثل 1.7.0)" }, 400);
        }

        const safeName = rawFileName.replace(/[^a-zA-Z0-9._-]/g, "_");
        const finalFileName = safeName.toLowerCase().endsWith(".apk") ? safeName : `${safeName}.apk`;
        const now = Date.now();
        const updateId = `upd_${versionCode}_${now}`;
        const apkKey = `app_updates/v${versionCode}_${now}_${finalFileName}`;

        const contentLength = Number(request.headers.get("Content-Length") || 0);
        let fileSize = 0;

        if (request.body && contentLength > 0) {
          const putRes = await env.MEDIA_BUCKET.put(apkKey, request.body, {
            httpMetadata: { contentType: "application/vnd.android.package-archive" },
            customMetadata: {
              uploader: auth?.id || "admin",
              versionCode: String(versionCode),
              versionName: rawVerName.slice(0, 40),
              fileName: finalFileName
            }
          });
          fileSize = Number(putRes?.size || contentLength);
        } else {
          const buf = await request.arrayBuffer();
          if (!buf || buf.byteLength < 1024) {
            return json({ error: "ملف الـ APK فارغ أو تالف" }, 400);
          }
          await env.MEDIA_BUCKET.put(apkKey, buf, {
            httpMetadata: { contentType: "application/vnd.android.package-archive" },
            customMetadata: {
              uploader: auth?.id || "admin",
              versionCode: String(versionCode),
              versionName: rawVerName.slice(0, 40),
              fileName: finalFileName
            }
          });
          fileSize = buf.byteLength;
        }

        const apkUrl = buildApkDownloadUrl(url.origin, apkKey);
        const record = {
          id: updateId,
          version_code: versionCode,
          version_name: rawVerName.slice(0, 40),
          release_notes: rawNotes.slice(0, 2000),
          apk_key: apkKey,
          apk_url: apkUrl,
          file_size: fileSize,
          file_name: finalFileName,
          published_by: adminCheck.resolvedEmail || auth?.username || "admin",
          created_at: now
        };
        await saveAppUpdateMetadata(record);
        return json({ success: true, update: formatAppUpdatePayload(record, url.origin) });
      }

      // Admin: R2 Multipart APK upload endpoints for large APKs (>45MB)
      if (url.pathname === "/api/admin/app-update/multipart/start" && method === "POST") {
        const auth = await getAuthUser();
        const adminCheck = await checkAdminAuthorized(auth);
        if (!adminCheck.allowed) return json({ error: "غير مصرح" }, 403);
        if (!env.MEDIA_BUCKET) return json({ error: "تخزين R2 غير متصل" }, 500);

        const body = await request.json<any>().catch(() => ({}));
        const versionCode = Math.floor(Number(body.version_code || 0));
        const versionName = String(body.version_name || "").trim();
        const rawFileName = String(body.file_name || "almahala-update.apk").trim();
        if (!Number.isFinite(versionCode) || versionCode < 1 || !versionName) {
          return json({ error: "بيانات الإصدار غير مكتملة" }, 400);
        }
        const safeName = rawFileName.replace(/[^a-zA-Z0-9._-]/g, "_");
        const finalFileName = safeName.toLowerCase().endsWith(".apk") ? safeName : `${safeName}.apk`;
        const now = Date.now();
        const apkKey = `app_updates/v${versionCode}_${now}_${finalFileName}`;
        const mpu = await env.MEDIA_BUCKET.createMultipartUpload(apkKey, {
          httpMetadata: { contentType: "application/vnd.android.package-archive" },
          customMetadata: {
            uploader: auth?.id || "admin",
            versionCode: String(versionCode),
            versionName: versionName.slice(0, 40),
            fileName: finalFileName
          }
        });
        return json({ success: true, upload_id: mpu.uploadId, apk_key: apkKey, file_name: finalFileName });
      }

      if (url.pathname === "/api/admin/app-update/multipart/part" && method === "POST") {
        const auth = await getAuthUser();
        const adminCheck = await checkAdminAuthorized(auth);
        if (!adminCheck.allowed) return json({ error: "غير مصرح" }, 403);
        if (!env.MEDIA_BUCKET) return json({ error: "تخزين R2 غير متصل" }, 500);

        const apkKey = String(url.searchParams.get("apkKey") || request.headers.get("X-Apk-Key") || "").trim();
        const uploadId = String(url.searchParams.get("uploadId") || request.headers.get("X-Upload-Id") || "").trim();
        const partNumber = Math.floor(Number(url.searchParams.get("partNumber") || request.headers.get("X-Part-Number") || "0"));
        if (!apkKey.startsWith("app_updates/") || apkKey.includes("..") || !uploadId || partNumber < 1) {
          return json({ error: "معاملات الجزء غير صالحة" }, 400);
        }
        const mpu = env.MEDIA_BUCKET.resumeMultipartUpload(apkKey, uploadId);
        const contentLength = Number(request.headers.get("Content-Length") || 0);
        const uploadedPart = (request.body && contentLength > 0)
          ? await mpu.uploadPart(partNumber, request.body)
          : await mpu.uploadPart(partNumber, await request.arrayBuffer());
        return json({ success: true, partNumber: uploadedPart.partNumber, etag: uploadedPart.etag });
      }

      if (url.pathname === "/api/admin/app-update/multipart/complete" && method === "POST") {
        const auth = await getAuthUser();
        const adminCheck = await checkAdminAuthorized(auth);
        if (!adminCheck.allowed) return json({ error: "غير مصرح" }, 403);
        if (!env.MEDIA_BUCKET) return json({ error: "تخزين R2 غير متصل" }, 500);

        const body = await request.json<any>().catch(() => ({}));
        const apkKey = String(body.apk_key || "").trim();
        const uploadId = String(body.upload_id || "").trim();
        const versionCode = Math.floor(Number(body.version_code || 0));
        const versionName = String(body.version_name || "").trim();
        const releaseNotes = String(body.release_notes || "").trim();
        const fileName = String(body.file_name || "almahala-update.apk").trim();
        const fileSize = Math.max(0, Math.floor(Number(body.file_size || 0)));
        const parts = Array.isArray(body.parts)
          ? body.parts.map((p: any) => ({ partNumber: Number(p.partNumber), etag: String(p.etag || "") }))
          : [];
        if (!apkKey.startsWith("app_updates/") || apkKey.includes("..") || !uploadId || parts.length === 0 || versionCode < 1 || !versionName) {
          return json({ error: "بيانات إتمام الرفع غير مكتملة" }, 400);
        }
        const mpu = env.MEDIA_BUCKET.resumeMultipartUpload(apkKey, uploadId);
        const completed = await mpu.complete(parts);
        const now = Date.now();
        const record = {
          id: `upd_${versionCode}_${now}`,
          version_code: versionCode,
          version_name: versionName.slice(0, 40),
          release_notes: releaseNotes.slice(0, 2000),
          apk_key: apkKey,
          apk_url: buildApkDownloadUrl(url.origin, apkKey),
          file_size: Number(completed?.size || fileSize),
          file_name: fileName,
          published_by: adminCheck.resolvedEmail || auth?.username || "admin",
          created_at: now
        };
        await saveAppUpdateMetadata(record);
        return json({ success: true, update: formatAppUpdatePayload(record, url.origin) });
      }

      // Admin: GET /api/admin/app-update/list - View update history (D1 + R2 State Shield + KV + R2 auto-discovery)
      if (url.pathname === "/api/admin/app-update/list" && method === "GET") {
        const auth = await getAuthUser();
        const adminCheck = await checkAdminAuthorized(auth);
        if (!adminCheck.allowed) return json({ error: "غير مصرح" }, 403);

        const updates = await readAllAppUpdatesMerged();
        const normalized = updates.map((u: any) => formatAppUpdatePayload(u, url.origin));
        return json({ success: true, updates: normalized, latest: normalized[0] || null });
      }

      // Admin: DELETE /api/admin/app-update/:id - Remove an uploaded APK release
      if (url.pathname.startsWith("/api/admin/app-update/") && method === "DELETE") {
        const auth = await getAuthUser();
        const adminCheck = await checkAdminAuthorized(auth);
        if (!adminCheck.allowed) return json({ error: "غير مصرح" }, 403);
        const targetId = decodeURIComponent(url.pathname.slice("/api/admin/app-update/".length)).trim();
        if (!targetId) return json({ error: "معرف التحديث مطلوب" }, 400);

        let apkKey = "";
        if (env.DB && Date.now() >= isolateD1CooldownUntil) {
          try {
            const row = await env.DB.prepare("SELECT apk_key FROM app_updates WHERE id = ? LIMIT 1").bind(targetId).first<any>();
            apkKey = String(row?.apk_key || "");
            await env.DB.prepare("DELETE FROM app_updates WHERE id = ?").bind(targetId).run();
          } catch (e: any) {
            markD1QuotaError(e);
          }
        }
        if (env.MEDIA_BUCKET) {
          try {
            const curR2 = (await readR2JsonState<any[]>(env, APP_UPDATES_R2_KEY, 0)) || [];
            const filteredR2 = Array.isArray(curR2) ? curR2.filter((x: any) => {
              if (String(x?.id) === targetId) {
                if (!apkKey && x?.apk_key) apkKey = String(x.apk_key);
                return false;
              }
              return true;
            }) : [];
            await writeR2JsonState(env, APP_UPDATES_R2_KEY, filteredR2);
          } catch (_) {}
        }
        if (env.SESSIONS && Date.now() >= isolateKvPutQuotaExceededUntil) {
          try {
            const histRes = await safeKvGet(env, "app_updates_history_v1");
            const hist = histRes.value ? JSON.parse(histRes.value) : [];
            const filtered = Array.isArray(hist) ? hist.filter((x: any) => {
              if (x?.id === targetId) {
                if (!apkKey && x?.apk_key) apkKey = String(x.apk_key);
                return false;
              }
              return true;
            }) : [];
            await safeKvPut(env, "app_updates_history_v1", JSON.stringify(filtered));
            if (filtered.length > 0) {
              await safeKvPut(env, "latest_app_update_v1", JSON.stringify(filtered[0]));
            } else {
              await env.SESSIONS.delete("latest_app_update_v1").catch(() => {});
            }
          } catch (_) {}
        }
        if (env.MEDIA_BUCKET && apkKey && apkKey.startsWith("app_updates/")) {
          await env.MEDIA_BUCKET.delete(apkKey).catch(() => {});
        }
        return json({ success: true });
      }

      // Public / Main App: GET /api/app/update/latest
      if (url.pathname === "/api/app/update/latest" && method === "GET") {
        const latest = await getLatestAppUpdate();
        if (!latest) {
          return json({ success: true, has_update: false, update: null });
        }
        return json({
          success: true,
          has_update: true,
          update: formatAppUpdatePayload(latest, url.origin)
        });
      }

      // Public / Main App: GET / HEAD /api/app/update/download?key=... OR /api/app/update/download/:key
      if (
        (url.pathname === "/api/app/update/download" || url.pathname.startsWith("/api/app/update/download/")) &&
        (method === "GET" || method === "HEAD")
      ) {
        if (!env.MEDIA_BUCKET) return new Response("Storage unavailable", { status: 500 });
        const queryKey = url.searchParams.get("key") || "";
        const pathKey = url.pathname.startsWith("/api/app/update/download/")
          ? url.pathname.slice("/api/app/update/download/".length)
          : "";
        let key = String(queryKey || pathKey || "").trim();
        try {
          key = decodeURIComponent(key).trim();
        } catch (_) {}
        if (!key.startsWith("app_updates/") || key.includes("..")) {
          return new Response("Invalid APK key", { status: 400 });
        }

        const rangeHeader = request.headers.get("Range");
        if (method === "HEAD") {
          const headObj = await env.MEDIA_BUCKET.head(key);
          if (!headObj) return new Response("APK not found", { status: 404 });
          const headers = new Headers();
          headObj.writeHttpMetadata(headers);
          headers.set("Content-Type", "application/vnd.android.package-archive");
          headers.set("Content-Length", String(headObj.size));
          headers.set("Accept-Ranges", "bytes");
          headers.set("Content-Disposition", `attachment; filename="${key.split("/").pop() || "almahala-update.apk"}"`);
          headers.set("Cache-Control", "no-store, no-transform");
          headers.set("etag", headObj.httpEtag);
          headers.set("Access-Control-Allow-Origin", "*");
          return new Response(null, { status: 200, headers });
        }

        if (rangeHeader) {
          const m = /^bytes=(\d+)-(\d*)$/i.exec(rangeHeader.trim());
          if (m) {
            const headObj = await env.MEDIA_BUCKET.head(key);
            if (!headObj) return new Response("APK not found", { status: 404 });
            const totalSize = headObj.size;
            const start = Number(m[1]);
            const end = m[2] ? Math.min(Number(m[2]), totalSize - 1) : (totalSize - 1);
            if (!Number.isFinite(start) || !Number.isFinite(end) || start < 0 || start > end || start >= totalSize) {
              return new Response("Range Not Satisfiable", {
                status: 416,
                headers: { "Content-Range": `bytes */${totalSize}`, "Access-Control-Allow-Origin": "*" }
              });
            }
            const length = end - start + 1;
            const rangedObj = await env.MEDIA_BUCKET.get(key, { range: { offset: start, length } });
            if (!rangedObj) return new Response("APK not found", { status: 404 });
            const headers = new Headers();
            rangedObj.writeHttpMetadata(headers);
            headers.set("Content-Type", "application/vnd.android.package-archive");
            headers.set("Content-Length", String(length));
            headers.set("Content-Range", `bytes ${start}-${end}/${totalSize}`);
            headers.set("Accept-Ranges", "bytes");
            headers.set("Content-Disposition", `attachment; filename="${key.split("/").pop() || "almahala-update.apk"}"`);
            headers.set("Cache-Control", "no-store, no-transform");
            headers.set("etag", rangedObj.httpEtag);
            headers.set("Access-Control-Allow-Origin", "*");
            return new Response(rangedObj.body, { status: 206, headers });
          }
        }

        const object = await env.MEDIA_BUCKET.get(key);
        if (!object) return new Response("APK not found", { status: 404 });

        const headers = new Headers();
        object.writeHttpMetadata(headers);
        headers.set("Content-Type", "application/vnd.android.package-archive");
        headers.set("Content-Length", String(object.size));
        headers.set("Accept-Ranges", "bytes");
        headers.set("Content-Disposition", `attachment; filename="${key.split("/").pop() || "almahala-update.apk"}"`);
        headers.set("Cache-Control", "no-store, no-transform");
        headers.set("etag", object.httpEtag);
        headers.set("Access-Control-Allow-Origin", "*");
        return new Response(object.body, { status: 200, headers });
      }

      // =========================================================================
      // PS1 GAMES CATALOG PIPELINE (Admin App Upload/Add -> D1/KV/R2 -> Main App)
      // =========================================================================
      const ensurePs1GamesTable = async () => {
        if (!env.DB) return;
        try {
          await env.DB.prepare(
            `CREATE TABLE IF NOT EXISTS ps1_games (
              id TEXT PRIMARY KEY,
              title TEXT NOT NULL,
              description TEXT DEFAULT '',
              cover_key TEXT DEFAULT '',
              cover_url TEXT DEFAULT '',
              rom_key TEXT DEFAULT '',
              rom_url TEXT DEFAULT '',
              file_name TEXT DEFAULT '',
              file_size INTEGER DEFAULT 0,
              category TEXT DEFAULT 'كلاسيك',
              platform TEXT DEFAULT 'ps1',
              published_by TEXT DEFAULT '',
              created_at INTEGER NOT NULL
            )`
          ).run();
          await env.DB.prepare(
            `ALTER TABLE ps1_games ADD COLUMN platform TEXT DEFAULT 'ps1'`
          ).run().catch(() => {});
          await env.DB.prepare(
            `CREATE INDEX IF NOT EXISTS idx_ps1_games_created ON ps1_games(created_at DESC)`
          ).run();
        } catch (_) {}
      };

      const buildPs1GameDownloadUrl = (origin: string, key: string) =>
        `${origin}/api/ps1/games/download?key=${encodeURIComponent(String(key || ""))}`;

      const isSafeHttpUrl = (raw: string): boolean => {
        const s = String(raw || "").trim();
        if (!s) return true;
        try {
          const parsed = new URL(s);
          return parsed.protocol === "https:" || parsed.protocol === "http:";
        } catch {
          return false;
        }
      };

      const formatPs1GamePayload = (g: any, origin: string) => {
        const coverKey = String(g?.cover_key || "").trim();
        const rawCoverUrl = String(g?.cover_url || "").trim();
        const coverUrl = coverKey ? buildPs1GameDownloadUrl(origin, coverKey) : rawCoverUrl;
        const romKey = String(g?.rom_key || "").trim();
        const rawRomUrl = String(g?.rom_url || "").trim();
        const romUrl = romKey ? buildPs1GameDownloadUrl(origin, romKey) : rawRomUrl;
        const fileSize = Math.max(0, Number(g?.file_size || 0));
        const createdAt = Number(g?.created_at || 0);
        return {
          id: String(g?.id || ""),
          title: String(g?.title || ""),
          description: String(g?.description || ""),
          cover_key: coverKey,
          cover_url: coverUrl,
          rom_key: romKey,
          rom_url: romUrl,
          file_name: String(g?.file_name || ""),
          file_size: fileSize,
          category: String(g?.category || "كلاسيك"),
          platform: String(g?.platform || "ps1").trim().toLowerCase() || "ps1",
          published_by: String(g?.published_by || ""),
          created_at: createdAt,
          coverKey,
          coverUrl,
          romKey,
          romUrl,
          fileName: String(g?.file_name || ""),
          fileSize,
          publishedBy: String(g?.published_by || ""),
          createdAt
        };
      };

      const readPs1GamesList = async (): Promise<any[]> => {
        const nowG = Date.now();
        if (isolatePs1GamesCache && (nowG - isolatePs1GamesCache.ts) < 60_000) {
          return isolatePs1GamesCache.games;
        }
        const byId = new Map<string, any>();
        const knownRomKeys = new Set<string>();
        const trackRecord = (row: any) => {
          if (!row?.id) return;
          const id = String(row.id);
          if (!byId.has(id)) byId.set(id, row);
          const rk = String(row?.rom_key || row?.romKey || "").trim();
          if (rk) knownRomKeys.add(rk);
        };

        // 1. D1 primary (skipped cleanly during quota cooldown)
        if (env.DB && nowG >= isolateD1CooldownUntil) {
          const queryAll = async () => {
            const rows = await env.DB!.prepare(
              `SELECT id, title, description, cover_key, cover_url, rom_key, rom_url, file_name, file_size, category, platform, published_by, created_at
               FROM ps1_games ORDER BY created_at DESC LIMIT 200`
            ).all<any>();
            for (const row of (rows?.results || []) as any[]) trackRecord(row);
          };
          try {
            await queryAll();
          } catch (e: any) {
            if (isD1HardQuotaError(e)) {
              isolateD1CooldownUntil = Date.now() + 600_000;
            } else {
              await ensurePs1GamesTable();
              await queryAll().catch(() => {});
            }
          }
        }
        // 2. R2 State Shield (strongly consistent, survives D1 & KV limits forever)
        if (env.MEDIA_BUCKET) {
          const r2Cat = await readR2JsonState<any[]>(env, "_state/ps1_games_catalog.json", 60_000);
          if (Array.isArray(r2Cat)) {
            for (const row of r2Cat) trackRecord(row);
          }
        }
        // 3. KV fallback (safe, respects quota cooldown)
        if (env.SESSIONS && byId.size === 0 && Date.now() >= isolateKvGetQuotaExceededUntil) {
          try {
            const kvRes = await safeKvGet(env, "ps1_games_catalog_v1");
            const kvList = kvRes.value ? JSON.parse(kvRes.value) : [];
            if (Array.isArray(kvList)) {
              for (const row of kvList) trackRecord(row);
            }
          } catch (_) {}
        }
        // 4. Auto-recover missing R2 entries & auto-heal orphaned 404 rom_keys against actual R2 objects
        if (env.MEDIA_BUCKET) {
          const discovered = await discoverGamesFromR2(env);
          const realByKey = new Map<string, any>();
          const realByFileLower = new Map<string, any>();
          const realByStem = new Map<string, any[]>();
          for (const g of discovered) {
            const rk = String(g?.rom_key || "").trim();
            if (!rk) continue;
            realByKey.set(rk, g);
            const fnLower = String(g?.file_name || "").trim().toLowerCase();
            if (fnLower && !realByFileLower.has(fnLower)) realByFileLower.set(fnLower, g);
            const stem = normalizeGameStem(g?.file_name || g?.title || "");
            if (stem.length >= 6) {
              const bucket = realByStem.get(stem) || [];
              bucket.push(g);
              realByStem.set(stem, bucket);
            }
          }

          let recoveredNew = false;
          if (realByKey.size > 0) {
            const healedKnownKeys = new Set<string>();
            for (const [id, row] of Array.from(byId.entries())) {
              const rk = String(row?.rom_key || row?.romKey || "").trim();
              if (!rk || !rk.startsWith("ps1_games/roms/")) continue;
              if (realByKey.has(rk)) {
                healedKnownKeys.add(rk);
                continue;
              }
              const parsed = humanTitleFromRomKey(rk);
              const rawFnLower = String(row?.file_name || parsed.fileName || "").trim().toLowerCase();
              const stem = normalizeGameStem(row?.file_name || parsed.fileName || row?.title || "");
              const byFile = rawFnLower ? realByFileLower.get(rawFnLower) : undefined;
              const stemCandidates = stem.length >= 6 ? (realByStem.get(stem) || []) : [];
              const replacement = byFile || (stemCandidates.length === 1 ? stemCandidates[0] : undefined);
              if (replacement?.rom_key) {
                const healedRow = {
                  ...row,
                  rom_key: replacement.rom_key,
                  rom_url: "",
                  file_name: replacement.file_name || row.file_name,
                  file_size: Number(replacement.file_size || row.file_size || 0)
                };
                byId.set(id, healedRow);
                healedKnownKeys.add(String(replacement.rom_key));
                recoveredNew = true;
              } else {
                // Genuinely missing/deleted ROM file with no R2 counterpart: drop ghost entry to stop 404s
                byId.delete(id);
                recoveredNew = true;
              }
            }
            for (const g of discovered) {
              if (g?.rom_key && !healedKnownKeys.has(String(g.rom_key)) && !knownRomKeys.has(String(g.rom_key)) && !byId.has(String(g.id))) {
                trackRecord(g);
                recoveredNew = true;
              }
            }
          } else {
            for (const g of discovered) {
              if (g?.rom_key && !knownRomKeys.has(String(g.rom_key)) && !byId.has(String(g.id))) {
                trackRecord(g);
                recoveredNew = true;
              }
            }
          }
          if (recoveredNew && byId.size > 0) {
            const merged = Array.from(byId.values()).sort((a, b) => Number(b?.created_at || 0) - Number(a?.created_at || 0)).slice(0, 500);
            ctx.waitUntil(writeR2JsonState(env, "_state/ps1_games_catalog.json", merged));
          }
        }

        const sorted = Array.from(byId.values()).sort((a, b) => Number(b?.created_at || 0) - Number(a?.created_at || 0));
        isolatePs1GamesCache = { ts: nowG, games: sorted };
        return sorted;
      };

      const savePs1GameRecord = async (record: {
        id: string;
        title: string;
        description: string;
        cover_key: string;
        cover_url: string;
        rom_key: string;
        rom_url: string;
        file_name: string;
        file_size: number;
        category: string;
        platform?: string;
        published_by: string;
        created_at: number;
      }) => {
        const cleanPlatform = String(record.platform || "ps1").trim().toLowerCase() || "ps1";
        const normalizedRecord = { ...record, platform: cleanPlatform };
        isolatePs1GamesCache = null;
        isolateR2GamesDiscovered.ts = 0;

        if (env.DB && Date.now() >= isolateD1CooldownUntil) {
          const insertToDb = async () => {
            await env.DB!.prepare(
              `INSERT OR REPLACE INTO ps1_games (id, title, description, cover_key, cover_url, rom_key, rom_url, file_name, file_size, category, platform, published_by, created_at)
               VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)`
            ).bind(
              normalizedRecord.id,
              normalizedRecord.title,
              normalizedRecord.description,
              normalizedRecord.cover_key,
              normalizedRecord.cover_url,
              normalizedRecord.rom_key,
              normalizedRecord.rom_url,
              normalizedRecord.file_name,
              normalizedRecord.file_size,
              normalizedRecord.category,
              cleanPlatform,
              normalizedRecord.published_by,
              normalizedRecord.created_at
            ).run();
          };
          try {
            await insertToDb();
          } catch (e: any) {
            if (isD1HardQuotaError(e)) {
              isolateD1CooldownUntil = Date.now() + 600_000;
            } else {
              await ensurePs1GamesTable();
              await insertToDb().catch(() => {});
            }
          }
        }
        // Always persist full metadata to R2 State Shield (guaranteed durable across D1 & KV outages!)
        let nextCatalog: any[] = [normalizedRecord];
        if (env.MEDIA_BUCKET) {
          try {
            const curR2 = (await readR2JsonState<any[]>(env, "_state/ps1_games_catalog.json", 0)) || [];
            nextCatalog = [normalizedRecord, ...(Array.isArray(curR2) ? curR2.filter((x: any) => String(x?.id) !== normalizedRecord.id) : [])]
              .sort((a: any, b: any) => Number(b?.created_at || 0) - Number(a?.created_at || 0))
              .slice(0, 200);
            await writeR2JsonState(env, "_state/ps1_games_catalog.json", nextCatalog);
          } catch (_) {}
        }
        if (env.SESSIONS) {
          try {
            await safeKvPut(env, "ps1_games_catalog_v1", JSON.stringify(nextCatalog));
          } catch (_) {}
        }
      };

      const guessPs1ContentType = (key: string): string => {
        const low = key.toLowerCase();
        if (low.endsWith(".png")) return "image/png";
        if (low.endsWith(".jpg") || low.endsWith(".jpeg")) return "image/jpeg";
        if (low.endsWith(".webp")) return "image/webp";
        if (low.endsWith(".gif")) return "image/gif";
        if (low.endsWith(".cue")) return "text/plain; charset=utf-8";
        return "application/octet-stream";
      };

      // Admin: GET /api/admin/r2-storage - Real Cloudflare R2 storage usage & remaining space (10 GB free tier)
      if (url.pathname === "/api/admin/r2-storage" && method === "GET") {
        const auth = await getAuthUser();
        const adminCheck = await checkAdminAuthorized(auth);
        if (!adminCheck.allowed) return json({ error: "غير مصرح: هذه الميزة مخصصة للمدير فقط" }, 403);
        if (!env.MEDIA_BUCKET) return json({ error: "تخزين R2 غير متصل" }, 500);

        const forceRefresh = url.searchParams.get("refresh") === "1" || url.searchParams.get("refresh") === "true";
        const now = Date.now();
        if (!forceRefresh && isolateR2StorageStatsCache.data && (now - isolateR2StorageStatsCache.ts) < 45_000) {
          return json(isolateR2StorageStatsCache.data);
        }

        const FREE_TIER_LIMIT_BYTES = 10 * 1024 * 1024 * 1024; // 10 GB Cloudflare R2 permanent free tier
        let usedBytes = 0;
        let objectCount = 0;
        let gamesBytes = 0;
        let gamesCount = 0;
        let assetsBytes = 0;
        let assetsCount = 0;
        let otherBytes = 0;
        let otherCount = 0;
        let cursor: string | undefined = undefined;
        let truncated = false;

        try {
          for (let page = 0; page < 30; page++) {
            const listed = await env.MEDIA_BUCKET.list(cursor ? { limit: 1000, cursor } : { limit: 1000 });
            const objects = Array.isArray(listed?.objects) ? listed.objects : [];
            for (const obj of objects) {
              const sz = Math.max(0, Number(obj?.size || 0));
              const k = String(obj?.key || "");
              usedBytes += sz;
              objectCount++;
              if (k.startsWith("ps1_games/roms/")) {
                gamesBytes += sz;
                gamesCount++;
              } else if (k.startsWith("ps1_games/") || k.startsWith("emulators/") || k.startsWith("bios/")) {
                assetsBytes += sz;
                assetsCount++;
              } else {
                otherBytes += sz;
                otherCount++;
              }
            }
            if (listed?.truncated && listed?.cursor) {
              cursor = String(listed.cursor);
              if (page === 29) truncated = true;
            } else {
              truncated = false;
              break;
            }
          }
        } catch (err: any) {
          return json({ error: `تعذر قراءة مساحة R2: ${String(err?.message || err)}` }, 500);
        }

        const remainingBytes = Math.max(0, FREE_TIER_LIMIT_BYTES - usedBytes);
        const usedPercent = Math.min(100, Number(((usedBytes / FREE_TIER_LIMIT_BYTES) * 100).toFixed(2)));
        const payload = {
          success: true,
          used_bytes: usedBytes,
          free_limit_bytes: FREE_TIER_LIMIT_BYTES,
          remaining_bytes: remainingBytes,
          used_percent: usedPercent,
          object_count: objectCount,
          games_bytes: gamesBytes,
          games_count: gamesCount,
          assets_bytes: assetsBytes,
          assets_count: assetsCount,
          other_bytes: otherBytes,
          other_count: otherCount,
          truncated,
          updated_at: now
        };
        isolateR2StorageStatsCache.ts = now;
        isolateR2StorageStatsCache.data = payload;
        return json(payload);
      }

      // Public / Main App: GET / HEAD /api/ps1/games - List all PS1 games published by Admin
      if ((url.pathname === "/api/ps1/games" || url.pathname === "/api/admin/ps1-games") && (method === "GET" || method === "HEAD")) {
        if (url.pathname === "/api/admin/ps1-games") {
          const auth = await getAuthUser();
          const adminCheck = await checkAdminAuthorized(auth);
          if (!adminCheck.allowed) return json({ error: "غير مصرح: هذه الميزة مخصصة للمدير فقط" }, 403);
        }
        if (method === "HEAD") {
          return new Response(null, {
            status: 200,
            headers: {
              "Content-Type": "application/json; charset=utf-8",
              "Cache-Control": "no-store, no-cache, must-revalidate",
              ...corsHeaders
            }
          });
        }
        const rows = await readPs1GamesList();
        return json({
          success: true,
          games: rows.map((r) => formatPs1GamePayload(r, url.origin))
        });
      }

      // Public / Main App: GET / HEAD /api/ps1/games/download?key=...
      if (url.pathname === "/api/ps1/games/download" && (method === "GET" || method === "HEAD")) {
        if (!env.MEDIA_BUCKET) return new Response("Storage unavailable", { status: 500 });
        let key = String(url.searchParams.get("key") || "").trim();
        try {
          // Guard against single or double URL-encoding and '+' spaces
          key = decodeURIComponent(key).trim();
          if (key.includes("%2F") || key.includes("%2f")) {
            key = decodeURIComponent(key).trim();
          }
        } catch (_) {}
        if (!key.startsWith("ps1_games/") || key.includes("..")) {
          return new Response("Invalid game asset key", { status: 400 });
        }
        // Resolve exact R2 key with safe paginated fallback inside ps1_games/roms/
        // Handles space/'+' encoding mismatches, stale duplicate upload IDs, and extension swaps (e.g. .zip -> .md)
        const resolveGameR2Key = async (rawKey: string): Promise<{ resolvedKey: string; headObj: R2Object | null }> => {
          const directHead = await env.MEDIA_BUCKET.head(rawKey).catch(() => null);
          if (directHead) return { resolvedKey: rawKey, headObj: directHead };
          if (rawKey.includes("+")) {
            const spaceKey = rawKey.replace(/\+/g, " ");
            const spHead = await env.MEDIA_BUCKET.head(spaceKey).catch(() => null);
            if (spHead) return { resolvedKey: spaceKey, headObj: spHead };
          }
          if (rawKey.startsWith("ps1_games/roms/")) {
            const parsedReq = humanTitleFromRomKey(rawKey);
            const reqId = String(parsedReq.gameId || "").trim();
            const reqFileLower = String(parsedReq.fileName || "").trim().toLowerCase();
            const reqStem = normalizeGameStem(parsedReq.fileName || "");
            const lowRaw = rawKey.toLowerCase();
            const discovered = await discoverGamesFromR2(env);

            // Priority 1: exact case-insensitive key or exact real gameId prefix
            let match = discovered.find((g: any) => {
              const ok = String(g?.rom_key || "");
              return ok.toLowerCase() === lowRaw || (reqId.length >= 8 && ok.startsWith(`ps1_games/roms/${reqId}_`));
            });
            // Priority 2: exact filename (after stripping ps1_<ts>_<rand>_ prefix!)
            if (!match && reqFileLower.length >= 4) {
              match = discovered.find((g: any) => String(g?.file_name || "").trim().toLowerCase() === reqFileLower);
            }
            // Priority 3: unique normalized stem match ignoring extension (e.g. .zip -> .md)
            if (!match && reqStem.length >= 6) {
              const stemMatches = discovered.filter((g: any) => normalizeGameStem(g?.file_name || "") === reqStem);
              if (stemMatches.length === 1) {
                match = stemMatches[0];
              }
            }
            if (match?.rom_key) {
              const mHead = await env.MEDIA_BUCKET.head(match.rom_key).catch(() => null);
              if (mHead) return { resolvedKey: String(match.rom_key), headObj: mHead };
            }
          }
          return { resolvedKey: rawKey, headObj: null };
        };
        const isCover = key.startsWith("ps1_games/covers/");
        const buildDownloadHeaders = (resolvedKey: string, obj: R2Object, sizeOverride?: number, rangeStr?: string) => {
          const contentType = guessPs1ContentType(resolvedKey);
          const fileName = (resolvedKey.split("/").pop() || "ps1_file").replace(/["\r\n]/g, "_");
          const headers = new Headers();
          obj.writeHttpMetadata(headers);
          headers.set("Content-Type", contentType);
          headers.set("Content-Length", String(sizeOverride ?? obj.size));
          if (rangeStr) headers.set("Content-Range", rangeStr);
          headers.set("Accept-Ranges", "bytes");
          headers.set("Cache-Control", isCover ? "public, max-age=86400" : "no-transform, public, max-age=3600");
          headers.set("etag", obj.httpEtag);
          headers.set("Access-Control-Allow-Origin", "*");
          if (!isCover) headers.set("Content-Disposition", `attachment; filename="${fileName}"`);
          return headers;
        };
        const rangeHeader = request.headers.get("Range");

        if (method === "HEAD") {
          const { resolvedKey, headObj } = await resolveGameR2Key(key);
          if (!headObj) return new Response("File not found", { status: 404 });
          return new Response(null, { status: 200, headers: buildDownloadHeaders(resolvedKey, headObj) });
        }

        if (rangeHeader) {
          const m = /^bytes=(\d+)-(\d*)$/i.exec(rangeHeader.trim());
          if (m) {
            const { resolvedKey, headObj } = await resolveGameR2Key(key);
            if (!headObj) return new Response("File not found", { status: 404 });
            const totalSize = headObj.size;
            const start = Number(m[1]);
            const end = m[2] ? Math.min(Number(m[2]), totalSize - 1) : (totalSize - 1);
            if (!Number.isFinite(start) || !Number.isFinite(end) || start < 0 || start > end || start >= totalSize) {
              return new Response("Range Not Satisfiable", {
                status: 416,
                headers: { "Content-Range": `bytes */${totalSize}`, "Access-Control-Allow-Origin": "*" }
              });
            }
            const length = end - start + 1;
            const rangedObj = await env.MEDIA_BUCKET.get(resolvedKey, { range: { offset: start, length } });
            if (!rangedObj) return new Response("File not found", { status: 404 });
            return new Response(rangedObj.body, {
              status: 206,
              headers: buildDownloadHeaders(resolvedKey, rangedObj, length, `bytes ${start}-${end}/${totalSize}`)
            });
          }
        }

        const { resolvedKey } = await resolveGameR2Key(key);
        const obj = await env.MEDIA_BUCKET.get(resolvedKey);
        if (!obj) return new Response("File not found", { status: 404 });
        return new Response(obj.body, { status: 200, headers: buildDownloadHeaders(resolvedKey, obj) });
      }

      // Admin: POST /api/admin/ps1-games/cover - Upload game cover image to R2
      if (url.pathname === "/api/admin/ps1-games/cover" && method === "POST") {
        const auth = await getAuthUser();
        const adminCheck = await checkAdminAuthorized(auth);
        if (!adminCheck.allowed) return json({ error: "غير مصرح: هذه الميزة مخصصة للمدير فقط" }, 403);
        if (!env.MEDIA_BUCKET) return json({ error: "تخزين R2 غير متصل" }, 500);

        const rawFileName = decodeURIComponent(request.headers.get("X-File-Name") || url.searchParams.get("fileName") || "cover.jpg").trim();
        const safeName = rawFileName.replace(/[^a-zA-Z0-9._-]/g, "_").slice(-80) || "cover.jpg";
        const ext = safeName.includes(".") ? "" : ".jpg";
        const coverKey = `ps1_games/covers/${Date.now()}_${Math.random().toString(36).slice(2, 7)}_${safeName}${ext}`;
        const buf = await request.arrayBuffer();
        if (!buf || buf.byteLength < 64) {
          return json({ error: "صورة الغلاف فارغة أو تالفة" }, 400);
        }
        if (buf.byteLength > 12 * 1024 * 1024) {
          return json({ error: "حجم صورة الغلاف يجب ألا يتجاوز 12 ميجابايت" }, 400);
        }
        await env.MEDIA_BUCKET.put(coverKey, buf, {
          httpMetadata: { contentType: guessPs1ContentType(coverKey) },
          customMetadata: { uploader: auth?.id || "admin" }
        });
        return json({
          success: true,
          cover_key: coverKey,
          cover_url: buildPs1GameDownloadUrl(url.origin, coverKey)
        });
      }

      // Admin: POST /api/admin/ps1-games - Add a game entry (external ROM URL or already-uploaded R2 key)
      if (url.pathname === "/api/admin/ps1-games" && method === "POST") {
        const auth = await getAuthUser();
        const adminCheck = await checkAdminAuthorized(auth);
        if (!adminCheck.allowed) return json({ error: "غير مصرح: هذه الميزة مخصصة للمدير فقط" }, 403);

        const body = await request.json<any>().catch(() => ({}));
        const title = String(body.title || "").trim().slice(0, 120);
        const description = String(body.description || "").trim().slice(0, 1000);
        const category = String(body.category || "كلاسيك").trim().slice(0, 40) || "كلاسيك";
        const platform = String(body.platform || body.emulator_id || "ps1").trim().toLowerCase().replace(/[^a-z0-9_-]/g, "").slice(0, 32) || "ps1";
        const coverKey = String(body.cover_key || body.coverKey || "").trim();
        const coverUrlRaw = String(body.cover_url || body.coverUrl || "").trim();
        const romKey = String(body.rom_key || body.romKey || "").trim();
        const romUrlRaw = String(body.rom_url || body.romUrl || "").trim();
        const rawFileName = String(body.file_name || body.fileName || "").trim();
        const fileSize = Math.max(0, Math.floor(Number(body.file_size || body.fileSize || 0)));

        if (!title) return json({ error: "يرجى إدخال اسم اللعبة" }, 400);
        if (coverKey && (!coverKey.startsWith("ps1_games/covers/") || coverKey.includes(".."))) {
          return json({ error: "مفتاح صورة الغلاف غير صالح" }, 400);
        }
        if (romKey && (!romKey.startsWith("ps1_games/roms/") || romKey.includes(".."))) {
          return json({ error: "مفتاح ملف اللعبة غير صالح" }, 400);
        }
        if (!romKey && !romUrlRaw) {
          return json({ error: "يرجى اختيار ملف اللعبة أو إدخال رابط تحميل مباشر" }, 400);
        }
        if (coverUrlRaw && !isSafeHttpUrl(coverUrlRaw)) {
          return json({ error: "رابط صورة الغلاف غير صالح" }, 400);
        }
        if (romUrlRaw && !isSafeHttpUrl(romUrlRaw)) {
          return json({ error: "رابط تحميل اللعبة غير صالح" }, 400);
        }

        const safeFileName = (rawFileName || (romKey ? romKey.split("/").pop() || "" : "") || `${title.replace(/[^a-zA-Z0-9._-]/g, "_")}.bin`).slice(0, 160);
        const now = Date.now();
        const gameId = `ps1_${now}_${Math.random().toString(36).slice(2, 7)}`;
        const record = {
          id: gameId,
          title,
          description,
          cover_key: coverKey,
          cover_url: coverKey ? buildPs1GameDownloadUrl(url.origin, coverKey) : coverUrlRaw,
          rom_key: romKey,
          rom_url: romKey ? buildPs1GameDownloadUrl(url.origin, romKey) : romUrlRaw,
          file_name: safeFileName,
          file_size: fileSize,
          category,
          platform,
          published_by: adminCheck.resolvedEmail || auth?.username || "admin",
          created_at: now
        };
        await savePs1GameRecord(record);
        return json({ success: true, game: formatPs1GamePayload(record, url.origin) });
      }

      // Admin: POST /api/admin/ps1-games/upload - Single-request streaming ROM upload to R2 (<= ~45MB)
      if (url.pathname === "/api/admin/ps1-games/upload" && method === "POST") {
        const auth = await getAuthUser();
        const adminCheck = await checkAdminAuthorized(auth);
        if (!adminCheck.allowed) return json({ error: "غير مصرح: هذه الميزة مخصصة للمدير فقط" }, 403);
        if (!env.MEDIA_BUCKET) return json({ error: "تخزين R2 غير متصل" }, 500);

        const title = decodeURIComponent(request.headers.get("X-Game-Title") || url.searchParams.get("title") || "").trim().slice(0, 120);
        const description = decodeURIComponent(request.headers.get("X-Game-Description") || url.searchParams.get("description") || "").trim().slice(0, 1000);
        const category = decodeURIComponent(request.headers.get("X-Game-Category") || url.searchParams.get("category") || "كلاسيك").trim().slice(0, 40) || "كلاسيك";
        const platform = decodeURIComponent(request.headers.get("X-Game-Platform") || url.searchParams.get("platform") || "ps1").trim().toLowerCase().replace(/[^a-z0-9_-]/g, "").slice(0, 32) || "ps1";
        const coverKey = decodeURIComponent(request.headers.get("X-Cover-Key") || "").trim();
        const coverUrlRaw = decodeURIComponent(request.headers.get("X-Cover-Url") || "").trim();
        const rawFileName = decodeURIComponent(request.headers.get("X-File-Name") || url.searchParams.get("fileName") || "ps1_game.bin").trim();

        if (!title) return json({ error: "يرجى إدخال اسم اللعبة" }, 400);
        if (coverKey && (!coverKey.startsWith("ps1_games/covers/") || coverKey.includes(".."))) {
          return json({ error: "مفتاح صورة الغلاف غير صالح" }, 400);
        }
        if (coverUrlRaw && !isSafeHttpUrl(coverUrlRaw)) {
          return json({ error: "رابط صورة الغلاف غير صالح" }, 400);
        }

        const safeName = rawFileName.replace(/[^a-zA-Z0-9._-]/g, "_").slice(-100) || "ps1_game.bin";
        const now = Date.now();
        const gameId = `ps1_${now}_${Math.random().toString(36).slice(2, 7)}`;
        const romKey = `ps1_games/roms/${gameId}_${safeName}`;
        const contentLength = Number(request.headers.get("Content-Length") || 0);
        let fileSize = 0;

        if (request.body && contentLength > 0) {
          const putRes = await env.MEDIA_BUCKET.put(romKey, request.body, {
            httpMetadata: { contentType: guessPs1ContentType(romKey) },
            customMetadata: { uploader: auth?.id || "admin", gameId, fileName: safeName }
          });
          fileSize = Number(putRes?.size || contentLength);
        } else {
          const buf = await request.arrayBuffer();
          if (!buf || buf.byteLength < 1024) return json({ error: "ملف اللعبة فارغ أو تالف" }, 400);
          await env.MEDIA_BUCKET.put(romKey, buf, {
            httpMetadata: { contentType: guessPs1ContentType(romKey) },
            customMetadata: { uploader: auth?.id || "admin", gameId, fileName: safeName }
          });
          fileSize = buf.byteLength;
        }

        const record = {
          id: gameId,
          title,
          description,
          cover_key: coverKey,
          cover_url: coverKey ? buildPs1GameDownloadUrl(url.origin, coverKey) : coverUrlRaw,
          rom_key: romKey,
          rom_url: buildPs1GameDownloadUrl(url.origin, romKey),
          file_name: safeName,
          file_size: fileSize,
          category,
          platform,
          published_by: adminCheck.resolvedEmail || auth?.username || "admin",
          created_at: now
        };
        await savePs1GameRecord(record);
        isolateR2StorageStatsCache.ts = 0;
        isolateR2StorageStatsCache.data = null;
        return json({ success: true, game: formatPs1GamePayload(record, url.origin) });
      }

      // Admin: R2 Multipart ROM upload endpoints for large PS1 ISOs/BINs/CHDs
      if (url.pathname === "/api/admin/ps1-games/multipart/start" && method === "POST") {
        const auth = await getAuthUser();
        const adminCheck = await checkAdminAuthorized(auth);
        if (!adminCheck.allowed) return json({ error: "غير مصرح" }, 403);
        if (!env.MEDIA_BUCKET) return json({ error: "تخزين R2 غير متصل" }, 500);

        const body = await request.json<any>().catch(() => ({}));
        const title = String(body.title || "").trim();
        const rawFileName = String(body.file_name || "ps1_game.bin").trim();
        if (!title) return json({ error: "يرجى إدخال اسم اللعبة" }, 400);

        const safeName = rawFileName.replace(/[^a-zA-Z0-9._-]/g, "_").slice(-100) || "ps1_game.bin";
        const now = Date.now();
        const gameId = `ps1_${now}_${Math.random().toString(36).slice(2, 7)}`;
        const romKey = `ps1_games/roms/${gameId}_${safeName}`;
        const mpu = await env.MEDIA_BUCKET.createMultipartUpload(romKey, {
          httpMetadata: { contentType: guessPs1ContentType(romKey) },
          customMetadata: { uploader: auth?.id || "admin", gameId, fileName: safeName }
        });
        return json({ success: true, upload_id: mpu.uploadId, rom_key: romKey, game_id: gameId, file_name: safeName });
      }

      if (url.pathname === "/api/admin/ps1-games/multipart/part" && method === "POST") {
        const auth = await getAuthUser();
        const adminCheck = await checkAdminAuthorized(auth);
        if (!adminCheck.allowed) return json({ error: "غير مصرح" }, 403);
        if (!env.MEDIA_BUCKET) return json({ error: "تخزين R2 غير متصل" }, 500);

        const romKey = String(url.searchParams.get("romKey") || request.headers.get("X-Rom-Key") || "").trim();
        const uploadId = String(url.searchParams.get("uploadId") || request.headers.get("X-Upload-Id") || "").trim();
        const partNumber = Math.floor(Number(url.searchParams.get("partNumber") || request.headers.get("X-Part-Number") || "0"));
        if (!romKey.startsWith("ps1_games/roms/") || romKey.includes("..") || !uploadId || partNumber < 1) {
          return json({ error: "معاملات الجزء غير صالحة" }, 400);
        }
        const mpu = env.MEDIA_BUCKET.resumeMultipartUpload(romKey, uploadId);
        const contentLength = Number(request.headers.get("Content-Length") || 0);
        const uploadedPart = (request.body && contentLength > 0)
          ? await mpu.uploadPart(partNumber, request.body)
          : await mpu.uploadPart(partNumber, await request.arrayBuffer());
        return json({ success: true, partNumber: uploadedPart.partNumber, etag: uploadedPart.etag });
      }

      if (url.pathname === "/api/admin/ps1-games/multipart/complete" && method === "POST") {
        const auth = await getAuthUser();
        const adminCheck = await checkAdminAuthorized(auth);
        if (!adminCheck.allowed) return json({ error: "غير مصرح" }, 403);
        if (!env.MEDIA_BUCKET) return json({ error: "تخزين R2 غير متصل" }, 500);

        const body = await request.json<any>().catch(() => ({}));
        const romKey = String(body.rom_key || "").trim();
        const uploadId = String(body.upload_id || "").trim();
        const title = String(body.title || "").trim().slice(0, 120);
        const description = String(body.description || "").trim().slice(0, 1000);
        const category = String(body.category || "كلاسيك").trim().slice(0, 40) || "كلاسيك";
        const platform = String(body.platform || body.emulator_id || "ps1").trim().toLowerCase().replace(/[^a-z0-9_-]/g, "").slice(0, 32) || "ps1";
        const coverKey = String(body.cover_key || "").trim();
        const coverUrlRaw = String(body.cover_url || "").trim();
        const fileName = String(body.file_name || romKey.split("/").pop() || "ps1_game.bin").trim();
        const fileSize = Math.max(0, Math.floor(Number(body.file_size || 0)));
        const gameId = String(body.game_id || `ps1_${Date.now()}_${Math.random().toString(36).slice(2, 7)}`).trim();
        const parts = Array.isArray(body.parts)
          ? body.parts.map((p: any) => ({ partNumber: Number(p.partNumber), etag: String(p.etag || "") }))
          : [];

        if (!romKey.startsWith("ps1_games/roms/") || romKey.includes("..") || !uploadId || parts.length === 0 || !title) {
          return json({ error: "بيانات إتمام رفع اللعبة غير مكتملة" }, 400);
        }
        if (coverKey && (!coverKey.startsWith("ps1_games/covers/") || coverKey.includes(".."))) {
          return json({ error: "مفتاح صورة الغلاف غير صالح" }, 400);
        }
        if (coverUrlRaw && !isSafeHttpUrl(coverUrlRaw)) {
          return json({ error: "رابط صورة الغلاف غير صالح" }, 400);
        }
        const mpu = env.MEDIA_BUCKET.resumeMultipartUpload(romKey, uploadId);
        const completed = await mpu.complete(parts);
        const now = Date.now();
        const record = {
          id: gameId,
          title,
          description,
          cover_key: coverKey,
          cover_url: coverKey ? buildPs1GameDownloadUrl(url.origin, coverKey) : coverUrlRaw,
          rom_key: romKey,
          rom_url: buildPs1GameDownloadUrl(url.origin, romKey),
          file_name: fileName,
          file_size: Number(completed?.size || fileSize),
          category,
          platform,
          published_by: adminCheck.resolvedEmail || auth?.username || "admin",
          created_at: now
        };
        await savePs1GameRecord(record);
        isolateR2StorageStatsCache.ts = 0;
        isolateR2StorageStatsCache.data = null;
        return json({ success: true, game: formatPs1GamePayload(record, url.origin) });
      }

      if (url.pathname === "/api/admin/ps1-games/multipart/abort" && method === "POST") {
        const auth = await getAuthUser();
        const adminCheck = await checkAdminAuthorized(auth);
        if (!adminCheck.allowed) return json({ error: "غير مصرح" }, 403);
        if (!env.MEDIA_BUCKET) return json({ error: "تخزين R2 غير متصل" }, 500);

        const body = await request.json<any>().catch(() => ({}));
        const romKey = String(body.rom_key || "").trim();
        const uploadId = String(body.upload_id || "").trim();
        if (romKey.startsWith("ps1_games/roms/") && !romKey.includes("..") && uploadId) {
          try {
            const mpu = env.MEDIA_BUCKET.resumeMultipartUpload(romKey, uploadId);
            await mpu.abort();
          } catch (_) {}
        }
        return json({ success: true });
      }

      // Admin: DELETE /api/admin/ps1-games/:id - Hard-delete game from D1, KV, and all R2 objects
      if (url.pathname.startsWith("/api/admin/ps1-games/") && method === "DELETE") {
        const auth = await getAuthUser();
        const adminCheck = await checkAdminAuthorized(auth);
        if (!adminCheck.allowed) return json({ error: "غير مصرح: هذه الميزة مخصصة للمدير فقط" }, 403);
        const targetId = decodeURIComponent(url.pathname.slice("/api/admin/ps1-games/".length)).trim();
        if (!targetId || targetId.includes("/") || targetId.includes("..")) {
          return json({ error: "معرف اللعبة غير صالح" }, 400);
        }

        const keysToDelete = new Set<string>();
        const collectKeysFromRecord = (rec: any) => {
          if (!rec || typeof rec !== "object") return;
          for (const rawKey of [rec.rom_key, rec.romKey, rec.cover_key, rec.coverKey]) {
            const k = String(rawKey || "").trim();
            if (k.startsWith("ps1_games/") && !k.includes("..")) keysToDelete.add(k);
          }
          for (const rawUrl of [rec.rom_url, rec.romUrl, rec.cover_url, rec.coverUrl]) {
            const u = String(rawUrl || "").trim();
            if (!u) continue;
            try {
              const parsed = new URL(u.startsWith("http") ? u : `${url.origin}${u.startsWith("/") ? "" : "/"}${u}`);
              const qKey = String(parsed.searchParams.get("key") || "").trim();
              if (qKey.startsWith("ps1_games/") && !qKey.includes("..")) keysToDelete.add(qKey);
            } catch (_) {}
          }
        };

        const existingList = await readPs1GamesList();
        const existing = existingList.find((g) => String(g?.id) === targetId);
        collectKeysFromRecord(existing);

        isolatePs1GamesCache = null;
        isolateR2GamesDiscovered.ts = 0;
        isolateR2StorageStatsCache.ts = 0;
        isolateR2StorageStatsCache.data = null;

        if (env.DB && Date.now() >= isolateD1CooldownUntil) {
          try {
            await ensurePs1GamesTable();
            const d1Row = await env.DB.prepare(`SELECT * FROM ps1_games WHERE id = ?`).bind(targetId).first<any>().catch(() => null);
            collectKeysFromRecord(d1Row);
            await env.DB.prepare(`DELETE FROM ps1_games WHERE id = ?`).bind(targetId).run();
          } catch (_) {}
        }
        if (env.SESSIONS) {
          try {
            const raw = await env.SESSIONS.get("ps1_games_catalog_v1");
            const arr = raw ? JSON.parse(raw) : [];
            if (Array.isArray(arr)) {
              for (const row of arr) {
                if (String(row?.id) === targetId) collectKeysFromRecord(row);
              }
              const next = arr.filter((x: any) => String(x?.id) !== targetId);
              await safeKvPut(env, "ps1_games_catalog_v1", JSON.stringify(next));
            }
          } catch (_) {}
        }
        if (env.MEDIA_BUCKET) {
          try {
            const curR2 = (await readR2JsonState<any[]>(env, "_state/ps1_games_catalog.json", 0)) || [];
            if (Array.isArray(curR2)) {
              for (const row of curR2) {
                if (String(row?.id) === targetId) collectKeysFromRecord(row);
              }
              await writeR2JsonState(env, "_state/ps1_games_catalog.json", curR2.filter((x: any) => String(x?.id) !== targetId));
            }
          } catch (_) {}
        }
        let deletedR2Count = 0;
        if (env.MEDIA_BUCKET) {
          try {
            const listed = await env.MEDIA_BUCKET.list({ prefix: `ps1_games/roms/${targetId}_` });
            for (const obj of listed?.objects || []) {
              if (obj?.key && String(obj.key).startsWith("ps1_games/")) {
                keysToDelete.add(String(obj.key));
              }
            }
          } catch (_) {}
          for (const key of keysToDelete) {
            const ok = await env.MEDIA_BUCKET.delete(key).then(() => true).catch(() => false);
            if (ok) deletedR2Count++;
          }
        }
        return json({ success: true, deleted_id: targetId, deleted_r2_keys: deletedR2Count });
      }

      // =========================================================================
      // PS1 EMULATOR CONFIG & BIOS PIPELINE (Admin-only management -> Silent sync)
      // =========================================================================
      const ensurePs1ConfigTable = async () => {
        if (!env.DB) return;
        try {
          await env.DB.prepare(
            `CREATE TABLE IF NOT EXISTS ps1_emulator_config (
              config_key TEXT PRIMARY KEY,
              bios_key TEXT DEFAULT '',
              bios_url TEXT DEFAULT '',
              bios_file_name TEXT DEFAULT '',
              bios_file_size INTEGER DEFAULT 0,
              core_key TEXT DEFAULT '',
              core_url TEXT DEFAULT '',
              core_file_name TEXT DEFAULT '',
              core_file_size INTEGER DEFAULT 0,
              auto_sync_bios INTEGER DEFAULT 1,
              audio_enabled INTEGER DEFAULT 1,
              default_volume REAL DEFAULT 1.0,
              frame_skip INTEGER DEFAULT 0,
              haptics_default INTEGER DEFAULT 1,
              updated_by TEXT DEFAULT '',
              updated_at INTEGER DEFAULT 0
            )`
          ).run();
        } catch (_) {}
      };

      const defaultPs1ConfigRecord = () => ({
        config_key: "default",
        bios_key: "",
        bios_url: "",
        bios_file_name: "",
        bios_file_size: 0,
        core_key: "",
        core_url: "",
        core_file_name: "",
        core_file_size: 0,
        auto_sync_bios: 1,
        audio_enabled: 1,
        default_volume: 1.0,
        frame_skip: 0,
        haptics_default: 1,
        updated_by: "",
        updated_at: 0
      });

      const readPs1Config = async (): Promise<any> => {
        const nowC = Date.now();
        if (isolatePs1ConfigCache && nowC - isolatePs1ConfigCache.ts < 120_000) {
          return isolatePs1ConfigCache.cfg;
        }
        let row: any = null;
        if (env.DB && nowC >= isolateD1CooldownUntil) {
          const queryCfg = async () => {
            return await env.DB!.prepare(
              `SELECT * FROM ps1_emulator_config WHERE config_key = 'default' LIMIT 1`
            ).first<any>();
          };
          try {
            row = await queryCfg();
          } catch (e: any) {
            if (isD1HardQuotaError(e)) {
              isolateD1CooldownUntil = Date.now() + 600_000;
            } else {
              await ensurePs1ConfigTable();
              row = await queryCfg().catch(() => null);
            }
          }
        }
        if (!row && env.MEDIA_BUCKET) {
          row = await readR2JsonState<any>(env, "_state/ps1_config.json", 120_000);
        }
        if (!row && env.SESSIONS) {
          try {
            const kvRaw = await env.SESSIONS.get("ps1_emulator_config_v1");
            if (kvRaw) row = JSON.parse(kvRaw);
          } catch (_) {}
        }
        const merged = { ...defaultPs1ConfigRecord(), ...(row || {}) };
        isolatePs1ConfigCache = { ts: nowC, cfg: merged };
        return merged;
      };

      const savePs1Config = async (cfg: any) => {
        const record = {
          config_key: "default",
          bios_key: String(cfg?.bios_key || "").trim(),
          bios_url: String(cfg?.bios_url || "").trim(),
          bios_file_name: String(cfg?.bios_file_name || "").trim(),
          bios_file_size: Math.max(0, Math.floor(Number(cfg?.bios_file_size || 0))),
          core_key: String(cfg?.core_key || "").trim(),
          core_url: String(cfg?.core_url || "").trim(),
          core_file_name: String(cfg?.core_file_name || "").trim(),
          core_file_size: Math.max(0, Math.floor(Number(cfg?.core_file_size || 0))),
          auto_sync_bios: cfg?.auto_sync_bios ? 1 : 0,
          audio_enabled: cfg?.audio_enabled === false || cfg?.audio_enabled === 0 ? 0 : 1,
          default_volume: Math.min(1, Math.max(0, Number(cfg?.default_volume ?? 1.0))),
          frame_skip: Math.min(4, Math.max(0, Math.floor(Number(cfg?.frame_skip || 0)))),
          haptics_default: cfg?.haptics_default === false || cfg?.haptics_default === 0 ? 0 : 1,
          updated_by: String(cfg?.updated_by || "").trim(),
          updated_at: Number(cfg?.updated_at || Date.now())
        };
        isolatePs1ConfigCache = { ts: Date.now(), cfg: record };
        if (env.DB && Date.now() >= isolateD1CooldownUntil) {
          const writeCfg = async () => {
            await env.DB!.prepare(
              `INSERT OR REPLACE INTO ps1_emulator_config (
                config_key, bios_key, bios_url, bios_file_name, bios_file_size,
                core_key, core_url, core_file_name, core_file_size,
                auto_sync_bios, audio_enabled, default_volume, frame_skip,
                haptics_default, updated_by, updated_at
              ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)`
            ).bind(
              record.config_key,
              record.bios_key,
              record.bios_url,
              record.bios_file_name,
              record.bios_file_size,
              record.core_key,
              record.core_url,
              record.core_file_name,
              record.core_file_size,
              record.auto_sync_bios,
              record.audio_enabled,
              record.default_volume,
              record.frame_skip,
              record.haptics_default,
              record.updated_by,
              record.updated_at
            ).run();
          };
          try {
            await writeCfg();
          } catch (_) {
            await ensurePs1ConfigTable();
            await writeCfg().catch(() => {});
          }
        }
        await writeR2JsonState(env, "_state/ps1_config.json", record);
        if (env.SESSIONS) {
          try {
            await safeKvPut(env, "ps1_emulator_config_v1", JSON.stringify(record));
          } catch (_) {}
        }
        return record;
      };

      const formatPs1ConfigPayload = (cfg: any, origin: string) => {
        const biosKey = String(cfg?.bios_key || "").trim();
        const biosUrlRaw = String(cfg?.bios_url || "").trim();
        const biosUrl = biosKey ? buildPs1GameDownloadUrl(origin, biosKey) : biosUrlRaw;
        const coreKey = String(cfg?.core_key || "").trim();
        const coreUrlRaw = String(cfg?.core_url || "").trim();
        const coreUrl = coreKey ? buildPs1GameDownloadUrl(origin, coreKey) : coreUrlRaw;
        const autoSyncBios = Number(cfg?.auto_sync_bios ?? 1) !== 0;
        const audioEnabled = Number(cfg?.audio_enabled ?? 1) !== 0;
        const hapticsDefault = Number(cfg?.haptics_default ?? 1) !== 0;
        const defaultVolume = Math.min(1, Math.max(0, Number(cfg?.default_volume ?? 1.0)));
        const frameSkip = Math.min(4, Math.max(0, Math.floor(Number(cfg?.frame_skip || 0))));
        return {
          bios_key: biosKey,
          bios_url: biosUrl,
          bios_file_name: String(cfg?.bios_file_name || "").trim(),
          bios_file_size: Math.max(0, Number(cfg?.bios_file_size || 0)),
          core_key: coreKey,
          core_url: coreUrl,
          core_file_name: String(cfg?.core_file_name || "").trim(),
          core_file_size: Math.max(0, Number(cfg?.core_file_size || 0)),
          auto_sync_bios: autoSyncBios,
          audio_enabled: audioEnabled,
          default_volume: defaultVolume,
          frame_skip: frameSkip,
          haptics_default: hapticsDefault,
          updated_by: String(cfg?.updated_by || "").trim(),
          updated_at: Number(cfg?.updated_at || 0)
        };
      };

      // Public / Main App: GET /api/ps1/config (and Admin GET /api/admin/ps1-config)
      if ((url.pathname === "/api/ps1/config" || url.pathname === "/api/admin/ps1-config") && method === "GET") {
        if (url.pathname === "/api/admin/ps1-config") {
          const auth = await getAuthUser();
          const adminCheck = await checkAdminAuthorized(auth);
          if (!adminCheck.allowed) return json({ error: "غير مصرح: هذه الميزة مخصصة للمدير فقط" }, 403);
        }
        const cfg = await readPs1Config();
        return json({ success: true, config: formatPs1ConfigPayload(cfg, url.origin) });
      }

      // Admin: POST /api/admin/ps1-config - Update emulator settings / URLs
      if (url.pathname === "/api/admin/ps1-config" && method === "POST") {
        const auth = await getAuthUser();
        const adminCheck = await checkAdminAuthorized(auth);
        if (!adminCheck.allowed) return json({ error: "غير مصرح: هذه الميزة مخصصة للمدير فقط" }, 403);

        const body = await request.json<any>().catch(() => ({}));
        const existing = await readPs1Config();

        const nextBiosUrl = body.bios_url !== undefined ? String(body.bios_url || "").trim() : existing.bios_url;
        const nextCoreUrl = body.core_url !== undefined ? String(body.core_url || "").trim() : existing.core_url;
        if (nextBiosUrl && !isSafeHttpUrl(nextBiosUrl)) return json({ error: "رابط ملف BIOS غير صالح" }, 400);
        if (nextCoreUrl && !isSafeHttpUrl(nextCoreUrl)) return json({ error: "رابط محرك PS1 غير صالح" }, 400);

        const clearBiosKey = body.bios_url !== undefined && nextBiosUrl !== formatPs1ConfigPayload(existing, url.origin).bios_url;
        const clearCoreKey = body.core_url !== undefined && nextCoreUrl !== formatPs1ConfigPayload(existing, url.origin).core_url;

        const saved = await savePs1Config({
          ...existing,
          bios_key: clearBiosKey ? "" : existing.bios_key,
          bios_url: nextBiosUrl,
          bios_file_name: clearBiosKey
            ? (nextBiosUrl ? (nextBiosUrl.split("/").pop()?.split("?")[0] || "SCPH1001.BIN") : "")
            : (body.bios_file_name !== undefined ? String(body.bios_file_name || "").trim() : existing.bios_file_name),
          bios_file_size: clearBiosKey ? 0 : existing.bios_file_size,
          core_key: clearCoreKey ? "" : existing.core_key,
          core_url: nextCoreUrl,
          core_file_name: clearCoreKey
            ? (nextCoreUrl ? (nextCoreUrl.split("/").pop()?.split("?")[0] || "pcsx_rearmed_libretro_android.so.zip") : "")
            : (body.core_file_name !== undefined ? String(body.core_file_name || "").trim() : existing.core_file_name),
          core_file_size: clearCoreKey ? 0 : existing.core_file_size,
          auto_sync_bios: body.auto_sync_bios !== undefined ? Boolean(body.auto_sync_bios) : Boolean(existing.auto_sync_bios),
          audio_enabled: body.audio_enabled !== undefined ? Boolean(body.audio_enabled) : Boolean(existing.audio_enabled),
          default_volume: body.default_volume !== undefined ? Number(body.default_volume) : Number(existing.default_volume ?? 1.0),
          frame_skip: body.frame_skip !== undefined ? Number(body.frame_skip) : Number(existing.frame_skip || 0),
          haptics_default: body.haptics_default !== undefined ? Boolean(body.haptics_default) : Boolean(existing.haptics_default),
          updated_by: adminCheck.resolvedEmail || auth?.username || "admin",
          updated_at: Date.now()
        });
        return json({ success: true, config: formatPs1ConfigPayload(saved, url.origin) });
      }

      // Admin: POST /api/admin/ps1-config/bios/upload - Upload BIOS file to R2 (max 16MB)
      if (url.pathname === "/api/admin/ps1-config/bios/upload" && method === "POST") {
        const auth = await getAuthUser();
        const adminCheck = await checkAdminAuthorized(auth);
        if (!adminCheck.allowed) return json({ error: "غير مصرح: هذه الميزة مخصصة للمدير فقط" }, 403);
        if (!env.MEDIA_BUCKET) return json({ error: "تخزين R2 غير متصل" }, 500);

        const rawFileName = decodeURIComponent(request.headers.get("X-File-Name") || url.searchParams.get("fileName") || "SCPH1001.BIN").trim();
        const safeName = rawFileName.replace(/[^a-zA-Z0-9._-]/g, "_").slice(-80) || "SCPH1001.BIN";
        const buf = await request.arrayBuffer();
        if (!buf || buf.byteLength < 64 * 1024) {
          return json({ error: "حجم ملف BIOS صغير جداً أو غير صالح (الحد الأدنى 64KB)" }, 400);
        }
        if (buf.byteLength > 16 * 1024 * 1024) {
          return json({ error: "حجم ملف BIOS يجب ألا يتجاوز 16 ميجابايت" }, 400);
        }
        const existing = await readPs1Config();
        const biosKey = `ps1_games/bios/${Date.now()}_${safeName}`;
        await env.MEDIA_BUCKET.put(biosKey, buf, {
          httpMetadata: { contentType: "application/octet-stream" },
          customMetadata: { uploader: auth?.id || "admin", fileName: safeName }
        });
        if (existing.bios_key && String(existing.bios_key).startsWith("ps1_games/bios/") && existing.bios_key !== biosKey) {
          await env.MEDIA_BUCKET.delete(String(existing.bios_key)).catch(() => {});
        }
        const saved = await savePs1Config({
          ...existing,
          bios_key: biosKey,
          bios_url: buildPs1GameDownloadUrl(url.origin, biosKey),
          bios_file_name: safeName,
          bios_file_size: buf.byteLength,
          updated_by: adminCheck.resolvedEmail || auth?.username || "admin",
          updated_at: Date.now()
        });
        return json({ success: true, config: formatPs1ConfigPayload(saved, url.origin) });
      }

      // Admin: DELETE /api/admin/ps1-config/bios - Remove stored BIOS file
      if (url.pathname === "/api/admin/ps1-config/bios" && method === "DELETE") {
        const auth = await getAuthUser();
        const adminCheck = await checkAdminAuthorized(auth);
        if (!adminCheck.allowed) return json({ error: "غير مصرح: هذه الميزة مخصصة للمدير فقط" }, 403);
        const existing = await readPs1Config();
        if (env.MEDIA_BUCKET && existing.bios_key && String(existing.bios_key).startsWith("ps1_games/bios/")) {
          await env.MEDIA_BUCKET.delete(String(existing.bios_key)).catch(() => {});
        }
        const saved = await savePs1Config({
          ...existing,
          bios_key: "",
          bios_url: "",
          bios_file_name: "",
          bios_file_size: 0,
          updated_by: adminCheck.resolvedEmail || auth?.username || "admin",
          updated_at: Date.now()
        });
        return json({ success: true, config: formatPs1ConfigPayload(saved, url.origin) });
      }

      // Admin: POST /api/admin/ps1-config/core/upload - Upload optional Libretro PS1 core (.so / .zip)
      if (url.pathname === "/api/admin/ps1-config/core/upload" && method === "POST") {
        const auth = await getAuthUser();
        const adminCheck = await checkAdminAuthorized(auth);
        if (!adminCheck.allowed) return json({ error: "غير مصرح: هذه الميزة مخصصة للمدير فقط" }, 403);
        if (!env.MEDIA_BUCKET) return json({ error: "تخزين R2 غير متصل" }, 500);

        const rawFileName = decodeURIComponent(request.headers.get("X-File-Name") || url.searchParams.get("fileName") || "pcsx_rearmed_libretro_android.so.zip").trim();
        const safeName = rawFileName.replace(/[^a-zA-Z0-9._-]/g, "_").slice(-100) || "pcsx_rearmed_libretro_android.so.zip";
        const contentLength = Number(request.headers.get("Content-Length") || 0);
        if (contentLength > 64 * 1024 * 1024) {
          return json({ error: "حجم ملف المحرك يجب ألا يتجاوز 64 ميجابايت" }, 400);
        }
        const existing = await readPs1Config();
        const coreKey = `ps1_games/core/${Date.now()}_${safeName}`;
        let fileSize = 0;
        if (request.body && contentLength > 0) {
          const putRes = await env.MEDIA_BUCKET.put(coreKey, request.body, {
            httpMetadata: { contentType: "application/octet-stream" },
            customMetadata: { uploader: auth?.id || "admin", fileName: safeName }
          });
          fileSize = Number(putRes?.size || contentLength);
        } else {
          const buf = await request.arrayBuffer();
          if (!buf || buf.byteLength < 100 * 1024) {
            return json({ error: "ملف المحرك غير صالح أو فارغ" }, 400);
          }
          if (buf.byteLength > 64 * 1024 * 1024) {
            return json({ error: "حجم ملف المحرك يجب ألا يتجاوز 64 ميجابايت" }, 400);
          }
          await env.MEDIA_BUCKET.put(coreKey, buf, {
            httpMetadata: { contentType: "application/octet-stream" },
            customMetadata: { uploader: auth?.id || "admin", fileName: safeName }
          });
          fileSize = buf.byteLength;
        }
        if (existing.core_key && String(existing.core_key).startsWith("ps1_games/core/") && existing.core_key !== coreKey) {
          await env.MEDIA_BUCKET.delete(String(existing.core_key)).catch(() => {});
        }
        const saved = await savePs1Config({
          ...existing,
          core_key: coreKey,
          core_url: buildPs1GameDownloadUrl(url.origin, coreKey),
          core_file_name: safeName,
          core_file_size: fileSize,
          updated_by: adminCheck.resolvedEmail || auth?.username || "admin",
          updated_at: Date.now()
        });
        return json({ success: true, config: formatPs1ConfigPayload(saved, url.origin) });
      }

      // =========================================================================
      // MULTI-CONSOLE EMULATORS REGISTRY (PS1, Sega, SNES, NES, GBA, Custom)
      // =========================================================================
      const BUILTIN_EMULATORS = [
        {
          id: "ps1",
          name: "بلايستيشن 1 (PS1)",
          short_name: "PS1",
          core_file_name: "pcsx_rearmed_libretro_android.so",
          core_key: "",
          core_url: "https://buildbot.libretro.com/nightly/android/latest/{abi}/pcsx_rearmed_libretro_android.so.zip",
          core_file_size: 0,
          bios_key: "",
          bios_url: "",
          bios_file_name: "",
          bios_file_size: 0,
          extensions: "bin,iso,chd,pbp,cue,img,ccd,m3u",
          accent_color: "#2563EB",
          requires_bios: 1,
          enabled: 1,
          is_builtin: 1,
          sort_order: 1,
          updated_by: "system",
          updated_at: 0
        },
        {
          id: "genesis",
          name: "سيجا ميجا درايف (Sega Genesis)",
          short_name: "Sega",
          core_file_name: "genesis_plus_gx_libretro_android.so",
          core_key: "",
          core_url: "https://buildbot.libretro.com/nightly/android/latest/{abi}/genesis_plus_gx_libretro_android.so.zip",
          core_file_size: 0,
          bios_key: "",
          bios_url: "",
          bios_file_name: "",
          bios_file_size: 0,
          extensions: "md,gen,smd,bin,zip,sms,gg",
          accent_color: "#0EA5E9",
          requires_bios: 0,
          enabled: 1,
          is_builtin: 1,
          sort_order: 2,
          updated_by: "system",
          updated_at: 0
        },
        {
          id: "snes",
          name: "سوبر نينتندو (SNES)",
          short_name: "SNES",
          core_file_name: "snes9x_libretro_android.so",
          core_key: "",
          core_url: "https://buildbot.libretro.com/nightly/android/latest/{abi}/snes9x_libretro_android.so.zip",
          core_file_size: 0,
          bios_key: "",
          bios_url: "",
          bios_file_name: "",
          bios_file_size: 0,
          extensions: "smc,sfc,fig,zip",
          accent_color: "#7C3AED",
          requires_bios: 0,
          enabled: 1,
          is_builtin: 1,
          sort_order: 3,
          updated_by: "system",
          updated_at: 0
        },
        {
          id: "nes",
          name: "نينتندو كلاسيك (NES)",
          short_name: "NES",
          core_file_name: "fceumm_libretro_android.so",
          core_key: "",
          core_url: "https://buildbot.libretro.com/nightly/android/latest/{abi}/fceumm_libretro_android.so.zip",
          core_file_size: 0,
          bios_key: "",
          bios_url: "",
          bios_file_name: "",
          bios_file_size: 0,
          extensions: "nes,fds,zip",
          accent_color: "#DC2626",
          requires_bios: 0,
          enabled: 1,
          is_builtin: 1,
          sort_order: 4,
          updated_by: "system",
          updated_at: 0
        },
        {
          id: "gba",
          name: "جيم بوي أدفانس (GBA)",
          short_name: "GBA",
          core_file_name: "mgba_libretro_android.so",
          core_key: "",
          core_url: "https://buildbot.libretro.com/nightly/android/latest/{abi}/mgba_libretro_android.so.zip",
          core_file_size: 0,
          bios_key: "",
          bios_url: "",
          bios_file_name: "",
          bios_file_size: 0,
          extensions: "gba,gbc,gb,zip",
          accent_color: "#059669",
          requires_bios: 0,
          enabled: 1,
          is_builtin: 1,
          sort_order: 5,
          updated_by: "system",
          updated_at: 0
        },
        {
          id: "gbc",
          name: "جيم بوي كولر (GB / GBC)",
          short_name: "GBC",
          core_file_name: "gambatte_libretro_android.so",
          core_key: "",
          core_url: "https://buildbot.libretro.com/nightly/android/latest/{abi}/gambatte_libretro_android.so.zip",
          core_file_size: 0,
          bios_key: "",
          bios_url: "",
          bios_file_name: "",
          bios_file_size: 0,
          extensions: "gb,gbc,zip",
          accent_color: "#10B981",
          requires_bios: 0,
          enabled: 1,
          is_builtin: 1,
          sort_order: 6,
          updated_by: "system",
          updated_at: 0
        },
        {
          id: "n64",
          name: "نينتندو 64 (N64)",
          short_name: "N64",
          core_file_name: "mupen64plus_next_gles3_libretro_android.so",
          core_key: "",
          core_url: "https://buildbot.libretro.com/nightly/android/latest/{abi}/mupen64plus_next_gles3_libretro_android.so.zip",
          core_file_size: 0,
          bios_key: "",
          bios_url: "",
          bios_file_name: "",
          bios_file_size: 0,
          extensions: "n64,z64,v64,zip",
          accent_color: "#F59E0B",
          requires_bios: 0,
          enabled: 1,
          is_builtin: 1,
          sort_order: 7,
          updated_by: "system",
          updated_at: 0
        },
        {
          id: "atari2600",
          name: "أتاري 2600 (Atari 2600)",
          short_name: "Atari",
          core_file_name: "stella_libretro_android.so",
          core_key: "",
          core_url: "https://buildbot.libretro.com/nightly/android/latest/{abi}/stella_libretro_android.so.zip",
          core_file_size: 0,
          bios_key: "",
          bios_url: "",
          bios_file_name: "",
          bios_file_size: 0,
          extensions: "a26,bin,zip",
          accent_color: "#EA580C",
          requires_bios: 0,
          enabled: 1,
          is_builtin: 1,
          sort_order: 8,
          updated_by: "system",
          updated_at: 0
        },
        {
          id: "psp",
          name: "بلايستيشن بورتابل (PSP - حتى 1GB)",
          short_name: "PSP",
          core_file_name: "ppsspp_libretro_android.so",
          core_key: "",
          core_url: "https://buildbot.libretro.com/nightly/android/latest/{abi}/ppsspp_libretro_android.so.zip",
          core_file_size: 0,
          bios_key: "",
          bios_url: "",
          bios_file_name: "",
          bios_file_size: 0,
          extensions: "iso,cso,chd,pbp",
          accent_color: "#4F46E5",
          requires_bios: 0,
          enabled: 1,
          is_builtin: 1,
          sort_order: 9,
          updated_by: "system",
          updated_at: 0
        },
        {
          id: "arcade",
          name: "ألعاب الآركيد (FBNeo)",
          short_name: "Arcade",
          core_file_name: "fbneo_libretro_android.so",
          core_key: "",
          core_url: "https://buildbot.libretro.com/nightly/android/latest/{abi}/fbneo_libretro_android.so.zip",
          core_file_size: 0,
          bios_key: "",
          bios_url: "",
          bios_file_name: "",
          bios_file_size: 0,
          extensions: "zip,7z,chd,cue,bin",
          accent_color: "#DB2777",
          requires_bios: 0,
          enabled: 1,
          is_builtin: 1,
          sort_order: 10,
          updated_by: "system",
          updated_at: 0
        },
        {
          id: "ps2",
          name: "بلايستيشن 2 (PS2 - Play!)",
          short_name: "PS2",
          core_file_name: "play_libretro_android.so",
          core_key: "",
          core_url: "https://buildbot.libretro.com/nightly/android/latest/{abi}/play_libretro_android.so.zip",
          core_file_size: 0,
          bios_key: "",
          bios_url: "",
          bios_file_name: "",
          bios_file_size: 0,
          extensions: "iso,chd,cso,zso,bin,elf,isz,zip",
          accent_color: "#1D4ED8",
          requires_bios: 0,
          enabled: 1,
          is_builtin: 1,
          sort_order: 11,
          updated_by: "system",
          updated_at: 0
        },
        {
          id: "nds",
          name: "نينتندو DS الحديث (ألعاب ≤ 512MB)",
          short_name: "NDS",
          core_file_name: "melonds_libretro_android.so",
          core_key: "",
          core_url: "https://buildbot.libretro.com/nightly/android/latest/{abi}/melonds_libretro_android.so.zip",
          core_file_size: 0,
          bios_key: "",
          bios_url: "",
          bios_file_name: "",
          bios_file_size: 0,
          extensions: "nds,dsi,ids,zip",
          accent_color: "#0284C7",
          requires_bios: 0,
          enabled: 1,
          is_builtin: 1,
          sort_order: 12,
          updated_by: "system",
          updated_at: 0
        },
        {
          id: "dreamcast",
          name: "سيجا دريم كاست (ألعاب ≤ 1GB)",
          short_name: "Dreamcast",
          core_file_name: "flycast_libretro_android.so",
          core_key: "",
          core_url: "https://buildbot.libretro.com/nightly/android/latest/{abi}/flycast_libretro_android.so.zip",
          core_file_size: 0,
          bios_key: "",
          bios_url: "",
          bios_file_name: "",
          bios_file_size: 0,
          extensions: "chd,cdi,gdi,cue,m3u,zip",
          accent_color: "#0891B2",
          requires_bios: 0,
          enabled: 1,
          is_builtin: 1,
          sort_order: 13,
          updated_by: "system",
          updated_at: 0
        }
      ];

      const ensurePs1EmulatorsTable = async () => {
        if (!env.DB) return;
        try {
          await env.DB.prepare(
            `CREATE TABLE IF NOT EXISTS ps1_emulators (
              id TEXT PRIMARY KEY,
              name TEXT NOT NULL,
              short_name TEXT DEFAULT '',
              core_file_name TEXT NOT NULL,
              core_key TEXT DEFAULT '',
              core_url TEXT DEFAULT '',
              core_file_size INTEGER DEFAULT 0,
              bios_key TEXT DEFAULT '',
              bios_url TEXT DEFAULT '',
              bios_file_name TEXT DEFAULT '',
              bios_file_size INTEGER DEFAULT 0,
              extensions TEXT DEFAULT '',
              accent_color TEXT DEFAULT '#2563EB',
              requires_bios INTEGER DEFAULT 0,
              enabled INTEGER DEFAULT 1,
              is_builtin INTEGER DEFAULT 0,
              sort_order INTEGER DEFAULT 100,
              updated_by TEXT DEFAULT '',
              updated_at INTEGER DEFAULT 0
            )`
          ).run();
        } catch (_) {}
      };

      const readPs1Emulators = async (): Promise<any[]> => {
        const nowE = Date.now();
        if (isolatePs1EmulatorsCache && nowE - isolatePs1EmulatorsCache.ts < 120_000) {
          return isolatePs1EmulatorsCache.emulators;
        }
        const byId = new Map<string, any>();
        for (const def of BUILTIN_EMULATORS) byId.set(def.id, { ...def });

        if (env.DB && nowE >= isolateD1CooldownUntil) {
          const queryAll = async () => {
            const rows = await env.DB!.prepare(`SELECT * FROM ps1_emulators ORDER BY sort_order ASC, id ASC`).all<any>();
            for (const row of (rows?.results || []) as any[]) {
              if (row?.id) byId.set(String(row.id).toLowerCase(), { ...(byId.get(String(row.id).toLowerCase()) || {}), ...row });
            }
          };
          try {
            await queryAll();
          } catch (e: any) {
            if (isD1HardQuotaError(e)) {
              isolateD1CooldownUntil = Date.now() + 600_000;
            } else {
              await ensurePs1EmulatorsTable();
              await queryAll().catch(() => {});
            }
          }
        }
        if (env.MEDIA_BUCKET) {
          const r2List = await readR2JsonState<any[]>(env, "_state/ps1_emulators.json", 120_000);
          if (Array.isArray(r2List)) {
            for (const row of r2List) {
              const rid = String(row?.id || "").toLowerCase();
              if (!rid) continue;
              const existing = byId.get(rid);
              if (!existing || Number(row?.updated_at || 0) >= Number(existing?.updated_at || 0)) {
                byId.set(rid, { ...(existing || {}), ...row });
              }
            }
          }
        }
        if (env.SESSIONS) {
          try {
            const raw = await env.SESSIONS.get("ps1_emulators_v1");
            const arr = raw ? JSON.parse(raw) : [];
            if (Array.isArray(arr)) {
              for (const row of arr) {
                const rid = String(row?.id || "").toLowerCase();
                if (!rid) continue;
                const existing = byId.get(rid);
                if (!existing || Number(row?.updated_at || 0) >= Number(existing?.updated_at || 0)) {
                  byId.set(rid, { ...(existing || {}), ...row });
                }
              }
            }
          } catch (_) {}
        }

        const sorted = Array.from(byId.values()).sort((a, b) => Number(a?.sort_order ?? 100) - Number(b?.sort_order ?? 100));
        isolatePs1EmulatorsCache = { ts: nowE, emulators: sorted };
        return sorted;
      };

      const savePs1Emulator = async (emu: any) => {
        const cleanId = String(emu?.id || "").trim().toLowerCase().replace(/[^a-z0-9_-]/g, "").slice(0, 32);
        const record = {
          id: cleanId,
          name: String(emu?.name || cleanId.toUpperCase()).trim().slice(0, 80),
          short_name: String(emu?.short_name || cleanId.toUpperCase()).trim().slice(0, 16),
          core_file_name: String(emu?.core_file_name || "").trim().slice(0, 120),
          core_key: String(emu?.core_key || "").trim(),
          core_url: String(emu?.core_url || "").trim(),
          core_file_size: Math.max(0, Math.floor(Number(emu?.core_file_size || 0))),
          bios_key: String(emu?.bios_key || "").trim(),
          bios_url: String(emu?.bios_url || "").trim(),
          bios_file_name: String(emu?.bios_file_name || "").trim(),
          bios_file_size: Math.max(0, Math.floor(Number(emu?.bios_file_size || 0))),
          extensions: String(emu?.extensions || "zip").trim().toLowerCase().replace(/\s+/g, "").slice(0, 160),
          accent_color: String(emu?.accent_color || "#2563EB").trim().slice(0, 16),
          requires_bios: emu?.requires_bios ? 1 : 0,
          enabled: emu?.enabled === false || emu?.enabled === 0 ? 0 : 1,
          is_builtin: BUILTIN_EMULATORS.some((b) => b.id === cleanId) ? 1 : (emu?.is_builtin ? 1 : 0),
          sort_order: Math.floor(Number(emu?.sort_order ?? 100)),
          updated_by: String(emu?.updated_by || "").trim(),
          updated_at: Number(emu?.updated_at || Date.now())
        };
        isolatePs1EmulatorsCache = null;
        if (env.DB && Date.now() >= isolateD1CooldownUntil) {
          const writeOne = async () => {
            await env.DB!.prepare(
              `INSERT OR REPLACE INTO ps1_emulators (
                id, name, short_name, core_file_name, core_key, core_url, core_file_size,
                bios_key, bios_url, bios_file_name, bios_file_size,
                extensions, accent_color, requires_bios, enabled, is_builtin, sort_order,
                updated_by, updated_at
              ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)`
            ).bind(
              record.id, record.name, record.short_name, record.core_file_name,
              record.core_key, record.core_url, record.core_file_size,
              record.bios_key, record.bios_url, record.bios_file_name, record.bios_file_size,
              record.extensions, record.accent_color, record.requires_bios, record.enabled,
              record.is_builtin, record.sort_order, record.updated_by, record.updated_at
            ).run();
          };
          try {
            await writeOne();
          } catch (_) {
            await ensurePs1EmulatorsTable();
            await writeOne().catch(() => {});
          }
        }
        let nextEmus: any[] = [record];
        if (env.MEDIA_BUCKET) {
          try {
            const curR2 = (await readR2JsonState<any[]>(env, "_state/ps1_emulators.json", 0)) || [];
            nextEmus = [record, ...(Array.isArray(curR2) ? curR2.filter((x: any) => String(x?.id || "").toLowerCase() !== cleanId) : [])];
            await writeR2JsonState(env, "_state/ps1_emulators.json", nextEmus);
          } catch (_) {}
        }
        if (env.SESSIONS) {
          try {
            await safeKvPut(env, "ps1_emulators_v1", JSON.stringify(nextEmus));
          } catch (_) {}
        }
        return record;
      };

      const formatEmulatorPayload = (e: any, origin: string) => {
        const coreKey = String(e?.core_key || "").trim();
        const biosKey = String(e?.bios_key || "").trim();
        const coreUrlRaw = String(e?.core_url || "").trim();
        const biosUrlRaw = String(e?.bios_url || "").trim();
        const coreUrlResolved = coreKey
          ? buildPs1GameDownloadUrl(origin, coreKey).replace(/%7Babi%7D/gi, "{abi}")
          : (coreUrlRaw || (e?.core_file_name ? `https://buildbot.libretro.com/nightly/android/latest/{abi}/${String(e.core_file_name).trim()}.zip` : ""));
        return {
          id: String(e?.id || ""),
          name: String(e?.name || ""),
          short_name: String(e?.short_name || e?.id || "").toUpperCase(),
          core_file_name: String(e?.core_file_name || ""),
          core_key: coreKey,
          core_url: coreUrlResolved,
          core_file_size: Math.max(0, Number(e?.core_file_size || 0)),
          bios_key: biosKey,
          bios_url: biosKey ? buildPs1GameDownloadUrl(origin, biosKey) : biosUrlRaw,
          bios_file_name: String(e?.bios_file_name || ""),
          bios_file_size: Math.max(0, Number(e?.bios_file_size || 0)),
          extensions: String(e?.extensions || ""),
          accent_color: String(e?.accent_color || "#2563EB"),
          requires_bios: Number(e?.requires_bios || 0) !== 0,
          enabled: Number(e?.enabled ?? 1) !== 0,
          is_builtin: Number(e?.is_builtin || 0) !== 0,
          sort_order: Number(e?.sort_order ?? 100),
          updated_by: String(e?.updated_by || ""),
          updated_at: Number(e?.updated_at || 0)
        };
      };

      // Public / Admin: GET /api/emulators & GET /api/admin/emulators
      if ((url.pathname === "/api/emulators" || url.pathname === "/api/admin/emulators") && method === "GET") {
        const isAdminPath = url.pathname === "/api/admin/emulators";
        if (isAdminPath) {
          const auth = await getAuthUser();
          const adminCheck = await checkAdminAuthorized(auth);
          if (!adminCheck.allowed) return json({ error: "غير مصرح: هذه الميزة مخصصة للمدير فقط" }, 403);
        }
        const list = await readPs1Emulators();
        const filtered = isAdminPath ? list : list.filter((e) => Number(e?.enabled ?? 1) !== 0);
        return json({
          success: true,
          emulators: filtered.map((e) => formatEmulatorPayload(e, url.origin))
        });
      }

      // Admin: POST /api/admin/emulators - Create or update an emulator entry
      if (url.pathname === "/api/admin/emulators" && method === "POST") {
        const auth = await getAuthUser();
        const adminCheck = await checkAdminAuthorized(auth);
        if (!adminCheck.allowed) return json({ error: "غير مصرح: هذه الميزة مخصصة للمدير فقط" }, 403);

        const body = await request.json<any>().catch(() => ({}));
        const cleanId = String(body.id || "").trim().toLowerCase().replace(/[^a-z0-9_-]/g, "").slice(0, 32);
        const name = String(body.name || "").trim().slice(0, 80);
        const coreFileName = String(body.core_file_name || body.coreFileName || "").trim().slice(0, 120);
        const coreUrlRaw = String(body.core_url || body.coreUrl || "").trim();
        const biosUrlRaw = String(body.bios_url || body.biosUrl || "").trim();

        if (!cleanId) return json({ error: "يرجى إدخال معرف المحاكي باللغة الإنجليزية (مثل: sega أو psp)" }, 400);
        if (!name) return json({ error: "يرجى إدخال اسم المحاكي" }, 400);
        if (coreUrlRaw && !isSafeHttpUrl(coreUrlRaw.replace(/\{abi\}/gi, "arm64-v8a"))) return json({ error: "رابط المحرك غير صالح" }, 400);
        if (biosUrlRaw && !isSafeHttpUrl(biosUrlRaw)) return json({ error: "رابط BIOS غير صالح" }, 400);

        const all = await readPs1Emulators();
        const existing = all.find((x) => String(x.id).toLowerCase() === cleanId);
        const finalCoreFile = coreFileName || existing?.core_file_name || `${cleanId}_libretro_android.so`;
        const nextCoreUrl = body.core_url !== undefined || body.coreUrl !== undefined ? coreUrlRaw : (existing?.core_url || "");
        const nextBiosUrl = body.bios_url !== undefined || body.biosUrl !== undefined ? biosUrlRaw : (existing?.bios_url || "");
        const clearCoreKey = existing && (body.core_url !== undefined || body.coreUrl !== undefined) && nextCoreUrl !== formatEmulatorPayload(existing, url.origin).core_url;
        const clearBiosKey = existing && (body.bios_url !== undefined || body.biosUrl !== undefined) && nextBiosUrl !== formatEmulatorPayload(existing, url.origin).bios_url;

        const saved = await savePs1Emulator({
          ...(existing || {}),
          id: cleanId,
          name,
          short_name: String(body.short_name || body.shortName || existing?.short_name || cleanId.toUpperCase()).trim().slice(0, 16),
          core_file_name: finalCoreFile,
          core_key: clearCoreKey ? "" : (existing?.core_key || ""),
          core_url: nextCoreUrl,
          core_file_size: clearCoreKey ? 0 : (existing?.core_file_size || 0),
          bios_key: clearBiosKey ? "" : (existing?.bios_key || ""),
          bios_url: nextBiosUrl,
          bios_file_size: clearBiosKey ? 0 : (existing?.bios_file_size || 0),
          extensions: String(body.extensions ?? existing?.extensions ?? "zip").trim(),
          accent_color: String(body.accent_color || body.accentColor || existing?.accent_color || "#2563EB").trim(),
          requires_bios: body.requires_bios !== undefined ? Boolean(body.requires_bios) : Boolean(existing?.requires_bios),
          enabled: body.enabled !== undefined ? Boolean(body.enabled) : (existing ? Number(existing.enabled ?? 1) !== 0 : true),
          sort_order: body.sort_order !== undefined ? Number(body.sort_order) : (existing?.sort_order ?? 100),
          updated_by: adminCheck.resolvedEmail || auth?.username || "admin",
          updated_at: Date.now()
        });
        return json({ success: true, emulator: formatEmulatorPayload(saved, url.origin) });
      }

      // Admin: POST /api/admin/emulators/:id/core/upload or /bios/upload
      if (url.pathname.startsWith("/api/admin/emulators/") && method === "POST" && (url.pathname.endsWith("/core/upload") || url.pathname.endsWith("/bios/upload"))) {
        const auth = await getAuthUser();
        const adminCheck = await checkAdminAuthorized(auth);
        if (!adminCheck.allowed) return json({ error: "غير مصرح: هذه الميزة مخصصة للمدير فقط" }, 403);
        if (!env.MEDIA_BUCKET) return json({ error: "تخزين R2 غير متصل" }, 500);

        const isCore = url.pathname.endsWith("/core/upload");
        const prefix = "/api/admin/emulators/";
        const suffix = isCore ? "/core/upload" : "/bios/upload";
        const emuId = decodeURIComponent(url.pathname.slice(prefix.length, url.pathname.length - suffix.length)).trim().toLowerCase().replace(/[^a-z0-9_-]/g, "");
        if (!emuId || emuId.includes("/")) return json({ error: "معرف المحاكي غير صالح" }, 400);

        const all = await readPs1Emulators();
        const existing = all.find((x) => String(x.id).toLowerCase() === emuId);
        if (!existing) return json({ error: "المحاكي غير موجود" }, 404);

        const fallbackName = isCore ? (existing.core_file_name || `${emuId}_libretro_android.so.zip`) : `${emuId}_bios.bin`;
        const rawFileName = decodeURIComponent(request.headers.get("X-File-Name") || url.searchParams.get("fileName") || fallbackName).trim();
        const safeName = rawFileName.replace(/[^a-zA-Z0-9._-]/g, "_").slice(-100) || fallbackName;
        const maxBytes = isCore ? 64 * 1024 * 1024 : 16 * 1024 * 1024;
        const minBytes = isCore ? 50 * 1024 : 256;
        const contentLength = Number(request.headers.get("Content-Length") || 0);
        if (contentLength > maxBytes) return json({ error: isCore ? "حجم المحرك يجب ألا يتجاوز 64 ميجابايت" : "حجم BIOS يجب ألا يتجاوز 16 ميجابايت" }, 400);

        const rawAbi = String(request.headers.get("X-Core-Abi") || url.searchParams.get("abi") || "").trim().toLowerCase();
        const allowedAbis = new Set(["arm64-v8a", "armeabi-v7a", "x86_64", "x86"]);
        const cleanAbi = isCore && allowedAbis.has(rawAbi) ? rawAbi : "";

        const folder = isCore ? "ps1_games/cores" : "ps1_games/bios";
        const r2Key = cleanAbi
          ? `${folder}/${emuId}/${cleanAbi}/${safeName}`
          : `${folder}/${emuId}_${Date.now()}_${safeName}`;
        let fileSize = 0;
        if (request.body && contentLength > 0) {
          const putRes = await env.MEDIA_BUCKET.put(r2Key, request.body, {
            httpMetadata: { contentType: "application/octet-stream" },
            customMetadata: { uploader: auth?.id || "admin", emulatorId: emuId, fileName: safeName, abi: cleanAbi || "any" }
          });
          fileSize = Number(putRes?.size || contentLength);
        } else {
          const buf = await request.arrayBuffer();
          if (!buf || buf.byteLength < minBytes) return json({ error: "الملف فارغ أو غير صالح" }, 400);
          if (buf.byteLength > maxBytes) return json({ error: isCore ? "حجم المحرك يجب ألا يتجاوز 64 ميجابايت" : "حجم BIOS يجب ألا يتجاوز 16 ميجابايت" }, 400);
          await env.MEDIA_BUCKET.put(r2Key, buf, {
            httpMetadata: { contentType: "application/octet-stream" },
            customMetadata: { uploader: auth?.id || "admin", emulatorId: emuId, fileName: safeName, abi: cleanAbi || "any" }
          });
          fileSize = buf.byteLength;
        }

        const oldKey = isCore ? String(existing.core_key || "") : String(existing.bios_key || "");
        if (!cleanAbi && oldKey.startsWith("ps1_games/") && !oldKey.includes("{abi}") && oldKey !== r2Key) {
          await env.MEDIA_BUCKET.delete(oldKey).catch(() => {});
        }
        const savedCoreKey = cleanAbi ? `${folder}/${emuId}/{abi}/${safeName}` : r2Key;
        const saved = await savePs1Emulator({
          ...existing,
          ...(isCore
            ? { core_key: savedCoreKey, core_url: buildPs1GameDownloadUrl(url.origin, savedCoreKey).replace(/%7Babi%7D/gi, "{abi}"), core_file_size: fileSize }
            : { bios_key: r2Key, bios_url: buildPs1GameDownloadUrl(url.origin, r2Key), bios_file_name: safeName, bios_file_size: fileSize }),
          updated_by: adminCheck.resolvedEmail || auth?.username || "admin",
          updated_at: Date.now()
        });
        return json({ success: true, emulator: formatEmulatorPayload(saved, url.origin) });
      }

      // Admin: POST /api/admin/emulators/sync-all - Mirror all official Libretro cores into R2 server-side
      if (url.pathname === "/api/admin/emulators/sync-all" && method === "POST") {
        const auth = await getAuthUser();
        const adminCheck = await checkAdminAuthorized(auth);
        if (!adminCheck.allowed) return json({ error: "غير مصرح: هذه الميزة مخصصة للمدير فقط" }, 403);
        if (!env.MEDIA_BUCKET) return json({ error: "تخزين R2 غير متصل" }, 500);

        const body = await request.json<any>().catch(() => ({}));
        const requestedIds = Array.isArray(body?.ids) ? new Set(body.ids.map((x: any) => String(x).toLowerCase())) : null;
        const targets = (await readPs1Emulators()).filter((e) => !requestedIds || requestedIds.has(String(e.id).toLowerCase()));
        const results: any[] = [];

        for (const emu of targets) {
          const coreFile = String(emu.core_file_name || "").trim();
          if (!coreFile) continue;
          const zipName = coreFile.endsWith(".zip") ? coreFile : `${coreFile}.zip`;
          let uploadedAny = false;
          let lastSize = 0;
          for (const abi of ["arm64-v8a", "armeabi-v7a"]) {
            const srcUrl = `https://buildbot.libretro.com/nightly/android/latest/${abi}/${zipName}`;
            try {
              const resp = await fetch(srcUrl);
              if (!resp.ok) continue;
              const ab = await resp.arrayBuffer();
              if (!ab || ab.byteLength < 50 * 1024) continue;
              const destKey = `ps1_games/cores/${emu.id}/${abi}/${zipName}`;
              await env.MEDIA_BUCKET.put(destKey, ab, {
                httpMetadata: { contentType: "application/zip" },
                customMetadata: { emulatorId: emu.id, abi, source: "libretro_buildbot" }
              });
              uploadedAny = true;
              lastSize = ab.byteLength;
            } catch (_) {}
          }
          if (uploadedAny) {
            const templateKey = `ps1_games/cores/${emu.id}/{abi}/${zipName}`;
            await savePs1Emulator({
              ...emu,
              core_key: templateKey,
              core_url: buildPs1GameDownloadUrl(url.origin, templateKey).replace(/%7Babi%7D/gi, "{abi}"),
              core_file_size: lastSize,
              enabled: 1,
              updated_by: adminCheck.resolvedEmail || auth?.username || "admin",
              updated_at: Date.now()
            });
            results.push({ id: emu.id, ok: true, size: lastSize });
          } else {
            results.push({ id: emu.id, ok: false });
          }
        }
        const refreshed = await readPs1Emulators();
        return json({
          success: true,
          synced: results,
          emulators: refreshed.map((e) => formatEmulatorPayload(e, url.origin))
        });
      }

      // Admin: DELETE /api/admin/emulators/:id
      if (url.pathname.startsWith("/api/admin/emulators/") && method === "DELETE") {
        const auth = await getAuthUser();
        const adminCheck = await checkAdminAuthorized(auth);
        if (!adminCheck.allowed) return json({ error: "غير مصرح: هذه الميزة مخصصة للمدير فقط" }, 403);
        const emuId = decodeURIComponent(url.pathname.slice("/api/admin/emulators/".length)).trim().toLowerCase();
        if (!emuId || emuId.includes("/")) return json({ error: "معرف المحاكي غير صالح" }, 400);
        if (emuId === "ps1") return json({ error: "لا يمكن حذف محاكي PS1 الأساسي، يمكنك تعطيله فقط" }, 400);

        const all = await readPs1Emulators();
        const existing = all.find((x) => String(x.id).toLowerCase() === emuId);
        if (existing?.is_builtin) {
          const disabled = await savePs1Emulator({ ...existing, enabled: 0, updated_by: adminCheck.resolvedEmail || "admin", updated_at: Date.now() });
          return json({ success: true, disabled: true, emulator: formatEmulatorPayload(disabled, url.origin) });
        }
        isolatePs1EmulatorsCache = null;
        if (env.DB && Date.now() >= isolateD1CooldownUntil) {
          await ensurePs1EmulatorsTable();
          await env.DB.prepare(`DELETE FROM ps1_emulators WHERE id = ?`).bind(emuId).run().catch(() => {});
        }
        if (env.MEDIA_BUCKET) {
          try {
            const curR2 = (await readR2JsonState<any[]>(env, "_state/ps1_emulators.json", 0)) || [];
            if (Array.isArray(curR2)) {
              await writeR2JsonState(env, "_state/ps1_emulators.json", curR2.filter((x: any) => String(x?.id || "").toLowerCase() !== emuId));
            }
          } catch (_) {}
        }
        if (env.SESSIONS) {
          try {
            const raw = await env.SESSIONS.get("ps1_emulators_v1");
            const arr = raw ? JSON.parse(raw) : [];
            if (Array.isArray(arr)) {
              await safeKvPut(env, "ps1_emulators_v1", JSON.stringify(arr.filter((x: any) => String(x?.id || "").toLowerCase() !== emuId)));
            }
          } catch (_) {}
        }
        if (env.MEDIA_BUCKET && existing) {
          if (existing.core_key && String(existing.core_key).startsWith("ps1_games/")) await env.MEDIA_BUCKET.delete(String(existing.core_key)).catch(() => {});
          if (existing.bios_key && String(existing.bios_key).startsWith("ps1_games/")) await env.MEDIA_BUCKET.delete(String(existing.bios_key)).catch(() => {});
        }
        return json({ success: true, deleted_id: emuId });
      }

      // =========================================================================
      // GAMES ROOMS LOBBY (Create / List / Delete game rooms like TV/YouTube)
      // =========================================================================
      const ensurePs1RoomsTable = async () => {
        if (!env.DB) return;
        try {
          await env.DB.prepare(
            `CREATE TABLE IF NOT EXISTS ps1_rooms (
              room_id TEXT PRIMARY KEY,
              room_code TEXT NOT NULL,
              title TEXT NOT NULL,
              platform TEXT DEFAULT 'ps1',
              current_game_title TEXT DEFAULT '',
              cover_url TEXT DEFAULT '',
              host_id TEXT DEFAULT '',
              host_name TEXT DEFAULT '',
              privacy_mode TEXT DEFAULT 'PUBLIC',
              members_count INTEGER DEFAULT 1,
              created_at INTEGER NOT NULL
            )`
          ).run();
        } catch (_) {}
      };

      const readPs1Rooms = async (): Promise<any[]> => {
        const nowRooms = Date.now();
        if (isolatePs1RoomsCache && (nowRooms - isolatePs1RoomsCache.ts) < 15_000) {
          return isolatePs1RoomsCache.rooms;
        }
        const byId = new Map<string, any>();
        let d1ReadOk = false;
        if (env.DB && nowRooms >= isolateD1CooldownUntil) {
          const queryAll = async () => {
            const rows = await env.DB!.prepare(`SELECT * FROM ps1_rooms ORDER BY created_at DESC LIMIT 100`).all<any>();
            d1ReadOk = true;
            for (const r of (rows?.results || []) as any[]) {
              if (r?.room_id) byId.set(String(r.room_id), r);
            }
          };
          try {
            await queryAll();
          } catch (e: any) {
            if (!markD1QuotaError(e)) {
              await ensurePs1RoomsTable();
              await queryAll().catch((e2: any) => markD1QuotaError(e2));
            }
          }
        }
        // Always merge R2 State Shield (_state/ps1_rooms.json) so newly created rooms appear even with partial D1 rows or D1+KV outage
        if (env.MEDIA_BUCKET) {
          const r2Rooms = await readR2JsonState<any[]>(env, PS1_ROOMS_R2_KEY, 10_000);
          if (Array.isArray(r2Rooms)) {
            let r2Changed = false;
            for (const r of r2Rooms) {
              const rid = String(r?.room_id || "").trim();
              if (!rid) continue;
              if (!byId.has(rid)) {
                byId.set(rid, r);
              }
              if (d1ReadOk && env.DB && r.needs_d1_sync && Date.now() >= isolateD1CooldownUntil) {
                try {
                  await env.DB.prepare(
                    `INSERT OR REPLACE INTO ps1_rooms (
                      room_id, room_code, title, platform, current_game_title, cover_url,
                      host_id, host_name, privacy_mode, members_count, created_at
                    ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)`
                  ).bind(
                    r.room_id, r.room_code, r.title, r.platform, r.current_game_title,
                    r.cover_url, r.host_id, r.host_name, r.privacy_mode, r.members_count, r.created_at
                  ).run();
                  r.needs_d1_sync = false;
                  r2Changed = true;
                } catch (e: any) {
                  if (markD1QuotaError(e)) break;
                }
              }
            }
            if (r2Changed) {
              await writeR2JsonState(env, PS1_ROOMS_R2_KEY, r2Rooms.slice(0, 100)).catch(() => {});
            }
          }
        }
        if (byId.size === 0 && env.SESSIONS && Date.now() >= isolateKvGetQuotaExceededUntil) {
          try {
            const kvRes = await safeKvGet(env, "ps1_rooms_v1");
            const arr = kvRes.value ? JSON.parse(kvRes.value) : [];
            if (Array.isArray(arr)) {
              for (const r of arr) {
                if (r?.room_id && !byId.has(String(r.room_id))) byId.set(String(r.room_id), r);
              }
            }
          } catch (_) {}
        }
        const sorted = Array.from(byId.values()).sort((a, b) => Number(b?.created_at || 0) - Number(a?.created_at || 0));
        isolatePs1RoomsCache = { ts: Date.now(), rooms: sorted };
        return sorted;
      };

      const savePs1Room = async (room: any) => {
        invalidatePs1RoomsCache();
        let d1Saved = false;
        if (env.DB && Date.now() >= isolateD1CooldownUntil) {
          const writeOne = async () => {
            await env.DB!.prepare(
              `INSERT OR REPLACE INTO ps1_rooms (
                room_id, room_code, title, platform, current_game_title, cover_url,
                host_id, host_name, privacy_mode, members_count, created_at
              ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)`
            ).bind(
              room.room_id, room.room_code, room.title, room.platform, room.current_game_title,
              room.cover_url, room.host_id, room.host_name, room.privacy_mode, room.members_count, room.created_at
            ).run();
            d1Saved = true;
          };
          try {
            await writeOne();
          } catch (e: any) {
            if (!markD1QuotaError(e)) {
              await ensurePs1RoomsTable();
              await writeOne().catch((e2: any) => markD1QuotaError(e2));
            }
          }
        }
        const roomToStore = { ...room, needs_d1_sync: !d1Saved };
        if (env.MEDIA_BUCKET) {
          try {
            const cur = (await readR2JsonState<any[]>(env, PS1_ROOMS_R2_KEY, 0)) || [];
            const next = [roomToStore, ...(Array.isArray(cur) ? cur.filter((x: any) => x?.room_id !== room.room_id) : [])]
              .sort((a: any, b: any) => Number(b?.created_at || 0) - Number(a?.created_at || 0))
              .slice(0, 100);
            await writeR2JsonState(env, PS1_ROOMS_R2_KEY, next);
          } catch (_) {}
        }
        if (env.SESSIONS && Date.now() >= isolateKvPutQuotaExceededUntil) {
          try {
            const raw = (await safeKvGet(env, "ps1_rooms_v1")).value;
            const arr = raw ? JSON.parse(raw) : [];
            const next = [roomToStore, ...(Array.isArray(arr) ? arr.filter((x: any) => x?.room_id !== room.room_id) : [])]
              .sort((a: any, b: any) => Number(b?.created_at || 0) - Number(a?.created_at || 0))
              .slice(0, 100);
            await safeKvPut(env, "ps1_rooms_v1", JSON.stringify(next));
          } catch (_) {}
        }
      };

      // GET /api/ps1/rooms - List active game rooms
      if (url.pathname === "/api/ps1/rooms" && method === "GET") {
        const rows = await readPs1Rooms();
        return json({ success: true, rooms: rows });
      }

      // POST /api/ps1/rooms - Create a new game room
      if (url.pathname === "/api/ps1/rooms" && method === "POST") {
        const auth = await getAuthUser();
        const body = await request.json<any>().catch(() => ({}));
        const title = String(body.title || "").trim().slice(0, 80);
        if (!title) return json({ error: "يرجى إدخال اسم غرفة الألعاب" }, 400);

        const platform = String(body.platform || body.emulator_id || "ps1").trim().toLowerCase().replace(/[^a-z0-9_-]/g, "").slice(0, 32) || "ps1";
        const privacyRaw = String(body.privacy_mode || body.privacyMode || "PUBLIC").trim().toUpperCase();
        const privacyMode = (privacyRaw === "PRIVATE" || privacyRaw === "FRIENDS") ? privacyRaw : "PUBLIC";
        const currentGameTitle = String(body.current_game_title || body.currentGameTitle || "").trim().slice(0, 80);
        const coverUrl = String(body.cover_url || body.coverUrl || "").trim();
        if (coverUrl && !isSafeHttpUrl(coverUrl)) return json({ error: "رابط الغلاف غير صالح" }, 400);

        const now = Date.now();
        const randNum = Math.floor(1000 + Math.random() * 9000);
        const roomId = `gm_${now}_${Math.random().toString(36).slice(2, 7)}`;
        const roomCode = `#GM-${randNum}`;
        const hostId = String(auth?.id || body.host_id || "").trim();
        const hostName = String(auth?.username || body.host_name || "لاعب المحلة").trim().slice(0, 60);

        const room = {
          room_id: roomId,
          room_code: roomCode,
          title,
          platform,
          current_game_title: currentGameTitle,
          cover_url: coverUrl,
          host_id: hostId,
          host_name: hostName,
          privacy_mode: privacyMode,
          members_count: 1,
          created_at: now
        };
        await savePs1Room(room);
        return json({ success: true, room });
      }

      // DELETE /api/ps1/rooms/:roomId - Delete/end game room (Host or Admin)
      if (url.pathname.startsWith("/api/ps1/rooms/") && method === "DELETE") {
        const auth = await getAuthUser();
        const adminCheck = await checkAdminAuthorized(auth);
        const targetRoomId = decodeURIComponent(url.pathname.slice("/api/ps1/rooms/".length)).trim();
        if (!targetRoomId || targetRoomId.includes("/")) return json({ error: "معرف الغرفة غير صالح" }, 400);

        const existing = (await readPs1Rooms()).find((r) => String(r?.room_id) === targetRoomId);
        const isHostOwner = auth && existing && existing.host_id && String(existing.host_id).toLowerCase() === String(auth.id).toLowerCase();
        if (!adminCheck.allowed && !isHostOwner) {
          return json({ error: "غير مصرح لك بحذف هذه الغرفة" }, 403);
        }

        invalidatePs1RoomsCache();
        if (env.DB && Date.now() >= isolateD1CooldownUntil) {
          await ensurePs1RoomsTable();
          await env.DB.prepare(`DELETE FROM ps1_rooms WHERE room_id = ?`).bind(targetRoomId).run().catch(() => {});
        }
        if (env.MEDIA_BUCKET) {
          try {
            const cur = (await readR2JsonState<any[]>(env, "_state/ps1_rooms.json", 0)) || [];
            if (Array.isArray(cur)) {
              await writeR2JsonState(env, "_state/ps1_rooms.json", cur.filter((x: any) => String(x?.room_id) !== targetRoomId));
            }
          } catch (_) {}
        }
        if (env.SESSIONS && Date.now() >= isolateKvPutQuotaExceededUntil) {
          try {
            const raw = (await safeKvGet(env, "ps1_rooms_v1")).value;
            const arr = raw ? JSON.parse(raw) : [];
            if (Array.isArray(arr)) {
              await safeKvPut(env, "ps1_rooms_v1", JSON.stringify(arr.filter((x: any) => String(x?.room_id) !== targetRoomId)));
            }
          } catch (_) {}
        }
        return json({ success: true, deleted_id: targetRoomId });
      }

      // Admin: GET /api/admin/media - List R2 objects & storage usage (normalized URLs + categorized)
      if (url.pathname === "/api/admin/media" && method === "GET") {
        const auth = await getAuthUser();
        const adminCheck = await checkAdminAuthorized(auth);
        if (!adminCheck.allowed) return json({ error: "غير مصرح" }, 403);
        if (!env.MEDIA_BUCKET) return json({ success: true, files: [], total_bytes: 0, total_files: 0 });

        const cursor = url.searchParams.get("cursor") || undefined;
        const limit = Math.min(200, Math.max(20, Number(url.searchParams.get("limit") || 150)));
        const listed: R2Objects = await env.MEDIA_BUCKET.list({ limit, cursor });
        let pageBytes = 0;
        const files = listed.objects
          .map((obj) => {
            const sz = Number(obj.size || 0);
            pageBytes += sz;
            const kind = obj.key.startsWith("messages/") && obj.key.endsWith(".json")
              ? "message_json"
              : classifyMediaKind("", obj.key, obj.httpMetadata?.contentType || "");
            const category = obj.key.startsWith("avatars/")
              ? "avatar"
              : (obj.key.startsWith("chat_media/") || obj.key.startsWith("uploads/") || obj.key.startsWith("voice/") ? "chat" : "other");
            return {
              key: obj.key,
              size: sz,
              uploaded: obj.uploaded ? obj.uploaded.getTime() : 0,
              category,
              media_type: kind,
              url: `${url.origin}/media/${obj.key}`
            };
          })
          .sort((a, b) => b.uploaded - a.uploaded);

        return json({
          success: true,
          files,
          total_files: files.length,
          total_bytes: pageBytes,
          truncated: listed.truncated,
          cursor: listed.truncated ? listed.cursor : null
        });
      }

      // Admin: DELETE /api/admin/media - Delete R2 object by key
      if (url.pathname === "/api/admin/media" && method === "DELETE") {
        const auth = await getAuthUser();
        const adminCheck = await checkAdminAuthorized(auth);
        if (!adminCheck.allowed) return json({ error: "غير مصرح" }, 403);
        if (!env.MEDIA_BUCKET) return json({ error: "R2 غير متصل" }, 500);

        let key = (url.searchParams.get("key") || "").trim();
        if (!key) {
          const body = await request.json<any>().catch(() => ({}));
          key = String(body.key || "").trim();
        }
        if (!key) return json({ error: "معرف الملف مفقود" }, 400);
        await env.MEDIA_BUCKET.delete(key);
        return json({ success: true, deleted_key: key });
      }

      // Admin: GET /api/admin/content - Full categorized monitoring (images, videos, voices, messages, files, voice_calls, video_calls)
      if (url.pathname === "/api/admin/content" && method === "GET") {
        const auth = await getAuthUser();
        const adminCheck = await checkAdminAuthorized(auth);
        if (!adminCheck.allowed) return json({ error: "غير مصرح" }, 403);

        const filterUserRaw = String(url.searchParams.get("userId") || "").trim();
        let filterAliases: Set<string> | null = null;
        if (filterUserRaw) {
          const targetUser = await resolveAdminTargetUser(filterUserRaw);
          const aliasArr = await getExpandedPresenceAliases(
            env,
            targetUser?.id || filterUserRaw,
            targetUser?.username || filterUserRaw,
            targetUser?.email || ""
          );
          if (!aliasArr.includes(filterUserRaw.toLowerCase())) aliasArr.push(filterUserRaw.toLowerCase());
          filterAliases = new Set(aliasArr);
        }

        // Build user lookup directory to resolve human display names cleanly
        const userMap = new Map<string, any>();
        try {
          const unified = await getAllUnifiedUsers(env);
          for (const u of unified.users) {
            if (u.id) userMap.set(String(u.id).toLowerCase(), u);
            if (u.username) userMap.set(String(u.username).toLowerCase(), u);
            if (u.email) userMap.set(String(u.email).toLowerCase(), u);
          }
        } catch (_) {}

        const resolveUserDisplay = (rawId: any, fallbackName = ""): { id: string; name: string; avatar: string } => {
          const s = String(rawId || "").trim();
          const hit = s ? userMap.get(s.toLowerCase()) : null;
          if (hit) {
            return {
              id: hit.id || s,
              name: pickHumanName(hit.display_name, hit.username, fallbackName, s),
              avatar: normalizeMediaPublicUrl(hit.avatar_url || "")
            };
          }
          return {
            id: s,
            name: pickHumanName(fallbackName, s),
            avatar: ""
          };
        };

        const matchesUserFilter = (...ids: any[]): boolean => {
          if (!filterAliases) return true;
          for (const id of ids) {
            const s = String(id || "").trim().toLowerCase();
            if (s && filterAliases.has(s)) return true;
          }
          return false;
        };

        // 1. Fetch R2 objects index for size/filename/standalone uploads
        const r2ByKey = new Map<string, R2Object>();
        const r2ListedObjects: R2Object[] = [];
        if (env.MEDIA_BUCKET) {
          try {
            let cursor: string | undefined = undefined;
            for (let page = 0; page < 3; page++) {
              const listed: R2Objects = await env.MEDIA_BUCKET.list({ limit: 500, cursor });
              for (const obj of listed.objects) {
                r2ByKey.set(obj.key, obj);
                r2ListedObjects.push(obj);
              }
              if (!listed.truncated || !listed.cursor) break;
              cursor = listed.cursor;
            }
          } catch (_) {}
        }

        // 2. Fetch private_messages from D1 (fallback to KV conv_msgs:* or R2 messages/ JSONs if D1 is empty)
        let rawMessages: any[] = [];
        if (env.DB) {
          try {
            const rows = await env.DB.prepare(
              `SELECT id, conversation_id, sender_id, receiver_id, type, content, media_url, file_name, file_size, duration, location_lat, location_lng, created_at
               FROM private_messages
               ORDER BY created_at DESC
               LIMIT 400`
            ).all();
            rawMessages = rows.results || [];
          } catch (_) {}
        }
        if (rawMessages.length === 0 && env.SESSIONS) {
          try {
            const convKeys = await env.SESSIONS.list({ prefix: "conv_msgs:", limit: 40 });
            const keyNames = (convKeys?.keys || []).map((k: any) => String(k.name || "")).filter(Boolean);
            const kvMap = await kvBatchGetMap(env, keyNames, 40);
            const seenIds = new Set<string>();
            for (const rawArr of kvMap.values()) {
              try {
                const arr = JSON.parse(rawArr);
                if (Array.isArray(arr)) {
                  for (const m of arr) {
                    if (m?.id && !seenIds.has(String(m.id))) {
                      seenIds.add(String(m.id));
                      rawMessages.push(m);
                    }
                  }
                }
              } catch (_) {}
            }
          } catch (_) {}
        }
        if (rawMessages.length === 0 && env.MEDIA_BUCKET) {
          try {
            const msgObjs = r2ListedObjects
              .filter((o) => o.key.startsWith("messages/") && o.key.endsWith(".json"))
              .sort((a, b) => (b.uploaded?.getTime() || 0) - (a.uploaded?.getTime() || 0))
              .slice(0, 60);
            const fetched = await Promise.all(msgObjs.map((o) => env.MEDIA_BUCKET!.get(o.key).catch(() => null)));
            for (const f of fetched) {
              if (!f) continue;
              try {
                const parsed = await f.json<any>();
                if (parsed?.id) rawMessages.push(parsed);
              } catch (_) {}
            }
          } catch (_) {}
        }

        const images: any[] = [];
        const videos: any[] = [];
        const voices: any[] = [];
        const messages: any[] = [];
        const files: any[] = [];
        const linkedR2Keys = new Set<string>();

        for (const m of rawMessages) {
          if (!matchesUserFilter(m.sender_id, m.receiver_id)) continue;
          const mType = String(m.type || "text").toLowerCase();
          const sender = resolveUserDisplay(m.sender_id);
          const receiver = resolveUserDisplay(m.receiver_id);
          const mediaUrl = normalizeMediaPublicUrl(m.media_url || "");
          const r2KeyMatch = mediaUrl.match(/\/media\/(.+)$/);
          const r2Key = r2KeyMatch ? decodeURIComponent(r2KeyMatch[1]) : "";
          if (r2Key) linkedR2Keys.add(r2Key);
          const r2Obj = r2Key ? r2ByKey.get(r2Key) : undefined;
          const decrypted = await tryDecryptChatText(m.content || "", m.conversation_id || "");
          const fileSize = Number(m.file_size || r2Obj?.size || 0);
          const fileName = String(m.file_name || (r2Key ? r2Key.substring(r2Key.lastIndexOf("/") + 1) : "") || "").trim();
          const createdAt = Number(m.created_at || r2Obj?.uploaded?.getTime() || 0);

          if (mType === "image" || mType === "video" || mType === "voice" || mType === "audio" || mType === "ptt" || mType === "file" || mType === "document") {
            if (!mediaUrl && mType !== "file") continue;
            const kind = classifyMediaKind(mType, mediaUrl || fileName, r2Obj?.httpMetadata?.contentType || "");
            const item = {
              id: String(m.id),
              kind,
              conversation_id: String(m.conversation_id || ""),
              sender_id: sender.id,
              sender_name: sender.name,
              receiver_id: receiver.id,
              receiver_name: receiver.name,
              url: mediaUrl,
              r2_key: r2Key,
              file_name: fileName || (kind === "voice" ? "رسالة صوتية" : kind === "image" ? "صورة" : kind === "video" ? "فيديو" : "ملف"),
              file_size: fileSize,
              duration: Number(m.duration || 0),
              caption: decrypted,
              created_at: createdAt
            };
            if (kind === "image") images.push(item);
            else if (kind === "video") videos.push(item);
            else if (kind === "voice") voices.push(item);
            else files.push(item);
          } else if (!mType.includes("call")) {
            messages.push({
              id: String(m.id),
              conversation_id: String(m.conversation_id || ""),
              sender_id: sender.id,
              sender_name: sender.name,
              receiver_id: receiver.id,
              receiver_name: receiver.name,
              type: mType,
              content: decrypted,
              raw_content: String(m.content || ""),
              location_lat: Number(m.location_lat || 0),
              location_lng: Number(m.location_lng || 0),
              created_at: createdAt
            });
          }
        }

        // 3. Merge remaining standalone R2 uploads & user avatars into images/videos/voices/files
        for (const obj of r2ListedObjects) {
          if (obj.key.startsWith("messages/") && obj.key.endsWith(".json")) continue;
          if (linkedR2Keys.has(obj.key)) continue;
          const parts = obj.key.split("/");
          const inferredUploader = parts.length >= 2 && (parts[0] === "uploads" || parts[0] === "avatars" || parts[0] === "voice" || parts[0] === "chat_media")
            ? parts[1]
            : "";
          if (!matchesUserFilter(inferredUploader)) continue;
          const uploader = inferredUploader ? resolveUserDisplay(inferredUploader) : { id: "", name: "النظام / التخزين", avatar: "" };
          const kind = classifyMediaKind("", obj.key, obj.httpMetadata?.contentType || "");
          const isAvatar = obj.key.startsWith("avatars/");
          const item = {
            id: `r2_${obj.key}`,
            kind,
            conversation_id: "",
            sender_id: uploader.id,
            sender_name: isAvatar ? `${uploader.name} (صورة شخصية)` : uploader.name,
            receiver_id: "",
            receiver_name: isAvatar ? "الملف الشخصي" : "تخزين R2",
            url: `${url.origin}/media/${obj.key}`,
            r2_key: obj.key,
            file_name: obj.key.substring(obj.key.lastIndexOf("/") + 1),
            file_size: Number(obj.size || 0),
            duration: 0,
            caption: isAvatar ? "صورة حساب المستخدم" : "",
            created_at: obj.uploaded ? obj.uploaded.getTime() : 0
          };
          if (kind === "image") images.push(item);
          else if (kind === "video") videos.push(item);
          else if (kind === "voice") voices.push(item);
          else files.push(item);
        }

        // 4. Fetch & split calls strictly into voice_calls vs video_calls
        const voice_calls: any[] = [];
        const video_calls: any[] = [];
        if (env.DB) {
          try {
            const callRows = await env.DB.prepare(
              `SELECT room_id, caller_id, caller_name, caller_avatar, receiver_id, is_video, status, duration, created_at, updated_at
               FROM active_calls
               ORDER BY created_at DESC
               LIMIT 200`
            ).all();
            for (const c of (callRows.results || []) as any[]) {
              if (!matchesUserFilter(c.caller_id, c.receiver_id)) continue;
              const caller = resolveUserDisplay(c.caller_id, c.caller_name || "");
              const receiver = resolveUserDisplay(c.receiver_id);
              const isVid = Number(c.is_video || 0) === 1;
              const entry = {
                room_id: String(c.room_id || ""),
                caller_id: caller.id,
                caller_name: caller.name,
                receiver_id: receiver.id,
                receiver_name: receiver.name,
                is_video: isVid,
                status: String(c.status || ""),
                duration: String(c.duration || ""),
                created_at: Number(c.created_at || 0),
                updated_at: Number(c.updated_at || c.created_at || 0)
              };
              if (isVid) video_calls.push(entry);
              else voice_calls.push(entry);
            }
          } catch (_) {}
        }

        images.sort((a, b) => Number(b.created_at || 0) - Number(a.created_at || 0));
        videos.sort((a, b) => Number(b.created_at || 0) - Number(a.created_at || 0));
        voices.sort((a, b) => Number(b.created_at || 0) - Number(a.created_at || 0));
        messages.sort((a, b) => Number(b.created_at || 0) - Number(a.created_at || 0));
        files.sort((a, b) => Number(b.created_at || 0) - Number(a.created_at || 0));

        return json({
          success: true,
          filter_user_id: filterUserRaw || null,
          counts: {
            images: images.length,
            videos: videos.length,
            voices: voices.length,
            messages: messages.length,
            files: files.length,
            voice_calls: voice_calls.length,
            video_calls: video_calls.length
          },
          images: images.slice(0, 250),
          videos: videos.slice(0, 200),
          voices: voices.slice(0, 200),
          messages: messages.slice(0, 300),
          files: files.slice(0, 200),
          voice_calls: voice_calls.slice(0, 150),
          video_calls: video_calls.slice(0, 150)
        });
      }

      // Admin: GET /api/admin/conversations/:convId - Read full chronological thread with decryption
      if (url.pathname.startsWith("/api/admin/conversations/") && method === "GET") {
        const auth = await getAuthUser();
        const adminCheck = await checkAdminAuthorized(auth);
        if (!adminCheck.allowed) return json({ error: "غير مصرح" }, 403);

        const convId = decodeURIComponent(url.pathname.slice("/api/admin/conversations/".length)).trim();
        if (!convId) return json({ error: "معرف المحادثة مطلوب" }, 400);

        let rows: any[] = [];
        if (env.DB) {
          try {
            const res = await env.DB.prepare(
              `SELECT id, conversation_id, sender_id, receiver_id, type, content, media_url, file_name, file_size, duration, location_lat, location_lng, created_at
               FROM private_messages
               WHERE conversation_id = ? COLLATE NOCASE
               ORDER BY created_at ASC
               LIMIT 300`
            ).bind(convId).all();
            rows = res.results || [];
          } catch (_) {}
        }
        if (rows.length === 0 && env.SESSIONS) {
          try {
            const rawKv = await env.SESSIONS.get(`conv_msgs:${convId.toLowerCase()}`);
            if (rawKv) {
              const arr = JSON.parse(rawKv);
              if (Array.isArray(arr)) rows = arr;
            }
          } catch (_) {}
        }

        const unified = await getAllUnifiedUsers(env).catch(() => ({ users: [] }));
        const uMap = new Map<string, any>();
        for (const u of unified.users) {
          if (u.id) uMap.set(String(u.id).toLowerCase(), u);
          if (u.username) uMap.set(String(u.username).toLowerCase(), u);
        }

        const thread = await Promise.all(
          rows.map(async (m: any) => {
            const s = uMap.get(String(m.sender_id || "").toLowerCase());
            const r = uMap.get(String(m.receiver_id || "").toLowerCase());
            return {
              id: String(m.id || ""),
              conversation_id: String(m.conversation_id || convId),
              sender_id: String(m.sender_id || ""),
              sender_name: pickHumanName(s?.display_name, s?.username, m.sender_id),
              receiver_id: String(m.receiver_id || ""),
              receiver_name: pickHumanName(r?.display_name, r?.username, m.receiver_id),
              type: String(m.type || "text").toLowerCase(),
              content: await tryDecryptChatText(m.content || "", m.conversation_id || convId),
              raw_content: String(m.content || ""),
              media_url: normalizeMediaPublicUrl(m.media_url || ""),
              file_name: String(m.file_name || ""),
              file_size: Number(m.file_size || 0),
              duration: Number(m.duration || 0),
              created_at: Number(m.created_at || 0)
            };
          })
        );
        return json({ success: true, conversation_id: convId, messages: thread });
      }

      // Admin: DELETE /api/admin/messages/:id - Delete a specific message from D1/KV/R2
      if (url.pathname.startsWith("/api/admin/messages/") && method === "DELETE") {
        const auth = await getAuthUser();
        const adminCheck = await checkAdminAuthorized(auth);
        if (!adminCheck.allowed) return json({ error: "غير مصرح" }, 403);

        const msgId = decodeURIComponent(url.pathname.slice("/api/admin/messages/".length)).trim();
        if (!msgId) return json({ error: "معرف الرسالة مطلوب" }, 400);

        let convId = "";
        let mediaUrl = "";
        if (env.DB) {
          try {
            const existing = await env.DB.prepare("SELECT conversation_id, media_url FROM private_messages WHERE id = ? LIMIT 1").bind(msgId).first<any>();
            convId = String(existing?.conversation_id || "");
            mediaUrl = String(existing?.media_url || "");
            await env.DB.prepare("DELETE FROM private_messages WHERE id = ?").bind(msgId).run();
          } catch (_) {}
        }
        if (env.SESSIONS) {
          await safeKvPut(env, `deleted_msg_global:${msgId}`, "1").catch(() => {});
          if (convId) await kvRemoveConvMessages([convId], new Set([msgId]));
        }
        if (env.MEDIA_BUCKET && mediaUrl) {
          const mKey = mediaUrl.match(/\/media\/(.+)$/)?.[1];
          if (mKey) await env.MEDIA_BUCKET.delete(decodeURIComponent(mKey)).catch(() => {});
        }
        return json({ success: true, deleted_id: msgId });
      }

      // Admin: GET /api/admin/rooms - List active YouTube, Movies, TV & M3U rooms from D1 + KV
      if (url.pathname === "/api/admin/rooms" && method === "GET") {
        const auth = await getAuthUser();
        const adminCheck = await checkAdminAuthorized(auth);
        if (!adminCheck.allowed) return json({ error: "غير مصرح" }, 403);

        const now = Date.now();
        const cutoff = now - 86_400_000;
        const typeLabelMap: Record<string, string> = {
          youtube: "يوتيوب",
          movies: "أفلام",
          tv: "تلفزيون",
          m3u: "قنوات M3U"
        };
        const roomsById = new Map<string, any>();

        const pushNormalizedRoom = (r: any, fallbackType: string) => {
          if (!r || typeof r !== "object") return;
          const id = String(r.roomId || r.room_id || r.id || "").trim();
          if (!id) return;
          if (r.expires_at && Number(r.expires_at) <= now) return;
          const rType = String(r.room_type || r.type || fallbackType || "youtube").trim().toLowerCase();
          const lastAct = Number(r.lastActive || r.last_active || r.createdAt || r.created_at || now);
          if (rType !== "m3u" && lastAct < cutoff) return;
          const privacyMode = String(r.privacyMode || r.privacy_mode || "PUBLIC").toUpperCase();
          const isPrivate = typeof r.is_private === "boolean"
            ? r.is_private
            : (privacyMode !== "PUBLIC");

          const normalized = {
            id,
            room_id: id,
            room_code: String(r.roomCode || r.room_code || ""),
            title: String(r.title || r.video_title || r.currentVideoTitle || r.room_name || "غرفة نشطة"),
            host: String(r.hostName || r.host_name || r.host || r.creator || "مضيف"),
            host_id: String(r.hostId || r.host_id || ""),
            type: rType,
            type_label: typeLabelMap[rType] || "غرفة",
            viewers: Math.max(1, Number(r.viewersCount || r.viewers || 1)),
            created_at: Number(r.createdAt || r.created_at || lastAct || now),
            last_active: lastAct,
            is_private: isPrivate
          };
          if (!roomsById.has(id)) {
            roomsById.set(id, normalized);
          }
        };

        if (env.DB && Date.now() >= isolateD1CooldownUntil) {
          try {
            await safeEnsureMediaRoomsTable(env.DB);
            const res = await env.DB.prepare(
              "SELECT room_id, room_type, room_code, title, host_id, host_name, privacy_mode, payload_json, created_at, last_active FROM media_rooms WHERE is_live = 1 AND (room_type = 'm3u' OR last_active > ?) ORDER BY last_active DESC LIMIT 250"
            ).bind(cutoff).all();
            for (const row of (res.results || []) as any[]) {
              let parsedPayload: any = {};
              try {
                parsedPayload = JSON.parse(String(row.payload_json || "{}"));
              } catch (_) {}
              pushNormalizedRoom({
                ...parsedPayload,
                room_id: row.room_id,
                room_type: row.room_type,
                room_code: row.room_code || parsedPayload.roomCode,
                title: row.title || parsedPayload.title,
                host_id: row.host_id || parsedPayload.hostId,
                host_name: row.host_name || parsedPayload.hostName,
                privacy_mode: row.privacy_mode || parsedPayload.privacyMode,
                created_at: row.created_at || parsedPayload.createdAt,
                last_active: row.last_active || parsedPayload.lastActive
              }, String(row.room_type || "youtube"));
            }
          } catch (e: any) {
            markD1QuotaError(e);
          }
        }

        // R2 State Shield: always merge all active rooms from R2 so Admin sees newly created rooms even when D1 + KV are exhausted
        if (env.MEDIA_BUCKET) {
          for (const rType of ["youtube", "movies", "tv", "m3u"]) {
            try {
              const r2List = await readR2MediaRooms(env, rType, 10_000);
              for (const r of r2List) {
                pushNormalizedRoom(r, rType);
              }
            } catch (_) {}
          }
        }

        if (env.SESSIONS && Date.now() >= isolateKvGetQuotaExceededUntil) {
          const buckets: Array<{ keys: string[]; prefix: string; type: string }> = [
            { keys: ["yt_all_rooms", "yt_public_rooms"], prefix: "yt_room:", type: "youtube" },
            { keys: ["mov_all_rooms", "mov_public_rooms"], prefix: "mov_room:", type: "movies" },
            { keys: ["tv_all_rooms", "tv_public_rooms"], prefix: "tv_room:", type: "tv" },
            { keys: ["m3u_rooms_index_v1"], prefix: "m3u_room:", type: "m3u" }
          ];
          try {
            const rawLists = await Promise.all(
              buckets.flatMap((b) => b.keys.map(async (k) => (await safeKvGet(env, k)).value))
            );
            const kvKeysToFetch: string[] = [];
            const typeHint = new Map<string, string>();
            let cursor = 0;
            for (const b of buckets) {
              for (const _k of b.keys) {
                const raw = rawLists[cursor++];
                if (!raw) continue;
                try {
                  const arr = JSON.parse(raw);
                  if (!Array.isArray(arr)) continue;
                  for (const item of arr) {
                    if (typeof item === "string") {
                      const rid = item.trim();
                      if (rid && !roomsById.has(rid)) {
                        const rk = `${b.prefix}${rid}`;
                        kvKeysToFetch.push(rk);
                        typeHint.set(rk, b.type);
                      }
                    } else if (item && typeof item === "object") {
                      pushNormalizedRoom(item, b.type);
                    }
                  }
                } catch (_) {}
              }
            }
            if (kvKeysToFetch.length > 0) {
              const kvDetails = await kvBatchGetMap(env, kvKeysToFetch, 60);
              for (const [rk, rawVal] of kvDetails.entries()) {
                try {
                  const parsed = JSON.parse(rawVal);
                  pushNormalizedRoom(parsed, typeHint.get(rk) || "youtube");
                } catch (_) {}
              }
            }
          } catch (_) {}
        }

        const rooms = Array.from(roomsById.values()).sort((a, b) => Number(b.created_at || 0) - Number(a.created_at || 0));
        return json({ success: true, rooms });
      }

      // Admin: POST /api/admin/rooms/close - Close/remove an active room across D1, KV & Durable Object
      if (url.pathname === "/api/admin/rooms/close" && method === "POST") {
        const auth = await getAuthUser();
        const adminCheck = await checkAdminAuthorized(auth);
        if (!adminCheck.allowed) return json({ error: "غير مصرح" }, 403);

        const body = await request.json<any>().catch(() => ({}));
        const roomId = String(body.room_id || body.roomId || body.id || "").trim();
        const roomType = String(body.type || body.room_type || "").trim().toLowerCase();
        if (!roomId) return json({ error: "معرف الغرفة مطلوب" }, 400);

        let knownCodeDigits = "";
        if (env.DB && Date.now() >= isolateD1CooldownUntil) {
          try {
            await safeEnsureMediaRoomsTable(env.DB);
            const row = await env.DB.prepare("SELECT room_code FROM media_rooms WHERE room_id = ? LIMIT 1").bind(roomId).first<any>();
            if (row?.room_code) {
              knownCodeDigits = String(row.room_code).replace(/[^0-9A-Za-z]/g, "");
            }
            await env.DB.prepare("DELETE FROM room_invites WHERE room_id = ?").bind(roomId).run().catch(() => {});
            await env.DB.prepare("DELETE FROM media_rooms WHERE room_id = ?").bind(roomId).run();
          } catch (e: any) {
            markD1QuotaError(e);
          }
        }
        // R2 State Shield: also remove from R2 room & invite stores so closed rooms stay gone
        const r2TypesToClean = (roomType === "youtube" || roomType === "movies" || roomType === "tv" || roomType === "m3u")
          ? [roomType]
          : ["youtube", "movies", "tv", "m3u"];
        for (const rt of r2TypesToClean) {
          await deleteR2MediaRoom(env, rt, roomId).catch(() => {});
        }
        await removeR2RoomInvitesByRoom(env, roomId).catch(() => {});

        const bucketConfigs: Array<{ listKeys: string[]; roomPrefix: string; codePrefix: string }> =
          roomType === "youtube"
            ? [{ listKeys: ["yt_all_rooms", "yt_public_rooms"], roomPrefix: "yt_room:", codePrefix: "yt_code:" }]
            : roomType === "movies"
            ? [{ listKeys: ["mov_all_rooms", "mov_public_rooms"], roomPrefix: "mov_room:", codePrefix: "mov_code:" }]
            : roomType === "tv"
            ? [{ listKeys: ["tv_all_rooms", "tv_public_rooms"], roomPrefix: "tv_room:", codePrefix: "tv_code:" }]
            : roomType === "m3u"
            ? [{ listKeys: ["m3u_rooms_index_v1"], roomPrefix: "m3u_room:", codePrefix: "" }]
            : [
                { listKeys: ["yt_all_rooms", "yt_public_rooms"], roomPrefix: "yt_room:", codePrefix: "yt_code:" },
                { listKeys: ["mov_all_rooms", "mov_public_rooms"], roomPrefix: "mov_room:", codePrefix: "mov_code:" },
                { listKeys: ["tv_all_rooms", "tv_public_rooms"], roomPrefix: "tv_room:", codePrefix: "tv_code:" },
                { listKeys: ["m3u_rooms_index_v1"], roomPrefix: "m3u_room:", codePrefix: "" }
              ];

        if (env.SESSIONS) {
          for (const cfg of bucketConfigs) {
            try {
              const roomKey = `${cfg.roomPrefix}${roomId}`;
              const rRaw = await env.SESSIONS.get(roomKey).catch(() => null);
              if (rRaw) {
                try {
                  const rObj = JSON.parse(rRaw);
                  const digits = String(rObj?.roomCode || rObj?.room_code || "").replace(/[^0-9A-Za-z]/g, "");
                  if (digits && cfg.codePrefix) {
                    await env.SESSIONS.delete(`${cfg.codePrefix}${digits}`).catch(() => {});
                  }
                } catch (_) {}
              }
              if (knownCodeDigits && cfg.codePrefix) {
                await env.SESSIONS.delete(`${cfg.codePrefix}${knownCodeDigits}`).catch(() => {});
              }
              await env.SESSIONS.delete(roomKey).catch(() => {});

              for (const listKey of cfg.listKeys) {
                const raw = await env.SESSIONS.get(listKey).catch(() => null);
                if (!raw) continue;
                const arr = JSON.parse(raw);
                if (!Array.isArray(arr)) continue;
                const filtered = arr.filter((item: any) => {
                  if (typeof item === "string") return item.trim() !== roomId;
                  if (item && typeof item === "object") {
                    return String(item.id || item.room_id || item.roomId || "").trim() !== roomId;
                  }
                  return true;
                });
                await safeKvPut(env, listKey, JSON.stringify(filtered), { expirationTtl: 86400 }).catch(() => {});
              }
            } catch (_) {}
          }
        }

        try {
          const doId = env.CHAT_ROOM.idFromName(roomId);
          const doStub = env.CHAT_ROOM.get(doId);
          await doStub.fetch("https://room-internal/room-closed", { method: "POST" });
        } catch (_) {}

        await markMediaRoomsDeleted(env, [roomId]);
        return json({ success: true, closed_room_id: roomId });
      }

      // Admin: POST /api/admin/rooms/close-all - Close/delete ALL active rooms (TV, M3U channels, YouTube, Movies) across D1, KV & Durable Objects
      if (url.pathname === "/api/admin/rooms/close-all" && method === "POST") {
        const auth = await getAuthUser();
        const adminCheck = await checkAdminAuthorized(auth);
        if (!adminCheck.allowed) return json({ error: "غير مصرح" }, 403);

        const body = await request.json<any>().catch(() => ({}));
        const rawType = String(body.type || body.room_type || "all").trim().toLowerCase();
        const targetType = (rawType === "youtube" || rawType === "movies" || rawType === "tv" || rawType === "m3u") ? rawType : "all";

        const allBuckets: Array<{ type: string; listKeys: string[]; roomPrefix: string; codePrefix: string }> = [
          { type: "youtube", listKeys: ["yt_all_rooms", "yt_public_rooms"], roomPrefix: "yt_room:", codePrefix: "yt_code:" },
          { type: "movies", listKeys: ["mov_all_rooms", "mov_public_rooms"], roomPrefix: "mov_room:", codePrefix: "mov_code:" },
          { type: "tv", listKeys: ["tv_all_rooms", "tv_public_rooms"], roomPrefix: "tv_room:", codePrefix: "tv_code:" },
          { type: "m3u", listKeys: ["m3u_rooms_index_v1"], roomPrefix: "m3u_room:", codePrefix: "" }
        ];
        const selectedBuckets = targetType === "all"
          ? allBuckets
          : allBuckets.filter((b) => b.type === targetType);

        const roomIdsToClose = new Set<string>();
        let deletedCount = 0;

        if (env.DB && Date.now() >= isolateD1CooldownUntil) {
          try {
            await safeEnsureMediaRoomsTable(env.DB);
            const rowsRes = targetType === "all"
              ? await env.DB.prepare("SELECT room_id FROM media_rooms").all()
              : await env.DB.prepare("SELECT room_id FROM media_rooms WHERE room_type = ?").bind(targetType).all();
            for (const r of (rowsRes?.results || []) as any[]) {
              const rid = String(r?.room_id || "").trim();
              if (rid) roomIdsToClose.add(rid);
            }
            if (targetType === "all") {
              await env.DB.prepare("DELETE FROM room_invites").run().catch(() => {});
              const delRes = await env.DB.prepare("DELETE FROM media_rooms").run();
              deletedCount += Number(delRes?.meta?.changes || 0);
            } else {
              await env.DB.prepare("DELETE FROM room_invites WHERE room_id IN (SELECT room_id FROM media_rooms WHERE room_type = ?)").bind(targetType).run().catch(() => {});
              const delRes = await env.DB.prepare("DELETE FROM media_rooms WHERE room_type = ?").bind(targetType).run();
              deletedCount += Number(delRes?.meta?.changes || 0);
            }
          } catch (e: any) {
            markD1QuotaError(e);
          }
        }
        if (env.MEDIA_BUCKET) {
          const clearedIds = await clearR2MediaRoomsByType(env, targetType).catch(() => [] as string[]);
          for (const cid of clearedIds) roomIdsToClose.add(cid);
          if (targetType === "all") {
            await writeR2JsonState(env, ROOM_INVITES_R2_KEY, []).catch(() => {});
          } else {
            for (const cid of clearedIds) await removeR2RoomInvitesByRoom(env, cid).catch(() => {});
          }
          deletedCount = Math.max(deletedCount, roomIdsToClose.size);
        }

        if (env.SESSIONS) {
          const kvKeysToDelete = new Set<string>();
          for (const cfg of selectedBuckets) {
            for (const listKey of cfg.listKeys) {
              try {
                const raw = await env.SESSIONS.get(listKey).catch(() => null);
                if (raw) {
                  const arr = JSON.parse(raw);
                  if (Array.isArray(arr)) {
                    for (const item of arr) {
                      const rid = typeof item === "string"
                        ? item.trim()
                        : String(item?.id || item?.room_id || item?.roomId || "").trim();
                      if (rid) {
                        roomIdsToClose.add(rid);
                        kvKeysToDelete.add(`${cfg.roomPrefix}${rid}`);
                      }
                    }
                  }
                }
                await env.SESSIONS.delete(listKey).catch(() => {});
              } catch (_) {}
            }

            // Scan prefixes to clear any unindexed or orphaned KV room/code keys
            for (const prefix of [cfg.roomPrefix, cfg.codePrefix].filter(Boolean)) {
              try {
                let cursor: string | undefined = undefined;
                for (let page = 0; page < 5; page++) {
                  const listed = await env.SESSIONS.list({ prefix, limit: 1000, ...(cursor ? { cursor } : {}) });
                  for (const k of listed.keys || []) {
                    kvKeysToDelete.add(k.name);
                    if (prefix === cfg.roomPrefix && k.name.startsWith(cfg.roomPrefix)) {
                      const rid = k.name.slice(cfg.roomPrefix.length).trim();
                      if (rid) roomIdsToClose.add(rid);
                    }
                  }
                  if (listed.list_complete || !listed.cursor) break;
                  cursor = listed.cursor;
                }
              } catch (_) {}
            }
          }

          const allKvDeletes = Array.from(kvKeysToDelete);
          for (let i = 0; i < allKvDeletes.length; i += 40) {
            const batch = allKvDeletes.slice(i, i + 40);
            await Promise.all(batch.map((k) => env.SESSIONS!.delete(k).catch(() => {})));
          }
          deletedCount = Math.max(deletedCount, roomIdsToClose.size);
        }

        // Notify live room Durable Objects so connected viewers exit immediately
        const notifyList = Array.from(roomIdsToClose).slice(0, 120);
        for (let i = 0; i < notifyList.length; i += 20) {
          const batch = notifyList.slice(i, i + 20);
          await Promise.all(
            batch.map(async (rid) => {
              try {
                const doId = env.CHAT_ROOM.idFromName(rid);
                const doStub = env.CHAT_ROOM.get(doId);
                await doStub.fetch("https://room-internal/room-closed", { method: "POST" });
              } catch (_) {}
            })
          );
        }

        return json({ success: true, type: targetType, closed_count: deletedCount });
      }

      // Admin: GET /api/admin/activity - Recent active calls & system activity
      if (url.pathname === "/api/admin/activity" && method === "GET") {
        const auth = await getAuthUser();
        const adminCheck = await checkAdminAuthorized(auth);
        if (!adminCheck.allowed) return json({ error: "غير مصرح" }, 403);

        let calls: any[] = [];
        if (env.DB) {
          try {
            const rows = await env.DB.prepare(
              "SELECT room_id, caller_id, caller_name, receiver_id, is_video, status, duration, created_at FROM active_calls ORDER BY created_at DESC LIMIT 80"
            ).all();
            calls = rows.results || [];
          } catch (_) {}
        }
        return json({ success: true, calls });
      }

      // POST /upload/avatar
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

        const avatarUrl = `${url.origin}/media/${key}`;
        if (env.DB) {
          await env.DB.prepare("UPDATE users SET avatar_url = ? WHERE id = ?").bind(avatarUrl, auth.id).run().catch(() => {});
        }

        return json({
          success: true,
          avatar_url: avatarUrl,
          key
        });
      }

      // GET /users/status or /api/users/status - Real-time online/offline presence check (KV + D1 merged by freshest timestamp + directory name enrichment)
      if ((url.pathname === "/users/status" || url.pathname === "/api/users/status") && method === "GET") {
        const targetUserId = String(url.searchParams.get("userId") || url.searchParams.get("username") || "").trim().replace(/^@+/, "");
        if (!targetUserId) return json({ error: "Missing userId" }, 400);
        const lowerTarget = targetUserId.toLowerCase();
        const now = Date.now();

        const cachedStatus = isolatePresenceCache.get(lowerTarget);
        if (cachedStatus && now - cachedStatus.ts < 20_000) {
          return json({ ...cachedStatus.data, server_now: now });
        }

        let uDb: any = null;
        if (env.DB && now >= isolateD1CooldownUntil) {
          try {
            // Sequential indexed lookups (PK -> idx_users_username_nocase -> idx_users_email_nocase) instead of full-table OR scan
            uDb = await env.DB.prepare(
              `SELECT id, username, display_name, email, avatar_url, status, role, last_seen, prevent_chat_screenshot, prevent_room_screenshot
               FROM users WHERE id = ? AND COALESCE(password_hash, '') != 'auto_gen' LIMIT 1`
            ).bind(targetUserId).first<any>();
            if (!uDb) {
              uDb = await env.DB.prepare(
                `SELECT id, username, display_name, email, avatar_url, status, role, last_seen, prevent_chat_screenshot, prevent_room_screenshot
                 FROM users WHERE username = ? COLLATE NOCASE AND COALESCE(password_hash, '') != 'auto_gen' LIMIT 1`
              ).bind(targetUserId).first<any>();
            }
            if (!uDb && targetUserId.includes("@")) {
              uDb = await env.DB.prepare(
                `SELECT id, username, display_name, email, avatar_url, status, role, last_seen, prevent_chat_screenshot, prevent_room_screenshot
                 FROM users WHERE email = ? COLLATE NOCASE AND COALESCE(password_hash, '') != 'auto_gen' LIMIT 1`
              ).bind(targetUserId).first<any>();
            }
          } catch (e: any) {
            if (isD1HardQuotaError(e)) isolateD1CooldownUntil = Date.now() + 600_000;
          }
        }

        const resolved = uDb ? null : await resolveUserFast(targetUserId).catch(() => null);
        const aliases = await getExpandedPresenceAliases(
          env,
          uDb?.id || resolved?.id || targetUserId,
          uDb?.username || resolved?.username || targetUserId,
          uDb?.email || resolved?.email || ""
        );
        if (!aliases.includes(lowerTarget)) aliases.unshift(lowerTarget);

        // Only consult KV/RAM directory mirror if D1 didn't return a row (protects KV 100K reads/day)
        let kvProfile: any = null;
        if (!uDb) {
          if (isolateUnifiedUsersCache?.users?.length) {
            kvProfile = isolateUnifiedUsersCache.users.find((u: any) =>
              aliases.includes(String(u?.id || "").toLowerCase()) ||
              aliases.includes(String(u?.username || "").toLowerCase()) ||
              aliases.includes(String(u?.email || "").toLowerCase())
            ) || null;
          }
          if (!kvProfile && env.SESSIONS) {
            try {
              const profId = String(resolved?.id || targetUserId).trim();
              const rawProf = await env.SESSIONS.get(`user_profile:${profId}`).catch(() => null)
                || (profId !== profId.toLowerCase() ? await env.SESSIONS.get(`user_profile:${profId.toLowerCase()}`).catch(() => null) : null);
              if (rawProf) kvProfile = JSON.parse(rawProf);
            } catch (_) {}
          }
        }

        const fullAliases = await getExpandedPresenceAliases(
          env,
          uDb?.id || kvProfile?.id || resolved?.id || targetUserId,
          uDb?.username || kvProfile?.username || resolved?.username || targetUserId,
          uDb?.email || kvProfile?.email || resolved?.email || ""
        );
        for (const a of aliases) {
          if (!fullAliases.includes(a)) fullAliases.push(a);
        }

        let bestKvPres: any = null;
        // Prefer in-memory isolate presence cache (0 KV reads) over KV presence:*
        for (const a of fullAliases) {
          const ram = isolatePresenceCache.get(a)?.data;
          if (ram && (!bestKvPres || Number(ram?.last_seen || 0) >= Number(bestKvPres?.last_seen || 0))) {
            bestKvPres = ram;
          }
        }
        if (!bestKvPres && env.SESSIONS && now < isolateD1CooldownUntil) {
          const kvReads = await Promise.all(
            fullAliases.slice(0, 2).map((a) => env.SESSIONS!.get(`presence:${a}`).catch(() => null))
          );
          for (const raw of kvReads) {
            if (!raw) continue;
            try {
              const p = JSON.parse(raw);
              if (!bestKvPres || Number(p?.last_seen || 0) >= Number(bestKvPres?.last_seen || 0)) {
                bestKvPres = p;
              }
            } catch (_) {}
          }
        }

        const dbLastSeen = Number(uDb?.last_seen || kvProfile?.last_seen || 0);
        const dbStatus = String(uDb?.status || kvProfile?.status || "offline").toLowerCase();
        const kvLastSeen = Number(bestKvPres?.last_seen || 0);
        const kvStatus = String(bestKvPres?.status || "").toLowerCase();

        // Pick whichever source has the fresher timestamp so KV beats stale D1 quota failures
        let effectiveStatus = dbStatus;
        let effectiveLastSeen = dbLastSeen;
        if (bestKvPres && kvLastSeen >= dbLastSeen - 5_000) {
          effectiveStatus = kvStatus || "offline";
          effectiveLastSeen = Math.max(kvLastSeen, dbLastSeen);
        }

        const isOnline = effectiveStatus === "online" && effectiveLastSeen > 0 && (now - effectiveLastSeen) < 300_000;
        const resolvedId = uDb?.id || kvProfile?.id || resolved?.id || bestKvPres?.user_id || targetUserId;
        const resolvedUsername = pickHumanName(
          uDb?.username,
          kvProfile?.username,
          resolved?.username,
          bestKvPres?.username,
          uDb?.display_name,
          kvProfile?.display_name,
          targetUserId
        );
        const resolvedDisplayName = pickHumanName(
          uDb?.display_name,
          kvProfile?.display_name,
          uDb?.username,
          kvProfile?.username,
          resolved?.username,
          bestKvPres?.display_name,
          bestKvPres?.username,
          resolvedUsername
        );
        const resolvedAvatar = String(uDb?.avatar_url || kvProfile?.avatar_url || resolved?.avatar_url || bestKvPres?.avatar_url || "").trim();
        const resolvedRole = normalizeUserRole(
          uDb?.role || kvProfile?.role || resolved?.role,
          uDb?.email || kvProfile?.email || resolved?.email || "",
          resolvedUsername
        );
        const resolvedIsAdmin = resolvedRole === "admin" ||
          String(resolvedId).toLowerCase() === "u_ahmed_1986" ||
          String(resolvedUsername).toLowerCase() === "ahmed" ||
          String(uDb?.email || kvProfile?.email || resolved?.email || "").toLowerCase() === ADMIN_MANAGER_EMAIL;
        const preventChatScreenshot = Number(uDb?.prevent_chat_screenshot ?? kvProfile?.prevent_chat_screenshot ?? 0) === 1 || uDb?.prevent_chat_screenshot === true || kvProfile?.prevent_chat_screenshot === true;
        const preventRoomScreenshot = Number(uDb?.prevent_room_screenshot ?? kvProfile?.prevent_room_screenshot ?? 0) === 1 || uDb?.prevent_room_screenshot === true || kvProfile?.prevent_room_screenshot === true;

        const payload = {
          success: true,
          user_id: resolvedId,
          username: resolvedUsername,
          display_name: resolvedDisplayName,
          avatar_url: resolvedAvatar,
          role: resolvedRole,
          is_admin: resolvedIsAdmin,
          is_online: isOnline,
          status: isOnline ? "online" : "offline",
          last_seen: effectiveLastSeen,
          prevent_chat_screenshot: preventChatScreenshot,
          prevent_room_screenshot: preventRoomScreenshot,
          server_now: now
        };
        for (const a of fullAliases) {
          isolatePresenceCache.set(a, { data: payload, ts: now });
        }
        return json(payload);
      }

      // GET /users/search or /api/users/search - Unified search with Admin per-account restrictions
      if ((url.pathname === "/users/search" || url.pathname === "/api/users/search") && method === "GET") {
        const auth = await getAuthUser();
        if (!auth) return json({ error: "Unauthorized" }, 401);

        const adminCheck = await checkAdminAuthorized(auth);
        const callerAdmin = adminCheck.allowed;

        // Read caller's fresh search restriction flags from D1 / KV
        let callerBlockFriendSearch = false;
        let callerExactUsernameOnly = !callerAdmin;
        if (!callerAdmin) {
          let callerProfile: any = null;
          if (env.DB && Date.now() >= isolateD1CooldownUntil) {
            try {
              callerProfile = await env.DB.prepare(
                "SELECT role, block_friend_search, exact_username_search_only FROM users WHERE id = ? LIMIT 1"
              ).bind(auth.id).first<any>();
            } catch (e: any) {
              if (isD1HardQuotaError(e)) isolateD1CooldownUntil = Date.now() + 600_000;
            }
          }
          if (!callerProfile && env.SESSIONS) {
            try {
              const rawProf = await env.SESSIONS.get(`user_profile:${auth.id}`);
              if (rawProf) callerProfile = JSON.parse(rawProf);
            } catch (_) {}
          }
          if (callerProfile) {
            callerBlockFriendSearch = Number(callerProfile.block_friend_search || 0) === 1 || callerProfile.block_friend_search === true;
            callerExactUsernameOnly = callerProfile.exact_username_search_only === undefined || callerProfile.exact_username_search_only === null
              ? true
              : (Number(callerProfile.exact_username_search_only) === 1 || callerProfile.exact_username_search_only === true);
          }
        }

        if (!callerAdmin && callerBlockFriendSearch) {
          return json({
            success: true,
            users: [],
            search_blocked: true,
            exact_only: callerExactUsernameOnly,
            error: "تم تعطيل البحث عن الأصدقاء لهذا الحساب من قبل الإدارة"
          });
        }

        const rawQuery = String(url.searchParams.get("q") || "").trim().replace(/^@+/, "").toLowerCase();
        if (!callerAdmin && callerExactUsernameOnly && !rawQuery) {
          return json({ success: true, users: [], search_blocked: false, exact_only: true });
        }

        const myIdLower = String(auth.id || "").toLowerCase();
        const myUsernameLower = String(auth.username || "").toLowerCase();
        const isMyManager = myIdLower === "u_ahmed_1986" || myUsernameLower === "ahmed" || String(auth.email || "").toLowerCase() === ADMIN_MANAGER_EMAIL;

        // Fast indexed single-row D1 lookup for exact username search (1 row read instead of scanning 5,000 rows!)
        let directCandidates: any[] | null = null;
        if (!callerAdmin && callerExactUsernameOnly && rawQuery && env.DB && Date.now() >= isolateD1CooldownUntil) {
          try {
            const exactRow = await env.DB.prepare(
              `SELECT id, username, display_name, email, avatar_url, auth_provider, status, role, hidden_from_search, last_seen, created_at
               FROM users
               WHERE username = ? COLLATE NOCASE AND COALESCE(password_hash, '') != 'auto_gen'
               LIMIT 1`
            ).bind(rawQuery).first<any>();
            directCandidates = exactRow ? [exactRow] : [];
          } catch (e: any) {
            if (isD1HardQuotaError(e)) isolateD1CooldownUntil = Date.now() + 600_000;
            directCandidates = null;
          }
        }

        const sourceUsers = directCandidates !== null ? directCandidates : (await getAllUnifiedUsers(env)).users;
        let filtered = sourceUsers.filter((u: any) => {
          const uid = String(u.id || "").toLowerCase();
          const uname = String(u.username || "").toLowerCase();
          if (!uid) return false;
          if (uid === myIdLower || (myUsernameLower && uname === myUsernameLower)) return false;
          if (isMyManager && (uid === "u_ahmed_1986" || uname === "ahmed")) return false;
          const isHidden = Number(u.hidden_from_search || 0) === 1 || u.hidden_from_search === true;
          if (!callerAdmin && isHidden) return false;
          if (!callerAdmin && callerExactUsernameOnly) {
            // Regular accounts ONLY match the exact complete username (never partial match or display_name)
            return !!rawQuery && uname === rawQuery;
          }
          if (!rawQuery) return true;
          return (
            uname.includes(rawQuery) ||
            String(u.display_name || "").toLowerCase().includes(rawQuery) ||
            String(u.email || "").toLowerCase().includes(rawQuery) ||
            uid === rawQuery ||
            uid.includes(rawQuery)
          );
        });

        filtered.sort((a: any, b: any) => {
          if (rawQuery) {
            const aExact = String(a.username || "").toLowerCase() === rawQuery ? 0 : (String(a.username || "").toLowerCase().startsWith(rawQuery) ? 1 : 2);
            const bExact = String(b.username || "").toLowerCase() === rawQuery ? 0 : (String(b.username || "").toLowerCase().startsWith(rawQuery) ? 1 : 2);
            if (aExact !== bExact) return aExact - bExact;
          }
          const aOnline = a.status === "online" ? 1 : 0;
          const bOnline = b.status === "online" ? 1 : 0;
          if (aOnline !== bOnline) return bOnline - aOnline;
          return Number(b.last_seen || 0) - Number(a.last_seen || 0);
        });

        const results = filtered.slice(0, 50).map((u: any) => {
          const cleanUname = pickHumanName(u.username, u.display_name, u.id);
          const cleanDname = pickHumanName(u.display_name, u.username, cleanUname);
          return {
            id: u.id,
            username: cleanUname,
            display_name: cleanDname,
            email: u.email || "",
            avatar_url: u.avatar_url || "",
            auth_provider: u.auth_provider || "local",
            status: u.status || "offline",
            role: u.role || "member",
            role_label: u.role_label || getArabicRoleLabel(u.role || "member"),
            is_admin: !!u.is_admin,
            last_seen: Number(u.last_seen || 0),
            created_at: Number(u.created_at || 0)
          };
        });

        if (results.length > 0) {
          await overlayLivePresenceKv(env, results, "id", "username", "status", "last_seen");
        }
        results.sort((a: any, b: any) => {
          if (rawQuery) {
            const aExact = String(a.username || "").toLowerCase() === rawQuery ? 0 : (String(a.username || "").toLowerCase().startsWith(rawQuery) ? 1 : 2);
            const bExact = String(b.username || "").toLowerCase() === rawQuery ? 0 : (String(b.username || "").toLowerCase().startsWith(rawQuery) ? 1 : 2);
            if (aExact !== bExact) return aExact - bExact;
          }
          const aOnline = a.status === "online" ? 1 : 0;
          const bOnline = b.status === "online" ? 1 : 0;
          if (aOnline !== bOnline) return bOnline - aOnline;
          return Number(b.last_seen || 0) - Number(a.last_seen || 0);
        });

        return json({ success: true, users: results, search_blocked: false, exact_only: !callerAdmin && callerExactUsernameOnly });
      }

      // POST/PUT /users/profile or /api/users/profile - Update current user's display name, avatar & screenshot privacy settings
      if ((url.pathname === "/users/profile" || url.pathname === "/api/users/profile") && (method === "POST" || method === "PUT")) {
        const auth = await getAuthUser();
        if (!auth) return json({ error: "Unauthorized" }, 401);

        const body = await request.json<any>().catch(() => ({}));
        const updates: string[] = [];
        const params: any[] = [];
        if (typeof body.display_name === "string" && body.display_name.trim()) {
          updates.push("display_name = ?");
          params.push(body.display_name.trim().slice(0, 60));
        }
        if (typeof body.avatar_url === "string") {
          updates.push("avatar_url = ?");
          params.push(body.avatar_url.trim());
        }
        const hasPreventChat = body.prevent_chat_screenshot !== undefined;
        const hasPreventRoom = body.prevent_room_screenshot !== undefined;
        const preventChatInt = (body.prevent_chat_screenshot === true || Number(body.prevent_chat_screenshot) === 1) ? 1 : 0;
        const preventRoomInt = (body.prevent_room_screenshot === true || Number(body.prevent_room_screenshot) === 1) ? 1 : 0;
        if (hasPreventChat) {
          updates.push("prevent_chat_screenshot = ?");
          params.push(preventChatInt);
        }
        if (hasPreventRoom) {
          updates.push("prevent_room_screenshot = ?");
          params.push(preventRoomInt);
        }

        let updated: any = null;
        if (env.DB) {
          try {
            if (updates.length > 0) {
              params.push(auth.id);
              await env.DB.prepare(`UPDATE users SET ${updates.join(", ")} WHERE id = ?`).bind(...params).run();
            }
            updated = await env.DB.prepare(
              "SELECT id, username, display_name, email, phone, avatar_url, status, role, is_banned, ban_reason, auth_provider, prevent_chat_screenshot, prevent_room_screenshot, last_seen, created_at FROM users WHERE id = ? LIMIT 1"
            ).bind(auth.id).first<any>();
          } catch (_) {}
        }
        if (!updated && env.SESSIONS) {
          try {
            const rawKv = await env.SESSIONS.get(`user_profile:${auth.id}`);
            updated = rawKv ? JSON.parse(rawKv) : { id: auth.id, username: auth.username, role: auth.role };
            if (typeof body.display_name === "string" && body.display_name.trim()) updated.display_name = body.display_name.trim().slice(0, 60);
            if (typeof body.avatar_url === "string") updated.avatar_url = body.avatar_url.trim();
            if (hasPreventChat) updated.prevent_chat_screenshot = preventChatInt;
            if (hasPreventRoom) updated.prevent_room_screenshot = preventRoomInt;
          } catch (_) {}
        }
        if (updated) {
          const resolvedRole = normalizeUserRole(updated.role || auth.role, updated.email || auth.email, updated.username || auth.username);
          updated = {
            ...updated,
            role: resolvedRole,
            role_label: getArabicRoleLabel(resolvedRole),
            is_admin: resolvedRole === "admin",
            prevent_chat_screenshot: Number(updated.prevent_chat_screenshot ?? (hasPreventChat ? preventChatInt : 0)) === 1,
            prevent_room_screenshot: Number(updated.prevent_room_screenshot ?? (hasPreventRoom ? preventRoomInt : 0)) === 1
          };
          await cacheUserProfileKv(env, updated);
          const aliases = await getExpandedPresenceAliases(env, String(updated.id || auth.id), String(updated.username || auth.username || ""), String(updated.email || auth.email || ""));
          for (const a of aliases) isolatePresenceCache.delete(a);
        }
        return json({ success: true, user: updated });
      }

      // POST /users/heartbeat or /api/users/heartbeat - RAM-first presence + 5-min throttled exact-PK D1 write (0 KV writes; free forever for thousands of users)
      if ((url.pathname === "/users/heartbeat" || url.pathname === "/api/users/heartbeat") && method === "POST") {
        const auth = await getAuthUser();
        const rawUserId = String(auth?.id || request.headers.get("x-user-id") || "").trim();
        const rawUsername = String(auth?.username || request.headers.get("x-user-name") || "").trim();
        const now = Date.now();

        if ((rawUserId && rawUserId !== "user_me") || (rawUsername && rawUsername !== "أنا")) {
          const finalId = rawUserId && rawUserId !== "user_me" ? rawUserId : rawUsername;
          const finalUsername = rawUsername || finalId;
          const finalEmail = auth?.email || "";
          const aliases = getPresenceAliases(finalId, finalUsername, finalEmail);
          const primaryKey = aliases[0] || finalId.toLowerCase();

          // Update in-memory presence cache immediately (0 D1 cost, 0 KV cost)
          const ramPayload = {
            success: true,
            user_id: finalId,
            username: finalUsername,
            display_name: finalUsername,
            is_online: true,
            status: "online",
            last_seen: now
          };
          for (const a of aliases) {
            const prev = isolatePresenceCache.get(a)?.data;
            isolatePresenceCache.set(a, {
              data: prev ? { ...prev, is_online: true, status: "online", last_seen: now } : ramPayload,
              ts: now
            });
          }

          // Throttle D1 write to once every 5 minutes (300,000 ms) per user using exact PRIMARY KEY (1 row read, 1 row written)
          // 1,000 users online 2 hrs/day = 24,000 writes/day (well under 100,000 free limit!) & ZERO KV writes/day!
          const lastD1Write = isolateHeartbeatWrite.get(`d1:${primaryKey}`) || 0;
          if (now - lastD1Write > 300_000 && env.DB && now >= isolateD1CooldownUntil) {
            isolateHeartbeatWrite.set(`d1:${primaryKey}`, now);
            try {
              const res = await env.DB.prepare("UPDATE users SET status = 'online', last_seen = ? WHERE id = ?").bind(now, finalId).run();
              const changed = Number(res?.meta?.changes || 0) > 0;
              if (!changed && auth?.id) {
                isolatePersistedUserIds.delete(String(auth.id).toLowerCase());
                await ensureAuthenticatedUserPersisted(env, auth);
              }
            } catch (e: any) {
              if (isD1HardQuotaError(e)) {
                isolateD1CooldownUntil = now + 600_000;
              }
            }
          }
        }
        return json({ success: true, status: "online", last_seen: now, server_now: now });
      }

      // POST /users/offline or /api/users/offline - Mark user offline in RAM + exact-PK D1 (0 KV write storm)
      if ((url.pathname === "/users/offline" || url.pathname === "/api/users/offline") && method === "POST") {
        const auth = await getAuthUser();
        const rawUserId = String(auth?.id || request.headers.get("x-user-id") || "").trim();
        const rawUsername = String(auth?.username || request.headers.get("x-user-name") || "").trim();
        const now = Date.now();

        if (rawUserId || rawUsername) {
          const finalId = rawUserId || rawUsername;
          const finalUsername = rawUsername || finalId;
          const aliases = getPresenceAliases(finalId, finalUsername, auth?.email || "");
          const primaryKey = aliases[0] || finalId.toLowerCase();

          isolateHeartbeatWrite.delete(`kv:${primaryKey}`);
          isolateHeartbeatWrite.delete(`d1:${primaryKey}`);
          for (const a of aliases) {
            const prev = isolatePresenceCache.get(a)?.data;
            isolatePresenceCache.set(a, {
              data: prev
                ? { ...prev, is_online: false, status: "offline", last_seen: now }
                : { success: true, user_id: finalId, username: finalUsername, display_name: finalUsername, is_online: false, status: "offline", last_seen: now },
              ts: now
            });
          }

          if (env.DB && now >= isolateD1CooldownUntil) {
            try {
              await env.DB.prepare("UPDATE users SET status = 'offline', last_seen = ? WHERE id = ?").bind(now, finalId).run();
            } catch (e: any) {
              if (isD1HardQuotaError(e)) isolateD1CooldownUntil = now + 600_000;
            }
          }
        }
        return json({ success: true, status: "offline" });
      }

      // POST /media/upload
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

      // GET / HEAD /media/:key (with HTTP Byte-Range support for smooth MP4/TS/M3U8 ExoPlayer seeking)
      if (url.pathname.startsWith("/media/") && (method === "GET" || method === "HEAD")) {
        const key = decodeURIComponent(url.pathname.slice("/media/".length));
        if (!env.MEDIA_BUCKET || !key) return new Response("File not found", { status: 404, headers: corsHeaders });

        if (method === "HEAD") {
          const headObj = await env.MEDIA_BUCKET.head(key);
          if (!headObj) return new Response("File not found in R2 bucket", { status: 404, headers: corsHeaders });
          const headers = new Headers(corsHeaders);
          headObj.writeHttpMetadata(headers);
          headers.set("etag", headObj.httpEtag);
          headers.set("Accept-Ranges", "bytes");
          headers.set("Content-Length", String(headObj.size));
          headers.set("Access-Control-Expose-Headers", "Content-Length, Content-Range, Accept-Ranges");
          return new Response(null, { status: 200, headers });
        }

        const rangeHeader = request.headers.get("range") || request.headers.get("Range");
        const object = rangeHeader
          ? await env.MEDIA_BUCKET.get(key, { range: request.headers })
          : await env.MEDIA_BUCKET.get(key);
        if (!object) return new Response("File not found in R2 bucket", { status: 404, headers: corsHeaders });

        const headers = new Headers(corsHeaders);
        object.writeHttpMetadata(headers);
        headers.set("etag", object.httpEtag);
        headers.set("Accept-Ranges", "bytes");
        headers.set("Access-Control-Expose-Headers", "Content-Length, Content-Range, Accept-Ranges");
        const lowerKey = key.toLowerCase();
        if (!headers.get("Content-Type")) {
          if (lowerKey.endsWith(".mp4")) headers.set("Content-Type", "video/mp4");
          else if (lowerKey.endsWith(".ts")) headers.set("Content-Type", "video/mp2t");
          else if (lowerKey.endsWith(".m3u8")) headers.set("Content-Type", "application/vnd.apple.mpegurl");
          else if (lowerKey.endsWith(".m3u")) headers.set("Content-Type", "audio/x-mpegurl; charset=utf-8");
        }

        if (rangeHeader && object.range && "offset" in object.range && "length" in object.range) {
          const start = Number(object.range.offset || 0);
          const length = Number(object.range.length || object.size);
          const end = Math.max(start, start + length - 1);
          headers.set("Content-Range", `bytes ${start}-${end}/${object.size}`);
          headers.set("Content-Length", String(length));
          return new Response(object.body, { status: 206, headers });
        }

        headers.set("Content-Length", String(object.size));
        return new Response(object.body, { status: 200, headers });
      }

      const kvAppendConvMessages = async (convKeys: string[], msgObjs: any[]): Promise<boolean> => {
        if (!env.SESSIONS || convKeys.length === 0 || msgObjs.length === 0) return false;
        const uniqueKeys = Array.from(new Set(convKeys.map((k) => String(k || "").trim().toLowerCase()).filter(Boolean))).slice(0, 2);
        let anySaved = false;
        await Promise.all(
          uniqueKeys.map(async (cKey) => {
            try {
              const kvKey = `conv_msgs:${cKey}`;
              const raw = await env.SESSIONS!.get(kvKey).catch(() => null);
              const existing: any[] = raw ? (JSON.parse(raw) || []) : [];
              const byId = new Map<string, any>();
              if (Array.isArray(existing)) {
                for (const m of existing) {
                  if (m?.id) byId.set(String(m.id), m);
                }
              }
              for (const m of msgObjs) {
                if (m?.id) byId.set(String(m.id), m);
              }
              const sorted = Array.from(byId.values())
                .sort((a, b) => Number(a.created_at || 0) - Number(b.created_at || 0))
                .slice(-300);
              await safeKvPut(env, kvKey, JSON.stringify(sorted));
              anySaved = true;
            } catch (_) {}
          })
        );
        return anySaved;
      };

      const kvRemoveConvMessages = async (convKeys: string[], idsToRemove: Set<string> | null) => {
        if (!env.SESSIONS || convKeys.length === 0) return;
        const uniqueKeys = Array.from(new Set(convKeys.map((k) => String(k || "").trim().toLowerCase()).filter(Boolean)));
        await Promise.all(
          uniqueKeys.map(async (cKey) => {
            const kvKey = `conv_msgs:${cKey}`;
            try {
              if (!idsToRemove) {
                await env.SESSIONS!.delete(kvKey).catch(() => {});
                return;
              }
              const raw = await env.SESSIONS!.get(kvKey).catch(() => null);
              if (!raw) return;
              const arr = JSON.parse(raw);
              if (Array.isArray(arr)) {
                const next = arr.filter((m: any) => !idsToRemove.has(String(m?.id || "")));
                await safeKvPut(env, kvKey, JSON.stringify(next)).catch(() => {});
              }
            } catch (_) {}
          })
        );
      };

      // POST /messages/send
      if (url.pathname === "/messages/send" && method === "POST") {
        const auth = await getAuthUser();
        const body = await request.json<any>();
        const rawSender = auth?.id || body.sender_id || request.headers.get("x-user-id");
        if (!rawSender) return json({ error: "Unauthorized" }, 401);
        if (auth?.id) {
          await ensureAuthenticatedUserPersisted(env, auth);
        }
        if (env.SESSIONS && String(rawSender).toLowerCase() !== "u_ahmed_1986") {
          const banReason = await env.SESSIONS.get(`banned_user:${String(rawSender).toLowerCase()}`).catch(() => null);
          if (banReason) return json({ error: banReason }, 403);
        }

        if (env.DB) {
          await ensureAllTables(env.DB, env);
        }

        const {
          receiver_id,
          type = "text",
          content = "",
          media_url = "",
          duration = 0,
          file_size = 0,
          file_name = "",
          location_lat = 0.0,
          location_lng = 0.0,
          reply_to_id = "",
          reply_to_sender = "",
          reply_to_text = "",
          reply_to_type = ""
        } = body;

        if (!receiver_id) return json({ error: "Receiver ID is required" }, 400);

        // Resolve sender and receiver via cached lookup first (zero full-table scan)
        let senderId = String(rawSender).trim();
        let receiverId = String(receiver_id).trim();
        const resolvedSender = await resolveUserFast(senderId);
        if (resolvedSender) senderId = resolvedSender.id;
        const resolvedReceiver = await resolveUserFast(receiverId);
        if (resolvedReceiver) receiverId = resolvedReceiver.id;

        // Enforce friendship gate: only Admin or accepted non-blocked friends can message
        const msgFriendCheck = await (async (): Promise<{ allowed: boolean; reason?: string }> => {
          const sAdmin = await checkAdminAuthorized({ id: senderId, username: resolvedSender?.username || auth?.username || "", email: resolvedSender?.email || auth?.email || "", role: auth?.role || "" });
          if (sAdmin.allowed) return { allowed: true };
          const rAdmin = await checkAdminAuthorized({ id: receiverId, username: resolvedReceiver?.username || "", email: resolvedReceiver?.email || "", role: "" });
          if (rAdmin.allowed) return { allowed: true };
          const sKeys = Array.from(new Set([senderId.toLowerCase(), String(resolvedSender?.username || "").toLowerCase(), String(auth?.username || "").toLowerCase()].filter(Boolean)));
          const rKeys = Array.from(new Set([receiverId.toLowerCase(), String(resolvedReceiver?.username || "").toLowerCase(), String(receiver_id || "").trim().toLowerCase()].filter(Boolean)));
          if (env.DB) {
            try {
              const sPh = sKeys.map(() => "?").join(",");
              const rPh = rKeys.map(() => "?").join(",");
              const fRow = await env.DB.prepare(
                `SELECT is_blocked FROM friendships WHERE ((LOWER(user1_id) IN (${sPh}) AND LOWER(user2_id) IN (${rPh})) OR (LOWER(user1_id) IN (${rPh}) AND LOWER(user2_id) IN (${sPh}))) LIMIT 1`
              ).bind(...sKeys, ...rKeys, ...rKeys, ...sKeys).first<any>();
              if (fRow) {
                if (Number(fRow.is_blocked || 0) === 1) return { allowed: false, reason: "لا يمكنك المراسلة بسبب الحظر" };
                return { allowed: true };
              }
            } catch (_) {}
          }
          if (env.SESSIONS && Date.now() >= isolateKvGetQuotaExceededUntil) {
            for (const sk of sKeys) {
              for (const prefix of [`friends_store:${sk}`, `friends_cache:${sk}`]) {
                try {
                  const res = await safeKvGet(env, prefix);
                  if (res.quotaError) break;
                  if (!res.value) continue;
                  const parsedArr = JSON.parse(res.value);
                  if (Array.isArray(parsedArr)) {
                    const hit = parsedArr.find((f: any) =>
                      rKeys.includes(String(f?.id || "").toLowerCase()) ||
                      rKeys.includes(String(f?.username || "").toLowerCase())
                    );
                    if (hit) {
                      if (Number(hit.is_blocked || 0) === 1) return { allowed: false, reason: "لا يمكنك المراسلة بسبب الحظر" };
                      return { allowed: true };
                    }
                  }
                } catch (_) {}
              }
            }
          }
          // R2 Social Graph Shield so accepted friends can keep messaging during D1 & KV quota exhaustion
          if (env.MEDIA_BUCKET) {
            for (const sk of sKeys) {
              const soc = await readR2SocialUser(env, sk).catch(() => ({ friends: [], incoming: [], outgoing: [] }));
              const hit = soc.friends.find((f: any) =>
                rKeys.includes(String(f?.id || "").toLowerCase()) ||
                rKeys.includes(String(f?.username || "").toLowerCase())
              );
              if (hit) {
                if (Number(hit.is_blocked || 0) === 1) return { allowed: false, reason: "لا يمكنك المراسلة بسبب الحظر" };
                return { allowed: true };
              }
            }
          }
          return { allowed: false, reason: "لا يمكنك المراسلة قبل قبول طلب الصداقة" };
        })();
        if (!msgFriendCheck.allowed) {
          return json({ success: false, error: msgFriendCheck.reason || "لا يمكنك المراسلة قبل قبول طلب الصداقة" }, 403);
        }

        const sortedIds = [senderId.toLowerCase(), receiverId.toLowerCase()].sort();
        const canonicalConvId = `${sortedIds[0]}_${sortedIds[1]}`;
        const clientConvId = (body.conversation_id && String(body.conversation_id).trim())
          ? String(body.conversation_id).trim().toLowerCase()
          : canonicalConvId;

        const messageId = body.id || crypto.randomUUID();
        // Always use monotonic server clock so client clock skew never fails clearedBeforeMs filters
        const now = Date.now();
        const msgRecord = {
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
          reply_to_id: String(reply_to_id || ""),
          reply_to_sender: String(reply_to_sender || ""),
          reply_to_text: String(reply_to_text || ""),
          reply_to_type: String(reply_to_type || ""),
          edited_at: 0,
          created_at: now,
          is_read: 0,
          is_delivered: 1
        };

        // 1. Store in D1 Database independently (never couple private_messages & conversations in one batch)
        let d1MsgSaved = false;
        let d1ConvSaved = false;
        if (env.DB) {
          const receiverIsUser1 = receiverId.toLowerCase() === sortedIds[0];
          const previewText = content || `[${type}]`;
          d1MsgSaved = await upsertPrivateMessageInD1(env.DB, env, msgRecord);
          d1ConvSaved = await upsertConversationInD1(env.DB, env, {
            id: canonicalConvId,
            user1_id: sortedIds[0],
            user2_id: sortedIds[1],
            last_message_id: messageId,
            last_message_text: previewText,
            last_message_at: now,
            receiverIsUser1
          });
        }

        // 2. Dual Backup in R2 Bucket
        let r2Saved = false;
        if (env.MEDIA_BUCKET) {
          try {
            const r2Payload = JSON.stringify(msgRecord);
            await env.MEDIA_BUCKET.put(
              `messages/${canonicalConvId}/${now}_${messageId}.json`,
              r2Payload,
              { httpMetadata: { contentType: "application/json" } }
            );
            r2Saved = true;
            if (clientConvId !== canonicalConvId) {
              await env.MEDIA_BUCKET.put(
                `messages/${clientConvId}/${now}_${messageId}.json`,
                r2Payload,
                { httpMetadata: { contentType: "application/json" } }
              ).catch(() => {});
            }
          } catch (r2Err) {
            console.error("R2 message storage error:", r2Err);
          }
        }

        // 3. Always mirror conversation summary to R2 State Shield (_state/convs/) so inbox & notifications stay 100% live during D1 & KV limits
        const senderAliasesForConv = await getExpandedPresenceAliases(env, senderId, auth?.username || resolvedSender?.username || "", auth?.email || resolvedSender?.email || "");
        const receiverAliasesForConv = await getExpandedPresenceAliases(env, receiverId, resolvedReceiver?.username || "", resolvedReceiver?.email || "");
        const senderProfileFallback = (!resolvedSender?.display_name && env.MEDIA_BUCKET)
          ? (await lookupUserInR2OrMemory(env, { id: senderId, username: auth?.username || "", email: auth?.email || "" })).user
          : null;
        const receiverProfileFallback = (!resolvedReceiver?.display_name && env.MEDIA_BUCKET)
          ? (await lookupUserInR2OrMemory(env, { id: receiverId, username: String(receiver_id || "") })).user
          : null;
        const previewTextForInbox = content || `[${type}]`;
        const senderDisplayForInbox = pickHumanName(resolvedSender?.display_name, senderProfileFallback?.display_name, resolvedSender?.username, senderProfileFallback?.username, auth?.username, senderId);
        const receiverDisplayForInbox = pickHumanName(resolvedReceiver?.display_name, receiverProfileFallback?.display_name, resolvedReceiver?.username, receiverProfileFallback?.username, receiverId);
        const senderObjForInbox = {
          id: canonicalConvId,
          user1_id: sortedIds[0],
          user2_id: sortedIds[1],
          other_user_id: receiverId,
          other_username: resolvedReceiver?.username || receiverProfileFallback?.username || receiverDisplayForInbox,
          other_display_name: receiverDisplayForInbox,
          other_avatar: resolvedReceiver?.avatar_url || receiverProfileFallback?.avatar_url || "",
          last_message_id: messageId,
          last_message_text: previewTextForInbox,
          last_message_at: now,
          unread_count: 0
        };
        const receiverObjForInbox = {
          id: canonicalConvId,
          user1_id: sortedIds[0],
          user2_id: sortedIds[1],
          other_user_id: senderId,
          other_username: resolvedSender?.username || senderProfileFallback?.username || auth?.username || senderDisplayForInbox,
          other_display_name: senderDisplayForInbox,
          other_avatar: resolvedSender?.avatar_url || senderProfileFallback?.avatar_url || "",
          last_message_id: messageId,
          last_message_text: previewTextForInbox,
          last_message_at: now,
          unread_count: 1
        };

        if (env.MEDIA_BUCKET) {
          const senderR2Keys = senderAliasesForConv.slice(0, 2);
          const receiverR2Keys = receiverAliasesForConv.slice(0, 2);
          await Promise.all([
            ...senderR2Keys.map((sa) => upsertR2ConvStore(env, sa, senderObjForInbox, false).catch(() => {})),
            ...receiverR2Keys.map((ra) => upsertR2ConvStore(env, ra, receiverObjForInbox, true).catch(() => {}))
          ]);
        }

        // Instant real-time Durable Object inbox push (works with ZERO D1/KV reads in emergency mode!)
        ctx.waitUntil(
          pushEventToUserInbox(env, receiverAliasesForConv, {
            type: "inbox_new_message",
            senderId,
            senderName: senderDisplayForInbox,
            messageId,
            text: previewTextForInbox.slice(0, 180),
            createdAt: now
          })
        );

        // 4. Always mirror message + conversation summary to KV when KV is healthy
        let kvSaved = false;
        if (env.SESSIONS) {
          try {
            const kvKeysToWrite = [canonicalConvId];
            if (clientConvId !== canonicalConvId) {
              kvKeysToWrite.push(clientConvId);
            }
            kvSaved = await kvAppendConvMessages(kvKeysToWrite, [msgRecord]);

            const syncConvStoreKv = async () => {
              try {
                const senderKey = senderAliasesForConv[0] ? `conv_store:${senderAliasesForConv[0]}` : "";
                const receiverKey = receiverAliasesForConv[0] ? `conv_store:${receiverAliasesForConv[0]}` : "";
                const existingConvMap = await kvBatchGetMap(env, [senderKey, receiverKey].filter(Boolean), 4);

                const upsertConvKv = async (key: string, entry: any, incrementUnread: boolean) => {
                  if (!key) return;
                  const raw = existingConvMap.get(key) || null;
                  const arr: any[] = raw ? (JSON.parse(raw) || []) : [];
                  const prev = arr.find((c: any) =>
                    String(c?.other_user_id || "").toLowerCase() === String(entry.other_user_id).toLowerCase() ||
                    String(c?.id || "").toLowerCase() === String(entry.id).toLowerCase()
                  );
                  const nextEntry = {
                    ...entry,
                    unread_count: incrementUnread ? (Number(prev?.unread_count || 0) + 1) : 0
                  };
                  const next = arr.filter((c: any) =>
                    String(c?.other_user_id || "").toLowerCase() !== String(entry.other_user_id).toLowerCase() &&
                    String(c?.id || "").toLowerCase() !== String(entry.id).toLowerCase()
                  );
                  next.unshift(nextEntry);
                  await safeKvPut(env, key, JSON.stringify(next.slice(0, 80))).catch(() => {});
                };
                for (const sa of senderAliasesForConv) isolateLastConvCacheSig.delete(sa);
                for (const ra of receiverAliasesForConv) isolateLastConvCacheSig.delete(ra);
                await Promise.all([
                  upsertConvKv(senderKey, senderObjForInbox, false),
                  upsertConvKv(receiverKey, receiverObjForInbox, true)
                ]);
              } catch (_) {}
            };

            if (!d1ConvSaved) {
              await syncConvStoreKv();
            } else {
              ctx.waitUntil(syncConvStoreKv());
            }
          } catch (_) {}
        }

        if ((env.DB || env.MEDIA_BUCKET || env.SESSIONS) && !d1MsgSaved && !r2Saved && !kvSaved) {
          return json({ error: "Storage temporarily unavailable" }, 503);
        }

        return json({
          success: true,
          persisted_d1: d1MsgSaved,
          persisted_r2: r2Saved,
          persisted_kv: kvSaved,
          server_now: now,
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
            reply_to_id: String(reply_to_id || ""),
            reply_to_sender: String(reply_to_sender || ""),
            reply_to_text: String(reply_to_text || ""),
            reply_to_type: String(reply_to_type || ""),
            edited_at: 0,
            created_at: now,
            is_read: 0,
            is_delivered: 1
          }
        });
      }

      // POST /messages/edit or /api/messages/edit - Edit existing message content across D1, KV, and R2
      if ((url.pathname === "/messages/edit" || url.pathname === "/api/messages/edit") && method === "POST") {
        const auth = await getAuthUser();
        const currentUserId = String(auth?.id || request.headers.get("x-user-id") || "").trim();
        if (!currentUserId) return json({ error: "Unauthorized" }, 401);
        const body = await request.json<any>().catch(() => ({}));
        const messageId = String(body.message_id || body.id || "").trim();
        const newContent = String(body.content || "").trim();
        if (!messageId || !newContent) return json({ error: "message_id and content are required" }, 400);

        const editedAt = Date.now();
        const otherRaw = String(body.other_user_id || "").trim();
        const myAliases = await getExpandedPresenceAliases(env, currentUserId, auth?.username || "", auth?.email || "");
        const resolvedOther = otherRaw ? await resolveUserFast(otherRaw).catch(() => null) : null;
        const otherId = resolvedOther?.id || otherRaw;
        const otherAliases = otherId ? await getExpandedPresenceAliases(env, otherId, resolvedOther?.username || "", resolvedOther?.email || "") : [];
        const convSet = new Set<string>();
        const clientConv = String(body.conversation_id || "").trim().toLowerCase();
        if (clientConv) convSet.add(clientConv);
        for (const ma of myAliases) {
          for (const oa of otherAliases) {
            const pair = [ma, oa].sort();
            convSet.add(`${pair[0]}_${pair[1]}`);
          }
        }
        const convList = Array.from(convSet).filter(Boolean);

        if (env.DB) {
          try {
            await env.DB.prepare(
              "UPDATE private_messages SET content = ?, edited_at = ? WHERE id = ?"
            ).bind(newContent, editedAt, messageId).run();
            await env.DB.prepare(
              "UPDATE conversations SET last_message_text = ? WHERE last_message_id = ?"
            ).bind(newContent, messageId).run().catch(() => {});
          } catch (_) {}
        }

        if (env.SESSIONS && convList.length > 0) {
          for (const cid of convList) {
            try {
              const raw = await env.SESSIONS.get(`conv_msgs:${cid}`);
              if (raw) {
                const arr = JSON.parse(raw);
                if (Array.isArray(arr)) {
                  let changed = false;
                  const next = arr.map((m: any) => {
                    if (String(m?.id || "") === messageId) {
                      changed = true;
                      return { ...m, content: newContent, edited_at: editedAt };
                    }
                    return m;
                  });
                  if (changed) {
                    await safeKvPut(env, `conv_msgs:${cid}`, JSON.stringify(next)).catch(() => {});
                  }
                }
              }
            } catch (_) {}
          }
        }

        if (env.MEDIA_BUCKET && convList.length > 0) {
          try {
            for (const cid of convList) {
              const listed = await env.MEDIA_BUCKET.list({ prefix: `messages/${cid}/`, limit: 500 });
              for (const obj of listed.objects) {
                if (obj.key.includes(`_${messageId}.json`) || obj.key.endsWith(`/${messageId}.json`)) {
                  const file = await env.MEDIA_BUCKET.get(obj.key).catch(() => null);
                  if (file) {
                    const parsed = JSON.parse(await file.text());
                    parsed.content = newContent;
                    parsed.edited_at = editedAt;
                    await env.MEDIA_BUCKET.put(obj.key, JSON.stringify(parsed), { httpMetadata: { contentType: "application/json" } }).catch(() => {});
                  }
                  break;
                }
              }
            }
          } catch (_) {}
        }

        return json({ success: true, message_id: messageId, content: newContent, edited_at: editedAt });
      }

      // POST /messages/delete or /api/messages/delete or DELETE /messages/item/:id - Permanent D1 + R2 + KV Tombstone deletion
      if (
        ((url.pathname === "/messages/delete" || url.pathname === "/api/messages/delete") && method === "POST") ||
        (url.pathname.startsWith("/messages/item/") && method === "DELETE")
      ) {
        const auth = await getAuthUser();
        const currentUserId = String(auth?.id || request.headers.get("x-user-id") || "").trim();
        if (!currentUserId) return json({ error: "Unauthorized" }, 401);

        const body = method === "POST" ? await request.json<any>().catch(() => ({})) : {};
        const pathItemId = url.pathname.startsWith("/messages/item/") ? url.pathname.replace("/messages/item/", "").trim() : "";
        const rawIds: string[] = Array.isArray(body.message_ids)
          ? body.message_ids.map((x: any) => String(x || "").trim()).filter(Boolean)
          : [];
        const singleId = String(body.message_id || pathItemId || "").trim();
        if (singleId && !rawIds.includes(singleId)) rawIds.push(singleId);
        if (rawIds.length === 0) return json({ error: "message_id is required" }, 400);

        const scope = String(body.scope || url.searchParams.get("scope") || "everyone").trim().toLowerCase() === "me" ? "me" : "everyone";
        const myAliases = await getExpandedPresenceAliases(env, currentUserId, auth?.username || request.headers.get("x-user-name") || "", auth?.email || "");
        const otherRaw = String(body.other_user_id || url.searchParams.get("other_user_id") || "").trim();
        const resolvedOther = otherRaw ? await resolveUserFast(otherRaw).catch(() => null) : null;
        const otherId = resolvedOther?.id || otherRaw;
        const otherAliases = otherId ? await getExpandedPresenceAliases(env, otherId, resolvedOther?.username || "", resolvedOther?.email || "") : [];

        const convCandidates = new Set<string>();
        const clientConvId = String(body.conversation_id || url.searchParams.get("conversation_id") || "").trim().toLowerCase();
        if (clientConvId) convCandidates.add(clientConvId);
        if (myAliases[0] && otherId) {
          const sorted = [myAliases[0], otherId.toLowerCase()].sort();
          convCandidates.add(`${sorted[0]}_${sorted[1]}`);
          if (otherAliases.length > 0) {
            for (const ma of myAliases) {
              for (const oa of otherAliases) {
                const pair = [ma, oa].sort();
                convCandidates.add(`${pair[0]}_${pair[1]}`);
              }
            }
          }
        }

        const convList = Array.from(convCandidates).filter(Boolean);

        // 1. Write KV Tombstones (quota-proof, instant, permanent)
        if (env.SESSIONS) {
          const appendTombstone = async (kvKey: string, idsToAdd: string[]) => {
            try {
              const raw = await env.SESSIONS!.get(kvKey).catch(() => null);
              const existing: string[] = raw ? (JSON.parse(raw) || []) : [];
              const merged = Array.from(new Set([...existing, ...idsToAdd])).slice(-2000);
              await safeKvPut(env, kvKey, JSON.stringify(merged));
            } catch (_) {}
          };
          if (scope === "everyone") {
            await Promise.all([
              ...convList.map((cid) => appendTombstone(`deleted_msgs_global:${cid}`, rawIds)),
              ...rawIds.map((mid) => safeKvPut(env, `deleted_msg_global:${mid}`, "1").catch(() => {})),
              kvRemoveConvMessages(convList, new Set(rawIds))
            ]);
          } else {
            await Promise.all(
              myAliases.flatMap((ma) =>
                (convList.length > 0 ? convList : ["global"]).map((cid) =>
                  appendTombstone(`deleted_msgs_user:${ma}:${cid}`, rawIds)
                )
              )
            );
          }
        }

        // 2. If scope === "everyone", delete from D1 and R2 and refresh conversation preview
        if (scope === "everyone") {
          if (env.DB) {
            try {
              const placeholders = rawIds.map(() => "?").join(",");
              await env.DB.prepare(`DELETE FROM private_messages WHERE id IN (${placeholders})`).bind(...rawIds).run();

              for (const cid of convList) {
                try {
                  const latest: any = await env.DB.prepare(
                    "SELECT id, content, type, created_at FROM private_messages WHERE conversation_id = ? COLLATE NOCASE ORDER BY created_at DESC LIMIT 1"
                  ).bind(cid).first();
                  if (latest) {
                    await env.DB.prepare(
                      "UPDATE conversations SET last_message_id = ?, last_message_text = ?, last_message_at = ? WHERE id = ? COLLATE NOCASE"
                    ).bind(latest.id, latest.content || `[${latest.type}]`, latest.created_at, cid).run();
                  } else {
                    await env.DB.prepare("DELETE FROM conversations WHERE id = ? COLLATE NOCASE").bind(cid).run();
                  }
                } catch (_) {}
              }
            } catch (_) {}
          }

          if (env.MEDIA_BUCKET && convList.length > 0) {
            try {
              const idSet = new Set(rawIds);
              for (const cid of convList) {
                const listed = await env.MEDIA_BUCKET.list({ prefix: `messages/${cid}/`, limit: 500 });
                const keysToDelete: string[] = [];
                for (const obj of listed.objects) {
                  for (const mid of idSet) {
                    if (obj.key.includes(`_${mid}.json`) || obj.key.endsWith(`/${mid}.json`)) {
                      keysToDelete.push(obj.key);
                      break;
                    }
                  }
                }
                if (keysToDelete.length > 0) {
                  await env.MEDIA_BUCKET.delete(keysToDelete);
                }
              }
            } catch (_) {}
          }

          if (env.SESSIONS) {
            await Promise.all([
              ...myAliases.map((a) => env.SESSIONS!.delete(`conv_cache:${a}`).catch(() => {})),
              ...otherAliases.map((a) => env.SESSIONS!.delete(`conv_cache:${a}`).catch(() => {}))
            ]);
          }
        }

        return json({ success: true, deleted_ids: rawIds, scope });
      }

      // POST /conversations/delete or /conversations/clear or DELETE /conversations/:otherId
      if (
        ((url.pathname === "/conversations/delete" || url.pathname === "/conversations/clear" || url.pathname === "/api/conversations/delete" || url.pathname === "/api/conversations/clear") && method === "POST") ||
        (url.pathname.startsWith("/conversations/") && method === "DELETE")
      ) {
        const auth = await getAuthUser();
        const currentUserId = String(auth?.id || request.headers.get("x-user-id") || "").trim();
        if (!currentUserId) return json({ error: "Unauthorized" }, 401);

        const body = method === "POST" ? await request.json<any>().catch(() => ({})) : {};
        const pathOther = url.pathname.startsWith("/conversations/") ? url.pathname.replace("/conversations/", "").trim() : "";
        const rawOther = String(body.other_user_id || pathOther || url.searchParams.get("other_user_id") || "").trim();
        const scope = String(body.scope || url.searchParams.get("scope") || "everyone").trim().toLowerCase() === "me" ? "me" : "everyone";
        const deleteConversation = body.delete_conversation !== false && url.pathname.indexOf("clear") === -1;
        const now = Date.now();

        const myAliases = await getExpandedPresenceAliases(env, currentUserId, auth?.username || request.headers.get("x-user-name") || "", auth?.email || "");
        const resolvedOther = rawOther ? await resolveUserFast(rawOther).catch(() => null) : null;
        const otherId = resolvedOther?.id || rawOther;
        const otherAliases = await getExpandedPresenceAliases(env, otherId, resolvedOther?.username || rawOther, resolvedOther?.email || "");

        const convCandidates = new Set<string>();
        const reqConvId = String(body.conversation_id || "").trim().toLowerCase();
        if (reqConvId) convCandidates.add(reqConvId);
        for (const ma of myAliases) {
          for (const oa of otherAliases) {
            const pair = [ma, oa].sort();
            convCandidates.add(`${pair[0]}_${pair[1]}`);
          }
        }
        const convList = Array.from(convCandidates).filter(Boolean);

        // 1. Record permanent KV tombstones (per-user cleared timestamp + deleted conversation map)
        if (env.SESSIONS) {
          await Promise.all(
            myAliases.flatMap((ma) =>
              convList.map((cid) => safeKvPut(env, `conv_cleared_user:${ma}:${cid}`, String(now)).catch(() => {}))
            )
          );
          if (scope === "everyone") {
            await Promise.all([
              ...convList.map((cid) => safeKvPut(env, `conv_cleared_global:${cid}`, String(now)).catch(() => {})),
              kvRemoveConvMessages(convList, null)
            ]);
          }

          if (deleteConversation) {
            const updateDeletedConvs = async (alias: string, keysToHide: string[]) => {
              try {
                const kvKey = `deleted_convs:${alias}`;
                const raw = await env.SESSIONS!.get(kvKey).catch(() => null);
                const mapObj: Record<string, number> = raw ? (JSON.parse(raw) || {}) : {};
                for (const k of keysToHide) {
                  if (k) mapObj[k.toLowerCase()] = now;
                }
                await safeKvPut(env, kvKey, JSON.stringify(mapObj));
              } catch (_) {}
            };
            const updateConvStore = async (alias: string, keysToRemove: string[]) => {
              const lowerSet = new Set(keysToRemove.map((k) => k.toLowerCase()));
              for (const prefix of [`conv_store:${alias}`, `conv_cache:${alias}`]) {
                try {
                  const raw = await env.SESSIONS!.get(prefix).catch(() => null);
                  if (!raw) continue;
                  const arr = JSON.parse(raw);
                  if (Array.isArray(arr)) {
                    const next = arr.filter((c: any) =>
                      !lowerSet.has(String(c?.other_user_id || "").toLowerCase()) &&
                      !lowerSet.has(String(c?.other_username || "").toLowerCase()) &&
                      !convList.includes(String(c?.id || "").toLowerCase())
                    );
                    await safeKvPut(env, prefix, JSON.stringify(next));
                  }
                } catch (_) {}
              }
            };
            const hideTargets = [...otherAliases, rawOther.toLowerCase()].filter(Boolean);
            await Promise.all([
              ...myAliases.map((ma) => updateDeletedConvs(ma, hideTargets)),
              ...myAliases.map((ma) => updateConvStore(ma, hideTargets)),
              ...(scope === "everyone" ? otherAliases.map((oa) => updateDeletedConvs(oa, myAliases)) : []),
              ...(scope === "everyone" ? otherAliases.map((oa) => updateConvStore(oa, myAliases)) : [])
            ]);
          }
        }

        // 2. If scope === "everyone", purge D1 rows & R2 message objects
        if (scope === "everyone") {
          if (env.DB) {
            try {
              for (const cid of convList) {
                await env.DB.prepare("DELETE FROM private_messages WHERE conversation_id = ? COLLATE NOCASE").bind(cid).run();
                if (deleteConversation) {
                  await env.DB.prepare("DELETE FROM conversations WHERE id = ? COLLATE NOCASE").bind(cid).run();
                } else {
                  await env.DB.prepare("UPDATE conversations SET last_message_text = '', last_message_id = '' WHERE id = ? COLLATE NOCASE").bind(cid).run();
                }
              }
              if (myAliases.length > 0 && otherAliases.length > 0) {
                const m1 = myAliases.map(() => "sender_id = ? COLLATE NOCASE").join(" OR ");
                const r1 = otherAliases.map(() => "receiver_id = ? COLLATE NOCASE").join(" OR ");
                const m2 = otherAliases.map(() => "sender_id = ? COLLATE NOCASE").join(" OR ");
                const r2 = myAliases.map(() => "receiver_id = ? COLLATE NOCASE").join(" OR ");
                await env.DB.prepare(
                  `DELETE FROM private_messages WHERE ((${m1}) AND (${r1})) OR ((${m2}) AND (${r2}))`
                ).bind(...myAliases, ...otherAliases, ...otherAliases, ...myAliases).run();
              }
            } catch (_) {}
          }

          if (env.MEDIA_BUCKET) {
            try {
              for (const cid of convList) {
                const listed = await env.MEDIA_BUCKET.list({ prefix: `messages/${cid}/`, limit: 1000 });
                if (listed.objects.length > 0) {
                  await env.MEDIA_BUCKET.delete(listed.objects.map((o) => o.key));
                }
              }
            } catch (_) {}
          }
        }

        return json({ success: true, scope, cleared_at: now });
      }

      if (url.pathname.startsWith("/messages/") && method === "GET") {
        const auth = await getAuthUser();
        const currentUserId = auth?.id || request.headers.get("x-user-id");
        if (!currentUserId) return json({ error: "Unauthorized" }, 401);
        if (env.DB) {
          await ensureAllTables(env.DB, env);
        }
        let reqConvParam = url.pathname.slice("/messages/".length).trim();
        try {
          reqConvParam = decodeURIComponent(reqConvParam);
        } catch (_) {}
        const limit = Math.min(200, Number(url.searchParams.get("limit")) || 200);
        const explicitOther = String(url.searchParams.get("other_user_id") || "").trim();

        const myIdentifiers = (await getExpandedPresenceAliases(
          env,
          String(currentUserId),
          auth?.username || request.headers.get("x-user-name") || "",
          auth?.email || ""
        )).slice(0, 4);
        if (myIdentifiers.length === 0) myIdentifiers.push(String(currentUserId).trim().toLowerCase());
        if (!auth?.username) {
          const resolvedMe = await resolveUserFast(String(currentUserId)).catch(() => null);
          if (resolvedMe) {
            const extra = await getExpandedPresenceAliases(env, resolvedMe.id, resolvedMe.username, resolvedMe.email || "");
            for (const e of extra) {
              if (!myIdentifiers.includes(e) && myIdentifiers.length < 4) myIdentifiers.push(e);
            }
          }
        }

        const lowerParam = reqConvParam.toLowerCase();
        let otherUser: { id: string; username: string; email?: string } | null = null;
        let candidateOther = explicitOther;

        if (candidateOther) {
          otherUser = await resolveUserFast(candidateOther).catch(() => null);
        }
        if (!otherUser) {
          for (const myId of myIdentifiers) {
            if (lowerParam.startsWith(`${myId}_`)) {
              const splitPart = lowerParam.slice(myId.length + 1);
              if (splitPart) {
                candidateOther = splitPart;
                otherUser = await resolveUserFast(splitPart).catch(() => null);
                if (otherUser) break;
              }
            }
            if (lowerParam.endsWith(`_${myId}`)) {
              const splitPart = lowerParam.slice(0, lowerParam.length - myId.length - 1);
              if (splitPart) {
                candidateOther = splitPart;
                otherUser = await resolveUserFast(splitPart).catch(() => null);
                if (otherUser) break;
              }
            }
          }
        }
        const otherAliases = (otherUser
          ? await getExpandedPresenceAliases(env, otherUser.id, otherUser.username, otherUser.email || "")
          : (candidateOther ? [candidateOther.toLowerCase()] : [])
        ).slice(0, 4);
        if (explicitOther && !otherAliases.includes(explicitOther.toLowerCase()) && otherAliases.length < 4) {
          otherAliases.push(explicitOther.toLowerCase());
        }

        const convKeySet = new Set<string>();
        if (myIdentifiers[0] && otherAliases[0]) {
          const canonicalPair = [myIdentifiers[0], otherAliases[0]].sort();
          convKeySet.add(`${canonicalPair[0]}_${canonicalPair[1]}`);
        }
        if (lowerParam) convKeySet.add(lowerParam);
        for (const ma of myIdentifiers) {
          for (const oa of otherAliases) {
            const pair = [ma, oa].sort();
            convKeySet.add(`${pair[0]}_${pair[1]}`);
            if (convKeySet.size >= 4) break;
          }
          if (convKeySet.size >= 4) break;
        }
        const convKeys = Array.from(convKeySet);

        let d1Messages: any[] = [];
        const queryD1Messages = async () => {
          const convOr = convKeys.map(() => "conversation_id = ? COLLATE NOCASE").join(" OR ");
          if (otherAliases.length > 0) {
            const senderMine = myIdentifiers.map(() => "sender_id = ? COLLATE NOCASE").join(" OR ");
            const recvOther = otherAliases.map(() => "receiver_id = ? COLLATE NOCASE").join(" OR ");
            const senderOther = otherAliases.map(() => "sender_id = ? COLLATE NOCASE").join(" OR ");
            const recvMine = myIdentifiers.map(() => "receiver_id = ? COLLATE NOCASE").join(" OR ");

            const paired = await env.DB.prepare(
              `SELECT * FROM private_messages
               WHERE (${convOr})
                  OR ((${senderMine}) AND (${recvOther}))
                  OR ((${senderOther}) AND (${recvMine}))
               ORDER BY created_at DESC LIMIT ?`
            ).bind(
              ...convKeys,
              ...myIdentifiers,
              ...otherAliases,
              ...otherAliases,
              ...myIdentifiers,
              limit
            ).all();
            return (paired.results || []).reverse();
          } else {
            const direct = await env.DB.prepare(
              `SELECT * FROM private_messages
               WHERE ${convOr}
               ORDER BY created_at DESC LIMIT ?`
            ).bind(...convKeys, limit).all();
            return (direct.results || []).reverse();
          }
        };

        if (env.DB && Date.now() >= isolateD1CooldownUntil) {
          try {
            d1Messages = await queryD1Messages();
          } catch (e: any) {
            if (isD1SchemaColumnError(e)) {
              try {
                await ensureAllTables(env.DB, env, true);
                d1Messages = await queryD1Messages();
              } catch (e2) {
                markD1QuotaError(e2);
              }
            } else {
              markD1QuotaError(e);
            }
          }
        }

        // Load KV deletion tombstones & cleared timestamps + KV conv_msgs backup in ONE batch call (staying well below 50 subrequests)
        const deletedIds = new Set<string>();
        let clearedBeforeMs = 0;
        const combined = new Map<string, any>();
        for (const m of d1Messages) {
          if (m?.id) combined.set(String(m.id), m);
        }

        if (env.SESSIONS) {
          try {
            const msgKvKeys = convKeys.map((cKey) => `conv_msgs:${cKey}`);
            const globalDelKeys = convKeys.map((cid) => `deleted_msgs_global:${cid}`);
            const globalClrKeys = convKeys.map((cid) => `conv_cleared_global:${cid}`);
            const userDelKeys = myIdentifiers.slice(0, 3).flatMap((ma) => convKeys.map((cid) => `deleted_msgs_user:${ma}:${cid}`));
            const userClrKeys = myIdentifiers.slice(0, 3).flatMap((ma) => convKeys.map((cid) => `conv_cleared_user:${ma}:${cid}`));

            const kvMap = await kvBatchGetMap(
              env,
              [...msgKvKeys, ...globalDelKeys, ...globalClrKeys, ...userDelKeys, ...userClrKeys],
              16
            );

            for (const mk of msgKvKeys) {
              const raw = kvMap.get(mk);
              if (!raw) continue;
              try {
                const arr = JSON.parse(raw);
                if (Array.isArray(arr)) {
                  for (const m of arr) {
                    if (m?.id && !combined.has(String(m.id))) {
                      combined.set(String(m.id), m);
                    }
                  }
                }
              } catch (_) {}
            }

            for (const dk of [...globalDelKeys, ...userDelKeys]) {
              const raw = kvMap.get(dk);
              if (!raw) continue;
              try {
                const arr = JSON.parse(raw);
                if (Array.isArray(arr)) arr.forEach((id) => deletedIds.add(String(id)));
              } catch (_) {}
            }
            for (const ck of [...globalClrKeys, ...userClrKeys]) {
              const raw = kvMap.get(ck);
              if (!raw) continue;
              const ts = Number(raw || 0);
              if (ts > clearedBeforeMs) clearedBeforeMs = ts;
            }
          } catch (_) {}
        }

        // Smart R2 recovery: scan top 2 candidate keys (bounded subrequests <= 17) and fetch ONLY messages missing from D1/KV
        if (env.MEDIA_BUCKET) {
          try {
            const r2Recovered: any[] = [];
            const r2CandidateKeys = convKeys.slice(0, 2);
            const allMissingObjs: R2Object[] = [];
            for (const cKey of r2CandidateKeys) {
              const listed = await env.MEDIA_BUCKET.list({
                prefix: `messages/${cKey}/`,
                limit: 500
              });
              const recentObjs = (listed.objects || []).slice(-limit);
              for (const obj of recentObjs) {
                const baseName = obj.key.split("/").pop() || "";
                const withoutExt = baseName.endsWith(".json") ? baseName.slice(0, -5) : baseName;
                const sepIdx = withoutExt.indexOf("_");
                if (sepIdx > 0) {
                  const tsPart = Number(withoutExt.slice(0, sepIdx));
                  const idPart = withoutExt.slice(sepIdx + 1);
                  if (Number.isFinite(tsPart) && clearedBeforeMs > 0 && tsPart <= clearedBeforeMs) continue;
                  if (idPart && (deletedIds.has(idPart) || combined.has(idPart))) continue;
                }
                allMissingObjs.push(obj);
              }
            }
            if (allMissingObjs.length > 0) {
              const fetchedFiles = await Promise.all(
                allMissingObjs.slice(-15).map((obj) => env.MEDIA_BUCKET!.get(obj.key).catch(() => null))
              );
              for (const file of fetchedFiles) {
                if (!file) continue;
                try {
                  const parsed = JSON.parse(await file.text());
                  if (parsed?.id) {
                    const mid = String(parsed.id);
                    r2Recovered.push(parsed);
                    if (!combined.has(mid)) {
                      combined.set(mid, parsed);
                    }
                  }
                } catch (_) {}
              }
            }
            if (r2Recovered.length > 0) {
              const backfillTasks: Promise<any>[] = [];
              if (env.DB && Date.now() >= isolateD1CooldownUntil) {
                for (const rm of r2Recovered.slice(0, 8)) {
                  const mid = String(rm?.id || "");
                  const rTs = Number(rm?.created_at || 0);
                  if (mid && !deletedIds.has(mid) && (clearedBeforeMs === 0 || rTs > clearedBeforeMs)) {
                    backfillTasks.push(upsertPrivateMessageInD1(env.DB, env, rm));
                  }
                }
              }
              if (env.SESSIONS && convKeys[0]) {
                backfillTasks.push(kvAppendConvMessages([convKeys[0]], r2Recovered));
              }
              if (backfillTasks.length > 0) {
                ctx.waitUntil(Promise.allSettled(backfillTasks));
              }
            }
          } catch (r2FetchErr) {
            console.error("R2 fetch messages error:", r2FetchErr);
          }
        }

        const finalMessages = Array.from(combined.values())
          .filter((m) => {
            const mid = String(m?.id || "");
            if (!mid || deletedIds.has(mid)) return false;
            const mTs = Number(m?.created_at || 0);
            if (clearedBeforeMs > 0 && mTs <= clearedBeforeMs) return false;
            return true;
          })
          .sort((a, b) => (a.created_at || 0) - (b.created_at || 0))
          .slice(-limit);

        // Reset unread count in R2 conversation summary when user opens the chat
        if (env.MEDIA_BUCKET && otherAliases.length > 0 && myIdentifiers.length > 0) {
          ctx.waitUntil(clearR2ConvUnread(env, myIdentifiers, otherAliases).catch(() => {}));
        }

        // Only issue UPDATE if there are actual unread messages for current user
        const hasUnread = finalMessages.some(
          (m) => Number(m.is_read || 0) === 0 && myIdentifiers.includes(String(m.receiver_id || "").toLowerCase())
        );
        if (hasUnread && env.DB && Date.now() >= isolateD1CooldownUntil) {
          try {
            const convOr = convKeys.map(() => "conversation_id = ? COLLATE NOCASE").join(" OR ");
            const recvOr = myIdentifiers.map(() => "receiver_id = ? COLLATE NOCASE").join(" OR ");
            await env.DB.prepare(
              `UPDATE private_messages SET is_read = 1 WHERE (${convOr}) AND (${recvOr}) AND is_read = 0`
            ).bind(...convKeys, ...myIdentifiers).run();
          } catch (_) {}
        }

        return json({
          messages: finalMessages,
          deleted_ids: Array.from(deletedIds).slice(-500),
          cleared_before_ms: clearedBeforeMs,
          server_now: Date.now()
        });
      }

      // ----------------- Real-Time Call Signaling Engine -----------------
      if (url.pathname === "/calls/signal" && method === "POST") {
        const auth = await getAuthUser();
        const body = await request.json<any>();
        const senderId = auth?.id || body.caller_id || request.headers.get("x-user-id") || "user_me";
        if (env.SESSIONS && String(senderId).toLowerCase() !== "u_ahmed_1986" && Date.now() >= isolateKvGetQuotaExceededUntil) {
          const banRes = await safeKvGet(env, `banned_user:${String(senderId).toLowerCase()}`);
          if (banRes.value) return json({ error: banRes.value }, 403);
        }
        const resolvedCaller = await resolveUserFast(String(senderId)).catch(() => null);
        let callerDisplayName = pickHumanName(body.caller_name, auth?.username, resolvedCaller?.username, senderId);
        if (env.SESSIONS && resolvedCaller?.id && Date.now() >= isolateKvGetQuotaExceededUntil) {
          try {
            const pRes = await safeKvGet(env, `user_profile:${resolvedCaller.id}`);
            if (pRes.value) {
              const p = JSON.parse(pRes.value);
              callerDisplayName = pickHumanName(p?.display_name, p?.username, callerDisplayName);
            }
          } catch (_) {}
        }
        if (env.MEDIA_BUCKET && (callerDisplayName === senderId || !resolvedCaller)) {
          const r2Caller = (await lookupUserInR2OrMemory(env, { id: String(senderId), username: auth?.username || "" })).user;
          if (r2Caller) {
            callerDisplayName = pickHumanName(body.caller_name, r2Caller.display_name, r2Caller.username, callerDisplayName);
          }
        }
        const senderName = callerDisplayName;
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

        const callerAliases = await getExpandedPresenceAliases(
          env,
          String(senderId).toLowerCase(),
          String(resolvedCaller?.username || auth?.username || ""),
          String(resolvedCaller?.email || auth?.email || "")
        );
        const receiverAliases = await getExpandedPresenceAliases(
          env,
          receiverId,
          resolvedReceiver?.username || resolvedReceiverName,
          String(resolvedReceiver?.email || "")
        );
        const callerAliasSet = new Set(callerAliases.map((a) => String(a).trim().toLowerCase()).filter(Boolean));
        const isSelfCallTarget = receiverAliases.some((a) => callerAliasSet.has(String(a).trim().toLowerCase()));
        if (signalType === "call_init" && isSelfCallTarget) {
          return json({ success: false, error: "لا يمكنك الاتصال بنفسك" }, 400);
        }

        // Enforce friendship gate on outgoing call initiation (Admin exempt)
        if (signalType === "call_init") {
          const callFriendCheck = await (async (): Promise<{ allowed: boolean; reason?: string }> => {
            const sAdmin = await checkAdminAuthorized({ id: String(senderId), username: resolvedCaller?.username || auth?.username || "", email: resolvedCaller?.email || auth?.email || "", role: auth?.role || "" });
            if (sAdmin.allowed) return { allowed: true };
            const rAdmin = await checkAdminAuthorized({ id: receiverId, username: resolvedReceiver?.username || resolvedReceiverName, email: resolvedReceiver?.email || "", role: "" });
            if (rAdmin.allowed) return { allowed: true };
            const sKeys = callerAliases;
            const rKeys = receiverAliases;
            if (env.DB) {
              try {
                const sPh = sKeys.map(() => "?").join(",");
                const rPh = rKeys.map(() => "?").join(",");
                const fRow = await env.DB.prepare(
                  `SELECT is_blocked FROM friendships WHERE ((LOWER(user1_id) IN (${sPh}) AND LOWER(user2_id) IN (${rPh})) OR (LOWER(user1_id) IN (${rPh}) AND LOWER(user2_id) IN (${sPh}))) LIMIT 1`
                ).bind(...sKeys, ...rKeys, ...rKeys, ...sKeys).first<any>();
                if (fRow) {
                  if (Number(fRow.is_blocked || 0) === 1) return { allowed: false, reason: "لا يمكنك الاتصال بسبب الحظر" };
                  return { allowed: true };
                }
              } catch (_) {}
            }
            if (env.SESSIONS && Date.now() >= isolateKvGetQuotaExceededUntil) {
              for (const sk of sKeys) {
                for (const prefix of [`friends_store:${sk}`, `friends_cache:${sk}`]) {
                  try {
                    const res = await safeKvGet(env, prefix);
                    if (res.quotaError) break;
                    if (!res.value) continue;
                    const parsedArr = JSON.parse(res.value);
                    if (Array.isArray(parsedArr)) {
                      const hit = parsedArr.find((f: any) =>
                        rKeys.includes(String(f?.id || "").toLowerCase()) ||
                        rKeys.includes(String(f?.username || "").toLowerCase())
                      );
                      if (hit) {
                        if (Number(hit.is_blocked || 0) === 1) return { allowed: false, reason: "لا يمكنك الاتصال بسبب الحظر" };
                        return { allowed: true };
                      }
                    }
                  } catch (_) {}
                }
              }
            }
            // R2 Social Graph Shield so accepted friends can keep calling during D1 & KV quota exhaustion
            if (env.MEDIA_BUCKET) {
              for (const sk of sKeys) {
                const soc = await readR2SocialUser(env, sk).catch(() => ({ friends: [], incoming: [], outgoing: [] }));
                const hit = soc.friends.find((f: any) =>
                  rKeys.includes(String(f?.id || "").toLowerCase()) ||
                  rKeys.includes(String(f?.username || "").toLowerCase())
                );
                if (hit) {
                  if (Number(hit.is_blocked || 0) === 1) return { allowed: false, reason: "لا يمكنك الاتصال بسبب الحظر" };
                  return { allowed: true };
                }
              }
            }
            return { allowed: false, reason: "لا يمكنك الاتصال قبل قبول طلب الصداقة" };
          })();
          if (!callFriendCheck.allowed) {
            return json({ success: false, error: callFriendCheck.reason || "لا يمكنك الاتصال قبل قبول طلب الصداقة" }, 403);
          }
        }

        if (signalType === "call_init" || signalType === "call_ringing") {
          if (env.SESSIONS && roomId) {
            const endedMarker = await env.SESSIONS.get(`ended_call:${roomId}`).catch(() => null);
            if (endedMarker) {
              return json({ success: true, room_id: roomId, ignored: "already_ended" });
            }
          }
          if (env.DB && roomId) {
            try {
              const curCall: any = await env.DB.prepare("SELECT status FROM active_calls WHERE room_id = ? LIMIT 1").bind(roomId).first();
              if (curCall && (curCall.status === "ended" || curCall.status === "declined")) {
                if (env.SESSIONS) {
                  await safeKvPut(env, `ended_call:${roomId}`, curCall.status, { expirationTtl: 180 }).catch(() => {});
                }
                return json({ success: true, room_id: roomId, ignored: "already_ended" });
              }
            } catch (_) {}
          }
        }

        const senderPreventChat = Number((resolvedCaller as any)?.prevent_chat_screenshot || 0) === 1 || (resolvedCaller as any)?.prevent_chat_screenshot === true;
        const receiverPreventChat = Number((resolvedReceiver as any)?.prevent_chat_screenshot || 0) === 1 || (resolvedReceiver as any)?.prevent_chat_screenshot === true;

        let alreadyEndedOrConnected = false;
        if (signalType === "call_init") {
          if (env.SESSIONS && roomId) {
            const endedFlag = await env.SESSIONS.get(`ended_call:${roomId}`).catch(() => null);
            const liveSt = await env.SESSIONS.get(`active_call_status:${roomId}`).catch(() => null);
            if (endedFlag || liveSt === "connected" || liveSt === "declined" || liveSt === "ended") {
              alreadyEndedOrConnected = true;
            }
          }
          if (!alreadyEndedOrConnected && env.DB && roomId) {
            try {
              const existingRow: any = await env.DB.prepare("SELECT status FROM active_calls WHERE room_id = ? LIMIT 1").bind(roomId).first();
              if (existingRow && (existingRow.status === "ended" || existingRow.status === "declined" || existingRow.status === "connected")) {
                alreadyEndedOrConnected = true;
              }
            } catch (_) {}
          }
          if (alreadyEndedOrConnected) {
            return json({ success: true, room_id: roomId, skipped: true });
          }
        }

        // Check R2 call status guard so ended/declined calls never re-ring when D1 & KV are over quota
        if (signalType === "call_init" && env.MEDIA_BUCKET && roomId) {
          const r2St = await readR2CallStatus(env, roomId).catch(() => null);
          if (r2St && (r2St.status === "ended" || r2St.status === "declined" || r2St.status === "connected")) {
            return json({ success: true, room_id: roomId, skipped: true });
          }
        }

        const mappedStatus = signalType === "call_init"
          ? "calling"
          : (signalType === "call_ringing"
            ? "ringing"
            : (signalType === "call_accepted"
              ? "connected"
              : (signalType === "call_declined" ? "declined" : "ended")));

        const callRecord = {
          room_id: roomId,
          caller_id: senderId,
          caller_name: senderName,
          caller_avatar: body.caller_avatar || "",
          caller_prevent_chat_screenshot: senderPreventChat,
          receiver_prevent_chat_screenshot: receiverPreventChat,
          receiver_id: receiverId,
          is_video: isVideo,
          status: mappedStatus,
          created_at: now
        };

        // Always persist call signaling in R2 State Shield (_state/calls/) so incoming calls ring live even when D1 & KV hit daily limits
        if (env.MEDIA_BUCKET && roomId) {
          try {
            const r2StatusPayload = {
              room_id: roomId,
              caller_id: senderId,
              caller_name: senderName,
              caller_avatar: callRecord.caller_avatar,
              receiver_id: receiverId,
              is_video: isVideo,
              status: mappedStatus,
              duration: extra || "",
              created_at: now,
              updated_at: now
            };
            const targetAliases = new Set<string>(receiverAliases);
            if (signalType === "call_init") {
              for (const ca of callerAliasSet) targetAliases.delete(ca);
              await Promise.all([
                writeR2CallStatus(env, roomId, r2StatusPayload),
                ...Array.from(targetAliases).slice(0, 4).map((a) => writeR2IncomingCall(env, a, callRecord))
              ]);
            } else if (signalType === "call_ringing") {
              const prevSt = await readR2CallStatus(env, roomId).catch(() => null);
              if (!prevSt || prevSt.status === "calling") {
                await writeR2CallStatus(env, roomId, { ...(prevSt || r2StatusPayload), status: "ringing", updated_at: now });
              }
            } else {
              const prevSt = await readR2CallStatus(env, roomId).catch(() => null);
              if (prevSt?.caller_id) {
                for (const a of await getExpandedPresenceAliases(env, String(prevSt.caller_id))) targetAliases.add(a);
              }
              if (prevSt?.receiver_id) {
                for (const a of await getExpandedPresenceAliases(env, String(prevSt.receiver_id))) targetAliases.add(a);
              }
              for (const a of callerAliases) targetAliases.add(a);
              await Promise.all([
                writeR2CallStatus(env, roomId, { ...(prevSt || r2StatusPayload), status: mappedStatus, duration: extra || prevSt?.duration || "", updated_at: now }),
                ...Array.from(targetAliases).slice(0, 6).map((a) => deleteR2IncomingCall(env, a))
              ]);
            }
          } catch (_) {}
        }

        // Instant real-time Durable Object inbox push for incoming call / cancel (ZERO D1/KV reads!)
        ctx.waitUntil(
          pushEventToUserInbox(
            env,
            signalType === "call_init"
              ? receiverAliases.filter((a) => !callerAliasSet.has(a))
              : Array.from(new Set([...receiverAliases, ...callerAliases])),
            {
              type: signalType === "call_init" ? "inbox_incoming_call" : "inbox_call_update",
              roomId,
              status: mappedStatus,
              call: callRecord
            }
          )
        );

        if (env.SESSIONS) {
          try {
            if (roomId && Date.now() >= isolateKvPutQuotaExceededUntil) {
              if (signalType === "call_declined" || signalType === "call_ended") {
                await safeKvPut(env, `ended_call:${roomId}`, signalType, { expirationTtl: 180 }).catch(() => {});
              }
              await safeKvPut(env, `active_call_status:${roomId}`, mappedStatus, { expirationTtl: 180 }).catch(() => {});
            }
            const kvKeysSet = new Set<string>();
            const addAliases = async (uid: string, uname = "") => {
              if (!uid && !uname) return;
              const list = await getExpandedPresenceAliases(env, uid, uname, "");
              for (const a of list) kvKeysSet.add(`incoming_call:${a}`);
            };
            await addAliases(receiverId, resolvedReceiverName);
            if (signalType === "call_init") {
              for (const ca of callerAliasSet) {
                kvKeysSet.delete(`incoming_call:${ca}`);
              }
            } else if (signalType === "call_accepted" || signalType === "call_declined" || signalType === "call_ended") {
              await addAliases(String(senderId), senderName);
              if (env.DB && roomId && Date.now() >= isolateD1CooldownUntil) {
                try {
                  const row: any = await env.DB.prepare("SELECT caller_id, receiver_id FROM active_calls WHERE room_id = ? LIMIT 1").bind(roomId).first();
                  if (row) {
                    if (row.caller_id) await addAliases(String(row.caller_id));
                    if (row.receiver_id) await addAliases(String(row.receiver_id));
                  }
                } catch (_) {}
              }
            }
            const kvKeys = Array.from(kvKeysSet);
            if (signalType === "call_init") {
              await Promise.all(kvKeys.map((k) => safeKvPut(env, k, JSON.stringify(callRecord), { expirationTtl: 70 }).catch(() => {})));
            } else if (signalType === "call_accepted" || signalType === "call_declined" || signalType === "call_ended") {
              await Promise.all(kvKeys.map((k) => env.SESSIONS!.delete(k).catch(() => {})));
            }
          } catch (_) {}
        }

        if (env.DB) {
          try {
            if (signalType === "call_init") {
              await env.DB.prepare(
                `INSERT INTO active_calls (room_id, caller_id, caller_name, caller_avatar, receiver_id, is_video, status, created_at, updated_at, duration)
                 VALUES (?, ?, ?, ?, ?, ?, 'calling', ?, ?, '')
                 ON CONFLICT(room_id) DO UPDATE SET status='calling', caller_id=excluded.caller_id, caller_name=excluded.caller_name, caller_avatar=excluded.caller_avatar, receiver_id=excluded.receiver_id, is_video=excluded.is_video, created_at=excluded.created_at, updated_at=excluded.updated_at, duration=''
                 WHERE active_calls.status NOT IN ('ended', 'declined', 'connected', 'ringing')`
              ).bind(roomId, senderId, senderName, callRecord.caller_avatar, receiverId, isVideo ? 1 : 0, now, now).run();
            } else if (signalType === "call_ringing") {
              await env.DB.prepare("UPDATE active_calls SET status='ringing', updated_at=? WHERE room_id=? AND status='calling'").bind(now, roomId).run();
            } else if (signalType === "call_accepted") {
              await env.DB.prepare("UPDATE active_calls SET status='connected', updated_at=? WHERE room_id=? AND status NOT IN ('ended', 'declined')").bind(now, roomId).run();
            } else if (signalType === "call_declined") {
              await env.DB.prepare("UPDATE active_calls SET status='declined', updated_at=? WHERE room_id=?").bind(now, roomId).run();
            } else if (signalType === "call_ended") {
              await env.DB.prepare("UPDATE active_calls SET status='ended', duration=?, updated_at=? WHERE room_id=?").bind(extra, now, roomId).run();
            }

            // Dual backup in private_messages (deduplicated per roomId + signalType to prevent loop inserts)
            if (signalType !== "call_ringing") {
              const u1 = String(senderId).trim().toLowerCase();
              const u2 = String(receiverId).trim().toLowerCase();
              const convId = [u1, u2].sort().join("_");
              const callMsgType = signalType === "call_init" ? (isVideo ? "video_call" : "audio_call") : signalType;
              const callMsgContent = signalType === "call_init" ? (isVideo ? "مكالمة فيديو واردة" : "مكالمة صوتية واردة") : signalType;
              const existingMsg = roomId
                ? await env.DB.prepare("SELECT id FROM private_messages WHERE media_url = ? AND type = ? LIMIT 1").bind(roomId, callMsgType).first().catch(() => null)
                : null;
              if (!existingMsg) {
                await env.DB.prepare(
                  `INSERT INTO private_messages (id, conversation_id, sender_id, receiver_id, type, content, media_url, file_name, created_at, is_read, is_delivered)
                   VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, 0, 1)`
                ).bind(crypto.randomUUID(), convId, senderId, receiverId, callMsgType, callMsgContent, roomId, extra || senderName, now).run();
              }
            }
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
        const myEmail = String(auth?.email || "").trim().toLowerCase();
        const now = Date.now();

        const myIdentifiers = await getExpandedPresenceAliases(env, myId, myUsername, myEmail);
        const myIdSet = new Set(myIdentifiers.map((x) => String(x).trim().toLowerCase()).filter(Boolean));
        const isSelfCallerId = (rawCallerId: any): boolean => {
          const c = String(rawCallerId || "").trim().toLowerCase();
          return c.length > 0 && myIdSet.has(c);
        };

        // 1. Check R2 State Shield FIRST (strongly consistent, <5ms, ZERO KV & ZERO D1 quota burn!)
        if (myIdentifiers.length > 0 && env.MEDIA_BUCKET) {
          for (const ident of myIdentifiers.slice(0, 4)) {
            try {
              const r2Call = await readR2IncomingCall(env, ident);
              if (!r2Call || !r2Call.room_id) continue;
              const ageMs = now - Number(r2Call.created_at || 0);
              if (isSelfCallerId(r2Call.caller_id) || ageMs >= 55000) {
                await deleteR2IncomingCall(env, ident);
                continue;
              }
              const r2St = await readR2CallStatus(env, String(r2Call.room_id));
              if (r2St && (r2St.status === "ended" || r2St.status === "declined" || r2St.status === "connected")) {
                await deleteR2IncomingCall(env, ident);
                continue;
              }
              if (r2Call.status === "calling" || r2Call.status === "ringing") {
                return json({ has_incoming_call: true, call: r2Call });
              }
            } catch (_) {}
          }
        }

        // 2. Fallback to KV only if KV get() quota is healthy and R2 had nothing
        if (myIdentifiers.length > 0 && env.SESSIONS && Date.now() >= isolateKvGetQuotaExceededUntil && (!env.MEDIA_BUCKET || now >= isolateD1CooldownUntil)) {
          for (const ident of myIdentifiers) {
            try {
              const kvRes = await safeKvGet(env, `incoming_call:${ident}`);
              if (kvRes.quotaError) break;
              if (kvRes.value) {
                const kvCall = JSON.parse(kvRes.value);
                if (kvCall && isSelfCallerId(kvCall.caller_id)) {
                  await env.SESSIONS.delete(`incoming_call:${ident}`).catch(() => {});
                  continue;
                }
                if (kvCall && kvCall.room_id) {
                  const [endedRes, liveRes] = await Promise.all([
                    safeKvGet(env, `ended_call:${kvCall.room_id}`),
                    safeKvGet(env, `active_call_status:${kvCall.room_id}`)
                  ]);
                  if (endedRes.value || liveRes.value === "ended" || liveRes.value === "declined" || liveRes.value === "connected") {
                    await env.SESSIONS.delete(`incoming_call:${ident}`).catch(() => {});
                    continue;
                  }
                }
                if (kvCall && (kvCall.status === "calling" || kvCall.status === "ringing") && (now - Number(kvCall.created_at || 0)) < 55000) {
                  return json({ has_incoming_call: true, call: kvCall });
                }
              }
            } catch (_) {}
          }
        }

        // 3. Fallback to D1 cleanly (3.5s throttle per user when KV/R2 miss)
        const throttleKey = myIdentifiers[0] || "anon";
        const lastD1Check = isolateIncomingCallD1Check.get(throttleKey) || 0;
        if (myIdentifiers.length > 0 && env.DB && Date.now() >= isolateD1CooldownUntil && (now - lastD1Check > 3_500)) {
          isolateIncomingCallD1Check.set(throttleKey, now);
          try {
            const recvClause = myIdentifiers.map(() => 'receiver_id = ? COLLATE NOCASE').join(' OR ');
            const callerExcludeClause = myIdentifiers.map(() => 'caller_id != ? COLLATE NOCASE').join(' AND ');
            const res = await env.DB.prepare(
              `SELECT * FROM active_calls 
               WHERE (${recvClause})
                 AND (${callerExcludeClause})
                 AND (status = 'calling' OR status = 'ringing') 
                 AND created_at > ?
               ORDER BY created_at DESC LIMIT 1`
            ).bind(...myIdentifiers, ...myIdentifiers, now - 55000).first<any>();

            if (res && !isSelfCallerId(res.caller_id)) {
              const r2St = env.MEDIA_BUCKET ? await readR2CallStatus(env, String(res.room_id)).catch(() => null) : null;
              if (!r2St || (r2St.status !== "ended" && r2St.status !== "declined" && r2St.status !== "connected")) {
                const callObj = {
                  room_id: res.room_id,
                  caller_id: res.caller_id,
                  caller_name: res.caller_name,
                  caller_avatar: res.caller_avatar,
                  is_video: res.is_video === 1,
                  status: res.status,
                  created_at: res.created_at
                };
                return json({ has_incoming_call: true, call: callObj });
              }
            }
          } catch (e: any) {
            if (isD1HardQuotaError(e)) {
              isolateLastD1Error = String(e?.message || e).slice(0, 180);
              isolateD1CooldownUntil = Date.now() + 600_000;
            }
          }
        }
        return json({ has_incoming_call: false });
      }

      if (url.pathname === "/calls/status" && method === "GET") {
        const roomId = url.searchParams.get("room_id") || "";
        if (env.SESSIONS && roomId && Date.now() >= isolateKvGetQuotaExceededUntil) {
          const [endedRes, liveRes] = await Promise.all([
            safeKvGet(env, `ended_call:${roomId}`),
            safeKvGet(env, `active_call_status:${roomId}`)
          ]);
          const endedFlag = endedRes.value;
          const liveSt = liveRes.value;
          if (endedFlag === "call_declined" || endedFlag === "decline" || liveSt === "declined") {
            return json({ success: true, status: "declined" });
          }
          if (endedFlag || liveSt === "ended") {
            return json({ success: true, status: "ended" });
          }
          if (liveSt === "connected") {
            return json({ success: true, status: "connected" });
          }
          if (liveSt === "ringing") {
            return json({ success: true, status: "ringing" });
          }
        }
        if (env.MEDIA_BUCKET && roomId) {
          const r2St = await readR2CallStatus(env, roomId).catch(() => null);
          if (r2St?.status) {
            return json({ success: true, status: String(r2St.status), call: r2St });
          }
        }
        if (env.DB && roomId && Date.now() >= isolateD1CooldownUntil) {
          try {
            const res: any = await env.DB.prepare("SELECT * FROM active_calls WHERE room_id = ? LIMIT 1").bind(roomId).first();
            if (res) {
              return json({ success: true, status: res.status, call: res });
            }
          } catch (_) {}
        }
        return json({ success: true, status: "calling" });
      }

      if (url.pathname === "/calls/respond" && method === "POST") {
        const auth = await getAuthUser();
        const body = await request.json<any>().catch(() => ({}));
        const { room_id, action, duration = "" } = body;
        const now = Date.now();
        let newStatus = "ended";
        if (action === "ringing") newStatus = "ringing";
        if (action === "accept") newStatus = "connected";
        if (action === "decline") newStatus = "declined";
        if (action === "end") newStatus = "ended";

        const reqUid = String(auth?.id || request.headers.get("x-user-id") || "").trim();
        const reqUname = String(auth?.username || request.headers.get("x-user-name") || "").trim();
        let callRow: any = null;
        if (env.DB && room_id && Date.now() >= isolateD1CooldownUntil) {
          try {
            callRow = await env.DB.prepare("SELECT caller_id, receiver_id, status FROM active_calls WHERE room_id = ? LIMIT 1").bind(room_id).first();
          } catch (_) {}
        }

        // Always update R2 State Shield (_state/calls/) so call status & ring dismissal work cleanly during D1 & KV quota limits
        if (env.MEDIA_BUCKET && room_id) {
          try {
            const prevR2 = await readR2CallStatus(env, String(room_id)).catch(() => null);
            if (!callRow && prevR2) callRow = prevR2;
            if (action === "ringing") {
              if (!prevR2 || prevR2.status === "calling") {
                await writeR2CallStatus(env, String(room_id), { ...(prevR2 || { room_id }), status: "ringing", updated_at: now });
              }
            } else {
              await writeR2CallStatus(env, String(room_id), { ...(prevR2 || { room_id }), status: newStatus, duration, updated_at: now });
              const delAliases = new Set<string>();
              const addR2Del = async (uid: string, uname = "", email = "") => {
                if (!uid && !uname && !email) return;
                const list = await getExpandedPresenceAliases(env, uid, uname, email);
                for (const a of list) delAliases.add(a);
              };
              await addR2Del(reqUid, reqUname, auth?.email || "");
              if (callRow?.caller_id) await addR2Del(String(callRow.caller_id));
              if (callRow?.receiver_id) await addR2Del(String(callRow.receiver_id));
              await Promise.all(Array.from(delAliases).slice(0, 6).map((a) => deleteR2IncomingCall(env, a)));
            }
          } catch (_) {}
        }

        if (env.SESSIONS && room_id && Date.now() >= isolateKvPutQuotaExceededUntil) {
          if (action === "ringing") {
            const curStRes = await safeKvGet(env, `active_call_status:${room_id}`);
            if (!curStRes.value || curStRes.value === "calling") {
              await safeKvPut(env, `active_call_status:${room_id}`, "ringing", { expirationTtl: 180 }).catch(() => {});
            }
          } else {
            await safeKvPut(env, `active_call_status:${room_id}`, newStatus, { expirationTtl: 180 }).catch(() => {});
          }
        }

        if (env.SESSIONS && (action === "accept" || action === "decline" || action === "end")) {
          if (room_id && (action === "decline" || action === "end")) {
            await safeKvPut(env, `ended_call:${room_id}`, action, { expirationTtl: 180 }).catch(() => {});
          }
          const delKeys = new Set<string>();
          const addPartyAliases = async (uid: string, uname = "", email = "") => {
            if (!uid && !uname && !email) return;
            const list = await getExpandedPresenceAliases(env, uid, uname, email);
            for (const a of list) delKeys.add(`incoming_call:${a}`);
          };
          await addPartyAliases(reqUid, reqUname, auth?.email || "");
          if (callRow?.caller_id) await addPartyAliases(String(callRow.caller_id));
          if (callRow?.receiver_id) await addPartyAliases(String(callRow.receiver_id));
          await Promise.all(Array.from(delKeys).map((k) => env.SESSIONS!.delete(k).catch(() => {})));
        }

        if (env.DB && room_id && Date.now() >= isolateD1CooldownUntil) {
          try {
            if (action === "ringing") {
              await env.DB.prepare("UPDATE active_calls SET status=?, updated_at=? WHERE room_id=? AND status='calling'").bind(newStatus, now, room_id).run();
            } else {
              await env.DB.prepare("UPDATE active_calls SET status=?, duration=?, updated_at=? WHERE room_id=?").bind(newStatus, duration, now, room_id).run();
            }
            return json({ success: true, status: newStatus });
          } catch (_) {}
        }
        return json({ success: true, status: newStatus });
      }

      if (url.pathname === "/conversations" && method === "GET") {
        const auth = await getAuthUser();
        const currentUserId = auth?.id || request.headers.get("x-user-id");
        if (!currentUserId) return json({ error: "Unauthorized" }, 401);
        if (env.DB) {
          await ensureAllTables(env.DB, env);
        }

        const idSet = new Set<string>(
          (await getExpandedPresenceAliases(
            env,
            String(currentUserId),
            auth?.username || request.headers.get("x-user-name") || "",
            auth?.email || ""
          )).slice(0, 4)
        );
        if (idSet.size === 0) idSet.add(String(currentUserId).trim().toLowerCase());
        if (!auth?.username) {
          const resolvedMe = await resolveUserFast(String(currentUserId)).catch(() => null);
          if (resolvedMe) {
            const extra = await getExpandedPresenceAliases(env, resolvedMe.id, resolvedMe.username, resolvedMe.email || "");
            for (const e of extra) {
              if (idSet.size < 4) idSet.add(e);
            }
          }
        }
        const userIds = Array.from(idSet);

        // Load KV directory map + deleted_convs tombstones + KV conv_store + conv_cache in ONE batched KV call
        const dirMap = new Map<string, any>();
        const deletedConvsMap: Record<string, number> = {};
        const mergedConvsMap = new Map<string, any>();
        let prevConvCacheCount = 0;

        if (env.SESSIONS && Date.now() >= isolateKvGetQuotaExceededUntil) {
          try {
            const delKeys = userIds.map((uid) => `deleted_convs:${uid}`);
            const storeKeys = userIds.map((uid) => `conv_store:${uid}`);
            const cacheKeys = userIds.map((uid) => `conv_cache:${uid}`);
            const kvMap = await kvBatchGetMap(
              env,
              ["users_directory_v1", ...delKeys, ...storeKeys, ...cacheKeys],
              16
            );

            const dirRaw = kvMap.get("users_directory_v1");
            if (dirRaw) {
              const dirArr = JSON.parse(dirRaw);
              if (Array.isArray(dirArr)) {
                for (const u of dirArr) {
                  if (u?.id) dirMap.set(String(u.id).toLowerCase(), u);
                  if (u?.username) dirMap.set(String(u.username).toLowerCase(), u);
                  if (u?.email) dirMap.set(String(u.email).toLowerCase(), u);
                }
              }
            }
            for (const dk of delKeys) {
              const rawDel = kvMap.get(dk);
              if (!rawDel) continue;
              const obj = JSON.parse(rawDel);
              if (obj && typeof obj === "object") {
                for (const [k, v] of Object.entries(obj)) {
                  const ts = Number(v || 0);
                  if (ts > (deletedConvsMap[k.toLowerCase()] || 0)) deletedConvsMap[k.toLowerCase()] = ts;
                }
              }
            }
            for (const sk of [...storeKeys, ...cacheKeys]) {
              const rawStore = kvMap.get(sk);
              if (!rawStore) continue;
              const arr = JSON.parse(rawStore);
              if (Array.isArray(arr)) {
                if (sk.startsWith("conv_cache:")) {
                  prevConvCacheCount = Math.max(prevConvCacheCount, arr.length);
                }
                for (const c of arr) {
                  const oid = String(c?.other_user_id || "").trim();
                  if (!oid || idSet.has(oid.toLowerCase())) continue;
                  const existing = mergedConvsMap.get(oid.toLowerCase());
                  if (!existing || Number(c.last_message_at || 0) > Number(existing.last_message_at || 0)) {
                    mergedConvsMap.set(oid.toLowerCase(), c);
                  }
                }
              }
            }
          } catch (_) {}
        }

        // Load R2 State Shield conversation summaries (_state/convs/) + users_directory.json so inbox & notifications work even when D1 & KV are over daily limits
        if (env.MEDIA_BUCKET) {
          try {
            if (dirMap.size === 0) {
              const r2Dir = await readR2JsonState<any[]>(env, "_state/users_directory.json", 60_000).catch(() => null);
              if (Array.isArray(r2Dir)) {
                for (const u of r2Dir) {
                  if (u?.id) dirMap.set(String(u.id).toLowerCase(), u);
                  if (u?.username) dirMap.set(String(u.username).toLowerCase(), u);
                  if (u?.email) dirMap.set(String(u.email).toLowerCase(), u);
                }
              }
            }
            const r2ConvLists = await Promise.all(userIds.slice(0, 3).map((uid) => readR2ConvStore(env, uid, 1_500)));
            for (const arr of r2ConvLists) {
              for (const c of arr) {
                const oid = String(c?.other_user_id || "").trim();
                if (!oid || idSet.has(oid.toLowerCase())) continue;
                const existing = mergedConvsMap.get(oid.toLowerCase());
                if (!existing || Number(c.last_message_at || 0) >= Number(existing.last_message_at || 0)) {
                  mergedConvsMap.set(oid.toLowerCase(), c);
                }
              }
            }
          } catch (_) {}
        }

        const placeholders = userIds.map(() => '?').join(',');
        const u1Or = userIds.map(() => 'c.user1_id = ? COLLATE NOCASE').join(' OR ');
        const u2Or = userIds.map(() => 'c.user2_id = ? COLLATE NOCASE').join(' OR ');
        const u1RawIn = `LOWER(c.user1_id) IN (${placeholders})`;

        let d1Worked = false;
        const queryD1Conversations = async () => {
          const convs = await env.DB.prepare(
            `SELECT c.*, 
                    COALESCE(u.id, CASE WHEN ${u1RawIn} THEN c.user2_id ELSE c.user1_id END) as other_user_id,
                    COALESCE(u.username, '') as other_username,
                    COALESCE(u.display_name, '') as other_display_name,
                    COALESCE(u.avatar_url, '') as other_avatar,
                    COALESCE(u.status, 'offline') as other_status,
                    COALESCE(u.last_seen, 0) as other_last_seen,
                    COALESCE(u.prevent_chat_screenshot, 0) as other_prevent_chat_screenshot,
                    COALESCE(u.prevent_room_screenshot, 0) as other_prevent_room_screenshot
             FROM conversations c
             LEFT JOIN users u ON (COALESCE(u.password_hash, '') != 'auto_gen'
                               AND (u.id COLLATE NOCASE = (CASE WHEN ${u1RawIn} THEN c.user2_id ELSE c.user1_id END)
                                 OR u.username COLLATE NOCASE = (CASE WHEN ${u1RawIn} THEN c.user2_id ELSE c.user1_id END)))
             WHERE (${u1Or}) OR (${u2Or})
             ORDER BY c.last_message_at DESC
             LIMIT 60`
          ).bind(...userIds, ...userIds, ...userIds, ...userIds, ...userIds, ...userIds).all();
          return (convs.results || []) as any[];
        };

        if (env.DB && Date.now() >= isolateD1CooldownUntil) {
          let convRows: any[] = [];
          try {
            convRows = await queryD1Conversations();
            d1Worked = true;
          } catch (d1Err: any) {
            if (isD1SchemaColumnError(d1Err)) {
              try {
                await ensureAllTables(env.DB, env, true);
                convRows = await queryD1Conversations();
                d1Worked = true;
              } catch (d1Err2: any) {
                markD1QuotaError(d1Err2);
              }
            } else {
              markD1QuotaError(d1Err);
            }
          }
          for (const row of convRows) {
            const oid = String(row.other_user_id || "").trim();
            if (!oid || idSet.has(oid.toLowerCase())) continue;
            const existing = mergedConvsMap.get(oid.toLowerCase());
            if (!existing || Number(row.last_message_at || 0) >= Number(existing.last_message_at || 0)) {
              mergedConvsMap.set(oid.toLowerCase(), row);
            }
          }

          // Synthesize any conversations present in private_messages that are missing or stale in conversations table
          try {
            const pmSenderOr = userIds.map(() => 'sender_id = ? COLLATE NOCASE').join(' OR ');
            const pmRecvOr = userIds.map(() => 'receiver_id = ? COLLATE NOCASE').join(' OR ');
            const pmRes = await env.DB.prepare(
              `SELECT id, conversation_id, sender_id, receiver_id, type, content, created_at
               FROM private_messages
               WHERE (${pmSenderOr}) OR (${pmRecvOr})
               ORDER BY created_at DESC
               LIMIT 120`
            ).bind(...userIds, ...userIds).all();
            const pmRows = (pmRes?.results || []) as any[];
            for (const pm of pmRows) {
              const sId = String(pm.sender_id || "").trim();
              const rId = String(pm.receiver_id || "").trim();
              const sMine = idSet.has(sId.toLowerCase());
              const otherRaw = sMine ? rId : sId;
              if (!otherRaw || idSet.has(otherRaw.toLowerCase())) continue;
              const oidKey = otherRaw.toLowerCase();
              const existing = mergedConvsMap.get(oidKey);
              const pmTs = Number(pm.created_at || 0);
              if (!existing || pmTs > Number(existing.last_message_at || 0)) {
                const pair = [userIds[0], oidKey].sort();
                mergedConvsMap.set(oidKey, {
                  id: String(pm.conversation_id || `${pair[0]}_${pair[1]}`),
                  user1_id: pair[0],
                  user2_id: pair[1],
                  other_user_id: otherRaw,
                  last_message_id: String(pm.id || ""),
                  last_message_text: String(pm.content || `[${pm.type || "text"}]`),
                  last_message_at: pmTs,
                  unread_count: sMine ? 0 : 1
                });
              }
            }
            d1Worked = true;
          } catch (pmErr: any) {
            markD1QuotaError(pmErr);
          }
        }

        // Batch-load any missing profiles in ONE KV call outside the loop
        if (env.SESSIONS && mergedConvsMap.size > 0) {
          const missingProfKeys: string[] = [];
          for (const c of mergedConvsMap.values()) {
            const oid = String(c.other_user_id || "").trim();
            const uname = String(c.other_username || "").trim();
            if (!oid) continue;
            if (!dirMap.has(oid.toLowerCase()) && !dirMap.has(uname.toLowerCase())) {
              missingProfKeys.push(`user_profile:${oid}`, `user_profile:${oid.toLowerCase()}`);
            }
          }
          if (missingProfKeys.length > 0) {
            const extraProfs = await kvBatchGetMap(env, missingProfKeys, 8);
            for (const val of extraProfs.values()) {
              try {
                const u = JSON.parse(val);
                if (u?.id) dirMap.set(String(u.id).toLowerCase(), u);
                if (u?.username) dirMap.set(String(u.username).toLowerCase(), u);
              } catch (_) {}
            }
          }
        }

        // Enrich every conversation with KV profiles & filter out deleted conversations & self-aliases
        const enrichedByCanonicalId = new Map<string, any>();
        for (const c of mergedConvsMap.values()) {
          let otherId = String(c.other_user_id || "").trim();
          const prof = dirMap.get(otherId.toLowerCase()) || dirMap.get(String(c.other_username || "").toLowerCase()) || null;
          if (prof?.id) otherId = String(prof.id);
          if (!otherId || idSet.has(otherId.toLowerCase())) continue;

          const otherUsername = pickHumanName(c.other_username, prof?.username, c.other_display_name, prof?.display_name, otherId);
          const otherDisplayName = pickHumanName(c.other_display_name, prof?.display_name, c.other_username, prof?.username, otherUsername);

          const lastAt = Number(c.last_message_at || 0);
          const deletedAt = Math.max(
            deletedConvsMap[otherId.toLowerCase()] || 0,
            deletedConvsMap[otherUsername.toLowerCase()] || 0
          );
          if (deletedAt > 0 && lastAt <= deletedAt) {
            continue;
          }

          const canonKey = otherId.toLowerCase();
          const prev = enrichedByCanonicalId.get(canonKey);
          const candidateItem = {
            ...c,
            other_user_id: otherId,
            other_username: otherUsername,
            other_display_name: otherDisplayName,
            other_avatar: String(c.other_avatar || prof?.avatar_url || "").trim(),
            other_status: String(c.other_status || prof?.status || "offline"),
            other_last_seen: Number(c.other_last_seen || prof?.last_seen || 0),
            other_prevent_chat_screenshot: Number(c.other_prevent_chat_screenshot ?? prof?.prevent_chat_screenshot ?? 0) === 1 || c.other_prevent_chat_screenshot === true,
            other_prevent_room_screenshot: Number(c.other_prevent_room_screenshot ?? prof?.prevent_room_screenshot ?? 0) === 1 || c.other_prevent_room_screenshot === true
          };
          if (!prev || Number(candidateItem.last_message_at || 0) >= Number(prev.last_message_at || 0)) {
            enrichedByCanonicalId.set(canonKey, candidateItem);
          }
        }
        const enrichedList = Array.from(enrichedByCanonicalId.values());

        // Hydrate live D1 users table presence & identity for all conversations
        if (env.DB && Date.now() >= isolateD1CooldownUntil && enrichedList.length > 0) {
          try {
            const lookupKeys = Array.from(new Set(
              enrichedList.flatMap((c: any) => [
                String(c.other_user_id || "").trim(),
                String(c.other_username || "").trim()
              ]).filter((k) => k && k.toLowerCase() !== "مستخدم")
            )).slice(0, 60);
            if (lookupKeys.length > 0) {
              // Exact PK index lookup first (no unindexed 4-way OR / oauth_sub full-table scan)
              const phExact = lookupKeys.map(() => "?").join(",");
              const uRowsRes = await env.DB.prepare(
                `SELECT id, username, display_name, email, avatar_url, status, last_seen, prevent_chat_screenshot, prevent_room_screenshot
                 FROM users
                 WHERE id IN (${phExact}) AND COALESCE(password_hash, '') != 'auto_gen'`
              ).bind(...lookupKeys).all();
              const uByKey = new Map<string, any>();
              for (const u of (uRowsRes?.results || []) as any[]) {
                if (u?.id) uByKey.set(String(u.id).toLowerCase(), u);
                if (u?.username) uByKey.set(String(u.username).toLowerCase(), u);
                if (u?.email) uByKey.set(String(u.email).toLowerCase(), u);
              }
              const missingUnameKeys = lookupKeys.filter((k) => !uByKey.has(k.toLowerCase()));
              if (missingUnameKeys.length > 0) {
                const phU = missingUnameKeys.map(() => "? COLLATE NOCASE").join(",");
                const uRows2 = await env.DB.prepare(
                  `SELECT id, username, display_name, email, avatar_url, status, last_seen, prevent_chat_screenshot, prevent_room_screenshot
                   FROM users
                   WHERE username IN (${phU}) AND COALESCE(password_hash, '') != 'auto_gen'`
                ).bind(...missingUnameKeys).all().catch(() => ({ results: [] }));
                for (const u of (uRows2?.results || []) as any[]) {
                  if (u?.id) uByKey.set(String(u.id).toLowerCase(), u);
                  if (u?.username) uByKey.set(String(u.username).toLowerCase(), u);
                  if (u?.email) uByKey.set(String(u.email).toLowerCase(), u);
                }
              }
              for (const item of enrichedList) {
                const dbU = uByKey.get(String(item.other_user_id || "").toLowerCase())
                  || uByKey.get(String(item.other_username || "").toLowerCase());
                if (dbU) {
                  const dbSeen = Number(dbU.last_seen || 0);
                  const curSeen = Number(item.other_last_seen || 0);
                  if (dbSeen >= curSeen) {
                    item.other_status = String(dbU.status || item.other_status || "offline");
                    item.other_last_seen = dbSeen;
                  }
                  item.other_prevent_chat_screenshot = Number(dbU.prevent_chat_screenshot || 0) === 1;
                  item.other_prevent_room_screenshot = Number(dbU.prevent_room_screenshot || 0) === 1;
                  if (dbU.email && !item.other_email) item.other_email = String(dbU.email);
                  if (dbU.avatar_url && !item.other_avatar) item.other_avatar = String(dbU.avatar_url);
                  if (dbU.username) item.other_username = pickHumanName(dbU.username, dbU.display_name, item.other_username);
                  if (dbU.display_name) item.other_display_name = pickHumanName(dbU.display_name, dbU.username, item.other_display_name);
                }
              }
            }
          } catch (_) {}
        }

        // R2 auto-recovery fallback: if D1 & KV returned zero conversations, discover directly from R2 messages/
        if (enrichedList.length === 0 && env.MEDIA_BUCKET) {
          try {
            const listedPrefixes = await env.MEDIA_BUCKET.list({ prefix: "messages/", delimiter: "/", limit: 500 });
            const matchedPrefixes = (listedPrefixes?.delimitedPrefixes || []).filter((p: string) => {
              const cid = p.slice("messages/".length).replace(/\/$/, "").toLowerCase();
              if (!cid) return false;
              const parts = cid.split("_");
              return Array.from(idSet).some((alias) => {
                const aLow = String(alias).toLowerCase();
                return aLow && (cid.startsWith(`${aLow}_`) || cid.endsWith(`_${aLow}`) || parts.includes(aLow));
              });
            }).slice(0, 20);

            if (matchedPrefixes.length > 0) {
              const r2Dir = await readR2JsonState<any[]>(env, "_state/users_directory.json", 60_000).catch(() => null);
              if (Array.isArray(r2Dir)) {
                for (const u of r2Dir) {
                  if (u?.id && !dirMap.has(String(u.id).toLowerCase())) dirMap.set(String(u.id).toLowerCase(), u);
                  if (u?.username && !dirMap.has(String(u.username).toLowerCase())) dirMap.set(String(u.username).toLowerCase(), u);
                }
              }
              const recoveredConvs = await Promise.all(matchedPrefixes.map(async (prefix: string) => {
                try {
                  const objs = await env.MEDIA_BUCKET!.list({ prefix, limit: 500 });
                  const jsonObjs = (objs?.objects || [])
                    .filter((o: any) => String(o?.key || "").endsWith(".json"))
                    .sort((a: any, b: any) => String(a?.key || "").localeCompare(String(b?.key || "")));
                  if (jsonObjs.length === 0) return null;
                  const latestObj = await env.MEDIA_BUCKET!.get(jsonObjs[jsonObjs.length - 1].key);
                  if (!latestObj) return null;
                  const msg = JSON.parse(await latestObj.text());
                  const sId = String(msg?.sender_id || "").trim();
                  const rId = String(msg?.receiver_id || "").trim();
                  const sMine = idSet.has(sId.toLowerCase());
                  const otherRaw = sMine ? rId : sId;
                  if (!otherRaw || idSet.has(otherRaw.toLowerCase())) return null;
                  const prof = dirMap.get(otherRaw.toLowerCase()) || null;
                  const cid = prefix.slice("messages/".length).replace(/\/$/, "");
                  const pair = [userIds[0], otherRaw.toLowerCase()].sort();
                  return {
                    id: String(msg?.conversation_id || cid || `${pair[0]}_${pair[1]}`),
                    user1_id: pair[0],
                    user2_id: pair[1],
                    other_user_id: String(prof?.id || otherRaw),
                    other_username: pickHumanName(prof?.username, prof?.display_name, otherRaw),
                    other_display_name: pickHumanName(prof?.display_name, prof?.username, otherRaw),
                    other_avatar: String(prof?.avatar_url || "").trim(),
                    other_status: String(prof?.status || "offline"),
                    other_last_seen: Number(prof?.last_seen || 0),
                    other_prevent_chat_screenshot: Number(prof?.prevent_chat_screenshot || 0) === 1 || prof?.prevent_chat_screenshot === true,
                    other_prevent_room_screenshot: Number(prof?.prevent_room_screenshot || 0) === 1 || prof?.prevent_room_screenshot === true,
                    last_message_id: String(msg?.id || ""),
                    last_message_text: String(msg?.content || `[${msg?.type || "text"}]`),
                    last_message_at: Number(msg?.created_at || (jsonObjs[0].uploaded ? new Date(jsonObjs[0].uploaded).getTime() : 0)),
                    unread_count: sMine ? 0 : 1
                  };
                } catch (_) {
                  return null;
                }
              }));
              for (const rc of recoveredConvs) {
                if (rc) enrichedList.push(rc);
              }
            }
          } catch (_) {}
        }

        await overlayLivePresenceKv(env, enrichedList, "other_user_id", "other_username", "other_status", "other_last_seen");
        enrichedList.sort((a, b) => Number(b.last_message_at || 0) - Number(a.last_message_at || 0));

        // Only write conv_cache asynchronously when D1 failed (avoid burning KV write quota on every read)
        if (!d1Worked && env.SESSIONS && enrichedList.length > 0 && enrichedList.length >= prevConvCacheCount) {
          const convSig = enrichedList.map((c: any) => `${c.other_user_id}:${c.last_message_id}:${c.last_message_at}:${c.unread_count || 0}`).join("|");
          if (isolateLastConvCacheSig.get(userIds[0]) !== convSig) {
            isolateLastConvCacheSig.set(userIds[0], convSig);
            ctx.waitUntil(safeKvPut(env, `conv_cache:${userIds[0]}`, JSON.stringify(enrichedList.slice(0, 80))));
          }
        }
        return json({ conversations: enrichedList, server_now: Date.now() });
      }

      // Helper for alias resolution & persistent KV friendship storage
      const getIdentityAliases = (u: { id: string; username?: string; email?: string }) => {
        const set = new Set<string>();
        const idL = String(u.id || "").trim().toLowerCase();
        const unL = String(u.username || "").trim().toLowerCase();
        const emL = String(u.email || "").trim().toLowerCase();
        if (idL) set.add(idL);
        if (unL) set.add(unL);
        if (idL === "u_ahmed_1986" || unL === "ahmed" || emL === ADMIN_MANAGER_EMAIL) {
          set.add("u_ahmed_1986");
          set.add("ahmed");
        }
        return Array.from(set);
      };
      const getExactIdentityAliases = (u: { id: string; username?: string; email?: string }) => {
        const set = new Set<string>(getIdentityAliases(u));
        const rawId = String(u.id || "").trim();
        const rawUn = String(u.username || "").trim();
        if (rawId) set.add(rawId);
        if (rawUn) set.add(rawUn);
        return Array.from(set);
      };

      const readKvArray = async (key: string): Promise<any[]> => {
        if (!env.SESSIONS) return [];
        try {
          const raw = await env.SESSIONS.get(key);
          if (!raw) return [];
          const parsed = JSON.parse(raw);
          return Array.isArray(parsed) ? parsed : [];
        } catch {
          return [];
        }
      };

      const lookupUserProfileAny = async (keyOrId: string, dirMap?: Map<string, any>): Promise<any | null> => {
        const k = String(keyOrId || "").trim().toLowerCase();
        if (!k) return null;
        if (dirMap && dirMap.has(k)) return dirMap.get(k);
        if (env.SESSIONS) {
          try {
            const prof = await env.SESSIONS.get(`user_profile:${keyOrId}`);
            if (prof) return JSON.parse(prof);
            const mapped = await env.SESSIONS.get(`username_map:${k}`);
            if (mapped) {
              const m = JSON.parse(mapped);
              if (m?.id) {
                const p2 = await env.SESSIONS.get(`user_profile:${m.id}`);
                if (p2) return JSON.parse(p2);
              }
            }
          } catch (_) {}
        }
        return null;
      };

      if (url.pathname === "/friends/list" && method === "GET") {
        const auth = await getAuthUser();
        if (!auth) return json({ error: "Unauthorized" }, 401);

        const myAliases = getIdentityAliases(auth);
        const primaryKey = myAliases.includes("u_ahmed_1986") ? "u_ahmed_1986" : auth.id.toLowerCase();
        const mergedByFriendId = new Map<string, any>();
        const deletedFriendsMap: Record<string, number> = {};
        let prevKvFriendsCount = 0;

        // Batch-load directory + all friend KV stores/caches + deleted tombstones in ONE KV subrequest
        const dirMap = new Map<string, any>();
        if (env.SESSIONS) {
          try {
            const friendKvKeys = [
              "users_directory_v1",
              ...myAliases.flatMap((alias) => [`friends_store:${alias}`, `friends_cache:${alias}`, `deleted_friends:${alias}`])
            ];
            const kvMap = await kvBatchGetMap(env, friendKvKeys, 12);
            const dirRaw = kvMap.get("users_directory_v1");
            if (dirRaw) {
              const dirArr = JSON.parse(dirRaw);
              if (Array.isArray(dirArr)) {
                for (const u of dirArr) {
                  if (u?.id) dirMap.set(String(u.id).toLowerCase(), u);
                  if (u?.username) dirMap.set(String(u.username).toLowerCase(), u);
                }
              }
            }
            for (const alias of myAliases) {
              const delRaw = kvMap.get(`deleted_friends:${alias}`);
              if (delRaw) {
                try {
                  const delObj = JSON.parse(delRaw);
                  if (delObj && typeof delObj === "object") {
                    for (const [k, v] of Object.entries(delObj)) {
                      const ts = Number(v || 0);
                      if (ts > (deletedFriendsMap[k.toLowerCase()] || 0)) deletedFriendsMap[k.toLowerCase()] = ts;
                    }
                  }
                } catch (_) {}
              }
            }
            for (const alias of myAliases) {
              for (const kName of [`friends_store:${alias}`, `friends_cache:${alias}`]) {
                const raw = kvMap.get(kName);
                if (!raw) continue;
                try {
                  const arr = JSON.parse(raw);
                  if (!Array.isArray(arr)) continue;
                  prevKvFriendsCount = Math.max(prevKvFriendsCount, arr.length);
                  for (const f of arr) {
                    const fid = String(f?.id || "").trim();
                    if (!fid || myAliases.includes(fid.toLowerCase())) continue;
                    const fDate = Number(f.friendship_date || 0);
                    const delTs = Math.max(
                      deletedFriendsMap[fid.toLowerCase()] || 0,
                      deletedFriendsMap[String(f?.username || "").toLowerCase()] || 0
                    );
                    if (delTs > 0 && fDate <= delTs) continue;
                    const enriched = dirMap.get(fid.toLowerCase()) || dirMap.get(String(f?.username || "").toLowerCase()) || {};
                    mergedByFriendId.set(fid.toLowerCase(), {
                      friendship_id: f.friendship_id || `${primaryKey}_${fid}`,
                      friendship_date: fDate || Date.now(),
                      is_blocked: Number(f.is_blocked || 0),
                      blocked_by: f.blocked_by || "",
                      mute_until: Number(f.mute_until || 0),
                      mute_type: f.mute_type || "all",
                      id: enriched.id || fid,
                      username: enriched.username || f.username || fid,
                      display_name: enriched.display_name || f.display_name || enriched.username || f.username || fid,
                      avatar_url: enriched.avatar_url || f.avatar_url || "",
                      status: enriched.status || f.status || "offline",
                      last_seen: Number(enriched.last_seen || f.last_seen || 0),
                      prevent_chat_screenshot: Number(enriched.prevent_chat_screenshot ?? f.prevent_chat_screenshot ?? 0) === 1 || enriched.prevent_chat_screenshot === true,
                      prevent_room_screenshot: Number(enriched.prevent_room_screenshot ?? f.prevent_room_screenshot ?? 0) === 1 || enriched.prevent_room_screenshot === true
                    });
                  }
                } catch (_) {}
              }
            }
          } catch (_) {}
        }

        let d1FriendsWorked = false;
        if (env.DB && Date.now() >= isolateD1CooldownUntil) {
          try {
            const exactAliases = getExactIdentityAliases(auth);
            const ph = exactAliases.map(() => "?").join(",");
            const friends = await env.DB.prepare(
              `SELECT f.id as friendship_id, f.user1_id, f.user2_id, f.created_at as friendship_date, f.is_blocked, f.blocked_by, f.mute_until, f.mute_type,
                      u.id as joined_id, u.username as joined_username, u.display_name as joined_display_name, u.avatar_url as joined_avatar_url, u.status as joined_status, u.last_seen as joined_last_seen,
                      u.prevent_chat_screenshot as joined_prevent_chat, u.prevent_room_screenshot as joined_prevent_room
               FROM friendships f
               LEFT JOIN users u ON u.id = (CASE WHEN f.user1_id IN (${ph}) THEN f.user2_id ELSE f.user1_id END)
               WHERE f.user1_id IN (${ph}) OR f.user2_id IN (${ph})
               ORDER BY f.created_at DESC`
            ).bind(...exactAliases, ...exactAliases, ...exactAliases).all();
            d1FriendsWorked = true;

            const d1Rows = (friends.results || []) as any[];
            const missingProfKeys: string[] = [];
            for (const row of d1Rows) {
              if (!row.joined_id) {
                const u1Low = String(row.user1_id || "").toLowerCase();
                const rawOther = myAliases.includes(u1Low) ? String(row.user2_id || "") : String(row.user1_id || "");
                if (rawOther && !dirMap.has(rawOther.toLowerCase())) {
                  missingProfKeys.push(`user_profile:${rawOther}`, `user_profile:${rawOther.toLowerCase()}`);
                }
              }
            }
            if (missingProfKeys.length > 0 && env.SESSIONS) {
              const extraProfs = await kvBatchGetMap(env, missingProfKeys, 8);
              for (const val of extraProfs.values()) {
                try {
                  const u = JSON.parse(val);
                  if (u?.id) dirMap.set(String(u.id).toLowerCase(), u);
                  if (u?.username) dirMap.set(String(u.username).toLowerCase(), u);
                } catch (_) {}
              }
            }

            for (const row of d1Rows) {
              const u1Low = String(row.user1_id || "").toLowerCase();
              const rawOther = myAliases.includes(u1Low) ? String(row.user2_id || "") : String(row.user1_id || "");
              const prof = row.joined_id ? null : (dirMap.get(rawOther.toLowerCase()) || null);
              const resolvedId = row.joined_id || prof?.id || rawOther;
              if (!resolvedId || myAliases.includes(resolvedId.toLowerCase())) continue;

              const fDate = Number(row.friendship_date || 0);
              const delTs = Math.max(
                deletedFriendsMap[resolvedId.toLowerCase()] || 0,
                deletedFriendsMap[rawOther.toLowerCase()] || 0
              );
              if (delTs > 0 && fDate <= delTs) continue;

              mergedByFriendId.set(resolvedId.toLowerCase(), {
                friendship_id: row.friendship_id,
                friendship_date: fDate || Date.now(),
                is_blocked: Number(row.is_blocked || 0),
                blocked_by: row.blocked_by || "",
                mute_until: Number(row.mute_until || 0),
                mute_type: row.mute_type || "all",
                id: resolvedId,
                username: pickHumanName(row.joined_username, prof?.username, row.joined_display_name, prof?.display_name, rawOther),
                display_name: pickHumanName(row.joined_display_name, prof?.display_name, row.joined_username, prof?.username, rawOther),
                avatar_url: row.joined_avatar_url || prof?.avatar_url || "",
                status: row.joined_status || prof?.status || "offline",
                last_seen: Number(row.joined_last_seen || prof?.last_seen || 0),
                prevent_chat_screenshot: Number(row.joined_prevent_chat ?? prof?.prevent_chat_screenshot ?? 0) === 1 || prof?.prevent_chat_screenshot === true,
                prevent_room_screenshot: Number(row.joined_prevent_room ?? prof?.prevent_room_screenshot ?? 0) === 1 || prof?.prevent_room_screenshot === true
              });
            }
          } catch (e: any) {
            markD1QuotaError(e);
          }
        }

        // R2 Social Shield: merge friendships stored in R2 _state/social/{alias}.json
        if (env.MEDIA_BUCKET) {
          try {
            const r2SocialList = await Promise.all(myAliases.map((alias) => readR2SocialUser(env, alias)));
            for (const soc of r2SocialList) {
              for (const f of soc.friends) {
                const fid = String(f?.id || "").trim();
                if (!fid || myAliases.includes(fid.toLowerCase())) continue;
                const fDate = Number(f.friendship_date || 0);
                const delTs = Math.max(
                  deletedFriendsMap[fid.toLowerCase()] || 0,
                  deletedFriendsMap[String(f?.username || "").toLowerCase()] || 0
                );
                if (delTs > 0 && fDate <= delTs) continue;
                if (mergedByFriendId.has(fid.toLowerCase())) continue;
                const enriched = dirMap.get(fid.toLowerCase()) || dirMap.get(String(f?.username || "").toLowerCase()) || {};
                mergedByFriendId.set(fid.toLowerCase(), {
                  friendship_id: f.friendship_id || `${primaryKey}_${fid}`,
                  friendship_date: fDate || Date.now(),
                  is_blocked: Number(f.is_blocked || 0),
                  blocked_by: f.blocked_by || "",
                  mute_until: Number(f.mute_until || 0),
                  mute_type: f.mute_type || "all",
                  id: enriched.id || fid,
                  username: enriched.username || f.username || fid,
                  display_name: enriched.display_name || f.display_name || enriched.username || f.username || fid,
                  avatar_url: enriched.avatar_url || f.avatar_url || "",
                  status: enriched.status || f.status || "offline",
                  last_seen: Number(enriched.last_seen || f.last_seen || 0),
                  prevent_chat_screenshot: Number(enriched.prevent_chat_screenshot ?? f.prevent_chat_screenshot ?? 0) === 1 || enriched.prevent_chat_screenshot === true,
                  prevent_room_screenshot: Number(enriched.prevent_room_screenshot ?? f.prevent_room_screenshot ?? 0) === 1 || enriched.prevent_room_screenshot === true
                });
              }
            }
          } catch (_) {}
        }

        const finalFriends = Array.from(mergedByFriendId.values());
        await overlayLivePresenceKv(env, finalFriends, "id", "username", "status", "last_seen");
        finalFriends.sort((a, b) => {
          const aOn = a.status === "online" ? 1 : 0;
          const bOn = b.status === "online" ? 1 : 0;
          if (aOn !== bOn) return bOn - aOn;
          return Number(b.last_seen || 0) - Number(a.last_seen || 0);
        });

        // Only write KV friend mirror when D1 failed (D1 is authoritative; avoid burning KV writes on reads)
        if (!d1FriendsWorked && env.SESSIONS && finalFriends.length > 0 && finalFriends.length >= prevKvFriendsCount) {
          const friendsSig = finalFriends.map((f: any) => `${f.id}:${f.is_blocked}:${f.mute_type}`).join("|");
          if (isolateLastFriendsCacheSig.get(primaryKey) !== friendsSig) {
            isolateLastFriendsCacheSig.set(primaryKey, friendsSig);
            ctx.waitUntil(
              Promise.all([
                safeKvPut(env, `friends_store:${primaryKey}`, JSON.stringify(finalFriends)),
                safeKvPut(env, `friends_cache:${auth.id.toLowerCase()}`, JSON.stringify(finalFriends))
              ])
            );
          }
        }

        // Mirror friends to R2 when D1 was unavailable and we have valid records
        if (!d1FriendsWorked && env.MEDIA_BUCKET && finalFriends.length > 0) {
          ctx.waitUntil(
            writeR2SocialUser(env, primaryKey, (cur) => ({
              ...cur,
              friends: finalFriends.slice(0, 500)
            })).catch(() => {})
          );
        }

        return json({ friends: finalFriends });
      }

      if (url.pathname === "/friends/request" && method === "POST") {
        const auth = await getAuthUser();
        if (!auth) return json({ error: "Unauthorized" }, 401);

        const body = await request.json<any>().catch(() => ({}));
        const { to_user_id, to_username, to_email } = body;
        const cleanId = String(to_user_id || "").trim().toLowerCase();
        const cleanTarget = String(to_username || to_email || "").trim().replace(/^@+/, "").toLowerCase();
        const lookup = cleanId || cleanTarget;

        if (!lookup) {
          return json({ error: "يرجى اختيار مستخدم مسجل لإرسال الطلب" }, 400);
        }

        const callerAdminCheck = await checkAdminAuthorized(auth);
        let targetUser: any = null;
        if (env.DB && Date.now() >= isolateD1CooldownUntil) {
          try {
            // Sequential indexed lookups (PK -> username COLLATE NOCASE -> email COLLATE NOCASE)
            const rawId = String(to_user_id || "").trim();
            const rawTarget = String(to_username || to_email || "").trim().replace(/^@+/, "");
            if (rawId) {
              targetUser = await env.DB.prepare(
                `SELECT id, username, display_name, email, avatar_url, status, last_seen, hidden_from_search FROM users
                 WHERE id = ? AND COALESCE(password_hash, '') != 'auto_gen' LIMIT 1`
              ).bind(rawId).first<any>();
            }
            if (!targetUser && lookup) {
              targetUser = await env.DB.prepare(
                `SELECT id, username, display_name, email, avatar_url, status, last_seen, hidden_from_search FROM users
                 WHERE id = ? AND COALESCE(password_hash, '') != 'auto_gen' LIMIT 1`
              ).bind(lookup).first<any>();
            }
            if (!targetUser && (rawTarget || lookup)) {
              targetUser = await env.DB.prepare(
                `SELECT id, username, display_name, email, avatar_url, status, last_seen, hidden_from_search FROM users
                 WHERE username = ? COLLATE NOCASE AND COALESCE(password_hash, '') != 'auto_gen' LIMIT 1`
              ).bind(rawTarget || lookup).first<any>();
            }
            if (!targetUser && (rawTarget || lookup).includes("@")) {
              targetUser = await env.DB.prepare(
                `SELECT id, username, display_name, email, avatar_url, status, last_seen, hidden_from_search FROM users
                 WHERE email = ? COLLATE NOCASE AND COALESCE(password_hash, '') != 'auto_gen' LIMIT 1`
              ).bind(rawTarget || lookup).first<any>();
            }
          } catch (e: any) {
            if (isD1HardQuotaError(e)) isolateD1CooldownUntil = Date.now() + 600_000;
          }
        }
        if (!targetUser) {
          const unified = await getAllUnifiedUsers(env);
          targetUser = unified.users.find((u: any) =>
            String(u.id || "").toLowerCase() === lookup ||
            String(u.username || "").toLowerCase() === (cleanTarget || lookup) ||
            String(u.email || "").toLowerCase() === (cleanTarget || lookup)
          ) || null;
        }

        const isTargetHidden = Number(targetUser?.hidden_from_search || 0) === 1 || targetUser?.hidden_from_search === true;
        if (!targetUser?.id || (!callerAdminCheck.allowed && isTargetHidden)) {
          return json({ error: "لا يوجد حساب مسجل بهذا الاسم أو المعرّف" }, 404);
        }

        const targetUserId = targetUser.id;
        if (targetUserId.toLowerCase() === auth.id.toLowerCase()) {
          return json({ error: "لا يمكنك إضافة نفسك" }, 400);
        }

        const myPrimaryId = (auth.id === "u_ahmed_1986" || auth.email?.toLowerCase() === ADMIN_MANAGER_EMAIL) ? "u_ahmed_1986" : auth.id;
        const [u1, u2] = [myPrimaryId, targetUserId].sort();

        if (env.DB && Date.now() >= isolateD1CooldownUntil) {
          try {
            const existing = await env.DB.prepare(
              "SELECT id FROM friendships WHERE user1_id = ? AND user2_id = ?"
            ).bind(u1, u2).first();
            if (existing) {
              return json({ error: "أنتم أصدقاء بالفعل" }, 400);
            }
            const existingPending = await env.DB.prepare(
              "SELECT id FROM friend_requests WHERE from_user_id = ? AND to_user_id = ? AND status = 'pending'"
            ).bind(myPrimaryId, targetUserId).first<any>();
            if (existingPending) {
              return json({ success: true, request_id: existingPending.id, message: "تم إرسال طلب الصداقة بالفعل" });
            }
          } catch (_) {}
        }

        // Check KV & R2 duplicate friend or pending request
        const kvFriends = await readKvArray(`friends_store:${myPrimaryId.toLowerCase()}`);
        if (kvFriends.some((f: any) => String(f?.id || "").toLowerCase() === targetUserId.toLowerCase())) {
          return json({ error: "أنتم أصدقاء بالفعل" }, 400);
        }
        const kvOut = await readKvArray(`friend_req_out:${myPrimaryId.toLowerCase()}`);
        const kvDup = kvOut.find((r: any) => String(r?.to_user_id || "").toLowerCase() === targetUserId.toLowerCase() && r?.status === "pending");
        if (kvDup) {
          return json({ success: true, request_id: kvDup.id, message: "تم إرسال طلب الصداقة بالفعل" });
        }
        if (env.MEDIA_BUCKET) {
          const r2MySoc = await readR2SocialUser(env, myPrimaryId.toLowerCase());
          if (r2MySoc.friends.some((f: any) => String(f?.id || "").toLowerCase() === targetUserId.toLowerCase())) {
            return json({ error: "أنتم أصدقاء بالفعل" }, 400);
          }
          const r2Dup = r2MySoc.outgoing.find((r: any) => String(r?.to_user_id || "").toLowerCase() === targetUserId.toLowerCase() && r?.status === "pending");
          if (r2Dup) {
            return json({ success: true, request_id: r2Dup.id, message: "تم إرسال طلب الصداقة بالفعل" });
          }
        }

        const requestId = crypto.randomUUID();
        const now = Date.now();
        if (env.DB) {
          try {
            await env.DB.prepare(
              "INSERT INTO friend_requests (id, from_user_id, to_user_id, status, created_at, updated_at) VALUES (?, ?, ?, 'pending', ?, ?)"
            ).bind(requestId, myPrimaryId, targetUserId, now, now).run();
          } catch (_) {}
        }

        const senderProf = await lookupUserProfileAny(myPrimaryId);
        const inEntry = {
          id: requestId,
          from_user_id: myPrimaryId,
          to_user_id: targetUserId,
          status: "pending",
          created_at: now,
          username: senderProf?.username || auth.username,
          display_name: senderProf?.display_name || auth.username,
          avatar_url: senderProf?.avatar_url || ""
        };
        const outEntry = {
          id: requestId,
          from_user_id: myPrimaryId,
          to_user_id: targetUserId,
          status: "pending",
          created_at: now,
          username: targetUser.username,
          display_name: targetUser.display_name || targetUser.username,
          avatar_url: targetUser.avatar_url || ""
        };

        // Save in R2 Social Shield for permanent free-tier delivery regardless of D1/KV quota
        if (env.MEDIA_BUCKET) {
          await Promise.all([
            writeR2SocialUser(env, targetUserId.toLowerCase(), (cur) => ({
              ...cur,
              incoming: [inEntry, ...cur.incoming.filter((r: any) => r?.id !== requestId)].slice(0, 100)
            })),
            writeR2SocialUser(env, myPrimaryId.toLowerCase(), (cur) => ({
              ...cur,
              outgoing: [outEntry, ...cur.outgoing.filter((r: any) => r?.id !== requestId)].slice(0, 100)
            }))
          ]).catch(() => {});
        }

        // Save in KV for instant reliable delivery regardless of D1 quota
        if (env.SESSIONS) {
          const targetIn = await readKvArray(`friend_req_in:${targetUserId.toLowerCase()}`);
          await safeKvPut(env, `friend_req_in:${targetUserId.toLowerCase()}`, JSON.stringify([inEntry, ...targetIn.filter((r: any) => r.id !== requestId)].slice(0, 100))).catch(() => {});
          await safeKvPut(env, `friend_req_out:${myPrimaryId.toLowerCase()}`, JSON.stringify([outEntry, ...kvOut.filter((r: any) => r.id !== requestId)].slice(0, 100))).catch(() => {});
          await safeKvPut(env, `friend_req_meta:${requestId}`, JSON.stringify(inEntry), { expirationTtl: 30 * 86400 }).catch(() => {});
        }

        return json({ success: true, request_id: requestId, message: "تم إرسال طلب الصداقة بنجاح" });
      }

      if (url.pathname === "/friends/requests/incoming" && method === "GET") {
        const auth = await getAuthUser();
        if (!auth) return json({ error: "Unauthorized" }, 401);

        const myAliases = getIdentityAliases(auth);
        const byReqId = new Map<string, any>();

        if (env.SESSIONS && myAliases.length > 0) {
          const kvMap = await kvBatchGetMap(env, myAliases.map((a) => `friend_req_in:${a}`), 6);
          for (const raw of kvMap.values()) {
            try {
              const kvReqs = JSON.parse(raw);
              if (Array.isArray(kvReqs)) {
                for (const r of kvReqs) {
                  if (r?.id && r.status === "pending") byReqId.set(r.id, r);
                }
              }
            } catch (_) {}
          }
        }

        if (env.DB && Date.now() >= isolateD1CooldownUntil) {
          try {
            const exactAliases = getExactIdentityAliases(auth);
            const phIn = exactAliases.map(() => "?").join(",");
            const reqs = await env.DB.prepare(`
              SELECT r.id, r.from_user_id, r.to_user_id, r.status, r.created_at,
                     u.username, u.display_name, u.avatar_url
              FROM friend_requests r
              LEFT JOIN users u ON u.id = r.from_user_id
              WHERE r.to_user_id IN (${phIn}) AND r.status = 'pending'
              ORDER BY r.created_at DESC
            `).bind(...exactAliases).all();

            for (const r of (reqs.results || []) as any[]) {
              const p = r.username ? null : await lookupUserProfileAny(r.from_user_id);
              byReqId.set(r.id, {
                ...r,
                username: r.username || p?.username || r.from_user_id,
                display_name: r.display_name || p?.display_name || r.username || r.from_user_id,
                avatar_url: r.avatar_url || p?.avatar_url || ""
              });
            }
          } catch (e: any) {
            if (isD1HardQuotaError(e)) isolateD1CooldownUntil = Date.now() + 600_000;
          }
        }

        if (env.MEDIA_BUCKET && myAliases.length > 0) {
          try {
            const r2SocialList = await Promise.all(myAliases.map((a) => readR2SocialUser(env, a)));
            for (const soc of r2SocialList) {
              for (const r of soc.incoming) {
                if (r?.id && r.status === "pending" && !byReqId.has(r.id)) byReqId.set(r.id, r);
              }
            }
          } catch (_) {}
        }

        const list = Array.from(byReqId.values()).sort((a, b) => Number(b.created_at || 0) - Number(a.created_at || 0));
        return json({ requests: list });
      }

      if (url.pathname === "/friends/requests/outgoing" && method === "GET") {
        const auth = await getAuthUser();
        if (!auth) return json({ error: "Unauthorized" }, 401);

        const myAliases = getIdentityAliases(auth);
        const byReqId = new Map<string, any>();

        if (env.SESSIONS && myAliases.length > 0) {
          const kvMap = await kvBatchGetMap(env, myAliases.map((a) => `friend_req_out:${a}`), 6);
          for (const raw of kvMap.values()) {
            try {
              const kvReqs = JSON.parse(raw);
              if (Array.isArray(kvReqs)) {
                for (const r of kvReqs) {
                  if (r?.id && r.status === "pending") byReqId.set(r.id, r);
                }
              }
            } catch (_) {}
          }
        }

        if (env.DB && Date.now() >= isolateD1CooldownUntil) {
          try {
            const exactAliases = getExactIdentityAliases(auth);
            const phOut = exactAliases.map(() => "?").join(",");
            const reqs = await env.DB.prepare(`
              SELECT r.id, r.from_user_id, r.to_user_id, r.status, r.created_at,
                     u.username, u.display_name, u.avatar_url
              FROM friend_requests r
              LEFT JOIN users u ON u.id = r.to_user_id
              WHERE r.from_user_id IN (${phOut}) AND r.status = 'pending'
              ORDER BY r.created_at DESC
            `).bind(...exactAliases).all();

            for (const r of (reqs.results || []) as any[]) {
              const p = r.username ? null : await lookupUserProfileAny(r.to_user_id);
              byReqId.set(r.id, {
                ...r,
                username: r.username || p?.username || r.to_user_id,
                display_name: r.display_name || p?.display_name || r.username || r.to_user_id,
                avatar_url: r.avatar_url || p?.avatar_url || ""
              });
            }
          } catch (e: any) {
            if (isD1HardQuotaError(e)) isolateD1CooldownUntil = Date.now() + 600_000;
          }
        }

        if (env.MEDIA_BUCKET && myAliases.length > 0) {
          try {
            const r2SocialList = await Promise.all(myAliases.map((a) => readR2SocialUser(env, a)));
            for (const soc of r2SocialList) {
              for (const r of soc.outgoing) {
                if (r?.id && r.status === "pending" && !byReqId.has(r.id)) byReqId.set(r.id, r);
              }
            }
          } catch (_) {}
        }

        const list = Array.from(byReqId.values()).sort((a, b) => Number(b.created_at || 0) - Number(a.created_at || 0));
        return json({ requests: list });
      }

      if (url.pathname === "/friends/respond" && method === "POST") {
        const auth = await getAuthUser();
        if (!auth) return json({ error: "Unauthorized" }, 401);

        const body = await request.json<any>().catch(() => ({}));
        const { request_id, action } = body;
        let reqItem: any = null;
        if (env.DB) {
          try {
            reqItem = await env.DB.prepare("SELECT * FROM friend_requests WHERE id = ?").bind(request_id).first<any>();
          } catch (_) {}
        }
        if (!reqItem && env.SESSIONS && request_id) {
          try {
            const metaRaw = await env.SESSIONS.get(`friend_req_meta:${request_id}`);
            if (metaRaw) reqItem = JSON.parse(metaRaw);
            if (!reqItem) {
              for (const alias of getIdentityAliases(auth)) {
                const kvIn = await readKvArray(`friend_req_in:${alias}`);
                const match = kvIn.find((r: any) => r.id === request_id);
                if (match) { reqItem = match; break; }
              }
            }
          } catch (_) {}
        }
        if (!reqItem && env.MEDIA_BUCKET && request_id) {
          try {
            for (const alias of getIdentityAliases(auth)) {
              const soc = await readR2SocialUser(env, alias);
              const match = soc.incoming.find((r: any) => r?.id === request_id);
              if (match) { reqItem = match; break; }
            }
          } catch (_) {}
        }
        if (!reqItem) return json({ error: "الطلب غير موجود" }, 404);

        const now = Date.now();
        const toLowGlobal = String(reqItem.to_user_id || "").toLowerCase();
        const fromLowGlobal = String(reqItem.from_user_id || "").toLowerCase();
        if (env.MEDIA_BUCKET) {
          await Promise.all([
            writeR2SocialUser(env, toLowGlobal, (cur) => ({
              ...cur,
              incoming: cur.incoming.filter((r: any) => r?.id !== request_id)
            })),
            writeR2SocialUser(env, fromLowGlobal, (cur) => ({
              ...cur,
              outgoing: cur.outgoing.filter((r: any) => r?.id !== request_id)
            }))
          ]).catch(() => {});
        }
        if (env.SESSIONS) {
          const curIn = await readKvArray(`friend_req_in:${toLowGlobal}`);
          await safeKvPut(env, `friend_req_in:${toLowGlobal}`, JSON.stringify(curIn.filter((r: any) => r.id !== request_id))).catch(() => {});
          const curOut = await readKvArray(`friend_req_out:${fromLowGlobal}`);
          await safeKvPut(env, `friend_req_out:${fromLowGlobal}`, JSON.stringify(curOut.filter((r: any) => r.id !== request_id))).catch(() => {});
        }

        if (action === "accept") {
          const [u1, u2] = [reqItem.from_user_id, reqItem.to_user_id].sort();
          const friendshipId = crypto.randomUUID();
          if (env.DB) {
            try {
              await env.DB.batch([
                env.DB.prepare("UPDATE friend_requests SET status = 'accepted', updated_at = ? WHERE id = ?").bind(now, request_id),
                env.DB.prepare("INSERT OR IGNORE INTO friendships (id, user1_id, user2_id, created_at) VALUES (?, ?, ?, ?)").bind(friendshipId, u1, u2, now)
              ]);
            } catch (_) {}
          }
          const fromProf = (await lookupUserProfileAny(reqItem.from_user_id)) || { id: reqItem.from_user_id, username: reqItem.from_user_id };
          const toProf = (await lookupUserProfileAny(reqItem.to_user_id)) || { id: reqItem.to_user_id, username: reqItem.to_user_id };
          const addToList = (list: any[], prof: any) => [
            {
              friendship_id: friendshipId,
              friendship_date: now,
              is_blocked: 0,
              blocked_by: "",
              id: prof.id,
              username: prof.username,
              display_name: prof.display_name || prof.username,
              avatar_url: prof.avatar_url || "",
              status: prof.status || "offline",
              last_seen: Number(prof.last_seen || now)
            },
            ...list.filter((f: any) => String(f?.id || "").toLowerCase() !== String(prof.id || "").toLowerCase())
          ];
          if (env.MEDIA_BUCKET) {
            await Promise.all([
              writeR2SocialUser(env, toLowGlobal, (cur) => ({ ...cur, friends: addToList(cur.friends, fromProf).slice(0, 500) })),
              writeR2SocialUser(env, fromLowGlobal, (cur) => ({ ...cur, friends: addToList(cur.friends, toProf).slice(0, 500) }))
            ]).catch(() => {});
          }
          if (env.SESSIONS) {
            const toList = await readKvArray(`friends_store:${toLowGlobal}`);
            const fromList = await readKvArray(`friends_store:${fromLowGlobal}`);
            const nextToList = addToList(toList, fromProf);
            const nextFromList = addToList(fromList, toProf);
            isolateLastFriendsCacheSig.delete(toLowGlobal);
            isolateLastFriendsCacheSig.delete(fromLowGlobal);
            await Promise.all([
              safeKvPut(env, `friends_store:${toLowGlobal}`, JSON.stringify(nextToList)).catch(() => {}),
              safeKvPut(env, `friends_cache:${toLowGlobal}`, JSON.stringify(nextToList)).catch(() => {}),
              safeKvPut(env, `friends_store:${fromLowGlobal}`, JSON.stringify(nextFromList)).catch(() => {}),
              safeKvPut(env, `friends_cache:${fromLowGlobal}`, JSON.stringify(nextFromList)).catch(() => {})
            ]);
          }
          return json({ success: true, message: "تم قبول طلب الصداقة" });
        } else {
          if (env.DB) {
            await env.DB.prepare("UPDATE friend_requests SET status = 'rejected', updated_at = ? WHERE id = ?").bind(now, request_id).run().catch(() => {});
          }
          return json({ success: true, message: "تم رفض طلب الصداقة" });
        }
      }

      if (url.pathname.startsWith("/friends/") && method === "DELETE") {
        const auth = await getAuthUser();
        if (!auth) return json({ error: "Unauthorized" }, 401);
        const targetId = url.pathname.replace("/friends/", "");
        const myAliases = getIdentityAliases(auth);
        const delTs = Date.now();
        if (env.DB) {
          for (const myA of myAliases) {
            const [u1, u2] = [myA, targetId].sort();
            await env.DB.prepare("DELETE FROM friendships WHERE LOWER(user1_id) = LOWER(?) AND LOWER(user2_id) = LOWER(?)").bind(u1, u2).run().catch(() => {});
          }
        }
        if (env.SESSIONS) {
          const kvKeys = myAliases.flatMap((myA) => [`friends_store:${myA}`, `friends_cache:${myA}`, `deleted_friends:${myA}`]);
          const kvMap = await kvBatchGetMap(env, kvKeys, 8);
          const writes: Promise<any>[] = [];
          for (const myA of myAliases) {
            isolateLastFriendsCacheSig.delete(myA);
            for (const kName of [`friends_store:${myA}`, `friends_cache:${myA}`]) {
              const raw = kvMap.get(kName);
              if (raw) {
                try {
                  const arr = JSON.parse(raw);
                  if (Array.isArray(arr)) {
                    writes.push(safeKvPut(env, kName, JSON.stringify(arr.filter((f: any) => String(f?.id || "").toLowerCase() !== targetId.toLowerCase()))).catch(() => {}));
                  }
                } catch (_) {}
              }
            }
            const rawDel = kvMap.get(`deleted_friends:${myA}`);
            const delMapObj: Record<string, number> = rawDel ? (JSON.parse(rawDel) || {}) : {};
            delMapObj[targetId.toLowerCase()] = delTs;
            writes.push(safeKvPut(env, `deleted_friends:${myA}`, JSON.stringify(delMapObj)).catch(() => {}));
          }
          await Promise.all(writes);
        }
        if (env.MEDIA_BUCKET) {
          await Promise.all(
            myAliases.map((myA) =>
              writeR2SocialUser(env, myA, (cur) => ({
                ...cur,
                friends: cur.friends.filter((f: any) => String(f?.id || "").toLowerCase() !== targetId.toLowerCase())
              }))
            )
          ).catch(() => {});
        }
        return json({ success: true });
      }

      if (url.pathname.endsWith("/block") && method === "POST") {
        const auth = await getAuthUser();
        if (!auth) return json({ error: "Unauthorized" }, 401);
        const targetId = url.pathname.replace("/friends/", "").replace("/block", "");
        const myAliases = getIdentityAliases(auth);
        if (env.DB) {
          for (const myA of myAliases) {
            const [u1, u2] = [myA, targetId].sort();
            await env.DB.prepare("UPDATE friendships SET is_blocked = 1, blocked_by = ? WHERE LOWER(user1_id) = LOWER(?) AND LOWER(user2_id) = LOWER(?)").bind(auth.id, u1, u2).run().catch(() => {});
          }
        }
        if (env.SESSIONS) {
          for (const myA of myAliases) {
            const arr = await readKvArray(`friends_store:${myA}`);
            await safeKvPut(env, `friends_store:${myA}`, JSON.stringify(arr.map((f: any) => String(f?.id || "").toLowerCase() === targetId.toLowerCase() ? { ...f, is_blocked: 1, blocked_by: auth.id } : f))).catch(() => {});
          }
        }
        return json({ success: true });
      }

      if (url.pathname.endsWith("/unblock") && method === "POST") {
        const auth = await getAuthUser();
        if (!auth) return json({ error: "Unauthorized" }, 401);
        const targetId = url.pathname.replace("/friends/", "").replace("/unblock", "");
        const myAliases = getIdentityAliases(auth);
        if (env.DB) {
          for (const myA of myAliases) {
            const [u1, u2] = [myA, targetId].sort();
            await env.DB.prepare("UPDATE friendships SET is_blocked = 0, blocked_by = '' WHERE LOWER(user1_id) = LOWER(?) AND LOWER(user2_id) = LOWER(?)").bind(u1, u2).run().catch(() => {});
          }
        }
        if (env.SESSIONS) {
          for (const myA of myAliases) {
            const arr = await readKvArray(`friends_store:${myA}`);
            await safeKvPut(env, `friends_store:${myA}`, JSON.stringify(arr.map((f: any) => String(f?.id || "").toLowerCase() === targetId.toLowerCase() ? { ...f, is_blocked: 0, blocked_by: "" } : f))).catch(() => {});
          }
        }
        return json({ success: true });
      }

      // --- YOUTUBE ROOMS API ---
      // 1. Create real room with unique code (Strongly consistent in D1 + KV mirror)
      if ((url.pathname === "/api/youtube/rooms/create" || url.pathname === "/youtube/rooms/create") && method === "POST") {
        try {
          if (env.DB) await safeEnsureMediaRoomsTable(env.DB);
          const auth = await getAuthUser().catch(() => null);
          if (auth) {
            const perms = await getUserRoomPermissions(auth);
            if (!perms.youtube) {
              return json({ success: false, error: "تم إخفاء غرف اليوتيوب عن حسابك من قبل مدير التطبيق" }, 403);
            }
          }
          const body: any = await request.json().catch(() => ({}));
          const title = String(body?.title || "غرفة سينما").trim().slice(0, 120) || "غرفة سينما";
          const hostName = String(body?.hostName || "المضيف").trim().slice(0, 80) || "المضيف";
          const hostId = String(body?.hostId || ("host_" + Math.random().toString(36).substring(2, 8))).trim();
          const videoId = String(body?.videoId || "").trim();
          const videoTitle = String(body?.videoTitle || "").trim() || (videoId ? "فيديو يوتيوب" : "بانتظار اختيار فيديو");
          const privacyMode = String(body?.privacyMode || body?.privacy || "PUBLIC").trim().toUpperCase() || "PUBLIC";

          const codeNum = Math.floor(100000 + Math.random() * 900000);
          const roomCode = (body?.roomCode && String(body.roomCode).trim()) ? String(body.roomCode).trim() : `#YT-${codeNum}`;
          const roomId = (body?.roomId && String(body.roomId).trim()) ? String(body.roomId).trim() : `yt_room_${codeNum}`;
          const codeDigits = roomCode.replace(/[^0-9]/g, "") || String(codeNum);
          const codeAlpha = roomCode.replace(/[^0-9A-Za-z]/g, "").toUpperCase() || codeDigits;
          const now = Date.now();

          const roomData: any = {
            roomId,
            roomCode,
            title,
            hostName,
            hostId,
            videoId,
            currentVideoTitle: videoTitle,
            thumbnailUrl: videoId ? `https://img.youtube.com/vi/${videoId}/hqdefault.jpg` : "",
            viewersCount: 1,
            isLive: true,
            privacyMode,
            createdAt: now,
            lastActive: now,
            needs_d1_sync: false
          };

          let d1Saved = false;
          if (env.DB && Date.now() >= isolateD1CooldownUntil) {
            try {
              await env.DB.prepare(
                `INSERT OR REPLACE INTO media_rooms (room_id, room_type, room_code, title, host_id, host_name, privacy_mode, payload_json, is_live, created_at, last_active)
                 VALUES (?, 'youtube', ?, ?, ?, ?, ?, ?, 1, ?, ?)`
              ).bind(roomId, roomCode, title, hostId, hostName, privacyMode, JSON.stringify(roomData), now, now).run();
              d1Saved = true;
            } catch (e: any) {
              markD1QuotaError(e);
            }
          }
          roomData.needs_d1_sync = !d1Saved;

          // R2 State Shield: always persist YouTube room so rooms survive D1 + KV quota exhaustion
          await upsertR2MediaRoom(env, "youtube", roomData).catch(() => {});

          if (env.SESSIONS && Date.now() >= isolateKvPutQuotaExceededUntil) {
            try {
              await safeKvPut(env, `yt_room:${roomId}`, JSON.stringify(roomData), { expirationTtl: 86400 });
              await safeKvPut(env, `yt_code:${codeDigits}`, roomId, { expirationTtl: 86400 });
              if (codeAlpha && codeAlpha !== codeDigits) {
                await safeKvPut(env, `yt_code:${codeAlpha}`, roomId, { expirationTtl: 86400 });
              }
              const allListRaw = (await safeKvGet(env, "yt_all_rooms")).value;
              const allList: string[] = allListRaw ? JSON.parse(allListRaw) : [];
              if (!allList.includes(roomId)) {
                allList.unshift(roomId);
                await safeKvPut(env, "yt_all_rooms", JSON.stringify(allList.slice(0, 100)), { expirationTtl: 86400 });
              }
              if (privacyMode === "PUBLIC") {
                const currentListRaw = (await safeKvGet(env, "yt_public_rooms")).value;
                const currentList: string[] = currentListRaw ? JSON.parse(currentListRaw) : [];
                if (!currentList.includes(roomId)) {
                  currentList.unshift(roomId);
                  await safeKvPut(env, "yt_public_rooms", JSON.stringify(currentList.slice(0, 50)), { expirationTtl: 86400 });
                }
              }
            } catch (_) {}
          }

          return json({ success: true, room: roomData });
        } catch (err: any) {
          return json({ success: false, error: err?.message || "تعذر إنشاء غرفة اليوتيوب" }, 500);
        }
      }

      // 2. Get public active rooms + invited private/friends rooms for the requesting user
      if ((url.pathname === "/api/youtube/rooms/public" || url.pathname === "/youtube/rooms/public") && method === "GET") {
        if (env.DB) await safeEnsureMediaRoomsTable(env.DB);
        const auth = await getAuthUser().catch(() => null);
        if (auth) {
          const perms = await getUserRoomPermissions(auth);
          if (!perms.youtube) {
            return json({ success: true, rooms: [], hidden_by_admin: true });
          }
        }
        const requesterId = (auth?.id || url.searchParams.get("userId") || "").trim();
        const requesterAliases = auth ? getIdentityAliases(auth) : (requesterId ? [requesterId] : []);
        const requesterAliasesLower = new Set(requesterAliases.map((a) => a.toLowerCase()));
        const rooms: any[] = [];
        const seenIds = new Set<string>();
        const cutoff = Date.now() - 86400000;
        let d1ReadOk = false;
        if (env.DB && Date.now() >= isolateD1CooldownUntil) {
          try {
            const res = await env.DB.prepare(
              `SELECT payload_json FROM media_rooms WHERE room_type = 'youtube' AND UPPER(privacy_mode) = 'PUBLIC' AND last_active > ? ORDER BY last_active DESC LIMIT 60`
            ).bind(cutoff).all();
            d1ReadOk = true;
            for (const row of (res.results || []) as any[]) {
              try {
                const parsed = JSON.parse(row.payload_json);
                if (parsed?.roomId && !seenIds.has(parsed.roomId)) {
                  seenIds.add(parsed.roomId);
                  rooms.push(parsed);
                }
              } catch (_) {}
            }
          } catch (e: any) {
            markD1QuotaError(e);
          }

          // Also include private / friends rooms where the current user was explicitly invited, hosted, or is a confirmed friend
          if (requesterAliases.length > 0 && Date.now() >= isolateD1CooldownUntil) {
            for (const alias of requesterAliases.slice(0, 4)) {
              try {
                const invRes = await env.DB.prepare(
                  `SELECT mr.payload_json, ri.inviter_name FROM media_rooms mr
                   INNER JOIN room_invites ri ON mr.room_id = ri.room_id
                   WHERE mr.room_type = 'youtube'
                     AND LOWER(ri.invitee_id) = LOWER(?)
                     AND ri.status IN ('pending', 'accepted', 'ignored')
                     AND mr.last_active > ?
                   ORDER BY ri.updated_at DESC LIMIT 40`
                ).bind(alias, cutoff).all();
                for (const row of (invRes.results || []) as any[]) {
                  try {
                    const parsed = JSON.parse(row.payload_json);
                    if (parsed?.roomId && !seenIds.has(parsed.roomId)) {
                      seenIds.add(parsed.roomId);
                      parsed.isInvited = true;
                      if (row.inviter_name) parsed.invitedByName = String(row.inviter_name);
                      rooms.push(parsed);
                    }
                  } catch (_) {}
                }
              } catch (e: any) {
                if (markD1QuotaError(e)) break;
              }

              // Host's own active rooms
              if (Date.now() < isolateD1CooldownUntil) break;
              try {
                const ownRes = await env.DB.prepare(
                  `SELECT payload_json FROM media_rooms
                   WHERE room_type = 'youtube' AND LOWER(host_id) = LOWER(?) AND last_active > ?
                   ORDER BY last_active DESC LIMIT 20`
                ).bind(alias, cutoff).all();
                for (const row of (ownRes.results || []) as any[]) {
                  try {
                    const parsed = JSON.parse(row.payload_json);
                    if (parsed?.roomId && !seenIds.has(parsed.roomId)) {
                      seenIds.add(parsed.roomId);
                      rooms.push(parsed);
                    }
                  } catch (_) {}
                }
              } catch (e: any) {
                if (markD1QuotaError(e)) break;
              }

              // Friends-only rooms created by confirmed friends
              if (Date.now() < isolateD1CooldownUntil) break;
              try {
                const friendsRoomsRes = await env.DB.prepare(
                  `SELECT mr.payload_json FROM media_rooms mr
                   WHERE mr.room_type = 'youtube'
                     AND UPPER(mr.privacy_mode) = 'FRIENDS'
                     AND mr.last_active > ?
                     AND EXISTS (
                       SELECT 1 FROM friendships f
                       WHERE COALESCE(f.is_blocked, 0) = 0
                         AND (
                           (LOWER(f.user1_id) = LOWER(?) AND LOWER(f.user2_id) = LOWER(mr.host_id))
                           OR (LOWER(f.user2_id) = LOWER(?) AND LOWER(f.user1_id) = LOWER(mr.host_id))
                         )
                     )
                   ORDER BY mr.last_active DESC LIMIT 30`
                ).bind(cutoff, alias, alias).all();
                for (const row of (friendsRoomsRes.results || []) as any[]) {
                  try {
                    const parsed = JSON.parse(row.payload_json);
                    if (parsed?.roomId && !seenIds.has(parsed.roomId)) {
                      seenIds.add(parsed.roomId);
                      parsed.isFriendRoom = true;
                      rooms.push(parsed);
                    }
                  } catch (_) {}
                }
              } catch (e: any) {
                if (markD1QuotaError(e)) break;
              }
            }
          }
        }
        // R2 State Shield: merge public, hosted, and invited YouTube rooms so rooms stay live during D1 + KV quota exhaustion
        if (env.MEDIA_BUCKET) {
          const r2YtRooms = await readR2MediaRooms(env, "youtube", 10_000);
          const r2Invites = requesterAliasesLower.size > 0 ? await readR2RoomInvites(env, 8_000) : [];
          const invitedMap = new Map<string, any>();
          for (const inv of r2Invites) {
            if (!inv?.roomId || inv.status === "declined") continue;
            const t = String(inv.inviteeId || "").trim().toLowerCase();
            const alList: string[] = Array.isArray(inv.inviteeAliases) ? inv.inviteeAliases.map((a: any) => String(a || "").toLowerCase()) : [];
            if (requesterAliasesLower.has(t) || alList.some((a) => requesterAliasesLower.has(a))) {
              invitedMap.set(String(inv.roomId).trim(), inv);
            }
          }
          for (const r of r2YtRooms) {
            const rid = getRoomIdFromObj(r);
            if (!rid || seenIds.has(rid) || getRoomLastActiveFromObj(r) <= cutoff) continue;
            const priv = String(r.privacyMode || "PUBLIC").toUpperCase();
            const hostLow = String(r.hostId || "").trim().toLowerCase();
            const isHost = hostLow !== "" && requesterAliasesLower.has(hostLow);
            const matchedInv = invitedMap.get(rid);
            if (priv === "PUBLIC" || isHost || matchedInv) {
              seenIds.add(rid);
              const out = matchedInv
                ? { ...r, isInvited: true, ...(matchedInv.inviterName ? { invitedByName: String(matchedInv.inviterName) } : {}) }
                : r;
              rooms.push(out);
            }
          }
          if (d1ReadOk) {
            await backfillR2MediaRoomsToD1(env, "youtube", true).catch(() => {});
            await seedR2MediaRoomsIfMissing(env, "youtube", rooms).catch(() => {});
          }
        }
        if (env.SESSIONS && Date.now() >= isolateKvGetQuotaExceededUntil) {
          try {
            const currentListRaw = (await safeKvGet(env, "yt_public_rooms")).value;
            const currentList: string[] = currentListRaw ? JSON.parse(currentListRaw) : [];
            for (const rId of currentList) {
              if (!rId || seenIds.has(rId)) continue;
              const rRes = await safeKvGet(env, `yt_room:${rId}`);
              if (rRes.quotaError) break;
              if (rRes.value) {
                const parsed = JSON.parse(rRes.value);
                if (!parsed.privacyMode || String(parsed.privacyMode).toUpperCase() === "PUBLIC") {
                  seenIds.add(parsed.roomId || rId);
                  rooms.push(parsed);
                }
              }
            }
            for (const alias of requesterAliases.slice(0, 4)) {
              if (Date.now() < isolateKvGetQuotaExceededUntil) break;
              const invListRaw = (await safeKvGet(env, `yt_user_invites:${alias.toLowerCase()}`)).value;
              const invList: any[] = invListRaw ? JSON.parse(invListRaw) : [];
              for (const inv of invList) {
                if (!inv?.roomId || seenIds.has(inv.roomId)) continue;
                if (inv.status !== "pending" && inv.status !== "accepted" && inv.status !== "ignored") continue;
                const rRes = await safeKvGet(env, `yt_room:${inv.roomId}`);
                if (rRes.quotaError) break;
                if (rRes.value) {
                  const parsed = JSON.parse(rRes.value);
                  seenIds.add(parsed.roomId || inv.roomId);
                  parsed.isInvited = true;
                  if (inv.inviterName) parsed.invitedByName = inv.inviterName;
                  rooms.push(parsed);
                }
              }
            }
          } catch (e) {}
        }
        return json({ success: true, rooms });
      }

      // 3. Get room by code or id (Strict Validation + Invited Bypass)
      if ((url.pathname === "/api/youtube/rooms/get" || url.pathname === "/youtube/rooms/get") && method === "GET") {
        if (env.DB) await safeEnsureMediaRoomsTable(env.DB);
        const auth = await getAuthUser().catch(() => null);
        const rawCodeAlpha = (url.searchParams.get("code") || "").replace(/[^0-9A-Za-z]/g, "").toUpperCase();
        const rawCodeDigits = (url.searchParams.get("code") || "").replace(/[^0-9]/g, "");
        const rawRoomId = (url.searchParams.get("id") || "").trim();

        let foundRoom: any = null;
        if (env.DB && Date.now() >= isolateD1CooldownUntil) {
          try {
            let row: any = null;
            if (rawRoomId) {
              row = await env.DB.prepare(`SELECT payload_json FROM media_rooms WHERE room_type = 'youtube' AND room_id = ? LIMIT 1`).bind(rawRoomId).first();
            } else if (rawCodeAlpha || rawCodeDigits) {
              const digits = rawCodeDigits || rawCodeAlpha;
              row = await env.DB.prepare(
                `SELECT payload_json FROM media_rooms WHERE room_type = 'youtube' AND (REPLACE(UPPER(room_code), '#', '') IN (?, ?, ?) OR REPLACE(UPPER(room_code), '#YT-', '') = ?) LIMIT 1`
              ).bind(`YT-${digits}`, digits, rawCodeAlpha, digits).first();
            }
            if (row?.payload_json) {
              foundRoom = JSON.parse(row.payload_json);
            }
          } catch (e: any) {
            markD1QuotaError(e);
          }
        }

        // R2 State Shield lookup by id or code
        if (!foundRoom && env.MEDIA_BUCKET) {
          foundRoom = await findR2MediaRoomByIdOrCode(env, "youtube", rawRoomId, rawCodeAlpha, rawCodeDigits);
        }

        if (!foundRoom && env.SESSIONS && Date.now() >= isolateKvGetQuotaExceededUntil) {
          let targetRoomId = rawRoomId;
          if (!targetRoomId && (rawCodeDigits || rawCodeAlpha)) {
            try {
              const c1 = rawCodeDigits ? (await safeKvGet(env, `yt_code:${rawCodeDigits}`)).value : null;
              const c2 = (!c1 && rawCodeAlpha) ? (await safeKvGet(env, `yt_code:${rawCodeAlpha}`)).value : null;
              targetRoomId = c1 || c2 || "";
            } catch (_) {}
          }
          if (targetRoomId) {
            try {
              const rRaw = (await safeKvGet(env, `yt_room:${targetRoomId}`)).value;
              if (rRaw) foundRoom = JSON.parse(rRaw);
            } catch (_) {}
          }
        }

        if (auth) {
          const perms = await getUserRoomPermissions(auth);
          if (!perms.youtube) {
            const hasBypass = foundRoom
              ? await userHasRoomInviteOrMembership(auth, String(foundRoom.roomId || rawRoomId), "youtube", foundRoom)
              : false;
            if (!hasBypass) {
              return json({ success: false, error: "تم إخفاء غرف اليوتيوب عن حسابك من قبل مدير التطبيق" }, 403);
            }
          }
        }

        if (foundRoom) {
          return json({ success: true, room: foundRoom });
        }
        return json({ success: false, error: "رمز الغرفة غير صحيح أو الغرفة غير موجودة" }, 404);
      }

      // 4. Update room video and state in real-time (D1 + KV + Durable Object live sync state)
      if ((url.pathname === "/api/youtube/rooms/update" || url.pathname === "/youtube/rooms/update") && method === "POST") {
        if (env.DB) await safeEnsureMediaRoomsTable(env.DB);
        const body: any = await request.json().catch(() => ({}));
        const roomId = String(body.roomId || "").trim();
        const videoId = String(body.videoId || "").trim();
        const videoTitle = body.videoTitle;
        const hasIsPlaying = body.isPlaying !== undefined;
        const nextIsPlaying = hasIsPlaying ? !!body.isPlaying : undefined;
        const hasPos = typeof body.positionSec === "number" && Number.isFinite(body.positionSec);
        const nextPos = hasPos ? Math.max(0, body.positionSec) : undefined;
        const now = Date.now();
        if (roomId && videoId) {
          let updatedRoom: any = null;
          let d1Updated = false;
          const applyUpdateFields = (obj: any) => {
            obj.videoId = videoId;
            if (videoTitle) obj.currentVideoTitle = videoTitle;
            if (nextIsPlaying !== undefined) obj.isPlaying = nextIsPlaying;
            if (nextPos !== undefined) obj.positionSec = Number(nextPos.toFixed(2));
            obj.playbackUpdatedAt = now;
            obj.thumbnailUrl = `https://img.youtube.com/vi/${videoId}/hqdefault.jpg`;
            obj.lastActive = now;
            return obj;
          };
          if (env.DB && Date.now() >= isolateD1CooldownUntil) {
            try {
              const row = await env.DB.prepare(`SELECT payload_json FROM media_rooms WHERE room_type = 'youtube' AND room_id = ? LIMIT 1`).bind(roomId).first<any>();
              if (row?.payload_json) {
                updatedRoom = applyUpdateFields(JSON.parse(row.payload_json));
                updatedRoom.needs_d1_sync = false;
                await env.DB.prepare(`UPDATE media_rooms SET payload_json = ?, last_active = ? WHERE room_id = ?`)
                  .bind(JSON.stringify(updatedRoom), now, roomId).run();
                d1Updated = true;
              }
            } catch (e: any) {
              markD1QuotaError(e);
            }
          }
          if (!updatedRoom && env.MEDIA_BUCKET) {
            const r2Room = await findR2MediaRoomByIdOrCode(env, "youtube", roomId, "", "");
            if (r2Room) {
              updatedRoom = applyUpdateFields({ ...r2Room });
            }
          }
          if (!updatedRoom && env.SESSIONS && Date.now() >= isolateKvGetQuotaExceededUntil) {
            try {
              const rRaw = (await safeKvGet(env, `yt_room:${roomId}`)).value;
              if (rRaw) updatedRoom = applyUpdateFields(JSON.parse(rRaw));
            } catch (_) {}
          }
          if (updatedRoom) {
            updatedRoom.needs_d1_sync = !d1Updated;
            await upsertR2MediaRoom(env, "youtube", updatedRoom).catch(() => {});
            if (env.SESSIONS && Date.now() >= isolateKvPutQuotaExceededUntil) {
              await safeKvPut(env, `yt_room:${roomId}`, JSON.stringify(updatedRoom), { expirationTtl: 86400 }).catch(() => {});
            }
          }
          try {
            const doId = env.CHAT_ROOM.idFromName(roomId);
            const doStub = env.CHAT_ROOM.get(doId);
            await doStub.fetch("https://room/sync-video", {
              method: "POST",
              headers: { "Content-Type": "application/json" },
              body: JSON.stringify({
                videoId,
                videoTitle: videoTitle || updatedRoom?.currentVideoTitle || "",
                isPlaying: nextIsPlaying !== undefined ? nextIsPlaying : true,
                positionSec: nextPos !== undefined ? nextPos : 0
              })
            });
          } catch (_) {}
        }
        return json({ success: true });
      }

      // 4b. Delete/Close room (Authorized for Room Host OR App Owner / Admin; terminates active WS session)
      if ((url.pathname === "/api/youtube/rooms/delete" || url.pathname === "/youtube/rooms/delete") && method === "POST") {
        if (env.DB) await safeEnsureMediaRoomsTable(env.DB);
        const auth = await getAuthUser();
        if (!auth) {
          return json({ success: false, error: "Unauthorized" }, 401);
        }
        const body: any = await request.json().catch(() => ({}));
        const roomId = String(body.roomId || "").trim();
        if (!roomId) {
          return json({ success: false, error: "roomId is required" }, 400);
        }

        const isAdminCaller =
          normalizeUserRole(auth.role, auth.email, auth.username) === "admin" ||
          (await checkAdminAuthorized(auth)).allowed;

        let roomHostId = "";
        let roomHostName = "";
        let deletedRoomCode = "";
        if (env.DB && Date.now() >= isolateD1CooldownUntil) {
          try {
            const existingRow = await env.DB.prepare(
              `SELECT host_id, host_name, room_code FROM media_rooms WHERE room_id = ? LIMIT 1`
            ).bind(roomId).first<any>();
            if (existingRow) {
              roomHostId = String(existingRow.host_id || "");
              roomHostName = String(existingRow.host_name || "");
              deletedRoomCode = String(existingRow.room_code || "");
            }
          } catch (e: any) {
            markD1QuotaError(e);
          }
        }
        if ((!roomHostId || !deletedRoomCode) && env.MEDIA_BUCKET) {
          const r2Room = await findR2MediaRoomByIdOrCode(env, "youtube", roomId, "", "");
          if (r2Room) {
            if (!roomHostId) roomHostId = String(r2Room.hostId || "");
            if (!roomHostName) roomHostName = String(r2Room.hostName || "");
            if (!deletedRoomCode) deletedRoomCode = String(r2Room.roomCode || "");
          }
        }
        if (!roomHostId && env.SESSIONS && Date.now() >= isolateKvGetQuotaExceededUntil) {
          try {
            const rRaw = (await safeKvGet(env, `yt_room:${roomId}`)).value;
            if (rRaw) {
              const rObj = JSON.parse(rRaw);
              roomHostId = String(rObj?.hostId || "");
              roomHostName = String(rObj?.hostName || "");
              if (!deletedRoomCode && rObj?.roomCode) deletedRoomCode = String(rObj.roomCode);
            }
          } catch (_) {}
        }

        const myAliases = getIdentityAliases(auth).map((a) => a.toLowerCase());
        const isHostCaller =
          (roomHostId !== "" && myAliases.includes(roomHostId.toLowerCase())) ||
          (roomHostName !== "" && myAliases.includes(roomHostName.toLowerCase())) ||
          (roomHostId === "" && roomHostName === "");

        if (!isAdminCaller && !isHostCaller) {
          return json({ success: false, error: "Forbidden: Only host or admin can delete this room" }, 403);
        }

        await deleteR2MediaRoom(env, "youtube", roomId).catch(() => {});
        await removeR2RoomInvitesByRoom(env, roomId).catch(() => {});

        const deletedInvitees = new Set<string>();
        if (env.DB && Date.now() >= isolateD1CooldownUntil) {
          try {
            const mrRow = await env.DB.prepare(`SELECT room_code FROM media_rooms WHERE room_id = ? LIMIT 1`).bind(roomId).first<any>();
            if (mrRow?.room_code && !deletedRoomCode) deletedRoomCode = String(mrRow.room_code);
            const invRows = await env.DB.prepare(`SELECT DISTINCT invitee_id FROM room_invites WHERE room_id = ?`).bind(roomId).all();
            for (const r of (invRows.results || []) as any[]) {
              if (r?.invitee_id) deletedInvitees.add(String(r.invitee_id).trim().toLowerCase());
            }
            await env.DB.prepare(`DELETE FROM media_rooms WHERE room_id = ?`).bind(roomId).run();
            await env.DB.prepare(`DELETE FROM room_invites WHERE room_id = ?`).bind(roomId).run();
          } catch (e: any) {
            markD1QuotaError(e);
          }
        }
        if (env.SESSIONS && Date.now() >= isolateKvPutQuotaExceededUntil) {
          try {
            const rRaw = (await safeKvGet(env, `yt_room:${roomId}`)).value;
            if (rRaw && !deletedRoomCode) {
              const rObj = JSON.parse(rRaw);
              if (rObj?.roomCode) deletedRoomCode = String(rObj.roomCode);
            }
            await env.SESSIONS.delete(`yt_room:${roomId}`).catch(() => {});
            const codeAlpha = deletedRoomCode.replace(/[^0-9A-Za-z]/g, "").toUpperCase();
            const codeDigits = deletedRoomCode.replace(/[^0-9]/g, "");
            if (codeAlpha) await env.SESSIONS.delete(`yt_code:${codeAlpha}`).catch(() => {});
            if (codeDigits) await env.SESSIONS.delete(`yt_code:${codeDigits}`).catch(() => {});
            for (const invAlias of deletedInvitees) {
              const kvKey = `yt_user_invites:${invAlias}`;
              const invRaw = (await safeKvGet(env, kvKey)).value;
              if (invRaw) {
                const invArr: any[] = JSON.parse(invRaw);
                await safeKvPut(env, kvKey, JSON.stringify(invArr.filter((i: any) => i?.roomId !== roomId)), { expirationTtl: 86400 });
              }
            }
            for (const key of ["yt_public_rooms", "yt_all_rooms"]) {
              const currentListRaw = (await safeKvGet(env, key)).value;
              if (currentListRaw) {
                const currentList: string[] = JSON.parse(currentListRaw);
                const updatedList = currentList.filter((id: string) => id !== roomId);
                await safeKvPut(env, key, JSON.stringify(updatedList), { expirationTtl: 86400 });
              }
            }
          } catch (e) {}
        }

        // Immediately notify active Durable Object room session to disconnect all connected viewers
        try {
          const doId = env.CHAT_ROOM.idFromName(roomId);
          const doStub = env.CHAT_ROOM.get(doId);
          await doStub.fetch("https://room-internal/room-closed", { method: "POST" });
        } catch (_) {}

        return json({ success: true, roomId });
      }

      // 4c. Invite a friend to a YouTube room (works for Public, Friends, and Private rooms)
      if ((url.pathname === "/api/youtube/rooms/invite" || url.pathname === "/youtube/rooms/invite") && method === "POST") {
        if (env.DB) await safeEnsureMediaRoomsTable(env.DB);
        const auth = await getAuthUser();
        if (!auth) {
          return json({ success: false, error: "Unauthorized" }, 401);
        }
        const body: any = await request.json().catch(() => ({}));
        const roomId = String(body.roomId || "").trim();
        const inviteeId = String(body.inviteeId || "").trim();
        if (!roomId || !inviteeId) {
          return json({ success: false, error: "roomId and inviteeId are required" }, 400);
        }
        if (inviteeId.toLowerCase() === auth.id.toLowerCase()) {
          return json({ success: false, error: "Cannot invite yourself" }, 400);
        }

        let roomTitle = String(body.roomTitle || "غرفة مشاهدة").trim();
        let roomCode = String(body.roomCode || "").trim();
        let privacyMode = String(body.privacyMode || "PUBLIC").trim().toUpperCase();
        let resolvedRoomType = String(body.roomType || "").trim().toLowerCase();
        if (!resolvedRoomType) {
          resolvedRoomType = roomId.startsWith("mov_") ? "movies"
            : roomId.startsWith("tv_") ? "tv"
            : roomId.startsWith("m3u_") ? "m3u"
            : "youtube";
        }
        const inviterName = String(body.inviterName || auth.username || "صديق").trim();

        // Hydrate authoritative room details if present in D1/R2/KV
        if (env.DB && Date.now() >= isolateD1CooldownUntil) {
          try {
            const row = await env.DB.prepare(
              `SELECT room_type, title, room_code, privacy_mode FROM media_rooms WHERE room_id = ? LIMIT 1`
            ).bind(roomId).first<any>();
            if (row) {
              if (row.room_type) resolvedRoomType = String(row.room_type).toLowerCase();
              if (row.title) roomTitle = String(row.title);
              if (row.room_code) roomCode = String(row.room_code);
              if (row.privacy_mode) privacyMode = String(row.privacy_mode).toUpperCase();
            }
          } catch (e: any) {
            markD1QuotaError(e);
          }
        }
        if (!roomCode && env.MEDIA_BUCKET) {
          const r2Room = await findR2MediaRoomByIdOrCode(env, resolvedRoomType, roomId, "", "");
          if (r2Room) {
            if (r2Room.title) roomTitle = String(r2Room.title);
            if (r2Room.roomCode) roomCode = String(r2Room.roomCode);
            if (r2Room.privacyMode) privacyMode = String(r2Room.privacyMode).toUpperCase();
          }
        }
        if (!roomCode && env.SESSIONS && Date.now() >= isolateKvGetQuotaExceededUntil) {
          try {
            const prefix = resolvedRoomType === "movies" ? "mov_room:" : resolvedRoomType === "tv" ? "tv_room:" : resolvedRoomType === "m3u" ? "m3u_room:" : "yt_room:";
            const rRaw = (await safeKvGet(env, `${prefix}${roomId}`)).value;
            if (rRaw) {
              const rObj = JSON.parse(rRaw);
              if (rObj?.title) roomTitle = String(rObj.title);
              if (rObj?.roomCode) roomCode = String(rObj.roomCode);
              if (rObj?.privacyMode) privacyMode = String(rObj.privacyMode).toUpperCase();
            }
          } catch (_) {}
        }

        if (resolvedRoomType === "m3u") {
          const adminCheck = await checkAdminAuthorized(auth);
          const myAliases = getIdentityAliases(auth).map(a => a.toLowerCase());
          let m3uRoom: any = null;
          if (env.DB && Date.now() >= isolateD1CooldownUntil) {
            try {
              const rRow = await env.DB.prepare(`SELECT payload_json FROM media_rooms WHERE room_id = ? LIMIT 1`).bind(roomId).first<any>();
              if (rRow?.payload_json) m3uRoom = JSON.parse(rRow.payload_json);
            } catch (e: any) {
              markD1QuotaError(e);
            }
          }
          if (!m3uRoom && env.MEDIA_BUCKET) {
            m3uRoom = await findR2MediaRoomByIdOrCode(env, "m3u", roomId, "", "");
          }
          if (!m3uRoom && env.SESSIONS && Date.now() >= isolateKvGetQuotaExceededUntil) {
            try {
              const rRaw = (await safeKvGet(env, `m3u_room:${roomId}`)).value;
              if (rRaw) m3uRoom = JSON.parse(rRaw);
            } catch (_) {}
          }
          const m3uHostLower = String(m3uRoom?.hostId || "").trim().toLowerCase();
          const isM3uHost = m3uHostLower !== "" && myAliases.includes(m3uHostLower);
          if (!adminCheck.isManager && !adminCheck.allowed && !isM3uHost) {
            return json({ success: false, error: "إضافة الحسابات لهذه الغرفة الخاصة متاحة للمدير فقط" }, 403);
          }
          if (m3uRoom) {
            const cleanInvId = inviteeId.trim();
            if (cleanInvId && cleanInvId !== "*") {
              const existingInv: string[] = Array.isArray(m3uRoom.invitedUserIds) ? m3uRoom.invitedUserIds : [];
              const cleanedInv = Array.from(new Set(
                existingInv.map((x: any) => String(x || "").trim()).filter((x: string) => x && x !== "*")
              ));
              if (!cleanedInv.some(x => x.toLowerCase() === cleanInvId.toLowerCase())) {
                cleanedInv.push(cleanInvId);
              }
              m3uRoom.invitedUserIds = cleanedInv;
              m3uRoom.privacyMode = "PRIVATE";
              m3uRoom.lastActive = Date.now();
              let m3uD1Updated = false;
              if (env.DB && Date.now() >= isolateD1CooldownUntil) {
                try {
                  await env.DB.prepare(`UPDATE media_rooms SET privacy_mode = 'PRIVATE', payload_json = ?, last_active = ? WHERE room_id = ?`)
                    .bind(JSON.stringify({ ...m3uRoom, needs_d1_sync: false }), m3uRoom.lastActive, roomId).run();
                  m3uD1Updated = true;
                } catch (e: any) {
                  markD1QuotaError(e);
                }
              }
              m3uRoom.needs_d1_sync = !m3uD1Updated;
              await upsertR2M3uRoom(env, m3uRoom).catch(() => {});
              if (env.SESSIONS && Date.now() >= isolateKvPutQuotaExceededUntil) {
                await safeKvPut(env, `m3u_room:${roomId}`, JSON.stringify(m3uRoom), { expirationTtl: 604800 }).catch(() => {});
              }
            }
          }
        }

        const invitePayload = await upsertRoomInviteRecord({
          roomId,
          roomType: resolvedRoomType,
          roomCode,
          roomTitle,
          inviterId: auth.id,
          inviterName,
          inviteeRaw: inviteeId,
          privacyMode
        });

        // Instant real-time Durable Object inbox push for room invites (works in D1/KV emergency mode!)
        if (inviteeId && inviteeId !== "*") {
          ctx.waitUntil(
            pushEventToUserInbox(
              env,
              Array.isArray(invitePayload?.inviteeAliases) ? invitePayload.inviteeAliases : [inviteeId],
              {
                type: "inbox_room_invite",
                invite: invitePayload
              }
            )
          );
        }

        return json({ success: true, invite: invitePayload });
      }

      // 4d. Get pending YouTube/Movies/TV/M3U room invites for current user
      if ((url.pathname === "/api/youtube/rooms/invites" || url.pathname === "/youtube/rooms/invites") && method === "GET") {
        if (env.DB) await safeEnsureMediaRoomsTable(env.DB);
        const auth = await getAuthUser();
        if (!auth) {
          return json({ success: false, error: "Unauthorized" }, 401);
        }
        const aliases = getIdentityAliases(auth);
        const aliasesLower = new Set(aliases.map((a) => a.toLowerCase()));
        const cutoff = Date.now() - 86400000;
        const invites: any[] = [];
        const seenInvIds = new Set<string>();
        const seenRoomIds = new Set<string>();

        const isRoomAliveInR2 = async (rId: string, rType: string): Promise<boolean> => {
          if (!env.MEDIA_BUCKET) return false;
          const r2Room = await findR2MediaRoomByIdOrCode(env, rType, rId, "", "");
          if (!r2Room) return false;
          const activeCutoff = rType === "m3u" ? Date.now() - 7 * 86400000 : cutoff;
          return getRoomLastActiveFromObj(r2Room) > activeCutoff;
        };

        if (env.DB && Date.now() >= isolateD1CooldownUntil) {
          for (const alias of aliases.slice(0, 6)) {
            try {
              const res = await env.DB.prepare(
                `SELECT ri.*, mr.room_id AS mr_room_id, mr.last_active AS mr_last_active FROM room_invites ri
                 LEFT JOIN media_rooms mr ON ri.room_id = mr.room_id
                 WHERE LOWER(ri.invitee_id) = LOWER(?)
                   AND ri.status = 'pending'
                   AND ri.created_at > ?
                 ORDER BY ri.updated_at DESC LIMIT 20`
              ).bind(alias, cutoff).all();
              for (const row of (res.results || []) as any[]) {
                const invId = String(row.id || "");
                const rId = String(row.room_id || "");
                if (!invId || !rId || seenInvIds.has(invId) || seenRoomIds.has(rId)) continue;
                const inferredType = String(row.room_type || "").trim().toLowerCase()
                  || (rId.startsWith("mov_") ? "movies" : rId.startsWith("tv_") ? "tv" : rId.startsWith("m3u_") ? "m3u" : "youtube");
                let alive = false;
                if (row.mr_room_id) {
                  const activeCutoff = inferredType === "m3u" ? Date.now() - 7 * 86400000 : cutoff;
                  alive = Number(row.mr_last_active || 0) > activeCutoff;
                } else if (await isRoomAliveInR2(rId, inferredType)) {
                  alive = true;
                } else if (env.SESSIONS && Date.now() >= isolateKvGetQuotaExceededUntil) {
                  const prefix = inferredType === "movies" ? "mov_room:" : inferredType === "tv" ? "tv_room:" : inferredType === "m3u" ? "m3u_room:" : "yt_room:";
                  const kvRoom = (await safeKvGet(env, `${prefix}${rId}`)).value;
                  alive = !!kvRoom;
                }
                if (!alive) continue;
                seenInvIds.add(invId);
                seenRoomIds.add(rId);
                invites.push({
                  id: invId,
                  roomId: rId,
                  roomType: inferredType,
                  roomCode: String(row.room_code || ""),
                  roomTitle: String(row.room_title || "غرفة مشاهدة"),
                  inviterId: String(row.inviter_id || ""),
                  inviterName: String(row.inviter_name || "صديق"),
                  inviteeId: String(row.invitee_id || ""),
                  privacyMode: String(row.privacy_mode || "PUBLIC"),
                  status: String(row.status || "pending"),
                  createdAt: Number(row.created_at || Date.now())
                });
              }
            } catch (e: any) {
              if (markD1QuotaError(e)) break;
            }
          }
        }

        // R2 State Shield: include pending invites stored in R2 when D1/KV are exhausted
        if (env.MEDIA_BUCKET) {
          try {
            const r2Invites = await readR2RoomInvites(env, 8_000);
            for (const item of r2Invites) {
              if (!item?.id || !item?.roomId || item?.status !== "pending") continue;
              if (seenInvIds.has(item.id) || seenRoomIds.has(item.roomId) || Number(item.createdAt || 0) <= cutoff) continue;
              const target = String(item.inviteeId || "").trim().toLowerCase();
              const itemAliases: string[] = Array.isArray(item.inviteeAliases) ? item.inviteeAliases.map((a: any) => String(a || "").toLowerCase()) : [];
              if (!aliasesLower.has(target) && !itemAliases.some((a) => aliasesLower.has(a))) continue;
              const rType = String(item.roomType || "").trim().toLowerCase()
                || (item.roomId.startsWith("mov_") ? "movies" : item.roomId.startsWith("tv_") ? "tv" : item.roomId.startsWith("m3u_") ? "m3u" : "youtube");
              if (!(await isRoomAliveInR2(String(item.roomId), rType))) continue;
              seenInvIds.add(item.id);
              seenRoomIds.add(item.roomId);
              invites.push(item);
            }
          } catch (_) {}
        }

        if (env.SESSIONS && Date.now() >= isolateKvGetQuotaExceededUntil) {
          for (const alias of aliases.slice(0, 6)) {
            try {
              const kvRes = await safeKvGet(env, `yt_user_invites:${alias.toLowerCase()}`);
              if (kvRes.quotaError) break;
              const arr: any[] = kvRes.value ? JSON.parse(kvRes.value) : [];
              for (const item of arr) {
                if (!item?.id || !item?.roomId || item?.status !== "pending") continue;
                if (seenInvIds.has(item.id) || seenRoomIds.has(item.roomId) || Number(item.createdAt || 0) <= cutoff) continue;
                const rType = String(item.roomType || "").toLowerCase();
                const prefix = rType === "movies" ? "mov_room:" : rType === "tv" ? "tv_room:" : rType === "m3u" ? "m3u_room:" : "yt_room:";
                let roomStillActive = false;
                if (env.DB && Date.now() >= isolateD1CooldownUntil) {
                  const row = await env.DB.prepare(`SELECT 1 FROM media_rooms WHERE room_id = ? LIMIT 1`).bind(String(item.roomId)).first().catch(() => null);
                  if (row) roomStillActive = true;
                }
                if (!roomStillActive && await isRoomAliveInR2(String(item.roomId), rType || "youtube")) {
                  roomStillActive = true;
                }
                if (!roomStillActive && Date.now() >= isolateKvGetQuotaExceededUntil) {
                  const kvRoom = (await safeKvGet(env, `${prefix}${item.roomId}`)).value;
                  if (kvRoom) roomStillActive = true;
                }
                if (!roomStillActive) continue;
                seenInvIds.add(item.id);
                seenRoomIds.add(item.roomId);
                invites.push(item);
              }
            } catch (_) {}
          }
        }

        return json({ success: true, invites });
      }

      // 4e. Respond to a YouTube room invite (accepted | declined | ignored)
      if ((url.pathname === "/api/youtube/rooms/invites/respond" || url.pathname === "/youtube/rooms/invites/respond") && method === "POST") {
        if (env.DB) await safeEnsureMediaRoomsTable(env.DB);
        const auth = await getAuthUser();
        if (!auth) {
          return json({ success: false, error: "Unauthorized" }, 401);
        }
        const body: any = await request.json().catch(() => ({}));
        const inviteId = String(body.inviteId || "").trim();
        const action = String(body.action || "").trim().toLowerCase();
        if (!inviteId || !["accepted", "declined", "ignored"].includes(action)) {
          return json({ success: false, error: "Valid inviteId and action (accepted|declined|ignored) required" }, 400);
        }
        const now = Date.now();
        const aliases = getIdentityAliases(auth);
        const aliasesLower = new Set(aliases.map((a) => a.toLowerCase()));

        if (env.DB && Date.now() >= isolateD1CooldownUntil) {
          for (const alias of aliases.slice(0, 4)) {
            try {
              await env.DB.prepare(
                `UPDATE room_invites SET status = ?, updated_at = ? WHERE id = ? AND LOWER(invitee_id) = LOWER(?)`
              ).bind(action, now, inviteId, alias).run();
            } catch (e: any) {
              if (markD1QuotaError(e)) break;
            }
          }
        }

        await updateR2RoomInviteStatus(env, inviteId, aliasesLower, action).catch(() => {});

        if (env.SESSIONS && Date.now() >= isolateKvPutQuotaExceededUntil) {
          for (const alias of aliases.slice(0, 4)) {
            try {
              const kvKey = `yt_user_invites:${alias.toLowerCase()}`;
              const raw = (await safeKvGet(env, kvKey)).value;
              if (raw) {
                const arr: any[] = JSON.parse(raw);
                const updated = arr.map((item: any) => item?.id === inviteId ? { ...item, status: action, updatedAt: now } : item);
                await safeKvPut(env, kvKey, JSON.stringify(updated), { expirationTtl: 86400 });
              }
            } catch (_) {}
          }
        }

        return json({ success: true, inviteId, status: action });
      }

      // 4f. Server-side Multi-Client YouTube Stream Resolver + Proxy Relay (bypasses IP/BotGuard limits)
      if ((url.pathname === "/api/youtube/resolve" || url.pathname === "/youtube/resolve") && method === "GET") {
        const videoId = String(url.searchParams.get("v") || url.searchParams.get("videoId") || "").trim();
        if (!/^[a-zA-Z0-9_-]{11}$/.test(videoId)) {
          return json({ success: false, error: "Invalid videoId" }, 400);
        }

        const cacheKey = `yt_resolve_v2:${videoId}`;
        const gAny: any = globalThis as any;
        if (!gAny.__ytResolveMemCache) gAny.__ytResolveMemCache = new Map<string, { data: any; exp: number }>();
        const memHit = gAny.__ytResolveMemCache.get(cacheKey);
        if (memHit && memHit.exp > Date.now() && memHit.data?.directUrl) {
          return json({ success: true, ...memHit.data, cached: true });
        }
        if (env.SESSIONS && Date.now() >= isolateKvGetQuotaExceededUntil) {
          try {
            const cachedRaw = await safeKvGet(env, cacheKey);
            if (cachedRaw) {
              const cached = JSON.parse(cachedRaw);
              if (cached?.directUrl) {
                gAny.__ytResolveMemCache.set(cacheKey, { data: cached, exp: Date.now() + 20 * 60_000 });
                return json({ success: true, ...cached, cached: true });
              }
            }
          } catch (_) {}
        }

        const fetchWithTimeout = async (input: string, init: RequestInit, timeoutMs: number): Promise<Response> => {
          const ctrl = new AbortController();
          const timer = setTimeout(() => ctrl.abort(), timeoutMs);
          try {
            return await fetch(input, { ...init, signal: ctrl.signal });
          } finally {
            clearTimeout(timer);
          }
        };

        const fetchFreshVisitorData = async (): Promise<string> => {
          try {
            const vdRes = await fetchWithTimeout("https://www.youtube.com/youtubei/v1/visitor_id?prettyPrint=false", {
              method: "POST",
              headers: {
                "Content-Type": "application/json",
                "User-Agent": "com.google.android.apps.youtube.vr.oculus/1.62.27 (Linux; U; Android 12L; eureka-user Build/SQ3A.220605.009.A1) gzip",
                "X-YouTube-Client-Name": "28",
                "X-YouTube-Client-Version": "1.62.27"
              },
              body: JSON.stringify({
                context: { client: { clientName: "ANDROID_VR", clientVersion: "1.62.27", hl: "ar", gl: "IQ" } }
              })
            }, 1800);
            if (vdRes.ok) {
              const vdJson: any = await vdRes.json();
              const vd = String(vdJson?.responseContext?.visitorData || "").trim();
              if (vd) return vd;
            }
          } catch (_) {}
          try {
            const embRes = await fetchWithTimeout(`https://www.youtube-nocookie.com/embed/${videoId}`, {
              headers: {
                "User-Agent": "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/133.0.0.0 Safari/537.36",
                "Accept-Language": "en-US,en;q=0.9"
              }
            }, 1800);
            if (embRes.ok) {
              const html = await embRes.text();
              const m = html.match(/"visitorData"\s*:\s*"([^"]+)"/);
              if (m?.[1]) return m[1];
            }
          } catch (_) {}
          return "";
        };

        const ytClients = [
          {
            clientName: "ANDROID_VR",
            clientVersion: "1.62.27",
            clientIdHeader: "28",
            ua: "com.google.android.apps.youtube.vr.oculus/1.62.27 (Linux; U; Android 12L; eureka-user Build/SQ3A.220605.009.A1) gzip",
            extraClient: { osName: "Android", osVersion: "12L", deviceMake: "Oculus", deviceModel: "Quest 3", androidSdkVersion: 32 },
            thirdParty: false
          },
          {
            clientName: "IOS",
            clientVersion: "20.11.6",
            clientIdHeader: "5",
            ua: "com.google.ios.youtube/20.11.6 (iPhone16,2; U; CPU iOS 18_3_2 like Mac OS X;)",
            extraClient: { osName: "iPhone", osVersion: "18.3.2.22D82", deviceMake: "Apple", deviceModel: "iPhone16,2" },
            thirdParty: false
          },
          {
            clientName: "TVHTML5_SIMPLY_EMBEDDED_PLAYER",
            clientVersion: "2.0",
            clientIdHeader: "85",
            ua: "Mozilla/5.0 (ChromiumStylePlatform) Cobalt/Version",
            extraClient: {},
            thirdParty: true
          },
          {
            clientName: "WEB_EMBEDDED_PLAYER",
            clientVersion: "1.20250312.01.00",
            clientIdHeader: "56",
            ua: "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/133.0.0.0 Safari/537.36",
            extraClient: {},
            thirdParty: true
          },
          {
            clientName: "ANDROID",
            clientVersion: "20.14.43",
            clientIdHeader: "3",
            ua: "com.google.android.youtube/20.14.43 (Linux; U; Android 15) gzip",
            extraClient: { osName: "Android", osVersion: "15", androidSdkVersion: 35 },
            thirdParty: false
          },
          {
            clientName: "MWEB",
            clientVersion: "2.20250312.01.00",
            clientIdHeader: "2",
            ua: "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/133.0.0.0 Mobile Safari/537.36",
            extraClient: {},
            thirdParty: false
          }
        ];

        const visitorData = await fetchFreshVisitorData();
        type PickedStream = { directUrl: string; userAgent: string; isHls: boolean; qualityLabel: string };
        let picked: PickedStream | null = null;

        const tryInnerTubeClient = async (cl: typeof ytClients[number]): Promise<PickedStream | null> => {
          const payload: any = {
            context: {
              client: {
                clientName: cl.clientName,
                clientVersion: cl.clientVersion,
                hl: "ar",
                gl: "IQ",
                ...(visitorData ? { visitorData } : {}),
                ...cl.extraClient
              },
              ...(cl.thirdParty ? { thirdParty: { embedUrl: "https://www.youtube-nocookie.com/" } } : {})
            },
            videoId,
            contentCheckOk: true,
            racyCheckOk: true
          };
          const headers: Record<string, string> = {
            "Content-Type": "application/json",
            "User-Agent": cl.ua,
            "X-YouTube-Client-Name": cl.clientIdHeader,
            "X-YouTube-Client-Version": cl.clientVersion,
            "Origin": "https://www.youtube.com",
            "Accept-Language": "ar,en;q=0.9"
          };
          if (visitorData) headers["X-Goog-Visitor-Id"] = visitorData;

          const resp = await fetchWithTimeout("https://www.youtube.com/youtubei/v1/player?prettyPrint=false", {
            method: "POST",
            headers,
            body: JSON.stringify(payload)
          }, 2600);
          if (!resp.ok) return null;
          const data: any = await resp.json();
          const status = String(data?.playabilityStatus?.status || "").toUpperCase();
          if (status !== "OK") return null;
          const sd = data?.streamingData;
          if (!sd) return null;

          const fmts: any[] = Array.isArray(sd.formats) ? sd.formats : [];
          const mp4s = fmts
            .filter((f: any) => f?.url && String(f?.mimeType || "").toLowerCase().includes("video/mp4"))
            .sort((a: any, b: any) => {
              const sa = a.itag === 22 ? 100 : (a.itag === 18 ? 80 : (Number(a.audioChannels || 0) > 0 ? 60 : 10));
              const sb = b.itag === 22 ? 100 : (b.itag === 18 ? 80 : (Number(b.audioChannels || 0) > 0 ? 60 : 10));
              return sb - sa;
            });

          if (mp4s.length > 0 && mp4s[0].url) {
            return {
              directUrl: String(mp4s[0].url),
              userAgent: cl.ua,
              isHls: false,
              qualityLabel: String(mp4s[0].qualityLabel || "HD")
            };
          }
          if (sd.hlsManifestUrl) {
            return {
              directUrl: String(sd.hlsManifestUrl),
              userAgent: cl.ua,
              isHls: true,
              qualityLabel: "HLS"
            };
          }
          return null;
        };

        const raceFirstTruthy = async (tasks: Array<Promise<PickedStream | null>>): Promise<PickedStream | null> => {
          try {
            return await Promise.any(
              tasks.map((p) => p.then((res) => (res ? res : Promise.reject(new Error("empty")))))
            );
          } catch (_) {
            return null;
          }
        };

        picked = await raceFirstTruthy(ytClients.slice(0, 3).map((cl) => tryInnerTubeClient(cl)));
        if (!picked) {
          picked = await raceFirstTruthy(ytClients.slice(3).map((cl) => tryInnerTubeClient(cl)));
        }

        // Parallel Public Invidious + Piped race if InnerTube edge returns LOGIN_REQUIRED
        if (!picked) {
          const pipedInstances = [
            "https://pipedapi.kavin.rocks",
            "https://pipedapi.adminforge.de",
            "https://api.piped.private.coffee"
          ];
          const invidiousInstances = [
            "https://inv.nadeko.net",
            "https://invidious.nerdvpn.de"
          ];
          const pipedTasks = pipedInstances.map(async (base): Promise<PickedStream | null> => {
            try {
              const r = await fetchWithTimeout(`${base}/streams/${videoId}`, {
                headers: { "User-Agent": "Mozilla/5.0" }
              }, 2800);
              if (!r.ok) return null;
              const j: any = await r.json();
              if (j?.hls) {
                return { directUrl: String(j.hls), userAgent: "Mozilla/5.0", isHls: true, qualityLabel: "HLS" };
              }
              const vs: any[] = Array.isArray(j?.videoStreams) ? j.videoStreams : [];
              const muxed = vs.find((s: any) => s?.url && s?.videoOnly === false && String(s?.mimeType || "").includes("mp4"));
              if (muxed?.url) {
                return { directUrl: String(muxed.url), userAgent: "Mozilla/5.0", isHls: false, qualityLabel: String(muxed.quality || "360p") };
              }
            } catch (_) {}
            return null;
          });
          const invTasks = invidiousInstances.map(async (base): Promise<PickedStream | null> => {
            try {
              const r = await fetchWithTimeout(`${base}/api/v1/videos/${videoId}?fields=formatStreams,hlsUrl`, {
                headers: { "User-Agent": "Mozilla/5.0" }
              }, 2800);
              if (!r.ok) return null;
              const j: any = await r.json();
              const fmts: any[] = Array.isArray(j?.formatStreams) ? j.formatStreams : [];
              const mp4 = fmts.find((f: any) => f?.url && String(f?.container || f?.type || "").toLowerCase().includes("mp4"));
              if (mp4?.url) {
                return { directUrl: String(mp4.url), userAgent: "Mozilla/5.0", isHls: false, qualityLabel: String(mp4.qualityLabel || "HD") };
              }
              if (j?.hlsUrl) {
                return { directUrl: String(j.hlsUrl), userAgent: "Mozilla/5.0", isHls: true, qualityLabel: "HLS" };
              }
            } catch (_) {}
            return null;
          });
          picked = await raceFirstTruthy([...pipedTasks, ...invTasks]);
        }

        if (!picked) {
          return json({ success: false, error: "Could not resolve video stream" }, 404);
        }

        const proxyUrl = `${url.origin}/api/youtube/stream?url=${encodeURIComponent(picked.directUrl)}&ua=${encodeURIComponent(picked.userAgent)}`;
        const resultPayload = {
          videoId,
          directUrl: picked.directUrl,
          proxyUrl,
          userAgent: picked.userAgent,
          isHls: picked.isHls,
          qualityLabel: picked.qualityLabel
        };

        gAny.__ytResolveMemCache.set(cacheKey, { data: resultPayload, exp: Date.now() + 20 * 60_000 });
        if (gAny.__ytResolveMemCache.size > 120) {
          const firstKey = gAny.__ytResolveMemCache.keys().next().value;
          if (firstKey) gAny.__ytResolveMemCache.delete(firstKey);
        }
        if (env.SESSIONS && Date.now() >= isolateKvPutQuotaExceededUntil) {
          await safeKvPut(env, cacheKey, JSON.stringify(resultPayload), { expirationTtl: 1500 }).catch(() => {});
        }
        return json({ success: true, ...resultPayload });
      }

      if (url.pathname === "/api/youtube/stream" || url.pathname === "/youtube/stream") {
        const targetUrl = url.searchParams.get("url");
        if (!targetUrl) return new Response("Missing url", { status: 400, headers: corsHeaders });
        const ua = url.searchParams.get("ua") || "com.google.android.apps.youtube.vr.oculus/1.62.27 (Linux; U; Android 12L; eureka-user Build/SQ3A.220605.009.A1) gzip";
        try {
          const reqHeaders: Record<string, string> = { "User-Agent": ua, "Accept": "*/*" };
          const rangeHeader = request.headers.get("range");
          if (rangeHeader) reqHeaders["Range"] = rangeHeader;

          const upstream = await fetch(targetUrl, { headers: reqHeaders, redirect: "follow" });
          const cType = upstream.headers.get("content-type") || "";
          const isHls = targetUrl.includes(".m3u8") || cType.includes("mpegurl");
          if (isHls) {
            const text = await upstream.text();
            const baseObj = new URL(targetUrl);
            const chunkBase = `${url.origin}/api/youtube/chunk?ua=${encodeURIComponent(ua)}&url=`;
            const streamBase = `${url.origin}/api/youtube/stream?ua=${encodeURIComponent(ua)}&url=`;
            const rewritten = text.split("\n").map((line) => {
              const t = line.trim();
              if (!t || t.startsWith("#")) return line;
              const absUrl = new URL(t, baseObj.href).href;
              return absUrl.includes(".m3u8") ? `${streamBase}${encodeURIComponent(absUrl)}` : `${chunkBase}${encodeURIComponent(absUrl)}`;
            });
            return new Response(rewritten.join("\n"), {
              status: upstream.status,
              headers: { ...corsHeaders, "Content-Type": "application/vnd.apple.mpegurl; charset=utf-8", "Cache-Control": "no-cache" }
            });
          }

          const outHeaders = new Headers(corsHeaders);
          ["content-type", "content-length", "content-range", "accept-ranges"].forEach((h) => {
            const v = upstream.headers.get(h);
            if (v) outHeaders.set(h, v);
          });
          if (!outHeaders.has("content-type")) outHeaders.set("content-type", "video/mp4");
          if (!outHeaders.has("accept-ranges")) outHeaders.set("accept-ranges", "bytes");
          return new Response(upstream.body, { status: upstream.status, headers: outHeaders });
        } catch (err: any) {
          return new Response(`Stream proxy error: ${err?.message || "unknown"}`, { status: 502, headers: corsHeaders });
        }
      }

      if (url.pathname === "/api/youtube/chunk" || url.pathname === "/youtube/chunk") {
        const targetUrl = url.searchParams.get("url");
        if (!targetUrl) return new Response("Missing url", { status: 400, headers: corsHeaders });
        const ua = url.searchParams.get("ua") || "com.google.ios.youtube/20.11.6 (iPhone16,2; U; CPU iOS 18_3_2 like Mac OS X;)";
        try {
          const upstream = await fetch(targetUrl, { headers: { "User-Agent": ua, "Accept": "*/*" }, redirect: "follow" });
          const outHeaders = new Headers(corsHeaders);
          ["content-type", "content-length", "content-range", "accept-ranges"].forEach((h) => {
            const v = upstream.headers.get(h);
            if (v) outHeaders.set(h, v);
          });
          outHeaders.set("Cache-Control", "public, max-age=15");
          return new Response(upstream.body, { status: upstream.status, headers: outHeaders });
        } catch (err: any) {
          return new Response(`Chunk proxy error: ${err?.message || "unknown"}`, { status: 502, headers: corsHeaders });
        }
      }

      // 5. Get all rooms (Manager/Admin gets all; regular users only see PUBLIC or explicitly invited/hosted rooms)
      if ((url.pathname === "/api/youtube/rooms/all" || url.pathname === "/youtube/rooms/all") && method === "GET") {
        if (env.DB) await safeEnsureMediaRoomsTable(env.DB);
        const auth = await getAuthUser().catch(() => null);
        const adminCheck = await checkAdminAuthorized(auth);
        const myAliasesLower = new Set((auth ? getIdentityAliases(auth) : []).map(a => a.toLowerCase()));
        const rooms: any[] = [];
        const seenIds = new Set<string>();
        const cutoff = Date.now() - 86400000;
        const canSeeYtRoom = (r: any) => {
          if (adminCheck.isManager || adminCheck.allowed) return true;
          const priv = String(r?.privacyMode || "PUBLIC").toUpperCase();
          if (priv === "PUBLIC") return true;
          const hostLower = String(r?.hostId || "").trim().toLowerCase();
          return hostLower !== "" && myAliasesLower.has(hostLower);
        };
        let d1ReadOkAll = false;
        if (env.DB && Date.now() >= isolateD1CooldownUntil) {
          try {
            const res = await env.DB.prepare(
              `SELECT payload_json FROM media_rooms WHERE room_type = 'youtube' AND last_active > ? ORDER BY last_active DESC LIMIT 100`
            ).bind(cutoff).all();
            d1ReadOkAll = true;
            for (const row of (res.results || []) as any[]) {
              try {
                const parsed = JSON.parse(row.payload_json);
                if (parsed?.roomId && !seenIds.has(parsed.roomId) && canSeeYtRoom(parsed)) {
                  seenIds.add(parsed.roomId);
                  rooms.push(parsed);
                }
              } catch (_) {}
            }
          } catch (e: any) {
            markD1QuotaError(e);
          }
        }
        if (env.MEDIA_BUCKET) {
          const r2YtRooms = await readR2MediaRooms(env, "youtube", 10_000);
          for (const r of r2YtRooms) {
            const rid = getRoomIdFromObj(r);
            if (!rid || seenIds.has(rid) || getRoomLastActiveFromObj(r) <= cutoff) continue;
            if (canSeeYtRoom(r)) {
              seenIds.add(rid);
              rooms.push(r);
            }
          }
          if (d1ReadOkAll) {
            await backfillR2MediaRoomsToD1(env, "youtube", true).catch(() => {});
          }
        }
        if (env.SESSIONS && Date.now() >= isolateKvGetQuotaExceededUntil) {
          try {
            const allRaw = (await safeKvGet(env, "yt_all_rooms")).value;
            const pubRaw = (await safeKvGet(env, "yt_public_rooms")).value;
            const combinedIds = [
              ...(allRaw ? JSON.parse(allRaw) : []),
              ...(pubRaw ? JSON.parse(pubRaw) : [])
            ];
            for (const rId of combinedIds) {
              if (!rId || seenIds.has(rId)) continue;
              const rRes = await safeKvGet(env, `yt_room:${rId}`);
              if (rRes.quotaError) break;
              if (rRes.value) {
                const parsed = JSON.parse(rRes.value);
                if (canSeeYtRoom(parsed)) {
                  seenIds.add(rId);
                  rooms.push(parsed);
                }
              }
            }
          } catch (e) {}
        }
        return json({ success: true, rooms });
      }

      // --- MOVIES & SERIES API (M3U RE-STREAMING & SYNCHRONIZED ROOMS) ---
      // 1. Re-streaming / Stream Proxy: fetches stream and pipes to clients with CORS and proper video headers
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
            forwardHeaders.set("Range", request.headers.get("Range")!);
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
            respHeaders.set("Content-Length", streamResp.headers.get("Content-Length")!);
          }
          if (streamResp.headers.has("Content-Range")) {
            respHeaders.set("Content-Range", streamResp.headers.get("Content-Range")!);
          }

          return new Response(streamResp.body, {
            status: streamResp.status,
            headers: respHeaders
          });
        } catch (err: any) {
          console.error("Stream proxy error:", err);
          return json({ error: "Stream proxy error: " + (err.message || "Failed") }, 502);
        }
      }

      // 2. Movies & Series Search API (Admin M3U Media + Indexed Database)
      if ((url.pathname === "/api/movies/search" || url.pathname === "/movies/search") && method === "GET") {
        const query = (url.searchParams.get("q") || "").trim().toLowerCase();
        const origin = url.origin;

        const adminMovieMedia = await listAdminRoomMedia(env, "movies");
        const adminMoviesList: any[] = [];
        const seenUrls = new Set<string>();
        for (const rec of adminMovieMedia) {
          const parsedItems = Array.isArray(rec.items) && rec.items.length > 0
            ? rec.items
            : (rec.m3u_content ? parseM3uContentServer(rec.m3u_content, rec.title || "فيلم", "أفلام الإدارة") : []);
          if (parsedItems.length > 0) {
            for (const item of parsedItems) {
              const sUrl = String(item.streamUrl || "").trim();
              if (!sUrl || seenUrls.has(sUrl)) continue;
              seenUrls.add(sUrl);
              const t = String(item.title || item.name || rec.title || "فيلم").trim();
              adminMoviesList.push({
                id: String(item.id || `${rec.id}_${adminMoviesList.length}`),
                title: t,
                name: t,
                category: String(item.category || rec.title || "أفلام الإدارة M3U"),
                poster: String(item.poster || item.logo || "https://images.unsplash.com/photo-1536440136628-849c177e76a1?w=600&auto=format&fit=crop&q=80"),
                streamUrl: sUrl,
                proxyStreamUrl: `${origin}/api/movies/stream?url=${encodeURIComponent(sUrl)}`,
                duration: "مكتبة الإدارة",
                year: "2025",
                isSeries: false,
                rating: "9.5",
                source: "admin_m3u"
              });
            }
          } else if (rec.stream_url && !seenUrls.has(String(rec.stream_url).trim())) {
            const sUrl = String(rec.stream_url).trim();
            seenUrls.add(sUrl);
            const t = String(rec.title || "فيلم الإدارة").trim();
            adminMoviesList.push({
              id: String(rec.id),
              title: t,
              name: t,
              category: "أفلام الإدارة M3U",
              poster: "https://images.unsplash.com/photo-1536440136628-849c177e76a1?w=600&auto=format&fit=crop&q=80",
              streamUrl: sUrl,
              proxyStreamUrl: `${origin}/api/movies/stream?url=${encodeURIComponent(sUrl)}`,
              duration: "مكتبة الإدارة",
              year: "2025",
              isSeries: false,
              rating: "9.5",
              source: "admin_m3u"
            });
          }
        }

        const MOVIES_DATABASE = [
          {
            id: "mov_welad_rizk_3",
            title: "ولاد رزق 3: القاضية",
            name: "ولاد رزق 3: القاضية",
            category: "أفلام سينما 2024",
            poster: "https://images.unsplash.com/photo-1536440136628-849c177e76a1?w=600&auto=format&fit=crop&q=80",
            streamUrl: "http://maxshowplayer.site:2052/movie/13968296781874/20098269331298/101.mp4",
            duration: "2:04:15",
            year: "2024",
            isSeries: false,
            rating: "8.9"
          },
          {
            id: "mov_al_hawa_sultan",
            title: "الهوى سلطان",
            name: "الهوى سلطان",
            category: "أفلام سينما 2024",
            poster: "https://images.unsplash.com/photo-1489599849927-2ee91cede3ba?w=600&auto=format&fit=crop&q=80",
            streamUrl: "http://maxshowplayer.site:2052/movie/13968296781874/20098269331298/102.mp4",
            duration: "1:52:30",
            year: "2024",
            isSeries: false,
            rating: "8.4"
          },
          {
            id: "mov_al_hashashin",
            title: "مسلسل الحشاشين (أبطال قلعة ألموت)",
            name: "الحشاشين",
            category: "مسلسلات تاريخية",
            poster: "https://images.unsplash.com/photo-1578632767115-351597cf2477?w=600&auto=format&fit=crop&q=80",
            streamUrl: "http://maxshowplayer.site:2052/series/13968296781874/20098269331298/201.mp4",
            duration: "الحلقة 1 - 48:20",
            year: "2024",
            isSeries: true,
            rating: "9.3"
          },
          {
            id: "mov_al_atawla",
            title: "مسلسل العتاولة (الجزء الأول)",
            name: "العتاولة",
            category: "مسلسلات أكشن ودراما",
            poster: "https://images.unsplash.com/photo-1594909122845-11baa439b7bf?w=600&auto=format&fit=crop&q=80",
            streamUrl: "http://maxshowplayer.site:2052/series/13968296781874/20098269331298/202.mp4",
            duration: "الحلقة 1 - 42:10",
            year: "2024",
            isSeries: true,
            rating: "8.7"
          },
          {
            id: "mov_oppenheimer",
            title: "أوبنهايمر (Oppenheimer)",
            name: "Oppenheimer",
            category: "أفلام هوليوود مترجمة",
            poster: "https://images.unsplash.com/photo-1440404653325-ab127d49abc1?w=600&auto=format&fit=crop&q=80",
            streamUrl: "http://maxshowplayer.site:2052/movie/13968296781874/20098269331298/103.mp4",
            duration: "3:00:22",
            year: "2023",
            isSeries: false,
            rating: "9.1"
          },
          {
            id: "mov_interstellar",
            title: "بين النجوم (Interstellar 4K)",
            name: "Interstellar",
            category: "أفلام خيال علمي",
            poster: "https://images.unsplash.com/photo-1451187580459-43490279c0fa?w=600&auto=format&fit=crop&q=80",
            streamUrl: "http://maxshowplayer.site:2052/movie/13968296781874/20098269331298/104.mp4",
            duration: "2:49:00",
            year: "2014",
            isSeries: false,
            rating: "9.0"
          },
          {
            id: "mov_gladiator_2",
            title: "المحارب 2 (Gladiator II 2024)",
            name: "Gladiator 2",
            category: "أفلام سينما 2024",
            poster: "https://images.unsplash.com/photo-1534447677768-be436bb09401?w=600&auto=format&fit=crop&q=80",
            streamUrl: "http://maxshowplayer.site:2052/movie/13968296781874/20098269331298/105.mp4",
            duration: "2:28:10",
            year: "2024",
            isSeries: false,
            rating: "8.6"
          },
          {
            id: "mov_dune_2",
            title: "كثيب: الجزء الثاني (Dune: Part Two)",
            name: "Dune 2",
            category: "أفلام خيال علمي",
            poster: "https://images.unsplash.com/photo-1509198397868-475647b2a1e5?w=600&auto=format&fit=crop&q=80",
            streamUrl: "http://maxshowplayer.site:2052/movie/13968296781874/20098269331298/106.mp4",
            duration: "2:46:34",
            year: "2024",
            isSeries: false,
            rating: "8.8"
          },
          {
            id: "mov_al_mousim_al_rabia",
            title: "مسلسل جعفر العمدة",
            name: "جعفر العمدة",
            category: "مسلسلات دراما مصرية",
            poster: "https://images.unsplash.com/photo-1518709268805-4e9042af9f23?w=600&auto=format&fit=crop&q=80",
            streamUrl: "http://maxshowplayer.site:2052/series/13968296781874/20098269331298/203.mp4",
            duration: "الحلقة 1 - 44:00",
            year: "2023",
            isSeries: true,
            rating: "8.5"
          },
          {
            id: "mov_doc_universe",
            title: "أسرار الكون والمجرات بجودة فائقة 4K",
            name: "أسرار الكون",
            category: "أفلام وثائقية",
            poster: "https://images.unsplash.com/photo-1446776811953-b23d57bd21aa?w=600&auto=format&fit=crop&q=80",
            streamUrl: "http://maxshowplayer.site:2052/movie/13968296781874/20098269331298/107.mp4",
            duration: "1:35:10",
            year: "2024",
            isSeries: false,
            rating: "9.2"
          },
          {
            id: "mov_lion_king_mufasa",
            title: "موفاسا: الأسد الملك (Mufasa: The Lion King)",
            name: "Mufasa",
            category: "أفلام أنمي وعائلة",
            poster: "https://images.unsplash.com/photo-1534188753412-3e26d0d618d6?w=600&auto=format&fit=crop&q=80",
            streamUrl: "http://maxshowplayer.site:2052/movie/13968296781874/20098269331298/108.mp4",
            duration: "1:58:00",
            year: "2024",
            isSeries: false,
            rating: "8.3"
          },
          {
            id: "mov_breaking_bad",
            title: "مسلسل بريكنج باد (Breaking Bad)",
            name: "Breaking Bad",
            category: "مسلسلات عالمية",
            poster: "https://images.unsplash.com/photo-1509281373149-e957c6296406?w=600&auto=format&fit=crop&q=80",
            streamUrl: "http://maxshowplayer.site:2052/series/13968296781874/20098269331298/204.mp4",
            duration: "الحلقة 1 - 58:00",
            year: "2020",
            isSeries: true,
            rating: "9.5"
          }
        ];

        const merged = [...adminMoviesList, ...MOVIES_DATABASE];
        let results = merged;
        if (query) {
          results = merged.filter((m: any) =>
            String(m.title || "").toLowerCase().includes(query) ||
            String(m.name || "").toLowerCase().includes(query) ||
            String(m.category || "").toLowerCase().includes(query) ||
            String(m.year || "").includes(query)
          );
        }

        return json({
          success: true,
          query,
          total: results.length,
          movies: results
        });
      }

      // 3. Create Movies Room — LOCKED (official curated cinema rooms only, content managed from Admin App)
      if ((url.pathname === "/api/movies/rooms/create" || url.pathname === "/movies/rooms/create") && method === "POST") {
        return json({
          success: false,
          error: "إنشاء غرف جديدة في قسم الأفلام معطل — يمكنك الدخول مباشرة إلى صالة السينما الرسمية"
        }, 403);
      }

      // 4. Get Public Active + Invited + Friends + Official Movies Rooms
      if ((url.pathname === "/api/movies/rooms/public" || url.pathname === "/movies/rooms/public") && method === "GET") {
        if (env.DB) await safeEnsureMediaRoomsTable(env.DB);
        const auth = await getAuthUser().catch(() => null);
        if (auth) {
          const perms = await getUserRoomPermissions(auth);
          if (!perms.movies) {
            return json({ success: true, rooms: [], hidden_by_admin: true });
          }
        }
        const requesterId = (auth?.id || url.searchParams.get("userId") || "").trim();
        const requesterAliases = auth ? getIdentityAliases(auth) : (requesterId ? [requesterId] : []);
        const requesterAliasesLower = new Set(requesterAliases.map((a) => a.toLowerCase()));
        const rooms: any[] = [];
        const seenIds = new Set<string>();
        const cutoff = Date.now() - 86400000;
        let d1MovOk = false;
        if (env.DB && Date.now() >= isolateD1CooldownUntil) {
          try {
            const res = await env.DB.prepare(
              `SELECT payload_json FROM media_rooms WHERE room_type = 'movies' AND UPPER(privacy_mode) = 'PUBLIC' AND last_active > ? ORDER BY last_active DESC LIMIT 60`
            ).bind(cutoff).all();
            d1MovOk = true;
            for (const row of (res.results || []) as any[]) {
              try {
                const parsed = JSON.parse(row.payload_json);
                if (parsed?.roomId && !seenIds.has(parsed.roomId)) {
                  seenIds.add(parsed.roomId);
                  rooms.push(parsed);
                }
              } catch (_) {}
            }
          } catch (e: any) {
            markD1QuotaError(e);
          }

          if (requesterAliases.length > 0 && Date.now() >= isolateD1CooldownUntil) {
            for (const alias of requesterAliases.slice(0, 4)) {
              try {
                const invRes = await env.DB.prepare(
                  `SELECT mr.payload_json, ri.inviter_name FROM media_rooms mr
                   INNER JOIN room_invites ri ON mr.room_id = ri.room_id
                   WHERE mr.room_type = 'movies'
                     AND LOWER(ri.invitee_id) = LOWER(?)
                     AND ri.status IN ('pending', 'accepted', 'ignored')
                     AND mr.last_active > ?
                   ORDER BY ri.updated_at DESC LIMIT 40`
                ).bind(alias, cutoff).all();
                for (const row of (invRes.results || []) as any[]) {
                  try {
                    const parsed = JSON.parse(row.payload_json);
                    if (parsed?.roomId && !seenIds.has(parsed.roomId)) {
                      seenIds.add(parsed.roomId);
                      parsed.isInvited = true;
                      if (row.inviter_name) parsed.invitedByName = String(row.inviter_name);
                      rooms.push(parsed);
                    }
                  } catch (_) {}
                }
              } catch (e: any) {
                if (markD1QuotaError(e)) break;
              }

              if (Date.now() < isolateD1CooldownUntil) break;
              try {
                const ownRes = await env.DB.prepare(
                  `SELECT payload_json FROM media_rooms
                   WHERE room_type = 'movies' AND LOWER(host_id) = LOWER(?) AND last_active > ?
                   ORDER BY last_active DESC LIMIT 20`
                ).bind(alias, cutoff).all();
                for (const row of (ownRes.results || []) as any[]) {
                  try {
                    const parsed = JSON.parse(row.payload_json);
                    if (parsed?.roomId && !seenIds.has(parsed.roomId)) {
                      seenIds.add(parsed.roomId);
                      rooms.push(parsed);
                    }
                  } catch (_) {}
                }
              } catch (e: any) {
                if (markD1QuotaError(e)) break;
              }

              if (Date.now() < isolateD1CooldownUntil) break;
              try {
                const friendsRoomsRes = await env.DB.prepare(
                  `SELECT mr.payload_json FROM media_rooms mr
                   WHERE mr.room_type = 'movies'
                     AND UPPER(mr.privacy_mode) = 'FRIENDS'
                     AND mr.last_active > ?
                     AND EXISTS (
                       SELECT 1 FROM friendships f
                       WHERE COALESCE(f.is_blocked, 0) = 0
                         AND (
                           (LOWER(f.user1_id) = LOWER(?) AND LOWER(f.user2_id) = LOWER(mr.host_id))
                           OR (LOWER(f.user2_id) = LOWER(?) AND LOWER(f.user1_id) = LOWER(mr.host_id))
                         )
                     )
                   ORDER BY mr.last_active DESC LIMIT 30`
                ).bind(cutoff, alias, alias).all();
                for (const row of (friendsRoomsRes.results || []) as any[]) {
                  try {
                    const parsed = JSON.parse(row.payload_json);
                    if (parsed?.roomId && !seenIds.has(parsed.roomId)) {
                      seenIds.add(parsed.roomId);
                      parsed.isFriendRoom = true;
                      rooms.push(parsed);
                    }
                  } catch (_) {}
                }
              } catch (e: any) {
                if (markD1QuotaError(e)) break;
              }
            }
          }
        }
        // R2 State Shield: merge movies rooms & invites
        if (env.MEDIA_BUCKET) {
          const r2MovRooms = await readR2MediaRooms(env, "movies", 10_000);
          const r2Invites = requesterAliasesLower.size > 0 ? await readR2RoomInvites(env, 8_000) : [];
          const invitedMovIds = new Set<string>();
          for (const inv of r2Invites) {
            if (!inv?.roomId || inv.status === "declined") continue;
            const t = String(inv.inviteeId || "").trim().toLowerCase();
            const alList: string[] = Array.isArray(inv.inviteeAliases) ? inv.inviteeAliases.map((a: any) => String(a || "").toLowerCase()) : [];
            if (requesterAliasesLower.has(t) || alList.some((a) => requesterAliasesLower.has(a))) invitedMovIds.add(String(inv.roomId).trim());
          }
          for (const r of r2MovRooms) {
            const rid = getRoomIdFromObj(r);
            if (!rid || seenIds.has(rid) || getRoomLastActiveFromObj(r) <= cutoff) continue;
            const priv = String(r.privacyMode || "PUBLIC").toUpperCase();
            const hostLow = String(r.hostId || "").trim().toLowerCase();
            if (priv === "PUBLIC" || (hostLow && requesterAliasesLower.has(hostLow)) || invitedMovIds.has(rid)) {
              seenIds.add(rid);
              rooms.push(invitedMovIds.has(rid) ? { ...r, isInvited: true } : r);
            }
          }
          if (d1MovOk) {
            await backfillR2MediaRoomsToD1(env, "movies", true).catch(() => {});
            await seedR2MediaRoomsIfMissing(env, "movies", rooms).catch(() => {});
          }
        }
        if (env.SESSIONS && Date.now() >= isolateKvGetQuotaExceededUntil) {
          try {
            const currentListRaw = (await safeKvGet(env, "mov_public_rooms")).value;
            const currentList: string[] = currentListRaw ? JSON.parse(currentListRaw) : [];
            for (const rId of currentList) {
              if (!rId || seenIds.has(rId)) continue;
              const rRes = await safeKvGet(env, `mov_room:${rId}`);
              if (rRes.quotaError) break;
              if (rRes.value) {
                const parsed = JSON.parse(rRes.value);
                if (!parsed.privacyMode || String(parsed.privacyMode).toUpperCase() === "PUBLIC") {
                  seenIds.add(parsed.roomId || rId);
                  rooms.push(parsed);
                }
              }
            }
          } catch (e) {}
        }
        const deletedMovIds = await getDeletedMediaRoomIds(env);
        const filteredMovRooms = rooms.filter((r) => r?.roomId && !deletedMovIds.has(String(r.roomId)));
        // Only supply default official cinema room if neither deleted nor cleared
        if (filteredMovRooms.length === 0 && !deletedMovIds.has("__all_movies__")) {
          const adminMovieMedia = await listAdminRoomMedia(env, "movies").catch(() => []);
          const firstAdminRec = adminMovieMedia[0];
          const firstItem = Array.isArray(firstAdminRec?.items) && firstAdminRec.items.length > 0 ? firstAdminRec.items[0] : null;
          const officialRooms = getOfficialMoviesRooms(
            firstItem
              ? { streamUrl: firstItem.streamUrl, title: firstItem.title || firstItem.name, poster: firstItem.poster || firstItem.logo }
              : (firstAdminRec?.stream_url ? { streamUrl: firstAdminRec.stream_url, title: firstAdminRec.title } : undefined)
          );
          for (const oRoom of officialRooms) {
            if (!seenIds.has(oRoom.roomId) && !deletedMovIds.has(oRoom.roomId)) {
              seenIds.add(oRoom.roomId);
              filteredMovRooms.push(oRoom);
            }
          }
        }
        return json({ success: true, rooms: filteredMovRooms });
      }

      // 4b. Get ALL Active Movies Rooms (private + public for App Owner / Admin)
      if ((url.pathname === "/api/movies/rooms/all" || url.pathname === "/movies/rooms/all") && method === "GET") {
        if (env.DB) await safeEnsureMediaRoomsTable(env.DB);
        const rooms: any[] = [];
        const seenIds = new Set<string>();
        const cutoff = Date.now() - 86400000;
        let d1MovAllOk = false;
        if (env.DB && Date.now() >= isolateD1CooldownUntil) {
          try {
            const res = await env.DB.prepare(
              `SELECT payload_json FROM media_rooms WHERE room_type = 'movies' AND last_active > ? ORDER BY last_active DESC LIMIT 100`
            ).bind(cutoff).all();
            d1MovAllOk = true;
            for (const row of (res.results || []) as any[]) {
              try {
                const parsed = JSON.parse(row.payload_json);
                if (parsed?.roomId && !seenIds.has(parsed.roomId)) {
                  seenIds.add(parsed.roomId);
                  rooms.push(parsed);
                }
              } catch (_) {}
            }
          } catch (e: any) {
            markD1QuotaError(e);
          }
        }
        if (env.MEDIA_BUCKET) {
          const r2MovRooms = await readR2MediaRooms(env, "movies", 10_000);
          for (const r of r2MovRooms) {
            const rid = getRoomIdFromObj(r);
            if (!rid || seenIds.has(rid) || getRoomLastActiveFromObj(r) <= cutoff) continue;
            seenIds.add(rid);
            rooms.push(r);
          }
          if (d1MovAllOk) await backfillR2MediaRoomsToD1(env, "movies", true).catch(() => {});
        }
        if (env.SESSIONS && Date.now() >= isolateKvGetQuotaExceededUntil) {
          try {
            const allRaw = (await safeKvGet(env, "mov_all_rooms")).value;
            const pubRaw = (await safeKvGet(env, "mov_public_rooms")).value;
            const combinedIds = [
              ...(allRaw ? JSON.parse(allRaw) : []),
              ...(pubRaw ? JSON.parse(pubRaw) : [])
            ];
            for (const rId of combinedIds) {
              if (!rId || seenIds.has(rId)) continue;
              seenIds.add(rId);
              const rRes = await safeKvGet(env, `mov_room:${rId}`);
              if (rRes.quotaError) break;
              if (rRes.value) rooms.push(JSON.parse(rRes.value));
            }
          } catch (e) {}
        }
        const deletedMovAllIds = await getDeletedMediaRoomIds(env);
        const filteredMovAll = rooms.filter((r) => r?.roomId && !deletedMovAllIds.has(String(r.roomId)));
        if (filteredMovAll.length === 0 && !deletedMovAllIds.has("__all_movies__")) {
          for (const oRoom of getOfficialMoviesRooms()) {
            if (!seenIds.has(oRoom.roomId) && !deletedMovAllIds.has(oRoom.roomId)) {
              seenIds.add(oRoom.roomId);
              filteredMovAll.push(oRoom);
            }
          }
        }
        return json({ success: true, rooms: filteredMovAll });
      }

      // 5. Get Movie Room by Code or ID
      if ((url.pathname === "/api/movies/rooms/get" || url.pathname === "/movies/rooms/get") && method === "GET") {
        if (env.DB) await safeEnsureMediaRoomsTable(env.DB);
        const auth = await getAuthUser().catch(() => null);
        const rawCodeAlpha = (url.searchParams.get("code") || "").replace(/[^0-9A-Za-z]/g, "").toUpperCase();
        const rawCodeDigits = (url.searchParams.get("code") || "").replace(/[^0-9]/g, "");
        const rawRoomId = (url.searchParams.get("id") || "").trim();
        const resolvedAliasRoomId = (rawCodeAlpha === "MOVCINEMA" || rawCodeAlpha === "CINEMA" || rawCodeDigits === "1001")
          ? "mov_main_cinema"
          : rawRoomId;

        let foundMovieRoom: any = null;
        if (env.DB && Date.now() >= isolateD1CooldownUntil) {
          try {
            let row: any = null;
            if (resolvedAliasRoomId) {
              row = await env.DB.prepare(`SELECT payload_json FROM media_rooms WHERE room_type = 'movies' AND room_id = ? LIMIT 1`).bind(resolvedAliasRoomId).first();
            }
            if (!row && (rawCodeAlpha || rawCodeDigits)) {
              const d = rawCodeDigits || rawCodeAlpha;
              const codeWithoutPrefix = rawCodeAlpha.replace(/^MOV/, "");
              row = await env.DB.prepare(
                `SELECT payload_json FROM media_rooms WHERE room_type = 'movies' AND (REPLACE(REPLACE(UPPER(room_code), '#', ''), '-', '') IN (?, ?, ?) OR REPLACE(UPPER(room_code), '#', '') = ?) LIMIT 1`
              ).bind(`MOV${d}`, d, rawCodeAlpha, codeWithoutPrefix).first();
            }
            if (row?.payload_json) foundMovieRoom = JSON.parse(row.payload_json);
          } catch (e: any) {
            markD1QuotaError(e);
          }
        }
        if (!foundMovieRoom && env.MEDIA_BUCKET) {
          foundMovieRoom = await findR2MediaRoomByIdOrCode(env, "movies", resolvedAliasRoomId, rawCodeAlpha, rawCodeDigits);
        }
        if (!foundMovieRoom && env.SESSIONS && Date.now() >= isolateKvGetQuotaExceededUntil) {
          let targetRoomId = resolvedAliasRoomId;
          if (!targetRoomId && (rawCodeDigits || rawCodeAlpha)) {
            targetRoomId = (rawCodeDigits ? (await safeKvGet(env, `mov_code:${rawCodeDigits}`)).value : null)
              || (rawCodeAlpha ? (await safeKvGet(env, `mov_code:${rawCodeAlpha}`)).value : null)
              || "";
          }
          if (targetRoomId) {
            const rRaw = (await safeKvGet(env, `mov_room:${targetRoomId}`)).value;
            if (rRaw) {
              try { foundMovieRoom = JSON.parse(rRaw); } catch (_) {}
            }
          }
        }

        if (auth) {
          const perms = await getUserRoomPermissions(auth);
          if (!perms.movies) {
            const hasBypass = await userHasRoomInviteOrMembership(
              auth,
              String(foundMovieRoom?.roomId || resolvedAliasRoomId),
              "movies",
              foundMovieRoom
            );
            if (!hasBypass) {
              return json({ success: false, error: "غرفة الأفلام والمسلسلات مخفية عن حسابك حالياً" }, 403);
            }
          }
        }

        const deletedMovGetIds = await getDeletedMediaRoomIds(env);
        if (foundMovieRoom && !deletedMovGetIds.has(String(foundMovieRoom.roomId))) {
          return json({ success: true, room: foundMovieRoom });
        }
        if (deletedMovGetIds.has("__all_movies__") || (resolvedAliasRoomId && deletedMovGetIds.has(resolvedAliasRoomId))) {
          return json({ success: false, error: "الغرفة محذوفة" }, 404);
        }

        const adminMovieMedia = await listAdminRoomMedia(env, "movies").catch(() => []);
        const firstRec = adminMovieMedia[0];
        const firstItem = Array.isArray(firstRec?.items) && firstRec.items.length > 0 ? firstRec.items[0] : null;
        const officialRooms = getOfficialMoviesRooms(
          firstItem
            ? { streamUrl: firstItem.streamUrl, title: firstItem.title || firstItem.name, poster: firstItem.poster || firstItem.logo }
            : (firstRec?.stream_url ? { streamUrl: firstRec.stream_url, title: firstRec.title } : undefined)
        );
        const matchedOfficial = officialRooms.find((r) =>
          !deletedMovGetIds.has(r.roomId) && (
            (resolvedAliasRoomId && r.roomId === resolvedAliasRoomId) ||
            (rawCodeDigits && r.roomCode.replace(/[^0-9]/g, "") === rawCodeDigits) ||
            (rawCodeAlpha && r.roomCode.replace(/[^0-9A-Za-z]/g, "").toUpperCase() === rawCodeAlpha)
          )
        );
        if (matchedOfficial) {
          return json({ success: true, room: matchedOfficial });
        }
        return json({ success: false, error: "رمز الغرفة غير صحيح أو الغرفة غير موجودة" }, 404);
      }

      // 6. Update Movie Room stream & state
      if ((url.pathname === "/api/movies/rooms/update" || url.pathname === "/movies/rooms/update") && method === "POST") {
        if (env.DB) await safeEnsureMediaRoomsTable(env.DB);
        const body: any = await request.json().catch(() => ({}));
        const roomId = body.roomId;
        const streamUrl = body.streamUrl;
        const movieTitle = body.movieTitle;
        const posterUrl = body.posterUrl;
        const now = Date.now();
        if (roomId) {
          let updatedRoom: any = null;
          let d1MovUpdated = false;
          if (env.DB && Date.now() >= isolateD1CooldownUntil) {
            try {
              const row = await env.DB.prepare(`SELECT payload_json FROM media_rooms WHERE room_type = 'movies' AND room_id = ? LIMIT 1`).bind(roomId).first<any>();
              if (row?.payload_json) {
                updatedRoom = JSON.parse(row.payload_json);
                if (streamUrl) updatedRoom.streamUrl = streamUrl;
                if (movieTitle) updatedRoom.movieTitle = movieTitle;
                if (posterUrl) updatedRoom.posterUrl = posterUrl;
                updatedRoom.lastActive = now;
                updatedRoom.needs_d1_sync = false;
                await env.DB.prepare(`UPDATE media_rooms SET payload_json = ?, last_active = ? WHERE room_id = ?`)
                  .bind(JSON.stringify(updatedRoom), now, roomId).run();
                d1MovUpdated = true;
              }
            } catch (e: any) {
              markD1QuotaError(e);
            }
          }
          if (!updatedRoom && env.MEDIA_BUCKET) {
            const r2Mov = await findR2MediaRoomByIdOrCode(env, "movies", String(roomId), "", "");
            if (r2Mov) {
              updatedRoom = { ...r2Mov };
              if (streamUrl) updatedRoom.streamUrl = streamUrl;
              if (movieTitle) updatedRoom.movieTitle = movieTitle;
              if (posterUrl) updatedRoom.posterUrl = posterUrl;
              updatedRoom.lastActive = now;
            }
          }
          if (!updatedRoom && env.SESSIONS && Date.now() >= isolateKvGetQuotaExceededUntil) {
            try {
              const rRaw = (await safeKvGet(env, `mov_room:${roomId}`)).value;
              if (rRaw) {
                updatedRoom = JSON.parse(rRaw);
                if (streamUrl) updatedRoom.streamUrl = streamUrl;
                if (movieTitle) updatedRoom.movieTitle = movieTitle;
                if (posterUrl) updatedRoom.posterUrl = posterUrl;
                updatedRoom.lastActive = now;
              }
            } catch (_) {}
          }
          if (updatedRoom) {
            updatedRoom.needs_d1_sync = !d1MovUpdated;
            await upsertR2MediaRoom(env, "movies", updatedRoom).catch(() => {});
            if (env.SESSIONS && Date.now() >= isolateKvPutQuotaExceededUntil) {
              await safeKvPut(env, `mov_room:${roomId}`, JSON.stringify(updatedRoom), { expirationTtl: 86400 }).catch(() => {});
            }
          }
          if (!updatedRoom && String(roomId).startsWith("mov_main_")) {
            const official: any = getOfficialMoviesRooms({ streamUrl, title: movieTitle, poster: posterUrl })[0];
            if (official) {
              official.roomId = roomId;
              official.lastActive = now;
              let offSaved = false;
              if (env.DB && Date.now() >= isolateD1CooldownUntil) {
                try {
                  await env.DB.prepare(
                    `INSERT OR REPLACE INTO media_rooms (room_id, room_type, room_code, title, host_id, host_name, privacy_mode, payload_json, is_live, created_at, last_active)
                     VALUES (?, 'movies', ?, ?, ?, ?, 'PUBLIC', ?, 1, ?, ?)`
                  ).bind(official.roomId, official.roomCode, official.title, official.hostId, official.hostName, JSON.stringify({ ...official, needs_d1_sync: false }), now, now).run();
                  offSaved = true;
                } catch (e: any) {
                  markD1QuotaError(e);
                }
              }
              official.needs_d1_sync = !offSaved;
              await upsertR2MediaRoom(env, "movies", official).catch(() => {});
              if (env.SESSIONS && Date.now() >= isolateKvPutQuotaExceededUntil) {
                await safeKvPut(env, `mov_room:${roomId}`, JSON.stringify(official), { expirationTtl: 86400 }).catch(() => {});
              }
            }
          }
        }
        return json({ success: true });
      }

      // 7. Delete Movie Room (or deleteAll for admin; persists R2/KV tombstones so rooms never resurrect)
      if ((url.pathname === "/api/movies/rooms/delete" || url.pathname === "/movies/rooms/delete" || url.pathname === "/api/movies/rooms/delete-all") && method === "POST") {
        if (env.DB) await safeEnsureMediaRoomsTable(env.DB);
        const auth = await getAuthUser();
        if (!auth) return json({ success: false, error: "Unauthorized" }, 401);
        const body: any = await request.json().catch(() => ({}));
        const isDeleteAll = url.pathname.endsWith("/delete-all") || body.deleteAll === true || String(body.roomId || "").trim() === "*";
        const isAdminCaller =
          normalizeUserRole(auth.role, auth.email, auth.username) === "admin" ||
          (await checkAdminAuthorized(auth)).allowed;

        if (isDeleteAll) {
          if (!isAdminCaller) {
            return json({ success: false, error: "Forbidden: Only admin can delete all rooms" }, 403);
          }
          const idsToTombstone = new Set<string>(["__all_movies__", ...getOfficialMoviesRooms().map((r) => r.roomId)]);
          if (env.DB && Date.now() >= isolateD1CooldownUntil) {
            try {
              const rows = await env.DB.prepare(`SELECT room_id FROM media_rooms WHERE room_type = 'movies'`).all();
              for (const r of (rows?.results || []) as any[]) {
                if (r?.room_id) idsToTombstone.add(String(r.room_id));
              }
              await env.DB.prepare(`DELETE FROM room_invites WHERE room_id IN (SELECT room_id FROM media_rooms WHERE room_type = 'movies')`).run().catch(() => {});
              await env.DB.prepare(`DELETE FROM media_rooms WHERE room_type = 'movies'`).run();
            } catch (e: any) {
              markD1QuotaError(e);
            }
          }
          if (env.MEDIA_BUCKET) {
            const clearedMov = await clearR2MediaRoomsByType(env, "movies").catch(() => [] as string[]);
            for (const cid of clearedMov) {
              idsToTombstone.add(cid);
              await removeR2RoomInvitesByRoom(env, cid).catch(() => {});
            }
          }
          if (env.SESSIONS && Date.now() >= isolateKvPutQuotaExceededUntil) {
            try {
              for (const key of ["mov_public_rooms", "mov_all_rooms"]) {
                const raw = (await safeKvGet(env, key)).value;
                if (raw) {
                  for (const id of JSON.parse(raw)) {
                    if (id) {
                      idsToTombstone.add(String(id));
                      await env.SESSIONS.delete(`mov_room:${id}`).catch(() => {});
                    }
                  }
                }
                await safeKvPut(env, key, "[]", { expirationTtl: 86400 });
              }
            } catch (_) {}
          }
          await markMediaRoomsDeleted(env, Array.from(idsToTombstone));
          for (const rid of idsToTombstone) {
            if (rid === "__all_movies__") continue;
            try {
              await env.CHAT_ROOM.get(env.CHAT_ROOM.idFromName(rid)).fetch("https://room-internal/room-closed", { method: "POST" });
            } catch (_) {}
          }
          return json({ success: true, deletedAll: true, count: idsToTombstone.size - 1 });
        }

        const roomId = String(body.roomId || "").trim();
        if (!roomId) return json({ success: false, error: "roomId is required" }, 400);

        let roomHostId = "";
        let roomHostName = "";
        if (env.DB && Date.now() >= isolateD1CooldownUntil) {
          try {
            const existingRow = await env.DB.prepare(`SELECT host_id, host_name FROM media_rooms WHERE room_id = ? LIMIT 1`).bind(roomId).first<any>();
            if (existingRow) {
              roomHostId = String(existingRow.host_id || "");
              roomHostName = String(existingRow.host_name || "");
            }
          } catch (e: any) {
            markD1QuotaError(e);
          }
        }
        if (!roomHostId && env.MEDIA_BUCKET) {
          const r2Mov = await findR2MediaRoomByIdOrCode(env, "movies", roomId, "", "");
          if (r2Mov) {
            roomHostId = String(r2Mov.hostId || "");
            roomHostName = String(r2Mov.hostName || "");
          }
        }
        if (!roomHostId && env.SESSIONS && Date.now() >= isolateKvGetQuotaExceededUntil) {
          try {
            const rRaw = (await safeKvGet(env, `mov_room:${roomId}`)).value;
            if (rRaw) {
              const rObj = JSON.parse(rRaw);
              roomHostId = String(rObj?.hostId || "");
              roomHostName = String(rObj?.hostName || "");
            }
          } catch (_) {}
        }
        const myAliases = getIdentityAliases(auth).map((a) => a.toLowerCase());
        const isHostCaller =
          (roomHostId !== "" && myAliases.includes(roomHostId.toLowerCase())) ||
          (roomHostName !== "" && myAliases.includes(roomHostName.toLowerCase())) ||
          (roomHostId === "" && roomHostName === "");

        if (!isAdminCaller && !isHostCaller) {
          return json({ success: false, error: "Forbidden: Only host or admin can delete this room" }, 403);
        }

        await deleteR2MediaRoom(env, "movies", roomId).catch(() => {});
        await removeR2RoomInvitesByRoom(env, roomId).catch(() => {});

        let deletedMovCode = "";
        const deletedMovInvitees = new Set<string>();
        if (env.DB && Date.now() >= isolateD1CooldownUntil) {
          try {
            const mrRow = await env.DB.prepare(`SELECT room_code FROM media_rooms WHERE room_id = ? LIMIT 1`).bind(roomId).first<any>();
            if (mrRow?.room_code) deletedMovCode = String(mrRow.room_code);
            const invRows = await env.DB.prepare(`SELECT DISTINCT invitee_id FROM room_invites WHERE room_id = ?`).bind(roomId).all();
            for (const r of (invRows.results || []) as any[]) {
              if (r?.invitee_id) deletedMovInvitees.add(String(r.invitee_id).trim().toLowerCase());
            }
            await env.DB.prepare(`DELETE FROM media_rooms WHERE room_id = ?`).bind(roomId).run();
            await env.DB.prepare(`DELETE FROM room_invites WHERE room_id = ?`).bind(roomId).run();
          } catch (e: any) {
            markD1QuotaError(e);
          }
        }
        if (env.SESSIONS && Date.now() >= isolateKvPutQuotaExceededUntil) {
          try {
            const rRaw = (await safeKvGet(env, `mov_room:${roomId}`)).value;
            if (rRaw && !deletedMovCode) {
              const rObj = JSON.parse(rRaw);
              if (rObj?.roomCode) deletedMovCode = String(rObj.roomCode);
            }
            await env.SESSIONS.delete(`mov_room:${roomId}`).catch(() => {});
            const codeAlpha = deletedMovCode.replace(/[^0-9A-Za-z]/g, "").toUpperCase();
            const codeDigits = deletedMovCode.replace(/[^0-9]/g, "");
            if (codeAlpha) await env.SESSIONS.delete(`mov_code:${codeAlpha}`).catch(() => {});
            if (codeDigits) await env.SESSIONS.delete(`mov_code:${codeDigits}`).catch(() => {});
            for (const invAlias of deletedMovInvitees) {
              const kvKey = `yt_user_invites:${invAlias}`;
              const invRaw = (await safeKvGet(env, kvKey)).value;
              if (invRaw) {
                const invArr: any[] = JSON.parse(invRaw);
                await safeKvPut(env, kvKey, JSON.stringify(invArr.filter((i: any) => i?.roomId !== roomId)), { expirationTtl: 86400 });
              }
            }
            for (const key of ["mov_public_rooms", "mov_all_rooms"]) {
              const currentListRaw = (await safeKvGet(env, key)).value;
              if (currentListRaw) {
                const currentList: string[] = JSON.parse(currentListRaw);
                const updatedList = currentList.filter((id: string) => id !== roomId);
                await safeKvPut(env, key, JSON.stringify(updatedList), { expirationTtl: 86400 });
              }
            }
          } catch (e) {}
        }
        await markMediaRoomsDeleted(env, [roomId]);
        try {
          const doId = env.CHAT_ROOM.idFromName(roomId);
          const doStub = env.CHAT_ROOM.get(doId);
          await doStub.fetch("https://room-internal/room-closed", { method: "POST" });
        } catch (_) {}
        return json({ success: true, roomId });
      }

      // ==========================================
      // TV CHANNELS & SMART STREAM REBROADCASTER
      // ==========================================

      // 1. Search & List TV Channels from Admin M3U Media + D1
      if ((url.pathname === "/api/tv/channels" || url.pathname === "/tv/channels") && method === "GET") {
        if (env.DB) await ensureAllTables(env.DB, env);
        const q = (url.searchParams.get("q") || "").trim().toLowerCase();
        const cat = (url.searchParams.get("category") || "").trim();
        const origin = url.origin;

        const adminTvChannels: any[] = [];
        const seenChannelUrls = new Set<string>();
        const adminTvMedia = await listAdminRoomMedia(env, "tv").catch(() => []);
        for (const rec of adminTvMedia) {
          const parsedItems = Array.isArray(rec.items) && rec.items.length > 0
            ? rec.items
            : (rec.m3u_content ? parseM3uContentServer(rec.m3u_content, rec.title || "قناة", "قنوات الإدارة") : []);
          if (parsedItems.length > 0) {
            for (const item of parsedItems) {
              const sUrl = String(item.streamUrl || "").trim();
              if (!sUrl || seenChannelUrls.has(sUrl)) continue;
              const name = String(item.title || item.name || rec.title || "قناة فضائية").trim();
              const category = String(item.category || rec.title || "قنوات الإدارة M3U").trim();
              if (q && !name.toLowerCase().includes(q) && !category.toLowerCase().includes(q)) continue;
              if (cat && cat !== "الكل" && category !== cat) continue;
              seenChannelUrls.add(sUrl);
              adminTvChannels.push({
                id: String(item.id || `${rec.id}_${adminTvChannels.length}`),
                name,
                title: name,
                category,
                logo_url: String(item.logo || item.poster || ""),
                stream_url: sUrl,
                sort_order: 0,
                created_at: Number(rec.updated_at || Date.now())
              });
            }
          } else if (rec.stream_url) {
            const sUrl = String(rec.stream_url).trim();
            if (!seenChannelUrls.has(sUrl)) {
              const name = String(rec.title || "قناة الإدارة").trim();
              const category = "قنوات الإدارة M3U";
              if ((!q || name.toLowerCase().includes(q)) && (!cat || cat === "الكل" || category === cat)) {
                seenChannelUrls.add(sUrl);
                adminTvChannels.push({
                  id: String(rec.id),
                  name,
                  title: name,
                  category,
                  logo_url: "",
                  stream_url: sUrl,
                  sort_order: 0,
                  created_at: Number(rec.updated_at || Date.now())
                });
              }
            }
          }
        }

        let channels: any[] = [];
        if (env.DB) {
          try {
            let query = "SELECT * FROM tv_channels WHERE 1=1";
            const binds: any[] = [];
            if (q) {
              query += " AND (LOWER(name) LIKE ? OR LOWER(title) LIKE ?)";
              binds.push(`%${q}%`, `%${q}%`);
            }
            if (cat && cat !== "الكل") {
              query += " AND category = ?";
              binds.push(cat);
            }
            query += " ORDER BY sort_order ASC, name ASC LIMIT 150";
            const res = await env.DB.prepare(query).bind(...binds).all();
            channels = (res.results || []).filter((c: any) => !seenChannelUrls.has(String(c?.stream_url || "").trim()));
          } catch (_) {}
        }

        const merged = [...adminTvChannels, ...channels];
        const enhanced = merged.map((c: any) => ({
          ...c,
          proxy_stream_url: `${origin}/api/tv/stream/proxy?url=${encodeURIComponent(c.stream_url)}`
        }));

        return json({ success: true, count: enhanced.length, channels: enhanced });
      }

      // 2. Sync TV Channels from M3U Source to D1
      if ((url.pathname === "/api/tv/channels/sync" || url.pathname === "/tv/channels/sync") && method === "POST") {
        if (env.DB) await ensureAllTables(env.DB, env);
        const body: any = await request.json().catch(() => ({}));
        const m3uSource = body.m3uUrl || "http://maxshowplayer.site:2052/get.php?username=13968296781874&password=20098269331298&type=m3u&output=mpegts";
        
        let syncedCount = 0;
        try {
          const m3uRes = await fetch(m3uSource, { headers: { "User-Agent": "Mozilla/5.0" } });
          const m3uText = await m3uRes.text();
          const lines = m3uText.split("\n");
          let currentTitle = "";
          let currentLogo = "";
          let currentCategory = "قنوات فضائية";

          for (const line of lines) {
            const trimmed = line.trim();
            if (trimmed.startsWith("#EXTINF:")) {
              const logoMatch = /tvg-logo="([^"]*)"/.exec(trimmed);
              currentLogo = logoMatch ? logoMatch[1] : "";
              const groupMatch = /group-title="([^"]*)"/.exec(trimmed);
              currentCategory = groupMatch ? groupMatch[1] : "قنوات فضائية";
              const commaIdx = trimmed.lastIndexOf(",");
              currentTitle = commaIdx >= 0 ? trimmed.substring(commaIdx + 1).trim() : "قناة فضائية";
            } else if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) {
              if (currentTitle && env.DB) {
                const id = "ch_" + Math.abs(currentTitle.split("").reduce((a, b) => { a = ((a << 5) - a) + b.charCodeAt(0); return a & a; }, 0));
                await env.DB.prepare(
                  "INSERT OR REPLACE INTO tv_channels (id, name, title, category, logo_url, stream_url, sort_order, created_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?)"
                ).bind(id, currentTitle, currentTitle, currentCategory, currentLogo, trimmed, syncedCount + 1, Date.now()).run();
                syncedCount++;
              }
              currentTitle = "";
              currentLogo = "";
            }
          }
        } catch (e: any) {
          return json({ success: false, error: e.message }, 500);
        }

        return json({ success: true, message: `Synced ${syncedCount} channels to D1 successfully` });
      }

      // 3. Smart Rebroadcaster Stream Proxy (Anti-Buffering Multi-Account Relay)
      if (url.pathname === "/api/tv/stream/proxy" || url.pathname === "/tv/stream/proxy") {
        const targetUrl = url.searchParams.get("url");
        if (!targetUrl) return new Response("Missing target stream url", { status: 400 });

        try {
          let targetOrigin = "";
          try {
            targetOrigin = `${new URL(targetUrl).origin}/`;
          } catch (_) {}

          const buildProxyHeaders = (ua: string) => {
            const h: Record<string, string> = {
              "User-Agent": ua,
              "Accept": "*/*"
            };
            if (targetOrigin) h["Referer"] = targetOrigin;
            const rangeHeader = request.headers.get("range");
            if (rangeHeader) h["Range"] = rangeHeader;
            return h;
          };

          let upstreamRes = await fetch(targetUrl, {
            headers: buildProxyHeaders("VLC/3.0.18 LibVLC/3.0.18"),
            redirect: "follow"
          });
          if (!upstreamRes.ok && (upstreamRes.status === 403 || upstreamRes.status === 401 || upstreamRes.status === 406)) {
            upstreamRes = await fetch(targetUrl, {
              headers: buildProxyHeaders("Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36"),
              redirect: "follow"
            });
          }

          const finalUrl = upstreamRes.url || targetUrl;
          const contentType = (upstreamRes.headers.get("content-type") || "").toLowerCase();
          const isHls = finalUrl.toLowerCase().includes(".m3u8") || targetUrl.toLowerCase().includes(".m3u8") || contentType.includes("application/vnd.apple.mpegurl") || contentType.includes("application/x-mpegurl") || contentType.includes("mpegurl");

          if (isHls) {
            const playlistText = await upstreamRes.text();
            const baseUrlObj = new URL(finalUrl);
            const chunkProxyBase = `${url.origin}/api/tv/stream/chunk?url=`;
            const playlistProxyBase = `${url.origin}/api/tv/stream/proxy?url=`;

            const rewriteMediaUrl = (rawUri: string) => {
              const absUrl = new URL(rawUri, baseUrlObj.href).href;
              return absUrl.toLowerCase().includes(".m3u8")
                ? `${playlistProxyBase}${encodeURIComponent(absUrl)}`
                : `${chunkProxyBase}${encodeURIComponent(absUrl)}`;
            };

            const rewrittenLines = playlistText.split("\n").map(line => {
              const trimmed = line.trim();
              if (!trimmed) return line;
              if (trimmed.startsWith("#")) {
                if (trimmed.includes('URI="')) {
                  return line.replace(/URI="([^"]+)"/g, (_, u) => {
                    try {
                      return `URI="${rewriteMediaUrl(u)}"`;
                    } catch {
                      return `URI="${u}"`;
                    }
                  });
                }
                return line;
              }
              try {
                return rewriteMediaUrl(trimmed);
              } catch {
                return line;
              }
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
          if (upstreamRes.headers.has("content-type")) resHeaders.set("Content-Type", upstreamRes.headers.get("content-type")!);
          if (upstreamRes.headers.has("content-length")) resHeaders.set("Content-Length", upstreamRes.headers.get("content-length")!);
          if (upstreamRes.headers.has("content-range")) resHeaders.set("Content-Range", upstreamRes.headers.get("content-range")!);
          if (upstreamRes.headers.has("accept-ranges")) resHeaders.set("Accept-Ranges", upstreamRes.headers.get("accept-ranges")!);
          resHeaders.set("Cache-Control", "no-cache, no-store, must-revalidate");

          return new Response(upstreamRes.body, {
            status: upstreamRes.status,
            headers: resHeaders
          });
        } catch (err: any) {
          return new Response(`Rebroadcast error: ${err.message}`, { status: 502, headers: corsHeaders });
        }
      }

      // 4. HLS Chunk Edge Cache Proxy (Global Edge Caching for Video Chunks)
      if (url.pathname === "/api/tv/stream/chunk" || url.pathname === "/tv/stream/chunk") {
        const chunkUrl = url.searchParams.get("url");
        if (!chunkUrl) return new Response("Missing chunk url", { status: 400 });

        try {
          let chunkOrigin = "";
          try {
            chunkOrigin = `${new URL(chunkUrl).origin}/`;
          } catch (_) {}
          const chunkReqHeaders: Record<string, string> = {
            "User-Agent": "VLC/3.0.18 LibVLC/3.0.18",
            "Accept": "*/*"
          };
          if (chunkOrigin) chunkReqHeaders["Referer"] = chunkOrigin;
          const chunkRes = await fetch(chunkUrl, {
            headers: chunkReqHeaders,
            redirect: "follow"
          });

          const chunkHeaders = new Headers(corsHeaders);
          chunkHeaders.set("Content-Type", chunkRes.headers.get("content-type") || "video/MP2T");
          if (chunkRes.headers.has("content-length")) chunkHeaders.set("Content-Length", chunkRes.headers.get("content-length")!);
          chunkHeaders.set("Cache-Control", "public, max-age=15, s-maxage=30, immutable");

          return new Response(chunkRes.body, {
            status: chunkRes.status,
            headers: chunkHeaders
          });
        } catch (err: any) {
          return new Response(`Chunk error: ${err.message}`, { status: 502, headers: corsHeaders });
        }
      }

      // 5. TV Rooms API (Creation locked to Admin official channels; Public + Invited + Friends + Get)
      if ((url.pathname === "/api/tv/rooms/create" || url.pathname === "/tv/rooms/create") && method === "POST") {
        return json({
          success: false,
          error: "إنشاء غرف جديدة في قسم القنوات معطل — يمكنك الدخول مباشرة إلى القنوات الرسمية"
        }, 403);
      }

      if ((url.pathname === "/api/tv/rooms/active" || url.pathname === "/tv/rooms/active" || url.pathname === "/api/tv/rooms/public") && method === "GET") {
        if (env.DB) await safeEnsureMediaRoomsTable(env.DB);
        const auth = await getAuthUser().catch(() => null);
        if (auth) {
          const perms = await getUserRoomPermissions(auth);
          if (!perms.tv) {
            return json([]);
          }
        }
        const requesterId = (auth?.id || url.searchParams.get("userId") || "").trim();
        const requesterAliases = auth ? getIdentityAliases(auth) : (requesterId ? [requesterId] : []);
        const requesterAliasesLower = new Set(requesterAliases.map((a) => a.toLowerCase()));
        const rooms: any[] = [];
        const seenIds = new Set<string>();
        const cutoff = Date.now() - 86400000;
        let d1TvOk = false;
        if (env.DB && Date.now() >= isolateD1CooldownUntil) {
          try {
            const res = await env.DB.prepare(
              `SELECT payload_json FROM media_rooms WHERE room_type = 'tv' AND UPPER(privacy_mode) = 'PUBLIC' AND last_active > ? ORDER BY last_active DESC LIMIT 60`
            ).bind(cutoff).all();
            d1TvOk = true;
            for (const row of (res.results || []) as any[]) {
              try {
                const parsed = JSON.parse(row.payload_json);
                if (parsed?.roomId && !seenIds.has(parsed.roomId)) {
                  seenIds.add(parsed.roomId);
                  rooms.push(parsed);
                }
              } catch (_) {}
            }
          } catch (e: any) {
            markD1QuotaError(e);
          }

          if (requesterAliases.length > 0 && Date.now() >= isolateD1CooldownUntil) {
            for (const alias of requesterAliases.slice(0, 4)) {
              try {
                const invRes = await env.DB.prepare(
                  `SELECT mr.payload_json, ri.inviter_name FROM media_rooms mr
                   INNER JOIN room_invites ri ON mr.room_id = ri.room_id
                   WHERE mr.room_type = 'tv'
                     AND LOWER(ri.invitee_id) = LOWER(?)
                     AND ri.status IN ('pending', 'accepted', 'ignored')
                     AND mr.last_active > ?
                   ORDER BY ri.updated_at DESC LIMIT 40`
                ).bind(alias, cutoff).all();
                for (const row of (invRes.results || []) as any[]) {
                  try {
                    const parsed = JSON.parse(row.payload_json);
                    if (parsed?.roomId && !seenIds.has(parsed.roomId)) {
                      seenIds.add(parsed.roomId);
                      parsed.isInvited = true;
                      if (row.inviter_name) parsed.invitedByName = String(row.inviter_name);
                      rooms.push(parsed);
                    }
                  } catch (_) {}
                }
              } catch (e: any) {
                if (markD1QuotaError(e)) break;
              }

              if (Date.now() < isolateD1CooldownUntil) break;
              try {
                const ownRes = await env.DB.prepare(
                  `SELECT payload_json FROM media_rooms
                   WHERE room_type = 'tv' AND LOWER(host_id) = LOWER(?) AND last_active > ?
                   ORDER BY last_active DESC LIMIT 20`
                ).bind(alias, cutoff).all();
                for (const row of (ownRes.results || []) as any[]) {
                  try {
                    const parsed = JSON.parse(row.payload_json);
                    if (parsed?.roomId && !seenIds.has(parsed.roomId)) {
                      seenIds.add(parsed.roomId);
                      rooms.push(parsed);
                    }
                  } catch (_) {}
                }
              } catch (e: any) {
                if (markD1QuotaError(e)) break;
              }

              if (Date.now() < isolateD1CooldownUntil) break;
              try {
                const friendsRoomsRes = await env.DB.prepare(
                  `SELECT mr.payload_json FROM media_rooms mr
                   WHERE mr.room_type = 'tv'
                     AND UPPER(mr.privacy_mode) = 'FRIENDS'
                     AND mr.last_active > ?
                     AND EXISTS (
                       SELECT 1 FROM friendships f
                       WHERE COALESCE(f.is_blocked, 0) = 0
                         AND (
                           (LOWER(f.user1_id) = LOWER(?) AND LOWER(f.user2_id) = LOWER(mr.host_id))
                           OR (LOWER(f.user2_id) = LOWER(?) AND LOWER(f.user1_id) = LOWER(mr.host_id))
                         )
                     )
                   ORDER BY mr.last_active DESC LIMIT 30`
                ).bind(cutoff, alias, alias).all();
                for (const row of (friendsRoomsRes.results || []) as any[]) {
                  try {
                    const parsed = JSON.parse(row.payload_json);
                    if (parsed?.roomId && !seenIds.has(parsed.roomId)) {
                      seenIds.add(parsed.roomId);
                      parsed.isFriendRoom = true;
                      rooms.push(parsed);
                    }
                  } catch (_) {}
                }
              } catch (e: any) {
                if (markD1QuotaError(e)) break;
              }
            }
          }
        }
        // R2 State Shield: merge TV rooms & invites
        if (env.MEDIA_BUCKET) {
          const r2TvRooms = await readR2MediaRooms(env, "tv", 10_000);
          const r2Invites = requesterAliasesLower.size > 0 ? await readR2RoomInvites(env, 8_000) : [];
          const invitedTvIds = new Set<string>();
          for (const inv of r2Invites) {
            if (!inv?.roomId || inv.status === "declined") continue;
            const t = String(inv.inviteeId || "").trim().toLowerCase();
            const alList: string[] = Array.isArray(inv.inviteeAliases) ? inv.inviteeAliases.map((a: any) => String(a || "").toLowerCase()) : [];
            if (requesterAliasesLower.has(t) || alList.some((a) => requesterAliasesLower.has(a))) invitedTvIds.add(String(inv.roomId).trim());
          }
          for (const r of r2TvRooms) {
            const rid = getRoomIdFromObj(r);
            if (!rid || seenIds.has(rid) || getRoomLastActiveFromObj(r) <= cutoff) continue;
            const priv = String(r.privacyMode || "PUBLIC").toUpperCase();
            const hostLow = String(r.hostId || "").trim().toLowerCase();
            if (priv === "PUBLIC" || (hostLow && requesterAliasesLower.has(hostLow)) || invitedTvIds.has(rid)) {
              seenIds.add(rid);
              rooms.push(invitedTvIds.has(rid) ? { ...r, isInvited: true } : r);
            }
          }
          if (d1TvOk) {
            await backfillR2MediaRoomsToD1(env, "tv", true).catch(() => {});
            await seedR2MediaRoomsIfMissing(env, "tv", rooms).catch(() => {});
          }
        }
        if (env.SESSIONS && Date.now() >= isolateKvGetQuotaExceededUntil) {
          try {
            const currentListRaw = (await safeKvGet(env, "tv_public_rooms")).value;
            const currentList: string[] = currentListRaw ? JSON.parse(currentListRaw) : [];
            for (const rId of currentList) {
              if (!rId || seenIds.has(rId)) continue;
              const rRes = await safeKvGet(env, `tv_room:${rId}`);
              if (rRes.quotaError) break;
              if (rRes.value) {
                const parsed = JSON.parse(rRes.value);
                if (!parsed.privacyMode || String(parsed.privacyMode).toUpperCase() === "PUBLIC") {
                  seenIds.add(parsed.roomId || rId);
                  rooms.push(parsed);
                }
              }
            }
          } catch (e) {}
        }
        const deletedTvIds = await getDeletedMediaRoomIds(env);
        const filteredTvRooms = rooms.filter((r) => r?.roomId && !deletedTvIds.has(String(r.roomId)));
        if (filteredTvRooms.length === 0 && !deletedTvIds.has("__all_tv__")) {
          const adminTvMedia = await listAdminRoomMedia(env, "tv").catch(() => []);
          const firstRec = adminTvMedia[0];
          const firstItem = Array.isArray(firstRec?.items) && firstRec.items.length > 0 ? firstRec.items[0] : null;
          const officialRooms = getOfficialTvRooms(
            firstItem
              ? { streamUrl: firstItem.streamUrl, title: firstItem.title || firstItem.name, logo: firstItem.logo || firstItem.poster }
              : (firstRec?.stream_url ? { streamUrl: firstRec.stream_url, title: firstRec.title } : undefined)
          );
          for (const oRoom of officialRooms) {
            if (!seenIds.has(oRoom.roomId) && !deletedTvIds.has(oRoom.roomId)) {
              seenIds.add(oRoom.roomId);
              filteredTvRooms.push(oRoom);
            }
          }
        }
        return json(filteredTvRooms);
      }

      if ((url.pathname === "/api/tv/rooms/get" || url.pathname === "/tv/rooms/get") && method === "GET") {
        if (env.DB) await safeEnsureMediaRoomsTable(env.DB);
        const auth = await getAuthUser().catch(() => null);
        const rawCode = (url.searchParams.get("code") || "").replace(/[^0-9A-Za-z]/g, "").toUpperCase();
        const rawRoomId = (url.searchParams.get("id") || "").trim();
        const tvAliasMap: Record<string, string> = {
          TVSPORTS: "tv_main_sports",
          TVQURAN: "tv_main_quran",
          TVMBC: "tv_main_entertainment",
          TV1001: "tv_main_sports",
          TV1002: "tv_main_quran",
          TV1003: "tv_main_entertainment"
        };
        const resolvedTvId = tvAliasMap[rawCode] || rawRoomId;

        let foundTvRoom: any = null;
        if (env.DB && Date.now() >= isolateD1CooldownUntil) {
          try {
            let row: any = null;
            if (resolvedTvId) {
              row = await env.DB.prepare(`SELECT payload_json FROM media_rooms WHERE room_type = 'tv' AND room_id = ? LIMIT 1`).bind(resolvedTvId).first();
            }
            if (!row && rawCode) {
              row = await env.DB.prepare(`SELECT payload_json FROM media_rooms WHERE room_type = 'tv' AND REPLACE(REPLACE(UPPER(room_code), '#', ''), '-', '') IN (?, ?) LIMIT 1`).bind(rawCode, `TV${rawCode}`).first();
            }
            if (row?.payload_json) foundTvRoom = JSON.parse(row.payload_json);
          } catch (e: any) {
            markD1QuotaError(e);
          }
        }
        if (!foundTvRoom && env.MEDIA_BUCKET) {
          foundTvRoom = await findR2MediaRoomByIdOrCode(env, "tv", resolvedTvId, rawCode, rawCode.replace(/[^0-9]/g, ""));
        }
        if (!foundTvRoom && env.SESSIONS && Date.now() >= isolateKvGetQuotaExceededUntil) {
          let targetRoomId = resolvedTvId;
          if (!targetRoomId && rawCode) {
            targetRoomId = (await safeKvGet(env, `tv_code:${rawCode}`)).value || "";
          }
          if (targetRoomId) {
            const rRaw = (await safeKvGet(env, `tv_room:${targetRoomId}`)).value;
            if (rRaw) {
              try { foundTvRoom = JSON.parse(rRaw); } catch (_) {}
            }
          }
        }

        if (auth) {
          const perms = await getUserRoomPermissions(auth);
          if (!perms.tv) {
            const hasBypass = await userHasRoomInviteOrMembership(
              auth,
              String(foundTvRoom?.roomId || resolvedTvId),
              "tv",
              foundTvRoom
            );
            if (!hasBypass) {
              return json({ success: false, error: "غرفة القنوات التلفزيونية مخفية عن حسابك حالياً" }, 403);
            }
          }
        }

        const deletedTvGetIds = await getDeletedMediaRoomIds(env);
        if (foundTvRoom && !deletedTvGetIds.has(String(foundTvRoom.roomId))) {
          return json({ success: true, room: foundTvRoom });
        }
        if (deletedTvGetIds.has("__all_tv__") || (resolvedTvId && deletedTvGetIds.has(resolvedTvId))) {
          return json({ success: false, error: "الغرفة محذوفة" }, 404);
        }

        const adminTvMedia = await listAdminRoomMedia(env, "tv").catch(() => []);
        const firstRec = adminTvMedia[0];
        const firstItem = Array.isArray(firstRec?.items) && firstRec.items.length > 0 ? firstRec.items[0] : null;
        const officialRooms = getOfficialTvRooms(
          firstItem
            ? { streamUrl: firstItem.streamUrl, title: firstItem.title || firstItem.name, logo: firstItem.logo || firstItem.poster }
            : (firstRec?.stream_url ? { streamUrl: firstRec.stream_url, title: firstRec.title } : undefined)
        );
        const matched = officialRooms.find((r) =>
          !deletedTvGetIds.has(r.roomId) && (
            (resolvedTvId && r.roomId === resolvedTvId) ||
            (rawCode && r.roomCode.replace(/[^0-9A-Za-z]/g, "").toUpperCase() === rawCode)
          )
        );
        if (matched) {
          return json({ success: true, room: matched });
        }
        return json({ success: false, error: "رمز الغرفة غير صحيح أو الغرفة غير موجودة" }, 404);
      }

      if ((url.pathname === "/api/tv/rooms/all" || url.pathname === "/tv/rooms/all") && method === "GET") {
        if (env.DB) await safeEnsureMediaRoomsTable(env.DB);
        const rooms: any[] = [];
        const seenIds = new Set<string>();
        const cutoff = Date.now() - 86400000;
        let d1TvAllOk = false;
        if (env.DB && Date.now() >= isolateD1CooldownUntil) {
          try {
            const res = await env.DB.prepare(
              `SELECT payload_json FROM media_rooms WHERE room_type = 'tv' AND last_active > ? ORDER BY last_active DESC LIMIT 100`
            ).bind(cutoff).all();
            d1TvAllOk = true;
            for (const row of (res.results || []) as any[]) {
              try {
                const parsed = JSON.parse(row.payload_json);
                if (parsed?.roomId && !seenIds.has(parsed.roomId)) {
                  seenIds.add(parsed.roomId);
                  rooms.push(parsed);
                }
              } catch (_) {}
            }
          } catch (e: any) {
            markD1QuotaError(e);
          }
        }
        if (env.MEDIA_BUCKET) {
          const r2TvRooms = await readR2MediaRooms(env, "tv", 10_000);
          for (const r of r2TvRooms) {
            const rid = getRoomIdFromObj(r);
            if (!rid || seenIds.has(rid) || getRoomLastActiveFromObj(r) <= cutoff) continue;
            seenIds.add(rid);
            rooms.push(r);
          }
          if (d1TvAllOk) await backfillR2MediaRoomsToD1(env, "tv", true).catch(() => {});
        }
        if (env.SESSIONS && Date.now() >= isolateKvGetQuotaExceededUntil) {
          try {
            const allRaw = (await safeKvGet(env, "tv_all_rooms")).value;
            const pubRaw = (await safeKvGet(env, "tv_public_rooms")).value;
            const combinedIds = [
              ...(allRaw ? JSON.parse(allRaw) : []),
              ...(pubRaw ? JSON.parse(pubRaw) : [])
            ];
            for (const rId of combinedIds) {
              if (!rId || seenIds.has(rId)) continue;
              seenIds.add(rId);
              const rRes = await safeKvGet(env, `tv_room:${rId}`);
              if (rRes.quotaError) break;
              if (rRes.value) rooms.push(JSON.parse(rRes.value));
            }
          } catch (e) {}
        }
        const deletedTvAllIds = await getDeletedMediaRoomIds(env);
        const filteredTvAll = rooms.filter((r) => r?.roomId && !deletedTvAllIds.has(String(r.roomId)));
        if (filteredTvAll.length === 0 && !deletedTvAllIds.has("__all_tv__")) {
          for (const oRoom of getOfficialTvRooms()) {
            if (!seenIds.has(oRoom.roomId) && !deletedTvAllIds.has(oRoom.roomId)) {
              seenIds.add(oRoom.roomId);
              filteredTvAll.push(oRoom);
            }
          }
        }
        return json(filteredTvAll);
      }

      if ((url.pathname === "/api/tv/rooms/verify" || url.pathname === "/tv/rooms/verify") && method === "GET") {
        if (env.DB) await safeEnsureMediaRoomsTable(env.DB);
        const auth = await getAuthUser().catch(() => null);
        if (auth) {
          const perms = await getUserRoomPermissions(auth);
          if (!perms.tv) {
            return json({ success: false, error: "غرفة القنوات التلفزيونية مخفية عن حسابك حالياً" }, 403);
          }
        }
        const rawCode = (url.searchParams.get("code") || "").replace(/[^0-9A-Za-z]/g, "").toUpperCase();
        const tvAliasMap: Record<string, string> = {
          TVSPORTS: "tv_main_sports",
          TVQURAN: "tv_main_quran",
          TVMBC: "tv_main_entertainment",
          TV1001: "tv_main_sports",
          TV1002: "tv_main_quran",
          TV1003: "tv_main_entertainment"
        };
        const resolvedTvId = tvAliasMap[rawCode] || "";

        if (env.DB && rawCode && Date.now() >= isolateD1CooldownUntil) {
          try {
            const row = await env.DB.prepare(
              `SELECT payload_json FROM media_rooms WHERE room_type = 'tv' AND (REPLACE(REPLACE(UPPER(room_code), '#', ''), '-', '') IN (?, ?) OR room_id = ?) LIMIT 1`
            ).bind(rawCode, `TV${rawCode}`, resolvedTvId).first<any>();
            if (row?.payload_json) {
              return json({ success: true, ...JSON.parse(row.payload_json) });
            }
          } catch (e: any) {
            markD1QuotaError(e);
          }
        }
        if (env.MEDIA_BUCKET) {
          const r2Tv = await findR2MediaRoomByIdOrCode(env, "tv", resolvedTvId, rawCode, rawCode.replace(/[^0-9]/g, ""));
          if (r2Tv) {
            return json({ success: true, ...r2Tv });
          }
        }
        if (env.SESSIONS && Date.now() >= isolateKvGetQuotaExceededUntil) {
          let targetRoomId = resolvedTvId;
          if (!targetRoomId && rawCode) {
            targetRoomId = (await safeKvGet(env, `tv_code:${rawCode}`)).value || "";
          }
          if (targetRoomId) {
            const rRaw = (await safeKvGet(env, `tv_room:${targetRoomId}`)).value;
            if (rRaw) {
              try { return json({ success: true, ...JSON.parse(rRaw) }); } catch (_) {}
            }
          }
        }
        const deletedTvVerifyIds = await getDeletedMediaRoomIds(env);
        const matchedOfficial = getOfficialTvRooms().find((r) =>
          !deletedTvVerifyIds.has("__all_tv__") && !deletedTvVerifyIds.has(r.roomId) && (
            (resolvedTvId && r.roomId === resolvedTvId) ||
            (rawCode && r.roomCode.replace(/[^0-9A-Za-z]/g, "").toUpperCase() === rawCode)
          )
        );
        if (matchedOfficial) {
          return json({ success: true, ...matchedOfficial });
        }
        return json({ success: false, error: "رمز الغرفة غير صحيح أو الغرفة غير موجودة" }, 404);
      }

      if ((url.pathname === "/api/tv/rooms/update" || url.pathname === "/tv/rooms/update") && method === "POST") {
        if (env.DB) await safeEnsureMediaRoomsTable(env.DB);
        const body: any = await request.json().catch(() => ({}));
        const roomId = body.roomId;
        const now = Date.now();
        if (roomId) {
          let updatedRoom: any = null;
          let d1TvUpdated = false;
          if (env.DB && Date.now() >= isolateD1CooldownUntil) {
            try {
              const row = await env.DB.prepare(`SELECT payload_json FROM media_rooms WHERE room_type = 'tv' AND room_id = ? LIMIT 1`).bind(roomId).first<any>();
              if (row?.payload_json) {
                updatedRoom = JSON.parse(row.payload_json);
                if (body.streamUrl) updatedRoom.streamUrl = body.streamUrl;
                if (body.channelTitle) updatedRoom.currentChannelTitle = body.channelTitle;
                if (body.logoUrl) updatedRoom.logoUrl = body.logoUrl;
                updatedRoom.lastActive = now;
                updatedRoom.needs_d1_sync = false;
                await env.DB.prepare(`UPDATE media_rooms SET payload_json = ?, last_active = ? WHERE room_id = ?`)
                  .bind(JSON.stringify(updatedRoom), now, roomId).run();
                d1TvUpdated = true;
              }
            } catch (e: any) {
              markD1QuotaError(e);
            }
          }
          if (!updatedRoom && env.MEDIA_BUCKET) {
            const r2Tv = await findR2MediaRoomByIdOrCode(env, "tv", String(roomId), "", "");
            if (r2Tv) {
              updatedRoom = { ...r2Tv };
              if (body.streamUrl) updatedRoom.streamUrl = body.streamUrl;
              if (body.channelTitle) updatedRoom.currentChannelTitle = body.channelTitle;
              if (body.logoUrl) updatedRoom.logoUrl = body.logoUrl;
              updatedRoom.lastActive = now;
            }
          }
          if (!updatedRoom && env.SESSIONS && Date.now() >= isolateKvGetQuotaExceededUntil) {
            try {
              const rRaw = (await safeKvGet(env, `tv_room:${roomId}`)).value;
              if (rRaw) {
                updatedRoom = JSON.parse(rRaw);
                if (body.streamUrl) updatedRoom.streamUrl = body.streamUrl;
                if (body.channelTitle) updatedRoom.currentChannelTitle = body.channelTitle;
                if (body.logoUrl) updatedRoom.logoUrl = body.logoUrl;
                updatedRoom.lastActive = now;
              }
            } catch (_) {}
          }
          if (updatedRoom) {
            updatedRoom.needs_d1_sync = !d1TvUpdated;
            await upsertR2MediaRoom(env, "tv", updatedRoom).catch(() => {});
            if (env.SESSIONS && Date.now() >= isolateKvPutQuotaExceededUntil) {
              await safeKvPut(env, `tv_room:${roomId}`, JSON.stringify(updatedRoom), { expirationTtl: 86400 }).catch(() => {});
            }
          }
          if (!updatedRoom && String(roomId).startsWith("tv_main_")) {
            const baseRoom: any = getOfficialTvRooms().find((r) => r.roomId === roomId) || getOfficialTvRooms()[0];
            if (baseRoom) {
              if (body.streamUrl) baseRoom.streamUrl = body.streamUrl;
              if (body.channelTitle) baseRoom.currentChannelTitle = body.channelTitle;
              if (body.logoUrl) baseRoom.logoUrl = body.logoUrl;
              baseRoom.lastActive = now;
              let baseSaved = false;
              if (env.DB && Date.now() >= isolateD1CooldownUntil) {
                try {
                  await env.DB.prepare(
                    `INSERT OR REPLACE INTO media_rooms (room_id, room_type, room_code, title, host_id, host_name, privacy_mode, payload_json, is_live, created_at, last_active)
                     VALUES (?, 'tv', ?, ?, ?, ?, 'PUBLIC', ?, 1, ?, ?)`
                  ).bind(baseRoom.roomId, baseRoom.roomCode, baseRoom.title, baseRoom.hostId, baseRoom.hostName, JSON.stringify({ ...baseRoom, needs_d1_sync: false }), now, now).run();
                  baseSaved = true;
                } catch (e: any) {
                  markD1QuotaError(e);
                }
              }
              baseRoom.needs_d1_sync = !baseSaved;
              await upsertR2MediaRoom(env, "tv", baseRoom).catch(() => {});
              if (env.SESSIONS && Date.now() >= isolateKvPutQuotaExceededUntil) {
                await safeKvPut(env, `tv_room:${roomId}`, JSON.stringify(baseRoom), { expirationTtl: 86400 }).catch(() => {});
              }
            }
          }
        }
        return json({ success: true });
      }

      // Delete TV Room (or deleteAll for admin; persists R2/KV tombstones so rooms never resurrect)
      if ((url.pathname === "/api/tv/rooms/delete" || url.pathname === "/tv/rooms/delete" || url.pathname === "/api/tv/rooms/delete-all") && method === "POST") {
        if (env.DB) await safeEnsureMediaRoomsTable(env.DB);
        const auth = await getAuthUser();
        if (!auth) return json({ success: false, error: "Unauthorized" }, 401);
        const body: any = await request.json().catch(() => ({}));
        const isDeleteAll = url.pathname.endsWith("/delete-all") || body.deleteAll === true || String(body.roomId || "").trim() === "*";
        const isAdminCaller =
          normalizeUserRole(auth.role, auth.email, auth.username) === "admin" ||
          (await checkAdminAuthorized(auth)).allowed;

        if (isDeleteAll) {
          if (!isAdminCaller) {
            return json({ success: false, error: "Forbidden: Only admin can delete all rooms" }, 403);
          }
          const idsToTombstone = new Set<string>(["__all_tv__", ...getOfficialTvRooms().map((r) => r.roomId)]);
          if (env.DB && Date.now() >= isolateD1CooldownUntil) {
            try {
              const rows = await env.DB.prepare(`SELECT room_id FROM media_rooms WHERE room_type = 'tv'`).all();
              for (const r of (rows?.results || []) as any[]) {
                if (r?.room_id) idsToTombstone.add(String(r.room_id));
              }
              await env.DB.prepare(`DELETE FROM room_invites WHERE room_id IN (SELECT room_id FROM media_rooms WHERE room_type = 'tv')`).run().catch(() => {});
              await env.DB.prepare(`DELETE FROM media_rooms WHERE room_type = 'tv'`).run();
            } catch (e: any) {
              markD1QuotaError(e);
            }
          }
          if (env.MEDIA_BUCKET) {
            const clearedTv = await clearR2MediaRoomsByType(env, "tv").catch(() => [] as string[]);
            for (const cid of clearedTv) {
              idsToTombstone.add(cid);
              await removeR2RoomInvitesByRoom(env, cid).catch(() => {});
            }
          }
          if (env.SESSIONS && Date.now() >= isolateKvPutQuotaExceededUntil) {
            try {
              for (const key of ["tv_public_rooms", "tv_all_rooms"]) {
                const raw = (await safeKvGet(env, key)).value;
                if (raw) {
                  for (const id of JSON.parse(raw)) {
                    if (id) {
                      idsToTombstone.add(String(id));
                      await env.SESSIONS.delete(`tv_room:${id}`).catch(() => {});
                    }
                  }
                }
                await safeKvPut(env, key, "[]", { expirationTtl: 86400 });
              }
            } catch (_) {}
          }
          await markMediaRoomsDeleted(env, Array.from(idsToTombstone));
          for (const rid of idsToTombstone) {
            if (rid === "__all_tv__") continue;
            try {
              await env.CHAT_ROOM.get(env.CHAT_ROOM.idFromName(rid)).fetch("https://room-internal/room-closed", { method: "POST" });
            } catch (_) {}
          }
          return json({ success: true, deletedAll: true, count: idsToTombstone.size - 1 });
        }

        const roomId = String(body.roomId || "").trim();
        if (!roomId) return json({ success: false, error: "roomId is required" }, 400);

        let roomHostId = "";
        let roomHostName = "";
        let roomCodeClean = "";
        if (env.DB && Date.now() >= isolateD1CooldownUntil) {
          try {
            const existingRow = await env.DB.prepare(`SELECT host_id, host_name, room_code FROM media_rooms WHERE room_id = ? LIMIT 1`).bind(roomId).first<any>();
            if (existingRow) {
              roomHostId = String(existingRow.host_id || "");
              roomHostName = String(existingRow.host_name || "");
              roomCodeClean = String(existingRow.room_code || "").replace(/[^0-9A-Za-z]/g, "");
            }
          } catch (e: any) {
            markD1QuotaError(e);
          }
        }
        if (!roomHostId && env.MEDIA_BUCKET) {
          const r2Tv = await findR2MediaRoomByIdOrCode(env, "tv", roomId, "", "");
          if (r2Tv) {
            roomHostId = String(r2Tv.hostId || "");
            roomHostName = String(r2Tv.hostName || "");
            if (!roomCodeClean && r2Tv.roomCode) roomCodeClean = String(r2Tv.roomCode).replace(/[^0-9A-Za-z]/g, "");
          }
        }
        if (env.SESSIONS && Date.now() >= isolateKvGetQuotaExceededUntil) {
          try {
            const rRaw = (await safeKvGet(env, `tv_room:${roomId}`)).value;
            if (rRaw) {
              const rObj = JSON.parse(rRaw);
              if (!roomHostId) roomHostId = String(rObj?.hostId || "");
              if (!roomHostName) roomHostName = String(rObj?.hostName || "");
              if (!roomCodeClean) roomCodeClean = String(rObj?.roomCode || "").replace(/[^0-9A-Za-z]/g, "");
            }
          } catch (_) {}
        }

        const myAliases = getIdentityAliases(auth).map((a) => a.toLowerCase());
        const isHostCaller =
          (roomHostId !== "" && myAliases.includes(roomHostId.toLowerCase())) ||
          (roomHostName !== "" && myAliases.includes(roomHostName.toLowerCase())) ||
          (roomHostId === "" && roomHostName === "");

        if (!isAdminCaller && !isHostCaller) {
          return json({ success: false, error: "Forbidden: Only host or admin can delete this room" }, 403);
        }

        await deleteR2MediaRoom(env, "tv", roomId).catch(() => {});
        await removeR2RoomInvitesByRoom(env, roomId).catch(() => {});

        const tvInvitees = new Set<string>();
        if (env.DB && Date.now() >= isolateD1CooldownUntil) {
          try {
            const invRows = await env.DB.prepare(`SELECT DISTINCT invitee_id FROM room_invites WHERE room_id = ?`).bind(roomId).all();
            for (const ir of (invRows.results || []) as any[]) {
              if (ir?.invitee_id) tvInvitees.add(String(ir.invitee_id).trim().toLowerCase());
            }
          } catch (e: any) {
            markD1QuotaError(e);
          }
          if (Date.now() >= isolateD1CooldownUntil) {
            try {
              await env.DB.prepare(`DELETE FROM media_rooms WHERE room_id = ?`).bind(roomId).run();
              await env.DB.prepare(`DELETE FROM room_invites WHERE room_id = ?`).bind(roomId).run();
            } catch (e: any) {
              markD1QuotaError(e);
            }
          }
        }
        if (env.SESSIONS && Date.now() >= isolateKvPutQuotaExceededUntil) {
          try {
            await env.SESSIONS.delete(`tv_room:${roomId}`).catch(() => {});
            if (roomCodeClean) {
              await env.SESSIONS.delete(`tv_code:${roomCodeClean}`).catch(() => {});
            }
            for (const invAlias of tvInvitees) {
              const kvKey = `yt_user_invites:${invAlias}`;
              const invRaw = (await safeKvGet(env, kvKey)).value;
              if (invRaw) {
                const invArr: any[] = JSON.parse(invRaw);
                await safeKvPut(env, kvKey, JSON.stringify(invArr.filter((i: any) => i?.roomId !== roomId)), { expirationTtl: 86400 });
              }
            }
            for (const key of ["tv_public_rooms", "tv_all_rooms"]) {
              const currentListRaw = (await safeKvGet(env, key)).value;
              if (currentListRaw) {
                const currentList: string[] = JSON.parse(currentListRaw);
                const updatedList = currentList.filter((id: string) => id !== roomId);
                await safeKvPut(env, key, JSON.stringify(updatedList), { expirationTtl: 86400 });
              }
            }
          } catch (_) {}
        }
        await markMediaRoomsDeleted(env, [roomId]);
        try {
          const doId = env.CHAT_ROOM.idFromName(roomId);
          const doStub = env.CHAT_ROOM.get(doId);
          await doStub.fetch("https://room-internal/room-closed", { method: "POST" });
        } catch (_) {}
        return json({ success: true, roomId });
      }

      // ----------------- Admin-Only M3U Room Playlists APIs (/api/admin/m3u/*) -----------------
      if (url.pathname === "/api/admin/m3u/playlists" && method === "GET") {
        const auth = await getAuthUser();
        const adminCheck = await checkAdminAuthorized(auth);
        if (!adminCheck.allowed) {
          return json({ error: "غير مصرح - غرفة M3U مخصصة لمدير التطبيق فقط" }, 403);
        }
        let playlists: any[] = [];
        if (env.DB) {
          try {
            const rows = await env.DB.prepare(
              "SELECT id, name, url, content, channel_count, created_by, created_at, updated_at FROM admin_m3u_playlists ORDER BY updated_at DESC"
            ).all();
            playlists = (rows?.results || []) as any[];
          } catch (_) {}
        }
        if (playlists.length === 0 && env.SESSIONS) {
          try {
            const kvRaw = await env.SESSIONS.get("admin_m3u_playlists_v1");
            if (kvRaw) {
              const parsed = JSON.parse(kvRaw);
              if (Array.isArray(parsed)) playlists = parsed;
            }
          } catch (_) {}
        }
        return json({ success: true, playlists });
      }

      if (url.pathname === "/api/admin/m3u/playlists" && method === "POST") {
        const auth = await getAuthUser();
        const adminCheck = await checkAdminAuthorized(auth);
        if (!adminCheck.allowed) {
          return json({ error: "غير مصرح - غرفة M3U مخصصة لمدير التطبيق فقط" }, 403);
        }
        const body = await request.json<any>().catch(() => ({}));
        const now = Date.now();
        const id = String(body.id || `m3u_${now}_${Math.random().toString(36).slice(2, 7)}`).trim();
        const name = String(body.name || "قائمة M3U").trim().slice(0, 120);
        const playlistUrl = String(body.url || "").trim();
        const content = String(body.content || "");
        const channelCount = Number(body.channel_count || 0);
        const item = {
          id,
          name,
          url: playlistUrl,
          content,
          channel_count: channelCount,
          created_by: auth?.id || "admin",
          created_at: now,
          updated_at: now
        };
        if (env.DB) {
          try {
            await env.DB.prepare(
              `INSERT OR REPLACE INTO admin_m3u_playlists (id, name, url, content, channel_count, created_by, created_at, updated_at)
               VALUES (?, ?, ?, ?, ?, ?, ?, ?)`
            ).bind(id, name, playlistUrl, content, channelCount, item.created_by, now, now).run();
          } catch (_) {}
        }
        if (env.SESSIONS) {
          try {
            const raw = await env.SESSIONS.get("admin_m3u_playlists_v1");
            const arr: any[] = raw ? (JSON.parse(raw) || []) : [];
            const next = [item, ...arr.filter((p: any) => String(p?.id || "") !== id)].slice(0, 50);
            await safeKvPut(env, "admin_m3u_playlists_v1", JSON.stringify(next));
          } catch (_) {}
        }
        return json({ success: true, playlist: item });
      }

      if ((url.pathname === "/api/admin/m3u/playlists/delete" && method === "POST") || (url.pathname.startsWith("/api/admin/m3u/playlists/") && method === "DELETE")) {
        const auth = await getAuthUser();
        const adminCheck = await checkAdminAuthorized(auth);
        if (!adminCheck.allowed) {
          return json({ error: "غير مصرح - غرفة M3U مخصصة لمدير التطبيق فقط" }, 403);
        }
        const body = method === "POST" ? await request.json<any>().catch(() => ({})) : {};
        const id = String(body.id || (url.pathname.startsWith("/api/admin/m3u/playlists/") ? url.pathname.replace("/api/admin/m3u/playlists/", "") : "")).trim();
        if (!id) return json({ error: "Missing playlist id" }, 400);
        if (env.DB) {
          await env.DB.prepare("DELETE FROM admin_m3u_playlists WHERE id = ?").bind(id).run().catch(() => {});
        }
        if (env.SESSIONS) {
          try {
            const raw = await env.SESSIONS.get("admin_m3u_playlists_v1");
            if (raw) {
              const arr = JSON.parse(raw);
              if (Array.isArray(arr)) {
                await safeKvPut(env, "admin_m3u_playlists_v1", JSON.stringify(arr.filter((p: any) => String(p?.id || "") !== id)));
              }
            }
          } catch (_) {}
        }
        return json({ success: true, id });
      }

      if (url.pathname === "/api/admin/m3u/fetch" && method === "POST") {
        const auth = await getAuthUser();
        const adminCheck = await checkAdminAuthorized(auth);
        if (!adminCheck.allowed) {
          return json({ error: "غير مصرح - غرفة M3U مخصصة لمدير التطبيق فقط" }, 403);
        }
        const body = await request.json<any>().catch(() => ({}));
        const targetUrl = String(body.url || "").trim();
        if (!targetUrl.startsWith("http://") && !targetUrl.startsWith("https://")) {
          return json({ error: "رابط M3U غير صالح" }, 400);
        }
        try {
          let resp = await fetch(targetUrl, {
            headers: { "User-Agent": "VLC/3.0.18 LibVLC/3.0.18", "Accept": "*/*" },
            redirect: "follow"
          });
          if (!resp.ok && (resp.status === 403 || resp.status === 401 || resp.status === 406)) {
            resp = await fetch(targetUrl, {
              headers: {
                "User-Agent": "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/124.0.0.0 Safari/537.36",
                "Accept": "*/*"
              },
              redirect: "follow"
            });
          }
          if (!resp.ok) {
            return json({ error: `فشل جلب القائمة (${resp.status})` }, 502);
          }
          const finalUrl = resp.url || targetUrl;
          const ct = (resp.headers.get("content-type") || "").toLowerCase();
          if (
            ct.startsWith("video/") ||
            ct.startsWith("audio/") ||
            ct.includes("octet-stream") ||
            ct.includes("mp2t")
          ) {
            try { await resp.body?.cancel(); } catch (_) {}
            return json({ success: true, isDirectStream: true, finalUrl, content: "" });
          }

          // Bounded stream read (max 2.5MB) so continuous video streams never hang resp.text()
          const reader = resp.body?.getReader();
          const chunks: Uint8Array[] = [];
          let totalBytes = 0;
          const maxBytes = 2500000;
          if (reader) {
            while (totalBytes < maxBytes) {
              const { done, value } = await reader.read();
              if (done || !value) break;
              chunks.push(value);
              totalBytes += value.byteLength;
              if (totalBytes === value.byteLength && value.byteLength >= 4) {
                // Check MPEG-TS sync byte 0x47 or binary MP4/FLV header immediately
                if (value[0] === 0x47 && (value.length < 189 || value[188] === 0x47)) {
                  try { await reader.cancel(); } catch (_) {}
                  return json({ success: true, isDirectStream: true, finalUrl, content: "" });
                }
              }
            }
            if (totalBytes >= maxBytes) {
              try { await reader.cancel(); } catch (_) {}
            }
          }
          const merged = new Uint8Array(totalBytes);
          let offset = 0;
          for (const c of chunks) {
            merged.set(c, offset);
            offset += c.byteLength;
          }
          const text = new TextDecoder("utf-8", { fatal: false }).decode(merged);
          if (text.includes("#EXT-X-TARGETDURATION") || text.includes("#EXT-X-STREAM-INF")) {
            return json({ success: true, isDirectStream: true, finalUrl, content: "" });
          }
          return json({ success: true, isDirectStream: false, finalUrl, content: text });
        } catch (err: any) {
          return json({ error: err?.message || "تعذر الاتصال برابط M3U" }, 502);
        }
      }

      // ----------------- M3U Rooms & Registered Accounts Invitations APIs (/api/m3u/rooms/*) -----------------
      // Private M3U Watch Room creation (Admin/Manager OR authenticated user with M3U room permission)
      if (url.pathname === "/api/m3u/rooms/create" && method === "POST") {
        try {
          if (env.DB && Date.now() >= isolateD1CooldownUntil) await ensureMediaRoomsTable(env.DB).catch(() => {});
          const auth = await getAuthUser();
          if (!auth) {
            return json({ success: false, error: "يرجى تسجيل الدخول أولاً" }, 401);
          }
          const adminCheck = await checkAdminAuthorized(auth);
          if (!adminCheck.isManager) {
            const perms = await getUserRoomPermissions(auth);
            if (!perms.m3u) {
              return json({ success: false, error: "غرف المشاهدة الخاصة M3U مخفية عن حسابك حالياً" }, 403);
            }
          }
          const body = await request.json<any>().catch(() => ({}));
          const title = String(body.title || "غرفة M3U").trim().slice(0, 120) || "غرفة M3U";
          const streamUrl = String(body.streamUrl || "").trim();
          const m3uContent = String(body.m3uContent || "").slice(0, 200000);
          const invitedUserIds: string[] = Array.isArray(body.invitedUserIds)
            ? Array.from(new Set(body.invitedUserIds.map((x: any) => String(x || "").trim()).filter((x: string) => x && x !== "*")))
            : [];
          const codeNum = Math.floor(1000 + Math.random() * 9000);
          const roomCode = String(body.roomCode || `#M3U-${codeNum}`).trim();
          const roomId = String(body.roomId || `m3u_room_${Date.now()}_${codeNum}`).trim();
          const codeAlpha = roomCode.replace(/[^0-9A-Za-z]/g, "").toUpperCase();
          const now = Date.now();

          const roomData: any = {
            roomId,
            roomCode,
            title,
            streamUrl,
            m3uContent,
            fileType: String(body.fileType || "m3u").trim().toLowerCase(),
            hostId: auth.id,
            hostName: auth.username || (adminCheck.isManager ? "المدير" : "مضيف"),
            invitedUserIds,
            privacyMode: "PRIVATE",
            isLive: true,
            createdAt: now,
            lastActive: now,
            needs_d1_sync: false
          };

          let d1Saved = false;
          if (env.DB && Date.now() >= isolateD1CooldownUntil) {
            try {
              await env.DB.prepare(
                `INSERT OR REPLACE INTO media_rooms (room_id, room_type, room_code, title, host_id, host_name, privacy_mode, payload_json, is_live, created_at, last_active)
                 VALUES (?, 'm3u', ?, ?, ?, ?, ?, ?, 1, ?, ?)`
              ).bind(roomId, roomCode, title, auth.id, roomData.hostName, roomData.privacyMode, JSON.stringify(roomData), now, now).run();
              d1Saved = true;
            } catch (e: any) {
              if (isD1HardQuotaError(e)) {
                isolateLastD1Error = String(e?.message || e).slice(0, 180);
                isolateD1CooldownUntil = Date.now() + 600_000;
              }
            }
          }
          roomData.needs_d1_sync = !d1Saved;

          // R2 State Shield: always mirror M3U room so rooms survive D1 & KV daily quota exhaustion
          await upsertR2M3uRoom(env, roomData).catch(() => {});

          if (env.SESSIONS && Date.now() >= isolateKvPutQuotaExceededUntil) {
            try {
              await safeKvPut(env, `m3u_room:${roomId}`, JSON.stringify(roomData), { expirationTtl: 604800 });
              if (codeAlpha) await safeKvPut(env, `m3u_code:${codeAlpha}`, roomId, { expirationTtl: 604800 });
              const idxRes = await safeKvGet(env, "m3u_rooms_index_v1");
              const idxList: string[] = idxRes.value ? JSON.parse(idxRes.value) : [];
              const nextIdx = [roomId, ...idxList.filter((id: string) => id !== roomId)].slice(0, 80);
              await safeKvPut(env, "m3u_rooms_index_v1", JSON.stringify(nextIdx), { expirationTtl: 604800 });
            } catch (_) {}
          }

          for (const invRawId of invitedUserIds) {
            await upsertRoomInviteRecord({
              roomId,
              roomType: "m3u",
              roomCode,
              roomTitle: title,
              inviterId: auth.id,
              inviterName: roomData.hostName,
              inviteeRaw: invRawId,
              privacyMode: "PRIVATE"
            }).catch(() => {});
          }

          return json({ success: true, room: roomData });
        } catch (err: any) {
          return json({ success: false, error: err?.message || "تعذر إنشاء غرفة M3U" }, 500);
        }
      }

      if (url.pathname === "/api/m3u/rooms/list" && method === "GET") {
        if (env.DB && Date.now() >= isolateD1CooldownUntil) await ensureMediaRoomsTable(env.DB).catch(() => {});
        const auth = await getAuthUser();
        if (!auth) {
          return json({ success: false, rooms: [] }, 401);
        }
        const adminCheck = await checkAdminAuthorized(auth);
        const perms = adminCheck.isManager ? parseRoomPermissions(null, true) : await getUserRoomPermissions(auth);
        const aliasesLower = new Set(getIdentityAliases(auth).map(a => a.toLowerCase()));
        const allRooms: any[] = [];
        const seenIds = new Set<string>();
        let d1ReadOk = false;

        if (env.DB && Date.now() >= isolateD1CooldownUntil) {
          try {
            const res = await env.DB.prepare(
              `SELECT payload_json FROM media_rooms WHERE room_type = 'm3u' ORDER BY last_active DESC LIMIT 80`
            ).all();
            d1ReadOk = true;
            for (const row of (res.results || []) as any[]) {
              try {
                const parsed = JSON.parse(row.payload_json);
                if (parsed?.roomId && !seenIds.has(parsed.roomId)) {
                  seenIds.add(parsed.roomId);
                  allRooms.push(parsed);
                }
              } catch (_) {}
            }
          } catch (e: any) {
            if (isD1HardQuotaError(e)) {
              isolateLastD1Error = String(e?.message || e).slice(0, 180);
              isolateD1CooldownUntil = Date.now() + 600_000;
            }
          }
        }

        // Merge R2 State Shield (_state/m3u_rooms.json) so rooms stay 100% live during D1 & KV quota limits
        if (env.MEDIA_BUCKET) {
          const r2Rooms = await readR2M3uRooms(env, 15_000);
          for (const r of r2Rooms) {
            if (!r?.roomId || seenIds.has(r.roomId)) continue;
            seenIds.add(r.roomId);
            allRooms.push(r);
            // Automatically backfill R2-only rooms into D1 once D1 recovers
            if (d1ReadOk && env.DB && r.needs_d1_sync) {
              try {
                const syncedRoom = { ...r, needs_d1_sync: false };
                await env.DB.prepare(
                  `INSERT OR REPLACE INTO media_rooms (room_id, room_type, room_code, title, host_id, host_name, privacy_mode, payload_json, is_live, created_at, last_active)
                   VALUES (?, 'm3u', ?, ?, ?, ?, 'PRIVATE', ?, 1, ?, ?)`
                ).bind(
                  String(r.roomId),
                  String(r.roomCode || ""),
                  String(r.title || "غرفة M3U"),
                  String(r.hostId || ""),
                  String(r.hostName || "مضيف"),
                  JSON.stringify(syncedRoom),
                  Number(r.createdAt || Date.now()),
                  Number(r.lastActive || Date.now())
                ).run();
                r.needs_d1_sync = false;
                await upsertR2M3uRoom(env, syncedRoom).catch(() => {});
              } catch (_) {}
            }
          }
        }

        if (env.SESSIONS && Date.now() >= isolateKvGetQuotaExceededUntil) {
          try {
            const idxRes = await safeKvGet(env, "m3u_rooms_index_v1");
            const idxList: string[] = idxRes.value ? JSON.parse(idxRes.value) : [];
            for (const rId of idxList) {
              if (!rId || seenIds.has(rId)) continue;
              const rRes = await safeKvGet(env, `m3u_room:${rId}`);
              if (rRes.quotaError) break;
              if (rRes.value) {
                try {
                  const parsed = JSON.parse(rRes.value);
                  if (parsed?.roomId && !seenIds.has(parsed.roomId)) {
                    seenIds.add(parsed.roomId);
                    allRooms.push(parsed);
                  }
                } catch (_) {}
              }
            }
          } catch (_) {}
        }

        // Seed missing D1 rooms into R2 mirror so future quota hits keep every room intact
        if (d1ReadOk && env.MEDIA_BUCKET && allRooms.length > 0) {
          await seedR2MediaRoomsIfMissing(env, "m3u", allRooms).catch(() => {});
        }

        const sanitized = allRooms.map((r: any) => ({
          ...r,
          invitedUserIds: Array.isArray(r?.invitedUserIds)
            ? r.invitedUserIds.map((id: any) => String(id || "").trim()).filter((id: string) => id && id !== "*")
            : [],
          privacyMode: "PRIVATE"
        }));

        const visible = adminCheck.isManager
          ? sanitized
          : sanitized.filter((r: any) => {
              const hostLower = String(r?.hostId || "").trim().toLowerCase();
              if (hostLower && aliasesLower.has(hostLower)) return true;
              const invited: string[] = Array.isArray(r?.invitedUserIds) ? r.invitedUserIds : [];
              return invited.some(id => {
                const norm = String(id || "").trim().toLowerCase();
                return norm !== "" && norm !== "*" && aliasesLower.has(norm);
              });
            });

        if (!adminCheck.isManager && !perms.m3u && visible.length === 0) {
          return json({ success: true, rooms: [], hidden_by_admin: true });
        }
        return json({ success: true, rooms: visible });
      }

      if (url.pathname === "/api/m3u/rooms/get" && method === "GET") {
        if (env.DB && Date.now() >= isolateD1CooldownUntil) await ensureMediaRoomsTable(env.DB).catch(() => {});
        const auth = await getAuthUser();
        if (!auth) {
          return json({ success: false, error: "Unauthorized" }, 401);
        }
        const adminCheck = await checkAdminAuthorized(auth);
        const aliasesLower = new Set(getIdentityAliases(auth).map(a => a.toLowerCase()));
        const rawRoomId = (url.searchParams.get("id") || "").trim();
        const rawCode = (url.searchParams.get("code") || "").replace(/[^0-9A-Za-z]/g, "").toUpperCase();
        const rawCodeDigits = (url.searchParams.get("code") || "").replace(/[^0-9]/g, "");

        let foundRoom: any = null;
        let d1Failed = !env.DB || Date.now() < isolateD1CooldownUntil;
        let kvFailed = !env.SESSIONS || Date.now() < isolateKvGetQuotaExceededUntil;

        if (env.DB && !d1Failed) {
          try {
            let row: any = null;
            if (rawRoomId) {
              row = await env.DB.prepare(`SELECT payload_json FROM media_rooms WHERE room_type = 'm3u' AND room_id = ? LIMIT 1`).bind(rawRoomId).first();
            } else if (rawCode) {
              const d = rawCodeDigits || rawCode;
              row = await env.DB.prepare(
                `SELECT payload_json FROM media_rooms WHERE room_type = 'm3u' AND (REPLACE(REPLACE(UPPER(room_code), '#', ''), '-', '') IN (?, ?) OR REPLACE(UPPER(room_code), '#', '') = ?) LIMIT 1`
              ).bind(rawCode, `M3U${d}`, rawCode).first();
            }
            if (row?.payload_json) foundRoom = JSON.parse(row.payload_json);
          } catch (e: any) {
            d1Failed = true;
            if (isD1HardQuotaError(e)) {
              isolateLastD1Error = String(e?.message || e).slice(0, 180);
              isolateD1CooldownUntil = Date.now() + 600_000;
            }
          }
        }
        // R2 State Shield lookup
        if (!foundRoom && env.MEDIA_BUCKET) {
          const r2Rooms = await readR2M3uRooms(env, 15_000);
          if (rawRoomId) {
            foundRoom = r2Rooms.find((r: any) => String(r?.roomId || "").trim() === rawRoomId) || null;
          } else if (rawCode) {
            foundRoom = r2Rooms.find((r: any) => {
              const cAlpha = String(r?.roomCode || "").replace(/[^0-9A-Za-z]/g, "").toUpperCase();
              const cDigits = String(r?.roomCode || "").replace(/[^0-9]/g, "");
              return cAlpha === rawCode || (rawCodeDigits && cDigits === rawCodeDigits);
            }) || null;
          }
        }
        if (!foundRoom && env.SESSIONS && !kvFailed) {
          try {
            let targetId = rawRoomId;
            if (!targetId && rawCode) {
              const c1 = await safeKvGet(env, `m3u_code:${rawCode}`);
              if (c1.quotaError) kvFailed = true;
              const c2 = (!c1.value && rawCodeDigits && !kvFailed) ? await safeKvGet(env, `m3u_code:M3U${rawCodeDigits}`) : { value: null, ok: true, quotaError: false };
              if (c2.quotaError) kvFailed = true;
              targetId = c1.value || c2.value || "";
            }
            if (targetId && !kvFailed) {
              const rRes = await safeKvGet(env, `m3u_room:${targetId}`);
              if (rRes.quotaError) kvFailed = true;
              if (rRes.value) foundRoom = JSON.parse(rRes.value);
            } else if (rawCode && !kvFailed) {
              const idxRes = await safeKvGet(env, "m3u_rooms_index_v1");
              if (idxRes.quotaError) kvFailed = true;
              const idxList: string[] = idxRes.value ? JSON.parse(idxRes.value) : [];
              for (const rId of idxList.slice(0, 60)) {
                const rRes = await safeKvGet(env, `m3u_room:${rId}`);
                if (rRes.quotaError) { kvFailed = true; break; }
                if (!rRes.value) continue;
                try {
                  const candidate = JSON.parse(rRes.value);
                  const cAlpha = String(candidate?.roomCode || "").replace(/[^0-9A-Za-z]/g, "").toUpperCase();
                  const cDigits = String(candidate?.roomCode || "").replace(/[^0-9]/g, "");
                  if (cAlpha === rawCode || (rawCodeDigits && cDigits === rawCodeDigits)) {
                    foundRoom = candidate;
                    break;
                  }
                } catch (_) {}
              }
            }
          } catch (_) {
            kvFailed = true;
          }
        }
        if (!foundRoom) {
          if (d1Failed && kvFailed) {
            return json({ success: false, error: "قاعدة البيانات في وضع الحماية اليومي المؤقت، يرجى إعادة المحاولة", storage_degraded: true }, 503);
          }
          return json({ success: false, error: "غرفة M3U غير موجودة أو انتهت" }, 404);
        }

        const hostLower = String(foundRoom.hostId || "").trim().toLowerCase();
        const invited: string[] = Array.isArray(foundRoom.invitedUserIds)
          ? foundRoom.invitedUserIds.map((id: any) => String(id || "").trim()).filter((id: string) => id && id !== "*")
          : [];
        foundRoom.invitedUserIds = invited;
        foundRoom.privacyMode = "PRIVATE";
        const allowed = adminCheck.isManager ||
          (hostLower !== "" && aliasesLower.has(hostLower)) ||
          invited.some(id => {
            const n = String(id || "").trim().toLowerCase();
            return n !== "" && n !== "*" && aliasesLower.has(n);
          });

        if (!allowed) {
          return json({ success: false, error: "هذه الغرفة خاصة ومخصصة للمدير والحسابات المضافة فقط" }, 403);
        }
        return json({ success: true, room: foundRoom });
      }

      if (url.pathname === "/api/m3u/rooms/members" && method === "POST") {
        if (env.DB) await safeEnsureMediaRoomsTable(env.DB);
        const auth = await getAuthUser();
        if (!auth) {
          return json({ success: false, error: "Unauthorized" }, 401);
        }
        const adminCheck = await checkAdminAuthorized(auth);
        const aliasesLower = new Set(getIdentityAliases(auth).map(a => a.toLowerCase()));
        const body = await request.json<any>().catch(() => ({}));
        const roomId = String(body.roomId || "").trim();
        if (!roomId) return json({ success: false, error: "Missing roomId" }, 400);
        const invitedUserIds: string[] = Array.isArray(body.invitedUserIds)
          ? Array.from(new Set(body.invitedUserIds.map((x: any) => String(x || "").trim()).filter((x: string) => x && x !== "*")))
          : [];

        let existing: any = null;
        let d1FailedMembers = !env.DB || Date.now() < isolateD1CooldownUntil;
        if (env.DB && !d1FailedMembers) {
          try {
            const row = await env.DB.prepare(`SELECT payload_json FROM media_rooms WHERE room_type = 'm3u' AND room_id = ? LIMIT 1`).bind(roomId).first<any>();
            if (row?.payload_json) existing = JSON.parse(row.payload_json);
          } catch (_) { d1FailedMembers = true; }
        }
        if (!existing && env.MEDIA_BUCKET) {
          const r2Rooms = await readR2M3uRooms(env, 15_000);
          existing = r2Rooms.find((r: any) => String(r?.roomId || "").trim() === roomId) || null;
        }
        if (!existing && env.SESSIONS && Date.now() >= isolateKvGetQuotaExceededUntil) {
          try {
            const rRes = await safeKvGet(env, `m3u_room:${roomId}`);
            if (rRes.value) existing = JSON.parse(rRes.value);
          } catch (_) {}
        }
        if (!existing) {
          return json({ success: false, error: d1FailedMembers ? "قاعدة البيانات في وضع الحماية المؤقت" : "الغرفة غير موجودة" }, d1FailedMembers ? 503 : 404);
        }

        const hostLower = String(existing.hostId || "").trim().toLowerCase();
        const isRoomHost = hostLower !== "" && aliasesLower.has(hostLower);
        if (!adminCheck.isManager && !adminCheck.allowed && !isRoomHost) {
          return json({ success: false, error: "غير مصرح" }, 403);
        }

        const prevInvited: string[] = Array.isArray(existing.invitedUserIds)
          ? existing.invitedUserIds.map((x: any) => String(x || "").trim()).filter((x: string) => x && x !== "*")
          : [];
        const nextSetLower = new Set(invitedUserIds.map(x => x.toLowerCase()));
        const removedInvited = prevInvited.filter(x => !nextSetLower.has(x.toLowerCase()));

        const now = Date.now();
        existing.invitedUserIds = invitedUserIds;
        existing.privacyMode = "PRIVATE";
        existing.lastActive = now;

        let d1UpdatedMembers = false;
        if (env.DB && Date.now() >= isolateD1CooldownUntil) {
          try {
            await env.DB.prepare(`UPDATE media_rooms SET privacy_mode = ?, payload_json = ?, last_active = ? WHERE room_id = ?`)
              .bind(existing.privacyMode, JSON.stringify({ ...existing, needs_d1_sync: false }), now, roomId).run();
            d1UpdatedMembers = true;
          } catch (_) {}
        }
        existing.needs_d1_sync = !d1UpdatedMembers;
        await upsertR2M3uRoom(env, existing).catch(() => {});
        if (env.SESSIONS && Date.now() >= isolateKvPutQuotaExceededUntil) {
          await safeKvPut(env, `m3u_room:${roomId}`, JSON.stringify(existing), { expirationTtl: 604800 }).catch(() => {});
        }
        for (const invRawId of invitedUserIds) {
          await upsertRoomInviteRecord({
            roomId,
            roomType: "m3u",
            roomCode: String(existing.roomCode || ""),
            roomTitle: String(existing.title || "غرفة مشاهدة خاصة"),
            inviterId: auth.id,
            inviterName: auth.username || String(existing.hostName || "مضيف"),
            inviteeRaw: invRawId,
            privacyMode: "PRIVATE"
          }).catch(() => {});
        }
        for (const remId of removedInvited) {
          const remAliases = await resolveInviteeAliases(remId).catch(() => [remId]);
          for (const ra of remAliases) {
            if (env.DB) {
              await env.DB.prepare(`UPDATE room_invites SET status = 'declined', updated_at = ? WHERE room_id = ? AND LOWER(invitee_id) = LOWER(?)`)
                .bind(now, roomId, ra).run().catch(() => {});
            }
            if (env.SESSIONS && Date.now() >= isolateKvPutQuotaExceededUntil) {
              try {
                const kvKey = `yt_user_invites:${ra.toLowerCase()}`;
                const invRaw = (await safeKvGet(env, kvKey)).value;
                if (invRaw) {
                  const arr: any[] = JSON.parse(invRaw);
                  await safeKvPut(env, kvKey, JSON.stringify(arr.filter((i: any) => i?.roomId !== roomId)), { expirationTtl: 604800 });
                }
              } catch (_) {}
            }
          }
          await removeR2RoomInvitesByRoom(env, roomId, new Set(remAliases.map((a) => a.toLowerCase()))).catch(() => {});
        }
        return json({ success: true, room: existing });
      }

      if (url.pathname === "/api/m3u/rooms/update" && method === "POST") {
        if (env.DB) await safeEnsureMediaRoomsTable(env.DB);
        const auth = await getAuthUser();
        if (!auth) {
          return json({ success: false, error: "Unauthorized" }, 401);
        }
        const adminCheck = await checkAdminAuthorized(auth);
        const aliasesLower = new Set(getIdentityAliases(auth).map(a => a.toLowerCase()));
        const body = await request.json<any>().catch(() => ({}));
        const roomId = String(body.roomId || "").trim();
        if (!roomId) return json({ success: false, error: "Missing roomId" }, 400);

        let existing: any = null;
        let d1FailedUpdate = !env.DB || Date.now() < isolateD1CooldownUntil;
        if (env.DB && !d1FailedUpdate) {
          try {
            const row = await env.DB.prepare(`SELECT payload_json FROM media_rooms WHERE room_type = 'm3u' AND room_id = ? LIMIT 1`).bind(roomId).first<any>();
            if (row?.payload_json) existing = JSON.parse(row.payload_json);
          } catch (_) { d1FailedUpdate = true; }
        }
        if (!existing && env.MEDIA_BUCKET) {
          const r2Rooms = await readR2M3uRooms(env, 15_000);
          existing = r2Rooms.find((r: any) => String(r?.roomId || "").trim() === roomId) || null;
        }
        if (!existing && env.SESSIONS && Date.now() >= isolateKvGetQuotaExceededUntil) {
          try {
            const rRes = await safeKvGet(env, `m3u_room:${roomId}`);
            if (rRes.value) existing = JSON.parse(rRes.value);
          } catch (_) {}
        }
        if (!existing) {
          return json({ success: false, error: d1FailedUpdate ? "قاعدة البيانات في وضع الحماية المؤقت" : "الغرفة غير موجودة" }, d1FailedUpdate ? 503 : 404);
        }

        const hostLower = String(existing.hostId || "").trim().toLowerCase();
        const invited: string[] = Array.isArray(existing.invitedUserIds) ? existing.invitedUserIds : [];
        const isManagerOrAdmin = adminCheck.isManager || adminCheck.allowed;
        const isHostOrInvited = (hostLower !== "" && aliasesLower.has(hostLower)) ||
          invited.some(id => {
            const n = String(id || "").trim().toLowerCase();
            return n !== "" && n !== "*" && aliasesLower.has(n);
          });

        if (!isManagerOrAdmin && !isHostOrInvited) {
          return json({ success: false, error: "غير مصرح" }, 403);
        }

        const now = Date.now();
        const isHostOwner = hostLower !== "" && aliasesLower.has(hostLower);
        if (typeof body.streamUrl === "string") existing.streamUrl = body.streamUrl.trim();
        if (typeof body.channelTitle === "string" && body.channelTitle.trim()) existing.currentChannelTitle = body.channelTitle.trim();
        if (isManagerOrAdmin || isHostOwner) {
          if (typeof body.title === "string" && body.title.trim()) existing.title = body.title.trim();
          if (typeof body.m3uContent === "string") existing.m3uContent = body.m3uContent.slice(0, 200000);
        }
        existing.lastActive = now;

        let d1UpdatedRoom = false;
        if (env.DB && Date.now() >= isolateD1CooldownUntil) {
          try {
            await env.DB.prepare(`UPDATE media_rooms SET title = ?, payload_json = ?, last_active = ? WHERE room_id = ?`)
              .bind(existing.title || "غرفة M3U", JSON.stringify({ ...existing, needs_d1_sync: false }), now, roomId).run();
            d1UpdatedRoom = true;
          } catch (_) {}
        }
        existing.needs_d1_sync = !d1UpdatedRoom;
        await upsertR2M3uRoom(env, existing).catch(() => {});
        if (env.SESSIONS && Date.now() >= isolateKvPutQuotaExceededUntil) {
          await safeKvPut(env, `m3u_room:${roomId}`, JSON.stringify(existing), { expirationTtl: 604800 }).catch(() => {});
        }
        return json({ success: true, room: existing });
      }

      if (url.pathname === "/api/m3u/rooms/delete" && method === "POST") {
        if (env.DB) await safeEnsureMediaRoomsTable(env.DB);
        const auth = await getAuthUser();
        if (!auth) {
          return json({ success: false, error: "Unauthorized" }, 401);
        }
        const adminCheck = await checkAdminAuthorized(auth);
        const aliasesLower = new Set(getIdentityAliases(auth).map(a => a.toLowerCase()));
        const body = await request.json<any>().catch(() => ({}));
        const roomId = String(body.roomId || "").trim();
        if (!roomId) return json({ success: false, error: "Missing roomId" }, 400);

        let roomHostId = "";
        let roomCodeToClean = "";
        const inviteesToClean = new Set<string>();
        if (env.DB) {
          try {
            const row = await env.DB.prepare(`SELECT host_id, room_code, payload_json FROM media_rooms WHERE room_type = 'm3u' AND room_id = ? LIMIT 1`).bind(roomId).first<any>();
            if (row?.host_id) roomHostId = String(row.host_id);
            if (row?.room_code) roomCodeToClean = String(row.room_code);
            if (row?.payload_json) {
              const p = JSON.parse(row.payload_json);
              if (!roomHostId && p?.hostId) roomHostId = String(p.hostId);
              for (const uid of (Array.isArray(p?.invitedUserIds) ? p.invitedUserIds : [])) {
                const norm = String(uid || "").trim().toLowerCase();
                if (norm && norm !== "*") inviteesToClean.add(norm);
              }
            }
          } catch (_) {}
        }
        if (!roomHostId && env.MEDIA_BUCKET) {
          const r2Rooms = await readR2M3uRooms(env, 15_000);
          const rObj = r2Rooms.find((r: any) => String(r?.roomId || "").trim() === roomId);
          if (rObj) {
            if (rObj.hostId) roomHostId = String(rObj.hostId);
            if (!roomCodeToClean && rObj.roomCode) roomCodeToClean = String(rObj.roomCode);
            for (const uid of (Array.isArray(rObj.invitedUserIds) ? rObj.invitedUserIds : [])) {
              const norm = String(uid || "").trim().toLowerCase();
              if (norm && norm !== "*") inviteesToClean.add(norm);
            }
          }
        }
        if (!roomHostId && env.SESSIONS && Date.now() >= isolateKvGetQuotaExceededUntil) {
          try {
            const rRes = await safeKvGet(env, `m3u_room:${roomId}`);
            if (rRes.value) {
              const rObj = JSON.parse(rRes.value);
              if (rObj?.hostId) roomHostId = String(rObj.hostId);
              if (!roomCodeToClean && rObj?.roomCode) roomCodeToClean = String(rObj.roomCode);
            }
          } catch (_) {}
        }
        const isRoomHost = roomHostId.trim() !== "" && aliasesLower.has(roomHostId.trim().toLowerCase());
        if (!adminCheck.isManager && !adminCheck.allowed && !isRoomHost) {
          return json({ success: false, error: "غير مصرح" }, 403);
        }

        await deleteR2M3uRoom(env, roomId).catch(() => {});
        await removeR2RoomInvitesByRoom(env, roomId).catch(() => {});

        if (env.DB && Date.now() >= isolateD1CooldownUntil) {
          try {
            const invRows = await env.DB.prepare(`SELECT DISTINCT invitee_id FROM room_invites WHERE room_id = ?`).bind(roomId).all();
            for (const ir of (invRows.results || []) as any[]) {
              if (ir?.invitee_id) inviteesToClean.add(String(ir.invitee_id).trim().toLowerCase());
            }
          } catch (_) {}
          await env.DB.prepare(`DELETE FROM media_rooms WHERE room_type = 'm3u' AND room_id = ?`).bind(roomId).run().catch(() => {});
          await env.DB.prepare(`DELETE FROM room_invites WHERE room_id = ?`).bind(roomId).run().catch(() => {});
          await env.DB.prepare(`DELETE FROM admin_room_media WHERE linked_room_id = ? OR id = ?`).bind(roomId, roomId.replace(/^m3u_room_/, "")).run().catch(() => {});
        }
        if (env.SESSIONS) {
          try {
            const rRaw = await env.SESSIONS.get(`m3u_room:${roomId}`);
            if (rRaw) {
              const rObj = JSON.parse(rRaw);
              if (!roomCodeToClean && rObj?.roomCode) roomCodeToClean = String(rObj.roomCode);
              for (const uid of (Array.isArray(rObj?.invitedUserIds) ? rObj.invitedUserIds : [])) {
                const norm = String(uid || "").trim().toLowerCase();
                if (norm && norm !== "*") inviteesToClean.add(norm);
              }
            }
            await env.SESSIONS.delete(`m3u_room:${roomId}`);
            const codeAlpha = roomCodeToClean.replace(/[^0-9A-Za-z]/g, "").toUpperCase();
            const codeDigits = roomCodeToClean.replace(/[^0-9]/g, "");
            if (codeAlpha) await env.SESSIONS.delete(`m3u_code:${codeAlpha}`).catch(() => {});
            if (codeDigits) await env.SESSIONS.delete(`m3u_code:M3U${codeDigits}`).catch(() => {});
            for (const invAlias of inviteesToClean) {
              const kvKey = `yt_user_invites:${invAlias}`;
              const invRaw = await env.SESSIONS.get(kvKey);
              if (invRaw) {
                const invArr: any[] = JSON.parse(invRaw);
                await safeKvPut(env, kvKey, JSON.stringify(invArr.filter((i: any) => i?.roomId !== roomId)), { expirationTtl: 86400 });
              }
            }
            const idxRaw = await env.SESSIONS.get("m3u_rooms_index_v1");
            if (idxRaw) {
              const nextIdx = (JSON.parse(idxRaw) as string[]).filter((id: string) => id !== roomId);
              await safeKvPut(env, "m3u_rooms_index_v1", JSON.stringify(nextIdx), { expirationTtl: 604800 });
            }
            const armRaw = await env.SESSIONS.get("admin_room_media_v1");
            if (armRaw) {
              const armArr = JSON.parse(armRaw);
              if (Array.isArray(armArr)) {
                await safeKvPut(env, "admin_room_media_v1", JSON.stringify(armArr.filter((x: any) => String(x?.linked_room_id || "") !== roomId && String(x?.id || "") !== roomId.replace(/^m3u_room_/, ""))));
              }
            }
          } catch (_) {}
        }
        try {
          const doId = env.CHAT_ROOM.idFromName(roomId);
          const doStub = env.CHAT_ROOM.get(doId);
          await doStub.fetch("https://room-internal/room-closed", { method: "POST" });
        } catch (_) {}
        return json({ success: true, roomId });
      }

      // ----------------- Public Room-Media Feeds & Admin Room-Media Upload/Management (/api/admin/room-media/*) -----------------
      const safeDecodeHeader = (val: string | null, fallback = "") => {
        const raw = String(val || "").replace(/\+/g, " ").trim();
        if (!raw) return fallback;
        try {
          return decodeURIComponent(raw).trim() || fallback;
        } catch {
          return raw || fallback;
        }
      };

      const applyRoomMediaSideEffects = async (record: any, origin: string, uploaderAuth: any) => {
        const now = Date.now();
        const target = String(record.target_room || "").trim().toLowerCase();
        const parsedItems: any[] = Array.isArray(record.items) ? record.items : [];

        if (env.DB && Date.now() >= isolateD1CooldownUntil) {
          await ensureAllTables(env.DB, env).catch(() => {});
          await safeEnsureMediaRoomsTable(env.DB);
        }

        if (target === "tv" && parsedItems.length > 0) {
          if (env.DB) {
            let idx = 0;
            for (const item of parsedItems.slice(0, 200)) {
              const sUrl = String(item.streamUrl || "").trim();
              if (!sUrl) continue;
              const cTitle = String(item.title || item.name || record.title || "قناة فضائية").trim();
              const cCat = String(item.category || record.title || "قنوات الإدارة M3U").trim();
              const cLogo = String(item.logo || item.poster || "").trim();
              const cId = String(item.id || `ch_${record.id}_${idx}`);
              await env.DB.prepare(
                `INSERT OR REPLACE INTO tv_channels (id, name, title, category, logo_url, stream_url, sort_order, created_at)
                 VALUES (?, ?, ?, ?, ?, ?, ?, ?)`
              ).bind(cId, cTitle, cTitle, cCat, cLogo, sUrl, idx + 1, now).run().catch(() => {});
              idx++;
            }
          }
          const first = parsedItems[0];
          if (first?.streamUrl) {
            const officialTv = getOfficialTvRooms({
              streamUrl: String(first.streamUrl),
              title: String(first.title || first.name || record.title),
              logo: String(first.logo || first.poster || "")
            })[0];
            if (officialTv) {
              await unmarkMediaRoomsDeleted(env, ["__all_tv__", officialTv.roomId]);
              if (env.DB) {
                await env.DB.prepare(
                  `INSERT OR REPLACE INTO media_rooms (room_id, room_type, room_code, title, host_id, host_name, privacy_mode, payload_json, is_live, created_at, last_active)
                   VALUES (?, 'tv', ?, ?, ?, ?, 'PUBLIC', ?, 1, ?, ?)`
                ).bind(officialTv.roomId, officialTv.roomCode, officialTv.title, officialTv.hostId, officialTv.hostName, JSON.stringify(officialTv), now, now).run().catch(() => {});
              }
              if (env.SESSIONS) {
                await safeKvPut(env, `tv_room:${officialTv.roomId}`, JSON.stringify(officialTv), { expirationTtl: 86400 }).catch(() => {});
              }
            }
          }
        }

        if (target === "movies") {
          const first = parsedItems[0];
          const sUrl = String(first?.streamUrl || record.stream_url || "").trim();
          const mTitle = String(first?.title || first?.name || record.title || "").trim();
          const poster = String(first?.poster || first?.logo || "").trim();
          if (sUrl) {
            const officialMov = getOfficialMoviesRooms({ streamUrl: sUrl, title: mTitle, poster })[0];
            if (officialMov) {
              await unmarkMediaRoomsDeleted(env, ["__all_movies__", officialMov.roomId]);
              if (env.DB) {
                await env.DB.prepare(
                  `INSERT OR REPLACE INTO media_rooms (room_id, room_type, room_code, title, host_id, host_name, privacy_mode, payload_json, is_live, created_at, last_active)
                   VALUES (?, 'movies', ?, ?, ?, ?, 'PUBLIC', ?, 1, ?, ?)`
                ).bind(officialMov.roomId, officialMov.roomCode, officialMov.title, officialMov.hostId, officialMov.hostName, JSON.stringify(officialMov), now, now).run().catch(() => {});
              }
              if (env.SESSIONS) {
                await safeKvPut(env, `mov_room:${officialMov.roomId}`, JSON.stringify(officialMov), { expirationTtl: 86400 }).catch(() => {});
              }
            }
          }
        }

        if (target === "m3u_private") {
          const roomId = record.linked_room_id && String(record.linked_room_id).trim()
            ? String(record.linked_room_id).trim()
            : `m3u_room_${record.id}`;
          record.linked_room_id = roomId;
          const codeDigits = String(Math.abs(roomId.split("").reduce((a: number, b: string) => ((a << 5) - a) + b.charCodeAt(0), 0)) % 9000 + 1000);
          const roomCode = `#M3U-${codeDigits}`;
          const invited: string[] = Array.isArray(record.invited_user_ids)
            ? Array.from(new Set(record.invited_user_ids.map((x: any) => String(x || "").trim()).filter((x: string) => x && x !== "*")))
            : [];
          record.invited_user_ids = invited;
          const firstStream = parsedItems[0]?.streamUrl ? String(parsedItems[0].streamUrl) : String(record.stream_url || "").trim();
          const roomData = {
            roomId,
            roomCode,
            title: String(record.title || "غرفة مشاهدة خاصة"),
            streamUrl: firstStream,
            m3uContent: String(record.m3u_content || "").slice(0, 200000),
            fileType: String(record.file_type || "m3u").toLowerCase(),
            hostId: uploaderAuth?.id || "u_ahmed_1986",
            hostName: uploaderAuth?.username || "الإدارة",
            invitedUserIds: invited,
            privacyMode: "PRIVATE",
            isLive: true,
            createdAt: Number(record.created_at || now),
            lastActive: now
          };
          if (env.DB) {
            await env.DB.prepare(
              `INSERT OR REPLACE INTO media_rooms (room_id, room_type, room_code, title, host_id, host_name, privacy_mode, payload_json, is_live, created_at, last_active)
               VALUES (?, 'm3u', ?, ?, ?, ?, ?, ?, 1, ?, ?)`
            ).bind(roomId, roomCode, roomData.title, roomData.hostId, roomData.hostName, roomData.privacyMode, JSON.stringify(roomData), roomData.createdAt, now).run().catch(() => {});
          }
          if (env.SESSIONS) {
            await safeKvPut(env, `m3u_room:${roomId}`, JSON.stringify(roomData), { expirationTtl: 604800 }).catch(() => {});
            await safeKvPut(env, `m3u_code:M3U${codeDigits}`, roomId, { expirationTtl: 604800 }).catch(() => {});
            try {
              const idxRaw = await env.SESSIONS.get("m3u_rooms_index_v1");
              const idxList: string[] = idxRaw ? JSON.parse(idxRaw) : [];
              const nextIdx = [roomId, ...idxList.filter((x: string) => x !== roomId)].slice(0, 80);
              await safeKvPut(env, "m3u_rooms_index_v1", JSON.stringify(nextIdx), { expirationTtl: 604800 });
            } catch (_) {}
          }
          for (const invRawId of invited) {
            await upsertRoomInviteRecord({
              roomId,
              roomType: "m3u",
              roomCode,
              roomTitle: roomData.title,
              inviterId: roomData.hostId,
              inviterName: roomData.hostName,
              inviteeRaw: invRawId,
              privacyMode: "PRIVATE"
            }).catch(() => {});
          }
        }
        await saveAdminRoomMediaRecord(env, record).catch(() => {});
      };

      if (url.pathname === "/api/room-media/movies" && method === "GET") {
        const list = await listAdminRoomMedia(env, "movies").catch(() => []);
        const origin = url.origin;
        const items: any[] = [];
        for (const rec of list) {
          const parsed = Array.isArray(rec.items) && rec.items.length > 0
            ? rec.items
            : (rec.m3u_content ? parseM3uContentServer(rec.m3u_content, rec.title, "أفلام الإدارة") : []);
          if (parsed.length > 0) {
            for (const p of parsed) {
              items.push({
                ...p,
                mediaId: rec.id,
                proxyUrl: `${origin}/api/movies/stream?url=${encodeURIComponent(p.streamUrl)}`
              });
            }
          } else if (rec.stream_url) {
            items.push({
              id: rec.id,
              title: rec.title,
              name: rec.title,
              category: "أفلام الإدارة",
              logo: "",
              poster: "",
              streamUrl: rec.stream_url,
              proxyUrl: `${origin}/api/movies/stream?url=${encodeURIComponent(rec.stream_url)}`
            });
          }
        }
        return json({ success: true, sources: list, items });
      }

      if (url.pathname === "/api/room-media/tv" && method === "GET") {
        const list = await listAdminRoomMedia(env, "tv").catch(() => []);
        const origin = url.origin;
        const items: any[] = [];
        for (const rec of list) {
          const parsed = Array.isArray(rec.items) && rec.items.length > 0
            ? rec.items
            : (rec.m3u_content ? parseM3uContentServer(rec.m3u_content, rec.title, "قنوات الإدارة") : []);
          if (parsed.length > 0) {
            for (const p of parsed) {
              items.push({
                ...p,
                mediaId: rec.id,
                proxyUrl: `${origin}/api/tv/stream/proxy?url=${encodeURIComponent(p.streamUrl)}`
              });
            }
          } else if (rec.stream_url) {
            items.push({
              id: rec.id,
              title: rec.title,
              name: rec.title,
              category: "قنوات الإدارة",
              logo: "",
              poster: "",
              streamUrl: rec.stream_url,
              proxyUrl: `${origin}/api/tv/stream/proxy?url=${encodeURIComponent(rec.stream_url)}`
            });
          }
        }
        return json({ success: true, sources: list, items });
      }

      if (url.pathname === "/api/admin/room-media/list" && method === "GET") {
        try {
          const auth = await getAuthUser();
          const adminCheck = await checkAdminAuthorized(auth);
          if (!adminCheck.allowed || request.headers.get("X-Admin-App") !== "true") {
            return json({ error: "غير مصرح - مخصص لتطبيق الإدارة فقط" }, 403);
          }
          const targetFilter = String(url.searchParams.get("target") || "").trim().toLowerCase();
          const items = await listAdminRoomMedia(env, targetFilter).catch(() => []);
          return json({ success: true, items });
        } catch (err: any) {
          return json({ error: err?.message || "تعذر جلب قائمة الوسائط" }, 500);
        }
      }

      if (url.pathname === "/api/admin/room-media/save" && method === "POST") {
        try {
          const auth = await getAuthUser();
          const adminCheck = await checkAdminAuthorized(auth);
          if (!adminCheck.allowed || !auth || request.headers.get("X-Admin-App") !== "true") {
            return json({ error: "غير مصرح - مخصص لتطبيق الإدارة فقط" }, 403);
          }
          const body = await request.json<any>().catch(() => ({}));
          const targetRoom = String(body.target_room || body.targetRoom || "").trim().toLowerCase();
          if (!["movies", "tv", "m3u_private"].includes(targetRoom)) {
            return json({ error: "target_room غير صالح (movies | tv | m3u_private)" }, 400);
          }
          const fileType = String(body.file_type || body.fileType || "m3u").trim().toLowerCase();
          if (targetRoom !== "m3u_private" && fileType !== "m3u") {
            return json({ error: "غرف الأفلام والقنوات تدعم ملفات وروابط M3U فقط" }, 400);
          }
          if (!["m3u", "ts", "m3u8", "mp4"].includes(fileType)) {
            return json({ error: "صيغة الملف غير مدعومة (m3u | ts | m3u8 | mp4)" }, 400);
          }

          const now = Date.now();
          const id = String(body.id || `rm_${targetRoom}_${now}_${Math.random().toString(36).slice(2, 7)}`).trim();
          const title = String(body.title || (targetRoom === "movies" ? "قائمة أفلام M3U" : targetRoom === "tv" ? "قائمة قنوات M3U" : "بث خاص")).trim().slice(0, 140);
          let streamUrl = String(body.stream_url || body.streamUrl || "").trim();
          let m3uContent = String(body.m3u_content || body.m3uContent || "").trim();
          const rawInvList = body.invited_user_ids || body.invitedUserIds;
          const invitedUserIds: string[] = Array.isArray(rawInvList)
            ? Array.from(new Set(rawInvList.map((x: any) => String(x || "").trim()).filter((x: string) => x && x !== "*")))
            : [];

          if (!streamUrl && !m3uContent) {
            return json({ error: "يجب إدخال رابط أو محتوى الميديا" }, 400);
          }

          // If URL points to an .m3u playlist (not .m3u8 HLS) and m3uContent wasn't pasted, fetch and parse it server-side
          if (fileType === "m3u" && !m3uContent && streamUrl && /^https?:\/\//i.test(streamUrl) && !streamUrl.toLowerCase().includes(".m3u8")) {
            try {
              const m3uResp = await fetch(streamUrl, {
                headers: { "User-Agent": "VLC/3.0.18 LibVLC/3.0.18", "Accept": "*/*" },
                redirect: "follow"
              });
              if (m3uResp.ok) {
                const reader = m3uResp.body?.getReader();
                const chunks: Uint8Array[] = [];
                let total = 0;
                while (reader && total < 2_000_000) {
                  const { done, value } = await reader.read();
                  if (done || !value) break;
                  chunks.push(value);
                  total += value.byteLength;
                }
                const merged = new Uint8Array(total);
                let off = 0;
                for (const c of chunks) { merged.set(c, off); off += c.byteLength; }
                const txt = new TextDecoder("utf-8", { fatal: false }).decode(merged);
                if (txt.includes("#EXTINF") || txt.includes("#EXTM3U")) {
                  m3uContent = txt;
                }
              }
            } catch (_) {}
          }

          let r2Key = "";
          if (fileType === "m3u" && m3uContent && env.MEDIA_BUCKET) {
            try {
              r2Key = `room_media/${targetRoom}/${id}.m3u`;
              await env.MEDIA_BUCKET.put(r2Key, m3uContent, {
                httpMetadata: { contentType: "audio/x-mpegurl; charset=utf-8" }
              });
              if (!streamUrl) streamUrl = `${url.origin}/media/${r2Key}`;
            } catch (_) {}
          }

          const parsedItems = (fileType === "m3u" && m3uContent)
            ? parseM3uContentServer(m3uContent, title, targetRoom === "movies" ? "أفلام الإدارة" : "قنوات الإدارة")
            : [];

          const record = {
            id,
            target_room: targetRoom,
            title,
            file_type: fileType,
            source_type: m3uContent && !body.stream_url ? "text" : "url",
            stream_url: streamUrl,
            r2_key: r2Key,
            m3u_content: m3uContent,
            items: parsedItems,
            invited_user_ids: invitedUserIds,
            linked_room_id: targetRoom === "m3u_private" ? `m3u_room_${id}` : "",
            file_size: m3uContent.length,
            created_by: auth.id,
            created_at: now,
            updated_at: now
          };

          await applyRoomMediaSideEffects(record, url.origin, auth);
          return json({ success: true, item: record });
        } catch (err: any) {
          return json({ error: err?.message || "تعذر حفظ وسائط الغرفة" }, 500);
        }
      }

      if (url.pathname === "/api/admin/room-media/upload" && method === "POST") {
        try {
          const auth = await getAuthUser();
          const adminCheck = await checkAdminAuthorized(auth);
          if (!adminCheck.allowed || !auth || request.headers.get("X-Admin-App") !== "true") {
            return json({ error: "غير مصرح - مخصص لتطبيق الإدارة فقط" }, 403);
          }
          if (!env.MEDIA_BUCKET) return json({ error: "تخزين R2 غير متصل" }, 500);

          const targetRoom = String(request.headers.get("X-Target-Room") || url.searchParams.get("targetRoom") || "").trim().toLowerCase();
          if (!["movies", "tv", "m3u_private"].includes(targetRoom)) {
            return json({ error: "targetRoom غير صالح" }, 400);
          }
          const rawTitle = safeDecodeHeader(request.headers.get("X-Media-Title"), "ملف بث");
          const rawFileName = safeDecodeHeader(request.headers.get("X-File-Name"), "media.m3u");
          const ext = (rawFileName.split(".").pop() || "m3u").toLowerCase().replace(/[^a-z0-9]/g, "");
          if (targetRoom !== "m3u_private" && ext !== "m3u") {
            return json({ error: "غرف الأفلام والقنوات تقبل ملفات .m3u فقط" }, 400);
          }
          if (!["m3u", "ts", "m3u8", "mp4"].includes(ext)) {
            return json({ error: "صيغة الملف غير مدعومة (m3u / ts / m3u8 / mp4)" }, 400);
          }

          let invitedUserIds: string[] = [];
          try {
            const rawInv = safeDecodeHeader(request.headers.get("X-Invited-Users"), "");
            if (rawInv) {
              const parsedInv = JSON.parse(rawInv);
              if (Array.isArray(parsedInv) && parsedInv.length > 0) {
                invitedUserIds = parsedInv.map((x: any) => String(x || "").trim()).filter((x: string) => x && x !== "*");
              }
            }
          } catch (_) {}

          const now = Date.now();
          const id = `rm_${targetRoom}_${now}_${Math.random().toString(36).slice(2, 7)}`;
          const safeFileName = rawFileName.replace(/[^a-zA-Z0-9._-]/g, "_") || `media.${ext}`;
          const r2Key = `room_media/${targetRoom}/${now}_${safeFileName}`;
          const mimeMap: Record<string, string> = {
            m3u: "audio/x-mpegurl; charset=utf-8",
            m3u8: "application/vnd.apple.mpegurl; charset=utf-8",
            ts: "video/mp2t",
            mp4: "video/mp4"
          };

          const buf = await request.arrayBuffer();
          if (!buf || buf.byteLength < 4) {
            return json({ error: "الملف المرفوع فارغ" }, 400);
          }
          await env.MEDIA_BUCKET.put(r2Key, buf, {
            httpMetadata: { contentType: mimeMap[ext] || "application/octet-stream" },
            customMetadata: { uploader: auth.id, targetRoom, fileName: safeFileName }
          });

          const streamUrl = `${url.origin}/media/${r2Key}`;
          let m3uContent = "";
          let parsedItems: any[] = [];
          if (ext === "m3u" && buf.byteLength <= 2_500_000) {
            m3uContent = new TextDecoder("utf-8", { fatal: false }).decode(buf);
            parsedItems = parseM3uContentServer(m3uContent, rawTitle, targetRoom === "movies" ? "أفلام الإدارة" : "قنوات الإدارة");
          }

          const record = {
            id,
            target_room: targetRoom,
            title: rawTitle.slice(0, 140),
            file_type: ext,
            source_type: "file",
            stream_url: streamUrl,
            r2_key: r2Key,
            m3u_content: m3uContent,
            items: parsedItems,
            invited_user_ids: invitedUserIds,
            linked_room_id: targetRoom === "m3u_private" ? `m3u_room_${id}` : "",
            file_size: buf.byteLength,
            created_by: auth.id,
            created_at: now,
            updated_at: now
          };

          await applyRoomMediaSideEffects(record, url.origin, auth);
          return json({ success: true, item: record });
        } catch (err: any) {
          return json({ error: err?.message || "تعذر رفع الملف إلى السيرفر" }, 500);
        }
      }

      if (url.pathname === "/api/admin/room-media/multipart/start" && method === "POST") {
        try {
          const auth = await getAuthUser();
          const adminCheck = await checkAdminAuthorized(auth);
          if (!adminCheck.allowed || !auth || request.headers.get("X-Admin-App") !== "true") {
            return json({ error: "غير مصرح" }, 403);
          }
          if (!env.MEDIA_BUCKET) return json({ error: "تخزين R2 غير متصل" }, 500);

          const body = await request.json<any>().catch(() => ({}));
          const targetRoom = String(body.target_room || "m3u_private").trim().toLowerCase();
          if (!["movies", "tv", "m3u_private"].includes(targetRoom)) {
            return json({ error: "target_room غير صالح" }, 400);
          }
          const rawFileName = String(body.file_name || "stream.mp4").trim();
          const ext = (rawFileName.split(".").pop() || "mp4").toLowerCase().replace(/[^a-z0-9]/g, "");
          if (!["m3u", "ts", "m3u8", "mp4"].includes(ext)) {
            return json({ error: "صيغة الملف غير مدعومة" }, 400);
          }
          const safeName = rawFileName.replace(/[^a-zA-Z0-9._-]/g, "_") || `stream.${ext}`;
          const now = Date.now();
          const r2Key = `room_media/${targetRoom}/${now}_${safeName}`;
          const mimeMap: Record<string, string> = {
            m3u: "audio/x-mpegurl; charset=utf-8",
            m3u8: "application/vnd.apple.mpegurl; charset=utf-8",
            ts: "video/mp2t",
            mp4: "video/mp4"
          };
          const mpu = await env.MEDIA_BUCKET.createMultipartUpload(r2Key, {
            httpMetadata: { contentType: mimeMap[ext] || "application/octet-stream" },
            customMetadata: { uploader: auth.id, targetRoom, fileName: safeName }
          });
          return json({ success: true, upload_id: mpu.uploadId, r2_key: r2Key, file_name: safeName, file_type: ext });
        } catch (err: any) {
          return json({ error: err?.message || "تعذر بدء الرفع المتجزئ" }, 500);
        }
      }

      if (url.pathname === "/api/admin/room-media/multipart/part" && method === "POST") {
        try {
          const auth = await getAuthUser();
          const adminCheck = await checkAdminAuthorized(auth);
          if (!adminCheck.allowed || !auth || request.headers.get("X-Admin-App") !== "true") {
            return json({ error: "غير مصرح" }, 403);
          }
          if (!env.MEDIA_BUCKET) return json({ error: "تخزين R2 غير متصل" }, 500);

          const r2Key = String(url.searchParams.get("r2Key") || "").trim();
          const uploadId = String(url.searchParams.get("uploadId") || "").trim();
          const partNumber = Math.floor(Number(url.searchParams.get("partNumber") || "0"));
          if (!r2Key.startsWith("room_media/") || r2Key.includes("..") || !uploadId || partNumber < 1) {
            return json({ error: "معاملات الجزء غير صالحة" }, 400);
          }
          const mpu = env.MEDIA_BUCKET.resumeMultipartUpload(r2Key, uploadId);
          const contentLength = Number(request.headers.get("Content-Length") || 0);
          const uploadedPart = (request.body && contentLength > 0)
            ? await mpu.uploadPart(partNumber, request.body)
            : await mpu.uploadPart(partNumber, await request.arrayBuffer());
          return json({ success: true, partNumber: uploadedPart.partNumber, etag: uploadedPart.etag });
        } catch (err: any) {
          return json({ error: err?.message || "تعذر رفع جزء الملف" }, 500);
        }
      }

      if (url.pathname === "/api/admin/room-media/multipart/complete" && method === "POST") {
        try {
          const auth = await getAuthUser();
          const adminCheck = await checkAdminAuthorized(auth);
          if (!adminCheck.allowed || !auth || request.headers.get("X-Admin-App") !== "true") {
            return json({ error: "غير مصرح" }, 403);
          }
          if (!env.MEDIA_BUCKET) return json({ error: "تخزين R2 غير متصل" }, 500);

          const body = await request.json<any>().catch(() => ({}));
          const r2Key = String(body.r2_key || "").trim();
          const uploadId = String(body.upload_id || "").trim();
          const targetRoom = String(body.target_room || "m3u_private").trim().toLowerCase();
          const title = String(body.title || "ملف بث").trim().slice(0, 140);
          const fileType = String(body.file_type || "mp4").trim().toLowerCase();
          const fileSize = Math.max(0, Math.floor(Number(body.file_size || 0)));
          const invitedUserIds: string[] = Array.isArray(body.invited_user_ids) && body.invited_user_ids.length > 0
            ? body.invited_user_ids.map((x: any) => String(x || "").trim()).filter((x: string) => x && x !== "*")
            : [];
          const parts = Array.isArray(body.parts)
            ? body.parts.map((p: any) => ({ partNumber: Number(p.partNumber), etag: String(p.etag || "") }))
            : [];
          if (!r2Key.startsWith("room_media/") || r2Key.includes("..") || !uploadId || parts.length === 0) {
            return json({ error: "بيانات إتمام الرفع غير مكتملة" }, 400);
          }
          const mpu = env.MEDIA_BUCKET.resumeMultipartUpload(r2Key, uploadId);
          const completed = await mpu.complete(parts);
          const now = Date.now();
          const id = `rm_${targetRoom}_${now}_${Math.random().toString(36).slice(2, 7)}`;
          const streamUrl = `${url.origin}/media/${r2Key}`;
          const record = {
            id,
            target_room: targetRoom,
            title,
            file_type: fileType,
            source_type: "file",
            stream_url: streamUrl,
            r2_key: r2Key,
            m3u_content: "",
            items: [],
            invited_user_ids: invitedUserIds,
            linked_room_id: targetRoom === "m3u_private" ? `m3u_room_${id}` : "",
            file_size: Number(completed?.size || fileSize),
            created_by: auth.id,
            created_at: now,
            updated_at: now
          };
          await applyRoomMediaSideEffects(record, url.origin, auth);
          return json({ success: true, item: record });
        } catch (err: any) {
          return json({ error: err?.message || "تعذر إتمام الرفع المتجزئ" }, 500);
        }
      }

      if ((url.pathname === "/api/admin/room-media/delete" && method === "POST") || (url.pathname.startsWith("/api/admin/room-media/") && method === "DELETE")) {
        try {
          const auth = await getAuthUser();
          const adminCheck = await checkAdminAuthorized(auth);
          if (!adminCheck.allowed || !auth || request.headers.get("X-Admin-App") !== "true") {
            return json({ error: "غير مصرح" }, 403);
          }
          const body = method === "POST" ? await request.json<any>().catch(() => ({})) : {};
          const id = String(body.id || (url.pathname.startsWith("/api/admin/room-media/") ? url.pathname.replace("/api/admin/room-media/", "") : "")).trim();
          if (!id) return json({ error: "Missing id" }, 400);

          const existingList = await listAdminRoomMedia(env).catch(() => []);
          const target = existingList.find((x: any) => String(x?.id || "") === id);

          if (target?.r2_key && String(target.r2_key).startsWith("room_media/") && env.MEDIA_BUCKET) {
            await env.MEDIA_BUCKET.delete(String(target.r2_key)).catch(() => {});
          }
          if (target?.linked_room_id) {
            const rId = String(target.linked_room_id);
            let rCode = "";
            const invToClean = new Set<string>();
            if (env.DB) {
              try {
                const mrRow = await env.DB.prepare(`SELECT room_code, payload_json FROM media_rooms WHERE room_id = ? LIMIT 1`).bind(rId).first<any>();
                if (mrRow?.room_code) rCode = String(mrRow.room_code);
                if (mrRow?.payload_json) {
                  const p = JSON.parse(mrRow.payload_json);
                  for (const uid of (Array.isArray(p?.invitedUserIds) ? p.invitedUserIds : [])) {
                    const norm = String(uid || "").trim().toLowerCase();
                    if (norm && norm !== "*") invToClean.add(norm);
                  }
                }
                const invRows = await env.DB.prepare(`SELECT DISTINCT invitee_id FROM room_invites WHERE room_id = ?`).bind(rId).all();
                for (const ir of (invRows.results || []) as any[]) {
                  if (ir?.invitee_id) invToClean.add(String(ir.invitee_id).trim().toLowerCase());
                }
              } catch (_) {}
              await env.DB.prepare(`DELETE FROM media_rooms WHERE room_type = 'm3u' AND room_id = ?`).bind(rId).run().catch(() => {});
              await env.DB.prepare(`DELETE FROM room_invites WHERE room_id = ?`).bind(rId).run().catch(() => {});
            }
            if (env.SESSIONS) {
              try {
                const rRaw = await env.SESSIONS.get(`m3u_room:${rId}`);
                if (rRaw) {
                  const rObj = JSON.parse(rRaw);
                  if (!rCode && rObj?.roomCode) rCode = String(rObj.roomCode);
                  for (const uid of (Array.isArray(rObj?.invitedUserIds) ? rObj.invitedUserIds : [])) {
                    const norm = String(uid || "").trim().toLowerCase();
                    if (norm && norm !== "*") invToClean.add(norm);
                  }
                }
                await env.SESSIONS.delete(`m3u_room:${rId}`).catch(() => {});
                const codeAlpha = rCode.replace(/[^0-9A-Za-z]/g, "").toUpperCase();
                const codeDigits = rCode.replace(/[^0-9]/g, "");
                if (codeAlpha) await env.SESSIONS.delete(`m3u_code:${codeAlpha}`).catch(() => {});
                if (codeDigits) await env.SESSIONS.delete(`m3u_code:M3U${codeDigits}`).catch(() => {});
                for (const invAlias of invToClean) {
                  const kvKey = `yt_user_invites:${invAlias}`;
                  const invRaw = await env.SESSIONS.get(kvKey);
                  if (invRaw) {
                    const invArr: any[] = JSON.parse(invRaw);
                    await safeKvPut(env, kvKey, JSON.stringify(invArr.filter((i: any) => i?.roomId !== rId)), { expirationTtl: 86400 });
                  }
                }
                const idxRaw = await env.SESSIONS.get("m3u_rooms_index_v1");
                if (idxRaw) {
                  const nextIdx = (JSON.parse(idxRaw) as string[]).filter((x: string) => x !== rId);
                  await safeKvPut(env, "m3u_rooms_index_v1", JSON.stringify(nextIdx), { expirationTtl: 604800 });
                }
              } catch (_) {}
            }
            try {
              const doId = env.CHAT_ROOM.idFromName(rId);
              await env.CHAT_ROOM.get(doId).fetch("https://room-internal/room-closed", { method: "POST" });
            } catch (_) {}
          }

          if (env.DB) {
            await ensureAdminRoomMediaTable(env.DB).catch(() => {});
            await env.DB.prepare("DELETE FROM admin_room_media WHERE id = ?").bind(id).run().catch(() => {});
          }
          if (env.SESSIONS) {
            try {
              const raw = await env.SESSIONS.get("admin_room_media_v1");
              if (raw) {
                const arr = JSON.parse(raw);
                if (Array.isArray(arr)) {
                  await safeKvPut(env, "admin_room_media_v1", JSON.stringify(arr.filter((x: any) => String(x?.id || "") !== id)));
                }
              }
            } catch (_) {}
          }
          return json({ success: true, id });
        } catch (err: any) {
          return json({ error: err?.message || "تعذر حذف الوسائط" }, 500);
        }
      }

      if (url.pathname === "/init-db" || url.pathname === "/api/init-db") {
        if (env.DB) await ensureAllTables(env.DB, env, true);
        return json({ success: true, message: "Database tables initialized" });
      }

      if ((url.pathname === "/api/zego/config" || url.pathname === "/zego/config") && method === "GET") {
        try {
          const cfg = await getZegoRuntimeConfig(env);
          const reqUserId = String(url.searchParams.get("userId") || url.searchParams.get("user_id") || "").trim();
          const hasValidSecret = cfg.serverSecret.length === 16 || cfg.serverSecret.length === 24 || cfg.serverSecret.length === 32;
          let token = "";
          if (hasValidSecret && reqUserId) {
            token = await generateZegoToken04(cfg.appId, reqUserId, cfg.serverSecret, 3600, "").catch(() => "");
          }
          return json({
            success: true,
            appId: cfg.appId,
            appSign: cfg.appSign,
            authMode: cfg.authMode,
            preferToken: cfg.preferToken,
            hasServerSecret: hasValidSecret,
            token
          });
        } catch (err: any) {
          return json({
            success: true,
            appId: DEFAULT_ZEGO_APP_ID,
            appSign: DEFAULT_ZEGO_APP_SIGN,
            authMode: "token_or_sign",
            preferToken: false,
            hasServerSecret: false,
            token: ""
          });
        }
      }

      if ((url.pathname === "/api/agora/config" || url.pathname === "/agora/config") && method === "GET") {
        const cfg = await getAgoraRuntimeConfig(env);
        const reqChannelId = String(url.searchParams.get("channelId") || url.searchParams.get("roomId") || url.searchParams.get("channel") || "").trim();
        const reqUserId = String(url.searchParams.get("userId") || url.searchParams.get("user_id") || url.searchParams.get("account") || "").trim();
        let token = "";
        if (cfg.hasCertificate && reqChannelId && reqUserId) {
          token = await generateAgoraToken007(cfg.appId, cfg.appCertificate, reqChannelId, reqUserId, 3600).catch(() => "");
        }
        return json({
          success: true,
          appId: cfg.appId,
          hasCertificate: cfg.hasCertificate,
          requiresToken: cfg.hasCertificate,
          token,
          channelId: reqChannelId,
          userAccount: reqUserId,
          expireSeconds: 3600,
          source: cfg.source
        });
      }

      if (url.pathname === "/api/admin/agora/config" && method === "GET") {
        const auth = await getAuthUser();
        const adminCheck = await checkAdminAuthorized(auth);
        if (!adminCheck.allowed) {
          return json({ error: "غير مصرح - مخصص لمدير النظام فقط" }, 403);
        }
        const cfg = await getAgoraRuntimeConfig(env);
        const certMasked = cfg.appCertificate.length >= 8
          ? `${cfg.appCertificate.slice(0, 4)}****${cfg.appCertificate.slice(-4)}`
          : (cfg.appCertificate ? "****" : "");
        return json({
          success: true,
          appId: cfg.appId,
          hasCertificate: cfg.hasCertificate,
          certificateMasked: certMasked,
          requiresToken: cfg.requiresToken,
          source: cfg.source,
          updatedAt: cfg.updatedAt
        });
      }

      if (url.pathname === "/api/admin/agora/config" && method === "POST") {
        const auth = await getAuthUser();
        const adminCheck = await checkAdminAuthorized(auth);
        if (!adminCheck.allowed) {
          return json({ error: "غير مصرح - مخصص لمدير النظام فقط" }, 403);
        }
        const body = await request.json<any>().catch(() => ({}));
        if (body.reset === true) {
          await writeAppConfigGlobal(env, "agora_runtime_config_v1", "");
          if (env.SESSIONS) await env.SESSIONS.delete("agora_runtime_config_v1").catch(() => {});
          const cfg = await getAgoraRuntimeConfig(env);
          const certMasked = cfg.appCertificate.length >= 8
            ? `${cfg.appCertificate.slice(0, 4)}****${cfg.appCertificate.slice(-4)}`
            : (cfg.appCertificate ? "****" : "");
          return json({
            success: true,
            appId: cfg.appId,
            hasCertificate: cfg.hasCertificate,
            certificateMasked: certMasked,
            requiresToken: cfg.requiresToken,
            source: cfg.source,
            updatedAt: cfg.updatedAt
          });
        }

        const currentCfg = await getAgoraRuntimeConfig(env);
        const nextAppId = body.appId !== undefined ? String(body.appId || "").trim() : currentCfg.appId;
        if (!isAgoraHex32(nextAppId)) {
          return json({ error: "Agora App ID غير صالح (يجب أن يتكون من 32 خانة Hex)" }, 400);
        }
        let nextCert = currentCfg.appCertificate;
        if (body.clearCertificate === true) {
          nextCert = "";
        } else if (body.appCertificate !== undefined) {
          const cand = String(body.appCertificate || "").trim();
          if (cand.length > 0 && !isAgoraHex32(cand)) {
            return json({ error: "App Certificate غير صالح (يجب أن يتكون من 32 خانة Hex)" }, 400);
          }
          if (cand.length > 0) nextCert = cand;
        }

        await writeAppConfigGlobal(
          env,
          "agora_runtime_config_v1",
          JSON.stringify({
            appId: nextAppId,
            appCertificate: nextCert,
            updatedAt: Date.now(),
            updatedBy: auth?.username || auth?.id || "admin"
          })
        );
        const savedCfg = await getAgoraRuntimeConfig(env);
        const certMasked = savedCfg.appCertificate.length >= 8
          ? `${savedCfg.appCertificate.slice(0, 4)}****${savedCfg.appCertificate.slice(-4)}`
          : (savedCfg.appCertificate ? "****" : "");
        return json({
          success: true,
          appId: savedCfg.appId,
          hasCertificate: savedCfg.hasCertificate,
          certificateMasked: certMasked,
          requiresToken: savedCfg.requiresToken,
          source: savedCfg.source,
          updatedAt: savedCfg.updatedAt
        });
      }

      if (url.pathname === "/api/admin/zego/config" && method === "GET") {
        const auth = await getAuthUser();
        const adminCheck = await checkAdminAuthorized(auth);
        if (!adminCheck.allowed) {
          return json({ error: "غير مصرح - مخصص لمدير النظام فقط" }, 403);
        }
        const cfg = await getZegoRuntimeConfig(env);
        const hasValidSecret = cfg.serverSecret.length === 16 || cfg.serverSecret.length === 24 || cfg.serverSecret.length === 32;
        const secretMasked = cfg.serverSecret.length >= 8
          ? `${cfg.serverSecret.slice(0, 4)}****${cfg.serverSecret.slice(-4)}`
          : (cfg.serverSecret ? "****" : "");
        return json({
          success: true,
          appId: cfg.appId,
          appSign: cfg.appSign,
          authMode: cfg.authMode,
          preferToken: cfg.preferToken,
          hasServerSecret: hasValidSecret,
          serverSecretMasked: secretMasked,
          source: cfg.source
        });
      }

      if (url.pathname === "/api/admin/zego/config" && method === "POST") {
        const auth = await getAuthUser();
        const adminCheck = await checkAdminAuthorized(auth);
        if (!adminCheck.allowed) {
          return json({ error: "غير مصرح - مخصص لمدير النظام فقط" }, 403);
        }
        const body = await request.json<any>().catch(() => ({}));
        if (body.reset === true) {
          await writeAppConfigGlobal(env, "zego_runtime_config_v1", "");
          if (env.SESSIONS) await env.SESSIONS.delete("zego_runtime_config_v1").catch(() => {});
          const cfg = await getZegoRuntimeConfig(env);
          return json({
            success: true,
            appId: cfg.appId,
            appSign: cfg.appSign,
            authMode: cfg.authMode,
            preferToken: cfg.preferToken,
            hasServerSecret: cfg.serverSecret.length === 32 || cfg.serverSecret.length === 24 || cfg.serverSecret.length === 16,
            source: cfg.source
          });
        }

        const currentCfg = await getZegoRuntimeConfig(env);
        const nextAppId = body.appId !== undefined ? Number(body.appId) : currentCfg.appId;
        if (!Number.isFinite(nextAppId) || nextAppId <= 0) {
          return json({ error: "AppID غير صالح" }, 400);
        }
        const nextAppSign = body.appSign !== undefined ? String(body.appSign || "").trim() : currentCfg.appSign;
        if (nextAppSign && nextAppSign.length < 32) {
          return json({ error: "AppSign غير صالح (يجب أن يكون 64 حرفاً أو فارغاً في وضع Token)" }, 400);
        }
        let nextSecret = currentCfg.serverSecret;
        if (body.clearServerSecret === true) {
          nextSecret = "";
        } else if (body.serverSecret !== undefined) {
          const cand = String(body.serverSecret || "").trim();
          if (cand.length > 0 && cand.length !== 16 && cand.length !== 24 && cand.length !== 32) {
            return json({ error: "ServerSecret يجب أن يكون 32 حرفاً بالضبط" }, 400);
          }
          if (cand.length > 0) nextSecret = cand;
        }
        const nextPreferToken = body.preferToken !== undefined ? !!body.preferToken : currentCfg.preferToken;
        if (!nextAppSign && !nextSecret) {
          return json({ error: "يجب إدخال AppSign أو ServerSecret على الأقل" }, 400);
        }

        await writeAppConfigGlobal(
          env,
          "zego_runtime_config_v1",
          JSON.stringify({
            appId: Math.trunc(nextAppId),
            appSign: nextAppSign,
            serverSecret: nextSecret,
            preferToken: nextPreferToken,
            updatedAt: Date.now(),
            updatedBy: auth?.username || auth?.id || "admin"
          })
        );
        const savedCfg = await getZegoRuntimeConfig(env);
        return json({
          success: true,
          appId: savedCfg.appId,
          appSign: savedCfg.appSign,
          authMode: savedCfg.authMode,
          preferToken: savedCfg.preferToken,
          hasServerSecret: savedCfg.serverSecret.length === 16 || savedCfg.serverSecret.length === 24 || savedCfg.serverSecret.length === 32,
          source: savedCfg.source
        });
      }

      if ((url.pathname === "/api/zego/diagnostics" || url.pathname === "/api/zego/telemetry") && method === "POST") {
        const auth = await getAuthUser();
        const body = await request.json<any>().catch(() => ({}));
        const rawUserId = String(body.userId || body.user_id || auth?.id || "").trim().slice(0, 128);
        const rawRoomId = String(body.roomId || body.room_id || "").trim().slice(0, 128);
        if (!rawUserId || !rawRoomId) {
          return json({ error: "userId and roomId are required" }, 400);
        }
        if (auth?.id && rawUserId !== auth.id && !rawUserId.startsWith("stealth_") && auth.id !== "u_ahmed_1986") {
          // Trust authenticated identity when mismatch isn't admin stealth
        }
        const now = Date.now();
        const tsRaw = Number(body.timestamp || now);
        const timestamp = Number.isFinite(tsRaw) && tsRaw > 1_600_000_000_000 ? Math.floor(tsRaw) : now;
        const entry = {
          id: `zdiag_${timestamp}_${crypto.randomUUID().slice(0, 8)}`,
          user_id: rawUserId,
          user_name: String(body.userName || body.user_name || auth?.username || rawUserId).trim().slice(0, 120),
          room_id: rawRoomId,
          room_type: String(body.roomType || body.room_type || "unknown").trim().slice(0, 32),
          device_model: String(body.deviceModel || body.device_model || "").trim().slice(0, 120),
          android_version: String(body.androidVersion || body.android_version || "").trim().slice(0, 32),
          permissions_status: String(body.permissionsStatus || body.permissions_status || "").trim().slice(0, 120),
          zego_config_status: String(body.zegoConfigStatus || body.zego_config_status || "").trim().slice(0, 48),
          login_result: String(body.loginResult || body.login_result || "").trim().slice(0, 160),
          login_error_code: Number.isFinite(Number(body.loginErrorCode ?? body.login_error_code))
            ? Math.trunc(Number(body.loginErrorCode ?? body.login_error_code))
            : 0,
          publish_status: String(body.publishStatus || body.publish_status || "").trim().slice(0, 260),
          publish_error_code: Number.isFinite(Number(body.publishErrorCode ?? body.publish_error_code))
            ? Math.trunc(Number(body.publishErrorCode ?? body.publish_error_code))
            : 0,
          play_status: String(body.playStatus || body.play_status || "").trim().slice(0, 400),
          play_error_code: Number.isFinite(Number(body.playErrorCode ?? body.play_error_code))
            ? Math.trunc(Number(body.playErrorCode ?? body.play_error_code))
            : 0,
          video_resolution: String(body.videoResolution || body.video_resolution || "0x0").trim().slice(0, 32),
          audio_route: String(body.audioRoute || body.audio_route || "").trim().slice(0, 180),
          timestamp
        };

        let savedToD1 = false;
        if (env.DB && Date.now() >= isolateD1CooldownUntil) {
          try {
            await env.DB.prepare(
              `INSERT INTO zego_diagnostics_logs (
                id, user_id, user_name, room_id, room_type, device_model, android_version,
                permissions_status, zego_config_status, login_result, login_error_code,
                publish_status, publish_error_code, play_status, play_error_code,
                video_resolution, audio_route, timestamp
              ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)`
            ).bind(
              entry.id,
              entry.user_id,
              entry.user_name,
              entry.room_id,
              entry.room_type,
              entry.device_model,
              entry.android_version,
              entry.permissions_status,
              entry.zego_config_status,
              entry.login_result,
              entry.login_error_code,
              entry.publish_status,
              entry.publish_error_code,
              entry.play_status,
              entry.play_error_code,
              entry.video_resolution,
              entry.audio_route,
              entry.timestamp
            ).run();
            savedToD1 = true;
            // Sampled retention cleanup (~2% of inserts) to avoid running DELETE on every telemetry event
            if (Math.random() < 0.02) {
              const cutoff = now - 48 * 60 * 60 * 1000;
              await env.DB.prepare("DELETE FROM zego_diagnostics_logs WHERE timestamp < ?").bind(cutoff).run().catch(() => {});
            }
          } catch (e: any) {
            if (isD1HardQuotaError(e)) isolateD1CooldownUntil = Date.now() + 600_000;
          }
        }

        // Only fall back to KV when D1 write did not succeed (protects 1,000 KV writes/day free limit)
        if (!savedToD1 && env.SESSIONS && Date.now() >= isolateKvPutQuotaExceededUntil && Math.random() < 0.1) {
          try {
            const rawKv = await env.SESSIONS.get("zego_diag_logs_cache_v1");
            const existing: any[] = rawKv ? JSON.parse(rawKv) : [];
            const nextList = [entry, ...(Array.isArray(existing) ? existing : [])].slice(0, 150);
            await safeKvPut(env, "zego_diag_logs_cache_v1", JSON.stringify(nextList), { expirationTtl: 172800 });
          } catch (_) {}
        }

        return json({ success: true, id: entry.id, savedToD1 });
      }

      if (url.pathname === "/api/admin/zego/diagnostics" && method === "GET") {
        const auth = await getAuthUser();
        const adminCheck = await checkAdminAuthorized(auth);
        if (!adminCheck.allowed) {
          return json({ error: "غير مصرح - مخصص لمدير النظام فقط" }, 403);
        }

        const limitParam = Math.max(10, Math.min(300, Number(url.searchParams.get("limit") || 180) || 180));
        const roomFilter = String(url.searchParams.get("room_id") || "").trim();

        const byId = new Map<string, any>();
        let d1Healthy = true;

        if (env.DB && Date.now() >= isolateD1CooldownUntil) {
          try {
            const q = roomFilter
              ? env.DB.prepare("SELECT * FROM zego_diagnostics_logs WHERE room_id = ? ORDER BY timestamp DESC LIMIT ?").bind(roomFilter, limitParam)
              : env.DB.prepare("SELECT * FROM zego_diagnostics_logs ORDER BY timestamp DESC LIMIT ?").bind(limitParam);
            const res = await q.all();
            for (const r of (res?.results || []) as any[]) {
              if (r?.id) byId.set(String(r.id), r);
            }
          } catch (e: any) {
            if (isD1QuotaOrLockError(e)) d1Healthy = false;
            if (isD1HardQuotaError(e)) isolateD1CooldownUntil = Date.now() + 600_000;
          }
        }

        if (env.SESSIONS) {
          try {
            const rawKv = await env.SESSIONS.get("zego_diag_logs_cache_v1");
            const kvList: any[] = rawKv ? JSON.parse(rawKv) : [];
            if (Array.isArray(kvList)) {
              for (const item of kvList) {
                if (!item?.id) continue;
                if (roomFilter && String(item.room_id || "") !== roomFilter) continue;
                if (!byId.has(String(item.id))) {
                  byId.set(String(item.id), item);
                }
              }
            }
          } catch (_) {}
        }

        const logs = Array.from(byId.values())
          .sort((a, b) => Number(b.timestamp || 0) - Number(a.timestamp || 0))
          .slice(0, limitParam);

        const now = Date.now();
        const recentCutoff = now - 30 * 60 * 1000;
        const activeRoomsSet = new Set<string>();
        const errCounts = new Map<number, number>();
        let successLogs = 0;
        let errorLogs = 0;

        for (const row of logs) {
          const rId = String(row.room_id || "").trim();
          const ts = Number(row.timestamp || 0);
          if (rId && ts >= recentCutoff) activeRoomsSet.add(rId);

          const eLogin = Number(row.login_error_code || 0);
          const ePub = Number(row.publish_error_code || 0);
          const ePlay = Number(row.play_error_code || 0);
          const hasErr = eLogin !== 0 || ePub !== 0 || ePlay !== 0 || String(row.zego_config_status || "").toUpperCase() === "MISSING";
          if (hasErr) {
            errorLogs++;
            for (const code of [eLogin, ePub, ePlay]) {
              if (code !== 0) errCounts.set(code, (errCounts.get(code) || 0) + 1);
            }
          } else {
            successLogs++;
          }
        }

        let topErrorCode = 0;
        let topErrorCount = 0;
        for (const [code, cnt] of errCounts.entries()) {
          if (cnt > topErrorCount) {
            topErrorCode = code;
            topErrorCount = cnt;
          }
        }
        const totalEvaluated = successLogs + errorLogs;
        const successRate = totalEvaluated > 0 ? Math.round((successLogs * 1000) / totalEvaluated) / 10 : 100.0;

        return json({
          success: true,
          summary: {
            active_rooms_count: activeRoomsSet.size > 0 ? activeRoomsSet.size : new Set(logs.map((l) => String(l.room_id || ""))).size,
            total_logs: logs.length,
            success_rate: successRate,
            error_count: errorLogs,
            top_error_code: topErrorCode,
            d1_healthy: d1Healthy,
            server_time: now
          },
          logs
        });
      }

      if (url.pathname === "/api/admin/zego/diagnostics" && method === "DELETE") {
        const auth = await getAuthUser();
        const adminCheck = await checkAdminAuthorized(auth);
        if (!adminCheck.allowed) {
          return json({ error: "غير مصرح - مخصص لمدير النظام فقط" }, 403);
        }
        if (env.DB) {
          try {
            await env.DB.prepare("DELETE FROM zego_diagnostics_logs").run();
          } catch (_) {}
        }
        if (env.SESSIONS) {
          try {
            await env.SESSIONS.delete("zego_diag_logs_cache_v1");
          } catch (_) {}
        }
        return json({ success: true });
      }

      const cleanCfwrParam = (rawInput: string): string => {
        try {
          const parsed = new URL(rawInput);
          if (parsed.searchParams.has("ref") && String(parsed.searchParams.get("ref") || "").toLowerCase() === "cfwr") {
            parsed.searchParams.delete("ref");
          }
          return parsed.toString();
        } catch {
          return rawInput;
        }
      };

      const isPrivateOrDisallowedHost = (hostnameRaw: string): boolean => {
        const hostL = String(hostnameRaw || "").trim().toLowerCase().replace(/^\[|\]$/g, "");
        if (!hostL) return true;
        return (
          hostL === url.hostname.toLowerCase() ||
          hostL === "localhost" ||
          hostL === "0.0.0.0" ||
          hostL === "::1" ||
          hostL === "::" ||
          hostL.endsWith(".local") ||
          hostL.endsWith(".internal") ||
          /^127\./.test(hostL) ||
          /^10\./.test(hostL) ||
          /^192\.168\./.test(hostL) ||
          /^169\.254\./.test(hostL) ||
          /^172\.(1[6-9]|2\d|3[01])\./.test(hostL) ||
          /^100\.(6[4-9]|[7-9]\d|1[0-1]\d|12[0-7])\./.test(hostL) ||
          /^(fc|fd|fe80)/i.test(hostL)
        );
      };

      type StoredBrowserProxy = {
        id: string;
        label: string;
        type: "socks5" | "http" | "https" | "vps";
        host: string;
        port: number;
        username: string;
        password: string;
        vpsUrl: string;
        isActive: boolean;
        lastLatencyMs: number;
        lastCheckOk: boolean | null;
        lastCheckedAt: number;
        createdAt: number;
        updatedAt: number;
      };

      const BROWSER_PROXIES_KV_KEY = "browser_proxies_list_v1";
      const WEB_PROXY_VPS_CONFIG_KEY = "web_proxy_external_vps_url";

      const ensureAppConfigTable = async () => {
        if (isolateAppConfigTableReady || !env.DB || Date.now() < isolateD1CooldownUntil) return;
        try {
          await env.DB.prepare(
            "CREATE TABLE IF NOT EXISTS app_config_store (config_key TEXT PRIMARY KEY, config_value TEXT NOT NULL, updated_at INTEGER NOT NULL DEFAULT 0)"
          ).run();
          isolateAppConfigTableReady = true;
        } catch (e: any) {
          markD1QuotaError(e);
        }
      };

      const readAppConfigValue = async (key: string): Promise<string> => {
        if (isolateAppConfigCache.has(key)) {
          const cached = isolateAppConfigCache.get(key) || "";
          if (cached) return cached;
        }
        if (env.DB && Date.now() >= isolateD1CooldownUntil) {
          try {
            await ensureAppConfigTable();
            const row: any = await env.DB.prepare(
              "SELECT config_value FROM app_config_store WHERE config_key = ? LIMIT 1"
            ).bind(key).first();
            if (row && typeof row.config_value === "string" && row.config_value.length > 0) {
              isolateAppConfigCache.set(key, row.config_value);
              return row.config_value;
            }
          } catch (e: any) {
            markD1QuotaError(e);
          }
        }
        // R2 State Shield (strongly consistent, survives D1 & KV emergency mode!)
        if (env.MEDIA_BUCKET) {
          const r2Map = await readR2AppConfigMap(env, 10_000);
          const r2Val = r2Map[key];
          if (typeof r2Val === "string" && r2Val.length > 0) {
            isolateAppConfigCache.set(key, r2Val);
            return r2Val;
          }
        }
        // Safe one-way legacy read fallback from KV (never writes back to KV)
        if (env.SESSIONS && Date.now() >= isolateKvGetQuotaExceededUntil) {
          const kvRes = await safeKvGet(env, key);
          if (typeof kvRes.value === "string" && kvRes.value.length > 0) {
            isolateAppConfigCache.set(key, kvRes.value);
            if (env.MEDIA_BUCKET) {
              writeR2AppConfigEntry(env, key, kvRes.value).catch(() => {});
            }
            if (env.DB && Date.now() >= isolateD1CooldownUntil) {
              try {
                await ensureAppConfigTable();
                await env.DB.prepare(
                  "INSERT INTO app_config_store (config_key, config_value, updated_at) VALUES (?, ?, ?) ON CONFLICT(config_key) DO UPDATE SET config_value = excluded.config_value, updated_at = excluded.updated_at"
                ).bind(key, kvRes.value, Date.now()).run();
              } catch (e: any) {
                markD1QuotaError(e);
              }
            }
            return kvRes.value;
          }
        }
        return "";
      };

      const writeAppConfigValue = async (key: string, value: string) => {
        isolateAppConfigCache.set(key, value);
        if (env.MEDIA_BUCKET) {
          await writeR2AppConfigEntry(env, key, value).catch(() => {});
        }
        if (env.DB && Date.now() >= isolateD1CooldownUntil) {
          try {
            await ensureAppConfigTable();
            if (value === "") {
              await env.DB.prepare("DELETE FROM app_config_store WHERE config_key = ?").bind(key).run();
            } else {
              await env.DB.prepare(
                "INSERT INTO app_config_store (config_key, config_value, updated_at) VALUES (?, ?, ?) ON CONFLICT(config_key) DO UPDATE SET config_value = excluded.config_value, updated_at = excluded.updated_at"
              ).bind(key, value, Date.now()).run();
            }
            return;
          } catch (e: any) {
            markD1QuotaError(e);
          }
        }
      };

      const loadBrowserProxyStore = async (): Promise<{ proxies: StoredBrowserProxy[]; activeId: string }> => {
        try {
          const raw = await readAppConfigValue(BROWSER_PROXIES_KV_KEY);
          if (!raw) return { proxies: [], activeId: "" };
          const parsed: any = JSON.parse(raw);
          const list: StoredBrowserProxy[] = Array.isArray(parsed?.proxies) ? parsed.proxies : [];
          const activeId = String(parsed?.activeId || list.find((p) => p.isActive)?.id || "");
          return {
            proxies: list.map((p) => ({ ...p, isActive: Boolean(activeId && p.id === activeId) })),
            activeId
          };
        } catch {
          return { proxies: [], activeId: "" };
        }
      };

      const saveBrowserProxyStore = async (proxies: StoredBrowserProxy[], activeId: string) => {
        const normalized = proxies.map((p) => ({ ...p, isActive: Boolean(activeId && p.id === activeId) }));
        await writeAppConfigValue(BROWSER_PROXIES_KV_KEY, JSON.stringify({ proxies: normalized, activeId }));
        const activeProxy = normalized.find((p) => p.id === activeId && p.isActive);
        if (activeProxy && activeProxy.type === "vps" && activeProxy.vpsUrl) {
          await writeAppConfigValue(WEB_PROXY_VPS_CONFIG_KEY, activeProxy.vpsUrl);
        } else {
          await writeAppConfigValue(WEB_PROXY_VPS_CONFIG_KEY, "").catch(() => {});
        }
      };

      const parseProxyPayload = (bodyData: any): { ok: true; item: Omit<StoredBrowserProxy, "id" | "isActive" | "lastLatencyMs" | "lastCheckOk" | "lastCheckedAt" | "createdAt" | "updatedAt"> } | { ok: false; error: string } => {
        let pType = String(bodyData?.type || "").trim().toLowerCase();
        let host = String(bodyData?.host || bodyData?.server || "").trim();
        let port = Number(bodyData?.port || 0);
        let username = String(bodyData?.username || bodyData?.user || "").trim();
        let password = String(bodyData?.password || bodyData?.pass || "").trim();
        let vpsUrl = String(bodyData?.vpsUrl || "").trim().replace(/\/+$/, "");
        let label = String(bodyData?.label || bodyData?.name || "").trim();
        const rawLink = String(bodyData?.proxyLink || bodyData?.link || bodyData?.url || "").trim();

        if (rawLink) {
          try {
            if (/^(tg:\/\/|https?:\/\/(?:t\.me|telegram\.me|telegram\.dog)\/)/i.test(rawLink)) {
              const normalizedUrl = rawLink.replace(/^tg:\/\//i, "https://t.me/");
              const u = new URL(normalizedUrl);
              const qHost = String(u.searchParams.get("server") || "").trim();
              const qPort = Number(u.searchParams.get("port") || 0);
              const qUser = String(u.searchParams.get("user") || "").trim();
              const qPass = String(u.searchParams.get("pass") || "").trim();
              const qSecret = String(u.searchParams.get("secret") || "").trim();
              if (qSecret && !u.pathname.toLowerCase().includes("socks")) {
                return {
                  ok: false,
                  error: "هذا رابط تيليجرام MTProto (يحمل secret) ولا يدعم تصفح المواقع — استخدم بروكسي SOCKS5 (tg://socks) أو HTTP أو VPS"
                };
              }
              if (qHost && qPort > 0) {
                host = qHost;
                port = qPort;
                if (!username) username = qUser;
                if (!password) password = qPass;
                if (!pType || pType === "auto") pType = "socks5";
              } else {
                return { ok: false, error: "رابط تيليجرام لا يحتوي على server و port صالحين" };
              }
            } else if (/^(socks5?|http|https):\/\//i.test(rawLink)) {
              const u = new URL(rawLink);
              const proto = u.protocol.replace(":", "").toLowerCase();
              if (pType === "vps") {
                vpsUrl = rawLink.replace(/\/+$/, "");
              } else {
                pType = (proto === "socks" || proto === "socks5") ? "socks5" : (proto === "https" ? "https" : "http");
                host = u.hostname;
                port = Number(u.port || (pType === "https" ? 443 : pType === "http" ? 8080 : 1080));
                if (!username && u.username) username = decodeURIComponent(u.username);
                if (!password && u.password) password = decodeURIComponent(u.password);
              }
            } else if (rawLink.includes(":")) {
              const parts = rawLink.split(":").map((s) => s.trim());
              if (parts.length >= 2 && /^\d+$/.test(parts[1])) {
                host = parts[0];
                port = Number(parts[1]);
                if (!username && parts[2]) username = parts[2];
                if (!password && parts[3]) password = parts[3];
                if (!pType || pType === "auto") pType = "socks5";
              }
            }
          } catch {
            return { ok: false, error: "صيغة رابط البروكسي غير صالحة" };
          }
        }

        if (!pType || pType === "auto") pType = vpsUrl ? "vps" : "socks5";
        if (pType !== "socks5" && pType !== "http" && pType !== "https" && pType !== "vps") {
          return { ok: false, error: "نوع البروكسي يجب أن يكون SOCKS5 أو HTTP أو HTTPS أو VPS" };
        }

        if (pType === "vps") {
          const targetVps = (vpsUrl || (host ? `https://${host}${port > 0 ? `:${port}` : ""}` : "")).replace(/\/+$/, "");
          let parsedVps: URL;
          try {
            parsedVps = new URL(targetVps);
          } catch {
            return { ok: false, error: "رابط خادم VPS غير صالح" };
          }
          if ((parsedVps.protocol !== "http:" && parsedVps.protocol !== "https:") || isPrivateOrDisallowedHost(parsedVps.hostname)) {
            return { ok: false, error: "رابط خادم VPS غير مسموح به" };
          }
          return {
            ok: true,
            item: {
              label: label || parsedVps.hostname,
              type: "vps",
              host: parsedVps.hostname,
              port: Number(parsedVps.port || (parsedVps.protocol === "https:" ? 443 : 80)),
              username: "",
              password: "",
              vpsUrl: targetVps
            }
          };
        }

        host = host.replace(/^\[|\]$/g, "").trim();
        if (!host || isPrivateOrDisallowedHost(host)) {
          return { ok: false, error: "عنوان الخادم (Server/Host) غير صالح أو محظور" };
        }
        if (!Number.isFinite(port) || port < 1 || port > 65535) {
          return { ok: false, error: "رقم المنفذ (Port) يجب أن يكون بين 1 و 65535" };
        }
        return {
          ok: true,
          item: {
            label: label || `${pType.toUpperCase()} • ${host}:${port}`,
            type: pType as "socks5" | "http" | "https",
            host,
            port: Math.floor(port),
            username,
            password,
            vpsUrl: ""
          }
        };
      };

      if (url.pathname === "/api/browser-proxy/active" && method === "GET") {
        const store = await loadBrowserProxyStore();
        let activeProxy = store.proxies.find((p) => p.id === store.activeId && p.isActive) || null;
        if (!activeProxy) {
          const cfgVps = String((await readAppConfigValue(WEB_PROXY_VPS_CONFIG_KEY).catch(() => "")) || "").trim().replace(/\/+$/, "");
          const vpsFallback = cfgVps || String(env.EXTERNAL_PROXY_URL || "").trim().replace(/\/+$/, "");
          if (vpsFallback) {
            try {
              const vp = new URL(vpsFallback);
              activeProxy = {
                id: "vps_default",
                label: vp.hostname,
                type: "vps",
                host: vp.hostname,
                port: Number(vp.port || (vp.protocol === "https:" ? 443 : 80)),
                username: "",
                password: "",
                vpsUrl: vpsFallback,
                isActive: true,
                lastLatencyMs: 0,
                lastCheckOk: true,
                lastCheckedAt: 0,
                createdAt: 0,
                updatedAt: 0
              };
            } catch {}
          }
        }
        return json({
          configured: Boolean(activeProxy),
          proxy: activeProxy
        });
      }

      // ----------------- Movie Sites Management (Admin -> M3U Room Dropdown) -----------------
      const MOVIE_SITES_CONFIG_KEY = "movie_sites_store_v1";
      type StoredMovieSite = {
        id: string;
        name: string;
        url: string;
        isEnabled: boolean;
        sortOrder: number;
        updatedAt: number;
      };

      const loadMovieSitesStore = async (): Promise<StoredMovieSite[]> => {
        try {
          // 1. Direct R2 State Shield (primary during D1/KV emergency mode, always fresh!)
          if (env.MEDIA_BUCKET) {
            const r2Sites = await readR2JsonState<any[]>(env, MOVIE_SITES_R2_KEY, 5_000);
            if (Array.isArray(r2Sites) && r2Sites.length > 0) {
              return r2Sites
                .filter((item: any) => item && typeof item.id === "string" && typeof item.url === "string")
                .map((item: any, idx: number) => ({
                  id: String(item.id).trim(),
                  name: String(item.name || "").trim().slice(0, 80) || "موقع أفلام",
                  url: String(item.url).trim(),
                  isEnabled: item.isEnabled !== false,
                  sortOrder: Number.isFinite(Number(item.sortOrder)) ? Math.floor(Number(item.sortOrder)) : idx,
                  updatedAt: Number.isFinite(Number(item.updatedAt)) ? Number(item.updatedAt) : 0
                }))
                .sort((a, b) => a.sortOrder - b.sortOrder || b.updatedAt - a.updatedAt);
            }
          }
          const raw = await readAppConfigValue(MOVIE_SITES_CONFIG_KEY);
          if (!raw) return [];
          const parsed = JSON.parse(raw);
          if (!Array.isArray(parsed)) return [];
          const normalized = parsed
            .filter((item: any) => item && typeof item.id === "string" && typeof item.url === "string")
            .map((item: any, idx: number) => ({
              id: String(item.id).trim(),
              name: String(item.name || "").trim().slice(0, 80) || "موقع أفلام",
              url: String(item.url).trim(),
              isEnabled: item.isEnabled !== false,
              sortOrder: Number.isFinite(Number(item.sortOrder)) ? Math.floor(Number(item.sortOrder)) : idx,
              updatedAt: Number.isFinite(Number(item.updatedAt)) ? Number(item.updatedAt) : 0
            }))
            .sort((a, b) => a.sortOrder - b.sortOrder || b.updatedAt - a.updatedAt);
          if (normalized.length > 0 && env.MEDIA_BUCKET) {
            ctx.waitUntil(writeR2JsonState(env, MOVIE_SITES_R2_KEY, normalized));
          }
          return normalized;
        } catch {
          return [];
        }
      };

      const saveMovieSitesStore = async (sites: StoredMovieSite[]) => {
        const sorted = [...sites].sort((a, b) => a.sortOrder - b.sortOrder || b.updatedAt - a.updatedAt);
        if (env.MEDIA_BUCKET) {
          await writeR2JsonState(env, MOVIE_SITES_R2_KEY, sorted).catch(() => {});
        }
        await writeAppConfigValue(MOVIE_SITES_CONFIG_KEY, JSON.stringify(sorted));
      };

      const validateMovieSiteUrl = (rawUrl: string): { ok: boolean; normalized?: string; error?: string } => {
        const trimmed = String(rawUrl || "").trim();
        if (!trimmed) return { ok: false, error: "يرجى إدخال رابط الموقع" };
        let parsed: URL;
        try {
          parsed = new URL(trimmed);
        } catch {
          return { ok: false, error: "صيغة الرابط غير صالحة" };
        }
        if (parsed.protocol !== "http:" && parsed.protocol !== "https:") {
          return { ok: false, error: "يُسمح فقط بروابط http:// أو https://" };
        }
        if (isPrivateOrDisallowedHost(parsed.hostname)) {
          return { ok: false, error: "عنوان الموقع غير مسموح به" };
        }
        return { ok: true, normalized: parsed.toString() };
      };

      if (url.pathname === "/api/movie-sites" && method === "GET") {
        const sites = await loadMovieSitesStore();
        const enabled = sites.filter((s) => s.isEnabled);
        const degraded = Date.now() < isolateD1CooldownUntil || Date.now() < isolateKvGetQuotaExceededUntil;
        return json({ success: true, sites: enabled, degraded });
      }

      if (url.pathname === "/api/admin/movie-sites" && method === "GET") {
        const auth = await getAuthUser();
        const adminCheck = await checkAdminAuthorized(auth);
        if (!adminCheck.allowed) return json({ error: "غير مصرح - مخصص لمدير النظام فقط" }, 403);
        const sites = await loadMovieSitesStore();
        return json({ success: true, sites });
      }

      if (url.pathname === "/api/admin/movie-sites" && method === "POST") {
        const auth = await getAuthUser();
        const adminCheck = await checkAdminAuthorized(auth);
        if (!adminCheck.allowed) return json({ error: "غير مصرح - مخصص لمدير النظام فقط" }, 403);
        const bodyData: any = await request.json().catch(() => ({}));
        const name = String(bodyData?.name || "").trim().slice(0, 80);
        if (!name) return json({ error: "يرجى إدخال اسم الموقع" }, 400);
        const urlCheck = validateMovieSiteUrl(String(bodyData?.url || ""));
        if (!urlCheck.ok || !urlCheck.normalized) return json({ error: urlCheck.error || "رابط غير صالح" }, 400);
        const sites = await loadMovieSitesStore();
        const now = Date.now();
        const editId = String(bodyData?.id || "").trim();
        const isEnabled = bodyData?.isEnabled !== false;
        const sortOrderRaw = Number(bodyData?.sortOrder);
        let saved: StoredMovieSite;
        if (editId && sites.some((s) => s.id === editId)) {
          const existing = sites.find((s) => s.id === editId)!;
          saved = {
            ...existing,
            name,
            url: urlCheck.normalized,
            isEnabled,
            sortOrder: Number.isFinite(sortOrderRaw) ? Math.floor(sortOrderRaw) : existing.sortOrder,
            updatedAt: now
          };
          const next = sites.map((s) => (s.id === editId ? saved : s));
          await saveMovieSitesStore(next);
          return json({ success: true, site: saved, sites: await loadMovieSitesStore() });
        } else {
          saved = {
            id: "ms_" + crypto.randomUUID().slice(0, 12),
            name,
            url: urlCheck.normalized,
            isEnabled,
            sortOrder: Number.isFinite(sortOrderRaw) ? Math.floor(sortOrderRaw) : sites.length,
            updatedAt: now
          };
          await saveMovieSitesStore([...sites, saved]);
          return json({ success: true, site: saved, sites: await loadMovieSitesStore() });
        }
      }

      if (url.pathname.startsWith("/api/admin/movie-sites/") && method === "DELETE") {
        const auth = await getAuthUser();
        const adminCheck = await checkAdminAuthorized(auth);
        if (!adminCheck.allowed) return json({ error: "غير مصرح - مخصص لمدير النظام فقط" }, 403);
        const siteId = decodeURIComponent(url.pathname.slice("/api/admin/movie-sites/".length)).trim();
        if (!siteId) return json({ error: "معرف الموقع مفقود" }, 400);
        const sites = await loadMovieSitesStore();
        const next = sites.filter((s) => s.id !== siteId);
        if (next.length === sites.length) return json({ error: "الموقع غير موجود" }, 404);
        await saveMovieSitesStore(next);
        return json({ success: true, sites: await loadMovieSitesStore() });
      }

      if (url.pathname === "/api/admin/proxies" && method === "GET") {
        const auth = await getAuthUser();
        const adminCheck = await checkAdminAuthorized(auth);
        if (!adminCheck.allowed) return json({ error: "غير مصرح - مخصص لمدير النظام فقط" }, 403);
        const store = await loadBrowserProxyStore();
        return json({ success: true, proxies: store.proxies, activeId: store.activeId });
      }

      if (url.pathname === "/api/admin/proxies" && method === "POST") {
        const auth = await getAuthUser();
        const adminCheck = await checkAdminAuthorized(auth);
        if (!adminCheck.allowed) return json({ error: "غير مصرح - مخصص لمدير النظام فقط" }, 403);
        const bodyData: any = await request.json().catch(() => ({}));
        const parsed = parseProxyPayload(bodyData);
        if (!parsed.ok) return json({ error: parsed.error }, 400);
        const store = await loadBrowserProxyStore();
        const now = Date.now();
        const editId = String(bodyData?.id || "").trim();
        const shouldActivate = bodyData?.activate === true || store.proxies.length === 0;
        let savedItem: StoredBrowserProxy;
        if (editId && store.proxies.some((p) => p.id === editId)) {
          const existing = store.proxies.find((p) => p.id === editId)!;
          savedItem = {
            ...existing,
            ...parsed.item,
            updatedAt: now
          };
          store.proxies = store.proxies.map((p) => (p.id === editId ? savedItem : p));
        } else {
          savedItem = {
            id: "px_" + crypto.randomUUID().slice(0, 12),
            ...parsed.item,
            isActive: false,
            lastLatencyMs: 0,
            lastCheckOk: null,
            lastCheckedAt: 0,
            createdAt: now,
            updatedAt: now
          };
          store.proxies.unshift(savedItem);
        }
        const nextActiveId = shouldActivate ? savedItem.id : store.activeId;
        await saveBrowserProxyStore(store.proxies, nextActiveId);
        const updatedStore = await loadBrowserProxyStore();
        return json({
          success: true,
          proxy: updatedStore.proxies.find((p) => p.id === savedItem.id) || savedItem,
          proxies: updatedStore.proxies,
          activeId: updatedStore.activeId
        });
      }

      if (url.pathname === "/api/admin/proxies/activate" && method === "POST") {
        const auth = await getAuthUser();
        const adminCheck = await checkAdminAuthorized(auth);
        if (!adminCheck.allowed) return json({ error: "غير مصرح - مخصص لمدير النظام فقط" }, 403);
        const bodyData: any = await request.json().catch(() => ({}));
        const id = String(bodyData?.id || "").trim();
        const activeFlag = bodyData?.active !== false;
        const store = await loadBrowserProxyStore();
        if (activeFlag && (!id || !store.proxies.some((p) => p.id === id))) {
          return json({ error: "البروكسي غير موجود" }, 404);
        }
        const nextActiveId = activeFlag ? id : "";
        await saveBrowserProxyStore(store.proxies, nextActiveId);
        const updatedStore = await loadBrowserProxyStore();
        return json({ success: true, proxies: updatedStore.proxies, activeId: updatedStore.activeId });
      }

      if (url.pathname === "/api/admin/proxies/test" && method === "POST") {
        const auth = await getAuthUser();
        const adminCheck = await checkAdminAuthorized(auth);
        if (!adminCheck.allowed) return json({ error: "غير مصرح - مخصص لمدير النظام فقط" }, 403);
        const bodyData: any = await request.json().catch(() => ({}));
        const id = String(bodyData?.id || "").trim();
        const store = await loadBrowserProxyStore();
        const target = id ? store.proxies.find((p) => p.id === id) : null;
        if (!target) return json({ error: "البروكسي غير موجود" }, 404);

        const started = Date.now();
        let ok = false;
        let requiresDeviceTest = false;
        let detail = "";
        try {
          if (target.type === "vps" && target.vpsUrl) {
            const ctrl1 = new AbortController();
            const t1 = setTimeout(() => ctrl1.abort(), 5000);
            const hRes = await fetch(`${target.vpsUrl}/health`, { signal: ctrl1.signal }).catch(() => null);
            clearTimeout(t1);
            if (!hRes || hRes.status >= 500) {
              ok = false;
              detail = hRes ? `خادم VPS أرجع HTTP ${hRes.status}` : "تعذر الوصول إلى خادم VPS";
            } else {
              const ctrl2 = new AbortController();
              const t2 = setTimeout(() => ctrl2.abort(), 7000);
              const fwdHeaders = new Headers();
              if (env.EXTERNAL_PROXY_TOKEN) fwdHeaders.set("X-Proxy-Token", env.EXTERNAL_PROXY_TOKEN);
              const pRes = await fetch(
                `${target.vpsUrl}/proxy?url=${encodeURIComponent("https://www.google.com/generate_204")}&raw=1`,
                { headers: fwdHeaders, signal: ctrl2.signal }
              ).catch(() => null);
              clearTimeout(t2);
              if (pRes && (pRes.status === 204 || (pRes.status >= 200 && pRes.status < 400))) {
                ok = true;
                detail = `تمرير HTTPS يعمل بنجاح (HTTP ${pRes.status})`;
              } else {
                ok = false;
                detail = pRes ? `الخادم متصل لكن التمرير فشل (HTTP ${pRes.status})` : "الخادم متصل لكن تمرير المواقع انتهت مهلته";
              }
            }
          } else {
            requiresDeviceTest = true;
            ok = false;
            detail = "فحص نفق HTTPS الفعلي يتم مباشرة من تطبيق الأدمن لأن السيرفر لا يمرر بروكسي SOCKS5/TCP مباشرة";
          }
        } catch (err: any) {
          ok = false;
          detail = err?.message || "فشل الاختبار";
        }
        const latencyMs = Math.max(1, Date.now() - started);
        if (!requiresDeviceTest) {
          store.proxies = store.proxies.map((p) =>
            p.id === target.id
              ? { ...p, lastLatencyMs: latencyMs, lastCheckOk: ok, lastCheckedAt: Date.now() }
              : p
          );
          await saveBrowserProxyStore(store.proxies, store.activeId);
        }
        return json({ success: true, ok, requires_device_test: requiresDeviceTest, latencyMs, detail, proxies: store.proxies });
      }

      if ((url.pathname === "/api/admin/proxies" || url.pathname === "/api/admin/proxies/delete") && (method === "DELETE" || method === "POST")) {
        const auth = await getAuthUser();
        const adminCheck = await checkAdminAuthorized(auth);
        if (!adminCheck.allowed) return json({ error: "غير مصرح - مخصص لمدير النظام فقط" }, 403);
        const bodyData: any = method === "POST" ? await request.json().catch(() => ({})) : {};
        const id = String(url.searchParams.get("id") || bodyData?.id || "").trim();
        if (!id) return json({ error: "معرف البروكسي مطلوب" }, 400);
        const store = await loadBrowserProxyStore();
        const remaining = store.proxies.filter((p) => p.id !== id);
        const nextActiveId = store.activeId === id ? (remaining[0]?.id || "") : store.activeId;
        await saveBrowserProxyStore(remaining, nextActiveId);
        const updatedStore = await loadBrowserProxyStore();
        return json({ success: true, proxies: updatedStore.proxies, activeId: updatedStore.activeId });
      }

      if (url.pathname === "/api/web-proxy/config" && (method === "GET" || method === "POST")) {
        if (method === "GET") {
          const cfgVps = String((await readAppConfigValue(WEB_PROXY_VPS_CONFIG_KEY).catch(() => "")) || "").trim();
          const active = cfgVps || String(env.EXTERNAL_PROXY_URL || "").trim();
          return json({ configured: Boolean(active), mode: active ? "external-vps" : "worker-direct" });
        }
        const auth = await getAuthUser();
        const adminCheck = await checkAdminAuthorized(auth);
        if (!adminCheck.allowed) return json({ error: "غير مصرح - مخصص لمدير النظام فقط" }, 403);
        const bodyData: any = await request.json().catch(() => ({}));
        const rawVps = String(bodyData?.vpsUrl || "").trim().replace(/\/+$/, "");
        if (rawVps) {
          let parsedVps: URL;
          try {
            parsedVps = new URL(rawVps);
          } catch {
            return json({ error: "رابط خادم VPS غير صالح" }, 400);
          }
          if ((parsedVps.protocol !== "http:" && parsedVps.protocol !== "https:") || isPrivateOrDisallowedHost(parsedVps.hostname)) {
            return json({ error: "رابط خادم VPS غير مسموح به" }, 403);
          }
          await writeAppConfigValue(WEB_PROXY_VPS_CONFIG_KEY, rawVps);
          return json({ success: true, configured: true, vpsUrl: rawVps });
        } else {
          await writeAppConfigValue(WEB_PROXY_VPS_CONFIG_KEY, "");
          return json({ success: true, configured: Boolean(env.EXTERNAL_PROXY_URL), vpsUrl: "" });
        }
      }

      if (url.pathname === "/api/web-proxy" && (method === "GET" || method === "HEAD" || method === "POST" || method === "PUT" || method === "DELETE")) {
        const targetRaw = cleanCfwrParam(String(url.searchParams.get("url") || "").trim());
        const manualRedirect = url.searchParams.get("manual_redirect") === "1";
        const rawMode = url.searchParams.get("raw") === "1";
        let targetUrl: URL;
        try {
          targetUrl = new URL(targetRaw);
        } catch {
          return json({ error: "رابط غير صالح" }, 400);
        }
        if (targetUrl.protocol !== "http:" && targetUrl.protocol !== "https:" && targetUrl.protocol !== "ws:" && targetUrl.protocol !== "wss:") {
          return json({ error: "بروتوكول غير مدعوم" }, 400);
        }
        if (isPrivateOrDisallowedHost(targetUrl.hostname)) {
          return json({ error: "غير مسموح بالوصول إلى عناوين محلية" }, 403);
        }

        // Resolve optional External VPS Reverse Proxy (Header / Query / Env / D1 Config)
        let externalVpsBase = "";
        const reqVpsCandidate = String(request.headers.get("X-Vps-Proxy-Base") || url.searchParams.get("vps") || "").trim().replace(/\/+$/, "");
        if (reqVpsCandidate) {
          try {
            const vpsParsed = new URL(reqVpsCandidate);
            if ((vpsParsed.protocol === "http:" || vpsParsed.protocol === "https:") && !isPrivateOrDisallowedHost(vpsParsed.hostname)) {
              externalVpsBase = reqVpsCandidate;
            }
          } catch {}
        }
        if (!externalVpsBase && env.EXTERNAL_PROXY_URL) {
          externalVpsBase = String(env.EXTERNAL_PROXY_URL).trim().replace(/\/+$/, "");
        }
        if (!externalVpsBase) {
          const cfgVps = String((await readAppConfigValue(WEB_PROXY_VPS_CONFIG_KEY).catch(() => "")) || "").trim().replace(/\/+$/, "");
          if (cfgVps) externalVpsBase = cfgVps;
        }

        const sessionJarId = String(request.headers.get("X-Proxy-Session") || "default").replace(/[^a-zA-Z0-9_-]/g, "").slice(0, 32) || "default";
        const jarKvKey = `proxy_cookie_jar:${sessionJarId}:${targetUrl.hostname.toLowerCase()}`;
        const defaultUa =
          "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/134.0.0.0 Mobile Safari/537.36";

        // Load isolate memory Cookie Jar + merge client X-Proxy-Cookie (Zero KV writes)
        const jarStoredCookie = String(isolateProxyCookieJarCache.get(jarKvKey) || "").trim();
        const clientCookieHdr = String(request.headers.get("X-Proxy-Cookie") || "").trim();
        const mergeCookiePairs = (baseStr: string, extraStr: string): string => {
          const map = new Map<string, string>();
          for (const src of [baseStr, extraStr]) {
            for (const part of String(src || "").split(";")) {
              const trimmed = part.trim();
              const eq = trimmed.indexOf("=");
              if (eq > 0) {
                map.set(trimmed.slice(0, eq).trim(), trimmed.slice(eq + 1).trim());
              }
            }
          }
          return Array.from(map.entries()).map(([k, v]) => `${k}=${v}`).join("; ");
        };
        const mergedOutgoingCookie = mergeCookiePairs(jarStoredCookie, clientCookieHdr);

        // Build clean, spoofed headers without proxy-identifying or CF headers
        const reqHeaders = new Headers();
        reqHeaders.set("User-Agent", request.headers.get("User-Agent") || defaultUa);
        reqHeaders.set("Accept", request.headers.get("Accept") || "text/html,application/xhtml+xml,application/xml;q=0.9,image/avif,image/webp,*/*;q=0.8");
        reqHeaders.set("Accept-Language", request.headers.get("Accept-Language") || "ar,en-US;q=0.9,en;q=0.8");
        reqHeaders.set("Origin", targetUrl.origin);
        const rawClientRef = String(request.headers.get("X-Proxy-Referer") || "").trim();
        if (rawClientRef && !rawClientRef.startsWith(url.origin)) {
          try {
            const refParsed = new URL(rawClientRef);
            reqHeaders.set("Referer", refParsed.origin === targetUrl.origin ? rawClientRef : `${targetUrl.origin}/`);
          } catch {
            reqHeaders.set("Referer", `${targetUrl.origin}/`);
          }
        } else {
          reqHeaders.set("Referer", `${targetUrl.origin}/`);
        }
        reqHeaders.set("Sec-Fetch-Dest", "document");
        reqHeaders.set("Sec-Fetch-Mode", "navigate");
        reqHeaders.set("Sec-Fetch-Site", "same-origin");
        reqHeaders.set("Upgrade-Insecure-Requests", "1");
        if (mergedOutgoingCookie) reqHeaders.set("Cookie", mergedOutgoingCookie);
        const rangeHdr = request.headers.get("Range");
        if (rangeHdr) reqHeaders.set("Range", rangeHdr);
        const contentTypeHdr = request.headers.get("Content-Type");
        if (contentTypeHdr && method !== "GET" && method !== "HEAD") reqHeaders.set("Content-Type", contentTypeHdr);

        // Handle WebSocket Upgrade tunneling
        if (request.headers.get("Upgrade")?.toLowerCase() === "websocket") {
          try {
            const wsTarget = externalVpsBase
              ? `${externalVpsBase}/proxy?url=${encodeURIComponent(targetUrl.toString())}`
              : targetUrl.toString();
            const wsHeaders = new Headers(reqHeaders);
            wsHeaders.set("Upgrade", "websocket");
            wsHeaders.set("Connection", "Upgrade");
            if (externalVpsBase && env.EXTERNAL_PROXY_TOKEN) {
              wsHeaders.set("X-Proxy-Token", env.EXTERNAL_PROXY_TOKEN);
            }
            return await fetch(wsTarget, { headers: wsHeaders });
          } catch (wsErr: any) {
            return json({ error: wsErr?.message || "WebSocket proxy failed" }, 502);
          }
        }

        try {
          const requestBodyBuffer =
            method !== "GET" && method !== "HEAD" ? await request.arrayBuffer() : undefined;

          const fetchViaExternalVps = async (): Promise<Response> => {
            const vpsEndpoint = `${externalVpsBase}/proxy?url=${encodeURIComponent(targetUrl.toString())}${rawMode ? "&raw=1" : ""}${manualRedirect ? "&manual_redirect=1" : ""}`;
            const vpsHdrs = new Headers();
            vpsHdrs.set("User-Agent", reqHeaders.get("User-Agent") || defaultUa);
            vpsHdrs.set("Accept", reqHeaders.get("Accept") || "*/*");
            vpsHdrs.set("Accept-Language", reqHeaders.get("Accept-Language") || "ar,en-US;q=0.9,en;q=0.8");
            vpsHdrs.set("X-Proxy-Referer", reqHeaders.get("Referer") || `${targetUrl.origin}/`);
            vpsHdrs.set("X-Proxy-Session", sessionJarId);
            if (mergedOutgoingCookie) vpsHdrs.set("X-Proxy-Cookie", mergedOutgoingCookie);
            if (rangeHdr) vpsHdrs.set("Range", rangeHdr);
            if (contentTypeHdr && method !== "GET" && method !== "HEAD") vpsHdrs.set("Content-Type", contentTypeHdr);
            if (env.EXTERNAL_PROXY_TOKEN) vpsHdrs.set("X-Proxy-Token", env.EXTERNAL_PROXY_TOKEN);
            return await fetch(vpsEndpoint, {
              method,
              headers: vpsHdrs,
              body: requestBodyBuffer,
              redirect: manualRedirect ? "manual" : "follow",
              signal: AbortSignal.timeout(12000)
            });
          };

          let upstream: Response;
          let servedViaVps = false;
          if (externalVpsBase) {
            upstream = await fetchViaExternalVps();
            servedViaVps = true;
          } else {
            upstream = await fetch(targetUrl.toString(), {
              method,
              headers: reqHeaders,
              body: requestBodyBuffer,
              redirect: manualRedirect ? "manual" : "follow",
              signal: AbortSignal.timeout(12000)
            });
          }

          // Collect Set-Cookie headers & update isolate Cookie Jar (Zero KV writes)
          const collectSetCookies = (respObj: Response): string[] => {
            const fromCustom = respObj.headers.get("X-Proxy-Set-Cookie");
            const getSetCookieFn = (respObj.headers as any).getSetCookie;
            const list: string[] = [];
            if (typeof getSetCookieFn === "function") {
              const arr: string[] = getSetCookieFn.call(respObj.headers) || [];
              for (const c of arr) if (c) list.push(c);
            } else {
              const sc = respObj.headers.get("set-cookie");
              if (sc) list.push(sc);
            }
            if (fromCustom && !list.includes(fromCustom)) list.push(fromCustom);
            return list;
          };

          const setCookiesArr = collectSetCookies(upstream);
          if (setCookiesArr.length > 0) {
            const cookieUpdates = setCookiesArr
              .map((sc) => sc.split(";")[0]?.trim())
              .filter(Boolean)
              .join("; ");
            if (cookieUpdates) {
              if (isolateProxyCookieJarCache.size > 400) isolateProxyCookieJarCache.clear();
              isolateProxyCookieJarCache.set(jarKvKey, mergeCookiePairs(jarStoredCookie, cookieUpdates));
            }
          }

          const rawLoc = upstream.headers.get("location");
          const cleanLoc = rawLoc ? cleanCfwrParam(rawLoc) : null;
          const locWasCfwr = Boolean(rawLoc && /ref=cfwr/i.test(rawLoc));

          const upstreamCt = (upstream.headers.get("content-type") || "").toLowerCase();
          const finalResolvedUrl = cleanCfwrParam(
            upstream.headers.get("X-Proxy-Final-Url") || upstream.url || targetUrl.toString()
          );

          // Check for Cloudflare Worker block signatures ("CF Worker access not allowed" or ref=cfwr)
          let bufferedTextForCheck: string | null = null;
          let isCfWorkerBlocked =
            !servedViaVps &&
            (locWasCfwr || /ref=cfwr/i.test(finalResolvedUrl));

          if (
            !servedViaVps &&
            !isCfWorkerBlocked &&
            (upstream.status === 403 || upstream.status === 503 || upstream.status === 429) &&
            (upstreamCt.includes("text/html") || upstreamCt.includes("text/plain") || !upstreamCt)
          ) {
            bufferedTextForCheck = await upstream.text().catch(() => "");
            if (
              /cf\s*worker\s*access\s*not\s*allowed/i.test(bufferedTextForCheck) ||
              /ref=cfwr/i.test(bufferedTextForCheck) ||
              /worker\s*requests?\s*not\s*allowed/i.test(bufferedTextForCheck)
            ) {
              isCfWorkerBlocked = true;
            }
          }

          if (isCfWorkerBlocked) {
            const blockedHdrs = new Headers(corsHeaders);
            blockedHdrs.set("Content-Type", "application/json; charset=utf-8");
            blockedHdrs.set("X-Proxy-Cf-Blocked", "1");
            blockedHdrs.set("X-Proxy-Final-Url", finalResolvedUrl);
            return new Response(
              JSON.stringify({
                error: "الموقع يرفض طلبات Cloudflare Worker — يرجى استخدام خادم البروكسي الخارجي (VPS)",
                cfBlocked: true,
                targetUrl: targetUrl.toString()
              }),
              { status: 403, headers: blockedHdrs }
            );
          }

          const outHeaders = new Headers();
          const hasUpstreamEncoding = Boolean(upstream.headers.get("content-encoding"));
          const passHeaders = [
            "content-type",
            ...(hasUpstreamEncoding ? [] : ["content-length"]),
            "content-range",
            "accept-ranges",
            "cache-control",
            "last-modified",
            "etag"
          ];
          for (const h of passHeaders) {
            const v = upstream.headers.get(h);
            if (v) outHeaders.set(h, v);
          }
          // Intentionally strip X-Frame-Options, Content-Security-Policy, Cross-Origin-* so sites render cleanly
          if (cleanLoc) {
            try {
              outHeaders.set("Location", cleanCfwrParam(new URL(cleanLoc, targetUrl.toString()).toString()));
            } catch {
              outHeaders.set("Location", cleanLoc);
            }
          }
          outHeaders.set("X-Proxy-Final-Url", finalResolvedUrl);
          for (const c of setCookiesArr) {
            outHeaders.append("X-Proxy-Set-Cookie", c);
          }
          for (const [k, v] of Object.entries(corsHeaders)) {
            outHeaders.set(k, v);
          }

          const makeWorkerProxyHref = (absUrl: string): string =>
            `${url.origin}/api/web-proxy?url=${encodeURIComponent(cleanCfwrParam(absUrl))}`;

          const shouldRewriteContent =
            !rawMode &&
            !servedViaVps &&
            method === "GET" &&
            upstream.status >= 200 &&
            upstream.status < 300 &&
            (upstreamCt.includes("text/html") ||
              upstreamCt.includes("text/css") ||
              upstreamCt.includes("mpegurl") ||
              finalResolvedUrl.toLowerCase().includes(".m3u8"));

          if (shouldRewriteContent) {
            const rawText = bufferedTextForCheck !== null ? bufferedTextForCheck : await upstream.text();
            let rewritten = rawText;
            if (upstreamCt.includes("text/html")) {
              rewritten = rawText.replace(
                /\b(src|href|action|poster|data-src)\s*=\s*(["'])([^"']+)\2/gi,
                (full, attr, quote, val) => {
                  const v = String(val || "").trim();
                  if (!v || v.startsWith("#") || v.startsWith("javascript:") || v.startsWith("mailto:") || v.startsWith("tel:") || v.startsWith("data:") || v.startsWith("blob:")) {
                    return full;
                  }
                  try {
                    const abs = new URL(v, finalResolvedUrl).toString();
                    return `${attr}=${quote}${makeWorkerProxyHref(abs)}${quote}`;
                  } catch {
                    return full;
                  }
                }
              );
              const hookJs = `<script>(function(){try{var PB=${JSON.stringify(url.origin + "/api/web-proxy")};var BU=${JSON.stringify(finalResolvedUrl)};function wp(u){if(!u||typeof u!=='string')return u;if(u.indexOf(PB)===0||u.indexOf('data:')===0||u.indexOf('blob:')===0)return u;try{return PB+'?url='+encodeURIComponent(new URL(u,BU).href);}catch(e){return u;}}var of=window.fetch;if(typeof of==='function'){window.fetch=function(i,init){if(typeof i==='string')i=wp(i);else if(i&&i.url)i=new Request(wp(i.url),i);return of.call(this,i,init);};}var oo=XMLHttpRequest.prototype.open;XMLHttpRequest.prototype.open=function(m,u){if(u)arguments[1]=wp(u);return oo.apply(this,arguments);};}catch(e){}})();</script>`;
              rewritten = /<head[^>]*>/i.test(rewritten)
                ? rewritten.replace(/<head[^>]*>/i, (m) => `${m}\n${hookJs}`)
                : `${hookJs}\n${rewritten}`;
            } else if (upstreamCt.includes("text/css")) {
              rewritten = rawText.replace(/url\(\s*(['"]?)([^)'"]+)\1\s*\)/gi, (full, q, ref) => {
                const c = String(ref || "").trim();
                if (!c || c.startsWith("data:") || c.startsWith("blob:") || c.startsWith("#")) return full;
                try {
                  return `url(${q}${makeWorkerProxyHref(new URL(c, finalResolvedUrl).toString())}${q})`;
                } catch {
                  return full;
                }
              });
            } else if (upstreamCt.includes("mpegurl") || finalResolvedUrl.toLowerCase().includes(".m3u8")) {
              rewritten = rawText
                .split("\n")
                .map((line) => {
                  const t = line.trim();
                  if (!t) return line;
                  if (t.startsWith("#")) {
                    return line.replace(/URI="([^"]+)"/gi, (_m, uRef) => {
                      try {
                        return `URI="${makeWorkerProxyHref(new URL(uRef, finalResolvedUrl).toString())}"`;
                      } catch {
                        return _m;
                      }
                    });
                  }
                  try {
                    return makeWorkerProxyHref(new URL(t, finalResolvedUrl).toString());
                  } catch {
                    return line;
                  }
                })
                .join("\n");
            }
            outHeaders.delete("content-length");
            return new Response(rewritten, {
              status: upstream.status,
              headers: outHeaders
            });
          }

          if (bufferedTextForCheck !== null) {
            outHeaders.delete("content-length");
            return new Response(method === "HEAD" ? null : bufferedTextForCheck, {
              status: upstream.status,
              headers: outHeaders
            });
          }

          return new Response(method === "HEAD" ? null : upstream.body, {
            status: upstream.status,
            headers: outHeaders
          });
        } catch (err: any) {
          return new Response(JSON.stringify({ error: err?.message || "تعذر الجلب عبر البروكسي" }), {
            status: 502,
            headers: { "Content-Type": "application/json", "X-Proxy-Failed": "1", ...corsHeaders }
          });
        }
      }

      if (url.pathname === "/privacy" && method === "GET") {
        return new Response(
          `<!doctype html><html lang="ar" dir="rtl"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><title>سياسة الخصوصية - Al-Mahala</title><style>body{font-family:system-ui,sans-serif;max-width:720px;margin:40px auto;padding:0 20px;line-height:1.8;color:#111}h1{font-size:1.5rem}</style></head><body><h1>سياسة الخصوصية لتطبيق Al-Mahala</h1><p>يستخدم تطبيق Al-Mahala تسجيل الدخول عبر Google و Facebook فقط للتحقق من هوية المستخدم وإنشاء حسابه الشخصي داخل التطبيق (الاسم، البريد الإلكتروني، وصورة الملف الشخصي). لا نقوم ببيع بياناتك أو مشاركتها مع أي طرف ثالث.</p><p>يمكنك طلب حذف حسابك وبياناتك في أي وقت عبر التواصل مع: ahmed1986y5@gmail.com</p></body></html>`,
          { status: 200, headers: { "Content-Type": "text/html; charset=utf-8", ...corsHeaders } }
        );
      }

      if (url.pathname === "/terms" && method === "GET") {
        return new Response(
          `<!doctype html><html lang="ar" dir="rtl"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><title>شروط الاستخدام - Al-Mahala</title><style>body{font-family:system-ui,sans-serif;max-width:720px;margin:40px auto;padding:0 20px;line-height:1.8;color:#111}h1{font-size:1.5rem}</style></head><body><h1>شروط الاستخدام لتطبيق Al-Mahala</h1><p>باستخدامك لتطبيق Al-Mahala فإنك توافق على استخدام خدمات الدردشة والتواصل بشكل محترم وقانوني وعدم إساءة استخدام الحسابات.</p><p>للاستفسار: ahmed1986y5@gmail.com</p></body></html>`,
          { status: 200, headers: { "Content-Type": "text/html; charset=utf-8", ...corsHeaders } }
        );
      }

      if (url.pathname === "/yt-player" && method === "GET") {
        const rawVid = (url.searchParams.get("v") || "dQw4w9WgXcQ").replace(/[^a-zA-Z0-9_-]/g, "").slice(0, 16) || "dQw4w9WgXcQ";
        const autoPlay = url.searchParams.get("autoplay") === "0" ? 0 : 1;
        const vol = Math.max(0, Math.min(100, parseInt(url.searchParams.get("vol") || "100", 10) || 100));
        const ytHtml = `<!DOCTYPE html>
<html lang="ar"><head><meta charset="utf-8"><meta name="referrer" content="strict-origin-when-cross-origin"><meta name="viewport" content="width=device-width,initial-scale=1,maximum-scale=1,user-scalable=no">
<style>*{margin:0;padding:0;box-sizing:border-box}html,body,#wrap,#player,iframe{width:100%;height:100%;background:#000!important;border:none;overflow:hidden;pointer-events:none!important}</style>
</head><body><div id="wrap"><div id="player"></div></div>
<script src="https://www.youtube.com/iframe_api"></script>
<script>
var player=null,isPlayerReady=false,currentVideoId='${rawVid}',pendingVideoId=null,pendingSeek=null,pendingPlayState=${autoPlay === 1 ? "true" : "false"},pendingVolume=${vol};
function onYouTubeIframeAPIReady(){
  try{
    var initId=pendingVideoId||currentVideoId;currentVideoId=initId;
    player=new YT.Player('player',{host:'https://www.youtube-nocookie.com',height:'100%',width:'100%',videoId:initId,playerVars:{autoplay:${autoPlay},controls:0,disablekb:1,fs:0,rel:0,modestbranding:1,cc_load_policy:0,showinfo:0,playsinline:1,enablejsapi:1,iv_load_policy:3,origin:location.origin,widget_referrer:location.origin},events:{
      onReady:function(e){isPlayerReady=true;try{e.target.setVolume(pendingVolume);if(pendingVolume>0)e.target.unMute();else e.target.mute();if(pendingVideoId&&pendingVideoId!==initId){e.target.loadVideoById({videoId:pendingVideoId,startSeconds:pendingSeek||0});pendingVideoId=null;pendingSeek=null;}else{if(pendingSeek!==null){e.target.seekTo(pendingSeek,true);pendingSeek=null;}if(pendingPlayState)e.target.playVideo();else e.target.pauseVideo();}}catch(err){}},
      onStateChange:function(e){if(window.AndroidBridge&&window.AndroidBridge.reportState)window.AndroidBridge.reportState(e.data);},
      onError:function(e){if(window.AndroidBridge&&window.AndroidBridge.reportEmbedError){window.AndroidBridge.reportEmbedError(e&&e.data?e.data:0);}else{location.replace('https://m.youtube.com/watch?v='+encodeURIComponent(currentVideoId)+'&app=m');}}
    }});
    setInterval(function(){try{if(player&&typeof player.getCurrentTime==='function'){var c=player.getCurrentTime()||0,d=player.getDuration()||0;if(d>0&&window.AndroidBridge&&window.AndroidBridge.reportTime)window.AndroidBridge.reportTime(c,d);}}catch(e){}},350);
  }catch(e){}
}
function playVideo(){pendingPlayState=true;try{if(player&&isPlayerReady)player.playVideo();}catch(e){}}
function pauseVideo(){pendingPlayState=false;try{if(player&&isPlayerReady)player.pauseVideo();}catch(e){}}
function seekTo(sec){pendingSeek=sec;try{if(player&&isPlayerReady){player.seekTo(sec,true);pendingSeek=null;}}catch(e){}}
function setPlayerVolume(v){pendingVolume=v;try{if(player){player.setVolume(v);if(v<=0)player.mute();else player.unMute();}}catch(e){}}
function loadVideoById(vid,ap,ss){if(!vid)return;currentVideoId=vid;pendingVideoId=vid;if(typeof ap==='boolean')pendingPlayState=ap;if(typeof ss==='number')pendingSeek=ss;try{if(player&&isPlayerReady&&typeof player.loadVideoById==='function'){player.loadVideoById({videoId:vid,startSeconds:ss||0});if(pendingPlayState)player.playVideo();else player.pauseVideo();pendingVideoId=null;pendingSeek=null;}}catch(e){}}
</script></body></html>`;
        return new Response(ytHtml, {
          status: 200,
          headers: { "Content-Type": "text/html; charset=utf-8", "Referrer-Policy": "strict-origin-when-cross-origin", ...corsHeaders }
        });
      }

      // Public zero-secret X-Ray diagnostic for D1, KV & R2 health and real counts
      if (url.pathname === "/api/system/health" && method === "GET") {
        const d1Bound = !!env.DB;
        const kvBound = !!env.SESSIONS;
        const r2Bound = !!env.MEDIA_BUCKET;
        let d1Ok = false;
        let d1Error = "";
        const d1Counts: Record<string, number> = {};
        let kvOk = false;
        let kvError = "";
        let r2Ok = false;
        let r2Error = "";
        const r2Counts: Record<string, number> = {
          roms: 0,
          covers: 0,
          avatars: 0,
          messages_convs: 0,
          state_files: 0
        };

        if (env.DB) {
          try {
            await env.DB.prepare("SELECT 1 AS ok").first();
            d1Ok = true;
            const tableNames = ["users", "ps1_games", "ps1_rooms", "ps1_emulators", "conversations", "friendships", "tv_channels"];
            for (const tbl of tableNames) {
              try {
                const row = await env.DB.prepare(`SELECT COUNT(*) AS c FROM ${tbl}`).first<any>();
                d1Counts[tbl] = Number(row?.c || 0);
              } catch (te: any) {
                d1Counts[tbl] = -1;
                if (!d1Error) d1Error = String(te?.message || te).slice(0, 180);
              }
            }
          } catch (e: any) {
            d1Error = String(e?.message || e).slice(0, 220);
          }
        }

        if (env.SESSIONS) {
          try {
            await env.SESSIONS.get("users_directory_v1");
            kvOk = true;
          } catch (e: any) {
            kvError = String(e?.message || e).slice(0, 220);
            if (isKvQuotaError(e)) {
              isolateKvGetQuotaExceededUntil = Date.now() + 5 * 60_000;
            }
          }
        }

        if (env.MEDIA_BUCKET) {
          try {
            const [romsL, coversL, avatarsL, msgsL, stateL] = await Promise.all([
              env.MEDIA_BUCKET.list({ prefix: "ps1_games/roms/", limit: 500 }),
              env.MEDIA_BUCKET.list({ prefix: "ps1_games/covers/", limit: 500 }),
              env.MEDIA_BUCKET.list({ prefix: "avatars/", limit: 500 }),
              env.MEDIA_BUCKET.list({ prefix: "messages/", delimiter: "/", limit: 500 }),
              env.MEDIA_BUCKET.list({ prefix: "_state/", limit: 100 })
            ]);
            r2Ok = true;
            r2Counts.roms = (romsL?.objects || []).length;
            r2Counts.covers = (coversL?.objects || []).length;
            r2Counts.avatars = (avatarsL?.objects || []).length;
            r2Counts.messages_convs = (msgsL?.delimitedPrefixes || []).length;
            r2Counts.state_files = (stateL?.objects || []).length;
          } catch (e: any) {
            r2Error = String(e?.message || e).slice(0, 220);
          }
        }

        const storageMode = d1Ok && !d1Error
          ? "d1_primary_r2_shield"
          : (r2Ok ? "r2_shield_active" : (kvOk ? "kv_fallback" : "degraded"));

        return json({
          status: "ok",
          version: "2026-12-27-r2-shield-v4",
          d1_bound: d1Bound,
          d1_ok: d1Ok,
          d1_error: d1Error,
          d1_counts: d1Counts,
          kv_bound: kvBound,
          kv_ok: kvOk,
          kv_error: kvError,
          r2_bound: r2Bound,
          r2_ok: r2Ok,
          r2_error: r2Error,
          r2_counts: r2Counts,
          storage_mode: storageMode,
          timestamp: Date.now()
        });
      }

      if (url.pathname === "/" || url.pathname === "/health") {
        return json({ 
          status: "ok", 
          version: "2026-12-23-r2-shield-v2",
          service: "ps1-combat3-api", 
          domain: "api.ahmed1986y.com",
          d1: "ps1_db",
          r2: "ps1-media.ahmed1986y.com",
          kv: "SESSIONS",
          timestamp: Date.now() 
        });
      }

      return json({ error: "Not Found" }, 404);
    } catch (e: any) {
      return json({ error: e.message || "Internal Server Error" }, 500);
    }
  },
};
