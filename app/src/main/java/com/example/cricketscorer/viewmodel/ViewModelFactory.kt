package com.example.cricketscorer.viewmodel

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import com.example.cricketscorer.data.CricketRepository

class ViewModelFactory(
    private val repository: CricketRepository,
    private val appContext: Context
) : ViewModelProvider.Factory {

    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        return when {
            modelClass.isAssignableFrom(HomeViewModel::class.java) ->
                HomeViewModel(repository, appContext) as T
            modelClass.isAssignableFrom(RoomsViewModel::class.java) ->
                RoomsViewModel(repository, appContext) as T
            modelClass.isAssignableFrom(MatchSetupViewModel::class.java) ->
                MatchSetupViewModel(repository, appContext) as T
            modelClass.isAssignableFrom(ScoringViewModel::class.java) ->
                ScoringViewModel(repository, appContext) as T
            modelClass.isAssignableFrom(SquadViewModel::class.java) ->
                SquadViewModel(repository) as T
            modelClass.isAssignableFrom(PlayerStatsViewModel::class.java) ->
                PlayerStatsViewModel(repository, appContext) as T
            modelClass.isAssignableFrom(MatchDashboardViewModel::class.java) ->
                MatchDashboardViewModel(repository, appContext) as T
            modelClass.isAssignableFrom(OverallDashboardViewModel::class.java) ->
                OverallDashboardViewModel(repository, appContext) as T
            modelClass.isAssignableFrom(LiveMatchesViewModel::class.java) ->
                LiveMatchesViewModel() as T
            modelClass.isAssignableFrom(TeamViewModel::class.java) ->
                TeamViewModel(repository, appContext) as T
            modelClass.isAssignableFrom(LoginViewModel::class.java) ->
                LoginViewModel(repository, appContext) as T
            modelClass.isAssignableFrom(AdminMatchesViewModel::class.java) ->
                AdminMatchesViewModel(repository, appContext) as T
            modelClass.isAssignableFrom(PlayerProfilesViewModel::class.java) ->
                PlayerProfilesViewModel(repository, appContext) as T
            modelClass.isAssignableFrom(NameFixViewModel::class.java) ->
                NameFixViewModel(repository, appContext) as T
            else -> throw IllegalArgumentException("Unknown ViewModel class: ${modelClass.name}")
        }
    }
}
