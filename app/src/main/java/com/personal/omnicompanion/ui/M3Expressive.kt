/**
 * OmniCompanion v6.3 — "OmniInstrument" design tokens.
 *
 * OmniInstrument is OmniCompanion's OWN design language (v6.3.0): a pure
 * neutral graphite canvas, flat opaque plates with 1dp hairlines, one
 * Instrument Orange accent treated like a dial needle (never on status
 * colors, well under 5 percent of pixels, one accent moment per view),
 * tabular numerals for every metric, ALL-CAPS section labels as the
 * instrument voice, and Carbon-style motion curves — no overshoot, no
 * bounce, no gradients, no glow.
 *
 * Signature rules of OmniInstrument:
 *  1. Neutral surfaces — R = G = B exactly; chrome (#0C0C0C) recedes
 *     BELOW the canvas so rails/docks read as instrument housing.
 *  2. Hairline structure — BorderSubtle (white@10 percent) borders and a
 *     Divider (white@6 percent) for track/separators carry all depth.
 *  3. One accent — Instrument Orange 0xFFFF5C00 (text-safe 0xFFFFA057);
 *     the primary CTA is a white slab (TextPrimary fill + OnAccent ink).
 *  4. Status colors own every dot/badge; the accent never touches them.
 *  5. Instant press feedback that survives animator-scale-0 ROMs
 *     (see Glass.kt pressScale); release settles on the Carbon Exit
 *     curve — never a spring.
 *
 * Single source of truth (docs/DESIGN_SYSTEM.md v4). Feature code must
 * reference these vals — never hardcode hex / radius / type values.
 */

package com.personal.omnicompanion.ui

import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

object M3Expressive {

    // ── Surfaces — pure neutral ladder (R = G = B exactly) ────────────
    // Base recedes, elevated advances; chrome recedes BELOW the canvas
    // so the rail/dock read as housing, not floating candy.
    val CanvasBg = Color(0xFF111111)              // screen background (graphite)
    val SurfaceCard = Color(0xFF191919)           // default plate container
    val SurfaceCardElevated = Color(0xFF222222)   // hero slab / icon boxes
    val SurfaceContainerHighest = Color(0xFF0C0C0C) // chrome layer: rail, dock, overlays

    // ── Accent — Instrument Orange (the dial needle) ──────────────────
    // Names kept from v6.2 so the whole tree picks up the new identity
    // without code churn; values re-pointed to the OmniInstrument pair.
    val SignalIndigo = Color(0xFFFF5C00)          // accent base (Instrument Orange)
    val SignalCyan = Color(0xFFFFA057)           // text-safe accent

    // Legacy v6.1/v6.2 alias names, re-pointed at the same accent pair.
    val AuroraIndigo = SignalIndigo
    val AuroraTeal = SignalCyan
    val GlowCool = SignalCyan                     // live / selection tint
    val BrandIndigo = SignalIndigo

    // ── Plate recipe tokens (flat opaque fills; glass is retired) ────
    val GlassTint = Color(0xFF191919)             // standard plate fill
    val GlassTintFallback = Color(0xFF222222)    // denser plate fill
    val GlassSheenTop = 0f                        // retired (flat — no specular)
    val GlassSheenBody = 0f                        // retired

    // ── Hairlines & dividers (the structural voice) ──────────────────
    val BorderSubtle = Color(0x1AFFFFFF)          // white @10 percent — 1dp hairline
    val Divider = Color(0x0FFFFFFF)              // white @6 percent — separators/track
    val BorderStrong = Color(0x33FFFFFF)          // white @20 percent — hover/focus edge

    // ── Button & chip plates ─────────────────────────────────────────
    val ButtonBgGhost = Color(0xFF191919)         // ghost button plate
    val ChipMonoBg = Color(0xFF191919)            // MonoChip plate
    val PressFill = Color(0xFF242424)              // pressed fill step (normal buttons)

    // ── Accent helpers ───────────────────────────────────────────────
    val OnAccent = Color(0xFF111111)              // ink on accent / on the white CTA slab
    val AccentGhost = Color(0x1AFF5C00)           // accent @10 percent — selected tint

    // ── Status (own the dots and badges; accent NEVER goes here) ─────
    val StatusActive = Color(0xFF46A758)           // ready / active / hero dot
    val StatusWarning = Color(0xFFFFC53D)          // golden — deliberately not orange
    val StatusError = Color(0xFFE5484D)
    val StatusMuted = Color(0xFF7B7B7B)            // off / disabled

    // ── Status tints (status color @ ~12 percent background) ────────
    val StatusActiveBgAlpha = Color(0x1F46A758)
    val StatusMutedBgAlpha = Color(0x1F7B7B7B)

    // ── Text — neutral gray ladder; TextPrimary doubles as CTA fill ──
    val TextPrimary = Color(0xFFEEEEEE)           // primary text + white CTA slab
    val TextSecondary = Color(0xFFB4B4B4)         // secondary / labels
    val TextTertiary = Color(0xFF7B7B7B)          // decorative only

    // ── Type scale (the instrument voice) ────────────────────────────
    val FontStat = 32.sp                           // big metric — Bold, tabular figures
    val FontHeader = 20.sp                         // screen header — Medium
    val FontCardTitle = 15.sp                      // card headline — Medium
    val FontSubtext = 14.sp                        // body / footnote — Regular
    val FontBadge = 11.sp                          // labels — Medium, +0.8sp, uppercase
    val FontMono = 13.sp                          // FontFamily.Monospace
    val FontSection = 12.sp                        // ALL-CAPS section label — Medium

