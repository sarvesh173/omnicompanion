/**
 * OmniCompanion v6.3 — OmniInstrument chrome kit (own design language).
 *
 * OmniInstrument replaces v6.2's OmniMotion look with the app's own
 * "instrument" identity:
 *   • Flat opaque plates on a pure neutral graphite canvas — no
 *     translucency, no gradients, no glow, no colored shadows.
 *   • Structure carried by 1dp hairlines ([M3Expressive.BorderSubtle]);
 *     chrome recedes below the canvas.
 *   • One accent moment per view: solid Instrument Orange, used like a
 *     dial needle (TabHeader underline, WavyProgress fill, selected rail
 *     item, Torch ON).
 *   • Instant press feedback: `pressScale` snaps the shrink the moment a
 *     finger lands (direct state read inside graphicsLayer) and settles
 *     on the Carbon Exit curve on release — so clicks are felt even on
 *     phones with animations disabled.
 */

package com.personal.omnicompanion.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

// ── Flat hairline / accent brushes (v6.3 compatibility shims) ───────────

/**
 * Flat hairline brush — a SOLID [M3Expressive.BorderSubtle] color under the
 * v6.2 name `GlassHairlineBrush`, kept for source compatibility. Every
 * bordered component in the tree picks up the same 1dp flat hairline
 * through this single val; the v6.2 gradient "signal edge" is retired.
 */
val GlassHairlineBrush: Brush = SolidColor(M3Expressive.BorderSubtle)

/**
 * Flat accent brush — a SOLID [M3Expressive.SignalIndigo] (Instrument
 * Orange) fill under the v6.2 name `OmniSignalBrush`, kept for source
 * compatibility. The indigo-to-cyan gradient fill is retired; remaining
 * call sites render a clean solid accent slab.
 */
val OmniSignalBrush: Brush = SolidColor(M3Expressive.SignalIndigo)

/**
 * The OmniInstrument chrome plate — opaque `SurfaceContainerHighest`
 * (#0C0C0C, receding below the canvas) + 1dp `BorderSubtle` hairline.
 * Elevation is 0: no glow, no colored shadow, no leading-edge spine.
 * Chrome layer only: floating dock, navigation rail, hero action areas.
 */
@Composable
fun GlassPanel(
    shape: androidx.compose.ui.graphics.Shape,
    modifier: Modifier = Modifier,
    glow: Color = M3Expressive.SignalIndigo,
    content: @Composable () -> Unit
) {
    Box(
        modifier = modifier
            .clip(shape)
            .background(M3Expressive.SurfaceContainerHighest)
            .border(width = M3Expressive.BorderWidth, color = M3Expressive.BorderSubtle, shape = shape)
    ) {
        content()
    }
}

// ── OmniInstrument canvas ─────────────────────────────────────────────

/**
 * Flat graphite canvas — a single opaque [M3Expressive.CanvasBg] fill and
 * nothing else: no signal strips, no radial blooms, no aurora washes.
 * One static draw pass, negligible cost, perfectly calm.
 */
@Composable
fun AuroraBackground() {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(M3Expressive.CanvasBg)
    )
}

// ── Instant-motion press feedback (OmniInstrument guarantee) ───────────

/**
 * Press feedback with an animation-proof guarantee (the "instant motion"
 * contract, retained from v6.2):
 *
 *  • PRESS — the shrink SNAPS instantly: `graphicsLayer` reads the pressed
 *    state directly, so the scale change happens with zero animation and
 *    remains visible even when the phone's system animator scale is 0
 *    (battery-saver ROMs) or while the UI thread is busy.
 *  • RELEASE — the settle runs as a 110ms tween on the Carbon Exit curve
 *    whenever the system allows animation; with animations disabled it
 *    snaps back cleanly. No spring, no overshoot, no bounce.
 *
 * Combined with the ripple (LocalIndication) and the CLOCK_TICK haptic
 * already wired by every caller, every tap is seen AND felt — always.
 */
@Composable
fun Modifier.pressScale(
    interactionSource: InteractionSource,
    pressedScale: Float = 0.94f
): Modifier {
    val pressed by interactionSource.collectIsPressedAsState()
    val settle by animateFloatAsState(
        targetValue = if (pressed) pressedScale else 1f,
        animationSpec = tween(
            durationMillis = GlassMotion.DurationPressOut,
            easing = GlassMotion.Exit
        ),
        label = "pressSettle"
    )
    return this.graphicsLayer {
        val scale = if (pressed) pressedScale else settle
        scaleX = scale
        scaleY = scale
    }
}

// ── Flat determinate progress (the instrument meter) ────────────────────

/**
 * Flat 4dp determinate progress bar — track [M3Expressive.Divider], fill a
 * SOLID accent ([M3Expressive.SignalIndigo]) drawn to the progress width.
 * The v6.2 sine wave and gradient stroke are retired; the value remains
 * eased (240ms Productive) so a permission flipping to granted still
 * glides to its new span. The [wavelength] parameter is kept for source
 * compatibility and is intentionally ignored visually.
 */
