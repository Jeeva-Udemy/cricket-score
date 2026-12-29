package com.example.cricketscorer.ui

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.cricketscorer.data.PlayerEntity
import com.example.cricketscorer.data.SquadEntity
import com.example.cricketscorer.viewmodel.SquadViewModel

/** Teams tab: saved teams and their players. Tap a team to open it, tap a player to change them. */
@Composable
fun SquadScreen(viewModel: SquadViewModel, onPickPlayers: () -> Unit, onAllPlayers: () -> Unit) {
    val teams by viewModel.squads.collectAsState()
    val playersByTeam by viewModel.playersBySquad.collectAsState()
    var openId by rememberSaveable { mutableStateOf<Long?>(null) }
    var adding by rememberSaveable { mutableStateOf(false) }
    var renaming by remember { mutableStateOf<SquadEntity?>(null) }
    var deleting by remember { mutableStateOf<SquadEntity?>(null) }
    var player by remember { mutableStateOf<PlayerEntity?>(null) }

    Column(Modifier.fillMaxSize().imePadding()) {
        ScreenBar("Teams", onBack = null, actions = {
            IconButton(onClick = { adding = true }) { Icon(Icons.Default.Add, contentDescription = "New team") }
        })
        Row(Modifier.fillMaxWidth().padding(horizontal = PagePadding), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(onClick = onPickPlayers, modifier = Modifier.weight(1.4f).heightIn(min = 48.dp)) { Text("Choose players and start") }
            OutlinedButton(onClick = onAllPlayers, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) { Text("All players") }
        }
        if (teams.isEmpty()) EmptyState(
            Icons.Default.Groups, "No teams yet", "Save a team and its players once, then pick them in every match.",
            action = "New team", onAction = { adding = true }
        ) else LazyColumn(
            Modifier.fillMaxSize(), contentPadding = PaddingValues(start = PagePadding, end = PagePadding, top = 8.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            items(teams, key = { it.squadId }) { team ->
                TeamCard(
                    team = team, players = playersByTeam[team.squadId].orEmpty(), open = openId == team.squadId,
                    onToggle = { openId = if (openId == team.squadId) null else team.squadId },
                    menu = listOf(
                        MenuAction("Rename team") { renaming = team },
                        MenuAction("Delete team", danger = true) { deleting = team }
                    ),
                    onAdd = { viewModel.addPlayer(team.squadId, it) }, onPlayer = { player = it }
                )
            }
        }
    }

    if (adding) NameDialog("New team", "Team name", "", "Create", taken = teams.map { it.teamName }, onDismiss = { adding = false }) {
        viewModel.createSquad(it)
        adding = false
    }
    renaming?.let { team ->
        NameDialog("Rename team", "Team name", team.teamName, "Save", taken = teams.map { it.teamName }, onDismiss = { renaming = null }) {
            viewModel.renameSquad(team, it)
            renaming = null
        }
    }
    deleting?.let { team ->
        ConfirmDialog(
            "Delete ${team.teamName}?", "The team and its saved players are deleted. Matches they played stay. This can't be undone.",
            confirm = "Delete", danger = true, onDismiss = { deleting = null },
            onConfirm = { viewModel.deleteSquad(team.squadId); deleting = null }
        )
    }
    player?.let { p ->
        NameDialog(
            "Edit player", "Player name", p.name, "Save", taken = playersByTeam[p.squadId].orEmpty().map { it.name },
            onRemove = { viewModel.deletePlayer(p.playerId); player = null }, onDismiss = { player = null }
        ) {
            viewModel.renamePlayer(p, it)
            player = null
        }
    }
}

@Composable
private fun TeamCard(
    team: SquadEntity, players: List<PlayerEntity>, open: Boolean, onToggle: () -> Unit, menu: List<MenuAction>,
    onAdd: (String) -> Unit, onPlayer: (PlayerEntity) -> Unit
) {
    var newName by rememberSaveable(team.squadId) { mutableStateOf("") }
    val exists = players.any { it.name.equals(newName.trim(), ignoreCase = true) }
    fun add() {
        if (newName.isBlank() || exists) return
        onAdd(newName)
        newName = ""
    }
    WicktCard(Modifier.animateContentSize(), padding = PaddingValues(0.dp)) {
        Row(
            Modifier.fillMaxWidth().clickable(onClick = onToggle).heightIn(min = 68.dp).padding(start = 16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text(team.teamName, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                QuietText("${players.size} ${if (players.size == 1) "player" else "players"}")
            }
            Icon(if (open) Icons.Default.ExpandLess else Icons.Default.ExpandMore, contentDescription = if (open) "Close" else "Open")
            MoreMenu(menu, description = "Options for ${team.teamName}")
        }
        if (open) Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            // The keyboard's Done adds the name and stays here for the next one.
            OutlinedTextField(
                value = newName, onValueChange = { newName = capitalizeFirstLetter(it) },
                label = { Text("Add player") }, singleLine = true, isError = exists,
                supportingText = if (exists) ({ Text("Already in this team") }) else null,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { add() }),
                trailingIcon = {
                    IconButton(onClick = { add() }, enabled = newName.isNotBlank() && !exists) { Icon(Icons.Default.Add, contentDescription = "Add player") }
                },
                modifier = Modifier.fillMaxWidth()
            )
            if (players.isEmpty()) QuietText("No players yet.")
            else {
                PillFlow { players.forEach { p -> Pill(p.name, selected = false) { onPlayer(p) } } }
                QuietText("Tap a player to rename or remove them.")
            }
        }
    }
}

/** One name, for teams and players. Says so when the name is already used. */
@Composable
private fun NameDialog(
    title: String, label: String, initial: String, confirm: String, taken: List<String>,
    onDismiss: () -> Unit, onRemove: (() -> Unit)? = null, onConfirm: (String) -> Unit
) {
    var value by rememberSaveable { mutableStateOf(initial) }
    val exists = !value.trim().equals(initial, ignoreCase = true) && taken.any { it.equals(value.trim(), ignoreCase = true) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column {
                OutlinedTextField(
                    value = value, onValueChange = { value = capitalizeFirstLetter(it) }, label = { Text(label) }, singleLine = true,
                    isError = exists, supportingText = if (exists) ({ Text("This name already exists") }) else null,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words), modifier = Modifier.fillMaxWidth()
                )
                if (onRemove != null) TextButton(onClick = onRemove) { Text("Remove from team", color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = { Button(onClick = { onConfirm(value) }, enabled = value.isNotBlank() && !exists) { Text(confirm) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}
