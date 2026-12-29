package com.example.cricketscorer.viewmodel

import kotlinx.coroutines.withContext
import kotlinx.coroutines.Job
import kotlinx.coroutines.Dispatchers
import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.cricketscorer.data.CricketRepository
import com.example.cricketscorer.data.MatchEntity
import com.example.cricketscorer.stats.OverallDashboardCalculator
import com.example.cricketscorer.sync.AppData
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Backs the Home "Dashboard" screen: team and player numbers across every match ("All
 * matches", from all phones — see [AppData]), or — picked from the day selector — only the matches played on one day.
 */
class OverallDashboardViewModel(
    private val repository: CricketRepository,
    private val appContext: Context
) : ViewModel() {

    /** One selectable day: [key] is yyyy-MM-dd (local time), [label] e.g. "Sat, 08 Nov 2026". */
    data class DayOption(val key: String, val label: String, val matches: Int)

    private val _data = MutableStateFlow(AppData.stats.value?.dashboard ?: OverallDashboardCalculator.DashboardData.EMPTY)
    val data: StateFlow<OverallDashboardCalculator.DashboardData> = _data.asStateFlow()

    private val _loading = MutableStateFlow(AppData.stats.value == null)
    val loading: StateFlow<Boolean> = _loading.asStateFlow()

    private val _days = MutableStateFlow(AppData.stats.value?.let { daysOf(it.snapshot.matches) }.orEmpty())
    val days: StateFlow<List<DayOption>> = _days.asStateFlow()

    /** Null = all matches. */
    private val _selectedDay = MutableStateFlow<String?>(null)
    val selectedDay: StateFlow<String?> = _selectedDay.asStateFlow()

    private val _refreshing = MutableStateFlow(false)
    val refreshing: StateFlow<Boolean> = _refreshing.asStateFlow()

    /** Set when the other phones' matches couldn't be fetched — the numbers are then incomplete. */
    private val _cloudNote = MutableStateFlow<String?>(null)
    val cloudNote: StateFlow<String?> = _cloudNote.asStateFlow()

    /** Pull down to refresh; also run quietly ([force] = false) when the screen opens. */
    fun refresh(force: Boolean = true) {
        if (_refreshing.value) return
        _refreshing.value = force
        if (!force) AppData.touch()
        viewModelScope.launch {
            _cloudNote.value = AppData.update(force)
            _refreshing.value = false
        }
    }

    init {
        refresh(force = false)
        viewModelScope.launch { AppData.stats.collect { recompute() } }
    }

    private var computeJob: Job? = null

    fun selectDay(dayKey: String?) {
        _selectedDay.value = dayKey
        computeJob?.cancel()
        computeJob = viewModelScope.launch { recompute() }
    }

    private fun daysOf(matches: List<MatchEntity>): List<DayOption> {
        val keyFmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        val labelFmt = SimpleDateFormat("EEE, dd MMM yyyy", Locale.getDefault())
        return matches.groupBy { keyFmt.format(Date(it.createdAt)) }.entries.sortedByDescending { it.key }
            .map { (k, list) -> DayOption(k, labelFmt.format(Date(list.first().createdAt)), list.size) }
    }

    private class Result(
        val days: List<DayOption>, val day: String?, val data: OverallDashboardCalculator.DashboardData
    )

    /** Adds everything up off the main thread, so the page keeps scrolling meanwhile. */
    private suspend fun recompute() {
        val all = AppData.stats.value ?: return
        val snap = all.snapshot
        val wantedDay = _selectedDay.value
        val result = withContext(Dispatchers.Default) {
            val keyFmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
            val byDay = snap.matches.groupBy { keyFmt.format(Date(it.createdAt)) }
            val days = daysOf(snap.matches)

            // A day that no longer has any match (e.g. all deleted) falls back to "All matches".
            val day = wantedDay?.takeIf { it in byDay }
            if (day == null) return@withContext Result(days, null, all.dashboard)
            val matches = byDay[day].orEmpty()
            val ids = matches.map { it.matchId }.toSet()
            val innings = snap.innings.filter { it.matchId in ids }
            val inningsIds = innings.map { it.inningsId }.toSet()
            val balls = snap.ballEvents.filter { it.inningsId in inningsIds }
            Result(days, day, OverallDashboardCalculator.compute(matches, innings, balls, snap.playerMerges, snap.lineups))
        }
        // Another day was picked while this was being worked out: that run shows its own numbers.
        if (_selectedDay.value != wantedDay) return
        _days.value = result.days
        _selectedDay.value = result.day
        _data.value = result.data
        _loading.value = false
    }
}
