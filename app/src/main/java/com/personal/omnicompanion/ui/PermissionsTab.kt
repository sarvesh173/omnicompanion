package com.personal.omnicompanion.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/**
 * OmniCompanion v6.0 — Permissions tab (Agent 3-h).
 *
 * Renders the full permission inventory of docs/PERMISSIONS_MATRIX.md
 * (121 declared / ~36 runtime-requestable / 21 special-access grants + the
 * Shizuku bridge): a header summary with the SuperGrant launcher, a Shizuku
 * card, the special-access card ([ServiceRow] per grant, tapping routes to
 * that grant's system-settings screen), one compact [Card] per
 * [PermissionCategory] (32dp monospace rows + tiny granted/denied badges),
 * and a trailing Refresh action.
 *
 * Structure: a single [LazyColumn] (no nested lazy-in-scroll) — one item per
 * card block, categories flattened to one item per category card. All
 * colors, type and shape values come from [M3Expressive]; shared widgets
 * ([StatusBadge], [SectionHeader], [GhostButton], [ServiceRow]) come from
 * ui/Common.kt (same package). Icons come from the in-house OmniIcons
 * monoline set (ui/OmniIcons.kt): Shield leads the special-access rows and
 * ChevronRight is the per-permission affordance.
 */

// ── Tab contracts (consumed by ui/MainActivity.kt) ─────────────────────────

/**
 * One declared permission. [special] marks special-access grants (matrix §3,
 * not runtime dialogs). [permission] is the full Android permission id
 * ("android.permission.CAMERA") used to launch the per-permission runtime
 * allow/deny dialog when the row is tapped (v6.1.3).
 */
data class PermissionRow(
    val name: String,
    val granted: Boolean,
    val special: Boolean = false,
    val permission: String = "",
    val toolsUnlocked: Int = 0,
    val hint: String = ""
)

/** A manifest category from PERMISSIONS_MATRIX.md §1 (Location, Telephony, Storage, …). */
data class PermissionCategory(
    val title: String,
    val subtitle: String? = null,
    val rows: List<PermissionRow>
)

/** One of the 21 special-access grants (matrix §3, v6.4 A→Z) — tapping opens its manual settings intent. */
data class SpecialAccessRow(val id: String, val label: String, val granted: Boolean)

data class PermissionsUiState(
    val granted: Int,
    val total: Int,
    val superGrantRunning: Boolean = false,
    val lastSuperGrantResult: String? = null,
    val categories: List<PermissionCategory>,
    val specialAccess: List<SpecialAccessRow>
)

data class PermissionsActions(
    val runSuperGrant: () -> Unit,
    val requestRuntime: () -> Unit,
    val requestPermission: (String) -> Unit,
    val openSpecial: (id: String) -> Unit,
    val openShizuku: () -> Unit,
    val openAppInfo: () -> Unit,
    val refresh: () -> Unit,
    val back: () -> Unit = {}
)

/** No-op used to give the SuperGrant button its disabled (running) visual. */
private val NoOp: () -> Unit = {}

// ── Tab ────────────────────────────────────────────────────────────────────

@Composable
fun PermissionsTab(state: PermissionsUiState, actions: PermissionsActions) {
    Box(Modifier.fillMaxSize().background(M3Expressive.CanvasBg)) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = M3Expressive.ScreenHorizontalPadding,
                top = 16.dp,
                end = M3Expressive.ScreenHorizontalPadding,
                bottom = M3Expressive.NavContentClearance
            ),
            verticalArrangement = Arrangement.spacedBy(M3Expressive.CardSpacing)
        ) {
            item(key = "permissions-header") { PermissionsHeader(state, actions) }
            item(key = "permissions-shizuku") { ShizukuCard(state, actions) }
            item(key = "permissions-special") { SpecialAccessCard(state, actions) }
            items(state.categories, key = { "category:" + it.title }) { category ->
                CategoryCard(category, actions.requestPermission)
            }
            item(key = "permissions-refresh") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally)
                ) {
                    GhostButton(text = "App Info", onClick = actions.openAppInfo)
                    GhostButton(text = "Refresh", onClick = actions.refresh)
                }
            }
        }
    }
}

