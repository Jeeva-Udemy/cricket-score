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
 * First screen of the app. Someone already in the team can choose "Existing User" and
 * give only their mobile number; their name and email come from the team list. For everyone else, name, mobile number and email are all mandatory. Logging in adds the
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

    /** False = the login page with all details; true = "Existing User", only the mobile number. */
    private val _existingUser = MutableStateFlow(false)
    val existingUser: StateFlow<Boolean> = _existingUser.asStateFlow()

    /** Why logging in with only the number didn't work. */
    private val _problem = MutableStateFlow<String?>(null)
    val problem: StateFlow<String?> = _problem.asStateFlow()

    /** "Existing User" whose email isn't in the team list yet: it is asked this one time. */
    private val _emailMissing = MutableStateFlow(false)
    val emailMissing: StateFlow<Boolean> = _emailMissing.asStateFlow()

    fun showExistingUser(show: Boolean) {
        _existingUser.value = show
        mobileChanged()
    }

    fun mobileChanged() {
        _problem.value = null
        _emailMissing.value = false
    }

    /** "Existing User": logs in only when [mobile] is in the team list; else says what to do.
     *  [email] only counts while [emailMissing]. */
    fun loginExisting(mobile: String, email: String, onLoggedIn: () -> Unit) {
        if (_working.value) return
        _working.value = true
        _problem.value = null
        viewModelScope.launch {
            val number = UserProfileStore.normalizeMobile(mobile)
            val answer = withTimeoutOrNull(12_000L) { runCatching { TeamHub.getMember(number) } }
            val member = answer?.getOrNull()
            _working.value = false
            when {
                answer == null || answer.isFailure ->
                    _problem.value = "Couldn't check this number. Check your internet and try again."
                member == null -> _problem.value = "This number isn't registered. Please log in as a new user."
                // Added by an Admin with only the number.
                member.name.isBlank() ->
                    _problem.value = "This number is in the team, but without a name. Please log in as a new user once. Your role stays the same."
                member.email.isBlank() && !_emailMissing.value -> _emailMissing.value = true
                else -> {
                    val address = member.email.ifBlank { email.trim() }
                    UserProfileStore.saveReturning(appContext, member.name, number, address)
                    UserProfileStore.setCachedRole(appContext, member.role)
                    if (member.email.isBlank()) {
                        // Not waited for: without internet the next app open sends it again.
                        launch { runCatching { TeamHub.requestTesterAccess(address, member.name, number) } }
                        launch { runCatching { TeamSyncManager(repository, appContext).registerIfNeeded() } }
                    } else UserProfileStore.setRegistered(appContext, number, address)
                    showExistingUser(false)
                    onLoggedIn()
                }
            }
        }
    }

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
