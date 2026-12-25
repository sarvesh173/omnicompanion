/**
 * OmniCompanion v6.3 — shared OmniInstrument × M3 components
 * (docs/DESIGN_SYSTEM.md v4). All styles/colors/shapes come from
 * [M3Expressive] + [GlassHairlineBrush] — no hardcoded tokens.
 *
 * Icon note: in-app icons come from the app's own monoline set
 * ([OmniIcons], built in this package) — the v6.2 material-icons-core
 * substitutes (Share for ContentCopy, KeyboardArrowRight for ChevronRight,
 * Refresh for PhotoCamera) are retired.
 */

package com.personal.omnicompanion.ui

import android.provider.Settings
import android.view.HapticFeedbackConstants

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape

import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember

import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Runtime state for [StatusBadge] and [ServiceRow].
 */
enum class BadgeState { ACTIVE, GRANTED, READY, OFF, DISABLED, PENDING }

/**
 * Short satisfying haptic tick for every interactive element (v6.1.3).
 * Uses the view-level CLOCK_TICK constant — no VIBRATE permission needed,
 * honors the system haptic setting, and fires instantly on tap so every
 * click feels acknowledged even before the visual tweens land.
 */
@Composable
fun rememberHapticTick(): () -> Unit {
    val view = LocalView.current
    return remember(view) { { view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK) } }
}

/**
 * Status badge — 4dp corners, semantic text color on a ~10 percent status
 * tint, 1dp hairline. Positive states ([BadgeState.ACTIVE]/
 * [BadgeState.GRANTED]/[BadgeState.READY]) → `StatusActive` trio;
 * [BadgeState.OFF]/[BadgeState.DISABLED]/[BadgeState.PENDING] → `StatusMuted`
 * trio. Non-interactive (touch-target exempt).
 *
 * v6.3: state changes pop with a subtle 150ms Productive scale-in
 * (0.9 → 1) — badges still celebrate a permission flipping to GRANTED
 * the moment the user returns from the allow/deny dialog, just without
 * the v6.2 spring overshoot.
 */
@Composable
fun StatusBadge(text: String, state: BadgeState) {
    AnimatedContent(
        targetState = text to state,
        transitionSpec = {
            (scaleIn(
                initialScale = 0.9f,
                animationSpec = tween(
                    durationMillis = GlassMotion.DurationState,
                    easing = GlassMotion.Productive
                )
            ) + fadeIn(tween(GlassMotion.DurationState, easing = GlassMotion.Productive))) togetherWith
                (scaleOut(
                    targetScale = 0.9f,
                    animationSpec = tween(
                        durationMillis = GlassMotion.DurationPressOut,
                        easing = GlassMotion.Exit
                    )
                ) + fadeOut(tween(GlassMotion.DurationPressOut, easing = GlassMotion.Exit)))
        },
        label = "badge-pop"
    ) { (badgeText, badgeState) ->
        val positive = badgeState == BadgeState.ACTIVE ||
                badgeState == BadgeState.GRANTED || badgeState == BadgeState.READY
        val contentColor = if (positive) M3Expressive.StatusActive else M3Expressive.StatusMuted
        val containerColor = if (positive) M3Expressive.StatusActiveBgAlpha else M3Expressive.StatusMutedBgAlpha
        Box(
            modifier = Modifier
                .clip(M3Expressive.ChipShapeMono)
                .background(containerColor)
                .border(M3Expressive.BorderWidth, GlassHairlineBrush, M3Expressive.ChipShapeMono)
                .padding(horizontal = 10.dp, vertical = 4.dp)
        ) {
            Text(
                text = badgeText.uppercase(),
                color = contentColor,
                fontSize = M3Expressive.FontBadge,
                fontWeight = M3Expressive.WeightBadge,
                letterSpacing = M3Expressive.TrackBadge
            )
        }
    }
}

/**
 * Card header — not a surface itself. Optional 12sp ALL-CAPS overline
 * (the instrument voice: +1sp tracking, TextSecondary) above a 15sp
 * Medium card headline (−0.1sp tracking), optional 14sp subtitle, 4dp gap.
 */
@Composable
fun SectionHeader(title: String, subtitle: String? = null, overline: String? = null) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (overline != null) {
            Text(
                text = overline.uppercase(),
                color = M3Expressive.TextSecondary,
                fontSize = M3Expressive.FontSection,
                fontWeight = M3Expressive.WeightBadge,
                letterSpacing = M3Expressive.TrackSection
            )
        }
        Text(
            text = title,
            color = M3Expressive.TextPrimary,
            fontSize = M3Expressive.FontCardTitle,
            fontWeight = M3Expressive.WeightCardTitle,
            letterSpacing = M3Expressive.TrackCardTitle
        )
        if (subtitle != null) {
            Text(
                text = subtitle,
                color = M3Expressive.TextSecondary,
                fontSize = M3Expressive.FontSubtext
            )
        }
    }
}

