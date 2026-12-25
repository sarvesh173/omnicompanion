package com.personal.omnicompanion.ui

/**
 * OmniCompanion v6.1 — Dashboard tab (Liquid Glass × M3 Expressive).
 *
 * Exactly five content pieces: HeroCard → TermuxBridgeChip → PermissionsCard →
 * DeviceAdminCard → AutomationServicesCard, scrolling beneath the floating
 * glass action dock and the glass navigation pill. All styling comes from
 * [M3Expressive] tokens + the Glass kit (docs/DESIGN_SYSTEM.md v2);
 * shared components live in ui/Common.kt.
 *
 * Service-row icons come from the in-house OmniIcons monoline set
 * (ui/OmniIcons.kt): Accessibility, Keyboard (IME), Shell (Shizuku),
 * Terminal (Termux).
 */

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.animateContentSize
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.unit.dp

/** Dashboard snapshot — owned and recomputed by MainActivity (ARCHITECTURE.md §2.7). */
data class DashboardUiState(
    val serverRunning: Boolean,
    val port: Int = 8788,
    val permissionsGranted: Int,
    val permissionsTotal: Int,
    val adminActive: Boolean,
    val a11yConnected: Boolean,
    val imeEnabled: Boolean,
    val shizukuReady: Boolean,
    val termuxReady: Boolean,
    val torchOn: Boolean,
    val systemAnimationsOff: Boolean = false,
    val battery: Int? = null,
    val network: String? = null,
    val deviceName: String = "",
    val shizukuRootMode: Boolean = false,
    val rootReady: Boolean = false,
    val autoStartEnabled: Boolean = false
)

/** Dashboard user intents — clipboard copy, SuperGrant, deep links, dock actions. */
data class DashboardActions(
    val copyAdbForward: () -> Unit,
    val runSuperGrant: () -> Unit,
    val onAdminActivate: () -> Unit,
    val onAdminManage: () -> Unit,
    val openAccessibility: () -> Unit,
    val openIme: () -> Unit,
    val openShizuku: () -> Unit,
    val openTermux: () -> Unit,
    val toggleTorch: () -> Unit,
    val takeScreenshot: () -> Unit,
    val lockScreen: () -> Unit,
    val fixAnimations: () -> Unit,
    val refresh: () -> Unit,
    val toggleStopService: () -> Unit = {},
    val toggleAutoStart: () -> Unit = {}
)

@Composable
fun DashboardTab(state: DashboardUiState, actions: DashboardActions) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(M3Expressive.CanvasBg)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(
                    start = M3Expressive.ScreenHorizontalPadding,
                    end = M3Expressive.ScreenHorizontalPadding,
                    top = 12.dp,
                    // v6.4: measured above the system nav inset (see
                    // M3Expressive chrome-clearance notes) — clears the
                    // floating dock AND the navigation rail in every
                    // nav mode (gesture / 3-button).
                    bottom = M3Expressive.DashboardContentClearance
                ),
            verticalArrangement = Arrangement.spacedBy(M3Expressive.CardSpacing)
        ) {
            HeroCard(state, actions)
            TermuxBridgeChip(ready = state.termuxReady, onClick = actions.openTermux)
            if (state.systemAnimationsOff) {
                MotionDoctorCard(onFix = actions.fixAnimations)
            }
            PermissionsCard(state, actions)
            DeviceAdminCard(state, actions)
            AutomationServicesCard(state, actions)
        }
        FloatingActionDock(
            torchOn = state.torchOn,
            onToggleTorch = actions.toggleTorch,
            onScreenshot = actions.takeScreenshot,
            onLock = actions.lockScreen,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                // v6.4: dock bottom above the system nav inset — always
                // 8dp clear of the navigation rail, 3-button or gesture.
                .padding(bottom = M3Expressive.DockClearance)
        )
    }
}