// ── 1 · Header: X/Y granted, SuperGrant launcher, last result ──────────────

@Composable
private fun PermissionsHeader(state: PermissionsUiState, actions: PermissionsActions) {
    val allGranted = state.total > 0 && state.granted >= state.total
    val running = state.superGrantRunning
    Column(Modifier.fillMaxWidth()) {
        TabHeader(title = "Security & Permissions")
        Spacer(Modifier.height(12.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "${state.granted}/${state.total} Granted",
                fontSize = M3Expressive.FontStat,
                fontWeight = M3Expressive.WeightStat,
                letterSpacing = M3Expressive.TrackStat,
                color = M3Expressive.TextPrimary,
                modifier = Modifier.weight(1f)
            )
            StatusBadge(
                text = if (allGranted) "FULLY ARMED" else "IN PROGRESS",
                state = if (allGranted) BadgeState.ACTIVE else BadgeState.PENDING
            )
        }
        Spacer(Modifier.height(12.dp))
        WavyProgress(progress = if (state.total > 0) state.granted.toFloat() / state.total else 0f)
        AnimatedVisibility(
            visible = state.granted < state.total,
            enter = fadeIn(tween(220)) + slideInVertically(tween(220)) { it / 4 }
        ) {
            Spacer(Modifier.height(12.dp))
            GhostButton(
                text = "Request Missing Permissions",
                icon = OmniIcons.Bolt,
                onClick = actions.requestRuntime,
                modifier = Modifier.fillMaxWidth(),
                emphasis = true
            )
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                GhostButton(
                    text = if (running) "Granting…" else "Run SuperGrant",
                    icon = OmniIcons.Bolt,
                    onClick = if (running) NoOp else actions.runSuperGrant,
                    modifier = if (running) Modifier.alpha(0.5f) else Modifier,
                    emphasis = true
                )
                if (running) {
                    Spacer(Modifier.width(8.dp))
                    CircularProgressIndicator(
                        modifier = Modifier.size(20.dp),
                        strokeWidth = 2.dp,
                        color = M3Expressive.StatusActive
                    )
                }
            }
        }
        state.lastSuperGrantResult?.let { result ->
            Spacer(Modifier.height(8.dp))
            Text(
                text = result,
                fontSize = M3Expressive.FontMono,
                fontFamily = FontFamily.Monospace,
                color = M3Expressive.StatusActive,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

// ── 2 · Shizuku card ───────────────────────────────────────────────────────

@Composable
private fun ShizukuCard(state: PermissionsUiState, actions: PermissionsActions) {
    // Shizuku grant state is implied by the "shizuku" special-access row.
    val granted = state.specialAccess.firstOrNull {
        it.id.equals("shizuku", ignoreCase = true)
    }?.granted == true
    TabCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = "Shizuku",
                fontSize = M3Expressive.FontCardTitle,
                fontWeight = M3Expressive.WeightCardTitle,
                color = M3Expressive.TextPrimary,
                modifier = Modifier.weight(1f)
            )
            StatusBadge(
                text = if (granted) "GRANTED" else "OFF",
                state = if (granted) BadgeState.GRANTED else BadgeState.OFF
            )
        }
        Spacer(Modifier.height(4.dp))
        Text(
            text = "Privileged shell enables auto-grant of all permissions",
            fontSize = M3Expressive.FontSubtext,
            color = M3Expressive.TextSecondary
        )
        Spacer(Modifier.height(12.dp))
        GhostButton(text = "Open Shizuku", onClick = actions.openShizuku)
    }
}

// ── 3 · Special-access card (11 grants → manual settings intents) ──────────

