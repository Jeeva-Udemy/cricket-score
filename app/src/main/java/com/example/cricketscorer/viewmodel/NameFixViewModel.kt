package com.example.cricketscorer.viewmodel

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.cricketscorer.data.CricketRepository
import com.example.cricketscorer.data.PlayerMergeEntity
import com.example.cricketscorer.data.TeamRole
import com.example.cricketscorer.data.UserProfileStore
import com.example.cricketscorer.stats.NameFixer
import com.example.cricketscorer.stats.PlayerDirectory
import com.example.cricketscorer.sync.AllMatches
import com.example.cricketscorer.sync.MatchPlayersHub
import com.example.cricketscorer.sync.PlayerProfileHub
import com.example.cricketscorer.sync.TeamHub
import com.example.cricketscorer.sync.TeamSyncManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** "Update names in all matches" (Admin only), see [NameFixer]. */
class NameFixViewModel(
    private val repository: CricketRepository,
    private val appContext: Context
) : ViewModel() {

    data class UiState(
        val loading: Boolean = true,
        val allowed: Boolean = true,
        val items: List<NameFixer.Item> = emptyList(),
        /** Ids of the ticked items. Nothing is ticked at first: an update can't be undone. */
        val on: Set<String> = emptySet(),
        /** Matches the last run couldn't reach. */
        val pending: Int = 0,
        val sameNames: List<NameFixer.SameName> = emptyList(),
        /** Non-null while writing: "3 of 12". */
        val progress: String? = null,
        val linking: Boolean = false,
        val message: String? = null
    ) {
        val chosen: List<NameFixer.Item> get() = selectable.filter { it.id in on }
        /** Items with a problem can't be ticked. */
        val selectable: List<NameFixer.Item> get() = items.filter { it.problem == null }
        val busy: Boolean get() = progress != null || linking
    }

    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()
    private val manager = TeamSyncManager(repository, appContext)

    init { load(fetch = true) }

    private fun load(fetch: Boolean) {
        viewModelScope.launch {
            if (manager.effectiveRole() != TeamRole.ADMIN) {
                _state.value = UiState(loading = false, allowed = false)
                return@launch
            }
            // The other phones' matches first: the list must be complete.
            val note = if (fetch) runCatching { manager.refreshEverything(force = false) }.getOrNull() else null
            val snapshot = AllMatches.snapshot(repository, appContext)
            val saved = MatchPlayersHub.cached()
            val profiles = PlayerProfileHub.all()
            val (items, same) = withContext(Dispatchers.Default) {
                val picks = snapshot.matches.mapNotNull { m ->
                    saved[TeamHub.matchKey(m.createdAt, m.teamAName, m.teamBName)]?.let { m.matchId to it }
                }.toMap()
                NameFixer.plan(snapshot, picks, System.currentTimeMillis()) to
                    NameFixer.sameNames(PlayerDirectory.build(snapshot, profiles))
            }
            _state.value = _state.value.copy(
                loading = false, items = items, sameNames = same,
                pending = UserProfileStore.pendingNameFixes(appContext).size, message = note ?: _state.value.message
            )
        }
    }

    fun toggle(item: NameFixer.Item) {
        val on = _state.value.on
        _state.value = _state.value.copy(on = if (item.id in on) on - item.id else on + item.id)
    }

    fun selectAll() { _state.value = _state.value.copy(on = _state.value.selectable.map { it.id }.toSet()) }
    fun deselectAll() { _state.value = _state.value.copy(on = emptySet()) }

    fun update() {
        val s = _state.value
        if (s.busy || (s.chosen.isEmpty() && s.pending == 0)) return
        _state.value = s.copy(progress = "Starting…")
        viewModelScope.launch {
            val r = manager.updateNames(s.chosen) { done, of -> _state.value = _state.value.copy(progress = "$done of $of matches") }
            _state.value = _state.value.copy(
                progress = null,
                // Nothing reached the cloud: keep the ticks for another try.
                on = if (r.error != null && r.updated == 0) _state.value.on else emptySet(),
                message = when {
                    r.error != null && r.updated == 0 -> describeCloudError(r.error)
                    r.left > 0 || r.error != null -> "${r.updated} matches updated. The rest couldn't be reached: tap Update again when you're online."
                    else -> "Names updated in ${r.updated} ${if (r.updated == 1) "match" else "matches"}."
                }
            )
            load(fetch = false)
        }
    }

    /** One person who also played for another team: everything counts for [NameFixer.SameName.home]. */
    fun combine(same: NameFixer.SameName) {
        if (_state.value.busy) return
        _state.value = _state.value.copy(linking = true)
        viewModelScope.launch {
            manager.linkPlayers(
                listOf(PlayerMergeEntity(fromName = same.other.name, fromTeam = same.other.team, toName = same.home.name, toTeam = same.home.team))
            )
            val sent = manager.syncMergesNow()
            _state.value = _state.value.copy(
                linking = false,
                message = "${same.home.name}'s matches for ${same.other.team} now count for the player of ${same.home.team}." +
                    if (sent) "" else " Other phones get it when you're online."
            )
            load(fetch = false)
        }
    }

    fun clearMessage() { _state.value = _state.value.copy(message = null) }
}
