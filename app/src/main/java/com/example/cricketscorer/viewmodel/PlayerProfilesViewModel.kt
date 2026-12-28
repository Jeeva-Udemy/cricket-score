package com.example.cricketscorer.viewmodel

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.cricketscorer.backup.PhotoUtils
import com.example.cricketscorer.data.BackupSnapshot
import com.example.cricketscorer.data.CricketRepository
import com.example.cricketscorer.data.PlayerProfile
import com.example.cricketscorer.data.TeamRole
import com.example.cricketscorer.data.UserProfileStore
import com.example.cricketscorer.stats.PlayerDirectory
import com.example.cricketscorer.stats.PlayerMatchLog
import com.example.cricketscorer.sync.AllMatches
import com.example.cricketscorer.sync.PlayerProfileHub
import com.example.cricketscorer.sync.TeamSyncManager
import com.google.firebase.firestore.ListenerRegistration
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Players page: every player of every team with photo, details and career stats.
 *  - Admin: add, edit and delete any profile.
 *  - Manager: add and edit any profile.
 *  - User: add and edit their own profile (the one carrying their login number).
 */
class PlayerProfilesViewModel(
    private val repository: CricketRepository,
    private val appContext: Context
) : ViewModel() {

    data class UiState(
        val loading: Boolean = true,
        val players: List<PlayerDirectory.Player> = emptyList(),
        val role: TeamRole? = null,
        val myMobile: String = "",
        /** Player whose page is open. */
        val openKey: String? = null,
        /** Full photo (Base64) of the open player, once downloaded. */
        val openPhoto: String? = null,
        val editing: PlayerProfile? = null,
        val saving: Boolean = false,
        val cloudError: String? = null,
        val message: String? = null,
        val refreshing: Boolean = false,
        /** The open player's matches, newest first. */
        val matchLog: List<PlayerMatchLog.Entry> = emptyList()
    ) {
        val open: PlayerDirectory.Player? get() = players.firstOrNull { it.key == openKey }
        val canManage: Boolean get() = role == TeamRole.ADMIN || role == TeamRole.MANAGER
        val canDelete: Boolean get() = role == TeamRole.ADMIN
        val mine: PlayerDirectory.Player?
            get() = if (myMobile.isBlank()) null else players.firstOrNull { it.profile?.ownerMobile == myMobile }

        fun canEdit(player: PlayerDirectory.Player): Boolean {
            if (canManage) return true
            if (myMobile.isBlank()) return false
            // Own profile, or no profile yet for this player and none of my own: "this is me".
            return if (player.profile != null) player.profile.ownerMobile == myMobile else mine == null
        }
    }

    private val _state = MutableStateFlow(UiState(myMobile = UserProfileStore.get(appContext).mobile))
    val state: StateFlow<UiState> = _state.asStateFlow()

    private var profiles: List<PlayerProfile> = emptyList()
    private var local: BackupSnapshot? = null
    private var pendingOpen: Pair<String, String>? = null
    private var listener: ListenerRegistration? = null

    init {
        viewModelScope.launch {
            _state.value = _state.value.copy(role = TeamSyncManager(repository, appContext).effectiveRole())
        }
        viewModelScope.launch {
            repository.observePlayerMerges().collect {
                local = AllMatches.snapshot(repository, appContext)
                rebuild()
            }
        }
        refresh(force = false)
        listener = runCatching {
            PlayerProfileHub.listen(
                onUpdate = {
                    profiles = it
                    _state.value = _state.value.copy(cloudError = null)
                    viewModelScope.launch { rebuild() }
                },
                onError = { _state.value = _state.value.copy(cloudError = describeCloudError(it)) }
            )
        }.getOrNull()
    }

    /** Pull down to refresh; also run quietly when the page opens. */
    fun refresh(force: Boolean = true) {
        if (_state.value.refreshing) return
        _state.value = _state.value.copy(refreshing = true)
        viewModelScope.launch {
            val note = runCatching { TeamSyncManager(repository, appContext).refreshEverything(force) }.getOrNull()
            local = AllMatches.snapshot(repository, appContext)
            rebuild()
            _state.value = _state.value.copy(
                refreshing = false,
                message = if (force && note != null) note else _state.value.message
            )
        }
    }

    private suspend fun loadMatchLog(key: String) {
        val snapshot = local ?: return
        val log = withContext(Dispatchers.Default) { PlayerMatchLog.build(snapshot, key) }
        if (_state.value.openKey == key) _state.value = _state.value.copy(matchLog = log)
    }

    private suspend fun rebuild() {
        val snapshot = local ?: return
        val current = profiles
        val players = withContext(Dispatchers.Default) { PlayerDirectory.build(snapshot, current) }
        _state.value = _state.value.copy(loading = false, players = players)
        pendingOpen?.let { (name, team) -> openByName(name, team) }
        _state.value.openKey?.let { loadMatchLog(it) }
    }

    /** Opens the page of a player tapped on Player Stats / Rankings. */
    fun openByName(name: String, team: String) {
        val key = PlayerDirectory.keyOf(local, name, team)
        if (_state.value.players.any { it.key == key }) {
            pendingOpen = null
            open(key)
        } else {
            pendingOpen = name to team // list not loaded yet
        }
    }

    fun open(key: String) {
        val samePlayer = _state.value.openKey == key
        _state.value = _state.value.copy(
            openKey = key, openPhoto = null, matchLog = if (samePlayer) _state.value.matchLog else emptyList()
        )
        viewModelScope.launch { loadMatchLog(key) }
        val profile = _state.value.open?.profile ?: return
        if (profile.thumbnail.isBlank()) return
        viewModelScope.launch {
            val photo = runCatching { PlayerProfileHub.photo(profile.id) }.getOrNull()
            if (_state.value.openKey == key) _state.value = _state.value.copy(openPhoto = photo)
        }
    }

    fun close() {
        _state.value = _state.value.copy(openKey = null, openPhoto = null)
    }

    fun startAdd() {
        val s = _state.value
        val me = UserProfileStore.get(appContext)
        // A User can only add themselves; Admin / Manager start with an empty form.
        _state.value = s.copy(
            editing = if (s.canManage) PlayerProfile() else PlayerProfile(name = me.name, ownerMobile = me.mobile)
        )
    }

    fun startEdit(player: PlayerDirectory.Player) {
        val s = _state.value
        if (!s.canEdit(player)) return
        _state.value = s.copy(
            editing = player.profile ?: PlayerProfile(
                name = player.name,
                team = player.team,
                ownerMobile = if (s.canManage) "" else s.myMobile
            )
        )
    }

    fun cancelEdit() {
        _state.value = _state.value.copy(editing = null)
    }

    /** [newPhoto] = picture picked in this edit; [removePhoto] = delete the current one. */
    fun save(edited: PlayerProfile, newPhoto: Uri?, removePhoto: Boolean) {
        val s = _state.value
        if (s.saving) return
        val profile = edited.copy(
            name = edited.name.trim(),
            team = edited.team.trim(),
            ownerMobile = if (s.canManage) UserProfileStore.normalizeMobile(edited.ownerMobile) else s.myMobile,
            updatedBy = UserProfileStore.get(appContext).name
        )
        val key = PlayerDirectory.keyOf(local, profile.name, profile.team)
        if (profiles.any { it.id != profile.id && PlayerDirectory.keyOf(local, it.name, it.team) == key }) {
            _state.value = s.copy(message = "${profile.name} (${profile.team.ifBlank { "no team" }}) already has a profile.")
            return
        }
        _state.value = s.copy(saving = true)
        viewModelScope.launch {
            val photo = when {
                newPhoto != null -> withContext(Dispatchers.IO) {
                    runCatching { PhotoUtils.prepareProfilePhoto(appContext, newPhoto) }.getOrNull()
                } ?: run {
                    _state.value = _state.value.copy(saving = false, message = "That picture couldn't be opened. Try another one.")
                    return@launch
                }
                removePhoto -> PlayerProfileHub.PhotoChange.Remove
                else -> PlayerProfileHub.PhotoChange.Keep
            }
            // Offline, Firestore keeps the change and uploads it later, but never "finishes":
            // stop waiting after a while instead of spinning forever.
            val result = withTimeoutOrNull(20_000L) { runCatching { PlayerProfileHub.save(profile, photo) } }
            _state.value = _state.value.copy(
                saving = false,
                editing = if (result?.isFailure == true) _state.value.editing else null,
                message = when {
                    result == null -> "Saved on this phone. It will upload when you're online."
                    result.isSuccess -> "Profile saved."
                    else -> describeCloudError(result.exceptionOrNull()!!)
                }
            )
            if (result?.isFailure != true) open(key)
        }
    }

    /** Admin only. Removes the photo and details; matches and stats stay. */
    fun deleteOpenProfile() {
        val profile = _state.value.open?.profile ?: return
        if (!_state.value.canDelete) return
        viewModelScope.launch {
            val result = withTimeoutOrNull(20_000L) { runCatching { PlayerProfileHub.delete(profile.id) } }
            _state.value = _state.value.copy(
                openPhoto = null,
                message = if (result?.isFailure == true) describeCloudError(result.exceptionOrNull()!!) else "Profile deleted."
            )
        }
    }

    fun clearMessage() {
        _state.value = _state.value.copy(message = null)
    }

    override fun onCleared() {
        listener?.remove()
    }
}
