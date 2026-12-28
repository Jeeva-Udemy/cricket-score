package com.example.cricketscorer.ui

import com.example.cricketscorer.data.isTest
import com.example.cricketscorer.data.TestMode
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import com.example.cricketscorer.data.MatchEntity
import com.example.cricketscorer.stats.MatchCompletion
import com.example.cricketscorer.stats.PlayerStatsCalculator
import com.example.cricketscorer.viewmodel.RoomUiState
import com.example.cricketscorer.viewmodel.RoomsViewModel

/** One shared match: start the next match, its code, and the matches played in it. */
@Composable
fun RoomDetailScreen(
    viewModel: RoomsViewModel,
    roomCode: String,
    onNavigateBack: () -> Unit,
    onStartMatch: () -> Unit,
    onOpenMatch: (matchId: Long) -> Unit
) {
    val roomState by viewModel.roomState.collectAsState()
    val refreshing by viewModel.refreshing.collectAsState()
    val selected by viewModel.selectedRoomMatchIds.collectAsState()
    val matches by remember(roomCode) { viewModel.matchesForRoom(roomCode) }.collectAsState(initial = emptyList())
    // Read again whenever the state changes: joining and leaving go through it.
    val active = remember(roomState) { viewModel.isActiveRoom(roomCode) }
    val phones = (roomState as? RoomUiState.InRoom)?.takeIf { it.roomCode == roomCode }?.devicesConnected

    var selectMode by rememberSaveable { mutableStateOf(false) }
    val selecting = selectMode || selected.isNotEmpty()
    fun stopSelecting() { selectMode = false; viewModel.clearRoomMatchSelection() }
    BackHandler(enabled = selecting) { stopSelecting() }
    var askExit by rememberSaveable { mutableStateOf(false) }
    var askDelete by rememberSaveable { mutableStateOf(false) }
    var completing by remember { mutableStateOf<MatchEntity?>(null) }
    // The code takes little room once both phones are in; it can always be opened again.
    var showCode by rememberSaveable { mutableStateOf(false) }

    // Only once two or more matches in here have finished.
    var best by remember(roomCode) { mutableStateOf<PlayerStatsCalculator.PlayerAward?>(null) }
    LaunchedEffect(matches) { best = viewModel.playerOfTheSeries(matches) }

    Column(Modifier.fillMaxSize()) {
        if (selecting) SelectionBar(selected.size, onClose = ::stopSelecting) {
            IconButton(onClick = { viewModel.selectAllRoomMatches(matches.map { it.matchId }) }) { Icon(Icons.Default.SelectAll, contentDescription = "Select all") }
            IconButton(onClick = { askDelete = true }, enabled = selected.isNotEmpty()) {
                Icon(Icons.Default.Delete, contentDescription = "Delete selected", tint = MaterialTheme.colorScheme.error)
            }
        } else ScreenBar("Shared match $roomCode", onBack = onNavigateBack, subtitle = listOfNotNull("Test".takeIf { TestMode.isTestCode(roomCode) }, phones?.let { "$it of 2 phones connected" }).joinToString("  •  ").ifBlank { null }, actions = {
            MoreMenu(buildList {
                if (matches.isNotEmpty()) add(MenuAction("Select matches to delete") { selectMode = true })
                if (active) add(MenuAction("Exit shared match", danger = true) { askExit = true })
            })
        })
        RefreshBox(refreshing = refreshing, onRefresh = { viewModel.refresh() }) {
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(PagePadding), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                item(key = "actions") {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (active) WideButton(if (matches.isEmpty()) "Start match" else "Start next match", onClick = onStartMatch)
                        else {
                            Text("This phone isn't in this shared match now. Rejoin to play another match in it.")
                            WideButton("Rejoin", onClick = { viewModel.joinRoomByCode(roomCode) }, enabled = roomState !is RoomUiState.Working)
                            (roomState as? RoomUiState.Full)?.takeIf { it.roomCode == roomCode }?.let {
                                ReplacePhoneCard(it) { code, slot -> viewModel.replaceDevice(code, slot) }
                            }
                        }
                        (roomState as? RoomUiState.Error)?.let { ErrorText(it.message) }
                    }
                }
                if (active) item(key = "code") {
                    val open = showCode || phones == null || phones < 2
                    WicktCard {
                        if (open) Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text("Join from the other phone", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                            QrImage(roomCode, Modifier.size(190.dp))
                            CodeActions(roomCode)
                            QuietText("The same code works for every match in here.")
                        } else TextButton(onClick = { showCode = true }, modifier = Modifier.fillMaxWidth()) { Text("Both phones are in. Show the code again") }
                    }
                }
                best?.let { award ->
                    item(key = "series") {
                        WicktCard(selected = true) {
                            Text("Player of the series", style = MaterialTheme.typography.labelLarge)
                            Text("${award.playerName}, ${formatAward(award)}", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        }
                    }
                }
                item(key = "title") { SectionTitle("Matches") }
                if (matches.isEmpty()) item(key = "none") { QuietText("No matches started yet.") }
                items(matches, key = { it.matchId }) { match ->
                    MatchSummaryCard(
                        match, viewModel::matchCard, info = "${dateOf(match.createdAt)}, ${timeOf(match.createdAt)}", showKind = false,
                        selecting = selecting, selected = match.matchId in selected,
                        onClick = { if (selecting) viewModel.toggleRoomMatchSelection(match.matchId) else onOpenMatch(match.matchId) },
                        onLongClick = { viewModel.toggleRoomMatchSelection(match.matchId) },
                        extra = when {
                            !active || selecting -> null
                            !match.isCompleted -> ({ CardButton("Complete match") { completing = match } })
                            MatchCompletion.isEarlyCompleted(match) -> ({ CardButton("Undo complete match") { viewModel.undoCompleteRoomMatch(match.matchId) } })
                            else -> null
                        }
                    )
                }
            }
        }
    }

    if (askExit) ConfirmDialog(
        "Exit shared match?", "You can rejoin later with the same code, as long as a place is free.",
        confirm = "Exit", danger = true, onDismiss = { askExit = false }, onConfirm = { viewModel.exitRoom(); askExit = false }
    )
    completing?.let { m ->
        ConfirmDialog(
            "Complete this match?",
            "${m.teamAName} vs ${m.teamBName} ends now with the score as it stands. " + (if (m.isTest) "" else "The result counts in the stats and on the web page. ") + "You can undo this.",
            confirm = "Complete match", onDismiss = { completing = null }, onConfirm = { viewModel.completeRoomMatch(m.matchId); completing = null }
        )
    }
    if (askDelete) ConfirmDialog(
        if (selected.size == 1) "Delete 1 match?" else "Delete ${selected.size} matches?", "This can't be undone.",
        confirm = "Delete", danger = true, onDismiss = { askDelete = false },
        onConfirm = { viewModel.deleteSelectedRoomMatches(); askDelete = false; selectMode = false }
    )
}

@Composable
private fun CardButton(text: String, onClick: () -> Unit) {
    OutlinedButton(onClick = onClick, modifier = Modifier.fillMaxWidth().heightIn(min = 44.dp)) { Text(text) }
}
