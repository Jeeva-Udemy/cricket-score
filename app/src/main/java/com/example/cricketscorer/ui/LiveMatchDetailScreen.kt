package com.example.cricketscorer.ui

import com.example.cricketscorer.data.isTest
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.SportsCricket
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.cricketscorer.data.BackupSnapshot
import com.example.cricketscorer.data.MatchEntity
import com.example.cricketscorer.data.PlayerMergeEntity
import com.example.cricketscorer.stats.MatchPlayers
import com.example.cricketscorer.sync.CloudSync
import com.example.cricketscorer.sync.MatchArchive
import com.example.cricketscorer.ui.theme.cricket
import com.example.cricketscorer.viewmodel.describeCloudError
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Read-only view of a match from the Live Match tab: the same innings details (Scorecard and
 * Overs) as the scoring screen, but with no scoring controls at all. Updates in real time while
 * the match is being scored on another phone.
 */
@Composable
fun LiveMatchDetailScreen(
    code: String,
    onNavigateBack: () -> Unit,
    /** Makes this phone the scorer and returns the local match id — see ScoringTakeover. */
    onTakeOver: suspend (code: String) -> Long,
    onOpenScoring: (matchId: Long) -> Unit,
    /** Null = not an Admin. */
    onDelete: (suspend (MatchEntity) -> Unit)? = null
) {
    var askDelete by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    var refreshing by remember { mutableStateOf(false) }
    var askTakeover by remember { mutableStateOf(false) }
    var takingOver by remember { mutableStateOf(false) }
    var takeoverError by remember { mutableStateOf<String?>(null) }
    var snapshot by remember { mutableStateOf<BackupSnapshot?>(null) }
    var error by remember { mutableStateOf<String?>(null) }

    DisposableEffect(code) {
        val reg = runCatching {
            CloudSync.listenLiveSnapshot(
                code = code,
                onUpdate = { snapshot = it; error = null },
                onError = { error = it }
            )
        }.getOrNull()
        onDispose { reg?.remove() }
    }

    val match = snapshot?.matches?.firstOrNull()
    val celebration = rememberCelebration(match?.matchId ?: 0L, snapshot?.takeIf { match != null }?.ballEvents)

    Box(Modifier.fillMaxSize()) { Column(Modifier.fillMaxSize()) {
        ScreenBar(
            if (match != null) "${match.teamAName} vs ${match.teamBName}" else "Live match", onBack = onNavigateBack,
            subtitle = when {
                takingOver -> "Getting the latest score…"
                match != null && !match.isCompleted -> (if (match.isTest) "TEST MATCH  •  " else "") + "View only, updates by itself"
                else -> null
            },
            actions = {
                // For emergencies: the scoring phone's battery died mid-match.
                if (match != null && !takingOver) MoreMenu(buildList {
                    if (!match.isCompleted) add(MenuAction("Score from this phone") { askTakeover = true })
                    if (onDelete != null) add(MenuAction("Delete match", danger = true) { askDelete = true })
                })
            }
        )
        when {
            snapshot == null && error == null -> LoadingRows(count = 4, rowHeight = 130)
            snapshot == null -> EmptyState(Icons.Default.CloudOff, "Can't show this match", error.orEmpty())
            else -> {
                takeoverError?.let { ErrorText(it, Modifier.padding(horizontal = PagePadding, vertical = 4.dp)) }
                MatchSnapshotContent(snapshot!!, refreshing) {
                    refreshing = true
                    scope.launch {
                        withTimeoutOrNull(15_000L) {
                            runCatching { CloudSync.fetchSnapshot(code) }.getOrNull()?.let { snapshot = it }
                        }
                        refreshing = false
                    }
                }
            }
        }
    }
    CelebrationOverlay(celebration) }

    if (askDelete && match != null && onDelete != null) DeleteMatchDialog(match, onDelete, onDismiss = { askDelete = false }, onDeleted = onNavigateBack)
    if (askTakeover) {
        val inn = snapshot?.innings?.filter { it.matchId == match?.matchId }?.maxByOrNull { it.inningsNumber }
        TakeoverDialog(
            score = inn?.let { "${it.battingTeam} ${it.totalRuns}/${it.wickets} (${it.completedOvers}.${it.ballsThisOver})" },
            onDismiss = { askTakeover = false },
            onConfirm = {
                askTakeover = false
                takingOver = true
                takeoverError = null
                scope.launch {
                    runCatching { onTakeOver(code) }
                        .onSuccess(onOpenScoring)
                        .onFailure { takeoverError = it.message }
                    takingOver = false
                }
            }
        )
    }
}

