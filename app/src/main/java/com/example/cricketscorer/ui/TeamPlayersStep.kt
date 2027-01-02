package com.example.cricketscorer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import com.example.cricketscorer.stats.PlayerIdentity
import com.example.cricketscorer.stats.TeamPicker
import com.example.cricketscorer.viewmodel.MatchSetupViewModel

/**
 * New match, step 2: tick who plays, from everyone on the Players page. They are listed by their own
 * team, and each team opens and closes like the days in Matches. The team itself comes first and is
 * open; players of the others can help out and keep their own stats.
 */
@Composable
internal fun TeamPlayersStep(viewModel: MatchSetupViewModel, modifier: Modifier = Modifier) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var search by rememberSaveable(tab) { mutableStateOf("") }
    val teamA = tab == 0
    val team = if (teamA) viewModel.teamAName else viewModel.teamBName
    val picks = if (teamA) viewModel.picksA else viewModel.picksB
    val otherPicks = if (teamA) viewModel.picksB else viewModel.picksA
    val pool = viewModel.pool
    // Teams that were tapped: the team itself starts open, all others closed.
    var toggled by rememberSaveable(tab) { mutableStateOf(emptyList<String>()) }

    Column(modifier.fillMaxWidth()) {
        Text(
            "Who is playing?", Modifier.padding(start = PagePadding, end = PagePadding, top = 14.dp),
            style = MaterialTheme.typography.headlineMedium
        )
        SegmentTabs(
            listOf("${viewModel.teamAName} (${viewModel.picksA.size})", "${viewModel.teamBName} (${viewModel.picksB.size})"), tab, { tab = it }
        )
        if (pool == null) {
            LoadingRows(rowHeight = 56)
            return@Column
        }
        val options = remember(pool, picks, otherPicks, team) { viewModel.optionsFor(teamA) }
        val typed = PlayerIdentity.clean(search)
        val shown = remember(options, typed) {
            if (typed.isEmpty()) options else options.filter { it.name.contains(typed, true) || it.home.contains(typed, true) }
        }
        val groups = remember(shown, team) { TeamPicker.byTeam(shown, team) }
        val added = picks.filter { it.option == null && (typed.isEmpty() || it.name.contains(typed, true)) }
        val exists = options.any { it.name.equals(typed, true) } || picks.any { it.name.equals(typed, true) }

        OutlinedTextField(
            value = search, onValueChange = { search = capitalizeWords(it) }, placeholder = { Text("Search or add a new player") },
            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) }, singleLine = true,
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words),
            modifier = Modifier.fillMaxWidth().padding(horizontal = PagePadding)
        )
        Row(Modifier.fillMaxWidth().padding(start = PagePadding, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("${picks.size} ${if (picks.size == 1) "player" else "players"} chosen", Modifier.weight(1f), fontWeight = FontWeight.Bold)
            TextButton(onClick = { viewModel.pickLastTeam(teamA) }, enabled = viewModel.hasLastTeam(teamA)) { Text("Same as last match") }
            TextButton(onClick = { viewModel.clearPicks(teamA) }, enabled = picks.isNotEmpty()) { Text("Clear") }
        }
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = PagePadding, end = PagePadding, bottom = 16.dp)) {
            if (typed.isNotEmpty() && !exists) item(key = "add") {
                val alike = remember(options, typed) { TeamPicker.lookalikes(options, typed) }
                WicktCard(Modifier.padding(vertical = 6.dp), padding = PaddingValues(12.dp)) {
                    if (alike.isNotEmpty()) {
                        Text("Is it one of these?", fontWeight = FontWeight.Bold)
                        PillFlow {
                            alike.filter { it.blocked == null }.take(6).forEach { o ->
                                Pill(o.name + if (o.isGuest) " (${o.home})" else "", selected = picks.any { it.key == o.key }) {
                                    viewModel.setPicked(teamA, o, true)
                                    search = ""
                                }
                            }
                        }
                    }
                    TextButton(onClick = { viewModel.addNewPlayer(teamA, typed); search = "" }) {
                        Icon(Icons.Default.PersonAdd, contentDescription = null, modifier = Modifier.padding(end = 8.dp))
                        Text("Add \"$typed\" as a new player")
                    }
                }
            }
            items(added, key = { "new_${it.key}" }) { p ->
                PlayerTick(p.name, "New player", "", true, null) { viewModel.removePick(teamA, p.key) }
            }
            groups.forEachIndexed { index, (title, players) ->
                val group = PlayerIdentity.keyPart(title)
                val own = group == PlayerIdentity.keyPart(team)
                // While searching, every team with a match is open.
                val open = typed.isNotEmpty() || (own != (group in toggled))
                if (!own && (index == 0 || PlayerIdentity.keyPart(groups[index - 1].first) == PlayerIdentity.keyPart(team))) item(key = "guests") {
                    QuietText("Players of other teams can play for $team today. Their runs and wickets still count for them.", Modifier.padding(top = 10.dp))
                }
                item(key = "team_$group", contentType = "team") {
                    val chosen = players.count { o -> picks.any { it.key == o.key } }
                    GroupHeader(
                        title.ifBlank { "No team" },
                        "${players.size} ${if (players.size == 1) "player" else "players"}" + if (chosen > 0) "  •  $chosen chosen" else "",
                        open, Modifier.padding(top = 6.dp)
                    ) { toggled = if (group in toggled) toggled - group else toggled + group }
                }
                if (open) items(players, key = { "p_${it.key}" }, contentType = { "player" }) { o ->
                    PlayerTick(o.name, "", o.thumbnail, picks.any { it.key == o.key }, o.blocked) { viewModel.setPicked(teamA, o, it) }
                }
            }
            if (shown.isEmpty() && added.isEmpty() && typed.isEmpty()) item(key = "none") {
                QuietText("No players yet. Type a name above to add the first one.", Modifier.padding(vertical = 16.dp))
            }
        }
    }
}

@Composable
private fun PlayerTick(name: String, detail: String, photo: String, checked: Boolean, blocked: String?, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp)
            .toggleable(value = checked, enabled = blocked == null || checked, role = Role.Checkbox, onValueChange = onChange)
            .alpha(if (blocked == null || checked) 1f else 0.6f),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Checkbox(checked = checked, onCheckedChange = null, enabled = blocked == null || checked)
        PlayerPhoto(photo, name, 40.dp)
        Column(Modifier.weight(1f)) {
            Text(name, style = MaterialTheme.typography.bodyLarge, fontWeight = if (checked) FontWeight.Bold else FontWeight.Normal)
            val line = blocked ?: detail
            if (line.isNotBlank()) QuietText(line)
        }
    }
}
