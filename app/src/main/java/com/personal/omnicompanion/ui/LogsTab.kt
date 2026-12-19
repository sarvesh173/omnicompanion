@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package com.personal.omnicompanion.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * LogsTab — the live log console over the AppLogEngine ring buffer.
 *
 * Pure presentational tab: [LogsUiState]/[LogsActions] are owned by
 * MainActivity (which collects AppLogEngine.flow and builds the [LogEntry]
 * list); severity filtering may be applied by the host or defensively
 * re-applied here. Rendered monospace lines follow the "HH:mm:ss [TAG]
 * message" console convention, colored by severity per the M3-Expressive
 * token kit (docs/DESIGN_SYSTEM.md §5/§9).
 */

data class LogEntry(
    val timeMs: Long,
    val severity: String,
    val tag: String,
    val message: String
)

data class LogsUiState(
    val entries: List<LogEntry>,
    val filter: String = "ALL",
    val autoScroll: Boolean = true,
    val lastCrash: String? = null
)

data class LogsActions(
    val setFilter: (String) -> Unit,
    val toggleAutoScroll: () -> Unit,
    val clear: () -> Unit,
    val shareReport: () -> Unit = {},
    val copyAll: () -> Unit
)

@Composable
fun LogsTab(state: LogsUiState, actions: LogsActions) {
    val listState = rememberLazyListState()
    val timeFormat = remember { SimpleDateFormat("HH:mm:ss", Locale.US) }
    val visible = remember(state.entries, state.filter) {
        if (state.filter.equals("ALL", ignoreCase = true)) {
            state.entries
        } else {
            state.entries.filter { it.severity.equals(state.filter, ignoreCase = true) }
        }
    }

    LaunchedEffect(visible.size, state.autoScroll) {
        if (state.autoScroll && visible.isNotEmpty()) {
            listState.animateScrollToItem(visible.lastIndex)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(M3Expressive.CanvasBg)
            .padding(bottom = M3Expressive.NavContentClearance),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = M3Expressive.ScreenHorizontalPadding)
                .padding(top = 16.dp)
        ) {
            TabHeader(title = "Live Logs", subtitle = "AppLogEngine ring buffer · 400 most recent")
            Spacer(modifier = Modifier.height(8.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("ALL", "INFO", "WARN", "ERROR").forEach { level ->
                    FilterChip(
                        selected = state.filter.equals(level, ignoreCase = true),
                        onClick = { actions.setFilter(level) },
                        shape = M3Expressive.GhostButtonShape,
                        border = BorderStroke(M3Expressive.BorderWidth, GlassHairlineBrush),
                        label = { Text(text = level) }
                    )
                }
                FilterChip(
                    selected = state.autoScroll,
                    onClick = actions.toggleAutoScroll,
                    shape = M3Expressive.GhostButtonShape,
                    border = BorderStroke(M3Expressive.BorderWidth, GlassHairlineBrush),
                    label = { Text(text = "AUTO-SCROLL") }
                )
            }
        }
        LazyColumn(
            state = listState,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(horizontal = M3Expressive.ScreenHorizontalPadding),
            contentPadding = PaddingValues(bottom = 8.dp)
        ) {
            items(visible) { entry ->
                Text(
                    text = "${timeFormat.format(Date(entry.timeMs))} [${entry.tag}] ${entry.message}",
                    fontFamily = FontFamily.Monospace,
                    fontSize = M3Expressive.FontBadge,
                    color = severityColor(entry.severity),
                    modifier = Modifier.padding(vertical = 2.dp)
                )
            }
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = M3Expressive.ScreenHorizontalPadding),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            GhostButton(text = "Clear", onClick = actions.clear)
            GhostButton(text = "Copy", onClick = actions.copyAll)
            GhostButton(
                text = "Share Report",
                onClick = actions.shareReport,
                modifier = Modifier.weight(1f)
            )
        }
        state.lastCrash?.let { crash -> LastCrashCard(crash = crash) }
    }
}

// --------------------------------------------------------------------- //
// Last-crash block — previous-session stacktrace, scrollable
// --------------------------------------------------------------------- //

@Composable
private fun LastCrashCard(crash: String) {
    Card(
        shape = M3Expressive.CardShape,
        colors = CardDefaults.cardColors(containerColor = M3Expressive.SurfaceCard),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = M3Expressive.ScreenHorizontalPadding)
            .padding(bottom = 16.dp)
            .border(M3Expressive.BorderWidth, GlassHairlineBrush, M3Expressive.CardShape)
    ) {
        Column(
            modifier = Modifier.padding(M3Expressive.CardInnerPadding),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            SectionHeader(title = "Last Crash")
            Text(
                text = crash,
                fontFamily = FontFamily.Monospace,
                fontSize = M3Expressive.FontBadge,
                color = M3Expressive.TextSecondary,
                modifier = Modifier
                    .heightIn(max = 180.dp)
                    .verticalScroll(rememberScrollState())
            )
        }
    }
}

/** ERROR → StatusError, WARN → StatusWarning, everything else → TextSecondary. */
private fun severityColor(severity: String): Color = when (severity.uppercase(Locale.US)) {
    "ERROR" -> M3Expressive.StatusError
    "WARN" -> M3Expressive.StatusWarning
    else -> M3Expressive.TextSecondary
}
