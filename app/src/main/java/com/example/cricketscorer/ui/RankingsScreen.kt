package com.example.cricketscorer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Leaderboard
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.cricketscorer.stats.PlayerStatsCalculator.PlayerCareerStats
import com.example.cricketscorer.viewmodel.PlayerStatsViewModel

private val MinInnings = listOf(1, 3, 5, 10)

/**
 * Stats tab: best batters (runs, then strike rate), best bowlers (wickets, then economy), and
 * everyone from A to Z. Two players with the same name in different teams are listed separately.
 */
@Composable
fun RankingsScreen(
    viewModel: PlayerStatsViewModel,
    onOpenPlayer: (name: String, team: String) -> Unit,
    onOpenProfiles: () -> Unit,
    onOpenDashboard: () -> Unit,
    onUpdateNames: () -> Unit
) {
    val players by viewModel.players.collectAsState()
    val loading by viewModel.isLoading.collectAsState()
    val mergeMode by viewModel.mergeMode.collectAsState()
    val selected by viewModel.selectedKeys.collectAsState()
    val canMerge by viewModel.canMerge.collectAsState()
    // Collected so "Split again" shows as soon as merges change.
    val merges by viewModel.merges.collectAsState()
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var search by rememberSaveable { mutableStateOf("") }
    var minInnings by rememberSaveable { mutableIntStateOf(1) }

    fun found(p: PlayerCareerStats) = search.isBlank() || p.playerName.contains(search.trim(), true) || p.teams.any { it.contains(search.trim(), true) }
    val batters = remember(players, search, minInnings) {
        players.filter { it.batting.innings >= minInnings && found(it) }
            .sortedWith(compareByDescending<PlayerCareerStats> { it.batting.runs }.thenByDescending { it.batting.strikeRate })
    }
    val bowlers = remember(players, search, minInnings) {
        players.filter { (it.bowling.wickets > 0 || it.bowling.ballsBowled > 0) && it.bowling.inningsBowled >= minInnings && found(it) }
            .sortedWith(
                compareByDescending<PlayerCareerStats> { it.bowling.wickets }
                    .thenBy { it.bowling.economy ?: Double.MAX_VALUE }.thenBy { it.bowling.average ?: Double.MAX_VALUE }
            )
    }
    val everyone = remember(players, search) { players.filter { found(it) }.sortedBy { it.playerName.lowercase() } }

    PlayerMergeScaffold(title = "Stats", viewModel = viewModel, onUpdateNames = onUpdateNames) {
        Column(Modifier.fillMaxSize()) {
            if (!mergeMode) Row(Modifier.fillMaxWidth().padding(horizontal = PagePadding), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(onClick = onOpenDashboard, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) { Text("Team dashboard") }
                OutlinedButton(onClick = onOpenProfiles, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) { Text("Player profiles") }
            }
            SegmentTabs(listOf("Batters", "Bowlers", "All players"), tab, { tab = it })
            SwipeTabs(selected = tab, count = 3, onSelect = { tab = it }, keepNeighbours = true) { page ->
                val list = when (page) { 0 -> batters; 1 -> bowlers; else -> everyone }
                when {
                    loading -> LoadingRows(count = 8, rowHeight = 64)
                    players.isEmpty() -> EmptyState(Icons.Default.Leaderboard, "No stats yet", "Players show here once a match has been scored.")
                    else -> LazyColumn(
                        Modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = PagePadding, vertical = 6.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        item(key = "tools") {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedTextField(
                                    search, { search = it }, placeholder = { Text("Search player or team") }, singleLine = true,
                                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) }, modifier = Modifier.fillMaxWidth()
                                )
                                if (page < 2) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    QuietText("Innings", Modifier.padding(end = 4.dp))
                                    MinInnings.forEach { n -> Pill(if (n == 1) "All" else "$n+", minInnings == n) { minInnings = n } }
                                }
                            }
                        }
                        if (list.isEmpty()) item(key = "none") { QuietText("Nobody fits this choice.", Modifier.padding(vertical = 12.dp)) }
                        itemsIndexed(list, key = { _, p -> p.playerKey }) { index, player ->
                            val rank = if (page < 2) index + 1 else null
                            // A search is no ranking, and ticking names needs the plain cards.
                            val medal = if (rank != null && search.isBlank() && !mergeMode) Medal.of(rank) else null
                            SelectablePlayerCard(
                                player, mergeMode, player.playerKey in selected, onToggle = { viewModel.toggleSelection(it) },
                                onRevert = if (canMerge && merges.isNotEmpty() && viewModel.isMergedPlayer(player)) ({ viewModel.revertPlayer(player) }) else null,
                                onOpen = { onOpenPlayer(player.playerName, player.team) },
                                medal = medal
                            ) { quiet ->
                                when (page) {
                                    0 -> StatLine(rank, player, quiet, "${player.batting.runs}", "runs", battingFigures(player), medal)
                                    1 -> StatLine(rank, player, quiet, "${player.bowling.wickets}", "wickets", bowlingFigures(player), medal)
                                    else -> StatLine(null, player, quiet, "${player.matches}", if (player.matches == 1) "match" else "matches", allFigures(player))
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun one(value: Double?) = value?.let { formatDecimal(it) } ?: "-"

private fun battingFigures(p: PlayerCareerStats): List<Pair<String, String>> = p.batting.let { b ->
    listOf(
        "Inns" to "${b.innings}", "Avg" to one(b.average), "SR" to one(b.strikeRate),
        "Best" to "${b.highScore}${if (b.highScoreNotOut) "*" else ""}", "4s/6s" to "${b.fours}/${b.sixes}",
        "50s/100s" to "${b.fifties}/${b.hundreds}"
    )
}

private fun bowlingFigures(p: PlayerCareerStats): List<Pair<String, String>> = p.bowling.let { b ->
    listOf("Inns" to "${b.inningsBowled}", "Overs" to b.overs, "Econ" to one(b.economy), "Avg" to one(b.average), "Best" to (b.bestFigures?.toString() ?: "-"))
}

private fun allFigures(p: PlayerCareerStats): List<Pair<String, String>> = listOf(
    "Runs" to "${p.batting.runs}", "SR" to one(p.batting.strikeRate), "Wkts" to "${p.bowling.wickets}",
    "Econ" to one(p.bowling.economy), "Catches" to "${p.fielding.catches}"
)

/** Rank (or room for the medal), name, the number that counts, and the small figures below. */
@Composable
private fun StatLine(
    rank: Int?, player: PlayerCareerStats, quiet: androidx.compose.ui.graphics.Color,
    value: String, unit: String, figures: List<Pair<String, String>>, medal: Medal? = null
) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.heightIn(min = if (medal != null) MedalHeight else 0.dp), verticalAlignment = Alignment.CenterVertically) {
            if (medal != null) Spacer(Modifier.width(MedalSpace))
            else if (rank != null) Text("$rank", Modifier.width(34.dp), style = MaterialTheme.typography.headlineSmall, color = quiet)
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        player.playerName, Modifier.weight(1f, fill = false), style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis
                    )
                    // Only beside a short name: the name itself must never be cut off for them.
                    if (medal == Medal.GOLD && player.playerName.length <= 12) GoldStars()
                }
                if (player.teams.isNotEmpty()) Text(player.teams.joinToString(", "), style = MaterialTheme.typography.bodySmall, color = quiet, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (player.mergedNames.isNotEmpty()) Text(
                    "Also: " + player.mergedNames.sorted().joinToString(", "), style = MaterialTheme.typography.labelSmall, color = quiet
                )
            }
            Column(horizontalAlignment = Alignment.End) {
                Text(value, style = MaterialTheme.typography.displaySmall)
                Text(unit, style = MaterialTheme.typography.labelSmall, color = quiet)
            }
        }
        Row(Modifier.fillMaxWidth()) {
            figures.forEach { (label, figure) ->
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(figure, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, maxLines = 1, textAlign = TextAlign.Center)
                    Text(label, style = MaterialTheme.typography.labelSmall, color = quiet, maxLines = 1)
                }
            }
        }
    }
}
