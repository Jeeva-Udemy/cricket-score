package com.example.cricketscorer.ui

import com.example.cricketscorer.ui.theme.cricket
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.material.icons.filled.BarChart
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.cricketscorer.stats.OverallDashboardCalculator.DashboardData
import com.example.cricketscorer.stats.OverallDashboardCalculator.TeamRecord
import com.example.cricketscorer.stats.OverallDashboardCalculator.TopPlayer
import com.example.cricketscorer.viewmodel.OverallDashboardViewModel

/** Stats → Team dashboard: results by team, records, and the top ten players. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OverallDashboardScreen(viewModel: OverallDashboardViewModel, onNavigateBack: () -> Unit) {
    val data by viewModel.data.collectAsState()
    val loading by viewModel.loading.collectAsState()
    val days by viewModel.days.collectAsState()
    val selectedDay by viewModel.selectedDay.collectAsState()
    val refreshing by viewModel.refreshing.collectAsState()
    val cloudNote by viewModel.cloudNote.collectAsState()
    var tab by rememberSaveable { mutableIntStateOf(0) }

    Column(modifier = Modifier.fillMaxSize()) {
        ScreenBar("Team dashboard", onBack = onNavigateBack, subtitle = days.firstOrNull { it.key == selectedDay }?.label ?: "All matches, from all phones")
        cloudNote?.let { ErrorText(it, Modifier.padding(horizontal = PagePadding, vertical = 4.dp)) }
        if (days.isNotEmpty()) DaySelector(days, selectedDay, viewModel::selectDay)
        SegmentTabs(listOf("Teams", "Records", "Top 10"), tab, { tab = it })
        SwipeTabs(selected = tab, count = 3, onSelect = { tab = it }, keepNeighbours = true) { page ->
            RefreshBox(refreshing = refreshing, onRefresh = { viewModel.refresh() }) {
                when {
                    loading -> LoadingRows(rowHeight = 120)
                    data.totalMatches == 0 -> EmptyState(Icons.Default.BarChart, "Nothing to show yet", "Play a match to see the dashboard.")
                    else -> DashboardPage(data, page)
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DaySelector(days: List<OverallDashboardViewModel.DayOption>, selected: String?, onSelect: (String?) -> Unit) {
    LazyRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        contentPadding = PaddingValues(horizontal = PagePadding, vertical = 4.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        item(key = "all") { FilterChip(selected = selected == null, onClick = { onSelect(null) }, label = { Text("All matches") }) }
        items(days, key = { it.key }) { d ->
            FilterChip(selected = selected == d.key, onClick = { onSelect(d.key) }, label = { Text("${d.label} (${d.matches})") })
        }
    }
}

/** Only the cards on screen are drawn. One colour per kind of number: runs, wickets, 4s, 6s. */
@Composable
private fun DashboardPage(data: DashboardData, page: Int) {
    val runs = MaterialTheme.colorScheme.primary
    val wickets = MaterialTheme.cricket.wicket
    val teamsByWins = remember(data) { data.teams.filter { it.played > 0 }.sortedByDescending { it.wins } }
    val teamsByRuns = remember(data) { data.teams.sortedByDescending { it.runsScored } }
    val teamsByWickets = remember(data) { data.teams.sortedByDescending { it.wicketsTaken } }
    val teamsByBoundaries = remember(data) { data.teams.sortedByDescending { it.fours + it.sixes } }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(PagePadding), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        when (page) {
            0 -> {
                item(key = "totals") {
                    WicktCard {
                        Row(Modifier.fillMaxWidth()) {
                            BigNumber("${data.totalMatches}", "matches", Modifier.weight(1f))
                            BigNumber("${data.completedMatches}", "completed", Modifier.weight(1f))
                            BigNumber("${data.teams.size}", "teams", Modifier.weight(1f))
                        }
                    }
                }
                item(key = "wins") {
                    SectionCard("Wins") {
                        BarChart(teamsByWins.map { "${it.team}  (${it.played} played)" to it.wins }, MaterialTheme.cricket.good)
                        if (teamsByWins.isEmpty()) Hint("No completed matches yet.")
                    }
                }
                item(key = "h2h") {
                    SectionCard("Head to head") {
                        if (data.headToHead.isEmpty()) Hint("No completed matches yet.")
                        data.headToHead.forEach { h ->
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text("${h.teamA} ${h.winsA}", fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Hint("${h.played} played" + if (h.ties > 0) ", ${h.ties} tied" else "")
                                Text("${h.winsB} ${h.teamB}", fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.End)
                            }
                            SplitBar(listOf(h.winsA to runs, h.ties to MaterialTheme.cricket.extra, h.winsB to MaterialTheme.colorScheme.tertiaryContainer))
                        }
                    }
                }
                item(key = "runs") { SectionCard("Runs") { BarChart(teamsByRuns.map { it.team to it.runsScored }, runs) } }
                item(key = "wkts") { SectionCard("Wickets") { BarChart(teamsByWickets.map { it.team to it.wicketsTaken }, wickets) } }
                item(key = "46") {
                    SectionCard("Fours and sixes") {
                        val max = maxOf(data.teams.maxOfOrNull { it.fours } ?: 0, data.teams.maxOfOrNull { it.sixes } ?: 0, 1)
                        teamsByBoundaries.forEach { t ->
                            Text(t.team, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.bodyMedium)
                            BarRow("4s", t.fours, max, MaterialTheme.cricket.four)
                            BarRow("6s", t.sixes, max, MaterialTheme.cricket.six)
                        }
                    }
                }
            }
            1 -> {
                item(key = "bat") {
                    SectionCard("Best innings") {
                        if (data.bestBattingInWin.isEmpty()) Hint("No innings yet.")
                        data.bestBattingInWin.forEach { h ->
                            FigureRow("${h.runs}${if (h.notOut) "*" else ""} (${h.balls})", "${h.name} (${h.team})", "vs ${h.against}, ${dateOf(h.playedAt)}")
                        }
                    }
                }
                item(key = "bowl") {
                    SectionCard("Best bowling") {
                        if (data.bestBowlingInWin.isEmpty()) Hint("No wickets yet.")
                        data.bestBowlingInWin.forEach { h ->
                            FigureRow("${h.wickets}/${h.runs} (${h.overs})", "${h.name} (${h.team})", "vs ${h.against}, ${dateOf(h.playedAt)}")
                        }
                    }
                }
                items(data.teams, key = { "team_${it.team}" }) { TeamRecordsCard(it) }
            }
            else -> {
                item(key = "overall") {
                    SectionCard("Best overall") {
                        Hint("Points: 1 a run, 1 more a four, 2 more a six, 20 a wicket")
                        PlayerBarChart(data.topOverall, MaterialTheme.cricket.good)
                    }
                }
                item(key = "batters") { SectionCard("Most runs") { PlayerBarChart(data.topBatters, runs) } }
                item(key = "bowlers") { SectionCard("Most wickets") { PlayerBarChart(data.topBowlers, wickets) } }
                item(key = "sixes") { SectionCard("Most sixes") { PlayerBarChart(data.topSixes, MaterialTheme.cricket.six) } }
                item(key = "fours") { SectionCard("Most fours") { PlayerBarChart(data.topFours, MaterialTheme.cricket.four) } }
                item(key = "catches") { SectionCard("Most catches") { PlayerBarChart(data.topCatches, MaterialTheme.colorScheme.tertiary) } }
            }
        }
    }
}

