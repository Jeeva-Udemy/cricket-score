package com.example.cricketscorer.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ExitToApp
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.QrCode
import androidx.compose.material.icons.filled.Dashboard
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Divider
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.cricketscorer.data.BallEventEntity
import com.example.cricketscorer.model.DismissedEnd
import com.example.cricketscorer.model.ExtraType
import com.example.cricketscorer.model.WicketType
import com.example.cricketscorer.stats.CreasePositions
import com.example.cricketscorer.stats.ScorecardCalculator
import com.example.cricketscorer.viewmodel.ScoringViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ScoringScreen(
    viewModel: ScoringViewModel,
    matchId: Long,
    inningsId: Long,
    onNavigateBack: () -> Unit,
    onOpenDashboard: (matchId: Long) -> Unit = {}
) {
    LaunchedEffect(matchId, inningsId) {
        viewModel.loadMatch(matchId, inningsId)
    }

    val state by viewModel.uiState.collectAsState()
    var showWicketDialog by remember { mutableStateOf(false) }
    var showExtraDialogFor by remember { mutableStateOf<ExtraType?>(null) }
    var showPlayersDialog by remember { mutableStateOf(false) }
    var showPenaltyDialog by remember { mutableStateOf(false) }
    var showOverthrowDialog by remember { mutableStateOf(false) }
    var showEditBatsmenDialog by remember { mutableStateOf(false) }
    var showEditBowlerDialog by remember { mutableStateOf(false) }
    // True when the bowler dialog was opened automatically after an over (mandatory,
    // no Cancel); false when opened via the manual "Change Bowler" button (optional).
    var isBowlerChangeMandatory by remember { mutableStateOf(false) }
    var showCompleteInningsDialog by remember { mutableStateOf(false) }
    var showSetTargetDialog by remember { mutableStateOf(false) }
    // req #3 (Super Over): which team bats first is now picked by the user instead of always
    // mirroring the match's own 1st/2nd innings order.
    var showSuperOverTeamDialog by remember { mutableStateOf(false) }
    // req: QR code option (alongside the plain text code) so the other phone can join by
    // scanning instead of typing the 6-character Match Code.
    var showShareQrDialog by remember { mutableStateOf(false) }
    // req: an Exit button reachable from here — the emergency case where whoever is holding
    // the phone that's scoring has to leave the ground mid-match and hand off to another
    // device.
    var showExitRoomDialog by remember { mutableStateOf(false) }
    // "Score from this phone": the phone that was scoring died or can't continue.
    var showTakeoverDialog by remember { mutableStateOf(false) }

    if (state.isLoading || state.match == null || state.currentInnings == null) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator()
        }
        return
    }

    val innings = state.currentInnings!!
    val allInnings = state.allInnings

    // ---- "Who's playing?" when a match starts, before the opening players are picked ----
    var playersAsked by remember(state.match?.matchId) { mutableStateOf(false) }
    LaunchedEffect(state.match?.matchId) {
        if (runCatching { viewModel.shouldAskPlayers() }.getOrDefault(false)) showPlayersDialog = true
        playersAsked = true
    }

    // ---- Auto Bowler Selection Dialog Prompt After Every Over ----
    // req #1/#2: only the device that's actually allowed to edit this innings should ever
    // see this mandatory popup. Previously it fired on BOTH phones after every over — on the
    // device that isn't scoring, it had no squad to offer either (see req #3 fix in
    // CricketRepository.getSnapshotForMatch), so it was an unusable, unmissable dialog.
    LaunchedEffect(innings.completedOvers, state.canEditScore, state.needsBowlerForNewOver) {
        // Only prompt if the bowler for the new over hasn't been picked yet — otherwise
        // re-opening this screen would ask again even though one was already selected.
        if (state.needsBowlerForNewOver &&
            state.isCurrentInningsLive && state.canEditScore
        ) {
            isBowlerChangeMandatory = true
            showEditBowlerDialog = true
        }
    }

    Column(
        modifier = Modifier.fillMaxSize()
    ) {
        if (showPlayersDialog) MatchPlayersDialog(
            load = { viewModel.matchForPlayers() },
            suggestion = { viewModel.suggestPlayers(it) },
            onDismiss = { showPlayersDialog = false },
            dismissLabel = if (state.showOpeningPlayersPrompt) "Skip" else "Cancel"
        )
        TopAppBar(
            title = {
                Column {
                    Text("${innings.battingTeam} vs ${innings.bowlingTeam}")
                    // Cloud Sync: show the room's code so it can be read/shared to the other
                    // phone (Home > Room). Absent only if the initial push to Firestore
                    // failed (e.g. no network) when the match was created.
                    state.match?.shareCode?.let { code ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                "Match Code: $code",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            // req: QR option alongside the plain code, so the other phone can
                            // just scan instead of typing it in.
                            IconButton(
                                onClick = { showShareQrDialog = true },
                                modifier = Modifier.height(20.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.QrCode,
                                    contentDescription = "Show QR code to join this match",
                                    modifier = Modifier.height(16.dp)
                                )
                            }
                            // req: an Exit button reachable from here — e.g. the device
                            // scoring the match has to leave the ground mid-match.
                            if (viewModel.isActiveRoomMatch(code)) {
                                IconButton(
                                    onClick = { showExitRoomDialog = true },
                                    modifier = Modifier.height(20.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.ExitToApp,
                                        contentDescription = "Exit shared match",
                                        modifier = Modifier.height(16.dp)
                                    )
                                }
                            }
                        }
                    }
                    // req #3/#4: make it obvious which device currently has the ball, so
                    // "why can't I enter anything" is never a mystery on the read-only phone.
                    if (state.isSharedMatch) {
                        val label = when {
                            !state.canEditScore -> "View only — ${state.otherScorerName} is scoring"
                            state.takeoverDeviceId != null -> "You're scoring this match"
                            else -> "You're scoring (${state.myTeam ?: "this team"})"
                        }
                        Text(
                            label,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = if (state.canEditScore) MaterialTheme.colorScheme.primary
                                    else MaterialTheme.colorScheme.error
                        )
                    }
                }
            },
            navigationIcon = {
                IconButton(onClick = onNavigateBack) {
                    Icon(imageVector = Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                }
            },
            actions = {
                if (viewModel.canEditPlayers()) IconButton(onClick = { showPlayersDialog = true }) {
                    Icon(imageVector = Icons.Default.Groups, contentDescription = "Who played")
                }
                // Match Dashboard: one-image summary of the whole match to share on WhatsApp.
                IconButton(onClick = { state.match?.let { onOpenDashboard(it.matchId) } }) {
                    Icon(imageVector = Icons.Default.Dashboard, contentDescription = "Match dashboard")
                }
            }
        )

        // ---- Top Innings Tab Switcher ----
        // req #3: once a Super Over starts (innings 3+), there's no "1st/2nd innings" to
        // toggle between any more — ScoringUiState.currentInnings itself switches to always
        // showing the live Super Over innings at that point, so this tab bar would just be
        // stale/misleading. Swap it for a plain banner naming which team is batting instead.
        if ((state.match?.currentInningsNumber ?: 1) < 3) {
            TabRow(selectedTabIndex = state.selectedTabIndex) {
                val inn1 = allInnings.firstOrNull { it.inningsNumber == 1 }
                val inn2 = allInnings.firstOrNull { it.inningsNumber == 2 }

                Tab(
                    selected = state.selectedTabIndex == 0,
                    onClick = { viewModel.selectInningsTab(0) },
                    text = { Text("1st Inn: ${inn1?.battingTeam ?: "Team 1"}") }
                )
                Tab(
                    selected = state.selectedTabIndex == 1,
                    onClick = { viewModel.selectInningsTab(1) },
                    text = { Text("2nd Inn: ${inn2?.battingTeam ?: "Team 2"}") }
                )
            }
        } else {
            Surface(color = MaterialTheme.colorScheme.tertiaryContainer, modifier = Modifier.fillMaxWidth()) {
                Text(
                    "⚡ Super Over — ${innings.battingTeam} batting",
                    modifier = Modifier.padding(12.dp),
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onTertiaryContainer
                )
            }
        }

        // ---- Sub Tab Bar: Live Score | Scorecard | Overs ----
        TabRow(selectedTabIndex = state.selectedSubTab) {
            Tab(
                selected = state.selectedSubTab == 0,
                onClick = { viewModel.selectSubTab(0) },
                text = { Text("Live Score") }
            )
            Tab(
                selected = state.selectedSubTab == 1,
                onClick = { viewModel.selectSubTab(1) },
                text = { Text("Scorecard") }
            )
            Tab(
                selected = state.selectedSubTab == 2,
                onClick = { viewModel.selectSubTab(2) },
                text = { Text("Overs") }
            )
        }

        // ---- Main Tab Content ----
        // Swipe left / right between the three tabs; pull down to refresh.
        SwipeTabs(selected = state.selectedSubTab, count = 3, onSelect = { viewModel.selectSubTab(it) }) { tab ->
            RefreshBox(refreshing = state.refreshing, onRefresh = { viewModel.refresh() }) {
                when (tab) {
                    0 -> LiveScoreTabContent(
                        viewModel = viewModel,
                        state = state,
                        onEditBatsmen = { if (state.canEditScore) showEditBatsmenDialog = true },
                        onEditBowler = {
                            if (state.canEditScore) {
                                isBowlerChangeMandatory = false
                                showEditBowlerDialog = true
                            }
                        },
                        onWicketClick = { if (state.canEditScore) showWicketDialog = true },
                        onExtraClick = { if (state.canEditScore) showExtraDialogFor = it },
                        onPenaltyClick = { if (state.canEditScore) showPenaltyDialog = true },
                        onOverthrowClick = { if (state.canEditScore) showOverthrowDialog = true },
                        onCompleteInningsClick = { if (state.canEditScore) showCompleteInningsDialog = true },
                        onSetTargetClick = { if (state.canEditScore) showSetTargetDialog = true },
                        onStartSuperOverClick = { showSuperOverTeamDialog = true },
                        onTakeOverClick = { showTakeoverDialog = true }
                    )
                    1 -> ScorecardTabContent(state = state)
                    2 -> OversTabContent(state = state)
                }
            }
        }
    }

    // ---- Dialogs ----
    if (showShareQrDialog) {
        state.match?.shareCode?.let { code ->
            ShareMatchQrDialog(code = code, onDismiss = { showShareQrDialog = false })
        }
    }

    // req: "an Exit button to exit from the room" — reachable right from the Scoring screen
    // for the "had to leave the ground" case.
    if (showExitRoomDialog) {
        AlertDialog(
            onDismissRequest = { showExitRoomDialog = false },
            title = { Text("Exit shared match?") },
            text = {
                Text(
                    "You'll stop scoring this shared match on this phone. The other device can " +
                        "stay in it, and a different phone can take your place.",
                    style = MaterialTheme.typography.bodySmall
                )
            },
            confirmButton = {
                Button(onClick = {
                    viewModel.exitRoom()
                    showExitRoomDialog = false
                    onNavigateBack()
                }) {
                    Text("Exit")
                }
            },
            dismissButton = {
                TextButton(onClick = { showExitRoomDialog = false }) { Text("Cancel") }
            }
        )
    }

    if (showTakeoverDialog) {
        TakeoverDialog(
            onDismiss = { showTakeoverDialog = false },
            onConfirm = {
                showTakeoverDialog = false
                viewModel.takeOverScoring()
            }
        )
    }

    showExtraDialogFor?.let { extraType ->
        ExtraRunsDialog(
            extraType = extraType,
            onDismiss = { showExtraDialogFor = null },
            onConfirm = { runs ->
                viewModel.recordExtra(extraType, runs)
                showExtraDialogFor = null
            }
        )
    }

    if (showOverthrowDialog) {
        OverthrowDialog(
            onDismiss = { showOverthrowDialog = false },
            onConfirm = { runs ->
                viewModel.recordOverthrow(runs)
                showOverthrowDialog = false
            }
        )
    }

    if (showPenaltyDialog) {
        PenaltyRunsDialog(
            onDismiss = { showPenaltyDialog = false },
            onConfirm = { penaltyRuns ->
                viewModel.recordPenalty(penaltyRuns)
                showPenaltyDialog = false
            }
        )
    }

    if (showEditBatsmenDialog) {
        EditBatsmenDialog(
            currentStriker = innings.strikerName,
            currentNonStriker = innings.nonStrikerName,
            availablePlayers = state.availableIncomingBatsmen,
            onDismiss = { showEditBatsmenDialog = false },
            onConfirm = { sName, nsName ->
                viewModel.updateBatsmanNames(sName, nsName)
                showEditBatsmenDialog = false
            }
        )
    }

    if (showEditBowlerDialog) {
        EditBowlerDialog(
            existingBowlers = state.existingBowlers,
            mandatory = isBowlerChangeMandatory,
            onDismiss = { showEditBowlerDialog = false },
            onConfirm = { bName ->
                viewModel.updateBowlerName(bName)
                showEditBowlerDialog = false
            }
        )
    }

    if (showWicketDialog) {
        WicketDialog(
            strikerName = innings.strikerName,
            nonStrikerName = innings.nonStrikerName,
            bowlerName = innings.currentBowlerName,
            fielderNames = state.fielderNames,
            isLastBallOfOver = innings.ballsThisOver == 5,
            availableIncomingBatsmen = state.availableIncomingBatsmen,
            onDismiss = { showWicketDialog = false },
            onConfirm = { wicketType, runsCompleted, newBatsmanName, dismissedEnd, incomingAtStrikerEnd, fielder, fielder2 ->
                viewModel.recordWicket(
                    wicketType, runsCompleted, newBatsmanName, dismissedEnd, incomingAtStrikerEnd, fielder, fielder2
                )
                showWicketDialog = false
            }
        )
    }

    // req #2: when the 2nd innings starts, prompt once for its opening batsmen + bowler
    // instead of leaving the "Batsman 1 / Batsman 2 / Bowler 1" placeholders in place.
    // req #2: reactive — shows for whichever device can actually act on it, the moment the
    // live innings still has its untouched placeholder names, regardless of which device
    // created that innings row (see ScoringUiState.showOpeningPlayersPrompt).
    if (state.showOpeningPlayersPrompt && playersAsked && !showPlayersDialog) {
        SelectOpeningPlayersDialog(
            battingTeam = innings.battingTeam,
            bowlingTeam = innings.bowlingTeam,
            availableBatsmen = state.battingSquadPlayerNames,
            availableBowlers = state.bowlingSquadPlayerNames,
            onConfirm = { strikerName, nonStrikerName, bowlerName ->
                viewModel.confirmOpeningPlayers(strikerName, nonStrikerName, bowlerName)
            }
        )
    }

    if (showSuperOverTeamDialog) {
        SelectSuperOverBattingTeamDialog(
            teamAName = state.match?.teamAName ?: "",
            teamBName = state.match?.teamBName ?: "",
            onDismiss = { showSuperOverTeamDialog = false },
            onConfirm = { battingTeamFirst ->
                viewModel.startSuperOver(battingTeamFirst)
                showSuperOverTeamDialog = false
            }
        )
    }

    if (showCompleteInningsDialog) {
        CompleteInningsDialog(
            currentRuns = innings.totalRuns,
            currentWickets = innings.wickets,
            maxWickets = if (innings.isSuperOver) 2 else (state.match?.playersPerTeam ?: 11) - 1,
            onDismiss = { showCompleteInningsDialog = false },
            onConfirm = { runs, wickets ->
                viewModel.completeInningsManually(runs, wickets)
                showCompleteInningsDialog = false
            }
        )
    }

    if (showSetTargetDialog) {
        SetTargetDialog(
            currentTarget = innings.target,
            onDismiss = { showSetTargetDialog = false },
            onConfirm = { newTarget ->
                viewModel.setManualTarget(newTarget)
                showSetTargetDialog = false
            }
        )
    }
}

