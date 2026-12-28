package com.example.cricketscorer.ui

import com.example.cricketscorer.data.TestMode
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.GroupAdd
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import com.example.cricketscorer.data.RoomStore
import com.example.cricketscorer.viewmodel.RoomUiState
import com.example.cricketscorer.viewmodel.RoomsViewModel

/**
 * Shared matches this phone created or joined, newest first. A shared match has one code for two
 * phones (one per team), and several matches can be played in it one after another.
 */
@Composable
fun RoomsScreen(viewModel: RoomsViewModel, onNavigateBack: () -> Unit, onOpenRoom: (roomCode: String) -> Unit) {
    val rooms by viewModel.roomHistory.collectAsState()
    val roomState by viewModel.roomState.collectAsState()
    val selected by viewModel.selectedRoomCodes.collectAsState()
    var selectMode by rememberSaveable { mutableStateOf(false) }
    val selecting = selectMode || selected.isNotEmpty()
    fun stopSelecting() { selectMode = false; viewModel.clearRoomSelection() }
    BackHandler(enabled = selecting) { stopSelecting() }
    var joining by rememberSaveable { mutableStateOf(false) }
    var asTest by rememberSaveable { mutableStateOf(false) }
    val canTest = remember { viewModel.canTest }
    var confirmDelete by rememberSaveable { mutableStateOf(false) }

    // Opens the shared match only after creating or joining it here, not when the page merely
    // finds that this phone is already in one: Back would then lead to a page nobody opened.
    var waiting by remember { mutableStateOf(false) }
    LaunchedEffect(roomState) {
        val inRoom = roomState as? RoomUiState.InRoom ?: return@LaunchedEffect
        if (waiting) {
            waiting = false
            joining = false
            onOpenRoom(inRoom.roomCode)
        }
    }

    Column(Modifier.fillMaxSize()) {
        if (selecting) SelectionBar(selected.size, onClose = ::stopSelecting) {
            IconButton(onClick = { viewModel.selectAllRooms() }) { Icon(Icons.Default.SelectAll, contentDescription = "Select all") }
            IconButton(onClick = { confirmDelete = true }, enabled = selected.isNotEmpty()) {
                Icon(Icons.Default.Delete, contentDescription = "Delete selected", tint = MaterialTheme.colorScheme.error)
            }
        } else ScreenBar("Shared matches", onBack = onNavigateBack, actions = {
            if (rooms.isNotEmpty()) MoreMenu(listOf(MenuAction("Select to delete") { selectMode = true }))
        })
        Column(Modifier.weight(1f)) {
            if (rooms.isEmpty()) EmptyState(
                Icons.Default.GroupAdd, "Score with two phones",
                "Each team scores on its own phone. Create a shared match here, then join it on the other phone with the code."
            ) else LazyColumn(
                Modifier.fillMaxSize(), contentPadding = PaddingValues(PagePadding), verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                items(rooms, key = { it.roomCode }) { room ->
                    RoomCard(
                        room, active = viewModel.isActiveRoom(room.roomCode), selecting = selecting, selected = room.roomCode in selected,
                        onClick = { if (selecting) viewModel.toggleRoomSelection(room.roomCode) else onOpenRoom(room.roomCode) },
                        onLongClick = { viewModel.toggleRoomSelection(room.roomCode) }
                    )
                }
            }
        }
        if (!selecting) Surface(color = MaterialTheme.colorScheme.surfaceContainer, shadowElevation = 8.dp) {
            Column(Modifier.fillMaxWidth().padding(PagePadding), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (!joining) (roomState as? RoomUiState.Error)?.let { ErrorText(it.message) }
                val working = roomState is RoomUiState.Working
                if (canTest) TestChoice(asTest) { asTest = it }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedButton(
                        onClick = { viewModel.dismissRoomError(); joining = true }, enabled = !working, shape = MaterialTheme.shapes.medium,
                        modifier = Modifier.weight(1f).heightIn(min = 52.dp)
                    ) { Text("Join", fontWeight = FontWeight.Bold) }
                    WideButton(if (working && !joining) "Creating…" else if (asTest) "Create test" else "Create", modifier = Modifier.weight(1f), enabled = !working, onClick = {
                        waiting = true
                        viewModel.createRoom(asTest)
                    })
                }
            }
        }
    }

    if (joining) JoinDialog(
        roomState,
        onJoin = { waiting = true; viewModel.joinRoomByCode(it) },
        onReplace = { code, slot -> waiting = true; viewModel.replaceDevice(code, slot) },
        onDismiss = { joining = false; waiting = false; viewModel.dismissRoomError() }
    )
    if (confirmDelete) ConfirmDialog(
        if (selected.size == 1) "Delete 1 shared match?" else "Delete ${selected.size} shared matches?",
        "Every match played inside is deleted too, on this phone and online. This can't be undone.",
        confirm = "Delete", danger = true, onDismiss = { confirmDelete = false },
        onConfirm = { viewModel.deleteRooms(selected); confirmDelete = false; selectMode = false }
    )
}

