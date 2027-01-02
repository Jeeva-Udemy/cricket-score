package com.example.cricketscorer.ui

import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import com.example.cricketscorer.data.isTest
import com.example.cricketscorer.data.TestMode
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.GroupAdd
import androidx.compose.material.icons.filled.SportsCricket
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.cricketscorer.data.MatchEntity
import com.example.cricketscorer.data.UserProfileStore
import com.example.cricketscorer.sync.CloudSync
import com.example.cricketscorer.sync.TeamHub
import com.example.cricketscorer.ui.theme.cricket
import com.example.cricketscorer.viewmodel.HomeViewModel

/** A match left unfinished for longer than this is not "in progress" any more. */
private const val IN_PROGRESS_MS = 2 * 24 * 60 * 60_000L

/** First tab: go on with the match in progress, start or join one, live matches, last results. */
@Composable
fun HomeScreen(
    viewModel: HomeViewModel,
    liveMatches: List<CloudSync.LiveMatchSummary>,
    onStartNewMatch: () -> Unit,
    onOpenMatch: (matchId: Long) -> Unit,
    onSharedMatches: () -> Unit,
    onLiveMatches: () -> Unit,
    onOpenLive: (code: String) -> Unit,
    onMatchHistory: () -> Unit,
    onOpenAccount: () -> Unit,
    /** A Wickt data file opened from outside the app (e.g. tapped in WhatsApp). */
    externalImportUri: Uri? = null,
    onExternalImportConsumed: () -> Unit = {}
) {
    val matches by viewModel.matches.collectAsState()
    val shareState by viewModel.shareState.collectAsState()
    val update by viewModel.availableUpdate.collectAsState()
    val refreshing by viewModel.refreshing.collectAsState()
    val syncMessage by viewModel.teamSyncMessage.collectAsState()
    val context = LocalContext.current
    val snackbar = remember { SnackbarHostState() }
    val myProfile = rememberMyProfile()
    val isAdmin by viewModel.isAdmin.collectAsState()
    var toDelete by remember { mutableStateOf<MatchEntity?>(null) }
    val myName = remember { UserProfileStore.get(context).name }

    LaunchedEffect(Unit) { viewModel.syncOnHome() }
    LaunchedEffect(externalImportUri) {
        externalImportUri?.let {
            viewModel.openImportFile(it)
            onExternalImportConsumed()
        }
    }
    LaunchedEffect(syncMessage) {
        syncMessage?.let {
            snackbar.showSnackbar(it)
            viewModel.clearTeamSyncMessage()
        }
    }

    val current = remember(matches) {
        matches.filter { !it.isCompleted && viewModel.takesPartIn(it) && System.currentTimeMillis() - it.createdAt < IN_PROGRESS_MS }.maxByOrNull { it.createdAt }
    }
    val recent = remember(matches) { matches.filter { it.isCompleted }.sortedByDescending { it.createdAt }.take(3) }
    // The match being scored here is already the big card.
    val others = remember(liveMatches, current) {
        val key = current?.let { TeamHub.matchKey(it.createdAt, it.teamAName, it.teamBName) }
        liveMatches.filter {
            if (it.matchKey != null) it.matchKey != key else it.code != current?.liveCode && it.code != current?.shareCode
        }.take(3)
    }

    Scaffold(snackbarHost = { SnackbarHost(snackbar) }) { padding ->
        RefreshBox(refreshing = refreshing, onRefresh = { viewModel.refresh() }, modifier = Modifier.padding(padding)) {
            LazyColumn(
                Modifier.fillMaxSize(), contentPadding = PaddingValues(start = PagePadding, end = PagePadding, top = 8.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                item(key = "title") {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text("Wickt", Modifier.weight(1f), style = MaterialTheme.typography.displaySmall, color = MaterialTheme.colorScheme.primary)
                        Box(
                            Modifier.clip(CircleShape).clickable(role = Role.Button, onClick = onOpenAccount).padding(4.dp)
                                .semantics { contentDescription = "My account" }
                        ) { PlayerPhoto(myProfile?.thumbnail, myName.ifBlank { "?" }, 46.dp) }
                    }
                }
                update?.let { release ->
                    item(key = "update") {
                        WicktCard(selected = true) {
                            Text("Version ${release.versionName} is ready", fontWeight = FontWeight.Bold)
                            if (release.notes.isNotBlank()) Text(release.notes, style = MaterialTheme.typography.bodySmall, maxLines = 3, overflow = TextOverflow.Ellipsis)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(onClick = { openUpdate(context, release.url) }) { Text("Update") }
                                TextButton(onClick = { viewModel.dismissUpdate() }) { Text("Later") }
                            }
                        }
                    }
                }
                if (current != null) item(key = "current") { CurrentMatch(viewModel, current) { onOpenMatch(current.matchId) } }
                item(key = "start") {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        StartButton("Start match", Icons.Default.SportsCricket, strong = current == null, onClick = onStartNewMatch, modifier = Modifier.weight(1f))
                        StartButton("Shared match", Icons.Default.GroupAdd, strong = false, onClick = onSharedMatches, modifier = Modifier.weight(1f))
                    }
                }
                item(key = "liveTitle") { SectionTitle("Live now", action = "See all", onAction = onLiveMatches) }
                if (others.isEmpty()) item(key = "noLive") { QuietText("No other matches are being played right now.") }
                items(others, key = { "live_${it.code}" }) { m ->
                    WicktCard(onClick = { onOpenLive(m.code) }, padding = PaddingValues(horizontal = 16.dp, vertical = 12.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            LiveTag()
                            if (TestMode.isTestCode(m.code)) TestTag()
                            Text("${m.teamA} vs ${m.teamB}", Modifier.weight(1f), fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            m.innings.lastOrNull()?.let { Text("${it.runs}/${it.wickets}", style = MaterialTheme.typography.headlineSmall) }
                        }
                    }
                }
                item(key = "recentTitle") {
                    SectionTitle("Recent results", action = if (recent.isEmpty()) null else "See all", onAction = onMatchHistory)
                }
                if (recent.isEmpty()) item(key = "noRecent") { QuietText("Finished matches show here.") }
                items(recent, key = { "recent_${it.matchId}" }) { m ->
                    MatchSummaryCard(m, viewModel::matchCard, onClick = { onOpenMatch(m.matchId) }, info = dateOf(m.createdAt),
                        menu = if (isAdmin) listOf(MenuAction(if (m.isTest) "Delete test match" else "Delete match", danger = true) { toDelete = m }) else emptyList())
                }
            }
        }
    }

    toDelete?.let { m ->
        ConfirmDialog(
            if (m.isTest) "Delete test match?" else "Delete match?", if (m.isTest) DELETE_TEST_TEXT else DELETE_MATCH_TEXT, confirm = "Delete", danger = true, onDismiss = { toDelete = null },
            onConfirm = { viewModel.deleteMatch(m.matchId); toDelete = null }
        )
    }
    ShareDataStatusDialogs(state = shareState, onConfirmImport = { viewModel.confirmImport(it) }, onDismiss = { viewModel.dismissShareState() })
}