@Composable
private fun LiveScoreTabContent(
    viewModel: ScoringViewModel,
    state: com.example.cricketscorer.viewmodel.ScoringUiState,
    onEditBatsmen: () -> Unit,
    onEditBowler: () -> Unit,
    onWicketClick: () -> Unit,
    onExtraClick: (ExtraType) -> Unit,
    onPenaltyClick: () -> Unit,
    onOverthrowClick: () -> Unit,
    onCompleteInningsClick: () -> Unit,
    onSetTargetClick: () -> Unit,
    onStartSuperOverClick: () -> Unit,
    onTakeOverClick: () -> Unit
) {
    val match = state.match!!
    val innings = state.currentInnings!!

    // Two-pane layout: fixed score header always visible at top, scrollable controls below.
    // This prevents the score from disappearing behind the keyboard or when scrolling to buttons.
    Column(modifier = Modifier.fillMaxSize()) {

        // ── Fixed top panel: score + batsmen + bowler + this-over chips ──────────
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            // Score row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    "${innings.totalRuns}/${innings.wickets}",
                    style = MaterialTheme.typography.displaySmall,
                    fontWeight = FontWeight.Bold
                )
                Column(horizontalAlignment = Alignment.End) {
                    // req #3: a Super Over is always exactly 1 over, regardless of the match's
                    // normal overs — showing "/${match.totalOvers}" here would be misleading.
                    val oversLimitDisplay = if (innings.isSuperOver) 1 else match.totalOvers
                    Text("Ovs: ${state.oversDisplay}/$oversLimitDisplay", style = MaterialTheme.typography.bodyMedium)
                    Text("RR: %.2f".format(state.runRate), style = MaterialTheme.typography.bodySmall)
                    state.target?.let {
                        Text(
                            "Need ${state.runsNeeded} off ${state.ballsRemaining}b",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    // req: lets the chasing team's target be entered/corrected by hand
                    // when the 1st innings' score wasn't tracked ball-by-ball in the app.
                    if (innings.inningsNumber == 2 && state.isCurrentInningsLive) {
                        TextButton(onClick = onSetTargetClick, contentPadding = PaddingValues(0.dp)) {
                            Text("Set Target Manually", fontSize = 11.sp)
                        }
                    }
                }
            }

            // Batsmen + bowler row.
            // req #5: "along side the Batsman name we need to show the score and ball faced
            // as well and also make the text a bit larger" — batsmanStats already computes
            // runs/balls faced per name from the ball-by-ball log; look each one up by name
            // instead of adding new state, and bump the font sizes up from the old
            // 13sp/12sp so the whole row reads more like a real scoreboard.
            val strikerStat = state.batsmanStats.firstOrNull { it.name == innings.strikerName }
            val nonStrikerStat = state.batsmanStats.firstOrNull { it.name == innings.nonStrikerName }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        "⚔ ${innings.strikerName}* ${strikerStat?.runs ?: 0}(${strikerStat?.ballsFaced ?: 0})",
                        fontWeight = FontWeight.Bold,
                        fontSize = 16.sp
                    )
                    Text(
                        "  ${innings.nonStrikerName} ${nonStrikerStat?.runs ?: 0}(${nonStrikerStat?.ballsFaced ?: 0})",
                        fontSize = 14.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text("🏏 ${innings.currentBowlerName}", fontSize = 15.sp, fontWeight = FontWeight.Medium)
                }
            }

            // This over chips in a single scrollable row
            if (state.currentOverBalls.isNotEmpty()) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Over:", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        items(state.currentOverBalls) { ball -> BallChip(ball) }
                    }
                }
            }

            // Extras compact
            Text(
                "Extras  W:${innings.wideRuns} NB:${innings.noBallRuns} B:${innings.byeRuns} LB:${innings.legByeRuns} P:${innings.penaltyRuns}",
                fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        Divider()

        // ── Scrollable controls panel ─────────────────────────────────────────
        val resultMessage = state.matchCompleteMessage
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .imePadding()          // req #3: keep controls clear of the keyboard
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            if (resultMessage != null) {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("🎉 Match Complete", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        Text(resultMessage, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                        if (state.canEditScore) {
                            OutlinedButton(onClick = { viewModel.undoLastBall() }) { Text("Undo Last Ball") }
                        }
                        // req #3: "an option to start a super over inside the same match" —
                        // offered right here the moment the match ends tied, and reappears the
                        // same way if the Super Over itself ties too (see
                        // ScoringUiState.canStartSuperOver, which just compares the two
                        // innings that most recently decided things, whichever pair they are).
                        if (state.canStartSuperOver && state.canEditScore) {
                            Button(
                                onClick = onStartSuperOverClick,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text("Start Super Over")
                            }
                        }
                    }
                }
            } else if (!state.isCurrentInningsLive) {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Box(modifier = Modifier.padding(16.dp), contentAlignment = Alignment.Center) {
                        Text("Viewing completed innings — switch tab to score the live innings.")
                    }
                }
            } else if (!state.canEditScore) {
                // req #3/#4: this device isn't the one scoring the current innings — show
                // the live numbers (already up top) but no editable controls at all, so
                // there's nothing to tap that would fight with the other phone.
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            "View only",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            if (match.shareCode != null && state.takeoverDeviceId == null) {
                                "${innings.battingTeam} is scoring this innings from their phone. " +
                                    "You'll be able to update the score once ${innings.bowlingTeam} " +
                                    "bats."
                            } else {
                                "${state.otherScorerName} is scoring this match on another phone. " +
                                    "The score updates here by itself."
                            },
                            style = MaterialTheme.typography.bodySmall
                        )
                        Text(
                            "Is that phone dead or can't continue?",
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.SemiBold
                        )
                        Button(
                            onClick = onTakeOverClick,
                            enabled = !state.takeoverInProgress,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(if (state.takeoverInProgress) "Getting the latest score…" else "Score from this phone")
                        }
                        state.takeoverError?.let {
                            Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            } else {
                // Edit names row
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedButton(onClick = onEditBatsmen, modifier = Modifier.weight(1f),
                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp)) {
                        Text("Edit Batsmen", fontSize = 12.sp)
                    }
                    OutlinedButton(onClick = onEditBowler, modifier = Modifier.weight(1f),
                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp)) {
                        Text("Change Bowler", fontSize = 12.sp)
                    }
                }

                // Run buttons
                Text("Runs", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                    listOf(0, 1, 2, 3, 4, 6).forEach { run ->
                        Button(onClick = { viewModel.recordRuns(run) }, modifier = Modifier.weight(1f),
                            contentPadding = PaddingValues(0.dp)) {
                            Text(run.toString())
                        }
                    }
                }

                // Extras
                Text("Extras", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.fillMaxWidth()) {
                    listOf("WD" to ExtraType.WIDE, "NB" to ExtraType.NO_BALL,
                           "BYE" to ExtraType.BYE).forEach { (label, type) ->
                        OutlinedButton(onClick = { onExtraClick(type) }, modifier = Modifier.weight(1f),
                            contentPadding = PaddingValues(horizontal = 2.dp, vertical = 6.dp)) {
                            Text(label, fontSize = 11.sp, maxLines = 1)
                        }
                    }
                    // Overthrow (replaces LB): runs go to the batter, not extras.
                    OutlinedButton(onClick = onOverthrowClick, modifier = Modifier.weight(1f),
                        contentPadding = PaddingValues(horizontal = 2.dp, vertical = 6.dp)) {
                        Text("OT", fontSize = 11.sp, maxLines = 1)
                    }
                    OutlinedButton(onClick = onPenaltyClick, modifier = Modifier.weight(1f),
                        contentPadding = PaddingValues(horizontal = 2.dp, vertical = 6.dp)) {
                        Text("PEN", fontSize = 11.sp, maxLines = 1)
                    }
                }

                // Wicket + Undo
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    Button(onClick = onWicketClick,
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                        modifier = Modifier.weight(1f)) {
                        Text("Wicket")
                    }
                    OutlinedButton(onClick = { viewModel.undoLastBall() }, modifier = Modifier.weight(1f)) {
                        Text("Undo")
                    }
                }

                OutlinedButton(onClick = onCompleteInningsClick, modifier = Modifier.fillMaxWidth()) {
                    Text("Complete Innings")
                }

                Text(
                    if (innings.isSuperOver) {
                        "Super Over: 1 over  •  Ends at 2 wickets"
                    } else {
                        "Players: ${match.playersPerTeam} per side  •  All out at ${match.playersPerTeam - 1} wickets"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(16.dp)) // breathing room above system nav bar
            }
        }
    }
}

