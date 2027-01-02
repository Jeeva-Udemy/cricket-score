package com.example.cricketscorer.ui

import kotlinx.coroutines.delay
import com.example.cricketscorer.data.isTest
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.QrCode
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.cricketscorer.model.ExtraType
import com.example.cricketscorer.stats.PlayerStatsCalculator
import com.example.cricketscorer.ui.theme.cricket
import com.example.cricketscorer.viewmodel.ScoringUiState
import com.example.cricketscorer.viewmodel.ScoringViewModel

/** The popup that is open on the scoring screen. Saved by name, so turning the phone keeps it. */
internal enum class ScoringPopup {
    NONE, PLAYERS, WICKET, WIDE, NO_BALL, BYE, OVERTHROW, PENALTY, MORE, EDIT_BATTERS, BOWLER, CORRECT_NAME,
    COMPLETE_INNINGS, SET_TARGET, SUPER_OVER, QR, EXIT_ROOM, TAKE_OVER, DELETE
}

@Composable
fun ScoringScreen(
    viewModel: ScoringViewModel,
    matchId: Long,
    inningsId: Long,
    onNavigateBack: () -> Unit,
    onOpenDashboard: (matchId: Long) -> Unit = {}
) {
    LaunchedEffect(matchId, inningsId) { viewModel.loadMatch(matchId, inningsId) }

    val state by viewModel.uiState.collectAsState()
    var popup by rememberSaveable { mutableStateOf(ScoringPopup.NONE) }
    fun close() { popup = ScoringPopup.NONE }

    val match = state.match
    val innings = state.currentInnings
    if (state.isLoading || match == null || innings == null) {
        Column(Modifier.fillMaxSize()) {
            ScreenBar("Match", onBack = onNavigateBack)
            LoadingRows(count = 4, rowHeight = 130)
        }
        return
    }

    // The phone must not lock between balls while it is the one scoring.
    val view = LocalView.current
    val scoringHere = state.canEditScore && !match.isCompleted
    DisposableEffect(view, scoringHere) {
        view.keepScreenOn = scoringHere
        onDispose { view.keepScreenOn = false }
    }

    // ---- "Who's playing?" when a match starts, before the opening players are picked ----
    var playersAsked by remember(match.matchId) { mutableStateOf(false) }
    LaunchedEffect(match.matchId) {
        if (runCatching { viewModel.shouldAskPlayers() }.getOrDefault(false)) popup = ScoringPopup.PLAYERS
        playersAsked = true
    }

    // ---- Fifties, hat-tricks, fours, sixes, wickets ----
    val allBalls = remember(state.allBallEvents, state.allInnings) {
        if (state.allInnings.all { it.inningsId in state.allBallEvents }) state.allInnings.flatMap { state.allBallEvents[it.inningsId].orEmpty() } else null
    }
    val celebration = rememberCelebration(match.matchId, allBalls)
    // The questions below wait a moment, so they don't cover a big celebration.
    val mustAsk = state.showOpeningPlayersPrompt || state.needsBowlerForNewOver
    var mayAsk by remember(mustAsk) { mutableStateOf(false) }
    LaunchedEffect(mustAsk) {
        if (mustAsk) {
            delay(200)
            mayAsk = true
        }
    }
    val askNow = mayAsk && celebration?.moment?.big != true

    Box(Modifier.fillMaxSize()) { Column(Modifier.fillMaxSize()) {
        ScreenBar(
            title = "${match.teamAName} vs ${match.teamBName}",
            onBack = onNavigateBack,
            subtitle = when {
                match.isCompleted -> "Match complete"
                !state.canEditScore -> "View only: ${state.otherScorerName} is scoring"
                state.isSharedMatch -> "You're scoring" + (state.myTeam?.let { " for $it" } ?: "")
                else -> "You're scoring"
            }.let { if (match.isTest) "TEST MATCH  •  $it" else it },
            subtitleColor = if (scoringHere) MaterialTheme.cricket.good else MaterialTheme.colorScheme.onSurfaceVariant,
            actions = {
                if (match.shareCode != null) IconButton(onClick = { popup = ScoringPopup.QR }) {
                    Icon(Icons.Default.QrCode, contentDescription = "Show the code to join this match")
                }
                MoreMenu(buildList {
                    add(MenuAction("Match summary") { onOpenDashboard(match.matchId) })
                    if (viewModel.canEditPlayers()) add(MenuAction("Who's playing") { popup = ScoringPopup.PLAYERS })
                    if (viewModel.canCorrectNames()) add(MenuAction("Correct a name") { popup = ScoringPopup.CORRECT_NAME })
                    if (viewModel.canDelete()) add(MenuAction(if (match.isTest) "Delete test match" else "Delete match", danger = true) { popup = ScoringPopup.DELETE })
                    if (viewModel.isActiveRoomMatch(match.shareCode))
                        add(MenuAction("Exit shared match", danger = true) { popup = ScoringPopup.EXIT_ROOM })
                })
            }
        )
        SegmentTabs(listOf("Score", "Scorecard", "Overs", "Photos"), state.selectedSubTab, { viewModel.selectSubTab(it) })

        // Swipe left / right between the tabs; pull down to refresh.
        SwipeTabs(selected = state.selectedSubTab, count = 4, onSelect = { viewModel.selectSubTab(it) }) { tab ->
            RefreshBox(refreshing = state.refreshing, onRefresh = { viewModel.refresh() }) {
                Column(Modifier.fillMaxSize()) {
                    if (tab == 1 || tab == 2) InningsSwitch(state) { viewModel.selectInningsTab(it) }
                    when (tab) {
                        0 -> ScoreTab(viewModel, state, onOpen = { popup = it }, onShare = { onOpenDashboard(match.matchId) })
                        1 -> ScorecardView(rememberScorecard(innings, state.selectedInningsBallEvents))
                        2 -> OversView(rememberScorecard(innings, state.selectedInningsBallEvents))
                        else -> MatchPhotosTab(match)
                    }
                }
            }
        }
    }
    CelebrationOverlay(celebration) }

    // ---- Questions that must be answered before the next ball ----
    val askPlayers = popup == ScoringPopup.PLAYERS
    if (askNow && state.showOpeningPlayersPrompt && playersAsked && !askPlayers) {
        OpeningPlayersDialog(
            battingTeam = innings.battingTeam,
            bowlingTeam = innings.bowlingTeam,
            batters = state.battingNames.ifEmpty { state.availableIncomingBatsmen },
            bowlers = state.bowlingNames.ifEmpty { state.recentPlayerNames.toList() },
            onLeave = onNavigateBack,
            onConfirm = { striker, nonStriker, bowler -> viewModel.confirmOpeningPlayers(striker, nonStriker, bowler) }
        )
    } else if (askNow && state.needsBowlerForNewOver && state.isCurrentInningsLive && state.canEditScore && !askPlayers) {
        // Only the phone that is scoring is asked, once per over.
        // Closing it leaves the match; it asks again when the match is opened.
        BowlerDialog(state, mandatory = true, onDismiss = onNavigateBack, onUndo = { viewModel.undoLastBall() }) { viewModel.updateBowlerName(it) }
    }

    // ---- Popups opened by a button ----
    when (popup) {
        ScoringPopup.NONE -> Unit
        ScoringPopup.PLAYERS -> MatchPlayersDialog(
            load = { viewModel.matchForPlayers() },
            suggestion = { viewModel.suggestPlayers(it) },
            onDismiss = { close(); viewModel.refreshLineup() },
            dismissLabel = if (state.showOpeningPlayersPrompt) "Skip" else "Cancel"
        )
        ScoringPopup.WICKET -> WicketDialog(state, onDismiss = ::close) { w ->
            viewModel.recordWicket(w.type, w.runs, w.nextBatter, w.end, w.incomingAtStrikerEnd, w.fielder, w.fielder2)
            view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            close()
        }
        ScoringPopup.WIDE, ScoringPopup.NO_BALL, ScoringPopup.BYE -> {
            val type = when (popup) {
                ScoringPopup.WIDE -> ExtraType.WIDE
                ScoringPopup.NO_BALL -> ExtraType.NO_BALL
                else -> ExtraType.BYE
            }
            ExtraRunsDialog(type, onDismiss = ::close) { viewModel.recordExtra(type, it); tap(view); close() }
        }
        ScoringPopup.OVERTHROW -> OverthrowDialog(onDismiss = ::close) { viewModel.recordOverthrow(it); tap(view); close() }
        ScoringPopup.PENALTY -> PenaltyRunsDialog(onDismiss = ::close) { viewModel.recordPenalty(it); tap(view); close() }
        ScoringPopup.MORE -> MoreActionsDialog(state, onDismiss = ::close, onOpen = { popup = it }, onSwap = { viewModel.swapStrike(); close() })
        ScoringPopup.EDIT_BATTERS -> EditBattersDialog(innings.strikerName, innings.nonStrikerName, state.availableIncomingBatsmen, ::close) { s, n ->
            viewModel.updateBatsmanNames(s, n)
            close()
        }
        ScoringPopup.BOWLER -> BowlerDialog(state, mandatory = false, onDismiss = ::close) { viewModel.updateBowlerName(it); close() }
        ScoringPopup.CORRECT_NAME -> CorrectNameDialog(viewModel, state, onDismiss = ::close)
        ScoringPopup.COMPLETE_INNINGS -> CompleteInningsDialog(
            runs = innings.totalRuns, wickets = innings.wickets, maxWickets = state.maxWickets,
            setsTarget = innings.inningsNumber % 2 == 1, nextTeam = innings.bowlingTeam, onDismiss = ::close
        ) { r, w -> viewModel.completeInningsManually(r, w); close() }
        ScoringPopup.SET_TARGET -> SetTargetDialog(innings.target, onDismiss = ::close) { viewModel.setManualTarget(it); close() }
        ScoringPopup.SUPER_OVER -> SuperOverDialog(match.teamAName, match.teamBName, onDismiss = ::close) { viewModel.startSuperOver(it); close() }
        ScoringPopup.QR -> match.shareCode?.let { ShareCodeDialog(it, ::close) }
        ScoringPopup.EXIT_ROOM -> ConfirmDialog(
            title = "Exit shared match?",
            text = "This phone stops scoring this match. The other phone stays in it, and a different phone can take your place.",
            confirm = "Exit", danger = true, onDismiss = ::close,
            onConfirm = { viewModel.exitRoom(); close(); onNavigateBack() }
        )
        ScoringPopup.DELETE -> ConfirmDialog(
            title = if (match.isTest) "Delete test match?" else "Delete match?", text = if (match.isTest) DELETE_TEST_TEXT else DELETE_MATCH_TEXT,
            confirm = "Delete", danger = true, onDismiss = ::close,
            onConfirm = {
                close()
                viewModel.deleteMatch { problem ->
                    if (problem == null) onNavigateBack()
                    else android.widget.Toast.makeText(view.context, problem, android.widget.Toast.LENGTH_LONG).show()
                }
            }
        )
        ScoringPopup.TAKE_OVER -> TakeoverDialog(
            score = "${innings.battingTeam} ${innings.totalRuns}/${innings.wickets} (${state.oversDisplay})",
            onDismiss = ::close
        ) { close(); viewModel.takeOverScoring() }
    }
}

