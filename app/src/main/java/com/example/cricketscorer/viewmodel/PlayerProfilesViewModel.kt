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
import com.example.cricketscorer.data.BackupDataScope
import com.example.cricketscorer.data.PlayerMergeEntity
import com.example.cricketscorer.data.RecentPlayersStore
import com.example.cricketscorer.stats.NameFixer
import com.example.cricketscorer.stats.PlayerDirectory
import com.example.cricketscorer.stats.NameCase
import com.example.cricketscorer.stats.PlayerIdentity
import com.example.cricketscorer.stats.PlayerMatchLog
import com.example.cricketscorer.stats.RemovedPlayers
import com.example.cricketscorer.data.TestMode
import com.example.cricketscorer.sync.AppData
import com.example.cricketscorer.sync.PlayerProfileHub
import com.example.cricketscorer.sync.TeamSyncManager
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
        val matchLog: List<PlayerMatchLog.Entry> = emptyList(),
        /** The new name belongs to this other player already: ask whether they are one person. */
        val sameAs: PlayerDirectory.Player? = null,
        val deleting: Boolean = false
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

    private val _state = MutableStateFlow(
        UiState(
            // Ready since the app opened; only the very first time there is something to wait for.
            loading = AppData.directory.value == null, players = AppData.directory.value.orEmpty(),
            role = if (TestMode.isAdmin(appContext)) TeamRole.ADMIN else UserProfileStore.cachedRole(appContext),
            myMobile = UserProfileStore.get(appContext).mobile
        )
    )
    val state: StateFlow<UiState> = _state.asStateFlow()

    private val profiles: List<PlayerProfile> get() = AppData.profiles.value.orEmpty()
    private val local: BackupSnapshot? get() = AppData.stats.value?.snapshot
    private var pendingOpen: Pair<String, String>? = null
    private val manager = TeamSyncManager(repository, appContext)

    /** Whose page the form was opened from. A new name or team in the form renames this player. */
    private var renaming: PlayerDirectory.Player? = null

    init {
        viewModelScope.launch {
            _state.value = _state.value.copy(role = TeamSyncManager(repository, appContext).effectiveRole())
        }
        viewModelScope.launch {
            AppData.directory.collect { if (it != null) show(it) }
        }
        viewModelScope.launch {
            AppData.profilesError.collect { e -> _state.value = _state.value.copy(cloudError = e?.let { describeCloudError(it) }) }
        }
        refresh(force = false)
    }

    /** Pull down to refresh; also run quietly when the page opens. */
    fun refresh(force: Boolean = true) {
        if (_state.value.refreshing) return
        _state.value = _state.value.copy(refreshing = force)
        if (!force) AppData.touch()
        viewModelScope.launch {
            val note = AppData.update(force)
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

    private suspend fun show(players: List<PlayerDirectory.Player>) {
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
        renaming = null
        // A User can only add themselves; Admin / Manager start with an empty form.
        _state.value = s.copy(
            editing = if (s.canManage) PlayerProfile() else PlayerProfile(name = me.name, ownerMobile = me.mobile)
        )
    }

    fun startEdit(player: PlayerDirectory.Player) {
        val s = _state.value
        if (!s.canEdit(player)) return
        renaming = player
        _state.value = s.copy(
            // The name everyone sees; the profile may still carry an older one.
            editing = player.profile?.copy(name = player.name, team = player.team) ?: PlayerProfile(
                name = player.name,
                team = player.team,
                ownerMobile = if (s.canManage) "" else s.myMobile
            )
        )
    }

    fun cancelEdit() {
        renaming = null
        _state.value = _state.value.copy(editing = null, sameAs = null)
    }

    fun cancelSameAs() { _state.value = _state.value.copy(sameAs = null) }

    /** What the player is called in the matches and saved teams: [PlayerDirectory.Player.key] taken apart
     *  when the profile shows another spelling. */
    private fun source(p: PlayerDirectory.Player): Pair<String, String> =
        if (PlayerIdentity.key(p.name, p.team) == p.key) p.name to p.team
        else p.key.substringBeforeLast('|') to p.key.substringAfterLast('|')

    /**
     * Everything saved under [from]'s name counts for [name] ([team]) from now on: matches of all
     * phones, teams, and the web page. Without this, a renamed player shows up twice.
     */
    private suspend fun moveRecords(from: PlayerDirectory.Player, name: String, team: String) {
        val (oldName, oldTeam) = source(from)
        manager.linkPlayers(listOf(PlayerMergeEntity(fromName = oldName, fromTeam = oldTeam, toName = name, toTeam = team)))
        if (PlayerIdentity.keyPart(oldTeam) == PlayerIdentity.keyPart(team)) {
            val before = repository.getFullBackupSnapshot(BackupDataScope.SQUAD)
            repository.applyNames(before, NameFixer.apply(before, listOf(NameFixer.Fix(oldTeam, oldName, name, System.currentTimeMillis()))))
        }
        if (PlayerIdentity.keyPart(oldName) != PlayerIdentity.keyPart(name)) RecentPlayersStore.removeNames(appContext, listOf(oldName))
        RecentPlayersStore.addName(appContext, name)
        manager.syncMergesNow()
    }

    /** Admin / Manager: the open player and [other] are one person. [other]'s name, team and profile stay. */
    fun combineOpenWith(other: PlayerDirectory.Player) {
        val from = _state.value.open ?: return
        if (!_state.value.canManage || other.key == from.key) return
        viewModelScope.launch {
            val profile = from.profile
            if (profile != null && other.profile == null)
                withTimeoutOrNull(20_000L) { runCatching { PlayerProfileHub.rename(profile.id, other.name, other.team) } }
            moveRecords(from, other.name, other.team)
            _state.value = _state.value.copy(message = "${from.name} is combined with ${other.name}.")
            open(other.key)
        }
    }

    /** [newPhoto] = picture picked in this edit; [removePhoto] = delete the current one. [samePerson] =
     *  yes to the question of [UiState.sameAs]. */
    fun save(edited: PlayerProfile, newPhoto: Uri?, removePhoto: Boolean, samePerson: Boolean = false) {
        val s = _state.value
        if (s.saving) return
        val from = renaming
        val profile = edited.copy(
            name = NameCase.of(edited.name),
            // A known player always keeps a team: it says which matches are theirs.
            team = edited.team.trim().ifBlank { from?.team.orEmpty() },
            ownerMobile = if (s.canManage) UserProfileStore.normalizeMobile(edited.ownerMobile) else s.myMobile,
            updatedBy = UserProfileStore.get(appContext).name
        )
        val renamed = from != null && (PlayerIdentity.clean(profile.name) != PlayerIdentity.clean(from.name) ||
            PlayerIdentity.keyPart(profile.team) != PlayerIdentity.keyPart(from.team))
        val meant = PlayerDirectory.keyOf(local, profile.name, profile.team)
        val other = if (from == null || !renamed || meant == from.key) null else s.players.firstOrNull { it.key == meant }
        if (from != null && other != null) {
            when {
                !s.canManage -> _state.value = s.copy(message = "There already is a ${other.name} in ${other.team}. Ask an Admin or Manager to combine you two.")
                !samePerson -> _state.value = s.copy(sameAs = other)
                // Has a profile of their own: that one stays.
                other.profile != null -> { cancelEdit(); combineOpenWith(other) }
            }
            if (!s.canManage || !samePerson || other.profile != null) return
        }
        val key = if (renamed) PlayerIdentity.key(profile.name, profile.team) else meant
        if (from == null && profiles.any { PlayerDirectory.keyOf(local, it.name, it.team) == key }) {
            _state.value = s.copy(message = "${profile.name} (${profile.team.ifBlank { "no team" }}) already has a profile.")
            return
        }
        _state.value = s.copy(saving = true, sameAs = null)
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
            if (from != null && renamed && result?.isFailure != true) moveRecords(from, PlayerIdentity.clean(profile.name), PlayerIdentity.clean(profile.team))
            _state.value = _state.value.copy(
                saving = false,
                editing = if (result?.isFailure == true) _state.value.editing else null,
                message = when {
                    result == null -> "Saved on this phone. It will upload when you're online."
                    result.isSuccess -> "Profile saved."
                    else -> describeCloudError(result.exceptionOrNull()!!)
                }
            )
            if (result?.isFailure != true) {
                renaming = null
                open(key)
            }
        }
    }

    /** Admin only, with or without a profile. See [TeamSyncManager.deletePlayer]. */
    fun deleteOpenPlayer() {
        val player = _state.value.open ?: return
        if (!_state.value.canDelete || _state.value.deleting) return
        _state.value = _state.value.copy(deleting = true)
        viewModelScope.launch {
            val problem = manager.deletePlayer(player)
            val stays = RemovedPlayers.inScorecards(player.stats)
            if (problem == null) {
                AppData.recalculate()
                if (!stays) close()
            }
            _state.value = _state.value.copy(
                deleting = false, openPhoto = if (problem == null) null else _state.value.openPhoto,
                message = when {
                    problem != null -> describeCloudError(problem)
                    stays -> "Profile deleted. ${player.name} is still listed because of the scorecards."
                    else -> "${player.name} is deleted."
                }
            )
        }
    }

    fun clearMessage() {
        _state.value = _state.value.copy(message = null)
    }
}
