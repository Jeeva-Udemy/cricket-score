package com.example.cricketscorer.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import com.example.cricketscorer.stats.MatchRename
import com.example.cricketscorer.stats.NameCase
import kotlinx.coroutines.flow.Flow

@Dao
interface CricketDao {

    // ---------- Matches ----------

    @Insert
    suspend fun insertMatch(match: MatchEntity): Long

    @Update
    suspend fun updateMatch(match: MatchEntity)

    @Query("SELECT * FROM matches WHERE matchId = :matchId")
    fun observeMatch(matchId: Long): Flow<MatchEntity?>

    @Query("SELECT * FROM matches WHERE matchId = :matchId")
    suspend fun getMatch(matchId: Long): MatchEntity?

    @Query("SELECT * FROM matches ORDER BY createdAt DESC")
    fun observeAllMatches(): Flow<List<MatchEntity>>

    @Query("SELECT * FROM matches ORDER BY createdAt DESC")
    suspend fun getAllMatches(): List<MatchEntity>

    /** Rooms (req: "show the list of matches inside the each Rooms that we created") — every
     *  match created inside a room reuses the room's code as its own [MatchEntity.shareCode]
     *  (see MatchSetupViewModel.startMatch), so this is a plain lookup by that column. */
    @Query("SELECT * FROM matches WHERE shareCode = :roomCode ORDER BY createdAt DESC")
    fun observeMatchesForShareCode(roomCode: String): Flow<List<MatchEntity>>

    /** req #1: "delete the Room and Matches inside it" — every match created while a room was
     *  active reuses the room's code as its own [MatchEntity.shareCode], so deleting a room
     *  needs the full list of matches to delete along with it. */
    @Query("SELECT * FROM matches WHERE shareCode = :roomCode")
    suspend fun getMatchesForShareCode(roomCode: String): List<MatchEntity>

    @Query("DELETE FROM matches WHERE matchId IN (:matchIds)")
    suspend fun deleteMatches(matchIds: List<Long>)

    /** Deletes every match (and, via cascade, every innings/ball event). Used only by Drive Resync. */
    @Query("DELETE FROM matches")
    suspend fun clearAllMatches()

    // ---------- Innings ----------

    @Insert
    suspend fun insertInnings(innings: InningsEntity): Long

    @Update
    suspend fun updateInnings(innings: InningsEntity)

    @Query("SELECT * FROM innings WHERE inningsId = :inningsId")
    fun observeInnings(inningsId: Long): Flow<InningsEntity?>

    @Query("SELECT * FROM innings WHERE inningsId = :inningsId")
    suspend fun getInnings(inningsId: Long): InningsEntity?

    @Query("SELECT * FROM innings WHERE matchId = :matchId ORDER BY inningsNumber ASC")
    suspend fun getInningsForMatch(matchId: Long): List<InningsEntity>

    @Query("SELECT * FROM innings WHERE matchId = :matchId ORDER BY inningsNumber ASC")
    fun observeInningsForMatch(matchId: Long): Flow<List<InningsEntity>>

    @Query("SELECT * FROM innings")
    suspend fun getAllInnings(): List<InningsEntity>

    @Query("DELETE FROM innings WHERE matchId IN (:matchIds)")
    suspend fun deleteInningsForMatches(matchIds: List<Long>)

    // ---------- Ball events ----------

    @Insert
    suspend fun insertBallEvent(ballEvent: BallEventEntity): Long

    @Query("SELECT * FROM ball_events WHERE inningsId = :inningsId ORDER BY ballId ASC")
    fun observeBallEvents(inningsId: Long): Flow<List<BallEventEntity>>

    @Query("SELECT * FROM ball_events")
    suspend fun getAllBallEvents(): List<BallEventEntity>

    @Query("SELECT * FROM ball_events WHERE inningsId = :inningsId ORDER BY ballId DESC LIMIT 1")
    suspend fun getLastBallEvent(inningsId: Long): BallEventEntity?