@Composable
private fun ScorecardTabContent(state: com.example.cricketscorer.viewmodel.ScoringUiState) {
    val innings = state.currentInnings ?: return
    val batsmanStats = state.batsmanStats
    val bowlerStats = state.bowlerStats

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Text("Batting — ${innings.battingTeam}", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Batsman", fontWeight = FontWeight.Bold, modifier = Modifier.weight(2f))
                    Text("R", fontWeight = FontWeight.Bold, modifier = Modifier.weight(0.7f))
                    Text("B", fontWeight = FontWeight.Bold, modifier = Modifier.weight(0.7f))
                    Text("4s", fontWeight = FontWeight.Bold, modifier = Modifier.weight(0.7f))
                    Text("6s", fontWeight = FontWeight.Bold, modifier = Modifier.weight(0.7f))
                    Text("SR", fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                }
                Divider()
                batsmanStats.forEach { b ->
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Column(modifier = Modifier.weight(2f)) {
                            Text(b.name, fontWeight = FontWeight.SemiBold)
                            Text(b.dismissalInfo, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Text("${b.runs}", modifier = Modifier.weight(0.7f))
                        Text("${b.ballsFaced}", modifier = Modifier.weight(0.7f))
                        Text("${b.fours}", modifier = Modifier.weight(0.7f))
                        Text("${b.sixes}", modifier = Modifier.weight(0.7f))
                        Text("%.1f".format(b.strikeRate), modifier = Modifier.weight(1f))
                    }
                }
            }
        }

        Spacer(Modifier.height(8.dp))

        Text("Bowling — ${innings.bowlingTeam}", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Bowler", fontWeight = FontWeight.Bold, modifier = Modifier.weight(2f))
                    Text("O", fontWeight = FontWeight.Bold, modifier = Modifier.weight(0.7f))
                    Text("M", fontWeight = FontWeight.Bold, modifier = Modifier.weight(0.7f))
                    Text("R", fontWeight = FontWeight.Bold, modifier = Modifier.weight(0.7f))
                    Text("W", fontWeight = FontWeight.Bold, modifier = Modifier.weight(0.7f))
                    Text("Econ", fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                }
                Divider()
                bowlerStats.forEach { bw ->
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(bw.name, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(2f))
                        Text(bw.oversBowled, modifier = Modifier.weight(0.7f))
                        Text("${bw.maidens}", modifier = Modifier.weight(0.7f))
                        Text("${bw.runsConceded}", modifier = Modifier.weight(0.7f))
                        Text("${bw.wickets}", modifier = Modifier.weight(0.7f))
                        Text("%.1f".format(bw.economy), modifier = Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

@Composable
private fun OversTabContent(state: com.example.cricketscorer.viewmodel.ScoringUiState) {
    // Newest over on top, like the live match view.
    val overSummaries = state.overSummaries.asReversed()

    if (overSummaries.isEmpty()) {
        Box(
            modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
            contentAlignment = Alignment.Center
        ) {
            Text("No overs completed yet in this innings.")
        }
        return
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        items(overSummaries) { summary ->
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Over ${summary.overNumber}", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
                        Text("Total: ${summary.cumulativeRuns}/${summary.cumulativeWickets}", fontWeight = FontWeight.Bold)
                    }
                    Text("Bowler: ${summary.bowlerName}  •  ${summary.runsInOver} runs, ${summary.wicketsInOver} wkts", color = MaterialTheme.colorScheme.secondary)
                    Divider()
                    summary.balls.forEach { ball ->
                        val outcomeLabel = when {
                            ball.isWicket -> ScorecardCalculator.wicketLabel(ball)
                            ball.extraType == ExtraType.WIDE -> "Wide (+${ball.runsScored + ball.extraRuns} runs)"
                            ball.extraType == ExtraType.NO_BALL -> "No Ball (+${ball.runsScored + ball.extraRuns} runs)"
                            ball.extraType == ExtraType.BYE -> "Bye (${ball.runsScored} runs)"
                            ball.extraType == ExtraType.LEG_BYE -> "Leg Bye (${ball.runsScored} runs)"
                            ball.extraType == ExtraType.PENALTY -> "Penalty (+${ball.extraRuns} runs)"
                            ball.isOverthrow -> "${ball.runsScored} run(s) incl. overthrow"
                            else -> "${ball.runsScored} run(s)"
                        }
                        val batsman = ball.strikerName.ifBlank { "Batsman ${ball.strikerBatsmanNumber}" }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                "Ball ${summary.overNumber - 1}.${ball.ballNumberInOver}: $batsman",
                                fontSize = 13.sp,
                                modifier = Modifier.weight(1f)
                            )
                            // Wickets name the fielder and bowler, so they may need two lines.
                            Text(
                                outcomeLabel,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 13.sp,
                                textAlign = androidx.compose.ui.text.style.TextAlign.End,
                                modifier = Modifier.weight(1.2f)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun BallChip(ball: BallEventEntity) {
    val label = when {
        ball.isWicket -> "W"
        ball.extraType == ExtraType.WIDE -> "Wd" + (if (ball.runsScored > 0) "+${ball.runsScored}" else "")
        ball.extraType == ExtraType.NO_BALL -> "NB" + (if (ball.runsScored > 0) "+${ball.runsScored}" else "")
        ball.extraType == ExtraType.BYE -> "B${ball.runsScored}"
        ball.extraType == ExtraType.LEG_BYE -> "LB${ball.runsScored}"
        ball.extraType == ExtraType.PENALTY -> "PEN+${ball.extraRuns}"
        ball.isOverthrow -> "${ball.runsScored}OT"
        else -> ball.runsScored.toString()
    }
    Surface(
        shape = MaterialTheme.shapes.small,
        color = MaterialTheme.colorScheme.secondaryContainer,
        modifier = Modifier.padding(2.dp)
    ) {
        Text(label, modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp))
    }
}

@Composable
private fun ExtraRunsDialog(
    extraType: ExtraType,
    onDismiss: () -> Unit,
    onConfirm: (Int) -> Unit
) {
    val title = when (extraType) {
        ExtraType.WIDE -> "Wide — additional runs run?"
        ExtraType.NO_BALL -> "NB (No Ball) — runs off the bat?"
        ExtraType.BYE -> "Bye — how many runs?"
        ExtraType.LEG_BYE -> "LB (Leg Bye) — how many runs?"
        else -> "Extra Runs"
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                // Byes / leg-byes have no automatic extra run, so "0 byes" isn't a thing —
                // start those at 1 (4 = the ball ran away to the boundary).
                val choices = if (extraType == ExtraType.BYE || extraType == ExtraType.LEG_BYE) {
                    listOf(1, 2, 3, 4, 5, 6, 7)
                } else {
                    listOf(0, 1, 2, 3, 4, 5, 6, 7)
                }
                items(choices) { r ->
                    OutlinedButton(onClick = { onConfirm(r) }) { Text(r.toString()) }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

/** "OT": total runs on the ball including overthrows (1..10), all credited to the batter. */
@Composable
private fun OverthrowDialog(
    onDismiss: () -> Unit,
    onConfirm: (Int) -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("OT (Overthrow) — total runs?") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "Runs run + overthrow runs. All go to the batter (not extras); it isn't counted as a 4 or 6.",
                    style = MaterialTheme.typography.bodySmall
                )
                listOf(1..5, 6..10).forEach { range ->
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                        range.forEach { r ->
                            OutlinedButton(
                                onClick = { onConfirm(r) },
                                modifier = Modifier.weight(1f),
                                contentPadding = PaddingValues(0.dp)
                            ) { Text(r.toString()) }
                        }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@Composable
private fun PenaltyRunsDialog(
    onDismiss: () -> Unit,
    onConfirm: (Int) -> Unit
) {
    var customRuns by remember { mutableStateOf("5") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add Penalty Runs") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Enter penalty runs to add to team score:")
                OutlinedTextField(
                    value = customRuns,
                    onValueChange = { if (it.all { c -> c.isDigit() }) customRuns = it },
                    label = { Text("Penalty Runs") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val runs = customRuns.toIntOrNull() ?: 5
                onConfirm(runs)
            }) { Text("Confirm") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

/**
 * req: lets the user end an innings with a final score they type in by hand, for games
 * where every ball wasn't entered live in the app. Pre-fills whatever the app tracked so
 * far, but both fields are freely editable — whatever is saved here is what the match
 * result (and, for the 1st innings, the 2nd innings' target) is based on.
 */
@Composable
private fun CompleteInningsDialog(
    currentRuns: Int,
    currentWickets: Int,
    maxWickets: Int,
    onDismiss: () -> Unit,
    onConfirm: (runs: Int, wickets: Int) -> Unit
) {
    var runsText by remember { mutableStateOf(currentRuns.toString()) }
    var wicketsText by remember { mutableStateOf(currentWickets.toString()) }

    val runs = runsText.toIntOrNull()
    val wickets = wicketsText.toIntOrNull()
    val isValid = runs != null && runs >= 0 && wickets != null && wickets in 0..maxWickets

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Complete Innings") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    "Confirm the final score for this innings. If the other team's score " +
                        "wasn't entered ball-by-ball in the app, update the runs/wickets below " +
                        "to the actual final score — this is what decides the match result.",
                    style = MaterialTheme.typography.bodySmall
                )
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedTextField(
                        value = runsText,
                        onValueChange = { if (it.all { c -> c.isDigit() }) runsText = it },
                        label = { Text("Total Runs") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = wicketsText,
                        onValueChange = { if (it.all { c -> c.isDigit() }) wicketsText = it },
                        label = { Text("Wickets") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f)
                    )
                }
                if (!isValid) {
                    Text(
                        "Enter a valid score (0-$maxWickets wickets).",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { if (isValid) onConfirm(runs!!, wickets!!) },
                enabled = isValid
            ) { Text("Complete Innings") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

/**
 * req: lets the chasing team's target be set directly by hand — for when the 1st
 * innings' score wasn't entered ball-by-ball in the app, so the "1st innings total + 1"
 * that would normally be computed automatically was never right in the first place.
 */
@Composable
private fun SetTargetDialog(
    currentTarget: Int?,
    onDismiss: () -> Unit,
    onConfirm: (target: Int) -> Unit
) {
    var targetText by remember { mutableStateOf(currentTarget?.toString() ?: "") }
    val target = targetText.toIntOrNull()
    val isValid = target != null && target > 0

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Set Target Manually") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    "Use this if the first innings' score wasn't entered ball-by-ball in the " +
                        "app and you already know the target this team needs to chase.",
                    style = MaterialTheme.typography.bodySmall
                )
                OutlinedTextField(
                    value = targetText,
                    onValueChange = { if (it.all { c -> c.isDigit() }) targetText = it },
                    label = { Text("Target (runs to win)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth()
                )
                if (!isValid) {
                    Text(
                        "Enter a target greater than 0.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { if (isValid) onConfirm(target!!) },
                enabled = isValid
            ) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@Composable
private fun EditBatsmenDialog(
    currentStriker: String,
    currentNonStriker: String,
    availablePlayers: List<String>,
    onDismiss: () -> Unit,
    onConfirm: (String, String) -> Unit
) {
    var strikerName by remember { mutableStateOf(currentStriker) }
    var nonStrikerName by remember { mutableStateOf(currentNonStriker) }
    // req #4: Striker -> Non-Striker -> highlight Save button, keyboard closes
    val strikerFocusRequester = remember { FocusRequester() }
    val nonStrikerFocusRequester = remember { FocusRequester() }
    val saveButtonFocusRequester = remember { FocusRequester() }

    val canSave = strikerName.isNotBlank() && nonStrikerName.isNotBlank() &&
        !strikerName.trim().equals(nonStrikerName.trim(), ignoreCase = true)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Edit Batsmen Names") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                PlayerPickerField(
                    label = "Striker",
                    value = strikerName,
                    onValueChange = { strikerName = it },
                    availablePlayerNames = availablePlayers.filter { it != nonStrikerName },
                    focusRequester = strikerFocusRequester,
                    nextFocusRequester = nonStrikerFocusRequester
                )
                PlayerPickerField(
                    label = "Non-Striker",
                    value = nonStrikerName,
                    onValueChange = { nonStrikerName = it },
                    availablePlayerNames = availablePlayers.filter { it != strikerName },
                    focusRequester = nonStrikerFocusRequester,
                    nextFocusRequester = saveButtonFocusRequester
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(strikerName, nonStrikerName) },
                enabled = canSave,
                modifier = Modifier.focusRequester(saveButtonFocusRequester)
            ) {
                Text("Save")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

/**
 * req: no default bowler name is ever pre-filled — every over (and every manual bowler
 * change) requires an explicit selection from the dropdown or a typed name. When
 * [mandatory] is true (the automatic prompt shown after each over completes), the dialog
 * cannot be dismissed without picking a bowler — there is no Cancel and tapping outside
 * does nothing, since leaving the field blank isn't allowed for a live over.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun EditBowlerDialog(
    existingBowlers: List<String>,
    mandatory: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    var bowlerName by remember { mutableStateOf("") }
    // req #4: selecting a bowler highlights Save and closes the keyboard
    val bowlerFocusRequester = remember { FocusRequester() }
    val saveButtonFocusRequester = remember { FocusRequester() }
    val cancelButton: (@Composable () -> Unit)? = if (mandatory) null else {
        { TextButton(onClick = onDismiss) { Text("Cancel") } }
    }

    AlertDialog(
        onDismissRequest = { if (!mandatory) onDismiss() },
        title = { Text(if (mandatory) "Select Bowler for Next Over" else "Select or Enter Bowler") },
        text = {
            // Single dropdown picker — shows the full bowlers list with scroll,
            // plus allows free-text for a new name not in the list.
            PlayerPickerField(
                label = "Bowler",
                value = bowlerName,
                onValueChange = { bowlerName = it },
                availablePlayerNames = existingBowlers,
                focusRequester = bowlerFocusRequester,
                nextFocusRequester = saveButtonFocusRequester
            )
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(bowlerName) },
                enabled = bowlerName.isNotBlank(),
                modifier = Modifier.focusRequester(saveButtonFocusRequester)
            ) { Text("Save") }
        },
        dismissButton = cancelButton
    )
}

/**
 * req #2 / mandatory-fields req: shown automatically when a new innings starts — requires
 * the user to pick the opening striker, non-striker, and bowler for that innings before
 * scoring can begin. There is no "Skip" and no default placeholder names — every field
 * must be either chosen from the dropdown or typed in, and Start Innings stays disabled
 * until all three are filled with three distinct player names.
 */
@Composable
private fun SelectOpeningPlayersDialog(
    battingTeam: String,
    bowlingTeam: String,
    availableBatsmen: List<String>,
    availableBowlers: List<String>,
    onConfirm: (strikerName: String, nonStrikerName: String, bowlerName: String) -> Unit
) {
    var strikerName by remember { mutableStateOf("") }
    var nonStrikerName by remember { mutableStateOf("") }
    var bowlerName by remember { mutableStateOf("") }
    val strikerFocusRequester = remember { FocusRequester() }
    val nonStrikerFocusRequester = remember { FocusRequester() }
    val bowlerFocusRequester = remember { FocusRequester() }
    val startButtonFocusRequester = remember { FocusRequester() }

    val canStart = strikerName.isNotBlank() && nonStrikerName.isNotBlank() &&
        !strikerName.trim().equals(nonStrikerName.trim(), ignoreCase = true) &&
        bowlerName.isNotBlank()

    AlertDialog(
        // Mandatory: tapping outside (or the back button) must not skip past this.
        onDismissRequest = {},
        title = { Text("New Innings: $battingTeam batting") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "Select or enter the opening batsmen and the first bowler ($bowlingTeam) " +
                        "for this innings. All three are required to start scoring.",
                    style = MaterialTheme.typography.bodySmall
                )
                PlayerPickerField(
                    label = "Striker",
                    value = strikerName,
                    onValueChange = { strikerName = it },
                    availablePlayerNames = availableBatsmen.filter { it != nonStrikerName },
                    focusRequester = strikerFocusRequester,
                    nextFocusRequester = nonStrikerFocusRequester
                )
                PlayerPickerField(
                    label = "Non-Striker",
                    value = nonStrikerName,
                    onValueChange = { nonStrikerName = it },
                    availablePlayerNames = availableBatsmen.filter { it != strikerName },
                    focusRequester = nonStrikerFocusRequester,
                    nextFocusRequester = bowlerFocusRequester
                )
                PlayerPickerField(
                    label = "Bowler",
                    value = bowlerName,
                    onValueChange = { bowlerName = it },
                    availablePlayerNames = availableBowlers,
                    focusRequester = bowlerFocusRequester,
                    nextFocusRequester = startButtonFocusRequester
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(strikerName, nonStrikerName, bowlerName) },
                enabled = canStart,
                modifier = Modifier.focusRequester(startButtonFocusRequester)
            ) { Text("Start Innings") }
        }
    )
}

/**
 * Run-out fix: for a run-out the scorer now explicitly taps WHICH batsman is out (both names
 * are shown — nothing is pre-selected, so it can't silently default to the striker), how many
 * runs were completed, and which end the new batsman comes in at. A live "Next ball: X on
 * strike" line shows the result before confirming.
 */
@Composable
private fun WicketDialog(
    strikerName: String,
    nonStrikerName: String,
    bowlerName: String,
    fielderNames: List<String>,
    isLastBallOfOver: Boolean,
    availableIncomingBatsmen: List<String>,
    onDismiss: () -> Unit,
    onConfirm: (WicketType, Int, String, DismissedEnd, Boolean, String, String) -> Unit
) {
    var selectedType by remember { mutableStateOf<WicketType?>(null) }
    var runsCompleted by remember { mutableStateOf(0) }
    // req: no default "Batsman N" placeholder — the incoming batsman must be picked
    // from the dropdown or typed in before the wicket can be confirmed.
    var newBatsmanName by remember { mutableStateOf("") }
    // Run-out only: null until the scorer taps a name.
    var runOutEnd by remember { mutableStateOf<DismissedEnd?>(null) }
    // Run-out only: null = use the default for the chosen batsman/runs.
    var incomingAtStrikerEndOverride by remember { mutableStateOf<Boolean?>(null) }
    // req #4: selecting the incoming batsman highlights Confirm and closes the keyboard
    val incomingBatsmanFocusRequester = remember { FocusRequester() }
    // Who took the wicket: catcher / wicketkeeper / run-out fielder(s). The bowler is the one
    // bowling this over. Starts empty again when another kind of wicket is picked.
    var fielderName by remember(selectedType) { mutableStateOf("") }
    var fielder2Name by remember(selectedType) { mutableStateOf("") }
    val fielderFocusRequester = remember { FocusRequester() }
    val fielderMissing = selectedType?.needsFielder == true && fielderName.isBlank()
    val confirmButtonFocusRequester = remember { FocusRequester() }

    val isRunOut = selectedType == WicketType.RUN_OUT
    val dismissedEnd = if (isRunOut) runOutEnd else DismissedEnd.STRIKER
    val incomingAtStrikerEnd = incomingAtStrikerEndOverride
        ?: CreasePositions.defaultIncomingAtStrikerEnd(isRunOut, dismissedEnd ?: DismissedEnd.STRIKER, runsCompleted)
    val incomingLabel = newBatsmanName.trim().ifBlank { "New batsman" }
    val survivorName = if (dismissedEnd == DismissedEnd.NON_STRIKER) strikerName else nonStrikerName

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("How was the batsman out?") },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.verticalScroll(rememberScrollState())
            ) {
                val types = listOf(
                    WicketType.BOWLED, WicketType.CAUGHT, WicketType.LBW,
                    WicketType.RUN_OUT, WicketType.STUMPED, WicketType.HIT_WICKET
                )
                types.forEach { type ->
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        RadioButton(selected = selectedType == type, onClick = {
                            selectedType = type
                            if (type != WicketType.RUN_OUT) {
                                runOutEnd = null
                                runsCompleted = 0
                                incomingAtStrikerEndOverride = null
                            }
                        })
                        Text(type.name.replace("_", " "))
                    }
                }
                if (isRunOut) {
                    Divider()
                    Text("Which batsman is run out?", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    listOf(
                        DismissedEnd.STRIKER to "$strikerName (striker)",
                        DismissedEnd.NON_STRIKER to "$nonStrikerName (non-striker)"
                    ).forEach { (end, label) ->
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                            RadioButton(selected = runOutEnd == end, onClick = {
                                runOutEnd = end
                                incomingAtStrikerEndOverride = null
                            })
                            Text(label, fontWeight = if (runOutEnd == end) FontWeight.SemiBold else FontWeight.Normal)
                        }
                    }

                    Text("Runs completed before the run-out:", fontSize = 13.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(0, 1, 2, 3).forEach { r ->
                            FilterChip(
                                selected = runsCompleted == r,
                                onClick = {
                                    runsCompleted = r
                                    incomingAtStrikerEndOverride = null
                                },
                                label = { Text(r.toString()) }
                            )
                        }
                    }
                    Text(
                        "e.g. they ran 3 and the non-striker was out going for the 3rd → pick the non-striker and 2 runs.",
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    if (runOutEnd != null) {
                        Text("New batsman comes in at:", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            FilterChip(
                                selected = incomingAtStrikerEnd,
                                onClick = { incomingAtStrikerEndOverride = true },
                                label = { Text("Striker's end") }
                            )
                            FilterChip(
                                selected = !incomingAtStrikerEnd,
                                onClick = { incomingAtStrikerEndOverride = false },
                                label = { Text("Non-striker's end") }
                            )
                        }
                    }
                }
                selectedType?.let { type ->
                    Divider()
                    if (type != WicketType.RUN_OUT) {
                        Text("Bowler: $bowlerName", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    }
                    if (type.needsFielder) {
                        Text(
                            when (type) {
                                WicketType.CAUGHT -> "Who took the catch?"
                                WicketType.STUMPED -> "Who did the stumping?"
                                else -> "Who ran the batsman out?"
                            },
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp
                        )
                        PlayerPickerField(
                            label = when (type) {
                                WicketType.CAUGHT -> "Caught by"
                                WicketType.STUMPED -> "Keeper"
                                else -> "Fielder"
                            },
                            value = fielderName,
                            onValueChange = { fielderName = it },
                            availablePlayerNames = fielderNames,
                            focusRequester = fielderFocusRequester,
                            nextFocusRequester = incomingBatsmanFocusRequester
                        )
                        if (type == WicketType.CAUGHT) {
                            TextButton(onClick = { fielderName = bowlerName }) {
                                Text("Caught & bowled by $bowlerName")
                            }
                        }
                        if (type == WicketType.RUN_OUT) {
                            PlayerPickerField(
                                label = "2nd fielder",
                                value = fielder2Name,
                                onValueChange = { fielder2Name = it },
                                availablePlayerNames = fielderNames.filter { it != fielderName },
                                nextFocusRequester = incomingBatsmanFocusRequester
                            )
                            Text(
                                "2nd fielder is optional — e.g. one throws, the other breaks the stumps.",
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
                Spacer(Modifier.height(4.dp))
                Text("Next batsman", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                PlayerPickerField(
                    label = "Batsman",
                    value = newBatsmanName,
                    onValueChange = { newBatsmanName = it },
                    availablePlayerNames = availableIncomingBatsmen,
                    focusRequester = incomingBatsmanFocusRequester,
                    nextFocusRequester = confirmButtonFocusRequester
                )
                if (selectedType != null && dismissedEnd != null) {
                    val outName = if (dismissedEnd == DismissedEnd.STRIKER) strikerName else nonStrikerName
                    // The over-end swap happens after the wicket, so the batsman at the
                    // non-striker's end faces the next ball when this was the 6th ball.
                    val atStrikerEnd = if (incomingAtStrikerEnd) incomingLabel else survivorName
                    val atOtherEnd = if (incomingAtStrikerEnd) survivorName else incomingLabel
                    val nextOnStrike = if (isLastBallOfOver) atOtherEnd else atStrikerEnd
                    Surface(
                        color = MaterialTheme.colorScheme.secondaryContainer,
                        shape = MaterialTheme.shapes.small,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(8.dp)) {
                            Text("Out: $outName", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                            Text(
                                "Next ball: $nextOnStrike on strike" + if (isLastBallOfOver) " (new over)" else "",
                                fontSize = 12.sp
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val type = selectedType ?: return@TextButton
                    val end = dismissedEnd ?: return@TextButton
                    onConfirm(type, runsCompleted, newBatsmanName, end, incomingAtStrikerEnd, fielderName, fielder2Name)
                },
                enabled = selectedType != null && dismissedEnd != null && newBatsmanName.isNotBlank() && !fielderMissing,
                modifier = Modifier.focusRequester(confirmButtonFocusRequester)
            ) { Text("Confirm") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

/**
 * req #3: "keep an option to select which team is going to bat first" for the Super Over —
 * shown when "Start Super Over" is tapped, before [ScoringViewModel.startSuperOver] actually
 * creates the new innings.
 */
@Composable
private fun SelectSuperOverBattingTeamDialog(
    teamAName: String,
    teamBName: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    var selectedTeam by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Super Over") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Which team bats first?")
                listOf(teamAName, teamBName).forEach { team ->
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        RadioButton(selected = selectedTeam == team, onClick = { selectedTeam = team })
                        Text(team)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { selectedTeam?.let(onConfirm) },
                enabled = selectedTeam != null
            ) { Text("Start Super Over") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

/**
 * req: "Keep a QR code and scan option as well to join the match along with manually
 * entering the code." — shown from the tappable QR icon next to "Match Code: XXXXXX" on the
 * scoring device, so the other phone can just point its camera at this instead of typing the
 * 6 characters in by hand (Home > Shared Match > Scan Code).
 */
@Composable
private fun ShareMatchQrDialog(code: String, onDismiss: () -> Unit) {
    val qrBitmap = remember(code) { generateQrCodeBitmap(code) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Scan to Join") },
        text = {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    "On the other phone: Home → Shared Match → + → Scan Code.",
                    style = MaterialTheme.typography.bodySmall,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    modifier = Modifier.fillMaxWidth()
                )
                if (qrBitmap != null) {
                    Image(
                        bitmap = qrBitmap,
                        contentDescription = "QR code for match code $code",
                        modifier = Modifier
                            .fillMaxWidth()
                            .aspectRatio(1f)
                    )
                } else {
                    Text(
                        "Couldn't generate a QR code — use the Match Code below instead.",
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall
                    )
                }
                Text(
                    code,
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold
                )
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Done") } }
    )
}
