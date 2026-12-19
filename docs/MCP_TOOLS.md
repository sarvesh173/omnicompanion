# OmniCompanion v6.0 — MCP Tool Catalog (implementation contract)

**Task 2-b · Consumer: MCP server implementer (`HttpServerEngine`, port 8788) · Status: APPROVED — single source of truth.**
The catalog defines **80 tools in 15 categories** (v6.5.0: +27 tools = §15 alarm/DND 12 · §16 notify/jobs/screentime 10 · §17 health/sensors/wallpaper 5). Every table row is a complete tool descriptor spec: `name`, `title`, `description`, `inputSchema`, Kotlin API mapping, annotations, and contractual `isError:true` cases.

## 0. Server contract (fixed facts)

| Item | Value |
|---|---|
| Transport | HTTP **POST `/mcp`**, `Content-Type: application/json`, one JSON-RPC 2.0 object per request |
| Statefulness | Stateless: no `Mcp-Session-Id` issued or required; no server-initiated messages; `notifications/initialized` accepted → HTTP 202, empty body, ignored |
| Protocol version | `2025-06-18` (echoed in `initialize.result.protocolVersion` and in the `MCP-Protocol-Version` response header) |
| Listener | `HttpServerEngine` on `0.0.0.0:8788` (port constant 8788); running state + `startedAtWallMs` exposed via tool `bridge_info` |
| Methods | `initialize`, `notifications/initialized`, `tools/list`, `tools/call`; `resources/list` and `prompts/list` return empty result lists; everything else → `-32601` |
| Ordering | `tools/list` MUST return tools in this document's order (§3→§14), single page, `nextCursor: null` |
| Auth | none in v6 (LAN/USB reachability only; see `bridge_info`) |

## 1. Conventions

- **E** := empty schema, used verbatim: `{"type":"object","properties":{},"required":[],"additionalProperties":false}`
- **Ann** legend: **RO** = `annotations.readOnlyHint:true` · **D** = `annotations.destructiveHint:true` · `—` = no hints. All tools set `openWorldHint:false`; `idempotentHint:true` additionally on torch_on, torch_off, screen_wake, clipboard_set, volume_set.
- Failing tools return §2.4 shape with `isError:true`; the **isError** column lists the *contractual* failure modes. Generic fallbacks apply everywhere: Shizuku unavailable (uid-2000 ops) and uncaught exception (−32603).
- Paths: every `path` param MUST be absolute and non-blank; relative paths or paths containing `..` → `isError:true`. App holds MANAGE_EXTERNAL_STORAGE.
- Every schema property carries `description`; all schemas are strict (`additionalProperties:false`); JSON in responses is compact (no pretty-printing).

## 2. Wire shapes

### 2.1 initialize

Request:
```json
{"jsonrpc":"2.0","id":0,"method":"initialize",
 "params":{"protocolVersion":"2025-06-18","capabilities":{},"clientInfo":{"name":"curl","version":"8"}}}
```
Response:
```json
{"jsonrpc":"2.0","id":0,"result":{"protocolVersion":"2025-06-18",
 "capabilities":{"tools":{"listChanged":false}},
 "serverInfo":{"name":"omnicompanion","version":"6.2.0"},
 "instructions":"80 device tools ready. Call bridge_info for endpoints."}}
```

### 2.2 tools/list — result shape (one expanded entry; 52 more follow)

```json
{"jsonrpc":"2.0","id":1,"result":{"tools":[
 {"name":"torch_on","title":"Torch on","description":"Turn on the camera torch.",
  "inputSchema":{"type":"object","properties":{},"required":[],"additionalProperties":false},
  "annotations":{"readOnlyHint":false,"destructiveHint":false,"idempotentHint":true,"openWorldHint":false}}
],"nextCursor":null}}
```

### 2.3 tools/call — success

```json
{"jsonrpc":"2.0","id":2,"result":{"content":[
 {"type":"text","text":"{\"level\":82,\"charging\":false,\"temperature\":29.4}"}
],"isError":false}}
```
Primary channel is one or more `text` blocks. `screenshot_capture` is the only tool that appends an `image` content block (§7). `structuredContent` is NOT used in v6.

### 2.4 tools/call — tool-level failure (isError:true)

```json
{"jsonrpc":"2.0","id":3,"result":{"content":[
 {"type":"text","text":"ERROR: Shizuku not connected (binder dead; exec not attempted)"}
],"isError":true}}
```
Rule: failure text starts with `ERROR: ` + one sentence; no stack traces leak to clients.

### 2.5 JSON-RPC-level errors (no `result` object)

`-32700` parse error · `-32600` non-POST / invalid envelope · `-32601` unsupported method · `-32602` unknown tool name OR params violating inputSchema (message names the first failing property) · `-32603` uncaught internal exception (message scrubbed).

## 3. device (7 tools)