    @Query("SELECT * FROM ball_events WHERE inningsId = :inningsId ORDER BY ballId ASC")
    suspend fun getBallEventsForInnings(inningsId: Long): List<BallEventEntity>

    @Update
    suspend fun updateBallEvents(ballEvents: List<BallEventEntity>)

    @Update
    suspend fun updateInningsList(innings: List<InningsEntity>)

    @Update
    suspend fun updatePlayers(players: List<PlayerEntity>)

    @Query("DELETE FROM players WHERE playerId IN (:playerIds)")
    suspend fun deletePlayers(playerIds: List<Long>)

    /**
     * Puts all names already saved here into the one way of writing them (see stats/NameCase). Reads
     * and writes in one transaction, so a ball scored meanwhile can't get lost. A player who was in
     * a saved team twice, as "RAVI" and "Ravi", stays once.
     */
    @Transaction
    suspend fun tidyNames() {
        val name = NameCase.remembering()
        getAllInnings().filter { it != NameCase.tidy(it, name) }.let { l -> if (l.isNotEmpty()) updateInningsList(l.map { NameCase.tidy(it, name) }) }
        getAllBallEvents().filter { it != NameCase.tidy(it, name) }.let { l -> if (l.isNotEmpty()) updateBallEvents(l.map { NameCase.tidy(it, name) }) }
        getAllPlayerMerges().filter { it != NameCase.tidy(it, name) }.forEach { restorePlayerMerge(NameCase.tidy(it, name)) }
        val players = getAllPlayers().sortedBy { it.playerId }
        val once = players.distinctBy { it.squadId to name(it.name) }
        once.filter { it != NameCase.tidy(it, name) }.let { l -> if (l.isNotEmpty()) updatePlayers(l.map { NameCase.tidy(it, name) }) }
        (players - once.toSet()).map { it.playerId }.chunked(500).forEach { deletePlayers(it) }
    }

    /**
     * "Correct a name" in one match (see stats/MatchRename). Checks and writes in one transaction.
     * Returns why it can't be done; null = done.
     */
    @Transaction
    suspend fun renameInMatch(matchId: Long, team: String, from: String, to: String): String? {
        val parts = getInningsForMatch(matchId).map { it to getBallEventsForInnings(it.inningsId) }
        parts.forEach { (i, balls) -> MatchRename.problem(i, balls, team, from, to)?.let { return it } }
        parts.forEach { (i, balls) ->
            MatchRename.apply(i, team, from, to).let { if (it != i) updateInnings(it) }
            balls.map { it to MatchRename.apply(i, it, team, from, to) }.filter { (old, new) -> old != new }
                .let { l -> if (l.isNotEmpty()) updateBallEvents(l.map { it.second }) }
        }
        return null
    }

    /** Corrected player names (see stats/NameFixer), all or none. */
    @Transaction
    suspend fun applyNames(
        innings: List<InningsEntity>, ballEvents: List<BallEventEntity>, players: List<PlayerEntity>, droppedPlayers: List<Long>
    ) {
        updateInningsList(innings)
        updateBallEvents(ballEvents)
        updatePlayers(players)
        // SQLite takes a limited number of values at once.
        droppedPlayers.chunked(500).forEach { deletePlayers(it) }
    }

    @Query("DELETE FROM ball_events WHERE ballId = :ballId")
    suspend fun deleteBallEvent(ballId: Long)

    /** Cloud Sync: wipes the locally-known balls for these innings before re-inserting the
     *  authoritative set that just arrived from Firestore, so a remote Undo (which removes a
     *  row) is reflected locally instead of only ever adding rows. */
    @Query("DELETE FROM ball_events WHERE inningsId IN (:inningsIds)")
    suspend fun deleteBallEventsForInnings(inningsIds: List<Long>)

    @Query("DELETE FROM ball_events WHERE inningsId IN (SELECT inningsId FROM innings WHERE matchId IN (:matchIds))")
    suspend fun deleteBallEventsForMatches(matchIds: List<Long>)

