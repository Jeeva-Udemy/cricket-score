package com.example.cricketscorer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.cricketscorer.sync.MatchArchive
import com.example.cricketscorer.viewmodel.AdminMatchesViewModel
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Match History → "All phones" tab: every match entered on any phone. Admin only. */
@Composable
fun AllPhonesMatches(viewModel: AdminMatchesViewModel, onOpen: (matchKey: String) -> Unit) {
    val state by viewModel.state.collectAsState()
    var search by remember { mutableStateOf("") }
    var confirmSaveAll by remember { mutableStateOf(false) }
    var toDelete by remember { mutableStateOf<MatchArchive.Entry?>(null) }

    val shown = remember(state.matches, search) {
        val q = search.trim().lowercase()
        if (q.isEmpty()) state.matches
        else state.matches.filter { m ->
            listOf(m.teamA, m.teamB, m.enteredBy, m.uploadedByName, m.uploadedByMobile, dayOf(m.createdAt))
                .any { q in it.lowercase() }
        }
    }
    val byDay = remember(shown) { shown.groupBy { dayOf(it.createdAt) } }

    RefreshBox(refreshing = state.refreshing, onRefresh = { viewModel.refresh() }) { when {
        state.loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        state.error != null && state.matches.isEmpty() -> Text(
            state.error.orEmpty(),
            color = MaterialTheme.colorScheme.error,
            modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp)
        )
        else -> LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            item(key = "tools") {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedTextField(
                        value = search,
                        onValueChange = { search = it },
                        label = { Text("Search team, person, number or date") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            "${shown.size} ${if (shown.size == 1) "match" else "matches"}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        TextButton(
                            onClick = { confirmSaveAll = true },
                            enabled = state.progress == null && shown.isNotEmpty()
                        ) { Text(state.progress?.let { "Saving $it…" } ?: "Save these to this phone") }
                    }
                    state.message?.let { msg ->
                        Card(
                            onClick = { viewModel.clearMessage() },
                            modifier = Modifier.fillMaxWidth(),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)
                        ) { Text("$msg  (tap to dismiss)", style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(12.dp)) }
                    }
                }
            }
            if (shown.isEmpty()) {
                item(key = "empty") {
                    Text(
                        if (state.matches.isEmpty())
                            "Nothing here yet. Each phone uploads its matches the next time it opens this version of the app online."
                        else "No match fits that search.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            byDay.forEach { (day, matches) ->
                item(key = "day_$day") {
                    Text(day, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                }
                items(matches, key = { it.key }) { entry ->
                    ArchivedMatchCard(
                        entry = entry,
                        saveEnabled = state.progress == null,
                        onOpen = { onOpen(entry.key) },
                        onSave = { viewModel.saveToThisPhone(listOf(entry)) },
                        onDelete = { toDelete = entry }
                    )
                }
            }
        }
    } }

    if (confirmSaveAll) {
        AlertDialog(
            onDismissRequest = { confirmSaveAll = false },
            title = { Text("Save ${shown.size} match(es) to this phone?") },
            text = {
                Text(
                    "They are added to this phone's Match History, Player Stats, Rankings and Dashboard.\n\n" +
                        "An Admin phone shares its matches with the team, so everyone will get them too."
                )
            },
            confirmButton = {
                Button(onClick = {
                    confirmSaveAll = false
                    viewModel.saveToThisPhone(shown)
                }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { confirmSaveAll = false }) { Text("Cancel") } }
        )
    }

    toDelete?.let { entry ->
        AlertDialog(
            onDismissRequest = { toDelete = null },
            title = { Text("Delete match?") },
            text = {
                Text(
                    "${entry.teamA} vs ${entry.teamB} is removed from this list, the team's shared matches and the " +
                        "web dashboard. Phones that already have it keep their copy. This can't be undone."
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.delete(entry)
                        toDelete = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                ) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { toDelete = null }) { Text("Cancel") } }
        )
    }
}

private fun dayOf(millis: Long): String = SimpleDateFormat("dd MMM yyyy", Locale.getDefault()).format(Date(millis))

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ArchivedMatchCard(
    entry: MatchArchive.Entry,
    saveEnabled: Boolean,
    onOpen: () -> Unit,
    onSave: () -> Unit,
    onDelete: () -> Unit
) {
    Card(onClick = onOpen, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("${entry.teamA} vs ${entry.teamB}", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            entry.innings.forEach { i ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(if (i.isSuperOver) "${i.team} (Super Over)" else i.team, style = MaterialTheme.typography.bodyMedium)
                    Text("${i.runs}/${i.wickets} (${i.overs})", fontWeight = FontWeight.SemiBold)
                }
            }
            Text(
                entry.result ?: if (entry.isCompleted) "Match completed" else "Not finished",
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                color = if (entry.isCompleted) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.tertiary
            )
            val time = SimpleDateFormat("hh:mm a", Locale.getDefault()).format(Date(entry.createdAt))
            Text(
                "$time • ${entry.totalOvers} overs • ${if (entry.isShared) "Shared Match" else "Local Match"}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            // Older matches don't say who created them; then only the uploading phone is known.
            if (entry.enteredBy.isNotBlank()) {
                Text("Entered by ${entry.enteredBy}", style = MaterialTheme.typography.bodySmall)
            }
            Text(
                "From phone: " + listOf(entry.uploadedByName, entry.uploadedByMobile, entry.phoneModel)
                    .filter { it.isNotBlank() }.joinToString(" • ") + " • ${formatRelativeTime(entry.updatedAtMs)}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                TextButton(onClick = onSave, enabled = saveEnabled, contentPadding = PaddingValues(0.dp)) {
                    Text("Save to this phone")
                }
                TextButton(
                    onClick = onDelete,
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)
                ) { Text("Delete") }
            }
        }
    }
}