/**
 * Ghost button — the flat instrument control. 48dp minimum height,
 * [M3Expressive.GhostButtonShape] 6dp corners, Medium label, ripple +
 * haptic tick + 3 percent press shrink (instant snap, 110ms Exit settle).
 *
 *  • Normal — [M3Expressive.SurfaceCard] plate + 1dp hairline; on press
 *    the fill steps to [M3Expressive.PressFill] via a 70ms/110ms color
 *    tween (Enter in / Exit out).
 *  • [emphasis] = true — the primary CTA: white slab
 *    ([M3Expressive.TextPrimary] fill) with [M3Expressive.OnAccent] ink.
 *    Its press feedback is the 0.97 scale snap alone — the slab never
 *    inverts.
 */
@Composable
fun GhostButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    emphasis: Boolean = false,
    icon: ImageVector? = null,
    enabled: Boolean = true
) {
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val tick = rememberHapticTick()
    val containerColor by animateColorAsState(
        targetValue = when {
            emphasis -> M3Expressive.TextPrimary
            pressed -> M3Expressive.PressFill
            else -> M3Expressive.SurfaceCard
        },
        animationSpec = tween(
            durationMillis = if (pressed) GlassMotion.DurationPressIn else GlassMotion.DurationPressOut,
            easing = if (pressed) GlassMotion.Enter else GlassMotion.Exit
        ),
        label = "ghostFill"
    )
    Button(
        enabled = enabled,
        onClick = { tick(); onClick() },
        modifier = modifier
            .heightIn(min = M3Expressive.TouchTargetMin)
            .pressScale(interactionSource, 0.97f),
        shape = M3Expressive.GhostButtonShape,
        colors = ButtonDefaults.buttonColors(
            containerColor = containerColor,
            contentColor = if (emphasis) M3Expressive.OnAccent else M3Expressive.TextPrimary
        ),
        border = if (emphasis) null
        else BorderStroke(M3Expressive.BorderWidth, GlassHairlineBrush),
        elevation = null,
        interactionSource = interactionSource,
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 10.dp)
    ) {
        if (icon != null) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
                tint = if (emphasis) M3Expressive.OnAccent else M3Expressive.TextPrimary
            )
            Spacer(Modifier.width(8.dp))
        }
        Text(
            text = text,
            color = if (emphasis) M3Expressive.OnAccent else M3Expressive.TextPrimary,
            fontSize = 14.sp,
            fontWeight = M3Expressive.WeightBadge,
            letterSpacing = 0.1.sp
        )
    }
}

/**
 * Copyable monospace snippet chip — 13sp `FontFamily.Monospace` on a
 * [M3Expressive.SurfaceCard] plate, 4dp corners, 1dp hairline, h10/v6
 * padding, ellipsized single line, trailing [OmniIcons.Copy] affordance
 * when [onCopy] != null; whole chip is clickable (48dp minimum touch
 * target, instant press shrink + ripple + haptic).
 * Clipboard + toast live with the caller.
 */
@Composable
fun MonoChip(text: String, onCopy: (() -> Unit)? = null) {
    val interactionSource = remember { MutableInteractionSource() }
    val tick = rememberHapticTick()
    Row(
        modifier = Modifier
            .heightIn(min = M3Expressive.TouchTargetMin)
            .pressScale(interactionSource, 0.96f)
            .clip(M3Expressive.ChipShapeMono)
            .background(M3Expressive.SurfaceCard)
            .border(M3Expressive.BorderWidth, GlassHairlineBrush, M3Expressive.ChipShapeMono)
            .clickable(
                interactionSource = interactionSource,
                indication = LocalIndication.current,
                enabled = onCopy != null
            ) { tick(); onCopy?.invoke() }
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = text,
            fontFamily = FontFamily.Monospace,
            fontSize = M3Expressive.FontMono,
            color = M3Expressive.TextPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        if (onCopy != null) {
            Spacer(Modifier.width(8.dp))
            Icon(
                imageVector = OmniIcons.Copy,
                contentDescription = "Copy",
                tint = M3Expressive.TextSecondary,
                modifier = Modifier.size(16.dp)
            )
        }
    }
}

