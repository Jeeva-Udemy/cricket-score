package com.example.cricketscorer.viewmodel

import com.example.cricketscorer.sync.MatchDeletion
import com.example.cricketscorer.data.TestMode
import com.example.cricketscorer.data.isTest
import android.content.Context
import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.cricketscorer.data.BackupSnapshot
import com.example.cricketscorer.data.BallEventEntity
import com.example.cricketscorer.data.CloudDeviceIdStore
import com.example.cricketscorer.data.CricketRepository
import com.example.cricketscorer.data.DeviceMatchRoleStore
import com.example.cricketscorer.data.InningsEntity
import com.example.cricketscorer.data.MatchEntity
import com.example.cricketscorer.data.RecentPlayersStore
import com.example.cricketscorer.data.RoomStore
import com.example.cricketscorer.sync.AllMatches
import com.example.cricketscorer.data.TestLineups
import com.example.cricketscorer.stats.Lineup
import com.example.cricketscorer.stats.PlayerIdentity
import com.example.cricketscorer.sync.MatchPlayersHub
import com.example.cricketscorer.data.UserProfileStore
import com.example.cricketscorer.model.DismissedEnd
import com.example.cricketscorer.model.ExtraType
import com.example.cricketscorer.model.WicketType
import com.example.cricketscorer.stats.CreasePositions
import com.example.cricketscorer.stats.MatchCards
import com.example.cricketscorer.stats.MatchRename
import com.example.cricketscorer.stats.PlayerStatsCalculator
import com.example.cricketscorer.stats.ScorecardCalculator
import com.example.cricketscorer.stats.TeamPicker
import com.example.cricketscorer.sync.CloudSync
import com.example.cricketscorer.sync.PlayerPool
import com.example.cricketscorer.sync.ScoringTakeover
import com.example.cricketscorer.sync.TeamHub
import com.example.cricketscorer.sync.TeamSyncManager
import com.google.firebase.firestore.ListenerRegistration
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

data class BatsmanStat(
    val name: String,
    val runs: Int,
    val ballsFaced: Int,
    val fours: Int,
    val sixes: Int,
    val strikeRate: Double,
    val dismissalInfo: String
)

data class BowlerStat(
    val name: String,
    val oversBowled: String,
    val maidens: Int,
    val runsConceded: Int,
    val wickets: Int,
    val economy: Double
)

data class OverSummary(
    val overNumber: Int,
    val bowlerName: String,
    val runsInOver: Int,
    val wicketsInOver: Int,
    val cumulativeRuns: Int,
    val cumulativeWickets: Int,
    val balls: List<BallEventEntity>
)

/**
 * Derived lists below are `by lazy`: each is worked out at most once per state (once per ball),
 * however often the screen redraws. @Immutable lets Compose skip parts that did not change.
 */