private fun tap(view: View) { view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY) }

/** 1st / 2nd innings, above the scorecard and overs. A Super Over always shows itself. */
@Composable
private fun InningsSwitch(state: ScoringUiState, onSelect: (Int) -> Unit) {
    val first = state.allInnings.firstOrNull { it.inningsNumber == 1 }
    val second = state.allInnings.firstOrNull { it.inningsNumber == 2 }
    if ((state.match?.currentInningsNumber ?: 1) >= 3 || first == null || second == null) return
    Row(Modifier.fillMaxWidth().padding(horizontal = PagePadding, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(first, second).forEachIndexed { i, inn ->
            BigChoice(
                "${inn.battingTeam} ${inn.totalRuns}/${inn.wickets}", selected = state.selectedTabIndex == i,
                onClick = { onSelect(i) }, modifier = Modifier.weight(1f)
            )
        }
    }
}

@Composable
private fun ScoreTab(viewModel: ScoringViewModel, state: ScoringUiState, onOpen: (ScoringPopup) -> Unit, onShare: () -> Unit) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = PagePadding, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        InningsSwitch(state) { viewModel.selectInningsTab(it) }
        Board(state)
        when {
            state.matchCompleteMessage != null -> MatchCompleteCard(viewModel, state, onOpen, onShare)
            !state.isCurrentInningsLive -> WicktCard { Text("This innings is over. Choose the other innings to go on scoring.") }
            !state.canEditScore -> ViewOnlyCard(state) { onOpen(ScoringPopup.TAKE_OVER) }
            else -> ScoringPad(viewModel, state, onOpen)
        }
    }
}

