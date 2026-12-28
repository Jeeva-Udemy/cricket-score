package com.example.cricketscorer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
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

    fun save() {
        val m = match ?: return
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

    val rowsA = rowsOf(0)
    val rowsB = rowsOf(1)
    FullScreenDialog(
        title = if (match?.isCompleted == true) "Who played?" else "Who's playing?",
        subtitle = "Tick everyone in the team, also those who only field.",
        onDismiss = { if (!saving) onDismiss() },
        bottom = {
            error?.let { ErrorText(it) }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(onClick = onDismiss, enabled = !saving, modifier = Modifier.weight(1f).heightIn(min = 52.dp)) { Text(dismissLabel) }
                WideButton(if (saving) "Saving…" else "Save", ::save, Modifier.weight(1.6f), enabled = ready && !saving && match != null)
            }
        }
    ) {
        if (!ready || match == null) {
            if (error == null) LoadingRows(rowHeight = 52)
            return@FullScreenDialog
        }
        val rows = if (tab == 0) rowsA else rowsB
        val count = listOf(rowsA, rowsB).map { r -> r.count { it.played } }
        SegmentTabs(listOf("${match.teamAName} (${count[0]})", "${match.teamBName} (${count[1]})"), tab, { tab = it })
        Row(Modifier.fillMaxWidth().padding(horizontal = PagePadding), verticalAlignment = Alignment.CenterVertically) {
            Text(
                "${count[tab]} of ${match.playersPerTeam} players", Modifier.weight(1f), fontWeight = FontWeight.Bold,
                color = if (count[tab] > match.playersPerTeam) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
            )
            val last = (if (tab == 0) suggested.last.teamA else suggested.last.teamB).orEmpty().filter { it.isNotBlank() }
            TextButton(onClick = { tick(tab, last) }, enabled = last.isNotEmpty()) { Text("Same as last match") }
            TextButton(onClick = { change(tab, rows.associate { it.key to false }) }) { Text("Clear") }
        }
        OutlinedTextField(
            value = newName, onValueChange = { newName = capitalizeFirstLetter(it) }, label = { Text("Someone else") }, singleLine = true,
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { if (newName.isNotBlank()) { tick(tab, listOf(PlayerIdentity.clean(newName))); newName = "" } }),
            trailingIcon = {
                IconButton(onClick = { tick(tab, listOf(PlayerIdentity.clean(newName))); newName = "" }, enabled = newName.isNotBlank()) {
                    Icon(Icons.Default.Add, contentDescription = "Add")
                }
            },
            modifier = Modifier.fillMaxWidth().padding(horizontal = PagePadding)
        )
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = PagePadding, vertical = 8.dp)) {
            items(rows, key = { it.key }) { row ->
                CheckRow(
                    row.name, row.played, { change(tab, mapOf(row.key to it)) }, enabled = !row.inScore,
                    detail = if (row.inScore) "In the scorecard" else null
                )
            }
        }
    }
}
