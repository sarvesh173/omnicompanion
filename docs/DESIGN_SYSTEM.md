# OmniCompanion v6.4 — OmniInstrument Design System

> **Version** v5 (v6.4.0 "Full Authority" — OmniInstrument + v2 icon grammar) · **Stack** Kotlin 2.0.21 · Compose BOM 2024.10.01 (material3 1.3.1) · minSdk 28 · compileSdk 35 · dark-only · **zero new dependencies**.
> Normative single source of truth. Feature code references `object M3Expressive` (surface/type/shape/metric tokens), `GlassMotion` (motion tokens) and `ui/OmniIcons.kt` (the 34-glyph icon set) — no hardcoded token values in components. `Constants.APP_VERSION = "6.4.0"`.
> Lineage: v6.1 "Liquid Glass × M3 Expressive" (v2, historical) → v6.2 "OmniMotion" (v3, historical) → v6.3 **"OmniInstrument"** (v4, current). Migration map in §11.

## 1 · Philosophy — a precision instrument, not a landing page

OmniCompanion is a device control deck. The UI is the front panel of hardware — dials, readouts, status lamps — not a marketing page that happens to run on a phone. That frame of reference produces every rule below, and it is also the line that separates this system from the mass-produced "AI slop" visual dialect (indigo→cyan gradients, glass panels, neon glow, blob radii, overshoot springs — every one of which v6.2 OmniMotion still carried; audit in §10).

The identity is the app's OWN — not Apple (retired with v6.1 Liquid Glass), not Material-default, and as of v6.3 not even gradient-brand (retired with v6.2 OmniMotion). The reference lineage is professional instrumentation, each point verified against production sources this cycle: **Teenage Engineering / Braun** hardware (one signal color, caps micro-labels, detent press feel), **Linear** and **Vercel Geist** (accent austerity, white-slab CTA, hairlines instead of shadows), **Nothing OS** (monochrome-first, mono-caps labels), **IBM Carbon** (the verified gray ladder and the productive-motion scale). Full receipts in §12.

**The instrument creed — ten principles:**

1. **Pure neutral graphite.** Every surface satisfies R = G = B exactly (zero blue cast — the v6.2 `#0A0D13` family is banned). Hierarchy comes from fill-step, hairlines and type — never from tint or shadow.
2. **One accent, and it means state.** Instrument Orange `#FF5C00` marks live/selected/armed — interactive chrome only (active tab, selected toggle, focus ring, flat progress fill). It never decorates, it never becomes a status color, and it stays under 5% of pixels per screen. *(VLM reference audit: instrument hardware confines accent to tiny functional zones; slop douses the whole canvas.)*
3. **The primary action is a white slab.** `#EEEEEE` fill + `#111111` text. On graphite, black-on-white is the strongest affordance — the CTA is white, not orange. This is the app's signature move (Vercel/Nothing hybrid; TE label style on-accent).
4. **Hairlines, not shadows or glow.** 1dp `white@10%` edges; separation by lightness step, not blur. Shadows: black only, rare (dialogs/menus). No colored shadows, no glow, no gradient strokes — ever.
5. **Type carries hierarchy.** 20sp Medium headers stop shouting; ALL-CAPS 12sp `+1.0sp`-tracked section labels are the instrument voice; monospace 13sp for every device value (the readout texture); tabular figures on the big metric. Weight discipline: w700 is reserved for the hero metric; the rest is w500/w400.
6. **Radii encode containment.** Controls 6dp, containers 8dp, overlays 12dp (hard ceiling), chips 4dp. Never more than two radii in one view; no pills except status badges. 18–26dp blobs are a slop tell.
7. **Motion is precise, never bouncy.** IBM Carbon productive curves; 70/110/150/240ms durations; springs only critically damped (dampingRatio = 1). Overshoot and bounce are banned.
8. **Color maps to function.** Status colors own dots and badges; the accent owns selection; white owns action. Warning stays golden `#FFC53D` (not orange) so status hues stay ≥30° from `#FF5C00`.
9. **Every pixel is data, affordance or structure.** No background meshes, blooms or sparkles (the v6.2 Aurora blooms are deleted). Grayscale-first: when in doubt, don't add color — add alignment.
10. **The v6.2 guarantees are kept.** 48dp touch targets; text labels never replaced by icons (icon-only buttons carry `contentDescription`); reduced motion honored (animator scale 0 → static dot + instant feedback); **instant press feedback visible even at animator-scale 0**; Motion Doctor; haptic ticks on selection.

