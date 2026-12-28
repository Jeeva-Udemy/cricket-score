package com.example.cricketscorer.ui

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.ContactsContract
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.cricketscorer.backup.ShareUtils
import com.example.cricketscorer.data.BackupDataScope
import com.example.cricketscorer.data.UserProfileStore
import com.example.cricketscorer.sync.TeamHub
import com.example.cricketscorer.data.TeamRole
import com.example.cricketscorer.viewmodel.HomeViewModel
import com.example.cricketscorer.viewmodel.TeamViewModel
import kotlinx.coroutines.launch

/**
 * My account → Team and shared data: team data, then the members, then sending a file to someone
 * who isn't in the team. Members are added by mobile number; when that number logs in on a phone,
 * the team's matches and teams appear there.
 * Access: Admin everything, Manager adds members and uploads, User reads.
 */
@Composable
fun ShareDataScreen(teamViewModel: TeamViewModel, homeViewModel: HomeViewModel, onNavigateBack: () -> Unit) {
    val state by teamViewModel.state.collectAsState()
    val shareState by homeViewModel.shareState.collectAsState()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }

    var adding by rememberSaveable { mutableStateOf(false) }
    var changing by remember { mutableStateOf<TeamHub.Member?>(null) }
    var removing by remember { mutableStateOf<TeamHub.Member?>(null) }
    var fileScope by rememberSaveable { mutableStateOf(BackupDataScope.BOTH) }
    var search by rememberSaveable { mutableStateOf("") }

    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) homeViewModel.openImportFile(uri)
    }
    LaunchedEffect(state.message, state.error) {
        (state.error ?: state.message)?.let {
            snackbar.showSnackbar(it)
            teamViewModel.clearMessages()
        }
    }

    val role = state.role
    val shown = remember(state.members, search) {
        val q = search.trim()
        state.members.filter { q.isEmpty() || it.name.contains(q, ignoreCase = true) || q in it.mobile }
    }

    Scaffold(snackbarHost = { SnackbarHost(snackbar) }, topBar = { ScreenBar("Team and shared data", onBack = onNavigateBack) }) { padding ->
        LazyColumn(
            Modifier.fillMaxSize().padding(padding), contentPadding = PaddingValues(PagePadding),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // ------------------------------------------------ team data
            item(key = "data") {
                WicktCard {
                    Text("Team data", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    if (role == null) Text(
                        when {
                            state.roleLoading -> "Checking your team…"
                            state.profile.mobile.isBlank() -> "Add your mobile number under My account. Your team's matches appear once an Admin or Manager adds it."
                            else -> "${state.profile.mobile} isn't in the team right now. Check your internet, or ask an Admin or Manager to add it."
                        }
                    ) else {
                        Text(
                            if (role.canPublish) "Your matches and teams go to everyone, and theirs come to this phone, each time the app opens."
                            else "The team's matches and teams come to this phone each time the app opens."
                        )
                        QuietText("Last synced " + (state.lastSync?.let { formatRelativeTime(it) } ?: "never"))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Button(onClick = { teamViewModel.syncNow() }, enabled = !state.busy) { Text("Sync now") }
                            TextButton(onClick = { teamViewModel.syncNow(full = true) }, enabled = !state.busy) { Text("Download all again") }
                            if (state.busy) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                        }
                    }
                }
            }
            // ------------------------------------------------ members
            if (role != null) {
                item(key = "membersTitle") {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text("Members (${state.members.size})", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        if (role.canAddMembers) Button(onClick = { adding = true }, enabled = !state.busy) {
                            Icon(Icons.Default.PersonAdd, contentDescription = null)
                            HGap(6)
                            Text("Add")
                        }
                    }
                }
                if (state.members.size > 8) item(key = "search") {
                    OutlinedTextField(
                        search, { search = it }, placeholder = { Text("Search name or number") }, singleLine = true,
                        leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) }, modifier = Modifier.fillMaxWidth()
                    )
                }
                if (shown.isEmpty()) item(key = "noMembers") { QuietText(if (state.members.isEmpty()) "No members yet." else "Nobody fits that search.") }
                items(shown, key = { "m_${it.mobile}" }) { m ->
                    val admin = role == TeamRole.ADMIN
                    WicktCard(padding = PaddingValues(start = 14.dp, top = 8.dp, bottom = 8.dp, end = 4.dp)) {
                        Row(Modifier.heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Initials(m.name.ifBlank { "?" })
                            Column(Modifier.weight(1f)) {
                                Text(
                                    m.name.ifBlank { m.mobile } + if (m.mobile == state.profile.mobile) " (you)" else "",
                                    fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis
                                )
                                QuietText(m.mobile)
                            }
                            // Roles are only shown to Admins; everyone else just sees names.
                            if (admin) {
                                Tag(m.role.label)
                                MoreMenu(listOf(
                                    MenuAction("Change access") { changing = m },
                                    MenuAction("Remove from team", danger = true) { removing = m }
                                ), description = "Options for ${m.name.ifBlank { m.mobile }}")
                            }
                        }
                    }
                }
            }
            // ------------------------------------------------ as a file
            item(key = "file") {
                WicktCard {
                    Text("Send as a file", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text("For someone who isn't in the team. They open the file with Wickt.")
                    ScopeField("What to send", fileScope) { fileScope = it }
                    WhatsAppButton(modifier = Modifier.fillMaxWidth(), onClick = {
                        scope.launch {
                            val file = homeViewModel.buildShareFile(fileScope) ?: return@launch
                            ShareUtils.shareFile(context, file.first, "application/json", file.second, "Share Wickt data", preferWhatsApp = true)
                        }
                    })
                    OutlinedButton(
                        onClick = { importLauncher.launch(arrayOf("application/json", "application/octet-stream", "text/plain", "*/*")) },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    ) { Text("Import a file") }
                }
            }
        }
    }

    ShareDataStatusDialogs(state = shareState, onConfirmImport = { homeViewModel.confirmImport(it) }, onDismiss = { homeViewModel.dismissShareState() })
    if (adding) AddMemberDialog(state.role?.assignableRoles.orEmpty(), onDismiss = { adding = false }) { mobile, name, r ->
        teamViewModel.addMember(mobile, name, r)
        adding = false
    }
    changing?.let { m ->
        AlertDialog(
            onDismissRequest = { changing = null },
            title = { Text("Access for ${m.name.ifBlank { m.mobile }}") },
            text = {
                Column {
                    TeamRole.entries.forEach { r ->
                        ChoiceRow(r.label, m.role == r, detail = r.explained(), onClick = { changing = null; if (r != m.role) teamViewModel.changeRole(m, r) })
                    }
                }
            },
            confirmButton = { TextButton(onClick = { changing = null }) { Text("Cancel") } }
        )
    }
    removing?.let { m ->
        ConfirmDialog(
            "Remove ${m.name.ifBlank { m.mobile }}?", "They get no more team data. What is already on their phone stays there.",
            confirm = "Remove", danger = true, onDismiss = { removing = null },
            onConfirm = { teamViewModel.removeMember(m); removing = null }
        )
    }
}