@Immutable
data class ScoringUiState(
    val match: MatchEntity? = null,
    val allInnings: List<InningsEntity> = emptyList(),
    val allBallEvents: Map<Long, List<BallEventEntity>> = emptyMap(),
    val selectedTabIndex: Int = 0, // 0 = 1st Innings, 1 = 2nd Innings
    val selectedSubTab: Int = 0,   // 0 = Live Score, 1 = Scorecard, 2 = Overs
    val isLoading: Boolean = true,
    val matchCompleteMessage: String? = null,
    // track whether we've already auto-switched to 2nd innings tab (so it only happens once)
    val hasAutoSwitchedToSecondInnings: Boolean = false,
    // Players from the saved squads linked to the live innings, for pick lists (req. #3)
    val battingSquadPlayerNames: List<String> = emptyList(),
    val bowlingSquadPlayerNames: List<String> = emptyList(),
    // Set to the innings number (currently always 2) right when that innings is created —
    // kept only as an informational marker now; the actual dialog trigger is the reactive
    // [showOpeningPlayersPrompt] below (see its doc for why the one-shot flag alone wasn't
    // enough for Cloud Sync matches).
    val openingPlayersPromptForInnings: Int? = null,
    // req #3/#4: which team THIS device is scoring for (local-only, see
    // DeviceMatchRoleStore). Null for a purely local/unshared match, or a shared match that
    // was created/joined before this feature existed.
    val myTeam: String? = null,
    // req #1: "the dropdown just like we have for Squad" even without a saved squad — every
    // player name ever typed anywhere in the app (see RecentPlayersStore), refreshed by
    // ScoringViewModel. Threaded through state rather than read directly from
    // RecentPlayersStore inside existingBowlers/availableIncomingBatsmen below, because this
    // is a plain data class with no Context of its own to read SharedPreferences with.
    val recentPlayerNames: Set<String> = emptySet(),
    /** Who was chosen for this match. Then only they are offered, not everyone ever saved. */
    val lineup: Lineup? = null,
    val myDeviceId: String = "",
    /** The live code's room document: phones in the shared match, and any takeover. */
    val room: CloudSync.RoomInfo? = null,
    val takeoverInProgress: Boolean = false,
    val takeoverError: String? = null,
    val refreshing: Boolean = false
) {
    /** The phone that took over all scoring of this match ("Score from this phone"), if any. */
    val takeoverDeviceId: String? by lazy(LazyThreadSafetyMode.NONE) {
        room?.takeIf { it.scorerMatchCreatedAt != null && it.scorerMatchCreatedAt == match?.createdAt }
        ?.scorerDeviceId
    }

    /** This is a copy of a match another phone created (downloaded by Team Sharing). */
    private val isOtherPhonesMatch: Boolean by lazy(LazyThreadSafetyMode.NONE) {
        match?.isFromAnotherPhone(myDeviceId) == true
    }

    /** True when more than one phone is involved with this match — then only one of them may
     *  enter the score at a time. A match only this phone knows about is always editable. */
    val isSharedMatch: Boolean
        get() = match?.shareCode != null || takeoverDeviceId != null || isOtherPhonesMatch

    /**
     * May THIS phone enter the score right now?
     *  1. If a phone took over the scoring (the original one died), only that phone.
     *  2. In a shared match: the phone whose team is batting (req #3/#4: "on the other device
     *     they can only view it") — provided it still has its place in the shared match, i.e.
     *     it wasn't replaced by another phone.
     *  3. A match scored on one phone: only the phone that created it. Any other phone holding
     *     a copy is view-only until it takes over, so a match can never fork into two scores.
     *
     * Fails "open" (editable) when we can't tell (old matches), so nobody gets locked out.
     */
    val canEditScore: Boolean by lazy(LazyThreadSafetyMode.NONE) {
        takeoverDeviceId?.let { return@lazy it == myDeviceId }
        if (match?.shareCode == null) return@lazy !isOtherPhonesMatch
        room?.let { if (it.slotsFilled > 0 && !it.hasDevice(myDeviceId)) return@lazy false }
        val team = myTeam ?: return@lazy true
        val battingTeam = currentInnings?.battingTeam ?: return@lazy true
        return@lazy battingTeam == team
    }

    /** Who is scoring, for the view-only messages. */
    val otherScorerName: String
        get() = room?.scorerName?.takeIf { takeoverDeviceId != null }
            ?: match?.enteredBy?.takeIf { match.shareCode == null }
            ?: currentInnings?.battingTeam ?: "Another phone"

    /**
     * req #2 (2nd innings should prompt for real names, never silently keep "Batsman 1 /
     * Batsman 2 / Bowler 1"): derived straight from data instead of a one-shot flag.
     *
     * The old flag was only ever set on whichever device happened to bowl the last ball of
     * the previous innings — but for a Cloud Sync match, control of the NEW innings belongs
     * to the team now batting (see [canEditScore]), which is very often the *other* phone.
     * That device never had the flag set locally (it only learns about the new innings row
     * via the synced snapshot), so the popup never appeared anywhere and the placeholders
     * silently stuck around.
     *
     * Deriving it from "is this innings live, can I edit it, and does it still have its
     * untouched placeholder names with zero balls bowled" fixes that for both devices, and
     * also works correctly for a purely local/unshared match.
     */
    val showOpeningPlayersPrompt: Boolean by lazy(LazyThreadSafetyMode.NONE) {
        val inn = currentInnings ?: return@lazy false
        if (!isCurrentInningsLive || !canEditScore) return@lazy false
        if (selectedInningsBallEvents.isNotEmpty()) return@lazy false
        return@lazy inn.strikerName == "Batsman 1" &&
            inn.nonStrikerName == "Batsman 2" &&
            inn.currentBowlerName == "Bowler 1"
    }
    /**
     * True while an over has just finished and the bowler for the NEXT over hasn't been chosen
     * yet. Derived from data (not a one-shot UI flag) so leaving the scoring screen and coming
     * back doesn't ask for the bowler again once one was picked: after an over, the innings'
     * current bowler is still whoever bowled the last ball until a different bowler is chosen
     * (the same bowler can't bowl two overs in a row, so a different name = already picked).
     */
    val needsBowlerForNewOver: Boolean by lazy(LazyThreadSafetyMode.NONE) {
        val inn = currentInnings ?: return@lazy false
        if (inn.completedOvers <= 0 || inn.ballsThisOver != 0) return@lazy false
        // Bug fix: a Wide / No-ball as the FIRST ball of a new over leaves ballsThisOver at
        // 0 (it isn't a legal ball), and that ball was bowled by the NEW bowler — so the old
        // "current bowler == bowler of the last ball" test wrongly came out true again and
        // re-opened the mandatory popup. Any delivery already recorded in this over means
        // the new over's bowler has been chosen.
        if (newOverStarted) return@lazy false
        val lastBowler = previousOverBowler ?: return@lazy false
        return@lazy inn.currentBowlerName.isBlank() || inn.currentBowlerName == lastBowler
    }

    /** True once any delivery (legal or not — wides/no-balls included) has been recorded in
     *  the over currently in progress. */
    val newOverStarted: Boolean by lazy(LazyThreadSafetyMode.NONE) {
        val inn = currentInnings ?: return@lazy false
        return@lazy selectedInningsBallEvents.any { it.overNumber == inn.completedOvers }
    }

    /** Bowler who bowled the last ball of the previous (completed) over, if any. */
    val previousOverBowler: String? by lazy(LazyThreadSafetyMode.NONE) {
        val inn = currentInnings ?: return@lazy null
        if (inn.completedOvers <= 0) return@lazy null
        return@lazy selectedInningsBallEvents
            .filter { it.overNumber == inn.completedOvers - 1 }
            .maxByOrNull { it.ballId }?.bowlerName
    }
    val currentInnings: InningsEntity? by lazy(LazyThreadSafetyMode.NONE) {
        if (allInnings.isEmpty()) return@lazy null
        val activeNumber = match?.currentInningsNumber ?: 1
        // req #3: once a Super Over is under way (innings 3+), the 1st/2nd innings tab
        // toggle no longer applies — always show the live Super Over innings directly
        // instead of whatever selectedTabIndex happened to be left on.
        if (activeNumber >= 3) {
            return@lazy allInnings.firstOrNull { it.inningsNumber == activeNumber } ?: allInnings.lastOrNull()
        }
        val targetNum = if (selectedTabIndex == 1) 2 else 1
        return@lazy allInnings.firstOrNull { it.inningsNumber == targetNum }
            ?: allInnings.lastOrNull()
    }

    val liveInnings: InningsEntity? by lazy(LazyThreadSafetyMode.NONE) {
        if (allInnings.isEmpty()) return@lazy null
        val activeNumber = match?.currentInningsNumber ?: 1
        return@lazy allInnings.firstOrNull { it.inningsNumber == activeNumber }
            ?: allInnings.lastOrNull()
    }

    val isCurrentInningsLive: Boolean by lazy(LazyThreadSafetyMode.NONE) {
        val curr = currentInnings ?: return@lazy false
        val live = liveInnings ?: return@lazy false
        return@lazy curr.inningsNumber == live.inningsNumber && match?.isCompleted == false && !curr.isCompleted
    }

    val selectedInningsBallEvents: List<BallEventEntity> by lazy(LazyThreadSafetyMode.NONE) {
        val innId = currentInnings?.inningsId ?: return@lazy emptyList()
        return@lazy allBallEvents[innId] ?: emptyList()
    }

    val currentOverBalls: List<BallEventEntity> by lazy(LazyThreadSafetyMode.NONE) {
        val inn = currentInnings ?: return@lazy emptyList()
        return@lazy selectedInningsBallEvents.filter { it.overNumber == inn.completedOvers }
    }

    /** The chosen players of [team]; empty when nobody chose the team. */
    private fun chosenFor(team: String?): List<String> {
        val m = match ?: return emptyList()
        val names = when {
            team == null -> null
            PlayerIdentity.keyPart(team) == PlayerIdentity.keyPart(m.teamAName) -> lineup?.teamA
            PlayerIdentity.keyPart(team) == PlayerIdentity.keyPart(m.teamBName) -> lineup?.teamB
            else -> null
        }
        return names.orEmpty().filter { it.isNotBlank() }
    }

    /** For "Correct a name": everyone of [team] in the score, and everyone chosen for it. */
    fun namesInScore(team: String): List<String> = MatchRename.names(allInnings, allBallEvents, team)
    fun chosenNames(team: String): List<String> = chosenFor(team)

    /** Who can bat / bowl and field in this innings: the chosen players, else the saved team. */
    val battingNames: List<String> by lazy(LazyThreadSafetyMode.NONE) { chosenFor(currentInnings?.battingTeam).ifEmpty { battingSquadPlayerNames } }
    val bowlingNames: List<String> by lazy(LazyThreadSafetyMode.NONE) { chosenFor(currentInnings?.bowlingTeam).ifEmpty { bowlingSquadPlayerNames } }
    /** Every name used before is only offered when there is neither a chosen nor a saved team. */
    private val anyBatter: Boolean get() = chosenFor(currentInnings?.battingTeam).isEmpty() && currentInnings?.battingSquadId == null
    private val anyBowler: Boolean get() = chosenFor(currentInnings?.bowlingTeam).isEmpty() && currentInnings?.bowlingSquadId == null

    val existingBowlers: List<String> by lazy(LazyThreadSafetyMode.NONE) {
        val balls = selectedInningsBallEvents
        val fromBalls = balls.map { it.bowlerName }.filter { it.isNotBlank() }
        val inn = currentInnings
        val current = inn?.currentBowlerName ?: ""
        val set = mutableSetOf<String>()
        if (current.isNotBlank()) set.add(current)
        set.addAll(fromBalls)
        set.addAll(bowlingNames)
        // req #1: "the dropdown just like we have for Squad" even when this match has no
        // saved squad linked — fall back to every name ever typed anywhere in the app so a
        // name only has to be typed once, ever. Only when there's genuinely no squad linked
        // to the bowling side, though — otherwise every name ever typed across every match/
        // squad in the whole app leaked into a squad-linked match's own bowler picker (bug:
        // picking Squad 3 + Squad 4 for a match still offered Squad 1/2's players too).
        if (anyBowler) set.addAll(recentPlayerNames)
        // req #2: "the same bowler can't bowl the continuous overs" — once their over has
        // completed and the new over hasn't started yet (no ball bowled), they must not be
        // offered again for the very next over. While their own over is still IN progress,
        // though, they stay in the list — that's what lets a mis-typed bowler name be
        // corrected mid-over via the manual "Change Bowler" button without this rule
        // getting in the way.
        // Only the bowler of the PREVIOUS over is excluded, and only until the new over has
        // started — a wide/no-ball as the new over's first ball leaves ballsThisOver at 0,
        // which used to hide the new bowler from their own list.
        val prev = previousOverBowler
        val justFinishedOwnOver = inn != null && inn.completedOvers > 0 &&
            inn.ballsThisOver == 0 && !newOverStarted
        if (justFinishedOwnOver && prev != null && prev.isNotBlank()) {
            set.remove(prev)
        }
        return@lazy set.toList()
    }

    /** Fielding side, offered as catcher / wicketkeeper / run-out fielder in the Wicket dialog. */
    val fielderNames: List<String> by lazy(LazyThreadSafetyMode.NONE) {
        val inn = currentInnings ?: return@lazy emptyList()
        val balls = selectedInningsBallEvents
        val names = linkedSetOf<String>()
        names += bowlingNames
        names += inn.currentBowlerName
        balls.forEach { names += it.bowlerName; names += it.fielderName; names += it.fielder2Name }
        // Same "no saved squad" fallback as existingBowlers — minus this innings' batsmen.
        if (anyBowler) {
            val batting = outBatsmanNames + inn.strikerName + inn.nonStrikerName + battingNames
            names += recentPlayerNames.filter { it !in batting }
        }
        return@lazy names.filter { it.isNotBlank() }
    }

    /** Names of batsmen already dismissed this innings, so they aren't offered again. */
    val outBatsmanNames: Set<String> by lazy(LazyThreadSafetyMode.NONE) {
        selectedInningsBallEvents
        .filter { it.isWicket }
        .map { ScorecardCalculator.dismissedName(it) }
        .filter { it.isNotBlank() }
        .toSet()
    }

    /** Squad players not currently batting and not yet out — offered as "incoming batsman" chips. */
    val availableIncomingBatsmen: List<String> by lazy(LazyThreadSafetyMode.NONE) {
        val inn = currentInnings
        val onCrease = setOfNotNull(inn?.strikerName, inn?.nonStrikerName)
        // req #1: same "no saved squad" fallback as existingBowlers above — remembered
        // names are still excluded if they're already batting or already out this innings.
        // Bug fix: only fall back to the app-wide recent-names set when the batting side
        // has no squad actually linked — a linked squad's own roster shouldn't be diluted
        // with players from every other squad/match ever scored on this device.
        val pool = battingNames.toSet() + (if (anyBatter) recentPlayerNames else emptySet())
        return@lazy pool.filter { it !in onCrease && it !in outBatsmanNames }
    }

    val overSummaries: List<OverSummary> by lazy(LazyThreadSafetyMode.NONE) {
        val balls = selectedInningsBallEvents
        if (balls.isEmpty()) return@lazy emptyList()

        val grouped = balls.groupBy { it.overNumber }.toSortedMap()
        val summaries = mutableListOf<OverSummary>()
        var runAccumulator = 0
        var wicketAccumulator = 0

        for ((overNum, overBalls) in grouped) {
            val runs = overBalls.sumOf { it.runsScored + it.extraRuns }
            val wickets = overBalls.count { it.isWicket }
            runAccumulator += runs
            wicketAccumulator += wickets
            val bowler = overBalls.firstOrNull()?.bowlerName ?: "Bowler"

            summaries.add(
                OverSummary(
                    overNumber = overNum + 1,
                    bowlerName = bowler,
                    runsInOver = runs,
                    wicketsInOver = wickets,
                    cumulativeRuns = runAccumulator,
                    cumulativeWickets = wicketAccumulator,
                    balls = overBalls
                )
            )
        }
        return@lazy summaries
    }

    /** Delegates to [ScorecardCalculator] (shared with the Match Dashboard). Run-out fix:
     *  the batsman shown as out is the one actually dismissed, not whoever was on strike. */
    val batsmanStats: List<BatsmanStat> by lazy(LazyThreadSafetyMode.NONE) {
        val inn = currentInnings ?: return@lazy emptyList()
        return@lazy ScorecardCalculator.battingLines(inn, selectedInningsBallEvents).map { line ->
            BatsmanStat(
                name = line.name,
                runs = line.runs,
                ballsFaced = line.balls,
                fours = line.fours,
                sixes = line.sixes,
                strikeRate = line.strikeRate,
                dismissalInfo = line.dismissal
            )
        }
    }

    /** Run-outs are no longer credited to the bowler as wickets. */
    val bowlerStats: List<BowlerStat> by lazy(LazyThreadSafetyMode.NONE) {
        ScorecardCalculator.bowlingLines(selectedInningsBallEvents).map { line ->
        BowlerStat(
            name = line.name,
            oversBowled = line.overs,
            maidens = line.maidens,
            runsConceded = line.runs,
            wickets = line.wickets,
            economy = line.economy
        )
    }
    }

    /** Last ball of the live innings, for the Undo button. */
    val lastBall: BallEventEntity?
        get() = liveInnings?.let { allBallEvents[it.inningsId] }?.maxByOrNull { it.ballId }

    /** Wickets that end the innings: one fewer than the players per side, 2 in a Super Over. */
    val maxWickets: Int
        get() = if (currentInnings?.isSuperOver == true) 2 else (match?.playersPerTeam ?: 11) - 1

    /** True when the next wicket is the last one: nobody comes in after it. */
    val isLastWicket: Boolean get() = (currentInnings?.wickets ?: 0) + 1 >= maxWickets

    /** Runs an over still needed by the chasing side. */
    val requiredRate: Double?
        get() {
            val balls = ballsRemaining ?: return null
            val runs = runsNeeded ?: return null
            return if (balls <= 0) null else runs * 6.0 / balls
        }

    /** The bowler now bowling, once they have bowled a ball. */
    val currentBowlerFigures: BowlerStat?
        get() = currentInnings?.let { inn -> bowlerStats.firstOrNull { it.name == inn.currentBowlerName } }

    val oversDisplay: String
        get() {
            val inn = currentInnings ?: return "0.0"
            return "${inn.completedOvers}.${inn.ballsThisOver}"
        }

    val runRate: Double
        get() {
            val inn = currentInnings ?: return 0.0
            val ballsBowled = inn.completedOvers * 6 + inn.ballsThisOver
            if (ballsBowled == 0) return 0.0
            return inn.totalRuns.toDouble() / (ballsBowled / 6.0)
        }

    val target: Int? get() = currentInnings?.target

    val runsNeeded: Int?
        get() {
            val t = target ?: return null
            val inn = currentInnings ?: return null
            return (t - inn.totalRuns).coerceAtLeast(0)
        }

    val ballsRemaining: Int?
        get() {
            val m = match ?: return null
            val inn = currentInnings ?: return null
            // req #3: a Super Over is always exactly 1 over regardless of the match's normal
            // totalOvers.
            val totalBalls = if (inn.isSuperOver) 6 else m.totalOvers * 6
            val bowled = inn.completedOvers * 6 + inn.ballsThisOver
            return (totalBalls - bowled).coerceAtLeast(0)
        }

    /**
     * req #3: "keep an option to start a super over inside the same match" — true once the
     * match has ended with the two innings that just decided it (whichever pair — the normal
     * 1st/2nd innings, or a Super Over pair if one's already been played) tied on runs.
     * Compared straight from the innings data rather than parsed out of [resultSummary] text,
     * so it also naturally re-offers a further Super Over if one itself ends tied too.
     */
    val canStartSuperOver: Boolean by lazy(LazyThreadSafetyMode.NONE) {
        val m = match ?: return@lazy false
        if (!m.isCompleted) return@lazy false
        val lastNum = m.currentInningsNumber
        if (lastNum < 2 || lastNum % 2 != 0) return@lazy false
        val firstOfPair = allInnings.firstOrNull { it.inningsNumber == lastNum - 1 } ?: return@lazy false
        val secondOfPair = allInnings.firstOrNull { it.inningsNumber == lastNum } ?: return@lazy false
        return@lazy firstOfPair.totalRuns == secondOfPair.totalRuns
    }
}