/**
 * Automation-service row — 56dp minimum height with instant press shrink.
 * Leading monoline icon (20dp, state-tinted) inside a 36dp
 * [M3Expressive.SurfaceCardElevated] box with 6dp corners; name 14sp
 * Medium; [StatusBadge] (4dp); trailing 48dp [OmniIcons.ChevronRight]
 * button. Whole row is clickable → [onAction] (ripple + haptic).
 */
@Composable
fun ServiceRow(
    icon: ImageVector,
    name: String,
    state: BadgeState,
    onAction: () -> Unit
) {
    val rowInteraction = remember { MutableInteractionSource() }
    val tick = rememberHapticTick()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .pressScale(rowInteraction, 0.97f)
            .clickable(
                interactionSource = rowInteraction,
                indication = LocalIndication.current,
                onClick = { tick(); onAction() }
            ),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(36.dp)
                .clip(M3Expressive.IconBoxShape)
                .background(M3Expressive.SurfaceCardElevated)
                .border(M3Expressive.BorderWidth, GlassHairlineBrush, M3Expressive.IconBoxShape),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (state == BadgeState.ACTIVE || state == BadgeState.GRANTED || state == BadgeState.READY) {
                    M3Expressive.StatusActive
                } else {
                    M3Expressive.StatusMuted
                },
                modifier = Modifier.size(20.dp)
            )
        }
        Spacer(Modifier.width(12.dp))
        Text(
            text = name,
            color = M3Expressive.TextPrimary,
            fontSize = 14.sp,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.weight(1f)
        )
        Spacer(Modifier.width(8.dp))
        StatusBadge(text = state.name, state = state)
        IconButton(
            onClick = onAction,
            modifier = Modifier.size(M3Expressive.TouchTargetMin)
        ) {
            Icon(
                imageVector = OmniIcons.ChevronRight,
                contentDescription = "Open $name settings",
                tint = M3Expressive.TextSecondary
            )
        }
    }
}

/**
 * Compact telemetry pill — 4dp corners on a [M3Expressive.SurfaceCard]
 * plate, 1dp hairline, h10/v4 padding; label 11sp `TextSecondary` +
 * value 11sp Medium. Non-interactive.
 */
@Composable
fun StatPill(label: String, value: String) {
    Row(
        modifier = Modifier
            .clip(M3Expressive.ChipShapeMono)
            .background(M3Expressive.SurfaceCard)
            .border(M3Expressive.BorderWidth, GlassHairlineBrush, M3Expressive.ChipShapeMono)
            .padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Text(
            text = label,
            color = M3Expressive.TextSecondary,
            fontSize = M3Expressive.FontBadge
        )
        Text(
            text = value,
            color = M3Expressive.TextPrimary,
            fontSize = M3Expressive.FontBadge,
            fontWeight = M3Expressive.WeightBadge
        )
    }
}

/**
 * Termux bridge status pill — flat 4dp plate with a hairline and an 8dp
 * state dot (`StatusActive` when [ready], else `StatusMuted`) +
 * "Termux Bridge: Ready/Offline" 11sp Medium; instant press shrink +
 * ripple + haptic; clicking opens the Advanced tab via [onClick].
 */
@Composable
fun TermuxBridgeChip(ready: Boolean, onClick: () -> Unit) {
    val interactionSource = remember { MutableInteractionSource() }
    val tick = rememberHapticTick()
    Row(
        modifier = Modifier
            .heightIn(min = M3Expressive.TouchTargetMin)
            .pressScale(interactionSource, 0.95f)
            .clip(M3Expressive.ChipShapeMono)
            .background(M3Expressive.SurfaceCard)
            .border(M3Expressive.BorderWidth, GlassHairlineBrush, M3Expressive.ChipShapeMono)
            .clickable(
                interactionSource = interactionSource,
                indication = LocalIndication.current,
                onClick = { tick(); onClick() }
            )
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Box(
            modifier = Modifier
                .size(8.dp)
                .background(
                    color = if (ready) M3Expressive.StatusActive else M3Expressive.StatusMuted,
                    shape = CircleShape
                )
        )
        Text(
            text = "Termux Bridge: ${if (ready) "Ready" else "Offline"}",
            color = M3Expressive.TextSecondary,
            fontSize = M3Expressive.FontBadge,
            fontWeight = M3Expressive.WeightBadge,
            letterSpacing = M3Expressive.TrackBadge
        )
    }
}

/**
 * Floating action dock — a flat OmniInstrument chrome plate (12dp
 * [M3Expressive.DockShape], hairline — see [GlassPanel]) holding the
 * dashboard's one hero action and two plate icon actions:
 *
 *  • Torch — the accent moment: OFF it is a quiet [M3Expressive.SurfaceCard]
 *    plate with a hairline; ON it flips to a solid
 *    [M3Expressive.SignalIndigo] fill with an [M3Expressive.OnAccent] bold
 *    label and a 1dp [M3Expressive.BorderStrong] edge (live = orange).
 *  • Screenshot ([OmniIcons.Screenshot]) and Lock ([OmniIcons.Lock]) —
 *    48dp plate icon buttons.
 *
 * The caller applies the bottom offset (above the navigation rail).
 */