    val WeightStat = FontWeight.Bold
    val WeightHeader = FontWeight.Medium
    val WeightCardTitle = FontWeight.Medium
    val WeightBadge = FontWeight.Medium

    val TrackStat = (-0.6).sp
    val TrackHeader = 0.sp
    val TrackCardTitle = (-0.1).sp
    val TrackBadge = 0.8.sp
    val TrackSection = 1.sp                        // +1sp tracking — the instrument voice

    /** OpenType feature string for [FontStat]: tabular (fixed-width) numerals. */
    const val TabularNumbers = "tnum"

    // ── Shapes (crisp instrument radii — 12dp is the ceiling) ────────
    val CardShapeHero = RoundedCornerShape(8.dp)   // hero card
    val CardShape = RoundedCornerShape(8.dp)       // secondary cards
    val PillShape = RoundedCornerShape(9999.dp)     // status-badge capsule (reserved)
    val ChipShapeMono = RoundedCornerShape(4.dp)   // MonoChip / badges / small plates
    val GhostButtonShape = RoundedCornerShape(6.dp) // buttons / rail items
    val IconBoxShape = RoundedCornerShape(6.dp)    // concentric inner element
    val DockShape = RoundedCornerShape(12.dp)      // floating dock / rail chrome
    val FabShape = RoundedCornerShape(8.dp)        // prominent dock action

    // ── Metrics ─────────────────────────────────────────────────────
    val CardInnerPadding = 16.dp                   // inside every card
    val ScreenHorizontalPadding = 16.dp            // screen edges / gutter
    val CardSpacing = 12.dp                        // card-to-card gap
    val DockBottomOffset = 16.dp                    // dock floats above bottom
    val TouchTargetMin = 48.dp                      // interactive minimum
    val BorderWidth = 1.dp

    // ── Chrome clearances (v6.4 inset-aware layering) ───────────────
    // The v6.3 fixed 104dp/112dp/208dp bottom offsets assumed gesture
    // navigation (~24dp system inset). On phones with the 3-button nav
    // bar (48dp — e.g. Vivo FuntouchOS with the classic nav bar, as in
    // the user's screenshots) the floating rail climbed ~24dp higher
    // and COVERED the last cards of every tab and the action dock —
    // the "elements hiding behind others" glitch.
    //
    // Fix: MainActivity now applies navigationBarsPadding() to the tab
    // content box, so ALL tab-level clearances below are measured
    // ABOVE the system nav inset (any mode: gesture / 3-button / none)
    // and hold identically in every mode.
    val RailPlateHeight = 64.dp                    // GlassNavBar plate: 8+48+8
    val DockPlateHeight = 64.dp                    // FloatingActionDock plate: 8+48+8
    val ChromeGap = 8.dp                           // breathing room above chrome

    /** Content bottom inset above the system nav inset: clears the rail. */
    val NavContentClearance = DockBottomOffset + RailPlateHeight + ChromeGap   // 88dp

    /** The floating dock sits where content cleared the rail. */
    val DockClearance = NavContentClearance                                     // 88dp

    /** Dashboard content also clears the dock above the rail. */
    val DashboardContentClearance = NavContentClearance + DockPlateHeight + ChromeGap  // 160dp
}

/**
 * OmniInstrument motion scheme — Carbon-style cubic-bezier curves.
 * Every spring is retired: tweens on Productive/Enter/Exit only, no
 * overshoot, no bounce. The instant layer in `pressScale` still
 * guarantees press feedback even when the phone ships with animator
 * scale 0 (battery-saver ROMs).
 */
object GlassMotion {
    /** Carbon Productive curve — the default instrument move. */
    val Productive = CubicBezierEasing(0.2f, 0f, 0.38f, 0.9f)

    /** Carbon Enter curve — incoming elements (starts at rest). */
    val Enter = CubicBezierEasing(0f, 0f, 0.38f, 0.9f)

    /** Carbon Exit curve — outgoing / release settle (ends at velocity). */
    val Exit = CubicBezierEasing(0.2f, 0f, 1f, 0.9f)

    // ── Doctrine durations (ms) ──────────────────────────────────────
    /** Press-in. */
    const val DurationPressIn = 70

    /** Press-out / release settle. */
    const val DurationPressOut = 110

    /** State + selection changes. */
    const val DurationState = 150

    /** Pane-level transitions. */
    const val DurationPane = 240

    /** Small components (buttons, switches, chips): 150ms Productive. */
    fun <T> fastSpatial(): AnimationSpec<T> = tween(DurationState, easing = Productive)

    /** Partial-screen (sheets, nav, panes): 240ms Productive. */
    fun <T> defaultSpatial(): AnimationSpec<T> = tween(DurationPane, easing = Productive)

    /** Color / alpha changes: 150ms Productive. */
    fun <T> fastEffects(): AnimationSpec<T> = tween(DurationState, easing = Productive)

    /** Shape geometry (rare): 150ms Productive — never overshoots. */
    fun <T> shapeMorph(): AnimationSpec<T> = tween(DurationState, easing = Productive)
}