/** 28dp hero card — elevated surface, hairline rim, cool glow, pulse moment. */
@Composable
private fun HeroCard(
    state: DashboardUiState,
    actions: DashboardActions,
    modifier: Modifier = Modifier
) {
    Card(
        shape = M3Expressive.CardShapeHero,
        colors = CardDefaults.cardColors(containerColor = M3Expressive.SurfaceCardElevated),
        modifier = modifier
            .fillMaxWidth()
            .shadow(
                elevation = 18.dp,
                shape = M3Expressive.CardShapeHero,
                ambientColor = M3Expressive.GlowCool.copy(alpha = 0.30f),
                spotColor = M3Expressive.GlowCool.copy(alpha = 0.42f)
            )
            .border(M3Expressive.BorderWidth, GlassHairlineBrush, M3Expressive.CardShapeHero)
    ) {
        // OmniMotion signature — the OmniSignal ribbon across the hero crown.
        Box(
            Modifier
                .fillMaxWidth()
                .height(4.dp)
                .background(OmniSignalBrush)
        )
        Column(Modifier.padding(M3Expressive.CardInnerPadding)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                PulseDot(if (state.serverRunning) M3Expressive.StatusActive else M3Expressive.StatusMuted)
                Spacer(Modifier.width(10.dp))
                Text(
                    text = if (state.serverRunning) "OmniCompanion Active" else "OmniCompanion Offline",
                    fontSize = M3Expressive.FontHeader,
                    fontWeight = M3Expressive.WeightHeader,
                    letterSpacing = M3Expressive.TrackHeader,
                    color = M3Expressive.TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                StatusBadge(
                    text = if (state.serverRunning) "ACTIVE" else "OFFLINE",
                    state = if (state.serverRunning) BadgeState.ACTIVE else BadgeState.OFF
                )
            }
            Spacer(Modifier.height(4.dp))
            Text(
                text = "Port :${state.port} • Tailscale / LAN Ready" + (if (state.deviceName.isNotBlank()) " • ${state.deviceName}" else ""),
                fontSize = M3Expressive.FontSubtext,
                color = M3Expressive.TextSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(12.dp))
            MonoChip(
                text = "adb forward tcp:${state.port} tcp:${state.port}",
                onCopy = { actions.copyAdbForward() }
            )
            val telemetry = listOfNotNull(
                state.battery?.let { level -> "$level%" },
                state.network
            ).joinToString(separator = " • ")
            if (telemetry.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                Text(
                    text = telemetry,
                    fontSize = M3Expressive.FontBadge,
                    letterSpacing = M3Expressive.TrackBadge,
                    color = M3Expressive.TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(Modifier.height(10.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                GhostButton(
                    text = if (state.serverRunning) "Stop service" else "Start loading",
                    icon = if (state.serverRunning) OmniIcons.Stop else OmniIcons.Play,
                    onClick = actions.toggleStopService,
                    emphasis = true,
                    modifier = Modifier.weight(1f)
                )
                GhostButton(
                    text = if (state.autoStartEnabled) "Auto-start: ON" else "Auto-start: OFF",
                    icon = OmniIcons.Power,
                    onClick = actions.toggleAutoStart,
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

/** 24dp card — expressive big X/Y stat + wavy progress + SuperGrant CTA. */
@Composable
private fun PermissionsCard(
    state: DashboardUiState,
    actions: DashboardActions,
    modifier: Modifier = Modifier
) {
    val granted = state.permissionsGranted
    val total = state.permissionsTotal
    val complete = total > 0 && granted >= total
    Card(
        shape = M3Expressive.CardShape,
        colors = CardDefaults.cardColors(containerColor = M3Expressive.SurfaceCard),
        modifier = modifier
            .fillMaxWidth()
            .border(M3Expressive.BorderWidth, GlassHairlineBrush, M3Expressive.CardShape)
    ) {
        Column(Modifier.padding(M3Expressive.CardInnerPadding).animateContentSize(tween(220))) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                SectionHeader("Permissions")
                Spacer(Modifier.weight(1f))
                StatusBadge(
                    text = if (complete) "READY" else "$granted/$total",
                    state = if (complete) BadgeState.READY else BadgeState.PENDING
                )
            }
            Spacer(Modifier.height(12.dp))
            Row(
                verticalAlignment = Alignment.Bottom,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = "$granted/$total",
                    fontSize = M3Expressive.FontStat,
                    fontWeight = M3Expressive.WeightStat,
                    letterSpacing = M3Expressive.TrackStat,
                    color = M3Expressive.TextPrimary
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "Permissions Ready",
                    fontSize = M3Expressive.FontSubtext,
                    color = M3Expressive.TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(bottom = 4.dp)
                )
            }
            Spacer(Modifier.height(12.dp))
            WavyProgress(progress = if (total > 0) granted.toFloat() / total else 0f)
            AnimatedVisibility(
                visible = !complete,
                enter = fadeIn(tween(220)) + slideInVertically(tween(220)) { it / 4 }
            ) {
                Spacer(Modifier.height(12.dp))
                GhostButton(
                    text = "Run SuperGrant",
                    icon = OmniIcons.Bolt,
                    onClick = actions.runSuperGrant,
                    emphasis = true
                )
            }
        }
    }
}

/** 24dp card — device-admin persistence state with ACTIVATE / MANAGE intent. */
@Composable
private fun DeviceAdminCard(
    state: DashboardUiState,
    actions: DashboardActions,
    modifier: Modifier = Modifier
) {
    Card(
        shape = M3Expressive.CardShape,
        colors = CardDefaults.cardColors(containerColor = M3Expressive.SurfaceCard),
        modifier = modifier
            .fillMaxWidth()
            .border(M3Expressive.BorderWidth, GlassHairlineBrush, M3Expressive.CardShape)
    ) {
        Column(Modifier.padding(M3Expressive.CardInnerPadding)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                SectionHeader("Device Admin")
                Spacer(Modifier.weight(1f))
                StatusBadge(
                    text = if (state.adminActive) "ACTIVE" else "INACTIVE",
                    state = if (state.adminActive) BadgeState.ACTIVE else BadgeState.OFF
                )
            }
            Spacer(Modifier.height(4.dp))
            Text(
                text = "Prevents background kill and maintains bridge persistence.",
                fontSize = M3Expressive.FontSubtext,
                color = M3Expressive.TextSecondary
            )
            Spacer(Modifier.height(12.dp))
            GhostButton(
                text = if (state.adminActive) "MANAGE" else "ACTIVATE",
                onClick = if (state.adminActive) actions.onAdminManage else actions.onAdminActivate
            )
        }
    }
}

/** 24dp card — the four automation services, each row deep-links to its settings. */
@Composable
private fun AutomationServicesCard(
    state: DashboardUiState,
    actions: DashboardActions,
    modifier: Modifier = Modifier
) {
    Card(
        shape = M3Expressive.CardShape,
        colors = CardDefaults.cardColors(containerColor = M3Expressive.SurfaceCard),
        modifier = modifier
            .fillMaxWidth()
            .border(M3Expressive.BorderWidth, GlassHairlineBrush, M3Expressive.CardShape)
    ) {
        Column(Modifier.padding(M3Expressive.CardInnerPadding)) {
            SectionHeader("Automation Services", "Core services for agent control")
            Spacer(Modifier.height(12.dp))
            ServiceRow(
                icon = OmniIcons.Accessibility,
                name = "Accessibility",
                state = if (state.a11yConnected) BadgeState.READY else BadgeState.OFF,
                onAction = actions.openAccessibility
            )
            ServiceRow(
                icon = OmniIcons.Keyboard,
                name = "IME",
                state = if (state.imeEnabled) BadgeState.READY else BadgeState.OFF,
                onAction = actions.openIme
            )
            ServiceRow(
                icon = OmniIcons.Shell,
                name = if (!state.shizukuReady) "Shizuku" else if (state.shizukuRootMode) "Shizuku (root)" else "Shizuku (ADB)",
                state = if (state.shizukuReady) BadgeState.READY else BadgeState.OFF,
                onAction = actions.openShizuku
            )
            ServiceRow(
                icon = OmniIcons.Terminal,
                name = "Termux",
                state = if (state.termuxReady) BadgeState.READY else BadgeState.OFF,
                onAction = actions.openTermux
            )
        }
    }
}

/**
 * v6.2.0 Motion Doctor — shown only when the phone's system animation scale
 * is 0 (battery-saver ROMs). Explains the root cause, guarantees that
 * OmniMotion instant feedback still works, and offers the one-tap Shizuku
 * fix (animator / transition / window scales → 1.0).
 */
@Composable
private fun MotionDoctorCard(onFix: () -> Unit, modifier: Modifier = Modifier) {
    Card(
        shape = M3Expressive.CardShape,
        colors = CardDefaults.cardColors(containerColor = M3Expressive.SurfaceCard),
        modifier = modifier
            .fillMaxWidth()
            .border(M3Expressive.BorderWidth, GlassHairlineBrush, M3Expressive.CardShape)
    ) {
        Column(Modifier.padding(M3Expressive.CardInnerPadding)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                SectionHeader("Motion Doctor", "System animations are disabled")
                Spacer(Modifier.weight(1f))
                StatusBadge(text = "FIX ME", state = BadgeState.PENDING)
            }
            Spacer(Modifier.height(4.dp))
            Text(
                text = "The phone's animator duration scale is 0 — Android then kills " +
                        "every animation (battery-saver ROMs like Vivo iManager do this). " +
                        "OmniMotion instant feedback is active regardless, but springs, " +
                        "ripples and transitions need animations ON.",
                fontSize = M3Expressive.FontSubtext,
                color = M3Expressive.TextSecondary
            )
            Spacer(Modifier.height(12.dp))
            GhostButton(text = "Enable animations (Shizuku)", onClick = onFix, emphasis = true)
        }
    }
}
