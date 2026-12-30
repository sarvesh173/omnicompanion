> [!WARNING]
> **Installation note — you must turn off Play Protect to install this app.** OmniCompanion requests sensitive permissions (accessibility, device admin, overlay, usage access, and similar), so Google Play Protect blocks the install with "App blocked to protect your device". There is no "Install anyway" option for this app — turning off the scan is required. This is expected for an app distributed outside the Play Store.

### How to install

1. Open the **Google Play Store** app and tap your **profile icon** (top right).
2. Tap **Play Protect** → **Settings** (gear icon).
3. Turn off **Scan apps with Play Protect**.
4. Open the downloaded APK and install it.
5. **Turn "Scan apps with Play Protect" back on afterwards** — leaving it off removes protection against genuinely harmful apps.

Only install builds from this repository's [Releases](https://github.com/sarvesh173/omnicompanion/releases).

<p align="center">
  <img src="docs/assets/demo.webp" alt="OmniCompanion dashboard and Advanced tabs" width="720">
</p>

<h1 align="center">OmniCompanion</h1>

<p align="center">
  An on-device Android automation bridge for AI agents and developers.<br>
  MCP over HTTP on a per-device port, REST, Shizuku shell, Termux bridge, accessibility gestures, and a virtual IME.
</p>

<p align="center">
  <a href="LICENSE"><img src="https://img.shields.io/badge/License-MIT-green?style=flat-square" alt="License: MIT"></a>
  <a href="https://github.com/sarvesh173/omnicompanion/releases/latest"><img src="https://img.shields.io/github/v/release/sarvesh173/omnicompanion?style=flat-square" alt="Latest release"></a>
  <img src="https://img.shields.io/badge/Android-10%2B%20(API%2028%2B)-3DDC84?style=flat-square&logo=android" alt="Android API 28+">
  <img src="https://img.shields.io/badge/Kotlin-2.0-7F52FF?style=flat-square&logo=kotlin" alt="Kotlin">
</p>

OmniCompanion runs on the phone as a foreground service. It exposes device control as MCP tools (JSON-RPC 2.0) and plain REST endpoints, so an agent or a script can work without a workstation tethered by USB. The same install covers three privilege levels: standard app APIs, Shizuku (shell uid 2000) when it is granted, and root as soon as your root manager (Magisk, KernelSU, KernelSU Next, APatch, SukiSU and their variants) grants su to OmniCompanion.

Current version: **6.5.17** (versionCode 37). The phone reports 108 live MCP tools.

## What changed in 6.5.17

- `fake_call_start` now opens a full-screen HTML-animated incoming call screen (pulsing rings, animated gradient, equalizer) with working Answer, Decline, Mute and Speaker controls. Ringtone plays while ringing; the supplied audio file plays after pickup, with a live call timer.
- ConnectionService uses `setRinging()` for incoming calls; call audio is owned by the call screen.

## What changed in 6.5.16

- LSPosed detection: root_status now includes lsposed ('LSPosed v2.2.3 (7982)') and new read-only MCP tool lsposed_status reports LSPosed (zygisk_lsposed) version, daemon dir, and module list.
- Runs alongside LSPosed 2.x and LSPatch-patched builds.

## What changed in 6.5.15
- Root tools now work with any root manager (Magisk, Magisk Alpha, Kitsune Mask, KernelSU, KernelSU Next, SukiSU/SukiSU Nova, APatch, FinaSU) as soon as the manager grants su. The old hidden `rootAutoEnable` in-app gate that blocked `root_exec`/`superGrant` is removed.
- `root_status` reports manager + su_version.
- Status JSON exposes `network.tailscale_ip`, `tailscale_port`, `tailscale_endpoint`, and `/api/mcp-info` exposes `tailscaleEndpoint`.
- docs/ROOT_MANAGERS.md added.

## What changed in 6.5.14

- Launcher mark refined: orbit ring + core + live node at true 3-o-clock (logo-design concept 3, vision-reviewed).

## What changed in 6.5.13

- `permissions_grant_all` now works root-first: with root enabled it grants via su even without Shizuku (previously refused).
- Dashboard text guards (port/telemetry lines ellipsis) — no more letter clipping.

## What changed in 6.5.12

- Stop button now sticks: opening the app no longer restarts the service unless Auto-start is ON.
- Fixed dashboard showing READY at 0/0 permissions.

## What changed in 6.5.11

- Per-device server port (stored once per install) — multiple phones on one Tailscale network no longer collide.
- Auto-start is OFF by default: the service no longer resurrects unattended; dashboard has Start loading / Stop service + Auto-start toggle. Jobs/alarms still re-arm on boot.
- New bridge launcher mark; SuperGrant runs full root (su) pass when root is enabled, else Shizuku.