| Tool | Title & description | Kotlin API | inputSchema | Ann | isError:true cases |
|---|---|---|---|---|---|
| `device_status` | Device status — Report a consolidated live telemetry snapshot of the device. | `DeviceState.telemetryJson(ctx)` | E | RO | never (always isError:false) |
| `device_info` | Device info — Report static device identity and build metadata. | `Build.*` + `Settings.Secure.ANDROID_ID` + `DeviceState.lanIp()/wifiSsid(ctx)` | E | RO | never |
| `battery_status` | Battery status — Report battery level, charging state and temperature. | `DeviceState.battery(ctx)` + `batteryTemperature(ctx)` | E | RO | never; temperature null → `"temperature":null` in payload, not error |
| `screen_state` | Screen state — Report whether the screen is interactive and its brightness. | `PowerManager.isInteractive` + Shizuku `settings get system screen_brightness` | E | RO | never; Shizuku down → brightness omitted with note, still isError:false |
| `screen_lock` | Screen lock — Lock the screen immediately. | `DevicePolicyManager.lockNow()` (admin) — fallback Shizuku `input keyevent 26` | E | — | device admin inactive AND keyevent fallback failed |
| `screen_wake` | Screen wake — Wake the screen if it is off. | Shizuku `input keyevent KEYCODE_WAKEUP` via `ShizukuBridge.exec` | E | — | Shizuku not connected |
| `reboot` | Reboot — Reboot the device now into the selected mode. | `ShizukuBridge.exec("reboot" ["recovery"\|"bootloader"])` | `{"type":"object","properties":{"mode":{"type":"string","enum":["normal","recovery","bootloader"],"default":"normal","description":"Reboot destination"}},"required":[],"additionalProperties":false}` | D | Shizuku not connected; exec refused (exit≠0). Success ack precedes device drop |

## 4. apps (3 tools)

| Tool | Title & description | Kotlin API | inputSchema | Ann | isError:true cases |
|---|---|---|---|---|---|
| `apps_list` | Apps list — List installed apps with an optional filter. | `packageManager.getInstalledApplications` + labels | `{"type":"object","properties":{"include_system":{"type":"boolean","default":true,"description":"Include preinstalled system apps"},"filter":{"type":"string","default":"","description":"Case-insensitive substring on package name or app label"}},"required":[],"additionalProperties":false}` | RO | never (empty result → text "0 apps") |
| `app_launch` | App launch — Launch an installed app by package name. | `getLaunchIntentForPackage(pkg)` + `startActivity` | `{"type":"object","properties":{"package":{"type":"string","description":"Android package name, e.g. com.android.chrome"}},"required":["package"],"additionalProperties":false}` | — | package not installed; no launch intent exists |
| `app_info` | App info — Report version, permission and install metadata for one app. | `getPackageInfo(pkg, GET_PERMISSIONS)` | `{"type":"object","properties":{"package":{"type":"string","description":"Android package name to inspect"}},"required":["package"],"additionalProperties":false}` | RO | package not found |

## 5. notifications (3 tools)

Requires `NotificationStreamService` connected; disconnected state is reported by `notification_listener_status`.

| Tool | Title & description | Kotlin API | inputSchema | Ann | isError:true cases |
|---|---|---|---|---|---|
| `notifications_list` | Notifications list — List currently posted notifications. | `NotificationStreamService.snapshot()` | `{"type":"object","properties":{"package":{"type":"string","default":"","description":"Filter by posting app package"},"limit":{"type":"integer","minimum":1,"maximum":500,"default":50,"description":"Max items returned"}},"required":[],"additionalProperties":false}` | RO | listener not connected (`connected()==false`) |
| `notifications_dismiss` | Dismiss notification — Dismiss one notification by its key. | v6 `cancelNotification(key)` on the service | `{"type":"object","properties":{"key":{"type":"string","description":"NotifItem.key from notifications_list"}},"required":["key"],"additionalProperties":false}` | D | listener disconnected; key not found among posted notifications |
| `notifications_clear_all` | Clear notifications — Dismiss all posted notifications. | v6 `cancelAllNotifications()` on the service | E | D | listener disconnected |

## 6. torch (3 tools)

`TorchController.init(ctx)` runs lazily on first torch call; camera manager is cached.

| Tool | Title & description | Kotlin API | inputSchema | Ann | isError:true cases |
|---|---|---|---|---|---|
| `torch_on` | Torch on — Turn on the camera torch. | `TorchController.set(true)` | E | — | init failed; no flash hardware on device |
| `torch_off` | Torch off — Turn off the camera torch. | `TorchController.set(false)` | E | — | same as torch_on |
| `torch_toggle` | Torch toggle — Flip the camera torch to its opposite state. | `TorchController.set(null)` | E | — | same as torch_on |

## 7. screenshot (1 tool)

Response content array: `[0]` text with saved absolute path + dimensions + byte size; `[1]` image block (only when `include_image:true`).

| Tool | Title & description | Kotlin API | inputSchema | Ann | isError:true cases |
|---|---|---|---|---|---|
| `screenshot_capture` | Screenshot capture — Capture the screen, save it to storage and optionally return the image inline. | `ScreenshotManager.captureToFile(ctx, format)` (bitmap via `capture(ctx){}` / `captureSilentScreenshot`) | `{"type":"object","properties":{"format":{"type":"string","enum":["png","webp"],"default":"png","description":"Output encoding"},"quality":{"type":"integer","minimum":1,"maximum":100,"default":90,"description":"WebP quality; ignored for png"},"include_image":{"type":"boolean","default":false,"description":"Append an image content block with base64 bytes"}},"required":[],"additionalProperties":false}` | RO | null bitmap (screen off / secure policy); encode failure; storage write failure |