    // ---------- Squads ----------

    @Insert
    suspend fun insertSquad(squad: SquadEntity): Long

    @Update
    suspend fun updateSquad(squad: SquadEntity)

    @Query("DELETE FROM squads WHERE squadId = :squadId")
    suspend fun deleteSquad(squadId: Long)

    @Query("SELECT * FROM squads ORDER BY teamName ASC")
    fun observeAllSquads(): Flow<List<SquadEntity>>

    @Query("SELECT * FROM squads ORDER BY teamName ASC")
    suspend fun getAllSquads(): List<SquadEntity>

    @Query("SELECT * FROM squads WHERE squadId = :squadId")
    suspend fun getSquad(squadId: Long): SquadEntity?

    /** Deletes every squad (and, via cascade, every player). Used only by Drive Resync. */
    @Query("DELETE FROM squads")
    suspend fun clearAllSquads()

    // ---------- Players ----------

    @Insert
    suspend fun insertPlayer(player: PlayerEntity): Long

    @Update
    suspend fun updatePlayer(player: PlayerEntity)

    @Query("DELETE FROM players WHERE playerId = :playerId")
    suspend fun deletePlayer(playerId: Long)

    @Query("SELECT * FROM players WHERE squadId = :squadId ORDER BY createdAt ASC")
    fun observePlayersForSquad(squadId: Long): Flow<List<PlayerEntity>>

    @Query("SELECT * FROM players WHERE squadId = :squadId ORDER BY createdAt ASC")
    suspend fun getPlayersForSquad(squadId: Long): List<PlayerEntity>

    @Query("SELECT * FROM players ORDER BY createdAt ASC")
    fun observeAllPlayers(): Flow<List<PlayerEntity>>

    @Query("SELECT * FROM players")
    suspend fun getAllPlayers(): List<PlayerEntity>

    // ---------- Player merges ("Merge players") ----------

    @Insert
    suspend fun insertPlayerMerge(merge: PlayerMergeEntity): Long

    @Query("DELETE FROM player_merges WHERE mergeId IN (:mergeIds)")
    suspend fun deletePlayerMerges(mergeIds: List<Long>)

    @Query("SELECT * FROM player_merges ORDER BY createdAt ASC")
    fun observeAllPlayerMerges(): Flow<List<PlayerMergeEntity>>

    @Query("SELECT * FROM player_merges ORDER BY createdAt ASC")
    suspend fun getAllPlayerMerges(): List<PlayerMergeEntity>

    @Query("DELETE FROM player_merges")
    suspend fun clearAllPlayerMerges()

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun restorePlayerMerge(merge: PlayerMergeEntity)

    @Transaction
    suspend fun insertPlayerMerges(merges: List<PlayerMergeEntity>): List<Long> =
        merges.map { insertPlayerMerge(it) }