## 2 · Surfaces — the pure-neutral graphite ladder

Every neutral is exactly R=G=B (Radix Colors dark **gray** scale, machine-verified [V] — not the blue-cast `#0A0D13/#151A23/#1A2130/#202839` ladder where B exceeds R by 3–9 points).

| Token (`M3Expressive`) | Compose value | Hex | Role |
|---|---|---|---|
| `CanvasBg` | `Color(0xFF111111)` | #111111 | Screen background — Radix gray-1. Deep enough for OLED pop, shallow enough that 1dp hairlines survive. Not #000 (smear + kills 10% white hairlines). |
| `SurfaceCard` | `Color(0xFF191919)` | #191919 | Default plate — Radix gray-2. "Plate on bench": one luminance step over canvas, reads without any shadow. |
| `SurfaceCardElevated` | `Color(0xFF222222)` | #222222 | Radix gray-3. Icon boxes, elevated controls. Only layer allowed scrim + (rare, black) shadow: menus, dialogs, sheets, FAB. |
| `SurfaceContainerHighest` (chrome) | `Color(0xFF0C0C0C)` | #0C0C0C | Nav rail, dock, floating action dock. One custom step **below** canvas so navigation recedes; separated from content by hairline, not fill (Linear/Nothing treat chrome at-or-below canvas). |
| `ButtonBgGhost` / `ChipMonoBg` / `GlassTint` | `Color(0xFF191919)` | #191919 | Ghost-button fill, mono chip fill, solid panel plate. |
| `GlassTintFallback` | `Color(0xFF222222)` | #222222 | Fallback plate step. |
| `BorderSubtle` | `Color(0x1AFFFFFF)` | white@10% | **The hairline** — 1dp resting edge; replaces every gradient rim (renders ≈#292929 on canvas, ≈#303030 on surface). |
| `Divider` | `Color(0x0FFFFFFF)` | white@6% | 1dp list separators — whisper-quiet. |
| `BorderStrong` | `Color(0x33FFFFFF)` | white@20% | 1dp hover/focus container edge; ring on the live Torch control. |
| `TextPrimary` | `Color(0xFFEEEEEE)` | #EEEEEE | Primary text (Radix gray-12) **and** the white-slab CTA fill. Near-white, never #FFF (halation on OLED). |
| `TextSecondary` | `Color(0xFFB4B4B4)` | #B4B4B4 | Radix gray-11; ≈9.9:1 on canvas (AA/AAA). Labels, body, section labels. |
| `TextTertiary` | `Color(0xFF7B7B7B)` | #7B7B7B | Radix gray-10; ≈4.5:1. Disabled/placeholder only — never meaningful info. |
| `GlassSheen*` | `0` | — | Sheen stays zero (specular is banned). |

**Doctrine:** hierarchy = fill-step (canvas → surface → elevated) + 1dp hairlines + type. No shadows on static cards. No tints on surfaces. No gradient fills anywhere — `GlassHairlineBrush` and `OmniSignalBrush` are deleted (§11). `AuroraBackground` is a flat `CanvasBg` fill, nothing else. Optional warmth note: if graphite ever feels clinical, +1 R per step (→ #111110…) — warm, never cool.

**MaterialTheme wiring (`OmniTheme`):** `darkColorScheme(background=CanvasBg, surface=SurfaceCard, surfaceContainer=SurfaceCardElevated, surfaceContainerHighest=chrome, primary=accent, onPrimary=OnAccent, …)`; `MaterialTheme(shapes=…)` extraSmall 4 / small 6 / medium 8 / large 12. **No dynamicColorScheme / Monet** — Android 12+ wallpaper tinting would blue-cast the graphite and re-import the "AI look". (Verify absent; never add.)

## 3 · Accent & status — Instrument Orange + dark-tuned semantics

The accent is `#FF5C00` (hue ≈ 21°): the hardware-instrument lineage color (Braun power switches, TE accents, aviation marking orange). Maximally far from the AI indigo/violet/cyan band (210–300°) and from green (140°). Contrast on #111111 ≈ 6.1:1 — AA even as text. On-accent text is black #111111 (6.1:1 ✓; white fails at 2.9:1 ✗).

| Token (`M3Expressive`) | Compose value | Hex / alpha | Role |
|---|---|---|---|
| `SignalIndigo` (name kept) | `Color(0xFFFF5C00)` | #FF5C00 | **Accent base** — active tab underline (2dp, 40% of header), selected toggle, focus rings, flat progress fill, Torch-ON fill. |
| `SignalCyan` (name kept) | `Color(0xFFFFA057)` | #FFA057 | **Text-safe accent** (Radix orange-11) — small accent text / 1dp marks on dark (≈10:1). |
| `OnAccent` | `Color(0xFF111111)` | #111111 | Text/icons ON accent fills (and on the white slab). |
| `AccentGhost` | `Color(0x1AFF5C00)` | #FF5C00 @10% | Selected-container tint (renders ≈#2A170F on #111111 — warm selected-row wash). |
| Legacy aliases `AuroraIndigo` / `AuroraTeal` / `GlowCool` / `BrandIndigo` | re-pointed | — | Same two values as `SignalIndigo`/`SignalCyan` (kept so the whole tree restyles from one file). |
| Primary CTA fill | `TextPrimary` | #EEEEEE | **White slab** — `GhostButton(emphasis = true)`: #EEEEEE fill + #111111 label. |

| Status token | Value | Source |
|---|---|---|
| `StatusActive` | `Color(0xFF46A758)` #46A758 | Radix grass-9 dark — tuned *for* dark backgrounds |
| `StatusWarning` | `Color(0xFFFFC53D)` #FFC53D | Radix amber-9 dark — deliberately **golden**, not orange (hue-distinct from #FF5C00 by ≥30°) |
| `StatusError` | `Color(0xFFE5484D)` #E5484D | Radix red-9 dark |
| `StatusMuted` | `Color(0xFF7B7B7B)` #7B7B7B | Off / disabled |
| `StatusActiveBgAlpha` | `0x1F46A758` | 12% badge wash |
| `StatusMutedBgAlpha` | `0x1F7B7B7B` | 12% badge wash |

**Disambiguation doctrine (the one real risk of an orange accent):**
1. The accent **never** appears as a status dot or badge — statuses own those; the accent owns interactive chrome.
2. Accent budget: **< 5% of pixels per screen**; one accent moment per view (the active tab + at most one live control — e.g. Torch ON).
3. Primary CTA is the white slab; orange is reserved for state/selection/live.
4. Torch is the canonical color=function case: OFF = graphite plate, ON = solid `#FF5C00` + `#111111` bold label + 1dp darker border (live = orange).

## 4 · Type scale — the control-deck voice

System Roboto 400/500/700 + `FontFamily.Monospace` only (zero-dependency rule — no custom fonts). Personality comes from caps + tracking + mono, not from typeface choice. All sizes sp; tracking via Compose `letterSpacing` (sp).

| Token | Size · weight | Tracking | Line height | Role |
|---|---|---|---|---|
| `FontStat` | 32sp · Bold(700) | −0.6sp | 38sp | The hero metric (dashboard big number). `fontFeatureSettings = "tnum"` — tabular figures so ticking values don't jitter. The only w700 in the app. |
| `FontHeader` | 20sp · Medium(500) | 0sp | 26sp | Screen headers (`TabHeader` title) — calm downgrade from v6.2's 24sp Bold. |
| `FontSection` + `TrackSection` (NEW) | 12sp · Medium(500) | **+1.0sp**, ALL-CAPS | 16sp | **The instrument voice** — wide-tracked caps on `TextSecondary` ("PERMISSIONS", "DEVICE STATE"). The personality carrier (TE key legends; Stripe/Linear micro-headers). |
| `FontCardTitle` | 15sp · Medium(500) | −0.1sp | 20sp | Card titles, row titles, `SectionHeader` headline. |
| `FontSubtext` | 14sp · Regular(400) | 0 | 20sp | Body prose, subtitles, descriptions. |
| `FontBadge` | 11sp · Medium(500) | +0.8sp, ALL-CAPS | 14sp | Status badges, tab labels. 11sp is the hard floor — never smaller (a11y). |
| `FontMono` | 13sp · Regular(400) Monospace | 0 | 18sp | **Every device value** — MAC, IP, counts, ports, log lines, terminal output. The "instrument readout" texture; tabular by nature. |

Weights: Bold only for `FontStat`; Medium only Header/CardTitle/Badge/Section; everything else Regular.

**Color pairing:** headers + card titles `TextPrimary`; body + labels `TextSecondary`; mono **values** `TextPrimary` (values are the point) with `TextSecondary` labels around them; placeholders `TextTertiary`.

## 5 · Shape & metrics — crisp, structural

Radii *encode containment* — controls 6, containers 8, overlays 12; chips/badges 4. Never more than 2 radii visible in one view; no pills except status badges (`PillShape` 9999 is status-badge-only).

| Token | Radius | Applied to |
|---|---|---|
| `ChipShapeMono` | 4dp | Chips, badges, tags, segmented corners |
| `GhostButtonShape` / `IconBoxShape` | 6dp | Buttons, inputs, toggle outer, service icon boxes |
| `CardShape` / `CardShapeHero` / `FabShape` | 8dp | Cards, panels, menus, hero card, FAB |
| `DockShape` | 12dp | Nav rail / dock / dialogs / bottom sheets — **the ceiling** |
| `PillShape` | 9999dp | Status badges only |

**Metrics (4dp grid):** screen gutter 16dp both edges · row padding 16dp (12dp dense) · `CardInnerPadding` 16dp · card gap / `CardSpacing` 12dp · section→section 24dp · icon↔text gap 12dp · touch target 48dp minimum · borders and hairlines 1dp (never thicker).

**Borders & hairlines:** resting edge 1dp `white@10%`; hover/focus container 1dp `white@20%`; dividers `white@6%`. Selected container: 1dp `#FF5C00` + `AccentGhost` tint. Focus ring (a11y): 2dp `#FF5C00@60%` with 2dp outer offset.

**Elevation stance:** flat. Cards = 0dp elevation + 1dp hairline. Menus/dialogs = `SurfaceCardElevated` + scrim #000@60% (+ optional 4dp neutral-black shadow — the only shadow in the app). No ambient shadows on cards, no glow, no colored shadows.

## 6 · Motion — Carbon-productive, zero overshoot

Durations and curves from IBM Carbon motion tokens (machine-verified [V]: 70/110/150/240/700ms scale; productive bézier family). Global bans: **overshoot, bounce, springs with dampingRatio < 1, parallax, pulse/glow loops.**

**`GlassMotion` curves (v6.3):**

| Curve | Value | Carbon name |
|---|---|---|
| `Productive` | `CubicBezierEasing(0.2f, 0f, 0.38f, 0.9f)` | standard-productive |
| `Enter` | `CubicBezierEasing(0f, 0f, 0.38f, 0.9f)` | entrance-productive |
| `Exit` | `CubicBezierEasing(0.2f, 0f, 1f, 0.9f)` | exit-productive |

**Duration table:**

| Interaction | Duration | Curve | Treatment |
|---|---|---|---|
| Press **in** | **70ms** | Productive | Instant state change — surface fill steps +2 (#191919→#242424) via color tween; `pressScale` snaps to pressed scale instantly (direct `graphicsLayer` state read). No ripple spread. |
| Press **out** | **110ms** | Exit | Settle back — fill returns, scale settles via `tween(110, Exit)` (the v6.2 overshoot release spring is replaced). |
| State + selection (toggle, chip, list highlight, tab indicator, icon/label color) | **150ms** | Productive | Tint/border/fill crossfade; `animateColorAsState` for selected-state color. Nothing moves positionally. |
| Pane / tab change | **240ms** | Productive (fade-through: out 110ms / in 150ms) | Crossfade, no slide on phone. |
| Dialog / menu enter | **110ms** (Enter) · scrim 150ms | Enter | Faster-out-than-in on exit (70–110ms, Exit). |
| Bottom sheet | **240ms** | Productive | Detent snaps, no wobble. |
| `StatusBadge` pop | **150ms** | Productive | Scale 0.9→1 (subtle) via AnimatedContent. |
| `PulseDot` breathe | **150ms** | — | 8dp status dot alpha loop; static fallback under reduced motion. |

**`GlassMotion` token re-pointing (method names/signatures kept so call sites compile):**

| Token (name kept) | v6.3 value |
|---|---|
| `fastSpatial` | `tween(150, Productive)` |
| `defaultSpatial` | `tween(240, Productive)` |
| `fastEffects` | `tween(150, Productive)` |
| `shapeMorph` | `tween(150, Productive)` |
| Press settle (was 0.45/700 overshoot spring) | `tween(110, Exit)` |
| Springs (any that remain) | critically damped only: `dampingRatio = 1f`, stiffness 400–800 |

**Haptics (the instrument tick):** `CLOCK_TICK` on selection/tab change, `VIRTUAL_KEY` on toggles, `CONTEXT_CLICK` on long-press.

**Accessibility guarantee (retained from v6.2):** every duration degrades to 0ms under animator-duration-scale 0, and `pressScale`'s pressed-snap is a *non-animated* state read — press feedback is visible even when the system forbids animation. The Dashboard's **Motion Doctor** card still detects animator-scale-0 and offers the one-tap Shizuku fix.

## 7 · Icon system — OmniIcons v2, the 34-glyph monoline set

`ui/OmniIcons.kt` (v6.4, REWRITTEN) replaces every Material icon import in the app with one in-house monoline family, built as Compose `ImageVector.Builder` paths. Grammar is the industry monoline standard (Lucide-compatible metrics: 24 grid, 2 stroke, round caps/joins) — **v6.4 rebuilt all 34 glyphs from clean geometry after the v6.3 hand-rolled paths were judged poor quality: quadTo pseudo-rectangles, stroked "dots" and a box-shaped shield are gone.** Every glyph now passes a 4x-scale QA render + vision review before shipping (generator: `scripts/gen_icons.py`, QA sheet `/tmp/icons_qa.png`).

**Grammar rules (v6.4):**
1. **Canvas 24dp, live area inside 2..22** — optical margin beyond the stroke everywhere.
2. **Monoline stroke 2dp, `fill = none`, round caps + joins** — callers tint from text/icon tokens (idle `TextSecondary`, active `SignalIndigo` orange).
3. **Rounded rectangles use true circular corners** — kappa 0.5523 cubic construction, never quadTo approximations.
4. **Arcs are real arcs** — exact circle center math, converted to cubics (max radial error < 0.003 units; self-tested in the generator).
5. **Micro-detail marks are FILLED dots** (r≈1.2) — never 2dp-stroked blobs; the only filled elements in an otherwise stroke-only family (`StatusDot` is intentionally solid).
6. **Canonical silhouettes** — shield is a pointed crest, padlock has a centered shackle, torch is a flashlight with a lens slit, bell/map-pin/sun follow the industry shapes users already know.
7. **≤ 5 paths per glyph**, coordinates on the 0.25 grid, one family only — no filled/duotone variants, no emoji, no `androidx.compose.material.icons.*` imports.
8. States: disabled = 40% alpha (callers); active = same glyph with container change. Small contexts render the master scaled.

**The manifest (34 glyphs, object `OmniIcons`) — v6.4 redraw notes:**

| # | Glyph | Drawing note (v6.4) |
|---|---|---|
| 1 | `Dashboard` | Balanced 2×2 grid of 8dp rounded tiles, 2dp gutters. |
| 2 | `Shield` | Pointed crest silhouette, single stroke. |
| 3 | `Sliders` | Three rails + offset fader ticks (mixer). |
| 4 | `Logs` | Sheet + folded corner + three content lines. |
| 5 | `Terminal` | Framed console + chevron prompt + underscore. |
| 6 | `Shell` | Bare `>_` prompt, optically centered. |
| 7 | `Accessibility` | Person: filled head dot, wide arms bar, grounded legs. |
| 8 | `Keyboard` | Key field + 2 dot rows + space bar. |
| 9 | `Copy` | Two stacked sheets, 2dp offset. |
| 10 | `ChevronRight` | 6dp-arm chevron. |
| 11 | `Screenshot` | 4 scan corners + filled focus dot. |
| 12 | `Lock` | Body + CENTERED shackle arc (real arc). |
| 13 | `Torch` | Flashlight silhouette + lens slit (reads as torch, not funnel). |
| 14 | `Power` | 270° real arc with gap + mast. |
| 15 | `Check` | Long-arm polyline. |
| 16 | `Warning` | Alert triangle + stem + filled dot. |
| 17 | `Info` | Ring + stem + filled top dot. |
| 18 | `Refresh` | Double arc with CONNECTED arrowheads (classic refresh-cw). |
| 19 | `Play` | Rounded triangle. |
| 20 | `Stop` | 16dp square r2. |
| 21 | `StatusDot` | Filled orb — intentional (the meter LED). |
| 22 | `Wifi` | Three real arcs + base dot. |
| 23 | `Battery` | Body + slim terminal + charge bars. |
| 24 | `Clipboard` | Board + clip + 2 content lines. |
| 25 | `Notifications` | Bell dome arc + clapper arc. |
| 26 | `Device` | Phone slab + home dot. |
| 27 | `File` | Sheet + dog-ear fold. |
| 28 | `Mic` | Capsule + cradle + stem. |
| 29 | `Camera` | Body + lens ring + viewfinder hump. |
| 30 | `Vibration` | Phone slab + paired haptic bars. |
| 31 | `Brightness` | Sun disc + 8 rays. |
| 32 | `Volume` | Speaker wedge + 2 wave arcs. |
| 33 | `Location` | Map-pin teardrop + hole. |
| 34 | `Unlock` | Padlock with raised open shackle. |

Rail mapping (bottom nav): `Dashboard` / `Shield` / `Sliders` / `Logs`. Status-bar `ic_stat_bridge` (the only notification small icon) keeps its name and white auto-tinted color, restyled to the same 2dp monoline grammar.

## 8 · Launcher mark & splash — the ring and the live dot

**Mark (`ic_launcher_foreground`, 108dp adaptive-icon viewport):** a **ring + live dot** — ring circle, center (54,54), r=21, `strokeColor #FF5C00`, `strokeWidth 4`, round caps; dot circle, center (75,54), r=5.5, `fillColor #FF5C00`. Background `#0C0C0C`.

**Rationale:** the ring is the instrument dial — a gauge face; the dot lands **on** the ring at 3 o'clock: a live signal lamp on the dial, "the device is on and measuring". One hue + near-black = an instrument badge, not a mascot (the v6.2 teal robot had zero relationship to the in-app identity; this mark is the app's accent exactly). It reads at 24dp (status density) and at 192dp (store listing) because it is one stroke + one dot. Accent scarcity doctrine applies here too: the dot *is* the single accent moment.

- Monochrome/themed layer (Android 13+): same two paths (both render in the monochrome layer).
- `mipmap-anydpi-v26/ic_launcher.xml` + `ic_launcher_round.xml`: keep the background/foreground/monochrome triple. **No PNG mipmaps** — minSdk 28 means adaptive icons are always used.
- `values/colors.xml`: `ic_launcher_background` = `#0C0C0C`.

**Splash (NEW, v6.3):** `res/values/themes.xml` (+ copy in `values-v31/`): style **`Theme.OmniInstrument`**, parent `Theme.Material3.DayNight.NoActionBar`; v31 attrs `android:windowSplashScreenBackground = #0C0C0C`, `android:windowSplashScreenAnimatedIcon = @drawable/ic_launcher_foreground`; manifest `android:theme` → `@style/Theme.OmniInstrument`. Cold start shows the mark on the chrome-black field — the same token as the launcher background (#0C0C0C), so icon → splash → app canvas is one continuous graphite. No splashscreen library, no code changes.

## 9 · Component map (v6.3 treatments)

| Component | File | v6.3 treatment |
|---|---|---|
| `AuroraBackground` | ui/Glass.kt | Flat `CanvasBg` fill only — no strips, no blooms, cheap and calm. |
| `GlassPanel` | ui/Glass.kt | Opaque chrome `SurfaceContainerHighest` (#0C0C0C) plate + 1dp `BorderSubtle` hairline; no spine, no glow shadow; elevation 0. |
| `WavyProgress` | ui/Glass.kt | Flat **4dp track bar**: track `Divider`, fill **solid accent #FF5C00** by determinate width. Sine path + gradient stroke deleted; wave-phase API param kept (signature-compatible, visually ignored). |
| `TabHeader` | ui/Glass.kt | Title `FontHeader` Medium; **2dp solid accent underline, width 40% of header**; subtitle `FontSubtext` `TextSecondary`. |
| `GlassNavBar` | ui/Glass.kt | Chrome `GlassPanel`, `DockShape` 12dp. Selected: **1dp accent border + `AccentGhost` tint fill**, icon+label → `SignalIndigo` (orange) via `animateColorAsState` 150ms; unselected `TextSecondary`. 48dp targets, haptic tick, press-fill, `pressScale` snap. (Gradient capsule + 1.05 pop + Color.White hardcodes deleted.) |
| `pressScale` | ui/Glass.kt | **Instant-snap mechanism kept** (animator-scale-0 proof): pressed scale snaps; release settles via `tween(110, Exit)`. |
| `GhostButton` | ui/Common.kt | Normal: `SurfaceCard` fill + hairline + 6dp + label 500 `TextPrimary`; press = fill steps to #242424 (70ms in / 110ms out) + 0.97 snap. `emphasis = true` (NEW): **white slab #EEEEEE + #111111 label — the CTA**. Corner-morph deleted. |
| `MonoChip` | ui/Common.kt | 4dp, `SurfaceCard` fill, hairline, mono 13sp; trailing icon `OmniIcons.Copy`. |
| `ServiceRow` | ui/Common.kt | 48–56dp row; icon box 6dp radius `SurfaceCardElevated` 36dp + 20dp monoline icon; chevron `OmniIcons.ChevronRight`; 4dp badge. |
| `StatusBadge` | ui/Common.kt | 4dp radius; semantic text color + 10% bg tint; AnimatedContent pop 150ms Productive scale 0.9→1 (subtle). |
| `StatPill` / `TermuxBridgeChip` | ui/Common.kt | Hairline borders, solid fills, 4dp; state dot = semantic color. |
| `FloatingActionDock` | ui/Common.kt | Chrome panel 12dp + hairline. Torch OFF: `SurfaceCard` + hairline; **ON: solid accent #FF5C00 + #111111 bold label** + 1dp darker border + 1dp `BorderStrong` ring. Screenshot → `OmniIcons.Screenshot`; Lock → `OmniIcons.Lock`. |
| `SectionHeader` | ui/Common.kt | `FontCardTitle` Medium + optional 12sp ALL-CAPS overline above the title (`TextSecondary`, +1sp tracking). |
| `PulseDot` | ui/Common.kt | Status-colored 8dp dot, 150ms alpha breathe, reduced-motion static fallback. |
| `OmniIcons` | ui/OmniIcons.kt | The 34-glyph monoline set (§7). No `material-icons` imports app-wide. |
| `MotionDoctorCard` | ui/DashboardTab.kt | Retained verbatim from v6.2 (animator-scale-0 detection + Shizuku fix); its "FIX ME" button is now `emphasis = true`. |

## 10 · The 10-point AI-slop checklist

Audit any screen against these before merge. (The term "slop" for mass-produced AI content was popularized by Simon Willison, May 8 2024 [V]; its *visual* dialect is now a recognizable cliché — all ten tells were present in v6.2 OmniMotion.)

1. **Indigo→cyan (or any 210–300° hue) gradient** on buttons, heroes, progress, icons, borders or text. *(v6.2 OmniSignal — retired.)*
2. **Blue-cast "graphite"** — any surface where B > R (#0A0D13, #151A23…). Neutrals must satisfy R = G = B (±1).
3. **Glassmorphism** — translucent/blur panels, frosted cards, alpha < 0.9 surfaces, "liquid glass". *(v6.1 — retired.)*
4. **Neon glow** — colored outer shadows, rim/under-glow, glowing FABs, glow strokes. Shadows (rare, black-only) or hairlines — never glow.
5. **Superellipse blobs** — radii > 12dp on cards/controls (18–26dp is the tell), pill CTAs, squircle cards. *(v6.2 radii 22/18/26/14/10 — retired.)*
6. **Gradient strokes** on progress rings/bars/waves — flat solid fill only. *(v6.2 WavyProgress — retired.)*
7. **Emoji as functional iconography**, or mixed icon families (filled + outlined in one view). *(v6.2 Material `Icons.Rounded` — retired.)*
8. **Low-contrast gray soup** — readable text below #B4B4B4-on-#111111; tertiary gray used for meaningful info.
9. **Decoration without state** — background meshes/blobs/particles/sparkles. Every pixel is data, affordance or structure. *(v6.2 Aurora blooms — retired.)*
10. **Default-taste tells** — "AI assistant" sparkle motifs, purple brand marks, centered hero copy, bento grids with glow cards. Personality = craft (caps tracking, mono readouts, hairlines, haptic ticks), not color volume.

## 11 · Migration map — OmniMotion (v6.2) → OmniInstrument (v6.3)

| OmniMotion (v6.2) | OmniInstrument (v6.3) | Note |
|---|---|---|
| `CanvasBg #0A0D13` | `#111111` | blue cast → pure neutral (Radix gray-1) |
| `SurfaceCard #151A23` | `#191919` | slab → plate (Radix gray-2) |
| `SurfaceCardElevated #1A2130` | `#222222` | Radix gray-3 |
| `SurfaceContainerHighest #202839` (chrome above canvas) | `#0C0C0C` | chrome now **recedes below** canvas |
| `SignalIndigo #6D5DF6` / `SignalCyan #22D3EE` (gradients, glows) | re-pointed: `#FF5C00` / `#FFA057` | names kept, values re-pointed; `OmniSignalBrush` deleted |
| `GlassHairlineBrush` (gradient signal-edge rim, 19 sites) | `BorderSubtle` white@10% solid 1dp | `Divider` white@6%, `BorderStrong` white@20% added |
| Aurora blooms + OmniSignal top strip | flat `CanvasBg` | deleted |
| `TextPrimary/Secondary/Tertiary #F2F5FA/#9AA3B2/#5D6577` | `#EEEEEE/#B4B4B4/#7B7B7B` | neutral, AA-verified |
| `StatusActive #34D399` / `StatusWarning #F59E0B` / `StatusError #F43F5E` | `#46A758` / `#FFC53D` / `#E5484D` | dark-tuned Radix steps |
| Radii 22/18/26/14/10dp | 4/6/8/12dp | crisp ladder; 12dp ceiling |
| Springs 0.6/800, 0.8/380, 0.45/700 (overshoot) | tweens 70/110/150/240ms, Carbon productive/enter/exit | springs only dampingRatio = 1 (400–800) |
| Type 24sp Bold headers / 17sp titles | 20sp w500 / 15sp w500 + 12sp caps section labels + mono 13sp values | calm + instrument voice |
| `WavyProgress` sine + gradient stroke | flat 4dp solid bar (track `Divider`, fill accent) | |
| `Icons.Rounded.*` Material icons (14 sites) | `OmniIcons` 34-glyph monoline set | no material-icons imports |
| Teal robot launcher + no splash | ring + live-dot mark, #0C0C0C bg, themed icon, Android 12+ splash | launcher identity now = in-app identity |

## 12 · Sources (verified this cycle unless marked)

- **Radix Colors** (`@radix-ui/colors` v3 dark scales, machine-extracted): the pure-neutral gray ladder (gray-1/2/3/6/10/11/12 → #111111/#191919/#222222/#3A3A3A/#7B7B7B/#B4B4B4/#EEEEEE), the orange-dark ramp (#FF5C00 base, #FFA057 text-safe, 10% ghost), and the dark-9 status steps (#46A758/#FFC53D/#E5484D).
- **IBM Carbon** (`@carbon/colors` v11.64 + `@carbon/motion` v11.59 token JSON, machine-extracted): gray ladder cross-check (gray-100 #161616 / gray-90 #262626 / gray-80 #393939), motion scale 70/110/150/240/700ms with the productive bézier (0.2, 0, 0.38, 0.9) family, and the "productive vs expressive" philosophy.
- **Lucide** v1.93.0 SVG source (attributes verified): the monoline icon grammar — 24dp canvas, 2dp stroke, round caps/joins, no fill, stroke from currentColor.
- **Linear / Vercel Geist / Nothing OS / Notion / Stripe** (live production HTML audited [V] or documented [D]): accent austerity (accent on ~5% of pixels), white-slab primary buttons with black text (Vercel/Nothing), hairline borders instead of shadows, mono numerals, ALL-CAPS micro-labels, "boring is trust".
- **Teenage Engineering / Braun** (site + hardware lineage [V]): one signal color on monochrome, labels-as-typography (caps + wide tracking), color = function (record = red, live = orange), press states that feel like switch detents.
- **VLM reference-image audit** (`swarm/img/vlm-analysis.txt`): instrument-vs-slop tells — accent scarcity, recessed data wells, micro-caps legends, grayscale-first data, radii ≤ 12, monoline icons single-color; the OP-1/Dashbrd-X/Zenith contrasts that grounded this redesign.

*Historical systems: v2 = "Liquid Glass × M3 Expressive" (v6.1), v3 = "OmniMotion" (v6.2) — both superseded; see §11 for the token-by-token migration.*
