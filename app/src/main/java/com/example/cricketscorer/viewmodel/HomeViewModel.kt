package com.example.cricketscorer.viewmodel

import com.example.cricketscorer.sync.TestMatches
import com.example.cricketscorer.data.isTest
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.delay
import com.example.cricketscorer.stats.MatchCards
import com.example.cricketscorer.stats.MatchCard
import com.example.cricketscorer.data.InningsEntity
import com.example.cricketscorer.data.CloudDeviceIdStore
import android.content.Context
import android.content.Intent
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.cricketscorer.backup.BackupRevision
import com.example.cricketscorer.backup.AppSettingsBackup
import com.example.cricketscorer.backup.BackupSerializer
import com.example.cricketscorer.backup.DriveBackupManager
import com.example.cricketscorer.data.BackupDataScope
import com.example.cricketscorer.data.BackupSnapshot
import com.example.cricketscorer.data.BackupStatusStore
import com.example.cricketscorer.data.CricketRepository
import com.example.cricketscorer.data.MatchEntity
import com.example.cricketscorer.backup.ShareUtils
import com.example.cricketscorer.data.RecentPlayersStore
import com.example.cricketscorer.data.TeamRole
import com.example.cricketscorer.data.UserProfileStore
import com.example.cricketscorer.sync.TeamHub
import com.example.cricketscorer.sync.TeamSyncManager
import com.example.cricketscorer.BuildConfig
import com.google.android.gms.auth.api.signin.GoogleSignIn
import com.google.android.gms.auth.api.signin.GoogleSignInStatusCodes
import com.google.android.gms.common.api.ApiException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import android.net.Uri

/** What the pending Google sign-in was for, so we know what to do once it completes. Null
 *  (see [HomeViewModel.pendingAction]) means the user just tapped "Connect Google Account" with
 *  no specific follow-up action — see [HomeViewModel.onSignInResult]. */
private enum class PendingBackupAction { BACKUP, RESYNC, DELETE }

/** Share Data (send matches/squads to a teammate's phone, and import theirs). */
sealed class ShareDataUiState {
    object Idle : ShareDataUiState()
    object Working : ShareDataUiState()
    /** A file was opened and parsed — waiting for the user to confirm the import. */
    data class ImportPreview(val snapshot: BackupSnapshot) : ShareDataUiState() {
        val matchCount get() = snapshot.matches.size
        val squadCount get() = snapshot.squads.size
        val playerCount get() = snapshot.players.size
    }
    data class Done(val message: String) : ShareDataUiState()
    data class Error(val message: String) : ShareDataUiState()
}

sealed class BackupUiState {
    object Idle : BackupUiState()
    object SigningIn : BackupUiState()
    object BackingUp : BackupUiState()
    object Resyncing : BackupUiState()
    /** req #3: "delete the existing backup in the gmail drive." */
    object DeletingBackup : BackupUiState()
    data class Success(val message: String) : BackupUiState()
    data class Error(val message: String) : BackupUiState()
    /** Recovery flow: fetching/showing prior Drive revisions of the backup file, so an
     *  accidental overwrite (see [HomeViewModel.backupNow]'s safety guard) can be undone. */
    object ListingRevisions : BackupUiState()
    data class RevisionsAvailable(val revisions: List<BackupRevision>) : BackupUiState()
    object RestoringRevision : BackupUiState()
}

/**
 * Home screen + Match History screen state: the match list/selection, and Backup & Resync.
 *
 * Room state used to live here too, but moved out to [RoomsViewModel] (req: "Show the Rooms
 * created inside the Rooms instead of showing it in the Home page") — that also happened to
 * fix a real bug: the old Room code referenced two properties (`deviceId`, `_roomState`) that
 * were declared textually AFTER this class's `init {}` block, and Kotlin runs property
 * initializers/`init{}` blocks in declaration order, so constructing this ViewModel while the
 * device already belonged to a room threw a NullPointerException immediately. Both reported
 * crashes — backing out of Scoring to Home, and opening Match History — go through a freshly
 * constructed `HomeViewModel` (see MainActivity's NavHost), which is exactly when that NPE
 * fired. Keeping Room state (and its `deviceId`/listener wiring) entirely off this class
 * removes the whole hazard rather than just reordering around it.
 */
