package com.example.cricketscorer.data

import com.example.cricketscorer.stats.NameCase
import kotlinx.coroutines.flow.Flow

/**
 * Single source of truth for match/innings/ball data. ViewModels never touch
 * the DAO directly — this keeps persistence details out of the presentation layer.
 *
 * Player names are saved with a capital at the start of each word, however they were typed (see
 * [NameCase]).
 */
class CricketRepository(private val dao: CricketDao) {

    // Matches
    suspend fun createMatch(match: MatchEntity): Long =
        dao.insertMatch(if (match.matchId == 0L) match.copy(matchId = UniqueId.next()) else match)
    suspend fun updateMatch(match: MatchEntity) = dao.updateMatch(match)
    fun observeMatch(matchId: Long): Flow<MatchEntity?> = dao.observeMatch(matchId)
    suspend fun getMatch(matchId: Long): MatchEntity? = dao.getMatch(matchId)
    suspend fun getMatchesCreatedAt(createdAt: Long): List<MatchEntity> = dao.getMatchesCreatedAt(createdAt)
    fun observeAllMatches(): Flow<List<MatchEntity>> = dao.observeAllMatches()

    /** Rooms: every match ever played inside room [roomCode] (see [CricketDao.observeMatchesForShareCode]). */
    fun observeMatchesForRoom(roomCode: String): Flow<List<MatchEntity>> = dao.observeMatchesForShareCode(roomCode)

    /** req #1: one-off lookup used when deleting a whole room, so every match played inside it
     *  gets deleted along with it (see [CricketDao.getMatchesForShareCode]). */
    suspend fun getMatchesForRoom(roomCode: String): List<MatchEntity> = dao.getMatchesForShareCode(roomCode)

    suspend fun deleteMatches(matchIds: List<Long>) {
        if (matchIds.isEmpty()) return
        dao.deleteBallEventsForMatches(matchIds)
        dao.deleteInningsForMatches(matchIds)
        dao.deleteMatches(matchIds)
    }

    // Innings
    suspend fun createInnings(innings: InningsEntity): Long =
        dao.insertInnings(NameCase.tidy(if (innings.inningsId == 0L) innings.copy(inningsId = UniqueId.next()) else innings))
    suspend fun updateInnings(innings: InningsEntity) = dao.updateInnings(NameCase.tidy(innings))
    fun observeInnings(inningsId: Long): Flow<InningsEntity?> = dao.observeInnings(inningsId)
    suspend fun getInnings(inningsId: Long): InningsEntity? = dao.getInnings(inningsId)
    suspend fun getInningsForMatch(matchId: Long): List<InningsEntity> = dao.getInningsForMatch(matchId)
    fun observeInningsForMatch(matchId: Long): Flow<List<InningsEntity>> = dao.observeInningsForMatch(matchId)

    // Ball events
    suspend fun addBallEvent(ballEvent: BallEventEntity): Long = dao.insertBallEvent(NameCase.tidy(ballEvent))
    fun observeBallEvents(inningsId: Long): Flow<List<BallEventEntity>> = dao.observeBallEvents(inningsId)
    suspend fun getLastBallEvent(inningsId: Long): BallEventEntity? = dao.getLastBallEvent(inningsId)

    // ---------- Live scoring: atomic multi-row writes (see CricketDao for why these matter) ----------
    suspend fun recordBall(ballEvent: BallEventEntity, updatedInnings: InningsEntity) =
        dao.recordBall(NameCase.tidy(ballEvent), NameCase.tidy(updatedInnings))

    suspend fun undoBall(ballId: Long, restoredInnings: InningsEntity, reopenedMatch: MatchEntity?) =
        dao.undoBall(ballId, NameCase.tidy(restoredInnings), reopenedMatch)

    suspend fun finishInningsAtomic(
        completedInnings: InningsEntity,
        nextInnings: InningsEntity?,
        updatedMatch: MatchEntity
    ): Long? = dao.finishInningsAtomic(NameCase.tidy(completedInnings), nextInnings?.let { NameCase.tidy(it) }, updatedMatch)

