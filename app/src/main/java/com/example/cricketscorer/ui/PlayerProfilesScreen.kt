package com.example.cricketscorer.ui

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Divider
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.cricketscorer.backup.PhotoUtils
import com.example.cricketscorer.data.PlayerProfile
import com.example.cricketscorer.data.UserProfileStore
import com.example.cricketscorer.stats.PlayerDirectory
import com.example.cricketscorer.stats.PlayerMatchLog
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
    onNavigateBack: () -> Unit
) {
    val state by viewModel.state.collectAsState()
    val snackbar = remember { SnackbarHostState() }
    var confirmDelete by remember { mutableStateOf(false) }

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
    fun goBack() {
        when {
            editing != null -> viewModel.cancelEdit()
            open != null && openName == null -> viewModel.close()
            else -> onNavigateBack()
        }
    }
    BackHandler(enabled = editing != null || (open != null && openName == null)) { goBack() }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        when {
                            editing != null -> if (editing.id.isBlank()) "Add profile" else "Edit profile"
                            open != null -> open.name
                            else -> "Player Profiles"
                        }
                    )
                },
                navigationIcon = {
                    IconButton(onClick = { goBack() }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    if (editing == null && open?.profile != null) {
                        if (state.canEdit(open)) {
                            IconButton(onClick = { viewModel.startEdit(open) }) {
                                Icon(Icons.Default.Edit, contentDescription = "Edit profile")
                            }
                        }
                        if (state.canDelete) {
                            IconButton(onClick = { confirmDelete = true }) {
                                Icon(
                                    Icons.Default.Delete,
                                    contentDescription = "Delete profile",
                                    tint = MaterialTheme.colorScheme.error
                                )
                            }
                        }
                    }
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
                    onSave = { profile, photo, remove -> viewModel.save(profile, photo, remove) }
                )
                open != null -> PlayerPage(
                    player = open,
                    photo = state.openPhoto,
                    canEdit = state.canEdit(open),
                    canManage = state.canManage,
                    matchLog = state.matchLog,
                    refreshing = state.refreshing,
                    onRefresh = { viewModel.refresh() },
                    onAddDetails = { viewModel.startEdit(open) }
                )
                else -> PlayerList(
                    state = state,
                    onRefresh = { viewModel.refresh() },
                    onOpen = { viewModel.open(it) }
                )
            }
        }
    }

    if (confirmDelete && open?.profile != null) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete ${open.name}'s profile?") },
            text = { Text("The photo and details are deleted for everyone. Matches and stats stay. This can't be undone.") },
            confirmButton = {
                Button(
                    onClick = {
                        confirmDelete = false
                        viewModel.deleteOpenProfile()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                ) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } }
        )
    }
}

// ------------------------------------------------------------------ list

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PlayerList(
    state: PlayerProfilesViewModel.UiState,
    onRefresh: () -> Unit,
    onOpen: (key: String) -> Unit
) {
    if (state.loading) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        return
    }
    var search by rememberSaveable { mutableStateOf("") }
    val shown = remember(state.players, search) {
        val q = search.trim().lowercase()
        state.players.filter { q.isEmpty() || q in it.name.lowercase() || q in it.team.lowercase() }
    }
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
                    label = { Text("Search player or team") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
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
            Card(onClick = { onOpen(player.key) }, modifier = Modifier.fillMaxWidth()) {
                Row(
                    Modifier.padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    PlayerPhoto(player.profile?.thumbnail, player.name, 48.dp)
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

/** Round photo, or the player's initials when there is none. */
@Composable
private fun PlayerPhoto(base64: String?, name: String, size: Dp) {
    val bitmap = remember(base64) {
        base64?.takeIf { it.isNotBlank() }?.let { PhotoUtils.decode(it)?.asImageBitmap() }
    }
    PhotoCircle(bitmap, name, size)
}

@Composable
private fun PhotoCircle(bitmap: ImageBitmap?, name: String, size: Dp) {
    if (bitmap != null) {
        Image(
            bitmap = bitmap,
            contentDescription = "Photo of $name",
            contentScale = ContentScale.Crop,
            modifier = Modifier.size(size).clip(CircleShape)
        )
    } else {
        Box(
            modifier = Modifier.size(size).clip(CircleShape).background(MaterialTheme.colorScheme.secondaryContainer),
            contentAlignment = Alignment.Center
        ) {
            Text(
                name.trim().split(" ").filter { it.isNotBlank() }.take(2).joinToString("") { it.take(1).uppercase() },
                style = if (size.value > 60f) MaterialTheme.typography.headlineMedium else MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSecondaryContainer
            )
        }
    }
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
    onAddDetails: () -> Unit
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
            PlayerPhoto(photo ?: profile?.thumbnail, player.name, 128.dp)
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
                    "${dates.format(Date(m.playedAt))} • ${m.result}",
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
            Divider()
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
private fun InfoSection(title: String, content: @Composable () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            Divider()
            content()
        }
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

        FormField("Player name *", form.name, { form = form.copy(name = capitalizeFirstLetter(it)) })
        FormField(
            "Team", form.team, { form = form.copy(team = capitalizeFirstLetter(it)) },
            hint = "Use the same name and team as in the matches, so the career numbers show up."
        )
        ChoiceField("Playing role", form.playingRole, PlayerProfile.PLAYING_ROLES) { form = form.copy(playingRole = it) }
        ChoiceField("Batting style", form.battingStyle, PlayerProfile.BATTING_STYLES) { form = form.copy(battingStyle = it) }
        ChoiceField("Bowling style", form.bowlingStyle, PlayerProfile.BOWLING_STYLES) { form = form.copy(bowlingStyle = it) }
        FormField(
            "Jersey number", form.jerseyNumber,
            { v -> form = form.copy(jerseyNumber = v.filter { it.isDigit() }.take(3)) },
            keyboard = KeyboardType.Number
        )
        FormField(
            "Date of birth (DD/MM/YYYY)", form.dateOfBirth, { form = form.copy(dateOfBirth = it.take(10)) },
            error = if (dobWrong) "Enter a real date, like 25/08/1998." else null
        )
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
        Button(
            onClick = { onSave(form, newPhoto, removed) },
            enabled = !saving && form.name.isNotBlank() && !dobWrong && !mobileWrong,
            modifier = Modifier.fillMaxWidth()
        ) { Text(if (saving) "Saving…" else "Save profile") }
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
    Column {
        OutlinedTextField(
            value = value,
            onValueChange = onChange,
            label = { Text(label) },
            singleLine = singleLine,
            minLines = if (singleLine) 1 else 3,
            maxLines = if (singleLine) 1 else 6,
            isError = error != null,
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, keyboardType = keyboard),
            modifier = Modifier.fillMaxWidth()
        )
        (error ?: hint)?.let {
            Text(
                it,
                style = MaterialTheme.typography.labelSmall,
                color = if (error != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ChoiceField(label: String, value: String, options: List<String>, onChange: (String) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    ExposedDropdownMenuBox(expanded = expanded, onExpandedChange = { expanded = it }) {
        OutlinedTextField(
            value = value.ifBlank { "Not set" },
            onValueChange = {},
            readOnly = true,
            singleLine = true,
            label = { Text(label) },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
            modifier = Modifier.menuAnchor().fillMaxWidth()
        )
        ExposedDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            (listOf("") + options).forEach { option ->
                DropdownMenuItem(
                    text = { Text(option.ifBlank { "Not set" }) },
                    onClick = {
                        onChange(option)
                        expanded = false
                    }
                )
                DropdownItemDivider()
            }
        }
    }
}
