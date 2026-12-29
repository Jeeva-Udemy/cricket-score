package com.example.cricketscorer.viewmodel

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.cricketscorer.data.BackupDataScope
import com.example.cricketscorer.data.CricketRepository
import com.example.cricketscorer.data.TeamRole
import com.example.cricketscorer.data.TestMode
import com.example.cricketscorer.sync.AppData
import com.example.cricketscorer.sync.MatchArchive
import com.example.cricketscorer.sync.MatchDeletion
import com.example.cricketscorer.sync.TeamHub
import com.example.cricketscorer.sync.TeamSyncManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Match History → "All phones" (Admin only): every match entered on any phone. */
class AdminMatchesViewModel(
    private val repository: CricketRepository,
    private val appContext: Context
) : ViewModel() {

    data class UiState(
        val loading: Boolean = true,
        val matches: List<MatchArchive.Entry> = emptyList(),
        val error: String? = null,
        val message: String? = null,
        /** Non-null while saving matches to this phone: "3 of 40". */
        val progress: String? = null,
        val refreshing: Boolean = false
    )

    private val _state = MutableStateFlow(
        // Ready since the app opened, for a phone already known to be an Admin's.
        AppData.archive.value?.takeIf { TestMode.isAdmin(appContext) }?.let { UiState(loading = false, matches = it) } ?: UiState()
    )
    val state: StateFlow<UiState> = _state.asStateFlow()
    private var following = false

    init {
        if (TestMode.isAdmin(appContext)) start()
        viewModelScope.launch {
            if (TeamSyncManager(repository, appContext).effectiveRole() == TeamRole.ADMIN) {
                start()
                collect()
            } else {
                stop()
                _state.value = UiState(loading = false, error = "Only an Admin can see matches from all phones.")
            }
        }
    }

    /** The list is live already; this also reconnects after an error. */
    fun refresh() {
        if (_state.value.refreshing) return
        _state.value = _state.value.copy(refreshing = true)
        viewModelScope.launch {
            withTimeoutOrNull(20_000L) {
                runCatching {
                    val manager = TeamSyncManager(repository, appContext)
                    runCatching { manager.archiveChanged() }
                    if (manager.effectiveRole() == TeamRole.ADMIN) { AppData.followArchive(again = true); start() }
                }
            }
            if (following) collect()
            _state.value = _state.value.copy(refreshing = false)
        }
    }

    /** Matches of phones that still run an older app version; they appear in the list by themselves. */
    private suspend fun collect() {
        withContext(Dispatchers.IO) {
            withTimeoutOrNull(120_000L) { // the first time reads every match in the cloud
                runCatching { TeamSyncManager(repository, appContext).collectFromCloud() }
            }
        }
    }

    private var followJob: Job? = null

    private fun start() {
        if (following) return
        following = true
        AppData.followArchive()
        followJob = viewModelScope.launch {
            launch { AppData.archive.collect { if (it != null) _state.value = _state.value.copy(loading = false, matches = it, error = null) } }
            launch { AppData.archiveError.collect { if (it != null) _state.value = _state.value.copy(loading = false, error = describeCloudError(it)) } }
        }
    }

    private fun stop() {
        followJob?.cancel()
        following = false
    }

    /** Copies [entries] into this phone's own Match History, Player Stats, Rankings and Dashboard. */
    fun saveToThisPhone(entries: List<MatchArchive.Entry>) {
        if (_state.value.progress != null || entries.isEmpty()) return
        viewModelScope.launch {
            var added = 0
            var updated = 0
            var failed = 0
            entries.forEachIndexed { i, entry ->
                _state.value = _state.value.copy(progress = "${i + 1} of ${entries.size}")
                runCatching {
                    MatchArchive.fetch(entry.key)?.let { repository.importSharedSnapshot(it, BackupDataScope.BOTH) }
                }.onSuccess {
                    added += it?.matchesAdded ?: 0
                    updated += it?.matchesUpdated ?: 0
                }.onFailure { failed++ }
            }
            _state.value = _state.value.copy(
                progress = null,
                message = when {
                    failed > 0 -> "Saved ${added + updated}, couldn't download $failed. Check your internet and try again."
                    added + updated == 0 -> "Already on this phone."
                    else -> "${added + updated} match(es) saved to this phone."
                }
            )
        }
    }

    fun delete(entry: MatchArchive.Entry) {
        viewModelScope.launch {
            runCatching {
                // With the match itself its live copy and this phone's own go too.
                val match = runCatching { MatchArchive.fetch(entry.key) }.getOrNull()?.matches?.firstOrNull()
                if (match != null) MatchDeletion.delete(appContext, repository, match)
                else {
                    MatchArchive.delete(entry.key)
                    TeamHub.deleteMatch(entry.key)
                }
            }.onSuccess { _state.value = _state.value.copy(message = "Match deleted.") }
                .onFailure { _state.value = _state.value.copy(message = describeCloudError(it)) }
        }
    }

    fun clearMessage() {
        _state.value = _state.value.copy(message = null)
    }
}

/** PERMISSION_DENIED means the Firestore rules in the Firebase console haven't been updated with
 *  firestore.rules from this project — not a network problem. */
internal fun describeCloudError(e: Throwable): String =
    if (e.message.orEmpty().contains("PERMISSION_DENIED")) {
        "Firebase is blocking this. Publish the rules from firestore.rules in Firebase console → " +
            "Firestore Database → Rules."
    } else {
        "Couldn't reach the cloud. Check your internet connection and try again."
    }