/** Confirmation for "Score from this phone" — shared with the scoring screen. */
@Composable
internal fun TakeoverDialog(score: String? = null, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Score from this phone?") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Use this when the other phone is dead or can't go on. That phone becomes view only.")
                if (score != null) Text("Scoring goes on from:\n$score", fontWeight = FontWeight.Bold)
                QuietText("Check this score first. Balls the other phone scored without internet are missing.")
            }
        },
        confirmButton = { Button(onClick = onConfirm) { Text("Score here") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

/** "Delete match" of an Admin, on the read-only pages. */
@Composable
private fun DeleteMatchDialog(match: MatchEntity, onDelete: suspend (MatchEntity) -> Unit, onDismiss: () -> Unit, onDeleted: () -> Unit) {
    val scope = rememberCoroutineScope()
    var deleting by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    ConfirmDialog(
        if (deleting) "Deleting…" else "Delete match?",
        problem ?: ((if (match.isTest) DELETE_TEST_TEXT else DELETE_MATCH_TEXT) +
            if (match.isCompleted) "" else " If another phone is still scoring it, stop there first."),
        confirm = "Delete", danger = true, onDismiss = { if (!deleting) onDismiss() },
        onConfirm = {
            if (!deleting) {
                deleting = true
                scope.launch {
                    runCatching { onDelete(match) }.onSuccess { onDeleted() }.onFailure { problem = describeCloudError(it); deleting = false }
                }
            }
        }
    )
}

/** Admin: one match from the "All phones" history, opened read-only. */
@Composable
fun ArchivedMatchScreen(
    matchKey: String,
    playerMerges: suspend () -> List<PlayerMergeEntity>,
    suggestion: suspend (MatchEntity) -> MatchPlayers.Suggestion,
    /** The match as it is on this phone: shown at once, while the newest is fetched. */
    onPhone: suspend (key: String) -> BackupSnapshot?,
    onDelete: suspend (MatchEntity) -> Unit,
    onNavigateBack: () -> Unit
) {
    var askDelete by remember { mutableStateOf(false) }
    var showPlayers by remember { mutableStateOf(false) }
    var snapshot by remember { mutableStateOf<BackupSnapshot?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var loads by remember { mutableStateOf(1) } // +1 = load again
    var refreshing by remember { mutableStateOf(false) }
    LaunchedEffect(matchKey, loads) {
        if (snapshot == null) snapshot = runCatching { onPhone(matchKey) }.getOrNull()
        runCatching { MatchArchive.fetch(matchKey) }
            .onSuccess { if (it != null) snapshot = it else error = "This match is no longer available." }
            .onFailure { error = describeCloudError(it) }
        refreshing = false
    }
    val match = snapshot?.matches?.firstOrNull()
    Column(Modifier.fillMaxSize()) {
        ScreenBar(
            if (match != null) "${match.teamAName} vs ${match.teamBName}" else "Match", onBack = onNavigateBack,
            subtitle = match?.let { dateOf(it.createdAt) },
            actions = { if (match != null) MoreMenu(listOf(MenuAction("Who played") { showPlayers = true }, MenuAction("Delete match", danger = true) { askDelete = true })) }
        )
        if (askDelete && match != null) DeleteMatchDialog(match, onDelete, onDismiss = { askDelete = false }, onDeleted = onNavigateBack)
        val loaded = snapshot
        if (showPlayers && loaded != null) MatchPlayersDialog(
            load = { loaded.copy(playerMerges = playerMerges()) },
            suggestion = suggestion,
            onDismiss = { showPlayers = false }
        )
        when {
            loaded != null -> MatchSnapshotContent(loaded, refreshing) {
                refreshing = true
                loads++
            }
            error != null -> EmptyState(Icons.Default.CloudOff, "Can't show this match", error.orEmpty())
            else -> LoadingRows(count = 4, rowHeight = 130)
        }
    }
}

/** Score panel, innings to choose from, Scorecard and Overs of one match. */
@Composable
private fun MatchSnapshotContent(snap: BackupSnapshot, refreshing: Boolean, onRefresh: () -> Unit) {
    var chosen by rememberSaveable { mutableStateOf<Int?>(null) }
    var tab by rememberSaveable { mutableIntStateOf(0) }
    val match = snap.matches.firstOrNull()
    val innings = remember(snap) { snap.innings.filter { it.matchId == match?.matchId }.sortedBy { it.inningsNumber } }
    if (match == null || innings.isEmpty()) {
        EmptyState(Icons.Default.SportsCricket, "Not started yet", "The score shows here when the first innings starts.")
        return
    }
    val active = chosen?.takeIf { it in innings.indices } ?: innings.indexOfLast { !it.isCompleted }.takeIf { it >= 0 } ?: innings.lastIndex
    val inn = innings[active]
    val balls = remember(snap, inn.inningsId) { snap.ballEvents.filter { it.inningsId == inn.inningsId }.sortedBy { it.ballId } }

    ScoreBoard(Modifier.padding(horizontal = PagePadding, vertical = 4.dp)) {
        innings.takeLast(2).forEach { i ->
            val now = !match.isCompleted && !i.isCompleted
            val color = if (now || match.isCompleted) MaterialTheme.cricket.onBoard else MaterialTheme.cricket.onBoardQuiet
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    i.battingTeam + if (i.isSuperOver) " (Super Over)" else "", Modifier.weight(1f), color = color, maxLines = 1,
                    overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold
                )
                Text(
                    "${i.totalRuns}/${i.wickets} (${i.completedOvers}.${i.ballsThisOver})", color = color,
                    style = if (now) MaterialTheme.typography.displayMedium else MaterialTheme.typography.headlineMedium
                )
            }
        }
        val live = innings.last()
        val need = live.target?.minus(live.totalRuns) ?: 0
        val left = (if (live.isSuperOver) 6 else match.totalOvers * 6) - live.completedOvers * 6 - live.ballsThisOver
        Text(
            when {
                match.isCompleted -> match.resultSummary ?: "Match completed"
                need > 0 -> "Need $need from $left balls"
                else -> "In progress"
            }, color = MaterialTheme.cricket.onBoardQuiet, fontWeight = FontWeight.Bold
        )
    }
    if (innings.size > 1) Row(Modifier.fillMaxWidth().padding(horizontal = PagePadding, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        innings.forEachIndexed { i, it ->
            BigChoice(if (it.isSuperOver) "Super Over: ${it.battingTeam}" else it.battingTeam, i == active, { chosen = i }, Modifier.weight(1f))
        }
    }
    SegmentTabs(listOf("Scorecard", "Overs", "Photos"), tab, { tab = it })
    SwipeTabs(selected = tab, count = 3, onSelect = { tab = it }) { page ->
        RefreshBox(refreshing = refreshing, onRefresh = onRefresh) {
            val card = rememberScorecard(inn, balls)
            when (page) { 0 -> ScorecardView(card); 1 -> OversView(card); else -> MatchPhotosTab(match) }
        }
    }
}