@Composable
fun FloatingActionDock(
    torchOn: Boolean,
    onToggleTorch: () -> Unit,
    onScreenshot: () -> Unit,
    onLock: () -> Unit,
    modifier: Modifier = Modifier
) {
    GlassPanel(
        shape = M3Expressive.DockShape,
        modifier = modifier
    ) {
        Row(
            modifier = Modifier.padding(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // ── Torch: solid-accent hero plate when ON (the one accent) ──
            val torchInteraction = remember { MutableInteractionSource() }
            val torchTick = rememberHapticTick()
            Box(
                modifier = Modifier
                    .heightIn(min = M3Expressive.TouchTargetMin)
                    .pressScale(torchInteraction, 0.90f)
                    .background(
                        color = if (torchOn) M3Expressive.SignalIndigo else M3Expressive.SurfaceCard,
                        shape = M3Expressive.GhostButtonShape
                    )
                    .border(
                        width = M3Expressive.BorderWidth,
                        color = if (torchOn) M3Expressive.BorderStrong else M3Expressive.BorderSubtle,
                        shape = M3Expressive.GhostButtonShape
                    )
                    .clickable(
                        interactionSource = torchInteraction,
                        indication = LocalIndication.current,
                        onClick = { torchTick(); onToggleTorch() }
                    )
                    .padding(horizontal = 22.dp, vertical = 12.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "Torch",
                    color = if (torchOn) M3Expressive.OnAccent else M3Expressive.TextPrimary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 0.3.sp
                )
            }
            Spacer(Modifier.width(10.dp))
            // ── Screenshot: plate icon button ───────────────────────────
            GlassIconButton(onClick = onScreenshot, description = "Screenshot") {
                Icon(
                    imageVector = OmniIcons.Screenshot,
                    contentDescription = null,
                    tint = M3Expressive.TextSecondary
                )
            }
            Spacer(Modifier.width(6.dp))
            // ── Lock: plate icon button ──────────────────────────────────
            GlassIconButton(onClick = onLock, description = "Lock screen") {
                Icon(
                    imageVector = OmniIcons.Lock,
                    contentDescription = null,
                    tint = M3Expressive.TextSecondary
                )
            }
        }
    }
}

/**
 * 48dp plate icon button — [M3Expressive.GlassTint] fill, 6dp corners,
 * 1dp hairline, instant press shrink, ripple, haptic.
 */
@Composable
private fun GlassIconButton(
    onClick: () -> Unit,
    description: String,
    content: @Composable () -> Unit
) {
    val interactionSource = remember { MutableInteractionSource() }
    val tick = rememberHapticTick()
    Box(
        modifier = Modifier
            .size(M3Expressive.TouchTargetMin)
            .pressScale(interactionSource, 0.88f)
            .clip(M3Expressive.GhostButtonShape)
            .background(M3Expressive.GlassTint)
            .border(
                M3Expressive.BorderWidth,
                GlassHairlineBrush,
                M3Expressive.GhostButtonShape
            )
            .clickable(
                interactionSource = interactionSource,
                indication = LocalIndication.current,
                onClick = { tick(); onClick() }
            ),
        contentAlignment = Alignment.Center
    ) {
        content()
    }
}

/**
 * Status-colored 8dp live dot with a calm alpha breathe (repeating fade,
 * reduced-motion fallback: when
 * `Settings.Global.ANIMATOR_DURATION_SCALE == 0f` the dot is static at
 * full opacity — state is conveyed by color alone).
 */
@Composable
fun PulseDot(color: Color, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val reducedMotion = Settings.Global.getFloat(
        context.contentResolver,
        Settings.Global.ANIMATOR_DURATION_SCALE,
        1f
    ) == 0f
    val alpha: Float = if (reducedMotion) {
        1f
    } else {
        rememberInfiniteTransition(label = "pulse-dot")
            .animateFloat(
                initialValue = 0.5f,
                targetValue = 1f,
                animationSpec = infiniteRepeatable(
                    animation = tween(durationMillis = 1500, easing = LinearEasing),
                    repeatMode = RepeatMode.Reverse
                ),
                label = "pulse-dot-alpha"
            ).value
    }
    Box(
        modifier = modifier
            .size(8.dp)
            .alpha(alpha)
            .background(color, CircleShape)
    )
}