    /** req #3: reopens a tied, completed match onto a fresh Super Over innings — see
     *  [CricketDao.startSuperOverAtomic]. */
    suspend fun startSuperOver(newInnings: InningsEntity, updatedMatch: MatchEntity): Long =
        dao.startSuperOverAtomic(NameCase.tidy(newInnings), updatedMatch)

    // ---------- Cloud Sync (Firestore) ----------
    // A "live match" mirror is much smaller than the full [BackupSnapshot] above: only the
    // one match, its innings, their ball events, and the squads/players actually linked to
    // this match — never other matches or unrelated squads, since only the match being
    // actively shared is written to Firestore. See [com.example.cricketscorer.sync.CloudSync].
    //
    // Squads/players ARE included (req: "we don't have the squad and team in the 2nd
    // device") — without them, a device that joins a shared match purely by code has no
    // player names to offer in the batsman/bowler pickers, since squads used to be treated
    // as local-only, Drive-backup-only data.

    /** Builds the payload pushed to Firestore whenever this match's local data changes. */
    suspend fun getSnapshotForMatch(matchId: Long): BackupSnapshot {
        val match = dao.getMatch(matchId)
        val innings = dao.getInningsForMatch(matchId)
        val ballEvents = innings.flatMap { dao.getBallEventsForInnings(it.inningsId) }

        // Every squad either team was set up from, whether recorded on the match itself
        // (teamASquadId/teamBSquadId) or on an individual innings (battingSquadId/
        // bowlingSquadId — these swap between the 1st and 2nd innings) — a superset covers
        // both without duplicates.
        val squadIds = buildSet {
            match?.teamASquadId?.let { add(it) }
            match?.teamBSquadId?.let { add(it) }
            innings.forEach { inn ->
                inn.battingSquadId?.let { add(it) }
                inn.bowlingSquadId?.let { add(it) }
            }
        }
        val squads = squadIds.mapNotNull { dao.getSquad(it) }
        val players = squadIds.flatMap { dao.getPlayersForSquad(it) }

        return BackupSnapshot(
            matches = listOfNotNull(match),
            innings = innings,
            ballEvents = ballEvents,
            squads = squads,
            players = players
        )
    }

    /**
     * Applies a [BackupSnapshot] received from Firestore (the other device's latest state)
     * onto local Room, preserving the original ids so this device's rows line up with the
     * other device's (same trick [restoreFromBackup] already uses for Drive resync).
     * Ball events are fully replaced per-innings rather than merged, so a ball undone on the
     * other device disappears here too instead of only ever being added to.
     *
     * Applied as a single DB transaction (see [CricketDao.applyLiveMatchSnapshot]) so Room's
     * Flow observers never see a half-updated state.
     */
    suspend fun applyMatchSnapshot(snapshot: BackupSnapshot) = dao.applyLiveMatchSnapshot(snapshot)

    // Squads
    suspend fun createSquad(squad: SquadEntity): Long =
        dao.insertSquad(if (squad.squadId == 0L) squad.copy(squadId = UniqueId.next()) else squad)
    suspend fun updateSquad(squad: SquadEntity) = dao.updateSquad(squad)
    suspend fun deleteSquad(squadId: Long) = dao.deleteSquad(squadId)
    fun observeAllSquads(): Flow<List<SquadEntity>> = dao.observeAllSquads()
    suspend fun getSquad(squadId: Long): SquadEntity? = dao.getSquad(squadId)

    // Players
    suspend fun addPlayer(player: PlayerEntity): Long =
        dao.insertPlayer(NameCase.tidy(if (player.playerId == 0L) player.copy(playerId = UniqueId.next()) else player))
    suspend fun updatePlayer(player: PlayerEntity) = dao.updatePlayer(NameCase.tidy(player))
    suspend fun deletePlayer(playerId: Long) = dao.deletePlayer(playerId)
    fun observeAllPlayers(): Flow<List<PlayerEntity>> = dao.observeAllPlayers()
    fun observePlayersForSquad(squadId: Long): Flow<List<PlayerEntity>> = dao.observePlayersForSquad(squadId)
    suspend fun getPlayersForSquad(squadId: Long): List<PlayerEntity> = dao.getPlayersForSquad(squadId)

    // ---------- Backup / Resync (Google Drive) ----------

