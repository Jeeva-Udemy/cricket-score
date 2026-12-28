package com.example.cricketscorer.ui

import com.example.cricketscorer.data.TestMode
import androidx.compose.foundation.layout.Spacer
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.SportsCricket
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.cricketscorer.sync.CloudSync
import com.example.cricketscorer.viewmodel.LiveMatchesViewModel

/** All matches being played right now, visible to every phone with the app. */
@Composable
fun LiveMatchesScreen(viewModel: LiveMatchesViewModel, onNavigateBack: () -> Unit, onOpenMatch: (code: String) -> Unit) {
    val state by viewModel.state.collectAsState()
    val context = LocalContext.current
    val withTests = remember { TestMode.isAdmin(context) }
    DisposableEffect(Unit) {
        viewModel.start(withTests)
        onDispose { viewModel.stop() }
    }
    Column(Modifier.fillMaxSize()) {
        ScreenBar("Live matches", onBack = onNavigateBack)
        RefreshBox(refreshing = state.loading && state.matches.isNotEmpty(), onRefresh = { viewModel.start(withTests) }) { when {
            state.loading && state.matches.isEmpty() -> LoadingRows(count = 3, rowHeight = 150)
            state.error != null && state.matches.isEmpty() ->
                EmptyState(Icons.Default.CloudOff, "Couldn't load live matches", "Check your internet and try again.", "Try again") { viewModel.start(withTests) }
            state.matches.isEmpty() ->
                EmptyState(Icons.Default.SportsCricket, "No live matches right now", "Matches show here for everyone while they are being played.")
            else -> LazyColumn(
                Modifier.fillMaxSize(), contentPadding = PaddingValues(PagePadding), verticalArrangement = Arrangement.spacedBy(12.dp)
            ) { items(state.matches, key = { it.code }) { LiveMatchCard(it) { onOpenMatch(it.code) } } }
        } }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LiveMatchCard(m: CloudSync.LiveMatchSummary, onClick: () -> Unit) {
    WicktCard(onClick = onClick) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            LiveTag()
            if (TestMode.isTestCode(m.code)) TestTag()
            Spacer(Modifier.weight(1f))
            QuietText("${m.totalOvers} overs")
        }
        if (m.innings.isEmpty()) Text("${m.teamA} vs ${m.teamB}", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        m.innings.forEach { i -> ScoreLine(i.team + if (i.isSuperOver) " (Super Over)" else "", "${i.runs}/${i.wickets}", i.overs, bold = i == m.innings.last()) }
        if (m.innings.size == 1) QuietText("vs " + if (m.innings[0].team == m.teamA) m.teamB else m.teamA)

        val live = m.innings.lastOrNull()
        val need = m.target?.let { it - (live?.runs ?: 0) } ?: 0
        if (live != null && need > 0) {
            val balls = (if (live.isSuperOver) 6 else m.totalOvers * 6) - ballsOf(live.overs)
            Text("${live.team} need $need from $balls balls", color = MaterialTheme.colorScheme.tertiary, fontWeight = FontWeight.Bold)
        }
        if (m.striker.isNotBlank()) QuietText("${m.striker} * and ${m.nonStriker} batting, ${m.bowler} bowling")
        if (m.recentBalls.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            m.recentBalls.forEach { BallBadge(it, kindOfLabel(it)) }
        }
    }
}

/** "15.2" overs -> 92 balls. */
private fun ballsOf(overs: String): Int =
    (overs.substringBefore('.').toIntOrNull() ?: 0) * 6 + (overs.substringAfter('.', "0").toIntOrNull() ?: 0)
