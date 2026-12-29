package com.example.cricketscorer.ui

import com.example.cricketscorer.ui.theme.cricket
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.cricketscorer.sync.MatchArchive
import com.example.cricketscorer.viewmodel.AdminMatchesViewModel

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
    val byDay = remember(shown) { shown.groupBy { dayOf(it.createdAt) }.toList() }
    // Like This phone: the newest day starts open, all others closed. A search opens what it finds.
    var toggled by rememberSaveable { mutableStateOf(emptyList<String>()) }

    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(state.message) {
        state.message?.let {
            snackbar.showSnackbar(it)
            viewModel.clearMessage()
        }
    }

    Box(Modifier.fillMaxSize()) {
        RefreshBox(refreshing = state.refreshing, onRefresh = { viewModel.refresh() }) { when {
            state.loading -> LoadingRows()
            state.error != null && state.matches.isEmpty() -> EmptyState(Icons.Default.CloudOff, "Couldn't load the matches", state.error.orEmpty())
            else -> LazyColumn(
                Modifier.fillMaxSize(), contentPadding = PaddingValues(PagePadding),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                item(key = "tools") {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(
                            value = search, onValueChange = { search = it }, placeholder = { Text("Search team, person or date") },
                            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                            singleLine = true, modifier = Modifier.weight(1f)
                        )
                        MoreMenu(
                            if (state.progress == null && shown.isNotEmpty())
                                listOf(MenuAction("Save these ${shown.size} to this phone") { confirmSaveAll = true })
                            else emptyList()
                        )
                    }
                }
                item(key = "count") {
                    QuietText(state.progress?.let { "Saving $it…" } ?: "${shown.size} ${if (shown.size == 1) "match" else "matches"}")
                }
                if (shown.isEmpty()) item(key = "empty") {
                    QuietText(if (state.matches.isEmpty()) "Nothing here yet. Pull down to look again." else "No match fits that search.")
                }
                byDay.forEachIndexed { index, (day, matches) ->
                    val open = search.isNotBlank() || ((index == 0) != (day in toggled))
                    item(key = "day_$day", contentType = "day") {
                        DayHeader(matches.first().createdAt, matches.size, open) {
                            if (search.isBlank()) toggled = if (day in toggled) toggled - day else toggled + day
                        }
                    }
                    if (open) items(matches, key = { it.key }, contentType = { "match" }) { entry ->
                        ArchivedMatchCard(
                            entry, onOpen = { onOpen(entry.key) }, menu = buildList {
                                if (state.progress == null) add(MenuAction("Save to this phone") { viewModel.saveToThisPhone(listOf(entry)) })
                                add(MenuAction("Delete match", danger = true) { toDelete = entry })
                            }
                        )
                    }
                }
            }
        } }
        SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter))
    }

    if (confirmSaveAll) ConfirmDialog(
        if (shown.size == 1) "Save 1 match to this phone?" else "Save ${shown.size} matches to this phone?",
        "They are added to this phone's matches and stats. An Admin phone shares its matches with the team, so everyone gets them too.",
        confirm = "Save", onDismiss = { confirmSaveAll = false }, onConfirm = { confirmSaveAll = false; viewModel.saveToThisPhone(shown) }
    )
    toDelete?.let { entry ->
        ConfirmDialog(
            "Delete match?",
            "${entry.teamA} vs ${entry.teamB} is removed from this list, the team's shared matches and the web page. " +
                "Phones that already have it keep their copy. This can't be undone.",
            confirm = "Delete", danger = true, onDismiss = { toDelete = null }, onConfirm = { viewModel.delete(entry); toDelete = null }
        )
    }
}

private fun dayOf(millis: Long): String = dateOf(millis)

@Composable
private fun ArchivedMatchCard(entry: MatchArchive.Entry, onOpen: () -> Unit, menu: List<MenuAction>) {
    WicktCard(onClick = onOpen) {
        Row(verticalAlignment = Alignment.Top) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (entry.innings.isEmpty()) Text("${entry.teamA} vs ${entry.teamB}", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                entry.innings.forEach { i -> ScoreLine(i.team + if (i.isSuperOver) " (Super Over)" else "", "${i.runs}/${i.wickets}", i.overs) }
                Text(
                    entry.result ?: if (entry.isCompleted) "Match completed" else "Not finished", fontWeight = FontWeight.Bold,
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (entry.isCompleted) MaterialTheme.cricket.good else MaterialTheme.colorScheme.tertiary
                )
                // Older matches don't say who created them; then only the uploading phone is known.
                val by = entry.enteredBy.ifBlank { entry.uploadedByName }.ifBlank { entry.uploadedByMobile }
                QuietText(listOf(timeOf(entry.createdAt), "${entry.totalOvers} overs", if (by.isBlank()) "" else "by $by").filter { it.isNotBlank() }.joinToString("  •  "))
            }
            MoreMenu(menu, description = "Options for this match")
        }
    }
}
