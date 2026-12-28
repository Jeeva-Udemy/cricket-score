package com.example.cricketscorer.viewmodel

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.cricketscorer.data.BackupDataScope
import com.example.cricketscorer.data.CricketRepository
import com.example.cricketscorer.data.TeamRole
import com.example.cricketscorer.sync.MatchArchive
import com.example.cricketscorer.sync.TeamHub
import com.example.cricketscorer.sync.TeamSyncManager
import com.google.firebase.firestore.ListenerRegistration
import kotlinx.coroutines.Dispatchers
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

    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()
    private var listener: ListenerRegistration? = null

    init {
        viewModelScope.launch {
            if (TeamSyncManager(repository, appContext).effectiveRole() == TeamRole.ADMIN) {
                start()
                collect()
            } else _state.value = UiState(loading = false, error = "Only an Admin can see matches from all phones.")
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
                    if (manager.effectiveRole() == TeamRole.ADMIN) start()
                }
            }
            if (listener != null) collect()
            _state.value = _state.value.copy(refreshing = false)
        }
    }

    /** Matches of phones that still run an older app version; they appear in the list by themselves. */
    private suspend fun collect() {
        _state.value = _state.value.copy(refreshing = true)
        withContext(Dispatchers.IO) {
            withTimeoutOrNull(120_000L) { // the first time reads every match in the cloud
                runCatching { TeamSyncManager(repository, appContext).collectFromCloud() }
            }
        }
        _state.value = _state.value.copy(refreshing = false)
    }

    private fun start() {
        listener?.remove()
        listener = runCatching {
            MatchArchive.listen(
                onUpdate = { _state.value = _state.value.copy(loading = false, matches = it, error = null) },
                onError = { _state.value = _state.value.copy(loading = false, error = describeCloudError(it)) }
            )
        }.getOrNull()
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
                MatchArchive.delete(entry.key)
                TeamHub.deleteMatch(entry.key)
            }.onSuccess { _state.value = _state.value.copy(message = "Match deleted.") }
                .onFailure { _state.value = _state.value.copy(message = describeCloudError(it)) }
        }
    }

    fun clearMessage() {
        _state.value = _state.value.copy(message = null)
    }

    override fun onCleared() {
        listener?.remove()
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
