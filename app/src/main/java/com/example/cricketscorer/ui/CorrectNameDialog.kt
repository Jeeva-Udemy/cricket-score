package com.example.cricketscorer.ui

import androidx.compose.foundation.clickable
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.cricketscorer.stats.PlayerIdentity
import com.example.cricketscorer.stats.TeamPicker
import com.example.cricketscorer.viewmodel.ScoringUiState
import com.example.cricketscorer.viewmodel.ScoringViewModel

/** In the middle of a match: tap the wrong name, choose or type the right one. See stats/MatchRename. */
@Composable
internal fun CorrectNameDialog(viewModel: ScoringViewModel, state: ScoringUiState, onDismiss: () -> Unit) {
    val match = state.match ?: return
    val teams = listOf(match.teamAName, match.teamBName)
    var tab by rememberSaveable {
        mutableIntStateOf(if (PlayerIdentity.keyPart(state.currentInnings?.battingTeam.orEmpty()) == PlayerIdentity.keyPart(match.teamBName)) 1 else 0)
    }
    var wrong by rememberSaveable { mutableStateOf("") }
    var right by rememberSaveable { mutableStateOf("") }
    var error by rememberSaveable { mutableStateOf("") }
    var done by rememberSaveable { mutableStateOf("") }
    val team = teams[tab]
    val inScore = state.namesInScore(team)
    val inScoreKeys = inScore.map { PlayerIdentity.keyPart(it) }.toSet()
    val onlyListed = state.chosenNames(team).filter { PlayerIdentity.keyPart(it) !in inScoreKeys }

    fun save() {
        val from = wrong
        val to = right
        viewModel.correctName(team, from, to) { problem ->
            error = problem.orEmpty()
            done = if (problem == null) "$from is now $to in this match." else ""
        }
        wrong = ""
        right = ""
    }

    FullScreenDialog(title = "Correct a name", subtitle = "Changes the whole match, from the first ball.", onDismiss = onDismiss) {
        SegmentTabs(teams, tab, { tab = it; error = ""; done = "" })
        if (error.isNotBlank()) ErrorText(error, Modifier.padding(horizontal = PagePadding, vertical = 4.dp))
        if (done.isNotBlank()) Text(done, Modifier.padding(horizontal = PagePadding, vertical = 4.dp), fontWeight = FontWeight.Bold)
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = PagePadding, vertical = 8.dp)) {
            if (inScore.isEmpty() && onlyListed.isEmpty()) item(key = "none") { QuietText("No players of $team yet.") }
            items(inScore, key = { "s_$it" }) { NameRow(it, "In the scorecard") { wrong = it; error = ""; done = "" } }
            items(onlyListed, key = { "l_$it" }) { NameRow(it, "") { wrong = it; error = ""; done = "" } }
        }
    }

    if (wrong.isNotBlank() && right.isBlank()) {
        val options by produceState(emptyList<TeamPicker.Option>(), team) { value = runCatching { viewModel.nameChoices(team) }.getOrDefault(emptyList()) }
        PlayerPickDialog(
            title = "Who is $wrong really?", subtitle = "Choose a player, or type the right name.",
            names = (onlyListed + options.map { it.name }).distinct().filter { PlayerIdentity.keyPart(it) != PlayerIdentity.keyPart(wrong) },
            notes = options.groupBy { it.name }.mapValues { (_, same) -> if (same.any { !it.isGuest }) "" else same.joinToString(", ") { it.home } },
            onPick = { name ->
                when {
                    PlayerIdentity.keyPart(name) == PlayerIdentity.keyPart(wrong) -> wrong = ""
                    else -> { right = name; if (PlayerIdentity.keyPart(name) !in inScoreKeys) save() }
                }
            },
            onDismiss = { wrong = "" }
        )
    } else if (wrong.isNotBlank()) ConfirmDialog(
        title = "Join $wrong and $right?",
        text = "$right is already in this match. Everything $wrong did is added to $right, and $wrong is gone from this match. This can't be undone.",
        confirm = "Join", danger = true, onConfirm = { save() }, onDismiss = { right = "" }
    )
}

@Composable
private fun NameRow(name: String, detail: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).heightIn(min = 56.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Initials(name)
        Column(Modifier.weight(1f)) {
            Text(name, style = MaterialTheme.typography.bodyLarge)
            if (detail.isNotBlank()) QuietText(detail)
        }
        Icon(Icons.Default.Edit, contentDescription = "Correct this name", tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
