# Animation Pro

An Adobe-style **11" landscape tablet** 3D modeling, animation, and MP4 rendering studio for Android powered by real **Blender 5.3.1** (`Wanderson-Magalhaes/blender_for_android` release `v5.3.1-android`), with an **in-app MCP (`2026-07-28`) server** and a **BYOK AI Agent** built directly into the app (no Termux required).

## Architecture (Option A)

```text
External MCP Clients (Claude Desktop, Cursor, curl, scripts)
        │  POST /mcp (Bearer Auth, MCP 2026-07-28 Streamable HTTP)
        ▼
┌──────────────────────────────────────────────────────────────────────┐
│ Animation Pro Android App (`com.animationpro`, arm64-v8a, minSdk 31) │
│                                                                      │
│  ┌────────────────────────┐   ┌───────────────────────────────────┐  │
│  │ Jetpack Compose Studio │   │ BYOK AI Agent (:core:ai)          │  │
│  │ 11" Tablet UI (7 tabs) │   │ OpenAI / Anthropic / Gemini / OAI │  │
│  │ Isolated playheadFrame │◄──┤ SecureKeyVault (Keystore AES-GCM) │  │
│  └───────────┬────────────┘   └───────────────┬───────────────────┘  │
│              │ Compose overlay                │ HTTP POST /mcp       │
│              │ + touch pass-through           ▼ (SSOT)               │
│  ┌───────────▼────────────┐   ┌───────────────────────────────────┐  │
│  │ org.blender.blender.   │   │ McpForegroundService              │  │
│  │ BlenderActivity (thin  │   │ (keeps server & MP4 renders alive)│  │
│  │ NativeActivity JNI)    │   │ + UiLoopbackBridge (:ui_port)     │  │
│  └───────────┬────────────┘   └───────────────▲───────────────────┘  │
│              │ ANativeWindow + 3 JNI exports  │ ui_* loopback POST   │
│              ▼                                │                      │
│  ┌────────────────────────────────────────────┴───────────────────┐  │
│  │ Blender 5.3.1 Native Runtime (`libblender.so`, 16 KB aligned)  │  │
│  │  • Cycles, Embree, EEVEE (Vulkan), FFmpeg (H.264 MP4)          │  │
│  │  • Embedded Python 3.13 + NumPy                                │  │
│  │  • Startup Addon: `animation_pro_mcp`                          │  │
│  │    ├─ ThreadingHTTPServer (127.0.0.1:9876 / opt LAN 0.0.0.0)   │  │
│  │    ├─ Queue(max=64) + bpy.app.timers main-thread pump          │  │
│  │    └─ Curated Tools + Dynamic bpy.ops + python_exec + Jobs     │  │
│  └────────────────────────────────────────────────────────────────┘  │
└──────────────────────────────────────────────────────────────────────┘
```

### Module Layout
- `:core:model` — Pure JVM Kotlin models, enums, `McpToolTransport`, and isolated `PlaybackStateHolder`.
- `:core:designsystem` — Adobe Spectrum Dark (`AnTheme`), `AnBrandBadge`, 38 zero-bloat Canvas `StudioIcons`, and shared tablet controls (`HotTextNumberField`, `McpStatusPill`, `CollapsibleSplitter`).
- `:core:datastore` — `SecureKeyVault` (Android Keystore `AES/GCM/NoPadding` + DataStore Preferences) and `McpSettingsRepository`.
- `:core:engine-bridge` — `McpForegroundService`, `UiLoopbackBridge`, `McpClient`, and `BlenderRuntimeInstaller`.
- `:core:ai` — Streaming HTTP/SSE adapters (`OpenAI`, `Anthropic`, `Gemini`, `OpenAI-Compatible`), `ByokAgentRunner`, `SecretRedactor`, and `PremadeWorkflows`.
- `:feature:viewport` — Floating translucent HUD overlay with pass-through center for native Vulkan touches.
- `:feature:outliner` — Searchable Scene Outliner with visibility toggles and quick Add Primitive menu.
- `:feature:inspector` — Tabbed Transform, Modifiers, Principled BSDF Material, Light/Cam, and **Render / MP4 Export** panel.
- `:feature:timeline` — Collapsible bottom Timeline / Dopesheet / Transport bar (the **only** consumer of `PlaybackStateHolder` flows).
- `:feature:aiassistant` — BYOK AI Agent drawer with vault config, 6 premade animation workflow chips, tool-call cards, and `python_exec` Approve/Deny gate.
- `:feature:mcpconsole` — In-app MCP Server Console (Start/Stop, Loopback/LAN, port, Bearer token rotate/copy, traffic log, `bpy.ops` browser, `python_exec` audit log).
- `blender_addon/animation_pro_mcp/` — Pure stdlib Python 3.13 startup addon injected into `assets/blender_runtime.zip`.

---

## Building the APK

### 1. Stage the Blender 5.3.1 Android Runtime
Because `libblender.so` and `blender_runtime.zip` are large binary artifacts, they are **not committed to Git**. Fetch and inject the `animation_pro_mcp` startup addon with:

```bash
./scripts/fetch_blender_runtime.sh
```

The script downloads `Blender-Android-5.3.1-Full-Standard.apk` (`v5.3.1-android`), verifies SHA-256, checks 16 KB ELF page alignment, extracts `arm64-v8a` libraries and assets, injects `blender_addon/animation_pro_mcp/`, and updates `assets/blender_runtime.rev`.

