package com.example.cricketscorer.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.GroupAdd
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Divider
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import com.example.cricketscorer.data.RoomStore
import com.example.cricketscorer.viewmodel.RoomUiState
import com.example.cricketscorer.viewmodel.RoomsViewModel

/**
 * Rooms screen (req: "Show the Rooms created inside the Rooms instead of showing it in the
 * Home page") — every room this device has created or joined, most recent first. Tapping one
 * opens [RoomDetailScreen], which is where the room's QR code/invite code and the list of
 * matches played inside it live (req: "keep the QR code along with invite code" for the ROOM,
 * not tied to any one match).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RoomsScreen(
    viewModel: RoomsViewModel,
    onNavigateBack: () -> Unit,
    onOpenRoom: (roomCode: String) -> Unit
) {
    val roomHistory by viewModel.roomHistory.collectAsState()
    val roomState by viewModel.roomState.collectAsState()
    val selectedRoomCodes by viewModel.selectedRoomCodes.collectAsState()
    val isSelectionMode = selectedRoomCodes.isNotEmpty()
    var showJoinDialog by remember { mutableStateOf(false) }
    // req #1: "keep a delete button to select multiple ... rooms at the same time to delete."
    var showDeleteConfirmDialog by remember { mutableStateOf(false) }

    // Jump straight into a room's detail screen once a CREATE/JOIN call this user just made
    // resolves into InRoom — no reason to make them tap it again from the list they're already
    // looking at. This must NOT fire just because the ViewModel restores an already-active room
    // on construction (see RoomsViewModel.restoreActiveRoomIfAny, which runs before this
    // screen's first composition) — that used to auto-navigate into Room Detail the instant you
    // opened Rooms while already in a room, silently pushing an extra back-stack entry
    // ([home, rooms, roomDetail]) the user never chose to visit. Pressing the back arrow then
    // only returned to the Rooms list they don't remember seeing, not Home — which is exactly
    // the "back button doesn't get me to Home" symptom this flag fixes: auto-navigation only
    // ever fires right after this screen itself calls createRoom()/joinRoomByCode() below.
    var awaitingRoomResult by remember { mutableStateOf(false) }
    LaunchedEffect(roomState) {
        val inRoom = roomState as? RoomUiState.InRoom ?: return@LaunchedEffect
        if (awaitingRoomResult) {
            awaitingRoomResult = false
            showJoinDialog = false
            onOpenRoom(inRoom.roomCode)
        }
    }

    Scaffold(
        topBar = {
            if (isSelectionMode) {
                TopAppBar(
                    title = { Text("${selectedRoomCodes.size} Selected") },
                    navigationIcon = {
                        IconButton(onClick = { viewModel.clearRoomSelection() }) {
                            Icon(imageVector = Icons.Default.Close, contentDescription = "Clear Selection")
                        }
                    },
                    actions = {
                        IconButton(onClick = { viewModel.selectAllRooms() }) {
                            Icon(imageVector = Icons.Default.SelectAll, contentDescription = "Select All")
                        }
                        IconButton(onClick = { showDeleteConfirmDialog = true }) {
                            Icon(
                                imageVector = Icons.Default.Delete,
                                contentDescription = "Delete Selected",
                                tint = MaterialTheme.colorScheme.error
                            )
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.surfaceVariant
                    )
                )
            } else {
                TopAppBar(
                    title = { Text("Shared Matches") },
                    navigationIcon = {
                        IconButton(onClick = onNavigateBack) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                        }
                    },
                    actions = {
                        if (roomHistory.isNotEmpty()) {
                            TextButton(onClick = { viewModel.selectAllRooms() }) {
                                Text("Select")
                            }
                        }
                    }
                )
            }
        },
        floatingActionButton = {
            if (!isSelectionMode) {
                FloatingActionButton(onClick = {
                    viewModel.dismissRoomError()
                    showJoinDialog = true
                }) {
                    Icon(Icons.Default.Add, contentDescription = "Create or join a shared match")
                }
            }
        }
    ) { padding ->
        if (roomHistory.isEmpty()) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .padding(24.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Icon(
                    Icons.Default.GroupAdd,
                    contentDescription = null,
                    modifier = Modifier.width(48.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    "No shared matches yet",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    "Create a shared match and send its code (or QR) to another phone — you can " +
                        "then play several matches back-to-back without re-sharing a code.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    modifier = Modifier.padding(top = 8.dp)
                )
            }
        } else {
            LazyColumn(
                contentPadding = padding,
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 16.dp, vertical = 8.dp)
            ) {
                items(roomHistory, key = { it.roomCode }) { room ->
                    val isSelected = selectedRoomCodes.contains(room.roomCode)
                    RoomListCard(
                        room = room,
                        isActive = viewModel.isActiveRoom(room.roomCode),
                        isSelected = isSelected,
                        isSelectionMode = isSelectionMode,
                        onClick = {
                            if (isSelectionMode) {
                                viewModel.toggleRoomSelection(room.roomCode)
                            } else {
                                onOpenRoom(room.roomCode)
                            }
                        },
                        onLongClick = { viewModel.toggleRoomSelection(room.roomCode) },
                        onCheckedChange = { viewModel.toggleRoomSelection(room.roomCode) }
                    )
                }
            }
        }
    }

    if (showJoinDialog) {
        CreateOrJoinRoomDialog(
            roomState = roomState,
            onCreateRoom = {
                awaitingRoomResult = true
                viewModel.createRoom()
            },
            onJoinRoom = { code ->
                awaitingRoomResult = true
                viewModel.joinRoomByCode(code)
            },
            onReplace = { code, slot ->
                awaitingRoomResult = true
                viewModel.replaceDevice(code, slot)
            },
            onDismiss = { showJoinDialog = false },
            onDismissError = { viewModel.dismissRoomError() }
        )
    }

    if (showDeleteConfirmDialog) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirmDialog = false },
            title = { Text("Delete shared match(es)") },
            text = {
                Text(
                    "Are you sure you want to delete ${selectedRoomCodes.size} selected shared match(es)? " +
                        "Every match played inside them will be deleted too, on this device and " +
                        "in the cloud. This action cannot be undone."
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.deleteRooms(selectedRoomCodes)
                        showDeleteConfirmDialog = false
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                ) {
                    Text("Delete")
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteConfirmDialog = false }) {
                    Text("Cancel")
                }
            }
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun RoomListCard(
    room: RoomStore.SavedRoom,
    isActive: Boolean,
    isSelected: Boolean,
    isSelectionMode: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onCheckedChange: (Boolean) -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .combinedClickable(onClick = onClick, onLongClick = onLongClick),
        elevation = CardDefaults.cardElevation(defaultElevation = if (isSelected) 6.dp else 2.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (isSelected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface
        )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (isSelectionMode) {
                Checkbox(
                    checked = isSelected,
                    onCheckedChange = onCheckedChange,
                    modifier = Modifier.padding(end = 12.dp)
                )
            }
            Column {
                Text(
                    if (room.myTeam != null && room.otherTeam != null) {
                        "${room.myTeam} vs ${room.otherTeam}"
                    } else {
                        "Shared Match ${room.roomCode}"
                    },
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    "Code: ${room.roomCode}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                // req #2: "Everytime we create the Room match it should show the Date by
                // ordering it as newest first" — the list itself was already newest-first
                // (see RoomStore.getRoomHistory's sortedByDescending), it just never showed
                // the date anywhere on the card.
                Text(
                    "Created ${formatRelativeTime(room.createdAt)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (isActive) {
                Text(
                    "Active",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.primary
                )
            }
        }
    }
}

/**
 * req: "we can create a room instead of shared match ... in that room we can play multiple
 * matches one after another" + "only 2 device should be able to join the room 1 for each
 * team". This dialog only handles the one-off create/join step; once in a room, its ongoing
 * QR/code/Start Match/Exit Room controls live on [RoomDetailScreen] instead.
 */
