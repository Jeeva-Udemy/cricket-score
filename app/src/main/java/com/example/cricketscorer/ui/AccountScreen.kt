package com.example.cricketscorer.ui

import com.example.cricketscorer.viewmodel.PlayerProfilesViewModel
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.example.cricketscorer.BuildConfig
import com.example.cricketscorer.data.TeamRole
import com.example.cricketscorer.sync.AppUpdate
import com.example.cricketscorer.ui.theme.ThemeMode
import com.example.cricketscorer.ui.theme.ThemeStore
import com.example.cricketscorer.viewmodel.TeamViewModel

/** Who is logged in on this phone, and everything about the app itself. */
@Composable
fun AccountScreen(
    viewModel: TeamViewModel,
    onNavigateBack: () -> Unit,
    onOpenPlayerProfiles: () -> Unit,
    onOpenShareData: () -> Unit,
    onOpenBackup: () -> Unit,
    onLogout: () -> Unit,
    profiles: @Composable () -> PlayerProfilesViewModel
) {
    val state by viewModel.state.collectAsState()
    val context = LocalContext.current
    val snackbar = remember { SnackbarHostState() }
    val myProfile = rememberMyProfile()
    var photoMessage by remember { mutableStateOf<String?>(null) }
    var showPhoto by remember { mutableStateOf(false) }
    var editing by rememberSaveable { mutableStateOf(false) }
    var confirmLogout by rememberSaveable { mutableStateOf(false) }
    var adminLogin by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(photoMessage) {
        photoMessage?.let {
            snackbar.showSnackbar(it)
            photoMessage = null
        }
    }
    LaunchedEffect(state.message, state.error) {
        (state.error ?: state.message)?.let {
            snackbar.showSnackbar(it)
            viewModel.clearMessages()
        }
    }

    Scaffold(snackbarHost = { SnackbarHost(snackbar) }, topBar = { ScreenBar("My account", onBack = onNavigateBack) }) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(PagePadding),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            WicktCard {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    val hasPhoto = !myProfile?.thumbnail.isNullOrBlank()
                    PlayerPhoto(myProfile?.thumbnail, state.profile.name.ifBlank { "?" }, 64.dp, onClick = if (hasPhoto) ({ showPhoto = true }) else null)
                    Column(Modifier.weight(1f)) {
                        Text(state.profile.name, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                        QuietText(state.profile.mobile.ifBlank { "Mobile number not set" })
                        QuietText(state.profile.email.ifBlank { "Email not set" })
                    }
                    // Roles are only shown to Admins.
                    if (state.role == TeamRole.ADMIN) Tag("Admin")
                }
                MyPhotoButtons(myProfile, profiles) { photoMessage = it }
                OutlinedButton(onClick = { editing = true }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Edit login details") }
            }
            WicktCard(padding = PaddingValues(vertical = 4.dp)) {
                LinkRow("Team and shared data", "Members, sync, send as a file", onOpenShareData)
                Line()
                LinkRow("Backup and restore", "Google Drive", onOpenBackup)
                Line()
                LinkRow("Player profiles", "Photos and details", onOpenPlayerProfiles)
            }
            VersionCard()
            WicktCard {
                Text("Appearance", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                ThemeMode.entries.forEach { m -> ChoiceRow(m.label, ThemeStore.mode == m, onClick = { ThemeStore.set(context, m) }) }
            }
            OutlinedButton(
                onClick = { confirmLogout = true }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error)
            ) { Text("Log out") }
            if (state.isRootAdmin) TextButton(onClick = { viewModel.adminLogout() }, modifier = Modifier.fillMaxWidth()) { Text("Leave Admin mode") }
            else if (state.role != TeamRole.ADMIN) TextButton(onClick = { adminLogin = true }, modifier = Modifier.fillMaxWidth()) { Text("Admin login") }
        }
    }

    if (editing) ProfileDialog("Login details", state.profile, onDismiss = { editing = false }) { n, m, e ->
        viewModel.saveProfile(n, m, e)
        editing = false
    }
    myProfile?.let { if (showPhoto) ProfilePhotoDialog(it) { showPhoto = false } }
    if (adminLogin) AdminLoginDialog(onLogin = { u, p -> if (viewModel.adminLogin(u, p)) adminLogin = false }, onDismiss = { adminLogin = false })
    if (confirmLogout) ConfirmDialog(
        "Log out?", "To log in again, choose Existing User and enter your mobile number. The matches and teams on this phone stay here.",
        confirm = "Log out", danger = true, onDismiss = { confirmLogout = false },
        onConfirm = { confirmLogout = false; viewModel.logout(); onLogout() }
    )
}

/** The installed version against the one the web page offers. */
@Composable
private fun VersionCard() {
    val context = LocalContext.current
    val offered by AppUpdate.offered.collectAsState()
    LaunchedEffect(Unit) { AppUpdate.check() }
    WicktCard {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(1f)) {
                Text("App version ${BuildConfig.VERSION_NAME}", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                offered?.let {
                    QuietText(
                        when {
                            AppUpdate.isNewer(it) -> "Version ${it.versionName} is ready"
                            it.versionCode == BuildConfig.VERSION_CODE -> "You have the newest version"
                            else -> "Newer than the one on the web page (${it.versionName})"
                        }
                    )
                }
            }
            offered?.takeIf { AppUpdate.isNewer(it) }?.let { Button(onClick = { openUpdate(context, it.url) }) { Text("Update") } }
        }
    }
}

@Composable
private fun Line() = HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.outlineVariant)

@Composable
private fun LinkRow(title: String, detail: String, onClick: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().clickable(onClick = onClick).heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.Center
    ) {
        Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
        QuietText(detail)
    }
}

@Composable
private fun AdminLoginDialog(onLogin: (String, String) -> Unit, onDismiss: () -> Unit) {
    var user by rememberSaveable { mutableStateOf("") }
    // Not saved across a rotation: a password should not be written anywhere.
    var pass by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Admin login") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(user, { user = it }, label = { Text("Username") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(
                    pass, { pass = it }, label = { Text("Password") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                    visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password)
                )
            }
        },
        confirmButton = { Button(onClick = { onLogin(user, pass) }, enabled = user.isNotBlank() && pass.isNotBlank()) { Text("Log in") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}
