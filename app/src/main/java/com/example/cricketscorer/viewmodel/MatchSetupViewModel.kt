package com.example.cricketscorer.viewmodel

import com.example.cricketscorer.data.TestMode
import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.cricketscorer.data.CloudDeviceIdStore
import com.example.cricketscorer.data.CricketRepository
import com.example.cricketscorer.data.DeviceMatchRoleStore
import com.example.cricketscorer.data.InningsEntity
import com.example.cricketscorer.data.MatchEntity
import com.example.cricketscorer.data.RecentPlayersStore
import com.example.cricketscorer.data.RoomStore
import com.example.cricketscorer.data.SquadEntity
import com.example.cricketscorer.data.UniqueId
import com.example.cricketscorer.data.UserProfileStore
import com.example.cricketscorer.model.TossDecision
import com.example.cricketscorer.data.TestLineups
import com.example.cricketscorer.stats.Lineup
import com.example.cricketscorer.stats.PlayerIdentity
import com.example.cricketscorer.stats.PlayerMergeResolver
import com.example.cricketscorer.stats.TeamPicker
import com.example.cricketscorer.sync.AllMatches
import com.example.cricketscorer.sync.CloudSync
import com.example.cricketscorer.sync.MatchPlayersHub
import com.example.cricketscorer.sync.PlayerPool
import com.example.cricketscorer.sync.TeamHub
import com.example.cricketscorer.sync.TeamSyncManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

