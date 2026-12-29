package com.example.cricketscorer.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.material3.Surface
import androidx.compose.foundation.BorderStroke
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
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
import com.example.cricketscorer.data.PlayerMergeEntity
import com.example.cricketscorer.stats.PlayerStatsCalculator
import com.example.cricketscorer.viewmodel.PlayerStatsViewModel

/**
 * Page frame of the Stats tab, with "Same person?" for names spelt in two ways:
 *  - choose it in the menu (or hold a player), tick the entries that are one person, tap Combine
 *  - Undo right after, "Split again" on a combined player, or the list in the menu
 * For Admin and Manager only.
 */
@Composable
fun PlayerMergeScaffold(title: String, viewModel: PlayerStatsViewModel, onUpdateNames: () -> Unit, content: @Composable () -> Unit) {
    val mergeMode by viewModel.mergeMode.collectAsState()
    val selectedKeys by viewModel.selectedKeys.collectAsState()
    val merges by viewModel.merges.collectAsState()
    val players by viewModel.players.collectAsState()
    val message by viewModel.message.collectAsState()
    val canMerge by viewModel.canMerge.collectAsState()
    val isAdmin by viewModel.isAdmin.collectAsState()
    val refreshing by viewModel.refreshing.collectAsState()
    val cloudNote by viewModel.cloudNote.collectAsState()
    var showMergeDialog by remember { mutableStateOf(false) }
    var showMergedList by remember { mutableStateOf(false) }
    val snackbarHostState = remember { SnackbarHostState() }
    BackHandler(enabled = mergeMode) { viewModel.setMergeMode(false) }

    LaunchedEffect(message) {
        message?.let { msg ->
            // Right after combining: offer a one-tap Undo.
            val result = snackbarHostState.showSnackbar(
                message = msg.text,
                actionLabel = if (msg.undoMergeIds.isNotEmpty()) "Undo" else null,
                duration = if (msg.undoMergeIds.isNotEmpty()) SnackbarDuration.Long else SnackbarDuration.Short
            )
            viewModel.clearMessage()
            if (result == SnackbarResult.ActionPerformed) viewModel.undoMerges(msg.undoMergeIds)
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            if (mergeMode) SelectionBar(selectedKeys.size, onClose = { viewModel.setMergeMode(false) }) {
                TextButton(onClick = { showMergeDialog = true }, enabled = selectedKeys.size >= 2) { Text("Combine") }
            } else ScreenBar(title, onBack = null, actions = {
                MoreMenu(buildList {
                    if (canMerge && players.size >= 2) add(MenuAction("Same person? Combine names") { viewModel.setMergeMode(true) })
                    if (canMerge && merges.isNotEmpty()) add(MenuAction("Split combined names") { showMergedList = true })
                    if (isAdmin) add(MenuAction("Update names in all matches", onClick = onUpdateNames))
                })
            })
        }
    ) { padding ->
        Column(modifier = Modifier.fillMaxSize().padding(padding)) {
            if (mergeMode) {
                MergeHintCard(
                    suggestions = remember(players) { viewModel.suggestions() },
                    onPickSuggestion = { a, b -> viewModel.selectOnly(listOf(a.playerKey, b.playerKey)) }
                )
            }
            cloudNote?.let { ErrorText(it, Modifier.padding(horizontal = PagePadding, vertical = 4.dp)) }
            RefreshBox(refreshing = refreshing, onRefresh = { viewModel.refresh() }) { content() }
        }
    }

    if (showMergeDialog) {
        val selected = viewModel.selectedPlayers()
        if (selected.size >= 2) {
            MergePlayersDialog(
                selected = selected,
                onDismiss = { showMergeDialog = false },
                onConfirm = { target, finalName ->
                    viewModel.mergePlayers(selected, target, finalName)
                    showMergeDialog = false
                }
            )
        } else {
            LaunchedEffect(Unit) { showMergeDialog = false }
        }
    }

    if (showMergedList) {
        MergedPlayersDialog(
            merges = merges,
            onUndo = { viewModel.undoMerges(listOf(it.mergeId)) },
            onUndoAll = {
                viewModel.revertAll()
                showMergedList = false
            },
            onDismiss = { showMergedList = false }
        )
    }
}

@Composable
private fun MergeHintCard(
    suggestions: List<com.example.cricketscorer.stats.DuplicateNameSuggester.Suggestion>,
    onPickSuggestion: (PlayerStatsCalculator.PlayerCareerStats, PlayerStatsCalculator.PlayerCareerStats) -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                "Tick every entry that is the same person, then tap Combine.",
                style = MaterialTheme.typography.bodySmall
            )
            if (suggestions.isNotEmpty()) {
                Text("Possible duplicates:", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(suggestions) { s ->
                        AssistChip(
                            onClick = { onPickSuggestion(s.first, s.second) },
                            label = { Text("${s.first.playerName} / ${s.second.playerName}") }
                        )
                    }
                }
            }
        }
    }
}

/** A player in the lists: tap opens the profile, or ticks them while combining names. Holding a
 *  player starts combining with that one ticked. [medal] = one of the first three. */
