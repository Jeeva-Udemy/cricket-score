package com.example.cricketscorer.viewmodel

import kotlinx.coroutines.withContext
import kotlinx.coroutines.Job
import kotlinx.coroutines.Dispatchers
import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.cricketscorer.data.BackupSnapshot
import com.example.cricketscorer.data.CricketRepository
import com.example.cricketscorer.data.PlayerMergeEntity
import com.example.cricketscorer.stats.OverallDashboardCalculator
import com.example.cricketscorer.sync.AllMatches
import com.example.cricketscorer.sync.TeamSyncManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Backs the Home "Dashboard" screen: team and player numbers across every match ("All
 * matches", from all phones — see [AllMatches]), or — picked from the day selector — only the matches played on one day.
 */
class OverallDashboardViewModel(
    private val repository: CricketRepository,
    private val appContext: Context
) : ViewModel() {

    /** One selectable day: [key] is yyyy-MM-dd (local time), [label] e.g. "Sat, 08 Nov 2026". */
    data class DayOption(val key: String, val label: String, val matches: Int)

    private val _data = MutableStateFlow(OverallDashboardCalculator.DashboardData.EMPTY)
    val data: StateFlow<OverallDashboardCalculator.DashboardData> = _data.asStateFlow()

    private val _loading = MutableStateFlow(true)
    val loading: StateFlow<Boolean> = _loading.asStateFlow()

    private val _days = MutableStateFlow<List<DayOption>>(emptyList())
    val days: StateFlow<List<DayOption>> = _days.asStateFlow()

    /** Null = all matches. */
    private val _selectedDay = MutableStateFlow<String?>(null)
    val selectedDay: StateFlow<String?> = _selectedDay.asStateFlow()

    private var snapshot: BackupSnapshot? = null
    private var merges: List<PlayerMergeEntity> = emptyList()

    private val _refreshing = MutableStateFlow(false)
    val refreshing: StateFlow<Boolean> = _refreshing.asStateFlow()

    /** Set when the other phones' matches couldn't be fetched — the numbers are then incomplete. */
    private val _cloudNote = MutableStateFlow<String?>(null)
    val cloudNote: StateFlow<String?> = _cloudNote.asStateFlow()

    /** Pull down to refresh; also run quietly ([force] = false) when the screen opens. */
    fun refresh(force: Boolean = true) {
        if (_refreshing.value) return
        _refreshing.value = true
        viewModelScope.launch {
            _cloudNote.value = runCatching { TeamSyncManager(repository, appContext).refreshEverything(force) }.getOrNull()
            reload()
            _refreshing.value = false
        }
    }

    init {
        refresh(force = false)
        // Re-aggregate whenever matches change (new match, match completed, delete) or the
        // player merges change.
        viewModelScope.launch {
            repository.observeAllMatches().collect { reload() }
        }
        viewModelScope.launch {
            repository.observePlayerMerges().collect { reload() }
        }
    }

    private var computeJob: Job? = null

    fun selectDay(dayKey: String?) {
        _selectedDay.value = dayKey
        computeJob?.cancel()
        computeJob = viewModelScope.launch { recompute() }
    }

    private suspend fun reload() {
        snapshot = AllMatches.snapshot(repository, appContext)
        merges = repository.getPlayerMerges()
        recompute()
    }

    private class Result(
        val days: List<DayOption>, val day: String?, val data: OverallDashboardCalculator.DashboardData
    )

    /** Adds everything up off the main thread, so the page keeps scrolling meanwhile. */
    private suspend fun recompute() {
        val snap = snapshot ?: return
        val wantedDay = _selectedDay.value
        val mergeRows = merges
        val result = withContext(Dispatchers.Default) {
            val keyFmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
            val labelFmt = SimpleDateFormat("EEE, dd MMM yyyy", Locale.getDefault())
            val byDay = snap.matches.groupBy { keyFmt.format(Date(it.createdAt)) }
            val days = byDay.entries
                .sortedByDescending { it.key }
                .map { (k, list) -> DayOption(k, labelFmt.format(Date(list.first().createdAt)), list.size) }

            // A day that no longer has any match (e.g. all deleted) falls back to "All matches".
            val day = wantedDay?.takeIf { it in byDay }
            val matches = if (day == null) snap.matches else byDay[day].orEmpty()
            val ids = matches.map { it.matchId }.toSet()
            val innings = snap.innings.filter { it.matchId in ids }
            val inningsIds = innings.map { it.inningsId }.toSet()
            val balls = snap.ballEvents.filter { it.inningsId in inningsIds }
            Result(days, day, OverallDashboardCalculator.compute(matches, innings, balls, mergeRows, snap.lineups))
        }
        // Another day was picked while this was being worked out: that run shows its own numbers.
        if (_selectedDay.value != wantedDay) return
        _days.value = result.days
        _selectedDay.value = result.day
        _data.value = result.data
        _loading.value = false
    }
}