### 2. Build & Test
```bash
# Run core Kotlin unit tests
./gradlew --no-daemon --offline :core:model:test :core:datastore:testDebugUnitTest :core:engine-bridge:testDebugUnitTest :core:ai:test

# Assemble debug APK (app/build/outputs/apk/debug/AnimationPro.apk)
./gradlew --no-daemon --offline :app:assembleDebug
```

Requirements:
- `minSdk = 31`, `compileSdk = 35`, `targetSdk = 34`
- ABI: `arm64-v8a` only
- `jniLibs.useLegacyPackaging = true` and `androidResources.noCompress += "zip"` (required for 16 KB alignment & runtime extraction)

---

## Running the MCP Server Standalone (no Blender, no Android)

The same Streamable HTTP server can run on its own, e.g. on a laptop for testing with an MCP client:

```bash
python3 run_mcp_server.py --port 9876 --token my-secret
# or: PYTHONPATH=blender_addon python3 -m animation_pro_mcp --port 9876 --token my-secret
```

It prints the `/mcp`, `/health` and `/discovery` URLs and the Bearer token to use.
`--host`, `--lan`, `--trust-loopback`, `--python-exec-mode`, `--output-dir`, `--config` and `--verbose` are available;
config file and `ANIMATION_PRO_MCP_*` environment variables work exactly as in the app.

In standalone mode there is no Blender main thread, so tool calls run inline on the request thread
(no more waiting for a 30 s dispatch timeout). `python_exec` and the protocol tools work normally;
Blender scene tools and `blender://` resources return a clear "bpy is not available" error instead of crashing.

---

## Connecting to the In-App MCP Server

The MCP server runs **inside Animation Pro** (`127.0.0.1:9876` by default). Open **MCP Console** in the app to start the server, copy the Bearer token, or optionally enable **LAN** mode (mandatory Bearer auth enforced).

### `curl` Quick Test
```bash
curl -sS -X POST http://127.0.0.1:9876/mcp \
  -H "Content-Type: application/json" \
  -H "Authorization: Bearer <YOUR_TOKEN>" \
  -H "MCP-Protocol-Version: 2026-07-28" \
  -d '{
    "jsonrpc": "2.0",
    "id": 1,
    "method": "tools/list",
    "params": { "limit": 20 }
  }'
```

### Claude Desktop (`claude_desktop_config.json`)
```json
{
  "mcpServers": {
    "animation-pro": {
      "url": "http://<TABLET_IP>:9876/mcp",
      "headers": {
        "Authorization": "Bearer <YOUR_TOKEN>",
        "MCP-Protocol-Version": "2026-07-28"
      }
    }
  }
}
```

### Cursor (`.cursor/mcp.json`)
```json
{
  "mcpServers": {
    "animation-pro": {
      "type": "http",
      "url": "http://<TABLET_IP>:9876/mcp",
      "headers": {
        "Authorization": "Bearer <YOUR_TOKEN>"
      }
    }
  }
}
```

---

## BYOK AI Agent Setup

1. Open the **AI Agent** tab in the right dock (or switch to the **MCP & AI** workspace tab).
2. Tap the gear icon to open the **BYOK Provider Vault**.
3. Choose `OpenAI`, `Anthropic`, `Google Gemini`, or `OpenAI-Compatible` (Ollama/OpenRouter/Groq/custom endpoint).
4. Enter your API key (stored encrypted via Android Keystore `AES/GCM/NoPadding` + DataStore Preferences — never stored in plaintext).
5. Tap one of the 6 **Premade Animation Workflow** chips (*Turntable Showcase*, *Bouncing Ball*, *3D Logo Reveal*, *Neon Corridor Flythrough*, *Product Hero Lighting*, *Orbiting Solar System*) or enter your own prompt.

---

## 11" Tablet UI Overview

- **Expanded (`>= 960.dp`)**: 4-pane Adobe-style dockable studio — Top App Bar (`48.dp`, `An` badge, 7 workspace tabs, Undo/Redo, `McpStatusPill`, `Render MP4` CTA), Left Tool Rail (`56.dp`, mode-aware `48.dp+` touch targets), Center pass-through Blender viewport HUD, Right Collapsible Dock (`Outliner`, `Inspector`, `AI Agent`, `MCP Console`), Bottom Collapsible Timeline.
- **Medium (`600..959.dp`)**: Compact rail + viewport + slide-over dock + bottom timeline.
- **Compact (`< 600.dp`)**: Viewport + bottom navigation across studio panels.
- **Performance**: Only `TimelinePanel` collects `PlaybackStateHolder` flows (`playheadFrame`, `playheadSec`, `isPlaying`), preventing full-tree recomposition during playback.

---

## Verification Caveats (Host vs. Physical Device)

- Host JVM/Linux verification covers Gradle compilation, APK assembly, Python `pytest` MCP protocol tests, Kotlin unit tests, manifest/DEX inspection, and 16 KB ELF alignment checks.
- End-to-end **Vulkan GPU rendering, Cycles/EEVEE frame rendering, FFmpeg H.264 MP4 encoding on device, `AndroidKeyStore` hardware backing, and touch pass-through responsiveness** require testing on a physical `arm64-v8a` Android tablet (`minSdk 31+`) with the Blender 5.3.1 runtime staged via `scripts/fetch_blender_runtime.sh`.

---

## License & Attribution

Animation Pro is distributed under **GPL-2.0-or-later** (`LICENSE`) due to bundling Blender 5.3.1 native libraries and runtime assets. See `THIRD_PARTY_NOTICES.md` for full attribution to the **Blender Foundation** and **`Wanderson-Magalhaes/blender_for_android`**.
