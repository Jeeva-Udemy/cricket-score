package com.example.cricketscorer.viewmodel

import androidx.lifecycle.ViewModel
import com.example.cricketscorer.sync.CloudSync
import com.google.firebase.firestore.ListenerRegistration
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class LiveMatchesUiState(
    val loading: Boolean = true,
    val matches: List<CloudSync.LiveMatchSummary> = emptyList(),
    val error: String? = null
)

/** Backs the "Live Match" tab: every match being scored right now, on any phone. */
class LiveMatchesViewModel : ViewModel() {

    private val _state = MutableStateFlow(LiveMatchesUiState())
    val state: StateFlow<LiveMatchesUiState> = _state.asStateFlow()

    private var listeners: List<ListenerRegistration> = emptyList()
    private var real: List<CloudSync.LiveMatchSummary> = emptyList()
    private var tests: List<CloudSync.LiveMatchSummary> = emptyList()

    private fun show() {
        _state.value = LiveMatchesUiState(loading = false, matches = (real + tests).sortedByDescending { it.updatedAtMs })
    }

    /** [withTests]: also the test matches, for Admins. */
    fun start(withTests: Boolean = false) {
        stop()
        tests = emptyList()
        _state.value = _state.value.copy(loading = true, error = null)
        val live = runCatching {
            CloudSync.listenLiveMatches(
                onUpdate = { real = it; show() },
                onError = { _state.value = _state.value.copy(loading = false, error = it) }
            )
        }.getOrElse {
            _state.value = LiveMatchesUiState(loading = false, error = "Live matches unavailable")
            null
        }
        // Test matches that can't be loaded must not hide the real ones.
        val test = if (!withTests) null else runCatching {
            CloudSync.listenLiveMatches(onUpdate = { tests = it; show() }, onError = {}, test = true)
        }.getOrNull()
        listeners = listOfNotNull(live, test)
    }

    /** Home listens only while it is on screen, to save battery and data. */
    fun stop() {
        listeners.forEach { it.remove() }
        listeners = emptyList()
    }

    override fun onCleared() {
        stop()
        super.onCleared()
    }
}
