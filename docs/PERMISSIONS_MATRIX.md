# OmniCompanion v6.5.0 — Complete A→Z Permission Declaration & Grant Matrix (DEFINITIVE)

Package: `com.personal.omnicompanion` · minSdk 28 · targetSdk 35
Manifest root requires BOTH namespaces: `xmlns:android="http://schemas.android.com/apk/res/android"` and `xmlns:tools="http://schemas.android.com/tools"`.

**v6.4 "Full Authority" edition counts: 195 unique `android.permission.*` declarations (123 `<uses-permission>` lines including the Shizuku/Termux bridges) · 14 optional hardware features · ~36 runtime-requestable dialogs (API-35 device) · 22 special-access grants.**

The armory layers, from user-facing to kernel:

| Tier | Section | Grant path |
|---|---|---|
| §A | Runtime dialogs (dangerous) | the app asks, the user taps "Allow" |
| §B | Normal (install-time) | granted silently at install |
| §C | Special app access | per-toggle Settings screens — the exact rows in the user's Vivo "Special app access" screenshots |
| §D | Foreground-service types | all 13 declared; granted at install, enforced per-use |
| §E | Privileged shell tier | `pm grant` / `appops set` via Shizuku (ADB uid) — one-tap SuperGrant |
| §F | Signature tier (system-only) | declared; effective only when the device is rooted (root manager `pm grant`, or platform signature) |
| §G | Query visibility + Vivo bridges | package visibility, Shizuku, Termux, Vivo iManager deep-links |
| — | Kernel / capability tier | NOT a manifest surface — reached at runtime via the Shizuku privileged shell and Termux `su` (`CAP_*`, `setprop`, `sysctl`, direct device nodes) |