Success example (format=webp, include_image=true):
```json
{"jsonrpc":"2.0","id":10,"result":{"content":[
 {"type":"text","text":"saved: /storage/emulated/0/Pictures/OmniCompanion/shot_20250618-101530.webp (1080x2400, 96122 bytes)"},
 {"type":"image","data":"UklGRm4A…<base64 WebP>…","mimeType":"image/webp"}],
 "isError":false}}
```

## 8. files (4 tools)

App holds MANAGE_EXTERNAL_STORAGE; all `path` params are absolute (§1). Return text lines `name | type d/f | bytes | epoch-millis` for listings.

| Tool | Title & description | Kotlin API | inputSchema | Ann | isError:true cases |
|---|---|---|---|---|---|
| `files_list` | Files list — List entries of a directory at an absolute path. | `java.io.File(path).listFiles()` | `{"type":"object","properties":{"path":{"type":"string","description":"Absolute directory path to list"}},"required":["path"],"additionalProperties":false}` | RO | relative path; not found; not a directory |
| `files_read` | Files read — Read a bounded text file at an absolute path. | `File(path)` bounded `readText` | `{"type":"object","properties":{"path":{"type":"string","description":"Absolute file path"},"max_bytes":{"type":"integer","minimum":64,"maximum":262144,"default":8192,"description":"Byte cap; longer files are truncated with a trailing (truncated) marker"}},"required":["path"],"additionalProperties":false}` | RO | relative path; not found; IO error; invalid UTF-8 (binary detected) |
| `files_write` | Files write — Write or append text to a file at an absolute path. | `File.writeText` / `appendText` (parents created) | `{"type":"object","properties":{"path":{"type":"string","description":"Absolute file path; parent dirs are created"},"content":{"type":"string","description":"UTF-8 text to write"},"append":{"type":"boolean","default":false,"description":"Append instead of overwrite"}},"required":["path","content"],"additionalProperties":false}` | — | relative path; parent mkdir failed; IO error |
| `files_delete` | Files delete — Delete a file or empty directory at an absolute path. | `File.delete()` | `{"type":"object","properties":{"path":{"type":"string","description":"Absolute file or empty-directory path"}},"required":["path"],"additionalProperties":false}` | D | relative path; not found; non-empty directory; IO error |

## 9. clipboard (2 tools)

| Tool | Title & description | Kotlin API | inputSchema | Ann | isError:true cases |
|---|---|---|---|---|---|
| `clipboard_get` | Clipboard get — Read the current clipboard text. | `ClipboardManager.getPrimaryClip()` | E | RO | never; null/empty clip → text "(clipboard empty)", isError:false |
| `clipboard_set` | Clipboard set — Place text on the clipboard. | `ClipboardManager.setPrimaryClip()` | `{"type":"object","properties":{"text":{"type":"string","description":"Text to place on the clipboard"}},"required":["text"],"additionalProperties":false}` | — | remote clipboard service failure only |

## 10. IME & input (8 tools)

All `input_*` tools require `AutomationAccessibilityService` connected (see `accessibility_status`); `ime_*` tools require the companion IME selected.

| Tool | Title & description | Kotlin API | inputSchema | Ann | isError:true cases |
|---|---|---|---|---|---|
| `ime_enable` | IME enable — Enable the companion IME and show its keyboard. | IME activation (`InputMethodManager`) + `CompanionInputMethodService.instance` | `{"type":"object","properties":{"show":{"type":"boolean","default":true,"description":"Also bring up the soft keyboard"}},"required":[],"additionalProperties":false}` | — | IME not enabled in system settings (text includes enabling instructions) |
| `ime_type` | IME type — Type text into the focused field through the companion IME. | `CompanionInputMethodService.instance?.typeText(text)` | `{"type":"object","properties":{"text":{"type":"string","description":"Raw text to commit at the cursor"}},"required":["text"],"additionalProperties":false}` | — | `instance == null` (IME not selected/shown); commit failed |
| `input_tap` | Input tap — Tap the screen at pixel coordinates. | `AutomationAccessibilityService.instance.tap(x,y)` | `{"type":"object","properties":{"x":{"type":"integer","minimum":0,"description":"Tap x in pixels"},"y":{"type":"integer","minimum":0,"description":"Tap y in pixels"}},"required":["x","y"],"additionalProperties":false}` | — | accessibility service not connected |
| `input_long_press` | Input long press — Press and hold the screen at pixel coordinates. | `longPress(x,y,durationMs)` | `{"type":"object","properties":{"x":{"type":"integer","minimum":0,"description":"Press x in pixels"},"y":{"type":"integer","minimum":0,"description":"Press y in pixels"},"duration_ms":{"type":"integer","minimum":100,"maximum":10000,"default":800,"description":"Hold duration"}},"required":["x","y"],"additionalProperties":false}` | — | accessibility service not connected |
| `input_swipe` | Input swipe — Swipe the screen from one point to another. | `swipe(x1,y1,x2,y2,durationMs)` | `{"type":"object","properties":{"x1":{"type":"integer","minimum":0,"description":"Start x"},"y1":{"type":"integer","minimum":0,"description":"Start y"},"x2":{"type":"integer","minimum":0,"description":"End x"},"y2":{"type":"integer","minimum":0,"description":"End y"},"duration_ms":{"type":"integer","minimum":50,"maximum":10000,"default":300,"description":"Swipe duration"}},"required":["x1","y1","x2","y2"],"additionalProperties":false}` | — | accessibility service not connected |
| `input_key` | Input key — Press a system navigation key. | `pressKey(key)` | `{"type":"object","properties":{"key":{"type":"string","enum":["home","back","recents","notifications","quick_settings"],"description":"Navigation key to press"}},"required":["key"],"additionalProperties":false}` | — | accessibility service not connected |
| `input_text` | Input text — Replace the text of the focused editable field via accessibility. | v6 `ACTION_SET_TEXT` on focused editable node | `{"type":"object","properties":{"text":{"type":"string","description":"Replacement text for the focused editable field"}},"required":["text"],"additionalProperties":false}` | — | no focused editable node; accessibility service not connected |
| `input_scroll` | Input scroll — Scroll the current view in one direction. | `scroll(direction)` | `{"type":"object","properties":{"direction":{"type":"string","enum":["up","down","left","right"],"description":"Scroll direction"}},"required":["direction"],"additionalProperties":false}` | — | accessibility service not connected |

