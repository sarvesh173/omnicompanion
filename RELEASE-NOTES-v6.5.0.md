# OmniCompanion v6.5.0 — "Time, Health & Automation" Release Notes

**versionCode 20 · signed with the constant v620 key (cert SHA-256 2e23c653…) — installs directly over v6.2.0 / v6.3.0 / v6.4.0.**

## What's new (all feature-tied)

### 1. Alarm suite (10 tools) — custom sound included
`alarm_set` (at/in_minutes/hour+minutes), `alarm_timer_set`, `alarm_routine_set` (per-weekday), `alarm_snooze` (+N min, default per-alarm), `alarm_stop`, `alarm_cancel`, `alarm_list`, `alarm_set_in_clock_app`, `alarm_request_exact_access`, plus the ring engine: MediaPlayer with USAGE_ALARM looping your own song (`file:` spec serves files from `filesDir/alarms` via FileProvider), vibration waveform, PARTIAL_WAKE_LOCK ≤10 min, full-screen-intent banner with Stop/Snooze, `AlarmRingActivity` (showWhenLocked + turnScreenOn). Chained exact re-arm — no drift; `BootReceiver` re-arms after reboot.

### 2. Do Not Disturb (3 tools)
`dnd_set` (none/priority/alarms/all), `dnd_status`, `dnd_request_access` — ACCESS_NOTIFICATION_POLICY special-app-access flow; UNKNOWN-filter workaround included.

### 3. Agent notifications (1 tool)
`notify_send` — "Hey, this is the time." banner to the user, big_text style supported.

### 4. MCP automation jobs — "cron for the phone" (6 tools)
`jobs_set` ({every_minutes} or {daily:[h,m]} × action), `jobs_list`, `jobs_run_now`, `jobs_cancel`, `jobs_results` — the completed-run queue ("task complete, take the data") with artifact paths. Chained exact scheduling, survives reboot, transparent on-device notifications.

### 5. Screen-time archivist (4 tools)
`screentime_snapshot`, `screentime_latest`, `screentime_archive_info`, `screentime_request_access` — protects per-app foreground history Android auto-deletes after ~10 days: dated JSONs packed into `screentime-archive.zip` the agent pulls over the bridge.

### 6. Health Connect + sensors + wallpaper (5 tools) — v6.5.0 round 2
`health_status`, `health_request_access` — 26 `android.permission.health.*` declared (body temperature, heart rate + resting, sleep, exercise, nutrition, weight, height, blood pressure, glucose, SpO2, respiratory rate, distance, calories ×2, floors, speed, VO2max, hydration + 5 WRITE). Grants flow through the Health Connect UI.
`sensors_list`, `sensors_read` — hardware heart-rate/ambient-temperature/etc. sensors, honestly reported when absent.
`wallpaper_set` — system/lock wallpaper from any image the app can read.

### 7. LIVE permission refresh (UI fix)
The permissions tab now re-probes the full inventory every 3 s while resumed + on every tab entry — grants pushed from the agent side (`pm grant` / appops / SuperGrant) appear within seconds; badges pop on their own. No more "reload nahi hota".

### 8. Permission envelope: 123 → 196 declared
+26 Health Connect tier · +47 backup-tier completions from the A→Z reference table (GET_ACCOUNTS_PRIVILEGED, INSTALL/DELETE_PACKAGES, MANAGE_USERS, INJECT_EVENTS, ACCESS_SURFACE_FLINGER, STATUS_BAR, DEVICE_POWER, TETHER_PRIVILEGED, BIND_VPN_SERVICE, MANAGE_USB, HDMI_CEC, BLUETOOTH_PRIVILEGED, CAMERA_SEND_SYSTEM_EVENTS, DETECT_SCREEN_CAPTURE/RECORDING, HIDE_OVERLAY_WINDOWS, LOCAL_NETWORK …). **Declared ≠ granted** — signature|privileged tiers stay inert without platform signature/root; detection remains honest. Special-access rows: 21 → 22 (+ Health Connect).

## Catalog: 53 → 80 tools (12 → 15 categories)
MCP_TOOLS.md §15 alarm/DND (12) · §16 notify/jobs/screentime (10) · §17 health/sensors/wallpaper (5). `tools/list`, docs and this kit are all synced — the exact tool-count check is `api/mcp-info` → `"toolCount":80`.

## Honest limits
- ⚠️ Android 16 medical-records health tier **not** declared (restricted category).
- Health *data* readers (steps/HR series from Health Connect) need the connect-client SDK — the v6.5 tier exposes status + grant flow + hardware sensors; series readers are the natural v6.6 follow-up.
- Runtime untested on a physical device (no adb in the sandbox): compile + apksigner + aapt + dex-string verified.
