package com.example.cricketscorer.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.cricketscorer.stats.LivePicker
import com.example.cricketscorer.sync.CloudSync
import com.example.cricketscorer.sync.MatchArchive
import com.google.firebase.firestore.ListenerRegistration
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ConcurrentHashMap

data class LiveMatchesUiState(
    val loading: Boolean = true,
    val matches: List<CloudSync.LiveMatchSummary> = emptyList(),
    val error: String? = null
)

/** Backs the "Live Match" tab: every match being scored right now, on any phone, each one once
 *  (see [LivePicker]). */
class LiveMatchesViewModel : ViewModel() {

    private val _state = MutableStateFlow(LiveMatchesUiState())
    val state: StateFlow<LiveMatchesUiState> = _state.asStateFlow()

    private var listeners: List<ListenerRegistration> = emptyList()
    private var real: List<CloudSync.LiveMatchSummary> = emptyList()
    private var tests: List<CloudSync.LiveMatchSummary> = emptyList()

    /** What the all-phones history says about the matches in the list; null = no answer yet. */
    private val archived = MutableStateFlow<List<MatchArchive.Status>?>(emptyList())
    private var archiveKeys: Set<String> = emptySet()
    private var archiveListener: ListenerRegistration? = null
    private var showJob: Job? = null

    private fun show() {
        showJob?.cancel()
        showJob = viewModelScope.launch {
            val all = withKeys(real + tests)
            follow(all.filter { !it.isCompleted }.mapNotNull { it.matchKey }.toSet())
            // Waits a moment for the history, so a finished match doesn't show up first. Without
            // internet it goes on without.
            val history = withTimeoutOrNull(4_000L) { archived.first { it != null } }
                ?: emptyList<MatchArchive.Status>().also { archived.value = it }
            val shown = LivePicker.pick(
                all.map { it.toCopy() }, history.filter { !it.deleted }.map { it.toCopy() },
                history.filter { it.deleted }.map { it.key }.toSet()
            )
            val byCode = all.associateBy { it.code }
            _state.value = LiveMatchesUiState(loading = false, matches = shown.mapNotNull { byCode[it] })
        }
    }

    private fun scores(innings: List<CloudSync.LiveInnings>) = innings.map { LivePicker.Score(it.runs, it.wickets, it.overs) }
    private fun CloudSync.LiveMatchSummary.toCopy() =
        LivePicker.Copy(code, matchKey ?: code, deviceId, isCompleted, scores(innings), updatedAtMs)
    private fun MatchArchive.Status.toCopy() = LivePicker.Copy(liveCode, key, deviceId, isCompleted, scores(innings), updatedAtMs)

    /** Entries from older app versions don't say which match they are: looked up in the match itself. */
    private suspend fun withKeys(list: List<CloudSync.LiveMatchSummary>): List<CloudSync.LiveMatchSummary> {
        fun teams(m: CloudSync.LiveMatchSummary) = (m.teamA + "|" + m.teamB).lowercase()
        // A finished entry only matters when the same teams also have one that isn't.
        val playing = list.filter { !it.isCompleted }.map { teams(it) }.toSet()
        return coroutineScope {
            list.map { m ->
                async { if (m.matchKey != null || teams(m) !in playing) m else m.copy(matchKey = lookUp(m)) }
            }.awaitAll()
        }
    }

    private suspend fun lookUp(m: CloudSync.LiveMatchSummary): String? {
        val score = m.innings.sumOf { it.runs + it.wickets }
        knownKeys[m.code]?.let { k ->
            // A shared code moves on to the next match; the code of a one-phone match never does.
            if ('_' in m.code || (score >= k.score && System.currentTimeMillis() - k.at < 2 * 60_000L)) return k.key
        }
        val key = withTimeoutOrNull(6_000L) { runCatching { CloudSync.fetchMatchKey(m.code) }.getOrNull() } ?: return null
        knownKeys[m.code] = Known(key, score, System.currentTimeMillis())
        return key
    }

    private fun follow(keys: Set<String>) {
        if (keys == archiveKeys) return
        archiveKeys = keys
        archiveListener?.remove()
        archiveListener = null
        archived.value = if (keys.isEmpty()) emptyList() else null
        if (keys.isEmpty()) return
        archiveListener = runCatching {
            MatchArchive.listenStatus(
                keys,
                onUpdate = { if (archiveKeys == keys && archived.value != it) { archived.value = it; show() } },
                onError = { if (archiveKeys == keys) archived.value = emptyList() }
            )
        }.getOrElse { archived.value = emptyList(); null }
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
        showJob?.cancel()
        listeners.forEach { it.remove() }
        listeners = emptyList()
        archiveListener?.remove()
        archiveListener = null
        archiveKeys = emptySet()
        archived.value = emptyList()
    }

    override fun onCleared() {
        stop()
        super.onCleared()
    }

    private class Known(val key: String, val score: Int, val at: Long)

    private companion object {
        /** Live code -> its match. Kept while the app runs, so each is looked up once. */
        val knownKeys = ConcurrentHashMap<String, Known>()
    }
}
