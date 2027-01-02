package com.example.cricketscorer.sync

import android.content.Context
import com.example.cricketscorer.data.BackupSnapshot
import com.example.cricketscorer.data.CricketRepository
import com.example.cricketscorer.data.MatchEntity
import com.example.cricketscorer.data.PlayerEntity
import com.example.cricketscorer.data.PlayerProfile
import com.example.cricketscorer.data.SquadEntity
import com.example.cricketscorer.data.TestMode
import com.example.cricketscorer.stats.MatchCards
import com.example.cricketscorer.stats.OverallDashboardCalculator
import com.example.cricketscorer.stats.PlayerDirectory
import com.example.cricketscorer.stats.PlayerStatsCalculator
import com.google.firebase.firestore.ListenerRegistration
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * What the pages show, worked out in the background as soon as the app opens and kept ready while
 * it runs. A page takes it from here at once instead of loading when it is tapped.
 *
 * First everything already on the phone (the database, the downloaded matches of other phones, the
 * profiles Firestore keeps), then what is new online. Whatever changes afterwards, here or on
 * another phone, updates the open page by itself.
 */
object AppData {

    /** All matches of all phones, and the numbers made from them. */
    class Stats(
        val snapshot: BackupSnapshot,
        val players: List<PlayerStatsCalculator.PlayerCareerStats>,
        val dashboard: OverallDashboardCalculator.DashboardData
    )

    // Null = not known yet.
    private val _stats = MutableStateFlow<Stats?>(null)
    val stats: StateFlow<Stats?> = _stats.asStateFlow()

    private val _profiles = MutableStateFlow<List<PlayerProfile>?>(null)
    val profiles: StateFlow<List<PlayerProfile>?> = _profiles.asStateFlow()
    private val _profilesError = MutableStateFlow<Exception?>(null)
    val profilesError: StateFlow<Exception?> = _profilesError.asStateFlow()

    /** Everyone on the Players page. */
    private val _directory = MutableStateFlow<List<PlayerDirectory.Player>?>(null)
    val directory: StateFlow<List<PlayerDirectory.Player>?> = _directory.asStateFlow()

    /** This phone's own matches and saved teams. */
    private val _matches = MutableStateFlow<List<MatchEntity>?>(null)
    val matches: StateFlow<List<MatchEntity>?> = _matches.asStateFlow()
    private val _squads = MutableStateFlow<List<SquadEntity>?>(null)
    val squads: StateFlow<List<SquadEntity>?> = _squads.asStateFlow()
    private val _squadPlayers = MutableStateFlow<Map<Long, List<PlayerEntity>>>(emptyMap())
    val squadPlayers: StateFlow<Map<Long, List<PlayerEntity>>> = _squadPlayers.asStateFlow()

    /** Admin: the list under Matches > All phones. */
    private val _archive = MutableStateFlow<List<MatchArchive.Entry>?>(null)
    val archive: StateFlow<List<MatchArchive.Entry>?> = _archive.asStateFlow()
    private val _archiveError = MutableStateFlow<Exception?>(null)
    val archiveError: StateFlow<Exception?> = _archiveError.asStateFlow()
    private var archiveListener: ListenerRegistration? = null

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val lock = Mutex()
    private val onlineLock = Mutex()
    /** Many changes at once (a sync) lead to one or two calculations, not to one each. */
    private val changed = Channel<Unit>(Channel.CONFLATED)
    private var repository: CricketRepository? = null
    private var context: Context? = null
    /** Set when the profiles take too long (no internet, first start): then show the players without them. */
    @Volatile private var withoutProfiles = false
    @Volatile private var lastOnline = 0L
    @Volatile private var lastNote: String? = null

    /** Once per app start, as soon as someone is logged in. Returns at once. */
    fun start(repository: CricketRepository, context: Context) {
        if (this.repository != null) return
        this.repository = repository
        this.context = context

        scope.launch { for (change in changed) { recalculate(); delay(400) } }
        scope.launch { repository.observeAllMatches().collect { _matches.value = it; changed.trySend(Unit); warmCards(repository, it) } }
        scope.launch { repository.observePlayerMerges().collect { changed.trySend(Unit) } }
        scope.launch { repository.observeAllSquads().collect { _squads.value = it; changed.trySend(Unit) } }
        scope.launch {
            repository.observeAllPlayers().collect { all ->
                _squadPlayers.value = all.groupBy { it.squadId }
                changed.trySend(Unit)
            }
        }
        runCatching {
            PlayerProfileHub.listen(
                onUpdate = { _profiles.value = it; _profilesError.value = null; scope.launch { rebuildDirectory() } },
                onError = { _profilesError.value = it }
            )
        }
        scope.launch {
            delay(3_000)
            withoutProfiles = true
            if (_profiles.value == null) rebuildDirectory()
        }
        if (TestMode.isAdmin(context)) followArchive()
        scope.launch {
            runCatching { repository.tidyNames() }
            recalculate()
            update(force = false)
        }
    }

    /** Also reconnects after an error. */
    fun followArchive(again: Boolean = false) {
        if (archiveListener != null && !again) return
        archiveListener?.remove()
        archiveListener = runCatching {
            MatchArchive.listen(onUpdate = { _archive.value = it; _archiveError.value = null }, onError = { _archiveError.value = it })
        }.getOrNull()
    }

    /** Something may have changed that isn't noticed by itself, e.g. balls of the match being scored.
     *  What is there stays on screen until the new numbers are ready. */
    fun touch() { changed.trySend(Unit) }

    /**
     * Gets what is new online and recalculates. [force] = pull to refresh; otherwise at most once a
     * minute. Returns a message for the user, null = all well.
     */
    suspend fun update(force: Boolean): String? {
        val repo = repository ?: return null
        val ctx = context ?: return null
        onlineLock.withLock {
            if (!force && System.currentTimeMillis() - lastOnline < 60_000L) return lastNote
            lastNote = runCatching { TeamSyncManager(repo, ctx).refreshEverything(force) }.getOrNull()
            lastOnline = System.currentTimeMillis()
        }
        recalculate()
        return lastNote
    }

    suspend fun recalculate() {
        val repo = repository ?: return
        val ctx = context ?: return
        lock.withLock {
            runCatching {
                val s = AllMatches.snapshot(repo, ctx)
                val players = PlayerStatsCalculator.computePlayerStats(
                    s.matches, s.innings, s.ballEvents, s.playerMerges, superOvers = false, lineups = s.lineups
                )
                _stats.value = Stats(
                    s, players, OverallDashboardCalculator.compute(s.matches, s.innings, s.ballEvents, s.playerMerges, s.lineups, players)
                )
            }
        }
        rebuildDirectory()
    }

    private suspend fun rebuildDirectory() = lock.withLock {
        val now = _stats.value ?: return@withLock
        // Without the profiles the names and photos would jump a moment later.
        val profiles = _profiles.value ?: if (withoutProfiles || _profilesError.value != null) emptyList() else return@withLock
        _directory.value = PlayerDirectory.build(now.snapshot, profiles, now.players)
    }

    /** Scores and best player of the newest matches, so the lists show them without a flicker. */
    private suspend fun warmCards(repository: CricketRepository, matches: List<MatchEntity>) {
        matches.filter { it.isCompleted }.take(40).forEach { runCatching { MatchCards.load(repository, it) } }
    }
}