@Composable
internal fun SelectablePlayerCard(
    player: PlayerStatsCalculator.PlayerCareerStats,
    mergeMode: Boolean,
    isSelected: Boolean,
    onToggle: (String) -> Unit,
    /** Non-null = this player was combined and the viewer may split them again. */
    onRevert: (() -> Unit)?,
    onOpen: () -> Unit,
    medal: Medal? = null,
    /** Gets the colour for secondary text on this card. */
    content: @Composable (quiet: Color) -> Unit
) {
    val c = MaterialTheme.colorScheme
    if (medal != null) MedalCard(medal) {
        PlayerCardBody(player, mergeMode, isSelected, onToggle, onRevert, onOpen) { content(medal.quiet) }
    } else Surface(
        shape = MaterialTheme.shapes.medium,
        color = if (isSelected) c.primaryContainer else c.surfaceContainerLowest,
        contentColor = if (isSelected) c.onPrimaryContainer else c.onSurface,
        border = BorderStroke(1.dp, if (isSelected) c.primary else c.outlineVariant)
    ) {
        PlayerCardBody(player, mergeMode, isSelected, onToggle, onRevert, onOpen) { content(c.onSurfaceVariant) }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PlayerCardBody(
    player: PlayerStatsCalculator.PlayerCareerStats, mergeMode: Boolean, isSelected: Boolean, onToggle: (String) -> Unit,
    onRevert: (() -> Unit)?, onOpen: () -> Unit, content: @Composable () -> Unit
) {
    Row(
        Modifier.fillMaxWidth().combinedClickable(
            onClick = { if (mergeMode) onToggle(player.playerKey) else onOpen() },
            onLongClick = { onToggle(player.playerKey) }
        ),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (mergeMode) Checkbox(checked = isSelected, onCheckedChange = null, modifier = Modifier.padding(start = 14.dp))
        Column(modifier = Modifier.weight(1f)) {
            content()
            if (mergeMode && onRevert != null) TextButton(onClick = onRevert, modifier = Modifier.align(Alignment.End)) { Text("Split again") }
        }
    }
}

@Composable
private fun MergePlayersDialog(
    selected: List<PlayerStatsCalculator.PlayerCareerStats>,
    onDismiss: () -> Unit,
    onConfirm: (target: PlayerStatsCalculator.PlayerCareerStats, finalName: String) -> Unit
) {
    // Default target: the entry with the most activity (usually the correctly-spelt one).
    val initial = remember(selected) {
        selected.maxByOrNull { it.batting.innings + it.bowling.inningsBowled + it.matches } ?: selected.first()
    }
    var target by remember { mutableStateOf(initial) }
    var finalName by remember { mutableStateOf(initial.playerName) }
    val teamsDiffer = selected.map { it.team.lowercase() }.toSet().size > 1

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Combine ${selected.size} names") },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState())
            ) {
                Text("Which entry is right? Its team is kept.")
                selected.forEach { p ->
                    ChoiceRow(
                        p.playerName, selected = target.playerKey == p.playerKey,
                        detail = "${p.team.ifBlank { "No team" }}, ${p.matches} matches, ${p.batting.runs} runs, ${p.bowling.wickets} wickets",
                        onClick = { target = p; finalName = p.playerName }
                    )
                }
                OutlinedTextField(
                    value = finalName,
                    onValueChange = { finalName = capitalizeFirstLetter(it) },
                    label = { Text("Correct name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                if (teamsDiffer) ErrorText("These entries are from different teams. Only combine them if it is really one person.")
                QuietText("The stats are added up; you can split them again from the menu. To correct the name in the scorecards too, the Admin uses Update names in all matches.")
            }
        },
        confirmButton = {
            Button(onClick = { onConfirm(target, finalName) }, enabled = finalName.isNotBlank()) { Text("Combine") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@Composable
private fun MergedPlayersDialog(
    merges: List<PlayerMergeEntity>,
    onUndo: (PlayerMergeEntity) -> Unit,
    onUndoAll: () -> Unit,
    onDismiss: () -> Unit
) {
    var confirmAll by remember { mutableStateOf(false) }
    val revertAllButton: (@Composable () -> Unit)? = if (merges.size > 1) {
        {
            TextButton(onClick = { confirmAll = true }) {
                Text("Split all")
            }
        }
    } else null
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Split combined names") },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())
            ) {
                Text(
                    "Splitting gives a name its own stats again.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (merges.isEmpty()) Text("Nothing is combined.")
                merges.sortedByDescending { it.createdAt }.forEach { m ->
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("${m.fromName} → ${m.toName}", fontWeight = FontWeight.SemiBold)
                            val teams = if (m.fromTeam.equals(m.toTeam, ignoreCase = true)) m.toTeam
                            else "${m.fromTeam} → ${m.toTeam}"
                            if (teams.isNotBlank()) {
                                Text(teams, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                        TextButton(onClick = { onUndo(m) }) { Text("Split") }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
        dismissButton = revertAllButton
    )
    if (confirmAll) ConfirmDialog(
        "Split all names?", "Every combined player goes back to separate entries with separate stats.",
        confirm = "Split all", onDismiss = { confirmAll = false }, onConfirm = { confirmAll = false; onUndoAll() }
    )
}
