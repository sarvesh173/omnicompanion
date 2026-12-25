@file:OptIn(ExperimentalLayoutApi::class)

package com.personal.omnicompanion.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldColors
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * AdvancedTab (SPEC-056) — the overflow home for every power-user control
 * that used to crowd the v4.0 main dashboard: the Termux-hosted Local LLM
 * bridge, the 3-tier transport failover relay client and the Shizuku
 * privileged shell console.
 *
 * Pure presentational tab: [AdvancedUiState]/[AdvancedActions] are owned and
 * recomputed by MainActivity; this file binds buttons to the action lambdas
 * and renders whatever the state carries (LocalEdgeLlmBridge /
 * TransportFailoverManager / ShizukuBridge data funnelled in by the host).
 * Tokens and shared components come from the M3-Expressive kit
 * (docs/DESIGN_SYSTEM.md §5/§9).
 */

data class AdvancedUiState(
    val llmState: String,
    val llmEndpoint: String?,
    val lastLlmReply: String?,
    val transportState: String,
    val transportTier: String,
    val transportUrl: String?,
    val termuxReady: Boolean,
    val shizukuAlive: Boolean,
    val gatewaySummary: String? = null,
    val lastShellOutput: String? = null,
    val needle3Present: Boolean = false,
    val needle3Version: String? = null
)

data class AdvancedActions(
    val bootLlm: () -> Unit,
    val promptLlm: (String) -> Unit,
    val reconnectTransport: () -> Unit,
    val runShell: (String) -> Unit,
    val refresh: () -> Unit
)

@Composable
fun AdvancedTab(state: AdvancedUiState, actions: AdvancedActions) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(M3Expressive.CanvasBg)
            .verticalScroll(rememberScrollState())
            .padding(
                start = M3Expressive.ScreenHorizontalPadding,
                end = M3Expressive.ScreenHorizontalPadding,
                top = 16.dp,
                bottom = M3Expressive.NavContentClearance
            ),
        verticalArrangement = Arrangement.spacedBy(M3Expressive.CardSpacing)
    ) {
        AdvancedHeader(termuxReady = state.termuxReady, onRefresh = actions.refresh)
        LocalEdgeLlmCard(state = state, actions = actions)
        TransportCard(state = state, actions = actions)
        ShizukuShellCard(state = state, actions = actions)
    }
}

// --------------------------------------------------------------------- //
// Screen header — SectionHeader + TermuxBridgeChip-style summary pill
// --------------------------------------------------------------------- //

@Composable
private fun AdvancedHeader(termuxReady: Boolean, onRefresh: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        TabHeader(
            title = "Advanced / Termux",
            subtitle = "Local LLM, Gateway & Shell — moved off the main dashboard"
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Termux Bridge: ${if (termuxReady) "Ready" else "Not installed"}",
                fontSize = M3Expressive.FontBadge,
                fontWeight = M3Expressive.WeightBadge,
                letterSpacing = 0.5.sp,
                color = M3Expressive.TextSecondary,
                modifier = Modifier
                    .clip(M3Expressive.PillShape)
                    .background(M3Expressive.ButtonBgGhost)
                    .border(
                        M3Expressive.BorderWidth,
                        M3Expressive.BorderSubtle,
                        M3Expressive.PillShape
                    )
                    .padding(horizontal = 12.dp, vertical = 6.dp)
            )
            Spacer(modifier = Modifier.weight(1f))
            GhostButton(text = "Refresh", onClick = onRefresh)
        }
    }
}

// --------------------------------------------------------------------- //
// Local LLM card (Termux-hosted edge inference)
// --------------------------------------------------------------------- //

@Composable
private fun LocalEdgeLlmCard(state: AdvancedUiState, actions: AdvancedActions) {
    AdvancedCard {
        Column(
            modifier = Modifier.padding(M3Expressive.CardInnerPadding),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            SectionHeader(title = "Local LLM", subtitle = "Needle3 inbuilt + Termux edge inference")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                StatPill(label = "State", value = state.llmState)
                StatPill(label = "Endpoint", value = state.llmEndpoint ?: "—")
                StatPill(label = "Needle3", value = if (state.needle3Present) (state.needle3Version ?: "inbuilt") else "—")
            }
            state.lastLlmReply?.let { reply ->
                Text(
                    text = reply,
                    fontSize = M3Expressive.FontMono,
                    color = M3Expressive.TextSecondary,
                    maxLines = 4,
                    overflow = TextOverflow.Ellipsis
                )
            }
            var prompt by remember { mutableStateOf("") }
            TextField(
                value = prompt,
                onValueChange = { prompt = it },
                placeholder = {
                    Text(
                        text = "Ask the local model…",
                        fontSize = M3Expressive.FontSubtext,
                        color = M3Expressive.TextSecondary
                    )
                },
                textStyle = TextStyle(
                    fontSize = M3Expressive.FontSubtext,
                    color = M3Expressive.TextPrimary
                ),
                shape = M3Expressive.GhostButtonShape,
                colors = tokenFieldColors(),
                modifier = Modifier.fillMaxWidth()
            )
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                GhostButton(
                    text = "Send Prompt",
                    onClick = { if (prompt.isNotBlank()) actions.promptLlm(prompt) }
                )
                GhostButton(text = "Start loading", onClick = actions.bootLlm)
            }
        }
    }
}

