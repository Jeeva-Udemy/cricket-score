package com.example.cricketscorer.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.example.cricketscorer.model.TossDecision
import com.example.cricketscorer.viewmodel.MatchSetupViewModel

private val StepTitles = listOf("Which teams?", "Who is playing?", "How long is the match?", "Who won the toss?", "Who starts?")

/** New match in five short steps. The button at the bottom says what is still missing. */
@Composable
fun MatchSetupScreen(
    viewModel: MatchSetupViewModel,
    // Null from Home's "Start match" (one phone); the shared match's code from inside it.
    roomCode: String? = null,
    onNavigateBack: () -> Unit,
    onMatchStarted: (matchId: Long, inningsId: Long) -> Unit
) {
    LaunchedEffect(roomCode) { viewModel.configureForRoom(roomCode) }

    val teams by viewModel.squads.collectAsState()
    var step by rememberSaveable { mutableIntStateOf(0) }
    val back: () -> Unit = { if (step > 0) step-- else onNavigateBack() }
    BackHandler(enabled = step > 0) { step-- }

    val teamA = viewModel.teamAName
    val teamB = viewModel.teamBName
    val overs = viewModel.totalOvers.toIntOrNull()
    val perSide = viewModel.playersPerTeam.toIntOrNull()
    val aBats = (viewModel.tossDecision == TossDecision.BAT) == (viewModel.tossWinnerTeam == teamA)
    val batters = (if (aBats) viewModel.picksA else viewModel.picksB).map { it.name }
    val bowlers = (if (aBats) viewModel.picksB else viewModel.picksA).map { it.name }
    // Chosen before the toss was changed: now in the wrong team.
    fun wrongSide(name: String, own: List<String>, other: List<String>) = name.isNotBlank() && name !in own && name in other
    LaunchedEffect(step) { if (step == 1) viewModel.preparePlayers() }
    val missing: String? = when (step) {
        0 -> when {
            teamA.isBlank() || teamB.isBlank() -> "Choose both teams"
            teamA.trim().equals(teamB.trim(), ignoreCase = true) -> "Choose two different teams"
            else -> null
        }
        1 -> when {
            viewModel.picksA.size < 2 -> "Choose at least 2 players of $teamA"
            viewModel.picksB.size < 2 -> "Choose at least 2 players of $teamB"
            else -> null
        }
        2 -> when {
            overs == null || overs !in 1..100 -> "Enter the number of overs"
            perSide == null || perSide !in 2..20 -> "Enter the players per team"
            else -> null
        }
        3 -> when {
            viewModel.tossWinnerTeam != teamA && viewModel.tossWinnerTeam != teamB -> "Choose who won the toss"
            viewModel.activeRoomCode != null && viewModel.scoringTeam == null -> "Choose the team this phone scores for"
            else -> null
        }
        else -> when {
            viewModel.strikerName.isBlank() || wrongSide(viewModel.strikerName, batters, bowlers) -> "Choose the striker"
            viewModel.nonStrikerName.isBlank() || wrongSide(viewModel.nonStrikerName, batters, bowlers) -> "Choose the non-striker"
            viewModel.strikerName.trim().equals(viewModel.nonStrikerName.trim(), ignoreCase = true) -> "Choose two different batters"
            viewModel.openingBowlerName.isBlank() || wrongSide(viewModel.openingBowlerName, bowlers, batters) -> "Choose the bowler"
            else -> null
        }
    }

    Column(Modifier.fillMaxSize().imePadding()) {
        ScreenBar(if (viewModel.isTest) "New test match" else "New match", onBack = back, subtitle = viewModel.activeRoomCode?.let { "Shared match $it" })
        Row(Modifier.fillMaxWidth().padding(horizontal = PagePadding), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            StepTitles.indices.forEach { i ->
                Box(
                    Modifier.weight(1f).height(5.dp)
                        .background(if (i <= step) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant, CircleShape)
                )
            }
        }
        // Its long list scrolls by itself.
        if (step == 1) TeamPlayersStep(viewModel, Modifier.weight(1f))
        else Column(
            Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(PagePadding).animateContentSize(),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Text(StepTitles[step], style = MaterialTheme.typography.headlineMedium)
            when (step) {
                0 -> {
                    TeamPickField("Team A", teamA, teams.filter { it.teamName != teamB }, { viewModel.selectSquadForTeamA(it) }, { viewModel.typeTeamName(true, it) })
                    Text("vs", Modifier.fillMaxWidth(), textAlign = TextAlign.Center, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    TeamPickField("Team B", teamB, teams.filter { it.teamName != teamA }, { viewModel.selectSquadForTeamB(it) }, { viewModel.typeTeamName(false, it) })
                    if (teams.isEmpty()) QuietText("Teams saved under Teams show here. You can also type a new one.")
                    if (viewModel.canTest) TestChoice(viewModel.testChosen) { viewModel.testChosen = it }
                }
                2 -> {
                    Text("Overs", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    PillFlow { listOf(5, 6, 8, 10, 12, 15, 20).forEach { n -> Pill("$n", selected = overs == n) { viewModel.totalOvers = "$n" } } }
                    StepperField("Overs", viewModel.totalOvers, { viewModel.totalOvers = it }, min = 1, max = 100)
                    Text("Players per team", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    StepperField("Players", viewModel.playersPerTeam, { viewModel.playersPerTeam = it }, min = 2, max = 20)
                    val most = maxOf(viewModel.picksA.size, viewModel.picksB.size)
                    if (perSide != null && perSide >= 2) QuietText("The innings ends by itself at ${perSide - 1} wickets.")
                    if (most in 2..20 && perSide != most) Row(verticalAlignment = Alignment.CenterVertically) {
                        QuietText("You chose ${viewModel.picksA.size} and ${viewModel.picksB.size} players.", Modifier.weight(1f))
                        TextButton(onClick = { viewModel.playersPerTeam = "$most" }) { Text("Use $most") }
                    }
                }
                3 -> {
                    TeamChoice(teamA, teamB, viewModel.tossWinnerTeam) { viewModel.tossWinnerTeam = it }
                    Text("They chose to", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        BigChoice("Bat first", viewModel.tossDecision == TossDecision.BAT, { viewModel.tossDecision = TossDecision.BAT }, Modifier.weight(1f))
                        BigChoice("Bowl first", viewModel.tossDecision == TossDecision.BOWL, { viewModel.tossDecision = TossDecision.BOWL }, Modifier.weight(1f))
                    }
                    if (viewModel.activeRoomCode != null) {
                        Text("Which team does this phone score for?", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        TeamChoice(teamA, teamB, viewModel.scoringTeam) { viewModel.scoringTeam = it }
                        QuietText("Each phone scores while its own team bats. The other phone watches.")
                    }
                }
                else -> {
                    Text("${if (aBats) teamA else teamB} batting", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    PlayerPickerField("Striker", viewModel.strikerName, { viewModel.strikerName = it }, batters.filter { it != viewModel.nonStrikerName })
                    PlayerPickerField("Non-striker", viewModel.nonStrikerName, { viewModel.nonStrikerName = it }, batters.filter { it != viewModel.strikerName })
                    Text("${if (aBats) teamB else teamA} bowling", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    PlayerPickerField("Bowler", viewModel.openingBowlerName, { viewModel.openingBowlerName = it }, bowlers)
                }
            }
            viewModel.errorMessage?.let { ErrorText(it) }
        }
        Surface(color = MaterialTheme.colorScheme.surfaceContainer, shadowElevation = 8.dp) {
            Column(Modifier.fillMaxWidth().padding(PagePadding), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (missing != null) QuietText(missing)
                WideButton(
                    if (step < StepTitles.lastIndex) "Next" else if (viewModel.starting) "Starting…" else "Start match",
                    enabled = missing == null && !viewModel.starting,
                    onClick = { if (step < StepTitles.lastIndex) step++ else viewModel.startMatch(onMatchStarted) }
                )
            }
        }
    }
}

@Composable
private fun TeamChoice(teamA: String, teamB: String, selected: String?, onSelect: (String) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        listOf(teamA, teamB).forEach { team -> BigChoice(team, team == selected, { onSelect(team) }, Modifier.weight(1f)) }
    }
}
