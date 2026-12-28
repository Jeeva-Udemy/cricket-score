package com.example.cricketscorer.viewmodel

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.cricketscorer.data.CricketRepository
import com.example.cricketscorer.data.UserProfileStore
import com.example.cricketscorer.sync.TeamHub
import com.example.cricketscorer.sync.TeamSyncManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * First screen of the app: name, mobile number and email are all mandatory. Logging in adds the
 * number to the team as a User; a number that already is a Manager or Admin keeps that role.
 *
 * Works without internet too (grounds often have none): the details are saved on the phone and
 * the number is registered the next time the app opens online — see TeamSyncManager.registerIfNeeded.
 */
class LoginViewModel(
    private val repository: CricketRepository,
    private val appContext: Context
) : ViewModel() {

    /** Read each time: this ViewModel outlives a log out. */
    val savedProfile: UserProfileStore.Profile get() = UserProfileStore.get(appContext)

    private val _working = MutableStateFlow(false)
    val working: StateFlow<Boolean> = _working.asStateFlow()

    fun login(name: String, mobile: String, email: String, onLoggedIn: () -> Unit) {
        if (_working.value) return
        _working.value = true
        if (UserProfileStore.normalizeMobile(mobile) != savedProfile.mobile) {
            UserProfileStore.setCachedRole(appContext, null) // belonged to the previous number
        }
        UserProfileStore.save(appContext, name, mobile, email)
        viewModelScope.launch {
            // Queued by Firestore even when offline; nothing here needs to wait for it.
            launch {
                runCatching {
                    TeamHub.requestTesterAccess(email, name.trim(), UserProfileStore.normalizeMobile(mobile))
                }
            }
            withTimeoutOrNull(12_000L) {
                runCatching { TeamSyncManager(repository, appContext).registerIfNeeded() }
            }
            _working.value = false
            onLoggedIn()
        }
    }
}
