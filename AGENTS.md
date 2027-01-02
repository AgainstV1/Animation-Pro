# AGENTS.md — Animation Pro MCP (headless)

## 1. What this app is
A headless MCP scene server for agents. No editor UI, no Blender, no native code.
The app = mini status screen (`MainActivity`) + foreground service (`McpService`) + MCP server (`McpEngine`).

## 2. Modules and files (`app/src/main/kotlin/com/animationpro/`)
- `HttpServer.kt` — tiny HTTP/1.1 server on 127.0.0.1 (`Connection: close`).
- `OAuth.kt` — OAuth 2.1 (metadata, DCR, authorize + PKCE, token, refresh). Google redirect URIs allowlisted.
- `Scene.kt` — the JSON scene document: objects, lights, camera, keyframes, interpolation.
- `Renderer.kt` — pure-Kotlin software rasterizer (no Android imports — JVM-testable).
- `Output.kt` — PNG stills (`Bitmap`) and H.264 MP4 (`MediaCodec` + `MediaMuxer`).
- `Tools.kt` — MCP tool definitions and dispatch.
- `McpEngine.kt` — HTTP routing, JSON-RPC (initialize, tools/list, tools/call, ping), Bearer auth.
- `McpService.kt` — foreground service (`dataSync`) with wake lock; `Prefs.kt` — token, port, device id, relay URL.
- `RelayClient.kt` — long-poll client for the Cloudflare Worker relay (`relay/worker.js`, deployed as
  `animation-pro-relay.againstv1.workers.dev`): public URL is `<relay>/t/<deviceId>/mcp`, no Termux needed.
  The worker forwards `x-forwarded-prefix: /t/<deviceId>` so OAuth metadata and the consent form use the public path.
- `render_preview` returns an MCP image block; `render_start`/`render_status` are background jobs (`RenderJobs`).

## 3. Rules
- Keep the addon logic pure Kotlin/stdlib; no new dependencies unless really needed (APK stays tiny).
- Tool names and the scene JSON shape are a contract with agents — change them only on purpose.
- The OAuth flow must keep working for Gemini Connected Apps: `/.well-known/oauth-protected-resource`,
  `/.well-known/oauth-authorization-server`, `POST /register`, `GET/POST /authorize`, `POST /token`,
  and the 401 `WWW-Authenticate: Bearer resource_metadata="…"` challenge.
- MCP protocol version: echo the client's version when supported (2025-11-25, 2025-06-18, 2025-03-26),
  default 2025-11-25.
- Manifest: `FOREGROUND_SERVICE_DATA_SYNC`, `WAKE_LOCK`, `POST_NOTIFICATIONS`; service `stopWithTask=false`.

## 4. Verification
```bash
./gradlew --no-daemon :app:testDebugUnitTest
./gradlew --no-daemon assembleDebug
```
CI runs both and uploads the APK as `animationpro-debug-apk`.