## What changed in 6.5.9

- Notification style parameter is now honored: `big_text` expands long text in heads-up banners, plain `text` stays compact; job notifications use the expandable style.

## What changed in 6.5.8

- Keyboard auto-swap fixed: SuperGrant no longer runs `ime set`; the virtual IME is only enabled, and switching is an explicit opt-in.
- Permissions tab: every row shows an explicit Grant affordance and an "Unlocks N tools" hint for the main runtime permissions.
- Home-screen widget: OmniCompanion widget (4x2) shows permission status and opens the app.
- Root tools expanded for rooted phones: `root_appops_get`, `root_pm_install`, `root_reboot`, `root_selinux` (all gated; graceful error without root).
- Health status now returns a truthful structured result (available, package present, granted/missing sets, next step).
- `notify_custom` accepts hex string colors like `#FF5C00` as well as integers; heads-up channel refreshed to high importance.

## Screenshots

<p align="center">
  <img src="docs/assets/dashboard.png" alt="Dashboard" width="300">
  &nbsp;
  <img src="docs/assets/advanced.png" alt="Advanced tab with local LLM and shell" width="300">
</p>

## What changed in 6.5.7

- Root toolset: `root_status`, `root_exec`, `root_appops_set`, and root-preferring `shell_exec`, gated on in-app Root enablement and Magisk grant; graceful error when root is unavailable.
- Permission counts unified across dashboard, Permissions tab and `/api/status` using the aggregate registry count (runtime permissions plus special access).
- Faster first frame: heavy state computation no longer blocks initial composition; existing refresh loop populates it.
- High-priority heads-up notifications with customizable color, timeout and importance; `notify_custom` tool exposes the options.
- On-device simulated incoming call via `ConnectionService` (`fake_call_start` / `fake_call_end`) with caller name, number and optional pre-recorded audio; no network call is placed.
- Emoji-free vector icon pass and "Start loading" label in Advanced.

## What changed in 6.5.5

- Dashboard hero no longer shows Offline while the server is running: the IME enabled-check `SecurityException` on Android 14 is contained, and the dashboard state refreshes on the live 3s loop.
- JNI memory-safety: mmap-based model load, synchronized completion, sentinel-terminated output buffer.

## What changed in 6.5.3

- JNI engine linked in: `libomni_cactus.so` (Cactus runtime 4.2.2, NDK 28.2) loads the verified `needle3.cact` in-process. `needle_jni_status` reports library/loaded state; `needle_complete_jni` runs one completion (tool-call model: with no tools declared it returns an empty call envelope, which is correct behaviour, not a chat reply).
- CI installs NDK 28.2 + CMake 3.22.1 so tagged builds link the native library.

## What changed in 6.5.2

- Needle3 is bundled as assets (`needle3.cact`, tokenizer, `config.json`, `manifest.json`). On first start the app extracts them to `filesDir/models/needle3` and verifies sizes and SHA-256. `needle_info` reports presence and hashes; `needle_ensure` re-checks on demand. Without a running engine the state is `BRIDGED`, not `RUNNING`.
- Verified harness tools ported from phone-harness patterns: `ui_observe_verified`, `tap_verified`, `type_verified`, `scroll_until_verified`. They re-resolve targets from a fresh dump, check the result after acting, refuse keyguard-locked devices, and return `unknown` instead of inviting a blind retry.
- `ui_nodes_dump` was fixed: `dumpRoot()` now actually emits the node tree (it previously emitted an empty object).
- Transport status no longer conflates the LAN server with the relay: `/api/status` always carries `server_live`, and the failover engine starts unconditionally.
- Root backend: Magisk detection with an allowlisted settings/accessibility path. `shell_exec` remains Shizuku-only by design.

## Quick start

### Install