class MatchSetupViewModel(
    private val repository: CricketRepository,
    private val appContext: Context
) : ViewModel() {

    // Rooms: req #5 — "If I create a match in Start Match it should not go into the room
    // match... For updating it with 2 devices for each team we have Room Match only." A match
    // must only be tied to a Room when it's explicitly started *from* that Room (Room Detail's
    // "Start Match"), never just because this device happens to be sitting in some active room
    // while the user taps Home's plain "Start Match". So this is no longer read implicitly at
    // construction time — the caller passes the room code explicitly via [configureForRoom].
    private var activeRoom by mutableStateOf<RoomStore.ActiveRoom?>(null)
        private set
    val activeRoomCode: String? get() = activeRoom?.roomCode

    /** Admins can start a one-phone match as a test. In a shared match the code decides. */
    val canTest: Boolean get() = activeRoom == null && TestMode.isAdmin(appContext)
    var testChosen by mutableStateOf(false)
    val isTest: Boolean get() = if (activeRoom != null) TestMode.isTestCode(activeRoomCode) else testChosen && canTest

    private var roomConfigured = false

    /** Called once, right after this screen is shown (see MatchSetupScreen's
     *  LaunchedEffect(roomCode)). [roomCode] is null when reached from Home's "Start Match" —
     *  the match stays purely local/offline, single-device, and never becomes a Room match.
     *  When non-null (Room Detail's "Start Match"), it's cross-checked against the room this
     *  device is actually in before being trusted, so a stale/mismatched code can't sneak a
     *  match into the wrong room. Idempotent so recomposition can't re-run it. */
    fun configureForRoom(roomCode: String?) {
        if (roomConfigured) return
        roomConfigured = true
        if (roomCode == null) return
        activeRoom = RoomStore.getActiveRoom(appContext)?.takeIf { it.roomCode == roomCode }
    }

    // req: "select who's going to update the score for the 1st innings while creating the
    // match itself" — which team THIS device will score for. Only meaningful (and shown in
    // the UI) when [activeRoomCode] != null; a purely local match has only one device anyway.
    var scoringTeam by mutableStateOf<String?>(null)

    var teamAName by mutableStateOf("")
    var teamBName by mutableStateOf("")
    var strikerName by mutableStateOf("")
    var nonStrikerName by mutableStateOf("")
    var openingBowlerName by mutableStateOf("")
    // Starts with what the last match used: a team mostly plays the same format.
    private val setupPrefs = appContext.getSharedPreferences("match_setup", Context.MODE_PRIVATE)
    var totalOvers by mutableStateOf(setupPrefs.getString("overs", null) ?: "20")
    var playersPerTeam by mutableStateOf(setupPrefs.getString("players", null) ?: "11") // custom count — local games rarely field 11
    var tossWinnerTeam by mutableStateOf<String?>(null)
    var tossDecision by mutableStateOf(TossDecision.BAT)
    var errorMessage by mutableStateOf<String?>(null)
    /** True from the tap on Start Match, so a second tap can't create the match twice. */
    var starting by mutableStateOf(false)
        private set

    // Squad picking: null means "no saved squad, type names manually"
    var selectedSquadA by mutableStateOf<SquadEntity?>(null)
        private set
    var selectedSquadB by mutableStateOf<SquadEntity?>(null)
        private set

    private val _squads = MutableStateFlow<List<SquadEntity>>(emptyList())
    val squads: StateFlow<List<SquadEntity>> = _squads.asStateFlow()

    // ---------- Who plays: chosen from everyone on the Players page ----------

    /** [option] null = a new player, typed here. */
    data class Pick(val key: String, val name: String, val option: TeamPicker.Option?)

    /** Everyone to choose from; null while loading. */
    var pool by mutableStateOf<PlayerPool.Pool?>(null)
        private set
    var picksA by mutableStateOf<List<Pick>>(emptyList())
        private set
    var picksB by mutableStateOf<List<Pick>>(emptyList())
        private set
    private var lastTeams by mutableStateOf(Lineup())
    private var lastTeamsFor = ""

    private fun picks(isTeamA: Boolean) = if (isTeamA) picksA else picksB
    private fun setPicks(isTeamA: Boolean, list: List<Pick>) {
        val gone = picks(isTeamA).map { it.name }.toSet() - list.map { it.name }.toSet()
        if (isTeamA) picksA = list else picksB = list
        // Whoever was taken out can't open the innings.
        if (strikerName in gone) strikerName = ""
        if (nonStrikerName in gone) nonStrikerName = ""
        if (openingBowlerName in gone) openingBowlerName = ""
    }

    fun optionsFor(isTeamA: Boolean): List<TeamPicker.Option> = pool?.let {
        TeamPicker.options(
            it.players, it.merges, if (isTeamA) teamAName else teamBName,
            picked = picks(isTeamA).associate { p -> p.key to p.name },
            otherSide = picks(!isTeamA).map { p -> p.key }.toSet(), otherTeam = if (isTeamA) teamBName else teamAName
        )
    }.orEmpty()

    fun setPicked(isTeamA: Boolean, option: TeamPicker.Option, on: Boolean) {
        val now = picks(isTeamA).filter { it.key != option.key }
        if (!on) setPicks(isTeamA, now)
        else if (option.blocked == null) setPicks(isTeamA, now + Pick(option.key, option.name, option))
    }

    fun addNewPlayer(isTeamA: Boolean, name: String) {
        val clean = PlayerIdentity.clean(name)
        val key = PlayerIdentity.key(clean, if (isTeamA) teamAName else teamBName)
        if (clean.isBlank() || (picksA + picksB).any { it.key == key }) return
        setPicks(isTeamA, picks(isTeamA) + Pick(key, clean, null))
    }

    fun removePick(isTeamA: Boolean, key: String) = setPicks(isTeamA, picks(isTeamA).filter { it.key != key })
    fun clearPicks(isTeamA: Boolean) = setPicks(isTeamA, emptyList())

    private fun lastTeam(isTeamA: Boolean) = (if (isTeamA) lastTeams.teamA else lastTeams.teamB).orEmpty().filter { it.isNotBlank() }
    fun hasLastTeam(isTeamA: Boolean): Boolean = lastTeam(isTeamA).isNotEmpty()

    /** Ticks everyone who was in this team's match before. */
    fun pickLastTeam(isTeamA: Boolean) {
        val resolver = PlayerMergeResolver(pool?.merges.orEmpty())
        val team = if (isTeamA) teamAName else teamBName
        lastTeam(isTeamA).map { resolver.resolve(it, team).key }.distinct().forEach { key ->
            optionsFor(isTeamA).firstOrNull { it.key == key }?.let { setPicked(isTeamA, it, true) }
        }
    }

    /** When the teams are chosen: the list of players, and who played for these teams last time. */
    fun preparePlayers() {
        val teams = teamAName.trim() + "|" + teamBName.trim()
        if (teams == lastTeamsFor) return
        lastTeamsFor = teams
        lastTeams = Lineup()
        viewModelScope.launch {
            if (pool == null) pool = runCatching { PlayerPool.load(repository, appContext) }.getOrDefault(PlayerPool.Pool(emptyList(), emptyList()))
            val next = MatchEntity(teamAName = teamAName.trim(), teamBName = teamBName.trim(), totalOvers = 1, tossWinnerTeam = "", tossDecision = TossDecision.BAT)
            val last = runCatching { AllMatches.suggestion(repository, appContext, next).last }.getOrNull()
            if (last != null && teams == lastTeamsFor) lastTeams = last
        }
    }

    init {
        viewModelScope.launch {
            repository.observeAllSquads().collect { _squads.value = it }
        }
    }

    /** A typed name instead of a saved team. The toss and scorer choices follow the new name. */
    fun typeTeamName(isTeamA: Boolean, name: String) {
        renameTeam(isTeamA, name)
        if (isTeamA) selectSquadForTeamA(null) else selectSquadForTeamB(null)
    }

    private fun renameTeam(isTeamA: Boolean, name: String) {
        val old = if (isTeamA) teamAName else teamBName
        // Another team: its players are chosen anew.
        if (PlayerIdentity.keyPart(old) != PlayerIdentity.keyPart(name)) setPicks(isTeamA, emptyList())
        if (old.isNotBlank() && tossWinnerTeam == old) tossWinnerTeam = name
        if (old.isNotBlank() && scoringTeam == old) scoringTeam = name
        if (isTeamA) teamAName = name else teamBName = name
    }

    fun selectSquadForTeamA(squad: SquadEntity?) {
        selectedSquadA = squad
        if (squad != null) renameTeam(true, squad.teamName)
    }

    fun selectSquadForTeamB(squad: SquadEntity?) {
        selectedSquadB = squad
        if (squad != null) renameTeam(false, squad.teamName)
    }

    /**
     * Validates the form, persists the Match + its first Innings, then hands the
     * generated ids back via [onCreated] so the caller can navigate to scoring.
     */
    fun startMatch(onCreated: (matchId: Long, inningsId: Long) -> Unit) {
        val overs = totalOvers.toIntOrNull()
        val playerCount = playersPerTeam.toIntOrNull()

        if (teamAName.isBlank() || teamBName.isBlank()) {
            errorMessage = "Both team names are required."
            return
        }
        if (teamAName.trim().equals(teamBName.trim(), ignoreCase = true)) {
            errorMessage = "Team names must be different."
            return
        }
        if (overs == null || overs <= 0) {
            errorMessage = "Enter a valid number of overs."
            return
        }
        if (playerCount == null || playerCount < 2) {
            errorMessage = "Enter a valid number of players per team (at least 2)."
            return
        }
        val winner = tossWinnerTeam
        if (winner == null) {
            errorMessage = "Select the toss winner."
            return
        }
        // req: striker/non-striker/opening bowler are mandatory — no silent
        // "Batsman 1" / "Bowler 1" placeholders. The user must either pick from the
        // squad dropdown or type a name for each.
        if (strikerName.isBlank()) {
            errorMessage = "Select or enter the striker's name."
            return
        }
        if (nonStrikerName.isBlank()) {
            errorMessage = "Select or enter the non-striker's name."
            return
        }
        if (strikerName.trim().equals(nonStrikerName.trim(), ignoreCase = true)) {
            errorMessage = "Striker and non-striker must be different players."
            return
        }
        if (openingBowlerName.isBlank()) {
            errorMessage = "Select or enter the opening bowler's name."
            return
        }
        // req: when creating a match inside a Room, the user must explicitly say which team
        // THIS device is scoring the 1st innings for — no silent default to Team A.
        if (activeRoomCode != null && scoringTeam == null) {
            errorMessage = "Select which team you're scoring for."
            return
        }
        errorMessage = null
        if (starting) return
        starting = true
        val test = isTest
        if (!test) setupPrefs.edit().putString("overs", totalOvers).putString("players", playersPerTeam).apply()

        val teamA = teamAName.trim()
        val teamB = teamBName.trim()

        // Anyone typed in only as striker, non-striker or bowler plays too.
        val aBats = (tossDecision == TossDecision.BAT) == (winner.trim() == teamA)
        val openers = listOf(strikerName, nonStrikerName).map { PlayerIdentity.clean(it) }
        val bowler = listOf(PlayerIdentity.clean(openingBowlerName))
        fun names(list: List<Pick>, more: List<String>) = (list.map { it.name } + more).distinctBy { PlayerIdentity.keyPart(it) }
        val lineup = Lineup(names(picksA, if (aBats) openers else bowler), names(picksB, if (aBats) bowler else openers))
        // A guest's runs and wickets count for the player they are in their own team.
        val links = (picksA + picksB).mapNotNull { it.option?.link }

        // req #1: whatever was typed by hand here (no saved squad picked, or a name not in
        // one) is remembered from this point on — see RecentPlayersStore / ScoringViewModel's
        // existingBowlers & availableIncomingBatsmen, which offer these as dropdown
        // suggestions during live scoring exactly like a saved squad's players would be.
        if (!test) RecentPlayersStore.addNames(
            appContext,
            listOf(strikerName, nonStrikerName, openingBowlerName)
        )

        viewModelScope.launch {
            // The id is chosen up front because the live code contains it.
            val matchId = UniqueId.next()
            val deviceId = CloudDeviceIdStore.getDeviceId(appContext)
            val match = MatchEntity(
                matchId = matchId,
                teamAName = teamA,
                teamBName = teamB,
                totalOvers = overs,
                playersPerTeam = playerCount,
                teamASquadId = selectedSquadA?.squadId,
                teamBSquadId = selectedSquadB?.squadId,
                tossWinnerTeam = winner,
                tossDecision = tossDecision,
                currentInningsNumber = 1,
                enteredBy = UserProfileStore.get(appContext).name.ifBlank { null },
                liveCode = CloudSync.localLiveCode(deviceId, matchId, test),
                originDeviceId = deviceId
            )
            repository.createMatch(match)
            if (test) TestLineups.save(appContext, matchId, lineup)
            else {
                // On this phone at once; uploaded as soon as there is internet.
                runCatching { MatchPlayersHub.save(TeamHub.matchKey(match.createdAt, teamA, teamB), lineup.teamA, lineup.teamB) }
                val manager = TeamSyncManager(repository, appContext)
                if (links.isNotEmpty()) {
                    runCatching { manager.linkPlayers(links) }
                    launch { manager.syncMergesNow() }
                }
            }

            val battingFirst: String
            val bowlingFirst: String
            val battingSquadId: Long?
            val bowlingSquadId: Long?
            if (tossDecision == TossDecision.BAT) {
                battingFirst = winner
                bowlingFirst = if (winner == teamA) teamB else teamA
            } else {
                bowlingFirst = winner
                battingFirst = if (winner == teamA) teamB else teamA
            }
            if (battingFirst == teamA) {
                battingSquadId = selectedSquadA?.squadId
                bowlingSquadId = selectedSquadB?.squadId
            } else {
                battingSquadId = selectedSquadB?.squadId
                bowlingSquadId = selectedSquadA?.squadId
            }

            val firstInnings = InningsEntity(
                matchId = matchId,
                inningsNumber = 1,
                battingTeam = battingFirst,
                bowlingTeam = bowlingFirst,
                battingSquadId = battingSquadId,
                bowlingSquadId = bowlingSquadId,
                // Validated non-blank above — no placeholder fallback needed.
                strikerName = strikerName.trim(),
                nonStrikerName = nonStrikerName.trim(),
                currentBowlerName = openingBowlerName.trim()
            )
            val inningsId = repository.createInnings(firstInnings)

            // req: only matches created inside a Room are shared live between two phones now
            // — Rooms replace the old "every match gets a share code" per-match sharing (see
            // SYNC_SETUP.md). A match created with no active room stays purely local/offline.
            val room = activeRoom
            // activeRoomCode has a custom get() (it derives from activeRoom now, per req #5's
            // configureForRoom), so Kotlin can't smart-cast it to non-null after a plain
            // `activeRoomCode != null` check — capture it in a local val first, same as every
            // other custom-getter property here.
            val roomCode = activeRoomCode
            if (room != null && roomCode != null) {
                // req: which team THIS device scores the 1st innings for, chosen explicitly
                // above instead of always assuming Team A — the OTHER device in the room
                // learns it's scoring for whichever team is left over (see setSlotTeams /
                // HomeViewModel.attachRoomListener), no separate prompt needed on that phone.
                val myScoringTeam = scoringTeam ?: teamA
                val otherTeam = if (myScoringTeam == teamA) teamB else teamA

                // Best-effort — if there's no network, the initial push fails and we simply
                // leave the match without a share code; scoring still works purely locally
                // either way, ScoringViewModel only tries to sync when shareCode != null.
                runCatching {
                    val matchWithCode = match.copy(shareCode = roomCode, liveCode = roomCode)
                    val snapshot = repository.getSnapshotForMatch(matchId).copy(matches = listOf(matchWithCode))
                    // Must use the SAME stable per-device id that ScoringViewModel's listener
                    // will use once it attaches for this match — otherwise this device won't
                    // recognize this very first push as "self" and will replay it back over
                    // the first balls scored, reverting them. See CloudDeviceIdStore.
                    CloudSync.pushSnapshot(roomCode, snapshot, deviceId = deviceId)
                    repository.updateMatch(matchWithCode)
                    CloudSync.setSlotTeams(roomCode, room.slot, myScoringTeam, otherTeam)
                }
                DeviceMatchRoleStore.setMyTeam(appContext, matchId, myScoringTeam)
            }

            onCreated(matchId, inningsId)
        }
    }
}