    /** Snapshot of every table, used to build the JSON backup uploaded to Drive.
     *  req #3: "keep a dropdown to Backup only for Squad, Match and Both" — [scope] limits
     *  which categories are actually read from the DB; the other categories come back empty
     *  so the caller (HomeViewModel) can merge them into whatever's already on Drive instead
     *  of wiping it. */
    suspend fun getFullBackupSnapshot(scope: BackupDataScope = BackupDataScope.BOTH): BackupSnapshot {
        val includeMatch = scope != BackupDataScope.SQUAD
        val includeSquad = scope != BackupDataScope.MATCH
        // Test matches never count and never leave this phone (see TestMode).
        val allMatches = if (includeMatch) dao.getAllMatches() else emptyList()
        val testMatches = allMatches.filter { it.isTest }.map { it.matchId }.toSet()
        val allInnings = if (includeMatch) dao.getAllInnings() else emptyList()
        val testInnings = allInnings.filter { it.matchId in testMatches }.map { it.inningsId }.toSet()
        return BackupSnapshot(
            matches = allMatches.filter { it.matchId !in testMatches },
            innings = allInnings.filter { it.inningsId !in testInnings },
            ballEvents = if (includeMatch) dao.getAllBallEvents().filter { it.inningsId !in testInnings } else emptyList(),
            squads = if (includeSquad) dao.getAllSquads() else emptyList(),
            players = if (includeSquad) dao.getAllPlayers() else emptyList(),
            // Player merges only affect match stats, so they travel with the match category.
            playerMerges = if (includeMatch) dao.getAllPlayerMerges() else emptyList()
        )
    }

    /**
     * Share Data: a self-contained snapshot of just [matchIds] (their innings, balls, the
     * squads/players they were set up from, and every player merge) — what "Share selected
     * matches" in Match History sends to a teammate.
     */
    suspend fun getSnapshotForMatches(matchIds: Collection<Long>): BackupSnapshot {
        val parts = matchIds.map { getSnapshotForMatch(it) }.filter { p -> p.matches.none { it.isTest } }
        return BackupSnapshot(
            matches = parts.flatMap { it.matches },
            innings = parts.flatMap { it.innings },
            ballEvents = parts.flatMap { it.ballEvents },
            squads = parts.flatMap { it.squads }.distinctBy { it.squadId },
            players = parts.flatMap { it.players }.distinctBy { it.playerId },
            playerMerges = dao.getAllPlayerMerges()
        )
    }

    /** Share Data: merges a teammate's shared file into local data (never wipes anything) —
     *  see [CricketDao.importSharedSnapshot]. */
    suspend fun importSharedSnapshot(snapshot: BackupSnapshot, scope: BackupDataScope): ImportResult =
        dao.importSharedSnapshot(
            snapshot,
            includeSquads = scope != BackupDataScope.MATCH,
            includeMatches = scope != BackupDataScope.SQUAD
        )

    /** See [CricketDao.renameInMatch]: null = done, else why not. */
    suspend fun renameInMatch(matchId: Long, team: String, from: String, to: String): String? =
        dao.renameInMatch(matchId, team, from, NameCase.of(to))

    /** Names saved by older versions: see [NameCase]. Changes nothing when they are all right. */
    suspend fun tidyNames() = dao.tidyNames()

    /** Saves the differences between two versions of this phone's data that differ only in player names. */
    suspend fun applyNames(before: BackupSnapshot, after: BackupSnapshot) {
        if (before == after) return
        val oldInnings = before.innings.associateBy { it.inningsId }
        val oldBalls = before.ballEvents.associateBy { it.ballId }
        val oldPlayers = before.players.associateBy { it.playerId }
        dao.applyNames(
            innings = after.innings.filter { it != oldInnings[it.inningsId] },
            ballEvents = after.ballEvents.filter { it != oldBalls[it.ballId] },
            players = after.players.filter { it != oldPlayers[it.playerId] },
            droppedPlayers = (oldPlayers.keys - after.players.map { it.playerId }.toSet()).toList()
        )
    }