/** Admins only: start this match as a test. */
@Composable
internal fun TestChoice(on: Boolean, onChange: (Boolean) -> Unit) {
    Column {
        CheckRow("Test match", on, onChange)
        QuietText("For trying things out. It stays out of the stats, the match lists of other phones, backups and the web page's history.")
    }
}

@Composable
private fun RoomCard(
    room: RoomStore.SavedRoom, active: Boolean, selecting: Boolean, selected: Boolean, onClick: () -> Unit, onLongClick: () -> Unit
) {
    WicktCard(onClick = onClick, onLongClick = onLongClick, selected = selected) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            if (selecting) Checkbox(checked = selected, onCheckedChange = null)
            Column(Modifier.weight(1f)) {
                Text(
                    if (room.myTeam != null && room.otherTeam != null) "${room.myTeam} vs ${room.otherTeam}" else "Shared match ${room.roomCode}",
                    style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold
                )
                QuietText("Code ${room.roomCode}  •  ${formatRelativeTime(room.createdAt)}")
            }
            if (TestMode.isTestCode(room.roomCode)) TestTag()
            if (active) Tag("Active", MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.onPrimary)
        }
    }
}

/** Scan the code or type it. */
@Composable
private fun JoinDialog(state: RoomUiState, onJoin: (String) -> Unit, onReplace: (code: String, slot: Int) -> Unit, onDismiss: () -> Unit) {
    var code by rememberSaveable { mutableStateOf("") }
    var scanError by remember { mutableStateOf<String?>(null) }
    // Null = nothing is being downloaded. The scanner itself is downloaded once per phone.
    var download by remember { mutableStateOf<Int?>(null) }
    val context = LocalContext.current
    val working = state is RoomUiState.Working

    fun scan() {
        scanError = null
        download = 0
        ensureBarcodeScannerModuleInstalled(
            context = context,
            onProgress = { download = it },
            onReady = {
                download = null
                scanQrCodeForMatch(context, onResult = { code = it; onJoin(it) }, onFailure = { scanError = it })
            },
            onFailure = { download = null; scanError = it }
        )
    }

    AlertDialog(
        onDismissRequest = { if (!working) onDismiss() },
        title = { Text("Join a shared match") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (state is RoomUiState.Full) ReplacePhoneCard(state, onReplace)
                else {
                    Text("Scan the QR code on the other phone, or type its code.")
                    OutlinedButton(onClick = { scan() }, enabled = !working && download == null, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) {
                        Icon(Icons.Default.QrCodeScanner, contentDescription = null)
                        HGap(8)
                        Text(download?.let { "Getting the scanner… $it%" } ?: "Scan QR code")
                    }
                    OutlinedTextField(
                        value = code, onValueChange = { code = it.trim().uppercase() }, label = { Text("Match code") }, singleLine = true, enabled = !working,
                        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters, imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = { if (code.isNotBlank()) onJoin(code) }), modifier = Modifier.fillMaxWidth()
                    )
                    (scanError ?: (state as? RoomUiState.Error)?.message)?.let { ErrorText(it) }
                    WideButton(if (working) "Joining…" else "Join", onClick = { onJoin(code) }, enabled = code.isNotBlank() && !working)
                }
                if (working) CircularProgressIndicator(Modifier.size(20.dp).align(Alignment.CenterHorizontally), strokeWidth = 2.dp)
            }
        },
        confirmButton = { TextButton(onClick = onDismiss, enabled = !working) { Text("Cancel") } }
    )
}

/** Both places are taken. A phone whose battery died can't leave by itself, so its place can be taken. */
@Composable
internal fun ReplacePhoneCard(state: RoomUiState.Full, onReplace: (code: String, slot: Int) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Two phones are already in ${state.roomCode}. If one is dead or can't go on, this phone can take its place.")
        listOf(1, 2).forEach { slot ->
            OutlinedButton(onClick = { onReplace(state.roomCode, slot) }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                Text("Replace ${state.info.teamOfSlot(slot)?.let { "$it's phone" } ?: "phone $slot"}")
            }
        }
    }
}