@Composable
private fun FigureRow(figure: String, who: String, detail: String) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(who, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Text(figure, style = MaterialTheme.typography.headlineSmall)
    }
}

@Composable
private fun TeamRecordsCard(t: TeamRecord) {
    SectionCard(t.team) {
        RecordLine("Most 4s", t.mostFours?.let { "${it.name} (${it.value})" })
        RecordLine("Most 6s", t.mostSixes?.let { "${it.name} (${it.value})" })
        RecordLine(
            "Highest score in an innings",
            t.highestInnings?.let { "${it.name} ${it.runs}${if (it.notOut) "*" else ""} vs ${it.against}" }
        )
        RecordLine("Highest overall score", t.highestOverall?.let { "${it.name} (${it.value} runs)" })
    }
}

// ---------------------------------------------------------------- building blocks

@Composable
private fun SectionCard(title: String, content: @Composable () -> Unit) {
    WicktCard {
        Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        content()
    }
}

@Composable
private fun Hint(text: String) =
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
private fun RecordLine(label: String, value: String?) {
    Column {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value ?: "—", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
    }
}

/** One horizontal bar split into coloured segments proportional to the values. */
@Composable
private fun SplitBar(parts: List<Pair<Int, Color>>) {
    val total = parts.sumOf { it.first }
    Row(
        Modifier.fillMaxWidth().height(14.dp).background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(7.dp))
    ) {
        if (total > 0) parts.filter { it.first > 0 }.forEach { (v, c) ->
            Box(Modifier.weight(v.toFloat()).fillMaxHeight().background(c))
        }
    }
}

@Composable
private fun BarRow(label: String, value: Int, max: Int, color: Color, labelWidth: Int = 28) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Text(label, style = MaterialTheme.typography.labelSmall, modifier = Modifier.width(labelWidth.dp))
        Box(Modifier.weight(1f).height(14.dp).background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(4.dp))) {
            if (value > 0) Box(
                Modifier.fillMaxWidth((value.toFloat() / max).coerceIn(0.02f, 1f)).fillMaxHeight().background(color, RoundedCornerShape(4.dp))
            )
        }
        Text(value.toString(), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, modifier = Modifier.width(44.dp).padding(start = 6.dp))
    }
}

/** Simple labelled horizontal bar chart. */
@Composable
private fun BarChart(items: List<Pair<String, Int>>, color: Color) {
    val max = (items.maxOfOrNull { it.second } ?: 0).coerceAtLeast(1)
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        items.forEach { (label, v) ->
            Text(label, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            BarRow("", v, max, color, labelWidth = 0)
        }
    }
}

@Composable
private fun PlayerBarChart(players: List<TopPlayer>, color: Color) {
    if (players.isEmpty()) { Hint("Not enough data yet."); return }
    val max = players.maxOf { it.value }.coerceAtLeast(1)
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        players.forEachIndexed { i, p ->
            Text(
                "${i + 1}. ${p.name}" + if (p.team.isNotBlank()) "  (${p.team})" else "",
                style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis
            )
            BarRow("", p.value, max, color, labelWidth = 0)
        }
    }
}