    // ---------- Player merges ("Merge players") ----------
    fun observePlayerMerges(): Flow<List<PlayerMergeEntity>> = dao.observeAllPlayerMerges()
    suspend fun getPlayerMerges(): List<PlayerMergeEntity> = dao.getAllPlayerMerges()
    suspend fun addPlayerMerges(merges: List<PlayerMergeEntity>): List<Long> = dao.insertPlayerMerges(merges.map { NameCase.tidy(it) })
    suspend fun deletePlayerMerges(mergeIds: List<Long>) {
        if (mergeIds.isNotEmpty()) dao.deletePlayerMerges(mergeIds)
    }

    /**
     * Replaces local data with the contents of [snapshot], preserving the original row ids so
     * foreign keys (innings -> match, players -> squad, etc.) stay valid. Used when the user
     * taps "Resync from Drive".
     *
     * req #3: "same goes for Resync" — [scope] limits which categories are actually wiped and
     * restored. A "Match only" resync must NEVER clear local squads (and vice versa) just
     * because the downloaded backup file happens to also contain the other category — only the
     * category the user actually asked to resync is touched.
     */
    suspend fun restoreFromBackup(snapshot: BackupSnapshot, scope: BackupDataScope = BackupDataScope.BOTH) {
        if (scope != BackupDataScope.MATCH) {
            dao.clearAllSquads() // cascades: players
            snapshot.squads.forEach { dao.restoreSquad(it) }
            snapshot.players.forEach { dao.restorePlayer(it) }
        }
        if (scope != BackupDataScope.SQUAD) {
            dao.clearAllMatches() // cascades: innings, ball_events
            snapshot.matches.forEach { dao.restoreMatch(it) }
            snapshot.innings.forEach { dao.restoreInnings(it) }
            snapshot.ballEvents.forEach { dao.restoreBallEvent(it) }
            // Older backups have no merges at all — only replace local merges when the file
            // actually carries some, so restoring an old backup doesn't silently undo them.
            if (snapshot.playerMerges.isNotEmpty() || snapshot.appSettings != null) {
                dao.clearAllPlayerMerges()
                snapshot.playerMerges.forEach { dao.restorePlayerMerge(it) }
            }
        }
    }
}

/** Full point-in-time export of everything the app stores locally. */
data class BackupSnapshot(
    val matches: List<MatchEntity>,
    val innings: List<InningsEntity>,
    val ballEvents: List<BallEventEntity>,
    val squads: List<SquadEntity>,
    val players: List<PlayerEntity>,
    /** "Merge players" rows. Defaults to empty so every existing caller (and Cloud Sync's
     *  per-match snapshots, which never carry merges) is unaffected. */
    val playerMerges: List<PlayerMergeEntity> = emptyList(),
    /** Backup & Resync only: everything outside the database (rooms list, profile, remembered
     *  names, ...) as JSON — see backup/AppSettingsBackup. Null everywhere else. */
    val appSettings: String? = null,
    /** matchId -> who else played (only fielded). Filled in for the stats by sync/AllMatches; not
     *  part of any backup or shared file. */
    val lineups: Map<Long, com.example.cricketscorer.stats.Lineup> = emptyMap()
)

/** Outcome of importing a teammate's shared data file, shown to the user afterwards. */
data class ImportResult(
    val squadsAdded: Int,
    val playersAdded: Int,
    val matchesAdded: Int,
    val matchesUpdated: Int,
    val matchesSkipped: Int,
    val mergesAdded: Int
) {
    fun describe(): String {
        val parts = mutableListOf<String>()
        if (matchesAdded > 0) parts += "$matchesAdded match(es) added"
        if (matchesUpdated > 0) parts += "$matchesUpdated match(es) updated"
        if (squadsAdded > 0) parts += "$squadsAdded team(s) added"
        if (playersAdded > 0) parts += "$playersAdded player(s) added"
        if (mergesAdded > 0) parts += "$mergesAdded player merge(s) added"
        if (matchesSkipped > 0) parts += "$matchesSkipped match(es) already on this phone"
        return if (parts.isEmpty()) "Nothing new to import — this phone already has everything in that file."
        else "Imported: " + parts.joinToString(", ") + "."
    }
}

/** req #3: "keep a dropdown to Backup only for Squad, Match and Both ... same goes for Resync." */
enum class BackupDataScope { SQUAD, MATCH, BOTH }
