package com.example.cricketscorer.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.cricketscorer.backup.BackupRevision
import com.example.cricketscorer.data.BackupDataScope
import com.example.cricketscorer.ui.theme.cricket
import com.example.cricketscorer.viewmodel.BackupUiState
import com.example.cricketscorer.viewmodel.HomeViewModel
import com.example.cricketscorer.viewmodel.ShareDataUiState
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private enum class BackupQuestion { NONE, RESTORE, DELETE, DISCONNECT }

/**
 * My account → Backup and restore. Backing up happens by itself once a Google account is
 * connected; everything here is for doing it by hand, or getting data back.
 */
@Composable
fun BackupScreen(viewModel: HomeViewModel, onNavigateBack: () -> Unit) {
    val state by viewModel.backupState.collectAsState()
    val lastBackupAt by viewModel.lastBackupAt.collectAsState()
    val backupScope by viewModel.backupScope.collectAsState()
    val restoreScope by viewModel.resyncScope.collectAsState()
    var ask by rememberSaveable { mutableStateOf(BackupQuestion.NONE) }
    val signIn = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { viewModel.onSignInResult(it.data) }
    DisposableEffect(Unit) { onDispose { viewModel.dismissBackupStatus() } }

    val working = when (state) {
        is BackupUiState.SigningIn -> "Signing in to Google…"
        is BackupUiState.BackingUp -> "Backing up…"
        is BackupUiState.Resyncing -> "Restoring from Google Drive…"
        is BackupUiState.DeletingBackup -> "Deleting the backup…"
        is BackupUiState.ListingRevisions -> "Looking for earlier backups…"
        is BackupUiState.RestoringRevision -> "Restoring the earlier backup…"
        else -> null
    }
    val free = working == null
    val connected = viewModel.isSignedInToDrive

    Column(Modifier.fillMaxSize()) {
        ScreenBar("Backup and restore", onBack = onNavigateBack)
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(PagePadding),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            WicktCard {
                Text("Backup", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                if (!connected) {
                    Text("Connect a Google account once. After that, matches, teams and settings back up to your Google Drive by themselves.")
                    WideButton("Connect Google account", enabled = free, onClick = { viewModel.requestConnectAccount()?.let { signIn.launch(it) } })
                } else {
                    Text(viewModel.signedInEmail ?: "Connected")
                    QuietText(lastBackupAt?.let { "Last backed up ${formatRelativeTime(it)}. New changes back up by themselves." } ?: "No backup made yet.")
                    ScopeField("What to back up", backupScope, free) { viewModel.setBackupScope(it) }
                    WideButton("Back up now", enabled = free, onClick = { viewModel.requestBackup()?.let { signIn.launch(it) } })
                }
                if (working != null) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                    Text(working)
                }
                (state as? BackupUiState.Success)?.let { Text(it.message, color = MaterialTheme.cricket.good, fontWeight = FontWeight.Bold) }
                (state as? BackupUiState.Error)?.let { ErrorText(it.message) }
            }
            if (connected) {
                WicktCard {
                    Text("Restore", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text("Brings the backup back to this phone. It replaces what is on this phone now.")
                    ScopeField("What to restore", restoreScope, free) { viewModel.setResyncScope(it) }
                    OutlinedButton(onClick = { ask = BackupQuestion.RESTORE }, enabled = free, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Restore backup") }
                    TextButton(onClick = { viewModel.requestListRevisions() }, enabled = free) { Text("Choose an earlier backup") }
                }
                WicktCard {
                    Text("Google account", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    TextButton(onClick = { ask = BackupQuestion.DISCONNECT }, enabled = free) { Text("Disconnect account") }
                    TextButton(onClick = { ask = BackupQuestion.DELETE }, enabled = free) {
                        Text("Delete backup from Drive", color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        }
    }

    fun close() { ask = BackupQuestion.NONE }
    when (ask) {
        BackupQuestion.NONE -> Unit
        BackupQuestion.RESTORE -> ConfirmDialog(
            "Restore this backup?", "${restoreScope.displayName()} on this phone is replaced by the backup from Google Drive. This can't be undone.",
            confirm = "Restore", danger = true, onDismiss = ::close,
            onConfirm = { close(); viewModel.requestResync()?.let { signIn.launch(it) } }
        )
        BackupQuestion.DELETE -> ConfirmDialog(
            "Delete the backup?", "The backup is deleted from Google Drive for good. The matches on this phone stay.",
            confirm = "Delete", danger = true, onDismiss = ::close,
            onConfirm = { close(); viewModel.requestDeleteBackup()?.let { signIn.launch(it) } }
        )
        BackupQuestion.DISCONNECT -> ConfirmDialog(
            "Disconnect this account?", "Automatic backup stops. The backup stays on Google Drive, and the matches stay on this phone.",
            confirm = "Disconnect", onDismiss = ::close, onConfirm = { close(); viewModel.signOutOfDrive() }
        )
    }
    (state as? BackupUiState.RevisionsAvailable)?.let { s ->
        RevisionPicker(s.revisions, onRestore = { viewModel.restoreFromRevision(it) }, onDismiss = { viewModel.dismissBackupStatus() })
    }
}

/** Earlier versions of the backup, kept by Google Drive: the rescue after an accidental overwrite. */
@Composable
private fun RevisionPicker(revisions: List<BackupRevision>, onRestore: (BackupRevision) -> Unit, onDismiss: () -> Unit) {
    var chosen by remember { mutableStateOf<BackupRevision?>(null) }
    val format = remember { SimpleDateFormat("EEE, dd MMM yyyy, hh:mm a", Locale.getDefault()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Earlier backups") },
        text = {
            LazyColumn(Modifier.heightIn(max = 380.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(revisions, key = { it.id }) { r ->
                    WicktCard(onClick = { chosen = r }) {
                        Text(format.format(Date(r.modifiedTimeMillis)), fontWeight = FontWeight.Bold)
                        QuietText(formatRelativeTime(r.modifiedTimeMillis) + (r.sizeBytes?.let { "  •  ${it / 1024} KB" } ?: ""))
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } }
    )
    chosen?.let { r ->
        ConfirmDialog(
            "Restore this backup?",
            "All matches and teams on this phone are replaced by the backup of ${format.format(Date(r.modifiedTimeMillis))}. This can't be undone.",
            confirm = "Restore", danger = true, onDismiss = { chosen = null }, onConfirm = { chosen = null; onRestore(r) }
        )
    }
}

internal fun BackupDataScope.displayName(): String = when (this) {
    BackupDataScope.SQUAD -> "Teams only"
    BackupDataScope.MATCH -> "Matches only"
    BackupDataScope.BOTH -> "Everything"
}

@Composable
internal fun ScopeField(label: String, selected: BackupDataScope, enabled: Boolean = true, onSelect: (BackupDataScope) -> Unit) {
    ListPickField(
        label, selected.displayName(), BackupDataScope.entries.map { it.displayName() }, enabled = enabled,
        onPick = { name -> BackupDataScope.entries.firstOrNull { it.displayName() == name }?.let(onSelect) }
    )
}

/** Import preview / result / error dialogs for Share Data: shared by Home, Share Data and Match History. */
@Composable
internal fun ShareDataStatusDialogs(state: ShareDataUiState, onConfirmImport: (BackupDataScope) -> Unit, onDismiss: () -> Unit) {
    when (state) {
        is ShareDataUiState.ImportPreview -> {
            var scope by remember(state) {
                mutableStateOf(
                    when {
                        state.matchCount == 0 -> BackupDataScope.SQUAD
                        state.squadCount == 0 -> BackupDataScope.MATCH
                        else -> BackupDataScope.BOTH
                    }
                )
            }
            AlertDialog(
                onDismissRequest = onDismiss,
                title = { Text("Import shared data?") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("In this file: ${state.matchCount} matches, ${state.squadCount} teams, ${state.playerCount} players.")
                        ScopeField("What to import", scope) { scope = it }
                        QuietText("It is added to what is on this phone. Teams with the same name are combined, and matches you already have are skipped.")
                    }
                },
                confirmButton = { Button(onClick = { onConfirmImport(scope) }) { Text("Import") } },
                dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
            )
        }
        is ShareDataUiState.Done -> AlertDialog(
            onDismissRequest = onDismiss, title = { Text("Import complete") }, text = { Text(state.message) },
            confirmButton = { TextButton(onClick = onDismiss) { Text("OK") } }
        )
        is ShareDataUiState.Error -> AlertDialog(
            onDismissRequest = onDismiss, title = { Text("Share data") }, text = { Text(state.message) },
            confirmButton = { TextButton(onClick = onDismiss) { Text("OK") } }
        )
        else -> Unit
    }
}