@Composable
private fun SpecialAccessCard(state: PermissionsUiState, actions: PermissionsActions) {
    TabCard {
        SectionHeader(
            title = "Special Access",
            subtitle = "Grants that need system settings"
        )
        Spacer(Modifier.height(8.dp))
        state.specialAccess.forEach { row ->
            ServiceRow(
                OmniIcons.Shield,
                row.label,
                if (row.granted) BadgeState.GRANTED else BadgeState.OFF,
                { actions.openSpecial(row.id) }
            )
        }
    }
}

// ── 4 · Categorized permission list (one card per category) ────────────────

@Composable
private fun CategoryCard(category: PermissionCategory, onRequest: (String) -> Unit) {
    TabCard {
        SectionHeader(title = category.title, subtitle = category.subtitle)
        Spacer(Modifier.height(8.dp))
        category.rows.forEach { row -> PermissionRowItem(row, onRequest) }
    }
}

/**
 * v6.1.3 — interactive permission row. Tapping a runtime permission now
 * launches Android's own allow/deny dialog for exactly that permission
 * (granted rows toast "already granted"); special rows route to their
 * settings screens via the caller's [onRequest] router. 44dp minimum touch
 * target, bounded ripple, springy press, haptic tick, chevron affordance.
 */
@Composable
private fun PermissionRowItem(row: PermissionRow, onRequest: (String) -> Unit) {
    val interactionSource = remember { MutableInteractionSource() }
    val tick = rememberHapticTick()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 44.dp)
            .pressScale(interactionSource, 0.97f)
            .clip(M3Expressive.ChipShapeMono)
            .clickable(
                interactionSource = interactionSource,
                indication = LocalIndication.current
            ) { tick(); onRequest(row.permission.ifEmpty { row.name }) },
        verticalAlignment = Alignment.CenterVertically
    ) {
    Column(Modifier.weight(1f)) {
        Text(
            text = row.name,
            fontSize = M3Expressive.FontMono,
            fontFamily = FontFamily.Monospace,
            color = if (row.granted) M3Expressive.TextSecondary else M3Expressive.TextPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        if (row.toolsUnlocked > 0) {
            Text(
                text = "Unlocks ${row.toolsUnlocked} tools",
                fontSize = M3Expressive.FontSubtext,
                color = M3Expressive.TextTertiary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
    Spacer(Modifier.width(8.dp))
    StatusBadge(
        text = when {
            row.granted -> "GRANTED"
            row.special -> "SPECIAL"
            else -> "DENIED"
        },
        state = when {
            row.granted -> BadgeState.GRANTED
            row.special -> BadgeState.PENDING
            else -> BadgeState.OFF
        }
    )
    if (!row.granted) {
        Spacer(Modifier.width(4.dp))
        Text(
            text = "Grant →",
            fontSize = M3Expressive.FontSubtext,
            color = M3Expressive.StatusActive
        )
    }
    Spacer(Modifier.width(4.dp))
    Icon(
        imageVector = OmniIcons.ChevronRight,
        contentDescription = "Ask for ${row.name}",
        tint = M3Expressive.TextTertiary,
        modifier = Modifier.size(16.dp)
    )
    }
}

// ── Shared card recipe (DESIGN_SYSTEM.md R4) ──────────────────────────────

/** 24dp [M3Expressive.CardShape] card: SurfaceCard fill, gradient hairline stroke, 20dp inner padding. */
@Composable
private fun TabCard(content: @Composable () -> Unit) {
    Card(
        shape = M3Expressive.CardShape,
        colors = CardDefaults.cardColors(containerColor = M3Expressive.SurfaceCard),
        modifier = Modifier
            .fillMaxWidth()
            .border(M3Expressive.BorderWidth, GlassHairlineBrush, M3Expressive.CardShape)
    ) {
        Column(Modifier.padding(M3Expressive.CardInnerPadding)) {
            content()
        }
    }
}