private fun TeamRole.explained(): String = when (this) {
    TeamRole.ADMIN -> "Can do everything"
    TeamRole.MANAGER -> "Adds members and uploads matches"
    TeamRole.USER -> "Sees the team's matches"
}

/** Picks one phone number from Contacts. Uses the system picker, so no READ_CONTACTS
 *  permission is needed — the app only ever sees the one number the user picks. */
private class PickPhoneContact : ActivityResultContract<Unit, Uri?>() {
    override fun createIntent(context: Context, input: Unit): Intent =
        Intent(Intent.ACTION_PICK).setType(ContactsContract.CommonDataKinds.Phone.CONTENT_TYPE)

    override fun parseResult(resultCode: Int, intent: Intent?): Uri? =
        if (resultCode == Activity.RESULT_OK) intent?.data else null
}

private fun readPickedContact(context: Context, uri: Uri): Pair<String, String>? = runCatching {
    context.contentResolver.query(
        uri,
        arrayOf(ContactsContract.CommonDataKinds.Phone.NUMBER, ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME),
        null, null, null
    )?.use { c ->
        if (!c.moveToFirst()) null else (c.getString(0) ?: "") to (c.getString(1) ?: "")
    }
}.getOrNull()

@Composable
private fun AddMemberDialog(roles: List<TeamRole>, onDismiss: () -> Unit, onAdd: (mobile: String, name: String, role: TeamRole) -> Unit) {
    val context = LocalContext.current
    var mobile by rememberSaveable { mutableStateOf("") }
    var name by rememberSaveable { mutableStateOf("") }
    var role by rememberSaveable { mutableStateOf(if (TeamRole.USER in roles) TeamRole.USER else roles.firstOrNull()) }
    val contacts = rememberLauncherForActivityResult(PickPhoneContact()) { uri ->
        if (uri != null) readPickedContact(context, uri)?.let { (number, displayName) ->
            mobile = number
            if (name.isBlank()) name = displayName
        }
    }
    val wrong = mobile.isNotBlank() && !UserProfileStore.isValidMobile(mobile)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add team member") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { contacts.launch(Unit) }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Pick from contacts") }
                OutlinedTextField(
                    value = mobile, onValueChange = { mobile = it }, label = { Text("Mobile number") }, singleLine = true, isError = wrong,
                    supportingText = if (wrong) ({ Text("Enter a 10-digit mobile number") }) else null,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone), modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = name, onValueChange = { name = capitalizeFirstLetter(it) }, label = { Text("Name (optional)") },
                    singleLine = true, modifier = Modifier.fillMaxWidth()
                )
                roles.forEach { r -> ChoiceRow(r.label, role == r, onClick = { role = r }, detail = r.explained()) }
            }
        },
        confirmButton = {
            Button(onClick = { role?.let { onAdd(mobile, name, it) } }, enabled = UserProfileStore.isValidMobile(mobile) && role != null) { Text("Add") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

/** The login details again: all three stay mandatory. Closes on a tap outside unless something was typed. */
@Composable
internal fun ProfileDialog(
    title: String,
    initial: UserProfileStore.Profile,
    onDismiss: () -> Unit,
    onSave: (name: String, mobile: String, email: String) -> Unit
) {
    var form by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = { if (form == initial) onDismiss() },
        title = { Text(title) },
        text = { Column(Modifier.verticalScroll(rememberScrollState())) { UserDetailsForm(form = form, onChange = { form = it }) } },
        confirmButton = {
            Button(onClick = { onSave(form.name, form.mobile, form.email) }, enabled = userDetailsValid(form, emailNeeded = initial.email.isNotBlank())) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}