## 11. media (5 tools)

| Tool | Title & description | Kotlin API | inputSchema | Ann | isError:true cases |
|---|---|---|---|---|---|
| `volume_set` | Volume set — Set the volume level of an audio stream. | `AudioManager.setStreamVolume(stream, vol, flags)` | `{"type":"object","properties":{"stream":{"type":"string","enum":["music","ring","alarm","notification","system","voice_call"],"default":"music","description":"Audio stream"},"volume":{"type":"integer","minimum":0,"maximum":15,"description":"Target level"},"show_ui":{"type":"boolean","default":false,"description":"Show the system volume UI"}},"required":["volume"],"additionalProperties":false}` | — | volume above the stream's max (check getStreamMaxVolume first); invalid stream → blocked by schema (-32602) |
| `volume_get` | Volume get — Report the current and maximum volume of an audio stream. | `getStreamVolume(stream)` + `getStreamMaxVolume(stream)` | `{"type":"object","properties":{"stream":{"type":"string","enum":["music","ring","alarm","notification","system","voice_call"],"default":"music","description":"Audio stream"}},"required":[],"additionalProperties":false}` | RO | never |
| `media_key` | Media key — Send a media playback key to the active media app. | `AudioManager.dispatchMediaKeyEvent(KEYCODE_MEDIA_*)` | `{"type":"object","properties":{"key":{"type":"string","enum":["play_pause","play","pause","next","previous","stop"],"description":"Media key to send"}},"required":["key"],"additionalProperties":false}` | — | never (dispatch is always accepted; result text confirms key sent) |
| `tts_speak` | TTS speak — Speak text aloud on the device. | `LocalEdgeLlmBridge.speak(text)` | `{"type":"object","properties":{"text":{"type":"string","description":"Text to synthesize and speak"}},"required":["text"],"additionalProperties":false}` | — | TTS engine init failure |
| `vibrate` | Vibrate — Vibrate the device for a duration. | `Vibrator.vibrate(ms)` | `{"type":"object","properties":{"duration_ms":{"type":"integer","minimum":10,"maximum":5000,"default":300,"description":"Vibration length"}},"required":[],"additionalProperties":false}` | — | no vibrator hardware |

## 12. shell (5 tools)

`shell_exec` output text format: `stdout:\n<stdout>\nstderr:\n<stderr>\nexit: <code>` — a non-zero exit code is **data, not failure** (isError stays false).

| Tool | Title & description | Kotlin API | inputSchema | Ann | isError:true cases |
|---|---|---|---|---|---|
| `shell_exec` | Shell exec — Run a privileged shell command via Shizuku and return its output. | `ShizukuBridge.exec(command)` → `ExecResult(stdout,stderr,exitCode)` | `{"type":"object","properties":{"command":{"type":"string","description":"Shell command line executed as uid 2000 via Shizuku"},"timeout_ms":{"type":"integer","minimum":1000,"maximum":60000,"default":10000,"description":"Hard timeout; timed-out runs report exit: -2"}},"required":["command"],"additionalProperties":false}` | D | Shizuku not connected; timeout (exit -2). Non-zero exit → isError:false |
| `termux_run` | Termux run — Run a command inside the Termux environment. | Intent `com.termux.RUN_COMMAND` + extras `RUN_COMMAND_PATH/ARGUMENTS/WORKDIR/BACKGROUND` | `{"type":"object","properties":{"path":{"type":"string","description":"Executable inside Termux, e.g. /data/data/com.termux/files/usr/bin/bash"},"args":{"type":"array","items":{"type":"string"},"default":[],"description":"Arguments passed to the executable"},"workdir":{"type":"string","default":"","description":"Optional working directory inside Termux"}},"required":["path"],"additionalProperties":false}` | — | Termux not installed; RUN_COMMAND permission not granted; intent resolve failure |
| `settings_get` | Settings get — Read one Android settings value via Shizuku. | `ShizukuBridge.exec("settings get <domain> <key>")` | `{"type":"object","properties":{"domain":{"type":"string","enum":["secure","global","system"],"default":"secure","description":"Settings table"},"key":{"type":"string","description":"Setting key to read"}},"required":["key"],"additionalProperties":false}` | RO | Shizuku not connected; unset key → text "null" with isError:false |
| `settings_put` | Settings put — Write one Android settings value via Shizuku. | `ShizukuBridge.exec("settings put <domain> <key> <value>")` | `{"type":"object","properties":{"domain":{"type":"string","enum":["secure","global","system"],"default":"secure","description":"Settings table"},"key":{"type":"string","description":"Setting key to write"},"value":{"type":"string","description":"Value in string form, e.g. 1 or null"}},"required":["key","value"],"additionalProperties":false}` | D | Shizuku not connected; put rejected (exit≠0) |
| `logcat_tail` | Logcat tail — Dump the last logcat lines via Shizuku. | `ShizukuBridge.exec("logcat -d -t <lines> -v time")` + in-server filter | `{"type":"object","properties":{"lines":{"type":"integer","minimum":10,"maximum":2000,"default":200,"description":"Number of recent lines"},"filter":{"type":"string","default":"","description":"Case-insensitive substring filter on each line"}},"required":[],"additionalProperties":false}` | RO | Shizuku not connected |