Honest limits, stated up front: Android will never hand a third-party APK the platform-signature tier by declaration alone; declaring them keeps the request on record and SuperGrant still wins every shell-grantable one. OEM-internal permissions (Vivo's own `com.vivo.*` spaces) are unpublished and non-grantable — the autostart path is the published one (boot receiver + iManager whitelist screen), which the app deep-links.

## 1. v6.4 MANIFEST — full 123-line `<uses-permission>` set

See `app/src/main/AndroidManifest.xml` (the authoritative, commented source, §A–§G sections in-file). Group summary:

- §A Location & motion: 7 · Camera/audio/sensors: 6 · Media & storage: 8 · Nearby devices: 7 · Telephony/SMS: 14 · Contacts/accounts/calendar: 5 · Notifications: 1
- §B Connectivity & system normals: 22
- §C Special app access: 13 (incl. `MANAGE_MEDIA`, `USE_FULL_SCREEN_INTENT`, `SCHEDULE_EXACT_ALARM`/`USE_EXACT_ALARM`, `REQUEST_INSTALL_PACKAGES`, `REQUEST_DELETE_PACKAGES`, `SMS_FINANCIAL_TRANSACTIONS`)
- §D Foreground-service: 15 (`FOREGROUND_SERVICE` + all 13 type permissions + `RUN_IN_BACKGROUND`/`RUN_ANY_IN_BACKGROUND`/`TURN_SCREEN_ON`)
- §E Privileged shell tier: 15 (`WRITE_SECURE_SETTINGS`, `READ_LOGS`, `DUMP`, `BATTERY_STATS`, `SET_TIME`, `SET_TIME_ZONE`, `REBOOT`, `CHANGE_CONFIGURATION`, `FORCE_STOP_PACKAGES`, `EXPAND_STATUS_BAR`, `START_ACTIVITIES_FROM_BACKGROUND`, `START_FOREGROUND_SERVICES_FROM_BACKGROUND`, `CAPTURE_AUDIO_OUTPUT`, `MODIFY_PHONE_STATE`, `WRITE_APN_SETTINGS`)
- §F Signature tier: 6 (`READ_FRAME_BUFFER`, `MOUNT_UNMOUNT_FILESYSTEMS`, `BLUETOOTH_PRIVILEGED`, `READ_PRIVILEGED_PHONE_STATE`, `ACCESS_CHECKIN_PROPERTIES`, `FACTORY_RESET`)
- §G Bridges: `moe.shizuku.manager.permission.API_V23` + `com.termux.permission.RUN_COMMAND`
- Hardware features (all `required="false"`): camera(+autofocus+flash), microphone, location(+gps), bluetooth_le, telephony, ir, uwb, nfc, compass, accelerometer, touchscreen

Components: the 4-tab MainActivity now declares `android:supportsPictureInPicture="true"` (the "Picture-in-picture" special-access row) and a NEW minimal `VrModeListenerService` (BIND_VR_SERVICE) makes the app listable under "VR helper services" — both toggles appear on the user's Vivo screenshots.

## 2. Runtime-requestable batch (~36 dialogs on API 35)

`PermissionRegistry.runtimeBatch` — full list with API guards in source. On a current Vivo (Android 13–15) the batch covers: location (fine/coarse/background), camera, microphone, body sensors (+background), activity recognition, phone state/numbers, call/answer/voicemail/SIP/outgoing-calls, call-log read+write, contacts read+write, accounts, SMS read/send/receive + MMS + WAP-push, calendar read+write, media images/video/audio + visual-user-selected, legacy external storage (≤32), BT scan/connect/advertise + legacy BT/admin (≤30), UWB, nearby-Wi-Fi, notifications (33+).

`PermissionManager.requestRuntimeBatch` still splits the main dialog from the `ACCESS_BACKGROUND_LOCATION` follow-up (the v4.0 split contract).

## 3. Special-access grants — the full 21 rows

`PermissionRegistry.specialAccessItems` — live detector + launchable intent per row:

| # | id | Label | Detector | Manual screen |
|---|---|---|---|---|
| 1 | notifications | Notification Listener | `enabled_notification_listeners` contains the service | Listener settings |
| 2 | accessibility | Accessibility Service | secure settings + master switch | Accessibility settings |
| 3 | ime | Input Method (IME) | `default_input_method` contains package | IME settings |
| 4 | admin | Device Admin | `isAdminActive` | DPM activation |
| 5 | storage | All-Files Access | `isExternalStorageManager` | Vivo-safe 3-stage request |
| 6 | overlay | Display Over Other Apps | `canDrawOverlays` | Overlay screen |
| 7 | settings | Write Settings | `Settings.System.canWrite` | Write-settings screen |
| 8 | usage | Usage Stats Access | AppOps GET_USAGE_STATS | Usage-access screen |
| 9 | alarms | Exact Alarms | `canScheduleExactAlarms` | Alarm screen |
| 10 | battery | Battery Optimization Exempt | `isIgnoringBatteryOptimizations` | Exemption screen |
| 11 | dnd | Do Not Disturb Access | `isNotificationPolicyAccessGranted` | Policy screen |
| 12 | media | Media Management | AppOps `android:manage_media` | `ACTION_REQUEST_MANAGE_MEDIA` |
| 13 | fullscreen | Full Screen Notifications | `canUseFullScreenIntent()` (35) / permission check | `ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT` |
| 14 | install | Install Unknown Apps | `canRequestPackageInstalls()` | `ACTION_MANAGE_UNKNOWN_APP_SOURCES` |
| 15 | premiumsms | Premium SMS Access | SEND_SMS runtime grant (proxy) | app details |
| 16 | data | Unrestricted Data | AppOps `android:run_in_background` | `ACTION_IGNORE_BACKGROUND_DATA_RESTRICTIONS_SETTINGS` |
| 17 | wifi | Wi-Fi Control | AppOps `android:change_wifi_state` ∪ `android:wifi_change` | Wi-Fi settings |
| 18 | screenon | Turn Screen On | AppOps `android:turn_screen_on` | app details |
| 19 | autostart | Autostart (Vivo) | not detectable without root — always offered | iManager BgStartUpManagerActivity deep-link |
| 20 | vr | VR Helper Services | `enabled_vr_listeners` contains the new service | `ACTION_VR_LISTENER_SETTINGS` |
| 21 | pip | Picture-in-Picture | declared on the activity | app details |

AppOps detectors use the raw-string `checkOpNoThrow` — unknown op ids on an OEM build return MODE_ERRORED and degrade to "open the screen" instead of crashing.

## 4. SuperGrant — the one-tap privileged pass (Shizuku required)

1. **pm-grant loop** — every declared dangerous permission **plus 14 shell-grantable extras**: WRITE_SETTINGS, WRITE_SECURE_SETTINGS, READ_LOGS, DUMP, BATTERY_STATS, SET_TIME, SET_TIME_ZONE, REBOOT, CHANGE_CONFIGURATION, FORCE_STOP_PACKAGES, USE_FULL_SCREEN_INTENT, MANAGE_MEDIA, SMS_FINANCIAL_TRANSACTIONS, MODIFY_PHONE_STATE.
2. **Special commands** — the v6.3 eleven (listener/a11y/ime/dpm/appops/dumpsys/settings-put) **plus 12 new**: MANAGE_MEDIA, USE_FULL_SCREEN_INTENT, REQUEST_INSTALL_PACKAGES, RUN_IN_BACKGROUND, RUN_ANY_IN_BACKGROUND, TURN_SCREEN_ON, CHANGE_WIFI_STATE + WIFI_CHANGE (both spellings), VR listener registration, SEND_SMS appop.
3. Failures are tolerated and logged per command; the pass ends with the recomputed X/Y score over the runtime batch + all 22 special rows.

## 5. Kernel / build tier (not manifest surface — runtime bridges)

- **Shizuku (ADB uid)**: `pm`, `appops`, `settings`, `dumpsys`, `cmd` — the practical "root-adjacent" tier.
- **Termux + `su` (rooted)**: full kernel capabilities — `CAP_*`, `setprop ro.*`, `sysctl`, `/dev` device nodes, partition mounts.
- Reached via the MCP tools `shizuku_exec` and `termux_run` (port 8788) — see docs/MCP_TOOLS.md.

## 6. Why some rows say "Open" instead of "Grant"

Special-access toggles with no public Settings action (Premium SMS, Turn Screen On, Autostart on Vivo) deep-link to the nearest reachable screen; their grant state is either approximated (Premium SMS via SEND_SMS) or not observable (Autostart) without root. Every row still shows in the A→Z list with an honest live badge.

## v6.5.0 additions

| Tier | Count | Names |
|---|---|---|
| Health Connect (health.*) | 26 | READ_STEPS/WRITE, READ_HEART_RATE, READ_RESTING_HEART_RATE, READ_SLEEP, READ_EXERCISE/WRITE, READ_NUTRITION/WRITE, READ_WEIGHT/WRITE, READ_HEIGHT/WRITE, READ_BODY_TEMPERATURE, READ_BLOOD_PRESSURE, READ_BLOOD_GLUCOSE, READ_OXYGEN_SATURATION, READ_RESPIRATORY_RATE, READ_DISTANCE, READ_ACTIVE/TOTAL_CALORIES_BURNED, READ_FLOORS_CLIMBED, READ_SPEED, READ_VO2_MAX, READ_HYDRATION — grants via the Health Connect UI |
| Backup completions (user's A→Z table) | 47 | ACCESS_MEDIA_LOCATION, LOCATION_HARDWARE/BYPASS, CAPTURE_VIDEO/MEDIA_OUTPUT, GET_ACCOUNTS_PRIVILEGED, AUTHENTICATE/MANAGE_ACCOUNTS, READ/WRITE_SYNC_SETTINGS, ACCEPT_HANDOVER, MANAGE_ONGOING_CALLS, NFC_TRANSACTION_EVENT, BIND_CONDITION_PROVIDER_SERVICE, RECEIVE_SENSITIVE_NOTIFICATIONS, POST_PROMOTED_NOTIFICATIONS, WRITE_MEDIA_STORAGE, MOUNT_FORMAT_FILESYSTEMS, HIDE_OVERLAY_WINDOWS, STATUS_BAR, DISABLE_KEYGUARD, DETECT_SCREEN_CAPTURE/RECORDING, ACCESS_SURFACE_FLINGER, INJECT_EVENTS, DEVICE_POWER, INSTALL/DELETE_PACKAGES, GET/REAL_GET_TASKS, RESTART_PACKAGES, CLEAR_APP_CACHE, GET_PACKAGE_SIZE, MANAGE_FINGERPRINT, BIND_AUTOFILL_SERVICE, INTERACT_ACROSS_USERS/_ACROSS_PROFILES, MANAGE/CREATE_USERS, MANAGE_PROFILE_AND_DEVICE_OWNERS, TETHER_PRIVILEGED, BIND_VPN_SERVICE, CONNECTIVITY_INTERNAL, MANAGE_USB, HDMI_CEC, CAMERA_SEND_SYSTEM_EVENTS, LOCAL_NETWORK — **declared for completeness; sig|priv tiers inert without platform signature/root** |
| New special-access row | 1 | Health Connect (row 22; grant = any health.READ_* allowed) |

⚠️ Android 16 medical-records tier intentionally not declared (restricted category).