@Composable
private fun Board(state: ScoringUiState) {
    val innings = state.currentInnings ?: return
    val match = state.match ?: return
    val c = MaterialTheme.cricket
    val overs = if (innings.isSuperOver) 1 else match.totalOvers
    ScoreBoard {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
            Column(Modifier.weight(1f)) {
                Text(
                    innings.battingTeam + if (innings.isSuperOver) "  •  Super Over" else "", color = c.onBoardQuiet,
                    style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis
                )
                RollingScore("${innings.totalRuns}/${innings.wickets}")
            }
            Column(horizontalAlignment = Alignment.End) {
                Text("${state.oversDisplay} / $overs ov", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text("Run rate %.2f".format(state.runRate), color = c.onBoardQuiet, style = MaterialTheme.typography.bodyMedium)
                if (state.isCurrentInningsLive) state.requiredRate?.let {
                    Text("Needed %.2f".format(it), color = c.onBoardQuiet, style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
        if (state.target != null && state.isCurrentInningsLive) Surface(color = c.highlight, contentColor = c.onHighlight, shape = RoundedCornerShape(10.dp)) {
            Text(
                "Need ${state.runsNeeded} from ${state.ballsRemaining} balls  (target ${state.target})",
                Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 7.dp), fontWeight = FontWeight.Bold
            )
        }
        if (!innings.isCompleted) {
            fun figures(name: String) = state.batsmanStats.firstOrNull { it.name == name }.let { "${it?.runs ?: 0} (${it?.ballsFaced ?: 0})" }
            BoardLine(innings.strikerName + " *", figures(innings.strikerName), strong = true)
            BoardLine(innings.nonStrikerName, figures(innings.nonStrikerName))
            BoardLine(
                "Bowling: ${innings.currentBowlerName}",
                state.currentBowlerFigures?.let { "${it.wickets}/${it.runsConceded} (${it.oversBowled})" } ?: "0/0 (0.0)"
            )
        }
        val balls = state.currentOverBalls
        if (balls.isNotEmpty()) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("This over", color = c.onBoardQuiet, style = MaterialTheme.typography.labelMedium)
            // A long over (many wides) scrolls; the newest ball is always in view.
            val listState = rememberLazyListState()
            LaunchedEffect(balls.size) { listState.animateScrollToItem(balls.lastIndex) }
            LazyRow(state = listState, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                items(balls, key = { it.ballId }) { BallBadge(ballLabel(it), ballKind(it)) }
            }
        }
    }
}

@Composable
private fun BoardLine(name: String, figures: String, strong: Boolean = false) {
    val color = if (strong) MaterialTheme.cricket.onBoard else MaterialTheme.cricket.onBoardQuiet
    val weight = if (strong) FontWeight.Bold else FontWeight.Normal
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(name, Modifier.weight(1f), color = color, fontWeight = weight, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(figures, color = color, fontWeight = weight)
    }
}

// ------------------------------------------------------------------ the buttons

@Composable
private fun ScoringPad(viewModel: ScoringViewModel, state: ScoringUiState, onOpen: (ScoringPopup) -> Unit) {
    val view = LocalView.current
    val c = MaterialTheme.cricket
    val plain = MaterialTheme.colorScheme.surfaceContainerLowest to MaterialTheme.colorScheme.onSurface
    fun run(runs: Int) { tap(view); viewModel.recordRuns(runs) }

    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        listOf(0, 1, 2).forEach { r -> RunKey("$r", plain, outlined = true) { run(r) } }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        RunKey("3", plain, outlined = true) { run(3) }
        RunKey("4", c.four to c.onFour) { run(4) }
        RunKey("6", c.six to c.onSix) { run(6) }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        PadKey("Wide", c.extra to c.onExtra) { onOpen(ScoringPopup.WIDE) }
        PadKey("No ball", c.extra to c.onExtra) { onOpen(ScoringPopup.NO_BALL) }
        PadKey("Bye", c.extra to c.onExtra) { onOpen(ScoringPopup.BYE) }
        PadKey("More", MaterialTheme.colorScheme.secondaryContainer to MaterialTheme.colorScheme.onSecondaryContainer) { onOpen(ScoringPopup.MORE) }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        val last = state.lastBall
        OutlinedButton(
            onClick = { tap(view); viewModel.undoLastBall() }, enabled = last != null, shape = MaterialTheme.shapes.medium,
            modifier = Modifier.weight(1f).heightIn(min = 60.dp)
        ) { Text(if (last == null) "Undo" else "Undo ${ballInWords(last)}", fontWeight = FontWeight.Bold, maxLines = 2) }
        Button(
            onClick = { onOpen(ScoringPopup.WICKET) }, shape = MaterialTheme.shapes.medium,
            modifier = Modifier.weight(1.5f).heightIn(min = 60.dp),
            colors = ButtonDefaults.buttonColors(containerColor = c.wicket, contentColor = c.onWicket)
        ) { Text("Wicket", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold) }
    }
    QuietText(if (state.currentInnings?.isSuperOver == true) "Super Over: 1 over, ends at 2 wickets" else "All out at ${state.maxWickets} wickets")
}

@Composable
private fun RowScope.RunKey(text: String, colors: Pair<Color, Color>, outlined: Boolean = false, onClick: () -> Unit) {
    Surface(
        onClick = onClick, modifier = Modifier.weight(1f).heightIn(min = 76.dp), shape = MaterialTheme.shapes.medium,
        color = colors.first, contentColor = colors.second,
        border = if (outlined) BorderStroke(1.dp, MaterialTheme.colorScheme.outline) else null
    ) {
        Box(Modifier.heightIn(min = 76.dp), contentAlignment = Alignment.Center) { Text(text, style = MaterialTheme.typography.displaySmall) }
    }
}

@Composable
private fun RowScope.PadKey(text: String, colors: Pair<Color, Color>, onClick: () -> Unit) {
    Surface(
        onClick = onClick, modifier = Modifier.weight(1f).heightIn(min = 50.dp), shape = MaterialTheme.shapes.small,
        color = colors.first, contentColor = colors.second
    ) {
        Box(Modifier.heightIn(min = 50.dp), contentAlignment = Alignment.Center) {
            Text(text, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, maxLines = 1)
        }
    }
}

// ------------------------------------------------------------------ cards instead of the buttons

@Composable
private fun MatchCompleteCard(viewModel: ScoringViewModel, state: ScoringUiState, onOpen: (ScoringPopup) -> Unit, onShare: () -> Unit) {
    val best by produceState<PlayerStatsCalculator.PlayerAward?>(null, state.match) {
        value = runCatching { viewModel.playerOfTheMatch() }.getOrNull()
    }
    WicktCard(selected = true) {
        Text("Match complete", style = MaterialTheme.typography.labelLarge)
        Text(state.matchCompleteMessage.orEmpty(), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        best?.let { Text("Player of the match: ${it.playerName}, ${formatAward(it)}", style = MaterialTheme.typography.bodyMedium) }
        // The offer comes back by itself when the Super Over is tied too.
        if (state.canStartSuperOver && state.canEditScore) WideButton("Start Super Over", onClick = { onOpen(ScoringPopup.SUPER_OVER) })
        WideButton("Share match summary", onClick = onShare)
        if (state.canEditScore && state.lastBall != null) TextButton(onClick = { viewModel.undoLastBall() }) { Text("Undo last ball") }
    }
}

@Composable
private fun ViewOnlyCard(state: ScoringUiState, onTakeOver: () -> Unit) {
    val innings = state.currentInnings ?: return
    WicktCard {
        Text("View only", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        Text(
            if (state.match?.shareCode != null && state.takeoverDeviceId == null)
                "${innings.battingTeam} scores this innings on their phone. You score when ${innings.bowlingTeam} bats."
            else "${state.otherScorerName} is scoring on another phone. The score updates here by itself."
        )
        state.lastBall?.let { QuietText("Last ball ${formatRelativeTime(it.timestamp)}") }
        OutlinedButton(onClick = onTakeOver, enabled = !state.takeoverInProgress, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
            Text(if (state.takeoverInProgress) "Getting the latest score…" else "Score from this phone")
        }
        state.takeoverError?.let { ErrorText(it) }
    }
}