## 13. security (4 tools)

| Tool | Title & description | Kotlin API | inputSchema | Ann | isError:true cases |
|---|---|---|---|---|---|
| `permissions_status` | Permissions status — Report grant state of the app's critical permissions. | `checkSelfPermission` matrix + SuperGrant last summary | E | RO | never (no batch run yet → "SuperGrant: not run") |
| `permissions_grant_all` | Grant all permissions — Batch-grant every missing dangerous permission via Shizuku. | `SuperGrant` batch (`pm grant` via Shizuku), async | `{"type":"object","properties":{"dry_run":{"type":"boolean","default":false,"description":"Report the grant plan without executing it"}},"required":[],"additionalProperties":false}` | D | Shizuku not connected (submission refused). Returns submitted-batch summary immediately; completion events surface via `logs_recent`; dry_run always isError:false |
| `device_admin_status` | Device admin status — Report whether device admin is active. | `DevicePolicyManager.isAdminActive(CompanionDeviceAdminReceiver)` | E | RO | never |
| `device_admin_activate` | Device admin activate — Request device-admin activation from the user. | `startActivity(ACTION_ADD_DEVICE_ADMIN)` for `CompanionDeviceAdminReceiver` | E | D | user declined activation dialog; activity launch failure |

## 14. services (8 tools)

Status tools are all RO and never fail. `local_llm_prompt` requires `EngineState == RUNNING`.

| Tool | Title & description | Kotlin API | inputSchema | Ann | isError:true cases |
|---|---|---|---|---|---|
| `accessibility_status` | Accessibility status — Report whether the automation accessibility service is connected. | `AutomationAccessibilityService.instance != null` | E | RO | never |
| `notification_listener_status` | Notification listener status — Report whether the notification listener is connected. | `NotificationStreamService.connected()` | E | RO | never |
| `termux_bridge_status` | Termux bridge status — Report whether Termux and its RUN_COMMAND bridge are available. | `packageManager` Termux presence + RUN_COMMAND permission check | E | RO | never |
| `gateway_status` | Gateway status — Report the 3-tier relay transport state. | `TransportFailoverManager.stateSnapshot()` | E | RO | never |
| `local_llm_status` | Local LLM status — Report the on-device LLM engine state. | `LocalEdgeLlmBridge.stateSnapshot()` | E | RO | never |
| `local_llm_prompt` | Local LLM prompt — Answer a prompt with the on-device LLM synchronously. | `LocalEdgeLlmBridge.processQuerySync(prompt)` | `{"type":"object","properties":{"prompt":{"type":"string","description":"Prompt text to answer on-device"}},"required":["prompt"],"additionalProperties":false}` | — | EngineState ≠ RUNNING → "engine not running (state=STOPPED)"; inference exception |
| `logs_recent` | Logs recent — Report recent app events and the last crash. | `AppLogEngine.snapshot()` + `lastCrash()` | `{"type":"object","properties":{"limit":{"type":"integer","minimum":1,"maximum":200,"default":50,"description":"Max events returned"}},"required":[],"additionalProperties":false}` | RO | never (empty → "0 events, lastCrash: none") |
| `bridge_info` | Bridge info — Report the MCP server endpoints and adb forwarding instructions. | `HttpServerEngine` (port 8788, running, startedAtWallMs) + `DeviceState.lanIp()/wifiSsid(ctx)` | E | RO | never |

`bridge_info` response text (exact format):
```
OmniCompanion MCP bridge
server: running since <startedAtWallMs→ISO> on port 8788
lan:    http://<lanIp>:8788/mcp   (wifi: <ssid>)
usb:    adb forward tcp:8788 tcp:8788 → http://127.0.0.1:8788/mcp
relay:  3-tier via TransportFailoverManager (see gateway_status)
```

## 15. Alarm & Do Not Disturb (12 tools)

