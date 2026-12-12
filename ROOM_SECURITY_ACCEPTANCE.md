# Room and Security Acceptance Test Plan

Run these checks in a staging environment with two ordinary test accounts and one administrator test account. Do not use production customer accounts or production data for destructive tests.

## YouTube, Movies, TV, and private M3U room presence and playback

1. **Public room, existing member snapshot**
   - Sign in as the administrator and create a public YouTube room.
   - Join from account A, then join from account B.
   - Confirm B immediately sees A in the member list, and A sees B.
   - Confirm both clients show the same room and video.

2. **Private room and invitations**
   - Create a private room and invite account A only.
   - Confirm A receives the invitation and can enter.
   - Confirm account B cannot enter and does not see the private room as an accessible room.
   - Confirm the room member list contains only authorized, currently connected members.

3. **Playback synchronization**
   - Start a video as the host, then join with account B while it is playing.
   - Confirm B receives the same video and a current playback position.
   - Test play, pause, seek, and video change from the host; confirm both clients converge to the same state.
   - Reconnect B after temporarily disabling its network and confirm the current video/state is restored.

4. **Durable Object restart / room lifecycle**
   - In staging, restart or recycle the room Durable Object while the room is active.
   - Confirm clients reconnect and the latest video/playback state is restored.
   - Close the room as its owner/admin; confirm clients receive the room-closed event and the stored video state is cleared.
   - Create a new room and confirm it does not inherit the previous room's video.

5. **Private M3U room**
   - Attempt a direct authenticated WebSocket connection using an uninvited account and the room ID; the Worker must return HTTP 403 before creating a room session.
   - Create a private room, invite account A, and keep account B uninvited.
   - Join as the owner and account A; confirm both appear in the live participant strip.
   - Change the selected M3U/M3U8 stream as the owner; confirm account A receives and plays the same stream without waiting for the polling interval.
   - Reconnect account A and confirm the current stream is restored immediately.
   - Confirm account B is rejected before opening the room socket.

6. **Privacy and membership**
   - Confirm stealth users remain hidden from presence snapshots.
   - Confirm leaving a room removes the member from other clients' presence lists.
   - Confirm a user cannot view or join a private room without a valid invitation/authorization.

## Security regression checks

1. With JWT_SECRET missing or shorter than 32 random characters, authentication-dependent endpoints must fail closed.
2. Requests with forged X-User-Id / X-User-Name headers and no valid bearer token must not authenticate.
3. Unauthenticated WebSocket joins and Zego/Agora token requests must be rejected.
4. A non-admin account must not access admin-only routes or privileged room-management actions.
5. Outbound stream/playlist fetches must reject localhost, private IP literals, metadata endpoints, credential-bearing URLs, and redirects to blocked destinations.
6. Verify CORS allows only the configured application origins.

## Release gate

- CI, TypeScript checks, production build, Wrangler dry run, and both APK release builds must pass.
- Rotate previously committed credentials in the provider consoles and configure new Cloudflare Worker Secrets before production deployment.
- Verify the production Worker bindings, routes, D1/KV/R2 resources, Durable Object binding, and administrator recovery path.
- Do not run room deletion, secret rotation, migrations, or destructive tests against production during acceptance testing.