class ScoringViewModel(
    private val repository: CricketRepository,
    private val appContext: Context
) : ViewModel() {

    private var matchId: Long = -1
    private val teamSync by lazy { TeamSyncManager(repository, appContext) }
    private var observeJob: Job? = null
    // Track which innings IDs we're already observing to avoid duplicate observers
    private val observedInningsIds = mutableSetOf<Long>()
    // Track which squad ID currently backs each role, so we only resubscribe when it changes
    // (e.g. when the batting/bowling squads swap between the 1st and 2nd innings)
    private var battingSquadObserveJob: Job? = null
    private var observedBattingSquadId: Long? = null
    private var bowlingSquadObserveJob: Job? = null
    private var observedBowlingSquadId: Long? = null
    private var _lastObservedInningsNumber: Int? = null

    // ---- Cloud Sync (Firestore) ----
    // deviceId tags every push we make so we can recognize (and ignore) it if Firestore
    // echoes it back to our own listener; applyingRemoteSnapshot suppresses the push that
    // would otherwise fire from the Room Flow updates triggered by applying a remote
    // snapshot, which would otherwise just bounce the same state back and forth forever.
    //
    // Must be STABLE per device (see CloudDeviceIdStore) rather than a fresh UUID per
    // ViewModel instance — otherwise this device can't recognize its own earlier pushes
    // (e.g. the initial snapshot pushed at match creation in MatchSetupViewModel) as "self"
    // once this ViewModel attaches its listener, and ends up replaying that old snapshot
    // back over whatever was just scored locally.
    private val deviceId = CloudDeviceIdStore.getDeviceId(appContext)
    private var cloudListener: ListenerRegistration? = null
    private var roomListener: ListenerRegistration? = null
    private var observedCode: String? = null
    // The copy this screen was opened with may be replaced by the live original, which has the
    // other phone's match id. Remembered so coming back to this screen opens the right one.
    private val replacedMatchIds = mutableMapOf<Long, Long>()
    private var cloudPushJob: Job? = null
    private var applyingRemoteSnapshot = false
    // The most recent snapshot we RECEIVED from the other device (the actual data object, NOT
    // a serialized string — see below). Compared against what we're about to push before every
    // push (see scheduleCloudPush) so that the Room Flow re-emission caused by applying that
    // remote snapshot never gets echoed straight back to Firestore. This is more robust than
    // relying on the applyingRemoteSnapshot flag alone: Room's Flow (InvalidationTracker) emits
    // asynchronously on its own dispatcher, so there's no guarantee that re-emission happens
    // before applyMatchSnapshot's finally block resets the flag — if it happens after, the
    // flag-only guard misses it, and every write ping-pongs between the two devices forever
    // (the "constant loading / can't make a next move / screen jumping tabs" symptom, and also
    // what causes a freshly-entered ball or bowler change on THIS device to appear to "undo
    // itself": the other device echoes back the very state we just sent it, and if we've since
    // moved on to the next ball, applying that echo overwrites it).
    //
    // MUST compare the data objects (BackupSnapshot / MatchEntity / InningsEntity / etc. are
    // all Kotlin data classes, so `==` is a real structural/content comparison) rather than
    // BackupSerializer.toJson() strings — toJson() stamps a fresh `exportedAt =
    // System.currentTimeMillis()` into the output on every single call, so two JSON strings
    // built from identical underlying data are NEVER equal. That silently defeated this guard
    // entirely and was the dominant remaining cause of reverted balls/bowler picks even after
    // deviceId was made stable.
    @Volatile private var lastRemoteSnapshot: BackupSnapshot? = null

    private val _uiState = MutableStateFlow(ScoringUiState())
    val uiState: StateFlow<ScoringUiState> = _uiState.asStateFlow()

    fun loadMatch(matchId: Long, initialInningsId: Long) {
        @Suppress("NAME_SHADOWING")
        val matchId = replacedMatchIds[matchId] ?: matchId
        if (this.matchId != matchId) _uiState.value = ScoringUiState()
        this.matchId = matchId
        observedInningsIds.clear()
        val myTeam = DeviceMatchRoleStore.getMyTeam(appContext, matchId)
        _uiState.value = _uiState.value.copy(myTeam = myTeam, myDeviceId = deviceId)
        refreshRecentPlayerNames()
        refreshLineup()
        observeMatchData()
    }

    /** req #1: pulls the latest remembered-names set (see RecentPlayersStore) into
     *  [ScoringUiState.recentPlayerNames] — that Context-reading store lives here on the
     *  ViewModel, not on the plain data class, so this is how the dropdown lists in
     *  ScoringUiState actually see new names right after they're typed. */
    private fun refreshRecentPlayerNames() {
        _uiState.value = _uiState.value.copy(recentPlayerNames = RecentPlayersStore.getAll(appContext))
    }

    /** Names typed in a test match are not offered in real ones. */
    private fun rememberNames(names: List<String>) {
        if (_uiState.value.match?.isTest != true) RecentPlayersStore.addNames(appContext, names)
    }

    /** Where this match is mirrored live — see [MatchEntity.liveCode]. */
    private fun liveCodeOf(match: MatchEntity): String =
        match.shareCode ?: match.liveCode ?: CloudSync.localLiveCode(deviceId, match.matchId)

    /** (Re)attaches the Firestore listeners for this match: its live state, and who may score.
     *  One-phone matches listen too, so that a phone that was off notices another one took over. */
    private fun attachCloudSyncIfNeeded(match: MatchEntity) {
        if (match.isCompleted && match.shareCode == null) return
        val code = liveCodeOf(match)
        if (code == observedCode) return
        runCatching {
            cloudListener?.remove()
            roomListener?.remove()
            observedCode = code
            roomListener = CloudSync.listenRoom(code) { info ->
                val hadControl = _uiState.value.canEditScore
                _uiState.value = _uiState.value.copy(room = info)
                // Just became the scorer again: make sure the cloud has this phone's state.
                if (!hadControl && _uiState.value.canEditScore) scheduleCloudPush()
            }
            cloudListener = CloudSync.listen(code, deviceId) { snapshot ->
                viewModelScope.launch {
                    val incoming = snapshot.matches.firstOrNull() ?: return@launch
                    val current = repository.getMatch(matchId)
                    if (current != null && current.createdAt != incoming.createdAt) {
                        // The shared match moved on to its next match: store it (as always),
                        // but this screen stays on the match it was opened with.
                        if (current.shareCode != null && !isSnapshotAlreadyApplied(snapshot)) {
                            repository.applyMatchSnapshot(snapshot)
                        }
                        return@launch
                    }
                    // req: "flickering issue after scanning the QR code ... lock the device and
                    // open it again to continue" — RoomsViewModel keeps its own Firestore
                    // listener on this exact same document alive for as long as Room Detail
                    // stays on the back stack underneath Scoring, so two independent listeners
                    // can both fire for the very same remote update. Applying it twice causes a
                    // redundant Room write whose Flow emission scheduleCloudPush() could misread
                    // as a genuine local edit and push straight back. Comparing against what's
                    // ACTUALLY in the local DB right now closes that race.
                    if (isSnapshotAlreadyApplied(snapshot)) {
                        lastRemoteSnapshot = snapshot
                        return@launch
                    }
                    applyingRemoteSnapshot = true
                    try {
                        // Recorded BEFORE applying so the guard is in place no matter when
                        // Room's Flow observers happen to react to the write.
                        lastRemoteSnapshot = snapshot
                        repository.applyMatchSnapshot(snapshot)
                    } finally {
                        applyingRemoteSnapshot = false
                    }
                    if (incoming.matchId != matchId) switchToMatch(incoming.matchId)
                }
            }
        }
    }

    private fun switchToMatch(newMatchId: Long) {
        replacedMatchIds[matchId] = newMatchId
        observedCode = null
        loadMatch(newMatchId, 0L)
    }

    /**
     * "Score from this phone" (req: "what if the mobile goes dead without battery in the
     * middle of the match"): fetches the latest score and makes this phone the scorer.
     */
    fun takeOverScoring() {
        val match = _uiState.value.match ?: return
        if (_uiState.value.takeoverInProgress) return
        _uiState.value = _uiState.value.copy(takeoverInProgress = true, takeoverError = null)
        viewModelScope.launch {
            runCatching {
                ScoringTakeover(repository, appContext).takeOver(liveCodeOf(match), match.createdAt)
            }.onSuccess { id ->
                _uiState.value = _uiState.value.copy(takeoverInProgress = false, myTeam = null)
                if (id != matchId) switchToMatch(id)
            }.onFailure {
                _uiState.value = _uiState.value.copy(takeoverInProgress = false, takeoverError = it.message)
            }
        }
    }

    /** Pull down to refresh: the scorer uploads this phone's score again; a view-only phone
     *  fetches the latest score. Never replaces the scorer's own score. */
    fun refresh() {
        val match = _uiState.value.match ?: return
        if (_uiState.value.refreshing) return
        _uiState.value = _uiState.value.copy(refreshing = true)
        viewModelScope.launch {
            if (_uiState.value.canEditScore) {
                scheduleCloudPush()
                delay(600)
            } else {
                withTimeoutOrNull(15_000L) {
                    runCatching {
                        val latest = CloudSync.fetchSnapshot(liveCodeOf(match)) ?: return@runCatching
                        val incoming = latest.matches.firstOrNull()
                        if (incoming?.createdAt == match.createdAt && incoming.matchId == matchId &&
                            !isSnapshotAlreadyApplied(latest)
                        ) {
                            lastRemoteSnapshot = latest
                            repository.applyMatchSnapshot(latest)
                        }
                    }
                }
            }
            _uiState.value = _uiState.value.copy(refreshing = false)
        }
    }

    fun clearTakeoverError() {
        _uiState.value = _uiState.value.copy(takeoverError = null)
    }

    /** True when [snapshot]'s match/innings/ball data already matches what's stored locally for
     *  this match — see the flicker-fix comment at the [CloudSync.listen] call site above.
     *  Compares as sets (order-independent) so incidental list-ordering differences between the
     *  incoming JSON and a fresh DB read never cause a false "different" result; squads/players
     *  are deliberately not compared since they don't change ball-to-ball and this check only
     *  needs to be conservative about skipping (a false "different" just costs one redundant,
     *  harmless re-apply — never skips a real change). */
    private suspend fun isSnapshotAlreadyApplied(snapshot: BackupSnapshot): Boolean {
        val incomingMatch = snapshot.matches.firstOrNull() ?: return false
        val local = repository.getSnapshotForMatch(incomingMatch.matchId)
        return local.matches.toSet() == snapshot.matches.toSet() &&
            local.innings.toSet() == snapshot.innings.toSet() &&
            local.ballEvents.toSet() == snapshot.ballEvents.toSet()
    }

    /** Debounced push of the current local state to Firestore so rapid taps (e.g. undo then
     *  re-score) collapse into one write instead of one per intermediate emission.
     *
     *  Short delay (150ms, down from an earlier 400ms): now that every user action is a
     *  single atomic DB write (see recordBall/undoBall/finishInningsAtomic above), there's
     *  no burst of redundant emissions per tap to debounce away — just enough of a window to
     *  collapse genuinely-rapid double-taps, so the other device sees each ball/undo pushed
     *  out almost immediately instead of visibly lagging behind. */
    private fun scheduleCloudPush() {
        // Team page / web History: keep the match's published copy current (debounced, and
        // run on an app-level scope so it survives leaving this screen).
        if (matchId > 0) TeamSyncManager.schedulePublish(teamSync, matchId)
        val state = _uiState.value
        val match = state.match ?: return
        if (applyingRemoteSnapshot) return
        // Someone else's match, or another phone is the scorer: nothing of ours to upload.
        // (pushSnapshot checks again on the server, in case this phone doesn't know yet.)
        if (match.shareCode == null && !state.canEditScore) return
        val code = liveCodeOf(match)
        val id = matchId
        cloudPushJob?.cancel()
        // App-level scope: the last ball still gets uploaded when the user leaves this screen
        // right away, and while offline it keeps retrying until the connection is back.
        cloudPushJob = pushScope.launch {
            delay(150)
            var wait = 3_000L
            repeat(60) {
                val done = runCatching {
                    // One upload at a time and never cancelled halfway, so an older state can't
                    // arrive after a newer one. The state is read inside the lock.
                    pushMutex.withLock {
                        withContext(NonCancellable) {
                            val snapshot = repository.getSnapshotForMatch(id)
                            // Exactly what we just received from the other device — that's an
                            // echo, not a real local change. Skipping it breaks the infinite
                            // apply-remote -> Flow re-emits -> push -> other device applies loop
                            // at its root. Structural equality, not a serialized-string
                            // comparison — see lastRemoteSnapshot.
                            if (snapshot != lastRemoteSnapshot) {
                                CloudSync.pushSnapshot(code, snapshot, deviceId)
                                // The cloud has moved past what we received. Forget it, or an
                                // Undo back to exactly that state would look like an echo and
                                // never reach the other phones.
                                lastRemoteSnapshot = null
                            }
                        }
                    }
                }.isSuccess
                ensureActive()
                if (done) return@launch
                delay(wait)
                wait = minOf(wait * 2, 60_000L)
            }
        }
    }

    override fun onCleared() {
        super.onCleared()
        cloudListener?.remove()
        roomListener?.remove()
    }

    private companion object {
        val pushScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val pushMutex = Mutex()

        /** Matches "Who's playing?" was already asked for since the app started. */
        val askedPlayers = mutableSetOf<Long>()
    }

    /** Reads who was chosen for this match: when it opens, and after "Who's playing?" was changed. */
    fun refreshLineup() {
        viewModelScope.launch {
            val match = repository.getMatch(matchId) ?: return@launch
            val key = TeamHub.matchKey(match.createdAt, match.teamAName, match.teamBName)
            suspend fun read() = if (match.isTest) TestLineups.get(appContext, match.matchId) else MatchPlayersHub.cached()[key]
            var lineup = read()
            // Chosen on another phone (a shared match): this phone may not have it yet.
            if (lineup == null && !match.isTest && !match.isCompleted) {
                withTimeoutOrNull(8_000L) { runCatching { MatchPlayersHub.refresh() } }
                lineup = read()
            }
            if (match.matchId == matchId) _uiState.value = _uiState.value.copy(lineup = lineup)
        }
    }

    /** This match with its squads and player merges, for "Who played?". */
    suspend fun matchForPlayers(): BackupSnapshot? = _uiState.value.match?.let {
        repository.getSnapshotForMatch(it.matchId).copy(playerMerges = repository.getPlayerMerges())
    }

    suspend fun suggestPlayers(match: MatchEntity) = AllMatches.suggestion(repository, appContext, match)

    /** Ask "Who's playing?" now? Once, when a match starts and nobody has selected the teams yet. */
    suspend fun shouldAskPlayers(): Boolean {
        val s = _uiState.value
        val match = s.match ?: return false
        if (match.isTest || !s.canEditScore || match.isCompleted || match.currentInningsNumber != 1) return false
        if (repository.getSnapshotForMatch(match.matchId).ballEvents.isNotEmpty() || !askedPlayers.add(match.matchId)) return false
        return MatchPlayersHub.cached()[TeamHub.matchKey(match.createdAt, match.teamAName, match.teamBName)] == null
    }

    /** The scorer, and any Admin / Manager, may say who played. */
    fun canEditPlayers(): Boolean = _uiState.value.match?.isTest != true && (_uiState.value.canEditScore || UserProfileStore.isAdminSession(appContext) ||
        UserProfileStore.cachedRole(appContext)?.canPublish == true)

    /** "Correct a name": only the phone that is scoring, or it would be overwritten by the one that is. */
    fun canCorrectNames(): Boolean = _uiState.value.let { s -> s.canEditScore && s.match != null && (!s.match.isCompleted || canDelete()) }

    /** Who a wrong name can be: the team's own players, and those of other teams. */
    suspend fun nameChoices(team: String): List<TeamPicker.Option> = PlayerPool.load(repository, appContext).let { pool ->
        TeamPicker.options(pool.players, pool.merges, team).filter { it.blocked == null }
    }

    /** [from] of [team] was really [to], in this whole match. [onDone]: what went wrong, null = done. */
    fun correctName(team: String, from: String, to: String, onDone: (String?) -> Unit) {
        val match = _uiState.value.match ?: return
        if (!canCorrectNames()) { onDone("Only the phone that is scoring can correct names."); return }
        viewModelScope.launch {
            val problem = runCatching {
                repository.renameInMatch(match.matchId, team, from, to)?.let { return@runCatching it }
                val key = TeamHub.matchKey(match.createdAt, match.teamAName, match.teamBName)
                // The list of who is playing, too.
                val old = if (match.isTest) TestLineups.get(appContext, match.matchId) else MatchPlayersHub.cached()[key]
                if (old != null) {
                    val a = PlayerIdentity.keyPart(team) == PlayerIdentity.keyPart(match.teamAName)
                    val new = if (a) old.copy(teamA = old.teamA?.let { MatchRename.apply(it, from, to) })
                        else old.copy(teamB = old.teamB?.let { MatchRename.apply(it, from, to) })
                    if (new != old) {
                        if (match.isTest) TestLineups.save(appContext, match.matchId, new) else MatchPlayersHub.save(key, new.teamA, new.teamB)
                    }
                }
                rememberNames(listOf(to))
                refreshRecentPlayerNames()
                refreshLineup()
                if (!match.isTest) {
                    // The uploads look at the score only; without this they would not notice new names.
                    UserProfileStore.setPublishedFingerprints(appContext, UserProfileStore.publishedFingerprints(appContext) - key)
                    UserProfileStore.setArchivedFingerprints(appContext, UserProfileStore.archivedFingerprints(appContext) - key)
                    // A player of another team: what they do here counts for them (see TeamPicker).
                    val same = nameChoices(team).filter { PlayerIdentity.keyPart(it.name) == PlayerIdentity.keyPart(to) }
                    same.singleOrNull()?.link?.let { link ->
                        teamSync.linkPlayers(listOf(link))
                        pushScope.launch { runCatching { teamSync.syncMergesNow() } }
                    }
                }
                scheduleCloudPush()
                null
            }.getOrElse { "Couldn't change the name. Try again." }
            onDone(problem)
        }
    }

    /** An Admin can delete any match right from its own page. */
    fun canDelete(): Boolean = TestMode.isAdmin(appContext)

    /** Goes on in the background; [onDone] says what went wrong, null = deleted. */
    fun deleteMatch(onDone: (String?) -> Unit) {
        val match = _uiState.value.match ?: return
        if (!canDelete()) return
        cloudListener?.remove()
        roomListener?.remove()
        observeJob?.cancel()
        cloudPushJob?.cancel()
        // After an upload that is under way, which would put the match back.
        val job = pushScope.async { pushMutex.withLock { runCatching { MatchDeletion.delete(appContext, repository, match) }.exceptionOrNull() } }
        viewModelScope.launch {
            val problem = job.await()
            // Still there: follow it again.
            if (problem != null) { observedCode = null; loadMatch(match.matchId, 0L) }
            onDone(problem?.let { describeCloudError(it) })
        }
    }

    // ---- Rooms ----

    /** True when [shareCode] belongs to a Room THIS device currently belongs to — used to show
     *  an Exit Room shortcut right here on the Scoring screen (req: the person entering the
     *  score has to leave the ground mid-match, and needs a fast way out for the next device
     *  to take over). */
    fun isActiveRoomMatch(shareCode: String?): Boolean {
        if (shareCode == null) return false
        return RoomStore.getActiveRoom(appContext)?.roomCode == shareCode
    }

    /** req: "an Exit button to exit from the room" reachable from the Scoring screen itself.
     *  Frees this device's slot (best-effort — see [CloudSync.exitRoom]) and clears its local
     *  room membership; the caller navigates back to Home afterwards since this device is no
     *  longer part of the room. */
    fun exitRoom() {
        val active = RoomStore.getActiveRoom(appContext) ?: return
        RoomStore.clearActiveRoom(appContext)
        viewModelScope.launch {
            runCatching { CloudSync.exitRoom(active.roomCode, deviceId, active.slot) }
        }
    }

    private fun observeMatchData() {
        observeJob?.cancel()
        observeJob = viewModelScope.launch {
            // Observe innings list changes
            launch {
                repository.observeInningsForMatch(matchId).collect { inningsList ->
                    // Subscribe to ball events for any innings we haven't observed yet
                    for (inn in inningsList) {
                        if (inn.inningsId !in observedInningsIds) {
                            observedInningsIds.add(inn.inningsId)
                            launch {
                                repository.observeBallEvents(inn.inningsId).collect { events ->
                                    val map = _uiState.value.allBallEvents.toMutableMap()
                                    map[inn.inningsId] = events
                                    _uiState.value = _uiState.value.copy(allBallEvents = map)
                                    scheduleCloudPush()
                                }
                            }
                        }
                    }

                    // Auto-switch to 2nd innings tab only once when 2nd innings first appears
                    val has2ndInnings = inningsList.any { it.inningsNumber == 2 }
                    val shouldAutoSwitch = has2ndInnings && !_uiState.value.hasAutoSwitchedToSecondInnings
                    val newTabIndex = if (shouldAutoSwitch) 1 else _uiState.value.selectedTabIndex

                    _uiState.value = _uiState.value.copy(
                        allInnings = inningsList,
                        selectedTabIndex = newTabIndex,
                        hasAutoSwitchedToSecondInnings = if (shouldAutoSwitch) true else _uiState.value.hasAutoSwitchedToSecondInnings,
                        isLoading = false
                    )
                    scheduleCloudPush()

                    // Subscribe to squad player lists for the live innings' batting/bowling squads.
                    // Always re-evaluate by clearing the cached IDs so the swap between innings
                    // (where batting and bowling squads exchange roles) is always picked up.
                    val activeNumber = _uiState.value.match?.currentInningsNumber ?: 1
                    val live = inningsList.firstOrNull { it.inningsNumber == activeNumber } ?: inningsList.lastOrNull()
                    // Force re-subscribe by resetting cached IDs when the live innings changes
                    if (live?.inningsNumber != _lastObservedInningsNumber) {
                        _lastObservedInningsNumber = live?.inningsNumber
                        observedBattingSquadId = null
                        observedBowlingSquadId = null
                    }
                    observeSquadPlayers(live?.battingSquadId, isBattingSquad = true)
                    observeSquadPlayers(live?.bowlingSquadId, isBattingSquad = false)
                }
            }

            // Observe match changes separately
            launch {
                repository.observeMatch(matchId).collect { match ->
                    if (match == null) return@collect
                    // req #4: mirror resultSummary directly (no "sticky" fallback to the
                    // previous message). The old fallback kept showing the "Match Complete"
                    // card — hiding every scoring button — even after undoLastBall() cleared
                    // resultSummary and reopened the match, because it always preferred
                    // whatever matchCompleteMessage used to be over the new null. That forced
                    // the user back to the home screen and into the match again just to get
                    // the run buttons back. Tying it straight to resultSummary means the
                    // scoring UI reappears the instant the match is reopened.
                    _uiState.value = _uiState.value.copy(
                        match = match,
                        matchCompleteMessage = match.resultSummary,
                        isLoading = false
                    )
                    attachCloudSyncIfNeeded(match)
                    scheduleCloudPush()
                }
            }
        }
    }

    private fun observeSquadPlayers(squadId: Long?, isBattingSquad: Boolean) {
        val currentlyObserved = if (isBattingSquad) observedBattingSquadId else observedBowlingSquadId
        if (squadId == currentlyObserved) return

        if (isBattingSquad) {
            battingSquadObserveJob?.cancel()
            observedBattingSquadId = squadId
        } else {
            bowlingSquadObserveJob?.cancel()
            observedBowlingSquadId = squadId
        }

        if (squadId == null) {
            _uiState.value = if (isBattingSquad) {
                _uiState.value.copy(battingSquadPlayerNames = emptyList())
            } else {
                _uiState.value.copy(bowlingSquadPlayerNames = emptyList())
            }
            return
        }

        val job = viewModelScope.launch {
            repository.observePlayersForSquad(squadId).collect { players ->
                val names = players.map { it.name }
                _uiState.value = if (isBattingSquad) {
                    _uiState.value.copy(battingSquadPlayerNames = names)
                } else {
                    _uiState.value.copy(bowlingSquadPlayerNames = names)
                }
            }
        }
        if (isBattingSquad) battingSquadObserveJob = job else bowlingSquadObserveJob = job
    }

    fun selectInningsTab(tabIndex: Int) {
        _uiState.value = _uiState.value.copy(selectedTabIndex = tabIndex)
        // When the user manually switches tabs, refresh the squad player lists
        // for whichever innings is now being viewed (batting/bowling squads swap between innings)
        val innings = _uiState.value.allInnings.firstOrNull {
            it.inningsNumber == tabIndex + 1
        } ?: return
        observeSquadPlayers(innings.battingSquadId, isBattingSquad = true)
        observeSquadPlayers(innings.bowlingSquadId, isBattingSquad = false)
    }

    fun selectSubTab(subTabIndex: Int) {
        _uiState.value = _uiState.value.copy(selectedSubTab = subTabIndex)
    }

    fun updateBatsmanNames(strikerName: String, nonStrikerName: String) {
        // req #1: remember whatever was typed here (a no-op for names already in the store)
        // so it's offered as a dropdown suggestion everywhere from now on.
        rememberNames(listOf(strikerName, nonStrikerName))
        refreshRecentPlayerNames()
        viewModelScope.launch {
            val liveInn = fetchLiveInnings() ?: return@launch
            val updated = liveInn.copy(
                strikerName = strikerName.ifBlank { liveInn.strikerName },
                nonStrikerName = nonStrikerName.ifBlank { liveInn.nonStrikerName }
            )
            repository.updateInnings(updated)
        }
    }

    /** The two batters change ends, e.g. after a mistake in who was on strike. */
    fun swapStrike() {
        viewModelScope.launch {
            val inn = fetchLiveInnings() ?: return@launch
            if (inn.isCompleted) return@launch
            repository.updateInnings(
                inn.copy(
                    strikerName = inn.nonStrikerName, nonStrikerName = inn.strikerName,
                    strikerBatsmanNumber = inn.nonStrikerBatsmanNumber, nonStrikerBatsmanNumber = inn.strikerBatsmanNumber
                )
            )
        }
    }

    /** For the "match complete" card. */
    suspend fun playerOfTheMatch(): PlayerStatsCalculator.PlayerAward? =
        _uiState.value.match?.let { MatchCards.load(repository, it).playerOfTheMatch }

    fun updateBowlerName(bowlerName: String) {
        rememberNames(listOf(bowlerName))
        refreshRecentPlayerNames()
        viewModelScope.launch {
            val liveInn = fetchLiveInnings() ?: return@launch
            val updated = liveInn.copy(
                currentBowlerName = bowlerName.ifBlank { liveInn.currentBowlerName }
            )
            repository.updateInnings(updated)
        }
    }

    /**
     * Confirms the "new innings" opener picker (req #2): sets striker, non-striker, and
     * opening bowler for the innings that was just started, all in one write, and clears
     * the one-time prompt flag.
     */
    fun confirmOpeningPlayers(strikerName: String, nonStrikerName: String, bowlerName: String) {
        rememberNames(listOf(strikerName, nonStrikerName, bowlerName))
        refreshRecentPlayerNames()
        viewModelScope.launch {
            val liveInn = fetchLiveInnings() ?: return@launch
            val updated = liveInn.copy(
                strikerName = strikerName.ifBlank { liveInn.strikerName },
                nonStrikerName = nonStrikerName.ifBlank { liveInn.nonStrikerName },
                currentBowlerName = bowlerName.ifBlank { liveInn.currentBowlerName }
            )
            repository.updateInnings(updated)
            _uiState.value = _uiState.value.copy(openingPlayersPromptForInnings = null)
        }
    }

    /** Dismisses the opener-picker dialog without changing anything (keeps the placeholders). */
    fun dismissOpeningPlayersPrompt() {
        _uiState.value = _uiState.value.copy(openingPlayersPromptForInnings = null)
    }

    /**
     * Manually overrides the target for the live (2nd) innings. Useful when the first
     * innings' score wasn't entered ball-by-ball in the app, so the auto-computed
     * "1st innings total + 1" target never got set correctly — the team already knows
     * what they need to chase and can enter it directly.
     */
    fun setManualTarget(target: Int) {
        viewModelScope.launch {
            val liveInn = fetchLiveInnings() ?: return@launch
            if (liveInn.isCompleted) return@launch
            repository.updateInnings(liveInn.copy(target = target))
        }
    }

    /** Set while a ball is being saved, so a second tap can't record it twice. */
    private var savingBall = false
    private var lastRunTapAt = 0L

    fun recordRuns(runs: Int) {
        // Two taps this close together are one shaky finger, not two balls.
        val now = System.currentTimeMillis()
        if (now - lastRunTapAt < 350L) return
        lastRunTapAt = now
        applyDelivery(runs = runs, extraType = ExtraType.NONE, extraRuns = 0, wicketType = WicketType.NONE, isWicket = false)
    }

    /**
     * "OT" button: one legal delivery where [totalRuns] (runs run + overthrows, 1..10) are all
     * credited to the striker — not to extras. Strike changes on an odd total, like any runs.
     */
    fun recordOverthrow(totalRuns: Int) {
        applyDelivery(
            runs = totalRuns, extraType = ExtraType.NONE, extraRuns = 0,
            wicketType = WicketType.NONE, isWicket = false, isOverthrow = true
        )
    }

    fun recordExtra(extraType: ExtraType, additionalRuns: Int) {
        // Laws of Cricket: only a Wide / No-ball carries the automatic 1-run penalty. Byes and
        // leg-byes are just the runs actually run (or 4 if they reach the boundary) — so "4
        // byes" is 4, not 1 + 4 = 5 as it used to be.
        val penalty = if (extraType == ExtraType.WIDE || extraType == ExtraType.NO_BALL) 1 else 0
        applyDelivery(runs = additionalRuns, extraType = extraType, extraRuns = penalty, wicketType = WicketType.NONE, isWicket = false)
    }

    fun recordPenalty(penaltyRuns: Int) {
        applyDelivery(runs = 0, extraType = ExtraType.PENALTY, extraRuns = penaltyRuns, wicketType = WicketType.NONE, isWicket = false)
    }

    fun recordWicket(
        wicketType: WicketType,
        runsCompleted: Int = 0,
        newBatsmanName: String = "",
        dismissedEnd: DismissedEnd = DismissedEnd.STRIKER,
        incomingAtStrikerEnd: Boolean = true,
        fielderName: String = "",
        fielder2Name: String = ""
    ) {
        rememberNames(listOf(newBatsmanName, fielderName, fielder2Name))
        refreshRecentPlayerNames()
        // Only a run-out can dismiss the non-striker; every other mode is always the striker.
        val end = if (wicketType == WicketType.RUN_OUT) dismissedEnd else DismissedEnd.STRIKER
        applyDelivery(
            runs = if (wicketType == WicketType.RUN_OUT) runsCompleted else 0,
            extraType = ExtraType.NONE,
            extraRuns = 0,
            wicketType = wicketType,
            isWicket = true,
            incomingBatsmanName = newBatsmanName,
            dismissedEnd = end,
            incomingAtStrikerEnd = if (wicketType == WicketType.RUN_OUT) incomingAtStrikerEnd else true,
            fielderName = if (wicketType.needsFielder) fielderName.trim() else "",
            fielder2Name = if (wicketType == WicketType.RUN_OUT) fielder2Name.trim() else ""
        )
    }

    /**
     * Manually ends the current (live) innings right now, regardless of overs/wickets —
     * for local games where the full XI is never on the field so "all out" may never
     * naturally trigger, or the side simply wants to declare / stop early.
     *
     * [manualRuns] / [manualWickets], when provided, override the app-tracked score with
     * the actual final score before completing — for games where the balls weren't all
     * entered live in the app. Whatever score is saved here is what decides the match
     * result (and, for the 1st innings, what the 2nd innings' target is computed from).
     */
    fun completeInningsManually(manualRuns: Int? = null, manualWickets: Int? = null) {
        viewModelScope.launch {
            val match = repository.getMatch(matchId) ?: return@launch
            val allInningsInDb = repository.getInningsForMatch(matchId)
            val innings = allInningsInDb.firstOrNull { it.inningsNumber == match.currentInningsNumber } ?: return@launch
            if (innings.isCompleted || match.isCompleted) return@launch

            val completedInnings = innings.copy(
                totalRuns = manualRuns ?: innings.totalRuns,
                wickets = manualWickets ?: innings.wickets,
                isCompleted = true
            )
            repository.updateInnings(completedInnings)
            finishInnings(match, completedInnings)
        }
    }

    /**
     * Undo restores the innings from the pre-ball snapshot stored on the last
     * [BallEventEntity] rather than reversing individual deltas. This guarantees the
     * striker/non-striker (names AND batsman numbers) and "next batsman" counter all
     * go back to exactly what they were before that ball — including on a wicket,
     * so a run-out recorded against the wrong end (or any other mis-tap) is fixed by
     * a single Undo with no manual "Edit Batsmen" cleanup required afterwards.
     *
     * Deletes the ball, restores the innings, and (if needed) reopens the match all in one
     * atomic transaction (see CricketDao.undoBall) — previously these were separate writes,
     * so Undo could take two or three visibly separate steps to "settle" both locally and,
     * once synced, on the other device, instead of updating instantly everywhere.
     */
    fun undoLastBall() {
        viewModelScope.launch {
            val match = repository.getMatch(matchId) ?: return@launch
            val liveInn = fetchLiveInnings() ?: return@launch
            val lastBall = repository.getLastBallEvent(liveInn.inningsId) ?: return@launch

            val restored = liveInn.copy(
                totalRuns = lastBall.preTotalRuns,
                wickets = lastBall.preWickets,
                completedOvers = lastBall.preCompletedOvers,
                ballsThisOver = lastBall.preBallsThisOver,
                wideRuns = lastBall.preWideRuns,
                noBallRuns = lastBall.preNoBallRuns,
                byeRuns = lastBall.preByeRuns,
                legByeRuns = lastBall.preLegByeRuns,
                penaltyRuns = lastBall.prePenaltyRuns,
                strikerBatsmanNumber = lastBall.preStrikerBatsmanNumber,
                nonStrikerBatsmanNumber = lastBall.preNonStrikerBatsmanNumber,
                strikerName = lastBall.preStrikerName,
                nonStrikerName = lastBall.preNonStrikerName,
                nextBatsmanNumber = lastBall.preNextBatsmanNumber,
                // The ball goes back to who bowled it. After an over, the next over's bowler may
                // already have been chosen; the ball entered again would count for them.
                currentBowlerName = lastBall.bowlerName.ifBlank { liveInn.currentBowlerName },
                isCompleted = lastBall.preIsCompleted
            )
            val reopenedMatch = if (match.isCompleted) {
                match.copy(isCompleted = false, resultSummary = null)
            } else null

            repository.undoBall(lastBall.ballId, restored, reopenedMatch)
        }
    }

    /** Always fetches the live innings directly from DB to avoid stale state */
    private suspend fun fetchLiveInnings(): InningsEntity? {
        val match = repository.getMatch(matchId) ?: return null
        val allInn = repository.getInningsForMatch(matchId)
        return allInn.firstOrNull { it.inningsNumber == match.currentInningsNumber }
            ?: allInn.lastOrNull()
    }

    private fun applyDelivery(
        runs: Int,
        extraType: ExtraType,
        extraRuns: Int,
        wicketType: WicketType,
        isWicket: Boolean,
        incomingBatsmanName: String = "",
        dismissedEnd: DismissedEnd = DismissedEnd.STRIKER,
        incomingAtStrikerEnd: Boolean = true,
        isOverthrow: Boolean = false,
        fielderName: String = "",
        fielder2Name: String = ""
    ) {
        if (savingBall) return
        savingBall = true
        viewModelScope.launch { try {
            // Always read fresh from DB — never rely on stale UI state
            val match = repository.getMatch(matchId) ?: return@launch
            val allInningsInDb = repository.getInningsForMatch(matchId)
            val innings = allInningsInDb.firstOrNull { it.inningsNumber == match.currentInningsNumber } ?: return@launch
            if (innings.isCompleted || match.isCompleted) return@launch

            val inningsId = innings.inningsId
            val isLegalBall = extraType != ExtraType.WIDE && extraType != ExtraType.NO_BALL && extraType != ExtraType.PENALTY
            val totalRunsThisBall = runs + extraRuns
            val dismissedName = if (!isWicket) "" else when (dismissedEnd) {
                DismissedEnd.STRIKER -> innings.strikerName
                DismissedEnd.NON_STRIKER -> innings.nonStrikerName
            }

            // 1. Audit log — includes a full pre-ball snapshot so Undo can restore the
            // innings exactly as it was, batsmen included (see BallEventEntity).
            val ballEvent = BallEventEntity(
                inningsId = inningsId,
                overNumber = innings.completedOvers,
                ballNumberInOver = if (isLegalBall) innings.ballsThisOver + 1 else innings.ballsThisOver,
                runsScored = runs,
                extraType = extraType,
                extraRuns = extraRuns,
                wicketType = wicketType,
                isWicket = isWicket,
                strikerBatsmanNumber = innings.strikerBatsmanNumber,
                strikerName = innings.strikerName,
                dismissedPlayerName = dismissedName,
                preTotalRuns = innings.totalRuns,
                preWickets = innings.wickets,
                preCompletedOvers = innings.completedOvers,
                preBallsThisOver = innings.ballsThisOver,
                preWideRuns = innings.wideRuns,
                preNoBallRuns = innings.noBallRuns,
                preByeRuns = innings.byeRuns,
                preLegByeRuns = innings.legByeRuns,
                prePenaltyRuns = innings.penaltyRuns,
                preStrikerBatsmanNumber = innings.strikerBatsmanNumber,
                preNonStrikerBatsmanNumber = innings.nonStrikerBatsmanNumber,
                preStrikerName = innings.strikerName,
                preNonStrikerName = innings.nonStrikerName,
                preNextBatsmanNumber = innings.nextBatsmanNumber,
                preIsCompleted = innings.isCompleted,
                bowlerName = innings.currentBowlerName,
                isOverthrow = isOverthrow,
                fielderName = fielderName,
                fielder2Name = fielder2Name
            )
            // Not written yet — recorded atomically together with the resulting score below
            // via repository.recordBall(), so a single tap always produces exactly one DB
            // write/Flow emission instead of two (see CricketDao.recordBall for why the old
            // "insert ball, then separately update innings" split caused visible stutter).

            // 2. Counters
            var newBallsThisOver = innings.ballsThisOver
            var newCompletedOvers = innings.completedOvers
            if (isLegalBall) newBallsThisOver += 1

            // 3. Batsman & Wickets
            var strikerNum = innings.strikerBatsmanNumber
            var nonStrikerNum = innings.nonStrikerBatsmanNumber
            var strikerName = innings.strikerName
            var nonStrikerName = innings.nonStrikerName
            var nextBatsmanNum = innings.nextBatsmanNumber
            val newWickets = innings.wickets + if (isWicket) 1 else 0

            val wicketsLimit = if (innings.isSuperOver) 2 else match.playersPerTeam - 1
            if (isWicket && incomingBatsmanName.isBlank() && newWickets >= wicketsLimit) {
                // All out: nobody comes in, so the two names at the crease stay as they are.
            } else if (isWicket) {
                // Run-out fix: the dismissed batsman is picked by name in the Wicket dialog
                // ([dismissedEnd] = their role when this ball was bowled), and the scorer
                // chooses which end the new batsman comes in at — see CreasePositions.
                val after = CreasePositions.afterWicket(
                    before = CreasePositions.Crease(strikerName, strikerNum, nonStrikerName, nonStrikerNum),
                    dismissedEnd = dismissedEnd,
                    incomingName = incomingBatsmanName.trim().ifBlank { "Batsman $nextBatsmanNum" },
                    incomingNumber = nextBatsmanNum,
                    incomingAtStrikerEnd = incomingAtStrikerEnd
                )
                strikerName = after.strikerName
                strikerNum = after.strikerNumber
                nonStrikerName = after.nonStrikerName
                nonStrikerNum = after.nonStrikerNumber
                nextBatsmanNum += 1
            } else if (runs % 2 == 1 && extraType != ExtraType.PENALTY) {
                val tempNum = strikerNum; strikerNum = nonStrikerNum; nonStrikerNum = tempNum
                val tempName = strikerName; strikerName = nonStrikerName; nonStrikerName = tempName
            }

            // 4. Extras
            var wideRuns = innings.wideRuns
            var noBallRuns = innings.noBallRuns
            var byeRuns = innings.byeRuns
            var legByeRuns = innings.legByeRuns
            var penaltyRuns = innings.penaltyRuns

            when (extraType) {
                ExtraType.WIDE -> wideRuns += totalRunsThisBall
                ExtraType.NO_BALL -> noBallRuns += totalRunsThisBall
                ExtraType.BYE -> byeRuns += totalRunsThisBall
                ExtraType.LEG_BYE -> legByeRuns += totalRunsThisBall
                ExtraType.PENALTY -> penaltyRuns += totalRunsThisBall
                ExtraType.NONE -> Unit
            }

            // 5. Over completion
            if (newBallsThisOver >= 6) {
                newCompletedOvers += 1
                newBallsThisOver = 0
                val tempNum = strikerNum; strikerNum = nonStrikerNum; nonStrikerNum = tempNum
                val tempName = strikerName; strikerName = nonStrikerName; nonStrikerName = tempName
            }

            var updatedInnings = innings.copy(
                totalRuns = innings.totalRuns + totalRunsThisBall,
                wickets = newWickets,
                completedOvers = newCompletedOvers,
                ballsThisOver = newBallsThisOver,
                wideRuns = wideRuns,
                noBallRuns = noBallRuns,
                byeRuns = byeRuns,
                legByeRuns = legByeRuns,
                penaltyRuns = penaltyRuns,
                strikerBatsmanNumber = strikerNum,
                nonStrikerBatsmanNumber = nonStrikerNum,
                strikerName = strikerName,
                nonStrikerName = nonStrikerName,
                nextBatsmanNumber = nextBatsmanNum
            )

            // req #3: a Super Over innings always ends after 1 over or 2 wickets, regardless
            // of the match's normal totalOvers/playersPerTeam.
            val inningsOversLimit = if (innings.isSuperOver) 1 else match.totalOvers
            val inningsWicketsLimit = if (innings.isSuperOver) 2 else (match.playersPerTeam - 1)
            val oversUp = updatedInnings.completedOvers >= inningsOversLimit
            // "All out" is based on the match's actual player count, not a hardcoded 11 —
            // local games rarely field a full side. A manual "Complete Innings" button is
            // also available in case a side has even fewer players available on the day.
            val allOut = updatedInnings.wickets >= inningsWicketsLimit
            val targetChased = updatedInnings.target?.let { updatedInnings.totalRuns >= it } ?: false
            val inningsOver = oversUp || allOut || targetChased

            if (!inningsOver) {
                // Atomic: ball audit-log row + resulting score, one write/one Flow emission.
                repository.recordBall(ballEvent, updatedInnings)
                return@launch
            }

            // Innings complete
            updatedInnings = updatedInnings.copy(isCompleted = true)
            repository.recordBall(ballEvent, updatedInnings)
            finishInnings(match, updatedInnings)
        } finally {
            savingBall = false
        } }
    }

    /**
     * Shared "wrap up this innings" logic used both when an innings ends naturally
     * (overs up / all out / target chased) and when the user manually completes it.
     */
    private suspend fun finishInnings(match: MatchEntity, completedInnings: InningsEntity) {
        val num = completedInnings.inningsNumber
        if (num % 2 == 1) {
            // First innings of a pair — innings 1 for a normal match, or (req #3) innings 3,
            // 5, ... for a Super Over pair started via [startSuperOver]. Create its second
            // innings and let the observer pick it up; this generalizes what used to be
            // hardcoded as "innings 1 -> create innings 2" so a Super Over pair is handled by
            // exactly the same, already-battle-tested path.
            val nextInningsNumber = num + 1
            val nextInnings = InningsEntity(
                matchId = matchId,
                inningsNumber = nextInningsNumber,
                battingTeam = completedInnings.bowlingTeam,
                bowlingTeam = completedInnings.battingTeam,
                battingSquadId = completedInnings.bowlingSquadId,
                bowlingSquadId = completedInnings.battingSquadId,
                target = completedInnings.totalRuns + 1,
                isSuperOver = completedInnings.isSuperOver
            )
            val updatedMatch = match.copy(currentInningsNumber = nextInningsNumber)

            // Atomic: this-innings-complete + next-innings-create + match-advance, all in one
            // DB transaction (see CricketDao.finishInningsAtomic). This closes the exact race
            // the old split-into-3-writes version hit: observers could previously see "2nd
            // innings exists but match still says innings 1" (or the reverse) for a moment,
            // which is what made the opener dialog and squad pickers briefly latch onto stale
            // data right at the innings break.
            val nextInningsId = repository.finishInningsAtomic(completedInnings, nextInnings, updatedMatch)
                ?: return
            val nextInningsFromDb = nextInnings.copy(inningsId = nextInningsId)

            // Update state with properly-ID'd next innings, keeping whatever earlier innings
            // (e.g. the original 1st/2nd innings, if this is a Super Over pair) were already
            // in state instead of dropping them.
            val updatedAllInnings = _uiState.value.allInnings
                .filter { it.inningsId != completedInnings.inningsId }
                .plus(completedInnings)
                .plus(nextInningsFromDb)
            _uiState.value = _uiState.value.copy(
                match = updatedMatch,
                allInnings = updatedAllInnings,
                // The 1st/2nd innings tab toggle only means anything for the two normal
                // innings — a Super Over pair is shown via currentInnings' own "always show
                // the live one once we're at innings 3+" rule regardless of this index.
                selectedTabIndex = if (nextInningsNumber == 2) 1 else _uiState.value.selectedTabIndex,
                hasAutoSwitchedToSecondInnings = _uiState.value.hasAutoSwitchedToSecondInnings || nextInningsNumber == 2,
                openingPlayersPromptForInnings = nextInningsFromDb.inningsNumber
            )

            // Explicitly resync the batter/bowler squad pickers for the next innings right now
            // using the squad IDs we already know are correct (battingSquadId/bowlingSquadId
            // are swapped for the innings that just started), rather than waiting for the next
            // Flow emission to do it — now that the write above is one atomic transaction
            // there's no in-between state left for that emission to race against, but setting
            // it directly here still saves a redundant round trip.
            _lastObservedInningsNumber = nextInningsFromDb.inningsNumber
            observedBattingSquadId = null
            observedBowlingSquadId = null
            observeSquadPlayers(nextInningsFromDb.battingSquadId, isBattingSquad = true)
            observeSquadPlayers(nextInningsFromDb.bowlingSquadId, isBattingSquad = false)
        } else {
            // Second/deciding innings of a pair completing — the normal 2nd innings, or (req
            // #3) a Super Over's own 2nd innings.
            val allInn = repository.getInningsForMatch(matchId)
            val firstOfPair = allInn.first { it.inningsNumber == num - 1 }
            val resultText = if (completedInnings.isSuperOver) {
                buildSuperOverResultText(firstOfPair, completedInnings)
            } else {
                buildResultText(firstOfPair, completedInnings)
            }
            // Atomic: this-innings-complete + match-complete, one write.
            repository.finishInningsAtomic(
                completedInnings,
                null,
                match.copy(
                    isCompleted = true,
                    resultSummary = resultText,
                    wasSuperOver = match.wasSuperOver || completedInnings.isSuperOver
                )
            )
            // Let the match observer update matchCompleteMessage automatically
        }
    }

    /**
     * req #3: "start a super over inside the same match ... keep a track of it ... update who
     * won the match and all the related details" — offered once the match has ended tied (see
     * [ScoringUiState.canStartSuperOver]). Creates a fresh pair of innings numbered right after
     * whatever came before (3/4, or 5/6 if a Super Over itself ties again), reopens the match
     * onto the first of them, and lets the existing ball-by-ball scoring engine take it from
     * there exactly like a normal innings — see the isSuperOver-aware overs/wickets caps in
     * [applyDelivery] and the isSuperOver branch in [finishInnings]/[buildSuperOverResultText]
     * for what's actually different about scoring one.
     *
     * Batting order: [battingTeamFirst] is whichever of the match's two team names the user
     * picked to bat first in the Super Over (see SelectSuperOverBattingTeamDialog) — it no
     * longer has to mirror the match's own 1st/2nd innings order.
     */
    fun startSuperOver(battingTeamFirst: String) {
        viewModelScope.launch {
            val match = repository.getMatch(matchId) ?: return@launch
            if (!match.isCompleted) return@launch
            val allInn = repository.getInningsForMatch(matchId)
            val lastNum = match.currentInningsNumber
            if (lastNum < 2 || lastNum % 2 != 0) return@launch
            val firstOfPair = allInn.firstOrNull { it.inningsNumber == lastNum - 1 } ?: return@launch
            val secondOfPair = allInn.firstOrNull { it.inningsNumber == lastNum } ?: return@launch
            if (firstOfPair.totalRuns != secondOfPair.totalRuns) return@launch // not actually tied

            // The chosen team may be either side of the just-finished pair — match it against
            // whichever one actually batted first there to know whether to keep or swap the
            // batting/bowling team+squad assignment for the new Super Over innings.
            val battingFirst = battingTeamFirst == firstOfPair.battingTeam
            val newInningsNumber = lastNum + 1
            val superOverInnings = InningsEntity(
                matchId = matchId,
                inningsNumber = newInningsNumber,
                battingTeam = if (battingFirst) firstOfPair.battingTeam else firstOfPair.bowlingTeam,
                bowlingTeam = if (battingFirst) firstOfPair.bowlingTeam else firstOfPair.battingTeam,
                battingSquadId = if (battingFirst) firstOfPair.battingSquadId else firstOfPair.bowlingSquadId,
                bowlingSquadId = if (battingFirst) firstOfPair.bowlingSquadId else firstOfPair.battingSquadId,
                isSuperOver = true
            )
            val updatedMatch = match.copy(
                isCompleted = false,
                resultSummary = null,
                currentInningsNumber = newInningsNumber,
                wasSuperOver = true
            )

            val newInningsId = repository.startSuperOver(superOverInnings, updatedMatch)
            val created = superOverInnings.copy(inningsId = newInningsId)

            _uiState.value = _uiState.value.copy(
                match = updatedMatch,
                allInnings = _uiState.value.allInnings + created,
                matchCompleteMessage = null,
                openingPlayersPromptForInnings = created.inningsNumber
            )
            _lastObservedInningsNumber = created.inningsNumber
            observedBattingSquadId = null
            observedBowlingSquadId = null
            observeSquadPlayers(created.battingSquadId, isBattingSquad = true)
            observeSquadPlayers(created.bowlingSquadId, isBattingSquad = false)
        }
    }

    private fun buildSuperOverResultText(firstInnings: InningsEntity, secondInnings: InningsEntity): String {
        return when {
            secondInnings.totalRuns > firstInnings.totalRuns -> {
                val wicketsInHand = (2 - secondInnings.wickets).coerceAtLeast(0)
                "${secondInnings.battingTeam} won the Super Over by $wicketsInHand wicket(s) (Match Tied)"
            }
            secondInnings.totalRuns < firstInnings.totalRuns -> {
                val margin = firstInnings.totalRuns - secondInnings.totalRuns
                "${firstInnings.battingTeam} won the Super Over by $margin run(s) (Match Tied)"
            }
            else -> "Scores level after the Super Over as well — still tied"
        }
    }

    private fun buildResultText(firstInnings: InningsEntity, secondInnings: InningsEntity): String {
        val maxWickets = (_uiState.value.match?.playersPerTeam ?: 11) - 1
        val reason = when {
            secondInnings.target != null && secondInnings.totalRuns >= secondInnings.target -> "(Target Chased)"
            secondInnings.wickets >= maxWickets -> "(All Out)"
            else -> "(Overs/Innings Completed)"
        }
        return when {
            secondInnings.totalRuns > firstInnings.totalRuns -> {
                val wicketsInHand = maxWickets - secondInnings.wickets
                "${secondInnings.battingTeam} won by $wicketsInHand wicket(s) $reason"
            }
            secondInnings.totalRuns < firstInnings.totalRuns -> {
                val margin = firstInnings.totalRuns - secondInnings.totalRuns
                "${firstInnings.battingTeam} won by $margin run(s) $reason"
            }
            else -> "Match tied $reason"
        }
    }
}