| Name | Description | Params | Kotlin API |
|---|---|---|---|
| `alarm_set` | Schedule an alarm (at / in_minutes / hour+minutes), custom sound spec, snooze pre-armed, optional repeat_daily. | id, label, at, in_minutes, hour, minutes, sound, snooze_minutes, vibrate, repeat_daily | `AlarmScheduler.set` — SCHEDULE_EXACT_ALARM exact + AllowWhileIdle fallback, persisted in `alarms.json` |
| `alarm_timer_set` | One-shot countdown timer that rings like an alarm. | label, minutes, sound | `AlarmScheduler.setTimer` |
| `alarm_routine_set` | Repeating routine: per-ISO-day alarms, weekly re-arm. | routine_id, label, hour, minutes, days[1..7], sound, snooze_minutes, vibrate | `AlarmScheduler.setRoutine` |
| `alarm_snooze` | Delay the ringing alarm by N minutes (default: the alarm's own snooze). | id?, minutes? | `AlarmScheduler.snooze` |
| `alarm_stop` | Silence the ringing alarm (player, vibration, notification, wake lock). | — | `AlarmScheduler.stopRinging` → `AlarmRinger.stop` |
| `alarm_cancel` | Cancel one alarm; a routine id cancels all weekday arms. | id | `AlarmScheduler.cancel` |
| `alarm_list` | Live inventory: stored alarms, exact capability, ringing state. | — | `AlarmScheduler.status` |
| `alarm_set_in_clock_app` | Insert into the stock Clock app (ACTION_SET_ALARM / SET_ALARM permission). | hour, minutes, message, skip_ui | `AlarmScheduler.setInClockApp` |
| `alarm_request_exact_access` | Open Settings › Alarms & reminders (SCHEDULE_EXACT_ALARM grant). | — | `AlarmScheduler.requestExactAlarmAccess` |
| `dnd_set` | Set DND: none / priority / alarms / all (off). | mode | `DndController.setMode` — ACCESS_NOTIFICATION_POLICY |
| `dnd_status` | Current DND mode + access state. | — | `DndController.currentMode` |
| `dnd_request_access` | Open Settings › Do Not Disturb access. | — | `DndController.requestAccess` |

Ring engine: `AlarmRinger` — MediaPlayer with USAGE_ALARM attributes (loops, audible in DND alarms-only), vibration waveform, PARTIAL_WAKE_LOCK ≤10min, full-screen-intent notification (USE_FULL_SCREEN_INTENT) with Stop/Snooze actions, `AlarmRingActivity` ring surface. Custom sounds: `file:<rel>` (app filesDir/alarms via FileProvider), any content:// URI, or alarm/ringtone/notification defaults. Grant screens deep-linked by the `*_request_*` tools; the UI's special-access rows track these grants live.

## 16. Agent notifications, automation jobs, screen time (10 tools)

| Name | Description | Params | Kotlin API |
|---|---|---|---|
| `notify_send` | Local notification to the user ("Hey, this is the time."). | title, text, id?, style(text\|big_text) | `NotifySender.send` — POST_NOTIFICATIONS |
| `jobs_set` | Register background automation: {every_minutes:N} or {daily:[h,m]} + action. | id, label, trigger, action(screentime_snapshot\|notify\|none), payload | `JobEngine.set` — chained exact re-arm, survives reboot (BootReceiver.rearmAll) |
| `jobs_list` | Active jobs with next fire time + run counters. | — | `JobEngine.listJson` |
| `jobs_run_now` | Execute a job immediately (test). | id | `JobEngine.runNow` |
| `jobs_cancel` | Cancel a job. | id | `JobEngine.cancel` |
| `jobs_results` | Completed-run queue — "task complete, take the data": artifact paths + summaries. | limit? | `JobEngine.results` |
| `screentime_snapshot` | Aggregate per-app foreground time (N days) into the persistent archive zip. | days? | `ScreenTimeArchivist.snapshot` — PACKAGE_USAGE_STATS |
| `screentime_latest` | Most recent snapshot JSON. | — | `ScreenTimeArchivist.latest` |
| `screentime_archive_info` | Archive zip path/size + usage-access state. | — | `ScreenTimeArchivist.archiveInfo` |
| `screentime_request_access` | Open Settings › Usage access. | — | `ScreenTimeArchivist.requestAccess` |

Why the archivist exists: Android silently drops usage history after ~10 days — the snapshot job (e.g. daily 23:50) preserves "proper screen time" in dated JSONs packed into `filesDir/screentime/screentime-archive.zip`; the agent pulls the zip over the bridge whenever it reconnects.

## 17. Health Connect, hardware sensors, wallpaper (5 tools)

| Name | Description | Params | Kotlin API |
|---|---|---|---|
| `health_status` | Report the Health Connect tier: which android.permission.health.* READ/WRITE grants are allowed (26 declared: body temperature, heart rate, resting HR, sleep, exercise, nutrition, weight, height, blood pressure, glucose, SpO2, respiratory rate, distance, calories ×2, floors, speed, VO2max, hydration + 5 WRITE). | — | `HealthBridge.status` — PackageManager.checkPermission |
| `health_request_access` | Open Health Connect › App permissions (grant flow for the health.* tier). | — | `HealthBridge.requestAccess` — MANAGE_HEALTH_PERMISSIONS intent |
| `sensors_list` | Health-relevant hardware sensors present on this device + vendor/resolution metadata. | — | `SensorBridge.list` — BODY_SENSORS / HIGH_SAMPLING_RATE_SENSORS |
| `sensors_read` | One-shot sample of every available sensor in the set (500–5000 ms window). Absent sensors reported honestly. | timeout_ms? | `SensorBridge.read` |
| `wallpaper_set` | Set an image (absolute path or content:// URI) as system/lock wallpaper. | path, target(system\|lock\|both) | `WallpaperTools.set` — SET_WALLPAPER (WallpaperManager) |

Health tier notes: health.* permissions are granted through the **Health Connect permission UI** (Android 14+ system; or the Health Connect app on older versions) — `health_request_access` deep-links it; `adb shell pm grant` also works where the platform allows. The ⚠️ Android 16 medical-records tier is intentionally NOT declared (restricted category). Sensors: heart-rate / ambient-temperature hardware presence is device-dependent — the tools report what exists, never fake values.

## 18. Example curl sessions

### Session A — discovery + status reads

```bash
# A1. initialize
curl -s -X POST http://127.0.0.1:8788/mcp -H 'Content-Type: application/json' -d '{
  "jsonrpc":"2.0","id":1,"method":"initialize",
  "params":{"protocolVersion":"2025-06-18","capabilities":{},
            "clientInfo":{"name":"curl","version":"8"}}}'
# → {"jsonrpc":"2.0","id":1,"result":{"protocolVersion":"2025-06-18",
#    "capabilities":{"tools":{"listChanged":false}},
#    "serverInfo":{"name":"omnicompanion","version":"6.2.0"},
#    "instructions":"80 device tools ready. Call bridge_info for endpoints."}}

# A2. notifications/initialized — stateless server: 202, ignored
curl -s -o /dev/null -w '%{http_code}\n' -X POST http://127.0.0.1:8788/mcp \
  -H 'Content-Type: application/json' \
  -d '{"jsonrpc":"2.0","method":"notifications/initialized"}'
# → 202

# A3. tools/list — extract the 80 names
curl -s -X POST http://127.0.0.1:8788/mcp -H 'Content-Type: application/json' \
  -d '{"jsonrpc":"2.0","id":2,"method":"tools/list"}' | jq -r '.result.tools[].name'
# → device_status … wallpaper_set   (80 names, doc order)

# A4. read battery
curl -s -X POST http://127.0.0.1:8788/mcp -H 'Content-Type: application/json' -d '{
  "jsonrpc":"2.0","id":3,"method":"tools/call",
  "params":{"name":"battery_status","arguments":{}}}'
# → {"jsonrpc":"2.0","id":3,"result":{"content":[{"type":"text",
#    "text":"{\"level\":82,\"charging\":false,\"temperature\":29.4}"}],"isError":false}}
```

### Session B — screenshot with inline image + files

```bash
# B1. capture screen as WebP, embed image content block
curl -s -X POST http://127.0.0.1:8788/mcp -H 'Content-Type: application/json' -d '{
  "jsonrpc":"2.0","id":10,"method":"tools/call",
  "params":{"name":"screenshot_capture",
            "arguments":{"format":"webp","quality":85,"include_image":true}}}'
# → {"jsonrpc":"2.0","id":10,"result":{"content":[
#    {"type":"text","text":"saved: /storage/emulated/0/Pictures/OmniCompanion/shot_20250618-101530.webp (1080x2400, 96122 bytes)"},
#    {"type":"image","data":"UklGRm4A…<base64>","mimeType":"image/webp"}],
#    "isError":false}}

# B2. read a config file at an absolute path
curl -s -X POST http://127.0.0.1:8788/mcp -H 'Content-Type: application/json' -d '{
  "jsonrpc":"2.0","id":11,"method":"tools/call",
  "params":{"name":"files_read",
            "arguments":{"path":"/storage/emulated/0/omni/config.toml"}}}'
# → {"jsonrpc":"2.0","id":11,"result":{"content":[{"type":"text",
#    "text":"[relay]\ntier1 = \"lan\"\ntier2 = \"cloud\""}],"isError":false}}
```

### Session C — privileged action, schema error, tool error, destructive

```bash
# C1. privileged read via Shizuku (uid 2000)
curl -s -X POST http://127.0.0.1:8788/mcp -H 'Content-Type: application/json' -d '{
  "jsonrpc":"2.0","id":20,"method":"tools/call",
  "params":{"name":"shell_exec","arguments":{"command":"wm size"}}}'
# → {"jsonrpc":"2.0","id":20,"result":{"content":[{"type":"text",
#    "text":"stdout:\nPhysical size: 1080x2400\n\nstderr:\n(empty)\nexit: 0"}],"isError":false}}

# C2. destructive: dismiss every notification
curl -s -X POST http://127.0.0.1:8788/mcp -H 'Content-Type: application/json' -d '{
  "jsonrpc":"2.0","id":21,"method":"tools/call",
  "params":{"name":"notifications_clear_all","arguments":{}}}'
# → {"jsonrpc":"2.0","id":21,"result":{"content":[{"type":"text",
#    "text":"dismissed 23 notifications"}],"isError":false}}

# C3. params violate inputSchema → JSON-RPC error (NOT isError:true)
curl -s -X POST http://127.0.0.1:8788/mcp -H 'Content-Type: application/json' -d '{
  "jsonrpc":"2.0","id":22,"method":"tools/call",
  "params":{"name":"input_tap","arguments":{"x":540}}}'
# → {"jsonrpc":"2.0","id":22,"error":{"code":-32602,
#    "message":"invalid params: missing required property 'y'"}}

# C4. runtime tool failure → isError:true
curl -s -X POST http://127.0.0.1:8788/mcp -H 'Content-Type: application/json' -d '{
  "jsonrpc":"2.0","id":23,"method":"tools/call",
  "params":{"name":"input_tap","arguments":{"x":540,"y":1200}}}'
# → {"jsonrpc":"2.0","id":23,"result":{"content":[{"type":"text",
#    "text":"ERROR: automation accessibility service not connected"}],"isError":true}}

# C5. destructive: reboot (ack arrives before the device drops)
curl -s -X POST http://127.0.0.1:8788/mcp -H 'Content-Type: application/json' -d '{
  "jsonrpc":"2.0","id":24,"method":"tools/call",
  "params":{"name":"reboot","arguments":{"mode":"normal"}}}'
# → {"jsonrpc":"2.0","id":24,"result":{"content":[{"type":"text",
#    "text":"reboot issued (mode: normal)"}],"isError":false}}
```

## 19. Implementation notes

1. **v6 additions flagged above**: `notifications_dismiss`/`notifications_clear_all` (`cancelNotification(key)` + `cancelAllNotifications()`), `input_text` (ACTION_SET_TEXT), `ScreenshotManager.captureToFile(ctx, format)`.
2. **Shizuku preflight**: every tool routed through `ShizukuBridge` checks binder liveness first; on failure return the §2.4 envelope, never a raw stack (`-32603` only for truly unexpected exceptions).
3. **`shell_exec` semantics**: non-zero exit codes are valid results (data); only transport-level failures (binder dead, timeout) are `isError:true`.
4. **SuperGrant is async**: `permissions_grant_all` returns the submitted-batch summary immediately; per-permission completion events are appended to `AppLogEngine` and visible via `logs_recent`.
5. **`screen_lock` order**: `lockNow()` when admin active; else Shizuku `input keyevent 26` fallback.
6. **Termux intent extras**: `RUN_COMMAND_PATH`, `RUN_COMMAND_ARGUMENTS`, `RUN_COMMAND_WORKDIR`, `RUN_COMMAND_BACKGROUND=true`; requires `com.termux.permission.RUN_COMMAND` granted to OmniCompanion.
7. **Screenshot file location**: pick one root in implementation (e.g. `/storage/emulated/0/Pictures/OmniCompanion/`) and keep it stable — the text block MUST contain the absolute saved path; `include_image` appends the base64 `image` block with standard padding and matching mimeType.
8. **Deterministic catalog**: `tools/list` order follows this document (§3→§14); tests may pin against it.

## 20. Counts

| Category | Tools | Names |
|---|---|---|
| device | 7 | device_status, device_info, battery_status, screen_state, screen_lock, screen_wake, reboot |
| apps | 3 | apps_list, app_launch, app_info |
| notifications | 3 | notifications_list, notifications_dismiss, notifications_clear_all |
| torch | 3 | torch_on, torch_off, torch_toggle |
| screenshot | 1 | screenshot_capture |
| files | 4 | files_list, files_read, files_write, files_delete |
| clipboard | 2 | clipboard_get, clipboard_set |
| IME & input | 8 | ime_enable, ime_type, input_tap, input_long_press, input_swipe, input_key, input_text, input_scroll |
| media | 5 | volume_set, volume_get, media_key, tts_speak, vibrate |
| shell | 5 | shell_exec, termux_run, settings_get, settings_put, logcat_tail |
| security | 4 | permissions_status, permissions_grant_all, device_admin_status, device_admin_activate |
| services | 8 | accessibility_status, notification_listener_status, termux_bridge_status, gateway_status, local_llm_status, local_llm_prompt, logs_recent, bridge_info |
| alarm & DND | 12 | alarm_set, alarm_timer_set, alarm_routine_set, alarm_snooze, alarm_stop, alarm_cancel, alarm_list, alarm_set_in_clock_app, alarm_request_exact_access, dnd_set, dnd_status, dnd_request_access |
| notify · jobs · screentime | 10 | notify_send, jobs_set, jobs_list, jobs_run_now, jobs_cancel, jobs_results, screentime_snapshot, screentime_latest, screentime_archive_info, screentime_request_access |
| health · sensors · wallpaper | 5 | health_status, health_request_access, sensors_list, sensors_read, wallpaper_set |
| **Total** | **80** | RO: 32 · D (destructive): 10 · no-hint (write): 38 |

**Destructive set (10):** reboot, notifications_dismiss, notifications_clear_all, files_delete, shell_exec, settings_put, permissions_grant_all, device_admin_activate, alarm_cancel, jobs_cancel.
**ReadOnly set (32):** (+ alarm_list, dnd_status, jobs_list, jobs_results, screentime_latest, screentime_archive_info, health_status, sensors_list, sensors_read) device_status, device_info, battery_status, screen_state, apps_list, app_info, notifications_list, screenshot_capture, files_list, files_read, clipboard_get, volume_get, settings_get, logcat_tail, permissions_status, device_admin_status, accessibility_status, notification_listener_status, termux_bridge_status, gateway_status, local_llm_status, logs_recent, bridge_info.

*End of contract — 80 tools / 15 categories / 1 endpoint `POST /mcp` / protocol 2025-06-18 (v6.5.0).*