// --------------------------------------------------------------------- //
// Transport failover card (3-tier relay client)
// --------------------------------------------------------------------- //

@Composable
private fun TransportCard(state: AdvancedUiState, actions: AdvancedActions) {
    AdvancedCard {
        Column(
            modifier = Modifier.padding(M3Expressive.CardInnerPadding),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            SectionHeader(title = "Transport Failover", subtitle = "3-tier relay client")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                StatPill(label = "State", value = state.transportState)
                StatPill(label = "Tier", value = state.transportTier)
                StatPill(label = "URL", value = state.transportUrl ?: "—")
            }
            state.gatewaySummary?.let { summary ->
                Text(
                    text = summary,
                    fontSize = M3Expressive.FontMono,
                    color = M3Expressive.TextSecondary,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis
                )
            }
            GhostButton(text = "Reconnect", onClick = actions.reconnectTransport)
        }
    }
}

// --------------------------------------------------------------------- //
// Shizuku shell card (privileged command runner)
// --------------------------------------------------------------------- //

@Composable
private fun ShizukuShellCard(state: AdvancedUiState, actions: AdvancedActions) {
    AdvancedCard {
        Column(
            modifier = Modifier.padding(M3Expressive.CardInnerPadding),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            SectionHeader(title = "Shizuku Shell", subtitle = "Privileged command runner")
            StatusBadge(
                text = if (state.shizukuAlive) "SHIZUKU ALIVE" else "SHIZUKU OFFLINE",
                state = if (state.shizukuAlive) BadgeState.ACTIVE else BadgeState.OFF
            )
            var command by remember { mutableStateOf("id") }
            TextField(
                value = command,
                onValueChange = { command = it },
                placeholder = {
                    Text(
                        text = "shell command",
                        fontFamily = FontFamily.Monospace,
                        fontSize = M3Expressive.FontMono,
                        color = M3Expressive.TextSecondary
                    )
                },
                textStyle = TextStyle(
                    fontFamily = FontFamily.Monospace,
                    fontSize = M3Expressive.FontMono,
                    color = M3Expressive.TextPrimary
                ),
                shape = M3Expressive.GhostButtonShape,
                colors = tokenFieldColors(),
                modifier = Modifier.fillMaxWidth()
            )
            GhostButton(
                text = "Run",
                onClick = { if (command.isNotBlank()) actions.runShell(command) }
            )
            state.lastShellOutput?.let { output ->
                Text(
                    text = output,
                    fontFamily = FontFamily.Monospace,
                    fontSize = M3Expressive.FontMono,
                    color = M3Expressive.TextSecondary,
                    maxLines = 6,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

// --------------------------------------------------------------------- //
// Shared internals
// --------------------------------------------------------------------- //

/** Card recipe per DESIGN_SYSTEM.md v2: 24dp shape, SurfaceCard fill, gradient hairline. */
@Composable
private fun AdvancedCard(content: @Composable () -> Unit) {
    Card(
        shape = M3Expressive.CardShape,
        colors = CardDefaults.cardColors(containerColor = M3Expressive.SurfaceCard),
        modifier = Modifier
            .fillMaxWidth()
            .border(M3Expressive.BorderWidth, GlassHairlineBrush, M3Expressive.CardShape)
    ) {
        content()
    }
}

/** Token-tinted TextField colors: SurfaceCard fill, active indicator + cursor. */
@Composable
private fun tokenFieldColors(): TextFieldColors = TextFieldDefaults.colors(
    focusedTextColor = M3Expressive.TextPrimary,
    unfocusedTextColor = M3Expressive.TextPrimary,
    focusedContainerColor = M3Expressive.SurfaceCard,
    unfocusedContainerColor = M3Expressive.SurfaceCard,
    focusedIndicatorColor = M3Expressive.GlowCool,
    unfocusedIndicatorColor = M3Expressive.BorderSubtle,
    focusedPlaceholderColor = M3Expressive.TextSecondary,
    unfocusedPlaceholderColor = M3Expressive.TextSecondary,
    cursorColor = M3Expressive.GlowCool
)