class HomeViewModel(
    private val repository: CricketRepository,
    private val appContext: Context
) : ViewModel() {

    private val _matches = MutableStateFlow<List<MatchEntity>>(emptyList())
    val matches: StateFlow<List<MatchEntity>> = _matches.asStateFlow()

    private val _selectedMatchIds = MutableStateFlow<Set<Long>>(emptySet())
    val selectedMatchIds: StateFlow<Set<Long>> = _selectedMatchIds.asStateFlow()

    val isSelectionMode: Boolean
        get() = _selectedMatchIds.value.isNotEmpty()

    // Only Admins (root login, or a number the team made Admin) may delete matches — used to
    // clear out matches created while testing. Starts from the cached role so it works offline,
    // then refreshes from the team list. Declared before init{} on purpose (see class doc).
    private val _isAdmin = MutableStateFlow(
        UserProfileStore.isAdminSession(appContext) ||
            UserProfileStore.cachedRole(appContext) == TeamRole.ADMIN
    )
    val isAdmin: StateFlow<Boolean> = _isAdmin.asStateFlow()

    fun refreshAdminRole() {
        viewModelScope.launch {
            val role = runCatching { TeamSyncManager(repository, appContext).effectiveRole() }.getOrNull()
            _isAdmin.value = UserProfileStore.isAdminSession(appContext) || role == TeamRole.ADMIN
        }
    }

    private val driveBackupManager by lazy { DriveBackupManager(appContext) }
    private var pendingAction: PendingBackupAction? = null

    private val _backupState = MutableStateFlow<BackupUiState>(BackupUiState.Idle)
    val backupState: StateFlow<BackupUiState> = _backupState.asStateFlow()

    val isSignedInToDrive: Boolean
        get() = driveBackupManager.getLastSignedInAccount() != null

    /** The connected account's email, for the "Connected as ..." status line — null when not
     *  signed in. */
    val signedInEmail: String?
        get() = driveBackupManager.getLastSignedInAccount()?.email

    /** req #2: "Last backed up ..." status line — persisted (see [BackupStatusStore]) so it
     *  survives this ViewModel being recreated on ordinary navigation. */
    private val _lastBackupAt = MutableStateFlow(BackupStatusStore.getLastBackupAt(appContext))
    val lastBackupAt: StateFlow<Long?> = _lastBackupAt.asStateFlow()

    private var autoBackupJob: Job? = null

    // req #3: "keep a dropdown to Backup only for Squad, Match and Both ... same goes for
    // Resync." Independent selections — a user might want a full Backup but only ever Resync
    // their squads, or vice versa.
    private val _backupScope = MutableStateFlow(BackupDataScope.BOTH)
    val backupScope: StateFlow<BackupDataScope> = _backupScope.asStateFlow()
    fun setBackupScope(scope: BackupDataScope) { _backupScope.value = scope }

    private val _resyncScope = MutableStateFlow(BackupDataScope.BOTH)
    val resyncScope: StateFlow<BackupDataScope> = _resyncScope.asStateFlow()
    fun setResyncScope(scope: BackupDataScope) { _resyncScope.value = scope }

    init {
        observeMatches()
        refreshAdminRole()
    }

    // ---------- Team Sharing: automatic sync when the app opens ----------

    private val _teamSyncMessage = MutableStateFlow<String?>(null)
    val teamSyncMessage: StateFlow<String?> = _teamSyncMessage.asStateFlow()
    fun clearTeamSyncMessage() { _teamSyncMessage.value = null }

    private suspend fun autoTeamSync(force: Boolean = false) {
        if (UserProfileStore.get(appContext).mobile.isBlank() && !UserProfileStore.isAdminSession(appContext)) return
        val last = UserProfileStore.lastTeamSync(appContext)
        // Home is recreated on every back-navigation — don't hit the network each time.
        if (!force && last != null && System.currentTimeMillis() - last < 2 * 60_000L) return
        runCatching {
            val manager = TeamSyncManager(repository, appContext)
            val role = manager.effectiveRole() ?: return
            // First sync on a new phone downloads everything the team has shared.
            val result = manager.sync(role, fullPull = last == null)
            if (result.added > 0 || result.updated > 0) _teamSyncMessage.value = "Team data synced: " + result.describe()
        }
    }

    private val _refreshing = MutableStateFlow(false)
    val refreshing: StateFlow<Boolean> = _refreshing.asStateFlow()

    /** Pull down on Home or Match History: sync with the team and all phones now. */
    fun refresh() {
        if (_refreshing.value) return
        _refreshing.value = true
        viewModelScope.launch {
            val note = runCatching { TeamSyncManager(repository, appContext).refreshEverything(force = true) }.getOrNull()
            checkForAppUpdate()
            refreshAdminRole()
            _teamSyncMessage.value = note ?: "Everything is up to date."
            _refreshing.value = false
        }
    }

    /** Every phone, whatever the role: uploads matches the Admin's "All phones" history doesn't
     *  have yet. Silent — nobody is waiting for it, and the next app open tries again. */
    private suspend fun archiveMatches() {
        val now = System.currentTimeMillis()
        if (now - lastArchiveRun < 2 * 60_000L) return
        lastArchiveRun = now
        withContext(Dispatchers.IO) {
            val manager = TeamSyncManager(repository, appContext)
            if (_isAdmin.value) runCatching { manager.collectFromCloud() }
            runCatching { manager.archiveChanged() }
        }
    }

    private companion object {
        /** Home is recreated on every back-navigation — don't scan all matches each time. */
        @Volatile var lastArchiveRun = 0L
    }

    // ---------- New version available (Firebase App Distribution) ----------

    private val _availableUpdate = MutableStateFlow<TeamHub.Release?>(null)
    val availableUpdate: StateFlow<TeamHub.Release?> = _availableUpdate.asStateFlow()
    fun dismissUpdate() { _availableUpdate.value = null }

    private suspend fun checkForAppUpdate() {
        runCatching { TeamHub.latestRelease() }.getOrNull()?.let { release ->
            if (release.versionCode > BuildConfig.VERSION_CODE) _availableUpdate.value = release
        }
    }

    private fun observeMatches() {
        viewModelScope.launch {
            repository.observeAllMatches().collect { list ->
                _matches.value = list
                // Clean up selection if any selected matches no longer exist
                val existingIds = list.map { it.matchId }.toSet()
                _selectedMatchIds.value = _selectedMatchIds.value.filter { it in existingIds }.toSet()
                scheduleAutoBackupIfChanged(list)
            }
        }
        // Full-app backup: squad/player and player-merge changes (Rankings / Player Stats)
        // should trigger an automatic backup too, not only match changes.
        viewModelScope.launch {
            repository.observeAllSquads().collect { scheduleAutoBackupIfChanged() }
        }
        viewModelScope.launch {
            repository.observePlayerMerges().collect { scheduleAutoBackupIfChanged() }
        }
    }

    // ---------- Automatic backup (req #2) ----------

    /**
     * req #2: "there shouldn't be any manual configuration for that. If i select the mail id it
     * should automatically backup the data just like we have it in WhatsApp backup." Once an
     * account is connected, every meaningful change to the match list (a match created, an
     * innings break, a match finishing — the matches table only changes a handful of times per
     * match, never per ball) quietly triggers a background upload, with no "Backup Now" tap
     * required.
     *
     * Comparing against a fingerprint PERSISTED to [BackupStatusStore] (not just an in-memory
     * flag) matters because this ViewModel gets recreated on ordinary navigation — e.g. backing
     * out of Scoring to Home. An in-memory "already backed this up" flag would forget that on
     * every single recreation and either miss a real change made just before recreation, or
     * spam re-uploads of data that hasn't actually changed.
     */
    private fun scheduleAutoBackupIfChanged(@Suppress("UNUSED_PARAMETER") list: List<MatchEntity> = emptyList()) {
        val account = driveBackupManager.getLastSignedInAccount() ?: return
        autoBackupJob?.cancel()
        autoBackupJob = viewModelScope.launch {
            // Several tables often change together; wait for that to settle, then read once.
            delay(4_000)
            // Full app data: every table + rooms/profile/remembered names (see buildFullBackup).
            val snapshot = buildFullBackup()
            // Never let an automatic backup from an empty phone (fresh install, before Resync)
            // overwrite a real backup on Drive.
            if (isEffectivelyEmpty(snapshot)) return@launch
            val fingerprint = withContext(Dispatchers.Default) { fullFingerprint(snapshot) }
            if (fingerprint == BackupStatusStore.getLastBackedUpFingerprint(appContext)) return@launch
            driveBackupManager.uploadBackup(account, withContext(Dispatchers.Default) { BackupSerializer.toJson(snapshot) })
                .onSuccess {
                    val now = System.currentTimeMillis()
                    BackupStatusStore.setLastBackedUpFingerprint(appContext, fingerprint)
                    BackupStatusStore.setLastBackupAt(appContext, now)
                    _lastBackupAt.value = now
                }
            // Silent on failure — this was never a user-initiated action, so there's no dialog
            // open to show an error in. The fingerprint was never updated, so the very next
            // change (or the next app open) simply tries again.
        }
    }

    /**
     * Backup & Resync covers the ENTIRE app: matches, innings, balls, squads, players, player
     * merges (Rankings / Player Stats), plus everything stored outside the database — rooms
     * list, current room, profile, remembered player names (see AppSettingsBackup).
     */
    private suspend fun buildFullBackup(scope: BackupDataScope = BackupDataScope.BOTH): BackupSnapshot {
        val snapshot = repository.getFullBackupSnapshot(scope)
        return if (scope == BackupDataScope.BOTH) snapshot.copy(appSettings = AppSettingsBackup.export(appContext)) else snapshot
    }

    /** Content fingerprint of a full backup (data classes -> structural hash). */
    private fun fullFingerprint(s: BackupSnapshot): Int =
        java.util.Objects.hash(s.matches, s.innings, s.ballEvents, s.squads, s.players, s.playerMerges, s.appSettings)

    private fun matchesFingerprint(list: List<MatchEntity>): Int =
        list.sortedBy { it.matchId }.fold(0) { acc, m ->
            acc * 31 + java.util.Objects.hash(
                m.matchId, m.isCompleted, m.currentInningsNumber, m.resultSummary,
                m.teamAName, m.teamBName
            )
        }

    fun toggleMatchSelection(matchId: Long) {
        val current = _selectedMatchIds.value.toMutableSet()
        if (current.contains(matchId)) {
            current.remove(matchId)
        } else {
            current.add(matchId)
        }
        _selectedMatchIds.value = current
    }

    fun selectAll() {
        _selectedMatchIds.value = _matches.value.map { it.matchId }.toSet()
    }

    fun clearSelection() {
        _selectedMatchIds.value = emptySet()
    }

    fun deleteSelectedMatches() = deleteMatchesAsAdmin(_selectedMatchIds.value.toList())

    /** Admin only: delete a single match (Match History card's delete button). */
    fun deleteMatch(matchId: Long) = deleteMatchesAsAdmin(listOf(matchId))

    fun deleteAllTestMatches() = deleteMatchesAsAdmin(_matches.value.filter { it.isTest }.map { it.matchId })

    private fun deleteMatchesAsAdmin(idsToDelete: List<Long>) {
        if (!_isAdmin.value || idsToDelete.isEmpty()) return

        // Work out the team-cloud keys BEFORE the rows disappear.
        // A test match was never published, so there is nothing to remove from the real lists.
        val (tests, toDelete) = _matches.value.filter { it.matchId in idsToDelete }.partition { it.isTest }
        val keys = toDelete.map { TeamHub.matchKey(it.createdAt, it.teamAName, it.teamBName) }

        viewModelScope.launch {
            repository.deleteMatches(toDelete.map { it.matchId })
            if (tests.isNotEmpty()) TestMatches.delete(appContext, repository, tests)
            // Also drop any Live Match summary these (local) matches published.
            val devId = com.example.cricketscorer.data.CloudDeviceIdStore.getDeviceId(appContext)
            toDelete.forEach { m ->
                // Only one-phone codes ("L<device>_<id>"): a shared match's code belongs to the
                // room, which may already be playing its next match.
                val code = m.liveCode?.takeIf { '_' in it }
                    ?: com.example.cricketscorer.sync.CloudSync.localLiveCode(devId, m.matchId)
                com.example.cricketscorer.sync.CloudSync.deleteLiveSummary(code)
            }
            // Remove the published copy too, otherwise the match stays on the Wickt web
            // dashboard and comes back on other phones' next sync.
            runCatching { keys.forEach { TeamHub.deleteMatch(it) } }
            keys.forEach { key -> runCatching { com.example.cricketscorer.sync.MatchArchive.delete(key) } }
            UserProfileStore.setPublishedFingerprints(
                appContext,
                UserProfileStore.publishedFingerprints(appContext) - keys.toSet()
            )
            _selectedMatchIds.value = _selectedMatchIds.value - idsToDelete.toSet()
        }
    }

    /** Both scores and the Player of the Match, for the match lists. */
    suspend fun matchCard(match: MatchEntity): MatchCard = MatchCards.load(repository, match)

    /** The innings of a match still being played, live, for the card on Home. */
    fun inningsOf(matchId: Long): Flow<List<InningsEntity>> = repository.observeInningsForMatch(matchId)

    /** This match was started on this phone, so scoring can go on here. */
    fun isScoredHere(match: MatchEntity): Boolean =
        match.originDeviceId == null || match.originDeviceId == CloudDeviceIdStore.getDeviceId(appContext)

    // ---------- Share Data (teammate onboarding) ----------
    // A teammate who installs the app fresh has no squads or matches. "Share Data" writes a
    // file they can receive on WhatsApp and import — merged into whatever they already have,
    // never replacing it (unlike Drive Resync, which is for restoring YOUR OWN backup).

    private val _shareState = MutableStateFlow<ShareDataUiState>(ShareDataUiState.Idle)
    val shareState: StateFlow<ShareDataUiState> = _shareState.asStateFlow()

    /** Builds the share file for [scope] (or just [matchIds] when given). Returns the file's
     *  content:// Uri plus a caption, or null when there's nothing to share. */
    suspend fun buildShareFile(scope: BackupDataScope, matchIds: Collection<Long>? = null): Pair<Uri, String>? {
        _shareState.value = ShareDataUiState.Working
        return try {
            val snapshot = if (matchIds != null) repository.getSnapshotForMatches(matchIds)
            else repository.getFullBackupSnapshot(scope)
            if (snapshot.matches.isEmpty() && snapshot.squads.isEmpty()) {
                _shareState.value = ShareDataUiState.Error("Nothing to share yet — add a team or score a match first.")
                return null
            }
            val uri = withContext(Dispatchers.IO) {
                ShareUtils.saveText(appContext, BackupSerializer.toJson(snapshot), "Wickt_data_${ShareUtils.timestamp()}.json")
            }
            val caption = "Wickt cricket data: ${snapshot.matches.size} match(es), ${snapshot.squads.size} team(s). " +
                "Open this file with the Wickt app (or Home → Share Data → Import) to add it."
            _shareState.value = ShareDataUiState.Idle
            uri to caption
        } catch (e: Exception) {
            _shareState.value = ShareDataUiState.Error("Couldn't create the share file: ${e.message}")
            null
        }
    }

    /** Reads a shared file (picked with Import, or opened from WhatsApp) and shows a preview. */
    fun openImportFile(uri: Uri) {
        _shareState.value = ShareDataUiState.Working
        viewModelScope.launch {
            try {
                val json = withContext(Dispatchers.IO) {
                    appContext.contentResolver.openInputStream(uri)?.use { it.bufferedReader().readText() }
                } ?: throw IllegalStateException("The file couldn't be opened.")
                val snapshot = withContext(Dispatchers.Default) { BackupSerializer.fromJson(json) }
                _shareState.value = if (snapshot.matches.isEmpty() && snapshot.squads.isEmpty()) {
                    ShareDataUiState.Error("That file has no matches or teams in it.")
                } else {
                    ShareDataUiState.ImportPreview(snapshot)
                }
            } catch (e: Exception) {
                _shareState.value = ShareDataUiState.Error(
                    "This doesn't look like a Wickt data file. Ask your teammate to send it again from Home → Share Data."
                )
            }
        }
    }

    fun confirmImport(scope: BackupDataScope) {
        val preview = _shareState.value as? ShareDataUiState.ImportPreview ?: return
        _shareState.value = ShareDataUiState.Working
        viewModelScope.launch {
            try {
                val result = repository.importSharedSnapshot(preview.snapshot, scope)
                // Make imported player names available in the batsman/bowler dropdowns.
                if (scope != BackupDataScope.MATCH) {
                    RecentPlayersStore.addNames(appContext, preview.snapshot.players.map { it.name })
                }
                _shareState.value = ShareDataUiState.Done(result.describe())
            } catch (e: Exception) {
                _shareState.value = ShareDataUiState.Error("Import failed: ${e.message}")
            }
        }
    }

    fun dismissShareState() {
        _shareState.value = ShareDataUiState.Idle
    }

    // ---------- Backup & Resync ----------

    /** Call to start (or continue) a backup; launches sign-in first if needed. */
    fun requestBackup(): Intent? = requestAction(PendingBackupAction.BACKUP)

    /** Call to start (or continue) a resync; launches sign-in first if needed. */
    fun requestResync(): Intent? = requestAction(PendingBackupAction.RESYNC)

    /** req #3: "an option to delete the existing backup in the gmail drive." Launches sign-in
     *  first if needed, exactly like backup/resync (shouldn't normally happen, since the
     *  "Delete Backup" button is only shown once already connected). */
    fun requestDeleteBackup(): Intent? = requestAction(PendingBackupAction.DELETE)

    /** req #2: the plain "Connect Google Account" entry point — no backup/resync/delete
     *  attached, just establishes the connection so auto-backup can take over from here (see
     *  [onSignInResult]). Returns null (nothing to launch) if already connected. */
    fun requestConnectAccount(): Intent? {
        if (driveBackupManager.getLastSignedInAccount() != null) return null
        pendingAction = null
        _backupState.value = BackupUiState.SigningIn
        return driveBackupManager.getSignInIntent()
    }

    /** Returns a sign-in Intent to launch if one is needed, or null if we can proceed immediately. */
    private fun requestAction(action: PendingBackupAction): Intent? {
        val account = driveBackupManager.getLastSignedInAccount()
        return if (account != null) {
            runAction(action)
            null
        } else {
            pendingAction = action
            _backupState.value = BackupUiState.SigningIn
            driveBackupManager.getSignInIntent()
        }
    }

    /** Call from the sign-in ActivityResult callback with the returned Intent data. */
    fun onSignInResult(data: Intent?) {
        val task = GoogleSignIn.getSignedInAccountFromIntent(data)
        try {
            task.getResult(ApiException::class.java)
            val action = pendingAction
            pendingAction = null
            if (action != null) {
                runAction(action)
            } else {
                // req #2: "If i select the mail id it should automatically backup the data" —
                // connecting an account with no specific action pending (the plain "Connect
                // Google Account" button) should still kick off a backup right away, not wait
                // for the next unrelated match-list change to happen to fire one.
                _backupState.value = BackupUiState.Idle
                scheduleAutoBackupIfChanged(_matches.value)
            }
        } catch (e: ApiException) {
            pendingAction = null
            _backupState.value = BackupUiState.Error(describeSignInFailure(e))
        } catch (e: Exception) {
            pendingAction = null
            _backupState.value = BackupUiState.Error("Google sign-in was cancelled or failed.")
        }
    }

    /**
     * Turns a Google Sign-In [ApiException] into a message that actually says what went
     * wrong, instead of the old one-size-fits-all "cancelled or failed" text that made this
     * impossible to diagnose. In particular, status code 10 (DEVELOPER_ERROR) — which is
     * what you get when the app's OAuth client / SHA-1 fingerprint isn't registered for this
     * package in Google Cloud Console — looked identical to the user just backing out of the
     * account picker. Those are very different problems and need very different fixes.
     */
    private fun describeSignInFailure(e: ApiException): String {
        val codeName = GoogleSignInStatusCodes.getStatusCodeString(e.statusCode)
        return when (e.statusCode) {
            GoogleSignInStatusCodes.SIGN_IN_CANCELLED ->
                "Sign-in was cancelled."
            GoogleSignInStatusCodes.SIGN_IN_CURRENTLY_IN_PROGRESS ->
                "A sign-in is already in progress. Please wait and try again."
            GoogleSignInStatusCodes.SIGN_IN_FAILED ->
                "Sign-in failed. Check your connection and try again."
            10 -> // DEVELOPER_ERROR — not exposed as a named constant on GoogleSignInStatusCodes
                "Sign-in is misconfigured for this app build (DEVELOPER_ERROR). This means the " +
                    "OAuth client / SHA-1 fingerprint for this package isn't registered in " +
                    "Google Cloud Console yet — ask whoever manages the project to add it."
            7 -> // NETWORK_ERROR
                "No network connection. Check your connection and try again."
            else ->
                "Google sign-in failed ($codeName, code ${e.statusCode})."
        }
    }

    private fun runAction(action: PendingBackupAction) {
        when (action) {
            PendingBackupAction.BACKUP -> backupNow()
            PendingBackupAction.RESYNC -> resyncNow()
            PendingBackupAction.DELETE -> deleteBackupNow()
        }
    }

    private fun backupNow() {
        val account = driveBackupManager.getLastSignedInAccount() ?: return
        val scope = _backupScope.value
        _backupState.value = BackupUiState.BackingUp
        viewModelScope.launch {
            // req #3: merge into whatever's already on Drive rather than overwrite it — the
            // whole file is still a single Drive document, so a "Squad only" backup must not
            // silently wipe out previously-backed-up match history from it (and vice versa for
            // "Match only"). Only the categories in [scope] are refreshed from local data; the
            // rest of the remote file is carried over untouched.
            val existing = driveBackupManager.downloadBackup(account).getOrNull()
                ?.let { runCatching { BackupSerializer.fromJson(it) }.getOrNull() }
            val fresh = buildFullBackup(scope)
            val merged = when {
                existing == null -> fresh
                scope == BackupDataScope.SQUAD -> existing.copy(squads = fresh.squads, players = fresh.players)
                scope == BackupDataScope.MATCH -> existing.copy(matches = fresh.matches, innings = fresh.innings, ballEvents = fresh.ballEvents, playerMerges = fresh.playerMerges)
                else -> fresh
            }
            // Safety guard: this is exactly the bug that let tapping "Back Up Now" right after
            // a fresh reinstall (no local data yet) silently overwrite a real, non-empty Drive
            // backup with an empty one — no warning, no confirmation, no way back short of
            // Drive's own revision history. If what we're about to upload is empty while a real
            // backup already exists remotely, refuse instead — the user almost certainly meant
            // Resync, not Backup.
            if (existing != null && isEffectivelyEmpty(merged) && !isEffectivelyEmpty(existing)) {
                _backupState.value = BackupUiState.Error(
                    "This device has no data to back up yet, but Google Drive already has a " +
                        "backup — refusing to overwrite it. Tap Resync instead to bring that " +
                        "data onto this device."
                )
                return@launch
            }
            driveBackupManager.uploadBackup(account, BackupSerializer.toJson(merged))
                .onSuccess {
                    val now = System.currentTimeMillis()
                    BackupStatusStore.setLastBackupAt(appContext, now)
                    _lastBackupAt.value = now
                    // The auto-backup fingerprint specifically tracks "have matches changed
                    // since they were last backed up" — only meaningful to update when this
                    // backup actually covered matches. A Squad-only backup says nothing about
                    // whether match data is current, so leave that fingerprint alone.
                    if (scope == BackupDataScope.BOTH) {
                        BackupStatusStore.setLastBackedUpFingerprint(appContext, fullFingerprint(fresh))
                    }
                    _backupState.value = BackupUiState.Success(describeBackupSuccess(scope, fresh))
                }
                .onFailure {
                    _backupState.value = BackupUiState.Error(
                        it.message ?: "Backup failed. Check your connection and try again."
                    )
                }
        }
    }

    private fun isEffectivelyEmpty(snapshot: BackupSnapshot): Boolean =
        snapshot.matches.isEmpty() && snapshot.squads.isEmpty()

    private fun describeBackupSuccess(scope: BackupDataScope, snapshot: BackupSnapshot): String = when (scope) {
        BackupDataScope.SQUAD -> "Backed up ${snapshot.squads.size} squad(s) to Google Drive."
        BackupDataScope.MATCH -> "Backed up ${snapshot.matches.size} match(es) to Google Drive."
        BackupDataScope.BOTH -> "Backed up all app data (${snapshot.matches.size} match(es), ${snapshot.squads.size} squad(s), shared matches, player merges and settings) to Google Drive."
    }

    /** req #3: "an option to delete the existing backup in the gmail drive." */
    private fun deleteBackupNow() {
        val account = driveBackupManager.getLastSignedInAccount() ?: return
        _backupState.value = BackupUiState.DeletingBackup
        viewModelScope.launch {
            driveBackupManager.deleteBackup(account)
                .onSuccess {
                    // Nothing backed up any more — forget the fingerprint/timestamp so the very
                    // next match-list change (or reconnect) starts a fresh backup instead of
                    // wrongly assuming a deleted backup is still "current".
                    BackupStatusStore.clear(appContext)
                    _lastBackupAt.value = null
                    _backupState.value = BackupUiState.Success("Deleted the backup from Google Drive.")
                }
                .onFailure {
                    _backupState.value = BackupUiState.Error(
                        it.message ?: "Couldn't delete the backup. Check your connection and try again."
                    )
                }
        }
    }

    /** Disconnects the Google account (req #2's dialog offers this alongside Connect, so the
     *  user can switch accounts or stop auto-backup). Local match data is untouched — only the
     *  Drive connection and this device's memory of what was last backed up are cleared. */
    fun signOutOfDrive() {
        autoBackupJob?.cancel()
        driveBackupManager.signOut()
        BackupStatusStore.clear(appContext)
        _lastBackupAt.value = null
        _backupState.value = BackupUiState.Idle
    }

    private fun resyncNow() {
        val account = driveBackupManager.getLastSignedInAccount() ?: return
        val scope = _resyncScope.value
        _backupState.value = BackupUiState.Resyncing
        viewModelScope.launch {
            driveBackupManager.downloadBackup(account)
                .onSuccess { json ->
                    if (json == null) {
                        _backupState.value = BackupUiState.Error("No backup found on Google Drive yet.")
                    } else {
                        val snapshot = BackupSerializer.fromJson(json)
                        // req #3: only the selected category is wiped/restored locally — a
                        // "Match only" resync must never clear local squads just because the
                        // downloaded file happens to also contain some, and vice versa.
                        repository.restoreFromBackup(snapshot, scope)
                        if (scope == BackupDataScope.BOTH) restoreAppSettings(snapshot)
                        _backupState.value = BackupUiState.Success(describeResyncSuccess(scope, snapshot))
                    }
                }
                .onFailure {
                    _backupState.value = BackupUiState.Error(
                        it.message ?: "Resync failed. Check your connection and try again."
                    )
                }
        }
    }

    private fun describeResyncSuccess(scope: BackupDataScope, snapshot: BackupSnapshot): String = when (scope) {
        BackupDataScope.SQUAD -> "Restored ${snapshot.squads.size} squad(s) from Google Drive."
        BackupDataScope.MATCH -> "Restored ${snapshot.matches.size} match(es) from Google Drive."
        BackupDataScope.BOTH -> "Restored all app data (${snapshot.matches.size} match(es), ${snapshot.squads.size} squad(s), shared matches, player merges and settings) from Google Drive."
    }

    /** Rooms list, current room, profile, remembered names... from a full backup. */
    private fun restoreAppSettings(snapshot: BackupSnapshot) {
        snapshot.appSettings?.let { AppSettingsBackup.restore(appContext, it) }
        // The profile may have just come back — don't show the first-launch prompt again.
    }

    fun dismissBackupStatus() {
        _backupState.value = BackupUiState.Idle
    }

    // ---------- Recover an earlier backup (Drive revision history) ----------
    // See DriveBackupManager.listBackupRevisions: every upload updates the same Drive file in
    // place, and Drive retains prior revisions of it rather than discarding them — this is the
    // recovery path for an accidental overwrite (e.g. tapping Backup instead of Resync).

    /** Fetches the list of prior Drive revisions of the backup file, newest first. */
    fun requestListRevisions() {
        val account = driveBackupManager.getLastSignedInAccount() ?: return
        _backupState.value = BackupUiState.ListingRevisions
        viewModelScope.launch {
            driveBackupManager.listBackupRevisions(account)
                .onSuccess { revisions ->
                    _backupState.value = if (revisions.isEmpty()) {
                        BackupUiState.Error("No earlier backup versions were found on Google Drive.")
                    } else {
                        BackupUiState.RevisionsAvailable(revisions)
                    }
                }
                .onFailure {
                    _backupState.value = BackupUiState.Error(
                        it.message ?: "Couldn't list earlier backup versions. Check your connection and try again."
                    )
                }
        }
    }

    /** Restores local data from one specific past Drive revision. Always a full BOTH restore —
     *  this is recovering a whole point-in-time snapshot, not doing a scoped resync. */
    fun restoreFromRevision(revision: BackupRevision) {
        val account = driveBackupManager.getLastSignedInAccount() ?: return
        _backupState.value = BackupUiState.RestoringRevision
        viewModelScope.launch {
            driveBackupManager.downloadRevision(account, revision.id)
                .mapCatching { BackupSerializer.fromJson(it) }
                .onSuccess { snapshot ->
                    repository.restoreFromBackup(snapshot, BackupDataScope.BOTH)
                    restoreAppSettings(snapshot)
                    _backupState.value = BackupUiState.Success(
                        "Restored ${snapshot.matches.size} match(es) and ${snapshot.squads.size} " +
                            "squad(s) from an earlier backup."
                    )
                }
                .onFailure {
                    _backupState.value = BackupUiState.Error(
                        it.message ?: "Couldn't restore that version. Check your connection and try again."
                    )
                }
        }
    }

    private var syncJob: Job? = null

    /** Every time Home comes on screen. Each part skips itself when it ran a moment ago. */
    fun syncOnHome() {
        if (syncJob?.isActive == true) return
        syncJob = viewModelScope.launch {
            // Phones already logged in before logins were registered, or offline at login.
            runCatching { TeamSyncManager(repository, appContext).registerIfNeeded() }
            autoTeamSync()
            checkForAppUpdate()
            archiveMatches()
        }
    }
}
