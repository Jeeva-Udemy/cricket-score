package com.example.cricketscorer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.cricketscorer.stats.NameFixer
import com.example.cricketscorer.viewmodel.NameFixViewModel

/** Admin: write the names chosen while combining players into the matches themselves. */
@Composable
fun NameFixScreen(viewModel: NameFixViewModel, onNavigateBack: () -> Unit) {
    val state by viewModel.state.collectAsState()
    val snackbar = remember { SnackbarHostState() }
    var confirm by remember { mutableStateOf(false) }
    var joining by remember { mutableStateOf<NameFixer.SameName?>(null) }

    LaunchedEffect(state.message) {
        state.message?.let {
            snackbar.showSnackbar(it)
            viewModel.clearMessage()
        }
    }

    val chosen = state.chosen
    val matches = chosen.flatMap { it.matches }.toSet().size
    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = { ScreenBar("Update names", onBack = onNavigateBack) },
        bottomBar = {
            if (!state.loading && state.allowed && (state.items.any { it.problem == null } || state.pending > 0))
                Surface(color = MaterialTheme.colorScheme.surfaceContainer, shadowElevation = 8.dp) {
                    Column(Modifier.fillMaxWidth().padding(PagePadding), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (state.pending > 0 && state.progress == null) QuietText("${state.pending} matches are left from last time.")
                        WideButton(
                            state.progress?.let { "Updating: $it" }
                                ?: if (chosen.isEmpty()) (if (state.pending > 0) "Finish the rest" else "Tick the names to update") else "Update ${chosen.size} ${if (chosen.size == 1) "name" else "names"}",
                            onClick = { confirm = true }, enabled = !state.busy && (chosen.isNotEmpty() || state.pending > 0)
                        )
                    }
                }
        }
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            when {
                state.loading -> LoadingRows(rowHeight = 72)
                !state.allowed -> EmptyState(Icons.Default.Lock, "Only for the Admin", "Log in as Admin under My account to update names.")
                state.items.isEmpty() && state.sameNames.isEmpty() && state.pending == 0 -> EmptyState(
                    Icons.Default.CheckCircle, "All names are right",
                    "When you combine two names in Stats, the matches that still have the other name show here."
                )
                else -> LazyColumn(
                    Modifier.fillMaxSize(), contentPadding = PaddingValues(PagePadding), verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (state.items.isNotEmpty()) item(key = "names") {
                        Column {
                            SectionTitle("Names to update")
                            QuietText("You combined these names. Tick the ones to update, and every scorecard shows the right name too.")
                            val all = state.selectable.size
                            if (all > 0) Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("${chosen.size} of $all selected", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                                TextButton(onClick = { viewModel.selectAll() }, enabled = !state.busy && chosen.size < all) { Text("Select all") }
                                TextButton(onClick = { viewModel.deselectAll() }, enabled = !state.busy && chosen.isNotEmpty()) { Text("Deselect all") }
                            }
                        }
                    }
                    items(state.items, key = { "n_${it.id}" }) { item ->
                        NameCard(item, on = item.problem == null && item.id in state.on, enabled = item.problem == null && !state.busy) { viewModel.toggle(item) }
                    }
                    if (state.sameNames.isNotEmpty()) item(key = "same") {
                        Column(Modifier.padding(top = 8.dp)) {
                            SectionTitle("Same name in two teams")
                            QuietText("One person who also played for the other team? Then count everything for their own team. Leave it if they are two people.")
                        }
                    }
                    items(state.sameNames, key = { "s_${it.home.key}_${it.other.key}" }) { same ->
                        WicktCard {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                Column(Modifier.weight(1f)) {
                                    Text(same.home.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                                    QuietText("${same.home.team}: ${played(same.home.stats?.matches)}")
                                    QuietText("${same.other.team}: ${played(same.other.stats?.matches)}")
                                }
                                OutlinedButton(onClick = { joining = same }, enabled = !state.busy) { Text("Same person") }
                            }
                        }
                    }
                }
            }
        }
    }

    if (confirm) ConfirmDialog(
        if (chosen.isEmpty()) "Finish the update?" else "Update ${chosen.size} ${if (chosen.size == 1) "name" else "names"} in $matches ${if (matches == 1) "match" else "matches"}?",
        "The old names are replaced in the saved matches, for everyone. Runs and wickets don't change. " +
            "This can't be undone: these names can't be split again afterwards.",
        confirm = "Update", danger = true, onDismiss = { confirm = false }, onConfirm = { confirm = false; viewModel.update() }
    )
    joining?.let { same ->
        ConfirmDialog(
            "Is it one person?",
            "What ${same.home.name} did for ${same.other.team} is added to ${same.home.name} of ${same.home.team}. You can split them again in Stats.",
            confirm = "Same person", onDismiss = { joining = null }, onConfirm = { joining = null; viewModel.combine(same) }
        )
    }
}

private fun played(n: Int?) = if (n == 1) "1 match" else "${n ?: 0} matches"

@Composable
private fun NameCard(item: NameFixer.Item, on: Boolean, enabled: Boolean, onToggle: () -> Unit) {
    WicktCard(onClick = if (enabled) onToggle else null, padding = PaddingValues(horizontal = 14.dp, vertical = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Checkbox(checked = on, onCheckedChange = null, enabled = enabled)
            Column(Modifier.weight(1f)) {
                Text("${item.fix.from} → ${item.fix.to}", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                val where = listOfNotNull(
                    item.fix.team,
                    if (item.matches.isNotEmpty()) played(item.matches.size) else null,
                    if (item.inSquad) "saved team" else null
                )
                QuietText(where.joinToString("  •  "))
                item.problem?.let { ErrorText(it) }
                if (item.problem == null && item.skipped > 0)
                    QuietText("${played(item.skipped)} stay as they are: both names batted in the same innings.")
            }
        }
    }
}