@Composable
private fun CreateOrJoinRoomDialog(
    roomState: RoomUiState,
    onCreateRoom: () -> Unit,
    onJoinRoom: (String) -> Unit,
    onReplace: (code: String, slot: Int) -> Unit,
    onDismiss: () -> Unit,
    onDismissError: () -> Unit
) {
    var code by remember { mutableStateOf("") }
    var scanError by remember { mutableStateOf<String?>(null) }
    // req #5: "instead show some loading icon like how much percentage is downloaded" — null
    // means no download in progress; 0..100 drives the progress row below.
    var scanModulePercent by remember { mutableStateOf<Int?>(null) }
    val context = LocalContext.current
    val working = roomState is RoomUiState.Working

    fun startScan() {
        scanError = null
        scanModulePercent = 0
        ensureBarcodeScannerModuleInstalled(
            context = context,
            onProgress = { percent -> scanModulePercent = percent },
            onReady = {
                scanModulePercent = null
                scanQrCodeForMatch(
                    context = context,
                    onResult = { scanned -> code = scanned; onJoinRoom(scanned) },
                    onFailure = { message -> scanError = message }
                )
            },
            onFailure = { message ->
                scanModulePercent = null
                scanError = message
            }
        )
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Shared Match") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (working) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(modifier = Modifier.width(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Working…", style = MaterialTheme.typography.bodySmall)
                    }
                } else {
                    Text(
                        "Create a shared match and send its code to the other phone — one per " +
                            "team. You can then play several matches back-to-back without " +
                            "re-sharing a code.",
                        style = MaterialTheme.typography.bodySmall
                    )
                    Button(onClick = onCreateRoom, modifier = Modifier.fillMaxWidth()) {
                        Text("Create Shared Match")
                    }

                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        Divider(modifier = Modifier.weight(1f))
                        Text(
                            "  or  ",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Divider(modifier = Modifier.weight(1f))
                    }

                    OutlinedButton(
                        onClick = { startScan() },
                        enabled = scanModulePercent == null,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Default.QrCodeScanner, contentDescription = null, modifier = Modifier.width(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Scan Code")
                    }
                    scanModulePercent?.let { percent ->
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                            CircularProgressIndicator(
                                progress = { percent / 100f },
                                modifier = Modifier.width(18.dp)
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                "Downloading scanner… $percent%",
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                    }
                    OutlinedTextField(
                        value = code,
                        onValueChange = { code = it.uppercase() },
                        label = { Text("Match Code") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters),
                        modifier = Modifier.fillMaxWidth()
                    )
                    Button(
                        onClick = { onJoinRoom(code) },
                        enabled = code.isNotBlank(),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Join Shared Match")
                    }
                    scanError?.let {
                        Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    }
                }
                (roomState as? RoomUiState.Full)?.let { ReplacePhoneCard(it, onReplace) }
                (roomState as? RoomUiState.Error)?.let {
                    Text(it.message, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    TextButton(onClick = onDismissError) { Text("Try Again") }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss, enabled = !working) { Text("Close") } }
    )
}

/**
 * Both places in a shared match are taken. A phone whose battery died can't tap Exit, so its
 * place can be taken over from here.
 */
@Composable
internal fun ReplacePhoneCard(state: RoomUiState.Full, onReplace: (code: String, slot: Int) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            "2 phones are already in ${state.roomCode}. If one of them is dead or can't continue, " +
                "take its place with this phone:",
            style = MaterialTheme.typography.bodySmall
        )
        listOf(1, 2).forEach { slot ->
            OutlinedButton(onClick = { onReplace(state.roomCode, slot) }, modifier = Modifier.fillMaxWidth()) {
                Text("Replace ${state.info.teamOfSlot(slot)?.let { "$it's phone" } ?: "phone $slot"}")
            }
        }
    }
}