@Composable
fun WavyProgress(
    progress: Float,
    modifier: Modifier = Modifier,
    wavelength: Dp = 40.dp
) {
    val easedProgress by animateFloatAsState(
        targetValue = progress.coerceIn(0f, 1f),
        animationSpec = GlassMotion.defaultSpatial(),
        label = "wavyProgress"
    )
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(4.dp)
            .clip(M3Expressive.ChipShapeMono)
            .background(M3Expressive.Divider)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth(easedProgress)
                .height(4.dp)
                .background(M3Expressive.SignalIndigo)
        )
    }
}

// ── OmniInstrument navigation rail ──────────────────────────────────────

/** One tab destination of the navigation rail. */
data class NavItem(val icon: ImageVector, val label: String)

/**
 * Floating OmniInstrument navigation rail — flat chrome plate at the screen
 * foot (recessive #0C0C0C + hairline, DockShape 12dp). The SELECTED item
 * reads as a dial needle lock: a 1dp accent border + 10 percent accent
 * tint fill, with icon and label animating to Instrument Orange on a
 * 150ms Productive tween. Unselected items stay TextSecondary. Every item
 * is a plain single-tap clickable with ripple + haptic + instant press
 * feedback (48dp minimum targets).
 */
@Composable
fun GlassNavBar(
    items: List<NavItem>,
    selected: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    GlassPanel(
        shape = M3Expressive.DockShape,
        modifier = modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(
                start = M3Expressive.ScreenHorizontalPadding,
                end = M3Expressive.ScreenHorizontalPadding,
                bottom = M3Expressive.DockBottomOffset
            )
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 8.dp)
        ) {
            items.forEachIndexed { index, item ->
                val isSelected = selected == index
                val interactionSource = remember { MutableInteractionSource() }
                val tick = rememberHapticTick()
                val fillColor by animateColorAsState(
                    targetValue = if (isSelected) M3Expressive.AccentGhost else Color.Transparent,
                    animationSpec = GlassMotion.fastEffects(),
                    label = "railFill"
                )
                val borderColor by animateColorAsState(
                    targetValue = if (isSelected) M3Expressive.SignalIndigo else Color.Transparent,
                    animationSpec = GlassMotion.fastEffects(),
                    label = "railBorder"
                )
                val iconTint by animateColorAsState(
                    targetValue = if (isSelected) M3Expressive.SignalIndigo else M3Expressive.TextSecondary,
                    animationSpec = GlassMotion.fastEffects(),
                    label = "railIcon"
                )
                val labelColor by animateColorAsState(
                    targetValue = if (isSelected) M3Expressive.SignalIndigo else M3Expressive.TextSecondary,
                    animationSpec = GlassMotion.fastEffects(),
                    label = "railLabel"
                )
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = M3Expressive.TouchTargetMin)
                        .pressScale(interactionSource, 0.92f)
                        .background(color = fillColor, shape = M3Expressive.GhostButtonShape)
                        .border(
                            width = M3Expressive.BorderWidth,
                            color = borderColor,
                            shape = M3Expressive.GhostButtonShape
                        )
                        .clickable(
                            interactionSource = interactionSource,
                            indication = LocalIndication.current
                        ) { tick(); onSelect(index) }
                        .padding(vertical = 10.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = item.icon,
                            contentDescription = item.label,
                            tint = iconTint,
                            modifier = Modifier.size(22.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = item.label,
                            color = labelColor,
                            fontSize = M3Expressive.FontBadge,
                            fontWeight = if (isSelected) M3Expressive.WeightBadge
                            else FontWeight.Normal,
                            letterSpacing = M3Expressive.TrackBadge
                        )
                    }
                }
            }
        }
    }
}

// ── Screen-level header (OmniInstrument title + needle underline) ───────

/**
 * Tab header — 20sp Medium large title with a 2dp solid accent underline
 * (40 percent width) beneath it, plus optional 14sp subtitle. The
 * underline is the screen-level accent moment of OmniInstrument.
 */
@Composable
fun TabHeader(title: String, subtitle: String? = null) {
    Column {
        Text(
            text = title,
            color = M3Expressive.TextPrimary,
            fontSize = M3Expressive.FontHeader,
            fontWeight = M3Expressive.WeightHeader,
            letterSpacing = M3Expressive.TrackHeader
        )
        Spacer(Modifier.height(4.dp))
        Box(
            modifier = Modifier
                .fillMaxWidth(0.4f)
                .height(2.dp)
                .background(M3Expressive.SignalIndigo)
        )
        if (subtitle != null) {
            Spacer(Modifier.height(8.dp))
            Text(
                text = subtitle,
                color = M3Expressive.TextSecondary,
                fontSize = M3Expressive.FontSubtext
            )
        }
    }
}