@Composable
private fun StartButton(
    text: String, icon: androidx.compose.ui.graphics.vector.ImageVector, strong: Boolean, onClick: () -> Unit, modifier: Modifier
) {
    val c = MaterialTheme.colorScheme
    Surface(
        onClick = onClick, modifier = modifier.heightIn(min = 72.dp), shape = MaterialTheme.shapes.medium,
        color = if (strong) c.primary else c.primaryContainer, contentColor = if (strong) c.onPrimary else c.onPrimaryContainer
    ) {
        Row(
            Modifier.heightIn(min = 72.dp).padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)
        ) {
            Icon(icon, contentDescription = null)
            Text(text, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun CurrentMatch(viewModel: HomeViewModel, match: MatchEntity, onOpen: () -> Unit) {
    val innings by remember(match.matchId) { viewModel.inningsOf(match.matchId) }.collectAsState(initial = emptyList())
    val here = remember(match) { viewModel.isScoredHere(match) }
    val quiet = MaterialTheme.cricket.onBoardQuiet
    ScoreBoard {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text((if (match.isTest) "TEST MATCH, " else "") + (if (here) "in progress on this phone" else "in progress").let { if (match.isTest) it else it.replaceFirstChar(Char::uppercase) }, color = quiet, style = MaterialTheme.typography.labelMedium)
            Text("${match.totalOvers} overs", color = quiet, style = MaterialTheme.typography.labelMedium)
        }
        if (innings.isEmpty()) Text("${match.teamAName} vs ${match.teamBName}", style = MaterialTheme.typography.titleLarge)
        innings.sortedBy { it.inningsNumber }.takeLast(2).forEach { inn ->
            val now = inn.inningsNumber == match.currentInningsNumber
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        inn.battingTeam, color = if (now) MaterialTheme.cricket.onBoard else quiet, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.titleMedium, fontWeight = if (now) FontWeight.Bold else FontWeight.Normal
                    )
                }
                Text(
                    "${inn.totalRuns}/${inn.wickets} (${inn.completedOvers}.${inn.ballsThisOver})",
                    color = if (now) MaterialTheme.cricket.onBoard else quiet,
                    style = if (now) MaterialTheme.typography.displaySmall else MaterialTheme.typography.headlineSmall
                )
            }
        }
        Button(
            onClick = onOpen, modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp), shape = MaterialTheme.shapes.medium,
            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.cricket.highlight, contentColor = MaterialTheme.cricket.onHighlight)
        ) { Text(if (here) "Continue scoring" else "Open match", fontWeight = FontWeight.Bold) }
    }
}

/** A build for the testers opens in the Firebase App Tester app if installed; any other is downloaded from [url]. */
internal fun openUpdate(context: Context, url: String) {
    val tester = if ("appdistribution" !in url) null else context.packageManager.getLaunchIntentForPackage("dev.firebase.appdistribution")
    runCatching { context.startActivity(tester ?: Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
}
