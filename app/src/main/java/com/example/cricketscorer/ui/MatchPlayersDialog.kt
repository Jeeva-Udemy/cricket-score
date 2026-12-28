package com.example.cricketscorer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.example.cricketscorer.data.BackupSnapshot
import com.example.cricketscorer.data.MatchEntity
import com.example.cricketscorer.stats.Lineup
import com.example.cricketscorer.stats.MatchPlayers
import com.example.cricketscorer.stats.PlayerIdentity
import com.example.cricketscorer.stats.PlayerMergeResolver
import com.example.cricketscorer.sync.MatchPlayersHub
import com.example.cricketscorer.sync.TeamHub
import com.example.cricketscorer.viewmodel.describeCloudError
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeoutOrNull

/**
 * "Who's playing?": the teams of one match. Shown when a match starts and from the people icon of
 * any match, also an old one. Starts with the saved teams, or else with who played earlier that
 * day, so usually only one or two names need changing. See [MatchPlayers] for how it is counted.
 *
 * [load] returns the match with its squads and player merges.
 */
@Composable
fun MatchPlayersDialog(
    load: suspend () -> BackupSnapshot?,
    suggestion: suspend (MatchEntity) -> MatchPlayers.Suggestion,
    onDismiss: () -> Unit,
    /** A match that is just starting can go on without choosing. */
    dismissLabel: String = "Cancel"
) {
    var snapshot by remember { mutableStateOf<BackupSnapshot?>(null) }
    var saved by remember { mutableStateOf(Lineup()) }
    var suggested by remember { mutableStateOf(MatchPlayers.Suggestion()) }
    var ready by remember { mutableStateOf(false) }
    // What was changed here, per team (0 = A, 1 = B): row key -> ticked, and names typed in.
    var changes by remember { mutableStateOf(listOf(emptyMap<String, Boolean>(), emptyMap())) }
    var typed by remember { mutableStateOf(listOf(emptyList<String>(), emptyList())) }
    var tab by remember { mutableStateOf(0) }
    var newName by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(Unit) {
        runCatching {
            val snap = load() ?: error("no match")
            val m = snap.matches.first()
            saved = MatchPlayersHub.cached()[TeamHub.matchKey(m.createdAt, m.teamAName, m.teamBName)] ?: Lineup()
            suggested = suggestion(m)
            snapshot = snap
            ready = true
        }.onFailure { error = "Couldn't open this match." }
    }
    val match = snapshot?.matches?.firstOrNull()

    /** Rows of a team with the changes made here. */
    fun rowsOf(team: Int): List<MatchPlayers.Row> {
        val snap = snapshot ?: return emptyList()
        val a = team == 0
        val base = MatchPlayers.rows(snap, a, saved, suggested.auto)
        val teamName = snap.matches.first().let { if (a) it.teamAName else it.teamBName }
        val resolver = PlayerMergeResolver(snap.playerMerges)
        val extra = typed[team].map { n -> resolver.resolve(n, teamName).let { MatchPlayers.Row(it.key, it.name, false, true, n) } }
            .filter { e -> base.none { it.key == e.key } }.distinctBy { it.key }
        return (extra + base).map { r -> changes[team][r.key]?.let { r.copy(listed = it) } ?: r }
    }

    fun change(team: Int, ticks: Map<String, Boolean>) {
        changes = changes.mapIndexed { i, c -> if (i == team) c + ticks else c }
    }

    /** Ticks [name], also when it isn't in the list yet. */
    fun tick(team: Int, names: List<String>) {
        val snap = snapshot ?: return
        val teamName = snap.matches.first().let { if (team == 0) it.teamAName else it.teamBName }
        val resolver = PlayerMergeResolver(snap.playerMerges)
        typed = typed.mapIndexed { i, t -> if (i == team) t + names else t }
        change(team, names.associate { resolver.resolve(it, teamName).key to true })
    }

    AlertDialog(
        onDismissRequest = { if (!saving) onDismiss() },
        title = { Text(if (match?.isCompleted == true) "Who played?" else "Who's playing?") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    "Tick everyone in the team, also those who only field. If someone left, untick them.",
                    style = MaterialTheme.typography.bodySmall
                )
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                if (ready && match != null) {
                    val rows = rowsOf(tab)
                    TabRow(selectedTabIndex = tab) {
                        listOf(match.teamAName, match.teamBName).forEachIndexed { i, team ->
                            Tab(selected = tab == i, onClick = { tab = i }, text = { Text("$team (${rowsOf(i).count { it.played }})") })
                        }
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        val last = (if (tab == 0) suggested.last.teamA else suggested.last.teamB).orEmpty()
                            .filter { it.isNotBlank() }
                        TextButton(onClick = { tick(tab, last) }, enabled = last.isNotEmpty()) { Text("Add last match's team") }
                        TextButton(onClick = { change(tab, rows.associate { it.key to false }) }) { Text("Clear") }
                    }
                    LazyColumn(Modifier.fillMaxWidth().height(280.dp)) {
                        items(rows, key = { it.key }) { row ->
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Checkbox(
                                    checked = row.played,
                                    onCheckedChange = { change(tab, mapOf(row.key to it)) },
                                    enabled = !row.inScore
                                )
                                Text(row.name, Modifier.weight(1f))
                                if (row.inScore) Text(
                                    "In scorecard",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(
                            value = newName,
                            onValueChange = { newName = it },
                            label = { Text("Someone else") },
                            singleLine = true,
                            modifier = Modifier.weight(1f).padding(end = 8.dp)
                        )
                        TextButton(
                            onClick = { tick(tab, listOf(PlayerIdentity.clean(newName))); newName = "" },
                            enabled = newName.isNotBlank()
                        ) { Text("Add") }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                enabled = ready && !saving && match != null,
                onClick = {
                    val m = match ?: return@Button
                    // A name typed but not added yet would otherwise be lost without a word.
                    if (newName.isNotBlank()) { tick(tab, listOf(PlayerIdentity.clean(newName))); newName = "" }
                    saving = true
                    error = null
                    val task = MatchPlayersHub.save(
                        TeamHub.matchKey(m.createdAt, m.teamAName, m.teamBName),
                        rowsOf(0).filter { it.played }.map { it.rawName },
                        rowsOf(1).filter { it.played }.map { it.rawName }
                    )
                    scope.launch {
                        // Offline it is kept on the phone and uploaded later, but never "finishes".
                        val result = withTimeoutOrNull(5_000L) { runCatching { task.await() } }
                        saving = false
                        val failure = result?.exceptionOrNull()
                        if (failure != null) error = describeCloudError(failure) else onDismiss()
                    }
                }
            ) { Text(if (saving) "Saving…" else "Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss, enabled = !saving) { Text(dismissLabel) } }
    )
}
