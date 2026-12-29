package com.example.cricketscorer.ui

import com.example.cricketscorer.ui.theme.cricket
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DatePicker
import androidx.compose.material.icons.filled.Search
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material3.Button
import androidx.compose.material3.Divider
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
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
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.example.cricketscorer.backup.PhotoUtils
import com.example.cricketscorer.data.PlayerProfile
import com.example.cricketscorer.data.UserProfileStore
import com.example.cricketscorer.stats.PlayerDirectory
import com.example.cricketscorer.stats.PlayerMatchLog
import com.example.cricketscorer.stats.RemovedPlayers
import com.example.cricketscorer.stats.PlayerStatsCalculator
import com.example.cricketscorer.viewmodel.PlayerProfilesViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Player Profiles (req: "profile picture and details ... just like we have in Cricbuzz"): the
 * list of all players, one player's page, and the add/edit form. All three are one navigation
 * destination, so Back goes form → page → list → Home.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlayerProfilesScreen(
    viewModel: PlayerProfilesViewModel,
    openName: String?,
    openTeam: String,
    onNavigateBack: () -> Unit,
    onUpdateNames: () -> Unit
) {
    val state by viewModel.state.collectAsState()
    val snackbar = remember { SnackbarHostState() }
    var confirmDelete by remember { mutableStateOf(false) }
    var choosingSame by remember { mutableStateOf(false) }
    var combineWith by remember { mutableStateOf<PlayerDirectory.Player?>(null) }
    // The form as it was when Save was tapped, for when the question "one person?" is answered.
    var asked by remember { mutableStateOf<Triple<PlayerProfile, Uri?, Boolean>?>(null) }

    // Opened by tapping a player on Player Stats / Rankings: show that player once.
    var handledOpen by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(openName) {
        if (openName != null && !handledOpen) {
            handledOpen = true
            viewModel.openByName(openName, openTeam)
        }
    }
    LaunchedEffect(state.message) {
        state.message?.let {
            viewModel.clearMessage()
            snackbar.showSnackbar(it)
        }
    }

    val open = state.open
    val editing = state.editing
    // Set by the form as soon as something in it is changed.
    var unsaved by remember(editing) { mutableStateOf(false) }
    var askLeave by remember { mutableStateOf(false) }
    fun goBack() {
        when {
            editing != null && unsaved -> askLeave = true
            editing != null -> viewModel.cancelEdit()
            open != null && openName == null -> viewModel.close()
            else -> onNavigateBack()
        }
    }
    BackHandler(enabled = editing != null || (open != null && openName == null)) { goBack() }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            ScreenBar(
                when {
                    editing != null -> if (editing.id.isBlank()) "Add profile" else "Edit profile"
                    open != null -> open.name
                    else -> "Player profiles"
                },
                onBack = { goBack() },
                actions = {
                    if (editing == null && open == null && state.canDelete) MoreMenu(listOf(MenuAction("Update names in all matches", onClick = onUpdateNames)))
                    if (editing == null && open != null) MoreMenu(buildList {
                        if (open.profile != null && state.canEdit(open)) add(MenuAction("Edit profile") { viewModel.startEdit(open) })
                        if (state.canManage) add(MenuAction("Same person as another player") { choosingSame = true })
                        if (state.canDelete && !state.deleting) add(MenuAction("Delete player", danger = true) { confirmDelete = true })
                    })
                }
            )
        },
        floatingActionButton = {
            // Admin / Manager can add anyone; a User can add themselves once.
            if (editing == null && open == null && !state.loading && (state.canManage || state.mine == null)) {
                FloatingActionButton(onClick = { viewModel.startAdd() }) {
                    Icon(
                        Icons.Default.PersonAdd,
                        contentDescription = if (state.canManage) "Add player profile" else "Add my profile"
                    )
                }
            }
        }
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            when {
                editing != null -> ProfileEditor(
                    initial = editing,
                    currentPhoto = if (open?.profile?.id == editing.id) state.openPhoto else null,
                    canSetOwner = state.canManage,
                    saving = state.saving,
                    onChanged = { unsaved = it },
                    onSave = { profile, photo, remove -> asked = Triple(profile, photo, remove); viewModel.save(profile, photo, remove) }
                )
                open != null -> PlayerPage(
                    player = open,
                    photo = state.openPhoto,
                    canEdit = state.canEdit(open),
                    canManage = state.canManage,
                    matchLog = state.matchLog,
                    refreshing = state.refreshing,
                    onRefresh = { viewModel.refresh() },
                    onAddDetails = { viewModel.startEdit(open) },
                    deleting = state.deleting,
                    onDelete = if (state.canDelete) ({ confirmDelete = true }) else null
                )
                else -> PlayerList(
                    state = state,
                    onRefresh = { viewModel.refresh() },
                    onOpen = { viewModel.open(it) }
                )
            }
        }
    }

    if (askLeave) ConfirmDialog(
        "Leave without saving?", "Your changes to this profile are lost.", confirm = "Leave", danger = true, dismiss = "Keep editing",
        onDismiss = { askLeave = false }, onConfirm = { askLeave = false; viewModel.cancelEdit() }
    )
    state.sameAs?.let { other ->
        ConfirmDialog(
            "Is it the same person?",
            "There already is a ${other.name} in ${other.team}. If it is one person, both are combined and their runs and wickets are added up." +
                (if (other.profile != null) " The photo and details of that ${other.name} are kept, not the ones you just entered." else "") +
                " If not, go back and choose a different name.",
            confirm = "Same person", dismiss = "Go back", onDismiss = { viewModel.cancelSameAs() },
            onConfirm = { asked?.let { (profile, photo, remove) -> viewModel.save(profile, photo, remove, samePerson = true) } }
        )
    }
    if (choosingSame && open != null) {
        val others = remember(state.players, open.key) {
            state.players.filter { it.key != open.key }.associateBy { if (it.team.isBlank()) it.name else "${it.name} (${it.team})" }
        }
        PlayerPickDialog(
            title = "Who is ${open.name} really?", subtitle = "The name and team you choose here stay.",
            names = others.keys.toList(), onPick = { label -> others[label]?.let { combineWith = it; choosingSame = false } },
            onDismiss = { choosingSame = false }
        )
    }
    combineWith?.let { other ->
        ConfirmDialog(
            "Combine ${open?.name.orEmpty()} with ${other.name}?",
            "Their runs, wickets and matches are added up under ${other.name}" + (if (other.team.isBlank()) "" else " (${other.team})") + ". You can split them again in Stats.",
            confirm = "Combine", onDismiss = { combineWith = null }, onConfirm = { combineWith = null; viewModel.combineOpenWith(other) }
        )
    }
    if (confirmDelete && open != null) ConfirmDialog(
        "Delete ${open.name}?",
        "The photo, details and place in the saved teams are deleted for everyone. This can't be undone." +
            if (RemovedPlayers.inScorecards(open.stats))
                " ${open.name} is in scorecards, so the name and those numbers stay listed. If it is a wrong name, use \"Same person as another player\" instead."
            else "",
        confirm = "Delete", danger = true, onDismiss = { confirmDelete = false },
        onConfirm = { confirmDelete = false; viewModel.deleteOpenPlayer() }
    )
}