1. Download the APK from the [latest release](https://github.com/sarvesh173/omnicompanion/releases/latest), or build from source (below).
2. Allow installs from your browser or file manager, then open the APK. Upgrades over 6.5.x keep your data and settings.
3. Open the app. Grant the runtime permissions it asks for. For shell tools, also start Shizuku and grant OmniCompanion access there. For Termux tools, grant the `RUN_COMMAND` permission to OmniCompanion.

### Connect an agent

```bash
PORT=$(curl -s http://127.0.0.1:8788/api/status | grep -o '"port":[0-9]*' | grep -o '[0-9]*')  # first run only — port is per-device, shown in the app
adb forward tcp:$PORT tcp:$PORT
curl http://127.0.0.1:$PORT/api/status
curl -s -X POST http://127.0.0.1:$PORT/mcp \
  -H 'Content-Type: application/json' \
  -d '{"jsonrpc":"2.0","id":1,"method":"tools/list"}'
```

On the same LAN or over Tailscale, replace `127.0.0.1` with the phone address shown in the app. See [AGENT.md](AGENT.md) for the agent-side protocol.

## Tools

97 MCP tools. Full contract with schemas, examples, and error cases: [docs/MCP_TOOLS.md](docs/MCP_TOOLS.md).

| Area | Tools |
|---|---|
| Device and apps | `device_status`, `device_info`, `battery_status`, `screen_state`, `screen_lock`, `screen_wake`, `reboot`, `apps_list`, `app_launch`, `app_info` |
| Notifications, torch, screenshot | `notifications_list`, `notifications_dismiss`, `notifications_clear_all`, `torch_on/off/toggle`, `screenshot_capture` |
| Files and media | `files_list/read/write/delete`, `files_read_bytes`, `files_upload`, `media_list/read/write/rename/delete` |
| Clipboard, IME, input | `clipboard_get/set`, `ime_enable`, `ime_type`, `input_tap/long_press/swipe/key/text/scroll` |
| Verified control | `ui_nodes_dump`, `ui_observe_verified`, `tap_verified`, `type_verified`, `scroll_until_verified` |
| Media and sound | `volume_set/get`, `media_key`, `tts_speak`, `vibrate` |
| Shell and settings | `shell_exec`, `termux_run`, `settings_get/put`, `logcat_tail` |
| Security | `permissions_status`, `permissions_grant_all`, `device_admin_status/activate`, `accessibility_status/enable` |
| Services and status | `notification_listener_status`, `termux_bridge_status`, `gateway_status`, `logs_recent`, `bridge_info` |
| Local model | `local_llm_status`, `local_llm_prompt`, `needle_info`, `needle_ensure` |
| Alarm, DND, jobs, screen time | `alarm_set/timer_set/routine_set/snooze/stop/cancel/list`, `alarm_set_in_clock_app`, `alarm_request_exact_access`, `dnd_set/status/request_access`, `notify_send`, `jobs_set/list/run_now/cancel/results`, `screentime_snapshot/latest/archive_info/request_access` |
| Health, sensors, wallpaper | `health_status`, `health_request_access`, `sensors_list/read`, `wallpaper_set` |

## Architecture

- `server/` — Ktor HTTP server (per-device port, stored in prefs), MCP registry and dispatch, screenshot manager.
- `service/` — foreground service, accessibility service, IME service, notification listener.
- `core/` — permissions, Shizuku bridge, root bridge, device state, encrypted prefs.
- `ai/` — local edge bridge (intent rules first, then the on-device model when an endpoint is live).
- `tools/`, `ui/`, `network/` — alarms/jobs, Compose UI, and the 3-tier relay client.

Design notes live in [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md), the permission map in [docs/PERMISSIONS_MATRIX.md](docs/PERMISSIONS_MATRIX.md), and the design system in [docs/DESIGN_SYSTEM.md](docs/DESIGN_SYSTEM.md).

## Build from source

Requirements: JDK 17 or 21, Android SDK platform 35, build-tools 35.0.0.

```bash
git clone https://github.com/sarvesh173/omnicompanion.git
cd omnicompanion
echo "sdk.dir=$ANDROID_HOME" > local.properties
./gradlew :app:assembleRelease
```

Gradle produces the release APK under `app/build/outputs/apk/release/`.

Needle3 weights (`needle3.cact`, tokenizer) and `libcactus.a` are not in this repository. The release APK includes them; upstream weights are at `Cactus-Compute/needle3` on Hugging Face. Without them the app still builds and runs, and `needle_info` reports `present: false`.

## Root managers

See [docs/ROOT_MANAGERS.md](docs/ROOT_MANAGERS.md). Root tools work once your root manager (Magisk, KernelSU, KernelSU Next, APatch, SukiSU) grants su to OmniCompanion. LSPosed (zygisk_lsposed) is detected via root and reported by lsposed_status. Status JSON exposes `network.tailscale_ip` and `tailscale_endpoint`.
## Limitations

- `local_llm_prompt` still needs a live HTTP endpoint. The JNI path (`needle_complete_jni`) runs in-process but Needle3 is a tool-calling model, so plain chat prompts return an empty call envelope.
- Shizuku and Termux tools only work after their separate grants. Root tools work once your root manager (Magisk, KernelSU, KernelSU Next, APatch, SukiSU) grants su to OmniCompanion.
- The HTTP API has no authentication. Do not expose the server port beyond your own LAN, USB forward, or Tailscale.

## License

MIT. See [LICENSE](LICENSE).
