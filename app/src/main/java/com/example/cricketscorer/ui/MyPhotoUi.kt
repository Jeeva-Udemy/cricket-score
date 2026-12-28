package com.example.cricketscorer.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.example.cricketscorer.backup.PhotoUtils
import com.example.cricketscorer.data.PlayerProfile
import com.example.cricketscorer.data.UserProfileStore
import com.example.cricketscorer.sync.PlayerProfileHub
import com.example.cricketscorer.viewmodel.PlayerProfilesViewModel
import com.example.cricketscorer.viewmodel.describeCloudError
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * My account: add or change the picture of whoever uses this phone. The picture belongs to their
 * player profile, so the first time they say which player they are.
 */
@Composable
internal fun MyPhotoButtons(mine: PlayerProfile?, profiles: @Composable () -> PlayerProfilesViewModel, onMessage: (String) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var choosing by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    // The profile the next picture is for.
    var target by remember { mutableStateOf<PlayerProfile?>(null) }

    fun save(profile: PlayerProfile, photo: PlayerProfileHub.PhotoChange, done: String) {
        saving = true
        scope.launch {
            val me = UserProfileStore.get(context)
            // Offline, Firestore keeps the change and sends it later, but never "finishes".
            val result = withTimeoutOrNull(20_000L) {
                runCatching { PlayerProfileHub.saveMine(profile.copy(ownerMobile = me.mobile, updatedBy = me.name), photo) }
            }
            saving = false
            onMessage(
                when {
                    result == null -> "Saved on this phone. It will upload when you're online."
                    result.isSuccess -> done
                    else -> describeCloudError(result.exceptionOrNull()!!)
                }
            )
        }
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        val profile = target ?: mine
        if (uri != null && profile != null) scope.launch {
            saving = true
            val photo = withContext(Dispatchers.IO) { runCatching { PhotoUtils.prepareProfilePhoto(context, uri) }.getOrNull() }
            if (photo == null) {
                saving = false
                onMessage("That picture couldn't be opened. Try another one.")
            } else save(profile, photo, "Your photo is saved.")
        }
    }
    fun pickFor(profile: PlayerProfile) {
        target = profile
        picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
    }

    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        OutlinedButton(
            onClick = { if (mine != null) pickFor(mine) else choosing = true }, enabled = !saving,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
        ) { Text(if (saving) "Saving…" else if (mine?.thumbnail.isNullOrBlank()) "Add my photo" else "Change my photo") }
        if (mine != null) TextButton(onClick = { choosing = true }, enabled = !saving, modifier = Modifier.fillMaxWidth()) {
            Text("You are ${mine.name}" + (if (mine.team.isBlank()) "" else " (${mine.team})") + ". Not you?")
        }
    }

    if (choosing) {
        val viewModel = profiles()
        val state by viewModel.state.collectAsState()
        val myMobile = remember { UserProfileStore.get(context).mobile }
        val players = remember(state.players) { state.players.associateBy { if (it.team.isBlank()) it.name else "${it.name} (${it.team})" } }
        PlayerPickDialog(
            title = "Which player are you?",
            subtitle = if (state.loading) "Loading the players…" else "Your photo is saved with this player.",
            names = players.keys.toList(),
            blocked = players.filterValues { p ->
                val owner = p.profile?.ownerMobile.orEmpty()
                owner.isNotBlank() && owner != myMobile && !state.canManage
            }.mapValues { "Used by another number" },
            onPick = { label ->
                choosing = false
                val player = players[label]
                val profile = player?.profile ?: PlayerProfile(name = player?.name ?: label, team = player?.team.orEmpty())
                // Has a photo already: just say it is theirs. Otherwise pick one now.
                if (profile.thumbnail.isNotBlank()) save(profile, PlayerProfileHub.PhotoChange.Keep, "This is your profile now.")
                else pickFor(profile)
            },
            onDismiss = { choosing = false }
        )
    }
}