    // ---------- Restore (Google Drive Resync) ----------
    // These re-insert rows with their ORIGINAL primary keys (REPLACE on conflict) so that
    // foreign keys between matches/innings/ball_events and squads/players stay intact when
    // restoring a full backup onto a fresh install.

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun restoreMatch(match: MatchEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun restoreInnings(innings: InningsEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun restoreBallEvent(ballEvent: BallEventEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun restoreSquad(squad: SquadEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun restorePlayer(player: PlayerEntity)

    // ---------- Cloud Sync: apply a live snapshot from the other device ----------

    /**
     * Applies an entire remote [BackupSnapshot] (match + innings + ball events + the squads
     * needed to score it) as ONE atomic transaction instead of a sequence of separate
     * inserts/deletes.
     *
     * This matters a lot for the "constant flickering / jumping tabs" bug: previously the
     * match row, each innings row, and the full delete-then-reinsert of ball events were
     * separate statements, so Room's Flow-based observers (observeMatch/observeInningsForMatch/
     * observeBallEvents) could each fire on the half-applied state in between them — e.g. after
     * the ball events for an innings were deleted but before they were reinserted, or after the
     * 2nd innings row was restored but before currentInningsNumber was updated on the match row.
     * Wrapping the whole thing in @Transaction means every observer sees one clean "before" or
     * "after" state, never anything in between.
     */
    @Transaction
    suspend fun applyLiveMatchSnapshot(snapshot: BackupSnapshot) {
        makeRoomFor(snapshot)
        snapshot.matches.forEach { restoreMatch(it) }
        snapshot.squads.forEach { restoreSquad(it) }
        snapshot.players.forEach { restorePlayer(it) }
        snapshot.innings.forEach { restoreInnings(it) }
        val inningsIds = snapshot.innings.map { it.inningsId }
        if (inningsIds.isNotEmpty()) deleteBallEventsForInnings(inningsIds)
        // An innings undone/replaced on the other phone must not linger here.
        snapshot.matches.forEach { deleteInningsNotIn(it.matchId, inningsIds) }
        snapshot.ballEvents.forEach { restoreBallEvent(it) }
    }

    /**
     * Protects this phone's OWN data before another phone's rows are written with their
     * original ids. Older versions numbered rows 1, 2, 3... on every phone, so an incoming
     * match #5 could silently replace this phone's unrelated match #5 (and its innings/balls).
     * Any local row that has the same id but is really something else is moved to a fresh
     * [UniqueId] first, with everything that points at it. createdAt tells rows apart.
     *
     * Also drops a second local copy of the very same match (e.g. one downloaded earlier by
     * Team Sharing under different ids), so it is never counted twice.
     */
    @Transaction
    suspend fun makeRoomFor(snapshot: BackupSnapshot) {
        fun norm(s: String) = s.trim().lowercase()

        for (m in snapshot.matches) {
            val local = getMatch(m.matchId)
            if (local != null && local.createdAt != m.createdAt) {
                val newId = UniqueId.next()
                insertMatch(local.copy(matchId = newId))
                moveInningsToMatch(local.matchId, newId)
                deleteMatches(listOf(local.matchId))
            }
            val copies = getMatchesCreatedAt(m.createdAt).filter {
                it.matchId != m.matchId &&
                    norm(it.teamAName) == norm(m.teamAName) && norm(it.teamBName) == norm(m.teamBName)
            }.map { it.matchId }
            if (copies.isNotEmpty()) deleteMatches(copies) // cascades: innings, ball_events
        }

        for (inn in snapshot.innings) {
            val local = getInnings(inn.inningsId) ?: continue
            if (local.matchId == inn.matchId) continue
            val newId = UniqueId.next()
            insertInnings(local.copy(inningsId = newId))
            moveBallsToInnings(local.inningsId, newId)
            deleteInnings(local.inningsId)
        }

        // Whole innings are renumbered (not just the clashing balls) so ball order is kept.
        val incomingInnings = snapshot.innings.map { it.inningsId }.toSet()
        snapshot.ballEvents.map { it.ballId }.chunked(500)
            .flatMap { getInningsIdsOfBalls(it) }.distinct()
            .filter { it !in incomingInnings }
            .forEach { inningsId ->
                getBallEventsForInnings(inningsId).forEach { changeBallId(it.ballId, UniqueId.next()) }
            }

        for (s in snapshot.squads) {
            val local = getSquad(s.squadId) ?: continue
            if (local.createdAt == s.createdAt) continue
            val newId = UniqueId.next()
            insertSquad(local.copy(squadId = newId))
            movePlayersToSquad(local.squadId, newId)
            moveMatchSquadA(local.squadId, newId)
            moveMatchSquadB(local.squadId, newId)
            moveBattingSquad(local.squadId, newId)
            moveBowlingSquad(local.squadId, newId)
            deleteSquad(local.squadId)
        }
        for (p in snapshot.players) {
            val local = getPlayer(p.playerId) ?: continue
            if (local.createdAt != p.createdAt) changePlayerId(local.playerId, UniqueId.next())
        }
    }

    @Query("SELECT * FROM matches WHERE createdAt = :createdAt")
    suspend fun getMatchesCreatedAt(createdAt: Long): List<MatchEntity>

    @Query("UPDATE innings SET matchId = :newId WHERE matchId = :oldId")
    suspend fun moveInningsToMatch(oldId: Long, newId: Long)

    @Query("DELETE FROM innings WHERE inningsId = :inningsId")
    suspend fun deleteInnings(inningsId: Long)

    @Query("DELETE FROM innings WHERE matchId = :matchId AND inningsId NOT IN (:keepIds)")
    suspend fun deleteInningsNotIn(matchId: Long, keepIds: List<Long>)

    @Query("UPDATE ball_events SET inningsId = :newId WHERE inningsId = :oldId")
    suspend fun moveBallsToInnings(oldId: Long, newId: Long)

    @Query("SELECT DISTINCT inningsId FROM ball_events WHERE ballId IN (:ballIds)")
    suspend fun getInningsIdsOfBalls(ballIds: List<Long>): List<Long>

    @Query("UPDATE ball_events SET ballId = :newId WHERE ballId = :oldId")
    suspend fun changeBallId(oldId: Long, newId: Long)

    @Query("UPDATE players SET squadId = :newId WHERE squadId = :oldId")
    suspend fun movePlayersToSquad(oldId: Long, newId: Long)

    @Query("UPDATE matches SET teamASquadId = :newId WHERE teamASquadId = :oldId")
    suspend fun moveMatchSquadA(oldId: Long, newId: Long)

    @Query("UPDATE matches SET teamBSquadId = :newId WHERE teamBSquadId = :oldId")
    suspend fun moveMatchSquadB(oldId: Long, newId: Long)

    @Query("UPDATE innings SET battingSquadId = :newId WHERE battingSquadId = :oldId")
    suspend fun moveBattingSquad(oldId: Long, newId: Long)

    @Query("UPDATE innings SET bowlingSquadId = :newId WHERE bowlingSquadId = :oldId")
    suspend fun moveBowlingSquad(oldId: Long, newId: Long)

    @Query("SELECT * FROM players WHERE playerId = :playerId")
    suspend fun getPlayer(playerId: Long): PlayerEntity?

    @Query("UPDATE players SET playerId = :newId WHERE playerId = :oldId")
    suspend fun changePlayerId(oldId: Long, newId: Long)

    // ---------- Live scoring: atomic multi-row writes ----------
    // Each of these bundles what used to be 2-3 separate DAO calls from ScoringViewModel into
    // one @Transaction. That matters a lot for how responsive scoring feels: Room's Flow-based
    // observers (observeInningsForMatch/observeMatch/observeBallEvents) re-emit on every single
    // write, so a "single tap" that used to be 2 separate writes fired 2 separate emissions —
    // one with the new ball but the old score, then another moments later with the corrected
    // score — which Compose renders as a visible stutter/revert, and which every device sharing
    // the match also had to sync through (and could easily observe mid-glitch). Collapsing each
    // user action into exactly one atomic write means exactly one clean emission, locally and
    // once synced.

    /** Appends the ball's audit-log row and applies its resulting score to the innings, atomically. */
    @Transaction
    suspend fun recordBall(ballEvent: BallEventEntity, updatedInnings: InningsEntity) {
        // Unique across phones, and always after the previous ball even if this phone's clock is
        // behind the phone that scored it (ball order = ballId order).
        val previous = getLastBallEvent(ballEvent.inningsId)?.ballId ?: 0L
        insertBallEvent(ballEvent.copy(ballId = maxOf(UniqueId.next(), previous + 1)))
        updateInnings(updatedInnings)
    }

    /** Deletes the last ball's audit-log row, restores the innings to its pre-ball state, and
     *  (if that ball had just completed the match) reopens the match — atomically. */
    @Transaction
    suspend fun undoBall(ballId: Long, restoredInnings: InningsEntity, reopenedMatch: MatchEntity?) {
        deleteBallEvent(ballId)
        updateInnings(restoredInnings)
        reopenedMatch?.let { updateMatch(it) }
    }

    /**
     * Wraps up an innings: marks it completed and, in the same transaction, either creates the
     * next innings and advances the match onto it, or marks the whole match complete. Returns
     * the newly-created innings' Room-assigned id (null when the match just ended instead).
     *
     * Doing this atomically closes the exact race the old (non-atomic) version of this logic
     * used to hit: the innings-complete write and the match/next-innings write used to be
     * separate, so the "2nd innings exists but match.currentInningsNumber still says 1" (or vice
     * versa) in-between state was directly observable — that's what made the opener-picker and
     * squad lists briefly latch onto the wrong innings right at the innings break.
     */
    @Transaction
    suspend fun finishInningsAtomic(
        completedInnings: InningsEntity,
        nextInnings: InningsEntity?,
        updatedMatch: MatchEntity
    ): Long? {
        updateInnings(completedInnings)
        val nextInningsId = nextInnings?.let { insertInnings(it.copy(inningsId = UniqueId.next())) }
        updateMatch(updatedMatch)
        return nextInningsId
    }

    // ---------- Share Data: import a teammate's exported file ----------

    /**
     * Merges a shared data file (see backup/DataShareManager) INTO this device's data — never
     * replaces or wipes anything that's already here, unlike Drive Resync.
     *
     * Every row gets a brand-new local id (the sender's ids would collide with this device's
     * own rows), and every foreign key (innings -> match, ball -> innings, match/innings ->
     * squad, player -> squad) is remapped to the new ids. Duplicates are skipped so the same
     * file can safely be imported twice:
     *  - squads are matched by team name (case-insensitive); only missing players are added
     *  - a match is "the same match" when createdAt + both team names are identical; it is
     *    replaced only if the incoming copy has progressed further (more balls / completed)
     *  - identical player merges are not duplicated
     *
     * Runs as a single transaction, so a bad file can never leave a half-imported match.
     */
    @Transaction
    suspend fun importSharedSnapshot(
        snapshot: BackupSnapshot,
        includeSquads: Boolean,
        includeMatches: Boolean
    ): ImportResult {
        var squadsAdded = 0
        var playersAdded = 0
        var matchesAdded = 0
        var matchesUpdated = 0
        var matchesSkipped = 0
        var mergesAdded = 0

        fun norm(s: String) = s.trim().replace(Regex("\\s+"), " ").lowercase()

        // ---- Squads (always resolved, so imported matches can link to the right squad) ----
        val squadIdMap = mutableMapOf<Long, Long>()
        val localSquads = getAllSquads().toMutableList()
        for (squad in snapshot.squads) {
            val existing = localSquads.firstOrNull { norm(it.teamName) == norm(squad.teamName) }
            val localId = when {
                existing != null -> existing.squadId
                includeSquads -> {
                    val newId = insertSquad(squad.copy(squadId = UniqueId.next()))
                    localSquads += squad.copy(squadId = newId)
                    squadsAdded++
                    newId
                }
                else -> null
            }
            if (localId != null) squadIdMap[squad.squadId] = localId
        }
        if (includeSquads) {
            val localPlayersBySquad = mutableMapOf<Long, MutableSet<String>>()
            for (player in snapshot.players) {
                val localSquadId = squadIdMap[player.squadId] ?: continue
                val names = localPlayersBySquad.getOrPut(localSquadId) {
                    getPlayersForSquad(localSquadId).map { norm(it.name) }.toMutableSet()
                }
                if (norm(player.name) in names) continue
                insertPlayer(player.copy(playerId = UniqueId.next(), squadId = localSquadId))
                names += norm(player.name)
                playersAdded++
            }
        }

        // ---- Matches (+ their innings and ball events) ----
        if (includeMatches) {
            val inningsByMatch = snapshot.innings.groupBy { it.matchId }
            val ballsByInnings = snapshot.ballEvents.groupBy { it.inningsId }
            val localMatches = getAllMatches()

            for (match in snapshot.matches) {
                val incomingInnings = inningsByMatch[match.matchId].orEmpty()
                val incomingBallCount = incomingInnings.sumOf { ballsByInnings[it.inningsId].orEmpty().size }

                val duplicate = localMatches.firstOrNull {
                    it.createdAt == match.createdAt &&
                        norm(it.teamAName) == norm(match.teamAName) &&
                        norm(it.teamBName) == norm(match.teamBName)
                }
                if (duplicate != null) {
                    val localBallCount = getInningsForMatch(duplicate.matchId)
                        .sumOf { getBallEventsForInnings(it.inningsId).size }
                    val incomingIsNewer = incomingBallCount > localBallCount ||
                        (match.isCompleted && !duplicate.isCompleted)
                    if (!incomingIsNewer) {
                        matchesSkipped++
                        continue
                    }
                    deleteBallEventsForMatches(listOf(duplicate.matchId))
                    deleteInningsForMatches(listOf(duplicate.matchId))
                    deleteMatches(listOf(duplicate.matchId))
                    matchesUpdated++
                } else {
                    matchesAdded++
                }

                // The sender's shareCode is deliberately dropped: it's the sender's live Room/Cloud Sync
                // code, and keeping it would make this device push this (old) match over
                // whatever is currently live in that room.
                val newMatchId = insertMatch(
                    match.copy(
                        // A newer copy of a match this phone already has keeps its id and shared
                        // code, so opening it still finds the live match it belongs to.
                        matchId = duplicate?.matchId ?: UniqueId.next(),
                        enteredBy = match.enteredBy ?: duplicate?.enteredBy,
                        liveCode = match.liveCode ?: duplicate?.liveCode,
                        originDeviceId = match.originDeviceId ?: duplicate?.originDeviceId,
                        teamASquadId = match.teamASquadId?.let { squadIdMap[it] },
                        teamBSquadId = match.teamBSquadId?.let { squadIdMap[it] },
                        shareCode = duplicate?.shareCode
                    )
                )
                for (inn in incomingInnings.sortedBy { it.inningsNumber }) {
                    val newInningsId = insertInnings(
                        inn.copy(
                            inningsId = UniqueId.next(),
                            matchId = newMatchId,
                            battingSquadId = inn.battingSquadId?.let { squadIdMap[it] },
                            bowlingSquadId = inn.bowlingSquadId?.let { squadIdMap[it] }
                        )
                    )
                    ballsByInnings[inn.inningsId].orEmpty()
                        .sortedBy { it.ballId }
                        .forEach { ball -> insertBallEvent(ball.copy(ballId = UniqueId.next(), inningsId = newInningsId)) }
                }
            }

            val localMerges = getAllPlayerMerges()
            for (m in snapshot.playerMerges) {
                val exists = localMerges.any {
                    norm(it.fromName) == norm(m.fromName) && norm(it.fromTeam) == norm(m.fromTeam) &&
                        norm(it.toName) == norm(m.toName) && norm(it.toTeam) == norm(m.toTeam)
                }
                if (!exists) {
                    insertPlayerMerge(m.copy(mergeId = 0))
                    mergesAdded++
                }
            }
        }

        return ImportResult(squadsAdded, playersAdded, matchesAdded, matchesUpdated, matchesSkipped, mergesAdded)
    }

    /** req #3: reopens a tied, completed match onto a fresh Super Over innings, atomically —
     *  same shape as [finishInningsAtomic] (a new innings row + the match row updated
     *  together), just without an existing innings to also mark completed here. */
    @Transaction
    suspend fun startSuperOverAtomic(newInnings: InningsEntity, updatedMatch: MatchEntity): Long {
        val newInningsId = insertInnings(newInnings.copy(inningsId = UniqueId.next()))
        updateMatch(updatedMatch)
        return newInningsId
    }
}
