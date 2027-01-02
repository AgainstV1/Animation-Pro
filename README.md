# Animation Pro MCP — headless 3D scene server for agents

A small Android app that exposes an MCP (Streamable HTTP) server. Agents (Gemini custom app,
Claude, scripts) build a 3D scene through tools and render it to PNG or H.264 MP4 on the device.
There is no editor — the app has a mini status screen (URL, Bearer token, start/stop) and a
foreground service that keeps the server running in the background.

No Blender, no native libraries, no runtime zip: one ~1 MB APK, pure Kotlin + Android APIs.

## What it does

- **Scene document** — one JSON scene (objects, transforms, materials, lights, camera, keyframes).
  `scene_inspect` returns it, `scene_load` replaces it in one call, `scene_export` writes it to a file.
- **Tools** — `scene_new`, `scene_create_primitive` (cube, sphere, plane, cylinder, cone, torus),
  `object_transform`, `object_delete`, `object_duplicate`, `material_set`, `light_create`,
  `camera_set`, `timeline_configure`, `keyframe_insert`, `keyframe_delete`, `render_still`,
  `render_animation_mp4`.
- **Renderer** — a pure-Kotlin software rasterizer (flat-shaded, z-buffer). Stills go out as PNG;
  animations are encoded to H.264 MP4 with MediaCodec + MediaMuxer.
- **OAuth 2.1** — protected-resource + authorization-server metadata, dynamic client registration,
  authorization code + PKCE S256, refresh tokens, so the Gemini app's "Add a custom app"
  (Connected Apps) flow works. The static Bearer token (shown in the app) also works.

## Connect an agent (no Termux, no tunnel command)

The app keeps an outbound long-poll to a Cloudflare Worker relay
(`animation-pro-relay.againstv1.workers.dev`) and answers the requests it receives there
with the same handler as the local server. On first launch it creates a device id and
shows the public URL on screen:

`https://animation-pro-relay.againstv1.workers.dev/t/<device-id>/mcp`

1. Open the app — it shows the public URL (Copy public URL) and the Bearer token.
2. Gemini → Settings → Connected Apps → Add a custom app → paste the public URL.
3. The consent page asks for the **Bearer token** shown in the app → Allow.

The relay Worker lives in `relay/worker.js` (Durable Object `Tunnel`: `/poll`, `/respond`,
proxy). The local server on `http://127.0.0.1:9876/mcp` still works for on-device agents.

`curl` check:

```bash
curl -i -X POST "https://animation-pro-relay.againstv1.workers.dev/t/<device-id>/mcp" -H "Content-Type: application/json" -d '{}'
# 401 + WWW-Authenticate: Bearer resource_metadata="https://animation-pro-relay.againstv1.workers.dev/.well-known/oauth-protected-resource"
```

## Build

```bash
./gradlew --no-daemon :app:testDebugUnitTest   # JVM unit tests (scene, OAuth, renderer)
./gradlew --no-daemon assembleDebug            # app/build/outputs/apk/debug/AnimationPro.apk
```

CI (`.github/workflows/build.yml`) runs the tests and uploads `animationpro-debug-apk`.

## License

GPL-2.0-or-later (`LICENSE`). No third-party binaries are bundled.