private enum class PlayerSort(val label: String) { NAME("A to Z"), RUNS("Runs"), WICKETS("Wickets"), MATCHES("Matches") }

// ------------------------------------------------------------------ list

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PlayerList(
    state: PlayerProfilesViewModel.UiState,
    onRefresh: () -> Unit,
    onOpen: (key: String) -> Unit
) {
    if (state.loading) {
        LoadingRows(count = 8, rowHeight = 72)
        return
    }
    var search by rememberSaveable { mutableStateOf("") }
    var sort by rememberSaveable { mutableStateOf(PlayerSort.NAME) }
    val shown = remember(state.players, search, sort) {
        val q = search.trim().lowercase()
        val found = state.players.filter { q.isEmpty() || q in it.name.lowercase() || q in it.team.lowercase() }
        when (sort) {
            PlayerSort.NAME -> found
            PlayerSort.RUNS -> found.sortedByDescending { it.stats?.batting?.runs ?: 0 }
            PlayerSort.WICKETS -> found.sortedByDescending { it.stats?.bowling?.wickets ?: 0 }
            PlayerSort.MATCHES -> found.sortedByDescending { it.stats?.matches ?: 0 }
        }
    }
    var viewing by remember { mutableStateOf<PlayerProfile?>(null) }
    viewing?.let { ProfilePhotoDialog(it) { viewing = null } }
    RefreshBox(refreshing = state.refreshing, onRefresh = onRefresh) { LazyColumn(
        modifier = Modifier.fillMaxSize(),
        // Room at the bottom so the add button never covers the last player.
        contentPadding = PaddingValues(start = 16.dp, top = 8.dp, end = 16.dp, bottom = 88.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        item(key = "search") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = search,
                    onValueChange = { search = it },
                    placeholder = { Text("Search player or team") },
                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                PillFlow { PlayerSort.entries.forEach { s -> Pill(s.label, sort == s) { sort = s } } }
                state.cloudError?.let {
                    Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        if (shown.isEmpty()) {
            item(key = "empty") {
                Text(
                    if (state.players.isEmpty()) "No players yet. Players from your teams and matches appear here."
                    else "No player fits that search.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        items(shown, key = { it.key }) { player ->
            WicktCard(onClick = { onOpen(player.key) }, padding = PaddingValues(12.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    val photo = player.profile?.takeIf { it.thumbnail.isNotBlank() }
                    PlayerPhoto(photo?.thumbnail, player.name, 48.dp, onClick = photo?.let { p -> { viewing = p } })
                    Column(Modifier.weight(1f)) {
                        Text(
                            player.name + if (player.key == state.mine?.key) " (you)" else "",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold
                        )
                        val details = listOf(player.team, player.profile?.playingRole.orEmpty()).filter { it.isNotBlank() }
                        if (details.isNotEmpty()) {
                            Text(
                                details.joinToString(" • "),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    player.stats?.let { s ->
                        Column(horizontalAlignment = Alignment.End) {
                            Text("${s.batting.runs} runs", style = MaterialTheme.typography.labelMedium)
                            Text("${s.bowling.wickets} wkts", style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
            }
        }
    } }
}

// ------------------------------------------------------------------ one player

@Composable
private fun PlayerPage(
    player: PlayerDirectory.Player,
    photo: String?,
    canEdit: Boolean,
    canManage: Boolean,
    matchLog: List<PlayerMatchLog.Entry>,
    refreshing: Boolean,
    onRefresh: () -> Unit,
    onAddDetails: () -> Unit,
    deleting: Boolean,
    /** Null = not an Admin. */
    onDelete: (() -> Unit)?
) {
    val profile = player.profile
    RefreshBox(refreshing = refreshing, onRefresh = onRefresh) { Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Column(
            Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            // The small photo shows at once; the full one replaces it when downloaded.
            var viewing by remember { mutableStateOf(false) }
            val hasPhoto = profile != null && profile.thumbnail.isNotBlank()
            PlayerPhoto(photo ?: profile?.thumbnail, player.name, 128.dp, onClick = if (hasPhoto) ({ viewing = true }) else null)
            if (viewing && profile != null) ProfilePhotoDialog(profile) { viewing = false }
            Text(
                player.name + (profile?.jerseyNumber?.takeIf { it.isNotBlank() }?.let { "  #$it" } ?: ""),
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center
            )
            val line = listOf(player.team, profile?.playingRole.orEmpty()).filter { it.isNotBlank() }
            if (line.isNotEmpty()) {
                Text(line.joinToString(" • "), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }

        player.stats?.let { s ->
            ScoreBoard {
                Row(Modifier.fillMaxWidth()) {
                    BoardNumber("${s.batting.runs}", "runs", Modifier.weight(1f))
                    BoardNumber("${s.bowling.wickets}", "wickets", Modifier.weight(1f))
                    BoardNumber("${s.matches}", if (s.matches == 1) "match" else "matches", Modifier.weight(1f))
                }
            }
        }

        if (profile == null) {
            if (canEdit) {
                Button(onClick = onAddDetails, modifier = Modifier.fillMaxWidth()) {
                    Text(if (canManage) "Add photo and details" else "This is me — add my photo and details")
                }
            } else {
                Text(
                    "No photo or details yet.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        } else {
            val age = PlayerProfile.ageOf(profile.dateOfBirth)
            val rows = listOf(
                "Born" to (profile.dateOfBirth + (age?.let { " ($it years)" } ?: "")),
                "Birth place" to profile.birthPlace,
                "Role" to profile.playingRole,
                "Batting style" to profile.battingStyle,
                "Bowling style" to profile.bowlingStyle,
                "Teams" to (player.stats?.teams?.takeIf { it.size > 1 }?.joinToString(", ") ?: player.team)
            ).filter { it.second.isNotBlank() }
            if (rows.isNotEmpty()) {
                InfoSection("Personal information") { rows.forEach { (label, value) -> InfoRow(label, value) } }
            }
            if (profile.about.isNotBlank()) {
                InfoSection("About") { Text(profile.about, style = MaterialTheme.typography.bodyMedium) }
            }
        }

        val stats = player.stats
        if (stats == null) {
            Text(
                "Career numbers appear once ${player.name} has played a scored match.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        } else {
            CareerStats(stats)
            if (matchLog.isNotEmpty()) MatchByMatch(matchLog)
        }
        if (onDelete != null) TextButton(onClick = onDelete, enabled = !deleting, modifier = Modifier.fillMaxWidth()) {
            Text(if (deleting) "Deleting…" else "Delete player", color = MaterialTheme.colorScheme.error)
        }
    } }
}

/** Match history of one player: every match from every phone, newest first. */
@Composable
private fun MatchByMatch(log: List<PlayerMatchLog.Entry>) {
    var showAll by remember(log.firstOrNull()?.matchId) { mutableStateOf(false) }
    val dates = remember { SimpleDateFormat("dd MMM yyyy", Locale.getDefault()) }
    InfoSection("Match by match (${log.size})") {
        (if (showAll) log else log.take(10)).forEach { m ->
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(m.title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                Text(
                    "${dates.format(Date(m.playedAt))} • ${m.result}" + if (m.guestFor.isBlank()) "" else " • Played for ${m.guestFor}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                val did = listOfNotNull(
                    m.batting.takeIf { it.isNotBlank() }?.let { "Bat $it" },
                    m.bowling.takeIf { it.isNotBlank() }?.let { "Bowl $it" },
                    m.fielding.takeIf { it.isNotBlank() }
                )
                Text(did.joinToString("  •  ").ifBlank { "Did not bat or bowl" }, style = MaterialTheme.typography.bodySmall)
            }
            Divider(color = MaterialTheme.colorScheme.outlineVariant)
        }
        if (!showAll && log.size > 10) {
            TextButton(onClick = { showAll = true }) { Text("Show all ${log.size} matches") }
        }
    }
}

@Composable
private fun CareerStats(s: PlayerStatsCalculator.PlayerCareerStats) {
    fun num(value: Double?) = value?.let { formatDecimal(it) } ?: "-"
    val b = s.batting
    InfoSection("Batting") {
        StatRow("Matches" to "${s.matches}", "Innings" to "${b.innings}", "Not outs" to "${b.notOuts}")
        StatRow("Runs" to "${b.runs}", "Balls" to "${b.ballsFaced}", "Highest" to "${b.highScore}${if (b.highScoreNotOut) "*" else ""}")
        StatRow("Average" to num(b.average), "Strike rate" to num(b.strikeRate), "50s / 100s" to "${b.fifties} / ${b.hundreds}")
        StatRow("4s" to "${b.fours}", "6s" to "${b.sixes}", "" to "")
    }
    val w = s.bowling
    InfoSection("Bowling") {
        StatRow("Innings" to "${w.inningsBowled}", "Overs" to w.overs, "Runs" to "${w.runsConceded}")
        StatRow("Wickets" to "${w.wickets}", "Best" to (w.bestFigures?.toString() ?: "-"), "Economy" to num(w.economy))
        StatRow(
            "Average" to num(w.average),
            "Strike rate" to num(if (w.wickets == 0) null else w.ballsBowled.toDouble() / w.wickets),
            "" to ""
        )
    }
    InfoSection("Fielding") {
        StatRow(
            "Catches" to "${s.fielding.catches}",
            "Stumpings" to "${s.fielding.stumpings}",
            "Run outs" to "${s.fielding.runOuts}"
        )
    }
}

@Composable
private fun BoardNumber(value: String, label: String, modifier: Modifier) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value, style = MaterialTheme.typography.displayMedium)
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.cricket.onBoardQuiet)
    }
}

@Composable
private fun InfoSection(title: String, content: @Composable () -> Unit) {
    WicktCard {
        Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        Divider(color = MaterialTheme.colorScheme.outlineVariant)
        content()
    }
}

@Composable
private fun InfoRow(label: String, value: String) {
    Row(Modifier.fillMaxWidth()) {
        Text(
            label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f)
        )
        Text(value, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1.6f))
    }
}

@Composable
private fun StatRow(vararg cells: Pair<String, String>) {
    Row(Modifier.fillMaxWidth()) {
        cells.forEach { (label, value) ->
            Column(Modifier.weight(1f)) {
                Text(value, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

// ------------------------------------------------------------------ add / edit

@Composable
private fun ProfileEditor(
    initial: PlayerProfile,
    currentPhoto: String?,
    canSetOwner: Boolean,
    saving: Boolean,
    onChanged: (Boolean) -> Unit,
    onSave: (profile: PlayerProfile, newPhoto: Uri?, removePhoto: Boolean) -> Unit
) {
    val context = LocalContext.current
    var form by remember(initial) { mutableStateOf(initial) }
    var newPhoto by remember(initial) { mutableStateOf<Uri?>(null) }
    var preview by remember(initial) { mutableStateOf<ImageBitmap?>(null) }
    var removed by remember(initial) { mutableStateOf(false) }

    // Android's own photo picker: no storage permission needed.
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) {
            newPhoto = uri
            removed = false
        }
    }
    LaunchedEffect(newPhoto) {
        val uri = newPhoto
        preview = if (uri == null) null else withContext(Dispatchers.IO) {
            runCatching {
                PhotoUtils.prepareProfilePhoto(context, uri)?.let { PhotoUtils.decode(it.fullBase64)?.asImageBitmap() }
            }.getOrNull()
        }
    }

    LaunchedEffect(form, newPhoto, removed) { onChanged(form != initial || newPhoto != null || removed) }

    val dobWrong = form.dateOfBirth.isNotBlank() && PlayerProfile.ageOf(form.dateOfBirth) == null
    val mobileWrong = canSetOwner && form.ownerMobile.isNotBlank() && !UserProfileStore.isValidMobile(form.ownerMobile)
    val hasPhoto = newPhoto != null || (!removed && initial.thumbnail.isNotBlank())

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).imePadding().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Column(
            Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            if (newPhoto != null) PhotoCircle(preview, form.name, 120.dp)
            else PlayerPhoto(if (removed) null else currentPhoto ?: initial.thumbnail, form.name, 120.dp)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = {
                    picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                }) { Text(if (hasPhoto) "Change photo" else "Add photo") }
                if (hasPhoto) {
                    TextButton(onClick = {
                        newPhoto = null
                        removed = true
                    }) { Text("Remove") }
                }
            }
        }

        FormField("Player name", form.name, { form = form.copy(name = capitalizeFirstLetter(it)) })
        FormField(
            "Team", form.team, { form = form.copy(team = capitalizeFirstLetter(it)) },
            hint = "The player's own team. Matches played for another team count here too."
        )
        ChoiceField("Playing role", form.playingRole, PlayerProfile.PLAYING_ROLES) { form = form.copy(playingRole = it) }
        ChoiceField("Batting style", form.battingStyle, PlayerProfile.BATTING_STYLES) { form = form.copy(battingStyle = it) }
        ChoiceField("Bowling style", form.bowlingStyle, PlayerProfile.BOWLING_STYLES) { form = form.copy(bowlingStyle = it) }
        FormField(
            "Jersey number", form.jerseyNumber,
            { v -> form = form.copy(jerseyNumber = v.filter { it.isDigit() }.take(3)) },
            keyboard = KeyboardType.Number
        )
        BirthDateField(form.dateOfBirth, wrong = dobWrong) { form = form.copy(dateOfBirth = it) }
        FormField("Birth place", form.birthPlace, { form = form.copy(birthPlace = capitalizeFirstLetter(it)) })
        FormField("About", form.about, { form = form.copy(about = it.take(500)) }, singleLine = false)
        if (canSetOwner) {
            FormField(
                "Player's mobile number", form.ownerMobile, { form = form.copy(ownerMobile = it) },
                keyboard = KeyboardType.Phone,
                hint = "Optional. The player who logs in with this number can edit this profile.",
                error = if (mobileWrong) "Enter a 10-digit mobile number." else null
            )
        }
        WideButton(
            if (saving) "Saving…" else "Save profile", onClick = { onSave(form, newPhoto, removed) },
            enabled = !saving && form.name.isNotBlank() && !dobWrong && !mobileWrong
        )
    }
}

/** Kept as DD/MM/YYYY, as before; chosen in a calendar. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BirthDateField(value: String, wrong: Boolean, onChange: (String) -> Unit) {
    var open by rememberSaveable { mutableStateOf(false) }
    PickField("Date of birth", value, "Not set", onClick = { open = true })
    if (wrong) ErrorText("This isn't a real date. Tap to choose it again.")
    if (open) {
        val format = remember { utcFormat("dd/MM/yyyy") }
        val thisYear = remember { java.util.Calendar.getInstance().get(java.util.Calendar.YEAR) }
        // The calendar can't open on a year outside its range (a mistyped old date).
        val current = remember(value) {
            runCatching { format.parse(value)?.time }.getOrNull()
                ?.takeIf { utcFormat("yyyy").format(Date(it)).toInt() in 1930..thisYear }
        }
        val state = rememberDatePickerState(
            initialSelectedDateMillis = current, yearRange = 1930..thisYear,
            // Opens where most players' birthdays are, not on today.
            initialDisplayedMonthMillis = current ?: format.parse("01/01/2000")?.time
        )
        DatePickerDialog(
            onDismissRequest = { open = false },
            confirmButton = {
                TextButton(onClick = { state.selectedDateMillis?.let { onChange(format.format(Date(it))) }; open = false }) { Text("OK") }
            },
            dismissButton = { TextButton(onClick = { onChange(""); open = false }) { Text("Clear") } }
        ) { DatePicker(state = state) }
    }
}

@Composable
private fun FormField(
    label: String,
    value: String,
    onChange: (String) -> Unit,
    keyboard: KeyboardType = KeyboardType.Text,
    singleLine: Boolean = true,
    hint: String? = null,
    error: String? = null
) {
    val note = error ?: hint
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label) },
        singleLine = singleLine,
        minLines = if (singleLine) 1 else 3,
        maxLines = if (singleLine) 1 else 6,
        isError = error != null,
        supportingText = if (note != null) ({ Text(note) }) else null,
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, keyboardType = keyboard),
        modifier = Modifier.fillMaxWidth()
    )
}

@Composable
private fun ChoiceField(label: String, value: String, options: List<String>, onChange: (String) -> Unit) =
    ListPickField(label, value, listOf("") + options, onPick = onChange)
